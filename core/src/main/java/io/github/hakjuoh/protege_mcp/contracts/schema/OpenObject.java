package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@link Record} schema type as open ({@code "additionalProperties": true}) so callers may
 * supply arbitrary extension properties alongside the declared record components (for example,
 * JSON-LD {@code @graph} entities with a required {@code @id}).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface OpenObject {
}
