package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.broker.InstanceRegistry;
import io.github.hakjuoh.protege_mcp.broker.McpProxyServlet;
import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.modelcontextprotocol.modern.McpHttp;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;

/**
 * End-to-end dual-era HTTP verification over real embedded Jetty sockets: stateless MCP
 * {@code 2026-07-28} and legacy session-based {@code 2025-11-25} coexisting on {@code /mcp},
 * directly and behind the shared broker proxy.
 */
class DualProtocolHttpServerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STATIC_TOKEN = "dual-proto-static-token";
    private static final String BROKER_SECRET = "dual-proto-broker-secret";
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    void singleEndpointServesStateless20260728AndLegacy20251125Concurrently() throws Exception {
        McpServerManager manager = new McpServerManager();
        manager.build(sampleTools(), OutputSchemaProfile.OFF);
        LocalTokenStore tokenStore = new LocalTokenStore(() -> STATIC_TOKEN);
        AuthenticatedPrincipal assistantPrincipal = new AuthenticatedPrincipal(
                1, "assistant:test", "chat-1", "Ontology Assistant (test)",
                Set.of("ontology:read"), "grant-assistant-1");
        String assistantToken = tokenStore.issueEphemeralToken(assistantPrincipal, 60_000L).token();

        EmbeddedHttpServer http = new EmbeddedHttpServer();
        http.bindTo("127.0.0.1");
        http.addFilter(new HostAndOriginFilter("127.0.0.1"), "/mcp/*");
        http.addFilter(new AccessTokenFilter(tokenStore, () -> null, () -> false), "/mcp/*");
        http.addFilter(new SseHeaderFlushFilter(), "/mcp/*");
        http.addServlet(manager.getTransportServlet(), "/mcp/*", true);
        int port = http.start(0);
        URI endpoint = URI.create("http://127.0.0.1:" + port + "/mcp");

        try {
            // 1. Stateless 2026-07-28: server/discover (with loopback Origin header)
            HttpResponse<String> discoverResp = postStateless(
                    endpoint, null, "server/discover", null, Map.of(),
                    "http://127.0.0.1:" + port);
            assertEquals(200, discoverResp.statusCode(), discoverResp.body());
            assertTrue(discoverResp.headers().firstValue("Mcp-Session-Id").isEmpty());
            JsonNode discover = JSON.readTree(discoverResp.body());
            assertEquals("2026-07-28",
                    discover.path("result").path("supportedVersions").get(0).asText());
            assertEquals(McpServerManager.SERVER_NAME,
                    discover.path("result").path("_meta")
                            .path("io.modelcontextprotocol/serverInfo").path("name").asText());
            assertEquals("complete", discover.path("result").path("resultType").asText());
            assertTrue(discover.path("result").path("capabilities").has("tools"));
            assertTrue(discover.path("result").path("capabilities").has("prompts"));
            assertTrue(discover.path("result").path("capabilities").has("resources"));

            // 2. Stateless tools/list: external caller does NOT see ask_user_choice; OFF omits outputSchema
            HttpResponse<String> extListResp = postStateless(
                    endpoint, STATIC_TOKEN, "tools/list", null, Map.of(), null);
            assertEquals(200, extListResp.statusCode(), extListResp.body());
            JsonNode extTools = JSON.readTree(extListResp.body()).path("result").path("tools");
            assertEquals(1, extTools.size());
            assertEquals("get_ontology_context", extTools.get(0).path("name").asText());
            assertFalse(extTools.get(0).has("outputSchema"));

            // Assistant principal sees ask_user_choice as well
            HttpResponse<String> asstListResp = postStateless(
                    endpoint, assistantToken, "tools/list", null, Map.of(), null);
            assertEquals(200, asstListResp.statusCode(), asstListResp.body());
            JsonNode asstTools = JSON.readTree(asstListResp.body()).path("result").path("tools");
            assertEquals(2, asstTools.size());

            // 3. Stateless tools/call propagates AuthenticatedPrincipal via transportContext
            HttpResponse<String> callResp = postStateless(
                    endpoint, assistantToken, "tools/call", "get_ontology_context",
                    Map.of("name", "get_ontology_context", "arguments", Map.of("note", "hi")),
                    null);
            assertEquals(200, callResp.statusCode(), callResp.body());
            JsonNode callBody = JSON.readTree(callResp.body());
            assertEquals("hi:assistant:test",
                    callBody.path("result").path("structuredContent").path("observed").asText());
            assertEquals("complete", callBody.path("result").path("resultType").asText());

            // 4. Unknown tool returns HTTP 400 + JSON-RPC -32602 with ranked suggestions
            HttpResponse<String> unknownResp = postStateless(
                    endpoint, STATIC_TOKEN, "tools/call", "get_ontology_contex",
                    Map.of("name", "get_ontology_contex", "arguments", Map.of()), null);
            assertEquals(400, unknownResp.statusCode(), unknownResp.body());
            JsonNode unknownBody = JSON.readTree(unknownResp.body());
            assertEquals(-32602, unknownBody.path("error").path("code").asInt());
            assertEquals("unknown_tool", unknownBody.path("error").path("data").path("error").asText());
            assertTrue(unknownBody.path("error").path("data").path("suggestions").toString()
                    .contains("get_ontology_context"));

            // 5. Stateless prompts/list, prompts/get, resources/list, resources/read
            HttpResponse<String> promptsResp = postStateless(
                    endpoint, null, "prompts/list", null, Map.of(), null);
            assertEquals(200, promptsResp.statusCode(), promptsResp.body());
            assertTrue(JSON.readTree(promptsResp.body()).path("result").path("prompts").size() > 0);

            HttpResponse<String> resourcesResp = postStateless(
                    endpoint, null, "resources/list", null, Map.of(), null);
            assertEquals(200, resourcesResp.statusCode(), resourcesResp.body());
            JsonNode firstResource = JSON.readTree(resourcesResp.body())
                    .path("result").path("resources").get(0);
            String resourceUri = firstResource.path("uri").asText();

            HttpResponse<String> readResp = postStateless(
                    endpoint, null, "resources/read", resourceUri,
                    Map.of("uri", resourceUri), null);
            assertEquals(200, readResp.statusCode(), readResp.body());
            assertEquals(resourceUri, JSON.readTree(readResp.body())
                    .path("result").path("contents").get(0).path("uri").asText());

            // 6. Missing Mcp-Method on a stateless _meta body -> 400 HEADER_MISMATCH (-32020)
            String missingHeaderBody = JSON.writeValueAsString(Map.of(
                    "jsonrpc", "2.0",
                    "id", 10,
                    "method", "server/discover",
                    "params", Map.of("_meta", Map.of(
                            "io.modelcontextprotocol/protocolVersion", "2026-07-28",
                            "io.modelcontextprotocol/clientCapabilities", Map.of()))));
            HttpResponse<String> missingHeaderResp = HTTP.send(HttpRequest.newBuilder(endpoint)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(missingHeaderBody))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(400, missingHeaderResp.statusCode(), missingHeaderResp.body());
            assertEquals(-32020, JSON.readTree(missingHeaderResp.body())
                    .path("error").path("code").asInt());

            // 7. Unsupported protocol version -> 400 UNSUPPORTED_PROTOCOL_VERSION (-32022)
            String badVersionBody = JSON.writeValueAsString(Map.of(
                    "jsonrpc", "2.0",
                    "id", 11,
                    "method", "server/discover",
                    "params", Map.of("_meta", Map.of(
                            "io.modelcontextprotocol/protocolVersion", "1999-01-01",
                            "io.modelcontextprotocol/clientCapabilities", Map.of()))));
            HttpResponse<String> badVersionResp = HTTP.send(HttpRequest.newBuilder(endpoint)
                    .header("Content-Type", "application/json")
                    .header(McpHttp.Headers.MCP_METHOD, "server/discover")
                    .header(McpHttp.Headers.MCP_PROTOCOL_VERSION, "1999-01-01")
                    .POST(HttpRequest.BodyPublishers.ofString(badVersionBody))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(400, badVersionResp.statusCode(), badVersionResp.body());
            assertEquals(-32022, JSON.readTree(badVersionResp.body())
                    .path("error").path("code").asInt());

            // 8. GET and DELETE with explicit 2026-07-28 header return 405 Method Not Allowed
            HttpResponse<String> modernGet = HTTP.send(HttpRequest.newBuilder(endpoint)
                    .header(McpHttp.Headers.MCP_PROTOCOL_VERSION, "2026-07-28")
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(405, modernGet.statusCode());
            HttpResponse<String> modernDelete = HTTP.send(HttpRequest.newBuilder(endpoint)
                    .header(McpHttp.Headers.MCP_PROTOCOL_VERSION, "2026-07-28")
                    .DELETE().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(405, modernDelete.statusCode());

            // 9. Legacy 2025-11-25 initialize + session-pinned tools/call works on the SAME /mcp
            String initBody = """
                    {"jsonrpc":"2.0","id":100,"method":"initialize",
                     "params":{"protocolVersion":"2025-11-25","capabilities":{},
                     "clientInfo":{"name":"legacy-client","version":"1.0"}}}""";
            HttpResponse<String> initResp = HTTP.send(HttpRequest.newBuilder(endpoint)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(initBody))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, initResp.statusCode(), initResp.body());
            String sessionId = initResp.headers().firstValue("Mcp-Session-Id").orElse(null);
            assertNotNull(sessionId, "Legacy initialize must mint Mcp-Session-Id");

            HttpResponse<String> initializedResp = HTTP.send(HttpRequest.newBuilder(endpoint)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .header("Mcp-Session-Id", sessionId)
                    .header("MCP-Protocol-Version", "2025-11-25")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(202, initializedResp.statusCode(), initializedResp.body());

            HttpResponse<String> legacyCallResp = HTTP.send(HttpRequest.newBuilder(endpoint)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .header("Mcp-Session-Id", sessionId)
                    .header("MCP-Protocol-Version", "2025-11-25")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            "{\"jsonrpc\":\"2.0\",\"id\":101,\"method\":\"tools/call\","
                                    + "\"params\":{\"name\":\"get_ontology_context\","
                                    + "\"arguments\":{\"note\":\"legacy\"}}}"))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, legacyCallResp.statusCode(), legacyCallResp.body());
            assertTrue(legacyCallResp.body().contains("legacy:local"),
                    () -> "Unexpected legacy response: " + legacyCallResp.body());

            HttpResponse<String> legacyDelete = HTTP.send(HttpRequest.newBuilder(endpoint)
                    .header("Mcp-Session-Id", sessionId)
                    .header("MCP-Protocol-Version", "2025-11-25")
                    .DELETE().build(), HttpResponse.BodyHandlers.ofString());
            assertTrue(legacyDelete.statusCode() >= 200 && legacyDelete.statusCode() < 300,
                    () -> "Unexpected legacy DELETE status: " + legacyDelete.statusCode());
        } finally {
            manager.close();
            http.stop();
        }
    }

    @Test
    void brokerProxyForwardsStateless20260728RequestsWithoutSessionId() throws Exception {
        McpServerManager manager = new McpServerManager();
        manager.build(sampleTools(), OutputSchemaProfile.FULL);
        LocalTokenStore backendStore = new LocalTokenStore(() -> STATIC_TOKEN);

        EmbeddedHttpServer backend = new EmbeddedHttpServer();
        backend.bindTo("127.0.0.1");
        backend.addFilter(new AccessTokenFilter(backendStore, () -> BROKER_SECRET, () -> true),
                "/mcp/*");
        backend.addServlet(manager.getTransportServlet(), "/mcp/*", true);
        int backendPort = backend.start(0);

        long now = System.currentTimeMillis();
        String windowId = "win-stateless-1";
        InstanceRegistry registry = new InstanceRegistry(System::currentTimeMillis);
        registry.register(
                ProcessHandle.current().pid(),
                McpServerManager.SERVER_VERSION,
                STATIC_TOKEN,
                List.of(new InstanceRegistry.Window(
                        windowId, backendPort, BROKER_SECRET, "Main Window", now, now)));
        LocalTokenStore brokerStore = new LocalTokenStore(() -> STATIC_TOKEN);

        EmbeddedHttpServer brokerHttp = new EmbeddedHttpServer();
        brokerHttp.bindTo("127.0.0.1");
        brokerHttp.addFilter(new AccessTokenFilter(brokerStore, () -> null, () -> false), "/*");
        McpProxyServlet proxy = new McpProxyServlet(registry);
        brokerHttp.addServlet(proxy, "/mcp/*", true);
        brokerHttp.addServlet(proxy, "/instances/*", true);
        int brokerPort = brokerHttp.start(0);

        try {
            URI defaultEndpoint = URI.create("http://127.0.0.1:" + brokerPort + "/mcp");
            HttpResponse<String> discover = postStateless(
                    defaultEndpoint, null, "server/discover", null, Map.of(), null);
            assertEquals(200, discover.statusCode(), discover.body());
            assertEquals("2026-07-28",
                    JSON.readTree(discover.body()).path("result").path("supportedVersions").get(0).asText());
            assertNull(discover.headers().firstValue("Mcp-Session-Id").orElse(null));

            URI explicitEndpoint = URI.create(
                    "http://127.0.0.1:" + brokerPort + "/instances/" + windowId + "/mcp");
            HttpResponse<String> call = postStateless(
                    explicitEndpoint, STATIC_TOKEN, "tools/call", "get_ontology_context",
                    Map.of("name", "get_ontology_context", "arguments", Map.of("note", "via-broker")),
                    null);
            assertEquals(200, call.statusCode(), call.body());
            assertEquals("via-broker:static",
                    JSON.readTree(call.body()).path("result").path("structuredContent")
                            .path("observed").asText());
        } finally {
            brokerHttp.stop();
            manager.close();
            backend.stop();
        }
    }

    private static HttpResponse<String> postStateless(
            URI endpoint,
            String bearerToken,
            String method,
            String mcpName,
            Map<String, Object> extraParams,
            String origin) throws Exception {
        Map<String, Object> params = new LinkedHashMap<>(extraParams);
        params.put("_meta", Map.of(
                "io.modelcontextprotocol/protocolVersion", "2026-07-28",
                "io.modelcontextprotocol/clientCapabilities", Map.of()));
        String body = JSON.writeValueAsString(Map.of(
                "jsonrpc", "2.0",
                "id", 1,
                "method", method,
                "params", params));
        HttpRequest.Builder req = HttpRequest.newBuilder(endpoint)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header(McpHttp.Headers.MCP_METHOD, method)
                .header(McpHttp.Headers.MCP_PROTOCOL_VERSION, "2026-07-28");
        if (mcpName != null) {
            req.header(McpHttp.Headers.MCP_NAME, mcpName);
        }
        if (bearerToken != null) {
            req.header("Authorization", "Bearer " + bearerToken);
        }
        if (origin != null) {
            req.header("Origin", origin);
        }
        return HTTP.send(req.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static List<SyncToolSpecification> sampleTools() {
        Tool contextTool = Tool.builder("get_ontology_context", Map.of(
                        "type", "object",
                        "properties", Map.of("note", Map.of("type", "string"))))
                .description("Inspect ontology context")
                .outputSchema(Map.of(
                        "type", "object",
                        "properties", Map.of("observed", Map.of("type", "string")),
                        "required", List.of("observed")))
                .annotations(new ToolAnnotations("Get Ontology Context", true, false, true, false, null))
                .build();
        Tool askTool = Tool.builder("ask_user_choice", Map.of("type", "object"))
                .description("Ask the Ontology Assistant user")
                .annotations(new ToolAnnotations("Ask User Choice", true, false, false, false, null))
                .build();

        SyncToolSpecification contextSpec = SyncToolSpecification.builder()
                .tool(contextTool)
                .callHandler((exchange, request) -> {
                    Object principalObj = exchange.transportContext()
                            .get(AuthenticatedPrincipal.CONTEXT_KEY);
                    String authType = principalObj instanceof AuthenticatedPrincipal p
                            ? p.type() : "none";
                    String note = String.valueOf(request.arguments().getOrDefault("note", ""));
                    Map<String, Object> result = Map.of("observed", note + ":" + authType);
                    return CallToolResult.builder()
                            .addTextContent("{\"observed\":\"" + note + ":" + authType + "\"}")
                            .structuredContent(result)
                            .build();
                })
                .build();
        SyncToolSpecification askSpec = SyncToolSpecification.builder()
                .tool(askTool)
                .callHandler((exchange, request) -> CallToolResult.builder()
                        .addTextContent("{\"choice\":\"ok\"}")
                        .structuredContent(Map.of("choice", "ok"))
                        .build())
                .build();
        return List.of(contextSpec, askSpec);
    }
}
