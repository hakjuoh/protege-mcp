package io.github.hakjuoh.protege_mcp.template.codec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.contracts.FindingSeverity;
import io.github.hakjuoh.protege_mcp.template.OttrTemplateParser;
import io.github.hakjuoh.protege_mcp.template.TemplateColumn;
import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;
import io.github.hakjuoh.protege_mcp.template.TemplateDocument;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternEntitySlot;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternParam;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrStandardLibrary;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrTemplateEmitter;
import io.github.hakjuoh.protege_mcp.template.ottr.StOttrParser;

/** Bidirectional codec for Reasonable Ontology Templates (OTTR 1.0 stOTTR and tabular instances). */
public final class OttrFormatCodec implements TemplateFormatCodec {

    public static final String ID = "ottr";
    private static final FormatCapabilities CAPABILITIES = new FormatCapabilities(
            true, true, true, true, true, true, true, true);

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Reasonable Ontology Templates (OTTR 1.0)";
    }

    @Override
    public Set<String> aliases() {
        return Set.of("ottr", "ottr-1.0", "stottr");
    }

    @Override
    public Set<String> fileExtensions() {
        return Set.of(".stottr", ".ottr");
    }

    @Override
    public FormatCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public TemplateInspection inspect(TemplateSourceInput input, TemplateContext context) {
        TemplateDocument doc = OttrTemplateParser.parse(input.bytes(), input.sourceLabel());
        TemplateCompiler.Result compiled = compile(input, context, TemplateCompiler.DEFAULT_MAX_OPERATIONS);
        List<Map<String, Object>> cols = new ArrayList<>();
        List<Map<String, Object>> templates = new ArrayList<>();
        if (doc.ottrSource() != null) {
            // Textual stOTTR is not tabular; expose declared template/signature parameter signatures instead.
            templates = extractStOttrTemplateSignatures(doc, input, context, compiled.effectivePrefixes());
        } else {
            // Tabular OTTR (tabOTTR) has table columns and an optional target template header.
            for (TemplateColumn col : doc.columns()) {
                cols.add(Map.of(
                        "index", col.index(),
                        "header", col.header(),
                        "directive", col.rawDirective(),
                        "type", col.directive().type().name()));
            }
            if (doc.ottrTemplateName() != null) {
                templates = extractTabularOttrTemplateSignature(doc, compiled.effectivePrefixes());
            }
        }
        List<Map<String, Object>> libDigests = new ArrayList<>();
        for (TemplateLibrarySource lib : input.libraries()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", lib.name());
            m.put("digest", lib.digest());
            libDigests.add(m);
        }
        return new TemplateInspection(
                !doc.hasErrors() && compiled.success(),
                ID,
                doc.templateDigest(),
                libDigests,
                compiled.rowCount(),
                cols.size(),
                cols,
                templates,
                compiled.generatedEntityCount(),
                compiled.generatedAxiomCount(),
                compiled.axiomTypeCounts(),
                compiled.effectivePrefixes(),
                CAPABILITIES,
                compiled.diagnostics(),
                compiled);
    }

    @Override
    public TemplateCompiler.Result compile(TemplateSourceInput input, TemplateContext context, int maxOperations) {
        TemplateDocument doc = OttrTemplateParser.parse(input.bytes(), input.sourceLabel());
        return TemplateCompiler.compile(doc, context.prefixes(), maxOperations,
                input.libraries(), context.vocabulary(), input.bindings());
    }

    @Override
    public TemplateEmission emit(PatternBundle bundle, TemplateContext context, EmitOptions options) {
        return OttrTemplateEmitter.emit(bundle, context, options);
    }

    @Override
    public Optional<PatternBundle> toPatternBundle(
            TemplateSourceInput input,
            TemplateContext context,
            List<TemplateDiagnostic> diagnostics) {
        TemplateDocument doc = OttrTemplateParser.parse(input.bytes(), input.sourceLabel());
        diagnostics.addAll(doc.diagnostics());
        if (doc.hasErrors()) {
            return Optional.empty();
        }
        Map<String, String> merged = new LinkedHashMap<>(context.prefixes());
        merged.putAll(OttrStandardLibrary.standardPrefixes());
        merged.putAll(doc.inlinePrefixes());

        List<OttrModel.Template> userTemplates = new ArrayList<>();
        for (TemplateLibrarySource lib : input.libraries()) {
            OttrModel.Program libProg = StOttrParser.parse(
                    new String(lib.bytes(), java.nio.charset.StandardCharsets.UTF_8), merged, diagnostics);
            merged.putAll(libProg.prefixes());
            userTemplates.addAll(libProg.templates().values());
        }
        OttrModel.Program prog = doc.ottrSource() != null
                ? StOttrParser.parse(doc.ottrSource(), merged, diagnostics)
                : new OttrModel.Program(merged, Map.of(), List.of());
        merged.putAll(prog.prefixes());
        userTemplates.addAll(prog.templates().values());

        if (diagnostics.stream().anyMatch(d -> d.severity() == FindingSeverity.ERROR)) {
            return Optional.empty();
        }
        if (userTemplates.size() != 1) {
            diagnostics.add(TemplateDiagnostic.error("ottr_to_ir_requires_single_template",
                    "Cross-format conversion from OTTR requires exactly 1 user template definition (found "
                            + userTemplates.size() + ").", 1, 1));
            return Optional.empty();
        }
        OttrModel.Template tpl = userTemplates.get(0);
        List<PatternParam> params = new ArrayList<>();
        for (OttrModel.Param p : tpl.params()) {
            String type = p.type() == null ? "rdfs:Resource" : renderType(p.type());
            boolean multi = p.type() != null && ("List".equals(p.type().kind()) || "NEList".equals(p.type().kind()));
            if (multi && p.type().inner() != null) {
                type = renderType(p.type().inner());
            }
            params.add(new PatternParam(p.var(), type, !p.optional(), p.nonBlank(), multi,
                    p.defaultValue() instanceof OttrModel.Const c ? renderNodeConst(c.node()) : null));
        }

        List<PatternEntitySlot> entities = new ArrayList<>();
        List<Map<String, Object>> axioms = new ArrayList<>();
        Map<String, String> roleByVar = new LinkedHashMap<>();

        for (OttrModel.Instance call : tpl.body()) {
            if (call.modifier() != null && !"cross".equals(call.modifier())) {
                diagnostics.add(TemplateDiagnostic.error("unsupported_ottr_to_ir",
                        "Expansion mode '" + call.modifier() + "' cannot be converted losslessly to Pattern IR.",
                        call.pos().line(), call.pos().col()));
                return Optional.empty();
            }
            if (!convertBodyCall(call, entities, axioms, roleByVar, diagnostics)) {
                return Optional.empty();
            }
        }

        List<Map<String, Object>> instances = new ArrayList<>();
        for (OttrModel.Instance inst : prog.instances()) {
            if (!inst.templateIri().equals(tpl.iri()) || inst.args().size() != tpl.params().size()) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 0; i < tpl.params().size(); i++) {
                OttrModel.Term term = inst.args().get(i).term();
                if (term instanceof OttrModel.None) {
                    continue;
                }
                if (term instanceof OttrModel.Const c) {
                    row.put(tpl.params().get(i).var(), renderNodeConst(c.node()));
                } else if (term instanceof OttrModel.ListTerm lt) {
                    List<String> items = new ArrayList<>();
                    for (OttrModel.Arg a : lt.items()) {
                        if (a.term() instanceof OttrModel.Const c) {
                            items.add(renderNodeConst(c.node()));
                        }
                    }
                    row.put(tpl.params().get(i).var(), items);
                }
            }
            instances.add(row);
        }

        String id = tpl.iri().contains("#") ? tpl.iri().substring(tpl.iri().lastIndexOf('#') + 1)
                : tpl.iri().substring(tpl.iri().lastIndexOf('/') + 1);
        return Optional.of(new PatternBundle(id, null, prog.prefixes(), params, entities, axioms,
                List.of(), instances));
    }

    private static boolean convertBodyCall(
            OttrModel.Instance call,
            List<PatternEntitySlot> entities,
            List<Map<String, Object>> axioms,
            Map<String, String> roleByVar,
            List<TemplateDiagnostic> diagnostics) {
        String iri = call.templateIri();
        if (iri.equals(OttrStandardLibrary.O_OWL_DEC_NS + "Class")
                || iri.equals(OttrStandardLibrary.O_OWL_DEC_NS + "ObjectProperty")
                || iri.equals(OttrStandardLibrary.O_OWL_DEC_NS + "DataProperty")
                || iri.equals(OttrStandardLibrary.O_OWL_DEC_NS + "AnnotationProperty")
                || iri.equals(OttrStandardLibrary.O_OWL_DEC_NS + "NamedIndividual")) {
            String entityType = switch (iri.substring(iri.lastIndexOf('/') + 1)) {
                case "Class" -> "class";
                case "ObjectProperty" -> "object_property";
                case "DataProperty" -> "data_property";
                case "AnnotationProperty" -> "annotation_property";
                case "NamedIndividual" -> "individual";
                default -> "class";
            };
            String ref = renderTermAsPlaceholder(call.args().get(0).term());
            String role = roleNameFor(ref, entities.size() + 1);
            entities.add(new PatternEntitySlot(role, entityType, ref, null, null, null, true, List.of()));
            roleByVar.put(ref, "{{@" + role + "}}");
            return true;
        }
        if (iri.equals(OttrStandardLibrary.O_OWL_AX_NS + "SubClassOf")
                || iri.equals(OttrStandardLibrary.O_RDFS_NS + "SubClassOf")) {
            axioms.add(Map.of("axiom_type", "subclass_of",
                    "sub", replaceRole(renderTermAsPlaceholder(call.args().get(0).term()), roleByVar),
                    "super", replaceRole(renderTermAsPlaceholder(call.args().get(1).term()), roleByVar)));
            return true;
        }
        if (iri.equals(OttrStandardLibrary.O_OWL_AX_NS + "SubObjectSomeValuesFrom")) {
            String sub = replaceRole(renderTermAsPlaceholder(call.args().get(0).term()), roleByVar);
            String prop = renderTermAsPlaceholder(call.args().get(1).term());
            String filler = replaceRole(renderTermAsPlaceholder(call.args().get(2).term()), roleByVar);
            axioms.add(Map.of("axiom_type", "subclass_of", "sub", sub, "super", prop + " some " + filler));
            return true;
        }
        if (iri.equals(OttrStandardLibrary.O_RDFS_NS + "Label")
                || iri.equals(OttrStandardLibrary.O_RDFS_01_NS + "Label")) {
            String sub = replaceRole(renderTermAsPlaceholder(call.args().get(0).term()), roleByVar);
            String val = renderTermAsPlaceholder(call.args().get(1).term());
            axioms.add(Map.of("axiom_type", "annotation_assertion", "subject", sub,
                    "property", "http://www.w3.org/2000/01/rdf-schema#label", "value", val));
            return true;
        }
        if (iri.equals(OttrStandardLibrary.OTTR_NS + "Triple") && call.args().size() == 3) {
            String s = renderTermAsPlaceholder(call.args().get(0).term());
            String p = renderTermAsPlaceholder(call.args().get(1).term());
            String o = renderTermAsPlaceholder(call.args().get(2).term());
            if ("http://www.w3.org/1999/02/22-rdf-syntax-ns#type".equals(p)
                    && "http://www.w3.org/2002/07/owl#Class".equals(o)) {
                String role = roleNameFor(s, entities.size() + 1);
                entities.add(new PatternEntitySlot(role, "class", s, null, null, null, true, List.of()));
                roleByVar.put(s, "{{@" + role + "}}");
                return true;
            }
            if ("http://www.w3.org/2000/01/rdf-schema#subClassOf".equals(p)) {
                axioms.add(Map.of("axiom_type", "subclass_of",
                        "sub", replaceRole(s, roleByVar), "super", replaceRole(o, roleByVar)));
                return true;
            }
            axioms.add(Map.of("axiom_type", "annotation_assertion",
                    "subject", replaceRole(s, roleByVar), "property", p, "value", o));
            return true;
        }
        diagnostics.add(TemplateDiagnostic.error("unsupported_ottr_to_ir",
                "Template body call <" + iri + "> cannot be converted losslessly to Pattern IR.",
                call.pos().line(), call.pos().col()));
        return false;
    }

    private static String replaceRole(String ref, Map<String, String> roleByVar) {
        return roleByVar.getOrDefault(ref, ref);
    }

    private static String roleNameFor(String placeholder, int idx) {
        if (placeholder.startsWith("{{") && placeholder.endsWith("}}")) {
            return placeholder.substring(2, placeholder.length() - 2).trim();
        }
        return "slot_" + idx;
    }

    private static String renderTermAsPlaceholder(OttrModel.Term term) {
        if (term instanceof OttrModel.Var v) {
            return "{{" + v.name() + "}}";
        }
        if (term instanceof OttrModel.Const c) {
            return renderNodeConst(c.node());
        }
        return "";
    }

    private static String renderNodeConst(org.apache.jena.graph.Node n) {
        if (n.isURI()) return n.getURI();
        if (n.isLiteral()) return n.getLiteralLexicalForm();
        return n.toString();
    }

    private static List<Map<String, Object>> extractStOttrTemplateSignatures(
            TemplateDocument doc,
            TemplateSourceInput input,
            TemplateContext context,
            Map<String, String> effectivePrefixes) {
        List<TemplateDiagnostic> scratch = new ArrayList<>();
        Map<String, String> merged = new LinkedHashMap<>(context.prefixes());
        merged.putAll(OttrStandardLibrary.standardPrefixes());
        if (effectivePrefixes != null) {
            merged.putAll(effectivePrefixes);
        }
        merged.putAll(doc.inlinePrefixes());

        Map<String, OttrModel.Template> libraryTemplates = new LinkedHashMap<>();
        for (TemplateLibrarySource lib : input.libraries()) {
            OttrModel.Program libProg = StOttrParser.parse(
                    new String(lib.bytes(), java.nio.charset.StandardCharsets.UTF_8), merged, scratch);
            merged.putAll(libProg.prefixes());
            libraryTemplates.putAll(libProg.templates());
        }
        OttrModel.Program prog = StOttrParser.parse(doc.ottrSource(), merged, scratch);
        merged.putAll(prog.prefixes());

        Map<String, Integer> instanceCounts = new LinkedHashMap<>();
        for (OttrModel.Instance inst : prog.instances()) {
            instanceCounts.merge(inst.templateIri(), 1, Integer::sum);
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (OttrModel.Template tpl : prog.templates().values()) {
            out.add(renderOttrSignature(tpl, tpl.base() ? "base" : "template",
                    merged, instanceCounts.getOrDefault(tpl.iri(), 0)));
        }
        for (OttrModel.Template sig : prog.signatures().values()) {
            if (!prog.templates().containsKey(sig.iri())) {
                out.add(renderOttrSignature(sig, "signature",
                        merged, instanceCounts.getOrDefault(sig.iri(), 0)));
            }
        }
        if (out.isEmpty()) {
            for (OttrModel.Template tpl : libraryTemplates.values()) {
                out.add(renderOttrSignature(tpl, tpl.base() ? "base" : "template",
                        merged, instanceCounts.getOrDefault(tpl.iri(), 0)));
            }
        }
        return out;
    }

    private static List<Map<String, Object>> extractTabularOttrTemplateSignature(
            TemplateDocument doc,
            Map<String, String> effectivePrefixes) {
        List<Map<String, Object>> params = new ArrayList<>();
        for (TemplateColumn col : doc.columns()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("name", col.header());
            pm.put("type", "rdfs:Resource");
            pm.put("required", true);
            pm.put("optional", false);
            pm.put("non_blank", false);
            pm.put("multi_valued", false);
            params.add(pm);
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        String name = doc.ottrTemplateName();
        entry.put("name", name);
        String expanded = expandCurie(name, effectivePrefixes);
        if (expanded != null) {
            entry.put("iri", expanded);
        }
        entry.put("kind", "template");
        entry.put("parameter_count", params.size());
        entry.put("parameters", params);
        entry.put("instance_count", doc.rows().size());
        return List.of(entry);
    }

    private static Map<String, Object> renderOttrSignature(
            OttrModel.Template tpl,
            String kind,
            Map<String, String> prefixes,
            int instanceCount) {
        List<Map<String, Object>> params = new ArrayList<>();
        for (OttrModel.Param p : tpl.params()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("name", p.var());
            pm.put("type", p.type() == null ? "rdfs:Resource" : renderCompactType(p.type(), prefixes));
            pm.put("required", !p.optional());
            pm.put("optional", p.optional());
            pm.put("non_blank", p.nonBlank());
            boolean multi = p.type() != null
                    && ("List".equals(p.type().kind()) || "NEList".equals(p.type().kind()));
            pm.put("multi_valued", multi);
            if (p.defaultValue() instanceof OttrModel.Const c) {
                pm.put("default", renderDefaultConst(c.node(), prefixes));
            }
            params.add(pm);
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", compactIri(tpl.iri(), prefixes));
        entry.put("iri", tpl.iri());
        entry.put("kind", kind);
        entry.put("parameter_count", params.size());
        entry.put("parameters", params);
        entry.put("instance_count", instanceCount);
        return entry;
    }

    private static String renderCompactType(OttrModel.Type type, Map<String, String> prefixes) {
        if ("basic".equals(type.kind())) {
            return compactIri(type.iri(), prefixes);
        }
        return type.kind() + "<" + renderCompactType(type.inner(), prefixes) + ">";
    }

    private static String renderDefaultConst(org.apache.jena.graph.Node n, Map<String, String> prefixes) {
        if (n.isURI()) {
            return compactIri(n.getURI(), prefixes);
        }
        if (n.isLiteral()) {
            String lang = n.getLiteralLanguage();
            if (lang != null && !lang.isEmpty()) {
                return "\"" + n.getLiteralLexicalForm() + "\"@" + lang;
            }
            return n.getLiteralLexicalForm();
        }
        return n.toString();
    }

    private static String compactIri(String iri, Map<String, String> prefixes) {
        if (iri == null || prefixes == null) {
            return iri;
        }
        String bestPrefix = null;
        int bestLen = -1;
        for (Map.Entry<String, String> e : prefixes.entrySet()) {
            String ns = e.getValue();
            if (ns != null && !ns.isEmpty() && iri.startsWith(ns) && ns.length() > bestLen
                    && iri.length() > ns.length()) {
                bestPrefix = e.getKey();
                bestLen = ns.length();
            }
        }
        if (bestPrefix == null) {
            return iri;
        }
        return bestPrefix + ":" + iri.substring(bestLen);
    }

    private static String expandCurie(String curie, Map<String, String> prefixes) {
        if (curie == null || prefixes == null) {
            return null;
        }
        if (curie.startsWith("http://") || curie.startsWith("https://") || curie.startsWith("urn:")) {
            return curie;
        }
        int colon = curie.indexOf(':');
        if (colon < 0) {
            return null;
        }
        String ns = prefixes.get(curie.substring(0, colon));
        return ns == null ? null : ns + curie.substring(colon + 1);
    }

    private static String renderType(OttrModel.Type type) {
        if ("basic".equals(type.kind())) return type.iri();
        return type.kind() + "<" + renderType(type.inner()) + ">";
    }
}
