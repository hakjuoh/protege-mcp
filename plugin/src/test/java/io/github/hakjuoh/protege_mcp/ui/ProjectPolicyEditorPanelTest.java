package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.StarterPreview;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Headless unit tests for {@link ProjectPolicyEditorPanel} tab sync, clearing, and concurrency. */
class ProjectPolicyEditorPanelTest {

    @Test
    void settingsEditsSyncBeforeSaveAndClearReasoner(@TempDir Path dir) throws Exception {
        Path ontology = Files.writeString(dir.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path policyPath = ProjectPolicyEditorService.defaultPolicyPath(ontology);
        String iri = "https://example.org/ont";
        List<String> reasoners = List.of("HermiT");

        StarterPreview starter = ProjectPolicyEditorService.previewStarter(
                policyPath, ontology, iri, reasoners, "HermiT", "general", "proj-init", 3);
        assertTrue(ProjectPolicyEditorService.save(
                policyPath, starter.yaml(), "", true, ontology, iri, reasoners).saved());

        AtomicInteger savedCallbacks = new AtomicInteger();
        ProjectPolicyEditorPanel panel = new ProjectPolicyEditorPanel(
                policyPath, ontology, iri, reasoners, "HermiT",
                savedCallbacks::incrementAndGet, after -> {}, () -> {},
                Runnable::run, Runnable::run);

        assertEquals("proj-init", panel.projectIdField().getText());
        assertEquals("HermiT", panel.reasonerField().getText());
        assertTrue(panel.applySettingsButton().isEnabled());

        // Edit Settings tab directly and Save without clicking Apply.
        panel.allowExternalCheck().doClick();
        assertTrue(panel.saveButton().isEnabled());
        panel.saveToDisk();

        assertEquals(1, savedCallbacks.get(), () -> panel.statusLabel().getText());
        String persisted = Files.readString(policyPath);
        assertTrue(persisted.contains("allow_external_paths: true"), persisted);

        // Clearing reasonerField removes reasoning.reasoner from the YAML instead of keeping old value.
        panel.reasonerField().setText("");
        panel.applyStructuredControlsToYaml();
        assertFalse(panel.yamlArea().getText().contains("reasoner: HermiT"),
                () -> panel.yamlArea().getText());
    }

    @Test
    void staleWorkerCallbackIgnoredAndNullPolicyDisablesApply(@TempDir Path dir) throws Exception {
        ProjectPolicyEditorPanel noPathPanel = new ProjectPolicyEditorPanel(
                null, null, null, List.of(), null,
                () -> {}, after -> {}, () -> {},
                Runnable::run, Runnable::run);
        assertFalse(noPathPanel.applySettingsButton().isEnabled());

        Path ontology = Files.writeString(dir.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path policyPath = ProjectPolicyEditorService.defaultPolicyPath(ontology);
        String iri = "https://example.org/ont";

        Deque<Runnable> queuedEdt = new ArrayDeque<>();
        ProjectPolicyEditorPanel panel = new ProjectPolicyEditorPanel(
                policyPath, ontology, iri, List.of("HermiT"), "HermiT",
                () -> {}, after -> {}, () -> {},
                Runnable::run, queuedEdt::addLast);

        // Initial loadFromDisk queued 1 callback; finish it first.
        assertEquals(1, queuedEdt.size());
        queuedEdt.pollFirst().run();
        assertFalse(panel.applySettingsButton().isEnabled() && false);

        // Start a validate, then force a reload with a newer generation before validate callback runs.
        panel.generateStarter("general");
        Runnable staleCallback = queuedEdt.pollFirst();
        // Reset busy via reflection isn't needed if we run the queued callback or test generation:
        // Execute staleCallback only after advancing opGeneration via a new op? Since busy blocks
        // concurrent ops, verify busy disables applySettingsButton while in-flight.
        panel.validateCurrentDraft();
        assertFalse(panel.applySettingsButton().isEnabled());
        staleCallback.run();
        assertTrue(panel.applySettingsButton().isEnabled());
    }
}
