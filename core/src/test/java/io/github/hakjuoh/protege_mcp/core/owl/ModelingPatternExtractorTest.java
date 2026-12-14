package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class ModelingPatternExtractorTest {

    @Test
    @SuppressWarnings("unchecked")
    void extractsRecurringRestrictionPatternsAndRelationSignatures() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/p#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/p"));

        OWLClass proc = df.getOWLClass(IRI.create(ns + "Process"));
        OWLClass c1 = df.getOWLClass(IRI.create(ns + "Cutting"));
        OWLClass c2 = df.getOWLClass(IRI.create(ns + "Drilling"));
        OWLClass machine = df.getOWLClass(IRI.create(ns + "Machine"));
        OWLObjectProperty uses = df.getOWLObjectProperty(IRI.create(ns + "uses"));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(c1, proc));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(c2, proc));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(c1, df.getOWLObjectSomeValuesFrom(uses, machine)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(c2, df.getOWLObjectSomeValuesFrom(uses, machine)));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(uses, proc));
        mgr.addAxiom(ont, df.getOWLObjectPropertyRangeAxiom(uses, machine));

        Map<String, Object> extracted = ModelingPatternExtractor.extract(ont, false);
        List<Map<String, Object>> patterns = (List<Map<String, Object>>) extracted.get("restriction_patterns");
        List<Map<String, Object>> sigs = (List<Map<String, Object>>) extracted.get("relation_signatures");

        assertFalse(patterns.isEmpty());
        assertEquals(2, patterns.get(0).get("support_count"));
        assertFalse(sigs.isEmpty());
        assertTrue(sigs.stream().anyMatch(s -> (ns + "uses").equals(s.get("property_iri"))));
    }
}
