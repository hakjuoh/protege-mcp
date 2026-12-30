package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonView;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contracts for release-gate evaluation and atomic release bundle
 * preparation ({@code run_release_gate}, {@code prepare_release}).
 */
public interface ReleaseToolApi {

    @McpTool(
            tool = BuiltInTool.RUN_RELEASE_GATE,
            title = "Run Release Gate",
            description = "Read-only release gate over the active ontology: runs the strict "
                    + "project-policy QC gate, verifies import provenance, version IRI, verified "
                    + "serialization round trip, fingerprint stability, and optional asserted "
                    + "baseline_manifest comparison, returning a bounded manifest and report "
                    + "preview without writing.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = true)
    Map<String, Object> runReleaseGate(RunReleaseGateInput input);

    @McpTool(
            tool = BuiltInTool.PREPARE_RELEASE,
            title = "Prepare Release",
            description = "Produce the verified release bundle after run_release_gate passes. "
                    + "Dry-run is the default (computes manifest, QC reports, RO-Crate metadata, "
                    + "and optional diff inline without writing). Pass dry_run=false to publish "
                    + "every artifact failure-atomically into the project-confined release output "
                    + "directory.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    Map<String, Object> prepareRelease(PrepareReleaseInput input);

    // ---- Inputs ----

    record RunReleaseGateInput(
            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(description = "Optional explicit local project policy; otherwise discover it.")
            String policyPath,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @Param(enumValues = {"deny", "allow"},
                    description = "Provenance posture for remote-backed closure members: deny (default) or allow (recorded as a caveat).")
            String network,

            @JsonProperty("baseline_manifest")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-confined path to a prior release manifest.json to compare against (asserted-axiom diff only).")
            String baselineManifest,

            @Param(min = 0, max = 1000,
                    description = "Maximum samples/findings per stage and in the report excerpt (default 50).")
            Integer limit) {
    }

    record PrepareReleaseInput(
            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(description = "Optional explicit local project policy; otherwise discover it.")
            String policyPath,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @Param(enumValues = {"deny", "allow"},
                    description = "Provenance posture for remote-backed closure members: deny (default) or allow (recorded as a caveat).")
            String network,

            @JsonProperty("baseline_manifest")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-confined path to a prior release manifest.json to compare against (asserted diff only).")
            String baselineManifest,

            @JsonProperty("dry_run")
            @Param(description = "When true (default) compute and return every artifact inline without writing. Pass false to commit artifacts to the output directory.")
            Boolean dryRun,

            @JsonProperty("created_at")
            @Param(maxLength = 128,
                    description = "Optional ISO-8601 UTC timestamp stamped into the manifest and crate for reproducibility.")
            String createdAt,

            @JsonProperty("output_dir")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project-relative release output directory (default policy release.output_dir).")
            String outputDir,

            @Param(min = 0, max = 1000,
                    description = "Maximum samples/findings per stage and in the report excerpt (default 50).")
            Integer limit) {
    }
}
