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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.release.ReleaseReports;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;

class QcReportObfuscatorTest {

    private static final List<String> CANARIES = List.of(
            "LOT-SECRET-9991",
            "PrivateSiteX",
            "0.04219",
            "private-secret-dir",
            "lot9991.ttl");

    @Test
    void obfuscatedJsonJunitAndSarifContainZeroCanariesWhilePreservingVerdictsAndCounts(
            @TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".protege-mcp"));
        Files.createDirectories(dir.resolve("cqs"));
        Files.createDirectories(dir.resolve("shacl"));
        Files.createDirectories(dir.resolve("private-secret-dir"));
        Files.writeString(dir.resolve("ontology.ttl"), """
                @prefix : <https://example.org/ont#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
                <https://example.org/ont> a owl:Ontology ;
                  owl:versionIRI <https://example.org/ont/1.0.0> .
                :Batch a owl:Class .
                :measuredImpurity a owl:DatatypeProperty .
                :manufacturedAt a owl:DatatypeProperty .
                :LOT-SECRET-9991 a :Batch ;
                  :manufacturedAt "PrivateSiteX" ;
                  :measuredImpurity "0.04219"^^xsd:decimal .
                """);
        Files.writeString(dir.resolve("shacl/shapes.ttl"), """
                @prefix : <https://example.org/ont#> .
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
                :BatchShape a sh:NodeShape ;
                  sh:targetClass :Batch ;
                  sh:property [
                    sh:path :measuredImpurity ;
                    sh:maxInclusive 0.01 ;
                    sh:message "Impurity 0.04219 at PrivateSiteX exceeds limit" ;
                  ] .
                """);
        Files.writeString(dir.resolve("private-secret-dir/lot9991.ttl"), """
                @prefix : <https://example.org/ont#> .
                :LOT-SECRET-9991 a :Batch .
                """);
        Files.writeString(dir.resolve("cqs/cq-lot.rq"), """
                # id: cq-lot-count
                # text: How many batches are present?
                # expected: count == 1
                PREFIX ex: <https://example.org/ont#>
                SELECT ?b WHERE { ?b a ex:Batch }
                """);
        Files.writeString(dir.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    {"@id": "ro-crate-metadata.json", "@type": "CreativeWork", "about": {"@id": "./"}, "conformsTo": {"@id": "https://w3id.org/ro/crate/1.1"}},
                    {"@id": "./", "@type": "Dataset", "name": "Obfuscation", "description": "Obfuscation", "datePublished": "2026-12-09", "license": "https://creativecommons.org/licenses/by/4.0/", "identifier": "obf-test", "conformsTo": [{"@id": "https://hakjuoh.github.io/protege-mcp/profiles/project-v1/"}], "mainEntity": {"@id": "ontology.ttl"}, "hasPart": [{"@id": "ontology.ttl"}]},
                    {"@id": "https://hakjuoh.github.io/protege-mcp/profiles/project-v1/", "@type": "CreativeWork", "name": "Profile"},
                    {"@id": "ontology.ttl", "@type": "File", "encodingFormat": "text/turtle", "about": {"@id": "https://example.org/ont"}},
                    {"@id": "https://example.org/ont", "@type": "Dataset", "conformsTo": {"@id": "https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """);
        Path policyPath = dir.resolve(".protege-mcp/project.yaml");
        Files.writeString(policyPath, """
                plugin_version: '>=0.9.0'
                project_id: obf-test
                root_ontology: https://example.org/ont
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/project-v1/
                  root_artifact: ontology.ttl
                  metadata:
                    format: ro-crate-1.1
                    path: ro-crate-metadata.json
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                prefixes:
                  ex: https://example.org/ont#
                validation:
                  required_stages: [interoperability, cqs, shacl, conflict_suites]
                  fail_on: error
                  competency_questions:
                    convention: robot-sparql-dir
                    path: cqs
                  shacl:
                    paths: [shacl/shapes.ttl]
                  conflict_suites:
                    suites:
                      - id: lot-conflict
                        path: private-secret-dir/lot9991.ttl
                        tier: release
                        expected_failure: inconsistent
                """);

        HeadlessProjectQcService.Result res = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(policyPath), new ReasonerFactory(), 25,
                LocalDate.now(ZoneOffset.UTC),
                new HeadlessProjectQcService.Options(
                        GraphMode.AUTO, true, EntailmentCacheKeyProvider.fromEnvironment()));

        assertEquals(true, res.output().get("obfuscated"));
        String json = ReleaseReports.projectJson(res.output());
        String junit = ReleaseReports.projectJunit(res.report(), null);
        String sarif = ReleaseReports.projectSarifJson(res.report(), "ontology");

        for (String canary : CANARIES) {
            assertFalse(json.contains(canary), () -> "Canary leaked in JSON: " + canary);
            assertFalse(junit.contains(canary), () -> "Canary leaked in JUnit: " + canary);
            assertFalse(sarif.contains(canary), () -> "Canary leaked in SARIF: " + canary);
        }

        // Question ID, question text, verdicts, and counts are preserved
        assertTrue(json.contains("cq-lot-count"));
        assertTrue(json.contains("How many batches are present?"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stages = (List<Map<String, Object>>) res.output().get("stages");
        Map<String, Object> cqs = stages.stream()
                .filter(s -> "cqs".equals(s.get("stage"))).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, Object> cqsDetails = (Map<String, Object>) cqs.get("details");
        assertEquals(1, cqsDetails.get("passed"));
        assertEquals(0, cqsDetails.get("failed"));

        // Non-sensitive project gate metadata survives obfuscation
        assertTrue(res.output().containsKey("stages_ran"), "stages_ran must be preserved");
        assertTrue(res.output().containsKey("required_stages"), "required_stages must be preserved");
        assertEquals("error", res.output().get("fail_on"));
        assertTrue(res.output().containsKey("snapshot_consistent"));
        assertTrue(res.output().containsKey("policy_digest"));
        assertTrue(res.output().containsKey("semantic_fingerprint"));
        @SuppressWarnings("unchecked")
        Map<String, Object> topDetails = (Map<String, Object>) res.output().get("details");
        assertEquals("error", topDetails.get("fail_on"));
        assertTrue(((Number) res.output().get("stages_ran")).intValue() > 0);
    }

    @Test
    void obfuscateProjectQcResultRedactsPathsInConfigurationErrors() {
        Map<String, Object> raw = new java.util.LinkedHashMap<>();
        raw.put("gate", "error");
        raw.put("policy_path", "/private/secret-org/project.yaml");
        raw.put("project_root", "/private/secret-org");
        raw.put("errors", List.of("Policy file not found: /private/secret-org/project.yaml"));
        raw.put("details", Map.of("fail_on", "error", "missing_required_stages", List.of("cqs")));

        Map<String, Object> out = QcReportObfuscator.obfuscateProjectQcResult(raw);
        String serialized = out.toString();
        assertEquals(true, out.get("obfuscated"));
        assertEquals("error", out.get("gate"));
        assertFalse(serialized.contains("secret-org"), () -> "Path leaked: " + serialized);
        assertFalse(out.containsKey("policy_path"));
        assertFalse(out.containsKey("project_root"));
        @SuppressWarnings("unchecked")
        Map<String, Object> details = (Map<String, Object>) out.get("details");
        assertEquals(List.of("cqs"), details.get("missing_required_stages"));
    }
}
