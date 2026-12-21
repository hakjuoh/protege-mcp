package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shared competency-question filtering and status-default semantics used across both the live
 * Protégé adapter and the headless workspace.
 */
public final class CompetencyQuestionFilter {

    private CompetencyQuestionFilter() {
    }

    /**
     * Resolve the default lifecycle status when authoring a competency question: explicit status
     * is normalized to lowercase; an omitted status defaults to {@code "draft"} only when the
     * query is blank and {@code type} is {@code "Scoping"}, otherwise {@code "active"}.
     */
    public static String defaultStatus(String explicitStatus, String query, String type) {
        if (explicitStatus != null && !explicitStatus.isBlank()) {
            return explicitStatus.trim().toLowerCase(Locale.ROOT);
        }
        return (query == null || query.isBlank()) && "scoping".equalsIgnoreCase(type)
                ? "draft" : "active";
    }

    /**
     * Evaluate the six standard competency-question filters ({@code tags} with ALL-tags semantics,
     * {@code tier}, {@code type}, {@code suite}, {@code domain}, {@code status}). A missing/null
     * question {@code status} is treated as {@code "active"} for parity across mutable and
     * immutable question models.
     */
    public static boolean matches(List<String> questionTags, String questionTier, String questionType,
            String questionSuite, String questionDomain, String questionStatus,
            List<String> filterTags, String filterTier, String filterType,
            String filterSuite, String filterDomain, String filterStatus) {
        if (filterTier != null && !filterTier.equalsIgnoreCase(questionTier)) {
            return false;
        }
        if (filterType != null && (questionType == null || !filterType.equalsIgnoreCase(questionType))) {
            return false;
        }
        if (filterSuite != null && (questionSuite == null || !filterSuite.equalsIgnoreCase(questionSuite))) {
            return false;
        }
        if (filterDomain != null && (questionDomain == null || !filterDomain.equalsIgnoreCase(questionDomain))) {
            return false;
        }
        if (filterTags != null && !filterTags.isEmpty()) {
            if (questionTags == null || questionTags.isEmpty()) {
                return false;
            }
            Set<String> normalizedTags = new LinkedHashSet<>();
            for (String tag : questionTags) {
                if (tag != null) {
                    normalizedTags.add(tag.toLowerCase(Locale.ROOT));
                }
            }
            for (String requiredTag : filterTags) {
                if (requiredTag == null || !normalizedTags.contains(requiredTag.toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
        }
        String effectiveStatus = (questionStatus == null || questionStatus.isBlank())
                ? "active" : questionStatus;
        if (filterStatus != null && !filterStatus.equalsIgnoreCase(effectiveStatus)) {
            return false;
        }
        return true;
    }
}
