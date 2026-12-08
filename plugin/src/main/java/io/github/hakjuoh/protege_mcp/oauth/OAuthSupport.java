package io.github.hakjuoh.protege_mcp.oauth;

import java.io.IOException;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Small shared helpers for the OAuth servlets: base-URL derivation, JSON output, HTML escaping. */
final class OAuthSupport {

    private OAuthSupport() {
    }

    /**
     * True when the request originated on this machine: loopback, or a peer address that belongs
     * to one of this machine's own interfaces (a local client that connected via the LAN URL of a
     * non-loopback bind). Literal-IP parsing only — {@code getRemoteAddr()} never returns a name,
     * so no DNS is involved; anything unparseable counts as remote (fail closed).
     */
    static boolean isLocalRequest(HttpServletRequest req) {
        String remote = req.getRemoteAddr();
        if (remote == null || remote.isEmpty()) {
            return false; // getByName(null/"") would answer loopback — fail closed instead
        }
        try {
            java.net.InetAddress addr = java.net.InetAddress.getByName(remote);
            return addr.isLoopbackAddress() || java.net.NetworkInterface.getByInetAddress(addr) != null;
        } catch (Exception unparseableOrUnknown) {
            return false;
        }
    }

    static boolean isValidLocalHost(HttpServletRequest req) {
        String hostHeader = req.getHeader("Host");
        if (hostHeader == null || hostHeader.isBlank()) {
            return false;
        }
        String raw = hostHeader.trim();
        final String host;
        final String portStr;
        if (raw.startsWith("[")) {
            int close = raw.indexOf(']');
            if (close < 0) {
                return false;
            }
            host = raw.substring(0, close + 1);
            String rest = raw.substring(close + 1);
            if (rest.isEmpty()) {
                portStr = null;
            } else if (rest.startsWith(":")) {
                portStr = rest.substring(1);
            } else {
                return false;
            }
        } else {
            int colon = raw.lastIndexOf(':');
            if (colon >= 0) {
                host = raw.substring(0, colon);
                portStr = raw.substring(colon + 1);
            } else {
                host = raw;
                portStr = null;
            }
        }
        if (host.isEmpty()) {
            return false;
        }
        if (portStr != null) {
            final int port;
            try {
                port = Integer.parseInt(portStr);
            } catch (NumberFormatException e) {
                return false;
            }
            int localPort = req.getLocalPort();
            if (port < 1 || port > 65_535 || (localPort > 0 && port != localPort)) {
                return false;
            }
        }
        if ("localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host)
                || "[::1]".equals(host)
                || "::1".equals(host)) {
            return true;
        }
        String literal = host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1) : host;
        if (!looksLikeLiteralIp(literal)) {
            return false;
        }
        try {
            java.net.InetAddress addr = java.net.InetAddress.getByName(literal);
            String localAddr = req.getLocalAddr();
            if (localAddr != null && !localAddr.isBlank()
                    && addr.equals(java.net.InetAddress.getByName(localAddr))) {
                return true;
            }
            return addr.isLoopbackAddress() || java.net.NetworkInterface.getByInetAddress(addr) != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean looksLikeLiteralIp(String host) {
        if (host.indexOf(':') >= 0) {
            return true; // IPv6 literal
        }
        String[] octets = host.split("\\.", -1);
        if (octets.length != 4) {
            return false;
        }
        for (String octet : octets) {
            if (octet.isEmpty() || octet.length() > 3) {
                return false;
            }
            for (int i = 0; i < octet.length(); i++) {
                if (!Character.isDigit(octet.charAt(i))) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Gate for metadata discovery: 403 unless the request originated on this machine.
     */
    static boolean requireLocal(HttpServletRequest req, HttpServletResponse resp, ObjectMapper mapper)
            throws IOException {
        if (isLocalRequest(req)) {
            return true;
        }
        writeError(resp, HttpServletResponse.SC_FORBIDDEN, "access_denied",
                "OAuth endpoints accept same-machine connections only; remote clients "
                        + "authenticate with the static bearer token", mapper);
        return false;
    }

    /**
     * Gate for every {@code /oauth/*} endpoint: 403 unless the request is local AND carries a valid
     * local {@code Host} header (defending against DNS-rebinding attacks).
     */
    static boolean requireLocalOrigin(HttpServletRequest req, HttpServletResponse resp, ObjectMapper mapper)
            throws IOException {
        if (isLocalRequest(req) && isValidLocalHost(req)) {
            return true;
        }
        writeError(resp, HttpServletResponse.SC_FORBIDDEN, "access_denied",
                "OAuth endpoints accept same-machine connections with a local Host header only; "
                        + "remote clients authenticate with the static bearer token", mapper);
        return false;
    }

    /** Reject cross-site POSTs carrying {@code Sec-Fetch-Site: cross-site} or a mismatched {@code Origin}. */
    static boolean requireSameOriginIfPresent(HttpServletRequest req, HttpServletResponse resp,
            ObjectMapper mapper) throws IOException {
        String fetchSite = req.getHeader("Sec-Fetch-Site");
        if (fetchSite != null && "cross-site".equalsIgnoreCase(fetchSite.trim())) {
            writeError(resp, HttpServletResponse.SC_FORBIDDEN, "access_denied",
                    "Cross-site OAuth requests are forbidden", mapper);
            return false;
        }
        String origin = req.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            String expectedOrigin = baseUrl(req);
            if ("null".equalsIgnoreCase(origin.trim())
                    || !expectedOrigin.equalsIgnoreCase(origin.trim())) {
                writeError(resp, HttpServletResponse.SC_FORBIDDEN, "access_denied",
                        "Cross-origin OAuth requests are forbidden", mapper);
                return false;
            }
        }
        return true;
    }

    /**
     * Strict browser-only same-origin guard for {@code POST /oauth/authorize}: requires a matching
     * {@code Origin} header (rejecting missing or {@code null} origins) and enforces Fetch
     * Metadata headers ({@code Sec-Fetch-Site: same-origin}, {@code Sec-Fetch-Mode: navigate},
     * {@code Sec-Fetch-Dest: document}) when present.
     */
    static boolean requireBrowserSameOriginConsent(HttpServletRequest req, HttpServletResponse resp,
            ObjectMapper mapper) throws IOException {
        String origin = req.getHeader("Origin");
        if (origin == null || origin.isBlank() || "null".equalsIgnoreCase(origin.trim())
                || !baseUrl(req).equalsIgnoreCase(origin.trim())) {
            writeError(resp, HttpServletResponse.SC_FORBIDDEN, "access_denied",
                    "Cross-origin or missing-Origin OAuth consent requests are forbidden", mapper);
            return false;
        }
        String fetchSite = req.getHeader("Sec-Fetch-Site");
        if (fetchSite != null && !"same-origin".equalsIgnoreCase(fetchSite.trim())) {
            writeError(resp, HttpServletResponse.SC_FORBIDDEN, "access_denied",
                    "Cross-site OAuth consent requests are forbidden", mapper);
            return false;
        }
        String fetchMode = req.getHeader("Sec-Fetch-Mode");
        if (fetchMode != null && !"navigate".equalsIgnoreCase(fetchMode.trim())) {
            writeError(resp, HttpServletResponse.SC_FORBIDDEN, "access_denied",
                    "Non-navigation OAuth consent requests are forbidden", mapper);
            return false;
        }
        String fetchDest = req.getHeader("Sec-Fetch-Dest");
        if (fetchDest != null && !"document".equalsIgnoreCase(fetchDest.trim())) {
            writeError(resp, HttpServletResponse.SC_FORBIDDEN, "access_denied",
                    "Non-document OAuth consent requests are forbidden", mapper);
            return false;
        }
        return true;
    }

    /** The issuer/base origin the client actually used (e.g. {@code http://127.0.0.1:8123}). */
    static String baseUrl(HttpServletRequest req) {
        String host = req.getHeader("Host");
        if (host == null || host.isEmpty()) {
            host = req.getServerName() + ":" + req.getServerPort();
        }
        return req.getScheme() + "://" + host;
    }

    static void writeJson(HttpServletResponse resp, int status, Object body, ObjectMapper mapper)
            throws IOException {
        resp.setStatus(status);
        resp.setContentType("application/json");
        resp.setHeader("Cache-Control", "no-store");
        resp.getWriter().write(mapper.writeValueAsString(body));
    }

    static void writeError(HttpServletResponse resp, int status, String error, String description,
            ObjectMapper mapper) throws IOException {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("error", error);
        if (description != null) {
            body.put("error_description", description);
        }
        writeJson(resp, status, body, mapper);
    }

    static String htmlEscape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
