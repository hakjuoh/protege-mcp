package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.reflect.Method;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Immutable metadata and reflection handle discovered from an {@link McpTool}-annotated method or
 * shared tool API interface.
 */
public record AnnotatedToolSpec(
        BuiltInTool tool,
        String title,
        String description,
        boolean readOnly,
        boolean destructive,
        boolean idempotent,
        boolean openWorld,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema,
        Method method,
        Class<?> inputType,
        boolean acceptsExtraContext) {

    public AnnotatedToolSpec {
        if (tool == null) {
            throw new IllegalArgumentException("tool must not be null");
        }
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("title must be non-blank for " + tool.wireName());
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException(
                    "description must be non-blank for " + tool.wireName());
        }
        inputSchema = ImmutableJson.map(inputSchema);
        outputSchema = ImmutableJson.map(outputSchema);
    }

    /** Wire tool name from {@link BuiltInTool}. */
    public String name() {
        return tool.wireName();
    }
}
