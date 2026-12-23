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
