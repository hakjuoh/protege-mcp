package io.github.hakjuoh.protege_mcp.template;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Intermediate representation (IR) of a parsed ontology template. */
public record TemplateDocument(
        String sourcePath,
        String rawContent,
        String templateDigest,
        TemplateProfile profile,
        List<TemplateColumn> columns,
        List<TemplateRow> rows,
        Map<String, String> inlinePrefixes,
        List<TemplateDiagnostic> diagnostics,
        String ottrTemplateName,
        String ottrSource
) {
    public TemplateDocument {
        Objects.requireNonNull(profile, "profile must not be null");
        rawContent = "";
        columns = columns == null ? List.of() : List.copyOf(columns);
        rows = rows == null ? List.of() : List.copyOf(rows);
        inlinePrefixes = inlinePrefixes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(inlinePrefixes));
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        ottrTemplateName = ottrTemplateName == null || ottrTemplateName.isBlank()
                ? null : ottrTemplateName;
    }

    public TemplateDocument(String sourcePath, String rawContent, String templateDigest, TemplateProfile profile,
            List<TemplateColumn> columns, List<TemplateRow> rows, Map<String, String> inlinePrefixes,
            List<TemplateDiagnostic> diagnostics, String ottrTemplateName) {
        this(sourcePath, rawContent, templateDigest, profile, columns, rows, inlinePrefixes, diagnostics,
                ottrTemplateName, null);
    }

    public boolean hasErrors() {
        return diagnostics.stream().anyMatch(d -> d.severity() == io.github.hakjuoh.protege_mcp.contracts.FindingSeverity.ERROR);
    }

    public int idColumnIndex() {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).directive().type() == DirectiveType.ID) {
                return i;
            }
        }
        return -1;
    }
}
