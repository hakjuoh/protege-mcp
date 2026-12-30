package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a static MCP resource directly on its content-reading method.
 *
 * <p>Annotated methods must take no arguments and return {@link String} text content.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface McpResource {

    /** Stable MCP resource URI (for example {@code protege-mcp://guides/exploration}). */
    String uri();

    /** Stable MCP resource wire name ({@code [a-z][a-z0-9_-]*}). */
    String name();

    /** Optional human-readable resource title. */
    String title() default "";

    /** Public MCP resource description. */
    String description();

    /** MIME type of the returned text content (defaults to {@code text/plain}). */
    String mimeType() default "text/plain";

    /** Deterministic registration sort order (lower comes first). */
    int order() default Integer.MAX_VALUE;

    /** Whether this resource is exposed on the headless stdio server. */
    boolean headless() default false;
}
