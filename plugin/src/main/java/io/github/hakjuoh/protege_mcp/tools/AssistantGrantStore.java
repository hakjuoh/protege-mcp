package io.github.hakjuoh.protege_mcp.tools;

import io.github.hakjuoh.protege_mcp.core.auth.Capability;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Ephemeral, target-scoped capability grants approved interactively for an Assistant session.
 *
 * <p>Only {@code network:access} (exact lowercased host) and {@code filesystem:external} (exact
 * canonical path) are eligible for interactive escalation. Administrative capabilities
 * ({@code server:admin}, {@code local:admin}) and any other capability are always rejected.
 */
public final class AssistantGrantStore {

    public enum Scope {
        ONCE,
        SESSION
    }

    public record GrantRecord(
            String grantRef,
            String clientId,
            String turnGrantId,
            String capability,
            String normalizedTarget,
            Scope scope,
            long expiresAtMillis) {
    }

    static final long DEFAULT_SESSION_TTL_MILLIS = 30L * 60L * 1000L;
    private static final Set<String> ESCALATABLE_CAPABILITIES = Set.of(
            Capability.NETWORK_ACCESS.value(),
            Capability.FILESYSTEM_EXTERNAL.value());

    private final Clock clock;
    private final long sessionTtlMillis;
    private final ConcurrentMap<String, GrantRecord> grantsByRef = new ConcurrentHashMap<>();

    public AssistantGrantStore() {
        this(Clock.systemUTC(), DEFAULT_SESSION_TTL_MILLIS);
    }

    public AssistantGrantStore(Clock clock, long sessionTtlMillis) {
        this.clock = Objects.requireNonNull(clock, "clock");
        if (sessionTtlMillis <= 0L) {
            throw new IllegalArgumentException("sessionTtlMillis must be positive");
        }
        this.sessionTtlMillis = sessionTtlMillis;
    }

    public static boolean isEscalatablyAllowedCapability(String capability) {
        return capability != null && ESCALATABLE_CAPABILITIES.contains(capability);
    }

    public static String normalizeTarget(String capability, String target) {
        if (target == null || target.isBlank()) {
            throw new IllegalArgumentException("target must not be blank");
        }
        if (Capability.NETWORK_ACCESS.value().equals(capability)) {
            String host = target.trim().toLowerCase(Locale.ROOT);
            while (host.endsWith(".")) {
                host = host.substring(0, host.length() - 1);
            }
            if (host.isEmpty()) {
                throw new IllegalArgumentException("host target must not be empty");
            }
            return host;
        }
        if (Capability.FILESYSTEM_EXTERNAL.value().equals(capability)) {
            return target.trim();
        }
        throw new IllegalArgumentException("Capability is not eligible for interactive escalation: "
                + capability);
    }

    public static String newGrantRef() {
        return "grant-" + UUID.randomUUID();
    }

    public GrantRecord recordGrant(
            String clientId,
            String turnGrantId,
            String capability,
            String target,
            Scope scope) {
        return recordGrantWithRef(newGrantRef(), clientId, turnGrantId, capability, target, scope);
    }

    public GrantRecord recordGrantWithRef(
            String grantRef,
            String clientId,
            String turnGrantId,
            String capability,
            String target,
            Scope scope) {
        if (grantRef == null || grantRef.isBlank()) {
            throw new IllegalArgumentException("grantRef must not be blank");
        }
        if (clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("clientId must not be blank");
        }
        if (!isEscalatablyAllowedCapability(capability)) {
            throw new IllegalArgumentException("Capability is not eligible for interactive escalation: "
                    + capability);
        }
        Objects.requireNonNull(scope, "scope");
        String normalizedTarget = normalizeTarget(capability, target);
        long now = clock.millis();
        long expiresAt = now + sessionTtlMillis;
        GrantRecord record = new GrantRecord(
                grantRef, clientId, turnGrantId, capability, normalizedTarget, scope, expiresAt);
        grantsByRef.put(grantRef, record);
        return record;
    }

    public boolean hasActiveSessionGrant(String clientId, String capability, String target) {
        if (clientId == null || clientId.isBlank() || !isEscalatablyAllowedCapability(capability)) {
            return false;
        }
        String normalizedTarget;
        try {
            normalizedTarget = normalizeTarget(capability, target);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        long now = clock.millis();
        for (GrantRecord record : grantsByRef.values()) {
            if (record.expiresAtMillis() <= now) {
                grantsByRef.remove(record.grantRef(), record);
                continue;
            }
            if (record.scope() == Scope.SESSION
                    && record.clientId().equals(clientId)
                    && record.capability().equals(capability)
                    && record.normalizedTarget().equals(normalizedTarget)) {
                return true;
            }
        }
        return false;
    }

    public Optional<String> consumeIfGranted(
            String clientId, String capability, String target) {
        if (clientId == null || clientId.isBlank() || !isEscalatablyAllowedCapability(capability)) {
            return Optional.empty();
        }
        String normalizedTarget;
        try {
            normalizedTarget = normalizeTarget(capability, target);
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
        long now = clock.millis();
        for (GrantRecord record : grantsByRef.values()) {
            if (record.expiresAtMillis() <= now) {
                grantsByRef.remove(record.grantRef(), record);
                continue;
            }
            if (record.clientId().equals(clientId)
                    && record.capability().equals(capability)
                    && record.normalizedTarget().equals(normalizedTarget)) {
                if (record.scope() == Scope.ONCE) {
                    if (grantsByRef.remove(record.grantRef(), record)) {
                        return Optional.of(record.grantRef());
                    }
                    continue;
                }
                return Optional.of(record.grantRef());
            }
        }
        return Optional.empty();
    }

    public List<GrantRecord> listActiveGrants(String clientId) {
        long now = clock.millis();
        List<GrantRecord> active = new ArrayList<>();
        for (GrantRecord record : grantsByRef.values()) {
            if (record.expiresAtMillis() <= now) {
                grantsByRef.remove(record.grantRef(), record);
                continue;
            }
            if (clientId == null || record.clientId().equals(clientId)) {
                active.add(record);
            }
        }
        return List.copyOf(active);
    }

    public boolean revokeGrant(String grantRef) {
        return grantRef != null && grantsByRef.remove(grantRef) != null;
    }

    public int revokeForTurn(String clientId, String turnGrantId) {
        if (clientId == null || turnGrantId == null) {
            return 0;
        }
        int removed = 0;
        for (GrantRecord record : grantsByRef.values()) {
            if (clientId.equals(record.clientId())
                    && turnGrantId.equals(record.turnGrantId())
                    && record.scope() == Scope.ONCE
                    && grantsByRef.remove(record.grantRef(), record)) {
                removed++;
            }
        }
        return removed;
    }

    public int revokeForClient(String clientId) {
        if (clientId == null) {
            return 0;
        }
        int removed = 0;
        for (GrantRecord record : grantsByRef.values()) {
            if (clientId.equals(record.clientId())
                    && grantsByRef.remove(record.grantRef(), record)) {
                removed++;
            }
        }
        return removed;
    }

    public void clear() {
        grantsByRef.clear();
    }
}
