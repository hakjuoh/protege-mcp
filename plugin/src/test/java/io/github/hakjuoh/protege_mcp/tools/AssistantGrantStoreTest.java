package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.tools.AssistantGrantStore.GrantRecord;
import io.github.hakjuoh.protege_mcp.tools.AssistantGrantStore.Scope;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

/** Headless unit tests for {@link AssistantGrantStore}. */
class AssistantGrantStoreTest {

    @Test
    void rejectsAdminAndNonEscalatablyAllowedCapabilities() {
        AssistantGrantStore store = new AssistantGrantStore();
        assertThrows(IllegalArgumentException.class, () -> store.recordGrant(
                "assistant-1", "turn-1", Capability.SERVER_ADMIN.value(), "any", Scope.ONCE));
        assertThrows(IllegalArgumentException.class, () -> store.recordGrant(
                "assistant-1", "turn-1", "local:admin", "any", Scope.SESSION));
        assertThrows(IllegalArgumentException.class, () -> store.recordGrant(
                "assistant-1", "turn-1", Capability.ONTOLOGY_ADMIN.value(), "any", Scope.ONCE));
    }

    @Test
    void exactHostAndPathMatchingWithOnceAndSessionScopesAndExpiry() {
        AtomicLong nowMillis = new AtomicLong(1_000_000L);
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(nowMillis.get());
            }
        };
        AssistantGrantStore store = new AssistantGrantStore(clock, 60_000L);

        GrantRecord once = store.recordGrant("assistant-1", "turn-1",
                Capability.NETWORK_ACCESS.value(), "Example.ORG.", Scope.ONCE);
        assertTrue(store.consumeIfGranted(
                "assistant-1", Capability.NETWORK_ACCESS.value(), "example.org").isPresent());
        // ONCE grant is consumed after first use.
        assertTrue(store.consumeIfGranted(
                "assistant-1", Capability.NETWORK_ACCESS.value(), "example.org").isEmpty());
        assertFalse(once.grantRef().isBlank());

        GrantRecord session = store.recordGrant("assistant-1", "turn-1",
                Capability.FILESYSTEM_EXTERNAL.value(), "/tmp/external.ttl", Scope.SESSION);
        assertEquals(1, store.listActiveGrants("assistant-1").size());
        assertTrue(store.consumeIfGranted(
                "assistant-1", Capability.FILESYSTEM_EXTERNAL.value(), "/tmp/external.ttl").isPresent());
        assertTrue(store.consumeIfGranted(
                "assistant-1", Capability.FILESYSTEM_EXTERNAL.value(), "/tmp/other.ttl").isEmpty());
        assertTrue(store.consumeIfGranted(
                "assistant-other", Capability.FILESYSTEM_EXTERNAL.value(), "/tmp/external.ttl").isEmpty());

        // Advance clock past TTL -> expires cleanly.
        nowMillis.addAndGet(61_000L);
        assertTrue(store.consumeIfGranted(
                "assistant-1", Capability.FILESYSTEM_EXTERNAL.value(), "/tmp/external.ttl").isEmpty());
        assertTrue(store.listActiveGrants("assistant-1").isEmpty());

        // Manual revocation & client revocation.
        GrantRecord s2 = store.recordGrant("assistant-1", "turn-2",
                Capability.NETWORK_ACCESS.value(), "obo.org", Scope.SESSION);
        assertTrue(store.revokeGrant(s2.grantRef()));
        assertTrue(store.listActiveGrants("assistant-1").isEmpty());

        store.recordGrant("assistant-1", "turn-3",
                Capability.NETWORK_ACCESS.value(), "obo.org", Scope.SESSION);
        assertEquals(1, store.revokeForClient("assistant-1"));
        assertTrue(store.listActiveGrants("assistant-1").isEmpty());
    }
}
