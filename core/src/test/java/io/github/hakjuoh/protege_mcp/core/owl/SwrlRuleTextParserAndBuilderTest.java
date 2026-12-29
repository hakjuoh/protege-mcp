package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.SWRLAtom;
import org.semanticweb.owlapi.model.SWRLBuiltInAtom;
import org.semanticweb.owlapi.model.SWRLClassAtom;
import org.semanticweb.owlapi.model.SWRLDataPropertyAtom;
import org.semanticweb.owlapi.model.SWRLDataRangeAtom;
import org.semanticweb.owlapi.model.SWRLDifferentIndividualsAtom;
import org.semanticweb.owlapi.model.SWRLObjectPropertyAtom;
import org.semanticweb.owlapi.model.SWRLRule;
import org.semanticweb.owlapi.model.SWRLSameIndividualAtom;

class SwrlRuleTextParserAndBuilderTest {

    @Test
    void parsesAllSyntacticFormsCleanly() {
        var parsed = SwrlRuleTextParser.parse(
                "Person(?x) ^ hasAge(?x, ?a) ^ xsd:integer[>= 18](?a) ^ "
                        + "swrlb:greaterThanOrEqual(?a, 18) ^ sameAs(?x, ?y) ^ differentFrom(?x, 'bob') -> "
                        + "(Adult and hasStatus value \"ok\"@en)(?x)");
        assertEquals(6, parsed.body().size());
        assertEquals(1, parsed.head().size());
        assertEquals("Person", parsed.body().get(0).predicate());
        assertEquals("xsd:integer[>= 18]", parsed.body().get(2).predicate());
        assertEquals("swrlb:greaterThanOrEqual", parsed.body().get(3).predicate());
        var numLit = assertInstanceOf(SwrlRuleTextParser.LiteralArg.class,
                parsed.body().get(3).args().get(1));
        assertEquals("18", numLit.lexical());
        assertEquals("http://www.w3.org/2001/XMLSchema#integer", numLit.datatype());
        var quotedTerm = assertInstanceOf(SwrlRuleTextParser.TermArg.class,
                parsed.body().get(5).args().get(1));
        assertEquals("bob", quotedTerm.ref());
        assertTrue(quotedTerm.quoted());
        assertEquals("(Adult and hasStatus value \"ok\"@en)", parsed.head().get(0).predicate());
    }

    @Test
    void parsesUnicodeArrowEmptyBodyAndTypedLiterals() {
        var parsed = SwrlRuleTextParser.parse(
                "→ hasScore(alice, \"99.5\"^^xsd:decimal), hasTag(alice, \"vip\"@en)");
        assertTrue(parsed.body().isEmpty());
        assertEquals(2, parsed.head().size());
        var dec = assertInstanceOf(SwrlRuleTextParser.LiteralArg.class,
                parsed.head().get(0).args().get(1));
        assertEquals("99.5", dec.lexical());
        assertEquals("xsd:decimal", dec.datatype());
        var lang = assertInstanceOf(SwrlRuleTextParser.LiteralArg.class,
                parsed.head().get(1).args().get(1));
        assertEquals("vip", lang.lexical());
        assertEquals("en", lang.lang());
    }

    @Test
    void rejectsMalformedRuleText() {
        assertThrows(SwrlRuleTextParser.ParseException.class, () -> SwrlRuleTextParser.parse(""));
        assertThrows(SwrlRuleTextParser.ParseException.class,
                () -> SwrlRuleTextParser.parse("Person(?x)"));
        assertThrows(SwrlRuleTextParser.ParseException.class,
                () -> SwrlRuleTextParser.parse("Person(?x) -> "));
        assertThrows(SwrlRuleTextParser.ParseException.class,
                () -> SwrlRuleTextParser.parse("Person(?x) -> Adult(?x) -> Human(?x)"));
        assertThrows(SwrlRuleTextParser.ParseException.class,
                () -> SwrlRuleTextParser.parse("Person(?x -> Adult(?x)"));
    }

    @Test
    void headlessAxiomBuilderBuildsSwrlRuleFromTextAndStructuredDataRange() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        String ns = "http://example.org/swrl#";
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/swrl"));
        PrefixDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("ex", ns);
        om.setOntologyFormat(ont, fmt);

        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(ns + "Person"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(ns + "Adult"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLObjectProperty(IRI.create(ns + "knows"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLDataProperty(IRI.create(ns + "hasAge"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLNamedIndividual(IRI.create(ns + "alice"))));

        // 1. Text syntax via HeadlessAxiomBuilder (swrl_rule)
        OWLAxiom textAx = HeadlessAxiomBuilder.build(ont, Set.of(ont), Map.of(
                "axiom_type", "swrl_rule",
                "rule", "ex:Person(?x) ^ ex:knows(?x, ex:alice) ^ ex:hasAge(?x, ?a) ^ "
                        + "xsd:integer[>= 18](?a) ^ swrlb:greaterThanOrEqual(?a, 18) ^ "
                        + "sameAs(?x, ?y) ^ differentFrom(?x, ex:alice) -> ex:Adult(?x)",
                "annotations", List.of(Map.of("property", "rdfs:label", "value", "adult-rule"))),
                true);
        SWRLRule rule = assertInstanceOf(SWRLRule.class, textAx);
        assertEquals(7, rule.getBody().size());
        assertEquals(1, rule.getHead().size());
        assertTrue(rule.getBody().stream().anyMatch(SWRLClassAtom.class::isInstance));
        assertTrue(rule.getBody().stream().anyMatch(SWRLObjectPropertyAtom.class::isInstance));
        assertTrue(rule.getBody().stream().anyMatch(SWRLDataPropertyAtom.class::isInstance));
        assertTrue(rule.getBody().stream().anyMatch(SWRLDataRangeAtom.class::isInstance));
        assertTrue(rule.getBody().stream().anyMatch(SWRLBuiltInAtom.class::isInstance));
        assertTrue(rule.getBody().stream().anyMatch(SWRLSameIndividualAtom.class::isInstance));
        assertTrue(rule.getBody().stream().anyMatch(SWRLDifferentIndividualsAtom.class::isInstance));
        assertEquals(1, rule.getAnnotations().size());

        // 2. Structured data_range atom via HeadlessAxiomBuilder
        OWLAxiom structuredAx = HeadlessAxiomBuilder.build(ont, Set.of(ont), Map.of(
                "axiom_type", "swrl_rule",
                "body", List.of(
                        Map.of("type", "data_property", "predicate", "ex:hasAge", "arg1", "?x", "arg2", "?a"),
                        Map.of("type", "data_range", "range", "xsd:integer[>= 21]", "arg1", "?a")),
                "head", List.of(
                        Map.of("type", "class", "predicate", "ex:Adult", "arg1", "?x"))),
                true);
        SWRLRule structuredRule = assertInstanceOf(SWRLRule.class, structuredAx);
        List<SWRLAtom> drAtoms = structuredRule.getBody().stream()
                .filter(SWRLDataRangeAtom.class::isInstance).toList();
        assertEquals(1, drAtoms.size());
    }
}
