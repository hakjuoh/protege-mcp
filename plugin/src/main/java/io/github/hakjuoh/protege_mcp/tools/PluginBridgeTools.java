package io.github.hakjuoh.protege_mcp.tools;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.SWRLRule;
import org.semanticweb.owlapi.model.parameters.Imports;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.core.owl.SwrlVocabulary;
import io.github.hakjuoh.protege_mcp.plugins.BridgeProbeResult;
import io.github.hakjuoh.protege_mcp.plugins.InstalledPluginInfo;
import io.github.hakjuoh.protege_mcp.plugins.OsgiBridgeInvoker;
import io.github.hakjuoh.protege_mcp.plugins.PluginDiscoveryService;
import io.github.hakjuoh.protege_mcp.plugins.SwrlTabPluginBridge;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * MCP tools for discovering installed Protégé plugins ({@code list_plugins}) and invoking
 * registered external plugin bridges ({@code run_swrl_rules}, {@code run_sqwrl_query}).
 */
public final class PluginBridgeTools {

    private static final int DEFAULT_TIMEOUT_MS = 120_000;

    /** Revision-keyed single-entry cache for read-only SWRL rule execution results. */
    static final class SwrlExecutionCache {
        private record Entry(CacheKey key, SwrlTabPluginBridge.SwrlExecutionOutcome outcome) {
        }

        private volatile Entry last;

        SwrlTabPluginBridge.SwrlExecutionOutcome get(CacheKey key) {
            Entry cur = this.last;
            return cur != null && cur.key().equals(key) ? cur.outcome() : null;
        }

        void put(CacheKey key, SwrlTabPluginBridge.SwrlExecutionOutcome outcome) {
            this.last = new Entry(key, outcome);
        }

        void clear() {
            this.last = null;
        }
    }

    private record CacheKey(
            String ontologyId,
            String semanticFingerprint,
            String documentFingerprint,
            boolean includeImports,
            int closureAxiomCount,
            String bundleSymbolicName,
            String bundleVersion,
            SwrlTabPluginBridge.Owl2RlConfig owl2RlConfig,
            String externalBuiltInsDir) {
    }

    static SwrlTabPluginBridge.Owl2RlConfig parseOwl2RlConfig(Map<String, Object> a) {
        String mode = Tools.optString(a, "owl2rl_mode");
        List<String> tables = Tools.stringList(a, "owl2rl_tables");
        List<String> rules = Tools.stringList(a, "owl2rl_rules");
        return new SwrlTabPluginBridge.Owl2RlConfig(mode, tables, rules);
    }

    static Path parseExternalBuiltInsDir(Map<String, Object> a) {
        String raw = Tools.optString(a, "external_builtins_dir");
        return raw == null ? null : Path.of(raw).toAbsolutePath().normalize();
    }

    private static final ObjectMapper JSON = ContractJson.mapper();
    private final ToolContext ctx;

    PluginBridgeTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new PluginBridgeTools(ctx));
    }

    @McpTool(
            tool = BuiltInTool.LIST_PLUGINS,
            title = "List Plugins",
            description = "Discover Protégé plugins and OSGi bundles installed in the running "
                    + "framework, along with probe status for every registered external plugin "
                    + "bridge (such as the SWRLTab bridge). Strictly read-only.",
            readOnly = true,
            idempotent = true)
    public ListPluginsOutput listPlugins(ListPluginsInput input) {
        boolean includeSystem = Boolean.TRUE.equals(input.includeSystemBundles());
        return unwrap(listPlugins(ctx.pluginDiscovery(), includeSystem, input.bridgeId()),
                ListPluginsOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.RUN_SWRL_RULES,
            title = "Run SWRL Rules",
            description = "Execute SWRL rules (including swrlb: and extended built-ins) through an "
                    + "installed rule-engine plugin bridge (such as SWRLTab / Drools) over an "
                    + "isolated ontology snapshot. Defaults to read-only preview (apply=false), "
                    + "mirroring SWRLTab's 'OWL+SWRL->Drools' + 'Run Drools' workflow without "
                    + "mutating the live ontology; pass draft_rules to trial-run candidate SWRL "
                    + "rules without adding them and inspect the pure inference delta, or set "
                    + "apply=true (without draft_rules) to commit newly inferred axioms through "
                    + "Protégé's undoable write path.")
    public RunSwrlRulesOutput runSwrlRules(RunSwrlRulesInput input) {
        io.modelcontextprotocol.server.McpSyncServerExchange ex = ToolRegistry.currentExchange();
        boolean includeImports = input.includeImports() == null || input.includeImports();
        boolean apply = Boolean.TRUE.equals(input.apply());
        boolean strict = Boolean.TRUE.equals(input.strict());
        int limit = Math.max(1, Math.min(1000, input.limit() == null ? 200 : input.limit()));
        long timeoutMs = Math.max(100L, Math.min(300_000L,
                input.timeoutMs() == null ? DEFAULT_TIMEOUT_MS : input.timeoutMs()));
        List<String> draftRuleTexts = input.draftRules() == null ? List.of() : input.draftRules();
        SwrlTabPluginBridge.Owl2RlConfig owl2Rl = new SwrlTabPluginBridge.Owl2RlConfig(
                input.owl2rlMode(),
                input.owl2rlTables() == null ? List.of() : input.owl2rlTables(),
                input.owl2rlRules() == null ? List.of() : input.owl2rlRules());
        Path externalDir = input.externalBuiltinsDir() == null ? null
                : Path.of(input.externalBuiltinsDir()).toAbsolutePath().normalize();
        if (!draftRuleTexts.isEmpty() && apply) {
            throw ToolArgException.prevented(
                    "Cannot set apply=true when evaluating draft_rules; draft evaluation is preview-only. "
                            + "Add approved rules with add_rule first, then run run_swrl_rules with apply=true.");
        }
        if (apply) {
            DirectAccessPolicy.requireCapability(ex, Capability.ONTOLOGY_CURATE.value());
            WriteAccessPolicy.requireAllowed(ctx, ex,
                    "apply SWRL-inferred axioms to the active ontology");
        }
        return unwrap(runSwrlRules(ctx, ex, includeImports, apply, limit, timeoutMs,
                draftRuleTexts, strict, owl2Rl, externalDir), RunSwrlRulesOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.RUN_SQWRL_QUERY,
            title = "Run SQWRL Query",
            description = "Execute a named or ad-hoc SQWRL query through an installed "
                    + "SQWRL-capable plugin bridge (such as SWRLTab / Drools) over an isolated "
                    + "ontology snapshot, returning structured typed columns and rows. Strictly "
                    + "read-only.",
            readOnly = true,
            idempotent = true)
    public RunSqwrlQueryOutput runSqwrlQuery(RunSqwrlQueryInput input) {
        boolean listQueries = Boolean.TRUE.equals(input.listQueries());
        String query = input.query();
        String queryName = input.queryName();
        if (!listQueries && query == null && queryName == null) {
            throw new ToolArgException(
                    "Provide 'query' (ad-hoc SQWRL query text), 'query_name' (existing query in the ontology), "
                            + "or set list_queries=true to list stored SQWRL queries.");
        }
        boolean includeImports = input.includeImports() == null || input.includeImports();
        int limit = Math.max(1, Math.min(1000, input.limit() == null ? 100 : input.limit()));
        long timeoutMs = Math.max(100L, Math.min(300_000L,
                input.timeoutMs() == null ? DEFAULT_TIMEOUT_MS : input.timeoutMs()));
        SwrlTabPluginBridge.Owl2RlConfig owl2Rl = new SwrlTabPluginBridge.Owl2RlConfig(
                input.owl2rlMode(),
                input.owl2rlTables() == null ? List.of() : input.owl2rlTables(),
                input.owl2rlRules() == null ? List.of() : input.owl2rlRules());
        Path externalDir = input.externalBuiltinsDir() == null ? null
                : Path.of(input.externalBuiltinsDir()).toAbsolutePath().normalize();
        CallToolResult res = listQueries
                ? listSqwrlQueries(ctx, includeImports, externalDir, timeoutMs)
                : runSqwrlQuery(ctx, queryName, query, includeImports, limit, owl2Rl, externalDir, timeoutMs);
        return unwrap(res, RunSqwrlQueryOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.LIST_SWRL_BUILTINS,
            title = "List SWRL Built-Ins",
            description = "List SWRL and SQWRL built-in predicates supported by the installed "
                    + "rule-engine plugin bridge (e.g. swrlb:, temporal:, sqwrl:, swrlm:, swrlx:, "
                    + "tbox:, abox:, rbox:, plus any external built-in libraries registered in "
                    + "SWRLTab). Strictly read-only.",
            readOnly = true,
            idempotent = true)
    public ListSwrlBuiltInsOutput listSwrlBuiltIns(ListSwrlBuiltInsInput input) {
        int limit = Math.max(1, Math.min(1000, input.limit() == null ? 200 : input.limit()));
        long timeoutMs = Math.max(100L, Math.min(300_000L,
                input.timeoutMs() == null ? 30_000 : input.timeoutMs()));
        Path externalDir = input.externalBuiltinsDir() == null ? null
                : Path.of(input.externalBuiltinsDir()).toAbsolutePath().normalize();
        boolean includeOwl2Rl = Boolean.TRUE.equals(input.includeOwl2rl());
        return unwrap(listSwrlBuiltIns(ctx, input.prefix(), input.query(), limit,
                externalDir, includeOwl2Rl, timeoutMs), ListSwrlBuiltInsOutput.class);
    }

    private static <T> T unwrap(CallToolResult result, Class<T> outputType) {
        if (Boolean.TRUE.equals(result.isError())) {
            if (result.structuredContent() instanceof Map<?, ?> err) {
                String code = err.get("code") == null ? "tool_error" : String.valueOf(err.get("code"));
                String msg = err.get("message") == null ? "Tool failed." : String.valueOf(err.get("message"));
                @SuppressWarnings("unchecked")
                Map<String, Object> details = err.get("details") instanceof Map<?, ?> d
                        ? (Map<String, Object>) d : Map.of();
                throw new ToolArgException(code, msg, details, Boolean.TRUE.equals(err.get("retryable")));
            }
            throw new ToolArgException("Tool failed.");
        }
        return JSON.convertValue(result.structuredContent(), outputType);
    }

    // ---- Inputs & Outputs ---------------------------------------------------------------------

    public record ListPluginsInput(
            @JsonProperty("include_system_bundles")
            @Param(description = "Include low-level OSGi framework and core platform bundles in 'plugins' (default false).")
            Boolean includeSystemBundles,
            @JsonProperty("bridge_id")
            @Param(minLength = 1, maxLength = 128,
                    description = "Optional external plugin bridge identifier to filter 'bridges' (e.g. 'swrltab').")
            String bridgeId) {
    }

    public record RunSwrlRulesInput(
            @JsonProperty("include_imports")
            @Param(description = "Include imported ontologies in the isolated execution snapshot (default true).")
            Boolean includeImports,
            @Param(description = "When false (default), preview inferred axioms without mutating the active ontology. "
                    + "When true, commit newly inferred axioms into the active ontology through "
                    + "Protégé's undoable write path (requires ontology:curate).")
            Boolean apply,
            @Param(min = 1, max = 1000, description = "Maximum inferred axioms to return in the response lists (default 200).")
            Integer limit,
            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000,
                    description = "Execution timeout in milliseconds for the isolated rule engine run (default 120000).")
            Integer timeoutMs,
            @JsonProperty("draft_rules")
            @Param(maxItems = 50)
            @Items(minLength = 1, maxLength = 32_768,
                    description = "Candidate SWRL rule in text syntax to evaluate on the isolated snapshot without mutating the ontology.")
            List<String> draftRules,
            @Param(description = "When evaluating draft_rules, reject unrecognized IRIs or ambiguous names (default false).")
            Boolean strict,
            @JsonProperty("owl2rl_mode")
            @Param(enumValues = {"default", "all", "none", "tables", "rules"},
                    description = "Control SWRLAPI's OWL 2 RL rule engine: 'default' (SWRLAPI defaults), 'all' (enable all supported rules), "
                            + "'none' (disable OWL 2 RL so only pure SWRL rule inferences fire), 'tables' (enable only owl2rl_tables), "
                            + "or 'rules' (enable only owl2rl_rules).")
            String owl2rlMode,
            @JsonProperty("owl2rl_tables")
            @Param(maxItems = 16)
            @Items(minLength = 1, maxLength = 32,
                    description = "OWL 2 RL rule tables to enable when owl2rl_mode='tables' (e.g. RuleTable4..RuleTable9 or Table4..Table9).")
            List<String> owl2rlTables,
            @JsonProperty("owl2rl_rules")
            @Param(maxItems = 128)
            @Items(minLength = 1, maxLength = 64,
                    description = "OWL 2 RL rule names to enable when owl2rl_mode='rules' (e.g. EQ_SYM, PRP_TRP, CAX_SCO).")
            List<String> owl2rlRules,
            @JsonProperty("external_builtins_dir")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional local directory containing custom external SWRL built-in JAR libraries loaded via loadExternalSWRLBuiltInLibraries(File).")
            String externalBuiltinsDir) {
    }

    public record RunSqwrlQueryInput(
            @Param(minLength = 1, maxLength = 32_768,
                    description = "Ad-hoc SQWRL query text (e.g. \"Person(?p) ^ hasAge(?p, ?a) -> sqwrl:select(?p, ?a)\"). "
                            + "Omit to execute an existing named SQWRL query already present in the ontology.")
            String query,
            @JsonProperty("query_name")
            @Param(minLength = 1, maxLength = 256,
                    description = "Name of an existing SQWRL query to run, or name assigned to an ad-hoc 'query' "
                            + "(defaults to an auto-generated query name when 'query' is provided).")
            String queryName,
            @JsonProperty("include_imports")
            @Param(description = "Include imported ontologies in the isolated query snapshot (default true).")
            Boolean includeImports,
            @Param(min = 1, max = 1000, description = "Maximum result rows to return (default 100).")
            Integer limit,
            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000,
                    description = "Execution timeout in milliseconds for the isolated SQWRL query (default 120000).")
            Integer timeoutMs,
            @JsonProperty("list_queries")
            @Param(description = "When true, list all named SQWRL queries present in the ontology instead of executing one (default false).")
            Boolean listQueries,
            @JsonProperty("owl2rl_mode")
            @Param(enumValues = {"default", "all", "none", "tables", "rules"},
                    description = "Optional OWL 2 RL rule engine mode for the isolated SQWRL snapshot (default 'default').")
            String owl2rlMode,
            @JsonProperty("owl2rl_tables")
            @Param(maxItems = 16)
            @Items(minLength = 1, maxLength = 32,
                    description = "OWL 2 RL rule tables to enable when owl2rl_mode='tables' (RuleTable4..RuleTable9).")
            List<String> owl2rlTables,
            @JsonProperty("owl2rl_rules")
            @Param(maxItems = 128)
            @Items(minLength = 1, maxLength = 64,
                    description = "OWL 2 RL rule names to enable when owl2rl_mode='rules'.")
            List<String> owl2rlRules,
            @JsonProperty("external_builtins_dir")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional local directory containing custom external SWRL built-in JAR libraries.")
            String externalBuiltinsDir) {
    }

    public record ListSwrlBuiltInsInput(
            @Param(minLength = 1, maxLength = 64,
                    description = "Optional built-in library prefix filter (e.g. 'swrlb', 'temporal', 'sqwrl', 'swrlm', 'swrlx', 'tbox', 'abox', 'rbox').")
            String prefix,
            @Param(minLength = 1, maxLength = 256,
                    description = "Optional case-insensitive substring filter matched against prefixed names and IRIs.")
            String query,
            @Param(min = 1, max = 1000, description = "Maximum built-in entries to return (default 200).")
            Integer limit,
            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000, description = "Lookup timeout in milliseconds (default 30000).")
            Integer timeoutMs,
            @JsonProperty("external_builtins_dir")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional local directory of custom external SWRL built-in JAR libraries to load before enumerating.")
            String externalBuiltinsDir,
            @JsonProperty("include_owl2rl")
            @Param(description = "Also inspect SWRLAPI's OWL 2 RL engine tables and per-rule support/enabled status (default false).")
            Boolean includeOwl2rl) {
    }

    public record ListPluginsOutput(
            @JsonProperty("osgi_available") @Param(required = true, description = "True when running inside a live OSGi framework.") boolean osgiAvailable,
            @JsonProperty("plugin_count") @Param(required = true, min = 0, max = 10_000, description = "Number of discovered plugin bundles.") int pluginCount,
            @Param(required = true, maxItems = 2_000, description = "Installed plugin/bundle descriptors.") List<PluginEntry> plugins,
            @JsonProperty("bridge_count") @Param(required = true, min = 0, max = 256, description = "Number of probed external plugin bridges.") int bridgeCount,
            @Param(required = true, maxItems = 256, description = "Probe status for registered external plugin bridges.") List<BridgeProbeOutput> bridges,
            @Param(required = true, minLength = 0, maxLength = 4096, description = "Human-readable discovery summary.") String message) {
    }

    public record PluginEntry(
            @JsonProperty("bundle_id") @Param(required = true, min = 0, max = Integer.MAX_VALUE, description = "OSGi bundle ID.") long bundleId,
            @JsonProperty("symbolic_name") @Param(required = true, minLength = 1, maxLength = 512, description = "OSGi Bundle-SymbolicName.") String symbolicName,
            @Param(required = true, minLength = 0, maxLength = 512, description = "Display bundle name.") String name,
            @Param(required = true, minLength = 0, maxLength = 128, description = "Bundle version.") String version,
            @Param(required = true, minLength = 1, maxLength = 32, description = "OSGi lifecycle state.") String state,
            @Param(nullable = true, minLength = 0, maxLength = 512, description = "Bundle vendor, or null.") String vendor,
            @JsonProperty("protege_plugin") @Param(required = true, description = "True if the bundle is a Protégé plugin.") boolean protegePlugin,
            @JsonProperty("matched_bridges") @Param(required = true, maxItems = 32, description = "External bridge IDs matched to this bundle.") @Items(minLength = 1, maxLength = 128) List<String> matchedBridges) {
    }

    public record BridgeProbeOutput(
            @JsonProperty("bridge_id") @Param(required = true, minLength = 1, maxLength = 128, description = "External plugin bridge identifier.") String bridgeId,
            @JsonProperty("display_name") @Param(required = true, minLength = 1, maxLength = 256, description = "Human-readable bridge name.") String displayName,
            @Param(required = true, minLength = 0, maxLength = 1024, description = "Bridge purpose description.") String description,
            @Param(required = true, enumValues = {"available", "not_installed", "inactive", "incompatible", "osgi_unavailable"}, description = "Bridge availability status.") String status,
            @Param(required = true, maxItems = 64, description = "Capabilities provided by this bridge.") @Items(minLength = 1, maxLength = 128) List<String> capabilities,
            @JsonProperty("mcp_tools") @Param(required = true, maxItems = 64, description = "MCP tools powered by this bridge.") @Items(minLength = 1, maxLength = 128) List<String> mcpTools,
            @JsonProperty("bundle_symbolic_name") @Param(nullable = true, minLength = 1, maxLength = 512, description = "Matched OSGi bundle symbolic name, or null.") String bundleSymbolicName,
            @JsonProperty("bundle_version") @Param(nullable = true, minLength = 0, maxLength = 128, description = "Matched OSGi bundle version, or null.") String bundleVersion,
            @JsonProperty("bundle_state") @Param(nullable = true, minLength = 1, maxLength = 32, description = "Matched OSGi bundle state, or null.") String bundleState,
            @JsonProperty("target_plugin") @Param(nullable = true, minLength = 1, maxLength = 256, description = "Target Protégé plugin name, or null.") String targetPlugin,
            @JsonProperty("plugin_registry_url") @Param(nullable = true, minLength = 1, maxLength = 1024, description = "Upstream plugin registry URL, or null.") String pluginRegistryUrl,
            @JsonProperty("plugins_directory") @Param(nullable = true, minLength = 1, maxLength = 2048, description = "Installation plugins directory, or null.") String pluginsDirectory,
            @JsonProperty("user_plugins_directory") @Param(nullable = true, minLength = 1, maxLength = 2048, description = "User plugins directory, or null.") String userPluginsDirectory,
            @Param(required = true, minLength = 0, maxLength = 2048, description = "Probe diagnostic detail.") String detail) {
    }

    public record BridgeExecutionOutput(
            @JsonProperty("bridge_id") @Param(required = true, minLength = 1, maxLength = 128, description = "External plugin bridge identifier.") String bridgeId,
            @Param(required = true, enumValues = {"available", "not_installed", "inactive", "incompatible", "osgi_unavailable"}, description = "Bridge availability status.") String status,
            @JsonProperty("bundle_symbolic_name") @Param(nullable = true, minLength = 1, maxLength = 512, description = "Matched bundle symbolic name, or null.") String bundleSymbolicName,
            @JsonProperty("bundle_version") @Param(nullable = true, minLength = 0, maxLength = 128, description = "Matched bundle version, or null.") String bundleVersion,
            @JsonProperty("bundle_state") @Param(nullable = true, minLength = 1, maxLength = 32, description = "Matched bundle state, or null.") String bundleState,
            @JsonProperty("target_plugin") @Param(nullable = true, minLength = 1, maxLength = 256, description = "Target plugin name, or null.") String targetPlugin,
            @JsonProperty("plugin_registry_url") @Param(nullable = true, minLength = 1, maxLength = 1024, description = "Plugin registry URL, or null.") String pluginRegistryUrl,
            @JsonProperty("plugins_directory") @Param(nullable = true, minLength = 1, maxLength = 2048, description = "Plugins directory, or null.") String pluginsDirectory,
            @JsonProperty("user_plugins_directory") @Param(nullable = true, minLength = 1, maxLength = 2048, description = "User plugins directory, or null.") String userPluginsDirectory,
            @JsonProperty("engine_name") @Param(nullable = true, minLength = 1, maxLength = 256, description = "Underlying rule engine name, or null.") String engineName,
            @JsonProperty("api_calls") @Param(required = true, maxItems = 64, description = "Ordered bridge API calls invoked.") @Items(minLength = 1, maxLength = 512) List<String> apiCalls,
            @Param(required = true, minLength = 0, maxLength = 2048, description = "Execution diagnostic detail.") String detail) {
    }

    public record InferredAxiomOutput(
            @JsonProperty("axiom_type") @Param(required = true, minLength = 1, maxLength = 128, description = "OWL axiom type name.") String axiomType,
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "Manchester rendering of the axiom.") String rendering,
            @JsonProperty("already_asserted") @Param(required = true, description = "True if the axiom was already asserted in the active ontology.") boolean alreadyAsserted) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunSwrlRulesOutput(
            @JsonProperty("bridge_available") @Param(required = true, description = "True if the rule-engine bridge is available.") boolean bridgeAvailable,
            @Param(required = true, description = "Bridge execution diagnostics.") BridgeExecutionOutput bridge,
            @Param(required = true, description = "True if the rule engine executed.") boolean executed,
            @JsonProperty("preview_only") @Param(required = true, description = "True when executed in read-only preview mode.") boolean previewOnly,
            @Param(required = true, description = "True when newly inferred axioms were committed to the active ontology.") boolean applied,
            @JsonProperty("applied_count") @Param(required = true, min = 0, max = 1_000_000, description = "Number of axioms applied to the active ontology.") int appliedCount,
            @JsonProperty("rule_count") @Param(required = true, min = 0, max = 1_000_000, description = "Number of active SWRL rules evaluated.") int ruleCount,
            @JsonProperty("total_inferred_count") @Param(required = true, min = 0, max = 1_000_000, description = "Total axioms inferred by the rule engine.") int totalInferredCount,
            @JsonProperty("new_inferred_count") @Param(required = true, min = 0, max = 1_000_000, description = "Newly inferred axioms not already asserted.") int newInferredCount,
            @JsonProperty("already_asserted_count") @Param(required = true, min = 0, max = 1_000_000, description = "Inferred axioms already asserted in the ontology.") int alreadyAssertedCount,
            @JsonProperty("returned_count") @Param(required = true, min = 0, max = 1_000, description = "Number of axioms returned in inferred_axioms.") int returnedCount,
            @Param(required = true, description = "True when inferred_axioms was truncated at 'limit'.") boolean truncated,
            @JsonProperty("inferred_axioms") @Param(required = true, maxItems = 1_000, description = "Bounded list of inferred axioms.") List<InferredAxiomOutput> inferredAxioms,
            @JsonProperty("imported_rule_count") @Param(min = 0, max = 1_000_000, description = "Number of SWRL rules imported into the rule engine.") Integer importedRuleCount,
            @JsonProperty("injected_axiom_count") @Param(min = 0, max = 1_000_000, description = "Number of axioms injected into the rule engine.") Integer injectedAxiomCount,
            @JsonProperty("injected_axioms") @Param(maxItems = 1_000, description = "Sample of injected axioms.") List<InferredAxiomOutput> injectedAxioms,
            @JsonProperty("owl2rl_enabled_rule_count") @Param(min = 0, max = 10_000, description = "Enabled OWL 2 RL rule count.") Integer owl2rlEnabledRuleCount,
            @JsonProperty("owl2rl_total_rule_count") @Param(min = 0, max = 10_000, description = "Total OWL 2 RL rule count.") Integer owl2rlTotalRuleCount,
            @JsonProperty("draft_rule_count") @Param(min = 0, max = 1_000, description = "Number of candidate draft_rules evaluated.") Integer draftRuleCount,
            @JsonProperty("draft_delta_count") @Param(min = 0, max = 1_000_000, description = "Net new axioms produced specifically by draft_rules.") Integer draftDeltaCount,
            @JsonProperty("draft_new_axioms") @Param(maxItems = 1_000, description = "Bounded list of draft-rule delta axioms.") List<InferredAxiomOutput> draftNewAxioms,
            @JsonProperty("elapsed_ms") @Param(required = true, min = 0, max = 3_600_000, description = "Elapsed execution time in milliseconds.") long elapsedMs,
            @Param(required = true, minLength = 0, maxLength = 4096, description = "Human-readable execution summary.") String message) {
    }

    public record SqwrlCellOutput(
            @Param(required = true, minLength = 1, maxLength = 256, description = "Column name.") String column,
            @Param(required = true, enumValues = {"entity", "literal", "unknown"}, description = "Cell value kind.") String kind,
            @Param(required = true, minLength = 0, maxLength = 65_536, description = "String value or rendering.") String value,
            @Param(nullable = true, minLength = 1, maxLength = 4096, description = "Entity IRI when kind='entity', or null.") String iri,
            @Param(nullable = true, minLength = 1, maxLength = 4096, description = "Literal datatype IRI when kind='literal', or null.") String datatype,
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Literal language tag, or null.") String lang) {
    }

    public record SqwrlRowOutput(
            @Param(required = true, maxItems = 256, description = "Typed cells in this result row.") List<SqwrlCellOutput> cells) {
    }

    public record SqwrlQueryInfoOutput(
            @Param(required = true, minLength = 0, maxLength = 512, description = "Named SQWRL query identifier.") String name,
            @Param(required = true, description = "True when the query is enabled/active.") boolean active,
            @Param(required = true, minLength = 0, maxLength = 16_384, description = "Associated query comment.") String comment,
            @JsonProperty("has_collections") @Param(required = true, description = "True if the query uses SQWRL collection operators.") boolean hasCollections) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunSqwrlQueryOutput(
            @JsonProperty("bridge_available") @Param(required = true, description = "True if the SQWRL bridge is available.") boolean bridgeAvailable,
            @Param(required = true, description = "Bridge execution diagnostics.") BridgeExecutionOutput bridge,
            @Param(required = true, description = "True if the query executed.") boolean executed,
            @JsonProperty("query_name") @Param(nullable = true, minLength = 1, maxLength = 256, description = "Executed SQWRL query name, or null.") String queryName,
            @Param(required = true, maxItems = 256, description = "Ordered result column names.") @Items(minLength = 0, maxLength = 256) List<String> columns,
            @JsonProperty("row_count") @Param(required = true, min = 0, max = 1_000_000, description = "Total rows returned by the query.") int rowCount,
            @JsonProperty("returned_rows") @Param(required = true, min = 0, max = 1_000, description = "Number of rows included in 'rows'.") int returnedRows,
            @Param(required = true, description = "True when 'rows' was truncated at 'limit'.") boolean truncated,
            @Param(required = true, maxItems = 1_000, description = "Bounded query result rows.") List<SqwrlRowOutput> rows,
            @JsonProperty("available_queries") @Param(maxItems = 1_000, description = "Named SQWRL queries discovered when list_queries=true.") List<SqwrlQueryInfoOutput> availableQueries,
            @JsonProperty("elapsed_ms") @Param(required = true, min = 0, max = 3_600_000, description = "Elapsed execution time in milliseconds.") long elapsedMs,
            @Param(required = true, minLength = 0, maxLength = 4096, description = "Human-readable execution summary.") String message) {
    }

    public record BuiltInEntryOutput(
            @JsonProperty("prefixed_name") @Param(required = true, minLength = 1, maxLength = 512, description = "Prefixed SWRL built-in name.") String prefixedName,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Full built-in IRI.") String iri,
            @Param(required = true, minLength = 1, maxLength = 128, description = "Built-in library prefix.") String prefix) {
    }

    public record Owl2RlRuleOutput(
            @Param(required = true, minLength = 1, maxLength = 64, description = "OWL 2 RL rule name.") String name,
            @Param(required = true, minLength = 1, maxLength = 32, description = "Rule support status.") String status,
            @Param(required = true, description = "True if the rule is currently enabled.") boolean enabled) {
    }

    public record Owl2RlTableOutput(
            @Param(required = true, minLength = 1, maxLength = 32, description = "OWL 2 RL table identifier.") String table,
            @Param(required = true, maxItems = 128, description = "Rules belonging to this table.") List<Owl2RlRuleOutput> rules) {
    }

    public record Owl2RlSummaryOutput(
            @JsonProperty("total_rules") @Param(required = true, min = 0, max = 10_000, description = "Total OWL 2 RL rules.") int totalRules,
            @JsonProperty("enabled_count") @Param(required = true, min = 0, max = 10_000, description = "Enabled OWL 2 RL rules.") int enabledCount,
            @JsonProperty("switchable_count") @Param(required = true, min = 0, max = 10_000, description = "Switchable OWL 2 RL rules.") int switchableCount,
            @JsonProperty("permanently_on_count") @Param(required = true, min = 0, max = 10_000, description = "Permanently-on OWL 2 RL rules.") int permanentlyOnCount,
            @JsonProperty("unsupported_count") @Param(required = true, min = 0, max = 10_000, description = "Unsupported OWL 2 RL rules.") int unsupportedCount,
            @Param(required = true, maxItems = 32, description = "Per-table OWL 2 RL rule details.") List<Owl2RlTableOutput> tables) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ListSwrlBuiltInsOutput(
            @JsonProperty("bridge_available") @Param(required = true, description = "True if the rule-engine bridge is available.") boolean bridgeAvailable,
            @Param(required = true, description = "Bridge execution diagnostics.") BridgeExecutionOutput bridge,
            @JsonProperty("total_count") @Param(required = true, min = 0, max = 100_000, description = "Total built-ins supported by the bridge.") int totalCount,
            @JsonProperty("filtered_count") @Param(required = true, min = 0, max = 100_000, description = "Built-ins matching the requested filters.") int filteredCount,
            @JsonProperty("returned_count") @Param(required = true, min = 0, max = 1_000, description = "Number of built-ins returned in 'built_ins'.") int returnedCount,
            @Param(required = true, description = "True when 'built_ins' was truncated at 'limit'.") boolean truncated,
            @JsonProperty("prefix_counts") @Param(required = true, description = "Count of built-ins per library prefix.") @Items(min = 0, max = 100_000) Map<String, Integer> prefixCounts,
            @JsonProperty("standard_prefixes") @Param(required = true, description = "Standard built-in prefix-to-namespace IRI map.") @Items(minLength = 1, maxLength = 2048) Map<String, String> standardPrefixes,
            @JsonProperty("built_ins") @Param(required = true, maxItems = 1_000, description = "Bounded list of matching SWRL/SQWRL built-ins.") List<BuiltInEntryOutput> builtIns,
            @Param(description = "Optional OWL 2 RL engine inspection summary when include_owl2rl=true.") Owl2RlSummaryOutput owl2rl,
            @JsonProperty("elapsed_ms") @Param(required = true, min = 0, max = 3_600_000, description = "Elapsed lookup time in milliseconds.") long elapsedMs,
            @Param(required = true, minLength = 0, maxLength = 4096, description = "Human-readable lookup summary.") String message) {
    }

    static CallToolResult listPlugins(PluginDiscoveryService discovery,
            boolean includeSystemBundles, String bridgeId) {
        PluginDiscoveryService.DiscoveryReport report = discovery.discover(includeSystemBundles, bridgeId);
        List<Map<String, Object>> pluginMaps = report.plugins().stream()
                .map(InstalledPluginInfo::toMap).toList();
        List<Map<String, Object>> bridgeMaps = report.bridges().stream()
                .map(BridgeProbeResult::toMap).toList();
        long availableCount = report.bridges().stream().filter(BridgeProbeResult::available).count();
        String message = !report.osgiAvailable()
                ? "Running outside Protégé's OSGi container; no live OSGi bundles are visible."
                : "Discovered " + pluginMaps.size() + " plugin bundle(s) and "
                        + availableCount + "/" + bridgeMaps.size() + " available external plugin bridge(s).";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("osgi_available", report.osgiAvailable());
        out.put("plugin_count", pluginMaps.size());
        out.put("plugins", pluginMaps);
        out.put("bridge_count", bridgeMaps.size());
        out.put("bridges", bridgeMaps);
        out.put("message", message);
        return Tools.ok(out);
    }

    static CallToolResult runSwrlRules(ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange ex,
            boolean includeImports, boolean apply, int limit, long timeoutMs) {
        return runSwrlRules(ctx, ex, includeImports, apply, limit, timeoutMs, List.of(), false,
                SwrlTabPluginBridge.Owl2RlConfig.DEFAULT, null);
    }

    static CallToolResult runSwrlRules(ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange ex,
            boolean includeImports, boolean apply, int limit, long timeoutMs,
            List<String> draftRuleTexts, boolean strict) {
        return runSwrlRules(ctx, ex, includeImports, apply, limit, timeoutMs, draftRuleTexts, strict,
                SwrlTabPluginBridge.Owl2RlConfig.DEFAULT, null);
    }

    static CallToolResult runSwrlRules(ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange ex,
            boolean includeImports, boolean apply, int limit, long timeoutMs,
            List<String> draftRuleTexts, boolean strict,
            SwrlTabPluginBridge.Owl2RlConfig owl2RlConfig, Path externalBuiltInsDir) {
        SwrlTabPluginBridge.Owl2RlConfig effectiveOwl2Rl =
                owl2RlConfig == null ? SwrlTabPluginBridge.Owl2RlConfig.DEFAULT : owl2RlConfig;
        String externalDirKey = externalBuiltInsDir == null ? "" : externalBuiltInsDir.toString();
        PluginDiscoveryService discovery = ctx.pluginDiscovery();
        var resolvedOpt = discovery.resolve(SwrlTabPluginBridge.class);
        if (resolvedOpt.isEmpty()) {
            return Tools.error("SWRLTab plugin bridge is not registered.");
        }
        var resolved = resolvedOpt.get();
        BridgeProbeResult probe = resolved.probe();
        if (!probe.available()) {
            return unavailableSwrlResult(probe, apply);
        }

        boolean hasDrafts = draftRuleTexts != null && !draftRuleTexts.isEmpty();

        // Capture ontology fingerprint, rule count, optional parsed draft rules, and isolated snapshot(s).
        record SnapshotCapture(
                CacheKey cacheKey,
                SwrlTabPluginBridge.SwrlExecutionOutcome cachedOutcome,
                OWLOntology baselineSnapshot,
                OWLOntology draftSnapshot,
                List<SWRLRule> parsedDraftRules,
                int ruleCount,
                int draftCount,
                Set<OWLAxiom> activeAsserted) {
        }
        SnapshotCapture capture = ctx.access().compute(mm -> {
            OWLOntology active = mm.getActiveOntology();
            var rev = ctx.revisions().current(mm, null);
            int rules = includeImports
                    ? active.getImportsClosure().stream()
                            .mapToInt(o -> o.getAxiomCount(AxiomType.SWRL_RULE)).sum()
                    : active.getAxiomCount(AxiomType.SWRL_RULE);
            int closureAxioms = includeImports
                    ? active.getImportsClosure().stream().mapToInt(OWLOntology::getAxiomCount).sum()
                    : active.getAxiomCount();
            CacheKey key = new CacheKey(
                    String.valueOf(active.getOntologyID()),
                    rev.revision().semanticFingerprint(),
                    rev.revision().documentFingerprint(),
                    includeImports,
                    closureAxioms,
                    probe.bundleSymbolicName(),
                    probe.bundleVersion(),
                    effectiveOwl2Rl,
                    externalDirKey);
            SwrlTabPluginBridge.SwrlExecutionOutcome cached = ctx.swrlExecutionCache().get(key);
            OWLOntology baseSnap = cached != null
                    ? null
                    : discovery.invoker().cloneOntologySnapshot(active, includeImports);

            OWLOntology draftSnap = null;
            List<SWRLRule> parsedDrafts = List.of();
            if (hasDrafts) {
                List<SWRLRule> built = new ArrayList<>(draftRuleTexts.size());
                for (int i = 0; i < draftRuleTexts.size(); i++) {
                    String text = draftRuleTexts.get(i);
                    SWRLRule draftRule = RuleTools.buildRule(
                            mm, Map.of("rule", text), Set.of(), strict, Map.of());
                    if (strict) {
                        Set<OWLEntity> minted = PreviewTools.newEntities(
                                active.getImportsClosure(), draftRule.getAxiomWithoutAnnotations());
                        if (!minted.isEmpty()) {
                            throw ToolArgException.prevented(
                                    "Draft rule #" + (i + 1) + " references undeclared entity(ies) in strict mode: "
                                            + EntityRendering.renderMinted(mm, minted));
                        }
                    }
                    built.add(draftRule);
                }
                parsedDrafts = List.copyOf(built);
                draftSnap = discovery.invoker().cloneOntologySnapshot(active, includeImports);
                addRulesToSnapshot(draftSnap, parsedDrafts);
            }
            Set<OWLAxiom> asserted = Set.copyOf(active.getAxioms());
            return new SnapshotCapture(key, cached, baseSnap, draftSnap, parsedDrafts,
                    rules, parsedDrafts.size(), asserted);
        });

        final SwrlTabPluginBridge.SwrlExecutionOutcome baselineOutcome;
        long baselineElapsedMs = 0L;
        if (capture.cachedOutcome() != null) {
            baselineOutcome = capture.cachedOutcome();
        } else {
            try {
                baselineOutcome = resolved.bridge().executeSwrlRules(
                        resolved.context(), capture.baselineSnapshot(),
                        effectiveOwl2Rl, externalBuiltInsDir, timeoutMs);
                ctx.swrlExecutionCache().put(capture.cacheKey(), baselineOutcome);
                baselineElapsedMs = baselineOutcome.elapsedMs();
            } catch (OsgiBridgeInvoker.BridgeInvocationException failure) {
                if (!hasDrafts) {
                    return Tools.error("SWRLTab rule execution failed: " + failure.getMessage());
                }
                return Tools.error("Baseline SWRL execution failed before evaluating draft_rules: "
                        + failure.getMessage());
            }
        }

        if (hasDrafts) {
            SwrlTabPluginBridge.DraftEvaluationOutcome draftOutcome = resolved.bridge().evaluateDraftRules(
                    resolved.context(), capture.draftSnapshot(), capture.parsedDraftRules(),
                    baselineOutcome.inferredAxioms(), effectiveOwl2Rl, externalBuiltInsDir, timeoutMs);
            if (!draftOutcome.valid()) {
                return Tools.error("Draft SWRL rule evaluation failed: " + draftOutcome.error());
            }
            List<OWLAxiom> newAxioms = new ArrayList<>();
            int alreadyAssertedCount = 0;
            for (OWLAxiom ax : draftOutcome.totalInferredAxioms()) {
                if (capture.activeAsserted().contains(ax)) {
                    alreadyAssertedCount++;
                } else {
                    newAxioms.add(ax);
                }
            }
            Set<OWLAxiom> deltaSet = draftOutcome.draftDeltaAxioms();
            List<Map<String, Object>> renderedAll = ctx.access().compute(mm ->
                    renderInferredAxioms(mm, draftOutcome.totalInferredAxioms(), capture.activeAsserted(), limit));
            List<Map<String, Object>> renderedDelta = ctx.access().compute(mm ->
                    renderInferredAxioms(mm, deltaSet, capture.activeAsserted(), limit));
            List<Map<String, Object>> renderedInjected = ctx.access().compute(mm ->
                    renderInferredAxioms(mm, draftOutcome.injectedAxioms(), capture.activeAsserted(), limit));
            boolean truncated = draftOutcome.totalInferredAxioms().size() > renderedAll.size();
            String message = "Previewed " + capture.draftCount() + " draft SWRL rule(s) alongside "
                    + capture.ruleCount() + " existing rule(s) via " + draftOutcome.engineName()
                    + " (isolated snapshot; live ontology unchanged): "
                    + deltaSet.size() + " additional axiom(s) inferred by draft rule(s), "
                    + newAxioms.size() + " total new axiom(s).";

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("bridge_available", true);
            out.put("bridge", probe.toExecutionMap(draftOutcome.engineName(), draftOutcome.apiCalls()));
            out.put("executed", true);
            out.put("preview_only", true);
            out.put("applied", false);
            out.put("applied_count", 0);
            out.put("rule_count", capture.ruleCount() + capture.draftCount());
            out.put("total_inferred_count", draftOutcome.totalInferredAxioms().size());
            out.put("new_inferred_count", newAxioms.size());
            out.put("already_asserted_count", alreadyAssertedCount);
            out.put("returned_count", renderedAll.size());
            out.put("truncated", truncated);
            out.put("inferred_axioms", renderedAll);
            if (draftOutcome.importedRuleCount() >= 0) {
                out.put("imported_rule_count", draftOutcome.importedRuleCount());
            }
            out.put("injected_axiom_count", draftOutcome.injectedAxioms().size());
            if (!renderedInjected.isEmpty()) {
                out.put("injected_axioms", renderedInjected);
            }
            if (draftOutcome.owl2RlEnabledRuleCount() >= 0) {
                out.put("owl2rl_enabled_rule_count", draftOutcome.owl2RlEnabledRuleCount());
            }
            if (draftOutcome.owl2RlTotalRuleCount() >= 0) {
                out.put("owl2rl_total_rule_count", draftOutcome.owl2RlTotalRuleCount());
            }
            out.put("draft_rule_count", capture.draftCount());
            out.put("draft_delta_count", deltaSet.size());
            out.put("draft_new_axioms", renderedDelta);
            out.put("elapsed_ms", baselineElapsedMs + draftOutcome.elapsedMs());
            out.put("message", message);
            return Tools.ok(out);
        }

        final SwrlTabPluginBridge.SwrlExecutionOutcome outcome = baselineOutcome;
        final long reportedElapsedMs = baselineElapsedMs;

        List<OWLAxiom> newAxioms = new ArrayList<>();
        int alreadyAssertedCount = 0;
        for (OWLAxiom ax : outcome.inferredAxioms()) {
            if (capture.activeAsserted().contains(ax)) {
                alreadyAssertedCount++;
            } else {
                newAxioms.add(ax);
            }
        }

        int appliedCount = 0;
        if (apply && !newAxioms.isEmpty()) {
            CallToolResult writeResult = WriteTools.write(ctx, ex,
                    "apply " + newAxioms.size() + " SWRL-inferred axiom(s)", mm -> {
                        OWLOntology active = mm.getActiveOntology();
                        List<OWLOntologyChange> changes = new ArrayList<>();
                        for (OWLAxiom ax : newAxioms) {
                            if (!active.containsAxiom(ax)) {
                                changes.add(new AddAxiom(active, ax));
                            }
                        }
                        if (!changes.isEmpty()) {
                            mm.applyChanges(changes);
                        }
                        return Tools.json().put("applied_count", changes.size()).result();
                    });
            if (Boolean.TRUE.equals(writeResult.isError())) {
                return writeResult;
            }
            appliedCount = newAxioms.size();
        }

        List<Map<String, Object>> renderedRows = ctx.access().compute(mm ->
                renderInferredAxioms(mm, outcome.inferredAxioms(), capture.activeAsserted(), limit));
        List<Map<String, Object>> renderedInjected = ctx.access().compute(mm ->
                renderInferredAxioms(mm, outcome.injectedAxioms(), capture.activeAsserted(), limit));
        boolean truncated = outcome.inferredAxioms().size() > renderedRows.size();
        String message = apply
                ? "Executed " + capture.ruleCount() + " SWRL rule(s) via " + outcome.engineName()
                        + " and applied " + appliedCount + " new axiom(s) to the active ontology."
                : "Previewed " + capture.ruleCount() + " SWRL rule(s) via " + outcome.engineName()
                        + " (isolated snapshot; live ontology unchanged): "
                        + newAxioms.size() + " new axiom(s), "
                        + alreadyAssertedCount + " already asserted.";

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bridge_available", true);
        out.put("bridge", probe.toExecutionMap(outcome.engineName(), outcome.apiCalls()));
        out.put("executed", true);
        out.put("preview_only", !apply);
        out.put("applied", apply && appliedCount > 0);
        out.put("applied_count", appliedCount);
        out.put("rule_count", capture.ruleCount());
        out.put("total_inferred_count", outcome.inferredAxioms().size());
        out.put("new_inferred_count", newAxioms.size());
        out.put("already_asserted_count", alreadyAssertedCount);
        out.put("returned_count", renderedRows.size());
        out.put("truncated", truncated);
        out.put("inferred_axioms", renderedRows);
        if (outcome.importedRuleCount() >= 0) {
            out.put("imported_rule_count", outcome.importedRuleCount());
        }
        out.put("injected_axiom_count", outcome.injectedAxioms().size());
        if (!renderedInjected.isEmpty()) {
            out.put("injected_axioms", renderedInjected);
        }
        if (outcome.owl2RlEnabledRuleCount() >= 0) {
            out.put("owl2rl_enabled_rule_count", outcome.owl2RlEnabledRuleCount());
        }
        if (outcome.owl2RlTotalRuleCount() >= 0) {
            out.put("owl2rl_total_rule_count", outcome.owl2RlTotalRuleCount());
        }
        out.put("elapsed_ms", reportedElapsedMs);
        out.put("message", message);
        return Tools.ok(out);
    }

    static CallToolResult runSqwrlQuery(ToolContext ctx, String queryName, String queryText,
            boolean includeImports, int limit, long timeoutMs) {
        return runSqwrlQuery(ctx, queryName, queryText, includeImports, limit,
                SwrlTabPluginBridge.Owl2RlConfig.DEFAULT, null, timeoutMs);
    }

    static CallToolResult runSqwrlQuery(ToolContext ctx, String queryName, String queryText,
            boolean includeImports, int limit, SwrlTabPluginBridge.Owl2RlConfig owl2RlConfig,
            Path externalBuiltInsDir, long timeoutMs) {
        PluginDiscoveryService discovery = ctx.pluginDiscovery();
        var resolvedOpt = discovery.resolve(SwrlTabPluginBridge.class);
        if (resolvedOpt.isEmpty()) {
            return Tools.error("SWRLTab plugin bridge is not registered.");
        }
        var resolved = resolvedOpt.get();
        BridgeProbeResult probe = resolved.probe();
        if (!probe.available()) {
            return unavailableSqwrlResult(probe, queryName);
        }

        OWLOntology snapshot = ctx.access().compute(mm ->
                discovery.invoker().cloneOntologySnapshot(mm.getActiveOntology(), includeImports));

        final SwrlTabPluginBridge.SqwrlExecutionOutcome outcome;
        try {
            outcome = resolved.bridge().executeSqwrlQuery(
                    resolved.context(), snapshot, queryName, queryText, limit,
                    owl2RlConfig, externalBuiltInsDir, timeoutMs);
        } catch (OsgiBridgeInvoker.BridgeInvocationException failure) {
            return Tools.error("SQWRL query execution failed: " + failure.getMessage());
        }

        List<Map<String, Object>> rowMaps = new ArrayList<>(outcome.rows().size());
        for (List<SwrlTabPluginBridge.SqwrlCell> row : outcome.rows()) {
            Map<String, Object> rowObj = new LinkedHashMap<>();
            rowObj.put("cells", row.stream().map(SwrlTabPluginBridge.SqwrlCell::toMap).toList());
            rowMaps.add(rowObj);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bridge_available", true);
        out.put("bridge", probe.toExecutionMap(outcome.engineName(), outcome.apiCalls()));
        out.put("executed", true);
        out.put("query_name", outcome.queryName());
        out.put("columns", outcome.columns());
        out.put("row_count", outcome.totalRows());
        out.put("returned_rows", rowMaps.size());
        out.put("truncated", outcome.truncated());
        out.put("rows", rowMaps);
        out.put("elapsed_ms", outcome.elapsedMs());
        out.put("message", "Executed SQWRL query '" + outcome.queryName() + "' via "
                + outcome.engineName() + ": " + outcome.totalRows() + " row(s).");
        return Tools.ok(out);
    }

    static CallToolResult listSqwrlQueries(ToolContext ctx, boolean includeImports,
            Path externalBuiltInsDir, long timeoutMs) {
        PluginDiscoveryService discovery = ctx.pluginDiscovery();
        var resolvedOpt = discovery.resolve(SwrlTabPluginBridge.class);
        if (resolvedOpt.isEmpty()) {
            return Tools.error("SWRLTab plugin bridge is not registered.");
        }
        var resolved = resolvedOpt.get();
        BridgeProbeResult probe = resolved.probe();
        if (!probe.available()) {
            return unavailableSqwrlResult(probe, null);
        }
        long startNanos = System.nanoTime();
        OWLOntology snapshot = ctx.access().compute(mm ->
                discovery.invoker().cloneOntologySnapshot(mm.getActiveOntology(), includeImports));
        final List<SwrlTabPluginBridge.SqwrlQueryInfo> queries;
        try {
            queries = resolved.bridge().listSqwrlQueries(
                    resolved.context(), snapshot, externalBuiltInsDir, timeoutMs);
        } catch (OsgiBridgeInvoker.BridgeInvocationException failure) {
            return Tools.error("Failed to list SQWRL queries: " + failure.getMessage());
        }
        long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        List<Map<String, Object>> queryMaps = queries.stream()
                .map(SwrlTabPluginBridge.SqwrlQueryInfo::toMap).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bridge_available", true);
        out.put("bridge", probe.toExecutionMap("SQWRLQueryEngine",
                List.of("SWRLAPIFactory.createSQWRLQueryEngine(OWLOntology)",
                        "SQWRLQueryEngine.getSQWRLQueries()")));
        out.put("executed", false);
        out.put("query_name", null);
        out.put("columns", List.of());
        out.put("row_count", 0);
        out.put("returned_rows", 0);
        out.put("truncated", false);
        out.put("rows", List.of());
        out.put("available_queries", queryMaps);
        out.put("elapsed_ms", elapsedMs);
        out.put("message", "Discovered " + queryMaps.size() + " stored SQWRL query(ies) in the ontology.");
        return Tools.ok(out);
    }

    static CallToolResult listSwrlBuiltIns(ToolContext ctx, String prefix, String query,
            int limit, long timeoutMs) {
        return listSwrlBuiltIns(ctx, prefix, query, limit, null, false, timeoutMs);
    }

    static CallToolResult listSwrlBuiltIns(ToolContext ctx, String prefix, String query,
            int limit, Path externalBuiltInsDir, boolean includeOwl2Rl, long timeoutMs) {
        PluginDiscoveryService discovery = ctx.pluginDiscovery();
        var resolvedOpt = discovery.resolve(SwrlTabPluginBridge.class);
        if (resolvedOpt.isEmpty()) {
            return Tools.error("SWRLTab plugin bridge is not registered.");
        }
        var resolved = resolvedOpt.get();
        BridgeProbeResult probe = resolved.probe();
        if (!probe.available()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("bridge_available", false);
            out.put("bridge", probe.toExecutionMap(null, List.of()));
            out.put("total_count", 0);
            out.put("filtered_count", 0);
            out.put("returned_count", 0);
            out.put("truncated", false);
            out.put("prefix_counts", Map.of());
            out.put("standard_prefixes", SwrlVocabulary.BUILTIN_PREFIXES);
            out.put("built_ins", List.of());
            out.put("elapsed_ms", 0);
            out.put("message", "Cannot list live SWRL built-ins: " + probe.detail());
            return Tools.ok(out);
        }
        final SwrlTabPluginBridge.BuiltInCatalogOutcome outcome;
        SwrlTabPluginBridge.Owl2RlCatalogOutcome owl2RlOutcome = null;
        try {
            outcome = resolved.bridge().listBuiltIns(
                    resolved.context(), prefix, query, limit, externalBuiltInsDir, timeoutMs);
            if (includeOwl2Rl) {
                owl2RlOutcome = resolved.bridge().inspectOwl2Rl(resolved.context(), timeoutMs);
            }
        } catch (OsgiBridgeInvoker.BridgeInvocationException failure) {
            return Tools.error("Failed to list SWRL built-ins from SWRLTab: " + failure.getMessage());
        }
        List<String> allApiCalls = new ArrayList<>(outcome.apiCalls());
        if (owl2RlOutcome != null) {
            allApiCalls.addAll(owl2RlOutcome.apiCalls());
        }
        List<Map<String, Object>> items = outcome.builtIns().stream()
                .map(SwrlTabPluginBridge.BuiltInEntry::toMap).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bridge_available", true);
        out.put("bridge", probe.toExecutionMap("SWRLBuiltInLibraryManager", List.copyOf(allApiCalls)));
        out.put("total_count", outcome.totalCount());
        out.put("filtered_count", outcome.filteredCount());
        out.put("returned_count", items.size());
        out.put("truncated", outcome.truncated());
        out.put("prefix_counts", outcome.prefixCounts());
        out.put("standard_prefixes", SwrlVocabulary.BUILTIN_PREFIXES);
        out.put("built_ins", items);
        if (owl2RlOutcome != null) {
            out.put("owl2rl", owl2RlOutcome.toMap());
        }
        out.put("elapsed_ms", outcome.elapsedMs());
        out.put("message", "Listed " + items.size() + " of " + outcome.filteredCount()
                + " matching SWRL built-in(s) (" + outcome.totalCount() + " total registered)"
                + (owl2RlOutcome != null
                        ? " and " + owl2RlOutcome.totalRules() + " OWL 2 RL rule(s)."
                        : "."));
        return Tools.ok(out);
    }

    /**
     * Parse a SWRL rule or SQWRL query text via SWRLTab's official {@code SWRLParser} over an
     * isolated snapshot without mutating the live ontology.
     */
    static SWRLRule parseRuleWithSwrlApi(ToolContext ctx, String ruleText, String ruleName,
            String comment, boolean enabled, boolean includeImports,
            Path externalBuiltInsDir, long timeoutMs) {
        PluginDiscoveryService discovery = ctx.pluginDiscovery();
        var resolvedOpt = discovery.resolve(SwrlTabPluginBridge.class);
        if (resolvedOpt.isEmpty() || !resolvedOpt.get().probe().available()) {
            String detail = resolvedOpt.isEmpty()
                    ? "SWRLTab plugin bridge is not registered."
                    : resolvedOpt.get().probe().detail();
            throw ToolArgException.prevented(
                    "SWRLAPI parser is unavailable: " + detail);
        }
        var resolved = resolvedOpt.get();
        OWLOntology snapshot = ctx.access().compute(mm ->
                discovery.invoker().cloneOntologySnapshot(mm.getActiveOntology(), includeImports));
        try {
            return resolved.bridge().parseRuleWithSwrlApi(
                    resolved.context(), snapshot, ruleText, ruleName, comment, enabled,
                    externalBuiltInsDir, timeoutMs);
        } catch (OsgiBridgeInvoker.BridgeInvocationException failure) {
            throw ToolArgException.prevented("SWRLAPI parser rejected rule: " + failure.getMessage());
        }
    }

    /**
     * Evaluate a candidate added/updated SWRL rule over an isolated snapshot without mutating the
     * live ontology. Used by {@code add_rule(dry_run=true)} and {@code update_rule(dry_run=true)}
     * to catch SWRLAPI/Drools built-in/arity errors and preview the pure inference delta.
     */
    static Map<String, Object> evaluateDraftRulePreview(ToolContext ctx, SWRLRule candidateRule,
            SWRLRule replacedRule, boolean includeImports, int limit, long timeoutMs) {
        return evaluateDraftRulePreview(ctx, candidateRule, replacedRule, includeImports, limit,
                SwrlTabPluginBridge.Owl2RlConfig.DEFAULT, null, timeoutMs);
    }

    static Map<String, Object> evaluateDraftRulePreview(ToolContext ctx, SWRLRule candidateRule,
            SWRLRule replacedRule, boolean includeImports, int limit,
            SwrlTabPluginBridge.Owl2RlConfig owl2RlConfig, Path externalBuiltInsDir, long timeoutMs) {
        SwrlTabPluginBridge.Owl2RlConfig effectiveOwl2Rl =
                owl2RlConfig == null ? SwrlTabPluginBridge.Owl2RlConfig.DEFAULT : owl2RlConfig;
        String externalDirKey = externalBuiltInsDir == null ? "" : externalBuiltInsDir.toString();
        PluginDiscoveryService discovery = ctx.pluginDiscovery();
        var resolvedOpt = discovery.resolve(SwrlTabPluginBridge.class);
        if (resolvedOpt.isEmpty()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("bridge_available", false);
            out.put("executed", false);
            out.put("message", "SWRLTab plugin bridge is not registered.");
            return out;
        }
        var resolved = resolvedOpt.get();
        BridgeProbeResult probe = resolved.probe();
        if (!probe.available()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("bridge_available", false);
            out.put("bridge", probe.toExecutionMap(null, List.of()));
            out.put("executed", false);
            out.put("message", "Skipped Drools execution preview: " + probe.detail());
            return out;
        }

        record PreviewCapture(
                CacheKey cacheKey,
                SwrlTabPluginBridge.SwrlExecutionOutcome cachedBaseline,
                OWLOntology baselineSnapshot,
                OWLOntology candidateSnapshot,
                Set<OWLAxiom> activeAsserted) {
        }
        PreviewCapture capture = ctx.access().compute(mm -> {
            OWLOntology active = mm.getActiveOntology();
            var rev = ctx.revisions().current(mm, null);
            int closureAxioms = includeImports
                    ? active.getImportsClosure().stream().mapToInt(OWLOntology::getAxiomCount).sum()
                    : active.getAxiomCount();
            CacheKey key = new CacheKey(
                    String.valueOf(active.getOntologyID()),
                    rev.revision().semanticFingerprint(),
                    rev.revision().documentFingerprint(),
                    includeImports,
                    closureAxioms,
                    probe.bundleSymbolicName(),
                    probe.bundleVersion(),
                    effectiveOwl2Rl,
                    externalDirKey);
            SwrlTabPluginBridge.SwrlExecutionOutcome cached = ctx.swrlExecutionCache().get(key);
            OWLOntology baseSnap = cached != null
                    ? null
                    : discovery.invoker().cloneOntologySnapshot(active, includeImports);
            OWLOntology candSnap = discovery.invoker().cloneOntologySnapshot(active, includeImports);
            OWLOntologyManager candMgr = candSnap.getOWLOntologyManager();
            if (replacedRule != null) {
                candMgr.applyChange(new RemoveAxiom(candSnap, replacedRule));
            }
            addRulesToSnapshot(candSnap, List.of(candidateRule));
            return new PreviewCapture(key, cached, baseSnap, candSnap, Set.copyOf(active.getAxioms()));
        });

        Set<OWLAxiom> baselineInferred = Set.of();
        long baselineElapsedMs = 0L;
        if (capture.cachedBaseline() != null) {
            baselineInferred = capture.cachedBaseline().inferredAxioms();
        } else {
            try {
                SwrlTabPluginBridge.SwrlExecutionOutcome baseOut = resolved.bridge().executeSwrlRules(
                        resolved.context(), capture.baselineSnapshot(),
                        effectiveOwl2Rl, externalBuiltInsDir, timeoutMs);
                ctx.swrlExecutionCache().put(capture.cacheKey(), baseOut);
                baselineInferred = baseOut.inferredAxioms();
                baselineElapsedMs = baseOut.elapsedMs();
            } catch (OsgiBridgeInvoker.BridgeInvocationException ignoredBaselineFailure) {
                // Baseline ontology may already contain a broken rule; still evaluate the candidate snapshot.
            }
        }

        SwrlTabPluginBridge.DraftEvaluationOutcome eval = resolved.bridge().evaluateDraftRules(
                resolved.context(), capture.candidateSnapshot(), List.of(candidateRule),
                baselineInferred, effectiveOwl2Rl, externalBuiltInsDir, timeoutMs);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bridge_available", true);
        out.put("bridge", probe.toExecutionMap(eval.engineName(), eval.apiCalls()));
        out.put("executed", true);
        out.put("engine_valid", eval.valid());
        if (!eval.valid()) {
            out.put("engine_error", eval.error());
            out.put("total_inferred_count", 0);
            out.put("draft_delta_count", 0);
            out.put("injected_axiom_count", 0);
            out.put("returned_count", 0);
            out.put("truncated", false);
            out.put("draft_new_axioms", List.of());
            out.put("elapsed_ms", baselineElapsedMs + eval.elapsedMs());
            out.put("message", "SWRLTab engine rejected candidate rule: " + eval.error());
            return out;
        }
        List<Map<String, Object>> deltaRows = ctx.access().compute(mm ->
                renderInferredAxioms(mm, eval.draftDeltaAxioms(), capture.activeAsserted(), limit));
        List<Map<String, Object>> injectedRows = ctx.access().compute(mm ->
                renderInferredAxioms(mm, eval.injectedAxioms(), capture.activeAsserted(), limit));
        boolean truncated = eval.draftDeltaAxioms().size() > deltaRows.size();
        out.put("total_inferred_count", eval.totalInferredAxioms().size());
        out.put("draft_delta_count", eval.draftDeltaAxioms().size());
        out.put("injected_axiom_count", eval.injectedAxioms().size());
        if (eval.importedRuleCount() >= 0) {
            out.put("imported_rule_count", eval.importedRuleCount());
        }
        if (eval.owl2RlEnabledRuleCount() >= 0) {
            out.put("owl2rl_enabled_rule_count", eval.owl2RlEnabledRuleCount());
        }
        if (eval.owl2RlTotalRuleCount() >= 0) {
            out.put("owl2rl_total_rule_count", eval.owl2RlTotalRuleCount());
        }
        out.put("returned_count", deltaRows.size());
        out.put("truncated", truncated);
        out.put("draft_new_axioms", deltaRows);
        if (!injectedRows.isEmpty()) {
            out.put("injected_axioms", injectedRows);
        }
        out.put("elapsed_ms", baselineElapsedMs + eval.elapsedMs());
        out.put("message", "Isolated preview via " + eval.engineName() + " succeeded: "
                + eval.draftDeltaAxioms().size() + " additional axiom(s) inferred by this rule.");
        return out;
    }

    private static void addRulesToSnapshot(OWLOntology snapshot, List<SWRLRule> rules) {
        OWLOntologyManager mgr = snapshot.getOWLOntologyManager();
        var df = mgr.getOWLDataFactory();
        List<OWLOntologyChange> changes = new ArrayList<>();
        for (SWRLRule rule : rules) {
            changes.add(new AddAxiom(snapshot, rule));
            for (OWLEntity entity : rule.getSignature()) {
                if (!entity.isBuiltIn() && !snapshot.isDeclared(entity, Imports.INCLUDED)) {
                    changes.add(new AddAxiom(snapshot, df.getOWLDeclarationAxiom(entity)));
                }
            }
        }
        if (!changes.isEmpty()) {
            mgr.applyChanges(changes);
        }
    }

    private static List<Map<String, Object>> renderInferredAxioms(OWLModelManager mm,
            Set<OWLAxiom> inferred, Set<OWLAxiom> activeAsserted, int limit) {
        List<Map<String, Object>> rows = new ArrayList<>(inferred.size());
        for (OWLAxiom ax : inferred) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("axiom_type", ax.getAxiomType().getName());
            row.put("rendering", Tools.renderObject(mm, ax));
            row.put("already_asserted", activeAsserted.contains(ax));
            rows.add(row);
        }
        rows.sort(Comparator.comparing((Map<String, Object> r) -> (Boolean) r.get("already_asserted"))
                .thenComparing(r -> String.valueOf(r.get("axiom_type")))
                .thenComparing(r -> String.valueOf(r.get("rendering"))));
        return rows.size() > limit ? List.copyOf(rows.subList(0, limit)) : List.copyOf(rows);
    }

    private static CallToolResult unavailableSwrlResult(BridgeProbeResult probe, boolean apply) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bridge_available", false);
        out.put("bridge", probe.toExecutionMap(null, List.of()));
        out.put("executed", false);
        out.put("preview_only", !apply);
        out.put("applied", false);
        out.put("applied_count", 0);
        out.put("rule_count", 0);
        out.put("total_inferred_count", 0);
        out.put("new_inferred_count", 0);
        out.put("already_asserted_count", 0);
        out.put("returned_count", 0);
        out.put("truncated", false);
        out.put("inferred_axioms", List.of());
        out.put("elapsed_ms", 0);
        out.put("message", "Cannot execute SWRL rules: " + probe.detail());
        return Tools.ok(out);
    }

    private static CallToolResult unavailableSqwrlResult(BridgeProbeResult probe, String queryName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bridge_available", false);
        out.put("bridge", probe.toExecutionMap(null, List.of()));
        out.put("executed", false);
        out.put("query_name", queryName);
        out.put("columns", List.of());
        out.put("row_count", 0);
        out.put("returned_rows", 0);
        out.put("truncated", false);
        out.put("rows", List.of());
        out.put("elapsed_ms", 0);
        out.put("message", "Cannot execute SQWRL query: " + probe.detail());
        return Tools.ok(out);
    }
}
