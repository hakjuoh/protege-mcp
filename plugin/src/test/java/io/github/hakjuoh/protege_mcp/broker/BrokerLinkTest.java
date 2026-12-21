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
}
