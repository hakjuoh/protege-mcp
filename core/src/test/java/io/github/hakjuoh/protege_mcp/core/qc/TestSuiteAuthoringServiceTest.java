package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteAuthoringService.IndividualSpec;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteAuthoringService.PropertyValueInput;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteAuthoringService.ScaffoldResult;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteAuthoringService.UnresolvedTBoxException;

class TestSuiteAuthoringServiceTest {

    private static final String NS = "https://example.org/abox#";

    @TempDir
    Path temp;

    @Test
    @SuppressWarnings("unchecked")
    void scaffoldsValidAndInvalidAboxFixturesWithNonUnaAndShaclChecks() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/abox"));

        OWLClass widget = df.getOWLClass(IRI.create(NS + "Widget"));
        OWLClass gadget = df.getOWLClass(IRI.create(NS + "Gadget"));
        OWLObjectProperty hasPart = df.getOWLObjectProperty(IRI.create(NS + "hasPart"));
        OWLDataProperty serialNo = df.getOWLDataProperty(IRI.create(NS + "serialNo"));

        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(widget));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(gadget));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasPart));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(serialNo));
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(widget, gadget));

        Path shacl = temp.resolve("shapes.ttl");
        Files.writeString(shacl, """
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix ex: <https://example.org/abox#> .
                ex:WidgetShape a sh:NodeShape ;
                  sh:targetClass ex:Widget ;
                  sh:property [ sh:path ex:serialNo ; sh:minCount 1 ] .
                """);

        // Positive fixture
        ScaffoldResult pos = TestSuiteAuthoringService.buildAboxFixture(
                ont,
                null,
                false,
                List.of(
                        new IndividualSpec("w1", List.of("Widget"), "Widget 1",
                                List.of(),
                                List.of(new PropertyValueInput("hasPart", "g1", null, null)),
                                List.of(new PropertyValueInput("serialNo", "SN-100", "xsd:string", null))),
                        new IndividualSpec("g1", List.of("Gadget"), "Gadget 1",
                                List.of(), List.of(), List.of())),
                true,
                List.of(),
                false,
                OntologySerializationFormat.TURTLE,
                Map.of("ex", NS),
                new ReasonerFactory(),
                List.of(shacl),
                30_000L);

        assertEquals(2, pos.response().get("individual_count"));
        assertEquals(true, pos.response().get("all_different_applied"));
        assertEquals(false, pos.response().get("review_required"));
        Map<String, Object> posChecks = (Map<String, Object>) pos.response().get("checks");
        assertEquals(true, posChecks.get("consistent"));
        assertEquals(true, posChecks.get("shacl_conforms"));
        assertEquals(0, posChecks.get("shacl_violation_count"));

        // Negative fixture (disjoint classes -> inconsistent)
        ScaffoldResult neg = TestSuiteAuthoringService.buildAboxFixture(
                ont,
                null,
                false,
                List.of(new IndividualSpec("bad1", List.of("Widget", "Gadget"), "Bad 1",
                        List.of(), List.of(), List.of())),
                true,
                List.of(),
                false,
                OntologySerializationFormat.TURTLE,
                Map.of("ex", NS),
                new ReasonerFactory(),
                List.of(),
                30_000L);

        Map<String, Object> negChecks = (Map<String, Object>) neg.response().get("checks");
        assertEquals(false, negChecks.get("consistent"));
        assertEquals(true, neg.response().get("review_required"));

        // Rejects unknown TBox term when allow_undeclared=false
        assertThrows(UnresolvedTBoxException.class, () -> TestSuiteAuthoringService.buildAboxFixture(
                ont, null, false,
                List.of(new IndividualSpec("x1", List.of("UnknownClass"), null, List.of(), List.of(), List.of())),
                true, List.of(), false, OntologySerializationFormat.TURTLE,
                Map.of(), null, List.of(), 30_000L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildsSchemaCompliantSuitePatchesAndRejectsDuplicateIds() {
        Map<String, Object> testPatch = TestSuiteAuthoringService.buildTestSuitePatch(
                null, "lot-positive", List.of("fixtures/lot.ttl"),
                "manufacturing", "Positive lot suite",
                List.of("shapes/lot.ttl"), null, null,
                "release", "entailed", true, false);
        Map<String, Object> val = (Map<String, Object>) testPatch.get("validation");
        Map<String, Object> ts = (Map<String, Object>) val.get("test_suites");
        List<Map<String, Object>> suites = (List<Map<String, Object>>) ts.get("suites");
        assertEquals(1, suites.size());
        assertEquals("lot-positive", suites.get(0).get("id"));
        assertEquals("entailed", suites.get(0).get("graph_mode"));

        Map<String, Object> conflictPatch = TestSuiteAuthoringService.buildConflictSuitePatch(
                null, "lot-negative", "fixtures/bad-lot.ttl", "inconsistent",
                "Negative lot suite", List.of(), "provisional", true, false);
        Map<String, Object> cVal = (Map<String, Object>) conflictPatch.get("validation");
        Map<String, Object> cs = (Map<String, Object>) cVal.get("conflict_suites");
        List<Map<String, Object>> cSuites = (List<Map<String, Object>>) cs.get("suites");
        assertEquals(1, cSuites.size());
        assertEquals("inconsistent", cSuites.get(0).get("expected_failure"));
        assertFalse(cSuites.isEmpty());
        assertTrue(suites.get(0).containsKey("data_paths"));
    }

    @Test
    void anAmbiguousLocalNameIsReportedNotBoundToAnArbitraryEntity() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/abox"));
        OWLClass local = df.getOWLClass(IRI.create(NS + "Person"));
        OWLClass foaf = df.getOWLClass(IRI.create("http://xmlns.com/foaf/0.1/Person"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(local));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(foaf));
        List<IndividualSpec> bare = List.of(new IndividualSpec("p1", List.of("Person"), null,
                List.of(), List.of(), List.of()));

        // A bare name matching two classes must not be silently bound to whichever came first.
        UnresolvedTBoxException ambiguous = assertThrows(UnresolvedTBoxException.class,
                () -> TestSuiteAuthoringService.buildAboxFixture(ont, null, false, bare, true,
                        List.of(), false, OntologySerializationFormat.TURTLE, Map.of(), null,
                        List.of(), 30_000L));
        assertTrue(ambiguous.getMessage().contains("Person"), ambiguous.getMessage());

        // A full IRI is unambiguous.
        ScaffoldResult byIri = TestSuiteAuthoringService.buildAboxFixture(ont, null, false,
                List.of(new IndividualSpec("p1", List.of(NS + "Person"), null,
                        List.of(), List.of(), List.of())),
                true, List.of(), false, OntologySerializationFormat.TURTLE, Map.of(), null,
                List.of(), 30_000L);
        assertEquals(List.of(), byIri.response().get("unresolved_references"));
    }
}
