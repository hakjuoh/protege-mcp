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

import io.github.hakjuoh.protege_mcp.contracts.PluginBridgeToolSchemas;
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
            boolean strict = Tools.optBool(a, "strict", false);
            int limit = Math.max(1, Math.min(1000, Tools.optInt(a, "limit", 200)));
            long timeoutMs = Math.max(100L, Math.min(300_000L, Tools.optInt(a, "timeout_ms", DEFAULT_TIMEOUT_MS)));
            List<String> draftRuleTexts = Tools.stringList(a, "draft_rules");
            SwrlTabPluginBridge.Owl2RlConfig owl2Rl = parseOwl2RlConfig(a);
            Path externalDir = parseExternalBuiltInsDir(a);
            if (!draftRuleTexts.isEmpty() && apply) {
                throw ToolArgException.prevented(
                        "Cannot set apply=true when evaluating draft_rules; draft evaluation is preview-only. "
                                + "Add approved rules with add_rule first, then run run_swrl_rules with apply=true.");
            }
            if (apply) {
                DirectAccessPolicy.requireCapability(ex, Capability.ONTOLOGY_CURATE.value());
                CallToolResult denied = WriteTools.checkWriteAllowed(
                        ctx, ex, "apply SWRL-inferred axioms to the active ontology");
                if (denied != null) {
                    return denied;
                }
            }
            return runSwrlRules(ctx, ex, includeImports, apply, limit, timeoutMs,
                    draftRuleTexts, strict, owl2Rl, externalDir);
        });

        tools.tool(PluginBridgeToolSchemas.TOOL_RUN_SQWRL_QUERY, (ex, req) -> {
            Map<String, Object> a = Tools.args(req);
            boolean listQueries = Tools.optBool(a, "list_queries", false);
            String query = Tools.optString(a, "query");
            String queryName = Tools.optString(a, "query_name");
            if (!listQueries && query == null && queryName == null) {
                throw new ToolArgException(
                        "Provide 'query' (ad-hoc SQWRL query text), 'query_name' (existing query in the ontology), "
                                + "or set list_queries=true to list stored SQWRL queries.");
            }
            boolean includeImports = Tools.optBool(a, "include_imports", true);
            int limit = Math.max(1, Math.min(1000, Tools.optInt(a, "limit", 100)));
            long timeoutMs = Math.max(100L, Math.min(300_000L, Tools.optInt(a, "timeout_ms", DEFAULT_TIMEOUT_MS)));
            SwrlTabPluginBridge.Owl2RlConfig owl2Rl = parseOwl2RlConfig(a);
            Path externalDir = parseExternalBuiltInsDir(a);
            if (listQueries) {
                return listSqwrlQueries(ctx, includeImports, externalDir, timeoutMs);
            }
            return runSqwrlQuery(ctx, queryName, query, includeImports, limit, owl2Rl, externalDir, timeoutMs);
        });

        tools.tool(PluginBridgeToolSchemas.TOOL_LIST_SWRL_BUILTINS, (ex, req) -> {
            Map<String, Object> a = Tools.args(req);
            String prefix = Tools.optString(a, "prefix");
            String query = Tools.optString(a, "query");
            int limit = Math.max(1, Math.min(1000, Tools.optInt(a, "limit", 200)));
            long timeoutMs = Math.max(100L, Math.min(300_000L, Tools.optInt(a, "timeout_ms", 30_000)));
            Path externalDir = parseExternalBuiltInsDir(a);
            boolean includeOwl2Rl = Tools.optBool(a, "include_owl2rl", false);
            return listSwrlBuiltIns(ctx, prefix, query, limit, externalDir, includeOwl2Rl, timeoutMs);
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
