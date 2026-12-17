package io.github.hakjuoh.protege_mcp.server;

import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.json.schema.jackson2.DefaultJsonSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.prompts.PromptCatalog;
import io.github.hakjuoh.protege_mcp.resources.GuideResourceCatalog;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;

/**
 * Builds and owns the MCP sync server and its Streamable-HTTP transport.
 *
 * <p>The transport provider is itself a {@code jakarta.servlet.http.HttpServlet}; {@link
 * EmbeddedHttpServer} hosts it. The JSON mapper is constructed explicitly (rather than relying on
 * the SDK's {@code ServiceLoader} default) because service discovery is unreliable across the
 * bundle classloader. {@code immediateExecution(true)} keeps handlers on the transport thread — we
 * marshal to the EDT ourselves via {@link OntologyAccess} — and {@code validateToolInputs(false)}
 * skips the embedded JSON-schema validator (handlers validate required arguments themselves).
 */
public final class McpServerManager {

    public static final String SERVER_NAME = "protege-mcp";
    public static final String SERVER_VERSION = "0.9.0-dev";

    private static final String MCP_ENDPOINT = "/mcp";

    private static final String INSTRUCTIONS =
            "Tools to read and edit the ontology currently open in Protégé Desktop. Every tool returns "
                    + "a JSON object (also mirrored as text). Edits go through Protégé's OWLModelManager, "
                    + "so they appear in the GUI immediately and can be undone with undo_change.\n\n"
                    + "Recommended workflow:\n"
                    + "1. Orient: call get_ontology_context for an overview, or get_entity_context for a "
                    + "single term's neighbourhood (annotations, parents/children, domain/range, ...).\n"
                    + "2. Identify entities by IRI where possible; use search_entities / get_entity to "
                    + "resolve a name to an IRI (a display name can be ambiguous or create a new entity "
                    + "from a typo).\n"
                    + "3. For reviewed edits, call preview_change_set with exact operations, inspect its "
                    + "isolated policy/QC gate, then pass its complete base_revision to commit_change_set "
                    + "as expected_revision. "
                    + "The final commit rechecks prefixes, policy, read-only mode and workspace state after "
                    + "confirmation, and applies at most one Undo entry. preview_changes/apply_changes remain "
                    + "the compatibility path for clients without change-set support and for user-directed "
                    + "direct edits.\n"
                    + "4. Verify: prefer run_project_qc when a project policy is loaded; otherwise call "
                    + "run_reasoner before inferred reads, validate_ontology for structural checks, "
                    + "and audit_modeling_quality for modeling quality smells and definition-vs-OWL gaps.\n"
                    + "To query the ontology, sparql_schema lists the queryable vocabulary (prefixes, "
                    + "classes, properties, example queries) and sparql_validate checks a draft query "
                    + "before sparql_query runs it.\n"
                    + "The MCP prompts (prompts/list) package these workflows as guided, safe-order "
                    + "recipes — from audit_ontology and model_domain to release_readiness_check.\n"
                    + "Detailed topic guides are available on demand as MCP resources "
                    + "(resources/list, protege://guides/*).";

    private McpSyncServer server;
    private HttpServletStreamableServerTransportProvider transport;

    /** Build the transport + sync server and register all tool specifications. */
    public void build(List<SyncToolSpecification> tools) {
        build(tools, null);
    }

    public void build(List<SyncToolSpecification> tools,
            SessionToolProfileRegistry sessionProfiles) {
        build(tools, sessionProfiles, OutputSchemaProfile.FULL);
    }

    public void build(List<SyncToolSpecification> tools,
            SessionToolProfileRegistry sessionProfiles,
            OutputSchemaProfile outputSchemaProfile) {
        // Construct the JSON mapper AND the JSON-schema validator explicitly. The SDK otherwise
        // resolves both via java.util.ServiceLoader (McpJsonDefaults), which fails under Protégé's
        // OSGi classloading ("No JsonSchemaValidatorSupplier available"). The server's build() runs
        // validateSyncToolSchemas() even with validateToolInputs(false), so a validator is required.
        ObjectMapper objectMapper = new ObjectMapper();
        McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(objectMapper);
        JsonSchemaValidator schemaValidator = new DefaultJsonSchemaValidator(objectMapper);

        this.transport = HttpServletStreamableServerTransportProvider.builder()
                .jsonMapper(jsonMapper)
                .mcpEndpoint(MCP_ENDPOINT)
                .disallowDelete(false)
                .contextExtractor(request -> {
                    Object principal = request.getAttribute(AuthenticatedPrincipal.REQUEST_ATTRIBUTE);
                    return principal instanceof AuthenticatedPrincipal
                            ? io.modelcontextprotocol.common.McpTransportContext.create(
                                    java.util.Map.of(AuthenticatedPrincipal.CONTEXT_KEY, principal))
                            : io.modelcontextprotocol.common.McpTransportContext.EMPTY;
                })
                .build();

        OutputSchemaProfile effectiveOutputProfile = outputSchemaProfile == null
                ? OutputSchemaProfile.FULL : outputSchemaProfile;
        SessionToolProfileRegistry effectiveRegistry = sessionProfiles;
        if (effectiveRegistry == null && effectiveOutputProfile != OutputSchemaProfile.FULL) {
            java.util.Set<String> toolNames = tools.stream()
                    .map(s -> s.tool().name())
                    .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
            effectiveRegistry = new SessionToolProfileRegistry(ToolProfile.FULL, toolNames);
        }
        List<io.modelcontextprotocol.spec.McpSchema.Tool> registeredTools = tools.stream()
                .map(SyncToolSpecification::tool)
                .toList();
        io.modelcontextprotocol.spec.McpStreamableServerTransportProvider serverTransport =
                effectiveRegistry == null ? this.transport
                        : new ProfileFilteringTransportProvider(
                                this.transport, effectiveRegistry,
                                effectiveOutputProfile, registeredTools);
        this.server = McpServer.sync(serverTransport)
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
                .prompts(PromptCatalog.buildAll())
                .resources(GuideResourceCatalog.buildAll())
                .build();
    }

    /** The transport servlet to register with the embedded HTTP host. */
    public HttpServletStreamableServerTransportProvider getTransportServlet() {
        return transport;
    }

    public String getEndpointPath() {
        return MCP_ENDPOINT;
    }

    /** Gracefully shut down the MCP server (best effort). */
    public void close() {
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
