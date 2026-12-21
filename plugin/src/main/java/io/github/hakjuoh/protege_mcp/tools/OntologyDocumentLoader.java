package io.github.hakjuoh.protege_mcp.tools;

import io.github.hakjuoh.protege_mcp.core.owl.OwlParsingErrors;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import org.protege.editor.core.ui.view.View;
import org.protege.editor.core.ui.workspace.WorkspaceTab;
import org.protege.editor.core.ui.workspace.WorkspaceViewsTab;
import org.protege.editor.owl.OWLEditorKit;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.OWLWorkspace;
import org.protege.editor.owl.model.event.EventType;
import org.protege.editor.owl.ui.metrics.MetricsPanel;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyIRIMapper;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveImport;
import org.semanticweb.owlapi.model.UnloadableImportException;
import org.semanticweb.owlapi.model.parameters.OntologyCopy;
import org.semanticweb.owlapi.util.SimpleIRIMapper;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/** Loads an ontology document off the EDT and attaches its complete import closure to Protégé. */
public final class OntologyDocumentLoader {

    private static final int UI_FETCH_TIMEOUT_MS = 30_000;

    private OntologyDocumentLoader() {}

    /** Structured result of loading a local ontology document for the Project Explorer UI. */
    public sealed interface UiLoadAttempt
            permits UiLoadAttempt.Loaded, UiLoadAttempt.BlockedRemoteImports {
        record Loaded(LoadedDocument document) implements UiLoadAttempt {}

        record BlockedRemoteImports(
                Path documentPath,
                String primaryOntologyIri,
                List<String> blockedImportIris,
                ProjectPolicy governingPolicy,
                String failureMessage) implements UiLoadAttempt {}
    }

    /** Snapshot the workspace's active IRI mappings (must be called on EDT / model thread). */
    public static List<OntologyImportMapping> workspaceImportMappings(OWLModelManager mm) {
        return OntologyDocumentTools.workspaceImportMappings(mm);
    }

    /**
     * Fetch and parse a local ontology file off the EDT using a throwaway concurrent manager,
     * workspace/folder catalog mappers, and the effective project policy's import network rule.
     */
    public static LoadedDocument fetchLocalForUi(
            Path file, List<OntologyImportMapping> workspaceMappings, ProjectPolicy policy) {
        Path normalized = file.toAbsolutePath().normalize();
        ProjectPolicy effectivePolicy = policy != null
                ? policy
                : io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(
                        null, normalized, null, List.of());
        // Human GUI double-click in Project Explorer is equivalent to File ▸ Open: when no project
        // policy is loaded, allow local relative catalog-v001.xml targets (e.g. ../core/Core.rdf).
        // When a policy IS loaded, DirectAccessPolicy still strictly enforces project_root and
        // filesystem.allow_external_paths.
        DirectAccessPolicy.NetworkRule importRule =
                new DirectAccessPolicy.Rules(
                                effectivePolicy, AuthenticatedPrincipal.staticAdmin(), true)
                        .importNetworkRule()
                        .withUiLocalDocumentRoot(normalized.getParent());
        return fetch(
                normalized.toString(),
                UI_FETCH_TIMEOUT_MS,
                MissingImportsMode.WARN,
                workspaceMappings == null ? List.of() : workspaceMappings,
                importRule,
                false,
                false);
    }

    /**
     * Attempt to load a local ontology file for the UI. Returns {@link UiLoadAttempt.BlockedRemoteImports}
     * instead of throwing when the only failure is policy/redirect-blocked remote HTTP(S) imports.
     */
    public static UiLoadAttempt tryFetchLocalForUi(
            Path file, List<OntologyImportMapping> workspaceMappings, ProjectPolicy policy) {
        Path normalized = file.toAbsolutePath().normalize();
        ProjectPolicy effectivePolicy = policy != null
                ? policy
                : io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(
                        null, normalized, null, List.of());
        // Human GUI double-click in Project Explorer is equivalent to File ▸ Open: when no project
        // policy is loaded, allow local relative catalog-v001.xml targets (e.g. ../core/Core.rdf).
        // When a policy IS loaded, DirectAccessPolicy still strictly enforces project_root and
        // filesystem.allow_external_paths.
        DirectAccessPolicy.NetworkRule importRule =
                new DirectAccessPolicy.Rules(
                                effectivePolicy, AuthenticatedPrincipal.staticAdmin(), true)
                        .importNetworkRule()
                        .withUiLocalDocumentRoot(normalized.getParent());
        return fetchForUiProbe(
                normalized,
                effectivePolicy,
                workspaceMappings == null ? List.of() : workspaceMappings,
                importRule);
    }

    /**
     * Fetch and parse a local ontology file for the UI without performing remote network requests,
     * tolerating unresolved/blocked remote HTTP(S) imports while still resolving local workspace
     * and {@code catalog-v001.xml} mappings and enforcing filesystem/invalid-policy security gates.
     */
    public static LoadedDocument fetchLocalForUiToleratingFailedRemoteImports(
            Path file, List<OntologyImportMapping> workspaceMappings, ProjectPolicy policy) {
        Path normalized = file.toAbsolutePath().normalize();
        ProjectPolicy effectivePolicy = policy != null
                ? policy
                : io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(
                        null, normalized, null, List.of());
        DirectAccessPolicy.Rules rules = new DirectAccessPolicy.Rules(
                effectivePolicy, AuthenticatedPrincipal.staticAdmin(), true);
        DirectAccessPolicy.NetworkRule localOnlyRule =
                effectivePolicy.loaded() && !effectivePolicy.valid()
                        ? rules.importNetworkRule().withUiLocalDocumentRoot(normalized.getParent())
                        : new DirectAccessPolicy.NetworkRule(
                                        false,
                                        Set.of(),
                                        false,
                                        true,
                                        rules,
                                        DirectAccessPolicy.DenialSource.POLICY)
                                .withUiLocalDocumentRoot(normalized.getParent());
        return fetch(
                normalized.toString(),
                UI_FETCH_TIMEOUT_MS,
                MissingImportsMode.WARN,
                workspaceMappings == null ? List.of() : workspaceMappings,
                localOnlyRule,
                false,
                true);
    }

    /** Return an already-loaded non-anonymous ontology matching {@code id}, or {@code null}. */
    public static OWLOntology findAlreadyLoaded(OWLModelManager mm, OWLOntologyID id) {
        if (mm == null || id == null || id.isAnonymous()) {
            return null;
        }
        return managedById(mm, id);
    }

    /** Attach a previously fetched document into Protégé on the EDT and make it active. */
    public static OWLOntology attachForUi(OWLModelManager mm, LoadedDocument doc) {
        attach(mm, doc, false, null);
        OWLOntology primary = managedById(mm, doc.primary.getOntologyID());
        return primary != null ? primary : mm.getActiveOntology();
    }

    /**
     * Fetch + parse {@code source} off the EDT, then wire it into the workspace on the EDT. When
     * {@code keepActive} is set the previously-active ontology stays active (the document is loaded
     * only to resolve imports / be available), otherwise the loaded primary becomes active.
     */
    static CallToolResult doLoad(
            ToolContext ctx, String source, int timeoutMs, boolean keepActive) {
        return doLoad(ctx, source, timeoutMs, keepActive, MissingImportsMode.WARN);
    }

    static CallToolResult doLoad(
            ToolContext ctx,
            String source,
            int timeoutMs,
            boolean keepActive,
            MissingImportsMode missingImports) {
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, null);
        DirectAccessPolicy.Source authorized = rules.authorizeSource(source);
        return doLoad(
                ctx,
                authorized.value(),
                timeoutMs,
                keepActive,
                missingImports,
                rules.importNetworkRule());
    }

    static CallToolResult doLoad(
            ToolContext ctx,
            String source,
            int timeoutMs,
            boolean keepActive,
            MissingImportsMode missingImports,
            DirectAccessPolicy.NetworkRule networkRule) {
        return doLoad(
                ctx,
                source,
                timeoutMs,
                keepActive,
                missingImports,
                networkRule,
                LockMode.IGNORE,
                null);
    }

    static CallToolResult doLoad(
            ToolContext ctx,
            String source,
            int timeoutMs,
            boolean keepActive,
            MissingImportsMode missingImports,
            DirectAccessPolicy.NetworkRule networkRule,
            LockMode lockMode,
            DirectAccessPolicy.Rules accessRules) {
        return doLoad(ctx, null, source, timeoutMs, keepActive, missingImports, networkRule,
                lockMode, accessRules);
    }

    static CallToolResult doLoad(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String source,
            int timeoutMs,
            boolean keepActive,
            MissingImportsMode missingImports,
            DirectAccessPolicy.NetworkRule networkRule,
            LockMode lockMode,
            DirectAccessPolicy.Rules accessRules) {
        return doLoad(ctx, exchange, source, timeoutMs, keepActive, missingImports, networkRule,
                lockMode, accessRules, false, false);
    }

    static CallToolResult doLoad(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String source,
            int timeoutMs,
            boolean keepActive,
            MissingImportsMode missingImports,
            DirectAccessPolicy.NetworkRule networkRule,
            LockMode lockMode,
            DirectAccessPolicy.Rules accessRules,
            boolean reload,
            boolean force) {
        String normalized = OntologyImportResolver.normalizeSource(source);
        CallToolResult denied =
                WriteTools.checkWriteAllowed(
                        ctx,
                        exchange,
                        (reload ? "reload " : "load ")
                                + normalized
                                + (keepActive ? " into the workspace" : " and make it active"));
        if (denied != null) {
            return denied;
        }
        // Fetch + parse OFF the EDT: network I/O and parsing must not block the Swing UI thread (a
        // slow remote fetch would otherwise freeze Protégé and could trip the bounded compute()
        // wait).
        // This mirrors Protégé's own OntologyLoader, minus its interactive modal dialogs.
        List<OntologyImportMapping> workspaceMappings =
                ctx.access().compute(OntologyDocumentTools::workspaceImportMappings);
        LoadedDocument doc = fetch(normalized, timeoutMs, missingImports, workspaceMappings,
                networkRule, lockMode == LockMode.REQUIRED, true);
        // Verify the TO-BE-LOADED closure BEFORE the workspace-mutating attach hop: a lock_mode
        // mismatch (or required with no lockfile) refuses the load while the parsed closure still
        // lives only in the throwaway manager (ADR 0005 decision 4).
        Map<String, Object> lockVerification =
                lockMode != null && lockMode.requested()
                        ? ImportLockTools.verifyClosureBeforeLoad(
                                accessRules,
                                ImportTools.analyze(doc.primary),
                                OntologyImportResolver.localFile(normalized),
                                lockMode)
                        : null;
        // Only cheap model wiring (move the parsed closure in, switch active, refresh) runs on EDT.
        return ctx.access()
                .compute(mm -> attach(ctx, mm, doc, keepActive, reload, force, lockVerification),
                        LOAD_TIMEOUT_MS);
    }

    /**
     * Wait bound for wiring a parsed document into the workspace on the EDT (move + activate + UI
     * refresh).
     */
    private static final long LOAD_TIMEOUT_MS = 120_000L;

    // ------------------------------------------------------------------ load_ontology

    /** Compatibility overload retained for reflection-based callers and tests. */
    private static LoadedDocument fetch(
            String normalized,
            int timeoutMs,
            MissingImportsMode missingImports,
            List<OntologyImportMapping> workspaceMappings) {
        return fetch(
                normalized,
                timeoutMs,
                missingImports,
                workspaceMappings,
                new DirectAccessPolicy.NetworkRule(true, Set.of(), true, true));
    }

    static ToolArgException strictImportFailure(
            String normalized, UnloadableImportException failure) {
        String importIri =
                failure.getImportsDeclaration() == null
                        ? "(unknown)"
                        : failure.getImportsDeclaration().getIRI().toString();
        OWLOntologyCreationException cause = failure.getOntologyCreationException();
        String detail = OwlParsingErrors.conciseMessage(cause == null ? failure : cause);
        return new ToolArgException(
                "Could not load ontology document '"
                        + normalized
                        + "': required import '"
                        + importIri
                        + "' could not be loaded"
                        + (detail == null ? "." : ": " + detail));
    }

    /**
     * Fetch and parse {@code normalized} off the EDT into a throwaway <em>concurrent</em> manager.
     * The manager must be concurrent because {@link #attach} moves the parsed ontologies into
     * Protégé's concurrent manager (a non-concurrent ontology would break Protégé's locking) — this
     * matches what Protégé's own {@code OntologyLoader} does. Missing imports follow the caller's
     * compatibility mode and are recorded when warning/reporting is enabled.
     */
    private static LoadedDocument fetch(
            String normalized,
            int timeoutMs,
            MissingImportsMode missingImports,
            List<OntologyImportMapping> workspaceMappings,
            DirectAccessPolicy.NetworkRule networkRule) {
        return fetch(normalized, timeoutMs, missingImports, workspaceMappings, networkRule,
                false, true);
    }

    private static LoadedDocument fetch(
            String normalized,
            int timeoutMs,
            MissingImportsMode missingImports,
            List<OntologyImportMapping> workspaceMappings,
            DirectAccessPolicy.NetworkRule networkRule,
            boolean lockRequired,
            boolean tolerateBlockedNetwork) {
        OWLOntologyManager manager = OwlManagers.createConcurrent();
        List<String> unresolvedImports = new ArrayList<>();
        List<OntologyNetworkSupport.BlockedImport> blockedImports = new ArrayList<>();
        manager.addMissingImportListener(
                event -> unresolvedImports.add(event.getImportedOntologyURI().toString()));
        OWLOntologyLoaderConfiguration config =
                new OWLOntologyLoaderConfiguration()
                        .setMissingImportHandlingStrategy(missingImports.strategy())
                        .setFollowRedirects(networkRule.followRedirects())
                        .setConnectionTimeout(timeoutMs);
        try (OntologyNetworkSupport.NetworkImportBlocker blocker =
                        OntologyNetworkSupport.NetworkImportBlocker.install(
                                manager, networkRule, timeoutMs);
                OntologyNetworkSupport.UnsupportedImportFallback fallback =
                        OntologyNetworkSupport.UnsupportedImportFallback.install(manager)) {
            OntologyImportResolver.addWorkspaceImportMappers(manager, workspaceMappings, blocker);
            // Register the source-adjacent catalog last. OWLAPI gives the most recently added mapper
            // priority, so version-controlled project resolution overrides stale interactive hints.
            OntologyImportResolver.addFolderCatalogMapper(manager, normalized, blocker);
            OWLOntology primary =
                    manager.loadOntologyFromOntologyDocument(
                            OntologyImportResolver.documentSource(
                                    normalized, timeoutMs, networkRule),
                            config);
            OntologyNetworkSupport.finishUnsupportedImports(
                    primary, fallback, unresolvedImports, missingImports, normalized);
            blocker.resolveBlocked(normalized, unresolvedImports, missingImports, lockRequired,
                    tolerateBlockedNetwork, blockedImports);
            return new LoadedDocument(
                    normalized,
                    manager,
                    primary,
                    manager.getOntologyDocumentIRI(primary),
                    unresolvedImports,
                    resolvedImportEdges(manager),
                    missingImports,
                    blockedImports);
        } catch (UnloadableImportException e) {
            throw strictImportFailure(normalized, e);
        } catch (OWLOntologyCreationException e) {
            throw new ToolArgException(
                    "Could not load ontology document '"
                            + normalized
                            + "': "
                            + OwlParsingErrors.conciseMessage(e));
        }
    }

    private static UiLoadAttempt fetchForUiProbe(
            Path normalizedPath,
            ProjectPolicy effectivePolicy,
            List<OntologyImportMapping> workspaceMappings,
            DirectAccessPolicy.NetworkRule networkRule) {
        String normalized = normalizedPath.toString();
        OWLOntologyManager manager = OwlManagers.createConcurrent();
        List<String> unresolvedImports = new ArrayList<>();
        List<OntologyNetworkSupport.BlockedImport> blockedImports = new ArrayList<>();
        manager.addMissingImportListener(
                event -> unresolvedImports.add(event.getImportedOntologyURI().toString()));
        OWLOntologyLoaderConfiguration config =
                new OWLOntologyLoaderConfiguration()
                        .setMissingImportHandlingStrategy(MissingImportsMode.WARN.strategy())
                        .setFollowRedirects(networkRule.followRedirects())
                        .setConnectionTimeout(UI_FETCH_TIMEOUT_MS);
        try (OntologyNetworkSupport.NetworkImportBlocker blocker =
                        OntologyNetworkSupport.NetworkImportBlocker.install(
                                manager, networkRule, UI_FETCH_TIMEOUT_MS);
                OntologyNetworkSupport.UnsupportedImportFallback fallback =
                        OntologyNetworkSupport.UnsupportedImportFallback.install(manager)) {
            OntologyImportResolver.addWorkspaceImportMappers(manager, workspaceMappings, blocker);
            OntologyImportResolver.addFolderCatalogMapper(manager, normalized, blocker);
            OWLOntology primary =
                    manager.loadOntologyFromOntologyDocument(
                            OntologyImportResolver.documentSource(
                                    normalized, UI_FETCH_TIMEOUT_MS, networkRule),
                            config);
            OntologyNetworkSupport.finishUnsupportedImports(
                    primary, fallback, unresolvedImports, MissingImportsMode.WARN, normalized);
            if (!blocker.hasBlocked() && !blocker.hasCatalogRefusal()) {
                blocker.resolveBlocked(normalized, unresolvedImports, MissingImportsMode.WARN,
                        false, false, blockedImports);
                return new UiLoadAttempt.Loaded(new LoadedDocument(
                        normalized,
                        manager,
                        primary,
                        manager.getOntologyDocumentIRI(primary),
                        unresolvedImports,
                        resolvedImportEdges(manager),
                        MissingImportsMode.WARN,
                        blockedImports));
            }
            if (!blocker.hasCatalogRefusal() && !blocker.hasSecurityGate()) {
                List<OntologyNetworkSupport.BlockedImport> entries = blocker.blockedEntries();
                boolean allPromptable = !entries.isEmpty() && entries.stream().allMatch(entry ->
                        (("network_denied".equals(entry.reason()) && entry.detail() == null)
                                        || "redirect_blocked".equals(entry.reason()))
                                && UiOntologyImportResolver.isPromptableRemoteImportIri(entry.iri()));
                if (allPromptable) {
                    String primaryOntologyIri = primary.getOntologyID().getOntologyIRI().isPresent()
                            ? primary.getOntologyID().getOntologyIRI().get().toString()
                            : null;
                    List<String> blockedIris = entries.stream()
                            .map(OntologyNetworkSupport.BlockedImport::iri)
                            .toList();
                    String failureMessage;
                    try {
                        blocker.resolveBlocked(normalized, unresolvedImports,
                                MissingImportsMode.WARN, false, false, blockedImports);
                        failureMessage = "Remote imports blocked.";
                    } catch (ToolArgException failure) {
                        failureMessage = failure.getMessage();
                    }
                    return new UiLoadAttempt.BlockedRemoteImports(
                            normalizedPath,
                            primaryOntologyIri,
                            blockedIris,
                            effectivePolicy,
                            failureMessage);
                }
            }
            blocker.resolveBlocked(normalized, unresolvedImports, MissingImportsMode.WARN,
                    false, false, blockedImports);
            return new UiLoadAttempt.Loaded(new LoadedDocument(
                    normalized,
                    manager,
                    primary,
                    manager.getOntologyDocumentIRI(primary),
                    unresolvedImports,
                    resolvedImportEdges(manager),
                    MissingImportsMode.WARN,
                    blockedImports));
        } catch (UnloadableImportException e) {
            throw strictImportFailure(normalized, e);
        } catch (OWLOntologyCreationException e) {
            throw new ToolArgException(
                    "Could not load ontology document '"
                            + normalized
                            + "': "
                            + OwlParsingErrors.conciseMessage(e));
        }
    }

    /**
     * Move the parsed document (and its import closure) into Protégé's shared manager and make the
     * primary ontology active. Replicates the success path of Protégé's {@code OntologyLoader}
     * (copyOntology MOVE for each not-already-loaded ontology, then setActiveOntology + fire
     * ONTOLOGY_LOADED), but with no modal UI. Runs on the EDT.
     */
    private static CallToolResult attach(
            OWLModelManager mm, LoadedDocument doc, boolean keepActive) {
        return attach(mm, doc, keepActive, null);
    }

    private static CallToolResult attach(
            OWLModelManager mm,
            LoadedDocument doc,
            boolean keepActive,
            Map<String, Object> lockVerification) {
        return attach(null, mm, doc, keepActive, false, false, lockVerification);
    }

    private static CallToolResult attach(
            ToolContext ctx,
            OWLModelManager mm,
            LoadedDocument doc,
            boolean keepActive,
            boolean reload,
            boolean force,
            Map<String, Object> lockVerification) {
        OWLOntology prevActive = mm.getActiveOntology();
        OWLOntologyManager target = mm.getOWLOntologyManager();
        OWLOntologyID primaryId = doc.primary.getOntologyID();

        OWLOntology stalePrimary = reload ? findReloadTarget(mm, primaryId, doc.documentIri) : null;
        boolean dirtyDiscarded = false;
        if (stalePrimary != null) {
            boolean dirty = isDirty(mm, stalePrimary);
            if (dirty && !force) {
                String label = OntologyImportResolver.ontologyLabel(stalePrimary.getOntologyID());
                throw new ToolArgException("dirty_ontology",
                        "Loaded ontology '" + label + "' has unsaved edits; save it or pass "
                                + "force=true to discard unsaved edits and reload from disk.",
                        Map.of("ontology_iri", label, "dirty", true, "reload", true), false);
            }
            dirtyDiscarded = dirty;
        }

        for (ResolvedImport edge : doc.resolvedEdges) {
            OWLOntology existing = target.getImportedOntology(edge.declaration);
            if (existing != null && !existing.equals(stalePrimary)
                    && !existing.getOntologyID().equals(edge.targetId)) {
                throw new ToolArgException(
                        "Could not attach the loaded import closure: import '"
                                + edge.declaration.getIRI()
                                + "' already resolves in the workspace to "
                                + OntologyImportResolver.ontologyLabel(existing.getOntologyID())
                                + " instead of "
                                + OntologyImportResolver.ontologyLabel(edge.targetId)
                                + ".");
            }
        }

        boolean reloaded = false;
        boolean wasStaleActive = stalePrimary != null && stalePrimary.equals(prevActive);
        OWLOntology placeholder = null;
        if (stalePrimary != null) {
            if (stalePrimary.equals(mm.getActiveOntology())) {
                OWLOntology temporaryActive = firstOtherOntology(mm, stalePrimary);
                if (temporaryActive == null) {
                    try {
                        placeholder = target.createOntology(
                                IRI.create("urn:protege-mcp:reload-placeholder:" + UUID.randomUUID()));
                        temporaryActive = placeholder;
                    } catch (OWLOntologyCreationException e) {
                        throw new ToolArgException("reload_failed",
                                "Could not allocate temporary workspace placeholder for reload: "
                                        + e.getMessage(),
                                Map.of(), false);
                    }
                }
                mm.setActiveOntology(temporaryActive);
            }
            rebindMetricsPanelsBeforeRemoval(ctx, stalePrimary, mm.getActiveOntology());
            if (!mm.removeOntology(stalePrimary)) {
                if (wasStaleActive) {
                    mm.setActiveOntology(stalePrimary);
                }
                removePlaceholderQuietly(ctx, mm, target, placeholder);
                throw new ToolArgException("reload_failed",
                        "Protégé refused to unload '"
                                + OntologyImportResolver.ontologyLabel(stalePrimary.getOntologyID())
                                + "' before reloading.",
                        Map.of("ontology_iri",
                                OntologyImportResolver.ontologyLabel(stalePrimary.getOntologyID())),
                        false);
            }
            // The undo/redo stacks still hold changes bound to the object just removed; undoing them
            // would "succeed" against a detached ontology while the live one keeps the edit.
            mm.getHistoryManager().clear();
            reloaded = true;
        }

        OWLOntology primaryManaged = null;
        int moved = 0;
        int alreadyLoaded = 0;
        List<OWLOntology> movedOntologies = new ArrayList<>();
        // Snapshot the closure before moving (MOVE removes ontologies from the loading manager).
        for (OWLOntology parsed : new ArrayList<>(doc.manager.getOntologies())) {
            boolean isPrimary = parsed.getOntologyID().equals(primaryId);
            if (mm.getOntologies().contains(parsed)) {
                // An ontology with this id is already open; keep Protégé's managed instance.
                alreadyLoaded++;
                if (isPrimary) {
                    primaryManaged = managedById(mm, primaryId);
                }
            } else {
                try {
                    target.copyOntology(parsed, OntologyCopy.MOVE);
                } catch (OWLOntologyCreationException e) {
                    removePlaceholderQuietly(ctx, mm, target, placeholder);
                    throw new ToolArgException(
                            "Could not add the loaded ontology to the workspace: "
                                    + (e.getMessage() == null
                                            ? e.getClass().getSimpleName()
                                            : e.getMessage()));
                }
                moved++;
                movedOntologies.add(parsed);
                if (isPrimary) {
                    primaryManaged = parsed;
                    if (doc.documentIri != null) {
                        target.setOntologyDocumentIRI(parsed, doc.documentIri);
                    }
                }
            }
        }
        if (primaryManaged == null) {
            OWLOntology byId = managedById(mm, primaryId);
            primaryManaged = byId != null ? byId : doc.primary;
        }

        List<OWLOntologyIRIMapper> attachedMappers = new ArrayList<>();
        try {
            restoreResolvedImportEdges(mm, doc.resolvedEdges, attachedMappers);
        } catch (RuntimeException failure) {
            attachedMappers.forEach(target.getIRIMappers()::remove);
            // Activation has not happened yet. Move only ontologies added by this call back into
            // their throwaway manager so an attachment failure leaves the live workspace unchanged.
            for (int i = movedOntologies.size() - 1; i >= 0; i--) {
                OWLOntology movedOntology = movedOntologies.get(i);
                OWLOntology managed = managedById(mm, movedOntology.getOntologyID());
                if (managed != null) {
                    try {
                        doc.manager.copyOntology(managed, OntologyCopy.MOVE);
                    } catch (OWLOntologyCreationException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                    }
                }
            }
            removePlaceholderQuietly(ctx, mm, target, placeholder);
            throw failure;
        }

        // Activate the loaded primary FIRST: a real setActiveOntology recomputes Protégé's
        // active-ontologies (imports-closure) cache that the entity finder and renderers read. A
        // no-op setActiveOntology to the already-active ontology does NOT recompute it, so merely
        // firing ACTIVE_ONTOLOGY_CHANGED while keeping the active ontology is not enough.
        mm.setActiveOntology(primaryManaged);
        mm.fireEvent(EventType.ONTOLOGY_LOADED);
        removePlaceholderQuietly(ctx, mm, target, placeholder);
        // Register the primary logical -> document IRI mapping so later direct loads/save find it.
        if (!primaryId.isAnonymous()
                && doc.documentIri != null
                && primaryId.getDefaultDocumentIRI().isPresent()) {
            addSimpleMapperIfNeeded(
                    target, primaryId.getDefaultDocumentIRI().get(), doc.documentIri);
        }
        // keep_active: switch BACK to the caller's prior edit target unless prevActive itself was reloaded.
        boolean keptActive =
                keepActive
                        && prevActive != null
                        && !wasStaleActive
                        && !prevActive.equals(primaryManaged)
                        && mm.getOntologies().contains(prevActive);
        OWLOntology finalActive = keptActive ? prevActive : primaryManaged;
        if (keptActive) {
            mm.setActiveOntology(prevActive);
            mm.fireEvent(EventType.ACTIVE_ONTOLOGY_CHANGED);
        }
        if (ctx != null && (reloaded || moved > 0)) {
            invalidateCaches(ctx);
        }
        Map<String, Object> active = new LinkedHashMap<>();
        active.put("axioms", finalActive.getAxiomCount());
        active.put("logical_axioms", finalActive.getLogicalAxiomCount());
        active.put("direct_imports", finalActive.getImportsDeclarations().size());
        active.put("ontology_annotations", finalActive.getAnnotations().size());
        ImportTools.ImportReport workspaceImports = ImportTools.analyze(primaryManaged);
        List<Map<String, Object>> importDetails = OntologyNetworkSupport.importFailureDetails(
                doc.unresolvedImports, doc.blockedImports, doc.missingImports);
        String baseNote = reloaded
                ? "Reloaded from disk into the workspace. Reloading is not on the undo stack "
                        + "(undo_change cannot revert it)."
                : (keptActive
                        ? "Loaded into the workspace; active ontology unchanged. Loading is"
                                + " not on the undo stack (undo_change cannot revert it)."
                        : "Loading is not on the undo stack (undo_change cannot revert it).");
        if (dirtyDiscarded) {
            baseNote += " Unsaved in-memory edits were discarded because force=true.";
        }
        if (!doc.blockedImports.isEmpty()) {
            baseNote += " Network-blocked imports were left unresolved; use write_catalog"
                    + " to map local offline files.";
        }
        Tools.Json result = Tools.json()
                .put("loaded_document", doc.normalized)
                .put(
                        "loaded_ontology",
                        OntologyImportResolver.ontologyLabel(primaryManaged.getOntologyID()))
                .put("loaded_axioms", primaryManaged.getAxiomCount())
                .put(
                        "active_ontology",
                        OntologyImportResolver.ontologyLabel(finalActive.getOntologyID()))
                .put("kept_active", keptActive)
                .put("reloaded", reloaded)
                .put("forced", force)
                .put("dirty_discarded", dirtyDiscarded)
                .putIfNotNull(
                        "document_iri", doc.documentIri == null ? null : doc.documentIri.toString())
                .put("active", active)
                .put("added_ontologies", moved)
                .put("already_loaded", alreadyLoaded)
                .put("workspace_ontologies", mm.getOntologies().size())
                .put("missing_imports_mode", doc.missingImports.value())
                .put("resolved_imports", workspaceImports.resolvedImports)
                .put("unresolved_imports", doc.missingImports.reported(doc.unresolvedImports))
                .putIfNotNull("import_lock_verification", lockVerification);
        if (!importDetails.isEmpty()) {
            result.put("unresolved_import_details", importDetails);
        }
        if (!doc.blockedImports.isEmpty()) {
            result.put("catalog_stub", OntologyNetworkSupport.writeCatalogGuidance(
                    doc.blockedImports.stream()
                            .map(OntologyNetworkSupport.BlockedImport::iri)
                            .toList()));
        }
        return result.put("note", baseNote).result();
    }

    /** Close a loaded ontology from the workspace cleanly with dirty-state and last-ontology guards. */
    static CallToolResult doClose(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String ontologyRef,
            boolean force) {
        return doClose(ctx, exchange, ontologyRef, force, false);
    }

    static CallToolResult doClose(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String ontologyRef,
            boolean force,
            boolean forceImported) {
        String label = ontologyRef == null || ontologyRef.isBlank() ? "active ontology" : ontologyRef.trim();
        CallToolResult denied = WriteTools.checkWriteAllowed(
                ctx, exchange, (force ? "force close " : "close ") + label);
        if (denied != null) {
            return denied;
        }
        return ctx.access().compute(mm -> {
            OWLOntology currentActive = mm.getActiveOntology();
            OWLOntology target = (ontologyRef == null || ontologyRef.isBlank())
                    ? currentActive
                    : OntologyDocumentTools.findLoadedOntology(mm, ontologyRef.trim());
            if (target == null) {
                throw new ToolArgException("not_found",
                        "No loaded ontology matches '" + ontologyRef.trim()
                                + "'. See list_ontologies for the loaded ontology ids.",
                        Map.of("ontology_iri", ontologyRef.trim()), false);
            }
            String closedIri = OntologyImportResolver.ontologyLabel(target.getOntologyID());
            boolean dirty = isDirty(mm, target);
            if (dirty && !force) {
                throw new ToolArgException("dirty_ontology",
                        "Ontology '" + closedIri + "' has unsaved edits; save it or pass "
                                + "force=true to discard unsaved changes.",
                        Map.of("ontology_iri", closedIri, "dirty", true), false);
            }
            Set<OWLOntology> open = mm.getOntologies();
            if (open.size() <= 1) {
                throw new ToolArgException("last_ontology_open",
                        "Cannot close '" + closedIri + "' because it is the only open ontology "
                                + "in Protégé. Load or create another ontology first, or use "
                                + "load_ontology(reload=true) to refresh it in place.",
                        Map.of("ontology_iri", closedIri, "remaining_count", open.size()), false);
            }
            List<String> importingOntologies = findImportingOntologies(mm, open, target);
            if (!importingOntologies.isEmpty() && !forceImported) {
                throw new ToolArgException("ontology_imported",
                        "Cannot close '" + closedIri + "' because it is in the imports closure of "
                                + "loaded ontology(ies): " + String.join(", ", importingOntologies)
                                + ". Close the importing ontology first, or pass force_imported=true "
                                + "to unload it anyway (leaving their imports closure unresolved).",
                        Map.of("ontology_iri", closedIri,
                                "importing_ontologies", importingOntologies), false);
            }
            boolean wasActive = target.equals(currentActive);
            OWLOntology fallback = wasActive ? selectFallbackActive(mm, open, target) : currentActive;
            if (wasActive) {
                mm.setActiveOntology(fallback);
            }
            rebindMetricsPanelsBeforeRemoval(ctx, target, fallback);
            if (!mm.removeOntology(target)) {
                if (wasActive && currentActive != null) {
                    mm.setActiveOntology(currentActive);
                }
                throw new ToolArgException("close_failed",
                        "Protégé refused to remove ontology '" + closedIri + "' from the workspace.",
                        Map.of("ontology_iri", closedIri), false);
            }
            // Logged changes reference the removed ontology object; drop them so undo/redo cannot replay
            // onto a detached copy (or a later re-load of the same ontology id).
            mm.getHistoryManager().clear();
            if (wasActive) {
                mm.fireEvent(EventType.ACTIVE_ONTOLOGY_CHANGED);
            } else {
                mm.fireEvent(EventType.ONTOLOGY_LOADED);
            }
            invalidateCaches(ctx);
            OWLOntology finalActive = mm.getActiveOntology() != null ? mm.getActiveOntology() : fallback;
            String activeIri = OntologyImportResolver.ontologyLabel(finalActive.getOntologyID());
            int remainingCount = mm.getOntologies().size();
            String note = dirty && force
                    ? "Closed ontology and discarded unsaved edits (force=true). Closing is not on "
                            + "the undo stack (undo_change cannot revert it)."
                    : "Closed ontology from the workspace. Closing is not on the undo stack "
                            + "(undo_change cannot revert it).";
            Tools.Json out = Tools.json()
                    .put("closed", true)
                    .put("closed_ontology_iri", closedIri)
                    .put("active_ontology_iri", activeIri)
                    .put("remaining_count", remainingCount)
                    .put("was_active", wasActive)
                    .put("forced", force)
                    .put("dirty_discarded", dirty && force)
                    .put("note", note);
            if (!importingOntologies.isEmpty()) {
                out.put("affected_importers", importingOntologies);
                out.put("warning", "Unloaded imported ontology with force_imported=true; the imports "
                        + "closure of " + String.join(", ", importingOntologies)
                        + " is now unresolved.");
            }
            return out.result();
        }, LOAD_TIMEOUT_MS);
    }

    private static List<String> findImportingOntologies(
            OWLModelManager mm, Set<OWLOntology> open, OWLOntology target) {
        OWLOntologyManager om = mm.getOWLOntologyManager();
        List<String> importers = new ArrayList<>();
        for (OWLOntology candidate : open) {
            if (candidate.equals(target)) {
                continue;
            }
            boolean importsTarget = candidate.getImportsClosure().contains(target);
            if (!importsTarget) {
                for (org.semanticweb.owlapi.model.OWLImportsDeclaration decl
                        : candidate.getImportsDeclarations()) {
                    if (target.equals(om.getImportedOntology(decl))) {
                        importsTarget = true;
                        break;
                    }
                }
            }
            if (importsTarget) {
                importers.add(OntologyImportResolver.ontologyLabel(candidate.getOntologyID()));
            }
        }
        Collections.sort(importers);
        return importers;
    }

    private static OWLOntology findReloadTarget(
            OWLModelManager mm, OWLOntologyID primaryId, IRI documentIri) {
        OWLOntology exact = primaryId.isAnonymous() ? null : managedById(mm, primaryId);
        if (exact != null) {
            return exact;
        }
        if (documentIri == null) {
            return null;
        }
        OWLOntologyManager mgr = mm.getOWLOntologyManager();
        for (OWLOntology candidate : mm.getOntologies()) {
            IRI existingDoc = mgr.getOntologyDocumentIRI(candidate);
            if (!documentIri.equals(existingDoc)) {
                continue;
            }
            OWLOntologyID cid = candidate.getOntologyID();
            if (primaryId.isAnonymous() && cid.isAnonymous()) {
                return candidate;
            }
            if (!primaryId.isAnonymous() && !cid.isAnonymous()
                    && primaryId.getOntologyIRI().equals(cid.getOntologyIRI())) {
                return candidate;
            }
        }
        return null;
    }

    private static OWLOntology firstOtherOntology(OWLModelManager mm, OWLOntology excluded) {
        for (OWLOntology candidate : mm.getOntologies()) {
            if (!candidate.equals(excluded)) {
                return candidate;
            }
        }
        return null;
    }

    private static OWLOntology selectFallbackActive(
            OWLModelManager mm, Set<OWLOntology> open, OWLOntology closing) {
        List<OWLOntology> remaining = new ArrayList<>();
        for (OWLOntology ont : open) {
            if (!ont.equals(closing)) {
                remaining.add(ont);
            }
        }
        Set<OWLOntology> importedByRemaining = new LinkedHashSet<>();
        OWLOntologyManager mgr = mm.getOWLOntologyManager();
        for (OWLOntology ont : remaining) {
            importedByRemaining.addAll(mgr.getDirectImports(ont));
        }
        remaining.sort(Comparator
                .comparing((OWLOntology ont) -> importedByRemaining.contains(ont))
                .thenComparing(ont -> OntologyImportResolver.ontologyLabel(ont.getOntologyID())));
        return remaining.get(0);
    }

    private static boolean isDirty(OWLModelManager mm, OWLOntology target) {
        Set<OWLOntology> dirty = mm.getDirtyOntologies();
        return dirty != null && dirty.contains(target);
    }

    private static void removePlaceholderQuietly(
            ToolContext ctx,
            OWLModelManager mm,
            OWLOntologyManager mgr,
            OWLOntology placeholder) {
        if (placeholder == null) {
            return;
        }
        rebindMetricsPanelsBeforeRemoval(ctx, placeholder, mm.getActiveOntology());
        try {
            if (!mm.removeOntology(placeholder) && mgr.contains(placeholder)) {
                mgr.removeOntology(placeholder);
            }
        } catch (RuntimeException ignored) {
            // Cleanup after active swap must never obscure the primary outcome.
        }
    }

    /**
     * Rebind every {@link MetricsPanel} in the workspace to {@code replacement} before an ontology
     * is removed from {@link OWLOntologyManager}.
     *
     * <p>Protégé's {@code AbstractActiveOntologyViewComponent} defers {@code updateView()} while
     * its tab is hidden ({@code !isShowing()}). If the ontology held by a hidden
     * {@link MetricsPanel} is removed from its manager first, OWLAPI's
     * {@code AbstractOWLMetric.setOntology()} later throws {@code IllegalStateException}
     * ("Manager on ontology ... is null") while removing its listener from the detached ontology,
     * permanently stranding the metric and breaking Active ontology tab switches and repaints.
     */
    static void rebindMetricsPanelsBeforeRemoval(
            ToolContext ctx, OWLOntology ontologyBeingRemoved, OWLOntology replacement) {
        if (ctx == null
                || ctx.access() == null
                || replacement == null
                || replacement.equals(ontologyBeingRemoved)) {
            return;
        }
        OWLEditorKit editorKit = ctx.access().getEditorKit();
        if (editorKit == null) {
            return;
        }
        OWLWorkspace workspace;
        try {
            workspace = editorKit.getOWLWorkspace();
        } catch (RuntimeException ignored) {
            // Partially initialized/disposed kits or headless test doubles may have a null workspaceManager.
            return;
        }
        if (workspace == null) {
            return;
        }
        rebindMetricsPanelsInWorkspace(workspace, replacement);
    }

    static void rebindMetricsPanelsInWorkspace(OWLWorkspace workspace, OWLOntology replacement) {
        if (workspace == null || replacement == null) {
            return;
        }
        Set<MetricsPanel> panels = Collections.newSetFromMap(new IdentityHashMap<>());
        collectMetricsPanels(workspace, panels);
        Set<WorkspaceTab> tabs = workspace.getWorkspaceTabs();
        if (tabs != null) {
            for (WorkspaceTab tab : tabs) {
                collectMetricsPanels(tab, panels);
                if (tab instanceof WorkspaceViewsTab viewsTab && viewsTab.getViewsPane() != null) {
                    Set<View> views = viewsTab.getViewsPane().getViews();
                    if (views != null) {
                        for (View view : views) {
                            collectMetricsPanels(view, panels);
                            if (view != null) {
                                collectMetricsPanels(view.getViewComponent(), panels);
                            }
                        }
                    }
                }
            }
        }
        for (MetricsPanel panel : panels) {
            try {
                panel.updateView(replacement);
            } catch (RuntimeException ignored) {
                // Best-effort guard: a broken or already-disposed metrics panel must not abort reload/close.
            }
        }
    }

    private static void collectMetricsPanels(Component component, Set<MetricsPanel> out) {
        if (component == null) {
            return;
        }
        if (component instanceof MetricsPanel panel) {
            out.add(panel);
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectMetricsPanels(child, out);
            }
        }
    }

    private static void invalidateCaches(ToolContext ctx) {
        if (ctx == null) {
            return;
        }
        ctx.sparqlCache().invalidate();
        ctx.entitySearchCache().clear();
        ctx.revisions().invalidate();
    }

    /** The managed ontology in Protégé with the given id, or null if none is loaded. */
    private static OWLOntology managedById(OWLModelManager mm, OWLOntologyID id) {
        for (OWLOntology o : mm.getOntologies()) {
            if (o.getOntologyID().equals(id)) {
                return o;
            }
        }
        return null;
    }

    /** Snapshot the loader manager's declaration-to-target cache before MOVE discards it. */
    private static List<ResolvedImport> resolvedImportEdges(OWLOntologyManager manager) {
        List<ResolvedImport> edges = new ArrayList<>();
        List<OWLOntology> sources = new ArrayList<>(manager.getOntologies());
        sources.sort(
                (left, right) ->
                        OntologyImportResolver.ontologyLabel(left.getOntologyID())
                                .compareTo(
                                        OntologyImportResolver.ontologyLabel(
                                                right.getOntologyID())));
        for (OWLOntology source : sources) {
            List<OWLImportsDeclaration> declarations =
                    new ArrayList<>(source.getImportsDeclarations());
            declarations.sort(
                    (left, right) -> left.getIRI().toString().compareTo(right.getIRI().toString()));
            for (OWLImportsDeclaration declaration : declarations) {
                OWLOntology imported = manager.getImportedOntology(declaration);
                if (imported != null) {
                    edges.add(
                            new ResolvedImport(
                                    source.getOntologyID(), declaration, imported.getOntologyID()));
                }
            }
        }
        return List.copyOf(edges);
    }

    /** Rebuild the declaration cache that OWLAPI's {@code copyOntology(MOVE)} does not transfer. */
    private static void restoreResolvedImportEdges(
            OWLModelManager mm,
            List<ResolvedImport> edges,
            List<OWLOntologyIRIMapper> addedMappers) {
        OWLOntologyManager manager = mm.getOWLOntologyManager();
        OWLOntologyLoaderConfiguration config =
                new OWLOntologyLoaderConfiguration()
                        .setMissingImportHandlingStrategy(
                                org.semanticweb.owlapi.model.MissingImportHandlingStrategy
                                        .THROW_EXCEPTION)
                        .setFollowRedirects(false);
        for (ResolvedImport edge : edges) {
            OWLOntology expected = managedById(mm, edge.targetId);
            if (expected == null) {
                throw new ToolArgException(
                        "Could not attach the loaded import closure: resolved target "
                                + OntologyImportResolver.ontologyLabel(edge.targetId)
                                + " is absent from the workspace.");
            }
            OWLOntology actual = manager.getImportedOntology(edge.declaration);
            if (actual == null) {
                IRI document = manager.getOntologyDocumentIRI(expected);
                OWLOntologyIRIMapper mapper =
                        addSimpleMapperIfNeeded(manager, edge.declaration.getIRI(), document);
                if (mapper != null) {
                    addedMappers.add(mapper);
                }
                manager.makeLoadImportRequest(edge.declaration, config);
                actual = manager.getImportedOntology(edge.declaration);
                if (actual == null) {
                    actual = retryAfterClearingStaleImportMarker(mm, manager, edge, config);
                }
            }
            if (actual == null || !actual.getOntologyID().equals(edge.targetId)) {
                throw new ToolArgException(
                        "Could not attach the loaded import closure: import '"
                                + edge.declaration.getIRI()
                                + "' did not reconnect to "
                                + OntologyImportResolver.ontologyLabel(edge.targetId)
                                + ". Likely cause: an earlier failed load of that import IRI left a"
                                + " stale failed-import marker on this workspace manager, which"
                                + " turns later load requests for the IRI into silent no-ops.");
            }
        }
    }

    /**
     * Clear a stale failed-import marker and retry the reconnect once. In OWLAPI 4.5.29, {@code
     * OWLOntologyManagerImpl.makeLoadImportRequest} is entirely guarded by {@code
     * !importedIRIs.containsKey(iri)}, and a FAILED live-manager load of an import IRI leaves a
     * permanent raw marker under that key (the put precedes {@code loadImports}; failure never
     * removes it, and {@code removeOntology} only clears OntologyID values) — so a later request
     * for the same IRI is a silent no-op. The only change that clears the key is a {@code
     * RemoveImport} (see {@code checkForImportsChange}); re-adding the declaration restores the
     * source ontology unchanged WITHOUT triggering a load (an {@code AddImport} only re-maps
     * against already-managed ontologies), after which the load request can finally run.
     */
    private static OWLOntology retryAfterClearingStaleImportMarker(
            OWLModelManager mm,
            OWLOntologyManager manager,
            ResolvedImport edge,
            OWLOntologyLoaderConfiguration config) {
        OWLOntology sourceOntology = managedById(mm, edge.sourceId);
        if (sourceOntology == null
                || !sourceOntology.getImportsDeclarations().contains(edge.declaration)) {
            return null;
        }
        manager.applyChanges(
                List.of(
                        new RemoveImport(sourceOntology, edge.declaration),
                        new AddImport(sourceOntology, edge.declaration)));
        manager.makeLoadImportRequest(edge.declaration, config);
        return manager.getImportedOntology(edge.declaration);
    }

    /**
     * Add a highest-priority exact mapper unless the currently effective mapping is already exact.
     */
    private static OWLOntologyIRIMapper addSimpleMapperIfNeeded(
            OWLOntologyManager manager, IRI logical, IRI document) {
        for (OWLOntologyIRIMapper existing : manager.getIRIMappers()) {
            IRI mapped;
            try {
                mapped = existing.getDocumentIRI(logical);
            } catch (RuntimeException ignored) {
                continue;
            }
            if (mapped != null) {
                if (document.equals(mapped)) {
                    return null;
                }
                break;
            }
        }
        SimpleIRIMapper mapper = new SimpleIRIMapper(logical, document);
        manager.getIRIMappers().add(mapper);
        return mapper;
    }

    private record ResolvedImport(
            OWLOntologyID sourceId, OWLImportsDeclaration declaration, OWLOntologyID targetId) {}

    public static final class LoadedDocument {
        final String normalized;
        final OWLOntologyManager manager;
        final OWLOntology primary;
        final IRI documentIri;
        final List<String> unresolvedImports;
        final List<ResolvedImport> resolvedEdges;
        final MissingImportsMode missingImports;
        final List<OntologyNetworkSupport.BlockedImport> blockedImports;

        public int resolvedImportCount() {
            return resolvedEdges == null ? 0 : resolvedEdges.size();
        }

        LoadedDocument(
                String normalized,
                OWLOntologyManager manager,
                OWLOntology primary,
                IRI documentIri,
                List<String> unresolvedImports,
                List<ResolvedImport> resolvedEdges,
                MissingImportsMode missingImports) {
            this(normalized, manager, primary, documentIri, unresolvedImports, resolvedEdges,
                    missingImports, List.of());
        }

        LoadedDocument(
                String normalized,
                OWLOntologyManager manager,
                OWLOntology primary,
                IRI documentIri,
                List<String> unresolvedImports,
                List<ResolvedImport> resolvedEdges,
                MissingImportsMode missingImports,
                List<OntologyNetworkSupport.BlockedImport> blockedImports) {
            this.normalized = normalized;
            this.manager = manager;
            this.primary = primary;
            this.documentIri = documentIri;
            this.unresolvedImports = unresolvedImports;
            this.resolvedEdges = resolvedEdges;
            this.missingImports = missingImports;
            this.blockedImports = blockedImports == null ? List.of() : List.copyOf(blockedImports);
        }

        public OWLOntology primary() {
            return primary;
        }

        public List<String> unresolvedImports() {
            return List.copyOf(unresolvedImports);
        }

        public OWLOntologyID primaryOntologyId() {
            return primary.getOntologyID();
        }
    }
}
