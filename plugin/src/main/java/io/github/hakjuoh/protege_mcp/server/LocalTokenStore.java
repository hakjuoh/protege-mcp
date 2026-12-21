package io.github.hakjuoh.protege_mcp.server;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * In-memory authenticator for the static bearer token and short-lived ephemeral credentials
 * minted for built-in Ontology Assistant turns.
 *
 * <p>Nothing is persisted: the static token is read live from {@code staticTokenSupplier}, and
 * ephemeral Assistant tokens exist only in memory for the lifetime of a single turn.
 */
public final class LocalTokenStore {

    public record EphemeralToken(String token, long expiresAt, AuthenticatedPrincipal principal) {
    }

    private final Supplier<String> staticTokenSupplier;
    private final LongSupplier clock;
    private final ConcurrentMap<String, EphemeralToken> ephemeralTokens = new ConcurrentHashMap<>();

    public LocalTokenStore(Supplier<String> staticTokenSupplier) {
        this(staticTokenSupplier, System::currentTimeMillis);
    }

    LocalTokenStore(Supplier<String> staticTokenSupplier, LongSupplier clock) {
        this.staticTokenSupplier = Objects.requireNonNull(staticTokenSupplier, "staticTokenSupplier");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Mint a non-persisted ephemeral bearer token bound to {@code principal} for {@code ttlMs}. */
    public EphemeralToken issueEphemeralToken(AuthenticatedPrincipal principal, long ttlMs) {
        Objects.requireNonNull(principal, "principal");
        if (ttlMs <= 0L) {
            throw new IllegalArgumentException("ttlMs must be positive");
        }
        evictExpired();
        String token = SecureTokens.mint();
        long expiresAt = clock.getAsLong() + ttlMs;
        EphemeralToken entry = new EphemeralToken(token, expiresAt, principal);
        ephemeralTokens.put(token, entry);
        return entry;
    }

    /** Return the principal for a live ephemeral token, or {@code null} if unknown/expired. */
    public AuthenticatedPrincipal ephemeralPrincipal(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        EphemeralToken entry = ephemeralTokens.get(token);
        if (entry == null) {
            return null;
        }
        if (clock.getAsLong() >= entry.expiresAt()) {
            ephemeralTokens.remove(token, entry);
            return null;
        }
        return entry.principal();
    }

    /** Revoke a single ephemeral token; returns true if it was active. */
    public boolean revokeEphemeralToken(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        return ephemeralTokens.remove(token) != null;
    }

    /** Extend a live ephemeral token's expiry by {@code ttlMs}; returns false if missing/expired. */
    public boolean renewEphemeralToken(String token, long ttlMs) {
        if (token == null || token.isEmpty() || ttlMs <= 0L) {
            return false;
        }
        long now = clock.getAsLong();
        boolean[] renewed = {false};
        ephemeralTokens.computeIfPresent(token, (key, existing) -> {
            if (now >= existing.expiresAt()) {
                return null;
            }
            renewed[0] = true;
            return new EphemeralToken(existing.token(), now + ttlMs, existing.principal());
        });
        return renewed[0];
    }

    /**
     * Validate a presented bearer token against the live static token and active ephemeral tokens.
     *
     * @return the resolved {@link AuthenticatedPrincipal}, or {@code null} if invalid or expired.
     */
    public AuthenticatedPrincipal authenticate(String presentedToken) {
        if (presentedToken == null || presentedToken.isEmpty()) {
            return null;
        }
        String staticToken = staticTokenSupplier.get();
        if (staticToken != null && !staticToken.isEmpty()
                && MessageDigest.isEqual(
                        presentedToken.getBytes(StandardCharsets.UTF_8),
                        staticToken.getBytes(StandardCharsets.UTF_8))) {
            return AuthenticatedPrincipal.staticAdmin();
        }
        EphemeralToken ephemeral = ephemeralTokens.get(presentedToken);
        if (ephemeral == null) {
            return null;
        }
        if (clock.getAsLong() >= ephemeral.expiresAt()) {
            ephemeralTokens.remove(presentedToken, ephemeral);
            return null;
        }
        return ephemeral.principal();
    }

    private void evictExpired() {
        long now = clock.getAsLong();
        ephemeralTokens.entrySet().removeIf(e -> now >= e.getValue().expiresAt());
    }
}
