package io.github.hakjuoh.protege_mcp.oauth;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The embedded OAuth 2.1 authorization-server endpoints (mapped at {@code /oauth/*}):
 * <ul>
 *   <li>{@code POST /oauth/register} - Dynamic Client Registration (RFC 7591), public client.
 *   <li>{@code GET  /oauth/authorize} - renders a consent page; {@code POST} records the decision
 *       and redirects to the client's loopback callback with an authorization code (PKCE required).
 *   <li>{@code POST /oauth/token} - {@code authorization_code} (with PKCE verification) and
 *       {@code refresh_token} grants.
 *   <li>{@code POST /oauth/revoke} - Token Revocation (RFC 7009); drops a single access/refresh token.
 * </ul>
 */
public class OAuthServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    public static final ConsentApprover DENY_ALL = request -> false;
    static final String CONSENT_COOKIE_NAME = "protege_mcp_consent";
    private static final int DEFAULT_MAX_REGISTRATIONS_PER_MINUTE = 60;

    private final transient OAuthStore store;
    private final transient ObjectMapper mapper;
    private final transient GrantRevoker grantRevoker;
    private final transient ConsentApprover consentApprover;
    private final int maxRegistrationsPerMinute;
    private final transient SecureRandom random = new SecureRandom();
    private final transient ConcurrentMap<String, AuthorizationTransaction> pendingAuthorizations =
            new ConcurrentHashMap<>();
    private final transient AtomicBoolean approvalInFlight = new AtomicBoolean(false);
    private final transient java.util.Deque<Long> registrationTimestamps = new java.util.ArrayDeque<>();

    private static final long AUTHORIZATION_TRANSACTION_TTL_MS = 5 * 60 * 1000L;
    private static final int MAX_PENDING_AUTHORIZATIONS = 1024;
    private static final int MAX_REDIRECT_URIS = 16;
    private static final int MAX_REDIRECT_URI_LENGTH = 4096;
    private static final int MAX_CLIENT_NAME_LENGTH = 256;
    private static final int MAX_REGISTRATION_BODY_BYTES = 64 * 1024;
    private static final int MAX_CLIENT_ID_LENGTH = 256;
    private static final int MAX_CODE_LENGTH = 256;
    private static final int MAX_STATE_LENGTH = 2048;
    private static final int MAX_SCOPE_LENGTH = 4096;
    private static final int MAX_RESOURCE_LENGTH = 4096;
    private static final int MAX_CODE_CHALLENGE_LENGTH = 256;
    private static final int MAX_CODE_VERIFIER_LENGTH = 256;
    private static final int MAX_GRANT_TYPE_LENGTH = 32;
    private static final int MAX_CSRF_TOKEN_LENGTH = 256;
    private static final int MAX_TOKEN_LENGTH = 512;

    public OAuthServlet(OAuthStore store, ObjectMapper mapper, GrantRevoker grantRevoker) {
        this(store, mapper, grantRevoker, DENY_ALL);
    }

    public OAuthServlet(OAuthStore store, ObjectMapper mapper, GrantRevoker grantRevoker,
            ConsentApprover consentApprover) {
        this(store, mapper, grantRevoker, consentApprover, DEFAULT_MAX_REGISTRATIONS_PER_MINUTE);
    }

    OAuthServlet(OAuthStore store, ObjectMapper mapper, GrantRevoker grantRevoker,
            ConsentApprover consentApprover, int maxRegistrationsPerMinute) {
        this.store = java.util.Objects.requireNonNull(store, "store");
        this.mapper = java.util.Objects.requireNonNull(mapper, "mapper");
        this.grantRevoker = java.util.Objects.requireNonNull(grantRevoker, "grantRevoker");
        this.consentApprover = consentApprover == null ? DENY_ALL : consentApprover;
        this.maxRegistrationsPerMinute = Math.max(1, maxRegistrationsPerMinute);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (!OAuthSupport.requireLocalOrigin(req, resp, mapper)) {
            return;
        }
        if ("/authorize".equals(req.getPathInfo())) {
            handleAuthorizeGet(req, resp);
        } else {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (!OAuthSupport.requireLocalOrigin(req, resp, mapper)) {
            return;
        }
        String path = req.getPathInfo();
        if ("/authorize".equals(path)) {
            if (!OAuthSupport.requireBrowserSameOriginConsent(req, resp, mapper)) {
                return;
            }
            handleAuthorizeDecision(req, resp);
            return;
        }
        if (!OAuthSupport.requireSameOriginIfPresent(req, resp, mapper)) {
            return;
        }
        if ("/register".equals(path)) {
            handleRegister(req, resp);
        } else if ("/token".equals(path)) {
            handleToken(req, resp);
        } else if ("/revoke".equals(path)) {
            handleRevoke(req, resp);
        } else {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    // ------------------------------------------------------------------ /register (RFC 7591)

    @SuppressWarnings("unchecked")
    private void handleRegister(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Map<String, Object> body;
        try {
            byte[] registrationBody = readBoundedBody(req.getInputStream(), MAX_REGISTRATION_BODY_BYTES);
            if (registrationBody == null) {
                OAuthSupport.writeError(resp, 400, "invalid_client_metadata",
                        "Registration metadata exceeds the size limit.", mapper);
                return;
            }
            body = mapper.readValue(registrationBody, Map.class);
        } catch (IOException e) {
            OAuthSupport.writeError(resp, 400, "invalid_client_metadata", "Body is not valid JSON.", mapper);
            return;
        }
        if (body == null) {
            OAuthSupport.writeError(resp, 400, "invalid_client_metadata", "Body must be a JSON object.", mapper);
            return;
        }
        List<String> redirectUris = new ArrayList<>();
        Object raw = body.get("redirect_uris");
        if (raw instanceof List) {
            for (Object o : (List<Object>) raw) {
                if (!(o instanceof String uri)) {
                    OAuthSupport.writeError(resp, 400, "invalid_redirect_uri",
                            "Every redirect_uri must be a string.", mapper);
                    return;
                }
                redirectUris.add(uri);
            }
        }
        if (redirectUris.isEmpty()) {
            OAuthSupport.writeError(resp, 400, "invalid_redirect_uri",
                    "At least one redirect_uri is required.", mapper);
            return;
        }
        if (redirectUris.size() > MAX_REDIRECT_URIS
                || redirectUris.stream().anyMatch(uri -> !validRedirectUri(uri))) {
            OAuthSupport.writeError(resp, 400, "invalid_redirect_uri",
                    "Redirect URIs must be bounded loopback HTTP callbacks or an allowlisted client callback.",
                    mapper);
            return;
        }
        Object rawClientName = body.get("client_name");
        String clientName = rawClientName == null ? OAuthStore.DEFAULT_CLIENT_NAME
                : rawClientName instanceof String value ? value : null;
        if (clientName == null) {
            OAuthSupport.writeError(resp, 400, "invalid_client_metadata",
                    "client_name must be a string.", mapper);
            return;
        }
        if (clientName.isBlank() || clientName.length() > MAX_CLIENT_NAME_LENGTH) {
            OAuthSupport.writeError(resp, 400, "invalid_client_metadata",
                    "client_name must be between 1 and 256 characters.", mapper);
            return;
        }
        if (!tryAcquireRegistrationSlot()) {
            OAuthSupport.writeError(resp, 429, "too_many_requests",
                    "Client registration rate limit exceeded; try again shortly.", mapper);
            return;
        }
        final OAuthStore.Client client;
        try {
            client = store.registerClient(redirectUris, clientName);
        } catch (OAuthStore.ClientCapacityExceededException full) {
            OAuthSupport.writeError(resp, 429, "too_many_requests", full.getMessage(), mapper);
            return;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("client_id", client.clientId);
        out.put("client_id_issued_at", System.currentTimeMillis() / 1000L);
        out.put("client_name", client.clientName);
        out.put("redirect_uris", new ArrayList<>(client.redirectUris));
        out.put("token_endpoint_auth_method", "none");
        out.put("grant_types", java.util.Arrays.asList("authorization_code", "refresh_token"));
        out.put("response_types", java.util.Arrays.asList("code"));
        OAuthSupport.writeJson(resp, HttpServletResponse.SC_CREATED, out, mapper);
    }

    // ------------------------------------------------------------------ /authorize

    private void handleAuthorizeGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String clientId = req.getParameter("client_id");
        String redirectUri = req.getParameter("redirect_uri");
        String responseType = req.getParameter("response_type");
        String codeChallenge = req.getParameter("code_challenge");
        String codeChallengeMethod = req.getParameter("code_challenge_method");

        if (!bounded(clientId, MAX_CLIENT_ID_LENGTH)
                || !bounded(redirectUri, MAX_REDIRECT_URI_LENGTH)
                || !bounded(responseType, 32)
                || !bounded(codeChallenge, MAX_CODE_CHALLENGE_LENGTH)
                || !bounded(codeChallengeMethod, 16)) {
            errorPage(resp, "Authorization request parameters are oversized.");
            return;
        }
        OAuthStore.Client direct = clientId == null ? null : store.client(clientId);
        OAuthStore.Client client = direct != null ? direct
                : (clientId == null ? null : store.resolveClient(clientId));
        boolean pendingStaleReregistration = false;
        String suggestedName = null;
        String displayName = client == null ? null : client.clientName;
        if (clientId != null && clientId.startsWith("mcpc_") && validRedirectUri(redirectUri)
                && (client == null || (direct == null && !client.allowsRedirect(redirectUri)))) {
            // Defer stale re-registration persistence until the user approves on POST Allow so
            // unauthenticated GET floods cannot fill the OAuth store or preferences blob.
            suggestedName = AllowlistedClientRedirects.get()
                    .clientNameFor(redirectUri, MAX_REDIRECT_URI_LENGTH);
            displayName = store.suggestStaleClientName(clientId, suggestedName);
            pendingStaleReregistration = true;
        } else if (rejectClient(resp, client, redirectUri)) {
            // Never redirect to an unverified URI - show an error page instead.
            return;
        }
        if (client != null) {
            // The consent phase carries no token and no code yet; without this touch the inactivity
            // sweep cannot tell a user reading the consent page from an abandoned registration.
            store.noteClientActivity(client.clientId);
        }
        if (!"code".equals(responseType)) {
            redirectError(resp, redirectUri, "unsupported_response_type", safeState(req));
            return;
        }
        if (codeChallenge == null || codeChallenge.isBlank()
                || !"S256".equals(codeChallengeMethod)) {
            redirectError(resp, redirectUri, "invalid_request", safeState(req));
            return;
        }
        if (!bounded(req.getParameter("state"), MAX_STATE_LENGTH)
                || !bounded(req.getParameter("scope"), MAX_SCOPE_LENGTH)
                || !bounded(req.getParameter("resource"), MAX_RESOURCE_LENGTH)) {
            redirectError(resp, redirectUri, "invalid_request", null);
            return;
        }
        if (!validScope(req.getParameter("scope"))) {
            redirectError(resp, redirectUri, "invalid_scope", safeState(req));
            return;
        }
        long expiresAt = System.currentTimeMillis() + AUTHORIZATION_TRANSACTION_TTL_MS;
        String csrfToken;
        String consentCookieToken = randomToken();
        String consentCookieHash = sha256Base64Url(consentCookieToken);
        synchronized (pendingAuthorizations) {
            long now = System.currentTimeMillis();
            pendingAuthorizations.entrySet().removeIf(entry -> entry.getValue().expiresAt < now);
            if (pendingAuthorizations.size() >= MAX_PENDING_AUTHORIZATIONS) {
                errorPage(resp, "Too many authorization requests are pending; try again shortly.");
                return;
            }
            csrfToken = randomToken();
            pendingAuthorizations.put(csrfToken, AuthorizationTransaction.from(
                    req, expiresAt, pendingStaleReregistration, suggestedName, displayName,
                    consentCookieHash));
        }
        resp.addHeader("Set-Cookie", CONSENT_COOKIE_NAME + "=" + consentCookieToken
                + "; HttpOnly; SameSite=Strict; Path=/oauth/authorize; Max-Age=300");
        consentPage(resp, req, displayName, csrfToken);
    }

    private void handleAuthorizeDecision(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        resp.addHeader("Set-Cookie", CONSENT_COOKIE_NAME
                + "=; HttpOnly; SameSite=Strict; Path=/oauth/authorize; Max-Age=0");
        String csrfToken = req.getParameter("csrf_token");
        if (!bounded(csrfToken, MAX_CSRF_TOKEN_LENGTH)) {
            errorPage(resp, "The authorization form is missing, expired or was modified.");
            return;
        }
        AuthorizationTransaction transaction = csrfToken == null ? null
                : pendingAuthorizations.remove(csrfToken);
        if (transaction == null || transaction.expiresAt < System.currentTimeMillis()
                || !transaction.matches(req)) {
            errorPage(resp, "The authorization form is missing, expired or was modified.");
            return;
        }
        String cookieVal = extractConsentCookie(req.getHeader("Cookie"));
        if (cookieVal == null || cookieVal.isBlank() || !bounded(cookieVal, MAX_CSRF_TOKEN_LENGTH)
                || transaction.consentCookieHash == null
                || !MessageDigest.isEqual(
                        sha256Base64Url(cookieVal).getBytes(StandardCharsets.UTF_8),
                        transaction.consentCookieHash.getBytes(StandardCharsets.UTF_8))) {
            errorPage(resp, "The authorization session cookie is missing, expired or does not match.");
            return;
        }

        String clientId = transaction.clientId;
        String redirectUri = transaction.redirectUri;
        String state = transaction.state;

        OAuthStore.Client client = clientId == null ? null : store.resolveClient(clientId);
        if (!transaction.pendingStaleReregistration && rejectClient(resp, client, redirectUri)) {
            return;
        }
        if (transaction.pendingStaleReregistration && !validRedirectUri(redirectUri)) {
            errorPage(resp, "The redirect URI is not registered for this client.");
            return;
        }
        if (client != null) {
            store.noteClientActivity(client.clientId);
        }
        String decision = req.getParameter("decision");
        boolean allowReadOnly = "allow_readonly".equals(decision);
        if (!"allow".equals(decision) && !allowReadOnly) {
            redirectError(resp, redirectUri, "access_denied", state);
            return;
        }
        String effectiveScope = allowReadOnly ? "read" : transaction.scope;
        Set<String> grantedCapabilities = AuthenticatedPrincipal.capabilitiesForScope(effectiveScope);
        String clientDisplayName = client != null ? client.clientName
                : (transaction.displayName != null ? transaction.displayName : OAuthStore.DEFAULT_CLIENT_NAME);
        if (!approvalInFlight.compareAndSet(false, true)) {
            errorPage(resp, 429, "Another OAuth authorization prompt is already awaiting confirmation in Protégé.");
            return;
        }
        final boolean humanApproved;
        try {
            boolean approved = false;
            try {
                approved = consentApprover.approve(new ConsentRequest(
                        client == null ? clientId : client.clientId,
                        clientDisplayName,
                        redirectUri,
                        effectiveScope,
                        grantedCapabilities));
            } catch (RuntimeException ignored) {
                approved = false;
            }
            humanApproved = approved;
        } finally {
            approvalInFlight.set(false);
        }
        if (!humanApproved) {
            redirectError(resp, redirectUri, "access_denied", state);
            return;
        }
        if (transaction.pendingStaleReregistration) {
            if (!tryAcquireRegistrationSlot()) {
                errorPage(resp, 429, "Client registration rate limit exceeded; try again shortly.");
                return;
            }
            try {
                client = store.reregisterStaleClient(clientId, redirectUri, transaction.suggestedName);
            } catch (OAuthStore.ClientCapacityExceededException full) {
                errorPage(resp, 429, full.getMessage());
                return;
            }
            if (rejectClient(resp, client, redirectUri)) {
                return;
            }
        }
        clientId = client.clientId; // the live registration, when the request carried a stale alias
        store.noteClientActivity(clientId);
        String code = store.newAuthCode(clientId, redirectUri, transaction.codeChallenge,
                effectiveScope, transaction.resource);
        StringBuilder url = new StringBuilder(redirectUri);
        url.append(redirectUri.contains("?") ? '&' : '?');
        url.append("code=").append(enc(code));
        if (state != null) {
            url.append("&state=").append(enc(state));
        }
        resp.setHeader("Cache-Control", "no-store");
        resp.setHeader("Referrer-Policy", "no-referrer");
        resp.sendRedirect(url.toString());
    }

    // ------------------------------------------------------------------ /token

    private void handleToken(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String grantType = req.getParameter("grant_type");
        if (!bounded(grantType, MAX_GRANT_TYPE_LENGTH)) {
            OAuthSupport.writeError(resp, 400, "unsupported_grant_type",
                    "The requested grant type is not supported.", mapper);
            return;
        }
        String clientId = extractClientId(req);
        OAuthStore.Tokens tokens;
        if ("authorization_code".equals(grantType)) {
            if (!bounded(req.getParameter("code"), MAX_CODE_LENGTH)
                    || !bounded(clientId, MAX_CLIENT_ID_LENGTH)
                    || !bounded(req.getParameter("redirect_uri"), MAX_REDIRECT_URI_LENGTH)
                    || !bounded(req.getParameter("code_verifier"), MAX_CODE_VERIFIER_LENGTH)) {
                OAuthSupport.writeError(resp, 400, "invalid_grant",
                        "Authorization code parameters are oversized.", mapper);
                return;
            }
            OAuthStore.AuthCode authCode = store.redeemAuthCode(req.getParameter("code"),
                    clientId, req.getParameter("redirect_uri"),
                    req.getParameter("code_verifier"));
            if (authCode == null) {
                OAuthSupport.writeError(resp, 400, "invalid_grant",
                        "Authorization code, client, redirect URI or PKCE verifier did not match.", mapper);
                return;
            }
            tokens = store.issueTokens(authCode.clientId, authCode.scope, authCode.resource);
        } else if ("refresh_token".equals(grantType)) {
            if (!bounded(req.getParameter("refresh_token"), MAX_TOKEN_LENGTH)
                    || !bounded(clientId, MAX_CLIENT_ID_LENGTH)) {
                OAuthSupport.writeError(resp, 400, "invalid_grant", "Refresh token is oversized.", mapper);
                return;
            }
            try {
                tokens = store.refresh(req.getParameter("refresh_token"), clientId);
            } catch (RuntimeException e) {
                OAuthSupport.writeError(resp, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                        "temporarily_unavailable",
                        "Refresh token revocation could not be persisted; retry shortly.", mapper);
                return;
            }
            if (tokens == null) {
                OAuthSupport.writeError(resp, 400, "invalid_grant", "Unknown refresh token.", mapper);
                return;
            }
        } else {
            OAuthSupport.writeError(resp, 400, "unsupported_grant_type",
                    "The requested grant type is not supported.", mapper);
            return;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("access_token", tokens.accessToken);
        out.put("token_type", "Bearer");
        out.put("expires_in", tokens.expiresInSeconds);
        out.put("refresh_token", tokens.refreshToken);
        if (tokens.scope != null && !tokens.scope.isBlank()) {
            out.put("scope", tokens.scope);
        }
        OAuthSupport.writeJson(resp, HttpServletResponse.SC_OK, out, mapper);
    }

    /**
     * Extract {@code client_id} from the form parameter or an HTTP Basic header with an empty
     * secret (used by some public OAuth clients such as {@code golang.org/x/oauth2}).
     */
    private static String extractClientId(HttpServletRequest req) {
        String param = req.getParameter("client_id");
        if (param != null) {
            return param;
        }
        String auth = req.getHeader("Authorization");
        if (auth == null || auth.length() < 6 || !auth.regionMatches(true, 0, "Basic ", 0, 6)) {
            return null;
        }
        String encoded = auth.substring(6).trim();
        if (encoded.isEmpty() || encoded.length() > 1024) {
            return null;
        }
        try {
            String decoded = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
            int colon = decoded.indexOf(':');
            String rawClientId;
            if (colon >= 0) {
                if (!decoded.substring(colon + 1).isEmpty()) {
                    return null; // public clients must not send a client_secret
                }
                rawClientId = decoded.substring(0, colon);
            } else {
                rawClientId = decoded;
            }
            String clientId = URLDecoder.decode(rawClientId, StandardCharsets.UTF_8);
            return clientId.isEmpty() ? null : clientId;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    // ------------------------------------------------------------------ /revoke (RFC 7009)

    private void handleRevoke(HttpServletRequest req, HttpServletResponse resp) {
        // Public client, single user: accept the token and drop it. RFC 7009 mandates a 200 response
        // whether or not the token was recognised, so unknown/expired tokens are not distinguished.
        String token = req.getParameter("token");
        if (!bounded(token, MAX_TOKEN_LENGTH)) {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setHeader("Cache-Control", "no-store");
            return;
        }
        try {
            OAuthStore.RevokedGrant revoked = store.revokeTokenGrant(token,
                    identity -> grantRevoker.prepare(identity.clientId(), identity.grantId()));
            if (revoked != null) {
                grantRevoker.revoke(revoked.clientId(), revoked.grantId());
            }
            resp.setStatus(HttpServletResponse.SC_OK);
        } catch (RuntimeException unavailable) {
            // A write-ahead fence that cannot be made durable must not be reported as revoked.
            resp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        }
        resp.setHeader("Cache-Control", "no-store");
    }

    @FunctionalInterface
    public interface GrantRevoker {
        default void prepare(String clientId, String grantId) { }

        void revoke(String clientId, String grantId);
    }

    public record ConsentRequest(String clientId, String clientName, String redirectUri,
            String scope, Set<String> capabilities) {
    }

    @FunctionalInterface
    public interface ConsentApprover {
        boolean approve(ConsentRequest request);
    }

    // ------------------------------------------------------------------ HTML + helpers

    private void consentPage(HttpServletResponse resp, HttpServletRequest req, String clientName,
            String csrfToken)
            throws IOException {
        Set<String> requested = AuthenticatedPrincipal.capabilitiesForScope(
                req.getParameter("scope"));
        boolean canChange = requested.stream().anyMatch(capability ->
                capability.equals("ontology:curate") || capability.equals("ontology:admin")
                        || capability.equals("ontology:release")
                        || capability.equals("filesystem:project:write")
                        || capability.equals("filesystem:external")
                        || capability.equals("network:access")
                        || capability.equals("server:admin")
                        || capability.equals(AuthenticatedPrincipal.LOCAL_ADMIN_CAPABILITY));
        String[][] hidden = {
                {"client_id", req.getParameter("client_id")},
                {"redirect_uri", req.getParameter("redirect_uri")},
                {"response_type", req.getParameter("response_type")},
                {"code_challenge", req.getParameter("code_challenge")},
                {"code_challenge_method", req.getParameter("code_challenge_method")},
                {"state", req.getParameter("state")},
                {"scope", req.getParameter("scope")},
                {"resource", req.getParameter("resource")},
        };
        StringBuilder inputs = new StringBuilder();
        for (String[] kv : hidden) {
            if (kv[1] != null) {
                inputs.append("<input type=\"hidden\" name=\"").append(kv[0]).append("\" value=\"")
                        .append(OAuthSupport.htmlEscape(kv[1])).append("\"/>");
            }
        }
        inputs.append("<input type=\"hidden\" name=\"csrf_token\" value=\"")
                .append(OAuthSupport.htmlEscape(csrfToken)).append("\"/>");
        String requestedScopeParam = req.getParameter("scope");
        boolean scopeOmitted = requestedScopeParam == null || requestedScopeParam.isBlank();
        String displayScope = scopeOmitted
                ? AuthenticatedPrincipal.LEGACY_FULL_SCOPE + " (default when omitted)"
                : requestedScopeParam;
        boolean highPrivilege = requested.stream().anyMatch(capability ->
                capability.equals("filesystem:external")
                        || capability.equals("network:access")
                        || capability.equals("server:admin")
                        || capability.equals(AuthenticatedPrincipal.LOCAL_ADMIN_CAPABILITY));
        StringBuilder capList = new StringBuilder("<ul class=\"caps\">");
        requested.stream().sorted().forEach(cap -> capList.append("<li><code>")
                .append(OAuthSupport.htmlEscape(cap))
                .append("</code> — ")
                .append(OAuthSupport.htmlEscape(describeCapability(cap)))
                .append("</li>"));
        capList.append("</ul>");
        String warningBanner = highPrivilege
                ? "<div class=\"warn\"><strong>High-privilege access:</strong> This grant includes "
                        + "external filesystem, network, or local-admin capabilities.</div>"
                : "";
        String readOnlyButton = highPrivilege
                ? "<button class=\"readonly\" name=\"decision\" value=\"allow_readonly\">Allow (Read-only)</button>"
                : "";
        String redirectUri = req.getParameter("redirect_uri");
        String callbackNotice = isAllowlistedClientRedirect(redirectUri)
                ? "<p>Redirect callback: <code>" + OAuthSupport.htmlEscape(redirectUri) + "</code></p>"
                : "";
        String html = "<!doctype html><html><head><meta charset=\"utf-8\">"
                + "<title>protege-mcp authorization</title><style>"
                + "body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;background:#f5f5f7;"
                + "display:flex;min-height:100vh;align-items:center;justify-content:center;margin:0}"
                + ".card{background:#fff;border-radius:12px;padding:32px 36px;max-width:520px;"
                + "box-shadow:0 8px 30px rgba(0,0,0,.12)}h1{font-size:18px;margin:0 0 6px}"
                + "p{color:#444;font-size:14px;line-height:1.5}.who{font-weight:600}"
                + ".caps{margin:8px 0 12px;padding-left:18px;color:#333;font-size:13px;line-height:1.45}"
                + ".warn{background:#fef3c7;border:1px solid #f59e0b;color:#92400e;border-radius:8px;"
                + "padding:10px 12px;font-size:13px;margin:12px 0}"
                + ".row{display:flex;gap:10px;margin-top:24px}button{flex:1;padding:11px;border:0;"
                + "border-radius:8px;font-size:14px;cursor:pointer}.allow{background:#2563eb;color:#fff}"
                + ".readonly{background:#dbeafe;color:#1e3a8a}"
                + ".deny{background:#e5e5ea;color:#111}</style></head><body><div class=\"card\">"
                + "<h1>Authorize access to Protege</h1>"
                + "<p><span class=\"who\">" + OAuthSupport.htmlEscape(clientName) + "</span> wants to "
                + (canChange ? "read or change" : "read")
                + " the ontology through the MCP server on this machine.</p>"
                + "<p>Requested scope: <code>" + OAuthSupport.htmlEscape(displayScope) + "</code></p>"
                + "<p>Granted capabilities:</p>" + capList
                + warningBanner
                + callbackNotice
                + "<form method=\"post\" action=\"/oauth/authorize\">" + inputs
                + "<div class=\"row\"><button class=\"deny\" name=\"decision\" value=\"deny\">Deny</button>"
                + readOnlyButton
                + "<button class=\"allow\" name=\"decision\" value=\"allow\">Allow</button></div></form>"
                + "</div></body></html>";
        resp.setStatus(HttpServletResponse.SC_OK);
        resp.setContentType("text/html;charset=utf-8");
        resp.setHeader("Cache-Control", "no-store");
        resp.setHeader("X-Frame-Options", "DENY");
        // Same-origin (not no-referrer): per the Fetch spec, no-referrer makes browsers send
        // Origin: null on same-origin HTML form POSTs, which requireSameOriginIfPresent rejects.
        // Cross-origin requests/redirects still receive no Referer header.
        resp.setHeader("Referrer-Policy", "same-origin");
        resp.setHeader("Content-Security-Policy",
                "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; form-action 'self' "
                        + redirectSource(req.getParameter("redirect_uri")));
        resp.getWriter().write(html);
    }

    private static String describeCapability(String capability) {
        if (capability != null && capability.startsWith(
                io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.PROFILE_SCOPE_PREFIX)) {
            return "Restrict session MCP tool profile ceiling to '" + capability.substring(
                    io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.PROFILE_SCOPE_PREFIX.length())
                    + "'";
        }
        return switch (capability) {
            case "ontology:read" -> "Read ontology classes, axioms, queries, and diagnostics";
            case "ontology:curate" -> "Edit ontology terms, axioms, and change sets";
            case "ontology:admin" -> "Modify ontology metadata, prefixes, imports, and reasoner";
            case "ontology:release" -> "Run release gates and prepare ontology releases";
            case "filesystem:project:read" -> "Read files inside the project directory";
            case "filesystem:project:write" -> "Write files inside the project directory";
            case "filesystem:external" -> "Read/write files outside the project directory";
            case "network:access" -> "Make outbound network requests for documents/imports";
            case "external:terms:read" -> "Query configured external terminology providers";
            case "server:admin" -> "Administer MCP server settings and client grants";
            case AuthenticatedPrincipal.LOCAL_ADMIN_CAPABILITY -> "Full local administrator profile";
            default -> capability;
        };
    }

    /**
     * CSP source for the client's redirect target. Chromium applies {@code form-action} to the
     * redirect that answers the form POST, so without this the 302 to the callback is blocked
     * after the authorization code has already been issued. The redirect URI was validated against
     * the client registration before the consent page is rendered.
     */
    static String redirectSource(String redirectUri) {
        try {
            URI uri = new URI(redirectUri);
            String scheme = uri.getScheme();
            if (scheme == null || !scheme.matches("[a-zA-Z][a-zA-Z0-9+.-]*")) {
                return "";
            }
            String host = uri.getHost();
            if (host == null) {
                return scheme.toLowerCase(java.util.Locale.ROOT) + ":";
            }
            if (!"[::1]".equals(host) && !host.matches("[a-zA-Z0-9.\\-]+")) {
                return "";
            }
            return scheme.toLowerCase(java.util.Locale.ROOT) + "://" + host
                    + (uri.getPort() >= 0 ? ":" + uri.getPort() : "");
        } catch (URISyntaxException | NullPointerException e) {
            return "";
        }
    }

    /**
     * Render the error page when the client is unknown or the redirect URI is not registered.
     * An unknown id is a revoked, removed or expired registration (or a server reset): it is never
     * revived, because its redirect URIs are gone - the client must register again.
     *
     * @return true when the request was rejected
     */
    private boolean rejectClient(HttpServletResponse resp, OAuthStore.Client client, String redirectUri)
            throws IOException {
        if (client == null) {
            errorPage(resp, "This client registration was revoked, removed or expired. "
                    + "Reconnect from your MCP client to register it again.");
            return true;
        }
        if (!client.allowsRedirect(redirectUri)) {
            errorPage(resp, "The redirect URI is not registered for this client.");
            return true;
        }
        return false;
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256Base64Url(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String extractConsentCookie(String cookieHeader) {
        if (cookieHeader == null || cookieHeader.isBlank()) {
            return null;
        }
        String[] parts = cookieHeader.split(";");
        for (String part : parts) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = part.substring(0, eq).trim();
            if (CONSENT_COOKIE_NAME.equals(name)) {
                return part.substring(eq + 1).trim();
            }
        }
        return null;
    }

    private static boolean validRedirectUri(String redirectUri) {
        return validLoopbackRedirect(redirectUri) || isAllowlistedClientRedirect(redirectUri);
    }

    private static boolean isAllowlistedClientRedirect(String redirectUri) {
        return AllowlistedClientRedirects.get().allows(redirectUri, MAX_REDIRECT_URI_LENGTH);
    }

    private static boolean validLoopbackRedirect(String redirectUri) {
        if (redirectUri == null || redirectUri.length() > MAX_REDIRECT_URI_LENGTH) {
            return false;
        }
        try {
            URI uri = new URI(redirectUri);
            String host = uri.getHost();
            return "http".equalsIgnoreCase(uri.getScheme())
                    && uri.getUserInfo() == null
                    && uri.getFragment() == null
                    && ("localhost".equalsIgnoreCase(host)
                            || "127.0.0.1".equals(host)
                            || "[::1]".equals(host)
                            || "::1".equals(host));
        } catch (URISyntaxException invalid) {
            return false;
        }
    }

    private boolean tryAcquireRegistrationSlot() {
        long now = System.currentTimeMillis();
        synchronized (registrationTimestamps) {
            while (!registrationTimestamps.isEmpty()
                    && now - registrationTimestamps.peekFirst() > 60_000L) {
                registrationTimestamps.pollFirst();
            }
            if (registrationTimestamps.size() >= maxRegistrationsPerMinute) {
                return false;
            }
            registrationTimestamps.addLast(now);
            return true;
        }
    }

    private record AuthorizationTransaction(String clientId, String redirectUri, String responseType,
            String codeChallenge, String codeChallengeMethod, String state, String scope, String resource,
            long expiresAt, boolean pendingStaleReregistration, String suggestedName, String displayName,
            String consentCookieHash) {

        static AuthorizationTransaction from(HttpServletRequest req, long expiresAt,
                boolean pendingStaleReregistration, String suggestedName, String displayName,
                String consentCookieHash) {
            return new AuthorizationTransaction(req.getParameter("client_id"),
                    req.getParameter("redirect_uri"), req.getParameter("response_type"),
                    req.getParameter("code_challenge"), req.getParameter("code_challenge_method"),
                    req.getParameter("state"), req.getParameter("scope"), req.getParameter("resource"),
                    expiresAt, pendingStaleReregistration, suggestedName, displayName,
                    consentCookieHash);
        }

        boolean matches(HttpServletRequest req) {
            return equal(clientId, req.getParameter("client_id"))
                    && equal(redirectUri, req.getParameter("redirect_uri"))
                    && equal(responseType, req.getParameter("response_type"))
                    && equal(codeChallenge, req.getParameter("code_challenge"))
                    && equal(codeChallengeMethod, req.getParameter("code_challenge_method"))
                    && equal(state, req.getParameter("state"))
                    && equal(scope, req.getParameter("scope"))
                    && equal(resource, req.getParameter("resource"));
        }

        private static boolean equal(String left, String right) {
            return java.util.Objects.equals(left, right);
        }
    }

    private static boolean validScope(String scope) {
        try {
            AuthenticatedPrincipal.capabilitiesForScope(scope);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private void errorPage(HttpServletResponse resp, String message) throws IOException {
        errorPage(resp, HttpServletResponse.SC_BAD_REQUEST, message);
    }

    private void errorPage(HttpServletResponse resp, int status, String message) throws IOException {
        resp.setStatus(status);
        resp.setContentType("text/html;charset=utf-8");
        resp.setHeader("Cache-Control", "no-store");
        resp.setHeader("X-Frame-Options", "DENY");
        resp.setHeader("Referrer-Policy", "no-referrer");
        resp.setHeader("Content-Security-Policy",
                "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'");
        resp.getWriter().write("<!doctype html><html><body style=\"font-family:sans-serif;padding:40px\">"
                + "<h2>Authorization error</h2><p>" + OAuthSupport.htmlEscape(message) + "</p></body></html>");
    }

    private void redirectError(HttpServletResponse resp, String redirectUri, String error, String state)
            throws IOException {
        StringBuilder url = new StringBuilder(redirectUri);
        url.append(redirectUri.contains("?") ? '&' : '?').append("error=").append(enc(error));
        if (state != null) {
            url.append("&state=").append(enc(state));
        }
        resp.setHeader("Cache-Control", "no-store");
        resp.setHeader("Referrer-Policy", "no-referrer");
        resp.sendRedirect(url.toString());
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static boolean bounded(String value, int maximum) {
        return value == null || value.length() <= maximum;
    }

    private static String safeState(HttpServletRequest req) {
        String state = req.getParameter("state");
        return bounded(state, MAX_STATE_LENGTH) ? state : null;
    }

    /** Reads within the allowed memory bound and rejects an oversized body before JSON parsing. */
    private static byte[] readBoundedBody(InputStream input, int maximumBytes) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream(Math.min(maximumBytes, 8192));
        byte[] buffer = new byte[8192];
        int total = 0;
        while (true) {
            int count = input.read(buffer);
            if (count < 0) {
                return body.toByteArray();
            }
            if (count == 0) {
                int value = input.read();
                if (value < 0) {
                    return body.toByteArray();
                }
                if (++total > maximumBytes) {
                    return null;
                }
                body.write(value);
                continue;
            }
            total += count;
            if (total > maximumBytes) {
                return null;
            }
            body.write(buffer, 0, count);
        }
    }
}
