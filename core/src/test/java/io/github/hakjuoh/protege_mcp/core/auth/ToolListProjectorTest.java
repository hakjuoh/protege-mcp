package io.github.hakjuoh.protege_mcp.core.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;

class ToolListProjectorTest {

    private static Tool tool(String name, Map<String, Object> outputSchema) {
        return Tool.builder(name, Map.of("type", "object"))
                .description(name)
                .outputSchema(outputSchema)
                .build();
    }

    @Test
    void filtersDisallowedToolsAndPreservesCursorAndMeta() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("keep_a", Map.of("type", "object")),
                        tool("drop_b", Map.of("type", "object")),
                        tool("keep_c", Map.of("type", "object"))),
                "cursor-42", Map.of("server", "meta"));

        ListToolsResult projected = ToolListProjector.projectListToolsResult(
                result, Set.of("keep_a", "keep_c")::contains, OutputSchemaProfile.FULL);

        assertEquals(List.of("keep_a", "keep_c"),
                projected.tools().stream().map(Tool::name).toList());
        assertEquals("cursor-42", projected.nextCursor());
        assertEquals(Map.of("server", "meta"), projected.meta());
    }

    @Test
    void projectsOutputSchemaWithOffAndCompact() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("a", Map.of("type", "object", "properties", Map.of("x", "y")))),
                null, null);

        ListToolsResult off = ToolListProjector.projectListToolsResult(
                result, OutputSchemaProfile.OFF);
        assertNull(off.tools().get(0).outputSchema());

        ListToolsResult compact = ToolListProjector.projectListToolsResult(
                result, OutputSchemaProfile.COMPACT);
        assertEquals(Map.of("type", "object", "properties", Map.of("x", "y")),
                compact.tools().get(0).outputSchema());
    }

    @Test
    void nullPredicateFailsClosedWithoutNpe() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("a", Map.of("type", "object"))), "c", Map.of("k", "v"));

        ListToolsResult projected = ToolListProjector.projectListToolsResult(
                result, null, OutputSchemaProfile.FULL);

        assertTrue(projected.tools().isEmpty());
        assertEquals("c", projected.nextCursor());
        assertEquals(Map.of("k", "v"), projected.meta());
    }

    @Test
    void projectMessageOnlyRebuildsListToolsResponses() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("keep", null), tool("drop", null)), null, null);
        JSONRPCResponse response = new JSONRPCResponse("2.0", "1", result, null);

        JSONRPCResponse projected = (JSONRPCResponse) ToolListProjector.projectMessage(
                response, "keep"::equals, OutputSchemaProfile.FULL);
        assertEquals(List.of("keep"),
                ((ListToolsResult) projected.result()).tools().stream().map(Tool::name).toList());
        assertEquals("1", projected.id());

        JSONRPCRequest request = new JSONRPCRequest("2.0", "tools/list", "2", Map.of());
        assertSame(request, ToolListProjector.projectMessage(
                request, "keep"::equals, OutputSchemaProfile.FULL));
    }

    @Test
    void nullOutputSchemaProfileDefaultsToFull() {
        ListToolsResult result = new ListToolsResult(
                List.of(tool("a", Map.of("type", "object"))), null, null);
        ListToolsResult projected = ToolListProjector.projectListToolsResult(result, null);
        assertEquals(Map.of("type", "object"), projected.tools().get(0).outputSchema());
    }

    @Test
    void builtInToolsAndFamiliesRemainConsistent() {
        for (BuiltInTool tool : BuiltInTool.liveTools()) {
            assertTrue(ToolCapabilityCatalog.names().contains(tool.wireName()),
                    () -> "Missing live tool in ToolCapabilityCatalog: " + tool.wireName());
            assertEquals(tool, BuiltInTool.fromWireName(tool.wireName()).orElseThrow());
        }
        for (ToolFamily family : ToolFamily.values()) {
            assertFalse(family.tools().isEmpty(),
                    () -> "Empty ToolFamily: " + family.id());
            assertEquals(family, ToolFamily.parse(family.id()));
        }
        assertTrue(BuiltInTool.isAssistantOnly("ask_user_choice"));
        assertFalse(BuiltInTool.isAssistantOnly("get_ui_context"));
    }
}
