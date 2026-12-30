package io.github.hakjuoh.protege_mcp.server;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.guides.ServerInstructions;
import io.github.hakjuoh.protege_mcp.core.mcp.StatelessMcpServerFactory;
import io.github.hakjuoh.protege_mcp.prompts.PromptCatalog;
import io.github.hakjuoh.protege_mcp.resources.ResourceCatalog;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.json.schema.jackson2.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.server.transport.ServerHttpHeaderValidator;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Builds and owns the dual-era MCP servers (stateless {@code 2026-07-28} and legacy
 * session-based {@code 2025-11-25}) and their shared Streamable-HTTP servlet transport.
 *
 * <p>The transport servlet is a {@link HttpServlet} hosted by {@link EmbeddedHttpServer}. The JSON
 * mapper and schema validator are constructed explicitly (rather than relying on the SDK's
 * {@code ServiceLoader} default) because service discovery is unreliable across the OSGi bundle
 * classloader. Handlers run inline on the transport thread — we marshal to the EDT ourselves via
 * {@link OntologyAccess} — and {@code ToolRegistry} enforces authorization, audit attribution, and
 * strict input/output JSON Schema validation itself.
 */
public final class McpServerManager {

    public static final String SERVER_NAME = "protege-mcp";
    public static final String SERVER_VERSION = "0.9.0-dev";

    private static final String MCP_ENDPOINT = "/mcp";

    static final String INSTRUCTIONS = ServerInstructions.liveServerInstructions();

    private McpSyncServer server;
    private DualProtocolMcpServlet transport;

    /** Build the dual-era HTTP transport and MCP servers and register all tool specifications. */
    public void build(List<SyncToolSpecification> tools) {
        build(tools, OutputSchemaProfile.FULL);
    }

    public void build(List<SyncToolSpecification> tools,
            OutputSchemaProfile outputSchemaProfile) {
        // Construct the JSON mapper AND the JSON-schema validator explicitly. The SDK otherwise
        // resolves both via java.util.ServiceLoader (McpJsonDefaults), which fails under Protégé's
        // OSGi classloading ("No JsonSchemaValidatorSupplier available"). The legacy server's
        // build() runs validateSyncToolSchemas() even with validateToolInputs(false), so a
        // validator is required.
        ObjectMapper objectMapper = new ObjectMapper();
        McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(objectMapper);
        JsonSchemaValidator schemaValidator = new DefaultJsonSchemaValidator(objectMapper);

        McpTransportContextExtractor<HttpServletRequest> contextExtractor = request -> {
            Object principal = request.getAttribute(AuthenticatedPrincipal.REQUEST_ATTRIBUTE);
            return principal instanceof AuthenticatedPrincipal
                    ? McpTransportContext.create(
                            Map.of(AuthenticatedPrincipal.CONTEXT_KEY, principal))
                    : McpTransportContext.EMPTY;
        };

        OutputSchemaProfile effectiveOutputProfile = outputSchemaProfile == null
                ? OutputSchemaProfile.FULL : outputSchemaProfile;
        List<SyncPromptSpecification> prompts = PromptCatalog.buildAll();
        List<SyncResourceSpecification> resources = ResourceCatalog.buildAll();

        // 1. Legacy session-based MCP server (2025-11-25 and earlier).
        HttpServletStreamableServerTransportProvider legacyTransport =
                HttpServletStreamableServerTransportProvider.builder()
                        .jsonMapper(jsonMapper)
                        .mcpEndpoint(MCP_ENDPOINT)
                        .disallowDelete(false)
                        .contextExtractor(contextExtractor)
                        .build();
        List<io.modelcontextprotocol.spec.McpSchema.Tool> registeredTools = tools.stream()
                .map(SyncToolSpecification::tool)
                .toList();
        io.modelcontextprotocol.spec.McpStreamableServerTransportProvider wrappedLegacy =
                new CatalogTransportProvider(
                        legacyTransport, effectiveOutputProfile, registeredTools);
        this.server = McpServer.sync(wrappedLegacy)
                .serverInfo(SERVER_NAME, SERVER_VERSION)
                .capabilities(ServerCapabilities.builder()
                        .tools(false)
                        .prompts(false)
                        .resources(false, false)
                        .build())
                .instructions(INSTRUCTIONS)
                .immediateExecution(true)
                .validateToolInputs(false)
                .jsonMapper(jsonMapper)
                .jsonSchemaValidator(schemaValidator)
                .tools(tools)
                .prompts(prompts)
                .resources(resources)
                .build();

        // 2. Stateless MCP server (2026-07-28).
        io.modelcontextprotocol.modern.server.McpServer statelessServer =
                StatelessMcpServerFactory.build(
                        SERVER_NAME,
                        SERVER_VERSION,
                        INSTRUCTIONS,
                        jsonMapper,
                        StatelessMcpServerFactory.PASSTHROUGH_SCHEMA_VALIDATOR,
                        effectiveOutputProfile,
                        tools,
                        (ctx, toolName) -> {
                            Object principal = ctx.transportContext()
                                    .get(AuthenticatedPrincipal.CONTEXT_KEY);
                            boolean assistant = principal instanceof AuthenticatedPrincipal ap
                                    && ap.isAssistantSession();
                            return assistant || !BuiltInTool.isAssistantOnly(toolName);
                        },
                        prompts,
                        resources);
        // HostAndOriginFilter already enforces loopback vs non-loopback Host/Origin rules in front
        // of /mcp/*, so pass NOOP here to avoid conflicting Origin checks on loopback browsers.
        HttpServletMcpTransport statelessTransport = HttpServletMcpTransport.builder(statelessServer)
                .jsonMapper(jsonMapper)
                .endpoint(MCP_ENDPOINT)
                .contextExtractor(contextExtractor)
                .httpHeaderValidator(ServerHttpHeaderValidator.NOOP)
                .build();

        this.transport = new DualProtocolMcpServlet(
                statelessTransport, legacyTransport, objectMapper);
    }

    /** The transport servlet to register with the embedded HTTP host. */
    public HttpServlet getTransportServlet() {
        return transport;
    }

    public String getEndpointPath() {
        return MCP_ENDPOINT;
    }

    /** Gracefully shut down both MCP servers (best effort). */
    public void close() {
        DualProtocolMcpServlet servlet = this.transport;
        if (servlet != null) {
            try {
                servlet.closeGracefully();
            } catch (RuntimeException ignored) {
                // Best effort during shutdown.
            }
        }
        if (server != null) {
            try {
                server.closeGracefully();
            } catch (RuntimeException e) {
                server.close();
            } finally {
                server = null;
            }
        }
    }
}
