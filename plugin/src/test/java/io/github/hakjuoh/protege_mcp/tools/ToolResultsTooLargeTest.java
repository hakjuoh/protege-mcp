package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** A payload past the result boundary must surface as a typed, actionable error, not internal_error. */
class ToolResultsTooLargeTest {

    @Test
    void anOversizedResultIsATypedResultTooLargeError() {
        List<Integer> rows = new ArrayList<>(1_100_000);
        for (int i = 0; i < 1_100_000; i++) {
            rows.add(i);
        }
        CallToolResult huge = CallToolResult.builder().structuredContent(Map.of("rows", rows))
                .addTextContent("x").isError(false).build();

        ToolArgException failure = org.junit.jupiter.api.Assertions.assertThrows(
                ToolArgException.class, () -> ToolResults.immutableSnapshot(huge));
        assertEquals("result_too_large", failure.code());

        CallToolResult guarded = ToolResults.guard(() -> ToolResults.immutableSnapshot(huge));
        assertEquals(Boolean.TRUE, guarded.isError());
        assertEquals("result_too_large", ((Map<?, ?>) guarded.structuredContent()).get("code"));
    }
}
