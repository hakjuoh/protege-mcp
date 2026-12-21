package io.github.hakjuoh.protege_mcp.core.qc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.apache.jena.query.ARQ;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryCancelledException;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryExecutionFactory;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QueryParseException;
import org.apache.jena.query.QuerySolution;
import org.apache.jena.query.ResultSet;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.sparql.algebra.Algebra;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.algebra.OpVisitorBase;
import org.apache.jena.sparql.algebra.OpWalker;
import org.apache.jena.sparql.algebra.op.OpService;
import org.apache.jena.sys.JenaSystem;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLOntologyStorageException;
import org.semanticweb.owlapi.model.parameters.AxiomAnnotations;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.util.InferredAxiomGenerator;
import org.semanticweb.owlapi.util.InferredClassAssertionAxiomGenerator;
import org.semanticweb.owlapi.util.InferredEquivalentClassAxiomGenerator;
import org.semanticweb.owlapi.util.InferredSubClassAxiomGenerator;
import org.semanticweb.owlapi.util.InferredSubDataPropertyAxiomGenerator;
import org.semanticweb.owlapi.util.InferredSubObjectPropertyAxiomGenerator;

/** Offline SPARQL snapshot and read-query execution shared by plugin and headless adapters. */
public final class RdfQueryService {

    private static final String SNAPSHOT_IRI = "urn:protege-mcp:sparql-snapshot";
    private static final String XSD_STRING = "http://www.w3.org/2001/XMLSchema#string";
    private static final long MAX_INFERENCE_REASONER_QUERIES = 250_000L;
    private static final long MAX_INFERRED_AXIOMS_PER_CATEGORY = 10_000_000L;

    private RdfQueryService() {
    }

    public record Snapshot(OWLOntology ontology, Map<String, String> prefixes, String note,
            byte[] prebuiltTurtle) {
        public Snapshot {
            prefixes = Collections.unmodifiableMap(new LinkedHashMap<>(prefixes));
        }

        public Snapshot(OWLOntology ontology, Map<String, String> prefixes, String note) {
            this(ontology, prefixes, note, null);
        }

        public static Snapshot fromPrebuiltTurtle(byte[] turtle, Map<String, String> prefixes,
                String note) {
            if (turtle == null) {
                throw new IllegalArgumentException("turtle must not be null");
            }
            return new Snapshot(null, prefixes, note, turtle.clone());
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

    public static Snapshot snapshot(OWLOntologyID activeId, Set<OWLOntology> closure,
            Map<String, String> prefixes, OWLReasoner reasoner, boolean includeInferred) {
        return snapshot(activeId, closure, prefixes, reasoner, includeInferred,
                new MaterializationBudgets(MAX_INFERRED_AXIOMS_PER_CATEGORY,
                        MAX_INFERRED_AXIOMS_PER_CATEGORY,
                        MAX_INFERRED_AXIOMS_PER_CATEGORY,
                        MAX_INFERRED_AXIOMS_PER_CATEGORY));
    }

    static Snapshot snapshot(OWLOntologyID activeId, Set<OWLOntology> closure,
            Map<String, String> prefixes, OWLReasoner reasoner, boolean includeInferred,
            long propertyAssertionBudget) {
        return snapshot(activeId, closure, prefixes, reasoner, includeInferred,
                new MaterializationBudgets(MAX_INFERRED_AXIOMS_PER_CATEGORY,
                        MAX_INFERRED_AXIOMS_PER_CATEGORY,
                        MAX_INFERRED_AXIOMS_PER_CATEGORY,
                        propertyAssertionBudget));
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
        OWLOntologyManager manager = createManager();
        OWLOntology isolated = buildSnapshotOntology(manager, activeId, closure);
        String note = null;
        if (includeInferred) {
            MaterializationPlan plan = materializationPlan(isolated);
            note = combineNotes(plan.note(), materializeInferredCategories(
                    manager, isolated, reasoner, plan, budgets));
        }
        return new Snapshot(isolated, prefixes, note);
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
                // The active ontology's own header: its annotations and its owl:imports declarations.
                // Import declarations are not axioms, so without this the snapshot silently loses them
                // (an async semantic diff then disagrees with the synchronous one, and owl:imports queries
                // find nothing). AddImport on a private manager loads nothing.
                for (OWLAnnotation annotation : ontology.getAnnotations()) {
                    manager.applyChange(new AddOntologyAnnotation(isolated, annotation));
                }
                for (var declaration : ontology.getImportsDeclarations()) {
                    manager.applyChange(new org.semanticweb.owlapi.model.AddImport(isolated, declaration));
                }
            } else if (ontology.getOntologyID().getOntologyIRI().isPresent()) {
                // An imported ontology's header must not be attributed to the ACTIVE ontology IRI (a
                // "versionInfo"/license query would return the imports' values as its own): publish each
                // header annotation under that ontology's OWN IRI instead.
                org.semanticweb.owlapi.model.IRI own = ontology.getOntologyID().getOntologyIRI().get();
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
        if (turtle == null || query == null) {
            throw new IllegalArgumentException("turtle and query must not be null");
        }
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(RdfQueryService.class.getClassLoader());
        try {
            JenaSystem.init();
            Model model = ModelFactory.createDefaultModel();
            RDFDataMgr.read(model, new ByteArrayInputStream(turtle), SNAPSHOT_IRI, Lang.TURTLE);
            return executeOnModel(model, prefixes, query, limit, timeoutMs);
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    /**
     * Evaluates a batch of SPARQL read queries against a single freshly parsed Jena model so the
     * Turtle snapshot is parsed once and all queries see an identical graph.
     */
    public static List<Map<String, Object>> executeTurtleBatch(byte[] turtle,
            Map<String, String> prefixes, List<String> queries, int limit, long timeoutMs) {
        if (turtle == null || queries == null) {
            throw new IllegalArgumentException("turtle and queries must not be null");
        }
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(RdfQueryService.class.getClassLoader());
        try {
            JenaSystem.init();
            Model model = ModelFactory.createDefaultModel();
            RDFDataMgr.read(model, new ByteArrayInputStream(turtle), SNAPSHOT_IRI, Lang.TURTLE);
            long deadline = timeoutMs > 0
                    ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
                    : 0L;
            List<Map<String, Object>> results = new ArrayList<>(queries.size());
            for (int i = 0; i < queries.size(); i++) {
                String q = queries.get(i);
                long remaining = timeoutMs;
                if (timeoutMs > 0) {
                    remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                    if (remaining <= 0) {
                        throw new QueryException("SPARQL query batch exceeded the " + timeoutMs
                                + " ms time budget at query index " + i
                                + " — add a LIMIT, constrain the pattern, or raise timeout_ms.");
                    }
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("index", i);
                row.put("query", q);
                row.putAll(executeOnModel(model, prefixes, q, limit, remaining));
                results.add(row);
            }
            return results;
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    private static Map<String, Object> executeOnModel(Model model, Map<String, String> prefixes,
            String query, int limit, long timeoutMs) {
        Query parsed = parse(query, prefixes);
        rejectService(parsed);
        try (QueryExecution execution = QueryExecutionFactory.create(parsed, model)) {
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
                    return graphJson("CONSTRUCT", execution.execConstructTriples(), model, limit);
                }
                if (parsed.isDescribeType()) {
                    return graphJson("DESCRIBE", execution.execDescribeTriples(), model, limit);
                }
                throw new QueryException("Unsupported query form. Use SELECT, ASK, CONSTRUCT, or "
                        + "DESCRIBE (SPARQL UPDATE is not allowed — use the write tools to edit).");
            } catch (QueryCancelledException timeout) {
                throw new QueryException("SPARQL query exceeded the " + timeoutMs + " ms time "
                        + "budget — add a LIMIT, constrain the pattern, or raise timeout_ms.");
            }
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

    private static final java.util.regex.Pattern SPARQL_PN_PREFIX = java.util.regex.Pattern.compile(
            "\\p{L}(?:[\\p{L}\\p{N}_.\\-\\u00B7]*[\\p{L}\\p{N}_\\-\\u00B7])?");

    /** True if {@code name} (with or without trailing {@code ':'}) is a legal SPARQL 1.1 PNAME_NS prefix. */
    public static boolean isValidSparqlPrefixName(String name) {
        if (name == null) {
            return false;
        }
        String bare = name.endsWith(":") ? name.substring(0, name.length() - 1) : name;
        return bare.isEmpty() || SPARQL_PN_PREFIX.matcher(bare).matches();
    }

    /** True if {@code namespace} is a non-empty SPARQL 1.1 IRIREF body without illegal characters. */
    public static boolean isValidSparqlIriRef(String namespace) {
        if (namespace == null || namespace.isEmpty()) {
            return false;
        }
        for (int i = 0; i < namespace.length(); i++) {
            char c = namespace.charAt(i);
            if (c <= 0x20 || c == '<' || c == '>' || c == '"' || c == '{' || c == '}'
                    || c == '|' || c == '^' || c == '`' || c == '\\') {
                return false;
            }
        }
        return true;
    }

    /** Returns the prefix names from {@code prefixes} that are not legal in SPARQL PREFIX declarations. */
    public static List<String> invalidSparqlPrefixNames(Map<String, String> prefixes) {
        if (prefixes == null || prefixes.isEmpty()) {
            return List.of();
        }
        List<String> skipped = new ArrayList<>();
        for (Map.Entry<String, String> entry : prefixes.entrySet()) {
            String name = entry.getKey();
            String namespace = entry.getValue();
            if (!isValidSparqlPrefixName(name) || !isValidSparqlIriRef(namespace)) {
                skipped.add(name == null ? "" : name);
            }
        }
        return skipped;
    }

    public static String withPrefixes(String query, Map<String, String> prefixes) {
        if (prefixes == null || prefixes.isEmpty()) return query;
        StringBuilder prologue = new StringBuilder();
        for (Map.Entry<String, String> entry : prefixes.entrySet()) {
            String name = entry.getKey();
            String namespace = entry.getValue();
            if (!isValidSparqlPrefixName(name) || !isValidSparqlIriRef(namespace)) continue;
            String label = name.endsWith(":") ? name : name + ":";
            prologue.append("PREFIX ").append(label).append(" <")
                    .append(namespace).append(">\n");
        }
        return prologue.length() == 0 ? query : prologue + query;
    }

    /**
     * Make a SPARQL query self-contained by prepending only the {@code PREFIX} declarations from
     * {@code prefixes} that the query actually relies on without declaring itself. If {@code query}
     * already parses standalone, or does not parse even with {@code prefixes}, returns {@code query}
     * unchanged.
     */
    public static String embedMissingPrefixes(String query, Map<String, String> prefixes) {
        if (query == null || query.isBlank() || prefixes == null || prefixes.isEmpty()) {
            return query;
        }
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(RdfQueryService.class.getClassLoader());
        try {
            JenaSystem.init();
            try {
                QueryFactory.parse(new Query(), query, null, org.apache.jena.query.Syntax.syntaxSPARQL_11);
                return query;
            } catch (QueryParseException needsPrefixes) {
                // Continue to check whether supplying prefixes resolves it.
            }
            try {
                parseWithPrefixes(query, prefixes, org.apache.jena.query.Syntax.syntaxSPARQL_11);
            } catch (QueryParseException invalidEvenWithPrefixes) {
                return query;
            }
            Map<String, String> candidates = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : prefixes.entrySet()) {
                String name = entry.getKey();
                String namespace = entry.getValue();
                if (!isValidSparqlPrefixName(name) || !isValidSparqlIriRef(namespace)) {
                    continue;
                }
                String label = name.endsWith(":") ? name : name + ":";
                if (query.contains(label)) {
                    candidates.putIfAbsent(label, namespace);
                }
            }
            if (candidates.isEmpty()) {
                return query;
            }
            Map<String, String> required = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : candidates.entrySet()) {
                Map<String, String> withoutOne = new LinkedHashMap<>(candidates);
                withoutOne.remove(entry.getKey());
                try {
                    parseWithPrefixes(query, withoutOne, org.apache.jena.query.Syntax.syntaxSPARQL_11);
                } catch (QueryParseException missingPrefix) {
                    required.put(entry.getKey(), entry.getValue());
                }
            }
            if (required.isEmpty()) {
                return query;
            }
            String embedded = withPrefixes(query, required);
            try {
                QueryFactory.parse(new Query(), embedded, null, org.apache.jena.query.Syntax.syntaxSPARQL_11);
                return embedded;
            } catch (QueryParseException unexpected) {
                return query;
            }
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    /**
     * Parse {@code query} with {@code prefixes} pre-registered on the Query's prefix mapping instead of
     * pasted in front of the text, so a syntax error's "line N, column M" refers to the caller's own query
     * (a concatenated prologue of 6-30+ PREFIX lines shifted every reported line). A PREFIX declared in the
     * query still overrides a registered one. Throws {@link QueryParseException}.
     */
    public static Query parseWithPrefixes(String query, Map<String, String> prefixes,
            org.apache.jena.query.Syntax syntax) {
        Query parsed = new Query();
        org.apache.jena.shared.PrefixMapping mapping = new org.apache.jena.shared.impl.PrefixMappingImpl();
        if (prefixes != null) {
            for (Map.Entry<String, String> entry : prefixes.entrySet()) {
                String name = entry.getKey();
                String namespace = entry.getValue();
                if (name == null || namespace == null || namespace.isEmpty()) continue;
                String label = name.endsWith(":") ? name.substring(0, name.length() - 1) : name;
                try {
                    mapping.setNsPrefix(label, namespace);
                } catch (RuntimeException illegalPrefix) {
                    // an unusable prefix name is simply not offered to the query
                }
            }
        }
        parsed.setPrefixMapping(mapping);
        return QueryFactory.parse(parsed, query, null, syntax);
    }

    private static Query parse(String query, Map<String, String> prefixes) {
        try {
            return parseWithPrefixes(query, prefixes, org.apache.jena.query.Syntax.syntaxSPARQL_11);
        } catch (QueryParseException error) {
            // Blame the read-only restriction only when the text really is an UPDATE; a plain typo in a
            // SELECT must not be explained as "only read queries are accepted".
            String hint = parsesAsUpdate(withPrefixes(query, prefixes))
                    ? " (sparql_query accepts only read queries: SELECT, ASK, CONSTRUCT, or DESCRIBE.)"
                    : "";
            throw new QueryException("SPARQL query error: " + error.getMessage() + hint);
        }
    }

    private static boolean parsesAsUpdate(String text) {
        try {
            return !org.apache.jena.update.UpdateFactory.create(text).getOperations().isEmpty();
        } catch (RuntimeException notAnUpdate) {
            return false;
        }
    }

    /**
     * True if {@code query} contains a {@code SERVICE} clause anywhere in its syntax tree or
     * compiled algebra, including inside subqueries and {@code FILTER EXISTS} / {@code NOT EXISTS}
     * / {@code BIND} / {@code HAVING} expressions.
     */
    public static boolean usesService(Query query) {
        if (query == null) {
            return false;
        }
        boolean[] service = {false};
        scanElementForService(query.getQueryPattern(), service);
        if (!service[0]) {
            if (query.hasHaving()) {
                for (org.apache.jena.sparql.expr.Expr expr : query.getHavingExprs()) {
                    scanExprForService(expr, service);
                }
            }
            if (query.hasGroupBy()) {
                query.getGroupBy().getExprs().values().forEach(e -> scanExprForService(e, service));
            }
            if (query.getProject() != null) {
                query.getProject().getExprs().values().forEach(e -> scanExprForService(e, service));
            }
            if (query.hasOrderBy()) {
                for (org.apache.jena.query.SortCondition sc : query.getOrderBy()) {
                    if (sc != null) {
                        scanExprForService(sc.getExpression(), service);
                    }
                }
            }
        }
        if (!service[0]) {
            try {
                Op operation = Algebra.compile(query);
                OpWalker.walk(operation, new OpVisitorBase() {
                    @Override
                    public void visit(OpService ignored) {
                        service[0] = true;
                    }
                });
            } catch (RuntimeException ignored) {
                // Syntax-tree scan already checked the query; ARQ httpServiceAllowed=false remains active.
            }
        }
        return service[0];
    }

    private static void scanElementForService(org.apache.jena.sparql.syntax.Element element,
            boolean[] service) {
        if (element == null || service[0]) {
            return;
        }
        org.apache.jena.sparql.syntax.ElementWalker.walk(element,
                new org.apache.jena.sparql.syntax.ElementVisitorBase() {
                    @Override
                    public void visit(org.apache.jena.sparql.syntax.ElementService el) {
                        service[0] = true;
                    }

                    @Override
                    public void visit(org.apache.jena.sparql.syntax.ElementSubQuery el) {
                        if (!service[0] && el.getQuery() != null && usesService(el.getQuery())) {
                            service[0] = true;
                        }
                    }

                    @Override
                    public void visit(org.apache.jena.sparql.syntax.ElementFilter el) {
                        scanExprForService(el.getExpr(), service);
                    }

                    @Override
                    public void visit(org.apache.jena.sparql.syntax.ElementBind el) {
                        scanExprForService(el.getExpr(), service);
                    }
                });
    }

    private static void scanExprForService(org.apache.jena.sparql.expr.Expr expr, boolean[] service) {
        if (expr == null || service[0]) {
            return;
        }
        if (expr instanceof org.apache.jena.sparql.expr.ExprFunctionOp funcOp) {
            scanElementForService(funcOp.getElement(), service);
            if (!service[0] && funcOp.getGraphPattern() != null) {
                OpWalker.walk(funcOp.getGraphPattern(), new OpVisitorBase() {
                    @Override
                    public void visit(OpService ignored) {
                        service[0] = true;
                    }
                });
            }
        }
        if (expr.isFunction()) {
            for (org.apache.jena.sparql.expr.Expr arg : expr.getFunction().getArgs()) {
                scanExprForService(arg, service);
                if (service[0]) {
                    return;
                }
            }
        }
    }

    private static void rejectService(Query query) {
        if (usesService(query)) {
            throw new QueryException("SPARQL SERVICE is not allowed — sparql_query runs only over the "
                    + "local ontology and never reaches the network.");
        }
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

    /** Distinct triples tracked exactly before the count degrades to a streamed (non-distinct) tally. */
    private static final int DISTINCT_TRACK_CAP = 200_000;

    /**
     * Stream a CONSTRUCT/DESCRIBE result instead of materializing it: memory is bounded by {@code limit}
     * (plus a capped distinct-tracking set) rather than by the result size, and the work runs inside the
     * query's time budget. The shown subset is still the {@code limit} smallest triples by their string form,
     * so it is stable run-to-run. {@code count} is the exact distinct size up to {@link #DISTINCT_TRACK_CAP}
     * triples; beyond that duplicates are no longer filtered and {@code count_exact} is false.
     */
    private static Map<String, Object> graphJson(String type, java.util.Iterator<org.apache.jena.graph.Triple> triples,
            Model source, int limit) {
        int keep = Math.max(0, limit);
        java.util.Comparator<org.apache.jena.graph.Triple> byKey = Comparator.comparing(
                (org.apache.jena.graph.Triple triple) -> triple.toString());
        java.util.PriorityQueue<org.apache.jena.graph.Triple> smallest =
                new java.util.PriorityQueue<>(Math.max(1, keep + 1), byKey.reversed());
        java.util.Set<org.apache.jena.graph.Triple> seen = new java.util.HashSet<>();
        boolean exact = true;
        long total = 0;
        while (triples.hasNext()) {
            org.apache.jena.graph.Triple triple = triples.next();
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
        for (org.apache.jena.graph.Triple triple : smallest) {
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

    /** Conservative preflight used before asking a reasoner to enumerate inferred axioms. */
    static MaterializationPlan materializationPlan(OWLOntology ontology) {
        return materializationPlan(
                ontology.getClassesInSignature().size(),
                ontology.getIndividualsInSignature().size(),
                ontology.getObjectPropertiesInSignature().size(),
                ontology.getDataPropertiesInSignature().size());
    }

    static MaterializationPlan materializationPlan(long classes, long individuals,
            long objectProperties, long dataProperties) {
        if (classes < 0 || individuals < 0 || objectProperties < 0 || dataProperties < 0) {
            throw new IllegalArgumentException("materialization cardinalities must not be negative");
        }
        long properties = saturatedAdd(objectProperties, dataProperties);
        // OWLAPI's hierarchy/type generators query direct results once per signature subject; they do
        // not enumerate the Cartesian product. Property assertions ask for every individual/property
        // pair, so their reasoner work is that product. Result sizes are data-dependent and cannot be
        // estimated soundly up front (a theoretical n²·p worst case would reject ordinary sparse
        // ABoxes 0.7.0 materialized). Every admitted category therefore receives a separate actual
        // result budget during materialization rather than relying on a theoretical worst case.
        long classHierarchyEstimate = saturatedMultiply(classes, 2);
        long classAssertionEstimate = individuals;
        long propertyHierarchyEstimate = properties;
        long propertyQueryEstimate = saturatedMultiply(individuals, properties);

        boolean classHierarchy = classHierarchyEstimate <= MAX_INFERENCE_REASONER_QUERIES;
        boolean classAssertions = classAssertionEstimate <= MAX_INFERENCE_REASONER_QUERIES;
        boolean propertyHierarchy = propertyHierarchyEstimate <= MAX_INFERENCE_REASONER_QUERIES;
        boolean propertyAssertions = propertyQueryEstimate <= MAX_INFERENCE_REASONER_QUERIES;
        List<String> skipped = new ArrayList<>();
        if (!classHierarchy) skipped.add("subclass/equivalent-class hierarchy (query estimate "
                + estimate(classHierarchyEstimate) + ")");
        if (!classAssertions) skipped.add("class assertions (query estimate "
                + estimate(classAssertionEstimate) + ")");
        if (!propertyHierarchy) skipped.add("property hierarchy (query estimate "
                + estimate(propertyHierarchyEstimate) + ")");
        if (!propertyAssertions) skipped.add("property assertions (query estimate "
                + estimate(propertyQueryEstimate) + ")");
        String note = skipped.isEmpty() ? null
                : "Some inferred categories were skipped before materialization because conservative "
                        + "cardinality estimates exceeded memory budgets: "
                        + String.join("; ", skipped) + ". Targeted reasoner tools remain available.";
        return new MaterializationPlan(classHierarchy, classAssertions,
                propertyHierarchy, propertyAssertions, note);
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

    private static String materializeInferredCategories(OWLOntologyManager manager,
            OWLOntology isolated, OWLReasoner reasoner, MaterializationPlan plan,
            MaterializationBudgets budgets) {
        List<String> notes = new ArrayList<>();
        if (plan.classHierarchy()) {
            ResultBudget budget = new ResultBudget(budgets.classHierarchy());
            addNote(notes, materializeCategory(manager, isolated, reasoner,
                    "subclass/equivalent-class hierarchy", budgets.classHierarchy(), List.of(
                            new BudgetedSubClassGenerator(budget),
                            new BudgetedEquivalentClassGenerator(budget))));
        }
        if (plan.classAssertions()) {
            ResultBudget budget = new ResultBudget(budgets.classAssertions());
            addNote(notes, materializeCategory(manager, isolated, reasoner,
                    "class assertions", budgets.classAssertions(),
                    List.of(new BudgetedClassAssertionGenerator(budget))));
        }
        if (plan.propertyHierarchy()) {
            ResultBudget budget = new ResultBudget(budgets.propertyHierarchy());
            addNote(notes, materializeCategory(manager, isolated, reasoner,
                    "property hierarchy", budgets.propertyHierarchy(), List.of(
                            new BudgetedSubObjectPropertyGenerator(budget),
                            new BudgetedSubDataPropertyGenerator(budget))));
        }
        if (plan.propertyAssertions()) {
            addNote(notes, materializePropertyAssertions(manager, isolated, reasoner,
                    budgets.propertyAssertions()));
        }
        return notes.isEmpty() ? null : String.join(" ", notes);
    }

    private static String materializeCategory(OWLOntologyManager manager,
            OWLOntology isolated, OWLReasoner reasoner, String category, long budget,
            List<InferredAxiomGenerator<? extends OWLAxiom>> generators) {
        Set<OWLAxiom> results = new HashSet<>();
        List<String> failures = new ArrayList<>();
        for (InferredAxiomGenerator<? extends OWLAxiom> generator : generators) {
            try {
                results.addAll(generator.createAxioms(manager.getOWLDataFactory(), reasoner));
            } catch (ResultBudgetExceeded exceeded) {
                // The budget bounds the whole category: drop it atomically rather than keep a
                // partial graph whose missing remainder is unpredictable.
                return categoryBudgetNote(category, budget);
            } catch (Exception failure) {
                // Match OWLAPI fillOntology's per-generator containment: one unanswerable
                // enumeration (e.g. ELK's data-property hierarchy) must not discard the sibling
                // generator's answered axioms, which 0.7.0 kept.
                failures.add(generator.getLabel() + " — " + failure.getClass().getSimpleName()
                        + ": " + message(failure));
            }
        }
        addReferenceCompatibleAxioms(manager, isolated, results);
        return failures.isEmpty() ? null : categoryFailureNote(category, failures);
    }

    private static void addNote(List<String> notes, String note) {
        if (note != null) notes.add(note);
    }

    /**
     * Materializes inferred property assertions exactly like OWLAPI's
     * {@code InferredPropertyAssertionGenerator}, but drops the whole category and reports a
     * truncation note once the ACTUAL number of inferred assertions exceeds
     * {@link #MAX_INFERRED_AXIOMS_PER_CATEGORY}. Result sizes are data-dependent, so this is the
     * earliest point at which a sound memory bound can be enforced without rejecting ordinary
     * sparse ABoxes whose theoretical worst case is large.
     *
     * @return a truncation note when the category was dropped, otherwise {@code null}
     */
    static String materializePropertyAssertions(OWLOntologyManager manager,
            OWLOntology isolated, OWLReasoner reasoner, long budget) {
        OWLDataFactory dataFactory = manager.getOWLDataFactory();
        OWLOntology root = reasoner.getRootOntology();
        Set<OWLNamedIndividual> processed = new HashSet<>();
        Set<OWLAxiom> results = new BoundedAxiomSet<>(new ResultBudget(budget));
        try {
            for (OWLOntology ontology : root.getImportsClosure()) {
                for (OWLNamedIndividual individual : ontology.getIndividualsInSignature()) {
                    if (!processed.add(individual)) continue;
                    for (OWLObjectProperty property
                            : root.getObjectPropertiesInSignature(Imports.INCLUDED)) {
                        for (OWLNamedIndividual value : reasoner
                                .getObjectPropertyValues(individual, property).getFlattened()) {
                            results.add(dataFactory.getOWLObjectPropertyAssertionAxiom(
                                    property, individual, value));
                        }
                    }
                    for (OWLDataProperty property
                            : root.getDataPropertiesInSignature(Imports.INCLUDED)) {
                        for (OWLLiteral value
                                : reasoner.getDataPropertyValues(individual, property)) {
                            results.add(dataFactory.getOWLDataPropertyAssertionAxiom(
                                    property, individual, value));
                        }
                    }
                }
            }
        } catch (ResultBudgetExceeded exceeded) {
            return propertyAssertionTruncationNote(budget);
        } catch (Exception failure) {
            // OWLAPI's InferredOntologyGenerator.fillOntology contains each generator's failure so
            // one unsupported query (e.g. ELK's getObjectPropertyValues) or an inconsistent
            // ontology cannot take down the other inferred categories. Match that containment, but
            // report the dropped category instead of 0.7.0's silent skip.
            return "Some inferred categories were dropped during materialization because the "
                    + "active reasoner could not enumerate them: property assertions ("
                    + failure.getClass().getSimpleName() + ": " + message(failure)
                    + "). Targeted reasoner tools remain available.";
        }
        addReferenceCompatibleAxioms(manager, isolated, results);
        return null;
    }

    /** Match OWLAPI fillOntology's annotation-insensitive already-present check. */
    private static void addReferenceCompatibleAxioms(OWLOntologyManager manager,
            OWLOntology isolated, Set<? extends OWLAxiom> results) {
        Set<OWLAxiom> additions = new HashSet<>();
        for (OWLAxiom axiom : results) {
            if (!isolated.containsAxiom(axiom, Imports.INCLUDED,
                    AxiomAnnotations.IGNORE_AXIOM_ANNOTATIONS)) {
                additions.add(axiom);
            }
        }
        manager.addAxioms(isolated, additions);
    }

    private static String propertyAssertionTruncationNote(long budget) {
        return "Some inferred categories were dropped during materialization because they exceeded "
                + "memory budgets: property assertions (more than " + budget
                + " inferred assertions). Targeted reasoner tools remain available.";
    }

    private static String categoryBudgetNote(String category, long budget) {
        return "Some inferred categories were dropped during materialization because they exceeded "
                + "memory budgets: " + category + " (more than " + budget
                + " inferred axioms). Targeted reasoner tools remain available.";
    }

    private static String categoryFailureNote(String category, List<String> failures) {
        return "Some inferred categories were dropped during materialization because the "
                + "active reasoner could not fully enumerate them: " + category + " ("
                + String.join("; ", failures)
                + "); axioms the reasoner did answer were kept. "
                + "Targeted reasoner tools remain available.";
    }

    private static String combineNotes(String first, String second) {
        if (first == null) return second;
        if (second == null) return first;
        return first + " " + second;
    }

    record MaterializationPlan(boolean classHierarchy, boolean classAssertions,
            boolean propertyHierarchy, boolean propertyAssertions, String note) { }

    @FunctionalInterface
    private interface EntitySource<E extends OWLEntity> {
        Set<E> entities(OWLOntology ontology);
    }

    @FunctionalInterface
    private interface EntityAxiomAdder<E extends OWLEntity, A extends OWLAxiom> {
        void add(E entity, Set<A> results);
    }

    private static <E extends OWLEntity, A extends OWLAxiom> Set<A> createBudgetedAxioms(
            OWLReasoner reasoner, ResultBudget budget, EntitySource<E> source,
            EntityAxiomAdder<E, A> adder) {
        long checkpoint = budget.checkpoint();
        Set<E> processed = new HashSet<>();
        Set<A> results = new BoundedAxiomSet<>(budget);
        try {
            for (OWLOntology ontology : reasoner.getRootOntology().getImportsClosure()) {
                for (E entity : source.entities(ontology)) {
                    if (processed.add(entity)) adder.add(entity, results);
                }
            }
            return results;
        } catch (ResultBudgetExceeded exceeded) {
            // The caller drops the whole category, so no later generator may reuse this budget.
            throw exceeded;
        } catch (RuntimeException | Error failure) {
            // createAxioms discards this generator's partial set when it fails. Its tentative
            // claims must be discarded with it or a later successful sibling can spuriously
            // overflow even though the category's retained result set is within budget.
            budget.restore(checkpoint);
            throw failure;
        }
    }

    private static final class BudgetedSubClassGenerator
            extends InferredSubClassAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedSubClassGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLSubClassOfAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class BudgetedEquivalentClassGenerator
            extends InferredEquivalentClassAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedEquivalentClassGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLEquivalentClassesAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class BudgetedClassAssertionGenerator
            extends InferredClassAssertionAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedClassAssertionGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLClassAssertionAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class BudgetedSubObjectPropertyGenerator
            extends InferredSubObjectPropertyAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedSubObjectPropertyGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLSubObjectPropertyOfAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class BudgetedSubDataPropertyGenerator
            extends InferredSubDataPropertyAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedSubDataPropertyGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLSubDataPropertyOfAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class ResultBudget {
        private final long limit;
        private long used;

        private ResultBudget(long limit) {
            if (limit < 0) {
                throw new IllegalArgumentException("materialization budget must not be negative");
            }
            this.limit = limit;
        }

        private void claim() {
            if (used >= limit) throw new ResultBudgetExceeded();
            used++;
        }

        private long checkpoint() {
            return used;
        }

        private void restore(long checkpoint) {
            if (checkpoint < 0 || checkpoint > used) {
                throw new IllegalArgumentException("invalid materialization budget checkpoint");
            }
            used = checkpoint;
        }
    }

    private static final class ResultBudgetExceeded extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static final class BoundedAxiomSet<A extends OWLAxiom> extends AbstractSet<A> {
        private final Set<A> delegate = new HashSet<>();
        private final ResultBudget budget;

        private BoundedAxiomSet(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public boolean add(A axiom) {
            if (delegate.contains(axiom)) return false;
            budget.claim();
            return delegate.add(axiom);
        }

        @Override
        public Iterator<A> iterator() {
            return delegate.iterator();
        }

        @Override
        public int size() {
            return delegate.size();
        }
    }

    private static long saturatedMultiply(long left, long right) {
        if (left == 0 || right == 0) return 0;
        return left > Long.MAX_VALUE / right ? Long.MAX_VALUE : left * right;
    }

    private static long saturatedAdd(long left, long right) {
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private static String estimate(long value) {
        return value == Long.MAX_VALUE ? ">=" + Long.MAX_VALUE : Long.toString(value);
    }

    private static OWLOntologyManager createManager() {
        return OwlManagers.create();
    }

    private static String message(Throwable error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
