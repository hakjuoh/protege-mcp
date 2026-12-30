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

    @Test
    @SuppressWarnings("unchecked")
    void auditsTboxAxiomCoverageForDefinedClassesAndNegativeConstraints() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/tboxcov"));

        OWLClass widget = df.getOWLClass(IRI.create(NS + "Widget"));
        OWLClass batch = df.getOWLClass(IRI.create(NS + "Batch"));
        OWLClass specialWidget = df.getOWLClass(IRI.create(NS + "SpecialWidget"));
        OWLObjectProperty hasBatch = df.getOWLObjectProperty(IRI.create(NS + "hasBatch"));

        for (var e : List.of(widget, batch, specialWidget, hasBatch)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(e));
        }
        // Defined class
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(
                specialWidget,
                df.getOWLObjectIntersectionOf(widget, df.getOWLObjectSomeValuesFrom(hasBatch, batch))));
        // Negative constraints: pairwise disjointness + functional property + max cardinality
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(widget, batch));
        mgr.addAxiom(ont, df.getOWLFunctionalObjectPropertyAxiom(hasBatch));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(widget,
                df.getOWLObjectMaxCardinality(1, hasBatch, batch)));
        // Schema axiom
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(hasBatch, widget));

        // 1. With only a single-class conflict fixture (touching only Widget, not Batch) and no CQ/test for SpecialWidget:
        //    DisjointClasses(Widget, Batch) must NOT be falsely counted as covered; SpecialWidget defined class is untested.
        Path partialConflict = temp.resolve("partial-conflict.ttl");
        Files.writeString(partialConflict, """
                @prefix ex: <https://example.org/cov#> .
                ex:w1 a ex:Widget .
                """);
        Map<String, Object> partial = CoverageAuditService.analyze(
                ont,
                List.of(),
                Map.of("ex", NS),
                List.of(),
                List.of(),
                List.of(new SuiteFixtureInput("conflict-partial", List.of(partialConflict))),
                Options.defaults());

        Map<String, Object> partialSummary = (Map<String, Object>) partial.get("summary");
        assertEquals(5, partialSummary.get("total_tbox_axioms"));
        assertEquals(1, partialSummary.get("defined_class_axioms_total"));
        assertEquals(0, partialSummary.get("defined_class_axioms_covered"));
        assertEquals(3, partialSummary.get("negative_constraint_axioms_total"));
        assertEquals(1, partialSummary.get("negative_constraint_axioms_covered")); // max-card on Widget covered
        assertEquals(1, partialSummary.get("schema_axioms_total"));
        assertEquals(1, partialSummary.get("schema_axioms_covered"));

        Map<String, Object> partialAx = (Map<String, Object>) partial.get("axiom_coverage");
        List<Map<String, Object>> untestedDefined =
                (List<Map<String, Object>>) partialAx.get("untested_defined_classes");
        List<Map<String, Object>> untestedNeg =
                (List<Map<String, Object>>) partialAx.get("untested_negative_constraints");
        assertEquals(1, untestedDefined.size());
        assertEquals("EquivalentClasses", untestedDefined.get(0).get("axiom_type"));
        assertEquals(2, untestedNeg.size());
        assertTrue(untestedNeg.stream().anyMatch(m -> "DisjointClasses".equals(m.get("axiom_type"))));
        assertTrue(untestedNeg.stream().anyMatch(m -> "FunctionalObjectProperty".equals(m.get("axiom_type"))));
        assertEquals(true, partial.get("review_required"));

        // 2. Now add positive fixture covering SpecialWidget and a conflict fixture touching Widget, Batch, and hasBatch.
        Path posFixture = temp.resolve("pos-defined.ttl");
        Files.writeString(posFixture, """
                @prefix ex: <https://example.org/cov#> .
                ex:sw1 a ex:SpecialWidget .
                """);
        Path fullConflict = temp.resolve("full-conflict.ttl");
        Files.writeString(fullConflict, """
                @prefix ex: <https://example.org/cov#> .
                ex:bad a ex:Widget, ex:Batch ;
                  ex:hasBatch ex:b1, ex:b2 .
                """);

        Map<String, Object> full = CoverageAuditService.analyze(
                ont,
                List.of(),
                Map.of("ex", NS),
                List.of(),
                List.of(new SuiteFixtureInput("pos-defined", List.of(posFixture))),
                List.of(new SuiteFixtureInput("conflict-full", List.of(fullConflict))),
                Options.defaults());

        Map<String, Object> fullSummary = (Map<String, Object>) full.get("summary");
        assertEquals(5, fullSummary.get("total_tbox_axioms"));
        assertEquals(5, fullSummary.get("covered_tbox_axioms"));
        assertEquals(1.0, ((Number) fullSummary.get("tbox_axiom_coverage_ratio")).doubleValue(), 1e-6);
        assertEquals(1, fullSummary.get("defined_class_axioms_covered"));
        assertEquals(3, fullSummary.get("negative_constraint_axioms_covered"));
        assertEquals(false, full.get("review_required"));

        Map<String, Object> fullAx = (Map<String, Object>) full.get("axiom_coverage");
        assertTrue(((List<?>) fullAx.get("untested_defined_classes")).isEmpty());
        assertTrue(((List<?>) fullAx.get("untested_negative_constraints")).isEmpty());
        List<Map<String, Object>> byType = (List<Map<String, Object>>) fullAx.get("by_axiom_type");
        assertFalse(byType.isEmpty());

        // Validate against strict JSON Schema contract
        List<String> violations = io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator
                .compile(io.github.hakjuoh.protege_mcp.contracts.schema.RecordSchemaGenerator
                        .objectSchema(io.github.hakjuoh.protege_mcp.contracts.api
                                .CoverageAuditToolApi.AnalyzeCqCoverageOutput.class))
                .violations(full);
        assertTrue(violations.isEmpty(), () -> "Schema violations: " + violations);
    }
}
