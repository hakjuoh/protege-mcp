package io.github.hakjuoh.protege_mcp.broker;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongPredicate;

import io.github.hakjuoh.protege_mcp.server.EmbeddedHttpServer;
import io.github.hakjuoh.protege_mcp.server.HostAndOriginFilter;

/**
 * The shared broker's HTTP host: the one fixed, always-alive MCP entry point that every Protege
 * process (and its windows) registers with. Reuses the plugin's own building blocks - the Jetty
 * host, Host/Origin validation filter, and optional static bearer token filter.
 *
 * <p>Lifetime: a maintenance loop reaps instances whose heartbeats stopped or whose OS process died,
 * and invokes the shutdown callback once the registry has been empty past its linger (no registered
 * instances -> the broker exits). The static bearer token and loopback-auth preference are whatever
 * the most recently seen instance reported, so changes in Protege propagate within one heartbeat.
 */
public final class BrokerServer {

    static final long HEARTBEAT_STALE_MS = 8_000;
    /** Fallback idle linger; the user's preference arrives per register/heartbeat and overrides. */
    static final long IDLE_LINGER_MS = 15_000;
    static final long BOOT_GRACE_MS = 60_000;

    private final BrokerHome home;
    private final String dirSecret;
    private final String version;
    private final Runnable shutdown;
    private final long staleMs;
    private final long lingerMs;
    private final long bootGraceMs;

    private final InstanceRegistry registry = new InstanceRegistry(System::currentTimeMillis);

    private EmbeddedHttpServer http;
    private ScheduledExecutorService maintenance;
    private volatile BrokerState identity;
    private final ActiveProxyRequests activeRequests = new ActiveProxyRequests();

    public BrokerServer(BrokerHome home, String dirSecret, String version, Runnable shutdown) {
        this(home, dirSecret, version, shutdown, HEARTBEAT_STALE_MS, IDLE_LINGER_MS, BOOT_GRACE_MS);
    }

    /** Test seam: shortened lifetimes so lifecycle behavior is assertable without real minutes. */
    BrokerServer(BrokerHome home, String dirSecret, String version, Runnable shutdown,
            long staleMs, long lingerMs, long bootGraceMs) {
        this.home = home;
        this.dirSecret = dirSecret;
        this.version = version;
        this.shutdown = shutdown;
        this.staleMs = staleMs;
        this.lingerMs = lingerMs;
        this.bootGraceMs = bootGraceMs;
    }

    public InstanceRegistry registry() {
        return registry;
    }

    public BrokerState identity() {
        return identity;
    }

    /** Bind the loopback default. See {@link #start(String, int)}. */
    public synchronized int start(int port) throws Exception {
        return start(BrokerState.DEFAULT_HOST, port);
    }

    /**
     * Bind (strictly - no ephemeral fallback here; {@link BrokerMain} decides what a bind conflict
     * means for a singleton broker), publish {@code broker.json}, and start the maintenance loop.
     *
     * @param bindAddress address to bind - the user's bind preference travels here via the
     *     spawner's {@code --bind}; {@code broker.json} advertises its connect form so instances
     *     and clients can reach a non-loopback or wildcard bind.
     * @return the bound port.
     */
    public synchronized int start(String bindAddress, int port) throws Exception {
        final boolean nonLoopbackBind = !EmbeddedHttpServer.isLoopback(bindAddress);
        http = new EmbeddedHttpServer();
        http.bindTo(bindAddress);
        // Protect /mcp and /instances against DNS rebinding and cross-origin browser requests,
        // then enforce optional loopback / mandatory non-loopback static bearer token auth.
        // /internal is deliberately NOT behind these filters: its auth is the directory secret.
        HostAndOriginFilter hostAndOrigin = new HostAndOriginFilter(bindAddress);
        BrokerTokenFilter tokenFilter = new BrokerTokenFilter(
                registry, () -> nonLoopbackBind || registry.isRequireBearerToken());
        http.addFilter(hostAndOrigin, "/mcp/*");
        http.addFilter(tokenFilter, "/mcp/*");
        http.addFilter(hostAndOrigin, "/instances/*");
        http.addFilter(tokenFilter, "/instances/*");
        http.addServlet(new McpProxyServlet(registry, activeRequests), "/mcp/*", true);
        http.addServlet(new McpProxyServlet(registry, activeRequests), "/instances/*", true);
        http.addServlet(new InternalApiServlet(dirSecret, registry, this::identity,
                this::shutdownAsync, activeRequests), "/internal/*", false);

        int bound = http.start(port);
        identity = new BrokerState(ProcessHandle.current().pid(),
                EmbeddedHttpServer.connectHost(bindAddress), bound, version,
                System.currentTimeMillis());
        home.writeState(identity);

        maintenance = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "protege-mcp-broker-maintenance");
            t.setDaemon(true);
            return t;
        });
        maintenance.scheduleWithFixedDelay(this::maintain, 1_000, 1_000, TimeUnit.MILLISECONDS);
        return bound;
    }

    public synchronized void stop() {
        if (maintenance != null) {
            maintenance.shutdownNow();
            maintenance = null;
        }
        if (http != null) {
            activeRequests.closeAll();
            http.stop();
            http = null;
        }
        BrokerState id = identity;
        if (id != null) {
            home.deleteStateIfOwnedBy(id.pid);
        }
    }

    private void maintain() {
        try {
            LongPredicate pidAlive = pid -> ProcessHandle.of(pid).map(ProcessHandle::isAlive)
                    .orElse(false);
            int reaped = registry.reap(staleMs, pidAlive);
            if (reaped > 0) {
                System.out.println("protege-mcp-broker: dropped " + reaped
                        + " instance registration(s): heartbeat stale or process gone");
            }
            if (registry.sealIfShouldExit(registry.effectiveLingerMs(lingerMs), bootGraceMs)) {
                System.out.println("protege-mcp-broker: no registered instances - exiting");
                shutdown.run();
            }
        } catch (RuntimeException e) {
            // the maintenance loop must never die; a single bad tick is skipped
            System.err.println("protege-mcp-broker: maintenance tick failed: " + e);
        }
    }

    private void shutdownAsync() {
        // Never stop Jetty from one of its own request threads - hand the exit to the shutdown
        // callback on a fresh thread so the acknowledging response can complete.
        Thread t = new Thread(shutdown, "protege-mcp-broker-shutdown");
        t.setDaemon(true);
        t.start();
    }
}
