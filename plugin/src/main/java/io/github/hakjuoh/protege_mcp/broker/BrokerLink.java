package io.github.hakjuoh.protege_mcp.broker;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.McpServerManager;

/**
 * This Protege process's connection to the shared broker: one registration for the whole JVM,
 * carrying every attached window's backend (ephemeral port + per-window broker secret), refreshed by
 * a heartbeat that also propagates the current bearer token and the user's broker idle-linger
 * preference. Windows attach/detach as EditorKits
 * come and go; when the last one detaches (or the JVM exits - a shutdown hook backs this up), the
 * process unregisters, dropping the broker's reference count toward its self-shutdown.
 *
 * <p>Self-healing: a heartbeat answered with "unknown process" (broker restarted) re-registers, and
 * a heartbeat that cannot reach the broker at all (crashed/killed) re-runs discovery and - throttled
 * - re-spawns one. An idle broker left behind by a different plugin version is retired and replaced
 * (never while other instances still use it). The window servers themselves are untouched by any of
 * this - only the registration is redone.
 *
 * <p>Threading: the mutating flows ({@code attach}/{@code detach}/{@code beat}) serialize on this
 * object, but the read-side used by the EDT ({@link #brokerMcpUrl()}) is
 * lock-free - a slow spawn/discovery must never stall the UI.
 */
public final class BrokerLink {

    private static final Logger log = LoggerFactory.getLogger(BrokerLink.class);
    private static final long HEARTBEAT_MS = 2_000;
    private static final long ENSURE_THROTTLE_MS = 10_000;

    private static final BrokerLink INSTANCE = new BrokerLink(BrokerHome.defaultHome());

    private final BrokerHome home;
    private final Map<McpServerController, InstanceRegistry.Window> windows = new ConcurrentHashMap<>();

    private String dirSecret;
    private BrokerClient client;
    private String processId;
    private long lastEnsureAttemptAt;
    private boolean shutdownHookInstalled;

    /** EDT-readable mirrors of the synchronized state (see class javadoc on threading). */
    private volatile String brokerBaseUrl;
    private volatile String configMismatchWarning;
    private volatile ScheduledExecutorService heartbeats;

    BrokerLink(BrokerHome home) {
        this.home = home;
    }

    public static BrokerLink get() {
        return INSTANCE;
    }

    /**
     * Bring this window under the shared broker: ensure a broker is alive (spawning one if this is
     * the first instance), start the window's server on an ephemeral port in broker-managed mode,
     * and include it in this process's registration. Returns false - with the controller left in
     * the state the caller found it (a server WE started for the broker is stopped again) - when no
     * broker can be reached or spawned; the caller then uses standalone mode.
     */
    public synchronized boolean attach(McpServerController controller) {
        if (controller.isDisposed() || controller.isUserStopped()) {
            return false;
        }
        if (windows.containsKey(controller) && controller.isRunning()) {
            return true; // already attached and serving - don't mint a new window identity
        }
        boolean startedHere = false;
        boolean windowAdded = false;
        try {
            if (!ensureClient(true)) {
                return false;
            }
            if (controller.isDisposed() || controller.isUserStopped()) {
                return false;
            }
            if (!controller.isRunning()) {
                controller.startBrokerManaged();
                startedHere = true;
            }
            if (controller.isDisposed()) {
                if (startedHere) {
                    controller.stop();
                }
                return false;
            }
            String secret = controller.getBrokerSecret();
            if (!controller.isBrokerManaged() || secret == null) {
                // Running, but as a standalone server (e.g. started before the preference flipped).
                log.warn("protege-mcp: window server is not broker-managed - leaving it standalone");
                return false;
            }
            long now = System.currentTimeMillis();
            windows.put(controller, new InstanceRegistry.Window(
                    UUID.randomUUID().toString(), controller.getBoundPort(), secret,
                    "Protege window " + (windows.size() + 1), now, now));
            windowAdded = true;
            syncRegistrationWithReacquire(controller);
            installShutdownHook();
            startHeartbeats();
            log.info("protege-mcp: window registered with the shared broker at {}", client.baseUrl());
            return true;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            if (controller.isDisposed()) {
                log.debug("protege-mcp: broker attach aborted because the window was disposed");
            } else {
                log.warn("protege-mcp: could not attach to the shared broker - falling back to standalone", e);
            }
            // Leave no zombie behind: an unregistered broker-managed server would be unreachable via
            // the broker AND would block the standalone fallback from starting.
            if (windowAdded) {
                windows.remove(controller);
            }
            if (startedHere) {
                try {
                    controller.stop();
                } catch (RuntimeException stopFailure) {
                    log.warn("protege-mcp: could not stop the half-attached window server", stopFailure);
                }
            }
            return false;
        }
    }

    /** Remove a window from the registration; unregisters the process when it was the last one. */
    public synchronized void detach(McpServerController controller) {
        if (windows.remove(controller) == null) {
            return;
        }
        if (windows.isEmpty()) {
            unregisterQuietly();
            stopHeartbeats();
            configMismatchWarning = null;
        } else {
            try {
                syncRegistration();
            } catch (Exception e) {
                log.debug("protege-mcp: broker sync after window detach failed (heartbeat will retry)", e);
            }
        }
    }

    /**
     * The broker's client-facing MCP URL for the view (null when detached or the broker is
     * currently unreachable). Lock-free: called from the EDT refresh timer.
     */
    public String brokerMcpUrl() {
        String base = brokerBaseUrl;
        return base == null ? null : base + "/mcp";
    }

    /**
     * Warning surfaced in the MCP Server view when an existing shared broker could not be retired
     * after a port or bind-address preference change because another Protégé instance still uses it.
     */
    public String configMismatchWarning() {
        return configMismatchWarning;
    }

    /** Push a heartbeat soon (e.g. right after a token regeneration) instead of waiting a tick. */
    public void pokeHeartbeat() {
        ScheduledExecutorService h = heartbeats;
        if (h != null) {
            h.execute(this::beat);
        }
    }

    /**
     * User-initiated recovery (the view's Start while the broker is down): run the heartbeat's
     * re-discovery/re-spawn immediately, dropping the {@link #ENSURE_THROTTLE_MS} backoff that
     * paces the automatic retries. Safe when the broker is actually fine - the beat then just
     * heartbeats as usual.
     */
    public void reconnectNow() {
        synchronized (this) {
            lastEnsureAttemptAt = 0;
        }
        pokeHeartbeat();
    }

    // ------------------------------------------------------------------ internals

    /** Ensure a live BrokerClient; when {@code spawnIfMissing}, discovery may spawn the broker. */
    private boolean ensureClient(boolean spawnIfMissing) throws InterruptedException, IOException {
        if (client != null && client.probe()) {
            brokerBaseUrl = client.baseUrl();
            return true;
        }
        client = null;
        brokerBaseUrl = null;
        if (dirSecret == null) {
            dirSecret = home.ensureDirSecret();
        }
        McpConfig config = McpConfig.load();
        var live = BrokerMain.findLiveBroker(home, dirSecret);
        if (live.isPresent()) {
            BrokerClient candidate = maybeRetireForUpgrade(
                    new BrokerClient(live.get().baseUrl(), dirSecret), spawnIfMissing,
                    config.getPort(), config.getBindAddress());
            if (candidate != null) {
                client = candidate;
                brokerBaseUrl = candidate.baseUrl();
                return true;
            }
        }
        if (!spawnIfMissing) {
            return false;
        }
        client = BrokerSpawner.ensureBroker(home, dirSecret,
                config.getPort(), config.getBindAddress(), McpServerManager.SERVER_VERSION,
                config.getBrokerLingerMs()).orElse(null);
        brokerBaseUrl = client == null ? null : client.baseUrl();
        if (client != null) {
            configMismatchWarning = null;
        }
        return client != null;
    }

    /**
     * Version and listener-config takeover: an <em>idle</em> broker from a different plugin version
     * or serving a different configured port/bind address is asked to retire so this plugin can
     * spawn one matching the current preferences; a mismatched broker that other instances still
     * reference is kept (with a warning surfaced to the view) - interop beats disruption. Returns
     * the client to use, or null when the caller should proceed to spawn.
     */
    BrokerClient maybeRetireForUpgrade(BrokerClient candidate, boolean maySpawn)
            throws InterruptedException {
        McpConfig config = McpConfig.load();
        return maybeRetireForUpgrade(candidate, maySpawn, config.getPort(), config.getBindAddress());
    }

    BrokerClient maybeRetireForUpgrade(BrokerClient candidate, boolean maySpawn,
            int configuredPort, String configuredBind) throws InterruptedException {
        try {
            JsonNode info = candidate.info();
            String brokerVersion = info.path("version").asText("");
            int brokerPort = info.path("port").asInt(0);
            String brokerBind = info.path("bind_address").asText("");
            boolean versionMismatch = !McpServerManager.SERVER_VERSION.equals(brokerVersion);
            boolean portMismatch = configuredPort > 0 && brokerPort > 0 && brokerPort != configuredPort;
            boolean bindMismatch = !brokerBind.isEmpty() && configuredBind != null
                    && !configuredBind.isEmpty() && !brokerBind.equals(configuredBind);
            if (!versionMismatch && !portMismatch && !bindMismatch) {
                configMismatchWarning = null;
                return candidate;
            }
            boolean shutdownEligible = info.has("shutdown_eligible")
                    ? info.path("shutdown_eligible").asBoolean(false)
                    : info.path("processes").asInt(0) == 0;
            if (!shutdownEligible || !maySpawn) {
                if (portMismatch || bindMismatch) {
                    String runningAt = (brokerBind.isEmpty() ? "" : brokerBind + ":")
                            + (brokerPort > 0 ? brokerPort : "?");
                    String desiredAt = (configuredBind == null ? "" : configuredBind + ":")
                            + configuredPort;
                    configMismatchWarning = "Shared broker is still listening on " + runningAt
                            + " (preferences specify " + desiredAt
                            + ") — close all Protege instances and reopen to apply.";
                    log.warn("protege-mcp: {}", configMismatchWarning);
                } else {
                    configMismatchWarning = null;
                    log.warn("protege-mcp: shared broker runs plugin version {} (this window runs {}) and "
                            + "is still referenced - using it as-is", brokerVersion,
                            McpServerManager.SERVER_VERSION);
                }
                return candidate;
            }
            log.info("protege-mcp: retiring idle shared broker (v{}, {}:{}) to replace with (v{}, {}:{})",
                    brokerVersion, brokerBind, brokerPort,
                    McpServerManager.SERVER_VERSION, configuredBind, configuredPort);
            candidate.requestShutdown();
            for (int i = 0; i < 20 && candidate.probe(); i++) {
                Thread.sleep(150);
            }
            configMismatchWarning = null;
            return null;
        } catch (IOException e) {
            // A quiescence race can make shutdown return 409 after the info snapshot. Keep using a
            // broker that still answers rather than spawning a competing version beside it.
            return candidate.probe() ? candidate : null;
        }
    }

    /**
     * Register (or heartbeat) with the broker, re-acquiring a live broker when the one discovered
     * before {@code startBrokerManaged()} sealed for idle shutdown or exited during window startup.
     */
    synchronized void syncRegistrationWithReacquire(McpServerController controller)
            throws IOException, InterruptedException {
        IOException lastFailure = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                syncRegistration();
                return;
            } catch (IOException e) {
                lastFailure = e;
                if ((controller != null && controller.isDisposed()) || attempt == 2) {
                    throw e;
                }
                log.info("protege-mcp: broker registration failed after discovery ({}); re-acquiring broker",
                        e.getMessage());
                client = null;
                brokerBaseUrl = null;
                processId = null;
                if (!ensureClient(true)) {
                    throw e;
                }
            }
        }
        throw lastFailure;
    }

    /** (Re-)register this process with the full current window list. */
    private void syncRegistration() throws IOException, InterruptedException {
        McpConfig config = McpConfig.load();
        if (processId == null) {
            processId = client.register(ProcessHandle.current().pid(), McpServerManager.SERVER_VERSION,
                    config.getToken(), config.getBrokerLingerMs(),
                    new ArrayList<>(windows.values()));
        } else if (!client.heartbeat(processId, config.getToken(), config.getBrokerLingerMs(),
                new ArrayList<>(windows.values()))) {
            processId = null;
            syncRegistration();
            return;
        }
    }

    private void startHeartbeats() {
        if (heartbeats != null) {
            return;
        }
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "protege-mcp-broker-heartbeat");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::beat, HEARTBEAT_MS, HEARTBEAT_MS, TimeUnit.MILLISECONDS);
        heartbeats = executor;
    }

    private void stopHeartbeats() {
        ScheduledExecutorService executor = heartbeats;
        heartbeats = null;
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private synchronized void beat() {
        if (windows.isEmpty()) {
            return;
        }
        List<InstanceRegistry.Window> regs = new ArrayList<>(windows.values());
        McpConfig config = McpConfig.load();
        try {
            if (processId != null && client != null
                    && client.heartbeat(processId, config.getToken(), config.getBrokerLingerMs(),
                            regs)) {
                return;
            }
            // 404: the broker is alive but restarted - it lost us; fall through and re-register.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (IOException | RuntimeException unreachable) {
            // The broker process itself is gone (crashed/killed): fall through to the throttled
            // re-discovery, which re-SPAWNS a broker - this must not be short-circuited by the
            // exception, or a dead broker would never be replaced until a new window opens.
            brokerBaseUrl = null;
        }
        processId = null;
        long now = System.currentTimeMillis();
        if (now - lastEnsureAttemptAt < ENSURE_THROTTLE_MS) {
            return;
        }
        lastEnsureAttemptAt = now;
        try {
            if (ensureClient(true)) {
                syncRegistration();
                log.info("protege-mcp: re-registered with the shared broker at {}", client.baseUrl());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("protege-mcp: broker re-attach failed (will retry)", e);
        }
    }

    private void unregisterQuietly() {
        if (processId != null && client != null) {
            try {
                client.unregister(processId);
            } catch (Exception e) {
                log.debug("protege-mcp: broker unregister failed (reaper will collect us)", e);
            }
        }
        processId = null;
    }

    private void installShutdownHook() {
        if (shutdownHookInstalled) {
            return;
        }
        shutdownHookInstalled = true;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            synchronized (this) {
                unregisterQuietly();
            }
        }, "protege-mcp-broker-unregister"));
    }
}
