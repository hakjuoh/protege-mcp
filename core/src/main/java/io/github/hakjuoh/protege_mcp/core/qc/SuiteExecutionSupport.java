package io.github.hakjuoh.protege_mcp.core.qc;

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
import java.util.function.Function;

import org.semanticweb.owlapi.model.MissingImportHandlingStrategy;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/** Shared isolated-overlay, parallel-execution, and verdict-rollup helpers for validation suites. */
final class SuiteExecutionSupport {

    private SuiteExecutionSupport() {
    }

    static int boundWorkers(int requested) {
        int cap = Math.min(Runtime.getRuntime().availableProcessors(), 16);
        return Math.max(1, Math.min(requested, cap));
    }

    static <T> List<Map<String, Object>> runSuites(List<T> suites, int parallel, String threadName,
            Function<T, Map<String, Object>> runner,
            Function<T, Map<String, Object>> interruptionError) {
        int workers = boundWorkers(parallel);
        if (workers == 1 || suites.size() <= 1) {
            List<Map<String, Object>> results = new ArrayList<>(suites.size());
            for (T suite : suites) {
                results.add(runner.apply(suite));
            }
            return results;
        }
        ExecutorService pool = Executors.newFixedThreadPool(workers, r -> {
            Thread t = new Thread(r, threadName);
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<Map<String, Object>>> futures = new ArrayList<>(suites.size());
            for (T suite : suites) {
                Callable<Map<String, Object>> task = () -> runner.apply(suite);
                futures.add(pool.submit(task));
            }
            List<Map<String, Object>> ordered = new ArrayList<>(suites.size());
            for (int i = 0; i < futures.size(); i++) {
                try {
                    ordered.add(futures.get(i).get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    ordered.add(interruptionError.apply(suites.get(i)));
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    Map<String, Object> err = new LinkedHashMap<>(interruptionError.apply(suites.get(i)));
                    err.put("error", cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage());
                    ordered.add(err);
                }
            }
            return ordered;
        } finally {
            pool.shutdownNow();
        }
    }

    static OWLOntology loadOverlayOntology(Set<OWLOntology> baseClosure, List<Path> overlayFiles)
            throws OWLOntologyCreationException {
        // The base closure is merged in explicitly below, so a fixture's owl:imports (scaffold_abox_fixture
        // imports the active ontology by default) must never be dereferenced over the network.
        OWLOntologyManager isolatedManager = OwlManagers.createWithoutImportResolution();
        OWLOntologyLoaderConfiguration loaderConfig = new OWLOntologyLoaderConfiguration()
                .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                .setFollowRedirects(false);
        isolatedManager.setOntologyLoaderConfiguration(loaderConfig);

        OWLOntology merged = isolatedManager.createOntology();
        for (OWLOntology base : baseClosure) {
            isolatedManager.addAxioms(merged, base.getAxioms());
        }
        for (Path overlayFile : overlayFiles) {
            OWLOntology overlayOnt = isolatedManager.loadOntologyFromOntologyDocument(overlayFile.toFile());
            isolatedManager.addAxioms(merged, overlayOnt.getAxioms());
        }
        return merged;
    }

    static Path mapCaptured(Path resolved, List<Path> policyPaths, List<Path> capturedPaths) {
        if (resolved == null || policyPaths == null || capturedPaths == null
                || policyPaths.isEmpty() || capturedPaths.isEmpty()) {
            return resolved;
        }
        Path norm = resolved.toAbsolutePath().normalize();
        int bound = Math.min(policyPaths.size(), capturedPaths.size());
        for (int i = 0; i < bound; i++) {
            if (policyPaths.get(i).toAbsolutePath().normalize().equals(norm)) {
                return capturedPaths.get(i);
            }
        }
        return resolved;
    }

    static int extractShaclViolations(QcStageExecution shaclExec) {
        if (shaclExec == null || shaclExec.details() == null) {
            return 0;
        }
        Object raw = shaclExec.details().get("violations");
        if (raw == null) {
            raw = shaclExec.details().get("violation_count");
        }
        return raw instanceof Number n ? n.intValue() : 0;
    }

    static QcStageVerdict rollupTierVerdict(int releaseFailed, int provisionalFailed,
            Map<String, Object> details) {
        if (releaseFailed > 0) {
            return QcStageVerdict.FAIL;
        }
        if (provisionalFailed > 0) {
            details.put("tier", "provisional");
            return QcStageVerdict.WARNING;
        }
        return QcStageVerdict.PASS;
    }
}
