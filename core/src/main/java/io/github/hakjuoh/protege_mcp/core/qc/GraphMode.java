package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.Locale;

/**
 * Graph evaluation mode for competency questions, SHACL, and project QC suites.
 */
public enum GraphMode {
    AUTO("auto"),
    ASSERTED("asserted"),
    ENTAILED("entailed"),
    BOTH("both");

    private final String id;

    GraphMode(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    /** Parse a graph mode identifier; unknown values fail closed. */
    public static GraphMode parse(String raw, GraphMode defaultMode) {
        if (raw == null || raw.isBlank()) {
            return defaultMode;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (GraphMode mode : values()) {
            if (mode.id.equals(normalized)) {
                return mode;
            }
        }
        throw new IllegalArgumentException(
                "Invalid graph_mode '" + raw + "'. Expected auto, asserted, entailed, or both.");
    }
}
