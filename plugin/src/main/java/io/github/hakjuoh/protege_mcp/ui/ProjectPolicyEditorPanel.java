package io.github.hakjuoh.protege_mcp.ui;

import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.PolicyPreset;
import io.github.hakjuoh.protege_mcp.policy.PolicyPresetRegistry;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.LoadedPolicy;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.SaveResult;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.StarterPreview;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService.ValidationReport;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.undo.UndoManager;

/**
 * In-Protégé editor panel for viewing, scaffolding, validating, and saving
 * {@code .protege-mcp/project.yaml} policies. All disk I/O and validation run off the EDT.
 */
final class ProjectPolicyEditorPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private final Path policyPath;
    private final Path activeDocument;
    private final String activeOntologyIri;
    private final List<String> installedReasoners;
    private final String selectedReasoner;
    private final Runnable onSaved;
    private final Consumer<Runnable> onSyncPreferences;
    private final Runnable onClose;
    private final Executor workerExecutor;
    private final Consumer<Runnable> edtDispatcher;

    private record PresetOption(String id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final JLabel rootLabel = new JLabel();
    private final JLabel pathLabel = new JLabel();
    private final JLabel statusLabel = new JLabel("Loading…");
    private final JTextArea presetSummaryArea = new JTextArea(2, 48);
    private final JComboBox<PresetOption> starterPresetCombo = new JComboBox<>();
    private final JButton createStarterButton = new JButton("Create Starter");
    private final JButton scaffoldInvariantsButton = new JButton("Scaffold Invariants");
    private final JButton validateButton = new JButton("Validate");
    private final JButton syncButton = new JButton("Sync Preferences…");
    private final JButton reloadButton = new JButton("Reload");
    private final JButton saveButton = new JButton("Save");
    private final JButton closeButton = new JButton("Close");

    private final JTextField projectIdField = new JTextField(24);
    private final JCheckBox allowExternalCheck = new JCheckBox("Allow external filesystem paths");
    private final JComboBox<String> networkDefaultCombo = new JComboBox<>(new String[] {"deny", "allow"});
    private final JTextField allowedHostsField = new JTextField(28);
    private final JComboBox<String> importsModeCombo =
            new JComboBox<>(new String[] {"unlocked", "locked"});
    private final JComboBox<String> importsNetworkCombo = new JComboBox<>(new String[] {"deny", "allow"});
    private final JTextField reasonerField = new JTextField(20);
    private final JComboBox<String> owlProfileCombo =
            new JComboBox<>(new String[] {"DL", "EL", "QL", "RL", "FULL", "NONE"});
    private final JTextField activePrefixesField = new JTextField(28);
    private final JTextField definitionPropertiesField = new JTextField(28);

    private final JTextArea yamlArea = new JTextArea(16, 68);
    private final UndoManager undoManager = new UndoManager();
    private final JTextArea issuesArea = new JTextArea(4, 68);
    private final JLabel settingsUnavailableLabel = new JLabel(
            "Settings are unavailable while the YAML draft has validation errors — fix them in YAML Source and click Validate.");
    private final JButton applySettingsButton = new JButton("Apply Settings to Draft");
    private final JTabbedPane tabs = new JTabbedPane();
    private JPanel northPanel;

    private String sourceHash = "";
    private boolean fileExists = false;
    private boolean dirty = false;
    private boolean userEditedDraft = false;
    private boolean settingsDirty = false;
    private boolean draftValid = false;
    private boolean busy = false;
    private boolean closeAfterSave = false;
    private boolean suppressEvents = false;
    private java.util.function.Supplier<UnsavedChangesChoice> unsavedChangesPrompter;

    enum UnsavedChangesChoice {
        SAVE,
        DISCARD,
        CANCEL
    }
    private final GenerationGuard opGeneration = new GenerationGuard();
    private List<PolicyIssue> currentIssues = List.of();
    private ProjectPolicy currentPolicy = ProjectPolicy.notFound();
    private Map<String, PolicyPreset> loadedPresets = new LinkedHashMap<>();

    ProjectPolicyEditorPanel(
            Path policyPath,
            Path activeDocument,
            String activeOntologyIri,
            List<String> installedReasoners,
            String selectedReasoner,
            Runnable onSaved,
            Consumer<Runnable> onSyncPreferences,
            Runnable onClose) {
        this(policyPath, activeDocument, activeOntologyIri, installedReasoners, selectedReasoner,
                onSaved, onSyncPreferences, onClose,
                ForkJoinPool.commonPool(), SwingUtilities::invokeLater);
    }

    ProjectPolicyEditorPanel(
            Path policyPath,
            Path activeDocument,
            String activeOntologyIri,
            List<String> installedReasoners,
            String selectedReasoner,
            Runnable onSaved,
            Consumer<Runnable> onSyncPreferences,
            Runnable onClose,
            Executor workerExecutor,
            Consumer<Runnable> edtDispatcher) {
        super(new BorderLayout(8, 8));
        this.policyPath = policyPath;
        this.activeDocument = activeDocument;
        this.activeOntologyIri = activeOntologyIri;
        this.installedReasoners = installedReasoners == null
                ? List.of() : List.copyOf(installedReasoners);
        this.selectedReasoner = selectedReasoner;
        this.onSaved = onSaved;
        this.onSyncPreferences = onSyncPreferences;
        this.onClose = onClose;
        this.workerExecutor = workerExecutor;
        this.edtDispatcher = edtDispatcher;

        buildUi();
        loadFromDisk();
    }

    private void buildUi() {
        ChatPalette palette = ChatPalette.forComponent(this);
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JPanel metaPanel = new JPanel(new GridBagLayout());
        GridBagConstraints mg = new GridBagConstraints();
        mg.insets = new Insets(2, 4, 2, 4);
        mg.anchor = GridBagConstraints.WEST;
        mg.fill = GridBagConstraints.HORIZONTAL;

        mg.gridx = 0;
        mg.gridy = 0;
        mg.weightx = 0;
        metaPanel.add(new JLabel("Policy File:"), mg);
        mg.gridx = 1;
        mg.weightx = 1;
        pathLabel.setText(policyPath == null ? "(no local document)" : policyPath.toString());
        metaPanel.add(pathLabel, mg);

        mg.gridx = 0;
        mg.gridy = 1;
        mg.weightx = 0;
        metaPanel.add(new JLabel("Project Root:"), mg);
        mg.gridx = 1;
        mg.weightx = 1;
        metaPanel.add(rootLabel, mg);

        mg.gridx = 0;
        mg.gridy = 2;
        mg.weightx = 0;
        metaPanel.add(new JLabel("Status:"), mg);
        mg.gridx = 1;
        mg.weightx = 1;
        metaPanel.add(statusLabel, mg);

        JPanel toolbar = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 3));
        refreshStarterPresets();
        starterPresetCombo.addActionListener(e -> {
            updatePresetSummary();
            if (!suppressEvents && !fileExists && !userEditedDraft && !busy
                    && policyPath != null && activeDocument != null && activeOntologyIri != null) {
                PresetOption selected = (PresetOption) starterPresetCombo.getSelectedItem();
                if (selected != null) {
                    generateStarter(selected.id());
                }
            }
        });
        createStarterButton.addActionListener(e -> {
            PresetOption selected = (PresetOption) starterPresetCombo.getSelectedItem();
            generateStarter(selected != null ? selected.id() : "general");
        });
        scaffoldInvariantsButton.addActionListener(e -> scaffoldSelectedPresetInvariants());
        validateButton.addActionListener(e -> validateCurrentDraft());
        syncButton.setVisible(onSyncPreferences != null);
        syncButton.addActionListener(e -> {
            if (onSyncPreferences != null && !busy) {
                onSyncPreferences.accept(this::loadFromDisk);
            }
        });
        reloadButton.addActionListener(e -> {
            refreshStarterPresets();
            loadFromDisk();
        });
        toolbar.add(new JLabel("Preset:"));
        toolbar.add(starterPresetCombo);
        toolbar.add(createStarterButton);
        toolbar.add(scaffoldInvariantsButton);
        toolbar.add(validateButton);
        toolbar.add(syncButton);
        toolbar.add(reloadButton);

        presetSummaryArea.setEditable(false);
        presetSummaryArea.setLineWrap(true);
        presetSummaryArea.setWrapStyleWord(true);
        presetSummaryArea.setOpaque(false);
        presetSummaryArea.setFocusable(false);
        presetSummaryArea.setFont(statusLabel.getFont());
        presetSummaryArea.setForeground(palette.text);
        presetSummaryArea.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        updatePresetSummary();

        northPanel = new JPanel(new BorderLayout(4, 4));
        northPanel.add(metaPanel, BorderLayout.NORTH);
        northPanel.add(toolbar, BorderLayout.CENTER);
        northPanel.add(presetSummaryArea, BorderLayout.SOUTH);
        add(northPanel, BorderLayout.NORTH);

        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (northPanel != null) {
                    northPanel.revalidate();
                    revalidate();
                }
            }
        });

        JPanel settingsPanel = buildSettingsTab();
        yamlArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        yamlArea.getDocument().addUndoableEditListener(undoManager);
        yamlArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                onYamlEdited();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                onYamlEdited();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                onYamlEdited();
            }
        });
        yamlArea.getAccessibleContext().setAccessibleName("Project policy YAML source");

        tabs.addTab("Settings", new JScrollPane(settingsPanel));
        tabs.addTab("YAML Source", new JScrollPane(yamlArea));
        tabs.addChangeListener(e -> {
            if (suppressEvents || busy) {
                return;
            }
            if (tabs.getSelectedIndex() == 1 && settingsDirty) {
                applyStructuredControlsToYaml();
            } else if (tabs.getSelectedIndex() == 0 && dirty && !settingsDirty
                    && !yamlArea.getText().isBlank()) {
                validateCurrentDraft();
            }
        });
        add(tabs, BorderLayout.CENTER);

        issuesArea.setEditable(false);
        issuesArea.setLineWrap(true);
        issuesArea.setWrapStyleWord(true);
        issuesArea.setForeground(palette.text);
        issuesArea.getAccessibleContext().setAccessibleName("Validation issues");
        JScrollPane issuesScroll = new JScrollPane(issuesArea);
        issuesScroll.setBorder(BorderFactory.createTitledBorder("Validation Issues"));

        JPanel bottomActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        saveButton.setEnabled(false);
        saveButton.addActionListener(e -> saveToDisk());
        closeButton.addActionListener(e -> requestClose());
        bottomActions.add(saveButton);
        bottomActions.add(closeButton);

        JPanel south = new JPanel(new BorderLayout(6, 6));
        south.add(issuesScroll, BorderLayout.CENTER);
        south.add(bottomActions, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);
    }

    private JPanel buildSettingsTab() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(3, 4, 3, 4);
        g.anchor = GridBagConstraints.WEST;
        g.fill = GridBagConstraints.HORIZONTAL;

        int row = 0;
        settingsUnavailableLabel.setVisible(false);
        g.gridx = 0;
        g.gridy = row++;
        g.gridwidth = 2;
        panel.add(settingsUnavailableLabel, g);
        g.gridwidth = 1;
        addFieldRow(panel, g, row++, "Project ID:", projectIdField);
        g.gridx = 0;
        g.gridy = row++;
        g.gridwidth = 2;
        panel.add(allowExternalCheck, g);
        g.gridwidth = 1;
        addFieldRow(panel, g, row++, "Network Default:", networkDefaultCombo);
        addFieldRow(panel, g, row++, "Allowed Hosts (comma-separated):", allowedHostsField);
        addFieldRow(panel, g, row++, "Imports Mode:", importsModeCombo);
        addFieldRow(panel, g, row++, "Imports Network:", importsNetworkCombo);
        addFieldRow(panel, g, row++, "Reasoner:", reasonerField);
        addFieldRow(panel, g, row++, "OWL Profile:", owlProfileCombo);
        activePrefixesField.setEditable(false);
        definitionPropertiesField.setEditable(false);
        addFieldRow(panel, g, row++, "Active Prefixes:", activePrefixesField);
        addFieldRow(panel, g, row++, "Definition Properties:", definitionPropertiesField);

        applySettingsButton.setToolTipText(
                "Patches the in-memory YAML draft; click Save to write project.yaml to disk.");
        applySettingsButton.addActionListener(e -> applyStructuredControlsToYaml());
        g.gridx = 1;
        g.gridy = row;
        g.weightx = 0;
        g.fill = GridBagConstraints.NONE;
        panel.add(applySettingsButton, g);

        DocumentListener settingsTextListener = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onSettingsEdited(); }
            @Override public void removeUpdate(DocumentEvent e) { onSettingsEdited(); }
            @Override public void changedUpdate(DocumentEvent e) { onSettingsEdited(); }
        };
        projectIdField.getDocument().addDocumentListener(settingsTextListener);
        allowedHostsField.getDocument().addDocumentListener(settingsTextListener);
        reasonerField.getDocument().addDocumentListener(settingsTextListener);
        allowExternalCheck.addActionListener(e -> onSettingsEdited());
        networkDefaultCombo.addActionListener(e -> onSettingsEdited());
        importsModeCombo.addActionListener(e -> onSettingsEdited());
        importsNetworkCombo.addActionListener(e -> onSettingsEdited());
        owlProfileCombo.addActionListener(e -> onSettingsEdited());

        return panel;
    }

    private static void addFieldRow(
            JPanel panel, GridBagConstraints g, int row, String label, java.awt.Component comp) {
        g.gridx = 0;
        g.gridy = row;
        g.weightx = 0;
        panel.add(new JLabel(label), g);
        g.gridx = 1;
        g.weightx = 1;
        panel.add(comp, g);
    }

    private void onYamlEdited() {
        if (suppressEvents) {
            return;
        }
        dirty = true;
        userEditedDraft = true;
        settingsDirty = false;
        draftValid = false;
        updateButtons();
    }

    private void onSettingsEdited() {
        if (suppressEvents || !settingsEditable(!busy && policyPath != null)) {
            return;
        }
        settingsDirty = true;
        dirty = true;
        userEditedDraft = true;
        draftValid = false;
        updateButtons();
    }

    private boolean hasEffectivePolicy() {
        return currentPolicy != null
                && currentPolicy.loaded()
                && currentPolicy.effective() != null
                && !currentPolicy.effective().isEmpty();
    }

    private boolean settingsEditable(boolean editable) {
        return editable && (hasEffectivePolicy() || yamlArea.getText().isBlank());
    }

    void loadFromDisk() {
        if (policyPath == null) {
            statusLabel.setText("Save the active ontology to disk before creating a project policy.");
            updateButtons();
            return;
        }
        if (busy) {
            return;
        }
        PresetOption selectedOpt = (PresetOption) starterPresetCombo.getSelectedItem();
        String selectedProfile = selectedOpt != null ? selectedOpt.id() : "general";
        long gen = opGeneration.next();
        setBusy(true, "Loading…");
        workerExecutor.execute(() -> {
            try {
                LoadedPolicy loaded = ProjectPolicyEditorService.load(
                        policyPath, activeDocument, activeOntologyIri, installedReasoners);
                StarterPreview initialPreview = (!loaded.exists()
                        && activeDocument != null && activeOntologyIri != null)
                        ? ProjectPolicyEditorService.previewStarter(
                                policyPath, activeDocument, activeOntologyIri,
                                installedReasoners, selectedReasoner, selectedProfile, null)
                        : null;
                edtDispatcher.accept(() -> {
                    if (!opGeneration.isCurrent(gen)) {
                        return;
                    }
                    applyLoaded(loaded, initialPreview, selectedProfile);
                });
            } catch (Exception ex) {
                edtDispatcher.accept(() -> {
                    if (!opGeneration.isCurrent(gen)) {
                        return;
                    }
                    setBusy(false, "Load error: " + ex.getMessage());
                });
            }
        });
    }

    void generateStarter(String profile) {
        if (policyPath == null || activeDocument == null || activeOntologyIri == null) {
            statusLabel.setText("Save the active ontology with an ontology IRI before creating a starter.");
            return;
        }
        if (busy) {
            return;
        }
        long gen = opGeneration.next();
        setBusy(true, "Generating starter…");
        workerExecutor.execute(() -> {
            try {
                StarterPreview preview = ProjectPolicyEditorService.previewStarter(
                        policyPath, activeDocument, activeOntologyIri,
                        installedReasoners, selectedReasoner, profile, null);
                edtDispatcher.accept(() -> {
                    if (!opGeneration.isCurrent(gen)) {
                        return;
                    }
                    suppressEvents = true;
                    try {
                        yamlArea.setText(preview.yaml());
                        yamlArea.setCaretPosition(0);
                    } finally {
                        suppressEvents = false;
                    }
                    rootLabel.setText(preview.projectRoot().toString());
                    currentPolicy = preview.validatedPolicy();
                    currentIssues = preview.issues();
                    draftValid = preview.valid();
                    dirty = true;
                    userEditedDraft = false;
                    settingsDirty = false;
                    syncControlsFromPolicy(currentPolicy);
                    renderIssues();
                    PolicyPreset applied = loadedPresets.get(profile);
                    String presetName = applied != null ? applied.displayName() : profile;
                    setBusy(false, "Starter generated from preset '" + presetName + "' ("
                            + PolicyStatusTexts.statusLine(draftValid, currentIssues)
                            + ") — review Settings/YAML and click Save.");
                });
            } catch (Exception ex) {
                edtDispatcher.accept(() -> {
                    if (opGeneration.isCurrent(gen)) {
                        setBusy(false, "Starter error: " + ex.getMessage());
                    }
                });
            }
        });
    }

    void validateCurrentDraft() {
        if (policyPath == null || busy) {
            return;
        }
        long gen = opGeneration.next();
        String draft = yamlArea.getText();
        boolean applySettings = settingsDirty && (hasEffectivePolicy() || draft.isBlank());
        Map<String, Object> patch = applySettings ? buildPatchFromControls() : null;
        setBusy(true, "Validating…");
        workerExecutor.execute(() -> {
            try {
                String effectiveYaml = applySettings
                        ? ProjectPolicyEditorService.applyStructuredPatch(draft, patch)
                        : draft;
                ValidationReport report = ProjectPolicyEditorService.validateDraft(
                        policyPath, effectiveYaml, activeDocument, activeOntologyIri, installedReasoners);
                edtDispatcher.accept(() -> {
                    if (!opGeneration.isCurrent(gen)) {
                        return;
                    }
                    if (applySettings) {
                        suppressEvents = true;
                        try {
                            yamlArea.setText(effectiveYaml);
                        } finally {
                            suppressEvents = false;
                        }
                        settingsDirty = false;
                        dirty = true;
                    }
                    currentPolicy = report.policy();
                    currentIssues = report.issues();
                    draftValid = report.valid();
                    syncControlsFromPolicy(currentPolicy);
                    renderIssues();
                    setBusy(false, PolicyStatusTexts.statusLine(draftValid, currentIssues));
                });
            } catch (Exception ex) {
                edtDispatcher.accept(() -> {
                    if (!opGeneration.isCurrent(gen)) {
                        return;
                    }
                    draftValid = false;
                    setBusy(false, "Validation error: " + ex.getMessage());
                });
            }
        });
    }

    void applyStructuredControlsToYaml() {
        if (policyPath == null || busy) {
            return;
        }
        String currentYaml = yamlArea.getText();
        if (!hasEffectivePolicy() && !currentYaml.isBlank()) {
            statusLabel.setText("Fix validation errors in YAML Source before applying Settings.");
            updateButtons();
            return;
        }
        long gen = opGeneration.next();
        Map<String, Object> patch = buildPatchFromControls();
        setBusy(true, "Applying settings…");
        workerExecutor.execute(() -> {
            try {
                String patched = ProjectPolicyEditorService.applyStructuredPatch(currentYaml, patch);
                ValidationReport report = ProjectPolicyEditorService.validateDraft(
                        policyPath, patched, activeDocument, activeOntologyIri, installedReasoners);
                edtDispatcher.accept(() -> {
                    if (!opGeneration.isCurrent(gen)) {
                        return;
                    }
                    suppressEvents = true;
                    try {
                        yamlArea.setText(patched);
                    } finally {
                        suppressEvents = false;
                    }
                    dirty = true;
                    settingsDirty = false;
                    currentPolicy = report.policy();
                    currentIssues = report.issues();
                    draftValid = report.valid();
                    renderIssues();
                    setBusy(false, PolicyStatusTexts.statusLine(draftValid, currentIssues));
                });
            } catch (Exception ex) {
                edtDispatcher.accept(() -> {
                    if (!opGeneration.isCurrent(gen)) {
                        return;
                    }
                    draftValid = false;
                    setBusy(false, "Patch error: " + ex.getMessage());
                });
            }
        });
    }

    void saveToDisk() {
        if (policyPath == null || busy) {
            return;
        }
        String draft = yamlArea.getText();
        boolean applySettings = settingsDirty && (hasEffectivePolicy() || draft.isBlank());
        if (!draftValid && !applySettings) {
            closeAfterSave = false;
            statusLabel.setText("Fix validation errors in YAML Source before saving.");
            updateButtons();
            return;
        }
        long gen = opGeneration.next();
        Map<String, Object> patch = applySettings ? buildPatchFromControls() : null;
        String expectedHash = sourceHash;
        setBusy(true, "Saving…");
        workerExecutor.execute(() -> {
            try {
                String effectiveYaml = applySettings
                        ? ProjectPolicyEditorService.applyStructuredPatch(draft, patch)
                        : draft;
                SaveResult result = ProjectPolicyEditorService.save(
                        policyPath, effectiveYaml, expectedHash, !fileExists,
                        activeDocument, activeOntologyIri, installedReasoners);
                edtDispatcher.accept(() -> {
                    if (!opGeneration.isCurrent(gen)) {
                        return;
                    }
                    if (applySettings) {
                        suppressEvents = true;
                        try {
                            yamlArea.setText(effectiveYaml);
                        } finally {
                            suppressEvents = false;
                        }
                        settingsDirty = false;
                    }
                    if (result.conflict()) {
                        closeAfterSave = false;
                        if (result.reloaded() != null) {
                            sourceHash = result.reloaded().sourceHash();
                            fileExists = result.reloaded().exists();
                        }
                        setBusy(false, "Conflict: " + result.message() + " Reload or Save again.");
                        return;
                    }
                    if (!result.saved()) {
                        closeAfterSave = false;
                        draftValid = false;
                        setBusy(false, result.message());
                        return;
                    }
                    applyLoaded(result.reloaded());
                    if (onSaved != null) {
                        onSaved.run();
                    }
                    if (closeAfterSave) {
                        closeAfterSave = false;
                        if (onClose != null) {
                            onClose.run();
                        }
                    }
                });
            } catch (Exception ex) {
                edtDispatcher.accept(() -> {
                    if (opGeneration.isCurrent(gen)) {
                        closeAfterSave = false;
                        setBusy(false, "Save error: " + ex.getMessage());
                    }
                });
            }
        });
    }

    boolean hasUnsavedChanges() {
        return dirty || settingsDirty;
    }

    void setUnsavedChangesPrompter(java.util.function.Supplier<UnsavedChangesChoice> prompter) {
        this.unsavedChangesPrompter = prompter;
    }

    /**
     * Guard closing the policy editor against losing unsaved Settings or YAML edits and against
     * closing while a save or validation operation is still in flight.
     */
    boolean requestClose() {
        if (busy) {
            statusLabel.setText("Wait for the current operation to finish before closing.");
            return false;
        }
        if (!hasUnsavedChanges()) {
            if (onClose != null) {
                onClose.run();
            }
            return true;
        }
        UnsavedChangesChoice choice = unsavedChangesPrompter != null
                ? unsavedChangesPrompter.get()
                : promptUnsavedChanges();
        if (choice == UnsavedChangesChoice.DISCARD) {
            if (onClose != null) {
                onClose.run();
            }
            return true;
        }
        if (choice == UnsavedChangesChoice.SAVE) {
            closeAfterSave = true;
            saveToDisk();
            return !hasUnsavedChanges() && !busy;
        }
        return false;
    }

    private UnsavedChangesChoice promptUnsavedChanges() {
        Object[] options = {"Save", "Discard", "Cancel"};
        int choice = javax.swing.JOptionPane.showOptionDialog(
                this,
                "You have unsaved project policy edits. Save changes before closing?",
                "Unsaved Policy Changes",
                javax.swing.JOptionPane.YES_NO_CANCEL_OPTION,
                javax.swing.JOptionPane.WARNING_MESSAGE,
                null,
                options,
                options[0]);
        if (choice == 0) {
            return UnsavedChangesChoice.SAVE;
        }
        if (choice == 1) {
            return UnsavedChangesChoice.DISCARD;
        }
        return UnsavedChangesChoice.CANCEL;
    }

    private void applyLoaded(LoadedPolicy loaded) {
        applyLoaded(loaded, null, null);
    }

    private void applyLoaded(LoadedPolicy loaded, StarterPreview initialPreview, String previewProfile) {
        if (initialPreview != null) {
            suppressEvents = true;
            try {
                yamlArea.setText(initialPreview.yaml());
                yamlArea.setCaretPosition(0);
            } finally {
                suppressEvents = false;
            }
            sourceHash = loaded.sourceHash();
            fileExists = false;
            dirty = true;
            userEditedDraft = false;
            settingsDirty = false;
            currentPolicy = initialPreview.validatedPolicy();
            currentIssues = initialPreview.issues();
            draftValid = initialPreview.valid();
            rootLabel.setText(initialPreview.projectRoot().toString());
            syncControlsFromPolicy(currentPolicy);
            renderIssues();
            PolicyPreset applied = previewProfile == null ? null : loadedPresets.get(previewProfile);
            String presetName = applied != null ? applied.displayName() : previewProfile;
            setBusy(false, "No project policy saved yet — previewing preset '" + presetName + "' ("
                    + PolicyStatusTexts.statusLine(draftValid, currentIssues)
                    + ") — review Settings/YAML and click Save.");
            return;
        }
        suppressEvents = true;
        try {
            yamlArea.setText(loaded.yaml());
            yamlArea.setCaretPosition(0);
        } finally {
            suppressEvents = false;
        }
        sourceHash = loaded.sourceHash();
        fileExists = loaded.exists();
        dirty = false;
        userEditedDraft = false;
        settingsDirty = false;
        currentPolicy = loaded.policy();
        currentIssues = loaded.issues();
        draftValid = loaded.exists() && loaded.policy().valid();
        rootLabel.setText(loaded.projectRoot() == null ? "" : loaded.projectRoot().toString());
        syncControlsFromPolicy(loaded.policy());
        renderIssues();
        String status = loaded.exists()
                ? PolicyStatusTexts.statusLine(loaded.policy(), loaded.issues())
                : "No project policy found (click Create Starter to scaffold one)";
        setBusy(false, status);
    }

    private void syncControlsFromPolicy(ProjectPolicy policy) {
        suppressEvents = true;
        try {
            if (policy == null || !policy.loaded()
                    || policy.effective() == null || policy.effective().isEmpty()) {
                projectIdField.setText("");
                allowExternalCheck.setSelected(false);
                networkDefaultCombo.setSelectedItem("deny");
                allowedHostsField.setText("");
                importsModeCombo.setSelectedItem("unlocked");
                importsNetworkCombo.setSelectedItem("deny");
                reasonerField.setText("");
                owlProfileCombo.setSelectedItem("DL");
                activePrefixesField.setText("");
                definitionPropertiesField.setText("");
                settingsDirty = false;
                return;
            }
            Map<String, Object> eff = policy.effective();
            Object id = eff.get("project_id");
            projectIdField.setText(id instanceof String s ? s : "");

            Map<String, Object> fs = mapOf(eff.get("filesystem"));
            allowExternalCheck.setSelected(Boolean.TRUE.equals(fs.get("allow_external_paths")));

            Map<String, Object> net = mapOf(eff.get("network"));
            Object netDef = net.get("default");
            networkDefaultCombo.setSelectedItem(netDef instanceof String s ? s : "deny");
            Object hosts = net.get("allowed_hosts");
            if (hosts instanceof List<?> list) {
                List<String> strHosts = new ArrayList<>();
                for (Object item : list) {
                    if (item != null) {
                        strHosts.add(item.toString());
                    }
                }
                allowedHostsField.setText(String.join(", ", strHosts));
            } else {
                allowedHostsField.setText("");
            }

            Map<String, Object> imp = mapOf(eff.get("imports"));
            importsModeCombo.setSelectedItem(
                    imp.get("mode") instanceof String s ? s : "unlocked");
            importsNetworkCombo.setSelectedItem(
                    imp.get("network") instanceof String s ? s : "deny");

            Map<String, Object> reas = mapOf(eff.get("reasoning"));
            reasonerField.setText(reas.get("reasoner") instanceof String s ? s : "");
            owlProfileCombo.setSelectedItem(
                    reas.get("owl_profile") instanceof String s ? s : "DL");

            Map<String, Object> prefixes = mapOf(eff.get("prefixes"));
            activePrefixesField.setText(prefixes.isEmpty() ? "(none)" : String.join(", ", prefixes.keySet()));

            Map<String, Object> annotations = mapOf(eff.get("annotations"));
            Map<String, Object> definitions = mapOf(annotations.get("definitions"));
            Object defProps = definitions.get("properties");
            if (defProps instanceof List<?> list && !list.isEmpty()) {
                List<String> rendered = new ArrayList<>();
                for (Object item : list) {
                    if (item != null) {
                        rendered.add(item.toString());
                    }
                }
                definitionPropertiesField.setText(String.join(", ", rendered));
            } else {
                definitionPropertiesField.setText("(none)");
            }
            settingsDirty = false;
        } finally {
            suppressEvents = false;
        }
    }

    private Map<String, Object> buildPatchFromControls() {
        Map<String, Object> patch = new LinkedHashMap<>();
        String pid = projectIdField.getText().trim();
        if (!pid.isEmpty()) {
            patch.put("project_id", pid);
        }
        Map<String, Object> fs = new LinkedHashMap<>();
        fs.put("allow_external_paths", allowExternalCheck.isSelected());
        patch.put("filesystem", fs);

        Map<String, Object> net = new LinkedHashMap<>();
        net.put("default", String.valueOf(networkDefaultCombo.getSelectedItem()));
        List<String> hosts = new ArrayList<>();
        for (String part : allowedHostsField.getText().split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                hosts.add(trimmed);
            }
        }
        net.put("allowed_hosts", hosts);
        patch.put("network", net);

        Map<String, Object> imp = new LinkedHashMap<>();
        imp.put("mode", String.valueOf(importsModeCombo.getSelectedItem()));
        imp.put("network", String.valueOf(importsNetworkCombo.getSelectedItem()));
        patch.put("imports", imp);

        Map<String, Object> reas = new LinkedHashMap<>();
        String r = reasonerField.getText().trim();
        reas.put("reasoner", r.isEmpty() ? null : r);
        reas.put("owl_profile", String.valueOf(owlProfileCombo.getSelectedItem()));
        patch.put("reasoning", reas);
        return patch;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private void renderIssues() {
        if (currentIssues == null || currentIssues.isEmpty()) {
            issuesArea.setText("No validation issues.");
            return;
        }
        StringBuilder out = new StringBuilder();
        for (PolicyIssue issue : currentIssues) {
            out.append("[").append(issue.severity()).append("] ")
                    .append(issue.code());
            if (issue.path() != null && !issue.path().isBlank()) {
                out.append(" (").append(issue.path()).append(")");
            }
            out.append(": ").append(issue.message()).append("\n");
        }
        issuesArea.setText(out.toString());
        issuesArea.setCaretPosition(0);
    }

    private void setBusy(boolean busy, String status) {
        this.busy = busy;
        if (status != null) {
            statusLabel.setText(status);
        }
        updateButtons();
    }

    private void updateButtons() {
        boolean hasPath = policyPath != null;
        boolean hasDoc = activeDocument != null && activeOntologyIri != null;
        boolean editable = !busy && hasPath;
        PolicyPreset selectedPreset = selectedPreset();
        starterPresetCombo.setEnabled(!busy && hasPath && hasDoc);
        createStarterButton.setEnabled(!busy && hasPath && hasDoc);
        scaffoldInvariantsButton.setEnabled(editable
                && selectedPreset != null && !selectedPreset.recommendedInvariants().isEmpty());
        boolean settingsReady = settingsEditable(editable);
        settingsUnavailableLabel.setVisible(editable && !settingsReady);
        validateButton.setEnabled(editable && (!yamlArea.getText().isBlank() || (settingsDirty && settingsReady)));
        syncButton.setEnabled(!busy);
        reloadButton.setEnabled(editable);
        applySettingsButton.setEnabled(settingsReady);
        saveButton.setEnabled(editable && dirty && (draftValid || (settingsDirty && settingsReady)));
        yamlArea.setEditable(editable);
        projectIdField.setEnabled(settingsReady);
        allowExternalCheck.setEnabled(settingsReady);
        networkDefaultCombo.setEnabled(settingsReady);
        allowedHostsField.setEnabled(settingsReady);
        importsModeCombo.setEnabled(settingsReady);
        importsNetworkCombo.setEnabled(settingsReady);
        reasonerField.setEnabled(settingsReady);
        owlProfileCombo.setEnabled(settingsReady);
    }

    JLabel settingsUnavailableLabel() {
        return settingsUnavailableLabel;
    }

    JComboBox<String> owlProfileCombo() {
        return owlProfileCombo;
    }

    JButton applySettingsButton() {
        return applySettingsButton;
    }

    JTabbedPane tabs() {
        return tabs;
    }

    JTextField reasonerField() {
        return reasonerField;
    }

    JButton saveButton() {
        return saveButton;
    }

    JButton validateButton() {
        return validateButton;
    }

    JComboBox<PresetOption> starterPresetCombo() {
        return starterPresetCombo;
    }

    JButton createStarterButton() {
        return createStarterButton;
    }

    private void refreshStarterPresets() {
        Path projectRoot = policyPath == null ? null : ProjectPolicyLoader.canonicalProjectAnchor(policyPath);
        PresetOption previous = (PresetOption) starterPresetCombo.getSelectedItem();
        String prevId = previous == null ? null : previous.id();
        boolean prevSuppress = suppressEvents;
        suppressEvents = true;
        try {
            starterPresetCombo.removeAllItems();
            PolicyPresetRegistry.RegistrySnapshot registry = PolicyPresetRegistry.load(projectRoot);
            Map<String, PolicyPreset> nextPresets = new LinkedHashMap<>();
            PresetOption toSelect = null;
            for (PolicyPreset preset : registry.presets()) {
                nextPresets.put(preset.id(), preset);
                PresetOption opt = new PresetOption(preset.id(), preset.displayName());
                starterPresetCombo.addItem(opt);
                if (prevId != null && prevId.equals(preset.id())) {
                    toSelect = opt;
                }
            }
            loadedPresets = nextPresets;
            if (toSelect != null) {
                starterPresetCombo.setSelectedItem(toSelect);
            }
        } finally {
            suppressEvents = prevSuppress;
        }
        updatePresetSummary();
        updateButtons();
    }

    private PolicyPreset selectedPreset() {
        PresetOption selected = (PresetOption) starterPresetCombo.getSelectedItem();
        return selected == null ? null : loadedPresets.get(selected.id());
    }

    private void updatePresetSummary() {
        PolicyPreset preset = selectedPreset();
        if (preset == null) {
            presetSummaryArea.setText("");
            return;
        }
        List<String> parts = new ArrayList<>();
        parts.add("Profile: " + preset.owlProfile());
        if (!preset.prefixes().isEmpty()) {
            parts.add("Prefixes: " + String.join(", ", preset.prefixes().keySet()));
        }
        Object defs = preset.annotations().get("definitions");
        if (defs instanceof List<?> list && !list.isEmpty()) {
            parts.add("Definitions: " + list.size() + " properties");
        }
        if (!preset.recommendedInvariants().isEmpty()) {
            parts.add("Recommended invariants: " + preset.recommendedInvariants().size() + " .rq");
        }
        presetSummaryArea.setText(String.join(" | ", parts) + "\n" + preset.description());
        presetSummaryArea.setToolTipText(preset.description());
        if (northPanel != null) {
            northPanel.revalidate();
        }
        updateButtons();
    }

    void scaffoldSelectedPresetInvariants() {
        PolicyPreset preset = selectedPreset();
        if (policyPath == null || preset == null || preset.recommendedInvariants().isEmpty() || busy) {
            return;
        }
        long gen = opGeneration.next();
        setBusy(true, "Scaffolding invariants…");
        workerExecutor.execute(() -> {
            try {
                List<String> created = ProjectPolicyEditorService.scaffoldRecommendedInvariants(
                        policyPath, preset);
                edtDispatcher.accept(() -> {
                    if (!opGeneration.isCurrent(gen)) {
                        return;
                    }
                    String msg = created.isEmpty()
                            ? "All " + preset.recommendedInvariants().size()
                                    + " recommended invariant .rq files already exist under quality/invariants/."
                            : "Created " + created.size() + " invariant file(s): "
                                    + String.join(", ", created);
                    setBusy(false, msg);
                });
            } catch (Exception ex) {
                edtDispatcher.accept(() -> {
                    if (opGeneration.isCurrent(gen)) {
                        setBusy(false, "Scaffold error: " + ex.getMessage());
                    }
                });
            }
        });
    }

    JTextArea presetSummaryArea() {
        return presetSummaryArea;
    }

    JPanel northPanel() {
        return northPanel;
    }

    JButton scaffoldInvariantsButton() {
        return scaffoldInvariantsButton;
    }

    JTextField activePrefixesField() {
        return activePrefixesField;
    }

    JTextField definitionPropertiesField() {
        return definitionPropertiesField;
    }

    JButton reloadButton() {
        return reloadButton;
    }

    JTextArea yamlArea() {
        return yamlArea;
    }

    JTextArea issuesArea() {
        return issuesArea;
    }

    JLabel statusLabel() {
        return statusLabel;
    }

    JTextField projectIdField() {
        return projectIdField;
    }

    JCheckBox allowExternalCheck() {
        return allowExternalCheck;
    }

    JComboBox<String> networkDefaultCombo() {
        return networkDefaultCombo;
    }

    JTextField allowedHostsField() {
        return allowedHostsField;
    }
}
