package io.github.hakjuoh.protege_mcp.tools;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;

import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.external.DefaultExternalProviderGateway;
import io.github.hakjuoh.protege_mcp.external.ExternalProviderGateway;
import io.github.hakjuoh.protege_mcp.reasoner.MaterializationArtifactStore;
import io.github.hakjuoh.protege_mcp.reasoner.MaterializationService;
import io.github.hakjuoh.protege_mcp.jobs.JobHashes;
import io.github.hakjuoh.protege_mcp.jobs.JobAdmission;
import io.github.hakjuoh.protege_mcp.jobs.JobOwner;
import io.github.hakjuoh.protege_mcp.jobs.JobService;
import io.github.hakjuoh.protege_mcp.jobs.JobStartResult;
import io.github.hakjuoh.protege_mcp.jobs.JobSubmission;
import io.github.hakjuoh.protege_mcp.jobs.JobType;

/**
 * Everything a tool handler needs: the EDT-marshalling {@link OntologyAccess} and the owning
 * {@link McpServerController} (for live read-only / write-confirmation gates).
 *
 * <p>Also carries the server-level {@linkplain #writeLock() write mutex}. MCP handlers run on
 * multi-threaded transport threads ({@code immediateExecution(true)}) and {@link OntologyAccess#compute}
 * only serialises each <em>individual</em> EDT hop, holding no lock across a multi-hop sequence. A tool
 * that must keep the model coherent across several hops - notably change-set-backed verified apply, whose
 * isolated preflight and final revision/policy revalidation precede one live commit - takes this lock so
 * two such calls cannot interleave. One instance is built per server start and threaded to every provider,
 * so it is effectively server-wide. (Interactive GUI edits cannot take the lock; tools additionally detect
 * an intervening change, so the lock is the fast path, not the only guard.)
 */
public final class ToolContext {

    private final OntologyAccess access;
    private final McpServerController controller;
    private final WriteConfirmer confirmer;
    private final ReentrantLock writeLock = new ReentrantLock();
    private final SparqlSnapshotCache sparqlCache = new SparqlSnapshotCache();
    private final EntitySearch.Cache entitySearchCache = new EntitySearch.Cache();
    private final EntitySearchPolicyCache entitySearchPolicy = new EntitySearchPolicyCache();
    private final WorkspaceRevisionTracker revisions = new WorkspaceRevisionTracker();
    private final ChangeSetStore changeSets = new ChangeSetStore();
    private final io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache sessionQcCache =
            new io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache();
    private final WorkspaceAudit audit;
    private final WindowJobRuntime jobRuntime;
    private final ReasonerCancellationProbe reasonerCancellation =
            new ReasonerCancellationProbe();
    private final PrincipalExecutionGate executions = new PrincipalExecutionGate();
    private final ExternalProviderGateway externalProviders;
    private final MaterializationService materializations = new MaterializationService(
            java.time.Clock.systemUTC());
    private final MaterializationArtifactStore materializationArtifacts =
            new MaterializationArtifactStore(java.time.Clock.systemUTC(), 32, 128L * 1024 * 1024);
    private final AssistantGrantStore assistantGrants = new AssistantGrantStore();
    private final ConcurrentHashMap<String, String> turnWriteAllowances = new ConcurrentHashMap<>();
    private volatile InteractivePromptGateway directGateway;
    private volatile UiContextGateway uiContextGateway;
    private volatile io.github.hakjuoh.protege_mcp.plugins.PluginDiscoveryService pluginDiscovery =
            new io.github.hakjuoh.protege_mcp.plugins.PluginDiscoveryService();
    private final PluginBridgeTools.SwrlExecutionCache swrlExecutionCache =
            new PluginBridgeTools.SwrlExecutionCache();
    private final CopyOnWriteArrayList<InteractivePromptGateway> registeredGateways =
            new CopyOnWriteArrayList<>();
    private final InteractivePromptGateway dispatchingGateway = new DispatchingPromptGateway();
    private final AtomicBoolean disposalStarted = new AtomicBoolean();

    public ToolContext(OntologyAccess access, McpServerController controller) {
        this(access, controller, null);
    }

    public ToolContext(OntologyAccess access, McpServerController controller, WriteConfirmer confirmer) {
        this(access, controller, confirmer, new DefaultExternalProviderGateway());
    }

    ToolContext(OntologyAccess access, McpServerController controller, WriteConfirmer confirmer,
            ExternalProviderGateway externalProviders) {
        this.access = access;
        this.controller = controller;
        this.confirmer = confirmer;
        this.externalProviders = java.util.Objects.requireNonNull(
                externalProviders, "externalProviders");
        this.audit = new WorkspaceAudit(this);
        this.jobRuntime = new WindowJobRuntime(audit);
        this.uiContextGateway = UiContextGateway.protegeDefault(access);
        scheduleUiContextAttach();
        if (access != null && access.getEditorKit() != null && !java.awt.GraphicsEnvironment.isHeadless()) {
            this.pluginDiscovery.warmUpAvailableBridgesAsync();
        }
    }

    private void scheduleUiContextAttach() {
        if (access == null || access.getEditorKit() == null || java.awt.GraphicsEnvironment.isHeadless()) {
            return;
        }
        UiContextGateway gateway = this.uiContextGateway;
        if (gateway == null) {
            return;
        }
        try {
            if (javax.swing.SwingUtilities.isEventDispatchThread()) {
                gateway.attachIfAvailable();
            } else {
                javax.swing.SwingUtilities.invokeLater(gateway::attachIfAvailable);
            }
        } catch (RuntimeException ignored) {
            // Headless / no EDT: lazy attach on first readContext call still handles live workspaces.
        }
    }

    UiContextGateway uiContextGateway() {
        return uiContextGateway;
    }

    public io.github.hakjuoh.protege_mcp.plugins.PluginDiscoveryService pluginDiscovery() {
        return pluginDiscovery;
    }

    public void setPluginDiscovery(
            io.github.hakjuoh.protege_mcp.plugins.PluginDiscoveryService discovery) {
        this.pluginDiscovery = discovery == null
                ? new io.github.hakjuoh.protege_mcp.plugins.PluginDiscoveryService()
                : discovery;
        this.swrlExecutionCache.clear();
    }

    PluginBridgeTools.SwrlExecutionCache swrlExecutionCache() {
        return swrlExecutionCache;
    }

    void setUiContextGateway(UiContextGateway gateway) {
        UiContextGateway previous = this.uiContextGateway;
        this.uiContextGateway = gateway == null ? UiContextGateway.protegeDefault(access) : gateway;
        if (previous != null && previous != this.uiContextGateway) {
            previous.dispose();
        }
    }

    public OntologyAccess access() {
        return access;
    }

    public McpServerController controller() {
        return controller;
    }

    /**
     * The injected write-confirmation gate (the Swing dialog at runtime), or {@code null} when none is
     * wired - e.g. in headless tests. With confirmation enabled and no confirmer, writes fail closed.
     */
    public WriteConfirmer confirmer() {
        return confirmer;
    }

    /** The server-level write mutex (see the class doc). */
    public ReentrantLock writeLock() {
        return writeLock;
    }

    /** The edit-versioned SPARQL snapshot cache (one per server), shared by {@code sparql_query}. */
    SparqlSnapshotCache sparqlCache() {
        return sparqlCache;
    }

    /** Revision-keyed lexical index shared by {@code search_entities} calls. */
    EntitySearch.Cache entitySearchCache() {
        return entitySearchCache;
    }

    EntitySearchPolicyCache entitySearchPolicy() {
        return entitySearchPolicy;
    }

    /** Per-window revision clock used by previews, commits, verified saves, and revision reads. */
    WorkspaceRevisionTracker revisions() {
        return revisions;
    }

    ChangeSetStore changeSets() {
        return changeSets;
    }

    io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache sessionQcCache() {
        return sessionQcCache;
    }

    WorkspaceAudit audit() {
        return audit;
    }

    public PrincipalExecutionGate executions() {
        return executions;
    }

    JobService jobs() {
        return jobRuntime.service();
    }

    JobAdmission reserveJob(io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy,
            JobOwner owner, JobType type, String idempotencyKey) {
        return jobRuntime.reserve(policy, owner, type, idempotencyKey);
    }

    JobStartResult startJob(JobSubmission submission, JobAdmission admission) {
        return jobRuntime.start(submission, admission);
    }

    ReasonerCancellationProbe reasonerCancellation() {
        return reasonerCancellation;
    }

    ExternalProviderGateway externalProviders() {
        return externalProviders;
    }

    MaterializationService materializations() {
        return materializations;
    }

    MaterializationArtifactStore materializationArtifacts() {
        return materializationArtifacts;
    }

    public AssistantGrantStore assistantGrants() {
        return assistantGrants;
    }

    public InteractivePromptGateway interactivePromptGateway() {
        return registeredGateways.isEmpty() ? directGateway : dispatchingGateway;
    }

    public void setInteractivePromptGateway(InteractivePromptGateway gateway) {
        this.directGateway = gateway;
    }

    public void registerInteractivePromptGateway(InteractivePromptGateway gateway) {
        if (gateway != null) {
            registeredGateways.addIfAbsent(gateway);
            scheduleUiContextAttach();
        }
    }

    public void unregisterInteractivePromptGateway(InteractivePromptGateway gateway) {
        if (gateway != null) {
            registeredGateways.remove(gateway);
        }
    }

    public void cancelPendingPromptsForGrant(String grantId) {
        if (grantId == null) {
            return;
        }
        InteractivePromptGateway direct = directGateway;
        if (direct != null) {
            direct.cancelPendingForGrant(grantId);
        }
        for (InteractivePromptGateway gateway : registeredGateways) {
            gateway.cancelPendingForGrant(grantId);
        }
    }

    public void cancelAllPendingPrompts() {
        InteractivePromptGateway direct = directGateway;
        if (direct != null) {
            direct.cancelAllPending();
        }
        for (InteractivePromptGateway gateway : registeredGateways) {
            gateway.cancelAllPending();
        }
    }

    boolean isTurnWriteAllowed(String grantId) {
        return grantId != null && turnWriteAllowances.containsKey(grantId);
    }

    void allowTurnWrites(String grantId) {
        allowTurnWrites("", grantId);
    }

    void allowTurnWrites(String clientId, String grantId) {
        if (grantId != null && !grantId.isBlank()) {
            turnWriteAllowances.put(grantId, clientId == null ? "" : clientId);
        }
    }

    public int revokeExternalClient(String clientId) {
        if (clientId != null) {
            turnWriteAllowances.entrySet().removeIf(entry -> clientId.equals(entry.getValue()));
        }
        return externalProviders.revokeClient(clientId)
                + jobs().revokeClient(JobHashes.digest(clientId))
                + assistantGrants.revokeForClient(clientId);
    }

    public int revokeExternalGrant(String clientId, String grantId) {
        if (grantId != null) {
            turnWriteAllowances.remove(grantId);
            cancelPendingPromptsForGrant(grantId);
        }
        return externalProviders.revokeGrant(clientId, grantId)
                + jobs().revokeGrant(
                        JobHashes.digest(clientId), JobHashes.digest(grantId))
                + assistantGrants.revokeForTurn(clientId, grantId);
    }

    public int revokeAssistantSessionGrants(String clientId, String reason) {
        if (clientId == null || clientId.isBlank()) {
            return 0;
        }
        turnWriteAllowances.entrySet().removeIf(entry -> clientId.equals(entry.getValue()));
        int removed = assistantGrants.revokeForClient(clientId);
        if (removed > 0 && access != null) {
            AuthenticatedPrincipal actor = new AuthenticatedPrincipal(
                    1, "assistant:session", clientId, "Ontology Assistant", Set.of(), null);
            Runnable auditTask = () -> {
                try {
                    audit.recordAssistantGrant(
                            "assistant.grant.revoked", actor, "session:all",
                            reason == null ? "revoked" : reason, "session", null, true);
                } catch (RuntimeException ignored) {
                    // Best-effort audit during teardown or when workspace is unavailable.
                }
            };
            if (javax.swing.SwingUtilities.isEventDispatchThread()) {
                Thread t = new Thread(auditTask, "protege-mcp-grant-revoke-audit");
                t.setDaemon(true);
                t.start();
            } else {
                auditTask.run();
            }
        }
        return removed;
    }

    private final class DispatchingPromptGateway implements InteractivePromptGateway {
        private InteractivePromptGateway delegateFor(AuthenticatedPrincipal principal) {
            if (principal == null) {
                return null;
            }
            for (InteractivePromptGateway gateway : registeredGateways) {
                if (gateway.handles(principal)) {
                    return gateway;
                }
            }
            InteractivePromptGateway direct = directGateway;
            return direct != null && direct.handles(principal) ? direct : null;
        }

        @Override
        public boolean handles(AuthenticatedPrincipal principal) {
            return delegateFor(principal) != null;
        }

        @Override
        public WriteDecision confirmWrite(AuthenticatedPrincipal principal, String summary) {
            InteractivePromptGateway target = delegateFor(principal);
            return target != null ? target.confirmWrite(principal, summary) : WriteDecision.DENY;
        }

        @Override
        public CapabilityDecision confirmCapability(
                AuthenticatedPrincipal principal, String capability, String target, String reason) {
            InteractivePromptGateway delegate = delegateFor(principal);
            return delegate != null
                    ? delegate.confirmCapability(principal, capability, target, reason)
                    : CapabilityDecision.DENY;
        }

        @Override
        public ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request) {
            InteractivePromptGateway target = delegateFor(principal);
            return target != null
                    ? target.askChoice(principal, request)
                    : new ChoiceResponse(false, null, null, null, "unavailable");
        }

        @Override
        public void cancelPendingForGrant(String grantId) {
            cancelPendingPromptsForGrant(grantId);
        }

        @Override
        public void cancelAllPending() {
            cancelAllPendingPrompts();
        }

        @Override
        public void notifyGrantStateChanged() {
            InteractivePromptGateway direct = directGateway;
            if (direct != null) {
                direct.notifyGrantStateChanged();
            }
            for (InteractivePromptGateway gateway : List.copyOf(registeredGateways)) {
                gateway.notifyGrantStateChanged();
            }
        }
    }

    /**
     * Release server-scoped resources when the owning server stops: removes the SPARQL cache's model
     * listeners (on the EDT) and drops its cached snapshots. Best-effort - a shutting-down or unresponsive
     * EDT never blocks server stop. Idempotent.
     *
     * <p>The bounded {@link OntologyAccess#compute} cancels its queued body on timeout, so a busy EDT
     * would leave the listeners attached (they only die with the model manager on a FULL window close,
     * not on a Stop/restart where the same manager survives). To avoid that leak, on timeout we re-post
     * the (idempotent, EDT-safe) listener removal via a plain, un-cancelled {@code invokeLater} so it
     * still runs once the EDT frees up.
     */
    public void dispose() {
        if (!disposalStarted.compareAndSet(false, true)) return;
        // Stop accepting handlers immediately. Waiting with an active handler could deadlock the
        // EDT or block server stop/restart, so only an already-drained context cleans synchronously.
        executions.beginShutdown();
        cancelAllPendingPrompts();
        jobRuntime.close();
        if (javax.swing.SwingUtilities.isEventDispatchThread() || !executions.isDrained()) {
            Thread cleanup = new Thread(this::disposeAfterDrain,
                    "protege-mcp-tool-context-dispose");
            cleanup.setDaemon(true);
            cleanup.start();
            return;
        }
        disposeAfterDrain();
    }

    private void disposeAfterDrain() {
        // Cancel any pending prompts before awaiting execution drain so blocked tools unwind at once.
        cancelAllPendingPrompts();
        // Drain before erasing continuation/provider state needed by an in-flight mutation.
        executions.closeAndAwait();
        try {
            externalProviders.close();
        } catch (RuntimeException ignored) {
            // Best effort during shutdown; the context itself is no longer reachable afterward.
        }
        materializationArtifacts.clear();
        sessionQcCache.clear();
        assistantGrants.clear();
        turnWriteAllowances.clear();
        directGateway = null;
        registeredGateways.clear();
        try {
            access.compute(mm -> {
                sparqlCache.dispose();
                entitySearchCache.clear();
                entitySearchPolicy.clear();
                revisions.dispose();
                changeSets.dispose();
                uiContextGateway.dispose();
                return null;
            }, 5_000L);
        } catch (RuntimeException timedOutOrFailed) {
            try {
                javax.swing.SwingUtilities.invokeLater(() -> {
                    sparqlCache.dispose();
                    entitySearchCache.clear();
                    entitySearchPolicy.clear();
                    revisions.dispose();
                    changeSets.dispose();
                    uiContextGateway.dispose();
                });
            } catch (RuntimeException ignored) {
                // Headless / no EDT (e.g. a full shutdown): the listeners die with the model manager.
            }
        }
    }
}
