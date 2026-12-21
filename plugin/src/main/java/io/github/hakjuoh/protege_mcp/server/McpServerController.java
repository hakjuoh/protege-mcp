package io.github.hakjuoh.protege_mcp.server;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.tools.AssistantGrantStore;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway;
import io.github.hakjuoh.protege_mcp.tools.ToolCatalog;
import io.github.hakjuoh.protege_mcp.tools.ToolContext;
import io.github.hakjuoh.protege_mcp.tools.WriteConfirmer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;

/**
 * Owns the lifecycle and runtime state of the MCP server for one EditorKit (one Protege window).
 *
 * <p>Read/write helpers ({@link #isReadOnly()}, {@link #isConfirmWrites()}) and the bearer token
 * ({@link #getToken()}) read live from the preferences, so toggling them - or regenerating the token
 * in <em>any</em> window - takes effect on every live server in the process without a restart.
 * {@link #start()}/{@link #stop()} touch no Swing state and must be invoked off the EDT by callers.
 */
public final class McpServerController implements ManagedServer {

    private static final Logger log = LoggerFactory.getLogger(McpServerController.class);
    private static final long ASSISTANT_TOKEN_TTL_MS = 30L * 60_000L;
    private static final Set<String> ASSISTANT_READ = Set.of(Capability.ONTOLOGY_READ.value());
    private static final Set<String> ASSISTANT_WRITE = Set.of(
            Capability.ONTOLOGY_READ.value(), Capability.ONTOLOGY_CURATE.value(),
            Capability.ONTOLOGY_ADMIN.value(), Capability.ONTOLOGY_RELEASE.value(),
            Capability.FILESYSTEM_PROJECT_READ.value(),
            Capability.FILESYSTEM_PROJECT_WRITE.value());

    private final OntologyAccess access;
    private final WriteConfirmer confirmer;
    private final String assistantWindowId = UUID.randomUUID().toString();

    private volatile boolean running;
    /** The ceiling the RUNNING server enforces (fixed at start); null while stopped. */
    private volatile io.github.hakjuoh.protege_mcp.core.auth.ToolProfile enforcedToolProfile;
    private volatile int boundPort;
    private volatile int configuredPort;
    /** Last startup error if start() failed. */
    private volatile String lastError;
    private volatile List<String> startupWarnings = List.of();
    /** True while running as a broker-managed backend (ephemeral port behind the shared broker). */
    private volatile boolean brokerManaged;
    /** URL host for {@link #getEndpointUrl()}, derived from the bind address at start. */
    private volatile String advertisedHost = McpConfig.DEFAULT_BIND_ADDRESS;
    /** Latched by the view's Stop button; every start refuses until the view's Start clears it. */
    private volatile boolean userStopped;
    /** Monotonic latch set when the owning EditorKit is disposed; every subsequent start refuses. */
    private volatile boolean disposed;
    /** Per-start secret the broker presents in place of a bearer token; null in standalone mode. */
    private volatile String brokerSecret;

    private McpServerManager serverManager;
    private EmbeddedHttpServer httpServer;
    private volatile LocalTokenStore tokenStore;
    private volatile String activeBindAddress = McpConfig.DEFAULT_BIND_ADDRESS;
    private volatile ToolContext toolContext;

    public McpServerController(OntologyAccess access) {
        this(access, null);
    }

    /**
     * @param confirmer the write-confirmation gate injected into the {@link ToolContext} (the Swing
     *     dialog at runtime), or {@code null} when none is wired (writes then fail closed if the
     *     confirm-writes preference is on).
     */
    public McpServerController(OntologyAccess access, WriteConfirmer confirmer) {
        this.access = access;
        this.confirmer = confirmer;
        // Ensure a bearer token exists from the moment the controller is visible in the view
        // (load() mints and persists one when the stored token is blank).
        McpConfig.load();
    }

    public synchronized void start() throws Exception {
        startInternal(false);
    }

    /**
     * Start as a broker-managed backend: always on an ephemeral port (the shared broker owns the
     * user-facing configured port), with a fresh per-window secret the broker's proxy presents in
     * place of a bearer token, and with NO shared token hydration/persistence (the broker is
     * the single token authority in this mode).
     */
    public synchronized void startBrokerManaged() throws Exception {
        startInternal(true);
    }

    private void startInternal(boolean asBrokerBackend) throws Exception {
        if (running) {
            return;
        }
        if (disposed) {
            throw new IllegalStateException("the MCP server in this window has been disposed");
        }
        // The last line of defense for the user's explicit Stop: the auto-start paths check the
        // latch up front, but a Stop can land while one of them is already past its check (e.g.
        // while a broker attach is failing over to a standalone start). Refusing HERE, under the
        // same monitor stop() takes, resolves any such race to stopped-and-latched instead of
        // silently overriding the user. Before the try, so a refusal never touches lastError.
        if (userStopped) {
            throw new IllegalStateException("the MCP server in this window is stopped - press Start "
                    + "in the MCP Server view to run it again");
        }
        // Pin the thread context classloader to this bundle while building the MCP server and
        // starting Jetty. The MCP SDK (ServiceLoader), networknt json-schema-validator (meta-schema
        // resources) and Jetty all reach for the TCCL, which under OSGi is NOT this bundle's
        // classloader - leaving it unset causes ClassNotFound / missing-resource failures.
        ClassLoader previousTccl = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(getClass().getClassLoader());
        try {
            // Warm the embedded Jena subsystem once, single-threaded, before Jetty accepts requests.
            // start() is synchronized and runs before the port binds, so RIOT/ARQ are fully registered
            // before any (multi-threaded) transport thread runs sparql_query - otherwise two concurrent
            // first-time queries can race on Jena's lazy init and see an unpopulated parser registry.
            org.apache.jena.sys.JenaSystem.init();

            McpConfig config = McpConfig.load();
            // Broker mode is ephemeral by design: the broker owns the configured port, and a
            // configuredPort of 0 keeps isPortFallback()/the registry election semantics honest.
            this.configuredPort = asBrokerBackend ? 0 : config.getPort();
            this.brokerManaged = asBrokerBackend;
            this.brokerSecret = asBrokerBackend ? McpConfig.generateToken() : null;
            // Broker backends always stay on loopback whatever the bind preference says: they are
            // internal, reached only through the broker's proxy, and their per-window secret must
            // not be exposed to the network. Only the client-facing standalone server binds the
            // configured address.
            String bindAddress = asBrokerBackend ? McpConfig.DEFAULT_BIND_ADDRESS
                    : config.getBindAddress();
            this.activeBindAddress = bindAddress;
            this.advertisedHost = EmbeddedHttpServer.connectHost(bindAddress);

            ToolContext context = new ToolContext(access, this, confirmer);
            context.setInteractivePromptGateway(interactivePromptGateway);
            for (InteractivePromptGateway gateway : registeredGateways) {
                context.registerInteractivePromptGateway(gateway);
            }
            this.toolContext = context;
            io.github.hakjuoh.protege_mcp.core.auth.ToolProfile ceiling = config.getToolProfile();
            recordEnforcedToolProfile(ceiling);
            SessionToolProfileRegistry sessionProfiles = new SessionToolProfileRegistry(
                    ceiling,
                    io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog.names());
            List<SyncToolSpecification> tools = ToolCatalog.buildAll(
                    context, ceiling, sessionProfiles);

            serverManager = new McpServerManager();
            serverManager.build(tools, sessionProfiles, config.getOutputSchemaProfile());

            this.tokenStore = new LocalTokenStore(this::getToken);
            final boolean nonLoopbackBind = !EmbeddedHttpServer.isLoopback(bindAddress);

            httpServer = new EmbeddedHttpServer();
            httpServer.bindTo(bindAddress);
            // Guard /mcp against DNS rebinding and cross-origin browser requests, then enforce
            // mandatory non-loopback bearer token auth (plus ephemeral
            // Assistant tokens and broker-secret forwarding).
            httpServer.addFilter(new HostAndOriginFilter(bindAddress), "/mcp/*");
            httpServer.addFilter(new AccessTokenFilter(tokenStore, this::getBrokerSecret,
                    () -> nonLoopbackBind), "/mcp/*");
            httpServer.addFilter(new SessionToolProfileFilter(sessionProfiles), "/mcp/*");
            httpServer.addFilter(new SseHeaderFlushFilter(), "/mcp/*");
            httpServer.addServlet(serverManager.getTransportServlet(), "/mcp/*", true);
            if (disposed) {
                throw new IllegalStateException("the MCP server in this window has been disposed");
            }
            // The configured port is process-exclusive: another Protege window or a second Protege
            // instance may already hold it. Chat and the tools need a server bound to THIS window's
            // ontologies, so fall back to an ephemeral port instead of failing the whole start.
            boundPort = httpServer.startWithFallback(configuredPort);

            running = true;
            lastError = null;
            if (isPortFallback()) {
                log.warn("protege-mcp: configured port {} is already in use (another Protege window or "
                        + "instance, or another app) - this window's MCP server bound ephemeral port {} "
                        + "instead", configuredPort, boundPort);
            }
            log.info("protege-mcp: MCP server listening on {}", getEndpointUrl());
        } catch (Exception e) {
            boundPort = 0;
            if (!disposed) {
                lastError = io.github.hakjuoh.protege_mcp.config.StartupEnvironmentDiagnostics
                        .formatStartupFailure(e);
                log.error("protege-mcp: failed to start MCP server", e);
            }
            safeStopInternals();
            throw e;
        } finally {
            Thread.currentThread().setContextClassLoader(previousTccl);
        }
    }

    public synchronized void stop() {
        safeStopInternals();
        running = false;
        enforcedToolProfile = null;
        boundPort = 0;
        brokerManaged = false;
        brokerSecret = null;
        log.info("protege-mcp: MCP server stopped");
    }

    /**
     * Permanently mark this controller disposed so no racing auto-start, broker attach, or
     * successor promotion can start a server for a closed window. Lock-free so callers can set it
     * before acquiring broker or controller monitors.
     */
    public void markDisposed() {
        disposed = true;
    }

    @Override
    public boolean isDisposed() {
        return disposed;
    }

    /**
     * Dispose-time stop: latches {@code disposed}, waits for any in-flight start under the
     * controller monitor, captures whether this controller was running a standalone (non-broker)
     * server, and stops it. Returning the synchronized standalone status lets the close hook decide
     * whether to promote a surviving window without racing a pre-stop {@code isRunning()} read.
     */
    public synchronized boolean stopForDispose() {
        disposed = true;
        boolean wasStandalone = running && !brokerManaged;
        stop();
        return wasStandalone;
    }

    public synchronized void restart() throws Exception {
        stop();
        start();
    }

    private void safeStopInternals() {
        if (serverManager != null) {
            try {
                serverManager.close();
            } catch (RuntimeException e) {
                log.warn("protege-mcp: error closing MCP server", e);
            } finally {
                serverManager = null;
            }
        }
        if (httpServer != null) {
            try {
                httpServer.stop();
            } finally {
                httpServer = null;
            }
        }
        // Release tool-scoped resources (notably the SPARQL cache's model listeners) so a restart does
        // not leak a listener + its cached snapshots. Best-effort; must not block stop.
        if (toolContext != null) {
            try {
                toolContext.dispose();
            } catch (RuntimeException e) {
                log.warn("protege-mcp: error disposing tool context", e);
            } finally {
                toolContext = null;
            }
        }
        // Drop the in-memory token store while stopped.
        tokenStore = null;
    }

    public boolean isRunning() {
        return running;
    }

    public int getBoundPort() {
        return boundPort;
    }

    public int getConfiguredPort() {
        return configuredPort;
    }

    /**
     * True while this server runs on an ephemeral fallback port because the configured port was
     * already in use when it started (typically held by another Protege window or instance). Always
     * false when the configured port is {@code 0} - that is ephemeral by choice, not a fallback.
     */
    public boolean isPortFallback() {
        return boundPort != 0 && configuredPort != 0 && boundPort != configuredPort;
    }

    /** True while running as a broker-managed backend behind the shared broker. */
    public boolean isBrokerManaged() {
        return brokerManaged;
    }

    /** See {@link ManagedServer#isUserStopped()}: an explicit Stop that no auto-start may override. */
    @Override
    public boolean isUserStopped() {
        return userStopped;
    }

    /**
     * Record ({@code true}, the view's Stop button) or withdraw ({@code false}, its Start button) the
     * user's explicit stop. Start clears the latch even when the subsequent start attempt fails: the
     * user has said "run", so the lazy/auto starts may try again on their next occasion.
     */
    public void setUserStopped(boolean stopped) {
        userStopped = stopped;
    }

    /** The per-start secret the broker's proxy authenticates with; null in standalone mode. */
    public String getBrokerSecret() {
        return brokerSecret;
    }

    /**
     * This server's own MCP URL. The host is derived from the bind address of the last start
     * (wildcard binds advertise loopback - locally always correct; remote clients substitute the
     * machine's address); before any start it is the loopback default.
     */
    public String getEndpointUrl() {
        return "http://" + advertisedHost + ":" + boundPort + "/mcp";
    }

    /**
     * Live read - a token regenerated in any window immediately applies to every live server in the
     * process (each {@link AccessTokenFilter} authenticates through this supplier per request), so a
     * leaked token cannot stay valid on a concurrently running fallback-port server.
     */
    public String getToken() {
        return McpConfig.load().getToken();
    }

    /** Generate, persist, and immediately apply a new bearer token (no restart needed). */
    public String regenerateToken() {
        return McpConfig.regenerateToken();
    }

    /** Whether bearer token auth is effectively required for the active/configured bind address. */
    public boolean isBearerTokenEffectivelyRequired() {
        String bind = running && !brokerManaged ? activeBindAddress : McpConfig.load().getBindAddress();
        return !EmbeddedHttpServer.isLoopback(bind);
    }

    /**
     * Mint one non-persisted, non-refreshable credential for a single Assistant turn. The writable
     * profile deliberately excludes server administration, external files, general network, and
     * local-admin compatibility. A separate flag may add read-only external-terminology egress,
     * still constrained by project policy; global read-only mode can only narrow writes.
     */
    public AssistantCredential issueAssistantCredential(String provider, String chatIdentity,
            boolean allowWrites, boolean allowExternalTerms) {
        return issueAssistantCredential(provider, chatIdentity, allowWrites, allowExternalTerms,
                null);
    }

    /** Mint one non-persisted, non-refreshable credential bounded to an optional session tool profile. */
    public AssistantCredential issueAssistantCredential(String provider, String chatIdentity,
            boolean allowWrites, boolean allowExternalTerms,
            io.github.hakjuoh.protege_mcp.core.auth.ToolProfile profile) {
        LocalTokenStore store = tokenStore;
        if (!running || store == null) {
            throw new IllegalStateException("MCP server is not running");
        }
        if (provider == null || !provider.matches("[a-z0-9_-]{1,32}")) {
            throw new IllegalArgumentException("invalid Assistant provider identity");
        }
        if (chatIdentity == null || !chatIdentity.matches("[A-Za-z0-9._-]{1,80}")) {
            throw new IllegalArgumentException("invalid Assistant chat identity");
        }
        String clientId = assistantClientId(chatIdentity);
        Set<String> capabilities = new LinkedHashSet<>(assistantCapabilities(
                allowWrites && !isReadOnly(), allowExternalTerms));
        if (profile != null) {
            capabilities.add(io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator
                    .PROFILE_SCOPE_PREFIX + profile.id());
        }
        AuthenticatedPrincipal principal = new AuthenticatedPrincipal(1, "assistant:" + provider,
                clientId, "Ontology Assistant (" + provider + ")",
                Collections.unmodifiableSet(capabilities),
                "assistant-grant-" + UUID.randomUUID());
        LocalTokenStore.EphemeralToken issued = store.issueEphemeralToken(
                principal, ASSISTANT_TOKEN_TTL_MS);
        return new AssistantCredential(issued.token(), issued.expiresAt(), issued.principal());
    }

    /** Backward-compatible Assistant profile; legacy callers never receive terminology egress. */
    public AssistantCredential issueAssistantCredential(String provider, String chatIdentity,
            boolean allowWrites) {
        return issueAssistantCredential(provider, chatIdentity, allowWrites, false);
    }

    private static Set<String> assistantCapabilities(boolean allowWrites,
            boolean allowExternalTerms) {
        Set<String> capabilities = new LinkedHashSet<>(
                allowWrites ? ASSISTANT_WRITE : ASSISTANT_READ);
        if (allowExternalTerms) {
            capabilities.add(Capability.FILESYSTEM_PROJECT_READ.value());
            capabilities.add(Capability.EXTERNAL_TERMS_READ.value());
        }
        return Collections.unmodifiableSet(capabilities);
    }

    /** Revoke a turn credential immediately; idempotent across stop/restart races. */
    public boolean revokeAssistantCredential(String token) {
        return revokeAssistantCredential(token, null);
    }

    /** Turn-object overload preserves the principal even if its short token expired before cleanup. */
    public boolean revokeAssistantCredential(AssistantCredential credential) {
        return credential != null
                && revokeAssistantCredential(credential.token(), credential.principal());
    }

    private boolean revokeAssistantCredential(String token, AuthenticatedPrincipal suppliedPrincipal) {
        final boolean revoked;
        final AuthenticatedPrincipal principal;
        final ToolContext context;
        synchronized (this) {
            LocalTokenStore store = tokenStore;
            if (store == null) {
                return false;
            }
            principal = suppliedPrincipal == null
                    ? store.ephemeralPrincipal(token) : suppliedPrincipal;
            revoked = store.revokeEphemeralToken(token);
            context = toolContext;
        }
        // Fence whenever the caller can identify the grant, even if expiry cleanup won the token
        // removal race. Cancel pending interactive prompts first so blocked handlers unwind at once.
        if (principal != null && principal.grantId() != null && context != null) {
            context.cancelPendingPromptsForGrant(principal.grantId());
            context.executions().revokeGrant(principal.clientId(), principal.grantId());
            context.revokeExternalGrant(principal.clientId(), principal.grantId());
        }
        return revoked;
    }

    /** Renew the lease only while the same server/store still owns a live turn credential. */
    public boolean renewAssistantCredential(String token) {
        LocalTokenStore store = tokenStore;
        return running && store != null
                && store.renewEphemeralToken(token, ASSISTANT_TOKEN_TTL_MS);
    }

    public record AssistantCredential(String token, long expiresAt,
            AuthenticatedPrincipal principal) {
    }

    /** Live read - reflects preference changes without a restart. */
    public boolean isReadOnly() {
        return McpConfig.prefs().getBoolean(McpConfig.KEY_READ_ONLY, false);
    }

    /** Live read - reflects preference changes without a restart. */
    public boolean isConfirmWrites() {
        return McpConfig.prefs().getBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
    }

    /** Live compatibility switch for caller-selected paths when no project policy exists. */
    public boolean isUnrestrictedNoPolicyPathsAllowed() {
        return McpConfig.prefs().getBoolean(
                McpConfig.KEY_ALLOW_UNRESTRICTED_NO_POLICY_PATHS, true);
    }

    /**
     * The tool-profile ceiling Assistant/preset profiles must be clamped against: the one the running
     * server enforces (fixed at start, so widening the preference needs a restart), else the live
     * preference when no server is running yet. Clamping against the live preference made every
     * Assistant turn request a profile the running server refused with tool_profile_exceeds_ceiling.
     */
    public io.github.hakjuoh.protege_mcp.core.auth.ToolProfile getConfiguredToolProfile() {
        io.github.hakjuoh.protege_mcp.core.auth.ToolProfile enforced = enforcedToolProfile;
        return enforced != null ? enforced : McpConfig.load().getToolProfile();
    }

    void recordEnforcedToolProfile(io.github.hakjuoh.protege_mcp.core.auth.ToolProfile ceiling) {
        this.enforcedToolProfile = ceiling;
    }

    /** Record an actionable startup failure when startup fails outside {@code startInternal}. */
    public void recordStartupFailure(Throwable failure) {
        if (!running && failure != null) {
            this.lastError = io.github.hakjuoh.protege_mcp.config.StartupEnvironmentDiagnostics
                    .formatStartupFailure(failure);
        }
    }

    public String getLastError() {
        return lastError;
    }

    /** Record non-fatal startup environment diagnostics for display in the MCP Server view. */
    public void recordStartupWarnings(List<String> warnings) {
        this.startupWarnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public List<String> getStartupWarnings() {
        return startupWarnings;
    }

    private volatile InteractivePromptGateway interactivePromptGateway;
    private final java.util.concurrent.CopyOnWriteArrayList<InteractivePromptGateway>
            registeredGateways = new java.util.concurrent.CopyOnWriteArrayList<>();

    public String assistantWindowId() {
        return assistantWindowId;
    }

    public String assistantClientId(String chatIdentity) {
        return "assistant-" + assistantWindowId + "-" + chatIdentity;
    }

    public void setInteractivePromptGateway(InteractivePromptGateway gateway) {
        this.interactivePromptGateway = gateway;
        ToolContext context = this.toolContext;
        if (context != null) {
            context.setInteractivePromptGateway(gateway);
        }
    }

    public void registerInteractivePromptGateway(InteractivePromptGateway gateway) {
        if (gateway == null) {
            return;
        }
        registeredGateways.addIfAbsent(gateway);
        ToolContext context = this.toolContext;
        if (context != null) {
            context.registerInteractivePromptGateway(gateway);
        }
    }

    public void unregisterInteractivePromptGateway(InteractivePromptGateway gateway) {
        if (gateway == null) {
            return;
        }
        registeredGateways.remove(gateway);
        ToolContext context = this.toolContext;
        if (context != null) {
            context.unregisterInteractivePromptGateway(gateway);
        }
    }

    public void cancelPendingPromptsForGrant(String grantId) {
        if (grantId == null) {
            return;
        }
        ToolContext context = this.toolContext;
        if (context != null) {
            context.cancelPendingPromptsForGrant(grantId);
        }
        InteractivePromptGateway direct = this.interactivePromptGateway;
        if (direct != null) {
            direct.cancelPendingForGrant(grantId);
        }
        for (InteractivePromptGateway gateway : registeredGateways) {
            gateway.cancelPendingForGrant(grantId);
        }
    }

    public int revokeAssistantSessionGrants(String clientId, String reason) {
        ToolContext context = this.toolContext;
        return context != null ? context.revokeAssistantSessionGrants(clientId, reason) : 0;
    }

    public AssistantGrantStore assistantGrants() {
        ToolContext context = this.toolContext;
        return context != null ? context.assistantGrants() : null;
    }
}
