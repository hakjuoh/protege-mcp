package io.github.hakjuoh.protege_mcp.server;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.contracts.ToolNameSuggester;
import io.github.hakjuoh.protege_mcp.core.auth.ToolListProfileFilter;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.InitializeChannels;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiatedProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiationException;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpError;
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
 * Wraps the SDK's {@link McpStreamableServerTransportProvider} so each initialized session binds to
 * its negotiated {@link NegotiatedProfile} and filters {@code tools/list} responses per session
 * (covering both JSON responses and SSE streams).
 */
final class ProfileFilteringTransportProvider implements McpStreamableServerTransportProvider {

    private static final int JSONRPC_INVALID_PARAMS = -32602;

    private final McpStreamableServerTransportProvider delegate;
    private final SessionToolProfileRegistry registry;
    private final OutputSchemaProfile outputSchemaProfile;
    private final List<Tool> registeredTools;

    ProfileFilteringTransportProvider(McpStreamableServerTransportProvider delegate,
            SessionToolProfileRegistry registry) {
        this(delegate, registry, OutputSchemaProfile.FULL, List.of());
    }

    ProfileFilteringTransportProvider(McpStreamableServerTransportProvider delegate,
            SessionToolProfileRegistry registry,
            OutputSchemaProfile outputSchemaProfile,
            List<Tool> registeredTools) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.outputSchemaProfile = outputSchemaProfile == null
                ? OutputSchemaProfile.FULL : outputSchemaProfile;
        this.registeredTools = registeredTools == null ? List.of() : List.copyOf(registeredTools);
    }

    @Override
    public void setSessionFactory(McpStreamableServerSession.Factory sessionFactory) {
        delegate.setSessionFactory(initRequest -> {
            NegotiatedProfile profile = registry.consumePendingForRequest();
            if (profile == null) {
                // Fallback re-negotiation must use the same inputs as the primary path: the
                // request principal's capabilities (including profile:<id> scopes) and the
                // session-appropriate catalog. Without a principal we cannot know the scope
                // constraints or assistant-only restriction, so fail closed rather than
                // negotiate from an empty capability set and the unfiltered catalog.
                AuthenticatedPrincipal principal = registry.consumePendingPrincipalForRequest();
                if (principal == null) {
                    throw McpError.builder(JSONRPC_INVALID_PARAMS)
                            .message("Session creation failed: request principal unavailable for "
                                    + "tool-profile negotiation")
                            .data(Map.of("error", "missing_principal"))
                            .build();
                }
                try {
                    profile = ToolProfileNegotiator.negotiate(
                            registry.serverCeiling(),
                            principal.capabilities(),
                            registry.catalogFor(principal),
                            List.of(),
                            List.of(),
                            InitializeChannels.fromMaps(
                                    initRequest == null ? null : initRequest.meta(),
                                    initRequest != null && initRequest.capabilities() != null
                                            ? initRequest.capabilities().experimental() : null));
                } catch (NegotiationException invalid) {
                    throw McpError.builder(JSONRPC_INVALID_PARAMS)
                            .message(invalid.getMessage())
                            .data(Map.of("error", invalid.errorCode()))
                            .build();
                }
            }
            McpStreamableServerSession.McpStreamableServerSessionInit init =
                    sessionFactory.startSession(initRequest);
            McpStreamableServerSession delegateSession = init.session();
            registry.bind(delegateSession.getId(), profile);
            NegotiatedProfile resolvedProfile = profile;
            List<ToolNameSuggester.Candidate> inScopeCandidates = ToolNameSuggester.fromTools(
                    registeredTools.stream()
                            .filter(tool -> resolvedProfile.allows(tool.name()))
                            .toList());
            return new McpStreamableServerSession.McpStreamableServerSessionInit(
                    new ProfileFilteringSession(
                            delegateSession, registry, resolvedProfile, outputSchemaProfile,
                            inScopeCandidates),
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

    private static final class ProfileFilteringSession extends McpStreamableServerSession {

        private final McpStreamableServerSession delegate;
        private final SessionToolProfileRegistry registry;
        private final NegotiatedProfile profile;
        private final OutputSchemaProfile outputSchemaProfile;
        private final List<ToolNameSuggester.Candidate> inScopeCandidates;

        ProfileFilteringSession(McpStreamableServerSession delegate,
                SessionToolProfileRegistry registry, NegotiatedProfile profile,
                OutputSchemaProfile outputSchemaProfile,
                List<ToolNameSuggester.Candidate> inScopeCandidates) {
            super(delegate.getId(),
                    (ClientCapabilities) null,
                    (Implementation) null,
                    Duration.ofSeconds(30),
                    Map.of(),
                    Map.of());
            this.delegate = delegate;
            this.registry = registry;
            this.profile = profile;
            this.outputSchemaProfile = outputSchemaProfile;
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
            registry.remove(delegate.getId());
            return delegate.delete();
        }

        @Override
        public McpStreamableServerSessionStream listeningStream(
                McpStreamableServerTransport transport) {
            return delegate.listeningStream(transport);
        }

        @Override
        public Flux<JSONRPCMessage> replay(Object lastEventId) {
            return delegate.replay(lastEventId);
        }

        @Override
        public Mono<Void> responseStream(JSONRPCRequest request,
                McpStreamableServerTransport transport) {
            if (request != null && "tools/list".equals(request.method())) {
                return delegate.responseStream(
                        request, new FilteringTransport(transport, profile, outputSchemaProfile));
            }
            if (request != null && "tools/call".equals(request.method())
                    && request.params() instanceof Map<?, ?> params
                    && params.get("name") instanceof String toolName) {
                if (!registry.registeredTools().isEmpty()
                        && !registry.registeredTools().contains(toolName)) {
                    List<String> suggestions = ToolNameSuggester.suggest(
                            toolName, inScopeCandidates,
                            ToolNameSuggester.DEFAULT_MAX_SUGGESTIONS);
                    String msg = ToolNameSuggester.formatUnknownToolMessage(
                            toolName, inScopeCandidates);
                    return transport.sendMessage(JSONRPCResponse.error(
                            request.id(),
                            new JSONRPCResponse.JSONRPCError(
                                    JSONRPC_INVALID_PARAMS,
                                    msg,
                                    Map.of("error", "unknown_tool",
                                            "tool", toolName,
                                            "suggestions", suggestions))));
                }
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
            registry.remove(delegate.getId());
            return delegate.closeGracefully();
        }

        @Override
        public void close() {
            registry.remove(delegate.getId());
            delegate.close();
        }
    }

    private static final class FilteringTransport implements McpStreamableServerTransport {

        private final McpStreamableServerTransport delegate;
        private final NegotiatedProfile profile;
        private final OutputSchemaProfile outputSchemaProfile;

        FilteringTransport(McpStreamableServerTransport delegate, NegotiatedProfile profile,
                OutputSchemaProfile outputSchemaProfile) {
            this.delegate = delegate;
            this.profile = profile;
            this.outputSchemaProfile = outputSchemaProfile;
        }

        @Override
        public Mono<Void> sendMessage(JSONRPCMessage message) {
            return delegate.sendMessage(filterMessage(message));
        }

        @Override
        public Mono<Void> sendMessage(JSONRPCMessage message, String messageId) {
            return delegate.sendMessage(filterMessage(message), messageId);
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

        private JSONRPCMessage filterMessage(JSONRPCMessage message) {
            return ToolListProfileFilter.filterMessage(message, profile, outputSchemaProfile);
        }
    }
}
