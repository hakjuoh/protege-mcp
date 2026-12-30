package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.arrayWithDesc;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.array;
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

/** Strict input/output JSON Schemas for isolated missing-inference abduction diagnostics. */
public final class MissingInferenceToolSchemas {

    public static final Set<String> NAMES = Set.of("diagnose_missing_inference");

    private MissingInferenceToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return "Run isolated what-if abduction and counter-model checks against the configured "
                + "reasoner when an expected axiom is not entailed. Reports whether a "
                + "counter-model exists, static structural gaps, and bounded minimal candidate "
                + "axiom repairs tested in isolated ontology copies without mutating the workspace.";
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("axiom_type", boundedEnum(
                List.of("subclass_of", "equivalent_classes", "disjoint_classes",
                        "class_assertion", "object_property_assertion", "data_property_assertion"),
                "Structured axiom type to diagnose."));
        p.put("sub", stringWithDesc(1, 4096, "Subject class expression for subclass_of."));
        p.put("super", stringWithDesc(1, 4096, "Superclass expression for subclass_of."));
        p.put("classes", arrayWithDesc(string(1, 4096), 64,
                "Class expressions for equivalent_classes or disjoint_classes target axioms."));
        p.put("class", stringWithDesc(1, 4096, "Class expression for class_assertion."));
        p.put("individual", stringWithDesc(1, 2048, "Individual IRI/name for class_assertion."));
        p.put("property", stringWithDesc(1, 2048, "Property IRI/name for property assertions."));
        p.put("subject", stringWithDesc(1, 2048, "Subject individual IRI/name."));
        p.put("object", stringWithDesc(1, 2048, "Object individual IRI/name."));
        p.put("value", stringWithDesc(0, 4096, "Literal value for data_property_assertion."));
        p.put("datatype", stringWithDesc(1, 2048, "Optional datatype IRI/name."));
        p.put("lang", stringWithDesc(1, 64, "Optional BCP-47 language tag."));
        p.put("max_candidates", integerWithDesc(1, 15,
                "Maximum candidate repairs to test in isolated reasoners (default 6, max 15)."));
        p.put("timeout_ms", integerWithDesc(100, 300_000,
                "Isolated abduction budget in milliseconds (default 60000)."));
        return object(p, List.of("axiom_type"));
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("target_axiom", string(0, 65536));
        p.put("target_axiom_type", string(1, 128));
        p.put("entailed", boolType());
        p.put("baseline_consistent", boolType());
        p.put("counter_model_exists", boolType());
        p.put("counter_model_witness", counterModelWitnessSchema());
        p.put("static_diagnosis", staticDiagnosisSchema());
        p.put("abduction_candidates", array(abductionCandidateSchema(), 32));
        p.put("tested_candidates", integer(0, 100));
        p.put("truncated", boolType());
        p.put("timed_out", boolType());
        p.put("review_required", boolType());
        return object(p, List.of());
    }

    private static Map<String, Object> counterModelWitnessSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("witness_kind", string(1, 64));
        props.put("failing_direction", string(1, 32));
        props.put("individual", string(1, 4096));
        props.put("witness_condition", string(0, 65536));
        props.put("negated_target", string(0, 65536));
        props.put("entailed_types", array(string(1, 4096), 50));
        return object(props, List.of("witness_kind", "entailed_types"));
    }

    private static Map<String, Object> staticDiagnosisSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("diagnosed", boolType());
        props.put("review_required", boolType());
        props.put("target_axiom_type", string(1, 128));
        props.put("nearest_common_ancestors", array(string(1, 4096), 200));
        props.put("nearest_common_ancestors_truncated", boolType());
        props.put("lacks_equivalent_definition", boolType());
        props.put("owa_blockers", array(object(Map.of(
                "construct", string(1, 128),
                "manchester", string(0, 65536),
                "owa_effect", string(1, 128)), List.of()), 100));
        props.put("owa_blockers_truncated", boolType());
        props.put("missing_conjuncts", array(object(Map.of(
                "manchester", string(0, 65536),
                "semi_formal", nullableString(0, 65536)), List.of()), 100));
        props.put("missing_conjuncts_truncated", boolType());
        props.put("property_gaps", array(object(Map.of(
                "property", string(1, 4096),
                "gap", string(1, 128)), List.of()), 100));
        props.put("property_gaps_truncated", boolType());
        props.put("missing_superclass_conditions", array(string(0, 65536), 100));
        props.put("missing_superclass_conditions_truncated", boolType());
        return object(props, List.of());
    }

    private static Map<String, Object> abductionCandidateSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("kind", string(1, 64));
        props.put("added_axioms", array(string(0, 65536), 32));
        props.put("axiom_count", integer(0, 32));
        props.put("achieves_entailment", boolType());
        props.put("preserves_consistency", boolType());
        props.put("new_unsatisfiable_classes", array(string(1, 4096), 50));
        props.put("additional_inferred_superclasses_count", integer(0, 100000));
        return object(props, List.of("kind", "added_axioms", "axiom_count",
                "achieves_entailment", "preserves_consistency"));
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown missing-inference diagnostic tool: " + name);
        }
    }
}
