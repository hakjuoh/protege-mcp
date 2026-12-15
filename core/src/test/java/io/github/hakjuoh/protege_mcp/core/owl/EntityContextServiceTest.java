package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

class EntityContextServiceTest {

    private static final String NS = "https://example.org/ont#";

    @Test
    void returnsDeterministicSiblingsDepth2NeighborsAndInferredHintsWithCycleSafety() throws Exception {
        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = man.getOWLDataFactory();
        OWLOntology ont = man.createOntology(IRI.create("https://example.org/ont"));
        OWLClass root = df.getOWLClass(IRI.create(NS + "Root"));
        OWLClass parent = df.getOWLClass(IRI.create(NS + "Parent"));
        OWLClass target = df.getOWLClass(IRI.create(NS + "Target"));
        OWLClass sibB = df.getOWLClass(IRI.create(NS + "SiblingB"));
        OWLClass sibA = df.getOWLClass(IRI.create(NS + "SiblingA"));
        OWLClass child = df.getOWLClass(IRI.create(NS + "Child"));

        man.addAxiom(ont, df.getOWLSubClassOfAxiom(parent, root));
        man.addAxiom(ont, df.getOWLSubClassOfAxiom(target, parent));
        man.addAxiom(ont, df.getOWLSubClassOfAxiom(sibB, parent));
        man.addAxiom(ont, df.getOWLSubClassOfAxiom(sibA, parent));
        man.addAxiom(ont, df.getOWLSubClassOfAxiom(child, target));
        // Cycle: Root subClassOf Child
        man.addAxiom(ont, df.getOWLSubClassOfAxiom(root, child));

        OWLReasoner reasoner = new ReasonerFactory().createReasoner(ont);
        try {
            Map<String, Object> ctx = HeadlessEntitySupport.entityContext(
                    ont, Set.of(ont), NS + "Target", true, 50,
                    new EntityContextService.Options(true, 2, 64, 128, true),
                    reasoner, "INITIALIZED");

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> entities = (List<Map<String, Object>>) ctx.get("entities");
            assertEquals(1, entities.size());
            Map<String, Object> card = entities.get(0);

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> siblings = (List<Map<String, Object>>) card.get("siblings");
            assertEquals(2, siblings.size());
            assertEquals(NS + "SiblingA", siblings.get(0).get("iri"));
            assertEquals(NS + "SiblingB", siblings.get(1).get("iri"));

            @SuppressWarnings("unchecked")
            Map<String, Object> nb = (Map<String, Object>) card.get("neighborhood");
            assertEquals(2, nb.get("depth"));
            assertEquals(false, nb.get("truncated"));
            assertTrue(((Number) nb.get("node_count")).intValue() >= 4);

            @SuppressWarnings("unchecked")
            Map<String, Object> inferred = (Map<String, Object>) card.get("inferred");
            assertEquals(true, inferred.get("available"));

            var visCtx = HeadlessEntitySupport.entityContext(
                    ont, Set.of(ont), NS + "Target", true, 50,
                    new EntityContextService.Options(false, 1, 64, 128, true, true, false),
                    reasoner, "INITIALIZED");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> visEntities = (List<Map<String, Object>>) visCtx.get("entities");
            @SuppressWarnings("unchecked")
            Map<String, Object> visNb = (Map<String, Object>) visEntities.get(0).get("neighborhood");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> visEdges = (List<Map<String, Object>>) visNb.get("edges");
            assertTrue(visEdges.stream().anyMatch(e -> "inferred".equals(e.get("relation_kind"))
                    && (NS + "Root").equals(e.get("target"))));
        } finally {
            reasoner.dispose();
        }
    }

    @Test
    void enforcesNodeAndEdgeCapsWithTruncatedFlagOnHighFanOut() throws Exception {
        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = man.getOWLDataFactory();
        OWLOntology ont = man.createOntology(IRI.create("https://example.org/ont"));
        OWLClass hub = df.getOWLClass(IRI.create(NS + "Hub"));
        for (int i = 0; i < 30; i++) {
            OWLClass leaf = df.getOWLClass(IRI.create(NS + "Leaf" + String.format("%02d", i)));
            man.addAxiom(ont, df.getOWLSubClassOfAxiom(leaf, hub));
        }

        Map<String, Object> ctx = HeadlessEntitySupport.entityContext(
                ont, Set.of(ont), NS + "Hub", true, 50,
                new EntityContextService.Options(false, 2, 5, 10, false),
                null, null);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entities = (List<Map<String, Object>>) ctx.get("entities");
        @SuppressWarnings("unchecked")
        Map<String, Object> nb = (Map<String, Object>) entities.get(0).get("neighborhood");
        assertEquals(true, nb.get("truncated"));
        assertTrue(((Number) nb.get("node_count")).intValue() <= 5);
        assertTrue(((Number) nb.get("edge_count")).intValue() <= 10);
        assertFalse(entities.get(0).containsKey("inferred"));
    }
}
