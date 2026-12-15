package io.github.hakjuoh.protege_mcp.core.auth;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Complete capability declaration for the public in-Protégé MCP tool catalog. */
public final class ToolCapabilityCatalog {

    private static final Set<String> EXTERNAL_TERM_TOOLS = Set.of(
            BuiltInTool.SEARCH_EXTERNAL_TERMS.wireName(),
            BuiltInTool.INSPECT_EXTERNAL_TERM.wireName(),
            BuiltInTool.PROPOSE_TERM_REUSE.wireName());

    private static final Map<String, Set<String>> REQUIRED = declarations();

    private ToolCapabilityCatalog() {
    }

    public static Set<String> names() {
        return REQUIRED.keySet();
    }

    public static Set<String> required(String toolName) {
        Set<String> required = REQUIRED.get(toolName);
        if (required == null) throw new IllegalArgumentException("Unknown built-in tool: " + toolName);
        return required;
    }

    /**
     * Resolve missing grants while preserving the released public contract. External terminology
     * tools continue to advertise general {@code network:access}, but may be satisfied by the
     * narrower {@code external-terms:read} grant used by the built-in Assistant.
     */
    public static List<String> missingForTool(String toolName, Set<String> granted,
            Set<String> required) {
        return CapabilityAuthorizer.missing(granted,
                authorizationRequirements(toolName, granted, required));
    }

    /** Exact capabilities to attribute for one authorization decision and its audit event. */
    public static Set<String> authorizationRequirements(String toolName, Set<String> granted,
            Set<String> required) {
        if (required == null) throw new IllegalArgumentException("required capabilities must not be null");
        if (!EXTERNAL_TERM_TOOLS.contains(toolName)
                || !required.contains(Capability.NETWORK_ACCESS.value())
                || CapabilityAuthorizer.allows(granted, Capability.NETWORK_ACCESS.value())
                || !CapabilityAuthorizer.allows(granted, Capability.EXTERNAL_TERMS_READ.value())) {
            return required;
        }
        Set<String> effective = new LinkedHashSet<>(required);
        effective.remove(Capability.NETWORK_ACCESS.value());
        effective.add(Capability.EXTERNAL_TERMS_READ.value());
        return Collections.unmodifiableSet(effective);
    }

    private static Map<String, Set<String>> declarations() {
        Map<String, Set<String>> map = new LinkedHashMap<>();
        for (BuiltInTool tool : BuiltInTool.liveTools()) {
            if (tool.requiredCapabilities().isEmpty()) {
                throw new IllegalStateException("Built-in live tool missing capabilities: "
                        + tool.wireName());
            }
            if (map.putIfAbsent(tool.wireName(), tool.requiredCapabilities()) != null) {
                throw new IllegalStateException("duplicate capability declaration for "
                        + tool.wireName());
            }
        }
        return Collections.unmodifiableMap(map);
    }
}
