package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.LoadedPolicy;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.SaveResult;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.StarterPreview;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.ValidationReport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Headless tests for {@link ProjectPolicyEditorService}. */
class ProjectPolicyEditorServiceTest {

    @Test
    void loadStarterValidatePatchAndCasSave(@TempDir Path dir) throws Exception {
        Path ontology = Files.writeString(dir.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path policyPath = ProjectPolicyEditorService.defaultPolicyPath(ontology);
        String iri = "https://example.org/ont";
        List<String> reasoners = List.of("HermiT");

        LoadedPolicy missing = ProjectPolicyEditorService.load(policyPath, ontology, iri, reasoners);
        assertFalse(missing.exists());
        assertEquals("", missing.sourceHash());

        StarterPreview general = ProjectPolicyEditorService.previewStarter(
                policyPath, ontology, iri, reasoners, "HermiT", "general", "example-proj", 3);
        assertTrue(general.valid(), () -> general.issues().toString());
        assertTrue(general.yaml().contains("example-proj"));

        StarterPreview obo = ProjectPolicyEditorService.previewStarter(
                policyPath, ontology, iri, reasoners, "HermiT", "obo", "obo-proj", 3);
        assertTrue(obo.valid(), () -> obo.issues().toString());

        String commented = "# Keep this header comment\n" + general.yaml();
        String patched = ProjectPolicyEditorService.applyStructuredPatch(commented, Map.of(
                "filesystem", Map.of("allow_external_paths", true),
                "network", Map.of("default", "allow", "allowed_hosts", List.of("example.org"))));
        assertTrue(patched.startsWith("# Keep this header comment\n"));
        assertTrue(patched.contains("allow_external_paths: true"));
        assertTrue(patched.contains("example.org"));

        ValidationReport invalid = ProjectPolicyEditorService.validateDraft(
                policyPath, "version: [unclosed", ontology, iri, reasoners);
        assertFalse(invalid.valid());
        assertFalse(invalid.issues().isEmpty());

        SaveResult rejected = ProjectPolicyEditorService.save(
                policyPath, "version: [unclosed", "", true, ontology, iri, reasoners);
        assertFalse(rejected.saved());
        assertFalse(rejected.conflict());
        assertFalse(Files.exists(policyPath));

        SaveResult saved = ProjectPolicyEditorService.save(
                policyPath, patched, "", true, ontology, iri, reasoners);
        assertTrue(saved.saved(), saved::message);
        assertFalse(saved.conflict());
        assertTrue(Files.exists(policyPath));
        assertTrue(Files.exists(dir.resolve("ro-crate-metadata.json")));
        assertNotEquals("", saved.reloaded().sourceHash());

        // Concurrent modification on disk triggers CAS conflict.
        Files.writeString(policyPath, general.yaml());
        SaveResult conflict = ProjectPolicyEditorService.save(
                policyPath, patched, saved.reloaded().sourceHash(), false,
                ontology, iri, reasoners);
        assertFalse(conflict.saved());
        assertTrue(conflict.conflict());
    }
}
