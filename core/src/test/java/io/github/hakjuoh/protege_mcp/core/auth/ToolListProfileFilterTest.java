package io.github.hakjuoh.protege_mcp.core.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiatedProfile;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;

class ToolListProfileFilterTest {

    private static Tool tool(String name, Map<String, Object> outputSchema) {
        return Tool.builder(name, Map.of("type", "object"))
                .description(name)
                .outputSchema(outputSchema)
                .build();
    }

    private static NegotiatedProfile profile(String... allowed) {
        return new NegotiatedProfile(ToolProfile.FULL, null, Set.of(), Set.of(allowed), "test");
    }

    @Test
    void removesDisallowedToolsAndPreservesCursorAndMeta() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("keep_a", Map.of("type", "object")),
                        tool("drop_b", Map.of("type", "object")),
                        tool("keep_c", Map.of("type", "object"))),
                "cursor-42", Map.of("server", "meta"));

        ListToolsResult filtered = ToolListProfileFilter.filterListToolsResult(
                result, profile("keep_a", "keep_c"), OutputSchemaProfile.FULL);

        assertEquals(List.of("keep_a", "keep_c"),
                filtered.tools().stream().map(Tool::name).toList());
        assertEquals("cursor-42", filtered.nextCursor());
        assertEquals(Map.of("server", "meta"), filtered.meta());
    }

    @Test
    void projectsOutputSchemaWithOffAndCompact() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("a", Map.of("type", "object", "properties", Map.of("x", "y")))),
                null, null);

        ListToolsResult off = ToolListProfileFilter.filterListToolsResult(
                result, profile("a"), OutputSchemaProfile.OFF);
        assertNull(off.tools().get(0).outputSchema());

        ListToolsResult compact = ToolListProfileFilter.filterListToolsResult(
                result, profile("a"), OutputSchemaProfile.COMPACT);
        assertEquals(Map.of("type", "object", "properties", Map.of("x", "y")),
                compact.tools().get(0).outputSchema());
    }

    @Test
    void nullProfileFailsClosedWithoutNpe() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("a", Map.of("type", "object"))), "c", Map.of("k", "v"));

        ListToolsResult filtered = ToolListProfileFilter.filterListToolsResult(
                result, null, OutputSchemaProfile.FULL);

        assertTrue(filtered.tools().isEmpty());
        assertEquals("c", filtered.nextCursor());
        assertEquals(Map.of("k", "v"), filtered.meta());
    }

    @Test
    void filterMessageOnlyRebuildsListToolsResponses() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("keep", null), tool("drop", null)), null, null);
        JSONRPCResponse response = new JSONRPCResponse("2.0", "1", result, null);

        JSONRPCResponse filtered = (JSONRPCResponse) ToolListProfileFilter.filterMessage(
                response, profile("keep"), OutputSchemaProfile.FULL);
        assertEquals(List.of("keep"),
                ((ListToolsResult) filtered.result()).tools().stream().map(Tool::name).toList());
        assertEquals("1", filtered.id());

        JSONRPCRequest request = new JSONRPCRequest("2.0", "tools/list", "2", Map.of());
        assertSame(request, ToolListProfileFilter.filterMessage(
                request, profile("keep"), OutputSchemaProfile.FULL));
    }

    @Test
    void nullOutputSchemaProfileDefaultsToFull() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("a", Map.of("type", "object"))), null, null);
        ListToolsResult filtered = ToolListProfileFilter.filterListToolsResult(
                result, profile("a"), null);
        assertEquals(Map.of("type", "object"), filtered.tools().get(0).outputSchema());
    }
}
