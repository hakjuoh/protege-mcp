package io.github.hakjuoh.protege_mcp.core.qc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.IriNames;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.core.owl.VerifiedOntologyRoundTrip;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;

/**
 * Ontology-agnostic ABox fixture scaffolding (with non-UNA {@code AllDifferent} support,
 * round-trip verification, and isolated reasoner/SHACL dry-run checks) and schema-compliant
 * {@code project.yaml} suite registration patch builders.
 */
public final class TestSuiteAuthoringService {

    private static final int MAX_PREVIEW_CHARS = 16_384;
    private static final Pattern SUITE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private TestSuiteAuthoringService() {
    }

    public record PropertyValueInput(
            String property,
            String value,
            String datatype,
            String lang) {
    }

    public record IndividualSpec(
            String id,
            List<String> types,
            String label,
            List<PropertyValueInput> annotations,
            List<PropertyValueInput> objectProperties,
            List<PropertyValueInput> dataProperties) {
    }

    public record ExtraAssertionInput(
            String kind,
            String property,
            String subject,
            String object,
            String value,
            String datatype,
            String lang,
            List<String> individuals) {
    }

    public record ScaffoldResult(
            OWLOntology fixtureOntology,
            byte[] serializedBytes,
            String sha256,
            Map<String, Object> response) {
    }

    public static ScaffoldResult buildAboxFixture(
            OWLOntology active,
            String fixtureOntologyIri,
            boolean importsActive,
            List<IndividualSpec> individuals,
            boolean allDifferent,
            List<ExtraAssertionInput> extraAssertions,
            boolean allowUndeclared,
            OntologySerializationFormat format,
            Map<String, String> prefixMap,
            OWLReasonerFactory reasonerFactory,
            List<Path> shaclPaths,
            long timeoutMs) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        if (individuals == null || individuals.isEmpty()) {
            throw new IllegalArgumentException("At least one individual specification is required.");
        }
        OntologySerializationFormat effectiveFormat = format == null ? OntologySerializationFormat.TURTLE : format;
        if (effectiveFormat.isWriteOnly()) {
            throw new IllegalArgumentException(
                    "ABox fixtures require a reloadable format; '" + effectiveFormat.wireName()
                            + "' is write-only.");
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        EntityLookup lookup = EntityLookup.build(closure, prefixMap);

        IRI activeIriObj = active.getOntologyID().getOntologyIRI().orNull();
        String activeIri = activeIriObj == null ? null : activeIriObj.toString();
        String resolvedOntIri = (fixtureOntologyIri != null && !fixtureOntologyIri.isBlank())
                ? fixtureOntologyIri.trim()
                : (activeIri != null
                        ? activeIri.replaceAll("/$", "") + "/fixtures/abox-fixture"
                        : "urn:protege-mcp:abox-fixture");
        String defaultIndNs = resolvedOntIri.endsWith("#") || resolvedOntIri.endsWith("/")
                ? resolvedOntIri : resolvedOntIri + "#";

        OWLOntologyManager mgr = OwlManagers.create();
        OWLDataFactory df = mgr.getOWLDataFactory();
        final OWLOntology fixture;
        try {
            fixture = mgr.createOntology(new OWLOntologyID(IRI.create(resolvedOntIri), null));
        } catch (OWLOntologyCreationException e) {
            throw new IllegalStateException("Failed to create ABox fixture ontology: " + e.getMessage(), e);
        }

        if (importsActive && activeIri != null) {
            mgr.applyChange(new AddImport(fixture, df.getOWLImportsDeclaration(IRI.create(activeIri))));
        }

        Set<String> unresolved = new LinkedHashSet<>();
        Map<String, OWLNamedIndividual> mintedIndividuals = new LinkedHashMap<>();

        for (IndividualSpec spec : individuals) {
            if (spec == null || spec.id() == null || spec.id().isBlank()) {
                throw new IllegalArgumentException("Each individual must declare a non-blank 'id'.");
            }
            IRI indIri = resolveIndividualIri(spec.id(), defaultIndNs, prefixMap);
            OWLNamedIndividual ind = df.getOWLNamedIndividual(indIri);
            mintedIndividuals.put(spec.id().trim(), ind);
            mintedIndividuals.putIfAbsent(indIri.toString(), ind);
            mgr.addAxiom(fixture, df.getOWLDeclarationAxiom(ind));

            if (spec.label() != null && !spec.label().isBlank()) {
                mgr.addAxiom(fixture, df.getOWLAnnotationAssertionAxiom(
                        df.getRDFSLabel(), indIri, df.getOWLLiteral(spec.label().trim())));
            }
            if (spec.types() != null) {
                for (String typeRef : spec.types()) {
                    OWLClass cls = resolveClass(typeRef, lookup, df, defaultIndNs, allowUndeclared, unresolved);
                    if (cls != null) {
                        mgr.addAxiom(fixture, df.getOWLClassAssertionAxiom(cls, ind));
                    }
                }
            }
            if (spec.annotations() != null) {
                for (PropertyValueInput ann : spec.annotations()) {
                    OWLAnnotationProperty prop = resolveAnnotationProp(
                            ann.property(), lookup, df, defaultIndNs, allowUndeclared, unresolved);
                    if (prop != null) {
                        OWLLiteral lit = buildLiteral(df, ann.value(), ann.datatype(), ann.lang(), prefixMap);
                        OWLAnnotationAssertionAxiom ax = df.getOWLAnnotationAssertionAxiom(prop, indIri, lit);
                        mgr.addAxiom(fixture, ax);
                    }
                }
            }
            if (spec.objectProperties() != null) {
                for (PropertyValueInput opv : spec.objectProperties()) {
                    OWLObjectProperty prop = resolveObjectProp(
                            opv.property(), lookup, df, defaultIndNs, allowUndeclared, unresolved);
                    OWLNamedIndividual target = resolveIndividual(
                            opv.value(), mintedIndividuals, lookup, df, defaultIndNs, prefixMap);
                    if (prop != null && target != null) {
                        mgr.addAxiom(fixture, df.getOWLObjectPropertyAssertionAxiom(prop, ind, target));
                    }
                }
            }
            if (spec.dataProperties() != null) {
                for (PropertyValueInput dpv : spec.dataProperties()) {
                    OWLDataProperty prop = resolveDataProp(
                            dpv.property(), lookup, df, defaultIndNs, allowUndeclared, unresolved);
                    if (prop != null) {
                        OWLLiteral lit = buildLiteral(df, dpv.value(), dpv.datatype(), dpv.lang(), prefixMap);
                        mgr.addAxiom(fixture, df.getOWLDataPropertyAssertionAxiom(prop, ind, lit));
                    }
                }
            }
        }

        boolean allDiffApplied = false;
        Set<OWLNamedIndividual> uniqueInds = new LinkedHashSet<>(mintedIndividuals.values());
        if (allDifferent && uniqueInds.size() >= 2) {
            mgr.addAxiom(fixture, df.getOWLDifferentIndividualsAxiom(uniqueInds));
            allDiffApplied = true;
        }

        if (extraAssertions != null) {
            for (ExtraAssertionInput extra : extraAssertions) {
                applyExtraAssertion(extra, fixture, mgr, df, mintedIndividuals,
                        lookup, defaultIndNs, allowUndeclared, prefixMap, unresolved);
            }
        }

        if (!allowUndeclared && !unresolved.isEmpty()) {
            throw new UnresolvedTBoxException(List.copyOf(unresolved));
        }

        VerifiedOntologyRoundTrip.Result roundTrip;
        try {
            roundTrip = VerifiedOntologyRoundTrip.serialize(fixture, effectiveFormat.createFormat());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to serialize ABox fixture: " + e.getMessage(), e);
        }

        String fullText = new String(roundTrip.content(), StandardCharsets.UTF_8);
        boolean previewTruncated = fullText.length() > MAX_PREVIEW_CHARS;
        String preview = previewTruncated ? fullText.substring(0, MAX_PREVIEW_CHARS) : fullText;

        Map<String, Object> checks = runIsolatedChecks(
                closure, fixture, reasonerFactory, shaclPaths, timeoutMs);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ontology_iri", resolvedOntIri);
        response.put("format", effectiveFormat.wireName());
        response.put("individual_count", uniqueInds.size());
        response.put("axiom_count", fixture.getAxiomCount());
        response.put("all_different_applied", allDiffApplied);
        response.put("unresolved_references", List.copyOf(unresolved));
        response.put("serialized_preview", preview);
        response.put("preview_truncated", previewTruncated);
        response.put("round_trip_class", roundTrip.roundTripClass());
        response.put("sha256", roundTrip.sha256());
        response.put("bytes", roundTrip.bytes());
        response.put("checks", checks);
        response.put("written", false);
        response.put("review_required", !unresolved.isEmpty()
                || Boolean.FALSE.equals(checks.get("consistent"))
                || Boolean.FALSE.equals(checks.get("shacl_conforms")));

        return new ScaffoldResult(fixture, roundTrip.content(), roundTrip.sha256(), response);
    }

    public static Map<String, Object> buildTestSuitePatch(
            ProjectPolicy existingPolicy,
            String id,
            List<String> dataPaths,
            String domain,
            String description,
            List<String> shaclPaths,
            String cqConvention,
            String cqPath,
            String tier,
            String graphMode,
            boolean privateData,
            boolean overwrite) {
        validateSuiteId(id);
        if (dataPaths == null || dataPaths.isEmpty()) {
            throw new IllegalArgumentException("test_suites requires at least one entry in 'data_paths'.");
        }
        String normTier = normalizeTier(tier);
        String normGraphMode = normalizeGraphMode(graphMode);

        Map<String, Object> newEntry = new LinkedHashMap<>();
        newEntry.put("id", id.trim());
        if (domain != null && !domain.isBlank()) {
            newEntry.put("domain", domain.trim());
        }
        if (description != null && !description.isBlank()) {
            newEntry.put("description", description.trim());
        }
        newEntry.put("data_paths", normalizePaths(dataPaths));
        if (shaclPaths != null && !shaclPaths.isEmpty()) {
            newEntry.put("shacl_paths", normalizePaths(shaclPaths));
        }
        if (cqConvention != null && !cqConvention.isBlank()) {
            String conv = cqConvention.trim();
            if (!"robot-sparql-dir".equals(conv)) {
                throw new IllegalArgumentException("Unsupported cq_convention: " + cqConvention
                        + " (use 'robot-sparql-dir')");
            }
            newEntry.put("cq_convention", conv);
        }
        if (cqPath != null && !cqPath.isBlank()) {
            newEntry.put("cq_path", normalizePath(cqPath));
        }
        newEntry.put("tier", normTier);
        newEntry.put("graph_mode", normGraphMode);
        newEntry.put("private_data", privateData);

        List<Map<String, Object>> mergedSuites = mergeSuiteList(
                extractSuites(existingPolicy, "test_suites"), newEntry, id.trim(), overwrite);

        Map<String, Object> testSuitesBlock = new LinkedHashMap<>();
        testSuitesBlock.put("suites", mergedSuites);
        Map<String, Object> validationBlock = new LinkedHashMap<>();
        validationBlock.put("test_suites", testSuitesBlock);
        return Map.of("validation", validationBlock);
    }

    public static Map<String, Object> buildConflictSuitePatch(
            ProjectPolicy existingPolicy,
            String id,
            String path,
            String expectedFailure,
            String description,
            List<String> shaclPaths,
            String tier,
            boolean privateData,
            boolean overwrite) {
        validateSuiteId(id);
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("conflict_suites requires 'path'.");
        }
        if (expectedFailure == null || !Set.of("inconsistent", "shacl_violation", "either")
                .contains(expectedFailure.trim())) {
            throw new IllegalArgumentException(
                    "expected_failure must be one of inconsistent, shacl_violation, either.");
        }
        String normTier = normalizeTier(tier);

        Map<String, Object> newEntry = new LinkedHashMap<>();
        newEntry.put("id", id.trim());
        if (description != null && !description.isBlank()) {
            newEntry.put("description", description.trim());
        }
        newEntry.put("path", normalizePath(path));
        newEntry.put("tier", normTier);
        newEntry.put("expected_failure", expectedFailure.trim());
        if (shaclPaths != null && !shaclPaths.isEmpty()) {
            newEntry.put("shacl_paths", normalizePaths(shaclPaths));
        }
        newEntry.put("private_data", privateData);

        List<Map<String, Object>> mergedSuites = mergeSuiteList(
                extractSuites(existingPolicy, "conflict_suites"), newEntry, id.trim(), overwrite);

        Map<String, Object> conflictSuitesBlock = new LinkedHashMap<>();
        conflictSuitesBlock.put("suites", mergedSuites);
        Map<String, Object> validationBlock = new LinkedHashMap<>();
        validationBlock.put("conflict_suites", conflictSuitesBlock);
        return Map.of("validation", validationBlock);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> extractSuites(ProjectPolicy policy, String section) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (policy == null || policy.effective() == null) {
            return out;
        }
        Object rawVal = policy.effective().get("validation");
        if (!(rawVal instanceof Map<?, ?> valMap)) {
            return out;
        }
        Object rawSec = valMap.get(section);
        if (!(rawSec instanceof Map<?, ?> secMap) || !(secMap.get("suites") instanceof List<?> rawList)) {
            return out;
        }
        for (Object item : rawList) {
            if (item instanceof Map<?, ?> m) {
                Map<String, Object> copy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (e.getKey() instanceof String k) {
                        copy.put(k, e.getValue());
                    }
                }
                out.add(copy);
            }
        }
        return out;
    }

    private static List<Map<String, Object>> mergeSuiteList(
            List<Map<String, Object>> existing, Map<String, Object> newEntry, String id, boolean overwrite) {
        List<Map<String, Object>> merged = new ArrayList<>();
        boolean replaced = false;
        for (Map<String, Object> item : existing) {
            if (id.equals(item.get("id"))) {
                if (!overwrite) {
                    throw new IllegalArgumentException(
                            "Suite id '" + id + "' already exists. Pass overwrite=true to replace it.");
                }
                merged.add(newEntry);
                replaced = true;
            } else {
                merged.add(item);
            }
        }
        if (!replaced) {
            merged.add(newEntry);
        }
        return merged;
    }

    private static void validateSuiteId(String id) {
        if (id == null || !SUITE_ID_PATTERN.matcher(id.trim()).matches()) {
            throw new IllegalArgumentException(
                    "Suite 'id' must match ^[A-Za-z0-9._-]{1,64}$ (got '" + id + "').");
        }
    }

    private static String normalizeTier(String tier) {
        if (tier == null || tier.isBlank()) {
            return "release";
        }
        String norm = tier.trim().toLowerCase(Locale.ROOT);
        if (!"release".equals(norm) && !"provisional".equals(norm)) {
            throw new IllegalArgumentException("tier must be 'release' or 'provisional'.");
        }
        return norm;
    }

    private static String normalizeGraphMode(String graphMode) {
        if (graphMode == null || graphMode.isBlank()) {
            return "auto";
        }
        String norm = graphMode.trim().toLowerCase(Locale.ROOT);
        if (!Set.of("auto", "asserted", "entailed", "both").contains(norm)) {
            throw new IllegalArgumentException("graph_mode must be auto, asserted, entailed, or both.");
        }
        return norm;
    }

    private static List<String> normalizePaths(List<String> raw) {
        List<String> out = new ArrayList<>(raw.size());
        for (String s : raw) {
            if (s != null && !s.isBlank()) {
                out.add(normalizePath(s));
            }
        }
        return out;
    }

    private static String normalizePath(String raw) {
        return raw.trim().replace('\\', '/');
    }

    private static Map<String, Object> runIsolatedChecks(
            Set<OWLOntology> baseClosure,
            OWLOntology fixture,
            OWLReasonerFactory reasonerFactory,
            List<Path> shaclPaths,
            long timeoutMs) {
        Map<String, Object> checks = new LinkedHashMap<>();
        long budget = Math.max(100L, timeoutMs);

        OWLOntology merged;
        try {
            OWLOntologyManager mgr = OwlManagers.create();
            merged = mgr.createOntology(IRI.create("urn:protege-mcp:fixture-check"));
            for (OWLOntology base : baseClosure) {
                mgr.addAxioms(merged, base.getAxioms());
            }
            mgr.addAxioms(merged, fixture.getAxioms());
        } catch (OWLOntologyCreationException e) {
            checks.put("checked", false);
            checks.put("shacl_checked", false);
            return checks;
        }

        if (reasonerFactory != null) {
            TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                    reasonerFactory, () -> new IllegalStateException("Fixture check cancelled"));
            try {
                OWLReasoner reasoner = tracking.createNonBufferingReasoner(
                        merged, new SimpleConfiguration(budget));
                boolean consistent = reasoner.isConsistent();
                int unsatCount = 0;
                if (consistent) {
                    for (OWLClass c : reasoner.getUnsatisfiableClasses().getEntities()) {
                        if (!c.isOWLNothing()) {
                            unsatCount++;
                        }
                    }
                }
                checks.put("checked", true);
                checks.put("consistent", consistent);
                checks.put("unsatisfiable_class_count", unsatCount);
            } finally {
                tracking.disposeAll();
            }
        } else {
            checks.put("checked", false);
        }

        if (shaclPaths != null && !shaclPaths.isEmpty()) {
            try {
                byte[] turtle = RdfQueryService.toTurtleBytes(merged);
                ShaclValidationService.Result shacl = ShaclValidationService.evaluatePolicy(
                        turtle, shaclPaths, 100, budget);
                int violations = SuiteExecutionSupport.extractShaclViolations(shacl.execution());
                boolean conforms = shacl.execution().verdict() == QcStageVerdict.PASS && violations == 0;
                checks.put("shacl_checked", true);
                checks.put("shacl_conforms", conforms);
                checks.put("shacl_violation_count", violations);
            } catch (RuntimeException e) {
                checks.put("shacl_checked", false);
            }
        } else {
            checks.put("shacl_checked", false);
        }
        return checks;
    }

    private static void applyExtraAssertion(
            ExtraAssertionInput extra,
            OWLOntology fixture,
            OWLOntologyManager mgr,
            OWLDataFactory df,
            Map<String, OWLNamedIndividual> mintedIndividuals,
            EntityLookup lookup,
            String defaultIndNs,
            boolean allowUndeclared,
            Map<String, String> prefixMap,
            Set<String> unresolved) {
        if (extra == null || extra.kind() == null) {
            return;
        }
        String kind = extra.kind().trim().toLowerCase(Locale.ROOT);
        switch (kind) {
            case "negative_object_property_assertion" -> {
                OWLObjectProperty prop = resolveObjectProp(
                        extra.property(), lookup, df, defaultIndNs, allowUndeclared, unresolved);
                OWLNamedIndividual subj = resolveIndividual(
                        extra.subject(), mintedIndividuals, lookup, df, defaultIndNs, prefixMap);
                OWLNamedIndividual obj = resolveIndividual(
                        extra.object(), mintedIndividuals, lookup, df, defaultIndNs, prefixMap);
                if (prop != null && subj != null && obj != null) {
                    mgr.addAxiom(fixture, df.getOWLNegativeObjectPropertyAssertionAxiom(prop, subj, obj));
                }
            }
            case "negative_data_property_assertion" -> {
                OWLDataProperty prop = resolveDataProp(
                        extra.property(), lookup, df, defaultIndNs, allowUndeclared, unresolved);
                OWLNamedIndividual subj = resolveIndividual(
                        extra.subject(), mintedIndividuals, lookup, df, defaultIndNs, prefixMap);
                if (prop != null && subj != null) {
                    OWLLiteral lit = buildLiteral(df, extra.value(), extra.datatype(), extra.lang(), prefixMap);
                    mgr.addAxiom(fixture, df.getOWLNegativeDataPropertyAssertionAxiom(prop, subj, lit));
                }
            }
            case "same_individual" -> {
                Set<OWLNamedIndividual> group = new LinkedHashSet<>();
                if (extra.individuals() != null) {
                    for (String ref : extra.individuals()) {
                        group.add(resolveIndividual(ref, mintedIndividuals, lookup, df, defaultIndNs, prefixMap));
                    }
                }
                if (group.size() >= 2) {
                    mgr.addAxiom(fixture, df.getOWLSameIndividualAxiom(group));
                }
            }
            case "different_individuals" -> {
                Set<OWLNamedIndividual> group = new LinkedHashSet<>();
                if (extra.individuals() != null) {
                    for (String ref : extra.individuals()) {
                        group.add(resolveIndividual(ref, mintedIndividuals, lookup, df, defaultIndNs, prefixMap));
                    }
                }
                if (group.size() >= 2) {
                    mgr.addAxiom(fixture, df.getOWLDifferentIndividualsAxiom(group));
                }
            }
            default -> throw new IllegalArgumentException("Unsupported extra assertion kind: " + extra.kind());
        }
    }

    private static final String AMBIGUOUS_SUFFIX = " (ambiguous: several entities share this name; pass an IRI or CURIE)";

    private static OWLClass resolveClass(String ref, EntityLookup lookup, OWLDataFactory df,
            String defaultNs, boolean allowUndeclared, Set<String> unresolved) {
        OWLClass found = lookup.resolveClass(ref);
        if (found != null) return found;
        if (lookup.isAmbiguous("Class", ref)) {
            unresolved.add(ref + AMBIGUOUS_SUFFIX);
            return null;
        }
        if (!allowUndeclared) {
            unresolved.add(ref);
            return null;
        }
        return df.getOWLClass(resolveIndividualIri(ref, defaultNs, lookup.prefixes));
    }

    private static OWLObjectProperty resolveObjectProp(String ref, EntityLookup lookup, OWLDataFactory df,
            String defaultNs, boolean allowUndeclared, Set<String> unresolved) {
        OWLObjectProperty found = lookup.resolveObjectProperty(ref);
        if (found != null) return found;
        if (lookup.isAmbiguous("ObjectProperty", ref)) {
            unresolved.add(ref + AMBIGUOUS_SUFFIX);
            return null;
        }
        if (!allowUndeclared) {
            unresolved.add(ref);
            return null;
        }
        return df.getOWLObjectProperty(resolveIndividualIri(ref, defaultNs, lookup.prefixes));
    }

    private static OWLDataProperty resolveDataProp(String ref, EntityLookup lookup, OWLDataFactory df,
            String defaultNs, boolean allowUndeclared, Set<String> unresolved) {
        OWLDataProperty found = lookup.resolveDataProperty(ref);
        if (found != null) return found;
        if (lookup.isAmbiguous("DataProperty", ref)) {
            unresolved.add(ref + AMBIGUOUS_SUFFIX);
            return null;
        }
        if (!allowUndeclared) {
            unresolved.add(ref);
            return null;
        }
        return df.getOWLDataProperty(resolveIndividualIri(ref, defaultNs, lookup.prefixes));
    }

    private static OWLAnnotationProperty resolveAnnotationProp(String ref, EntityLookup lookup,
            OWLDataFactory df, String defaultNs, boolean allowUndeclared, Set<String> unresolved) {
        if ("rdfs:label".equalsIgnoreCase(ref) || "label".equalsIgnoreCase(ref)) {
            return df.getRDFSLabel();
        }
        if ("rdfs:comment".equalsIgnoreCase(ref) || "comment".equalsIgnoreCase(ref)) {
            return df.getRDFSComment();
        }
        OWLAnnotationProperty found = lookup.resolveAnnotationProperty(ref);
        if (found != null) return found;
        if (lookup.isAmbiguous("AnnotationProperty", ref)) {
            unresolved.add(ref + AMBIGUOUS_SUFFIX);
            return null;
        }
        if (!allowUndeclared) {
            unresolved.add(ref);
            return null;
        }
        return df.getOWLAnnotationProperty(resolveIndividualIri(ref, defaultNs, lookup.prefixes));
    }

    private static OWLNamedIndividual resolveIndividual(String ref, Map<String, OWLNamedIndividual> minted,
            EntityLookup lookup, OWLDataFactory df, String defaultNs, Map<String, String> prefixMap) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        OWLNamedIndividual m = minted.get(ref.trim());
        if (m != null) return m;
        OWLNamedIndividual existing = lookup.resolveIndividual(ref);
        if (existing != null) return existing;
        return df.getOWLNamedIndividual(resolveIndividualIri(ref, defaultNs, prefixMap));
    }

    private static IRI resolveIndividualIri(String ref, String defaultNs, Map<String, String> prefixMap) {
        String trimmed = ref.trim();
        if (trimmed.contains("://") || trimmed.startsWith("urn:")) {
            return IRI.create(trimmed);
        }
        int colon = trimmed.indexOf(':');
        if (colon > 0 && prefixMap != null) {
            String pfx = trimmed.substring(0, colon);
            String local = trimmed.substring(colon + 1);
            String ns = prefixMap.get(pfx);
            if (ns == null) {
                ns = prefixMap.get(pfx + ":");
            }
            if (ns != null) {
                return IRI.create(ns + local);
            }
        }
        return IRI.create(defaultNs + trimmed.replaceAll("[^A-Za-z0-9._-]", "_"));
    }

    private static OWLLiteral buildLiteral(OWLDataFactory df, String value, String datatype,
            String lang, Map<String, String> prefixMap) {
        String v = value == null ? "" : value;
        if (lang != null && !lang.isBlank()) {
            return df.getOWLLiteral(v, lang.trim());
        }
        if (datatype != null && !datatype.isBlank()) {
            String dt = datatype.trim();
            if ("xsd:integer".equalsIgnoreCase(dt) || "integer".equalsIgnoreCase(dt)) {
                return df.getOWLLiteral(v, df.getIntegerOWLDatatype());
            }
            if ("xsd:decimal".equalsIgnoreCase(dt) || "decimal".equalsIgnoreCase(dt)) {
                return df.getOWLLiteral(v, df.getOWLDatatype(IRI.create("http://www.w3.org/2001/XMLSchema#decimal")));
            }
            if ("xsd:double".equalsIgnoreCase(dt) || "double".equalsIgnoreCase(dt)) {
                return df.getOWLLiteral(v, df.getDoubleOWLDatatype());
            }
            if ("xsd:boolean".equalsIgnoreCase(dt) || "boolean".equalsIgnoreCase(dt)) {
                return df.getOWLLiteral(v, df.getBooleanOWLDatatype());
            }
            if ("xsd:string".equalsIgnoreCase(dt) || "string".equalsIgnoreCase(dt)) {
                return df.getOWLLiteral(v);
            }
            if (dt.startsWith("xsd:")) {
                OWLDatatype owlDt = df.getOWLDatatype(IRI.create("http://www.w3.org/2001/XMLSchema#" + dt.substring(4)));
                return df.getOWLLiteral(v, owlDt);
            }
            return df.getOWLLiteral(v, df.getOWLDatatype(resolveIndividualIri(dt, "http://www.w3.org/2001/XMLSchema#", prefixMap)));
        }
        return df.getOWLLiteral(v);
    }

    public static final class UnresolvedTBoxException extends IllegalArgumentException {
        private final List<String> unresolvedReferences;

        public UnresolvedTBoxException(List<String> unresolvedReferences) {
            super("Unresolved TBox references in ABox fixture: " + String.join(", ", unresolvedReferences));
            this.unresolvedReferences = List.copyOf(unresolvedReferences);
        }

        public List<String> unresolvedReferences() {
            return unresolvedReferences;
        }
    }

    private static final class EntityLookup {
        private final Map<String, OWLEntity> byIri = new LinkedHashMap<>();
        private final Map<String, OWLEntity> byKey = new LinkedHashMap<>();
        /** Name/label keys shared by more than one entity: never bound silently to whichever came first. */
        private final Set<String> ambiguousKeys = new java.util.HashSet<>();
        private final Map<String, String> prefixes = new LinkedHashMap<>();

        static EntityLookup build(Set<OWLOntology> closure, Map<String, String> prefixMap) {
            EntityLookup idx = new EntityLookup();
            if (prefixMap != null) {
                for (Map.Entry<String, String> e : prefixMap.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        String k = e.getKey().endsWith(":")
                                ? e.getKey().substring(0, e.getKey().length() - 1)
                                : e.getKey();
                        idx.prefixes.put(k, e.getValue());
                    }
                }
            }
            for (OWLOntology ont : closure) {
                for (OWLEntity e : ont.getSignature()) {
                    boolean topOrBottom = e.isOWLClass()
                            && (e.asOWLClass().isOWLThing() || e.asOWLClass().isOWLNothing());
                    if (e.isBuiltIn() && !topOrBottom) {
                        continue;
                    }
                    String iri = e.getIRI().toString();
                    String typedKey = e.getEntityType().getName() + "|" + iri;
                    idx.byIri.putIfAbsent(typedKey, e);
                    idx.indexKey(e.getEntityType().getName() + "|" + IriNames.localName(iri).toLowerCase(Locale.ROOT), e);
                    String label = HeadlessEntitySupport.preferredLabel(e, closure);
                    if (label != null && !label.isBlank()) {
                        idx.indexKey(e.getEntityType().getName() + "|" + label.trim().toLowerCase(Locale.ROOT), e);
                    }
                }
            }
            return idx;
        }

        private void indexKey(String key, OWLEntity e) {
            OWLEntity existing = byKey.putIfAbsent(key, e);
            if (existing != null && !existing.equals(e)) {
                ambiguousKeys.add(key);
            }
        }

        /** True when {@code ref} can only be matched by a name/label that several entities share. */
        boolean isAmbiguous(String entityTypeName, String ref) {
            return ref != null && ambiguousKeys.contains(
                    entityTypeName + "|" + ref.trim().toLowerCase(Locale.ROOT));
        }

        OWLClass resolveClass(String ref) {
            OWLEntity e = resolveTyped("Class", ref);
            return e != null && e.isOWLClass() ? e.asOWLClass() : null;
        }

        OWLObjectProperty resolveObjectProperty(String ref) {
            OWLEntity e = resolveTyped("ObjectProperty", ref);
            return e != null && e.isOWLObjectProperty() ? e.asOWLObjectProperty() : null;
        }

        OWLDataProperty resolveDataProperty(String ref) {
            OWLEntity e = resolveTyped("DataProperty", ref);
            return e != null && e.isOWLDataProperty() ? e.asOWLDataProperty() : null;
        }

        OWLAnnotationProperty resolveAnnotationProperty(String ref) {
            OWLEntity e = resolveTyped("AnnotationProperty", ref);
            return e != null && e.isOWLAnnotationProperty() ? e.asOWLAnnotationProperty() : null;
        }

        OWLNamedIndividual resolveIndividual(String ref) {
            OWLEntity e = resolveTyped("NamedIndividual", ref);
            return e != null && e.isOWLNamedIndividual() ? e.asOWLNamedIndividual() : null;
        }

        private OWLEntity resolveTyped(String entityTypeName, String ref) {
            if (ref == null || ref.isBlank()) {
                return null;
            }
            String trimmed = ref.trim();
            OWLEntity direct = byIri.get(entityTypeName + "|" + trimmed);
            if (direct != null) {
                return direct;
            }
            int colon = trimmed.indexOf(':');
            if (colon > 0 && !trimmed.contains("://")) {
                String pfx = trimmed.substring(0, colon);
                String local = trimmed.substring(colon + 1);
                String ns = prefixes.get(pfx);
                if (ns != null) {
                    OWLEntity curie = byIri.get(entityTypeName + "|" + ns + local);
                    if (curie != null) {
                        return curie;
                    }
                }
            }
            String key = entityTypeName + "|" + trimmed.toLowerCase(Locale.ROOT);
            return ambiguousKeys.contains(key) ? null : byKey.get(key);
        }
    }
}
