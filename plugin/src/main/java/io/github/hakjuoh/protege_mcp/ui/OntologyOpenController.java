package io.github.hakjuoh.protege_mcp.ui;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.tools.OntologyDocumentLoader;
import io.github.hakjuoh.protege_mcp.tools.OntologyImportMapping;
import io.github.hakjuoh.protege_mcp.tools.PinnedOntologyHttpFetcher;
import io.github.hakjuoh.protege_mcp.tools.SidecarPaths;
import io.github.hakjuoh.protege_mcp.tools.UiOntologyImportResolver;
import io.github.hakjuoh.protege_mcp.tools.WriteTools;

import org.protege.editor.core.ui.workspace.WorkspaceTab;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.OWLWorkspace;
import org.protege.editor.owl.model.event.EventType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Component;
import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Function;

import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/**
 * Owns project file opening, multi-round local/remote ontology import resolution, progress dialog
 * lifecycle, duplicate-IRI activation prompts, and confined project save operations for
 * {@link ChatView}.
 *
 * <p>Background ontology parsing, catalog merging, and external import downloads run on a single
 * daemon executor while every Swing prompt, model attachment, and error notification runs on the
 * EDT via {@link Host} callbacks.
 */
final class OntologyOpenController {

    private static final Logger log = LoggerFactory.getLogger(OntologyOpenController.class);

    private static final int MAX_IMPORT_RESOLUTION_ROUNDS = 4;
    private static final int MAX_REDIRECT_HOST_APPROVALS = 5;
    private static final int REMOTE_IMPORT_TIMEOUT_MS = 15_000;

    interface Host {
        Component dialogParent();

        boolean isDisposed();

        OWLModelManager modelManager();

        OWLWorkspace workspace();

        ExecutorService fallbackOpenerExecutor();

        Set<Path> openingOntologyPaths();

        ProjectPolicy currentSnapshotPolicy();

        void requestPolicyRefresh();

        void openPolicyFile(Path policyPath);

        BiPredicate<Path, String> duplicateOntologySwitchPrompter();

        BiPredicate<Path, List<UiOntologyImportResolver.LocalImportMatch>>
                localImportCatalogPrompter();

        Function<ChatView.RemoteImportPrompt, List<String>> remoteImportAccessPrompter();

        BiPredicate<Path, List<UiOntologyImportResolver.FailedImport>>
                openWithoutFailedImportsPrompter();

        Function<Path, OpenProgressHandle> openProgressFactory();

        ChatView.RemoteImportDownloader remoteImportDownloader();

        BiConsumer<Path, String> openOntologyErrorReporter();
    }

    private final Host host;
    private final Set<Path> fallbackOpeningPaths = ConcurrentHashMap.newKeySet();
    private ExecutorService ontologyOpener;

    OntologyOpenController(Host host) {
        this.host = Objects.requireNonNull(host, "host");
    }

    void start() {
        if (ontologyOpener == null || ontologyOpener.isShutdown()) {
            ontologyOpener = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "protege-project-ontology-opener");
                thread.setDaemon(true);
                return thread;
            });
        }
    }

    void dispose() {
        ExecutorService opener = ontologyOpener;
        if (opener != null) {
            opener.shutdownNow();
            ontologyOpener = null;
        }
    }

    private ExecutorService resolveOpener() {
        return ontologyOpener != null ? ontologyOpener : host.fallbackOpenerExecutor();
    }

    private Set<Path> openingPaths() {
        Set<Path> hostPaths = host.openingOntologyPaths();
        return hostPaths != null ? hostPaths : fallbackOpeningPaths;
    }

    void openProjectFile(ProjectWorkspaceSnapshot.ProjectFile file) {
        if (file.kind() == ProjectWorkspaceSnapshot.FileKind.ONTOLOGY) {
            OWLModelManager mm = host.modelManager();
            ExecutorService opener = resolveOpener();
            if (mm == null || opener == null || opener.isShutdown()) {
                return;
            }
            Path path = file.path().toAbsolutePath().normalize();
            if (!openingPaths().add(path)) {
                return;
            }
            log.info("protege-mcp: opening project ontology {}", path);
            List<OntologyImportMapping> workspaceMappings =
                    OntologyDocumentLoader.workspaceImportMappings(mm);
            List<String> installedReasoners = PolicyBadgeController.getInstalledReasoners(mm);
            String selectedReasoner = PolicyBadgeController.currentReasonerName(mm);
            ProjectPolicy snapshotPolicy = host.currentSnapshotPolicy();
            OpenProgressHandle progress = createOpenProgress(path);
            progress.update("Loading " + path.getFileName() + "…", -1, -1);
            attemptOpenOntology(
                    mm, opener, path, workspaceMappings, installedReasoners,
                    selectedReasoner, snapshotPolicy, progress, 0);
            return;
        }
        if (file.kind() == ProjectWorkspaceSnapshot.FileKind.POLICY) {
            host.openPolicyFile(file.path());
            return;
        }
        try {
            if (canOpenProjectFile(file)) {
                Desktop.getDesktop().open(file.path().toFile());
            } else {
                BoundedDialogs.showMessageDialog(host.dialogParent(),
                        "Opening files is not supported by this desktop environment:\n"
                                + file.path(),
                        "Open Project File", JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (IOException failure) {
            BoundedDialogs.showMessageDialog(host.dialogParent(),
                    "Could not open file:\n" + file.path() + "\n\n" + failure.getMessage(),
                    "Open Project File", JOptionPane.ERROR_MESSAGE);
        }
    }

    void saveExternalOntologyIntoProject(OWLOntology ontology, Path projectRoot) {
        if (ontology == null || projectRoot == null || host.workspace() == null) {
            return;
        }
        OWLModelManager mm = host.modelManager();
        if (mm == null) {
            return;
        }
        JFileChooser chooser = new JFileChooser(projectRoot.toFile());
        chooser.setDialogTitle("Save ontology into project");
        chooser.setSelectedFile(projectRoot.resolve(suggestedOntologyFileName(ontology)).toFile());
        if (chooser.showSaveDialog(host.dialogParent()) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path selected;
        try {
            selected = secureProjectSavePath(projectRoot, chooser.getSelectedFile().toPath());
        } catch (IOException | IllegalArgumentException unsafePath) {
            BoundedDialogs.showMessageDialog(host.dialogParent(),
                    "This action saves external ontologies inside the current project:\n"
                            + projectRoot.toAbsolutePath().normalize() + "\n\n"
                            + unsafePath.getMessage(),
                    "Save Ontology", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (Files.exists(selected)) {
            int overwrite = BoundedDialogs.showConfirmDialog(host.dialogParent(),
                    "Replace existing file?\n" + selected, "Save Ontology",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
            if (overwrite != JOptionPane.OK_OPTION) {
                return;
            }
        }
        try {
            if (selected.getParent() != null) {
                Files.createDirectories(selected.getParent());
            }
            selected = secureProjectSavePath(projectRoot, selected);
            IRI documentIri = IRI.create(selected.toUri());
            mm.getOWLOntologyManager().saveOntology(ontology, documentIri);
            mm.getOWLOntologyManager().setOntologyDocumentIRI(ontology, documentIri);
            mm.fireEvent(EventType.ONTOLOGY_SAVED);
            host.requestPolicyRefresh();
        } catch (Exception failure) {
            BoundedDialogs.showMessageDialog(host.dialogParent(),
                    "Could not save ontology into the project:\n" + selected + "\n\n"
                            + failure.getMessage(),
                    "Save Ontology", JOptionPane.ERROR_MESSAGE);
        }
    }

    private OpenProgressHandle createOpenProgress(Path path) {
        Function<Path, OpenProgressHandle> factory = host.openProgressFactory();
        if (factory != null) {
            OpenProgressHandle custom = factory.apply(path);
            return custom != null ? custom : OntologyOpenProgressDialog.NO_OP;
        }
        Component parent = host.dialogParent();
        if (GraphicsEnvironment.isHeadless() || parent == null || !parent.isDisplayable()) {
            return OntologyOpenProgressDialog.NO_OP;
        }
        return new OntologyOpenProgressDialog(parent, path);
    }

    private void finishOpenWithErrorOnEdt(
            Path path,
            OpenProgressHandle progress,
            Throwable failure) {
        SwingUtilities.invokeLater(() -> {
            try {
                progress.close();
                if (failure instanceof CancellationException) {
                    log.info("protege-mcp: cancelled opening ontology {}", path);
                } else {
                    log.error("protege-mcp: failed to open ontology {}: {}",
                            path, failure.getMessage());
                    if (!host.isDisposed()) {
                        reportOpenOntologyError(path, failure.getMessage());
                    }
                }
            } finally {
                openingPaths().remove(path);
            }
        });
    }

    private void finishLoadedOntologyOnEdt(
            OWLModelManager mm,
            Path path,
            OntologyDocumentLoader.LoadedDocument loaded,
            OpenProgressHandle progress) {
        SwingUtilities.invokeLater(() -> {
            try {
                progress.close();
                if (host.isDisposed() || host.modelManager() != mm || progress.isCancelled()) {
                    return;
                }
                OWLOntology existing = OntologyDocumentLoader.findAlreadyLoaded(
                        mm, loaded.primaryOntologyId());
                if (existing != null) {
                    handleAlreadyLoadedOntology(mm, path, existing);
                    return;
                }
                attachOntologyPreservingSelectedTab(mm, loaded);
                log.info("protege-mcp: opened ontology {} (resolved imports: {}, unresolved imports: {})",
                        path, loaded.resolvedImportCount(), loaded.unresolvedImports().size());
                if (!loaded.unresolvedImports().isEmpty()) {
                    log.warn("protege-mcp: opened {} with unresolved import(s): {}",
                            path, String.join(", ", loaded.unresolvedImports()));
                }
                host.requestPolicyRefresh();
            } catch (Exception failure) {
                reportOpenOntologyError(path, failure.getMessage());
            } finally {
                openingPaths().remove(path);
            }
        });
    }

    private void attemptOpenOntology(
            OWLModelManager mm,
            ExecutorService opener,
            Path path,
            List<OntologyImportMapping> workspaceMappings,
            List<String> installedReasoners,
            String selectedReasoner,
            ProjectPolicy currentPolicy,
            OpenProgressHandle progress,
            int round) {
        if (host.isDisposed() || opener.isShutdown() || host.modelManager() != mm
                || progress.isCancelled()) {
            progress.close();
            openingPaths().remove(path);
            return;
        }
        opener.execute(() -> {
            boolean handedOff = false;
            try {
                if (progress.isCancelled()) {
                    return;
                }
                progress.update("Loading " + path.getFileName() + "…", -1, -1);
                ProjectPolicy governing = currentPolicy != null
                        ? currentPolicy
                        : ProjectPolicyLoader.load(null, path, null, installedReasoners);
                OntologyDocumentLoader.UiLoadAttempt attempt =
                        OntologyDocumentLoader.tryFetchLocalForUi(
                                path, workspaceMappings, governing);
                if (progress.isCancelled()) {
                    return;
                }
                if (attempt instanceof OntologyDocumentLoader.UiLoadAttempt.Loaded loadedResult) {
                    finishLoadedOntologyOnEdt(mm, path, loadedResult.document(), progress);
                    handedOff = true;
                    return;
                }
                OntologyDocumentLoader.UiLoadAttempt.BlockedRemoteImports blocked =
                        (OntologyDocumentLoader.UiLoadAttempt.BlockedRemoteImports) attempt;
                log.info("protege-mcp: {} has {} unmapped remote import(s): {}",
                        path,
                        blocked.blockedImportIris().size(),
                        String.join(", ", blocked.blockedImportIris()));
                if (round >= MAX_IMPORT_RESOLUTION_ROUNDS) {
                    SwingUtilities.invokeLater(() -> {
                        try {
                            progress.close();
                            if (!host.isDisposed()) {
                                reportOpenOntologyError(path, blocked.failureMessage());
                            }
                        } finally {
                            openingPaths().remove(path);
                        }
                    });
                    handedOff = true;
                    return;
                }

                progress.update("Checking local project files for matching imports…", -1, -1);
                List<UiOntologyImportResolver.LocalImportMatch> localMatches =
                        UiOntologyImportResolver.findLocalMatches(
                                path, blocked.governingPolicy(), blocked.blockedImportIris());
                if (progress.isCancelled()) {
                    return;
                }
                if (!localMatches.isEmpty()) {
                    SwingUtilities.invokeLater(() -> handleLocalImportMatchesOnEdt(
                            mm, opener, path, workspaceMappings, installedReasoners,
                            selectedReasoner, blocked.governingPolicy(), localMatches,
                            progress, round));
                    handedOff = true;
                    return;
                }

                List<String> exactHosts =
                        UiOntologyImportResolver.extractNormalizedHosts(
                                blocked.blockedImportIris());
                List<String> wildcardHosts =
                        UiOntologyImportResolver.wildcardHostPatterns(exactHosts);
                ChatView.RemoteImportPrompt prompt = new ChatView.RemoteImportPrompt(
                        path,
                        blocked.blockedImportIris(),
                        exactHosts,
                        wildcardHosts,
                        blocked.governingPolicy() != null && blocked.governingPolicy().loaded(),
                        null,
                        null);
                SwingUtilities.invokeLater(() -> handleRemoteImportPromptOnEdt(
                        mm, opener, path, workspaceMappings, installedReasoners,
                        selectedReasoner, blocked.primaryOntologyIri(), blocked.governingPolicy(),
                        blocked.blockedImportIris(), prompt, progress, round, 0));
                handedOff = true;
            } catch (Throwable failure) {
                finishOpenWithErrorOnEdt(path, progress, failure);
                handedOff = true;
            } finally {
                if (!handedOff) {
                    progress.close();
                    openingPaths().remove(path);
                }
            }
        });
    }

    private void handleLocalImportMatchesOnEdt(
            OWLModelManager mm,
            ExecutorService opener,
            Path path,
            List<OntologyImportMapping> workspaceMappings,
            List<String> installedReasoners,
            String selectedReasoner,
            ProjectPolicy governingPolicy,
            List<UiOntologyImportResolver.LocalImportMatch> localMatches,
            OpenProgressHandle progress,
            int round) {
        boolean handedOff = false;
        try {
            progress.hideForPrompt();
            if (host.isDisposed() || host.modelManager() != mm || opener.isShutdown()
                    || progress.isCancelled()) {
                return;
            }
            BiPredicate<Path, List<UiOntologyImportResolver.LocalImportMatch>> prompter =
                    host.localImportCatalogPrompter();
            boolean approved = prompter != null
                    ? prompter.test(path, localMatches)
                    : BoundedDialogs.showConfirmDialog(
                            host.dialogParent(),
                            formatLocalImportCatalogPrompt(path, localMatches),
                            "Add Local Imports to Catalog",
                            JOptionPane.YES_NO_OPTION,
                            JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
            if (!approved || progress.isCancelled()) {
                log.info("protege-mcp: user {} local catalog addition for {}",
                        progress.isCancelled() ? "cancelled" : "declined", path);
                return;
            }
            log.info("protege-mcp: user approved adding {} local import(s) to catalog for {}",
                    localMatches.size(), path);
            progress.update("Adding local import(s) to catalog-v001.xml…", -1, -1);
            opener.execute(() -> {
                boolean nextHandedOff = false;
                try {
                    UiOntologyImportResolver.mergeLocalMatchesIntoCatalog(path, localMatches);
                    SwingUtilities.invokeLater(host::requestPolicyRefresh);
                    attemptOpenOntology(
                            mm, opener, path, workspaceMappings, installedReasoners,
                            selectedReasoner, governingPolicy, progress, round + 1);
                    nextHandedOff = true;
                } catch (Throwable failure) {
                    finishOpenWithErrorOnEdt(path, progress, failure);
                    nextHandedOff = true;
                } finally {
                    if (!nextHandedOff) {
                        progress.close();
                        openingPaths().remove(path);
                    }
                }
            });
            handedOff = true;
        } finally {
            if (!handedOff) {
                progress.close();
                openingPaths().remove(path);
            }
        }
    }

    private void handleRemoteImportPromptOnEdt(
            OWLModelManager mm,
            ExecutorService opener,
            Path path,
            List<OntologyImportMapping> workspaceMappings,
            List<String> installedReasoners,
            String selectedReasoner,
            String primaryOntologyIri,
            ProjectPolicy governingPolicy,
            List<String> remoteImportIris,
            ChatView.RemoteImportPrompt prompt,
            OpenProgressHandle progress,
            int round,
            int redirectApprovals) {
        boolean handedOff = false;
        try {
            progress.hideForPrompt();
            if (host.isDisposed() || host.modelManager() != mm || opener.isShutdown()
                    || progress.isCancelled()) {
                return;
            }
            List<String> chosenPatterns = promptRemoteHostSelection(prompt);
            if (chosenPatterns == null || chosenPatterns.isEmpty() || progress.isCancelled()) {
                log.info("protege-mcp: user {} {} prompt for {}",
                        progress.isCancelled() ? "cancelled" : "declined",
                        prompt.redirectToUri() != null ? "redirect host" : "external import",
                        path);
                return;
            }
            log.info("protege-mcp: user approved host pattern(s) {} for {}",
                    chosenPatterns, path);
            progress.update("Updating .protege-mcp/project.yaml…", -1, -1);
            opener.execute(() -> runApprovedRemoteDownload(
                    mm, opener, path, workspaceMappings, installedReasoners,
                    selectedReasoner, primaryOntologyIri, governingPolicy,
                    remoteImportIris, chosenPatterns, progress, round, redirectApprovals));
            handedOff = true;
        } finally {
            if (!handedOff) {
                progress.close();
                openingPaths().remove(path);
            }
        }
    }

    private void runApprovedRemoteDownload(
            OWLModelManager mm,
            ExecutorService opener,
            Path path,
            List<OntologyImportMapping> workspaceMappings,
            List<String> installedReasoners,
            String selectedReasoner,
            String primaryOntologyIri,
            ProjectPolicy governingPolicy,
            List<String> remoteImportIris,
            List<String> chosenPatterns,
            OpenProgressHandle progress,
            int round,
            int redirectApprovals) {
        boolean nextHandedOff = false;
        try {
            if (progress.isCancelled()) {
                return;
            }
            progress.update("Updating .protege-mcp/project.yaml…", -1, -1);
            UiOntologyImportResolver.PolicyUpdateResult policyUpdate =
                    UiOntologyImportResolver.allowHostPatternsInPolicy(
                            path,
                            primaryOntologyIri,
                            governingPolicy,
                            chosenPatterns,
                            installedReasoners,
                            selectedReasoner);
            SwingUtilities.invokeLater(host::requestPolicyRefresh);
            if (progress.isCancelled()) {
                return;
            }
            progress.update("Connecting to external import host(s)…", 0, remoteImportIris.size());
            ChatView.RemoteImportDownloader customDownloader = host.remoteImportDownloader();
            ChatView.RemoteImportDownloader downloader = customDownloader != null
                    ? customDownloader
                    : UiOntologyImportResolver::downloadAndCatalogRemoteImportsBestEffort;
            final UiOntologyImportResolver.BatchDownloadResult result;
            try {
                result = downloader.download(
                        path,
                        policyUpdate.policy(),
                        remoteImportIris,
                        REMOTE_IMPORT_TIMEOUT_MS,
                        (completed, total, msg) -> progress.update(msg, completed, total),
                        progress::isCancelled);
            } catch (PinnedOntologyHttpFetcher.UnapprovedRedirectHostException redirectEx) {
                SwingUtilities.invokeLater(host::requestPolicyRefresh);
                if (progress.isCancelled()) {
                    return;
                }
                log.warn("protege-mcp: import redirect {} -> {} requires host approval for '{}'",
                        redirectEx.sourceUri(), redirectEx.targetUri(), redirectEx.targetHost());
                if (redirectApprovals >= MAX_REDIRECT_HOST_APPROVALS) {
                    throw redirectEx;
                }
                List<String> redirectExact = List.of(redirectEx.targetHost());
                List<String> redirectWildcard =
                        UiOntologyImportResolver.wildcardHostPatterns(redirectExact);
                ChatView.RemoteImportPrompt redirectPrompt = new ChatView.RemoteImportPrompt(
                        path,
                        remoteImportIris,
                        redirectExact,
                        redirectWildcard,
                        true,
                        redirectEx.sourceUri().toString(),
                        redirectEx.targetUri().toString());
                SwingUtilities.invokeLater(() -> handleRemoteImportPromptOnEdt(
                        mm, opener, path, workspaceMappings, installedReasoners,
                        selectedReasoner, primaryOntologyIri, policyUpdate.policy(),
                        remoteImportIris, redirectPrompt, progress, round, redirectApprovals + 1));
                nextHandedOff = true;
                return;
            }
            if (result.catalogPath() != null) {
                SwingUtilities.invokeLater(host::requestPolicyRefresh);
            }
            if (progress.isCancelled()) {
                return;
            }
            if (result.hasFailures()) {
                log.warn("protege-mcp: remote import download for {} finished: {} succeeded, {} failed",
                        path, result.downloads().size(), result.failures().size());
                SwingUtilities.invokeLater(() -> handleFailedRemoteDownloadsOnEdt(
                        mm, opener, path, workspaceMappings, policyUpdate.policy(),
                        result, progress));
                nextHandedOff = true;
                return;
            }
            attemptOpenOntology(
                    mm, opener, path, workspaceMappings, installedReasoners,
                    selectedReasoner, policyUpdate.policy(), progress, round + 1);
            nextHandedOff = true;
        } catch (Throwable failure) {
            finishOpenWithErrorOnEdt(path, progress, failure);
            nextHandedOff = true;
        } finally {
            if (!nextHandedOff) {
                progress.close();
                openingPaths().remove(path);
            }
        }
    }

    private void handleFailedRemoteDownloadsOnEdt(
            OWLModelManager mm,
            ExecutorService opener,
            Path path,
            List<OntologyImportMapping> workspaceMappings,
            ProjectPolicy policy,
            UiOntologyImportResolver.BatchDownloadResult result,
            OpenProgressHandle progress) {
        boolean handedOff = false;
        try {
            progress.hideForPrompt();
            if (host.isDisposed() || host.modelManager() != mm || opener.isShutdown()
                    || progress.isCancelled()) {
                return;
            }
            BiPredicate<Path, List<UiOntologyImportResolver.FailedImport>> prompter =
                    host.openWithoutFailedImportsPrompter();
            boolean openAnyway = prompter != null
                    ? prompter.test(path, result.failures())
                    : promptOpenWithoutFailedImports(path, result);
            if (!openAnyway || progress.isCancelled()) {
                log.info("protege-mcp: user {} opening {} without failed imports",
                        progress.isCancelled() ? "cancelled" : "declined", path);
                return;
            }
            log.info("protege-mcp: user chose to open {} without {} failed import(s)",
                    path, result.failures().size());
            progress.update(
                    "Opening " + path.getFileName() + " without failed import(s)…", -1, -1);
            opener.execute(() -> {
                boolean nextHandedOff = false;
                try {
                    OntologyDocumentLoader.LoadedDocument loaded =
                            OntologyDocumentLoader.fetchLocalForUiToleratingFailedRemoteImports(
                                    path, workspaceMappings, policy);
                    finishLoadedOntologyOnEdt(mm, path, loaded, progress);
                    nextHandedOff = true;
                } catch (Throwable failure) {
                    finishOpenWithErrorOnEdt(path, progress, failure);
                    nextHandedOff = true;
                } finally {
                    if (!nextHandedOff) {
                        progress.close();
                        openingPaths().remove(path);
                    }
                }
            });
            handedOff = true;
        } finally {
            if (!handedOff) {
                progress.close();
                openingPaths().remove(path);
            }
        }
    }

    private boolean promptOpenWithoutFailedImports(
            Path path, UiOntologyImportResolver.BatchDownloadResult result) {
        Object[] options = new Object[] {"Open Without Failed Import(s)", "Cancel"};
        return BoundedDialogs.showOptionDialog(
                host.dialogParent(),
                formatFailedRemoteDownloadsPrompt(path, result),
                "External Imports Failed",
                JOptionPane.WARNING_MESSAGE,
                options,
                options[0]) == 0;
    }

    private List<String> promptRemoteHostSelection(ChatView.RemoteImportPrompt prompt) {
        Function<ChatView.RemoteImportPrompt, List<String>> prompter =
                host.remoteImportAccessPrompter();
        if (prompter != null) {
            return prompter.apply(prompt);
        }
        String message = formatRemoteImportAccessPrompt(prompt);
        String title = prompt.redirectToUri() != null
                ? "External Ontology Redirect"
                : "External Ontology Imports";
        if (prompt.hasDistinctWildcardOption()) {
            String exactLabel = prompt.exactHosts().size() == 1
                    ? "Allow " + prompt.exactHosts().get(0)
                    : "Allow Exact Host(s)";
            String wildcardLabel = prompt.wildcardHosts().size() == 1
                    ? "Allow " + prompt.wildcardHosts().get(0)
                    : "Allow Wildcard Domain(s)";
            Object[] options = new Object[] {exactLabel, wildcardLabel, "Cancel"};
            int choice = BoundedDialogs.showOptionDialog(
                    host.dialogParent(), message, title, JOptionPane.WARNING_MESSAGE, options,
                    exactLabel);
            if (choice == 0) {
                return prompt.exactHosts();
            }
            if (choice == 1) {
                return prompt.wildcardHosts();
            }
            return null;
        }
        String allowLabel = "Allow " + String.join(", ", prompt.exactHosts());
        Object[] options = new Object[] {allowLabel, "Cancel"};
        int choice = BoundedDialogs.showOptionDialog(
                host.dialogParent(), message, title, JOptionPane.WARNING_MESSAGE, options,
                allowLabel);
        return choice == 0 ? prompt.exactHosts() : null;
    }

    private void attachOntologyPreservingSelectedTab(
            OWLModelManager mm, OntologyDocumentLoader.LoadedDocument loaded) {
        OWLWorkspace workspace = host.workspace();
        WorkspaceTab previousTab = workspace != null ? workspace.getSelectedTab() : null;
        OntologyDocumentLoader.attachForUi(mm, loaded);
        if (workspace != null && previousTab != null && workspace.getSelectedTab() != previousTab) {
            workspace.setSelectedTab(previousTab);
        }
    }

    private void handleAlreadyLoadedOntology(OWLModelManager mm, Path requestedPath,
            OWLOntology existing) {
        IRI existingIri = mm.getOWLOntologyManager() == null
                ? null : mm.getOWLOntologyManager().getOntologyDocumentIRI(existing);
        File existingFile = SidecarPaths.toFile(existingIri);
        Path existingPath = existingFile == null
                ? null : existingFile.toPath().toAbsolutePath().normalize();
        if (existingPath != null && sameDocument(existingPath, requestedPath)) {
            ActiveOntologyEvents.activate(mm, existing);
            return;
        }
        String existingLocation = existingPath != null
                ? existingPath.toString()
                : (existingIri != null ? existingIri.toString() : "another location");
        BiPredicate<Path, String> prompter = host.duplicateOntologySwitchPrompter();
        boolean shouldSwitch = prompter != null
                ? prompter.test(requestedPath, existingLocation)
                : BoundedDialogs.showConfirmDialog(host.dialogParent(),
                        "An ontology with the same IRI is already open from:\n"
                                + existingLocation + "\n\nSwitch to the open ontology?",
                        "Open Ontology", JOptionPane.YES_NO_OPTION,
                        JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
        if (shouldSwitch) {
            ActiveOntologyEvents.activate(mm, existing);
        }
    }

    private void reportOpenOntologyError(Path path, String message) {
        BiConsumer<Path, String> reporter = host.openOntologyErrorReporter();
        if (reporter != null) {
            reporter.accept(path, message);
            return;
        }
        BoundedDialogs.showMessageDialog(host.dialogParent(),
                formatOpenOntologyError(path, message),
                "Open Ontology", JOptionPane.ERROR_MESSAGE);
    }

    static String formatFailedRemoteDownloadsPrompt(
            Path documentPath, UiOntologyImportResolver.BatchDownloadResult result) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ontology:\n").append(documentPath);
        if (!result.downloads().isEmpty()) {
            sb.append("\n\nDownloaded and added to catalog-v001.xml (")
                    .append(result.downloads().size())
                    .append("):");
            for (UiOntologyImportResolver.DownloadedImport ok : result.downloads()) {
                sb.append("\n- ").append(ok.importIri());
            }
        }
        sb.append("\n\nFailed to download or parse (")
                .append(result.failures().size())
                .append("):");
        for (UiOntologyImportResolver.FailedImport failure : result.failures()) {
            sb.append("\n- ").append(failure.importIri())
                    .append("\n  Reason: ").append(failure.error());
        }
        sb.append("\n\nOpen the ontology without the failed import(s)?");
        return sb.toString();
    }

    static String formatLocalImportCatalogPrompt(
            Path documentPath, List<UiOntologyImportResolver.LocalImportMatch> matches) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ontology:\n").append(documentPath)
                .append("\n\nThe following required import(s) were not in catalog-v001.xml, "
                        + "but matching local file(s) were found:\n");
        Path baseDir = documentPath.getParent();
        for (UiOntologyImportResolver.LocalImportMatch match : matches) {
            String displayPath = baseDir != null && match.localFile().startsWith(baseDir)
                    ? baseDir.relativize(match.localFile()).toString()
                    : match.localFile().toString();
            sb.append("\n- ").append(match.importIri())
                    .append("\n  -> ").append(displayPath);
        }
        sb.append("\n\nAdd these mapping(s) to catalog-v001.xml and open the ontology?");
        return sb.toString();
    }

    static String formatRemoteImportAccessPrompt(ChatView.RemoteImportPrompt prompt) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ontology:\n").append(prompt.documentPath());
        if (prompt.redirectToUri() != null) {
            sb.append("\n\nAn approved remote import redirected to an unapproved host:")
                    .append("\nFrom: ").append(prompt.redirectFromUri())
                    .append("\nTo: ").append(prompt.redirectToUri())
                    .append("\n\nChoose how to extend .protege-mcp/project.yaml (network.allowed_hosts):")
                    .append("\n- Exact host: ").append(String.join(", ", prompt.exactHosts()));
            if (prompt.hasDistinctWildcardOption()) {
                sb.append("\n- Wildcard domain: ")
                        .append(String.join(", ", prompt.wildcardHosts()));
            }
            return sb.toString();
        }
        sb.append("\n\nThis ontology requires external remote import(s) that were not "
                + "found locally:\n");
        for (String iri : prompt.importIris()) {
            sb.append("\n- ").append(iri);
        }
        sb.append("\n\nChoose which host(s) to allow in .protege-mcp/project.yaml:")
                .append("\n- Exact host(s): ").append(String.join(", ", prompt.exactHosts()));
        if (prompt.hasDistinctWildcardOption()) {
            sb.append("\n- Wildcard domain(s): ")
                    .append(String.join(", ", prompt.wildcardHosts()));
        }
        sb.append("\n\nThis will ")
                .append(prompt.policyLoaded() ? "update" : "create")
                .append(" .protege-mcp/project.yaml (imports.network: allow, network.allowed_hosts), "
                        + "download the import(s) into imports/, and add them to catalog-v001.xml.");
        return sb.toString();
    }

    /** Same file, even when one path keeps a symlink component (e.g. /tmp) that the other has resolved. */
    static boolean sameDocument(Path first, Path second) {
        if (first == null || second == null) {
            return false;
        }
        if (first.equals(second)) {
            return true;
        }
        try {
            return Files.isSameFile(first, second);
        } catch (IOException | SecurityException unresolved) {
            return false;
        }
    }

    static String formatOpenOntologyError(Path path, String message) {
        String detail = (message == null || message.isBlank()) ? "Unknown error" : message.trim();
        if (path != null) {
            String redundantPrefix = "Could not load ontology document '" + path + "': ";
            if (detail.startsWith(redundantPrefix)) {
                detail = detail.substring(redundantPrefix.length()).trim();
            } else {
                String rawPrefix = "Could not load ontology document '" + path.toString() + "':";
                if (detail.startsWith(rawPrefix)) {
                    detail = detail.substring(rawPrefix.length()).trim();
                }
            }
            if (detail.isEmpty()) {
                detail = "Unknown error";
            }
            return "Could not load ontology document:\n" + path + "\n\n" + detail;
        }
        return "Could not load ontology document:\n\n" + detail;
    }

    static boolean canOpenProjectFile(ProjectWorkspaceSnapshot.ProjectFile file) {
        if (file.kind() == ProjectWorkspaceSnapshot.FileKind.SYMLINK) {
            return false;
        }
        if (file.kind() == ProjectWorkspaceSnapshot.FileKind.ONTOLOGY
                || file.kind() == ProjectWorkspaceSnapshot.FileKind.POLICY) {
            return true;
        }
        return Desktop.isDesktopSupported()
                && Desktop.getDesktop().isSupported(Desktop.Action.OPEN);
    }

    static Path secureProjectSavePath(Path projectRoot, Path selected) throws IOException {
        Path realRoot = projectRoot.toRealPath();
        Path candidate = selected.toAbsolutePath().normalize();
        Path normalizedRoot = projectRoot.toAbsolutePath().normalize();
        if (candidate.startsWith(normalizedRoot)) {
            candidate = realRoot.resolve(normalizedRoot.relativize(candidate)).normalize();
        } else if (candidate.startsWith(realRoot)) {
            candidate = realRoot.resolve(realRoot.relativize(candidate)).normalize();
        } else {
            throw new IllegalArgumentException("The selected file is outside the project.");
        }
        if (Files.isSymbolicLink(candidate)) {
            throw new IllegalArgumentException("A symbolic-link target cannot be replaced.");
        }
        Path existing = io.github.hakjuoh.protege_mcp.core.workspace.ConfinedPaths
                .nearestExistingAncestor(candidate);
        if (existing == null || !existing.toRealPath().startsWith(realRoot)) {
            throw new IllegalArgumentException("The selected path resolves outside the project.");
        }
        return candidate;
    }

    private static String suggestedOntologyFileName(OWLOntology ontology) {
        String iri = ontology.getOntologyID().getOntologyIRI().isPresent()
                ? ontology.getOntologyID().getOntologyIRI().get().toString() : "ontology";
        String local = WriteTools.localName(iri);
        if (local == null || local.isBlank()) {
            local = "ontology";
        }
        return local.replaceAll("[^A-Za-z0-9._-]", "_") + ".owl";
    }
}
