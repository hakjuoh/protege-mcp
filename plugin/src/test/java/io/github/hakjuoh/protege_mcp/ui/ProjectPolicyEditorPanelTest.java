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
                policyPath, ontology, iri, reasoners, "HermiT", "general", "proj-init");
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
        assertTrue(panel.applySettingsButton().isEnabled());

        // Op A: generateStarter("general") captures generation N.
        panel.generateStarter("general");
        assertFalse(panel.applySettingsButton().isEnabled(), "busy disables Apply while in-flight");
        Runnable callbackA = queuedEdt.pollFirst();
        callbackA.run();
        assertTrue(panel.applySettingsButton().isEnabled());

        // Op B: user edits YAML and validates, advancing opGeneration to N+1.
        String editedYaml = "# user-edited-after-op-A\n" + panel.yamlArea().getText();
        panel.yamlArea().setText(editedYaml);
        panel.validateCurrentDraft();
        Runnable callbackB = queuedEdt.pollFirst();
        callbackB.run();
        assertTrue(panel.yamlArea().getText().contains("# user-edited-after-op-A"));

        // Replaying stale callbackA (gen N != N+1) must NOT overwrite the newer YAML draft.
        callbackA.run();
        assertTrue(panel.yamlArea().getText().contains("# user-edited-after-op-A"),
                "stale generation callback must not overwrite newer YAML state");

        // Op C is in-flight (busy=true, gen N+2); replaying stale callbackA must NOT clear busy.
        panel.generateStarter("general");
        assertFalse(panel.applySettingsButton().isEnabled());
        Runnable callbackC = queuedEdt.pollFirst();
        callbackA.run();
        assertFalse(panel.applySettingsButton().isEnabled(),
                "stale callback must not clear busy for an in-flight newer generation");
        callbackC.run();
        assertTrue(panel.applySettingsButton().isEnabled());
    }

    @Test
    void selectingIofPresetUpdatesSummarySettingsAndScaffoldsInvariants(@TempDir Path dir)
            throws Exception {
        Path ontology = Files.writeString(dir.resolve("ontology.rdf"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path policyPath = ProjectPolicyEditorService.defaultPolicyPath(ontology);
        ProjectPolicyEditorPanel panel = new ProjectPolicyEditorPanel(
                policyPath, ontology, "https://example.org/ont", List.of("HermiT"), "HermiT",
                () -> {}, after -> {}, () -> {},
                Runnable::run, Runnable::run);

        // Initial load without a saved policy immediately previews the default preset YAML
        // and reports Valid (with an informational pending_metadata note, not a false Invalid error).
        assertTrue(panel.yamlArea().getText().contains("owl_profile: DL"),
                () -> panel.yamlArea().getText());
        assertFalse(panel.yamlArea().getText().contains("SOURCE CODE"),
                () -> panel.yamlArea().getText());
        assertFalse(panel.yamlArea().getText().contains("# Preset:"),
                () -> panel.yamlArea().getText());
        assertTrue(panel.statusLabel().getText().contains("(Valid)"),
                () -> panel.statusLabel().getText());
        assertFalse(panel.statusLabel().getText().contains("Invalid"),
                () -> panel.statusLabel().getText());

        int iofIdx = -1;
        for (int i = 0; i < panel.starterPresetCombo().getItemCount(); i++) {
            if (String.valueOf(panel.starterPresetCombo().getItemAt(i)).contains("IOF")) {
                iofIdx = i;
                break;
            }
        }
        assertTrue(iofIdx >= 0, "IOF preset must be present in combo box");
        panel.starterPresetCombo().setSelectedIndex(iofIdx);
        assertTrue(panel.presetSummaryArea().getLineWrap());
        assertTrue(panel.presetSummaryArea().getWrapStyleWord());
        assertTrue(panel.presetSummaryArea().getText().contains("4 .rq"),
                () -> panel.presetSummaryArea().getText());
        assertTrue(panel.scaffoldInvariantsButton().isEnabled());

        // Switching preset with no saved policy and no manual edits updates YAML Source & Settings live.
        assertTrue(panel.activePrefixesField().getText().contains("iof-av"),
                () -> panel.activePrefixesField().getText());
        assertTrue(panel.definitionPropertiesField().getText().contains("iof-av:firstOrderLogicDefinition"),
                () -> panel.definitionPropertiesField().getText());
        assertTrue(panel.yamlArea().getText().contains("annotations:\n"), panel.yamlArea().getText());

        panel.setSize(540, 480);
        panel.doLayout();
        panel.northPanel().doLayout();
        int narrowHeight = panel.northPanel().getPreferredSize().height;
        panel.setSize(960, 640);
        panel.doLayout();
        panel.northPanel().doLayout();
        int wideHeight = panel.northPanel().getPreferredSize().height;
        assertTrue(narrowHeight >= wideHeight,
                () -> "narrowHeight=" + narrowHeight + " wideHeight=" + wideHeight);

        // Manual edit to YAML Source must not be clobbered by switching the preset combo.
        panel.yamlArea().setText(panel.yamlArea().getText() + "\n# custom user edit\n");
        panel.starterPresetCombo().setSelectedIndex(0);
        assertTrue(panel.yamlArea().getText().contains("# custom user edit"),
                () -> panel.yamlArea().getText());

        panel.scaffoldSelectedPresetInvariants();
        // Reset back to IOF so scaffoldSelectedPresetInvariants scaffolds IOF's 4 invariants.
        panel.starterPresetCombo().setSelectedIndex(iofIdx);
        panel.scaffoldSelectedPresetInvariants();
        assertTrue(Files.isRegularFile(
                dir.resolve("quality/invariants/iof-non-primitive-requires-fol-and-semiformal.rq")));
        assertTrue(Files.isRegularFile(
                dir.resolve("quality/invariants/iof-primitive-requires-is-primitive-and-rationale.rq")));
    }

    @Test
    void schemaInvalidDraftDisablesSettingsAndNeverOverwritesRealValuesWithDefaults(@TempDir Path dir)
            throws Exception {
        Path ontology = Files.writeString(dir.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path policyPath = ProjectPolicyEditorService.defaultPolicyPath(ontology);
        String iri = "https://example.org/ont";
        List<String> reasoners = List.of("HermiT", "ELK");

        StarterPreview starter = ProjectPolicyEditorService.previewStarter(
                policyPath, ontology, iri, reasoners, "ELK", "general", "custom-proj");
        String validYaml = ProjectPolicyEditorService.applyStructuredPatch(starter.yaml(),
                java.util.Map.of(
                        "filesystem", java.util.Map.of("allow_external_paths", true),
                        "network", java.util.Map.of("default", "allow",
                                "allowed_hosts", List.of("purl.obolibrary.org")),
                        "imports", java.util.Map.of("mode", "unlocked", "network", "allow"),
                        "reasoning", java.util.Map.of("reasoner", "ELK", "owl_profile", "EL")));
        var saved = ProjectPolicyEditorService.save(
                policyPath, validYaml, "", true, ontology, iri, reasoners);
        assertTrue(saved.saved(), () -> "save result: " + saved);

        AtomicInteger savedCallbacks = new AtomicInteger();
        ProjectPolicyEditorPanel panel = new ProjectPolicyEditorPanel(
                policyPath, ontology, iri, reasoners, "ELK",
                savedCallbacks::incrementAndGet, after -> {}, () -> {},
                Runnable::run, Runnable::run);

        assertEquals("ELK", panel.reasonerField().getText());
        assertTrue(panel.applySettingsButton().isEnabled());
        assertFalse(panel.settingsUnavailableLabel().isVisible());

        // Introduce a schema error in YAML Source (invalid owl_profile enum) and validate (as tab switch does).
        String originalYaml = panel.yamlArea().getText();
        String brokenYaml = originalYaml.replaceFirst("owl_profile:.*", "owl_profile: INVALID_PROFILE");
        assertFalse(originalYaml.equals(brokenYaml), "test fixture must mutate owl_profile");
        panel.yamlArea().setText(brokenYaml);
        panel.validateCurrentDraft();

        // Settings controls and Save must be disabled so placeholder defaults cannot overwrite real values.
        assertTrue(panel.settingsUnavailableLabel().isVisible(),
                () -> "status=" + panel.statusLabel().getText() + " yaml=\n" + brokenYaml);
        assertFalse(panel.applySettingsButton().isEnabled());
        assertFalse(panel.owlProfileCombo().isEnabled());
        assertFalse(panel.reasonerField().isEnabled());
        assertFalse(panel.saveButton().isEnabled());

        // Programmatically attempting to apply or save while invalid must be refused and leave disk intact.
        panel.owlProfileCombo().setSelectedItem("EL");
        assertFalse(panel.saveButton().isEnabled());
        panel.applyStructuredControlsToYaml();
        panel.saveToDisk();
        assertEquals(0, savedCallbacks.get());
        String persisted = Files.readString(policyPath);
        assertTrue(persisted.contains("purl.obolibrary.org"), persisted);
        assertTrue(persisted.contains("allow_external_paths: true"), persisted);
        assertTrue(persisted.contains("reasoner: \"ELK\"") || persisted.contains("reasoner: ELK"), persisted);

        // Fixing the typo in YAML Source and validating restores Settings with the real values intact.
        panel.yamlArea().setText(originalYaml);
        panel.validateCurrentDraft();
        assertFalse(panel.settingsUnavailableLabel().isVisible());
        assertTrue(panel.applySettingsButton().isEnabled());
        assertEquals("ELK", panel.reasonerField().getText());
        assertEquals("EL", panel.owlProfileCombo().getSelectedItem());
        assertTrue(panel.saveButton().isEnabled());
    }

    @Test
    void closePromptsWhenUnsavedEditsExistAndSupportsCancelSaveAndDiscard(@TempDir Path dir)
            throws Exception {
        Path ontology = Files.writeString(dir.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        Path policyPath = ProjectPolicyEditorService.defaultPolicyPath(ontology);
        String iri = "https://example.org/ont";
        List<String> reasoners = List.of("HermiT", "ELK");

        StarterPreview starter = ProjectPolicyEditorService.previewStarter(
                policyPath, ontology, iri, reasoners, "ELK", "general", "close-guard");
        var saved = ProjectPolicyEditorService.save(
                policyPath, starter.yaml(), "", true, ontology, iri, reasoners);
        assertTrue(saved.saved());

        AtomicInteger closedCount = new AtomicInteger();
        AtomicInteger savedCount = new AtomicInteger();
        ProjectPolicyEditorPanel panel = new ProjectPolicyEditorPanel(
                policyPath, ontology, iri, reasoners, "ELK",
                savedCount::incrementAndGet, after -> {}, closedCount::incrementAndGet,
                Runnable::run, Runnable::run);

        // Clean panel closes immediately without prompting.
        assertFalse(panel.hasUnsavedChanges());
        assertTrue(panel.requestClose());
        assertEquals(1, closedCount.get());

        // Dirty Settings edit: Cancel keeps dialog open without saving.
        panel.allowExternalCheck().doClick();
        assertTrue(panel.hasUnsavedChanges());
        panel.setUnsavedChangesPrompter(() -> ProjectPolicyEditorPanel.UnsavedChangesChoice.CANCEL);
        assertFalse(panel.requestClose());
        assertEquals(1, closedCount.get());
        assertEquals(0, savedCount.get());

        // Save persists edits to disk and closes.
        panel.setUnsavedChangesPrompter(() -> ProjectPolicyEditorPanel.UnsavedChangesChoice.SAVE);
        assertTrue(panel.requestClose());
        assertEquals(2, closedCount.get());
        assertEquals(1, savedCount.get());
        assertTrue(Files.readString(policyPath).contains("allow_external_paths: true"));

        // Discard closes without saving another edit.
        panel.projectIdField().setText("unsaved-project-id");
        assertTrue(panel.hasUnsavedChanges());
        panel.setUnsavedChangesPrompter(() -> ProjectPolicyEditorPanel.UnsavedChangesChoice.DISCARD);
        assertTrue(panel.requestClose());
        assertEquals(3, closedCount.get());
        assertEquals(1, savedCount.get());
        assertFalse(Files.readString(policyPath).contains("unsaved-project-id"));
    }
}
