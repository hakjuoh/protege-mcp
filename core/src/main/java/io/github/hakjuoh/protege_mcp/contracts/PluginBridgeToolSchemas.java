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

    public static final Set<String> NAMES = Set.of(
            TOOL_LIST_PLUGINS, TOOL_RUN_SWRL_RULES, TOOL_RUN_SQWRL_QUERY);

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
                    "Execute SWRL rules (including swrlb: built-ins) through an installed rule-engine "
                            + "plugin bridge (such as SWRLTab / Drools) over an isolated ontology snapshot. "
                            + "Defaults to read-only preview (apply=false), mirroring SWRLTab's "
                            + "'OWL+SWRL->Drools' + 'Run Drools' workflow without mutating the live ontology; "
                            + "set apply=true to commit newly inferred axioms through Protégé's undoable write path.";
            case TOOL_RUN_SQWRL_QUERY ->
                    "Execute a named or ad-hoc SQWRL query through an installed SQWRL-capable plugin "
                            + "bridge (such as SWRLTab / Drools) over an isolated ontology snapshot, returning "
                            + "structured typed columns and rows. Strictly read-only.";
            default -> throw new IllegalArgumentException("Unknown plugin bridge tool: " + name);
        };
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        return switch (name) {
            case TOOL_LIST_PLUGINS -> listPluginsInput();
            case TOOL_RUN_SWRL_RULES -> runSwrlRulesInput();
            case TOOL_RUN_SQWRL_QUERY -> runSqwrlQueryInput();
            default -> throw new IllegalArgumentException("Unknown plugin bridge tool: " + name);
        };
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        return switch (name) {
            case TOOL_LIST_PLUGINS -> listPluginsOutput();
            case TOOL_RUN_SWRL_RULES -> runSwrlRulesOutput();
            case TOOL_RUN_SQWRL_QUERY -> runSqwrlQueryOutput();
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
        p.put("elapsed_ms", integer(0, 3_600_000));
        p.put("message", string(0, 4096));
        return object(p, List.of(
                "bridge_available", "bridge", "executed", "preview_only", "applied",
                "applied_count", "rule_count", "total_inferred_count", "new_inferred_count",
                "already_asserted_count", "returned_count", "truncated",
                "inferred_axioms", "elapsed_ms", "message"));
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

    private static Map<String, Object> bridgeExecutionSchema() {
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

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown plugin bridge tool: " + name);
        }
    }
}
