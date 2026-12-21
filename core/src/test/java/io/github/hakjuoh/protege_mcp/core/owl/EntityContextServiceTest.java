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

    @Test
    @SuppressWarnings("unchecked")
    void computesGranularVisualCategoriesForSingleRootAndMultiRootHierarchies() throws Exception {
        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = man.getOWLDataFactory();

        // 1. BFO-like single-root binary-disjoint hierarchy: Entity -> {Continuant, Occurrent} -> {Process, ...} -> Leaf
        OWLOntology bfoLike = man.createOntology(IRI.create("https://example.org/bfo-like"));
        OWLClass entity = df.getOWLClass(IRI.create(NS + "Entity"));
        OWLClass cont = df.getOWLClass(IRI.create(NS + "Continuant"));
        OWLClass occ = df.getOWLClass(IRI.create(NS + "Occurrent"));
        OWLClass proc = df.getOWLClass(IRI.create(NS + "Process"));
        OWLClass temp = df.getOWLClass(IRI.create(NS + "TemporalRegion"));
        OWLClass leaf = df.getOWLClass(IRI.create(NS + "TrainingProcess"));
        man.addAxiom(bfoLike, df.getOWLSubClassOfAxiom(cont, entity));
        man.addAxiom(bfoLike, df.getOWLSubClassOfAxiom(occ, entity));
        man.addAxiom(bfoLike, df.getOWLDisjointClassesAxiom(cont, occ));
        man.addAxiom(bfoLike, df.getOWLSubClassOfAxiom(proc, occ));
        man.addAxiom(bfoLike, df.getOWLSubClassOfAxiom(temp, occ));
        man.addAxiom(bfoLike, df.getOWLDisjointClassesAxiom(proc, temp));
        man.addAxiom(bfoLike, df.getOWLSubClassOfAxiom(leaf, proc));

        assertEquals("Process", visualCategory(bfoLike, leaf));
        assertEquals("Occurrent", visualCategory(bfoLike, occ));
        assertEquals("Class", visualCategory(bfoLike, entity));

        // 2. DOLCE-like single-root N-way hierarchy: Particular -> {Abstract, Endurant, Perdurant} -> Leaf
        OWLOntology dolceLike = man.createOntology(IRI.create("https://example.org/dolce-like"));
        OWLClass particular = df.getOWLClass(IRI.create(NS + "Particular"));
        OWLClass abs = df.getOWLClass(IRI.create(NS + "Abstract"));
        OWLClass endu = df.getOWLClass(IRI.create(NS + "Endurant"));
        OWLClass perd = df.getOWLClass(IRI.create(NS + "Perdurant"));
        OWLClass accomp = df.getOWLClass(IRI.create(NS + "Accomplishment"));
        man.addAxiom(dolceLike, df.getOWLSubClassOfAxiom(abs, particular));
        man.addAxiom(dolceLike, df.getOWLSubClassOfAxiom(endu, particular));
        man.addAxiom(dolceLike, df.getOWLSubClassOfAxiom(perd, particular));
        man.addAxiom(dolceLike, df.getOWLSubClassOfAxiom(accomp, perd));

        assertEquals("Perdurant", visualCategory(dolceLike, accomp));

        // 3. Multi-root hierarchy: Service -> FinancialService, Role -> PartyRole -> Preserves top root
        OWLOntology multiRoot = man.createOntology(IRI.create("https://example.org/multi-root"));
        OWLClass svc = df.getOWLClass(IRI.create(NS + "Service"));
        OWLClass finSvc = df.getOWLClass(IRI.create(NS + "FinancialService"));
        OWLClass role = df.getOWLClass(IRI.create(NS + "Role"));
        OWLClass partyRole = df.getOWLClass(IRI.create(NS + "PartyRole"));
        man.addAxiom(multiRoot, df.getOWLSubClassOfAxiom(finSvc, svc));
        man.addAxiom(multiRoot, df.getOWLSubClassOfAxiom(partyRole, role));

        assertEquals("Service", visualCategory(multiRoot, finSvc));
        assertEquals("Role", visualCategory(multiRoot, partyRole));
    }

    @Test
    @SuppressWarnings("unchecked")
    void hierarchyDepthTreatsImplicitAndExplicitOwlThingConsistently() throws Exception {
        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = man.getOWLDataFactory();
        OWLOntology ont = man.createOntology(IRI.create("https://example.org/depth"));
        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        OWLClass c = df.getOWLClass(IRI.create(NS + "C"));
        OWLClass d = df.getOWLClass(IRI.create(NS + "D"));
        man.addAxiom(ont, df.getOWLDeclarationAxiom(a));
        man.addAxiom(ont, df.getOWLSubClassOfAxiom(b, a));
        man.addAxiom(ont, df.getOWLSubClassOfAxiom(c, a));
        man.addAxiom(ont, df.getOWLSubClassOfAxiom(d, c));

        assertEquals(1, hierarchyDepth(ont, a));
        assertEquals(2, hierarchyDepth(ont, b));
        assertEquals(2, hierarchyDepth(ont, c));
        assertEquals(3, hierarchyDepth(ont, d));

        man.addAxiom(ont, df.getOWLSubClassOfAxiom(a, df.getOWLThing()));
        assertEquals(1, hierarchyDepth(ont, a));
        assertEquals(2, hierarchyDepth(ont, b));
        assertEquals(2, hierarchyDepth(ont, c));
        assertEquals(3, hierarchyDepth(ont, d));
    }

    @SuppressWarnings("unchecked")
    private static int hierarchyDepth(OWLOntology ont, OWLClass target) {
        Map<String, Object> ctx = HeadlessEntitySupport.entityContext(
                ont, Set.of(ont), target.getIRI().toString(), true, 20,
                new EntityContextService.Options(false, 1, 32, 64, false, true, false),
                null, null);
        List<Map<String, Object>> entities = (List<Map<String, Object>>) ctx.get("entities");
        Map<String, Object> meta = (Map<String, Object>) entities.get(0).get("visual_metadata");
        return ((Number) meta.get("hierarchy_depth")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static String visualCategory(OWLOntology ont, OWLClass target) {
        Map<String, Object> ctx = HeadlessEntitySupport.entityContext(
                ont, Set.of(ont), target.getIRI().toString(), true, 20,
                new EntityContextService.Options(false, 1, 32, 64, false, true, false),
                null, null);
        List<Map<String, Object>> entities = (List<Map<String, Object>>) ctx.get("entities");
        Map<String, Object> nb = (Map<String, Object>) entities.get(0).get("neighborhood");
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) nb.get("nodes");
        Map<String, Object> visual = (Map<String, Object>) nodes.get(0).get("visual");
        return String.valueOf(visual.get("category"));
    }
}
