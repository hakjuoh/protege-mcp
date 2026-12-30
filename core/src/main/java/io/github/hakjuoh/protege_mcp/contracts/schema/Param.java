package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares JSON Schema constraints and documentation on a {@link Record} component used as an MCP
 * tool input or output contract.
 *
 * <p>Use Jackson's standard {@link com.fasterxml.jackson.annotation.JsonProperty},
 * {@link com.fasterxml.jackson.annotation.JsonView}, and
 * {@link com.fasterxml.jackson.annotation.JsonUnwrapped} alongside this annotation for wire names,
 * contextual view projections, and reusable parameter-group composition.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface Param {

    String NO_DEFAULT = "\u0000__NO_DEFAULT__";
    String NO_CONST = "\u0000__NO_CONST__";

    /** Human-readable JSON Schema {@code description}. */
    String description() default "";

    /** Whether this property must be listed in the enclosing object's {@code required} array. */
    boolean required() default false;

    /** Whether {@code null} is permitted ({@code anyOf: [<schema>, {"type": "null"}]}). */
    boolean nullable() default false;

    /** Inclusive integer {@code minimum}. */
    long min() default Long.MIN_VALUE;

    /** Inclusive integer {@code maximum}. */
    long max() default Long.MAX_VALUE;

    /** Inclusive floating-point {@code minimum}. */
    double minNumber() default Double.NEGATIVE_INFINITY;

    /** Inclusive floating-point {@code maximum}. */
    double maxNumber() default Double.POSITIVE_INFINITY;

    /** String {@code minLength} (non-negative to emit). */
    int minLength() default -1;

    /** String {@code maxLength} (non-negative to emit). */
    int maxLength() default -1;

    /** String regex {@code pattern}. */
    String pattern() default "";

    /** String {@code format}. */
    String format() default "";

    /** Allowed string values for {@code enum}. */
    String[] enumValues() default {};

    /** Fixed string value for {@code const}. */
    String constString() default NO_CONST;

    /** Fixed boolean value for {@code const}. */
    BooleanConst constBoolean() default BooleanConst.NONE;

    /** Array {@code minItems} (non-negative to emit). */
    int minItems() default -1;

    /** Array {@code maxItems} (non-negative to emit). */
    int maxItems() default -1;

    /** Array {@code uniqueItems}. */
    boolean uniqueItems() default false;

    /** Object/Map {@code minProperties} (non-negative to emit). */
    int minProperties() default -1;

    /** Object/Map {@code maxProperties} (non-negative to emit). */
    int maxProperties() default -1;

    /** Optional JSON Schema {@code default} value (parsed according to field type). */
    String defaultValue() default NO_DEFAULT;

    /**
     * Explicit JSON Schema {@code anyOf} union branches for polymorphic {@link Object} components
     * (e.g. {@code {Boolean.class, OptionsRecord.class}} or {@code {String.class, Map.class}}).
     */
    Class<?>[] anyOf() default {};

    /**
     * Finite-depth typed JSON value schema depth ({@code >= 0}) for {@link Object} or
     * {@code Map<String, Object>} components in typed outputs where unconstrained
     * {@code additionalProperties: true} is disallowed.
     */
    int jsonDepth() default -1;

    /**
     * Emits an open JSON value union ({@code string | number | boolean | null | object | array})
     * for arbitrary JSON input payloads on {@link Object} components.
     */
    boolean openJsonValue() default false;

    enum BooleanConst {
        NONE,
        TRUE,
        FALSE
    }
}
