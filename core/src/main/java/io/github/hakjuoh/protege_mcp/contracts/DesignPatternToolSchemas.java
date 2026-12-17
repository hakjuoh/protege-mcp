package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.arrayWithDesc;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.described;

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

/** Strict input/output JSON Schemas for multi-class ontology design pattern instantiation and extraction. */
public final class DesignPatternToolSchemas {

    public static final Set<String> NAMES = Set.of("instantiate_design_pattern");

    private DesignPatternToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return "Instantiate a parameterized multi-class ontology design pattern (ODP) into an "
                + "isolated ChangeSet preview (with reuse/similarity analysis, reasoner/QC gates, "
                + "and atomic commit via commit_change_set), or extract a reusable pattern "
                + "definition from seed entities in the active ontology (action='extract').";
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("action", boundedEnum(List.of("preview", "extract"),
                "Operation mode: 'preview' (default) compiles and previews a pattern ChangeSet; "
                        + "'extract' extracts a reusable pattern from seed_entities."));
        p.put("pattern", described(patternInputSchema(),
                "Inline reusable ontology design pattern definition (entities, axioms, parameters, and optional disjoint groups)."));
        p.put("pattern_path", stringWithDesc(1, 4096,
                "Project-confined YAML/JSON pattern file path (alternative to inline 'pattern')."));
        p.put("bindings", Map.of(
                "type", "object",
                "maxProperties", 64,
                "additionalProperties", string(0, 4096),
                "description", "Parameter values substituting {{param}} placeholders in the pattern."));
        p.put("ontology", stringWithDesc(1, 2048,
                "Optional target loaded ontology IRI/label to receive generated axioms."));
        p.put("strict", bool("When true, fail if referenced entities are not declared (default false)."));
        p.put("include_impact", boundedEnum(List.of("none", "asserted"),
                "Include syntactic change impact summary in preview (default asserted)."));
        p.put("gates", arrayWithDesc(string(1, 64), 64,
                "Optional preflight QC gates to run during preview (e.g., reasoner, profile, governance, structural)."));
        p.put("policy_path", stringWithDesc(1, 4096,
                "Optional project policy path for pattern_path confinement and preflight gates."));
        p.put("timeout_ms", integerWithDesc(1, 3_600_000,
                "Isolated preflight timeout in milliseconds."));
        p.put("ttl_seconds", integerWithDesc(1, 3600,
                "ChangeSet preview time-to-live in seconds (default 900)."));
        p.put("seed_entities", arrayWithDesc(string(1, 2048), 20,
                "For action='extract': seed entity IRIs, CURIEs, or labels whose local axiom neighborhood is extracted as a pattern."));
        p.put("depth", integerWithDesc(1, 2,
                "For action='extract': neighborhood depth around seed_entities (default 1, max 2)."));
        return object(p, List.of());
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("action", string(1, 32));
        p.put("pattern_id", string(1, 256));
        p.put("pattern_digest", string(1, 128));
        p.put("reused_entities", array(slotEntitySchema(), 200));
        p.put("minted_entities", array(slotEntitySchema(), 200));
        p.put("existing_similar_entities", array(similarEntitySchema(), 500));
        p.put("review_required", boolType());
        p.put("extracted_pattern", patternOutputSchema());

        // ChangeSet preview fields emitted by ChangeSetTools.previewPrepared(...)
        p.put("change_set_id", string(1, 128));
        p.put("base_revision", TemplateToolSchemas.revisionSchema());
        p.put("normalized_changes", integer(0, 10_000_000));
        p.put("include_impact", string(1, 64));
        p.put("operations", array(TemplateToolSchemas.operationSchema(), 100_000));
        p.put("summary", TemplateToolSchemas.summarySchema());
        p.put("preflight", TemplateToolSchemas.preflightSchema());
        p.put("committable_reasons", array(string(0, 1024), 1000));
        p.put("expires_at", string(1, 128));
        p.put("committable", boolType());
        p.put("satisfiability_checked", boolType());
        p.put("satisfiability_note", string(0, 4096));
        p.put("policy_loaded", boolType());
        p.put("policy_digest", nullableString(0, 128));
        p.put("preflight_contract_digest", nullableString(0, 128));
        p.put("snapshot_consistent", boolType());
        p.put("live_mutated", boolType());
        return object(p, List.of("action"));
    }

    private static Map<String, Object> patternInputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", string(1, 256));
        props.put("description", string(0, 4096));
        props.put("parameters", array(parameterDefSchema(), 64));
        props.put("entities", array(entitySlotInputSchema(), 100));
        props.put("axioms", array(axiomTemplateSchema(), 500));
        props.put("disjoint_groups", array(array(string(1, 2048), 64), 64));
        return object(props, List.of("entities"));
    }

    private static Map<String, Object> patternOutputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", string(1, 256));
        props.put("description", string(0, 4096));
        props.put("parameters", array(parameterDefSchema(), 64));
        props.put("entities", array(entitySlotInputSchema(), 100));
        props.put("axioms", array(axiomTemplateSchema(), 500));
        props.put("disjoint_groups", array(array(string(1, 2048), 64), 64));
        return object(props, List.of("id", "parameters", "entities", "axioms"));
    }

    private static Map<String, Object> parameterDefSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", string(1, 128));
        props.put("required", boolType());
        props.put("default_value", string(0, 4096));
        props.put("kind", string(1, 32));
        return object(props, List.of("name"));
    }

    private static Map<String, Object> entitySlotInputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("role", string(1, 128));
        props.put("type", string(1, 64));
        props.put("iri", string(1, 4096));
        props.put("local_name", string(1, 1024));
        props.put("label", string(1, 2048));
        props.put("reuse_if_exists", boolType());
        props.put("annotations", array(annotationTemplateSchema(), 64));
        return object(props, List.of("role"));
    }

    private static Map<String, Object> annotationTemplateSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("property", string(1, 2048));
        props.put("value", string(0, 32_768));
        props.put("lang", string(1, 64));
        props.put("datatype", string(1, 2048));
        return object(props, List.of("property", "value"));
    }

    private static Map<String, Object> axiomTemplateSchema() {
        return Map.of(
                "type", "object",
                "maxProperties", 32,
                "additionalProperties", Map.of("anyOf", List.of(
                        string(0, 32_768),
                        boolType(),
                        integer(0, 1_000_000),
                        array(string(0, 4096), 64))));
    }

    private static Map<String, Object> slotEntitySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("role", string(1, 128));
        props.put("iri", string(1, 4096));
        props.put("entity_type", string(1, 64));
        props.put("label", nullableString(0, 4096));
        return object(props, List.of("role", "iri", "entity_type"));
    }

    private static Map<String, Object> similarEntitySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("slot_role", string(1, 128));
        props.put("candidate_iri", string(1, 4096));
        props.put("candidate_entity_type", string(1, 64));
        props.put("candidate_label", nullableString(0, 4096));
        props.put("overlap_tokens", array(string(1, 128), 32));
        return object(props, List.of("slot_role", "candidate_iri", "candidate_entity_type", "overlap_tokens"));
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown design pattern tool: " + name);
        }
    }
}
