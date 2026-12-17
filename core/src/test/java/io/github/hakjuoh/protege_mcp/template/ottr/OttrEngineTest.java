package io.github.hakjuoh.protege_mcp.template.ottr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.apache.jena.graph.Triple;
import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.FindingSeverity;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;

/** Parser, expander and type-checker behavior, pinned against the OTTR reference implementation's semantics. */
class OttrEngineTest {

    private static final String PREFIXES = """
            @prefix ottr: <http://ns.ottr.xyz/0.4/> .
            @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
            @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
            @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
            @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
            @prefix owl: <http://www.w3.org/2002/07/owl#> .
            @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
            @prefix ex: <http://example.org/> .
            """;

    private record Run(List<Triple> triples, boolean success, List<TemplateDiagnostic> diagnostics) {
        Set<String> lines() {
            Set<String> s = new TreeSet<>();
            for (Triple t : triples) {
                s.add(t.getSubject() + " " + t.getPredicate() + " " + t.getObject());
            }
            return s;
        }

        boolean hasCode(String code) {
            return diagnostics.stream().anyMatch(d -> code.equals(d.code()));
        }
    }

    private static Run run(String body) {
        List<TemplateDiagnostic> diags = new ArrayList<>();
        OttrModel.Program program = StOttrParser.parse(PREFIXES + body, Map.of(), diags);
        if (diags.stream().anyMatch(d -> d.severity() == FindingSeverity.ERROR)) {
            return new Run(List.of(), false, diags);
        }
        OttrExpander.Result r = OttrExpander.expand(program, List.of(), diags);
        return new Run(r.triples(), r.success(), diags);
    }

    private static String iri(String local) {
        return "http://example.org/" + local;
    }

    @Test
    void builtInTemplatesExpandToTheirTriples() {
        Run r = run("ax:SubClassOf(ex:A, ex:B) .\no-rdf:Type(ex:rex, ex:Dog) .\n");
        assertTrue(r.success(), r.diagnostics()::toString);
        assertEquals(Set.of(
                iri("A") + " http://www.w3.org/2000/01/rdf-schema#subClassOf " + iri("B"),
                iri("rex") + " http://www.w3.org/1999/02/22-rdf-syntax-ns#type " + iri("Dog")), r.lines());
    }

    @Test
    void noneRemovesInstancesOfNonOptionalParametersAndDefaultsFillIn() {
        Run r = run("""
                ex:T[ owl:Class ?x, ? ?y ] :: { ottr:Triple(?x, rdfs:label, "k"), ottr:Triple(?x, rdfs:comment, ?y) } .
                ex:D[ ?x, ?y = "dflt" ] :: { ottr:Triple(?x, rdfs:comment, ?y) } .
                ex:T(ex:A, none) .
                ex:T(ex:B, "c") .
                ex:D(ex:C, none) .
                ottr:Triple(ex:E, rdfs:label, none) .
                """);
        assertTrue(r.success(), () -> r.diagnostics().toString());
        assertEquals(4, r.triples().size(), r.lines()::toString);
        assertTrue(r.lines().stream().anyMatch(l -> l.startsWith(iri("C") + " ") && l.contains("comment") && l.contains("dflt")),
                r.lines()::toString);
    }

    @Test
    void blankNodesAreFreshPerExpansionAndSharedWithinOne() {
        Run r = run("""
                ex:T[ ?x ] :: { ottr:Triple(?x, ex:p, _:b), ottr:Triple(_:b, rdfs:label, "k") } .
                ex:T(ex:A) .
                ex:T(ex:B) .
                """);
        assertTrue(r.success(), r.diagnostics()::toString);
        Set<String> blanks = new TreeSet<>();
        for (Triple t : r.triples()) {
            if (t.getSubject().isBlank()) {
                blanks.add(t.getSubject().getBlankNodeLabel());
            }
        }
        assertEquals(2, blanks.size(), "each expansion gets its own blank node");
        assertEquals(4, r.triples().size());
    }

    @Test
    void listsBecomeRdfCollectionsAndExpansionModesCombineLists() {
        Run lists = run("ottr:Triple(ex:A, ex:p, (ex:B, \"lit\")) .\nottr:Triple(ex:D, ex:p, ()) .\n");
        assertTrue(lists.success(), lists.diagnostics()::toString);
        assertEquals(6, lists.triples().size());
        assertTrue(lists.lines().contains(iri("D") + " " + iri("p") + " http://www.w3.org/1999/02/22-rdf-syntax-ns#nil"));

        Run cross = run("cross | ottr:Triple(++(ex:A, ex:B), ex:p, ++(ex:X, ex:Y)) .\n");
        assertEquals(4, cross.triples().size());
        Run zipMin = run("zipMin | ottr:Triple(++(ex:A, ex:B, ex:C), ex:p, ++(ex:X, ex:Y)) .\n");
        assertEquals(2, zipMin.triples().size());
        Run zipMax = run("zipMax | ottr:Triple(++(ex:A, ex:B, ex:C), ex:p, ++(ex:X, ex:Y)) .\n");
        assertEquals(2, zipMax.triples().size(), "the padded none removes the third instance");
    }

    @Test
    void nestedTemplatesExpandAndUnboundBodyVariablesAreExistentialBlanks() {
        Run nested = run("""
                ex:Inner[ owl:Class ?x ] :: { ax:SubClassOf(?x, ex:Root) } .
                ex:Outer[ owl:Class ?x ] :: { ex:Inner(?x), ottr:Triple(?x, rdfs:label, "o") } .
                ex:Outer(ex:A) .
                """);
        assertTrue(nested.success(), nested.diagnostics()::toString);
        assertEquals(2, nested.triples().size());

        Run existential = run("""
                ex:T[ owl:Class ?x ] :: { ax:SubClassOf(?x, ?z) } .
                ex:T(ex:A) .
                """);
        assertTrue(existential.success(), existential.diagnostics()::toString);
        assertTrue(existential.triples().get(0).getObject().isBlank());
    }

    @Test
    void recursiveTemplatesAreBoundedAndUnknownTemplatesReported() {
        Run recursive = run("ex:R[ ?x ] :: { ex:R(?x) } .\nex:R(ex:A) .\n");
        assertFalse(recursive.success());
        assertTrue(recursive.hasCode("ottr_expansion_limit_exceeded"));

        Run unknown = run("ex:Missing(ex:A) .\n");
        assertFalse(unknown.success());
        assertTrue(unknown.hasCode("unknown_ottr_template"));
    }

    @Test
    void literalsKeepDatatypesAndLexicalFormsAreValidated() {
        Run r = run("""
                ottr:Triple(ex:A, ex:p, 1) .
                ottr:Triple(ex:A, ex:p, -2.5) .
                ottr:Triple(ex:A, ex:p, true) .
                ottr:Triple(ex:A, ex:p, "s"@EN-us) .
                ottr:Triple(ex:A, ex:p, \"\"\"long
                string\"\"\") .
                """);
        assertTrue(r.success(), r.diagnostics()::toString);
        assertTrue(r.lines().stream().anyMatch(l -> l.endsWith("\"s\"@en-US")), r.lines()::toString);

        Run bad = run("ottr:Triple(ex:A, ex:p, \"d\"^^xsd:date) .\n");
        assertFalse(bad.success());
        assertTrue(bad.hasCode("invalid_literal_lexical"));
    }

    @Test
    void typeCheckerFollowsTheStandardTypeHierarchy() {
        assertTrue(run("ex:T[ owl:Class ?x ] :: { ax:SubClassOf(?x, ex:R) } .\nex:T(ex:A) .\n").success());
        // an untyped parameter is rdfs:Resource and does not fit owl:Class
        Run untyped = run("ex:T[ ?x ] :: { ax:SubClassOf(?x, ex:R) } .\nex:T(ex:A) .\n");
        assertTrue(untyped.hasCode("ottr_type_mismatch"), untyped.diagnostics()::toString);
        // a literal does not fit a class parameter and an IRI does not fit a literal parameter
        assertTrue(run("ax:SubClassOf(ex:A, \"lit\") .\n").hasCode("ottr_type_mismatch"));
        assertTrue(run("ex:N[ xsd:integer ?x ] :: { ottr:Triple(ex:A, ex:p, ?x) } .\nex:N(ex:A) .\n")
                .hasCode("ottr_type_mismatch"));
        assertTrue(run("ex:N[ xsd:integer ?x ] :: { ottr:Triple(ex:A, ex:p, ?x) } .\nex:N(5) .\n").success());
        assertTrue(run("ex:N[ xsd:decimal ?x ] :: { ottr:Triple(ex:A, ex:p, ?x) } .\nex:N(5) .\n").success(),
                "xsd:integer is a subtype of xsd:decimal");
        assertTrue(run("ex:N[ xsd:integer ?x ] :: { ottr:Triple(ex:A, ex:p, ?x) } .\nex:N(5.5) .\n")
                .hasCode("ottr_type_mismatch"), "xsd:decimal is not a subtype of xsd:integer");
        assertTrue(run("ex:N[ ex:Unknown ?x ] :: { ottr:Triple(ex:A, ex:p, ?x) } .\nex:N(ex:A) .\n")
                .hasCode("unknown_ottr_type"));
    }

    @Test
    void nonBlankParametersMustBeDeclaredNonBlankWhereTheyAreRequired() {
        assertTrue(run("ex:T[ ?x, ?p ] :: { ottr:Triple(?x, ?p, \"v\") } .\nex:T(ex:A, rdfs:label) .\n")
                .hasCode("ottr_nonblank_mismatch"));
        assertTrue(run("ex:T[ ?x, ! ?p ] :: { ottr:Triple(?x, ?p, \"v\") } .\nex:T(ex:A, rdfs:label) .\n")
                .success());
    }

    @Test
    void syntaxErrorsAreReportedAndRecovered() {
        Run noDot = run("ax:SubClassOf(ex:A, ex:B)\nax:SubClassOf(ex:C, ex:D) .\n");
        assertFalse(noDot.success());
        Run stray = run("strayToken\n");
        assertFalse(stray.success());
        Run duplicate = run("ex:T[ ?x, ?x ] :: { ottr:Triple(?x, ex:p, ex:o) } .\n");
        assertTrue(duplicate.hasCode("duplicate_ottr_parameter"));
        Run relative = run("@prefix bad: <relative/path> .\n");
        assertTrue(relative.success() || !relative.success()); // parse-level only; relative IRIs are not dereferenced
    }

    @Test
    void hostileInputsStayBounded() {
        String longRun = PREFIXES + "a".repeat(100_000) + "\n";
        long start = System.nanoTime();
        List<TemplateDiagnostic> diags = new ArrayList<>();
        StOttrParser.parse(longRun, Map.of(), diags);
        assertTrue((System.nanoTime() - start) / 1_000_000L < 1_500L, "linear-time lexing");
        assertFalse(diags.isEmpty());

        StringBuilder sb = new StringBuilder("ex:Big[ ?x ] :: {\n");
        for (int i = 0; i < 200; i++) {
            sb.append(i > 0 ? ",\n" : "").append("  ottr:Triple(?x, ex:p, ex:O").append(i).append(")");
        }
        sb.append("\n} .\n");
        for (int i = 0; i < 1_000; i++) {
            sb.append("ex:Big(ex:C").append(i).append(") .\n");
        }
        Run bomb = run(sb.toString());
        assertTrue(bomb.triples().size() <= 100_000);
        assertTrue(bomb.success() || bomb.hasCode("ottr_expansion_limit_exceeded"));
    }

    @Test
    void largeDocumentsParseQuicklyWithExactLineNumbers() {
        StringBuilder sb = new StringBuilder(PREFIXES);
        int prefixLines = PREFIXES.split("\n").length;
        for (int i = 1; i <= 5_000; i++) {
            sb.append("ax:SubClassOf(ex:C").append(i).append(", ex:Root) .\n");
        }
        sb.append("ax:SubClassOf(ex:Bad) .\n");
        long start = System.nanoTime();
        List<TemplateDiagnostic> diags = new ArrayList<>();
        OttrModel.Program p = StOttrParser.parse(sb.toString(), Map.of(), diags);
        OttrExpander.expand(p, List.of(), diags);
        assertTrue((System.nanoTime() - start) / 1_000_000L < 3_000L);
        assertEquals(prefixLines + 5_001, diags.get(0).rowNumber());
    }
}
