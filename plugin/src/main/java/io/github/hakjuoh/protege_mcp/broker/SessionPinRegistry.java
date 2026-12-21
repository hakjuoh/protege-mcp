package io.github.hakjuoh.protege_mcp.broker;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;

/**
 * Bounded LRU table mapping Streamable-HTTP MCP session ids to the backend window that created
 * them, along with the authenticated client and grant that established each pin.
 *
 * <p>All map operations synchronize on the backing synchronized map; eviction of orphaned pins
 * runs under the same monitor while evaluating the caller-supplied predicate.
 */
final class SessionPinRegistry {

    /** Sessions to remember; beyond this the least recently used pin is dropped (client re-inits). */
    static final int MAX_SESSIONS = 500;

    private record SessionPin(String windowId, String clientId, String grantId) { }

    private final Map<String, SessionPin> sessionToWindow = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, SessionPin> eldest) {
                    return size() > MAX_SESSIONS;
                }
            });

    void pin(String sessionId, String windowId, AuthenticatedPrincipal principal) {
        if (sessionId != null && !sessionId.isEmpty() && windowId != null) {
            String clientId = principal == null ? null : principal.clientId();
            String grantId = principal == null ? null : principal.grantId();
            synchronized (sessionToWindow) {
                sessionToWindow.put(sessionId, new SessionPin(windowId, clientId, grantId));
            }
        }
    }

    Optional<String> windowIdForSession(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) {
            return Optional.empty();
        }
        SessionPin pin = sessionToWindow.get(sessionId);
        return pin == null ? Optional.empty() : Optional.of(pin.windowId());
    }

    boolean ownedBy(String sessionId, AuthenticatedPrincipal principal) {
        if (sessionId == null || sessionId.isEmpty()) {
            return true;
        }
        SessionPin pin = sessionToWindow.get(sessionId);
        if (pin == null || pin.clientId() == null) {
            return true; // compatibility pin from an older request
        }
        return principal != null
                && pin.clientId().equals(principal.clientId())
                && Objects.equals(pin.grantId(), principal.grantId());
    }

    void unpin(String sessionId) {
        if (sessionId != null) {
            sessionToWindow.remove(sessionId);
        }
    }

    /**
     * Drop every session pin whose target window satisfies {@code shouldRemove}.
     */
    void removeForWindows(Predicate<String> shouldRemove) {
        synchronized (sessionToWindow) {
            sessionToWindow.values().removeIf(pin -> shouldRemove.test(pin.windowId()));
        }
    }
}
