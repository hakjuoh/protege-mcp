package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiatedProfile;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpStreamableServerSession;
import io.modelcontextprotocol.spec.McpStreamableServerTransport;
import io.modelcontextprotocol.spec.McpStreamableServerTransportProvider;
import reactor.core.publisher.Mono;

/**
 * Regression tests for the {@code setSessionFactory} fallback (no pending profile). The fallback
 * must re-negotiate with the request principal's capabilities and session-appropriate catalog —
 * never an empty capability set plus the unfiltered catalog — and must fail closed when no
 * principal is available.
 */
class ProfileFilteringTransportProviderTest {

    private static final Set<String> CATALOG = Set.of(
            "list_ontologies",
            "get_ontology_context",
            "run_project_qc",
            "semantic_diff",
            "search_external_terms",
            "apply_changes",
            "prepare_release",
            "ask_user_choice",
            "focus_entity_in_ui");

    @Test
    void fallbackExcludesAssistantOnlyToolsForNonAssistantPrincipal() {
        Harness harness = new Harness();
        AuthenticatedPrincipal external = new AuthenticatedPrincipal(
                1, "oauth", "codex-cli", "Codex", Set.of("ontology:read"), null);
        harness.registry.setPendingPrincipalForRequest(external);
        // No pending profile: factory must fall back.
        McpStreamableServerSession session = harness.startSession();

        NegotiatedProfile bound = harness.registry.get("sess-fallback-1");
        assertTrue(bound.allows("list_ontologies"));
        assertFalse(bound.allows("ask_user_choice"), "assistant-only tool leaked to external principal");
        assertFalse(bound.allows("focus_entity_in_ui"), "assistant-only tool leaked to external principal");

        // tools/list filtered through the bound fallback profile.
        List<JSONRPCMessage> sent = harness.listTools(session);
        ListToolsResult listed = (ListToolsResult) ((JSONRPCResponse) sent.get(0)).result();
        Set<String> names = new java.util.LinkedHashSet<>();
        for (Tool t : listed.tools()) {
            names.add(t.name());
        }
        assertTrue(names.contains("list_ontologies"));
        assertFalse(names.contains("ask_user_choice"));
        assertFalse(names.contains("focus_entity_in_ui"));
    }

    @Test
    void fallbackRespectsQcOnlyScopeForNonAssistantPrincipal() {
        Harness harness = new Harness();
        AuthenticatedPrincipal qcClient = new AuthenticatedPrincipal(
                1, "oauth", "codex-cli", "Codex",
                Set.of("ontology:read", ToolProfileNegotiator.PROFILE_SCOPE_PREFIX + "qc-only"), null);
        harness.registry.setPendingPrincipalForRequest(qcClient);
        McpStreamableServerSession session = harness.startSession();

        NegotiatedProfile bound = harness.registry.get("sess-fallback-1");
        assertEquals("qc-only", bound.effectiveId());
        assertTrue(bound.allows("run_project_qc"));
        assertTrue(bound.allows("semantic_diff"));
        assertFalse(bound.allows("search_external_terms"), "profile:qc-only scope was ignored");
        assertFalse(bound.allows("apply_changes"), "profile:qc-only scope was ignored");
        assertFalse(bound.allows("ask_user_choice"));
        assertFalse(bound.allows("focus_entity_in_ui"));

        // tools/call enforcement uses the bound fallback profile via effectiveForCall.
        assertFalse(harness.registry.effectiveForCall("sess-fallback-1", qcClient)
                .allows("apply_changes"));
        assertTrue(harness.registry.effectiveForCall("sess-fallback-1", qcClient)
                .allows("run_project_qc"));
    }

    @Test
    void fallbackRespectsReadOnlyScopeAndAssistantSessionKeepsAssistantTools() {
        Harness harness = new Harness();
        AuthenticatedPrincipal readOnlyAssistant = new AuthenticatedPrincipal(
                1, "assistant:claude", "assistant-chat-1", "Ontology Assistant (claude)",
                Set.of("ontology:read", ToolProfileNegotiator.PROFILE_SCOPE_PREFIX + "read-only"),
                "grant-1");
        harness.registry.setPendingPrincipalForRequest(readOnlyAssistant);
        harness.startSession();

        NegotiatedProfile bound = harness.registry.get("sess-fallback-1");
        assertEquals("read-only", bound.effectiveId());
        assertTrue(bound.allows("list_ontologies"));
        assertFalse(bound.allows("apply_changes"), "profile:read-only scope was ignored");
        assertFalse(bound.allows("prepare_release"), "profile:read-only scope was ignored");
        // Assistant sessions keep assistant-only tools when the profile permits them (read-only does).
        assertTrue(bound.allows("ask_user_choice"));
        assertTrue(bound.allows("focus_entity_in_ui"));
    }

    @Test
    void fallbackFailsClosedWhenPrincipalUnavailable() {
        Harness harness = new Harness();
        // Neither a pending profile nor a pending principal: fail closed, do not bind.
        McpError error = assertThrows(McpError.class, () -> harness.startSession());
        assertEquals("missing_principal", ((Map<?, ?>) error.getJsonRpcError().data()).get("error"));
        assertEquals(-32602, error.getJsonRpcError().code());
        assertTrue(harness.registry.get("sess-fallback-1") == null,
                "session must not be bound when the fallback fails closed");
    }

    private static final class Harness {
        final SessionToolProfileRegistry registry =
                new SessionToolProfileRegistry(ToolProfile.FULL, CATALOG);
        final AtomicReference<McpStreamableServerSession.Factory> capturedFactory =
                new AtomicReference<>();

        Harness() {
            List<Tool> liveTools = CATALOG.stream()
                    .map(name -> Tool.builder(name)
                            .description(name)
                            .inputSchema(Map.of("type", "object"))
                            .build())
                    .toList();
            McpStreamableServerSession delegateSession = new McpStreamableServerSession(
                    "sess-fallback-1", null, null, Duration.ofSeconds(30), Map.of(), Map.of()) {
                @Override
                public String getId() {
                    return "sess-fallback-1";
                }

                @Override
                public Mono<Void> responseStream(JSONRPCRequest req,
                        McpStreamableServerTransport t) {
                    if ("tools/list".equals(req.method())) {
                        return t.sendMessage(new JSONRPCResponse(
                                "2.0", req.id(), new ListToolsResult(liveTools, null, null), null));
                    }
                    return Mono.empty();
                }
            };
            McpStreamableServerTransportProvider delegateProvider =
                    (McpStreamableServerTransportProvider) Proxy.newProxyInstance(
                            McpStreamableServerTransportProvider.class.getClassLoader(),
                            new Class<?>[] {McpStreamableServerTransportProvider.class},
                            (proxy, method, args) -> switch (method.getName()) {
                                case "setSessionFactory" -> {
                                    capturedFactory.set(
                                            (McpStreamableServerSession.Factory) args[0]);
                                    yield null;
                                }
                                default -> null;
                            });
            ProfileFilteringTransportProvider provider = new ProfileFilteringTransportProvider(
                    delegateProvider, registry, OutputSchemaProfile.FULL, liveTools);
            provider.setSessionFactory(initReq ->
                    new McpStreamableServerSession.McpStreamableServerSessionInit(
                            delegateSession, null));
        }

        McpStreamableServerSession startSession() {
            return capturedFactory.get().startSession(null).session();
        }

        List<JSONRPCMessage> listTools(McpStreamableServerSession session) {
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
            session.responseStream(
                    new JSONRPCRequest("2.0", "tools/list", "1", Map.of()), sink).block();
            return sent;
        }
    }
}
