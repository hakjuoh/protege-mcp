package io.github.hakjuoh.protege_mcp.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessProjectQcService;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/** Policy validation and full project-QC commands: {@code validate-policy} and {@code validate}. */
final class CliValidateCommands {

    private CliValidateCommands() {
    }

    static int validatePolicy(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args, Set.of("--project"),
                Set.of("--no-network", "--no-external"));
        // Headless policy syntax/asset validation has no installed Protege reasoner registry.
        // Runtime reasoner availability is checked by the adapter that executes project QC.
        boolean noExternal = opts.flags.contains("--no-external");
        ProjectPolicy policy = ProjectPolicyLoader.load(Path.of(CliSupport.required(opts, "--project")),
                null, null, null, noExternal);
        Map<String, Object> result = CliReportFormatter.policyResult(policy);
        CliSupport.recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return CliReportFormatter.exitFor(policy);
    }

    /** Validate policy first, then execute the complete offline project gate with bundled HermiT. */
    static int validate(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args,
                Set.of("--project", "--reasoner", "--format", "--graph-mode", "--parallel",
                        "--output-json", "--output-junit", "--output-sarif", "--output-markdown"),
                Set.of("--no-network", "--no-external", "--obfuscate"));
        boolean explicitFormat = opts.values.containsKey("--format");
        String format = opts.values.getOrDefault("--format", "json");
        if (!Set.of("json", "markdown", "junit", "sarif").contains(format)) {
            throw new IllegalArgumentException("unknown --format '" + format
                    + "'; expected json, markdown, junit, or sarif");
        }
        int parallel = 1;
        if (opts.values.containsKey("--parallel")) {
            try {
                parallel = Integer.parseInt(opts.values.get("--parallel").trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("--parallel must be an integer between 1 and 64");
            }
            if (parallel < 1 || parallel > 64) {
                throw new IllegalArgumentException("--parallel must be between 1 and 64 (got "
                        + parallel + ")");
            }
        }
        Map<String, Path> outputFiles = resolveValidateOutputFiles(opts);
        boolean writeStdout = outputFiles.isEmpty() || explicitFormat;

        GraphMode graphMode = GraphMode.parse(opts.values.get("--graph-mode"), GraphMode.AUTO);
        boolean obfuscate = opts.flags.contains("--obfuscate");
        boolean noExternal = opts.flags.contains("--no-external");
        Path policyPath = Path.of(CliSupport.required(opts, "--project"));
        // Like `release` and `imports lock`, `validate` always confines assets to the project root:
        // the headless workspace capture enforces it regardless of the flag, so pre-validating
        // leniently would only trade a structured invalid-policy report (exit 1/2) for an
        // execution error (exit 3) with no report at all.
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        if (!policy.valid()) {
            return renderInvalidPolicy(policy, format, opts, noExternal, out, writeStdout, outputFiles);
        }

        FilesystemProjectWorkspace workspace = new FilesystemProjectWorkspace(policyPath);
        var factory = io.github.hakjuoh.protege_mcp.core.headless.HeadlessReasonerRegistry
                .defaultRegistry()
                .resolveForStartup(opts.values.get("--reasoner"), policy)
                .factory();
        final HeadlessProjectQcService.Result qc;
        try (WorkspaceSnapshot snapshot = workspace.capture()) {
            qc = HeadlessProjectQcService.runCaptured(workspace, snapshot, factory, 25,
                    LocalDate.now(ZoneOffset.UTC),
                    new HeadlessProjectQcService.Options(graphMode, obfuscate, parallel));
        } catch (IOException captureFailure) {
            return renderCaptureFailure(policy, captureFailure, format, opts, noExternal, out,
                    writeStdout, outputFiles);
        }
        ProjectQcReport combined = qc.report();
        Map<String, Object> result = new LinkedHashMap<>(qc.output());
        result.put("scope", "project_qc");
        CliSupport.recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        if (obfuscate) result.put("obfuscated", true);
        String sarifSource = obfuscate ? "ontology" : CliReportFormatter.rootArtifact(policy);
        for (Map.Entry<String, Path> entry : outputFiles.entrySet()) {
            String rendered = CliReportFormatter.renderProjectQcFormat(entry.getKey(), combined, result, sarifSource);
            writeAtomicOutputFile(entry.getValue(), rendered);
        }
        if (writeStdout) {
            out.print(CliReportFormatter.renderProjectQcFormat(format, combined, result, sarifSource));
        }
        return switch (combined.gate()) {
            case PASS -> 0;
            case FAIL -> 1;
            case ERROR -> 3;
        };
    }

    private static Map<String, Path> resolveValidateOutputFiles(CliSupport.Options opts) throws IOException {
        Map<String, String> flagToFormat = new LinkedHashMap<>();
        flagToFormat.put("--output-json", "json");
        flagToFormat.put("--output-junit", "junit");
        flagToFormat.put("--output-sarif", "sarif");
        flagToFormat.put("--output-markdown", "markdown");
        Map<String, Path> resolved = new LinkedHashMap<>();
        java.util.Set<Path> seenTargets = new java.util.LinkedHashSet<>();
        for (Map.Entry<String, String> entry : flagToFormat.entrySet()) {
            String raw = opts.values.get(entry.getKey());
            if (raw == null) {
                continue;
            }
            if (raw.isBlank()) {
                throw new IllegalArgumentException(entry.getKey() + " must not be blank");
            }
            Path p = Path.of(raw).toAbsolutePath().normalize();
            Path parent = p.getParent();
            if (parent == null || !Files.isDirectory(parent)) {
                throw new IllegalArgumentException(entry.getKey()
                        + " parent directory does not exist: " + parent);
            }
            if (Files.isSymbolicLink(p) || Files.isDirectory(p)) {
                throw new IllegalArgumentException(entry.getKey()
                        + " target must not be a symlink or directory: " + p);
            }
            Path canonicalParent = parent.toRealPath();
            Path canonicalTarget = canonicalParent.resolve(p.getFileName()).normalize();
            if (!seenTargets.add(canonicalTarget)) {
                throw new IllegalArgumentException("Duplicate output path for " + entry.getKey()
                        + ": " + canonicalTarget);
            }
            resolved.put(entry.getValue(), canonicalTarget);
        }
        return resolved;
    }

    private static void writeAtomicOutputFile(Path target, String content) throws IOException {
        io.github.hakjuoh.protege_mcp.core.workspace.AtomicFiles.writeBytes(
                target,
                content.getBytes(StandardCharsets.UTF_8),
                "." + target.getFileName() + ".");
    }

    private static int renderInvalidPolicy(ProjectPolicy policy, String format, CliSupport.Options opts,
            boolean noExternal, PrintStream out, boolean writeStdout,
            Map<String, Path> outputFiles) throws Exception {
        Map<String, Object> result = CliReportFormatter.policyResult(policy);
        result.put("scope", "policy_validation");
        CliSupport.recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        boolean noNetwork = opts.flags.contains("--no-network");
        for (Map.Entry<String, Path> entry : outputFiles.entrySet()) {
            writeAtomicOutputFile(entry.getValue(),
                    CliReportFormatter.renderInvalidPolicyFormat(
                            CliSupport.JSON, entry.getKey(), policy, result, noNetwork, noExternal));
        }
        if (writeStdout) {
            out.print(CliReportFormatter.renderInvalidPolicyFormat(
                    CliSupport.JSON, format, policy, result, noNetwork, noExternal));
        }
        return CliReportFormatter.exitFor(policy);
    }

    private static int renderCaptureFailure(ProjectPolicy policy, IOException failure,
            String format, CliSupport.Options opts, boolean noExternal, PrintStream out,
            boolean writeStdout, Map<String, Path> outputFiles) throws Exception {
        Map<String, Object> result = CliReportFormatter.captureErrorEnvelope(
                policy, failure, "project_qc", noExternal);
        CliSupport.recordNoNetwork(opts, result);
        boolean noNetwork = opts.flags.contains("--no-network");
        for (Map.Entry<String, Path> entry : outputFiles.entrySet()) {
            writeAtomicOutputFile(entry.getValue(),
                    CliReportFormatter.renderCaptureFailureFormat(
                            CliSupport.JSON, entry.getKey(), policy, failure, result, noNetwork, noExternal));
        }
        if (writeStdout) {
            out.print(CliReportFormatter.renderCaptureFailureFormat(
                    CliSupport.JSON, format, policy, failure, result, noNetwork, noExternal));
        }
        return 3;
    }

    // ===================================================================== release

}
