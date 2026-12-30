package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonView;

import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.BaseRevisionOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.ChangeOperationOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.ChangeSummaryOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.PreflightOutput;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.OpenObject;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contracts for unified bidirectional ontology template export,
 * inspection, verification, and ChangeSet preview ({@code export_ontology_template},
 * {@code inspect_ontology_template}, {@code preview_ontology_template}).
 */
public interface TemplateToolApi {

    String HEX64_PATTERN = "^[0-9a-f]{64}$";

    @McpTool(
            tool = BuiltInTool.EXPORT_ONTOLOGY_TEMPLATE,
            title = "Export Ontology Template",
            description = "Deterministically export a structured pattern specification (or convert "
                    + "an existing template) into a requested standard target format ('format': "
                    + "'ottr' or 'robot') or both explicitly requested formats in one batch "
                    + "('targets': [{format, output?, instances_output?, options?}]). When the "
                    + "user has not specified a target format, ask which supported format(s) they "
                    + "prefer (via ask_user_choice when available, otherwise in chat) instead of "
                    + "writing all formats by default. Optionally extracts exact binding rows from "
                    + "matching active-ontology entities once (supporting SubClassOf, "
                    + "EquivalentClasses, DisjointClasses, and nested class expressions), verifies "
                    + "round-trip OWL fidelity, and writes project-confined files atomically after "
                    + "pre-validating all destinations (creating missing subdirectories; pass "
                    + "overwrite=true to replace existing files).",
            readOnly = false,
            destructive = false,
            idempotent = true,
            openWorld = false)
    ExportOntologyTemplateOutput exportOntologyTemplate(ExportOntologyTemplateInput input);

    @McpTool(
            tool = BuiltInTool.INSPECT_ONTOLOGY_TEMPLATE,
            title = "Inspect Ontology Template",
            description = "Inspect a project-confined or inline ontology template (stOTTR with "
                    + "optional external libraries or ROBOT TSV/CSV) without modifying the "
                    + "ontology. Returns parsed structure — including stOTTR template signatures "
                    + "and parameter definitions ('templates'), tabular ROBOT columns ('columns'), "
                    + "prefixes, diagnostics, capabilities, and optional round-trip verification "
                    + "against the active ontology's asserted axioms.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    InspectOntologyTemplateOutput inspectOntologyTemplate(InspectOntologyTemplateInput input);

    @McpTool(
            tool = BuiltInTool.PREVIEW_ONTOLOGY_TEMPLATE,
            title = "Preview Ontology Template",
            description = "Compile and preview a project-confined or inline ontology template "
                    + "(stOTTR with optional external libraries or ROBOT TSV/CSV) into an "
                    + "immutable ChangeSet with entity reuse/similarity checks and isolated "
                    + "preflight gates (reasoner, QC, SHACL). Commit atomically via "
                    + "commit_change_set.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    PreviewOntologyTemplateOutput previewOntologyTemplate(PreviewOntologyTemplateInput input);

    // ---- Shared Input Records ----

    record InlineLibraryInput(
            @Param(minLength = 1, maxLength = 256, description = "Optional inline library name.")
            String name,
            @Param(required = true, minLength = 1, maxLength = 1_048_576, description = "Inline stOTTR library text.")
            String content) {
    }

    record EmitOptionsInput(
            @JsonProperty("ottr_library_mode")
            @Param(minLength = 1, maxLength = 32, enumValues = {"standard_library", "self_contained"},
                    description = "OTTR emission mode (default 'standard_library').")
            String ottrLibraryMode,

            @JsonProperty("split_instances")
            @Param(description = "When true (default), separate stOTTR template definitions from instances for strict Lutra compliance.")
            Boolean splitInstances,

            @Param(minLength = 1, maxLength = 32, enumValues = {"tsv", "csv"},
                    description = "Delimiter for ROBOT tabular export (default 'tsv').")
            String delimiter) {
    }

    record ExportTargetInput(
            @Param(required = true, minLength = 1, maxLength = 64,
                    description = "Target template format codec identifier ('ottr' or 'robot').")
            String format,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-confined output path for this target format.")
            String output,

            @JsonProperty("instances_output")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-confined output path for split instance data.")
            String instancesOutput,

            @Param(description = "Format-specific emission options.")
            EmitOptionsInput options) {
    }

    record ExtractInstancesInput(
            @Param(maxItems = 2000, description = "Explicit entity IRIs or names to extract.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> entities,

            @JsonProperty("root_class")
            @Param(minLength = 1, maxLength = 2048, description = "Root class IRI/name whose subclasses are extracted.")
            String rootClass,

            @JsonProperty("include_imports")
            @Param(description = "Include entities from imported ontologies (default false).")
            Boolean includeImports) {
    }

    record PatternParameterInput(
            @Param(required = true, minLength = 1, maxLength = 128, description = "Template parameter name.")
            String name,
            @Param(minLength = 1, maxLength = 256, description = "Parameter type expression.")
            String type,
            @Param(minLength = 1, maxLength = 64, description = "Parameter kind.")
            String kind,
            @Param(description = "True when this parameter is required.")
            Boolean required,
            @JsonProperty("non_blank")
            @Param(description = "True when blank values are disallowed.")
            Boolean nonBlank,
            @JsonProperty("multi_valued")
            @Param(description = "True when list values are permitted.")
            Boolean multiValued,
            @JsonProperty("default_value")
            @Param(minLength = 0, maxLength = 4096, description = "Default parameter value.")
            String defaultValue) {
    }

    record AnnotationTemplateInput(
            @Param(required = true, minLength = 1, maxLength = 2048, description = "Annotation property IRI or CURIE.")
            String property,
            @Param(minLength = 0, maxLength = 32_768, description = "Literal annotation value template.")
            String value,
            @JsonProperty("value_iri")
            @Param(minLength = 1, maxLength = 4096, description = "IRI annotation value template.")
            String valueIri,
            @Param(minLength = 1, maxLength = 64, description = "Optional BCP-47 language tag.")
            String lang,
            @Param(minLength = 1, maxLength = 2048, description = "Optional literal datatype IRI.")
            String datatype) {
    }

    record EntitySlotInput(
            @Param(required = true, minLength = 1, maxLength = 128, description = "Entity slot role name referenced via {{@role}}.")
            String role,
            @Param(minLength = 1, maxLength = 64, description = "OWL entity type.")
            String type,
            @JsonProperty("entity_type")
            @Param(minLength = 1, maxLength = 64, description = "Alias for OWL entity type.")
            String entityType,
            @Param(minLength = 1, maxLength = 4096, description = "Entity IRI template.")
            String iri,
            @JsonProperty("local_name")
            @Param(minLength = 1, maxLength = 1024, description = "Entity local-name template.")
            String localName,
            @Param(minLength = 1, maxLength = 2048, description = "Primary rdfs:label template.")
            String label,
            @JsonProperty("label_lang")
            @Param(minLength = 1, maxLength = 64, description = "Optional language tag for label.")
            String labelLang,
            @JsonProperty("reuse_if_exists")
            @Param(description = "Reuse matching existing entity instead of minting.")
            Boolean reuseIfExists,
            @Param(maxItems = 64, description = "Additional entity annotation templates.")
            List<AnnotationTemplateInput> annotations) {
    }

    @OpenObject
    record AxiomTemplateInput(
            @JsonProperty("axiom_type")
            @Param(required = true, minLength = 1, maxLength = 64,
                    description = "Required OWL axiom type wire name: e.g. 'subclass_of' (sub, super), "
                            + "'equivalent_classes' (classes), 'disjoint_classes' (classes), "
                            + "'annotation_assertion' (subject, property, value|value_iri, lang?, datatype?), "
                            + "'class_assertion' (individual, class), 'object_property_domain'/'object_property_range' (property, domain|range).")
            String axiomType,

            @JsonAnySetter @JsonAnyGetter
            Map<String, Object> fields) {
    }

    record PatternIrInput(
            @Param(minLength = 1, maxLength = 256, description = "Pattern identifier.")
            String id,
            @Param(minLength = 0, maxLength = 4096, description = "Pattern description.")
            String description,
            @Param(maxProperties = 256, description = "Prefix-to-namespace map used in pattern expressions.")
            @Items(maxLength = 4096)
            Map<String, String> prefixes,
            @Param(maxItems = 100, description = "Pattern parameter definitions.")
            List<PatternParameterInput> parameters,
            @Param(required = true, maxItems = 100, description = "Declared entity slots.")
            List<EntitySlotInput> entities,
            @Param(maxItems = 500,
                    description = "Structured OWL axiom templates using '{{param}}' and '{{@role}}' placeholders "
                            + "and Manchester class expressions.")
            List<AxiomTemplateInput> axioms,
            @JsonProperty("disjoint_groups")
            @Param(maxItems = 64, description = "Pairwise disjoint entity groups.")
            @Items(minLength = 1, maxLength = 2048)
            List<List<String>> disjointGroups,
            @Param(maxItems = 10_000, description = "Inline instance binding rows.")
            List<Map<String, Object>> instances) {
    }

    // ---- Tool Inputs ----

    record ExportOntologyTemplateInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-confined template source file path (mutually exclusive with 'content' and 'pattern').")
            String source,

            @Param(minLength = 1, maxLength = 1_048_576,
                    description = "Optional inline template text (stOTTR or ROBOT TSV/CSV).")
            String content,

            @Param(description = "Optional inline canonical Pattern IR definition (schema + optional instances). "
                    + "Use '{{param}}' for parameter placeholders and '{{@role}}' to reference an entity slot IRI.")
            PatternIrInput pattern,

            @Param(maxItems = 64,
                    description = "Optional external template libraries (project-confined file paths or inline {name, content} objects).")
            @Items(anyOf = {String.class, InlineLibraryInput.class}, minLength = 1, maxLength = 4096)
            List<Object> libraries,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @Param(minLength = 1, maxLength = 64,
                    description = "Single target template format codec identifier: 'ottr' (stOTTR, full OWL expressivity and nested expressions) or 'robot' (ROBOT TSV/CSV, spreadsheet-friendly tabular authoring). Mutually exclusive with 'targets'. If the user has not specified a format, ask them which format(s) they want before exporting.")
            String format,

            @Param(minItems = 1, maxItems = 8,
                    description = "Optional batch list of target formats ({format, output?, instances_output?, options?}) to export in one call with shared instance extraction. Use only when the user explicitly requests multiple formats; mutually exclusive with top-level 'format'.")
            List<ExportTargetInput> targets,

            @JsonProperty("from_format")
            @Param(minLength = 1, maxLength = 64,
                    description = "Optional source format when converting from 'source' or 'content' (default 'auto').")
            String fromFormat,

            @JsonProperty("extract_instances_from")
            @Param(description = "Optional active-ontology instance extraction scope.")
            ExtractInstancesInput extractInstancesFrom,

            @Param(description = "Optional format-specific emission options.")
            EmitOptionsInput options,

            @JsonProperty("verify_against_ontology")
            @Param(description = "When true, compile emitted template and compare against active ontology asserted axioms (default true when instances exist).")
            Boolean verifyAgainstOntology,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-confined output path for the rendered template file (missing parent subdirectories inside the project root are created automatically).")
            String output,

            @JsonProperty("instances_output")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-confined output path for split instance data.")
            String instancesOutput,

            @Param(description = "When true, atomically replace existing project-confined destination files instead of failing with output_exists (default false). All destinations in a batch are pre-validated before any file is written.")
            Boolean overwrite) {
    }

    record InspectOntologyTemplateInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-confined template source file path (mutually exclusive with 'content').")
            String source,

            @Param(minLength = 1, maxLength = 1_048_576,
                    description = "Optional inline template text (stOTTR or ROBOT TSV/CSV).")
            String content,

            @Param(maxItems = 64,
                    description = "Optional external template libraries (project-confined file paths or inline {name, content} objects).")
            @Items(anyOf = {String.class, InlineLibraryInput.class}, minLength = 1, maxLength = 4096)
            List<Object> libraries,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @Param(minLength = 1, maxLength = 64,
                    description = "Template format codec identifier or 'auto' (default 'auto').")
            String format,

            @Param(maxProperties = 64, description = "Optional parameter bindings map for template inspection.")
            @Items(maxLength = 4096)
            Map<String, String> bindings,

            @JsonProperty("verify_against_ontology")
            @Param(description = "When true, compare compiled template axioms against active ontology asserted axioms (default false).")
            Boolean verifyAgainstOntology) {
    }

    record PreviewOntologyTemplateInput(
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-confined template source file path (mutually exclusive with 'content').")
            String source,

            @Param(minLength = 1, maxLength = 1_048_576,
                    description = "Optional inline template text (stOTTR or ROBOT TSV/CSV).")
            String content,

            @Param(maxItems = 64,
                    description = "Optional external template libraries (project-confined file paths or inline {name, content} objects).")
            @Items(anyOf = {String.class, InlineLibraryInput.class}, minLength = 1, maxLength = 4096)
            List<Object> libraries,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path.")
            String policyPath,

            @Param(minLength = 1, maxLength = 64,
                    description = "Template format codec identifier or 'auto' (default 'auto').")
            String format,

            @Param(maxProperties = 64, description = "Optional parameter bindings map for compilation.")
            @Items(maxLength = 4096)
            Map<String, String> bindings,

            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional target loaded ontology IRI or label to receive generated axioms.")
            String ontology,

            @Param(description = "When true, fail if referenced entities are not declared.")
            Boolean strict,

            @JsonProperty("include_impact")
            @Param(minLength = 1, maxLength = 32, enumValues = {"none", "asserted"},
                    description = "Include syntactic change impact summary (default asserted).")
            String includeImpact,

            @Param(maxItems = 64,
                    description = "Optional preflight gates to run (e.g. qc, reasoner).")
            @Items(minLength = 1, maxLength = 64)
            List<String> gates,

            @JsonProperty("timeout_ms")
            @Param(min = 1, max = 3_600_000,
                    description = "Isolated preflight timeout in milliseconds.")
            Integer timeoutMs,

            @JsonProperty("ttl_seconds")
            @Param(min = 1, max = 3600,
                    description = "Preview change set time-to-live in seconds (default 900).")
            Integer ttlSeconds) {
    }

    // ---- Shared Output Records ----

    record LibraryDigestOutput(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Library source name or path.")
            String name,
            @Param(required = true, pattern = HEX64_PATTERN, description = "SHA-256 hex digest of the library content.")
            String digest) {
    }

    record TemplateCapabilitiesOutput(
            @JsonProperty("multi_entity")
            @Param(required = true, description = "True when format supports multi-entity patterns.")
            boolean multiEntity,
            @JsonProperty("nested_class_expressions")
            @Param(required = true, description = "True when format preserves nested OWL class expressions.")
            boolean nestedClassExpressions,
            @Param(required = true, description = "True when format supports external template libraries.")
            boolean libraries,
            @JsonProperty("tabular_instances")
            @Param(required = true, description = "True when format supports tabular instance rows.")
            boolean tabularInstances,
            @JsonProperty("axiom_annotations")
            @Param(required = true, description = "True when format preserves axiom annotations.")
            boolean axiomAnnotations,
            @JsonProperty("list_expansion")
            @Param(required = true, description = "True when format supports list expansion.")
            boolean listExpansion,
            @Param(required = true, description = "True when format supports deterministic emission.")
            boolean emit,
            @JsonProperty("parse_to_ir")
            @Param(required = true, description = "True when format parses into canonical Pattern IR.")
            boolean parseToIr) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TemplateDiagnosticOutput(
            @Param(required = true, minLength = 1, maxLength = 128, description = "Diagnostic code.")
            String code,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Diagnostic message.")
            String message,
            @Param(required = true, enumValues = {"error", "warning", "info"}, description = "Diagnostic severity.")
            String severity,
            @Param(min = 0, max = 1_000_000, description = "Source row number when applicable.")
            Integer row,
            @Param(min = 0, max = 1000, description = "Source column index when applicable.")
            Integer column,
            @Param(minLength = 0, maxLength = 4096, description = "Column header text.")
            String header,
            @Param(minLength = 0, maxLength = 4096, description = "ROBOT directive text.")
            String directive,
            @JsonProperty("raw_value")
            @Param(minLength = 0, maxLength = 65536, description = "Raw cell or token value.")
            String rawValue) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExtractionSummaryOutput(
            @JsonProperty("extracted_instances")
            @Param(required = true, min = 0, max = 1_000_000, description = "Number of instance rows extracted.")
            int extractedInstances,
            @JsonProperty("candidate_entities")
            @Param(required = true, min = 0, max = 1_000_000, description = "Total candidate entities inspected.")
            int candidateEntities,
            @JsonProperty("matched_entities")
            @Param(required = true, min = 0, max = 1_000_000, description = "Entities fully matching the pattern.")
            int matchedEntities,
            @JsonProperty("unmatched_entities")
            @Param(required = true, min = 0, max = 1_000_000, description = "Entities not matching the pattern.")
            int unmatchedEntities,
            @JsonProperty("partial_matches")
            @Param(required = true, min = 0, max = 1_000_000, description = "Entities partially matching the pattern.")
            int partialMatches,
            @JsonProperty("coverage_ratio")
            @Param(required = true, minNumber = 0.0, maxNumber = 1.0, description = "Fraction of candidates matched.")
            double coverageRatio,
            @JsonProperty("unmatched_sample")
            @Param(maxItems = 50, description = "Sample unmatched entity IRIs.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> unmatchedSample,
            @JsonProperty("partial_sample")
            @Param(maxItems = 50, description = "Sample partial-match diagnostic records.")
            @Items(jsonDepth = 2)
            List<Map<String, Object>> partialSample) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record VerificationOutput(
            @JsonProperty("verified_entities")
            @Param(required = true, min = 0, max = 1_000_000, description = "Count of entities verified against the active ontology.")
            int verifiedEntities,
            @JsonProperty("matched_axioms")
            @Param(required = true, min = 0, max = 1_000_000, description = "Count of asserted axioms matched by compiled template.")
            int matchedAxioms,
            @JsonProperty("missing_in_template_count")
            @Param(required = true, min = 0, max = 1_000_000, description = "Asserted axioms missing from compiled template.")
            int missingInTemplateCount,
            @JsonProperty("extra_in_template_count")
            @Param(required = true, min = 0, max = 1_000_000, description = "Compiled axioms absent from active ontology.")
            int extraInTemplateCount,
            @JsonProperty("missing_in_template")
            @Param(required = true, maxItems = 200, description = "Sample axioms missing from compiled template.")
            @Items(minLength = 0, maxLength = 65536)
            List<String> missingInTemplate,
            @JsonProperty("extra_in_template")
            @Param(required = true, maxItems = 200, description = "Sample extra axioms produced by compiled template.")
            @Items(minLength = 0, maxLength = 65536)
            List<String> extraInTemplate,
            @JsonProperty("build_errors")
            @Param(maxItems = 200, description = "Compilation or verification errors.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> buildErrors,
            @JsonProperty("fidelity_ratio")
            @Param(required = true, minNumber = 0.0, maxNumber = 1.0, description = "Round-trip OWL axiom fidelity ratio (0.0-1.0).")
            double fidelityRatio,
            @JsonProperty("single_entity_verified")
            @Param(required = true, description = "True when only a single entity was verified while siblings remain.")
            boolean singleEntityVerified,
            @JsonProperty("unverified_sibling_count")
            @Param(min = 0, max = 1_000_000, description = "Count of sibling classes not yet verified.")
            Integer unverifiedSiblingCount,
            @JsonProperty("unverified_siblings")
            @Param(maxItems = 50, description = "Sample unverified sibling entity IRIs.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> unverifiedSiblings,
            @JsonProperty("review_required")
            @Param(required = true, description = "True when verification gaps require caller review.")
            boolean reviewRequired) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExportTargetResultOutput(
            @Param(required = true, description = "True when this target exported cleanly.")
            boolean exported,
            @Param(required = true, minLength = 1, maxLength = 64, description = "Target template format codec identifier.")
            String format,
            @JsonProperty("template_text")
            @Param(required = true, minLength = 0, maxLength = 1_048_576, description = "Rendered template definition text.")
            String templateText,
            @JsonProperty("instances_text")
            @Param(nullable = true, minLength = 0, maxLength = 1_048_576, description = "Rendered split instance text when split_instances=true.")
            String instancesText,
            @JsonProperty("template_digest")
            @Param(required = true, pattern = HEX64_PATTERN, description = "SHA-256 hex digest of template_text.")
            String templateDigest,
            @JsonProperty("instances_digest")
            @Param(nullable = true, pattern = HEX64_PATTERN, description = "SHA-256 hex digest of instances_text.")
            String instancesDigest,
            @JsonProperty("written_paths")
            @Param(maxItems = 8, description = "Project-confined files written for this target.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> writtenPaths,
            @Param(required = true, description = "Format codec capability flags.")
            TemplateCapabilitiesOutput capabilities,
            @Param(nullable = true, description = "Optional round-trip verification against the active ontology.")
            VerificationOutput verification,
            @JsonProperty("unsupported_features")
            @Param(required = true, maxItems = 200, description = "Pattern features unsupported by this target format.")
            @Items(minLength = 1, maxLength = 512)
            List<String> unsupportedFeatures,
            @Param(required = true, maxItems = 1000, description = "Emission and verification diagnostics.")
            List<TemplateDiagnosticOutput> diagnostics,
            @JsonProperty("diagnostics_truncated")
            @Param(required = true, description = "True when diagnostics were truncated.")
            boolean diagnosticsTruncated,
            @JsonProperty("review_required")
            @Param(required = true, description = "True when lossy conversion or diagnostics warrant review.")
            boolean reviewRequired) {
    }

    record TemplateColumnOutput(
            @Param(required = true, min = 0, max = 10_000, description = "Zero-based column index.")
            int index,
            @Param(required = true, minLength = 0, maxLength = 4096, description = "Column header text.")
            String header,
            @Param(required = true, minLength = 0, maxLength = 4096, description = "ROBOT template directive.")
            String directive,
            @Param(required = true, minLength = 0, maxLength = 128, description = "Parsed column kind.")
            String type) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TemplateSignatureParameterOutput(
            @Param(required = true, minLength = 1, maxLength = 256, description = "Parameter name.")
            String name,
            @Param(required = true, minLength = 1, maxLength = 512, description = "Parameter type.")
            String type,
            @Param(required = true, description = "True when parameter is required.")
            boolean required,
            @Param(required = true, description = "True when parameter is optional.")
            boolean optional,
            @JsonProperty("non_blank")
            @Param(required = true, description = "True when blank values are forbidden.")
            boolean nonBlank,
            @JsonProperty("multi_valued")
            @Param(required = true, description = "True when parameter accepts list values.")
            boolean multiValued,
            @JsonProperty("default")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Default value when declared.")
            String defaultValue) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TemplateSignatureOutput(
            @Param(required = true, minLength = 1, maxLength = 512, description = "Template name or CURIE.")
            String name,
            @Param(nullable = true, minLength = 1, maxLength = 2048, description = "Expanded template IRI.")
            String iri,
            @Param(required = true, minLength = 1, maxLength = 32,
                    enumValues = {"template", "signature", "base", "pattern"},
                    description = "Kind of template definition or signature.")
            String kind,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Template description.")
            String description,
            @JsonProperty("parameter_count")
            @Param(required = true, min = 0, max = 1000, description = "Number of declared parameters.")
            int parameterCount,
            @Param(required = true, maxItems = 1000, description = "Ordered parameter definitions.")
            List<TemplateSignatureParameterOutput> parameters,
            @JsonProperty("instance_count")
            @Param(required = true, min = 0, max = 1_000_000, description = "Count of instances invoking this template.")
            int instanceCount) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record EntitySummaryOutput(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Entity IRI.")
            String iri,
            @JsonProperty("entity_type")
            @Param(required = true, minLength = 1, maxLength = 64, description = "OWL entity type.")
            String entityType,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Entity rdfs:label when present.")
            String label) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SimilarEntityOutput(
            @JsonProperty("entity_iri")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Newly minted template entity IRI.")
            String entityIri,
            @JsonProperty("candidate_iri")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Existing similar entity IRI in the ontology.")
            String candidateIri,
            @JsonProperty("candidate_entity_type")
            @Param(required = true, minLength = 1, maxLength = 64, description = "Existing entity OWL type.")
            String candidateEntityType,
            @JsonProperty("candidate_label")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Existing entity label.")
            String candidateLabel,
            @JsonProperty("overlap_tokens")
            @Param(required = true, maxItems = 32, description = "Lexical tokens shared between minted and existing entity.")
            @Items(minLength = 1, maxLength = 128)
            List<String> overlapTokens) {
    }

    // ---- Tool Outputs ----

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExportOntologyTemplateOutput(
            @Param(required = true, description = "True when export succeeded.")
            boolean exported,
            @Param(required = true, minLength = 1, maxLength = 64, description = "Target format identifier (or 'batch').")
            String format,
            @JsonProperty("exported_count")
            @Param(min = 0, max = 8, description = "Count of successful targets in a batch export.")
            Integer exportedCount,
            @JsonProperty("failed_count")
            @Param(min = 0, max = 8, description = "Count of failed targets in a batch export.")
            Integer failedCount,
            @JsonProperty("template_text")
            @Param(required = true, minLength = 0, maxLength = 1_048_576, description = "Rendered template definition text.")
            String templateText,
            @JsonProperty("instances_text")
            @Param(nullable = true, minLength = 0, maxLength = 1_048_576, description = "Rendered split instance text when split_instances=true.")
            String instancesText,
            @JsonProperty("template_digest")
            @Param(required = true, pattern = HEX64_PATTERN, description = "SHA-256 hex digest of template_text.")
            String templateDigest,
            @JsonProperty("instances_digest")
            @Param(nullable = true, pattern = HEX64_PATTERN, description = "SHA-256 hex digest of instances_text.")
            String instancesDigest,
            @JsonProperty("written_paths")
            @Param(maxItems = 32, description = "Project-confined files written atomically.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> writtenPaths,
            @Param(required = true, description = "Format codec capability flags.")
            TemplateCapabilitiesOutput capabilities,
            @JsonProperty("extraction_summary")
            @Param(nullable = true, description = "Summary of active-ontology instance extraction when requested.")
            ExtractionSummaryOutput extractionSummary,
            @Param(nullable = true, description = "Round-trip OWL verification report when requested.")
            VerificationOutput verification,
            @JsonProperty("unsupported_features")
            @Param(required = true, maxItems = 200, description = "Pattern features unsupported by the target format.")
            @Items(minLength = 1, maxLength = 512)
            List<String> unsupportedFeatures,
            @Param(required = true, maxItems = 1000, description = "Emission and verification diagnostics.")
            List<TemplateDiagnosticOutput> diagnostics,
            @JsonProperty("diagnostics_truncated")
            @Param(required = true, description = "True when diagnostics were truncated.")
            boolean diagnosticsTruncated,
            @JsonProperty("review_required")
            @Param(required = true, description = "True when lossy features or verification gaps warrant review.")
            boolean reviewRequired,
            @Param(maxItems = 8, description = "Per-target results for multi-format batch exports.")
            List<ExportTargetResultOutput> results) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InspectOntologyTemplateOutput(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Template source path or '<inline>'.")
            String source,
            @Param(required = true, minLength = 1, maxLength = 64, description = "Detected or specified template format.")
            String format,
            @JsonProperty("template_digest")
            @Param(required = true, pattern = HEX64_PATTERN, description = "SHA-256 hex digest of template content.")
            String templateDigest,
            @JsonProperty("library_digests")
            @Param(maxItems = 64, description = "SHA-256 digests of resolved external libraries.")
            List<LibraryDigestOutput> libraryDigests,
            @Param(required = true, description = "True when the template parsed cleanly without error diagnostics.")
            boolean valid,
            @JsonProperty("row_count")
            @Param(required = true, min = 0, max = 1_000_000, description = "Number of instance rows parsed.")
            int rowCount,
            @JsonProperty("column_count")
            @Param(required = true, min = 0, max = 1000, description = "Number of ROBOT columns parsed.")
            int columnCount,
            @Param(required = true, maxItems = 1000, description = "Parsed ROBOT column definitions.")
            List<TemplateColumnOutput> columns,
            @Param(maxItems = 200, description = "Parsed stOTTR template signatures and parameters.")
            List<TemplateSignatureOutput> templates,
            @JsonProperty("entity_count")
            @Param(min = 0, max = 1_000_000, description = "Count of distinct entities produced by compilation.")
            Integer entityCount,
            @JsonProperty("axiom_count")
            @Param(min = 0, max = 1_000_000, description = "Count of OWL axioms produced by compilation.")
            Integer axiomCount,
            @JsonProperty("axiom_type_counts")
            @Param(maxProperties = 64, description = "Histogram of compiled axioms by OWLAPI axiom type.")
            @Items(min = 0, max = 1_000_000)
            Map<String, Integer> axiomTypeCounts,
            @JsonProperty("prefix_map")
            @Param(maxProperties = 4096, description = "Resolved prefix-to-IRI bindings.")
            @Items(maxLength = 4096)
            Map<String, String> prefixMap,
            @Param(description = "Format codec capability flags.")
            TemplateCapabilitiesOutput capabilities,
            @Param(nullable = true, description = "Round-trip OWL verification report when verify_against_ontology=true.")
            VerificationOutput verification,
            @Param(maxItems = 1000, description = "Parsing and compilation diagnostics.")
            List<TemplateDiagnosticOutput> diagnostics,
            @JsonProperty("diagnostics_truncated")
            @Param(description = "True when diagnostics were truncated.")
            Boolean diagnosticsTruncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PreviewOntologyTemplateOutput(
            @JsonProperty("change_set_id")
            @Param(required = true, minLength = 1, maxLength = 128, description = "Staged ChangeSet identifier for commit_change_set.")
            String changeSetId,
            @JsonProperty("base_revision")
            @Param(required = true, description = "Workspace base revision captured at preview time.")
            BaseRevisionOutput baseRevision,
            @JsonProperty("normalized_changes")
            @Param(required = true, min = 0, max = 10_000_000, description = "Normalized OWL changes in the staged ChangeSet.")
            int normalizedChanges,
            @JsonProperty("include_impact")
            @Param(required = true, minLength = 1, maxLength = 64, description = "Impact reporting mode used.")
            String includeImpact,
            @Param(maxItems = 100_000, description = "Detailed compiled ChangeSet operations.")
            List<ChangeOperationOutput> operations,
            @Param(required = true, description = "Aggregated ChangeSet summary counts.")
            ChangeSummaryOutput summary,
            @Param(nullable = true, description = "Isolated preflight QC gate report.")
            PreflightOutput preflight,
            @JsonProperty("committable_reasons")
            @Param(required = true, maxItems = 1000, description = "Reasons explaining commit eligibility or blocks.")
            @Items(minLength = 0, maxLength = 1024)
            List<String> committableReasons,
            @JsonProperty("expires_at")
            @Param(required = true, minLength = 1, maxLength = 128, description = "ISO-8601 expiration timestamp of the staged ChangeSet.")
            String expiresAt,
            @Param(required = true, description = "True when the ChangeSet can be committed via commit_change_set.")
            boolean committable,
            @JsonProperty("requires_inconsistency_confirmation")
            @Param(description = "True when committing requires explicit inconsistency confirmation.")
            Boolean requiresInconsistencyConfirmation,
            @JsonProperty("satisfiability_checked")
            @Param(description = "True when class satisfiability was checked.")
            Boolean satisfiabilityChecked,
            @JsonProperty("satisfiability_note")
            @Param(minLength = 0, maxLength = 4096, description = "Note explaining satisfiability check status.")
            String satisfiabilityNote,
            @JsonProperty("policy_loaded")
            @Param(required = true, description = "True when a project policy governed preflight.")
            boolean policyLoaded,
            @JsonProperty("policy_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "SHA-256 digest of the effective project policy.")
            String policyDigest,
            @JsonProperty("preflight_contract_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Digest of the preflight contract.")
            String preflightContractDigest,
            @JsonProperty("snapshot_consistent")
            @Param(required = true, description = "True when the isolated preview snapshot was logically consistent.")
            boolean snapshotConsistent,
            @JsonProperty("live_mutated")
            @Param(required = true, description = "Always false: preview never mutates live state.")
            boolean liveMutated,
            @Param(minLength = 1, maxLength = 4096, description = "Template source path or '<inline>'.")
            String source,
            @Param(minLength = 1, maxLength = 64, description = "Detected or specified template format.")
            String format,
            @JsonProperty("template_digest")
            @Param(pattern = HEX64_PATTERN, description = "SHA-256 hex digest of template content.")
            String templateDigest,
            @JsonProperty("library_digests")
            @Param(maxItems = 64, description = "SHA-256 digests of external libraries.")
            List<LibraryDigestOutput> libraryDigests,
            @JsonProperty("compiler_version")
            @Param(minLength = 1, maxLength = 64, description = "Template compiler version identifier.")
            String compilerVersion,
            @JsonProperty("reused_entities")
            @Param(maxItems = 200, description = "Existing ontology entities reused by the template.")
            List<EntitySummaryOutput> reusedEntities,
            @JsonProperty("minted_entities")
            @Param(maxItems = 200, description = "New ontology entities minted by the template.")
            List<EntitySummaryOutput> mintedEntities,
            @JsonProperty("existing_similar_entities")
            @Param(maxItems = 500, description = "Existing entities lexically similar to newly minted entities.")
            List<SimilarEntityOutput> existingSimilarEntities,
            @JsonProperty("review_required")
            @Param(description = "True when similar entities or diagnostics warrant caller review.")
            Boolean reviewRequired,
            @Param(maxItems = 1000, description = "Compilation diagnostics.")
            List<TemplateDiagnosticOutput> diagnostics,
            @JsonProperty("diagnostics_truncated")
            @Param(description = "True when diagnostics were truncated.")
            Boolean diagnosticsTruncated) {
    }
}
