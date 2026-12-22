package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.array;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.arrayWithDesc;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.bool;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integer;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integerWithDesc;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.object;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.string;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict input/output JSON Schemas for dedicated modeling-quality smell auditing. */
public final class ModelingQualityToolSchemas {

    public static final Set<String> NAMES = Set.of("audit_modeling_quality");

    private ModelingQualityToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return "Audit the active ontology for 28 ontology-agnostic modeling quality smells, including "
                + "definition-vs-OWL gaps (unformalized_definition_mention), circular definitions "
                + "(circular_definition), near-duplicate concepts (near_duplicate_concepts), redundant "
                + "subclass/restriction axioms (redundant_subclass_axiom, "
                + "redundant_restriction_or_equivalence), sibling pattern asymmetry "
                + "(sibling_pattern_asymmetry), missing sibling disjointness "
                + "(missing_sibling_disjointness), asymmetric inverse properties "
                + "(asymmetric_inverse_property), universal-without-existential restrictions, "
                + "vacuous axioms, unused properties, top-property attachments, and annotation or "
                + "metadata consistency issues. Returns summary counts first followed by per-check "
                + "structured evidence for review.";
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("checks", arrayWithDesc(string(1, 128), 64,
                "Optional subset of modeling quality smell check IDs to run (default: all 28 checks). "
                        + "Examples: unformalized_definition_mention, circular_definition, "
                        + "near_duplicate_concepts, redundant_subclass_axiom, "
                        + "redundant_restriction_or_equivalence, sibling_pattern_asymmetry, "
                        + "missing_sibling_disjointness, asymmetric_inverse_property, "
                        + "universal_without_existential, vacuous_axiom, unused_property, "
                        + "top_property_attachment."));
        p.put("include_imports", bool(
                "Audit the full imports closure instead of the active ontology alone (default false)."));
        p.put("with_reasoner", bool(
                "Use the already-classified reasoner for reasoner-enhanced smell checks (default false)."));
        p.put("limit", integerWithDesc(0, 10_000,
                "Maximum sample examples returned per check (default 25; 0 returns counts only)."));
        p.put("timeout_ms", integerWithDesc(1, 3_600_000,
                "Time budget in ms before the call returns a timeout error (default 60000)."));
        return object(p, List.of());
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("scope", string(1, 32));
        p.put("checks_run", integer(0, 100));
        p.put("findings_count", integer(0, 100));
        p.put("total_issues", integer(0, 10_000_000));
        p.put("summary", Map.of(
                "type", "object",
                "additionalProperties", integer(0, 10_000_000)));
        p.put("checks", array(smellFindingSchema(), 100));
        p.put(io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.FIELD,
                io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.outputSchema());
        return object(p, List.of(
                "scope", "checks_run", "findings_count", "total_issues", "summary", "checks"));
    }

    private static Map<String, Object> smellFindingSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", string(1, 128));
        props.put("severity", string(1, 32));
        props.put("count", integer(0, 10_000_000));
        props.put("review_required", JsonSchemaBuilders.boolType());
        props.put("truncated", JsonSchemaBuilders.boolType());
        props.put("examples", array(Map.of("type", "object", "additionalProperties", jsonValue(3)), 10_000));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of("id", "severity", "count"));
        schema.put("additionalProperties", jsonValue(3));
        return schema;
    }

    private static Map<String, Object> jsonValue(int depth) {
        java.util.List<Map<String, Object>> variants = new java.util.ArrayList<>();
        variants.add(Map.of("type", "string"));
        variants.add(Map.of("type", "integer"));
        variants.add(Map.of("type", "number"));
        variants.add(Map.of("type", "boolean"));
        variants.add(Map.of("type", "null"));
        if (depth > 0) {
            Map<String, Object> nested = jsonValue(depth - 1);
            variants.add(Map.of("type", "object", "additionalProperties", nested));
            variants.add(Map.of("type", "array", "items", nested));
        }
        return Map.of("anyOf", List.copyOf(variants));
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown modeling quality tool: " + name);
        }
    }
}
