package io.github.hakjuoh.protege_mcp.template;

import java.util.List;
import java.util.Objects;

/** Individual cell in a template data row. */
public record TemplateCell(
        int rowNumber,
        int columnNumber,
        String rawValue,
        List<String> splitValues,
        TemplateColumn column
) {
    public TemplateCell {
        Objects.requireNonNull(column, "column must not be null");
        splitValues = splitValues == null ? List.of() : List.copyOf(splitValues);
    }

    public boolean isBlank() {
        return rawValue == null || rawValue.trim().isEmpty();
    }
}
