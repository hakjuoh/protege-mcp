package io.github.hakjuoh.protege_mcp.contracts.schema;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas;
import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.UntypedOutputTools;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Discovers {@link McpTool}-annotated methods on a provider class or shared API interface and
 * compiles their validated input/output JSON Schemas via {@link RecordSchemaGenerator}.
 *
 * <p>Resolution order for each method on a concrete provider class is:
 * <ol>
 *   <li>{@link McpTool} directly on the declared method (typical for runtime-specific tools)</li>
 *   <li>{@link McpTool} on a matching method of an implemented interface (typical for tools shared
 *       across runtimes)</li>
 * </ol>
 */
public final class AnnotatedToolScanner {

    /**
     * Scanner options controlling the active Jackson {@code @JsonView} and whether output-field
     * {@link Param#description()} text is emitted into the generated output schema.
     */
    public record Options(Class<?> activeView, boolean includeOutputDescriptions) {
        public static final Options DEFAULT = new Options(null, true);

        public static Options withView(Class<?> activeView) {
            return new Options(activeView, true);
        }

        public static Options withoutOutputDescriptions(Class<?> activeView) {
            return new Options(activeView, false);
        }
    }

    private AnnotatedToolScanner() {
    }

    /** Scan all {@link McpTool} definitions on {@code targetClass} without view filtering. */
    public static List<AnnotatedToolSpec> scan(Class<?> targetClass) {
        return scan(targetClass, Options.DEFAULT);
    }

    /**
     * Scan all {@link McpTool} definitions on {@code targetClass} using an optional Jackson
     * {@code @JsonView} active view, sorted deterministically by {@link BuiltInTool#ordinal()}.
     */
    public static List<AnnotatedToolSpec> scan(Class<?> targetClass, Class<?> activeView) {
        return scan(targetClass, Options.withView(activeView));
    }

    /** Scan all {@link McpTool} definitions on {@code targetClass} using explicit {@link Options}. */
    public static List<AnnotatedToolSpec> scan(Class<?> targetClass, Options options) {
        if (targetClass == null) {
            throw new IllegalArgumentException("targetClass must not be null");
        }
        Options effective = options == null ? Options.DEFAULT : options;
        Map<BuiltInTool, AnnotatedToolSpec> discovered = new LinkedHashMap<>();
        for (Method method : targetClass.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) {
                continue;
            }
            McpTool annotation = findAnnotation(targetClass, method);
            if (annotation == null) {
                continue;
            }
            if (!targetClass.isInterface() && Modifier.isAbstract(method.getModifiers())) {
                continue;
            }
            AnnotatedToolSpec spec = buildSpec(method, annotation, effective);
            if (discovered.putIfAbsent(spec.tool(), spec) != null) {
                throw new IllegalStateException("Duplicate @McpTool declaration for '"
                        + spec.name() + "' on " + targetClass.getName());
            }
        }
        List<AnnotatedToolSpec> result = new ArrayList<>(discovered.values());
        result.sort(Comparator.comparingInt(spec -> spec.tool().ordinal()));
        return List.copyOf(result);
    }

    /** Look up one {@link McpTool} definition on {@code targetClass} without view filtering. */
    public static AnnotatedToolSpec scanOne(Class<?> targetClass, BuiltInTool tool) {
        return scanOne(targetClass, tool, Options.DEFAULT);
    }

    /** Look up one {@link McpTool} definition on {@code targetClass} by its {@link BuiltInTool}. */
    public static AnnotatedToolSpec scanOne(Class<?> targetClass, BuiltInTool tool,
            Class<?> activeView) {
        return scanOne(targetClass, tool, Options.withView(activeView));
    }

    /** Look up one {@link McpTool} definition on {@code targetClass} using explicit {@link Options}. */
    public static AnnotatedToolSpec scanOne(Class<?> targetClass, BuiltInTool tool,
            Options options) {
        for (AnnotatedToolSpec spec : scan(targetClass, options)) {
            if (spec.tool() == tool) {
                return spec;
            }
        }
        throw new IllegalArgumentException("No @McpTool declaration for '"
                + tool.wireName() + "' on " + targetClass.getName());
    }

    private static AnnotatedToolSpec buildSpec(Method method, McpTool annotation,
            Options options) {
        BuiltInTool tool = annotation.tool();
        String name = tool.wireName();

        Class<?>[] params = method.getParameterTypes();
        if (params.length > 2) {
            throw new IllegalArgumentException("@McpTool method " + methodDescription(method)
                    + " may declare at most 2 parameters (input record and optional context)");
        }

        Class<?> inputType = resolveInputType(method, annotation, params);
        boolean acceptsExtraContext = params.length == 2;
        if (acceptsExtraContext && inputType == null) {
            throw new IllegalArgumentException("@McpTool method " + methodDescription(method)
                    + " with 2 parameters must declare a record as its first parameter");
        }

        Map<String, Object> inputSchema = inputType == null
                ? RecordSchemaGenerator.emptyObjectSchema()
                : RecordSchemaGenerator.objectSchema(inputType,
                        RecordSchemaGenerator.Options.withView(options.activeView()));
        ToolSchemaValidator.validateInput(inputSchema,
                "annotated tool '" + name + "' input");

        Class<?> outputType = resolveOutputType(method, annotation);
        Map<String, Object> outputSchema;
        if (outputType != null) {
            RecordSchemaGenerator.Options outputOptions = new RecordSchemaGenerator.Options(
                    options.activeView(), options.includeOutputDescriptions());
            outputSchema = RecordSchemaGenerator.objectSchema(outputType, outputOptions);
            ToolSchemaValidator.validateTypedOutput(outputSchema,
                    "annotated tool '" + name + "' output");
        } else if (UntypedOutputTools.liveTools().contains(name)
                || UntypedOutputTools.headlessTools().contains(name)) {
            outputSchema = ToolContractSchemas.openSuccessSchema();
            ToolSchemaValidator.validateOutput(outputSchema,
                    "annotated tool '" + name + "' output");
        } else {
            throw new IllegalArgumentException("@McpTool method " + methodDescription(method)
                    + " must return a record or declare @McpTool(output = <Record>.class)");
        }

        return new AnnotatedToolSpec(
                tool,
                annotation.title(),
                annotation.description(),
                annotation.readOnly(),
                annotation.destructive(),
                annotation.idempotent(),
                annotation.openWorld(),
                inputSchema,
                outputSchema,
                method,
                inputType,
                acceptsExtraContext);
    }

    private static Class<?> resolveInputType(Method method, McpTool annotation, Class<?>[] params) {
        if (annotation.input() != Void.class) {
            if (!annotation.input().isRecord()) {
                throw new IllegalArgumentException("@McpTool(input=...) on "
                        + methodDescription(method) + " must be a record type");
            }
            return annotation.input();
        }
        if (params.length == 0) {
            return null;
        }
        if (!params[0].isRecord()) {
            throw new IllegalArgumentException("@McpTool method " + methodDescription(method)
                    + " first parameter must be a record type (got " + params[0].getName() + ")");
        }
        return params[0];
    }

    private static Class<?> resolveOutputType(Method method, McpTool annotation) {
        if (annotation.output() != Void.class) {
            if (!annotation.output().isRecord()) {
                throw new IllegalArgumentException("@McpTool(output=...) on "
                        + methodDescription(method) + " must be a record type");
            }
            return annotation.output();
        }
        Class<?> returnType = method.getReturnType();
        if (returnType.isRecord() && !isMcpTransportEnvelope(returnType)) {
            return returnType;
        }
        return null;
    }

    private static boolean isMcpTransportEnvelope(Class<?> type) {
        return "io.modelcontextprotocol.spec.McpSchema$CallToolResult".equals(type.getName());
    }

    private static McpTool findAnnotation(Class<?> owner, Method method) {
        McpTool direct = method.getAnnotation(McpTool.class);
        if (direct != null) {
            return direct;
        }
        return findOnInterfaces(owner, method.getName(), method.getParameterTypes());
    }

    private static McpTool findOnInterfaces(Class<?> type, String name, Class<?>[] paramTypes) {
        for (Class<?> iface : type.getInterfaces()) {
            try {
                Method candidate = iface.getDeclaredMethod(name, paramTypes);
                McpTool found = candidate.getAnnotation(McpTool.class);
                if (found != null) {
                    return found;
                }
            } catch (NoSuchMethodException ignored) {
                // Continue searching superinterfaces.
            }
            McpTool nested = findOnInterfaces(iface, name, paramTypes);
            if (nested != null) {
                return nested;
            }
        }
        return null;
    }

    private static String methodDescription(Method method) {
        return method.getDeclaringClass().getSimpleName() + "#" + method.getName();
    }
}
