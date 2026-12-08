package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.FindingSeverity;

class RobotTemplateParserTest {

    @Test
    void parseBasicTsvTemplate() {
        String tsv = """
                ID\tLabel\tSubClass Of\tDefinition
                ID\tLABEL\tSC %\tA obo:IAO_0000115
                ex:Organ\tOrgan\tex:AnatomicalStructure\tA distinct part of an organism.
                ex:Heart\tHeart\tex:Organ\tA hollow muscular organ that pumps blood.
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/organs.tsv");
        assertNotNull(doc);
        assertFalse(doc.hasErrors());
        assertEquals(TemplateProfile.ROBOT_1_9, doc.profile());
        assertEquals(4, doc.columns().size());
        assertEquals(2, doc.rows().size());

        TemplateColumn col0 = doc.columns().get(0);
        assertEquals("ID", col0.header());
        assertEquals(DirectiveType.ID, col0.directive().type());

        TemplateColumn col1 = doc.columns().get(1);
        assertEquals("Label", col1.header());
        assertEquals(DirectiveType.LABEL, col1.directive().type());

        TemplateColumn col2 = doc.columns().get(2);
        assertEquals("SubClass Of", col2.header());
        assertEquals(DirectiveType.SUBCLASS_OF, col2.directive().type());

        TemplateColumn col3 = doc.columns().get(3);
        assertEquals("Definition", col3.header());
        assertEquals(DirectiveType.ANNOTATION_ASSERTION, col3.directive().type());
        assertEquals("obo:IAO_0000115", col3.directive().propertyRef());

        TemplateRow row1 = doc.rows().get(0);
        assertEquals(3, row1.rowNumber());
        assertEquals("ex:Organ", row1.cellAt(0).rawValue());
        assertEquals("Organ", row1.cellAt(1).rawValue());
        assertEquals("ex:AnatomicalStructure", row1.cellAt(2).rawValue());
        assertEquals("A distinct part of an organism.", row1.cellAt(3).rawValue());
    }

    @Test
    void parseCsvWithSplitsAndDatatypes() {
        String csv = """
                "ID","Label","Synonyms","Score","Parent"
                "ID","LABEL@en","A oboInOwl:hasExactSynonym SPLIT=|","A ex:score^^xsd:integer","SC 'part of' some % SPLIT=,"
                "ex:101","Test Entity","alias 1|alias 2","42","ex:A,ex:B"
                """;

        TemplateDocument doc = RobotTemplateParser.parse(csv, "templates/test.csv");
        assertNotNull(doc);
        assertFalse(doc.hasErrors());
        assertEquals(5, doc.columns().size());
        assertEquals(1, doc.rows().size());

        TemplateColumn synCol = doc.columns().get(2);
        assertEquals(DirectiveType.ANNOTATION_ASSERTION, synCol.directive().type());
        assertEquals("oboInOwl:hasExactSynonym", synCol.directive().propertyRef());
        assertEquals("|", synCol.directive().splitDelimiter());

        TemplateColumn scoreCol = doc.columns().get(3);
        assertEquals(DirectiveType.ANNOTATION_ASSERTION, scoreCol.directive().type());
        assertEquals("ex:score", scoreCol.directive().propertyRef());
        assertEquals("xsd:integer", scoreCol.directive().datatype());

        TemplateColumn parentCol = doc.columns().get(4);
        assertEquals(DirectiveType.SUBCLASS_OF, parentCol.directive().type());
        assertEquals("'part of' some %", parentCol.directive().expressionTemplate());
        assertEquals(",", parentCol.directive().splitDelimiter());

        TemplateRow row = doc.rows().get(0);
        assertEquals(List.of("alias 1", "alias 2"), row.cellAt(2).splitValues());
        assertEquals(List.of("ex:A", "ex:B"), row.cellAt(4).splitValues());
    }

    @Test
    void parseCommentsAndPrefixes() {
        String tsv = """
                # prefix ex: <http://example.org/test/>
                # prefix obo: <http://purl.obolibrary.org/obo/>
                ID\tLabel
                ID\tLABEL
                ex:001\tSample
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/prefixed.tsv");
        assertNotNull(doc);
        assertFalse(doc.hasErrors());
        assertEquals("http://example.org/test/", doc.inlinePrefixes().get("ex"));
        assertEquals("http://purl.obolibrary.org/obo/", doc.inlinePrefixes().get("obo"));
        assertEquals(1, doc.rows().size());
    }

    @Test
    void preservesPhysicalRowNumbersAfterComments() {
        String tsv = """
                # a comment before the headers
                # another comment
                ID\tLabel
                ID\tLABEL
                # a comment before the data
                ex:001\tSample
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/line-numbers.tsv");
        assertFalse(doc.hasErrors());
        assertEquals(6, doc.rows().get(0).rowNumber());
    }

    @Test
    void missingIdColumnReportsError() {
        String tsv = """
                Label\tSubClass Of
                LABEL\tSC %
                Organ\tex:AnatomicalStructure
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/bad.tsv");
        assertNotNull(doc);
        assertTrue(doc.hasErrors());
        assertTrue(doc.diagnostics().stream().anyMatch(d -> "missing_id_column".equals(d.code())));
    }

    @Test
    void missingDirectiveRowReportsError() {
        String tsv = """
                ID\tLabel
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/single_row.tsv");
        assertNotNull(doc);
        assertTrue(doc.hasErrors());
        assertTrue(doc.diagnostics().stream().anyMatch(d -> "missing_directive_row".equals(d.code())));
    }

    @Test
    void parsePropertyDirectiveAndEscapedSplit() {
        String tsv = """
                # prefix : <http://example.org/default/>
                ID\tLabel\tPart Of\tParent
                ID\tLABEL\tP obo:BFO_0000050 SPLIT=\\|\tSC %
                ex:Heart\tHeart\tex:Body|ex:CirculatorySystem\tex:Organ
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/organs.tsv");
        assertFalse(doc.hasErrors());
        assertEquals("http://example.org/default/", doc.inlinePrefixes().get(""));

        TemplateColumn pCol = doc.columns().get(2);
        assertEquals(DirectiveType.OBJECT_PROPERTY_ASSERTION, pCol.directive().type());
        assertEquals("obo:BFO_0000050", pCol.directive().propertyRef());
        assertEquals("|", pCol.directive().splitDelimiter());

        TemplateRow row = doc.rows().get(0);
        assertEquals(List.of("ex:Body", "ex:CirculatorySystem"), row.cellAt(2).splitValues());
    }

    @Test
    void duplicateIdColumnReportsError() {
        String tsv = """
                ID\tLabel\tSecondary ID
                ID\tLABEL\tID
                ex:1\tFirst\tex:2
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/dup_id.tsv");
        assertTrue(doc.hasErrors());
        assertTrue(doc.diagnostics().stream().anyMatch(d -> "duplicate_id_column".equals(d.code())));
    }

    @Test
    void invalidDirectiveSyntaxReportsError() {
        String tsv = """
                ID\tBadAnnotation
                ID\tA
                ex:1\tSample
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/bad_ann.tsv");
        assertNotNull(doc);
        assertTrue(doc.hasErrors());
        assertTrue(doc.diagnostics().stream().anyMatch(d -> "invalid_directive_syntax".equals(d.code())));
    }

    @Test
    void unresolvedObjectRestrictionFailsClosed() {
        String tsv = """
                ID\tPart Of
                ID\tP obo:BFO_0000050
                ex:Heart\tunknown:Body
                """;

        TemplateCompiler.Result result = TemplateCompiler.compile(
                RobotTemplateParser.parse(tsv, "templates/unresolved.tsv"),
                Map.of("ex", "http://example.org/"));

        assertFalse(result.success());
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> "unresolved_prefix".equals(d.code())));
        assertTrue(result.operations().stream()
                .noneMatch(op -> "subclass_of".equals(op.get("axiom_type"))));
    }

    @Test
    void dataWithoutADeclaredColumnFailsClosed() {
        String tsv = """
                ID\t
                ID\t
                ex:Heart\tDropped value
                """;

        TemplateDocument doc = RobotTemplateParser.parse(tsv, "templates/missing-column.tsv");

        assertTrue(doc.hasErrors());
        assertTrue(doc.diagnostics().stream()
                .anyMatch(d -> "missing_column_header".equals(d.code())));
    }

    @Test
    void nonUtf8BytesFailClosedWithInvalidEncodingAndRawDigest() {
        byte[] latin1 = "ID\tLabel\nID\tA rdfs:label\nex:Cafe\tCaf\u00e9\n"
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        TemplateDocument doc = RobotTemplateParser.parse(latin1, "templates/latin1.tsv");

        assertTrue(doc.hasErrors());
        assertEquals(TemplateSource.sha256Hex(latin1), doc.templateDigest());
        assertTrue(doc.diagnostics().stream()
                .anyMatch(d -> "invalid_encoding".equals(d.code())));
    }

    @Test
    void stripsLeadingUtf8BomInAllPositionsAndRejectsBomOnly() {
        String withPrefixComment = "\uFEFF# prefix ex: <http://example.org/>\nID\tLabel\nID\tLABEL\nex:T1\tTerm\n";
        TemplateDocument d1 = RobotTemplateParser.parse(withPrefixComment, "templates/bom-prefix.tsv");
        assertFalse(d1.hasErrors(), () -> d1.diagnostics().toString());
        assertEquals("http://example.org/", d1.inlinePrefixes().get("ex"));
        assertEquals(1, d1.rows().size());

        String withQuotedId = "\uFEFF\"ID\",\"Label\"\n\"ID\",\"LABEL\"\n\"ex:T1\",\"Term\"\n";
        TemplateDocument d2 = RobotTemplateParser.parse(withQuotedId, "templates/bom-quoted.csv");
        assertFalse(d2.hasErrors(), () -> d2.diagnostics().toString());
        assertEquals(1, d2.rows().size());

        TemplateDocument emptyBom = RobotTemplateParser.parse("\uFEFF", "templates/bom-empty.tsv");
        assertTrue(emptyBom.hasErrors());
        assertTrue(emptyBom.diagnostics().stream().anyMatch(d -> "empty_template".equals(d.code())));
    }

    @Test
    void doesNotRetainRawContentAndCapsCellsSplitValuesAndDiagnostics() {
        String simple = "ID\tLabel\nID\tLABEL\nex:T1\tTerm\n";
        TemplateDocument simpleDoc = RobotTemplateParser.parse(simple, "templates/simple.tsv");
        assertEquals("", simpleDoc.rawContent());

        // Exceed MAX_TOTAL_CELLS (250_000): 500 cols x 505 rows = 252_500 cells
        StringBuilder cellBomb = new StringBuilder();
        for (int c = 0; c < 500; c++) {
            if (c > 0) cellBomb.append('\t');
            cellBomb.append(c == 0 ? "ID" : "C" + c);
        }
        cellBomb.append('\n');
        for (int c = 0; c < 500; c++) {
            if (c > 0) cellBomb.append('\t');
            cellBomb.append(c == 0 ? "ID" : "IGNORE");
        }
        cellBomb.append('\n');
        for (int r = 0; r < 505; r++) {
            for (int c = 0; c < 500; c++) {
                if (c > 0) cellBomb.append('\t');
                cellBomb.append(c == 0 ? "ex:R" + r : "v");
            }
            cellBomb.append('\n');
        }
        TemplateDocument cellDoc = RobotTemplateParser.parse(cellBomb.toString(), "templates/cells.tsv");
        assertTrue(cellDoc.hasErrors());
        assertTrue(cellDoc.diagnostics().stream().anyMatch(d -> "cell_limit_exceeded".equals(d.code())));

        // Exceed MAX_TOTAL_SPLIT_VALUES (250_000): 300 rows x 900 split values = 270_000
        StringBuilder splitBomb = new StringBuilder("ID\tParents\nID\tSC % SPLIT=|\n");
        StringBuilder splitCell = new StringBuilder();
        for (int i = 0; i < 900; i++) {
            if (i > 0) splitCell.append('|');
            splitCell.append("ex:P").append(i);
        }
        String splitStr = splitCell.toString();
        for (int r = 0; r < 300; r++) {
            splitBomb.append("ex:C").append(r).append('\t').append(splitStr).append('\n');
        }
        TemplateDocument splitDoc = RobotTemplateParser.parse(splitBomb.toString(), "templates/splits.tsv");
        assertTrue(splitDoc.hasErrors());
        assertTrue(splitDoc.diagnostics().stream().anyMatch(d -> "split_value_limit_exceeded".equals(d.code())));

        // Cap diagnostics at MAX_DIAGNOSTICS (1_000)
        StringBuilder diagBomb = new StringBuilder();
        for (int r = 0; r < 1_200; r++) {
            diagBomb.append("# prefix bad").append(r).append(" not-an-iri\n");
        }
        diagBomb.append("ID\tLabel\nID\tLABEL\nex:C1\tlbl\n");
        TemplateDocument diagDoc = RobotTemplateParser.parse(diagBomb.toString(), "templates/diags.tsv");
        assertTrue(diagDoc.hasErrors());
        assertEquals(TemplateLimits.MAX_DIAGNOSTICS, diagDoc.diagnostics().size());
    }

    @Test
    void parsesLangAndDatatypeModifiersStructurallyWithoutManglingIris() {
        String valid = """
                ID\tP1\tP2\tP3\tL1
                ID\tA <http://user@example.org/prop>@en\tAT <http://example.org/num>^^xsd:integer\tPD ex:age^^xsd:int\tLABEL@en-US
                ex:T1\thello\t42\t10\tTerm
                """;
        TemplateDocument validDoc = RobotTemplateParser.parse(valid, "templates/modifiers.tsv");
        assertFalse(validDoc.hasErrors(), () -> validDoc.diagnostics().toString());
        assertEquals("<http://user@example.org/prop>", validDoc.columns().get(1).directive().propertyRef());
        assertEquals("en", validDoc.columns().get(1).directive().languageTag());
        assertEquals("<http://example.org/num>", validDoc.columns().get(2).directive().propertyRef());
        assertEquals("xsd:integer", validDoc.columns().get(2).directive().datatype());
        assertEquals("xsd:int", validDoc.columns().get(3).directive().datatype());
        assertEquals("en-US", validDoc.columns().get(4).directive().languageTag());

        String both = "ID\tBad\nID\tA rdfs:comment@en^^xsd:string\nex:T1\tx\n";
        assertTrue(RobotTemplateParser.parse(both, "templates/both.tsv").hasErrors());

        String badLang = "ID\tBad\nID\tAL rdfs:comment@123!\nex:T1\tx\n";
        TemplateDocument badLangDoc = RobotTemplateParser.parse(badLang, "templates/bad-lang.tsv");
        assertTrue(badLangDoc.hasErrors());
        assertTrue(badLangDoc.diagnostics().stream()
                .anyMatch(d -> "invalid_language_syntax".equals(d.code())));

        String labelDt = "ID\tBad\nID\tLABEL^^xsd:string\nex:T1\tx\n";
        assertTrue(RobotTemplateParser.parse(labelDt, "templates/label-dt.tsv").hasErrors());

        String pdLang = "ID\tBad\nID\tPD ex:age@en\nex:T1\tx\n";
        assertTrue(RobotTemplateParser.parse(pdLang, "templates/pd-lang.tsv").hasErrors());
    }

    @Test
    void handlesMalformedCsvMultilineCommentsWhitespaceSplitCommentTsvAndColumnMismatch() {
        // Unclosed quote -> UncheckedIOException caught cleanly as malformed_csv
        TemplateDocument malformed = RobotTemplateParser.parse(
                "ID,Label\nID,LABEL\nex:T1,\"unclosed\n", "templates/bad.csv");
        assertTrue(malformed.hasErrors());
        assertTrue(malformed.diagnostics().stream().anyMatch(d -> "malformed_csv".equals(d.code())),
                () -> malformed.diagnostics().toString());

        // # prefix inside a multiline quoted CSV cell must NOT be parsed as an inline prefix
        String multilineCell = """
                # prefix ex: <http://example.org/>
                ID,Comment
                ID,A rdfs:comment
                ex:T1,"line1
                # prefix evil: <http://evil.example.org/>"
                """;
        TemplateDocument multilineDoc = RobotTemplateParser.parse(multilineCell, "templates/multi.csv");
        assertFalse(multilineDoc.hasErrors(), () -> multilineDoc.diagnostics().toString());
        assertEquals("http://example.org/", multilineDoc.inlinePrefixes().get("ex"));
        assertFalse(multilineDoc.inlinePrefixes().containsKey("evil"));

        // Quoted whitespace delimiter in SPLIT=", "
        String wsSplit = "ID\tParents\nID\tSC % SPLIT=\", \"\nex:Child\tex:P1, ex:P2\n";
        TemplateDocument wsSplitDoc = RobotTemplateParser.parse(wsSplit, "templates/split.tsv");
        assertFalse(wsSplitDoc.hasErrors(), () -> wsSplitDoc.diagnostics().toString());
        assertEquals(List.of("ex:P1", "ex:P2"), wsSplitDoc.rows().get(0).cellAt(1).splitValues());

        // TSV starting with leading # comments is detected as TSV and indented # does not desync line numbers
        String commentTsv = """
                # comment line 1
                # comment line 2
                ID\tLabel
                ID\tLABEL
                ex:T1\tTerm1
                  # indented data cell
                """;
        TemplateDocument tsvDoc = RobotTemplateParser.parse(commentTsv, "templates/comments.txt");
        assertEquals(TemplateProfile.ROBOT_1_9, tsvDoc.profile());
        assertEquals(2, tsvDoc.columns().size());
        assertEquals(5, tsvDoc.rows().get(0).rowNumber());

        // Data row with more cells than the two header rows emits data_column_mismatch
        String extraCol = "ID\tLabel\nID\tLABEL\nex:T1\tTerm\textraCell\n";
        TemplateDocument extraColDoc = RobotTemplateParser.parse(extraCol, "templates/extra.tsv");
        assertTrue(extraColDoc.hasErrors());
        assertTrue(extraColDoc.diagnostics().stream().anyMatch(d -> "data_column_mismatch".equals(d.code())),
                () -> extraColDoc.diagnostics().toString());
    }

    @Test
    void unsupportedRobotDirectivesAndDuplicateTypeColumnsEmitSharpDiagnostics() {
        String unsupported = "ID\tDomain\tChar\tType1\tType2\nID\tDOMAIN\tCHARACTERISTIC\tTYPE\tTYPE\nex:p\tex:A\tFunctional\tobject_property\tobject_property\n";
        TemplateDocument doc = RobotTemplateParser.parse(unsupported, "templates/unsupported.tsv");
        assertTrue(doc.hasErrors());
        assertTrue(doc.diagnostics().stream().anyMatch(d -> "unsupported_directive".equals(d.code())
                && d.message().contains("apply_changes")));
        assertTrue(doc.diagnostics().stream().anyMatch(d -> "duplicate_directive_column".equals(d.code())));
    }
}
