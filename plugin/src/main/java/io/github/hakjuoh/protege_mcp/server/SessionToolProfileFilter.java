package io.github.hakjuoh.protege_mcp.server;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.InitializeChannels;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiatedProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiationException;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

/**
 * Negotiates and pins per-session {@code tool-profile} ceilings on {@code /mcp/*} requests without
 * restarting the server (ADR 0011 Decision #6).
 */
final class SessionToolProfileFilter implements Filter {

    private static final String SESSION_HEADER = "Mcp-Session-Id";
    private static final int MAX_INSPECTED_BODY_BYTES = 4 * 1024 * 1024;
    private static final int JSONRPC_INVALID_PARAMS = -32602;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final SessionToolProfileRegistry registry;

    SessionToolProfileFilter(SessionToolProfileRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest httpReq)
                || !(response instanceof HttpServletResponse httpResp)) {
            chain.doFilter(request, response);
            return;
        }
        List<String> queryProfiles = extractQueryParam(
                httpReq.getQueryString(), ToolProfileNegotiator.QUERY_PARAM);
        List<String> headerProfiles = extractHeaderValues(
                httpReq, ToolProfileNegotiator.HEADER_NAME);
        String sessionId = httpReq.getHeader(SESSION_HEADER);
        boolean hasSessionId = sessionId != null && !sessionId.isBlank();

        AuthenticatedPrincipal principal = principalOf(httpReq);
        // Always publish the principal so a session-factory fallback on this thread can
        // re-negotiate with the real capabilities/catalog instead of failing open. One enclosing
        // try/finally guarantees both pending principal and pending profile are cleared on every
        // exit path (413, negotiation rejection, IO/servlet exceptions, and normal completion).
        registry.setPendingPrincipalForRequest(principal);
        try {
            Set<String> sessionCatalog = registry.catalogFor(principal);
            Set<String> capabilities = principal == null ? Set.of() : principal.capabilities();

            if (hasSessionId) {
                NegotiatedProfile bound = registry.get(sessionId);
                try {
                    if (bound != null) {
                        ToolProfileNegotiator.validateFollowUp(bound, queryProfiles, headerProfiles);
                    } else if (!queryProfiles.isEmpty() || !headerProfiles.isEmpty()) {
                        // Reject malformed/conflicting/widening headers even for unknown session ids.
                        ToolProfileNegotiator.negotiate(
                                registry.serverCeiling(),
                                capabilities,
                                sessionCatalog,
                                queryProfiles,
                                headerProfiles,
                                InitializeChannels.none());
                    }
                } catch (NegotiationException rejected) {
                    writeRejected(httpResp, null, rejected);
                    return;
                }
                chain.doFilter(httpReq, httpResp);
                if ("DELETE".equalsIgnoreCase(httpReq.getMethod())
                        && httpResp.getStatus() >= 200 && httpResp.getStatus() < 300) {
                    registry.remove(sessionId);
                }
                return;
            }

            if ("POST".equalsIgnoreCase(httpReq.getMethod())) {
                long declaredLength = httpReq.getContentLengthLong();
                if (declaredLength > MAX_INSPECTED_BODY_BYTES) {
                    httpResp.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
                    return;
                }
                byte[] body = readUpTo(httpReq, MAX_INSPECTED_BODY_BYTES + 1);
                if (body.length > MAX_INSPECTED_BODY_BYTES) {
                    httpResp.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
                    return;
                }
                InitializeInspection inspection = inspectPostBody(body);
                final NegotiatedProfile negotiated;
                try {
                    negotiated = ToolProfileNegotiator.negotiate(
                            registry.serverCeiling(),
                            capabilities,
                            sessionCatalog,
                            queryProfiles,
                            headerProfiles,
                            inspection.channels());
                } catch (NegotiationException rejected) {
                    writeRejected(httpResp, inspection.jsonRpcId(), rejected);
                    return;
                }
                CachedBodyRequest wrappedRequest = new CachedBodyRequest(httpReq, body);
                SessionCapturingResponse wrappedResponse = new SessionCapturingResponse(
                        httpResp, sid -> registry.bind(sid, negotiated));
                registry.setPendingForRequest(negotiated);
                chain.doFilter(wrappedRequest, wrappedResponse);
                return;
            }

            try {
                ToolProfileNegotiator.negotiate(
                        registry.serverCeiling(),
                        capabilities,
                        sessionCatalog,
                        queryProfiles,
                        headerProfiles,
                        InitializeChannels.none());
            } catch (NegotiationException rejected) {
                writeRejected(httpResp, null, rejected);
                return;
            }
            chain.doFilter(httpReq, httpResp);
        } finally {
            registry.clearPendingForRequest();
        }
    }

    private static AuthenticatedPrincipal principalOf(HttpServletRequest req) {
        Object value = req.getAttribute(AuthenticatedPrincipal.REQUEST_ATTRIBUTE);
        return value instanceof AuthenticatedPrincipal principal ? principal : null;
    }

    @SuppressWarnings("unchecked")
    private static InitializeInspection inspectPostBody(byte[] body) {
        if (body == null || body.length == 0) {
            return InitializeInspection.NONE;
        }
        try {
            JsonNode tree = JSON.readTree(body);
            if (tree == null || !tree.isObject()) {
                return InitializeInspection.NONE;
            }
            Object id = tree.has("id") ? JSON.convertValue(tree.get("id"), Object.class) : null;
            if (!"initialize".equals(tree.path("method").asText(null))) {
                return new InitializeInspection(null, InitializeChannels.none());
            }
            Object params = tree.has("params")
                    ? JSON.convertValue(tree.get("params"), Map.class) : null;
            return new InitializeInspection(id, InitializeChannels.fromInitializeParams(params));
        } catch (IOException | IllegalArgumentException malformed) {
            return InitializeInspection.NONE;
        }
    }

    static List<String> extractQueryParam(String queryString, String key) {
        if (queryString == null || queryString.isEmpty()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (String pair : queryString.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String rawName = eq >= 0 ? pair.substring(0, eq) : pair;
            String decodedName = decodeComponent(rawName);
            if (key.equals(decodedName)) {
                String rawVal = eq >= 0 ? pair.substring(eq + 1) : "";
                values.add(decodeComponent(rawVal));
            }
        }
        return values;
    }

    private static String decodeComponent(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException invalid) {
            return raw;
        }
    }

    private static List<String> extractHeaderValues(HttpServletRequest req, String name) {
        Enumeration<String> headers = req.getHeaders(name);
        if (headers == null) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        while (headers.hasMoreElements()) {
            String value = headers.nextElement();
            values.add(value == null ? "" : value);
        }
        return values;
    }

    private static void writeRejected(HttpServletResponse resp, Object jsonRpcId,
            NegotiationException failure) throws IOException {
        resp.setStatus(failure.httpStatus());
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Map<String, Object> body = new LinkedHashMap<>();
        if (jsonRpcId != null) {
            body.put("jsonrpc", "2.0");
            body.put("id", jsonRpcId);
            Map<String, Object> errorObj = new LinkedHashMap<>();
            errorObj.put("code", JSONRPC_INVALID_PARAMS);
            errorObj.put("message", failure.getMessage());
            errorObj.put("data", Map.of(
                    "error", failure.errorCode(),
                    "detail", failure.getMessage()));
            body.put("error", errorObj);
        } else {
            body.put("error", failure.errorCode());
            body.put("detail", failure.getMessage());
        }
        resp.getWriter().write(JSON.writeValueAsString(body));
        resp.getWriter().flush();
    }

    private static byte[] readUpTo(HttpServletRequest req, int limit) throws IOException {
        var in = req.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(limit, 8192));
        byte[] buf = new byte[4096];
        int total = 0;
        while (total < limit) {
            int n = in.read(buf, 0, Math.min(buf.length, limit - total));
            if (n < 0) {
                break;
            }
            out.write(buf, 0, n);
            total += n;
        }
        return out.toByteArray();
    }

    private record InitializeInspection(Object jsonRpcId, InitializeChannels channels) {
        static final InitializeInspection NONE = new InitializeInspection(null, InitializeChannels.none());
    }

    private static final class SessionCapturingResponse extends HttpServletResponseWrapper {
        private final java.util.function.Consumer<String> onSessionId;

        SessionCapturingResponse(HttpServletResponse response,
                java.util.function.Consumer<String> onSessionId) {
            super(response);
            this.onSessionId = onSessionId;
        }

        @Override
        public void setHeader(String name, String value) {
            super.setHeader(name, value);
            maybeBind(name, value);
        }

        @Override
        public void addHeader(String name, String value) {
            super.addHeader(name, value);
            maybeBind(name, value);
        }

        private void maybeBind(String name, String value) {
            if (SESSION_HEADER.equalsIgnoreCase(name) && value != null && !value.isBlank()) {
                onSessionId.accept(value);
            }
        }
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream bais = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return bais.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                }

                @Override
                public int read() {
                    return bais.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return bais.read(b, off, len);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            java.nio.charset.Charset cs = encoding == null
                    ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), cs));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
