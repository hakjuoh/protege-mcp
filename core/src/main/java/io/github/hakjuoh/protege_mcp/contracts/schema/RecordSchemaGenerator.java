package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.annotation.JsonView;

import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;

/**
 * Generates immutable, closed JSON Schema (Draft 2020-12) definitions directly from Java 17
 * {@link Record} types annotated with {@link Param}, {@link Items}, and standard Jackson
 * annotations ({@link JsonProperty}, {@link JsonView}, {@link JsonUnwrapped}).
 */
public final class RecordSchemaGenerator {

    private static final Map<String, Object> EMPTY_OBJECT = ImmutableJson.map(Map.of(
            "type", "object",
            "additionalProperties", false));

    /**
     * Schema generation options: an optional Jackson {@link JsonView} active view and whether
     * {@link Param#description()} text is emitted into the generated JSON Schema.
     */
    public record Options(Class<?> activeView, boolean includeDescriptions) {
        public static final Options DEFAULT = new Options(null, true);

        public static Options withView(Class<?> activeView) {
            return new Options(activeView, true);
        }

        public static Options withoutDescriptions(Class<?> activeView) {
            return new Options(activeView, false);
        }
    }

    private RecordSchemaGenerator() {
    }

    /** Closed empty object schema for zero-argument tools. */
    public static Map<String, Object> emptyObjectSchema() {
        return EMPTY_OBJECT;
    }

    /** Generate an immutable closed object schema including all record components and descriptions. */
    public static Map<String, Object> objectSchema(Class<?> recordType) {
        return objectSchema(recordType, Options.DEFAULT);
    }

    /**
     * Generate an immutable closed object schema filtered by an optional Jackson {@link JsonView}
     * marker interface. When {@code activeView} is {@code null}, all components are included.
     */
    public static Map<String, Object> objectSchema(Class<?> recordType, Class<?> activeView) {
        return objectSchema(recordType, Options.withView(activeView));
    }

    /** Generate an immutable closed object schema using the supplied {@link Options}. */
    public static Map<String, Object> objectSchema(Class<?> recordType, Options options) {
        if (recordType == null || !recordType.isRecord()) {
            throw new IllegalArgumentException(
                    "Schema root must be a Java record type, got: " + recordType);
        }
        Options effective = options == null ? Options.DEFAULT : options;
        return ImmutableJson.map(buildRecordObject(recordType, effective, new LinkedHashSet<>()));
    }

    private static Map<String, Object> buildRecordObject(Class<?> recordType, Options options,
            Set<Class<?>> visiting) {
        if (!visiting.add(recordType)) {
            throw new IllegalArgumentException(
                    "Cyclic record schema reference detected involving " + recordType.getName());
        }
        try {
            Map<String, Object> properties = new LinkedHashMap<>();
            List<String> required = new ArrayList<>();
            collectRecordProperties(recordType, "", "", options, visiting, properties, required);

            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            if (!properties.isEmpty()) {
                schema.put("properties", Collections.unmodifiableMap(properties));
            }
            if (!required.isEmpty()) {
                schema.put("required", List.copyOf(required));
            }
            schema.put("additionalProperties", recordType.isAnnotationPresent(OpenObject.class));
            OneOfModes oneOfModes = recordType.getAnnotation(OneOfModes.class);
            if (oneOfModes != null && oneOfModes.value().length > 0) {
                List<Map<String, Object>> modes = new ArrayList<>(oneOfModes.value().length);
                for (OneOfModes.Mode mode : oneOfModes.value()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    if (mode.required().length > 0) {
                        m.put("required", List.of(mode.required()));
                    }
                    if (mode.forbidden().length > 0) {
                        List<Map<String, Object>> forbidden = new ArrayList<>(mode.forbidden().length);
                        for (String field : mode.forbidden()) {
                            forbidden.add(Map.of("required", List.of(field)));
                        }
                        m.put("not", Map.of("anyOf", Collections.unmodifiableList(forbidden)));
                    }
                    modes.add(Collections.unmodifiableMap(m));
                }
                schema.put("oneOf", Collections.unmodifiableList(modes));
            }
            Map<String, Object> built = Collections.unmodifiableMap(schema);
            SchemaCustomizer.Use customizer = recordType.getAnnotation(SchemaCustomizer.Use.class);
            if (customizer != null) {
                built = applyCustomizer(customizer.value(), built);
            }
            return built;
        } finally {
            visiting.remove(recordType);
        }
    }

    private static void collectRecordProperties(Class<?> recordType, String prefix, String suffix,
            Options options, Set<Class<?>> visiting,
            Map<String, Object> properties, List<String> required) {
        for (RecordComponent component : recordType.getRecordComponents()) {
            if (isSchemaIgnored(recordType, component)) {
                continue;
            }
            if (!includedInView(recordType, component, options.activeView())) {
                continue;
            }
            JsonUnwrapped unwrapped = findComponentAnnotation(recordType, component, JsonUnwrapped.class);
            if (unwrapped != null && unwrapped.enabled()) {
                Class<?> unwrappedType = component.getType();
                if (!unwrappedType.isRecord()) {
                    throw new IllegalArgumentException("@JsonUnwrapped component '"
                            + component.getName() + "' on " + recordType.getName()
                            + " must be a record type");
                }
                if (!visiting.add(unwrappedType)) {
                    throw new IllegalArgumentException("Cyclic @JsonUnwrapped record reference: "
                            + unwrappedType.getName());
                }
                try {
                    collectRecordProperties(unwrappedType,
                            prefix + unwrapped.prefix(),
                            unwrapped.suffix() + suffix,
                            options, visiting, properties, required);
                } finally {
                    visiting.remove(unwrappedType);
                }
                continue;
            }

            String wireName = prefix + wireName(recordType, component) + suffix;
            if (properties.containsKey(wireName)) {
                throw new IllegalArgumentException("Duplicate JSON property '" + wireName
                        + "' in record " + recordType.getName());
            }
            Param param = findComponentAnnotation(recordType, component, Param.class);
            Items items = findComponentAnnotation(recordType, component, Items.class);
            JsonProperty jsonProp = findComponentAnnotation(recordType, component, JsonProperty.class);
            SchemaCustomizer.Use customizer = findComponentAnnotation(
                    recordType, component, SchemaCustomizer.Use.class);

            Map<String, Object> fieldSchema = schemaForComponent(
                    component.getGenericType(), param, items, customizer, options, visiting);
            properties.put(wireName, fieldSchema);

            boolean isRequired = (param != null && param.required())
                    || (jsonProp != null && jsonProp.required());
            if (isRequired) {
                required.add(wireName);
            }
        }
    }

    private static boolean isSchemaIgnored(Class<?> recordType, RecordComponent component) {
        JsonIgnore ignore = findComponentAnnotation(recordType, component, JsonIgnore.class);
        if (ignore != null && ignore.value()) {
            return true;
        }
        JsonAnySetter anySetter = findComponentAnnotation(recordType, component, JsonAnySetter.class);
        if (anySetter != null && anySetter.enabled()) {
            return true;
        }
        JsonAnyGetter anyGetter = findComponentAnnotation(recordType, component, JsonAnyGetter.class);
        return anyGetter != null && anyGetter.enabled();
    }

    private static boolean includedInView(Class<?> recordType, RecordComponent component,
            Class<?> activeView) {
        if (activeView == null) {
            return true;
        }
        JsonView view = findComponentAnnotation(recordType, component, JsonView.class);
        if (view == null || view.value().length == 0) {
            return true;
        }
        for (Class<?> declaredView : view.value()) {
            if (declaredView.isAssignableFrom(activeView)) {
                return true;
            }
        }
        return false;
    }

    private static String wireName(Class<?> recordType, RecordComponent component) {
        JsonProperty prop = findComponentAnnotation(recordType, component, JsonProperty.class);
        if (prop != null && prop.value() != null && !prop.value().isEmpty()) {
            return prop.value();
        }
        return component.getName();
    }

    /**
     * Resolve an annotation declared on a record component. Annotations whose {@code @Target}
     * omits {@code RECORD_COMPONENT} (such as Jackson's {@code @JsonProperty}, {@code @JsonView},
     * and {@code @JsonUnwrapped}) are placed by javac on the accessor method and backing field.
     */
    private static <A extends java.lang.annotation.Annotation> A findComponentAnnotation(
            Class<?> recordType, RecordComponent component, Class<A> annotationType) {
        A direct = component.getAnnotation(annotationType);
        if (direct != null) {
            return direct;
        }
        Method accessor = component.getAccessor();
        if (accessor != null) {
            A onAccessor = accessor.getAnnotation(annotationType);
            if (onAccessor != null) {
                return onAccessor;
            }
        }
        try {
            Field field = recordType.getDeclaredField(component.getName());
            return field.getAnnotation(annotationType);
        } catch (NoSuchFieldException ignored) {
            return null;
        }
    }

    private static Map<String, Object> schemaForComponent(Type type, Param param, Items items,
            SchemaCustomizer.Use customizer, Options options, Set<Class<?>> visiting) {
        Map<String, Object> base = buildTypeSchema(type, param, items, options, visiting);
        if (customizer != null) {
            base = applyCustomizer(customizer.value(), base);
        }
        boolean nullable = param != null && param.nullable();
        String description = options.includeDescriptions() && param != null ? param.description() : "";
        String defaultValue = param == null ? Param.NO_DEFAULT : param.defaultValue();

        if (nullable) {
            Map<String, Object> wrapped = new LinkedHashMap<>();
            wrapped.put("anyOf", List.of(base, Map.of("type", "null")));
            if (!description.isEmpty()) {
                wrapped.put("description", description);
            }
            if (!Param.NO_DEFAULT.equals(defaultValue)) {
                wrapped.put("default", parseDefault(type, defaultValue));
            }
            return Collections.unmodifiableMap(wrapped);
        }

        Map<String, Object> out = new LinkedHashMap<>(base);
        if (!description.isEmpty()) {
            out.put("description", description);
        }
        if (!Param.NO_DEFAULT.equals(defaultValue)) {
            out.put("default", parseDefault(type, defaultValue));
        }
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Object> buildTypeSchema(Type type, Param param, Items items,
            Options options, Set<Class<?>> visiting) {
        if (type instanceof Class<?> raw) {
            return buildClassSchema(raw, param, items, options, visiting);
        }
        if (type instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> raw) {
            if (Collection.class.isAssignableFrom(raw)) {
                Type elementType = pt.getActualTypeArguments()[0];
                Map<String, Object> schema = new LinkedHashMap<>();
                schema.put("type", "array");
                schema.put("items", buildElementSchema(elementType, items, options, visiting));
                if (param != null) {
                    if (param.minItems() >= 0) schema.put("minItems", param.minItems());
                    if (param.maxItems() >= 0) schema.put("maxItems", param.maxItems());
                    if (param.uniqueItems()) schema.put("uniqueItems", true);
                }
                return Collections.unmodifiableMap(schema);
            }
            if (Map.class.isAssignableFrom(raw)) {
                Type keyType = pt.getActualTypeArguments()[0];
                if (!String.class.equals(keyType)) {
                    throw new IllegalArgumentException(
                            "JSON object maps must have String keys, got: " + keyType);
                }
                Type valueType = pt.getActualTypeArguments()[1];
                Map<String, Object> schema = new LinkedHashMap<>();
                schema.put("type", "object");
                if (Object.class.equals(valueType)) {
                    if (param != null && param.jsonDepth() >= 0) {
                        schema.put("additionalProperties", finiteJsonValue(param.jsonDepth()));
                    } else if (items != null && items.jsonDepth() >= 0) {
                        schema.put("additionalProperties", finiteJsonValue(items.jsonDepth()));
                    } else {
                        schema.put("additionalProperties", true);
                    }
                } else {
                    schema.put("additionalProperties",
                            buildElementSchema(valueType, items, options, visiting));
                }
                if (param != null) {
                    if (param.minProperties() >= 0) schema.put("minProperties", param.minProperties());
                    if (param.maxProperties() >= 0) schema.put("maxProperties", param.maxProperties());
                }
                return Collections.unmodifiableMap(schema);
            }
        }
        throw new IllegalArgumentException("Unsupported schema field type: " + type.getTypeName());
    }

    private static Map<String, Object> buildClassSchema(Class<?> raw, Param param, Items items,
            Options options, Set<Class<?>> visiting) {
        if (raw == Object.class) {
            if (param != null && param.openJsonValue()) {
                return openJsonValueSchema();
            }
            if (param != null && param.anyOf().length > 0) {
                List<Map<String, Object>> branches = new ArrayList<>(param.anyOf().length);
                for (Class<?> branch : param.anyOf()) {
                    branches.add(buildBranchSchema(branch, param, items, options, visiting));
                }
                return Map.of("anyOf", Collections.unmodifiableList(branches));
            }
            if (param != null && param.jsonDepth() >= 0) {
                return finiteJsonValue(param.jsonDepth());
            }
            return Map.of();
        }
        if (raw == Map.class) {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            if (param != null && param.jsonDepth() >= 0) {
                schema.put("additionalProperties", finiteJsonValue(param.jsonDepth()));
            } else {
                schema.put("additionalProperties", true);
            }
            if (param != null) {
                if (param.minProperties() >= 0) schema.put("minProperties", param.minProperties());
                if (param.maxProperties() >= 0) schema.put("maxProperties", param.maxProperties());
            }
            return Collections.unmodifiableMap(schema);
        }
        if (raw == String.class) {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "string");
            if (param != null) {
                if (param.minLength() >= 0) schema.put("minLength", param.minLength());
                if (param.maxLength() >= 0) schema.put("maxLength", param.maxLength());
                if (!param.pattern().isEmpty()) schema.put("pattern", param.pattern());
                if (!param.format().isEmpty()) schema.put("format", param.format());
                if (param.enumValues().length > 0) schema.put("enum", List.of(param.enumValues()));
                if (!Param.NO_CONST.equals(param.constString())) {
                    schema.put("const", param.constString());
                }
            }
            return Collections.unmodifiableMap(schema);
        }
        if (raw == boolean.class || raw == Boolean.class) {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "boolean");
            if (param != null && param.constBoolean() != Param.BooleanConst.NONE) {
                schema.put("const", param.constBoolean() == Param.BooleanConst.TRUE);
            }
            return Collections.unmodifiableMap(schema);
        }
        if (raw == int.class || raw == Integer.class
                || raw == long.class || raw == Long.class
                || raw == short.class || raw == Short.class) {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "integer");
            if (param != null) {
                if (param.min() != Long.MIN_VALUE) schema.put("minimum", narrowNumber(param.min()));
                if (param.max() != Long.MAX_VALUE) schema.put("maximum", narrowNumber(param.max()));
            }
            return Collections.unmodifiableMap(schema);
        }
        if (raw == double.class || raw == Double.class
                || raw == float.class || raw == Float.class
                || raw == BigDecimal.class) {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "number");
            if (param != null) {
                if (param.minNumber() != Double.NEGATIVE_INFINITY) {
                    schema.put("minimum", param.minNumber());
                }
                if (param.maxNumber() != Double.POSITIVE_INFINITY) {
                    schema.put("maximum", param.maxNumber());
                }
            }
            return Collections.unmodifiableMap(schema);
        }
        if (raw.isEnum()) {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "string");
            if (param != null) {
                if (param.minLength() >= 0) schema.put("minLength", param.minLength());
                if (param.maxLength() >= 0) schema.put("maxLength", param.maxLength());
            }
            schema.put("enum", enumWireValues(raw));
            return Collections.unmodifiableMap(schema);
        }
        if (raw.isRecord()) {
            return buildRecordObject(raw, options, visiting);
        }
        if (raw.isSealed()) {
            Class<?>[] permitted = raw.getPermittedSubclasses();
            if (permitted == null || permitted.length == 0) {
                throw new IllegalArgumentException(
                        "Sealed interface has no permitted subclasses: " + raw.getName());
            }
            List<Map<String, Object>> variants = new ArrayList<>(permitted.length);
            for (Class<?> sub : permitted) {
                if (!sub.isRecord()) {
                    throw new IllegalArgumentException("Permitted subtype of sealed schema "
                            + raw.getName() + " must be a record: " + sub.getName());
                }
                variants.add(buildRecordObject(sub, options, visiting));
            }
            return Map.of("anyOf", Collections.unmodifiableList(variants));
        }
        throw new IllegalArgumentException("Unsupported schema class: " + raw.getName());
    }

    private static Map<String, Object> buildElementSchema(Type elementType, Items items,
            Options options, Set<Class<?>> visiting) {
        if (elementType instanceof Class<?> raw) {
            Map<String, Object> inner;
            if (raw == Object.class) {
                if (items != null && items.anyOf().length > 0) {
                    List<Map<String, Object>> branches = new ArrayList<>(items.anyOf().length);
                    for (Class<?> branch : items.anyOf()) {
                        branches.add(buildElementBranchSchema(branch, items, options, visiting));
                    }
                    inner = Map.of("anyOf", Collections.unmodifiableList(branches));
                } else if (items != null && items.jsonDepth() >= 0) {
                    inner = finiteJsonValue(items.jsonDepth());
                } else {
                    inner = Map.of();
                }
            } else if (raw == String.class) {
                Map<String, Object> schema = new LinkedHashMap<>();
                schema.put("type", "string");
                if (items != null) {
                    if (items.minLength() >= 0) schema.put("minLength", items.minLength());
                    if (items.maxLength() >= 0) schema.put("maxLength", items.maxLength());
                    if (!items.pattern().isEmpty()) schema.put("pattern", items.pattern());
                    if (!items.format().isEmpty()) schema.put("format", items.format());
                    if (items.enumValues().length > 0) {
                        schema.put("enum", List.of(items.enumValues()));
                    }
                }
                inner = Collections.unmodifiableMap(schema);
            } else if (raw == int.class || raw == Integer.class
                    || raw == long.class || raw == Long.class) {
                Map<String, Object> schema = new LinkedHashMap<>();
                schema.put("type", "integer");
                if (items != null) {
                    if (items.min() != Long.MIN_VALUE) {
                        schema.put("minimum", narrowNumber(items.min()));
                    }
                    if (items.max() != Long.MAX_VALUE) {
                        schema.put("maximum", narrowNumber(items.max()));
                    }
                }
                inner = Collections.unmodifiableMap(schema);
            } else if (raw == double.class || raw == Double.class
                    || raw == float.class || raw == Float.class
                    || raw == BigDecimal.class) {
                Map<String, Object> schema = new LinkedHashMap<>();
                schema.put("type", "number");
                if (items != null) {
                    if (items.minNumber() != Double.NEGATIVE_INFINITY) {
                        schema.put("minimum", items.minNumber());
                    }
                    if (items.maxNumber() != Double.POSITIVE_INFINITY) {
                        schema.put("maximum", items.maxNumber());
                    }
                }
                inner = Collections.unmodifiableMap(schema);
            } else {
                inner = buildClassSchema(raw, null, null, options, visiting);
            }
            if (items != null && options.includeDescriptions() && !items.description().isEmpty()) {
                Map<String, Object> withDesc = new LinkedHashMap<>(inner);
                withDesc.put("description", items.description());
                inner = Collections.unmodifiableMap(withDesc);
            }
            if (items != null && items.nullable()) {
                return Map.of("anyOf", List.of(inner, Map.of("type", "null")));
            }
            return inner;
        }
        return buildTypeSchema(elementType, null, items, options, visiting);
    }

    private static Map<String, Object> buildBranchSchema(Class<?> branch, Param param, Items items,
            Options options, Set<Class<?>> visiting) {
        if (branch == String.class) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("type", "string");
            if (param.minLength() >= 0) s.put("minLength", param.minLength());
            if (param.maxLength() >= 0) s.put("maxLength", param.maxLength());
            if (!param.pattern().isEmpty()) s.put("pattern", param.pattern());
            return Collections.unmodifiableMap(s);
        }
        if (Collection.class.isAssignableFrom(branch)) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("type", "array");
            s.put("items", buildElementSchema(String.class, items, options, visiting));
            if (param.minItems() >= 0) s.put("minItems", param.minItems());
            if (param.maxItems() >= 0) s.put("maxItems", param.maxItems());
            if (param.uniqueItems()) s.put("uniqueItems", true);
            return Collections.unmodifiableMap(s);
        }
        if (Map.class.isAssignableFrom(branch)) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("type", "object");
            s.put("additionalProperties",
                    param.jsonDepth() >= 0 ? finiteJsonValue(param.jsonDepth()) : true);
            if (param.minProperties() >= 0) s.put("minProperties", param.minProperties());
            if (param.maxProperties() >= 0) s.put("maxProperties", param.maxProperties());
            return Collections.unmodifiableMap(s);
        }
        return buildClassSchema(branch, null, null, options, visiting);
    }

    private static Map<String, Object> buildElementBranchSchema(Class<?> branch, Items items,
            Options options, Set<Class<?>> visiting) {
        if (branch == String.class) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("type", "string");
            if (items.minLength() >= 0) s.put("minLength", items.minLength());
            if (items.maxLength() >= 0) s.put("maxLength", items.maxLength());
            if (!items.pattern().isEmpty()) s.put("pattern", items.pattern());
            return Collections.unmodifiableMap(s);
        }
        if (Map.class.isAssignableFrom(branch)) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("type", "object");
            s.put("additionalProperties",
                    items.jsonDepth() >= 0 ? finiteJsonValue(items.jsonDepth()) : true);
            return Collections.unmodifiableMap(s);
        }
        return buildClassSchema(branch, null, null, options, visiting);
    }

    private static Map<String, Object> applyCustomizer(
            Class<? extends SchemaCustomizer> customizerClass, Map<String, Object> base) {
        try {
            var ctor = customizerClass.getDeclaredConstructor();
            ctor.setAccessible(true);
            SchemaCustomizer instance = ctor.newInstance();
            return ImmutableJson.map(instance.customize(base));
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException(
                    "Failed to instantiate SchemaCustomizer " + customizerClass.getName(), e);
        }
    }

    private static Map<String, Object> openJsonValueSchema() {
        return Map.of("anyOf", List.of(
                Map.of("type", "string"),
                Map.of("type", "number"),
                Map.of("type", "boolean"),
                Map.of("type", "null"),
                Map.of("type", "object", "additionalProperties", true),
                Map.of("type", "array")));
    }

    private static Map<String, Object> finiteJsonValue(int depth) {
        if (depth <= 0) {
            return Map.of("anyOf", List.of(
                    Map.of("type", "string"),
                    Map.of("type", "number"),
                    Map.of("type", "boolean"),
                    Map.of("type", "null")));
        }
        Map<String, Object> child = finiteJsonValue(depth - 1);
        return Map.of("anyOf", List.of(
                Map.of("type", "string"),
                Map.of("type", "number"),
                Map.of("type", "boolean"),
                Map.of("type", "null"),
                Map.of("type", "object", "additionalProperties", child),
                Map.of("type", "array", "items", child)));
    }

    private static List<String> enumWireValues(Class<?> enumClass) {
        Object[] constants = enumClass.getEnumConstants();
        Method jsonValueMethod = findJsonValueMethod(enumClass);
        List<String> values = new ArrayList<>(constants.length);
        for (Object constant : constants) {
            Enum<?> e = (Enum<?>) constant;
            if (jsonValueMethod != null) {
                try {
                    Object value = jsonValueMethod.invoke(e);
                    if (value != null) {
                        values.add(String.valueOf(value));
                        continue;
                    }
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalStateException("Failed to read @JsonValue on " + enumClass, ex);
                }
            }
            String fieldProp = enumFieldJsonProperty(enumClass, e.name());
            values.add(fieldProp != null ? fieldProp : e.name());
        }
        return Collections.unmodifiableList(values);
    }

    private static Method findJsonValueMethod(Class<?> enumClass) {
        for (Method m : enumClass.getDeclaredMethods()) {
            JsonValue jv = m.getAnnotation(JsonValue.class);
            if (jv != null && jv.value() && m.getParameterCount() == 0) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static String enumFieldJsonProperty(Class<?> enumClass, String constantName) {
        try {
            Field f = enumClass.getField(constantName);
            JsonProperty prop = f.getAnnotation(JsonProperty.class);
            if (prop != null && !prop.value().isEmpty()) {
                return prop.value();
            }
        } catch (NoSuchFieldException ignored) {
            // Enum constant field always exists; fall back to Enum.name().
        }
        return null;
    }

    private static Number narrowNumber(long value) {
        if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) {
            return (int) value;
        }
        return value;
    }

    private static Object parseDefault(Type type, String raw) {
        if (type == boolean.class || type == Boolean.class) {
            return Boolean.parseBoolean(raw);
        }
        if (type == int.class || type == Integer.class || type == short.class || type == Short.class) {
            return Integer.parseInt(raw);
        }
        if (type == long.class || type == Long.class) {
            return narrowNumber(Long.parseLong(raw));
        }
        if (type == double.class || type == Double.class
                || type == float.class || type == Float.class
                || type == BigDecimal.class) {
            return Double.parseDouble(raw);
        }
        return raw;
    }
}
