package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonView;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.sssom.SssomAlignmentTriageService;
import io.github.hakjuoh.protege_mcp.sssom.SssomOntologyExtractor;

/**
 * Shared Live + Headless MCP tool contracts for all 12 SSSOM mapping store, ontology extraction,
 * import/export, validation, and governed triage tools.
 *
 * <p>{@code policy_path} is projected via {@link JsonView} ({@link SchemaViews.DynamicPolicy}) so
 * the live surface advertises it while the project-confined headless surface omits it cleanly.
 */
public interface SssomToolApi {

    String SHA256_PATTERN = "^sha256:[0-9a-f]{64}$";
    String CODE_PATTERN = "^[a-z][a-z0-9_]{0,63}$";

    @McpTool(
            tool = BuiltInTool.LIST_MAPPINGS,
            title = "List Mappings",
            description = "List canonical SSSOM mappings from the project-confined sidecar. "
                    + "Results use deterministic mapping-id order and revision-bound opaque "
                    + "cursor pagination; the ontology is never changed.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = true)
    ListMappingsOutput listMappings(ListMappingsInput input);

    @McpTool(
            tool = BuiltInTool.ADD_MAPPING,
            title = "Add Mapping",
            description = "Add one SSSOM mapping to the project-confined sidecar using an exact "
                    + "expected mapping revision. Requires explicit confirmation, project "
                    + "filesystem read/write authority, and the normal live write gates; it "
                    + "never creates an OWL axiom.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = true)
    MappingMutationOutput addMapping(AddMappingInput input);

    @McpTool(
            tool = BuiltInTool.UPDATE_MAPPING,
            title = "Update Mapping",
            description = "Patch cells or clear optional columns on one existing SSSOM mapping "
                    + "row under exact expected_mapping_revision CAS and explicit confirmation. "
                    + "Never mutates the OWL ontology.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = true)
    UpdateMappingOutput updateMapping(UpdateMappingInput input);

    @McpTool(
            tool = BuiltInTool.REMOVE_MAPPING,
            title = "Remove Mapping",
            description = "Remove one SSSOM mapping by stable mapping id using an exact expected "
                    + "mapping revision. Requires explicit confirmation and the normal project "
                    + "filesystem write gates; it never changes the ontology or Undo history.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    MappingMutationOutput removeMapping(RemoveMappingInput input);

    @McpTool(
            tool = BuiltInTool.UPDATE_MAPPING_SET_METADATA,
            title = "Update Mapping Set Metadata",
            description = "Edit SSSOM mapping-set metadata (mapping_set_title, creator_id, "
                    + "extension_definitions, etc.) and prefix_map entries under exact "
                    + "expected_mapping_revision CAS and explicit confirmation.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = true)
    UpdateMappingSetMetadataOutput updateMappingSetMetadata(UpdateMappingSetMetadataInput input);

    @McpTool(
            tool = BuiltInTool.EXTRACT_MAPPINGS_FROM_ONTOLOGY,
            title = "Extract Mappings From Ontology",
            description = "Extract oboInOwl:hasDbXref and skos:*Match annotations from the active "
                    + "ontology (or imports closure) into the isolated SSSOM candidate store under "
                    + "expected_candidate_revision CAS for governed triage.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = true)
    ExtractMappingsOutput extractMappingsFromOntology(ExtractMappingsInput input);

    @McpTool(
            tool = BuiltInTool.IMPORT_SSSOM,
            title = "Import Sssom",
            description = "Validate and atomically replace or merge the canonical sidecar from a "
                    + "project-confined SSSOM 1.0 TSV file. The operation is all-or-nothing, "
                    + "revision-pinned, explicitly confirmed, and never converts mappings to OWL axioms.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    ImportSssomOutput importSssom(ImportSssomInput input);

    @McpTool(
            tool = BuiltInTool.EXPORT_SSSOM,
            title = "Export Sssom",
            description = "Export the canonical SSSOM sidecar to a project-confined destination. "
                    + "The write is explicitly confirmed, no-clobber by default, target-digest "
                    + "guarded on overwrite, verified, backed up, and atomically replaced.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    ExportSssomOutput exportSssom(ExportSssomInput input);

    @McpTool(
            tool = BuiltInTool.VALIDATE_MAPPINGS,
            title = "Validate Mappings",
            description = "Validate the canonical SSSOM mapping sidecar against structural and "
                    + "effective project-governance rules. Findings are deterministic and "
                    + "revision-bound; the operation writes nothing.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = true)
    ValidateMappingsOutput validateMappings(ValidateMappingsInput input);

    @McpTool(
            tool = BuiltInTool.STAGE_MAPPING_CANDIDATES,
            title = "Stage Mapping Candidates",
            description = "Stage external-matcher SSSOM alignment candidates into an isolated "
                    + "project-confined sidecar without mutating the canonical mapping store. "
                    + "Preserves validation findings for triage and uses candidate-revision CAS "
                    + "plus explicit confirmation.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    StageMappingCandidatesOutput stageMappingCandidates(StageMappingCandidatesInput input);

    @McpTool(
            tool = BuiltInTool.PREVIEW_MAPPING_TRIAGE,
            title = "Preview Mapping Triage",
            description = "Compute a read-only deterministic 1:1 triage projection across canonical "
                    + "and staged SSSOM stores, separating recommended non-conflicting hits, "
                    + "bounded conflict groups ready for ask_user_choice disambiguation, deferred "
                    + "hits, and blocked invalid candidates.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = true)
    PreviewMappingTriageOutput previewMappingTriage(PreviewMappingTriageInput input);

    @McpTool(
            tool = BuiltInTool.COMMIT_MAPPING_TRIAGE,
            title = "Commit Mapping Triage",
            description = "Atomically promote accepted staged candidates into the canonical SSSOM "
                    + "store and discard rejected candidates under dual-revision CAS, full "
                    + "pre-commit validation, and project locking.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    CommitMappingTriageOutput commitMappingTriage(CommitMappingTriageInput input);

    // ---- Inputs ----

    record ListMappingsInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @Param(min = 1, max = 200,
                    description = "Maximum entries to return per page (1-200).")
            Integer limit,

            @Param(minLength = 1, maxLength = 512,
                    description = "Opaque pagination cursor returned by a previous page.")
            String cursor) {
    }

    record ValidateMappingsInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("entity_check_side")
            @Param(enumValues = {"both", "target_only", "source_only", "none"},
                    description = "Which mapping endpoints to verify against the captured ontology closure: both (default), target_only (skip missing/deprecated checks on external subject_ids), source_only, or none.")
            String entityCheckSide,

            @Param(min = 1, max = 200,
                    description = "Maximum entries to return per page (1-200).")
            Integer limit,

            @Param(minLength = 1, maxLength = 512,
                    description = "Opaque pagination cursor returned by a previous page.")
            String cursor) {
    }

    record AddMappingInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("expected_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the canonical mapping store for compare-and-swap protection.")
            String expectedMappingRevision,

            @Param(required = true, maxProperties = 128,
                    description = "SSSOM mapping row fields (e.g., subject_id, predicate_id, object_id, mapping_justification).")
            @Items(minLength = 0, maxLength = 65_536)
            Map<String, String> mapping,

            @JsonProperty("mapping_set_id")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional mapping_set_id IRI when creating a new mapping store.")
            String mappingSetId,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional license IRI when creating a new mapping store.")
            String license,

            @JsonProperty("prefix_map")
            @Param(maxProperties = 128,
                    description = "Optional prefix-to-IRI map merged into the mapping set curie_map.")
            @Items(minLength = 0, maxLength = 65_536)
            Map<String, String> prefixMap,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to write the mapping.")
            Boolean confirm) {
    }

    record UpdateMappingInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("expected_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the canonical mapping store for compare-and-swap protection.")
            String expectedMappingRevision,

            @JsonProperty("mapping_id")
            @Param(required = true, minLength = 1, maxLength = 65_536,
                    description = "Identifier of the mapping row to update.")
            String mappingId,

            @Param(maxProperties = 128,
                    description = "Map of SSSOM column names to replacement values.")
            @Items(minLength = 0, maxLength = 65_536)
            Map<String, String> patch,

            @JsonProperty("clear_columns")
            @Param(maxItems = 64,
                    description = "List of SSSOM column names to clear on the target mapping row.")
            @Items(minLength = 1, maxLength = 128)
            List<String> clearColumns,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to update the mapping.")
            Boolean confirm) {
    }

    record RemoveMappingInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("expected_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the canonical mapping store for compare-and-swap protection.")
            String expectedMappingRevision,

            @JsonProperty("mapping_id")
            @Param(required = true, minLength = 1, maxLength = 65_536,
                    description = "Identifier of the mapping row to remove.")
            String mappingId,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to remove the mapping.")
            Boolean confirm) {
    }

    record UpdateMappingSetMetadataInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("expected_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the canonical mapping store for compare-and-swap protection.")
            String expectedMappingRevision,

            @Param(maxProperties = 128,
                    description = "Mapping-set header metadata keys and values to set or update.")
            Map<String, Object> metadata,

            @JsonProperty("remove_metadata_keys")
            @Param(maxItems = 64,
                    description = "Header metadata keys to remove from the mapping set.")
            @Items(minLength = 1, maxLength = 128)
            List<String> removeMetadataKeys,

            @JsonProperty("prefix_map")
            @Param(maxProperties = 128,
                    description = "Prefix-to-IRI entries to add or update in curie_map.")
            @Items(minLength = 0, maxLength = 65_536)
            Map<String, String> prefixMap,

            @JsonProperty("remove_prefixes")
            @Param(maxItems = 64,
                    description = "Prefix names to remove from curie_map.")
            @Items(minLength = 1, maxLength = 64)
            List<String> removePrefixes,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to update mapping set metadata.")
            Boolean confirm) {
    }

    record ExtractMappingsInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("candidates_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit candidate store path for projects without a governing policy.")
            String candidatesPath,

            @JsonProperty("expected_candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the candidate store for compare-and-swap protection.")
            String expectedCandidateRevision,

            @Param(required = true, enumValues = {"replace", "merge"},
                    description = "Candidate write mode: replace existing candidates or merge with them.")
            String mode,

            @JsonProperty("include_imports")
            @Param(description = "Include mapping annotations from imported ontologies (default false).")
            Boolean includeImports,

            @Param(minLength = 1, maxLength = 256,
                    description = "Default SEMAPV mapping_justification CURIE/IRI assigned to extracted rows.")
            String justification,

            @JsonProperty("max_mappings")
            @Param(min = 1, max = SssomOntologyExtractor.DEFAULT_MAX_MAPPINGS,
                    description = "Maximum number of mapping rows to extract.")
            Integer maxMappings,

            @JsonProperty("mapping_set_id")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional mapping_set_id IRI when creating a new candidate store.")
            String mappingSetId,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional license IRI when creating a new candidate store.")
            String license,

            @JsonProperty("prefix_map")
            @Param(maxProperties = 128,
                    description = "Optional prefix-to-IRI map merged into the candidate store curie_map.")
            @Items(minLength = 0, maxLength = 65_536)
            Map<String, String> prefixMap,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to write extracted candidates.")
            Boolean confirm) {
    }

    record ImportSssomInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("expected_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the canonical mapping store for compare-and-swap protection.")
            String expectedMappingRevision,

            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Project-confined SSSOM 1.0 TSV source.")
            String source,

            @Param(required = true, enumValues = {"replace", "merge"},
                    description = "Import mode: replace the canonical mapping set or merge incoming rows.")
            String mode,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to import the SSSOM file.")
            Boolean confirm) {
    }

    record ExportSssomInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("expected_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the canonical mapping store for compare-and-swap protection.")
            String expectedMappingRevision,

            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Existing project-confined destination directory/file.")
            String destination,

            @Param(description = "Allow overwriting an existing destination file (default false).")
            Boolean overwrite,

            @JsonProperty("expected_target_digest")
            @Param(pattern = SHA256_PATTERN,
                    description = "Optional expected SHA-256 digest of an existing destination file for compare-and-swap protection.")
            String expectedTargetDigest,

            @JsonProperty("spreadsheet_safe")
            @Param(description = "Escape formula-like leading characters for safer spreadsheet import (default false).")
            Boolean spreadsheetSafe,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to export the SSSOM file.")
            Boolean confirm) {
    }

    record StageMappingCandidatesInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("candidates_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit candidate store path for projects without a governing policy.")
            String candidatesPath,

            @JsonProperty("expected_candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the candidate store for compare-and-swap protection.")
            String expectedCandidateRevision,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Project-confined external-matcher SSSOM 1.0 TSV source.")
            String source,

            @Param(minItems = 1, maxItems = 5_000,
                    description = "Inline SSSOM candidate mapping rows to stage (alternative to source).")
            @Items(minLength = 0, maxLength = 65_536)
            List<Map<String, String>> records,

            @JsonProperty("mapping_set_id")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional mapping_set_id IRI when creating a new candidate store.")
            String mappingSetId,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional license IRI when creating a new candidate store.")
            String license,

            @JsonProperty("prefix_map")
            @Param(maxProperties = 128,
                    description = "Optional prefix-to-IRI map merged into the candidate store curie_map.")
            @Items(minLength = 0, maxLength = 65_536)
            Map<String, String> prefixMap,

            @Param(required = true, enumValues = {"replace", "merge"},
                    description = "Staging mode: replace existing staged candidates or merge with them.")
            String mode,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to stage candidates.")
            Boolean confirm) {
    }

    record PreviewMappingTriageInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("candidates_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit candidate store path for projects without a governing policy.")
            String candidatesPath,

            @Param(min = 1, max = SssomAlignmentTriageService.MAX_PREVIEW_LIMIT,
                    description = "Maximum candidate rows to return per page.")
            Integer limit,

            @JsonProperty("max_conflicts")
            @Param(min = 1, max = SssomAlignmentTriageService.MAX_CONFLICTS,
                    description = "Maximum conflict groups to include in the preview.")
            Integer maxConflicts,

            @Param(minLength = 1, maxLength = 128,
                    description = "Opaque pagination cursor returned by a previous preview_mapping_triage call.")
            String cursor,

            @JsonProperty("min_confidence")
            @Param(minNumber = 0.0, maxNumber = 1.0,
                    description = "Filter to candidates with confidence >= min_confidence (0.0-1.0).")
            Double minConfidence,

            @JsonProperty("max_confidence")
            @Param(minNumber = 0.0, maxNumber = 1.0,
                    description = "Filter to candidates with confidence <= max_confidence (0.0-1.0).")
            Double maxConfidence,

            @JsonProperty("subject_prefix")
            @Param(minLength = 1, maxLength = 512,
                    description = "Filter candidates whose subject_id starts with this prefix.")
            String subjectPrefix,

            @JsonProperty("object_prefix")
            @Param(minLength = 1, maxLength = 512,
                    description = "Filter candidates whose object_id starts with this prefix.")
            String objectPrefix,

            @JsonProperty("predicate_id")
            @Param(minLength = 1, maxLength = 512,
                    description = "Filter candidates matching this exact predicate_id.")
            String predicateId,

            @JsonProperty("only_conflicts")
            @Param(description = "When true, return only candidates participating in conflict groups (default false).")
            Boolean onlyConflicts,

            @JsonProperty("include_entity_context")
            @Param(description = "Include local entity labels and definitions alongside candidates (default false).")
            Boolean includeEntityContext,

            @JsonProperty("semantic_check")
            @Param(enumValues = {"structural", "reasoner", "none"},
                    description = "Semantic validation mode for candidate mappings: structural, reasoner, or none.")
            String semanticCheck) {
    }

    record CommitMappingTriageInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit canonical store path for projects without a governing policy.")
            String path,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @JsonProperty("candidates_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Explicit candidate store path for projects without a governing policy.")
            String candidatesPath,

            @JsonProperty("expected_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the canonical mapping store for compare-and-swap protection.")
            String expectedMappingRevision,

            @JsonProperty("expected_candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Expected SHA-256 revision of the candidate store for compare-and-swap protection.")
            String expectedCandidateRevision,

            @JsonProperty("accept_mapping_ids")
            @Param(maxItems = 5_000,
                    description = "Candidate mapping IDs to promote into the canonical mapping store. At most one candidate per 1:1 conflict group may be accepted per commit (promote intentional non-exact overlaps in separate commits or via add_mapping).")
            @Items(minLength = 1, maxLength = 65_536)
            List<String> acceptMappingIds,

            @JsonProperty("reject_mapping_ids")
            @Param(maxItems = 5_000,
                    description = "Candidate mapping IDs to reject and remove from the candidate store.")
            @Items(minLength = 1, maxLength = 65_536)
            List<String> rejectMappingIds,

            @JsonProperty("reject_reasons")
            @Param(maxProperties = 5_000,
                    description = "Optional map of rejected candidate IDs to human-readable rejection rationales.")
            Map<String, Object> rejectReasons,

            @JsonProperty("mapping_set_id")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional mapping_set_id IRI when initializing a new canonical mapping store.")
            String mappingSetId,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional license IRI when initializing a new canonical mapping store.")
            String license,

            @JsonProperty("prefix_map")
            @Param(maxProperties = 128,
                    description = "Optional prefix-to-IRI map merged into the canonical store curie_map.")
            @Items(minLength = 0, maxLength = 65_536)
            Map<String, String> prefixMap,

            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Required confirmation flag (must be true) to commit triage decisions.")
            Boolean confirm) {
    }

    // ---- Outputs ----

    record MappingRecordOutput(
            @JsonProperty("mapping_id")
            @Param(required = true, minLength = 1, maxLength = 65_536, description = "Stable SSSOM mapping row identifier.")
            String mappingId,
            @JsonProperty("subject_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Subject CURIE or IRI.")
            String subjectId,
            @JsonProperty("predicate_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Mapping predicate CURIE or IRI.")
            String predicateId,
            @JsonProperty("object_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Object CURIE or IRI.")
            String objectId,
            @Param(required = true, maxProperties = 128, description = "Complete SSSOM row column values.")
            @Items(minLength = 0, maxLength = 65_536)
            Map<String, String> cells) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MappingFindingOutput(
            @Param(required = true, enumValues = {"error", "warning"}, description = "Finding severity.")
            String severity,
            @Param(required = true, pattern = CODE_PATTERN, description = "Machine-readable finding code.")
            String code,
            @JsonProperty("mapping_id")
            @Param(minLength = 1, maxLength = 65_536, description = "Affected mapping row identifier.")
            String mappingId,
            @Param(minLength = 1, maxLength = 128, description = "Affected SSSOM column name.")
            String column,
            @Param(required = true, minLength = 1, maxLength = 1024, description = "Human-readable finding message.")
            String message) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ListMappingsOutput(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Canonical store path.")
            String path,
            @Param(required = true, description = "True when the canonical mapping file exists on disk.")
            boolean exists,
            @JsonProperty("mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 revision digest of the canonical store.")
            String mappingRevision,
            @JsonProperty("canonical_bytes")
            @Param(required = true, min = 0, max = 67_108_864, description = "Canonical byte size of the mapping store.")
            int canonicalBytes,
            @JsonProperty("record_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total mapping rows in the store.")
            int recordCount,
            @Param(required = true, description = "True when the canonical store passes validation without errors.")
            boolean valid,
            @JsonProperty("error_count")
            @Param(required = true, min = 0, max = 2_000, description = "Total validation error count.")
            int errorCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 2_000, description = "Total validation warning count.")
            int warningCount,
            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when validation findings were truncated.")
            boolean findingsTruncated,
            @Param(required = true, min = 0, max = 200, description = "Number of mapping rows returned in this page.")
            int returned,
            @JsonProperty("next_cursor")
            @Param(minLength = 1, maxLength = 512, description = "Opaque cursor for fetching the next page.")
            String nextCursor,
            @Param(required = true, maxItems = 200, description = "Mapping rows for this page.")
            List<MappingRecordOutput> items) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ValidateMappingsOutput(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Canonical store path.")
            String path,
            @Param(required = true, description = "True when the canonical mapping file exists on disk.")
            boolean exists,
            @JsonProperty("mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 revision digest of the canonical store.")
            String mappingRevision,
            @JsonProperty("canonical_bytes")
            @Param(required = true, min = 0, max = 67_108_864, description = "Canonical byte size of the mapping store.")
            int canonicalBytes,
            @JsonProperty("record_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total mapping rows in the store.")
            int recordCount,
            @Param(required = true, description = "True when validation succeeded with zero errors.")
            boolean valid,
            @JsonProperty("error_count")
            @Param(required = true, min = 0, max = 2_000, description = "Total validation error count.")
            int errorCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 2_000, description = "Total validation warning count.")
            int warningCount,
            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when findings exceeded the internal cap.")
            boolean findingsTruncated,
            @JsonProperty("entity_check_side")
            @Param(enumValues = {"both", "target_only", "source_only", "none"},
                    description = "Entity-closure validation side applied.")
            String entityCheckSide,
            @Param(required = true, min = 0, max = 200, description = "Number of findings returned in this page.")
            int returned,
            @JsonProperty("next_cursor")
            @Param(minLength = 1, maxLength = 512, description = "Opaque cursor for fetching the next findings page.")
            String nextCursor,
            @Param(required = true, maxItems = 200, description = "Validation findings for this page.")
            List<MappingFindingOutput> findings) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MappingMutationOutput(
            @Param(required = true, description = "True when the mutation was committed atomically.")
            boolean committed,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Canonical store path.")
            String path,
            @JsonProperty("previous_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Prior SHA-256 revision before commit.")
            String previousMappingRevision,
            @JsonProperty("mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "New SHA-256 revision after commit.")
            String mappingRevision,
            @JsonProperty("record_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total rows in the canonical store after commit.")
            int recordCount,
            @Param(required = true, min = 0, max = 67_108_864, description = "Written UTF-8 byte size.")
            int bytes,
            @JsonProperty("backup_path")
            @Param(minLength = 1, maxLength = 4096, description = "Verified previous target backup path when present.")
            String backupPath,
            @Param(required = true, description = "True when the updated store validates without errors.")
            boolean valid,
            @JsonProperty("error_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation error count after commit.")
            int errorCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation warning count after commit.")
            int warningCount,
            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when findings were truncated.")
            boolean findingsTruncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record UpdateMappingOutput(
            @Param(required = true, description = "True when the update was committed atomically.")
            boolean committed,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Canonical store path.")
            String path,
            @JsonProperty("previous_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Prior SHA-256 revision before commit.")
            String previousMappingRevision,
            @JsonProperty("mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "New SHA-256 revision after commit.")
            String mappingRevision,
            @JsonProperty("record_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total rows in the canonical store.")
            int recordCount,
            @Param(required = true, min = 0, max = 67_108_864, description = "Written UTF-8 byte size.")
            int bytes,
            @JsonProperty("backup_path")
            @Param(minLength = 1, maxLength = 4096, description = "Verified previous target backup path when present.")
            String backupPath,
            @Param(required = true, description = "True when the updated store validates without errors.")
            boolean valid,
            @JsonProperty("error_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation error count.")
            int errorCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation warning count.")
            int warningCount,
            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when findings were truncated.")
            boolean findingsTruncated,
            @JsonProperty("updated_mapping_id")
            @Param(required = true, minLength = 1, maxLength = 65_536, description = "Stable identifier of the updated mapping row.")
            String updatedMappingId) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record UpdateMappingSetMetadataOutput(
            @Param(required = true, description = "True when metadata changes were committed atomically.")
            boolean committed,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Canonical store path.")
            String path,
            @JsonProperty("previous_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Prior SHA-256 revision before commit.")
            String previousMappingRevision,
            @JsonProperty("mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "New SHA-256 revision after commit.")
            String mappingRevision,
            @JsonProperty("record_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total rows in the canonical store.")
            int recordCount,
            @Param(required = true, min = 0, max = 67_108_864, description = "Written UTF-8 byte size.")
            int bytes,
            @JsonProperty("backup_path")
            @Param(minLength = 1, maxLength = 4096, description = "Verified previous target backup path when present.")
            String backupPath,
            @Param(required = true, description = "True when the updated store validates without errors.")
            boolean valid,
            @JsonProperty("error_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation error count.")
            int errorCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation warning count.")
            int warningCount,
            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when findings were truncated.")
            boolean findingsTruncated,
            @Param(required = true, maxProperties = 128, jsonDepth = 2,
                    description = "Effective SSSOM mapping-set header metadata.")
            Map<String, Object> metadata,
            @JsonProperty("prefix_map")
            @Param(required = true, maxProperties = 128, description = "Effective curie_map prefix bindings.")
            @Items(minLength = 0, maxLength = 65_536)
            Map<String, String> prefixMap) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ImportSssomOutput(
            @Param(required = true, description = "True when the import was committed atomically.")
            boolean committed,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Canonical store path.")
            String path,
            @JsonProperty("previous_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Prior SHA-256 revision before import.")
            String previousMappingRevision,
            @JsonProperty("mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "New SHA-256 revision after import.")
            String mappingRevision,
            @JsonProperty("record_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total rows in the canonical store after import.")
            int recordCount,
            @Param(required = true, min = 0, max = 67_108_864, description = "Written UTF-8 byte size.")
            int bytes,
            @JsonProperty("backup_path")
            @Param(minLength = 1, maxLength = 4096, description = "Verified previous target backup path when present.")
            String backupPath,
            @Param(required = true, description = "True when the imported store validates without errors.")
            boolean valid,
            @JsonProperty("error_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation error count.")
            int errorCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation warning count.")
            int warningCount,
            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when findings were truncated.")
            boolean findingsTruncated,
            @Param(required = true, enumValues = {"replace", "merge"}, description = "Import mode applied.")
            String mode,
            @JsonProperty("source_records")
            @Param(required = true, min = 0, max = 100_000, description = "Count of rows read from the source file.")
            int sourceRecords) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExportSssomOutput(
            @Param(required = true, description = "True when the export was written atomically.")
            boolean committed,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Exported file path.")
            String path,
            @JsonProperty("mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Canonical store revision exported.")
            String mappingRevision,
            @Param(required = true, pattern = SHA256_PATTERN, description = "SHA-256 digest of the exported file.")
            String sha256,
            @Param(required = true, min = 0, max = 67_108_864, description = "Exported byte size.")
            int bytes,
            @JsonProperty("backup_path")
            @Param(minLength = 1, maxLength = 4096, description = "Verified previous target backup path when overwritten.")
            String backupPath,
            @JsonProperty("spreadsheet_safe")
            @Param(required = true, description = "True when spreadsheet formula-escaping was enabled.")
            boolean spreadsheetSafe,
            @Param(required = true, description = "True when the exported TSV preserves exact cell values losslessly.")
            boolean lossless) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExtractMappingsOutput(
            @Param(required = true, description = "True when extracted candidates were staged atomically.")
            boolean committed,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Staged candidate store path.")
            String path,
            @JsonProperty("previous_candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Prior SHA-256 revision of the candidate store.")
            String previousCandidateRevision,
            @JsonProperty("candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "New SHA-256 revision of the candidate store.")
            String candidateRevision,
            @JsonProperty("record_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total rows in the candidate store after staging.")
            int recordCount,
            @Param(required = true, min = 0, max = 67_108_864, description = "Written UTF-8 byte size.")
            int bytes,
            @JsonProperty("backup_path")
            @Param(minLength = 1, maxLength = 4096, description = "Verified previous candidate backup path when present.")
            String backupPath,
            @Param(required = true, enumValues = {"replace", "merge"}, description = "Candidate staging mode applied.")
            String mode,
            @JsonProperty("extracted_count")
            @Param(required = true, min = 0, max = SssomOntologyExtractor.DEFAULT_MAX_MAPPINGS,
                    description = "Number of mapping rows extracted from ontology annotations.")
            int extractedCount,
            @JsonProperty("skipped_count")
            @Param(required = true, min = 0, max = 100_000,
                    description = "Number of annotations skipped due to invalid/unresolvable targets.")
            int skippedCount,
            @Param(required = true, description = "True when extraction stopped at max_mappings.")
            boolean truncated,
            @JsonProperty("unresolved_prefixes")
            @Param(required = true, maxItems = 256,
                    description = "CURIE prefixes encountered without prefix-map expansions.")
            @Items(minLength = 1, maxLength = 128)
            List<String> unresolvedPrefixes,
            @Param(required = true, description = "True when the candidate store validates without errors.")
            boolean valid,
            @JsonProperty("error_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation error count.")
            int errorCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation warning count.")
            int warningCount,
            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when findings were truncated.")
            boolean findingsTruncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record StageMappingCandidatesOutput(
            @Param(required = true, description = "True when candidates were staged atomically.")
            boolean committed,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Staged candidate store path.")
            String path,
            @JsonProperty("previous_candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Prior SHA-256 revision of the candidate store.")
            String previousCandidateRevision,
            @JsonProperty("candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "New SHA-256 revision of the candidate store.")
            String candidateRevision,
            @JsonProperty("record_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total rows in the candidate store.")
            int recordCount,
            @Param(required = true, min = 0, max = 67_108_864, description = "Written UTF-8 byte size.")
            int bytes,
            @JsonProperty("backup_path")
            @Param(minLength = 1, maxLength = 4096, description = "Verified previous candidate backup path when present.")
            String backupPath,
            @Param(required = true, enumValues = {"replace", "merge"}, description = "Staging mode applied.")
            String mode,
            @JsonProperty("source_records")
            @Param(required = true, min = 0, max = 100_000, description = "Number of candidate rows supplied.")
            int sourceRecords,
            @Param(required = true, description = "True when the candidate store validates without errors.")
            boolean valid,
            @JsonProperty("error_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation error count.")
            int errorCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation warning count.")
            int warningCount,
            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when findings were truncated.")
            boolean findingsTruncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record EntityContextOutput(
            @Param(required = true, minLength = 1, maxLength = 65_536, description = "Expanded entity IRI.")
            String iri,
            @Param(minLength = 0, maxLength = 65_536, description = "Entity rdfs:label.")
            String label,
            @Param(minLength = 0, maxLength = 65_536, description = "Entity definition annotation.")
            String definition,
            @JsonProperty("direct_parents")
            @Param(maxItems = 32, description = "Direct superclass labels or IRIs.")
            @Items(minLength = 0, maxLength = 65_536)
            List<String> directParents,
            @JsonProperty("sibling_count")
            @Param(min = 0, max = 100_000, description = "Count of sibling classes under direct parents.")
            Integer siblingCount,
            @Param(description = "True when owl:deprecated is asserted on this entity.")
            Boolean deprecated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TriageSummaryOutput(
            @JsonProperty("mapping_id")
            @Param(required = true, minLength = 1, maxLength = 65_536, description = "Candidate mapping identifier.")
            String mappingId,
            @JsonProperty("subject_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Subject CURIE or IRI.")
            String subjectId,
            @JsonProperty("predicate_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Mapping predicate CURIE or IRI.")
            String predicateId,
            @JsonProperty("object_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Object CURIE or IRI.")
            String objectId,
            @Param(minLength = 1, maxLength = 128, description = "Candidate confidence score string.")
            String confidence,
            @JsonProperty("specificity_rank")
            @Param(required = true, min = 0, max = 10, description = "Predicate specificity rank (higher is more specific).")
            int specificityRank,
            @JsonProperty("deprecation_score")
            @Param(required = true, min = 0, max = 2, description = "Deprecation penalty count (0-2).")
            int deprecationScore,
            @JsonProperty("subject_context")
            @Param(description = "Local ontology context for the subject entity.")
            EntityContextOutput subjectContext,
            @JsonProperty("object_context")
            @Param(description = "Local ontology context for the object entity.")
            EntityContextOutput objectContext) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ConflictCandidateOutput(
            @JsonProperty("mapping_id")
            @Param(required = true, minLength = 1, maxLength = 65_536, description = "Candidate mapping identifier.")
            String mappingId,
            @JsonProperty("subject_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Subject CURIE or IRI.")
            String subjectId,
            @JsonProperty("predicate_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Mapping predicate CURIE or IRI.")
            String predicateId,
            @JsonProperty("object_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Object CURIE or IRI.")
            String objectId,
            @Param(minLength = 1, maxLength = 128, description = "Candidate confidence score string.")
            String confidence,
            @JsonProperty("specificity_rank")
            @Param(required = true, min = 0, max = 10, description = "Predicate specificity rank.")
            int specificityRank,
            @JsonProperty("deprecation_score")
            @Param(required = true, min = 0, max = 2, description = "Deprecation penalty count (0-2).")
            int deprecationScore,
            @JsonProperty("subject_context")
            @Param(description = "Local ontology context for the subject entity.")
            EntityContextOutput subjectContext,
            @JsonProperty("object_context")
            @Param(description = "Local ontology context for the object entity.")
            EntityContextOutput objectContext,
            @Param(required = true, description = "True when this candidate is the deterministic conflict winner.")
            boolean recommended,
            @Param(required = true, enumValues = {"recommended", "deferred"}, description = "Triage recommendation status.")
            String status,
            @Param(required = true, minLength = 1, maxLength = 128, description = "Machine-readable rationale for status.")
            String reason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AskUserChoiceOptionOutput(
            @Param(required = true, minLength = 1, maxLength = 65_536, description = "Stable choice option identifier.")
            String id,
            @Param(required = true, minLength = 1, maxLength = 512, description = "Short choice option label.")
            String label,
            @Param(minLength = 1, maxLength = 1024, description = "Optional supporting choice description.")
            String description) {
    }

    record AskUserChoicePromptOutput(
            @Param(required = true, minLength = 1, maxLength = 1024, description = "Disambiguation question for ask_user_choice.")
            String question,
            @Param(required = true, minItems = 2, maxItems = 10, description = "Bounded choice options.")
            List<AskUserChoiceOptionOutput> options,
            @JsonProperty("default_option")
            @Param(required = true, minLength = 1, maxLength = 65_536, description = "Recommended default option identifier.")
            String defaultOption) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ConflictGroupOutput(
            @JsonProperty("group_id")
            @Param(required = true, minLength = 1, maxLength = 128, description = "Deterministic conflict group identifier.")
            String groupId,
            @JsonProperty("subject_ids")
            @Param(required = true, maxItems = 5_000, description = "Subject identifiers participating in the conflict group.")
            @Items(minLength = 0, maxLength = 65_536)
            List<String> subjectIds,
            @JsonProperty("object_ids")
            @Param(required = true, maxItems = 5_000, description = "Object identifiers participating in the conflict group.")
            @Items(minLength = 0, maxLength = 65_536)
            List<String> objectIds,
            @JsonProperty("winner_mapping_id")
            @Param(minLength = 1, maxLength = 65_536, description = "Deterministic winning candidate mapping_id when unambiguous.")
            String winnerMappingId,
            @Param(required = true, maxItems = 5_000, description = "Competing candidate entries in deterministic ranking order.")
            List<ConflictCandidateOutput> candidates,
            @JsonProperty("ask_user_choice_prompt")
            @Param(required = true, description = "Ready-to-present ask_user_choice payload for resolving this conflict.")
            AskUserChoicePromptOutput askUserChoicePrompt) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DeferredCandidateOutput(
            @JsonProperty("mapping_id")
            @Param(required = true, minLength = 1, maxLength = 65_536, description = "Deferred candidate mapping identifier.")
            String mappingId,
            @JsonProperty("subject_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Subject CURIE or IRI.")
            String subjectId,
            @JsonProperty("predicate_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Mapping predicate CURIE or IRI.")
            String predicateId,
            @JsonProperty("object_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Object CURIE or IRI.")
            String objectId,
            @Param(required = true, minLength = 1, maxLength = 128, description = "Deferral reason code.")
            String reason,
            @JsonProperty("superseded_by")
            @Param(minLength = 1, maxLength = 65_536, description = "Canonical or winning mapping_id superseding this candidate.")
            String supersededBy) {
    }

    record BlockedCandidateOutput(
            @JsonProperty("mapping_id")
            @Param(required = true, minLength = 1, maxLength = 65_536, description = "Blocked candidate mapping identifier.")
            String mappingId,
            @JsonProperty("subject_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Subject CURIE or IRI.")
            String subjectId,
            @JsonProperty("predicate_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Mapping predicate CURIE or IRI.")
            String predicateId,
            @JsonProperty("object_id")
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Object CURIE or IRI.")
            String objectId,
            @Param(required = true, maxItems = 64, description = "Blocking reason codes.")
            @Items(minLength = 1, maxLength = 128)
            List<String> reasons,
            @Param(required = true, maxItems = 2_000, description = "Validation findings blocking promotion.")
            List<MappingFindingOutput> findings) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SemanticFindingOutput(
            @JsonProperty("mapping_id")
            @Param(minLength = 1, maxLength = 65_536, description = "Affected candidate mapping identifier.")
            String mappingId,
            @Param(required = true, minLength = 1, maxLength = 64, description = "Semantic finding severity.")
            String severity,
            @Param(required = true, minLength = 1, maxLength = 128, description = "Semantic finding category.")
            String kind,
            @JsonProperty("subject_id")
            @Param(minLength = 0, maxLength = 65_536, description = "Subject CURIE or IRI.")
            String subjectId,
            @JsonProperty("predicate_id")
            @Param(minLength = 0, maxLength = 65_536, description = "Predicate CURIE or IRI.")
            String predicateId,
            @JsonProperty("object_id")
            @Param(minLength = 0, maxLength = 65_536, description = "Object CURIE or IRI.")
            String objectId,
            @Param(minLength = 0, maxLength = 65_536, description = "Conflicting axiom or entity description.")
            String conflict,
            @Param(minLength = 0, maxLength = 65_536, description = "Human-readable semantic finding message.")
            String message,
            @JsonProperty("tested_count")
            @Param(min = 0, max = 100_000, description = "Count of mappings tested during reasoner check.")
            Integer testedCount,
            @JsonProperty("unsatisfiable_classes")
            @Param(maxItems = 50, description = "Classes rendered unsatisfiable by projected mapping axioms.")
            @Items(minLength = 1, maxLength = 65_536)
            List<String> unsatisfiableClasses,
            @JsonProperty("projected_owl_axiom")
            @Param(minLength = 1, maxLength = 512, description = "Projected OWL bridge axiom evaluated.")
            String projectedOwlAxiom,
            @JsonProperty("review_required")
            @Param(description = "True when semantic judgment is required before promotion.")
            Boolean reviewRequired) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PreviewMappingTriageOutput(
            @JsonProperty("mapping_path")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Canonical mapping store path.")
            String mappingPath,
            @JsonProperty("candidates_path")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Staged candidate store path.")
            String candidatesPath,
            @JsonProperty("mapping_exists")
            @Param(required = true, description = "True when canonical store exists on disk.")
            boolean mappingExists,
            @JsonProperty("candidates_exists")
            @Param(required = true, description = "True when candidate store exists on disk.")
            boolean candidatesExists,
            @JsonProperty("mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Current canonical store SHA-256 revision.")
            String mappingRevision,
            @JsonProperty("candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Current candidate store SHA-256 revision.")
            String candidateRevision,
            @JsonProperty("canonical_valid")
            @Param(required = true, description = "True when canonical store validates cleanly.")
            boolean canonicalValid,
            @JsonProperty("candidate_valid")
            @Param(required = true, description = "True when candidate store validates cleanly.")
            boolean candidateValid,
            @JsonProperty("total_candidates")
            @Param(required = true, min = 0, max = 100_000, description = "Total staged candidate rows.")
            int totalCandidates,
            @JsonProperty("filtered_candidates")
            @Param(min = 0, max = 100_000, description = "Candidate rows matching active query filters.")
            Integer filteredCandidates,
            @JsonProperty("recommended_accept_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of non-conflicting candidates recommended for acceptance.")
            int recommendedAcceptCount,
            @JsonProperty("conflict_group_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of 1:1 conflict groups requiring review.")
            int conflictGroupCount,
            @JsonProperty("deferred_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of deferred candidates.")
            int deferredCount,
            @JsonProperty("blocked_invalid_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of candidates blocked by validation errors.")
            int blockedInvalidCount,
            @JsonProperty("recommended_accept")
            @Param(required = true, maxItems = SssomAlignmentTriageService.MAX_PREVIEW_LIMIT,
                    description = "Page of non-conflicting candidates recommended for promotion.")
            List<TriageSummaryOutput> recommendedAccept,
            @JsonProperty("conflict_groups")
            @Param(required = true, maxItems = SssomAlignmentTriageService.MAX_CONFLICTS,
                    description = "Bounded 1:1 conflict groups with disambiguation prompts.")
            List<ConflictGroupOutput> conflictGroups,
            @Param(required = true, maxItems = SssomAlignmentTriageService.MAX_PREVIEW_LIMIT,
                    description = "Page of deferred candidates.")
            List<DeferredCandidateOutput> deferred,
            @JsonProperty("blocked_invalid")
            @Param(required = true, maxItems = SssomAlignmentTriageService.MAX_PREVIEW_LIMIT,
                    description = "Page of candidates blocked by validation findings.")
            List<BlockedCandidateOutput> blockedInvalid,
            @Param(required = true, description = "True when any preview list was truncated.")
            boolean truncated,
            @JsonProperty("has_more")
            @Param(description = "True when additional candidate pages remain.")
            Boolean hasMore,
            @JsonProperty("next_cursor")
            @Param(minLength = 1, maxLength = 128, description = "Opaque cursor for fetching the next triage page.")
            String nextCursor,
            @JsonProperty("semantic_findings")
            @Param(maxItems = 200, description = "Optional structural or reasoner semantic conflict findings.")
            List<SemanticFindingOutput> semanticFindings) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CommitMappingTriageOutput(
            @Param(required = true, description = "True when triage decisions were committed atomically.")
            boolean committed,
            @JsonProperty("mapping_path")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Canonical store path.")
            String mappingPath,
            @JsonProperty("candidates_path")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Candidate store path.")
            String candidatesPath,
            @JsonProperty("previous_mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Prior canonical store SHA-256 revision.")
            String previousMappingRevision,
            @JsonProperty("mapping_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "New canonical store SHA-256 revision.")
            String mappingRevision,
            @JsonProperty("previous_candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "Prior candidate store SHA-256 revision.")
            String previousCandidateRevision,
            @JsonProperty("candidate_revision")
            @Param(required = true, pattern = SHA256_PATTERN, description = "New candidate store SHA-256 revision.")
            String candidateRevision,
            @JsonProperty("promoted_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of candidates promoted to canonical store.")
            int promotedCount,
            @JsonProperty("rejected_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of candidates rejected and removed.")
            int rejectedCount,
            @JsonProperty("remaining_candidate_count")
            @Param(required = true, min = 0, max = 100_000, description = "Count of untriaged candidates remaining.")
            int remainingCandidateCount,
            @JsonProperty("canonical_record_count")
            @Param(required = true, min = 0, max = 100_000, description = "Total rows in the canonical store after commit.")
            int canonicalRecordCount,
            @JsonProperty("mapping_backup_path")
            @Param(minLength = 1, maxLength = 4096, description = "Verified previous canonical backup path when present.")
            String mappingBackupPath,
            @JsonProperty("candidate_backup_path")
            @Param(minLength = 1, maxLength = 4096, description = "Verified previous candidate backup path when present.")
            String candidateBackupPath,
            @Param(required = true, description = "True when updated stores validate without errors.")
            boolean valid,
            @JsonProperty("error_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation error count.")
            int errorCount,
            @JsonProperty("warning_count")
            @Param(required = true, min = 0, max = 2_000, description = "Validation warning count.")
            int warningCount,
            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when validation findings were truncated.")
            boolean findingsTruncated) {
    }
}
