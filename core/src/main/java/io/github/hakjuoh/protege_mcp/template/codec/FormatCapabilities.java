package io.github.hakjuoh.protege_mcp.template.codec;

import java.util.LinkedHashMap;
import java.util.Map;

/** Declarative capability flags advertised by a {@link TemplateFormatCodec}. */
public record FormatCapabilities(
        boolean multiEntity,
        boolean nestedClassExpressions,
        boolean libraries,
        boolean tabularInstances,
        boolean axiomAnnotations,
        boolean listExpansion,
        boolean emit,
        boolean parseToIr
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("multi_entity", multiEntity);
        m.put("nested_class_expressions", nestedClassExpressions);
        m.put("libraries", libraries);
        m.put("tabular_instances", tabularInstances);
        m.put("axiom_annotations", axiomAnnotations);
        m.put("list_expansion", listExpansion);
        m.put("emit", emit);
        m.put("parse_to_ir", parseToIr);
        return m;
    }
}
