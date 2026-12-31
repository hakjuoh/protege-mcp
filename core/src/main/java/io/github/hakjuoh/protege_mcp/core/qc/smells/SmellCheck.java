package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.List;
import java.util.Map;

/**
 * A single deterministic, ontology-agnostic modeling quality smell check.
 *
 * <p>Implementations are pure functions over the shared {@link SmellContext} snapshot built once per
 * {@link ModelingQualitySmells#run} call; they must not mutate it and must return {@code null} when
 * the check finds nothing, so the registry can drop empty results uniformly. Register new checks
 * in {@link ModelingQualitySmells#REGISTRY} — {@code SMELL_IDS} is derived from it.
 */
public interface SmellCheck {

    /** Stable id, e.g. {@code "near_duplicate_concepts"}. */
    String id();

    /** Run the check; {@code null} means no finding (the check result is omitted). */
    Map<String, Object> run(SmellContext ctx);

    /** Build a standard finding map, or {@code null} when {@code examples} is empty. */
    static Map<String, Object> smellCheck(String id, String severity, String summary,
            List<Map<String, Object>> examples) {
        return smellCheck(id, severity, summary, examples, false);
    }

    /** Build a standard finding map, or {@code null} when {@code examples} is empty. */
    static Map<String, Object> smellCheck(String id, String severity, String summary,
            List<Map<String, Object>> examples, boolean truncated) {
        if (examples.isEmpty()) {
            return null;
        }
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("id", id);
        m.put("severity", severity);
        m.put("count", examples.size());
        m.put("summary", summary);
        if (truncated) {
            m.put("truncated", true);
        }
        m.put("examples", examples);
        return m;
    }

    /** Like {@link #smellCheck} but flagged for human review. */
    static Map<String, Object> smellReviewCheck(String id, String severity, String summary,
            List<Map<String, Object>> examples, boolean truncated) {
        Map<String, Object> m = smellCheck(id, severity, summary, examples, truncated);
        if (m == null) {
            return null;
        }
        m.put("review_required", true);
        return m;
    }
}
