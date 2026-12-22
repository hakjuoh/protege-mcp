package io.github.hakjuoh.protege_mcp.core.auth;

import java.util.List;
import java.util.Objects;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;

/**
 * Shared {@code tools/list} profile filtering for the live HTTP and headless stdio transports.
 * Keeps only tools allowed by the negotiated profile, projects each through
 * {@link OutputSchemaProfile}, and preserves {@code nextCursor} and {@code meta}.
 * A null profile fails closed: the result advertises no tools instead of throwing.
 */
public final class ToolListProfileFilter {

    private ToolListProfileFilter() {
    }

    public static ListToolsResult filterListToolsResult(ListToolsResult result,
            ToolProfileNegotiator.NegotiatedProfile profile,
            OutputSchemaProfile outputSchemaProfile) {
        Objects.requireNonNull(result, "result");
        OutputSchemaProfile effective = outputSchemaProfile == null
                ? OutputSchemaProfile.FULL : outputSchemaProfile;
        List<Tool> tools = result.tools() == null ? List.of() : result.tools();
        List<Tool> filtered = tools.stream()
                .filter(tool -> profile != null && profile.allows(tool.name()))
                .map(effective::project)
                .toList();
        return new ListToolsResult(filtered, result.nextCursor(), result.meta());
    }

    /** Filter {@code message} when it carries a {@link ListToolsResult}; otherwise return it unchanged. */
    public static JSONRPCMessage filterMessage(JSONRPCMessage message,
            ToolProfileNegotiator.NegotiatedProfile profile,
            OutputSchemaProfile outputSchemaProfile) {
        if (!(message instanceof JSONRPCResponse response)
                || !(response.result() instanceof ListToolsResult listTools)) {
            return message;
        }
        return new JSONRPCResponse(response.jsonrpc(), response.id(),
                filterListToolsResult(listTools, profile, outputSchemaProfile), response.error());
    }
}
