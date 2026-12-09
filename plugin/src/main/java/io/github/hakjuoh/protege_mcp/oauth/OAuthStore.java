package io.github.hakjuoh.protege_mcp.oauth;

import java.net.URI;
import java.net.URISyntaxException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;

/**
 * State for the embedded OAuth 2.1 authorization server: dynamically registered clients, one-time
 * authorization codes (bound to PKCE challenge + redirect + resource), and access/refresh tokens.
 *
 * <p>Registered clients and access/refresh tokens are <b>persisted</b> across restarts via the
 * injected load/save hooks (the Protege preferences store), so a client that connected once keeps
 * working after Protege restarts instead of failing re-authorization with "Unknown client".
 * Authorization codes are intentionally <b>not</b> persisted - they are 2-minute, mid-flow only.
 *
 * <p>Access-token validation also accepts the plugin's static bearer token, so manual
 * {@code --header "Authorization: Bearer <token>"} setups keep working alongside OAuth.
 *
 * <p>For the "Connected clients" view, each client tracks when it was registered and last made an
 * authenticated request ({@link #listClients()}), and individual clients/tokens can be revoked
 * ({@link #revokeClient(String)}, {@link #revokeToken(String)}).
 *
 * <p>Dead registrations clean themselves up - no manual revoking after a client reconnects: when a
 * re-registered client completes authorization, the same-name registrations it replaced are dropped
 * (see {@code removeSupersededSiblings}), and {@link #sweepInactiveClients()} reaps abandoned
 * auth flows after {@link #ABANDONED_CLIENT_GRACE_MS} and clients silent past
 * {@link #INACTIVE_CLIENT_TTL_MS}.
 */
public final class OAuthStore {

    private static final Logger log = LoggerFactory.getLogger(OAuthStore.class);

    private static final long CODE_TTL_MS = 120_000L;            // 2 minutes
    private static final long ACCESS_TTL_MS = 30L * 24 * 3600 * 1000; // 30 days (localhost, single user)
    static final long REFRESH_TTL_MS = 60L * 24 * 3600 * 1000L;       // 60 days (matches INACTIVE_CLIENT_TTL_MS)
    static final long MAX_GRANT_LIFETIME_MS = 90L * 24 * 3600 * 1000L; // 90 days absolute ceiling
    private static final int MAX_ROTATED_REFRESH_TOKENS = 2_048;
    /**
     * A registration holding no token and no pending code (an abandoned auth flow) is cleaned up
     * automatically once this old. The consent phase has no code yet (it is minted on Allow), so
     * this must out-wait a human parked on the consent page: every authorize touch also counts as
     * activity ({@link #noteClientActivity}), so the hour runs from the last consent-page render,
     * not from registration.
     */
    static final long ABANDONED_CLIENT_GRACE_MS = 60 * 60_000L;  // 1 hour
    /** A client that has not authenticated anything this long is cleaned up, tokens and all. */
    static final long INACTIVE_CLIENT_TTL_MS = 60L * 24 * 3600 * 1000; // 60 days (2x access TTL)
    /** Margin under java.util.prefs' 8192-char per-value limit; above this we evict to fit. */
    private static final int PREFERENCES_MAX_PERSIST_CHARS = 8000;
    /** Shared file/prefs hydration cap; callers must reject larger input before JSON parsing. */
    public static final long MAX_PERSISTED_STATE_BYTES = 8L * 1024 * 1024;
    private static final int MAX_PERSISTED_CLIENTS = 4_096;
    static final int MAX_LIVE_CLIENTS = 512;
    private static final int MAX_PERSISTED_GRANTS = 8_192;
    private static final int MAX_PERSISTED_STRING_LENGTH = 4_096;
    private static final int MAX_PERSISTED_TOKEN_LENGTH = 512;
    private static final int MAX_PERSISTED_REDIRECT_URIS = 16;

    public static final String DEFAULT_CLIENT_NAME = "MCP client";
    private static final int MAX_REREGISTRATION_ALIASES = 256;

    /** stale client id -> the client that replaced it; bounded, oldest evicted first. */
    private final Map<String, String> reregistrationAliases = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_REREGISTRATION_ALIASES;
        }
    };
    /** retired client id -> previous non-default clientName; bounded, oldest evicted first. */
    private final Map<String, String> retiredClientNames = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_REREGISTRATION_ALIASES;
        }
    };
    private volatile LifecycleListener lifecycleListener = new LifecycleListener() { };
    private final SecureRandom random = new SecureRandom();
    private final ObjectMapper mapper = new ObjectMapper();
    private final LongSupplier clock;
    private final Supplier<String> staticToken;
    private final Supplier<String> loadState;
    private final Consumer<String> saveState;
    /** Positive persistence cap, or {@code 0} for an uncapped file-backed store. */
    private final int maxPersistChars;
    private final Object persistLock = new Object();

    private final Map<String, Client> clients = new ConcurrentHashMap<>();
    private final Map<String, AuthCode> codes = new ConcurrentHashMap<>();
    private final Map<String, Grant> accessTokens = new ConcurrentHashMap<>();
    private final Map<String, Grant> refreshTokens = new ConcurrentHashMap<>();
    /** SHA-256 hex of recently rotated refresh tokens for reuse detection; guarded by persistLock. */
    private final Map<String, RotatedRefresh> rotatedRefreshTokens = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, RotatedRefresh> eldest) {
            return size() > MAX_ROTATED_REFRESH_TOKENS;
        }
    };
    /** Process-local, non-persisted credentials such as one Ontology Assistant turn. */
    private final Map<String, EphemeralGrant> ephemeralTokens = new ConcurrentHashMap<>();

    /** Last time the static fallback token authenticated a request (0 = never). */
    private final AtomicLong staticTokenLastSeen = new AtomicLong(0L);

    /**
     * When this store last (re)hydrated. {@code lastSeenAt} is bumped in memory on the hot auth
     * path but only persisted on the next mutation, so after a restart the persisted value can
     * understate real activity by weeks; the cleanup rules therefore never act on evidence older
     * than this process's own view (sweep clocks restart at hydration).
     */
    private volatile long hydratedAt;

    /**
     * @param staticToken supplies the current static fallback bearer token (also accepted on /mcp)
     * @param loadState   returns the previously persisted state JSON (or null/empty on first run)
     * @param saveState   persists the given state JSON; pass a no-op to disable persistence
     */
    public OAuthStore(Supplier<String> staticToken, Supplier<String> loadState,
            Consumer<String> saveState) {
        this(staticToken, loadState, saveState, true, PREFERENCES_MAX_PERSIST_CHARS);
    }

    /**
     * @param loadPersistedNow whether to rehydrate the persisted clients + tokens immediately. Pass
     *     {@code false} when the caller cannot yet tell whether this store should see the shared
     *     persisted state - e.g. before the server's port is bound - and call
     *     {@link #loadPersisted()} once it can.
     */
    public OAuthStore(Supplier<String> staticToken, Supplier<String> loadState,
            Consumer<String> saveState, boolean loadPersistedNow) {
        this(staticToken, loadState, saveState, loadPersistedNow,
                PREFERENCES_MAX_PERSIST_CHARS);
    }

    /**
     * Build a store with an explicit persistence-size policy.
     *
     * @param maxPersistChars positive character cap for a preferences-backed value, or {@code 0}
     *     when the save hook writes a normal file with no 8k {@code java.util.prefs} limit
     */
    public OAuthStore(Supplier<String> staticToken, Supplier<String> loadState,
            Consumer<String> saveState, boolean loadPersistedNow, int maxPersistChars) {
        this(staticToken, loadState, saveState, loadPersistedNow, maxPersistChars,
                System::currentTimeMillis);
    }

    /** Test seam: an injected clock makes the time-based cleanup rules assertable without sleeps. */
    OAuthStore(Supplier<String> staticToken, Supplier<String> loadState,
            Consumer<String> saveState, boolean loadPersistedNow, LongSupplier clock) {
        this(staticToken, loadState, saveState, loadPersistedNow,
                PREFERENCES_MAX_PERSIST_CHARS, clock);
    }

    /** Test seam combining an explicit persistence cap with an injected clock. */
    OAuthStore(Supplier<String> staticToken, Supplier<String> loadState,
            Consumer<String> saveState, boolean loadPersistedNow, int maxPersistChars,
            LongSupplier clock) {
        if (maxPersistChars < 0) {
            throw new IllegalArgumentException("maxPersistChars must be >= 0");
        }
        this.clock = clock;
        this.staticToken = staticToken;
        this.loadState = loadState;
        this.saveState = saveState;
        this.maxPersistChars = maxPersistChars;
        this.hydratedAt = clock.getAsLong();
        if (loadPersistedNow) {
            load();
        }
    }

    /**
     * Rehydrate persisted clients + tokens for a store constructed with {@code loadPersistedNow =
     * false}. Locked against a concurrent {@link #persist()} so a half-loaded state can never be
     * snapshotted back out.
     */
    public void loadPersisted() {
        synchronized (persistLock) {
            hydratedAt = clock.getAsLong();
            load();
        }
    }

    public void setLifecycleListener(LifecycleListener listener) {
        this.lifecycleListener = listener == null ? new LifecycleListener() { } : listener;
    }

    private void notifyClientDrops(List<String> droppedClients) {
        if (droppedClients.isEmpty()) {
            return;
        }
        LifecycleListener listener = this.lifecycleListener;
        for (String droppedId : droppedClients) {
            listener.onClientDropped(droppedId);
        }
    }

    // -------------------------------------------------------------- clients (RFC 7591)

    public Client registerClient(List<String> redirectUris, String clientName) {
        String id = "mcpc_" + randomId();
        Client c = new Client(id, clientName, new CopyOnWriteArraySet<>(redirectUris),
                clock.getAsLong());
        List<String> dropped = new ArrayList<>();
        // persistLock makes the mutation + persist() snapshot atomic so a concurrent persist() can
        // never serialize a half-applied change.
        synchronized (persistLock) {
            // A registration burst (repeated failed reconnects) is the moment dead weight piles up;
            // sweeping here keeps the store clean even when nothing ever reads the client list.
            sweepInactiveClientsLocked(dropped);
            if (clients.size() >= MAX_LIVE_CLIENTS) {
                throw new ClientCapacityExceededException(
                        "OAuth client registration limit (" + MAX_LIVE_CLIENTS + ") reached");
            }
            clients.put(id, c);
            persist(dropped);
        }
        notifyClientDrops(dropped);
        log.info("protege-mcp oauth: registered client {} ({}), redirect_uris={}",
                id, clientName, c.redirectUris);
        return c;
    }

    public Client client(String clientId) {
        if (clientId == null) {
            return null;
        }
        return clients.get(clientId);
    }

    /** The live client for {@code clientId}, following a re-registration alias if there is one. */
    public Client resolveClient(String clientId) {
        Client c = client(clientId);
        if (c != null) {
            return c;
        }
        String target = clientId == null ? null : reregisteredAs(clientId);
        return target == null ? null : clients.get(target);
    }

    /**
     * Silent re-registration for a client that still presents a {@code client_id} this server no
     * longer holds (revoked, cleaned up, or lost in a reset) - typically an MCP client that cached
     * its dynamic registration and never re-registers on its own. The stale id is NOT revived (the
     * broker fences revoked ids): a fresh client is registered for the same loopback callback and
     * the stale id is remembered as an alias so the authorization-code exchange, which echoes the
     * stale id, still matches. The user still has to approve on the consent page, exactly as after
     * a normal registration.
     *
     * @return the (existing or new) client, or null when {@code staleId} is not an id we could have issued
     */
    public Client reregisterStaleClient(String staleId, String redirectUri) {
        return reregisterStaleClient(staleId, redirectUri, null);
    }

    /**
     * Variant of {@link #reregisterStaleClient(String, String)} that preserves the retired
     * client's display name if known, else uses {@code fallbackClientName} if non-blank, else
     * {@link #DEFAULT_CLIENT_NAME}, and adapts an aliased client if it reconnects with a second
     * valid redirect URI.
     */
    public Client reregisterStaleClient(String staleId, String redirectUri,
            String fallbackClientName) {
        if (staleId == null || !staleId.startsWith("mcpc_") || redirectUri == null) {
            return null;
        }
        Client result;
        List<String> dropped = new ArrayList<>();
        boolean newlyCreated = false;
        synchronized (persistLock) {
            Client direct = clients.get(staleId);
            if (direct != null) {
                return direct.allowsRedirect(redirectUri) ? direct : null;
            }
            String aliasTarget = reregisteredAs(staleId);
            Client aliased = aliasTarget == null ? null : clients.get(aliasTarget);
            if (aliased != null) {
                if (aliased.allowsRedirect(redirectUri)) {
                    return aliased;
                }
                if (aliased.redirectUris.size() < MAX_PERSISTED_REDIRECT_URIS) {
                    aliased.redirectUris.add(redirectUri);
                    persist(dropped);
                    result = aliased;
                } else {
                    return null;
                }
            } else {
                String resolvedName = resolveStaleClientNameLocked(staleId, fallbackClientName);
                sweepInactiveClientsLocked(dropped);
                if (clients.size() >= MAX_LIVE_CLIENTS) {
                    throw new ClientCapacityExceededException(
                            "OAuth client registration limit (" + MAX_LIVE_CLIENTS + ") reached");
                }
                String freshId = "mcpc_" + randomId();
                Client fresh = new Client(freshId, resolvedName,
                        new CopyOnWriteArraySet<>(List.of(redirectUri)), clock.getAsLong());
                clients.put(freshId, fresh);
                synchronized (reregistrationAliases) {
                    reregistrationAliases.put(staleId, freshId);
                }
                persist(dropped);
                result = fresh;
                newlyCreated = true;
            }
        }
        notifyClientDrops(dropped);
        if (newlyCreated) {
            log.info("protege-mcp oauth: client id {} is no longer registered; re-registered as {} ({})",
                    staleId, result.clientId, result.clientName);
        }
        return result;
    }

    /** Read-only display name suggestion for a stale {@code mcpc_*} client without mutating state. */
    public String suggestStaleClientName(String staleId, String fallbackClientName) {
        synchronized (persistLock) {
            return resolveStaleClientNameLocked(staleId, fallbackClientName);
        }
    }

    private String resolveStaleClientNameLocked(String staleId, String fallbackClientName) {
        String remembered;
        synchronized (retiredClientNames) {
            remembered = retiredClientNames.get(staleId);
        }
        if (remembered != null && !remembered.isBlank()) {
            return remembered;
        }
        if (fallbackClientName != null && !fallbackClientName.isBlank()) {
            return fallbackClientName;
        }
        return DEFAULT_CLIENT_NAME;
    }

    private String reregisteredAs(String staleId) {
        synchronized (reregistrationAliases) {
            return reregistrationAliases.get(staleId);
        }
    }

    // -------------------------------------------------------------- authorization codes

    public String newAuthCode(String clientId, String redirectUri, String codeChallenge,
            String scope, String resource) {
        purgeExpired();
        String code = "mcpa_" + randomId();
        codes.put(code, new AuthCode(clientId, redirectUri, codeChallenge, scope, resource,
                clock.getAsLong() + CODE_TTL_MS));
        return code;
    }

    /** Test/support helper for unbound single-use removal; production token exchange uses redeemAuthCode. */
    AuthCode consumeAuthCode(String code) {
        if (code == null) {
            return null;
        }
        AuthCode a = codes.remove(code);
        if (a == null || a.expiresAt < clock.getAsLong()) {
            return null;
        }
        return a;
    }

    /**
     * Atomically validate and consume an authorization code.
     *
     * <p>Invalid token-endpoint attempts must not consume a code: a malformed retry can come from
     * a client recovering from a stale redirect, while a valid PKCE exchange still needs to be
     * possible. The map computation makes validation and one-time removal one operation for
     * concurrent token requests. Unknown and expired codes remain indistinguishable from a
     * mismatch to the caller.
     */
    public AuthCode redeemAuthCode(String code, String clientId, String redirectUri,
            String codeVerifier) {
        if (code == null) {
            return null;
        }
        AuthCode[] redeemed = new AuthCode[1];
        codes.computeIfPresent(code, (ignored, candidate) -> {
            if (candidate.expiresAt <= clock.getAsLong()) {
                return null;
            }
            if (!(java.util.Objects.equals(candidate.clientId, clientId)
                    || candidate.clientId.equals(reregisteredAs(clientId)))
                    || !java.util.Objects.equals(candidate.redirectUri, redirectUri)
                    || !PkceUtil.verifyS256(codeVerifier, candidate.codeChallenge)) {
                return candidate;
            }
            redeemed[0] = candidate;
            return null;
        });
        return redeemed[0];
    }

    // -------------------------------------------------------------- tokens

    public Tokens issueTokens(String clientId, String scope, String resource) {
        // The access + refresh pair share a grant id so revoking either one drops both (RFC 7009).
        return issueTokens(clientId, scope, resource, randomId());
    }

    private Tokens issueTokens(String clientId, String scope, String resource, String grantId) {
        TokensResult result;
        synchronized (persistLock) {
            result = issueTokensLocked(clientId, scope, resource, grantId, 0L);
        }
        notifyTokensResult(clientId, result);
        return result.tokens;
    }

    private TokensResult issueTokensLocked(String clientId, String scope, String resource,
            String grantId, long existingGrantExpiresAt) {
        String accessToken = "mcpt_" + randomId();
        String refreshToken = "mcpr_" + randomId();
        long now = clock.getAsLong();
        long grantExpiresAt = existingGrantExpiresAt > 0
                ? existingGrantExpiresAt
                : now + MAX_GRANT_LIFETIME_MS;
        long accessExpiresAt = Math.min(now + ACCESS_TTL_MS, grantExpiresAt);
        long refreshExpiresAt = Math.min(now + REFRESH_TTL_MS, grantExpiresAt);
        long expiresInSeconds = Math.max(1L, (accessExpiresAt - now) / 1000L);
        Set<String> replacedGrants = new LinkedHashSet<>();
        for (Grant g : accessTokens.values()) {
            if (clientId.equals(g.clientId) && !grantId.equals(g.grantId)) {
                replacedGrants.add(g.grantId);
            }
        }
        for (Grant g : refreshTokens.values()) {
            if (clientId.equals(g.clientId) && !grantId.equals(g.grantId)) {
                replacedGrants.add(g.grantId);
            }
        }
        // Keep at most one active grant pair per client: drop any prior pair (whether from an
        // earlier browser-auth run or a refresh) so tokens can't accumulate without bound, which
        // would otherwise bloat the persisted blob and re-introduce "Unknown client" after a
        // restart once it overflows the preference-value size limit.
        accessTokens.values().removeIf(g -> clientId.equals(g.clientId));
        refreshTokens.values().removeIf(g -> clientId.equals(g.clientId));
        accessTokens.put(accessToken,
                new Grant(clientId, grantId, scope, resource, accessExpiresAt, grantExpiresAt));
        refreshTokens.put(refreshToken,
                new Grant(clientId, grantId, scope, resource, refreshExpiresAt, grantExpiresAt));
        List<String> droppedClients = new ArrayList<>();
        Client owner = clients.get(clientId);
        if (owner != null) {
            // Issuing (or refreshing) is client activity: without this bump a client whose
            // requests only ever used a fresh token pair would look idle to the cleanup below.
            owner.lastSeenAt.set(now);
            droppedClients.addAll(removeSupersededSiblings(owner));
        }
        persist(droppedClients);
        log.info("protege-mcp oauth: issued tokens to client {} (scope={})", clientId, scope);
        return new TokensResult(new Tokens(accessToken, refreshToken, scope, expiresInSeconds),
                replacedGrants, droppedClients);
    }

    private void notifyTokensResult(String clientId, TokensResult result) {
        if (result == null) {
            return;
        }
        LifecycleListener listener = this.lifecycleListener;
        for (String oldGrantId : result.replacedGrants) {
            listener.onGrantReplaced(clientId, oldGrantId);
        }
        notifyClientDrops(result.droppedClients);
    }

    private record TokensResult(Tokens tokens, Set<String> replacedGrants,
            List<String> droppedClients) {
    }

    /**
     * The reconnect cleanup: an MCP client that lost or discarded its credentials re-registers
     * (RFC 7591 mints a fresh {@code client_id}), leaving its previous registration behind as dead
     * weight the user otherwise removes by hand. Once the NEW registration proves itself by
     * completing authorization (tokens issued), same-name registrations that predate it and have
     * not authenticated since it appeared are dropped with their tokens. A pending (unexpired)
     * authorization code marks an in-flight flow and is never yanked; a same-name client seen
     * <em>after</em> the successor registered is demonstrably alive and kept. Call under
     * {@link #persistLock}; the caller persists.
     *
     * <p>Generic default registrations ({@link #DEFAULT_CLIENT_NAME}) are never superseded by name
     * because unrelated anonymous/stale-re-registered apps share that fallback name.
     */
    private List<String> removeSupersededSiblings(Client successor) {
        if (successor.clientName == null || successor.clientName.isEmpty()
                || DEFAULT_CLIENT_NAME.equals(successor.clientName)) {
            return List.of(); // no distinct name to match on - never supersede unrelated registrations
        }
        purgeExpired(); // an expired code must not shield a dead registration
        List<Client> victims = new ArrayList<>();
        for (Client c : clients.values()) {
            if (c != successor
                    && successor.clientName.equals(c.clientName)
                    && c.registeredAt < successor.registeredAt
                    && c.lastSeenAt.get() < successor.registeredAt
                    && !hasPendingCode(c.clientId)) {
                victims.add(c);
            }
        }
        List<String> dropped = new ArrayList<>(victims.size());
        for (Client victim : victims) {
            dropClientLocked(victim.clientId);
            dropped.add(victim.clientId);
            log.info("protege-mcp oauth: cleaned up client {} ({}) - superseded by re-registered "
                    + "client {}", victim.clientId, victim.clientName, successor.clientId);
        }
        return dropped;
    }

    public Tokens refresh(String refreshToken) {
        return refresh(refreshToken, null);
    }

    /**
     * Rotate tokens for {@code refreshToken}. When {@code clientId} is provided, reject if it
     * resolves to a different registered/aliased client than the grant's owner.
     */
    public Tokens refresh(String refreshToken, String clientId) {
        if (refreshToken == null) {
            return null;
        }
        long now = clock.getAsLong();
        String tokenHash = sha256Hex(refreshToken);
        String resolvedOwner = null;
        TokensResult result = null;
        RevokedGrant reuseDetected = null;
        synchronized (persistLock) {
            // Lookup, owner liveness, removal, and replacement are one transaction with RFC 7009
            // revocation. A refresh that starts after a revoke cannot resurrect the deleted grant.
            Grant g = refreshTokens.get(refreshToken);
            if (g == null) {
                RotatedRefresh rotated = rotatedRefreshTokens.get(tokenHash);
                if (rotated != null && rotated.expiresAt > now) {
                    if (!rotated.revoked) {
                        rotatedRefreshTokens.put(tokenHash, new RotatedRefresh(
                                rotated.clientId, rotated.grantId, rotated.expiresAt, true));
                        accessTokens.values().removeIf(tok ->
                                rotated.clientId.equals(tok.clientId)
                                        && rotated.grantId.equals(tok.grantId));
                        refreshTokens.values().removeIf(tok ->
                                rotated.clientId.equals(tok.clientId)
                                        && rotated.grantId.equals(tok.grantId));
                        persist();
                        reuseDetected = new RevokedGrant(rotated.clientId, rotated.grantId);
                        log.warn("protege-mcp oauth: refresh token reuse detected for client {} "
                                + "grant {}; revoking grant family",
                                rotated.clientId, rotated.grantId);
                    }
                }
            } else if (g.expiresAt <= now || g.grantExpiresAt <= now) {
                refreshTokens.remove(refreshToken, g);
                persist();
            } else if (clients.get(g.clientId) != null) {
                boolean clientMatch = true;
                if (clientId != null && !clientId.isBlank()) {
                    String aliasTarget = reregisteredAs(clientId);
                    boolean matches = g.clientId.equals(clientId) || g.clientId.equals(aliasTarget);
                    if (!matches) {
                        clientMatch = false;
                    }
                }
                if (clientMatch) {
                    log.debug("protege-mcp oauth: refreshing tokens for client {}", g.clientId);
                    rotatedRefreshTokens.put(tokenHash,
                            new RotatedRefresh(g.clientId, g.grantId, g.grantExpiresAt, false));
                    resolvedOwner = g.clientId;
                    result = issueTokensLocked(
                            g.clientId, g.scope, g.resource, g.grantId, g.grantExpiresAt);
                }
            }
        }
        if (reuseDetected != null) {
            lifecycleListener.onRefreshReuseDetected(reuseDetected.clientId(), reuseDetected.grantId());
            return null;
        }
        if (result == null) {
            return null;
        }
        notifyTokensResult(resolvedOwner, result);
        return result.tokens;
    }

    /** Accept either a live OAuth access token or the plugin's static bearer token. */
    public boolean isValidAccessToken(String token) {
        return authenticate(token) != null;
    }

    /** Resolve a valid token to secret-free identity metadata for broker/backend propagation. */
    public TokenIdentity authenticate(String token) {
        if (token == null) {
            return null;
        }
        String configured = staticToken.get();
        if (configured != null && PkceUtil.constantTimeEquals(token, configured)) {
            staticTokenLastSeen.set(clock.getAsLong());
            return new TokenIdentity(true, "static-local-admin", "Static local token", null, "mcp",
                    "static");
        }
        EphemeralGrant ephemeral = ephemeralTokens.get(token);
        if (ephemeral != null) {
            long now = clock.getAsLong();
            if (ephemeral.expiresAt > now) {
                AuthenticatedPrincipal principal = ephemeral.principal;
                return new TokenIdentity(false, principal.clientId(), principal.displayName(),
                        principal.grantId(), String.join(" ", principal.capabilities().stream()
                                .sorted().toList()), principal.type());
            }
            ephemeralTokens.remove(token, ephemeral);
        }
        Grant g = accessTokens.get(token);
        if (g != null && g.expiresAt > clock.getAsLong()) {
            Client c = clients.get(g.clientId);
            if (c != null) {
                // A token is only honoured while its owning client still exists: revokeClient() and
                // eviction both drop a client together with its tokens, so an orphaned-but-live grant
                // only arises from corrupted persisted state - fail closed there rather than accept a
                // bearer token whose client is gone.
                // Best-effort, in-memory: not persisted on the hot auth path (that would write prefs
                // on every request), so the displayed "last seen" only reaches disk via a later
                // register/issue/revoke and may read stale right after a restart.
                c.lastSeenAt.set(clock.getAsLong());
                return new TokenIdentity(false, c.clientId, c.clientName, g.grantId, g.scope, "oauth");
            }
        }
        return null;
    }

    /**
     * Mint one bounded, process-local credential for an already constructed secret-free principal.
     * It is deliberately absent from persisted OAuth state and the external connected-client list.
     */
    public EphemeralToken issueEphemeralToken(AuthenticatedPrincipal principal, long ttlMillis) {
        if (principal == null || ttlMillis < 1 || ttlMillis > 60L * 60_000L) {
            throw new IllegalArgumentException("ephemeral principal and a 1ms..1h TTL are required");
        }
        principal.capabilities().forEach(OAuthStore::validateEphemeralScopeToken);
        long expiresAt = Math.addExact(clock.getAsLong(), ttlMillis);
        String token = "mcpe_" + randomId();
        ephemeralTokens.put(token, new EphemeralGrant(principal, expiresAt));
        return new EphemeralToken(token, expiresAt, principal);
    }

    private static String validateEphemeralScopeToken(String value) {
        var parsedProfile = ToolProfileNegotiator.parseProfileScopeToken(value);
        if (parsedProfile.isPresent()) {
            ToolProfile profile = parsedProfile.get();
            return ToolProfileNegotiator.PROFILE_SCOPE_PREFIX + profile.id();
        }
        return Capability.fromValue(value).value();
    }

    /** Extend a still-live process-local credential without changing its bearer value or principal. */
    public boolean renewEphemeralToken(String token, long ttlMillis) {
        if (token == null || ttlMillis < 1 || ttlMillis > 60L * 60_000L) return false;
        long now = clock.getAsLong();
        final boolean[] renewed = {false};
        ephemeralTokens.computeIfPresent(token, (ignored, grant) -> {
            if (grant.expiresAt <= now) return null;
            renewed[0] = true;
            return new EphemeralGrant(grant.principal, Math.addExact(now, ttlMillis));
        });
        return renewed[0];
    }

    /** Revoke one process-local credential; it can never be refreshed. */
    public boolean revokeEphemeralToken(String token) {
        return token != null && ephemeralTokens.remove(token) != null;
    }

    /** Secret-free principal snapshot used to fence an ephemeral grant before removing its token. */
    public AuthenticatedPrincipal ephemeralPrincipal(String token) {
        EphemeralGrant grant = token == null ? null : ephemeralTokens.get(token);
        if (grant == null) {
            return null;
        }
        if (grant.expiresAt <= clock.getAsLong()) {
            ephemeralTokens.remove(token, grant);
            return null;
        }
        return grant.principal;
    }

    // -------------------------------------------------------------- revocation

    /**
     * Revoke a registered client: remove it along with every access/refresh token and pending
     * authorization code it owns. Returns true if the client existed.
     */
    public boolean revokeClient(String clientId) {
        if (clientId == null) {
            return false;
        }
        Client removed;
        synchronized (persistLock) {
            removed = dropClientLocked(clientId);
            if (removed != null) {
                persist();
            }
        }
        if (removed != null) {
            log.info("protege-mcp oauth: revoked client {} ({}) and all its tokens",
                    clientId, removed.clientName);
        }
        return removed != null;
    }

    /**
     * Revoke a token (RFC 7009). Because the access/refresh pair issued together share a grant id,
     * revoking either one also drops its sibling - so a client that revokes its refresh token does
     * not keep a still-live access token. Returns true if the token was recognised.
     */
    public boolean revokeToken(String token) {
        return revokeTokenGrant(token) != null;
    }

    /** Revoke one OAuth grant and return only its secret-free owner identity. */
    public RevokedGrant revokeTokenGrant(String token) {
        return revokeTokenGrant(token, ignored -> { });
    }

    /**
     * Revoke one OAuth grant after a caller-provided write-ahead fence is durably prepared.
     * The preparation callback runs under the same monitor as refresh and token deletion; if it
     * fails, the grant remains live and the caller can safely retry the revocation.
     */
    public RevokedGrant revokeTokenGrant(String token,
            java.util.function.Consumer<RevokedGrant> prepare) {
        if (token == null) {
            return null;
        }
        synchronized (persistLock) {
            Grant grant = accessTokens.get(token);
            if (grant == null) {
                grant = refreshTokens.get(token);
            }
            if (grant == null) {
                return null;
            }
            RevokedGrant identity = new RevokedGrant(grant.clientId, grant.grantId);
            prepare.accept(identity);
            String grantId = grant.grantId;
            accessTokens.values().removeIf(g -> grantId.equals(g.grantId));
            refreshTokens.values().removeIf(g -> grantId.equals(g.grantId));
            log.debug("protege-mcp oauth: revoked token grant for client {}", grant.clientId);
            persist();
            return identity;
        }
    }

    /** Replay a durable broker journal entry without needing the original bearer token. */
    public boolean revokeGrant(String clientId, String grantId) {
        if (clientId == null || grantId == null) return false;
        synchronized (persistLock) {
            boolean removed = accessTokens.values().removeIf(g -> clientId.equals(g.clientId)
                    && grantId.equals(g.grantId));
            removed |= refreshTokens.values().removeIf(g -> clientId.equals(g.clientId)
                    && grantId.equals(g.grantId));
            if (removed) persist();
            return removed;
        }
    }

    /**
     * Drop registrations that are demonstrably dead: token-less, code-less ones past
     * {@link #ABANDONED_CLIENT_GRACE_MS} (abandoned auth flows - and, deliberately, a client that
     * RFC-7009-revoked all its tokens without re-authorizing: dynamic clients re-register on the
     * next connect), and any client silent past {@link #INACTIVE_CLIENT_TTL_MS} (its tokens go
     * with it - a client that idle would have to refresh anyway). Both clocks run from
     * {@link #hydratedAt} at the earliest, so a restart with stale persisted {@code lastSeenAt}
     * never triggers an early reap. Grants whose owning client is gone (only reachable through a
     * cleanup/exchange race) are dropped too - they can never validate but would otherwise sit in
     * the persisted blob forever. Runs opportunistically from {@link #registerClient},
     * {@link #listClients()} and the broker's maintenance loop; persists only on removal.
     *
     * @return how many clients were cleaned up
     */
    public int sweepInactiveClients() {
        List<String> dropped = new ArrayList<>();
        int swept;
        synchronized (persistLock) {
            swept = sweepInactiveClientsLocked(dropped);
        }
        notifyClientDrops(dropped);
        return swept;
    }

    private int sweepInactiveClientsLocked(List<String> dropped) {
        long now = clock.getAsLong();
        purgeExpired();
        List<Client> victims = new ArrayList<>();
        for (Client c : clients.values()) {
            long lastEvidence = Math.max(hydratedAt, Math.max(c.registeredAt, c.lastSeenAt.get()));
            boolean deadWeight = !hasTokens(c.clientId) && !hasPendingCode(c.clientId)
                    && now - lastEvidence > ABANDONED_CLIENT_GRACE_MS;
            if (deadWeight || now - lastEvidence > INACTIVE_CLIENT_TTL_MS) {
                victims.add(c);
            }
        }
        for (Client victim : victims) {
            dropClientLocked(victim.clientId);
            dropped.add(victim.clientId);
            log.info("protege-mcp oauth: cleaned up inactive client {} ({})",
                    victim.clientId, victim.clientName);
        }
        boolean orphansDropped = accessTokens.values().removeIf(g -> !clients.containsKey(g.clientId));
        orphansDropped |= refreshTokens.values().removeIf(g -> !clients.containsKey(g.clientId));
        if (!victims.isEmpty() || orphansDropped) {
            persist(dropped);
        }
        return victims.size();
    }

    /**
     * Count an authorization touch (consent page render, allow/deny decision) as client activity.
     * The consent phase holds no token and no code yet, so without this a human parked on the
     * consent page looks exactly like an abandoned registration to {@link #sweepInactiveClients}.
     */
    public void noteClientActivity(String clientId) {
        Client c = clientId == null ? null : clients.get(clientId);
        if (c != null) {
            c.lastSeenAt.set(clock.getAsLong());
        }
    }

    /** Remove a client with everything it owns (tokens, pending codes). Call under persistLock. */
    private Client dropClientLocked(String clientId) {
        Client removed = clients.remove(clientId);
        if (removed != null && removed.clientName != null && !removed.clientName.isBlank()
                && !DEFAULT_CLIENT_NAME.equals(removed.clientName)) {
            synchronized (retiredClientNames) {
                retiredClientNames.put(clientId, removed.clientName);
            }
        }
        // Only drop aliases pointing TO this removed client (by value). Never remove by key:
        // BackendRevocationFanout replays revokeClient(staleId), which must not erase staleId -> freshId.
        synchronized (reregistrationAliases) {
            reregistrationAliases.values().removeIf(clientId::equals);
        }
        accessTokens.values().removeIf(g -> clientId.equals(g.clientId));
        refreshTokens.values().removeIf(g -> clientId.equals(g.clientId));
        rotatedRefreshTokens.values().removeIf(r -> clientId.equals(r.clientId));
        codes.values().removeIf(a -> clientId.equals(a.clientId));
        return removed;
    }

    private boolean hasTokens(String clientId) {
        for (Grant g : accessTokens.values()) {
            if (clientId.equals(g.clientId)) {
                return true;
            }
        }
        for (Grant g : refreshTokens.values()) {
            if (clientId.equals(g.clientId)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPendingCode(String clientId) {
        for (AuthCode a : codes.values()) {
            if (clientId.equals(a.clientId)) {
                return true;
            }
        }
        return false;
    }

    /** Snapshot of the currently registered clients for display (newest registration first). */
    public List<ClientInfo> listClients() {
        sweepInactiveClients();
        long now = clock.getAsLong();
        List<ClientInfo> out = new ArrayList<>();
        for (Client c : clients.values()) {
            int activeAccess = 0;
            long latestExpiry = 0L;
            Set<String> capabilities = new LinkedHashSet<>();
            for (Grant g : accessTokens.values()) {
                if (c.clientId.equals(g.clientId) && g.expiresAt > now) {
                    activeAccess++;
                    if (g.expiresAt > latestExpiry) {
                        latestExpiry = g.expiresAt;
                    }
                    addEffectiveCapabilities(capabilities, g.scope);
                }
            }
            for (Grant g : refreshTokens.values()) {
                if (c.clientId.equals(g.clientId) && g.expiresAt > now) {
                    addEffectiveCapabilities(capabilities, g.scope);
                }
            }
            out.add(new ClientInfo(c.clientId, c.clientName, c.registeredAt, c.lastSeenAt.get(),
                    activeAccess, latestExpiry, capabilities));
        }
        out.sort((a, b) -> Long.compare(b.registeredAt, a.registeredAt));
        return out;
    }

    private static void addEffectiveCapabilities(Set<String> target, String scope) {
        try {
            target.addAll(AuthenticatedPrincipal.capabilitiesForScope(scope));
        } catch (IllegalArgumentException invalidPersistedScope) {
            // The request filter also rejects this grant. Keep management status available and
            // report no authority from corrupted/unsupported persisted scope data.
        }
    }

    /** Last time the static fallback token authenticated a request (0 = never). */
    public long getStaticTokenLastSeen() {
        return staticTokenLastSeen.get();
    }

    // -------------------------------------------------------------- persistence

    /**
     * Serialize clients + tokens to JSON and hand it to the save hook. Codes are not persisted.
     *
     * <p>When {@link #maxPersistChars} is positive, this is the standalone Protege preference store:
     * {@code java.util.prefs} caps a single value at 8192 chars and <em>throws</em> above that. To
     * guarantee the write always succeeds (a silent failure would freeze the persisted state and
     * re-introduce "Unknown client" on the next restart), expired tokens are purged and, if the blob
     * is still too large, the least-recently-seen clients are evicted until it fits. The broker's
     * normal-file store sets the cap to zero, so it never evicts merely for serialized size.
     */
    private void persist() {
        persist(null);
    }

    private void persist(List<String> droppedClients) {
        if (saveState == null) {
            return;
        }
        synchronized (persistLock) {
            try {
                purgeExpired();
                String json = serializeState();
                int evicted = 0;
                String evictedId;
                while (maxPersistChars > 0 && json.length() > maxPersistChars
                        && (evictedId = evictLeastRecentlySeenClient()) != null) {
                    if (droppedClients != null) {
                        droppedClients.add(evictedId);
                    }
                    evicted++;
                    json = serializeState();
                }
                if (evicted > 0) {
                    log.warn("protege-mcp oauth: persisted state exceeded the {}-char preference "
                            + "limit; evicted {} least-recently-seen client(s) - they will re-authorize "
                            + "on next connect", maxPersistChars, evicted);
                }
                saveState.accept(json);
            } catch (Exception e) {
                if (maxPersistChars == 0) {
                    if (e instanceof RuntimeException runtime) throw runtime;
                    throw new IllegalStateException("failed to persist broker OAuth state", e);
                }
                log.warn("protege-mcp oauth: failed to persist state", e);
            }
        }
    }

    /** Force a durable snapshot; file-backed broker stores fail closed if the save hook fails. */
    public void persistState() {
        List<String> dropped = new ArrayList<>();
        persist(dropped);
        notifyClientDrops(dropped);
    }

    private String serializeState() throws com.fasterxml.jackson.core.JsonProcessingException {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Map<String, Object>> clientList = new ArrayList<>();
        for (Client c : clients.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("clientId", c.clientId);
            m.put("clientName", c.clientName);
            m.put("redirectUris", new ArrayList<>(c.redirectUris));
            m.put("registeredAt", c.registeredAt);
            m.put("lastSeenAt", c.lastSeenAt.get());
            clientList.add(m);
        }
        root.put("clients", clientList);
        root.put("accessTokens", grantsToJson(accessTokens));
        root.put("refreshTokens", grantsToJson(refreshTokens));
        Map<String, String> liveAliases = new LinkedHashMap<>();
        synchronized (reregistrationAliases) {
            for (Map.Entry<String, String> entry : reregistrationAliases.entrySet()) {
                if (clients.containsKey(entry.getValue())) {
                    liveAliases.put(entry.getKey(), entry.getValue());
                }
            }
        }
        if (!liveAliases.isEmpty()) {
            root.put("aliases", liveAliases);
        }
        if (!rotatedRefreshTokens.isEmpty()) {
            List<Map<String, Object>> rotatedList = new ArrayList<>();
            int skip = Math.max(0, rotatedRefreshTokens.size() - 256);
            int idx = 0;
            for (Map.Entry<String, RotatedRefresh> e : rotatedRefreshTokens.entrySet()) {
                if (idx++ < skip) {
                    continue;
                }
                RotatedRefresh r = e.getValue();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("tokenHash", e.getKey());
                m.put("clientId", r.clientId);
                m.put("grantId", r.grantId);
                m.put("expiresAt", r.expiresAt);
                if (r.revoked) {
                    m.put("revoked", true);
                }
                rotatedList.add(m);
            }
            root.put("rotatedRefreshTokens", rotatedList);
        }
        return mapper.writeValueAsString(root);
    }

    /**
     * Evict the client whose last activity (authenticated request, or the registration itself for
     * a never-seen client) is oldest, together with its tokens. Counting registration as activity
     * matters at capacity: ordering by raw {@code lastSeenAt} would rank a just-registered client
     * (still 0) below every previously seen one and evict it during its own registration - it
     * would then finish authorization against a record that no longer exists.
     */
    private String evictLeastRecentlySeenClient() {
        Client victim = null;
        long victimActivity = Long.MAX_VALUE;
        for (Client c : clients.values()) {
            long activity = Math.max(c.lastSeenAt.get(), c.registeredAt);
            if (victim == null
                    || activity < victimActivity
                    || (activity == victimActivity && c.registeredAt < victim.registeredAt)) {
                victim = c;
                victimActivity = activity;
            }
        }
        if (victim == null) {
            return null;
        }
        dropClientLocked(victim.clientId);
        return victim.clientId;
    }

    private static List<Map<String, Object>> grantsToJson(Map<String, Grant> tokens) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, Grant> e : tokens.entrySet()) {
            Grant g = e.getValue();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("token", e.getKey());
            m.put("clientId", g.clientId);
            m.put("grantId", g.grantId);
            m.put("scope", g.scope);
            m.put("resource", g.resource);
            m.put("expiresAt", g.expiresAt);
            m.put("grantExpiresAt", g.grantExpiresAt);
            out.add(m);
        }
        return out;
    }

    /** Rehydrate persisted clients + tokens on construction, dropping anything already expired. */
    private void load() {
        if (loadState == null) {
            return;
        }
        String json;
        try {
            json = loadState.get();
        } catch (Exception e) {
            log.warn("protege-mcp oauth: failed to read persisted state", e);
            return;
        }
        if (json == null || json.isEmpty()) {
            return;
        }
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_PERSISTED_STATE_BYTES) {
            log.warn("protege-mcp oauth: persisted state exceeds the {} byte bound; starting fresh",
                    MAX_PERSISTED_STATE_BYTES);
            return;
        }
        try {
            JsonNode root = mapper.readTree(json);
            JsonNode clientsNode = root.path("clients");
            JsonNode accessTokensNode = root.path("accessTokens");
            JsonNode refreshTokensNode = root.path("refreshTokens");
            if (!root.isObject() || !clientsNode.isArray() || !accessTokensNode.isArray()
                    || !refreshTokensNode.isArray()
                    || clientsNode.size() > MAX_PERSISTED_CLIENTS
                    || accessTokensNode.size() > MAX_PERSISTED_GRANTS
                    || refreshTokensNode.size() > MAX_PERSISTED_GRANTS) {
                throw new IllegalArgumentException("persisted OAuth state exceeds its schema bounds");
            }
            for (JsonNode c : clientsNode) {
                if (!c.isObject()) {
                    continue;
                }
                Set<String> uris = new LinkedHashSet<>();
                JsonNode redirectUris = c.path("redirectUris");
                if (!redirectUris.isArray() || redirectUris.size() > MAX_PERSISTED_REDIRECT_URIS) {
                    continue;
                }
                for (JsonNode u : redirectUris) {
                    if (!u.isTextual() || u.textValue().length() > MAX_PERSISTED_STRING_LENGTH) {
                        uris.clear();
                        break;
                    }
                    uris.add(u.textValue());
                }
                String clientId = boundedText(c, "clientId", MAX_PERSISTED_STRING_LENGTH);
                String clientName = boundedText(c, "clientName", MAX_PERSISTED_STRING_LENGTH);
                if (clientId == null || clientId.isBlank() || uris.isEmpty()) {
                    continue;
                }
                Client client = new Client(clientId, clientName, new CopyOnWriteArraySet<>(uris),
                        c.path("registeredAt").asLong());
                client.lastSeenAt.set(c.path("lastSeenAt").asLong(0L));
                clients.put(client.clientId, client);
            }
            JsonNode aliasesNode = root.path("aliases");
            if (aliasesNode.isObject()) {
                int loadedAliases = 0;
                var fields = aliasesNode.fields();
                while (fields.hasNext() && loadedAliases < MAX_REREGISTRATION_ALIASES) {
                    var entry = fields.next();
                    String staleId = entry.getKey();
                    JsonNode targetNode = entry.getValue();
                    if (staleId != null && staleId.startsWith("mcpc_")
                            && staleId.length() <= MAX_PERSISTED_STRING_LENGTH
                            && targetNode.isTextual()) {
                        String targetId = targetNode.textValue();
                        if (targetId.length() <= MAX_PERSISTED_STRING_LENGTH
                                && clients.containsKey(targetId)) {
                            synchronized (reregistrationAliases) {
                                reregistrationAliases.put(staleId, targetId);
                            }
                            loadedAliases++;
                        }
                    }
                }
            }
            long now = clock.getAsLong();
            loadGrants(accessTokensNode, accessTokens, ACCESS_TTL_MS, now);
            loadGrants(refreshTokensNode, refreshTokens, REFRESH_TTL_MS, now);
            JsonNode rotatedNode = root.path("rotatedRefreshTokens");
            if (rotatedNode.isArray()) {
                int loadedRotated = 0;
                for (JsonNode r : rotatedNode) {
                    if (loadedRotated >= MAX_ROTATED_REFRESH_TOKENS || !r.isObject()) {
                        continue;
                    }
                    String hash = boundedText(r, "tokenHash", 128);
                    String rClientId = boundedText(r, "clientId", MAX_PERSISTED_STRING_LENGTH);
                    String rGrantId = boundedText(r, "grantId", MAX_PERSISTED_STRING_LENGTH);
                    long rExpiresAt = r.path("expiresAt").asLong(0L);
                    boolean rRevoked = r.path("revoked").asBoolean(false);
                    if (hash != null && !hash.isBlank() && rClientId != null && rGrantId != null
                            && rExpiresAt > now) {
                        rotatedRefreshTokens.put(hash,
                                new RotatedRefresh(rClientId, rGrantId, rExpiresAt, rRevoked));
                        loadedRotated++;
                    }
                }
            }
            purgeExpired();
            log.info("protege-mcp oauth: restored {} client(s), {} access token(s) from preferences",
                    clients.size(), accessTokens.size());
        } catch (Exception e) {
            log.warn("protege-mcp oauth: failed to load persisted state; starting fresh", e);
        }
    }

    private static void loadGrants(JsonNode array, Map<String, Grant> target,
            long maxTokenTtlMs, long now) {
        for (JsonNode g : array) {
            if (!g.isObject()) {
                continue;
            }
            String token = boundedText(g, "token", MAX_PERSISTED_TOKEN_LENGTH);
            String clientId = boundedText(g, "clientId", MAX_PERSISTED_STRING_LENGTH);
            String grantId = boundedText(g, "grantId", MAX_PERSISTED_STRING_LENGTH);
            String scope = boundedText(g, "scope", MAX_PERSISTED_STRING_LENGTH);
            String resource = boundedText(g, "resource", MAX_PERSISTED_STRING_LENGTH);
            if (token == null || clientId == null || grantId == null) {
                continue;
            }
            long expiresAt = g.path("expiresAt").asLong(0L);
            if (expiresAt > now + maxTokenTtlMs) {
                // Clamp legacy Long.MAX_VALUE refresh tokens on upgrade.
                expiresAt = now + maxTokenTtlMs;
            }
            long grantExpiresAt = g.path("grantExpiresAt").asLong(0L);
            if (grantExpiresAt <= 0L || grantExpiresAt > now + MAX_GRANT_LIFETIME_MS) {
                grantExpiresAt = now + MAX_GRANT_LIFETIME_MS;
            }
            target.put(token, new Grant(clientId, grantId, scope, resource,
                    expiresAt, grantExpiresAt));
        }
    }

    private static String boundedText(JsonNode node, String field, int maximum) {
        JsonNode value = node.path(field);
        return value.isTextual() && value.textValue().length() <= maximum
                ? value.textValue() : null;
    }

    private void purgeExpired() {
        long now = clock.getAsLong();
        codes.values().removeIf(c -> c.expiresAt < now);
        accessTokens.values().removeIf(g -> g.expiresAt < now || g.grantExpiresAt < now);
        refreshTokens.values().removeIf(g -> g.expiresAt < now || g.grantExpiresAt < now);
        synchronized (persistLock) {
            rotatedRefreshTokens.values().removeIf(r -> r.expiresAt <= now);
        }
        ephemeralTokens.values().removeIf(g -> g.expiresAt <= now);
    }

    private static String sha256Hex(String token) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private String randomId() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // -------------------------------------------------------------- value holders

    public interface LifecycleListener {
        default void onGrantReplaced(String clientId, String replacedGrantId) { }

        default void onClientDropped(String clientId) { }

        default void onRefreshReuseDetected(String clientId, String grantId) {
            onGrantReplaced(clientId, grantId);
        }
    }

    public static final class Client {
        public final String clientId;
        public final String clientName;
        public final Set<String> redirectUris;
        public final long registeredAt;
        final AtomicLong lastSeenAt = new AtomicLong(0L);

        Client(String clientId, String clientName, Set<String> redirectUris, long registeredAt) {
            this.clientId = clientId;
            this.clientName = clientName;
            this.redirectUris = redirectUris instanceof CopyOnWriteArraySet
                    ? redirectUris : new CopyOnWriteArraySet<>(redirectUris);
            this.registeredAt = registeredAt;
        }

        public boolean allowsRedirect(String uri) {
            if (uri == null) {
                return false;
            }
            if (redirectUris.contains(uri)) {
                return true;
            }
            URI candidate;
            try {
                candidate = new URI(uri);
            } catch (URISyntaxException invalid) {
                return false;
            }
            String candidateHost = canonicalLoopbackHost(candidate.getHost());
            if (!isLoopbackHttp(candidate, candidateHost)) {
                return false;
            }
            String candidatePath = normalizedPath(candidate);
            String candidateQuery = candidate.getRawQuery();
            for (String registeredUri : redirectUris) {
                URI reg;
                try {
                    reg = new URI(registeredUri);
                } catch (URISyntaxException invalid) {
                    continue;
                }
                String regHost = canonicalLoopbackHost(reg.getHost());
                if (isLoopbackHttp(reg, regHost)
                        && candidateHost.equals(regHost)
                        && candidatePath.equals(normalizedPath(reg))
                        && Objects.equals(candidateQuery, reg.getRawQuery())) {
                    return true;
                }
            }
            return false;
        }

        private static boolean isLoopbackHttp(URI uri, String canonicalHost) {
            if (canonicalHost == null || !"http".equalsIgnoreCase(uri.getScheme())
                    || uri.getUserInfo() != null || uri.getFragment() != null) {
                return false;
            }
            int port = uri.getPort();
            return port == -1 || (port >= 1 && port <= 65_535);
        }

        private static String canonicalLoopbackHost(String host) {
            if (host == null) {
                return null;
            }
            if ("localhost".equalsIgnoreCase(host)) {
                return "localhost";
            }
            if ("127.0.0.1".equals(host)) {
                return "127.0.0.1";
            }
            if ("::1".equals(host) || "[::1]".equals(host)) {
                return "::1";
            }
            return null;
        }

        private static String normalizedPath(URI uri) {
            String path = uri.getRawPath();
            return (path == null || path.isEmpty()) ? "/" : path;
        }
    }

    public static final class AuthCode {
        public final String clientId;
        public final String redirectUri;
        public final String codeChallenge;
        public final String scope;
        public final String resource;
        final long expiresAt;

        AuthCode(String clientId, String redirectUri, String codeChallenge, String scope,
                String resource, long expiresAt) {
            this.clientId = clientId;
            this.redirectUri = redirectUri;
            this.codeChallenge = codeChallenge;
            this.scope = scope;
            this.resource = resource;
            this.expiresAt = expiresAt;
        }
    }

    private static final class Grant {
        final String clientId;
        final String grantId;
        final String scope;
        final String resource;
        final long expiresAt;
        final long grantExpiresAt;

        Grant(String clientId, String grantId, String scope, String resource,
                long expiresAt, long grantExpiresAt) {
            this.clientId = clientId;
            this.grantId = grantId;
            this.scope = scope;
            this.resource = resource;
            this.expiresAt = expiresAt;
            this.grantExpiresAt = grantExpiresAt;
        }
    }

    private record RotatedRefresh(String clientId, String grantId, long expiresAt, boolean revoked) {
    }

    private record EphemeralGrant(AuthenticatedPrincipal principal, long expiresAt) {
    }

    public static final class Tokens {
        public final String accessToken;
        public final String refreshToken;
        public final String scope;
        public final long expiresInSeconds;

        Tokens(String accessToken, String refreshToken, String scope, long expiresInSeconds) {
            this.accessToken = accessToken;
            this.refreshToken = refreshToken;
            this.scope = scope;
            this.expiresInSeconds = expiresInSeconds;
        }
    }

    /** Non-persisted bearer material returned only to its local issuer. */
    public record EphemeralToken(String token, long expiresAt, AuthenticatedPrincipal principal) {
    }

    /** Secret-free result of authenticating a static, OAuth, or process-local bearer token. */
    public record TokenIdentity(boolean staticToken, String clientId, String clientName,
            String grantId, String scope, String principalType) {

        public AuthenticatedPrincipal principal() {
            if (staticToken) return AuthenticatedPrincipal.staticAdmin();
            if (principalType != null && principalType.startsWith("assistant:")) {
                Set<String> exact = new LinkedHashSet<>();
                if (scope != null && !scope.isBlank()) {
                    for (String value : scope.trim().split("\\s+")) {
                        exact.add(validateEphemeralScopeToken(value));
                    }
                }
                return new AuthenticatedPrincipal(1, principalType, clientId, clientName,
                        exact, grantId);
            }
            return AuthenticatedPrincipal.oauth(clientId, clientName, grantId, scope);
        }
    }

    /** Secret-free identity returned only after an OAuth grant was actually revoked. */
    public record RevokedGrant(String clientId, String grantId) { }

    public static final class ClientCapacityExceededException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ClientCapacityExceededException(String message) {
            super(message);
        }
    }

    /** Immutable per-client snapshot for the UI - decoupled from the mutable {@link Client}. */
    public static final class ClientInfo {
        public final String clientId;
        public final String clientName;
        public final long registeredAt;
        public final long lastSeenAt;          // 0 = never authenticated
        public final int activeAccessTokens;
        public final long latestAccessExpiry;  // 0 = no active access token
        public final Set<String> capabilities;

        ClientInfo(String clientId, String clientName, long registeredAt, long lastSeenAt,
                int activeAccessTokens, long latestAccessExpiry, Set<String> capabilities) {
            this.clientId = clientId;
            this.clientName = clientName;
            this.registeredAt = registeredAt;
            this.lastSeenAt = lastSeenAt;
            this.activeAccessTokens = activeAccessTokens;
            this.latestAccessExpiry = latestAccessExpiry;
            this.capabilities = Set.copyOf(capabilities);
        }
    }
}
