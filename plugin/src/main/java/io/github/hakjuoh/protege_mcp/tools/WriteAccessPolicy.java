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
        InteractivePromptGateway.WriteDecision outcome = confirmWriteOutcome(ctx, exchange, summary);
        if (outcome == InteractivePromptGateway.WriteDecision.TIMED_OUT) {
            return refusal("write_timeout", "Write confirmation timed out waiting for user approval.");
        }
        if (outcome != InteractivePromptGateway.WriteDecision.ALLOW_ONCE
                && outcome != InteractivePromptGateway.WriteDecision.ALLOW_TURN) {
            return refusal("write_declined", "Write declined by the user.");
        }
        return null;
    }

    static boolean confirmWrite(ToolContext ctx, McpSyncServerExchange exchange, String summary) {
        InteractivePromptGateway.WriteDecision outcome = confirmWriteOutcome(ctx, exchange, summary);
        return outcome == InteractivePromptGateway.WriteDecision.ALLOW_ONCE
                || outcome == InteractivePromptGateway.WriteDecision.ALLOW_TURN;
    }

    private static InteractivePromptGateway.WriteDecision confirmWriteOutcome(
            ToolContext ctx, McpSyncServerExchange exchange, String summary) {
        if (!ctx.controller().isConfirmWrites()) {
            return InteractivePromptGateway.WriteDecision.ALLOW_ONCE;
        }
        if (exchange != null) {
            AuthenticatedPrincipal principal = DirectAccessPolicy.principal(exchange);
            InteractivePromptGateway gateway = ctx.interactivePromptGateway();
            if (principal != null && principal.grantId() != null
                    && gateway != null && gateway.handles(principal)) {
                if (ctx.isTurnWriteAllowed(principal.grantId())) {
                    return InteractivePromptGateway.WriteDecision.ALLOW_TURN;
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
                    return InteractivePromptGateway.WriteDecision.ALLOW_TURN;
                }
                if (decision == InteractivePromptGateway.WriteDecision.ALLOW_ONCE) {
                    if (ctx.access() != null) {
                        ctx.audit().recordAssistantGrant(
                                "assistant.write.approved", principal, "ontology:write",
                                summary, "once", principal.grantId(), true);
                    }
                    return InteractivePromptGateway.WriteDecision.ALLOW_ONCE;
                }
                if (ctx.access() != null) {
                    String reason = decision == InteractivePromptGateway.WriteDecision.TIMED_OUT
                            ? "timeout" : "denied";
                    ctx.audit().recordAssistantGrant(
                            "assistant.write.denied", principal, "ontology:write",
                            summary, reason, principal.grantId(), false);
                }
                return decision == InteractivePromptGateway.WriteDecision.TIMED_OUT
                        ? InteractivePromptGateway.WriteDecision.TIMED_OUT
                        : InteractivePromptGateway.WriteDecision.DENY;
            }
        }
        WriteConfirmer confirmer = ctx.confirmer();
        return (confirmer != null && confirmer.confirm(summary))
                ? InteractivePromptGateway.WriteDecision.ALLOW_ONCE
                : InteractivePromptGateway.WriteDecision.DENY;
    }

    static void requireAllowed(ToolContext ctx, McpSyncServerExchange exchange, String summary) {
        if (ctx.controller().isReadOnly()) {
            throw new ToolArgException("read_only",
                    "Server is in read-only mode; writes are disabled "
                            + "(toggle in Protégé ▸ Preferences ▸ MCP).",
                    java.util.Map.of("effects_prevented", true), false);
        }
        InteractivePromptGateway.WriteDecision outcome = confirmWriteOutcome(ctx, exchange, summary);
        if (outcome == InteractivePromptGateway.WriteDecision.TIMED_OUT) {
            throw new ToolArgException("write_timeout",
                    "Write confirmation timed out waiting for user approval.",
                    java.util.Map.of("effects_prevented", true), false);
        }
        if (outcome != InteractivePromptGateway.WriteDecision.ALLOW_ONCE
                && outcome != InteractivePromptGateway.WriteDecision.ALLOW_TURN) {
            throw new ToolArgException("write_declined",
                    "Write declined by the user.",
                    java.util.Map.of("effects_prevented", true), false);
        }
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
