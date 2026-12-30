package io.github.hakjuoh.protege_mcp.core.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.contracts.ToolNameSuggester;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.CacheScope;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncPrompt;
import io.modelcontextprotocol.modern.server.feature.McpSyncPromptRepository;
import io.modelcontextprotocol.modern.server.feature.McpSyncResource;
import io.modelcontextprotocol.modern.server.feature.McpSyncResourceRepository;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.PromptsFeature;
import io.modelcontextprotocol.modern.server.feature.PromptsPage;
import io.modelcontextprotocol.modern.server.feature.ResourcesFeature;
import io.modelcontextprotocol.modern.server.feature.ResourcesPage;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import io.modelcontextprotocol.server.McpAsyncServerExchange;
import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;

/**
 * Builds a stateless MCP server backed by the existing tool, prompt, and resource specifications
 * without duplicating any handler logic.
 */
public final class StatelessMcpServerFactory {

    /**
     * Pass-through validator used when tool handlers already perform authorization, audit
     * attribution, and strict JSON Schema input/output validation themselves (preserving
     * structured JSON error payloads on invalid arguments).
     */
    public static final JsonSchemaValidator PASSTHROUGH_SCHEMA_VALIDATOR =
            (schema, structuredContent) -> JsonSchemaValidator.ValidationResponse.asValid(null);

    private StatelessMcpServerFactory() {
    }

    public static McpServer build(
            String serverName,
            String serverVersion,
            String instructions,
            McpJsonMapper jsonMapper,
            JsonSchemaValidator toolSchemaValidator,
            OutputSchemaProfile outputSchemaProfile,
            List<SyncToolSpecification> tools,
            BiPredicate<McpRequestContext, String> toolVisibility,
            List<SyncPromptSpecification> prompts,
            List<SyncResourceSpecification> resources) {
        Objects.requireNonNull(serverName, "serverName");
        Objects.requireNonNull(serverVersion, "serverVersion");
        Objects.requireNonNull(jsonMapper, "jsonMapper");
        Objects.requireNonNull(toolSchemaValidator, "toolSchemaValidator");

        OutputSchemaProfile effectiveProfile = outputSchemaProfile == null
                ? OutputSchemaProfile.FULL : outputSchemaProfile;
        BiPredicate<McpRequestContext, String> visibility = toolVisibility == null
                ? (ctx, name) -> true : toolVisibility;

        McpSyncToolRepository toolRepository = buildToolRepository(
                tools == null ? List.of() : tools, effectiveProfile, visibility);
        McpSyncPromptRepository promptRepository = buildPromptRepository(
                prompts == null ? List.of() : prompts);
        McpSyncResourceRepository resourceRepository = buildResourceRepository(
                resources == null ? List.of() : resources);

        return McpServer.builder()
                .serverInfo(Implementation.builder(serverName, serverVersion).build())
                .instructions(instructions)
                .supportedVersions(List.of(McpProtocolRouting.LATEST_STATELESS_PROTOCOL_VERSION))
                .jsonMapper(jsonMapper)
                .feature(ToolsFeature.ofSync(
                        toolRepository, jsonMapper, toolSchemaValidator, 0L, CacheScope.PRIVATE))
                .feature(PromptsFeature.ofSync(
                        promptRepository, jsonMapper, 0L, CacheScope.PRIVATE))
                .feature(ResourcesFeature.ofSync(
                        resourceRepository, jsonMapper, 0L, CacheScope.PRIVATE))
                .build();
    }

    private static McpSyncToolRepository buildToolRepository(
            List<SyncToolSpecification> specs,
            OutputSchemaProfile profile,
            BiPredicate<McpRequestContext, String> visibility) {
        List<ToolEntry> orderedEntries = new ArrayList<>(specs.size());
        Map<String, McpSyncTool> byName = new LinkedHashMap<>(specs.size());
        for (SyncToolSpecification spec : specs) {
            io.modelcontextprotocol.spec.McpSchema.Tool legacyTool = spec.tool();
            McpSchema.Tool fullModern = ModernMcpSchemaAdapter.toModernTool(legacyTool);
            McpSchema.Tool projectedModern = profile == OutputSchemaProfile.FULL
                    ? fullModern
                    : ModernMcpSchemaAdapter.toModernTool(profile.project(legacyTool));
            ToolNameSuggester.Candidate candidate =
                    ToolNameSuggester.fromTools(List.of(legacyTool)).get(0);
            McpSyncTool syncTool = McpSyncTool.of(fullModern, (ctx, request) -> {
                McpSyncServerExchange exchange = syntheticExchange(ctx);
                io.modelcontextprotocol.spec.McpSchema.CallToolRequest legacyRequest =
                        new io.modelcontextprotocol.spec.McpSchema.CallToolRequest(
                                request.name(),
                                request.arguments() == null ? Map.of() : request.arguments(),
                                request.meta());
                io.modelcontextprotocol.spec.McpSchema.CallToolResult result =
                        spec.callHandler().apply(exchange, legacyRequest);
                return McpSyncResponse.result(
                        ModernMcpSchemaAdapter.toModernCallToolResult(result));
            });
            orderedEntries.add(new ToolEntry(legacyTool.name(), projectedModern, candidate));
            byName.put(legacyTool.name(), syncTool);
        }
        List<ToolEntry> immutableEntries = List.copyOf(orderedEntries);
        Map<String, McpSyncTool> immutableByName = Map.copyOf(byName);

        return new McpSyncToolRepository() {
            @Override
            public ToolsPage list(McpRequestContext ctx, String cursor) {
                List<McpSchema.Tool> visible = new ArrayList<>(immutableEntries.size());
                for (ToolEntry entry : immutableEntries) {
                    if (visibility.test(ctx, entry.name())) {
                        visible.add(entry.projectedTool());
                    }
                }
                return ToolsPage.of(List.copyOf(visible));
            }

            @Override
            public McpSyncTool find(McpRequestContext ctx, String name) {
                McpSyncTool found = immutableByName.get(name);
                if (found != null) {
                    return found;
                }
                List<ToolNameSuggester.Candidate> inScope = new ArrayList<>(immutableEntries.size());
                for (ToolEntry entry : immutableEntries) {
                    if (visibility.test(ctx, entry.name())) {
                        inScope.add(entry.candidate());
                    }
                }
                List<String> suggestions = ToolNameSuggester.suggest(
                        name, inScope, ToolNameSuggester.DEFAULT_MAX_SUGGESTIONS);
                String msg = ToolNameSuggester.formatUnknownToolMessage(name, inScope);
                throw McpException.invalidParams(msg, Map.of(
                        "error", "unknown_tool",
                        "tool", name == null ? "" : name,
                        "suggestions", suggestions));
            }
        };
    }

    private static McpSyncPromptRepository buildPromptRepository(
            List<SyncPromptSpecification> specs) {
        List<McpSchema.Prompt> ordered = new ArrayList<>(specs.size());
        Map<String, McpSyncPrompt> byName = new LinkedHashMap<>(specs.size());
        for (SyncPromptSpecification spec : specs) {
            McpSchema.Prompt modernPrompt = ModernMcpSchemaAdapter.toModernPrompt(spec.prompt());
            McpSyncPrompt syncPrompt = McpSyncPrompt.of(modernPrompt, (ctx, request) -> {
                McpSyncServerExchange exchange = syntheticExchange(ctx);
                Map<String, Object> arguments = request.arguments() == null
                        ? Map.of() : new LinkedHashMap<>(request.arguments());
                io.modelcontextprotocol.spec.McpSchema.GetPromptRequest legacyRequest =
                        new io.modelcontextprotocol.spec.McpSchema.GetPromptRequest(
                                request.name(), arguments, request.meta());
                io.modelcontextprotocol.spec.McpSchema.GetPromptResult result =
                        spec.promptHandler().apply(exchange, legacyRequest);
                return McpSyncResponse.result(
                        ModernMcpSchemaAdapter.toModernGetPromptResult(result));
            });
            ordered.add(modernPrompt);
            byName.put(modernPrompt.name(), syncPrompt);
        }
        List<McpSchema.Prompt> immutableOrdered = List.copyOf(ordered);
        Map<String, McpSyncPrompt> immutableByName = Map.copyOf(byName);

        return new McpSyncPromptRepository() {
            @Override
            public PromptsPage list(McpRequestContext ctx, String cursor) {
                return PromptsPage.of(immutableOrdered);
            }

            @Override
            public McpSyncPrompt find(McpRequestContext ctx, String name) {
                return immutableByName.get(name);
            }
        };
    }

    private static McpSyncResourceRepository buildResourceRepository(
            List<SyncResourceSpecification> specs) {
        List<McpSchema.Resource> ordered = new ArrayList<>(specs.size());
        Map<String, McpSyncResource> byUri = new LinkedHashMap<>(specs.size());
        for (SyncResourceSpecification spec : specs) {
            McpSchema.Resource modernResource =
                    ModernMcpSchemaAdapter.toModernResource(spec.resource());
            McpSyncResource syncResource = McpSyncResource.of((ctx, request) -> {
                McpSyncServerExchange exchange = syntheticExchange(ctx);
                io.modelcontextprotocol.spec.McpSchema.ReadResourceRequest legacyRequest =
                        new io.modelcontextprotocol.spec.McpSchema.ReadResourceRequest(
                                request.uri(), request.meta());
                io.modelcontextprotocol.spec.McpSchema.ReadResourceResult result =
                        spec.readHandler().apply(exchange, legacyRequest);
                return McpSyncResponse.result(
                        ModernMcpSchemaAdapter.toModernReadResourceResult(result));
            });
            ordered.add(modernResource);
            byUri.put(modernResource.uri(), syncResource);
        }
        List<McpSchema.Resource> immutableOrdered = List.copyOf(ordered);
        Map<String, McpSyncResource> immutableByUri = Map.copyOf(byUri);

        return new McpSyncResourceRepository() {
            @Override
            public ResourcesPage list(McpRequestContext ctx, String cursor) {
                return ResourcesPage.of(immutableOrdered);
            }

            @Override
            public McpSyncResource find(McpRequestContext ctx, String uri) {
                return immutableByUri.get(uri);
            }
        };
    }

    private static McpSyncServerExchange syntheticExchange(McpRequestContext ctx) {
        return new McpSyncServerExchange(new McpAsyncServerExchange(
                null, null, null, null, ctx.transportContext()));
    }

    private record ToolEntry(
            String name,
            McpSchema.Tool projectedTool,
            ToolNameSuggester.Candidate candidate) {
    }
}
