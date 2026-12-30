package io.github.hakjuoh.protege_mcp.core.qc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.apache.jena.graph.Triple;
import org.apache.jena.query.ARQ;
import org.apache.jena.query.Dataset;
import org.apache.jena.query.DatasetFactory;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryCancelledException;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryExecutionFactory;
import org.apache.jena.query.QuerySolution;
import org.apache.jena.query.ResultSet;
import org.apache.jena.query.Syntax;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.sparql.syntax.Element;
import org.apache.jena.sparql.syntax.ElementNamedGraph;
import org.apache.jena.sparql.syntax.ElementSubQuery;
import org.apache.jena.sparql.syntax.ElementVisitorBase;
import org.apache.jena.sparql.syntax.ElementWalker;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLOntologyStorageException;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

import io.github.hakjuoh.protege_mcp.contracts.Deadline;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/** Offline SPARQL snapshot and read-query execution shared by plugin and headless adapters. */
public final class RdfQueryService {

    private static final String SNAPSHOT_IRI = "urn:protege-mcp:sparql-snapshot";
    public static final String INFERRED_GRAPH_IRI = "urn:protege-mcp:inferred";
    private static final String XSD_STRING = "http://www.w3.org/2001/XMLSchema#string";
    /** Distinct triples tracked exactly before the count degrades to a streamed (non-distinct) tally. */
    private static final int DISTINCT_TRACK_CAP = 200_000;

    private RdfQueryService() {
    }

    public record Snapshot(OWLOntology ontology, Map<String, String> prefixes, String note,
            byte[] prebuiltTurtle, Map<String, byte[]> namedGraphTurtles) {
        public Snapshot {
            prefixes = Collections.unmodifiableMap(new LinkedHashMap<>(prefixes));
            namedGraphTurtles = namedGraphTurtles == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(namedGraphTurtles));
        }

        public Snapshot(OWLOntology ontology, Map<String, String> prefixes, String note,
                byte[] prebuiltTurtle) {
            this(ontology, prefixes, note, prebuiltTurtle, Map.of());
        }

        public Snapshot(OWLOntology ontology, Map<String, String> prefixes, String note) {
            this(ontology, prefixes, note, null, Map.of());
        }

        public static Snapshot fromPrebuiltTurtle(byte[] turtle, Map<String, String> prefixes,
                String note) {
            return fromPrebuiltTurtle(turtle, prefixes, note, Map.of());
        }

        public static Snapshot fromPrebuiltTurtle(byte[] turtle, Map<String, String> prefixes,
                String note, Map<String, byte[]> namedGraphTurtles) {
            if (turtle == null) {
                throw new IllegalArgumentException("turtle must not be null");
            }
            return new Snapshot(null, prefixes, note, turtle.clone(), namedGraphTurtles);
        }

        public byte[] turtleBytes() {
            return prebuiltTurtle != null ? prebuiltTurtle : RdfQueryService.toTurtleBytes(ontology);
        }
    }

    /** Runtime/configuration exception translated by each delivery adapter. */
    public static final class QueryException extends IllegalArgumentException {
        public QueryException(String message) {
            super(message);
        }
    }

    record MaterializationBudgets(long classHierarchy, long classAssertions,
            long propertyHierarchy, long propertyAssertions) {
        MaterializationBudgets {
            if (classHierarchy < 0 || classAssertions < 0
                    || propertyHierarchy < 0 || propertyAssertions < 0) {
                throw new IllegalArgumentException("materialization budgets must not be negative");
            }
        }
    }

    record MaterializationPlan(boolean classHierarchy, boolean classAssertions,
            boolean propertyHierarchy, boolean propertyAssertions, String note) {
    }

    public static Snapshot snapshot(OWLOntologyID activeId, Set<OWLOntology> closure,
            Map<String, String> prefixes, OWLReasoner reasoner, boolean includeInferred) {
        return snapshot(activeId, closure, prefixes, reasoner, includeInferred,
                RdfInferredMaterializer.defaultBudgets());
    }

    static Snapshot snapshot(OWLOntologyID activeId, Set<OWLOntology> closure,
            Map<String, String> prefixes, OWLReasoner reasoner, boolean includeInferred,
            long propertyAssertionBudget) {
        return snapshot(activeId, closure, prefixes, reasoner, includeInferred,
                RdfInferredMaterializer.withPropertyAssertionBudget(propertyAssertionBudget));
    }

    static Snapshot snapshot(OWLOntologyID activeId, Set<OWLOntology> closure,
            Map<String, String> prefixes, OWLReasoner reasoner, boolean includeInferred,
            MaterializationBudgets budgets) {
        if (closure == null || prefixes == null || budgets == null) {
            throw new IllegalArgumentException("closure, prefixes and budgets must not be null");
        }
        if (includeInferred && reasoner == null) {
            throw new IllegalArgumentException(
                    "reasoner must be supplied when includeInferred is true");
        }
        OWLOntologyManager manager = OwlManagers.create();
        OWLOntology isolated = buildSnapshotOntology(manager, activeId, closure);
        Set<OWLAxiom> assertedAxioms = includeInferred ? new HashSet<>(isolated.getAxioms()) : Set.of();
        String note = includeInferred
                ? RdfInferredMaterializer.materialize(manager, isolated, reasoner, budgets)
                : null;
        Set<OWLAxiom> inferredOnly = Set.of();
        if (includeInferred) {
            Set<OWLAxiom> delta = new HashSet<>(isolated.getAxioms());
            delta.removeAll(assertedAxioms);
            inferredOnly = delta;
        }
        Map<String, byte[]> namedGraphs = buildNamedGraphTurtles(activeId, closure, inferredOnly);
        return new Snapshot(isolated, prefixes, note, null, namedGraphs);
    }

    /** Returns deterministic named graph IRIs for each ontology in {@code closure}. */
    public static List<String> namedGraphIris(OWLOntologyID activeId, Set<OWLOntology> closure) {
        if (closure == null || closure.isEmpty()) {
            return List.of();
        }
        List<OWLOntology> ordered = orderClosure(activeId, closure);
        List<String> iris = new ArrayList<>(ordered.size());
        Set<String> used = new HashSet<>();
        int anonCounter = 0;
        for (OWLOntology ont : ordered) {
            String base = graphIriFor(ont, ++anonCounter);
            String candidate = base;
            int suffix = 2;
            while (!used.add(candidate)) {
                candidate = base + "#graph-" + suffix++;
            }
            iris.add(candidate);
        }
        return iris;
    }

    /** Serializes each ontology in {@code closure} (and optional inferred-only axioms) to its own Turtle bytes. */
    public static Map<String, byte[]> buildNamedGraphTurtles(OWLOntologyID activeId,
            Set<OWLOntology> closure, Set<OWLAxiom> inferredOnlyAxioms) {
        Map<String, byte[]> named = new LinkedHashMap<>();
        if (closure != null && !closure.isEmpty()) {
            List<OWLOntology> ordered = orderClosure(activeId, closure);
            List<String> iris = namedGraphIris(activeId, closure);
            for (int i = 0; i < ordered.size(); i++) {
                OWLOntology ont = ordered.get(i);
                String graphIri = iris.get(i);
                OWLOntology single = buildSingleOntologySnapshot(ont);
                named.put(graphIri, toTurtleBytes(single));
            }
        }
        if (inferredOnlyAxioms != null && !inferredOnlyAxioms.isEmpty()) {
            try {
                OWLOntologyManager infMgr = OwlManagers.create();
                OWLOntology infOnt = infMgr.createOntology(
                        new OWLOntologyID(IRI.create(INFERRED_GRAPH_IRI), null));
                infMgr.addAxioms(infOnt, inferredOnlyAxioms);
                named.put(INFERRED_GRAPH_IRI, toTurtleBytes(infOnt));
            } catch (OWLOntologyCreationException ignored) {
                // Non-fatal: default graph still contains all inferred triples.
            }
        }
        return Collections.unmodifiableMap(named);
    }

    private static List<OWLOntology> orderClosure(OWLOntologyID activeId, Set<OWLOntology> closure) {
        List<OWLOntology> ordered = new ArrayList<>(closure);
        ordered.sort(Comparator
                .<OWLOntology>comparingInt(o -> activeId != null && o.getOntologyID().equals(activeId) ? 0 : 1)
                .thenComparing(o -> o.getOntologyID().toString()));
        return ordered;
    }

    private static String graphIriFor(OWLOntology ont, int anonIndex) {
        OWLOntologyID id = ont.getOntologyID();
        if (id.getOntologyIRI().isPresent()) {
            return id.getOntologyIRI().get().toString();
        }
        if (id.getVersionIRI().isPresent()) {
            return id.getVersionIRI().get().toString();
        }
        return "urn:protege-mcp:anonymous-ontology-" + anonIndex;
    }

    private static OWLOntology buildSingleOntologySnapshot(OWLOntology source) {
        OWLOntologyManager priv = OwlManagers.create();
        OWLOntologyID id = source.getOntologyID();
        try {
            OWLOntology copy = priv.createOntology(id != null && !id.isAnonymous() ? id : new OWLOntologyID());
            priv.addAxioms(copy, source.getAxioms());
            for (OWLAnnotation ann : source.getAnnotations()) {
                priv.applyChange(new AddOntologyAnnotation(copy, ann));
            }
            for (var imp : source.getImportsDeclarations()) {
                priv.applyChange(new AddImport(copy, imp));
            }
            return copy;
        } catch (OWLOntologyCreationException error) {
            throw new QueryException("Could not prepare named graph snapshot: " + message(error));
        }
    }

    public static OWLOntology buildSnapshotOntology(OWLOntologyManager manager,
            OWLOntologyID activeId, Set<OWLOntology> closure) {
        if (manager == null || closure == null) {
            throw new IllegalArgumentException("manager and closure must not be null");
        }
        final OWLOntology isolated;
        try {
            isolated = manager.createOntology(activeId != null && !activeId.isAnonymous()
                    ? activeId : new OWLOntologyID());
        } catch (OWLOntologyCreationException error) {
            throw new QueryException("Could not prepare an isolated ontology workspace: "
                    + message(error));
        }
        var df = manager.getOWLDataFactory();
        for (OWLOntology ontology : closure) {
            manager.addAxioms(isolated, ontology.getAxioms());
            boolean active = activeId != null ? ontology.getOntologyID().equals(activeId)
                    : closure.size() == 1;
            if (active) {
                // Preserve the active ontology's header annotations and owl:imports declarations
                // (import declarations are not axioms; AddImport on a private manager loads nothing).
                for (OWLAnnotation annotation : ontology.getAnnotations()) {
                    manager.applyChange(new AddOntologyAnnotation(isolated, annotation));
                }
                for (var declaration : ontology.getImportsDeclarations()) {
                    manager.applyChange(new AddImport(isolated, declaration));
                }
            } else if (ontology.getOntologyID().getOntologyIRI().isPresent()) {
                // Publish an imported ontology's header annotations under its own IRI rather than
                // attributing them to the active ontology IRI.
                IRI own = ontology.getOntologyID().getOntologyIRI().get();
                for (OWLAnnotation annotation : ontology.getAnnotations()) {
                    manager.addAxiom(isolated, df.getOWLAnnotationAssertionAxiom(
                            annotation.getProperty(), own, annotation.getValue(),
                            annotation.getAnnotations()));
                }
            }
        }
        return isolated;
    }

    public static Map<String, Object> execute(OWLOntology ontology,
            Map<String, String> prefixes, String query, int limit, long timeoutMs) {
        return executeTurtle(toTurtleBytes(ontology), prefixes, query, limit, timeoutMs);
    }

    public static Map<String, Object> executeTurtle(byte[] turtle,
            Map<String, String> prefixes, String query, int limit, long timeoutMs) {
        return executeDataset(turtle, Map.of(), prefixes, query, limit, timeoutMs);
    }

    /**
     * Evaluates a SPARQL 1.1 read query against a fresh in-memory dataset whose default graph is
     * {@code defaultTurtle} and whose named graphs are loaded from {@code namedGraphTurtles}
     * (only parsed when the query actually references {@code GRAPH}, {@code FROM}, or
     * {@code FROM NAMED}).
     */
    public static Map<String, Object> executeDataset(byte[] defaultTurtle,
            Map<String, byte[]> namedGraphTurtles, Map<String, String> prefixes,
            String query, int limit, long timeoutMs) {
        if (defaultTurtle == null || query == null) {
            throw new IllegalArgumentException("defaultTurtle and query must not be null");
        }
        return SparqlInspector.withJena(() -> {
            Query parsed = SparqlInspector.parse(query, prefixes);
            SparqlInspector.rejectService(parsed);
            if (usesNamedGraphs(parsed) && namedGraphTurtles != null && !namedGraphTurtles.isEmpty()) {
                Dataset dataset = buildDataset(defaultTurtle, namedGraphTurtles);
                return executeParsedOnDataset(dataset, parsed, limit, timeoutMs);
            }
            Model model = ModelFactory.createDefaultModel();
            RDFDataMgr.read(model, new ByteArrayInputStream(defaultTurtle), SNAPSHOT_IRI, Lang.TURTLE);
            if (parsed.hasDatasetDescription()) {
                Dataset localOnly = DatasetFactory.create(model);
                return executeParsedOnDataset(localOnly, parsed, limit, timeoutMs);
            }
            return executeParsedOnModel(model, parsed, limit, timeoutMs);
        });
    }

    /**
     * Evaluates a batch of SPARQL read queries against a single freshly parsed Jena dataset so the
     * snapshot is parsed once and all queries see an identical graph.
     */
    public static List<Map<String, Object>> executeTurtleBatch(byte[] turtle,
            Map<String, String> prefixes, List<String> queries, int limit, long timeoutMs) {
        return executeDatasetBatch(turtle, Map.of(), prefixes, queries, limit, timeoutMs);
    }

    public static List<Map<String, Object>> executeDatasetBatch(byte[] defaultTurtle,
            Map<String, byte[]> namedGraphTurtles, Map<String, String> prefixes,
            List<String> queries, int limit, long timeoutMs) {
        if (defaultTurtle == null || queries == null) {
            throw new IllegalArgumentException("defaultTurtle and queries must not be null");
        }
        return SparqlInspector.withJena(() -> {
            List<Query> parsedQueries = new ArrayList<>(queries.size());
            boolean needsDataset = false;
            for (String q : queries) {
                Query parsed = SparqlInspector.parse(q, prefixes);
                SparqlInspector.rejectService(parsed);
                if (usesNamedGraphs(parsed)) {
                    needsDataset = true;
                }
                parsedQueries.add(parsed);
            }
            Dataset dataset = needsDataset && namedGraphTurtles != null && !namedGraphTurtles.isEmpty()
                    ? buildDataset(defaultTurtle, namedGraphTurtles)
                    : null;
            Model defaultModel = dataset == null ? ModelFactory.createDefaultModel() : null;
            if (defaultModel != null) {
                RDFDataMgr.read(defaultModel, new ByteArrayInputStream(defaultTurtle), SNAPSHOT_IRI, Lang.TURTLE);
            }
            Deadline deadline = timeoutMs > 0 ? Deadline.afterMillis(timeoutMs) : null;
            List<Map<String, Object>> results = new ArrayList<>(queries.size());
            for (int i = 0; i < queries.size(); i++) {
                String q = queries.get(i);
                Query parsed = parsedQueries.get(i);
                long remaining = timeoutMs;
                if (deadline != null) {
                    remaining = deadline.remainingMillis();
                    if (remaining <= 0) {
                        throw new QueryException("SPARQL query batch exceeded the " + timeoutMs
                                + " ms time budget at query index " + i
                                + " — add a LIMIT, constrain the pattern, or raise timeout_ms.");
                    }
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("index", i);
                row.put("query", q);
                if (dataset != null) {
                    row.putAll(executeParsedOnDataset(dataset, parsed, limit, remaining));
                } else if (parsed.hasDatasetDescription()) {
                    row.putAll(executeParsedOnDataset(
                            DatasetFactory.create(defaultModel), parsed, limit, remaining));
                } else {
                    row.putAll(executeParsedOnModel(defaultModel, parsed, limit, remaining));
                }
                results.add(row);
            }
            return results;
        });
    }

    private static Dataset buildDataset(byte[] defaultTurtle, Map<String, byte[]> namedGraphTurtles) {
        Dataset dataset = DatasetFactory.create();
        RDFDataMgr.read(dataset.getDefaultModel(), new ByteArrayInputStream(defaultTurtle),
                SNAPSHOT_IRI, Lang.TURTLE);
        for (Map.Entry<String, byte[]> entry : namedGraphTurtles.entrySet()) {
            Model named = ModelFactory.createDefaultModel();
            RDFDataMgr.read(named, new ByteArrayInputStream(entry.getValue()),
                    entry.getKey(), Lang.TURTLE);
            dataset.addNamedModel(entry.getKey(), named);
        }
        return dataset;
    }

    private static boolean usesNamedGraphs(Query query) {
        if (query.hasDatasetDescription()) {
            return true;
        }
        boolean[] found = {false};
        scanForNamedGraph(query.getQueryPattern(), found);
        return found[0];
    }

    private static void scanForNamedGraph(Element element, boolean[] found) {
        if (element == null || found[0]) {
            return;
        }
        ElementWalker.walk(element, new ElementVisitorBase() {
            @Override
            public void visit(ElementNamedGraph el) {
                found[0] = true;
            }

            @Override
            public void visit(ElementSubQuery el) {
                if (!found[0] && el.getQuery() != null && usesNamedGraphs(el.getQuery())) {
                    found[0] = true;
                }
            }
        });
    }

    private static Map<String, Object> executeParsedOnDataset(Dataset dataset, Query parsed,
            int limit, long timeoutMs) {
        Dataset effective = projectOfflineDataset(dataset, parsed);
        try (QueryExecution execution = QueryExecutionFactory.create(parsed, effective)) {
            return runExecution(execution, parsed, effective.getDefaultModel(), limit, timeoutMs);
        }
    }

    /**
     * Resolves any {@code FROM} / {@code FROM NAMED} clauses strictly against local in-memory
     * named graphs, stripping dataset description clauses from {@code parsed} afterwards so ARQ
     * can never attempt remote HTTP resolution.
     */
    private static Dataset projectOfflineDataset(Dataset source, Query parsed) {
        if (!parsed.hasDatasetDescription()) {
            return source;
        }
        Dataset projected = DatasetFactory.create();
        List<String> fromUris = new ArrayList<>(parsed.getGraphURIs());
        List<String> fromNamedUris = new ArrayList<>(parsed.getNamedGraphURIs());
        if (fromUris.isEmpty()) {
            projected.getDefaultModel().add(source.getDefaultModel());
        } else {
            for (String uri : fromUris) {
                if (source.containsNamedModel(uri)) {
                    projected.getDefaultModel().add(source.getNamedModel(uri));
                }
            }
        }
        for (String uri : fromNamedUris) {
            if (source.containsNamedModel(uri)) {
                projected.addNamedModel(uri, source.getNamedModel(uri));
            }
        }
        parsed.getGraphURIs().clear();
        parsed.getNamedGraphURIs().clear();
        return projected;
    }

    private static Map<String, Object> executeParsedOnModel(Model model, Query parsed,
            int limit, long timeoutMs) {
        try (QueryExecution execution = QueryExecutionFactory.create(parsed, model)) {
            return runExecution(execution, parsed, model, limit, timeoutMs);
        }
    }

    private static Map<String, Object> runExecution(QueryExecution execution, Query parsed,
            Model prefixModel, int limit, long timeoutMs) {
        execution.getContext().set(ARQ.httpServiceAllowed, false);
        if (timeoutMs > 0) {
            execution.setTimeout(timeoutMs, TimeUnit.MILLISECONDS,
                    timeoutMs, TimeUnit.MILLISECONDS);
        }
        try {
            if (parsed.isSelectType()) return selectJson(execution, limit);
            if (parsed.isAskType()) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("query_type", "ASK");
                out.put("boolean", execution.execAsk());
                return out;
            }
            if (parsed.isConstructType()) {
                return graphJson("CONSTRUCT", execution.execConstructTriples(), prefixModel, limit);
            }
            if (parsed.isDescribeType()) {
                return graphJson("DESCRIBE", execution.execDescribeTriples(), prefixModel, limit);
            }
            throw new QueryException("Unsupported query form. Use SELECT, ASK, CONSTRUCT, or "
                    + "DESCRIBE (SPARQL UPDATE is not allowed — use the write tools to edit).");
        } catch (QueryCancelledException timeout) {
            throw new QueryException("SPARQL query exceeded the " + timeoutMs + " ms time "
                    + "budget — add a LIMIT, constrain the pattern, or raise timeout_ms.");
        }
    }

    public static byte[] toTurtleBytes(OWLOntology ontology) {
        if (ontology == null) throw new IllegalArgumentException("ontology must not be null");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ontology.getOWLOntologyManager().saveOntology(
                    ontology, new TurtleDocumentFormat(), out);
        } catch (OWLOntologyStorageException error) {
            throw new QueryException("Could not render the ontology to RDF for SPARQL: "
                    + message(error));
        }
        return out.toByteArray();
    }

    /** True if {@code name} (with or without trailing {@code ':'}) is a legal SPARQL 1.1 PNAME_NS prefix. */
    public static boolean isValidSparqlPrefixName(String name) {
        return SparqlInspector.isValidSparqlPrefixName(name);
    }

    /** True if {@code namespace} is a non-empty SPARQL 1.1 IRIREF body without illegal characters. */
    public static boolean isValidSparqlIriRef(String namespace) {
        return SparqlInspector.isValidSparqlIriRef(namespace);
    }

    /** Returns the prefix names from {@code prefixes} that are not legal in SPARQL PREFIX declarations. */
    public static List<String> invalidSparqlPrefixNames(Map<String, String> prefixes) {
        return SparqlInspector.invalidSparqlPrefixNames(prefixes);
    }

    public static String withPrefixes(String query, Map<String, String> prefixes) {
        return SparqlInspector.withPrefixes(query, prefixes);
    }

    public static String embedMissingPrefixes(String query, Map<String, String> prefixes) {
        return SparqlInspector.embedMissingPrefixes(query, prefixes);
    }

    public static Query parseWithPrefixes(String query, Map<String, String> prefixes, Syntax syntax) {
        return SparqlInspector.parseWithPrefixes(query, prefixes, syntax);
    }

    public static boolean usesService(Query query) {
        return SparqlInspector.usesService(query);
    }

    static MaterializationPlan materializationPlan(OWLOntology ontology) {
        return RdfInferredMaterializer.materializationPlan(ontology);
    }

    static MaterializationPlan materializationPlan(long classes, long individuals,
            long objectProperties, long dataProperties) {
        return RdfInferredMaterializer.materializationPlan(
                classes, individuals, objectProperties, dataProperties);
    }

    static String materializePropertyAssertions(OWLOntologyManager manager,
            OWLOntology isolated, OWLReasoner reasoner, long budget) {
        return RdfInferredMaterializer.materializePropertyAssertions(
                manager, isolated, reasoner, budget);
    }

    private static Map<String, Object> selectJson(QueryExecution execution, int limit) {
        ResultSet results = execution.execSelect();
        List<String> variables = results.getResultVars();
        List<Map<String, Object>> bindings = new ArrayList<>();
        boolean truncated = false;
        while (results.hasNext()) {
            if (bindings.size() >= limit) {
                truncated = true;
                break;
            }
            QuerySolution solution = results.next();
            Map<String, Object> row = new LinkedHashMap<>();
            for (String variable : variables) {
                RDFNode node = solution.get(variable);
                if (node != null) row.put(variable, nodeJson(node));
            }
            bindings.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query_type", "SELECT");
        out.put("vars", variables);
        out.put("count", bindings.size());
        out.put("bindings", bindings);
        if (truncated) out.put("truncated", true);
        return out;
    }

    private static Map<String, Object> nodeJson(RDFNode node) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (node.isURIResource()) {
            out.put("type", "uri");
            out.put("value", node.asResource().getURI());
        } else if (node.isAnon()) {
            out.put("type", "bnode");
            out.put("value", node.asResource().getId().getLabelString());
        } else {
            Literal literal = node.asLiteral();
            out.put("type", "literal");
            out.put("value", literal.getLexicalForm());
            String language = literal.getLanguage();
            if (language != null && !language.isEmpty()) out.put("lang", language);
            else {
                String datatype = literal.getDatatypeURI();
                if (datatype != null && !datatype.equals(XSD_STRING)) {
                    out.put("datatype", datatype);
                }
            }
        }
        return out;
    }

    /**
     * Stream a CONSTRUCT/DESCRIBE result instead of materializing it: memory is bounded by {@code limit}
     * (plus a capped distinct-tracking set) rather than by the result size, and the work runs inside the
     * query's time budget. The shown subset is still the {@code limit} smallest triples by their string form,
     * so it is stable run-to-run. {@code count} is the exact distinct size up to {@link #DISTINCT_TRACK_CAP}
     * triples; beyond that duplicates are no longer filtered and {@code count_exact} is false.
     */
    private static Map<String, Object> graphJson(String type, Iterator<Triple> triples,
            Model source, int limit) {
        int keep = Math.max(0, limit);
        Comparator<Triple> byKey = Comparator.comparing(Triple::toString);
        PriorityQueue<Triple> smallest = new PriorityQueue<>(Math.max(1, keep + 1), byKey.reversed());
        Set<Triple> seen = new HashSet<>();
        boolean exact = true;
        long total = 0;
        while (triples.hasNext()) {
            Triple triple = triples.next();
            if (exact) {
                if (!seen.add(triple)) {
                    continue;
                }
                if (seen.size() > DISTINCT_TRACK_CAP) {
                    exact = false;
                    seen.clear();
                }
            }
            total++;
            if (keep == 0) {
                continue;
            }
            if (smallest.size() < keep) {
                smallest.add(triple);
            } else if (byKey.compare(triple, smallest.peek()) < 0) {
                smallest.poll();
                smallest.add(triple);
            }
        }
        Model output = ModelFactory.createDefaultModel();
        output.setNsPrefixes(source.getNsPrefixMap());
        for (Triple triple : smallest) {
            output.getGraph().add(triple);
        }
        boolean truncated = total > keep;
        StringWriter turtle = new StringWriter();
        output.write(turtle, "TURTLE");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query_type", type);
        out.put("count", total);
        if (!exact) {
            out.put("count_exact", false);
        }
        out.put("turtle", turtle.toString());
        if (truncated) {
            out.put("truncated", true);
            out.put("shown", limit);
        }
        return out;
    }

    private static String message(Throwable error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
