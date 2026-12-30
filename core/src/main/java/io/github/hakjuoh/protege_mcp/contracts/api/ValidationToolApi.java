package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contract for structural modeling-quality audit and OWL 2 profile
 * validation ({@code validate_ontology}).
 */
public interface ValidationToolApi {

    @McpTool(
            tool = BuiltInTool.VALIDATE_ONTOLOGY,
            title = "Validate Ontology",
            description = "Audit the active ontology for modelling-quality issues (not logical "
                    + "consistency — use run_reasoner for that). Runs structural checks and "
                    + "reports, per check, a count and sample offenders. Set "
                    + "include_quality_smells=true to also run 28 opt-in modeling quality smell "
                    + "checks (including unformalized_definition_mention, circular_definition, "
                    + "near_duplicate_concepts, redundant_subclass_axiom, "
                    + "redundant_restriction_or_equivalence, sibling_pattern_asymmetry, "
                    + "missing_sibling_disjointness, asymmetric_inverse_property, vacuous_axiom, "
                    + "and unused_property). Set include_imports=true to audit the whole imports "
                    + "closure, with_reasoner=true to include the reasoner's consistency verdict, "
                    + "or check_profile=true to evaluate OWL 2 profile conformance.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    ValidateOntologyOutput validateOntology(ValidateOntologyInput input);

    record ValidateOntologyInput(
            @JsonProperty("include_imports")
            @Param(description = "Audit the imports closure too (default false).")
            Boolean includeImports,

            @Param(description = "Subset of structural or modeling-quality smell check ids to run (default all).")
            List<String> checks,

            @JsonProperty("include_quality_smells")
            @Param(description = "Also run the 28 opt-in modeling quality smell checks (default false), including unformalized_definition_mention, circular_definition, near_duplicate_concepts, redundant_subclass_axiom, redundant_restriction_or_equivalence, sibling_pattern_asymmetry, missing_sibling_disjointness, asymmetric_inverse_property, universal_without_existential, vacuous_axiom, unused_property, top_property_attachment, and annotation/metadata consistency checks.")
            Boolean includeQualitySmells,

            @JsonProperty("with_reasoner")
            @Param(description = "Also report the reasoner's consistency / unsatisfiable classes (uses the already-classified reasoner; run_reasoner first for a current verdict). Default false.")
            Boolean withReasoner,

            @JsonProperty("check_profile")
            @Param(description = "Also check OWL 2 profile conformance (bounded by limit) alongside structural checks. Default false.")
            Boolean checkProfile,

            @JsonProperty("owl_profile")
            @Param(description = "Target OWL 2 profile when check_profile=true: DL (default or active project.yaml reasoning.owl_profile), EL, QL, RL, or 'all' to evaluate all four decidable profiles at once.")
            String owlProfile,

            @Param(description = "Max sample offenders/details per check (default 25).")
            Integer limit,

            @JsonProperty("timeout_ms")
            @Param(description = "Time budget in ms before the call returns a timeout error (default 60000).")
            Integer timeoutMs) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RecommendedNextStepOutput(
            @Param(required = true, description = "Recommended follow-up tool name.")
            String tool,

            @JsonProperty("policy_present")
            @Param(required = true, description = "True when a project policy file was discovered.")
            boolean policyPresent,

            @JsonProperty("policy_valid")
            @Param(description = "True when the discovered project policy is valid.")
            Boolean policyValid,

            @Param(required = true, description = "Explanation for the recommended next step.")
            String reason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ValidateOntologyOutput(
            @Param(required = true, description = "Audited scope ('active' or 'imports_closure').")
            String scope,

            @JsonProperty("total_issues")
            @Param(required = true, description = "Total count of issues across all executed checks.")
            int totalIssues,

            @Param(required = true, description = "Per-check structural and modeling-quality smell findings.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> checks,

            @Param(jsonDepth = 4, description = "Classified reasoner consistency verdict when with_reasoner=true.")
            Map<String, Object> reasoner,

            @Param(jsonDepth = 4, description = "Single OWL 2 profile conformance report when check_profile=true.")
            Map<String, Object> profile,

            @Param(jsonDepth = 4, description = "All four OWL 2 profile reports when owl_profile='all'.")
            Map<String, Object> profiles,

            @JsonProperty("conforming_profiles")
            @Param(description = "OWL 2 profiles conformed to by the full evaluated closure.")
            List<String> conformingProfiles,

            @JsonProperty("owned_conforming_profiles")
            @Param(description = "OWL 2 profiles conformed to by owned axioms only.")
            List<String> ownedConformingProfiles,

            @JsonProperty("recommended_next_step")
            @Param(required = true, description = "Suggested next validation tool based on policy state.")
            RecommendedNextStepOutput recommendedNextStep,

            @JsonProperty("batch_remediation_hint")
            @Param(jsonDepth = 4, description = "Summary hint when mechanical issues can be batch-remediated.")
            Map<String, Object> batchRemediationHint,

            @JsonProperty("policy_effects")
            @Param(maxItems = 256, description = "Policy rules that skipped, overrode, or defaulted validation checks.")
            List<ChangeSetOutputRecords.PolicyEffectOutput> policyEffects,

            @JsonProperty("reasoner_note")
            @Param(required = true, description = "Reminder distinguishing structural checks from logical consistency.")
            String reasonerNote) {
    }
}
