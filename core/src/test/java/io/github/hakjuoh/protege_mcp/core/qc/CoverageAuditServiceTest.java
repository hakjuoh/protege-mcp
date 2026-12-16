package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.CqInput;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.Options;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.SuiteFixtureInput;

class CoverageAuditServiceTest {

    private static final String NS = "https://example.org/cov#";

    @TempDir
    Path temp;

    @Test
    @SuppressWarnings("unchecked")
    void computesTraceabilityMatrixAcrossCqsShaclAndSuites() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/cov"));

        OWLClass widget = df.getOWLClass(IRI.create(NS + "Widget"));
        OWLClass batch = df.getOWLClass(IRI.create(NS + "Batch"));
        OWLClass orphanCls = df.getOWLClass(IRI.create(NS + "UncoveredClass"));
        OWLObjectProperty hasBatch = df.getOWLObjectProperty(IRI.create(NS + "hasBatch"));
        OWLDataProperty lotCode = df.getOWLDataProperty(IRI.create(NS + "lotCode"));
        OWLDataProperty unusedProp = df.getOWLDataProperty(IRI.create(NS + "unusedProp"));

        for (var e : List.of(widget, batch, orphanCls, hasBatch, lotCode, unusedProp)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(e));
        }

        // SHACL shape covering Batch and lotCode
        Path shacl = temp.resolve("shapes.ttl");
        Files.writeString(shacl, """
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix ex: <https://example.org/cov#> .
                ex:BatchShape a sh:NodeShape ;
                  sh:targetClass ex:Batch ;
                  sh:property [ sh:path ex:lotCode ] .
                """);

        // Positive test suite fixture covering Widget & hasBatch
        Path posFixture = temp.resolve("pos.ttl");
        Files.writeString(posFixture, """
                @prefix ex: <https://example.org/cov#> .
                ex:w1 a ex:Widget ;
                  ex:hasBatch ex:b1 .
                """);

        // Negative conflict suite fixture covering Batch
        Path negFixture = temp.resolve("neg.ttl");
        Files.writeString(negFixture, """
                @prefix ex: <https://example.org/cov#> .
                ex:badBatch a ex:Batch .
                """);

        List<CqInput> cqs = List.of(
                new CqInput("CQ-1", "active", "Find widgets with batches", "sparql",
                        "PREFIX ex: <https://example.org/cov#>\nSELECT ?w WHERE { ?w a ex:Widget . ?w ex:hasBatch ?b }",
                        List.of("Widget", "https://example.org/cov#GhostMissing")),
                new CqInput("CQ-2", "draft", "Draft scoping question", "sparql", "", List.of()));

        Map<String, Object> res = CoverageAuditService.analyze(
                ont,
                cqs,
                Map.of("ex", NS),
                List.of(shacl),
                List.of(new SuiteFixtureInput("positive-lot", List.of(posFixture))),
                List.of(new SuiteFixtureInput("negative-batch", List.of(negFixture))),
                Options.defaults());

        Map<String, Object> summary = (Map<String, Object>) res.get("summary");
        assertEquals(3, summary.get("total_classes"));
        assertEquals(2, summary.get("covered_classes"));
        assertEquals(1, summary.get("total_object_properties"));
        assertEquals(2, summary.get("total_data_properties"));
        assertEquals(2, summary.get("covered_properties"));
        assertEquals(1, summary.get("draft_cq_count"));
        assertEquals(1, summary.get("orphaned_related_entity_count"));
        assertEquals(1, summary.get("shacl_files_scanned"));
        assertEquals(1, summary.get("test_suites_scanned"));
        assertEquals(1, summary.get("conflict_suites_scanned"));

        assertEquals(true, res.get("review_required"));
        List<Map<String, Object>> uncoveredClasses = (List<Map<String, Object>>) res.get("uncovered_classes");
        assertEquals(1, uncoveredClasses.size());
        assertEquals(NS + "UncoveredClass", uncoveredClasses.get(0).get("iri"));

        List<Map<String, Object>> uncoveredProps = (List<Map<String, Object>>) res.get("uncovered_properties");
        assertEquals(1, uncoveredProps.size());
        assertEquals(NS + "unusedProp", uncoveredProps.get(0).get("iri"));

        List<Map<String, Object>> orphaned = (List<Map<String, Object>>) res.get("orphaned_related_entities");
        assertEquals(1, orphaned.size());
        assertEquals("CQ-1", orphaned.get(0).get("cq_id"));

        // Verify pagination & only_uncovered filtering
        Map<String, Object> uncoveredOnly = CoverageAuditService.analyze(
                ont, cqs, Map.of("ex", NS), List.of(shacl), List.of(), List.of(),
                new Options(false, "class", true, 10, 0));
        List<Map<String, Object>> matrix = (List<Map<String, Object>>) uncoveredOnly.get("entity_matrix");
        assertEquals(1, matrix.size());
        assertFalse(Boolean.TRUE.equals(matrix.get(0).get("covered")));
        assertTrue(Boolean.TRUE.equals(uncoveredOnly.get("review_required")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void defaultPrefixAndTripleTerminatingDotStillCountAsCoverage() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/cov"));
        OWLClass process = df.getOWLClass(IRI.create(NS + "Process"));
        OWLClass step = df.getOWLClass(IRI.create(NS + "Step"));
        OWLClass lonely = df.getOWLClass(IRI.create(NS + "Lonely"));
        for (OWLClass c : List.of(process, step, lonely)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }

        List<CqInput> cqs = List.of(
                // Default prefix: the ontology's ':' prefix reaches the live query through the prefix map.
                new CqInput("CQ-1", "active", "processes", "sparql",
                        "SELECT ?x WHERE { ?x a :Process }", List.of()),
                // Local name directly followed by the triple-terminating dot.
                new CqInput("CQ-2", "active", "steps", "sparql",
                        "PREFIX ex: <" + NS + ">\nSELECT ?x WHERE { ?x a ex:Step. }", List.of()));

        Map<String, Object> res = CoverageAuditService.analyze(
                ont, cqs, Map.of("", NS, "ex", NS), List.of(), List.of(), List.of(),
                Options.defaults());

        List<Map<String, Object>> uncovered = (List<Map<String, Object>>) res.get("uncovered_classes");
        assertEquals(1, uncovered.size(), uncovered::toString);
        assertEquals(NS + "Lonely", uncovered.get(0).get("iri"));
    }
}
