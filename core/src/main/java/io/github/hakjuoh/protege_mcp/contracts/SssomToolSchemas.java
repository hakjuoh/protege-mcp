package io.github.hakjuoh.protege_mcp.contracts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.sssom.SssomAlignmentTriageService;
import io.github.hakjuoh.protege_mcp.sssom.SssomOntologyExtractor;

/** Strict input/output JSON Schemas shared by all SSSOM mapping and triage tools. */
public final class SssomToolSchemas {

    public static final Set<String> NAMES = Set.of("list_mappings", "add_mapping",
            "update_mapping", "remove_mapping", "update_mapping_set_metadata",
            "extract_mappings_from_ontology", "import_sssom", "export_sssom",
            "validate_mappings", "stage_mapping_candidates", "preview_mapping_triage",
            "commit_mapping_triage");

    private SssomToolSchemas() {
    }

    public static Map<String, Object> input(String name, boolean policyPath) {
        requireName(name);
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        properties.put("path", path("Explicit canonical store path for projects without a governing policy."));
        if (policyPath) properties.put("policy_path", path("Optional explicit project policy path."));
        switch (name) {
            case "list_mappings", "validate_mappings" -> {
                properties.put("limit", integer(1, 200));
                properties.put("cursor", string(1, 512));
            }
            case "add_mapping" -> {
                properties.put("expected_mapping_revision", digest());
                properties.put("mapping", stringMap(128));
                properties.put("mapping_set_id", string(1, 4096));
                properties.put("license", string(1, 4096));
                properties.put("prefix_map", stringMap(128));
                properties.put("confirm", Map.of("type", "boolean", "const", true));
                required.addAll(List.of("expected_mapping_revision", "mapping", "confirm"));
            }
            case "remove_mapping" -> {
                properties.put("expected_mapping_revision", digest());
                properties.put("mapping_id", string(1, 65_536));
                properties.put("confirm", Map.of("type", "boolean", "const", true));
                required.addAll(List.of("expected_mapping_revision", "mapping_id", "confirm"));
            }
            case "update_mapping" -> {
                properties.put("expected_mapping_revision", digest());
                properties.put("mapping_id", string(1, 65_536));
                properties.put("patch", stringMap(128));
                properties.put("clear_columns", array(string(1, 128), 64));
                properties.put("confirm", Map.of("type", "boolean", "const", true));
                required.addAll(List.of("expected_mapping_revision", "mapping_id", "confirm"));
            }
            case "update_mapping_set_metadata" -> {
                properties.put("expected_mapping_revision", digest());
                properties.put("metadata", Map.of("type", "object", "maxProperties", 128));
                properties.put("remove_metadata_keys", array(string(1, 128), 64));
                properties.put("prefix_map", stringMap(128));
                properties.put("remove_prefixes", array(string(1, 64), 64));
                properties.put("confirm", Map.of("type", "boolean", "const", true));
                required.addAll(List.of("expected_mapping_revision", "confirm"));
            }
            case "extract_mappings_from_ontology" -> {
                properties.put("candidates_path", path(
                        "Explicit candidate store path for projects without a governing policy."));
                properties.put("expected_candidate_revision", digest());
                properties.put("mode", Map.of("type", "string",
                        "enum", List.of("replace", "merge")));
                properties.put("include_imports", Map.of("type", "boolean"));
                properties.put("justification", string(1, 256));
                properties.put("max_mappings", integer(1, SssomOntologyExtractor.DEFAULT_MAX_MAPPINGS));
                properties.put("mapping_set_id", string(1, 4096));
                properties.put("license", string(1, 4096));
                properties.put("prefix_map", stringMap(128));
                properties.put("confirm", Map.of("type", "boolean", "const", true));
                required.addAll(List.of("expected_candidate_revision", "mode", "confirm"));
            }
            case "import_sssom" -> {
                properties.put("expected_mapping_revision", digest());
                properties.put("source", path("Project-confined SSSOM 1.0 TSV source."));
                properties.put("mode", Map.of("type", "string",
                        "enum", List.of("replace", "merge")));
                properties.put("confirm", Map.of("type", "boolean", "const", true));
                required.addAll(List.of("expected_mapping_revision", "source", "mode", "confirm"));
            }
            case "export_sssom" -> {
                properties.put("expected_mapping_revision", digest());
                properties.put("destination", path("Existing project-confined destination directory/file."));
                properties.put("overwrite", Map.of("type", "boolean"));
                properties.put("expected_target_digest", digest());
                properties.put("spreadsheet_safe", Map.of("type", "boolean"));
                properties.put("confirm", Map.of("type", "boolean", "const", true));
                required.addAll(List.of("expected_mapping_revision", "destination", "confirm"));
            }
            case "stage_mapping_candidates" -> {
                properties.put("candidates_path", path(
                        "Explicit candidate store path for projects without a governing policy."));
                properties.put("expected_candidate_revision", digest());
                properties.put("source", path("Project-confined external-matcher SSSOM 1.0 TSV source."));
                properties.put("records", Map.of("type", "array", "items", stringMap(128),
                        "minItems", 1, "maxItems", 5_000));
                properties.put("mint_candidates", Map.of("type", "array",
                        "items", Map.of("type", "object", "additionalProperties", true),
                        "minItems", 1, "maxItems", 1_000));
                properties.put("mapping_set_id", string(1, 4096));
                properties.put("license", string(1, 4096));
                properties.put("prefix_map", stringMap(128));
                properties.put("mode", Map.of("type", "string",
                        "enum", List.of("replace", "merge")));
                properties.put("confirm", Map.of("type", "boolean", "const", true));
                required.addAll(List.of("expected_candidate_revision", "mode", "confirm"));
            }
            case "preview_mapping_triage" -> {
                properties.put("candidates_path", path(
                        "Explicit candidate store path for projects without a governing policy."));
                properties.put("limit", integer(1, SssomAlignmentTriageService.MAX_PREVIEW_LIMIT));
                properties.put("max_conflicts", integer(1, SssomAlignmentTriageService.MAX_CONFLICTS));
                properties.put("cursor", string(1, 128));
                properties.put("min_confidence", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
                properties.put("max_confidence", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
                properties.put("subject_prefix", string(1, 512));
                properties.put("object_prefix", string(1, 512));
                properties.put("predicate_id", string(1, 512));
                properties.put("only_conflicts", Map.of("type", "boolean"));
                properties.put("include_entity_context", Map.of("type", "boolean"));
                properties.put("semantic_check", Map.of("type", "string",
                        "enum", List.of("structural", "reasoner", "none")));
            }
            case "commit_mapping_triage" -> {
                properties.put("candidates_path", path(
                        "Explicit candidate store path for projects without a governing policy."));
                properties.put("expected_mapping_revision", digest());
                properties.put("expected_candidate_revision", digest());
                properties.put("accept_mapping_ids", array(string(1, 65_536), 5_000));
                properties.put("reject_mapping_ids", array(string(1, 65_536), 5_000));
                properties.put("reject_reasons", Map.of("type", "object", "maxProperties", 5_000));
                properties.put("accept_mint_ids", array(string(1, 65_536), 1_000));
                properties.put("reject_mint_ids", array(string(1, 65_536), 1_000));
                properties.put("mapping_set_id", string(1, 4096));
                properties.put("license", string(1, 4096));
                properties.put("prefix_map", stringMap(128));
                properties.put("confirm", Map.of("type", "boolean", "const", true));
                required.addAll(List.of("expected_mapping_revision",
                        "expected_candidate_revision", "confirm"));
            }
            default -> throw new IllegalArgumentException("unknown mapping tool " + name);
        }
        return object(properties, required);
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        if ("list_mappings".equals(name) || "validate_mappings".equals(name)) {
            snapshotProperties(properties, required);
            properties.put("returned", integer(0, 200));
            properties.put("next_cursor", string(1, 512));
            required.add("returned");
            if ("list_mappings".equals(name)) {
                properties.put("items", array(recordSchema(), 200));
                required.add("items");
            } else {
                properties.put("findings", array(findingSchema(), 200));
                required.add("findings");
            }
            return object(properties, required);
        }
        if ("export_sssom".equals(name)) {
            properties.put("committed", Map.of("type", "boolean"));
            properties.put("path", path("Exported file."));
            properties.put("mapping_revision", digest());
            properties.put("sha256", digest());
            properties.put("bytes", integer(0, 67_108_864));
            properties.put("backup_path", path("Verified previous target backup."));
            properties.put("spreadsheet_safe", Map.of("type", "boolean"));
            properties.put("lossless", Map.of("type", "boolean"));
            required.addAll(List.of("committed", "path", "mapping_revision", "sha256", "bytes",
                    "spreadsheet_safe", "lossless"));
            return object(properties, required);
        }
        if ("stage_mapping_candidates".equals(name)) {
            properties.put("committed", Map.of("type", "boolean"));
            properties.put("path", path("Staged candidate store."));
            properties.put("previous_candidate_revision", digest());
            properties.put("candidate_revision", digest());
            properties.put("record_count", integer(0, 100_000));
            properties.put("bytes", integer(0, 67_108_864));
            properties.put("backup_path", path("Verified previous candidate backup."));
            properties.put("mode", Map.of("type", "string", "enum", List.of("replace", "merge")));
            properties.put("source_records", integer(0, 100_000));
            properties.put("mint_candidate_count", integer(0, 100_000));
            validationProperties(properties, required);
            required.addAll(0, List.of("committed", "path", "previous_candidate_revision",
                    "candidate_revision", "record_count", "bytes", "mode", "source_records"));
            return object(properties, required);
        }
        if ("preview_mapping_triage".equals(name)) {
            properties.put("mapping_path", path("Canonical store."));
            properties.put("candidates_path", path("Staged candidate store."));
            properties.put("mapping_exists", Map.of("type", "boolean"));
            properties.put("candidates_exists", Map.of("type", "boolean"));
            properties.put("mapping_revision", digest());
            properties.put("candidate_revision", digest());
            properties.put("canonical_valid", Map.of("type", "boolean"));
            properties.put("candidate_valid", Map.of("type", "boolean"));
            properties.put("total_candidates", integer(0, 100_000));
            properties.put("filtered_candidates", integer(0, 100_000));
            properties.put("recommended_accept_count", integer(0, 100_000));
            properties.put("conflict_group_count", integer(0, 100_000));
            properties.put("deferred_count", integer(0, 100_000));
            properties.put("blocked_invalid_count", integer(0, 100_000));
            properties.put("recommended_accept", array(triageSummarySchema(false),
                    SssomAlignmentTriageService.MAX_PREVIEW_LIMIT));
            properties.put("conflict_groups", array(conflictGroupSchema(),
                    SssomAlignmentTriageService.MAX_CONFLICTS));
            properties.put("deferred", array(deferredEntrySchema(),
                    SssomAlignmentTriageService.MAX_PREVIEW_LIMIT));
            properties.put("blocked_invalid", array(blockedEntrySchema(),
                    SssomAlignmentTriageService.MAX_PREVIEW_LIMIT));
            properties.put("truncated", Map.of("type", "boolean"));
            properties.put("has_more", Map.of("type", "boolean"));
            properties.put("next_cursor", string(1, 128));
            properties.put("semantic_findings", array(semanticFindingSchema(), 200));
            properties.put("mint_candidates", array(mintCandidateSchema(), 1_000));
            required.addAll(List.of("mapping_path", "candidates_path", "mapping_exists",
                    "candidates_exists", "mapping_revision", "candidate_revision",
                    "canonical_valid", "candidate_valid", "total_candidates",
                    "recommended_accept_count", "conflict_group_count", "deferred_count",
                    "blocked_invalid_count", "recommended_accept", "conflict_groups",
                    "deferred", "blocked_invalid", "truncated"));
            return object(properties, required);
        }
        if ("commit_mapping_triage".equals(name)) {
            properties.put("committed", Map.of("type", "boolean"));
            properties.put("mapping_path", path("Canonical store."));
            properties.put("candidates_path", path("Staged candidate store."));
            properties.put("previous_mapping_revision", digest());
            properties.put("mapping_revision", digest());
            properties.put("previous_candidate_revision", digest());
            properties.put("candidate_revision", digest());
            properties.put("promoted_count", integer(0, 100_000));
            properties.put("rejected_count", integer(0, 100_000));
            properties.put("remaining_candidate_count", integer(0, 100_000));
            properties.put("canonical_record_count", integer(0, 100_000));
            properties.put("mapping_backup_path", path("Verified previous canonical backup."));
            properties.put("candidate_backup_path", path("Verified previous candidate backup."));
            properties.put("minted_count", integer(0, 100_000));
            properties.put("rejected_mint_count", integer(0, 100_000));
            properties.put("accepted_mints", array(mintCandidateSchema(), 1_000));
            validationProperties(properties, required);
            required.addAll(0, List.of("committed", "mapping_path", "candidates_path",
                    "previous_mapping_revision", "mapping_revision",
                    "previous_candidate_revision", "candidate_revision",
                    "promoted_count", "rejected_count", "remaining_candidate_count",
                    "canonical_record_count"));
            return object(properties, required);
        }
        if ("extract_mappings_from_ontology".equals(name)) {
            properties.put("committed", Map.of("type", "boolean"));
            properties.put("path", path("Staged candidate store."));
            properties.put("previous_candidate_revision", digest());
            properties.put("candidate_revision", digest());
            properties.put("record_count", integer(0, 100_000));
            properties.put("bytes", integer(0, 67_108_864));
            properties.put("backup_path", path("Verified previous candidate backup."));
            properties.put("mode", Map.of("type", "string", "enum", List.of("replace", "merge")));
            properties.put("extracted_count", integer(0, SssomOntologyExtractor.DEFAULT_MAX_MAPPINGS));
            properties.put("skipped_count", integer(0, 100_000));
            properties.put("truncated", Map.of("type", "boolean"));
            properties.put("unresolved_prefixes", array(string(1, 128), 256));
            validationProperties(properties, required);
            required.addAll(0, List.of("committed", "path", "previous_candidate_revision",
                    "candidate_revision", "record_count", "bytes", "mode",
                    "extracted_count", "skipped_count", "truncated", "unresolved_prefixes"));
            return object(properties, required);
        }
        mutationProperties(properties, required);
        if ("import_sssom".equals(name)) {
            properties.put("mode", Map.of("type", "string", "enum", List.of("replace", "merge")));
            properties.put("source_records", integer(0, 100_000));
            required.addAll(List.of("mode", "source_records"));
        } else if ("update_mapping".equals(name)) {
            properties.put("updated_mapping_id", string(1, 65_536));
            required.add("updated_mapping_id");
        } else if ("update_mapping_set_metadata".equals(name)) {
            Map<String, Object> extDef = object(Map.of(
                    "slot_name", string(1, 128),
                    "property", string(1, 4096),
                    "type_hint", string(1, 4096)),
                    List.of("slot_name", "property"));
            properties.put("metadata", Map.of(
                    "type", "object",
                    "maxProperties", 128,
                    "additionalProperties", Map.of("anyOf", List.of(
                            string(0, 65_536),
                            array(string(0, 65_536), 128),
                            array(extDef, 128)))));
            properties.put("prefix_map", stringMap(128));
            required.addAll(List.of("metadata", "prefix_map"));
        }
        return object(properties, required);
    }

    private static void snapshotProperties(Map<String, Object> properties, List<String> required) {
        properties.put("path", path("Canonical store."));
        properties.put("exists", Map.of("type", "boolean"));
        properties.put("mapping_revision", digest());
        properties.put("canonical_bytes", integer(0, 67_108_864));
        properties.put("record_count", integer(0, 100_000));
        validationProperties(properties, required);
        required.addAll(0, List.of("path", "exists", "mapping_revision",
                "canonical_bytes", "record_count"));
    }

    private static void mutationProperties(Map<String, Object> properties, List<String> required) {
        properties.put("committed", Map.of("type", "boolean"));
        properties.put("path", path("Canonical store."));
        properties.put("previous_mapping_revision", digest());
        properties.put("mapping_revision", digest());
        properties.put("record_count", integer(0, 100_000));
        properties.put("bytes", integer(0, 67_108_864));
        properties.put("backup_path", path("Verified previous target backup."));
        validationProperties(properties, required);
        required.addAll(0, List.of("committed", "path", "previous_mapping_revision",
                "mapping_revision", "record_count", "bytes"));
    }

    private static void validationProperties(Map<String, Object> properties, List<String> required) {
        properties.put("valid", Map.of("type", "boolean"));
        properties.put("error_count", integer(0, 2_000));
        properties.put("warning_count", integer(0, 2_000));
        properties.put("findings_truncated", Map.of("type", "boolean"));
        required.addAll(List.of("valid", "error_count", "warning_count", "findings_truncated"));
    }

    private static Map<String, Object> recordSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("mapping_id", string(1, 65_536));
        properties.put("subject_id", string(0, 65_536));
        properties.put("predicate_id", string(0, 65_536));
        properties.put("object_id", string(0, 65_536));
        properties.put("cells", stringMap(128));
        return object(properties, List.of("mapping_id", "subject_id", "predicate_id",
                "object_id", "cells"));
    }

    private static Map<String, Object> triageSummarySchema(boolean includeDecision) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("mapping_id", string(1, 65_536));
        properties.put("subject_id", string(0, 65_536));
        properties.put("predicate_id", string(0, 65_536));
        properties.put("object_id", string(0, 65_536));
        properties.put("confidence", string(1, 128));
        properties.put("specificity_rank", integer(0, 10));
        properties.put("deprecation_score", integer(0, 2));
        properties.put("subject_context", subjectContextSchema());
        properties.put("object_context", subjectContextSchema());
        List<String> required = new ArrayList<>(List.of("mapping_id", "subject_id",
                "predicate_id", "object_id", "specificity_rank", "deprecation_score"));
        if (includeDecision) {
            properties.put("recommended", Map.of("type", "boolean"));
            properties.put("status", Map.of("type", "string",
                    "enum", List.of("recommended", "deferred")));
            properties.put("reason", string(1, 128));
            required.addAll(List.of("recommended", "status", "reason"));
        }
        return object(properties, required);
    }

    private static Map<String, Object> mintCandidateSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("mint_id", string(1, 65_536));
        properties.put("label", string(0, 65_536));
        properties.put("proposed_iri", string(0, 65_536));
        properties.put("parent_iri", string(0, 65_536));
        properties.put("definition", string(0, 65_536));
        properties.put("mapping_id", string(0, 65_536));
        properties.put("subject_id", string(0, 65_536));
        properties.put("predicate_id", string(0, 65_536));
        properties.put("confidence", Map.of("type", "number"));
        properties.put("metadata", Map.of("type", "object", "additionalProperties", Map.of("type", "string")));
        return object(properties, List.of("mint_id"));
    }

    private static Map<String, Object> semanticFindingSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("mapping_id", string(1, 65_536));
        properties.put("severity", string(1, 64));
        properties.put("kind", string(1, 128));
        properties.put("subject_id", string(0, 65_536));
        properties.put("predicate_id", string(0, 65_536));
        properties.put("object_id", string(0, 65_536));
        properties.put("conflict", string(0, 65_536));
        properties.put("message", string(0, 65_536));
        properties.put("tested_count", integer(0, 100_000));
        properties.put("unsatisfiable_classes", array(string(1, 65_536), 50));
        return object(properties, List.of("severity", "kind"));
    }

    private static Map<String, Object> subjectContextSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("iri", string(1, 65_536));
        properties.put("label", string(0, 65_536));
        properties.put("definition", string(0, 65_536));
        properties.put("direct_parents", array(string(0, 65_536), 32));
        properties.put("sibling_count", integer(0, 100_000));
        properties.put("deprecated", Map.of("type", "boolean"));
        return object(properties, List.of("iri"));
    }

    private static Map<String, Object> conflictGroupSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("group_id", string(1, 128));
        properties.put("subject_ids", array(string(0, 65_536), 5_000));
        properties.put("object_ids", array(string(0, 65_536), 5_000));
        properties.put("winner_mapping_id", string(1, 65_536));
        properties.put("candidates", array(triageSummarySchema(true), 5_000));
        properties.put("ask_user_choice_prompt", askUserChoicePromptSchema());
        return object(properties, List.of("group_id", "subject_ids", "object_ids",
                "candidates", "ask_user_choice_prompt"));
    }

    private static Map<String, Object> askUserChoicePromptSchema() {
        Map<String, Object> optionProps = new LinkedHashMap<>();
        optionProps.put("id", string(1, 65_536));
        optionProps.put("label", string(1, 512));
        optionProps.put("description", string(1, 1024));
        Map<String, Object> optionSchema = object(optionProps, List.of("id", "label"));
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("question", string(1, 1024));
        properties.put("options", Map.of("type", "array", "items", optionSchema,
                "minItems", 2, "maxItems", 10));
        properties.put("default_option", string(1, 65_536));
        return object(properties, List.of("question", "options", "default_option"));
    }

    private static Map<String, Object> deferredEntrySchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("mapping_id", string(1, 65_536));
        properties.put("subject_id", string(0, 65_536));
        properties.put("predicate_id", string(0, 65_536));
        properties.put("object_id", string(0, 65_536));
        properties.put("reason", string(1, 128));
        properties.put("superseded_by", string(1, 65_536));
        return object(properties, List.of("mapping_id", "subject_id", "predicate_id",
                "object_id", "reason"));
    }

    private static Map<String, Object> blockedEntrySchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("mapping_id", string(1, 65_536));
        properties.put("subject_id", string(0, 65_536));
        properties.put("predicate_id", string(0, 65_536));
        properties.put("object_id", string(0, 65_536));
        properties.put("reasons", array(string(1, 128), 64));
        properties.put("findings", array(findingSchema(), 2_000));
        return object(properties, List.of("mapping_id", "subject_id", "predicate_id",
                "object_id", "reasons", "findings"));
    }

    private static Map<String, Object> findingSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("severity", Map.of("type", "string", "enum", List.of("error", "warning")));
        properties.put("code", Map.of("type", "string", "pattern", "^[a-z][a-z0-9_]{0,63}$"));
        properties.put("mapping_id", string(1, 65_536));
        properties.put("column", string(1, 128));
        properties.put("message", string(1, 1024));
        return object(properties, List.of("severity", "code", "message"));
    }

    private static Map<String, Object> array(Map<String, Object> items, int maximum) {
        return Map.of("type", "array", "items", items, "maxItems", maximum);
    }

    private static Map<String, Object> stringMap(int maximum) {
        return Map.of("type", "object", "maxProperties", maximum,
                "additionalProperties", string(0, 65_536));
    }

    private static Map<String, Object> path(String description) {
        return Map.of("type", "string", "minLength", 1, "maxLength", 4096,
                "description", description);
    }

    private static Map<String, Object> digest() {
        return Map.of("type", "string", "pattern", "^sha256:[0-9a-f]{64}$");
    }

    private static Map<String, Object> string(int minimum, int maximum) {
        return Map.of("type", "string", "minLength", minimum, "maxLength", maximum);
    }

    private static Map<String, Object> integer(long minimum, long maximum) {
        return Map.of("type", "integer", "minimum", minimum, "maximum", maximum);
    }

    private static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", new LinkedHashMap<>(properties));
        if (!required.isEmpty()) schema.put("required", List.copyOf(required));
        schema.put("additionalProperties", false);
        return ImmutableJson.map(schema);
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) throw new IllegalArgumentException("unknown mapping tool " + name);
    }
}
