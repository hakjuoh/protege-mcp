package io.github.hakjuoh.protege_mcp.template;

import java.util.List;
import java.util.Objects;

/** Complete data row in a tabular template. */
public record TemplateRow(
        int rowNumber,
        List<TemplateCell> cells
) {
    public TemplateRow {
        cells = cells == null ? List.of() : List.copyOf(cells);
    }

    public TemplateCell cellAt(int columnIndex) {
        if (columnIndex >= 0 && columnIndex < cells.size()) {
            return cells.get(columnIndex);
        }
        return null;
    }
}
