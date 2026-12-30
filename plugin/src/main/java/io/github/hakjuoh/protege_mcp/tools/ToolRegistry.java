package io.github.hakjuoh.protege_mcp.tools;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.catalog.McpCatalog;
import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolSpec;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.core.auth.CapabilityAuthorizer;
import io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog;
import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.UntypedOutputTools;
import io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas;
import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.contracts.ToolError;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.server.McpAccessException;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;

/**
 * Collects the {@link SyncToolSpecification}s contributed by {@code @McpTool}-annotated providers
 * during catalog assembly. Each {@link #tool} call is delegated to {@link ToolSpecs#of}, so the
 * (validated) factory remains the single point where a specification is constructed.
 *
 * <p>A registry is single-use per {@link ToolCatalog#buildAll}: each provider registers into one
 * shared instance in declaration order and {@link #buildComplete()} verifies parity against
 * {@link McpCatalog} before yielding the accumulated list.
 */
public final class ToolRegistry {

    private static final ObjectMapper JSON = ContractJson.mapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final ThreadLocal<McpSyncServerExchange> CURRENT_EXCHANGE = new ThreadLocal<>();
    private static final ThreadLocal<Map<String, Object>> CURRENT_ARGUMENTS = new ThreadLocal<>();

    private final List<SyncToolSpecification> specs = new ArrayList<>();
    private final Set<String> registeredNames = new LinkedHashSet<>();
    private final Map<String, RegisteredDefinition> registeredDefinitions = new LinkedHashMap<>();
    private final WorkspaceAudit audit;
    private final PrincipalExecutionGate executions;

    public ToolRegistry() {
        this(null, null);
    }

    ToolRegistry(WorkspaceAudit audit) {
        this(audit, null);
    }

    ToolRegistry(WorkspaceAudit audit, PrincipalExecutionGate executions) {
        this.audit = audit;
        this.executions = executions;
    }

    /**
     * Register a handler by name, resolving its description and schemas from {@link McpCatalog}.
     */
    public ToolRegistry tool(String name,
            BiFunction<McpSyncServerExchange, CallToolRequest, CallToolResult> handler) {
        McpCatalog.ToolDefinition definition = McpCatalog.get().tool(name);
        Set<String> required = ToolCapabilityCatalog.required(name);
        return tool(definition.name(), definition.description(), definition.inputSchema(),
                definition.outputSchema(), definition.errorSchema(), definition.annotations(),
                required, handler);
    }

    /**
     * Register every {@code @McpTool}-annotated method on {@code provider} using the default live
     * schema view ({@link SchemaViews.DynamicPolicy}).
     */
    public ToolRegistry registerAnnotated(Object provider) {
        return registerAnnotated(provider, SchemaViews.DynamicPolicy.class);
    }

    /**
     * Register every {@code @McpTool}-annotated method on {@code provider} using the supplied
     * Jackson {@code @JsonView} active view (or {@code null} for all fields).
     */
    public ToolRegistry registerAnnotated(Object provider, Class<?> activeView) {
        if (provider == null) {
            throw new IllegalArgumentException("Annotated tool provider must not be null.");
        }
        List<AnnotatedToolSpec> discovered = AnnotatedToolScanner.scan(
                provider.getClass(), activeView);
        if (discovered.isEmpty()) {
            throw new IllegalArgumentException("No @McpTool-annotated methods found on "
                    + provider.getClass().getName());
        }
        for (AnnotatedToolSpec spec : discovered) {
            Method method = spec.method();
            if (spec.acceptsExtraContext()) {
                Class<?> ctxParam = method.getParameterTypes()[1];
                if (!ctxParam.isAssignableFrom(McpSyncServerExchange.class)) {
                    throw new IllegalArgumentException("@McpTool method "
                            + method.getDeclaringClass().getSimpleName() + "#" + method.getName()
                            + " second parameter must accept McpSyncServerExchange (got "
                            + ctxParam.getName() + ")");
                }
            }
            method.setAccessible(true);
            ToolAnnotations annotations = ToolAnnotations.builder()
                    .title(spec.title())
                    .readOnlyHint(spec.readOnly())
                    .destructiveHint(spec.destructive())
                    .idempotentHint(spec.idempotent())
                    .openWorldHint(spec.openWorld())
                    .build();
            Set<String> required = ToolCapabilityCatalog.required(spec.name());
            tool(spec.name(), spec.description(), spec.inputSchema(), spec.outputSchema(),
                    ToolContractSchemas.errorSchema(), annotations, required,
                    (exchange, request) -> invokeAnnotated(provider, spec, exchange, request));
        }
        return this;
    }

    /** Current {@link McpSyncServerExchange} bound while a registered tool handler executes. */
    static McpSyncServerExchange currentExchange() {
        return CURRENT_EXCHANGE.get();
    }

    /** Raw JSON arguments map bound while a registered tool handler executes (preserves explicit nulls). */
    static Map<String, Object> currentArguments() {
        Map<String, Object> args = CURRENT_ARGUMENTS.get();
        return args == null ? Map.of() : args;
    }

    private static CallToolResult invokeAnnotated(Object provider, AnnotatedToolSpec spec,
            McpSyncServerExchange exchange, CallToolRequest request) {
        Object input = null;
        if (spec.inputType() != null) {
            try {
                input = JSON.convertValue(Tools.args(request), spec.inputType());
            } catch (IllegalArgumentException invalid) {
                throw new ToolArgException("invalid_request",
                        "Tool '" + spec.name() + "' arguments could not be bound: "
                                + invalid.getMessage(),
                        Map.of("effects_prevented", true), false);
            }
        }
        Object rawResult;
        try {
            Method method = spec.method();
            if (spec.acceptsExtraContext()) {
                rawResult = method.invoke(provider, input, exchange);
            } else if (spec.inputType() != null) {
                rawResult = method.invoke(provider, input);
            } else {
                rawResult = method.invoke(provider);
            }
        } catch (InvocationTargetException invoked) {
            Throwable cause = invoked.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Annotated tool '" + spec.name() + "' threw checked exception",
                    cause);
        } catch (IllegalAccessException illegal) {
            throw new IllegalStateException("Cannot invoke annotated tool '" + spec.name() + "'", illegal);
        }
        if (rawResult instanceof CallToolResult result) {
            return result;
        }
        if (rawResult instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> body = (Map<String, Object>) map;
            return Tools.ok(body);
        }
        if (rawResult == null) {
            return null;
        }
        Map<String, Object> converted = JSON.convertValue(rawResult, MAP_TYPE);
        return Tools.ok(converted);
    }

    /**
     * Register explicitly supplied metadata. Retained for focused factory tests and extensions that
     * are not part of the built-in catalog. Every registered handler crosses the same guarded
     * execution boundary so providers only implement their processing logic.
     */
    public ToolRegistry tool(String name, String description, Map<String, Object> inputSchema,
            BiFunction<McpSyncServerExchange, CallToolRequest, CallToolResult> handler) {
        return tool(name, description, inputSchema,
                Set.of(Capability.SERVER_ADMIN.value()), handler);
    }

    /** Register extension metadata with an explicit, non-empty capability requirement. */
    public ToolRegistry tool(String name, String description, Map<String, Object> inputSchema,
            Set<String> requiredCapabilities,
            BiFunction<McpSyncServerExchange, CallToolRequest, CallToolResult> handler) {
        if (handler != null && !UntypedOutputTools.liveTools().contains(name)) {
            throw new IllegalArgumentException("Extension tool '" + name
                    + "' must declare an explicit typed output schema.");
        }
        return tool(name, description, inputSchema,
                ToolContractSchemas.openSuccessSchema(), ToolContractSchemas.errorSchema(),
                null, requiredCapabilities, handler);
    }

    /** Register an extension with explicit typed success and shared error contracts. */
    public ToolRegistry tool(String name, String description, Map<String, Object> inputSchema,
            Map<String, Object> outputSchema, Map<String, Object> errorSchema,
            Set<String> requiredCapabilities,
            BiFunction<McpSyncServerExchange, CallToolRequest, CallToolResult> handler) {
        return tool(name, description, inputSchema, outputSchema, errorSchema, null,
                requiredCapabilities, handler);
    }

    private ToolRegistry tool(String name, String description, Map<String, Object> inputSchema,
            Map<String, Object> outputSchema, Map<String, Object> errorSchema,
            ToolAnnotations annotations, Set<String> requiredCapabilities,
            BiFunction<McpSyncServerExchange, CallToolRequest, CallToolResult> handler) {
        if (handler == null) {
            // The guard wrapper would otherwise hide a null handler from the SDK builder's
            // validation, deferring the failure to the first call instead of registration.
            throw new IllegalArgumentException("Tool '" + name + "' registered without a handler.");
        }
        if (requiredCapabilities == null || requiredCapabilities.isEmpty()) {
            throw new IllegalArgumentException("Tool '" + name
                    + "' registered without required capabilities.");
        }
        if (!ToolContractSchemas.errorSchema().equals(errorSchema)) {
            throw new IllegalArgumentException("Tool '" + name
                    + "' registered without the shared error schema.");
        }
        for (String capability : requiredCapabilities) {
            Capability.fromValue(capability);
        }
        if (!registeredNames.add(name)) {
            throw new IllegalArgumentException("Tool '" + name + "' registered more than once.");
        }
        Map<String, Object> safeInput = ImmutableJson.map(inputSchema);
        Map<String, Object> safeOutput = ImmutableJson.map(outputSchema);
        Map<String, Object> safeError = ImmutableJson.map(errorSchema);
        ToolSchemaValidator.validateInput(safeInput, "tool '" + name + "' input");
        ToolSchemaValidator.validateOutput(safeOutput, "tool '" + name + "' output");
        ToolSchemaValidator.validateOutput(safeError, "tool '" + name + "' error");
        if (!UntypedOutputTools.liveTools().contains(name)) {
            ToolSchemaValidator.validateTypedOutput(safeOutput,
                    "extension tool '" + name + "' output");
        }
        Set<String> required = Set.copyOf(requiredCapabilities);
        registeredDefinitions.put(name, new RegisteredDefinition(description, safeInput,
                safeOutput, safeError, required));
        ToolSchemaValidator.Compiled successContract = ToolSchemaValidator.compile(safeOutput);
        ToolSchemaValidator.Compiled failureContract = ToolSchemaValidator.compile(safeError);
        ToolSchemaValidator.Compiled inputContract = ToolSchemaValidator.compile(safeInput);
        BiFunction<McpSyncServerExchange, CallToolRequest, CallToolResult> guarded =
                (exchange, request) -> Tools.guard(() -> {
                    AuthenticatedPrincipal principal = principal(exchange);
                    Map<String, Object> arguments = request == null || request.arguments() == null
                            ? Map.of() : request.arguments();
                    Set<String> authorizationRequired =
                            ToolCapabilityCatalog.authorizationRequirements(name,
                                    principal == null ? null : principal.capabilities(), required);
                    boolean mutation = mutationExpected(name, required, arguments, safeInput);
                    PrincipalExecutionGate.Lease lease = null;
                    try {
                        requireSessionSurfaceAllowed(principal, name);
                        requireAuthorized(principal, name, authorizationRequired);
                        if (request != null) {
                            List<String> inputViolations = inputContract.violations(arguments);
                            if (!inputViolations.isEmpty()) {
                                throw new ToolArgException("invalid_request",
                                        "Tool '" + name
                                                + "' arguments violate the advertised input schema.",
                                        Map.of("violations", inputViolations,
                                                "effects_prevented", true), false);
                            }
                        }
                        if (executions != null) {
                            lease = executions.acquire(principal);
                        }
                    } catch (RuntimeException denied) {
                        if (audit != null) {
                            try {
                                audit.denied(name, principal, arguments, authorizationRequired,
                                        mutation);
                            } catch (RuntimeException auditFailure) {
                                ToolArgException refusal = new ToolArgException(
                                        "audit_failed_while_denied",
                                        denied.getMessage() + " Audit attribution also failed; "
                                                + "the request remained denied.",
                                        Map.of("request_denied", true,
                                                "effects_prevented", true), false);
                                refusal.addSuppressed(auditFailure);
                                throw refusal;
                            }
                        }
                        throw denied;
                    }
                    try (PrincipalExecutionGate.Lease executionLease = lease) {
                        final WorkspaceAudit.Ticket ticket;
                        try {
                            ticket = audit == null ? null
                                    : audit.begin(name, principal, arguments,
                                            mutation);
                        } catch (RuntimeException auditFailure) {
                            ToolArgException attribution = new ToolArgException(
                                    "audit_failed_before_execution",
                                    "Audit attribution failed before '" + name
                                            + "' started; the tool body was not executed.",
                                    Map.of("effects_prevented", true), true);
                            attribution.addSuppressed(auditFailure);
                            throw attribution;
                        }
                        final CallToolResult result;
                        McpSyncServerExchange previousExchange = CURRENT_EXCHANGE.get();
                        Map<String, Object> previousArgs = CURRENT_ARGUMENTS.get();
                        CURRENT_EXCHANGE.set(exchange);
                        CURRENT_ARGUMENTS.set(arguments);
                        try {
                            result = ToolResults.immutableSnapshot(handler.apply(exchange, request));
                            validateResultContract(name, result, mutation,
                                    successContract, failureContract);
                        } catch (McpAccessException accessFailure) {
                            boolean prevented = accessFailure.effectsPrevented();
                            ToolArgException typed = new ToolArgException(
                                    prevented ? "model_access_prevented"
                                            : mutation ? "mutation_outcome_unknown"
                                            : "model_access_outcome_unknown",
                                    accessFailure.getMessage() == null ? "Model access failed."
                                            : accessFailure.getMessage(),
                                    Map.of("effects_prevented", prevented,
                                            "outcome_unknown", !prevented,
                                            "mutation_outcome_unknown", mutation && !prevented),
                                    prevented);
                            throw auditedFailure(ticket, typed, name, mutation);
                        } catch (RuntimeException failure) {
                            throw auditedFailure(ticket, failure, name, mutation);
                        } finally {
                            if (previousExchange == null) {
                                CURRENT_EXCHANGE.remove();
                            } else {
                                CURRENT_EXCHANGE.set(previousExchange);
                            }
                            if (previousArgs == null) {
                                CURRENT_ARGUMENTS.remove();
                            } else {
                                CURRENT_ARGUMENTS.set(previousArgs);
                            }
                        }
                        if (audit != null) {
                            try {
                                audit.complete(ticket, result);
                            } catch (RuntimeException auditFailure) {
                                boolean failed = Boolean.TRUE.equals(result.isError());
                                ToolArgException attribution = new ToolArgException(
                                        failed ? "audit_failed_while_recording_failure"
                                                : "audit_failed_after_completion",
                                        failed
                                        ? "Audit attribution failed while recording the failure "
                                        + "of '" + name + "'; the tool's own error still stands: "
                                        + errorText(result)
                                        : "Audit attribution failed after '" + name + "' completed; "
                                        + "its outcome — including any committed changes — still "
                                        + "stands and was NOT rolled back. Do not retry before "
                                        + "checking the current state. " + rootMessage(auditFailure),
                                        Map.of("tool_completed", !failed,
                                                "outcome_unknown", mutation,
                                                "retry_requires_state_check", mutation), false);
                                attribution.addSuppressed(auditFailure);
                                throw attribution;
                            }
                        }
                        return result;
                    }
                });
        specs.add(ToolSpecs.of(name, description, safeInput, safeOutput, safeError,
                annotations, guarded));
        return this;
    }

    private RuntimeException auditedFailure(WorkspaceAudit.Ticket ticket,
            RuntimeException failure, String name, boolean mutation) {
        RuntimeException evidenced = withOutcomeEvidence(failure, name, mutation);
        if (audit == null) return evidenced;
        try {
            audit.failed(ticket, evidenced);
            return evidenced;
        } catch (RuntimeException auditFailure) {
            String originalCode = evidenced instanceof ToolArgException typed
                    ? typed.code() : failure.getClass().getSimpleName();
            ToolArgException attribution = new ToolArgException(
                    "audit_failed_while_recording_failure",
                    "Audit attribution failed while recording the failure of '" + name
                            + "'; the tool's own error still stands.",
                    Map.of("tool_error_code", originalCode,
                            "outcome_unknown", mutation,
                            "retry_requires_state_check", mutation), false);
            attribution.addSuppressed(auditFailure);
            return attribution;
        }
    }

    private static RuntimeException withOutcomeEvidence(RuntimeException failure,
            String name, boolean mutation) {
        if (!mutation) return failure;
        if (failure instanceof ToolArgException typed
                && Boolean.TRUE.equals(typed.details().get("effects_prevented"))) {
            return failure;
        }
        Map<String, Object> baseDetails = new LinkedHashMap<>();
        String code = "mutation_outcome_unknown";
        String message = "Tool '" + name + "' failed after execution began; its mutation outcome "
                + "is unknown. Check current state before retrying.";
        List<String> canaries = List.of();
        if (failure instanceof ToolArgException typed) {
            baseDetails.putAll(typed.details());
            code = typed.code();
            message = typed.getMessage();
            canaries = typed.secretCanaries();
        }
        Map<String, Object> details = ToolError.withMutationOutcomeEvidence(baseDetails, true);
        ToolArgException evidenced = new ToolArgException(
                code, message, details, false, canaries);
        evidenced.initCause(failure);
        return evidenced;
    }

    private static void validateResultContract(String name, CallToolResult result,
            boolean mutationExpected, ToolSchemaValidator.Compiled successContract,
            ToolSchemaValidator.Compiled failureContract) {
        if (result == null) {
            throw new ToolArgException("result_contract_violation",
                    "Tool '" + name + "' returned no MCP result.",
                    Map.of("outcome_unknown", mutationExpected), false);
        }
        boolean failed = Boolean.TRUE.equals(result.isError());
        List<String> violations = (failed ? failureContract : successContract)
                .violations(result.structuredContent());
        if (!violations.isEmpty()) {
            throw new ToolArgException("result_contract_violation",
                    "Tool '" + name + "' returned a result that violates its advertised "
                            + (failed ? "error" : "output") + " schema.",
                    Map.of("violations", violations, "outcome_unknown", mutationExpected), false);
        }
        if (failed && result.structuredContent() instanceof Map<?, ?> raw) {
            @SuppressWarnings("unchecked")
            Map<String, Object> details = raw.get("details") instanceof Map<?, ?> map
                    ? (Map<String, Object>) map : Map.of();
            Map<String, Object> canonical = ToolError.of(String.valueOf(raw.get("code")),
                    String.valueOf(raw.get("message")), details,
                    Boolean.TRUE.equals(raw.get("retryable"))).toJson();
            if (!canonical.equals(raw)) {
                throw new ToolArgException("result_contract_violation",
                        "Tool '" + name + "' returned a non-canonical or unsanitized error result.",
                        Map.of("outcome_unknown", mutationExpected), false);
            }
        }
    }

    /** The specifications collected so far, in registration order (the registry's own mutable list). */
    public List<SyncToolSpecification> build() {
        return specs;
    }

    List<SyncToolSpecification> buildComplete() {
        Set<String> catalog = McpCatalog.get().toolNames();
        if (!ToolCapabilityCatalog.names().equals(catalog)) {
            throw new IllegalStateException("Built-in capability declarations do not match the MCP "
                    + "catalog; missing=" + difference(catalog, ToolCapabilityCatalog.names())
                    + ", extra=" + difference(ToolCapabilityCatalog.names(), catalog));
        }
        if (!registeredNames.equals(catalog)) {
            throw new IllegalStateException("Registered tools do not match the MCP catalog; missing="
                    + difference(catalog, registeredNames) + ", extra="
                    + difference(registeredNames, catalog));
        }
        for (String name : catalog) {
            McpCatalog.ToolDefinition expected = McpCatalog.get().tool(name);
            RegisteredDefinition actual = registeredDefinitions.get(name);
            RegisteredDefinition catalogDefinition = new RegisteredDefinition(
                    expected.description(), expected.inputSchema(), expected.outputSchema(),
                    expected.errorSchema(), ToolCapabilityCatalog.required(name));
            if (!catalogDefinition.equals(actual)) {
                throw new IllegalStateException("Registered contract for '" + name
                        + "' does not match the MCP catalog/capability declaration.");
            }
        }
        return specs;
    }

    public static Set<String> requiredCapabilities(String toolName) {
        return ToolCapabilityCatalog.required(toolName);
    }

    private static String errorText(CallToolResult result) {
        if (result.structuredContent() instanceof Map<?, ?> body
                && body.get("error") instanceof String message) {
            return message;
        }
        return String.valueOf(result.structuredContent());
    }

    /**
     * The deepest causal message: AuditFileMutex labels every wrapped I/O failure as a
     * lock-acquisition problem, but the root cause (e.g. a corrupted stream) is the actionable one.
     */
    private static String rootMessage(Throwable failure) {
        Throwable deepest = failure;
        while (deepest.getCause() != null) deepest = deepest.getCause();
        String message = deepest.getMessage();
        return message == null || message.isBlank() ? String.valueOf(failure.getMessage()) : message;
    }

    private static void requireSessionSurfaceAllowed(AuthenticatedPrincipal principal, String tool) {
        if (BuiltInTool.isAssistantOnly(tool)
                && (principal == null || !principal.isAssistantSession())) {
            throw new ToolArgException("assistant_only_tool",
                    "Tool '" + tool + "' is only available in Ontology Assistant sessions.",
                    Map.of("tool", tool, "effects_prevented", true), false);
        }
    }

    private static void requireAuthorized(AuthenticatedPrincipal principal, String tool,
            Set<String> required) {
        List<String> missing = CapabilityAuthorizer.missing(
                principal == null ? null : principal.capabilities(), required);
        if (!missing.isEmpty()) {
            throw new ToolArgException("authorization_denied", "Authorization denied for " + tool
                    + "; missing capabilities: " + String.join(", ", missing) + ".",
                    Map.of("missing_capabilities", missing), false);
        }
    }

    private static AuthenticatedPrincipal principal(McpSyncServerExchange exchange) {
        if (exchange == null) return null;
        Object value = exchange.transportContext() == null ? null
                : exchange.transportContext().get(AuthenticatedPrincipal.CONTEXT_KEY);
        return value instanceof AuthenticatedPrincipal principal ? principal : null;
    }

    private static final Set<String> NON_MUTATING_PREVIEW_TOOLS = Set.of(
            "preview_change_set",
            "preview_ontology_template",
            "rebase_change_set",
            "discard_change_set",
            "preview_bridge_module");

    private static boolean mutationExpected(Set<String> required) {
        return required.contains(Capability.ONTOLOGY_CURATE.value())
                || required.contains(Capability.ONTOLOGY_ADMIN.value())
                || required.contains(Capability.FILESYSTEM_PROJECT_WRITE.value());
    }

    private static boolean mutationExpected(String name, Set<String> required,
            Map<String, Object> arguments, Map<String, Object> inputSchema) {
        if (NON_MUTATING_PREVIEW_TOOLS.contains(name)) {
            return false;
        }
        if (inputSchema != null && arguments != null
                && inputSchema.get("properties") instanceof Map<?, ?> props
                && props.containsKey("preview")
                && Boolean.TRUE.equals(arguments.get("preview"))) {
            return false;
        }
        if (arguments != null) {
            // A dry run (explicit, or the schema default when the caller omits it) changes nothing, so a
            // refusal must not be reported as mutation_outcome_unknown / retry_requires_state_check.
            Object requested = arguments.get("dry_run");
            if (Boolean.TRUE.equals(requested)) {
                return false;
            }
            if (requested == null && inputSchema != null
                    && inputSchema.get("properties") instanceof Map<?, ?> props
                    && props.get("dry_run") instanceof Map<?, ?> dryRun
                    && Boolean.TRUE.equals(dryRun.get("default"))) {
                return false;
            }
        }
        return mutationExpected(required);
    }

    private static Set<String> difference(Set<String> left, Set<String> right) {
        Set<String> difference = new LinkedHashSet<>(left);
        difference.removeAll(right);
        return difference;
    }

    private record RegisteredDefinition(String description, Map<String, Object> inputSchema,
            Map<String, Object> outputSchema, Map<String, Object> errorSchema,
            Set<String> requiredCapabilities) { }
}
