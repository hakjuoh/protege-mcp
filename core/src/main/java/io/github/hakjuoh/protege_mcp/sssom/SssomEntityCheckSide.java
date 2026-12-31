package io.github.hakjuoh.protege_mcp.sssom;

import java.util.Locale;

/**
 * Selects which mapping endpoints are checked for existence and deprecation against the captured
 * ontology closure during SSSOM validation.
 */
public enum SssomEntityCheckSide {
    BOTH("both", true, true),
    TARGET_ONLY("target_only", false, true),
    SOURCE_ONLY("source_only", true, false),
    NONE("none", false, false);

    private final String wireName;
    private final boolean checkSource;
    private final boolean checkTarget;

    SssomEntityCheckSide(String wireName, boolean checkSource, boolean checkTarget) {
        this.wireName = wireName;
        this.checkSource = checkSource;
        this.checkTarget = checkTarget;
    }

    public String wireName() {
        return wireName;
    }

    public boolean checkSource() {
        return checkSource;
    }

    public boolean checkTarget() {
        return checkTarget;
    }

    public static SssomEntityCheckSide parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return BOTH;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "both" -> BOTH;
            case "target_only" -> TARGET_ONLY;
            case "source_only" -> SOURCE_ONLY;
            case "none" -> NONE;
            default -> throw new IllegalArgumentException(
                    "Invalid entity_check_side '" + raw
                            + "'. Expected one of: both, target_only, source_only, none.");
        };
    }
}
