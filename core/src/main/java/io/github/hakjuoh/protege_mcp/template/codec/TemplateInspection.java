package io.github.hakjuoh.protege_mcp.template.codec;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;

/** Result of inspecting a template source through a {@link TemplateFormatCodec}. */
public record TemplateInspection(
        boolean valid,
        String formatId,
        String templateDigest,
        List<Map<String, Object>> libraryDigests,
        int rowCount,
        int columnCount,
        List<Map<String, Object>> columns,
        List<Map<String, Object>> templates,
        int entityCount,
        int axiomCount,
        Map<String, Integer> axiomTypeCounts,
        Map<String, String> prefixMap,
        FormatCapabilities capabilities,
        List<TemplateDiagnostic> diagnostics,
        TemplateCompiler.Result compiled
) {
    public TemplateInspection {
        libraryDigests = libraryDigests == null ? List.of() : List.copyOf(libraryDigests);
        columns = columns == null ? List.of() : List.copyOf(columns);
        templates = templates == null ? List.of() : List.copyOf(templates);
        axiomTypeCounts = axiomTypeCounts == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(axiomTypeCounts));
        prefixMap = prefixMap == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(prefixMap));
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
