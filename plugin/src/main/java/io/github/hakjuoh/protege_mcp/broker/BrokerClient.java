package io.github.hakjuoh.protege_mcp.broker;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * HTTP client for the broker's {@code /internal} control plane, used by Protege instances to
 * register/heartbeat/unregister and by a booting broker to detect a live sibling. All calls carry
 * the directory secret; all timeouts are short - the broker is on the loopback, so anything slower
 * than a couple of seconds means it is gone and the caller should re-discover/re-spawn.
 */
public final class BrokerClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final String baseUrl;
    private final String dirSecret;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(TIMEOUT)
            .build();

    public BrokerClient(String baseUrl, String dirSecret) {
        this.baseUrl = baseUrl;
        this.dirSecret = dirSecret;
    }

    public String baseUrl() {
        return baseUrl;
    }

    /** Stateless liveness probe used by discovery (also from a booting sibling broker). */
    public static boolean probe(BrokerState state, String dirSecret) {
        return new BrokerClient(state.baseUrl(), dirSecret).probe();
    }

    /**
     * Detect a legacy pre-0.8.2 broker without ever transmitting the raw directory secret: a
     * pre-0.8.2 broker rejects our HMAC-signed {@code /internal/info} probe with HTTP 403 and no
     * {@code X-Protege-Mcp-Broker-Proof} response header.
     */
    static boolean looksLikeLegacyBroker(BrokerState state, String dirSecret) {
        return new BrokerClient(state.baseUrl(), dirSecret).probeLooksLikeLegacy();
    }

    boolean probeLooksLikeLegacy() {
        try {
            HttpResponse<String> resp = sendRaw("GET", "/internal/info", null, TIMEOUT);
            return resp.statusCode() == 403
                    && resp.headers().firstValue(BrokerInternalAuth.BROKER_PROOF_HEADER).isEmpty();
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    public boolean probe() {
        try {
            HttpResponse<String> resp = send("GET", "/internal/info", null);
            return resp.statusCode() == 200 && resp.body().contains("\"protege-mcp-broker\"");
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    /** The broker's identity/usage document ({@code /internal/info}), for version-skew decisions. */
    public JsonNode info() throws IOException, InterruptedException {
        HttpResponse<String> resp = send("GET", "/internal/info", null);
        if (resp.statusCode() != 200) {
            throw new IOException("broker info failed: HTTP " + resp.statusCode());
        }
        return MAPPER.readTree(resp.body());
    }

    /**
     * @param lingerMs the user's broker idle-linger preference, carried so a running broker adopts
     *     it without a respawn; pass a negative value to leave the broker's linger untouched
     * @return the broker-assigned process id used in every subsequent heartbeat/unregister.
     */
    public String register(long pid, String version, String token, long lingerMs,
            List<InstanceRegistry.Window> windows) throws IOException, InterruptedException {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("pid", pid);
        body.put("version", version);
        body.put("token", token);
        if (lingerMs >= 0) {
            body.put("lingerMs", lingerMs);
        }
        body.set("windows", windowsJson(windows));
        HttpResponse<String> resp = send("POST", "/internal/register", body.toString());
        if (resp.statusCode() != 200) {
            throw new IOException("broker register failed: HTTP " + resp.statusCode());
        }
        JsonNode node = MAPPER.readTree(resp.body());
        String processId = node.path("processId").asText("");
        if (processId.isEmpty()) {
            throw new IOException("broker register returned no processId");
        }
        return processId;
    }

    /** @return false when the broker does not know the process (restarted) - re-register then. */
    public boolean heartbeat(String processId, String token, long lingerMs,
            List<InstanceRegistry.Window> windows) throws IOException, InterruptedException {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("processId", processId);
        body.put("token", token);
        if (lingerMs >= 0) {
            body.put("lingerMs", lingerMs);
        }
        body.set("windows", windowsJson(windows));
        HttpResponse<String> resp = send("POST", "/internal/heartbeat", body.toString());
        if (resp.statusCode() == 404) {
            return false;
        }
        if (resp.statusCode() != 200) {
            throw new IOException("broker heartbeat failed: HTTP " + resp.statusCode());
        }
        return true;
    }

    public void unregister(String processId) throws IOException, InterruptedException {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("processId", processId);
        HttpResponse<String> resp = send("POST", "/internal/unregister", body.toString());
        if (resp.statusCode() != 200) {
            throw new IOException("broker unregister failed: HTTP " + resp.statusCode());
        }
    }

    public void requestShutdown() throws IOException, InterruptedException {
        HttpResponse<String> resp = send("POST", "/internal/shutdown", "{}");
        if (resp.statusCode() != 200) {
            throw new IOException("broker shutdown refused: HTTP " + resp.statusCode());
        }
    }

    private static ArrayNode windowsJson(List<InstanceRegistry.Window> windows) {
        ArrayNode arr = MAPPER.createArrayNode();
        for (InstanceRegistry.Window w : windows) {
            ObjectNode node = arr.addObject();
            node.put("id", w.id);
            node.put("port", w.port);
            node.put("secret", w.secret);
            node.put("title", w.title);
            node.put("focusedAt", w.focusedAt);
            node.put("registeredAt", w.registeredAt);
        }
        return arr;
    }

    private HttpResponse<String> send(String method, String path, String body)
            throws IOException, InterruptedException {
        return send(method, path, body, TIMEOUT);
    }

    private HttpResponse<String> send(String method, String path, String body, Duration timeout)
            throws IOException, InterruptedException {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String nonce = BrokerInternalAuth.newNonce();
        HttpResponse<String> resp = sendSigned(method, path, body, timeout, timestamp, nonce);
        byte[] respBytes = resp.body() == null
                ? new byte[0]
                : resp.body().getBytes(StandardCharsets.UTF_8);
        String expectedProof = BrokerInternalAuth.signResponse(
                dirSecret, resp.statusCode(), method, path, timestamp, nonce, respBytes);
        String presentedProof = resp.headers()
                .firstValue(BrokerInternalAuth.BROKER_PROOF_HEADER)
                .orElse(null);
        if (!BrokerInternalAuth.verify(expectedProof, presentedProof)) {
            throw new IOException("broker response failed mutual authentication proof");
        }
        return resp;
    }

    private HttpResponse<String> sendRaw(String method, String path, String body, Duration timeout)
            throws IOException, InterruptedException {
        return sendSigned(method, path, body, timeout,
                String.valueOf(System.currentTimeMillis()), BrokerInternalAuth.newNonce());
    }

    private HttpResponse<String> sendSigned(String method, String path, String body,
            Duration timeout, String timestamp, String nonce)
            throws IOException, InterruptedException {
        boolean encrypt = body != null
                && ("/internal/register".equals(path) || "/internal/heartbeat".equals(path));
        byte[] wireBody = body == null
                ? new byte[0]
                : (encrypt
                        ? BrokerInternalAuth.encryptBody(dirSecret, method, path, timestamp, nonce, body)
                        : body.getBytes(StandardCharsets.UTF_8));
        String authTag = BrokerInternalAuth.signRequest(
                dirSecret, method, path, timestamp, nonce, wireBody);

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .header(BrokerInternalAuth.TIMESTAMP_HEADER, timestamp)
                .header(BrokerInternalAuth.NONCE_HEADER, nonce)
                .header(BrokerInternalAuth.AUTH_HEADER, authTag);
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
}
