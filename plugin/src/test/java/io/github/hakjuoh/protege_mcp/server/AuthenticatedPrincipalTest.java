package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.core.auth.Capability;

class AuthenticatedPrincipalTest {

    @Test
    void roundTripContainsIdentityAndCapabilitiesButNoBearerSecret() {
        AuthenticatedPrincipal principal = AuthenticatedPrincipal.staticAdmin();
        String encoded = principal.encode();
        AuthenticatedPrincipal decoded = AuthenticatedPrincipal.decode(encoded);
        assertEquals(principal, decoded);
        assertTrue(decoded.capabilities().contains("ontology:write"));
        assertFalse(encoded.contains("Bearer"));
    }

    @Test
    void localAdminHasFullLocalCapabilitiesAndRoundTrips() {
        AuthenticatedPrincipal local = AuthenticatedPrincipal.localAdmin();
        assertEquals("local", local.type());
        for (Capability capability : Capability.values()) {
            assertTrue(local.allows(capability.value()), capability::value);
        }
        assertEquals(local, AuthenticatedPrincipal.decode(local.encode()));
    }

    @Test
    void scopedAssistantPrincipalEnforcesLeastPrivilegeCapabilities() {
        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(1, "assistant:claude",
                "assistant-window-turn-1", "Ontology Assistant (claude)",
                Set.of(Capability.ONTOLOGY_READ.value(), "profile:read-only"), "grant-1");
        assertTrue(assistant.allows(Capability.ONTOLOGY_READ.value()));
        assertFalse(assistant.allows(Capability.ONTOLOGY_CURATE.value()));
        assertEquals(assistant, AuthenticatedPrincipal.decode(assistant.encode()));
    }

    @Test
    void malformedOrUnsupportedVersionFailsClosed() {
        assertThrows(IllegalArgumentException.class, () -> AuthenticatedPrincipal.decode("%%%"));
        assertThrows(IllegalArgumentException.class, () -> new AuthenticatedPrincipal(
                2, "static", "client", "name", Set.of(), null));
    }
}
