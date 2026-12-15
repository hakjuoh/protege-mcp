package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Type-safe single source of truth for workspace ontology targeting scope:
 * {@code active}, {@code imports_closure}, or {@code loaded}.
 */
public enum WorkspaceScope {

    ACTIVE("active"),
    IMPORTS_CLOSURE("imports_closure"),
    LOADED("loaded");

    private final String wireName;

    WorkspaceScope(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static List<String> wireNames() {
        return Arrays.stream(values()).map(WorkspaceScope::wireName).toList();
    }

    public static WorkspaceScope parse(String raw, WorkspaceScope defaultScope) {
        if (raw == null || raw.isBlank()) {
            return defaultScope;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        for (WorkspaceScope scope : values()) {
            if (scope.wireName.equals(norm)) {
                return scope;
            }
        }
        throw new IllegalArgumentException(
                "Unknown scope '" + raw + "'. Use " + String.join(", ", wireNames()) + ".");
    }
}
