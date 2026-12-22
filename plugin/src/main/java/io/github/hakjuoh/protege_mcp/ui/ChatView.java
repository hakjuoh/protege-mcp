package io.github.hakjuoh.protege_mcp.ui;

import static io.github.hakjuoh.protege_mcp.ui.ChatIcons.icon;
import static io.github.hakjuoh.protege_mcp.ui.ChatIcons.iconButton;

import io.github.hakjuoh.protege_mcp.chat.ChatProvider;
import io.github.hakjuoh.protege_mcp.chat.ChatUsage;
import io.github.hakjuoh.protege_mcp.chat.ProtegeFocusLinks;
import io.github.hakjuoh.protege_mcp.chat.Providers;
import io.github.hakjuoh.protege_mcp.chat.ToolActivity;
import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.McpServerRegistry;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyRegistrySync;
import io.github.hakjuoh.protege_mcp.tools.SidecarPaths;
import io.github.hakjuoh.protege_mcp.tools.UiOntologyImportResolver;
import io.github.hakjuoh.protege_mcp.tools.WriteTools;
import io.github.hakjuoh.protege_mcp.ui.ChatIcons.Glyph;
import io.github.hakjuoh.protege_mcp.ui.ChatTranscriptPane.Kind;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.OWLWorkspace;
import org.protege.editor.owl.model.event.EventType;
import org.protege.editor.owl.model.event.OWLModelManagerListener;
import org.protege.editor.owl.ui.OWLIcons;
import org.protege.editor.owl.ui.view.AbstractOWLViewComponent;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Insets;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * In-Protégé chat assistant (Architecture Approach B). The user converses with a locally-installed
 * coding-agent CLI (selected from a provider drop-down) that is spawned, per turn, configured to
 * connect back to this window's running MCP server — so the assistant reads and edits the
 * <em>live</em> ontology through the existing tool layer, with GUI reflection, the shared undo
 * stack, and the read-only / confirm-write gates all inherited unchanged.
 *
 * <p>All subprocess I/O runs on a daemon worker; streamed output is coalesced onto the EDT via a
 * queue drained by a Swing {@link Timer}. {@link ChatTranscriptPane} owns Markdown streaming,
 * message spacing, links, and copy-as-Markdown interactions. The plugin stores no provider API key
 * — each CLI uses the user's existing login.
 */
public class ChatView extends AbstractOWLViewComponent {

    private static final long serialVersionUID = 1L;

    private static final String INTRO =
            "Ask about the active ontology, or ask for edits. The assistant runs your local CLI and"
                    + " edits through Protégé's MCP server (changes appear in the GUI and can be"
                    + " undone).\n";
    private static final String NO_CLI =
            "No coding-agent CLI found. Install Claude Code (`claude`), Codex (`codex`),"
                    + " Antigravity (`agy`), or OpenCode (`opencode`) and log in, then reopen this"
                    + " view. You can also set the CLI path in Preferences ▸ Ontology Assistant.\n";
    private ChatTranscriptPane transcript;
    private final ChatEntityFocusSupport entityFocusSupport = new ChatEntityFocusSupport();
    private JTextArea input;
    private JButton sendButton;
    private JButton attachButton;
    private JButton stopButton;
    private JButton newChatButton;
    private JButton projectExplorerButton;
    private JButton policyStatusBadge;
    private JButton policySyncButton;
    private JPanel projectHeaderBar;
    private ProjectExplorerPanel projectExplorer;
    private JSplitPane workspaceSplit;
    private AssistantPromptBar promptBar;
    private JButton revokeGrantsButton;
    private JPanel grantBar;
    private OWLModelManagerListener modelManagerListener;
    private ActiveOntologyEvents activeOntologyEvents;
    private ExecutorService policyLoader;
    private final GenerationGuard policyRefreshGeneration = new GenerationGuard();
    private final GenerationGuard policySelectionEpoch = new GenerationGuard();
    private final Set<Path> openingOntologyPaths = ConcurrentHashMap.newKeySet();

    record RemoteImportPrompt(
            Path documentPath,
            List<String> importIris,
            List<String> exactHosts,
            List<String> wildcardHosts,
            boolean policyLoaded,
            String redirectFromUri,
            String redirectToUri) {
        List<String> hosts() {
            return exactHosts;
        }

        boolean hasDistinctWildcardOption() {
            return wildcardHosts != null && !wildcardHosts.isEmpty()
                    && !wildcardHosts.equals(exactHosts);
        }
    }

    @FunctionalInterface
    interface RemoteImportDownloader {
        UiOntologyImportResolver.BatchDownloadResult download(
                Path documentPath,
                ProjectPolicy updatedPolicy,
                List<String> remoteImportIris,
                int timeoutMs,
                UiOntologyImportResolver.DownloadProgressListener progressListener,
                java.util.function.BooleanSupplier cancelled) throws IOException;
    }

    OWLModelManager testModelManager;
    BiPredicate<Path, String> duplicateOntologySwitchPrompter;
    BiPredicate<Path, List<UiOntologyImportResolver.LocalImportMatch>>
            localImportCatalogPrompter;
    Function<RemoteImportPrompt, List<String>> remoteImportAccessPrompter;
    BiPredicate<Path, List<UiOntologyImportResolver.FailedImport>>
            openWithoutFailedImportsPrompter;
    Function<Path, OpenProgressHandle> openProgressFactory;
    RemoteImportDownloader remoteImportDownloader;
    BiConsumer<Path, String> openOntologyErrorReporter;
    Consumer<Path> policyEditorOpener;

    private OWLModelManager modelManager() {
        return testModelManager != null ? testModelManager : getOWLModelManager();
    }

    private volatile PolicyBadgeSnapshot policySnapshot;
    private volatile boolean disposed;
    private OntologyOpenController ontologyOpenController;
    private PolicyBadgeController policyBadgeController;
    private ChatProviderControls providerControls;
    private ChatAttachmentController attachmentController;
    private ChatTurnController turnController;
    private JCheckBox confirmEdits;
    private JCheckBox showThinking;
    private javax.swing.JComboBox<String> profilePresetCombo;
    private JLabel statusLabel;
    private JLabel usageLabel;
    private JLabel workingLabel;

    private Timer statusTimer;

    @Override
    protected void initialiseOWLView() throws Exception {
        disposed = false;
        policyLoader = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "protege-policy-badge-loader");
            thread.setDaemon(true);
            return thread;
        });
        policyBadgeController();
        ontologyOpenController().start();
        setLayout(new BorderLayout(8, 8));
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        add(buildControlBar(), BorderLayout.NORTH);

        transcript =
                new ChatTranscriptPane(() -> turnController != null && turnController.isRunning());
        transcript.setEntityLinkPreprocessor(md -> ProtegeFocusLinks.linkifyMarkdown(
                md, token -> entityFocusSupport.resolveEntityIri(getOWLModelManager(), token)));
        transcript.setProtegeLinkHandler(url -> {
            if (!ChatEntityFocusSupport.focusFromUrl(getOWLModelManager(), getOWLWorkspace(), url)) {
                transcript.append(Kind.ERROR, "\nCould not locate entity in Protégé for link: " + url + "\n");
            }
        });
        // Auto-scroll to the bottom of the stream is driven by setCaretPosition(end) after each
        // batch, under the caret's default update policy (same as before Markdown rendering). The
        // streaming re-render's remove + insert run inside one EDT event, so no intermediate caret
        // position or partial render is ever painted.
        JScrollPane scroll = new JScrollPane(transcript);
        scroll.setPreferredSize(new Dimension(560, 360));
        JPanel assistant = new JPanel(new BorderLayout(0, 8));
        assistant.add(scroll, BorderLayout.CENTER);
        assistant.add(buildInputBar(), BorderLayout.SOUTH);

        projectExplorer = new ProjectExplorerPanel(OWLIcons.getIcon("ontology.png"),
                ontology -> getOWLEditorKit().getWorkspace().getOWLIconProvider().getIcon(ontology),
                buildProjectExplorerListener());
        workspaceSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, projectExplorer, assistant);
        workspaceSplit.setContinuousLayout(true);
        workspaceSplit.setResizeWeight(0.0);
        workspaceSplit.setDividerLocation(285);
        workspaceSplit.setDividerSize(6);
        workspaceSplit.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY,
                event -> resizeProjectHeader(workspaceSplit.getDividerLocation()));
        add(workspaceSplit, BorderLayout.CENTER);
        setProjectExplorerVisible(McpConfig.prefs().getBoolean(
                "chat.project_explorer.visible", true));
        turnController = buildTurnController();

        statusTimer = new Timer(1500, e -> refreshStatus());
        statusTimer.start();

        activeOntologyEvents = new ActiveOntologyEvents(getOWLModelManager() == null
                ? null : getOWLModelManager().getActiveOntology());
        modelManagerListener = event -> {
            EventType type = event.getType();
            if (type == EventType.ACTIVE_ONTOLOGY_CHANGED) {
                SwingUtilities.invokeLater(this::announceActiveOntologyChange);
            }
            if (type == EventType.ACTIVE_ONTOLOGY_CHANGED
                    || type == EventType.ONTOLOGY_LOADED
                    || type == EventType.ONTOLOGY_RELOADED
                    || type == EventType.ONTOLOGY_CREATED
                    || type == EventType.ONTOLOGY_SAVED) {
                entityFocusSupport.invalidate();
                invalidatePolicySelection();
                SwingUtilities.invokeLater(this::refreshOntologySelectorAndPolicy);
            }
        };
        if (getOWLModelManager() != null) {
            getOWLModelManager().addListener(modelManagerListener);
        }
        refreshOntologySelectorAndPolicy();
        policyBadgeController().start();

        showIntro();
        if (Providers.available().isEmpty()) {
            setInputEnabled(false);
        }
        refreshStatus();

        // Registered last: everything the callback rebuilds now exists, so a catalog saved while
        // this view is open cannot arrive before the pickers it refreshes.
        providerControls.followCatalogEdits();
    }

    private JComponent buildControlBar() {
        // Only locally-installed CLIs appear in the picker. The Provider and Model pickers are
        // created here but laid out in the composer (just left of Send); see buildInputBar(). The
        // top bar keeps New chat and the edit/reasoning toggles.
        List<ChatProvider> available = Providers.available();
        providerControls = buildProviderControls(available);

        newChatButton = new JButton("New chat");
        newChatButton.addActionListener(e -> startNewConversation(true));

        confirmEdits =
                new JCheckBox(
                        "Confirm each edit",
                        McpConfig.prefs().getBoolean(McpConfig.KEY_CONFIRM_WRITES, false));
        confirmEdits.setToolTipText(
                "Require a confirmation dialog before the assistant applies any edit "
                        + "(this is the MCP server's confirm-writes setting).");
        confirmEdits.addActionListener(
                e -> {
                    McpConfig.prefs()
                            .putBoolean(McpConfig.KEY_CONFIRM_WRITES, confirmEdits.isSelected());
                    refreshStatus();
                });

        showThinking =
                new JCheckBox(
                        "Show reasoning",
                        McpConfig.prefs().getBoolean(McpConfig.KEY_CHAT_SHOW_THINKING, false));
        showThinking.setToolTipText(
                "Ask the CLI for the model's reasoning and show it in the transcript "
                        + "(gray italics). Takes effect from the next message.");
        showThinking.addActionListener(
                e ->
                        McpConfig.prefs()
                                .putBoolean(
                                        McpConfig.KEY_CHAT_SHOW_THINKING,
                                        showThinking.isSelected()));

        ChatPalette palette = ChatPalette.forComponent(this);
        JPanel optionsBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        optionsBar.setOpaque(false);
        if (available.isEmpty()) {
            JLabel none =
                    new JLabel(
                            "No coding-agent CLI found — install a configured client, then reopen");
            none.setForeground(palette.error);
            optionsBar.add(none);
        }
        profilePresetCombo = new javax.swing.JComboBox<>(new String[] {
                io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.AUTHORING.id(),
                io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.QC_ONLY.id(),
                io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.READ_ONLY.id(),
                io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.FULL.id()
        });
        profilePresetCombo.setEditable(false);
        profilePresetCombo.setFocusable(false);
        io.github.hakjuoh.protege_mcp.core.auth.ToolProfile savedPreset =
                resolveSavedOrDefaultPreset();
        profilePresetCombo.setSelectedItem(savedPreset.id());
        profilePresetCombo.setToolTipText(
                "Session MCP tool preset (authoring default; qc-only/read-only/full apply per turn "
                        + "without restarting the server, bounded by Settings ▸ MCP ceiling)");
        profilePresetCombo.addActionListener(e -> {
            Object item = profilePresetCombo.getSelectedItem();
            if (item != null) {
                McpConfig.prefs().putString(McpConfig.KEY_CHAT_TOOL_PROFILE, item.toString());
            }
        });

        optionsBar.add(newChatButton);
        optionsBar.add(profilePresetCombo);
        optionsBar.add(confirmEdits);
        optionsBar.add(showThinking);

        Font small = new JLabel().getFont().deriveFont(Font.PLAIN, 11f);
        Font smallBold = new JLabel().getFont().deriveFont(Font.BOLD, 11f);
        Color muted = palette.muted;

        // The project filesystem and loaded ontology namespaces live in the left explorer.  The
        // top bar only needs a compact affordance for reopening it after the user closes it.
        JPanel projectBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        projectBar.setOpaque(false);
        projectExplorerButton = new JButton("Project Explorer",
                ChatIcons.icon(Glyph.FOLDER, 18, c -> ChatPalette.forComponent(c).icon, null));
        projectExplorerButton.setFont(smallBold);
        projectExplorerButton.setToolTipText("Open Project Explorer");
        projectExplorerButton.addActionListener(event -> setProjectExplorerVisible(true));

        policyStatusBadge = iconButton(
                icon(Glyph.WARNING, 17, c -> ChatPalette.forComponent(c).warning, null),
                "Click for project policy details");
        policyStatusBadge.setMargin(new Insets(0, 0, 0, 0));
        policyStatusBadge.setFocusPainted(true);
        policyStatusBadge.getAccessibleContext().setAccessibleName("Project policy status");
        policyStatusBadge.addActionListener(e -> policyBadgeController().onPolicyBadgeClicked());

        policySyncButton = iconButton(
                icon(Glyph.CREATE, 18, c -> ChatPalette.forComponent(c).accent, null),
                "Create or synchronize project policy from saved Preferences");
        policySyncButton.setMargin(new Insets(0, 0, 0, 0));
        policySyncButton.getAccessibleContext().setAccessibleName("Create project policy");
        policySyncButton.addActionListener(e -> policyBadgeController().onSyncPolicyClicked());

        JLabel explorerTitle = new JLabel("Project Explorer");
        explorerTitle.setFont(smallBold.deriveFont(12f));
        JPanel explorerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 1, 0));
        explorerActions.setOpaque(false);
        explorerActions.add(policyStatusBadge);
        explorerActions.add(policySyncButton);
        JButton closeExplorer = iconButton(
                icon(Glyph.CLOSE, 15, c -> ChatPalette.forComponent(c).icon, null),
                "Close Project Explorer");
        closeExplorer.setMargin(new Insets(0, 0, 0, 0));
        closeExplorer.setBorder(BorderFactory.createEmptyBorder());
        closeExplorer.getAccessibleContext().setAccessibleName("Close Project Explorer");
        closeExplorer.addActionListener(event -> setProjectExplorerVisible(false));
        explorerActions.add(closeExplorer);

        projectHeaderBar = new JPanel(new BorderLayout(4, 0));
        projectHeaderBar.setOpaque(false);
        projectHeaderBar.add(explorerTitle, BorderLayout.CENTER);
        projectHeaderBar.add(explorerActions, BorderLayout.EAST);
        projectHeaderBar.setPreferredSize(new Dimension(285,
                Math.max(newChatButton.getPreferredSize().height,
                        explorerActions.getPreferredSize().height)));
        projectBar.add(projectHeaderBar);
        projectBar.add(projectExplorerButton);
        projectExplorerButton.setVisible(false);

        // The live status strip is created here but laid out inside the composer's bottom row, so
        // the otherwise empty middle surfaces useful server, working, and token state.
        statusLabel = new JLabel(" ");
        statusLabel.setFont(small);
        statusLabel.setForeground(muted);
        usageLabel = new JLabel(" ");
        usageLabel.setFont(small);
        usageLabel.setForeground(muted);
        workingLabel = new JLabel(" ");
        workingLabel.setFont(small);
        workingLabel.setForeground(palette.accent);
        workingLabel.setHorizontalAlignment(JLabel.CENTER);

        return new ResponsiveTopBar(projectBar, optionsBar);
    }

    /**
     * Builds the picker group with conversation callbacks; package-private for headless wiring
     * tests.
     */
    ChatProviderControls buildProviderControls(List<ChatProvider> available) {
        return new ChatProviderControls(
                available,
                new ChatProviderControls.Listener() {
                    @Override
                    public void providerChanged(ChatProvider provider) {
                        onProviderChanged(provider);
                    }

                    @Override
                    public void modelChanged(String displayName) {
                        onModelChanged(displayName);
                    }

                    @Override
                    public void reasoningEffortChanged(String displayName) {
                        onReasoningEffortChanged(displayName);
                    }
                });
    }

    private JComponent buildInputBar() {
        input = new JTextArea(3, 40);
        input.getAccessibleContext().setAccessibleName("Message composer");
        input.setLineWrap(true);
        input.setWrapStyleWord(true);
        // Enter sends; Shift+Enter inserts a newline.
        input.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "send");
        input.getActionMap()
                .put(
                        "send",
                        new javax.swing.AbstractAction() {
                            private static final long serialVersionUID = 1L;

                            @Override
                            public void actionPerformed(java.awt.event.ActionEvent e) {
                                send();
                            }
                        });
        input.getInputMap().put(KeyStroke.getKeyStroke("shift ENTER"), "insert-break");
        attachmentController = buildAttachmentController(input);
        attachmentController.installInputActions();
        input.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));

        // Composer layout: a "+" attaches at the bottom-left; the send button sits at the
        // bottom-right and is swapped in place for a stop button while a turn streams, so the two
        // share one slot.
        attachButton =
                iconButton(
                        icon(Glyph.PLUS, 22, c -> ChatPalette.forComponent(c).icon, null),
                        "Attach files or images");
        attachButton.addActionListener(e -> attachmentController.chooseFiles());
        sendButton = iconButton(
                icon(Glyph.SEND, 26, c -> ChatPalette.forComponent(c).sendIcon,
                        c -> ChatPalette.forComponent(c).sendFill),
                "Send (Enter)");
        sendButton.addActionListener(e -> send());
        stopButton = iconButton(
                icon(Glyph.STOP, 26, c -> ChatPalette.forComponent(c).stopIcon,
                        c -> ChatPalette.forComponent(c).stopFill),
                "Stop");
        stopButton.addActionListener(e -> stop());
        stopButton.setVisible(false); // only shown (in the send slot) while a turn is running

        JPanel sendSlot = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        sendSlot.setOpaque(false);
        sendSlot.add(sendButton);
        sendSlot.add(stopButton);

        // Fill the gap between "+" and Send with status and working state on the left and tokens on
        // the right. GridBagLayout keeps the short labels vertically centered in the row.
        JPanel leftStatus = new JPanel(new java.awt.GridBagLayout());
        leftStatus.setOpaque(false);
        java.awt.GridBagConstraints gbc = new java.awt.GridBagConstraints();
        gbc.gridy = 0;
        gbc.anchor = java.awt.GridBagConstraints.CENTER;
        gbc.insets = new Insets(0, 0, 0, 12);
        leftStatus.add(statusLabel, gbc);
        gbc.insets = new Insets(0, 0, 0, 0);
        leftStatus.add(workingLabel, gbc);

        JPanel middleInfo = new JPanel(new BorderLayout(8, 0));
        middleInfo.setOpaque(false);
        middleInfo.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
        middleInfo.add(leftStatus, BorderLayout.WEST);
        middleInfo.add(usageLabel, BorderLayout.EAST);

        // Right cluster: the Provider + Model pickers sit just to the LEFT of the send/stop button.
        JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        east.setOpaque(false);
        east.add(providerControls);
        east.add(sendSlot);

        JPanel controlRow = new JPanel(new BorderLayout());
        controlRow.setOpaque(false);
        controlRow.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 2));
        controlRow.add(attachButton, BorderLayout.WEST);
        controlRow.add(middleInfo, BorderLayout.CENTER);
        controlRow.add(east, BorderLayout.EAST);

        JScrollPane inputScroll =
                new JScrollPane(
                        input,
                        JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                        JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        inputScroll.setBorder(BorderFactory.createEmptyBorder());

        JPanel inputPanel = new JPanel(new BorderLayout(0, 2));
        inputPanel.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(ChatPalette.forComponent(this).border),
                        BorderFactory.createEmptyBorder(4, 4, 4, 4)));
        inputPanel.add(inputScroll, BorderLayout.CENTER);
        inputPanel.add(controlRow, BorderLayout.SOUTH);

        promptBar = new AssistantPromptBar(
                p -> {
                    McpServerController c = controller();
                    if (c == null || turnController == null || p == null
                            || p.type() == null || !p.type().startsWith("assistant:")
                            || p.clientId() == null) {
                        return false;
                    }
                    return p.clientId().equals(
                            c.assistantClientId(turnController.conversationId()));
                },
                () -> disposed,
                this::updateRevokeGrantsButton,
                this::appendChoiceQuestionToTranscript,
                this::appendChoiceAnswerToTranscript);
        revokeGrantsButton = new JButton("Revoke temporary grants");
        revokeGrantsButton.setVisible(false);
        revokeGrantsButton.setFocusable(false);
        revokeGrantsButton.addActionListener(e -> {
            McpServerController c = controller();
            if (c != null && turnController != null) {
                c.revokeAssistantSessionGrants(
                        c.assistantClientId(turnController.conversationId()),
                        "revoked via assistant toolbar");
            }
            updateRevokeGrantsButton();
        });
        grantBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 2));
        grantBar.setOpaque(false);
        grantBar.add(revokeGrantsButton);
        grantBar.setVisible(false);
        JPanel promptContainer = new JPanel(new BorderLayout(0, 4));
        promptContainer.setOpaque(false);
        promptContainer.add(promptBar, BorderLayout.CENTER);
        promptContainer.add(grantBar, BorderLayout.SOUTH);

        JPanel bar = new JPanel(new BorderLayout(0, 4));
        bar.add(promptContainer, BorderLayout.NORTH);
        bar.add(inputPanel, BorderLayout.CENTER);
        return bar;
    }

    private void appendChoiceQuestionToTranscript(String question) {
        if (transcript == null || question == null || question.isBlank()) {
            return;
        }
        transcript.appendChoiceQuestion(question);
        if (turnController != null) {
            turnController.recordChoiceQuestion(question);
        }
    }

    private void appendChoiceAnswerToTranscript(
            io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.ChoiceResponse response) {
        if (transcript == null || response == null) {
            return;
        }
        String rendered = formatChoiceResponse(response);
        transcript.appendChoiceAnswer("> " + rendered);
        if (turnController != null) {
            turnController.recordChoiceAnswer(rendered);
        }
    }

    static String formatChoiceResponse(
            io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.ChoiceResponse response) {
        if (response == null) {
            return "(answered: false)";
        }
        if (!response.answered()) {
            String reason = response.reason() != null && !response.reason().isBlank()
                    ? response.reason() : "cancelled";
            return "(answered: false, reason: " + reason + ")";
        }
        if (response.customText() != null) {
            return response.customText() + " (selected_id: " + response.selectedId() + ")";
        }
        String label = response.selectedLabel() != null ? response.selectedLabel() : "";
        String id = response.selectedId() != null ? response.selectedId() : "";
        if (label.isBlank()) {
            return "(selected_id: " + id + ")";
        }
        if (id.isBlank()) {
            return label;
        }
        return label + " (selected_id: " + id + ")";
    }

    private void updateRevokeGrantsButton() {
        if (revokeGrantsButton == null) {
            return;
        }
        McpServerController c = controller();
        io.github.hakjuoh.protege_mcp.tools.AssistantGrantStore grants =
                c != null ? c.assistantGrants() : null;
        boolean hasGrants = grants != null && turnController != null
                && !grants.listActiveGrants(
                        c.assistantClientId(turnController.conversationId())).isEmpty();
        revokeGrantsButton.setVisible(hasGrants);
        if (grantBar != null) {
            grantBar.setVisible(hasGrants);
        }
    }

    /** Connects attachment errors to this transcript; package-private for headless wiring tests. */
    ChatAttachmentController buildAttachmentController(JTextArea composer) {
        return new ChatAttachmentController(composer, this, message -> append(Kind.ERROR, message));
    }

    private ChatTurnController buildTurnController() {
        return new ChatTurnController(
                new ChatTurnController.Host() {
                    @Override
                    public void append(Kind kind, String text) {
                        ChatView.this.append(kind, text);
                    }

                    @Override
                    public void appendToolActivity(ToolActivity activity) {
                        transcript.appendToolActivity(activity);
                    }

                    @Override
                    public void closeAssistantSegment(boolean offerCopy) {
                        transcript.closeAssistantSegment(offerCopy);
                    }

                    @Override
                    public boolean isTranscriptAtLineStart() {
                        return transcript.isAtLineStart();
                    }

                    @Override
                    public void showUsage(ChatUsage usage, boolean pending) {
                        usageLabel.setText(
                                pending ? "tokens: …" : usage == null ? " " : formatUsage(usage));
                    }

                    @Override
                    public void showWorkingSeconds(long seconds) {
                        workingLabel.setText(seconds < 0 ? " " : "● running   " + seconds + "s");
                    }

                    @Override
                    public void setTurnRunning(boolean running) {
                        setInputEnabled(!running);
                        showStop(running);
                        if (!running) {
                            requestPolicyRefresh();
                        }
                    }

                    @Override
                    public void finishTurnAttachments() {
                        attachmentController.finishTurn();
                    }

                    @Override
                    public void focusComposer() {
                        Component focusOwner = java.awt.KeyboardFocusManager
                                .getCurrentKeyboardFocusManager().getFocusOwner();
                        if (shouldRestoreComposerFocus(focusOwner, ChatView.this)) {
                            input.requestFocusInWindow();
                        }
                    }
                });
    }

    /**
     * Restore focus to the composer after a turn finishes only if focus is absent or already inside
     * the chat view, so finishing a long turn never steals keystrokes from another Protégé view.
     */
    static boolean shouldRestoreComposerFocus(Component focusOwner, Component chatView) {
        return focusOwner == null
                || (chatView != null && SwingUtilities.isDescendingFrom(focusOwner, chatView));
    }

    /** Show the stop button in the send slot while a turn runs; restore send when idle. */
    private void showStop(boolean running) {
        if (sendButton != null) {
            sendButton.setVisible(!running);
        }
        if (stopButton != null) {
            stopButton.setVisible(running);
            stopButton.setEnabled(running);
            Component slot = stopButton.getParent();
            if (slot != null) {
                slot.revalidate();
                slot.repaint();
            }
        }
    }

    /** The opening transcript line: the usage hint, or the install hint when no CLI is present. */
    private void showIntro() {
        append(Kind.SYSTEM, Providers.available().isEmpty() ? NO_CLI : INTRO);
    }

    // ------------------------------------------------------------------ provider / model

    private void onProviderChanged(ChatProvider provider) {
        String sessionId = turnController.sessionId(provider.id());
        append(
                Kind.SYSTEM,
                "Provider: "
                        + provider.displayName()
                        + (sessionId != null && !sessionId.isBlank()
                                ? " — its CLI session will resume; missed turns will be handed"
                                        + " off.\n"
                                : " — joining the shared conversation; prior turns will be handed"
                                        + " off.\n"));
    }

    private void onModelChanged(String displayName) {
        String sessionId = selectedSessionId();
        append(
                Kind.SYSTEM,
                "Model: "
                        + displayName
                        + (sessionId == null || sessionId.isBlank()
                                ? ".\n"
                                : " — continuing this provider's conversation.\n"));
    }

    private void onReasoningEffortChanged(String displayName) {
        String sessionId = selectedSessionId();
        append(
                Kind.SYSTEM,
                "Reasoning effort: "
                        + displayName
                        + (sessionId == null || sessionId.isBlank()
                                ? ".\n"
                                : " — continuing this provider's conversation.\n"));
    }

    private ChatProvider currentProvider() {
        return providerControls == null ? null : providerControls.selectedProvider();
    }

    private String selectedSessionId() {
        ChatProvider provider = currentProvider();
        return provider == null || turnController == null
                ? null
                : turnController.sessionId(provider.id());
    }

    private void startNewConversation(boolean clearTranscript) {
        // Don't reset/clear underneath a streaming turn (the controls are disabled then, but guard
        // anyway).
        if (turnController.isRunning()) {
            return;
        }
        if (promptBar != null) {
            promptBar.cancelAllPending();
        }
        McpServerController c = controller();
        if (c != null && turnController != null) {
            c.revokeAssistantSessionGrants(
                    c.assistantClientId(turnController.conversationId()),
                    "new conversation");
        }
        turnController.clearConversation();
        updateRevokeGrantsButton();
        if (clearTranscript) {
            transcript.resetTranscript();
            usageLabel.setText(" ");
            attachmentController.resetConversation();
            showIntro();
            ChatProvider provider = currentProvider();
            if (provider != null) {
                append(
                        Kind.SYSTEM,
                        "Provider: " + provider.displayName() + " — new shared conversation.\n");
            }
        }
    }

    // ------------------------------------------------------------------ send / stop

    private void send() {
        if (turnController.isRunning()) {
            return;
        }
        String prompt = input.getText().trim();
        if (prompt.isEmpty()) {
            return;
        }
        ChatProvider provider = currentProvider();
        if (provider == null) {
            append(Kind.ERROR, "Select a provider first.\n");
            return;
        }
        McpServerController controller = controller();
        if (controller == null) {
            append(
                    Kind.ERROR,
                    "MCP server is not available in this window; cannot reach the ontology.\n");
            return;
        }
        if (!controller.isRunning() && controller.isUserStopped()) {
            // The user pressed Stop in the MCP Server view: the lazy start below must not override
            // that, so refuse here — before the prompt is consumed — with the way back spelled out.
            // (McpBoot.ensureStarted enforces the same latch for a Stop racing this check.)
            append(
                    Kind.ERROR,
                    "The MCP server in this window is stopped. "
                            + "Press Start in the MCP Server view to use the assistant again.\n");
            return;
        }

        if (promptBar != null) {
            controller.registerInteractivePromptGateway(promptBar);
        }
        ChatAttachmentController.TurnAttachments preparedAttachments =
                attachmentController.beginTurn(prompt);
        input.setText("");
        boolean reasoningOn = showThinking != null && showThinking.isSelected();
        io.github.hakjuoh.protege_mcp.core.auth.ToolProfile selectedPreset =
                selectedAssistantProfile(controller);
        turnController.start(
                new ChatTurnController.StartRequest(
                        provider,
                        controller,
                        prompt,
                        providerControls.selectedModel(),
                        providerControls.selectedReasoningEffort(),
                        reasoningOn,
                        preparedAttachments.attachments(),
                        preparedAttachments.droppedCount(),
                        selectedPreset));
    }

    private void stop() {
        turnController.stop();
        if (promptBar != null) {
            promptBar.cancelAllPending();
        }
    }

    private static String formatUsage(ChatUsage u) {
        return io.github.hakjuoh.protege_mcp.chat.ChatText.formatUsage(u);
    }

    // ------------------------------------------------------------------ transcript rendering (EDT)

    private void append(Kind kind, String text) {
        transcript.append(kind, text);
    }

    // ------------------------------------------------------------------ status / lifecycle

    private McpServerController controller() {
        return McpServerRegistry.get(getOWLEditorKit());
    }

    private void refreshStatus() {
        McpServerController c = controller();
        // Kept compact: the strip shares the composer's bottom row with the Provider/Model pickers.
        // Provider data-egress details live in Preferences and the manual rather than a blocking
        // dialog.
        String server;
        if (c == null) {
            server = "server: n/a";
        } else if (c.isRunning()) {
            server = "server: running";
        } else {
            server = "server: stopped";
        }
        String mode;
        if (c == null) {
            mode = "";
        } else if (c.isReadOnly()) {
            mode = "  ·  read-only";
        } else if (c.isConfirmWrites()) {
            mode = "  ·  confirm-each";
        } else {
            mode = "  ·  writable";
        }
        if (c != null && c.isRunning() && promptBar != null) {
            c.registerInteractivePromptGateway(promptBar);
        }
        updateRevokeGrantsButton();
        statusLabel.setText(server + mode);
        statusLabel.setToolTipText(
                "MCP server status and edit mode · prompts/attachments go to your model "
                        + "provider via the CLI");
        if (confirmEdits != null && c != null) {
            boolean live = c.isConfirmWrites();
            if (confirmEdits.isSelected() != live) {
                confirmEdits.setSelected(live);
            }
        }
    }

    private io.github.hakjuoh.protege_mcp.core.auth.ToolProfile resolveSavedOrDefaultPreset() {
        String raw = McpConfig.prefs().getString(McpConfig.KEY_CHAT_TOOL_PROFILE, "");
        if (raw != null && !raw.isBlank()) {
            try {
                return io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.parse(raw);
            } catch (IllegalArgumentException ignored) {
            }
        }
        McpConfig cfg = McpConfig.load();
        return McpConfig.defaultAssistantToolProfile(
                cfg.isReadOnly(), cfg.getToolProfile());
    }

    private io.github.hakjuoh.protege_mcp.core.auth.ToolProfile selectedAssistantProfile(
            McpServerController controller) {
        Object selected = profilePresetCombo == null ? null : profilePresetCombo.getSelectedItem();
        io.github.hakjuoh.protege_mcp.core.auth.ToolProfile requested = selected != null
                ? io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.fromConfig(selected.toString())
                : resolveSavedOrDefaultPreset();
        io.github.hakjuoh.protege_mcp.core.auth.ToolProfile ceiling = controller != null
                ? controller.getConfiguredToolProfile() : McpConfig.load().getToolProfile();
        return McpConfig.clampProfileToCeiling(requested, ceiling);
    }

    /** Enable/disable every control that mutates conversation state (everything but Stop). */
    private void setInputEnabled(boolean enabled) {
        for (Component comp : new Component[] {sendButton, attachButton, input, newChatButton,
                profilePresetCombo}) {
            if (comp != null) {
                comp.setEnabled(enabled);
            }
        }
        if (providerControls != null) {
            providerControls.setControlsEnabled(enabled);
        }
    }

    private void setProjectExplorerVisible(boolean visible) {
        if (projectExplorer == null || workspaceSplit == null) return;
        projectExplorer.setVisible(visible);
        workspaceSplit.setDividerSize(visible ? 6 : 0);
        if (visible) {
            int preferred = Math.max(210, projectExplorer.getPreferredSize().width);
            workspaceSplit.setDividerLocation(preferred);
            resizeProjectHeader(preferred);
        } else {
            workspaceSplit.setDividerLocation(0);
        }
        if (projectExplorerButton != null) projectExplorerButton.setVisible(!visible);
        if (projectHeaderBar != null) projectHeaderBar.setVisible(visible);
        McpConfig.prefs().putBoolean("chat.project_explorer.visible", visible);
        revalidate();
        repaint();
    }

    private void resizeProjectHeader(int width) {
        if (projectHeaderBar == null || width <= 0) return;
        Dimension current = projectHeaderBar.getPreferredSize();
        projectHeaderBar.setPreferredSize(new Dimension(Math.max(210, width), current.height));
        projectHeaderBar.revalidate();
    }

    private synchronized OntologyOpenController ontologyOpenController() {
        if (ontologyOpenController == null) {
            ontologyOpenController = buildOntologyOpenController();
        }
        return ontologyOpenController;
    }

    private OntologyOpenController buildOntologyOpenController() {
        return new OntologyOpenController(new OntologyOpenController.Host() {
            @Override
            public Component dialogParent() {
                return ChatView.this;
            }

            @Override
            public boolean isDisposed() {
                return disposed;
            }

            @Override
            public OWLModelManager modelManager() {
                return ChatView.this.modelManager();
            }

            @Override
            public OWLWorkspace workspace() {
                return getOWLWorkspace();
            }

            @Override
            public ExecutorService fallbackOpenerExecutor() {
                return policyLoader;
            }

            @Override
            public Set<Path> openingOntologyPaths() {
                return openingOntologyPaths;
            }

            @Override
            public ProjectPolicy currentSnapshotPolicy() {
                return policyBadgeController().currentValidPolicy();
            }

            @Override
            public void requestPolicyRefresh() {
                ChatView.this.requestPolicyRefresh();
            }

            @Override
            public void openPolicyFile(Path policyPath) {
                policyBadgeController().openPolicyFile(policyPath);
            }

            @Override
            public BiPredicate<Path, String> duplicateOntologySwitchPrompter() {
                return duplicateOntologySwitchPrompter;
            }

            @Override
            public BiPredicate<Path, List<UiOntologyImportResolver.LocalImportMatch>>
                    localImportCatalogPrompter() {
                return localImportCatalogPrompter;
            }

            @Override
            public Function<RemoteImportPrompt, List<String>> remoteImportAccessPrompter() {
                return remoteImportAccessPrompter;
            }

            @Override
            public BiPredicate<Path, List<UiOntologyImportResolver.FailedImport>>
                    openWithoutFailedImportsPrompter() {
                return openWithoutFailedImportsPrompter;
            }

            @Override
            public Function<Path, OpenProgressHandle> openProgressFactory() {
                return openProgressFactory;
            }

            @Override
            public RemoteImportDownloader remoteImportDownloader() {
                return remoteImportDownloader;
            }

            @Override
            public BiConsumer<Path, String> openOntologyErrorReporter() {
                return openOntologyErrorReporter;
            }
        });
    }

    private synchronized PolicyBadgeController policyBadgeController() {
        if (policyBadgeController == null) {
            policyBadgeController = buildPolicyBadgeController();
        }
        return policyBadgeController;
    }

    private PolicyBadgeController buildPolicyBadgeController() {
        return new PolicyBadgeController(new PolicyBadgeController.Host() {
            @Override
            public Component dialogParent() {
                return ChatView.this;
            }

            @Override
            public boolean isDisposed() {
                return disposed;
            }

            @Override
            public OWLModelManager modelManager() {
                return ChatView.this.modelManager();
            }

            @Override
            public OWLWorkspace workspace() {
                return getOWLWorkspace();
            }

            @Override
            public JButton policyStatusBadge() {
                return policyStatusBadge;
            }

            @Override
            public JButton policySyncButton() {
                return policySyncButton;
            }

            @Override
            public ProjectExplorerPanel projectExplorer() {
                return projectExplorer;
            }

            @Override
            public ExecutorService policyLoader() {
                return policyLoader;
            }

            @Override
            public GenerationGuard policyRefreshGeneration() {
                return policyRefreshGeneration;
            }

            @Override
            public GenerationGuard policySelectionEpoch() {
                return policySelectionEpoch;
            }

            @Override
            public PolicyBadgeSnapshot policySnapshot() {
                return policySnapshot;
            }

            @Override
            public void setPolicySnapshot(PolicyBadgeSnapshot snapshot) {
                policySnapshot = snapshot;
            }

            @Override
            public Consumer<Path> policyEditorOpener() {
                return policyEditorOpener;
            }
        });
    }

    void openProjectFile(ProjectWorkspaceSnapshot.ProjectFile file) {
        ontologyOpenController().openProjectFile(file);
    }

    static String formatFailedRemoteDownloadsPrompt(
            Path documentPath, UiOntologyImportResolver.BatchDownloadResult result) {
        return OntologyOpenController.formatFailedRemoteDownloadsPrompt(documentPath, result);
    }

    static String formatLocalImportCatalogPrompt(
            Path documentPath, List<UiOntologyImportResolver.LocalImportMatch> matches) {
        return OntologyOpenController.formatLocalImportCatalogPrompt(documentPath, matches);
    }

    static String formatRemoteImportAccessPrompt(RemoteImportPrompt prompt) {
        return OntologyOpenController.formatRemoteImportAccessPrompt(prompt);
    }

    /** Same file, even when one path keeps a symlink component (e.g. /tmp) that the other has resolved. */
    static boolean sameDocument(Path first, Path second) {
        return OntologyOpenController.sameDocument(first, second);
    }

    static String formatOpenOntologyError(Path path, String message) {
        return OntologyOpenController.formatOpenOntologyError(path, message);
    }

    static boolean canOpenProjectFile(ProjectWorkspaceSnapshot.ProjectFile file) {
        return OntologyOpenController.canOpenProjectFile(file);
    }

    static Path secureProjectSavePath(Path projectRoot, Path selected) throws IOException {
        return OntologyOpenController.secureProjectSavePath(projectRoot, selected);
    }

    ProjectExplorerPanel.Listener buildProjectExplorerListener() {
        return new ProjectExplorerPanel.Listener() {
            @Override public void closeRequested() { setProjectExplorerVisible(false); }
            @Override public void activateOntology(OWLOntology ontology) {
                activateOntologyFromExplorer(ontology);
            }
            @Override public void saveOntologyIntoProject(OWLOntology ontology, Path projectRoot) {
                ontologyOpenController().saveExternalOntologyIntoProject(ontology, projectRoot);
            }
            @Override public void openFile(ProjectWorkspaceSnapshot.ProjectFile file) {
                openProjectFile(file);
            }
            @Override public void addToPolicy(ProjectWorkspaceSnapshot.ProjectFile file) {
                policyBadgeController().changePolicyMembership(file, true);
            }
            @Override public void removeFromPolicy(ProjectWorkspaceSnapshot.ProjectFile file) {
                policyBadgeController().changePolicyMembership(file, false);
            }
            @Override public boolean canOpenFile(ProjectWorkspaceSnapshot.ProjectFile file) {
                return canOpenProjectFile(file);
            }
            @Override public boolean canEditMembership() {
                return policyBadgeController().canEditMembership();
            }
        };
    }

    static String formatPolicySyncPreview(ProjectPolicyRegistrySync.Preview preview, Path target) {
        return PolicyBadgeController.formatPolicySyncPreview(preview, target);
    }

    private boolean isCurrentPolicySnapshot(PolicyBadgeSnapshot expected) {
        return policyBadgeController().isCurrentPolicySnapshot(expected);
    }

    private void updatePolicySyncButton() {
        policyBadgeController().updatePolicySyncButton();
    }

    private void activateOntologyFromExplorer(OWLOntology ontology) {
        if (ontology == null) return;
        OWLModelManager mm = getOWLModelManager();
        if (mm == null) return;
        ActiveOntologyEvents.activate(mm, ontology);
    }

    private void announceActiveOntologyChange() {
        OWLModelManager manager = getOWLModelManager();
        OWLOntology active = manager == null ? null : manager.getActiveOntology();
        if (activeOntologyEvents == null) activeOntologyEvents = new ActiveOntologyEvents(null);
        if (!activeOntologyEvents.observe(active)) return;
        append(Kind.SYSTEM, "Active ontology switched to: "
                + formatOntologyLabel(manager, active) + "\n");
    }

    void refreshOntologySelectorAndPolicy() {
        requestPolicyRefresh();
    }

    private void requestPolicyRefresh() {
        policyBadgeController().requestPolicyRefresh();
    }

    private void invalidatePolicySelection() {
        policyBadgeController().invalidatePolicySelection();
    }

    static String buildPolicyTooltip(Path docPath, String ontologyIri, ProjectPolicy policy) {
        return PolicyBadgeController.buildPolicyTooltip(docPath, ontologyIri, policy);
    }

    static String buildPolicyTooltip(Path docPath, String ontologyIri, ProjectPolicy policy,
            List<PolicyIssue> ownerIssues) {
        return PolicyBadgeController.buildPolicyTooltip(docPath, ontologyIri, policy, ownerIssues);
    }

    static String escapeHtml(Object value) {
        return PolicyBadgeController.escapeHtml(value);
    }

    static List<String> getInstalledReasoners(OWLModelManager mm) {
        return PolicyBadgeController.getInstalledReasoners(mm);
    }

    static String currentReasonerName(OWLModelManager mm) {
        return PolicyBadgeController.currentReasonerName(mm);
    }

    static String formatOntologyLabel(OWLModelManager mm, OWLOntology o) {
        if (o == null) {
            return "None";
        }
        OWLOntologyID id = o.getOntologyID();
        String ontologyIri = !id.isAnonymous() && id.getOntologyIRI().isPresent()
                ? id.getOntologyIRI().get().toString() : null;
        String local = ontologyIri != null ? WriteTools.localName(ontologyIri) : "";

        File docFile = null;
        if (mm != null && mm.getOWLOntologyManager() != null) {
            IRI docIri = mm.getOWLOntologyManager().getOntologyDocumentIRI(o);
            if (docIri != null) {
                docFile = SidecarPaths.toFile(docIri);
            }
        }

        if (docFile != null && docFile.exists()) {
            String fileName = docFile.getName();
            File parent = docFile.getParentFile();
            String parentDir = parent != null ? parent.getName() : "";
            String location = parentDir.isEmpty() ? fileName : parentDir + " / " + fileName;
            if (ontologyIri != null) {
                String shortName = !local.isEmpty() ? local : ontologyIri;
                return location + " (" + shortName + ")";
            }
            return location + " (anonymous)";
        }

        // Unsaved / In-memory ontology
        String name = ontologyIri != null ? (!local.isEmpty() ? local : ontologyIri) : "Anonymous Ontology";
        return "[Unsaved] " + name + " · In-memory";
    }

    static String formatPolicyBadge(OWLModelManager mm, OWLOntology active) {
        return PolicyBadgeController.formatPolicyBadge(mm, active);
    }

    static String formatPolicyBadgeWithIssues(ProjectPolicy policy,
            List<PolicyIssue> ownerIssues) {
        return PolicyBadgeController.formatPolicyBadgeWithIssues(policy, ownerIssues);
    }

    record PolicyBadgeSnapshot(
            Path activeDocument,
            Path policyAnchorDocument,
            String ontologyIri,
            ProjectPolicy policy,
            List<PolicyIssue> ownerIssues,
            boolean synchronizationRequired,
            List<String> omittedBindings,
            List<ProjectPolicyRegistrySync.WorkspaceDocument> workspaceDocuments,
            String badge,
            String tooltip,
            long selectionEpoch) {}

    @Override
    protected void disposeOWLView() {
        disposed = true;
        if (policyBadgeController != null) {
            policyBadgeController.dispose();
        }
        if (ontologyOpenController != null) {
            ontologyOpenController.dispose();
        }
        if (policyRefreshGeneration != null) {
            policyRefreshGeneration.invalidate();
        }
        policySnapshot = null;
        if (policyLoader != null) {
            policyLoader.shutdownNow();
            policyLoader = null;
        }
        if (modelManagerListener != null && getOWLModelManager() != null) {
            getOWLModelManager().removeListener(modelManagerListener);
            modelManagerListener = null;
        }
        // First, so a catalog saved during teardown cannot rebuild pickers being dismantled.
        if (providerControls != null) {
            providerControls.stopFollowingCatalogEdits();
        }
        if (statusTimer != null) {
            statusTimer.stop();
            statusTimer = null;
        }
        if (turnController != null) {
            turnController.dispose();
        }
        if (promptBar != null) {
            promptBar.cancelAllPending();
        }
        McpServerController c = controller();
        if (c != null) {
            if (promptBar != null) {
                c.unregisterInteractivePromptGateway(promptBar);
            }
            if (turnController != null) {
                c.revokeAssistantSessionGrants(
                        c.assistantClientId(turnController.conversationId()),
                        "chat view disposed");
            }
        }
        if (attachmentController != null) {
            attachmentController.dispose();
        }
    }
}
