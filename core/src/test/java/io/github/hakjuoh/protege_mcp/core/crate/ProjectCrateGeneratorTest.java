package io.github.hakjuoh.protege_mcp.core.crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologyAnnotation;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectInteroperability;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateProjectProfileValidator;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

class ProjectCrateGeneratorTest {

    private static final String ONT = "https://example.org/ont/root";
    private static final String VER = "https://example.org/ont/root/1.0.0";

    @Test
    void generatesValidCrateWithExtensionAndPreview(@TempDir Path temp) throws Exception {
        OntologySnapshot snapshot = snapshot(null);
        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", "text/turtle", "2026-12-23",
                null, null, null, List.of(), null, null, RoCrateVersion.V1_1);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(
                snapshot, options, CrateMetadataMapping.PolicyFallback.none(), List.of());

        Path manifest = temp.resolve("ro-crate-metadata.json");
        Files.writeString(manifest, crate.metadataJson());
        var result = RoCrateProjectProfileValidator.validate(manifest, RoCrateVersion.V1_1,
                crate.profile());
        assertTrue(result.valid(), () -> result.issues().toString());

        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode descriptor = entity(document, "ro-crate-metadata.json");
        assertEquals("https://w3id.org/ro/crate/1.1",
                descriptor.get("conformsTo").path("@id").asText());
        JsonNode root = entity(document, "./");
        assertEquals("Root Ontology", root.get("name").asText());
        assertEquals(ProjectInteroperability.PROFILE_IRI,
                root.get("conformsTo").path("@id").asText());
        assertFalse(root.has("license"));
        JsonNode ontology = entity(document, ONT);
        assertEquals(42, ontology.get(RoCrateOntologyExtension.AXIOM_COUNT).intValue());
        assertEquals(VER, ontology.get(RoCrateOntologyExtension.VERSION_IRI).asText());
        JsonNode imported = entity(document, "https://example.org/ont/imported");
        assertEquals(true, imported.get(RoCrateOntologyExtension.DETACHED).booleanValue());
        assertFalse(imported.has("contentSize"));
        JsonNode preview = entity(document, ProjectCrateGenerator.PREVIEW_FILE);
        assertEquals("text/html", preview.get("encodingFormat").asText());
        assertTrue(crate.previewHtml().contains("Root Ontology"));
        assertTrue(crate.previewHtml().contains("https://example.org/ont/imported"));
    }

    @Test
    void embedsQcEvidenceAndProvenanceAgent() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0)),
                1, 0, 0, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT", true);
        OntologySnapshot snapshot = snapshot(qc);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());

        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode ontology = entity(document, ONT);
        assertEquals("pass", ontology.get(RoCrateOntologyExtension.QC_GATE).asText());
        assertEquals("policy-sha", ontology.get(RoCrateOntologyExtension.POLICY_SHA256).asText());
        assertEquals(1, ontology.get(RoCrateOntologyExtension.QC_STAGES).size());
        JsonNode action = entity(document, "#crate-action");
        assertNotNull(action.get("agent"));
        assertEquals("https://github.com/hakjuoh/protege-mcp",
                action.get("instrument").path("@id").asText());
    }

    @Test
    void noQcOmitsQcProperties() throws Exception {
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode ontology = entity(ContractJson.mapper().readTree(crate.metadataJson()), ONT);
        assertFalse(ontology.has(RoCrateOntologyExtension.QC_GATE));
        assertFalse(ontology.has(RoCrateOntologyExtension.SEMANTIC_FINGERPRINT));
    }

    @Test
    void goldenFixtureMatchesGeneratedOutput() throws Exception {
        OntologySnapshot snapshot = snapshot(null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path golden = Path.of("src", "test", "resources", "fixtures", "crate",
                "single-ontology-crate.json");
        Path resolved = Files.exists(golden) ? golden
                : Path.of("core").resolve(golden);
        assertTrue(Files.exists(resolved), "golden fixture missing: " + resolved);
        assertEquals(Files.readString(resolved), crate.metadataJson(),
                "golden fixture must be regenerated by the real generator");
        assertCrateValid(crate);
    }

    @Test
    void multiOntologyGoldenFixtureMatchesGeneratedOutput() throws Exception {
        OntologySnapshot module = new OntologySnapshot("https://example.org/ont/module",
                "https://example.org/ont/module/1.0.0", false, 7, 5,
                Map.of("Class", 2), 2, 1, List.of(),
                List.of(new ImportedOntologyRow("https://example.org/ont/module",
                        "https://example.org/ont/module/1.0.0", null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Module Ontology", "en", null)),
                null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(), List.of(module));
        Path resolved = resolveFixture("multi-ontology-crate.json");
        assertEquals(Files.readString(resolved), crate.metadataJson(),
                "golden fixture must be regenerated by the real generator");
        assertCrateValid(crate);
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        JsonNode moduleEntity = entity(document, "https://example.org/ont/module");
        assertEquals(7, moduleEntity.get(RoCrateOntologyExtension.AXIOM_COUNT).intValue());
        JsonNode root = entity(document, "./");
        assertTrue(hasPart(root, "https://example.org/ont/module"),
                "root hasPart must list the extra ontology");
    }

    @Test
    void extraOntologyAlsoImportedEmitsOneEntityAndOneHasPart() throws Exception {
        // The most common multi-ontology shape: the root imports the module and
        // both are bound as extras. The module IRI must appear exactly once in
        // @graph (no entity_id_duplicate) and once in root hasPart, and the
        // module's creator entity must be present so its creator ref resolves.
        String module = "https://example.org/ont/module";
        OntologySnapshot root = new OntologySnapshot(ONT, VER, false, 42, 30,
                Map.of("Class", 3), 4, 2, List.of(module),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true),
                        new ImportedOntologyRow(module, "https://example.org/ont/module/1.0.0",
                                null, "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Root Ontology", "en", null)),
                null);
        OntologySnapshot moduleSnapshot = new OntologySnapshot(module,
                "https://example.org/ont/module/1.0.0", false, 7, 5,
                Map.of("Class", 2), 2, 1, List.of(),
                List.of(new ImportedOntologyRow(module, "https://example.org/ont/module/1.0.0",
                        null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                                "Module Ontology", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCT_CREATOR,
                                "Grace Hopper", null, null)),
                null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(root,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of(), List.of(moduleSnapshot));
        assertCrateValid(crate);
        JsonNode document = ContractJson.mapper().readTree(crate.metadataJson());
        int moduleEntities = 0;
        for (JsonNode node : document.get("@graph")) {
            if (module.equals(node.path("@id").asText())) {
                moduleEntities++;
            }
        }
        assertEquals(1, moduleEntities, "module IRI must be emitted exactly once");
        JsonNode rootEntity = entity(document, "./");
        int hasPartCount = 0;
        for (JsonNode part : rootEntity.get("hasPart")) {
            if (module.equals(part.path("@id").asText())) {
                hasPartCount++;
            }
        }
        assertEquals(1, hasPartCount, "hasPart must list the module once");
        JsonNode moduleEntity = entity(document, module);
        assertEquals(7, moduleEntity.get(RoCrateOntologyExtension.AXIOM_COUNT).intValue(),
                "the bound module snapshot (not the detached import row) must win");
        assertTrue(moduleEntity.has("creator"), "module creator ref must be emitted");
        boolean creatorPresent = false;
        for (JsonNode node : document.get("@graph")) {
            if ("Grace Hopper".equals(node.path("name").asText())) {
                creatorPresent = true;
            }
        }
        assertTrue(creatorPresent, "module creator entity must be present in @graph");
    }

    @Test
    void qcPassGoldenFixtureMatchesGeneratedOutput() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0),
                        new OntologySnapshot.QcEvidence.StageEvidence("profile", "pass", 0)),
                2, 0, 0, "sha256:" + "a".repeat(64), "rdf-fp", "policy-sha", "HermiT", true);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(qc),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path resolved = resolveFixture("qc-pass-crate.json");
        assertEquals(Files.readString(resolved), crate.metadataJson(),
                "golden fixture must be regenerated by the real generator");
        assertCrateValid(crate);
    }

    @Test
    void qcFailGoldenFixtureMatchesGeneratedOutput() throws Exception {
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("fail",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "fail", 2),
                        new OntologySnapshot.QcEvidence.StageEvidence("profile", "pass", 0)),
                2, 0, 2, "sha256:" + "b".repeat(64), "rdf-fp", "policy-sha", "HermiT", false);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(qc),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path resolved = resolveFixture("qc-fail-crate.json");
        assertEquals(Files.readString(resolved), crate.metadataJson(),
                "golden fixture must be regenerated by the real generator");
        // A failing QC gate is still a well-formed crate: the evidence is recorded.
        assertCrateValid(crate);
        JsonNode ontology = entity(ContractJson.mapper().readTree(crate.metadataJson()), ONT);
        assertEquals("fail", ontology.get(RoCrateOntologyExtension.QC_GATE).asText());
        assertEquals(2, ontology.get(RoCrateOntologyExtension.QC_FINDING_COUNT).intValue());
    }

    @Test
    void versionInfoUsesFullOwlIri() throws Exception {
        OntologySnapshot versioned = new OntologySnapshot(ONT, VER, false, 42, 30,
                Map.of("Class", 3, "ObjectProperty", 1), 4, 2,
                List.of("https://example.org/ont/imported"),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true),
                        new ImportedOntologyRow("https://example.org/ont/imported", null, null,
                                "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.OWL_VERSION_INFO,
                        "1.0.0", null, null)),
                null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(versioned,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        JsonNode ontology = entity(ContractJson.mapper().readTree(crate.metadataJson()), ONT);
        assertEquals("1.0.0", ontology.get(CrateMetadataMapping.OWL_VERSION_INFO).asText());
        assertFalse(ontology.has("versionInfo"),
                "bare versionInfo is undefined in the RO-Crate @context");
        assertCrateValid(crate);
    }

    @Test
    void previewLinksAttachedFiles() throws Exception {
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot(null),
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(),
                List.of(new ProjectCrateGenerator.AttachedFile("reports/qc.json",
                                "application/json", "sha256:" + "c".repeat(64), 128),
                        new ProjectCrateGenerator.AttachedFile("reports/diff.json",
                                "application/json", null, 64)));
        assertTrue(crate.previewHtml().contains("href=\"reports/qc.json\""),
                "preview must link attached reports/qc.json");
        assertTrue(crate.previewHtml().contains("href=\"reports/diff.json\""),
                "preview must link attached reports/diff.json");
    }

    private static Path resolveFixture(String name) {
        Path fixture = Path.of("src", "test", "resources", "fixtures", "crate", name);
        Path resolved = Files.exists(fixture) ? fixture : Path.of("core").resolve(fixture);
        assertTrue(Files.exists(resolved), "golden fixture missing: " + resolved);
        return resolved;
    }

    private static void assertCrateValid(ProjectCrateGenerator.GeneratedCrate crate)
            throws Exception {
        Path dir = Files.createTempDirectory("crate-golden-validate");
        try {
            Path manifest = dir.resolve("ro-crate-metadata.json");
            Files.writeString(manifest, crate.metadataJson());
            var result = RoCrateProjectProfileValidator.validate(manifest, RoCrateVersion.V1_1,
                    crate.profile());
            assertTrue(result.valid(), () -> result.issues().toString());
        } finally {
            Files.deleteIfExists(dir.resolve("ro-crate-metadata.json"));
            Files.deleteIfExists(dir);
        }
    }

    private static boolean hasPart(JsonNode root, String id) {
        JsonNode parts = root.get("hasPart");
        if (parts.isArray()) {
            for (JsonNode part : parts) {
                if (id.equals(part.path("@id").asText())) {
                    return true;
                }
            }
            return false;
        }
        return id.equals(parts.path("@id").asText());
    }

    @Test
    void driftReportsStaleCountsAndClean() throws Exception {
        OntologySnapshot current = snapshot(null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(current,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        Path dir = Files.createTempDirectory("crate-drift");
        Path manifest = dir.resolve("ro-crate-metadata.json");
        Files.writeString(manifest, crate.metadataJson());
        assertEquals("clean", CrateDrift.check(manifest, current).status());

        OntologySnapshot changed = new OntologySnapshot(ONT, VER, false, 43, 30,
                Map.of("Class", 3), 3, 2, List.of(), current.importsClosure(),
                current.annotations(), null);
        CrateDrift.DriftReport drift = CrateDrift.check(manifest, changed);
        assertEquals("drifted", drift.status());
        assertTrue(drift.differences().stream().anyMatch(d -> d.startsWith("axiomCount")));
        assertEquals("missing", CrateDrift.check(dir.resolve("absent.json"), current).status());
    }

    private static OntologySnapshot snapshot(OntologySnapshot.QcEvidence qc) {
        return new OntologySnapshot(ONT, VER, false, 42, 30, Map.of("Class", 3, "ObjectProperty", 1),
                4, 2, List.of("https://example.org/ont/imported"),
                List.of(new ImportedOntologyRow(ONT, VER, null, "root", 0, true),
                        new ImportedOntologyRow("https://example.org/ont/imported", null, null,
                                "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                                "Root Ontology", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCT_CREATOR,
                                "Ada Lovelace", null, null)),
                qc);
    }

    private static JsonNode entity(JsonNode document, String id) {
        for (JsonNode node : document.get("@graph")) {
            if (id.equals(node.path("@id").asText())) {
                return node;
            }
        }
        throw new AssertionError("entity not found: " + id);
    }
}
