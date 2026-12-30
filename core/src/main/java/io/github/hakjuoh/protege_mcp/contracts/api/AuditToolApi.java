package io.github.hakjuoh.protege_mcp.contracts.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contract for exporting the redacted project audit log
 * ({@code export_audit_log}).
 */
public interface AuditToolApi {

    @McpTool(
            tool = BuiltInTool.EXPORT_AUDIT_LOG,
            title = "Export Audit Log",
            description = "Explicitly export the active project's redacted, owner-only audit "
                    + "streams as one deterministically ordered JSON Lines artifact. Dry-run is "
                    + "the default and writes nothing. A committed export requires a valid "
                    + "discovered project policy, server administration plus project read/write "
                    + "capabilities, and a project-contained output path.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    ExportAuditLogOutput exportAuditLog(ExportAuditLogInput input);

    record ExportAuditLogInput(
            @JsonProperty("dry_run")
            @Param(description = "When true (default), report the intended output and write nothing. Pass false to create the export after confirmation.")
            Boolean dryRun,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional dedicated project-relative output matching .protege-mcp/audit-export*.jsonl (default .protege-mcp/audit-export.jsonl).")
            String output) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExportAuditLogOutput(
            @Param(required = true, description = "True when the audit export file was written.")
            boolean exported,

            @JsonProperty("dry_run")
            @Param(required = true, description = "Whether dry_run mode ran without writing.")
            boolean dryRun,

            @Param(required = true, description = "Resolved destination path for the audit export.")
            String path,

            @Param(description = "SHA-256 hex digest of the exported JSONL file.")
            String sha256,

            @Param(description = "Size of the exported JSONL file in bytes.")
            Long bytes,

            @JsonProperty("event_count")
            @Param(description = "Total number of audit events included in the export.")
            Integer eventCount,

            @JsonProperty("source_count")
            @Param(description = "Number of owner audit stream files merged.")
            Integer sourceCount) {
    }
}
