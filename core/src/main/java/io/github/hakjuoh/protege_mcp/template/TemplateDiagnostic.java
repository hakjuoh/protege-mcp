package io.github.hakjuoh.protege_mcp.template;

import java.util.Map;
import java.util.Objects;

import io.github.hakjuoh.protege_mcp.contracts.Finding;
import io.github.hakjuoh.protege_mcp.contracts.FindingSeverity;

/** Source-located syntax, semantic, or expansion diagnostic. */
public record TemplateDiagnostic(
        String code,
        String message,
        FindingSeverity severity,
        int rowNumber,
        int columnNumber,
        String header,
        String directive,
        String rawValue
) {
    public TemplateDiagnostic {
        Objects.requireNonNull(code, "code must not be null");
        Objects.requireNonNull(message, "message must not be null");
        Objects.requireNonNull(severity, "severity must not be null");
    }

    public static TemplateDiagnostic error(String code, String message, int row, int col) {
        return error(code, message, row, col, null, null, null);
    }

    public static TemplateDiagnostic error(String code, String message, int row, int col,
            String header, String directive, String rawValue) {
        return new TemplateDiagnostic(code, message, FindingSeverity.ERROR, row, col, header, directive, rawValue);
    }

    public static TemplateDiagnostic warning(String code, String message, int row, int col,
            String header, String directive, String rawValue) {
        return new TemplateDiagnostic(code, message, FindingSeverity.WARNING, row, col, header, directive, rawValue);
    }

    public Finding toFinding(String source) {
        String location = null;
        if (rowNumber > 0) {
            location = "row " + rowNumber + (columnNumber > 0 ? ", col " + columnNumber : "");
        }
        return new Finding(
                "template." + code,
                source != null ? source : "template",
                severity,
                message,
                null,
                null,
                location,
                "template." + code,
                null,
                Map.of()
        );
    }
}
