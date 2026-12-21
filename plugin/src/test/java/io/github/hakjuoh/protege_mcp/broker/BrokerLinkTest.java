package io.github.hakjuoh.protege_mcp.broker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.server.EmbeddedHttpServer;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

class BrokerLinkTest {

    @TempDir
    Path temporary;

    @Test
    void takeoverShutdownRaceKeepsTheStillLiveBroker() throws Exception {
        AtomicInteger infoCalls = new AtomicInteger();
        AtomicInteger shutdownCalls = new AtomicInteger();
        EmbeddedHttpServer server = new EmbeddedHttpServer();
        server.addServlet(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest request, HttpServletResponse response)
                    throws IOException {
                request.getInputStream().readAllBytes();
                String ts = request.getHeader(BrokerInternalAuth.TIMESTAMP_HEADER);
                String nonce = request.getHeader(BrokerInternalAuth.NONCE_HEADER);
                String fullPath = "/internal" + (request.getPathInfo() == null ? "" : request.getPathInfo());
                response.setContentType("application/json");
                int status;
                String body;
                if ("/info".equals(request.getPathInfo())) {
                    infoCalls.incrementAndGet();
                    status = 200;
                    body = "{\"service\":\"protege-mcp-broker\","
                            + "\"version\":\"older\",\"shutdown_eligible\":true}";
                } else if ("/shutdown".equals(request.getPathInfo())) {
                    shutdownCalls.incrementAndGet();
                    status = 409;
                    body = "{\"error\":\"broker_not_quiescent\"}";
                } else {
                    status = 404;
                    body = "{}";
                }
                byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                response.setStatus(status);
                response.setHeader(BrokerInternalAuth.BROKER_PROOF_HEADER,
                        BrokerInternalAuth.signResponse("secret", status, request.getMethod(),
                                fullPath, ts, nonce, bytes));
                response.getOutputStream().write(bytes);
            }
        }, "/internal/*", false);
        int port = server.start(0);
        try {
            BrokerClient candidate = new BrokerClient("http://127.0.0.1:" + port, "secret");
            BrokerLink link = new BrokerLink(new BrokerHome(temporary.resolve("home")));

            BrokerClient retained = link.maybeRetireForUpgrade(candidate, true, 0, null);

            assertSame(candidate, retained);
            assertEquals(1, shutdownCalls.get());
            assertEquals(2, infoCalls.get(),
                    "the 409 fallback must probe the candidate before retaining it");
        } finally {
            server.stop();
        }
    }

    @Test
    void attachRefusesDisposedControllerBeforeStartingServer() {
        BrokerLink link = new BrokerLink(new BrokerHome(temporary.resolve("home")));
        io.github.hakjuoh.protege_mcp.server.McpServerController controller =
                new io.github.hakjuoh.protege_mcp.server.McpServerController(
                        new io.github.hakjuoh.protege_mcp.server.OntologyAccess(null));
        controller.markDisposed();

        org.junit.jupiter.api.Assertions.assertFalse(link.attach(controller),
                "attach must refuse a disposed controller");
        org.junit.jupiter.api.Assertions.assertFalse(controller.isRunning(),
                "disposed controller must not be started during attach");
    }

    @Test
    void registrationFailureAfterDiscoveryReacquiresLiveBrokerInsteadOfFallingBack() throws Exception {
        BrokerHome home = new BrokerHome(temporary.resolve("reacquire-home"));
        String secret = home.ensureDirSecret();
        AtomicInteger sealedRegisterCalls = new AtomicInteger();
        AtomicInteger freshRegisterCalls = new AtomicInteger();

        EmbeddedHttpServer sealedBroker = new EmbeddedHttpServer();
        sealedBroker.addServlet(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
                req.getInputStream().readAllBytes();
                String ts = req.getHeader(BrokerInternalAuth.TIMESTAMP_HEADER);
                String nonce = req.getHeader(BrokerInternalAuth.NONCE_HEADER);
                String fullPath = "/internal" + (req.getPathInfo() == null ? "" : req.getPathInfo());
                int status = 503;
                if ("/register".equals(req.getPathInfo())) {
                    sealedRegisterCalls.incrementAndGet();
                }
                byte[] bytes = "{\"error\":\"broker_unavailable\"}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                resp.setStatus(status);
                resp.setContentType("application/json");
                resp.setHeader(BrokerInternalAuth.BROKER_PROOF_HEADER,
                        BrokerInternalAuth.signResponse(secret, status, req.getMethod(),
                                fullPath, ts, nonce, bytes));
                resp.getOutputStream().write(bytes);
            }
        }, "/internal/*", false);

        EmbeddedHttpServer freshBroker = new EmbeddedHttpServer();
        freshBroker.addServlet(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
                req.getInputStream().readAllBytes();
                String ts = req.getHeader(BrokerInternalAuth.TIMESTAMP_HEADER);
                String nonce = req.getHeader(BrokerInternalAuth.NONCE_HEADER);
                String fullPath = "/internal" + (req.getPathInfo() == null ? "" : req.getPathInfo());
                int status = 200;
                String body;
                if ("/info".equals(req.getPathInfo())) {
                    body = "{\"service\":\"protege-mcp-broker\",\"version\":\""
                            + io.github.hakjuoh.protege_mcp.server.McpServerManager.SERVER_VERSION
                            + "\",\"shutdown_eligible\":true}";
                } else if ("/register".equals(req.getPathInfo())) {
                    freshRegisterCalls.incrementAndGet();
                    body = "{\"processId\":\"proc-fresh\"}";
                } else {
                    status = 404;
                    body = "{}";
                }
                byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                resp.setStatus(status);
                resp.setContentType("application/json");
                resp.setHeader(BrokerInternalAuth.BROKER_PROOF_HEADER,
                        BrokerInternalAuth.signResponse(secret, status, req.getMethod(),
                                fullPath, ts, nonce, bytes));
                resp.getOutputStream().write(bytes);
            }
        }, "/internal/*", false);

        int sealedPort = sealedBroker.start(0);
        int freshPort = freshBroker.start(0);
        try {
            // Publish the replacement broker in broker.json while BrokerLink still holds the sealed client.
            home.writeState(new BrokerState(ProcessHandle.current().pid(), "127.0.0.1", freshPort,
                    io.github.hakjuoh.protege_mcp.server.McpServerManager.SERVER_VERSION,
                    System.currentTimeMillis()));
            BrokerLink link = new BrokerLink(home);
            java.lang.reflect.Field clientField = BrokerLink.class.getDeclaredField("client");
            clientField.setAccessible(true);
            clientField.set(link, new BrokerClient("http://127.0.0.1:" + sealedPort, secret));
            java.lang.reflect.Field secretField = BrokerLink.class.getDeclaredField("dirSecret");
            secretField.setAccessible(true);
            secretField.set(link, secret);

            link.syncRegistrationWithReacquire(null);

            assertEquals(1, sealedRegisterCalls.get(), "initial register hits the sealed broker");
            assertEquals(1, freshRegisterCalls.get(), "re-acquire registers with the fresh broker");
            assertEquals("http://127.0.0.1:" + freshPort + "/mcp", link.brokerMcpUrl());
        } finally {
            sealedBroker.stop();
            freshBroker.stop();
        }
    }

    @Test
    void sealedBrokerRejectsInfoProbeWith503() throws Exception {
        BrokerHome home = new BrokerHome(temporary.resolve("sealed-info-home"));
        String secret = home.ensureDirSecret();
        BrokerServer server = new BrokerServer(home, secret, "0.9.0", () -> { });
        int port = server.start(0);
        try {
            BrokerClient client = new BrokerClient("http://127.0.0.1:" + port, secret);
            org.junit.jupiter.api.Assertions.assertTrue(client.probe(), "unsealed broker passes probe");
            org.junit.jupiter.api.Assertions.assertTrue(server.registry().sealForRequestedShutdown());
            org.junit.jupiter.api.Assertions.assertFalse(client.probe(),
                    "sealed broker must fail probe so discovery never rediscovers an exiting broker");
        } finally {
            server.stop();
        }
    }

    @Test
    void waitForSingletonLockExtendsBudgetAndTakesOverWhenLegacyBrokerReleasesLock() throws Exception {
        BrokerHome home = new BrokerHome(temporary.resolve("legacy-lock-home"));
        String secret = home.ensureDirSecret();
        EmbeddedHttpServer legacy = new EmbeddedHttpServer();
        legacy.addServlet(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
                req.getInputStream().readAllBytes();
                resp.setStatus(403);
                resp.setContentType("application/json");
                resp.getOutputStream().write("{\"error\":\"forbidden\"}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        }, "/internal/*", false);
        int port = legacy.start(0);
        try {
            home.writeState(new BrokerState(ProcessHandle.current().pid(), "127.0.0.1", port,
                    "0.8.1", System.currentTimeMillis()));
            org.junit.jupiter.api.Assertions.assertTrue(
                    BrokerMain.findLegacyBroker(home, secret).isPresent(),
                    "live pre-0.8.2 broker must be detected via unsigned 403");
            org.junit.jupiter.api.Assertions.assertTrue(
                    BrokerMain.legacyWaitBudgetMs(15_000L) >= 20_000L,
                    "legacy wait budget must exceed the 15s idle linger");

            // Hold broker.lock on a separate channel and release it asynchronously while waiting.
            java.nio.channels.FileChannel holder = java.nio.channels.FileChannel.open(home.lockFile(),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
            java.nio.channels.FileLock held = holder.tryLock();
            org.junit.jupiter.api.Assertions.assertNotNull(held);
            Thread releaser = new Thread(() -> {
                try {
                    Thread.sleep(80);
                    held.release();
                    holder.close();
                } catch (Exception ignored) {
                }
            });
            releaser.start();
            try (java.nio.channels.FileChannel waiter = java.nio.channels.FileChannel.open(
                    home.lockFile(),
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.WRITE)) {
                BrokerMain.LockWaitOutcome outcome = BrokerMain.waitForSingletonLock(
                        home, secret, waiter, 15_000L, 20L);
                assertEquals(BrokerMain.LockWaitOutcome.ACQUIRED, outcome,
                        "waiting broker should acquire the lock once the legacy broker exits");
            } finally {
                releaser.join(1_000);
            }
        } finally {
            legacy.stop();
        }
    }

    @Test
    void idleBrokerWithMismatchedBindAddressOrPortIsRetiredForRespawn() throws Exception {
        AtomicInteger shutdownCalls = new AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean stopped = new java.util.concurrent.atomic.AtomicBoolean();
        EmbeddedHttpServer server = new EmbeddedHttpServer();
        server.addServlet(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
                req.getInputStream().readAllBytes();
                String ts = req.getHeader(BrokerInternalAuth.TIMESTAMP_HEADER);
                String nonce = req.getHeader(BrokerInternalAuth.NONCE_HEADER);
                String fullPath = "/internal" + (req.getPathInfo() == null ? "" : req.getPathInfo());
                int status;
                String body;
                if ("/info".equals(req.getPathInfo())) {
                    if (stopped.get()) {
                        status = 503;
                        body = "{\"error\":\"broker_unavailable\"}";
                    } else {
                        status = 200;
                        body = "{\"service\":\"protege-mcp-broker\",\"version\":\""
                                + io.github.hakjuoh.protege_mcp.server.McpServerManager.SERVER_VERSION
                                + "\",\"port\":8123,\"bind_address\":\"0.0.0.0\",\"shutdown_eligible\":true}";
                    }
                } else if ("/shutdown".equals(req.getPathInfo())) {
                    shutdownCalls.incrementAndGet();
                    stopped.set(true);
                    status = 200;
                    body = "{\"ok\":true}";
                } else {
                    status = 404;
                    body = "{}";
                }
                byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                resp.setStatus(status);
                resp.setContentType("application/json");
                resp.setHeader(BrokerInternalAuth.BROKER_PROOF_HEADER,
                        BrokerInternalAuth.signResponse("secret", status, req.getMethod(),
                                fullPath, ts, nonce, bytes));
                resp.getOutputStream().write(bytes);
            }
        }, "/internal/*", false);
        int port = server.start(0);
        try {
            BrokerClient candidate = new BrokerClient("http://127.0.0.1:" + port, "secret");
            BrokerLink link = new BrokerLink(new BrokerHome(temporary.resolve("bind-retire-home")));

            // Preferences changed from 0.0.0.0:8123 back to 127.0.0.1:8123: idle broker must retire.
            BrokerClient retained = link.maybeRetireForUpgrade(candidate, true, 8123, "127.0.0.1");
            org.junit.jupiter.api.Assertions.assertNull(retained,
                    "idle broker with mismatched bind address must be retired so a new one spawns");
            assertEquals(1, shutdownCalls.get());
            org.junit.jupiter.api.Assertions.assertNull(link.configMismatchWarning());
        } finally {
            server.stop();
        }
    }

    @Test
    void busyBrokerWithMismatchedPortIsKeptAndSurfacesConfigMismatchWarning() throws Exception {
        AtomicInteger shutdownCalls = new AtomicInteger();
        EmbeddedHttpServer server = new EmbeddedHttpServer();
        server.addServlet(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
                req.getInputStream().readAllBytes();
                String ts = req.getHeader(BrokerInternalAuth.TIMESTAMP_HEADER);
                String nonce = req.getHeader(BrokerInternalAuth.NONCE_HEADER);
                String fullPath = "/internal" + (req.getPathInfo() == null ? "" : req.getPathInfo());
                int status = 200;
                String body = "{\"service\":\"protege-mcp-broker\",\"version\":\""
                        + io.github.hakjuoh.protege_mcp.server.McpServerManager.SERVER_VERSION
                        + "\",\"port\":8123,\"bind_address\":\"127.0.0.1\",\"shutdown_eligible\":false}";
                if ("/shutdown".equals(req.getPathInfo())) {
                    shutdownCalls.incrementAndGet();
                }
                byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                resp.setStatus(status);
                resp.setContentType("application/json");
                resp.setHeader(BrokerInternalAuth.BROKER_PROOF_HEADER,
                        BrokerInternalAuth.signResponse("secret", status, req.getMethod(),
                                fullPath, ts, nonce, bytes));
                resp.getOutputStream().write(bytes);
            }
        }, "/internal/*", false);
        int port = server.start(0);
        try {
            BrokerClient candidate = new BrokerClient("http://127.0.0.1:" + port, "secret");
            BrokerLink link = new BrokerLink(new BrokerHome(temporary.resolve("busy-mismatch-home")));

            BrokerClient retained = link.maybeRetireForUpgrade(candidate, true, 9000, "127.0.0.1");
            assertSame(candidate, retained, "busy broker must not be shut down out from under peers");
            assertEquals(0, shutdownCalls.get());
            org.junit.jupiter.api.Assertions.assertNotNull(link.configMismatchWarning());
            org.junit.jupiter.api.Assertions.assertTrue(
                    link.configMismatchWarning().contains("8123")
                            && link.configMismatchWarning().contains("9000"),
                    "warning should name old and new endpoints: " + link.configMismatchWarning());
        } finally {
            server.stop();
        }
    }
}
