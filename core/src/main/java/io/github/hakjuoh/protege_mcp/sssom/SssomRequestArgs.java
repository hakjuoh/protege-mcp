package io.github.hakjuoh.protege_mcp.sssom;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shared bounded argument parsing and normalization for SSSOM mapping and triage tools. */
public final class SssomRequestArgs {

    private SssomRequestArgs() {
    }

    public static SssomMappingStore.ImportMode importMode(String value) {
        if (value == null) {
            throw new IllegalArgumentException("mode must be replace or merge");
        }
        return switch (value) {
            case "replace" -> SssomMappingStore.ImportMode.REPLACE;
            case "merge" -> SssomMappingStore.ImportMode.MERGE;
            default -> throw new IllegalArgumentException("mode must be replace or merge");
        };
    }

    public static int intArg(Map<String, Object> args, String key, int defaultValue) {
        Object value = args.get(key);
        if (value == null) return defaultValue;
        if (!(value instanceof Number number) || number.doubleValue() != number.intValue()) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        return number.intValue();
    }

    public static Double dblArg(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) return null;
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException(key + " must be a number");
        }
        return number.doubleValue();
    }

    public static List<Map<String, String>> recordList(Object raw) {
        if (raw == null) return null;
        if (!(raw instanceof List<?> items) || items.isEmpty() || items.size() > 5_000) {
            throw new IllegalArgumentException("records must be a non-empty array of at most 5000 rows");
        }
        List<Map<String, String>> result = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            result.add(stringMap(items.get(i), "records[" + i + "]"));
        }
        return result;
    }

    public static List<String> stringList(Object raw, String field) {
        if (raw == null) return List.of();
        if (!(raw instanceof List<?> items) || items.size() > 5_000) {
            throw new IllegalArgumentException(field + " must be an array of at most 5000 strings");
        }
        List<String> result = new ArrayList<>(items.size());
        for (Object item : items) {
            if (!(item instanceof String text) || text.isBlank() || text.length() > 65_536) {
                throw new IllegalArgumentException(field + " entries must be bounded non-blank strings");
            }
            result.add(text);
        }
        return result;
    }

    public static Map<String, Object> initialMetadata(Map<String, Object> args) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        String set = optTrimmedString(args, "mapping_set_id");
        String license = optTrimmedString(args, "license");
        if (set != null) metadata.put("mapping_set_id", set);
        if (license != null) metadata.put("license", license);
        return metadata;
    }

    public static Map<String, Object> objectMap(Object raw, String field) {
        if (raw == null) return Map.of();
        if (!(raw instanceof Map<?, ?> map) || map.size() > 128) {
            throw new IllegalArgumentException(field + " must be an object with at most 128 entries");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String name) || name.isBlank()) {
                throw new IllegalArgumentException(field + " requires non-blank string keys");
            }
            result.put(name, value);
        });
        return result;
    }

    public static Map<String, String> parseRejectReasons(Object raw) {
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map) || map.size() > 5_000) {
            throw new IllegalArgumentException("reject_reasons must be an object with at most 5000 entries");
        }
        Map<String, String> result = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String id) || id.isBlank()) {
                throw new IllegalArgumentException("reject_reasons keys must be non-blank mapping_ids");
            }
            if (value instanceof String s) {
                result.put(id.trim(), s.trim());
            } else if (value instanceof Map<?, ?> obj) {
                Object codeObj = obj.get("code");
                if (!(codeObj instanceof String code) || code.isBlank()) {
                    throw new IllegalArgumentException("reject_reasons['" + id + "'].code must be a non-blank string");
                }
                Object noteObj = obj.get("note");
                String combined = (noteObj instanceof String note && !note.isBlank())
                        ? code.trim() + ": " + note.trim()
                        : code.trim();
                result.put(id.trim(), combined);
            } else {
                throw new IllegalArgumentException("reject_reasons['" + id + "'] must be a code string or {code, note}");
            }
        });
        return result;
    }

    public static Map<String, String> stringMap(Object raw, String field) {
        if (raw == null) return Map.of();
        if (!(raw instanceof Map<?, ?> map) || map.size() > 128) {
            throw new IllegalArgumentException(field + " must be an object with at most 128 entries");
        }
        Map<String, String> result = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String name) || name.isBlank()
                    || !(value instanceof String text) || text.length() > 65_536) {
                throw new IllegalArgumentException(field + " requires bounded string keys and values");
            }
            result.put(name, text);
        });
        return result;
    }

    private static String optTrimmedString(Map<String, Object> args, String key) {
        Object value = args == null ? null : args.get(key);
        if (value instanceof String s) {
            String trimmed = s.trim();
            return trimmed.isEmpty() ? null : trimmed;
        }
        return null;
    }
}
