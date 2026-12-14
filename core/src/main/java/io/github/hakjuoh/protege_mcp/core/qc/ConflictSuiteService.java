package io.github.hakjuoh.protege_mcp.core.qc;

import java.io.IOException;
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
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Executes negative ({@code conflict_suites}) integrity tests over isolated private ontology
 * managers. A conflict suite passes only when the configured reasoner or SHACL validator rejects
 * the invalid fixture.
 */
public final class ConflictSuiteService {

    private ConflictSuiteService() {
    }

    public record SuiteSpec(
            String id,
            String description,
            String relativePath,
            Path resolvedPath,
            String tier,
            String expectedFailure,
            List<Path> shaclPaths,
            boolean privateData) {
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
        Object rawConflict = validation.get("conflict_suites");
        if (!(rawConflict instanceof Map<?, ?> conflict)
                || !(conflict.get("suites") instanceof List<?> rawSuites)) {
            return List.of();
        }

        List<Path> policySuites = policy.assets().getOrDefault("conflict_suites", List.of());
        List<Path> capturedSuites = capturedAssets == null
                ? List.of() : capturedAssets.getOrDefault("conflict_suites", List.of());
        List<Path> policyShacl = policy.assets().getOrDefault("conflict_shacl", List.of());
        List<Path> capturedShacl = capturedAssets == null
                ? List.of() : capturedAssets.getOrDefault("conflict_shacl", List.of());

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
            String desc = str(m.get("description"));
            String relPath = str(m.get("path"));
            String tier = "provisional".equalsIgnoreCase(str(m.get("tier")))
                    ? "provisional" : "release";
            String expectedFailure = str(m.get("expected_failure"));
            boolean privateData = m.get("private_data") == null
                    || Boolean.TRUE.equals(m.get("private_data"));
            Path resolved = mapCaptured(root.resolve(relPath).normalize(), policySuites, capturedSuites);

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
            specs.add(new SuiteSpec(id, desc, relPath, resolved, tier, expectedFailure,
                    List.copyOf(shacl), privateData));
        }
        return List.copyOf(specs);
    }

    public static QcStageExecution evaluate(ProjectPolicy policy, Set<OWLOntology> baseClosure,
            OWLReasonerFactory reasonerFactory, Map<String, List<Path>> capturedAssets,
            long timeoutMs, int limit) {
        return evaluate(policy, baseClosure, reasonerFactory, capturedAssets, timeoutMs, limit, 1);
    }

    public static QcStageExecution evaluate(ProjectPolicy policy, Set<OWLOntology> baseClosure,
            OWLReasonerFactory reasonerFactory, Map<String, List<Path>> capturedAssets,
            long timeoutMs, int limit, int parallel) {
        List<SuiteSpec> suites = resolveSuites(policy, capturedAssets);
        if (suites.isEmpty()) {
            return QcStageExecution.skipped("conflict_suites",
                    "no validation.conflict_suites configured.");
        }
        if (baseClosure == null || baseClosure.isEmpty()) {
            return QcStageExecution.error("conflict_suites",
                    "base ontology closure is empty for conflict_suites.",
                    Map.of("error_code", "empty_base_closure"));
        }

        int workers = TestSuiteService.boundWorkers(parallel);
        List<Map<String, Object>> suiteResults;
        if (workers == 1 || suites.size() <= 1) {
            suiteResults = new ArrayList<>(suites.size());
            for (SuiteSpec suite : suites) {
                suiteResults.add(runOne(suite, baseClosure, reasonerFactory, timeoutMs, limit));
            }
        } else {
            suiteResults = runParallel(suites, baseClosure, reasonerFactory, timeoutMs, limit, workers);
        }

        int passed = 0;
        int failed = 0;
        int releaseFailed = 0;
        int provisionalFailed = 0;

        for (int i = 0; i < suites.size(); i++) {
            SuiteSpec suite = suites.get(i);
            Map<String, Object> result = suiteResults.get(i);
            if ("error".equals(result.get("status"))) {
                String errMsg = "Conflict suite '" + suite.id() + "' failed to execute: "
                        + result.get("error");
                return QcStageExecution.error("conflict_suites", errMsg,
                        Map.of("error", errMsg));
            }
            if (Boolean.TRUE.equals(result.get("passed"))) {
                passed++;
            } else {
                failed++;
                if ("provisional".equals(suite.tier())) {
                    provisionalFailed++;
                } else {
                    releaseFailed++;
                }
            }
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("total", suites.size());
        details.put("passed", passed);
        details.put("failed", failed);
        details.put("release_failed", releaseFailed);
        details.put("provisional_failed", provisionalFailed);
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
        return new QcStageExecution("conflict_suites", verdict, null, details);
    }

    private static List<Map<String, Object>> runParallel(List<SuiteSpec> suites,
            Set<OWLOntology> baseClosure, OWLReasonerFactory reasonerFactory,
            long timeoutMs, int limit, int workers) {
        ExecutorService pool = Executors.newFixedThreadPool(workers, r -> {
            Thread t = new Thread(r, "protege-mcp-conflict-suite-worker");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<Map<String, Object>>> futures = new ArrayList<>(suites.size());
            for (SuiteSpec suite : suites) {
                Callable<Map<String, Object>> task = () -> runOne(
                        suite, baseClosure, reasonerFactory, timeoutMs, limit);
                futures.add(pool.submit(task));
            }
            List<Map<String, Object>> ordered = new ArrayList<>(suites.size());
            for (int i = 0; i < futures.size(); i++) {
                try {
                    ordered.add(futures.get(i).get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("id", suites.get(i).id());
                    err.put("status", "error");
                    err.put("passed", false);
                    err.put("error", "Interrupted while running conflict suite");
                    ordered.add(err);
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("id", suites.get(i).id());
                    err.put("status", "error");
                    err.put("passed", false);
                    err.put("error", cause.getMessage());
                    ordered.add(err);
                }
            }
            return ordered;
        } finally {
            pool.shutdownNow();
        }
    }

    private static Map<String, Object> runOne(SuiteSpec suite, Set<OWLOntology> baseClosure,
            OWLReasonerFactory reasonerFactory, long timeoutMs, int limit) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", suite.id());
        if (suite.description() != null) {
            out.put("description", suite.description());
        }
        out.put("path", suite.relativePath());
        out.put("tier", suite.tier());
        out.put("expected_failure", suite.expectedFailure());
        out.put("private_data", suite.privateData());

        if (suite.resolvedPath() == null || !Files.isRegularFile(suite.resolvedPath())) {
            out.put("status", "error");
            out.put("passed", false);
            out.put("error", "Conflict suite fixture does not exist: " + suite.relativePath());
            return out;
        }

        boolean checkReasoner = "inconsistent".equals(suite.expectedFailure())
                || "either".equals(suite.expectedFailure());
        boolean checkShacl = "shacl_violation".equals(suite.expectedFailure())
                || "either".equals(suite.expectedFailure());

        if (checkReasoner && reasonerFactory == null) {
            out.put("status", "error");
            out.put("passed", false);
            out.put("error", "Reasoner factory is required for conflict suite '" + suite.id() + "'.");
            return out;
        }
        if (checkShacl && (suite.shaclPaths() == null || suite.shaclPaths().isEmpty())) {
            out.put("status", "error");
            out.put("passed", false);
            out.put("error", "SHACL shapes are required for conflict suite '" + suite.id() + "'.");
            return out;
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
            OWLOntology conflictOnt = isolatedManager.loadOntologyFromOntologyDocument(
                    suite.resolvedPath().toFile());
            isolatedManager.addAxioms(merged, conflictOnt.getAxioms());
        } catch (OWLOntologyCreationException e) {
            out.put("status", "error");
            out.put("passed", false);
            out.put("error", "Failed to load conflict fixture: " + e.getMessage());
            return out;
        }

        boolean inconsistent = false;
        if (checkReasoner) {
            OWLReasoner reasoner = reasonerFactory.createReasoner(merged,
                    new SimpleConfiguration(Math.max(1L, timeoutMs)));
            try {
                inconsistent = !reasoner.isConsistent();
            } finally {
                try {
                    reasoner.dispose();
                } catch (RuntimeException ignored) {
                }
            }
        }

        int violationCount = 0;
        boolean shaclViolated = false;
        if (checkShacl) {
            try {
                byte[] mergedTurtle = RdfQueryService.toTurtleBytes(merged);
                ShaclValidationService.Result shacl = ShaclValidationService.evaluatePolicy(
                        mergedTurtle, suite.shaclPaths(), limit, timeoutMs);
                if (shacl.execution().verdict() == QcStageVerdict.ERROR) {
                    out.put("status", "error");
                    out.put("passed", false);
                    out.put("error", shacl.execution().message());
                    return out;
                }
                Object rawCount = shacl.execution().details() == null ? null
                        : shacl.execution().details().get("violation_count");
                violationCount = rawCount instanceof Number n ? n.intValue() : 0;
                shaclViolated = shacl.execution().verdict() != QcStageVerdict.PASS
                        || violationCount > 0;
            } catch (RuntimeException e) {
                out.put("status", "error");
                out.put("passed", false);
                out.put("error", e.getMessage());
                return out;
            }
        }

        boolean detected = switch (suite.expectedFailure()) {
            case "inconsistent" -> inconsistent;
            case "shacl_violation" -> shaclViolated;
            case "either" -> inconsistent || shaclViolated;
            default -> false;
        };

        String detectedBy = (inconsistent && shaclViolated) ? "both"
                : inconsistent ? "reasoner_inconsistency"
                : shaclViolated ? "shacl_violation"
                : "none";

        out.put("passed", detected);
        out.put("status", detected ? "pass"
                : ("provisional".equals(suite.tier()) ? "warn" : "fail"));
        out.put("detected_by", detectedBy);
        out.put("violation_count", violationCount);
        if (!detected) {
            out.put("finding_code", "conflict_suite.bad_data_accepted");
        }
        return out;
    }

    private static Path mapCaptured(Path resolved, List<Path> policyList, List<Path> capturedList) {
        if (resolved == null || policyList.isEmpty() || capturedList.isEmpty()) {
            return resolved;
        }
        for (int i = 0; i < Math.min(policyList.size(), capturedList.size()); i++) {
            if (policyList.get(i).toAbsolutePath().normalize().equals(resolved)) {
                return capturedList.get(i);
            }
        }
        return resolved;
    }

    private static String str(Object value) {
        return value instanceof String s && !s.isBlank() ? s.trim() : null;
    }
}
