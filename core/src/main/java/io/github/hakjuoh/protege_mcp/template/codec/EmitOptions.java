package io.github.hakjuoh.protege_mcp.template.codec;

import java.util.Locale;
import java.util.Map;

/** Format-specific emission options for {@link TemplateFormatCodec#emit}. */
public record EmitOptions(
        String ottrLibraryMode,
        boolean splitInstances,
        String instanceFormat,
        String delimiter,
        String serialization
) {
    public static final String OTTR_STANDARD_LIBRARY = "standard_library";
    public static final String OTTR_SELF_CONTAINED = "self_contained";
    public static final String INSTANCES_STOTTR = "stottr";
    public static final String INSTANCES_TABULAR = "tabular";
    public static final String DELIM_TSV = "tsv";
    public static final String DELIM_CSV = "csv";
    public static final String SERIAL_YAML = "yaml";
    public static final String SERIAL_JSON = "json";

    public EmitOptions {
        ottrLibraryMode = normalizeChoice(ottrLibraryMode, OTTR_STANDARD_LIBRARY,
                OTTR_STANDARD_LIBRARY, OTTR_SELF_CONTAINED);
        instanceFormat = normalizeChoice(instanceFormat, INSTANCES_STOTTR,
                INSTANCES_STOTTR, INSTANCES_TABULAR);
        delimiter = normalizeChoice(delimiter, DELIM_TSV, DELIM_TSV, DELIM_CSV);
        serialization = normalizeChoice(serialization, SERIAL_YAML, SERIAL_YAML, SERIAL_JSON);
    }

    public static EmitOptions defaults() {
        return new EmitOptions(OTTR_STANDARD_LIBRARY, true, INSTANCES_STOTTR, DELIM_TSV, SERIAL_YAML);
    }

    public static EmitOptions fromMap(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return defaults();
        }
        String libMode = raw.get("ottr_library_mode") instanceof String s ? s : OTTR_STANDARD_LIBRARY;
        boolean split = raw.get("split_instances") == null || Boolean.TRUE.equals(raw.get("split_instances"));
        String instFmt = raw.get("instance_format") instanceof String s ? s : INSTANCES_STOTTR;
        String delim = raw.get("delimiter") instanceof String s ? s : DELIM_TSV;
        String ser = raw.get("serialization") instanceof String s ? s : SERIAL_YAML;
        return new EmitOptions(libMode, split, instFmt, delim, ser);
    }

    private static String normalizeChoice(String raw, String fallback, String... allowed) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        for (String a : allowed) {
            if (a.equals(norm)) {
                return norm;
            }
        }
        throw new IllegalArgumentException("Unsupported emit option value '" + raw + "'.");
    }
}
