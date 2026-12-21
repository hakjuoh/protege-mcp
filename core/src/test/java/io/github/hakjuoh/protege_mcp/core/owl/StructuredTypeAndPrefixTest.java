package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;

class StructuredTypeAndPrefixTest {

    @Test
    void structuredAxiomTypeRoundTripsAndPreservesSupportedCsv() {
        assertEquals(38, StructuredAxiomType.values().length);
        assertTrue(StructuredAxiomType.supportedCsv().startsWith("subclass_of, "));
        assertTrue(StructuredAxiomType.supportedCsv().endsWith(", datatype_definition"));
        for (StructuredAxiomType type : StructuredAxiomType.values()) {
            assertEquals(type, StructuredAxiomType.parse(type.wireName()));
            assertEquals(type, StructuredAxiomType.parse(" " + type.wireName().toUpperCase() + " "));
        }
        assertNull(StructuredAxiomType.parse(null));
        assertNull(StructuredAxiomType.parse(""));
        assertNull(StructuredAxiomType.parse("nonexistent_axiom"));
    }

    @Test
    void structuredEntityTypeParsesStrictAndFilterAliases() {
        assertEquals(StructuredEntityType.CLASS, StructuredEntityType.parseStrict("CLASS"));
        assertEquals(EntityType.NAMED_INDIVIDUAL,
                StructuredEntityType.parseStrict("individual").owlEntityType());
        assertNull(StructuredEntityType.parseStrict("named_individual", false));
        assertEquals(StructuredEntityType.INDIVIDUAL,
                StructuredEntityType.parseStrict("named_individual", true));

        assertEquals(StructuredEntityType.CLASS, StructuredEntityType.parseFilter("classes"));
        assertEquals(StructuredEntityType.OBJECT_PROPERTY,
                StructuredEntityType.parseFilter("objectproperty"));
        assertEquals(StructuredEntityType.OBJECT_PROPERTY,
                StructuredEntityType.parseFilter("object_properties"));
        assertEquals(StructuredEntityType.DATA_PROPERTY,
                StructuredEntityType.parseFilter("dataproperty"));
        assertEquals(StructuredEntityType.DATA_PROPERTY,
                StructuredEntityType.parseFilter("data_properties"));
        assertEquals(StructuredEntityType.ANNOTATION_PROPERTY,
                StructuredEntityType.parseFilter("annotationproperty"));
        assertEquals(StructuredEntityType.ANNOTATION_PROPERTY,
                StructuredEntityType.parseFilter("annotation_properties"));
        assertEquals(StructuredEntityType.INDIVIDUAL,
                StructuredEntityType.parseFilter("individuals"));
        assertEquals(StructuredEntityType.INDIVIDUAL,
                StructuredEntityType.parseFilter("named_individuals"));
        assertEquals(StructuredEntityType.DATATYPE,
                StructuredEntityType.parseFilter("datatypes"));
        assertNull(StructuredEntityType.parseFilter("all"));
        assertNull(StructuredEntityType.parseFilterStrict("all"));
        assertNull(StructuredEntityType.parseFilterStrict("  "));
        assertEquals(StructuredEntityType.OBJECT_PROPERTY,
                StructuredEntityType.parseFilterStrict("object_properties"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> StructuredEntityType.parseFilterStrict("property"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> StructuredEntityType.parseFilterStrict("bogus"));
    }

    @Test
    void headlessAxiomBuilderAndEntitySupportRespectOverriddenAndCustomPrefixes() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/prefix-test"));
        PrefixDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("r", "http://www.w3.org/2000/01/rdf-schema#");
        fmt.setPrefix("rdfs", "http://example.org/custom-rdfs#");
        fmt.setPrefix("owl", "http://example.org/custom-owl#");
        om.setOntologyFormat(ont, fmt);

        var customOwlThing = df.getOWLClass(IRI.create("http://example.org/custom-owl#Thing"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(customOwlThing));

        // 1. Custom prefix r:label expands to standard RDFS label
        OWLAxiom rLabelAx = HeadlessAxiomBuilder.build(ont, Set.of(ont), Map.of(
                "axiom_type", "annotation_assertion",
                "property", "r:label",
                "subject", "http://example.org/prefix-test#Item",
                "value", "Item"), false);
        assertEquals(df.getRDFSLabel(), ((OWLAnnotationAssertionAxiom) rLabelAx).getProperty());

        // 2. Overridden rdfs:label is NOT hijacked by built-in rdfs: shortcut
        OWLAxiom overriddenAx = HeadlessAxiomBuilder.build(ont, Set.of(ont), Map.of(
                "axiom_type", "annotation_assertion",
                "property", "rdfs:label",
                "subject", "http://example.org/prefix-test#Item",
                "value", "Custom"), false);
        assertEquals(IRI.create("http://example.org/custom-rdfs#label"),
                ((OWLAnnotationAssertionAxiom) overriddenAx).getProperty().getIRI());

        // 3. Overridden owl:Thing resolves to custom-owl#Thing, not built-in owl:Thing
        OWLClassExpression ce = HeadlessEntitySupport.parseClassExpression(
                ont, Set.of(ont), "owl:Thing", false);
        assertEquals(customOwlThing, ce);
        assertNotNull((OWLSubClassOfAxiom) df.getOWLSubClassOfAxiom(ce, df.getOWLThing()));
    }

    @Test
    void angleBracketedManchesterExpressionIsNotMistakenForOneIri() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology ont = om.createOntology(IRI.create("http://example.org/bracket-test"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLObjectProperty(IRI.create("http://example.org/p"))));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create("http://example.org/A"))));

        OWLClassExpression ce = HeadlessEntitySupport.parseClassExpression(
                ont, Set.of(ont), "<http://example.org/p> some <http://example.org/A>", false);
        assertEquals(df.getOWLObjectSomeValuesFrom(
                df.getOWLObjectProperty(IRI.create("http://example.org/p")),
                df.getOWLClass(IRI.create("http://example.org/A"))), ce);

        assertEquals(df.getOWLClass(IRI.create("http://example.org/A")),
                HeadlessEntitySupport.parseClassExpression(ont, Set.of(ont), "<http://example.org/A>", false));
    }
}
