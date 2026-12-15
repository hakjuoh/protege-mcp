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
        assertEquals(2, patterns.get(0).get("covered_siblings"));
        assertEquals(2, patterns.get(0).get("total_siblings"));
        assertEquals(1.0, patterns.get(0).get("coverage_ratio"));
        assertFalse(sigs.isEmpty());
        assertTrue(sigs.stream().anyMatch(s -> (ns + "uses").equals(s.get("property_iri"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void extractsEquivalentTwinPatternsNestedFillersAndRichRelationSignatures() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/p2#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/p2"));

        OWLClass info = df.getOWLClass(IRI.create(ns + "Information"));
        OWLClass alg = df.getOWLClass(IRI.create(ns + "Algorithm"));
        OWLClass encAlg = df.getOWLClass(IRI.create(ns + "EncodedAlgorithm"));
        OWLClass encSort = df.getOWLClass(IRI.create(ns + "EncodedSort"));
        OWLClass sortAlg = df.getOWLClass(IRI.create(ns + "SortAlgorithm"));
        OWLClass encSearch = df.getOWLClass(IRI.create(ns + "EncodedSearch"));
        OWLClass searchAlg = df.getOWLClass(IRI.create(ns + "SearchAlgorithm"));
        OWLObjectProperty concretizes = df.getOWLObjectProperty(IRI.create(ns + "concretizes"));
        OWLObjectProperty isConcretizedBy = df.getOWLObjectProperty(IRI.create(ns + "isConcretizedBy"));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(encSort, encAlg));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(encSearch, encAlg));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(sortAlg, alg));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(searchAlg, alg));

        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(encSort,
                df.getOWLObjectIntersectionOf(encAlg, df.getOWLObjectSomeValuesFrom(concretizes, sortAlg))));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(encSearch,
                df.getOWLObjectIntersectionOf(encAlg, df.getOWLObjectSomeValuesFrom(concretizes, searchAlg))));

        var complexDomain = df.getOWLObjectUnionOf(info, encAlg);
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(concretizes, complexDomain));
        mgr.addAxiom(ont, df.getOWLObjectPropertyRangeAxiom(concretizes, alg));
        mgr.addAxiom(ont, df.getOWLInverseObjectPropertiesAxiom(concretizes, isConcretizedBy));
        mgr.addAxiom(ont, df.getOWLFunctionalObjectPropertyAxiom(concretizes));

        Map<String, Object> extracted = ModelingPatternExtractor.extract(ont, false);
        List<Map<String, Object>> twins = (List<Map<String, Object>>) extracted.get("twin_patterns");
        assertTrue(twins.stream().anyMatch(t ->
                (ns + "EncodedAlgorithm").equals(t.get("source_parent_iri"))
                        && (ns + "Algorithm").equals(t.get("target_parent_iri"))
                        && Integer.valueOf(2).equals(t.get("support_count"))));

        List<Map<String, Object>> sigs = (List<Map<String, Object>>) extracted.get("relation_signatures");
        Map<String, Object> concSig = sigs.stream()
                .filter(s -> (ns + "concretizes").equals(s.get("property_iri")))
                .findFirst().orElseThrow();
        assertFalse(((List<?>) concSig.get("domains")).isEmpty());
        assertEquals(ns + "isConcretizedBy", concSig.get("inverse_property"));
        assertTrue(((List<?>) concSig.get("characteristics")).contains("functional"));
    }
}
