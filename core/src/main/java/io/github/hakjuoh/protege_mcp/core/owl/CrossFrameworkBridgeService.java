package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.ImportGraphAnalysisService;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;

/**
 * Isolated cross-framework merge simulator and standalone OWL bridge module compiler.
 * Supports 1:1 SSSOM mappings and complex Manchester pattern-to-pattern alignments without
 * mutating source ontologies.
 */
public final class CrossFrameworkBridgeService {

    private static final int MAX_REPORTED_CONFLICTS = 100;
    private static final int MAX_UNSAT_CLASSES = 50;
    private static final int MAX_RETURNED_ITEMS = 5000;

    private CrossFrameworkBridgeService() {
    }

    public record IncomingOntology(String label, OWLOntology ontology) {
    }

    public record MappingInput(
            String subjectId,
            String predicateId,
            String objectId,
            String justification,
            Double confidence,
            String comment) {
    }

    public record ComplexAlignmentInput(
            String kind,
            String lhs,
            String rhs,
            String comment,
            String source) {
    }

    public record BridgeBuildResult(OWLOntology bridgeOntology, Map<String, Object> response) {
    }

    // ---- 1. Simulate Framework Merge ----

    public static Map<String, Object> simulateMerge(OWLOntology active,
            List<IncomingOntology> incomingList, OWLReasonerFactory reasonerFactory, long timeoutMs) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        if (incomingList == null || incomingList.isEmpty()) {
            throw new IllegalArgumentException("at least one incoming ontology is required");
        }

        OWLOntologyManager simMgr = OwlManagers.create();
        OWLDataFactory df = simMgr.getOWLDataFactory();
        try {
            Map<OWLOntology, OWLOntology> copied = new LinkedHashMap<>();
            List<String> idCollisions = new ArrayList<>();
            OWLOntology activeCopy = copyOntologyClosure(active, simMgr, copied, idCollisions);
            List<OWLOntology> incomingRoots = new ArrayList<>();
            List<String> simulatedSources = new ArrayList<>();
            for (IncomingOntology inc : incomingList) {
                simulatedSources.add(inc.label());
                incomingRoots.add(copyOntologyClosure(inc.ontology(), simMgr, copied, idCollisions));
            }

            IRI syntheticIri = IRI.create("urn:protege-mcp:merge-simulation");
            OWLOntology syntheticRoot = simMgr.createOntology(new OWLOntologyID(syntheticIri, null));
            addImportIfHasIri(simMgr, df, syntheticRoot, activeCopy);
            for (OWLOntology incRoot : incomingRoots) {
                addImportIfHasIri(simMgr, df, syntheticRoot, incRoot);
            }

            Map<String, Object> frameworkConflicts = withIdCollisionHazards(
                    ImportGraphAnalysisService.analyzeFrameworkConflicts(syntheticRoot), idCollisions);

            Set<OWLOntology> activeClosure = activeCopy.getImportsClosure();
            Set<OWLOntology> incomingClosure = new LinkedHashSet<>();
            for (OWLOntology incRoot : incomingRoots) {
                incomingClosure.addAll(incRoot.getImportsClosure());
            }

            Map<String, Set<String>> activeTypes = collectEntityTypesByIri(activeClosure);
            Map<String, Set<String>> incomingTypes = collectEntityTypesByIri(incomingClosure);

            List<Map<String, Object>> sharedIris = new ArrayList<>();
            List<Map<String, Object>> punningConflicts = new ArrayList<>();
            for (Map.Entry<String, Set<String>> entry : activeTypes.entrySet()) {
                String iri = entry.getKey();
                Set<String> incT = incomingTypes.get(iri);
                if (incT == null) {
                    continue;
                }
                Set<String> actT = entry.getValue();
                Set<String> combined = new LinkedHashSet<>(actT);
                combined.addAll(incT);
                boolean punning = combined.size() > 1;
                if (sharedIris.size() < MAX_REPORTED_CONFLICTS) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("iri", iri);
                    row.put("active_types", List.copyOf(actT));
                    row.put("incoming_types", List.copyOf(incT));
                    row.put("punning_conflict", punning);
                    sharedIris.add(row);
                }
                if (punning && punningConflicts.size() < MAX_REPORTED_CONFLICTS) {
                    punningConflicts.add(Map.of(
                            "iri", iri,
                            "active_types", List.copyOf(actT),
                            "incoming_types", List.copyOf(incT)));
                }
            }

            List<Map<String, Object>> domainRangeDivergences = computeDomainRangeDivergences(
                    activeClosure, incomingClosure, simMgr);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("simulated_sources", simulatedSources);
            out.put("merged_ontology_count", syntheticRoot.getImportsClosure().size());
            out.put("framework_conflicts", frameworkConflicts);
            out.put("shared_iris", sharedIris);
            out.put("shared_iri_count", sharedIris.size());
            out.put("punning_conflicts", punningConflicts);
            out.put("domain_range_divergences", domainRangeDivergences);

            boolean reasonerIssue = false;
            if (reasonerFactory != null) {
                Map<String, Object> reasoning = runMergeReasoningCheck(
                        activeCopy, syntheticRoot, reasonerFactory);
                out.put("reasoning", reasoning);
                boolean mergedConsistent = Boolean.TRUE.equals(reasoning.get("merged_consistent"));
                List<?> newUnsat = (List<?>) reasoning.getOrDefault("new_unsatisfiable_classes", List.of());
                reasonerIssue = !mergedConsistent || !newUnsat.isEmpty();
            } else {
                out.put("reasoning", Map.of("checked", false));
            }

            Object hazardsObj = frameworkConflicts.get("cross_framework_hazards");
            boolean hasHazards = hazardsObj instanceof List<?> list && !list.isEmpty();
            Object collisionsObj = frameworkConflicts.get("label_collisions");
            boolean hasCollisions = collisionsObj instanceof List<?> list && !list.isEmpty();
            boolean reviewRequired = hasHazards || hasCollisions
                    || !punningConflicts.isEmpty() || !domainRangeDivergences.isEmpty() || reasonerIssue;
            out.put("review_required", reviewRequired);
            return out;
        } catch (OWLOntologyCreationException e) {
            throw new IllegalStateException("Failed to simulate framework merge: " + e.getMessage(), e);
        }
    }

    private static Map<String, Object> runMergeReasoningCheck(OWLOntology activeCopy,
            OWLOntology syntheticRoot, OWLReasonerFactory reasonerFactory) {
        TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Bridge reasoning cancelled"));
        try {
            OWLReasoner baseReasoner = tracking.createNonBufferingReasoner(activeCopy);
            boolean baseConsistent = baseReasoner.isConsistent();
            Set<String> baseUnsat = new TreeSet<>();
            if (baseConsistent) {
                for (OWLClass c : baseReasoner.getUnsatisfiableClasses().getEntities()) {
                    if (!c.isOWLNothing()) {
                        baseUnsat.add(c.getIRI().toString());
                    }
                }
            }

            OWLReasoner mergedReasoner = tracking.createNonBufferingReasoner(syntheticRoot);
            boolean mergedConsistent = mergedReasoner.isConsistent();
            Set<String> mergedUnsat = new TreeSet<>();
            List<String> newUnsat = new ArrayList<>();
            if (mergedConsistent) {
                for (OWLClass c : mergedReasoner.getUnsatisfiableClasses().getEntities()) {
                    if (!c.isOWLNothing()) {
                        String iri = c.getIRI().toString();
                        mergedUnsat.add(iri);
                        if (!baseUnsat.contains(iri) && newUnsat.size() < MAX_UNSAT_CLASSES) {
                            newUnsat.add(iri);
                        }
                    }
                }
            }

            Map<String, Object> reasoning = new LinkedHashMap<>();
            reasoning.put("checked", true);
            reasoning.put("baseline_consistent", baseConsistent);
            reasoning.put("merged_consistent", mergedConsistent);
            reasoning.put("baseline_unsatisfiable_count", baseUnsat.size());
            reasoning.put("merged_unsatisfiable_count", mergedUnsat.size());
            reasoning.put("new_unsatisfiable_classes", newUnsat);
            return reasoning;
        } finally {
            tracking.disposeAll();
        }
    }

    // ---- 2. Compile / Preview Bridge Module ----

    public static BridgeBuildResult compileBridge(
            String bridgeOntologyIri,
            String bridgeVersionIri,
            List<String> importIris,
            OWLOntology active,
            List<OWLOntology> extraContextOntologies,
            List<MappingInput> mappings,
            String exactMatchAxiom,
            List<ComplexAlignmentInput> alignments,
            OWLReasonerFactory reasonerFactory) {
        return compileBridge(bridgeOntologyIri, bridgeVersionIri, importIris, active,
                extraContextOntologies, mappings, exactMatchAxiom, alignments,
                reasonerFactory, Map.of());
    }

    public static BridgeBuildResult compileBridge(
            String bridgeOntologyIri,
            String bridgeVersionIri,
            List<String> importIris,
            OWLOntology active,
            List<OWLOntology> extraContextOntologies,
            List<MappingInput> mappings,
            String exactMatchAxiom,
            List<ComplexAlignmentInput> alignments,
            OWLReasonerFactory reasonerFactory,
            Map<String, String> prefixMap) {
        if (bridgeOntologyIri == null || bridgeOntologyIri.isBlank()) {
            throw new IllegalArgumentException("bridge_ontology_iri is required");
        }
        String exactMode = normalizeExactMatchMode(exactMatchAxiom);

        OWLOntologyManager mgr = OwlManagers.create();
        OWLDataFactory df = mgr.getOWLDataFactory();
        try {
            Map<OWLOntology, OWLOntology> copied = new LinkedHashMap<>();
            List<OWLOntology> contextRoots = new ArrayList<>();
            List<String> contextCollisions = new ArrayList<>();
            if (active != null) {
                contextRoots.add(copyOntologyClosure(active, mgr, copied, contextCollisions));
            }
            if (extraContextOntologies != null) {
                for (OWLOntology extra : extraContextOntologies) {
                    if (extra != null) {
                        contextRoots.add(copyOntologyClosure(extra, mgr, copied, contextCollisions));
                    }
                }
            }

            OWLOntologyID bridgeId = (bridgeVersionIri != null && !bridgeVersionIri.isBlank())
                    ? new OWLOntologyID(IRI.create(bridgeOntologyIri.trim()), IRI.create(bridgeVersionIri.trim()))
                    : new OWLOntologyID(IRI.create(bridgeOntologyIri.trim()), null);
            OWLOntology bridge = mgr.createOntology(bridgeId);

            Set<String> effectiveImports = new LinkedHashSet<>();
            if (importIris != null) {
                for (String imp : importIris) {
                    if (imp != null && !imp.isBlank()) {
                        effectiveImports.add(imp.trim());
                    }
                }
            }
            for (String imp : effectiveImports) {
                mgr.applyChange(new AddImport(bridge, df.getOWLImportsDeclaration(IRI.create(imp))));
            }

            Set<OWLOntology> combinedClosure = new LinkedHashSet<>();
            for (OWLOntology root : contextRoots) {
                combinedClosure.addAll(root.getImportsClosure());
            }
            combinedClosure.add(bridge);

            // Synthetic context ontology importing contextRoots so HeadlessEntitySupport resolves all entities
            OWLOntology parserContext = mgr.createOntology(
                    new OWLOntologyID(IRI.create("urn:protege-mcp:bridge-parser-context"), null));
            for (OWLOntology root : contextRoots) {
                addImportIfHasIri(mgr, df, parserContext, root);
            }

            Map<String, Set<String>> knownTypes = collectEntityTypesByIri(combinedClosure);

            List<Map<String, Object>> compiledAxioms = new ArrayList<>();
            List<Map<String, Object>> skippedMappings = new ArrayList<>();
            List<Map<String, Object>> reviewFlaggedMappings = new ArrayList<>();
            Set<OWLAxiom> generatedAxioms = new LinkedHashSet<>();

            if (mappings != null) {
                for (MappingInput m : mappings) {
                    compileOneMapping(m, exactMode, knownTypes, prefixMap, df, combinedClosure,
                            generatedAxioms, compiledAxioms, skippedMappings, reviewFlaggedMappings);
                }
            }

            if (alignments != null) {
                for (ComplexAlignmentInput align : alignments) {
                    compileOneAlignment(align, parserContext, combinedClosure, df,
                            generatedAxioms, compiledAxioms);
                }
            }

            for (OWLAxiom ax : generatedAxioms) {
                mgr.applyChange(new AddAxiom(bridge, ax));
            }

            // Build combined validation closure without mutating source ontologies
            Map<String, Object> validation = new LinkedHashMap<>();
            boolean reasonerIssue = false;
            if (reasonerFactory != null) {
                addImportIfHasIri(mgr, df, parserContext, bridge);
                TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Bridge reasoning cancelled"));
                try {
                    OWLReasoner r = tracking.createNonBufferingReasoner(parserContext);
                    boolean consistent = r.isConsistent();
                    List<String> unsat = new ArrayList<>();
                    if (consistent) {
                        for (OWLClass c : r.getUnsatisfiableClasses().getEntities()) {
                            if (!c.isOWLNothing() && unsat.size() < MAX_UNSAT_CLASSES) {
                                unsat.add(c.getIRI().toString());
                            }
                        }
                    }
                    validation.put("checked", true);
                    validation.put("consistent", consistent);
                    validation.put("unsatisfiable_classes", unsat);
                    reasonerIssue = !consistent || !unsat.isEmpty();
                } finally {
                    tracking.disposeAll();
                }
            } else {
                validation.put("checked", false);
            }

            List<String> layeringIssues = checkImportLayering(
                    bridgeOntologyIri.trim(), bridgeVersionIri, effectiveImports,
                    copied.keySet(), generatedAxioms);
            boolean importLayeringOk = layeringIssues.isEmpty();

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("bridge_ontology_iri", bridgeOntologyIri.trim());
            if (bridgeVersionIri != null && !bridgeVersionIri.isBlank()) {
                response.put("bridge_version_iri", bridgeVersionIri.trim());
            }
            response.put("imports", List.copyOf(effectiveImports));
            response.put("import_layering_ok", importLayeringOk);
            if (!layeringIssues.isEmpty()) {
                response.put("import_layering_issues", layeringIssues);
            }
            response.put("axiom_count", generatedAxioms.size());
            putBoundedList(response, "compiled_axioms", "compiled_axioms_truncated", compiledAxioms);
            putBoundedList(response, "skipped_mappings", "skipped_mappings_truncated", skippedMappings);
            putBoundedList(response, "review_flagged_mappings",
                    "review_flagged_mappings_truncated", reviewFlaggedMappings);
            response.put("validation", validation);
            response.put("review_required",
                    !importLayeringOk || !skippedMappings.isEmpty()
                            || !reviewFlaggedMappings.isEmpty() || reasonerIssue
                            // Context ontologies sharing an IRI but differing in content/version are both
                            // kept (never merged by ID); the ambiguity itself needs a human look.
                            || !contextCollisions.isEmpty());
            return new BridgeBuildResult(bridge, response);
        } catch (OWLOntologyCreationException e) {
            throw new IllegalStateException("Failed to compile bridge module: " + e.getMessage(), e);
        }
    }

    private static void putBoundedList(Map<String, Object> response, String field,
            String truncatedField, List<Map<String, Object>> items) {
        if (items.size() > MAX_RETURNED_ITEMS) {
            response.put(field, List.copyOf(items.subList(0, MAX_RETURNED_ITEMS)));
            response.put(truncatedField, items.size() - MAX_RETURNED_ITEMS);
        } else {
            response.put(field, items);
        }
    }

    private static List<String> checkImportLayering(
            String bridgeOntologyIri,
            String bridgeVersionIri,
            Set<String> effectiveImports,
            Set<OWLOntology> combinedClosure,
            Set<OWLAxiom> generatedAxioms) {
        Set<String> bridgeIris = new LinkedHashSet<>();
        bridgeIris.add(bridgeOntologyIri);
        if (bridgeVersionIri != null && !bridgeVersionIri.isBlank()) {
            bridgeIris.add(bridgeVersionIri.trim());
        }

        List<String> issues = new ArrayList<>();
        for (String imp : effectiveImports) {
            if (bridgeIris.contains(imp)) {
                issues.add("self_import: " + imp);
            }
        }

        Set<OWLOntology> importedClosure = new LinkedHashSet<>();
        for (OWLOntology ont : combinedClosure) {
            OWLOntologyID id = ont.getOntologyID();
            String ontIri = id.getOntologyIRI().isPresent() ? id.getOntologyIRI().get().toString() : null;
            String verIri = id.getVersionIRI().isPresent() ? id.getVersionIRI().get().toString() : null;
            if ((ontIri != null && effectiveImports.contains(ontIri))
                    || (verIri != null && effectiveImports.contains(verIri))) {
                importedClosure.addAll(ont.getImportsClosure());
            }
        }

        for (OWLOntology impOnt : importedClosure) {
            String sourceLabel = impOnt.getOntologyID().getOntologyIRI().isPresent()
                    ? impOnt.getOntologyID().getOntologyIRI().get().toString()
                    : "(anonymous)";
            for (org.semanticweb.owlapi.model.OWLImportsDeclaration decl : impOnt.getImportsDeclarations()) {
                String target = decl.getIRI().toString();
                if (bridgeIris.contains(target)) {
                    issues.add("import_cycle: " + sourceLabel + " imports " + target);
                }
            }
        }

        Set<IRI> importedSignature = new LinkedHashSet<>();
        for (OWLOntology impOnt : importedClosure) {
            for (OWLEntity e : impOnt.getSignature()) {
                importedSignature.add(e.getIRI());
            }
        }

        Set<String> unimportedIris = new java.util.TreeSet<>();
        for (OWLAxiom ax : generatedAxioms) {
            if (ax.isLogicalAxiom()) {
                for (OWLEntity e : ax.getAxiomWithoutAnnotations().getSignature()) {
                    if (!e.isBuiltIn() && !importedSignature.contains(e.getIRI())) {
                        unimportedIris.add(e.getIRI().toString());
                    }
                }
            } else if (ax instanceof org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom ann) {
                if (ann.getSubject() instanceof IRI subj && !importedSignature.contains(subj)) {
                    unimportedIris.add(subj.toString());
                }
                if (ann.getValue() instanceof IRI val && !importedSignature.contains(val)) {
                    unimportedIris.add(val.toString());
                }
            }
        }
        for (String iri : unimportedIris) {
            if (issues.size() >= 200) {
                break;
            }
            issues.add("unimported_entity: " + iri);
        }
        return issues.size() > 200 ? List.copyOf(issues.subList(0, 200)) : List.copyOf(issues);
    }

    private static void compileOneMapping(
            MappingInput m,
            String exactMode,
            Map<String, Set<String>> knownTypes,
            Map<String, String> prefixMap,
            OWLDataFactory df,
            Set<OWLOntology> combinedClosure,
            Set<OWLAxiom> generatedAxioms,
            List<Map<String, Object>> compiledAxioms,
            List<Map<String, Object>> skippedMappings,
            List<Map<String, Object>> reviewFlaggedMappings) {
        if (m == null || isBlank(m.subjectId()) || isBlank(m.predicateId()) || isBlank(m.objectId())) {
            skippedMappings.add(Map.of(
                    "subject_id", m == null || m.subjectId() == null ? "" : m.subjectId(),
                    "predicate_id", m == null || m.predicateId() == null ? "" : m.predicateId(),
                    "object_id", m == null || m.objectId() == null ? "" : m.objectId(),
                    "reason", "Missing subject_id, predicate_id, or object_id"));
            return;
        }
        String subj = expandCurieOrIri(m.subjectId().trim(), combinedClosure, prefixMap);
        String obj = expandCurieOrIri(m.objectId().trim(), combinedClosure, prefixMap);
        String pred = normalizeMappingPredicate(m.predicateId().trim());

        Set<OWLAnnotation> anns = buildMappingAnnotations(df, m);

        if ("skos:closeMatch".equals(pred) || "skos:relatedMatch".equals(pred)) {
            OWLAnnotationProperty prop = df.getOWLAnnotationProperty(IRI.create(expandMappingPredicateIri(pred)));
            OWLAxiom ax = df.getOWLAnnotationAssertionAxiom(prop, IRI.create(subj), IRI.create(obj));
            recordAxiom(ax, anns, "mapping_annotation", combinedClosure, generatedAxioms, compiledAxioms);
            reviewFlaggedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Weak/associative match emitted as annotation only"));
            return;
        }

        String kind = inferSharedEntityKind(knownTypes.get(subj), knownTypes.get(obj));
        if ("incompatible".equals(kind)) {
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Incompatible entity types between subject and object"));
            return;
        }
        if ("unknown".equals(kind)) {
            // Never guess "class" for an IRI nobody declares: a typo'd full IRI would silently mint fresh
            // classes, and an undeclared individual/property would be punned as a class.
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Subject or object is not declared in the loaded ontologies, so its entity "
                            + "type cannot be determined (misspelled IRI?)"));
            return;
        }
        if ("owl:disjointWith".equals(pred)) {
            if (!"class".equals(kind)) {
                skippedMappings.add(Map.of(
                        "subject_id", subj,
                        "predicate_id", pred,
                        "object_id", obj,
                        "reason", "owl:disjointWith applies to classes; both sides are " + kind));
                return;
            }
            OWLAxiom ax = df.getOWLDisjointClassesAxiom(df.getOWLClass(IRI.create(subj)), df.getOWLClass(IRI.create(obj)));
            recordAxiom(ax, anns, "mapping", combinedClosure, generatedAxioms, compiledAxioms);
            return;
        }
        if ("annotation_property".equals(kind) || "datatype".equals(kind)) {
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Mappings between " + kind + " entities are not compiled to OWL axioms"));
            return;
        }

        if ("skos:exactMatch".equals(pred) && "annotation_only".equals(exactMode)) {
            OWLAnnotationProperty prop = df.getOWLAnnotationProperty(
                    IRI.create("http://www.w3.org/2004/02/skos/core#exactMatch"));
            OWLAxiom ax = df.getOWLAnnotationAssertionAxiom(prop, IRI.create(subj), IRI.create(obj));
            recordAxiom(ax, anns, "mapping_annotation", combinedClosure, generatedAxioms, compiledAxioms);
            return;
        }

        boolean wantEquiv = "owl:equivalentClass".equals(pred)
                || "owl:equivalentProperty".equals(pred)
                || ("skos:exactMatch".equals(pred) && "equivalent".equals(exactMode));
        boolean wantSub = "rdfs:subClassOf".equals(pred)
                || "skos:broadMatch".equals(pred)
                || ("skos:exactMatch".equals(pred) && "subclass".equals(exactMode));
        boolean wantSuper = "skos:narrowMatch".equals(pred);

        if (!wantEquiv && !wantSub && !wantSuper) {
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Unsupported mapping predicate '" + pred + "'"));
            return;
        }

        OWLAxiom ax;
        if ("individual".equals(kind) && !wantEquiv) {
            skippedMappings.add(Map.of(
                    "subject_id", subj,
                    "predicate_id", pred,
                    "object_id", obj,
                    "reason", "Individuals can only be equated (SameIndividual); '" + pred
                            + "' is a subsumption"));
            return;
        }
        switch (kind) {
            case "individual" -> ax = df.getOWLSameIndividualAxiom(
                    df.getOWLNamedIndividual(IRI.create(subj)), df.getOWLNamedIndividual(IRI.create(obj)));
            case "object_property" -> {
                OWLObjectProperty sp = df.getOWLObjectProperty(IRI.create(subj));
                OWLObjectProperty op = df.getOWLObjectProperty(IRI.create(obj));
                if (wantEquiv) ax = df.getOWLEquivalentObjectPropertiesAxiom(sp, op);
                else if (wantSub) ax = df.getOWLSubObjectPropertyOfAxiom(sp, op);
                else ax = df.getOWLSubObjectPropertyOfAxiom(op, sp);
            }
            case "data_property" -> {
                OWLDataProperty sp = df.getOWLDataProperty(IRI.create(subj));
                OWLDataProperty op = df.getOWLDataProperty(IRI.create(obj));
                if (wantEquiv) ax = df.getOWLEquivalentDataPropertiesAxiom(sp, op);
                else if (wantSub) ax = df.getOWLSubDataPropertyOfAxiom(sp, op);
                else ax = df.getOWLSubDataPropertyOfAxiom(op, sp);
            }
            default -> {
                OWLClass sc = df.getOWLClass(IRI.create(subj));
                OWLClass oc = df.getOWLClass(IRI.create(obj));
                if (wantEquiv) ax = df.getOWLEquivalentClassesAxiom(sc, oc);
                else if (wantSub) ax = df.getOWLSubClassOfAxiom(sc, oc);
                else ax = df.getOWLSubClassOfAxiom(oc, sc);
            }
        }
        recordAxiom(ax, anns, "mapping", combinedClosure, generatedAxioms, compiledAxioms);
    }

    private static void compileOneAlignment(
            ComplexAlignmentInput align,
            OWLOntology parserContext,
            Set<OWLOntology> combinedClosure,
            OWLDataFactory df,
            Set<OWLAxiom> generatedAxioms,
            List<Map<String, Object>> compiledAxioms) {
        if (align == null || isBlank(align.kind()) || isBlank(align.lhs()) || isBlank(align.rhs())) {
            throw new IllegalArgumentException("Complex alignment requires non-blank kind, lhs, and rhs.");
        }
        String kind = align.kind().trim().toLowerCase(Locale.ROOT);
        Set<OWLAnnotation> anns = buildAlignmentAnnotations(df, align);

        OWLAxiom ax = switch (kind) {
            case "sub_class_of" -> df.getOWLSubClassOfAxiom(
                    parseCls(parserContext, combinedClosure, align.lhs()),
                    parseCls(parserContext, combinedClosure, align.rhs()));
            case "equivalent_to" -> df.getOWLEquivalentClassesAxiom(
                    parseCls(parserContext, combinedClosure, align.lhs()),
                    parseCls(parserContext, combinedClosure, align.rhs()));
            case "disjoint_with" -> df.getOWLDisjointClassesAxiom(
                    parseCls(parserContext, combinedClosure, align.lhs()),
                    parseCls(parserContext, combinedClosure, align.rhs()));
            case "sub_property_of" -> df.getOWLSubObjectPropertyOfAxiom(
                    parseObjProp(parserContext, combinedClosure, align.lhs(), df),
                    parseObjProp(parserContext, combinedClosure, align.rhs(), df));
            case "equivalent_property" -> df.getOWLEquivalentObjectPropertiesAxiom(
                    parseObjProp(parserContext, combinedClosure, align.lhs(), df),
                    parseObjProp(parserContext, combinedClosure, align.rhs(), df));
            case "inverse_of" -> df.getOWLInverseObjectPropertiesAxiom(
                    parseObjProp(parserContext, combinedClosure, align.lhs(), df),
                    parseObjProp(parserContext, combinedClosure, align.rhs(), df));
            case "property_chain" -> {
                String[] parts = align.lhs().split("\\s+o\\s+");
                if (parts.length < 2) {
                    throw new IllegalArgumentException(
                            "property_chain lhs must contain ' o ' separating >= 2 properties: " + align.lhs());
                }
                List<OWLObjectPropertyExpression> chain = new ArrayList<>();
                for (String p : parts) {
                    chain.add(parseObjProp(parserContext, combinedClosure, p, df));
                }
                OWLObjectPropertyExpression target = parseObjProp(parserContext, combinedClosure, align.rhs(), df);
                yield df.getOWLSubPropertyChainOfAxiom(chain, target);
            }
            default -> throw new IllegalArgumentException("Unsupported alignment kind: '" + align.kind() + "'");
        };
        recordAxiom(ax, anns, "complex_alignment", combinedClosure, generatedAxioms, compiledAxioms);
    }

    private static OWLObjectPropertyExpression parseObjProp(OWLOntology ctx, Set<OWLOntology> closure,
            String raw, OWLDataFactory df) {
        String s = raw.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("inverse(") && s.endsWith(")")) {
            String inner = s.substring("inverse(".length(), s.length() - 1).trim();
            return df.getOWLObjectInverseOf(
                    HeadlessEntitySupport.resolveEntity(ctx, closure, inner,
                            EntityType.OBJECT_PROPERTY, false, false));
        }
        return HeadlessEntitySupport.resolveEntity(ctx, closure, s,
                EntityType.OBJECT_PROPERTY, false, false);
    }

    private static OWLClassExpression parseCls(OWLOntology ctx, Set<OWLOntology> closure, String expr) {
        return HeadlessEntitySupport.parseClassExpression(ctx, closure, expr.trim(), false);
    }

    private static void recordAxiom(OWLAxiom base, Set<OWLAnnotation> anns, String origin,
            Set<OWLOntology> closure, Set<OWLAxiom> generatedAxioms,
            List<Map<String, Object>> compiledAxioms) {
        OWLAxiom ax = anns.isEmpty() ? base : base.getAnnotatedAxiom(anns);
        if (generatedAxioms.add(ax)) {
            Map<String, Object> rendered = LogicalRenderingService.renderAxiom(ax, closure);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("origin", origin);
            row.put("axiom_type", ax.getAxiomType().getName());
            row.put("manchester", rendered.get("manchester"));
            compiledAxioms.add(row);
        }
    }

    private static Set<OWLAnnotation> buildMappingAnnotations(OWLDataFactory df, MappingInput m) {
        Set<OWLAnnotation> anns = new LinkedHashSet<>();
        if (!isBlank(m.justification())) {
            anns.add(df.getOWLAnnotation(
                    df.getOWLAnnotationProperty(IRI.create("http://purl.org/dc/terms/source")),
                    df.getOWLLiteral(m.justification().trim())));
        }
        if (!isBlank(m.comment())) {
            anns.add(df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral(m.comment().trim())));
        }
        if (m.confidence() != null) {
            anns.add(df.getOWLAnnotation(
                    df.getOWLAnnotationProperty(IRI.create("https://w3id.org/sssom/confidence")),
                    df.getOWLLiteral(m.confidence())));
        }
        return anns;
    }

    private static Set<OWLAnnotation> buildAlignmentAnnotations(OWLDataFactory df, ComplexAlignmentInput align) {
        Set<OWLAnnotation> anns = new LinkedHashSet<>();
        if (!isBlank(align.source())) {
            anns.add(df.getOWLAnnotation(
                    df.getOWLAnnotationProperty(IRI.create("http://purl.org/dc/terms/source")),
                    df.getOWLLiteral(align.source().trim())));
        }
        if (!isBlank(align.comment())) {
            anns.add(df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral(align.comment().trim())));
        }
        return anns;
    }

    private static String normalizeExactMatchMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "equivalent";
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if ("equivalent".equals(norm) || "subclass".equals(norm) || "annotation_only".equals(norm)) {
            return norm;
        }
        throw new IllegalArgumentException(
                "exact_match_axiom must be 'equivalent', 'subclass', or 'annotation_only' (got '" + raw + "').");
    }

    private static String normalizeMappingPredicate(String p) {
        return switch (p) {
            case "http://www.w3.org/2004/02/skos/core#exactMatch" -> "skos:exactMatch";
            case "http://www.w3.org/2004/02/skos/core#broadMatch" -> "skos:broadMatch";
            case "http://www.w3.org/2004/02/skos/core#narrowMatch" -> "skos:narrowMatch";
            case "http://www.w3.org/2004/02/skos/core#closeMatch" -> "skos:closeMatch";
            case "http://www.w3.org/2004/02/skos/core#relatedMatch" -> "skos:relatedMatch";
            case "http://www.w3.org/2002/07/owl#equivalentClass" -> "owl:equivalentClass";
            case "http://www.w3.org/2002/07/owl#equivalentProperty" -> "owl:equivalentProperty";
            case "http://www.w3.org/2002/07/owl#disjointWith" -> "owl:disjointWith";
            case "http://www.w3.org/2000/01/rdf-schema#subClassOf" -> "rdfs:subClassOf";
            default -> p;
        };
    }

    private static String expandMappingPredicateIri(String pred) {
        return switch (pred) {
            case "skos:closeMatch" -> "http://www.w3.org/2004/02/skos/core#closeMatch";
            case "skos:relatedMatch" -> "http://www.w3.org/2004/02/skos/core#relatedMatch";
            default -> pred;
        };
    }

    private static String expandCurieOrIri(String raw, Set<OWLOntology> closure, Map<String, String> prefixMap) {
        if (raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("urn:")) {
            return raw;
        }
        if (prefixMap != null && !prefixMap.isEmpty()) {
            int colon = raw.indexOf(':');
            if (colon > 0 && colon < raw.length() - 1) {
                String prefix = raw.substring(0, colon);
                String base = prefixMap.get(prefix);
                if (base != null && !base.isBlank()) {
                    return base + raw.substring(colon + 1);
                }
            }
        }
        OWLEntity found = closure.isEmpty() ? null
                : HeadlessEntitySupport.resolveEntity(closure.iterator().next(), closure, raw, null, false, false);
        return found != null ? found.getIRI().toString() : raw;
    }

    private static String inferSharedEntityKind(Set<String> subjTypes, Set<String> objTypes) {
        if (subjTypes == null || objTypes == null || subjTypes.isEmpty() || objTypes.isEmpty()) {
            return "unknown";
        }
        Set<String> common = new LinkedHashSet<>(subjTypes);
        common.retainAll(objTypes);
        if (common.isEmpty()) {
            return "incompatible";
        }
        for (String kind : List.of("class", "object_property", "data_property", "individual",
                "annotation_property", "datatype")) {
            if (common.contains(kind)) {
                return kind;
            }
        }
        return "unknown";
    }

    // ---- Shared Helpers ----

    private static OWLOntology copyOntologyClosure(OWLOntology root, OWLOntologyManager targetMgr,
            Map<OWLOntology, OWLOntology> copied, List<String> idCollisions)
            throws OWLOntologyCreationException {
        OWLOntology existing = copied.get(root);
        if (existing != null) {
            return existing;
        }
        Map<OWLOntology, OWLOntology> newlyCopied = new LinkedHashMap<>();
        for (OWLOntology member : root.getImportsClosure()) {
            if (copied.containsKey(member)) {
                continue;
            }
            OWLOntologyID id = member.getOntologyID();
            if (id.isAnonymous()) {
                id = new OWLOntologyID(IRI.create("urn:protege-mcp:anon:" + copied.size()), null);
            } else if (targetMgr.contains(id)) {
                OWLOntology sameIdCopy = targetMgr.getOntology(id);
                // OWLOntologyManager.contains/getOntology match on the ontology IRI alone, so two distinct
                // sources (e.g. different versions of the same upstream) would collapse onto one copy and
                // the later one's axioms would be dropped unexamined. Reuse only a genuinely identical
                // ontology; otherwise keep both and surface the collision for review.
                if (sameIdCopy != null && sameOntology(sameIdCopy, member)) {
                    copied.put(member, sameIdCopy);
                    continue;
                }
                idCollisions.add(describeCollision(member, sameIdCopy));
                id = new OWLOntologyID(IRI.create("urn:protege-mcp:dup:" + copied.size() + ":"
                        + id.getOntologyIRI().get()), null);
            }
            OWLOntology copy = targetMgr.createOntology(id);
            targetMgr.addAxioms(copy, member.getAxioms());
            for (OWLAnnotation ann : member.getAnnotations()) {
                targetMgr.applyChange(new AddOntologyAnnotation(copy, ann));
            }
            copied.put(member, copy);
            newlyCopied.put(member, copy);
        }
        // Keep the import structure: without these declarations the copy's imports closure collapses to
        // itself, so every later closure-based step (entity typing, punning/divergence analysis,
        // reasoning, mapping resolution) silently ignores everything the compared ontologies import.
        OWLDataFactory df = targetMgr.getOWLDataFactory();
        for (Map.Entry<OWLOntology, OWLOntology> entry : newlyCopied.entrySet()) {
            for (OWLOntology directImport : entry.getKey().getDirectImports()) {
                OWLOntology importCopy = copied.get(directImport);
                if (importCopy == null) {
                    continue;
                }
                IRI target = importCopy.getOntologyID().getDefaultDocumentIRI().orNull();
                if (target != null) {
                    targetMgr.applyChange(new AddImport(entry.getValue(),
                            df.getOWLImportsDeclaration(target)));
                }
            }
        }
        return copied.get(root);
    }

    private static boolean sameOntology(OWLOntology existing, OWLOntology candidate) {
        return existing.getOntologyID().equals(candidate.getOntologyID())
                && existing.getAxioms().equals(candidate.getAxioms())
                && existing.getAnnotations().equals(candidate.getAnnotations());
    }

    private static String describeCollision(OWLOntology member, OWLOntology existing) {
        String version = member.getOntologyID().getVersionIRI().isPresent()
                ? member.getOntologyID().getVersionIRI().get().toString() : "none";
        String existingVersion = existing == null || !existing.getOntologyID().getVersionIRI().isPresent()
                ? "none" : existing.getOntologyID().getVersionIRI().get().toString();
        return member.getOntologyID().getOntologyIRI().isPresent()
                ? member.getOntologyID().getOntologyIRI().get() + " (version " + existingVersion + " vs "
                        + version + ")"
                : String.valueOf(member.getOntologyID());
    }

    /** Append a review-required hazard for ontologies that share an IRI but differ in content/version. */
    private static Map<String, Object> withIdCollisionHazards(Map<String, Object> frameworkConflicts,
            List<String> idCollisions) {
        if (idCollisions.isEmpty()) {
            return frameworkConflicts;
        }
        Map<String, Object> out = new LinkedHashMap<>(frameworkConflicts);
        List<Object> hazards = new ArrayList<>();
        if (frameworkConflicts.get("cross_framework_hazards") instanceof List<?> existing) {
            hazards.addAll(existing);
        }
        Map<String, Object> hazard = new LinkedHashMap<>();
        hazard.put("kind", "same_ontology_iri_different_content");
        hazard.put("review_required", true);
        hazard.put("frameworks", List.of());
        hazard.put("subjects", List.copyOf(idCollisions));
        hazards.add(hazard);
        out.put("cross_framework_hazards", hazards);
        out.put("clean", false);
        return out;
    }

    private static void addImportIfHasIri(OWLOntologyManager mgr, OWLDataFactory df,
            OWLOntology target, OWLOntology imported) {
        var opt = imported.getOntologyID().getOntologyIRI();
        if (opt.isPresent()) {
            mgr.applyChange(new AddImport(target, df.getOWLImportsDeclaration(opt.get())));
        }
    }

    private static Map<String, Set<String>> collectEntityTypesByIri(Set<OWLOntology> closure) {
        Map<String, Set<String>> types = new LinkedHashMap<>();
        for (OWLOntology ont : closure) {
            for (OWLDeclarationAxiom decl : ont.getAxioms(org.semanticweb.owlapi.model.AxiomType.DECLARATION)) {
                OWLEntity e = decl.getEntity();
                if (e.isBuiltIn()) continue;
                String t = e.isOWLClass() ? "class"
                        : e.isOWLObjectProperty() ? "object_property"
                        : e.isOWLDataProperty() ? "data_property"
                        : e.isOWLAnnotationProperty() ? "annotation_property"
                        : e.isOWLNamedIndividual() ? "individual"
                        : e.isOWLDatatype() ? "datatype" : "entity";
                types.computeIfAbsent(e.getIRI().toString(), ignored -> new LinkedHashSet<>()).add(t);
            }
        }
        return types;
    }

    private static List<Map<String, Object>> computeDomainRangeDivergences(
            Set<OWLOntology> activeClosure, Set<OWLOntology> incomingClosure, OWLOntologyManager mgr) {
        List<Map<String, Object>> divergences = new ArrayList<>();
        Set<OWLOntology> combined = new LinkedHashSet<>(activeClosure);
        combined.addAll(incomingClosure);

        Set<OWLObjectProperty> activeObjProps = new LinkedHashSet<>();
        for (OWLOntology ont : activeClosure) {
            activeObjProps.addAll(ont.getObjectPropertiesInSignature());
        }
        for (OWLObjectProperty prop : activeObjProps) {
            if (prop.isBuiltIn()) continue;
            boolean inIncoming = false;
            for (OWLOntology ont : incomingClosure) {
                if (ont.containsObjectPropertyInSignature(prop.getIRI())) {
                    inIncoming = true;
                    break;
                }
            }
            if (!inIncoming) continue;
            Set<OWLClassExpression> actDom = new LinkedHashSet<>(EntitySearcher.getDomains(prop, activeClosure));
            Set<OWLClassExpression> incDom = new LinkedHashSet<>(EntitySearcher.getDomains(prop, incomingClosure));
            Set<OWLClassExpression> actRng = new LinkedHashSet<>(EntitySearcher.getRanges(prop, activeClosure));
            Set<OWLClassExpression> incRng = new LinkedHashSet<>(EntitySearcher.getRanges(prop, incomingClosure));
            boolean domDiff = !actDom.isEmpty() && !incDom.isEmpty() && !actDom.equals(incDom);
            boolean rngDiff = !actRng.isEmpty() && !incRng.isEmpty() && !actRng.equals(incRng);
            if ((domDiff || rngDiff) && divergences.size() < MAX_REPORTED_CONFLICTS) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("property_iri", prop.getIRI().toString());
                row.put("domain_divergent", domDiff);
                row.put("range_divergent", rngDiff);
                row.put("active_domains", actDom.stream().map(d -> HeadlessEntitySupport.renderObject(d, combined)).sorted().toList());
                row.put("incoming_domains", incDom.stream().map(d -> HeadlessEntitySupport.renderObject(d, combined)).sorted().toList());
                row.put("active_ranges", actRng.stream().map(r -> HeadlessEntitySupport.renderObject(r, combined)).sorted().toList());
                row.put("incoming_ranges", incRng.stream().map(r -> HeadlessEntitySupport.renderObject(r, combined)).sorted().toList());
                divergences.add(row);
            }
        }
        divergences.sort(Comparator.comparing(m -> String.valueOf(m.get("property_iri"))));
        return divergences;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
