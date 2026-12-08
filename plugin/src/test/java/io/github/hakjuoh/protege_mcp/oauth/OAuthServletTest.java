package io.github.hakjuoh.protege_mcp.oauth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.Test;

/**
 * Method-level tests for {@link OAuthServlet}. The servlet's real work lives in private
 * {@code handle*} helpers; those are exercised through the public {@link OAuthServlet#doGet} /
 * {@link OAuthServlet#doPost} entry points (the plan marked the private helpers "avoid", but they
 * are reachable and fully testable through the public methods with hand-rolled fakes).
 *
 * <p>Fakes are hand-rolled - no Mockito. {@link FakeRequest} records parameters / path-info / body,
 * {@link FakeResponse} records status, headers, content type, written body, redirect target and
 * {@code sendError}. The collaborators are a REAL {@link OAuthStore} (constructible with plain
 * lambda hooks, no Protege runtime) and a real {@link ObjectMapper}. Generated ids/codes/tokens are
 * asserted on format/prefix and cross-call uniqueness, never on exact value, so everything is
 * deterministic.
 */
class OAuthServletTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static OAuthStore emptyStore() {
        return new OAuthStore(() -> "static-tok", () -> null, s -> { });
    }

    private static OAuthServlet servlet(OAuthStore store) {
        return new OAuthServlet(store, MAPPER, (clientId, grantId) -> { }, req -> true);
    }

    // ---------------------------------------------------------------------------------------------
    // Hand-rolled HttpServletRequest fake
    // ---------------------------------------------------------------------------------------------

    /** Minimal HttpServletRequest recording pathInfo, request parameters and a JSON body. */
    private static final class FakeRequest implements HttpServletRequest {
        String pathInfo;
        final Map<String, String> params = new LinkedHashMap<>();
        final Map<String, String> headers = new LinkedHashMap<>();
        byte[] body = new byte[0];
        boolean throwOnGetInputStream = false;
        String remoteAddr = "127.0.0.1";

        FakeRequest() {
            headers.put("host", "127.0.0.1:8123");
        }

        FakeRequest path(String p) {
            this.pathInfo = p;
            return this;
        }

        FakeRequest from(String addr) {
            this.remoteAddr = addr;
            return this;
        }

        FakeRequest param(String k, String v) {
            params.put(k, v);
            return this;
        }

        FakeRequest header(String k, String v) {
            headers.put(k.toLowerCase(java.util.Locale.ROOT), v);
            return this;
        }

        FakeRequest jsonBody(String json) {
            this.body = json.getBytes(StandardCharsets.UTF_8);
            return this;
        }

        @Override
        public String getPathInfo() {
            return pathInfo;
        }

        @Override
        public String getParameter(String name) {
            return params.get(name);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (throwOnGetInputStream) {
                throw new IOException("stream unavailable");
            }
            ByteArrayInputStream backing = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return backing.read();
                }

                @Override
                public boolean isFinished() {
                    return backing.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        // ---- everything else is unused by the servlet ----
        @Override public String getAuthType() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.http.Cookie[] getCookies() { throw new UnsupportedOperationException(); }
        @Override public long getDateHeader(String name) { throw new UnsupportedOperationException(); }
        @Override public String getHeader(String name) {
            return name == null ? null : headers.get(name.toLowerCase(java.util.Locale.ROOT));
        }
        @Override public java.util.Enumeration<String> getHeaders(String name) { throw new UnsupportedOperationException(); }
        @Override public java.util.Enumeration<String> getHeaderNames() { throw new UnsupportedOperationException(); }
        @Override public int getIntHeader(String name) { throw new UnsupportedOperationException(); }
        @Override public String getMethod() { throw new UnsupportedOperationException(); }
        @Override public String getPathTranslated() { throw new UnsupportedOperationException(); }
        @Override public String getContextPath() { throw new UnsupportedOperationException(); }
        @Override public String getQueryString() { throw new UnsupportedOperationException(); }
        @Override public String getRemoteUser() { throw new UnsupportedOperationException(); }
        @Override public boolean isUserInRole(String role) { throw new UnsupportedOperationException(); }
        @Override public java.security.Principal getUserPrincipal() { throw new UnsupportedOperationException(); }
        @Override public String getRequestedSessionId() { throw new UnsupportedOperationException(); }
        @Override public String getRequestURI() { throw new UnsupportedOperationException(); }
        @Override public StringBuffer getRequestURL() { throw new UnsupportedOperationException(); }
        @Override public String getServletPath() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.http.HttpSession getSession(boolean create) { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.http.HttpSession getSession() { throw new UnsupportedOperationException(); }
        @Override public String changeSessionId() { throw new UnsupportedOperationException(); }
        @Override public boolean isRequestedSessionIdValid() { throw new UnsupportedOperationException(); }
        @Override public boolean isRequestedSessionIdFromCookie() { throw new UnsupportedOperationException(); }
        @Override public boolean isRequestedSessionIdFromURL() { throw new UnsupportedOperationException(); }
        @Override public boolean authenticate(HttpServletResponse response) { throw new UnsupportedOperationException(); }
        @Override public void login(String username, String password) { throw new UnsupportedOperationException(); }
        @Override public void logout() { throw new UnsupportedOperationException(); }
        @Override public java.util.Collection<jakarta.servlet.http.Part> getParts() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.http.Part getPart(String name) { throw new UnsupportedOperationException(); }
        @Override public <T extends jakarta.servlet.http.HttpUpgradeHandler> T upgrade(Class<T> handlerClass) { throw new UnsupportedOperationException(); }
        @Override public Object getAttribute(String name) { throw new UnsupportedOperationException(); }
        @Override public java.util.Enumeration<String> getAttributeNames() { throw new UnsupportedOperationException(); }
        @Override public String getCharacterEncoding() { throw new UnsupportedOperationException(); }
        @Override public void setCharacterEncoding(String env) { throw new UnsupportedOperationException(); }
        @Override public int getContentLength() { throw new UnsupportedOperationException(); }
        @Override public long getContentLengthLong() { throw new UnsupportedOperationException(); }
        @Override public String getContentType() { throw new UnsupportedOperationException(); }
        @Override public java.io.BufferedReader getReader() { throw new UnsupportedOperationException(); }
        @Override public String getRemoteAddr() { return remoteAddr; }
        @Override public String getRemoteHost() { throw new UnsupportedOperationException(); }
        @Override public void setAttribute(String name, Object o) { throw new UnsupportedOperationException(); }
        @Override public void removeAttribute(String name) { throw new UnsupportedOperationException(); }
        @Override public java.util.Locale getLocale() { throw new UnsupportedOperationException(); }
        @Override public java.util.Enumeration<java.util.Locale> getLocales() { throw new UnsupportedOperationException(); }
        @Override public boolean isSecure() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.RequestDispatcher getRequestDispatcher(String path) { throw new UnsupportedOperationException(); }
        @Override public int getRemotePort() { throw new UnsupportedOperationException(); }
        @Override public String getLocalName() { throw new UnsupportedOperationException(); }
        @Override public String getLocalAddr() { return "127.0.0.1"; }
        @Override public int getLocalPort() { return 8123; }
        @Override public jakarta.servlet.ServletContext getServletContext() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.AsyncContext startAsync() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.AsyncContext startAsync(jakarta.servlet.ServletRequest servletRequest, jakarta.servlet.ServletResponse servletResponse) { throw new UnsupportedOperationException(); }
        @Override public boolean isAsyncStarted() { throw new UnsupportedOperationException(); }
        @Override public boolean isAsyncSupported() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.AsyncContext getAsyncContext() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.DispatcherType getDispatcherType() { throw new UnsupportedOperationException(); }
        @Override public String getProtocol() { throw new UnsupportedOperationException(); }
        @Override public String getScheme() { return "http"; }
        @Override public String getServerName() { return "127.0.0.1"; }
        @Override public int getServerPort() { return 8123; }
        @Override public java.util.Map<String, String[]> getParameterMap() { throw new UnsupportedOperationException(); }
        @Override public java.util.Enumeration<String> getParameterNames() { throw new UnsupportedOperationException(); }
        @Override public String[] getParameterValues(String name) { throw new UnsupportedOperationException(); }
        @Override public String getRequestId() { throw new UnsupportedOperationException(); }
        @Override public String getProtocolRequestId() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.ServletConnection getServletConnection() { throw new UnsupportedOperationException(); }
    }

    // ---------------------------------------------------------------------------------------------
    // Hand-rolled HttpServletResponse fake
    // ---------------------------------------------------------------------------------------------

    /** Records status, headers, content type, written body, redirect target and sendError. */
    private static final class FakeResponse implements HttpServletResponse {
        int status = -1;
        int errorStatus = -1;
        String contentType;
        String redirect;
        final Map<String, String> headers = new LinkedHashMap<>();
        final List<String> setCookies = new ArrayList<>();
        final StringWriter buffer = new StringWriter();
        final PrintWriter writer = new PrintWriter(buffer);

        String consentCookiePair() {
            for (String header : setCookies) {
                int semi = header.indexOf(';');
                String pair = semi >= 0 ? header.substring(0, semi).trim() : header.trim();
                if (pair.startsWith("protege_mcp_consent=")) {
                    return pair;
                }
            }
            return null;
        }

        String body() {
            writer.flush();
            return buffer.toString();
        }

        @Override
        public void sendError(int sc) {
            this.errorStatus = sc;
            this.status = sc;
        }

        @Override
        public void sendError(int sc, String msg) {
            this.errorStatus = sc;
            this.status = sc;
        }

        @Override
        public void sendRedirect(String location) {
            this.redirect = location;
        }

        @Override
        public void setStatus(int sc) {
            this.status = sc;
        }

        @Override
        public int getStatus() {
            return status;
        }

        @Override
        public void setContentType(String type) {
            this.contentType = type;
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public void setHeader(String name, String value) {
            headers.put(name, value);
        }

        @Override
        public PrintWriter getWriter() {
            return writer;
        }

        // ---- everything else is unused by the servlet ----
        @Override public void addCookie(jakarta.servlet.http.Cookie cookie) { throw new UnsupportedOperationException(); }
        @Override public boolean containsHeader(String name) { throw new UnsupportedOperationException(); }
        @Override public String encodeURL(String url) { throw new UnsupportedOperationException(); }
        @Override public String encodeRedirectURL(String url) { throw new UnsupportedOperationException(); }
        @Override public void sendRedirect(String location, int sc, boolean clearBuffer) { throw new UnsupportedOperationException(); }
        @Override public void setDateHeader(String name, long date) { throw new UnsupportedOperationException(); }
        @Override public void addDateHeader(String name, long date) { throw new UnsupportedOperationException(); }
        @Override public void addHeader(String name, String value) {
            headers.put(name, value);
            if ("Set-Cookie".equalsIgnoreCase(name) && value != null) {
                setCookies.add(value);
            }
        }
        @Override public void setIntHeader(String name, int value) { throw new UnsupportedOperationException(); }
        @Override public void addIntHeader(String name, int value) { throw new UnsupportedOperationException(); }
        @Override public String getHeader(String name) {
            return name == null ? null : headers.get(name.toLowerCase(java.util.Locale.ROOT));
        }
        @Override public java.util.Collection<String> getHeaders(String name) { throw new UnsupportedOperationException(); }
        @Override public java.util.Collection<String> getHeaderNames() { throw new UnsupportedOperationException(); }
        @Override public String getCharacterEncoding() { throw new UnsupportedOperationException(); }
        @Override public jakarta.servlet.ServletOutputStream getOutputStream() { throw new UnsupportedOperationException(); }
        @Override public void setCharacterEncoding(String charset) { throw new UnsupportedOperationException(); }
        @Override public void setContentLength(int len) { throw new UnsupportedOperationException(); }
        @Override public void setContentLengthLong(long len) { throw new UnsupportedOperationException(); }
        @Override public void setBufferSize(int size) { throw new UnsupportedOperationException(); }
        @Override public int getBufferSize() { throw new UnsupportedOperationException(); }
        @Override public void flushBuffer() { throw new UnsupportedOperationException(); }
        @Override public void resetBuffer() { throw new UnsupportedOperationException(); }
        @Override public boolean isCommitted() { throw new UnsupportedOperationException(); }
        @Override public void reset() { throw new UnsupportedOperationException(); }
        @Override public void setLocale(java.util.Locale loc) { throw new UnsupportedOperationException(); }
        @Override public java.util.Locale getLocale() { throw new UnsupportedOperationException(); }
    }

    // ---------------------------------------------------------------------------------------------
    // Test helpers
    // ---------------------------------------------------------------------------------------------

    /** Compute the S256 code_challenge for a given verifier (mirrors {@link PkceUtil#verifyS256}). */
    private static String s256(String verifier) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Register a client with the given redirect uri and return it. */
    private static OAuthStore.Client register(OAuthStore store, String redirectUri) {
        return store.registerClient(List.of(redirectUri), "MyApp");
    }

    private static FakeRequest authorizationPost(OAuthServlet oauth, OAuthStore.Client client,
            String decision, String codeChallenge, String scope, String resource, String state)
            throws IOException {
        FakeRequest get = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", codeChallenge)
                .param("code_challenge_method", "S256");
        if (scope != null) get.param("scope", scope);
        if (resource != null) get.param("resource", resource);
        if (state != null) get.param("state", state);
        FakeResponse consent = new FakeResponse();
        oauth.doGet(get, consent);
        assertEquals(HttpServletResponse.SC_OK, consent.status, "test authorization GET succeeds");
        String marker = "name=\"csrf_token\" value=\"";
        int tokenStart = consent.body().indexOf(marker);
        assertTrue(tokenStart >= 0, "consent page contains CSRF transaction token");
        tokenStart += marker.length();
        String csrfToken = consent.body().substring(tokenStart,
                consent.body().indexOf('"', tokenStart));
        String consentCookie = consent.consentCookiePair();
        assertNotNull(consentCookie, "consent GET must set protege_mcp_consent cookie");
        FakeRequest post = new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .header("Cookie", consentCookie)
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", codeChallenge)
                .param("code_challenge_method", "S256")
                .param("decision", decision)
                .param("csrf_token", csrfToken);
        if (scope != null) post.param("scope", scope);
        if (resource != null) post.param("resource", resource);
        if (state != null) post.param("state", state);
        return post;
    }

    @Test
    void consentPageFormActionAllowsTheRedirectOrigin() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = register(store, "http://localhost:61170/callback");
        FakeRequest get = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://localhost:61170/callback")
                .param("response_type", "code")
                .param("code_challenge", s256("v"))
                .param("code_challenge_method", "S256");
        FakeResponse consent = new FakeResponse();
        servlet(store).doGet(get, consent);
        assertEquals(HttpServletResponse.SC_OK, consent.status, "consent page rendered");
        String csp = consent.headers.get("Content-Security-Policy");
        assertTrue(csp.contains("form-action 'self' http://localhost:61170"),
                "form-action must permit the post-submit redirect to the callback origin: " + csp);
        assertFalse(csp.contains("/callback") || csp.contains(";;"), "origin only: " + csp);
    }

    @Test
    void redirectSourceIsOriginOnlyAndRejectsInjection() {
        assertEquals("http://127.0.0.1:8080", OAuthServlet.redirectSource("http://127.0.0.1:8080/cb?x=1"));
        assertEquals("cursor://anysphere", OAuthServlet.redirectSource("cursor://anysphere/callback"));
        assertEquals("app:", OAuthServlet.redirectSource("app:/callback"));
        assertEquals("", OAuthServlet.redirectSource("http://a.com; script-src *"));
        assertEquals("", OAuthServlet.redirectSource(null));
    }

    // =============================================================================================
    // constructor
    // =============================================================================================

    @Test
    void constructorAcceptsStoreAndMapper() {
        OAuthServlet s = new OAuthServlet(emptyStore(), MAPPER,
                (clientId, grantId) -> { });
        assertNotNull(s, "servlet constructed with store + mapper");
    }

    // =============================================================================================
    // doGet routing
    // =============================================================================================

    @Test
    void doGetAuthorizeWithUnknownClientRendersErrorPage() throws IOException {
        FakeRequest req = new FakeRequest().path("/authorize"); // no client_id
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, resp.status,
                "unknown client on /authorize -> 400 error page");
        assertTrue(resp.body().contains("Authorization error"), "error page HTML rendered");
        assertNull(resp.redirect, "must NOT redirect to an unverified URI");
    }

    @Test
    void doGetRegisterReturns404() throws IOException {
        FakeRequest req = new FakeRequest().path("/register");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, resp.errorStatus, "GET /register -> 404");
    }

    @Test
    void doGetTokenReturns404() throws IOException {
        FakeRequest req = new FakeRequest().path("/token");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, resp.errorStatus, "GET /token -> 404");
    }

    @Test
    void doGetRevokeReturns404() throws IOException {
        FakeRequest req = new FakeRequest().path("/revoke");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, resp.errorStatus, "GET /revoke -> 404");
    }

    @Test
    void doGetUnknownPathReturns404() throws IOException {
        FakeRequest req = new FakeRequest().path("/nope");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, resp.errorStatus, "GET /nope -> 404");
    }

    @Test
    void doGetNullPathInfoReturns404() throws IOException {
        FakeRequest req = new FakeRequest().path(null);
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, resp.errorStatus, "null pathInfo GET -> 404");
    }

    @Test
    void doGetAuthorizeRequiresExactMatchNotSubpath() throws IOException {
        FakeRequest req = new FakeRequest().path("/authorize/extra");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, resp.errorStatus,
                "GET /authorize/extra is not an exact match -> 404");
    }

    // =============================================================================================
    // doPost routing
    // =============================================================================================

    @Test
    void doPostUnknownPathReturns404() throws IOException {
        FakeRequest req = new FakeRequest().path("/nope");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, resp.errorStatus, "POST /nope -> 404");
    }

    @Test
    void doPostNullPathInfoReturns404() throws IOException {
        FakeRequest req = new FakeRequest().path(null);
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, resp.errorStatus, "null pathInfo POST -> 404");
    }

    @Test
    void doPostRevokeExactMatchRequired() throws IOException {
        FakeRequest req = new FakeRequest().path("/revoke/x");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, resp.errorStatus,
                "POST /revoke/x not exact -> 404");
    }

    // =============================================================================================
    // POST /register (RFC 7591)
    // =============================================================================================

    @Test
    void registerWithValidRedirectUrisReturns201WithClientMetadata() throws IOException {
        OAuthStore store = emptyStore();
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1:5000/cb\"],\"client_name\":\"App\"}");
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(HttpServletResponse.SC_CREATED, resp.status, "successful register -> 201");
        assertEquals("application/json", resp.contentType, "register response is JSON");
        assertEquals("no-store", resp.headers.get("Cache-Control"), "Cache-Control no-store");

        JsonNode out = MAPPER.readTree(resp.body());
        assertTrue(out.path("client_id").asText().startsWith("mcpc_"), "client_id minted with prefix");
        assertEquals("App", out.path("client_name").asText(), "client_name echoed");
        assertEquals("none", out.path("token_endpoint_auth_method").asText(), "public client");
        assertEquals("http://127.0.0.1:5000/cb", out.path("redirect_uris").get(0).asText(),
                "redirect_uris echoed");
        assertTrue(out.has("client_id_issued_at"), "client_id_issued_at present");
        assertEquals("authorization_code", out.path("grant_types").get(0).asText(),
                "grant_types includes authorization_code");
        assertEquals("refresh_token", out.path("grant_types").get(1).asText(),
                "grant_types includes refresh_token");
        assertEquals("code", out.path("response_types").get(0).asText(), "response_types is code");

        // The client is actually persisted in the store.
        assertNotNull(store.client(out.path("client_id").asText()), "client stored");
    }

    @Test
    void registerDefaultsClientNameWhenMissing() throws IOException {
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"]}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        JsonNode out = MAPPER.readTree(resp.body());
        assertEquals("MCP client", out.path("client_name").asText(),
                "missing client_name defaults to 'MCP client'");
    }

    @Test
    void registerRejectsNonStringRedirectUriElements() throws IOException {
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[null,\"http://127.0.0.1/cb\",null]}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, resp.status,
                "non-string redirect_uri entries are rejected");
        assertEquals("invalid_redirect_uri", MAPPER.readTree(resp.body()).path("error").asText());
    }

    @Test
    void registerMissingRedirectUrisReturns400InvalidRedirectUri() throws IOException {
        FakeRequest req = new FakeRequest().path("/register").jsonBody("{\"client_name\":\"x\"}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status, "no redirect_uris -> 400");
        JsonNode out = MAPPER.readTree(resp.body());
        assertEquals("invalid_redirect_uri", out.path("error").asText(), "invalid_redirect_uri error");
    }

    @Test
    void registerEmptyRedirectUrisListReturns400() throws IOException {
        FakeRequest req = new FakeRequest().path("/register").jsonBody("{\"redirect_uris\":[]}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status, "empty redirect_uris list -> 400");
        assertEquals("invalid_redirect_uri", MAPPER.readTree(resp.body()).path("error").asText(),
                "invalid_redirect_uri error");
    }

    @Test
    void registerRejectsNonLoopbackRedirectUri() throws IOException {
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[\"https://example.com/cb\"]}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status);
        assertEquals("invalid_redirect_uri", MAPPER.readTree(resp.body()).path("error").asText());
    }

    @Test
    void registerAllowsKnownNonLoopbackClientRedirectUris() throws IOException {
        String[] allowed = {
                "https://antigravity.google/oauth-callback",
                "https://vscode.dev/redirect",
                "https://insiders.vscode.dev/redirect",
                "https://claude.ai/api/mcp/auth_callback",
                "https://claude.com/api/mcp/auth_callback",
                "cursor://anysphere.cursor-mcp/oauth/callback"
        };
        OAuthServlet oauth = servlet(emptyStore());
        for (String uri : allowed) {
            FakeRequest req = new FakeRequest().path("/register")
                    .jsonBody("{\"redirect_uris\":[\"" + uri + "\"],\"client_name\":\"Test Client\"}");
            FakeResponse resp = new FakeResponse();
            oauth.doPost(req, resp);

            assertEquals(201, resp.status, "allowlisted URI should succeed: " + uri);
            JsonNode out = MAPPER.readTree(resp.body());
            assertEquals(uri, out.path("redirect_uris").get(0).asText());
        }
    }

    @Test
    void registerAllowsMixedLoopbackAndAllowlistedRedirectUrisForVsCode() throws IOException {
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1:33418/\",\"http://localhost:33418/\","
                        + "\"https://vscode.dev/redirect\",\"https://insiders.vscode.dev/redirect\"],"
                        + "\"client_name\":\"Visual Studio Code\"}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(201, resp.status);
        JsonNode out = MAPPER.readTree(resp.body());
        assertEquals(4, out.path("redirect_uris").size());
    }

    @Test
    void registerRejectsAllowlistedRedirectUriVariants() throws IOException {
        String[] rejected = {
                "http://antigravity.google/oauth-callback",
                "https://antigravity.google:8443/oauth-callback",
                "https://antigravity.google/other",
                "https://antigravity.google/oauth-callback?foo=bar",
                "https://antigravity.google/oauth-callback#frag",
                "https://user@antigravity.google/oauth-callback",
                "https://antigravity.google/oauth-callback/../other",
                "https://evil.antigravity.google/oauth-callback",
                "http://claude.ai/api/mcp/auth_callback",
                "https://claude.ai/api/mcp/auth_callback/extra",
                "https://vscode.dev/redirect?next=evil",
                "cursor://evil.cursor-mcp/oauth/callback",
                "cursor://anysphere.cursor-mcp/other"
        };
        OAuthServlet oauth = servlet(emptyStore());
        for (String uri : rejected) {
            FakeRequest req = new FakeRequest().path("/register")
                    .jsonBody("{\"redirect_uris\":[\"" + uri + "\"],\"client_name\":\"Test Client\"}");
            FakeResponse resp = new FakeResponse();
            oauth.doPost(req, resp);

            assertEquals(400, resp.status, "variant should be rejected: " + uri);
            assertEquals("invalid_redirect_uri", MAPPER.readTree(resp.body()).path("error").asText(),
                    "variant error code: " + uri);
        }
    }

    @Test
    void authorizeConsentPageAllowsAntigravityRedirectInCspAndShowsCallback() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = store.registerClient(
                List.of("https://antigravity.google/oauth-callback"), "Google Antigravity");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "https://antigravity.google/oauth-callback")
                .param("response_type", "code")
                .param("code_challenge", "ch-antigravity")
                .param("code_challenge_method", "S256")
                .param("state", "st-agy");
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertEquals(200, resp.status);
        String csp = resp.headers.get("Content-Security-Policy");
        assertNotNull(csp, "CSP header should be set");
        assertTrue(csp.contains("form-action 'self' https://antigravity.google"),
                "CSP form-action should permit Antigravity callback origin: " + csp);
        assertTrue(resp.body().contains("https://antigravity.google/oauth-callback"),
                "consent page should display non-loopback redirect callback");
    }

    @Test
    void authorizeConsentPageAllowsCursorCustomSchemeInCsp() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = store.registerClient(
                List.of("cursor://anysphere.cursor-mcp/oauth/callback"), "Cursor");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "cursor://anysphere.cursor-mcp/oauth/callback")
                .param("response_type", "code")
                .param("code_challenge", "ch-cursor")
                .param("code_challenge_method", "S256");
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertEquals(200, resp.status);
        String csp = resp.headers.get("Content-Security-Policy");
        assertNotNull(csp, "CSP header should be set");
        assertTrue(csp.contains("form-action 'self' cursor://anysphere.cursor-mcp"),
                "CSP form-action should permit Cursor custom scheme origin: " + csp);
        assertTrue(resp.body().contains("cursor://anysphere.cursor-mcp/oauth/callback"));
    }

    @Test
    void authorizeGetStaleClientWithAntigravityRedirectReregisters() throws IOException {
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", "mcpc_stale-antigravity-id")
                .param("redirect_uri", "https://antigravity.google/oauth-callback")
                .param("response_type", "code")
                .param("code_challenge", "ch-stale-agy")
                .param("code_challenge_method", "S256");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);

        assertEquals(200, resp.status, "stale client with allowlisted Antigravity callback re-registers");
    }

    @Test
    void registerRejectsLoopbackRedirectUriWithUserInfo() throws IOException {
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[\"http://attacker@127.0.0.1/cb\"]}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status);
        assertEquals("invalid_redirect_uri", MAPPER.readTree(resp.body()).path("error").asText());
    }

    @Test
    void registerNullJsonBodyReturnsInvalidClientMetadata() throws IOException {
        FakeRequest req = new FakeRequest().path("/register").jsonBody("null");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status);
        assertEquals("invalid_client_metadata", MAPPER.readTree(resp.body()).path("error").asText());
    }

    @Test
    void registerRejectsOversizedClientName() throws IOException {
        String name = "x".repeat(257);
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"],\"client_name\":\""
                        + name + "\"}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status);
        assertEquals("invalid_client_metadata", MAPPER.readTree(resp.body()).path("error").asText());
    }

    @Test
    void registerRejectsBodyThatExceedsTheParserBound() throws IOException {
        String name = "x".repeat(70_000);
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"],\"client_name\":\""
                        + name + "\"}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status, "oversized registration body is rejected while parsing");
        assertEquals("invalid_client_metadata", MAPPER.readTree(resp.body()).path("error").asText());
    }

    @Test
    void registerRejectsValidJsonPrefixWithOversizedSuffix() throws IOException {
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"]}" + " ".repeat(70_000));
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status, "valid JSON followed by an oversized suffix is rejected");
        assertEquals("invalid_client_metadata", MAPPER.readTree(resp.body()).path("error").asText());
    }

    @Test
    void registerRedirectUrisNotAListReturns400() throws IOException {
        // A string (not a List) for redirect_uris leaves the collected list empty -> 400.
        FakeRequest req = new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":\"http://not-a-list/cb\"}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status, "non-list redirect_uris -> empty -> 400");
        assertEquals("invalid_redirect_uri", MAPPER.readTree(resp.body()).path("error").asText(),
                "invalid_redirect_uri error");
    }

    @Test
    void registerInvalidJsonBodyReturns400InvalidClientMetadata() throws IOException {
        FakeRequest req = new FakeRequest().path("/register").jsonBody("{ this is not json");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status, "malformed JSON body -> 400");
        assertEquals("invalid_client_metadata", MAPPER.readTree(resp.body()).path("error").asText(),
                "invalid_client_metadata error for bad JSON");
    }

    @Test
    void registerInputStreamIoExceptionReturns400InvalidClientMetadata() throws IOException {
        FakeRequest req = new FakeRequest().path("/register");
        req.throwOnGetInputStream = true;
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(400, resp.status, "IOException reading body -> 400");
        assertEquals("invalid_client_metadata", MAPPER.readTree(resp.body()).path("error").asText(),
                "invalid_client_metadata error when body cannot be read");
    }

    // =============================================================================================
    // GET /authorize (consent page + error branches)
    // =============================================================================================

    @Test
    void authorizeGetValidRequestRendersConsentPageWithHiddenInputs() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1:5000/cb");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1:5000/cb")
                .param("response_type", "code")
                .param("code_challenge", "abc123")
                .param("code_challenge_method", "S256")
                .param("state", "st-1")
                .param("scope", "read");
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertEquals(HttpServletResponse.SC_OK, resp.status, "valid authorize GET -> 200 consent page");
        assertEquals("text/html;charset=utf-8", resp.contentType, "consent page is HTML");
        assertEquals("no-store", resp.headers.get("Cache-Control"), "no-store");
        String html = resp.body();
        assertTrue(html.contains("Authorize access to Protege"), "consent heading present");
        assertTrue(html.contains("value=\"allow\""), "allow button present");
        assertTrue(html.contains("value=\"deny\""), "deny button present");
        assertTrue(html.contains("name=\"code_challenge\" value=\"abc123\""),
                "code_challenge carried as hidden input");
        assertTrue(html.contains("name=\"state\" value=\"st-1\""), "state carried as hidden input");
        assertTrue(html.contains("wants to read the ontology"),
                "read scope must not claim edit authority on the consent page");
        assertFalse(html.contains("wants to read or change"));
        assertTrue(html.contains("Requested scope: <code>read</code>"));
        assertNull(resp.redirect, "consent page is not a redirect");
    }

    @Test
    void authorizeGetRejectsUnknownScopeBeforeConsent() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", "chal")
                .param("code_challenge_method", "S256")
                .param("scope", "read unknown")
                .param("state", "s");
        FakeResponse resp = new FakeResponse();

        servlet(store).doGet(req, resp);

        assertTrue(resp.redirect.contains("error=invalid_scope"), resp.redirect);
        assertTrue(resp.redirect.contains("state=s"), resp.redirect);
        assertFalse(resp.body().contains("Authorize access"));
    }

    @Test
    void authorizeGetRejectsOversizedStateWithoutRetainingIt() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("verifier-state-bound"))
                .param("code_challenge_method", "S256")
                .param("scope", "read")
                .param("state", "s".repeat(2_049));
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertEquals("http://127.0.0.1/cb?error=invalid_request", resp.redirect,
                "oversized state is rejected without reflecting it");
    }

    @Test
    void authorizeGetHtmlEscapesClientNameToPreventXss() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = store.registerClient(List.of("http://127.0.0.1/cb"),
                "<script>alert(1)</script>");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", "chal")
                .param("code_challenge_method", "S256");
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        String html = resp.body();
        assertFalse(html.contains("<script>alert(1)</script>"), "raw client name must not appear");
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"),
                "client name HTML-escaped in consent page");
    }

    @Test
    void authorizeGetHtmlEscapesHiddenInputValues() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", "chal")
                .param("code_challenge_method", "S256")
                .param("state", "\"><img src=x>");
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        String html = resp.body();
        assertFalse(html.contains("\"><img src=x>"), "raw injected state must not appear unescaped");
        assertTrue(html.contains("&quot;&gt;&lt;img src=x&gt;"), "state value HTML-escaped");
    }

    @Test
    void authorizeGetUnknownClientRendersErrorPageNoRedirect() throws IOException {
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", "mcpc_unknown")
                .param("redirect_uri", "http://evil/cb") // not loopback
                .param("response_type", "code")
                .param("code_challenge", "c")
                .param("code_challenge_method", "S256");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, resp.status, "unknown client -> 400");
        assertTrue(resp.body().contains("Authorization error"), "error page rendered");
        assertNull(resp.redirect, "no redirect to unverified URI");
    }

    @Test
    void authorizeGetUnknownClientWithNonLoopbackRedirectIsNeverReregistered() throws IOException {
        OAuthStore store = emptyStore();
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", "mcpc_stale")
                .param("redirect_uri", "https://evil.example/cb")
                .param("response_type", "code")
                .param("code_challenge", "c")
                .param("code_challenge_method", "S256");
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, resp.status, "non-loopback redirect rejected");
        assertTrue(store.listClients().isEmpty(), "nothing was registered");
    }

    @Test
    void revokedClientReconnectsSilentlyWithoutRevivingTheStaleId() throws IOException {
        OAuthStore store = emptyStore();
        OAuthServlet oauth = servlet(store);
        OAuthStore.Client stale = register(store, "http://127.0.0.1/cb");
        assertTrue(store.revokeClient(stale.clientId), "client revoked");

        // The client still presents its cached id: consent page, not an error page.
        String verifier = "verifier-abcdefghijklmnop";
        FakeRequest post = authorizationPost(oauth, stale, "allow", s256(verifier), null, null, "st");
        FakeResponse decision = new FakeResponse();
        oauth.doPost(post, decision);

        assertNotNull(decision.redirect, "approval redirects back to the client");
        assertNull(store.client(stale.clientId), "the revoked id itself is never revived");
        assertEquals(1, store.listClients().size(), "exactly one fresh registration");
        String code = decision.redirect.replaceAll(".*[?&]code=([^&]+).*", "$1");

        // The code exchange echoes the stale id and must still succeed.
        FakeRequest tokenReq = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("client_id", stale.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse tokenResp = new FakeResponse();
        oauth.doPost(tokenReq, tokenResp);
        assertEquals(HttpServletResponse.SC_OK, tokenResp.status, "token exchange with the stale id works");
        assertTrue(MAPPER.readTree(tokenResp.body()).path("access_token").asText().length() > 0,
                "access token issued");
    }

    @Test
    void authorizeGetUnregisteredRedirectUriRendersErrorPage() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/OTHER") // not registered
                .param("response_type", "code")
                .param("code_challenge", "c")
                .param("code_challenge_method", "S256");
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, resp.status,
                "redirect uri not registered -> 400 error page");
        assertTrue(resp.body().contains("redirect URI is not registered"), "redirect-specific message");
        assertNull(resp.redirect, "no redirect to unverified URI");
    }

    @Test
    void authorizeGetWrongResponseTypeRedirectsWithUnsupportedResponseType() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "token") // not "code"
                .param("code_challenge", "c")
                .param("code_challenge_method", "S256")
                .param("state", "abc");
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertNotNull(resp.redirect, "unsupported response_type redirects to the (verified) uri");
        assertTrue(resp.redirect.startsWith("http://127.0.0.1/cb?"), "redirect uses ? separator");
        assertTrue(resp.redirect.contains("error=unsupported_response_type"),
                "error=unsupported_response_type in redirect");
        assertTrue(resp.redirect.contains("&state=abc"), "state echoed in redirect");
    }

    @Test
    void authorizeGetMissingCodeChallengeRedirectsWithInvalidRequest() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge_method", "S256"); // no code_challenge
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertNotNull(resp.redirect, "missing code_challenge redirects");
        assertTrue(resp.redirect.contains("error=invalid_request"),
                "error=invalid_request when PKCE challenge missing");
    }

    @Test
    void authorizeGetNonS256ChallengeMethodRedirectsWithInvalidRequest() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", "chal")
                .param("code_challenge_method", "plain"); // not S256
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertNotNull(resp.redirect, "non-S256 method redirects");
        assertTrue(resp.redirect.contains("error=invalid_request"),
                "error=invalid_request when method != S256");
    }

    @Test
    void authorizeGetRedirectErrorUsesAmpersandWhenRedirectHasQuery() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb?foo=bar");
        FakeRequest req = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb?foo=bar")
                .param("response_type", "token")
                .param("code_challenge", "c")
                .param("code_challenge_method", "S256");
        FakeResponse resp = new FakeResponse();
        servlet(store).doGet(req, resp);

        assertTrue(resp.redirect.startsWith("http://127.0.0.1/cb?foo=bar&error="),
                "existing query string means the error param is appended with &");
    }

    // =============================================================================================
    // POST /authorize (decision)
    // =============================================================================================

    @Test
    void authorizeDecisionAllowRedirectsWithCodeAndState() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "allow", s256("verifier-xyz"),
                "read", "res", "state 1"); // space to check encoding
        FakeResponse resp = new FakeResponse();
        oauth.doPost(req, resp);

        assertNotNull(resp.redirect, "allow -> redirect to callback");
        assertTrue(resp.redirect.startsWith("http://127.0.0.1/cb?code="),
                "redirect carries code with ? separator");
        assertTrue(resp.redirect.contains("&state=state+1"),
                "state URL-encoded (space -> +) and appended with &");
    }

    @Test
    void authorizeDecisionRequiresOneTimeConsentTransaction() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("decision", "allow")
                .param("code_challenge", s256("v"));
        FakeResponse resp = new FakeResponse();
        oauth.doPost(req, resp);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, resp.status);
        assertNull(resp.redirect);
    }

    @Test
    void authorizeDecisionCannotReuseConsentTransaction() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "deny", s256("v"), null, null, null);
        FakeResponse first = new FakeResponse();
        oauth.doPost(req, first);
        FakeResponse second = new FakeResponse();
        oauth.doPost(req, second);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, second.status);
        assertNull(second.redirect);
    }

    @Test
    void authorizeDecisionRevalidatesScopeAgainstHiddenFieldTampering() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "allow", s256("verifier"), "read", null, "s")
                .param("scope", "server:root");
        FakeResponse resp = new FakeResponse();

        oauth.doPost(req, resp);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, resp.status);
        assertTrue(resp.body().contains("modified"), resp.body());
        assertNull(resp.redirect, "no authorization code is minted");
    }

    @Test
    void authorizeDecisionAllowIssuesConsumableAuthCode() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        String challenge = s256("my-verifier");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "allow", challenge, "read", "res", null);
        FakeResponse resp = new FakeResponse();
        oauth.doPost(req, resp);

        // Extract the code from the redirect and confirm it is a live auth code bound to our params.
        String redirect = resp.redirect;
        int codeIdx = redirect.indexOf("code=") + "code=".length();
        int end = redirect.indexOf('&', codeIdx);
        String code = end < 0 ? redirect.substring(codeIdx) : redirect.substring(codeIdx, end);
        code = java.net.URLDecoder.decode(code, StandardCharsets.UTF_8);

        OAuthStore.AuthCode ac = store.consumeAuthCode(code);
        assertNotNull(ac, "auth code from redirect is consumable");
        assertEquals(c.clientId, ac.clientId, "auth code bound to client");
        assertEquals("http://127.0.0.1/cb", ac.redirectUri, "auth code bound to redirect uri");
        assertEquals(challenge, ac.codeChallenge, "auth code carries PKCE challenge");
        assertEquals("read", ac.scope, "auth code carries scope");
        assertEquals("res", ac.resource, "auth code carries resource");
    }

    @Test
    void authorizeDecisionAllowWithoutStateOmitsStateParam() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "allow", s256("v"), null, null, null);
        FakeResponse resp = new FakeResponse();
        oauth.doPost(req, resp);

        assertNotNull(resp.redirect, "allow -> redirect");
        assertFalse(resp.redirect.contains("state="), "no state param when state absent");
    }

    @Test
    void authorizeDecisionDenyRedirectsWithAccessDenied() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "deny", s256("v"), null, null, "s");
        FakeResponse resp = new FakeResponse();
        oauth.doPost(req, resp);

        assertNotNull(resp.redirect, "deny -> redirect");
        assertTrue(resp.redirect.contains("error=access_denied"), "deny -> error=access_denied");
        assertTrue(resp.redirect.contains("&state=s"), "state echoed on deny");
    }

    @Test
    void authorizeDecisionMissingDecisionTreatedAsDeny() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "deny", s256("v"), null, null, null);
        req.params.remove("decision");
        FakeResponse resp = new FakeResponse();
        oauth.doPost(req, resp);

        assertTrue(resp.redirect.contains("error=access_denied"),
                "any decision != 'allow' (including missing) -> access_denied");
    }

    @Test
    void authorizeDecisionUnknownClientRendersErrorPage() throws IOException {
        FakeRequest req = new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .param("client_id", "mcpc_missing")
                .param("redirect_uri", "http://evil/cb")
                .param("decision", "allow");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, resp.status, "unknown client -> 400");
        assertNull(resp.redirect, "no redirect to unverified URI on decision");
    }

    @Test
    void authorizeDecisionUnregisteredRedirectUriRendersErrorPage() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        FakeRequest req = new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/OTHER")
                .param("decision", "allow");
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(HttpServletResponse.SC_BAD_REQUEST, resp.status,
                "unregistered redirect uri on decision -> 400 error page");
        assertNull(resp.redirect, "no redirect");
    }

    // =============================================================================================
    // POST /token
    // =============================================================================================

    @Test
    void tokenAuthorizationCodeGrantSucceedsAndReturnsTokens() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        String verifier = "verifier-abcdefghijklmnop";
        String code = store.newAuthCode(c.clientId, "http://127.0.0.1/cb", s256(verifier),
                "read", "res");

        FakeRequest req = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(HttpServletResponse.SC_OK, resp.status, "code grant -> 200");
        assertEquals("application/json", resp.contentType, "token response is JSON");
        assertEquals("no-store", resp.headers.get("Cache-Control"), "no-store");
        JsonNode out = MAPPER.readTree(resp.body());
        assertTrue(out.path("access_token").asText().startsWith("mcpt_"), "access_token minted");
        assertEquals("Bearer", out.path("token_type").asText(), "token_type Bearer");
        assertTrue(out.path("refresh_token").asText().startsWith("mcpr_"), "refresh_token minted");
        assertEquals(30L * 24 * 3600, out.path("expires_in").asLong(), "expires_in 30 days");
        assertEquals("read", out.path("scope").asText(), "scope echoed");
    }

    @Test
    void tokenGrantOmitsScopeWhenNull() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        String verifier = "v-1234567890";
        String code = store.newAuthCode(c.clientId, "http://127.0.0.1/cb", s256(verifier),
                null, null); // null scope

        FakeRequest req = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        JsonNode out = MAPPER.readTree(resp.body());
        assertFalse(out.has("scope"), "null scope omitted from token response");
    }

    @Test
    void tokenAuthorizationCodeUnknownCodeReturnsInvalidGrant() throws IOException {
        OAuthStore store = emptyStore();
        FakeRequest req = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code")
                .param("code", "mcpa_nope")
                .param("client_id", "cid")
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", "v");
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(400, resp.status, "unknown code -> 400");
        assertEquals("invalid_grant", MAPPER.readTree(resp.body()).path("error").asText(),
                "invalid_grant for unknown code");
    }

    @Test
    void tokenAuthorizationCodeWrongClientIdReturnsInvalidGrant() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        String verifier = "verifier-x";
        String code = store.newAuthCode(c.clientId, "http://127.0.0.1/cb", s256(verifier), "s", "r");

        FakeRequest req = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("client_id", "different-client")
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(400, resp.status, "client mismatch -> 400");
        assertEquals("invalid_grant", MAPPER.readTree(resp.body()).path("error").asText(),
                "invalid_grant on client mismatch");
    }

    @Test
    void tokenAuthorizationCodeWrongRedirectUriReturnsInvalidGrant() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        String verifier = "verifier-y";
        String code = store.newAuthCode(c.clientId, "http://127.0.0.1/cb", s256(verifier), "s", "r");

        FakeRequest req = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/OTHER")
                .param("code_verifier", verifier);
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(400, resp.status, "redirect uri mismatch -> 400");
        assertEquals("invalid_grant", MAPPER.readTree(resp.body()).path("error").asText(),
                "invalid_grant on redirect uri mismatch");
    }

    @Test
    void tokenAuthorizationCodeBadPkceVerifierReturnsInvalidGrant() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        String code = store.newAuthCode(c.clientId, "http://127.0.0.1/cb", s256("real-verifier"),
                "s", "r");

        FakeRequest req = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", "WRONG-verifier"); // does not hash to the challenge
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(400, resp.status, "PKCE mismatch -> 400");
        assertEquals("invalid_grant", MAPPER.readTree(resp.body()).path("error").asText(),
                "invalid_grant on PKCE verifier mismatch");
    }

    @Test
    void invalidAuthorizationCodeAttemptsDoNotConsumeValidCode() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        String verifier = "verifier-retryable";
        String code = store.newAuthCode(c.clientId, "http://127.0.0.1/cb", s256(verifier), "s", "r");

        FakeRequest wrongClient = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code").param("code", code)
                .param("client_id", "wrong-client").param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse wrongClientResponse = new FakeResponse();
        servlet(store).doPost(wrongClient, wrongClientResponse);
        assertEquals(400, wrongClientResponse.status, "wrong client is rejected");

        FakeRequest wrongRedirect = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code").param("code", code)
                .param("client_id", c.clientId).param("redirect_uri", "http://127.0.0.1/other")
                .param("code_verifier", verifier);
        FakeResponse wrongRedirectResponse = new FakeResponse();
        servlet(store).doPost(wrongRedirect, wrongRedirectResponse);
        assertEquals(400, wrongRedirectResponse.status, "wrong redirect is rejected");

        FakeRequest wrongVerifier = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code").param("code", code)
                .param("client_id", c.clientId).param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", "wrong-verifier");
        FakeResponse wrongVerifierResponse = new FakeResponse();
        servlet(store).doPost(wrongVerifier, wrongVerifierResponse);
        assertEquals(400, wrongVerifierResponse.status, "wrong PKCE verifier is rejected");

        FakeRequest valid = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code").param("code", code)
                .param("client_id", c.clientId).param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse validResponse = new FakeResponse();
        servlet(store).doPost(valid, validResponse);
        assertEquals(200, validResponse.status, "valid retry still redeems the code");
    }

    @Test
    void tokenAuthorizationCodeIsSingleUse() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        String verifier = "verifier-single-use";
        String code = store.newAuthCode(c.clientId, "http://127.0.0.1/cb", s256(verifier), "s", "r");

        FakeRequest req1 = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code").param("code", code)
                .param("client_id", c.clientId).param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse resp1 = new FakeResponse();
        servlet(store).doPost(req1, resp1);
        assertEquals(200, resp1.status, "first code use succeeds");

        FakeRequest req2 = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code").param("code", code)
                .param("client_id", c.clientId).param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse resp2 = new FakeResponse();
        servlet(store).doPost(req2, resp2);
        assertEquals(400, resp2.status, "reusing consumed code -> 400");
        assertEquals("invalid_grant", MAPPER.readTree(resp2.body()).path("error").asText(),
                "invalid_grant on reused code");
    }

    @Test
    void tokenRefreshGrantRotatesAndSucceeds() throws IOException {
        OAuthStore store = emptyStore();
        // refresh() fails closed for a grant whose client record is gone, so the grant must
        // belong to a registered client.
        String cid = store.registerClient(List.of("http://127.0.0.1/cb"), "app").clientId;
        OAuthStore.Tokens issued = store.issueTokens(cid, "read", "res");

        FakeRequest req = new FakeRequest().path("/token")
                .param("grant_type", "refresh_token")
                .param("refresh_token", issued.refreshToken);
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(200, resp.status, "refresh grant -> 200");
        JsonNode out = MAPPER.readTree(resp.body());
        assertTrue(out.path("access_token").asText().startsWith("mcpt_"), "new access token minted");
        assertNotEquals(issued.accessToken, out.path("access_token").asText(),
                "refresh rotates the access token");
        assertEquals("read", out.path("scope").asText(), "scope preserved across refresh");
    }

    @Test
    void tokenRefreshUnknownReturnsInvalidGrant() throws IOException {
        OAuthStore store = emptyStore();
        FakeRequest req = new FakeRequest().path("/token")
                .param("grant_type", "refresh_token")
                .param("refresh_token", "mcpr_unknown");
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(400, resp.status, "unknown refresh token -> 400");
        assertEquals("invalid_grant", MAPPER.readTree(resp.body()).path("error").asText(),
                "invalid_grant for unknown refresh token");
    }

    @Test
    void tokenUnsupportedGrantTypeReturns400() throws IOException {
        OAuthStore store = emptyStore();
        FakeRequest req = new FakeRequest().path("/token").param("grant_type", "password");
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(400, resp.status, "unsupported grant type -> 400");
        JsonNode out = MAPPER.readTree(resp.body());
        assertEquals("unsupported_grant_type", out.path("error").asText(),
                "unsupported_grant_type error");
        assertEquals("The requested grant type is not supported.", out.path("error_description").asText(),
                "unsupported grant type is not reflected in the response");
    }

    @Test
    void tokenAndRevokeRejectOversizedPublicParameters() throws IOException {
        String oversized = "x".repeat(513);
        OAuthStore store = emptyStore();

        FakeRequest refresh = new FakeRequest().path("/token")
                .param("grant_type", "refresh_token").param("refresh_token", oversized);
        FakeResponse refreshResponse = new FakeResponse();
        servlet(store).doPost(refresh, refreshResponse);
        assertEquals(400, refreshResponse.status, "oversized refresh token is rejected");
        assertEquals("invalid_grant", MAPPER.readTree(refreshResponse.body()).path("error").asText());

        FakeRequest revoke = new FakeRequest().path("/revoke").param("token", oversized);
        FakeResponse revokeResponse = new FakeResponse();
        servlet(store).doPost(revoke, revokeResponse);
        assertEquals(200, revokeResponse.status, "oversized revoke token is safely ignored");

        FakeRequest grant = new FakeRequest().path("/token")
                .param("grant_type", "x".repeat(33));
        FakeResponse grantResponse = new FakeResponse();
        servlet(store).doPost(grant, grantResponse);
        JsonNode grantError = MAPPER.readTree(grantResponse.body());
        assertEquals(400, grantResponse.status, "oversized grant type is rejected");
        assertEquals("unsupported_grant_type", grantError.path("error").asText());
        assertEquals("The requested grant type is not supported.",
                grantError.path("error_description").asText(), "grant type is not reflected");
    }

    @Test
    void tokenNullGrantTypeReturnsUnsupportedGrantType() throws IOException {
        OAuthStore store = emptyStore();
        FakeRequest req = new FakeRequest().path("/token"); // no grant_type
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(400, resp.status, "missing grant type -> 400");
        assertEquals("unsupported_grant_type", MAPPER.readTree(resp.body()).path("error").asText(),
                "null grant_type falls through to unsupported_grant_type");
    }

    // =============================================================================================
    // POST /revoke (RFC 7009)
    // =============================================================================================

    @Test
    void revokeKnownTokenReturns200AndDropsIt() throws IOException {
        OAuthStore store = emptyStore();
        String cid = store.registerClient(List.of("http://a/cb"), "app").clientId;
        OAuthStore.Tokens issued = store.issueTokens(cid, "read", "res");
        OAuthStore.TokenIdentity identity = store.authenticate(issued.accessToken);
        String[] revoked = new String[2];
        assertTrue(store.isValidAccessToken(issued.accessToken), "token valid before revoke");

        FakeRequest req = new FakeRequest().path("/revoke").param("token", issued.accessToken);
        FakeResponse resp = new FakeResponse();
        new OAuthServlet(store, MAPPER, (clientId, grantId) -> {
            revoked[0] = clientId;
            revoked[1] = grantId;
        }).doPost(req, resp);

        assertEquals(HttpServletResponse.SC_OK, resp.status, "revoke -> 200");
        assertEquals("no-store", resp.headers.get("Cache-Control"), "no-store header set");
        assertFalse(store.isValidAccessToken(issued.accessToken), "token dropped after revoke");
        assertEquals(cid, revoked[0]);
        assertEquals(identity.grantId(), revoked[1]);
    }

    @Test
    void revokeWriteAheadFailureReturns503AndKeepsGrantLive() throws IOException {
        OAuthStore store = emptyStore();
        String clientId = store.registerClient(List.of("http://a/cb"), "app").clientId;
        OAuthStore.Tokens issued = store.issueTokens(clientId, "read", "res");
        boolean[] executed = new boolean[1];
        OAuthServlet.GrantRevoker revoker = new OAuthServlet.GrantRevoker() {
            @Override
            public void prepare(String ignoredClientId, String ignoredGrantId) {
                throw new IllegalStateException("journal unavailable");
            }

            @Override
            public void revoke(String ignoredClientId, String ignoredGrantId) {
                executed[0] = true;
            }
        };
        FakeRequest req = new FakeRequest().path("/revoke").param("token", issued.accessToken);
        FakeResponse resp = new FakeResponse();

        new OAuthServlet(store, MAPPER, revoker).doPost(req, resp);

        assertEquals(HttpServletResponse.SC_SERVICE_UNAVAILABLE, resp.status);
        assertTrue(store.isValidAccessToken(issued.accessToken));
        assertFalse(executed[0]);
        assertEquals("no-store", resp.headers.get("Cache-Control"));
    }

    @Test
    void revokeUnknownTokenStillReturns200() throws IOException {
        // RFC 7009 mandates 200 whether or not the token was recognised.
        OAuthStore store = emptyStore();
        FakeRequest req = new FakeRequest().path("/revoke").param("token", "mcpt_never-existed");
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(HttpServletResponse.SC_OK, resp.status, "unknown token revoke -> 200");
        assertEquals("no-store", resp.headers.get("Cache-Control"), "no-store header set");
    }

    @Test
    void revokeNullTokenStillReturns200() throws IOException {
        OAuthStore store = emptyStore();
        FakeRequest req = new FakeRequest().path("/revoke"); // no token param
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(HttpServletResponse.SC_OK, resp.status, "null token revoke -> 200");
    }

    // =============================================================================================
    // enc / URL-encoding behaviour (observed through the redirect targets)
    // =============================================================================================

    @Test
    void redirectEncodesSpaceAsPlusInState() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "deny", s256("v"), null, null, "a b");
        FakeResponse resp = new FakeResponse();
        oauth.doPost(req, resp);

        assertTrue(resp.redirect.contains("state=a+b"),
                "URLEncoder encodes space as + (application/x-www-form-urlencoded)");
    }

    @Test
    void redirectEncodesReservedCharactersInState() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "deny", s256("v"), null, null,
                "a/b&c=d");
        FakeResponse resp = new FakeResponse();
        oauth.doPost(req, resp);

        assertTrue(resp.redirect.contains("state=a%2Fb%26c%3Dd"),
                "slash, ampersand and equals are percent-encoded in the state value");
    }

    @Test
    void redirectEncodesGeneratedAuthCode() throws IOException {
        // The code itself is url-safe base64 (no reserved chars), so it round-trips unescaped, but
        // confirm the code= param is present and decodes back to a live auth code.
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        FakeRequest req = authorizationPost(oauth, c, "allow", s256("v"), null, null, null);
        FakeResponse resp = new FakeResponse();
        oauth.doPost(req, resp);

        assertTrue(resp.redirect.contains("code=mcpa_"), "generated auth code present in redirect");
    }

    // ---------------------------------------------------------------------------------------------
    // Same-machine gate: the consent-less flow must not be drivable from another host
    // ---------------------------------------------------------------------------------------------

    /** 203.0.113.x (TEST-NET-3) is reserved for documentation - never a local interface address. */
    private static final String REMOTE_ADDR = "203.0.113.9";

    @Test
    void remotePeerCannotRegister() throws IOException {
        FakeRequest req = new FakeRequest().path("/register").from(REMOTE_ADDR)
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"]}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);

        assertEquals(403, resp.status);
        assertTrue(resp.body().contains("access_denied"), resp.body());
        assertTrue(resp.body().contains("static bearer token"),
                "the 403 must point remote clients at the supported auth path: " + resp.body());
    }

    @Test
    void remotePeerCannotDriveTheAuthorizeDecision() throws IOException {
        // The Allow decision is bound to nothing but reachability, so a remote POST
        // decision=allow would mint a code with zero user involvement - the exact hole the
        // gate closes for non-loopback binds.
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        FakeRequest req = new FakeRequest().path("/authorize").from(REMOTE_ADDR)
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("decision", "allow")
                .param("code_challenge", s256("v"));
        FakeResponse resp = new FakeResponse();
        servlet(store).doPost(req, resp);

        assertEquals(403, resp.status);
        assertNull(resp.redirect, "no authorization code may be minted for a remote peer");
    }

    @Test
    void remotePeerCannotRenderTheConsentPage() throws IOException {
        FakeRequest req = new FakeRequest().path("/authorize").from(REMOTE_ADDR);
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doGet(req, resp);
        assertEquals(403, resp.status);
    }

    @Test
    void ipv6LoopbackPeerPassesTheGate() throws IOException {
        FakeRequest req = new FakeRequest().path("/register").from("::1")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"]}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);
        assertEquals(201, resp.status, "IPv6 loopback is as local as 127.0.0.1: " + resp.body());
    }

    @Test
    void unparseablePeerAddressFailsClosed() throws IOException {
        FakeRequest req = new FakeRequest().path("/register").from("not-an-address")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"]}");
        FakeResponse resp = new FakeResponse();
        servlet(emptyStore()).doPost(req, resp);
        assertEquals(403, resp.status);
    }

    // ---------------------------------------------------------------------------------------------
    // Dynamic loopback ports, IPv6 CSP, Basic auth fallback, and response hygiene
    // ---------------------------------------------------------------------------------------------

    @Test
    void authorizeAndTokenSupportDynamicLoopbackPortForExistingClient() throws IOException {
        OAuthStore store = emptyStore();
        OAuthServlet oauth = servlet(store);
        OAuthStore.Client c = register(store, "http://127.0.0.1:50001/cb");
        String verifier = "dynamic-port-verifier-123456";

        FakeRequest get = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1:59999/cb")
                .param("response_type", "code")
                .param("code_challenge", s256(verifier))
                .param("code_challenge_method", "S256")
                .param("state", "s1");
        FakeResponse consent = new FakeResponse();
        oauth.doGet(get, consent);
        assertEquals(200, consent.status);

        String marker = "name=\"csrf_token\" value=\"";
        int start = consent.body().indexOf(marker) + marker.length();
        String csrf = consent.body().substring(start, consent.body().indexOf('"', start));

        String consentCookie = consent.consentCookiePair();
        FakeRequest post = new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .header("Cookie", consentCookie)
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1:59999/cb")
                .param("response_type", "code")
                .param("code_challenge", s256(verifier))
                .param("code_challenge_method", "S256")
                .param("state", "s1")
                .param("decision", "allow")
                .param("csrf_token", csrf);
        FakeResponse decision = new FakeResponse();
        oauth.doPost(post, decision);
        assertEquals("no-store", decision.headers.get("Cache-Control"));
        assertTrue(decision.redirect.startsWith("http://127.0.0.1:59999/cb?code="));
        String code = decision.redirect.replaceAll(".*[?&]code=([^&]+).*", "$1");

        FakeRequest tokenReq = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://127.0.0.1:59999/cb")
                .param("code_verifier", verifier);
        FakeResponse tokenResp = new FakeResponse();
        oauth.doPost(tokenReq, tokenResp);
        assertEquals(200, tokenResp.status);
    }

    @Test
    void ipv6LoopbackRedirectIsAllowedInCspFormAction() throws IOException {
        assertEquals("http://[::1]:54321", OAuthServlet.redirectSource("http://[::1]:54321/cb"));
        OAuthStore store = emptyStore();
        OAuthStore.Client c = register(store, "http://[::1]:54321/cb");
        FakeRequest get = new FakeRequest().path("/authorize")
                .param("client_id", c.clientId)
                .param("redirect_uri", "http://[::1]:54321/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-ipv6"))
                .param("code_challenge_method", "S256");
        FakeResponse consent = new FakeResponse();
        servlet(store).doGet(get, consent);
        assertEquals(200, consent.status);
        assertTrue(consent.headers.get("Content-Security-Policy")
                .contains("form-action 'self' http://[::1]:54321"));
    }

    @Test
    void tokenSupportsBasicAuthClientIdWithEmptySecretAndRejectsNonEmptySecret() throws IOException {
        OAuthStore store = emptyStore();
        OAuthServlet oauth = servlet(store);
        OAuthStore.Client c = register(store, "http://127.0.0.1/cb");
        String verifier = "basic-auth-verifier";
        String code = store.newAuthCode(c.clientId, "http://127.0.0.1/cb", s256(verifier), "", null);
        String validBasic = "Basic " + java.util.Base64.getEncoder().encodeToString(
                (c.clientId + ":").getBytes(StandardCharsets.UTF_8));
        String secretBasic = "Basic " + java.util.Base64.getEncoder().encodeToString(
                (c.clientId + ":secret").getBytes(StandardCharsets.UTF_8));

        FakeRequest rejected = new FakeRequest().path("/token")
                .header("Authorization", secretBasic)
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse rejectedResp = new FakeResponse();
        oauth.doPost(rejected, rejectedResp);
        assertEquals(400, rejectedResp.status);

        FakeRequest accepted = new FakeRequest().path("/token")
                .header("Authorization", validBasic)
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse acceptedResp = new FakeResponse();
        oauth.doPost(accepted, acceptedResp);
        assertEquals(200, acceptedResp.status);
        JsonNode out = MAPPER.readTree(acceptedResp.body());
        assertFalse(out.has("scope"), "blank scope should be omitted");

        // Refresh with Basic client_id succeeds, while a different client_id fails.
        FakeRequest wrongClientRefresh = new FakeRequest().path("/token")
                .param("grant_type", "refresh_token")
                .param("refresh_token", out.path("refresh_token").asText())
                .param("client_id", register(store, "http://127.0.0.1/other").clientId);
        FakeResponse wrongRefreshResp = new FakeResponse();
        oauth.doPost(wrongClientRefresh, wrongRefreshResp);
        assertEquals(400, wrongRefreshResp.status);

        FakeRequest validRefresh = new FakeRequest().path("/token")
                .header("Authorization", validBasic)
                .param("grant_type", "refresh_token")
                .param("refresh_token", out.path("refresh_token").asText());
        FakeResponse validRefreshResp = new FakeResponse();
        oauth.doPost(validRefresh, validRefreshResp);
        assertEquals(200, validRefreshResp.status);
    }

    @Test
    void tokenRefreshReuseCallbackFailureReturns503InsteadOf500() throws IOException {
        OAuthStore store = new OAuthStore(() -> "tok", () -> null, json -> { }, true, 0);
        store.setLifecycleListener(new OAuthStore.LifecycleListener() {
            @Override
            public void onRefreshReuseDetected(String clientId, String grantId) {
                throw new IllegalStateException("journal full");
            }
        });
        OAuthServlet oauth = servlet(store);
        OAuthStore.Client c = store.registerClient(List.of("http://127.0.0.1/cb"), "app");
        OAuthStore.Tokens t1 = store.issueTokens(c.clientId, "read", null);
        assertNotNull(store.refresh(t1.refreshToken, c.clientId));

        FakeRequest replay = new FakeRequest().path("/token")
                .param("grant_type", "refresh_token")
                .param("refresh_token", t1.refreshToken)
                .param("client_id", c.clientId);
        FakeResponse resp = new FakeResponse();
        oauth.doPost(replay, resp);
        assertEquals(503, resp.status);
        assertEquals("temporarily_unavailable", MAPPER.readTree(resp.body()).path("error").asText());
    }

    @Test
    void authorizeGetRejectsBlankCodeChallengeAndPreservesAllowlistedNameOnStaleClient()
            throws IOException {
        OAuthStore store = emptyStore();
        OAuthServlet oauth = servlet(store);
        FakeRequest blankChallenge = new FakeRequest().path("/authorize")
                .param("client_id", "mcpc_stale-agy")
                .param("redirect_uri", "https://antigravity.google/oauth-callback")
                .param("response_type", "code")
                .param("code_challenge", "   ")
                .param("code_challenge_method", "S256")
                .param("state", "st");
        FakeResponse blankResp = new FakeResponse();
        oauth.doGet(blankChallenge, blankResp);
        assertTrue(blankResp.redirect.contains("error=invalid_request"));
        assertEquals("no-store", blankResp.headers.get("Cache-Control"));
        assertTrue(store.listClients().isEmpty(),
                "GET /authorize must not persist a stale client before human approval");

        // Stale aliased client switching to a second valid redirect URI renders the allowlisted
        // display name on GET, and materializes only on approved POST.
        FakeRequest switchUri = new FakeRequest().path("/authorize")
                .param("client_id", "mcpc_stale-agy")
                .param("redirect_uri", "http://127.0.0.1:43210/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-switch"))
                .param("code_challenge_method", "S256");
        FakeResponse switchResp = new FakeResponse();
        oauth.doGet(switchUri, switchResp);
        assertEquals(200, switchResp.status);
        assertTrue(store.listClients().isEmpty(),
                "GET consent page must still not persist a stale client");

        String marker = "name=\"csrf_token\" value=\"";
        int start = switchResp.body().indexOf(marker) + marker.length();
        String csrf = switchResp.body().substring(start, switchResp.body().indexOf('"', start));
        FakeRequest postAllow = new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .header("Cookie", switchResp.consentCookiePair())
                .param("client_id", "mcpc_stale-agy")
                .param("redirect_uri", "http://127.0.0.1:43210/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-switch"))
                .param("code_challenge_method", "S256")
                .param("csrf_token", csrf)
                .param("decision", "allow");
        FakeResponse allowResp = new FakeResponse();
        oauth.doPost(postAllow, allowResp);
        assertTrue(allowResp.redirect != null && allowResp.redirect.contains("code="));
        assertEquals(1, store.listClients().size());
    }

    @Test
    void consentPageDisclosesCapabilitiesAndAllowsReadOnlyDowngrade() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);
        String verifier = "verifier-readonly-downgrade";

        // Omitted scope discloses default full local-admin capabilities, warning, and read-only button.
        FakeRequest getReq = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256(verifier))
                .param("code_challenge_method", "S256");
        FakeResponse getResp = new FakeResponse();
        oauth.doGet(getReq, getResp);
        assertEquals(200, getResp.status);
        String html = getResp.body();
        assertTrue(html.contains("default when omitted"), html);
        assertTrue(html.contains("filesystem:external"), html);
        assertTrue(html.contains("network:access"), html);
        assertTrue(html.contains("local:admin"), html);
        assertTrue(html.contains("High-privilege access"), html);
        assertTrue(html.contains("allow_readonly"), html);

        String marker = "name=\"csrf_token\" value=\"";
        int start = html.indexOf(marker) + marker.length();
        String csrf = html.substring(start, html.indexOf('"', start));
        FakeRequest postReq = new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .header("Cookie", getResp.consentCookiePair())
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256(verifier))
                .param("code_challenge_method", "S256")
                .param("csrf_token", csrf)
                .param("decision", "allow_readonly");
        FakeResponse postResp = new FakeResponse();
        oauth.doPost(postReq, postResp);
        assertNotNull(postResp.redirect);
        String codePrefix = "code=";
        int codeStart = postResp.redirect.indexOf(codePrefix) + codePrefix.length();
        int codeEnd = postResp.redirect.indexOf('&', codeStart);
        String code = codeEnd < 0 ? postResp.redirect.substring(codeStart)
                : postResp.redirect.substring(codeStart, codeEnd);

        FakeRequest tokenReq = new FakeRequest().path("/token")
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("code_verifier", verifier);
        FakeResponse tokenResp = new FakeResponse();
        oauth.doPost(tokenReq, tokenResp);
        assertEquals(200, tokenResp.status);
        JsonNode out = MAPPER.readTree(tokenResp.body());
        assertEquals("read", out.path("scope").asText(),
                "allow_readonly must downgrade the granted scope to read");
        assertEquals(java.util.Set.of("ontology:read"),
                store.authenticate(out.path("access_token").asText()).principal().capabilities());

        // Read-only request omits high-privilege warning.
        FakeRequest readOnlyGet = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("scope", "read")
                .param("code_challenge", s256("v2"))
                .param("code_challenge_method", "S256");
        FakeResponse readOnlyResp = new FakeResponse();
        oauth.doGet(readOnlyGet, readOnlyResp);
        assertFalse(readOnlyResp.body().contains("High-privilege access"));
        assertTrue(readOnlyResp.body().contains("ontology:read"));
    }

    @Test
    void defaultServletFailsClosedWithoutConsentApproverAndExplicitDenialRejects() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = register(store, "http://127.0.0.1/cb");
        OAuthServlet defaultServlet = new OAuthServlet(store, MAPPER, (c, g) -> { });
        OAuthServlet denyingServlet = new OAuthServlet(store, MAPPER, (c, g) -> { }, req -> false);

        for (OAuthServlet s : List.of(defaultServlet, denyingServlet)) {
            FakeRequest getReq = new FakeRequest().path("/authorize")
                    .param("client_id", client.clientId)
                    .param("redirect_uri", "http://127.0.0.1/cb")
                    .param("response_type", "code")
                    .param("code_challenge", s256("v-deny"))
                    .param("code_challenge_method", "S256");
            FakeResponse getResp = new FakeResponse();
            s.doGet(getReq, getResp);
            String marker = "name=\"csrf_token\" value=\"";
            int start = getResp.body().indexOf(marker) + marker.length();
            String csrf = getResp.body().substring(start, getResp.body().indexOf('"', start));

            FakeRequest postReq = new FakeRequest().path("/authorize")
                    .header("Origin", "http://127.0.0.1:8123")
                    .header("Sec-Fetch-Site", "same-origin")
                    .header("Sec-Fetch-Mode", "navigate")
                    .header("Sec-Fetch-Dest", "document")
                    .header("Cookie", getResp.consentCookiePair())
                    .param("client_id", client.clientId)
                    .param("redirect_uri", "http://127.0.0.1/cb")
                    .param("response_type", "code")
                    .param("code_challenge", s256("v-deny"))
                    .param("code_challenge_method", "S256")
                    .param("csrf_token", csrf)
                    .param("decision", "allow");
            FakeResponse postResp = new FakeResponse();
            s.doPost(postReq, postResp);
            assertTrue(postResp.redirect != null && postResp.redirect.contains("error=access_denied"),
                    "missing/denying ConsentApprover must fail closed with access_denied");
        }
    }

    @Test
    void rejectsDnsRebindingHostCrossOriginAndCrossSiteRequests() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);

        FakeRequest dnsRebindGet = new FakeRequest().path("/authorize")
                .header("Host", "evil.com:8123")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v"))
                .param("code_challenge_method", "S256");
        FakeResponse dnsRebindResp = new FakeResponse();
        oauth.doGet(dnsRebindGet, dnsRebindResp);
        assertEquals(403, dnsRebindResp.status);

        FakeRequest crossOriginPost = new FakeRequest().path("/register")
                .header("Origin", "https://evil.com")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"]}");
        FakeResponse crossOriginResp = new FakeResponse();
        oauth.doPost(crossOriginPost, crossOriginResp);
        assertEquals(403, crossOriginResp.status);

        FakeRequest crossSitePost = new FakeRequest().path("/register")
                .header("Sec-Fetch-Site", "cross-site")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"]}");
        FakeResponse crossSiteResp = new FakeResponse();
        oauth.doPost(crossSitePost, crossSiteResp);
        assertEquals(403, crossSiteResp.status);
    }

    @Test
    void consentAndErrorPagesIncludeAntiFramingAndNoStoreHeaders() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);

        FakeRequest getReq = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-csp"))
                .param("code_challenge_method", "S256");
        FakeResponse getResp = new FakeResponse();
        oauth.doGet(getReq, getResp);
        assertEquals(200, getResp.status);
        assertTrue(getResp.headers.get("Content-Security-Policy").contains("frame-ancestors 'none'"));
        assertEquals("DENY", getResp.headers.get("X-Frame-Options"));
        assertEquals("same-origin", getResp.headers.get("Referrer-Policy"));
        assertEquals("no-store", getResp.headers.get("Cache-Control"));

        FakeRequest badReq = new FakeRequest().path("/authorize")
                .param("client_id", "unknown")
                .param("redirect_uri", "https://evil.com/cb");
        FakeResponse errResp = new FakeResponse();
        oauth.doGet(badReq, errResp);
        assertEquals(400, errResp.status);
        assertTrue(errResp.headers.get("Content-Security-Policy").contains("frame-ancestors 'none'"));
        assertEquals("DENY", errResp.headers.get("X-Frame-Options"));
        assertEquals("no-referrer", errResp.headers.get("Referrer-Policy"));
        assertEquals("no-store", errResp.headers.get("Cache-Control"));
    }

    @Test
    void consentFormPostAcceptsSameOriginRejectsNullOriginAndRedirectsWithNoReferrer() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);

        // 1. GET /authorize returns 200 with Referrer-Policy: same-origin and csrf_token.
        FakeRequest getReq = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-origin-allow"))
                .param("code_challenge_method", "S256");
        FakeResponse getResp = new FakeResponse();
        oauth.doGet(getReq, getResp);
        assertEquals(200, getResp.status);
        assertEquals("same-origin", getResp.headers.get("Referrer-Policy"));
        String marker = "name=\"csrf_token\" value=\"";
        int start = getResp.body().indexOf(marker) + marker.length();
        String allowCsrf = getResp.body().substring(start, getResp.body().indexOf('"', start));

        // 2. POST /authorize with same-origin Origin + Sec-Fetch-Site and decision=allow succeeds.
        FakeRequest allowPost = new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .header("Cookie", getResp.consentCookiePair())
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-origin-allow"))
                .param("code_challenge_method", "S256")
                .param("csrf_token", allowCsrf)
                .param("decision", "allow");
        FakeResponse allowResp = new FakeResponse();
        oauth.doPost(allowPost, allowResp);
        assertNotNull(allowResp.redirect);
        assertTrue(allowResp.redirect.contains("code="));
        assertEquals("no-referrer", allowResp.headers.get("Referrer-Policy"));
        assertTrue(allowResp.setCookies.stream().anyMatch(c -> c.contains("protege_mcp_consent=;") && c.contains("Max-Age=0")),
                "POST /authorize must clear the single-use consent cookie");

        // 3. POST /authorize with Origin: null is still rejected with 403.
        FakeRequest nullOriginPost = new FakeRequest().path("/authorize")
                .header("Origin", "null")
                .header("Sec-Fetch-Site", "same-origin")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-origin-allow"))
                .param("code_challenge_method", "S256")
                .param("csrf_token", allowCsrf)
                .param("decision", "allow");
        FakeResponse nullOriginResp = new FakeResponse();
        oauth.doPost(nullOriginPost, nullOriginResp);
        assertEquals(403, nullOriginResp.status);
        assertTrue(nullOriginResp.body().contains("Cross-origin or missing-Origin OAuth consent requests are forbidden"));

        // 4. POST /authorize with same-origin Origin and decision=deny redirects with Referrer-Policy: no-referrer.
        FakeRequest denyGet = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-origin-deny"))
                .param("code_challenge_method", "S256");
        FakeResponse denyGetResp = new FakeResponse();
        oauth.doGet(denyGet, denyGetResp);
        int denyStart = denyGetResp.body().indexOf(marker) + marker.length();
        String denyCsrf = denyGetResp.body().substring(denyStart, denyGetResp.body().indexOf('"', denyStart));

        FakeRequest denyPost = new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .header("Cookie", denyGetResp.consentCookiePair())
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-origin-deny"))
                .param("code_challenge_method", "S256")
                .param("csrf_token", denyCsrf)
                .param("decision", "deny");
        FakeResponse denyResp = new FakeResponse();
        oauth.doPost(denyPost, denyResp);
        assertNotNull(denyResp.redirect);
        assertTrue(denyResp.redirect.contains("error=access_denied"));
        assertEquals("no-referrer", denyResp.headers.get("Referrer-Policy"));
    }

    @Test
    void staleGetFloodDoesNotGrowStoreAndRegistrationRateLimitApplies() throws IOException {
        OAuthStore store = emptyStore();
        OAuthServlet oauth = new OAuthServlet(store, MAPPER, (c, g) -> { }, req -> true, 2);

        for (int i = 0; i < 10; i++) {
            FakeRequest staleGet = new FakeRequest().path("/authorize")
                    .param("client_id", "mcpc_flood_" + i)
                    .param("redirect_uri", "http://127.0.0.1/cb")
                    .param("response_type", "code")
                    .param("code_challenge", s256("v-" + i))
                    .param("code_challenge_method", "S256");
            FakeResponse resp = new FakeResponse();
            oauth.doGet(staleGet, resp);
            assertEquals(200, resp.status);
        }
        assertTrue(store.listClients().isEmpty(),
                "repeated stale GET /authorize must not create or persist clients");

        // DCR rate limit triggers 429 on 3rd request within window.
        for (int i = 0; i < 2; i++) {
            FakeResponse ok = new FakeResponse();
            oauth.doPost(new FakeRequest().path("/register")
                    .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"]}"), ok);
            assertEquals(201, ok.status);
        }
        FakeResponse limited = new FakeResponse();
        oauth.doPost(new FakeRequest().path("/register")
                .jsonBody("{\"redirect_uris\":[\"http://127.0.0.1/cb\"]}"), limited);
        assertEquals(429, limited.status);
    }

    @Test
    void consentPostRequiresOriginFetchMetadataAndBoundCookie() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = register(store, "http://127.0.0.1/cb");
        OAuthServlet oauth = servlet(store);

        FakeRequest getReq = new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-hardened"))
                .param("code_challenge_method", "S256");
        FakeResponse getResp = new FakeResponse();
        oauth.doGet(getReq, getResp);
        assertEquals(200, getResp.status);
        String marker = "name=\"csrf_token\" value=\"";
        int start = getResp.body().indexOf(marker) + marker.length();
        String csrf = getResp.body().substring(start, getResp.body().indexOf('"', start));
        String cookie = getResp.consentCookiePair();

        // Missing Origin -> 403
        FakeResponse missingOrigin = new FakeResponse();
        oauth.doPost(new FakeRequest().path("/authorize")
                .header("Cookie", cookie)
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-hardened"))
                .param("code_challenge_method", "S256")
                .param("csrf_token", csrf)
                .param("decision", "allow"), missingOrigin);
        assertEquals(403, missingOrigin.status);

        // Sec-Fetch-Site: none / same-site / cross-site -> 403
        for (String site : List.of("none", "same-site", "cross-site")) {
            FakeResponse badSite = new FakeResponse();
            oauth.doPost(new FakeRequest().path("/authorize")
                    .header("Origin", "http://127.0.0.1:8123")
                    .header("Sec-Fetch-Site", site)
                    .header("Cookie", cookie)
                    .param("client_id", client.clientId)
                    .param("redirect_uri", "http://127.0.0.1/cb")
                    .param("response_type", "code")
                    .param("code_challenge", s256("v-hardened"))
                    .param("code_challenge_method", "S256")
                    .param("csrf_token", csrf)
                    .param("decision", "allow"), badSite);
            assertEquals(403, badSite.status, "Sec-Fetch-Site=" + site + " must be rejected");
        }

        // Sec-Fetch-Mode: cors or Sec-Fetch-Dest: empty -> 403
        FakeResponse badMode = new FakeResponse();
        oauth.doPost(new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "cors")
                .header("Cookie", cookie)
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-hardened"))
                .param("code_challenge_method", "S256")
                .param("csrf_token", csrf)
                .param("decision", "allow"), badMode);
        assertEquals(403, badMode.status);

        FakeResponse badDest = new FakeResponse();
        oauth.doPost(new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "empty")
                .header("Cookie", cookie)
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-hardened"))
                .param("code_challenge_method", "S256")
                .param("csrf_token", csrf)
                .param("decision", "allow"), badDest);
        assertEquals(403, badDest.status);

        // Missing or wrong protege_mcp_consent cookie -> 400 and no auth code minted
        FakeResponse missingCookie = new FakeResponse();
        oauth.doPost(new FakeRequest().path("/authorize")
                .header("Origin", "http://127.0.0.1:8123")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("code_challenge", s256("v-hardened"))
                .param("code_challenge_method", "S256")
                .param("csrf_token", csrf)
                .param("decision", "allow"), missingCookie);
        assertEquals(400, missingCookie.status);
        assertNull(missingCookie.redirect);
    }

    @Test
    void profileScopesRenderConsentAndRejectInvalidProfileScopesFailClosed() throws IOException {
        OAuthStore store = emptyStore();
        OAuthStore.Client client = store.registerClient(
                java.util.List.of("http://127.0.0.1/cb"), "Profile Test Client");
        OAuthServlet oauth = servlet(store);

        FakeResponse validResp = new FakeResponse();
        oauth.doGet(new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("scope", "profile:qc-only")
                .param("code_challenge", s256("v-prof"))
                .param("code_challenge_method", "S256"), validResp);
        assertEquals(200, validResp.status);
        assertTrue(validResp.body().contains("profile:qc-only"), validResp.body());
        assertTrue(validResp.body().contains("Restrict session MCP tool profile ceiling"),
                validResp.body());
        assertFalse(validResp.body().contains("High-privilege access"));

        FakeResponse invalidResp = new FakeResponse();
        oauth.doGet(new FakeRequest().path("/authorize")
                .param("client_id", client.clientId)
                .param("redirect_uri", "http://127.0.0.1/cb")
                .param("response_type", "code")
                .param("scope", "profile:not-a-profile")
                .param("state", "st-1")
                .param("code_challenge", s256("v-prof"))
                .param("code_challenge_method", "S256"), invalidResp);
        assertNotNull(invalidResp.redirect);
        assertTrue(invalidResp.redirect.contains("error=invalid_scope"), invalidResp.redirect);
    }
}
