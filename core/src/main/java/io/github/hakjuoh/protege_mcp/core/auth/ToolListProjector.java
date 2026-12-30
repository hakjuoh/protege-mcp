package io.github.hakjuoh.protege_mcp.core.auth;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;

/**
 * Shared {@code tools/list} projection for the live HTTP and headless stdio transports.
 * Optionally filters tools (for example, hiding assistant-only UI tools from external clients),
 * projects each through {@link OutputSchemaProfile}, and preserves {@code nextCursor} and {@code meta}.
 */
public final class ToolListProjector {

    private ToolListProjector() {
    }

    public static ListToolsResult projectListToolsResult(ListToolsResult result,
            OutputSchemaProfile outputSchemaProfile) {
        return projectListToolsResult(result, toolName -> true, outputSchemaProfile);
    }

    public static ListToolsResult projectListToolsResult(ListToolsResult result,
            Predicate<String> allowTool,
            OutputSchemaProfile outputSchemaProfile) {
        Objects.requireNonNull(result, "result");
        OutputSchemaProfile effective = outputSchemaProfile == null
                ? OutputSchemaProfile.FULL : outputSchemaProfile;
        List<Tool> tools = result.tools() == null ? List.of() : result.tools();
        List<Tool> projected = tools.stream()
                .filter(tool -> allowTool != null && allowTool.test(tool.name()))
                .map(effective::project)
                .toList();
        return new ListToolsResult(projected, result.nextCursor(), result.meta());
    }

    /** Project {@code message} when it carries a {@link ListToolsResult}; otherwise return it unchanged. */
    public static JSONRPCMessage projectMessage(JSONRPCMessage message,
            OutputSchemaProfile outputSchemaProfile) {
        return projectMessage(message, toolName -> true, outputSchemaProfile);
    }

    /** Filter and project {@code message} when it carries a {@link ListToolsResult}; otherwise return it unchanged. */
    public static JSONRPCMessage projectMessage(JSONRPCMessage message,
            Predicate<String> allowTool,
            OutputSchemaProfile outputSchemaProfile) {
        if (!(message instanceof JSONRPCResponse response)
                || !(response.result() instanceof ListToolsResult listTools)) {
            return message;
        }
        return new JSONRPCResponse(response.jsonrpc(), response.id(),
                projectListToolsResult(listTools, allowTool, outputSchemaProfile), response.error());
    }
}
