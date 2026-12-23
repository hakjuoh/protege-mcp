package io.github.hakjuoh.protege_mcp.ro_crate;

/**
 * Additive ontology-content extension terms for the project-v1 profile. Every term is
 * optional: crates that omit all of them remain valid, and consumers of the identity-only
 * profile ignore them. Property names are full IRIs so no inline {@code @context} term map
 * is needed (the validator requires string-only {@code @context} entries).
 */
public final class RoCrateOntologyExtension {

    public static final String NAMESPACE =
            "https://hakjuoh.github.io/protege-mcp/profiles/project-v1#";

    public static final String AXIOM_COUNT = NAMESPACE + "axiomCount";
    public static final String LOGICAL_AXIOM_COUNT = NAMESPACE + "logicalAxiomCount";
    public static final String SIGNATURE_ENTITY_COUNT = NAMESPACE + "signatureEntityCount";
    public static final String ONTOLOGY_ANNOTATION_COUNT = NAMESPACE + "ontologyAnnotationCount";
    public static final String ENTITY_TYPE_COUNTS = NAMESPACE + "entityTypeCounts";
    public static final String VERSION_IRI = NAMESPACE + "versionIri";
    public static final String DIRECT_IMPORT_COUNT = NAMESPACE + "directImportCount";
    public static final String IMPORT_ROLE = NAMESPACE + "importRole";
    public static final String IMPORT_DEPTH = NAMESPACE + "importDepth";
    public static final String DETACHED = NAMESPACE + "detached";

    public static final String QC_GATE = NAMESPACE + "qcGate";
    public static final String QC_STAGES = NAMESPACE + "qcStages";
    public static final String QC_STAGES_RAN = NAMESPACE + "qcStagesRan";
    public static final String QC_STAGES_SKIPPED = NAMESPACE + "qcStagesSkipped";
    public static final String QC_FINDING_COUNT = NAMESPACE + "qcFindingCount";
    public static final String SEMANTIC_FINGERPRINT = NAMESPACE + "semanticFingerprint";
    public static final String RDF_DATASET_FINGERPRINT = NAMESPACE + "rdfDatasetFingerprint";
    public static final String POLICY_SHA256 = NAMESPACE + "policySha256";
    public static final String REASONER = NAMESPACE + "reasoner";
    public static final String RELEASE_STABLE = NAMESPACE + "releaseStable";
    public static final String SNAPSHOT_HASH = NAMESPACE + "snapshotHash";

    private RoCrateOntologyExtension() {
    }
}
