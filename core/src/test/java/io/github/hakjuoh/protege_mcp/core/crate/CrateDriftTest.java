package io.github.hakjuoh.protege_mcp.core.crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologyAnnotation;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/** Digest comparison in drift detection when artifact bytes are available. */
class CrateDriftTest {

    private static final String ONT = "https://example.org/ont/root";
    private static final String VER = "https://example.org/ont/root/1.0.0";
    private static final String SHA256_TERM = RoCrateOntologyExtension.SHA256_KEY;

    @Test
    void matchingDigestIsClean(@TempDir Path temp) throws Exception {
        byte[] bytes = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                .getBytes(StandardCharsets.UTF_8);
        OntologySnapshot snapshot = snapshot();
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                new ProjectCrateGenerator.Options("root-project", "ontology.ttl", "text/turtle",
                        "2026-12-23", null, null, null, List.of(), null, null, RoCrateVersion.V1_1,
                        (long) bytes.length, "sha256:" + ProjectCrateGenerator.sha256(new String(bytes, StandardCharsets.UTF_8))),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path manifest = write(temp, crate.metadataJson());
        CrateDrift.DriftReport report = CrateDrift.check(manifest, snapshot,
                Map.of("ontology.ttl", bytes));
        assertEquals("clean", report.status(), () -> report.differences().toString());
    }

    @Test
    void tamperedDigestIsDrift(@TempDir Path temp) throws Exception {
        byte[] bytes = "original bytes".getBytes(StandardCharsets.UTF_8);
        byte[] tampered = "tampered bytes".getBytes(StandardCharsets.UTF_8);
        OntologySnapshot snapshot = snapshot();
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                new ProjectCrateGenerator.Options("root-project", "ontology.ttl", "text/turtle",
                        "2026-12-23", null, null, null, List.of(), null, null, RoCrateVersion.V1_1,
                        (long) bytes.length, ProjectCrateGenerator.sha256(new String(bytes, StandardCharsets.UTF_8))),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path manifest = write(temp, crate.metadataJson());
        CrateDrift.DriftReport report = CrateDrift.check(manifest, snapshot,
                Map.of("ontology.ttl", tampered));
        assertEquals("drifted", report.status());
        assertTrue(report.differences().stream()
                .anyMatch(d -> d.startsWith("digest stored=") && d.contains("ontology.ttl")),
                () -> report.differences().toString());
    }

    @Test
    void missingDigestWithBytesAvailableIsDrift(@TempDir Path temp) throws Exception {
        byte[] bytes = "some bytes".getBytes(StandardCharsets.UTF_8);
        OntologySnapshot snapshot = snapshot();
        // Generate without root-artifact digest evidence: the File entity carries no sha256.
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path manifest = write(temp, crate.metadataJson());
        CrateDrift.DriftReport report = CrateDrift.check(manifest, snapshot,
                Map.of("ontology.ttl", bytes));
        assertEquals("drifted", report.status());
        assertTrue(report.differences().stream()
                .anyMatch(d -> d.startsWith("digest stored=(missing)") && d.contains("ontology.ttl")),
                () -> report.differences().toString());
    }

    @Test
    void missingDigestWithoutBytesIsPresenceOnly(@TempDir Path temp) throws Exception {
        OntologySnapshot snapshot = snapshot();
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path manifest = write(temp, crate.metadataJson());
        // No bytes: presence-only behavior is unchanged and the crate is clean.
        assertEquals("clean", CrateDrift.check(manifest, snapshot).status());
        assertEquals("clean", CrateDrift.check(manifest, snapshot, Map.of()).status());
    }

    @Test
    void attachedFileDigestIsComparedNotJustRootArtifact(@TempDir Path temp) throws Exception {
        OntologySnapshot snapshot = snapshot();
        ProjectCrateGenerator.AttachedFile attached = new ProjectCrateGenerator.AttachedFile(
                "reports/qc.json", "application/json",
                "sha256:" + ProjectCrateGenerator.sha256("{\"gate\":\"pass\"}"), 16L);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(attached));
        Path manifest = write(temp, crate.metadataJson());
        byte[] actual = "{\"gate\":\"fail\"}".getBytes(StandardCharsets.UTF_8);
        CrateDrift.DriftReport report = CrateDrift.check(manifest, snapshot,
                Map.of("reports/qc.json", actual));
        assertEquals("drifted", report.status());
        assertTrue(report.differences().stream()
                .anyMatch(d -> d.startsWith("digest stored=") && d.contains("reports/qc.json")),
                () -> report.differences().toString());
    }

    @Test
    void sha256PrefixIsNormalizedOnEitherSide(@TempDir Path temp) throws Exception {
        byte[] bytes = "prefixed".getBytes(StandardCharsets.UTF_8);
        OntologySnapshot snapshot = snapshot();
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                new ProjectCrateGenerator.Options("root-project", "ontology.ttl", "text/turtle",
                        "2026-12-23", null, null, null, List.of(), null, null, RoCrateVersion.V1_1,
                        (long) bytes.length, "sha256:" + ProjectCrateGenerator.sha256(new String(bytes, StandardCharsets.UTF_8))),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        ObjectMapper mapper = ContractJson.mapper();
        JsonNode document = mapper.readTree(crate.metadataJson());
        ArrayNode graph = (ArrayNode) document.get("@graph");
        for (JsonNode entity : graph) {
            if ("ontology.ttl".equals(entity.path("@id").asText())) {
                // Store with the sha256: prefix (generator strips it; restore it here).
                ((ObjectNode) entity).put(SHA256_TERM, "sha256:" + entity.get(SHA256_TERM).asText());
            }
        }
        Path manifest = write(temp, mapper.writeValueAsString(document));
        CrateDrift.DriftReport report = CrateDrift.check(manifest, snapshot,
                Map.of("ontology.ttl", bytes));
        assertEquals("clean", report.status(), () -> report.differences().toString());
    }

    @Test
    void staleExtraOntologyReportsDrift(@TempDir Path temp) throws Exception {
        OntologySnapshot primary = snapshot();
        OntologySnapshot extra = extraSnapshot(10, "https://example.org/ont/extra/1.0.0");
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(primary,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(), List.of(extra));
        Path manifest = write(temp, crate.metadataJson());
        OntologySnapshot changedExtra = extraSnapshot(11, "https://example.org/ont/extra/1.0.0");
        CrateDrift.DriftReport report = CrateDrift.check(manifest, primary, Map.of(),
                List.of(changedExtra));
        assertEquals("drifted", report.status());
        assertTrue(report.differences().stream()
                .anyMatch(d -> d.contains("https://example.org/ont/extra")),
                () -> report.differences().toString());
    }

    @Test
    void missingExtraEntityReportsDrift(@TempDir Path temp) throws Exception {
        OntologySnapshot primary = snapshot();
        OntologySnapshot extra = extraSnapshot(10, "https://example.org/ont/extra/1.0.0");
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(primary,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(), List.of(extra));
        ObjectMapper mapper = ContractJson.mapper();
        JsonNode document = mapper.readTree(crate.metadataJson());
        ArrayNode graph = (ArrayNode) document.get("@graph");
        for (int i = graph.size() - 1; i >= 0; i--) {
            if ("https://example.org/ont/extra".equals(graph.get(i).path("@id").asText())) {
                graph.remove(i);
            }
        }
        Path manifest = write(temp, mapper.writeValueAsString(document));
        CrateDrift.DriftReport report = CrateDrift.check(manifest, primary, Map.of(),
                List.of(extra));
        assertEquals("drifted", report.status());
        assertTrue(report.differences().stream()
                .anyMatch(d -> d.startsWith("ontology entity not found: https://example.org/ont/extra")),
                () -> report.differences().toString());
    }

    @Test
    void unchangedMultiOntologyCrateIsClean(@TempDir Path temp) throws Exception {
        OntologySnapshot primary = snapshot();
        OntologySnapshot extra = extraSnapshot(10, "https://example.org/ont/extra/1.0.0");
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(primary,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(), List.of(extra));
        Path manifest = write(temp, crate.metadataJson());
        assertEquals("clean", CrateDrift.check(manifest, primary, Map.of(), List.of(extra)).status(),
                () -> "multi-ontology crate should be clean");
    }

    @Test
    void qcOnlyChangeReportsDrift(@TempDir Path temp) throws Exception {
        OntologySnapshot withPass = withQc("pass", "fp-pass");
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(withPass,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path manifest = write(temp, crate.metadataJson());
        OntologySnapshot withFail = withQc("fail", "fp-fail");
        CrateDrift.DriftReport report = CrateDrift.check(manifest, withFail);
        assertEquals("drifted", report.status());
        assertTrue(report.differences().stream().anyMatch(d -> d.startsWith("qcGate")),
                () -> report.differences().toString());
    }

    @Test
    void unchangedQcBearingCrateIsClean(@TempDir Path temp) throws Exception {
        OntologySnapshot qcSnapshot = withQc("pass", "fp-pass");
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(qcSnapshot,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path manifest = write(temp, crate.metadataJson());
        assertEquals("clean", CrateDrift.check(manifest, qcSnapshot).status(),
                () -> "QC-bearing crate should be clean when unchanged");
    }

    @Test
    void qcPresentVsAbsentMismatchReportsDriftInBothDirections(@TempDir Path temp) throws Exception {
        OntologySnapshot withQc = withQc("pass", "fp-pass");
        OntologySnapshot withoutQc = snapshot();

        ProjectCrateGenerator.GeneratedCrate crateWithQc = ProjectCrateGenerator.generate(withQc,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path manifestWithQc = write(temp, crateWithQc.metadataJson());
        CrateDrift.DriftReport storedHasQc = CrateDrift.check(manifestWithQc, withoutQc);
        assertEquals("drifted", storedHasQc.status());
        assertTrue(storedHasQc.differences().stream()
                        .anyMatch(d -> d.contains("stored crate carries QC evidence")),
                () -> storedHasQc.differences().toString());

        ProjectCrateGenerator.GeneratedCrate crateWithoutQc = ProjectCrateGenerator.generate(withoutQc,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path manifestWithoutQc = write(temp, crateWithoutQc.metadataJson());
        CrateDrift.DriftReport currentHasQc = CrateDrift.check(manifestWithoutQc, withQc);
        assertEquals("drifted", currentHasQc.status());
        assertTrue(currentHasQc.differences().stream()
                        .anyMatch(d -> d.contains("stored crate has no QC evidence")),
                () -> currentHasQc.differences().toString());
    }

    @Test
    void annotationValueOnlyChangeReportsDrift(@TempDir Path temp) throws Exception {
        OntologySnapshot original = snapshot();
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(original,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path manifest = write(temp, crate.metadataJson());
        OntologySnapshot retitled = new OntologySnapshot(ONT, VER, false, 42, 30,
                Map.of("Class", 3, "ObjectProperty", 1), 4, 2,
                List.of("https://example.org/ont/imported"),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true),
                        new ImportedOntologyRow("https://example.org/ont/imported", null, null,
                                "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Renamed Ontology", "en", null)), null);
        CrateDrift.DriftReport report = CrateDrift.check(manifest, retitled);
        assertEquals("drifted", report.status());
        assertTrue(report.differences().stream().anyMatch(d -> d.startsWith("snapshotHash")),
                () -> report.differences().toString());
    }

    @Test
    void qcLessSnapshotHashIsStable(@TempDir Path temp) throws Exception {
        // The QC-less hash must not change when annotation material is added only
        // for snapshots that carry annotations; a bare snapshot keeps its hash.
        OntologySnapshot bare = new OntologySnapshot(ONT, VER, false, 1, 1, Map.of(), 1, 0,
                List.of(), List.of(), List.of(), null);
        String first = ProjectCrateGenerator.snapshotHash(bare);
        assertEquals(first, ProjectCrateGenerator.snapshotHash(bare));
        assertTrue(!first.equals(ProjectCrateGenerator.snapshotHash(withQc("pass", "fp"))));
    }

    private static OntologySnapshot extraSnapshot(int axioms, String versionIri) {
        return new OntologySnapshot("https://example.org/ont/extra", versionIri, false,
                axioms, axioms, Map.of("Class", 2), 2, 0, List.of(), List.of(), List.of(), null);
    }

    private static OntologySnapshot withQc(String gate, String fingerprint) {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence(gate,
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0),
                        new OntologySnapshot.QcEvidence.StageEvidence("reasoning", "pass", 0)),
                2, 0, 0, fingerprint, null, null, null, null);
        OntologySnapshot base = snapshot();
        return new OntologySnapshot(base.ontologyIri(), base.versionIri(), base.anonymous(),
                base.axiomCount(), base.logicalAxiomCount(), base.entityTypeCounts(),
                base.signatureEntityCount(), base.ontologyAnnotationCount(), base.directImports(),
                base.importsClosure(), base.annotations(), qc);
    }

    private static Path write(Path temp, String json) throws Exception {
        Path manifest = temp.resolve("ro-crate-metadata.json");
        Files.writeString(manifest, json);
        return manifest;
    }

    private static OntologySnapshot snapshot() {
        return new OntologySnapshot(ONT, VER, false, 42, 30, Map.of("Class", 3, "ObjectProperty", 1),
                4, 2, List.of("https://example.org/ont/imported"),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true),
                        new ImportedOntologyRow("https://example.org/ont/imported", null, null,
                                "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Root Ontology", "en", null)), null);
    }
}
