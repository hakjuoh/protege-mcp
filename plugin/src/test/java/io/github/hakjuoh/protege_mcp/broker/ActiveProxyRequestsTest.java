package io.github.hakjuoh.protege_mcp.broker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;

class ActiveProxyRequestsTest {

    @Test
    void revocationClosesAttachedBodiesAndPermanentlyRejectsThatClient() {
        ActiveProxyRequests requests = new ActiveProxyRequests();
        AuthenticatedPrincipal owner = testPrincipal("client-a", "A", "grant-a");
        ActiveProxyRequests.Reservation reservation = requests.open(owner, "session-a");
        TrackingInputStream body = new TrackingInputStream();

        assertNotNull(reservation);
        assertTrue(reservation.attach(body));
        assertEquals(1, requests.terminateClient("client-a"));
        assertTrue(body.closed);
        assertNull(requests.open(owner, null),
                "a request authenticated just before token deletion must still fail after revocation");
        reservation.close();
    }

    @Test
    void revocationBetweenReservationAndAttachFailsClosed() {
        ActiveProxyRequests requests = new ActiveProxyRequests();
        AuthenticatedPrincipal owner = testPrincipal("client-race", "R", "grant-r");
        ActiveProxyRequests.Reservation reservation = requests.open(owner, null);

        assertEquals(1, requests.terminateClient("client-race"));
        TrackingInputStream lateBody = new TrackingInputStream();
        assertFalse(reservation.attach(lateBody));
        assertTrue(lateBody.closed,
                "the upstream response arriving after revocation must be closed without forwarding");
        reservation.close();
    }

    @Test
    void clientAndSessionTerminationArePreciselyScoped() {
        ActiveProxyRequests requests = new ActiveProxyRequests();
        AuthenticatedPrincipal a = testPrincipal("a", "A", "ga");
        AuthenticatedPrincipal b = testPrincipal("b", "B", "gb");
        ActiveProxyRequests.Reservation a1 = requests.open(a, "s-a");
        ActiveProxyRequests.Reservation b1 = requests.open(b, "s-b");
        TrackingInputStream aBody = new TrackingInputStream();
        TrackingInputStream bBody = new TrackingInputStream();
        a1.attach(aBody);
        b1.attach(bBody);

        assertEquals(1, requests.terminateSession("s-a"));
        assertTrue(aBody.closed);
        assertFalse(bBody.closed);
        assertNull(requests.open(a, "s-a"));
        assertNotNull(requests.open(a, "fresh-session"),
                "terminating one session must not revoke the whole client");

        requests.closeAll();
        assertTrue(bBody.closed);
    }

    @Test
    void grantTerminationRejectsOnlyThatGrant() {
        ActiveProxyRequests requests = new ActiveProxyRequests();
        AuthenticatedPrincipal revoked = testPrincipal(
                "client", "Client", "grant-a");
        AuthenticatedPrincipal retained = testPrincipal(
                "client", "Client", "grant-b");
        ActiveProxyRequests.Reservation reservation = requests.open(revoked, null);
        TrackingInputStream body = new TrackingInputStream();
        reservation.attach(body);

        assertEquals(1, requests.terminateGrant("client", "grant-a"));
        assertTrue(body.closed);
        assertNull(requests.open(revoked, null));
        assertNotNull(requests.open(retained, null));
        requests.closeAll();
    }

    @Test
    void closingGrantOrClientStreamsDoesNotInstallPermanentTombstones() {
        ActiveProxyRequests requests = new ActiveProxyRequests();
        AuthenticatedPrincipal first = testPrincipal("client-x", "X", "grant-1");
        AuthenticatedPrincipal second = testPrincipal("client-x", "X", "grant-2");

        ActiveProxyRequests.Reservation r1 = requests.open(first, "s1");
        TrackingInputStream body1 = new TrackingInputStream();
        assertTrue(r1.attach(body1));
        assertEquals(1, requests.closeGrantStreams("client-x", "grant-1"));
        assertTrue(body1.closed);
        // No tombstone: even the same client/grant can open again if not revoked.
        ActiveProxyRequests.Reservation reopened1 = requests.open(first, "s1");
        assertNotNull(reopened1);
        reopened1.close();
        ActiveProxyRequests.Reservation reopened2 = requests.open(second, "s2");
        assertNotNull(reopened2);
        reopened2.close();

        ActiveProxyRequests.Reservation r2 = requests.open(second, "s2");
        TrackingInputStream body2 = new TrackingInputStream();
        assertTrue(r2.attach(body2));
        assertEquals(1, requests.closeClientStreams("client-x"));
        assertTrue(body2.closed);
        assertNotNull(requests.open(second, "s2"));
        requests.closeAll();
    }

    @Test
    void revocationTombstonesHaveAFailClosedCapacityBound() {
        ActiveProxyRequests requests = new ActiveProxyRequests();
        for (int index = 0; index < 4_096; index++) {
            requests.prepareSession("session-" + index);
        }
        requests.prepareSession("session-0");
        requests.prepareGrant("client", "grant");
        assertThrows(IllegalStateException.class,
                () -> requests.prepareSession("one-more-session"));

        for (int index = 1; index < 2_048; index++) {
            requests.prepareGrant("client", "grant-" + index);
        }
        assertThrows(IllegalStateException.class,
                () -> requests.prepareClient("one-more-client"));
    }

    private static AuthenticatedPrincipal testPrincipal(String clientId, String name, String grantId) {
        return new AuthenticatedPrincipal(1, "assistant:claude", clientId, name,
                AuthenticatedPrincipal.staticAdmin().capabilities(), grantId);
    }

    private static final class TrackingInputStream extends ByteArrayInputStream {
        private boolean closed;

        private TrackingInputStream() {
            super(new byte[0]);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }
}
