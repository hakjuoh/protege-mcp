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
    public static final String LOCAL_ADMIN_CAPABILITY = CapabilityAuthorizer.LOCAL_ADMIN;
    private static final Set<String> LOCAL_ADMIN = localAdminCapabilities();

    public AuthenticatedPrincipal {
        if (version != 1 || type == null || type.isBlank() || clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("invalid authenticated principal");
        }
        capabilities = Collections.unmodifiableSet(new LinkedHashSet<>(
                capabilities == null ? Set.of() : capabilities));
    }

    /** Identity for an unauthenticated loopback request when bearer auth is not required. */
    public static AuthenticatedPrincipal localAdmin() {
        return new AuthenticatedPrincipal(1, "local", "local-loopback-admin", "Local loopback client",
                LOCAL_ADMIN, null);
    }

    /** Identity for a request authenticated with the static bearer token. */
    public static AuthenticatedPrincipal staticAdmin() {
        return new AuthenticatedPrincipal(1, "static", "static-local-admin", "Static local token",
                LOCAL_ADMIN, null);
    }

    public boolean allows(String capability) {
        return CapabilityAuthorizer.allows(capabilities, capability);
    }

    /** Whether this principal belongs to an in-Protégé Ontology Assistant session. */
    public boolean isAssistantSession() {
        return type != null && type.startsWith("assistant:");
    }

    /**
     * Identity for a request forwarded by an older broker that sends no principal header.
     * Mixed-version operation is supported while an older shared broker is still alive.
     */
    public static AuthenticatedPrincipal legacyBroker() {
        return new AuthenticatedPrincipal(1, "broker-legacy", "legacy-broker",
                "Legacy broker (no principal propagation)", LOCAL_ADMIN, null);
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
        capabilities.add("ontology:write"); // accepted by pre-capability principal envelopes
        capabilities.add(LOCAL_ADMIN_CAPABILITY);
        return Collections.unmodifiableSet(capabilities);
    }
}
