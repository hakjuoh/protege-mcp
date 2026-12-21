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
    @SuppressWarnings("unchecked")
    void individualAndUndeclaredMappingsAreNotCompiledAsClasses() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ontA = mgr.createOntology(IRI.create("https://example.org/ind-a"));
        OWLOntology ontB = mgr.createOntology(IRI.create("https://example.org/ind-b"));
        var paris = df.getOWLNamedIndividual(IRI.create("https://example.org/ind-a#paris"));
        var parisB = df.getOWLNamedIndividual(IRI.create("https://example.org/ind-b#Paris"));
        mgr.addAxiom(ontA, df.getOWLDeclarationAxiom(paris));
        mgr.addAxiom(ontB, df.getOWLDeclarationAxiom(parisB));

        var res = CrossFrameworkBridgeService.compileBridge(
                "https://example.org/ind-bridge", null,
                List.of("https://example.org/ind-a", "https://example.org/ind-b"),
                ontA, List.of(ontB),
                List.of(
                        new CrossFrameworkBridgeService.MappingInput(paris.getIRI().toString(),
                                "skos:exactMatch", parisB.getIRI().toString(), null, null, null),
                        new CrossFrameworkBridgeService.MappingInput("https://example.org/ind-a#Typo",
                                "skos:exactMatch", "https://example.org/ind-b#Missing", null, null, null)),
                "equivalent", List.of(), new ReasonerFactory());

        var axioms = res.bridgeOntology().getLogicalAxioms();
        assertEquals(1, axioms.size(), "only the declared individuals compile: " + axioms);
        assertTrue(axioms.iterator().next() instanceof org.semanticweb.owlapi.model.OWLSameIndividualAxiom,
                "individuals are equated with SameIndividual, not punned as classes");
        assertEquals(1, ((List<?>) res.response().get("skipped_mappings")).size(),
                "the undeclared (typo'd) IRIs are skipped with a reason");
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

    @Test
    @SuppressWarnings("unchecked")
    void simulateMergeSeesConflictsThatLiveInAnImportedOntology() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology lib = mgr.createOntology(IRI.create("https://example.org/lib"));
        OWLClass c = df.getOWLClass(IRI.create("https://example.org/lib#C"));
        OWLClass d = df.getOWLClass(IRI.create("https://example.org/lib#D"));
        mgr.addAxiom(lib, df.getOWLDeclarationAxiom(c));
        mgr.addAxiom(lib, df.getOWLDeclarationAxiom(d));
        mgr.addAxiom(lib, df.getOWLDisjointClassesAxiom(c, d));

        OWLOntology active = mgr.createOntology(IRI.create("https://example.org/active"));
        mgr.applyChange(new org.semanticweb.owlapi.model.AddImport(active,
                df.getOWLImportsDeclaration(IRI.create("https://example.org/lib"))));

        OWLOntology incoming = mgr.createOntology(IRI.create("https://example.org/incoming"));
        OWLClass e = df.getOWLClass(IRI.create("https://example.org/incoming#E"));
        mgr.addAxiom(incoming, df.getOWLSubClassOfAxiom(e, c));
        mgr.addAxiom(incoming, df.getOWLSubClassOfAxiom(e, d));

        Map<String, Object> sim = CrossFrameworkBridgeService.simulateMerge(
                active,
                List.of(new CrossFrameworkBridgeService.IncomingOntology("incoming", incoming)),
                new ReasonerFactory(),
                30_000L);

        Map<String, Object> reasoning = (Map<String, Object>) sim.get("reasoning");
        assertTrue(String.valueOf(reasoning.get("new_unsatisfiable_classes")).contains("incoming#E"),
                () -> "the disjointness lives in the imported lib: " + reasoning);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sameOntologyIriWithDifferentContentIsNotMergedById() throws Exception {
        OWLOntologyManager activeMgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = activeMgr.getOWLDataFactory();
        IRI upperIri = IRI.create("http://ex.org/upper.owl");
        IRI x = IRI.create("http://ex.org/upper/X");

        OWLOntology upper2020 = activeMgr.createOntology(new org.semanticweb.owlapi.model.OWLOntologyID(
                upperIri, IRI.create("http://ex.org/upper/2020.owl")));
        activeMgr.addAxiom(upper2020, df.getOWLDeclarationAxiom(df.getOWLClass(x)));
        OWLOntology active = activeMgr.createOntology(IRI.create("http://ex.org/active"));
        activeMgr.applyChange(new org.semanticweb.owlapi.model.AddImport(active,
                df.getOWLImportsDeclaration(upperIri)));

        // A separate manager: the same ontology IRI, a different version, X redeclared as a property.
        OWLOntologyManager incomingMgr = OWLManager.createOWLOntologyManager();
        OWLOntology upper2024 = incomingMgr.createOntology(new org.semanticweb.owlapi.model.OWLOntologyID(
                upperIri, IRI.create("http://ex.org/upper/2024.owl")));
        incomingMgr.addAxiom(upper2024, incomingMgr.getOWLDataFactory()
                .getOWLDeclarationAxiom(incomingMgr.getOWLDataFactory().getOWLObjectProperty(x)));

        Map<String, Object> sim = CrossFrameworkBridgeService.simulateMerge(
                active,
                List.of(new CrossFrameworkBridgeService.IncomingOntology("upper-2024", upper2024)),
                null,
                30_000L);

        assertEquals(true, sim.get("review_required"));
        assertFalse(((List<?>) sim.get("punning_conflicts")).isEmpty(),
                "the 2024 content must be examined, not dropped: " + sim);
        Map<String, Object> frameworks = (Map<String, Object>) sim.get("framework_conflicts");
        assertTrue(String.valueOf(frameworks.get("cross_framework_hazards"))
                .contains("same_ontology_iri_different_content"), frameworks::toString);
    }

    @Test
    @SuppressWarnings("unchecked")
    void compileBridgeExpandsCuriesUsingPrefixMap() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology active = mgr.createOntology(IRI.create("http://ex.org/active"));
        OWLOntology ext = mgr.createOntology(IRI.create("http://ex.org/ext"));
        mgr.addAxiom(active, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create("https://spec.example.org/construct/Model"))));
        mgr.addAxiom(ext, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create("http://www.w3.org/ns/mls#Model"))));

        var mappings = List.of(new CrossFrameworkBridgeService.MappingInput(
                "ex-constr:Model", "skos:exactMatch", "mls:Model",
                "semapv:ManualMappingCuration", 0.95, null));
        Map<String, String> prefixMap = Map.of(
                "ex-constr", "https://spec.example.org/construct/",
                "mls", "http://www.w3.org/ns/mls#");

        var result = CrossFrameworkBridgeService.compileBridge(
                "http://ex.org/bridge", null, List.of("http://ex.org/active"),
                active, List.of(ext), mappings, "equivalent", List.of(), null, prefixMap);

        assertEquals(1, result.response().get("axiom_count"));
        assertTrue(((List<?>) result.response().get("skipped_mappings")).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void compileBridgeDetectsMissingImportsAndImportCyclesInLayeringCheck() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ontA = mgr.createOntology(IRI.create("https://example.org/layer-a"));
        OWLOntology ontB = mgr.createOntology(IRI.create("https://example.org/layer-b"));
        OWLClass clsA = df.getOWLClass(IRI.create("https://example.org/layer-a#TermA"));
        OWLClass clsB = df.getOWLClass(IRI.create("https://example.org/layer-b#TermB"));
        mgr.addAxiom(ontA, df.getOWLDeclarationAxiom(clsA));
        mgr.addAxiom(ontB, df.getOWLDeclarationAxiom(clsB));

        // No import_iris -> both referenced entities are unimported
        var missing = CrossFrameworkBridgeService.compileBridge(
                "https://example.org/layer-bridge", null, List.of(),
                ontA, List.of(ontB),
                List.of(new CrossFrameworkBridgeService.MappingInput(
                        clsA.getIRI().toString(), "skos:exactMatch", clsB.getIRI().toString(),
                        null, null, null)),
                "equivalent", List.of(), null);
        assertEquals(false, missing.response().get("import_layering_ok"));
        assertEquals(true, missing.response().get("review_required"));
        List<String> missingIssues = (List<String>) missing.response().get("import_layering_issues");
        assertTrue(missingIssues.stream().anyMatch(s -> s.contains(clsA.getIRI().toString())),
                () -> String.valueOf(missingIssues));
        assertTrue(missingIssues.stream().anyMatch(s -> s.contains(clsB.getIRI().toString())),
                () -> String.valueOf(missingIssues));

        // Import cycle: ontA imports the bridge IRI back
        mgr.applyChange(new org.semanticweb.owlapi.model.AddImport(ontA,
                df.getOWLImportsDeclaration(IRI.create("https://example.org/layer-bridge"))));
        var cyclic = CrossFrameworkBridgeService.compileBridge(
                "https://example.org/layer-bridge", null,
                List.of("https://example.org/layer-a", "https://example.org/layer-b"),
                ontA, List.of(ontB),
                List.of(new CrossFrameworkBridgeService.MappingInput(
                        clsA.getIRI().toString(), "skos:exactMatch", clsB.getIRI().toString(),
                        null, null, null)),
                "equivalent", List.of(), null);
        assertEquals(false, cyclic.response().get("import_layering_ok"));
        List<String> cycleIssues = (List<String>) cyclic.response().get("import_layering_issues");
        assertTrue(cycleIssues.stream().anyMatch(s -> s.startsWith("import_cycle:")),
                () -> String.valueOf(cycleIssues));
    }

    @Test
    @SuppressWarnings("unchecked")
    void compileBridgeBoundsResponseListsAbove5000WhileKeepingFullBridgeOntology() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ontA = mgr.createOntology(IRI.create("https://example.org/big-a"));
        OWLOntology ontB = mgr.createOntology(IRI.create("https://example.org/big-b"));
        int total = 5005;
        List<CrossFrameworkBridgeService.MappingInput> mappings = new java.util.ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            OWLClass a = df.getOWLClass(IRI.create("https://example.org/big-a#C" + i));
            OWLClass b = df.getOWLClass(IRI.create("https://example.org/big-b#D" + i));
            mgr.addAxiom(ontA, df.getOWLDeclarationAxiom(a));
            mgr.addAxiom(ontB, df.getOWLDeclarationAxiom(b));
            mappings.add(new CrossFrameworkBridgeService.MappingInput(
                    a.getIRI().toString(), "skos:exactMatch", b.getIRI().toString(),
                    null, null, null));
        }

        var res = CrossFrameworkBridgeService.compileBridge(
                "https://example.org/big-bridge", null,
                List.of("https://example.org/big-a", "https://example.org/big-b"),
                ontA, List.of(ontB), mappings, "equivalent", List.of(), null);

        assertEquals(total, res.bridgeOntology().getAxiomCount());
        assertEquals(total, res.response().get("axiom_count"));
        assertEquals(5000, ((List<?>) res.response().get("compiled_axioms")).size());
        assertEquals(5, res.response().get("compiled_axioms_truncated"));
    }
}
