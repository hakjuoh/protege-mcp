package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class OttrTemplateParserTest {

    @Test
    void parseTextualStOttr() {
        String stottr = """
                @prefix ex: <http://example.org/test#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .

                ottr:SubClassOf(ex:Car, ex:Vehicle) .
                ottr:Triple(ex:Car, rdfs:label, "Car"@en) .
                """;

        TemplateDocument doc = OttrTemplateParser.parse(stottr, "templates/cars.stottr");
        assertNotNull(doc);
        assertFalse(doc.hasErrors());
        assertEquals(TemplateProfile.OTTR_1_0, doc.profile());
        assertEquals("http://example.org/test#", doc.inlinePrefixes().get("ex"));
        assertEquals(2, doc.rows().size());

        TemplateRow row1 = doc.rows().get(0);
        assertEquals("ottr:SubClassOf", row1.cellAt(0).rawValue());
        assertEquals(2, row1.cellAt(1).splitValues().size());
        assertEquals("ex:Car", row1.cellAt(1).splitValues().get(0));
        assertEquals("ex:Vehicle", row1.cellAt(1).splitValues().get(1));
    }

    @Test
    void parseTabularOttr() {
        String csv = """
                "ottr:SubClassOf",""
                "?sub","?super"
                "ex:Bicycle","ex:Vehicle"
                "ex:Motorcycle","ex:Vehicle"
                """;

        TemplateDocument doc = OttrTemplateParser.parse(csv, "templates/vehicles.csv");
        assertNotNull(doc);
        assertFalse(doc.hasErrors());
        assertEquals(TemplateProfile.OTTR_1_0, doc.profile());
        assertEquals(2, doc.columns().size());
        assertEquals(2, doc.rows().size());
    }

    @Test
    void csvValueContainingOttrCallIsNotMisdetectedAsTextualStOttr() {
        String csv = """
                ID,Label
                ID,LABEL
                ex:Thing,"ottr:Thing(foo)"
                """;

        TemplateDocument doc = OttrTemplateParser.parse(csv, "templates/values.csv");

        assertFalse(doc.hasErrors());
        assertEquals("ID", doc.ottrTemplateName());
        assertEquals(2, doc.columns().size());
        assertEquals(1, doc.rows().size());
    }

    @Test
    void parseStOttrWithTypedParametersAndNestedParens() {
        String stottr = """
                @prefix ex: <http://example.org/test#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .

                ex:ComplexClass [ ?iri: owl:Class, ?label: xsd:string, ?parent: owl:Class ] :: {
                  ottr:Triple(?iri, rdfs:label, ?label),
                  ottr:SubClassOf(?iri, ?parent)
                } .

                ex:ComplexClass(ex:Heart, "Heart"@en, (ex:partOf some ex:CirculatorySystem)) .
                """;

        TemplateDocument doc = OttrTemplateParser.parse(stottr, "templates/complex.stottr");
        assertNotNull(doc);
        assertFalse(doc.hasErrors());
        assertEquals(2, doc.rows().size());
        TemplateRow row2 = doc.rows().get(1);
        assertEquals("ottr:SubClassOf", row2.cellAt(0).rawValue());
        assertEquals(List.of("ex:Heart", "(ex:partOf some ex:CirculatorySystem)"), row2.cellAt(1).splitValues());
    }

    @Test
    void rejectsStOttrInstanceWithoutTerminatingDot() {
        TemplateDocument doc = OttrTemplateParser.parse(
                "ottr:SubClassOf(<http://example.org/A>, <http://example.org/B>)\n",
                "templates/invalid.stottr");

        assertTrue(doc.hasErrors());
        assertTrue(doc.diagnostics().stream()
                .anyMatch(diagnostic -> "invalid_stottr_statement".equals(diagnostic.code())));
        assertTrue(doc.rows().isEmpty(), "invalid syntax must not become a compilable row");
    }

    @Test
    void nonUtf8BytesFailClosedWithInvalidEncodingAndRawDigest() {
        byte[] latin1 = "@prefix ex: <http://example.org/> .\n@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\nottr:Triple(ex:Cafe, rdfs:label, \"Caf\u00e9\") .\n"
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        TemplateDocument doc = OttrTemplateParser.parse(latin1, "templates/latin1.stottr");

        assertTrue(doc.hasErrors());
        assertEquals(TemplateSource.sha256Hex(latin1), doc.templateDigest());
        assertTrue(doc.diagnostics().stream()
                .anyMatch(d -> "invalid_encoding".equals(d.code())));
    }

    @Test
    void stripsLeadingUtf8BomAcrossTabularAndStOttr() {
        String tabular = "\uFEFFottr:SubClassOf,\n?a,?b\nex:A,ex:B\n";
        TemplateDocument dTab = OttrTemplateParser.parse(tabular, "templates/bom-tab.csv");
        assertFalse(dTab.hasErrors(), () -> dTab.diagnostics().toString());
        assertEquals(1, dTab.rows().size());

        String stottrPrefix = "\uFEFF@prefix ex: <http://example.org/> .\nottr:SubClassOf(ex:A, ex:B) .\n";
        TemplateDocument dSt = OttrTemplateParser.parse(stottrPrefix, "templates/bom.stottr");
        assertFalse(dSt.hasErrors(), () -> dSt.diagnostics().toString());
        assertEquals(1, dSt.rows().size());

        String stottrComment = "\uFEFF# comment\nottr:SubClassOf(ex:A, ex:B) .\n";
        TemplateDocument dComment = OttrTemplateParser.parse(stottrComment, "templates/bom-comment.stottr");
        assertFalse(dComment.hasErrors(), () -> dComment.diagnostics().toString());
        assertEquals(1, dComment.rows().size());

        TemplateDocument emptyBom = OttrTemplateParser.parse("\uFEFF", "templates/bom-empty.stottr");
        assertTrue(emptyBom.hasErrors());
        assertTrue(emptyBom.diagnostics().stream().anyMatch(d -> "empty_template".equals(d.code())));
    }

    @Test
    void tabularOttrSkipsBlankAndWhitespaceLinesWithAccurateRowNumbers() {
        String csv = "# prefix ex: <http://example.org/>\n"
                + "\n"
                + "ottr:SubClassOf,\n"
                + "   \n"
                + "?a,?b\n"
                + ",\n"
                + "ex:A,ex:B\n"
                + "\r\n"
                + "ex:C,ex:D\n\n";

        TemplateDocument doc = OttrTemplateParser.parse(csv, "templates/blanks.csv");
        assertFalse(doc.hasErrors(), () -> doc.diagnostics().toString());
        assertEquals(2, doc.rows().size());
        assertEquals(7, doc.rows().get(0).rowNumber());
        assertEquals(9, doc.rows().get(1).rowNumber());

        TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, java.util.Map.of("ex", "http://example.org/"));
        assertTrue(compiled.success(), () -> compiled.diagnostics().toString());
        assertEquals(2, compiled.generatedAxiomCount());
    }

    @Test
    void commentedOutPrefixesAndTemplateDefinitionsAreIgnoredWhileFragmentsAndStringsSurvive() {
        String stottr = """
                # @prefix ex: <http://old.example.org/> .
                # @prefix ghost: <http://ghost.example.org/> .
                @prefix ex: <http://example.org/test#> . # trailing comment
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                # ex:MyTemplate [ ?x ] :: {
                #   ottr:SubClassOf(?x, ex:Old)
                # } .
                ex:MyTemplate [ ?x ] :: {
                  ottr:SubClassOf(?x, ex:Parent)
                } .
                ex:MyTemplate(ex:Child) .
                ottr:Triple(ex:Child, rdfs:label, "item #1 @prefix fake: <http://fake/> .") .
                """;

        TemplateDocument doc = OttrTemplateParser.parse(stottr, "templates/comments.stottr");
        assertFalse(doc.hasErrors(), () -> doc.diagnostics().toString());
        assertEquals("http://example.org/test#", doc.inlinePrefixes().get("ex"));
        assertFalse(doc.inlinePrefixes().containsKey("ghost"));
        assertFalse(doc.inlinePrefixes().containsKey("fake"));
        assertEquals(2, doc.rows().size());
        assertEquals(java.util.List.of("ex:Child", "ex:Parent"), doc.rows().get(0).cellAt(1).splitValues());
    }

    @Test
    void adversarialLongIdentifierRunDoesNotBacktrack() {
        String hostile = "@prefix ex: <http://example.org/> .\n" + "a".repeat(100_000) + "\n";
        long startNs = System.nanoTime();
        TemplateDocument doc = OttrTemplateParser.parse(hostile, "templates/hostile.stottr");
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertTrue(doc.hasErrors());
        assertTrue(elapsedMs < 1_000L, "Expected linear-time parse, took " + elapsedMs + " ms");
    }

    @Test
    void twentyThousandLinesParsesInLinearTimeWithExactLineNumbers() {
        StringBuilder sb = new StringBuilder();
        sb.append("@prefix ex: <http://example.org/> .\n");
        for (int i = 1; i <= 5_000; i++) {
            sb.append("ottr:SubClassOf(ex:C").append(i).append(", ex:Root) .\n");
        }
        long startNs = System.nanoTime();
        TemplateDocument doc = OttrTemplateParser.parse(sb.toString(), "templates/large.stottr");
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertFalse(doc.hasErrors(), () -> doc.diagnostics().toString());
        assertEquals(5_000, doc.rows().size());
        assertEquals(5_001, doc.rows().get(4_999).rowNumber());
        assertTrue(elapsedMs < 2_000L, "Expected linear-time parse, took " + elapsedMs + " ms");
    }

    @Test
    void multiplicativeExpansionBombIsBounded() {
        StringBuilder sb = new StringBuilder("@prefix ex: <http://example.org/> .\n");
        sb.append("ex:Big [ ?x ] :: {\n");
        for (int i = 0; i < 200; i++) {
            if (i > 0) sb.append(",\n");
            sb.append("  ottr:SubClassOf(?x, ex:P").append(i).append(")");
        }
        sb.append("\n} .\n");
        for (int i = 0; i < 100; i++) {
            sb.append("ex:Big(ex:C").append(i).append(") .\n");
        }
        TemplateDocument doc = OttrTemplateParser.parse(sb.toString(), "templates/bomb.stottr");
        assertTrue(doc.hasErrors());
        assertTrue(doc.diagnostics().stream()
                .anyMatch(d -> "ottr_expansion_limit_exceeded".equals(d.code())));
        assertTrue(doc.rows().size() <= 10_000);
    }

    @Test
    void doesNotRetainRawContentAndCapsTabularCells() {
        TemplateDocument simpleDoc = OttrTemplateParser.parse(
                "@prefix ex: <http://example.org/> .\nottr:SubClassOf(ex:A, ex:B) .\n",
                "templates/simple.stottr");
        assertEquals("", simpleDoc.rawContent());

        StringBuilder cellBomb = new StringBuilder();
        for (int c = 0; c < 500; c++) {
            if (c > 0) cellBomb.append('\t');
            cellBomb.append(c == 0 ? "ex:T" : "");
        }
        cellBomb.append('\n');
        for (int c = 0; c < 500; c++) {
            if (c > 0) cellBomb.append('\t');
            cellBomb.append("?p").append(c);
        }
        cellBomb.append('\n');
        for (int r = 0; r < 505; r++) {
            for (int c = 0; c < 500; c++) {
                if (c > 0) cellBomb.append('\t');
                cellBomb.append("ex:V").append(r);
            }
            cellBomb.append('\n');
        }
        TemplateDocument cellDoc = OttrTemplateParser.parse(cellBomb.toString(), "templates/tabular-cells.tsv");
        assertTrue(cellDoc.hasErrors());
        assertTrue(cellDoc.diagnostics().stream().anyMatch(d -> "cell_limit_exceeded".equals(d.code())));
    }

    @Test
    void hardensStOttrParsingVariableSubstitutionAndTabularCsvEdgeCases() {
        // Malformed CSV in tabular OTTR -> malformed_csv
        TemplateDocument malformedCsv = OttrTemplateParser.parse(
                "ex:T,ex:U\n?a,?b\nex:A,\"unclosed\n", "templates/bad.csv");
        assertTrue(malformedCsv.hasErrors());
        assertTrue(malformedCsv.diagnostics().stream().anyMatch(d -> "malformed_csv".equals(d.code())),
                () -> malformedCsv.diagnostics().toString());

        // .csv file with ottr:Triple(...) text in a cell stays tabular OTTR
        TemplateDocument csvWithText = OttrTemplateParser.parse(
                "ottr:Triple,?s,?p,?o\n?s,?p,?o\nex:A,rdfs:label,\"ottr:Triple(x)\"\n",
                "templates/tab.csv");
        assertFalse(csvWithText.hasErrors(), () -> csvWithText.diagnostics().toString());

        // Escaped backslash before closing quote in argument list + safe ?var substitution
        String stottr = """
                @prefix ex: <http://example.org/> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                ex:Tpl [ ?x, ?x2 ] :: {
                  ottr:Triple(?x, rdfs:label, "path\\\\"),
                  ottr:Triple(?x2, rdfs:comment, "literal ?x"),
                  ottr:Triple(?x, rdfs:seeAlso, <http://example.org/?x>)
                } .
                ex:Tpl(ex:Subj1, ex:Subj2) .
                """;
        TemplateDocument safeDoc = OttrTemplateParser.parse(stottr, "templates/safe.stottr");
        assertFalse(safeDoc.hasErrors(), () -> safeDoc.diagnostics().toString());
        assertEquals(3, safeDoc.rows().size());
        assertEquals(List.of("ex:Subj1", "rdfs:label", "\"path\\\\\""), safeDoc.rows().get(0).cellAt(1).splitValues());
        assertEquals(List.of("ex:Subj2", "rdfs:comment", "\"literal ?x\""), safeDoc.rows().get(1).cellAt(1).splitValues());
        assertEquals(List.of("ex:Subj1", "rdfs:seeAlso", "<http://example.org/?x>"), safeDoc.rows().get(2).cellAt(1).splitValues());

        // Malformed stOTTR definitions, stray tokens, non-absolute @prefix, and >1000 body statements fail closed
        assertTrue(OttrTemplateParser.parse("ex:Bad [ ?x :: { ottr:Triple(?x, rdfs:label, \"a\") } .", "bad1.stottr").hasErrors());
        assertTrue(OttrTemplateParser.parse("strayToken\n", "bad2.stottr").hasErrors());
        assertTrue(OttrTemplateParser.parse("@prefix ex: <relative/path> .\n", "bad3.stottr").hasErrors());

        StringBuilder bigBody = new StringBuilder("@prefix ex: <http://example.org/> .\n@prefix ottr: <http://ns.ottr.xyz/0.4/> .\nex:Big [ ?x ] :: {\n");
        for (int i = 0; i < 1005; i++) {
            if (i > 0) bigBody.append(",\n");
            bigBody.append("  ottr:SubClassOf(?x, ex:C").append(i).append(")");
        }
        bigBody.append("\n} .\nex:Big(ex:A) .\n");
        TemplateDocument tooManyBody = OttrTemplateParser.parse(bigBody.toString(), "big-body.stottr");
        assertTrue(tooManyBody.hasErrors());
        assertTrue(tooManyBody.diagnostics().stream().anyMatch(d -> "ottr_expansion_limit_exceeded".equals(d.code())),
                () -> tooManyBody.diagnostics().toString());
    }

    @Test
    void duplicateAndUnusedOttrParametersEmitDiagnostics() {
        String dupParam = """
                @prefix ex: <http://example.org/> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                ex:Dup [ ?x, ?x ] :: { ottr:Triple(?x, rdfs:label, "a") } .
                ex:Dup(ex:A, ex:B) .
                """;
        TemplateDocument dupDoc = OttrTemplateParser.parse(dupParam, "dup.stottr");
        assertTrue(dupDoc.hasErrors());
        assertTrue(dupDoc.diagnostics().stream().anyMatch(d -> "duplicate_ottr_parameter".equals(d.code())));

        String unusedParam = """
                @prefix ex: <http://example.org/> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                ex:Warn [ ?x, ?unused ] :: { ottr:Triple(?x, rdfs:label, "a") } .
                ex:Warn(ex:A, "ignored") .
                """;
        TemplateDocument warnDoc = OttrTemplateParser.parse(unusedParam, "unused.stottr");
        assertFalse(warnDoc.hasErrors(), () -> warnDoc.diagnostics().toString());
        assertTrue(warnDoc.diagnostics().stream().anyMatch(d ->
                d.severity() == io.github.hakjuoh.protege_mcp.contracts.FindingSeverity.WARNING
                        && "unused_ottr_parameter".equals(d.code())));
    }
}
