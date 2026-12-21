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

/**
 * Strict input/output JSON Schemas for cross-framework merge simulation and
 * standalone OWL bridge module preview/compilation tools.
 */
public final class CrossFrameworkBridgeToolSchemas {

    public static final Set<String> NAMES = Set.of(
            "simulate_framework_merge",
            "preview_bridge_module",
            "compile_bridge_module");

    private CrossFrameworkBridgeToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return switch (name) {
            case "simulate_framework_merge" ->
                    "Simulate importing one or more external or workspace ontologies together with the "
                            + "active ontology in an isolated sandbox before mutating the workspace. Reports "
                            + "framework conflicts, shared IRIs, punning conflicts, property domain/range "
                            + "divergences, and optional isolated reasoner consistency/unsatisfiability deltas.";
            case "preview_bridge_module" ->
                    "Dry-run compilation of 1:1 SSSOM mappings and complex Manchester pattern-to-pattern "
                            + "alignments into a standalone OWL bridge module without writing files or "
                            + "mutating source ontologies. Reports generated axioms, skipped/review-flagged "
                            + "mappings, import layering status, and optional isolated reasoner validation.";
            case "compile_bridge_module" ->
                    "Compile 1:1 SSSOM mappings and complex Manchester pattern-to-pattern alignments "
                            + "into a standalone OWL bridge module file (atomic round-trip verified) "
                            + "without mutating source ontologies, optionally loading the compiled bridge "
                            + "into the Protégé workspace.";
            default -> throw new IllegalArgumentException("Unknown cross-framework bridge tool: " + name);
        };
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        List<String> required = List.of();
        switch (name) {
            case "simulate_framework_merge" -> {
                p.put("sources", arrayWithDesc(string(1, 4096), 16,
                        "Project-confined local ontology file paths to merge-simulate alongside the active ontology. Requires a loaded project policy with project_root; when no policy is loaded, load ontologies into Protégé and use loaded_ontologies instead."));
                p.put("loaded_ontologies", arrayWithDesc(string(1, 2048), 16,
                        "Already-loaded ontology IRIs or labels in the active Protégé workspace to include in the isolated merge simulation (does not require a project policy)."));
                p.put("with_reasoner", bool(
                        "Run an isolated reasoner consistency and delta-unsatisfiability check on the merged closure (default true)."));
                p.put("timeout_ms", integerWithDesc(100, 300_000,
                        "Reasoner check budget in milliseconds (default 60000)."));
                p.put("policy_path", stringWithDesc(1, 4096,
                        "Optional project policy path for project-root confinement."));
            }
            case "preview_bridge_module" -> addBridgeInputs(p, false);
            case "compile_bridge_module" -> {
                addBridgeInputs(p, true);
                required = List.of("bridge_ontology_iri", "output");
            }
            default -> throw new IllegalArgumentException("Unknown cross-framework bridge tool: " + name);
        }
        return object(p, required);
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        switch (name) {
            case "simulate_framework_merge" -> {
                p.put("simulated_sources", array(string(1, 4096), 64));
                p.put("merged_ontology_count", integer(0, 10000));
                p.put("framework_conflicts", frameworkConflictsSchema());
                p.put("shared_iris", array(sharedIriSchema(), 500));
                p.put("shared_iri_count", integer(0, 100000));
                p.put("punning_conflicts", array(punningConflictSchema(), 500));
                p.put("domain_range_divergences", array(domainRangeDivergenceSchema(), 500));
                p.put("reasoning", mergeReasoningSchema());
                p.put("review_required", boolType());
            }
            case "preview_bridge_module" -> addBridgeOutputs(p, false);
            case "compile_bridge_module" -> addBridgeOutputs(p, true);
            default -> throw new IllegalArgumentException("Unknown cross-framework bridge tool: " + name);
        }
        return object(p, List.of());
    }

    private static void addBridgeInputs(Map<String, Object> p, boolean isCompile) {
        p.put("bridge_ontology_iri", stringWithDesc(1, 2048,
                "IRI of the standalone bridge ontology module (required for compile_bridge_module)."));
        p.put("bridge_version_iri", stringWithDesc(1, 2048,
                "Optional owl:versionIRI for the bridge ontology."));
        p.put("import_iris", arrayWithDesc(string(1, 2048), 64,
                "Ontology IRIs to declare as owl:imports in the generated bridge ontology."));
        p.put("context_ontologies", arrayWithDesc(string(1, 4096), 16,
                "Additional loaded ontology IRIs or project-confined file paths included as background context when validating the bridge."));
        p.put("use_sssom_store", bool(
                "Load 1:1 mappings from the project's configured SSSOM mapping store (default false)."));
        p.put("mappings", arrayWithDesc(mappingInputSchema(), 5000,
                "Inline 1:1 entity mapping records to compile into bridge axioms."));
        p.put("alignments", arrayWithDesc(complexAlignmentSchema(), 1000,
                "Inline complex alignment axioms (e.g., class expression equivalences, subsumptions, or property chains) to include in the bridge."));
        p.put("exact_match_axiom", boundedEnum(List.of("equivalent", "subclass", "annotation_only"),
                "How to compile skos:exactMatch: equivalent (default), subclass, or annotation_only."));
        p.put("with_reasoner", bool(
                "Validate the compiled bridge in an isolated combined closure using the configured reasoner (default true)."));
        p.put("timeout_ms", integerWithDesc(100, 300_000,
                "Validation reasoner budget in milliseconds (default 30000)."));
        p.put("policy_path", stringWithDesc(1, 4096,
                "Optional project policy path for SSSOM store and file confinement."));
        if (isCompile) {
            p.put("output", stringWithDesc(1, 4096,
                    "Project-relative destination file path for the compiled bridge ontology."));
            p.put("format", boundedEnum(
                    List.of("rdf_xml", "turtle", "owl_xml", "manchester", "functional", "obo"),
                    "Optional serialization format (inferred from 'output' extension if omitted)."));
            p.put("overwrite", bool("Overwrite an existing output file (default false)."));
            p.put("load_into_workspace", bool(
                    "Load the compiled bridge ontology into the live Protégé workspace without switching active ontology (default false)."));
            p.put("confirm", bool("Required confirmation flag (confirm=true) to write the bridge ontology file."));
        }
    }

    private static void addBridgeOutputs(Map<String, Object> p, boolean isCompile) {
        p.put("bridge_ontology_iri", string(1, 4096));
        p.put("bridge_version_iri", nullableString(0, 4096));
        p.put("imports", array(string(1, 4096), 64));
        p.put("import_layering_ok", boolType());
        p.put("import_layering_issues", array(string(1, 2048), 200));
        p.put("axiom_count", integer(0, 1000000));
        p.put("compiled_axioms", array(compiledAxiomSchema(), 5000));
        p.put("compiled_axioms_truncated", integer(0, 1000000));
        p.put("skipped_mappings", array(mappingIssueSchema(), 5000));
        p.put("skipped_mappings_truncated", integer(0, 1000000));
        p.put("review_flagged_mappings", array(mappingIssueSchema(), 5000));
        p.put("review_flagged_mappings_truncated", integer(0, 1000000));
        p.put("validation", bridgeValidationSchema());
        p.put("review_required", boolType());
        if (isCompile) {
            p.put("output_path", string(1, 4096));
            p.put("format", string(1, 64));
            p.put("sha256", string(1, 128));
            p.put("bytes", Map.of("type", "integer", "minimum", 0));
            p.put("round_trip_class", string(1, 64));
            p.put("loaded_into_workspace", boolType());
        }
    }

    private static Map<String, Object> mappingInputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("subject_id", string(1, 2048));
        props.put("predicate_id", string(1, 2048));
        props.put("object_id", string(1, 2048));
        props.put("mapping_justification", string(0, 2048));
        props.put("confidence", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
        props.put("comment", string(0, 4096));
        return object(props, List.of("subject_id", "predicate_id", "object_id"));
    }

    private static Map<String, Object> complexAlignmentSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("kind", boundedEnum(
                List.of("sub_class_of", "equivalent_to", "disjoint_with",
                        "sub_property_of", "equivalent_property", "inverse_of", "property_chain"),
                "OWL alignment axiom kind."));
        props.put("lhs", string(1, 8192));
        props.put("rhs", string(1, 8192));
        props.put("comment", string(0, 4096));
        props.put("source", string(0, 2048));
        return object(props, List.of("kind", "lhs", "rhs"));
    }

    private static Map<String, Object> frameworkConflictsSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("frameworks_detected", array(string(1, 2048), 200));
        props.put("upper_frameworks_detected", array(string(1, 2048), 200));
        props.put("auxiliary_standards_detected", array(string(1, 2048), 200));
        props.put("cross_framework_hazards", array(object(Map.of(
                "kind", string(1, 128),
                "review_required", boolType(),
                "frameworks", array(string(1, 2048), 100),
                "subjects", array(string(1, 4096), 200)), List.of()), 500));
        props.put("label_collisions", array(object(Map.of(
                "label", string(0, 2048),
                "iris", array(string(1, 4096), 100)), List.of()), 500));
        props.put("clean", boolType());
        return object(props, List.of());
    }

    private static Map<String, Object> sharedIriSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("iri", string(1, 4096));
        props.put("active_types", array(string(1, 64), 16));
        props.put("incoming_types", array(string(1, 64), 16));
        props.put("punning_conflict", boolType());
        return object(props, List.of());
    }

    private static Map<String, Object> punningConflictSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("iri", string(1, 4096));
        props.put("active_types", array(string(1, 64), 16));
        props.put("incoming_types", array(string(1, 64), 16));
        return object(props, List.of());
    }

    private static Map<String, Object> domainRangeDivergenceSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("property_iri", string(1, 4096));
        props.put("domain_divergent", boolType());
        props.put("range_divergent", boolType());
        props.put("active_domains", array(string(0, 8192), 64));
        props.put("incoming_domains", array(string(0, 8192), 64));
        props.put("active_ranges", array(string(0, 8192), 64));
        props.put("incoming_ranges", array(string(0, 8192), 64));
        return object(props, List.of());
    }

    private static Map<String, Object> mergeReasoningSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("checked", boolType());
        props.put("baseline_consistent", boolType());
        props.put("merged_consistent", boolType());
        props.put("baseline_unsatisfiable_count", integer(0, 1_000_000));
        props.put("merged_unsatisfiable_count", integer(0, 1_000_000));
        props.put("new_unsatisfiable_classes", array(string(1, 4096), 50));
        return object(props, List.of());
    }

    private static Map<String, Object> compiledAxiomSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("origin", string(1, 64));
        props.put("axiom_type", string(1, 128));
        props.put("manchester", string(0, 65536));
        return object(props, List.of());
    }

    private static Map<String, Object> mappingIssueSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("subject_id", string(0, 4096));
        props.put("predicate_id", string(0, 2048));
        props.put("object_id", string(0, 4096));
        props.put("reason", string(0, 4096));
        return object(props, List.of());
    }

    private static Map<String, Object> bridgeValidationSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("checked", boolType());
        props.put("consistent", boolType());
        props.put("unsatisfiable_classes", array(string(1, 4096), 50));
        return object(props, List.of());
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown cross-framework bridge tool: " + name);
        }
    }
}
