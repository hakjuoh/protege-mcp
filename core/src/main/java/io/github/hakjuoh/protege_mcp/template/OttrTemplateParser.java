package io.github.hakjuoh.protege_mcp.template;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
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

    private static final int MAX_RECORDS = 100_000;
    private static final int MAX_COLUMNS = 1_000;
    private static final Pattern PREFIX_DEF = Pattern.compile("@prefix\\s+([a-zA-Z0-9_-]*:)\\s+<([^>]+)>\\s*\\.", Pattern.CASE_INSENSITIVE);
    private static final Pattern STOTTR_INSTANCE = Pattern.compile("([a-zA-Z0-9_:-]+|<[^>]+>)\\s*\\(([^)]*)\\)\\s*\\.", Pattern.DOTALL);
    private static final Pattern TEMPLATE_DEF = Pattern.compile(
            "(?ms)([a-zA-Z0-9_:-]+|<[^>]+>)\\s*\\[([^]]*)\\]\\s*::\\s*\\{(.*?)\\}\\s*\\.");
    private static final Pattern BODY_INSTANCE = Pattern.compile(
            "([a-zA-Z0-9_:-]+|<[^>]+>)\\s*\\(([^()]*)\\)");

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
        List<TemplateDiagnostic> diagnostics = new ArrayList<>();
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
        }
        String lower = content.toLowerCase(Locale.ROOT);
        if (lower.contains("@prefix") || content.contains(":: {")
                || content.contains("::\n{") || content.contains("::\r\n{")) {
            return true;
        }
        // A CSV/TSV value can legitimately contain text such as "ottr:Thing(x)". Only
        // treat a call as textual stOTTR when the physical line itself starts with the
        // call and the source is not a known tabular extension.
        for (String line : content.split("\\R", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#") || trimmed.isEmpty()) continue;
            if (trimmed.matches("(?:<[^>]+>|[a-zA-Z0-9_:-]+)\\s*\\(.*\\)\\s*[.,]?")) {
                return true;
            }
        }
        return false;
    }

    private static TemplateDocument parseStOttr(String content, String sourcePath, String digest,
            Map<String, String> inlinePrefixes, List<TemplateDiagnostic> diagnostics) {
        String masked = maskStOttrCommentsPreservingOffsets(content);
        // Extract prefixes
        Matcher prefixMatcher = PREFIX_DEF.matcher(masked);
        while (prefixMatcher.find()) {
            if (isInsideStringLiteral(masked, prefixMatcher.start())) {
                continue;
            }
            String pName = prefixMatcher.group(1);
            if (pName.endsWith(":")) {
                pName = pName.substring(0, pName.length() - 1);
            }
            if (inlinePrefixes.containsKey(pName)) {
                diagnostics.add(TemplateDiagnostic.error("duplicate_prefix",
                        "Prefix '" + pName + "' is declared more than once.",
                        lineNumberAt(masked, prefixMatcher.start()), 1, null, prefixMatcher.group(), null));
            } else {
                inlinePrefixes.put(pName, prefixMatcher.group(2));
            }
        }
        try (BufferedReader reader = new BufferedReader(new StringReader(masked))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                String trimmed = line.trim();
                if (trimmed.toLowerCase(Locale.ROOT).startsWith("@prefix")
                        && !PREFIX_DEF.matcher(trimmed).matches()) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_prefix",
                            "Malformed OTTR prefix declaration.", lineNumber, 1, null, trimmed, null));
                }
            }
        } catch (IOException ignored) {
        }

        // Columns for stOTTR
        List<TemplateColumn> columns = List.of(
                new TemplateColumn(0, "Template", "OTTR_TEMPLATE", TemplateDirective.ottrInstance("OTTR_TEMPLATE", "%")),
                new TemplateColumn(1, "Arguments", "OTTR_ARGS", TemplateDirective.classExpression("OTTR_ARGS", "%", ","))
        );

        List<TemplateRow> rows = new ArrayList<>();
        Map<String, TemplateDefinition> definitions = new LinkedHashMap<>();
        Matcher definitionMatcher = TEMPLATE_DEF.matcher(masked);
        while (definitionMatcher.find()) {
            if (isInsideStringLiteral(masked, definitionMatcher.start())) {
                continue;
            }
            String name = definitionMatcher.group(1).trim();
            if (definitions.containsKey(name)) {
                diagnostics.add(TemplateDiagnostic.error("duplicate_ottr_definition",
                        "OTTR template definition '" + name + "' is declared more than once.",
                        lineNumberAt(masked, definitionMatcher.start()), 1, null, name, null));
                continue;
            }
            List<String> rawParams = parseArgumentList(definitionMatcher.group(2));
            List<String> paramVars = new ArrayList<>();
            for (String rp : rawParams) {
                paramVars.add(extractParamVar(rp));
            }
            definitions.put(name, new TemplateDefinition(name, paramVars, definitionMatcher.group(3)));
        }

        List<ParsedStatement> statements = extractStatements(masked, true);
        for (ParsedStatement stmt : statements) {
            String templateName = stmt.name();
            String rawArgs = stmt.rawArgs();
            int sourceLine = lineNumberAt(content, stmt.offset());

            if (!stmt.terminated()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_stottr_statement",
                        "stOTTR instance calls must end with '.'.", sourceLine, 1,
                        null, templateName, rawArgs));
                continue;
            }

            List<String> argList = parseArgumentList(rawArgs);

            TemplateDefinition definition = definitions.get(templateName);
            if (definition == null) {
                List<TemplateCell> cells = List.of(
                        new TemplateCell(sourceLine, 1, templateName, List.of(templateName), columns.get(0)),
                        new TemplateCell(sourceLine, 2, rawArgs, argList, columns.get(1))
                );
                rows.add(new TemplateRow(sourceLine, cells));
                continue;
            }
            if (definition.parameters().size() != argList.size()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_ottr_arity",
                        "Template '" + templateName + "' received " + argList.size()
                                + " argument(s), expected " + definition.parameters().size() + ".",
                        sourceLine, 1, null, templateName, rawArgs));
                continue;
            }
            Map<String, String> bindings = new LinkedHashMap<>();
            for (int i = 0; i < argList.size(); i++) {
                bindings.put(definition.parameters().get(i), argList.get(i));
            }
            List<ParsedStatement> bodyStatements = extractStatements(definition.body(), false);
            int expanded = 0;
            for (ParsedStatement bodyStmt : bodyStatements) {
                String bodyName = bodyStmt.name();
                List<String> boundArgs = new ArrayList<>();
                for (String bodyArg : parseArgumentList(bodyStmt.rawArgs())) {
                    String trimmed = bodyArg.trim();
                    String varName = extractParamVar(trimmed);
                    String bound = bindings.get(varName);
                    if (bound == null && trimmed.startsWith("?")) {
                        diagnostics.add(TemplateDiagnostic.error("unbound_ottr_variable",
                                "Template '" + templateName + "' references unbound variable '"
                                        + trimmed + "'.",
                                sourceLine, 1, null, templateName, trimmed));
                        bound = trimmed;
                    }
                    boundArgs.add(bound == null ? trimmed : bound);
                }
                String boundRaw = String.join(", ", boundArgs);
                List<TemplateCell> cells = List.of(
                        new TemplateCell(sourceLine, 1, bodyName, List.of(bodyName), columns.get(0)),
                        new TemplateCell(sourceLine, 2, boundRaw, boundArgs, columns.get(1))
                );
                rows.add(new TemplateRow(sourceLine, cells));
                expanded++;
            }
            if (expanded == 0) {
                diagnostics.add(TemplateDiagnostic.error("unsupported_ottr_template_body",
                        "Template '" + templateName + "' has no supported instance body.",
                        sourceLine, 1, null, templateName, definition.body()));
            }
        }

        if (rows.isEmpty() && diagnostics.isEmpty()) {
            diagnostics.add(TemplateDiagnostic.error("no_ottr_instances", "No stOTTR template instances found in document.", 1, 1, null, null, null));
        }

        return new TemplateDocument(sourcePath, content, digest, TemplateProfile.OTTR_1_0, columns, rows, inlinePrefixes, diagnostics, null);
    }

    private static String maskStOttrCommentsPreservingOffsets(String content) {
        StringBuilder out = new StringBuilder(content.length());
        boolean inQuotes = false;
        char quoteChar = 0;
        boolean inIri = false;
        boolean inComment = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (inComment) {
                if (c == '\n' || c == '\r') {
                    inComment = false;
                    out.append(c);
                } else {
                    out.append(' ');
                }
                continue;
            }
            if (inQuotes) {
                out.append(c);
                if (c == '\\' && i + 1 < content.length()) {
                    out.append(content.charAt(++i));
                } else if (c == quoteChar) {
                    inQuotes = false;
                }
                continue;
            }
            if (inIri) {
                out.append(c);
                if (c == '>' || c == '\n' || c == '\r') {
                    inIri = false;
                }
                continue;
            }
            if (c == '#') {
                inComment = true;
                out.append(' ');
                continue;
            }
            if (c == '"' || c == '\'') {
                inQuotes = true;
                quoteChar = c;
            } else if (c == '<') {
                inIri = true;
            }
            out.append(c);
        }
        return out.toString();
    }

    private static boolean isInsideStringLiteral(String text, int targetOffset) {
        boolean inQuotes = false;
        char quoteChar = 0;
        for (int i = 0; i < targetOffset && i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '\\' && i + 1 < text.length()) {
                    i++;
                } else if (c == quoteChar) {
                    inQuotes = false;
                }
            } else if (c == '"' || c == '\'') {
                inQuotes = true;
                quoteChar = c;
            }
        }
        return inQuotes;
    }

    private record ParsedStatement(String name, String rawArgs, int offset, boolean terminated) {}

    private static List<ParsedStatement> extractStatements(String text, boolean requireTerminator) {
        List<ParsedStatement> result = new ArrayList<>();
        int i = 0;
        int len = text.length();
        while (i < len) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || c == ',' || c == '.' || c == ';') {
                i++;
                continue;
            }
            if (c == '#') {
                while (i < len && text.charAt(i) != '\n') i++;
                continue;
            }
            if (text.startsWith("@prefix", i)) {
                while (i < len && text.charAt(i) != '.') i++;
                if (i < len) i++;
                continue;
            }
            int nameStart = i;
            if (c == '<') {
                while (i < len && text.charAt(i) != '>') i++;
                if (i < len) i++;
            } else {
                while (i < len && !Character.isWhitespace(text.charAt(i)) && text.charAt(i) != '(' && text.charAt(i) != '[') {
                    i++;
                }
            }
            String name = text.substring(nameStart, i).trim();
            while (i < len && Character.isWhitespace(text.charAt(i))) i++;

            if (i < len && text.charAt(i) == '[') {
                // skip template definition [ ... ] :: { ... } .
                int braceDepth = 0;
                boolean foundOpenBrace = false;
                boolean inDefQuotes = false;
                char defQuoteChar = 0;
                while (i < len) {
                    char bc = text.charAt(i);
                    if (inDefQuotes) {
                        if (bc == '\\' && i + 1 < len) {
                            i += 2;
                            continue;
                        }
                        if (bc == defQuoteChar) {
                            inDefQuotes = false;
                        }
                    } else if (bc == '"' || bc == '\'') {
                        inDefQuotes = true;
                        defQuoteChar = bc;
                    } else if (bc == '{') {
                        braceDepth++;
                        foundOpenBrace = true;
                    } else if (bc == '}') {
                        braceDepth--;
                        if (foundOpenBrace && braceDepth == 0) {
                            i++;
                            while (i < len && (Character.isWhitespace(text.charAt(i)) || text.charAt(i) == '.')) i++;
                            break;
                        }
                    }
                    i++;
                }
                continue;
            }

            if (i < len && text.charAt(i) == '(') {
                int argStart = i + 1;
                int parenDepth = 1;
                boolean inQuotes = false;
                char quoteChar = 0;
                i++;
                while (i < len && parenDepth > 0) {
                    char ac = text.charAt(i);
                    if (inQuotes) {
                        if (ac == quoteChar && (i == 0 || text.charAt(i - 1) != '\\')) {
                            inQuotes = false;
                        }
                    } else if (ac == '"' || ac == '\'') {
                        inQuotes = true;
                        quoteChar = ac;
                    } else if (ac == '(') {
                        parenDepth++;
                    } else if (ac == ')') {
                        parenDepth--;
                    }
                    i++;
                }
                int argEnd = i - 1;
                String rawArgs = argEnd >= argStart ? text.substring(argStart, argEnd).trim() : "";
                if (!name.isEmpty()) {
                    while (i < len && Character.isWhitespace(text.charAt(i))) i++;
                    boolean terminated = i < len && text.charAt(i) == '.';
                    if (terminated) i++;
                    result.add(new ParsedStatement(name, rawArgs, nameStart,
                            !requireTerminator || terminated));
                }
                while (i < len && (Character.isWhitespace(text.charAt(i)) || text.charAt(i) == ',')) {
                    i++;
                }
            } else {
                i++;
            }
        }
        return result;
    }

    private static String extractParamVar(String param) {
        if (param == null) return "";
        Matcher m = Pattern.compile("(\\?[a-zA-Z0-9_]+)").matcher(param);
        if (m.find()) {
            return m.group(1);
        }
        return param.trim();
    }

    private static TemplateDocument parseTabularOttr(String content, String sourcePath, String digest,
            Map<String, String> inlinePrefixes, List<TemplateDiagnostic> diagnostics) {
        CSVFormat csvFormat = detectFormat(content, sourcePath);
        List<CSVRecord> records = new ArrayList<>();
        try (CSVParser parser = CSVParser.parse(new StringReader(content), csvFormat)) {
            for (CSVRecord record : parser) {
                if (records.size() >= MAX_RECORDS) {
                    diagnostics.add(TemplateDiagnostic.error("row_limit_exceeded",
                            "Template exceeds the maximum of " + MAX_RECORDS + " records.",
                            lineNumberAt(content, record.getCharacterPosition()), 1, null, null, null));
                    break;
                }
                if (record.size() > MAX_COLUMNS) {
                    diagnostics.add(TemplateDiagnostic.error("column_limit_exceeded",
                            "Template exceeds the maximum of " + MAX_COLUMNS + " columns.",
                            lineNumberAt(content, record.getCharacterPosition()), 1, null, null, null));
                    break;
                }
                if (isBlankRecord(record)) {
                    continue;
                }
                records.add(record);
            }
        } catch (IOException e) {
            diagnostics.add(TemplateDiagnostic.error("malformed_csv", "Failed to parse tabular OTTR: " + e.getMessage(), 1, 1, null, null, null));
            return new TemplateDocument(sourcePath, content, digest, TemplateProfile.OTTR_1_0, List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        List<CSVRecord> nonComment = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new StringReader(content))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                String trimmed = line.trim();
                if (trimmed.startsWith("#")) {
                    parsePrefixComment(trimmed, inlinePrefixes, diagnostics, lineNumber);
                    continue;
                }
            }
        } catch (IOException ignored) {
        }
        nonComment.addAll(records);

        if (nonComment.size() < 2) {
            diagnostics.add(TemplateDiagnostic.error("missing_tabular_ottr_headers",
                    "Tabular OTTR requires at least 2 header rows (Row 1: Template IRI/name, Row 2: parameters).", 1, 1, null, null, null));
            return new TemplateDocument(sourcePath, content, digest, TemplateProfile.OTTR_1_0, List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        CSVRecord headerRecord = nonComment.get(0);
        CSVRecord paramRecord = nonComment.get(1);

        String templateName = headerRecord.get(0).trim();
        List<TemplateColumn> columns = new ArrayList<>();

        for (int i = 0; i < paramRecord.size(); i++) {
            String paramName = paramRecord.get(i).trim();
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
            CSVRecord record = nonComment.get(r);
            int offset = (int) Math.max(0, Math.min(content.length(), record.getCharacterPosition()));
            while (offset < content.length()
                    && (content.charAt(offset) == '\r' || content.charAt(offset) == '\n')) {
                offset++;
            }
            int lineNumber = lineNumberAt(content, offset);
            if (record.size() > columns.size()) {
                diagnostics.add(TemplateDiagnostic.error("data_column_mismatch",
                        "Tabular OTTR data row has more arguments than the parameter row.",
                        lineNumber, columns.size() + 1, null, templateName, null));
            }
            List<TemplateCell> cells = new ArrayList<>();
            for (int c = 0; c < columns.size(); c++) {
                String val = c < record.size() ? record.get(c) : "";
                cells.add(new TemplateCell(lineNumber,
                        c + 1, val, List.of(val), columns.get(c)));
            }
            rows.add(new TemplateRow(lineNumber, cells));
        }

        return new TemplateDocument(sourcePath, content, digest, TemplateProfile.OTTR_1_0, columns, rows, inlinePrefixes, diagnostics, templateName);
    }

    private static List<String> parseArgumentList(String raw) {
        List<String> args = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return args;
        }
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        char quoteChar = 0;
        int angleDepth = 0;
        int parenDepth = 0;

        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (inQuotes) {
                current.append(c);
                if (c == quoteChar && (i == 0 || raw.charAt(i - 1) != '\\')) {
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

    private static CSVFormat detectFormat(String content, String path) {
        String lower = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".tsv") || lower.endsWith(".tab")) {
            return CSVFormat.TDF.builder().setCommentMarker('#').setIgnoreEmptyLines(true).build();
        }
        return CSVFormat.DEFAULT.builder().setCommentMarker('#').setIgnoreEmptyLines(true).build();
    }

    private static String computeSha256(String content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm missing", e);
        }
    }

    private static int lineNumberAt(String content, long characterPosition) {
        int offset = (int) Math.max(0, Math.min((long) content.length(), characterPosition));
        int line = 1;
        for (int i = 0; i < offset; i++) {
            if (content.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    /** The intentionally small OTTR definition subset supported by this compiler. */
    private record TemplateDefinition(String name, List<String> parameters, String body) { }
}
