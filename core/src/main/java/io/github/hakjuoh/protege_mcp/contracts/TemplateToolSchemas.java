package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integerWithDesc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict input/output JSON Schemas shared by the ontology template tools. */
public final class TemplateToolSchemas {

    public static final Set<String> NAMES = Set.of(
            "inspect_ontology_template", "compile_ontology_template", "preview_ontology_template");

    private TemplateToolSchemas() {
    }

    public static Map<String, Object> input(String name, boolean policyPath) {
        requireName(name);
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();

        properties.put("source", path("Project-confined ontology template source file (TSV, CSV, or OTTR)."));
        required.add("source");

        properties.put("format", boundedEnum(List.of("auto", "robot", "robot-1.9", "ottr", "ottr-1.0"),
                "Template format profile (default auto)."));

        if (policyPath) {
            properties.put("policy_path", path("Optional explicit project policy path."));
        }

        switch (name) {
            case "inspect_ontology_template" -> {
                // No extra required fields
            }
            case "compile_ontology_template" -> {
                properties.put("dry_run", Map.of("type", "boolean",
                        "description", "When true (default), return compiled plan without writing plan artifact."));
                properties.put("output", path("Optional project-confined path to write compiled plan artifact."));
                properties.put("limit", integerWithDesc(1, 10_000,
                        "Maximum number of compiled operations to return inline (default 10000)."));
            }
            case "preview_ontology_template" -> {
                properties.put("strict", Map.of("type", "boolean",
                        "description", "When true, fail if entities are minted without declaration."));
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

        properties.put("source", path("Template source path."));
        properties.put("format", string(1, 64));
        properties.put("template_digest", digest());
        required.addAll(List.of("source", "format", "template_digest"));

        switch (name) {
            case "inspect_ontology_template" -> {
                properties.put("valid", Map.of("type", "boolean"));
                properties.put("row_count", integer(0, 1_000_000));
                properties.put("column_count", integer(0, 1000));
                properties.put("columns", array(columnSchema(), 1000));
                properties.put("entity_count", integer(0, 1_000_000));
                properties.put("prefix_map", stringMap(4096));
                properties.put("diagnostics", array(diagnosticSchema(), 1000));
                properties.put("diagnostics_truncated", Map.of("type", "boolean"));
                required.addAll(List.of("valid", "row_count", "column_count", "columns"));
            }
            case "compile_ontology_template" -> {
                properties.put("compiled", Map.of("type", "boolean"));
                properties.put("compiler_version", string(1, 64));
                properties.put("plan_fingerprint", digest());
                properties.put("row_count", integer(0, 1_000_000));
                properties.put("entity_count", integer(0, 1_000_000));
                properties.put("axiom_count", integer(0, 1_000_000));
                properties.put("operations", array(operationSchema(), 10_000));
                properties.put("operations_truncated", Map.of("type", "boolean"));
                properties.put("axiom_type_counts", Map.of("type", "object", "maxProperties", 64,
                        "additionalProperties", integer(0, 1_000_000)));
                properties.put("artifact_path", path("Written compiled plan artifact."));
                properties.put("diagnostics", array(diagnosticSchema(), 1000));
                properties.put("diagnostics_truncated", Map.of("type", "boolean"));
                required.addAll(List.of("compiled", "compiler_version", "row_count", "entity_count", "axiom_count", "operations"));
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
                properties.put("compiler_version", string(1, 64));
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
            case "inspect_ontology_template" ->
                    "Inspect a project-confined ontology template source (ROBOT Template TSV/CSV or OTTR) "
                            + "without modifying the ontology. Returns parsed columns, directives, row counts, "
                            + "detected entities, prefix mappings, and source-located diagnostics.";
            case "compile_ontology_template" ->
                    "Compile a project-confined ontology template into a normalized deterministic change plan "
                            + "offline. Reports generated entities, axioms, normalized operations, and bounded "
                            + "source-located diagnostics; optionally writes a deterministic plan artifact.";
            case "preview_ontology_template" ->
                    "Preview compiling an ontology template into an immutable change set with isolated preflight "
                            + "checks (QC, reasoner, and impact gates). Returns a change_set_id for commit_change_set.";
            default -> throw new IllegalArgumentException("Unknown template tool " + name);
        };
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown template tool " + name);
        }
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
        properties.put("target", string(0, 4096));
        properties.put("value", string(0, 65536));
        properties.put("value_iri", string(0, 4096));
        properties.put("datatype", string(0, 4096));
        properties.put("lang", string(0, 64));
        properties.put("language", string(0, 64));
        properties.put("expression", string(0, 65536));
        properties.put("entity", string(0, 4096));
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
        // DOMAIN / RANGE directives emit the class/datatype expression under these keys.
        properties.put("domain", string(0, 65536));
        properties.put("range", string(0, 65536));
        // >A / >AT / >AL / >AI directives attach axiom annotations to the preceding column's operations.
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
        properties.put("policy_loaded", Map.of("type", "boolean"));
        properties.put("plugin_version", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("policy_digest", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("project_id", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("policy_path", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("project_root", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("resolved_assets", Map.of("anyOf", List.of(
                Map.of("type", "object", "maxProperties", 64, "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 4096), integer(0, 1_000_000), Map.of("type", "boolean"), array(string(0, 4096), 1000), Map.of("type", "null")))),
                Map.of("type", "null")
        )));
        properties.put("surface", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("rule_validation", Map.of("anyOf", List.of(
                Map.of("type", "object", "maxProperties", 64, "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 4096), integer(0, 1_000_000), Map.of("type", "boolean"), array(string(0, 4096), 1000), Map.of("type", "null")))),
                Map.of("type", "null")
        )));
        properties.put("import_lock_verification", Map.of("anyOf", List.of(
                Map.of("type", "object", "maxProperties", 64, "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 4096), integer(0, 1_000_000), Map.of("type", "boolean"), array(string(0, 4096), 1000), Map.of("type", "null")))),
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
        properties.put("plugin_version", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        properties.put("strict", Map.of("type", "boolean"));
        properties.put("snapshot_consistent", Map.of("type", "boolean"));
        properties.put("errors", Map.of("anyOf", List.of(
                integer(0, 1_000_000),
                array(Map.of("type", "object", "maxProperties", 64, "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 4096), integer(0, 1_000_000), Map.of("type", "boolean"), Map.of("type", "null")))), 1000)
        )));
        properties.put("warnings", integer(0, 1_000_000));
        properties.put("info", integer(0, 1_000_000));
        properties.put("artifacts", array(string(0, 4096), 100));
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
                "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 4096),
                        Map.of("type", "number"),
                        Map.of("type", "boolean"),
                        array(string(0, 4096), 1000),
                        array(nestedDetailObjectSchema(), 1000),
                        nestedDetailObjectSchema(),
                        Map.of("type", "null")
                )));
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
        properties.put("message", Map.of("anyOf", List.of(string(0, 4096), Map.of("type", "null"))));
        properties.put("rule_id", Map.of("anyOf", List.of(string(0, 128), Map.of("type", "null"))));
        return Map.of("type", "object", "properties", properties,
                "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 4096),
                        Map.of("type", "number"),
                        Map.of("type", "boolean"),
                        array(string(0, 4096), 1000),
                        nestedDetailObjectSchema(),
                        Map.of("type", "null")
                )));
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
                Map.of("type", "object", "maxProperties", 64, "additionalProperties", string(0, 4096)),
                Map.of("type", "null")
        )));
        properties.put("details", Map.of("anyOf", List.of(
                stageDetailsSchema(),
                Map.of("type", "object", "maxProperties", 128,
                        "additionalProperties", Map.of("anyOf", List.of(
                                string(0, 4096),
                                Map.of("type", "number"),
                                Map.of("type", "boolean"),
                                array(string(0, 4096), 1000),
                                array(nestedDetailObjectSchema(), 1000),
                                nestedDetailObjectSchema(),
                                Map.of("type", "null")
                        ))),
                Map.of("type", "null")
        )));
        return Map.of("type", "object", "properties", properties, "additionalProperties", false);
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
