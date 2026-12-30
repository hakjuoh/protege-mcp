package io.github.hakjuoh.protege_mcp.tools;

import io.github.hakjuoh.protege_mcp.contracts.api.AuditToolApi;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Explicit, confirmed export of the redacted owner-only audit streams for the active project. */
public final class AuditTools implements AuditToolApi {

    private final ToolContext context;

    AuditTools(ToolContext context) {
        this.context = context;
    }

    public static void register(ToolRegistry tools, ToolContext context) {
        tools.registerAnnotated(new AuditTools(context));
    }

    @Override
    public ExportAuditLogOutput exportAuditLog(ExportAuditLogInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        boolean dryRun = input.dryRun() == null || input.dryRun();
        String output = input.output() == null || input.output().isBlank() ? null : input.output().trim();
        if (dryRun) {
            return new ExportAuditLogOutput(
                    false, true, context.audit().previewExport(output), null, null, null, null);
        }
        String target = context.audit().previewExport(output);
        CallToolResult denied = WriteTools.checkWriteAllowed(context, exchange,
                "export the redacted project audit log to " + target);
        if (denied != null) {
            return Tools.unwrap(denied, ExportAuditLogOutput.class);
        }
        // The preference can flip while the confirmation dialog is open. Match prepare_release:
        // re-check immediately before the filesystem mutation instead of trusting the first read.
        if (context.controller().isReadOnly()) {
            return Tools.unwrap(WriteTools.readOnlyDenied(), ExportAuditLogOutput.class);
        }
        WorkspaceAudit.ExportResult result = context.audit().export(output);
        return new ExportAuditLogOutput(
                true, false, result.path(), result.sha256(),
                result.bytes(), result.eventCount(), result.sourceCount());
    }
}
