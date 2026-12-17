package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.apache.jena.graph.Node;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QueryParseException;
import org.apache.jena.query.Syntax;
import org.apache.jena.sparql.core.TriplePath;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.path.P_Alt;
import org.apache.jena.sparql.path.P_Inverse;
import org.apache.jena.sparql.path.P_Link;
import org.apache.jena.sparql.path.P_Mod;
import org.apache.jena.sparql.path.P_NegPropSet;
import org.apache.jena.sparql.path.P_OneOrMore1;
import org.apache.jena.sparql.path.P_OneOrMoreN;
import org.apache.jena.sparql.path.P_ReverseLink;
import org.apache.jena.sparql.path.P_Seq;
import org.apache.jena.sparql.path.P_Shortest;
import org.apache.jena.sparql.path.P_ZeroOrMore1;
import org.apache.jena.sparql.path.P_ZeroOrMoreN;
import org.apache.jena.sparql.path.P_ZeroOrOne;
import org.apache.jena.sparql.path.Path;
import org.apache.jena.sparql.path.PathVisitorBase;
import org.apache.jena.sparql.syntax.ElementData;
import org.apache.jena.sparql.syntax.ElementPathBlock;
import org.apache.jena.sparql.syntax.ElementService;
import org.apache.jena.sparql.syntax.ElementTriplesBlock;
import org.apache.jena.sparql.syntax.ElementVisitorBase;
import org.apache.jena.sparql.syntax.ElementWalker;
import org.apache.jena.update.UpdateFactory;
import org.apache.jena.update.UpdateRequest;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Protégé-free SPARQL authoring, validation, and execution service backing {@code sparql_schema},
 * {@code sparql_validate}, and {@code sparql_query} in headless stdio sessions.
 */
public final class HeadlessSparqlService {

    private static final String[] STANDARD_BUILTINS = {
            "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
            "http://www.w3.org/2000/01/rdf-schema#",
            "http://www.w3.org/2002/07/owl#",
            "http://www.w3.org/2001/XMLSchema#"
    };

    private HeadlessSparqlService() {
    }

    /** Implement {@code sparql_schema} against an in-memory closure. */
    public static Map<String, Object> sparqlSchema(OWLOntology active, Set<OWLOntology> closure,
            String keyword, int limit, boolean includeImports, boolean includeIndividuals,
            boolean includeExamples) {
        Set<OWLOntology> scope = includeImports ? closure : Set.of(active);
        Map<String, String> prefixes = HeadlessEntitySupport.prefixes(active);
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim().toLowerCase(Locale.ROOT);
        int max = Math.max(0, limit);

        Set<OWLClass> classes = new LinkedHashSet<>();
        Set<OWLObjectProperty> objProps = new LinkedHashSet<>();
        Set<OWLDataProperty> dataProps = new LinkedHashSet<>();
        Set<OWLNamedIndividual> individuals = new LinkedHashSet<>();
        Set<OWLDatatype> datatypes = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            classes.addAll(ont.getClassesInSignature());
            objProps.addAll(ont.getObjectPropertiesInSignature());
            dataProps.addAll(ont.getDataPropertiesInSignature());
            if (includeIndividuals) {
                individuals.addAll(ont.getIndividualsInSignature());
            }
            datatypes.addAll(ont.getDatatypesInSignature());
        }

        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("classes", classes.size());
        counts.put("object_properties", objProps.size());
        counts.put("data_properties", dataProps.size());
        counts.put("individuals", individuals.size());
        counts.put("datatypes", datatypes.size());

        ListResult classRes = filterAndBuild(classes, closure, prefixes, kw, max,
                e -> termEntry(e, closure, prefixes));
        ListResult objRes = filterAndBuild(objProps, closure, prefixes, kw, max, e -> {
            Map<String, Object> m = termEntry(e, closure, prefixes);
            OWLObjectProperty op = e.asOWLObjectProperty();
            m.put("domains", termRefs(EntitySearcher.getDomains(op, scope), closure, prefixes));
            m.put("ranges", termRefs(EntitySearcher.getRanges(op, scope), closure, prefixes));
            return m;
        });
        ListResult dataRes = filterAndBuild(dataProps, closure, prefixes, kw, max, e -> {
            Map<String, Object> m = termEntry(e, closure, prefixes);
            OWLDataProperty dp = e.asOWLDataProperty();
            m.put("domains", termRefs(EntitySearcher.getDomains(dp, scope), closure, prefixes));
            m.put("ranges", termRefs(EntitySearcher.getRanges(dp, scope), closure, prefixes));
            return m;
        });
        ListResult indRes = includeIndividuals
                ? filterAndBuild(individuals, closure, prefixes, kw, max, e -> {
                    Map<String, Object> m = termEntry(e, closure, prefixes);
                    OWLNamedIndividual ind = e.asOWLNamedIndividual();
                    m.put("types", termRefs(EntitySearcher.getTypes(ind, scope), closure, prefixes));
                    return m;
                })
                : new ListResult(List.of(), 0);
        ListResult dtRes = filterAndBuild(datatypes, closure, prefixes, kw, max,
                e -> termEntry(e, closure, prefixes));

        Map<String, Integer> truncated = new LinkedHashMap<>();
        putTruncated(truncated, "classes", classRes);
        putTruncated(truncated, "object_properties", objRes);
        putTruncated(truncated, "data_properties", dataRes);
        if (includeIndividuals) {
            putTruncated(truncated, "individuals", indRes);
        }
        putTruncated(truncated, "datatypes", dtRes);

        OWLOntologyID oid = active.getOntologyID();
        Map<String, Object> activeJson = new LinkedHashMap<>();
        activeJson.put("ontology_iri", oid.getOntologyIRI().isPresent()
                ? oid.getOntologyIRI().get().toString() : null);
        activeJson.put("version_iri", oid.getVersionIRI().isPresent()
                ? oid.getVersionIRI().get().toString() : null);
        activeJson.put("scope", includeImports ? "imports_closure" : "active");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("active_ontology", activeJson);
        out.put("counts", counts);
        if (kw != null) {
            Map<String, Integer> matched = new LinkedHashMap<>();
            matched.put("classes", classRes.total);
            matched.put("object_properties", objRes.total);
            matched.put("data_properties", dataRes.total);
            matched.put("datatypes", dtRes.total);
            if (includeIndividuals) {
                matched.put("individuals", indRes.total);
            }
            out.put("matched", matched);
        }
        out.put("prefixes", prefixes);
        out.put("prefix_lines", RdfQueryService.withPrefixes("", prefixes));
        out.put("classes", classRes.items);
        out.put("object_properties", objRes.items);
        out.put("data_properties", dataRes.items);
        if (includeIndividuals) {
            out.put("individuals", indRes.items);
        }
        out.put("datatypes", dtRes.items);
        if (includeExamples) {
            out.put("examples", exampleQueries(firstRef(classRes), firstRef(objRes), firstRef(dataRes)));
        }
        if (!truncated.isEmpty()) {
            out.put("truncated", truncated);
        }
        out.put("note", "Vocabulary for composing a SPARQL query. Use a CURIE directly (sparql_query "
                + "auto-prepends prefixes). This is asserted structure; for reasoner-derived "
                + "triples query with include_inferred=true after run_reasoner.");
        return out;
    }

    /** Implement {@code sparql_validate} against an in-memory closure with optional dry-run sample. */
    public static Map<String, Object> sparqlValidate(OWLOntology active, Set<OWLOntology> closure,
            String query, boolean dryRun, int sampleLimit, int timeoutMs) {
        Map<String, String> prefixes = HeadlessEntitySupport.prefixes(active);
        Inspection ins = inspect(query, prefixes);

        OWLOntologyID oid = active.getOntologyID();
        Set<String> selfIris = new LinkedHashSet<>();
        if (oid.getOntologyIRI().isPresent()) {
            selfIris.add(oid.getOntologyIRI().get().toString());
        }
        if (oid.getVersionIRI().isPresent()) {
            selfIris.add(oid.getVersionIRI().get().toString());
        }

        List<Map<String, Object>> unknownTerms = new ArrayList<>();
        for (String iriString : ins.referencedIris) {
            if (selfIris.contains(iriString) || isStandardBuiltin(iriString)) {
                continue;
            }
            IRI iri = IRI.create(iriString);
            boolean declared = false;
            for (OWLOntology ont : closure) {
                if (ont.containsEntityInSignature(iri)) {
                    declared = true;
                    break;
                }
            }
            if (!declared) {
                Map<String, Object> row = new LinkedHashMap<>();
                String curie = curie(iriString, prefixes);
                if (curie != null) {
                    row.put("curie", curie);
                }
                row.put("iri", iriString);
                unknownTerms.add(row);
            }
        }

        Map<String, Object> sample = null;
        String sampleError = null;
        if (dryRun && ins.executable) {
            try {
                OWLOntology snapshot = RdfQueryService.buildSnapshotOntology(
                        OwlManagers.create(),
                        active.getOntologyID(), closure);
                sample = RdfQueryService.execute(snapshot, prefixes, query, sampleLimit, timeoutMs);
            } catch (RuntimeException e) {
                sampleError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        }

        List<String> issues = new ArrayList<>();
        if (!ins.valid) {
            issues.add("Does not parse as SPARQL — see parse_error.");
        } else if (ins.isUpdate) {
            issues.add("This is a SPARQL UPDATE; sparql_query runs only read queries.");
        }
        if (ins.usesService) {
            issues.add("Uses SERVICE, which sparql_query rejects in offline mode.");
        }
        if (!unknownTerms.isEmpty()) {
            issues.add(unknownTerms.size() + " referenced term(s) are not declared as entities "
                    + "in the ontology — see unknown_terms.");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("valid", ins.valid);
        out.put("query_type", ins.queryType);
        out.put("executable", ins.executable);
        out.put("vars", ins.vars);
        out.put("uses_service", ins.usesService);
        if (ins.parseError != null) {
            out.put("parse_error", ins.parseError);
        }
        out.put("unknown_terms", unknownTerms);
        out.put("issues", issues);
        if (sample != null) {
            out.put("sample", sample);
        }
        if (sampleError != null) {
            out.put("sample_error", sampleError);
        }
        out.put("note", "executable=true means sparql_query will accept this query. unknown_terms are "
                + "IRIs used in query patterns not declared in the ontology. Set dry_run=true to "
                + "run with a small LIMIT.");
        return out;
    }

    /** Implement {@code sparql_query} against either the asserted closure or cached inferred snapshot. */
    public static Map<String, Object> sparqlQuery(OWLOntology active, Set<OWLOntology> closure,
            QuerySnapshot inferredSnapshot, boolean includeInferred, int limit, int timeoutMs,
            String query) {
        Map<String, String> prefixes = HeadlessEntitySupport.prefixes(active);
        if (!includeInferred) {
            OWLOntology snapshot = RdfQueryService.buildSnapshotOntology(
                    OwlManagers.create(),
                    active.getOntologyID(), closure);
            return RdfQueryService.execute(snapshot, prefixes, query, limit, timeoutMs);
        }
        if (inferredSnapshot == null || !inferredSnapshot.inferredAvailable()) {
            throw new IllegalStateException("Reasoner results are not available or inconsistent; "
                    + "call run_reasoner first before querying with include_inferred=true.");
        }
        return inferredSnapshot.execute(query, true, limit, timeoutMs);
    }

    /** Implement batch {@code sparql_query} against one shared parsed RDF snapshot. */
    public static Map<String, Object> sparqlQueryBatch(OWLOntology active, Set<OWLOntology> closure,
            QuerySnapshot inferredSnapshot, boolean includeInferred, int limit, int timeoutMs,
            List<String> queries) {
        Map<String, String> prefixes;
        byte[] turtle;
        String note = null;
        if (!includeInferred) {
            prefixes = HeadlessEntitySupport.prefixes(active);
            OWLOntology snapshot = RdfQueryService.buildSnapshotOntology(
                    OwlManagers.create(),
                    active.getOntologyID(), closure);
            turtle = RdfQueryService.toTurtleBytes(snapshot);
        } else {
            if (inferredSnapshot == null || !inferredSnapshot.inferredAvailable()) {
                throw new IllegalStateException("Reasoner results are not available or inconsistent; "
                        + "call run_reasoner first before querying with include_inferred=true.");
            }
            prefixes = inferredSnapshot.prefixes();
            turtle = inferredSnapshot.inferredTurtle();
            note = inferredSnapshot.inferredNote();
        }
        List<Map<String, Object>> results = RdfQueryService.executeTurtleBatch(
                turtle, prefixes, queries, limit, timeoutMs);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query_count", results.size());
        out.put("results", results);
        if (note != null) {
            out.put("note", note);
        }
        return out;
    }

    private record ListResult(List<Map<String, Object>> items, int total) {
    }

    private static <E extends OWLEntity> ListResult filterAndBuild(Collection<E> source,
            Set<OWLOntology> closure, Map<String, String> prefixes, String keyword, int max,
            java.util.function.Function<E, Map<String, Object>> mapper) {
        List<E> matched = new ArrayList<>();
        for (E e : source) {
            if (e.isBuiltIn()) {
                continue;
            }
            if (keyword != null) {
                String label = HeadlessEntitySupport.display(e, closure).toLowerCase(Locale.ROOT);
                String iri = e.getIRI().toString().toLowerCase(Locale.ROOT);
                if (!label.contains(keyword) && !iri.contains(keyword)) {
                    continue;
                }
            }
            matched.add(e);
        }
        matched.sort(Comparator.comparing((E e) -> HeadlessEntitySupport.display(e, closure)
                        .toLowerCase(Locale.ROOT))
                .thenComparing(e -> e.getIRI().toString()));
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < matched.size() && i < max; i++) {
            items.add(mapper.apply(matched.get(i)));
        }
        return new ListResult(items, matched.size());
    }

    private static Map<String, Object> termEntry(OWLEntity e, Set<OWLOntology> closure,
            Map<String, String> prefixes) {
        Map<String, Object> m = new LinkedHashMap<>();
        String iri = e.getIRI().toString();
        String curie = curie(iri, prefixes);
        if (curie != null) {
            m.put("curie", curie);
        }
        m.put("iri", iri);
        m.put("display", HeadlessEntitySupport.display(e, closure));
        return m;
    }

    private static List<String> termRefs(Collection<? extends org.semanticweb.owlapi.model.OWLObject> objects,
            Set<OWLOntology> closure, Map<String, String> prefixes) {
        Set<String> refs = new TreeSet<>();
        for (var obj : objects) {
            if (obj instanceof OWLEntity e) {
                String c = curie(e.getIRI().toString(), prefixes);
                refs.add(c != null ? c : HeadlessEntitySupport.display(e, closure));
            } else {
                refs.add(HeadlessEntitySupport.renderObject(obj, closure));
            }
        }
        return new ArrayList<>(refs);
    }

    private static void putTruncated(Map<String, Integer> truncated, String key, ListResult res) {
        if (res.total > res.items.size()) {
            truncated.put(key, res.total - res.items.size());
        }
    }

    private static String firstRef(ListResult res) {
        if (res.items.isEmpty()) {
            return null;
        }
        Object curie = res.items.get(0).get("curie");
        return curie != null ? String.valueOf(curie) : "<" + res.items.get(0).get("iri") + ">";
    }

    private static List<Map<String, Object>> exampleQueries(String classRef, String objPropRef,
            String dataPropRef) {
        List<Map<String, Object>> examples = new ArrayList<>();
        examples.add(example("List all named classes",
                "SELECT ?class WHERE { ?class a owl:Class . FILTER(isIRI(?class)) }\nORDER BY ?class"));
        examples.add(example("Count instances per class",
                "SELECT ?type (COUNT(?x) AS ?count) WHERE { ?x a ?type }\n"
                        + "GROUP BY ?type ORDER BY DESC(?count)"));
        examples.add(example("Asserted subclass links",
                "SELECT ?sub ?super WHERE { ?sub rdfs:subClassOf ?super . FILTER(isIRI(?super)) }"));
        if (classRef != null) {
            examples.add(example("Instances of " + classRef,
                    "SELECT ?x WHERE { ?x a " + classRef + " }"));
        }
        if (objPropRef != null) {
            examples.add(example("Subject/object pairs of " + objPropRef,
                    "SELECT ?s ?o WHERE { ?s " + objPropRef + " ?o }\nLIMIT 25"));
        }
        if (dataPropRef != null) {
            examples.add(example("Values of " + dataPropRef,
                    "SELECT ?s ?value WHERE { ?s " + dataPropRef + " ?value }\nLIMIT 25"));
        }
        examples.add(example("Sample of all triples",
                "SELECT ?s ?p ?o WHERE { ?s ?p ?o }\nLIMIT 25"));
        return examples;
    }

    private static Map<String, Object> example(String title, String query) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title);
        m.put("query", query);
        return m;
    }

    private static String curie(String iri, Map<String, String> prefixes) {
        for (Map.Entry<String, String> entry : prefixes.entrySet()) {
            String ns = entry.getValue();
            if (ns != null && !ns.isEmpty() && iri.startsWith(ns)) {
                String local = iri.substring(ns.length());
                if (!local.isEmpty() && !local.contains("/") && !local.contains("#")) {
                    return entry.getKey() + ":" + local;
                }
            }
        }
        return null;
    }

    private static boolean isStandardBuiltin(String iri) {
        for (String prefix : STANDARD_BUILTINS) {
            if (iri.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static final class Inspection {
        boolean valid;
        boolean isUpdate;
        boolean usesService;
        boolean executable;
        String queryType = "INVALID";
        String parseError;
        List<String> vars = List.of();
        Set<String> referencedIris = new LinkedHashSet<>();
    }

    private static Inspection inspect(String query, Map<String, String> prefixes) {
        Inspection out = new Inspection();
        try {
            Query q = RdfQueryService.parseWithPrefixes(query == null ? "" : query, prefixes, Syntax.syntaxARQ);
            out.valid = true;
            out.queryType = switch (q.queryType()) {
                case SELECT -> "SELECT";
                case ASK -> "ASK";
                case CONSTRUCT -> "CONSTRUCT";
                case DESCRIBE -> "DESCRIBE";
                default -> q.queryType().name();
            };
            if (q.isSelectType()) {
                List<String> vs = new ArrayList<>();
                for (Var v : q.getProjectVars()) {
                    vs.add(v.getVarName());
                }
                out.vars = vs;
            }
            if (q.getQueryPattern() != null) {
                ElementWalker.walk(q.getQueryPattern(), new ElementVisitorBase() {
                    @Override
                    public void visit(ElementService el) {
                        out.usesService = true;
                    }

                    @Override
                    public void visit(ElementTriplesBlock el) {
                        el.patternElts().forEachRemaining(t -> collectTriple(t.getSubject(),
                                t.getPredicate(), t.getObject(), out.referencedIris));
                    }

                    @Override
                    public void visit(ElementPathBlock el) {
                        Iterator<TriplePath> it = el.patternElts();
                        while (it.hasNext()) {
                            TriplePath tp = it.next();
                            collectNode(tp.getSubject(), out.referencedIris);
                            if (tp.isTriple()) {
                                collectNode(tp.getPredicate(), out.referencedIris);
                            } else if (tp.getPath() != null) {
                                collectPath(tp.getPath(), out.referencedIris);
                            }
                            collectNode(tp.getObject(), out.referencedIris);
                        }
                    }

                    @Override
                    public void visit(ElementData el) {
                        el.getRows().forEach(b -> b.vars().forEachRemaining(v ->
                                collectNode(b.get(v), out.referencedIris)));
                    }
                });
            }
            out.executable = !out.usesService
                    && (q.isSelectType() || q.isAskType() || q.isConstructType() || q.isDescribeType());
            return out;
        } catch (QueryParseException parseErr) {
            try {
                UpdateRequest ignored = UpdateFactory.create(
                        RdfQueryService.withPrefixes(query == null ? "" : query, prefixes));
                out.valid = true;
                out.isUpdate = true;
                out.queryType = "UPDATE";
                out.executable = false;
                return out;
            } catch (RuntimeException notUpdate) {
                out.valid = false;
                out.parseError = parseErr.getMessage();
                out.executable = false;
                return out;
            }
        }
    }

    private static void collectTriple(Node s, Node p, Node o, Set<String> iris) {
        collectNode(s, iris);
        collectNode(p, iris);
        collectNode(o, iris);
    }

    private static void collectNode(Node node, Set<String> iris) {
        if (node != null && node.isURI()) {
            iris.add(node.getURI());
        }
    }

    private static void collectPath(Path path, Set<String> iris) {
        path.visit(new PathVisitorBase() {
            @Override public void visit(P_Link pathNode) { collectNode(pathNode.getNode(), iris); }
            @Override public void visit(P_ReverseLink pathNode) { collectNode(pathNode.getNode(), iris); }
            @Override public void visit(P_NegPropSet pathNotOneOf) {
                pathNotOneOf.getNodes().forEach(n -> collectNode(n.getNode(), iris));
            }
            @Override public void visit(P_Inverse inversePath) { inversePath.getSubPath().visit(this); }
            @Override public void visit(P_Mod pathMod) { pathMod.getSubPath().visit(this); }
            @Override public void visit(P_ZeroOrOne path) { path.getSubPath().visit(this); }
            @Override public void visit(P_ZeroOrMore1 path) { path.getSubPath().visit(this); }
            @Override public void visit(P_ZeroOrMoreN path) { path.getSubPath().visit(this); }
            @Override public void visit(P_OneOrMore1 path) { path.getSubPath().visit(this); }
            @Override public void visit(P_OneOrMoreN path) { path.getSubPath().visit(this); }
            @Override public void visit(P_Shortest path) { path.getSubPath().visit(this); }
            @Override public void visit(P_Seq pathSeq) {
                pathSeq.getLeft().visit(this);
                pathSeq.getRight().visit(this);
            }
            @Override public void visit(P_Alt pathAlt) {
                pathAlt.getLeft().visit(this);
                pathAlt.getRight().visit(this);
            }
        });
    }
}
