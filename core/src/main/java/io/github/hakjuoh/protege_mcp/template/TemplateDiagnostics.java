package io.github.hakjuoh.protege_mcp.template;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Shared bounded serialization for {@link TemplateDiagnostic} lists across MCP, headless, and CLI. */
public final class TemplateDiagnostics {

    static final int MAX_CODE_CHARS = 128;
    static final int MAX_TEXT_CHARS = 4096;
    static final int MAX_ROW = 1_000_000;
    static final int MAX_COLUMN = 1_000;

    private TemplateDiagnostics() {}

    public record Rendered(List<Map<String, Object>> diagnostics, boolean truncated) {
        public Rendered {
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }
    }

    public static Rendered renderBounded(List<TemplateDiagnostic> diagnostics) {
        if (diagnostics == null || diagnostics.isEmpty()) {
            return new Rendered(List.of(), false);
        }
        boolean truncated = diagnostics.size() >= TemplateLimits.MAX_DIAGNOSTICS;
        int limit = Math.min(diagnostics.size(), TemplateLimits.MAX_DIAGNOSTICS);
        List<Map<String, Object>> rendered = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            TemplateDiagnostic diag = diagnostics.get(i);
            if (diag == null) {
                continue;
            }
            Map<String, Object> d = new LinkedHashMap<>();
            TruncatedString code = boundString(diag.code(), MAX_CODE_CHARS);
            TruncatedString message = boundString(diag.message(), MAX_TEXT_CHARS);
            truncated |= code.truncated() || message.truncated();
            d.put("code", code.value() == null || code.value().isEmpty() ? "template_diagnostic" : code.value());
            d.put("message", message.value() == null || message.value().isEmpty() ? "Template diagnostic." : message.value());
            d.put("severity", diag.severity().name().toLowerCase(Locale.ROOT));
            if (diag.rowNumber() > 0) {
                d.put("row", Math.min(diag.rowNumber(), MAX_ROW));
            }
            if (diag.columnNumber() > 0) {
                d.put("column", Math.min(diag.columnNumber(), MAX_COLUMN));
            }
            if (diag.header() != null) {
                TruncatedString header = boundString(diag.header(), MAX_TEXT_CHARS);
                truncated |= header.truncated();
                d.put("header", header.value());
            }
            if (diag.directive() != null) {
                TruncatedString directive = boundString(diag.directive(), MAX_TEXT_CHARS);
                truncated |= directive.truncated();
                d.put("directive", directive.value());
            }
            if (diag.rawValue() != null) {
                TruncatedString rawValue = boundString(diag.rawValue(), MAX_TEXT_CHARS);
                truncated |= rawValue.truncated();
                d.put("raw_value", rawValue.value());
            }
            rendered.add(d);
        }
        return new Rendered(rendered, truncated);
    }

    private record TruncatedString(String value, boolean truncated) {}

    private static TruncatedString boundString(String input, int maxChars) {
        if (input == null || input.length() <= maxChars) {
            return new TruncatedString(input, false);
        }
        return new TruncatedString(input.substring(0, maxChars), true);
    }
}
