package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class ImportGraphAnalysisServiceTest {

    @Test
    void reportsMissingImportsCyclesAndLoadedIdentityConflicts() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology a = manager.createOntology(IRI.create("https://example.org/a"));
        OWLOntology b = manager.createOntology(IRI.create("https://example.org/b"));
        imports(manager, a, "https://example.org/b");
        imports(manager, b, "https://example.org/a");
        imports(manager, a, "https://example.org/missing");

        String logical = "https://example.org/upstream";
        OWLOntology v1 = manager.createOntology(new OWLOntologyID(IRI.create(logical),
                IRI.create(logical + "/1")));
        OWLOntology v2 = manager.createOntology(new OWLOntologyID(IRI.create(logical),
                IRI.create(logical + "/2")));
        imports(manager, a, logical + "/1");
        imports(manager, a, logical + "/2");

        ImportGraphAnalysisService.Report report = ImportGraphAnalysisService.analyze(a);

        assertEquals(1, report.missingImports().size());
        assertEquals(1, report.cycles().size());
        assertEquals(List.of("https://example.org/a", "https://example.org/b"),
                report.cycles().get(0).get("ontologies"));
        assertTrue(report.conflicts().stream().anyMatch(row ->
                "multiple_versions".equals(row.get("type"))
                        && logical.equals(row.get("value"))));
        assertTrue(report.ontologies().stream().anyMatch(row ->
                v1.getOntologyID().getVersionIRI().get().toString()
                        .equals(row.get("ref"))));
        assertTrue(report.ontologies().stream().anyMatch(row ->
                v2.getOntologyID().getVersionIRI().get().toString()
                        .equals(row.get("ref"))));
    }

    @Test
    void resolvesLoadedDocumentWhenTheDeclarationPredatesTheTarget() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology root = manager.createOntology(IRI.create("https://example.org/root"));
        String document = "file:/project/shared.owl";
        imports(manager, root, document);
        OWLOntology first = manager.createOntology(IRI.create("https://example.org/first"));
        manager.setOntologyDocumentIRI(first, IRI.create(document));

        ImportGraphAnalysisService.Report report = ImportGraphAnalysisService.analyze(root);

        assertEquals(0, report.missingImports().size());
        assertEquals(1, report.resolvedImports().size());
        assertEquals("https://example.org/first",
                report.resolvedImports().get(0).get("target_ontology_iri"));
    }

    @Test
    void rejectsNullAndClassifiesMalformedLocations() {
        assertThrows(IllegalArgumentException.class,
                () -> ImportGraphAnalysisService.analyze(null));
        assertEquals("unknown", ImportGraphAnalysisService.sourceType("http://[invalid"));
        assertEquals("remote", ImportGraphAnalysisService.sourceType("HTTPS://example.org/a.owl"));
    }

    private static void imports(OWLOntologyManager manager, OWLOntology source, String target) {
        manager.applyChange(new AddImport(source, manager.getOWLDataFactory()
                .getOWLImportsDeclaration(IRI.create(target))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void detectsCompetingUpperHierarchiesVersionDivergenceAndInlineCrossModuleBridgingNeutrally()
            throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        var df = mgr.getOWLDataFactory();

        // 1. Compatible vertical stack: foundational root tree + extension + annotation-only auxiliaries -> clean: true
        OWLOntology base = mgr.createOntology(IRI.create("https://upper.example/core"));
        var uRoot = df.getOWLClass(IRI.create("https://upper.example/core#Entity"));
        var uA = df.getOWLClass(IRI.create("https://upper.example/core#Continuant"));
        var uB = df.getOWLClass(IRI.create("https://upper.example/core#Occurrent"));
        mgr.addAxiom(base, df.getOWLSubClassOfAxiom(uA, uRoot));
        mgr.addAxiom(base, df.getOWLSubClassOfAxiom(uB, uRoot));
        mgr.addAxiom(base, df.getOWLDisjointClassesAxiom(uA, uB));

        OWLOntology ext = mgr.createOntology(IRI.create("https://domain.example/ontology/mfg"));
        imports(mgr, ext, "https://upper.example/core");
        var localArtifact = df.getOWLClass(IRI.create("https://domain.example/ontology/mfg#Artifact"));
        mgr.addAxiom(ext, df.getOWLSubClassOfAxiom(localArtifact, uA));
        mgr.addAxiom(ext, df.getOWLAnnotationAssertionAxiom(
                df.getOWLAnnotationProperty(IRI.create("http://www.w3.org/2004/02/skos/core#prefLabel")),
                localArtifact.getIRI(), df.getOWLLiteral("Artifact", "en")));
        mgr.addAxiom(ext, df.getOWLAnnotationAssertionAxiom(
                df.getOWLAnnotationProperty(IRI.create("http://www.w3.org/ns/prov#wasAttributedTo")),
                localArtifact.getIRI(), df.getOWLLiteral("team")));

        var extRes = ImportGraphAnalysisService.analyzeFrameworkConflicts(ext);
        assertEquals(true, extRes.get("clean"), () -> "Expected clean vertical stack, got: " + extRes);
        assertTrue(((List<?>) extRes.get("upper_frameworks_detected")).contains("upper.example/core"));
        assertTrue(((List<?>) extRes.get("auxiliary_standards_detected")).contains("www.w3.org/skos"));
        assertTrue(((List<?>) extRes.get("auxiliary_standards_detected")).contains("www.w3.org/ns/prov"));

        // 2. Same-authority multi-module extension -> clean: true
        OWLOntology mod1 = mgr.createOntology(IRI.create("https://w3id.org/alpha/OWL/AlphaBasic"));
        var aRoot = df.getOWLClass(IRI.create("https://w3id.org/alpha/OWL/AlphaBasic#Entity"));
        var a1 = df.getOWLClass(IRI.create("https://w3id.org/alpha/OWL/AlphaBasic#Endurant"));
        var a2 = df.getOWLClass(IRI.create("https://w3id.org/alpha/OWL/AlphaBasic#Perdurant"));
        mgr.addAxiom(mod1, df.getOWLSubClassOfAxiom(a1, aRoot));
        mgr.addAxiom(mod1, df.getOWLSubClassOfAxiom(a2, aRoot));
        mgr.addAxiom(mod1, df.getOWLDisjointClassesAxiom(a1, a2));

        OWLOntology mod2 = mgr.createOntology(IRI.create("https://w3id.org/alpha/OWL/AlphaRel"));
        imports(mgr, mod2, "https://w3id.org/alpha/OWL/AlphaBasic");
        mgr.addAxiom(mod2, df.getOWLSubClassOfAxiom(
                df.getOWLClass(IRI.create("https://w3id.org/alpha/OWL/AlphaRel#Participation")), a1));
        var mod2Res = ImportGraphAnalysisService.analyzeFrameworkConflicts(mod2);
        assertEquals(true, mod2Res.get("clean"));

        // 3. Two competing foundational upper hierarchies with no extension link -> incompatible_upper_frameworks
        OWLOntology beta = mgr.createOntology(IRI.create("https://beta.example/upper"));
        var bRoot = df.getOWLClass(IRI.create("https://beta.example/upper#Thing"));
        var b1 = df.getOWLClass(IRI.create("https://beta.example/upper#Concrete"));
        var b2 = df.getOWLClass(IRI.create("https://beta.example/upper#Abstract"));
        mgr.addAxiom(beta, df.getOWLSubClassOfAxiom(b1, bRoot));
        mgr.addAxiom(beta, df.getOWLSubClassOfAxiom(b2, bRoot));
        mgr.addAxiom(beta, df.getOWLDisjointClassesAxiom(b1, b2));

        OWLOntology mixedUpper = mgr.createOntology(IRI.create("https://bridge.example/mixed"));
        imports(mgr, mixedUpper, "https://upper.example/core");
        imports(mgr, mixedUpper, "https://beta.example/upper");
        var mixedRes = ImportGraphAnalysisService.analyzeFrameworkConflicts(mixedUpper);
        assertEquals(false, mixedRes.get("clean"));
        List<Map<String, Object>> mixedHazards = (List<Map<String, Object>>) mixedRes.get("cross_framework_hazards");
        assertTrue(mixedHazards.stream().anyMatch(h -> "incompatible_upper_frameworks".equals(h.get("kind"))
                && Boolean.TRUE.equals(h.get("review_required")) && !h.containsKey("recommendation")));

        // 4. Version-stem divergence (v1 vs v2 of same ontology stem) -> upper_ontology_version_conflict
        OWLOntology verMixed = mgr.createOntology(IRI.create("https://example.org/ver-mixed"));
        imports(mgr, verMixed, "https://acme.example/v1/core.ttl");
        imports(mgr, verMixed, "https://acme.example/v2/core.ttl");
        var verRes = ImportGraphAnalysisService.analyzeFrameworkConflicts(verMixed);
        assertEquals(false, verRes.get("clean"));
        List<Map<String, Object>> verHazards = (List<Map<String, Object>>) verRes.get("cross_framework_hazards");
        assertTrue(verHazards.stream().anyMatch(h -> "upper_ontology_version_conflict".equals(h.get("kind"))
                && Boolean.TRUE.equals(h.get("review_required")) && !h.containsKey("recommendation")));

        // 5. Inline dual-external-authority parenting in root -> inline_cross_framework_reaxiomatization
        OWLOntology inlineBridge = mgr.createOntology(IRI.create("https://example.org/inline-bridge"));
        var ext1 = df.getOWLClass(IRI.create("https://first.example/onto#TopA"));
        var ext2 = df.getOWLClass(IRI.create("https://second.example/onto#TopB"));
        var localMixed = df.getOWLClass(IRI.create("https://example.org/inline-bridge#Mixed"));
        mgr.addAxiom(inlineBridge, df.getOWLSubClassOfAxiom(localMixed, ext1));
        mgr.addAxiom(inlineBridge, df.getOWLSubClassOfAxiom(localMixed, ext2));
        var inlineRes = ImportGraphAnalysisService.analyzeFrameworkConflicts(inlineBridge);
        assertEquals(false, inlineRes.get("clean"));
        List<Map<String, Object>> inlineHazards = (List<Map<String, Object>>) inlineRes.get("cross_framework_hazards");
        assertTrue(inlineHazards.stream().anyMatch(h -> "inline_cross_framework_reaxiomatization".equals(h.get("kind"))
                && Boolean.TRUE.equals(h.get("review_required")) && !h.containsKey("recommendation")));

        // 6. Synthetic OWLAPI parse-error entities must not pollute frameworks_detected / upper_frameworks_detected
        OWLOntology withError = mgr.createOntology(IRI.create("https://example.org/with-error"));
        var errA = df.getOWLClass(IRI.create("http://org.semanticweb.owlapi/error#Error1"));
        var errB = df.getOWLClass(IRI.create("http://org.semanticweb.owlapi/error#Error2"));
        var errC = df.getOWLClass(IRI.create("http://org.semanticweb.owlapi/error#Error3"));
        mgr.addAxiom(withError, df.getOWLSubClassOfAxiom(errB, errA));
        mgr.addAxiom(withError, df.getOWLSubClassOfAxiom(errC, errA));
        mgr.addAxiom(withError, df.getOWLDisjointClassesAxiom(errB, errC));
        var errRes = ImportGraphAnalysisService.analyzeFrameworkConflicts(withError);
        assertTrue(((List<?>) errRes.get("frameworks_detected")).stream()
                .noneMatch(s -> String.valueOf(s).contains("semanticweb.owlapi/error")));
        assertTrue(((List<?>) errRes.get("upper_frameworks_detected")).stream()
                .noneMatch(s -> String.valueOf(s).contains("semanticweb.owlapi/error")));
    }
}
