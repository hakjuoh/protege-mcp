package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.hakjuoh.protege_mcp.contracts.Finding;

/**
 * Strict allowlist projection for privacy-preserving QC and CQ reports ({@code obfuscate=true}).
 * Strips all ABox instance IRIs, literal values, raw SPARQL/DL rows, {@code focus_iri}s, raw
 * messages, and private fixture/project paths while preserving identifiers, question text,
 * verdicts, and aggregate counts.
 */
public final class QcReportObfuscator {

    private static final List<String> ALLOWED_CQ_KEYS = List.of(
            "id", "text", "query_lang", "expected", "convention", "tier", "graph_mode",
            "status", "suite", "domain", "type", "tags", "reason",
            "pass", "count", "asserted_count", "entailed_count", "inferred_delta",
            "asserted_passed", "entailed_passed", "ms");

    private static final List<String> ALLOWED_CONFLICT_SUITE_KEYS = List.of(
            "id", "domain", "tier", "expected_failure", "graph_mode", "passed", "status",
            "verdict", "detected_by", "violation_count", "shacl_violation_count",
            "cq_counts", "finding_code", "rule_id");

    private static final List<String> ALLOWED_STAGE_SUMMARY_KEYS = List.of(
            "total", "passed", "failed", "release_failed", "provisional_failed", "draft_count",
            "violation_count", "asserted_violation_count", "entailed_violation_count",
            "errors", "caveats", "inference_caveats", "graph_mode", "tier", "domain_summary",
            "identity_digest", "cache_hit", "conforms");

    private QcReportObfuscator() {
    }

    public static ProjectQcReport obfuscateReport(ProjectQcReport report) {
        if (report == null) {
            return null;
        }
        List<ProjectQcStageReport> obfuscatedStages = new ArrayList<>(report.stages().size());
        for (ProjectQcStageReport stage : report.stages()) {
            QcStageExecution exec = stage.execution();
            Map<String, Object> safeDetails = obfuscateStageDetails(exec.details());
            String safeMessage = exec.message() == null ? null
                    : "Obfuscated stage message (" + exec.stage() + ")";
            QcStageExecution safeExec = new QcStageExecution(
                    exec.stage(), exec.verdict(), safeMessage, safeDetails);
            List<Finding> safeStageFindings = obfuscateFindings(stage.findings());
            String safeStageMsg = stage.message() == null ? null
                    : "Obfuscated stage status (" + exec.stage() + ")";
            obfuscatedStages.add(new ProjectQcStageReport(
                    safeExec, stage.scheduled(), stage.required(), stage.status(),
                    safeStageMsg, safeStageFindings));
        }
        List<Finding> safeAllFindings = obfuscateFindings(report.findings());
        return new ProjectQcReport(
                report.gate(), report.request(), obfuscatedStages, safeAllFindings,
                report.stagesRan(), report.stagesSkipped(), null, null,
                report.missingRequiredStages());
    }

    public static Map<String, Object> obfuscateProjectQcResult(Map<String, Object> raw) {
        if (raw == null) {
            return Map.of("obfuscated", true);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("obfuscated", true);
        copyIfPresent(raw, out, "gate", "stages_ran", "stages_skipped", "required_stages",
                "fail_on", "snapshot_consistent", "policy_digest", "semantic_fingerprint",
                "ran_stages", "skipped_stages", "missing_required_stages",
                "graph_mode", "cache_hit", "cache_key");

        if (raw.get("details") instanceof Map<?, ?> rawDetails) {
            Map<String, Object> safeDetails = new LinkedHashMap<>();
            copyIfPresent(rawDetails, safeDetails, "fail_on", "missing_required_stages");
            if (!safeDetails.isEmpty()) {
                out.put("details", safeDetails);
            }
        }
        if (raw.get("import_lock_verification") instanceof Map<?, ?> rawLock) {
            Map<String, Object> safeLock = new LinkedHashMap<>();
            copyIfPresent(rawLock, safeLock, "verified", "skipped", "mode", "mismatch_count");
            if (!safeLock.isEmpty()) {
                out.put("import_lock_verification", safeLock);
            }
        }
        if (raw.get("rule_validation") instanceof Map<?, ?> rawRules) {
            Map<String, Object> safeRules = new LinkedHashMap<>();
            copyIfPresent(rawRules, safeRules, "executed_rules", "parsed_every_atom",
                    "compatible", "coverage_complete", "total_rules", "reasoner_required");
            if (!safeRules.isEmpty()) {
                out.put("rule_validation", safeRules);
            }
        }
        if (raw.get("errors") instanceof List<?> rawErrors) {
            List<Object> safeErrors = new ArrayList<>(rawErrors.size());
            for (Object item : rawErrors) {
                if (item instanceof Map<?, ?> err) {
                    Map<String, Object> safeErr = new LinkedHashMap<>();
                    copyIfPresent(err, safeErr, "code", "stage", "severity");
                    safeErr.put("message", "Obfuscated error (" + err.get("code") + ")");
                    safeErrors.add(safeErr);
                } else if (item != null) {
                    safeErrors.add("Obfuscated error");
                }
            }
            out.put("errors", safeErrors);
        }

        if (raw.get("stages") instanceof List<?> stages) {
            List<Map<String, Object>> safeStages = new ArrayList<>(stages.size());
            for (Object item : stages) {
                if (!(item instanceof Map<?, ?> stage)) {
                    continue;
                }
                Map<String, Object> safeStage = new LinkedHashMap<>();
                copyIfPresent(stage, safeStage, "stage", "required", "status", "verdict");
                if (stage.get("details") instanceof Map<?, ?> details) {
                    safeStage.put("details", obfuscateStageDetails(castMap(details)));
                }
                safeStages.add(safeStage);
            }
            out.put("stages", safeStages);
        }

        if (raw.get("findings") instanceof List<?> rawFindings) {
            List<Map<String, Object>> safeFindings = new ArrayList<>(rawFindings.size());
            for (Object item : rawFindings) {
                if (!(item instanceof Map<?, ?> f)) {
                    continue;
                }
                Map<String, Object> safe = new LinkedHashMap<>();
                copyIfPresent(f, safe, "id", "source", "severity", "rule_id");
                safe.put("message", "Obfuscated finding (" + f.get("id") + ")");
                safeFindings.add(safe);
            }
            out.put("findings", safeFindings);
        }
        return out;
    }

    public static Map<String, Object> obfuscateCompetencyQuestionsResult(Map<String, Object> raw) {
        if (raw == null) {
            return Map.of("obfuscated", true);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("obfuscated", true);
        copyIfPresent(raw, out, "total", "passed", "failed", "release_failed",
                "provisional_failed", "graph_mode", "gate");
        if (raw.get("missing_ids") instanceof List<?> missing && !missing.isEmpty()) {
            out.put("missing_id_count", missing.size());
        }
        if (raw.get("questions") instanceof List<?> questions) {
            List<Map<String, Object>> safeQuestions = new ArrayList<>(questions.size());
            for (Object item : questions) {
                if (!(item instanceof Map<?, ?> q)) {
                    continue;
                }
                Map<String, Object> safe = new LinkedHashMap<>();
                for (String key : ALLOWED_CQ_KEYS) {
                    if (q.containsKey(key) && q.get(key) != null) {
                        safe.put(key, q.get(key));
                    }
                }
                if (q.get("error") != null) {
                    safe.put("error", "Obfuscated execution error");
                }
                safeQuestions.add(safe);
            }
            out.put("questions", safeQuestions);
        }
        return out;
    }

    private static List<Finding> obfuscateFindings(List<Finding> findings) {
        if (findings == null || findings.isEmpty()) {
            return List.of();
        }
        List<Finding> out = new ArrayList<>(findings.size());
        for (Finding f : findings) {
            out.add(new Finding(
                    f.id(),
                    f.source(),
                    f.severity(),
                    "Obfuscated finding (" + f.id() + ")",
                    null,
                    null,
                    null,
                    f.ruleId(),
                    null,
                    Map.of()));
        }
        return List.copyOf(out);
    }

    private static Map<String, Object> obfuscateStageDetails(Map<String, Object> details) {
        if (details == null || details.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : ALLOWED_STAGE_SUMMARY_KEYS) {
            if (details.containsKey(key) && details.get(key) != null) {
                out.put(key, details.get(key));
            }
        }
        if (details.get("suites") instanceof List<?> suites) {
            List<Map<String, Object>> safeSuites = new ArrayList<>(suites.size());
            for (Object item : suites) {
                if (!(item instanceof Map<?, ?> suite)) {
                    continue;
                }
                Map<String, Object> safe = new LinkedHashMap<>();
                for (String key : ALLOWED_CONFLICT_SUITE_KEYS) {
                    if (suite.containsKey(key) && suite.get(key) != null) {
                        safe.put(key, suite.get(key));
                    }
                }
                safeSuites.add(safe);
            }
            out.put("suites", safeSuites);
        }
        if (details.get("questions") instanceof List<?> questions) {
            List<Map<String, Object>> safeQuestions = new ArrayList<>(questions.size());
            for (Object item : questions) {
                if (!(item instanceof Map<?, ?> q)) {
                    continue;
                }
                Map<String, Object> safe = new LinkedHashMap<>();
                for (String key : ALLOWED_CQ_KEYS) {
                    if (q.containsKey(key) && q.get(key) != null) {
                        safe.put(key, q.get(key));
                    }
                }
                if (q.get("error") != null) {
                    safe.put("error", "Obfuscated execution error");
                }
                safeQuestions.add(safe);
            }
            out.put("questions", safeQuestions);
        }
        return out;
    }

    private static void copyIfPresent(Map<?, ?> src, Map<String, Object> dst, String... keys) {
        for (String key : keys) {
            if (src.containsKey(key) && src.get(key) != null) {
                dst.put(key, src.get(key));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> raw) {
        return (Map<String, Object>) raw;
    }
}
