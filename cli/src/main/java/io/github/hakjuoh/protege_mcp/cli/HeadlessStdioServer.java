package io.github.hakjuoh.protege_mcp.cli;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.SequenceInputStream;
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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.contracts.ToolNameSuggester;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedPromptScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceScanner;
import io.github.hakjuoh.protege_mcp.core.auth.ToolListProjector;
import io.github.hakjuoh.protege_mcp.core.guides.GuideResources;
import io.github.hakjuoh.protege_mcp.core.guides.ServerInstructions;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolCatalog;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.github.hakjuoh.protege_mcp.core.mcp.McpProtocolRouting;
import io.github.hakjuoh.protege_mcp.core.mcp.StatelessMcpServerFactory;
import io.github.hakjuoh.protege_mcp.core.prompts.PromptDefinitions;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.json.schema.jackson2.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.modern.JsonRpc;
import io.modelcontextprotocol.modern.McpStdio;
import io.modelcontextprotocol.modern.server.McpHeaders;
import io.modelcontextprotocol.modern.server.McpTransportResponse;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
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
        return serve(input, output, service, capabilities, OutputSchemaProfile.FULL);
    }

    private static final McpTransportContext STATELESS_STDIO_CONTEXT = McpTransportContext.create(
            Map.of(McpHeaders.TRANSPORT_CONTEXT_KEY, McpHeaders.NOT_MIRRORED));

    static int serve(InputStream input, OutputStream output, HeadlessToolService service,
            Set<String> capabilities, OutputSchemaProfile outputSchemaProfile)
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
        OutputSchemaProfile effectiveOutputProfile = outputSchemaProfile == null
                ? OutputSchemaProfile.FULL : outputSchemaProfile;
        List<SyncToolSpecification> specs = HeadlessToolRegistry.build(service, capabilities,
                MAX_INBOUND_MESSAGE_BYTES, MAX_OUTBOUND_MESSAGE_BYTES);
        List<SyncPromptSpecification> promptSpecs = buildHeadlessPrompts();
        List<SyncResourceSpecification> resourceSpecs = buildHeadlessResources();

        // Peek the first framed JSON-RPC message to detect whether the client starts with a
        // legacy initialize handshake (2025-11-25 and earlier) or a stateless 2026-07-28 probe
        // (such as server/discover or any request carrying _meta protocolVersion).
        byte[] firstLine = boundedInput.readFirstFramedLine();
        if (firstLine == null) {
            return 0;
        }
        JsonNode firstNode = objectMapper.readTree(firstLine);
        InputStream replayInput = new SequenceInputStream(
                new ByteArrayInputStream(firstLine), boundedInput);

        if (McpProtocolRouting.isLegacyInitializeRequest(firstNode)) {
            return serveLegacy(replayInput, boundedInput, boundedOutput, jsonMapper,
                    schemaValidator, effectiveOutputProfile, specs, promptSpecs, resourceSpecs);
        }
        return serveStateless(replayInput, boundedInput, boundedOutput, jsonMapper,
                schemaValidator, effectiveOutputProfile, specs, promptSpecs, resourceSpecs);
    }

    private static int serveLegacy(
            InputStream replayInput,
            BoundedLineInputStream boundedInput,
            BoundedLineOutputStream boundedOutput,
            McpJsonMapper jsonMapper,
            JsonSchemaValidator schemaValidator,
            OutputSchemaProfile effectiveOutputProfile,
            List<SyncToolSpecification> specs,
            List<SyncPromptSpecification> promptSpecs,
            List<SyncResourceSpecification> resourceSpecs)
            throws IOException, InterruptedException {
        StdioServerTransportProvider rawTransport = new StdioServerTransportProvider(
                jsonMapper, replayInput, boundedOutput);
        Set<String> catalogTools = HeadlessToolCatalog.supportedNames();
        List<Tool> registeredTools = specs.stream()
                .map(SyncToolSpecification::tool)
                .toList();
        List<ToolNameSuggester.Candidate> candidates = ToolNameSuggester.fromTools(registeredTools);
        McpServerTransportProvider transport = new CatalogStdioTransportProvider(
                rawTransport, catalogTools, effectiveOutputProfile, candidates);
        McpSyncServer server = McpServer.sync(transport)
                .serverInfo("protege-mcp-headless", Main.VERSION)
                .capabilities(ServerCapabilities.builder()
                        .tools(false)
                        .prompts(false)
                        .resources(false, false)
                        .build())
                .instructions(ServerInstructions.headlessServerInstructions())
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

    private static int serveStateless(
            InputStream replayInput,
            BoundedLineInputStream boundedInput,
            BoundedLineOutputStream boundedOutput,
            McpJsonMapper jsonMapper,
            JsonSchemaValidator schemaValidator,
            OutputSchemaProfile effectiveOutputProfile,
            List<SyncToolSpecification> specs,
            List<SyncPromptSpecification> promptSpecs,
            List<SyncResourceSpecification> resourceSpecs)
            throws IOException {
        io.modelcontextprotocol.modern.server.McpServer server = StatelessMcpServerFactory.build(
                "protege-mcp-headless",
                Main.VERSION,
                ServerInstructions.headlessServerInstructions(),
                jsonMapper,
                schemaValidator,
                effectiveOutputProfile,
                specs,
                null,
                promptSpecs,
                resourceSpecs);
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(replayInput, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonRpc.JSONRPCMessage message;
                try {
                    message = JsonRpc.deserializeMessage(jsonMapper, line);
                } catch (JsonRpc.InvalidMessageException invalid) {
                    writeStatelessLine(jsonMapper, boundedOutput, JsonRpc.JSONRPCResponse.error(
                            invalid.id(),
                            new JsonRpc.JSONRPCResponse.JSONRPCError(
                                    io.modelcontextprotocol.modern.McpSchema.ErrorCodes.INVALID_REQUEST,
                                    "Invalid JSON-RPC message")));
                    continue;
                }
                if (message instanceof JsonRpc.JSONRPCNotification notification) {
                    server.handleNotification(STATELESS_STDIO_CONTEXT, notification).block();
                    continue;
                }
                if (!(message instanceof JsonRpc.JSONRPCRequest request)) {
                    continue;
                }
                // Run each request inline before reading the next line (or EOF) so piped batch
                // clients never lose in-flight responses on EOF and backpressure matches legacy.
                McpTransportResponse response = server.handleBlocking(
                        STATELESS_STDIO_CONTEXT, request).block();
                if (response instanceof McpTransportResponse.Result result) {
                    writeStatelessLine(jsonMapper, boundedOutput, result.response());
                } else if (response instanceof McpTransportResponse.Error error) {
                    writeStatelessLine(jsonMapper, boundedOutput, error.response());
                } else if (response instanceof McpTransportResponse.Streaming streaming) {
                    for (JsonRpc.JSONRPCMessage streamed : streaming.messages().toIterable()) {
                        writeStatelessLine(jsonMapper, boundedOutput, streamed);
                    }
                }
            }
        } catch (IOException readOrWriteFailure) {
            IOException violation = boundedOutput.violation();
            if (violation == null) violation = boundedInput.violation();
            throw violation != null ? violation : readOrWriteFailure;
        } finally {
            boundedInput.abort();
            server.closeGracefully();
        }
        IOException violation = boundedOutput.violation();
        if (violation == null) violation = boundedInput.violation();
        if (violation != null) throw violation;
        return 0;
    }

    private static void writeStatelessLine(
            McpJsonMapper jsonMapper,
            BoundedLineOutputStream boundedOutput,
            JsonRpc.JSONRPCMessage message) throws IOException {
        boundedOutput.write(McpStdio.encodeLine(jsonMapper, message));
        boundedOutput.flush();
    }

    private static List<SyncPromptSpecification> buildHeadlessPrompts() {
        PromptDefinitions prompts = new PromptDefinitions();
        return PromptDefinitions.headlessSpecs().stream()
                .map(spec -> {
                    List<PromptArgument> args = spec.arguments().stream()
                            .map(a -> new PromptArgument(a.name(), a.description(), a.required()))
                            .toList();
                    Prompt prompt = new Prompt(spec.name(), spec.description(), args);
                    return new SyncPromptSpecification(prompt, (exchange, request) -> {
                        String text = AnnotatedPromptScanner.invoke(
                                prompts, spec, request == null ? Map.of() : request.arguments());
                        PromptMessage msg = new PromptMessage(Role.USER, new TextContent(text));
                        return new GetPromptResult(spec.description(), List.of(msg));
                    });
                })
                .toList();
    }

    private static List<SyncResourceSpecification> buildHeadlessResources() {
        GuideResources guides = new GuideResources();
        return GuideResources.headlessSpecs().stream()
                .map(spec -> {
                    String initial = AnnotatedResourceScanner.invoke(guides, spec);
                    Resource.Builder builder = Resource.builder()
                            .uri(spec.uri())
                            .name(spec.name())
                            .description(spec.description())
                            .mimeType(spec.mimeType())
                            .size((long) initial.getBytes(StandardCharsets.UTF_8).length);
                    if (!spec.title().isBlank()) {
                        builder.title(spec.title());
                    }
                    Resource resource = builder.build();
                    return new SyncResourceSpecification(resource, (exchange, request) -> {
                        String text = AnnotatedResourceScanner.invoke(guides, spec);
                        return new ReadResourceResult(List.of(
                                new TextResourceContents(spec.uri(), spec.mimeType(), text)));
                    });
                })
                .toList();
    }

    private static final class CatalogStdioTransportProvider
            implements McpServerTransportProvider {

        private static final int JSONRPC_INVALID_PARAMS = -32602;

        private final StdioServerTransportProvider delegate;
        private final Set<String> registeredToolNames;
        private final OutputSchemaProfile outputSchemaProfile;
        private final List<ToolNameSuggester.Candidate> candidates;

        CatalogStdioTransportProvider(StdioServerTransportProvider delegate,
                Set<String> registeredToolNames,
                OutputSchemaProfile outputSchemaProfile,
                List<ToolNameSuggester.Candidate> candidates) {
            this.delegate = delegate;
            this.registeredToolNames = registeredToolNames;
            this.outputSchemaProfile = outputSchemaProfile;
            this.candidates = candidates;
        }

        @Override
        public void setSessionFactory(McpServerSession.Factory sessionFactory) {
            delegate.setSessionFactory(transport -> {
                McpServerTransport projectedTransport = new ProjectingStdioTransport(
                        transport, outputSchemaProfile);
                McpServerSession delegateSession = sessionFactory.create(projectedTransport);
                return new CatalogStdioSession(
                        delegateSession, projectedTransport, registeredToolNames, candidates);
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

    private static final class CatalogStdioSession extends McpServerSession {

        private final McpServerSession delegate;
        private final McpServerTransport transport;
        private final Set<String> registeredToolNames;
        private final List<ToolNameSuggester.Candidate> candidates;

        CatalogStdioSession(McpServerSession delegate, McpServerTransport transport,
                Set<String> registeredToolNames,
                List<ToolNameSuggester.Candidate> candidates) {
            super(delegate.getId(), Duration.ofSeconds(30), transport, null, Map.of(), Map.of());
            this.delegate = delegate;
            this.transport = transport;
            this.registeredToolNames = registeredToolNames;
            this.candidates = candidates;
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
            if (message instanceof JSONRPCRequest request
                    && "tools/call".equals(request.method())
                    && request.params() instanceof Map<?, ?> params
                    && params.get("name") instanceof String toolName
                    && !registeredToolNames.contains(toolName)) {
                List<String> suggestions = ToolNameSuggester.suggest(
                        toolName, candidates, ToolNameSuggester.DEFAULT_MAX_SUGGESTIONS);
                String msg = ToolNameSuggester.formatUnknownToolMessage(toolName, candidates);
                return transport.sendMessage(JSONRPCResponse.error(
                        request.id(),
                        new JSONRPCResponse.JSONRPCError(
                                CatalogStdioTransportProvider.JSONRPC_INVALID_PARAMS,
                                msg,
                                Map.of("error", "unknown_tool",
                                        "tool", toolName,
                                        "suggestions", suggestions))));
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

    private static final class ProjectingStdioTransport implements McpServerTransport {

        private final McpServerTransport delegate;
        private final OutputSchemaProfile outputSchemaProfile;

        ProjectingStdioTransport(McpServerTransport delegate,
                OutputSchemaProfile outputSchemaProfile) {
            this.delegate = delegate;
            this.outputSchemaProfile = outputSchemaProfile;
        }

        @Override
        public Mono<Void> sendMessage(JSONRPCMessage message) {
            return delegate.sendMessage(ToolListProjector.projectMessage(
                    message, outputSchemaProfile));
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

        byte[] readFirstFramedLine() throws IOException {
            try {
                if (!frameNextLine()) {
                    return null;
                }
                byte[] line = framed;
                offset = framed.length;
                return line;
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
