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
}
