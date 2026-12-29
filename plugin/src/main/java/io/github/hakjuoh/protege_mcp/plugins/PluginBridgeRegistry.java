package io.github.hakjuoh.protege_mcp.plugins;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Extensible registry of all {@link ExternalPluginBridge} adapters supported by {@code protege-mcp}.
 * Adding support for another Protégé plugin only requires implementing {@link ExternalPluginBridge}
 * and adding it here.
 */
public final class PluginBridgeRegistry {

    private final List<ExternalPluginBridge> bridges;
    private final Map<String, ExternalPluginBridge> byId;

    private PluginBridgeRegistry(List<ExternalPluginBridge> bridges) {
        Map<String, ExternalPluginBridge> map = new LinkedHashMap<>();
        for (ExternalPluginBridge bridge : bridges) {
            if (map.putIfAbsent(bridge.id(), bridge) != null) {
                throw new IllegalArgumentException("Duplicate plugin bridge id: " + bridge.id());
            }
        }
        this.bridges = List.copyOf(bridges);
        this.byId = Collections.unmodifiableMap(map);
    }

    /** Default registry containing all built-in external plugin bridges. */
    public static PluginBridgeRegistry withDefaults() {
        return new PluginBridgeRegistry(List.of(
                new SwrlTabPluginBridge()));
    }

    /** Custom registry for tests or programmatic extension. */
    public static PluginBridgeRegistry of(List<ExternalPluginBridge> bridges) {
        return new PluginBridgeRegistry(bridges);
    }

    public List<ExternalPluginBridge> all() {
        return bridges;
    }

    public Optional<ExternalPluginBridge> find(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public <T extends ExternalPluginBridge> Optional<T> findByType(Class<T> type) {
        for (ExternalPluginBridge bridge : bridges) {
            if (type.isInstance(bridge)) {
                return Optional.of(type.cast(bridge));
            }
        }
        return Optional.empty();
    }
}
