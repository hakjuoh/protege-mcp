package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class OntologySummaryServiceTest {

    private static final String NS = "https://example.org/summary#";
    private static final IRI IAO_DEF = IRI.create("http://purl.obolibrary.org/obo/IAO_0000115");
    private static final IRI SKOS_PREF = IRI.create("http://www.w3.org/2004/02/skos/core#prefLabel");

    @Test
    @SuppressWarnings("unchecked")
    void computesRelationalDensityDocumentationCoverageAndHierarchyBalanceForRichOntology()
            throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/summary"));

        OWLClass animal = df.getOWLClass(IRI.create(NS + "Animal"));
        OWLClass mammal = df.getOWLClass(IRI.create(NS + "Mammal"));
        OWLClass dog = df.getOWLClass(IRI.create(NS + "Dog"));
        OWLClass rock = df.getOWLClass(IRI.create(NS + "Rock"));
        OWLObjectProperty hasPart = df.getOWLObjectProperty(IRI.create(NS + "hasPart"));
        OWLDataProperty age = df.getOWLDataProperty(IRI.create(NS + "age"));
        OWLAnnotationProperty defProp = df.getOWLAnnotationProperty(IAO_DEF);
        OWLAnnotationProperty prefProp = df.getOWLAnnotationProperty(SKOS_PREF);

        for (OWLClass c : new OWLClass[] { animal, mammal, dog, rock }) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasPart));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(age));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(mammal, animal));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(dog, mammal));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(dog, df.getOWLObjectSomeValuesFrom(hasPart, animal)));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(hasPart, animal));
        mgr.addAxiom(ont, df.getOWLDataPropertyDomainAxiom(age, animal));

        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), animal.getIRI(),
                df.getOWLLiteral("Animal")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(prefProp, dog.getIRI(),
                df.getOWLLiteral("Domestic Dog")));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(defProp));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), defProp.getIRI(),
                df.getOWLLiteral("definition")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(defProp, animal.getIRI(),
                df.getOWLLiteral("A multicellular organism.")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(defProp, hasPart.getIRI(),
                df.getOWLLiteral("Mereological parthood relation.")));

        Map<String, Object> summary = OntologySummaryService.summarize(ont, false, 80);

        Map<String, Object> density = (Map<String, Object>) summary.get("relational_density");
        assertNotNull(density);
        assertEquals(3, density.get("sub_class_of_axioms"));
        assertEquals(2, density.get("named_taxonomic_sub_class_of_axioms"));
        assertEquals(1, density.get("restriction_sub_class_of_axioms"));
        assertEquals(3, density.get("non_taxonomic_logical_axioms"));
        assertEquals(1, density.get("object_property_axioms"));
        assertEquals(1, density.get("data_property_axioms"));
        assertEquals(0.6, density.get("ratio"));
        assertEquals(1.5, density.get("non_taxonomic_to_taxonomic_ratio"));

        Map<String, Object> coverage = (Map<String, Object>) summary.get("documentation_coverage");
        assertNotNull(coverage);
        assertEquals(6, coverage.get("owned_entities"));
        assertEquals(6, coverage.get("definable_entities"));
        assertEquals(2, coverage.get("preferred_label_count"));
        assertEquals(2, coverage.get("definition_count"));
        assertTrue(((Number) coverage.get("preferred_label_rate")).doubleValue() > 0.3);

        Map<String, Object> balance = (Map<String, Object>) summary.get("hierarchy_balance");
        assertNotNull(balance);
        assertEquals(4, balance.get("class_count"));
        assertEquals(2, balance.get("root_class_count"));
        assertEquals(2, balance.get("leaf_class_count"));
        assertEquals(3, balance.get("max_depth"));
        assertEquals(1, balance.get("isolated_class_count"));
        assertEquals(0.25, balance.get("isolated_class_ratio"));
        assertEquals(1, balance.get("max_branching_factor"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void emptyAndCyclicHierarchiesDoNotDivideByZeroOrLoop() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology empty = mgr.createOntology(IRI.create("https://example.org/empty"));

        Map<String, Object> emptySummary = OntologySummaryService.summarize(empty, false, 80);
        Map<String, Object> emptyBalance = (Map<String, Object>) emptySummary.get("hierarchy_balance");
        assertEquals(0, emptyBalance.get("class_count"));
        assertEquals(0, emptyBalance.get("max_depth"));
        assertEquals(0.0, emptyBalance.get("mean_depth"));
        assertEquals(0.0, emptyBalance.get("isolated_class_ratio"));
        Map<String, Object> emptyCov = (Map<String, Object>) emptySummary.get("documentation_coverage");
        assertEquals(1.0, emptyCov.get("preferred_label_rate"));

        OWLOntology cyclic = mgr.createOntology(IRI.create("https://example.org/cyclic"));
        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        mgr.addAxiom(cyclic, df.getOWLDeclarationAxiom(a));
        mgr.addAxiom(cyclic, df.getOWLDeclarationAxiom(b));
        mgr.addAxiom(cyclic, df.getOWLSubClassOfAxiom(a, b));
        mgr.addAxiom(cyclic, df.getOWLSubClassOfAxiom(b, a));

        Map<String, Object> cyclicSummary = OntologySummaryService.summarize(cyclic, false, 80);
        Map<String, Object> cyclicBalance = (Map<String, Object>) cyclicSummary.get("hierarchy_balance");
        assertEquals(2, cyclicBalance.get("class_count"));
        assertEquals(1, cyclicBalance.get("max_depth"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void multipleInheritanceUsesTheLongestPathDepth() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology o = mgr.createOntology(IRI.create("https://example.org/diamond"));
        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        OWLClass b2 = df.getOWLClass(IRI.create(NS + "B2"));
        OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
        OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
        for (OWLClass x : new OWLClass[] {a, b, b2, c, d}) {
            mgr.addAxiom(o, df.getOWLDeclarationAxiom(x));
        }
        mgr.addAxiom(o, df.getOWLSubClassOfAxiom(b, a));
        mgr.addAxiom(o, df.getOWLSubClassOfAxiom(c, a));
        mgr.addAxiom(o, df.getOWLSubClassOfAxiom(b2, b));
        mgr.addAxiom(o, df.getOWLSubClassOfAxiom(c, b2));
        mgr.addAxiom(o, df.getOWLSubClassOfAxiom(d, c));
        Map<String, Object> balance = (Map<String, Object>)
                OntologySummaryService.summarize(o, false, 80).get("hierarchy_balance");
        assertEquals(5, balance.get("max_depth"), "A>B>B2>C>D is the longest path");
        assertEquals(3.0, balance.get("mean_depth"), "depths 1,2,3,4,5 average 3.0");
    }
}
