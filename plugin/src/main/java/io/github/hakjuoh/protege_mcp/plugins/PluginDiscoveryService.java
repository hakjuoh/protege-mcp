package io.github.hakjuoh.protege_mcp.plugins;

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
import java.util.function.Supplier;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.FrameworkUtil;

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

    private final Supplier<BundleContext> bundleContextSupplier;
    private final PluginBridgeRegistry registry;
    private final OsgiBridgeInvoker invoker;

    public PluginDiscoveryService() {
        this(PluginDiscoveryService::defaultBundleContext,
                PluginBridgeRegistry.withDefaults(),
                new OsgiBridgeInvoker());
    }

    public PluginDiscoveryService(Supplier<BundleContext> bundleContextSupplier,
            PluginBridgeRegistry registry, OsgiBridgeInvoker invoker) {
        this.bundleContextSupplier = Objects.requireNonNull(bundleContextSupplier, "bundleContextSupplier");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.invoker = Objects.requireNonNull(invoker, "invoker");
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

        Map<Long, List<String>> matchedByBundleId = new LinkedHashMap<>();
        List<BridgeProbeResult> bridgeResults = new ArrayList<>();
        for (ExternalPluginBridge bridge : selectedBridges) {
            Bundle matched = findBestMatchingBundle(bundles, bridge);
            if (matched != null) {
                matchedByBundleId.computeIfAbsent(matched.getBundleId(), ignored -> new ArrayList<>())
                        .add(bridge.id());
            }
            PluginBridgeContext bridgeCtx = new PluginBridgeContext(osgiAvailable, matched, invoker);
            bridgeResults.add(safeProbe(bridge, bridgeCtx));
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
        Bundle matched = findBestMatchingBundle(bundles, bridge);
        PluginBridgeContext bridgeCtx = new PluginBridgeContext(osgiAvailable, matched, invoker);
        BridgeProbeResult probe = safeProbe(bridge, bridgeCtx);
        return Optional.of(new ResolvedBridge<>(bridge, bridgeCtx, probe));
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
            PluginBridgeContext context) {
        if (!context.osgiAvailable()) {
            return new BridgeProbeResult(
                    bridge.id(), bridge.displayName(), bridge.description(),
                    BridgeAvailability.OSGI_UNAVAILABLE, bridge.capabilities(), bridge.mcpTools(),
                    null, null, null,
                    "No OSGi BundleContext is attached (running outside Protégé's OSGi container).");
        }
        Bundle bundle = context.bundle();
        if (bundle == null) {
            return new BridgeProbeResult(
                    bridge.id(), bridge.displayName(), bridge.description(),
                    BridgeAvailability.NOT_INSTALLED, bridge.capabilities(), bridge.mcpTools(),
                    null, null, null,
                    "Target plugin bundle is not installed in Protégé.");
        }
        String symbolic = bundle.getSymbolicName();
        String version = bundle.getVersion() == null ? "" : bundle.getVersion().toString();
        String state = OsgiBridgeInvoker.bundleStateName(bundle.getState());
        if (!OsgiBridgeInvoker.isUsableBundleState(bundle.getState())) {
            return new BridgeProbeResult(
                    bridge.id(), bridge.displayName(), bridge.description(),
                    BridgeAvailability.INACTIVE, bridge.capabilities(), bridge.mcpTools(),
                    symbolic, version, state,
                    "Plugin bundle is installed but in state " + state + " (must be RESOLVED or ACTIVE).");
        }
        try {
            return bridge.probe(context);
        } catch (RuntimeException | LinkageError e) {
            return new BridgeProbeResult(
                    bridge.id(), bridge.displayName(), bridge.description(),
                    BridgeAvailability.INCOMPATIBLE, bridge.capabilities(), bridge.mcpTools(),
                    symbolic, version, state,
                    "Plugin bundle failed compatibility probe: " + e.getMessage());
        }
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
