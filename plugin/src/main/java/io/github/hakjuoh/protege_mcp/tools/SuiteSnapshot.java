package io.github.hakjuoh.protege_mcp.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.qc.HeadlessDlQueryService;
import io.github.hakjuoh.protege_mcp.core.qc.QuerySnapshot;

/** Source-compatible plugin adapter for the shared asserted/inferred query snapshot. */
final class SuiteSnapshot {

    private final QuerySnapshot shared;

    private SuiteSnapshot(QuerySnapshot shared) {
        this.shared = shared;
    }

    static SuiteSnapshot capture(OWLModelManager modelManager, boolean needInferred) {
        return capture(modelManager, needInferred, List.of(), 1000);
    }

    static SuiteSnapshot capture(OWLModelManager modelManager, boolean needInferred,
            List<CompetencyQuestion> dlQuestions, int limit) {
        return capture(modelManager, Map.of(), needInferred, dlQuestions, limit);
    }

    static SuiteSnapshot capture(OWLModelManager modelManager, Map<String, String> extraPrefixes,
            boolean needInferred, List<CompetencyQuestion> dlQuestions, int limit) {
        OWLOntology active = modelManager.getActiveOntology();
        Map<String, String> prefixes = new LinkedHashMap<>(SparqlTools.prefixMap(modelManager, active));
        if (extraPrefixes != null) {
            extraPrefixes.forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null && !v.isBlank()) {
                    prefixes.put(k.endsWith(":") ? k : k + ":", v);
                }
            });
        }
        SuiteSnapshot snapshot = captureIsolated(active, active.getImportsClosure(), prefixes);
        boolean needDl = dlQuestions != null && !dlQuestions.isEmpty();
        if (needInferred) {
            try {
                snapshot = snapshot.withInferences(SparqlTools.requireReasoner(modelManager));
            } catch (RuntimeException error) {
                snapshot = snapshot.withInferenceError(error.getMessage() == null
                        ? error.getClass().getSimpleName() : error.getMessage());
            }
        }
        if (needDl) {
            try {
                OWLReasoner reasoner = SparqlTools.requireReasoner(modelManager);
                if (!HeadlessDlQueryService.isCompatibleReasoner(reasoner)) {
                    snapshot = snapshot.withDlError("Selected reasoner '"
                            + reasoner.getReasonerName() + "' is not a compatible DL reasoner "
                            + "for query_lang='dl' competency questions; select a DL reasoner "
                            + "(e.g. HermiT) and run_reasoner first.");
                } else if (!reasoner.isConsistent()) {
                    snapshot = snapshot.withDlError("Ontology is inconsistent; query_lang='dl' "
                            + "competency questions cannot execute soundly.");
                } else {
                    String swrl = ReasonerTools.swrlIgnoredWarning(active.getImportsClosure(),
                            reasoner.getReasonerName(), reasoner.getClass().getName());
                    if (swrl != null) {
                        snapshot = snapshot.withDlError(swrl);
                    } else {
                        Map<String, Object> precomputed = new LinkedHashMap<>();
                        Map<String, String> errors = new LinkedHashMap<>();
                        for (CompetencyQuestion cq : dlQuestions) {
                            if (precomputed.containsKey(cq.query) || errors.containsKey(cq.query)) {
                                continue;
                            }
                            try {
                                precomputed.put(cq.query, HeadlessDlQueryService.execute(
                                        active, active.getImportsClosure(),
                                        snapshot.shared().prefixes(), reasoner, cq.query, limit));
                            } catch (RuntimeException e) {
                                errors.put(cq.query, e.getMessage() == null
                                        ? e.getClass().getSimpleName() : e.getMessage());
                            }
                        }
                        snapshot = snapshot.withDlRunner((query, reqLimit, timeoutMs) -> {
                            String err = errors.get(query);
                            if (err != null) {
                                throw new IllegalArgumentException(err);
                            }
                            @SuppressWarnings("unchecked")
                            Map<String, Object> hit = (Map<String, Object>) precomputed.get(query);
                            if (hit == null) {
                                throw new IllegalStateException(
                                        "No DL result was captured for query '" + query + "'.");
                            }
                            return hit;
                        });
                    }
                }
            } catch (RuntimeException error) {
                snapshot = snapshot.withDlError(error.getMessage() == null
                        ? error.getClass().getSimpleName() : error.getMessage());
            }
        }
        return snapshot;
    }

    static SuiteSnapshot captureIsolated(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> prefixes) {
        try {
            return new SuiteSnapshot(QuerySnapshot.capture(active, closure, prefixes));
        } catch (io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    SuiteSnapshot withInferences(OWLReasoner reasoner) {
        try {
            return new SuiteSnapshot(shared.withInferences(reasoner));
        } catch (io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    SuiteSnapshot withPrebuiltInferences(byte[] turtle, String note) {
        return new SuiteSnapshot(shared.withPrebuiltInferences(turtle, note));
    }

    SuiteSnapshot withInferenceError(String error) {
        return new SuiteSnapshot(shared.withInferenceError(error));
    }

    SuiteSnapshot withDlRunner(QuerySnapshot.DlQueryRunner runner) {
        return new SuiteSnapshot(shared.withDlRunner(runner));
    }

    SuiteSnapshot withDlReasonerFactory(OWLReasonerFactory factory, String reasonerName) {
        return new SuiteSnapshot(shared.withDlReasonerFactory(factory, reasonerName));
    }

    SuiteSnapshot withDlError(String error) {
        return new SuiteSnapshot(shared.withDlError(error));
    }

    SuiteSnapshot withMaterializedTurtle() {
        return new SuiteSnapshot(shared.withMaterializedTurtle());
    }

    OWLOntology assertedOntology() {
        return shared.assertedOntology();
    }

    byte[] assertedTurtle() {
        try {
            return shared.assertedTurtle();
        } catch (io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    byte[] inferredTurtle() {
        return shared.inferredTurtle();
    }

    boolean inferredAvailable() {
        return shared.inferredAvailable();
    }

    String inferredError() {
        return shared.inferredError();
    }

    String inferredNote() {
        return shared.inferredNote();
    }

    Map<String, Object> execute(String query, boolean includeInferred, int limit, long timeoutMs) {
        try {
            return shared.execute(query, includeInferred, limit, timeoutMs);
        } catch (io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    QuerySnapshot shared() {
        return shared;
    }
}
