package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.protege.editor.owl.model.OWLModelManager;

import io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionService;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.QcReportObfuscator;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.server.McpSyncServerExchange;

/**
 * The competency-question suite (F3): a re-runnable requirements suite over the active ontology. CQs pair
 * an executable SPARQL query with an expected result (the pass condition); {@code run} re-checks them all
 * against one shared snapshot, so a curation edit that quietly breaks a requirement is caught the way a
 * unit test catches a regression.
 *
 * <p>CQs may already be stored under different conventions and there is no single standard format, so
 * {@code list} detects the convention(s), {@code add}/{@code remove} operate in a chosen one (see
 * {@link CqStores} for the selection precedence), and {@code run} is convention-agnostic. Every write is
 * gated by {@code checkWriteAllowed}; file conventions write next to the ontology document, and the
 * {@code ontology-annotations} fallback writes inside the ontology (one undoable change).
 */
public final class CompetencyQuestionTools {

    private CompetencyQuestionTools() {
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("add_competency_question",
                (ex, req) -> addCq(ctx, ex, Tools.args(req), lazyRules(ctx, ex)));

        tools.tool("list_competency_questions",
                (ex, req) -> {
                    authorizeSidecars(ctx, lazyRules(ctx, ex), false);
                    Map<String, Object> args = Tools.args(req);
                    return ctx.access().compute(mm -> listCq(mm, args));
                });
        tools.tool("remove_competency_question",
                (ex, req) -> removeCq(ctx, ex, Tools.args(req), lazyRules(ctx, ex)));

        tools.tool("run_competency_questions",
                (ex, req) -> {
                    authorizeSidecars(ctx, lazyRules(ctx, ex), false);
                    return runCq(ctx, Tools.args(req));
                });
    }

    // ================================================================== add

    private static CallToolResult addCq(ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            Map<String, Object> a, Supplier<DirectAccessPolicy.Rules> rules) {
        String query = Tools.optString(a, "query");
        String status = Tools.optString(a, "status");
        String type = Tools.optString(a, "type");
        boolean isDraft = "draft".equalsIgnoreCase(status)
                || ((query == null || query.isBlank()) && "Scoping".equalsIgnoreCase(type));
        if (!isDraft && (query == null || query.isBlank())) {
            throw new ToolArgException("Missing required argument: query (unless status='draft' or type='Scoping').");
        }
        String convention = Tools.optString(a, "convention");
        String suiteId = Tools.optString(a, "suite");
        // Compute #1 (read-only): resolve which store + path so the consent prompt can name it.
        String[] resolved = ctx.access().compute(mm -> {
            CqContext c = CqContext.of(mm);
            if (suiteId != null) {
                return resolveSuiteTarget(c, suiteId, convention);
            }
            CqStore store = CqStores.selectForWrite(c, convention);
            return new String[] {store.conventionId(), describeTarget(store, c)};
        });
        String conv = resolved[0];
        String target = resolved[1];
        authorizeConventionTarget(ctx, rules, conv, true);
        CallToolResult denied = WriteTools.checkWriteAllowed(ctx, exchange,
                "add competency question to " + target + " (" + conv + ")");
        if (denied != null) {
            return denied;
        }
        // Compute #2: build + write, using the SAME store resolved above.
        return ctx.access().compute(mm -> {
            CqContext c = CqContext.of(mm);
            CqStore store = CqStores.byId(conv);
            CompetencyQuestion cq = build(a, query, store, c);
            CompetencyQuestion.validate(cq);
            store.upsert(c, cq);
            return Tools.json()
                    .put("added", cq.toReportJson())
                    .put("convention", conv)
                    .put("target", describeTarget(store, c))
                    .result();
        });
    }

    private static String[] resolveSuiteTarget(CqContext c, String suiteId, String convention) {
        if (c.documentFolder() == null) {
            throw new ToolArgException("Suite targeting requires a saved ontology document.");
        }
        io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy =
                io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(
                        null, c.documentFolder().toPath().resolve("ontology.owl"));
        if (policy == null || !policy.loaded() || !policy.valid()) {
            throw new ToolArgException("Suite targeting requires a valid loaded project policy.");
        }
        Object rawValidation = policy.effective().get("validation");
        if (rawValidation instanceof Map<?, ?> validation
                && validation.get("competency_questions") instanceof Map<?, ?> cqs
                && cqs.get("suites") instanceof List<?> suites) {
            for (Object item : suites) {
                if (item instanceof Map<?, ?> m && suiteId.equals(String.valueOf(m.get("id")))) {
                    String suiteConv = m.get("convention") == null ? convention : String.valueOf(m.get("convention"));
                    CqStore store = CqStores.byId(suiteConv == null ? Cq.CONV_ROBOT : suiteConv);
                    return new String[] {store.conventionId(), describeTarget(store, c)};
                }
            }
        }
        throw new ToolArgException("Unknown competency-question suite '" + suiteId
                + "' in active project policy.");
    }

    private static CompetencyQuestion build(Map<String, Object> a, String query, CqStore store,
            CqContext c) {
        CompetencyQuestion cq = new CompetencyQuestion();
        cq.query = query;
        cq.text = Tools.optString(a, "text");
        cq.type = Tools.optString(a, "type");
        String lang = Tools.optString(a, "query_lang");
        cq.queryLang = lang == null ? "sparql" : lang;
        cq.includeInferred = Tools.optBool(a, "include_inferred", true);
        cq.expected = Expectation.fromObject(a.get("expected"));
        cq.tags = Tools.stringList(a, "tags");
        cq.sourceDoc = Tools.optString(a, "source_doc");
        cq.stakeholder = Tools.optString(a, "stakeholder");
        cq.relatedEntities = Tools.stringList(a, "related_entities");
        cq.tier = Tools.optString(a, "tier");
        if (cq.tier == null) cq.tier = "release";
        cq.graphMode = Tools.optString(a, "graph_mode");
        if (cq.graphMode == null) cq.graphMode = "auto";
        cq.suite = Tools.optString(a, "suite");
        cq.domain = Tools.optString(a, "domain");
        cq.status = Tools.optString(a, "status");
        if (cq.status == null) {
            cq.status = (query == null || query.isBlank()) && "Scoping".equalsIgnoreCase(cq.type)
                    ? "draft" : "active";
        }
        cq.id = Tools.optString(a, "id");
        if (cq.id == null) {
            cq.id = nextId(store, c);
        }
        cq.convention = store.conventionId();
        return cq;
    }

    /**
     * Mint "CQ-N" using the next free numeric suffix among EVERY id the store holds — including entries that
     * failed to load (e.g. status "retired"), which upserts would otherwise overwrite by id.
     */
    private static String nextId(CqStore store, CqContext c) {
        int max = 0;
        java.util.List<String> ids = new java.util.ArrayList<>(store.existingIds(c));
        for (CompetencyQuestion cq : store.load(c).ok) {
            ids.add(cq.id);
        }
        for (String id : ids) {
            if (id != null && id.startsWith("CQ-")) {
                try {
                    max = Math.max(max, Integer.parseInt(id.substring(3)));
                } catch (NumberFormatException ignored) {
                    // non-numeric suffix — ignore for auto-numbering
                }
            }
        }
        return "CQ-" + (max + 1);
    }

    // ================================================================== list

    private static CallToolResult listCq(OWLModelManager mm) {
        return listCq(mm, Map.of());
    }

    private static CallToolResult listCq(OWLModelManager mm, Map<String, Object> a) {
        List<String> filterTags = Tools.stringList(a, "tags");
        String filterTier = Tools.optString(a, "tier");
        String filterType = Tools.optString(a, "type");
        String filterSuite = Tools.optString(a, "suite");
        String filterDomain = Tools.optString(a, "domain");
        String filterStatus = Tools.optString(a, "status");
        boolean checkCoverage = Tools.optBool(a, "check_coverage", false);

        CqContext c = CqContext.of(mm);
        List<Map<String, Object>> questions = new ArrayList<>();
        List<String> conventionsFound = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        int draftCount = 0;
        int activeCount = 0;
        int withMissing = 0;
        java.util.Set<String> allMissing = new java.util.LinkedHashSet<>();

        for (CqStore store : CqStores.all()) {
            if (!store.detect(c)) {
                continue;
            }
            conventionsFound.add(store.conventionId());
            CqStore.LoadResult lr = store.load(c);
            for (CompetencyQuestion cq : lr.ok) {
                if (!matchesFilter(cq, filterTags, filterTier, filterType, filterSuite, filterDomain,
                        filterStatus)) {
                    continue;
                }
                if ("draft".equalsIgnoreCase(cq.status)) draftCount++;
                else activeCount++;
                Map<String, Object> row = cq.toReportJson();
                if (checkCoverage) {
                    List<String> resolvedEnts = new ArrayList<>();
                    List<String> missingEnts = new ArrayList<>();
                    if (cq.relatedEntities != null) {
                        for (String ref : cq.relatedEntities) {
                            if (entityExists(mm, ref)) {
                                resolvedEnts.add(ref);
                            } else {
                                missingEnts.add(ref);
                                allMissing.add(ref);
                            }
                        }
                    }
                    if (!missingEnts.isEmpty()) {
                        withMissing++;
                    }
                    Map<String, Object> cov = new java.util.LinkedHashMap<>();
                    cov.put("resolved_entities", resolvedEnts);
                    cov.put("missing_entities", missingEnts);
                    row.put("coverage", cov);
                }
                questions.add(row);
            }
            for (CqStore.LoadWarning w : lr.skipped) {
                skipped.add(w.toJson());
            }
        }
        Tools.Json json = Tools.json()
                .put("count", questions.size())
                .put("conventions_found", conventionsFound)
                .put("competency_questions", questions)
                .put("skipped", skipped);
        if (checkCoverage) {
            Map<String, Object> covSummary = new java.util.LinkedHashMap<>();
            covSummary.put("total_cqs", questions.size());
            covSummary.put("draft_cqs", draftCount);
            covSummary.put("active_cqs", activeCount);
            covSummary.put("cqs_with_missing_entities", withMissing);
            covSummary.put("missing_entities", new ArrayList<>(allMissing));
            json.put("coverage_summary", covSummary);
        }
        return json.result();
    }

    private static boolean entityExists(OWLModelManager mm, String ref) {
        if (ref == null || ref.isBlank()) {
            return false;
        }
        try {
            if (EntityResolver.resolveClass(mm, ref, true) != null) return true;
        } catch (RuntimeException ignored) { }
        try {
            if (EntityResolver.resolveObjectProperty(mm, ref, true) != null) return true;
        } catch (RuntimeException ignored) { }
        try {
            if (EntityResolver.resolveDataProperty(mm, ref, true) != null) return true;
        } catch (RuntimeException ignored) { }
        try {
            if (EntityResolver.resolveIndividual(mm, ref, true) != null) return true;
        } catch (RuntimeException ignored) { }
        try {
            if (EntityResolver.resolveAnnotationProperty(mm, ref, true) != null) return true;
        } catch (RuntimeException ignored) { }
        try {
            if (EntityResolver.resolveDatatype(mm, ref, true) != null) return true;
        } catch (RuntimeException ignored) { }
        return false;
    }

    private static boolean matchesFilter(CompetencyQuestion cq, List<String> filterTags,
            String filterTier, String filterType, String filterSuite, String filterDomain,
            String filterStatus) {
        if (filterTier != null && !filterTier.equalsIgnoreCase(cq.tier)) {
            return false;
        }
        if (filterType != null && (cq.type == null || !filterType.equalsIgnoreCase(cq.type))) {
            return false;
        }
        if (filterSuite != null && (cq.suite == null || !filterSuite.equalsIgnoreCase(cq.suite))) {
            return false;
        }
        if (filterDomain != null && (cq.domain == null || !filterDomain.equalsIgnoreCase(cq.domain))) {
            return false;
        }
        if (filterTags != null && !filterTags.isEmpty()) {
            if (cq.tags == null || cq.tags.isEmpty()) {
                return false;
            }
            // ALL-tags semantics, matching the published schema and the headless implementation.
            for (String ft : filterTags) {
                boolean present = false;
                for (String qt : cq.tags) {
                    if (ft.equalsIgnoreCase(qt)) {
                        present = true;
                        break;
                    }
                }
                if (!present) {
                    return false;
                }
            }
        }
        if (filterStatus != null && !filterStatus.equalsIgnoreCase(
                cq.status == null ? "active" : cq.status)) {
            return false;
        }
        return true;
    }

    // ================================================================== remove

    private static CallToolResult removeCq(ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            Map<String, Object> a, Supplier<DirectAccessPolicy.Rules> rules) {
        String id = Tools.reqString(a, "id");
        String convention = Tools.optString(a, "convention");
        authorizeSidecars(ctx, rules, false);
        // Compute #1: find which store(s) hold this id.
        List<String> holders = ctx.access().compute(mm -> {
            CqContext c = CqContext.of(mm);
            List<String> out = new ArrayList<>();
            for (CqStore store : CqStores.all()) {
                if (convention != null && !store.conventionId().equalsIgnoreCase(convention)) {
                    continue;
                }
                if (!store.detect(c)) {
                    continue;
                }
                for (CompetencyQuestion cq : store.load(c).ok) {
                    if (id.equals(cq.id)) {
                        out.add(store.conventionId());
                        break;
                    }
                }
            }
            return out;
        });
        if (holders.isEmpty()) {
            return Tools.error("No competency question '" + id + "' found"
                    + (convention == null ? "." : " in convention " + convention + "."));
        }
        if (holders.size() > 1) {
            return Tools.error("Competency question '" + id + "' exists in several conventions ("
                    + String.join(", ", holders) + "). Pass convention= to choose which to remove from.");
        }
        String conv = holders.get(0);
        authorizeConventionTarget(ctx, rules, conv, true);
        CallToolResult denied = WriteTools.checkWriteAllowed(ctx, exchange,
                "remove competency question '" + id + "' from " + conv);
        if (denied != null) {
            return denied;
        }
        return ctx.access().compute(mm -> {
            CqContext c = CqContext.of(mm);
            boolean removed = CqStores.byId(conv).remove(c, id);
            return Tools.json()
                    .put("removed", removed)
                    .put("id", id)
                    .put("convention", conv)
                    .result();
        });
    }

    /** Backward-compatible method-level test seam. */
    @SuppressWarnings("unused")
    private static CallToolResult removeCq(ToolContext ctx, Map<String, Object> a) {
        return removeCq(ctx, null, a, lazyRules(ctx, null));
    }

    // ================================================================== run

    private static CallToolResult runCq(ToolContext ctx, Map<String, Object> a) {
        List<String> ids = Tools.stringList(a, "ids");
        String convention = Tools.optString(a, "convention");
        int limit = Tools.optInt(a, "limit", 1000);
        if (limit <= 0) {
            limit = 1000;
        }
        int timeout = Tools.optInt(a, "timeout_ms", 120_000);
        if (timeout <= 0) {
            timeout = 120_000;
        }
        String failOn = CqRunner.normalizeFailOn(Tools.optString(a, "fail_on"));
        GraphMode graphMode = GraphMode.parse(Tools.optString(a, "graph_mode"), GraphMode.AUTO);
        boolean obfuscate = Tools.optBool(a, "obfuscate", false);
        List<String> filterTags = Tools.stringList(a, "tags");
        String filterTier = Tools.optString(a, "tier");
        String filterType = Tools.optString(a, "type");
        String filterSuite = Tools.optString(a, "suite");
        String filterDomain = Tools.optString(a, "domain");
        final int rowLimit = limit;
        // Compute #1: load matching CQs + build one shared snapshot at a single instant.
        RunLoad load = ctx.access().compute(mm -> loadForRun(mm, ids, convention, rowLimit, graphMode,
                filterTags, filterTier, filterType, filterSuite, filterDomain));
        if (load.cqs.isEmpty()) {
            Map<String, Object> empty = new java.util.LinkedHashMap<>();
            if (obfuscate) empty.put("obfuscated", true);
            empty.put("total", 0);
            empty.put("passed", 0);
            empty.put("failed", 0);
            empty.put("gate", "pass");
            empty.put("questions", new ArrayList<>());
            CompetencyQuestionService.flagMissingIds(empty, ids, List.of(), failOn);
            if (!obfuscate) {
                empty.put("skipped", load.skipped);
                empty.put("note", "No competency questions matched — add some with add_competency_question.");
            }
            return Tools.ok(empty);
        }
        // Off the EDT: evaluate every CQ against the pre-built snapshot.
        Map<String, Object> result = CompetencyQuestionService.run(
                load.snapshot.shared(),
                load.cqs.stream().map(CqRunner::shared).toList(),
                rowLimit, timeout, failOn, graphMode, "release");
        result.put("skipped", load.skipped);
        CompetencyQuestionService.flagMissingIds(result, ids,
                load.cqs.stream().map(cq -> cq.id).toList(), failOn);
        return Tools.ok(obfuscate
                ? QcReportObfuscator.obfuscateCompetencyQuestionsResult(result)
                : result);
    }

    private static RunLoad loadForRun(OWLModelManager mm, List<String> ids, String convention,
            int rowLimit, GraphMode graphMode, List<String> filterTags, String filterTier,
            String filterType, String filterSuite, String filterDomain) {
        CqContext c = CqContext.of(mm);
        List<CompetencyQuestion> cqs = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        for (CqStore store : CqStores.all()) {
            if (convention != null && !store.conventionId().equalsIgnoreCase(convention)) {
                continue;
            }
            if (!store.detect(c)) {
                continue;
            }
            CqStore.LoadResult lr = store.load(c);
            for (CompetencyQuestion cq : lr.ok) {
                if ((ids.isEmpty() || ids.contains(cq.id))
                        && matchesFilter(cq, filterTags, filterTier, filterType, filterSuite, filterDomain,
                                null)) {
                    cqs.add(cq);
                }
            }
            for (CqStore.LoadWarning w : lr.skipped) {
                skipped.add(w.toJson());
            }
        }
        boolean needInferred = graphMode == GraphMode.ENTAILED || graphMode == GraphMode.BOTH
                || cqs.stream().anyMatch(cq -> !"draft".equalsIgnoreCase(cq.status) && cq.includeInferred);
        List<CompetencyQuestion> dlCqs = cqs.stream()
                .filter(cq -> !"draft".equalsIgnoreCase(cq.status) && "dl".equalsIgnoreCase(cq.queryLang)).toList();
        SuiteSnapshot snapshot = SuiteSnapshot.capture(mm, needInferred, dlCqs, rowLimit);
        return new RunLoad(cqs, snapshot, skipped);
    }

    // ================================================================== helpers

    private static String describeTarget(CqStore store, CqContext c) {
        switch (store.conventionId()) {
            case Cq.CONV_ROBOT:
                return c.cqsDir() == null ? "cqs/" : c.cqsDir().toString();
            case Cq.CONV_MANIFEST:
                return c.manifestFile() == null ? "sidecar manifest" : c.manifestFile().toString();
            case Cq.CONV_ANNOTATIONS:
            default:
                return "the active ontology (annotations)";
        }
    }

    private static void authorizeSidecars(ToolContext ctx,
            Supplier<DirectAccessPolicy.Rules> rules,
            boolean write) {
        List<java.nio.file.Path> paths = ctx.access().compute(mm -> {
            CqContext c = CqContext.of(mm);
            List<java.nio.file.Path> out = new ArrayList<>();
            if (c.cqsDir() != null) out.add(c.cqsDir().toPath());
            if (c.manifestFile() != null) out.add(c.manifestFile().toPath());
            return out;
        });
        for (java.nio.file.Path path : paths) {
            rules.get().implicitPath(path, write);
        }
    }

    private static void authorizeConventionTarget(ToolContext ctx,
            Supplier<DirectAccessPolicy.Rules> rules,
            String convention, boolean write) {
        java.nio.file.Path target = ctx.access().compute(mm -> {
            CqContext c = CqContext.of(mm);
            if (Cq.CONV_ROBOT.equals(convention) && c.cqsDir() != null) {
                return c.cqsDir().toPath();
            }
            if (Cq.CONV_MANIFEST.equals(convention) && c.manifestFile() != null) {
                return c.manifestFile().toPath();
            }
            return null;
        });
        if (target != null) rules.get().implicitPath(target, write);
    }

    /** Resolve filesystem policy at most once, and only if a file-backed CQ store is touched. */
    private static Supplier<DirectAccessPolicy.Rules> lazyRules(ToolContext ctx,
            McpSyncServerExchange exchange) {
        return new Supplier<>() {
            private DirectAccessPolicy.Rules value;

            @Override
            public DirectAccessPolicy.Rules get() {
                if (value == null) value = DirectAccessPolicy.resolve(ctx, exchange);
                return value;
            }
        };
    }

    /** The loaded suite for one run: matching CQs, the shared snapshot, and load-skip warnings. */
    private static final class RunLoad {
        final List<CompetencyQuestion> cqs;
        final SuiteSnapshot snapshot;
        final List<Map<String, Object>> skipped;

        RunLoad(List<CompetencyQuestion> cqs, SuiteSnapshot snapshot, List<Map<String, Object>> skipped) {
            this.cqs = cqs;
            this.snapshot = snapshot;
            this.skipped = skipped;
        }
    }
}
