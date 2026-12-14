package io.github.hakjuoh.protege_mcp.ui;

import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

import java.util.List;

/**
 * Shared status wording for the policy badge and Policy details dialog.
 * When the policy itself is valid, only {@code warning}-severity issues contribute
 * to a Warning status; other severities do not flip Valid → Warning.
 */
final class PolicyStatusTexts {

    private PolicyStatusTexts() { }

    static int warningCount(List<PolicyIssue> issues) {
        if (issues == null || issues.isEmpty()) {
            return 0;
        }
        return (int) issues.stream()
                .filter(issue -> "warning".equals(issue.severity()))
                .count();
    }

    /** {@code Valid}, {@code Warning}, or {@code Invalid}. */
    static String statusLabel(ProjectPolicy policy, List<PolicyIssue> issues) {
        if (policy == null || !policy.loaded() || !policy.valid()) {
            return "Invalid";
        }
        return warningCount(issues) > 0 ? "Warning" : "Valid";
    }

    /**
     * Count shown beside the status: warning count when valid, otherwise all issues.
     * Returns 0 when status is Valid (no suffix).
     */
    static int statusCount(ProjectPolicy policy, List<PolicyIssue> issues) {
        if (policy == null || !policy.loaded() || !policy.valid()) {
            return issues == null ? 0 : issues.size();
        }
        return warningCount(issues);
    }

    static String statusLine(ProjectPolicy policy, List<PolicyIssue> issues) {
        boolean valid = policy != null && policy.loaded() && policy.valid();
        return statusLine(valid, issues);
    }

    static String statusLine(boolean valid, List<PolicyIssue> issues) {
        String label = valid ? (warningCount(issues) > 0 ? "Warning" : "Valid") : "Invalid";
        int count = valid ? warningCount(issues)
                : (issues == null ? 0 : (int) issues.stream()
                        .filter(issue -> !"info".equals(issue.severity()))
                        .count());
        if (count <= 0) {
            return label;
        }
        return label + " (" + count + (count == 1 ? " issue" : " issues") + ")";
    }
}
