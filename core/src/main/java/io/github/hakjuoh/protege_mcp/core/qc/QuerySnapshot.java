package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceFingerprints;

/**
 * One immutable asserted/inferred RDF query snapshot shared by headless QC stages.
 *
 * <p>Interactive callers must capture the active ontology and its closure inside one model-manager
 * read/compute operation. That preserves a coherent point in time and keeps the potentially expensive
 * ontology copy outside repeated query execution.
 */
public final class QuerySnapshot {

    @FunctionalInterface
    public interface DlQueryRunner {
        Map<String, Object> execute(String query, int limit, long timeoutMs);
    }

    private final RdfQueryService.Snapshot asserted;
    private final RdfQueryService.Snapshot inferred;
    private final String inferredError;
    private final String sourceClosureFingerprint;
    private final DlQueryRunner dlRunner;
    private final String dlError;

    private QuerySnapshot(RdfQueryService.Snapshot asserted,
            RdfQueryService.Snapshot inferred, String inferredError,
            String sourceClosureFingerprint, DlQueryRunner dlRunner, String dlError) {
        this.asserted = java.util.Objects.requireNonNull(asserted, "asserted");
        this.inferred = inferred;
        this.inferredError = inferredError;
        this.sourceClosureFingerprint = java.util.Objects.requireNonNull(
                sourceClosureFingerprint, "sourceClosureFingerprint");
        this.dlRunner = dlRunner;
        this.dlError = dlError;
    }

    public static QuerySnapshot capture(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> prefixes) {
        if (active == null || closure == null || !closure.contains(active)) {
            throw new IllegalArgumentException("closure must contain the active ontology");
        }
        return new QuerySnapshot(RdfQueryService.snapshot(active.getOntologyID(), closure,
                prefixes, null, false), null, null, WorkspaceFingerprints.closure(closure),
                null, null);
    }

    public QuerySnapshot withInferences(OWLReasoner reasoner) {
        RdfQueryService.Snapshot materialized = RdfQueryService.snapshot(
                asserted.ontology().getOntologyID(), Set.of(asserted.ontology()),
                asserted.prefixes(), reasoner, true);
        Map<String, byte[]> combinedNamed = new java.util.LinkedHashMap<>(asserted.namedGraphTurtles());
        byte[] inferredGraph = materialized.namedGraphTurtles().get(RdfQueryService.INFERRED_GRAPH_IRI);
        if (inferredGraph != null) {
            combinedNamed.put(RdfQueryService.INFERRED_GRAPH_IRI, inferredGraph);
        }
        RdfQueryService.Snapshot enriched = new RdfQueryService.Snapshot(
                materialized.ontology(), materialized.prefixes(), materialized.note(),
                materialized.prebuiltTurtle(), combinedNamed);
        return new QuerySnapshot(asserted, enriched, null, sourceClosureFingerprint,
                dlRunner, dlError);
    }

    public QuerySnapshot withPrebuiltInferences(byte[] turtle, String note) {
        RdfQueryService.Snapshot materialized = RdfQueryService.Snapshot.fromPrebuiltTurtle(
                turtle, asserted.prefixes(), note, asserted.namedGraphTurtles());
        return new QuerySnapshot(asserted, materialized, null, sourceClosureFingerprint,
                dlRunner, dlError);
    }

    public QuerySnapshot withInferenceError(String error) {
        return new QuerySnapshot(asserted, null, error, sourceClosureFingerprint,
                dlRunner, dlError);
    }

    public QuerySnapshot withDlRunner(DlQueryRunner runner) {
        return new QuerySnapshot(asserted, inferred, inferredError, sourceClosureFingerprint,
                java.util.Objects.requireNonNull(runner, "runner"), null);
    }

    public QuerySnapshot withDlReasonerFactory(OWLReasonerFactory factory, String reasonerName) {
        if (factory == null || !HeadlessDlQueryService.isCompatibleFactory(factory, reasonerName)) {
            return withDlError("No compatible OWL DL reasoner is selected"
                    + (reasonerName == null || reasonerName.isBlank()
                            ? "." : " (selected: '" + reasonerName + "').")
                    + " Select a compatible DL reasoner (e.g. HermiT) and classify first.");
        }
        return withDlRunner((query, limit, timeoutMs) -> HeadlessDlQueryService.executeWithFactory(
                asserted.ontology(), asserted.prefixes(), factory, query, limit, timeoutMs));
    }

    public QuerySnapshot withDlError(String error) {
        return new QuerySnapshot(asserted, inferred, inferredError, sourceClosureFingerprint,
                null, error);
    }

    /**
     * Pre-serialise asserted (and any inferred) Turtle bytes upfront so concurrent read stages
     * (invariants, CQs, SHACL) read immutable byte arrays without touching OWLAPI concurrently.
     */
    public QuerySnapshot withMaterializedTurtle() {
        RdfQueryService.Snapshot matAsserted = asserted.prebuiltTurtle() != null
                ? asserted
                : new RdfQueryService.Snapshot(asserted.ontology(), asserted.prefixes(),
                        asserted.note(), asserted.turtleBytes(), asserted.namedGraphTurtles());
        RdfQueryService.Snapshot matInferred = inferred == null || inferred.prebuiltTurtle() != null
                ? inferred
                : new RdfQueryService.Snapshot(inferred.ontology(), inferred.prefixes(),
                        inferred.note(), inferred.turtleBytes(), inferred.namedGraphTurtles());
        if (matAsserted == asserted && matInferred == inferred) {
            return this;
        }
        return new QuerySnapshot(matAsserted, matInferred, inferredError, sourceClosureFingerprint,
                dlRunner, dlError);
    }

    boolean capturedFrom(OWLOntology root) {
        return root != null && sourceClosureFingerprint.equals(
                WorkspaceFingerprints.closure(root.getImportsClosure()));
    }

    public OWLOntology assertedOntology() {
        return asserted.ontology();
    }

    public Map<String, String> prefixes() {
        return asserted.prefixes();
    }

    public byte[] assertedTurtle() {
        return asserted.turtleBytes();
    }

    public byte[] inferredTurtle() {
        return inferred == null ? null : inferred.turtleBytes();
    }

    public Map<String, byte[]> namedGraphTurtles(boolean includeInferred) {
        RdfQueryService.Snapshot snapshot = includeInferred && inferred != null
                ? inferred : asserted;
        return snapshot.namedGraphTurtles();
    }

    public boolean inferredAvailable() {
        return inferred != null;
    }

    public String inferredError() {
        return inferredError;
    }

    public String inferredNote() {
        return inferred == null ? null : inferred.note();
    }

    public boolean dlAvailable() {
        return dlRunner != null;
    }

    public String dlError() {
        return dlError;
    }

    public Map<String, Object> executeDl(String query, int limit, long timeoutMs) {
        if (dlRunner == null) {
            throw new IllegalStateException(dlError != null && !dlError.isBlank()
                    ? dlError
                    : "No compatible OWL DL reasoner is selected or classified to execute query_lang='dl'.");
        }
        return dlRunner.execute(query, limit, timeoutMs);
    }

    public Map<String, Object> execute(String query, boolean includeInferred,
            int limit, long timeoutMs) {
        RdfQueryService.Snapshot snapshot = includeInferred && inferred != null
                ? inferred : asserted;
        return RdfQueryService.executeDataset(snapshot.turtleBytes(), snapshot.namedGraphTurtles(),
                snapshot.prefixes(), query, limit, timeoutMs);
    }
}
