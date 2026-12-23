package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed access helpers for the change-set QC payload consumed during verified apply. */
final class ChangeSetPreflightView {

    private ChangeSetPreflightView() {
    }

    static Map<String, Object> stageDetails(Map<String, Object> preflight, String stage) {
        Object stages = preflight.get("stages");
        if (!(stages instanceof List<?>)) return null;
        for (Object value : (List<?>) stages) {
            if (value instanceof Map<?, ?> row && stage.equals(row.get("stage"))
                    && row.get("details") instanceof Map<?, ?> details) {
                Map<String, Object> out = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : details.entrySet()) {
                    out.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                return out.isEmpty() ? null : out;
            }
        }
        return null;
    }

    static String reasonerStatus(Map<String, Object> preflight) {
        Object stages = preflight.get("stages");
        if (!(stages instanceof List<?>)) return null;
        for (Object value : (List<?>) stages) {
            if (value instanceof Map<?, ?> row && "reasoner".equals(row.get("stage"))) {
                return row.get("status") == null ? null : row.get("status").toString();
            }
        }
        return null;
    }

    static String reasonerName(Map<String, Object> preflight) {
        Map<String, Object> details = stageDetails(preflight, "reasoner");
        if (details == null) return null;
        Object configuration = details.get("reasoner_configuration");
        if (configuration instanceof Map<?, ?> map && map.get("reasoner_name") != null) {
            return map.get("reasoner_name").toString();
        }
        return null;
    }

    static boolean reasonerInconsistent(Map<String, Object> preflight) {
        Map<String, Object> details = stageDetails(preflight, "reasoner");
        return details != null && Boolean.FALSE.equals(details.get("consistent"));
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> unsatItems(Map<String, Object> reasonerDetails) {
        Object classes = reasonerDetails.get("unsatisfiable_classes");
        if (classes instanceof Map<?, ?> map && map.get("items") instanceof List<?> items) {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Object item : items) {
                if (item instanceof Map<?, ?>) out.add((Map<String, Object>) item);
            }
            return out;
        }
        return List.of();
    }

    static int intValue(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    /**
     * Compact passing/skipped stage details for authoring preflight responses by dropping bulky
     * per-entity sample arrays ({@code examples}, {@code details}, {@code suggestion}, {@code axioms})
     * and zero-count checks while preserving exact counts, waiver metadata, {@code by_annotation},
     * {@code by_entity_type}, and full details for any failing or newly-regressed stage.
     */
    @SuppressWarnings("unchecked")
    static void compactForPreview(Map<String, Object> preflight) {
        if (preflight == null || !(preflight.get("stages") instanceof List<?> stages)) {
            return;
        }
        java.util.Set<String> newlyFailing = new java.util.LinkedHashSet<>();
        if (preflight.get("newly_failing_stages") instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    newlyFailing.add(item.toString());
                }
            }
        }
        for (Object item : stages) {
            if (!(item instanceof Map<?, ?> rawRow)) {
                continue;
            }
            Map<String, Object> row = (Map<String, Object>) rawRow;
            String stageName = row.get("stage") == null ? "" : row.get("stage").toString();
            String status = row.get("status") == null ? "" : row.get("status").toString();
            if (newlyFailing.contains(stageName)
                    || (!"pass".equals(status) && !"skipped".equals(status))) {
                continue;
            }
            if (!(row.get("details") instanceof Map<?, ?> rawDetails)) {
                continue;
            }
            if (!(rawDetails.get("checks") instanceof List<?> checks)) {
                continue;
            }
            Map<String, Object> compactedDetails = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : rawDetails.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (!"checks".equals(key)) {
                    compactedDetails.put(key, entry.getValue());
                }
            }
            List<Map<String, Object>> compactedChecks = new ArrayList<>();
            for (Object checkObj : checks) {
                if (!(checkObj instanceof Map<?, ?> check)) {
                    continue;
                }
                int count = intValue(check.get("count"));
                int waived = intValue(check.get("waived_count"));
                if (count == 0 && waived == 0) {
                    continue;
                }
                Map<String, Object> slim = new LinkedHashMap<>();
                for (String keep : List.of("id", "severity", "count", "waived_count", "waivers",
                        "by_entity_type", "by_annotation", "identity_digest")) {
                    if (check.containsKey(keep) && check.get(keep) != null) {
                        slim.put(keep, check.get(keep));
                    }
                }
                if (!slim.isEmpty()) {
                    compactedChecks.add(slim);
                }
            }
            compactedDetails.put("checks", compactedChecks);
            row.put("details", compactedDetails);
        }
    }
}
