package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class HeadlessEntitySupportBatchTest {

    @Test
    void propertyFiltersExpandRegisteredPrefixesAndAcceptBracketedIris() throws Exception {
        var manager = OWLManager.createOWLOntologyManager();
        var data = manager.getOWLDataFactory();
        var ontology = manager.createOntology();
        String namespace = "http://example.org/test#";
        var format = new TurtleDocumentFormat();
        format.setPrefix("ex:", namespace);
        manager.setOntologyFormat(ontology, format);
        var person = data.getOWLClass(IRI.create(namespace + "Person"));
        var owns = data.getOWLObjectProperty(IRI.create(namespace + "owns"));
        var name = data.getOWLDataProperty(IRI.create(namespace + "name"));
        manager.addAxiom(ontology, data.getOWLObjectPropertyDomainAxiom(owns, person));
        manager.addAxiom(ontology, data.getOWLDataPropertyDomainAxiom(name, person));
        var stringType = data.getOWLDatatype(IRI.create("http://www.w3.org/2001/XMLSchema#string"));
        manager.addAxiom(ontology, data.getOWLDataPropertyRangeAxiom(name, stringType));

        assertEquals(1, HeadlessEntitySupport.searchEntities(
                ontology, Set.of(ontology), "*", "object_property", 0, 10, false, "ex:Person", null).get("count"));
        assertEquals(1, HeadlessEntitySupport.searchEntities(
                ontology, Set.of(ontology), "*", "data_property", 0, 10, false,
                "<" + namespace + "Person>", "xsd:string").get("count"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchSearchAndEntityContextWithDefinitionsDomainRangeAndVisualMetadata() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/test#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/test"));

        OWLClass root = df.getOWLClass(IRI.create(ns + "Process"));
        OWLClass machining = df.getOWLClass(IRI.create(ns + "MachiningProcess"));
        OWLClass machine = df.getOWLClass(IRI.create(ns + "Machine"));
        OWLObjectProperty uses = df.getOWLObjectProperty(IRI.create(ns + "usesMachine"));

        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(root));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(machining));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(machine));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(uses));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(machining, root));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(machining, df.getOWLObjectSomeValuesFrom(uses, machine)));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(uses, root));
        mgr.addAxiom(ont, df.getOWLObjectPropertyRangeAxiom(uses, machine));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getOWLAnnotationProperty(IRI.create("http://www.w3.org/2004/02/skos/core#definition")),
                machining.getIRI(),
                df.getOWLLiteral("A manufacturing process that shapes material using a machine.")));

        Set<OWLOntology> closure = ont.getImportsClosure();

        Map<String, Object> batchSearch = HeadlessEntitySupport.searchEntitiesBatch(
                ont, closure, List.of("MachiningProcess", "Machine"), "class", 0, 10, true, null, null);
        assertEquals(2, batchSearch.get("query_count"));
        List<Map<String, Object>> results = (List<Map<String, Object>>) batchSearch.get("results");
        assertEquals(2, results.size());
        List<Map<String, Object>> firstItems = (List<Map<String, Object>>) results.get(0).get("items");
        assertFalse(firstItems.isEmpty());
        assertNotNull(firstItems.get(0).get("definition"));

        Map<String, Object> propSearch = HeadlessEntitySupport.searchEntities(
                ont, closure, "*", "object_property", 0, 10, false, "Process", "Machine");
        assertEquals(1, propSearch.get("count"));

        var opts = new EntityContextService.Options(false, 1, 64, 128, false, true, false);
        Map<String, Object> batchCtx = HeadlessEntitySupport.entityContextBatch(
                ont, closure, List.of("MachiningProcess", "MissingTerm"), true, 20, opts, null, null);
        assertEquals(1, batchCtx.get("count"));
        assertEquals(List.of("MissingTerm"), batchCtx.get("not_found"));
        List<Map<String, Object>> cards = (List<Map<String, Object>>) batchCtx.get("entities");
        Map<String, Object> visual = (Map<String, Object>) cards.get(0).get("visual_metadata");
        assertNotNull(visual);
        assertTrue(((List<?>) visual.get("outgoing_object_properties")).contains(uses.getIRI().toString()));
        assertTrue(((List<?>) visual.get("cluster_roots")).contains(root.getIRI().toString()));

        Map<String, Object> defBodyAxioms = HeadlessEntitySupport.axiomsForEntity(
                ont, closure, "MachiningProcess", false, 0, 20, true,
                LogicalRenderingService.FOL_STYLE_DEFINITION_BODY);
        List<Map<String, Object>> renderings =
                (List<Map<String, Object>>) defBodyAxioms.get("logical_renderings");
        assertFalse(renderings.isEmpty());
        assertFalse(((List<?>) renderings.get(0).get("referenced_entities")).isEmpty());
    }
}
