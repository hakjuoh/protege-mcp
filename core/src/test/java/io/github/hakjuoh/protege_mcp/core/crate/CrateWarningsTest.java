package io.github.hakjuoh.protege_mcp.core.crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologyAnnotation;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

class CrateWarningsTest {

    private static ProjectCrateGenerator.GeneratedCrate generate(List<OntologyAnnotation> annotations) {
        OntologySnapshot snapshot = new OntologySnapshot("https://example.org/ont/root",
                "https://example.org/ont/root/1.0.0", false, 42, 30, Map.of("Class", 3), 4, 2,
                List.of(),
                List.of(new ImportedOntologyRow("https://example.org/ont/root",
                        "https://example.org/ont/root/1.0.0", null, "root", 0, true)),
                annotations, null);
        return ProjectCrateGenerator.generate(snapshot,
                ProjectCrateGenerator.Options.project("root-project", "ontology.ttl", "2026-12-23"),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
    }

    @Test
    void licensedCrateYieldsNoWarnings() {
        ProjectCrateGenerator.GeneratedCrate crate = generate(List.of(
                OntologyAnnotation.iri(CrateMetadataMapping.DCT_LICENSE,
                        "https://www.apache.org/licenses/LICENSE-2.0")));
        assertTrue(CrateWarnings.forCrate(crate).isEmpty(),
                "a licensed root must not warn");
    }

    @Test
    void licenseLessCrateYieldsOneStructuredWarning() {
        List<Map<String, Object>> warnings = CrateWarnings.forCrate(generate(List.of()));
        assertEquals(1, warnings.size());
        Map<String, Object> warning = warnings.get(0);
        assertEquals("license_missing", warning.get("code"));
        assertEquals("warning", warning.get("severity"));
        String message = String.valueOf(warning.get("message"));
        assertTrue(message.contains("dcterms:license"), "message must name the ontology source");
        assertTrue(message.contains("interoperability.metadata.license"),
                "message must name the policy source");
        assertTrue(message.contains("omits"), "message must explain the crate omits the property");
        assertTrue(message.contains("REQUIRED"), "message must state external validators require it");
        String fix = String.valueOf(warning.get("fix"));
        assertTrue(fix.contains("dcterms:license") && fix.contains("interoperability.metadata.license"),
                "fix must show how to add a license");
    }

    @Test
    void policyFallbackLicenseYieldsNoWarnings() {
        OntologySnapshot snapshot = new OntologySnapshot("https://example.org/ont/root",
                "https://example.org/ont/root/1.0.0", false, 42, 30, Map.of("Class", 3), 4, 2,
                List.of(),
                List.of(new ImportedOntologyRow("https://example.org/ont/root",
                        "https://example.org/ont/root/1.0.0", null, "root", 0, true)),
                List.of(), null);
        ProjectCrateGenerator.GeneratedCrate crate = ProjectCrateGenerator.generate(snapshot,
                new ProjectCrateGenerator.Options("root-project", "ontology.ttl", null,
                        "2026-12-23", null, null, null, List.of(), null, null,
                        RoCrateVersion.V1_1),
                new CrateMetadataMapping.PolicyFallback(
                        Map.of("license", "https://www.apache.org/licenses/LICENSE-2.0")),
                List.of());
        assertTrue(CrateWarnings.forCrate(crate).isEmpty(),
                "a policy-supplied license must not warn");
    }

    @Test
    void metadataBytesFailSoftOnUnparsableInput() {
        assertTrue(CrateWarnings.forMetadataBytes(null).isEmpty());
        assertTrue(CrateWarnings.forMetadataBytes("{not json".getBytes(StandardCharsets.UTF_8))
                .isEmpty());
        assertTrue(CrateWarnings.forMetadataBytes("[]".getBytes(StandardCharsets.UTF_8)).isEmpty());
        assertTrue(CrateWarnings.forMetadataBytes(
                "{\"@graph\":[{\"@id\":\"./\"}]}".getBytes(StandardCharsets.UTF_8))
                        .size() == 1, "license-less parsed metadata must warn");
    }

    @Test
    void nullCrateYieldsNoWarnings() {
        assertTrue(CrateWarnings.forCrate(null).isEmpty());
        assertNotNull(CrateWarnings.licenseMissing());
        assertFalse(CrateWarnings.licenseMissing().isEmpty());
    }
}
