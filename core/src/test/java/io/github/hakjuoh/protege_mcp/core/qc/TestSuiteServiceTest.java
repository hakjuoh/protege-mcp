package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

class TestSuiteServiceTest {

    @Test
    void evaluatesPositiveProvisionalParallelAndObfuscationDeterministically(@TempDir Path temp)
            throws Exception {
        Files.writeString(temp.resolve("ontology.ttl"), """
                @prefix : <https://example.org/ont#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                <https://example.org/ont> a owl:Ontology .
                :Sample a owl:Class .
                :ApprovedSample a owl:Class ; rdfs:subClassOf :Sample .
                :RejectedSample a owl:Class ; rdfs:subClassOf :Sample ;
                    owl:disjointWith :ApprovedSample .
                """);
        Files.createDirectories(temp.resolve("suites"));
        Files.writeString(temp.resolve("suites/good.ttl"), """
                @prefix : <https://example.org/ont#> .
                :lot1 a :ApprovedSample .
                """);
        Files.writeString(temp.resolve("suites/bad_prov.ttl"), """
                @prefix : <https://example.org/ont#> .
                :lot2 a :ApprovedSample , :RejectedSample .
                """);
        Files.createDirectories(temp.resolve("suites/cqs"));
        Files.writeString(temp.resolve("suites/cqs/has_approved.rq"), """
                # id: has_approved
                # text: At least one approved sample exists
                # expected: nonEmpty
                PREFIX : <https://example.org/ont#>
                SELECT ?s WHERE { ?s a :ApprovedSample }
                """);
        Files.writeString(temp.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    { "@id": "ro-crate-metadata.json", "@type": "CreativeWork",
                      "conformsTo": { "@id": "https://w3id.org/ro/crate/1.1" },
                      "about": { "@id": "./" } },
                    { "@id": "./", "@type": "Dataset",
                      "identifier": "test-suites-demo",
                      "name": "test", "description": "test",
                      "datePublished": "2026-01-01", "license": "MIT",
                      "conformsTo": { "@id": "https://hakjuoh.github.io/protege-mcp/profiles/project-v1/" },
                      "mainEntity": { "@id": "ontology.ttl" },
                      "hasPart": [ { "@id": "ontology.ttl" } ] },
                    { "@id": "ontology.ttl", "@type": "File",
                      "encodingFormat": "text/turtle",
                      "about": { "@id": "https://example.org/ont" } },
                    { "@id": "https://example.org/ont", "@type": "Dataset",
                      "name": "Test Ontology",
                      "conformsTo": { "@id": "https://www.w3.org/TR/owl2-overview/" } },
                    { "@id": "https://hakjuoh.github.io/protege-mcp/profiles/project-v1/",
                      "@type": ["CreativeWork", "Profile"],
                      "name": "Protege MCP Project v1" }
                  ]
                }
                """);
        Files.createDirectories(temp.resolve(".protege-mcp"));
        Path policyPath = temp.resolve(".protege-mcp/project.yaml");
        Files.writeString(policyPath, """
                plugin_version: '>=0.9.0'
                project_id: test-suites-demo
                root_ontology: https://example.org/ont
                project_root: .
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/project-v1/
                  root_artifact: ontology.ttl
                  metadata:
                    path: ro-crate-metadata.json
                    format: ro-crate-1.1
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                filesystem:
                  allow_external_paths: false
                audit:
                  retention_days: 30
                  max_file_bytes: 1048576
                  max_files: 5
                network:
                  default: deny
                  allowed_hosts: []
                imports:
                  mode: unlocked
                  fail_on_missing: true
                  network: deny
                workspace:
                  files: [ontology.ttl]
                  ontologies:
                    - iri: https://example.org/ont
                      documents: [ontology.ttl]
                validation:
                  required_stages: [interoperability, profile, test_suites]
                  fail_on: error
                  test_suites:
                    suites:
                      - id: lot-pass
                        domain: coa
                        data_paths: [suites/good.ttl]
                        cq_convention: robot-sparql-dir
                        cq_path: suites/cqs
                        tier: release
                        graph_mode: asserted
                      - id: lot-provisional-fail
                        domain: experimental
                        data_paths: [suites/bad_prov.ttl]
                        tier: provisional
                """);

        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null);
        assertTrue(policy.valid(), () -> "issues: " + policy.issues());

        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology base = mgr.loadOntologyFromOntologyDocument(temp.resolve("ontology.ttl").toFile());
        ReasonerFactory rf = new ReasonerFactory();

        QcStageExecution seq = TestSuiteService.evaluate(
                policy, Set.of(base), rf, null, GraphMode.AUTO, 30_000L, 100, 1);
        QcStageExecution par = TestSuiteService.evaluate(
                policy, Set.of(base), rf, null, GraphMode.AUTO, 30_000L, 100, 4);

        assertEquals(QcStageVerdict.WARNING, seq.verdict());
        assertEquals("provisional", seq.details().get("tier"));
        assertEquals(2, seq.details().get("total"));
        assertEquals(1, seq.details().get("passed"));
        assertEquals(1, seq.details().get("failed"));
        assertEquals(0, seq.details().get("release_failed"));
        assertEquals(1, seq.details().get("provisional_failed"));
        assertNotNull(seq.details().get("domain_summary"));
        assertEquals(seq.details(), par.details());

        // Verifying one suite must not be judged on (or fail because of) the other suites.
        QcStageExecution only = TestSuiteService.evaluate(
                policy, Set.of(base), rf, null, GraphMode.AUTO, 30_000L, 100, 1, "lot-pass");
        assertEquals(1, only.details().get("total"));
        assertEquals(1, only.details().get("passed"));
        assertEquals(0, only.details().get("failed"));
        assertEquals(QcStageVerdict.SKIPPED, TestSuiteService.evaluate(
                policy, Set.of(base), rf, null, GraphMode.AUTO, 30_000L, 100, 1, "nope").verdict());

        Map<String, Object> obfuscated = QcReportObfuscator.obfuscateProjectQcResult(Map.of(
                "gate", "pass",
                "stages", List.of(Map.of(
                        "stage", "test_suites",
                        "status", "warn",
                        "verdict", "warning",
                        "details", seq.details()))));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stages = (List<Map<String, Object>>) obfuscated.get("stages");
        @SuppressWarnings("unchecked")
        Map<String, Object> details = (Map<String, Object>) stages.get(0).get("details");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> suites = (List<Map<String, Object>>) details.get("suites");
        assertFalse(suites.get(0).containsKey("data_paths"));
        assertEquals("coa", suites.get(0).get("domain"));
        assertNotNull(details.get("domain_summary"));
    }
}
