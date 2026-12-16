package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

import org.junit.jupiter.api.Test;

import java.awt.Dimension;
import java.util.List;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

class PolicyDetailsDialogTest {

    @Test
    void fallbackDialogSizeIsBoundedAndIssueTextRemainsInScrollableContent(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        Dimension size = PolicyDetailsDialog.boundedSize(null);
        assertTrue(size.width <= 760);
        assertTrue(size.height <= 480);
        java.nio.file.Path document = java.nio.file.Files.writeString(
                temp.resolve("ontology.ttl"), "");
        java.nio.file.Path policyPath = temp.resolve(".protege-mcp/project.yaml");
        io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.writePolicy(policyPath,
                io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.minimalPolicy(
                        "dialog", "https://example.org/ontology"));
        ProjectPolicy invalid = ProjectPolicyLoader.load(policyPath, document);
        String longMessage = "x".repeat(5_000);
        String text = PolicyDetailsDialog.text(invalid, null,
                List.of(new PolicyIssue("error", "long", "field", longMessage)));
        assertTrue(text.contains(longMessage.substring(0, 1_000)));
        JScrollPane pane = PolicyDetailsDialog.detailsPane(text);
        JTextArea area = (JTextArea) pane.getViewport().getView();
        assertTrue(area.getLineWrap());
        assertTrue(area.getWrapStyleWord());
        assertTrue(!area.isEditable());
        assertTrue(area.getText().contains(longMessage.substring(0, 1_000)));
    }

    @Test
    void statusUsesWarningSeverityOnlyWhenPolicyIsValid(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        java.nio.file.Path root = temp.resolve("project");
        java.nio.file.Path policyPath = root.resolve(".protege-mcp/project.yaml");
        java.nio.file.Path document = root.resolve("nested/ontology.ttl");
        java.nio.file.Files.createDirectories(document.getParent());
        io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.writePolicy(policyPath,
                io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.minimalPolicy(
                        "dialog", "https://example.org/ontology")
                        + "reasoning:\n  reasoner: HermiT\n");
        ProjectPolicy valid = ProjectPolicyLoader.load(null, document);
        assertTrue(valid.loaded());
        assertTrue(valid.valid(), () -> valid.issues().toString());

        PolicyIssue errorOnly = new PolicyIssue("error", "owner_error", "field",
                "Owner-side error while policy remains valid");
        String errorText = PolicyDetailsDialog.text(valid, document, List.of(errorOnly));
        assertTrue(errorText.contains("Status: Valid\n"), errorText);
        assertFalse(errorText.contains("Status: Warning"), errorText);
        assertEquals("Policy: >=0.9.0 (Valid)",
                ChatView.formatPolicyBadgeWithIssues(valid, List.of(errorOnly)));

        PolicyIssue warning = new PolicyIssue("warning", "owner_warning", "field",
                "Registry binding is missing");
        String warningText = PolicyDetailsDialog.text(valid, document,
                List.of(errorOnly, warning));
        assertTrue(warningText.contains("Status: Warning (1 issue)\n"), warningText);
        assertEquals("Policy: >=0.9.0 (Warning: 1)",
                ChatView.formatPolicyBadgeWithIssues(valid, List.of(errorOnly, warning)));
    }

    @Test
    void editorPanelScaffoldsValidatesSavesAndDetectsCasConflict(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        java.nio.file.Path document = java.nio.file.Files.writeString(
                temp.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/ont> a owl:Ontology .\n");
        java.nio.file.Path policyPath = temp.resolve(".protege-mcp/project.yaml");
        java.util.concurrent.atomic.AtomicInteger savedCount = new java.util.concurrent.atomic.AtomicInteger();

        ProjectPolicyEditorPanel panel = new ProjectPolicyEditorPanel(
                policyPath,
                document,
                "https://example.org/ont",
                List.of("HermiT"),
                "HermiT",
                savedCount::incrementAndGet,
                null,
                null,
                Runnable::run,
                Runnable::run);

        assertTrue(panel.saveButton().isEnabled());
        assertTrue(panel.statusLabel().getText().contains("No project policy"));
        assertFalse(panel.yamlArea().getText().isBlank());

        panel.generateStarter("general");
        assertTrue(panel.saveButton().isEnabled());
        assertFalse(panel.yamlArea().getText().isBlank());

        String validYaml = panel.yamlArea().getText();
        panel.yamlArea().setText("plugin_version: [broken");
        assertFalse(panel.saveButton().isEnabled());
        panel.validateCurrentDraft();
        assertFalse(panel.saveButton().isEnabled());
        assertFalse(panel.issuesArea().getText().isBlank());

        panel.yamlArea().setText(validYaml);
        panel.validateCurrentDraft();
        assertTrue(panel.saveButton().isEnabled());

        panel.saveToDisk();
        assertEquals(1, savedCount.get());
        assertTrue(java.nio.file.Files.exists(policyPath));
        assertFalse(panel.saveButton().isEnabled());

        // External edit on disk triggers CAS conflict on next save.
        java.nio.file.Files.writeString(policyPath, validYaml + "\n# external edit\n");
        panel.allowExternalCheck().setSelected(true);
        panel.applyStructuredControlsToYaml();
        assertTrue(panel.saveButton().isEnabled(), () -> panel.statusLabel().getText());
        panel.saveToDisk();
        assertTrue(panel.statusLabel().getText().contains("Conflict:"));
        assertEquals(1, savedCount.get());
    }
}
