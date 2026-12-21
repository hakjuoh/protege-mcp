package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Shared JSON helpers for QC and governance finding payloads. */
public final class FindingJson {

    private FindingJson() {
    }

    /**
     * Append a finding's {@code details} list to {@code out}, truncating to {@code max(0, limit)}
     * entries and recording {@code details_truncated} / {@code details_total} when truncated.
     */
    public static void putDetails(Map<String, Object> out, List<String> details, int limit) {
        if (details == null || details.isEmpty()) {
            return;
        }
        int safeLimit = Math.max(0, limit);
        boolean truncated = details.size() > safeLimit;
        if (truncated) {
            out.put("details_truncated", true);
            out.put("details_total", details.size());
        }
        out.put("details", truncated ? new ArrayList<>(details.subList(0, safeLimit)) : details);
    }
}
