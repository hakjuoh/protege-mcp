package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.contracts.Finding;
import io.github.hakjuoh.protege_mcp.contracts.StageStatus;

/** Assessed stage result with both the common contract and legacy-compatible envelope fields. */
public record ProjectQcStageReport(
        QcStageExecution execution,
        boolean scheduled,
        boolean required,
        StageStatus status,
        String message,
        List<Finding> findings) {

    public ProjectQcStageReport {
        if (execution == null || status == null || findings == null) {
            throw new IllegalArgumentException("stage report fields must not be null");
        }
        findings = Collections.unmodifiableList(new ArrayList<>(findings));
    }

    /** Stable JSON-shaped map used by existing plugin and future headless surfaces. */
    public Map<String, Object> toMap() {
        Map<String, Object> row = new LinkedHashMap<>();
        Map<String, Object> projectedDetails = execution.details() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(execution.details());
        List<Map<String, Object>> projectedFindings = new ArrayList<>(
                findings.stream().map(ProjectQcReport::findingMap).toList());
        if (!scheduled) {
            // Preserve the released synthetic-row key order because deterministic change-set
            // contract digests include the JSON-shaped map iteration order.
            row.put("stage", execution.stage());
            row.put("required", required);
            row.put("ran", false);
            row.put("status", status.json());
            row.put("reason", execution.message());
            row.put("message", message);
            row.put("findings", projectedFindings);
            row.put("details", projectedDetails);
            return row;
        }
        row.put("stage", execution.stage());
        row.put("ran", execution.verdict().ran());
        if (execution.verdict().ran()) {
            row.put("verdict", execution.verdict().legacyVerdict());
            if (execution.verdict().executionError()) {
                row.put("error", true);
            }
        } else {
            row.put("reason", execution.message());
        }
        row.put("required", required);
        row.put("status", status.json());
        row.put("message", message);
        row.put("findings", projectedFindings);
        row.put("details", projectedDetails);
        return row;
    }

    /**
     * Produce a concise factual summary for a QC stage suitable for RO-Crate {@code PropertyValue}
     * descriptions: prefer an explicit stage message; otherwise summarize the first finding
     * (including scalar detail facts such as {@code consistent=true, unsatisfiable_count=20})
     * and the remaining finding count.
     */
    public static String summarizeMessage(String explicitMessage, List<Finding> findings) {
        if (explicitMessage != null && !explicitMessage.isBlank()) {
            return truncate(explicitMessage.trim(), 240);
        }
        if (findings == null || findings.isEmpty()) {
            return null;
        }
        Finding first = findings.get(0);
        return formatFindingSummary(first.message(), first.details(), findings.size());
    }

    /** Map-based equivalent for live {@code QcGate.strictResult} stage maps. */
    public static String summarizeMessageFromMaps(String explicitMessage, List<?> findingMaps) {
        if (explicitMessage != null && !explicitMessage.isBlank()) {
            return truncate(explicitMessage.trim(), 240);
        }
        if (findingMaps == null || findingMaps.isEmpty()) {
            return null;
        }
        Object rawFirst = findingMaps.get(0);
        if (!(rawFirst instanceof Map<?, ?> first)) {
            return null;
        }
        String msg = first.get("message") instanceof String s && !s.isBlank() ? s.trim() : null;
        Map<?, ?> details = first.get("details") instanceof Map<?, ?> m ? m : Map.of();
        return formatFindingSummary(msg, details, findingMaps.size());
    }

    private static String formatFindingSummary(String firstMessage, Map<?, ?> details,
            int totalFindings) {
        StringBuilder sb = new StringBuilder();
        if (firstMessage != null && !firstMessage.isBlank()) {
            sb.append(firstMessage.trim());
        }
        if (details != null && !details.isEmpty()) {
            List<String> scalarFacts = new ArrayList<>();
            for (Map.Entry<?, ?> entry : details.entrySet()) {
                Object key = entry.getKey();
                Object val = entry.getValue();
                if (key instanceof String k && !k.isBlank() && !"error".equals(k)
                        && (val instanceof Boolean || val instanceof Number
                                || (val instanceof String s && !s.isBlank() && s.length() <= 60))) {
                    scalarFacts.add(k + "=" + val);
                }
                if (scalarFacts.size() >= 4) {
                    break;
                }
            }
            if (!scalarFacts.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(" (");
                    sb.append(String.join(", ", scalarFacts));
                    sb.append(")");
                } else {
                    sb.append(String.join(", ", scalarFacts));
                }
            }
        }
        if (totalFindings > 1) {
            if (sb.length() > 0) {
                sb.append(" (+ ").append(totalFindings - 1).append(" more)");
            } else {
                sb.append(totalFindings).append(" findings");
            }
        }
        return sb.length() == 0 ? null : truncate(sb.toString(), 240);
    }

    private static String truncate(String text, int maxLen) {
        return text.length() <= maxLen ? text : text.substring(0, maxLen - 3) + "...";
    }
}
