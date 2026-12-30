package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Discovers {@link McpPrompt}-annotated methods and binds raw MCP prompt argument maps to typed
 * Java {@link Record} arguments.
 */
public final class AnnotatedPromptScanner {

    private static final Pattern NAME_PATTERN = Pattern.compile("[a-z][a-z0-9_]*");

    private AnnotatedPromptScanner() {
    }

    /** Scan all {@link McpPrompt} declarations on {@code targetClass} in deterministic order. */
    public static List<AnnotatedPromptSpec> scan(Class<?> targetClass) {
        if (targetClass == null) {
            throw new IllegalArgumentException("targetClass must not be null");
        }
        Map<String, AnnotatedPromptSpec> discovered = new LinkedHashMap<>();
        for (Method method : targetClass.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) {
                continue;
            }
            McpPrompt annotation = method.getAnnotation(McpPrompt.class);
            if (annotation == null) {
                continue;
            }
            if (!targetClass.isInterface() && Modifier.isAbstract(method.getModifiers())) {
                continue;
            }
            AnnotatedPromptSpec spec = buildSpec(method, annotation);
            if (discovered.putIfAbsent(spec.name(), spec) != null) {
                throw new IllegalStateException("Duplicate @McpPrompt declaration for '"
                        + spec.name() + "' on " + targetClass.getName());
            }
        }
        List<AnnotatedPromptSpec> result = new ArrayList<>(discovered.values());
        result.sort(Comparator.comparingInt(AnnotatedPromptSpec::order)
                .thenComparing(AnnotatedPromptSpec::name));
        return List.copyOf(result);
    }

    /** Invoke a scanned {@link AnnotatedPromptSpec} on {@code provider} with raw MCP arguments. */
    public static String invoke(Object provider, AnnotatedPromptSpec spec, Map<String, Object> rawArgs) {
        Method method = spec.method();
        method.setAccessible(true);
        try {
            Object rendered;
            if (spec.inputType() == null) {
                rendered = method.invoke(provider);
            } else {
                Object bound = bindArguments(spec.inputType(), rawArgs);
                rendered = method.invoke(provider, bound);
            }
            return rendered == null ? "" : String.valueOf(rendered);
        } catch (InvocationTargetException invoked) {
            Throwable cause = invoked.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Prompt '" + spec.name() + "' threw checked exception", cause);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to invoke prompt '" + spec.name() + "'", ex);
        }
    }

    private static AnnotatedPromptSpec buildSpec(Method method, McpPrompt annotation) {
        String name = annotation.name();
        if (!NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "@McpPrompt name is not a stable MCP name: '" + name + "'");
        }
        if (method.getReturnType() != String.class) {
            throw new IllegalArgumentException("@McpPrompt method "
                    + method.getDeclaringClass().getSimpleName() + "#" + method.getName()
                    + " must return String");
        }
        Class<?>[] params = method.getParameterTypes();
        if (params.length > 1) {
            throw new IllegalArgumentException("@McpPrompt method "
                    + method.getDeclaringClass().getSimpleName() + "#" + method.getName()
                    + " may declare at most 1 parameter");
        }
        Class<?> inputType = null;
        List<AnnotatedPromptSpec.ArgumentSpec> args = List.of();
        if (params.length == 1) {
            inputType = params[0];
            if (!inputType.isRecord()) {
                throw new IllegalArgumentException("@McpPrompt method "
                        + method.getDeclaringClass().getSimpleName() + "#" + method.getName()
                        + " parameter must be a record (got " + inputType.getName() + ")");
            }
            args = extractArguments(inputType);
        }
        return new AnnotatedPromptSpec(
                name,
                annotation.description(),
                annotation.order(),
                annotation.headless(),
                args,
                method,
                inputType);
    }

    private static List<AnnotatedPromptSpec.ArgumentSpec> extractArguments(Class<?> recordType) {
        List<AnnotatedPromptSpec.ArgumentSpec> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (RecordComponent component : recordType.getRecordComponents()) {
            if (component.getType() != String.class) {
                throw new IllegalArgumentException("Prompt argument component '"
                        + component.getName() + "' on " + recordType.getName()
                        + " must be String");
            }
            String wireName = wireName(recordType, component);
            if (!NAME_PATTERN.matcher(wireName).matches()) {
                throw new IllegalArgumentException("Prompt argument name is invalid: '"
                        + wireName + "' on " + recordType.getName());
            }
            if (!seen.add(wireName)) {
                throw new IllegalArgumentException("Duplicate prompt argument '"
                        + wireName + "' on " + recordType.getName());
            }
            Param param = component.getAnnotation(Param.class);
            if (param == null || param.description().isBlank()) {
                throw new IllegalArgumentException("Prompt argument '" + wireName + "' on "
                        + recordType.getName() + " must declare @Param(description = ...)");
            }
            out.add(new AnnotatedPromptSpec.ArgumentSpec(
                    wireName, param.description(), param.required()));
        }
        return List.copyOf(out);
    }

    private static Object bindArguments(Class<?> recordType, Map<String, Object> rawArgs)
            throws ReflectiveOperationException {
        RecordComponent[] components = recordType.getRecordComponents();
        Class<?>[] paramTypes = new Class<?>[components.length];
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            paramTypes[i] = components[i].getType();
            String key = wireName(recordType, components[i]);
            values[i] = extractTrimmed(rawArgs, key);
        }
        Constructor<?> ctor = recordType.getDeclaredConstructor(paramTypes);
        ctor.setAccessible(true);
        return ctor.newInstance(values);
    }

    private static String extractTrimmed(Map<String, Object> args, String key) {
        if (args == null) {
            return null;
        }
        Object value = args.get(key);
        if (value == null) {
            return null;
        }
        String trimmed = String.valueOf(value).trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String wireName(Class<?> recordType, RecordComponent component) {
        JsonProperty prop = findJsonProperty(recordType, component);
        if (prop != null && prop.value() != null && !prop.value().isEmpty()) {
            return prop.value();
        }
        return component.getName();
    }

    private static JsonProperty findJsonProperty(Class<?> recordType, RecordComponent component) {
        JsonProperty direct = component.getAnnotation(JsonProperty.class);
        if (direct != null) {
            return direct;
        }
        Method accessor = component.getAccessor();
        if (accessor != null) {
            JsonProperty onAccessor = accessor.getAnnotation(JsonProperty.class);
            if (onAccessor != null) {
                return onAccessor;
            }
        }
        try {
            Field field = recordType.getDeclaredField(component.getName());
            return field.getAnnotation(JsonProperty.class);
        } catch (NoSuchFieldException ignored) {
            return null;
        }
    }
}
