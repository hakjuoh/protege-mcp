package io.github.hakjuoh.protege_mcp.contracts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Null-safe, unchecked-cast-free accessors for JSON/YAML argument and policy maps. */
public final class JsonMaps {

    private JsonMaps() {
    }

    public static Map<String, Object> object(Map<?, ?> map, String key) {
        return asObjectMap(map == null ? null : map.get(key));
    }

    public static Map<String, Object> asObjectMap(Object value) {
        if (!(value instanceof Map<?, ?> raw)) {
            return Collections.emptyMap();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (entry.getKey() instanceof String key) {
                out.put(key, entry.getValue());
            }
        }
        return out;
    }

    public static List<Map<String, Object>> objects(Map<?, ?> map, String key) {
        return objects(map == null ? null : map.get(key));
    }

    public static List<Map<String, Object>> objects(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item instanceof Map<?, ?>) {
                out.add(asObjectMap(item));
            }
        }
        return out;
    }

    public static List<String> strings(Map<?, ?> map, String key) {
        return strings(map == null ? null : map.get(key));
    }

    public static List<String> strings(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item instanceof String s && !s.isBlank()) {
                out.add(s.trim());
            }
        }
        return out;
    }

    /** Extract {@link String} elements from a list without trimming or dropping empty strings. */
    public static List<String> rawStrings(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item instanceof String s) {
                out.add(s);
            }
        }
        return out;
    }

    public static Map<String, String> stringMap(Map<?, ?> map, String key) {
        return stringMap(map == null ? null : map.get(key));
    }

    public static Map<String, String> stringMap(Object value) {
        if (!(value instanceof Map<?, ?> raw)) {
            return Collections.emptyMap();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (entry.getKey() instanceof String k && entry.getValue() instanceof String v) {
                out.put(k, v);
            }
        }
        return out;
    }

    public static String optString(Map<?, ?> map, String key) {
        if (map == null) {
            return null;
        }
        Object value = map.get(key);
        if (value instanceof String s) {
            String trimmed = s.trim();
            return trimmed.isEmpty() ? null : trimmed;
        }
        return null;
    }

    public static String reqString(Map<?, ?> map, String key) {
        String value = optString(map, key);
        if (value == null) {
            throw new IllegalArgumentException("Missing required string argument: " + key);
        }
        return value;
    }

    public static boolean optBool(Map<?, ?> map, String key, boolean fallback) {
        if (map == null) {
            return fallback;
        }
        Object value = map.get(key);
        if (value instanceof Boolean b) {
            return b;
        }
        return fallback;
    }

    public static int optInt(Map<?, ?> map, String key, int fallback) {
        if (map == null) {
            return fallback;
        }
        Object value = map.get(key);
        if (value instanceof Number n) {
            return n.intValue();
        }
        return fallback;
    }

    public static double optDouble(Map<?, ?> map, String key, double fallback) {
        if (map == null) {
            return fallback;
        }
        Object value = map.get(key);
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        return fallback;
    }

    public static Map<String, Object> immutableCopy(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }
}
