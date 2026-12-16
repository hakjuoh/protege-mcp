package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

final class LocalTokenStoreTest {

    @Test
    void staticTokenAuthenticatesAsStaticAdmin() {
        LocalTokenStore store = new LocalTokenStore(() -> "secret-token");
        assertEquals(AuthenticatedPrincipal.staticAdmin(), store.authenticate("secret-token"));
        assertNull(store.authenticate("wrong-token"));
        assertNull(store.authenticate(""));
        assertNull(store.authenticate(null));
    }

    @Test
    void ephemeralTokenLifecycleIssuesRenewsExpiresAndRevokes() {
        AtomicLong now = new AtomicLong(1_000L);
        LocalTokenStore store = new LocalTokenStore(() -> "static", now::get);
        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(1, "assistant:claude",
                "assistant-client-1", "Ontology Assistant (claude)",
                Set.of("ontology:read"), "grant-1");

        LocalTokenStore.EphemeralToken issued = store.issueEphemeralToken(assistant, 5_000L);
        assertNotNull(issued.token());
        assertEquals(6_000L, issued.expiresAt());
        assertEquals(assistant, store.authenticate(issued.token()));
        assertEquals(assistant, store.ephemeralPrincipal(issued.token()));

        now.set(5_500L);
        assertTrue(store.renewEphemeralToken(issued.token(), 5_000L));
        now.set(8_000L);
        assertEquals(assistant, store.authenticate(issued.token()));

        assertTrue(store.revokeGrant("assistant-client-1", "grant-1"));
        assertNull(store.authenticate(issued.token()));
        assertFalse(store.renewEphemeralToken(issued.token(), 5_000L));
    }

    @Test
    void expiredEphemeralTokenIsRejected() {
        AtomicLong now = new AtomicLong(1_000L);
        LocalTokenStore store = new LocalTokenStore(() -> null, now::get);
        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(1, "assistant:codex",
                "assistant-client-2", "Ontology Assistant (codex)",
                Set.of("ontology:read"), "grant-2");

        LocalTokenStore.EphemeralToken issued = store.issueEphemeralToken(assistant, 1_000L);
        now.set(2_000L);
        assertNull(store.authenticate(issued.token()));
        assertNull(store.ephemeralPrincipal(issued.token()));
    }
}
