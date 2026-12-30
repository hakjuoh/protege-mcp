package io.github.hakjuoh.protege_mcp.core.guides;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceSpec;

class ServerInstructionsTest {

    @Test
    void liveInstructionsContainCorePrinciplesAndAllGuideResourceUris() {
        String live = ServerInstructions.liveServerInstructions();
        assertFalse(live.isBlank());
        assertTrue(live.lines().count() <= 80,
                "live MCP instructions should stay compact (was " + live.lines().count() + " lines)");
        assertTrue(live.contains("Treat the Active Ontology Model as the Single Source of Truth"));
        assertTrue(live.contains("Ground Identifiers Before Reading or Creating"));
        assertTrue(live.contains("Stage, Preflight, and Commit Atomically"));
        assertTrue(live.contains("Verify Logic, Structure, and Requirements"));
        assertTrue(live.contains("Stay Ontology-Agnostic and Policy-Driven"));
        for (AnnotatedResourceSpec spec : GuideResources.specs()) {
            assertTrue(live.contains(spec.uri()), () -> "missing guide URI " + spec.uri());
            assertTrue(live.contains(spec.description()), () -> "missing guide description for " + spec.uri());
        }
    }

    @Test
    void headlessInstructionsContainOfflinePreamblePrinciplesAndHeadlessGuideUris() {
        String headless = ServerInstructions.headlessServerInstructions();
        assertFalse(headless.isBlank());
        assertTrue(headless.lines().count() <= 80,
                "headless MCP instructions should stay compact (was " + headless.lines().count() + " lines)");
        assertTrue(headless.contains("get_headless_capabilities"));
        assertTrue(headless.contains("Treat the Active Ontology Model as the Single Source of Truth"));
        for (AnnotatedResourceSpec spec : GuideResources.headlessSpecs()) {
            assertTrue(headless.contains(spec.uri()), () -> "missing headless guide URI " + spec.uri());
        }
    }

    @Test
    void loadRejectsNullStream() {
        assertThrows(IllegalStateException.class, () -> ServerInstructions.load(null, "missing.md"));
    }
}
