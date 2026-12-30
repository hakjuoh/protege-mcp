package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares JSON Schema constraints on the element type of a collection ({@code List<T>},
 * {@code Set<T>}) or the value type of a map ({@code Map<String, V>}) record component.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface Items {

    /** Optional element JSON Schema {@code description}. */
    String description() default "";

    /** Element string {@code minLength} (non-negative to emit). */
    int minLength() default -1;

    /** Element string {@code maxLength} (non-negative to emit). */
    int maxLength() default -1;

    /** Element string regex {@code pattern}. */
    String pattern() default "";

    /** Element string {@code format}. */
    String format() default "";

    /** Element allowed string values for {@code enum}. */
    String[] enumValues() default {};

    /** Element inclusive integer {@code minimum}. */
    long min() default Long.MIN_VALUE;

    /** Element inclusive integer {@code maximum}. */
    long max() default Long.MAX_VALUE;

    /** Element inclusive floating-point {@code minimum}. */
    double minNumber() default Double.NEGATIVE_INFINITY;

    /** Element inclusive floating-point {@code maximum}. */
    double maxNumber() default Double.POSITIVE_INFINITY;

    /** Whether elements may be {@code null}. */
    boolean nullable() default false;

    /**
     * Explicit JSON Schema {@code anyOf} union branches for polymorphic {@code List<Object>}
     * elements (e.g. {@code {String.class, ItemRecord.class}}).
     */
    Class<?>[] anyOf() default {};

    /**
     * Finite-depth typed JSON value schema depth ({@code >= 0}) for {@code List<Object>} or
     * {@code List<Map<String, Object>>} elements in typed outputs.
     */
    int jsonDepth() default -1;
}
