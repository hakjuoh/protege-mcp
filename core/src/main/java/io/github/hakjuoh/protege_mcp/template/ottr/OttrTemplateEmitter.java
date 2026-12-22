package io.github.hakjuoh.protege_mcp.template.ottr;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.hakjuoh.protege_mcp.core.owl.PrefixExpansion;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;
import io.github.hakjuoh.protege_mcp.template.codec.EmitOptions;
import io.github.hakjuoh.protege_mcp.template.codec.OttrFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateContext;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateEmission;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternAnnotation;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternEntitySlot;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternParam;

/**
 * Deterministic serializer from canonical {@link PatternBundle} to strict Lutra-compatible stOTTR
 * template definitions and optional stOTTR or tabular OTTR instance files.
 */
public final class OttrTemplateEmitter {

    private static final Pattern SINGLE_PLACEHOLDER = Pattern.compile("^\\{\\{\\s*([^}]+?)\\s*\\}\\}$");
    private static final Pattern ANY_PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^}]+?)\\s*\\}\\}");
    private static final Pattern RESTRICTION_PATTERN = Pattern.compile(
            "^(.+?)\\s+(some|only|value|min\\s+\\d+|max\\s+\\d+|exactly\\s+\\d+)\\s+(.+)$",
            Pattern.CASE_INSENSITIVE);

    private OttrTemplateEmitter() {
    }

    private record EmittedParam(
            String varName,
            String ottrType,
            boolean required,
            boolean nonBlank,
            boolean multiValued,
            String defaultValue,
            String sourceParamName,
            PatternEntitySlot synthesizedFromSlot,
            String lang,
            String datatype) {
    }

    public static TemplateEmission emit(PatternBundle bundle, TemplateContext context, EmitOptions options) {
        EmitOptions opts = options == null ? EmitOptions.defaults() : options;
        boolean useStdLib = EmitOptions.OTTR_STANDARD_LIBRARY.equals(opts.ottrLibraryMode());

        Map<String, String> prefixes = buildPrefixes(bundle, context, useStdLib);
        String defaultNs = context != null ? context.vocabulary().defaultNamespace()
                : "https://example.org/templates#";
        String tplName = resolveTemplateName(bundle.id(), prefixes, defaultNs);

        List<TemplateDiagnostic> diagnostics = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();

        // Determine parameters and slot-to-term mapping.
        Map<String, PatternParam> declaredParams = new LinkedHashMap<>();
        for (PatternParam p : bundle.parameters()) {
            declaredParams.put(p.name(), p);
        }

        // Collect literal language tags and datatypes bound to parameters so OTTR preserves @lang / ^^dt.
        Map<String, String> paramLangs = new LinkedHashMap<>();
        Map<String, String> paramDatatypes = new LinkedHashMap<>();
        collectParamLiteralQualifiers(bundle, declaredParams, paramLangs, paramDatatypes);

        List<EmittedParam> emittedParams = new ArrayList<>();
        Set<String> emittedVarNames = new LinkedHashSet<>();
        Map<String, String> slotTermByRole = new LinkedHashMap<>();
        Set<String> multiValuedVars = new LinkedHashSet<>();

        for (PatternParam p : bundle.parameters()) {
            String var = sanitizeVar(p.name());
            emittedVarNames.add(var);
            if (p.multiValued()) {
                multiValuedVars.add(var);
            }
            String lang = paramLangs.get(p.name());
            String dt = paramDatatypes.get(p.name());
            String rawType = p.type();
            if (lang != null && !lang.isBlank()
                    && (rawType == null || rawType.isBlank()
                            || "string".equalsIgnoreCase(rawType)
                            || "xsd:string".equalsIgnoreCase(rawType))) {
                // rdf:langString is a subtype of rdfs:Literal (not xsd:string) in OTTR/Lutra.
                rawType = "rdfs:Literal";
            }
            emittedParams.add(new EmittedParam(
                    var, toOttrType(rawType, p.multiValued()), p.required(), p.nonBlank(),
                    p.multiValued(), p.defaultValue(), p.name(), null, lang, dt));
        }

        for (PatternEntitySlot slot : bundle.entities()) {
            String directParam = extractSingleParam(slot.iri());
            if (directParam != null && declaredParams.containsKey(directParam)) {
                slotTermByRole.put(slot.role(), "?" + sanitizeVar(directParam));
            } else if (slot.iri() != null && !ANY_PLACEHOLDER.matcher(slot.iri()).find()) {
                slotTermByRole.put(slot.role(), formatIriOrCurie(slot.iri(), prefixes));
            } else {
                // Slot mints an IRI from local_name/label or composite template; expose an explicit typed IRI param.
                String synthVar = uniqueVar(sanitizeVar(slot.role()), emittedVarNames);
                emittedVarNames.add(synthVar);
                emittedParams.add(new EmittedParam(
                        synthVar, entityTypeToOttrType(slot.entityType()), true, true, false,
                        null, null, slot, null, null));
                slotTermByRole.put(slot.role(), "?" + synthVar);
            }
        }

        List<String> bodyCalls = new ArrayList<>();
        int[] blankCounter = {0};

        // 1. Entity declarations, labels, annotations
        for (PatternEntitySlot slot : bundle.entities()) {
            String subjTerm = slotTermByRole.get(slot.role());
            emitEntityDeclaration(subjTerm, slot.entityType(), useStdLib, bodyCalls);
            if (slot.label() != null) {
                emitLabelOrAnnotation(subjTerm, "rdfs:label", slot.label(), null,
                        slot.labelLang(), null, useStdLib, true,
                        declaredParams, slotTermByRole, multiValuedVars, prefixes, bodyCalls,
                        unsupported, diagnostics);
            }
            for (PatternAnnotation ann : slot.annotations()) {
                emitLabelOrAnnotation(subjTerm, formatIriOrCurie(ann.property(), prefixes),
                        ann.value(), ann.valueIri(), ann.lang(), ann.datatype(),
                        useStdLib, false, declaredParams, slotTermByRole, multiValuedVars, prefixes,
                        bodyCalls, unsupported, diagnostics);
            }
        }

        // 2. Axioms
        for (Map<String, Object> ax : bundle.axioms()) {
            emitAxiom(ax, useStdLib, declaredParams, slotTermByRole, multiValuedVars, prefixes,
                    blankCounter, bodyCalls, unsupported, diagnostics);
        }

        // 3. Disjoint groups
        for (List<String> group : bundle.disjointGroups()) {
            List<String> terms = new ArrayList<>();
            for (String item : group) {
                terms.add(resolveValueTerm(item, declaredParams, slotTermByRole, prefixes, false));
            }
            if (terms.size() >= 2) {
                String listExpr = "(" + String.join(", ", terms) + ")";
                if (useStdLib) {
                    bodyCalls.add("ax:DisjointClasses(" + listExpr + ")");
                } else {
                    String b = "_:dj" + (++blankCounter[0]);
                    bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:AllDisjointClasses)");
                    bodyCalls.add("ottr:Triple(" + b + ", owl:members, " + listExpr + ")");
                }
            }
        }

        if (!unsupported.isEmpty() || diagnostics.stream()
                .anyMatch(d -> d.severity() == io.github.hakjuoh.protege_mcp.contracts.FindingSeverity.ERROR)) {
            return TemplateEmission.failure(OttrFormatCodec.ID, unsupported, diagnostics);
        }

        StringBuilder defBody = new StringBuilder();
        defBody.append(tplName).append("[\n");
        for (int i = 0; i < emittedParams.size(); i++) {
            EmittedParam ep = emittedParams.get(i);
            defBody.append("    ");
            if (!ep.required()) defBody.append("? ");
            if (ep.nonBlank()) defBody.append("! ");
            defBody.append(ep.ottrType()).append(" ?").append(ep.varName());
            if (ep.defaultValue() != null) {
                defBody.append(" = ").append(formatLiteralOrIriConst(
                        ep.defaultValue(), ep.ottrType(), ep.lang(), ep.datatype(), prefixes));
            }
            if (i + 1 < emittedParams.size()) {
                defBody.append(",");
            }
            defBody.append("\n");
        }
        defBody.append("] :: {\n");
        for (int i = 0; i < bodyCalls.size(); i++) {
            defBody.append("    ").append(bodyCalls.get(i));
            if (i + 1 < bodyCalls.size()) {
                defBody.append(",");
            }
            defBody.append("\n");
        }
        defBody.append("} .\n");

        String instancesText = null;
        if (!bundle.instances().isEmpty()) {
            if (EmitOptions.INSTANCES_TABULAR.equals(opts.instanceFormat())) {
                instancesText = emitTabularInstances(tplName, emittedParams, bundle.instances(),
                        prefixes, context.vocabulary().defaultNamespace());
            } else {
                String instCalls = emitStOttrInstances(tplName, emittedParams, bundle.instances(),
                        prefixes, context.vocabulary().defaultNamespace());
                if (opts.splitInstances()) {
                    StringBuilder instSb = new StringBuilder();
                    appendUsedPrefixes(instSb, prefixes, instCalls);
                    instSb.append(instCalls);
                    instancesText = instSb.toString();
                } else {
                    defBody.append("\n").append(instCalls);
                }
            }
        }

        StringBuilder defSb = new StringBuilder();
        appendUsedPrefixes(defSb, prefixes, defBody.toString());
        defSb.append(defBody);

        return new TemplateEmission(true, OttrFormatCodec.ID, defSb.toString(), instancesText,
                null, null, List.of(), diagnostics);
    }

    private static void emitEntityDeclaration(String subjTerm, String entityType, boolean useStdLib,
            List<String> bodyCalls) {
        String owlType = switch (entityType) {
            case "class" -> "owl:Class";
            case "object_property" -> "owl:ObjectProperty";
            case "data_property" -> "owl:DatatypeProperty";
            case "annotation_property" -> "owl:AnnotationProperty";
            case "individual" -> "owl:NamedIndividual";
            case "datatype" -> "rdfs:Datatype";
            default -> "owl:Class";
        };
        if (useStdLib) {
            bodyCalls.add("o-rdf:Type(" + subjTerm + ", " + owlType + ")");
        } else {
            bodyCalls.add("ottr:Triple(" + subjTerm + ", rdf:type, " + owlType + ")");
        }
    }

    private static void emitLabelOrAnnotation(
            String subjTerm,
            String propTerm,
            String value,
            String valueIri,
            String lang,
            String datatype,
            boolean useStdLib,
            boolean isLabel,
            Map<String, PatternParam> declaredParams,
            Map<String, String> slotTermByRole,
            Set<String> multiValuedVars,
            Map<String, String> prefixes,
            List<String> bodyCalls,
            List<String> unsupported,
            List<TemplateDiagnostic> diagnostics) {
        String raw = valueIri != null ? valueIri : value;
        boolean expectLiteral = valueIri == null;
        if (raw == null) return;

        String singleParam = extractSingleParam(raw);
        if (singleParam != null && declaredParams.containsKey(singleParam)) {
            String var = sanitizeVar(singleParam);
            boolean multi = multiValuedVars.contains(var);
            String valArg = multi ? "++?" + var : "?" + var;
            String prefix = multi ? "cross | " : "";
            if (isLabel && useStdLib && !multi) {
                bodyCalls.add("o-rdfs:Label(" + subjTerm + ", " + valArg + ")");
            } else {
                bodyCalls.add(prefix + "ottr:Triple(" + subjTerm + ", " + propTerm + ", " + valArg + ")");
            }
            return;
        }
        if (ANY_PLACEHOLDER.matcher(raw).find()) {
            unsupported.add("interpolated_annotation_template:" + raw);
            diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                    "OTTR cannot concatenate string fragments around placeholders in '" + raw
                            + "'; bind the full value to a single parameter.", 1, 1));
            return;
        }
        String objTerm;
        if (expectLiteral) {
            objTerm = quoteLiteral(raw, lang, datatype, prefixes);
        } else {
            objTerm = formatIriOrCurie(raw, prefixes);
        }
        if (isLabel && useStdLib) {
            bodyCalls.add("o-rdfs:Label(" + subjTerm + ", " + objTerm + ")");
        } else {
            bodyCalls.add("ottr:Triple(" + subjTerm + ", " + propTerm + ", " + objTerm + ")");
        }
    }

    @SuppressWarnings("unchecked")
    private static void emitAxiom(
            Map<String, Object> ax,
            boolean useStdLib,
            Map<String, PatternParam> declaredParams,
            Map<String, String> slotTermByRole,
            Set<String> multiValuedVars,
            Map<String, String> prefixes,
            int[] blankCounter,
            List<String> bodyCalls,
            List<String> unsupported,
            List<TemplateDiagnostic> diagnostics) {
        String type = String.valueOf(ax.getOrDefault("axiom_type", "")).trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> axAnns = ax.get("annotations") instanceof List<?> l
                ? (List<Map<String, Object>>) (List<?>) l : List.of();

        switch (type) {
            case "subclass_of" -> {
                String sub = resolveValueTerm(str(ax.get("sub")), declaredParams, slotTermByRole, prefixes, false);
                String supRaw = str(ax.get("super"));
                String supTerm = emitClassExpression(supRaw, useStdLib, declaredParams, slotTermByRole,
                        multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                if (supTerm == null) return;
                emitSimpleTripleOrCall(sub, "rdfs:subClassOf", supTerm,
                        useStdLib && axAnns.isEmpty() ? "ax:SubClassOf" : null,
                        multiValuedVars, axAnns, declaredParams, slotTermByRole, prefixes,
                        blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "equivalent_classes" -> {
                List<String> clsList = strList(ax.get("classes"));
                if (clsList.size() != 2) {
                    unsupported.add("nary_equivalent_classes");
                    diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                            "OTTR emitter requires binary equivalent_classes.", 1, 1));
                    return;
                }
                String lhs = emitClassExpression(clsList.get(0), useStdLib, declaredParams, slotTermByRole,
                        multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                String rhs = emitClassExpression(clsList.get(1), useStdLib, declaredParams, slotTermByRole,
                        multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                if (lhs == null || rhs == null) return;
                emitSimpleTripleOrCall(lhs, "owl:equivalentClass", rhs,
                        useStdLib && axAnns.isEmpty() ? "ax:EquivalentClass" : null,
                        multiValuedVars, axAnns, declaredParams, slotTermByRole, prefixes,
                        blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "disjoint_classes" -> {
                List<String> clsList = strList(ax.get("classes"));
                List<String> terms = new ArrayList<>();
                for (String c : clsList) {
                    String t = emitClassExpression(c, useStdLib, declaredParams, slotTermByRole,
                            multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                    if (t == null) return;
                    terms.add(t);
                }
                if (terms.size() == 2 && axAnns.isEmpty()) {
                    bodyCalls.add("ottr:Triple(" + terms.get(0) + ", owl:disjointWith, " + terms.get(1) + ")");
                } else {
                    String listExpr = "(" + String.join(", ", terms) + ")";
                    if (useStdLib) {
                        bodyCalls.add("ax:DisjointClasses(" + listExpr + ")");
                    } else {
                        String b = "_:dj" + (++blankCounter[0]);
                        bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:AllDisjointClasses)");
                        bodyCalls.add("ottr:Triple(" + b + ", owl:members, " + listExpr + ")");
                    }
                }
            }
            case "disjoint_union" -> {
                String cls = resolveValueTerm(str(ax.get("class")), declaredParams, slotTermByRole, prefixes, false);
                List<String> terms = new ArrayList<>();
                for (String c : strList(ax.get("classes"))) {
                    String t = emitClassExpression(c, useStdLib, declaredParams, slotTermByRole,
                            multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                    if (t == null) return;
                    terms.add(t);
                }
                String listExpr = "(" + String.join(", ", terms) + ")";
                bodyCalls.add("ottr:Triple(" + cls + ", owl:disjointUnionOf, " + listExpr + ")");
            }
            case "class_assertion" -> {
                String ind = resolveValueTerm(str(ax.get("individual")), declaredParams, slotTermByRole, prefixes, false);
                String cls = emitClassExpression(str(ax.get("class")), useStdLib, declaredParams, slotTermByRole,
                        multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                if (cls == null) return;
                emitSimpleTripleOrCall(ind, "rdf:type", cls,
                        useStdLib && axAnns.isEmpty() ? "o-rdf:Type" : null,
                        multiValuedVars, axAnns, declaredParams, slotTermByRole, prefixes,
                        blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "object_property_assertion" -> {
                String subj = resolveValueTerm(str(ax.get("subject")), declaredParams, slotTermByRole, prefixes, false);
                String prop = resolveValueTerm(str(ax.get("property")), declaredParams, slotTermByRole, prefixes, false);
                String obj = resolveValueTerm(str(ax.get("object")), declaredParams, slotTermByRole, prefixes, false);
                emitSimpleTripleOrCall(subj, prop, obj, null, multiValuedVars, axAnns,
                        declaredParams, slotTermByRole, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "data_property_assertion" -> {
                String subj = resolveValueTerm(str(ax.get("subject")), declaredParams, slotTermByRole, prefixes, false);
                String prop = resolveValueTerm(str(ax.get("property")), declaredParams, slotTermByRole, prefixes, false);
                String val = resolveLiteralField(ax, declaredParams, slotTermByRole, prefixes);
                emitSimpleTripleOrCall(subj, prop, val, null, multiValuedVars, axAnns,
                        declaredParams, slotTermByRole, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "annotation_assertion" -> {
                String subj = resolveValueTerm(str(ax.get("subject")), declaredParams, slotTermByRole, prefixes, false);
                String prop = resolveValueTerm(str(ax.get("property")), declaredParams, slotTermByRole, prefixes, false);
                String val = ax.get("value_iri") != null
                        ? resolveValueTerm(str(ax.get("value_iri")), declaredParams, slotTermByRole, prefixes, false)
                        : resolveLiteralField(ax, declaredParams, slotTermByRole, prefixes);
                emitSimpleTripleOrCall(subj, prop, val, null, multiValuedVars, axAnns,
                        declaredParams, slotTermByRole, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "sub_object_property_of", "sub_data_property_of", "sub_annotation_property_of" -> {
                String p = resolveValueTerm(str(ax.get("property")), declaredParams, slotTermByRole, prefixes, false);
                String sup = resolveValueTerm(str(ax.get("super_property")), declaredParams, slotTermByRole, prefixes, false);
                emitSimpleTripleOrCall(p, "rdfs:subPropertyOf", sup, null, multiValuedVars, axAnns,
                        declaredParams, slotTermByRole, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "sub_property_chain_of" -> {
                String sup = resolveValueTerm(str(ax.get("super_property")), declaredParams, slotTermByRole, prefixes, false);
                List<String> links = new ArrayList<>();
                for (String c : strList(ax.get("chain"))) {
                    links.add(resolveValueTerm(c, declaredParams, slotTermByRole, prefixes, false));
                }
                String listExpr = "(" + String.join(", ", links) + ")";
                bodyCalls.add(useStdLib ? "ax:SubObjectPropertyOfChain(" + sup + ", " + listExpr + ")"
                        : "ottr:Triple(" + sup + ", owl:propertyChainAxiom, " + listExpr + ")");
            }
            case "inverse_object_properties" -> {
                String p = resolveValueTerm(str(ax.get("property")), declaredParams, slotTermByRole, prefixes, false);
                String inv = resolveValueTerm(str(ax.get("inverse_property")), declaredParams, slotTermByRole, prefixes, false);
                emitSimpleTripleOrCall(p, "owl:inverseOf", inv,
                        null,
                        multiValuedVars, axAnns, declaredParams, slotTermByRole, prefixes,
                        blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "object_property_domain", "data_property_domain", "annotation_property_domain" -> {
                String p = resolveValueTerm(str(ax.get("property")), declaredParams, slotTermByRole, prefixes, false);
                String d = emitClassExpression(str(ax.get("domain")), useStdLib, declaredParams, slotTermByRole,
                        multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                if (d == null) return;
                emitSimpleTripleOrCall(p, "rdfs:domain", d, null, multiValuedVars, axAnns,
                        declaredParams, slotTermByRole, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "object_property_range", "data_property_range", "annotation_property_range" -> {
                String p = resolveValueTerm(str(ax.get("property")), declaredParams, slotTermByRole, prefixes, false);
                String r = "object_property_range".equals(type)
                        ? emitClassExpression(str(ax.get("range")), useStdLib, declaredParams, slotTermByRole,
                                multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics)
                        : resolveValueTerm(str(ax.get("range")), declaredParams, slotTermByRole, prefixes, false);
                if (r == null) return;
                emitSimpleTripleOrCall(p, "rdfs:range", r, null, multiValuedVars, axAnns,
                        declaredParams, slotTermByRole, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
            }
            case "functional_object_property", "inverse_functional_object_property", "transitive_object_property",
                    "symmetric_object_property", "asymmetric_object_property", "reflexive_object_property",
                    "irreflexive_object_property", "functional_data_property" -> {
                String p = resolveValueTerm(str(ax.get("property")), declaredParams, slotTermByRole, prefixes, false);
                String charCls = characteristicOwlClass(type);
                bodyCalls.add("ottr:Triple(" + p + ", rdf:type, " + charCls + ")");
            }
            case "has_key" -> {
                String cls = emitClassExpression(str(ax.get("class")), useStdLib, declaredParams, slotTermByRole,
                        multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                if (cls == null) return;
                List<String> props = new ArrayList<>();
                for (String p : strList(ax.get("properties"))) {
                    props.add(resolveValueTerm(p, declaredParams, slotTermByRole, prefixes, false));
                }
                String listExpr = "(" + String.join(", ", props) + ")";
                bodyCalls.add(useStdLib ? "ax:HasKey(" + cls + ", " + listExpr + ")"
                        : "ottr:Triple(" + cls + ", owl:hasKey, " + listExpr + ")");
            }
            case "same_individual" -> {
                List<String> inds = strList(ax.get("individuals"));
                for (int i = 0; i + 1 < inds.size(); i++) {
                    String a = resolveValueTerm(inds.get(i), declaredParams, slotTermByRole, prefixes, false);
                    String b = resolveValueTerm(inds.get(i + 1), declaredParams, slotTermByRole, prefixes, false);
                    bodyCalls.add("ottr:Triple(" + a + ", owl:sameAs, " + b + ")");
                }
            }
            case "different_individuals" -> {
                List<String> inds = new ArrayList<>();
                for (String i : strList(ax.get("individuals"))) {
                    inds.add(resolveValueTerm(i, declaredParams, slotTermByRole, prefixes, false));
                }
                String b = "_:diff" + (++blankCounter[0]);
                bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:AllDifferent)");
                bodyCalls.add("ottr:Triple(" + b + ", owl:distinctMembers, (" + String.join(", ", inds) + "))");
            }
            default -> {
                unsupported.add("axiom_type:" + type);
                diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                        "OTTR emitter does not support axiom_type '" + type + "'.", 1, 1));
            }
        }
    }

    private static void emitSimpleTripleOrCall(
            String s,
            String p,
            String o,
            String stdLibCall,
            Set<String> multiValuedVars,
            List<Map<String, Object>> axAnns,
            Map<String, PatternParam> declaredParams,
            Map<String, String> slotTermByRole,
            Map<String, String> prefixes,
            int[] blankCounter,
            List<String> bodyCalls,
            List<String> unsupported,
            List<TemplateDiagnostic> diagnostics) {
        boolean sMulti = isMultiVar(s, multiValuedVars);
        boolean oMulti = isMultiVar(o, multiValuedVars);
        String sArg = sMulti ? "++" + s : s;
        String oArg = oMulti ? "++" + o : o;
        String mod = (sMulti || oMulti) ? "cross | " : "";
        if (stdLibCall != null && !sMulti && !oMulti) {
            bodyCalls.add(stdLibCall + "(" + sArg + ", " + oArg + ")");
        } else {
            bodyCalls.add(mod + "ottr:Triple(" + sArg + ", " + p + ", " + oArg + ")");
        }
        if (!axAnns.isEmpty()) {
            String axBlank = "_:ax" + (++blankCounter[0]);
            bodyCalls.add("ottr:Triple(" + axBlank + ", rdf:type, owl:Axiom)");
            bodyCalls.add("ottr:Triple(" + axBlank + ", owl:annotatedSource, " + s + ")");
            bodyCalls.add("ottr:Triple(" + axBlank + ", owl:annotatedProperty, " + p + ")");
            bodyCalls.add("ottr:Triple(" + axBlank + ", owl:annotatedTarget, " + o + ")");
            for (Map<String, Object> ann : axAnns) {
                String ap = formatIriOrCurie(str(ann.get("property")), prefixes);
                String av = ann.get("value_iri") != null
                        ? resolveValueTerm(str(ann.get("value_iri")), declaredParams, slotTermByRole, prefixes, false)
                        : resolveLiteralField(ann, declaredParams, slotTermByRole, prefixes);
                bodyCalls.add("ottr:Triple(" + axBlank + ", " + ap + ", " + av + ")");
            }
        }
    }

    private static String emitClassExpression(
            String raw,
            boolean useStdLib,
            Map<String, PatternParam> declaredParams,
            Map<String, String> slotTermByRole,
            Set<String> multiValuedVars,
            Map<String, String> prefixes,
            int[] blankCounter,
            List<String> bodyCalls,
            List<String> unsupported,
            List<TemplateDiagnostic> diagnostics) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = stripOuterParens(raw.trim());

        // Top-level 'and' / 'or' boolean combinations
        List<String> andParts = splitTopLevelKeyword(trimmed, "and");
        if (andParts.size() > 1) {
            List<String> operandTerms = new ArrayList<>();
            for (String part : andParts) {
                String t = emitClassExpression(part, useStdLib, declaredParams, slotTermByRole,
                        multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                if (t == null) return null;
                operandTerms.add(t);
            }
            String b = "_:i" + (++blankCounter[0]);
            String listExpr = "(" + String.join(", ", operandTerms) + ")";
            if (useStdLib) {
                bodyCalls.add("rstr:ObjectIntersectionOf(" + b + ", " + listExpr + ")");
            } else {
                bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:Class)");
                bodyCalls.add("ottr:Triple(" + b + ", owl:intersectionOf, " + listExpr + ")");
            }
            return b;
        }
        List<String> orParts = splitTopLevelKeyword(trimmed, "or");
        if (orParts.size() > 1) {
            List<String> operandTerms = new ArrayList<>();
            for (String part : orParts) {
                String t = emitClassExpression(part, useStdLib, declaredParams, slotTermByRole,
                        multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
                if (t == null) return null;
                operandTerms.add(t);
            }
            String b = "_:u" + (++blankCounter[0]);
            String listExpr = "(" + String.join(", ", operandTerms) + ")";
            if (useStdLib) {
                bodyCalls.add("rstr:ObjectUnionOf(" + b + ", " + listExpr + ")");
            } else {
                bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:Class)");
                bodyCalls.add("ottr:Triple(" + b + ", owl:unionOf, " + listExpr + ")");
            }
            return b;
        }
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("not ")) {
            String inner = emitClassExpression(trimmed.substring(4), useStdLib, declaredParams, slotTermByRole,
                    multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
            if (inner == null) return null;
            String b = "_:c" + (++blankCounter[0]);
            bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:Class)");
            bodyCalls.add("ottr:Triple(" + b + ", owl:complementOf, " + inner + ")");
            return b;
        }

        Matcher rm = RESTRICTION_PATTERN.matcher(trimmed);
        if (rm.matches()) {
            String propRaw = rm.group(1).trim();
            String quantRaw = rm.group(2).trim().toLowerCase(Locale.ROOT);
            String fillerRaw = rm.group(3).trim();

            String propTerm = emitPropertyExpression(propRaw, declaredParams, slotTermByRole, prefixes,
                    blankCounter, bodyCalls);
            String fillerTerm = "value".equals(quantRaw)
                    ? resolveValueTerm(fillerRaw, declaredParams, slotTermByRole, prefixes, false)
                    : emitClassExpression(fillerRaw, useStdLib, declaredParams, slotTermByRole,
                            multiValuedVars, prefixes, blankCounter, bodyCalls, unsupported, diagnostics);
            if (fillerTerm == null) return null;

            String b = "_:r" + (++blankCounter[0]);
            if ("some".equals(quantRaw)) {
                if (useStdLib) {
                    bodyCalls.add("rstr:ObjectSomeValuesFrom(" + b + ", " + propTerm + ", " + fillerTerm + ")");
                } else {
                    bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:Restriction)");
                    bodyCalls.add("ottr:Triple(" + b + ", owl:onProperty, " + propTerm + ")");
                    bodyCalls.add("ottr:Triple(" + b + ", owl:someValuesFrom, " + fillerTerm + ")");
                }
            } else if ("only".equals(quantRaw)) {
                if (useStdLib) {
                    bodyCalls.add("rstr:ObjectAllValuesFrom(" + b + ", " + propTerm + ", " + fillerTerm + ")");
                } else {
                    bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:Restriction)");
                    bodyCalls.add("ottr:Triple(" + b + ", owl:onProperty, " + propTerm + ")");
                    bodyCalls.add("ottr:Triple(" + b + ", owl:allValuesFrom, " + fillerTerm + ")");
                }
            } else if ("value".equals(quantRaw)) {
                if (useStdLib) {
                    bodyCalls.add("rstr:ObjectHasValue(" + b + ", " + propTerm + ", " + fillerTerm + ")");
                } else {
                    bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:Restriction)");
                    bodyCalls.add("ottr:Triple(" + b + ", owl:onProperty, " + propTerm + ")");
                    bodyCalls.add("ottr:Triple(" + b + ", owl:hasValue, " + fillerTerm + ")");
                }
            } else {
                String[] parts = quantRaw.split("\\s+");
                String cardKind = parts[0];
                String n = parts[1] + "^^xsd:nonNegativeInteger";
                String owlPred = switch (cardKind) {
                    case "min" -> "owl:minQualifiedCardinality";
                    case "max" -> "owl:maxQualifiedCardinality";
                    default -> "owl:qualifiedCardinality";
                };
                String stdTpl = switch (cardKind) {
                    case "min" -> "rstr:ObjectMinCardinality";
                    case "max" -> "rstr:ObjectMaxCardinality";
                    default -> "rstr:ObjectExactCardinality";
                };
                if (useStdLib) {
                    bodyCalls.add(stdTpl + "(" + b + ", " + n + ", " + propTerm + ", " + fillerTerm + ")");
                } else {
                    bodyCalls.add("ottr:Triple(" + b + ", rdf:type, owl:Restriction)");
                    bodyCalls.add("ottr:Triple(" + b + ", owl:onProperty, " + propTerm + ")");
                    bodyCalls.add("ottr:Triple(" + b + ", " + owlPred + ", " + n + ")");
                    bodyCalls.add("ottr:Triple(" + b + ", owl:onClass, " + fillerTerm + ")");
                }
            }
            return b;
        }

        // Atomic class IRI, CURIE, {{param}}, or {{@role}}
        return resolveValueTerm(trimmed, declaredParams, slotTermByRole, prefixes, false);
    }

    private static String emitPropertyExpression(
            String propRaw,
            Map<String, PatternParam> declaredParams,
            Map<String, String> slotTermByRole,
            Map<String, String> prefixes,
            int[] blankCounter,
            List<String> bodyCalls) {
        String trimmed = stripOuterParens(propRaw.trim());
        Matcher inv = Pattern.compile("^(?:inverse|ObjectInverseOf)\\s*\\(\\s*(.+?)\\s*\\)$",
                Pattern.CASE_INSENSITIVE).matcher(trimmed);
        if (inv.matches()) {
            String inner = resolveValueTerm(inv.group(1).trim(), declaredParams, slotTermByRole, prefixes, false);
            String b = "_:inv" + (++blankCounter[0]);
            bodyCalls.add("ottr:Triple(" + b + ", owl:inverseOf, " + inner + ")");
            return b;
        }
        return resolveValueTerm(trimmed, declaredParams, slotTermByRole, prefixes, false);
    }

    private static String emitStOttrInstances(
            String tplName,
            List<EmittedParam> params,
            List<Map<String, Object>> instances,
            Map<String, String> prefixes,
            String defaultNs) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> row : instances) {
            List<String> args = new ArrayList<>();
            for (EmittedParam ep : params) {
                args.add(renderInstanceArg(ep, row, prefixes, defaultNs));
            }
            sb.append(tplName).append("(").append(String.join(", ", args)).append(") .\n");
        }
        return sb.toString();
    }

    private static String emitTabularInstances(
            String tplName,
            List<EmittedParam> params,
            List<Map<String, Object>> instances,
            Map<String, String> prefixes,
            String defaultNs) {
        StringBuilder body = new StringBuilder();
        body.append(tplName).append("\n");
        List<String> headers = params.stream().map(ep -> "?" + ep.varName()).toList();
        body.append(String.join("\t", headers)).append("\n");
        for (Map<String, Object> row : instances) {
            List<String> cells = new ArrayList<>();
            for (EmittedParam ep : params) {
                cells.add(escapeTsv(renderInstanceArg(ep, row, prefixes, defaultNs)));
            }
            body.append(String.join("\t", cells)).append("\n");
        }
        StringBuilder sb = new StringBuilder();
        Set<String> used = collectUsedPrefixes(body.toString(), prefixes);
        for (Map.Entry<String, String> e : prefixes.entrySet()) {
            if (used.contains(e.getKey())) {
                sb.append("# prefix ").append(e.getKey()).append(": <").append(e.getValue()).append(">\n");
            }
        }
        sb.append(body);
        return sb.toString();
    }

    private static String renderInstanceArg(
            EmittedParam ep,
            Map<String, Object> row,
            Map<String, String> prefixes,
            String defaultNs) {
        if (ep.synthesizedFromSlot() != null) {
            String iri = synthesizeSlotIri(ep.synthesizedFromSlot(), row, prefixes, defaultNs);
            return iri == null ? "none" : formatIriOrCurie(iri, prefixes);
        }
        Object raw = row.get(ep.sourceParamName());
        if (raw == null || (raw instanceof String s && s.isBlank())) {
            return "none";
        }
        if (ep.multiValued()) {
            List<?> items = raw instanceof List<?> l ? l : List.of(raw);
            if (items.isEmpty()) return "none";
            List<String> rendered = new ArrayList<>();
            String elemType = unwrapListType(ep.ottrType());
            for (Object item : items) {
                rendered.add(formatLiteralOrIriConst(
                        String.valueOf(item), elemType, ep.lang(), ep.datatype(), prefixes));
            }
            return "(" + String.join(", ", rendered) + ")";
        }
        return formatLiteralOrIriConst(String.valueOf(raw), ep.ottrType(), ep.lang(), ep.datatype(), prefixes);
    }

    private static String synthesizeSlotIri(
            PatternEntitySlot slot,
            Map<String, Object> row,
            Map<String, String> prefixes,
            String defaultNs) {
        String template = slot.iri() != null ? slot.iri()
                : (slot.localName() != null ? slot.localName() : slot.label());
        if (template == null) return null;
        Matcher m = ANY_PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Object v = row.get(m.group(1).trim());
            if (v == null) return null;
            m.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf(v)));
        }
        m.appendTail(sb);
        String resolved = sb.toString().trim();
        if (slot.iri() != null) {
            return resolved;
        }
        String local = resolved.replaceAll("\\s+", "_").replaceAll("[^\\p{L}\\p{N}._-]", "");
        return defaultNs + local;
    }

    private static String resolveLiteralField(
            Map<String, Object> m,
            Map<String, PatternParam> declaredParams,
            Map<String, String> slotTermByRole,
            Map<String, String> prefixes) {
        String raw = str(m.get("value"));
        String single = extractSingleParam(raw);
        if (single != null && declaredParams.containsKey(single)) {
            return "?" + sanitizeVar(single);
        }
        return quoteLiteral(raw == null ? "" : raw, str(m.get("lang")), str(m.get("datatype")), prefixes);
    }

    private static String resolveValueTerm(
            String raw,
            Map<String, PatternParam> declaredParams,
            Map<String, String> slotTermByRole,
            Map<String, String> prefixes,
            boolean preferLiteral) {
        if (raw == null) return "none";
        String trimmed = raw.trim();
        String single = extractSingleParam(trimmed);
        if (single != null) {
            if (single.startsWith("@")) {
                String roleTerm = slotTermByRole.get(single.substring(1));
                if (roleTerm != null) return roleTerm;
            }
            return "?" + sanitizeVar(single);
        }
        if (preferLiteral) {
            return quoteLiteral(trimmed, null, null, prefixes);
        }
        return formatIriOrCurie(trimmed, prefixes);
    }

    private static Map<String, String> buildPrefixes(PatternBundle bundle, TemplateContext context, boolean useStdLib) {
        Map<String, String> prefixes = new LinkedHashMap<>();
        prefixes.put("ottr", OttrStandardLibrary.OTTR_NS);
        prefixes.put("rdf", "http://www.w3.org/1999/02/22-rdf-syntax-ns#");
        prefixes.put("rdfs", "http://www.w3.org/2000/01/rdf-schema#");
        prefixes.put("owl", "http://www.w3.org/2002/07/owl#");
        prefixes.put("xsd", "http://www.w3.org/2001/XMLSchema#");
        if (useStdLib) {
            prefixes.putAll(OttrStandardLibrary.standardPrefixes());
        }
        if (context != null && context.prefixes() != null) {
            for (Map.Entry<String, String> e : context.prefixes().entrySet()) {
                String k = e.getKey().endsWith(":") ? e.getKey().substring(0, e.getKey().length() - 1) : e.getKey();
                if (!k.isBlank() && !"xml".equals(k)) {
                    prefixes.putIfAbsent(k, e.getValue());
                }
            }
        }
        for (Map.Entry<String, String> e : bundle.prefixes().entrySet()) {
            String k = e.getKey().endsWith(":") ? e.getKey().substring(0, e.getKey().length() - 1) : e.getKey();
            if (!k.isBlank() && !"xml".equals(k)) {
                prefixes.put(k, e.getValue());
            }
        }
        if (!prefixes.containsKey("tpl") && !prefixes.containsKey("ex")) {
            String defaultNs = context != null ? context.vocabulary().defaultNamespace()
                    : "https://example.org/templates#";
            if (!prefixes.containsValue(defaultNs)) {
                prefixes.put("tpl", defaultNs);
            }
        }
        return prefixes;
    }

    private static void appendUsedPrefixes(StringBuilder sb, Map<String, String> prefixes, String bodyText) {
        Set<String> used = collectUsedPrefixes(bodyText, prefixes);
        for (Map.Entry<String, String> e : prefixes.entrySet()) {
            if (used.contains(e.getKey())) {
                sb.append("@prefix ").append(e.getKey()).append(": <").append(e.getValue()).append("> .\n");
            }
        }
        if (!used.isEmpty()) {
            sb.append("\n");
        }
    }

    private static Set<String> collectUsedPrefixes(String text, Map<String, String> prefixes) {
        Set<String> used = new LinkedHashSet<>();
        int n = text.length();
        boolean inString = false;
        boolean inIri = false;
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (inString) {
                if (c == '\\' && i + 1 < n) {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (inIri) {
                if (c == '>') {
                    inIri = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == '<') {
                inIri = true;
                continue;
            }
            if (Character.isLetter(c)) {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(text.charAt(i))
                        || text.charAt(i) == '_' || text.charAt(i) == '-')) {
                    i++;
                }
                if (i < n && text.charAt(i) == ':') {
                    String candidate = text.substring(start, i);
                    // Ignore blank node labels (_:) and double-colon (::).
                    if (!"_".equals(candidate) && (i + 1 >= n || text.charAt(i + 1) != ':')
                            && prefixes.containsKey(candidate)) {
                        used.add(candidate);
                    }
                }
            }
        }
        return used;
    }

    private static void collectParamLiteralQualifiers(
            PatternBundle bundle,
            Map<String, PatternParam> declaredParams,
            Map<String, String> paramLangs,
            Map<String, String> paramDatatypes) {
        for (PatternEntitySlot slot : bundle.entities()) {
            if (slot.label() != null && slot.labelLang() != null && !slot.labelLang().isBlank()) {
                String p = extractSingleParam(slot.label());
                if (p != null && declaredParams.containsKey(p)) {
                    paramLangs.putIfAbsent(p, slot.labelLang().trim().toLowerCase(Locale.ROOT));
                }
            }
            for (PatternAnnotation ann : slot.annotations()) {
                if (ann.value() == null) continue;
                String p = extractSingleParam(ann.value());
                if (p == null || !declaredParams.containsKey(p)) continue;
                if (ann.lang() != null && !ann.lang().isBlank()) {
                    paramLangs.putIfAbsent(p, ann.lang().trim().toLowerCase(Locale.ROOT));
                } else if (ann.datatype() != null && !ann.datatype().isBlank()) {
                    paramDatatypes.putIfAbsent(p, ann.datatype().trim());
                }
            }
        }
        for (Map<String, Object> ax : bundle.axioms()) {
            String rawVal = str(ax.get("value"));
            if (rawVal == null) continue;
            String p = extractSingleParam(rawVal);
            if (p == null || !declaredParams.containsKey(p)) continue;
            String lang = str(ax.get("lang"));
            String dt = str(ax.get("datatype"));
            if (lang != null) {
                paramLangs.putIfAbsent(p, lang.toLowerCase(Locale.ROOT));
            } else if (dt != null) {
                paramDatatypes.putIfAbsent(p, dt);
            }
        }
    }

    private static String formatIriOrCurie(String raw, Map<String, String> prefixes) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("<") && trimmed.endsWith(">")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (trimmed.contains("://") || trimmed.startsWith("urn:")) {
            // Compact to shortest matching declared prefix when local name is a valid PN_LOCAL.
            String bestPrefix = null;
            int bestLen = 0;
            for (Map.Entry<String, String> e : prefixes.entrySet()) {
                String ns = e.getValue();
                if (trimmed.startsWith(ns) && ns.length() > bestLen) {
                    String local = trimmed.substring(ns.length());
                    if (isValidPrefixedLocal(local)) {
                        bestPrefix = e.getKey();
                        bestLen = ns.length();
                    }
                }
            }
            if (bestPrefix != null) {
                return bestPrefix + ":" + trimmed.substring(bestLen);
            }
            return "<" + trimmed + ">";
        }
        int colon = trimmed.indexOf(':');
        if (colon > 0) {
            String p = trimmed.substring(0, colon);
            if (PrefixExpansion.lookupPrefix(prefixes, p) != null) {
                return trimmed;
            }
        }
        return "<" + trimmed + ">";
    }

    private static String formatLiteralOrIriConst(
            String value, String ottrType, String lang, String datatype, Map<String, String> prefixes) {
        if (isLiteralType(ottrType)) {
            if (value.startsWith("\"") && (value.endsWith("\"") || value.contains("\"@") || value.contains("\"^^"))) {
                return value;
            }
            if ((lang == null || lang.isBlank())
                    && ("xsd:integer".equals(ottrType) || "xsd:nonNegativeInteger".equals(ottrType)
                            || "xsd:decimal".equals(ottrType) || "xsd:boolean".equals(ottrType))) {
                return value;
            }
            return quoteLiteral(value, lang, datatype, prefixes);
        }
        return formatIriOrCurie(value, prefixes);
    }

    private static boolean isLiteralType(String ottrType) {
        if (ottrType == null) return false;
        return ottrType.startsWith("xsd:") || "rdfs:Literal".equals(ottrType)
                || "rdf:langString".equals(ottrType) || "ottr:string".equals(ottrType);
    }

    private static String quoteLiteral(String lexical, String lang, String datatype, Map<String, String> prefixes) {
        String escaped = lexical
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
        if (lang != null && !lang.isBlank()) {
            return "\"" + escaped + "\"@" + lang.trim();
        }
        if (datatype != null && !datatype.isBlank()
                && !"xsd:string".equals(datatype)
                && !"http://www.w3.org/2001/XMLSchema#string".equals(datatype)) {
            return "\"" + escaped + "\"^^" + formatIriOrCurie(datatype, prefixes);
        }
        return "\"" + escaped + "\"";
    }

    private static String toOttrType(String rawType, boolean multiValued) {
        String base = (rawType == null || rawType.isBlank()) ? "rdfs:Resource" : rawType.trim();
        base = switch (base.toLowerCase(Locale.ROOT)) {
            case "class", "owl:class" -> "owl:Class";
            case "object_property", "owl:objectproperty" -> "owl:ObjectProperty";
            case "data_property", "datatype_property", "owl:datatypeproperty" -> "owl:DatatypeProperty";
            case "annotation_property", "owl:annotationproperty" -> "owl:AnnotationProperty";
            case "individual", "named_individual", "owl:namedindividual" -> "owl:NamedIndividual";
            case "datatype", "rdfs:datatype" -> "rdfs:Datatype";
            case "iri", "ottr:iri" -> "ottr:IRI";
            case "string", "xsd:string" -> "xsd:string";
            case "literal", "rdfs:literal" -> "rdfs:Literal";
            case "integer", "xsd:integer" -> "xsd:integer";
            case "decimal", "xsd:decimal" -> "xsd:decimal";
            case "boolean", "xsd:boolean" -> "xsd:boolean";
            default -> base;
        };
        return multiValued ? "NEList<" + base + ">" : base;
    }

    private static String unwrapListType(String type) {
        if (type.startsWith("NEList<") && type.endsWith(">")) {
            return type.substring(7, type.length() - 1);
        }
        if (type.startsWith("List<") && type.endsWith(">")) {
            return type.substring(5, type.length() - 1);
        }
        return type;
    }

    private static String entityTypeToOttrType(String entityType) {
        return switch (entityType) {
            case "class" -> "owl:Class";
            case "object_property" -> "owl:ObjectProperty";
            case "data_property" -> "owl:DatatypeProperty";
            case "annotation_property" -> "owl:AnnotationProperty";
            case "individual" -> "owl:NamedIndividual";
            case "datatype" -> "rdfs:Datatype";
            default -> "ottr:IRI";
        };
    }

    private static String characteristicOwlClass(String axiomType) {
        return switch (axiomType) {
            case "functional_object_property", "functional_data_property" -> "owl:FunctionalProperty";
            case "inverse_functional_object_property" -> "owl:InverseFunctionalProperty";
            case "transitive_object_property" -> "owl:TransitiveProperty";
            case "symmetric_object_property" -> "owl:SymmetricProperty";
            case "asymmetric_object_property" -> "owl:AsymmetricProperty";
            case "reflexive_object_property" -> "owl:ReflexiveProperty";
            case "irreflexive_object_property" -> "owl:IrreflexiveProperty";
            default -> "owl:ObjectProperty";
        };
    }

    private static boolean isMultiVar(String term, Set<String> multiValuedVars) {
        return term != null && term.startsWith("?") && multiValuedVars.contains(term.substring(1));
    }

    private static String extractSingleParam(String raw) {
        if (raw == null) return null;
        Matcher m = SINGLE_PLACEHOLDER.matcher(raw.trim());
        return m.matches() ? m.group(1).trim() : null;
    }

    private static String sanitizeIdentifier(String raw) {
        String s = raw == null ? "Pattern" : raw.trim().replaceAll("[^A-Za-z0-9_]", "_");
        if (s.isEmpty() || Character.isDigit(s.charAt(0))) {
            s = "Pattern_" + s;
        }
        return s;
    }

    private static String sanitizeVar(String raw) {
        String s = raw == null ? "v" : raw.trim().replaceAll("[^A-Za-z0-9_]", "_");
        if (s.isEmpty() || Character.isDigit(s.charAt(0))) {
            s = "p_" + s;
        }
        return s;
    }

    private static String uniqueVar(String base, Set<String> existing) {
        String candidate = base;
        int n = 2;
        while (existing.contains(candidate)) {
            candidate = base + "_" + n++;
        }
        return candidate;
    }

    private static boolean isValidPrefixedLocal(String local) {
        return !local.isEmpty() && local.matches("[A-Za-z_][A-Za-z0-9_.-]*") && !local.endsWith(".");
    }

    private static String stripOuterParens(String s) {
        String cur = s;
        while (cur.startsWith("(") && cur.endsWith(")")) {
            int depth = 0;
            boolean closesAtEnd = true;
            for (int i = 0; i < cur.length(); i++) {
                char c = cur.charAt(i);
                if (c == '(') depth++;
                else if (c == ')') {
                    depth--;
                    if (depth == 0 && i < cur.length() - 1) {
                        closesAtEnd = false;
                        break;
                    }
                }
            }
            if (!closesAtEnd || depth != 0) break;
            cur = cur.substring(1, cur.length() - 1).trim();
        }
        return cur;
    }

    private static List<String> splitTopLevelKeyword(String expr, String keyword) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        String lower = expr.toLowerCase(Locale.ROOT);
        String needle = " " + keyword + " ";
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth = Math.max(0, depth - 1);
            else if (depth == 0 && lower.startsWith(needle, i)) {
                parts.add(expr.substring(start, i).trim());
                i += needle.length() - 1;
                start = i + 1;
            }
        }
        parts.add(expr.substring(start).trim());
        return parts;
    }

    private static String resolveTemplateName(String rawId, Map<String, String> prefixes, String defaultNs) {
        if (rawId != null) {
            String trimmed = rawId.trim();
            int colon = trimmed.indexOf(':');
            if (colon > 0 && colon < trimmed.length() - 1 && !trimmed.contains("://")) {
                String pfx = trimmed.substring(0, colon);
                String local = trimmed.substring(colon + 1);
                if (prefixes.containsKey(pfx) && local.matches("[A-Za-z_][A-Za-z0-9_.-]*")) {
                    return pfx + ":" + local;
                }
            }
        }
        String tplPrefix = null;
        if (prefixes.containsKey("tpl")) {
            tplPrefix = "tpl";
        } else if (prefixes.containsKey("ex")) {
            tplPrefix = "ex";
        } else {
            for (Map.Entry<String, String> e : prefixes.entrySet()) {
                if (defaultNs != null && defaultNs.equals(e.getValue())) {
                    tplPrefix = e.getKey();
                    break;
                }
            }
            if (tplPrefix == null) {
                prefixes.put("tpl", defaultNs != null ? defaultNs : "https://example.org/templates#");
                tplPrefix = "tpl";
            }
        }
        return tplPrefix + ":" + sanitizeIdentifier(rawId);
    }

    private static String escapeTsv(String s) {
        return s.replace("\t", " ").replace("\n", " ").replace("\r", "");
    }

    private static String str(Object raw) {
        return raw instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static List<String> strList(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String s && !s.isBlank()) out.add(s.trim());
        }
        return out;
    }
}
