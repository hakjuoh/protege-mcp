package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.external.ExternalReuseLedger;
import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Live plugin tool for exporting redacted, deterministic grounding and minting training signals. */
public final class GroundingSignalTools {

    private GroundingSignalTools() {
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("export_grounding_signals", (exchange, request) -> {
            Map<String, Object> args = Tools.args(request);
            boolean dryRun = Tools.optBool(args, "dry_run", true);
            boolean overwrite = Tools.optBool(args, "overwrite", false);
            boolean confirm = Tools.optBool(args, "confirm", false);
            String output = Tools.optString(args, "output");
            String expectedTargetDigest = Tools.optString(args, "expected_target_digest");
            String policyPathArg = Tools.optString(args, "policy_path");

            ProjectPolicy policy = RevisionTools.resolvePolicy(ctx, policyPathArg).policy();
            if (!policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
                return Tools.error("export_grounding_signals requires a valid discovered project policy.");
            }
            Path root;
            try {
                root = policy.projectRoot().toRealPath();
            } catch (IOException e) {
                return Tools.error("Failed to resolve project root: " + e.getMessage());
            }

            Path source = GroundingSignalStore.resolveStorePath(policy, root);
            Path dest = output == null ? source : root.resolve(output).normalize();
            if (!dest.startsWith(root)) {
                return Tools.error("output escapes project root: " + output);
            }

            List<String> signalTypes = Tools.stringList(args, "signal_types");
            Long sinceSequence = args.get("since_sequence") instanceof Number n ? n.longValue() : null;
            String sinceExportDigest = Tools.optString(args, "since_export_digest");
            boolean reconcileActive = Tools.optBool(args, "reconcile_active", false);
            var exportOptions = new GroundingSignalStore.ExportOptions(
                    signalTypes, sinceSequence, sinceExportDigest, reconcileActive);
            if (!dryRun) {
                if (!confirm) {
                    return Tools.error("export_grounding_signals with dry_run=false requires confirm=true.");
                }
                CallToolResult denied = WriteTools.checkWriteAllowed(ctx, exchange,
                        "export grounding training signals to " + root.relativize(dest));
                if (denied != null) {
                    return denied;
                }
                ctx.writeLock().lock();
                try {
                    if (ctx.controller().isReadOnly()) {
                        return WriteTools.readOnlyDenied();
                    }
                    return runExport(root, source, dest, false, overwrite, expectedTargetDigest, policy, exportOptions);
                } finally {
                    ctx.writeLock().unlock();
                }
            }
            return runExport(root, source, dest, true, overwrite, expectedTargetDigest, policy, exportOptions);
        });
    }

    private static CallToolResult runExport(Path root, Path source, Path dest, boolean dryRun,
            boolean overwrite, String expectedTargetDigest, ProjectPolicy policy,
            GroundingSignalStore.ExportOptions exportOptions) {
        try {
            List<ExternalReuseLedger.Entry> reuseEntries = ExternalReuseLedger.verifiedEntries(policy);
            GroundingSignalStore.ExportResult exported = GroundingSignalStore.export(
                    root, source, dest, dryRun, overwrite, expectedTargetDigest, reuseEntries, exportOptions);
            Tools.Json out = Tools.json()
                    .put("dry_run", exported.dryRun())
                    .put("written", exported.written())
                    .put("source_path", root.relativize(exported.sourcePath()).toString().replace('\\', '/'))
                    .put("output_path", root.relativize(exported.outputPath()).toString().replace('\\', '/'))
                    .put("record_count", exported.recordCount())
                    .put("bytes", exported.bytes())
                    .put("export_digest", exported.exportDigest())
                    .put("counts_by_type", exported.countsByType())
                    .put("latest_sequence", exported.latestSequence())
                    .put("reconciled", exported.reconciled());
            if (exported.dryRun() || exported.bytes() <= GroundingSignalStore.MAX_BYTES) {
                out.put("jsonl", exported.jsonl());
            }
            return out.result();
        } catch (IOException | IllegalArgumentException e) {
            return Tools.error("Failed to export grounding signals: " + e.getMessage());
        }
    }
}
