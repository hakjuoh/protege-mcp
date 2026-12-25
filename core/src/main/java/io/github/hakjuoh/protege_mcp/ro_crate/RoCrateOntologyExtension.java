package io.github.hakjuoh.protege_mcp.ro_crate;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Additive ontology-content extension terms for the project-v1 profile. Every term is
 * optional: crates that omit all of them remain valid, and consumers of the identity-only
 * profile ignore them.
 *
 * <p>The full-IRI constants name the vocabulary terms (documentation and expansion); the
 * compact-key accessors are what crates actually carry. Crates emit {@code @context} as
 * {@code [version context, prefix map]} with exactly the three fixed prefixes in
 * {@link #PREFIX_MAP} and every extension key in compact {@code prefix:local} form, so no
 * full-IRI property keys appear in {@code @graph} (external validators reject full-IRI
 * keys as unexpected compaction keys). The validator reads compact keys only: a crate in
 * the older full-IRI-key shape is invalid and must be regenerated.
 */
public final class RoCrateOntologyExtension {

    /** Prefix of the ontology RO-Crate extension vocabulary. */
    public static final String PMCP_PREFIX = "pmcp";
    /** Prefix of the workflow-run vocabulary used for file digests. */
    public static final String WFRUN_PREFIX = "wfrun";
    /** Prefix of the OWL vocabulary used for {@code versionInfo}. */
    public static final String OWL_PREFIX = "owl";

    /** Version-free namespace of the ontology RO-Crate extension vocabulary. */
    public static final String NAMESPACE =
            "https://hakjuoh.github.io/protege-mcp/terms/ontology#";
    /** Namespace of the workflow-run vocabulary, bound by the {@code wfrun} prefix. */
    public static final String WFRUN_NAMESPACE = "https://w3id.org/ro/terms/workflow-run#";
    /** Namespace of the OWL vocabulary, bound by the {@code owl} prefix. */
    public static final String OWL_NAMESPACE = "http://www.w3.org/2002/07/owl#";

    /**
     * The single, fixed prefix map appended to every generated crate's {@code @context}
     * after the normative version context. Not configurable: the generator always emits
     * exactly these three bindings, in this order.
     */
    public static final Map<String, String> PREFIX_MAP = Map.ofEntries(
            Map.entry(PMCP_PREFIX, NAMESPACE),
            Map.entry(WFRUN_PREFIX, WFRUN_NAMESPACE),
            Map.entry(OWL_PREFIX, OWL_NAMESPACE));

    private static Map<String, String> orderedPrefixMap() {
        Map<String, String> ordered = new LinkedHashMap<>();
        ordered.put(PMCP_PREFIX, NAMESPACE);
        ordered.put(WFRUN_PREFIX, WFRUN_NAMESPACE);
        ordered.put(OWL_PREFIX, OWL_NAMESPACE);
        return ordered;
    }

    /** The {@code @context} prefix-map object, in canonical emission order. */
    public static Map<String, Object> prefixMapObject() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.putAll(orderedPrefixMap());
        return object;
    }

    public static final String AXIOM_COUNT = NAMESPACE + "axiomCount";
    public static final String LOGICAL_AXIOM_COUNT = NAMESPACE + "logicalAxiomCount";
    public static final String SIGNATURE_ENTITY_COUNT = NAMESPACE + "signatureEntityCount";
    public static final String ONTOLOGY_ANNOTATION_COUNT = NAMESPACE + "ontologyAnnotationCount";
    public static final String ENTITY_TYPE_COUNTS = NAMESPACE + "entityTypeCounts";
    public static final String VERSION_IRI = NAMESPACE + "versionIri";
    public static final String DIRECT_IMPORT_COUNT = NAMESPACE + "directImportCount";
    public static final String IMPORTS = NAMESPACE + "imports";
    public static final String IMPORT_ROLE = NAMESPACE + "importRole";
    public static final String IMPORT_DEPTH = NAMESPACE + "importDepth";
    public static final String DETACHED = NAMESPACE + "detached";

    public static final String QC_STATUS = NAMESPACE + "qcStatus";
    public static final String QC_STATUS_NOT_RUN = "not_run";
    public static final String QC_STATUS_VERIFIED = "verified";
    public static final String QC_GATE = NAMESPACE + "qcGate";
    public static final String QC_STAGES = NAMESPACE + "qcStages";
    public static final String QC_STAGES_RAN = NAMESPACE + "qcStagesRan";
    public static final String QC_STAGES_SKIPPED = NAMESPACE + "qcStagesSkipped";
    public static final String QC_FINDING_COUNT = NAMESPACE + "qcFindingCount";
    /** Full-IRI key for the hoisted QC stage PropertyValue's finding count. */
    public static final String STAGE_FINDING_COUNT = NAMESPACE + "findingCount";
    public static final String SEMANTIC_FINGERPRINT = NAMESPACE + "semanticFingerprint";
    public static final String RDF_DATASET_FINGERPRINT = NAMESPACE + "rdfDatasetFingerprint";
    public static final String POLICY_SHA256 = NAMESPACE + "policySha256";
    public static final String REASONER = NAMESPACE + "reasoner";
    public static final String RELEASE_STABLE = NAMESPACE + "releaseStable";
    public static final String SNAPSHOT_HASH = NAMESPACE + "snapshotHash";

    /** Full-IRI key of the workflow-run checksum term used on File entities. */
    public static final String SHA256 = WFRUN_NAMESPACE + "sha256";
    /** Full-IRI key of the OWL versionInfo term. */
    public static final String OWL_VERSION_INFO = OWL_NAMESPACE + "versionInfo";

    /** Compact key for a project-v1 extension local name, e.g. {@code pmcp:axiomCount}. */
    public static String pmcp(String localName) {
        return PMCP_PREFIX + ":" + localName;
    }

    public static final String AXIOM_COUNT_KEY = pmcp("axiomCount");
    public static final String LOGICAL_AXIOM_COUNT_KEY = pmcp("logicalAxiomCount");
    public static final String SIGNATURE_ENTITY_COUNT_KEY = pmcp("signatureEntityCount");
    public static final String ONTOLOGY_ANNOTATION_COUNT_KEY = pmcp("ontologyAnnotationCount");
    public static final String ENTITY_TYPE_COUNTS_KEY = pmcp("entityTypeCounts");
    public static final String VERSION_IRI_KEY = pmcp("versionIri");
    public static final String DIRECT_IMPORT_COUNT_KEY = pmcp("directImportCount");
    public static final String IMPORTS_KEY = pmcp("imports");
    public static final String IMPORT_ROLE_KEY = pmcp("importRole");
    public static final String IMPORT_DEPTH_KEY = pmcp("importDepth");
    public static final String DETACHED_KEY = pmcp("detached");

    public static final String QC_STATUS_KEY = pmcp("qcStatus");
    public static final String QC_GATE_KEY = pmcp("qcGate");
    public static final String QC_STAGES_KEY = pmcp("qcStages");
    public static final String QC_STAGES_RAN_KEY = pmcp("qcStagesRan");
    public static final String QC_STAGES_SKIPPED_KEY = pmcp("qcStagesSkipped");
    public static final String QC_FINDING_COUNT_KEY = pmcp("qcFindingCount");
    /** Compact key for the hoisted QC stage PropertyValue's finding count. */
    public static final String STAGE_FINDING_COUNT_KEY = pmcp("findingCount");
    public static final String SEMANTIC_FINGERPRINT_KEY = pmcp("semanticFingerprint");
    public static final String RDF_DATASET_FINGERPRINT_KEY = pmcp("rdfDatasetFingerprint");
    public static final String POLICY_SHA256_KEY = pmcp("policySha256");
    public static final String REASONER_KEY = pmcp("reasoner");
    public static final String RELEASE_STABLE_KEY = pmcp("releaseStable");
    public static final String SNAPSHOT_HASH_KEY = pmcp("snapshotHash");

    /** Compact key for the workflow-run checksum term. */
    public static final String SHA256_KEY = WFRUN_PREFIX + ":sha256";
    /** Compact key for the OWL versionInfo term. */
    public static final String OWL_VERSION_INFO_KEY = OWL_PREFIX + ":versionInfo";

    private RoCrateOntologyExtension() {
    }
}
