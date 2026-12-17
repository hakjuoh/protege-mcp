package io.github.hakjuoh.protege_mcp.template.ottr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessAxiomBuilder;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.template.OttrTemplateParser;
import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;

/** OTTR output is read like the same triples in a Turtle ontology and survives the structured-operation hop. */
class OttrOwlRoundTripTest {

    private static final String EX = "http://example.org/";
    private static final String HEADER = """
            @prefix ex: <http://example.org/> .
            @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
            @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
            @prefix owl: <http://www.w3.org/2002/07/owl#> .
            @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
            @prefix ottr: <http://ns.ottr.xyz/0.4/> .
            """;

    private static TemplateCompiler.Result compile(String body) {
        return TemplateCompiler.compile(OttrTemplateParser.parse(HEADER + body, "t.stottr"), Map.of());
    }

    private static Set<OWLAxiom> apply(TemplateCompiler.Result compiled) {
        OWLOntologyManager manager = OwlManagers.create();
        OWLOntology ontology;
        try {
            ontology = manager.createOntology(IRI.create("http://example.org/target"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        for (Map<String, Object> op : compiled.operations()) {
            OWLAxiom axiom = HeadlessAxiomBuilder.build(ontology, Set.of(ontology), op, false);
            manager.addAxiom(ontology, axiom);
        }
        return ontology.getAxioms();
    }

    @Test
    void restrictionsPropertyAxiomsAndAssertionsRoundTrip() {
        TemplateCompiler.Result compiled = compile("""
                ottr:Triple(ex:C, rdf:type, owl:Class) .
                ottr:Triple(ex:A, rdf:type, owl:Class) .
                ottr:Triple(ex:p, rdf:type, owl:ObjectProperty) .
                ottr:Triple(ex:d, rdf:type, owl:DatatypeProperty) .
                ottr:Triple(ex:C, rdfs:subClassOf, _:r) .
                ottr:Triple(_:r, rdf:type, owl:Restriction) .
                ottr:Triple(_:r, owl:onProperty, ex:p) .
                ottr:Triple(_:r, owl:someValuesFrom, ex:A) .
                ottr:Triple(ex:p, rdfs:domain, ex:C) .
                ottr:Triple(ex:d, rdfs:range, xsd:integer) .
                ottr:Triple(ex:p, rdf:type, owl:TransitiveProperty) .
                ottr:Triple(ex:rex, rdf:type, ex:C) .
                ottr:Triple(ex:rex, ex:d, 5) .
                ottr:Triple(ex:rex, ex:p, ex:rex) .
                """);
        assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

        Set<OWLAxiom> actual = apply(compiled);
        OWLDataFactory df = OwlManagers.create().getOWLDataFactory();
        OWLClass c = df.getOWLClass(IRI.create(EX + "C"));
        OWLClass a = df.getOWLClass(IRI.create(EX + "A"));
        OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(EX + "p"));
        var d = df.getOWLDataProperty(IRI.create(EX + "d"));
        var rex = df.getOWLNamedIndividual(IRI.create(EX + "rex"));
        Set<OWLAxiom> expected = Set.of(
                df.getOWLSubClassOfAxiom(c, df.getOWLObjectSomeValuesFrom(p, a)),
                df.getOWLObjectPropertyDomainAxiom(p, c),
                df.getOWLDataPropertyRangeAxiom(d, df.getIntegerOWLDatatype()),
                df.getOWLTransitiveObjectPropertyAxiom(p),
                df.getOWLClassAssertionAxiom(c, rex),
                df.getOWLDataPropertyAssertionAxiom(d, rex, df.getOWLLiteral(5)),
                df.getOWLObjectPropertyAssertionAxiom(p, rex, rex));
        assertTrue(actual.containsAll(expected), () -> "missing "
                + expected.stream().filter(x -> !actual.contains(x)).toList() + " in " + actual);
    }

    @Test
    void undeclaredPredicatesAreAnnotationsLikeInATurtleFile() {
        TemplateCompiler.Result compiled = compile("ottr:Triple(ex:s, ex:related, ex:o) .\n");
        assertTrue(compiled.success(), () -> compiled.diagnostics().toString());
        assertEquals(1, compiled.operations().size());
        assertEquals("annotation_assertion", compiled.operations().get(0).get("axiom_type"));
        assertEquals(EX + "o", compiled.operations().get(0).get("value_iri"));
    }

    @Test
    void unmappedTriplesAndAnonymousIndividualsFailClosedInsteadOfBeingDropped() {
        TemplateCompiler.Result unmapped = compile("ottr:Triple(ex:s, owl:futureVocabulary, ex:o) .\n");
        assertFalse(unmapped.success());
        assertTrue(unmapped.diagnostics().stream().anyMatch(d -> "ottr_unmapped_triples".equals(d.code())));

        TemplateCompiler.Result anonymous = compile("ottr:Triple(ex:s, rdf:type, ex:Thing) .\n"
                + "ottr:Triple(_:b, rdf:type, ex:Thing) .\n");
        assertFalse(anonymous.success());
        assertTrue(anonymous.diagnostics().stream().anyMatch(d -> "unsupported_owl_axiom".equals(d.code())),
                () -> anonymous.diagnostics().toString());
    }

    @Test
    void compilationIsDeterministic() {
        String body = """
                ottr:Triple(ex:C, rdf:type, owl:Class) .
                ottr:Triple(ex:C, rdfs:subClassOf, _:r) .
                ottr:Triple(_:r, rdf:type, owl:Restriction) .
                ottr:Triple(_:r, owl:onProperty, ex:p) .
                ottr:Triple(_:r, owl:someValuesFrom, ex:A) .
                ottr:Triple(ex:p, rdf:type, owl:ObjectProperty) .
                """;
        assertEquals(compile(body).operations(), compile(body).operations());
    }
}
