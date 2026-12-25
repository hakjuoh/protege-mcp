package io.github.hakjuoh.protege_mcp.core.release;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.contracts.FindingSeverity;
import io.github.hakjuoh.protege_mcp.contracts.GateResult;
import io.github.hakjuoh.protege_mcp.contracts.StageResult;
import io.github.hakjuoh.protege_mcp.contracts.StageStatus;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.sssom.SssomParser;

class ReleaseBundleServiceTest {

    private static final String FP = "sha256:" + "a".repeat(64);
    private static final String CREATED = "2026-07-19T12:00:00Z";

    @Test
    void buildsAnAcyclicChecksummedBundleWithBaselineEvidence() {
        ReleaseBundleService.Bundle bundle = ReleaseBundleService.build(request(
                Map.of("identical", false), "https://example.org/ontology/0.9.0"));

        assertEquals(List.of("ontology.ttl", "reports/qc.json", "reports/qc.md",
                "reports/qc.xml", "reports/qc.sarif", "reports/diff.json",
                "ro-crate-preview.html", "ro-crate-metadata.json", "manifest.json"),
                bundle.artifacts().stream().map(ReleaseBundleService.Artifact::path).toList());
        Map<String, ReleaseBundleService.Artifact> byPath = bundle.artifacts().stream()
                .collect(Collectors.toMap(ReleaseBundleService.Artifact::path, value -> value,
                        (left, right) -> left, LinkedHashMap::new));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> manifestArtifacts =
                (List<Map<String, Object>>) bundle.manifest().get("artifacts");
        assertEquals(bundle.artifacts().size() - 1, manifestArtifacts.size());
        assertFalse(manifestArtifacts.stream()
                .anyMatch(row -> "manifest.json".equals(row.get("path"))));
        for (Map<String, Object> row : manifestArtifacts) {
            ReleaseBundleService.Artifact actual = byPath.get(row.get("path"));
            assertEquals(actual.sha256(), row.get("sha256"));
            assertEquals(actual.bytes(), ((Number) row.get("bytes")).longValue());
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> baseline = (Map<String, Object>) bundle.manifest().get("baseline");
        assertEquals("https://example.org/ontology/0.9.0", baseline.get("version_iri"));
        assertEquals("reports/diff.json", baseline.get("report"));
    }

    @Test
    void crateCarriesOntologyIdentityAndQcEvidence() throws Exception {
        ReleaseBundleService.Bundle bundle = ReleaseBundleService.build(request(null, null));
        byte[] crateBytes = bundle.artifacts().stream()
                .filter(a -> "ro-crate-metadata.json".equals(a.path()))
                .findFirst().orElseThrow().content();
        String crateJson = new String(crateBytes, java.nio.charset.StandardCharsets.UTF_8);
        com.fasterxml.jackson.databind.JsonNode document =
                io.github.hakjuoh.protege_mcp.contracts.ContractJson.mapper().readTree(crateJson);
        boolean descriptorOnlyBase = false;
        boolean ontologyEntity = false;
        boolean previewEntity = false;
        boolean detachedImport = false;
        for (com.fasterxml.jackson.databind.JsonNode entity : document.get("@graph")) {
            if ("ro-crate-metadata.json".equals(entity.path("@id").asText())) {
                descriptorOnlyBase = entity.path("conformsTo").path("@id").asText()
                        .equals("https://w3id.org/ro/crate/1.1");
            }
            if ("https://example.org/ontology".equals(entity.path("@id").asText())) {
                ontologyEntity = entity.path(RoCrateOntologyExtension.QC_GATE_KEY)
                        .asText().equals("pass")
                        && entity.path(RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY)
                                .asText().equals(FP)
                        && entity.path(RoCrateOntologyExtension.AXIOM_COUNT_KEY)
                                .isIntegralNumber();
            }
            if ("ro-crate-preview.html".equals(entity.path("@id").asText())
                    && "CreativeWork".equals(entity.path("@type").asText())
                    && "./".equals(entity.path("about").path("@id").asText())) {
                previewEntity = entity.has(RoCrateOntologyExtension.SHA256_KEY);
            }
            if (entity.path(RoCrateOntologyExtension.DETACHED_KEY)
                    .asBoolean(false)) {
                detachedImport = true;
            }
        }
        assertTrue(descriptorOnlyBase && ontologyEntity && previewEntity, crateJson);
        // The identity-only fallback (no snapshot supplied) emits no detached imports.
        assertFalse(detachedImport, crateJson);
    }

    @Test
    void crateEmissionRequiresOptInAndLicenseIsOptional() {
        byte[] ontology = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                .getBytes(StandardCharsets.UTF_8);
        ReleaseBundleService.Request optedOut = new ReleaseBundleService.Request(
                "project", "https://example.org/ontology", "https://example.org/ontology/1.0.0",
                CREATED, "https://www.apache.org/licenses/LICENSE-2.0", FP, FP, true,
                gate(), ontology, "ontology.ttl", "text/turtle", null, null, 50,
                List.of(), false, null, null);
        assertFalse(ReleaseBundleService.build(optedOut).artifacts().stream()
                .anyMatch(a -> "ro-crate-metadata.json".equals(a.path())));

        ReleaseBundleService.Request noLicense = new ReleaseBundleService.Request(
                "project", "https://example.org/ontology", "https://example.org/ontology/1.0.0",
                CREATED, null, FP, FP, true,
                gate(), ontology, "ontology.ttl", "text/turtle", null, null, 50,
                List.of(), true, null, null);
        ReleaseBundleService.Bundle bundle = ReleaseBundleService.build(noLicense);
        byte[] crateBytes = bundle.artifacts().stream()
                .filter(a -> "ro-crate-metadata.json".equals(a.path()))
                .findFirst().orElseThrow().content();
        String crateJson = new String(crateBytes, java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(crateJson.contains("\"license\""));
        assertFalse(crateJson.contains("License not specified"));
        assertEquals(1, bundle.warnings().size(),
                "license-less release bundle must carry the structured warning");
        assertEquals("license_missing", bundle.warnings().get(0).get("code"));
        assertEquals("warning", bundle.warnings().get(0).get("severity"));

        ReleaseBundleService.Request licensed = new ReleaseBundleService.Request(
                "project", "https://example.org/ontology", "https://example.org/ontology/1.0.0",
                CREATED, "https://www.apache.org/licenses/LICENSE-2.0", FP, FP, true,
                gate(), ontology, "ontology.ttl", "text/turtle", null, null, 50,
                List.of(), true, null, null);
        assertTrue(ReleaseBundleService.build(licensed).warnings().isEmpty(),
                "licensed release bundle must not carry license warnings");
    }

    @Test
    void omitsDiffAndBaselineTogether() {
        ReleaseBundleService.Bundle bundle = ReleaseBundleService.build(request(null, null));

        assertFalse(bundle.artifacts().stream()
                .anyMatch(artifact -> "reports/diff.json".equals(artifact.path())));
        assertFalse(bundle.manifest().containsKey("baseline"));
        assertEquals(8, bundle.artifacts().size());
    }

    @Test
    void isDeterministicForTheSameClockInput() {
        ReleaseBundleService.Bundle first = ReleaseBundleService.build(request(null, null));
        ReleaseBundleService.Bundle second = ReleaseBundleService.build(request(null, null));

        assertEquals(first.manifest(), second.manifest());
        for (int index = 0; index < first.artifacts().size(); index++) {
            assertEquals(first.artifacts().get(index).path(), second.artifacts().get(index).path());
            assertArrayEquals(first.artifacts().get(index).content(),
                    second.artifacts().get(index).content());
        }
    }

    @Test
    void artifactBytesAreDefensive() {
        ReleaseBundleService.Artifact ontology =
                ReleaseBundleService.build(request(null, null)).artifacts().get(0);
        byte[] expected = ontology.content();
        byte[] mutation = ontology.content();
        mutation[0] ^= 0x7f;

        assertArrayEquals(expected, ontology.content());
        assertEquals(ArtifactStore.sha256(ontology.content()), ontology.sha256());
    }

    @Test
    void refusesEscapingNestedAndReservedOntologyArtifactPaths() {
        for (String path : List.of("../ontology.ttl", "nested/ontology.ttl", "manifest.json",
                "MANIFEST.JSON", "ro-crate-metadata.json", "Reports", "C:\\ontology.ttl",
                "NUL.ttl", "COM1", "ontology.ttl.", "ontology.ttl ")) {
            assertThrows(IllegalArgumentException.class,
                    () -> request(null, null, path), path);
        }
    }

    @Test
    void collectOptInArtifactsRejectsOversizedSssomStoreWithoutUnboundedRead(@TempDir java.nio.file.Path dir)
            throws Exception {
        java.nio.file.Files.createDirectories(dir.resolve(".protege-mcp"));
        java.nio.file.Files.writeString(dir.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n<https://example.org/ont> a owl:Ontology .\n");
        java.nio.file.Files.writeString(dir.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    {"@id": "ro-crate-metadata.json", "@type": "CreativeWork", "about": {"@id": "./"}, "conformsTo": {"@id": "https://w3id.org/ro/crate/1.1"}},
                    {"@id": "./", "@type": "Dataset", "name": "Rel", "description": "Rel", "datePublished": "2026-12-09", "license": "https://creativecommons.org/licenses/by/4.0/", "identifier": "rel", "conformsTo": [{"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"}], "mainEntity": {"@id": "ontology.ttl"}, "hasPart": [{"@id": "ontology.ttl"}]},
                    {"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9", "@type": "CreativeWork", "name": "Profile"},
                    {"@id": "ontology.ttl", "@type": "File", "encodingFormat": "text/turtle", "about": {"@id": "https://example.org/ont"}},
                    {"@id": "https://example.org/ont", "@type": "Dataset", "conformsTo": {"@id": "https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """);
        java.nio.file.Path policyPath = dir.resolve(".protege-mcp/project.yaml");
        java.nio.file.Files.writeString(policyPath, """
                plugin_version: '>=0.9.0'
                project_id: rel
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
                validation:
                  required_stages: [interoperability]
                release:
                  include_mappings: true
                """);
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null);
        org.junit.jupiter.api.Assertions.assertTrue(policy.valid(), () -> policy.issues().toString());
        java.nio.file.Path mapPath = dir.resolve(".protege-mcp/mappings.sssom.tsv");
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(mapPath.toFile(), "rw")) {
            raf.setLength(SssomParser.MAX_BYTES + 1L);
        }

        java.io.IOException thrown = assertThrows(java.io.IOException.class,
                () -> ReleaseBundleService.collectOptInArtifacts(policy));
        org.junit.jupiter.api.Assertions.assertTrue(
                thrown.getMessage().contains("mappings.sssom.tsv")
                        && thrown.getMessage().contains("exceeds the maximum allowed size"),
                thrown::getMessage);
    }

    private static ReleaseBundleService.Request request(Map<String, Object> baseline,
            String baselineVersion) {
        return request(baseline, baselineVersion, "ontology.ttl");
    }

    private static ReleaseBundleService.Request request(Map<String, Object> baseline,
            String baselineVersion, String artifactPath) {
        byte[] ontology = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                .getBytes(StandardCharsets.UTF_8);
        return new ReleaseBundleService.Request("project", "https://example.org/ontology",
                "https://example.org/ontology/1.0.0", CREATED,
                "https://www.apache.org/licenses/LICENSE-2.0", FP, FP, true,
                gate(), ontology, artifactPath, "text/turtle", baseline,
                baselineVersion, 50, List.of(), true, null, null);
    }

    @Test
    void releaseCrateWithRealSnapshotCarriesCountsQcDetachedImportsAndPreview() throws Exception {
        io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshot =
                new io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot(
                        "https://example.org/ontology", "https://example.org/ontology/1.0.0",
                        false, 12, 10, Map.of("Class", 2), 2, 1,
                        List.of("https://example.org/imported"),
                        List.of(new io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow(
                                        "https://example.org/ontology",
                                        "https://example.org/ontology/1.0.0", null, "root", 0, true),
                                new io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow(
                                        "https://example.org/imported", null, null, "direct", 1, true)),
                        List.of(), new io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot.QcEvidence(
                                "pass", List.of(), 1, 0, 0, FP, null, FP, null, true));
        byte[] ontology = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                .getBytes(StandardCharsets.UTF_8);
        ReleaseBundleService.Bundle bundle = ReleaseBundleService.build(new ReleaseBundleService.Request(
                "project", "https://example.org/ontology", "https://example.org/ontology/1.0.0",
                CREATED, null, FP, FP, true, gate(), ontology, "ontology.ttl", "text/turtle",
                null, null, 50, List.of(), true, null, null, List.of(), snapshot));
        String crateJson = new String(bundle.artifacts().stream()
                .filter(a -> "ro-crate-metadata.json".equals(a.path())).findFirst().orElseThrow()
                .content(), StandardCharsets.UTF_8);
        com.fasterxml.jackson.databind.JsonNode document =
                io.github.hakjuoh.protege_mcp.contracts.ContractJson.mapper().readTree(crateJson);
        boolean counts = false;
        boolean detached = false;
        boolean previewEntity = false;
        for (com.fasterxml.jackson.databind.JsonNode entity : document.get("@graph")) {
            if ("https://example.org/ontology".equals(entity.path("@id").asText())) {
                counts = entity.path(RoCrateOntologyExtension.AXIOM_COUNT_KEY).intValue() == 12
                        && "pass".equals(entity.path(RoCrateOntologyExtension.QC_GATE_KEY).asText())
                        && FP.equals(entity.path(RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY).asText());
            }
            if ("https://example.org/imported".equals(entity.path("@id").asText())) {
                detached = entity.path(RoCrateOntologyExtension.DETACHED_KEY).asBoolean(false)
                        && "direct".equals(entity.path(RoCrateOntologyExtension.IMPORT_ROLE_KEY).asText());
            }
            if ("ro-crate-preview.html".equals(entity.path("@id").asText())) {
                previewEntity = "CreativeWork".equals(entity.path("@type").asText())
                        && "./".equals(entity.path("about").path("@id").asText())
                        && entity.has(RoCrateOntologyExtension.SHA256_KEY);
            }
        }
        assertTrue(counts, crateJson);
        assertTrue(detached, crateJson);
        assertTrue(previewEntity, crateJson);
        String preview = new String(bundle.artifacts().stream()
                .filter(a -> "ro-crate-preview.html".equals(a.path())).findFirst().orElseThrow()
                .content(), StandardCharsets.UTF_8);
        assertTrue(preview.contains("https://example.org/ontology"));
    }

    @Test
    void releaseCrateWithNullOntologyIriStillValidates() {
        byte[] ontology = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                .getBytes(StandardCharsets.UTF_8);
        ReleaseBundleService.Request anonymous = new ReleaseBundleService.Request(
                "project", null, null, CREATED, null, FP, FP, true, gate(), ontology,
                "ontology.ttl", "text/turtle", null, null, 50, List.of(), true, null, null);
        ReleaseBundleService.Bundle bundle = ReleaseBundleService.build(anonymous);
        assertTrue(bundle.artifacts().stream()
                .anyMatch(a -> "ro-crate-metadata.json".equals(a.path())));
    }

    @Test
    void suppliedSnapshotWithoutQcStillCarriesAggregatedGateEvidence() throws Exception {
        // Plugin-style: snapshot built with no QC evidence, but the aggregated gate
        // carries a reasoner, policy digest, and a synthetic release stage.
        io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshot =
                new io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot(
                        "https://example.org/ontology", "https://example.org/ontology/1.0.0",
                        false, 12, 10, Map.of("Class", 2), 2, 1,
                        List.of(), List.of(), List.of(), null);
        byte[] ontology = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                .getBytes(StandardCharsets.UTF_8);
        StageResult qcStage = new StageResult("interoperability", StageStatus.PASS, null,
                List.of(), Map.of());
        StageResult releaseStage = new StageResult("release", StageStatus.PASS, null,
                List.of(), Map.of());
        GateResult aggregated = GateResult.aggregate(">=0.9.0", FP,
                List.of("interoperability", "release"), List.of(qcStage, releaseStage),
                FindingSeverity.ERROR);
        ReleaseBundleService.Bundle bundle = ReleaseBundleService.build(
                new ReleaseBundleService.Request("project", "https://example.org/ontology",
                        "https://example.org/ontology/1.0.0", CREATED, null, FP, FP, true,
                        aggregated, ontology, "ontology.ttl", "text/turtle", null, null, 50,
                        List.of(), true, "rdf-dataset-fingerprint-value", "ELK",
                        List.of(), snapshot));
        String crateJson = new String(bundle.artifacts().stream()
                .filter(a -> "ro-crate-metadata.json".equals(a.path())).findFirst().orElseThrow()
                .content(), StandardCharsets.UTF_8);
        com.fasterxml.jackson.databind.JsonNode document =
                io.github.hakjuoh.protege_mcp.contracts.ContractJson.mapper().readTree(crateJson);
        boolean evidence = false;
        for (com.fasterxml.jackson.databind.JsonNode entity : document.get("@graph")) {
            if ("https://example.org/ontology".equals(entity.path("@id").asText())) {
                evidence = "pass".equals(entity.path(RoCrateOntologyExtension.QC_GATE_KEY).asText())
                        && FP.equals(entity.path(RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY).asText())
                        && FP.equals(entity.path(RoCrateOntologyExtension.POLICY_SHA256_KEY).asText())
                        && "ELK".equals(entity.path(RoCrateOntologyExtension.REASONER_KEY).asText())
                        && entity.path(RoCrateOntologyExtension.QC_STAGES_KEY).size() == 2
                        && entity.path(RoCrateOntologyExtension.QC_STAGES_RAN_KEY).size() == 2;
            }
        }
        assertTrue(evidence, crateJson);
    }

    private static GateResult gate() {
        StageResult stage = new StageResult("release", StageStatus.PASS, null,
                List.of(), Map.of());
        return GateResult.aggregate(">=0.9.0", FP, List.of("release"), List.of(stage),
                FindingSeverity.ERROR);
    }
}
