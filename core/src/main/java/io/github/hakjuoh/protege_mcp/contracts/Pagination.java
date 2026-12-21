package io.github.hakjuoh.protege_mcp.contracts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Shared offset/limit pagination envelope builder for entity and axiom listings. */
public final class Pagination {

    private Pagination() {
    }

    /**
     * Window {@code sorted} to {@code [offset, offset + limit)} and render each shown element with
     * {@code toJson}, returning {@code {count, offset, returned, items, next_offset?}}. Negative
     * offsets or limits are clamped to 0; offsets past the end yield an empty page with the true
     * {@code count}. {@code next_offset} is emitted only when the page made forward progress.
     */
    public static <T> Map<String, Object> page(List<T> sorted, int offset, int limit,
            Function<T, Map<String, Object>> toJson) {
        int total = sorted.size();
        int off = Math.min(Math.max(0, offset), total);
        int max = Math.max(0, limit);
        int end = (int) Math.min((long) total, (long) off + max);
        List<Map<String, Object>> items = new ArrayList<>(Math.max(0, end - off));
        for (int i = off; i < end; i++) {
            items.add(toJson.apply(sorted.get(i)));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", total);
        m.put("offset", off);
        m.put("returned", items.size());
        m.put("items", items);
        if (!items.isEmpty() && off + items.size() < total) {
            m.put("next_offset", off + items.size());
        }
        return m;
    }
}
