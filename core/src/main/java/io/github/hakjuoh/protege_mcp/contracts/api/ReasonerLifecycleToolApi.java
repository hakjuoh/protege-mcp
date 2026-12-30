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
 * Shared Live + Headless MCP tool contracts for reasoner discovery, selection, and lifecycle
 * ({@code list_reasoners}, {@code set_reasoner}, {@code run_reasoner}).
 */
public interface ReasonerLifecycleToolApi {

    @McpTool(
            tool = BuiltInTool.LIST_REASONERS,
            title = "List Reasoners",
            description = "List every reasoner factory installed in Prot\u00e9g\u00e9 (or bundled in "
                    + "headless mode), mark the one currently selected, include structured "
                    + "per-reasoner OWL/SWRL capability summaries, and report the live reasoner "
                    + "status (status, classified, in_progress, precomputed_inferences). Factories "
                    + "with the same display name remain separate so their ids can disambiguate "
                    + "set_reasoner; then call run_reasoner to classify.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    ListReasonersOutput listReasoners(ListReasonersInput input);

    @McpTool(
            tool = BuiltInTool.SET_REASONER,
            title = "Set Reasoner",
            description = "Select the reasoner Prot\u00e9g\u00e9 (or the headless session) will use, "
                    + "by id or name (see list_reasoners). A version-less name (e.g. 'HermiT') "
                    + "resolves against the installed reasoners and is used only when it matches "
                    + "exactly ONE — zero or several matches fail, with ambiguous candidates "
                    + "listed as name [factory id]; a full display name or factory id must match "
                    + "exactly. This does not classify — call run_reasoner afterwards.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    SetReasonerOutput setReasoner(SetReasonerInput input);

    @McpTool(
            tool = BuiltInTool.RUN_REASONER,
            title = "Run Reasoner",
            description = "Start/synchronize or stop the active OWL reasoner. Default action='start' "
                    + "classifies (optionally selecting specific inference_types and persisting "
                    + "them with save_preferences=true) and waits for completion, reporting "
                    + "status, unsatisfiable-class count, and SWRL warnings. Pass action='stop' "
                    + "to dispose the active reasoner and clear inferred state without changing "
                    + "the selected factory.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    RunReasonerOutput runReasoner(RunReasonerInput input);

    // ---- Inputs ----

    record ListReasonersInput() {
    }

    record SetReasonerInput(
            @Param(required = true,
                    description = "Reasoner id or name (see list_reasoners). A version-less name must resolve to exactly one installed reasoner; a full display name pins an exact version.")
            String reasoner) {
    }

    record RunReasonerInput(
            @Param(enumValues = {"start", "sync", "stop"},
                    description = "Reasoner lifecycle action: 'start' (default, classify/synchronize), 'sync' (alias for start), or 'stop' (dispose active reasoner and clear inferred state).")
            String action,

            @JsonProperty("inference_types")
            @Param(minItems = 1,
                    description = "Optional subset of OWLAPI precomputed inference types to compute (defaults to all).")
            @Items(enumValues = {
                    "class_hierarchy",
                    "object_property_hierarchy",
                    "data_property_hierarchy",
                    "class_assertions",
                    "object_property_assertions",
                    "data_property_assertions",
                    "same_individual",
                    "different_individuals",
                    "disjoint_classes"})
            List<String> inferenceTypes,

            @JsonProperty("save_preferences")
            @Param(description = "When true with inference_types, persist the selected precomputed inference types for subsequent runs (default false).")
            Boolean savePreferences,

            @JsonProperty("timeout_ms")
            @Param(description = "Max wait in ms (default 60000).")
            Integer timeoutMs) {
    }

    // ---- Outputs ----

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ReasonerEntryOutput(
            @Param(required = true, description = "Reasoner display name.")
            String name,

            @Param(required = true, description = "Reasoner factory identifier.")
            String id,

            @Param(required = true, description = "True when this factory is currently selected.")
            boolean current,

            @Param(jsonDepth = 4, description = "Structured OWL/SWRL capability summary for this reasoner.")
            Map<String, Object> capabilities) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ListReasonersOutput(
            @Param(required = true, description = "Number of installed/bundled reasoner factories.")
            int count,

            @Param(required = true, description = "Installed/bundled reasoner factory descriptors.")
            List<ReasonerEntryOutput> reasoners,

            @JsonProperty("current_id")
            @Param(nullable = true, description = "Currently selected reasoner factory id, or null.")
            String currentId,

            @Param(description = "Current reasoner lifecycle status string.")
            String status,

            @Param(description = "True when classification results are currently available.")
            Boolean classified,

            @JsonProperty("in_progress")
            @Param(description = "True when classification is currently running.")
            Boolean inProgress,

            @JsonProperty("precomputed_inferences")
            @Param(description = "Configured precomputed inference type wire names.")
            List<String> precomputedInferences) {
    }

    record SelectedReasonerOutput(
            @Param(required = true, description = "Selected reasoner display name.")
            String name,

            @Param(required = true, description = "Selected reasoner factory id.")
            String id) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SetReasonerOutput(
            @Param(description = "Selected reasoner name and factory id.")
            SelectedReasonerOutput selected,

            @JsonProperty("previous_id")
            @Param(nullable = true, description = "Previously selected reasoner factory id, or null.")
            String previousId,

            @JsonProperty("previous_name")
            @Param(nullable = true, description = "Previously selected reasoner display name, or null.")
            String previousName,

            @JsonProperty("current_id")
            @Param(description = "Newly selected reasoner factory id.")
            String currentId,

            @JsonProperty("current_name")
            @Param(description = "Newly selected reasoner display name.")
            String currentName,

            @Param(description = "Reasoner status after selection.")
            String status,

            @Param(required = true, description = "Confirmation message.")
            String message) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RunReasonerOutput(
            @Param(description = "True when classification started.")
            Boolean started,

            @Param(description = "True when classification completed within the timeout.")
            Boolean completed,

            @Param(description = "True when action='stop' stopped the reasoner.")
            Boolean stopped,

            @JsonProperty("classification_failed")
            @Param(description = "True when classification aborted with an error.")
            Boolean classificationFailed,

            @JsonProperty("in_progress")
            @Param(description = "True when classification was already running.")
            Boolean inProgress,

            @Param(nullable = true, description = "Active reasoner display name, or null.")
            String reasoner,

            @Param(required = true, description = "Reasoner status after execution.")
            String status,

            @JsonProperty("inference_types")
            @Param(description = "Precomputed inference types requested or computed.")
            List<String> inferenceTypes,

            @JsonProperty("preferences_saved")
            @Param(description = "True when inference_types preferences were persisted.")
            Boolean preferencesSaved,

            @Param(description = "True when the ontology is logically inconsistent.")
            Boolean inconsistent,

            @JsonProperty("unsatisfiable_count")
            @Param(description = "Number of unsatisfiable named classes (excluding owl:Nothing).")
            Integer unsatisfiableCount,

            @Param(required = true, description = "Human-readable lifecycle outcome summary.")
            String message,

            @Param(description = "Optional advisory warning (e.g. SWRL rules ignored by selected reasoner).")
            String warning) {
    }
}
