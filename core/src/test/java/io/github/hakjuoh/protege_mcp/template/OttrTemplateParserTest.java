package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** Document-level behavior of the OTTR parser: format detection, encoding, tabular instances. */
class OttrTemplateParserTest {

    private static final String AX = "http://tpl.ottr.xyz/owl/axiom/0.1/";

    private static TemplateCompiler.Result compile(TemplateDocument doc) {
        return TemplateCompiler.compile(doc, Map.of("ex", "http://example.org/", "ax", AX));
    }

    @Test
    void stOttrDocumentCarriesItsSourceAndIsParsedAtCompileTime() {
        String stottr = """
                @prefix ex: <http://example.org/test#> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                ax:SubClassOf(ex:Car, ex:Vehicle) .
                """;
        TemplateDocument doc = OttrTemplateParser.parse(stottr, "templates/cars.stottr");
        assertNotNull(doc);
        assertFalse(doc.hasErrors());
        assertEquals(TemplateProfile.OTTR_1_0, doc.profile());
        assertEquals("", doc.rawContent(), "the raw content is not retained on the document");
        assertEquals(stottr, doc.ottrSource());

        TemplateCompiler.Result result = compile(doc);
        assertTrue(result.success(), () -> result.diagnostics().toString());
        assertEquals(1, result.rowCount());
        assertEquals("http://example.org/test#", result.effectivePrefixes().get("ex"));
    }

    @Test
    void parseTabularOttr() {
        String csv = """
                "ax:SubClassOf",""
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

        TemplateCompiler.Result result = compile(doc);
        assertTrue(result.success(), () -> result.diagnostics().toString());
        assertEquals(2, result.generatedAxiomCount());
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
        assertEquals(null, doc.ottrSource());
    }

    @Test
    void nonUtf8BytesFailClosedWithInvalidEncodingAndRawDigest() {
        byte[] latin1 = "@prefix ex: <http://example.org/> .\n@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\nottr:Triple(ex:Cafe, rdfs:label, \"Café\") .\n"
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        TemplateDocument doc = OttrTemplateParser.parse(latin1, "templates/latin1.stottr");

        assertTrue(doc.hasErrors());
        assertEquals(TemplateSource.sha256Hex(latin1), doc.templateDigest());
        assertTrue(doc.diagnostics().stream()
                .anyMatch(d -> "invalid_encoding".equals(d.code())));
    }

    @Test
    void stripsLeadingUtf8BomAcrossTabularAndStOttr() {
        String tabular = "﻿ax:SubClassOf,\n?a,?b\nex:A,ex:B\n";
        TemplateDocument dTab = OttrTemplateParser.parse(tabular, "templates/bom-tab.csv");
        assertFalse(dTab.hasErrors(), () -> dTab.diagnostics().toString());
        assertEquals(1, dTab.rows().size());

        String stottrPrefix = "﻿@prefix ex: <http://example.org/> .\nax:SubClassOf(ex:A, ex:B) .\n";
        TemplateDocument dSt = OttrTemplateParser.parse(stottrPrefix, "templates/bom.stottr");
        assertTrue(compile(dSt).success(), () -> compile(dSt).diagnostics().toString());

        String stottrComment = "﻿# comment\nax:SubClassOf(ex:A, ex:B) .\n";
        TemplateDocument dComment = OttrTemplateParser.parse(stottrComment, "templates/bom-comment.stottr");
        assertTrue(compile(dComment).success(), () -> compile(dComment).diagnostics().toString());

        TemplateDocument emptyBom = OttrTemplateParser.parse("﻿", "templates/bom-empty.stottr");
        assertTrue(emptyBom.hasErrors());
        assertTrue(emptyBom.diagnostics().stream().anyMatch(d -> "empty_template".equals(d.code())));
    }

    @Test
    void tabularOttrSkipsBlankAndWhitespaceLinesWithAccurateRowNumbers() {
        String csv = "# prefix ex: <http://example.org/>\n"
                + "\n"
                + "ax:SubClassOf,\n"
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

        TemplateCompiler.Result compiled = compile(doc);
        assertTrue(compiled.success(), () -> compiled.diagnostics().toString());
        assertEquals(2, compiled.generatedAxiomCount());
    }

    @Test
    void tabularCellsAreParsedAsTermsNotSplitIntoExtraArguments() {
        String csv = """
                ax:SubClassOf,
                ?a,?b
                "ex:A), ax:SubClassOf(ex:X",ex:B
                """;
        TemplateCompiler.Result result = compile(OttrTemplateParser.parse(csv, "templates/inject.csv"));
        assertFalse(result.success(), "a cell must be one term, never extra instances");
    }

    @Test
    void doesNotRetainRawContentAndCapsTabularCells() {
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
    void malformedCsvInTabularOttrIsReported() {
        TemplateDocument malformedCsv = OttrTemplateParser.parse(
                "ex:T,ex:U\n?a,?b\nex:A,\"unclosed\n", "templates/bad.csv");
        assertTrue(malformedCsv.hasErrors());
        assertTrue(malformedCsv.diagnostics().stream().anyMatch(d -> "malformed_csv".equals(d.code())),
                () -> malformedCsv.diagnostics().toString());

        TemplateDocument csvWithText = OttrTemplateParser.parse(
                "ottr:Triple,?s,?p,?o\n?s,?p,?o\nex:A,rdfs:label,\"ottr:Triple(x)\"\n",
                "templates/tab.csv");
        assertFalse(csvWithText.hasErrors(), () -> csvWithText.diagnostics().toString());
    }
}
