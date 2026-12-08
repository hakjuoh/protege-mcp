package io.github.hakjuoh.protege_mcp.template;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.net.URI;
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

    private static final int MAX_DEFINITIONS = 1_000;
    private static final int MAX_PARAMS_PER_DEF = 100;
    private static final int MAX_BODY_STATEMENTS = 1_000;
    private static final int MAX_EXPANDED_ROWS = 10_000;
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

    private static TemplateDocument parseStOttr(String content, String sourcePath, String digest,
            Map<String, String> inlinePrefixes, List<TemplateDiagnostic> diagnostics) {
        String masked = maskStOttrCommentsPreservingOffsets(content);
        int[] lineStarts = TemplateSource.buildLineStarts(masked);

        // Columns for stOTTR
        List<TemplateColumn> columns = List.of(
                new TemplateColumn(0, "Template", "OTTR_TEMPLATE", TemplateDirective.ottrInstance("OTTR_TEMPLATE", "%")),
                new TemplateColumn(1, "Arguments", "OTTR_ARGS", TemplateDirective.classExpression("OTTR_ARGS", "%", ","))
        );

        Map<String, TemplateDefinition> definitions = new LinkedHashMap<>();
        List<ParsedStatement> statements = new ArrayList<>();
        scanStOttrTopLevel(masked, lineStarts, inlinePrefixes, definitions, statements, diagnostics);

        List<TemplateRow> rows = new ArrayList<>();
        for (ParsedStatement stmt : statements) {
            if (rows.size() >= MAX_EXPANDED_ROWS) {
                diagnostics.add(TemplateDiagnostic.error("ottr_expansion_limit_exceeded",
                        "stOTTR expansion exceeds the maximum of " + MAX_EXPANDED_ROWS + " rows.",
                        TemplateSource.lineNumberAt(lineStarts, stmt.offset()), 1, null, stmt.name(), null));
                break;
            }
            String templateName = stmt.name();
            String rawArgs = stmt.rawArgs();
            int sourceLine = TemplateSource.lineNumberAt(lineStarts, stmt.offset());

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
            int expanded = 0;
            for (ParsedStatement bodyStmt : definition.bodyStatements()) {
                if (rows.size() >= MAX_EXPANDED_ROWS) {
                    diagnostics.add(TemplateDiagnostic.error("ottr_expansion_limit_exceeded",
                            "stOTTR expansion exceeds the maximum of " + MAX_EXPANDED_ROWS + " rows.",
                            sourceLine, 1, null, templateName, null));
                    break;
                }
                String bodyName = bodyStmt.name();
                List<String> boundArgs = new ArrayList<>();
                for (String bodyArg : parseArgumentList(bodyStmt.rawArgs())) {
                    String trimmed = bodyArg.trim();
                    boundArgs.add(substituteBodyArg(trimmed, bindings, diagnostics, templateName, sourceLine));
                }
                String boundRaw = String.join(", ", boundArgs);
                List<TemplateCell> cells = List.of(
                        new TemplateCell(sourceLine, 1, bodyName, List.of(bodyName), columns.get(0)),
                        new TemplateCell(sourceLine, 2, boundRaw, boundArgs, columns.get(1))
                );
                rows.add(new TemplateRow(sourceLine, cells));
                expanded++;
            }
            if (expanded == 0 && rows.size() < MAX_EXPANDED_ROWS) {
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

    private record ParsedStatement(String name, String rawArgs, int offset, boolean terminated) {}

    private static void scanStOttrTopLevel(
            String text,
            int[] lineStarts,
            Map<String, String> inlinePrefixes,
            Map<String, TemplateDefinition> definitions,
            List<ParsedStatement> statements,
            List<TemplateDiagnostic> diagnostics) {
        int i = 0;
        int len = text.length();
        while (i < len) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || c == ',' || c == '.' || c == ';') {
                i++;
                continue;
            }
            if ((c == '@') && i + 7 <= len && text.regionMatches(true, i, "@prefix", 0, 7)
                    && (i + 7 == len || Character.isWhitespace(text.charAt(i + 7)))) {
                int pStart = i;
                int pEnd = scanToStatementDot(text, i);
                String decl = text.substring(pStart, pEnd).trim();
                int lineNumber = TemplateSource.lineNumberAt(lineStarts, pStart);
                Matcher pm = PREFIX_DEF.matcher(decl);
                if (!pm.matches()) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_prefix",
                            "Malformed OTTR prefix declaration.", lineNumber, 1, null, decl, null));
                } else {
                    String pName = pm.group(1);
                    if (pName.endsWith(":")) {
                        pName = pName.substring(0, pName.length() - 1);
                    }
                    String pIri = pm.group(2);
                    boolean validAbsoluteIri = false;
                    try {
                        URI parsed = URI.create(pIri);
                        validAbsoluteIri = parsed.isAbsolute() && parsed.getScheme() != null
                                && !parsed.getScheme().isBlank();
                    } catch (IllegalArgumentException ignored) {
                        validAbsoluteIri = false;
                    }
                    if (!validAbsoluteIri) {
                        diagnostics.add(TemplateDiagnostic.error("invalid_prefix",
                                "OTTR @prefix IRI must be a valid absolute URI: '" + pIri + "'.",
                                lineNumber, 1, null, decl, pIri));
                    } else if (inlinePrefixes.containsKey(pName)) {
                        diagnostics.add(TemplateDiagnostic.error("duplicate_prefix",
                                "Prefix '" + pName + "' is declared more than once.",
                                lineNumber, 1, null, decl, null));
                    } else {
                        inlinePrefixes.put(pName, pIri);
                    }
                }
                i = pEnd;
                continue;
            }
            int nameStart = i;
            if (c == '<') {
                i++;
                while (i < len && text.charAt(i) != '>' && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
                    i++;
                }
                if (i < len && text.charAt(i) == '>') {
                    i++;
                }
            } else {
                while (i < len && !Character.isWhitespace(text.charAt(i))
                        && text.charAt(i) != '(' && text.charAt(i) != '[') {
                    i++;
                }
            }
            String name = text.substring(nameStart, i).trim();
            while (i < len && Character.isWhitespace(text.charAt(i))) {
                i++;
            }

            if (i < len && text.charAt(i) == '[') {
                int defLine = TemplateSource.lineNumberAt(lineStarts, nameStart);
                int paramStart = i + 1;
                int paramClose = scanBalanced(text, i, '[', ']');
                if (paramClose >= len) {
                    diagnostics.add(TemplateDiagnostic.error("malformed_ottr_definition",
                            "Unclosed parameter list '[' in OTTR template definition '" + name + "'.",
                            defLine, 1, null, name, null));
                    i = len;
                    continue;
                }
                String rawParamsText = paramClose > paramStart ? text.substring(paramStart, paramClose) : "";
                i = paramClose + 1;
                while (i < len && Character.isWhitespace(text.charAt(i))) {
                    i++;
                }
                if (i + 1 < len && text.charAt(i) == ':' && text.charAt(i + 1) == ':') {
                    i += 2;
                    while (i < len && Character.isWhitespace(text.charAt(i))) {
                        i++;
                    }
                    if (i < len && text.charAt(i) == '{') {
                        int bodyStart = i + 1;
                        int bodyClose = scanBalanced(text, i, '{', '}');
                        if (bodyClose >= len) {
                            diagnostics.add(TemplateDiagnostic.error("malformed_ottr_definition",
                                    "Unclosed template body '{' in OTTR template definition '" + name + "'.",
                                    defLine, 1, null, name, null));
                            i = len;
                            continue;
                        }
                        String body = bodyClose > bodyStart ? text.substring(bodyStart, bodyClose) : "";
                        i = bodyClose + 1;
                        while (i < len && Character.isWhitespace(text.charAt(i))) {
                            i++;
                        }
                        boolean terminated = i < len && text.charAt(i) == '.';
                        if (terminated) {
                            i++;
                        }
                        if (!terminated || name.isEmpty()) {
                            diagnostics.add(TemplateDiagnostic.error("malformed_ottr_definition",
                                    "OTTR template definition '" + name + "' must end with '.'.",
                                    defLine, 1, null, name, null));
                        } else {
                            if (definitions.size() >= MAX_DEFINITIONS) {
                                diagnostics.add(TemplateDiagnostic.error("ottr_expansion_limit_exceeded",
                                        "stOTTR template definitions exceed maximum of " + MAX_DEFINITIONS + ".",
                                        defLine, 1, null, name, null));
                            } else if (definitions.containsKey(name)) {
                                diagnostics.add(TemplateDiagnostic.error("duplicate_ottr_definition",
                                        "OTTR template definition '" + name + "' is declared more than once.",
                                        defLine, 1, null, name, null));
                            } else {
                                List<String> rawParams = parseArgumentList(rawParamsText);
                                if (rawParams.size() > MAX_PARAMS_PER_DEF) {
                                    diagnostics.add(TemplateDiagnostic.error("ottr_expansion_limit_exceeded",
                                            "Template '" + name + "' exceeds maximum of " + MAX_PARAMS_PER_DEF + " parameters.",
                                            defLine, 1, null, name, null));
                                } else {
                                    List<String> paramVars = new ArrayList<>(rawParams.size());
                                    java.util.Set<String> seenParams = new java.util.LinkedHashSet<>();
                                    boolean paramError = false;
                                    for (String rp : rawParams) {
                                        String pv = extractParamVar(rp);
                                        if (pv.isEmpty()) {
                                            diagnostics.add(TemplateDiagnostic.error("malformed_ottr_definition",
                                                    "Template '" + name + "' parameter '" + rp
                                                            + "' must name a variable starting with '?'.",
                                                    defLine, 1, null, name, rp));
                                            paramError = true;
                                        } else if (!seenParams.add(pv)) {
                                            diagnostics.add(TemplateDiagnostic.error("duplicate_ottr_parameter",
                                                    "Template '" + name + "' declares duplicate parameter '" + pv + "'.",
                                                    defLine, 1, null, name, pv));
                                            paramError = true;
                                        }
                                        paramVars.add(pv);
                                    }
                                    List<ParsedStatement> bodyStmts = extractBodyStatements(
                                            body, MAX_BODY_STATEMENTS, diagnostics, name, defLine);
                                    if (!paramError) {
                                        warnUnusedOttrParameters(name, paramVars, bodyStmts, defLine, diagnostics);
                                    }
                                    definitions.put(name, new TemplateDefinition(name, paramVars, body, bodyStmts));
                                }
                            }
                        }
                    } else {
                        diagnostics.add(TemplateDiagnostic.error("malformed_ottr_definition",
                                "Expected '{' after '::' in OTTR template definition '" + name + "'.",
                                defLine, 1, null, name, null));
                    }
                } else {
                    diagnostics.add(TemplateDiagnostic.error("malformed_ottr_definition",
                            "Expected '::' after parameter list in OTTR template definition '" + name + "'.",
                            defLine, 1, null, name, null));
                }
                continue;
            }

            if (i < len && text.charAt(i) == '(') {
                if (statements.size() >= MAX_EXPANDED_ROWS) {
                    diagnostics.add(TemplateDiagnostic.error("row_limit_exceeded",
                            "stOTTR statements exceed maximum of " + MAX_EXPANDED_ROWS + ".",
                            TemplateSource.lineNumberAt(lineStarts, nameStart), 1, null, name, null));
                    break;
                }
                int argStart = i + 1;
                int argClose = scanBalanced(text, i, '(', ')');
                String rawArgs = argClose > argStart ? text.substring(argStart, argClose).trim() : "";
                i = argClose < len ? argClose + 1 : len;
                if (!name.isEmpty()) {
                    while (i < len && Character.isWhitespace(text.charAt(i))) {
                        i++;
                    }
                    boolean terminated = i < len && text.charAt(i) == '.';
                    if (terminated) {
                        i++;
                    }
                    statements.add(new ParsedStatement(name, rawArgs, nameStart, terminated));
                }
                while (i < len && (Character.isWhitespace(text.charAt(i)) || text.charAt(i) == ',')) {
                    i++;
                }
            } else {
                diagnostics.add(TemplateDiagnostic.error("malformed_stottr_syntax",
                        "Unexpected top-level stOTTR token '" + (name.isEmpty() ? String.valueOf(text.charAt(i)) : name) + "'.",
                        TemplateSource.lineNumberAt(lineStarts, nameStart), 1, null, name.isEmpty() ? null : name, null));
                if (i == nameStart) {
                    i++;
                }
            }
        }
    }

    private static void warnUnusedOttrParameters(String templateName, List<String> paramVars,
            List<ParsedStatement> bodyStmts, int defLine, List<TemplateDiagnostic> diagnostics) {
        java.util.Set<String> usedVars = new java.util.LinkedHashSet<>();
        for (ParsedStatement stmt : bodyStmts) {
            Matcher m = PARAM_VAR_PATTERN.matcher(stmt.rawArgs());
            while (m.find()) {
                usedVars.add(m.group(1));
            }
        }
        for (String param : paramVars) {
            if (!param.isEmpty() && !usedVars.contains(param)) {
                diagnostics.add(TemplateDiagnostic.warning("unused_ottr_parameter",
                        "OTTR template '" + templateName + "' declares unused parameter '" + param + "'.",
                        defLine, 1, param, templateName, param));
            }
        }
    }

    private static List<ParsedStatement> extractBodyStatements(String text, int maxStatements,
            List<TemplateDiagnostic> diagnostics, String templateName, int defLine) {
        List<ParsedStatement> result = new ArrayList<>();
        int i = 0;
        int len = text.length();
        while (i < len) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || c == ',' || c == '.' || c == ';') {
                i++;
                continue;
            }
            if (result.size() >= maxStatements) {
                diagnostics.add(TemplateDiagnostic.error("ottr_expansion_limit_exceeded",
                        "Template '" + templateName + "' body exceeds maximum of " + maxStatements + " statements.",
                        defLine, 1, null, templateName, null));
                break;
            }
            int nameStart = i;
            if (c == '<') {
                i++;
                while (i < len && text.charAt(i) != '>' && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
                    i++;
                }
                if (i < len && text.charAt(i) == '>') {
                    i++;
                }
            } else {
                while (i < len && !Character.isWhitespace(text.charAt(i))
                        && text.charAt(i) != '(' && text.charAt(i) != '[') {
                    i++;
                }
            }
            String name = text.substring(nameStart, i).trim();
            while (i < len && Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            if (i < len && text.charAt(i) == '(') {
                int argStart = i + 1;
                int argClose = scanBalanced(text, i, '(', ')');
                String rawArgs = argClose > argStart ? text.substring(argStart, argClose).trim() : "";
                i = argClose < len ? argClose + 1 : len;
                if (!name.isEmpty()) {
                    result.add(new ParsedStatement(name, rawArgs, nameStart, true));
                }
                while (i < len && (Character.isWhitespace(text.charAt(i)) || text.charAt(i) == ',')) {
                    i++;
                }
            } else if (i == nameStart) {
                i++;
            }
        }
        return result;
    }

    private static int scanToStatementDot(String text, int start) {
        int i = start;
        int len = text.length();
        boolean inQuotes = false;
        char quoteChar = 0;
        boolean inIri = false;
        while (i < len) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '\\' && i + 1 < len) {
                    i += 2;
                    continue;
                }
                if (c == quoteChar) {
                    inQuotes = false;
                }
            } else if (inIri) {
                if (c == '>' || c == '\n' || c == '\r') {
                    inIri = false;
                }
            } else {
                if (c == '"' || c == '\'') {
                    inQuotes = true;
                    quoteChar = c;
                } else if (c == '<') {
                    inIri = true;
                } else if (c == '.') {
                    return i + 1;
                } else if (c == '\n' || c == '\r') {
                    return i;
                }
            }
            i++;
        }
        return len;
    }

    private static int scanBalanced(String text, int openIndex, char openChar, char closeChar) {
        int i = openIndex + 1;
        int len = text.length();
        int depth = 1;
        boolean inQuotes = false;
        char quoteChar = 0;
        boolean inIri = false;
        while (i < len) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '\\' && i + 1 < len) {
                    i += 2;
                    continue;
                }
                if (c == quoteChar) {
                    inQuotes = false;
                }
            } else if (inIri) {
                if (c == '>' || c == '\n' || c == '\r') {
                    inIri = false;
                }
            } else {
                if (c == '"' || c == '\'') {
                    inQuotes = true;
                    quoteChar = c;
                } else if (c == '<') {
                    inIri = true;
                } else if (c == openChar) {
                    depth++;
                } else if (c == closeChar) {
                    depth--;
                    if (depth == 0) {
                        return i;
                    }
                }
            }
            i++;
        }
        return len;
    }

    private static String substituteBodyArg(String trimmed, Map<String, String> bindings,
            List<TemplateDiagnostic> diagnostics, String templateName, int sourceLine) {
        if (trimmed.isEmpty()) {
            return trimmed;
        }
        if (trimmed.startsWith("?") && trimmed.length() > 1 && trimmed.substring(1).matches("[A-Za-z0-9_]+")) {
            String bound = bindings.get(trimmed);
            if (bound == null) {
                diagnostics.add(TemplateDiagnostic.error("unbound_ottr_variable",
                        "Template '" + templateName + "' references unbound variable '" + trimmed + "'.",
                        sourceLine, 1, null, templateName, trimmed));
                return trimmed;
            }
            return bound;
        }
        StringBuilder out = new StringBuilder(trimmed.length());
        boolean inQuotes = false;
        char quoteChar = 0;
        boolean escaped = false;
        boolean inIri = false;
        int i = 0;
        int len = trimmed.length();
        while (i < len) {
            char c = trimmed.charAt(i);
            if (inQuotes) {
                out.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == quoteChar) {
                    inQuotes = false;
                }
                i++;
                continue;
            }
            if (inIri) {
                out.append(c);
                if (c == '>' || c == '\n' || c == '\r') {
                    inIri = false;
                }
                i++;
                continue;
            }
            if (c == '"' || c == '\'') {
                inQuotes = true;
                quoteChar = c;
                out.append(c);
                i++;
                continue;
            }
            if (c == '<') {
                inIri = true;
                out.append(c);
                i++;
                continue;
            }
            if (c == '?' && (i == 0 || (!Character.isLetterOrDigit(trimmed.charAt(i - 1)) && trimmed.charAt(i - 1) != '_'))
                    && i + 1 < len && (Character.isLetterOrDigit(trimmed.charAt(i + 1)) || trimmed.charAt(i + 1) == '_')) {
                int j = i + 1;
                while (j < len && (Character.isLetterOrDigit(trimmed.charAt(j)) || trimmed.charAt(j) == '_')) {
                    j++;
                }
                String varToken = trimmed.substring(i, j);
                String bound = bindings.get(varToken);
                if (bound == null) {
                    diagnostics.add(TemplateDiagnostic.error("unbound_ottr_variable",
                            "Template '" + templateName + "' references unbound variable '" + varToken + "'.",
                            sourceLine, 1, null, templateName, varToken));
                    out.append(varToken);
                } else {
                    out.append(bound);
                }
                i = j;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static String extractParamVar(String param) {
        if (param == null) return "";
        Matcher m = PARAM_VAR_PATTERN.matcher(param);
        if (m.find()) {
            return m.group(1);
        }
        return param.trim();
    }

    private static TemplateDocument parseTabularOttr(String content, String sourcePath, String digest,
            Map<String, String> inlinePrefixes, List<TemplateDiagnostic> diagnostics) {
        int[] lineStarts = TemplateSource.buildLineStarts(content);
        CSVFormat csvFormat = detectFormat(content, sourcePath);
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

    /** The intentionally small OTTR definition subset supported by this compiler. */
    private record TemplateDefinition(String name, List<String> parameters, String body,
            List<ParsedStatement> bodyStatements) { }
}
