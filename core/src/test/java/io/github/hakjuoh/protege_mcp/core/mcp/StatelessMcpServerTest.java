package io.github.hakjuoh.protege_mcp.core.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.jackson2.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCRequest;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCResponse;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.ErrorCodes;
import io.modelcontextprotocol.modern.McpSchema.MetaKeys;
import io.modelcontextprotocol.modern.server.McpHeaders;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpTransportResponse;
import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.Prompt;
import io.modelcontextprotocol.spec.McpSchema.PromptArgument;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.Resource;
import io.modelcontextprotocol.spec.McpSchema.Role;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;

class StatelessMcpServerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final McpTransportContext NO_HEADERS_CTX = McpTransportContext.create(
            Map.of(McpHeaders.TRANSPORT_CONTEXT_KEY, McpHeaders.NOT_MIRRORED));

    @Test
    void protocolRoutingClassifiesLegacyAndStatelessMessages() throws Exception {
        assertTrue(McpProtocolRouting.isLegacyProtocolVersion("2024-11-05"));
        assertTrue(McpProtocolRouting.isLegacyProtocolVersion("2025-03-26"));
        assertTrue(McpProtocolRouting.isLegacyProtocolVersion("2025-06-18"));
        assertTrue(McpProtocolRouting.isLegacyProtocolVersion("2025-11-25"));
        assertFalse(McpProtocolRouting.isLegacyProtocolVersion("2026-07-28"));
        assertFalse(McpProtocolRouting.isLegacyProtocolVersion(null));

        var legacyInit = JSON.readTree("""
                {"jsonrpc":"2.0","id":1,"method":"initialize",
                 "params":{"protocolVersion":"2025-11-25","capabilities":{}}}""");
        assertTrue(McpProtocolRouting.isLegacyInitializeRequest(legacyInit));
        assertFalse(McpProtocolRouting.isStatelessJsonRpcMessage(legacyInit));

        var modernInit = JSON.readTree("""
                {"jsonrpc":"2.0","id":1,"method":"initialize",
                 "params":{"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28"}}}""");
        assertFalse(McpProtocolRouting.isLegacyInitializeRequest(modernInit));
        assertTrue(McpProtocolRouting.isStatelessJsonRpcMessage(modernInit));

        var discover = JSON.readTree("""
                {"jsonrpc":"2.0","id":1,"method":"server/discover","params":{}}""");
        assertTrue(McpProtocolRouting.isStatelessJsonRpcMessage(discover));
        assertFalse(McpProtocolRouting.isLegacyInitializeRequest(discover));
    }

    @Test
    @SuppressWarnings("unchecked")
    void statelessServerServesDiscoverToolsPromptsResourcesAndSuggestions() {
        McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(JSON);
        Tool echoTool = Tool.builder("echo_term", Map.of(
                        "type", "object",
                        "properties", Map.of("name", Map.of("type", "string")),
                        "required", List.of("name")))
                .description("Echo a term")
                .outputSchema(Map.of(
                        "type", "object",
                        "properties", Map.of("echo", Map.of("type", "string")),
                        "required", List.of("echo")))
                .annotations(new ToolAnnotations("Echo", true, false, true, false, null))
                .build();
        Tool hiddenTool = Tool.builder("ask_user_choice", Map.of("type", "object"))
                .description("Assistant only")
                .build();

        SyncToolSpecification echoSpec = SyncToolSpecification.builder()
                .tool(echoTool)
                .callHandler((exchange, req) -> {
                    String name = String.valueOf(req.arguments().get("name"));
                    Object caller = exchange.transportContext().get("caller");
                    Map<String, Object> body = Map.of("echo", name + ":" + caller);
                    return CallToolResult.builder()
                            .addTextContent(body.toString())
                            .structuredContent(body)
                            .build();
                })
                .build();
        SyncToolSpecification hiddenSpec = SyncToolSpecification.builder()
                .tool(hiddenTool)
                .callHandler((exchange, req) -> CallToolResult.builder().addTextContent("hidden").build())
                .build();

        SyncPromptSpecification promptSpec = new SyncPromptSpecification(
                new Prompt("guide_prompt", "Prompt desc",
                        List.of(new PromptArgument("topic", "Topic", true))),
                (exchange, req) -> new GetPromptResult("Prompt desc",
                        List.of(new PromptMessage(Role.USER,
                                new TextContent("Topic=" + req.arguments().get("topic"))))));

        SyncResourceSpecification resourceSpec = new SyncResourceSpecification(
                Resource.builder().uri("protege-mcp://guides/test").name("test")
                        .mimeType("text/markdown").build(),
                (exchange, req) -> new ReadResourceResult(List.of(
                        new TextResourceContents(req.uri(), "text/markdown", "# Guide"))));

        McpServer server = StatelessMcpServerFactory.build(
                "protege-mcp-test",
                "1.0.0",
                "Test instructions",
                jsonMapper,
                new DefaultJsonSchemaValidator(JSON),
                OutputSchemaProfile.OFF,
                List.of(echoSpec, hiddenSpec),
                (ctx, name) -> !"ask_user_choice".equals(name)
                        || Boolean.TRUE.equals(ctx.transportContext().get("assistant")),
                List.of(promptSpec),
                List.of(resourceSpec));

        // 1. server/discover
        JSONRPCResponse discover = callResult(server, NO_HEADERS_CTX,
                McpSchema.METHOD_SERVER_DISCOVER, Map.of());
        Map<String, Object> discoverBody = (Map<String, Object>) discover.result();
        assertEquals(List.of("2026-07-28"), discoverBody.get("supportedVersions"));
        assertEquals("Test instructions", discoverBody.get("instructions"));
        assertEquals("complete", discoverBody.get("resultType"));

        // 2. tools/list hides ask_user_choice from non-assistant and omits outputSchema under OFF
        JSONRPCResponse listExternal = callResult(server, NO_HEADERS_CTX,
                McpSchema.METHOD_TOOLS_LIST, Map.of());
        List<Map<String, Object>> externalTools =
                (List<Map<String, Object>>) ((Map<String, Object>) listExternal.result()).get("tools");
        assertEquals(1, externalTools.size());
        assertEquals("echo_term", externalTools.get(0).get("name"));
        assertNull(externalTools.get(0).get("outputSchema"));

        // Assistant context sees both tools
        McpTransportContext assistantCtx = McpTransportContext.create(Map.of(
                McpHeaders.TRANSPORT_CONTEXT_KEY, McpHeaders.NOT_MIRRORED,
                "assistant", Boolean.TRUE));
        JSONRPCResponse listAssistant = callResult(server, assistantCtx,
                McpSchema.METHOD_TOOLS_LIST, Map.of());
        List<Map<String, Object>> assistantTools =
                (List<Map<String, Object>>) ((Map<String, Object>) listAssistant.result()).get("tools");
        assertEquals(2, assistantTools.size());

        // 3. tools/call propagates transportContext and validates structured output
        McpTransportContext callerCtx = McpTransportContext.create(Map.of(
                McpHeaders.TRANSPORT_CONTEXT_KEY, McpHeaders.NOT_MIRRORED,
                "caller", "alice"));
        JSONRPCResponse call = callResult(server, callerCtx, McpSchema.METHOD_TOOLS_CALL,
                Map.of("name", "echo_term", "arguments", Map.of("name", "Cell")));
        Map<String, Object> callBody = (Map<String, Object>) call.result();
        assertEquals(Map.of("echo", "Cell:alice"), callBody.get("structuredContent"));

        // 4. Unknown tool returns -32602 with ranked suggestions excluding hidden tools
        JSONRPCResponse unknown = callError(server, NO_HEADERS_CTX, McpSchema.METHOD_TOOLS_CALL,
                Map.of("name", "echo_terms", "arguments", Map.of()));
        assertEquals(ErrorCodes.INVALID_PARAMS, unknown.error().code());
        Map<String, Object> errData = (Map<String, Object>) unknown.error().data();
        assertEquals("unknown_tool", errData.get("error"));
        assertTrue(((List<String>) errData.get("suggestions")).contains("echo_term"));
        assertFalse(((List<String>) errData.get("suggestions")).contains("ask_user_choice"));

        // 5. prompts/list and prompts/get
        JSONRPCResponse promptRes = callResult(server, NO_HEADERS_CTX,
                McpSchema.METHOD_PROMPTS_GET,
                Map.of("name", "guide_prompt", "arguments", Map.of("topic", "OWL")));
        List<Map<String, Object>> messages =
                (List<Map<String, Object>>) ((Map<String, Object>) promptRes.result()).get("messages");
        assertEquals("Topic=OWL", ((Map<String, Object>) messages.get(0).get("content")).get("text"));

        // 6. resources/read
        JSONRPCResponse resourceRes = callResult(server, NO_HEADERS_CTX,
                McpSchema.METHOD_RESOURCES_READ,
                Map.of("uri", "protege-mcp://guides/test"));
        List<Map<String, Object>> contents =
                (List<Map<String, Object>>) ((Map<String, Object>) resourceRes.result()).get("contents");
        assertEquals("# Guide", contents.get(0).get("text"));

        // 7. Unsupported protocol version returns -32022 with supported list
        JSONRPCRequest badVersion = new JSONRPCRequest(
                "2.0", McpSchema.METHOD_SERVER_DISCOVER, 99,
                Map.of("_meta", Map.of(
                        MetaKeys.PROTOCOL_VERSION, "1999-01-01",
                        MetaKeys.CLIENT_CAPABILITIES, Map.of())));
        McpTransportResponse badResp = server.handleBlocking(NO_HEADERS_CTX, badVersion).block();
        assertTrue(badResp instanceof McpTransportResponse.Error);
        JSONRPCResponse badErr = ((McpTransportResponse.Error) badResp).response();
        assertEquals(ErrorCodes.UNSUPPORTED_PROTOCOL_VERSION, badErr.error().code());
        assertNotNull(badErr.error().data());
    }

    private static JSONRPCResponse callResult(
            McpServer server, McpTransportContext ctx, String method, Map<String, Object> extraParams) {
        Map<String, Object> params = new java.util.LinkedHashMap<>(extraParams);
        params.put("_meta", Map.of(
                MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION,
                MetaKeys.CLIENT_CAPABILITIES, Map.of()));
        McpTransportResponse resp = server.handleBlocking(
                ctx, new JSONRPCRequest("2.0", method, 1, params)).block();
        assertTrue(resp instanceof McpTransportResponse.Result, () -> "Expected result, got: " + resp);
        return ((McpTransportResponse.Result) resp).response();
    }

    private static JSONRPCResponse callError(
            McpServer server, McpTransportContext ctx, String method, Map<String, Object> extraParams) {
        Map<String, Object> params = new java.util.LinkedHashMap<>(extraParams);
        params.put("_meta", Map.of(
                MetaKeys.PROTOCOL_VERSION, McpSchema.LATEST_PROTOCOL_VERSION,
                MetaKeys.CLIENT_CAPABILITIES, Map.of()));
        McpTransportResponse resp = server.handleBlocking(
                ctx, new JSONRPCRequest("2.0", method, 2, params)).block();
        assertTrue(resp instanceof McpTransportResponse.Error, () -> "Expected error, got: " + resp);
        return ((McpTransportResponse.Error) resp).response();
    }
}
