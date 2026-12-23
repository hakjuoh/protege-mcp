package io.github.hakjuoh.protege_mcp.cli;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.contracts.ToolNameSuggester;
import io.github.hakjuoh.protege_mcp.core.auth.ToolListProfileFilter;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.InitializeChannels;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiatedProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiationException;
import io.github.hakjuoh.protege_mcp.core.guides.GuideResources;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolCatalog;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.github.hakjuoh.protege_mcp.core.prompts.PromptDefinitions;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.json.schema.jackson2.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.ClientCapabilities;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.Implementation;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.LoggingLevel;
import io.modelcontextprotocol.spec.McpSchema.Prompt;
import io.modelcontextprotocol.spec.McpSchema.PromptArgument;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.Resource;
import io.modelcontextprotocol.spec.McpSchema.Role;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpServerSession;
import io.modelcontextprotocol.spec.McpServerTransport;
import io.modelcontextprotocol.spec.McpServerTransportProvider;
import reactor.core.publisher.Mono;

/** Lifecycle and byte bounds around the SDK's newline-delimited stdio transport. */
final class HeadlessStdioServer {

    static final int MAX_INBOUND_MESSAGE_BYTES = 1_048_576;
    static final int MAX_OUTBOUND_MESSAGE_BYTES = 8_388_608;

    private HeadlessStdioServer() {
    }

    static int serve(InputStream input, OutputStream output, HeadlessToolService service,
            Set<String> capabilities) throws IOException, InterruptedException {
        return serve(input, output, service, capabilities, ToolProfile.FULL);
    }

    static int serve(InputStream input, OutputStream output, HeadlessToolService service,
            Set<String> capabilities, ToolProfile toolProfile)
            throws IOException, InterruptedException {
        return serve(input, output, service, capabilities, toolProfile, OutputSchemaProfile.FULL);
    }

    static int serve(InputStream input, OutputStream output, HeadlessToolService service,
            Set<String> capabilities, ToolProfile toolProfile,
            OutputSchemaProfile outputSchemaProfile)
            throws IOException, InterruptedException {
        ObjectMapper objectMapper = JsonMapper.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build();
        McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(objectMapper);
        BoundedLineInputStream boundedInput = new BoundedLineInputStream(
                input, MAX_INBOUND_MESSAGE_BYTES, jsonMapper);
        BoundedLineOutputStream boundedOutput = new BoundedLineOutputStream(
                output, MAX_OUTBOUND_MESSAGE_BYTES, boundedInput::abort);
        JsonSchemaValidator schemaValidator = new DefaultJsonSchemaValidator(objectMapper);
        StdioServerTransportProvider rawTransport = new StdioServerTransportProvider(
                jsonMapper, boundedInput, boundedOutput);
        OutputSchemaProfile effectiveOutputProfile = outputSchemaProfile == null
                ? OutputSchemaProfile.FULL : outputSchemaProfile;
        ToolProfile ceiling = toolProfile == null ? ToolProfile.FULL : toolProfile;
        Set<String> catalogTools = HeadlessToolCatalog.supportedNames();
        // Start fail-closed in a pending (uninitialized) state until initialize negotiation succeeds.
        AtomicReference<NegotiatedProfile> sessionProfile = new AtomicReference<>(null);
        var specs = HeadlessToolRegistry.buildWithNegotiatedProfile(service, capabilities,
                ceiling, sessionProfile::get,
                MAX_INBOUND_MESSAGE_BYTES, MAX_OUTBOUND_MESSAGE_BYTES);
        List<Tool> registeredTools = specs.stream()
                .map(io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification::tool)
                .toList();
        AtomicReference<List<ToolNameSuggester.Candidate>> inScopeCandidatesRef =
                new AtomicReference<>(List.of());
        McpServerTransportProvider transport = new ProfileFilteringStdioTransportProvider(
                rawTransport, ceiling, capabilities, catalogTools, sessionProfile,
                effectiveOutputProfile, registeredTools, inScopeCandidatesRef);
        List<SyncPromptSpecification> promptSpecs = buildHeadlessPrompts();
        List<SyncResourceSpecification> resourceSpecs = buildHeadlessResources();
        McpSyncServer server = McpServer.sync(transport)
                .serverInfo("protege-mcp-headless", Main.VERSION)
                .capabilities(ServerCapabilities.builder()
                        .tools(false)
                        .prompts(false)
                        .resources(false, false)
                        .build())
                .instructions("Offline, project-confined ontology QC, import-lock, and release tools. "
                        + "Call get_headless_capabilities before assuming a live Protégé operation exists. "
                        + "Detailed workflow guides are available on demand as MCP resources "
                        + "(resources/list, protege://guides/*).")
                // Stdio has one blocking reader. Inline handlers stop that reader until the result is
                // ready, providing transport backpressure and preventing queued writes from racing.
                .immediateExecution(true)
                .validateToolInputs(true)
                .jsonMapper(jsonMapper)
                .jsonSchemaValidator(schemaValidator)
                .tools(specs)
                .prompts(promptSpecs)
                .resources(resourceSpecs)
                .build();
        try {
            try {
                boundedInput.awaitTermination();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            }
            // An outbound failure deliberately aborts stdin; report the initiating failure rather
            // than the derivative closed-input exception.
            IOException violation = boundedOutput.violation();
            if (violation == null) violation = boundedInput.violation();
            if (violation != null) throw violation;
        } finally {
            boundedInput.abort();
            try {
                server.closeGracefully();
            } catch (RuntimeException closeFailure) {
                server.close();
            }
        }
        // stdin can reach EOF before the outbound thread records a violation; re-check once the server has
        // drained so a dropped response never yields exit 0.
        IOException late = boundedOutput.violation();
        if (late != null) throw late;
        return 0;
    }

    private static List<SyncPromptSpecification> buildHeadlessPrompts() {
        return PromptDefinitions.headlessApplicable().stream()
                .map(def -> {
                    List<PromptArgument> args = def.arguments().stream()
                            .map(a -> new PromptArgument(a.name(), a.description(), a.required()))
                            .toList();
                    Prompt prompt = new Prompt(def.name(), def.description(), args);
                    return new SyncPromptSpecification(prompt, (exchange, request) -> {
                        String text = def.render(request == null ? Map.of() : request.arguments());
                        PromptMessage msg = new PromptMessage(Role.USER, new TextContent(text));
                        return new GetPromptResult(def.description(), List.of(msg));
                    });
                })
                .toList();
    }

    private static List<SyncResourceSpecification> buildHeadlessResources() {
        return GuideResources.guides().stream()
                .map(guide -> {
                    String text = guide.content();
                    Resource resource = Resource.builder()
                            .uri(guide.uri())
                            .name(guide.name())
                            .title(guide.title())
                            .description(guide.description())
                            .mimeType(GuideResources.MIME_TYPE)
                            .size((long) text.getBytes(StandardCharsets.UTF_8).length)
                            .build();
                    return new SyncResourceSpecification(resource, (exchange, request) ->
                            new ReadResourceResult(List.of(
                                    new TextResourceContents(
                                            guide.uri(), GuideResources.MIME_TYPE, text))));
                })
                .toList();
    }

    private static List<ToolNameSuggester.Candidate> candidatesFor(
            NegotiatedProfile profile,
            List<Tool> registeredTools) {
        return ToolNameSuggester.fromTools(registeredTools.stream()
                .filter(tool -> profile == null || profile.allows(tool.name()))
                .toList());
    }

    private static final class ProfileFilteringStdioTransportProvider
            implements McpServerTransportProvider {

        private static final int JSONRPC_INVALID_PARAMS = -32602;

        private final StdioServerTransportProvider delegate;
        private final ToolProfile ceiling;
        private final Set<String> grantedCapabilities;
        private final Set<String> registeredToolNames;
        private final AtomicReference<NegotiatedProfile> sessionProfile;
        private final OutputSchemaProfile outputSchemaProfile;
        private final List<Tool> registeredTools;
        private final AtomicReference<List<ToolNameSuggester.Candidate>> inScopeCandidatesRef;

        ProfileFilteringStdioTransportProvider(StdioServerTransportProvider delegate,
                ToolProfile ceiling, Set<String> grantedCapabilities,
                Set<String> registeredToolNames, AtomicReference<NegotiatedProfile> sessionProfile,
                OutputSchemaProfile outputSchemaProfile,
                List<Tool> registeredTools,
                AtomicReference<List<ToolNameSuggester.Candidate>> inScopeCandidatesRef) {
            this.delegate = delegate;
            this.ceiling = ceiling;
            this.grantedCapabilities = grantedCapabilities == null ? Set.of() : grantedCapabilities;
            this.registeredToolNames = registeredToolNames;
            this.sessionProfile = sessionProfile;
            this.outputSchemaProfile = outputSchemaProfile;
            this.registeredTools = registeredTools;
            this.inScopeCandidatesRef = inScopeCandidatesRef;
        }

        @Override
        public void setSessionFactory(McpServerSession.Factory sessionFactory) {
            delegate.setSessionFactory(transport -> {
                McpServerTransport filteredTransport = new FilteringStdioTransport(
                        transport, sessionProfile, outputSchemaProfile);
                McpServerSession delegateSession = sessionFactory.create(filteredTransport);
                return new ProfileNegotiatingStdioSession(
                        delegateSession, filteredTransport, ceiling, grantedCapabilities,
                        registeredToolNames, sessionProfile,
                        registeredTools, inScopeCandidatesRef);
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
    }

    private static final class ProfileNegotiatingStdioSession extends McpServerSession {

        private final McpServerSession delegate;
        private final McpServerTransport transport;
        private final ToolProfile ceiling;
        private final Set<String> grantedCapabilities;
        private final Set<String> registeredToolNames;
        private final AtomicReference<NegotiatedProfile> sessionProfile;
        private final List<Tool> registeredTools;
        private final AtomicReference<List<ToolNameSuggester.Candidate>> inScopeCandidatesRef;

        ProfileNegotiatingStdioSession(McpServerSession delegate, McpServerTransport transport,
                ToolProfile ceiling, Set<String> grantedCapabilities,
                Set<String> registeredToolNames, AtomicReference<NegotiatedProfile> sessionProfile,
                List<Tool> registeredTools,
                AtomicReference<List<ToolNameSuggester.Candidate>> inScopeCandidatesRef) {
            super(delegate.getId(), Duration.ofSeconds(30), transport, null, Map.of(), Map.of());
            this.delegate = delegate;
            this.transport = transport;
            this.ceiling = ceiling;
            this.grantedCapabilities = grantedCapabilities;
            this.registeredToolNames = registeredToolNames;
            this.sessionProfile = sessionProfile;
            this.registeredTools = registeredTools;
            this.inScopeCandidatesRef = inScopeCandidatesRef;
        }

        @Override
        public String getId() {
            return delegate.getId();
        }

        @Override
        public void init(ClientCapabilities capabilities, Implementation clientInfo) {
            delegate.init(capabilities, clientInfo);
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
        public Mono<Void> handle(JSONRPCMessage message) {
            if (message instanceof JSONRPCRequest request) {
                if ("initialize".equals(request.method())) {
                    try {
                        NegotiatedProfile negotiated = ToolProfileNegotiator.negotiate(
                                ceiling,
                                grantedCapabilities,
                                registeredToolNames,
                                List.of(),
                                List.of(),
                                InitializeChannels.fromInitializeParams(request.params()));
                        sessionProfile.set(negotiated);
                        inScopeCandidatesRef.set(candidatesFor(negotiated, registeredTools));
                    } catch (NegotiationException rejected) {
                        sessionProfile.set(null);
                        inScopeCandidatesRef.set(List.of());
                        return transport.sendMessage(JSONRPCResponse.error(
                                request.id(),
                                new JSONRPCResponse.JSONRPCError(
                                        ProfileFilteringStdioTransportProvider.JSONRPC_INVALID_PARAMS,
                                        rejected.getMessage(),
                                        Map.of("error", rejected.errorCode(),
                                                "detail", rejected.getMessage()))));
                    }
                } else if ("tools/list".equals(request.method())) {
                    if (sessionProfile.get() == null) {
                        return transport.sendMessage(JSONRPCResponse.error(
                                request.id(),
                                new JSONRPCResponse.JSONRPCError(
                                        ProfileFilteringStdioTransportProvider.JSONRPC_INVALID_PARAMS,
                                        "Headless stdio session must complete initialize before calling tools/list.",
                                        Map.of("error", "session_not_initialized",
                                                "tool_profile_pending", true))));
                    }
                } else if ("tools/call".equals(request.method())) {
                    NegotiatedProfile active = sessionProfile.get();
                    if (active == null) {
                        return transport.sendMessage(JSONRPCResponse.error(
                                request.id(),
                                new JSONRPCResponse.JSONRPCError(
                                        ProfileFilteringStdioTransportProvider.JSONRPC_INVALID_PARAMS,
                                        "Headless stdio session must complete initialize before calling tools/call.",
                                        Map.of("error", "session_not_initialized",
                                                "tool_profile_pending", true))));
                    }
                    if (request.params() instanceof Map<?, ?> params
                            && params.get("name") instanceof String toolName
                            && !active.allows(toolName)) {
                        if (!registeredToolNames.contains(toolName)) {
                            List<ToolNameSuggester.Candidate> candidates = inScopeCandidatesRef.get();
                            List<String> suggestions = ToolNameSuggester.suggest(
                                    toolName, candidates, ToolNameSuggester.DEFAULT_MAX_SUGGESTIONS);
                            String msg = ToolNameSuggester.formatUnknownToolMessage(
                                    toolName, candidates);
                            return transport.sendMessage(JSONRPCResponse.error(
                                    request.id(),
                                    new JSONRPCResponse.JSONRPCError(
                                            ProfileFilteringStdioTransportProvider.JSONRPC_INVALID_PARAMS,
                                            msg,
                                            Map.of("error", "unknown_tool",
                                                    "tool", toolName,
                                                    "suggestions", suggestions))));
                        }
                        String msg = "Tool '" + toolName + "' is excluded by active tool profile '"
                                + active.effectiveId() + "'.";
                        return transport.sendMessage(JSONRPCResponse.error(
                                request.id(),
                                new JSONRPCResponse.JSONRPCError(
                                        ProfileFilteringStdioTransportProvider.JSONRPC_INVALID_PARAMS,
                                        msg,
                                        Map.of("error", "tool_profile_denied",
                                                "tool", toolName,
                                                "tool_profile", active.effectiveId()))));
                    }
                }
            }
            return delegate.handle(message);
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

    private static final class FilteringStdioTransport implements McpServerTransport {

        private final McpServerTransport delegate;
        private final AtomicReference<NegotiatedProfile> sessionProfile;
        private final OutputSchemaProfile outputSchemaProfile;

        FilteringStdioTransport(McpServerTransport delegate,
                AtomicReference<NegotiatedProfile> sessionProfile,
                OutputSchemaProfile outputSchemaProfile) {
            this.delegate = delegate;
            this.sessionProfile = sessionProfile;
            this.outputSchemaProfile = outputSchemaProfile;
        }

        @Override
        public Mono<Void> sendMessage(JSONRPCMessage message) {
            return delegate.sendMessage(ToolListProfileFilter.filterMessage(
                    message, sessionProfile.get(), outputSchemaProfile));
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
    }

    /** Counts UTF-8 bytes between newlines before the SDK's unbounded BufferedReader sees them. */
    static final class BoundedLineInputStream extends InputStream {
        private final InputStream delegate;
        private final int maximum;
        private final CountDownLatch terminated = new CountDownLatch(1);
        private final AtomicReference<IOException> violation = new AtomicReference<>();
        private final McpJsonMapper jsonMapper;
        private byte[] framed = new byte[0];
        private int offset;
        private boolean eof;

        BoundedLineInputStream(InputStream delegate, int maximum) {
            this(delegate, maximum, null);
        }

        BoundedLineInputStream(InputStream delegate, int maximum, McpJsonMapper jsonMapper) {
            if (delegate == null || maximum <= 0) throw new IllegalArgumentException("invalid input bound");
            this.delegate = delegate;
            this.maximum = maximum;
            this.jsonMapper = jsonMapper;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int read = read(one, 0, 1);
            return read == -1 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            java.util.Objects.checkFromIndexSize(offset, length, bytes.length);
            if (length == 0) return 0;
            try {
                if (this.offset >= framed.length && !frameNextLine()) return -1;
                int count = Math.min(length, framed.length - this.offset);
                System.arraycopy(framed, this.offset, bytes, offset, count);
                this.offset += count;
                return count;
            } catch (IOException failure) {
                violation.compareAndSet(null, failure);
                terminated.countDown();
                throw failure;
            }
        }

        private boolean frameNextLine() throws IOException {
            if (eof) return false;
            ByteArrayOutputStream line = new ByteArrayOutputStream(Math.min(maximum, 8192));
            while (true) {
                int value = delegate.read();
                if (value == -1) {
                    eof = true;
                    if (line.size() == 0) {
                        terminated.countDown();
                        return false;
                    }
                    throw new IOException("stdio inbound message is not newline-terminated");
                }
                if (value == '\n') {
                    validate(line.toByteArray());
                    line.write(value);
                    framed = line.toByteArray();
                    offset = 0;
                    return true;
                }
                if (line.size() >= maximum) {
                    throw new IOException("stdio inbound message exceeds " + maximum + " bytes");
                }
                line.write(value);
            }
        }

        private void validate(byte[] line) throws IOException {
            if (jsonMapper == null) return;
            try {
                String json = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(line)).toString();
                McpSchema.deserializeJsonRpcMessage(jsonMapper, json);
            } catch (IOException | RuntimeException malformed) {
                throw new IOException("invalid stdio JSON-RPC message", malformed);
            }
        }

        void abort() {
            terminated.countDown();
            try {
                delegate.close();
            } catch (IOException ignored) {
                // The recorded output violation is the useful failure.
            }
        }

        void awaitTermination() throws InterruptedException {
            terminated.await();
        }

        IOException violation() {
            return violation.get();
        }
    }

    /** Rejects a complete outbound write before any over-limit JSON-RPC line becomes visible. */
    static final class BoundedLineOutputStream extends OutputStream {
        private final OutputStream delegate;
        private final int maximum;
        private final Runnable abortInput;
        private final AtomicReference<IOException> violation = new AtomicReference<>();
        private final ByteArrayOutputStream line = new ByteArrayOutputStream(8192);

        BoundedLineOutputStream(OutputStream delegate, int maximum, Runnable abortInput) {
            if (delegate == null || maximum <= 0 || abortInput == null) {
                throw new IllegalArgumentException("invalid output bound");
            }
            this.delegate = delegate;
            this.maximum = maximum;
            this.abortInput = abortInput;
        }

        @Override
        public synchronized void write(int value) throws IOException {
            byte[] one = {(byte) value};
            write(one, 0, 1);
        }

        @Override
        public synchronized void write(byte[] bytes, int offset, int length) throws IOException {
            java.util.Objects.checkFromIndexSize(offset, length, bytes.length);
            try {
                for (int index = offset; index < offset + length; index++) {
                    if (bytes[index] == '\n') {
                        line.writeTo(delegate);
                        delegate.write('\n');
                        line.reset();
                    } else if (line.size() >= maximum) {
                        throw new IOException(
                                "stdio outbound message exceeds " + maximum + " bytes");
                    } else {
                        line.write(bytes[index]);
                    }
                }
            } catch (IOException failure) {
                violation.compareAndSet(null, failure);
                abortInput.run();
                throw failure;
            }
        }

        @Override
        public synchronized void flush() throws IOException {
            try {
                delegate.flush();
                if (delegate instanceof java.io.PrintStream stream && stream.checkError()) {
                    throw new IOException("stdio output stream failed");
                }
            } catch (IOException failure) {
                violation.compareAndSet(null, failure);
                abortInput.run();
                throw failure;
            }
        }

        IOException violation() {
            return violation.get();
        }
    }
}
