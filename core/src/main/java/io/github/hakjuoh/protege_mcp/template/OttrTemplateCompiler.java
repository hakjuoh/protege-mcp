package io.github.hakjuoh.protege_mcp.template;

import io.github.hakjuoh.protege_mcp.template.codec.OntologyVocabularyContext;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource;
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
        return compile(document, prefixes, maxOperations, List.of(),
                OntologyVocabularyContext.empty(), diagnostics);
    }

    static TemplateCompiler.Result compile(
            TemplateDocument document,
            Map<String, String> prefixes,
            int maxOperations,
            List<TemplateLibrarySource> libraries,
            OntologyVocabularyContext vocabulary,
            List<TemplateDiagnostic> diagnostics) {
        return compile(document, prefixes, maxOperations, libraries, vocabulary, Map.of(), diagnostics);
    }

    static TemplateCompiler.Result compile(
            TemplateDocument document,
            Map<String, String> prefixes,
            int maxOperations,
            List<TemplateLibrarySource> libraries,
            OntologyVocabularyContext vocabulary,
            Map<String, String> bindings,
            List<TemplateDiagnostic> diagnostics) {
        List<OttrModel.Program> parsedLibraries = new ArrayList<>();
        Map<String, String> effective = new LinkedHashMap<>(prefixes);
        for (TemplateLibrarySource lib : libraries) {
            TemplateSource.Decoded decoded = TemplateSource.decode(lib.bytes());
            if (!decoded.validUtf8()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_encoding",
                        "Library '" + lib.name() + "' has invalid UTF-8: " + decoded.errorMessage(), 1, 1));
                continue;
            }
            OttrModel.Program libProg = StOttrParser.parse(
                    TemplateSource.stripLeadingBom(decoded.text()), effective, diagnostics);
            effective.putAll(libProg.prefixes());
            parsedLibraries.add(libProg);
        }

        OttrModel.Program program;
        if (document.ottrSource() != null) {
            program = StOttrParser.parse(document.ottrSource(), effective, diagnostics);
        } else {
            program = tabularOttrProgram(document, effective, diagnostics);
        }
        effective.putAll(program.prefixes());
        if (program.instances().isEmpty() && bindings != null && !bindings.isEmpty()
                && !TemplateCompilerSupport.hasErrorDiagnostic(diagnostics)) {
            program = synthesizeInstanceFromBindings(program, parsedLibraries, effective, bindings, diagnostics);
        }
        int instanceCount = program.instances().size();

        List<Map<String, Object>> rawOperations = new ArrayList<>();
        Set<String> minted = new LinkedHashSet<>();
        Map<String, String> declaredTypes = new LinkedHashMap<>();
        if (!TemplateCompilerSupport.hasErrorDiagnostic(diagnostics)) {
            var expanded = OttrExpander.expand(program, parsedLibraries, diagnostics);
            if (expanded.success() && !TemplateCompilerSupport.hasErrorDiagnostic(diagnostics)) {
                var converted = OttrRdfToOwl.convert(expanded.triples(), vocabulary, diagnostics);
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

    /**
     * When a caller invokes an OTTR definition file directly with {@code bindings}, synthesize a
     * single OTTR instance call for the uniquely matching user-defined template.
     */
    private static OttrModel.Program synthesizeInstanceFromBindings(
            OttrModel.Program program,
            List<OttrModel.Program> libraries,
            Map<String, String> prefixes,
            Map<String, String> bindings,
            List<TemplateDiagnostic> diagnostics) {
        List<OttrModel.Template> candidates = new ArrayList<>();
        for (OttrModel.Template t : program.templates().values()) {
            if (!t.base()) {
                candidates.add(t);
            }
        }
        if (candidates.isEmpty()) {
            for (OttrModel.Program lib : libraries) {
                for (OttrModel.Template t : lib.templates().values()) {
                    if (!t.base()) {
                        candidates.add(t);
                    }
                }
            }
        }
        if (candidates.isEmpty()) {
            diagnostics.add(TemplateDiagnostic.error("ottr_no_template_for_bindings",
                    "Bindings were provided, but no user-defined OTTR template was found in source or libraries.",
                    1, 1));
            return program;
        }
        OttrModel.Template target;
        if (candidates.size() == 1) {
            target = candidates.get(0);
        } else {
            List<OttrModel.Template> matching = new ArrayList<>();
            for (OttrModel.Template t : candidates) {
                boolean allRequiredPresent = true;
                for (OttrModel.Param p : t.params()) {
                    if (!p.optional() && p.defaultValue() == null && lookupBinding(bindings, p.var()) == null) {
                        allRequiredPresent = false;
                        break;
                    }
                }
                if (allRequiredPresent) {
                    matching.add(t);
                }
            }
            if (matching.size() != 1) {
                diagnostics.add(TemplateDiagnostic.error("ambiguous_ottr_template_for_bindings",
                        "Found " + candidates.size() + " OTTR templates and could not uniquely match 'bindings'; "
                                + "provide an explicit stOTTR instance call with 'libraries' instead.",
                        1, 1));
                return program;
            }
            target = matching.get(0);
        }

        OttrModel.Pos pos = new OttrModel.Pos(1, 1);
        List<OttrModel.Arg> args = new ArrayList<>(target.params().size());
        boolean ok = true;
        for (OttrModel.Param p : target.params()) {
            String raw = lookupBinding(bindings, p.var());
            if (raw == null || raw.isBlank()) {
                if (p.optional() || p.defaultValue() != null) {
                    args.add(new OttrModel.Arg(new OttrModel.None(), false, pos));
                } else {
                    diagnostics.add(TemplateDiagnostic.error("missing_ottr_binding",
                            "Missing required binding for OTTR parameter '?" + p.var()
                                    + "' of template <" + target.iri() + ">.",
                            1, 1));
                    ok = false;
                }
                continue;
            }
            String termText = normalizeBindingTerm(raw.trim(), p.type());
            OttrModel.Term term = StOttrParser.parseTermText(termText, prefixes, diagnostics, 1, 1);
            if (term == null) {
                ok = false;
            } else {
                args.add(new OttrModel.Arg(term, false, pos));
            }
        }
        if (!ok) {
            return program;
        }
        OttrModel.Instance synthesized = new OttrModel.Instance(null, target.iri(), args, pos);
        return new OttrModel.Program(program.prefixes(), program.templates(), program.signatures(),
                List.of(synthesized));
    }

    private static String lookupBinding(Map<String, String> bindings, String varName) {
        String v = bindings.get(varName);
        if (v != null) {
            return v;
        }
        return bindings.get("?" + varName);
    }

    private static String normalizeBindingTerm(String trimmed, OttrModel.Type type) {
        if ("none".equals(trimmed) || "ottr:none".equals(trimmed)) {
            return trimmed;
        }
        if (trimmed.startsWith("\"") || trimmed.startsWith("'") || trimmed.startsWith("(")
                || trimmed.startsWith("<")) {
            return trimmed;
        }
        if (type != null && "basic".equals(type.kind())) {
            String iri = type.iri();
            boolean isStringLike = "http://www.w3.org/2001/XMLSchema#string".equals(iri)
                    || "http://www.w3.org/2000/01/rdf-schema#Literal".equals(iri)
                    || "http://www.w3.org/1999/02/22-rdf-syntax-ns#langString".equals(iri);
            if (isStringLike) {
                String escaped = trimmed.replace("\\", "\\\\").replace("\"", "\\\"")
                        .replace("\n", "\\n").replace("\r", "\\r");
                return "\"" + escaped + "\"";
            }
        }
        return trimmed;
    }
}
