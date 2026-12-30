package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

import io.github.hakjuoh.protege_mcp.contracts.api.SparqlQueryToolApi;
import io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService;

/**
 * SPARQL querying over the active ontology, using an embedded Apache Jena ARQ engine.
 *
 * <p>The active ontology's imports closure is snapshotted into a private, throwaway OWL ontology on
 * the EDT (so Protégé's live model is never mutated and is not held for the whole query), optionally
 * with the active reasoner's inferences materialised into it, then serialised to RDF and loaded into
 * an in-memory Jena model that ARQ queries off the EDT. Read query forms only (SELECT/ASK/CONSTRUCT/
 * DESCRIBE); SPARQL UPDATE is rejected by the parser since edits go through the write tools, and the
 * SERVICE clause is rejected so a query can never reach the network.
 *
 * <p>{@link #execute} pins the thread-context classloader to this class's loader for the duration of
 * the query. This is not required for Jena 4.10.0's own init/query (its ServiceLoader uses the
 * defining class's loader, and query-time RIOT/ARQ make no TCCL calls) — RIOT/ARQ init is kept intact
 * by the hand-merged {@code META-INF/services/org.apache.jena.sys.JenaSubsystemLifecycle} resource
 * loaded via this bundle's classloader — but the pin is cheap defence-in-depth that mirrors how the
 * MCP server itself is built ({@code McpServerController.start}) and covers any future TCCL-first
 * ServiceLoader path (e.g. JSON-LD / jakarta.json).
 */
public final class SparqlTools implements SparqlQueryToolApi {

    private final ToolContext ctx;

    SparqlTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    private static final String XSD_STRING = "http://www.w3.org/2001/XMLSchema#string";

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new SparqlTools(ctx));
    }

    @Override
    public SparqlQueryOutput sparqlQuery(SparqlQueryInput input) {
        return Tools.unwrap(query(ctx, Tools.toArgMap(input)), SparqlQueryOutput.class);
    }

    /**
     * Run the {@code sparql_query} tool over the active ontology's cached RDF snapshot. Extracted from the
     * handler lambda so the whole cache-aware path (miss build, hit reuse, prefix-staleness revalidation)
     * is driven end-to-end in a headless test. Reads only {@link ToolContext#access()} /
     * {@link ToolContext#sparqlCache()} — never the controller — so it runs without a live server.
     */
    private static final int MAX_BATCH_QUERIES = 64;

    static Map<String, Object> queryResult(ToolContext ctx, Map<String, Object> a) {
        boolean hasQuery = a.containsKey("query") && a.get("query") != null;
        boolean hasQueries = a.containsKey("queries") && a.get("queries") != null;
        if (hasQuery && hasQueries) {
            throw new ToolArgException("Pass either 'query' or 'queries', not both.");
        }
        if (!hasQuery && !hasQueries) {
            throw new ToolArgException("Missing required argument: pass 'query' or 'queries'.");
        }
        String singleQuery = hasQuery ? Tools.reqString(a, "query") : null;
        List<String> batchQueries = hasQueries ? Tools.stringList(a, "queries") : List.of();
        if (hasQueries && (batchQueries.isEmpty() || batchQueries.size() > MAX_BATCH_QUERIES)) {
            throw new ToolArgException("'queries' must contain between 1 and "
                    + MAX_BATCH_QUERIES + " non-blank SPARQL queries.");
        }
        boolean inferred = Tools.optBool(a, "include_inferred", false);
        int limit = Tools.optPositiveInt(a, "limit", 1000);
        int timeout = Tools.optPositiveInt(a, "timeout_ms", 120_000);
        final io.github.hakjuoh.protege_mcp.contracts.Deadline deadline =
                io.github.hakjuoh.protege_mcp.contracts.Deadline.afterMillis(timeout);
        SparqlSnapshotCache cache = ctx.sparqlCache();
        // Fast path: reuse the cached Turtle snapshot when the model is unchanged (its stamp still equals
        // the live version). A GUI-side prefix edit (Active ontology ▸ Prefixes) mutates the document
        // format directly and fires NO listener, so on a hit re-read the live prefix map — a cheap EDT
        // read, far cheaper than the closure copy + serialisation a rebuild does — and drop the entry if
        // the prefixes changed, so a query using a just-added/redefined prefix is never served the stale
        // map. (An MCP set_prefix already invalidates the cache directly; this covers the GUI path.)
        SparqlSnapshotCache.Entry entry = cache.get(inferred);
        if (entry != null) {
            final SparqlSnapshotCache.Entry hit = entry;
            long remaining = remainingBudgetMs(deadline);
            boolean prefixesChanged = ctx.access().compute(
                    mm -> !prefixMap(mm, mm.getActiveOntology()).equals(hit.prefixes), remaining);
            if (prefixesChanged) {
                cache.invalidate();
                entry = null;
            }
        }
        if (entry == null) {
            long remaining = remainingBudgetMs(deadline);
            // Miss: build + stamp the snapshot inside ONE EDT task, so no change can interleave between
            // reading the version and taking the snapshot (listeners fire on the EDT). Re-check the cache
            // on entry so queued retries reuse a snapshot built by an earlier call.
            entry = ctx.access().compute(mm -> {
                cache.installIfNeeded(mm);
                SparqlSnapshotCache.Entry already = cache.get(inferred);
                if (already != null && prefixMap(mm, mm.getActiveOntology()).equals(already.prefixes)) {
                    return already;
                }
                long v = cache.version();
                Snapshot snap = snapshot(mm, inferred);
                byte[] turtle = toTurtleBytes(snap.ontology());
                return cache.store(inferred, v, turtle, snap.namedGraphs(), snap.prefixes(), snap.note());
            }, remaining);
        }
        long evalTimeout = remainingBudgetMs(deadline);
        if (hasQueries) {
            List<Map<String, Object>> results = executeDatasetBatch(
                    entry.turtle, entry.namedGraphs, entry.prefixes, batchQueries, limit, evalTimeout);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("query_count", results.size());
            out.put("results", results);
            if (entry.note != null) {
                out.put("note", entry.note);
            }
            return out;
        }
        Map<String, Object> result =
                executeDataset(entry.turtle, entry.namedGraphs, entry.prefixes, singleQuery, limit, evalTimeout);
        if (entry.note != null) {
            result.put("note", entry.note);
        }
        return result;
    }

    private static long remainingBudgetMs(io.github.hakjuoh.protege_mcp.contracts.Deadline deadline) {
        long remaining = deadline.remainingPositiveMillis();
        if (remaining <= 0L) {
            throw new ToolArgException(
                    "SPARQL query timed out after " + deadline.totalTimeoutMs() + " ms.");
        }
        return remaining;
    }

    private static io.modelcontextprotocol.spec.McpSchema.CallToolResult query(ToolContext ctx,
            Map<String, Object> a) {
        return Tools.ok(queryResult(ctx, a));
    }

    /** The imports-closure RDF snapshot, per-ontology named graphs, exposed prefixes, and an optional note. */
    record Snapshot(OWLOntology ontology, Map<String, String> prefixes, String note,
            Map<String, byte[]> namedGraphs) {
        Snapshot(OWLOntology ontology, Map<String, String> prefixes, String note) {
            this(ontology, prefixes, note, Map.of());
        }
    }

    /**
     * Snapshot the active ontology's imports-closure axioms into a private ontology (optionally with
     * the active reasoner's inferences materialised), and capture the prefixes to expose to queries.
     * Runs on the EDT via {@link OntologyAccess}; the returned ontology lives in a private manager and
     * is safe to read off the EDT.
     */
    static Snapshot snapshot(OWLModelManager mm, boolean includeInferred) {
        // requireReasoner touches Protégé's reasoner manager, so it stays on this Protégé-facing path;
        // the actual snapshot/inference work is delegated to the reasoner-injected overload below so it
        // can be exercised headless with an OWL API StructuralReasoner.
        OWLReasoner reasoner = includeInferred ? requireReasoner(mm) : null;
        return snapshot(mm, reasoner, includeInferred);
    }

    /** Reasoner-injected core of {@link #snapshot(OWLModelManager, boolean)} (headless-testable). */
    static Snapshot snapshot(OWLModelManager mm, OWLReasoner reasoner, boolean includeInferred) {
        OWLOntology active = mm.getActiveOntology();
        return snapshot(active.getOntologyID(), active.getImportsClosure(), prefixMap(mm, active), reasoner,
                includeInferred);
    }

    /**
     * Protégé-free snapshot core over an explicitly captured closure. Supplying the closure instead of
     * consulting {@link OWLOntology#getImportsClosure()} is important for isolated validation: its private
     * manager deliberately does not replay import declarations that could trigger network I/O.
     */
    static Snapshot snapshot(OWLOntologyID activeId, Set<OWLOntology> closure,
            Map<String, String> prefixes, OWLReasoner reasoner, boolean includeInferred) {
        try {
            RdfQueryService.Snapshot snapshot = RdfQueryService.snapshot(
                    activeId, closure, prefixes, reasoner, includeInferred);
            return new Snapshot(snapshot.ontology(), snapshot.prefixes(), snapshot.note(),
                    snapshot.namedGraphTurtles());
        } catch (RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    /**
     * Merge an imports closure into one private throwaway ontology for querying. The snapshot keeps
     * the active ontology's real {@link OWLOntologyID} (so SPARQL sees the true ontology IRI/version,
     * not a synthetic one) and copies every closure ontology's <em>ontology-level annotations</em> —
     * which {@code getAxioms()} omits — so header metadata (versionInfo, titles, …) is queryable, not
     * just the entity axioms. Static and Protégé-free so it can be unit-tested against plain ontologies.
     */
    static OWLOntology buildSnapshotOntology(OWLOntologyManager priv, OWLOntologyID activeId,
            Set<OWLOntology> closure) {
        try {
            return RdfQueryService.buildSnapshotOntology(priv, activeId, closure);
        } catch (RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    static OWLReasoner requireReasoner(OWLModelManager mm) {
        OWLReasonerManager rm = mm.getOWLReasonerManager();
        ReasonerStatus status = rm.getReasonerStatus();
        if (status == ReasonerStatus.NO_REASONER_FACTORY_CHOSEN) {
            throw new ToolArgException("include_inferred=true but no reasoner is selected in Protégé "
                    + "(Reasoner menu). Select one and run_reasoner, or query without inferences.");
        }
        if (status == ReasonerStatus.INITIALIZATION_IN_PROGRESS) {
            throw new ToolArgException("reasoner_busy",
                    "include_inferred=true but reasoner classification is still running in Protégé "
                            + "(status INITIALIZATION_IN_PROGRESS) — wait for it to finish and retry, "
                            + "or query without inferences.",
                    Map.of("reasoner_status", status.name()), true);
        }
        if (!status.isEnableStop()) {
            throw new ToolArgException("include_inferred=true but the reasoner has no current results — "
                    + "run_reasoner was not called, or the last classification failed and reset to the "
                    + "Null reasoner (check ~/.Protege/logs/protege.log). Run run_reasoner first, or query "
                    + "without inferences.");
        }
        if (status == ReasonerStatus.OUT_OF_SYNC) {
            // Pending edits: the buffering reasoner still answers from the last classification, so the
            // inferred triples would be stale against the current asserted closure.
            throw new ToolArgException("include_inferred=true but the reasoner results are stale — the "
                    + "ontology changed since the last classification (status OUT_OF_SYNC). Run "
                    + "run_reasoner to synchronize, or query without inferences.");
        }
        return mm.getReasoner();
    }

    /**
     * The prefixes to expose to queries and CURIE resolution: the active ontology's prefix map
     * (highest precedence, including any custom overrides of standard prefixes), supplemented by
     * named prefixes from the active ontology's imports closure in deterministic order, plus the
     * four standard RDF/RDFS/OWL/XSD prefixes.
     */
    static Map<String, String> prefixMap(OWLModelManager mm, OWLOntology active) {
        Map<String, String> out = new LinkedHashMap<>();
        OWLOntologyManager om = mm.getOWLOntologyManager();
        OWLDocumentFormat fmt = om.getOntologyFormat(active);
        if (fmt != null && fmt.isPrefixOWLOntologyFormat()) {
            out.putAll(fmt.asPrefixOWLOntologyFormat().getPrefixName2PrefixMap());
        }
        List<OWLOntology> imported = new ArrayList<>();
        for (OWLOntology candidate : active.getImportsClosure()) {
            if (!candidate.equals(active)) {
                imported.add(candidate);
            }
        }
        imported.sort(Comparator.comparing(o -> o.getOntologyID().toString()));
        for (OWLOntology imp : imported) {
            OWLDocumentFormat impFmt = om.getOntologyFormat(imp);
            if (impFmt != null && impFmt.isPrefixOWLOntologyFormat()) {
                for (Map.Entry<String, String> entry
                        : impFmt.asPrefixOWLOntologyFormat().getPrefixName2PrefixMap().entrySet()) {
                    String name = entry.getKey();
                    String ns = entry.getValue();
                    if (name != null && ns != null && !":".equals(name)) {
                        out.putIfAbsent(name, ns);
                    }
                }
            }
        }
        out.putIfAbsent("rdf:", "http://www.w3.org/1999/02/22-rdf-syntax-ns#");
        out.putIfAbsent("rdfs:", "http://www.w3.org/2000/01/rdf-schema#");
        out.putIfAbsent("owl:", "http://www.w3.org/2002/07/owl#");
        out.putIfAbsent("xsd:", XSD_STRING.substring(0, XSD_STRING.lastIndexOf('#') + 1));
        return out;
    }

    // ---------------------------------------------------------------- query execution (testable)

    /**
     * Execute {@code query} over {@code ontology}'s RDF rendering and return the result as a JSON map.
     * {@code prefixes} (name→namespace, names ending in {@code ':'}) are prepended to the query so its
     * own PREFIX lines are optional. {@code limit} caps SELECT rows / CONSTRUCT|DESCRIBE triples;
     * {@code timeoutMs} (when &gt; 0) bounds the ARQ evaluation. SPARQL SERVICE is rejected so the
     * query cannot reach the network.
     *
     * <p>Static and free of Protégé types so it can be unit-tested against a plain OWL ontology.
     */
    static Map<String, Object> execute(OWLOntology ontology, Map<String, String> prefixes,
            String query, int limit, long timeoutMs) {
        try {
            return RdfQueryService.execute(ontology, prefixes, query, limit, timeoutMs);
        } catch (RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    /**
     * Like {@link #execute} but over a pre-serialised Turtle snapshot (the {@link SparqlSnapshotCache}
     * fast path): each call parses the immutable bytes into a FRESH in-memory Jena model, so the cached
     * snapshot is never a mutable graph shared across the multi-threaded transport threads.
     */
    static Map<String, Object> executeTurtle(byte[] turtle, Map<String, String> prefixes,
            String query, int limit, long timeoutMs) {
        return executeDataset(turtle, Map.of(), prefixes, query, limit, timeoutMs);
    }

    static Map<String, Object> executeDataset(byte[] turtle, Map<String, byte[]> namedGraphs,
            Map<String, String> prefixes, String query, int limit, long timeoutMs) {
        try {
            return RdfQueryService.executeDataset(turtle, namedGraphs, prefixes, query, limit, timeoutMs);
        } catch (RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    static List<Map<String, Object>> executeTurtleBatch(byte[] turtle, Map<String, String> prefixes,
            List<String> queries, int limit, long timeoutMs) {
        return executeDatasetBatch(turtle, Map.of(), prefixes, queries, limit, timeoutMs);
    }

    static List<Map<String, Object>> executeDatasetBatch(byte[] turtle, Map<String, byte[]> namedGraphs,
            Map<String, String> prefixes, List<String> queries, int limit, long timeoutMs) {
        try {
            return RdfQueryService.executeDatasetBatch(turtle, namedGraphs, prefixes, queries, limit, timeoutMs);
        } catch (RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    /**
     * Serialise the snapshot ontology to Turtle bytes (OWL API only — no Jena). The bytes are cached by
     * {@link SparqlSnapshotCache} and re-parsed into a fresh Jena model per query in {@link #executeTurtle}.
     */
    static byte[] toTurtleBytes(OWLOntology ontology) {
        try {
            return RdfQueryService.toTurtleBytes(ontology);
        } catch (RdfQueryService.QueryException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    /**
     * Prepend a {@code PREFIX} declaration for every supplied namespace. Prepended declarations come
     * before the query body, so a query that declares the same prefix name itself overrides the
     * prepended one (ARQ takes the last declaration), and a duplicate same-namespace declaration is
     * harmless. This is deliberately additive rather than trying to detect existing declarations — a
     * textual scan can't reliably tell a real {@code PREFIX} from one inside a comment or string
     * literal, and SPARQL prefix names are case-sensitive.
     */
    static String withPrefixes(String query, Map<String, String> prefixes) {
        return RdfQueryService.withPrefixes(query, prefixes);
    }

}
