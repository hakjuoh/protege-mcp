package io.github.hakjuoh.protege_mcp.template;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Parser for Reasonable Ontology Templates (OTTR 1.0 profile).
 *
 * <p>Supports:
 * <ul>
 *   <li>Tabular OTTR instance tables (Row 1: Template IRI, Row 2: Parameters, Rows 3..N: Argument rows)</li>
 *   <li>stOTTR textual syntax (Prefixes, Template Definitions, and Instance calls)</li>
 * </ul>
 */
public final class OttrTemplateParser {

    private static final Pattern PREFIX_DEF = Pattern.compile("@prefix\\s+([a-zA-Z0-9_-]*:)\\s+<([^>]+)>\\s*\\.", Pattern.CASE_INSENSITIVE);
    private static final Pattern PARAM_VAR_PATTERN = Pattern.compile("(\\?[a-zA-Z0-9_]+)");

    public static TemplateDocument parse(byte[] rawBytes, String sourcePath) {
        TemplateSource.Decoded decoded = TemplateSource.decode(rawBytes);
        if (!decoded.validUtf8()) {
            return TemplateSource.invalidEncodingDocument(
                    sourcePath, TemplateProfile.OTTR_1_0, decoded.rawDigest(), decoded.errorMessage());
        }
        return parseDecoded(decoded.text(), sourcePath, decoded.rawDigest());
    }

    public static TemplateDocument parse(String content, String sourcePath) {
        String safeContent = content == null ? "" : content;
        String digest = TemplateSource.sha256Hex(safeContent.getBytes(StandardCharsets.UTF_8));
        return parseDecoded(safeContent, sourcePath, digest);
    }

    private static TemplateDocument parseDecoded(String rawContent, String sourcePath, String digest) {
        String safeContent = TemplateSource.stripLeadingBom(rawContent);
        List<TemplateDiagnostic> diagnostics = TemplateLimits.newBoundedDiagnostics();
        Map<String, String> inlinePrefixes = new LinkedHashMap<>();

        if (safeContent.trim().isEmpty()) {
            diagnostics.add(TemplateDiagnostic.error("empty_template", "Template content is empty.", 0, 0, null, null, null));
            return new TemplateDocument(sourcePath, safeContent, digest, TemplateProfile.OTTR_1_0, List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        // Check if content is stOTTR (contains @prefix or template instance calls like ex:Template(arg1, arg2))
        if (isTextualStOttr(safeContent, sourcePath)) {
            return parseStOttr(safeContent, sourcePath, digest, inlinePrefixes, diagnostics);
        }

        return parseTabularOttr(safeContent, sourcePath, digest, inlinePrefixes, diagnostics);
    }

    private static boolean isTextualStOttr(String content, String sourcePath) {
        if (sourcePath != null) {
            String lower = sourcePath.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".stottr") || lower.endsWith(".ottr")) {
                return true;
            }
            if (lower.endsWith(".csv") || lower.endsWith(".tsv") || lower.endsWith(".tab")) {
                return false;
            }
        }
        String lower = content.toLowerCase(Locale.ROOT);
        if (lower.contains("@prefix") || content.contains(":: {")
                || content.contains("::\n{") || content.contains("::\r\n{")) {
            return true;
        }
        // A CSV/TSV value can legitimately contain text such as "ottr:Thing(x)". Only
        // treat a call as textual stOTTR when the physical line itself starts with the
        // call and the source is not a known tabular extension.
        int start = 0;
        int len = content.length();
        while (start < len) {
            int nl = content.indexOf('\n', start);
            int end = nl < 0 ? len : nl;
            String trimmed = content.substring(start, end).trim();
            start = nl < 0 ? len : nl + 1;
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            if (looksLikeStOttrCallLine(trimmed)) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksLikeStOttrCallLine(String trimmed) {
        int i = 0;
        int len = trimmed.length();
        if (trimmed.startsWith("<")) {
            int close = trimmed.indexOf('>', 1);
            if (close < 0) return false;
            i = close + 1;
        } else {
            while (i < len && isNameChar(trimmed.charAt(i))) {
                i++;
            }
            if (i == 0) return false;
        }
        while (i < len && Character.isWhitespace(trimmed.charAt(i))) i++;
        if (i >= len || trimmed.charAt(i) != '(') return false;
        int end = trimmed.length();
        char last = trimmed.charAt(end - 1);
        if (last == '.' || last == ',') {
            end--;
            while (end > i && Character.isWhitespace(trimmed.charAt(end - 1))) end--;
        }
        return end > i && trimmed.charAt(end - 1) == ')';
    }

    private static boolean isNameChar(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == '_' || c == ':' || c == '-';
    }

    /**
     * stOTTR text is parsed at compile time, when the effective prefixes (standard, ontology and policy prefixes
     * plus the document's own declarations) are known; the document only carries the source text.
     */
    private static TemplateDocument parseStOttr(String content, String sourcePath, String digest,
            Map<String, String> inlinePrefixes, List<TemplateDiagnostic> diagnostics) {
        List<TemplateColumn> columns = List.of(
                new TemplateColumn(0, "Template", "OTTR_TEMPLATE", TemplateDirective.ottrInstance("OTTR_TEMPLATE", "%")),
                new TemplateColumn(1, "Arguments", "OTTR_ARGS", TemplateDirective.classExpression("OTTR_ARGS", "%", ","))
        );
        return new TemplateDocument(sourcePath, "", digest, TemplateProfile.OTTR_1_0, columns, List.of(),
                inlinePrefixes, diagnostics, null, content);
    }

    private static TemplateDocument parseTabularOttr(String content, String sourcePath, String digest,
            Map<String, String> inlinePrefixes, List<TemplateDiagnostic> diagnostics) {
        int[] lineStarts = TemplateSource.buildLineStarts(content);
        CSVFormat csvFormat = detectFormat(sourcePath);
        List<TabularRow> nonComment = new ArrayList<>();
        int totalCells = 0;
        try (CSVParser parser = CSVParser.parse(new StringReader(content), csvFormat)) {
            for (CSVRecord record : parser) {
                int offset = (int) Math.max(0, Math.min(content.length(), record.getCharacterPosition()));
                while (offset < content.length()
                        && (content.charAt(offset) == '\r' || content.charAt(offset) == '\n')) {
                    offset++;
                }
                int lineNumber = TemplateSource.lineNumberAt(lineStarts, offset);
                if (nonComment.size() >= TemplateLimits.MAX_RECORDS) {
                    diagnostics.add(TemplateDiagnostic.error("row_limit_exceeded",
                            "Template exceeds the maximum of " + TemplateLimits.MAX_RECORDS + " records.",
                            lineNumber, 1, null, null, null));
                    break;
                }
                if (record.size() > TemplateLimits.MAX_COLUMNS) {
                    diagnostics.add(TemplateDiagnostic.error("column_limit_exceeded",
                            "Template exceeds the maximum of " + TemplateLimits.MAX_COLUMNS + " columns.",
                            lineNumber, 1, null, null, null));
                    break;
                }
                if (totalCells + record.size() > TemplateLimits.MAX_TOTAL_CELLS) {
                    diagnostics.add(TemplateDiagnostic.error("cell_limit_exceeded",
                            "Template exceeds the maximum of " + TemplateLimits.MAX_TOTAL_CELLS + " total cells.",
                            lineNumber, 1, null, null, null));
                    break;
                }
                if (isBlankRecord(record)) {
                    continue;
                }
                totalCells += record.size();
                String[] values = new String[record.size()];
                for (int i = 0; i < record.size(); i++) {
                    values[i] = record.get(i);
                }
                nonComment.add(new TabularRow(lineNumber, values));
            }
        } catch (IOException | UncheckedIOException e) {
            diagnostics.add(TemplateDiagnostic.error("malformed_csv", "Failed to parse tabular OTTR: " + e.getMessage(), 1, 1, null, null, null));
            return new TemplateDocument(sourcePath, "", digest, TemplateProfile.OTTR_1_0, List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        try (BufferedReader reader = new BufferedReader(new StringReader(content))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if (trimmed.startsWith("#")) {
                    parsePrefixComment(trimmed, inlinePrefixes, diagnostics, lineNumber);
                } else {
                    break;
                }
            }
        } catch (IOException ignored) {
        }

        if (nonComment.size() < 2) {
            diagnostics.add(TemplateDiagnostic.error("missing_tabular_ottr_headers",
                    "Tabular OTTR requires at least 2 header rows (Row 1: Template IRI/name, Row 2: parameters).", 1, 1, null, null, null));
            return new TemplateDocument(sourcePath, "", digest, TemplateProfile.OTTR_1_0, List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        String[] headerValues = nonComment.get(0).values();
        String[] paramValues = nonComment.get(1).values();

        String templateName = headerValues.length > 0 ? headerValues[0].trim() : "";
        if (templateName.isEmpty()) {
            diagnostics.add(TemplateDiagnostic.error("missing_tabular_ottr_template",
                    "Tabular OTTR Row 1 cell 1 must identify the target template IRI or CURIE.",
                    nonComment.get(0).lineNumber(), 1, null, null, null));
        }
        List<TemplateColumn> columns = new ArrayList<>();
        java.util.Set<String> seenTabParams = new java.util.LinkedHashSet<>();

        for (int i = 0; i < paramValues.length; i++) {
            String paramName = paramValues[i].trim();
            if (!paramName.isEmpty() && !seenTabParams.add(paramName)) {
                diagnostics.add(TemplateDiagnostic.error("duplicate_ottr_parameter",
                        "Tabular OTTR declares duplicate parameter '" + paramName + "'.",
                        nonComment.get(1).lineNumber(), i + 1, paramName, templateName, paramName));
            }
            TemplateDirective directive;
            if (i == 0 && (paramName.equalsIgnoreCase("?iri") || paramName.equalsIgnoreCase("?id") || paramName.equalsIgnoreCase("?subject"))) {
                directive = TemplateDirective.id("ID", "%");
            } else {
                directive = TemplateDirective.classExpression(paramName, "%", null);
            }
            columns.add(new TemplateColumn(i, paramName, paramName, directive));
        }

        List<TemplateRow> rows = new ArrayList<>();
        for (int r = 2; r < nonComment.size(); r++) {
            TabularRow row = nonComment.get(r);
            String[] values = row.values();
            int lineNumber = row.lineNumber();
            if (values.length > columns.size()) {
                diagnostics.add(TemplateDiagnostic.error("data_column_mismatch",
                        "Tabular OTTR data row has more arguments than the parameter row.",
                        lineNumber, columns.size() + 1, null, templateName, null));
            }
            List<TemplateCell> cells = new ArrayList<>();
            for (int c = 0; c < columns.size(); c++) {
                String val = c < values.length ? values[c] : "";
                cells.add(new TemplateCell(lineNumber,
                        c + 1, val, List.of(val), columns.get(c)));
            }
            rows.add(new TemplateRow(lineNumber, cells));
        }

        return new TemplateDocument(sourcePath, "", digest, TemplateProfile.OTTR_1_0, columns, rows, inlinePrefixes, diagnostics, templateName);
    }

    private record TabularRow(int lineNumber, String[] values) {}

    private static List<String> parseArgumentList(String raw) {
        List<String> args = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return args;
        }
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean escaped = false;
        char quoteChar = 0;
        int angleDepth = 0;
        int parenDepth = 0;

        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (inQuotes) {
                current.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == quoteChar) {
                    inQuotes = false;
                }
            } else if (c == '"' || c == '\'') {
                inQuotes = true;
                quoteChar = c;
                current.append(c);
            } else if (c == '<') {
                angleDepth++;
                current.append(c);
            } else if (c == '>') {
                angleDepth = Math.max(0, angleDepth - 1);
                current.append(c);
            } else if (c == '(') {
                parenDepth++;
                current.append(c);
            } else if (c == ')') {
                parenDepth = Math.max(0, parenDepth - 1);
                current.append(c);
            } else if (c == ',' && angleDepth == 0 && parenDepth == 0) {
                String trimmed = current.toString().trim();
                if (!trimmed.isEmpty()) {
                    args.add(trimmed);
                }
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        String last = current.toString().trim();
        if (!last.isEmpty()) {
            args.add(last);
        }
        return args;
    }

    private static void parsePrefixComment(String line, Map<String, String> inlinePrefixes,
            List<TemplateDiagnostic> diagnostics, int lineNumber) {
        String stripped = line.substring(1).trim();
        if (stripped.toLowerCase(Locale.ROOT).startsWith("prefix ")) {
            String rest = stripped.substring(7).trim();
            int colonIdx = rest.indexOf(':');
            if (colonIdx < 0) {
                diagnostics.add(TemplateDiagnostic.error("invalid_prefix",
                        "Prefix declaration must contain a ':' delimiter.",
                        lineNumber, 1, null, line, null));
                return;
            }
            String prefix = rest.substring(0, colonIdx).trim();
            String target = rest.substring(colonIdx + 1).trim();
            if (!(target.startsWith("<") && target.endsWith(">"))) {
                diagnostics.add(TemplateDiagnostic.error("invalid_prefix",
                        "Prefix declaration IRI must be enclosed in angle brackets.",
                        lineNumber, 1, null, line, target));
                return;
            }
            target = target.substring(1, target.length() - 1);
            try {
                if (!new java.net.URI(target).isAbsolute()) throw new java.net.URISyntaxException(target, "not absolute");
            } catch (java.net.URISyntaxException e) {
                diagnostics.add(TemplateDiagnostic.error("invalid_prefix",
                        "Prefix declaration target is not an absolute IRI.",
                        lineNumber, 1, null, line, target));
                return;
            }
            if (inlinePrefixes.containsKey(prefix)) {
                diagnostics.add(TemplateDiagnostic.error("duplicate_prefix",
                        "Prefix '" + prefix + "' is declared more than once.",
                        lineNumber, 1, null, line, target));
                return;
            }
            inlinePrefixes.put(prefix, target);
        }
    }

    private static boolean isBlankRecord(CSVRecord record) {
        for (int i = 0; i < record.size(); i++) {
            String v = record.get(i);
            if (v != null && !v.trim().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static CSVFormat detectFormat(String path) {
        String lower = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".tsv") || lower.endsWith(".tab")) {
            return CSVFormat.TDF.builder().setCommentMarker('#').setIgnoreEmptyLines(true).build();
        }
        return CSVFormat.DEFAULT.builder().setCommentMarker('#').setIgnoreEmptyLines(true).build();
    }
}
