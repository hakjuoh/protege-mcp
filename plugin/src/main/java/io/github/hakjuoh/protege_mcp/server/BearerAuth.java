package io.github.hakjuoh.protege_mcp.server;

import java.io.IOException;

import jakarta.servlet.http.HttpServletResponse;

/** Shared Bearer token parsing and HTTP 401 unauthorized response helpers. */
public final class BearerAuth {

    public static final String HEADER_PREFIX = "Bearer ";
    public static final String WWW_AUTHENTICATE_INVALID_TOKEN =
            "Bearer realm=\"protege-mcp\", error=\"invalid_token\"";
    private static final String INVALID_TOKEN_JSON = "{\"error\":\"invalid_token\"}";

    private BearerAuth() {
    }

    /**
     * Extract the bearer token from an {@code Authorization} header, or {@code null} when the
     * header does not start with {@value #HEADER_PREFIX}.
     */
    public static String extractBearerToken(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith(HEADER_PREFIX)) {
            return null;
        }
        return authorizationHeader.substring(HEADER_PREFIX.length());
    }

    /** Write the standard 401 {@code invalid_token} JSON response with {@code WWW-Authenticate}. */
    public static void deny(HttpServletResponse httpResponse) throws IOException {
        httpResponse.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        httpResponse.setHeader("WWW-Authenticate", WWW_AUTHENTICATE_INVALID_TOKEN);
        httpResponse.setContentType("application/json");
        httpResponse.getWriter().write(INVALID_TOKEN_JSON);
    }
}
