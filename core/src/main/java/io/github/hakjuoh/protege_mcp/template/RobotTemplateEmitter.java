package io.github.hakjuoh.protege_mcp.template;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.hakjuoh.protege_mcp.core.owl.PrefixExpansion;
import io.github.hakjuoh.protege_mcp.template.codec.EmitOptions;
import io.github.hakjuoh.protege_mcp.template.codec.RobotFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateContext;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateEmission;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternAnnotation;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternEntitySlot;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.PatternParam;

/**
 * Deterministic serializer from canonical single-subject {@link PatternBundle} to ROBOT 1.9
 * 2-row-header TSV or CSV tables. Fails closed when the pattern requires constructs that ROBOT
 * single-entity rows cannot represent faithfully (e.g. multi-entity motifs).
 */
public final class RobotTemplateEmitter {

    private static final Pattern SINGLE_PLACEHOLDER = Pattern.compile("^\\{\\{\\s*([^}]+?)\\s*\\}\\}$");
    private static final Pattern ANY_PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^}]+?)\\s*\\}\\}");

    private record ColumnSpec(
            String header,
            String directive,
            String paramName,
            String fixedValue,
            boolean isIdSlot,
            boolean isMultiValued,
            boolean isIriColumn) {
    }

    private RobotTemplateEmitter() {
    }

    public static TemplateEmission emit(PatternBundle bundle, TemplateContext context, EmitOptions options) {
        EmitOptions opts = options == null ? EmitOptions.defaults() : options;
        boolean csv = EmitOptions.DELIM_CSV.equals(opts.delimiter());

        List<String> unsupported = new ArrayList<>();
        List<TemplateDiagnostic> diagnostics = new ArrayList<>();

        if (bundle.entities().size() != 1) {
            unsupported.add("multi_entity_pattern");
            diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                    "ROBOT templates operate on one subject entity per row, but pattern '" + bundle.id()
                            + "' declares " + bundle.entities().size()
                            + " entity slot(s). Use format='ottr' or format='pattern_ir' instead.",
                    1, 1));
            return TemplateEmission.failure(RobotFormatCodec.ID, unsupported, diagnostics);
        }

        PatternEntitySlot slot = bundle.entities().get(0);
        String slotToken = "{{@" + slot.role() + "}}";
        Map<String, String> prefixes = mergePrefixes(bundle, context);
        Map<String, PatternParam> paramMap = new LinkedHashMap<>();
        for (PatternParam p : bundle.parameters()) {
            paramMap.put(p.name(), p);
        }

        List<ColumnSpec> columns = new ArrayList<>();

        // 1. ID column
        String idParam = extractSingleParam(slot.iri());
        columns.add(new ColumnSpec("ID", "ID", idParam,
                (idParam == null && slot.iri() != null && !ANY_PLACEHOLDER.matcher(slot.iri()).find())
                        ? compactIri(slot.iri(), prefixes) : null,
                true, false, true));

        // 2. TYPE column (always emit when entityType != class, using upstream ROBOT canonical names)
        if (!"class".equals(slot.entityType())) {
            columns.add(new ColumnSpec("Type", "TYPE", null, robotEntityTypeName(slot.entityType()),
                    false, false, false));
        }

        // 3. LABEL column (upstream ROBOT only accepts bare 'LABEL' without @lang; language-tagged
        //    labels MUST use 'AL rdfs:label@<lang>')
        if (slot.label() != null) {
            String dir = slot.labelLang() != null ? "AL rdfs:label@" + slot.labelLang() : "LABEL";
            String lp = extractSingleParam(slot.label());
            if (lp != null) {
                columns.add(new ColumnSpec(lp, dir, lp, null, false, false, false));
            } else if (!ANY_PLACEHOLDER.matcher(slot.label()).find()) {
                columns.add(new ColumnSpec("Label", dir, null, slot.label(), false, false, false));
            } else {
                unsupported.add("interpolated_label_template:" + slot.label());
                diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                        "ROBOT LABEL/AL directives do not support interpolated placeholder fragments in '"
                                + slot.label() + "'; bind the full label to a single parameter.",
                        1, 1));
            }
        }

        // 4. Entity annotations
        for (PatternAnnotation ann : slot.annotations()) {
            String prop = compactIri(ann.property(), prefixes);
            String rawVal = ann.valueIri() != null ? ann.valueIri() : ann.value();
            String vp = extractSingleParam(rawVal);
            boolean multi = vp != null && paramMap.containsKey(vp) && paramMap.get(vp).multiValued();
            String dir;
            boolean isIri = ann.valueIri() != null;
            if (isIri) {
                dir = "AI " + prop;
            } else if (ann.lang() != null) {
                dir = "AL " + prop + "@" + ann.lang();
            } else if (ann.datatype() != null) {
                dir = "AT " + prop + "^^" + compactIri(ann.datatype(), prefixes);
            } else {
                dir = "A " + prop;
            }
            if (multi) {
                dir = dir + " SPLIT=|";
            }
            columns.add(new ColumnSpec(vp != null ? vp : localLabel(prop), dir, vp,
                    vp == null ? rawVal : null, false, multi, isIri));
        }

        // 5. Axioms
        for (Map<String, Object> ax : bundle.axioms()) {
            emitAxiomColumns(ax, slot, slotToken, paramMap, prefixes, columns, unsupported, diagnostics);
        }

        // 6. Disjoint groups
        for (List<String> group : bundle.disjointGroups()) {
            if (group.contains(slotToken) && group.size() == 2) {
                String other = group.get(0).equals(slotToken) ? group.get(1) : group.get(0);
                addClassExprColumn("DisjointWith", "DC", other, paramMap, prefixes, columns, unsupported, diagnostics);
            } else {
                unsupported.add("nary_disjoint_group");
                diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                        "ROBOT cannot represent n-ary disjoint_groups in a single row.", 1, 1));
            }
        }

        if (!unsupported.isEmpty() || !diagnostics.isEmpty()) {
            return TemplateEmission.failure(RobotFormatCodec.ID, unsupported, diagnostics);
        }

        String delim = csv ? "," : "\t";
        StringBuilder sb = new StringBuilder();
        // Strict upstream ROBOT 2-row header (no '#' comment lines, which shift Row 1/Row 2 in ROBOT CLI)
        // Row 1: headers
        sb.append(formatRow(columns.stream().map(ColumnSpec::header).toList(), delim, csv)).append("\n");
        // Row 2: directives
        sb.append(formatRow(columns.stream().map(ColumnSpec::directive).toList(), delim, csv)).append("\n");
        // Rows 3..N: instances
        String defaultNs = context != null ? context.vocabulary().defaultNamespace() : "https://example.org/ontology#";
        for (Map<String, Object> row : bundle.instances()) {
            List<String> cells = new ArrayList<>(columns.size());
            for (ColumnSpec col : columns) {
                cells.add(renderCell(col, slot, row, prefixes, defaultNs));
            }
            sb.append(formatRow(cells, delim, csv)).append("\n");
        }

        return new TemplateEmission(true, RobotFormatCodec.ID, sb.toString(), null, null, null,
                List.of(), List.of());
    }

    @SuppressWarnings("unchecked")
    private static void emitAxiomColumns(
            Map<String, Object> ax,
            PatternEntitySlot slot,
            String slotToken,
            Map<String, PatternParam> paramMap,
            Map<String, String> prefixes,
            List<ColumnSpec> columns,
            List<String> unsupported,
            List<TemplateDiagnostic> diagnostics) {
        String type = String.valueOf(ax.getOrDefault("axiom_type", "")).trim().toLowerCase(Locale.ROOT);
        int beforeCols = columns.size();

        switch (type) {
            case "subclass_of" -> {
                if (!matchesSlot(str(ax.get("sub")), slotToken, slot)) {
                    unsupported.add("non_subject_subclass_of");
                    diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                            "ROBOT SC directive requires subject to be the row entity slot.", 1, 1));
                    return;
                }
                addClassExprColumn("SubClassOf", "SC", str(ax.get("super")), paramMap, prefixes,
                        columns, unsupported, diagnostics);
            }
            case "equivalent_classes" -> {
                List<String> cls = strList(ax.get("classes"));
                if (cls.size() != 2 || !(matchesSlot(cls.get(0), slotToken, slot)
                        || matchesSlot(cls.get(1), slotToken, slot))) {
                    unsupported.add("non_subject_equivalent_classes");
                    diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                            "ROBOT EC directive requires a binary equivalent_classes axiom on the row entity.", 1, 1));
                    return;
                }
                String other = matchesSlot(cls.get(0), slotToken, slot) ? cls.get(1) : cls.get(0);
                addClassExprColumn("EquivalentClass", "EC", other, paramMap, prefixes,
                        columns, unsupported, diagnostics);
            }
            case "disjoint_classes" -> {
                List<String> cls = strList(ax.get("classes"));
                if (cls.size() != 2 || !(matchesSlot(cls.get(0), slotToken, slot)
                        || matchesSlot(cls.get(1), slotToken, slot))) {
                    unsupported.add("nary_disjoint_classes");
                    diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                            "ROBOT DC directive requires a binary disjoint_classes axiom on the row entity.", 1, 1));
                    return;
                }
                String other = matchesSlot(cls.get(0), slotToken, slot) ? cls.get(1) : cls.get(0);
                addClassExprColumn("DisjointWith", "DC", other, paramMap, prefixes,
                        columns, unsupported, diagnostics);
            }
            case "annotation_assertion" -> {
                if (!matchesSlot(str(ax.get("subject")), slotToken, slot)) {
                    unsupported.add("non_subject_annotation");
                    diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                            "ROBOT annotation column requires subject to be the row entity.", 1, 1));
                    return;
                }
                String prop = compactIri(str(ax.get("property")), prefixes);
                boolean isIri = ax.get("value_iri") != null;
                String rawVal = isIri ? str(ax.get("value_iri")) : str(ax.get("value"));
                String vp = extractSingleParam(rawVal);
                boolean multi = vp != null && paramMap.containsKey(vp) && paramMap.get(vp).multiValued();
                String lang = str(ax.get("lang"));
                String dt = str(ax.get("datatype"));
                String dir = isIri ? "AI " + prop
                        : (lang != null ? "AL " + prop + "@" + lang
                                : (dt != null ? "AT " + prop + "^^" + compactIri(dt, prefixes) : "A " + prop));
                if (multi) dir = dir + " SPLIT=|";
                columns.add(new ColumnSpec(vp != null ? vp : localLabel(prop), dir, vp,
                        vp == null ? rawVal : null, false, multi, isIri));
            }
            case "sub_object_property_of", "sub_data_property_of", "sub_annotation_property_of" -> {
                String sup = str(ax.get("super_property"));
                String vp = extractSingleParam(sup);
                boolean multi = vp != null && paramMap.containsKey(vp) && paramMap.get(vp).multiValued();
                String dir = "SP %" + (multi ? " SPLIT=|" : "");
                columns.add(new ColumnSpec(vp != null ? vp : "SuperProperty", dir, vp,
                        vp == null ? compactIri(sup, prefixes) : null, false, multi, true));
            }
            case "inverse_object_properties" -> {
                String inv = str(ax.get("inverse_property"));
                String vp = extractSingleParam(inv);
                columns.add(new ColumnSpec(vp != null ? vp : "InverseOf", "IP %", vp,
                        vp == null ? compactIri(inv, prefixes) : null, false, false, true));
            }
            case "object_property_domain", "data_property_domain" -> {
                String dom = str(ax.get("domain"));
                String vp = extractSingleParam(dom);
                columns.add(new ColumnSpec(vp != null ? vp : "Domain", "DOMAIN", vp,
                        vp == null ? compactIri(dom, prefixes) : null, false, false, true));
            }
            case "object_property_range", "data_property_range" -> {
                String rng = str(ax.get("range"));
                String vp = extractSingleParam(rng);
                columns.add(new ColumnSpec(vp != null ? vp : "Range", "RANGE", vp,
                        vp == null ? compactIri(rng, prefixes) : null, false, false, true));
            }
            case "functional_object_property", "inverse_functional_object_property", "transitive_object_property",
                    "symmetric_object_property", "asymmetric_object_property", "reflexive_object_property",
                    "irreflexive_object_property", "functional_data_property" -> {
                String val = type.replace("_object_property", "").replace("_data_property", "")
                        .replace("_", " ");
                columns.add(new ColumnSpec("Characteristic", "CHARACTERISTIC", null, val, false, false, false));
            }
            case "class_assertion" -> {
                String cls = str(ax.get("class"));
                addClassExprColumn("Type", "TI", cls, paramMap, prefixes, columns, unsupported, diagnostics);
            }
            case "object_property_assertion" -> {
                String prop = compactIri(str(ax.get("property")), prefixes);
                String obj = str(ax.get("object"));
                String vp = extractSingleParam(obj);
                boolean multi = vp != null && paramMap.containsKey(vp) && paramMap.get(vp).multiValued();
                columns.add(new ColumnSpec(vp != null ? vp : localLabel(prop),
                        "I " + prop + (multi ? " SPLIT=|" : ""), vp,
                        vp == null ? compactIri(obj, prefixes) : null, false, multi, true));
            }
            case "same_individual" -> {
                List<String> inds = strList(ax.get("individuals"));
                if (inds.size() == 2) {
                    String other = matchesSlot(inds.get(0), slotToken, slot) ? inds.get(1) : inds.get(0);
                    String vp = extractSingleParam(other);
                    columns.add(new ColumnSpec(vp != null ? vp : "SameAs", "SI %", vp,
                            vp == null ? compactIri(other, prefixes) : null, false, false, true));
                }
            }
            case "different_individuals" -> {
                List<String> inds = strList(ax.get("individuals"));
                if (inds.size() == 2) {
                    String other = matchesSlot(inds.get(0), slotToken, slot) ? inds.get(1) : inds.get(0);
                    String vp = extractSingleParam(other);
                    columns.add(new ColumnSpec(vp != null ? vp : "DifferentFrom", "DI %", vp,
                            vp == null ? compactIri(other, prefixes) : null, false, false, true));
                }
            }
            default -> {
                unsupported.add("axiom_type:" + type);
                diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                        "ROBOT templates do not support axiom_type '" + type
                                + "'. Use format='ottr' or format='pattern_ir'.",
                        1, 1));
                return;
            }
        }

        // Attach >A / >AT / >AL / >AI columns for axiom annotations if present
        if (columns.size() > beforeCols && ax.get("annotations") instanceof List<?> rawAnns) {
            for (Object item : rawAnns) {
                if (!(item instanceof Map<?, ?> am)) continue;
                Map<String, Object> ann = (Map<String, Object>) am;
                String prop = compactIri(str(ann.get("property")), prefixes);
                boolean isIri = ann.get("value_iri") != null;
                String rawVal = isIri ? str(ann.get("value_iri")) : str(ann.get("value"));
                String vp = extractSingleParam(rawVal);
                String lang = str(ann.get("lang"));
                String dt = str(ann.get("datatype"));
                String dir = isIri ? ">AI " + prop
                        : (lang != null ? ">AL " + prop + "@" + lang
                                : (dt != null ? ">AT " + prop + "^^" + compactIri(dt, prefixes) : ">A " + prop));
                columns.add(new ColumnSpec(vp != null ? vp : "Axiom_" + localLabel(prop), dir, vp,
                        vp == null ? rawVal : null, false, false, isIri));
            }
        }
    }

    private static void addClassExprColumn(
            String defaultHeader,
            String prefixDirective,
            String exprRaw,
            Map<String, PatternParam> paramMap,
            Map<String, String> prefixes,
            List<ColumnSpec> columns,
            List<String> unsupported,
            List<TemplateDiagnostic> diagnostics) {
        if (exprRaw == null || exprRaw.isBlank()) return;
        List<String> placeholders = allPlaceholders(exprRaw);
        if (placeholders.size() > 1) {
            unsupported.add("multi_placeholder_class_expression:" + exprRaw);
            diagnostics.add(TemplateDiagnostic.error("unsupported_target_feature",
                    "ROBOT column template supports at most one '%' placeholder per column, but expression '"
                            + exprRaw + "' references multiple parameters " + placeholders + ".",
                    1, 1));
            return;
        }
        if (placeholders.isEmpty()) {
            columns.add(new ColumnSpec(defaultHeader, prefixDirective + " %", null,
                    compactExpr(exprRaw, prefixes), false, false, true));
            return;
        }
        String param = placeholders.get(0);
        boolean multi = paramMap.containsKey(param) && paramMap.get(param).multiValued();
        String tmpl = compactExpr(exprRaw.replaceAll("\\{\\{\\s*" + Pattern.quote(param) + "\\s*\\}\\}", "%"),
                prefixes);
        String dir = prefixDirective + " " + tmpl + (multi ? " SPLIT=|" : "");
        columns.add(new ColumnSpec(param, dir, param, null, false, multi, true));
    }

    private static String renderCell(
            ColumnSpec col,
            PatternEntitySlot slot,
            Map<String, Object> row,
            Map<String, String> prefixes,
            String defaultNs) {
        if (col.isIdSlot() && col.paramName() == null) {
            if (col.fixedValue() != null) return col.fixedValue();
            String template = slot.iri() != null ? slot.iri()
                    : (slot.localName() != null ? slot.localName() : slot.label());
            if (template == null) return "";
            Matcher m = ANY_PLACEHOLDER.matcher(template);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                Object v = row.get(m.group(1).trim());
                if (v == null) return "";
                m.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf(v)));
            }
            m.appendTail(sb);
            String resolved = sb.toString().trim();
            if (slot.iri() != null) return compactIri(resolved, prefixes);
            String local = resolved.replaceAll("\\s+", "_").replaceAll("[^\\p{L}\\p{N}._-]", "");
            return compactIri(defaultNs + local, prefixes);
        }
        if (col.paramName() == null) {
            return col.fixedValue() == null ? "" : col.fixedValue();
        }
        Object raw = row.get(col.paramName());
        if (raw == null) return "";
        if (raw instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object item : list) {
                if (item == null) continue;
                String s = String.valueOf(item).trim();
                if (!s.isEmpty()) {
                    parts.add(col.isIriColumn() ? compactIri(s, prefixes) : s);
                }
            }
            return String.join("|", parts);
        }
        String s = String.valueOf(raw).trim();
        return col.isIriColumn() ? compactIri(s, prefixes) : s;
    }

    private static String formatRow(List<String> cells, String delim, boolean csv) {
        List<String> escaped = new ArrayList<>(cells.size());
        for (String cell : cells) {
            String safe = cell == null ? "" : cell;
            if (csv) {
                if (safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r")) {
                    safe = "\"" + safe.replace("\"", "\"\"") + "\"";
                }
            } else {
                safe = safe.replace("\t", " ").replace("\r\n", " ").replace("\n", " ").replace("\r", " ");
            }
            escaped.add(safe);
        }
        return String.join(delim, escaped);
    }

    private static Map<String, String> mergePrefixes(PatternBundle bundle, TemplateContext context) {
        Map<String, String> prefixes = new LinkedHashMap<>();
        if (context != null && context.prefixes() != null) {
            prefixes.putAll(context.prefixes());
        }
        prefixes.putAll(bundle.prefixes());
        return prefixes;
    }

    private static String compactExpr(String expr, Map<String, String> prefixes) {
        // Compact full IRIs enclosed in <...> or bare http(s)://... inside Manchester expressions.
        Matcher m = Pattern.compile("<(https?://[^>]+)>").matcher(expr);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(compactIri(m.group(1), prefixes)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String compactIri(String raw, Map<String, String> prefixes) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("<") && trimmed.endsWith(">")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (trimmed.contains("://") || trimmed.startsWith("urn:")) {
            String bestPrefix = null;
            int bestLen = 0;
            for (Map.Entry<String, String> e : prefixes.entrySet()) {
                String ns = e.getValue();
                if (trimmed.startsWith(ns) && ns.length() > bestLen) {
                    String local = trimmed.substring(ns.length());
                    if (!local.isEmpty() && local.matches("[A-Za-z_][A-Za-z0-9_.-]*")) {
                        bestPrefix = e.getKey().endsWith(":")
                                ? e.getKey().substring(0, e.getKey().length() - 1) : e.getKey();
                        bestLen = ns.length();
                    }
                }
            }
            if (bestPrefix != null) {
                return bestPrefix + ":" + trimmed.substring(bestLen);
            }
            return trimmed;
        }
        int colon = trimmed.indexOf(':');
        if (colon > 0 && PrefixExpansion.lookupPrefix(prefixes, trimmed.substring(0, colon)) != null) {
            return trimmed;
        }
        return trimmed;
    }

    private static boolean matchesSlot(String ref, String slotToken, PatternEntitySlot slot) {
        if (ref == null) return false;
        String t = ref.trim();
        return t.equals(slotToken) || (slot.iri() != null && t.equals(slot.iri()));
    }

    private static String extractSingleParam(String raw) {
        if (raw == null) return null;
        Matcher m = SINGLE_PLACEHOLDER.matcher(raw.trim());
        return m.matches() ? m.group(1).trim() : null;
    }

    private static String firstPlaceholder(String raw) {
        List<String> all = allPlaceholders(raw);
        return all.isEmpty() ? null : all.get(0);
    }

    private static List<String> allPlaceholders(String raw) {
        List<String> out = new ArrayList<>();
        Matcher m = ANY_PLACEHOLDER.matcher(raw);
        while (m.find()) {
            String p = m.group(1).trim();
            if (!out.contains(p)) out.add(p);
        }
        return out;
    }

    private static String robotEntityTypeName(String entityType) {
        return switch (entityType) {
            case "object_property" -> "object property";
            case "data_property" -> "data property";
            case "annotation_property" -> "annotation property";
            case "datatype" -> "datatype";
            case "individual" -> "individual";
            default -> "class";
        };
    }

    private static String localLabel(String prop) {
        int colon = prop.indexOf(':');
        return colon >= 0 ? prop.substring(colon + 1) : prop;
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
