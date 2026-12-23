package io.github.hakjuoh.protege_mcp.ontology_snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySummaryService;

class OntologySnapshotFactoryTest {

    private static final String ROOT = "https://example.org/ont/root";

    @Test
    void snapshotCapturesIdentityCountsAndAnnotations() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(new org.semanticweb.owlapi.model.OWLOntologyID(
                IRI.create(ROOT), IRI.create(ROOT + "/1.0.0")));
        OWLDataFactory df = manager.getOWLDataFactory();
        var cls = df.getOWLClass(IRI.create(ROOT + "#Thing"));
        var prop = df.getOWLObjectProperty(IRI.create(ROOT + "#hasPart"));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(cls));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(prop));
        manager.addAxiom(ontology, df.getOWLSubClassOfAxiom(cls, df.getOWLThing()));
        addAnnotation(manager, ontology, "http://purl.org/dc/terms/title", "Root", "en");
        addAnnotation(manager, ontology, "http://purl.org/dc/terms/license",
                IRI.create("https://spdx.org/licenses/Apache-2.0"));

        OntologySnapshot snapshot = OntologySnapshotFactory.snapshot(ontology);

        assertEquals(ROOT, snapshot.ontologyIri());
        assertEquals(ROOT + "/1.0.0", snapshot.versionIri());
        assertEquals(false, snapshot.anonymous());
        assertEquals(3, snapshot.axiomCount());
        // Only the SubClassOf axiom is logical; declarations are not.
        assertEquals(1, snapshot.logicalAxiomCount());
        // Signature includes the declared entities plus annotation properties and owl:Thing.
        assertTrue(snapshot.entityTypeCounts().getOrDefault("Class", 0) >= 1);
        assertEquals(1, snapshot.entityTypeCounts().get("ObjectProperty"));
        assertEquals(snapshot.entityTypeCounts().values().stream().mapToInt(Integer::intValue).sum(),
                snapshot.signatureEntityCount());
        assertEquals(2, snapshot.ontologyAnnotationCount());
        assertTrue(snapshot.directImports().isEmpty());
        assertEquals(1, snapshot.importsClosure().size());
        assertEquals("root", snapshot.importsClosure().get(0).role());
        assertEquals(2, snapshot.annotations().size());
        assertTrue(snapshot.annotations().stream()
                .anyMatch(a -> a.isIri() && "https://spdx.org/licenses/Apache-2.0".equals(a.iriValue())));
        assertNull(snapshot.qc());
    }

    @Test
    void countsMatchSummarizeActiveScope() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ROOT));
        OWLDataFactory df = manager.getOWLDataFactory();
        var a = df.getOWLClass(IRI.create(ROOT + "#A"));
        var b = df.getOWLClass(IRI.create(ROOT + "#B"));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(a));
        manager.addAxiom(ontology, df.getOWLSubClassOfAxiom(b, a));

        OntologySnapshot snapshot = OntologySnapshotFactory.snapshot(ontology);
        Map<String, Object> summary = OntologySummaryService.summarize(ontology, false, 100);

        assertEquals(summary.get("axioms"), snapshot.axiomCount());
        assertEquals(summary.get("logical_axioms"), snapshot.logicalAxiomCount());
        assertEquals(summary.get("ontology_annotations"), snapshot.ontologyAnnotationCount());
        @SuppressWarnings("unchecked")
        Map<String, Integer> expectedTypes = (Map<String, Integer>) summary.get("entity_types");
        assertEquals(expectedTypes, snapshot.entityTypeCounts());
    }

    @Test
    void directImportRowsArePresentAndSorted() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology imported = manager.createOntology(IRI.create("https://example.org/ont/b"));
        OWLOntology ontology = manager.createOntology(IRI.create(ROOT));
        OWLDataFactory df = manager.getOWLDataFactory();
        manager.applyChange(new org.semanticweb.owlapi.model.AddImport(
                ontology, df.getOWLImportsDeclaration(IRI.create("https://example.org/ont/b"))));
        manager.applyChange(new org.semanticweb.owlapi.model.AddImport(
                ontology, df.getOWLImportsDeclaration(IRI.create("https://example.org/ont/a"))));

        OntologySnapshot snapshot = OntologySnapshotFactory.snapshot(ontology);

        assertEquals(List.of("https://example.org/ont/a", "https://example.org/ont/b"),
                snapshot.directImports());
        assertEquals(2, snapshot.importedOntologyCount());
        assertTrue(snapshot.importsClosure().stream().anyMatch(
                row -> "https://example.org/ont/b".equals(row.ontologyIri())
                        && "direct".equals(row.role()) && row.resolved()));
        assertTrue(snapshot.importsClosure().stream().anyMatch(
                row -> "https://example.org/ont/a".equals(row.ontologyIri()) && !row.resolved()));
    }

    @Test
    void snapshotEmbedsQcEvidenceWhenSupplied() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ROOT));
        var fingerprint = new io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprint(
                1, "sha256:" + "a".repeat(64), "sha256:" + "b".repeat(64),
                "cross_restart", true, List.of());
        var request = new io.github.hakjuoh.protege_mcp.core.qc.ProjectQcRequest(
                true, ">=0.9.0", "policy-sha", List.of("structural"), "error", fingerprint,
                "HermiT", true, null, "isolated", List.of(), true, null);
        var stage = new io.github.hakjuoh.protege_mcp.core.qc.ProjectQcStageReport(
                new io.github.hakjuoh.protege_mcp.core.qc.QcStageExecution(
                        "structural", io.github.hakjuoh.protege_mcp.core.qc.QcStageVerdict.PASS,
                        "ok", Map.of()),
                true, true, io.github.hakjuoh.protege_mcp.contracts.StageStatus.PASS,
                "ok", List.of());
        var report = new io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport(
                io.github.hakjuoh.protege_mcp.contracts.GateStatus.PASS, request, List.of(stage),
                List.of(), 1, 0, "rdf-fp", Map.of(), List.of());

        OntologySnapshot snapshot = OntologySnapshotFactory.snapshot(ontology, report);

        assertTrue(snapshot.qc() != null);
        assertEquals("pass", snapshot.qc().gate());
        assertEquals(1, snapshot.qc().stagesRan());
        assertEquals("HermiT", snapshot.qc().reasoner());
        assertEquals("policy-sha", snapshot.qc().policySha256());
        assertEquals("rdf-fp", snapshot.qc().rdfDatasetFingerprint());
        assertEquals(1, snapshot.qc().stages().size());
    }

    private static void addAnnotation(OWLOntologyManager manager, OWLOntology ontology,
            String propertyIri, String literal, String language) {
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLAnnotation annotation = df.getOWLAnnotation(df.getOWLAnnotationProperty(IRI.create(propertyIri)),
                df.getOWLLiteral(literal, language));
        manager.applyChange(new org.semanticweb.owlapi.model.AddOntologyAnnotation(ontology, annotation));
    }

    private static void addAnnotation(OWLOntologyManager manager, OWLOntology ontology,
            String propertyIri, IRI value) {
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLAnnotation annotation = df.getOWLAnnotation(df.getOWLAnnotationProperty(IRI.create(propertyIri)), value);
        manager.applyChange(new org.semanticweb.owlapi.model.AddOntologyAnnotation(ontology, annotation));
    }
}
