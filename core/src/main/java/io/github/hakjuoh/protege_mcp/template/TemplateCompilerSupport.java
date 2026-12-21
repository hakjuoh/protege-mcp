package io.github.hakjuoh.protege_mcp.template;

import io.github.hakjuoh.protege_mcp.contracts.FindingSeverity;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Shared prefix, IRI, literal, declaration, and deterministic plan-finalization helpers used by
 * template compilers.
 */
final class TemplateCompilerSupport {

    private static final int ABOX_WARN_MIN_INDIVIDUALS = 50;
    private static final int ABOX_WARN_MIN_AXIOMS = 200;

    private TemplateCompilerSupport() {
    }

    record ParsedLiteral(String lexicalForm, String datatype, String languageTag) {}

    static boolean hasErrorDiagnostic(List<TemplateDiagnostic> diagnostics) {
        return diagnostics.stream()
                .anyMatch(d -> d.severity() == FindingSeverity.ERROR);
    }

    static TemplateCompiler.Result finalizePlan(
            TemplateDocument document,
            Map<String, String> prefixes,
            List<Map<String, Object>> rawOperations,
            Set<String> mintedEntities,
            Map<String, String> declaredTypes,
            List<TemplateDiagnostic> diagnostics) {
        return finalizePlan(document, prefixes, rawOperations, mintedEntities, declaredTypes, diagnostics,
                document.rows().size());
    }

    static TemplateCompiler.Result finalizePlan(
            TemplateDocument document,
            Map<String, String> prefixes,
            List<Map<String, Object>> rawOperations,
            Set<String> mintedEntities,
            Map<String, String> declaredTypes,
            List<TemplateDiagnostic> diagnostics,
            int rowCount) {
        List<Map<String, Object>> sortedOps = deduplicateAndSort(rawOperations);
        Map<String, Integer> normalizedCounts = operationCounts(sortedOps);
        int axiomCount = normalizedCounts.entrySet().stream()
                .filter(e -> !"declaration".equals(e.getKey()))
                .mapToInt(Map.Entry::getValue).sum();

        boolean hasErrors = hasErrorDiagnostic(diagnostics);
        if (hasErrors) {
            sortedOps = List.of();
            normalizedCounts = Map.of();
            mintedEntities.clear();
            axiomCount = 0;
        } else {
            warnBulkAboxBoundary(normalizedCounts, declaredTypes, rowCount, diagnostics);
        }

        return new TemplateCompiler.Result(!hasErrors, document.templateDigest(), document.profile(),
                TemplateCompiler.COMPILER_VERSION,
                rowCount, mintedEntities.size(), axiomCount,
                sortedOps, normalizedCounts, mintedEntities, diagnostics, prefixes);
    }

    private static void warnBulkAboxBoundary(
            Map<String, Integer> counts,
            Map<String, String> declaredTypes,
            int rowCount,
            List<TemplateDiagnostic> diagnostics) {
        int individuals = 0;
        for (String kind : declaredTypes.values()) {
            if ("individual".equals(kind)) {
                individuals++;
            }
        }
        int aboxAxioms = counts.getOrDefault("class_assertion", 0)
                + counts.getOrDefault("object_property_assertion", 0)
                + counts.getOrDefault("data_property_assertion", 0);
        int tboxAxioms = counts.getOrDefault("subclass_of", 0)
                + counts.getOrDefault("equivalent_classes", 0)
                + counts.getOrDefault("disjoint_classes", 0)
                + counts.getOrDefault("sub_property_of", 0)
                + counts.getOrDefault("equivalent_properties", 0)
                + counts.getOrDefault("disjoint_properties", 0);
        if (aboxAxioms >= ABOX_WARN_MIN_AXIOMS
                || (individuals >= ABOX_WARN_MIN_INDIVIDUALS && aboxAxioms > tboxAxioms)) {
            diagnostics.add(TemplateDiagnostic.warning("abox_etl_recommended",
                    "Template contains bulk ABox assertions (" + individuals + " individual(s), "
                            + aboxAxioms + " instance axiom(s) across " + rowCount + " row(s)). "
                            + "Keep templates for TBox modules and small fixtures; generate large ABox graphs "
                            + "with an external ETL tool (e.g. RMLMapper, Morph-KGC, or ROBOT) and verify "
                            + "via load_ontology + write_import_lock + run_project_qc.",
                    1, 1, null, null, null));
        }
    }

    static Map<String, Object> declaration(String entityType, String iri) {
        Map<String, Object> decl = new LinkedHashMap<>();
        decl.put("op", "add");
        decl.put("axiom_type", "declaration");
        decl.put("entity_type", entityType);
        decl.put("entity", iri);
        return decl;
    }

    static String resolveIri(String raw, String template, Map<String, String> prefixes) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String val = raw.trim();
        if (template != null && !template.equals("%")) {
            val = template.replace("%", val);
        }

        if (val.startsWith("<") && val.endsWith(">")) {
            String iri = val.substring(1, val.length() - 1);
            return isAbsoluteIri(iri) ? iri : null;
        }
        if (val.startsWith("http://") || val.startsWith("https://") || val.startsWith("urn:")
                || val.startsWith("doi:")) {
            return isAbsoluteIri(val) ? val : null;
        }

        int colonIdx = val.indexOf(':');
        if (colonIdx >= 0) {
            String prefix = normalizePrefixKey(val.substring(0, colonIdx));
            String local = val.substring(colonIdx + 1);
            String base = prefixes.get(prefix);
            if (base == null) {
                base = prefixes.get(prefix + ":");
            }
            if (base != null) {
                String iri = base + local;
                return isAbsoluteIri(iri) ? iri : null;
            }
            return null;
        }

        // Bare names are not IRIs. Label lookup belongs to an ontology-aware resolver, which this
        // provider-independent compiler deliberately does not invoke; accepting the bare value
        // here would let a later planner silently mint or reinterpret it.
        String defaultBase = prefixes.get("");
        if (defaultBase == null) {
            defaultBase = prefixes.get(":");
        }
        if (defaultBase == null) {
            return null;
        }
        String iri = defaultBase + val;
        return isAbsoluteIri(iri) ? iri : null;
    }

    static boolean isAbsoluteIri(String value) {
        if (value == null || value.isBlank() || value.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        try {
            return new URI(value).isAbsolute();
        } catch (URISyntaxException e) {
            return false;
        }
    }

    static String normalizePrefixKey(String key) {
        if (key == null) {
            return "";
        }
        return key.endsWith(":") ? key.substring(0, key.length() - 1) : key;
    }

    static void mergePrefixes(Map<String, String> target, Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> e : source.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                target.put(normalizePrefixKey(e.getKey()), e.getValue());
            }
        }
    }

    static boolean applyLiteralMetadata(
            Map<String, Object> op,
            ParsedLiteral lit,
            String raw,
            Map<String, String> prefixes,
            List<TemplateDiagnostic> diagnostics,
            int rowNum,
            int colNum,
            String header,
            String directive) {
        if (lit.datatype() != null) {
            String datatype = resolveIri(lit.datatype(), "%", prefixes);
            if (!isAbsoluteIri(datatype)) {
                diagnostics.add(TemplateDiagnostic.error("unresolved_datatype",
                        "Unresolved literal datatype '" + lit.datatype() + "'.",
                        rowNum, colNum, header, directive, raw));
                return false;
            }
            op.put("datatype", datatype);
        }
        if (lit.languageTag() != null) {
            if (!TemplateCompiler.isValidLanguageTag(lit.languageTag())) {
                diagnostics.add(TemplateDiagnostic.error("invalid_language_tag",
                        "Invalid literal language tag '" + lit.languageTag() + "'.",
                        rowNum, colNum, header, directive, raw));
                return false;
            }
            op.put("lang", lit.languageTag());
        }
        return true;
    }

    static ParsedLiteral parseLiteralStrict(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("<")) {
            return null;
        }
        if (trimmed.startsWith("\"") || trimmed.startsWith("'")) {
            char quote = trimmed.charAt(0);
            StringBuilder lexical = new StringBuilder();
            int closeIdx = -1;
            for (int i = 1; i < trimmed.length(); i++) {
                char c = trimmed.charAt(i);
                if (c == '\\' && i + 1 < trimmed.length()) {
                    char next = trimmed.charAt(++i);
                    switch (next) {
                        case 'n' -> lexical.append('\n');
                        case 'r' -> lexical.append('\r');
                        case 't' -> lexical.append('\t');
                        default -> lexical.append(next);
                    }
                    continue;
                }
                if (c == quote) {
                    closeIdx = i;
                    break;
                }
                lexical.append(c);
            }
            if (closeIdx < 0) {
                return null;
            }
            String suffix = trimmed.substring(closeIdx + 1).trim();
            if (suffix.isEmpty()) {
                return new ParsedLiteral(lexical.toString(), null, null);
            }
            if (suffix.startsWith("^^")) {
                String dt = suffix.substring(2).trim();
                if (dt.isEmpty() || dt.contains("@") || dt.contains("^^")) {
                    return null;
                }
                return new ParsedLiteral(lexical.toString(), dt, null);
            }
            if (suffix.startsWith("@")) {
                String lang = suffix.substring(1).trim();
                if (lang.isEmpty() || lang.contains("^^")) {
                    return null;
                }
                return new ParsedLiteral(lexical.toString(), null, lang);
            }
            return null;
        }
        if (trimmed.matches("[-+]?\\d+(?:\\.\\d+)?")
                || trimmed.equalsIgnoreCase("true") || trimmed.equalsIgnoreCase("false")) {
            return new ParsedLiteral(trimmed, null, null);
        }
        int dtIndex = trimmed.indexOf("^^");
        if (dtIndex > 0) {
            String lexical = trimmed.substring(0, dtIndex).trim();
            String dt = trimmed.substring(dtIndex + 2).trim();
            if (!lexical.isEmpty() && !dt.isEmpty() && !dt.contains("@") && !dt.contains("^^")) {
                return new ParsedLiteral(lexical, dt, null);
            }
            return null;
        }
        int atIndex = trimmed.lastIndexOf('@');
        if (atIndex > 0 && !trimmed.contains("://") && !trimmed.substring(0, atIndex).contains(":")) {
            String lexical = trimmed.substring(0, atIndex).trim();
            String lang = trimmed.substring(atIndex + 1).trim();
            if (!lexical.isEmpty() && !lang.contains("@")
                    && trimmed.substring(atIndex).matches("@[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*$")) {
                return new ParsedLiteral(lexical, null, lang);
            }
        }
        return null;
    }

    static void incrementCount(Map<String, Integer> counts, String type) {
        counts.put(type, counts.getOrDefault(type, 0) + 1);
    }

    private static Map<String, Integer> operationCounts(List<Map<String, Object>> operations) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Map<String, Object> operation : operations) {
            incrementCount(counts, String.valueOf(operation.get("axiom_type")));
        }
        return counts;
    }

    private static List<Map<String, Object>> deduplicateAndSort(List<Map<String, Object>> ops) {
        // Group declarations first, then other axioms
        List<Map<String, Object>> declarations = new ArrayList<>();
        List<Map<String, Object>> others = new ArrayList<>();
        Set<String> seenSignatures = new LinkedHashSet<>();

        for (Map<String, Object> op : ops) {
            String sig = opSignature(op);
            if (seenSignatures.add(sig)) {
                if ("declaration".equals(op.get("axiom_type"))) {
                    declarations.add(op);
                } else {
                    others.add(op);
                }
            }
        }

        declarations.sort(Comparator.<Map<String, Object>, String>comparing(m -> String.valueOf(m.get("entity")))
                .thenComparing(m -> String.valueOf(m.get("entity_type"))));
        others.sort((a, b) -> {
            String subA = String.valueOf(a.getOrDefault("subject", a.getOrDefault("sub", a.getOrDefault("individual", ""))));
            String subB = String.valueOf(b.getOrDefault("subject", b.getOrDefault("sub", b.getOrDefault("individual", ""))));
            int cmp = subA.compareTo(subB);
            if (cmp != 0) {
                return cmp;
            }
            String typeA = String.valueOf(a.get("axiom_type"));
            String typeB = String.valueOf(b.get("axiom_type"));
            cmp = typeA.compareTo(typeB);
            if (cmp != 0) {
                return cmp;
            }
            return opSignature(a).compareTo(opSignature(b));
        });

        List<Map<String, Object>> result = new ArrayList<>(declarations.size() + others.size());
        result.addAll(declarations);
        result.addAll(others);
        return result;
    }

    private static String opSignature(Map<String, Object> op) {
        List<String> keys = new ArrayList<>(op.keySet());
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            String k = keys.get(i);
            sb.append(k).append("=").append(canonicalValue(op.get(k)));
        }
        sb.append("}");
        return sb.toString();
    }

    private static String canonicalValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            List<String> keys = map.keySet().stream().map(String::valueOf).sorted().toList();
            StringBuilder result = new StringBuilder("{");
            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) {
                    result.append(", ");
                }
                String key = keys.get(i);
                result.append(key).append("=").append(canonicalValue(map.get(key)));
            }
            return result.append('}').toString();
        }
        if (value instanceof List<?> list) {
            return list.stream().map(TemplateCompilerSupport::canonicalValue)
                    .collect(Collectors.joining(", ", "[", "]"));
        }
        if (value instanceof Set<?> set) {
            return set.stream().map(TemplateCompilerSupport::canonicalValue).sorted()
                    .collect(Collectors.joining(", ", "[", "]"));
        }
        return String.valueOf(value);
    }
}
