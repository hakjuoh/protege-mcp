package io.github.hakjuoh.protege_mcp.tools;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Shared read-only and interactive-confirmation gate for every ontology mutation. */
final class WriteAccessPolicy {
    private WriteAccessPolicy() {}

    static CallToolResult check(ToolContext ctx, String summary) {
        return check(ctx, null, summary);
    }

    static CallToolResult check(ToolContext ctx, McpSyncServerExchange exchange, String summary) {
        if (ctx.controller().isReadOnly()) {
            return readOnlyDenied();
        }
        if (ctx.controller().isConfirmWrites()) {
            if (exchange != null) {
                AuthenticatedPrincipal principal = DirectAccessPolicy.principal(exchange);
                InteractivePromptGateway gateway = ctx.interactivePromptGateway();
                if (principal != null && principal.grantId() != null
                        && gateway != null && gateway.handles(principal)) {
                    if (ctx.isTurnWriteAllowed(principal.grantId())) {
                        return null;
                    }
                    InteractivePromptGateway.WriteDecision decision =
                            gateway.confirmWrite(principal, summary);
                    if (decision == InteractivePromptGateway.WriteDecision.ALLOW_TURN) {
                        ctx.allowTurnWrites(principal.grantId());
                        return null;
                    }
                    if (decision == InteractivePromptGateway.WriteDecision.ALLOW_ONCE) {
                        return null;
                    }
                    return Tools.error("Write declined by the user.");
                }
            }
            WriteConfirmer confirmer = ctx.confirmer();
            if (confirmer == null || !confirmer.confirm(summary)) {
                return Tools.error("Write declined by the user.");
            }
        }
        return null;
    }

    static CallToolResult readOnlyDenied() {
        return Tools.error(
                "Server is in read-only mode; writes are disabled "
                        + "(toggle in Protégé ▸ Preferences ▸ MCP).");
    }
}
