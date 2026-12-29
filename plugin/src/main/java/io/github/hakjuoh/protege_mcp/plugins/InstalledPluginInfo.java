package io.github.hakjuoh.protege_mcp.plugins;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Metadata for one OSGi bundle / Protégé plugin discovered in the running framework. */
public record InstalledPluginInfo(
        long bundleId,
        String symbolicName,
        String name,
        String version,
        String state,
        String vendor,
        boolean protegePlugin,
        List<String> matchedBridgeIds) {

    public InstalledPluginInfo {
        matchedBridgeIds = matchedBridgeIds == null ? List.of() : List.copyOf(matchedBridgeIds);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bundle_id", bundleId);
        m.put("symbolic_name", symbolicName);
        m.put("name", name == null ? symbolicName : name);
        m.put("version", version == null ? "" : version);
        m.put("state", state);
        m.put("vendor", vendor);
        m.put("protege_plugin", protegePlugin);
        m.put("matched_bridges", matchedBridgeIds);
        return m;
    }
}
