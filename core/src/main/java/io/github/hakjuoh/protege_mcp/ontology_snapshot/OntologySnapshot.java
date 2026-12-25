package io.github.hakjuoh.protege_mcp.ontology_snapshot;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Typed, dependency-clean snapshot of one loaded ontology document, shared by every crate
 * generation path (live plugin, headless, and CLI). It carries only facts derived from the
 * document itself — identity, axiom and entity counts, direct imports, the imports closure, and
 * ontology-header annotations — plus optional QC/fingerprint evidence supplied by the caller.
 * No OWLAPI, Protégé, or MCP type appears here: the factory in
 * {@code core.owl.OntologySnapshotFactory} performs the OWLAPI mapping.
 *
 * <p>Counts describe the root document only (active-document scope), matching
 * {@code summarize_ontology} with imports excluded. Closure rows are depth-ordered, then by
 * ontology IRI, so equal inputs produce equal snapshots.
 */
public record OntologySnapshot(
        String ontologyIri,
        String versionIri,
        boolean anonymous,
        int axiomCount,
        int logicalAxiomCount,
        Map<String, Integer> entityTypeCounts,
        int signatureEntityCount,
        int ontologyAnnotationCount,
        List<String> directImports,
        List<ImportedOntologyRow> importsClosure,
        List<OntologyAnnotation> annotations,
        QcEvidence qc,
        Map<String, String> agentLabels) {

    public OntologySnapshot {
        if (axiomCount < 0 || logicalAxiomCount < 0 || signatureEntityCount < 0
                || ontologyAnnotationCount < 0) {
            throw new IllegalArgumentException("snapshot counts must not be negative");
        }
        if (logicalAxiomCount > axiomCount) {
            throw new IllegalArgumentException("logicalAxiomCount must not exceed axiomCount");
        }
        if (anonymous && (ontologyIri != null || versionIri != null)) {
            throw new IllegalArgumentException("an anonymous snapshot has no ontology or version IRI");
        }
        if (!anonymous && ontologyIri == null) {
            throw new IllegalArgumentException("a named snapshot requires an ontology IRI");
        }
        entityTypeCounts = entityTypeCounts == null ? Map.of()
                : Collections.unmodifiableMap(new TreeMap<>(entityTypeCounts));
        directImports = directImports == null ? List.of() : List.copyOf(directImports);
        importsClosure = importsClosure == null ? List.of() : List.copyOf(importsClosure);
        annotations = annotations == null ? List.of() : List.copyOf(annotations);
        agentLabels = agentLabels == null ? Map.of()
                : Collections.unmodifiableMap(new TreeMap<>(agentLabels));
    }

    /** Snapshot without agent labels. */
    public OntologySnapshot(String ontologyIri, String versionIri, boolean anonymous,
            int axiomCount, int logicalAxiomCount, Map<String, Integer> entityTypeCounts,
            int signatureEntityCount, int ontologyAnnotationCount, List<String> directImports,
            List<ImportedOntologyRow> importsClosure, List<OntologyAnnotation> annotations,
            QcEvidence qc) {
        this(ontologyIri, versionIri, anonymous, axiomCount, logicalAxiomCount,
                entityTypeCounts, signatureEntityCount, ontologyAnnotationCount,
                directImports, importsClosure, annotations, qc, Map.of());
    }

    /** Snapshot without QC evidence or agent labels. */
    public OntologySnapshot(String ontologyIri, String versionIri, boolean anonymous,
            int axiomCount, int logicalAxiomCount, Map<String, Integer> entityTypeCounts,
            int signatureEntityCount, int ontologyAnnotationCount, List<String> directImports,
            List<ImportedOntologyRow> importsClosure, List<OntologyAnnotation> annotations) {
        this(ontologyIri, versionIri, anonymous, axiomCount, logicalAxiomCount,
                entityTypeCounts, signatureEntityCount, ontologyAnnotationCount,
                directImports, importsClosure, annotations, null, Map.of());
    }

    /** The root row of the closure, or {@code null} when the closure is empty. */
    public ImportedOntologyRow rootRow() {
        for (ImportedOntologyRow row : importsClosure) {
            if ("root".equals(row.role())) {
                return row;
            }
        }
        return null;
    }

    /** Count of closure members that are not the root itself. */
    public int importedOntologyCount() {
        int count = 0;
        for (ImportedOntologyRow row : importsClosure) {
            if (!"root".equals(row.role())) {
                count++;
            }
        }
        return count;
    }

    /**
     * Optional QC evidence attached to a snapshot. Every field is nullable; a snapshot built
     * without QC carries a {@code null} {@code qc} and generators must omit QC properties
     * rather than fabricate verdicts.
     */
    public record QcEvidence(
            String gate,
            List<StageEvidence> stages,
            int stagesRan,
            int stagesSkipped,
            int findingCount,
            String semanticFingerprint,
            Object rdfDatasetFingerprint,
            String policySha256,
            String reasoner,
            Boolean releaseStable) {

        public QcEvidence {
            stages = stages == null ? List.of() : List.copyOf(stages);
            if (stagesRan < 0 || stagesSkipped < 0 || findingCount < 0) {
                throw new IllegalArgumentException("QC counts must not be negative");
            }
        }

        public record StageEvidence(String stage, String status, int findingCount, String message) {
            public StageEvidence {
                if (stage == null || stage.isBlank() || status == null || status.isBlank()) {
                    throw new IllegalArgumentException("stage evidence needs a stage and status");
                }
                if (findingCount < 0) {
                    throw new IllegalArgumentException("findingCount must not be negative");
                }
                message = message == null || message.isBlank() ? null : message.trim();
            }

            public StageEvidence(String stage, String status, int findingCount) {
                this(stage, status, findingCount, null);
            }
        }
    }
}
