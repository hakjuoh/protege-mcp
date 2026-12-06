package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Headless tests for {@link AskUserChoiceTools}. */
class AskUserChoiceToolTest {

    @Test
    void validatesInputRejectsNonInteractiveAndReturnsSelection() throws Exception {
        ToolContext ctx = new ToolContext(null, null);
        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(
                1, "assistant:claude", "assistant-w1-c1", "Assistant",
                Set.of(Capability.ONTOLOGY_READ.value()), "assistant-grant-1");
        McpSyncServerExchange exchange = exchangeWithPrincipal(assistant);

        Map<String, Object> validArgs = Map.of(
                "question", "Which ontology profile should we target?",
                "options", List.of(
                        Map.of("id", "dl", "label", "OWL 2 DL"),
                        Map.of("id", "el", "label", "OWL 2 EL")),
                "allow_custom", true,
                "default_option", "dl");

        // Fails closed when no interactive gateway is attached.
        CallToolResult noGateway = AskUserChoiceTools.askUserChoice(ctx, exchange, validArgs);
        assertTrue(Boolean.TRUE.equals(noGateway.isError()));

        // Validates option count & duplicate ids.
        CallToolResult tooFew = AskUserChoiceTools.askUserChoice(ctx, exchange, Map.of(
                "question", "Pick?",
                "options", List.of(Map.of("id", "a", "label", "Only one"))));
        assertTrue(Boolean.TRUE.equals(tooFew.isError()));

        CallToolResult duplicateIds = AskUserChoiceTools.askUserChoice(ctx, exchange, Map.of(
                "question", "Pick?",
                "options", List.of(
                        Map.of("id", "a", "label", "First"),
                        Map.of("id", "a", "label", "Second"))));
        assertTrue(Boolean.TRUE.equals(duplicateIds.isError()));

        CallToolResult blankQuestion = AskUserChoiceTools.askUserChoice(ctx, exchange, Map.of(
                "question", "   ",
                "options", List.of(
                        Map.of("id", "a", "label", "First"),
                        Map.of("id", "b", "label", "Second"))));
        assertTrue(Boolean.TRUE.equals(blankQuestion.isError()));

        CallToolResult emptyDefault = AskUserChoiceTools.askUserChoice(ctx, exchange, Map.of(
                "question", "Pick?",
                "options", List.of(
                        Map.of("id", "a", "label", "First"),
                        Map.of("id", "b", "label", "Second")),
                "default_option", ""));
        assertTrue(Boolean.TRUE.equals(emptyDefault.isError()));

        CallToolResult nonStringDefault = AskUserChoiceTools.askUserChoice(ctx, exchange, Map.of(
                "question", "Pick?",
                "options", List.of(
                        Map.of("id", "a", "label", "First"),
                        Map.of("id", "b", "label", "Second")),
                "default_option", 123));
        assertTrue(Boolean.TRUE.equals(nonStringDefault.isError()));

        // Returns choice selection from gateway.
        ctx.setInteractivePromptGateway(new InteractivePromptGateway() {
            @Override
            public boolean handles(AuthenticatedPrincipal principal) {
                return true;
            }

            @Override
            public WriteDecision confirmWrite(AuthenticatedPrincipal principal, String summary) {
                return WriteDecision.DENY;
            }

            @Override
            public CapabilityDecision confirmCapability(
                    AuthenticatedPrincipal principal, String capability, String target, String reason) {
                return CapabilityDecision.DENY;
            }

            @Override
            public ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request) {
                return new ChoiceResponse(true, "el", "OWL 2 EL", null, null);
            }
        });

        CallToolResult ok = AskUserChoiceTools.askUserChoice(ctx, exchange, validArgs);
        assertFalse(Boolean.TRUE.equals(ok.isError()));
        @SuppressWarnings("unchecked")
        Map<String, Object> structured = (Map<String, Object>) ok.structuredContent();
        assertEquals(true, structured.get("answered"));
        assertEquals("el", structured.get("selected_id"));
        assertEquals("OWL 2 EL", structured.get("selected_label"));
    }

    private static McpSyncServerExchange exchangeWithPrincipal(AuthenticatedPrincipal principal) {
        io.modelcontextprotocol.common.McpTransportContext transport =
                io.modelcontextprotocol.common.McpTransportContext.create(
                        Map.of(AuthenticatedPrincipal.CONTEXT_KEY, principal));
        return new McpSyncServerExchange(
                new io.modelcontextprotocol.server.McpAsyncServerExchange(
                        "ask-user-choice-test-session", null, null, null, transport));
    }
}
