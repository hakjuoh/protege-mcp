package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.qc.ImportGraphAnalysisService;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcStageReport;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologyAnnotation;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;

/**
 * The single OWLAPI-to-snapshot factory used by live, headless, and CLI crate paths.
 * Counts use the root document's own axioms (active-document scope, via
 * {@link OwlDocumentSignature}) so they agree with {@code summarize_ontology} run without
 * imports; closure rows mirror {@link ImportGraphAnalysisService#analyze}.
 */
public final class OntologySnapshotFactory {

    private static final String FOAF_NAME = "http://xmlns.com/foaf/0.1/name";
    private static final String FOAF_HOMEPAGE = "http://xmlns.com/foaf/0.1/homepage";
    private static final String SCHEMA_NAME_HTTP = "http://schema.org/name";
    private static final String SCHEMA_NAME_HTTPS = "https://schema.org/name";
    private static final String SKOS_PREF_LABEL = "http://www.w3.org/2004/02/skos/core#prefLabel";
    private static final Set<String> AGENT_ANNOTATION_PROPS = Set.of(
            CrateMetadataMapping.DCT_CREATOR, CrateMetadataMapping.DC_CREATOR,
            CrateMetadataMapping.DCT_CONTRIBUTOR, CrateMetadataMapping.DC_CONTRIBUTOR,
            CrateMetadataMapping.DCT_PUBLISHER, CrateMetadataMapping.DC_PUBLISHER);

    private OntologySnapshotFactory() {
    }

    /** Snapshot of {@code ontology} with no QC evidence. */
    public static OntologySnapshot snapshot(OWLOntology ontology) {
        return snapshot(ontology, null);
    }

    /** Snapshot of {@code ontology}, embedding QC evidence when {@code qc} is supplied. */
    public static OntologySnapshot snapshot(OWLOntology ontology, ProjectQcReport qc) {
        if (ontology == null) {
            throw new IllegalArgumentException("ontology must not be null");
        }
        OWLOntologyID id = ontology.getOntologyID();
        Map<String, Integer> entityTypes = new TreeMap<>();
        for (OWLEntity entity : OwlDocumentSignature.of(ontology)) {
            entityTypes.merge(entity.getEntityType().getName(), 1, Integer::sum);
        }
        OWLOntologyManager manager = ontology.getOWLOntologyManager();
        java.util.LinkedHashSet<String> directImportSet = new java.util.LinkedHashSet<>();
        for (OWLImportsDeclaration decl : ontology.getImportsDeclarations()) {
            OWLOntology resolved = manager == null ? null : manager.getImportedOntology(decl);
            String canonical = resolved != null
                    ? iriOrNull(resolved.getOntologyID().getOntologyIRI()) : null;
            directImportSet.add(canonical != null ? canonical : decl.getIRI().toString());
        }
        List<String> directImports = new ArrayList<>(directImportSet);
        directImports.sort(Comparator.naturalOrder());
        List<OntologyAnnotation> annotations = new ArrayList<>();
        for (OWLAnnotation annotation : ontology.getAnnotations()) {
            annotations.add(toAnnotation(annotation));
        }
        annotations.sort(Comparator.comparing(OntologyAnnotation::propertyIri)
                .thenComparing(OntologyAnnotation::literalValue,
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(OntologyAnnotation::iriValue,
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(OntologyAnnotation::language,
                        Comparator.nullsFirst(Comparator.naturalOrder())));
        return new OntologySnapshot(
                iriOrNull(id.getOntologyIRI()), iriOrNull(id.getVersionIRI()), id.isAnonymous(),
                ontology.getAxiomCount(), ontology.getLogicalAxiomCount(), entityTypes,
                entityTypes.values().stream().mapToInt(Integer::intValue).sum(),
                ontology.getAnnotations().size(), directImports, closureRows(ontology),
                annotations, qc == null ? null : qcEvidence(qc),
                extractAgentLabels(ontology, annotations));
    }

    /**
     * Resolve human-readable names for IRI-referenced agents (creators, contributors,
     * publishers) and any FOAF/schema.org named agents declared in the ontology or its
     * imports closure. Checks both annotation assertions and data-property assertions so
     * FOAF vocabularies work regardless of whether {@code foaf:name} is typed as an
     * annotation property or datatype property, and bridges {@code foaf:homepage} URLs
     * to the same individual's name.
     */
    private static Map<String, String> extractAgentLabels(OWLOntology root,
            List<OntologyAnnotation> headerAnnotations) {
        Set<String> referencedAgentIris = new LinkedHashSet<>();
        for (OntologyAnnotation ann : headerAnnotations) {
            if (!AGENT_ANNOTATION_PROPS.contains(ann.propertyIri())) {
                continue;
            }
            if (ann.isIri()) {
                referencedAgentIris.add(ann.iriValue());
            } else if (ann.isLiteral() && ann.literalValue() != null) {
                String trimmed = ann.literalValue().trim();
                if (trimmed.matches("^[A-Za-z][A-Za-z0-9+.-]*:\\S+$")) {
                    referencedAgentIris.add(trimmed);
                }
            }
        }
        // Per subject IRI, keep the highest-priority label (lower priority number wins).
        Map<String, LabelChoice> bestBySubject = new LinkedHashMap<>();
        Map<String, List<String>> homepagesBySubject = new LinkedHashMap<>();

        for (OWLOntology member : root.getImportsClosure()) {
            boolean isRoot = member == root;
            for (OWLAnnotationAssertionAxiom ax : member.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjectIri)) {
                    continue;
                }
                String subject = subjectIri.toString();
                String prop = ax.getProperty().getIRI().toString();
                if (FOAF_HOMEPAGE.equals(prop)) {
                    String url = ax.getValue().isIRI()
                            ? ax.getValue().asIRI().get().toString()
                            : ax.getValue().isLiteral()
                                    ? ax.getValue().asLiteral().get().getLiteral().trim() : null;
                    if (url != null && !url.isBlank()) {
                        homepagesBySubject.computeIfAbsent(subject, k -> new ArrayList<>()).add(url);
                    }
                    continue;
                }
                if (!ax.getValue().isLiteral()) {
                    continue;
                }
                int priority = labelPriority(prop, isRoot, referencedAgentIris.contains(subject));
                if (priority < 0) {
                    continue;
                }
                OWLLiteral lit = ax.getValue().asLiteral().get();
                recordLabel(bestBySubject, subject, lit.getLiteral(),
                        lit.getLang().isEmpty() ? null : lit.getLang(), priority);
            }
            for (OWLDataPropertyAssertionAxiom ax : member.getAxioms(AxiomType.DATA_PROPERTY_ASSERTION)) {
                if (ax.getSubject().isAnonymous() || ax.getProperty().isAnonymous()) {
                    continue;
                }
                String subject = ax.getSubject().asOWLNamedIndividual().getIRI().toString();
                String prop = ax.getProperty().asOWLDataProperty().getIRI().toString();
                OWLLiteral lit = ax.getObject();
                if (FOAF_HOMEPAGE.equals(prop)) {
                    String url = lit.getLiteral().trim();
                    if (!url.isBlank()) {
                        homepagesBySubject.computeIfAbsent(subject, k -> new ArrayList<>()).add(url);
                    }
                    continue;
                }
                int priority = labelPriority(prop, isRoot, referencedAgentIris.contains(subject));
                if (priority < 0) {
                    continue;
                }
                recordLabel(bestBySubject, subject, lit.getLiteral(),
                        lit.getLang().isEmpty() ? null : lit.getLang(), priority);
            }
            for (OWLObjectPropertyAssertionAxiom ax : member.getAxioms(AxiomType.OBJECT_PROPERTY_ASSERTION)) {
                if (ax.getSubject().isAnonymous() || ax.getObject().isAnonymous()
                        || ax.getProperty().isAnonymous()) {
                    continue;
                }
                if (FOAF_HOMEPAGE.equals(ax.getProperty().asOWLObjectProperty().getIRI().toString())) {
                    String subject = ax.getSubject().asOWLNamedIndividual().getIRI().toString();
                    String url = ax.getObject().asOWLNamedIndividual().getIRI().toString();
                    homepagesBySubject.computeIfAbsent(subject, k -> new ArrayList<>()).add(url);
                }
            }
        }
        Map<String, String> labels = new TreeMap<>();
        for (Map.Entry<String, LabelChoice> entry : bestBySubject.entrySet()) {
            labels.put(entry.getKey(), entry.getValue().text);
        }
        for (Map.Entry<String, List<String>> entry : homepagesBySubject.entrySet()) {
            String resolvedName = labels.get(entry.getKey());
            if (resolvedName != null) {
                for (String url : entry.getValue()) {
                    labels.putIfAbsent(url, resolvedName);
                }
            }
        }
        return labels;
    }

    private static int labelPriority(String prop, boolean inRoot, boolean referencedAgent) {
        if (FOAF_NAME.equals(prop)) {
            return 0;
        }
        if (SCHEMA_NAME_HTTP.equals(prop) || SCHEMA_NAME_HTTPS.equals(prop)) {
            return 1;
        }
        if (referencedAgent) {
            if (CrateMetadataMapping.RDFS_LABEL.equals(prop)) {
                return 2;
            }
            if (SKOS_PREF_LABEL.equals(prop)) {
                return 3;
            }
        }
        return -1;
    }

    private record LabelChoice(String text, int propPriority, int langRank) {
    }

    private static void recordLabel(Map<String, LabelChoice> map, String subject, String rawText,
            String lang, int propPriority) {
        if (rawText == null || rawText.isBlank()) {
            return;
        }
        String text = rawText.trim();
        int langRank = languageRank(lang);
        LabelChoice existing = map.get(subject);
        if (existing == null || propPriority < existing.propPriority
                || (propPriority == existing.propPriority && langRank < existing.langRank)) {
            map.put(subject, new LabelChoice(text, propPriority, langRank));
        }
    }

    private static int languageRank(String lang) {
        if (lang == null || lang.isBlank()) return 3;
        if ("en".equalsIgnoreCase(lang)) return 0;
        if (lang.length() > 3 && lang.regionMatches(true, 0, "en-", 0, 3)) return 1;
        if ("x-default".equalsIgnoreCase(lang)) return 2;
        return 4;
    }

    private static OntologySnapshot.QcEvidence qcEvidence(ProjectQcReport qc) {
        List<OntologySnapshot.QcEvidence.StageEvidence> stages = new ArrayList<>();
        for (var stage : qc.stages()) {
            stages.add(new OntologySnapshot.QcEvidence.StageEvidence(
                    stage.execution().stage(), stage.status().json(), stage.findings().size(),
                    ProjectQcStageReport.summarizeMessage(stage.message(), stage.findings())));
        }
        return new OntologySnapshot.QcEvidence(
                qc.gate().json(), stages, qc.stagesRan(), qc.stagesSkipped(),
                qc.findings().size(), qc.request().fingerprint().semanticFingerprint(),
                qc.rdfDatasetFingerprint(), qc.request().policyDigest(),
                qc.request().selectedReasoner(), qc.request().fingerprint().releaseStable());
    }

    private static List<ImportedOntologyRow> closureRows(OWLOntology root) {
        OWLOntologyManager manager = root.getOWLOntologyManager();
        Map<String, ImportedOntologyRow> byKey = new LinkedHashMap<>();
        for (var row : ImportGraphAnalysisService.analyze(root).ontologies()) {
            ImportedOntologyRow parsed = new ImportedOntologyRow(
                    string(row.get("ontology_iri")), string(row.get("version_iri")),
                    string(row.get("document_iri")), string(row.get("role")),
                    number(row.get("depth")), true);
            byKey.putIfAbsent(key(parsed), parsed);
        }
        // Unresolved direct imports still describe declared closure members. When the
        // manager already resolved a declaration (e.g. through an XML catalog cache alias
        // whose canonical ontology IRI differs from the declared IRI), ImportGraphAnalysisService
        // already recorded the loaded ontology and we must not emit a duplicate unresolved row.
        for (OWLImportsDeclaration decl : root.getImportsDeclarations()) {
            if (manager != null && manager.getImportedOntology(decl) != null) {
                continue;
            }
            String imported = decl.getIRI().toString();
            boolean seen = byKey.values().stream().anyMatch(row ->
                    imported.equals(row.ontologyIri()) || imported.equals(row.versionIri())
                            || imported.equals(row.documentIri()));
            if (!seen) {
                ImportedOntologyRow row = new ImportedOntologyRow(
                        imported, null, null, "direct", 1, false);
                byKey.putIfAbsent(key(row), row);
            }
        }
        List<ImportedOntologyRow> rows = new ArrayList<>(byKey.values());
        rows.sort(Comparator.comparingInt(ImportedOntologyRow::depth)
                .thenComparing(row -> row.ontologyIri() == null ? "" : row.ontologyIri())
                .thenComparing(row -> row.versionIri() == null ? "" : row.versionIri()));
        return rows;
    }

    private static String key(ImportedOntologyRow row) {
        return (row.ontologyIri() == null ? "" : row.ontologyIri()) + "\u0000"
                + (row.versionIri() == null ? "" : row.versionIri()) + "\u0000"
                + (row.documentIri() == null ? "" : row.documentIri());
    }

    private static OntologyAnnotation toAnnotation(OWLAnnotation annotation) {
        String property = annotation.getProperty().getIRI().toString();
        if (annotation.getValue().isLiteral()) {
            var literal = annotation.getValue().asLiteral().get();
            String language = literal.getLang().isEmpty() ? null : literal.getLang();
            String datatype = literal.getDatatype().isRDFPlainLiteral()
                    ? null : literal.getDatatype().getIRI().toString();
            return OntologyAnnotation.literal(property, literal.getLiteral(), language, datatype);
        }
        if (annotation.getValue().isIRI()) {
            return OntologyAnnotation.iri(property, annotation.getValue().asIRI().get().toString());
        }
        // Anonymous-node annotation values carry no crate metadata.
        return OntologyAnnotation.literal(property, "", null, null);
    }

    private static String iriOrNull(com.google.common.base.Optional<IRI> iri) {
        return iri.isPresent() ? iri.get().toString() : null;
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int number(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }
}
