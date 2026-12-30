package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares an MCP prompt directly on its template-rendering method.
 *
 * <p>Prompt arguments are derived automatically from the method's parameter {@link Record}
 * components (annotated with {@link Param} and optional
 * {@link com.fasterxml.jackson.annotation.JsonProperty}). Zero-argument methods declare a prompt
 * with no arguments.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface McpPrompt {

    /** Stable MCP prompt wire name ({@code [a-z][a-z0-9_]*}). */
    String name();

    /** Human-readable MCP prompt description. */
    String description();

    /** Deterministic registration sort order (lower comes first). */
    int order() default Integer.MAX_VALUE;

    /** Whether this prompt's workflow is applicable on the headless stdio server. */
    boolean headless() default false;
}
