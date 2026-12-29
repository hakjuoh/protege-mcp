package io.github.hakjuoh.protege_mcp.plugins;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Probe outcome describing whether an {@link ExternalPluginBridge} is usable in this runtime. */
public record BridgeProbeResult(
        String bridgeId,
        String displayName,
        String description,
        BridgeAvailability status,
        List<String> capabilities,
        List<String> mcpTools,
        String bundleSymbolicName,
        String bundleVersion,
        String bundleState,
        String detail) {

    public BridgeProbeResult {
        capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
        mcpTools = mcpTools == null ? List.of() : List.copyOf(mcpTools);
        detail = detail == null ? "" : detail;
    }

    public boolean available() {
        return status == BridgeAvailability.AVAILABLE;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bridge_id", bridgeId);
        m.put("display_name", displayName);
        m.put("description", description);
        m.put("status", status.wireValue());
        m.put("capabilities", capabilities);
        m.put("mcp_tools", mcpTools);
        m.put("bundle_symbolic_name", bundleSymbolicName);
        m.put("bundle_version", bundleVersion);
        m.put("bundle_state", bundleState);
        m.put("detail", detail);
        return m;
    }

    public Map<String, Object> toExecutionMap(String engineName, List<String> apiCalls) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bridge_id", bridgeId);
        m.put("status", status.wireValue());
        m.put("bundle_symbolic_name", bundleSymbolicName);
        m.put("bundle_version", bundleVersion);
        m.put("bundle_state", bundleState);
        m.put("engine_name", engineName);
        m.put("api_calls", apiCalls == null ? List.of() : List.copyOf(apiCalls));
        m.put("detail", detail);
        return m;
    }
}
