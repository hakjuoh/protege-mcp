package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Map;

/**
 * Optional post-processor for record-level or component-level JSON Schema nodes that express
 * cross-field invariants (such as {@code allOf}/{@code contains} or discriminated {@code oneOf}
 * variants) beyond standard {@link Param} / {@link Items} keywords.
 */
@FunctionalInterface
public interface SchemaCustomizer {

    /** Return the refined JSON Schema node (may wrap or extend {@code generated}). */
    Map<String, Object> customize(Map<String, Object> generated);

    /**
     * Attaches a {@link SchemaCustomizer} (instantiated via its no-arg constructor) to a
     * {@link Record} type or component.
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.RECORD_COMPONENT})
    @interface Use {
        Class<? extends SchemaCustomizer> value();
    }
}
