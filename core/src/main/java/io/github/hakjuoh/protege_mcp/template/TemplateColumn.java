package io.github.hakjuoh.protege_mcp.template;

import java.util.Objects;

/** Declared column in a tabular template. */
public record TemplateColumn(
        int index,
        String header,
        String rawDirective,
        TemplateDirective directive
) {
    public TemplateColumn {
        Objects.requireNonNull(header, "header must not be null");
        Objects.requireNonNull(directive, "directive must not be null");
    }
}
