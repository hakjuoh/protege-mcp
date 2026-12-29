package io.github.hakjuoh.protege_mcp.tools;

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
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;

import io.github.hakjuoh.protege_mcp.contracts.PluginBridgeToolSchemas;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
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
            String bundleVersion) {
    }

    private PluginBridgeTools() {
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool(PluginBridgeToolSchemas.TOOL_LIST_PLUGINS, (ex, req) -> {
            Map<String, Object> a = Tools.args(req);
            boolean includeSystem = Tools.optBool(a, "include_system_bundles", false);
            String bridgeId = Tools.optString(a, "bridge_id");
            return listPlugins(ctx.pluginDiscovery(), includeSystem, bridgeId);
        });

        tools.tool(PluginBridgeToolSchemas.TOOL_RUN_SWRL_RULES, (ex, req) -> {
            Map<String, Object> a = Tools.args(req);
            boolean includeImports = Tools.optBool(a, "include_imports", true);
            boolean apply = Tools.optBool(a, "apply", false);
            int limit = Math.max(1, Math.min(1000, Tools.optInt(a, "limit", 200)));
            long timeoutMs = Math.max(100L, Math.min(300_000L, Tools.optInt(a, "timeout_ms", DEFAULT_TIMEOUT_MS)));
            if (apply) {
                DirectAccessPolicy.requireCapability(ex, Capability.ONTOLOGY_CURATE.value());
                CallToolResult denied = WriteTools.checkWriteAllowed(
                        ctx, ex, "apply SWRL-inferred axioms to the active ontology");
                if (denied != null) {
                    return denied;
                }
            }
            return runSwrlRules(ctx, ex, includeImports, apply, limit, timeoutMs);
        });

        tools.tool(PluginBridgeToolSchemas.TOOL_RUN_SQWRL_QUERY, (ex, req) -> {
            Map<String, Object> a = Tools.args(req);
            String query = Tools.optString(a, "query");
            String queryName = Tools.optString(a, "query_name");
            if (query == null && queryName == null) {
                throw new ToolArgException(
                        "Provide either 'query' (ad-hoc SQWRL query text) or 'query_name' (existing query in the ontology).");
            }
            boolean includeImports = Tools.optBool(a, "include_imports", true);
            int limit = Math.max(1, Math.min(1000, Tools.optInt(a, "limit", 100)));
            long timeoutMs = Math.max(100L, Math.min(300_000L, Tools.optInt(a, "timeout_ms", DEFAULT_TIMEOUT_MS)));
            return runSqwrlQuery(ctx, queryName, query, includeImports, limit, timeoutMs);
        });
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

        // Capture ontology fingerprint, rule count, and (on cache miss) detached snapshot on the Protégé model thread.
        record SnapshotCapture(
                CacheKey cacheKey,
                SwrlTabPluginBridge.SwrlExecutionOutcome cachedOutcome,
                OWLOntology snapshot,
                int ruleCount,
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
                    probe.bundleVersion());
            SwrlTabPluginBridge.SwrlExecutionOutcome cached = ctx.swrlExecutionCache().get(key);
            OWLOntology snap = cached != null
                    ? null
                    : discovery.invoker().cloneOntologySnapshot(active, includeImports);
            Set<OWLAxiom> asserted = Set.copyOf(active.getAxioms());
            return new SnapshotCapture(key, cached, snap, rules, asserted);
        });

        final SwrlTabPluginBridge.SwrlExecutionOutcome outcome;
        final long reportedElapsedMs;
        if (capture.cachedOutcome() != null) {
            outcome = capture.cachedOutcome();
            reportedElapsedMs = 0L;
        } else {
            try {
                outcome = resolved.bridge().executeSwrlRules(
                        resolved.context(), capture.snapshot(), timeoutMs);
                ctx.swrlExecutionCache().put(capture.cacheKey(), outcome);
                reportedElapsedMs = outcome.elapsedMs();
            } catch (OsgiBridgeInvoker.BridgeInvocationException failure) {
                return Tools.error("SWRLTab rule execution failed: " + failure.getMessage());
            }
        }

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
        out.put("elapsed_ms", reportedElapsedMs);
        out.put("message", message);
        return Tools.ok(out);
    }

    static CallToolResult runSqwrlQuery(ToolContext ctx, String queryName, String queryText,
            boolean includeImports, int limit, long timeoutMs) {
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
                    resolved.context(), snapshot, queryName, queryText, limit, timeoutMs);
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
