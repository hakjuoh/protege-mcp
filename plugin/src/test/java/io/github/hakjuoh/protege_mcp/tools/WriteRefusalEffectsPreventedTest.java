package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** A refusal before any write must carry effects_prevented so the audit is not "outcome unknown". */
class WriteRefusalEffectsPreventedTest {

    @Test
    void readOnlyDenialIsAnEffectsPreventedRefusal() {
        CallToolResult denied = WriteAccessPolicy.readOnlyDenied();

        assertEquals(Boolean.TRUE, denied.isError());
        Map<?, ?> body = (Map<?, ?>) denied.structuredContent();
        assertEquals("read_only", body.get("code"));
        assertEquals(true, ((Map<?, ?>) body.get("details")).get("effects_prevented"));
        assertTrue(String.valueOf(body.get("message")).contains("read-only"));
    }
}
