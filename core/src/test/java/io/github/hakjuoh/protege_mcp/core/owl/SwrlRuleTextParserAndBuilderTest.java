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

    @Test
    void recognizesExtendedTwoArgBuiltInsAndRespectsOntologyPropertyPrecedence() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        String ns = "http://example.org/ext#";
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/ext"));
        PrefixDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix(":", ns);
        fmt.setPrefix("iof-var:", "https://spec.industrialontologies.org/ontology/rule/variable/");
        om.setOntologyFormat(ont, fmt);

        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(ns + "Event"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(ns + "OrderedEvent"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLDataProperty(IRI.create(ns + "startsAt"))));

        // Extended 2-arg built-ins (temporal:before, swrlx:makeOWLThing, tbox:isSubClassOf)
        // plus default empty prefix (:Event) and custom variable CURIE (?iof-var:e1)
        OWLAxiom builtInRuleAx = HeadlessAxiomBuilder.build(ont, Set.of(ont), Map.of(
                "axiom_type", "swrl_rule",
                "rule", ":Event(?iof-var:e1) ^ :Event(?iof-var:e2) ^ :startsAt(?iof-var:e1, ?t1) ^ "
                        + ":startsAt(?iof-var:e2, ?t2) ^ temporal:before(?t1, ?t2) ^ "
                        + "swrlx:makeOWLThing(?pair, ?iof-var:e1) -> :OrderedEvent(?iof-var:e1)"),
                true);
        SWRLRule builtInRule = assertInstanceOf(SWRLRule.class, builtInRuleAx);
        List<SWRLBuiltInAtom> builtIns = builtInRule.getBody().stream()
                .filter(SWRLBuiltInAtom.class::isInstance)
                .map(SWRLBuiltInAtom.class::cast)
                .toList();
        assertEquals(2, builtIns.size(), "both 2-arg temporal:before and swrlx:makeOWLThing must be built-in atoms");
        assertTrue(builtIns.stream().anyMatch(
                b -> b.getPredicate().toString().equals(SwrlVocabulary.TEMPORAL_NS + "before")));
        assertTrue(builtIns.stream().anyMatch(
                b -> b.getPredicate().toString().equals(SwrlVocabulary.SWRLX_NS + "makeOWLThing")));

        // Precedence guard: if an ontology declares its own ObjectProperty under a prefix named
        // 'temporal:', that declared OWL ObjectProperty takes precedence over the built-in prefix.
        String customTemporalNs = "http://example.org/custom-temporal#";
        fmt.setPrefix("temporal:", customTemporalNs);
        om.addAxiom(ont, df.getOWLDeclarationAxiom(
                df.getOWLObjectProperty(IRI.create(customTemporalNs + "before"))));
        OWLAxiom propRuleAx = HeadlessAxiomBuilder.build(ont, Set.of(ont), Map.of(
                "axiom_type", "swrl_rule",
                "rule", ":Event(?e1) ^ :Event(?e2) ^ temporal:before(?e1, ?e2) -> :OrderedEvent(?e1)"),
                true);
        SWRLRule propRule = assertInstanceOf(SWRLRule.class, propRuleAx);
        assertTrue(propRule.getBody().stream().anyMatch(
                a -> a instanceof SWRLObjectPropertyAtom op
                        && op.getPredicate().asOWLObjectProperty().getIRI().toString()
                                .equals(customTemporalNs + "before")),
                "declared ontology property under 'temporal:' must not be hijacked as a built-in");
    }

    @Test
    void supportsOpaqueIdLabelAndSkosPrefLabelStylesAcrossOntologyEcosystems() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/multi-ecosystem"));
        PrefixDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("bfo:", "http://purl.obolibrary.org/obo/");
        fmt.setPrefix("emmo:", "https://w3id.org/emmo#");
        fmt.setPrefix("fibo-fnd-oac-oac:", "https://spec.edmcouncil.org/fibo/ontology/FND/OwnershipAndControl/OwnershipAndControl/");
        om.setOntologyFormat(ont, fmt);

        // OBO/BFO style: numeric ID + multi-word rdfs:label
        var bfoProcess = df.getOWLClass(IRI.create("http://purl.obolibrary.org/obo/BFO_0000015"));
        var bfoOccupies = df.getOWLObjectProperty(IRI.create("http://purl.obolibrary.org/obo/BFO_0000199"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(bfoProcess));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(bfoOccupies));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), bfoProcess.getIRI(), df.getOWLLiteral("process", "en")));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), bfoOccupies.getIRI(), df.getOWLLiteral("occupies temporal region", "en")));

        // EMMO style: UUID IRI + skos:prefLabel
        var emmoQty = df.getOWLClass(IRI.create("https://w3id.org/emmo#EMMO_02c0621e_a527_4790_8a0f_2bb51973c819"));
        var skosPrefLabel = df.getOWLAnnotationProperty(IRI.create("http://www.w3.org/2004/02/skos/core#prefLabel"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(emmoQty));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosPrefLabel, emmoQty.getIRI(), df.getOWLLiteral("PhysicalQuantity", "en")));

        // FIBO style: hyphenated prefix + multi-word rdfs:label
        var fiboOwnsAndControls = df.getOWLObjectProperty(IRI.create(
                "https://spec.edmcouncil.org/fibo/ontology/FND/OwnershipAndControl/OwnershipAndControl/ownsAndControls"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(fiboOwnsAndControls));
        om.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), fiboOwnsAndControls.getIRI(), df.getOWLLiteral("owns and controls")));

        OWLAxiom multiRuleAx = HeadlessAxiomBuilder.build(ont, Set.of(ont), Map.of(
                "axiom_type", "swrl_rule",
                "rule", "'process'(?p) ^ 'occupies temporal region'(?p, ?t) ^ "
                        + "'PhysicalQuantity'(?q) -> fibo-fnd-oac-oac:ownsAndControls(?p, ?q)"),
                true);
        SWRLRule multiRule = assertInstanceOf(SWRLRule.class, multiRuleAx);
        assertEquals(3, multiRule.getBody().size());
        assertEquals(1, multiRule.getHead().size());
        assertTrue(multiRule.getBody().stream().anyMatch(
                a -> a instanceof SWRLClassAtom c && c.getPredicate().equals(bfoProcess)));
        assertTrue(multiRule.getBody().stream().anyMatch(
                a -> a instanceof SWRLObjectPropertyAtom o && o.getPredicate().equals(bfoOccupies)));
        assertTrue(multiRule.getBody().stream().anyMatch(
                a -> a instanceof SWRLClassAtom c && c.getPredicate().equals(emmoQty)));
        assertTrue(multiRule.getHead().stream().anyMatch(
                a -> a instanceof SWRLObjectPropertyAtom o && o.getPredicate().equals(fiboOwnsAndControls)));
    }

    @Test
    void encodesBuiltInEntityArgumentsAndParsesSqwrlRingOperator() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        String ns = "http://example.org/sqwrl-ent#";
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/sqwrl-ent"));
        PrefixDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix(":", ns);
        om.setOntologyFormat(ont, fmt);

        var person = df.getOWLClass(IRI.create(ns + "Person"));
        var hasAge = df.getOWLDataProperty(IRI.create(ns + "hasAge"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(person));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(hasAge));

        // 1. Built-in entity arguments: temporal:Minutes (well-known CURIE) & Person (declared class)
        OWLAxiom temporalAx = HeadlessAxiomBuilder.build(ont, Set.of(ont), Map.of(
                "axiom_type", "swrl_rule",
                "rule", "temporal:add(?t, \"2013-02-17T00:10:00.0\", 10, temporal:Minutes) ^ "
                        + "abox:caa(Person, ?i) -> sqwrl:select(?t, ?i)"),
                true);
        SWRLRule temporalRule = assertInstanceOf(SWRLRule.class, temporalAx);
        assertTrue(SwrlRuleBuilder.isSqwrlQuery(temporalRule));
        var temporalAdd = temporalRule.getBody().stream()
                .filter(SWRLBuiltInAtom.class::isInstance)
                .map(SWRLBuiltInAtom.class::cast)
                .filter(b -> b.getPredicate().toString().equals(SwrlVocabulary.TEMPORAL_NS + "add"))
                .findFirst().orElseThrow();
        var minutesArg = assertInstanceOf(org.semanticweb.owlapi.model.SWRLVariable.class,
                temporalAdd.getArguments().get(3));
        assertEquals(SwrlVocabulary.TEMPORAL_NS + "Minutes", minutesArg.getIRI().toString());
        var aboxCaa = temporalRule.getBody().stream()
                .filter(SWRLBuiltInAtom.class::isInstance)
                .map(SWRLBuiltInAtom.class::cast)
                .filter(b -> b.getPredicate().toString().equals(SwrlVocabulary.ABOX_NS + "caa"))
                .findFirst().orElseThrow();
        var personArg = assertInstanceOf(org.semanticweb.owlapi.model.SWRLVariable.class,
                aboxCaa.getArguments().get(0));
        assertEquals(ns + "Person", personArg.getIRI().toString());

        // 2. SQWRL collection ring operator (°) parsed cleanly
        var parsedRing = SwrlRuleTextParser.parse(
                ":Person(?p) ^ :hasAge(?p, ?a) ^ sqwrl:makeSet(?s, ?a) ° sqwrl:size(?n, ?s) -> sqwrl:select(?n)");
        assertEquals(4, parsedRing.body().size());
        assertEquals(1, parsedRing.head().size());
        assertEquals("sqwrl:size", parsedRing.body().get(3).predicate());
    }
}
