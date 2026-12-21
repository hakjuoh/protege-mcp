package io.github.hakjuoh.protege_mcp.template;

import io.github.hakjuoh.protege_mcp.template.ottr.OttrExpander;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrRdfToOwl;
import io.github.hakjuoh.protege_mcp.template.ottr.StOttrParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles OTTR template documents (both stOTTR text and tabular OTTR sheets) into normalized
 * ontology change operations via the OTTR parser, expander, and RDF-to-OWL converter.
 */
final class OttrTemplateCompiler {

    private OttrTemplateCompiler() {
    }

    static TemplateCompiler.Result compile(
            TemplateDocument document,
            Map<String, String> prefixes,
            int maxOperations,
            List<TemplateDiagnostic> diagnostics) {
        OttrModel.Program program;
        if (document.ottrSource() != null) {
            program = StOttrParser.parse(document.ottrSource(), prefixes, diagnostics);
        } else {
            program = tabularOttrProgram(document, prefixes, diagnostics);
        }
        Map<String, String> effective = new LinkedHashMap<>(prefixes);
        effective.putAll(program.prefixes());
        int instanceCount = program.instances().size();

        List<Map<String, Object>> rawOperations = new ArrayList<>();
        Set<String> minted = new LinkedHashSet<>();
        Map<String, String> declaredTypes = new LinkedHashMap<>();
        if (!TemplateCompilerSupport.hasErrorDiagnostic(diagnostics)) {
            var expanded = OttrExpander.expand(program, List.of(), diagnostics);
            if (expanded.success() && !TemplateCompilerSupport.hasErrorDiagnostic(diagnostics)) {
                var converted = OttrRdfToOwl.convert(expanded.triples(), diagnostics);
                if (converted.success()) {
                    rawOperations.addAll(converted.operations());
                    declaredTypes.putAll(converted.declaredEntityTypes());
                    minted.addAll(converted.declaredEntityTypes().keySet());
                    if (rawOperations.size() > maxOperations) {
                        diagnostics.add(TemplateDiagnostic.error("operation_limit_exceeded",
                                "Compiled operations exceeded maximum limit of " + maxOperations,
                                1, 1));
                    }
                }
            }
        }
        return TemplateCompilerSupport.finalizePlan(
                document, effective, rawOperations, minted, declaredTypes, diagnostics, instanceCount);
    }

    /** Converts tabular OTTR rows (template header, parameter header, data rows) to instances. */
    private static OttrModel.Program tabularOttrProgram(
            TemplateDocument document,
            Map<String, String> prefixes,
            List<TemplateDiagnostic> diagnostics) {
        List<OttrModel.Instance> instances = new ArrayList<>();
        for (TemplateRow row : document.rows()) {
            if (row.cells().isEmpty()) {
                continue;
            }
            String templateText;
            List<String> cellTexts = new ArrayList<>();
            if (document.ottrTemplateName() != null) {
                templateText = document.ottrTemplateName();
                for (TemplateCell cell : row.cells()) {
                    cellTexts.add(cell.rawValue().trim());
                }
            } else {
                templateText = row.cells().get(0).rawValue().trim();
                cellTexts.addAll(row.cells().size() > 1 ? row.cells().get(1).splitValues() : List.of());
            }
            String iri = StOttrParser.resolveTemplateText(
                    templateText, prefixes, diagnostics, row.rowNumber(), 1);
            if (iri == null) {
                continue;
            }
            List<OttrModel.Arg> args = new ArrayList<>();
            boolean ok = true;
            var pos = new OttrModel.Pos(row.rowNumber(), 1);
            for (String cell : cellTexts) {
                String text = cell == null || cell.isBlank() ? "none" : cell.trim();
                var term = StOttrParser.parseTermText(
                        text, prefixes, diagnostics, row.rowNumber(), 1);
                if (term == null) {
                    ok = false;
                    break;
                }
                args.add(new OttrModel.Arg(term, false, pos));
            }
            if (ok) {
                instances.add(new OttrModel.Instance(null, iri, args, pos));
            }
        }
        return new OttrModel.Program(document.inlinePrefixes(), Map.of(), instances);
    }
}
