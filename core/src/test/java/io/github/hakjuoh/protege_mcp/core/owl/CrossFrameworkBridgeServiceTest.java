package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class CrossFrameworkBridgeServiceTest {

    @Test
    void simulateMergeDetectsPunningDomainDivergenceAndUnsatisfiabilityWithoutMutating() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();

        OWLOntology ontA = mgr.createOntology(IRI.create("https://example.org/ont-a"));
        OWLClass clsA = df.getOWLClass(IRI.create("https://example.org/ont-a#Sensor"));
        OWLClass clsShared = df.getOWLClass(IRI.create("https://example.org/shared#Token"));
        OWLObjectProperty rel = df.getOWLObjectProperty(IRI.create("https://example.org/shared#rel"));
        mgr.addAxiom(ontA, df.getOWLDeclarationAxiom(clsA));
        mgr.addAxiom(ontA, df.getOWLDeclarationAxiom(clsShared));
        mgr.addAxiom(ontA, df.getOWLDeclarationAxiom(rel));
        mgr.addAxiom(ontA, df.getOWLObjectPropertyDomainAxiom(rel, clsA));
        mgr.addAxiom(ontA, df.getOWLSubClassOfAxiom(clsA, clsShared));

        OWLOntology ontB = mgr.createOntology(IRI.create("https://example.org/ont-b"));
        OWLClass clsB = df.getOWLClass(IRI.create("https://example.org/ont-b#Device"));
        mgr.addAxiom(ontB, df.getOWLDeclarationAxiom(clsB));
        mgr.addAxiom(ontB, df.getOWLDeclarationAxiom(df.getOWLNamedIndividual(clsShared.getIRI())));
        mgr.addAxiom(ontB, df.getOWLObjectPropertyDomainAxiom(rel, clsB));
        mgr.addAxiom(ontB, df.getOWLDisjointClassesAxiom(clsA, clsShared));

        int axiomsABefore = ontA.getAxiomCount();
        Map<String, Object> sim = CrossFrameworkBridgeService.simulateMerge(
                ontA,
                List.of(new CrossFrameworkBridgeService.IncomingOntology("ont-b", ontB)),
                new ReasonerFactory(),
                30_000L);

        assertEquals(axiomsABefore, ontA.getAxiomCount());
        assertEquals(true, sim.get("review_required"));
        assertFalse(((List<?>) sim.get("punning_conflicts")).isEmpty());
        assertFalse(((List<?>) sim.get("domain_range_divergences")).isEmpty());

        @SuppressWarnings("unchecked")
        Map<String, Object> reasoning = (Map<String, Object>) sim.get("reasoning");
        assertEquals(true, reasoning.get("checked"));
        assertEquals(true, reasoning.get("merged_consistent"));
        assertFalse(((List<?>) reasoning.get("new_unsatisfiable_classes")).isEmpty());
    }

    @Test
    void compileBridgeBuildsStandaloneModuleWithMappingsAndComplexAlignments() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();

        OWLOntology ontA = mgr.createOntology(IRI.create("https://example.org/fw-a"));
        OWLClass measurementA = df.getOWLClass(IRI.create("https://example.org/fw-a#QuantityValue"));
        OWLClass qualityA = df.getOWLClass(IRI.create("https://example.org/fw-a#Quality"));
        OWLObjectProperty measuresA = df.getOWLObjectProperty(IRI.create("https://example.org/fw-a#measures"));
        mgr.addAxiom(ontA, df.getOWLDeclarationAxiom(measurementA));
        mgr.addAxiom(ontA, df.getOWLDeclarationAxiom(qualityA));
        mgr.addAxiom(ontA, df.getOWLDeclarationAxiom(measuresA));

        OWLOntology ontB = mgr.createOntology(IRI.create("https://example.org/fw-b"));
        OWLClass measurementB = df.getOWLClass(IRI.create("https://example.org/fw-b#MeasuredValue"));
        OWLClass qualityB = df.getOWLClass(IRI.create("https://example.org/fw-b#Attribute"));
        mgr.addAxiom(ontB, df.getOWLDeclarationAxiom(measurementB));
        mgr.addAxiom(ontB, df.getOWLDeclarationAxiom(qualityB));

        var res = CrossFrameworkBridgeService.compileBridge(
                "https://example.org/bridge",
                "https://example.org/bridge/1.0.0",
                List.of("https://example.org/fw-a", "https://example.org/fw-b"),
                ontA,
                List.of(ontB),
                List.of(
                        new CrossFrameworkBridgeService.MappingInput(
                                qualityA.getIRI().toString(),
                                "skos:exactMatch",
                                qualityB.getIRI().toString(),
                                "semapv:ManualMappingCuration",
                                0.95,
                                "Quality alignment"),
                        new CrossFrameworkBridgeService.MappingInput(
                                measurementA.getIRI().toString(),
                                "skos:closeMatch",
                                measurementB.getIRI().toString(),
                                null,
                                null,
                                "Weak match")),
                "equivalent",
                List.of(new CrossFrameworkBridgeService.ComplexAlignmentInput(
                        "equivalent_to",
                        "<https://example.org/fw-a#QuantityValue> and (<https://example.org/fw-a#measures> some <https://example.org/fw-a#Quality>)",
                        "<https://example.org/fw-b#MeasuredValue>",
                        "Pattern alignment",
                        "bridge-spec")),
                new ReasonerFactory());

        assertNotNull(res.bridgeOntology());
        assertEquals(3, res.bridgeOntology().getAxiomCount());
        assertEquals(2, res.bridgeOntology().getImportsDeclarations().size());
        assertEquals(true, res.response().get("import_layering_ok"));
        assertEquals(true, res.response().get("review_required")); // closeMatch flagged
        assertEquals(1, ((List<?>) res.response().get("review_flagged_mappings")).size());
        @SuppressWarnings("unchecked")
        Map<String, Object> validation = (Map<String, Object>) res.response().get("validation");
        assertEquals(true, validation.get("consistent"));
        assertTrue(((List<?>) validation.get("unsatisfiable_classes")).isEmpty());
    }
}
