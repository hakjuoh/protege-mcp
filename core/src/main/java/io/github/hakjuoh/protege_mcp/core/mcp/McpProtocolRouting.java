package io.github.hakjuoh.protege_mcp.core.mcp;

import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.MetaKeys;
import io.modelcontextprotocol.spec.ProtocolVersions;

/**
 * Deterministic protocol-era classification shared between the live HTTP servlet and the
 * headless stdio server so dual-era endpoints route stateless MCP requests and legacy
 * session-based requests consistently.
 */
public final class McpProtocolRouting {

    public static final String LATEST_STATELESS_PROTOCOL_VERSION =
            McpSchema.LATEST_PROTOCOL_VERSION;

    private static final Set<String> LEGACY_PROTOCOL_VERSIONS = Set.of(
            ProtocolVersions.MCP_2024_11_05,
            ProtocolVersions.MCP_2025_03_26,
            ProtocolVersions.MCP_2025_06_18,
            ProtocolVersions.MCP_2025_11_25);

    private static final Set<String> STATELESS_ONLY_METHODS = Set.of(
            McpSchema.METHOD_SERVER_DISCOVER,
            McpSchema.METHOD_SUBSCRIPTIONS_LISTEN);

    private McpProtocolRouting() {
    }

    /** True when {@code version} names an initialization-based (pre-stateless) MCP revision. */
    public static boolean isLegacyProtocolVersion(String version) {
        return version != null && LEGACY_PROTOCOL_VERSIONS.contains(version.trim());
    }

    /**
     * Extracts {@code params._meta["io.modelcontextprotocol/protocolVersion"]} when present as a
     * non-blank JSON string; otherwise returns {@code null}.
     */
    public static String extractMetaProtocolVersion(JsonNode message) {
        if (message == null || !message.isObject()) {
            return null;
        }
        JsonNode params = message.get("params");
        if (params == null || !params.isObject()) {
            return null;
        }
        JsonNode meta = params.get("_meta");
        if (meta == null || !meta.isObject()) {
            return null;
        }
        JsonNode version = meta.get(MetaKeys.PROTOCOL_VERSION);
        if (version == null || !version.isTextual()) {
            return null;
        }
        String text = version.asText();
        return text.isBlank() ? null : text;
    }

    /**
     * True when {@code message} is a JSON-RPC object targeting the stateless protocol era — either
     * because it carries a per-request protocol version in {@code params._meta} or because it
     * invokes a stateless-only method such as {@code server/discover} or
     * {@code subscriptions/listen}.
     */
    public static boolean isStatelessJsonRpcMessage(JsonNode message) {
        if (message == null || !message.isObject()) {
            return false;
        }
        if (extractMetaProtocolVersion(message) != null) {
            return true;
        }
        JsonNode method = message.get("method");
        return method != null && method.isTextual()
                && STATELESS_ONLY_METHODS.contains(method.asText());
    }

    /**
     * True when {@code message} is a legacy {@code initialize} handshake (method
     * {@code "initialize"} without a stateless per-request protocol version in {@code _meta}).
     */
    public static boolean isLegacyInitializeRequest(JsonNode message) {
        if (message == null || !message.isObject()) {
            return false;
        }
        JsonNode method = message.get("method");
        return method != null && method.isTextual()
                && "initialize".equals(method.asText())
                && extractMetaProtocolVersion(message) == null;
    }
}
