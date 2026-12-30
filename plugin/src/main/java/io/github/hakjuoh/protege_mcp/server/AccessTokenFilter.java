package io.github.hakjuoh.protege_mcp.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Guards the {@code /mcp} endpoint.
 *
 * <p>Authentication rules:
 * <ul>
 *   <li>A broker-managed backend accepts its per-start broker secret ({@code X-Protege-Mcp-Broker})
 *       and trusts the broker-propagated {@link AuthenticatedPrincipal}.
 *   <li>If an {@code Authorization} header is present, it must carry a valid {@code Bearer <token>}
 *       matching either an active ephemeral Ontology Assistant token or the static bearer token.
 *       An invalid or revoked bearer token is always rejected with {@code 401} (never downgraded
 *       to anonymous local access).
 *   <li>If no {@code Authorization} header is present, requests are allowed as
 *       {@link AuthenticatedPrincipal#localAdmin()} when {@code requireBearerToken} is {@code false}
 *       (loopback single-user default), and rejected with {@code 401} when {@code requireBearerToken}
 *       is {@code true} (shared multi-user opt-in or non-loopback bind).
 * </ul>
 */
public final class AccessTokenFilter implements Filter {

    /** Must match {@code McpProxyServlet.BROKER_SECRET_HEADER} (kept literal — no broker import). */
    private static final String BROKER_SECRET_HEADER = "X-Protege-Mcp-Broker";
    private static final ThreadLocal<AuthenticatedPrincipal> CURRENT_PRINCIPAL = new ThreadLocal<>();

    /** Principal authenticated for the HTTP request currently executing on this thread, or null. */
    static AuthenticatedPrincipal currentRequestPrincipal() {
        return CURRENT_PRINCIPAL.get();
    }

    private final LocalTokenStore store;
    private final Supplier<String> brokerSecret;
    private final BooleanSupplier requireBearerToken;

    public AccessTokenFilter(LocalTokenStore store) {
        this(store, () -> null, () -> true);
    }

    public AccessTokenFilter(LocalTokenStore store, Supplier<String> brokerSecret) {
        this(store, brokerSecret, () -> true);
    }

    /**
     * @param store validates static and ephemeral Assistant bearer tokens.
     * @param brokerSecret live per-start broker secret; supplies null when not broker-managed.
     * @param requireBearerToken whether requests without an Authorization header must be rejected.
     */
    public AccessTokenFilter(LocalTokenStore store, Supplier<String> brokerSecret,
            BooleanSupplier requireBearerToken) {
        this.store = Objects.requireNonNull(store, "store");
        this.brokerSecret = brokerSecret == null ? () -> null : brokerSecret;
        this.requireBearerToken = requireBearerToken == null ? () -> true : requireBearerToken;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;

        AuthenticatedPrincipal principal = null;
        if (isBrokerAuthenticated(httpRequest)) {
            String encoded = httpRequest.getHeader(AuthenticatedPrincipal.BROKER_HEADER);
            if (encoded == null) {
                principal = AuthenticatedPrincipal.legacyBroker();
            } else {
                try {
                    principal = AuthenticatedPrincipal.decode(encoded);
                } catch (IllegalArgumentException malformed) {
                    BearerAuth.deny(httpResponse);
                    return;
                }
            }
        } else {
            String header = httpRequest.getHeader("Authorization");
            if (header != null && !header.isBlank()) {
                String token = BearerAuth.extractBearerToken(header);
                if (token == null) {
                    BearerAuth.deny(httpResponse);
                    return;
                }
                principal = store.authenticate(token);
                if (principal == null) {
                    BearerAuth.deny(httpResponse);
                    return;
                }
            } else if (!requireBearerToken.getAsBoolean()) {
                principal = AuthenticatedPrincipal.localAdmin();
            }
        }

        if (principal != null) {
            httpRequest.setAttribute(AuthenticatedPrincipal.REQUEST_ATTRIBUTE, principal);
            AuthenticatedPrincipal previous = CURRENT_PRINCIPAL.get();
            CURRENT_PRINCIPAL.set(principal);
            try {
                chain.doFilter(request, response);
            } finally {
                if (previous == null) {
                    CURRENT_PRINCIPAL.remove();
                } else {
                    CURRENT_PRINCIPAL.set(previous);
                }
            }
            return;
        }

        BearerAuth.deny(httpResponse);
    }

    private boolean isBrokerAuthenticated(HttpServletRequest request) {
        String expected = brokerSecret.get();
        String presented = request.getHeader(BROKER_SECRET_HEADER);
        return expected != null && presented != null && MessageDigest.isEqual(
                presented.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }
}
