package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolCatalog;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;

/**
 * Verifies stateless MCP 2026-07-28 stdio handling (server/discover probe, tools/prompts/resources,
 * OutputSchemaProfile projection, unknown-tool suggestions, unsupported protocol version, and
 * clean batch-EOF completion) on {@link HeadlessStdioServer}.
 */
class HeadlessStatelessStdioTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String META = "\"_meta\":{"
            + "\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
            + "\"io.modelcontextprotocol/clientCapabilities\":{}}";

    @Test
    void statelessStdioHandlesDiscoverToolsPromptsResourcesAndErrorsWithoutHandshake()
            throws Exception {
        String batch = String.join("\n", List.of(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":{" + META + "}}",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{" + META + "}}",
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
                        + "\"params\":{\"name\":\"get_headless_capabilities\",\"arguments\":{}," + META + "}}",
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                        + "\"params\":{\"name\":\"get_headless_capabilitie\",\"arguments\":{}," + META + "}}",
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"prompts/list\",\"params\":{" + META + "}}",
                "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"resources/list\",\"params\":{" + META + "}}",
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"resources/read\","
                        + "\"params\":{\"uri\":\"protege-mcp://guides/exploration\"," + META + "}}",
                "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"server/discover\","
                        + "\"params\":{\"_meta\":{"
                        + "\"io.modelcontextprotocol/protocolVersion\":\"1999-01-01\","
                        + "\"io.modelcontextprotocol/clientCapabilities\":{}}}}")) + "\n";

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        HeadlessToolService service = new HeadlessToolService(
                Path.of("missing-policy.yaml"),
                new org.semanticweb.HermiT.ReasonerFactory(),
                Clock.systemUTC());
        int exit = HeadlessStdioServer.serve(
                new ByteArrayInputStream(batch.getBytes(StandardCharsets.UTF_8)),
                out,
                service,
                HeadlessToolService.DEFAULT_CAPABILITIES,
                OutputSchemaProfile.OFF);
        assertEquals(0, exit);

        String[] lines = out.toString(StandardCharsets.UTF_8).trim().split("\n");
        assertEquals(8, lines.length, "All 8 pipelined stateless requests must complete before EOF");

        // 1. server/discover
        JsonNode discover = JSON.readTree(lines[0]);
        assertEquals(1, discover.path("id").asInt());
        assertEquals("2026-07-28",
                discover.path("result").path("supportedVersions").get(0).asText());
        assertEquals("protege-mcp-headless",
                discover.path("result").path("_meta")
                        .path("io.modelcontextprotocol/serverInfo").path("name").asText());
        assertEquals("complete", discover.path("result").path("resultType").asText());
        assertTrue(discover.path("result").path("capabilities").has("tools"));
        assertTrue(discover.path("result").path("capabilities").has("prompts"));
        assertTrue(discover.path("result").path("capabilities").has("resources"));

        // 2. tools/list (OFF profile omits outputSchema)
        JsonNode toolsList = JSON.readTree(lines[1]);
        assertEquals(HeadlessToolCatalog.definitions().size(),
                toolsList.path("result").path("tools").size());
        assertFalse(toolsList.path("result").path("tools").get(0).has("outputSchema"));

        // 3. tools/call
        JsonNode toolCall = JSON.readTree(lines[2]);
        assertEquals(true, toolCall.path("result").path("structuredContent")
                .path("project_confined").asBoolean());
        assertEquals("complete", toolCall.path("result").path("resultType").asText());

        // 4. unknown tool returns -32602 with ranked suggestions
        JsonNode unknownTool = JSON.readTree(lines[3]);
        assertEquals(-32602, unknownTool.path("error").path("code").asInt());
        assertEquals("unknown_tool", unknownTool.path("error").path("data").path("error").asText());
        assertTrue(unknownTool.path("error").path("data").path("suggestions").toString()
                .contains("get_headless_capabilities"));

        // 5. prompts/list
        JsonNode prompts = JSON.readTree(lines[4]);
        assertTrue(prompts.path("result").path("prompts").size() > 0);

        // 6. resources/list
        JsonNode resources = JSON.readTree(lines[5]);
        assertTrue(resources.path("result").path("resources").size() > 0);

        // 7. resources/read
        JsonNode read = JSON.readTree(lines[6]);
        assertEquals("protege-mcp://guides/exploration",
                read.path("result").path("contents").get(0).path("uri").asText());
        assertFalse(read.path("result").path("contents").get(0).path("text").asText().isBlank());

        // 8. unsupported protocol version -> -32022
        JsonNode unsupported = JSON.readTree(lines[7]);
        assertEquals(-32022, unsupported.path("error").path("code").asInt());
        assertEquals("2026-07-28",
                unsupported.path("error").path("data").path("supported").get(0).asText());
    }
}
