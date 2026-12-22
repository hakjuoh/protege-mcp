package io.github.hakjuoh.protege_mcp.tools;

import java.util.Map;

import io.github.hakjuoh.protege_mcp.contracts.UiContextToolSchemas;

/**
 * Live Protégé Desktop workspace, panel, and selection inspection tool ({@code get_ui_context}).
 */
final class UiContextTools {

    private static final int DEFAULT_HISTORY_LIMIT = 10;
    private static final int MAX_HISTORY_LIMIT = UiContextTracker.MAX_RECENT_SELECTIONS;

    private UiContextTools() {
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool(UiContextToolSchemas.TOOL_GET_UI_CONTEXT,
                (ex, req) -> execute(ctx, Tools.args(req)));
    }

    private static io.modelcontextprotocol.spec.McpSchema.CallToolResult execute(
            ToolContext ctx, Map<String, Object> args) {
        String tabId = Tools.optString(args, "tab_id");
        boolean includeAllTabs = Tools.optBool(args, "include_all_tabs", false);
        int historyLimit = Tools.optInt(args, "history_limit", DEFAULT_HISTORY_LIMIT);
        if (historyLimit < 0 || historyLimit > MAX_HISTORY_LIMIT) {
            throw new ToolArgException("history_limit must be between 0 and "
                    + MAX_HISTORY_LIMIT + " (got " + historyLimit + ").");
        }
        UiContextGateway.Options options = new UiContextGateway.Options(
                tabId == null || tabId.isBlank() ? null : tabId.trim(),
                includeAllTabs,
                historyLimit);
        UiContextGateway gateway = ctx.uiContextGateway();
        return Tools.ok(ctx.access().compute(mm -> gateway.readContext(mm, options)));
    }
}
