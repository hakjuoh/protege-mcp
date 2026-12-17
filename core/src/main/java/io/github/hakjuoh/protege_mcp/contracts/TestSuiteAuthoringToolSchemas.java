package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.arrayWithDesc;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.array;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.bool;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boolType;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boundedEnum;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integer;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integerWithDesc;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.nullableString;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.object;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.string;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.stringWithDesc;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict input/output JSON Schemas for ABox fixture scaffolding and verification suite authoring. */
public final class TestSuiteAuthoringToolSchemas {

    public static final Set<String> NAMES = Set.of(
            "scaffold_abox_fixture",
            "add_test_suite",
            "add_conflict_suite");

    private TestSuiteAuthoringToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return switch (name) {
            case "scaffold_abox_fixture" ->
                    "Scaffold a project-confined ABox fixture ontology from typed individual specifications, "
                            + "validating TBox term references, optionally enforcing AllDifferent (non-UNA), "
                            + "running isolated reasoner/SHACL checks, and atomically writing a round-trip "
                            + "verified RDF/OWL file when dry_run=false and confirm=true.";
            case "add_test_suite" ->
                    "Register a positive validation.test_suites entry in .protege-mcp/project.yaml, "
                            + "validating the patched policy against schema rules, optionally running an "
                            + "isolated HermiT/SHACL/CQ dry-run check, and atomically updating project.yaml "
                            + "when dry_run=false and confirm=true.";
            case "add_conflict_suite" ->
                    "Register a negative validation.conflict_suites entry in .protege-mcp/project.yaml, "
                            + "validating the patched policy, optionally verifying that the invalid fixture "
                            + "triggers the expected reasoner inconsistency or SHACL violation, and atomically "
                            + "updating project.yaml when dry_run=false and confirm=true.";
            default -> throw new IllegalArgumentException("Unknown suite authoring tool: " + name);
        };
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        return switch (name) {
            case "scaffold_abox_fixture" -> scaffoldInput();
            case "add_test_suite" -> addTestSuiteInput();
            case "add_conflict_suite" -> addConflictSuiteInput();
            default -> throw new IllegalArgumentException("Unknown suite authoring tool: " + name);
        };
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        return switch (name) {
            case "scaffold_abox_fixture" -> scaffoldOutput();
            case "add_test_suite", "add_conflict_suite" -> suiteRegistrationOutput();
            default -> throw new IllegalArgumentException("Unknown suite authoring tool: " + name);
        };
    }

    private static Map<String, Object> scaffoldInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("individuals", arrayWithDesc(individualInputSchema(), 200,
                "Individuals to scaffold with their asserted types, property assertions, and annotations."));
        p.put("extra_assertions", arrayWithDesc(extraAssertionSchema(), 200,
                "Additional ABox assertions (object/data property assertions or negative assertions) linking scaffolded individuals."));
        p.put("ontology_iri", stringWithDesc(1, 2048,
                "Optional ontology IRI for the generated ABox fixture."));
        p.put("imports_active", bool(
                "Add owl:imports pointing to the active ontology IRI (default true)."));
        p.put("all_different", bool(
                "Add owl:AllDifferent across all scaffolded individuals (default true)."));
        p.put("allow_undeclared", bool(
                "Allow referencing TBox classes/properties not yet declared in the active closure (default false)."));
        p.put("format", boundedEnum(
                List.of("turtle", "rdf_xml", "owl_xml", "manchester", "functional"),
                "Serialization format for the ABox fixture (default turtle)."));
        p.put("shacl_paths", arrayWithDesc(string(1, 4096), 32,
                "Optional project-relative SHACL shape file paths to validate the scaffolded fixture against."));
        p.put("output", stringWithDesc(1, 4096,
                "Project-confined output file path (required when dry_run=false)."));
        p.put("dry_run", bool(
                "When true (default), return serialized preview and isolated check results without writing."));
        p.put("overwrite", bool("Allow overwriting an existing fixture file (default false)."));
        p.put("confirm", bool("Must be true when dry_run=false to write the fixture file."));
        p.put("policy_path", stringWithDesc(1, 4096,
                "Optional project policy path for project-root confinement."));
        p.put("timeout_ms", integerWithDesc(100, 300_000,
                "Isolated reasoner/SHACL check budget in milliseconds (default 30000)."));
        return object(p, List.of("individuals"));
    }

    private static Map<String, Object> addTestSuiteInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", stringWithDesc(1, 64, "Unique test suite identifier (^[A-Za-z0-9._-]+$)."));
        p.put("data_paths", arrayWithDesc(string(1, 4096), 64,
                "Project-relative paths or glob patterns to positive ABox fixture files."));
        p.put("domain", stringWithDesc(1, 256, "Optional domain grouping label."));
        p.put("description", stringWithDesc(1, 2048, "Optional suite description."));
        p.put("shacl_paths", arrayWithDesc(string(1, 4096), 32,
                "Optional project-relative SHACL shape file paths evaluated against this test suite."));
        p.put("cq_convention", boundedEnum(
                List.of("robot-sparql-dir", "sidecar-manifest", "ontology-annotations"),
                "Optional CQ store convention for suite-scoped CQs."));
        p.put("cq_path", stringWithDesc(1, 4096, "Optional relative path to suite CQs."));
        p.put("tier", boundedEnum(List.of("release", "provisional"),
                "Gate severity tier (default release)."));
        p.put("graph_mode", boundedEnum(List.of("auto", "asserted", "entailed", "both"),
                "Graph evaluation mode (default auto)."));
        p.put("private_data", bool("Whether fixture data is private (default true)."));
        p.put("overwrite", bool("Replace an existing suite with the same id (default false)."));
        p.put("verify", bool("Run an isolated dry-run verification of the suite before saving (default true)."));
        p.put("require_passing", bool("Refuse writing if verify=true and the suite fails (default true)."));
        p.put("dry_run", bool("When true (default), validate and verify without writing project.yaml."));
        p.put("confirm", bool("Must be true when dry_run=false to write project.yaml."));
        p.put("policy_path", stringWithDesc(1, 4096, "Optional explicit project policy path."));
        p.put("timeout_ms", integerWithDesc(100, 300_000,
                "Isolated suite verification budget in milliseconds (default 30000)."));
        return object(p, List.of("id", "data_paths"));
    }

    private static Map<String, Object> addConflictSuiteInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", stringWithDesc(1, 64, "Unique conflict suite identifier (^[A-Za-z0-9._-]+$)."));
        p.put("path", stringWithDesc(1, 4096, "Project-relative path to the negative ABox fixture."));
        p.put("expected_failure", boundedEnum(
                List.of("inconsistent", "shacl_violation", "either"),
                "Expected failure mode proving the negative fixture is rejected."));
        p.put("description", stringWithDesc(1, 2048, "Optional conflict suite description."));
        p.put("shacl_paths", arrayWithDesc(string(1, 4096), 32,
                "Optional project-relative SHACL shape file paths evaluated when expected_failure involves shacl_violation."));
        p.put("tier", boundedEnum(List.of("release", "provisional"),
                "Gate severity tier (default release)."));
        p.put("private_data", bool("Whether fixture data is private (default true)."));
        p.put("overwrite", bool("Replace an existing suite with the same id (default false)."));
        p.put("verify", bool("Run an isolated dry-run verification of the conflict suite before saving (default true)."));
        p.put("require_passing", bool("Refuse writing if verify=true and the bad fixture is accepted (default true)."));
        p.put("dry_run", bool("When true (default), validate and verify without writing project.yaml."));
        p.put("confirm", bool("Must be true when dry_run=false to write project.yaml."));
        p.put("policy_path", stringWithDesc(1, 4096, "Optional explicit project policy path."));
        p.put("timeout_ms", integerWithDesc(100, 300_000,
                "Isolated conflict verification budget in milliseconds (default 30000)."));
        return object(p, List.of("id", "path", "expected_failure"));
    }

    private static Map<String, Object> individualInputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", string(1, 2048));
        props.put("types", array(string(1, 2048), 32));
        props.put("label", string(1, 2048));
        props.put("annotations", array(propValueInputSchema(), 64));
        props.put("object_properties", array(propValueInputSchema(), 128));
        props.put("data_properties", array(propValueInputSchema(), 128));
        return object(props, List.of("id"));
    }

    private static Map<String, Object> propValueInputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("property", string(1, 2048));
        props.put("value", string(0, 4096));
        props.put("datatype", string(1, 2048));
        props.put("lang", string(1, 64));
        return object(props, List.of("property", "value"));
    }

    private static Map<String, Object> extraAssertionSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("kind", boundedEnum(
                List.of("negative_object_property_assertion", "negative_data_property_assertion",
                        "same_individual", "different_individuals"),
                "Assertion kind."));
        props.put("property", string(1, 2048));
        props.put("subject", string(1, 2048));
        props.put("object", string(1, 2048));
        props.put("value", string(0, 4096));
        props.put("datatype", string(1, 2048));
        props.put("lang", string(1, 64));
        props.put("individuals", array(string(1, 2048), 100));
        return object(props, List.of("kind"));
    }

    private static Map<String, Object> scaffoldOutput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("ontology_iri", string(1, 4096));
        p.put("format", string(1, 64));
        p.put("individual_count", integer(0, 10_000));
        p.put("axiom_count", integer(0, 1_000_000));
        p.put("all_different_applied", boolType());
        p.put("unresolved_references", array(string(1, 2048), 500));
        p.put("serialized_preview", string(0, 32_768));
        p.put("preview_truncated", boolType());
        p.put("round_trip_class", string(1, 64));
        p.put("sha256", string(1, 128));
        p.put("bytes", integer(0, 100_000_000));
        p.put("checks", checksOutputSchema());
        p.put("written", boolType());
        p.put("output_path", nullableString(0, 4096));
        p.put("review_required", boolType());
        return object(p, List.of(
                "ontology_iri", "format", "individual_count", "axiom_count",
                "all_different_applied", "unresolved_references", "serialized_preview",
                "preview_truncated", "round_trip_class", "sha256", "bytes",
                "checks", "written", "review_required"));
    }

    private static Map<String, Object> checksOutputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("checked", boolType());
        props.put("consistent", boolType());
        props.put("unsatisfiable_class_count", integer(0, 100_000));
        props.put("shacl_checked", boolType());
        props.put("shacl_conforms", boolType());
        props.put("shacl_violation_count", integer(0, 100_000));
        return object(props, List.of("checked", "shacl_checked"));
    }

    private static Map<String, Object> suiteRegistrationOutput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("suite_id", string(1, 64));
        p.put("suite_kind", string(1, 32));
        p.put("policy_path", string(1, 4096));
        p.put("policy_valid", boolType());
        p.put("policy_digest", nullableString(0, 128));
        p.put("written", boolType());
        p.put("dry_run", boolType());
        p.put("verified", boolType());
        p.put("verification_passed", boolType());
        p.put("verification_verdict", string(1, 32));
        p.put("verification_details", verificationDetailsSchema());
        p.put("review_required", boolType());
        return object(p, List.of(
                "suite_id", "suite_kind", "policy_path", "policy_valid",
                "written", "dry_run", "verified", "review_required"));
    }

    private static Map<String, Object> verificationDetailsSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("status", nullableString(0, 64));
        props.put("passed", boolType());
        props.put("verdict", nullableString(0, 64));
        props.put("detected_by", nullableString(0, 64));
        props.put("shacl_violation_count", integer(0, 100_000));
        props.put("violation_count", integer(0, 100_000));
        props.put("rule_id", nullableString(0, 128));
        props.put("finding_code", nullableString(0, 128));
        return object(props, List.of());
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown suite authoring tool: " + name);
        }
    }
}
