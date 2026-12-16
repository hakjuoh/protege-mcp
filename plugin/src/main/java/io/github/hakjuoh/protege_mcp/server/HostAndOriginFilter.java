package io.github.hakjuoh.protege_mcp.server;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Validates HTTP {@code Host} and {@code Origin} headers on MCP endpoints to block DNS-rebinding
 * attacks and unauthorized cross-origin browser requests.
 *
 * <p>On loopback binds ({@code 127.0.0.1}, {@code ::1}, {@code localhost}), only loopback
 * {@code Host} values are accepted and any supplied {@code Origin} must also be a loopback origin.
 * On non-loopback binds, any supplied {@code Origin} must match the request {@code Host} (or
 * loopback). Requests without an {@code Origin} header (standard CLI/IDE MCP clients) are allowed.
 */
public final class HostAndOriginFilter implements Filter {

    private final boolean loopbackBind;

    public HostAndOriginFilter(String bindAddress) {
        this.loopbackBind = EmbeddedHttpServer.isLoopback(bindAddress);
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;

        String hostName = extractHostName(httpRequest.getHeader("Host"));
        if (hostName == null) {
            deny(httpResponse, "forbidden_host");
            return;
        }
        if (loopbackBind && !isLoopbackHost(hostName)) {
            deny(httpResponse, "forbidden_host");
            return;
        }

        String origin = httpRequest.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            String originHost = extractOriginHost(origin);
            if (originHost == null) {
                deny(httpResponse, "forbidden_origin");
                return;
            }
            if (loopbackBind) {
                if (!isLoopbackHost(originHost)) {
                    deny(httpResponse, "forbidden_origin");
                    return;
                }
            } else if (!originHost.equalsIgnoreCase(hostName) && !isLoopbackHost(originHost)) {
                deny(httpResponse, "forbidden_origin");
                return;
            }
        }

        chain.doFilter(request, response);
    }

    static String extractHostName(String rawHost) {
        if (rawHost == null) {
            return null;
        }
        String trimmed = rawHost.trim();
        if (trimmed.isEmpty() || trimmed.indexOf('/') >= 0 || trimmed.indexOf('@') >= 0
                || trimmed.indexOf('?') >= 0 || trimmed.indexOf('#') >= 0) {
            return null;
        }
        if (trimmed.startsWith("[")) {
            int close = trimmed.indexOf(']');
            if (close <= 1) {
                return null;
            }
            String after = trimmed.substring(close + 1);
            if (!after.isEmpty() && !isValidPortSuffix(after)) {
                return null;
            }
            return trimmed.substring(1, close).toLowerCase(Locale.ROOT);
        }
        int colon = trimmed.indexOf(':');
        if (colon >= 0) {
            if (!isValidPortSuffix(trimmed.substring(colon))) {
                return null;
            }
            String host = trimmed.substring(0, colon);
            return host.isEmpty() ? null : host.toLowerCase(Locale.ROOT);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    static String extractOriginHost(String rawOrigin) {
        String trimmed = rawOrigin.trim();
        if ("null".equalsIgnoreCase(trimmed)) {
            return null;
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            return null;
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            return null;
        }
        if (uri.getRawUserInfo() != null
                || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            return null;
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return null;
        }
        if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            host = host.substring(1, host.length() - 1);
        }
        return host.toLowerCase(Locale.ROOT);
    }

    static boolean isLoopbackHost(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(normalized) || "::1".equals(normalized)) {
            return true;
        }
        return isLoopbackIpv4(normalized);
    }

    private static boolean isLoopbackIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4 || !"127".equals(parts[0])) {
            return false;
        }
        for (int i = 1; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (c < '0' || c > '9') {
                    return false;
                }
            }
            int octet = Integer.parseInt(part);
            if (octet < 0 || octet > 255) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidPortSuffix(String suffix) {
        if (suffix.length() < 2 || suffix.charAt(0) != ':') {
            return false;
        }
        String digits = suffix.substring(1);
        if (digits.length() > 5) {
            return false;
        }
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        int port = Integer.parseInt(digits);
        return port >= 1 && port <= 65_535;
    }

    private static void deny(HttpServletResponse resp, String error) throws IOException {
        resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
        resp.setContentType("application/json");
        resp.getWriter().write("{\"error\":\"" + error + "\"}");
    }
}
