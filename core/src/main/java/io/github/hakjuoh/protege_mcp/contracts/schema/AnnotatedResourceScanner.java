package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Discovers {@link McpResource}-annotated methods and invokes them to read text resource contents.
 */
public final class AnnotatedResourceScanner {

    private static final Pattern NAME_PATTERN = Pattern.compile("[a-z][a-z0-9_-]*");

    private AnnotatedResourceScanner() {
    }

    /** Scan all {@link McpResource} declarations on {@code targetClass} in deterministic order. */
    public static List<AnnotatedResourceSpec> scan(Class<?> targetClass) {
        if (targetClass == null) {
            throw new IllegalArgumentException("targetClass must not be null");
        }
        Map<String, AnnotatedResourceSpec> discovered = new LinkedHashMap<>();
        Set<String> names = new LinkedHashSet<>();
        for (Method method : targetClass.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) {
                continue;
            }
            McpResource annotation = method.getAnnotation(McpResource.class);
            if (annotation == null) {
                continue;
            }
            if (!targetClass.isInterface() && Modifier.isAbstract(method.getModifiers())) {
                continue;
            }
            AnnotatedResourceSpec spec = buildSpec(method, annotation);
            if (discovered.putIfAbsent(spec.uri(), spec) != null) {
                throw new IllegalStateException("Duplicate @McpResource declaration for URI '"
                        + spec.uri() + "' on " + targetClass.getName());
            }
            if (!names.add(spec.name())) {
                throw new IllegalStateException("Duplicate @McpResource declaration for name '"
                        + spec.name() + "' on " + targetClass.getName());
            }
        }
        List<AnnotatedResourceSpec> result = new ArrayList<>(discovered.values());
        result.sort(Comparator.comparingInt(AnnotatedResourceSpec::order)
                .thenComparing(AnnotatedResourceSpec::uri));
        return List.copyOf(result);
    }

    /** Invoke a scanned {@link AnnotatedResourceSpec} on {@code provider} to read its content. */
    public static String invoke(Object provider, AnnotatedResourceSpec spec) {
        Method method = spec.method();
        method.setAccessible(true);
        try {
            Object content = method.invoke(provider);
            return content == null ? "" : String.valueOf(content);
        } catch (InvocationTargetException invoked) {
            Throwable cause = invoked.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(
                    "Resource '" + spec.uri() + "' threw checked exception", cause);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to invoke resource '" + spec.uri() + "'", ex);
        }
    }

    private static AnnotatedResourceSpec buildSpec(Method method, McpResource annotation) {
        String uri = annotation.uri();
        validateUri(uri);
        String name = annotation.name();
        if (!NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "@McpResource name is not a stable MCP name: '" + name + "'");
        }
        if (method.getReturnType() != String.class) {
            throw new IllegalArgumentException("@McpResource method "
                    + method.getDeclaringClass().getSimpleName() + "#" + method.getName()
                    + " must return String");
        }
        if (method.getParameterCount() != 0) {
            throw new IllegalArgumentException("@McpResource method "
                    + method.getDeclaringClass().getSimpleName() + "#" + method.getName()
                    + " must declare 0 parameters");
        }
        return new AnnotatedResourceSpec(
                uri,
                name,
                annotation.title(),
                annotation.description(),
                annotation.mimeType(),
                annotation.order(),
                annotation.headless(),
                method);
    }

    private static void validateUri(String uri) {
        if (uri == null || uri.isBlank()) {
            throw new IllegalArgumentException("@McpResource uri must be non-blank");
        }
        URI parsed;
        try {
            parsed = URI.create(uri);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("@McpResource uri is invalid: '" + uri + "'", ex);
        }
        if (parsed.getScheme() == null || parsed.getScheme().isBlank()) {
            throw new IllegalArgumentException(
                    "@McpResource uri must include a scheme: '" + uri + "'");
        }
    }
}
