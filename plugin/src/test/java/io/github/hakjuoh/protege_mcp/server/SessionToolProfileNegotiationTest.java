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

        // Now boot FULL ceiling server and verify a profile:qc-only Assistant credential limits the session
        prefs.putString(McpConfig.KEY_TOOL_PROFILE, "full");
        McpServerController fullController = newController();
        try {
            fullController.start();
            String endpoint = fullController.getEndpointUrl();
            String scopedToken = fullController.issueAssistantCredential(
                    "codex", "qc-turn", false, false, ToolProfile.QC_ONLY).token();

            // Widening beyond profile:qc-only -> 403
            HttpResponse<String> widenScoped = sendInitialize(
                    endpoint + "?tool_profile=read-only", scopedToken, null, null);
            assertEquals(403, widenScoped.statusCode());
            assertEquals(ToolProfileNegotiator.ERROR_TOOL_PROFILE_EXCEEDS_CEILING,
                    parseRpc(widenScoped).path("error").path("data").path("error").asText());

            // Defaulted session inherits profile:qc-only
            String scopedSid = initializeSession(endpoint, scopedToken, null, null);
            Set<String> scopedTools = listTools(endpoint, scopedToken, scopedSid, null);
            assertEquals(ToolProfile.QC_ONLY.explicitAllowedTools().size() - 1, // -get_headless_capabilities
                    scopedTools.size(),
                    () -> "Expected QC_ONLY live tools, got " + scopedTools);
            assertTrue(scopedTools.contains("run_project_qc"));
            assertFalse(scopedTools.contains("search_external_terms"));
        } finally {
            fullController.stop();
        }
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
        return new McpServerController(HeadlessAccess.over(mm), null);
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

    @Test
    void rejectionAndOversizedBodyPathsClearPendingPrincipalAndProfile() throws Exception {
        SessionToolProfileRegistry registry = new SessionToolProfileRegistry(
                ToolProfile.FULL,
                io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog.names());
        SessionToolProfileFilter filter = new SessionToolProfileFilter(registry);
        AuthenticatedPrincipal principal = new AuthenticatedPrincipal(
                1, "assistant:codex", "turn-1", "Codex", Set.of("profile:qc-only"), null);

        // 1) Oversized POST (413) clears pending principal
        jakarta.servlet.http.HttpServletRequest oversizedReq =
                (jakarta.servlet.http.HttpServletRequest) Proxy.newProxyInstance(
                        jakarta.servlet.http.HttpServletRequest.class.getClassLoader(),
                        new Class<?>[] { jakarta.servlet.http.HttpServletRequest.class },
                        (proxy, method, args) -> switch (method.getName()) {
                            case "getMethod" -> "POST";
                            case "getContentLengthLong" -> 5L * 1024L * 1024L;
                            case "getHeader" -> null;
                            case "getHeaders" -> java.util.Collections.emptyEnumeration();
                            case "getQueryString" -> null;
                            case "getAttribute" -> AuthenticatedPrincipal.REQUEST_ATTRIBUTE.equals(args[0])
                                    ? principal : null;
                            default -> null;
                        });
        java.util.concurrent.atomic.AtomicInteger status413 = new java.util.concurrent.atomic.AtomicInteger(-1);
        jakarta.servlet.http.HttpServletResponse resp413 =
                (jakarta.servlet.http.HttpServletResponse) Proxy.newProxyInstance(
                        jakarta.servlet.http.HttpServletResponse.class.getClassLoader(),
                        new Class<?>[] { jakarta.servlet.http.HttpServletResponse.class },
                        (proxy, method, args) -> {
                            if ("sendError".equals(method.getName()) && args != null && args.length >= 1) {
                                status413.set(((Number) args[0]).intValue());
                            }
                            return null;
                        });
        filter.doFilter(oversizedReq, resp413, (req, res) -> { });
        assertEquals(413, status413.get());
        assertEquals(null, registry.consumePendingPrincipalForRequest(),
                "413 rejection must clear pending principal");
        assertEquals(null, registry.consumePendingForRequest(),
                "413 rejection must clear pending profile");

        // 2) Negotiation rejection (400 invalid query profile) clears pending principal
        jakarta.servlet.http.HttpServletRequest badNegotiateReq =
                (jakarta.servlet.http.HttpServletRequest) Proxy.newProxyInstance(
                        jakarta.servlet.http.HttpServletRequest.class.getClassLoader(),
                        new Class<?>[] { jakarta.servlet.http.HttpServletRequest.class },
                        (proxy, method, args) -> switch (method.getName()) {
                            case "getMethod" -> "GET";
                            case "getHeader" -> null;
                            case "getHeaders" -> java.util.Collections.emptyEnumeration();
                            case "getQueryString" -> "tool_profile=bogus";
                            case "getAttribute" -> AuthenticatedPrincipal.REQUEST_ATTRIBUTE.equals(args[0])
                                    ? principal : null;
                            default -> null;
                        });
        java.util.concurrent.atomic.AtomicInteger status400 = new java.util.concurrent.atomic.AtomicInteger(-1);
        java.io.StringWriter bodyOut = new java.io.StringWriter();
        java.io.PrintWriter writer = new java.io.PrintWriter(bodyOut);
        jakarta.servlet.http.HttpServletResponse resp400 =
                (jakarta.servlet.http.HttpServletResponse) Proxy.newProxyInstance(
                        jakarta.servlet.http.HttpServletResponse.class.getClassLoader(),
                        new Class<?>[] { jakarta.servlet.http.HttpServletResponse.class },
                        (proxy, method, args) -> switch (method.getName()) {
                            case "setStatus" -> { status400.set(((Number) args[0]).intValue()); yield null; }
                            case "getWriter" -> writer;
                            default -> null;
                        });
        filter.doFilter(badNegotiateReq, resp400, (req, res) -> { });
        assertEquals(400, status400.get());
        assertEquals(null, registry.consumePendingPrincipalForRequest(),
                "negotiation rejection must clear pending principal");
        assertEquals(null, registry.consumePendingForRequest(),
                "negotiation rejection must clear pending profile");
    }
}
