package io.github.hakjuoh.protege_mcp.core.qc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionService.Question;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Executes positive ({@code validation.test_suites}) ABox-overlay harness suites over isolated
 * private ontology managers, combining reasoner consistency, SHACL validation, and CQs.
 */
public final class TestSuiteService {

    private TestSuiteService() {
    }

    public record SuiteSpec(
            String id,
            String domain,
            String description,
            List<String> relativeDataPaths,
            List<Path> resolvedDataPaths,
            List<Path> shaclPaths,
            String cqConvention,
            String relativeCqPath,
            Path resolvedCqPath,
            String tier,
            GraphMode graphMode,
            boolean privateData) {
    }

    public static int boundWorkers(int requested) {
        return SuiteExecutionSupport.boundWorkers(requested);
    }

    public static List<SuiteSpec> resolveSuites(ProjectPolicy policy,
            Map<String, List<Path>> capturedAssets) {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            return List.of();
        }
        Object rawValidation = policy.effective().get("validation");
        if (!(rawValidation instanceof Map<?, ?> validation)) {
            return List.of();
        }
        Object rawTestSuites = validation.get("test_suites");
        if (!(rawTestSuites instanceof Map<?, ?> testSuites)
                || !(testSuites.get("suites") instanceof List<?> rawSuites)) {
            return List.of();
        }

        List<Path> policyData = policy.assets().getOrDefault("test_suite_data", List.of());
        List<Path> capturedData = capturedAssets == null
                ? List.of() : capturedAssets.getOrDefault("test_suite_data", List.of());
        List<Path> policyShacl = policy.assets().getOrDefault("test_suite_shacl", List.of());
        List<Path> capturedShacl = capturedAssets == null
                ? List.of() : capturedAssets.getOrDefault("test_suite_shacl", List.of());
        List<Path> policyCqs = policy.assets().getOrDefault("test_suite_cqs", List.of());
        List<Path> capturedCqs = capturedAssets == null
                ? List.of() : capturedAssets.getOrDefault("test_suite_cqs", List.of());

        List<Path> defaultShacl = capturedAssets != null
                ? capturedAssets.getOrDefault("shacl", List.of())
                : policy.assets().getOrDefault("shacl", List.of());

        Path root = policy.projectRoot().toAbsolutePath().normalize();
        List<SuiteSpec> specs = new ArrayList<>();
        for (Object item : rawSuites) {
            if (!(item instanceof Map<?, ?> m)) {
                continue;
            }
            String id = str(m.get("id"));
            String domain = str(m.get("domain"));
            if (domain == null || domain.isBlank()) {
                domain = "default";
            }
            String desc = str(m.get("description"));
            List<String> relData = new ArrayList<>();
            List<Path> resData = new ArrayList<>();
            if (m.get("data_paths") instanceof List<?> rawData) {
                for (Object dp : rawData) {
                    if (dp instanceof String s && !s.isBlank()) {
                        relData.add(s);
                        resData.add(SuiteExecutionSupport.mapCaptured(
                                root.resolve(s).normalize(), policyData, capturedData));
                    }
                }
            }
            List<Path> shacl = new ArrayList<>();
            if (m.get("shacl_paths") instanceof List<?> rawShacl && !rawShacl.isEmpty()) {
                for (Object sp : rawShacl) {
                    if (sp instanceof String s && !s.isBlank()) {
                        shacl.add(SuiteExecutionSupport.mapCaptured(
                                root.resolve(s).normalize(), policyShacl, capturedShacl));
                    }
                }
            } else {
                shacl.addAll(defaultShacl);
            }
            String cqConv = str(m.get("cq_convention"));
            String relCqPath = str(m.get("cq_path"));
            Path resCqPath = relCqPath == null ? null
                    : SuiteExecutionSupport.mapCaptured(
                            root.resolve(relCqPath).normalize(), policyCqs, capturedCqs);
            String tier = "provisional".equalsIgnoreCase(str(m.get("tier")))
                    ? "provisional" : "release";
            GraphMode gm = GraphMode.parse(str(m.get("graph_mode")), GraphMode.AUTO);
            boolean privateData = m.get("private_data") == null
                    || Boolean.TRUE.equals(m.get("private_data"));

            specs.add(new SuiteSpec(
                    id, domain, desc, List.copyOf(relData), List.copyOf(resData),
                    List.copyOf(shacl), cqConv, relCqPath, resCqPath, tier, gm, privateData));
        }
        return List.copyOf(specs);
    }

    public static QcStageExecution evaluate(ProjectPolicy policy, Set<OWLOntology> baseClosure,
            OWLReasonerFactory reasonerFactory, Map<String, List<Path>> capturedAssets,
            GraphMode requestedGraphMode, long timeoutMs, int limit, int parallel) {
        return evaluate(policy, baseClosure, reasonerFactory, capturedAssets, requestedGraphMode,
                timeoutMs, limit, parallel, null);
    }

    /** As above, restricted to the suite with {@code onlySuiteId} (null runs every suite). */
    public static QcStageExecution evaluate(ProjectPolicy policy, Set<OWLOntology> baseClosure,
            OWLReasonerFactory reasonerFactory, Map<String, List<Path>> capturedAssets,
            GraphMode requestedGraphMode, long timeoutMs, int limit, int parallel,
            String onlySuiteId) {
        List<SuiteSpec> suites = resolveSuites(policy, capturedAssets);
        if (onlySuiteId != null) {
            suites = suites.stream().filter(suite -> onlySuiteId.equals(suite.id())).toList();
        }
        if (suites.isEmpty()) {
            return QcStageExecution.skipped("test_suites",
                    "no validation.test_suites configured.");
        }
        if (baseClosure == null || baseClosure.isEmpty()) {
            return QcStageExecution.error("test_suites",
                    "base ontology closure is empty for test_suites.",
                    Map.of("error_code", "empty_base_closure"));
        }
        return evaluateWithAxioms(policy, SuiteExecutionSupport.snapshotAxioms(baseClosure),
                reasonerFactory, capturedAssets, requestedGraphMode, timeoutMs, limit, parallel,
                onlySuiteId);
    }

    /** Thread-safe overload operating over a pre-snapshotted immutable base axiom collection. */
    public static QcStageExecution evaluateWithAxioms(ProjectPolicy policy,
            java.util.Collection<org.semanticweb.owlapi.model.OWLAxiom> baseAxioms,
            OWLReasonerFactory reasonerFactory, Map<String, List<Path>> capturedAssets,
            GraphMode requestedGraphMode, long timeoutMs, int limit, int parallel,
            String onlySuiteId) {
        List<SuiteSpec> suites = resolveSuites(policy, capturedAssets);
        if (onlySuiteId != null) {
            suites = suites.stream().filter(suite -> onlySuiteId.equals(suite.id())).toList();
        }
        if (suites.isEmpty()) {
            return QcStageExecution.skipped("test_suites",
                    "no validation.test_suites configured.");
        }
        if (baseAxioms == null) {
            return QcStageExecution.error("test_suites",
                    "base ontology closure is empty for test_suites.",
                    Map.of("error_code", "empty_base_closure"));
        }

        List<Map<String, Object>> suiteResults = SuiteExecutionSupport.runSuites(
                suites, parallel, "protege-mcp-test-suite-worker",
                suite -> runOne(suite, baseAxioms, reasonerFactory, requestedGraphMode, timeoutMs, limit),
                suite -> errorResult(suite, "Interrupted while running test suite"));

        int passed = 0;
        int failed = 0;
        int releaseFailed = 0;
        int provisionalFailed = 0;
        Map<String, Map<String, Integer>> domainSummary = new LinkedHashMap<>();

        for (int i = 0; i < suites.size(); i++) {
            SuiteSpec suite = suites.get(i);
            Map<String, Object> result = suiteResults.get(i);
            Map<String, Integer> dom = domainSummary.computeIfAbsent(suite.domain(), k -> {
                Map<String, Integer> m = new LinkedHashMap<>();
                m.put("total", 0);
                m.put("passed", 0);
                m.put("failed", 0);
                m.put("provisional_warned", 0);
                m.put("errored", 0);
                return m;
            });
            dom.put("total", dom.get("total") + 1);

            if ("error".equals(result.get("status"))) {
                dom.put("errored", dom.get("errored") + 1);
                String errMsg = "Test suite '" + suite.id() + "' failed to execute: "
                        + result.get("error");
                return QcStageExecution.error("test_suites", errMsg,
                        Map.of("error", errMsg, "rule_id", "test_suite.execution_error"));
            }
            if (Boolean.TRUE.equals(result.get("passed"))) {
                passed++;
                dom.put("passed", dom.get("passed") + 1);
            } else {
                failed++;
                if ("provisional".equals(suite.tier())) {
                    provisionalFailed++;
                    dom.put("provisional_warned", dom.get("provisional_warned") + 1);
                } else {
                    releaseFailed++;
                    dom.put("failed", dom.get("failed") + 1);
                }
            }
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("total", suites.size());
        details.put("passed", passed);
        details.put("failed", failed);
        details.put("release_failed", releaseFailed);
        details.put("provisional_failed", provisionalFailed);
        details.put("domain_summary", domainSummary);
        details.put("suites", suiteResults);

        QcStageVerdict verdict = SuiteExecutionSupport.rollupTierVerdict(
                releaseFailed, provisionalFailed, details);
        return new QcStageExecution("test_suites", verdict, null, details);
    }

    private static Map<String, Object> runOne(SuiteSpec suite,
            java.util.Collection<org.semanticweb.owlapi.model.OWLAxiom> baseAxioms,
            OWLReasonerFactory reasonerFactory, GraphMode requestedGraphMode,
            long timeoutMs, int limit) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", suite.id());
        out.put("domain", suite.domain());
        if (suite.description() != null) {
            out.put("description", suite.description());
        }
        out.put("data_paths", suite.relativeDataPaths());
        out.put("tier", suite.tier());
        GraphMode effectiveGraphMode = suite.graphMode() != GraphMode.AUTO
                ? suite.graphMode()
                : (requestedGraphMode == null ? GraphMode.AUTO : requestedGraphMode);
        out.put("graph_mode", effectiveGraphMode.id());
        out.put("private_data", suite.privateData());

        if (suite.resolvedDataPaths().isEmpty()) {
            return errorResult(suite, "No data_paths configured for test suite '" + suite.id() + "'.");
        }
        for (int i = 0; i < suite.resolvedDataPaths().size(); i++) {
            Path p = suite.resolvedDataPaths().get(i);
            if (p == null || !Files.isRegularFile(p)) {
                return errorResult(suite, "Test suite data file does not exist: "
                        + suite.relativeDataPaths().get(i));
            }
        }

        OWLOntology merged;
        try {
            merged = SuiteExecutionSupport.loadOverlayOntologyFromAxioms(baseAxioms, suite.resolvedDataPaths());
        } catch (OWLOntologyCreationException e) {
            return errorResult(suite, "Failed to load test suite fixture: " + e.getMessage());
        }

        List<Question> questions = List.of();
        if (suite.cqConvention() != null && !suite.cqConvention().isBlank()) {
            try {
                questions = ValidationAssetLoader.loadQuestionsForSuite(
                        suite.cqConvention(), suite.resolvedCqPath(), merged);
            } catch (RuntimeException e) {
                return errorResult(suite, "Failed to load test suite CQs: " + e.getMessage());
            }
        }

        boolean needEntailment = effectiveGraphMode == GraphMode.ENTAILED
                || effectiveGraphMode == GraphMode.BOTH
                || (effectiveGraphMode == GraphMode.AUTO
                        && questions.stream().anyMatch(Question::needsInferences));

        try {
            QuerySnapshot queries = QuerySnapshot.capture(merged, Set.of(merged), Map.of());
            boolean consistent = true;
            if (reasonerFactory != null) {
                HeadlessQcStageService.ReasoningOutcome outcome = HeadlessQcStageService.reason(
                        merged, reasonerFactory, null, timeoutMs, limit, queries, needEntailment);
                if (outcome.execution().verdict() == QcStageVerdict.ERROR) {
                    return errorResult(suite, outcome.execution().message());
                }
                if (outcome.querySnapshot() != null) {
                    queries = outcome.querySnapshot();
                }
                Object rawConsistent = outcome.execution().details() == null ? null
                        : outcome.execution().details().get("consistent");
                consistent = !Boolean.FALSE.equals(rawConsistent);
            } else if (needEntailment) {
                return errorResult(suite,
                        "Reasoner factory is required for entailed test suite '" + suite.id() + "'.");
            }

            if (!consistent) {
                out.put("status", "failed");
                out.put("passed", false);
                out.put("verdict", "fail");
                out.put("rule_id", "test_suite.inconsistent");
                out.put("shacl_violation_count", 0);
                out.put("cq_counts", Map.of("total", questions.size(), "passed", 0, "failed", 0));
                return out;
            }

            int shaclViolations = evaluateSuiteShacl(
                    suite, queries, effectiveGraphMode, limit, timeoutMs);
            out.put("shacl_violation_count", shaclViolations);

            Map<String, Integer> cqCounts = evaluateSuiteCqs(
                    suite, queries, questions, effectiveGraphMode, limit, timeoutMs);
            int cqFailed = cqCounts.get("failed");
            out.put("cq_counts", cqCounts);

            boolean passed = consistent && shaclViolations == 0 && cqFailed == 0;
            out.put("status", passed ? "passed" : "failed");
            out.put("passed", passed);
            out.put("verdict", passed ? "pass" : "fail");
            if (!passed) {
                out.put("rule_id", shaclViolations > 0
                        ? "test_suite.shacl_violation" : "test_suite.cq_failed");
            }
            return out;
        } catch (SuiteStageException e) {
            return errorResult(suite, e.getMessage());
        } catch (RuntimeException e) {
            return errorResult(suite, e.getMessage());
        }
    }

    private static int evaluateSuiteShacl(SuiteSpec suite, QuerySnapshot queries,
            GraphMode effectiveGraphMode, int limit, long timeoutMs) throws SuiteStageException {
        if (suite.shaclPaths() == null || suite.shaclPaths().isEmpty()) {
            return 0;
        }
        byte[] dataTurtle = (effectiveGraphMode == GraphMode.ENTAILED && queries.inferredAvailable())
                ? queries.inferredTurtle() : queries.assertedTurtle();
        ShaclValidationService.Result shacl = ShaclValidationService.evaluatePolicy(
                dataTurtle, suite.shaclPaths(), limit, timeoutMs);
        if (shacl.execution().verdict() == QcStageVerdict.ERROR) {
            throw new SuiteStageException(shacl.execution().message());
        }
        int violations = SuiteExecutionSupport.extractShaclViolations(shacl.execution());
        if (effectiveGraphMode == GraphMode.BOTH && queries.inferredAvailable()) {
            ShaclValidationService.Result entailedShacl = ShaclValidationService.evaluatePolicy(
                    queries.inferredTurtle(), suite.shaclPaths(), limit, timeoutMs);
            if (entailedShacl.execution().verdict() == QcStageVerdict.ERROR) {
                throw new SuiteStageException(entailedShacl.execution().message());
            }
            violations += SuiteExecutionSupport.extractShaclViolations(entailedShacl.execution());
        }
        return violations;
    }

    private static Map<String, Integer> evaluateSuiteCqs(SuiteSpec suite, QuerySnapshot queries,
            List<Question> questions, GraphMode effectiveGraphMode, int limit, long timeoutMs)
            throws SuiteStageException {
        int cqTotal = questions.size();
        int cqPassed = cqTotal;
        int cqFailed = 0;
        if (!questions.isEmpty()) {
            QcStageExecution cqExec = CompetencyQuestionService.evaluate(
                    queries, questions, limit, timeoutMs,
                    effectiveGraphMode, suite.tier()).execution();
            if (cqExec.verdict() == QcStageVerdict.ERROR) {
                throw new SuiteStageException(cqExec.message());
            }
            if (cqExec.details() != null) {
                cqTotal = num(cqExec.details().get("total"), cqTotal);
                cqPassed = num(cqExec.details().get("passed"), 0);
                cqFailed = num(cqExec.details().get("failed"), 0);
            }
        }
        return Map.of("total", cqTotal, "passed", cqPassed, "failed", cqFailed);
    }

    private static final class SuiteStageException extends Exception {
        private static final long serialVersionUID = 1L;

        SuiteStageException(String message) {
            super(message);
        }
    }

    private static Map<String, Object> errorResult(SuiteSpec suite, String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", suite.id());
        out.put("domain", suite.domain());
        out.put("tier", suite.tier());
        out.put("status", "error");
        out.put("passed", false);
        out.put("verdict", "error");
        out.put("rule_id", "test_suite.execution_error");
        out.put("error", message == null ? "execution error" : message);
        return out;
    }

    private static int num(Object val, int fallback) {
        return val instanceof Number n ? n.intValue() : fallback;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
