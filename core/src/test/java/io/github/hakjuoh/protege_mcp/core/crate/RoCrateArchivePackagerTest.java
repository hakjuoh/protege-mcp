package io.github.hakjuoh.protege_mcp.core.crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologyAnnotation;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectInteroperability;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

class RoCrateArchivePackagerTest {

    private static final String ONT = "https://example.org/ont/pack";

    @Test
    void packagesStandardZipAndBagItZipWithAttachedNonOntologyFiles(@TempDir Path temp)
            throws Exception {
        Path ontFile = temp.resolve("ontology.ttl");
        Files.writeString(ontFile, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<" + ONT + "> a owl:Ontology .\n");
        Path readme = temp.resolve("README.md");
        Files.writeString(readme, "# Example Ontology\n");
        Path shapesDir = temp.resolve("quality");
        Files.createDirectories(shapesDir);
        Path shacl = shapesDir.resolve("shapes.ttl");
        Files.writeString(shacl, "@prefix sh: <http://www.w3.org/ns/shacl#> .\n");

        Path policyDir = temp.resolve(".protege-mcp");
        Files.createDirectories(policyDir);
        Path policyFile = policyDir.resolve("project.yaml");
        Files.writeString(policyFile, """
                plugin_version: '>=0.9.0'
                project_id: pack-project
                root_ontology: https://example.org/ont/pack
                project_root: .
                reasoning:
                  reasoner: HermiT
                interoperability:
                  profile: %s
                  ro_crate: true
                  root_artifact: ontology.ttl
                  attached_files:
                    - README.md
                  metadata:
                    path: ro-crate-metadata.json
                    format: ro-crate-1.2
                    license: https://spdx.org/licenses/MIT
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                """.formatted(ProjectInteroperability.PROFILE_IRI));

        ProjectPolicy policy = ProjectPolicyLoader.loadForCrateBootstrap(
                policyFile, null, null, null, true);
        assertTrue(policy.valid(), () -> policy.issues().toString());

        OntologySnapshot snapshot = new OntologySnapshot(ONT, ONT + "/1.0.0", false, 2, 0,
                Map.of(), 0, 1, List.of(),
                List.of(new ImportedOntologyRow(ONT, ONT + "/1.0.0", null, "root", 0, true)),
                List.of(OntologyAnnotation.literal(CrateMetadataMapping.DCT_TITLE,
                                "Pack Ontology", "en", null),
                        OntologyAnnotation.literal(CrateMetadataMapping.DCT_DESCRIPTION,
                                "Ontology with attached non-ontology files.", "en", null)),
                null);

        ProjectCrateService.GenerationOptions opts = new ProjectCrateService.GenerationOptions(
                ProjectCrateGenerator.DescriptionOverrides.none(),
                List.of("quality/shapes.ttl"),
                CrateMetadataMapping.PolicyFallback.fromMetadataMap(Map.of(
                        "keywords", List.of("packaging", "ro-crate"))));
        ProjectCrateService.Generation gen = ProjectCrateService.generateWithOptions(
                snapshot, policy, null, null, null, "2026-12-25",
                null, Map.of(), List.of(), opts);
        assertTrue(gen.validation().valid(), () -> gen.validation().issues().toString());

        // Attached files appear in crate metadata with digests and media types.
        List<String> attachedPaths = gen.crate().attachedFiles().stream()
                .map(ProjectCrateGenerator.AttachedFile::path).toList();
        assertTrue(attachedPaths.contains("ontology.ttl"));
        assertTrue(attachedPaths.contains("README.md"));
        assertTrue(attachedPaths.contains("quality/shapes.ttl"));
        assertTrue(gen.crate().previewHtml().contains("README.md"));
        assertTrue(gen.crate().previewHtml().contains("quality/shapes.ttl"));

        // Standard RO-Crate ZIP
        Path zipTarget = RoCrateArchivePackager.resolveArchivePath(temp, "dist/crate.zip");
        RoCrateArchivePackager.ArchiveResult zipResult = RoCrateArchivePackager.writeArchive(
                gen, temp, zipTarget, RoCrateArchivePackager.FORMAT_ZIP);
        assertEquals(RoCrateArchivePackager.FORMAT_ZIP, zipResult.format());
        assertTrue(zipResult.bytes() > 0);
        assertTrue(zipResult.sha256().matches("[0-9a-f]{64}"));
        assertEquals(List.of("README.md", "ontology.ttl", "quality/shapes.ttl",
                "ro-crate-metadata.json", "ro-crate-preview.html"), zipResult.entries());

        // Deterministic rebuild produces byte-identical archive
        Path zipTarget2 = RoCrateArchivePackager.resolveArchivePath(temp, "dist/crate-2.zip");
        RoCrateArchivePackager.ArchiveResult zipResult2 = RoCrateArchivePackager.writeArchive(
                gen, temp, zipTarget2, RoCrateArchivePackager.FORMAT_ZIP);
        assertEquals(zipResult.sha256(), zipResult2.sha256());

        // BagIt RO-Crate ZIP (RFC 8493)
        Path bagTarget = RoCrateArchivePackager.resolveArchivePath(temp, "dist/crate-bagit.zip");
        RoCrateArchivePackager.ArchiveResult bagResult = RoCrateArchivePackager.writeArchive(
                gen, temp, bagTarget, RoCrateArchivePackager.FORMAT_BAGIT_ZIP);
        assertEquals(RoCrateArchivePackager.FORMAT_BAGIT_ZIP, bagResult.format());
        try (ZipFile zf = new ZipFile(bagTarget.toFile())) {
            Map<String, String> texts = new LinkedHashMap<>();
            for (String name : List.of("bagit.txt", "bag-info.txt",
                    "manifest-sha256.txt", "tagmanifest-sha256.txt")) {
                ZipEntry e = zf.getEntry(name);
                assertTrue(e != null, "missing BagIt entry: " + name);
                texts.put(name, new String(zf.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
            }
            assertTrue(texts.get("bagit.txt").contains("BagIt-Version: 1.0"));
            assertTrue(texts.get("bag-info.txt").contains("Payload-Oxum:"));
            assertTrue(texts.get("manifest-sha256.txt").contains("data/ro-crate-metadata.json"));
            assertTrue(texts.get("manifest-sha256.txt").contains("data/README.md"));
            assertTrue(texts.get("manifest-sha256.txt").contains("data/quality/shapes.ttl"));
            assertTrue(texts.get("tagmanifest-sha256.txt").contains("manifest-sha256.txt"));
            assertFalse(zf.getEntry("data/ro-crate-preview.html") == null);
        }
    }

    @Test
    void rejectsEscapingArchivePathAndInvalidFormat(@TempDir Path temp) {
        assertThrows(IOException.class,
                () -> RoCrateArchivePackager.resolveArchivePath(temp, "../escape.zip"));
        assertThrows(IOException.class,
                () -> RoCrateArchivePackager.resolveArchivePath(temp, "/tmp/abs.zip"));
        assertThrows(IllegalArgumentException.class,
                () -> RoCrateArchivePackager.normalizeFormat("tar.gz"));
    }
}
