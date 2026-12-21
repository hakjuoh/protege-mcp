package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.apache.jena.graph.Node;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QueryParseException;
import org.apache.jena.query.SortCondition;
import org.apache.jena.query.Syntax;
import org.apache.jena.shared.PrefixMapping;
import org.apache.jena.shared.impl.PrefixMappingImpl;
import org.apache.jena.sparql.algebra.Algebra;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.algebra.OpVisitorBase;
import org.apache.jena.sparql.algebra.OpWalker;
import org.apache.jena.sparql.algebra.op.OpAssign;
import org.apache.jena.sparql.algebra.op.OpBGP;
import org.apache.jena.sparql.algebra.op.OpExtend;
import org.apache.jena.sparql.algebra.op.OpFilter;
import org.apache.jena.sparql.algebra.op.OpGraph;
import org.apache.jena.sparql.algebra.op.OpGroup;
import org.apache.jena.sparql.algebra.op.OpLeftJoin;
import org.apache.jena.sparql.algebra.op.OpOrder;
import org.apache.jena.sparql.algebra.op.OpPath;
import org.apache.jena.sparql.algebra.op.OpQuad;
import org.apache.jena.sparql.algebra.op.OpQuadBlock;
import org.apache.jena.sparql.algebra.op.OpQuadPattern;
import org.apache.jena.sparql.algebra.op.OpService;
import org.apache.jena.sparql.algebra.op.OpTable;
import org.apache.jena.sparql.algebra.op.OpTriple;
import org.apache.jena.sparql.core.Quad;
import org.apache.jena.sparql.core.TriplePath;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.core.VarExprList;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.expr.Expr;
import org.apache.jena.sparql.expr.ExprAggregator;
import org.apache.jena.sparql.expr.ExprFunctionOp;
import org.apache.jena.sparql.expr.ExprList;
import org.apache.jena.sparql.expr.NodeValue;
import org.apache.jena.sparql.path.P_NegPropSet;
import org.apache.jena.sparql.path.P_Path0;
import org.apache.jena.sparql.path.P_Path1;
import org.apache.jena.sparql.path.P_Path2;
import org.apache.jena.sparql.path.Path;
import org.apache.jena.sparql.syntax.Element;
import org.apache.jena.sparql.syntax.ElementBind;
import org.apache.jena.sparql.syntax.ElementFilter;
import org.apache.jena.sparql.syntax.ElementService;
import org.apache.jena.sparql.syntax.ElementSubQuery;
import org.apache.jena.sparql.syntax.ElementVisitorBase;
import org.apache.jena.sparql.syntax.ElementWalker;
import org.apache.jena.sys.JenaSystem;
import org.apache.jena.update.UpdateFactory;

/**
 * Shared SPARQL 1.1 prefix validation, parsing, {@code SERVICE} rejection, and static algebra
 * inspection used across plugin and headless query tools.
 */
public final class SparqlInspector {

    public static final String RDF_NS = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";
    public static final String RDFS_NS = "http://www.w3.org/2000/01/rdf-schema#";
    public static final String OWL_NS = "http://www.w3.org/2002/07/owl#";
    public static final String XSD_NS = "http://www.w3.org/2001/XMLSchema#";

    private static final String RDF_TYPE = RDF_NS + "type";
    private static final String RDFS_SUBCLASS_OF = RDFS_NS + "subClassOf";
    private static final String OWL_EQUIVALENT_CLASS = OWL_NS + "equivalentClass";
    private static final String OWL_DISJOINT_WITH = OWL_NS + "disjointWith";

    private static final Pattern SPARQL_PN_PREFIX = Pattern.compile(
            "\\p{L}(?:[\\p{L}\\p{N}_.\\-\\u00B7]*[\\p{L}\\p{N}_\\-\\u00B7])?");

    private SparqlInspector() {
    }

    /** Static parse and algebra inspection result for a SPARQL query. */
    public record Inspection(
            boolean valid,
            String error,
            boolean isUpdate,
            String queryType,
            boolean usesService,
            List<String> vars,
            List<String> referencedIris,
            List<String> referencedPredicates,
            List<String> referencedClasses) {

        public Inspection {
            vars = vars == null ? List.of() : List.copyOf(vars);
            referencedIris = referencedIris == null ? List.of() : List.copyOf(referencedIris);
            referencedPredicates = referencedPredicates == null
                    ? List.of() : List.copyOf(referencedPredicates);
            referencedClasses = referencedClasses == null
                    ? List.of() : List.copyOf(referencedClasses);
        }

        /** True when the query is a valid read form without any {@code SERVICE} clause. */
        public boolean executable() {
            return valid && !isUpdate && !usesService
                    && ("SELECT".equals(queryType)
                            || "ASK".equals(queryType)
                            || "CONSTRUCT".equals(queryType)
                            || "DESCRIBE".equals(queryType));
        }
    }

    /** True if {@code iri} belongs to the standard RDF, RDFS, OWL, or XSD built-in namespaces. */
    public static boolean isBuiltinNamespace(String iri) {
        if (iri == null) {
            return false;
        }
        return iri.startsWith(RDF_NS) || iri.startsWith(RDFS_NS)
                || iri.startsWith(OWL_NS) || iri.startsWith(XSD_NS);
    }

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
        return withJena(() -> {
            try {
                QueryFactory.parse(new Query(), query, null, Syntax.syntaxSPARQL_11);
                return query;
            } catch (QueryParseException needsPrefixes) {
                // Continue to check whether supplying prefixes resolves it.
            }
            try {
                parseWithPrefixesUnlocked(query, prefixes, Syntax.syntaxSPARQL_11);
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
                    parseWithPrefixesUnlocked(query, withoutOne, Syntax.syntaxSPARQL_11);
                } catch (QueryParseException missingPrefix) {
                    required.put(entry.getKey(), entry.getValue());
                }
            }
            if (required.isEmpty()) {
                return query;
            }
            String embedded = withPrefixes(query, required);
            try {
                QueryFactory.parse(new Query(), embedded, null, Syntax.syntaxSPARQL_11);
                return embedded;
            } catch (QueryParseException unexpected) {
                return query;
            }
        });
    }

    /**
     * Parse {@code query} with {@code prefixes} pre-registered on the Query's prefix mapping instead of
     * pasted in front of the text, so a syntax error's "line N, column M" refers to the caller's own query
     * (a concatenated prologue of 6-30+ PREFIX lines shifted every reported line). A PREFIX declared in the
     * query still overrides a registered one. Throws {@link QueryParseException}.
     */
    public static Query parseWithPrefixes(String query, Map<String, String> prefixes, Syntax syntax) {
        return withJena(() -> parseWithPrefixesUnlocked(query, prefixes, syntax));
    }

    private static Query parseWithPrefixesUnlocked(String query, Map<String, String> prefixes,
            Syntax syntax) {
        Query parsed = new Query();
        PrefixMapping mapping = new PrefixMappingImpl();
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

    /**
     * Parses a SPARQL 1.1 read query with {@code prefixes} registered, throwing
     * {@link RdfQueryService.QueryException} on syntax errors (with an update-specific hint only
     * when the text parses as a non-empty SPARQL UPDATE).
     */
    public static Query parse(String query, Map<String, String> prefixes) {
        return withJena(() -> {
            try {
                return parseWithPrefixesUnlocked(query, prefixes, Syntax.syntaxSPARQL_11);
            } catch (QueryParseException error) {
                // Blame the read-only restriction only when the text really is an UPDATE; a plain typo in a
                // SELECT must not be explained as "only read queries are accepted".
                String hint = parsesAsUpdateUnlocked(withPrefixes(query, prefixes))
                        ? " (sparql_query accepts only read queries: SELECT, ASK, CONSTRUCT, or DESCRIBE.)"
                        : "";
                throw new RdfQueryService.QueryException("SPARQL query error: " + error.getMessage() + hint);
            }
        });
    }

    /** True if {@code text} parses as a SPARQL UPDATE request containing at least one operation. */
    public static boolean parsesAsUpdate(String text) {
        if (text == null) {
            return false;
        }
        return withJena(() -> parsesAsUpdateUnlocked(text));
    }

    private static boolean parsesAsUpdateUnlocked(String text) {
        if (text == null) {
            return false;
        }
        try {
            // An empty / prefix-only / comment-only body parses as a valid UpdateRequest with zero
            // operations; that is not really an UPDATE, so report it as a parse error instead.
            return !UpdateFactory.create(text).getOperations().isEmpty();
        } catch (RuntimeException notAnUpdate) {
            return false;
        }
    }

    /**
     * True if {@code query} contains a {@code SERVICE} clause anywhere in its syntax tree or
     * compiled algebra, including inside subqueries and {@code FILTER EXISTS} / {@code NOT EXISTS}
     * / {@code BIND} / {@code HAVING} / {@code GROUP BY} / {@code SELECT} / {@code ORDER BY}
     * expressions.
     */
    public static boolean usesService(Query query) {
        if (query == null) {
            return false;
        }
        boolean[] service = {false};
        scanElementForService(query.getQueryPattern(), service);
        if (!service[0]) {
            if (query.hasHaving()) {
                for (Expr expr : query.getHavingExprs()) {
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
                for (SortCondition sc : query.getOrderBy()) {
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

    private static void scanElementForService(Element element, boolean[] service) {
        if (element == null || service[0]) {
            return;
        }
        ElementWalker.walk(element, new ElementVisitorBase() {
            @Override
            public void visit(ElementService el) {
                service[0] = true;
            }

            @Override
            public void visit(ElementSubQuery el) {
                if (!service[0] && el.getQuery() != null && usesService(el.getQuery())) {
                    service[0] = true;
                }
            }

            @Override
            public void visit(ElementFilter el) {
                scanExprForService(el.getExpr(), service);
            }

            @Override
            public void visit(ElementBind el) {
                scanExprForService(el.getExpr(), service);
            }
        });
    }

    private static void scanExprForService(Expr expr, boolean[] service) {
        if (expr == null || service[0]) {
            return;
        }
        if (expr instanceof ExprFunctionOp funcOp) {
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
            for (Expr arg : expr.getFunction().getArgs()) {
                scanExprForService(arg, service);
                if (service[0]) {
                    return;
                }
            }
        }
    }

    /** Throws {@link RdfQueryService.QueryException} if {@code query} uses {@code SERVICE}. */
    public static void rejectService(Query query) {
        if (usesService(query)) {
            throw new RdfQueryService.QueryException("SPARQL SERVICE is not allowed — sparql_query runs only over the "
                    + "local ontology and never reaches the network.");
        }
    }

    /**
     * Parses {@code query} as SPARQL 1.1 with {@code prefixes} pre-registered (preserving original
     * line/column positions in syntax errors) and returns its query form, projected variables,
     * {@code SERVICE} usage, and non-built-in referenced IRIs, predicates, and classes.
     */
    public static Inspection inspect(String query, Map<String, String> prefixes) {
        String raw = query == null ? "" : query;
        return withJena(() -> {
            Query parsed;
            try {
                parsed = parseWithPrefixesUnlocked(raw, prefixes, Syntax.syntaxSPARQL_11);
            } catch (QueryParseException parseError) {
                boolean update = parsesAsUpdateUnlocked(withPrefixes(raw, prefixes));
                if (update) {
                    return new Inspection(true, null, true, "UPDATE", false,
                            List.of(), List.of(), List.of(), List.of());
                }
                return new Inspection(false, parseError.getMessage(), false, null, false,
                        List.of(), List.of(), List.of(), List.of());
            }
            String type = queryType(parsed);
            List<String> vars = parsed.isSelectType()
                    ? new ArrayList<>(parsed.getResultVars())
                    : List.of();
            AlgebraCollector collector = new AlgebraCollector(usesService(parsed));
            collector.collect(parsed);
            return new Inspection(
                    true,
                    null,
                    false,
                    type,
                    collector.usesService,
                    vars,
                    filterNonBuiltins(collector.iris),
                    filterNonBuiltins(collector.predicates),
                    filterNonBuiltins(collector.classes));
        });
    }

    private static String queryType(Query query) {
        if (query.isSelectType()) return "SELECT";
        if (query.isAskType()) return "ASK";
        if (query.isConstructType()) return "CONSTRUCT";
        if (query.isDescribeType()) return "DESCRIBE";
        return "UNKNOWN";
    }

    private static final class AlgebraCollector {
        private boolean usesService;
        private final Set<String> iris = new LinkedHashSet<>();
        private final Set<String> predicates = new LinkedHashSet<>();
        private final Set<String> classes = new LinkedHashSet<>();

        private AlgebraCollector(boolean usesService) {
            this.usesService = usesService;
        }

        private void collect(Query query) {
            try {
                walk(Algebra.compile(query));
            } catch (RuntimeException degraded) {
                // An exotic query whose algebra cannot be compiled: keep already-collected results
                // and let execution-time guards remain authoritative.
            }
            // DESCRIBE targets and CONSTRUCT templates live outside the WHERE-clause algebra (a bare
            // 'DESCRIBE ex:Thing' compiles to no graph pattern at all), so fold them in from the query.
            try {
                if (query.isDescribeType() && query.getResultURIs() != null) {
                    for (Node node : query.getResultURIs()) {
                        addUri(iris, node);
                    }
                }
                if (query.isConstructType() && query.getConstructTemplate() != null) {
                    for (Triple triple : query.getConstructTemplate().getTriples()) {
                        collectTriple(triple.getSubject(), triple.getPredicate(), triple.getObject());
                    }
                }
            } catch (RuntimeException degraded) {
                // Best effort: skip malformed template/DESCRIBE entries rather than fail inspection.
            }
        }

        private void walk(Op op) {
            if (op == null) {
                return;
            }
            OpWalker.walk(op, new OpVisitorBase() {
                @Override
                public void visit(OpBGP opBGP) {
                    for (Triple t : opBGP.getPattern()) {
                        collectTriple(t.getSubject(), t.getPredicate(), t.getObject());
                    }
                }

                @Override
                public void visit(OpTriple opTriple) {
                    Triple t = opTriple.getTriple();
                    collectTriple(t.getSubject(), t.getPredicate(), t.getObject());
                }

                @Override
                public void visit(OpQuad opQuad) {
                    collectQuad(opQuad.getQuad());
                }

                @Override
                public void visit(OpQuadPattern opQuadPattern) {
                    addGraphUri(opQuadPattern.getGraphNode());
                    for (Triple t : opQuadPattern.getBasicPattern()) {
                        collectTriple(t.getSubject(), t.getPredicate(), t.getObject());
                    }
                }

                @Override
                public void visit(OpQuadBlock opQuadBlock) {
                    for (Quad q : opQuadBlock.getPattern()) {
                        collectQuad(q);
                    }
                }

                @Override
                public void visit(OpPath opPath) {
                    TriplePath tp = opPath.getTriplePath();
                    if (tp.isTriple()) {
                        collectTriple(tp.getSubject(), tp.getPredicate(), tp.getObject());
                        return;
                    }
                    addUri(iris, tp.getSubject());
                    addUri(iris, tp.getObject());
                    if (tp.getPath() != null) {
                        Set<String> pathPreds = new LinkedHashSet<>();
                        collectPathLinks(tp.getPath(), pathPreds);
                        iris.addAll(pathPreds);
                        predicates.addAll(pathPreds);
                        classifyPathEndpoints(tp.getSubject(), pathPreds, tp.getObject());
                    }
                }

                @Override
                public void visit(OpGraph opGraph) {
                    addGraphUri(opGraph.getNode());
                }

                @Override
                public void visit(OpTable opTable) {
                    if (opTable.getTable() == null) {
                        return;
                    }
                    Iterator<Binding> rows = opTable.getTable().rows();
                    while (rows.hasNext()) {
                        Binding row = rows.next();
                        Iterator<Var> vars = row.vars();
                        while (vars.hasNext()) {
                            addUri(iris, row.get(vars.next()));
                        }
                    }
                }

                @Override
                public void visit(OpFilter opFilter) {
                    collectExprList(opFilter.getExprs());
                }

                @Override
                public void visit(OpLeftJoin opLeftJoin) {
                    collectExprList(opLeftJoin.getExprs());
                }

                @Override
                public void visit(OpExtend opExtend) {
                    collectVarExprList(opExtend.getVarExprList());
                }

                @Override
                public void visit(OpAssign opAssign) {
                    collectVarExprList(opAssign.getVarExprList());
                }

                @Override
                public void visit(OpGroup opGroup) {
                    collectVarExprList(opGroup.getGroupVars());
                    if (opGroup.getAggregators() != null) {
                        for (ExprAggregator agg : opGroup.getAggregators()) {
                            if (agg != null && agg.getAggregator() != null) {
                                collectExprList(agg.getAggregator().getExprList());
                            }
                        }
                    }
                }

                @Override
                public void visit(OpOrder opOrder) {
                    if (opOrder.getConditions() != null) {
                        for (SortCondition sc : opOrder.getConditions()) {
                            if (sc != null) {
                                collectExpr(sc.getExpression());
                            }
                        }
                    }
                }

                @Override
                public void visit(OpService ignored) {
                    usesService = true;
                }
            });
        }

        private void collectQuad(Quad quad) {
            addGraphUri(quad.getGraph());
            collectTriple(quad.getSubject(), quad.getPredicate(), quad.getObject());
        }

        private void collectTriple(Node subject, Node predicate, Node object) {
            addUri(iris, subject);
            addUri(iris, predicate);
            addUri(iris, object);
            addUri(predicates, predicate);
            if (predicate != null && predicate.isURI()) {
                String predUri = predicate.getURI();
                if (RDF_TYPE.equals(predUri)) {
                    addUri(classes, object);
                } else if (RDFS_SUBCLASS_OF.equals(predUri)
                        || OWL_EQUIVALENT_CLASS.equals(predUri)
                        || OWL_DISJOINT_WITH.equals(predUri)) {
                    addUri(classes, subject);
                    addUri(classes, object);
                }
            }
        }

        private void classifyPathEndpoints(Node subject, Set<String> pathPreds, Node object) {
            if (pathPreds.isEmpty()) {
                return;
            }
            boolean allClassLinks = true;
            boolean allSubClassOf = true;
            for (String pred : pathPreds) {
                if (!RDF_TYPE.equals(pred) && !RDFS_SUBCLASS_OF.equals(pred)) {
                    allClassLinks = false;
                }
                if (!RDFS_SUBCLASS_OF.equals(pred)) {
                    allSubClassOf = false;
                }
            }
            if (allClassLinks) {
                addUri(classes, object);
            }
            if (allSubClassOf) {
                addUri(classes, subject);
            }
        }

        private void collectExprList(ExprList exprs) {
            if (exprs == null) {
                return;
            }
            for (Expr expr : exprs) {
                collectExpr(expr);
            }
        }

        private void collectVarExprList(VarExprList vel) {
            if (vel == null) {
                return;
            }
            for (Expr expr : vel.getExprs().values()) {
                collectExpr(expr);
            }
        }

        private void collectExpr(Expr expr) {
            if (expr == null) {
                return;
            }
            if (expr.isConstant()) {
                NodeValue constant = expr.getConstant();
                if (constant != null && constant.isIRI()) {
                    addUri(iris, constant.asNode());
                }
                return;
            }
            if (expr instanceof ExprFunctionOp funcOp && funcOp.getGraphPattern() != null) {
                walk(funcOp.getGraphPattern());
            }
            if (expr.isFunction()) {
                for (Expr arg : expr.getFunction().getArgs()) {
                    collectExpr(arg);
                }
            }
        }

        private void addGraphUri(Node graphNode) {
            if (graphNode != null && graphNode.isURI()
                    && !Quad.isDefaultGraph(graphNode) && !Quad.isUnionGraph(graphNode)) {
                iris.add(graphNode.getURI());
            }
        }
    }

    private static void addUri(Set<String> out, Node node) {
        if (node != null && node.isURI()) {
            out.add(node.getURI());
        }
    }

    /** Collect predicate IRIs out of a property path (best effort; never throws). */
    private static void collectPathLinks(Path path, Set<String> out) {
        try {
            if (path instanceof P_Path0 path0) {
                addUri(out, path0.getNode());
            } else if (path instanceof P_Path1 path1) {
                collectPathLinks(path1.getSubPath(), out);
            } else if (path instanceof P_Path2 path2) {
                collectPathLinks(path2.getLeft(), out);
                collectPathLinks(path2.getRight(), out);
            } else if (path instanceof P_NegPropSet negPropSet) {
                for (P_Path0 node : negPropSet.getNodes()) {
                    collectPathLinks(node, out);
                }
            }
        } catch (RuntimeException degraded) {
            // Unknown path shape: skip its predicates rather than fail inspection.
        }
    }

    private static List<String> filterNonBuiltins(Set<String> raw) {
        if (raw.isEmpty()) {
            return List.of();
        }
        List<String> filtered = new ArrayList<>();
        for (String iri : raw) {
            if (!isBuiltinNamespace(iri)) {
                filtered.add(iri);
            }
        }
        return filtered;
    }

    static <T> T withJena(Supplier<T> action) {
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(SparqlInspector.class.getClassLoader());
        try {
            JenaSystem.init();
            return action.get();
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }
}
