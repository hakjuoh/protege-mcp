package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.reasoner.MaterializationCategory;

/**
 * Shared Live + Headless MCP tool contracts for isolated inference materialization preview and
 * verified commit ({@code materialize_inferences}, {@code commit_materialization}).
 */
public interface MaterializationToolApi {

    String SHA256_PATTERN = ReasonerCapabilityToolApi.SHA256_PATTERN;
    String ARTIFACT_ID_PATTERN = "^[A-Za-z0-9._-]{1,128}$";
    String UUID_PATTERN = "^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$";

    @McpTool(
            tool = BuiltInTool.MATERIALIZE_INFERENCES,
            title = "Materialize Inferences",
            description = "Preview exact supported inference categories in an isolated reasoner and "
                    + "publish a private immutable 30-minute artifact without changing live state.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = true
    )
    MaterializationPreviewOutput materializeInferences(MaterializeInferencesInput input);

    @McpTool(
            tool = BuiltInTool.COMMIT_MATERIALIZATION,
            title = "Commit Materialization",
            description = "Commit one owner-local materialization artifact after rechecking its "
                    + "complete input identity, policy, confirmation, destination, and verified digest.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true
    )
    CommitMaterializationOutput commitMaterialization(CommitMaterializationInput input);

    // ---- Shared Value Objects ----

    record DestinationSpec(
            @Param(required = true, enumValues = {"new_ontology", "project_file", "active_source"},
                    description = "Target destination kind: new_ontology, project_file, or active_source.")
            String kind,

            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Target ontology IRI or project-relative file path.")
            String identifier) {
    }

    record ProvenanceSpec(
            @Param(required = true, minLength = 1, maxLength = 512,
                    description = "Generator identifier stamped on materialized axiom annotations.")
            String generator,

            @Param(required = true, minLength = 1, maxLength = 1024,
                    description = "Human-readable purpose recorded in materialization provenance.")
            String purpose) {
    }

    record MaterializationLimits(
            @JsonProperty("max_axioms_per_category")
            @Param(required = true, min = 1, max = 50_000,
                    description = "Maximum inferred axioms permitted for any single category.")
            int maxAxiomsPerCategory,

            @JsonProperty("max_axioms_total")
            @Param(required = true, min = 1, max = 50_000,
                    description = "Maximum total inferred axioms across all requested categories.")
            int maxAxiomsTotal,

            @JsonProperty("max_bytes")
            @Param(required = true, min = 1024, max = 67_108_864,
                    description = "Maximum canonical serialized UTF-8 bytes allowed for the artifact.")
            int maxBytes,

            @JsonProperty("timeout_ms")
            @Param(required = true, min = 1, max = 3_600_000,
                    description = "Maximum reasoner execution timeout in milliseconds.")
            int timeoutMs) {
    }

    record ModelRevisionOutput(
            @JsonProperty("workspace_id")
            @Param(required = true, pattern = UUID_PATTERN,
                    description = "Workspace session UUID.")
            String workspaceId,

            @JsonProperty("session_revision")
            @Param(required = true, min = 0, max = Long.MAX_VALUE,
                    description = "Monotonic in-session model revision counter.")
            long sessionRevision,

            @JsonProperty("semantic_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 fingerprint of the active ontology's semantic axioms.")
            String semanticFingerprint,

            @JsonProperty("document_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 fingerprint of the active ontology document.")
            String documentFingerprint) {
    }

    // ---- Inputs ----

    record MaterializeInferencesInput(
            @Param(required = true, minItems = 1, maxItems = 6, uniqueItems = true,
                    description = "Inferred axiom categories to materialize (e.g., subclass_axioms, "
                            + "equivalent_class_axioms, class_assertions).")
            List<MaterializationCategory> categories,

            @Param(required = true,
                    description = "Target destination kind (new_ontology, project_file, or "
                            + "active_source) and identifier.")
            DestinationSpec destination,

            @Param(required = true,
                    description = "Provenance metadata (generator and purpose) recorded on "
                            + "materialized artifacts.")
            ProvenanceSpec provenance,

            @Param(required = true,
                    description = "Upper bounds on materialized axioms per category, total axioms, "
                            + "canonical bytes, and timeout_ms.")
            MaterializationLimits limits,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path governing materialization guardrails.")
            String policyPath) {
    }

    record CommitMaterializationInput(
            @JsonProperty("artifact_id")
            @Param(required = true, pattern = ARTIFACT_ID_PATTERN,
                    description = "Staged materialization artifact identifier returned by materialize_inferences.")
            String artifactId,

            @JsonProperty("artifact_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 fingerprint of the staged materialization artifact to verify integrity before commit.")
            String artifactFingerprint,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to commit the materialized axioms.")
            Boolean confirm,

            @JsonProperty("allow_source")
            @Param(description = "Explicit opt-in required when committing into active_source "
                    + "(also requires policy allow_source_write=true).")
            Boolean allowSource,

            @JsonProperty("collision_mode")
            @Param(enumValues = {"reject", "merge", "replace"},
                    description = "How to handle existing axioms at the destination: reject, merge, or replace.")
            String collisionMode,

            @Param(description = "Allow overwriting an existing destination file (default false).")
            Boolean overwrite,

            @JsonProperty("expected_target_digest")
            @Param(pattern = SHA256_PATTERN,
                    description = "Optional expected SHA-256 digest of an existing target file for compare-and-swap protection.")
            String expectedTargetDigest,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path governing commit authorization.")
            String policyPath) {
    }

    // ---- Outputs ----

    record MaterializationCategoryReport(
            @Param(required = true, description = "Materialized inference category.")
            MaterializationCategory category,

            @Param(required = true, enumValues = {"produced", "empty"},
                    description = "Whether the category produced inferred axioms or was empty.")
            String status,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Always true for produced preview categories.")
            boolean supported,

            @JsonProperty("enumerated_axioms")
            @Param(required = true, min = 0, max = 50_000,
                    description = "Total inferred axioms enumerated by the reasoner before collision filtering.")
            int enumeratedAxioms,

            @JsonProperty("produced_axioms")
            @Param(required = true, min = 0, max = 50_000,
                    description = "Net inferred axioms staged into the artifact for this category.")
            int producedAxioms,

            @JsonProperty("asserted_collisions")
            @Param(required = true, min = 0, max = 50_000,
                    description = "Count of enumerated axioms already asserted in the source ontology.")
            int assertedCollisions,

            @JsonProperty("canonical_bytes")
            @Param(required = true, min = 0, max = 67_108_864,
                    description = "Canonical serialized UTF-8 bytes for this category's axioms.")
            int canonicalBytes,

            @Param(required = true, constBoolean = Param.BooleanConst.FALSE,
                    description = "Always false: partial or truncated materialization previews are rejected.")
            boolean truncated,

            @JsonProperty("content_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest of the canonicalized axioms in this category.")
            String contentDigest,

            @JsonProperty("provenance_iri")
            @Param(required = true, minLength = 1, maxLength = 512,
                    description = "Provenance annotation IRI attached to this category's axioms.")
            String provenanceIri) {
    }

    record MaterializationArtifactOutput(
            @JsonProperty("artifact_id")
            @Param(required = true, pattern = ARTIFACT_ID_PATTERN,
                    description = "Opaque owner-local identifier for the staged materialization artifact.")
            String artifactId,

            @JsonProperty("artifact_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 fingerprint covering the artifact, inputs, and destination plan.")
            String artifactFingerprint,

            @JsonProperty("artifact_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest of the stored artifact payload.")
            String artifactDigest,

            @JsonProperty("materialization_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest of the canonical materialized axiom set.")
            String materializationDigest,

            @JsonProperty("created_at")
            @Param(required = true, minLength = 1, maxLength = 64,
                    description = "ISO-8601 UTC timestamp when the artifact was staged.")
            String createdAt,

            @JsonProperty("expires_at")
            @Param(required = true, minLength = 1, maxLength = 64,
                    description = "ISO-8601 UTC timestamp when the staged artifact expires.")
            String expiresAt,

            @JsonProperty("axiom_count")
            @Param(required = true, min = 0, max = 50_000,
                    description = "Total materialized axioms staged in the artifact.")
            int axiomCount,

            @JsonProperty("canonical_bytes")
            @Param(required = true, min = 0, max = 67_108_864,
                    description = "Canonical serialized UTF-8 byte size of the artifact.")
            int canonicalBytes) {
    }

    record MaterializationInputIdentityOutput(
            @JsonProperty("model_revision")
            @Param(required = true, description = "Captured workspace model revision at preview time.")
            ModelRevisionOutput modelRevision,

            @JsonProperty("closure_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 fingerprint of the active ontology's imports closure.")
            String closureFingerprint,

            @JsonProperty("mapping_revision")
            @Param(required = true, nullable = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 mapping store revision digest when present, else null.")
            String mappingRevision,

            @JsonProperty("policy_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest of the effective project policy.")
            String policyDigest,

            @JsonProperty("policy_asset_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest of policy-referenced validation assets.")
            String policyAssetDigest,

            @JsonProperty("policy_path")
            @Param(required = true, nullable = true, minLength = 1, maxLength = 4096,
                    description = "Normalized project policy file path when loaded, else null.")
            String policyPath,

            @Param(required = true,
                    description = "Exact captured reasoner identity used during isolated preview.")
            ReasonerCapabilityToolApi.ReasonerIdentityOutput reasoner) {
    }

    record MaterializationPreviewOutput(
            @Param(required = true, constString = "ready",
                    description = "Preview status (always 'ready' on success).")
            String status,

            @JsonProperty("preview_only")
            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Always true: preview does not mutate live ontologies or files.")
            boolean previewOnly,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Always true when preview completes within all requested bounds.")
            boolean complete,

            @JsonProperty("requested_categories")
            @Param(required = true, minItems = 1, maxItems = 6, uniqueItems = true,
                    description = "Categories requested by the caller.")
            List<MaterializationCategory> requestedCategories,

            @JsonProperty("supported_categories")
            @Param(required = true, minItems = 1, maxItems = 6, uniqueItems = true,
                    description = "Requested categories confirmed supported by the reasoner profile.")
            List<MaterializationCategory> supportedCategories,

            @JsonProperty("produced_categories")
            @Param(required = true, minItems = 0, maxItems = 6, uniqueItems = true,
                    description = "Categories that produced at least one inferred axiom.")
            List<MaterializationCategory> producedCategories,

            @JsonProperty("skipped_categories")
            @Param(required = true, minItems = 0, maxItems = 6, uniqueItems = true,
                    description = "Categories that produced zero new axioms.")
            List<MaterializationCategory> skippedCategories,

            @Param(required = true, minItems = 1, maxItems = 6, uniqueItems = true,
                    description = "Per-category enumeration, collision, and digest reports.")
            List<MaterializationCategoryReport> categories,

            @JsonProperty("asserted_collision_count")
            @Param(required = true, min = 0, max = 50_000,
                    description = "Total inferred axioms skipped because they were already asserted.")
            int assertedCollisionCount,

            @JsonProperty("input_identity")
            @Param(required = true,
                    description = "Complete verified input identity bound to this preview artifact.")
            MaterializationInputIdentityOutput inputIdentity,

            @Param(required = true, description = "Provenance metadata recorded on the staged artifact.")
            ProvenanceSpec provenance,

            @JsonProperty("destination_plan")
            @Param(required = true, description = "Planned commit destination bound to this artifact.")
            DestinationSpec destinationPlan,

            @Param(required = true, description = "Resource limits enforced during materialization.")
            MaterializationLimits limits,

            @Param(required = true, description = "Staged immutable artifact metadata and digests.")
            MaterializationArtifactOutput artifact,

            @JsonProperty("live_state_changed")
            @Param(required = true, constBoolean = Param.BooleanConst.FALSE,
                    description = "Always false: preview never mutates live workspace state.")
            boolean liveStateChanged) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CommitMaterializationOutput(
            @Param(required = true, enumValues = {"committed", "noop"},
                    description = "Whether new axioms were committed or the destination already matched.")
            String status,

            @Param(required = true,
                    description = "True when axioms were written to the target destination.")
            boolean committed,

            @JsonProperty("artifact_id")
            @Param(required = true, pattern = ARTIFACT_ID_PATTERN,
                    description = "Identifier of the committed materialization artifact.")
            String artifactId,

            @JsonProperty("artifact_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 fingerprint of the committed artifact.")
            String artifactFingerprint,

            @JsonProperty("artifact_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest of the stored artifact.")
            String artifactDigest,

            @JsonProperty("materialization_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest of the canonical materialized axiom set.")
            String materializationDigest,

            @Param(required = true, description = "Target destination where axioms were committed.")
            DestinationSpec destination,

            @JsonProperty("added_axioms")
            @Param(required = true, min = 0, max = 50_000,
                    description = "Count of materialized axioms added to the destination.")
            int addedAxioms,

            @JsonProperty("existing_axioms")
            @Param(required = true, min = 0, max = 50_000,
                    description = "Count of materialized axioms already present at the destination.")
            int existingAxioms,

            @JsonProperty("asserted_collision_count")
            @Param(required = true, min = 0, max = 50_000,
                    description = "Count of asserted collisions recorded on the artifact.")
            int assertedCollisionCount,

            @JsonProperty("single_undo")
            @Param(required = true,
                    description = "True when a live ontology commit landed in a single undoable transaction.")
            boolean singleUndo,

            @JsonProperty("target_digest")
            @Param(pattern = SHA256_PATTERN,
                    description = "Verified SHA-256 digest of the written project_file destination.")
            String targetDigest,

            @JsonProperty("new_revision")
            @Param(description = "Updated workspace model revision after commit.")
            ModelRevisionOutput newRevision) {
    }
}
