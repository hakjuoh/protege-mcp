package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpAsyncServerExchange;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Headless tests for inline Assistant write confirmations, {@code ALLOW_ONCE}/{@code ALLOW_TURN}
 * semantics, and multi-gateway isolation.
 */
class WriteAccessPolicyInteractiveTest {

    @Test
    void mutatingToolsRouteAssistantThroughInteractiveGatewayAndHonorOnceVsTurn() throws Exception {
        boolean prevReadOnly = McpConfig.prefs().getBoolean(McpConfig.KEY_READ_ONLY, false);
        boolean prevConfirm = McpConfig.prefs().getBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
        McpConfig.prefs().putBoolean(McpConfig.KEY_READ_ONLY, false);
        McpConfig.prefs().putBoolean(McpConfig.KEY_CONFIRM_WRITES, true);
        try {
            OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
            OWLOntology ont = manager.createOntology(IRI.create("https://example.org/ont"));
            OntologyAccess access = HeadlessAccess.over(FakeModelManager.over(ont));
            AtomicInteger legacyConfirmerCalls = new AtomicInteger();
            McpServerController controller = new McpServerController(access, summary -> {
                legacyConfirmerCalls.incrementAndGet();
                return false;
            });
            ToolContext ctx = new ToolContext(access, controller, summary -> {
                legacyConfirmerCalls.incrementAndGet();
                return false;
            });

            AtomicReference<InteractivePromptGateway.WriteDecision> nextDecision =
                    new AtomicReference<>(InteractivePromptGateway.WriteDecision.DENY);
            AtomicInteger promptCalls = new AtomicInteger();
            ctx.registerInteractivePromptGateway(new InteractivePromptGateway() {
                @Override
                public boolean handles(AuthenticatedPrincipal principal) {
                    return principal != null
                            && "assistant-w1-conv1".equals(principal.clientId());
                }

                @Override
                public WriteDecision confirmWrite(
                        AuthenticatedPrincipal principal, String summary) {
                    promptCalls.incrementAndGet();
                    return nextDecision.get();
                }

                @Override
                public CapabilityDecision confirmCapability(
                        AuthenticatedPrincipal principal, String capability, String target, String reason) {
                    return CapabilityDecision.DENY;
                }

                @Override
                public ChoiceResponse askChoice(
                        AuthenticatedPrincipal principal, ChoiceRequest request) {
                    return new ChoiceResponse(false, null, null, null, "unused");
                }
            });

            ToolRegistry registry = new ToolRegistry();
            WriteTools.register(registry, ctx);
            SyncToolSpecification createEntity = findTool(registry.build(), "create_entity");

            AuthenticatedPrincipal turn1 = new AuthenticatedPrincipal(
                    1, "assistant:claude", "assistant-w1-conv1", "Assistant",
                    Set.of(Capability.ONTOLOGY_CURATE.value()), "grant-turn-1");
            McpSyncServerExchange exTurn1 = exchange(turn1);

            // DENY fails closed without hitting legacy confirmer.
            CallToolResult denied = createEntity.callHandler().apply(
                    exTurn1, new CallToolRequest("create_entity", Map.of(
                            "entity_type", "class", "name", "DeniedClass")));
            assertTrue(Boolean.TRUE.equals(denied.isError()));
            assertEquals(1, promptCalls.get());
            assertEquals(0, legacyConfirmerCalls.get());

            // ALLOW_ONCE succeeds once and re-prompts on next call.
            nextDecision.set(InteractivePromptGateway.WriteDecision.ALLOW_ONCE);
            CallToolResult once1 = createEntity.callHandler().apply(
                    exTurn1, new CallToolRequest("create_entity", Map.of(
                            "entity_type", "class", "name", "OnceA", "iri", "https://example.org/ont#OnceA")));
            assertFalse(Boolean.TRUE.equals(once1.isError()), () -> String.valueOf(once1.content()));
            assertEquals(2, promptCalls.get());

            // ALLOW_TURN succeeds and suppresses prompt for remaining writes in the same turn.
            nextDecision.set(InteractivePromptGateway.WriteDecision.ALLOW_TURN);
            CallToolResult turnAllow = createEntity.callHandler().apply(
                    exTurn1, new CallToolRequest("create_entity", Map.of(
                            "entity_type", "class", "name", "TurnA", "iri", "https://example.org/ont#TurnA")));
            assertFalse(Boolean.TRUE.equals(turnAllow.isError()));
            assertEquals(3, promptCalls.get());

            CallToolResult turnSkipped = createEntity.callHandler().apply(
                    exTurn1, new CallToolRequest("create_entity", Map.of(
                            "entity_type", "class", "name", "TurnB", "iri", "https://example.org/ont#TurnB")));
            assertFalse(Boolean.TRUE.equals(turnSkipped.isError()));
            assertEquals(3, promptCalls.get());

            // New turn grantId prompts again; revoking session grants clears turnWriteAllowances too.
            AuthenticatedPrincipal turn2 = new AuthenticatedPrincipal(
                    1, "assistant:claude", "assistant-w1-conv1", "Assistant",
                    Set.of(Capability.ONTOLOGY_CURATE.value()), "grant-turn-2");
            McpSyncServerExchange exTurn2 = exchange(turn2);
            nextDecision.set(InteractivePromptGateway.WriteDecision.DENY);
            CallToolResult turn2Denied = createEntity.callHandler().apply(
                    exTurn2, new CallToolRequest("create_entity", Map.of(
                            "entity_type", "class", "name", "Turn2Denied")));
            assertTrue(Boolean.TRUE.equals(turn2Denied.isError()));
            assertEquals(4, promptCalls.get());

            nextDecision.set(InteractivePromptGateway.WriteDecision.TIMED_OUT);
            CallToolResult turn2Timeout = createEntity.callHandler().apply(
                    exTurn2, new CallToolRequest("create_entity", Map.of(
                            "entity_type", "class", "name", "Turn2Timeout")));
            assertTrue(Boolean.TRUE.equals(turn2Timeout.isError()));
            assertTrue(turn2Timeout.content().toString().contains("timed out"),
                    "timeout must be distinguished from user denial: " + turn2Timeout.content());
            assertEquals(5, promptCalls.get());

            // Revoking client session grants clears turn1's turn-write allowance as well.
            ctx.assistantGrants().recordGrant("assistant-w1-conv1", "grant-turn-1",
                    Capability.NETWORK_ACCESS.value(), "example.org", AssistantGrantStore.Scope.SESSION);
            assertEquals(1, ctx.revokeAssistantSessionGrants("assistant-w1-conv1", "test"));
            assertFalse(ctx.isTurnWriteAllowed("grant-turn-1"));
            assertEquals(0, legacyConfirmerCalls.get());
        } finally {
            McpConfig.prefs().putBoolean(McpConfig.KEY_READ_ONLY, prevReadOnly);
            McpConfig.prefs().putBoolean(McpConfig.KEY_CONFIRM_WRITES, prevConfirm);
        }
    }

    @Test
    void multipleRegisteredGatewaysIsolateByClientId() {
        ToolContext ctx = new ToolContext(null, null);
        AtomicInteger g1Calls = new AtomicInteger();
        AtomicInteger g2Calls = new AtomicInteger();

        InteractivePromptGateway g1 = new InteractivePromptGateway() {
            @Override
            public boolean handles(AuthenticatedPrincipal principal) {
                return principal != null && "assistant-w1-c1".equals(principal.clientId());
            }

            @Override
            public WriteDecision confirmWrite(AuthenticatedPrincipal principal, String summary) {
                g1Calls.incrementAndGet();
                return WriteDecision.ALLOW_ONCE;
            }

            @Override
            public CapabilityDecision confirmCapability(
                    AuthenticatedPrincipal principal, String capability, String target, String reason) {
                return CapabilityDecision.DENY;
            }

            @Override
            public ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request) {
                return new ChoiceResponse(false, null, null, null, "unused");
            }
        };
        InteractivePromptGateway g2 = new InteractivePromptGateway() {
            @Override
            public boolean handles(AuthenticatedPrincipal principal) {
                return principal != null && "assistant-w1-c2".equals(principal.clientId());
            }

            @Override
            public WriteDecision confirmWrite(AuthenticatedPrincipal principal, String summary) {
                g2Calls.incrementAndGet();
                return WriteDecision.DENY;
            }

            @Override
            public CapabilityDecision confirmCapability(
                    AuthenticatedPrincipal principal, String capability, String target, String reason) {
                return CapabilityDecision.DENY;
            }

            @Override
            public ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request) {
                return new ChoiceResponse(false, null, null, null, "unused");
            }
        };

        ctx.registerInteractivePromptGateway(g1);
        ctx.registerInteractivePromptGateway(g2);

        AuthenticatedPrincipal p1 = new AuthenticatedPrincipal(
                1, "assistant:claude", "assistant-w1-c1", "Assistant", Set.of(), "g1");
        AuthenticatedPrincipal p2 = new AuthenticatedPrincipal(
                1, "assistant:codex", "assistant-w1-c2", "Assistant", Set.of(), "g2");

        assertEquals(InteractivePromptGateway.WriteDecision.ALLOW_ONCE,
                ctx.interactivePromptGateway().confirmWrite(p1, "write 1"));
        assertEquals(InteractivePromptGateway.WriteDecision.DENY,
                ctx.interactivePromptGateway().confirmWrite(p2, "write 2"));
        assertEquals(1, g1Calls.get());
        assertEquals(1, g2Calls.get());

        ctx.unregisterInteractivePromptGateway(g1);
        assertFalse(ctx.interactivePromptGateway().handles(p1));
        assertTrue(ctx.interactivePromptGateway().handles(p2));
    }

    private static SyncToolSpecification findTool(List<SyncToolSpecification> specs, String name) {
        return specs.stream().filter(s -> name.equals(s.tool().name())).findFirst().orElseThrow();
    }

    private static McpSyncServerExchange exchange(AuthenticatedPrincipal principal) {
        McpTransportContext transport = McpTransportContext.create(
                Map.of(AuthenticatedPrincipal.CONTEXT_KEY, principal));
        return new McpSyncServerExchange(
                new McpAsyncServerExchange("test-session", null, null, null, transport));
    }
}
