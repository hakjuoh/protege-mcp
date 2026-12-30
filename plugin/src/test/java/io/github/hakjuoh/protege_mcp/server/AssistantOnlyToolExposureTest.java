package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.tools.ToolCatalog;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpAsyncServerExchange;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpStreamableServerSession;
import io.modelcontextprotocol.spec.McpStreamableServerTransport;
import io.modelcontextprotocol.spec.McpStreamableServerTransportProvider;
import reactor.core.publisher.Mono;

class AssistantOnlyToolExposureTest {

    private static final List<String> SAMPLE_TOOLS = List.of(
            "get_ontology_context",
            "get_entity_context",
            "get_ui_context",
            "preview_change_set",
            "commit_change_set",
            "ask_user_choice");

    @Test
    void externalClientsNeverSeeAssistantOnlyToolsButReceiveReadOnlyUiContext() {
        for (AuthenticatedPrincipal external : new AuthenticatedPrincipal[] {
                null,
                AuthenticatedPrincipal.localAdmin(),
                AuthenticatedPrincipal.staticAdmin(),
                new AuthenticatedPrincipal(1, "oauth", "codex-cli", "Codex", Set.of("ontology:read"), null)
        }) {
            Set<String> exposed = listExposedTools(external);
            assertTrue(exposed.contains("get_ontology_context"));
            assertTrue(exposed.contains("get_ui_context"),
                    "External client should receive read-only get_ui_context");
            assertFalse(exposed.contains("ask_user_choice"),
                    "External client must not see ask_user_choice");
        }
    }

    @Test
    void ontologyAssistantSessionsReceiveAssistantOnlyTools() {
        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(
                1, "assistant:claude", "assistant-chat-1", "Ontology Assistant (claude)",
                Set.of("ontology:read", "ontology:curate"), "grant-1");

        Set<String> exposed = listExposedTools(assistant);
        assertTrue(exposed.contains("ask_user_choice"));
        assertTrue(exposed.contains("get_ui_context"));
        assertEquals(SAMPLE_TOOLS.size(), exposed.size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void externalClientCallToAskUserChoiceIsRejectedFailClosed() {
        SyncToolSpecification askSpec = ToolCatalog.buildAll(null).stream()
                .filter(spec -> BuiltInTool.ASK_USER_CHOICE.wireName().equals(spec.tool().name()))
                .findFirst().orElseThrow();
        McpTransportContext context = McpTransportContext.create(Map.of(
                AuthenticatedPrincipal.CONTEXT_KEY, AuthenticatedPrincipal.localAdmin()));
        McpSyncServerExchange exchange = new McpSyncServerExchange(new McpAsyncServerExchange(
                "exposure-test-session", null, null, null, context));
        CallToolResult denied = askSpec.callHandler().apply(
                exchange,
                new CallToolRequest("ask_user_choice", Map.of()));
        assertTrue(Boolean.TRUE.equals(denied.isError()));
        Map<String, Object> body = (Map<String, Object>) denied.structuredContent();
        assertEquals("assistant_only_tool", body.get("code"));
    }

    private static Set<String> listExposedTools(AuthenticatedPrincipal principal) {
        List<Tool> tools = SAMPLE_TOOLS.stream()
                .map(name -> Tool.builder(name, Map.of("type", "object")).description(name).build())
                .toList();
        AtomicReference<McpStreamableServerSession.Factory> capturedFactory = new AtomicReference<>();
        McpStreamableServerSession delegateSession = new McpStreamableServerSession(
                "sess-exposure-1", null, null, Duration.ofSeconds(30), Map.of(), Map.of()) {
            @Override
            public String getId() {
                return "sess-exposure-1";
            }

            @Override
            public Mono<Void> responseStream(JSONRPCRequest req, McpStreamableServerTransport t) {
                if ("tools/list".equals(req.method())) {
                    return t.sendMessage(new JSONRPCResponse(
                            "2.0", req.id(), new ListToolsResult(tools, null, null), null));
                }
                return Mono.empty();
            }
        };
        McpStreamableServerTransportProvider delegateProvider =
                (McpStreamableServerTransportProvider) Proxy.newProxyInstance(
                        McpStreamableServerTransportProvider.class.getClassLoader(),
                        new Class<?>[] {McpStreamableServerTransportProvider.class},
                        (proxy, method, args) -> {
                            if ("setSessionFactory".equals(method.getName())) {
                                capturedFactory.set((McpStreamableServerSession.Factory) args[0]);
                            }
                            return null;
                        });
        CatalogTransportProvider provider = new CatalogTransportProvider(
                delegateProvider, OutputSchemaProfile.FULL, tools, () -> principal);
        provider.setSessionFactory(initReq ->
                new McpStreamableServerSession.McpStreamableServerSessionInit(delegateSession, null));
        McpStreamableServerSession session = capturedFactory.get().startSession(null).session();

        List<JSONRPCMessage> sent = new ArrayList<>();
        McpStreamableServerTransport sink = (McpStreamableServerTransport) Proxy.newProxyInstance(
                McpStreamableServerTransport.class.getClassLoader(),
                new Class<?>[] {McpStreamableServerTransport.class},
                (proxy, method, args) -> {
                    if ("sendMessage".equals(method.getName())) {
                        sent.add((JSONRPCMessage) args[0]);
                        return Mono.empty();
                    }
                    return null;
                });
        session.responseStream(new JSONRPCRequest("2.0", "tools/list", "1", Map.of()), sink).block();
        ListToolsResult listed = (ListToolsResult) ((JSONRPCResponse) sent.get(0)).result();
        Set<String> names = new LinkedHashSet<>();
        for (Tool tool : listed.tools()) {
            names.add(tool.name());
        }
        return names;
    }
}
