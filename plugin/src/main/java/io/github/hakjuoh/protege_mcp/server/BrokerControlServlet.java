package io.github.hakjuoh.protege_mcp.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.function.BiFunction;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.oauth.OAuthServlet;
import io.github.hakjuoh.protege_mcp.tools.PrincipalExecutionGate;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Broker-secret control endpoint that installs a client execution fence in one window backend. */
public final class BrokerControlServlet extends HttpServlet {

    public static final String PATH = "/broker-control";
    public static final String BROKER_SECRET_HEADER = "X-Protege-Mcp-Broker";

    private final Supplier<String> brokerSecret;
    private final PrincipalExecutionGate executions;
    private final ToIntFunction<String> revokeExternalClient;
    private final BiFunction<String, String, Integer> revokeExternalGrant;
    private final OAuthServlet.ConsentApprover consentApprover;
    private final ObjectMapper mapper = new ObjectMapper();

    public BrokerControlServlet(Supplier<String> brokerSecret, PrincipalExecutionGate executions,
            ToIntFunction<String> revokeExternalClient,
            BiFunction<String, String, Integer> revokeExternalGrant) {
        this(brokerSecret, executions, revokeExternalClient, revokeExternalGrant,
                OAuthServlet.DENY_ALL);
    }

    public BrokerControlServlet(Supplier<String> brokerSecret, PrincipalExecutionGate executions,
            ToIntFunction<String> revokeExternalClient,
            BiFunction<String, String, Integer> revokeExternalGrant,
            OAuthServlet.ConsentApprover consentApprover) {
        this.brokerSecret = java.util.Objects.requireNonNull(brokerSecret, "brokerSecret");
        this.executions = java.util.Objects.requireNonNull(executions, "executions");
        this.revokeExternalClient = java.util.Objects.requireNonNull(
                revokeExternalClient, "revokeExternalClient");
        this.revokeExternalGrant = java.util.Objects.requireNonNull(
                revokeExternalGrant, "revokeExternalGrant");
        this.consentApprover = consentApprover == null ? OAuthServlet.DENY_ALL : consentApprover;
    }

    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (!authorized(req)) {
            write(resp, 403, mapper.createObjectNode().put("error", "forbidden"));
            return;
        }
        boolean clientRequest = "/revoke-client".equals(req.getPathInfo());
        boolean grantRequest = "/revoke-grant".equals(req.getPathInfo());
        boolean approveOauthRequest = "/approve-oauth".equals(req.getPathInfo());
        if (!"POST".equals(req.getMethod())
                || !(clientRequest || grantRequest || approveOauthRequest)) {
            write(resp, 404, mapper.createObjectNode().put("error", "not_found"));
            return;
        }
        JsonNode body = mapper.readTree(req.getInputStream());
        if (approveOauthRequest) {
            Set<String> capabilities = new LinkedHashSet<>();
            for (JsonNode cap : body.path("capabilities")) {
                if (cap.isTextual()) {
                    capabilities.add(cap.asText());
                }
            }
            boolean approved = false;
            try {
                approved = consentApprover.approve(new OAuthServlet.ConsentRequest(
                        body.path("client_id").asText(""),
                        body.path("client_name").asText(""),
                        body.path("redirect_uri").asText(""),
                        body.path("scope").asText(null),
                        Set.copyOf(capabilities)));
            } catch (RuntimeException ignored) {
                approved = false;
            }
            write(resp, 200, mapper.createObjectNode().put("approved", approved));
            return;
        }
        String clientId = body.path("client_id").asText("");
        if (clientId.isBlank() || clientId.length() > 512) {
            write(resp, 400, mapper.createObjectNode().put("error", "invalid_client_id"));
            return;
        }
        String grantId = grantRequest ? body.path("grant_id").asText("") : null;
        if (grantRequest && (grantId.isBlank() || grantId.length() > 512)) {
            write(resp, 400, mapper.createObjectNode().put("error", "invalid_grant_id"));
            return;
        }
        PrincipalExecutionGate.Revocation revoked = grantRequest
                ? executions.revokeGrant(clientId, grantId) : executions.revokeClient(clientId);
        int externalEntries = grantRequest
                ? revokeExternalGrant.apply(clientId, grantId)
                : revokeExternalClient.applyAsInt(clientId);
        var result = mapper.createObjectNode();
        result.put("revoked", true);
        result.put("observed_active", revoked.observedActive());
        result.put("wait_ms", revoked.waitMillis());
        result.put("commit_fence_confirmed", true);
        result.put("external_entries_revoked", externalEntries);
        write(resp, 200, result);
    }

    private boolean authorized(HttpServletRequest req) {
        String expected = brokerSecret.get();
        String presented = req.getHeader(BROKER_SECRET_HEADER);
        return expected != null && presented != null && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8));
    }

    private void write(HttpServletResponse resp, int status,
            com.fasterxml.jackson.databind.node.ObjectNode body) throws IOException {
        resp.setStatus(status);
        resp.setContentType("application/json");
        resp.setHeader("Cache-Control", "no-store");
        resp.getWriter().write(body.toString());
    }
}
