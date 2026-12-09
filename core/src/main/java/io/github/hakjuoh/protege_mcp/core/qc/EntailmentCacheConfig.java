package io.github.hakjuoh.protege_mcp.core.qc;

import java.nio.file.Path;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Resolved opt-in entailment cache configuration from {@code project.yaml}.
 */
public record EntailmentCacheConfig(
        boolean enabled,
        Path cacheDir,
        String keyEnv,
        String credentialId,
        int maxEntries,
        long maxTotalBytes) {

    public static final String DEFAULT_RELATIVE_PATH = ".protege-mcp/cache/entailments";
    public static final int DEFAULT_MAX_ENTRIES = 16;
    public static final long DEFAULT_MAX_TOTAL_BYTES = 134_217_728L;

    public static EntailmentCacheConfig disabled() {
        return new EntailmentCacheConfig(false, null, null, null,
                DEFAULT_MAX_ENTRIES, DEFAULT_MAX_TOTAL_BYTES);
    }

    @SuppressWarnings("unchecked")
    public static EntailmentCacheConfig fromPolicy(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            return disabled();
        }
        Object rawValidation = policy.effective().get("validation");
        if (!(rawValidation instanceof Map<?, ?> validation)) {
            return disabled();
        }
        Object rawCache = validation.get("entailment_cache");
        if (!(rawCache instanceof Map<?, ?> cache)) {
            return disabled();
        }
        boolean enabled = Boolean.TRUE.equals(cache.get("enabled"));
        if (!enabled) {
            return disabled();
        }
        String relPath = cache.get("path") instanceof String s && !s.isBlank()
                ? s : DEFAULT_RELATIVE_PATH;
        Path cacheDir = policy.projectRoot().resolve(relPath).normalize();
        String keyEnv = cache.get("key_env") instanceof String s && !s.isBlank() ? s : null;
        String credentialId = cache.get("credential_id") instanceof String s && !s.isBlank() ? s : null;
        int maxEntries = cache.get("max_entries") instanceof Number n
                ? Math.max(1, Math.min(128, n.intValue())) : DEFAULT_MAX_ENTRIES;
        long maxTotalBytes = cache.get("max_total_bytes") instanceof Number n
                ? Math.max(65_536L, Math.min(536_870_912L, n.longValue())) : DEFAULT_MAX_TOTAL_BYTES;
        return new EntailmentCacheConfig(true, cacheDir, keyEnv, credentialId,
                maxEntries, maxTotalBytes);
    }
}
