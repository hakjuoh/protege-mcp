package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.Test;

class SseHeaderFlushFilterTest {

    @Test
    void asyncGetSseCommitsHeadersImmediately() throws Exception {
        EmbeddedHttpServer server = new EmbeddedHttpServer();
        server.addFilter(new SseHeaderFlushFilter(), "/mcp/*");
        server.addServlet(new HttpServlet() {
            private static final long serialVersionUID = 1L;

            @Override
            protected void doGet(HttpServletRequest req, HttpServletResponse resp) {
                resp.setContentType("text/event-stream");
                resp.setCharacterEncoding("UTF-8");
                resp.setHeader("Cache-Control", "no-cache");
                AsyncContext async = req.startAsync();
                async.setTimeout(0);
            }
        }, "/mcp/*", true);

        int port = server.start(0);
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(2))
                    .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                    .timeout(Duration.ofSeconds(3))
                    .header("Accept", "text/event-stream")
                    .GET()
                    .build();

            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream ignored = response.body()) {
                assertEquals(200, response.statusCode());
                String contentType = response.headers().firstValue("Content-Type").orElse("");
                assertTrue(contentType.contains("text/event-stream"),
                        "expected text/event-stream Content-Type, got: " + contentType);
            }
        } finally {
            server.stop();
        }
    }
}
