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
 * Strict typed input/output JSON Schemas for installed Protégé plugin discovery and optional
 * external plugin bridge tools (starting with the SWRLTab OSGi bridge).
 */
public final class PluginBridgeToolSchemas {

    public static final String TOOL_LIST_PLUGINS = "list_plugins";
    public static final String TOOL_RUN_SWRL_RULES = "run_swrl_rules";
    public static final String TOOL_RUN_SQWRL_QUERY = "run_sqwrl_query";
    public static final String TOOL_LIST_SWRL_BUILTINS = "list_swrl_builtins";

    public static final Set<String> NAMES = Set.of(
            TOOL_LIST_PLUGINS, TOOL_RUN_SWRL_RULES, TOOL_RUN_SQWRL_QUERY, TOOL_LIST_SWRL_BUILTINS);

    private static final List<String> BRIDGE_STATUSES = List.of(
            "available", "not_installed", "inactive", "incompatible", "osgi_unavailable");

    private PluginBridgeToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return switch (name) {
            case TOOL_LIST_PLUGINS ->
                    "Discover Protégé plugins and OSGi bundles installed in the running framework, "
                            + "along with probe status for every registered external plugin bridge "
                            + "(such as the SWRLTab bridge). Strictly read-only.";
            case TOOL_RUN_SWRL_RULES ->
                    "Execute SWRL rules (including swrlb: and extended built-ins) through an installed "
                            + "rule-engine plugin bridge (such as SWRLTab / Drools) over an isolated ontology "
                            + "snapshot. Defaults to read-only preview (apply=false), mirroring SWRLTab's "
                            + "'OWL+SWRL->Drools' + 'Run Drools' workflow without mutating the live ontology; "
                            + "pass draft_rules to trial-run candidate SWRL rules without adding them and "
                            + "inspect the pure inference delta, or set apply=true (without draft_rules) to "
                            + "commit newly inferred axioms through Protégé's undoable write path.";
            case TOOL_RUN_SQWRL_QUERY ->
                    "Execute a named or ad-hoc SQWRL query through an installed SQWRL-capable plugin "
                            + "bridge (such as SWRLTab / Drools) over an isolated ontology snapshot, returning "
                            + "structured typed columns and rows. Strictly read-only.";
            case TOOL_LIST_SWRL_BUILTINS ->
                    "List SWRL and SQWRL built-in predicates supported by the installed rule-engine "
                            + "plugin bridge (e.g. swrlb:, temporal:, sqwrl:, swrlm:, swrlx:, tbox:, abox:, "
                            + "rbox:, plus any external built-in libraries registered in SWRLTab). "
                            + "Strictly read-only.";
            default -> throw new IllegalArgumentException("Unknown plugin bridge tool: " + name);
        };
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        return switch (name) {
            case TOOL_LIST_PLUGINS -> listPluginsInput();
            case TOOL_RUN_SWRL_RULES -> runSwrlRulesInput();
            case TOOL_RUN_SQWRL_QUERY -> runSqwrlQueryInput();
            case TOOL_LIST_SWRL_BUILTINS -> listSwrlBuiltInsInput();
            default -> throw new IllegalArgumentException("Unknown plugin bridge tool: " + name);
        };
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        return switch (name) {
            case TOOL_LIST_PLUGINS -> listPluginsOutput();
            case TOOL_RUN_SWRL_RULES -> runSwrlRulesOutput();
            case TOOL_RUN_SQWRL_QUERY -> runSqwrlQueryOutput();
            case TOOL_LIST_SWRL_BUILTINS -> listSwrlBuiltInsOutput();
            default -> throw new IllegalArgumentException("Unknown plugin bridge tool: " + name);
        };
    }

    private static Map<String, Object> listPluginsInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("include_system_bundles", bool(
                "Include low-level OSGi framework and core platform bundles in 'plugins' (default false)."));
        p.put("bridge_id", stringWithDesc(1, 128,
                "Optional external plugin bridge identifier to filter 'bridges' (e.g. 'swrltab')."));
        return object(p, List.of());
    }

    private static Map<String, Object> runSwrlRulesInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("include_imports", bool(
                "Include imported ontologies in the isolated execution snapshot (default true)."));
        p.put("apply", bool(
                "When false (default), preview inferred axioms without mutating the active ontology. "
                        + "When true, commit newly inferred axioms into the active ontology through "
                        + "Protégé's undoable write path (requires ontology:curate)."));
        p.put("limit", integerWithDesc(1, 1000,
                "Maximum inferred axioms to return in the response lists (default 200)."));
        p.put("timeout_ms", integerWithDesc(100, 300_000,
                "Execution timeout in milliseconds for the isolated rule engine run (default 120000)."));
        p.put("draft_rules", array(stringWithDesc(1, 32_768,
                "Candidate SWRL rule in text syntax to evaluate on the isolated snapshot without mutating the ontology."), 50));
        p.put("strict", bool(
                "When evaluating draft_rules, reject unrecognized IRIs or ambiguous names (default false)."));
        p.put("owl2rl_mode", enumStringWithDesc(
                List.of("default", "all", "none", "tables", "rules"),
                "Control SWRLAPI's OWL 2 RL rule engine: 'default' (SWRLAPI defaults), 'all' (enable all supported rules), "
                        + "'none' (disable OWL 2 RL so only pure SWRL rule inferences fire), 'tables' (enable only owl2rl_tables), "
                        + "or 'rules' (enable only owl2rl_rules)."));
        p.put("owl2rl_tables", array(stringWithDesc(1, 32,
                "OWL 2 RL rule tables to enable when owl2rl_mode='tables' (e.g. RuleTable4..RuleTable9 or Table4..Table9)."), 16));
        p.put("owl2rl_rules", array(stringWithDesc(1, 64,
                "OWL 2 RL rule names to enable when owl2rl_mode='rules' (e.g. EQ_SYM, PRP_TRP, CAX_SCO)."), 128));
        p.put("external_builtins_dir", stringWithDesc(1, 2048,
                "Optional local directory containing custom external SWRL built-in JAR libraries loaded via loadExternalSWRLBuiltInLibraries(File)."));
        return object(p, List.of());
    }

    private static Map<String, Object> listSwrlBuiltInsInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("prefix", stringWithDesc(1, 64,
                "Optional built-in library prefix filter (e.g. 'swrlb', 'temporal', 'sqwrl', 'swrlm', 'swrlx', 'tbox', 'abox', 'rbox')."));
        p.put("query", stringWithDesc(1, 256,
                "Optional case-insensitive substring filter matched against prefixed names and IRIs."));
        p.put("limit", integerWithDesc(1, 1000,
                "Maximum built-in entries to return (default 200)."));
        p.put("timeout_ms", integerWithDesc(100, 300_000,
                "Lookup timeout in milliseconds (default 30000)."));
        p.put("external_builtins_dir", stringWithDesc(1, 2048,
                "Optional local directory of custom external SWRL built-in JAR libraries to load before enumerating."));
        p.put("include_owl2rl", bool(
                "Also inspect SWRLAPI's OWL 2 RL engine tables and per-rule support/enabled status (default false)."));
        return object(p, List.of());
    }

    private static Map<String, Object> runSqwrlQueryInput() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("query", stringWithDesc(1, 32_768,
                "Ad-hoc SQWRL query text (e.g. \"Person(?p) ^ hasAge(?p, ?a) -> sqwrl:select(?p, ?a)\"). "
                        + "Omit to execute an existing named SQWRL query already present in the ontology."));
        p.put("query_name", stringWithDesc(1, 256,
                "Name of an existing SQWRL query to run, or name assigned to an ad-hoc 'query' "
                        + "(defaults to an auto-generated query name when 'query' is provided)."));
        p.put("include_imports", bool(
                "Include imported ontologies in the isolated query snapshot (default true)."));
        p.put("limit", integerWithDesc(1, 1000,
                "Maximum result rows to return (default 100)."));
        p.put("timeout_ms", integerWithDesc(100, 300_000,
                "Execution timeout in milliseconds for the isolated SQWRL query (default 120000)."));
        p.put("list_queries", bool(
                "When true, list all named SQWRL queries present in the ontology instead of executing one (default false)."));
        p.put("owl2rl_mode", enumStringWithDesc(
                List.of("default", "all", "none", "tables", "rules"),
                "Optional OWL 2 RL rule engine mode for the isolated SQWRL snapshot (default 'default')."));
        p.put("owl2rl_tables", array(stringWithDesc(1, 32,
                "OWL 2 RL rule tables to enable when owl2rl_mode='tables' (RuleTable4..RuleTable9)."), 16));
        p.put("owl2rl_rules", array(stringWithDesc(1, 64,
                "OWL 2 RL rule names to enable when owl2rl_mode='rules'."), 128));
        p.put("external_builtins_dir", stringWithDesc(1, 2048,
                "Optional local directory containing custom external SWRL built-in JAR libraries."));
        return object(p, List.of());
    }

    private static Map<String, Object> listPluginsOutput() {
        Map<String, Object> pluginProps = new LinkedHashMap<>();
        pluginProps.put("bundle_id", integer(0, Integer.MAX_VALUE));
        pluginProps.put("symbolic_name", string(1, 512));
        pluginProps.put("name", string(0, 512));
        pluginProps.put("version", string(0, 128));
        pluginProps.put("state", string(1, 32));
        pluginProps.put("vendor", nullableString(0, 512));
        pluginProps.put("protege_plugin", boolType());
        pluginProps.put("matched_bridges", array(string(1, 128), 32));
        Map<String, Object> pluginSchema = object(pluginProps, List.of(
                "bundle_id", "symbolic_name", "name", "version", "state",
                "protege_plugin", "matched_bridges"));

        Map<String, Object> bridgeSchema = bridgeProbeSchema();

        Map<String, Object> p = new LinkedHashMap<>();
        p.put("osgi_available", boolType());
        p.put("plugin_count", integer(0, 10_000));
        p.put("plugins", array(pluginSchema, 2_000));
        p.put("bridge_count", integer(0, 256));
        p.put("bridges", array(bridgeSchema, 256));
        p.put("message", string(0, 4096));
        return object(p, List.of("osgi_available", "plugin_count", "plugins",
                "bridge_count", "bridges", "message"));
    }

    private static Map<String, Object> runSwrlRulesOutput() {
        Map<String, Object> axiomProps = new LinkedHashMap<>();
        axiomProps.put("axiom_type", string(1, 128));
        axiomProps.put("rendering", string(0, 65_536));
        axiomProps.put("already_asserted", boolType());
        Map<String, Object> axiomSchema = object(axiomProps,
                List.of("axiom_type", "rendering", "already_asserted"));

        Map<String, Object> p = new LinkedHashMap<>();
        p.put("bridge_available", boolType());
        p.put("bridge", bridgeExecutionSchema());
        p.put("executed", boolType());
        p.put("preview_only", boolType());
        p.put("applied", boolType());
        p.put("applied_count", integer(0, 1_000_000));
        p.put("rule_count", integer(0, 1_000_000));
        p.put("total_inferred_count", integer(0, 1_000_000));
        p.put("new_inferred_count", integer(0, 1_000_000));
        p.put("already_asserted_count", integer(0, 1_000_000));
        p.put("returned_count", integer(0, 1_000));
        p.put("truncated", boolType());
        p.put("inferred_axioms", array(axiomSchema, 1_000));
        p.put("imported_rule_count", integer(0, 1_000_000));
        p.put("injected_axiom_count", integer(0, 1_000_000));
        p.put("injected_axioms", array(axiomSchema, 1_000));
        p.put("owl2rl_enabled_rule_count", integer(0, 10_000));
        p.put("owl2rl_total_rule_count", integer(0, 10_000));
        p.put("draft_rule_count", integer(0, 1_000));
        p.put("draft_delta_count", integer(0, 1_000_000));
        p.put("draft_new_axioms", array(axiomSchema, 1_000));
        p.put("elapsed_ms", integer(0, 3_600_000));
        p.put("message", string(0, 4096));
        return object(p, List.of(
                "bridge_available", "bridge", "executed", "preview_only", "applied",
                "applied_count", "rule_count", "total_inferred_count", "new_inferred_count",
                "already_asserted_count", "returned_count", "truncated",
                "inferred_axioms", "elapsed_ms", "message"));
    }

    private static Map<String, Object> listSwrlBuiltInsOutput() {
        Map<String, Object> entryProps = new LinkedHashMap<>();
        entryProps.put("prefixed_name", string(1, 512));
        entryProps.put("iri", string(1, 4096));
        entryProps.put("prefix", string(1, 128));
        Map<String, Object> entrySchema = object(entryProps, List.of("prefixed_name", "iri", "prefix"));

        Map<String, Object> countsSchema = new LinkedHashMap<>();
        countsSchema.put("type", "object");
        countsSchema.put("additionalProperties", integer(0, 100_000));

        Map<String, Object> prefixesSchema = new LinkedHashMap<>();
        prefixesSchema.put("type", "object");
        prefixesSchema.put("additionalProperties", string(1, 2048));

        Map<String, Object> owl2RlRuleProps = new LinkedHashMap<>();
        owl2RlRuleProps.put("name", string(1, 64));
        owl2RlRuleProps.put("status", string(1, 32));
        owl2RlRuleProps.put("enabled", boolType());
        Map<String, Object> owl2RlRuleSchema = object(owl2RlRuleProps, List.of("name", "status", "enabled"));

        Map<String, Object> owl2RlTableProps = new LinkedHashMap<>();
        owl2RlTableProps.put("table", string(1, 32));
        owl2RlTableProps.put("rules", array(owl2RlRuleSchema, 128));
        Map<String, Object> owl2RlTableSchema = object(owl2RlTableProps, List.of("table", "rules"));

        Map<String, Object> owl2RlProps = new LinkedHashMap<>();
        owl2RlProps.put("total_rules", integer(0, 10_000));
        owl2RlProps.put("enabled_count", integer(0, 10_000));
        owl2RlProps.put("switchable_count", integer(0, 10_000));
        owl2RlProps.put("permanently_on_count", integer(0, 10_000));
        owl2RlProps.put("unsupported_count", integer(0, 10_000));
        owl2RlProps.put("tables", array(owl2RlTableSchema, 32));
        Map<String, Object> owl2RlSchema = object(owl2RlProps, List.of(
                "total_rules", "enabled_count", "switchable_count",
                "permanently_on_count", "unsupported_count", "tables"));

        Map<String, Object> p = new LinkedHashMap<>();
        p.put("bridge_available", boolType());
        p.put("bridge", bridgeExecutionSchema());
        p.put("total_count", integer(0, 100_000));
        p.put("filtered_count", integer(0, 100_000));
        p.put("returned_count", integer(0, 1_000));
        p.put("truncated", boolType());
        p.put("prefix_counts", countsSchema);
        p.put("standard_prefixes", prefixesSchema);
        p.put("built_ins", array(entrySchema, 1_000));
        p.put("owl2rl", owl2RlSchema);
        p.put("elapsed_ms", integer(0, 3_600_000));
        p.put("message", string(0, 4096));
        return object(p, List.of(
                "bridge_available", "bridge", "total_count", "filtered_count", "returned_count",
                "truncated", "prefix_counts", "standard_prefixes", "built_ins", "elapsed_ms", "message"));
    }

    private static Map<String, Object> runSqwrlQueryOutput() {
        Map<String, Object> cellProps = new LinkedHashMap<>();
        cellProps.put("column", string(1, 256));
        cellProps.put("kind", enumString(List.of("entity", "literal", "unknown")));
        cellProps.put("value", string(0, 65_536));
        cellProps.put("iri", nullableString(1, 4096));
        cellProps.put("datatype", nullableString(1, 4096));
        cellProps.put("lang", nullableString(0, 128));
        Map<String, Object> cellSchema = object(cellProps, List.of("column", "kind", "value"));

        Map<String, Object> rowProps = new LinkedHashMap<>();
        rowProps.put("cells", array(cellSchema, 256));
        Map<String, Object> rowSchema = object(rowProps, List.of("cells"));

        Map<String, Object> queryInfoProps = new LinkedHashMap<>();
        queryInfoProps.put("name", string(0, 512));
        queryInfoProps.put("active", boolType());
        queryInfoProps.put("comment", string(0, 16_384));
        queryInfoProps.put("has_collections", boolType());
        Map<String, Object> queryInfoSchema = object(queryInfoProps,
                List.of("name", "active", "comment", "has_collections"));

        Map<String, Object> p = new LinkedHashMap<>();
        p.put("bridge_available", boolType());
        p.put("bridge", bridgeExecutionSchema());
        p.put("executed", boolType());
        p.put("query_name", nullableString(1, 256));
        p.put("columns", array(string(0, 256), 256));
        p.put("row_count", integer(0, 1_000_000));
        p.put("returned_rows", integer(0, 1_000));
        p.put("truncated", boolType());
        p.put("rows", array(rowSchema, 1_000));
        p.put("available_queries", array(queryInfoSchema, 1_000));
        p.put("elapsed_ms", integer(0, 3_600_000));
        p.put("message", string(0, 4096));
        return object(p, List.of(
                "bridge_available", "bridge", "executed", "columns", "row_count",
                "returned_rows", "truncated", "rows", "elapsed_ms", "message"));
    }

    private static Map<String, Object> bridgeProbeSchema() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("bridge_id", string(1, 128));
        b.put("display_name", string(1, 256));
        b.put("description", string(0, 1024));
        b.put("status", enumString(BRIDGE_STATUSES));
        b.put("capabilities", array(string(1, 128), 64));
        b.put("mcp_tools", array(string(1, 128), 64));
        b.put("bundle_symbolic_name", nullableString(1, 512));
        b.put("bundle_version", nullableString(0, 128));
        b.put("bundle_state", nullableString(1, 32));
        b.put("target_plugin", nullableString(1, 256));
        b.put("plugin_registry_url", nullableString(1, 1024));
        b.put("plugins_directory", nullableString(1, 2048));
        b.put("user_plugins_directory", nullableString(1, 2048));
        b.put("detail", string(0, 2048));
        return object(b, List.of(
                "bridge_id", "display_name", "description", "status",
                "capabilities", "mcp_tools", "detail"));
    }

    static Map<String, Object> bridgeExecutionSchema() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("bridge_id", string(1, 128));
        b.put("status", enumString(BRIDGE_STATUSES));
        b.put("bundle_symbolic_name", nullableString(1, 512));
        b.put("bundle_version", nullableString(0, 128));
        b.put("bundle_state", nullableString(1, 32));
        b.put("target_plugin", nullableString(1, 256));
        b.put("plugin_registry_url", nullableString(1, 1024));
        b.put("plugins_directory", nullableString(1, 2048));
        b.put("user_plugins_directory", nullableString(1, 2048));
        b.put("engine_name", nullableString(1, 256));
        b.put("api_calls", array(string(1, 512), 64));
        b.put("detail", string(0, 2048));
        return object(b, List.of("bridge_id", "status", "api_calls", "detail"));
    }

    private static Map<String, Object> enumString(List<String> values) {
        return Map.of("type", "string", "enum", values);
    }

    private static Map<String, Object> enumStringWithDesc(List<String> values, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "string");
        m.put("enum", values);
        m.put("description", description);
        return m;
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown plugin bridge tool: " + name);
        }
    }
}
