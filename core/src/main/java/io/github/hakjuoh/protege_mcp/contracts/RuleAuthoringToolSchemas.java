package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.array;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.bool;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boolType;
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
 * Strict typed input/output JSON Schemas for atomic SWRL rule authoring and dry-run update tools.
 */
public final class RuleAuthoringToolSchemas {

    public static final String TOOL_UPDATE_RULE = "update_rule";

    public static final Set<String> NAMES = Set.of(TOOL_UPDATE_RULE);

    private RuleAuthoringToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return "Atomically update an existing SWRL rule's body/head and/or metadata "
                + "(rdfs:label via 'name', rdfs:comment via 'comment', swrla:isRuleEnabled via "
                + "'enabled', or full 'annotations') in a single undoable transaction. "
                + "Identify the target rule by 'index', 'label', or 'match_rule'. Omit 'rule' and "
                + "'body'/'head' to update only metadata (such as toggling enabled=true/false). "
                + "Pass dry_run=true to validate syntax, strict entity resolution, DL-safety, and "
                + "(when SWRLTab is installed) preview the isolated inference diff without mutating "
                + "the active ontology.";
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> atomSchema = structuredAtomInputSchema();
        Map<String, Object> annSchema = annotationInputSchema();

        Map<String, Object> p = new LinkedHashMap<>();
        p.put("index", integerWithDesc(0, 100_000,
                "Target rule index from list_rules (without include_imports)."));
        p.put("label", stringWithDesc(1, 1024,
                "Target rule rdfs:label to match. Combine with 'index' to verify both match."));
        p.put("match_rule", stringWithDesc(1, 32_768,
                "Exact existing SWRL rule text syntax to identify the target rule."));
        p.put("rule", stringWithDesc(1, 32_768,
                "Replacement SWRL rule in text syntax (alternative to structured 'body'/'head'). "
                        + "Omit along with 'body'/'head' to keep the existing atoms and update metadata only."));
        p.put("body", array(atomSchema, 256));
        p.put("head", array(atomSchema, 256));
        p.put("variable_namespace", stringWithDesc(1, 1024,
                "Namespace for ?name variables when replacing atoms (default urn:swrl:var#)."));
        p.put("name", stringWithDesc(1, 1024,
                "New rule name stored as rdfs:label (replaces any existing rdfs:label on the rule)."));
        p.put("comment", stringWithDesc(0, 16_384,
                "New rule comment stored as rdfs:comment (replaces any existing rdfs:comment on the rule)."));
        p.put("enabled", bool(
                "Set SWRLTab's swrla:isRuleEnabled flag (true/false) on the updated rule."));
        p.put("annotations", array(annSchema, 128));
        p.put("strict", bool(
                "When true, reject unrecognized IRIs or ambiguous display names instead of minting new entities (default false)."));
        p.put("dry_run", bool(
                "When true, do not mutate the active ontology; validate the updated rule and "
                        + "optionally preview its isolated inference delta via SWRLTab (default false)."));
        p.put("execute_preview", bool(
                "When dry_run=true and SWRLTab is installed, run isolated Drools evaluation to "
                        + "verify built-ins and preview the inference diff (default true)."));
        p.put("include_imports", bool(
                "Include imported ontologies when running dry_run execution preview (default true)."));
        p.put("limit", integerWithDesc(1, 1000,
                "Maximum preview axioms to return when dry_run=true (default 50)."));
        p.put("timeout_ms", integerWithDesc(100, 300_000,
                "Execution timeout in milliseconds for dry_run preview (default 120000)."));
        p.put("use_swrlapi_parser", bool(
                "Parse 'rule' text through SWRLTab's official SWRLParser (auto-enabled when 'rule' contains SQWRL collection operator '°')."));
        p.put("owl2rl_mode", Map.of(
                "type", "string",
                "enum", List.of("default", "all", "none", "tables", "rules"),
                "description", "OWL 2 RL rule engine mode for dry_run execution preview (default 'default')."));
        p.put("owl2rl_tables", array(stringWithDesc(1, 32,
                "OWL 2 RL rule tables when owl2rl_mode='tables' (RuleTable4..RuleTable9)."), 16));
        p.put("owl2rl_rules", array(stringWithDesc(1, 64,
                "OWL 2 RL rule names when owl2rl_mode='rules'."), 128));
        p.put("external_builtins_dir", stringWithDesc(1, 2048,
                "Optional local directory containing custom external SWRL built-in JAR libraries."));
        return object(p, List.of());
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> ruleSchema = ruleOutputSchema();
        Map<String, Object> entitySchema = entityOutputSchema();

        Map<String, Object> p = new LinkedHashMap<>();
        p.put("dry_run", boolType());
        p.put("updated", boolType());
        p.put("unchanged", boolType());
        p.put("previous_rule", ruleSchema);
        p.put("rule", ruleSchema);
        p.put("new_entities", array(entitySchema, 256));
        p.put("validation", ReasonerToolSchemas.output("validate_rules"));
        p.put("execution_preview", executionPreviewOutputSchema());
        p.put("message", string(0, 4096));
        return object(p, List.of("dry_run", "updated", "unchanged", "previous_rule", "rule", "message"));
    }

    private static Map<String, Object> ruleOutputSchema() {
        Map<String, Object> litArgProps = new LinkedHashMap<>();
        litArgProps.put("value", string(0, 32_768));
        litArgProps.put("datatype", string(1, 1024));
        litArgProps.put("lang", string(1, 64));
        Map<String, Object> builtinArgSchema = Map.of("anyOf", List.of(
                string(0, 32_768),
                object(litArgProps, List.of("value"))));

        Map<String, Object> atomProps = new LinkedHashMap<>();
        atomProps.put("type", string(1, 64));
        atomProps.put("predicate", string(0, 8192));
        atomProps.put("predicate_iri", string(1, 4096));
        atomProps.put("arg1", string(0, 8192));
        atomProps.put("arg2", string(0, 8192));
        atomProps.put("value", string(0, 32_768));
        atomProps.put("lang", string(1, 64));
        atomProps.put("datatype", string(1, 1024));
        atomProps.put("builtin", string(1, 4096));
        atomProps.put("args", array(builtinArgSchema, 64));
        atomProps.put("rendering", string(0, 16_384));
        Map<String, Object> atomSchema = object(atomProps, List.of("type"));

        Map<String, Object> annProps = new LinkedHashMap<>();
        annProps.put("property", string(0, 1024));
        annProps.put("property_iri", string(1, 4096));
        annProps.put("value", string(0, 32_768));
        annProps.put("value_iri", string(1, 4096));
        annProps.put("lang", string(1, 64));
        annProps.put("datatype", string(1, 1024));
        Map<String, Object> annSchema = object(annProps, List.of("property", "property_iri"));

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("index", integer(0, 1_000_000));
        r.put("body", array(atomSchema, 512));
        r.put("head", array(atomSchema, 512));
        r.put("variables", array(string(1, 4096), 512));
        r.put("name", string(0, 4096));
        r.put("comment", string(0, 32_768));
        r.put("enabled", boolType());
        r.put("is_sqwrl_query", boolType());
        r.put("annotations", array(annSchema, 256));
        r.put("rendering", string(0, 65_536));
        return object(r, List.of("body", "head", "variables", "enabled", "rendering"));
    }

    private static Map<String, Object> entityOutputSchema() {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("iri", string(1, 4096));
        e.put("display", string(0, 4096));
        e.put("type", string(1, 128));
        return object(e, List.of("iri", "display", "type"));
    }

    private static Map<String, Object> executionPreviewOutputSchema() {
        Map<String, Object> axiomProps = new LinkedHashMap<>();
        axiomProps.put("axiom_type", string(1, 128));
        axiomProps.put("rendering", string(0, 65_536));
        axiomProps.put("already_asserted", boolType());
        Map<String, Object> axiomSchema = object(axiomProps,
                List.of("axiom_type", "rendering", "already_asserted"));

        Map<String, Object> p = new LinkedHashMap<>();
        p.put("bridge_available", boolType());
        p.put("bridge", PluginBridgeToolSchemas.bridgeExecutionSchema());
        p.put("executed", boolType());
        p.put("engine_valid", boolType());
        p.put("engine_error", nullableString(0, 8192));
        p.put("total_inferred_count", integer(0, 1_000_000));
        p.put("draft_delta_count", integer(0, 1_000_000));
        p.put("injected_axiom_count", integer(0, 1_000_000));
        p.put("imported_rule_count", integer(0, 1_000_000));
        p.put("owl2rl_enabled_rule_count", integer(0, 10_000));
        p.put("owl2rl_total_rule_count", integer(0, 10_000));
        p.put("returned_count", integer(0, 1_000));
        p.put("truncated", boolType());
        p.put("draft_new_axioms", array(axiomSchema, 1_000));
        p.put("injected_axioms", array(axiomSchema, 1_000));
        p.put("elapsed_ms", integer(0, 3_600_000));
        p.put("message", string(0, 4096));
        return object(p, List.of("bridge_available", "executed", "message"));
    }

    private static Map<String, Object> structuredAtomInputSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", stringWithDesc(1, 64,
                "class | object_property | data_property | data_range | same_as | different_from | builtin"));
        p.put("predicate", stringWithDesc(1, 4096,
                "Predicate IRI, CURIE, label/name, or Manchester expression."));
        p.put("predicate_iri", stringWithDesc(1, 4096,
                "Full IRI of the predicate (preferred when present)."));
        p.put("range", stringWithDesc(1, 4096,
                "Alias for predicate on data_range atoms (e.g. \"xsd:integer[>= 18]\")."));
        p.put("arg1", stringWithDesc(1, 4096, "First argument (?variable or individual/literal)."));
        p.put("arg2", stringWithDesc(1, 4096, "Second argument (?variable, individual, or literal)."));
        p.put("value", stringWithDesc(0, 16_384, "Literal value for data_property/data_range atoms."));
        p.put("lang", stringWithDesc(1, 64, "Optional language tag for literal value."));
        p.put("datatype", stringWithDesc(1, 1024, "Optional datatype IRI/CURIE for literal value."));
        p.put("builtin", stringWithDesc(1, 1024, "Built-in IRI or CURIE (e.g. swrlb:greaterThan, temporal:before)."));
        Map<String, Object> anyArg = new LinkedHashMap<>();
        anyArg.put("description", "A ?variable, plain literal string, or {value, datatype|lang} object.");
        p.put("args", array(anyArg, 64));
        return object(p, List.of("type"));
    }

    private static Map<String, Object> annotationInputSchema() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("property", stringWithDesc(1, 1024, "Annotation property IRI, CURIE, or label."));
        p.put("value", stringWithDesc(0, 32_768, "Literal value of the annotation."));
        p.put("value_iri", stringWithDesc(1, 4096, "IRI value of the annotation (alternative to value)."));
        p.put("lang", nullableString(0, 64));
        p.put("datatype", nullableString(1, 1024));
        return object(p, List.of("property"));
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown rule authoring tool: " + name);
        }
    }
}
