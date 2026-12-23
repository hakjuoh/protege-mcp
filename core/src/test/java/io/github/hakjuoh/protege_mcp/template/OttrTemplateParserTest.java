package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** Document-level behavior of the stOTTR parser: encoding, BOM handling, and compilation handoff. */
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
    void stripsLeadingUtf8BomInStOttr() {
        String stottrPrefix = "\uFEFF@prefix ex: <http://example.org/> .\nax:SubClassOf(ex:A, ex:B) .\n";
        TemplateDocument dSt = OttrTemplateParser.parse(stottrPrefix, "templates/bom.stottr");
        assertTrue(compile(dSt).success(), () -> compile(dSt).diagnostics().toString());

        String stottrComment = "\uFEFF# comment\nax:SubClassOf(ex:A, ex:B) .\n";
        TemplateDocument dComment = OttrTemplateParser.parse(stottrComment, "templates/bom-comment.stottr");
        assertTrue(compile(dComment).success(), () -> compile(dComment).diagnostics().toString());

        TemplateDocument emptyBom = OttrTemplateParser.parse("\uFEFF", "templates/bom-empty.stottr");
        assertTrue(emptyBom.hasErrors());
        assertTrue(emptyBom.diagnostics().stream().anyMatch(d -> "empty_template".equals(d.code())));
    }
}
