package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A competency question in the storage-neutral normalised form every {@link CqStore} loads into and
 * {@code run_competency_questions} judges — so {@code run} is convention-agnostic (it sees only this
 * model, never a file format). A CQ pairs an executable SPARQL or DL query with an {@link Expectation}
 * (the pass condition), optional provenance metadata ({@code source_doc}, {@code stakeholder},
 * {@code related_entities}), and light metadata (id, natural-language text, type, tags, whether to run
 * over inferred triples).
 *
 * <p>Pure and Protégé-free (round-trippable to/from a standalone {@code .rq}, a JSON manifest entry, or an
 * ontology annotation), so it is unit-tested directly.
 */
final class CompetencyQuestion {

    /** {@code id} is stable WITHIN a store, not globally unique (the same id can exist in two stores). */
    String id;
    String text;              // natural-language question (nullable for a bare .rq)
    String type;              // Scoping | Validating | ... (optional)
    String queryLang = "sparql";
    String query;             // executable SPARQL or Manchester DL class expression
    boolean includeInferred = true;
    Expectation expected = Expectation.nonEmpty();
    List<String> tags = new ArrayList<>();
    String sourceDoc;         // optional provenance source document reference
    String stakeholder;       // optional stakeholder / requester
    List<String> relatedEntities = new ArrayList<>();
    String tier = "release";
    String graphMode = "auto";
    String suite;
    String domain;
    String status = "active";

    /** Filled in by {@code load}: which convention this instance came from (for reporting/dedup). */
    String convention;

    CompetencyQuestion() {
    }

    /** The JSON shape for a manifest entry / annotation literal (round-trippable). */
    Map<String, Object> toStorageJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        if (text != null) {
            m.put("text", text);
        }
        if (type != null) {
            m.put("type", type);
        }
        if (status != null && !"active".equalsIgnoreCase(status)) {
            m.put("status", status);
        }
        if (tier != null && !"release".equalsIgnoreCase(tier)) {
            m.put("tier", tier);
        }
        if (graphMode != null && !"auto".equalsIgnoreCase(graphMode)) {
            m.put("graph_mode", graphMode);
        }
        if (suite != null && !suite.isBlank()) {
            m.put("suite", suite);
        }
        if (domain != null && !domain.isBlank()) {
            m.put("domain", domain);
        }
        m.put("query_lang", queryLang == null ? "sparql" : queryLang);
        if (query != null) {
            m.put("query", query);
        }
        m.put("include_inferred", includeInferred);
        m.put("expected", expected.toJson());
        if (tags != null && !tags.isEmpty()) {
            m.put("tags", tags);
        }
        if (sourceDoc != null && !sourceDoc.isBlank()) {
            m.put("source_doc", sourceDoc);
        }
        if (stakeholder != null && !stakeholder.isBlank()) {
            m.put("stakeholder", stakeholder);
        }
        if (relatedEntities != null && !relatedEntities.isEmpty()) {
            m.put("related_entities", relatedEntities);
        }
        return m;
    }

    /** The JSON shape surfaced by {@code list} / {@code run} (adds the resolving convention). */
    Map<String, Object> toReportJson() {
        Map<String, Object> m = toStorageJson();
        m.put("convention", convention);
        m.put("expected", expected.describe());
        return m;
    }

    /** Rebuild a CQ from a manifest/annotation JSON object. Throws {@link ToolArgException} if unusable. */
    @SuppressWarnings("unchecked")
    /**
     * Whether running this question needs the inferred graph: include_inferred, or a per-question
     * graph_mode of entailed/both (judge() honours that mode, so the snapshot must carry inferences or
     * it silently evaluates asserted triples and reports a misleading caveat).
     */
    boolean needsInferences() {
        if (includeInferred) {
            return true;
        }
        String mode = graphMode == null ? "auto" : graphMode.trim().toLowerCase(java.util.Locale.ROOT);
        return "entailed".equals(mode) || "both".equals(mode);
    }

    static CompetencyQuestion fromStorageJson(Map<String, Object> m) {
        CompetencyQuestion cq = new CompetencyQuestion();
        cq.id = str(m.get("id"));
        cq.text = str(m.get("text"));
        cq.type = str(m.get("type"));
        cq.queryLang = m.get("query_lang") == null ? "sparql" : str(m.get("query_lang"));
        cq.query = str(m.get("query"));
        cq.includeInferred = m.get("include_inferred") == null
                || Boolean.parseBoolean(String.valueOf(m.get("include_inferred")));
        cq.expected = Expectation.fromObject(m.get("expected"));
        Object tags = m.get("tags");
        if (tags instanceof List) {
            for (Object t : (List<Object>) tags) {
                if (t != null) {
                    cq.tags.add(String.valueOf(t));
                }
            }
        }
        cq.sourceDoc = str(m.get("source_doc"));
        cq.stakeholder = str(m.get("stakeholder"));
        cq.tier = m.get("tier") == null ? "release" : str(m.get("tier"));
        cq.graphMode = m.get("graph_mode") == null ? "auto" : str(m.get("graph_mode"));
        cq.suite = str(m.get("suite"));
        cq.domain = str(m.get("domain"));
        cq.status = str(m.get("status"));
        Object related = m.get("related_entities");
        if (related instanceof List) {
            for (Object r : (List<Object>) related) {
                if (r != null) {
                    String s = String.valueOf(r).trim();
                    if (!s.isEmpty()) {
                        cq.relatedEntities.add(s);
                    }
                }
            }
        }
        validate(cq);
        return cq;
    }

    /**
     * Validate a fully-built CQ (id present + filesystem/annotation-safe, a query, a supported query
     * language). Called at load and at write so a bad CQ is skipped-on-load but rejected-on-add.
     */
    static void validate(CompetencyQuestion cq) {
        if (cq.id == null || cq.id.trim().isEmpty()) {
            throw new ToolArgException("A competency question needs a non-empty 'id'.");
        }
        String st = cq.status == null ? null : cq.status.trim().toLowerCase(java.util.Locale.ROOT);
        if (st == null || st.isEmpty()) {
            st = (cq.query == null || cq.query.trim().isEmpty()) && "Scoping".equalsIgnoreCase(cq.type)
                    ? "draft" : "active";
        }
        if (!st.equals("active") && !st.equals("draft") && !st.equals("retired")) {
            throw new ToolArgException("status '" + cq.status
                    + "' is not supported (use 'active', 'draft', or 'retired').");
        }
        cq.status = st;
        if ("active".equals(st) && (cq.query == null || cq.query.trim().isEmpty())) {
            throw new ToolArgException("Competency question '" + cq.id + "' has no 'query'.");
        }
        if ("draft".equals(st) && (cq.text == null || cq.text.trim().isEmpty())) {
            throw new ToolArgException("Draft competency question '" + cq.id + "' requires 'text'.");
        }
        String tierVal = cq.tier == null ? "release" : cq.tier.trim().toLowerCase(java.util.Locale.ROOT);
        if (!tierVal.equals("release") && !tierVal.equals("provisional")) {
            throw new ToolArgException("tier '" + cq.tier + "' is not supported (use 'release' or 'provisional').");
        }
        cq.tier = tierVal;
        String gmVal = cq.graphMode == null ? "auto" : cq.graphMode.trim().toLowerCase(java.util.Locale.ROOT);
        if (!gmVal.equals("auto") && !gmVal.equals("asserted") && !gmVal.equals("entailed") && !gmVal.equals("both")) {
            throw new ToolArgException("graph_mode '" + cq.graphMode + "' is not supported.");
        }
        cq.graphMode = gmVal;
        String lang = cq.queryLang == null ? "sparql"
                : cq.queryLang.trim().toLowerCase(java.util.Locale.ROOT);
        if (!lang.equals("sparql") && !lang.equals("dl")) {
            throw new ToolArgException("query_lang '" + cq.queryLang + "' is not supported "
                    + "(use 'sparql' or 'dl').");
        }
        cq.queryLang = lang;
    }

    private static String str(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v);
        return s.isEmpty() ? null : s;
    }
}
