package io.github.hakjuoh.protege_mcp.broker;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McpProxyServletSseTest {

    @Test
    void keepaliveSuppressedMidEventAcrossChunksAndAllowedAtEventBoundaries() {
        long interval = TimeUnit.SECONDS.toNanos(10);
        McpProxyServlet.SseKeepaliveState state =
                new McpProxyServlet.SseKeepaliveState(interval, 0L);

        // Before any event, stream is at a boundary: keepalive emits only after idle interval.
        assertFalse(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(5)));
        assertTrue(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(10)));

        // Chunk 1: partial multi-chunk SSE event (no trailing blank line).
        byte[] chunk1 = "data: {\"jsonrpc\":\"2.0\",\"result\":\""
                .getBytes(StandardCharsets.UTF_8);
        state.recordChunk(chunk1, chunk1.length, TimeUnit.SECONDS.toNanos(11));
        assertFalse(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(30)),
                "keepalive must never inject mid-event");

        // Chunk 2: ends with a single newline only (still inside event).
        byte[] chunk2 = "hello\"}\n".getBytes(StandardCharsets.UTF_8);
        state.recordChunk(chunk2, chunk2.length, TimeUnit.SECONDS.toNanos(12));
        assertFalse(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(30)));

        // Chunk 3: second newline completes the SSE event boundary (\n + \n across chunks).
        byte[] chunk3 = "\n".getBytes(StandardCharsets.UTF_8);
        state.recordChunk(chunk3, chunk3.length, TimeUnit.SECONDS.toNanos(13));
        assertFalse(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(20)),
                "keepalive must wait for idle interval after chunk");
        assertTrue(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(23)),
                "keepalive should emit once idle at event boundary");

        // CRLF boundary split across chunks (\r\n + \r\n).
        byte[] crlf1 = "data: ok\r\n".getBytes(StandardCharsets.UTF_8);
        state.recordChunk(crlf1, crlf1.length, TimeUnit.SECONDS.toNanos(24));
        assertFalse(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(40)));
        byte[] crlf2 = "\r\n".getBytes(StandardCharsets.UTF_8);
        state.recordChunk(crlf2, crlf2.length, TimeUnit.SECONDS.toNanos(25));
        assertTrue(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(35)));
    }

    @Test
    void keepaliveSuppressedAfterStreamClosed() {
        long interval = TimeUnit.SECONDS.toNanos(10);
        McpProxyServlet.SseKeepaliveState state =
                new McpProxyServlet.SseKeepaliveState(interval, 0L);
        assertTrue(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(15)));

        state.markClosed();
        assertTrue(state.isClosed());
        assertFalse(state.shouldEmitKeepalive(TimeUnit.SECONDS.toNanos(15)));
    }

    @Test
    void brokerServerHasSingleReusableConsentHttpClient(@TempDir Path temp) throws Exception {
        BrokerServer server = new BrokerServer(
                new BrokerHome(temp), "secret", "0.8.2", () -> { });
        Field f = BrokerServer.class.getDeclaredField("consentHttpClient");
        f.setAccessible(true);
        Object first = f.get(server);
        Object second = f.get(server);
        assertSame(first, second);
    }
}
