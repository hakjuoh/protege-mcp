package io.github.hakjuoh.protege_mcp.core.qc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.function.Function;

/**
 * Resolves 256-bit AES keys for {@link EncryptedEntailmentCache} from external secret references
 * (never from policy files, ontology documents, or logs).
 */
@FunctionalInterface
public interface EntailmentCacheKeyProvider {

    /**
     * Resolve a fresh 32-byte AES-256 key for the given cache configuration. Callers must zeroize
     * the returned array after use.
     */
    byte[] resolveKey(EntailmentCacheConfig config) throws EntailmentCacheException;

    static EntailmentCacheKeyProvider fromEnvironment() {
        return fromLookup(System::getenv, null);
    }

    static EntailmentCacheKeyProvider fromLookup(
            Function<String, String> envLookup,
            Function<String, byte[]> credentialLookup) {
        return config -> {
            if (config == null || !config.enabled()) {
                throw new EntailmentCacheException("cache_disabled",
                        "Entailment cache is not enabled.");
            }
            if (config.keyEnv() != null && !config.keyEnv().isBlank()) {
                String raw = envLookup == null ? null : envLookup.apply(config.keyEnv());
                if (raw == null || raw.isBlank()) {
                    throw new EntailmentCacheException("cache_key_missing",
                            "Entailment cache key environment variable '" + config.keyEnv()
                                    + "' is not set.");
                }
                return decodeKeyMaterial(raw.trim());
            }
            if (config.credentialId() != null && !config.credentialId().isBlank()) {
                if (credentialLookup == null) {
                    throw new EntailmentCacheException("cache_key_missing",
                            "Credential lookup is unavailable for entailment cache credential_id '"
                                    + config.credentialId() + "'.");
                }
                byte[] key = credentialLookup.apply(config.credentialId());
                if (key == null || key.length != 32) {
                    throw new EntailmentCacheException("cache_key_invalid",
                            "Resolved credential_id '" + config.credentialId()
                                    + "' must be exactly 32 bytes for AES-256-GCM.");
                }
                return key;
            }
            throw new EntailmentCacheException("cache_key_missing",
                    "Entailment cache is enabled without key_env or credential_id.");
        };
    }

    static byte[] decodeKeyMaterial(String raw) throws EntailmentCacheException {
        if (raw == null || raw.isBlank()) {
            throw new EntailmentCacheException("cache_key_invalid",
                    "Entailment cache key must not be blank.");
        }
        String trimmed = raw.trim();
        if (trimmed.length() == 64 && isHex(trimmed)) {
            return HexFormat.of().parseHex(trimmed);
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(trimmed.getBytes(StandardCharsets.UTF_8));
            if (decoded.length == 32) {
                return decoded;
            }
        } catch (IllegalArgumentException ignored) {
            // fall through to error
        }
        throw new EntailmentCacheException("cache_key_invalid",
                "Entailment cache key must be 64 hex characters or base64-encoded 32 bytes.");
    }

    private static boolean isHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!hex) {
                return false;
            }
        }
        return true;
    }
}
