package io.github.hakjuoh.protege_mcp.plugins;

import java.io.File;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Dictionary;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.FrameworkUtil;
import org.protege.editor.core.update.PluginManager;
import org.protege.editor.core.util.ProtegeDirectories;

/**
 * Discovers installed OSGi bundles / Protégé plugins in the running runtime and resolves every
 * registered {@link ExternalPluginBridge} against them.
 */
public final class PluginDiscoveryService {

    private static final Set<String> SYSTEM_PREFIXES = Set.of(
            "org.apache.felix.",
            "org.eclipse.equinox.",
            "org.osgi.",
            "org.slf4j",
            "ch.qos.logback",
            "com.google.guava",
            "org.apache.commons.",
            "org.apache.servicemix.",
            "org.apache.xml.",
            "org.apache.xerces");

    private static final String PROTEGE_PLUGIN_DIR_PROP = "org.protege.plugin.dir";

    /** Authoritative plugin registry and installation paths reported by Protégé itself. */
    public record PluginEnvironment(
            String pluginRegistryUrl,
            String pluginsDirectory,
            String userPluginsDirectory) {
        public static final PluginEnvironment EMPTY = new PluginEnvironment(null, null, null);
    }

    private final Supplier<BundleContext> bundleContextSupplier;
    private final PluginBridgeRegistry registry;
    private final OsgiBridgeInvoker invoker;
    private final Function<Boolean, PluginEnvironment> environmentProvider;
    private final AtomicBoolean warmUpScheduled = new AtomicBoolean();

    public PluginDiscoveryService() {
        this(PluginDiscoveryService::defaultBundleContext,
                PluginBridgeRegistry.withDefaults(),
                new OsgiBridgeInvoker(),
                PluginDiscoveryService::detectProtegePluginEnvironment);
    }

    public PluginDiscoveryService(Supplier<BundleContext> bundleContextSupplier,
            PluginBridgeRegistry registry, OsgiBridgeInvoker invoker) {
        this(bundleContextSupplier, registry, invoker,
                PluginDiscoveryService::detectProtegePluginEnvironment);
    }

    public PluginDiscoveryService(Supplier<BundleContext> bundleContextSupplier,
            PluginBridgeRegistry registry, OsgiBridgeInvoker invoker,
            Function<Boolean, PluginEnvironment> environmentProvider) {
        this.bundleContextSupplier = Objects.requireNonNull(bundleContextSupplier, "bundleContextSupplier");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.invoker = Objects.requireNonNull(invoker, "invoker");
        this.environmentProvider = Objects.requireNonNull(environmentProvider, "environmentProvider");
    }

    /** Complete snapshot of discovered bundles and probed plugin bridges. */
    public record DiscoveryReport(
            boolean osgiAvailable,
            List<InstalledPluginInfo> plugins,
            List<BridgeProbeResult> bridges) {
    }

    /** Matched bridge + runtime context + latest probe result. */
    public record ResolvedBridge<T extends ExternalPluginBridge>(
            T bridge,
            PluginBridgeContext context,
            BridgeProbeResult probe) {
    }

    public PluginBridgeRegistry registry() {
        return registry;
    }

    public OsgiBridgeInvoker invoker() {
        return invoker;
    }

    /** Inspect installed OSGi bundles and probe all (or one filtered) registered plugin bridges. */
    public DiscoveryReport discover(boolean includeSystemBundles, String bridgeIdFilter) {
        BundleContext context = safeBundleContext();
        Bundle[] bundles = context == null ? null : context.getBundles();
        boolean osgiAvailable = bundles != null;

        List<ExternalPluginBridge> selectedBridges = bridgeIdFilter == null || bridgeIdFilter.isBlank()
                ? registry.all()
                : registry.find(bridgeIdFilter.trim().toLowerCase(Locale.ROOT))
                        .map(List::of).orElse(List.of());

        PluginEnvironment env = safeEnvironment(osgiAvailable);
        Map<Long, List<String>> matchedByBundleId = new LinkedHashMap<>();
        List<BridgeProbeResult> bridgeResults = new ArrayList<>();
        for (ExternalPluginBridge bridge : selectedBridges) {
            Bundle matched = findBestMatchingBundle(bundles, bridge);
            if (matched != null) {
                matchedByBundleId.computeIfAbsent(matched.getBundleId(), ignored -> new ArrayList<>())
                        .add(bridge.id());
            }
            PluginBridgeContext bridgeCtx = new PluginBridgeContext(osgiAvailable, matched, invoker);
            bridgeResults.add(safeProbe(bridge, bridgeCtx, env));
        }

        List<InstalledPluginInfo> plugins = new ArrayList<>();
        if (bundles != null) {
            for (Bundle bundle : bundles) {
                String symbolic = bundle.getSymbolicName();
                if (symbolic == null || symbolic.isBlank()) {
                    symbolic = "bundle-" + bundle.getBundleId();
                }
                List<String> matchedIds = matchedByBundleId.getOrDefault(bundle.getBundleId(), List.of());
                boolean isProtegePlugin = isProtegePluginBundle(bundle, symbolic, !matchedIds.isEmpty());
                if (!includeSystemBundles && !isProtegePlugin) {
                    continue;
                }
                Dictionary<String, String> headers = bundle.getHeaders();
                String name = header(headers, Constants.BUNDLE_NAME);
                String vendor = header(headers, Constants.BUNDLE_VENDOR);
                String version = bundle.getVersion() == null ? "" : bundle.getVersion().toString();
                plugins.add(new InstalledPluginInfo(
                        bundle.getBundleId(),
                        symbolic,
                        name != null ? name : symbolic,
                        version,
                        OsgiBridgeInvoker.bundleStateName(bundle.getState()),
                        vendor,
                        isProtegePlugin,
                        matchedIds));
            }
        }
        plugins.sort(Comparator.comparing(InstalledPluginInfo::symbolicName)
                .thenComparing(InstalledPluginInfo::version));
        return new DiscoveryReport(osgiAvailable, List.copyOf(plugins), List.copyOf(bridgeResults));
    }

    /** Resolve and probe a specific typed bridge against the currently running OSGi framework. */
    public <T extends ExternalPluginBridge> Optional<ResolvedBridge<T>> resolve(Class<T> bridgeType) {
        Optional<T> bridgeOpt = registry.findByType(bridgeType);
        if (bridgeOpt.isEmpty()) {
            return Optional.empty();
        }
        T bridge = bridgeOpt.get();
        BundleContext context = safeBundleContext();
        Bundle[] bundles = context == null ? null : context.getBundles();
        boolean osgiAvailable = bundles != null;
        PluginEnvironment env = safeEnvironment(osgiAvailable);
        Bundle matched = findBestMatchingBundle(bundles, bridge);
        PluginBridgeContext bridgeCtx = new PluginBridgeContext(osgiAvailable, matched, invoker);
        BridgeProbeResult probe = safeProbe(bridge, bridgeCtx, env);
        return Optional.of(new ResolvedBridge<>(bridge, bridgeCtx, probe));
    }

    /**
     * Trigger optional one-time asynchronous warm-up for every available external plugin bridge
     * on a low-priority background daemon thread. Non-blocking and safe to call repeatedly.
     */
    public void warmUpAvailableBridgesAsync() {
        if (!warmUpScheduled.compareAndSet(false, true)) {
            return;
        }
        BundleContext context = safeBundleContext();
        Bundle[] bundles = context == null ? null : context.getBundles();
        if (bundles == null) {
            return;
        }
        PluginEnvironment env = safeEnvironment(true);
        Thread worker = new Thread(() -> {
            for (ExternalPluginBridge bridge : registry.all()) {
                Bundle matched = findBestMatchingBundle(bundles, bridge);
                if (matched == null || !OsgiBridgeInvoker.isUsableBundleState(matched.getState())) {
                    continue;
                }
                PluginBridgeContext bridgeCtx = new PluginBridgeContext(true, matched, invoker);
                try {
                    BridgeProbeResult probe = safeProbe(bridge, bridgeCtx, env);
                    if (probe.available()) {
                        bridge.warmUp(bridgeCtx);
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    // Best-effort background warm-up; never disrupt Protégé startup or tool calls.
                }
            }
        }, "protege-mcp-plugin-warmup");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY + 1);
        worker.start();
    }

    private static Bundle findBestMatchingBundle(Bundle[] bundles, ExternalPluginBridge bridge) {
        if (bundles == null) {
            return null;
        }
        Bundle best = null;
        for (Bundle bundle : bundles) {
            if (bundle == null || bundle.getState() == Bundle.UNINSTALLED) {
                continue;
            }
            if (!bridge.matches(bundle)) {
                continue;
            }
            if (best == null || bundleRank(bundle) > bundleRank(best)) {
                best = bundle;
            }
        }
        return best;
    }

    private static int bundleRank(Bundle bundle) {
        return switch (bundle.getState()) {
            case Bundle.ACTIVE -> 3;
            case Bundle.STARTING -> 2;
            case Bundle.RESOLVED -> 1;
            default -> 0;
        };
    }

    private static BridgeProbeResult safeProbe(ExternalPluginBridge bridge,
            PluginBridgeContext context, PluginEnvironment env) {
        String targetPlugin = bridge.targetPluginName();
        String registryUrl = env.pluginRegistryUrl();
        String pluginsDir = env.pluginsDirectory();
        String userPluginsDir = env.userPluginsDirectory();
        if (!context.osgiAvailable()) {
            return new BridgeProbeResult(
                    bridge.id(), bridge.displayName(), bridge.description(),
                    BridgeAvailability.OSGI_UNAVAILABLE, bridge.capabilities(), bridge.mcpTools(),
                    null, null, null,
                    targetPlugin + " cannot be probed because no OSGi BundleContext is attached "
                            + "(running outside Protégé's OSGi container).",
                    targetPlugin, registryUrl, pluginsDir, userPluginsDir);
        }
        Bundle bundle = context.bundle();
        if (bundle == null) {
            StringBuilder detail = new StringBuilder();
            detail.append(targetPlugin)
                    .append(" is not installed in Protégé. This external Protégé plugin is required for ")
                    .append(bridge.requiredFor())
                    .append(". Install it via Protégé (File > Check for plugins...)");
            if (registryUrl != null) {
                detail.append(" using Protégé's configured plugin registry (")
                        .append(registryUrl).append(")");
            }
            if (pluginsDir != null || userPluginsDir != null) {
                detail.append(" or place the plugin JAR into Protégé's plugin directory (");
                if (pluginsDir != null && userPluginsDir != null && !pluginsDir.equals(userPluginsDir)) {
                    detail.append(pluginsDir).append(" or ").append(userPluginsDir);
                } else {
                    detail.append(pluginsDir != null ? pluginsDir : userPluginsDir);
                }
                detail.append(")");
            }
            detail.append(" and restart Protégé.");
            return new BridgeProbeResult(
                    bridge.id(), bridge.displayName(), bridge.description(),
                    BridgeAvailability.NOT_INSTALLED, bridge.capabilities(), bridge.mcpTools(),
                    null, null, null,
                    detail.toString(),
                    targetPlugin, registryUrl, pluginsDir, userPluginsDir);
        }
        String symbolic = bundle.getSymbolicName();
        String version = bundle.getVersion() == null ? "" : bundle.getVersion().toString();
        String state = OsgiBridgeInvoker.bundleStateName(bundle.getState());
        if (!OsgiBridgeInvoker.isUsableBundleState(bundle.getState())) {
            return new BridgeProbeResult(
                    bridge.id(), bridge.displayName(), bridge.description(),
                    BridgeAvailability.INACTIVE, bridge.capabilities(), bridge.mcpTools(),
                    symbolic, version, state,
                    targetPlugin + " (" + symbolic + ") is installed in Protégé but currently in state "
                            + state + " (must be RESOLVED or ACTIVE to enable " + bridge.requiredFor() + ").",
                    targetPlugin, registryUrl, pluginsDir, userPluginsDir);
        }
        try {
            return bridge.probe(context).withPluginEnvironment(
                    targetPlugin, registryUrl, pluginsDir, userPluginsDir);
        } catch (RuntimeException | LinkageError e) {
            return new BridgeProbeResult(
                    bridge.id(), bridge.displayName(), bridge.description(),
                    BridgeAvailability.INCOMPATIBLE, bridge.capabilities(), bridge.mcpTools(),
                    symbolic, version, state,
                    targetPlugin + " (" + symbolic + ") failed compatibility probe: " + e.getMessage(),
                    targetPlugin, registryUrl, pluginsDir, userPluginsDir);
        }
    }

    private PluginEnvironment safeEnvironment(boolean osgiAvailable) {
        try {
            PluginEnvironment env = environmentProvider.apply(osgiAvailable);
            return env == null ? PluginEnvironment.EMPTY : env;
        } catch (RuntimeException | LinkageError ignored) {
            return PluginEnvironment.EMPTY;
        }
    }

    /**
     * Reads Protégé's authoritative plugin registry URL and plugin directories directly from
     * Protégé's own runtime APIs ({@link PluginManager}, {@link ProtegeDirectories}) and
     * {@code org.protege.plugin.dir} system property without hardcoding external URLs or paths.
     */
    private static PluginEnvironment detectProtegePluginEnvironment(boolean osgiAvailable) {
        if (!osgiAvailable) {
            return PluginEnvironment.EMPTY;
        }
        String registryUrl = null;
        try {
            URL url = PluginManager.getInstance().getPluginRegistryLocation();
            if (url != null) {
                registryUrl = url.toString();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Unavailable outside full Protégé editor runtime.
        }
        String pluginsDir = null;
        String configuredDir = System.getProperty(PROTEGE_PLUGIN_DIR_PROP);
        if (configuredDir != null && !configuredDir.isBlank()) {
            try {
                pluginsDir = Path.of(configuredDir.trim()).toAbsolutePath().normalize().toString();
            } catch (RuntimeException ignored) {
                pluginsDir = configuredDir.trim();
            }
        }
        String userPluginsDir = null;
        try {
            File dir = ProtegeDirectories.getUserPluginDirectory();
            if (dir != null) {
                userPluginsDir = dir.toPath().toAbsolutePath().normalize().toString();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Unavailable outside full Protégé editor runtime.
        }
        return new PluginEnvironment(registryUrl, pluginsDir, userPluginsDir);
    }

    private static boolean isProtegePluginBundle(Bundle bundle, String symbolicName,
            boolean matchedBridge) {
        if (matchedBridge) {
            return true;
        }
        if (bundle.getBundleId() == 0L || "system.bundle".equals(symbolicName)) {
            return false;
        }
        for (String prefix : SYSTEM_PREFIXES) {
            if (symbolicName.startsWith(prefix)) {
                return false;
            }
        }
        try {
            if (bundle.getEntry("plugin.xml") != null) {
                return true;
            }
        } catch (RuntimeException ignored) {
            // Fall back to symbolic-name heuristic.
        }
        String lower = symbolicName.toLowerCase(Locale.ROOT);
        return lower.contains("protege") || lower.contains("swrl") || lower.contains("hermit")
                || lower.contains("elk") || lower.contains("pellet") || lower.contains("openllet")
                || lower.contains("cellfie") || lower.contains("sparql") || lower.contains("owlviz")
                || lower.contains("ontograf") || lower.contains("reasoner") || lower.contains("plugin");
    }

    private static String header(Dictionary<String, String> headers, String key) {
        if (headers == null) {
            return null;
        }
        String value = headers.get(key);
        return value == null || value.isBlank() ? null : value.trim();
    }

    private BundleContext safeBundleContext() {
        try {
            return bundleContextSupplier.get();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static BundleContext defaultBundleContext() {
        try {
            Bundle self = FrameworkUtil.getBundle(PluginDiscoveryService.class);
            return self == null ? null : self.getBundleContext();
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }
}
