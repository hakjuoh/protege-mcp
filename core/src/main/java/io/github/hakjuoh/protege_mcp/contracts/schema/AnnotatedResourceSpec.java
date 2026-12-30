package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.reflect.Method;

/**
 * Immutable metadata and reflection handle discovered from an {@link McpResource}-annotated method.
 */
public record AnnotatedResourceSpec(
        String uri,
        String name,
        String title,
        String description,
        String mimeType,
        int order,
        boolean headless,
        Method method) {

    public AnnotatedResourceSpec {
        if (uri == null || uri.isBlank()) {
            throw new IllegalArgumentException("resource uri must be non-blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("resource name must be non-blank for '" + uri + "'");
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException(
                    "resource description must be non-blank for '" + uri + "'");
        }
        if (mimeType == null || mimeType.isBlank()) {
            throw new IllegalArgumentException(
                    "resource mimeType must be non-blank for '" + uri + "'");
        }
        title = title == null ? "" : title.trim();
    }
}
