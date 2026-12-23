package io.github.hakjuoh.protege_mcp.core.crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
