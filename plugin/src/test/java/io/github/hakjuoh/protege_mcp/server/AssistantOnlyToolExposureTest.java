package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiatedProfile;

class AssistantOnlyToolExposureTest {

    private static final Set<String> CATALOG = Set.of(
            "get_ontology_context",
            "get_entity_context",
            "get_ui_context",
            "preview_change_set",
            "commit_change_set",
            "ask_user_choice");

    @Test
    void externalClientsNeverSeeAssistantOnlyToolsButReceiveReadOnlyUiContext() {
        SessionToolProfileRegistry registry = new SessionToolProfileRegistry(ToolProfile.FULL, CATALOG);

        for (AuthenticatedPrincipal external : new AuthenticatedPrincipal[] {
                null,
                AuthenticatedPrincipal.localAdmin(),
                AuthenticatedPrincipal.staticAdmin(),
                new AuthenticatedPrincipal(1, "oauth", "codex-cli", "Codex", Set.of("ontology:read"), null)
        }) {
            Set<String> exposed = registry.catalogFor(external);
            assertTrue(exposed.contains("get_ontology_context"));
            assertTrue(exposed.contains("get_ui_context"),
                    "External client should receive read-only get_ui_context");
            assertFalse(exposed.contains("ask_user_choice"),
                    "External client must not see ask_user_choice");

            NegotiatedProfile effective = registry.effectiveForCall(null, external);
            assertTrue(effective.allows("get_ontology_context"));
            assertTrue(effective.allows("get_ui_context"));
            assertFalse(effective.allows("ask_user_choice"));
        }
    }

    @Test
    void ontologyAssistantSessionsReceiveAssistantOnlyToolsWhenPermittedByProfile() {
        SessionToolProfileRegistry fullRegistry = new SessionToolProfileRegistry(ToolProfile.FULL, CATALOG);
        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(
                1, "assistant:antigravity", "assistant-chat-1", "Ontology Assistant (antigravity)",
                Set.of("ontology:read", "ontology:write"), "grant-1");

        Set<String> exposed = fullRegistry.catalogFor(assistant);
        assertTrue(exposed.contains("ask_user_choice"));
        assertTrue(exposed.contains("get_ui_context"));

        NegotiatedProfile effectiveFull = fullRegistry.effectiveForCall(null, assistant);
        assertTrue(effectiveFull.allows("ask_user_choice"));
        assertTrue(effectiveFull.allows("get_ui_context"));

        // Under qc-only, even an Ontology Assistant session respects the ToolProfile ceiling
        AuthenticatedPrincipal qcAssistant = new AuthenticatedPrincipal(
                1, "assistant:claude", "assistant-chat-2", "Ontology Assistant (claude)",
                Set.of("ontology:read", ToolProfileNegotiator.PROFILE_SCOPE_PREFIX + "qc-only"),
                "grant-2");
        NegotiatedProfile effectiveQc = fullRegistry.effectiveForCall(null, qcAssistant);
        assertTrue(effectiveQc.allows("get_ontology_context"));
        assertFalse(effectiveQc.allows("ask_user_choice"));
        assertFalse(effectiveQc.allows("get_ui_context"));
    }
}
