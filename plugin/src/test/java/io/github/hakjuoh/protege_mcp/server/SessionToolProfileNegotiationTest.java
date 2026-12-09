package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.protege.editor.core.prefs.Preferences;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator;

/**
 * End-to-end HTTP integration tests for per-session {@code tool-profile} negotiation, ceiling
 * enforcement, OAuth {@code profile:<id>} scope limits, and post-initialize pinning
 * (ADR 0011 Decision #6).
 */
final class SessionToolProfileNegotiationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Preferences prefs;
    private String savedPort;
    private String savedToken;
    private String savedToolProfile;
    private String savedBind;
    private String savedReadOnly;
    private HttpClient http;

    @BeforeEach
    void setup() {
        prefs = McpConfig.prefs();
        savedPort = String.valueOf(prefs.getInt(McpConfig.KEY_PORT, McpConfig.DEFAULT_PORT));
        savedToken = prefs.getString(McpConfig.KEY_TOKEN, "");
        savedToolProfile = prefs.getString(McpConfig.KEY_TOOL_PROFILE, "");
        savedBind = prefs.getString(McpConfig.KEY_BIND_ADDRESS, McpConfig.DEFAULT_BIND_ADDRESS);
        savedReadOnly = String.valueOf(prefs.getBoolean(McpConfig.KEY_READ_ONLY, false));
        prefs.putInt(McpConfig.KEY_PORT, 0);
        prefs.putString(McpConfig.KEY_BIND_ADDRESS, McpConfig.DEFAULT_BIND_ADDRESS);
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, false);
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void teardown() {
        prefs.putInt(McpConfig.KEY_PORT, Integer.parseInt(savedPort));
        prefs.putString(McpConfig.KEY_TOKEN, savedToken);
        prefs.putString(McpConfig.KEY_TOOL_PROFILE, savedToolProfile);
        prefs.putString(McpConfig.KEY_BIND_ADDRESS, savedBind);
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, Boolean.parseBoolean(savedReadOnly));
    }

    @Test
    void concurrentHttpSessionsNegotiateAndEnforceDistinctProfilesWithoutRestart() throws Exception {
        prefs.putString(McpConfig.KEY_TOOL_PROFILE, "full");
        McpServerController controller = newController();
        try {
            controller.start();
            String endpoint = controller.getEndpointUrl();
            String token = controller.getToken();

            // Session 1: ?tool_profile=qc-only
            String qcSession = initializeSession(
                    endpoint + "?tool_profile=qc-only", token, null, null);
            Set<String> qcTools = listTools(endpoint + "?tool_profile=qc-only", token, qcSession, null);
            assertTrue(qcTools.contains("run_project_qc"));
            assertTrue(qcTools.contains("semantic_diff"));
            assertFalse(qcTools.contains("apply_changes"));
            assertFalse(qcTools.contains("prepare_release"));

            // Session 2 on the SAME server: X-Protege-Tool-Profile: authoring
            String authSession = initializeSession(
                    endpoint, token, "authoring", null);
            Set<String> authTools = listTools(endpoint, token, authSession, "authoring");
            assertTrue(authTools.contains("apply_changes"));
            assertFalse(authTools.contains("prepare_release"));
            assertFalse(authTools.contains("get_project_policy"));

            // Session 3 on the SAME server: initialize._meta.tool_profile = read-only
            String metaSession = initializeSession(endpoint, token, null,
                    Map.of("_meta", Map.of("tool_profile", "read-only")));
            Set<String> readOnlyTools = listTools(endpoint, token, metaSession, null);
            assertTrue(readOnlyTools.contains("list_ontologies"));
            assertTrue(readOnlyTools.contains("search_external_terms"));
            assertFalse(readOnlyTools.contains("apply_changes"));

            // Session 4 on the SAME server: capabilities.experimental["protege-mcp/tool-profile"]
            String expSession = initializeSession(endpoint, token, null,
                    Map.of("capabilities", Map.of("experimental",
                            Map.of(ToolProfileNegotiator.EXPERIMENTAL_CAPABILITY_KEY, "qc-only"))));
            Set<String> expTools = listTools(endpoint, token, expSession, null);
            assertEquals(qcTools, expTools);

            // Runtime tools/call enforcement on Session 1 (qc-only):
            // 1) Allowed read tool executes cleanly against fake OWLModelManager
            JsonNode okCall = callTool(endpoint, token, qcSession, null, "list_ontologies", Map.of());
            assertFalse(okCall.path("result").path("isError").asBoolean(), () -> okCall.toString());
            // 2) Excluded tool fails fail-closed with tool_profile_denied
            JsonNode deniedCall = callTool(endpoint, token, qcSession, null,
                    "apply_changes", Map.of("changes", java.util.List.of()));
            assertTrue(deniedCall.path("result").path("isError").asBoolean(),
                    () -> deniedCall.toString());
            assertEquals("tool_profile_denied",
                    deniedCall.path("result").path("structuredContent").path("code").asText());

            // Post-initialize mismatch on existing Mcp-Session-Id fails closed (400)
            HttpResponse<String> mismatch = sendRawPost(endpoint, token, qcSession, "read-only",
                    "{\"jsonrpc\":\"2.0\",\"id\":99,\"method\":\"tools/list\",\"params\":{}}");
            assertEquals(400, mismatch.statusCode());
            assertEquals(ToolProfileNegotiator.ERROR_SESSION_PROFILE_MISMATCH,
                    parseRpc(mismatch).path("error").asText());

            // Matching follow-up header on qcSession works and DELETE cleans session binding
            Set<String> qcAgain = listTools(endpoint, token, qcSession, "qc-only");
            assertEquals(qcTools, qcAgain);

            HttpResponse<String> deleted = http.send(
                    HttpRequest.newBuilder(URI.create(endpoint))
                            .DELETE()
                            .header("Authorization", "Bearer " + token)
                            .header("Mcp-Session-Id", qcSession)
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(deleted.statusCode() >= 200 && deleted.statusCode() < 300,
                    () -> "DELETE status=" + deleted.statusCode());
        } finally {
            controller.stop();
        }
    }

    @Test
    void enforcesServerCeilingConflictsInvalidValuesAndOAuthProfileScopes() throws Exception {
        prefs.putString(McpConfig.KEY_TOOL_PROFILE, "authoring");
        McpServerController controller = newController();
        try {
            controller.start();
            String endpoint = controller.getEndpointUrl();
            String token = controller.getToken();

            // Authoring server ceiling rejects incomparable qc-only and broader full (403)
            HttpResponse<String> exceedsQc = sendInitialize(
                    endpoint + "?tool_profile=qc-only", token, null, null);
            assertEquals(403, exceedsQc.statusCode());
            assertEquals(ToolProfileNegotiator.ERROR_TOOL_PROFILE_EXCEEDS_CEILING,
                    parseRpc(exceedsQc).path("error").path("data").path("error").asText());

            HttpResponse<String> exceedsFull = sendInitialize(
                    endpoint, token, "full", null);
            assertEquals(403, exceedsFull.statusCode());
            assertEquals(ToolProfileNegotiator.ERROR_TOOL_PROFILE_EXCEEDS_CEILING,
                    parseRpc(exceedsFull).path("error").path("data").path("error").asText());

            // Conflicting multi-channel requests fail closed (400)
            HttpResponse<String> conflict = sendInitialize(
                    endpoint + "?tool_profile=authoring", token, "read-only", null);
            assertEquals(400, conflict.statusCode());
            assertEquals(ToolProfileNegotiator.ERROR_CONFLICTING_TOOL_PROFILES,
                    parseRpc(conflict).path("error").path("data").path("error").asText());

            // Invalid/non-string _meta.tool_profile fails closed (400)
            HttpResponse<String> invalidMeta = sendInitialize(
                    endpoint, token, null, Map.of("_meta", Map.of("tool_profile", 123)));
            assertEquals(400, invalidMeta.statusCode());
            assertEquals(ToolProfileNegotiator.ERROR_INVALID_TOOL_PROFILE,
                    parseRpc(invalidMeta).path("error").path("data").path("error").asText());

            // Unknown query profile fails closed (400)
            HttpResponse<String> invalidQuery = sendInitialize(
                    endpoint + "?tool_profile=bogus", token, null, null);
            assertEquals(400, invalidQuery.statusCode());
            assertEquals(ToolProfileNegotiator.ERROR_INVALID_TOOL_PROFILE,
                    parseRpc(invalidQuery).path("error").path("data").path("error").asText());
        } finally {
            controller.stop();
        }

        // Now boot FULL ceiling server and verify OAuth profile:qc-only limits session and blocks read-only
        prefs.putString(McpConfig.KEY_TOOL_PROFILE, "full");
        McpServerController fullController = newController();
        try {
            fullController.start();
            String endpoint = fullController.getEndpointUrl();
            String oauthAccessToken = mintOAuthAccessToken(fullController, "profile:qc-only");

            // Widening beyond OAuth profile:qc-only -> 403
            HttpResponse<String> widenOAuth = sendInitialize(
                    endpoint + "?tool_profile=read-only", oauthAccessToken, null, null);
            assertEquals(403, widenOAuth.statusCode());
            assertEquals(ToolProfileNegotiator.ERROR_TOOL_PROFILE_EXCEEDS_CEILING,
                    parseRpc(widenOAuth).path("error").path("data").path("error").asText());

            // Defaulted OAuth session inherits profile:qc-only
            String oauthSid = initializeSession(endpoint, oauthAccessToken, null, null);
            Set<String> oauthTools = listTools(endpoint, oauthAccessToken, oauthSid, null);
            assertEquals(ToolProfile.QC_ONLY.explicitAllowedTools().size() - 1, // -get_headless_capabilities
                    oauthTools.size(),
                    () -> "Expected QC_ONLY live tools, got " + oauthTools);
            assertTrue(oauthTools.contains("run_project_qc"));
            assertFalse(oauthTools.contains("search_external_terms"));
        } finally {
            fullController.stop();
        }
    }

    private String mintOAuthAccessToken(McpServerController controller, String scope) throws Exception {
        String base = "http://127.0.0.1:" + controller.getBoundPort();
        String regJson = "{\"redirect_uris\":[\"http://127.0.0.1/cb\"],\"client_name\":\"NegotiationTest\"}";
        HttpResponse<String> regResp = http.send(
                HttpRequest.newBuilder(URI.create(base + "/oauth/register"))
                        .POST(HttpRequest.BodyPublishers.ofString(regJson))
                        .header("Content-Type", "application/json")
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, regResp.statusCode(), regResp::body);
        String clientId = JSON.readTree(regResp.body()).path("client_id").asText();

        String verifier = "test-pkce-verifier-value-with-enough-entropy-1234567890";
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8)));

        String authQuery = "client_id=" + enc(clientId)
                + "&redirect_uri=" + enc("http://127.0.0.1/cb")
                + "&response_type=code"
                + "&scope=" + enc(scope)
                + "&code_challenge=" + enc(challenge)
                + "&code_challenge_method=S256";
        HttpResponse<String> authGet = http.send(
                HttpRequest.newBuilder(URI.create(base + "/oauth/authorize?" + authQuery))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, authGet.statusCode());
        String html = authGet.body();
        String marker = "name=\"csrf_token\" value=\"";
        int start = html.indexOf(marker) + marker.length();
        String csrf = html.substring(start, html.indexOf('"', start));
        String setCookie = authGet.headers().firstValue("Set-Cookie").orElseThrow();
        String cookiePair = setCookie.split(";", 2)[0];

        String form = authQuery
                + "&csrf_token=" + enc(csrf)
                + "&decision=allow";
        HttpClient noRedirect = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<String> authPost = noRedirect.send(
                HttpRequest.newBuilder(URI.create(base + "/oauth/authorize"))
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .header("Origin", base)
                        .header("Sec-Fetch-Site", "same-origin")
                        .header("Sec-Fetch-Mode", "navigate")
                        .header("Sec-Fetch-Dest", "document")
                        .header("Cookie", cookiePair)
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        String location = authPost.headers().firstValue("Location").orElseThrow();
        assertTrue(location.contains("code="), () -> "Expected code redirect, got " + location);
        int cStart = location.indexOf("code=") + 5;
        int cEnd = location.indexOf('&', cStart);
        String code = cEnd < 0 ? location.substring(cStart) : location.substring(cStart, cEnd);

        String tokenForm = "grant_type=authorization_code"
                + "&code=" + enc(code)
                + "&client_id=" + enc(clientId)
                + "&redirect_uri=" + enc("http://127.0.0.1/cb")
                + "&code_verifier=" + enc(verifier);
        HttpResponse<String> tokenResp = http.send(
                HttpRequest.newBuilder(URI.create(base + "/oauth/token"))
                        .POST(HttpRequest.BodyPublishers.ofString(tokenForm))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, tokenResp.statusCode(), tokenResp::body);
        return JSON.readTree(tokenResp.body()).path("access_token").asText();
    }

    private String initializeSession(String url, String token, String headerProfile,
            Map<String, Object> extraParams) throws Exception {
        HttpResponse<String> resp = sendInitialize(url, token, headerProfile, extraParams);
        assertEquals(200, resp.statusCode(), resp::body);
        String sessionId = resp.headers().firstValue("Mcp-Session-Id").orElse(null);
        assertNotNull(sessionId, "initialize must bind Mcp-Session-Id");
        sendRawPost(url, token, sessionId, headerProfile,
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        return sessionId;
    }

    private HttpResponse<String> sendInitialize(String url, String token, String headerProfile,
            Map<String, Object> extraParams) throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", "2024-11-05");
        params.put("capabilities", extraParams != null && extraParams.containsKey("capabilities")
                ? extraParams.get("capabilities") : Map.of());
        params.put("clientInfo", Map.of("name", "negotiation-test", "version", "1.0"));
        if (extraParams != null && extraParams.containsKey("_meta")) {
            params.put("_meta", extraParams.get("_meta"));
        }
        String payload = JSON.writeValueAsString(Map.of(
                "jsonrpc", "2.0",
                "id", 1,
                "method", "initialize",
                "params", params));
        return sendRawPost(url, token, null, headerProfile, payload);
    }

    private Set<String> listTools(String url, String token, String sessionId, String headerProfile)
            throws Exception {
        HttpResponse<String> resp = sendRawPost(url, token, sessionId, headerProfile,
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}");
        assertEquals(200, resp.statusCode(), resp::body);
        JsonNode root = parseRpc(resp);
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode tool : root.path("result").path("tools")) {
            names.add(tool.path("name").asText());
        }
        return names;
    }

    private JsonNode callTool(String url, String token, String sessionId, String headerProfile,
            String name, Map<String, Object> args) throws Exception {
        String payload = JSON.writeValueAsString(Map.of(
                "jsonrpc", "2.0",
                "id", 3,
                "method", "tools/call",
                "params", Map.of("name", name, "arguments", args)));
        HttpResponse<String> resp = sendRawPost(url, token, sessionId, headerProfile, payload);
        assertEquals(200, resp.statusCode(), resp::body);
        return parseRpc(resp);
    }

    private HttpResponse<String> sendRawPost(String url, String token, String sessionId,
            String headerProfile, String json) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", "Bearer " + token);
        if (sessionId != null) {
            builder.header("Mcp-Session-Id", sessionId);
        }
        if (headerProfile != null) {
            builder.header(ToolProfileNegotiator.HEADER_NAME, headerProfile);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode parseRpc(HttpResponse<String> resp) throws Exception {
        String ct = resp.headers().firstValue("Content-Type").orElse("");
        String body = resp.body();
        if (ct.contains("text/event-stream")) {
            for (String line : body.split("\n")) {
                if (line.startsWith("data:")) {
                    String data = line.substring(5).trim();
                    if (!data.isEmpty()) {
                        return JSON.readTree(data);
                    }
                }
            }
        }
        return JSON.readTree(body);
    }

    private static String enc(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static McpServerController newController() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLOntology ont = om.createOntology(IRI.create("https://example.org/negotiation-test"));
        OWLModelManager mm = (OWLModelManager) Proxy.newProxyInstance(
                OWLModelManager.class.getClassLoader(),
                new Class<?>[] { OWLModelManager.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getActiveOntology" -> ont;
                    case "getOntologies" -> Set.of(ont);
                    case "getDirtyOntologies" -> Set.of();
                    case "getOWLDataFactory" -> om.getOWLDataFactory();
                    case "getOWLOntologyManager" -> om;
                    case "getRendering" -> args != null && args.length > 0 ? String.valueOf(args[0]) : "";
                    default -> null;
                });
        return new McpServerController(HeadlessAccess.over(mm), null, req -> true);
    }

    @Test
    void sessionlessPostWithDeclaredContentLengthExceedingLimitFailsClosedWith413() throws Exception {
        SessionToolProfileRegistry registry = new SessionToolProfileRegistry(
                ToolProfile.FULL,
                io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog.names());
        SessionToolProfileFilter filter = new SessionToolProfileFilter(registry);

        jakarta.servlet.http.HttpServletRequest request =
                (jakarta.servlet.http.HttpServletRequest) Proxy.newProxyInstance(
                        jakarta.servlet.http.HttpServletRequest.class.getClassLoader(),
                        new Class<?>[] { jakarta.servlet.http.HttpServletRequest.class },
                        (proxy, method, args) -> switch (method.getName()) {
                            case "getMethod" -> "POST";
                            case "getContentLengthLong" -> 5L * 1024L * 1024L;
                            case "getHeader" -> null;
                            case "getHeaders" -> java.util.Collections.emptyEnumeration();
                            case "getQueryString" -> null;
                            case "getAttribute" -> null;
                            default -> null;
                        });
        java.util.concurrent.atomic.AtomicInteger errorStatus =
                new java.util.concurrent.atomic.AtomicInteger(-1);
        jakarta.servlet.http.HttpServletResponse response =
                (jakarta.servlet.http.HttpServletResponse) Proxy.newProxyInstance(
                        jakarta.servlet.http.HttpServletResponse.class.getClassLoader(),
                        new Class<?>[] { jakarta.servlet.http.HttpServletResponse.class },
                        (proxy, method, args) -> {
                            if ("sendError".equals(method.getName()) && args != null && args.length >= 1) {
                                errorStatus.set(((Number) args[0]).intValue());
                            }
                            return null;
                        });
        java.util.concurrent.atomic.AtomicBoolean chainInvoked =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        jakarta.servlet.FilterChain chain = (req, res) -> chainInvoked.set(true);

        filter.doFilter(request, response, chain);
        assertEquals(413, errorStatus.get());
        assertFalse(chainInvoked.get(), "Oversized sessionless POST must never bypass filter");
    }
}
