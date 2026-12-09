package io.github.hakjuoh.protege_mcp.core.qc;

import java.io.IOException;

/**
 * Fail-closed exception for encrypted entailment cache key, confinement, or GCM integrity errors.
 */
public final class EntailmentCacheException extends IOException {

    private final String code;

    public EntailmentCacheException(String code, String message) {
        super(message);
        this.code = code == null ? "cache_integrity_error" : code;
    }

    public EntailmentCacheException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code == null ? "cache_integrity_error" : code;
    }

    public String code() {
        return code;
    }
}
