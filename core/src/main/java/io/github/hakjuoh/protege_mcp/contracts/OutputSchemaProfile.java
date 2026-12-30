package io.github.hakjuoh.protege_mcp.contracts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.modelcontextprotocol.spec.McpSchema.Tool;

/**
 * Controls how MCP {@code tools/list} advertises {@code outputSchema} and schema-mirroring
 * {@code _meta} entries while keeping runtime server-side validation untouched.
 */
public enum OutputSchemaProfile {
    FULL("full"),
    COMPACT("compact"),
    OFF("off");

    public static final int COMPACT_OUTPUT_SCHEMA_BUDGET_BYTES = 4096;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, Object> COMPACT_FALLBACK_OUTPUT_SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", true,
            "description",
            "Compact output summary; canonical server validator enforces full contract.");

    private final String id;

    OutputSchemaProfile(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static OutputSchemaProfile parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(
                    "Output schema profile is required. Valid profiles: full, compact, off.");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (OutputSchemaProfile profile : values()) {
            if (profile.id.equals(normalized)) {
                return profile;
            }
        }
        throw new IllegalArgumentException("Unknown output schema profile '" + raw
                + "'. Valid profiles: full, compact, off.");
    }

    public static OutputSchemaProfile fromConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return FULL;
        }
        return parse(raw);
    }

    /** Project {@code tool} according to this advertisement profile. */
    public Tool project(Tool tool) {
        if (tool == null || this == FULL) {
            return tool;
        }
        Map<String, Object> projectedMeta = stripSchemaMeta(tool.meta());
        if (this == OFF) {
            return new Tool(
                    tool.name(),
                    tool.title(),
                    tool.description(),
                    tool.inputSchema(),
                    null,
                    tool.annotations(),
                    projectedMeta,
                    tool.icons());
        }
        Map<String, Object> output = tool.outputSchema();
        if (output != null) {
            output = stripDescriptions(output);
            if (serializedUtf8Bytes(output) > COMPACT_OUTPUT_SCHEMA_BUDGET_BYTES) {
                output = COMPACT_FALLBACK_OUTPUT_SCHEMA;
            }
        }
        return new Tool(
                tool.name(),
                tool.title(),
                tool.description(),
                tool.inputSchema(),
                output,
                tool.annotations(),
                projectedMeta,
                tool.icons());
    }

    /** Recursively removes {@code description} annotations from a schema map while preserving structure. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> stripDescriptions(Map<String, Object> schema) {
        if (schema == null) {
            return null;
        }
        return (Map<String, Object>) stripDescriptionsValue(schema, false);
    }

    private static Object stripDescriptionsValue(Object value, boolean inPropertiesMap) {
        if (value instanceof Map<?, ?> raw) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                String key = String.valueOf(entry.getKey());
                // Preserve a JSON property literally named "description" inside a "properties" object.
                if (!inPropertiesMap && "description".equals(key)) {
                    continue;
                }
                copy.put(key, stripDescriptionsValue(entry.getValue(), "properties".equals(key)));
            }
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> rawList) {
            List<Object> copy = new ArrayList<>(rawList.size());
            for (Object item : rawList) {
                copy.add(stripDescriptionsValue(item, false));
            }
            return Collections.unmodifiableList(copy);
        }
        return value;
    }

    private static Map<String, Object> stripSchemaMeta(Map<String, Object> meta) {
        if (meta == null || meta.isEmpty()) {
            return null;
        }
        Map<String, Object> filtered = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : meta.entrySet()) {
            String key = entry.getKey();
            if (!ToolContractSchemas.SUCCESS_SCHEMA_META_KEY.equals(key)
                    && !ToolContractSchemas.ERROR_SCHEMA_META_KEY.equals(key)) {
                filtered.put(key, entry.getValue());
            }
        }
        return filtered.isEmpty() ? null : Collections.unmodifiableMap(filtered);
    }

    private static int serializedUtf8Bytes(Map<String, Object> schema) {
        try {
            return JSON.writeValueAsBytes(schema).length;
        } catch (JsonProcessingException e) {
            return Integer.MAX_VALUE;
        }
    }
}
