package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class HeadlessEntitySupportBatchTest {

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
        assertNotNull(firstItems.get(0).get("match_type"));
        assertFalse(firstItems.get(0).containsKey("match_kind"));

        Map<String, Object> propSearch = HeadlessEntitySupport.searchEntities(
                ont, closure, "*", "object_property", 0, 10, false, "Process", "Machine");
        assertEquals(1, propSearch.get("count"));

        Map<String, Object> wildcardSearch = HeadlessEntitySupport.searchEntities(
                ont, closure, "Machining*Process", "class", 0, 10, false, null, null);
        assertEquals(1, wildcardSearch.get("count"));
        assertEquals(machining.getIRI().toString(),
                ((List<Map<String, Object>>) wildcardSearch.get("items")).get(0).get("iri"));

        Map<String, Object> multiTokenDefSearch = HeadlessEntitySupport.searchEntities(
                ont, closure, "manufacturing machine", "class", 0, 10, true, null, null);
        assertEquals(1, multiTokenDefSearch.get("count"));
        assertEquals(machining.getIRI().toString(),
                ((List<Map<String, Object>>) multiTokenDefSearch.get("items")).get(0).get("iri"));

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

    @Test
    @SuppressWarnings("unchecked")
    void axiomsForEntityCoversEveryPunOfAnIri() throws Exception {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology ont = m.createOntology(IRI.create("http://example.org/pun"));
        IRI dogIri = IRI.create("http://example.org/pun#Dog");
        OWLClass dog = df.getOWLClass(dogIri);
        OWLClass animal = df.getOWLClass(IRI.create("http://example.org/pun#Animal"));
        OWLClass species = df.getOWLClass(IRI.create("http://example.org/pun#Species"));
        m.addAxiom(ont, df.getOWLSubClassOfAxiom(dog, animal));
        m.addAxiom(ont, df.getOWLClassAssertionAxiom(species, df.getOWLNamedIndividual(dogIri)));

        Map<String, Object> out = HeadlessEntitySupport.axiomsForEntity(
                ont, ont.getImportsClosure(), dogIri.toString(), false, 0, 50);

        Map<String, Object> page = (Map<String, Object>) out.get("axioms");
        assertEquals(2, page.get("count"), "both the SubClassOf and the ClassAssertion are returned");
        assertEquals(2, ((List<?>) out.get("puns")).size(), "both pun types are reported");
        assertEquals("Class", ((Map<String, Object>) out.get("entity")).get("type"),
                "the primary pun is deterministic (class first)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void logicalRenderingsFollowTheAxiomPageInsteadOfRepeatingTheFirstLimit() throws Exception {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology ont = m.createOntology(IRI.create("http://example.org/paging"));
        OWLClass hub = df.getOWLClass(IRI.create("http://example.org/paging#Hub"));
        for (int i = 0; i < 5; i++) {
            m.addAxiom(ont, df.getOWLSubClassOfAxiom(
                    df.getOWLClass(IRI.create("http://example.org/paging#Sub" + i)), hub));
        }
        Set<OWLOntology> closure = ont.getImportsClosure();
        Map<String, Object> first = HeadlessEntitySupport.axiomsForEntity(
                ont, closure, "http://example.org/paging#Hub", false, 0, 2, true, "quantified");
        Map<String, Object> second = HeadlessEntitySupport.axiomsForEntity(
                ont, closure, "http://example.org/paging#Hub", false, 2, 2, true, "quantified");
        List<Map<String, Object>> firstItems = (List<Map<String, Object>>)
                ((Map<String, Object>) first.get("axioms")).get("items");
        List<Map<String, Object>> secondItems = (List<Map<String, Object>>)
                ((Map<String, Object>) second.get("axioms")).get("items");
        for (Map<String, Object> item : firstItems) {
            assertNotNull(item.get("logical_rendering"), "every logical item carries its rendering");
        }
        assertEquals(2, ((List<?>) first.get("logical_renderings")).size());
        assertEquals(2, ((List<?>) second.get("logical_renderings")).size());
        assertEquals(secondItems.get(0).get("logical_rendering"),
                ((List<?>) second.get("logical_renderings")).get(0),
                "page two's renderings are page two's axioms, not page one's again");
        assertNotEquals(firstItems.get(0).get("logical_rendering"),
                secondItems.get(0).get("logical_rendering"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadedScopeResolvesATermDeclaredOnlyInAnUnimportedLoadedOntology() throws Exception {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology a = m.createOntology(IRI.create("http://example.org/a"));
        OWLOntology b = m.createOntology(IRI.create("http://example.org/b"));
        OWLClass x = df.getOWLClass(IRI.create("http://example.org/b#X"));
        OWLClass y = df.getOWLClass(IRI.create("http://example.org/b#Y"));
        m.addAxiom(b, df.getOWLSubClassOfAxiom(x, y));

        Map<String, Object> out = HeadlessEntitySupport.axiomsForEntity(
                a, a.getImportsClosure(), m.getOntologies(), "http://example.org/b#X", false,
                WorkspaceScope.LOADED, false, 0, 50, false, LogicalRenderingService.FOL_STYLE_QUANTIFIED);
        assertEquals(1, ((Map<String, Object>) out.get("axioms")).get("count"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void domainAndRangeFiltersAcceptRegisteredCuries() throws Exception {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology ont = m.createOntology(IRI.create("http://example.org/curie"));
        org.semanticweb.owlapi.formats.TurtleDocumentFormat fmt =
                new org.semanticweb.owlapi.formats.TurtleDocumentFormat();
        fmt.setPrefix("ex:", "http://example.org/curie#");
        m.setOntologyFormat(ont, fmt);
        org.semanticweb.owlapi.model.OWLDataProperty name =
                df.getOWLDataProperty(IRI.create("http://example.org/curie#name"));
        org.semanticweb.owlapi.model.OWLObjectProperty owns =
                df.getOWLObjectProperty(IRI.create("http://example.org/curie#owns"));
        OWLClass person = df.getOWLClass(IRI.create("http://example.org/curie#Person"));
        m.addAxiom(ont, df.getOWLDataPropertyRangeAxiom(name, df.getOWLDatatype(
                IRI.create("http://www.w3.org/2001/XMLSchema#string"))));
        m.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(owns, person));
        Set<OWLOntology> closure = ont.getImportsClosure();

        Map<String, Object> byRange = HeadlessEntitySupport.searchEntities(
                ont, closure, "*", "data_property", 0, 50, false, null, "xsd:string");
        assertEquals(1, byRange.get("count"), "xsd:string CURIE matches the xsd:string range");
        Map<String, Object> byDomain = HeadlessEntitySupport.searchEntities(
                ont, closure, "*", "object_property", 0, 50, false, "ex:Person", null);
        assertEquals(1, byDomain.get("count"), "ex:Person CURIE matches the domain");
    }
}
