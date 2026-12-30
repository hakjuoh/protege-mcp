package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contracts for isolated ChangeSet preflight, optimistic commit,
 * discard, and deterministic rebase ({@code preview_change_set}, {@code commit_change_set},
 * {@code discard_change_set}, {@code rebase_change_set}).
 */
public interface ChangeSetToolApi {

    @McpTool(
            tool = BuiltInTool.PREVIEW_CHANGE_SET,
            title = "Preview Change Set",
            description = "Normalize structured operations, apply them only to an isolated private "
                    + "snapshot, compute asserted impact, and run policy/default preflight QC "
                    + "without mutating live state or disk artifacts; caches the preview for "
                    + "commit_change_set, rebase_change_set, or discard_change_set.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    PreviewChangeSetOutput previewChangeSet(PreviewChangeSetInput input);

    @McpTool(
            tool = BuiltInTool.COMMIT_CHANGE_SET,
            title = "Commit Change Set",
            description = "Atomically commit an earlier committable preview (from "
                    + "preview_change_set or preview_ontology_template) into the workspace as one "
                    + "undoable transaction. Validates expected_revision, policy digest, and "
                    + "pinned template source digests.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    CommitChangeSetOutput commitChangeSet(CommitChangeSetInput input);

    @McpTool(
            tool = BuiltInTool.DISCARD_CHANGE_SET,
            title = "Discard Change Set",
            description = "Explicitly remove an uncommitted cached preview from the session "
                    + "without mutating any ontology state.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    DiscardChangeSetOutput discardChangeSet(DiscardChangeSetInput input);

    @McpTool(
            tool = BuiltInTool.REBASE_CHANGE_SET,
            title = "Rebase Change Set",
            description = "Deterministically re-resolve a cached preview against the current "
                    + "workspace revision and re-run isolated preflight gates, failing closed with "
                    + "rebase_conflict or template_source_conflict on drift.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    RebaseChangeSetOutput rebaseChangeSet(RebaseChangeSetInput input);

    // ---- Shared Inputs ----

    record RevisionCoordinatesInput(
            @JsonProperty("workspace_id")
            @Param(required = true, description = "Per-backend workspace UUID.")
            String workspaceId,

            @JsonProperty("session_revision")
            @Param(required = true, description = "Monotonic workspace event counter.")
            long sessionRevision,

            @JsonProperty("semantic_fingerprint")
            @Param(required = true, description = "Canonical semantic SHA-256.")
            String semanticFingerprint,

            @JsonProperty("document_fingerprint")
            @Param(required = true, description = "Canonical document SHA-256.")
            String documentFingerprint) {
    }

    record StructuredAxiomOperationInput(
            @Param(description = "add (default) or remove.")
            String op,

            @Param(description = "Optional target ontology IRI/version for this operation.")
            String ontology,

            @JsonProperty("axiom_type")
            @Param(required = true,
                    description = "subclass_of, equivalent_classes, disjoint_classes, disjoint_union, class_assertion, object_property_assertion, data_property_assertion, negative_object_property_assertion, negative_data_property_assertion, same_individual, different_individuals, sub_object_property_of, sub_data_property_of, sub_property_chain_of, equivalent_object_properties, equivalent_data_properties, disjoint_object_properties, disjoint_data_properties, inverse_object_properties, transitive_object_property, functional_object_property, inverse_functional_object_property, symmetric_object_property, asymmetric_object_property, reflexive_object_property, irreflexive_object_property, functional_data_property, has_key, object_property_domain, object_property_range, data_property_domain, data_property_range, annotation_assertion, sub_annotation_property_of, annotation_property_domain, annotation_property_range, declaration, datatype_definition, swrl_rule")
            String axiomType,

            @Param(description = "subclass_of: subclass — name, IRI or Manchester class expression")
            String sub,

            @JsonProperty("super")
            @Param(description = "subclass_of: superclass — name, IRI or Manchester class expression")
            String superClass,

            @Param(description = "equivalent_classes / disjoint_classes / disjoint_union: classes — names, IRIs or Manchester class expressions")
            List<String> classes,

            @JsonProperty("class")
            @Param(description = "class_assertion / disjoint_union / has_key: class expression")
            String owlClass,

            @Param(description = "class_assertion: individual IRI/name")
            String individual,

            @Param(description = "same_individual / different_individuals: individual IRI/name list")
            List<String> individuals,

            @Param(description = "property IRI/name")
            String property,

            @Param(description = "property IRI/name list")
            List<String> properties,

            @JsonProperty("super_property")
            @Param(description = "super property IRI/name")
            String superProperty,

            @Param(description = "sub_property_chain_of: ordered object property list")
            List<String> chain,

            @JsonProperty("inverse_property")
            @Param(description = "inverse object property IRI/name")
            String inverseProperty,

            @Param(description = "subject IRI/name")
            String subject,

            @Param(description = "object individual IRI/name")
            String object,

            @Param(description = "literal value")
            String value,

            @JsonProperty("value_iri")
            @Param(description = "IRI-valued annotation")
            String valueIri,

            @Param(description = "optional language tag")
            String lang,

            @Param(description = "optional datatype IRI/name")
            String datatype,

            @Param(description = "declaration: entity IRI/name")
            String entity,

            @JsonProperty("entity_type")
            @Param(description = "declaration: entity type")
            String entityType,

            @Param(description = "domain class expression or IRI")
            String domain,

            @Param(description = "range class expression, data range, or IRI")
            String range,

            @Param(description = "swrl_rule: SWRL rule in text syntax (alternative to structured body/head)")
            String rule,

            @Param(description = "swrl_rule: structured body atoms")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> body,

            @Param(description = "swrl_rule: structured head atoms")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> head,

            @JsonProperty("variable_namespace")
            @Param(description = "swrl_rule: namespace for ?name variables (default urn:swrl:var#)")
            String variableNamespace,

            @Param(description = "Optional axiom annotations.")
            List<ReasonerExplanationToolApi.AxiomAnnotationInput> annotations) {
    }

    record PreviewChangeSetInput(
            @Param(required = true, description = "Axiom changes to preview: structured axiom change operations.")
            List<StructuredAxiomOperationInput> operations,

            @Param(description = "Optional default target ontology IRI/version (defaults to active ontology).")
            String ontology,

            @Param(description = "Reject ambiguous display names or unknown terms (default false).")
            Boolean strict,

            @JsonProperty("policy_path")
            @Param(description = "Optional fixed project policy path.")
            String policyPath,

            @Param(description = "Optional no-policy QC stages.")
            List<String> gates,

            @JsonProperty("timeout_ms")
            @Param(min = 1, max = 3_600_000, description = "Preflight time budget in ms.")
            Integer timeoutMs,

            @JsonProperty("include_impact")
            @Param(description = "asserted (default) or none.")
            String includeImpact,

            @JsonProperty("ttl_seconds")
            @Param(min = 1, max = 3_600, description = "Preview lifetime in seconds (default 900).")
            Integer ttlSeconds) {
    }

    record CommitChangeSetInput(
            @JsonProperty("change_set_id")
            @Param(required = true, description = "Preview id returned by preview_change_set or preview_ontology_template.")
            String changeSetId,

            @JsonProperty("confirm_policy_digest")
            @Param(description = "Optional policy digest pinned by the caller.")
            String confirmPolicyDigest,

            @JsonProperty("confirm_preexisting_inconsistency")
            @Param(description = "Set true only after explicit confirmation when preview returned requires_inconsistency_confirmation=true.")
            Boolean confirmPreexistingInconsistency,

            @JsonProperty("expected_revision")
            @Param(required = true, description = "Expected four-coordinate workspace revision from preview or get_model_revision.")
            RevisionCoordinatesInput expectedRevision) {
    }

    record DiscardChangeSetInput(
            @JsonProperty("change_set_id")
            @Param(required = true, description = "Preview id returned by preview_change_set or preview_ontology_template.")
            String changeSetId) {
    }

    record RebaseChangeSetInput(
            @JsonProperty("change_set_id")
            @Param(required = true, description = "Cached preview id to rebase against the current workspace revision.")
            String changeSetId,

            @JsonProperty("ttl_seconds")
            @Param(min = 1, max = 3_600, description = "Cache lifetime of the new rebased preview in seconds (1-3600, default 900).")
            Integer ttlSeconds) {
    }

    // ---- Outputs ----

    record ActiveOntologyIdOutput(
            @Param(required = true, nullable = true, description = "Active ontology IRI, or null if anonymous.")
            String iri,

            @JsonProperty("version_iri")
            @Param(required = true, nullable = true, description = "Active ontology version IRI, or null.")
            String versionIri) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ChangeImpactOutput(
            @JsonProperty("added_count")
            @Param(required = true, description = "Number of axioms added.")
            int addedCount,

            @JsonProperty("removed_count")
            @Param(required = true, description = "Number of axioms removed.")
            int removedCount,

            @JsonProperty("directly_affected")
            @Param(required = true, jsonDepth = 4, description = "Entities directly touched by the candidate axioms.")
            Map<String, Object> directlyAffected,

            @JsonProperty("referencing_axioms")
            @Param(required = true, jsonDepth = 4, description = "Existing axioms referencing directly affected entities.")
            Map<String, Object> referencingAxioms,

            @Param(required = true, jsonDepth = 4, description = "Downstream hierarchy impact summary.")
            Map<String, Object> downstream,

            @JsonProperty("foreign_reaxiomatization_count")
            @Param(description = "Count of edits targeting entities owned by foreign modules.")
            Integer foreignReaxiomatizationCount,

            @JsonProperty("deprecated_terms_count")
            @Param(description = "Count of deprecated terms referenced by the candidate changes.")
            Integer deprecatedTermsCount) {
    }

    record RebaseConflictRowOutput(
            @Param(required = true, description = "Zero-based resolved operation index.")
            int position,

            @Param(required = true, nullable = true, description = "Original resolved operand/axiom signature.")
            String was,

            @Param(required = true, nullable = true, description = "Re-resolved operand/axiom signature at the current revision.")
            String now) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PreviewChangeSetOutput(
            @JsonProperty("change_set_id")
            @Param(required = true, description = "Cached preview identifier for commit_change_set, rebase_change_set, or discard_change_set.")
            String changeSetId,

            @Param(required = true, description = "True when all preflight gates allow committing this preview.")
            boolean committable,

            @JsonProperty("expires_at")
            @Param(required = true, description = "ISO-8601 UTC expiry timestamp of the cached preview.")
            String expiresAt,

            @JsonProperty("ttl_seconds")
            @Param(description = "Configured preview TTL in seconds.")
            Integer ttlSeconds,

            @JsonProperty("active_ontology")
            @Param(description = "Active ontology IRI and version IRI captured at preview time.")
            ActiveOntologyIdOutput activeOntology,

            @JsonProperty("base_revision")
            @Param(required = true, description = "Workspace revision against which this preview was computed.")
            ChangeSetOutputRecords.BaseRevisionOutput baseRevision,

            @JsonProperty("normalized_changes")
            @Param(required = true, description = "Count of normalized OWLAPI ontology changes.")
            int normalizedChanges,

            @JsonProperty("include_impact")
            @Param(required = true, description = "Impact calculation mode ('asserted' or 'none').")
            String includeImpact,

            @Param(description = "Normalized change operation preview entries.")
            List<ChangeSetOutputRecords.ChangeOperationOutput> operations,

            @Param(description = "Asserted impact analysis summary when computed.")
            ChangeImpactOutput impact,

            @Param(required = true, description = "Aggregate operation counts (adds, removes, no_ops, errors).")
            ChangeSetOutputRecords.ChangeSummaryOutput summary,

            @Param(nullable = true, description = "Isolated preflight QC gate report, or null if planning failed before preflight.")
            ChangeSetOutputRecords.PreflightOutput preflight,

            @JsonProperty("committable_reasons")
            @Param(required = true, description = "Blocking reasons preventing commit, empty when committable=true.")
            List<String> committableReasons,

            @JsonProperty("requires_inconsistency_confirmation")
            @Param(description = "True when committing requires confirm_preexisting_inconsistency=true.")
            Boolean requiresInconsistencyConfirmation,

            @JsonProperty("satisfiability_checked")
            @Param(required = true, description = "True when the reasoner stage produced a satisfiability verdict.")
            boolean satisfiabilityChecked,

            @JsonProperty("satisfiability_note")
            @Param(description = "Advisory note when satisfiability_checked=false.")
            String satisfiabilityNote,

            @JsonProperty("policy_loaded")
            @Param(required = true, description = "True when a project policy governed preflight.")
            boolean policyLoaded,

            @JsonProperty("policy_digest")
            @Param(description = "SHA-256 digest of the active project policy.")
            String policyDigest,

            @JsonProperty("preflight_contract_digest")
            @Param(description = "Composite digest of policy and referenced validation assets.")
            String preflightContractDigest,

            @JsonProperty("snapshot_consistent")
            @Param(required = true, description = "True when snapshot capture completed without race conditions.")
            boolean snapshotConsistent,

            @JsonProperty("live_mutated")
            @Param(required = true, description = "Always false for preview_change_set.")
            boolean liveMutated,

            @JsonProperty("review_required")
            @Param(description = "True when human review is required before committing.")
            Boolean reviewRequired) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CommitChangeSetOutput(
            @JsonProperty("change_set_id")
            @Param(required = true, description = "Change set preview id.")
            String changeSetId,

            @Param(required = true, description = "True when the change set was committed.")
            boolean committed,

            @JsonProperty("error_code")
            @Param(description = "Machine-readable refusal code when committed=false.")
            String errorCode,

            @Param(description = "Blocking reasons when change_set_not_committable.")
            List<String> reasons,

            @Param(description = "Conflict reason text when a pre-commit verification failed.")
            String reason,

            @JsonProperty("requires_inconsistency_confirmation")
            @Param(description = "True when caller must re-submit with confirm_preexisting_inconsistency=true.")
            Boolean requiresInconsistencyConfirmation,

            @JsonProperty("inconsistency_explanation")
            @Param(jsonDepth = 4, description = "Pre-existing inconsistency explanation attached when confirmation is required.")
            Map<String, Object> inconsistencyExplanation,

            @JsonProperty("applied_changes")
            @Param(description = "Number of changes applied (headless).")
            Integer appliedChanges,

            @JsonProperty("added_axioms")
            @Param(description = "Number of axioms added (headless).")
            Integer addedAxioms,

            @JsonProperty("removed_axioms")
            @Param(description = "Number of axioms removed (headless).")
            Integer removedAxioms,

            @JsonProperty("normalized_changes")
            @Param(description = "Count of normalized changes committed.")
            Integer normalizedChanges,

            @JsonProperty("effective_changes")
            @Param(description = "Count of bound ontology changes passed to applyChanges.")
            Integer effectiveChanges,

            @JsonProperty("base_revision")
            @Param(description = "Base workspace revision pinned by the preview.")
            ChangeSetOutputRecords.BaseRevisionOutput baseRevision,

            @JsonProperty("current_revision")
            @Param(description = "Current live revision when revision_conflict occurred.")
            ChangeSetOutputRecords.BaseRevisionOutput currentRevision,

            @JsonProperty("new_revision")
            @Param(description = "Workspace revision after successful commit.")
            ChangeSetOutputRecords.BaseRevisionOutput newRevision,

            @JsonProperty("undo_depth")
            @Param(description = "Undo stack depth after commit.")
            Integer undoDepth,

            @JsonProperty("can_undo")
            @Param(description = "Whether undo is available after commit.")
            Boolean canUndo,

            @JsonProperty("can_redo")
            @Param(description = "Whether redo is available after commit.")
            Boolean canRedo,

            @Param(description = "Whether the active ontology has unsaved changes after commit.")
            Boolean dirty,

            @JsonProperty("undo_logged")
            @Param(description = "True when commit produced exactly one new undo transaction.")
            Boolean undoLogged,

            @JsonProperty("undo_depth_before")
            @Param(nullable = true, description = "Undo stack depth before commit.")
            Integer undoDepthBefore,

            @JsonProperty("undo_depth_after")
            @Param(nullable = true, description = "Undo stack depth after commit.")
            Integer undoDepthAfter,

            @JsonProperty("single_broadcast")
            @Param(description = "True when changes were applied in a single applyChanges broadcast.")
            Boolean singleBroadcast,

            @JsonProperty("undo_log_warning")
            @Param(description = "Warning if listeners logged extra undo entries during commit.")
            String undoLogWarning,

            @JsonProperty("pinned_policy_path")
            @Param(nullable = true, description = "Policy path pinned at preview time when policy_conflict occurred.")
            String pinnedPolicyPath,

            @JsonProperty("effective_policy_path")
            @Param(nullable = true, description = "Effective policy path discovered at commit time when policy_conflict occurred.")
            String effectivePolicyPath,

            @Param(description = "Drifted template or library source path on template_source_conflict.")
            String source,

            @JsonProperty("expected_template_digest")
            @Param(description = "Expected template SHA-256 digest pinned at preview time.")
            String expectedTemplateDigest,

            @JsonProperty("current_template_digest")
            @Param(description = "Observed template SHA-256 digest at commit time.")
            String currentTemplateDigest,

            @JsonProperty("expected_compiler_version")
            @Param(description = "Expected template compiler version pinned at preview time.")
            String expectedCompilerVersion,

            @JsonProperty("current_compiler_version")
            @Param(description = "Current template compiler version at commit time.")
            String currentCompilerVersion) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DiscardChangeSetOutput(
            @JsonProperty("change_set_id")
            @Param(required = true, description = "Change set preview id.")
            String changeSetId,

            @Param(required = true, description = "True when an active cached preview was discarded.")
            boolean discarded,

            @JsonProperty("error_code")
            @Param(description = "Error code when the preview id was unknown or already expired.")
            String errorCode) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RebaseChangeSetOutput(
            @JsonProperty("change_set_id")
            @Param(required = true, description = "New rebased preview id on success, or original id on conflict/refusal.")
            String changeSetId,

            @Param(description = "True when rebase succeeded; false on conflict or refusal.")
            Boolean rebased,

            @JsonProperty("previous_change_set_id")
            @Param(description = "Previous cached preview id before rebase.")
            String previousChangeSetId,

            @JsonProperty("rebased_from")
            @Param(description = "Original preview id from which this rebased preview was produced.")
            String rebasedFrom,

            @JsonProperty("resolution_verified")
            @Param(description = "True when deterministic re-resolution matched the original preview.")
            Boolean resolutionVerified,

            @JsonProperty("error_code")
            @Param(description = "Machine-readable conflict or refusal code.")
            String errorCode,

            @Param(description = "Human-readable rebase conflict or failure reason.")
            String reason,

            @Param(description = "Conflict position rows when rebase_conflict occurred.")
            List<RebaseConflictRowOutput> conflicts,

            @JsonProperty("total_conflicts")
            @Param(description = "Total number of resolution differences detected.")
            Integer totalConflicts,

            @JsonProperty("conflicts_truncated")
            @Param(description = "True when conflicts list was capped.")
            Boolean conflictsTruncated,

            @Param(description = "True when the rebased preview is committable.")
            Boolean committable,

            @JsonProperty("expires_at")
            @Param(description = "ISO-8601 UTC expiry timestamp of the rebased preview.")
            String expiresAt,

            @JsonProperty("ttl_seconds")
            @Param(description = "Configured preview TTL in seconds.")
            Integer ttlSeconds,

            @JsonProperty("active_ontology")
            @Param(description = "Active ontology IRI and version IRI.")
            ActiveOntologyIdOutput activeOntology,

            @JsonProperty("base_revision")
            @Param(description = "Base revision of the rebased preview (or original revision on conflict).")
            ChangeSetOutputRecords.BaseRevisionOutput baseRevision,

            @JsonProperty("current_revision")
            @Param(description = "Current workspace revision when conflict occurred.")
            ChangeSetOutputRecords.BaseRevisionOutput currentRevision,

            @JsonProperty("normalized_changes")
            @Param(description = "Count of normalized changes in the rebased preview.")
            Integer normalizedChanges,

            @JsonProperty("include_impact")
            @Param(description = "Impact calculation mode.")
            String includeImpact,

            @Param(description = "Normalized change operation preview entries.")
            List<ChangeSetOutputRecords.ChangeOperationOutput> operations,

            @Param(description = "Asserted impact analysis summary.")
            ChangeImpactOutput impact,

            @Param(description = "Aggregate operation counts.")
            ChangeSetOutputRecords.ChangeSummaryOutput summary,

            @Param(nullable = true, description = "Isolated preflight QC gate report.")
            ChangeSetOutputRecords.PreflightOutput preflight,

            @JsonProperty("committable_reasons")
            @Param(description = "Blocking reasons preventing commit.")
            List<String> committableReasons,

            @JsonProperty("requires_inconsistency_confirmation")
            @Param(description = "True when committing requires confirm_preexisting_inconsistency=true.")
            Boolean requiresInconsistencyConfirmation,

            @JsonProperty("satisfiability_checked")
            @Param(description = "True when the reasoner stage produced a satisfiability verdict.")
            Boolean satisfiabilityChecked,

            @JsonProperty("satisfiability_note")
            @Param(description = "Advisory note when satisfiability_checked=false.")
            String satisfiabilityNote,

            @JsonProperty("policy_loaded")
            @Param(description = "True when a project policy governed preflight.")
            Boolean policyLoaded,

            @JsonProperty("policy_digest")
            @Param(description = "SHA-256 digest of the active project policy.")
            String policyDigest,

            @JsonProperty("preflight_contract_digest")
            @Param(description = "Composite digest of policy and referenced validation assets.")
            String preflightContractDigest,

            @JsonProperty("snapshot_consistent")
            @Param(description = "True when snapshot capture completed without race conditions.")
            Boolean snapshotConsistent,

            @JsonProperty("live_mutated")
            @Param(description = "Always false for rebase_change_set.")
            Boolean liveMutated,

            @Param(description = "Template format identifier when rebasing a template preview.")
            String format,

            @Param(description = "Template source path or label when rebasing a template preview.")
            String source,

            @JsonProperty("template_digest")
            @Param(description = "Template source digest when rebasing a template preview.")
            String templateDigest,

            @JsonProperty("expected_template_digest")
            @Param(description = "Expected template SHA-256 digest on template_source_conflict.")
            String expectedTemplateDigest,

            @JsonProperty("current_template_digest")
            @Param(description = "Current template SHA-256 digest on template_source_conflict.")
            String currentTemplateDigest,

            @JsonProperty("library_digests")
            @Param(description = "Pinned library digests when rebasing a template preview.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> libraryDigests,

            @JsonProperty("compiler_version")
            @Param(description = "Template compiler version when rebasing a template preview.")
            String compilerVersion,

            @JsonProperty("expected_compiler_version")
            @Param(description = "Expected compiler version on conflict.")
            String expectedCompilerVersion,

            @JsonProperty("current_compiler_version")
            @Param(description = "Current compiler version on conflict.")
            String currentCompilerVersion,

            @JsonProperty("reused_entities")
            @Param(description = "Entities reused by a rebased template preview.")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> reusedEntities,

            @JsonProperty("minted_entities")
            @Param(description = "Entities minted by a rebased template preview.")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> mintedEntities,

            @JsonProperty("existing_similar_entities")
            @Param(description = "Similar existing entities flagged by a rebased template preview.")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> existingSimilarEntities,

            @JsonProperty("review_required")
            @Param(description = "True when human review is required before committing.")
            Boolean reviewRequired,

            @Param(description = "Template compilation diagnostics when rebasing a template preview.")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> diagnostics,

            @JsonProperty("diagnostics_truncated")
            @Param(description = "True when template diagnostics were truncated.")
            Boolean diagnosticsTruncated) {
    }
}
