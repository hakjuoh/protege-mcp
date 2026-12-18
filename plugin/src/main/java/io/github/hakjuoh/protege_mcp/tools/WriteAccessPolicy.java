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
        if (!confirmWrite(ctx, exchange, summary)) {
            return refusal("write_declined", "Write declined by the user.");
        }
        return null;
    }

    static boolean confirmWrite(ToolContext ctx, McpSyncServerExchange exchange, String summary) {
        if (!ctx.controller().isConfirmWrites()) {
            return true;
        }
        if (exchange != null) {
            AuthenticatedPrincipal principal = DirectAccessPolicy.principal(exchange);
            InteractivePromptGateway gateway = ctx.interactivePromptGateway();
            if (principal != null && principal.grantId() != null
                    && gateway != null && gateway.handles(principal)) {
                if (ctx.isTurnWriteAllowed(principal.grantId())) {
                    return true;
                }
                InteractivePromptGateway.WriteDecision decision =
                        gateway.confirmWrite(principal, summary);
                if (decision == InteractivePromptGateway.WriteDecision.ALLOW_TURN) {
                    if (ctx.access() != null) {
                        ctx.audit().recordAssistantGrant(
                                "assistant.write.approved", principal, "ontology:write",
                                summary, "turn", principal.grantId(), true);
                    }
                    ctx.allowTurnWrites(principal.clientId(), principal.grantId());
                    return true;
                }
                if (decision == InteractivePromptGateway.WriteDecision.ALLOW_ONCE) {
                    if (ctx.access() != null) {
                        ctx.audit().recordAssistantGrant(
                                "assistant.write.approved", principal, "ontology:write",
                                summary, "once", principal.grantId(), true);
                    }
                    return true;
                }
                if (ctx.access() != null) {
                    ctx.audit().recordAssistantGrant(
                            "assistant.write.denied", principal, "ontology:write",
                            summary, "denied", principal.grantId(), false);
                }
                return false;
            }
        }
        WriteConfirmer confirmer = ctx.confirmer();
        return confirmer != null && confirmer.confirm(summary);
    }

    static CallToolResult readOnlyDenied() {
        return refusal("read_only",
                "Server is in read-only mode; writes are disabled "
                        + "(toggle in Protégé ▸ Preferences ▸ MCP).");
    }

    /** A refusal made BEFORE anything was written: the audit records effects_prevented, not outcome unknown. */
    private static CallToolResult refusal(String code, String message) {
        return ToolResults.error(io.github.hakjuoh.protege_mcp.contracts.ToolError.of(
                code, message, java.util.Map.of("effects_prevented", true), false));
    }
}
