package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonView;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class AnnotatedToolRegistrationTest {

    record DemoInput(
            @Param(required = true, minLength = 1, maxLength = 64, description = "Required text.")
            String text,
            @JsonProperty("max_count")
            @Param(min = 1, max = 10, description = "Optional count.")
            Integer maxCount,
            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 256)
            String policyPath) {
    }

    record DemoOutput(
            @Param(required = true, minLength = 1, maxLength = 128)
            String echoed,
            @Param(required = true, min = 1, max = 10)
            int count,
            @JsonProperty("has_exchange")
            @Param(required = true)
            boolean hasExchange) {
    }

    static final class RecordReturningProvider {
        final AtomicReference<McpSyncServerExchange> seenExchange = new AtomicReference<>();

        @McpTool(
                tool = BuiltInTool.GET_UI_CONTEXT,
                title = "Demo Annotated Tool",
                description = "Echoes input through a typed record return.",
                readOnly = true,
                idempotent = true)
        public DemoOutput handle(DemoInput input) {
            McpSyncServerExchange exchange = ToolRegistry.currentExchange();
            seenExchange.set(exchange);
            if ("boom".equals(input.text())) {
                throw new ToolArgException("demo_boom", "Rejected boom.", false);
            }
            int count = input.maxCount() == null ? 3 : input.maxCount();
            return new DemoOutput(input.text(), count, exchange != null);
        }
    }

    static final class ExchangeParameterProvider {
        @McpTool(
                tool = BuiltInTool.LIST_PLUGINS,
                title = "Demo Exchange Tool",
                description = "Accepts McpSyncServerExchange directly.",
                readOnly = true)
        public DemoOutput handle(DemoInput input, McpSyncServerExchange exchange) {
            return new DemoOutput(input.text(), 1, exchange != null);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void bindsTypedInputRecordSerializesRecordOutputAndScopesExchange() {
        RecordReturningProvider provider = new RecordReturningProvider();
        List<SyncToolSpecification> specs = new ToolRegistry()
                .registerAnnotated(provider)
                .build();
        assertEquals(1, specs.size());
        SyncToolSpecification spec = specs.get(0);
        assertEquals("get_ui_context", spec.tool().name());
        assertEquals("Demo Annotated Tool", spec.tool().annotations().title());
        assertEquals(true, spec.tool().annotations().readOnlyHint());

        McpSyncServerExchange exchange = ToolTestExchange.localAdmin();
        assertNull(ToolRegistry.currentExchange());
        CallToolResult ok = spec.callHandler().apply(exchange,
                new CallToolRequest("get_ui_context", Map.of("text", "hello", "max_count", 7)));
        assertNull(ToolRegistry.currentExchange(), "exchange scope must clear after invocation");
        assertSame(exchange, provider.seenExchange.get());
        assertFalse(Boolean.TRUE.equals(ok.isError()));
        Map<String, Object> body = (Map<String, Object>) ok.structuredContent();
        assertEquals("hello", body.get("echoed"));
        assertEquals(7, body.get("count"));
        assertEquals(true, body.get("has_exchange"));

        // Schema validation rejects out-of-range integer before invoking handler.
        CallToolResult invalid = spec.callHandler().apply(exchange,
                new CallToolRequest("get_ui_context", Map.of("text", "hello", "max_count", 99)));
        assertTrue(Boolean.TRUE.equals(invalid.isError()));
        assertEquals("invalid_request", ((Map<String, Object>) invalid.structuredContent()).get("code"));

        // ToolArgException propagates cleanly as a canonical MCP error.
        CallToolResult boom = spec.callHandler().apply(exchange,
                new CallToolRequest("get_ui_context", Map.of("text", "boom")));
        assertTrue(Boolean.TRUE.equals(boom.isError()));
        assertEquals("demo_boom", ((Map<String, Object>) boom.structuredContent()).get("code"));
        assertNull(ToolRegistry.currentExchange());
    }

    @Test
    @SuppressWarnings("unchecked")
    void supportsTwoArgExchangeMethodAndJsonViewFiltering() {
        SyncToolSpecification spec = new ToolRegistry()
                .registerAnnotated(new ExchangeParameterProvider(), SchemaViews.Base.class)
                .build().get(0);

        McpSyncServerExchange exchange = ToolTestExchange.localAdmin();
        CallToolResult ok = spec.callHandler().apply(exchange,
                new CallToolRequest("list_plugins", Map.of("text", "ping")));
        assertFalse(Boolean.TRUE.equals(ok.isError()));
        Map<String, Object> body = (Map<String, Object>) ok.structuredContent();
        assertEquals(true, body.get("has_exchange"));
        assertNotNull(body.get("echoed"));

        // policy_path is excluded under SchemaViews.Base, so passing it fails closed.
        CallToolResult rejected = spec.callHandler().apply(exchange,
                new CallToolRequest("list_plugins",
                        Map.of("text", "ping", "policy_path", "policy.json")));
        assertTrue(Boolean.TRUE.equals(rejected.isError()));
        assertEquals("invalid_request", ((Map<String, Object>) rejected.structuredContent()).get("code"));
    }
}
