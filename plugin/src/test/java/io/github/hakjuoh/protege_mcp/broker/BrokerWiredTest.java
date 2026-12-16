package io.github.hakjuoh.protege_mcp.broker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.server.EmbeddedHttpServer;

/**
 * End-to-end broker behavior over real sockets: a {@link BrokerServer} on an ephemeral port fronting
 * fake per-window backends (plain servlets standing in for the plugin's window servers). Covers the
 * auth gate, default + explicit + session-pinned routing, the forwarded broker secret, live SSE
 * pass-through, the {@code /internal} control plane, and the reference-count shutdown.
 */
class BrokerWiredTest {

    @TempDir
    java.nio.file.Path tmp;

    private BrokerHome home;
    private String dirSecret;
    private BrokerServer broker;
    private int brokerPort;
    private final CountDownLatch shutdownRequested = new CountDownLatch(1);
    private final List<EmbeddedHttpServer> backends = new java.util.ArrayList<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    private static final String STATIC_TOKEN = "static-tok-abc";

    /** Backend fake: records the forwarded broker secret, echoes its name, emits a session id. */
    private static final class FakeBackend extends HttpServlet {
        final String name;
        final Map<String, String> lastHeaders = new ConcurrentHashMap<>();
        final CountDownLatch sseGate = new CountDownLatch(1);

        FakeBackend(String name) {
            this.name = name;
        }

        @Override
        protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            record(req);
            String forcedStatus = req.getParameter("status");
            if (forcedStatus != null) {
                resp.setStatus(Integer.parseInt(forcedStatus));
                resp.getWriter().write("forced status " + forcedStatus);
                return;
            }
            if ("sse".equals(req.getParameter("mode"))) {
                resp.setStatus(200);
                resp.setContentType("text/event-stream");
                var out = resp.getOutputStream();
                out.write("data: first-from-".concat(name).concat("\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                try {
                    sseGate.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                out.write("data: second-from-".concat(name).concat("\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                return;
            }
            resp.setStatus(200);
            resp.setContentType("application/json");
            resp.setHeader("Mcp-Session-Id", "session-of-" + name);
            resp.getWriter().write("{\"served_by\":\"" + name + "\"}");
        }

        private void record(HttpServletRequest req) {
            var names = req.getHeaderNames();
            while (names.hasMoreElements()) {
                String h = names.nextElement();
                lastHeaders.put(h.toLowerCase(java.util.Locale.ROOT), req.getHeader(h));
            }
        }
    }

    @BeforeEach
    void startBroker() throws Exception {
        home = new BrokerHome(tmp.resolve("home"));
        dirSecret = home.ensureDirSecret();
        broker = new BrokerServer(home, dirSecret, "test", shutdownRequested::countDown,
                8_000, 300, 60_000); // short linger so the refcount exit is observable
        brokerPort = broker.start(0);
    }

    @AfterEach
    void stopEverything() {
        broker.stop();
        for (EmbeddedHttpServer b : backends) {
            b.stop();
        }
    }

    private FakeBackend startBackend(String name) throws Exception {
        FakeBackend servlet = new FakeBackend(name);
        EmbeddedHttpServer server = new EmbeddedHttpServer();
        server.addServlet(servlet, "/mcp/*", true);
        int port = server.start(0);
        backends.add(server);
        servlet.lastHeaders.put("_port", String.valueOf(port));
        return servlet;
    }

    private BrokerClient client() {
        return new BrokerClient("http://127.0.0.1:" + brokerPort, dirSecret);
    }

    private static InstanceRegistry.Window reg(FakeBackend b, String windowId, long focusedAt) {
        int port = Integer.parseInt(b.lastHeaders.get("_port"));
        return new InstanceRegistry.Window(windowId, port, "win-secret-" + windowId,
                "win " + windowId, focusedAt, focusedAt);
    }

    private HttpResponse<String> call(String method, String path, String bearer) throws Exception {
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + brokerPort + path))
                .timeout(Duration.ofSeconds(5));
        if (bearer != null) {
            rb.header("Authorization", "Bearer " + bearer);
        }
        rb.method(method, "POST".equals(method)
                ? HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\"}")
                : HttpRequest.BodyPublishers.noBody());
        return http.send(rb.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void awaitCount(java.util.concurrent.atomic.AtomicInteger counter, int minimum)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (counter.get() < minimum && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        assertTrue(counter.get() >= minimum,
                () -> "expected at least " + minimum + " backend fences, got " + counter.get());
    }

    // ---- auth ------------------------------------------------------------------------------------

    @Test
    void loopbackAllowsUnauthenticatedMcpAndStillRejectsInvalidTokens() throws Exception {
        FakeBackend backend = startBackend("loopback-auth");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(backend, "w-auth", 1)));

        HttpResponse<String> unauth = call("POST", "/mcp", null);
        assertEquals(200, unauth.statusCode(),
                "loopback single-user default must allow requests without a bearer token");
        AuthenticatedPrincipal local = AuthenticatedPrincipal.decode(
                backend.lastHeaders.get(AuthenticatedPrincipal.BROKER_HEADER.toLowerCase()));
        assertEquals("local-loopback-admin", local.clientId());

        // Presenting an invalid bearer token is still rejected even when loopback auth is optional.
        assertEquals(401, call("POST", "/mcp", "wrong-token").statusCode());
        assertEquals(200, call("POST", "/mcp", STATIC_TOKEN).statusCode());

        // OAuth endpoints are not mounted.
        assertEquals(404, call("GET", "/.well-known/oauth-authorization-server", null).statusCode());
        int regStatus = call("POST", "/oauth/register", null).statusCode();
        assertTrue(regStatus == 404 || regStatus == 405, "expected 404 or 405, got " + regStatus);
    }

    @Test
    void nonLoopbackBindRequiresTheStaticBearerToken() throws Exception {
        broker.stop();
        broker = new BrokerServer(home, dirSecret, "test", shutdownRequested::countDown,
                8_000, 300, 60_000);
        brokerPort = broker.start("0.0.0.0", 0);
        FakeBackend backend = startBackend("exposed-auth");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(backend, "w-auth", 1)));

        HttpResponse<String> denied = call("POST", "/mcp", null);
        assertEquals(401, denied.statusCode());
        String challenge = denied.headers().firstValue("WWW-Authenticate").orElse("");
        assertTrue(challenge.contains("Bearer") && !challenge.contains("resource_metadata"),
                "401 challenge must be plain Bearer without OAuth metadata: " + challenge);
        assertEquals(200, call("POST", "/mcp", STATIC_TOKEN).statusCode());
    }

    @Test
    void brokerRejectsCrossOriginBrowserRequestsOnLoopback() throws Exception {
        FakeBackend backend = startBackend("origin-guard");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(backend, "w-origin", 1)));

        HttpResponse<String> crossOrigin = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/mcp"))
                .header("Origin", "https://evil.example")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, crossOrigin.statusCode());
        assertTrue(crossOrigin.body().contains("forbidden_origin"));
    }

    private HttpResponse<String> sendInternal(String method, String path, String body)
            throws Exception {
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = BrokerInternalAuth.newNonce();
        boolean encrypt = body != null
                && ("/internal/register".equals(path) || "/internal/heartbeat".equals(path));
        byte[] wireBody = body == null
                ? new byte[0]
                : (encrypt
                        ? BrokerInternalAuth.encryptBody(dirSecret, method, path, ts, nonce, body)
                        : body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String auth = BrokerInternalAuth.signRequest(dirSecret, method, path, ts, nonce, wireBody);
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + path))
                .timeout(Duration.ofSeconds(5))
                .header(BrokerInternalAuth.TIMESTAMP_HEADER, ts)
                .header(BrokerInternalAuth.NONCE_HEADER, nonce)
                .header(BrokerInternalAuth.AUTH_HEADER, auth);
        if (encrypt) {
            builder.header(BrokerInternalAuth.ENCRYPTION_HEADER, BrokerInternalAuth.ENCRYPTION_SCHEME);
        }
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofByteArray(wireBody));
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void internalApiRequiresTheDirectorySecret() throws Exception {
        HttpResponse<String> bare = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/internal/info"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, bare.statusCode(), "no directory secret, no control plane");

        HttpResponse<String> legacy = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/internal/info"))
                .header(InternalApiServlet.SECRET_HEADER, dirSecret)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, legacy.statusCode(),
                "legacy raw X-Protege-Mcp-Internal header must be rejected");

        assertTrue(client().probe(), "with mutual HMAC auth the info probe answers");
    }

    @Test
    void internalApiRejectsReplayedAndStaleRequests() throws Exception {
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = BrokerInternalAuth.newNonce();
        String auth = BrokerInternalAuth.signRequest(
                dirSecret, "GET", "/internal/info", ts, nonce, new byte[0]);
        HttpRequest req = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/internal/info"))
                .header(BrokerInternalAuth.TIMESTAMP_HEADER, ts)
                .header(BrokerInternalAuth.NONCE_HEADER, nonce)
                .header(BrokerInternalAuth.AUTH_HEADER, auth)
                .GET().build();
        assertEquals(200, http.send(req, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(403, http.send(req, HttpResponse.BodyHandlers.ofString()).statusCode(),
                "replayed nonce must be rejected");

        String staleTs = String.valueOf(System.currentTimeMillis() - 120_000L);
        String staleNonce = BrokerInternalAuth.newNonce();
        String staleAuth = BrokerInternalAuth.signRequest(
                dirSecret, "GET", "/internal/info", staleTs, staleNonce, new byte[0]);
        HttpResponse<String> staleResp = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/internal/info"))
                .header(BrokerInternalAuth.TIMESTAMP_HEADER, staleTs)
                .header(BrokerInternalAuth.NONCE_HEADER, staleNonce)
                .header(BrokerInternalAuth.AUTH_HEADER, staleAuth)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, staleResp.statusCode(), "stale timestamp must be rejected");
    }

    @Test
    void findLiveBrokerSkipsProbingDeadPid() throws Exception {
        java.nio.file.Path homeDir = java.nio.file.Files.createTempDirectory("broker-dead-pid");
        try {
            BrokerHome testHome = new BrokerHome(homeDir);
            testHome.writeState(new BrokerState(999_999_999L, "127.0.0.1", brokerPort, "0.8.2",
                    System.currentTimeMillis()));
            assertTrue(BrokerMain.findLiveBroker(testHome, dirSecret).isEmpty(),
                    "dead PID in broker.json must short-circuit without probing");
        } finally {
            try (var walk = java.nio.file.Files.walk(homeDir)) {
                walk.sorted(java.util.Comparator.reverseOrder())
                        .forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    void registrationWithoutAnOsPidIsRejectedWithAReason() throws Exception {
        HttpResponse<String> resp = sendInternal("POST", "/internal/register",
                "{\"pid\":0,\"version\":\"t\",\"token\":\"" + STATIC_TOKEN + "\",\"windows\":[]}");

        assertEquals(400, resp.statusCode(),
                "a registration the registry would refuse must not surface as a server error");
        assertTrue(resp.body().contains("invalid_pid"), resp.body());
    }

    @Test
    void registrationThatWouldLoseAWindowIsRejectedInsteadOfTruncated() throws Exception {
        // Silently keeping part of the payload would leave the dropped endpoint unroutable and, worse,
        // outside every revocation fanout - so a revocation would answer "revoked" while that window kept
        // serving the credential. Both shapes that could cause it are answered as bad requests instead.
        String duplicate = "{\"pid\":" + ProcessHandle.current().pid() + ",\"version\":\"t\",\"token\":\""
                + STATIC_TOKEN + "\",\"windows\":["
                + "{\"id\":\"dup\",\"port\":5001,\"secret\":\"a\"},"
                + "{\"id\":\"dup\",\"port\":5002,\"secret\":\"b\"}]}";
        StringBuilder overBound = new StringBuilder("{\"pid\":" + ProcessHandle.current().pid()
                + ",\"version\":\"t\",\"token\":\"" + STATIC_TOKEN + "\",\"windows\":[");
        for (int index = 0; index <= InstanceRegistry.MAX_WINDOWS_PER_PROCESS; index++) {
            overBound.append(index == 0 ? "" : ",")
                    .append("{\"id\":\"w-").append(index).append("\",\"port\":").append(6_000 + index)
                    .append(",\"secret\":\"s\"}");
        }
        overBound.append("]}");

        for (String body : List.of(duplicate, overBound.toString())) {
            HttpResponse<String> resp = sendInternal("POST", "/internal/register", body);

            assertEquals(400, resp.statusCode(), resp.body());
            assertTrue(resp.body().contains("invalid_windows"), resp.body());
        }
        HttpResponse<String> info = sendInternal("GET", "/internal/info", null);
        assertTrue(info.body().contains("\"windows\":0"),
                "no partial registration may survive a refused payload: " + info.body());
    }

    @Test
    void aWindowNoRequestCanBeAddressedToIsRefusedWithItsWholePayload() throws Exception {
        // A port no URL can name and a secret no HTTP header can carry name endpoints the broker could
        // neither route to nor fence. Holding the rest of the payload without them is what cannot be
        // done: this list is the whole window set of a process, so the windows kept would be taken as
        // the current set and the entry's own siblings retired with it - a bad entry unregistering a
        // window that is still serving. It is refused entire, before any state is touched, so the
        // process keeps the set it last reported and is told which payload the broker would not hold.
        String body = "{\"pid\":" + ProcessHandle.current().pid() + ",\"version\":\"t\",\"token\":\""
                + STATIC_TOKEN + "\",\"windows\":["
                + "{\"id\":\"addressable\",\"port\":5001,\"secret\":\"s\"},"
                + "{\"id\":\"newline-secret\",\"port\":5002,\"secret\":\"a\\nb\"},"
                + "{\"id\":\"impossible-port\",\"port\":99999,\"secret\":\"s\"}]}";

        HttpResponse<String> resp = sendInternal("POST", "/internal/register", body);

        assertEquals(400, resp.statusCode(), resp.body());
        assertTrue(resp.body().contains("invalid_windows"), resp.body());
        HttpResponse<String> info = sendInternal("GET", "/internal/info", null);
        assertTrue(info.body().contains("\"windows\":0"),
                "no part of a refused payload may be held: " + info.body());
    }

    @Test
    void aHeartbeatCarryingAnUnaddressableWindowLeavesTheReportedSetStanding() throws Exception {
        // The same refusal on the payload that replaces a window set, where holding the part that parsed
        // would be a live window's registration being retired by a sibling entry the broker cannot use.
        FakeBackend serving = startBackend("serving");
        String processId = client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(serving, "w-live", 100)));

        HttpResponse<String> resp = sendInternal("POST", "/internal/heartbeat",
                "{\"processId\":\"" + processId
                        + "\",\"token\":\"" + STATIC_TOKEN + "\",\"windows\":["
                        + "{\"id\":\"w-live\",\"port\":" + serving.lastHeaders.get("_port")
                        + ",\"secret\":\"win-secret-w-live\"},"
                        + "{\"id\":\"w-bad\",\"port\":5002,\"secret\":\"a b\"}]}");

        assertEquals(400, resp.statusCode(), resp.body());
        assertTrue(resp.body().contains("invalid_windows"), resp.body());
        HttpResponse<String> info = sendInternal("GET", "/internal/info", null);
        assertTrue(info.body().contains("\"windows\":1"),
                "the window set that was reported successfully must stand: " + info.body());
    }

    @Test
    void aPayloadThatNamesNoWindowListAtAllIsRefusedRatherThanReadAsNone() throws Exception {
        // An empty list is a process reporting no windows, which the broker holds as its set. A payload
        // with no list - or a "windows" that is not one - reports nothing about the set, and reading it as
        // an empty one would retire every window the process still has serving. That is the same silent
        // unregistration a single unusable entry is refused for, so it is refused the same way.
        FakeBackend serving = startBackend("serving");
        String processId = client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(serving, "w-live", 100)));

        for (String windows : List.of("", ",\"windows\":\"all\"", ",\"windows\":{}",
                ",\"windows\":7", ",\"windows\":null")) {
            HttpResponse<String> resp = sendInternal("POST", "/internal/heartbeat",
                    "{\"processId\":\"" + processId
                            + "\",\"token\":\"" + STATIC_TOKEN + "\"" + windows + "}");

            assertEquals(400, resp.statusCode(), windows + " -> " + resp.body());
            assertTrue(resp.body().contains("invalid_windows"), windows + " -> " + resp.body());
            HttpResponse<String> info = sendInternal("GET", "/internal/info", null);
            assertTrue(info.body().contains("\"windows\":1"),
                    "the live window must still be registered after " + windows + ": " + info.body());
        }

        // The list the broker does hold: an explicit empty one retires the set, because that is a process
        // saying it has no windows open rather than saying nothing.
        HttpResponse<String> emptied = sendInternal("POST", "/internal/heartbeat",
                "{\"processId\":\"" + processId
                        + "\",\"token\":\"" + STATIC_TOKEN + "\",\"windows\":[]}");

        assertEquals(200, emptied.statusCode(), emptied.body());
        HttpResponse<String> after = sendInternal("GET", "/internal/info", null);
        assertTrue(after.body().contains("\"windows\":0"),
                "an explicit empty set is a set: " + after.body());
    }

    // ---- routing ---------------------------------------------------------------------------------

    @Test
    void bearerRequestRoutesToMostRecentlyFocusedWindowAndCarriesItsSecret() throws Exception {
        FakeBackend older = startBackend("older");
        FakeBackend focused = startBackend("focused");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(older, "w-old", 100), reg(focused, "w-foc", 900)));

        HttpResponse<String> resp = call("POST", "/mcp", STATIC_TOKEN);
        assertEquals(200, resp.statusCode());
        assertTrue(resp.body().contains("focused"), "default routing = most recently focused window");
        assertEquals("win-secret-w-foc", focused.lastHeaders.get("x-protege-mcp-broker"),
                "the proxy must authenticate to the backend with that window's broker secret");
        AuthenticatedPrincipal forwarded = AuthenticatedPrincipal.decode(
                focused.lastHeaders.get(AuthenticatedPrincipal.BROKER_HEADER.toLowerCase()));
        assertEquals("static-local-admin", forwarded.clientId(),
                "the broker must attach its own verified principal envelope");
        assertEquals("session-of-focused", resp.headers().firstValue("Mcp-Session-Id").orElse(null),
                "the backend's session id must pass through to the client");
    }

    @Test
    void clientCannotSmuggleBrokerTrustHeadersToTheWindow() throws Exception {
        FakeBackend backend = startBackend("header-guard");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(backend, "w-guard", 1)));
        String forged = new AuthenticatedPrincipal(1, "assistant:claude",
                "attacker", "Forged admin", AuthenticatedPrincipal.staticAdmin().capabilities(),
                "forged-grant").encode();

        HttpResponse<String> response = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/mcp"))
                .header("Authorization", "Bearer " + STATIC_TOKEN)
                .header(AuthenticatedPrincipal.BROKER_HEADER, forged)
                .header(InternalApiServlet.SECRET_HEADER, "forged-directory-secret")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build(), HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        AuthenticatedPrincipal forwarded = AuthenticatedPrincipal.decode(
                backend.lastHeaders.get(AuthenticatedPrincipal.BROKER_HEADER.toLowerCase()));
        assertEquals("static-local-admin", forwarded.clientId(),
                "the broker must replace, not forward, a client-supplied principal");
        assertFalse(backend.lastHeaders.containsKey(
                InternalApiServlet.SECRET_HEADER.toLowerCase(java.util.Locale.ROOT)));
        assertFalse(backend.lastHeaders.containsKey("authorization"),
                "the client bearer token must not be forwarded to the backend: " + backend.lastHeaders);
    }

    @Test
    void sessionStaysPinnedToItsWindowEvenWhenFocusMoves() throws Exception {
        FakeBackend first = startBackend("first");
        BrokerClient c = client();
        String processId = c.register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(first, "w1", 100)));

        HttpResponse<String> init = call("POST", "/mcp", STATIC_TOKEN);
        assertTrue(init.body().contains("first"));

        // A newer window appears and takes the default slot...
        FakeBackend second = startBackend("second");
        c.heartbeat(processId, STATIC_TOKEN, -1, List.of(reg(first, "w1", 100), reg(second, "w2", 999)));

        // ...but the established session keeps hitting the window that owns its state.
        HttpRequest pinned = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + brokerPort + "/mcp"))
                .header("Authorization", "Bearer " + STATIC_TOKEN)
                .header("Mcp-Session-Id", "session-of-first")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        HttpResponse<String> resp = http.send(pinned, HttpResponse.BodyHandlers.ofString());
        assertTrue(resp.body().contains("first"), "session-pinned routing must beat the focus default");

        // A fresh (no-session) request goes to the new default.
        assertTrue(call("POST", "/mcp", STATIC_TOKEN).body().contains("second"));
    }

    @Test
    void failedDeleteKeepsSessionPinnedForRetry() throws Exception {
        FakeBackend backend = startBackend("first");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(backend, "w1", 100)));
        call("POST", "/mcp", STATIC_TOKEN); // pins session-of-first

        HttpResponse<String> failed = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/mcp?status=500"))
                .header("Authorization", "Bearer " + STATIC_TOKEN)
                .header("Mcp-Session-Id", "session-of-first")
                .DELETE().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(500, failed.statusCode());

        HttpResponse<String> retry = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/mcp"))
                .header("Authorization", "Bearer " + STATIC_TOKEN)
                .header("Mcp-Session-Id", "session-of-first")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, retry.statusCode());
        assertTrue(retry.body().contains("first"), "the failed DELETE remains retryable");
    }

    @Test
    void successfulDeleteUnpinsTheSession() throws Exception {
        FakeBackend backend = startBackend("first");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(backend, "w1", 100)));
        call("POST", "/mcp", STATIC_TOKEN); // pins session-of-first

        HttpResponse<String> deleted = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/mcp"))
                .header("Authorization", "Bearer " + STATIC_TOKEN)
                .header("Mcp-Session-Id", "session-of-first")
                .DELETE().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, deleted.statusCode());

        HttpResponse<String> retry = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/mcp"))
                .header("Authorization", "Bearer " + STATIC_TOKEN)
                .header("Mcp-Session-Id", "session-of-first")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(404, retry.statusCode(), "a successful session close removes the pin");
    }

    @Test
    void explicitInstancePathTargetsThatWindow() throws Exception {
        FakeBackend a = startBackend("aa");
        FakeBackend b = startBackend("bb");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(a, "w-a", 900), reg(b, "w-b", 100)));

        HttpResponse<String> resp = call("POST", "/instances/w-b/mcp", STATIC_TOKEN);
        assertEquals(200, resp.statusCode());
        assertTrue(resp.body().contains("bb"), "explicit path must override the focus default");

        assertEquals(404, call("POST", "/instances/no-such/mcp", STATIC_TOKEN).statusCode());
    }

    @Test
    void proxyRejectsNonMcpInstancePathsAndTraversal() throws Exception {
        FakeBackend a = startBackend("aa");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1, List.of(reg(a, "w-a", 1)));

        String[] forbiddenPaths = {
                "/instances/w-a/broker-control/revoke-client",
                "/instances/w-a/broker-control/revoke-grant",
                "/instances/w-a/oauth/register",
                "/instances/w-a/.well-known/oauth-authorization-server",
                "/instances/w-a/mcp/../broker-control/revoke-client",
                "/instances/w-a/mcp/%2e%2e/broker-control/revoke-client",
                "/instances/w-a/mcp;foo=bar"
        };
        for (String path : forbiddenPaths) {
            a.lastHeaders.clear();
            HttpResponse<String> resp = call("POST", path, STATIC_TOKEN);
            assertTrue(resp.statusCode() == 400 || resp.statusCode() == 404,
                    "expected 400 or 404 for " + path + " but got " + resp.statusCode());
            assertTrue(a.lastHeaders.isEmpty(),
                    "proxy must never forward " + path + " to backend");
        }
        HttpResponse<String> getWellKnown = call("GET", "/instances/w-a/.well-known/oauth-authorization-server",
                STATIC_TOKEN);
        assertTrue(getWellKnown.statusCode() == 400 || getWellKnown.statusCode() == 404,
                "expected 400 or 404 for GET .well-known via /instances");
        assertTrue(a.lastHeaders.isEmpty(),
                "proxy must never forward .well-known to backend");
    }

    @Test
    void explicitInstancePathEnforcesSessionOwnership() throws Exception {
        FakeBackend a = startBackend("aa");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1, List.of(reg(a, "w-a", 1)));
        // A session pinned to a DIFFERENT authenticated client/grant.
        broker.registry().pinSession("foreign-session", "w-a",
                new AuthenticatedPrincipal(1, "assistant:claude", "other-client", "Other",
                        AuthenticatedPrincipal.staticAdmin().capabilities(), "grant-z"));

        HttpResponse<String> resp = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/instances/w-a/mcp"))
                .header("Authorization", "Bearer " + STATIC_TOKEN)
                .header("Mcp-Session-Id", "foreign-session")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build(), HttpResponse.BodyHandlers.ofString());

        assertEquals(403, resp.statusCode(),
                "the explicit /instances route must reject another client's session id");
        assertTrue(resp.body().contains("session_principal_mismatch"),
                "the rejection must be the session-ownership guard, not a routing error");
    }

    @Test
    void explicitInstancePathRejectsAnUnpinnedSession() throws Exception {
        FakeBackend a = startBackend("aa");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1, List.of(reg(a, "w-a", 1)));

        HttpResponse<String> resp = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/instances/w-a/mcp"))
                .header("Authorization", "Bearer " + STATIC_TOKEN)
                .header("Mcp-Session-Id", "terminated-or-evicted-session")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build(), HttpResponse.BodyHandlers.ofString());

        assertEquals(404, resp.statusCode(),
                "an explicit route must not resurrect a session whose ownership pin is gone");
        assertTrue(resp.body().contains("session_window_closed"));
        assertFalse(a.lastHeaders.containsKey("mcp-session-id"),
                "the unowned session id must never reach the backend");
    }

    @Test
    void instancesListingOnNonLoopbackBindRequiresTheBearerToken() throws Exception {
        broker.stop();
        broker = new BrokerServer(home, dirSecret, "test", shutdownRequested::countDown,
                8_000, 300, 60_000);
        brokerPort = broker.start("0.0.0.0", 0);
        FakeBackend a = startBackend("aa");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1,
                List.of(reg(a, "w-a", 1)));

        assertEquals(401, call("GET", "/instances", null).statusCode());
        HttpResponse<String> resp = call("GET", "/instances", STATIC_TOKEN);
        assertEquals(200, resp.statusCode());
        assertTrue(resp.body().contains("\"/instances/w-a/mcp\""));
        assertTrue(resp.body().contains("\"default_mcp_path\":\"/mcp\""));
    }

    @Test
    void noRegisteredWindowsIs503ForAnAuthenticatedClient() throws Exception {
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1, List.of());
        HttpResponse<String> resp = call("POST", "/mcp", STATIC_TOKEN);
        assertEquals(503, resp.statusCode());
        assertTrue(resp.body().contains("no_instances"));
    }

    // ---- streaming --------------------------------------------------------------------------------

    @Test
    void sseEventsPassThroughTheProxyLive() throws Exception {
        FakeBackend sse = startBackend("sse");
        client().register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1, List.of(reg(sse, "w-sse", 1)));

        HttpRequest req = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + brokerPort + "/mcp?mode=sse"))
                .header("Authorization", "Bearer " + STATIC_TOKEN)
                .GET().build();
        HttpResponse<InputStream> resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, resp.statusCode());

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
            // The FIRST event must arrive while the backend is still holding the stream open - that
            // is the proof the proxy flushes per chunk instead of buffering the response.
            AtomicReference<String> firstLine = new AtomicReference<>();
            Thread readerThread = new Thread(() -> {
                try {
                    firstLine.set(reader.readLine());
                } catch (IOException ignored) {
                }
            });
            readerThread.start();
            readerThread.join(3_000);
            assertEquals("data: first-from-sse", firstLine.get(),
                    "the first SSE event must stream through before the backend finishes");

            sse.sseGate.countDown();
            reader.readLine(); // blank line after the first event
            assertEquals("data: second-from-sse", reader.readLine());
        }
    }

    // ---- lifecycle ---------------------------------------------------------------------------------

    @Test
    void brokerAsksToExitOnceTheLastInstanceUnregisters() throws Exception {
        BrokerClient c = client();
        String processId = c.register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1, List.of());
        c.unregister(processId);
        broker.registry().reap(8_000, pid -> false);
        assertTrue(shutdownRequested.await(5, TimeUnit.SECONDS),
                "refcount 0 past the linger must trigger the broker's self-shutdown");
    }

    @Test
    void internalShutdownIsHonoured() throws Exception {
        client().requestShutdown();
        assertTrue(shutdownRequested.await(5, TimeUnit.SECONDS));
    }

    @Test
    void versionTakeoverShutdownRefusesALiveQuarantinedProcess() throws Exception {
        BrokerClient brokerClient = client();
        String processId = brokerClient.register(ProcessHandle.current().pid(), "old", STATIC_TOKEN,
                -1, List.of());
        brokerClient.unregister(processId);

        com.fasterxml.jackson.databind.JsonNode info = brokerClient.info();
        assertEquals(0, info.path("processes").asInt());
        assertEquals(1, info.path("retained_processes").asInt());
        assertFalse(info.path("shutdown_eligible").asBoolean(true));
        assertThrows(IOException.class, brokerClient::requestShutdown);
        assertFalse(shutdownRequested.await(500, TimeUnit.MILLISECONDS));

        broker.registry().reap(8_000, pid -> false);
        brokerClient.requestShutdown();
        assertTrue(shutdownRequested.await(5, TimeUnit.SECONDS));
    }

    @Test
    void reportedLingerReachesTheRegistryAndZeroMeansPromptExit() throws Exception {
        BrokerClient c = client();
        String processId = c.register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, 45_000,
                List.of());
        assertEquals(45_000, broker.registry().effectiveLingerMs(300),
                "register must deliver the user's linger preference to the broker");
        // Discriminating step: unregister under the 45 s override. The broker's own default here
        // is 300 ms, so if maintain() ignored the reported linger it would ask to exit within a
        // couple of ticks - staying alive proves the override is what the exit decision uses.
        c.unregister(processId);
        assertFalse(shutdownRequested.await(2_500, TimeUnit.MILLISECONDS),
                "with a reported 45 s linger the broker must outlive its 300 ms default");
        processId = c.register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, 45_000, List.of());
        c.heartbeat(processId, STATIC_TOKEN, 0, List.of());
        assertEquals(0, broker.registry().effectiveLingerMs(300),
                "a heartbeat must update a changed preference on the running broker");
        c.unregister(processId);
        broker.registry().reap(8_000, pid -> false);
        assertTrue(shutdownRequested.await(5, TimeUnit.SECONDS),
                "linger 0: the broker must ask to exit on the first maintenance tick after emptying");
    }

    @Test
    void oldPayloadWithoutLingerLeavesTheBrokerDefaultInForce() throws Exception {
        // A pre-linger plugin registers with no "lingerMs" field (the -1 sentinel omits it): the
        // broker must keep whatever linger it already has, not misread the absence as 0.
        BrokerClient c = client();
        String processId = c.register(ProcessHandle.current().pid(), "t", STATIC_TOKEN, -1, List.of());
        c.heartbeat(processId, STATIC_TOKEN, -1, List.of());
        assertEquals(300, broker.registry().effectiveLingerMs(300),
                "an absent lingerMs must leave the spawn-time default untouched");
    }

    @Test
    void stateFileAdvertisesTheLiveBroker() {
        BrokerState state = home.readState().orElseThrow();
        assertEquals(brokerPort, state.port);
        assertEquals(ProcessHandle.current().pid(), state.pid);
        assertNotNull(BrokerMain.findLiveBroker(home, dirSecret).orElse(null),
                "discovery must find this broker through the state file + info probe");
    }

}
