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
 * Shared Live + Headless MCP tool contracts for competency question management and execution
 * ({@code list_competency_questions}, {@code add_competency_question},
 * {@code remove_competency_question}, {@code run_competency_questions}).
 */
public interface CompetencyQuestionToolApi {

    @McpTool(
            tool = BuiltInTool.LIST_COMPETENCY_QUESTIONS,
            title = "List Competency Questions",
            description = "List every competency question found in the project's ROBOT-compatible "
                    + "SPARQL directory (robot-sparql-dir *.rq files). Supports filtering by tags, "
                    + "tier, type, suite, domain, and status, plus check_coverage=true for "
                    + "domain/suite coverage summaries. Reports 'conventions_found' and any "
                    + "'skipped' entries that could not be parsed (malformed input is isolated, "
                    + "never fatal).",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    ListCompetencyQuestionsOutput listCompetencyQuestions(ListCompetencyQuestionsInput input);

    @McpTool(
            tool = BuiltInTool.ADD_COMPETENCY_QUESTION,
            title = "Add Competency Question",
            description = "Add or update (by id) a competency question as a ROBOT-compatible "
                    + "SPARQL (.rq) file — a SPARQL or Manchester DL query plus an expected result "
                    + "that run_competency_questions later re-checks. Give the 'query' (SPARQL "
                    + "SELECT/ASK or Manchester OWL class expression) and, recommended, the "
                    + "natural-language 'text'. 'expected' is the pass condition: nonEmpty "
                    + "(default) | empty | 'count OP N' (OP one of >=,<=,==,>,<). Optional "
                    + "provenance metadata ('source_doc', 'stakeholder', 'related_entities') is "
                    + "preserved in header comments. Requires a saved ontology directory "
                    + "(robot-sparql-dir).",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    AddCompetencyQuestionOutput addCompetencyQuestion(AddCompetencyQuestionInput input);

    @McpTool(
            tool = BuiltInTool.REMOVE_COMPETENCY_QUESTION,
            title = "Remove Competency Question",
            description = "Remove a competency question by id. Pass 'convention' to disambiguate "
                    + "when the same id exists in more than one store; otherwise the single store "
                    + "holding it is used.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    RemoveCompetencyQuestionOutput removeCompetencyQuestion(RemoveCompetencyQuestionInput input);

    @McpTool(
            tool = BuiltInTool.RUN_COMPETENCY_QUESTIONS,
            title = "Run Competency Questions",
            description = "Re-run the competency-question suite against the active ontology and "
                    + "report, per CQ, whether it still passes — a regression check for curation "
                    + "edits. Each CQ's query runs over a shared point-in-time snapshot (asserted "
                    + "triples, plus the reasoner's inferences for CQs with include_inferred=true "
                    + "when a classified reasoner is available). Judged by its expected result "
                    + "(nonEmpty / empty / count / exactRows). Filter with 'ids' or 'convention'; "
                    + "'fail_on'=any makes the overall 'gate' fail if any CQ fails (default none "
                    + "= report only). Caveats (open-world EMPTY, truncated results/inferences) "
                    + "are surfaced, never silent.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    RunCompetencyQuestionsOutput runCompetencyQuestions(RunCompetencyQuestionsInput input);

    // ---- Inputs ----

    record ListCompetencyQuestionsInput(
            @Param(description = "Filter to CQs containing all of these tags.")
            List<String> tags,

            @Param(enumValues = {"release", "provisional"},
                    description = "Filter by gate tier: release or provisional.")
            String tier,

            @Param(description = "Filter by CQ type (e.g. Scoping, Validating).")
            String type,

            @Param(description = "Filter by suite id.")
            String suite,

            @Param(description = "Filter by domain tag.")
            String domain,

            @Param(enumValues = {"active", "draft", "retired"},
                    description = "Filter by lifecycle status.")
            String status,

            @JsonProperty("check_coverage")
            @Param(description = "Compute domain/suite/status coverage summary (default false).")
            Boolean checkCoverage) {
    }

    record AddCompetencyQuestionInput(
            @Param(description = "Stable id within the store (optional; an auto CQ-N is minted if omitted).")
            String id,

            @Param(description = "Executable SPARQL 1.1 query (SELECT or ASK) when query_lang='sparql', or a Manchester OWL class expression when query_lang='dl'. Optional when status='draft' or type='Scoping'.")
            String query,

            @Param(description = "The natural-language competency question (recommended).")
            String text,

            @Param(description = "Optional category, e.g. Scoping | Validating.")
            String type,

            @Param(enumValues = {"active", "draft", "retired"},
                    description = "Lifecycle status: active (default), draft (unbound Scoping CQ), or retired.")
            String status,

            @Param(enumValues = {"release", "provisional"},
                    description = "Gate tier: release (default) or provisional.")
            String tier,

            @JsonProperty("graph_mode")
            @Param(enumValues = {"auto", "asserted", "entailed", "both"},
                    description = "Default evaluation graph mode for this CQ: auto, asserted, entailed, or both.")
            String graphMode,

            @Param(description = "Optional suite id (from validation.competency_questions.suites).")
            String suite,

            @Param(description = "Optional domain name or subject-area tag.")
            String domain,

            @JsonProperty("query_lang")
            @Param(enumValues = {"sparql", "dl"},
                    description = "Query language: 'sparql' (default) or 'dl' (reasoner-evaluated Manchester OWL class expression).")
            String queryLang,

            @JsonProperty("include_inferred")
            @Param(description = "Also run over the reasoner's inferred triples when the suite runs (default true).")
            Boolean includeInferred,

            @Param(anyOf = {String.class, Map.class}, jsonDepth = 4,
                    description = "Pass condition: nonEmpty (default) | empty | 'count OP N' | structured exactRows object.")
            Object expected,

            @Param(description = "Optional tags.")
            List<String> tags,

            @JsonProperty("source_doc")
            @Param(description = "Optional provenance reference (e.g. specification section, ADR, or document URI/citation).")
            String sourceDoc,

            @Param(description = "Optional stakeholder, domain expert, or requesting role.")
            String stakeholder,

            @JsonProperty("related_entities")
            @Param(description = "Optional list of entity IRIs, CURIEs, or labels linked to this requirement.")
            List<String> relatedEntities,

            @Param(enumValues = {"robot-sparql-dir"},
                    description = "Storage convention: robot-sparql-dir (default and only supported store).")
            String convention) {
    }

    record RemoveCompetencyQuestionInput(
            @Param(required = true, description = "The competency question id to remove.")
            String id,

            @Param(enumValues = {"robot-sparql-dir"},
                    description = "Optional storage convention (robot-sparql-dir).")
            String convention) {
    }

    record RunCompetencyQuestionsInput(
            @Param(maxItems = 1000, description = "Only run these CQ ids (default: all).")
            List<String> ids,

            @Param(enumValues = {"robot-sparql-dir"},
                    description = "Optional storage convention filter (robot-sparql-dir).")
            String convention,

            @Param(description = "Filter to CQs containing all of these tags.")
            List<String> tags,

            @Param(enumValues = {"release", "provisional"},
                    description = "Filter by gate tier: release or provisional.")
            String tier,

            @Param(description = "Filter by CQ type (e.g. Scoping, Validating).")
            String type,

            @Param(description = "Filter by suite id.")
            String suite,

            @Param(description = "Filter by domain tag.")
            String domain,

            @Param(description = "Max rows per query (default 1000).")
            Integer limit,

            @JsonProperty("timeout_ms")
            @Param(description = "Per-query time budget in ms (default 120000).")
            Integer timeoutMs,

            @JsonProperty("fail_on")
            @Param(enumValues = {"none", "any"},
                    description = "Gate policy: none (default) | any.")
            String failOn,

            @JsonProperty("graph_mode")
            @Param(enumValues = {"auto", "asserted", "entailed", "both"},
                    description = "Evaluation graph: auto (default), asserted, entailed, or both.")
            String graphMode,

            @Param(description = "Strip private ABox IRIs, literal values, and paths from the report.")
            Boolean obfuscate) {
    }

    // ---- Outputs ----

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ListCompetencyQuestionsOutput(
            @Param(required = true, description = "Number of matching competency questions.")
            int count,

            @JsonProperty("conventions_found")
            @Param(required = true, description = "Storage conventions discovered.")
            List<String> conventionsFound,

            @JsonProperty("competency_questions")
            @Param(required = true, description = "Matching competency question records.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> competencyQuestions,

            @Param(required = true, description = "Malformed or unparseable CQ entries that were skipped.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> skipped,

            @JsonProperty("coverage_summary")
            @Param(jsonDepth = 3, description = "Entity/status coverage summary when check_coverage=true.")
            Map<String, Object> coverageSummary) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AddCompetencyQuestionOutput(
            @Param(description = "Assigned competency question id.")
            String id,

            @Param(description = "True when a new CQ file was created rather than updated.")
            Boolean created,

            @Param(required = true, description = "Storage convention where the CQ was written.")
            String convention,

            @Param(description = "Stored lifecycle status.")
            String status,

            @Param(description = "Stored gate tier.")
            String tier,

            @Param(description = "Project-relative path of the stored CQ file.")
            String path,

            @Param(jsonDepth = 4, description = "Stored competency question record.")
            Map<String, Object> added,

            @Param(description = "Target store directory or location description.")
            String target) {
    }

    record RemoveCompetencyQuestionOutput(
            @Param(required = true, description = "True when the competency question was removed.")
            boolean removed,

            @Param(required = true, description = "Removed competency question id.")
            String id,

            @Param(required = true, description = "Storage convention from which the CQ was removed.")
            String convention) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RunCompetencyQuestionsOutput(
            @Param(description = "True when ABox IRIs, literals, and paths were obfuscated.")
            Boolean obfuscated,

            @Param(required = true, description = "Per-question evaluation results.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> questions,

            @Param(required = true, description = "Total competency questions evaluated.")
            int total,

            @Param(required = true, description = "Number of passing competency questions.")
            int passed,

            @Param(required = true, description = "Number of failing competency questions.")
            int failed,

            @JsonProperty("release_failed")
            @Param(description = "Number of failing release-tier competency questions.")
            Integer releaseFailed,

            @JsonProperty("provisional_failed")
            @Param(description = "Number of failing provisional-tier competency questions.")
            Integer provisionalFailed,

            @JsonProperty("draft_count")
            @Param(description = "Number of draft competency questions excluded from pass/fail counts.")
            Integer draftCount,

            @Param(description = "Number of competency questions that encountered execution errors.")
            Integer errors,

            @JsonProperty("inference_caveats")
            @Param(description = "Number of competency questions with inference caveats.")
            Integer inferenceCaveats,

            @JsonProperty("missing_ids")
            @Param(description = "Requested CQ ids that were not found in the store.")
            List<String> missingIds,

            @JsonProperty("graph_mode")
            @Param(description = "Effective evaluation graph mode.")
            String graphMode,

            @Param(required = true, description = "Overall gate result ('pass' or 'fail').")
            String gate,

            @Param(description = "Malformed or unparseable CQ entries that were skipped.")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> skipped,

            @Param(description = "Optional informational note when no competency questions matched.")
            String note,

            @JsonProperty("policy_effects")
            @Param(maxItems = 256, description = "Policy rules that configured competency question evaluation.")
            List<ChangeSetOutputRecords.PolicyEffectOutput> policyEffects) {
    }
}
