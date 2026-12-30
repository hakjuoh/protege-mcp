package io.github.hakjuoh.protege_mcp.server;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.contracts.ToolNameSuggester;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.auth.ToolListProjector;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema.ClientCapabilities;
import io.modelcontextprotocol.spec.McpSchema.Implementation;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCNotification;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.LoggingLevel;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpStreamableServerSession;
import io.modelcontextprotocol.spec.McpStreamableServerTransport;
import io.modelcontextprotocol.spec.McpStreamableServerTransportProvider;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Wraps the SDK's {@link McpStreamableServerTransportProvider} so each initialized session:
 * <ul>
 *   <li>exposes assistant-only UI tools ({@code ask_user_choice}) exclusively to Ontology Assistant
 *       sessions while serving the full standard catalog to external MCP clients,</li>
 *   <li>projects {@code tools/list} responses through the configured {@link OutputSchemaProfile}
 *       (covering both JSON responses and SSE streams), and</li>
 *   <li>returns ranked {@link ToolNameSuggester} suggestions when {@code tools/call} names an
 *       unknown tool.</li>
 * </ul>
 */
final class CatalogTransportProvider implements McpStreamableServerTransportProvider {

    private static final int JSONRPC_INVALID_PARAMS = -32602;

    private final McpStreamableServerTransportProvider delegate;
    private final OutputSchemaProfile outputSchemaProfile;
    private final List<Tool> registeredTools;
    private final Set<String> registeredToolNames;
    private final Supplier<AuthenticatedPrincipal> principalSupplier;

    CatalogTransportProvider(McpStreamableServerTransportProvider delegate,
            OutputSchemaProfile outputSchemaProfile,
            List<Tool> registeredTools) {
        this(delegate, outputSchemaProfile, registeredTools,
                AccessTokenFilter::currentRequestPrincipal);
    }

    CatalogTransportProvider(McpStreamableServerTransportProvider delegate,
            OutputSchemaProfile outputSchemaProfile,
            List<Tool> registeredTools,
            Supplier<AuthenticatedPrincipal> principalSupplier) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.outputSchemaProfile = outputSchemaProfile == null
                ? OutputSchemaProfile.FULL : outputSchemaProfile;
        this.registeredTools = registeredTools == null ? List.of() : List.copyOf(registeredTools);
        Set<String> names = new LinkedHashSet<>(this.registeredTools.size());
        for (Tool tool : this.registeredTools) {
            names.add(tool.name());
        }
        this.registeredToolNames = Set.copyOf(names);
        this.principalSupplier = principalSupplier == null
                ? AccessTokenFilter::currentRequestPrincipal : principalSupplier;
    }

    @Override
    public void setSessionFactory(McpStreamableServerSession.Factory sessionFactory) {
        delegate.setSessionFactory(initRequest -> {
            AuthenticatedPrincipal principal = principalSupplier.get();
            boolean assistantSession = principal != null && principal.isAssistantSession();
            Predicate<String> allowTool = toolName ->
                    assistantSession || !BuiltInTool.isAssistantOnly(toolName);
            List<ToolNameSuggester.Candidate> inScopeCandidates = ToolNameSuggester.fromTools(
                    registeredTools.stream()
                            .filter(tool -> allowTool.test(tool.name()))
                            .toList());
            McpStreamableServerSession.McpStreamableServerSessionInit init =
                    sessionFactory.startSession(initRequest);
            return new McpStreamableServerSession.McpStreamableServerSessionInit(
                    new CatalogSession(
                            init.session(), allowTool, outputSchemaProfile,
                            registeredToolNames, inScopeCandidates),
                    init.initResult());
        });
    }

    @Override
    public Mono<Void> notifyClients(String method, Object params) {
        return delegate.notifyClients(method, params);
    }

    @Override
    public Mono<Void> notifyClient(String sessionId, String method, Object params) {
        return delegate.notifyClient(sessionId, method, params);
    }

    @Override
    public Mono<Void> closeGracefully() {
        return delegate.closeGracefully();
    }

    @Override
    public void close() {
        delegate.close();
    }

    @Override
    public List<String> protocolVersions() {
        return delegate.protocolVersions();
    }

    private static final class CatalogSession extends McpStreamableServerSession {

        private final McpStreamableServerSession delegate;
        private final Predicate<String> allowTool;
        private final OutputSchemaProfile outputSchemaProfile;
        private final Set<String> registeredToolNames;
        private final List<ToolNameSuggester.Candidate> inScopeCandidates;

        CatalogSession(McpStreamableServerSession delegate,
                Predicate<String> allowTool,
                OutputSchemaProfile outputSchemaProfile,
                Set<String> registeredToolNames,
                List<ToolNameSuggester.Candidate> inScopeCandidates) {
            super(delegate.getId(),
                    (ClientCapabilities) null,
                    (Implementation) null,
                    Duration.ofSeconds(30),
                    Map.of(),
                    Map.of());
            this.delegate = delegate;
            this.allowTool = allowTool;
            this.outputSchemaProfile = outputSchemaProfile;
            this.registeredToolNames = registeredToolNames;
            this.inScopeCandidates = inScopeCandidates;
        }

        @Override
        public String getId() {
            return delegate.getId();
        }

        @Override
        public void setMinLoggingLevel(LoggingLevel level) {
            delegate.setMinLoggingLevel(level);
        }

        @Override
        public boolean isNotificationForLevelAllowed(LoggingLevel level) {
            return delegate.isNotificationForLevelAllowed(level);
        }

        @Override
        public <T> Mono<T> sendRequest(String method, Object requestParams, TypeRef<T> typeRef) {
            return delegate.sendRequest(method, requestParams, typeRef);
        }

        @Override
        public Mono<Void> sendNotification(String method) {
            return delegate.sendNotification(method);
        }

        @Override
        public Mono<Void> sendNotification(String method, Object params) {
            return delegate.sendNotification(method, params);
        }

        @Override
        public Mono<Void> delete() {
            return delegate.delete();
        }

        @Override
        public boolean hasListeningStream() {
            return delegate.hasListeningStream();
        }

        @Override
        public boolean hasOpenStream() {
            return delegate.hasOpenStream();
        }

        @Override
        public McpStreamableServerSessionStream listeningStream(
                McpStreamableServerTransport transport) {
            return delegate.listeningStream(transport);
        }

        @Override
        public void releaseListeningStream() {
            delegate.releaseListeningStream();
        }

        @Override
        public Flux<JSONRPCMessage> replay(Object lastEventId) {
            return delegate.replay(lastEventId);
        }

        @Override
        public McpStreamableServerSessionStream responseStream(
                McpStreamableServerTransport transport) {
            return delegate.responseStream(new ProjectingTransport(
                    transport, allowTool, outputSchemaProfile, inScopeCandidates));
        }

        @Override
        public Mono<Void> responseStream(JSONRPCRequest request,
                McpStreamableServerTransport transport) {
            if (request != null && "tools/list".equals(request.method())) {
                return delegate.responseStream(
                        request, new ProjectingTransport(
                                transport, allowTool, outputSchemaProfile, inScopeCandidates));
            }
            if (request != null && "tools/call".equals(request.method())
                    && request.params() instanceof Map<?, ?> params
                    && params.get("name") instanceof String toolName
                    && !registeredToolNames.isEmpty()
                    && !registeredToolNames.contains(toolName)) {
                return transport.sendMessage(unknownToolResponse(
                        request.id(), toolName, inScopeCandidates));
            }
            return delegate.responseStream(request, transport);
        }

        @Override
        public Mono<Void> accept(JSONRPCNotification notification) {
            return delegate.accept(notification);
        }

        @Override
        public Mono<Void> accept(JSONRPCResponse response) {
            return delegate.accept(response);
        }

        @Override
        public Mono<Void> closeGracefully() {
            return delegate.closeGracefully();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }

    private static JSONRPCResponse unknownToolResponse(
            Object requestId,
            String toolName,
            List<ToolNameSuggester.Candidate> inScopeCandidates) {
        List<String> suggestions = ToolNameSuggester.suggest(
                toolName, inScopeCandidates,
                ToolNameSuggester.DEFAULT_MAX_SUGGESTIONS);
        String msg = ToolNameSuggester.formatUnknownToolMessage(
                toolName, inScopeCandidates);
        return JSONRPCResponse.error(
                requestId,
                new JSONRPCResponse.JSONRPCError(
                        JSONRPC_INVALID_PARAMS,
                        msg,
                        Map.of("error", "unknown_tool",
                                "tool", toolName,
                                "suggestions", suggestions)));
    }

    private static final class ProjectingTransport implements McpStreamableServerTransport {

        private static final String SDK_TOOL_NOT_FOUND_PREFIX = "Tool not found: ";

        private final McpStreamableServerTransport delegate;
        private final Predicate<String> allowTool;
        private final OutputSchemaProfile outputSchemaProfile;
        private final List<ToolNameSuggester.Candidate> inScopeCandidates;

        ProjectingTransport(McpStreamableServerTransport delegate, Predicate<String> allowTool,
                OutputSchemaProfile outputSchemaProfile,
                List<ToolNameSuggester.Candidate> inScopeCandidates) {
            this.delegate = delegate;
            this.allowTool = allowTool;
            this.outputSchemaProfile = outputSchemaProfile;
            this.inScopeCandidates = inScopeCandidates;
        }

        @Override
        public Mono<Void> sendMessage(JSONRPCMessage message) {
            return delegate.sendMessage(project(message));
        }

        @Override
        public Mono<Void> sendMessage(JSONRPCMessage message, String messageId) {
            return delegate.sendMessage(project(message), messageId);
        }

        @Override
        public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
            return delegate.unmarshalFrom(data, typeRef);
        }

        @Override
        public List<String> protocolVersions() {
            return delegate.protocolVersions();
        }

        @Override
        public Mono<Void> closeGracefully() {
            return delegate.closeGracefully();
        }

        @Override
        public void close() {
            delegate.close();
        }

        private JSONRPCMessage project(JSONRPCMessage message) {
            if (message instanceof JSONRPCResponse response
                    && response.error() != null
                    && response.error().code() == JSONRPC_INVALID_PARAMS
                    && response.error().data() instanceof String data
                    && data.startsWith(SDK_TOOL_NOT_FOUND_PREFIX)) {
                String toolName = data.substring(SDK_TOOL_NOT_FOUND_PREFIX.length());
                return unknownToolResponse(response.id(), toolName, inScopeCandidates);
            }
            return ToolListProjector.projectMessage(message, allowTool, outputSchemaProfile);
        }
    }
}
