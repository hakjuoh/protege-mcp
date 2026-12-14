package io.github.hakjuoh.protege_mcp.core.qc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.MissingImportHandlingStrategy;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;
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
        int cap = Math.min(Runtime.getRuntime().availableProcessors(), 16);
        return Math.max(1, Math.min(requested, cap));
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
                        resData.add(mapCaptured(root.resolve(s).normalize(), policyData, capturedData));
                    }
                }
            }
            List<Path> shacl = new ArrayList<>();
            if (m.get("shacl_paths") instanceof List<?> rawShacl && !rawShacl.isEmpty()) {
                for (Object sp : rawShacl) {
                    if (sp instanceof String s && !s.isBlank()) {
                        shacl.add(mapCaptured(root.resolve(s).normalize(), policyShacl, capturedShacl));
                    }
                }
            } else {
                shacl.addAll(defaultShacl);
            }
            String cqConv = str(m.get("cq_convention"));
            String relCqPath = str(m.get("cq_path"));
            Path resCqPath = relCqPath == null ? null
                    : mapCaptured(root.resolve(relCqPath).normalize(), policyCqs, capturedCqs);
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
        List<SuiteSpec> suites = resolveSuites(policy, capturedAssets);
        if (suites.isEmpty()) {
            return QcStageExecution.skipped("test_suites",
                    "no validation.test_suites configured.");
        }
        if (baseClosure == null || baseClosure.isEmpty()) {
            return QcStageExecution.error("test_suites",
                    "base ontology closure is empty for test_suites.",
                    Map.of("error_code", "empty_base_closure"));
        }

        int workers = boundWorkers(parallel);
        List<Map<String, Object>> suiteResults;
        if (workers == 1 || suites.size() <= 1) {
            suiteResults = new ArrayList<>(suites.size());
            for (SuiteSpec suite : suites) {
                suiteResults.add(runOne(suite, baseClosure, reasonerFactory,
                        requestedGraphMode, timeoutMs, limit));
            }
        } else {
            suiteResults = runParallel(suites, baseClosure, reasonerFactory,
                    requestedGraphMode, timeoutMs, limit, workers);
        }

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

        QcStageVerdict verdict;
        if (releaseFailed > 0) {
            verdict = QcStageVerdict.FAIL;
        } else if (provisionalFailed > 0) {
            verdict = QcStageVerdict.WARNING;
            details.put("tier", "provisional");
        } else {
            verdict = QcStageVerdict.PASS;
        }
        return new QcStageExecution("test_suites", verdict, null, details);
    }

    private static List<Map<String, Object>> runParallel(List<SuiteSpec> suites,
            Set<OWLOntology> baseClosure, OWLReasonerFactory reasonerFactory,
            GraphMode requestedGraphMode, long timeoutMs, int limit, int workers) {
        ExecutorService pool = Executors.newFixedThreadPool(workers, r -> {
            Thread t = new Thread(r, "protege-mcp-test-suite-worker");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<Map<String, Object>>> futures = new ArrayList<>(suites.size());
            for (SuiteSpec suite : suites) {
                Callable<Map<String, Object>> task = () -> runOne(
                        suite, baseClosure, reasonerFactory, requestedGraphMode, timeoutMs, limit);
                futures.add(pool.submit(task));
            }
            List<Map<String, Object>> ordered = new ArrayList<>(suites.size());
            for (int i = 0; i < futures.size(); i++) {
                try {
                    ordered.add(futures.get(i).get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    ordered.add(errorResult(suites.get(i), "Interrupted while running test suite"));
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    ordered.add(errorResult(suites.get(i), cause.getMessage()));
                }
            }
            return ordered;
        } finally {
            pool.shutdownNow();
        }
    }

    private static Map<String, Object> runOne(SuiteSpec suite, Set<OWLOntology> baseClosure,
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

        OWLOntologyManager isolatedManager = OWLManager.createOWLOntologyManager();
        OWLOntologyLoaderConfiguration loaderConfig = new OWLOntologyLoaderConfiguration()
                .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT);
        isolatedManager.setOntologyLoaderConfiguration(loaderConfig);

        OWLOntology merged;
        try {
            merged = isolatedManager.createOntology();
            for (OWLOntology base : baseClosure) {
                isolatedManager.addAxioms(merged, base.getAxioms());
            }
            for (Path dataFile : suite.resolvedDataPaths()) {
                OWLOntology dataOnt = isolatedManager.loadOntologyFromOntologyDocument(dataFile.toFile());
                isolatedManager.addAxioms(merged, dataOnt.getAxioms());
            }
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
                        && questions.stream().anyMatch(Question::includeInferred));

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

            int shaclViolations = 0;
            if (suite.shaclPaths() != null && !suite.shaclPaths().isEmpty()) {
                byte[] dataTurtle = (effectiveGraphMode == GraphMode.ENTAILED && queries.inferredAvailable())
                        ? queries.inferredTurtle() : queries.assertedTurtle();
                ShaclValidationService.Result shacl = ShaclValidationService.evaluatePolicy(
                        dataTurtle, suite.shaclPaths(), limit, timeoutMs);
                if (shacl.execution().verdict() == QcStageVerdict.ERROR) {
                    return errorResult(suite, shacl.execution().message());
                }
                shaclViolations = num(shacl.execution().details() == null ? null
                        : shacl.execution().details().get("violations"), 0);
                if (effectiveGraphMode == GraphMode.BOTH && queries.inferredAvailable()) {
                    ShaclValidationService.Result entailedShacl = ShaclValidationService.evaluatePolicy(
                            queries.inferredTurtle(), suite.shaclPaths(), limit, timeoutMs);
                    if (entailedShacl.execution().verdict() == QcStageVerdict.ERROR) {
                        return errorResult(suite, entailedShacl.execution().message());
                    }
                    shaclViolations += num(entailedShacl.execution().details() == null ? null
                            : entailedShacl.execution().details().get("violations"), 0);
                }
            }
            out.put("shacl_violation_count", shaclViolations);

            int cqTotal = questions.size();
            int cqPassed = cqTotal;
            int cqFailed = 0;
            if (!questions.isEmpty()) {
                QcStageExecution cqExec = CompetencyQuestionService.evaluate(
                        queries, questions, limit, timeoutMs,
                        effectiveGraphMode, suite.tier()).execution();
                if (cqExec.verdict() == QcStageVerdict.ERROR) {
                    return errorResult(suite, cqExec.message());
                }
                if (cqExec.details() != null) {
                    cqTotal = num(cqExec.details().get("total"), cqTotal);
                    cqPassed = num(cqExec.details().get("passed"), 0);
                    cqFailed = num(cqExec.details().get("failed"), 0);
                }
            }
            out.put("cq_counts", Map.of("total", cqTotal, "passed", cqPassed, "failed", cqFailed));

            boolean passed = consistent && shaclViolations == 0 && cqFailed == 0;
            out.put("status", passed ? "passed" : "failed");
            out.put("passed", passed);
            out.put("verdict", passed ? "pass" : "fail");
            if (!passed) {
                out.put("rule_id", shaclViolations > 0
                        ? "test_suite.shacl_violation" : "test_suite.cq_failed");
            }
            return out;
        } catch (RuntimeException e) {
            return errorResult(suite, e.getMessage());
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

    private static Path mapCaptured(Path resolved, List<Path> policyPaths, List<Path> capturedPaths) {
        if (policyPaths == null || capturedPaths == null
                || policyPaths.size() != capturedPaths.size()) {
            return resolved;
        }
        Path norm = resolved.toAbsolutePath().normalize();
        for (int i = 0; i < policyPaths.size(); i++) {
            if (policyPaths.get(i).toAbsolutePath().normalize().equals(norm)) {
                return capturedPaths.get(i);
            }
        }
        return resolved;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
