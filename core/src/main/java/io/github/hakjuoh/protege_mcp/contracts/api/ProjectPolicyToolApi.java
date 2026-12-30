package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonView;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contracts for project policy inspection and strict project QC
 * execution ({@code get_project_policy}, {@code run_project_qc}).
 */
public interface ProjectPolicyToolApi {

    @McpTool(
            tool = BuiltInTool.GET_PROJECT_POLICY,
            title = "Get Project Policy",
            description = "Discover, return, and validate the effective version-controlled "
                    + "ontology project policy. Call this before project-governed external-term, "
                    + "QC, mapping, release, or project-file workflows, and after "
                    + "write_project_policy to verify edits. YAML is parsed strictly, validated "
                    + "against the policy schema, defaulted deterministically, and checked for "
                    + "missing/escaping assets, invalid CURIEs/regexes, workspace bindings, and "
                    + "unavailable required reasoners. With no policy, policy_loaded=false (pass "
                    + "require_policy=true to fail with policy_not_found).",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = true)
    Map<String, Object> getProjectPolicy(GetProjectPolicyInput input);

    @McpTool(
            tool = BuiltInTool.RUN_PROJECT_QC,
            title = "Run Project Qc",
            description = "Run the strict project-policy QC gate when a project policy is loaded "
                    + "or policy_path is supplied, or run an ad-hoc QC suite (reasoner, profile, "
                    + "structural, governance, invariants, cqs, shacl) in live mode when ad-hoc "
                    + "stages/checks are passed without a policy. Every stage executes against "
                    + "one isolated shared snapshot and collapses to a single gate verdict.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = true)
    Map<String, Object> runProjectQc(RunProjectQcInput input);

    // ---- Inputs ----

    record GetProjectPolicyInput(
            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(description = "Optional local path to project.yaml. When omitted, discover .protege-mcp/project.yaml from the active ontology document upward.")
            String policyPath,

            @JsonProperty("require_policy")
            @Param(description = "When true, report valid=false with a policy_not_found error if no project policy is discovered (default false).")
            Boolean requirePolicy) {
    }

    record AdHocInvariantInput(
            @Param(required = true, description = "A SPARQL SELECT/ASK whose results are violations.")
            String sparql,

            @Param(description = "Optional stable id.")
            String id,

            @Param(description = "Human message for a violation.")
            String message,

            @Param(description = "error (default) | warn | info.")
            String severity,

            @JsonProperty("include_inferred")
            @Param(description = "Run over inferred triples (default false).")
            Boolean includeInferred) {
    }

    record RunProjectQcInput(
            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(description = "Optional explicit local project policy; otherwise discover it.")
            String policyPath,

            @Param(min = 0, max = 1000, description = "Maximum findings/samples per stage (default 25).")
            Integer limit,

            @JsonProperty("graph_mode")
            @Param(enumValues = {"auto", "asserted", "entailed", "both"},
                    description = "Graph evaluation mode for CQs and SHACL (default auto).")
            String graphMode,

            @Param(description = "Strip private ABox IRIs, literal values, and paths from the report.")
            Boolean obfuscate,

            @JsonProperty("include_quality_smells")
            @Param(description = "Override validation.structural.include_quality_smells to evaluate all 28 deterministic modeling quality smells.")
            Boolean includeQualitySmells,

            @Param(min = 1, max = 64,
                    description = "Worker concurrency for independent QC stages and validation suites (default 1, bounded to available CPUs, max 16).")
            Integer parallel,

            @JsonProperty("report_formats")
            @Param(description = "Optional single-run report renderings attached under 'reports' (json, markdown, junit, sarif).")
            @Items(enumValues = {"json", "markdown", "junit", "sarif"})
            List<String> reportFormats,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @Param(description = "Subset of: interoperability, reasoner, profile, governance, structural, invariants, cqs, shacl.")
            List<String> stages,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("required_stages")
            @Param(description = "Stages that must complete; missing/skipped/error becomes gate=error.")
            List<String> requiredStages,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("error_on_missing_required")
            @Param(description = "Fail closed when a required/requested stage cannot run.")
            Boolean errorOnMissingRequired,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("owl_profile")
            @Param(description = "OWL 2 profile for the profile stage: DL (default), EL, QL, RL.")
            String owlProfile,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("fail_on")
            @Param(description = "Gate severity: none | warn | error (default error).")
            String failOn,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("required_namespaces")
            @Param(description = "Governance: allowed owned-entity namespaces.")
            List<String> requiredNamespaces,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("iri_pattern")
            @Param(description = "Governance: Java regex for owned entity IRIs.")
            String iriPattern,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("required_annotations")
            @Param(description = "Governance: required annotation properties.")
            List<String> requiredAnnotations,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("check_ownership")
            @Param(description = "Governance: enforce import layering (default true).")
            Boolean checkOwnership,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("timeout_ms")
            @Param(description = "Time budget in ms for the SPARQL and SHACL stages (default 120000).")
            Integer timeoutMs,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("shacl_shapes")
            @Param(description = "SHACL shapes graph as Turtle (inline) for the 'shacl' stage.")
            String shaclShapes,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("shacl_shapes_path")
            @Param(description = "Local file path to a SHACL shapes document for the 'shacl' stage.")
            String shaclShapesPath,

            @JsonView(SchemaViews.DynamicPolicy.class)
            @Param(description = "Invariants for the 'invariants' stage (SPARQL invariant queries).")
            List<AdHocInvariantInput> invariants) {
    }
}
