package io.github.hakjuoh.protege_mcp.broker;

import java.io.IOException;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;

/**
 * The broker's {@code /mcp} and {@code /instances} auth gate.
 *
 * <p>If an {@code Authorization} header is supplied, it must carry {@code Bearer <token>} matching
 * the static bearer token of any registered Protégé process (so token regeneration propagates
 * cleanly across windows). If no {@code Authorization} header is supplied, requests are admitted as
 * {@link AuthenticatedPrincipal#localAdmin()} when {@code requireBearerToken} is {@code false}
 * (single-user loopback default) and rejected with {@code 401} when {@code true} (shared
 * multi-user opt-in or non-loopback bind).
 */
public final class BrokerTokenFilter implements Filter {

    private static final String PREFIX = "Bearer ";

    private final InstanceRegistry registry;
    private final BooleanSupplier requireBearerToken;

    public BrokerTokenFilter(InstanceRegistry registry, BooleanSupplier requireBearerToken) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.requireBearerToken = requireBearerToken == null ? () -> true : requireBearerToken;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;

        String header = httpRequest.getHeader("Authorization");
        if (header != null && !header.isBlank()) {
            if (!header.startsWith(PREFIX)) {
                deny(httpResponse);
                return;
            }
            String token = header.substring(PREFIX.length());
            if (registry.matchesAnyToken(token)) {
                httpRequest.setAttribute(AuthenticatedPrincipal.REQUEST_ATTRIBUTE,
                        AuthenticatedPrincipal.staticAdmin());
                chain.doFilter(request, response);
                return;
            }
            deny(httpResponse);
            return;
        }

        if (!requireBearerToken.getAsBoolean()) {
            httpRequest.setAttribute(AuthenticatedPrincipal.REQUEST_ATTRIBUTE,
                    AuthenticatedPrincipal.localAdmin());
            chain.doFilter(request, response);
            return;
        }

        deny(httpResponse);
    }

    private static void deny(HttpServletResponse httpResponse) throws IOException {
        httpResponse.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        httpResponse.setHeader("WWW-Authenticate",
                "Bearer realm=\"protege-mcp\", error=\"invalid_token\"");
        httpResponse.setContentType("application/json");
        httpResponse.getWriter().write("{\"error\":\"invalid_token\"}");
    }
}
