package io.github.hakjuoh.protege_mcp.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.contracts.GateStatus;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessReleaseResults;
import io.github.hakjuoh.protege_mcp.core.release.HeadlessReleaseService;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/** Release preparation command: {@code release}. */
final class CliReleaseCommands {

    private CliReleaseCommands() {
    }

    static int release(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args,
                Set.of("--project", "--reasoner", "--output", "--baseline", "--created-at", "--limit"),
                Set.of("--dry-run", "--no-network", "--no-external"));
        Path policyPath = Path.of(CliSupport.required(opts, "--project"));
        boolean dryRun = opts.flags.contains("--dry-run");
        boolean noExternal = opts.flags.contains("--no-external");
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        if (!policy.valid()) {
            Map<String, Object> invalid = CliReportFormatter.policyResult(policy);
            invalid.put("scope", "release");
            invalid.put("prepared", false);
            invalid.put("dry_run", dryRun);
            invalid.put("artifacts", List.of());
            CliSupport.recordNoNetwork(opts, invalid);
            if (noExternal) invalid.put("no_external_paths", true);
            CliSupport.JSON.writeValue(out, invalid);
            out.println();
            return CliReportFormatter.exitFor(policy);
        }

        int limit = 100;
        if (opts.values.containsKey("--limit")) {
            try {
                limit = Integer.parseInt(opts.values.get("--limit"));
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException("--limit must be an integer");
            }
        }
        Path output = opts.values.containsKey("--output")
                ? Path.of(opts.values.get("--output")) : null;
        Path baseline = opts.values.containsKey("--baseline")
                ? Path.of(opts.values.get("--baseline")) : null;
        var factory = io.github.hakjuoh.protege_mcp.core.headless.HeadlessReasonerRegistry
                .defaultRegistry()
                .resolveForStartup(opts.values.get("--reasoner"), policy)
                .factory();
        final HeadlessReleaseService.Result release;
        try {
            release = HeadlessReleaseService.execute(
                    new FilesystemProjectWorkspace(policyPath),
                    factory,
                    new HeadlessReleaseService.Request(output, baseline, dryRun,
                            opts.values.get("--created-at"), limit),
                    Clock.systemUTC());
        } catch (IOException captureOrReleaseError) {
            Map<String, Object> errorResult = CliReportFormatter.captureErrorEnvelope(
                    policy, captureOrReleaseError, "release", noExternal);
            CliSupport.recordNoNetwork(opts, errorResult);
            errorResult.put("prepared", false);
            errorResult.put("dry_run", dryRun);
            errorResult.put("artifacts", List.of());
            CliSupport.JSON.writeValue(out, errorResult);
            out.println();
            return 3;
        }

        Map<String, Object> result = HeadlessReleaseResults.project(release);
        CliSupport.recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        CliSupport.JSON.writeValue(out, result);
        out.println();
        if (release.gate().gate() == GateStatus.PASS && !release.artifactsAvailable()) {
            return 3;
        }
        return switch (release.gate().gate()) {
            case PASS -> 0;
            case FAIL -> 1;
            case ERROR -> 3;
        };
    }

    static String boundedPreview(byte[] content) {
        return HeadlessReleaseResults.boundedPreview(content);
    }

}
