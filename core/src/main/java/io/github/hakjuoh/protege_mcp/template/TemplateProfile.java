package io.github.hakjuoh.protege_mcp.template;

import java.util.Locale;

/** Supported built-in ontology template profiles. */
public enum TemplateProfile {
    ROBOT_1_9("robot-1.9", "ROBOT Template 1.9 tabular profile"),
    OTTR_1_0("ottr-1.0", "Reasonable Ontology Templates (OTTR) 1.0 profile"),
    PATTERN_IR("pattern_ir", "Canonical YAML/JSON Pattern IR profile"),
    AUTO("auto", "Auto-detect from file format and header structure");

    private final String id;
    private final String description;

    TemplateProfile(String id, String description) {
        this.id = id;
        this.description = description;
    }

    public String id() {
        return id;
    }

    public String description() {
        return description;
    }

    public static TemplateProfile parse(String value) {
        if (value == null || value.isBlank() || "auto".equalsIgnoreCase(value)) {
            return AUTO;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if ("robot".equals(normalized) || "robot-1.9".equals(normalized)) {
            return ROBOT_1_9;
        }
        if ("ottr".equals(normalized) || "ottr-1.0".equals(normalized) || "stottr".equals(normalized)) {
            return OTTR_1_0;
        }
        if ("pattern_ir".equals(normalized) || "pattern-ir".equals(normalized)
                || "odp".equals(normalized) || "yaml".equals(normalized) || "json".equals(normalized)) {
            return PATTERN_IR;
        }
        throw new IllegalArgumentException("Unknown template profile '" + value
                + "'. Supported profiles are 'robot' (or 'robot-1.9'), 'ottr' (or 'ottr-1.0'), 'pattern_ir', and 'auto'.");
    }

    /** Resolve an explicit profile or detect the profile from a source filename. */
    public static TemplateProfile resolve(String value, String sourcePath) {
        TemplateProfile requested = parse(value);
        if (requested != AUTO) {
            return requested;
        }
        String lower = sourcePath == null ? "" : sourcePath.trim().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".stottr") || lower.endsWith(".ottr")) {
            return OTTR_1_0;
        }
        if (lower.endsWith(".yaml") || lower.endsWith(".yml") || lower.endsWith(".json")) {
            return PATTERN_IR;
        }
        return ROBOT_1_9;
    }
}
