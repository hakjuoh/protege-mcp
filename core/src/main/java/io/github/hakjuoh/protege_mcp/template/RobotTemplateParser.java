package io.github.hakjuoh.protege_mcp.template;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.BitSet;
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
 * Deterministic parser for ROBOT Template TSV/CSV files.
 *
 * <p>ROBOT templates follow the standard 2-header tabular format:
 * <ul>
 *   <li>Row 1: Human-readable column headers</li>
 *   <li>Row 2: ROBOT template directives (e.g. {@code ID}, {@code LABEL}, {@code SC %}, {@code A obo:IAO_0000115})</li>
 *   <li>Rows 3..N: Data rows</li>
 * </ul>
 */
public final class RobotTemplateParser {

    private static final int MAX_CELL_CHARS = 65_536;
    private static final int MAX_SPLIT_VALUES = 1_001;
    private static final Pattern SPLIT_PATTERN = Pattern.compile("SPLIT\\s*=\\s*(\"[^\"]*\"|\\S+)", Pattern.CASE_INSENSITIVE);
    private static final java.util.Set<String> UNSUPPORTED_ROBOT_DIRECTIVES = java.util.Set.of(
            "PROPERTY_TYPE", "INDIVIDUAL_TYPE", "CI");

    public static TemplateDocument parse(byte[] rawBytes, String sourcePath) {
        return parse(rawBytes, sourcePath, TemplateProfile.ROBOT_1_9);
    }

    public static TemplateDocument parse(byte[] rawBytes, String sourcePath, TemplateProfile profile) {
        TemplateSource.Decoded decoded = TemplateSource.decode(rawBytes);
        if (!decoded.validUtf8()) {
            return TemplateSource.invalidEncodingDocument(
                    sourcePath, profile, decoded.rawDigest(), decoded.errorMessage());
        }
        return parseDecoded(decoded.text(), sourcePath, profile, decoded.rawDigest());
    }

    public static TemplateDocument parse(String content, String sourcePath) {
        return parse(content, sourcePath, TemplateProfile.ROBOT_1_9);
    }

    public static TemplateDocument parse(String content, String sourcePath, TemplateProfile profile) {
        String safeContent = content == null ? "" : content;
        String digest = TemplateSource.sha256Hex(safeContent.getBytes(StandardCharsets.UTF_8));
        return parseDecoded(safeContent, sourcePath, profile, digest);
    }

    private static TemplateDocument parseDecoded(String rawContent, String sourcePath,
            TemplateProfile profile, String digest) {
        String safeContent = TemplateSource.stripLeadingBom(rawContent);
        List<TemplateDiagnostic> diagnostics = TemplateLimits.newBoundedDiagnostics();
        Map<String, String> inlinePrefixes = new LinkedHashMap<>();

        if (safeContent.trim().isEmpty()) {
            diagnostics.add(TemplateDiagnostic.error("empty_template", "Template content is empty.", 0, 0));
            return new TemplateDocument(sourcePath, "", digest, profile, List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        // First collect leading inline prefixes from comment lines before tabular records begin
        try (BufferedReader reader = new BufferedReader(new StringReader(safeContent))) {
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

        int[] lineStarts = TemplateSource.buildLineStarts(safeContent);
        List<Integer> recordStartLines = recordStartLines(safeContent);
        CSVFormat csvFormat = detectFormat(safeContent, sourcePath);
        PhysicalRow headerRow = null;
        PhysicalRow directiveRow = null;
        List<PhysicalRow> dataRows = new ArrayList<>();
        int recordCount = 0;
        int totalCells = 0;
        int dataColumnCount = 0;
        BitSet nonBlankDataCols = new BitSet();
        try (CSVParser parser = CSVParser.parse(new StringReader(safeContent), csvFormat)) {
            for (CSVRecord record : parser) {
                int line = recordCount < recordStartLines.size()
                        ? recordStartLines.get(recordCount)
                        : TemplateSource.lineNumberAt(lineStarts, record.getCharacterPosition());
                if (recordCount >= TemplateLimits.MAX_RECORDS) {
                    diagnostics.add(TemplateDiagnostic.error("row_limit_exceeded",
                            "Template exceeds the maximum of " + TemplateLimits.MAX_RECORDS + " records.",
                            line, 1));
                    break;
                }
                if (record.size() > TemplateLimits.MAX_COLUMNS) {
                    diagnostics.add(TemplateDiagnostic.error("column_limit_exceeded",
                            "Template exceeds the maximum of " + TemplateLimits.MAX_COLUMNS + " columns.",
                            line, 1));
                    break;
                }
                if (totalCells + record.size() > TemplateLimits.MAX_TOTAL_CELLS) {
                    diagnostics.add(TemplateDiagnostic.error("cell_limit_exceeded",
                            "Template exceeds the maximum of " + TemplateLimits.MAX_TOTAL_CELLS + " total cells.",
                            line, 1));
                    break;
                }
                totalCells += record.size();
                String[] values = new String[record.size()];
                for (int i = 0; i < record.size(); i++) {
                    String val = record.get(i);
                    values[i] = val;
                    if (recordCount >= 2 && val != null && !val.trim().isEmpty()) {
                        nonBlankDataCols.set(i);
                    }
                }
                PhysicalRow row = new PhysicalRow(line, values);
                if (recordCount == 0) {
                    headerRow = row;
                } else if (recordCount == 1) {
                    directiveRow = row;
                } else {
                    dataColumnCount = Math.max(dataColumnCount, values.length);
                    dataRows.add(row);
                }
                recordCount++;
            }
        } catch (IOException | UncheckedIOException e) {
            diagnostics.add(TemplateDiagnostic.error("malformed_csv", "Failed to parse CSV/TSV: " + e.getMessage(), 1, 1));
            return new TemplateDocument(sourcePath, "", digest, profile, List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        if (headerRow == null) {
            diagnostics.add(TemplateDiagnostic.error("no_content", "Template contains no header or data rows.", 0, 0));
            return new TemplateDocument(sourcePath, "", digest, profile, List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        if (directiveRow == null) {
            diagnostics.add(TemplateDiagnostic.error("missing_directive_row",
                    "ROBOT template requires at least two header rows (Row 1: column names, Row 2: template directives). Found only 1 row.",
                    headerRow.lineNumber(), 1));
            return new TemplateDocument(sourcePath, "", digest, profile, List.of(), List.of(), inlinePrefixes, diagnostics, null);
        }

        String[] headerValues = headerRow.values();
        String[] directiveValues = directiveRow.values();
        int headerColumnCount = Math.max(headerValues.length, directiveValues.length);
        int columnCount = Math.max(headerColumnCount, dataColumnCount);
        List<TemplateColumn> columns = new ArrayList<>();
        boolean foundId = false;
        boolean foundType = false;
        boolean foundClassType = false;
        Map<String, Integer> headerPositions = new LinkedHashMap<>();

        for (int i = 0; i < columnCount; i++) {
            String header = i < headerValues.length ? headerValues[i].trim() : "";
            String rawDirective = i < directiveValues.length ? directiveValues[i].trim() : "";
            boolean dataPresent = nonBlankDataCols.get(i);
            if (header.isEmpty() && rawDirective.isEmpty() && !dataPresent) {
                // Ignore an entirely empty trailing column.
                continue;
            }

            if (header.isEmpty() && rawDirective.isEmpty() && dataPresent) {
                diagnostics.add(TemplateDiagnostic.error("missing_column_header",
                        "A data value has no corresponding header and directive.",
                        headerRow.lineNumber(), i + 1, header, rawDirective, null));
            }

            if (header.isEmpty() && !rawDirective.isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("column_mismatch",
                        "A column with a directive must also have a header.",
                        directiveRow.lineNumber(), i + 1, header, rawDirective, null));
            }
            if (!header.isEmpty() && headerPositions.putIfAbsent(header, i + 1) != null) {
                diagnostics.add(TemplateDiagnostic.error("duplicate_header",
                        "Header '" + header + "' occurs more than once.",
                        headerRow.lineNumber(), i + 1, header, rawDirective, null));
            }
            if (!header.isEmpty() && rawDirective.isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("missing_directive",
                        "A non-empty header must have a ROBOT directive or explicit IGNORE.",
                        directiveRow.lineNumber(), i + 1, header, rawDirective, null));
            }

            TemplateDirective directive = parseDirective(rawDirective, i + 1, directiveRow.lineNumber(), header, diagnostics);
            if (directive.type() == DirectiveType.ID) {
                if (foundId) {
                    diagnostics.add(TemplateDiagnostic.error("duplicate_id_column",
                            "ROBOT template contains multiple 'ID' column directives.",
                            directiveRow.lineNumber(), i + 1, header, rawDirective, null));
                }
                foundId = true;
            } else if (directive.type() == DirectiveType.ENTITY_TYPE) {
                if (foundType) {
                    diagnostics.add(TemplateDiagnostic.error("duplicate_directive_column",
                            "ROBOT template contains multiple 'TYPE' column directives.",
                            directiveRow.lineNumber(), i + 1, header, rawDirective, null));
                }
                foundType = true;
            } else if (directive.type() == DirectiveType.CLASS_TYPE) {
                if (foundClassType) {
                    diagnostics.add(TemplateDiagnostic.error("duplicate_directive_column",
                            "ROBOT template contains multiple 'CLASS_TYPE' column directives.",
                            directiveRow.lineNumber(), i + 1, header, rawDirective, null));
                }
                foundClassType = true;
            }
            columns.add(new TemplateColumn(i, header, rawDirective, directive));
        }

        if (!foundId) {
            diagnostics.add(TemplateDiagnostic.error("missing_id_column",
                    "ROBOT template requires an 'ID' column directive in row 2 to identify entities.",
                    directiveRow.lineNumber(), 1));
        }

        // Parse data rows (Rows 3..N)
        List<TemplateRow> rows = new ArrayList<>();
        int totalSplitValues = 0;
        boolean splitLimitExceeded = false;
        for (PhysicalRow pRow : dataRows) {
            String[] values = pRow.values();
            List<TemplateCell> cells = new ArrayList<>();
            boolean allBlank = true;

            for (int c = 0; c < columns.size(); c++) {
                TemplateColumn col = columns.get(c);
                int colIdx = col.index();
                String rawValue = colIdx < values.length ? values[colIdx] : "";
                if (rawValue != null && !rawValue.trim().isEmpty()) {
                    allBlank = false;
                }

                List<String> splitValues = splitCellValue(rawValue, col.directive().splitDelimiter());
                totalSplitValues += splitValues.size();
                if (totalSplitValues > TemplateLimits.MAX_TOTAL_SPLIT_VALUES) {
                    diagnostics.add(TemplateDiagnostic.error("split_value_limit_exceeded",
                            "Template exceeds the maximum of " + TemplateLimits.MAX_TOTAL_SPLIT_VALUES
                                    + " total split values.",
                            pRow.lineNumber(), c + 1, col.header(), col.rawDirective(), rawValue));
                    splitLimitExceeded = true;
                    break;
                }
                cells.add(new TemplateCell(pRow.lineNumber(), c + 1, rawValue, splitValues, col));
            }
            if (splitLimitExceeded) {
                break;
            }

            if (values.length > headerColumnCount) {
                diagnostics.add(TemplateDiagnostic.error("data_column_mismatch",
                        "Data row has more cells than the two header rows.",
                        pRow.lineNumber(), headerColumnCount + 1));
            }

            if (!allBlank) {
                rows.add(new TemplateRow(pRow.lineNumber(), cells));
            }
        }

        return new TemplateDocument(sourcePath, "", digest, profile, columns, rows, inlinePrefixes, diagnostics, null);
    }

    private static TemplateDirective parseDirective(String raw, int colNum, int rowNum, String header, List<TemplateDiagnostic> diagnostics) {
        if (raw == null || raw.trim().isEmpty() || "IGNORE".equalsIgnoreCase(raw.trim())) {
            return TemplateDirective.ignore(raw == null ? "" : raw);
        }

        String trimmed = raw.trim();
        String splitDelimiter = null;
        Matcher splitMatcher = SPLIT_PATTERN.matcher(trimmed);
        if (splitMatcher.find()) {
            splitDelimiter = splitMatcher.group(1).trim();
            if (splitDelimiter.startsWith("\"") && splitDelimiter.endsWith("\"") && splitDelimiter.length() > 1) {
                splitDelimiter = splitDelimiter.substring(1, splitDelimiter.length() - 1);
            }
            splitDelimiter = splitDelimiter.replace("\\|", "|").replace("\\t", "\t");
            // remove SPLIT=... from directive string
            trimmed = trimmed.substring(0, splitMatcher.start()) + trimmed.substring(splitMatcher.end());
            trimmed = trimmed.trim();
        }

        String upper = trimmed.toUpperCase(Locale.ROOT);

        // ID
        if (upper.equals("ID") || upper.startsWith("ID ") || upper.startsWith("ID:") || upper.equals("ID %")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.id(raw, expr);
        }

        // LABEL
        if (upper.equals("LABEL") || upper.startsWith("LABEL@") || upper.startsWith("LABEL^")
                || upper.startsWith("LABEL ") || upper.startsWith("LABEL\t")) {
            String rest = trimmed.length() > 5 ? trimmed.substring(5).trim() : "";
            String lang = null;
            String expr = "%";
            if (rest.startsWith("^^")) {
                diagnostics.add(TemplateDiagnostic.error("invalid_datatype_syntax",
                        "LABEL directive does not accept a datatype modifier; use AT for typed annotations.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            if (rest.startsWith("@")) {
                int spaceIdx = indexOfWhitespace(rest);
                String tag = spaceIdx < 0 ? rest.substring(1) : rest.substring(1, spaceIdx);
                if (!isValidLanguageTag(tag)) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_language_syntax",
                            "Invalid language tag '@" + tag + "' in LABEL directive.",
                            rowNum, colNum, header, raw, null));
                    return TemplateDirective.ignore(raw);
                }
                lang = tag;
                rest = spaceIdx < 0 ? "" : rest.substring(spaceIdx).trim();
            }
            if (!rest.isEmpty()) {
                expr = rest;
            }
            return new TemplateDirective(DirectiveType.LABEL, raw, "rdfs:label", expr, null, lang, splitDelimiter, false);
        }

        // CLASS_TYPE / TYPE
        if (upper.equals("CLASS_TYPE")) {
            return TemplateDirective.classType(raw);
        }
        if (upper.equals("TYPE")) {
            return TemplateDirective.entityType(raw);
        }

        // SC (SubClassOf)
        if (upper.equals("SC") || upper.startsWith("SC ") || upper.startsWith("SC%")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.subClassOf(raw, expr, splitDelimiter);
        }

        // C (ClassExpression)
        if (upper.equals("C") || upper.startsWith("C ") || upper.startsWith("C%")) {
            String expr = trimmed.length() > 1 ? trimmed.substring(1).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.classExpression(raw, expr, splitDelimiter);
        }

        // EC (EquivalentClasses)
        if (upper.equals("EC") || upper.startsWith("EC ") || upper.startsWith("EC%")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.equivalentClasses(raw, expr, splitDelimiter);
        }

        // DC (DisjointClasses)
        if (upper.equals("DC") || upper.startsWith("DC ") || upper.startsWith("DC%")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.disjointClasses(raw, expr, splitDelimiter);
        }

        // AI (Annotation with IRI value)
        if (upper.equals("AI") || upper.startsWith("AI ") || upper.startsWith("AI\t")) {
            String prop = trimmed.length() > 2 ? trimmed.substring(2).trim() : "";
            if (prop.isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                        "AI directive requires an annotation property reference, e.g. 'AI rdfs:seeAlso'.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            return TemplateDirective.annotationIri(raw, prop, splitDelimiter);
        }

        // AT/AL are the standard typed/language annotation directives. A with ^^/@ is
        // retained as a compatibility spelling used by older ROBOT templates.
        if (upper.equals("AT") || upper.startsWith("AT ") || upper.startsWith("AT\t")) {
            String rest = trimmed.length() > 2 ? trimmed.substring(2).trim() : "";
            LeadingRef ref = splitLeadingReference(rest);
            if (ref == null || ref.prop().isEmpty() || !ref.remainder().startsWith("^^")) {
                diagnostics.add(TemplateDiagnostic.error("invalid_datatype_syntax",
                        "AT requires an annotation property and datatype separated by ^^.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            String dtToken = ref.remainder().substring(2).trim();
            if (dtToken.isEmpty() || indexOfWhitespace(dtToken) >= 0
                    || dtToken.contains("^^") || dtToken.contains("@")) {
                diagnostics.add(TemplateDiagnostic.error("invalid_datatype_syntax",
                        "Invalid datatype modifier in AT directive.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            return TemplateDirective.annotation(raw, ref.prop(), dtToken, null, splitDelimiter);
        }
        if (upper.equals("AL") || upper.startsWith("AL ") || upper.startsWith("AL\t")) {
            String rest = trimmed.length() > 2 ? trimmed.substring(2).trim() : "";
            LeadingRef ref = splitLeadingReference(rest);
            if (ref == null || ref.prop().isEmpty() || !ref.remainder().startsWith("@")) {
                diagnostics.add(TemplateDiagnostic.error("invalid_language_syntax",
                        "AL requires an annotation property and language tag separated by @.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            String tag = ref.remainder().substring(1).trim();
            if (!isValidLanguageTag(tag)) {
                diagnostics.add(TemplateDiagnostic.error("invalid_language_syntax",
                        "Invalid language tag '@" + tag + "' in AL directive.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            return TemplateDirective.annotation(raw, ref.prop(), null, tag, splitDelimiter);
        }
        // A (Annotation assertion)
        if (upper.equals("A") || upper.startsWith("A ") || upper.startsWith("A\t")
                || upper.startsWith("A@") || upper.startsWith("A^")) {
            String rest = trimmed.length() > 1 ? trimmed.substring(1).trim() : "";
            LeadingRef ref = splitLeadingReference(rest);
            if (ref == null || ref.prop().isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                        "Annotation directive 'A' requires an annotation property reference, e.g. 'A rdfs:label'.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            String prop = ref.prop();
            String tail = ref.remainder();
            String datatype = null;
            String lang = null;
            if (tail.startsWith("^^")) {
                int spaceIdx = indexOfWhitespace(tail);
                String dtToken = (spaceIdx < 0 ? tail.substring(2) : tail.substring(2, spaceIdx)).trim();
                int atInDt = dtToken.indexOf('@');
                if (atInDt >= 0) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                            "Annotation directive cannot specify both datatype and language tag.",
                            rowNum, colNum, header, raw, null));
                    return TemplateDirective.ignore(raw);
                }
                if (dtToken.isEmpty() || dtToken.contains("^^")) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_datatype_syntax",
                            "Invalid datatype modifier in A directive.",
                            rowNum, colNum, header, raw, null));
                    return TemplateDirective.ignore(raw);
                }
                datatype = dtToken;
                tail = spaceIdx < 0 ? "" : tail.substring(spaceIdx).trim();
            } else if (tail.startsWith("@")) {
                int spaceIdx = indexOfWhitespace(tail);
                String tag = (spaceIdx < 0 ? tail.substring(1) : tail.substring(1, spaceIdx)).trim();
                if (tag.contains("^^")) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                            "Annotation directive cannot specify both language tag and datatype.",
                            rowNum, colNum, header, raw, null));
                    return TemplateDirective.ignore(raw);
                }
                if (!isValidLanguageTag(tag)) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_language_syntax",
                            "Invalid language tag '@" + tag + "' in A directive.",
                            rowNum, colNum, header, raw, null));
                    return TemplateDirective.ignore(raw);
                }
                lang = tag;
                tail = spaceIdx < 0 ? "" : tail.substring(spaceIdx).trim();
            }
            if ((datatype != null && tail.startsWith("@")) || (lang != null && tail.startsWith("^^"))) {
                diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                        "Annotation directive cannot specify both language tag and datatype.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            String expr = tail.isEmpty() ? "%" : tail;
            return new TemplateDirective(DirectiveType.ANNOTATION_ASSERTION, raw, prop, expr, datatype, lang, splitDelimiter, false);
        }

        // P (Object Property assertion / restriction)
        if (upper.equals("P") || upper.startsWith("P ") || upper.startsWith("P\t")) {
            String rest = trimmed.length() > 1 ? trimmed.substring(1).trim() : "";
            if (rest.isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                        "Property directive 'P' requires a property reference, e.g. 'P obo:BFO_0000050'.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            String prop = rest;
            String expr = "%";
            int spaceIdx = rest.indexOf(' ');
            if (spaceIdx > 0) {
                prop = rest.substring(0, spaceIdx).trim();
                expr = rest.substring(spaceIdx + 1).trim();
                if (expr.isEmpty()) expr = "%";
            }
            return TemplateDirective.objectProperty(raw, prop, expr, splitDelimiter);
        }

        // PD (Data Property assertion / restriction)
        if (upper.equals("PD") || upper.startsWith("PD ") || upper.startsWith("PD\t")) {
            String rest = trimmed.length() > 2 ? trimmed.substring(2).trim() : "";
            LeadingRef ref = splitLeadingReference(rest);
            if (ref == null || ref.prop().isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                        "Data property directive 'PD' requires a property reference, e.g. 'PD ex:hasAge'.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            String datatype = null;
            String tail = ref.remainder();
            if (tail.startsWith("@")) {
                diagnostics.add(TemplateDiagnostic.error("invalid_language_syntax",
                        "Data property directive 'PD' does not accept a language tag.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            if (tail.startsWith("^^")) {
                String dtToken = tail.substring(2).trim();
                if (dtToken.isEmpty() || indexOfWhitespace(dtToken) >= 0
                        || dtToken.contains("^^") || dtToken.contains("@")) {
                    diagnostics.add(TemplateDiagnostic.error("invalid_datatype_syntax",
                            "Invalid datatype modifier in PD directive.",
                            rowNum, colNum, header, raw, null));
                    return TemplateDirective.ignore(raw);
                }
                datatype = dtToken;
                tail = "";
            }
            if (!tail.isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                        "Unexpected trailing tokens '" + tail + "' in PD directive.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            return TemplateDirective.dataProperty(raw, ref.prop(), datatype, null, splitDelimiter);
        }

        // SP (SubPropertyOf)
        if (upper.equals("SP") || upper.startsWith("SP ") || upper.startsWith("SP%")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.subPropertyOf(raw, expr, splitDelimiter);
        }

        // EP (EquivalentProperties)
        if (upper.equals("EP") || upper.startsWith("EP ") || upper.startsWith("EP%")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.equivalentProperties(raw, expr, splitDelimiter);
        }

        // DP (DisjointProperties)
        if (upper.equals("DP") || upper.startsWith("DP ") || upper.startsWith("DP%")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.disjointProperties(raw, expr, splitDelimiter);
        }

        // AP (Annotation property-object pair)
        if (upper.equals("AP")) {
            return TemplateDirective.annotationPair(raw, splitDelimiter);
        }

        // IP (InverseObjectProperties)
        if (upper.equals("IP") || upper.startsWith("IP ") || upper.startsWith("IP%")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.inverseProperty(raw, expr, splitDelimiter);
        }

        // SI (SameIndividual)
        if (upper.equals("SI") || upper.startsWith("SI ") || upper.startsWith("SI%")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.sameIndividual(raw, expr, splitDelimiter);
        }

        // DI (DifferentIndividuals)
        if (upper.equals("DI") || upper.startsWith("DI ") || upper.startsWith("DI%")) {
            String expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.differentIndividuals(raw, expr, splitDelimiter);
        }

        // I (Individual)
        if (upper.equals("I") || upper.startsWith("I ") || upper.startsWith("I%")) {
            String property = trimmed.length() > 1 ? trimmed.substring(1).trim() : "";
            if (property.isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                        "I requires an object or data property reference.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            return TemplateDirective.individual(raw, property, splitDelimiter);
        }

        // TI / T (Type Individual / Class Assertion)
        if (upper.equals("TI") || upper.startsWith("TI ") || upper.startsWith("TI%") || upper.equals("T") || upper.startsWith("T ") || upper.startsWith("T%")) {
            String expr;
            if (upper.startsWith("TI")) {
                expr = trimmed.length() > 2 ? trimmed.substring(2).trim() : "%";
            } else {
                expr = trimmed.length() > 1 ? trimmed.substring(1).trim() : "%";
            }
            if (expr.isEmpty()) expr = "%";
            return TemplateDirective.typeAssertion(raw, expr, splitDelimiter);
        }

        // >A / >AT / >AL / >AI (Axiom annotations attached to the preceding column)
        if (upper.equals(">AI") || upper.startsWith(">AI ") || upper.startsWith(">AI\t")) {
            String prop = trimmed.length() > 3 ? trimmed.substring(3).trim() : "";
            if (prop.isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                        "Axiom annotation directive '>AI' requires a property reference.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            return TemplateDirective.axiomAnnotationIri(raw, prop, splitDelimiter);
        }
        if (upper.equals(">A") || upper.startsWith(">A ") || upper.startsWith(">A\t")
                || upper.equals(">AT") || upper.startsWith(">AT ") || upper.startsWith(">AT\t")
                || upper.equals(">AL") || upper.startsWith(">AL ") || upper.startsWith(">AL\t")) {
            int prefixLen = (upper.startsWith(">AT") || upper.startsWith(">AL")) ? 3 : 2;
            String rest = trimmed.length() > prefixLen ? trimmed.substring(prefixLen).trim() : "";
            LeadingRef ref = splitLeadingReference(rest);
            if (ref == null || ref.prop().isEmpty()) {
                diagnostics.add(TemplateDiagnostic.error("invalid_directive_syntax",
                        "Axiom annotation directive requires a property reference.",
                        rowNum, colNum, header, raw, null));
                return TemplateDirective.ignore(raw);
            }
            String datatype = null;
            String lang = null;
            String tail = ref.remainder();
            if (tail.startsWith("^^")) {
                int spaceIdx = indexOfWhitespace(tail);
                datatype = spaceIdx < 0 ? tail.substring(2) : tail.substring(2, spaceIdx);
            } else if (tail.startsWith("@")) {
                int spaceIdx = indexOfWhitespace(tail);
                lang = spaceIdx < 0 ? tail.substring(1) : tail.substring(1, spaceIdx);
            }
            return TemplateDirective.axiomAnnotation(raw, ref.prop(), datatype, lang, splitDelimiter);
        }

        // DOMAIN / RANGE / CHARACTERISTIC
        if (upper.equals("DOMAIN")) {
            return TemplateDirective.domain(raw, splitDelimiter);
        }
        if (upper.equals("RANGE")) {
            return TemplateDirective.range(raw, splitDelimiter);
        }
        if (upper.equals("CHARACTERISTIC")) {
            return TemplateDirective.characteristic(raw, splitDelimiter);
        }

        int ws = indexOfWhitespace(upper);
        String keyword = ws > 0 ? upper.substring(0, ws) : upper;
        if (UNSUPPORTED_ROBOT_DIRECTIVES.contains(keyword)) {
            diagnostics.add(TemplateDiagnostic.error("unsupported_directive",
                    "ROBOT directive '" + keyword + "' requires external ROBOT compilation or "
                            + "explicit OWL property/characteristic axioms via apply_changes.",
                    rowNum, colNum, header, raw, null));
            return TemplateDirective.ignore(raw);
        }

        diagnostics.add(TemplateDiagnostic.error("unknown_directive",
                "Unrecognized ROBOT directive '" + raw + "'.",
                rowNum, colNum, header, raw, null));
        return TemplateDirective.ignore(raw);
    }

    private static List<String> splitCellValue(String rawValue, String splitDelimiter) {
        if (rawValue == null || rawValue.trim().isEmpty()) {
            return List.of();
        }
        if (rawValue.length() > MAX_CELL_CHARS) {
            return List.of(rawValue.trim());
        }
        if (splitDelimiter == null || splitDelimiter.isEmpty()) {
            return List.of(rawValue.trim());
        }
        List<String> list = new ArrayList<>();
        int start = 0;
        while (start <= rawValue.length()) {
            int next = rawValue.indexOf(splitDelimiter, start);
            String part = next < 0 ? rawValue.substring(start)
                    : rawValue.substring(start, next);
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                list.add(trimmed);
                if (list.size() >= MAX_SPLIT_VALUES) {
                    break;
                }
            }
            if (next < 0) break;
            start = next + splitDelimiter.length();
        }
        return list;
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

    private static CSVFormat detectFormat(String content, String path) {
        CSVFormat.Builder builder;
        if (path != null) {
            String lower = path.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".tsv") || lower.endsWith(".tab")) {
                builder = CSVFormat.TDF.builder();
            } else if (lower.endsWith(".csv")) {
                builder = CSVFormat.DEFAULT.builder();
            } else {
                builder = isTsv(content) ? CSVFormat.TDF.builder() : CSVFormat.DEFAULT.builder();
            }
        } else {
            builder = isTsv(content) ? CSVFormat.TDF.builder() : CSVFormat.DEFAULT.builder();
        }
        return builder.setCommentMarker('#').setIgnoreEmptyLines(true).build();
    }

    private static boolean isTsv(String content) {
        int tabCount = 0;
        int commaCount = 0;
        boolean lineStart = true;
        boolean inComment = false;
        for (int i = 0; i < Math.min(content.length(), 8192); i++) {
            char c = content.charAt(i);
            if (lineStart) {
                if (c == '\r' || c == '\n') {
                    continue;
                }
                if (Character.isWhitespace(c) && c != '\t') {
                    continue;
                }
                lineStart = false;
                if (c == '#') {
                    inComment = true;
                    continue;
                }
            }
            if (c == '\n' || c == '\r') {
                if (!inComment && (tabCount > 0 || commaCount > 0)) {
                    break;
                }
                lineStart = true;
                inComment = false;
                continue;
            }
            if (!inComment) {
                if (c == '\t') tabCount++;
                else if (c == ',') commaCount++;
            }
        }
        return tabCount >= commaCount && tabCount > 0;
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

    /** Returns physical source lines for logical CSV records, including records after comments. */
    private static List<Integer> recordStartLines(String content) {
        List<Integer> lines = new ArrayList<>();
        int line = 1;
        int recordStart = 1;
        boolean recordHasData = false;
        boolean inQuotes = false;
        boolean lineStart = true;
        boolean comment = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (lineStart && !inQuotes && !comment && c == '#') {
                comment = true;
            }
            if (!comment && !recordHasData && c != '\n' && c != '\r'
                    && !Character.isWhitespace(c)) {
                recordHasData = true;
                recordStart = line;
            }
            if (!comment && c == '"') {
                if (inQuotes && i + 1 < content.length() && content.charAt(i + 1) == '"') {
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            }
            if (c == '\n') {
                if (!inQuotes && !comment && recordHasData) {
                    lines.add(recordStart);
                    recordHasData = false;
                }
                line++;
                lineStart = true;
                comment = false;
            } else if (c != '\r') {
                lineStart = false;
            }
        }
        if (!inQuotes && !comment && recordHasData) {
            lines.add(recordStart);
        }
        return lines;
    }

    private record PhysicalRow(int lineNumber, String[] values) {}

    private record LeadingRef(String prop, String remainder) {}

    private static LeadingRef splitLeadingReference(String rest) {
        if (rest == null || rest.isEmpty()) {
            return null;
        }
        if (rest.startsWith("<")) {
            int close = rest.indexOf('>');
            if (close < 0) {
                return null;
            }
            return new LeadingRef(rest.substring(0, close + 1), rest.substring(close + 1).trim());
        }
        int end = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (Character.isWhitespace(c) || c == '@') {
                end = i;
                break;
            }
            if (c == '^' && i + 1 < rest.length() && rest.charAt(i + 1) == '^') {
                end = i;
                break;
            }
        }
        return new LeadingRef(rest.substring(0, end), rest.substring(end).trim());
    }

    private static int indexOfWhitespace(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isValidLanguageTag(String tag) {
        return TemplateCompiler.isValidLanguageTag(tag);
    }
}
