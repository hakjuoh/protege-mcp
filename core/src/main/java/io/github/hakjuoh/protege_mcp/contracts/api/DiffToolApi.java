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
 * Shared Live + Headless MCP tool contract for asserted, inferred, and combined semantic diffs
 * ({@code semantic_diff}).
 */
public interface DiffToolApi {

    @McpTool(
            tool = BuiltInTool.SEMANTIC_DIFF,
            title = "Semantic Diff",
            description = "Classify a semantic diff: mode=asserted (default) reports "
                    + "ontology/import/ontology-annotation changes, added and removed entities by "
                    + "type, unique exact-label rename candidates (never automatic rewrites), "
                    + "per-entity annotation/lifecycle/replacement deltas, asserted axioms grouped "
                    + "by type and affected IRI, and a conservative compatibility classification. "
                    + "mode=inferred|both adds the inferred-diff-v1 entailment set computed by one "
                    + "explicitly recorded reasoner over both flattened sides, plus optional "
                    + "policy-driven module_ownership and stage_deltas when policy_path is given.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    SemanticDiffOutput semanticDiff(SemanticDiffInput input);

    record SemanticDiffInput(
            @Param(description = "Loaded ontology IRI/version (default active).")
            String left,

            @Param(description = "Loaded ontology IRI/version to compare.")
            String right,

            @JsonProperty("right_document")
            @Param(description = "Local/IRI document to load privately instead of right.")
            String rightDocument,

            @JsonProperty("include_imports")
            @Param(description = "Include each side's loaded imports closure (default false).")
            Boolean includeImports,

            @Param(enumValues = {"asserted", "inferred", "both"},
                    description = "asserted (default), inferred, or both.")
            String mode,

            @Param(description = "Reasoner name or id used to classify both sides in mode=inferred|both (e.g. HermiT, ELK, Structural).")
            String reasoner,

            @JsonProperty("timeout_ms")
            @Param(description = "Total mode=inferred|both budget in ms covering reasoner interaction and policy stage-delta evaluation (default 120000).")
            Integer timeoutMs,

            @JsonProperty("policy_path")
            @Param(description = "Project policy file driving module_ownership and stage_deltas in mode=inferred|both.")
            String policyPath,

            @Param(description = "Maximum samples per category (default 50).")
            Integer limit,

            @Param(enumValues = {"deny", "allow"},
                    description = "Optional request-level network control for loading 'right_document' (always deny in stdio).")
            String network) {
    }

    // ---- Outputs ----

    record DiffAxiomRowOutput(
            @Param(required = true, description = "Rendered OWL axiom text.")
            String axiom,

            @JsonProperty("affected_iris")
            @Param(required = true, description = "Entity IRIs referenced in this axiom.")
            List<String> affectedIris) {
    }

    record DiffAxiomDeltaOutput(
            @Param(required = true, description = "Total axioms in this delta side.")
            int count,

            @JsonProperty("counts_by_axiom_type")
            @Param(required = true, description = "Exact untruncated axiom counts grouped by OWLAPI axiom type name.")
            Map<String, Integer> countsByAxiomType,

            @Param(required = true, description = "Axiom rows grouped by OWLAPI axiom type.")
            Map<String, List<DiffAxiomRowOutput>> groups,

            @Param(required = true, description = "True when sample rows were truncated by limit.")
            boolean truncated) {
    }

    record AssertedAxiomsDiffOutput(
            @Param(required = true, description = "Axioms present only on the right side.")
            DiffAxiomDeltaOutput added,

            @Param(required = true, description = "Axioms present only on the left side.")
            DiffAxiomDeltaOutput removed) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InferredDiffOutput(
            @JsonProperty("entailment_set")
            @Param(required = true, description = "Inferred entailment grammar version identifier.")
            String entailmentSet,

            @JsonProperty("excluded_categories")
            @Param(description = "Entailment categories excluded by the entailment grammar.")
            List<String> excludedCategories,

            @Param(jsonDepth = 3, description = "Consistency delta across left and right sides.")
            Map<String, Object> consistency,

            @JsonProperty("categories_suppressed")
            @Param(description = "True when downstream categories were suppressed due to inconsistency.")
            Boolean categoriesSuppressed,

            @JsonProperty("errored_categories")
            @Param(description = "Inferred categories that failed closed with an error.")
            List<String> erroredCategories,

            @Param(jsonDepth = 4, description = "Class satisfiability deltas.")
            Map<String, Object> satisfiability,

            @Param(jsonDepth = 4, description = "Named-class subsumption closure deltas.")
            Map<String, Object> subsumption,

            @Param(jsonDepth = 4, description = "Named-class equivalence closure deltas.")
            Map<String, Object> equivalence,

            @Param(jsonDepth = 4, description = "Named individual inferred type deltas.")
            Map<String, Object> types,

            @Param(jsonDepth = 4, description = "Candidate-bounded disjointness deltas.")
            Map<String, Object> disjointness,

            @Param(description = "Top-level inferred diff error when classification could not proceed.")
            String error) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SemanticDiffOutput(
            @Param(required = true, description = "Diff mode evaluated (asserted, inferred, or both).")
            String mode,

            @JsonProperty("include_imports")
            @Param(required = true, description = "Whether each side's imports closure was included.")
            boolean includeImports,

            @JsonProperty("right_document_unresolved_imports")
            @Param(nullable = true, description = "Unresolved import IRIs when comparing against right_document, or null.")
            List<String> rightDocumentUnresolvedImports,

            @JsonProperty("ontology_id")
            @Param(jsonDepth = 4, description = "Ontology IRI and version IRI delta.")
            Map<String, Object> ontologyId,

            @Param(jsonDepth = 4, description = "owl:imports declaration delta.")
            Map<String, Object> imports,

            @JsonProperty("ontology_annotations")
            @Param(jsonDepth = 4, description = "Ontology header annotation delta.")
            Map<String, Object> ontologyAnnotations,

            @Param(jsonDepth = 4, description = "Added and removed entities grouped by OWL entity type.")
            Map<String, Object> entities,

            @JsonProperty("rename_candidates")
            @Param(description = "Unique exact-label rename candidates requiring human review.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> renameCandidates,

            @JsonProperty("annotation_changes")
            @Param(description = "Per-entity annotation, lifecycle, and replacement deltas.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> annotationChanges,

            @JsonProperty("asserted_axioms")
            @Param(description = "Asserted added and removed axioms grouped by type.")
            AssertedAxiomsDiffOutput assertedAxioms,

            @Param(description = "True when left and right sides are axiom-for-axiom identical.")
            Boolean identical,

            @Param(description = "Inferred entailment deltas when mode=inferred or both.")
            InferredDiffOutput inferred,

            @Param(jsonDepth = 3, description = "Reasoner metadata used to compute inferred deltas.")
            Map<String, Object> reasoner,

            @JsonProperty("module_ownership")
            @Param(jsonDepth = 4, description = "Policy-driven module ownership delta in mode=inferred|both.")
            Map<String, Object> moduleOwnership,

            @JsonProperty("stage_deltas")
            @Param(jsonDepth = 4, description = "Policy-driven QC stage deltas in mode=inferred|both.")
            Map<String, Object> stageDeltas,

            @Param(required = true, jsonDepth = 4, description = "Conservative compatibility classification across all evaluated evidence.")
            Map<String, Object> compatibility) {
    }
}
