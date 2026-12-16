package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;

class PrincipalExecutionGateTest {

    @Test
    void clientRevocationWaitsForOlderLeaseThenRejectsQueuedAndFutureWork() throws Exception {
        PrincipalExecutionGate gate = new PrincipalExecutionGate();
        AuthenticatedPrincipal principal = testPrincipal("client-a", "A", "grant-a");
        PrincipalExecutionGate.Lease active = gate.acquire(principal);
        var pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch revokeStarted = new CountDownLatch(1);
            var revocation = pool.submit(() -> {
                revokeStarted.countDown();
                return gate.revokeClient("client-a");
            });
            assertTrue(revokeStarted.await(1, TimeUnit.SECONDS));
            assertThrows(java.util.concurrent.TimeoutException.class,
                    () -> revocation.get(100, TimeUnit.MILLISECONDS),
                    "revocation must not claim success while an older execution can still commit");

            var queued = pool.submit(() -> {
                try (var ignored = gate.acquire(principal)) {
                    return true;
                } catch (ToolArgException revoked) {
                    return false;
                }
            });
            assertFalse(queued.get(1, TimeUnit.SECONDS),
                    "a request arriving after revocation begins must fail fast, not pin a worker");
            active.close();

            PrincipalExecutionGate.Revocation result = revocation.get(2, TimeUnit.SECONDS);
            assertEquals(1, result.observedActive());
            assertThrows(ToolArgException.class, () -> gate.acquire(principal));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void revokingOneGrantLeavesAnotherGrantAndAnotherClientUsable() {
        PrincipalExecutionGate gate = new PrincipalExecutionGate();
        AuthenticatedPrincipal first = testPrincipal("client", "C", "grant-1");
        AuthenticatedPrincipal second = testPrincipal("client", "C", "grant-2");
        AuthenticatedPrincipal other = testPrincipal("other", "O", "grant-o");

        gate.revokeGrant(first.clientId(), first.grantId());
        assertThrows(ToolArgException.class, () -> gate.acquire(first));
        try (var ignored = gate.acquire(second); var ignoredOther = gate.acquire(other)) {
            assertTrue(true);
        }
    }

    private static AuthenticatedPrincipal testPrincipal(String clientId, String name, String grantId) {
        return new AuthenticatedPrincipal(1, "assistant:claude", clientId, name,
                AuthenticatedPrincipal.staticAdmin().capabilities(), grantId);
    }

    @Test
    void leaseCloseIsIdempotent() {
        PrincipalExecutionGate gate = new PrincipalExecutionGate();
        var lease = gate.acquire(AuthenticatedPrincipal.staticAdmin());
        lease.close();
        lease.close();
        assertEquals(0, gate.revokeClient("static-local-admin").observedActive());
    }

    @Test
    void shutdownWaitsForActiveLeaseThenPermanentlyRejectsNewWork() throws Exception {
        PrincipalExecutionGate gate = new PrincipalExecutionGate();
        AuthenticatedPrincipal principal = AuthenticatedPrincipal.staticAdmin();
        PrincipalExecutionGate.Lease active = gate.acquire(principal);
        var pool = Executors.newSingleThreadExecutor();
        try {
            CountDownLatch started = new CountDownLatch(1);
            var shutdown = pool.submit(() -> {
                started.countDown();
                gate.closeAndAwait();
                return true;
            });
            assertTrue(started.await(1, TimeUnit.SECONDS));
            assertThrows(java.util.concurrent.TimeoutException.class,
                    () -> shutdown.get(100, TimeUnit.MILLISECONDS));
            active.close();
            assertTrue(shutdown.get(2, TimeUnit.SECONDS));
            ToolArgException refused = assertThrows(ToolArgException.class,
                    () -> gate.acquire(principal));
            assertEquals("authorization_revoked", refused.code());
        } finally {
            active.close();
            pool.shutdownNow();
        }
    }
}
