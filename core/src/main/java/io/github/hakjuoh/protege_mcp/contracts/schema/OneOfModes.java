package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a JSON Schema {@code oneOf} mode constraint on a {@link Record} type (e.g., mutually
 * exclusive parameter modes or paired optional output fields).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface OneOfModes {

    Mode[] value();

    @interface Mode {
        /** Properties that must all be present in this mode. */
        String[] required() default {};

        /** Properties that must all be absent in this mode. */
        String[] forbidden() default {};
    }
}
