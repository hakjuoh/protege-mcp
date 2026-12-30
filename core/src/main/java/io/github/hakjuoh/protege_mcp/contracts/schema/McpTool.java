package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Declares an MCP tool directly on its handler method or shared API interface method.
 *
 * <p>Input and output JSON Schemas are derived automatically from the method's parameter and return
 * {@link Record} types via {@link RecordSchemaGenerator}, or from {@link #input()} /
 * {@link #output()} when explicitly specified.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface McpTool {

    /** Built-in tool identity (wire name, family, and required capabilities). */
    BuiltInTool tool();

    /** Human-readable tool title exposed in MCP {@code ToolAnnotations}. */
    String title();

    /** Public MCP tool description. */
    String description();

    /** MCP {@code readOnlyHint}. */
    boolean readOnly() default false;

    /** MCP {@code destructiveHint}. */
    boolean destructive() default false;

    /** MCP {@code idempotentHint}. */
    boolean idempotent() default false;

    /** MCP {@code openWorldHint}. */
    boolean openWorld() default false;

    /**
     * Optional explicit input {@link Record} type. When omitted ({@link Void}), inferred from the
     * method's first parameter if present, or an empty closed object schema for 0-arg methods.
     */
    Class<?> input() default Void.class;

    /**
     * Optional explicit output {@link Record} type. When omitted ({@link Void}), inferred from the
     * method's return type when it is a {@link Record}.
     */
    Class<?> output() default Void.class;
}
