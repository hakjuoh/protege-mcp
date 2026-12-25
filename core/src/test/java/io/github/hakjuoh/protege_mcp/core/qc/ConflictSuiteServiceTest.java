package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.contracts.GateStatus;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

class ConflictSuiteServiceTest {

    private static String policyHeader() {
        return """
                plugin_version: '>=0.9.0'
                project_id: conflict-test
                root_ontology: https://example.org/ont
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata:
                    format: ro-crate-1.1
                    path: ro-crate-metadata.json
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                """;
    }

    private static String roCrate() {
        return """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    {"@id": "ro-crate-metadata.json", "@type": "CreativeWork", "about": {"@id": "./"}, "conformsTo": {"@id": "https://w3id.org/ro/crate/1.1"}},
                    {"@id": "./", "@type": "Dataset", "name": "Conflict Test", "description": "Conflict test", "datePublished": "2026-12-09", "license": "https://creativecommons.org/licenses/by/4.0/", "identifier": "conflict-test", "conformsTo": [{"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"}], "mainEntity": {"@id": "ontology.ttl"}, "hasPart": [{"@id": "ontology.ttl"}]},
                    {"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9", "@type": "CreativeWork", "name": "Profile"},
                    {"@id": "ontology.ttl", "@type": "File", "encodingFormat": "text/turtle", "about": {"@id": "https://example.org/ont"}},
                    {"@id": "https://example.org/ont", "@type": "Dataset", "conformsTo": {"@id": "https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """;
    }

    private static String baseOntologyTtl() {
        return """
                @prefix : <https://example.org/ont#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
                <https://example.org/ont> a owl:Ontology ;
                  owl:versionIRI <https://example.org/ont/1.0.0> .
                :ApprovedBatch a owl:Class ; rdfs:label "Approved Batch"@en ; rdfs:comment "Batch that passed QC."@en .
                :RejectedBatch a owl:Class ; rdfs:label "Rejected Batch"@en ; rdfs:comment "Batch that failed QC."@en .
                :ApprovedBatch owl:disjointWith :RejectedBatch .
                :purity a owl:DatatypeProperty ; rdfs:label "purity"@en ; rdfs:comment "Purity percentage."@en .
                """;
    }

    @Test
    void passesWhenDisjointClassesAndShaclViolationsAreDetectedWithoutMutatingBase(@TempDir Path dir)
            throws Exception {
        Files.createDirectories(dir.resolve(".protege-mcp"));
        Files.createDirectories(dir.resolve("data"));
        Files.createDirectories(dir.resolve("shacl"));
        Files.writeString(dir.resolve("ontology.ttl"), baseOntologyTtl());
        Files.writeString(dir.resolve("ro-crate-metadata.json"), roCrate());
        Files.writeString(dir.resolve("data/conflict-disjoint.ttl"), """
                @prefix : <https://example.org/ont#> .
                :badBatch1 a :ApprovedBatch , :RejectedBatch .
                """);
        Files.writeString(dir.resolve("shacl/batch-shapes.ttl"), """
                @prefix : <https://example.org/ont#> .
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
                :ApprovedBatchShape a sh:NodeShape ;
                  sh:targetClass :ApprovedBatch ;
                  sh:property [
                    sh:path :purity ;
                    sh:datatype xsd:decimal ;
                    sh:minInclusive 95.0 ;
                    sh:minCount 1 ;
                  ] .
                """);
        Files.writeString(dir.resolve("data/conflict-shacl.ttl"), """
                @prefix : <https://example.org/ont#> .
                @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
                :badBatch2 a :ApprovedBatch ; :purity "70.5"^^xsd:decimal .
                """);

        Path policyPath = dir.resolve(".protege-mcp/project.yaml");
        Files.writeString(policyPath, policyHeader() + """
                reasoning:
                  reasoner: HermiT
                  owl_profile: DL
                  required: true
                validation:
                  required_stages: [interoperability, reasoner, structural, conflict_suites]
                  fail_on: warning
                  conflict_suites:
                    suites:
                      - id: disjoint-conflict
                        path: data/conflict-disjoint.ttl
                        tier: release
                        expected_failure: inconsistent
                      - id: shacl-purity
                        path: data/conflict-shacl.ttl
                        tier: release
                        expected_failure: shacl_violation
                        shacl_paths: [shacl/batch-shapes.ttl]
                """);

        String beforeOnt = Files.readString(dir.resolve("ontology.ttl"));
        HeadlessProjectQcService.Result res = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(policyPath), new ReasonerFactory(), 25,
                LocalDate.now(ZoneOffset.UTC));
        assertEquals(GateStatus.PASS, res.report().gate());
        assertEquals(beforeOnt, Files.readString(dir.resolve("ontology.ttl")));

        ProjectQcStageReport conflictStage = res.report().stages().stream()
                .filter(s -> "conflict_suites".equals(s.execution().stage()))
                .findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> suites = (List<Map<String, Object>>) conflictStage.execution().details().get("suites");
        Map<String, Object> shaclSuite = suites.stream()
                .filter(s -> "shacl-purity".equals(s.get("id")))
                .findFirst().orElseThrow();
        assertTrue(((Number) shaclSuite.get("violation_count")).intValue() > 0,
                () -> "Expected violation_count > 0, got " + shaclSuite);

        // Verify base closure in memory wasn't polluted either
        OWLOntologyManager checkMan = OWLManager.createOWLOntologyManager();
        OWLOntology checkOnt = checkMan.loadOntologyFromOntologyDocument(dir.resolve("ontology.ttl").toFile());
        assertFalse(checkOnt.getIndividualsInSignature().stream()
                .anyMatch(ind -> ind.getIRI().toString().contains("badBatch")));
    }

    @Test
    void failsClosedWhenCleanDataIsAcceptedByConflictSuiteAndSeparatesReleaseVsProvisional(
            @TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".protege-mcp"));
        Files.createDirectories(dir.resolve("data"));
        Files.writeString(dir.resolve("ontology.ttl"), baseOntologyTtl());
        Files.writeString(dir.resolve("ro-crate-metadata.json"), roCrate());
        Files.writeString(dir.resolve("data/clean-not-conflicting.ttl"), """
                @prefix : <https://example.org/ont#> .
                :goodBatch a :ApprovedBatch .
                """);

        // Provisional-only failure must WARN without failing the overall gate
        Path provisionalPolicyPath = dir.resolve(".protege-mcp/project.yaml");
        Files.writeString(provisionalPolicyPath, policyHeader() + """
                validation:
                  required_stages: [structural, conflict_suites]
                  fail_on: warning
                  conflict_suites:
                    suites:
                      - id: prov-check
                        path: data/clean-not-conflicting.ttl
                        tier: provisional
                        expected_failure: inconsistent
                """);
        HeadlessProjectQcService.Result provRes = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(provisionalPolicyPath), new ReasonerFactory(), 25,
                LocalDate.now(ZoneOffset.UTC));
        assertEquals(GateStatus.PASS, provRes.report().gate());
        assertTrue(provRes.report().stages().stream()
                .anyMatch(s -> "conflict_suites".equals(s.execution().stage())
                        && s.execution().verdict() == QcStageVerdict.WARNING));

        // Release-tier failure must FAIL the overall gate
        Files.writeString(provisionalPolicyPath, policyHeader() + """
                validation:
                  required_stages: [structural, conflict_suites]
                  fail_on: error
                  conflict_suites:
                    suites:
                      - id: release-check
                        path: data/clean-not-conflicting.ttl
                        tier: release
                        expected_failure: inconsistent
                """);
        HeadlessProjectQcService.Result relRes = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(provisionalPolicyPath), new ReasonerFactory(), 25,
                LocalDate.now(ZoneOffset.UTC));
        assertEquals(GateStatus.FAIL, relRes.report().gate());

        ProjectPolicy loaded = ProjectPolicyLoader.load(provisionalPolicyPath, null, null, null, true);
        QcStageExecution direct = ConflictSuiteService.evaluate(
                loaded, Set.of(OWLManager.createOWLOntologyManager()
                        .loadOntologyFromOntologyDocument(dir.resolve("ontology.ttl").toFile())),
                new ReasonerFactory(), null, 30_000L, 25);
        assertEquals(QcStageVerdict.FAIL, direct.verdict());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> suites = (List<Map<String, Object>>) direct.details().get("suites");
        assertEquals("conflict_suite.bad_data_accepted", suites.get(0).get("finding_code"));
    }
}
