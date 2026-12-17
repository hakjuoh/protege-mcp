package io.github.hakjuoh.protege_mcp.contracts;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shared immutable JSON Schema builder helpers for contract schema definitions. */
final class JsonSchemaBuilders {

    private JsonSchemaBuilders() {
    }

    static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Collections.unmodifiableMap(new LinkedHashMap<>(properties)));
        if (!required.isEmpty()) {
            schema.put("required", List.copyOf(required));
        }
        schema.put("additionalProperties", false);
        return Collections.unmodifiableMap(schema);
    }

    static Map<String, Object> nullableObject(Map<String, Object> properties) {
        Map<String, Object> obj = object(properties, List.of());
        return Map.of("anyOf", List.of(obj, Map.of("type", "null")));
    }

    static Map<String, Object> bool(String description) {
        return Map.of("type", "boolean", "description", description);
    }

    static Map<String, Object> boolType() {
        return Map.of("type", "boolean");
    }

    static Map<String, Object> string(int min, int max) {
        return Map.of("type", "string", "minLength", min, "maxLength", max);
    }

    static Map<String, Object> stringWithDesc(int min, int max, String description) {
        return Map.of("type", "string", "minLength", min, "maxLength", max, "description", description);
    }

    static Map<String, Object> nullableString(int min, int max) {
        return Map.of("anyOf", List.of(string(min, max), Map.of("type", "null")));
    }

    static Map<String, Object> boundedEnum(List<String> values, String description) {
        return Map.of("type", "string", "minLength", 1, "maxLength", 64,
                "enum", values, "description", description);
    }

    static Map<String, Object> integer(int min, int max) {
        return Map.of("type", "integer", "minimum", min, "maximum", max);
    }

    static Map<String, Object> integerWithDesc(int min, int max, String description) {
        return Map.of("type", "integer", "minimum", min, "maximum", max, "description", description);
    }

    static Map<String, Object> array(Map<String, Object> itemSchema, int maxItems) {
        return Map.of("type", "array", "items", itemSchema, "maxItems", maxItems);
    }

    static Map<String, Object> arrayWithDesc(Map<String, Object> itemSchema, int maxItems, String description) {
        return Map.of("type", "array", "items", itemSchema, "maxItems", maxItems, "description", description);
    }

    static Map<String, Object> described(Map<String, Object> schema, String description) {
        Map<String, Object> out = new LinkedHashMap<>(schema);
        out.put("description", description);
        return Collections.unmodifiableMap(out);
    }

    static Map<String, Object> entityRef() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("iri", string(1, 4096));
        props.put("entity_type", string(1, 64));
        props.put("label", nullableString(0, 4096));
        return object(props, List.of("iri", "entity_type"));
    }
}
