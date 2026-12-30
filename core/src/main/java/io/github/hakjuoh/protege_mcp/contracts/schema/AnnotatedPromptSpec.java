package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Immutable metadata and reflection handle discovered from an {@link McpPrompt}-annotated method.
 */
public record AnnotatedPromptSpec(
        String name,
        String description,
        int order,
        boolean headless,
        List<ArgumentSpec> arguments,
        Method method,
        Class<?> inputType) {

    public record ArgumentSpec(String name, String description, boolean required) {
        public ArgumentSpec {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("prompt argument name must be non-blank");
            }
            if (description == null || description.isBlank()) {
                throw new IllegalArgumentException(
                        "prompt argument description must be non-blank for '" + name + "'");
            }
        }
    }

    public AnnotatedPromptSpec {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("prompt name must be non-blank");
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException(
                    "prompt description must be non-blank for '" + name + "'");
        }
        arguments = List.copyOf(arguments);
    }
}
