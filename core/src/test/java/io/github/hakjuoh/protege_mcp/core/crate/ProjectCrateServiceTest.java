package io.github.hakjuoh.protege_mcp.core.crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologyAnnotation;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateProjectProfileValidator;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/** Generate -> validate -> write round trip through the shared service (catches B1/B2). */
class ProjectCrateServiceTest {

    @Test
    void generateValidateWriteRoundTrip(@TempDir Path temp) throws Exception {
        OntologySnapshot snapshot = new OntologySnapshot(
                "https://example.org/ont/root", "https://example.org/ont/root/1.0.0", false,
                42, 30, Map.of("Class", 3), 3, 1,
                List.of("https://example.org/ont/imported"),
                List.of(new ImportedOntologyRow("https://example.org/ont/root",
                                "https://example.org/ont/root/1.0.0", null, "root", 0, true),
                        new ImportedOntologyRow("https://example.org/ont/imported", null, null,
                                "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Root Ontology", "en", null)),
                null);
        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", null, "2026-12-23", null, null, null,
                List.of(), null, null, RoCrateVersion.V1_1);
        ProjectCrateGenerator.GeneratedCrate generated = ProjectCrateGenerator.generate(
                snapshot, options, CrateMetadataMapping.PolicyFallback.none(), List.of());

        // Self-validation through the service (uses the canonical metadata filename).
        var validation = ProjectCrateService.validate(generated);
        assertTrue(validation.valid(), () -> validation.issues().toString());

        // Root artifact must carry a default media type derived from the extension.
        boolean hasFormat = generated.metadataJson().contains("\"encodingFormat\" : \"text/turtle\"");
        assertTrue(hasFormat, "root artifact must default encodingFormat from extension");

        // Write persists both files under the temp root.
        Path target = temp.resolve("ro-crate-metadata.json");
        var generation = new ProjectCrateService.Generation(generated, validation,
                new CrateDrift.DriftReport("missing", null, generated.snapshotHash(), List.of()),
                true);
        List<Path> written = ProjectCrateService.write(generation, target);
        assertEquals(2, written.size());
        assertTrue(Files.isRegularFile(target));
        assertTrue(Files.isRegularFile(temp.resolve(ProjectCrateGenerator.PREVIEW_FILE)));

        // The written crate validates standalone.
        var revalidated = RoCrateProjectProfileValidator.validate(target, RoCrateVersion.V1_1,
                generated.profile());
        assertTrue(revalidated.valid(), () -> revalidated.issues().toString());
        assertEquals("clean", CrateDrift.check(target, snapshot).status());
    }

    @Test
    void licenseLessGenerationSurfacesWarning(@TempDir Path temp) throws Exception {
        OntologySnapshot snapshot = new OntologySnapshot("https://example.org/ont/root",
                "https://example.org/ont/root/1.0.0", false, 42, 30,
                Map.of("Class", 3), 4, 2, List.of(),
                List.of(new ImportedOntologyRow("https://example.org/ont/root",
                        "https://example.org/ont/root/1.0.0", null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Root Ontology", "en", null)),
                null);
        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", null, "2026-12-23", null, null, null,
                List.of(), null, null, RoCrateVersion.V1_1);
        ProjectCrateGenerator.GeneratedCrate generated = ProjectCrateGenerator.generate(
                snapshot, options, CrateMetadataMapping.PolicyFallback.none(), List.of());
        var generation = new ProjectCrateService.Generation(generated,
                ProjectCrateService.validate(generated),
                new CrateDrift.DriftReport("missing", null, generated.snapshotHash(), List.of()),
                true);
        assertEquals(null, generation.toMap().get("advisory"),
                "generation must not emit redundant advisory alongside structured warnings");
        assertTrue(generation.toMap().get("valid").equals(true),
                "warning must not gate validation");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> warnings = (List<Map<String, Object>>)
                generation.toMap().get("warnings");
        assertNotNull(warnings, "license-less generation must carry structured warnings");
        assertEquals(1, warnings.size());
        assertEquals("license_missing", warnings.get(0).get("code"));
        assertEquals("warning", warnings.get(0).get("severity"));
        assertTrue(String.valueOf(warnings.get(0).get("message")).contains("REQUIRED"),
                "warning must explain the external-validator requirement");
    }

    @Test
    void licensedGenerationEmitsNoLicenseWarning(@TempDir Path temp) throws Exception {
        OntologySnapshot licensed = new OntologySnapshot("https://example.org/ont/root",
                "https://example.org/ont/root/1.0.0", false, 42, 30,
                Map.of("Class", 3), 4, 2, List.of(),
                List.of(new ImportedOntologyRow("https://example.org/ont/root",
                        "https://example.org/ont/root/1.0.0", null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                                "Root Ontology", "en", null),
                        OntologyAnnotation.iri(CrateMetadataMapping.DCT_LICENSE,
                                "https://www.apache.org/licenses/LICENSE-2.0")),
                null);
        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                "root-project", "ontology.ttl", null, "2026-12-23", null, null, null,
                List.of(), null, null, RoCrateVersion.V1_1);
        ProjectCrateGenerator.GeneratedCrate generated = ProjectCrateGenerator.generate(
                licensed, options, CrateMetadataMapping.PolicyFallback.none(), List.of());
        var generation = new ProjectCrateService.Generation(generated,
                ProjectCrateService.validate(generated),
                new CrateDrift.DriftReport("missing", null, generated.snapshotHash(), List.of()),
                true);
        assertEquals(null, generation.toMap().get("advisory"));
        assertEquals(null, generation.toMap().get("warnings"),
                "licensed generation must not surface license warnings");
        assertTrue(generation.toMap().get("valid").equals(true));
    }

    @Test
    void generateThreadsRuntimeVersionIntoToolEntity(@TempDir Path temp) throws Exception {
        Files.writeString(temp.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n");
        Path policyPath = writePolicy(temp, "ontology.ttl");
        io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy =
                io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(policyPath,
                        temp.resolve("ontology.ttl"));
        assertTrue(policy.loaded(), () -> policy.issues().toString());
        var generation = ProjectCrateService.generate(snapshot(), policy, null,
                "ontology.ttl", null, "2026-12-23", null, Map.of());
        assertTrue(generation.validation().valid(),
                () -> generation.validation().issues().toString());
        String runtime = io.github.hakjuoh.protege_mcp.policy.PolicyVersionRange.runtimeVersion();
        String json = generation.crate().metadataJson();
        if (runtime != null && !runtime.isBlank() && !"0.0.0".equals(runtime)) {
            assertTrue(json.contains("\"version\" : \"" + runtime + "\""),
                    "tool entity must carry the runtime version: " + runtime);
        }
    }

    @Test
    void snapshotGenerateStoresRootDigestSoRecheckAfterWriteIsClean(@TempDir Path temp)
            throws Exception {
        Path src = Files.createDirectories(temp.resolve("src"));
        byte[] artifact = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(src.resolve("ontology.ttl"), artifact);
        Path policyPath = writePolicy(temp, "src/ontology.ttl");
        io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy =
                io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(policyPath,
                        src.resolve("ontology.ttl"));
        assertTrue(policy.loaded(), () -> policy.issues().toString());
        OntologySnapshot snapshot = snapshot();

        var generation = ProjectCrateService.generate(snapshot, policy, null,
                "src/ontology.ttl", null, "2026-12-23", null, Map.of());
        assertTrue(generation.validation().valid(),
                () -> generation.validation().issues().toString());
        String json = generation.crate().metadataJson();
        assertTrue(json.contains("\"contentSize\" : \"" + artifact.length + "\""), json);
        assertTrue(json.contains("\"wfrun:sha256\""), json);

        Path target = temp.resolve("ro-crate-metadata.json");
        ProjectCrateService.write(generation, target);
        // A re-check with the artifact bytes must report clean, not "digest stored=(missing)".
        assertEquals("clean", CrateDrift.check(target, snapshot,
                Map.of("src/ontology.ttl", artifact)).status());
    }

    @Test
    void callerBytesForNonRootFilesSurviveDiskReadOfRootArtifact(@TempDir Path temp)
            throws Exception {
        Path src = Files.createDirectories(temp.resolve("src"));
        byte[] artifact = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(src.resolve("ontology.ttl"), artifact);
        Path policyPath = writePolicy(temp, "src/ontology.ttl");
        io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy =
                io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(policyPath,
                        src.resolve("ontology.ttl"));
        assertTrue(policy.loaded(), () -> policy.issues().toString());
        OntologySnapshot snapshot = snapshot();
        // Stored crate carries an attached File entity whose digest does not match
        // the caller-supplied bytes, so drift flags it only when the caller entry
        // reaches the drift check alongside the disk-read root artifact.
        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                "nested-root", "src/ontology.ttl", null, "2026-12-23", null, null, null,
                List.of(), null, null, RoCrateVersion.V1_1, (long) artifact.length,
                ProjectCrateGenerator.sha256(new String(artifact,
                        java.nio.charset.StandardCharsets.UTF_8)));
        ProjectCrateGenerator.GeneratedCrate generated = ProjectCrateGenerator.generate(
                snapshot, options, CrateMetadataMapping.PolicyFallback.none(),
                List.of(new ProjectCrateGenerator.AttachedFile("reports/qc.json",
                        "application/json", "sha256:" + "d".repeat(64), 12)));
        ProjectCrateService.write(new ProjectCrateService.Generation(generated,
                ProjectCrateService.validate(generated),
                new CrateDrift.DriftReport("missing", null, generated.snapshotHash(), List.of()),
                true), temp.resolve("ro-crate-metadata.json"));

        byte[] reportBytes = "report-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var generation = ProjectCrateService.generate(snapshot, policy, null,
                "src/ontology.ttl", null, "2026-12-23", null,
                Map.of("reports/qc.json", reportBytes));
        assertTrue(generation.drift().differences().stream()
                        .anyMatch(d -> d.startsWith("digest stored=") && d.endsWith("reports/qc.json")),
                "caller bytes for non-root files must survive the root-artifact disk read: "
                        + generation.drift().differences());
    }

    @Test
    void policyFallbackCopiesObjectAndArrayLicenseAndCreator(@TempDir Path temp)
            throws Exception {
        Files.writeString(temp.resolve("ontology.ttl"), "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n");
        Path policyPath = temp.resolve("project.yaml");
        Files.writeString(policyPath, "plugin_version: '>=0.9.0'\n"
                + "project_id: fallback-shapes\n"
                + "root_ontology: https://example.org/ont/root\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  ro_crate: true\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: ontology.ttl\n"
                + "  metadata:\n"
                + "    path: ro-crate-metadata.json\n"
                + "    format: ro-crate-1.1\n"
                + "    license: { '@id': 'https://example.org/license' }\n"
                + "    creator:\n"
                + "      - Plain Creator\n"
                + "      - { '@id': 'https://example.org/agent', name: Agent Name, '@type': Organization }\n"
                + "  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}\n"
                + "validation:\n"
                + "  required_stages: [interoperability]\n");
        io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy =
                io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(policyPath,
                        temp.resolve("ontology.ttl"));
        assertTrue(policy.loaded(), () -> policy.issues().toString());
        var generation = ProjectCrateService.generate(snapshot(), policy, null,
                "ontology.ttl", null, "2026-12-23", null, Map.of());
        String json = generation.crate().metadataJson();
        assertTrue(json.contains("https://example.org/license"), json);
        assertTrue(json.contains("Plain Creator"), json);
        assertTrue(json.contains("https://example.org/agent"), json);
        assertTrue(json.contains("Agent Name"), json);
    }

    @Test
    void boundOntologiesBecomeExtraEntities(@TempDir Path temp) throws Exception {
        Files.writeString(temp.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont/root> a owl:Ontology .\n");
        Files.writeString(temp.resolve("module.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont/module> a owl:Ontology .\n");
        Path policyPath = temp.resolve("project.yaml");
        Files.writeString(policyPath, "plugin_version: '>=0.9.0'\n"
                + "project_id: multi-ontology\n"
                + "root_ontology: https://example.org/ont/root\n"
                + "workspace:\n"
                + "  files: [ontology.ttl, module.ttl]\n"
                + "  ontologies:\n"
                + "    - iri: https://example.org/ont/root\n"
                + "      documents: [ontology.ttl]\n"
                + "    - iri: https://example.org/ont/module\n"
                + "      documents: [module.ttl]\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  ro_crate: true\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: ontology.ttl\n"
                + "  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.1}\n"
                + "  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}\n"
                + "validation:\n"
                + "  required_stages: [interoperability]\n");
        io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy =
                io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader
                        .loadForCrateBootstrap(policyPath, temp.resolve("ontology.ttl"),
                                null, null, true);
        assertTrue(policy.loaded(), () -> policy.issues().toString());

        var generation = ProjectCrateService.generate(snapshot(), policy, null,
                "ontology.ttl", null, "2026-12-23", null, Map.of());
        assertTrue(generation.validation().valid(),
                () -> generation.validation().issues().toString());
        String json = generation.crate().metadataJson();
        assertTrue(json.contains("\"@id\" : \"https://example.org/ont/module\""), json);
        assertTrue(json.contains("https://example.org/ont/module"), json);

        Path target = temp.resolve("ro-crate-metadata.json");
        ProjectCrateService.write(generation, target);
        var cleanRecheck = ProjectCrateService.generate(snapshot(), policy, null,
                "ontology.ttl", null, "2026-12-23", null, Map.of());
        assertEquals("clean", cleanRecheck.drift().status(),
                () -> cleanRecheck.drift().differences().toString());

        Files.writeString(temp.resolve("module.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont/module> a owl:Ontology .\n"
                        + "<https://example.org/ont/module#NewClass> a owl:Class .\n");
        var driftedRecheck = ProjectCrateService.generate(snapshot(), policy, null,
                "ontology.ttl", null, "2026-12-23", null, Map.of());
        assertEquals("drifted", driftedRecheck.drift().status(),
                "editing a bound extra ontology must report drift");
        assertTrue(driftedRecheck.drift().differences().stream()
                        .anyMatch(d -> d.contains("https://example.org/ont/module")),
                () -> driftedRecheck.drift().differences().toString());
    }

    @Test
    void missingBoundDocumentFailsGeneration(@TempDir Path temp) throws Exception {
        Files.writeString(temp.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont/root> a owl:Ontology .\n");
        Path policyPath = temp.resolve("project.yaml");
        Files.writeString(policyPath, "plugin_version: '>=0.9.0'\n"
                + "project_id: multi-ontology-missing\n"
                + "root_ontology: https://example.org/ont/root\n"
                + "workspace:\n"
                + "  files: [ontology.ttl, absent-module.ttl]\n"
                + "  ontologies:\n"
                + "    - iri: https://example.org/ont/module\n"
                + "      documents: [absent-module.ttl]\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  ro_crate: true\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: ontology.ttl\n"
                + "  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.1}\n"
                + "  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}\n"
                + "validation:\n"
                + "  required_stages: [interoperability]\n");
        io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy =
                io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader
                        .loadForCrateBootstrap(policyPath, temp.resolve("ontology.ttl"),
                                null, null, true);
        assertTrue(policy.loaded(), () -> policy.issues().toString());
        java.io.IOException failure = org.junit.jupiter.api.Assertions.assertThrows(
                java.io.IOException.class,
                () -> ProjectCrateService.generate(snapshot(), policy, null,
                        "ontology.ttl", null, "2026-12-23", null, Map.of()));
        assertTrue(failure.getMessage().contains("absent-module.ttl"), failure.getMessage());
    }

    private static Path writePolicy(Path temp, String rootArtifact) throws Exception {
        Path policy = temp.resolve("project.yaml");
        Files.writeString(policy, "plugin_version: '>=0.9.0'\n"
                + "project_id: nested-root\n"
                + "root_ontology: https://example.org/ont/root\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  ro_crate: true\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: " + rootArtifact + "\n"
                + "  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.1}\n"
                + "  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}\n"
                + "validation:\n"
                + "  required_stages: [interoperability]\n");
        return policy;
    }

    @Test
    void writeRefusesSymlinkMetadataTarget(@TempDir Path temp) throws Exception {
        Path outside = temp.resolve("outside.json");
        Files.writeString(outside, "sentinel");
        Path target = temp.resolve("ro-crate-metadata.json");
        Files.createSymbolicLink(target, outside);
        var generation = validGeneration();
        try {
            ProjectCrateService.write(generation, target);
            org.junit.jupiter.api.Assertions.fail("expected IOException for symlink target");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("symlink"),
                    () -> expected.getMessage());
        }
        assertEquals("sentinel", Files.readString(outside));
    }

    @Test
    void writeRefusesSymlinkPreviewTarget(@TempDir Path temp) throws Exception {
        Path outside = temp.resolve("outside.html");
        Files.writeString(outside, "sentinel");
        Path target = temp.resolve("ro-crate-metadata.json");
        Files.createSymbolicLink(temp.resolve("ro-crate-preview.html"), outside);
        var generation = validGeneration();
        try {
            ProjectCrateService.write(generation, target);
            org.junit.jupiter.api.Assertions.fail("expected IOException for symlink preview");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("symlink"),
                    () -> expected.getMessage());
        }
        assertTrue(Files.notExists(target), "metadata must not be written when preview is a symlink");
        assertEquals("sentinel", Files.readString(outside));
    }

    @Test
    void writeLeavesNoTempFilesBehind(@TempDir Path temp) throws Exception {
        Path target = temp.resolve("ro-crate-metadata.json");
        ProjectCrateService.write(validGeneration(), target);
        assertTrue(Files.isRegularFile(target));
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-preview.html")));
        try (var entries = Files.list(temp)) {
            assertTrue(entries.noneMatch(p -> p.getFileName().toString().contains(".tmp")),
                    "no staging temp files remain after a successful write");
        }
    }

    @Test
    void midWriteFailureRestoresPreviousCratePairAndLeavesNoTempFiles(@TempDir Path temp)
            throws Exception {
        Path target = temp.resolve("ro-crate-metadata.json");
        Path preview = temp.resolve("ro-crate-preview.html");
        Files.writeString(target, "{\"previous\":\"metadata\"}");
        Files.writeString(preview, "<html>previous-preview</html>");

        java.util.concurrent.atomic.AtomicInteger moves = new java.util.concurrent.atomic.AtomicInteger();
        java.io.IOException thrown = org.junit.jupiter.api.Assertions.assertThrows(
                java.io.IOException.class,
                () -> ProjectCrateService.write(validGeneration(), target, (src, dst) -> {
                    if (moves.incrementAndGet() == 2) {
                        throw new java.io.IOException("simulated preview move failure");
                    }
                    Files.move(src, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }));
        assertTrue(thrown.getMessage().contains("simulated preview move failure"));
        assertEquals("{\"previous\":\"metadata\"}", Files.readString(target),
                "previous metadata must be restored on mid-write failure");
        assertEquals("<html>previous-preview</html>", Files.readString(preview),
                "previous preview must stay untouched on mid-write failure");
        try (var entries = Files.list(temp)) {
            assertTrue(entries.noneMatch(p -> p.getFileName().toString().contains(".tmp")),
                    "no staging or backup temp files may remain after failure");
        }
    }

    private static ProjectCrateService.Generation validGeneration() throws Exception {
        ProjectCrateGenerator.GeneratedCrate generated = ProjectCrateGenerator.generate(snapshot(),
                new ProjectCrateGenerator.Options("root-project", "ontology.ttl", null,
                        "2026-12-23", null, null, null, List.of(), null, null, RoCrateVersion.V1_1),
                CrateMetadataMapping.PolicyFallback.none(), List.of());
        var validation = ProjectCrateService.validate(generated);
        assertTrue(validation.valid(), () -> validation.issues().toString());
        return new ProjectCrateService.Generation(generated, validation,
                new CrateDrift.DriftReport("missing", null, generated.snapshotHash(), List.of()),
                true);
    }

    private static OntologySnapshot snapshot() {
        return new OntologySnapshot("https://example.org/ont/root",
                "https://example.org/ont/root/1.0.0", false, 42, 30, Map.of("Class", 3), 3, 1,
                List.of("https://example.org/ont/imported"),
                List.of(new ImportedOntologyRow("https://example.org/ont/root",
                                "https://example.org/ont/root/1.0.0", null, "root", 0, true),
                        new ImportedOntologyRow("https://example.org/ont/imported", null, null,
                                "direct", 1, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                        "Root Ontology", "en", null)),
                null);
    }
}
