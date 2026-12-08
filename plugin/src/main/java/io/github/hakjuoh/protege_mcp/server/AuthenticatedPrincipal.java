package io.github.hakjuoh.protege_mcp.server;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.core.auth.CapabilityAuthorizer;

/** Versioned, secret-free authenticated identity propagated from broker to one backend. */
public record AuthenticatedPrincipal(int version, String type, String clientId, String displayName,
        Set<String> capabilities, String grantId) {

    public static final String REQUEST_ATTRIBUTE = AuthenticatedPrincipal.class.getName();
    public static final String CONTEXT_KEY = "protege_mcp.principal";
    public static final String BROKER_HEADER = "X-Protege-Mcp-Principal";
    private static final ObjectMapper JSON = new ObjectMapper();
    public static final String LEGACY_FULL_SCOPE = "mcp";
    public static final String READ_SCOPE = "read";
    public static final String LOCAL_ADMIN_CAPABILITY = CapabilityAuthorizer.LOCAL_ADMIN;
    private static final Set<String> LOCAL_ADMIN = localAdminCapabilities();

    public AuthenticatedPrincipal {
        if (version != 1 || type == null || type.isBlank() || clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("invalid authenticated principal");
        }
        capabilities = Collections.unmodifiableSet(new LinkedHashSet<>(
                capabilities == null ? Set.of() : capabilities));
    }

    public static AuthenticatedPrincipal staticAdmin() {
        return new AuthenticatedPrincipal(1, "static", "static-local-admin", "Static local token",
                LOCAL_ADMIN, null);
    }

    public static AuthenticatedPrincipal oauthAdmin(String clientId, String name, String grantId) {
        return new AuthenticatedPrincipal(1, "oauth", clientId,
                name == null || name.isBlank() ? clientId : name, LOCAL_ADMIN, grantId);
    }

    /** Resolve an OAuth scope string to the exact capabilities propagated with that grant. */
    public static AuthenticatedPrincipal oauth(String clientId, String name, String grantId,
            String scope) {
        return new AuthenticatedPrincipal(1, "oauth", clientId,
                name == null || name.isBlank() ? clientId : name,
                capabilitiesForScope(scope), grantId);
    }

    /**
     * Backward-compatible scope mapping. Existing clients use {@code mcp} (or omitted scope) and
     * retain local-admin access. A deliberately requested {@code read} scope is ontology-read only;
     * otherwise each whitespace-separated token must be one public capability value.
     */
    public static Set<String> capabilitiesForScope(String scope) {
        if (scope == null || scope.isBlank()) return LOCAL_ADMIN;
        Set<String> resolved = new LinkedHashSet<>();
        Set<String> profileTokens = new LinkedHashSet<>();
        Set<io.github.hakjuoh.protege_mcp.core.auth.ToolProfile> parsedProfiles = new LinkedHashSet<>();
        boolean legacyFull = false;
        boolean hasExplicitCapability = false;
        for (String token : scope.trim().split("\\s+")) {
            if (LEGACY_FULL_SCOPE.equals(token)) {
                legacyFull = true;
            } else if (READ_SCOPE.equals(token)) {
                hasExplicitCapability = true;
                resolved.add(Capability.ONTOLOGY_READ.value());
            } else {
                var parsedProfile = io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator
                        .parseProfileScopeToken(token);
                if (parsedProfile.isPresent()) {
                    io.github.hakjuoh.protege_mcp.core.auth.ToolProfile profile = parsedProfile.get();
                    parsedProfiles.add(profile);
                    profileTokens.add(io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator
                            .PROFILE_SCOPE_PREFIX + profile.id());
                } else {
                    hasExplicitCapability = true;
                    resolved.add(Capability.fromValue(token).value());
                }
            }
        }
        if (legacyFull) {
            if (profileTokens.isEmpty()) {
                return LOCAL_ADMIN;
            }
            Set<String> combined = new LinkedHashSet<>(LOCAL_ADMIN);
            combined.addAll(profileTokens);
            return Collections.unmodifiableSet(combined);
        }
        if (hasExplicitCapability) {
            resolved.addAll(profileTokens);
            return Collections.unmodifiableSet(resolved);
        }
        Set<String> baseline = null;
        for (io.github.hakjuoh.protege_mcp.core.auth.ToolProfile profile : parsedProfiles) {
            Set<String> caps = profile == io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.FULL
                    ? LOCAL_ADMIN
                    : io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator
                            .baselineCapabilitiesForProfile(profile);
            if (baseline == null) {
                baseline = new LinkedHashSet<>(caps);
            } else {
                baseline.retainAll(caps);
            }
        }
        if (baseline == null) {
            baseline = new LinkedHashSet<>();
        }
        baseline.addAll(profileTokens);
        return Collections.unmodifiableSet(baseline);
    }

    public static Set<String> supportedScopes() {
        Set<String> scopes = new LinkedHashSet<>();
        scopes.add(LEGACY_FULL_SCOPE);
        scopes.add(READ_SCOPE);
        scopes.addAll(Capability.valuesSet());
        scopes.addAll(io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator
                .oauthProfileScopeStrings());
        return Collections.unmodifiableSet(scopes);
    }

    public boolean allows(String capability) {
        return CapabilityAuthorizer.allows(capabilities, capability);
    }

    /**
     * Identity for a request forwarded by a pre-0.6.0 broker, which authenticates the client but
     * sends no principal header. Mixed-version operation is supported (an older shared broker stays
     * alive while other instances still reference it), so these requests must not be locked out.
     */
    public static AuthenticatedPrincipal legacyBroker() {
        return new AuthenticatedPrincipal(1, "broker-legacy", "legacy-broker",
                "Pre-0.6.0 broker (no principal propagation)", LOCAL_ADMIN, null);
    }

    public String encode() {
        try {
            byte[] json = JSON.writeValueAsBytes(Map.of(
                    "version", version,
                    "type", type,
                    "client_id", clientId,
                    "display_name", displayName == null ? "" : displayName,
                    "capabilities", capabilities,
                    "grant_id", grantId == null ? "" : grantId));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json);
        } catch (java.io.IOException impossible) {
            throw new IllegalStateException("Could not encode principal", impossible);
        }
    }

    public static AuthenticatedPrincipal decode(String encoded) {
        if (encoded == null || encoded.length() > 16_384) {
            throw new IllegalArgumentException("missing or oversized broker principal");
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(encoded.getBytes(StandardCharsets.US_ASCII));
            Map<String, Object> map = JSON.readValue(bytes, new TypeReference<Map<String, Object>>() { });
            Set<String> capabilities = new LinkedHashSet<>();
            Object raw = map.get("capabilities");
            if (raw instanceof Iterable<?>) {
                for (Object value : (Iterable<?>) raw) {
                    if (!(value instanceof String) || ((String) value).isBlank()) {
                        throw new IllegalArgumentException("malformed capability");
                    }
                    capabilities.add((String) value);
                }
            }
            return new AuthenticatedPrincipal(((Number) map.get("version")).intValue(),
                    string(map, "type"), string(map, "client_id"), string(map, "display_name"),
                    capabilities, blankToNull(string(map, "grant_id")));
        } catch (RuntimeException | java.io.IOException e) {
            throw new IllegalArgumentException("malformed broker principal", e);
        }
    }

    private static String string(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (!(value instanceof String)) throw new IllegalArgumentException("missing " + key);
        return (String) value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static Set<String> localAdminCapabilities() {
        Set<String> capabilities = new LinkedHashSet<>(Capability.valuesSet());
        capabilities.add("ontology:write"); // accepted by pre-capability 0.6.x principal envelopes
        capabilities.add(LOCAL_ADMIN_CAPABILITY);
        return Collections.unmodifiableSet(capabilities);
    }
}
