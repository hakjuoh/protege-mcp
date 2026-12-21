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

            BrokerClient retained = link.maybeRetireForUpgrade(candidate, true);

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
}
