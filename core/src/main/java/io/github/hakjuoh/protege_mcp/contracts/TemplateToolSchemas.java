package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integerWithDesc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict input/output JSON Schemas shared by the unified bidirectional ontology template tools. */
public final class TemplateToolSchemas {

    public static final Set<String> NAMES = Set.of(
            "export_ontology_template", "inspect_ontology_template", "preview_ontology_template");

    private TemplateToolSchemas() {
    }

    public static Map<String, Object> input(String name, boolean policyPath) {
        requireName(name);
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();

        properties.put("source", path(
                "Optional project-confined template source file path (mutually exclusive with 'content' and 'pattern')."));
        properties.put("content", Map.of("type", "string", "minLength", 1, "maxLength", 1_048_576,
                "description", "Optional inline template text (stOTTR, ROBOT TSV/CSV, or YAML/JSON Pattern IR)."));
        properties.put("pattern", patternInputSchema());
        properties.put("libraries", Map.of(
                "type", "array", "maxItems", 64,
                "items", libraryInputItemSchema(),
                "description", "Optional external template libraries (project-confined file paths or inline {name, content} objects)."));

        if (policyPath) {
            properties.put("policy_path", path("Optional explicit project policy path."));
        }

        switch (name) {
            case "export_ontology_template" -> {
                properties.put("format", Map.of("type", "string", "minLength", 1, "maxLength", 64,
                        "description", "Single target template format codec identifier: 'ottr' (stOTTR, full OWL expressivity and nested expressions), 'robot' (ROBOT TSV/CSV, spreadsheet-friendly tabular authoring), or 'pattern_ir' (canonical YAML/JSON). Mutually exclusive with 'targets'. If the user has not specified a format, ask them which format(s) they want before exporting."));
                properties.put("targets", Map.of(
                        "type", "array", "minItems", 1, "maxItems", 8,
                        "items", exportTargetInputSchema(),
                        "description", "Optional batch list of target formats ({format, output?, instances_output?, options?}) to export in one call with shared instance extraction. Use only when the user explicitly requests multiple formats; mutually exclusive with top-level 'format'."));
                properties.put("from_format", Map.of("type", "string", "minLength", 1, "maxLength", 64,
                        "description", "Optional source format when converting from 'source' or 'content' (default 'auto')."));
                properties.put("extract_instances_from", extractInstancesSchema());
                properties.put("options", emitOptionsSchema());
                properties.put("verify_against_ontology", Map.of("type", "boolean",
                        "description", "When true, compile emitted template and compare against active ontology asserted axioms (default true when instances exist)."));
                properties.put("output", path("Optional project-confined output path for the rendered template file (missing parent subdirectories inside the project root are created automatically)."));
                properties.put("instances_output", path("Optional project-confined output path for split instance data."));
                properties.put("overwrite", Map.of("type", "boolean",
                        "description", "When true, atomically replace existing project-confined destination files instead of failing with output_exists (default false). All destinations in a batch are pre-validated before any file is written."));
            }
            case "inspect_ontology_template" -> {
                properties.put("format", Map.of("type", "string", "minLength", 1, "maxLength", 64,
                        "description", "Template format codec identifier or 'auto' (default 'auto')."));
                properties.put("bindings", stringMap(64));
                properties.put("verify_against_ontology", Map.of("type", "boolean",
                        "description", "When true, compare compiled template axioms against active ontology asserted axioms (default false)."));
            }
            case "preview_ontology_template" -> {
                properties.put("format", Map.of("type", "string", "minLength", 1, "maxLength", 64,
                        "description", "Template format codec identifier or 'auto' (default 'auto')."));
                properties.put("bindings", stringMap(64));
                properties.put("ontology", Map.of("type", "string", "minLength", 1, "maxLength", 2048,
                        "description", "Optional target loaded ontology IRI or label to receive generated axioms."));
                properties.put("strict", Map.of("type", "boolean",
                        "description", "When true, fail if referenced entities are not declared."));
                properties.put("include_impact", boundedEnum(List.of("none", "asserted"),
                        "Include syntactic change impact summary (default asserted)."));
                properties.put("lock_mode", boundedEnum(List.of("ignore", "verify", "required"),
                        "Lock mode for import lock verification."));
                properties.put("gates", Map.of("type", "array", "maxItems", 64,
                        "items", string(1, 64),
                        "description", "Optional preflight gates to run (e.g. qc, reasoner)."));
                properties.put("timeout_ms", integerWithDesc(1, 3_600_000,
                        "Isolated preflight timeout in milliseconds."));
                properties.put("ttl_seconds", integerWithDesc(1, 3600,
                        "Preview change set time-to-live in seconds (default 900)."));
            }
            default -> throw new IllegalArgumentException("Unknown template tool " + name);
        }

        return object(properties, required);
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();

        switch (name) {
            case "export_ontology_template" -> {
                properties.put("exported", Map.of("type", "boolean"));
                properties.put("format", string(1, 64));
                properties.put("exported_count", integer(0, 8));
                properties.put("failed_count", integer(0, 8));
                properties.put("template_text", string(0, 1_048_576));
                properties.put("instances_text", Map.of("anyOf", List.of(string(0, 1_048_576), Map.of("type", "null"))));
                properties.put("template_digest", digest());
                properties.put("instances_digest", Map.of("anyOf", List.of(digest(), Map.of("type", "null"))));
                properties.put("written_paths", array(string(1, 4096), 32));
                properties.put("capabilities", capabilitiesSchema());
                properties.put("extraction_summary", Map.of("anyOf", List.of(extractionSummarySchema(), Map.of("type", "null"))));
                properties.put("verification", Map.of("anyOf", List.of(verificationSchema(), Map.of("type", "null"))));
                properties.put("unsupported_features", array(string(1, 512), 200));
                properties.put("diagnostics", array(diagnosticSchema(), 1000));
                properties.put("diagnostics_truncated", Map.of("type", "boolean"));
                properties.put("review_required", Map.of("type", "boolean"));
                properties.put("results", array(exportTargetResultSchema(), 8));
                required.addAll(List.of("exported", "format", "template_text", "template_digest",
                        "capabilities", "unsupported_features", "diagnostics", "diagnostics_truncated",
                        "review_required"));
            }
            case "inspect_ontology_template" -> {
                properties.put("source", path("Template source path or '<inline>'."));
                properties.put("format", string(1, 64));
                properties.put("template_digest", digest());
                properties.put("library_digests", array(libraryDigestSchema(), 64));
                properties.put("valid", Map.of("type", "boolean"));
                properties.put("row_count", integer(0, 1_000_000));
                properties.put("column_count", integer(0, 1000));
                properties.put("columns", array(columnSchema(), 1000));
                properties.put("templates", array(templateSignatureSchema(), 200));
                properties.put("entity_count", integer(0, 1_000_000));
                properties.put("axiom_count", integer(0, 1_000_000));
                properties.put("axiom_type_counts", Map.of("type", "object", "maxProperties", 64,
                        "additionalProperties", integer(0, 1_000_000)));
                properties.put("prefix_map", stringMap(4096));
                properties.put("capabilities", capabilitiesSchema());
                properties.put("verification", Map.of("anyOf", List.of(verificationSchema(), Map.of("type", "null"))));
                properties.put("diagnostics", array(diagnosticSchema(), 1000));
                properties.put("diagnostics_truncated", Map.of("type", "boolean"));
                required.addAll(List.of("source", "format", "template_digest", "valid", "row_count",
                        "column_count", "columns"));
            }
            case "preview_ontology_template" -> {
                properties.put("change_set_id", string(1, 128));
                properties.put("base_revision", revisionSchema());
                properties.put("normalized_changes", integer(0, 10_000_000));
                properties.put("include_impact", string(1, 64));
                properties.put("operations", array(operationSchema(), 100_000));
                properties.put("summary", summarySchema());
                properties.put("preflight", preflightSchema());
                properties.put("committable_reasons", array(string(0, 1024), 1000));
                properties.put("expires_at", string(1, 128));
                properties.put("committable", Map.of("type", "boolean"));
                properties.put("requires_inconsistency_confirmation", Map.of("type", "boolean"));
                properties.put("satisfiability_checked", Map.of("type", "boolean"));
                properties.put("satisfiability_note", string(0, 4096));
                properties.put("policy_loaded", Map.of("type", "boolean"));
                properties.put("policy_digest", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
                properties.put("preflight_contract_digest", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
                properties.put("snapshot_consistent", Map.of("type", "boolean"));
                properties.put("live_mutated", Map.of("type", "boolean"));
                properties.put("source", string(1, 4096));
                properties.put("format", string(1, 64));
                properties.put("template_digest", digest());
                properties.put("library_digests", array(libraryDigestSchema(), 64));
                properties.put("compiler_version", string(1, 64));
                properties.put("reused_entities", array(entitySummarySchema(), 200));
                properties.put("minted_entities", array(entitySummarySchema(), 200));
                properties.put("existing_similar_entities", array(similarEntitySchema(), 500));
                properties.put("review_required", Map.of("type", "boolean"));
                properties.put("diagnostics", array(diagnosticSchema(), 1000));
                properties.put("diagnostics_truncated", Map.of("type", "boolean"));
                required.addAll(List.of("change_set_id", "base_revision", "normalized_changes",
                        "include_impact", "summary", "committable_reasons", "expires_at",
                        "committable", "policy_loaded", "snapshot_consistent", "live_mutated"));
            }
            default -> throw new IllegalArgumentException("Unknown template tool " + name);
        }

        return object(properties, required);
    }

    public static String description(String name) {
        return switch (name) {
            case "export_ontology_template" ->
                    "Deterministically export a canonical Pattern IR (or convert an existing template) "
                            + "into a requested target format ('format': 'ottr', 'robot', or 'pattern_ir') or multiple "
                            + "explicitly requested formats in one batch ('targets': [{format, output?, instances_output?, options?}]). "
                            + "When the user has not specified a target format, ask which supported format(s) they prefer "
                            + "(via ask_user_choice when available, otherwise in chat) instead of writing all formats by default. "
                            + "Optionally extracts exact binding rows from matching active-ontology entities once (supporting SubClassOf, EquivalentClasses, DisjointClasses, and nested class expressions), "
                            + "verifies round-trip OWL fidelity, and writes project-confined files atomically after pre-validating all destinations (creating missing subdirectories; pass overwrite=true to replace existing files).";
            case "inspect_ontology_template" ->
                    "Inspect a project-confined or inline ontology template (OTTR with optional external libraries, "
                            + "ROBOT TSV/CSV, Pattern IR, or pluggable codecs) without modifying the ontology. "
                            + "Returns parsed structure — including OTTR/Pattern IR template signatures and parameter "
                            + "definitions ('templates'), tabular ROBOT/tabOTTR columns ('columns'), prefixes, "
                            + "diagnostics, capabilities, and optional round-trip verification against the active ontology's asserted axioms.";
            case "preview_ontology_template" ->
                    "Compile and preview a project-confined or inline ontology template (OTTR with optional external "
                            + "libraries, ROBOT TSV/CSV, Pattern IR with bindings, or pluggable codecs) into an "
                            + "immutable ChangeSet with entity reuse/similarity checks and isolated preflight gates "
                            + "(reasoner, QC, SHACL). Commit atomically via commit_change_set.";
            default -> throw new IllegalArgumentException("Unknown template tool " + name);
        };
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown template tool " + name);
        }
    }

    private static Map<String, Object> libraryInputItemSchema() {
        return Map.of("anyOf", List.of(
                string(1, 4096),
                object(Map.of(
                        "name", string(1, 256),
                        "content", string(1, 1_048_576)),
                        List.of("content"))));
    }

    private static Map<String, Object> libraryDigestSchema() {
        return object(Map.of(
                "name", string(1, 4096),
                "digest", digest()),
                List.of("name", "digest"));
    }

    private static Map<String, Object> capabilitiesSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("multi_entity", Map.of("type", "boolean"));
        props.put("nested_class_expressions", Map.of("type", "boolean"));
        props.put("libraries", Map.of("type", "boolean"));
        props.put("tabular_instances", Map.of("type", "boolean"));
        props.put("axiom_annotations", Map.of("type", "boolean"));
        props.put("list_expansion", Map.of("type", "boolean"));
        props.put("emit", Map.of("type", "boolean"));
        props.put("parse_to_ir", Map.of("type", "boolean"));
        return object(props, List.of("multi_entity", "nested_class_expressions", "libraries",
                "tabular_instances", "axiom_annotations", "list_expansion", "emit", "parse_to_ir"));
    }

    private static Map<String, Object> exportTargetInputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("format", Map.of("type", "string", "minLength", 1, "maxLength", 64,
                "description", "Target template format codec identifier (e.g. 'ottr', 'robot', 'pattern_ir')."));
        props.put("output", path("Optional project-confined output path for this target format."));
        props.put("instances_output", path("Optional project-confined output path for split instance data."));
        props.put("options", emitOptionsSchema());
        return object(props, List.of("format"));
    }

    private static Map<String, Object> exportTargetResultSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("exported", Map.of("type", "boolean"));
        props.put("format", string(1, 64));
        props.put("template_text", string(0, 1_048_576));
        props.put("instances_text", Map.of("anyOf", List.of(string(0, 1_048_576), Map.of("type", "null"))));
        props.put("template_digest", digest());
        props.put("instances_digest", Map.of("anyOf", List.of(digest(), Map.of("type", "null"))));
        props.put("written_paths", array(string(1, 4096), 8));
        props.put("capabilities", capabilitiesSchema());
        props.put("verification", Map.of("anyOf", List.of(verificationSchema(), Map.of("type", "null"))));
        props.put("unsupported_features", array(string(1, 512), 200));
        props.put("diagnostics", array(diagnosticSchema(), 1000));
        props.put("diagnostics_truncated", Map.of("type", "boolean"));
        props.put("review_required", Map.of("type", "boolean"));
        return object(props, List.of("exported", "format", "template_text", "template_digest",
                "capabilities", "unsupported_features", "diagnostics", "diagnostics_truncated",
                "review_required"));
    }

    private static Map<String, Object> extractInstancesSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("entities", array(string(1, 2048), 2000));
        props.put("root_class", string(1, 2048));
        props.put("include_imports", Map.of("type", "boolean"));
        return object(props, List.of());
    }

    private static Map<String, Object> emitOptionsSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("ottr_library_mode", boundedEnum(List.of("standard_library", "self_contained"),
                "OTTR emission mode (default 'standard_library')."));
        props.put("split_instances", Map.of("type", "boolean",
                "description", "When true (default), separate stOTTR template definitions from instances for strict Lutra compliance."));
        props.put("instance_format", boundedEnum(List.of("stottr", "tabular"),
                "Instance output format for OTTR (default 'stottr')."));
        props.put("delimiter", boundedEnum(List.of("tsv", "csv"),
                "Delimiter for ROBOT tabular export (default 'tsv')."));
        props.put("serialization", boundedEnum(List.of("yaml", "json"),
                "Serialization for pattern_ir export (default 'yaml')."));
        return object(props, List.of());
    }

    private static Map<String, Object> extractionSummarySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("extracted_instances", integer(0, 1_000_000));
        props.put("candidate_entities", integer(0, 1_000_000));
        props.put("matched_entities", integer(0, 1_000_000));
        props.put("unmatched_entities", integer(0, 1_000_000));
        props.put("partial_matches", integer(0, 1_000_000));
        props.put("coverage_ratio", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
        props.put("unmatched_sample", array(string(1, 4096), 50));
        props.put("partial_sample", array(leafDetailObjectSchema(), 50));
        return object(props, List.of("extracted_instances", "candidate_entities", "matched_entities",
                "unmatched_entities", "partial_matches", "coverage_ratio"));
    }

    private static Map<String, Object> verificationSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("verified_entities", integer(0, 1_000_000));
        props.put("matched_axioms", integer(0, 1_000_000));
        props.put("missing_in_template_count", integer(0, 1_000_000));
        props.put("extra_in_template_count", integer(0, 1_000_000));
        props.put("missing_in_template", array(string(0, 65536), 200));
        props.put("extra_in_template", array(string(0, 65536), 200));
        props.put("build_errors", array(string(0, 4096), 200));
        props.put("fidelity_ratio", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
        props.put("single_entity_verified", Map.of("type", "boolean"));
        props.put("unverified_sibling_count", integer(0, 1_000_000));
        props.put("unverified_siblings", array(string(1, 4096), 50));
        props.put("review_required", Map.of("type", "boolean"));
        return object(props, List.of("verified_entities", "matched_axioms",
                "missing_in_template_count", "extra_in_template_count",
                "missing_in_template", "extra_in_template", "fidelity_ratio",
                "single_entity_verified", "review_required"));
    }

    private static Map<String, Object> patternInputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", string(1, 256));
        props.put("description", string(0, 4096));
        props.put("prefixes", stringMap(256));
        props.put("parameters", array(parameterDefSchema(), 100));
        props.put("entities", array(entitySlotInputSchema(), 100));
        props.put("axioms", array(axiomTemplateSchema(), 500));
        props.put("disjoint_groups", array(array(string(1, 2048), 64), 64));
        props.put("instances", array(instanceRowSchema(), 10_000));
        Map<String, Object> schema = new LinkedHashMap<>(object(props, List.of("entities")));
        schema.put("description", "Optional inline canonical Pattern IR definition (schema + optional instances). "
                + "Use '{{param}}' for parameter placeholders and '{{@role}}' to reference an entity slot IRI.");
        return Collections.unmodifiableMap(schema);
    }

    private static Map<String, Object> parameterDefSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", string(1, 128));
        props.put("type", string(1, 256));
        props.put("kind", string(1, 64));
        props.put("required", Map.of("type", "boolean"));
        props.put("non_blank", Map.of("type", "boolean"));
        props.put("multi_valued", Map.of("type", "boolean"));
        props.put("default_value", string(0, 4096));
        return object(props, List.of("name"));
    }

    private static Map<String, Object> entitySlotInputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("role", string(1, 128));
        props.put("type", string(1, 64));
        props.put("entity_type", string(1, 64));
        props.put("iri", string(1, 4096));
        props.put("local_name", string(1, 1024));
        props.put("label", string(1, 2048));
        props.put("label_lang", string(1, 64));
        props.put("reuse_if_exists", Map.of("type", "boolean"));
        props.put("annotations", array(annotationTemplateSchema(), 64));
        return object(props, List.of("role"));
    }

    private static Map<String, Object> annotationTemplateSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("property", string(1, 2048));
        props.put("value", string(0, 32_768));
        props.put("value_iri", string(1, 4096));
        props.put("lang", string(1, 64));
        props.put("datatype", string(1, 2048));
        return object(props, List.of("property"));
    }

    private static Map<String, Object> axiomTemplateSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("axiom_type", Map.of(
                "type", "string", "minLength", 1, "maxLength", 64,
                "description", "Required OWL axiom type wire name: e.g. 'subclass_of' (sub, super), "
                        + "'equivalent_classes' (classes), 'disjoint_classes' (classes), "
                        + "'annotation_assertion' (subject, property, value|value_iri, lang?, datatype?), "
                        + "'class_assertion' (individual, class), 'object_property_domain'/'object_property_range' (property, domain|range)."));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("description", "Structured OWL axiom template using '{{param}}' and '{{@role}}' placeholders "
                + "and Manchester class expressions. Must declare 'axiom_type' and its matching fields "
                + "(e.g. {axiom_type: 'subclass_of', sub: '{{@entity}}', super: 'ex:Parent'} or "
                + "{axiom_type: 'equivalent_classes', classes: ['{{@entity}}', 'ex:Parent and (ex:rel some {{filler}})']}).");
        schema.put("properties", Collections.unmodifiableMap(props));
        schema.put("required", List.of("axiom_type"));
        schema.put("maxProperties", 32);
        schema.put("additionalProperties", Map.of("anyOf", List.of(
                string(0, 32_768),
                Map.of("type", "boolean"),
                integer(0, 1_000_000),
                array(string(0, 4096), 64),
                array(annotationTemplateSchema(), 64))));
        return Collections.unmodifiableMap(schema);
    }

    private static Map<String, Object> instanceRowSchema() {
        return Map.of(
                "type", "object",
                "maxProperties", 100,
                "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 32_768),
                        array(string(0, 4096), 256),
                        Map.of("type", "null"))));
    }

    private static Map<String, Object> entitySummarySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("iri", string(1, 4096));
        props.put("entity_type", string(1, 64));
        props.put("label", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        return object(props, List.of("iri", "entity_type"));
    }

    private static Map<String, Object> similarEntitySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("entity_iri", string(1, 4096));
        props.put("candidate_iri", string(1, 4096));
        props.put("candidate_entity_type", string(1, 64));
        props.put("candidate_label", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        props.put("overlap_tokens", array(string(1, 128), 32));
        return object(props, List.of("entity_iri", "candidate_iri", "candidate_entity_type", "overlap_tokens"));
    }

    private static Map<String, Object> columnSchema() {
        return Map.of("type", "object",
                "properties", Map.of(
                        "index", integer(0, 10_000),
                        "header", string(0, 4096),
                        "directive", string(0, 4096),
                        "type", string(0, 128)
                ),
                "required", List.of("index", "header", "directive", "type"),
                "additionalProperties", false);
    }

    private static Map<String, Object> templateSignatureParameterSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("name", string(1, 256));
        properties.put("type", string(1, 512));
        properties.put("required", Map.of("type", "boolean"));
        properties.put("optional", Map.of("type", "boolean"));
        properties.put("non_blank", Map.of("type", "boolean"));
        properties.put("multi_valued", Map.of("type", "boolean"));
        properties.put("default", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        return object(properties, List.of("name", "type", "required", "optional", "non_blank", "multi_valued"));
    }

    private static Map<String, Object> templateSignatureSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("name", string(1, 512));
        properties.put("iri", Map.of("anyOf", List.of(string(1, 2048), Map.of("type", "null"))));
        properties.put("kind", boundedEnum(List.of("template", "signature", "base", "pattern"),
                "Kind of template definition or signature."));
        properties.put("description", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("parameter_count", integer(0, 1000));
        properties.put("parameters", array(templateSignatureParameterSchema(), 1000));
        properties.put("instance_count", integer(0, 1_000_000));
        return object(properties, List.of("name", "kind", "parameter_count", "parameters", "instance_count"));
    }

    private static Map<String, Object> diagnosticSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("code", string(1, 128));
        properties.put("message", string(1, 4096));
        properties.put("severity", Map.of("type", "string", "enum", List.of("error", "warning", "info")));
        properties.put("row", integer(0, 1_000_000));
        properties.put("column", integer(0, 1000));
        properties.put("header", string(0, 4096));
        properties.put("directive", string(0, 4096));
        properties.put("raw_value", string(0, 65536));
        return object(properties, List.of("code", "message", "severity"));
    }

    static Map<String, Object> operationSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("index", integer(0, 1_000_000));
        properties.put("op", Map.of("type", "string", "enum", List.of("add", "remove")));
        properties.put("axiom", Map.of("anyOf", List.of(
                string(0, 65536),
                Map.of("type", "object", "properties", Map.of(
                        "axiom_type", string(0, 128),
                        "rendering", string(0, 65536)
                ), "additionalProperties", false),
                Map.of("type", "null")
        )));
        properties.put("effect", string(0, 128));
        properties.put("error", string(0, 4096));
        properties.put("kind", string(0, 128));
        properties.put("entity_type", string(0, 64));
        properties.put("iri", string(0, 4096));
        properties.put("axiom_type", string(0, 64));
        properties.put("subject", string(0, 4096));
        properties.put("property", string(0, 4096));
        properties.put("inverse_property", string(0, 4096));
        properties.put("chain", array(string(0, 4096), 64));
        properties.put("target", string(0, 4096));
        properties.put("value", string(0, 65536));
        properties.put("value_iri", string(0, 4096));
        properties.put("datatype", string(0, 4096));
        properties.put("lang", string(0, 64));
        properties.put("language", string(0, 64));
        properties.put("expression", string(0, 65536));
        properties.put("entity", string(0, 4096));
        properties.put("ontology", string(0, 4096));
        properties.put("sub", string(0, 4096));
        properties.put("super", string(0, 65536));
        properties.put("super_property", string(0, 4096));
        properties.put("individual", string(0, 4096));
        properties.put("object", string(0, 4096));
        properties.put("class", string(0, 65536));
        properties.put("classes", array(string(0, 65536), 1000));
        properties.put("entities", array(string(0, 4096), 1000));
        properties.put("properties", array(string(0, 4096), 1000));
        properties.put("individuals", array(string(0, 4096), 1000));
        properties.put("characteristics", array(string(0, 128), 64));
        properties.put("domain", string(0, 65536));
        properties.put("range", string(0, 65536));
        Map<String, Object> annotation = new LinkedHashMap<>();
        annotation.put("property", string(0, 4096));
        annotation.put("value", string(0, 65536));
        annotation.put("value_iri", string(0, 4096));
        annotation.put("datatype", string(0, 4096));
        annotation.put("lang", string(0, 64));
        properties.put("annotations", array(
                Map.of("type", "object", "properties", annotation, "additionalProperties", false), 1000));
        return Map.of("type", "object", "properties", properties, "additionalProperties", false);
    }

    static Map<String, Object> revisionSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("workspace_id", string(0, 128));
        properties.put("session_revision", integer(0, 10_000_000));
        properties.put("semantic_fingerprint", string(0, 128));
        properties.put("document_fingerprint", string(0, 128));
        properties.put("model_revision", string(0, 128));
        properties.put("author", string(0, 512));
        properties.put("hash", string(0, 128));
        properties.put("source_revision", string(0, 128));
        properties.put("ontology_iri", string(0, 4096));
        properties.put("version_iri", string(0, 4096));
        properties.put("axiom_count", integer(0, 10_000_000));
        properties.put("import_closure_hash", string(0, 128));
        properties.put("timestamp", string(0, 128));
        properties.put("active_ontology", string(0, 4096));
        properties.put("active_version_iri", string(0, 4096));
        return Map.of("type", "object", "properties", properties, "additionalProperties", false);
    }

    static Map<String, Object> summarySchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("requested_operations", integer(0, 1_000_000));
        properties.put("normalized_changes", integer(0, 1_000_000));
        properties.put("adds", integer(0, 1_000_000));
        properties.put("removes", integer(0, 1_000_000));
        properties.put("no_ops", integer(0, 1_000_000));
        properties.put("errors", integer(0, 1_000_000));
        properties.put("requested_terms", integer(0, 1_000_000));
        properties.put("requested_properties", integer(0, 1_000_000));
        properties.put("operations_count", integer(0, 1_000_000));
        properties.put("entities_count", integer(0, 1_000_000));
        return Map.of("type", "object", "properties", properties, "additionalProperties", false);
    }

    static Map<String, Object> preflightSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("gate", string(0, 64));
        properties.put("baseline_gate", Map.of("anyOf", List.of(string(0, 64), Map.of("type", "null"))));
        properties.put("regression", Map.of("type", "boolean"));
        properties.put("preexisting_failing_stages", array(string(0, 64), 64));
        properties.put("newly_failing_stages", array(string(0, 64), 64));
        properties.put("baseline_inconsistent", Map.of("type", "boolean"));
        properties.put("inconsistency_explanation", Map.of("anyOf", List.of(
                Map.of("type", "object", "properties", Map.of(
                        "minimal", Map.of("type", "boolean"),
                        "axiom_count", integer(0, 1_000_000),
                        "axioms", array(string(0, 65536), 200),
                        "truncated", Map.of("type", "boolean")
                ), "additionalProperties", false),
                Map.of("type", "null")
        )));
        properties.put("policy_loaded", Map.of("type", "boolean"));
        properties.put("plugin_version", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("policy_digest", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("project_id", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("policy_path", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("project_root", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("resolved_assets", Map.of("anyOf", List.of(
                nestedDetailObjectSchema(),
                Map.of("type", "null")
        )));
        properties.put("surface", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("graph_mode", Map.of("anyOf", List.of(string(0, 64), Map.of("type", "null"))));
        properties.put("rule_validation", Map.of("anyOf", List.of(
                nestedDetailObjectSchema(),
                Map.of("type", "null")
        )));
        properties.put("import_lock_verification", Map.of("anyOf", List.of(
                nestedDetailObjectSchema(),
                Map.of("type", "null")
        )));
        properties.put("semantic_fingerprint", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("rdf_dataset_fingerprint", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("rdf_dataset_identity", Map.of("anyOf", List.of(rdfDatasetIdentitySchema(), Map.of("type", "null"))));
        properties.put("fingerprint_stability", Map.of("anyOf", List.of(string(0, 64), Map.of("type", "null"))));
        properties.put("release_stable", Map.of("type", "boolean"));
        properties.put("fingerprint_warnings", array(string(0, 1024), 1000));
        properties.put("reasoner", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("required_stages", array(string(0, 64), 64));
        properties.put("stages_ran", integer(0, 1000));
        properties.put("stages_skipped", integer(0, 1000));
        properties.put("fail_on", string(0, 64));
        properties.put("passed", Map.of("type", "boolean"));
        properties.put("stages", array(stageSchema(), 64));
        properties.put("findings", array(findingSchema(), 1000));
        properties.put("missing_required_stages", array(string(0, 64), 64));
        properties.put("satisfiability_checked", Map.of("type", "boolean"));
        properties.put("status", string(0, 64));
        properties.put("duration_ms", integer(0, 3_600_000));
        properties.put("findings_truncated", Map.of("type", "boolean"));
        properties.put("strict", Map.of("type", "boolean"));
        properties.put("snapshot_consistent", Map.of("type", "boolean"));
        properties.put("errors", Map.of("anyOf", List.of(
                integer(0, 1_000_000),
                array(Map.of("type", "object", "maxProperties", 64, "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 4096), integer(0, 1_000_000), Map.of("type", "boolean"), Map.of("type", "null")))), 1000)
        )));
        properties.put("warnings", integer(0, 1_000_000));
        properties.put("info", integer(0, 1_000_000));
        properties.put("artifacts", array(Map.of("anyOf", List.of(
                string(0, 4096),
                nestedDetailObjectSchema()
        )), 100));
        properties.put(io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.FIELD,
                io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.outputSchema());
        properties.put("validation_snapshot", Map.of("anyOf", List.of(
                Map.of("type", "object", "properties", Map.of(
                        "mode", Map.of("anyOf", List.of(string(0, 64), Map.of("type", "null"))),
                        "same_snapshot", Map.of("type", "boolean"),
                        "semantic_fingerprint", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))),
                        "closure_fingerprint", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))),
                        "stages", array(string(0, 64), 64)
                ), "additionalProperties", false),
                Map.of("type", "null")
        )));
        properties.put("details", Map.of("anyOf", List.of(
                Map.of("type", "object", "properties", Map.of(
                        "fail_on", string(0, 64),
                        "missing_required_stages", array(string(0, 64), 64)
                ), "additionalProperties", false),
                Map.of("type", "null")
        )));
        return Map.of("anyOf", List.of(
                Map.of("type", "object", "properties", properties, "additionalProperties", false),
                Map.of("type", "null")
        ));
    }

    private static Map<String, Object> rdfDatasetIdentitySchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("profile", string(0, 128));
        properties.put("additional_profiles", array(string(0, 4096), 100));
        properties.put("ro_crate_format", string(0, 128));
        properties.put("manifest_path", string(0, 4096));
        properties.put("root_artifact", string(0, 4096));
        properties.put("canonicalization_algorithm", string(0, 128));
        properties.put("hash_algorithm", string(0, 128));
        properties.put("scope", string(0, 128));
        properties.put("rdf_dataset_fingerprint", string(0, 128));
        properties.put("canonical_nquads_bytes", integer(0, 1_000_000_000));
        properties.put("canonical_nquads_sha256", string(0, 128));
        properties.put("quad_count", integer(0, 1_000_000_000));
        properties.put("ro_crate_version", string(0, 64));
        properties.put("dataset_scope", string(0, 128));
        return Map.of("type", "object", "properties", properties, "additionalProperties", false);
    }

    private static Map<String, Object> stageDetailsSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("total", integer(0, 1_000_000));
        properties.put("total_issues", integer(0, 1_000_000));
        properties.put("errors", integer(0, 1_000_000));
        properties.put("warnings", integer(0, 1_000_000));
        properties.put("info", integer(0, 1_000_000));
        properties.put("checks", Map.of("anyOf", List.of(
                array(checkSchema(), 1000),
                Map.of("type", "object", "maxProperties", 64, "additionalProperties", integer(0, 1_000_000))
        )));
        properties.put("passed", Map.of("type", "boolean"));
        properties.put("status", string(0, 64));
        return Map.of("type", "object", "properties", properties,
                "additionalProperties", detailValueSchema());
    }

    private static Map<String, Object> checkSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("check", string(0, 128));
        properties.put("name", string(0, 128));
        properties.put("status", string(0, 64));
        properties.put("count", integer(0, 1_000_000));
        properties.put("errors", integer(0, 1_000_000));
        properties.put("warnings", integer(0, 1_000_000));
        properties.put("info", integer(0, 1_000_000));
        properties.put("total", integer(0, 1_000_000));
        properties.put("message", Map.of("anyOf", List.of(string(0, 65536), Map.of("type", "null"))));
        properties.put("rule_id", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        return Map.of("type", "object", "properties", properties,
                "additionalProperties", detailValueSchema());
    }

    private static Map<String, Object> stageSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("stage", string(0, 64));
        properties.put("name", string(0, 64));
        properties.put("ran", Map.of("type", "boolean"));
        properties.put("verdict", string(0, 64));
        properties.put("error", Map.of("type", "boolean"));
        properties.put("findings_summary", Map.of("anyOf", List.of(
                stageDetailsSchema(),
                rdfDatasetIdentitySchema(),
                Map.of("type", "null")
        )));
        properties.put("status", string(0, 64));
        properties.put("required", Map.of("type", "boolean"));
        properties.put("reason", Map.of("anyOf", List.of(string(0, 1024), Map.of("type", "null"))));
        properties.put("message", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("summary", string(0, 4096));
        properties.put("duration_ms", integer(0, 3_600_000));
        properties.put("findings", array(findingSchema(), 1000));
        properties.put("details", Map.of("anyOf", List.of(
                stageDetailsSchema(),
                rdfDatasetIdentitySchema(),
                Map.of("type", "null")
        )));
        return Map.of("type", "object", "properties", properties, "additionalProperties", false);
    }

    private static Map<String, Object> findingSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("id", string(0, 128));
        properties.put("stage", string(0, 64));
        properties.put("source", string(0, 128));
        properties.put("severity", string(0, 32));
        properties.put("message", string(0, 4096));
        properties.put("focus_iri", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("location", Map.of("anyOf", List.of(string(0, 1024), Map.of("type", "null"))));
        properties.put("entity_iri", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("axiom", Map.of("anyOf", List.of(
                string(0, 65536),
                Map.of("type", "object", "properties", Map.of(
                        "axiom_type", string(0, 128),
                        "rendering", string(0, 65536)
                ), "additionalProperties", false),
                Map.of("type", "null")
        )));
        properties.put("path", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("rule_id", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("waiver", Map.of("anyOf", List.of(
                nestedDetailObjectSchema(),
                Map.of("type", "null")
        )));
        properties.put("details", Map.of("anyOf", List.of(
                stageDetailsSchema(),
                Map.of("type", "object", "maxProperties", 128,
                        "additionalProperties", detailValueSchema()),
                Map.of("type", "null")
        )));
        return Map.of("type", "object", "properties", properties, "additionalProperties", false);
    }

    private static Map<String, Object> detailValueSchema() {
        return Map.of("anyOf", List.of(
                string(0, 65536),
                Map.of("type", "number"),
                Map.of("type", "boolean"),
                array(string(0, 65536), 1000),
                array(nestedDetailObjectSchema(), 1000),
                nestedDetailObjectSchema(),
                Map.of("type", "null")
        ));
    }

    private static Map<String, Object> nestedDetailObjectSchema() {
        return Map.of("type", "object", "maxProperties", 128,
                "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 65536),
                        Map.of("type", "number"),
                        Map.of("type", "boolean"),
                        array(string(0, 4096), 1000),
                        array(leafDetailObjectSchema(), 1000),
                        leafDetailObjectSchema(),
                        Map.of("type", "null")
                )));
    }

    private static Map<String, Object> leafDetailObjectSchema() {
        return Map.of("type", "object", "maxProperties", 128,
                "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 65536),
                        Map.of("type", "number"),
                        Map.of("type", "boolean"),
                        array(string(0, 4096), 1000),
                        Map.of("type", "null")
                )));
    }

    private static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Collections.unmodifiableMap(new LinkedHashMap<>(properties)));
        if (!required.isEmpty()) schema.put("required", List.copyOf(required));
        schema.put("additionalProperties", false);
        return Collections.unmodifiableMap(schema);
    }

    private static Map<String, Object> string(int min, int max) {
        return Map.of("type", "string", "minLength", min, "maxLength", max);
    }

    private static Map<String, Object> boundedEnum(List<String> values, String description) {
        return Map.of("type", "string", "minLength", 1, "maxLength", 32,
                "enum", values, "description", description);
    }

    private static Map<String, Object> path(String description) {
        return Map.of("type", "string", "minLength", 1, "maxLength", 4096, "description", description);
    }

    private static Map<String, Object> digest() {
        return Map.of("type", "string", "pattern", "^[0-9a-f]{64}$");
    }

    private static Map<String, Object> integer(int min, int max) {
        return Map.of("type", "integer", "minimum", min, "maximum", max);
    }

    private static Map<String, Object> array(Map<String, Object> itemSchema, int maxItems) {
        return Map.of("type", "array", "items", itemSchema, "maxItems", maxItems);
    }

    private static Map<String, Object> stringMap(int maxProps) {
        return Map.of("type", "object", "maxProperties", maxProps,
                "additionalProperties", Map.of("type", "string", "maxLength", 4096));
    }
}
