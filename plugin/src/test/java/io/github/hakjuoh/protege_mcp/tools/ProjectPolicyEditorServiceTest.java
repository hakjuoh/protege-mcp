package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.LoadedPolicy;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.SaveResult;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.StarterPreview;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.ValidationReport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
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
                policyPath, ontology, iri, reasoners, "HermiT", "example-proj");
        assertTrue(general.valid(), () -> general.issues().toString());
        assertTrue(general.yaml().contains("example-proj"));

        String commented = "# Keep this header comment\n" + general.yaml();
        String patched = ProjectPolicyEditorService.applyStructuredPatch(commented, Map.of(
                "filesystem", Map.of("allow_external_paths", true),
                "network", Map.of("default", "allow", "allowed_hosts", List.of("example.org"))));
        assertTrue(patched.startsWith("# Keep this header comment\n"));
        assertTrue(patched.contains("allow_external_paths: true"));
        assertTrue(patched.contains("example.org"));

        ValidationReport invalid = ProjectPolicyEditorService.validateDraft(
                policyPath, "plugin_version: [unclosed", ontology, iri, reasoners);
        assertFalse(invalid.valid());
        assertFalse(invalid.issues().isEmpty());

        SaveResult rejected = ProjectPolicyEditorService.save(
                policyPath, "plugin_version: [unclosed", "", true, ontology, iri, reasoners);
        assertFalse(rejected.saved());
        assertFalse(rejected.conflict());
        assertFalse(Files.exists(policyPath));

        SaveResult saved = ProjectPolicyEditorService.save(
                policyPath, patched, "", true, ontology, iri, reasoners);
        assertTrue(saved.saved(), saved::message);
        assertFalse(saved.conflict());
        assertTrue(Files.exists(policyPath));
        assertFalse(Files.exists(dir.resolve("ro-crate-metadata.json")));
        assertNotEquals("", saved.reloaded().sourceHash());

        // Concurrent modification on disk triggers CAS conflict.
        Files.writeString(policyPath, general.yaml());
        SaveResult conflict = ProjectPolicyEditorService.save(
                policyPath, patched, saved.reloaded().sourceHash(), false,
                ontology, iri, reasoners);
        assertFalse(conflict.saved());
        assertTrue(conflict.conflict());
    }

    @Test
    void rejectsSymlinksOversizedDraftsConcurrentCreateAndMissingMetadataOnSave(@TempDir Path dir)
            throws Exception {
        Path proj = dir.resolve("proj");
        Files.createDirectories(proj.resolve(".protege-mcp"));
        Path ontology = Files.writeString(proj.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path policyPath = proj.resolve(".protege-mcp/project.yaml");
        String iri = "https://example.org/ont";
        List<String> reasoners = List.of("HermiT");

        // 1. Symlinked policy file is rejected in load() and save().
        Path outside = Files.writeString(dir.resolve("outside.yaml"), "plugin_version: '>=0.9.0'\n");
        Files.createSymbolicLink(policyPath, outside);
        assertThrows(IOException.class,
                () -> ProjectPolicyEditorService.load(policyPath, ontology, iri, reasoners));
        assertThrows(IOException.class,
                () -> ProjectPolicyEditorService.save(
                        policyPath, "plugin_version: '>=0.9.0'\n", "", false, ontology, iri, reasoners));
        Files.delete(policyPath);

        // 2. Symlinked .protege-mcp directory is rejected.
        Files.delete(proj.resolve(".protege-mcp"));
        Path realMetaDir = Files.createDirectories(dir.resolve("real-meta"));
        Files.createSymbolicLink(proj.resolve(".protege-mcp"), realMetaDir);
        assertThrows(IOException.class,
                () -> ProjectPolicyEditorService.load(policyPath, ontology, iri, reasoners));
        Files.delete(proj.resolve(".protege-mcp"));
        Files.createDirectories(proj.resolve(".protege-mcp"));

        // 3. Oversized draft is rejected.
        String huge = "plugin_version: '>=0.9.0'\n# " + "a".repeat((int) ProjectPolicyLoader.MAX_POLICY_BYTES + 64);
        SaveResult tooBig = ProjectPolicyEditorService.save(
                policyPath, huge, "", false, ontology, iri, reasoners);
        assertFalse(tooBig.saved());
        assertFalse(tooBig.conflict());

        // 4. save() with createMetadataIfMissing=false and missing ro-crate-metadata.json refuses
        // when the draft opts into interoperability, and does NOT write an invalid policy to disk.
        StarterPreview starter = ProjectPolicyEditorService.previewStarter(
                policyPath, ontology, iri, reasoners, "HermiT", "proj-1");
        String interopDraft = starter.yaml() + "\ninteroperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  root_artifact: ontology.ttl\n"
                + "  metadata:\n"
                + "    path: ro-crate-metadata.json\n"
                + "    format: ro-crate-1.1\n";
        SaveResult missingMeta = ProjectPolicyEditorService.save(
                policyPath, interopDraft, "", false, ontology, iri, reasoners);
        assertFalse(missingMeta.saved());
        assertFalse(Files.exists(policyPath));

        // 5. Concurrent creation race (expectedSourceHash == "" while file already exists) conflicts
        // without overwriting.
        Files.writeString(policyPath, "existing: true\n");
        SaveResult createRace = ProjectPolicyEditorService.save(
                policyPath, starter.yaml(), "", true, ontology, iri, reasoners);
        assertFalse(createRace.saved());
        assertTrue(createRace.conflict());
        assertEquals("existing: true\n", Files.readString(policyPath));
    }

    @Test
    void quotedHashAndLoneQuoteInProjectIdDoNotThrow(@TempDir Path dir) throws Exception {
        Path proj = dir.resolve("proj");
        Files.createDirectories(proj.resolve(".protege-mcp"));
        Path ontology = Files.writeString(proj.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path policyPath = proj.resolve(".protege-mcp/project.yaml");
        String iri = "https://example.org/ont";
        List<String> reasoners = List.of("HermiT");

        StarterPreview starter = ProjectPolicyEditorService.previewStarter(
                policyPath, ontology, iri, reasoners, "HermiT", "proj-1");
        String withHashId = starter.yaml().replace("project_id: proj-1", "project_id: \"my#proj\"");
        SaveResult savedHash = ProjectPolicyEditorService.save(
                policyPath, withHashId, "", true, ontology, iri, reasoners);
        assertTrue(savedHash.saved(), savedHash::message);
        assertEquals("my#proj", savedHash.reloaded().policy().effective().get("project_id"));

        // Lone quote in draft project_id must not throw StringIndexOutOfBoundsException.
        SaveResult loneQuote = ProjectPolicyEditorService.save(
                policyPath, "project_id: \"\n", savedHash.reloaded().sourceHash(),
                true, ontology, iri, reasoners);
        assertFalse(loneQuote.saved());
    }
}
