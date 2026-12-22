package io.github.hakjuoh.protege_mcp.server;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.InitializeChannels;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator.NegotiatedProfile;

/**
 * Tracks negotiated per-session {@link ToolProfile} ceilings on the live HTTP MCP transport and
 * propagates the pending session negotiation cleanly from HTTP {@code initialize} validation into
 * SDK session creation (ADR 0011 Decision #6).
 */
public final class SessionToolProfileRegistry {

    private static final int MAX_TRACKED_SESSIONS = 4096;

    private final ToolProfile serverCeiling;
    private final Set<String> registeredTools;
    private final Map<String, NegotiatedProfile> sessions = Collections.synchronizedMap(
            new LinkedHashMap<>(128, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, NegotiatedProfile> eldest) {
                    return size() > MAX_TRACKED_SESSIONS;
                }
            });
    private final ThreadLocal<NegotiatedProfile> pendingInitialization = new ThreadLocal<>();
    private final ThreadLocal<AuthenticatedPrincipal> pendingPrincipal = new ThreadLocal<>();

    public SessionToolProfileRegistry(ToolProfile serverCeiling, Set<String> registeredTools) {
        this.serverCeiling = serverCeiling == null ? ToolProfile.FULL : serverCeiling;
        // Retain the full unfiltered transport catalog so negotiate() detects when a requested
        // profile includes tools excluded by the server ceiling (e.g. authoring vs qc-only).
        this.registeredTools = Collections.unmodifiableSet(new java.util.LinkedHashSet<>(
                Objects.requireNonNull(registeredTools, "registeredTools")));
    }

    public ToolProfile serverCeiling() {
        return serverCeiling;
    }

    public Set<String> registeredTools() {
        return registeredTools;
    }

    /**
     * Effective catalog for a connecting principal: Ontology Assistant sessions receive
     * assistant-only UI tools in addition to the standard catalog; external MCP clients do not.
     */
    public Set<String> catalogFor(AuthenticatedPrincipal principal) {
        boolean assistantSession = principal != null && principal.isAssistantSession();
        return ToolProfileNegotiator.filterCatalogForSession(registeredTools, assistantSession);
    }

    public void bind(String sessionId, NegotiatedProfile profile) {
        if (sessionId != null && !sessionId.isBlank() && profile != null) {
            sessions.put(sessionId, profile);
        }
    }

    public NegotiatedProfile get(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        return sessions.get(sessionId);
    }

    public void remove(String sessionId) {
        if (sessionId != null && !sessionId.isBlank()) {
            sessions.remove(sessionId);
        }
    }

    public void setPendingForRequest(NegotiatedProfile profile) {
        if (profile == null) {
            pendingInitialization.remove();
        } else {
            pendingInitialization.set(profile);
        }
    }

    public NegotiatedProfile consumePendingForRequest() {
        NegotiatedProfile pending = pendingInitialization.get();
        pendingInitialization.remove();
        return pending;
    }

    /**
     * Publish the request principal for the session factory running on this thread. The filter
     * sets it for every request; the factory consumes it only when it must fall back to
     * re-negotiation (no pending profile). Publishing unconditionally — not just alongside a
     * pending profile — lets the fallback re-negotiate with the real principal instead of
     * guessing from an empty capability set.
     */
    public void setPendingPrincipalForRequest(AuthenticatedPrincipal principal) {
        if (principal == null) {
            pendingPrincipal.remove();
        } else {
            pendingPrincipal.set(principal);
        }
    }

    public AuthenticatedPrincipal consumePendingPrincipalForRequest() {
        AuthenticatedPrincipal principal = pendingPrincipal.get();
        pendingPrincipal.remove();
        return principal;
    }

    public void clearPendingForRequest() {
        pendingInitialization.remove();
        pendingPrincipal.remove();
    }

    /**
     * Resolve the active profile for a {@code tools/call} invocation. Uses the session binding when
     * present; otherwise enforces the server ceiling and any {@code profile:<id>} capability scopes on
     * {@code principal}.
     */
    public NegotiatedProfile effectiveForCall(String sessionId, AuthenticatedPrincipal principal) {
        NegotiatedProfile bound = get(sessionId);
        if (bound != null) {
            return bound;
        }
        return ToolProfileNegotiator.negotiate(
                serverCeiling,
                principal == null ? Set.of() : principal.capabilities(),
                catalogFor(principal),
                java.util.List.of(),
                java.util.List.of(),
                InitializeChannels.none());
    }
}
