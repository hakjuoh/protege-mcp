package io.github.hakjuoh.protege_mcp.ui;

import static io.github.hakjuoh.protege_mcp.ui.ChatIcons.icon;

import io.github.hakjuoh.protege_mcp.external.ProviderConfigurationEvents;
import io.github.hakjuoh.protege_mcp.external.ProviderConfigurationStore;
import io.github.hakjuoh.protege_mcp.external.ProviderFailure;
import io.github.hakjuoh.protege_mcp.external.ProviderOwnerConfig;
import io.github.hakjuoh.protege_mcp.external.ProviderPolicyBindings;
import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyEditorService;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyMembershipService;
import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyRegistrySync;
import io.github.hakjuoh.protege_mcp.tools.SidecarPaths;
import io.github.hakjuoh.protege_mcp.ui.ChatIcons.Glyph;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.OWLWorkspace;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;

import java.awt.Component;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

import javax.swing.JButton;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;

/**
 * Owns project policy discovery, background badge/explorer refreshes, project-root filesystem
 * watching, policy membership edits, and preference-to-policy synchronization workflows for
 * {@link ChatView}.
 *
 * <p>All filesystem discovery, validation, and policy writes run off the EDT on the view's
 * single-thread policy loader; generation and selection-epoch guards ensure stale completions
 * never overwrite newer workspace state.
 */
final class PolicyBadgeController {

    interface Host {
        Component dialogParent();

        boolean isDisposed();

        OWLModelManager modelManager();

        OWLWorkspace workspace();

        JButton policyStatusBadge();

        JButton policySyncButton();

        ProjectExplorerPanel projectExplorer();

        ExecutorService policyLoader();

        GenerationGuard policyRefreshGeneration();

        GenerationGuard policySelectionEpoch();

        ChatView.PolicyBadgeSnapshot policySnapshot();

        void setPolicySnapshot(ChatView.PolicyBadgeSnapshot snapshot);

        Consumer<Path> policyEditorOpener();
    }

    private record OwnerPolicyState(
            List<PolicyIssue> issues,
            boolean synchronizationRequired,
            List<String> omittedBindings) {}

    private final Host host;
    private volatile RecursiveProjectWatcher projectWatcher;
    private volatile Path watchedProjectRoot;
    private volatile Path governingPolicyPath;
    private volatile boolean policySyncBusy;
    private final Runnable providerConfigurationListener = this::requestPolicyRefresh;

    PolicyBadgeController(Host host) {
        this.host = Objects.requireNonNull(host, "host");
    }

    void start() {
        ProviderConfigurationEvents.addChangeListener(providerConfigurationListener);
    }

    void dispose() {
        RecursiveProjectWatcher watcher = projectWatcher;
        if (watcher != null) {
            watcher.close();
            projectWatcher = null;
        }
        watchedProjectRoot = null;
        governingPolicyPath = null;
        ProviderConfigurationEvents.removeChangeListener(providerConfigurationListener);
        GenerationGuard refreshGuard = host.policyRefreshGeneration();
        if (refreshGuard != null) {
            refreshGuard.invalidate();
        }
        host.setPolicySnapshot(null);
    }

    boolean canEditMembership() {
        ChatView.PolicyBadgeSnapshot snapshot = host.policySnapshot();
        return !policySyncBusy && isCurrentPolicySnapshot(snapshot)
                && snapshot.policy().valid();
    }

    ProjectPolicy currentValidPolicy() {
        ChatView.PolicyBadgeSnapshot snapshot = host.policySnapshot();
        return snapshot != null && isCurrentPolicySnapshot(snapshot) ? snapshot.policy() : null;
    }

    void changePolicyMembership(ProjectWorkspaceSnapshot.ProjectFile file, boolean included) {
        ChatView.PolicyBadgeSnapshot snapshot = host.policySnapshot();
        if (!isCurrentPolicySnapshot(snapshot)) {
            requestPolicyRefresh();
            return;
        }
        if (!snapshot.policy().loaded() || !snapshot.policy().valid()) {
            JOptionPane.showMessageDialog(host.dialogParent(),
                    "File membership requires a valid project policy. Create or update the "
                            + "project policy first.",
                    "Project Policy", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        ExecutorService loader = host.policyLoader();
        if (loader == null || loader.isShutdown()) {
            return;
        }
        String ontologyIri = file.loadedOntology() != null
                && file.loadedOntology().getOntologyID().getOntologyIRI().isPresent()
                ? file.loadedOntology().getOntologyID().getOntologyIRI().get().toString() : null;
        setPolicySyncBusy(true, included ? "Adding…" : "Removing…");
        loader.execute(() -> {
            try {
                ProjectPolicyMembershipService.setMembership(snapshot.policy(), file.path(),
                        ontologyIri, included);
                SwingUtilities.invokeLater(() -> {
                    if (host.isDisposed()) {
                        return;
                    }
                    setPolicySyncBusy(false, null);
                    requestPolicyRefresh();
                });
            } catch (IOException | IllegalArgumentException failure) {
                SwingUtilities.invokeLater(() -> {
                    if (!host.isDisposed()) {
                        finishPolicySyncFailure(failure.getMessage());
                    }
                });
            }
        });
    }

    void onPolicyBadgeClicked() {
        ChatView.PolicyBadgeSnapshot snapshot = host.policySnapshot();
        if (snapshot == null) {
            requestPolicyRefresh();
            JOptionPane.showMessageDialog(host.dialogParent(),
                    "Project policy status is still loading.",
                    "Project Policy Details",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Path targetPath = snapshot.policy().loaded() && snapshot.policy().path() != null
                ? snapshot.policy().path()
                : ProjectPolicyEditorService.defaultPolicyPath(snapshot.policyAnchorDocument());
        Consumer<Path> customOpener = host.policyEditorOpener();
        if (customOpener != null && targetPath != null) {
            customOpener.accept(targetPath);
            return;
        }
        openPolicyEditor(targetPath);
    }

    void openPolicyFile(Path policyPath) {
        Consumer<Path> customOpener = host.policyEditorOpener();
        if (customOpener != null) {
            customOpener.accept(policyPath);
        } else {
            openPolicyEditor(policyPath);
        }
    }

    void openPolicyEditor(Path policyPath) {
        ChatView.PolicyBadgeSnapshot snapshot = host.policySnapshot();
        Path anchorDoc = snapshot != null ? snapshot.policyAnchorDocument() : null;
        String ontologyIri = snapshot != null ? snapshot.ontologyIri() : null;
        OWLModelManager mm = host.modelManager();
        List<String> reasoners = mm != null ? List.copyOf(getInstalledReasoners(mm)) : List.of();
        String selectedReasoner = currentReasonerName(mm);
        PolicyDetailsDialog.showEditor(
                host.dialogParent(),
                policyPath,
                anchorDoc,
                ontologyIri,
                reasoners,
                selectedReasoner,
                this::requestPolicyRefresh,
                this::onSyncPolicyClicked,
                () -> {
                    if (mm == null) {
                        return null;
                    }
                    try {
                        return io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory
                                .snapshot(mm.getActiveOntology());
                    } catch (RuntimeException unavailable) {
                        return null;
                    }
                });
    }

    void onSyncPolicyClicked() {
        onSyncPolicyClicked(null);
    }

    void onSyncPolicyClicked(Runnable afterSync) {
        ChatView.PolicyBadgeSnapshot snapshot = host.policySnapshot();
        if (!isCurrentPolicySnapshot(snapshot)) {
            requestPolicyRefresh();
            return;
        }
        if (!snapshot.synchronizationRequired()) {
            JOptionPane.showMessageDialog(host.dialogParent(),
                    "Project policy is already synchronized with your MCP Preferences.",
                    "Project Policy", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (snapshot.policyAnchorDocument() == null) {
            JOptionPane.showMessageDialog(host.dialogParent(),
                    "Save the active ontology to disk before creating a project policy.",
                    "Project Policy", JOptionPane.WARNING_MESSAGE);
            return;
        }
        ExecutorService loader = host.policyLoader();
        if (loader == null || loader.isShutdown()) {
            return;
        }
        OWLModelManager mm = host.modelManager();
        List<String> reasoners = List.copyOf(getInstalledReasoners(mm));
        setPolicySyncBusy(true, "Checking…");
        loader.execute(() -> {
            try {
                ProviderOwnerConfig owner = new ProviderConfigurationStore().load();
                ProjectPolicyRegistrySync.Preview preview =
                        ProjectPolicyRegistrySync.preview(snapshot.policyAnchorDocument(),
                                snapshot.ontologyIri(), reasoners, snapshot.policy(), owner,
                                snapshot.workspaceDocuments());
                SwingUtilities.invokeLater(() -> {
                    if (!isCurrentPolicySnapshot(snapshot)) {
                        if (!host.isDisposed()) {
                            setPolicySyncBusy(false, null);
                        }
                        return;
                    }
                    if (!preview.synchronizationRequired()) {
                        setPolicySyncBusy(false, null);
                        requestPolicyRefresh();
                        return;
                    }
                    confirmPolicySync(snapshot, reasoners, owner, preview, afterSync);
                });
            } catch (IOException | IllegalArgumentException failure) {
                SwingUtilities.invokeLater(() -> {
                    if (isCurrentPolicySnapshot(snapshot)) {
                        finishPolicySyncFailure(failure.getMessage());
                    } else if (!host.isDisposed()) {
                        setPolicySyncBusy(false, null);
                    }
                });
            }
        });
    }

    private void confirmPolicySync(
            ChatView.PolicyBadgeSnapshot snapshot,
            List<String> reasoners,
            ProviderOwnerConfig owner,
            ProjectPolicyRegistrySync.Preview preview,
            Runnable afterSync) {
        if (!isCurrentPolicySnapshot(snapshot)) {
            if (!host.isDisposed()) {
                setPolicySyncBusy(false, null);
            }
            return;
        }
        int choice = BoundedDialogs.showConfirmDialog(host.dialogParent(),
                formatPolicySyncPreview(preview, preview.target()),
                preview.policyExists() ? "Synchronize Project Policy"
                        : "Create Project Policy",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (choice != JOptionPane.OK_OPTION) {
            setPolicySyncBusy(false, null);
            return;
        }
        if (!isCurrentPolicySnapshot(snapshot)) {
            setPolicySyncBusy(false, null);
            requestPolicyRefresh();
            return;
        }
        ExecutorService loader = host.policyLoader();
        if (loader == null || loader.isShutdown()) {
            setPolicySyncBusy(false, null);
            return;
        }
        setPolicySyncBusy(true, preview.policyExists() ? "Syncing…" : "Creating…");
        loader.execute(() -> {
            try {
                ProjectPolicyRegistrySync.Result result = ProjectPolicyRegistrySync.apply(
                        snapshot.policyAnchorDocument(), snapshot.ontologyIri(), reasoners,
                        preview, owner);
                SwingUtilities.invokeLater(() -> {
                    if (host.isDisposed()) {
                        return;
                    }
                    requestPolicyRefresh();
                    setPolicySyncBusy(false, null);
                    if (afterSync != null) {
                        afterSync.run();
                    }
                    String action = result.created() ? "Created" : "Updated";
                    String note = result.omitted().isEmpty() ? ""
                            : "\n\nSkipped:\n • " + String.join("\n • ", result.omitted());
                    BoundedDialogs.showMessageDialog(host.dialogParent(),
                            action + " project policy:\n" + result.path() + note,
                            "Project Policy", JOptionPane.INFORMATION_MESSAGE);
                });
            } catch (IOException | IllegalArgumentException failure) {
                SwingUtilities.invokeLater(() -> {
                    if (!host.isDisposed()) {
                        finishPolicySyncFailure(failure.getMessage());
                    }
                });
            }
        });
    }

    boolean isCurrentPolicySnapshot(ChatView.PolicyBadgeSnapshot expected) {
        ChatView.PolicyBadgeSnapshot current = host.policySnapshot();
        ExecutorService loader = host.policyLoader();
        if (host.isDisposed() || expected == null || current == null
                || loader == null || loader.isShutdown()) {
            return false;
        }
        GenerationGuard epochGuard = host.policySelectionEpoch();
        long currentEpoch = epochGuard == null ? 0L : epochGuard.current();
        return expected.selectionEpoch() == currentEpoch
                && samePolicyCoordinates(expected, current);
    }

    private static boolean samePolicyCoordinates(
            ChatView.PolicyBadgeSnapshot a, ChatView.PolicyBadgeSnapshot b) {
        return Objects.equals(a.activeDocument(), b.activeDocument())
                && Objects.equals(a.policyAnchorDocument(), b.policyAnchorDocument())
                && Objects.equals(a.ontologyIri(), b.ontologyIri())
                && a.policy().loaded() == b.policy().loaded()
                && Objects.equals(a.policy().path(), b.policy().path())
                && Objects.equals(a.policy().digest(), b.policy().digest());
    }

    private void finishPolicySyncFailure(String message) {
        setPolicySyncBusy(false, null);
        BoundedDialogs.showMessageDialog(host.dialogParent(),
                message == null || message.isBlank() ? "The project policy could not be updated."
                        : message,
                "Project Policy", JOptionPane.ERROR_MESSAGE);
    }

    private void setPolicySyncBusy(boolean busy, String label) {
        JButton syncButton = host.policySyncButton();
        if (syncButton == null) {
            return;
        }
        policySyncBusy = busy;
        if (label != null) {
            syncButton.setToolTipText(label);
        }
        updatePolicySyncButton();
    }

    void updatePolicySyncButton() {
        JButton syncButton = host.policySyncButton();
        if (syncButton == null) {
            return;
        }
        ChatView.PolicyBadgeSnapshot snapshot = host.policySnapshot();
        boolean policyExists = snapshot != null && snapshot.policy().loaded();
        JButton statusBadge = host.policyStatusBadge();
        if (statusBadge != null) {
            statusBadge.setVisible(true);
        }
        syncButton.setEnabled(!host.isDisposed() && !policySyncBusy && snapshot != null
                && snapshot.synchronizationRequired());
        syncButton.setIcon(icon(policyExists ? Glyph.SYNC : Glyph.CREATE, 18,
                c -> syncButton.isEnabled()
                        ? ChatPalette.forComponent(c).accent
                        : ChatPalette.forComponent(c).iconMuted,
                null));
        syncButton.getAccessibleContext().setAccessibleName(policyExists
                ? "Synchronize project policy" : "Create project policy");
        if (!policySyncBusy) {
            if (snapshot != null && !snapshot.synchronizationRequired()) {
                syncButton.setToolTipText(snapshot.omittedBindings().isEmpty()
                        ? "Project policy already matches saved Preferences"
                        : "No applicable policy changes; " + snapshot.omittedBindings().size()
                                + " saved Preference binding(s) were skipped");
            } else {
                syncButton.setToolTipText(
                        "Create or synchronize project policy from saved Preferences");
            }
        }
    }

    /**
     * Capture the small amount of OWL UI state needed for policy resolution, then perform all
     * filesystem discovery and validation on a single daemon worker. Results are generation-gated
     * so a slower load for a previously active ontology can never overwrite the current badge.
     */
    void requestPolicyRefresh() {
        if (host.workspace() == null) {
            return;
        }
        OWLModelManager mm = host.modelManager();
        JButton statusBadge = host.policyStatusBadge();
        ExecutorService loader = host.policyLoader();
        GenerationGuard refreshGuard = host.policyRefreshGeneration();
        if (mm == null || statusBadge == null || loader == null || loader.isShutdown()
                || refreshGuard == null) {
            return;
        }
        OWLOntology active = mm.getActiveOntology();
        IRI docIri = active != null && mm.getOWLOntologyManager() != null
                ? mm.getOWLOntologyManager().getOntologyDocumentIRI(active) : null;
        File docFile = SidecarPaths.toFile(docIri);
        Path docPath = docFile != null ? docFile.toPath() : null;
        String ontologyIri = active != null && active.getOntologyID().getOntologyIRI().isPresent()
                ? active.getOntologyID().getOntologyIRI().get().toString() : null;
        List<ProjectWorkspaceService.LoadedOntology> loadedOntologies = captureLoadedOntologies(mm);
        List<String> installedReasoners = List.copyOf(getInstalledReasoners(mm));
        Path previousPolicyPath = governingPolicyPath;
        long generation = refreshGuard.next();
        GenerationGuard epochGuard = host.policySelectionEpoch();
        long selectionEpoch = epochGuard == null ? 0L : epochGuard.current();
        if (host.policySnapshot() == null) {
            updatePolicySyncButton();
            applyPolicyBadge("Policy: checking…", null);
        }

        loader.execute(() -> {
            List<ProjectWorkspaceService.LoadedOntology> resolvedOntologies =
                    resolveLoadedOntologiesOnDisk(loadedOntologies);
            ProjectPolicy policy = previousPolicyPath != null
                    && (docPath == null || !Files.isRegularFile(docPath))
                    ? ProjectPolicyLoader.load(previousPolicyPath, docPath, null, installedReasoners)
                    : ProjectPolicyLoader.load(null, docPath, null, installedReasoners);
            if (!policy.loaded() && previousPolicyPath != null
                    && Files.isRegularFile(previousPolicyPath)) {
                policy = ProjectPolicyLoader.load(
                        previousPolicyPath, docPath, null, installedReasoners);
            }
            Path policyAnchorDocument = policyAnchorDocument(policy, docPath);
            ProjectWorkspaceSnapshot builtWorkspace = new ProjectWorkspaceService().build(
                    policy, policyAnchorDocument, resolvedOntologies, active);
            RecursiveProjectWatcher watcher = projectWatcher;
            ProjectWorkspaceSnapshot workspace = builtWorkspace.withWatcherTruncated(
                    watchesRoot(watcher, builtWorkspace.projectRoot())
                            && watcher.registrationTruncated());
            DefaultMutableTreeNode prebuiltTree =
                    host.projectExplorer() == null ? null
                            : ProjectExplorerPanel.buildTreeRoot(workspace);
            OwnerPolicyState ownerState = ownerPolicyState(policy);
            List<PolicyIssue> ownerIssues = ownerState.issues();
            ChatView.PolicyBadgeSnapshot snapshot = new ChatView.PolicyBadgeSnapshot(
                    docPath, policyAnchorDocument, ontologyIri, policy, ownerIssues,
                    ownerState.synchronizationRequired(), ownerState.omittedBindings(),
                    workspaceDocuments(resolvedOntologies),
                    formatPolicyBadgeWithIssues(policy, ownerIssues),
                    buildPolicyTooltip(docPath, ontologyIri, policy, ownerIssues),
                    selectionEpoch);
            SwingUtilities.invokeLater(() -> {
                ExecutorService currentLoader = host.policyLoader();
                if (!refreshGuard.isCurrent(generation) || currentLoader == null
                        || currentLoader.isShutdown()) {
                    return;
                }
                governingPolicyPath = snapshot.policy().loaded() ? snapshot.policy().path() : null;
                host.setPolicySnapshot(snapshot);
                applyPolicyBadge(snapshot.badge(), snapshot.tooltip());
                updatePolicySyncButton();
                ProjectExplorerPanel explorer = host.projectExplorer();
                if (explorer != null) {
                    explorer.showSnapshot(workspace, prebuiltTree);
                }
                followProjectRoot(workspace.projectRoot());
            });
        });
    }

    void invalidatePolicySelection() {
        host.setPolicySnapshot(null);
        GenerationGuard epochGuard = host.policySelectionEpoch();
        if (epochGuard != null) {
            epochGuard.invalidate();
        }
        GenerationGuard refreshGuard = host.policyRefreshGeneration();
        if (refreshGuard != null) {
            refreshGuard.invalidate();
        }
        if (SwingUtilities.isEventDispatchThread()) {
            updatePolicySyncButton();
        } else {
            SwingUtilities.invokeLater(() -> {
                if (!host.isDisposed() && host.policySnapshot() == null) {
                    updatePolicySyncButton();
                }
            });
        }
    }

    private void followProjectRoot(Path root) {
        Path normalized = root == null ? null : root.toAbsolutePath().normalize();
        if (Objects.equals(normalized, watchedProjectRoot)) {
            return;
        }
        if (projectWatcher != null) {
            projectWatcher.close();
            projectWatcher = null;
        }
        watchedProjectRoot = normalized;
        ExecutorService loader = host.policyLoader();
        if (normalized == null || loader == null || loader.isShutdown()) {
            return;
        }
        loader.execute(() -> {
            if (host.isDisposed() || !Objects.equals(normalized, watchedProjectRoot)) {
                return;
            }
            if (!Files.isDirectory(normalized)) {
                SwingUtilities.invokeLater(() -> {
                    if (Objects.equals(normalized, watchedProjectRoot)) {
                        watchedProjectRoot = null;
                    }
                });
                return;
            }
            try {
                RecursiveProjectWatcher watcher = new RecursiveProjectWatcher(normalized,
                        () -> SwingUtilities.invokeLater(() -> {
                            if (!host.isDisposed()) {
                                requestPolicyRefresh();
                            }
                        }));
                SwingUtilities.invokeLater(() -> {
                    if (host.isDisposed() || !Objects.equals(normalized, watchedProjectRoot)) {
                        watcher.close();
                        return;
                    }
                    if (projectWatcher != null) {
                        projectWatcher.close();
                    }
                    projectWatcher = watcher;
                });
            } catch (IOException ignored) {
                SwingUtilities.invokeLater(() -> {
                    if (Objects.equals(normalized, watchedProjectRoot)) {
                        watchedProjectRoot = null;
                    }
                });
            }
        });
    }

    private void applyPolicyBadge(String badge, String tooltip) {
        JButton statusBadge = host.policyStatusBadge();
        if (statusBadge == null) {
            return;
        }
        if (badge.contains("Valid")) {
            statusBadge.setIcon(
                    icon(Glyph.CHECK, 17, c -> ChatPalette.forComponent(c).success, null));
        } else if (badge.contains("Warning") || badge.contains("None")
                || badge.contains("checking")) {
            statusBadge.setIcon(
                    icon(Glyph.WARNING, 17, c -> ChatPalette.forComponent(c).warning, null));
        } else {
            statusBadge.setIcon(
                    icon(Glyph.WARNING, 17, c -> ChatPalette.forComponent(c).error, null));
        }
        statusBadge.getAccessibleContext().setAccessibleName(badge);
        statusBadge.setToolTipText(tooltip != null
                ? tooltip : "Project policy status is loading in the background");
    }

    private static Path policyAnchorDocument(ProjectPolicy policy, Path activeDocument) {
        if (policy == null || !policy.loaded() || policy.projectRoot() == null) {
            return activeDocument;
        }
        if (activeDocument != null && activeDocument.toAbsolutePath().normalize()
                .startsWith(policy.projectRoot())) {
            return activeDocument;
        }
        List<Path> roots = policy.assets().get("root_artifact");
        return roots == null || roots.isEmpty() ? activeDocument : roots.get(0);
    }

    private static boolean watchesRoot(RecursiveProjectWatcher watcher, Path root) {
        if (watcher == null || root == null) {
            return false;
        }
        try {
            return watcher.root().equals(root.toRealPath());
        } catch (IOException unavailable) {
            return false;
        }
    }

    private static List<ProjectWorkspaceService.LoadedOntology> captureLoadedOntologies(
            OWLModelManager mm) {
        if (mm == null || mm.getOWLOntologyManager() == null) {
            return List.of();
        }
        List<ProjectWorkspaceService.LoadedOntology> result = new ArrayList<>();
        for (OWLOntology ontology : mm.getOntologies()) {
            IRI documentIri = mm.getOWLOntologyManager().getOntologyDocumentIRI(ontology);
            File local = SidecarPaths.toFile(documentIri);
            Path path = local == null ? null : local.toPath().toAbsolutePath().normalize();
            String iri = ontology.getOntologyID().getOntologyIRI().isPresent()
                    ? ontology.getOntologyID().getOntologyIRI().get().toString() : null;
            result.add(new ProjectWorkspaceService.LoadedOntology(ontology, iri,
                    documentIri == null ? null : documentIri.toString(), path,
                    false, ontology.getAxiomCount()));
        }
        return List.copyOf(result);
    }

    private static List<ProjectWorkspaceService.LoadedOntology> resolveLoadedOntologiesOnDisk(
            List<ProjectWorkspaceService.LoadedOntology> captured) {
        List<ProjectWorkspaceService.LoadedOntology> resolved = new ArrayList<>(captured.size());
        for (ProjectWorkspaceService.LoadedOntology item : captured) {
            boolean exists = item.localPath() != null && Files.isRegularFile(item.localPath());
            resolved.add(new ProjectWorkspaceService.LoadedOntology(
                    item.ontology(), item.ontologyIri(), item.documentLocation(),
                    item.localPath(), exists, item.axiomCount()));
        }
        return List.copyOf(resolved);
    }

    private static List<ProjectPolicyRegistrySync.WorkspaceDocument> workspaceDocuments(
            List<ProjectWorkspaceService.LoadedOntology> loaded) {
        return loaded.stream()
                .filter(item -> item.localPath() != null && item.documentExists())
                .map(item -> new ProjectPolicyRegistrySync.WorkspaceDocument(
                        item.ontologyIri(), item.localPath()))
                .toList();
    }

    private static OwnerPolicyState ownerPolicyState(ProjectPolicy policy) {
        try {
            ProviderOwnerConfig owner = new ProviderConfigurationStore().load();
            ProjectPolicyRegistrySync.SynchronizationStatus status =
                    ProjectPolicyRegistrySync.synchronizationStatus(policy, owner);
            return new OwnerPolicyState(ProviderPolicyBindings.warnings(policy, owner),
                    status.required(), status.omitted());
        } catch (ProviderFailure failure) {
            List<PolicyIssue> issues = hasProviderRows(policy)
                    ? List.of(new PolicyIssue("warning", "provider_configuration_unavailable",
                            "external_terms.providers",
                            "Owner terminology registry settings could not be read ("
                                    + failure.code()
                                    + "). Review Preferences ▸ MCP ▸ Externals."))
                    : List.of();
            return new OwnerPolicyState(issues, true, List.of());
        } catch (IllegalArgumentException invalid) {
            return new OwnerPolicyState(List.of(new PolicyIssue("warning",
                    "provider_configuration_ambiguous", "external_terms.providers",
                    invalid.getMessage())), true, List.of());
        }
    }

    private static boolean hasProviderRows(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || !policy.valid()) {
            return false;
        }
        Object external = policy.effective().get("external_terms");
        if (!(external instanceof Map<?, ?> map)) {
            return false;
        }
        Object providers = map.get("providers");
        return providers instanceof List<?> list && !list.isEmpty();
    }

    private static List<PolicyIssue> combinedIssues(ProjectPolicy policy,
            List<PolicyIssue> ownerIssues) {
        List<PolicyIssue> result = new ArrayList<>(policy.issues());
        result.addAll(ownerIssues);
        return List.copyOf(result);
    }

    static String formatPolicySyncPreview(ProjectPolicyRegistrySync.Preview preview, Path target) {
        StringBuilder message = new StringBuilder();
        if (preview.policyExists()) {
            message.append("Replace the policy's external_terms.providers with the saved ")
                    .append("Preference bindings?\n\n");
            message.append("Current policy providers: ").append(preview.currentProviderCount())
                    .append("\nConfigured providers to apply: ")
                    .append(preview.providers().size());
        } else {
            message.append("Create a valid project policy, include the saved ontology files ")
                    .append("currently loaded in Protégé, and apply the saved terminology ")
                    .append("registry bindings?\n\nLoaded ontology documents considered: ")
                    .append(preview.workspaceDocuments().size())
                    .append("\nConfigured providers: ")
                    .append(preview.providers().size());
        }
        if (!preview.omitted().isEmpty()) {
            message.append("\n\nSkipped bindings:\n • ")
                    .append(String.join("\n • ", preview.omitted()));
        }
        message.append("\n\nTarget policy:\n").append(target);
        message.append("\n\nMatching provider restrictions are preserved. Other policy ")
                .append("sections are not changed.");
        return message.toString();
    }

    static String buildPolicyTooltip(Path docPath, String ontologyIri, ProjectPolicy policy) {
        return buildPolicyTooltip(docPath, ontologyIri, policy, List.of());
    }

    static String buildPolicyTooltip(Path docPath, String ontologyIri, ProjectPolicy policy,
            List<PolicyIssue> ownerIssues) {
        StringBuilder tip = new StringBuilder("<html>");
        tip.append("<b>Active Project / Ontology:</b> ")
                .append(escapeHtml(ontologyIri != null ? ontologyIri : "(anonymous)"))
                .append("<br>");
        tip.append("<b>Document Location:</b> ");
        if (docPath != null) {
            tip.append(escapeHtml(docPath));
        } else {
            tip.append("<i>Unsaved (In-memory)</i>");
        }
        tip.append("<br>");
        if (docPath != null && docPath.getParent() != null) {
            tip.append("<b>Project Directory:</b> ")
                    .append(escapeHtml(docPath.getParent())).append("<br>");
        }
        String badge = formatPolicyBadgeWithIssues(policy, ownerIssues);
        tip.append("<b>Policy Status:</b> ").append(escapeHtml(badge)).append("<br>");
        if (policy.loaded()) {
            tip.append("<b>Policy Path:</b> ").append(escapeHtml(policy.path())).append("<br>");
            tip.append("<b>Project Root:</b> ").append(escapeHtml(policy.projectRoot()))
                    .append("<br>");
            List<PolicyIssue> issues = combinedIssues(policy, ownerIssues);
            if (!issues.isEmpty()) {
                int count = issues.size();
                tip.append("<b>Issues:</b> ").append(count)
                        .append(count == 1 ? " issue" : " issues").append("<br>");
                for (PolicyIssue issue : issues) {
                    tip.append("&nbsp;&nbsp;• [").append(escapeHtml(issue.code())).append("] ");
                    if (issue.path() != null && !issue.path().isEmpty()) {
                        tip.append("<code>").append(escapeHtml(issue.path())).append("</code>: ");
                    }
                    tip.append(escapeHtml(issue.message())).append("<br>");
                }
            }
        } else {
            tip.append("<i>No .protege-mcp/project.yaml found for this project.</i><br>");
            tip.append("Save ontology to disk and create a project policy.");
        }
        tip.append("<i>Click for full details.</i>");
        tip.append("</html>");
        return tip.toString();
    }

    static String escapeHtml(Object value) {
        if (value == null) {
            return "";
        }
        return String.valueOf(value)
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    static List<String> getInstalledReasoners(OWLModelManager mm) {
        if (mm == null) {
            return Collections.emptyList();
        }
        List<String> reasoners = new ArrayList<>();
        try {
            if (mm.getOWLReasonerManager() != null) {
                for (var info : mm.getOWLReasonerManager().getInstalledReasonerFactories()) {
                    if (info != null && info.getReasonerName() != null) {
                        reasoners.add(info.getReasonerName());
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
        return reasoners;
    }

    static String currentReasonerName(OWLModelManager mm) {
        if (mm == null) {
            return null;
        }
        try {
            return mm.getOWLReasonerManager() != null
                    ? mm.getOWLReasonerManager().getCurrentReasonerName() : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static String formatPolicyBadge(OWLModelManager mm, OWLOntology active) {
        if (mm == null || active == null) {
            return "Policy: None";
        }
        IRI docIri = mm.getOWLOntologyManager() != null
                ? mm.getOWLOntologyManager().getOntologyDocumentIRI(active) : null;
        File docFile = SidecarPaths.toFile(docIri);
        Path docPath = docFile != null ? docFile.toPath() : null;
        String ontologyIri = active.getOntologyID().getOntologyIRI().isPresent()
                ? active.getOntologyID().getOntologyIRI().get().toString() : null;
        List<String> installedReasoners = getInstalledReasoners(mm);
        ProjectPolicy policy = ProjectPolicyLoader.load(null, docPath, ontologyIri,
                installedReasoners);
        return formatPolicyBadgeWithIssues(policy, List.of());
    }

    static String formatPolicyBadgeWithIssues(ProjectPolicy policy,
            List<PolicyIssue> ownerIssues) {
        if (!policy.loaded()) {
            return "Policy: None";
        }
        List<PolicyIssue> issues = combinedIssues(policy, ownerIssues);
        if (policy.valid()) {
            int warnings = PolicyStatusTexts.warningCount(issues);
            if (warnings > 0) {
                return "Policy: " + policy.pluginVersion()
                        + " (Warning: " + warnings + ")";
            }
            return "Policy: " + policy.pluginVersion() + " (Valid)";
        }
        int count = PolicyStatusTexts.statusCount(policy, issues);
        String issueSuffix = count == 1 ? "1 issue" : count + " issues";
        return "Policy: Invalid (" + issueSuffix + ")";
    }
}
