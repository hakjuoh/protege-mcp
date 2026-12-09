package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataPropertyExpression;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.search.EntitySearcher;

/**
 * Shared bounded GraphRAG neighbourhood expansion ({@code include_siblings}, {@code depth=2},
 * {@code include_inferred}) for {@code get_entity_context} across live and headless adapters.
 */
public final class EntityContextService {

    public static final int DEFAULT_DEPTH = 1;
    public static final int MAX_DEPTH = 2;
    public static final int DEFAULT_MAX_NODES = 64;
    public static final int MAX_NODES_CAP = 200;
    public static final int DEFAULT_MAX_EDGES = 128;
    public static final int MAX_EDGES_CAP = 500;

    private EntityContextService() {
    }

    public record Options(
            boolean includeSiblings,
            int depth,
            int maxNodes,
            int maxEdges,
            boolean includeInferred) {

        public Options {
            if (depth < 1 || depth > MAX_DEPTH) {
                throw new IllegalArgumentException(
                        "depth must be between 1 and " + MAX_DEPTH + " (got " + depth + ")");
            }
            if (maxNodes < 1 || maxNodes > MAX_NODES_CAP) {
                throw new IllegalArgumentException(
                        "max_nodes must be between 1 and " + MAX_NODES_CAP + " (got " + maxNodes + ")");
            }
            if (maxEdges < 1 || maxEdges > MAX_EDGES_CAP) {
                throw new IllegalArgumentException(
                        "max_edges must be between 1 and " + MAX_EDGES_CAP + " (got " + maxEdges + ")");
            }
        }

        public static Options defaults() {
            return new Options(false, DEFAULT_DEPTH, DEFAULT_MAX_NODES, DEFAULT_MAX_EDGES, false);
        }
    }

    public static void enrichCard(Map<String, Object> card, OWLEntity entity,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int limit,
            Options options, OWLReasoner reasoner, String reasonerStatus) {
        if (options == null) {
            return;
        }
        if (options.includeSiblings() && entity.isOWLClass()) {
            attachSiblings(card, entity.asOWLClass(), scope, closure, options.maxNodes());
        }
        if (options.depth() > 1) {
            card.put("neighborhood", buildNeighborhood(entity, scope, closure, options));
        }
        if (options.includeInferred()) {
            card.put("inferred", buildInferred(entity, closure, limit, reasoner, reasonerStatus));
        }
    }

    private static void attachSiblings(Map<String, Object> card, OWLClass target,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int maxNodes) {
        Map<OWLClass, Set<OWLClass>> siblingParents = new LinkedHashMap<>();
        for (OWLClassExpression superExpr : EntitySearcher.getSuperClasses(target, scope)) {
            if (superExpr.isAnonymous()) {
                continue;
            }
            OWLClass parent = superExpr.asOWLClass();
            if (parent.isOWLThing() || parent.isOWLNothing() || parent.equals(target)) {
                continue;
            }
            for (OWLClassExpression subExpr : EntitySearcher.getSubClasses(parent, scope)) {
                if (subExpr.isAnonymous()) {
                    continue;
                }
                OWLClass sib = subExpr.asOWLClass();
                if (sib.equals(target) || sib.isOWLThing() || sib.isOWLNothing()) {
                    continue;
                }
                siblingParents.computeIfAbsent(sib, k -> new LinkedHashSet<>()).add(parent);
            }
        }

        List<OWLClass> sortedSiblings = new ArrayList<>(siblingParents.keySet());
        sortedSiblings.sort(entityComparator(closure));

        boolean truncated = sortedSiblings.size() > maxNodes;
        List<OWLClass> bounded = truncated ? sortedSiblings.subList(0, maxNodes) : sortedSiblings;
        List<Map<String, Object>> siblingRows = new ArrayList<>(bounded.size());
        for (OWLClass sib : bounded) {
            Map<String, Object> row = HeadlessEntitySupport.entityJson(sib, closure);
            List<OWLClass> parents = new ArrayList<>(siblingParents.get(sib));
            parents.sort(entityComparator(closure));
            List<Map<String, Object>> parentRows = new ArrayList<>(parents.size());
            for (OWLClass p : parents) {
                Map<String, Object> pRow = new LinkedHashMap<>();
                pRow.put("iri", p.getIRI().toString());
                pRow.put("display", HeadlessEntitySupport.renderObject(p, closure));
                parentRows.add(pRow);
            }
            row.put("shared_parents", parentRows);
            siblingRows.add(row);
        }
        card.put("siblings", siblingRows);
        card.put("siblings_truncated", truncated);
    }

    private record Edge(OWLEntity source, String predicate, OWLEntity target, int hop) {
    }

    private record FrontierItem(OWLEntity entity, int hop) {
    }

    private static Map<String, Object> buildNeighborhood(OWLEntity root,
            Set<OWLOntology> scope, Set<OWLOntology> closure, Options options) {
        Map<String, Map<String, Object>> nodesByIri = new LinkedHashMap<>();
        Map<String, Integer> nodeHop = new LinkedHashMap<>();
        List<Map<String, Object>> edgeRows = new ArrayList<>();
        Set<String> seenEdgeKeys = new LinkedHashSet<>();

        String rootKey = entityKey(root);
        nodesByIri.put(rootKey, nodeJson(root, 0, closure));
        nodeHop.put(rootKey, 0);

        Deque<FrontierItem> queue = new ArrayDeque<>();
        queue.add(new FrontierItem(root, 0));
        boolean truncated = false;

        while (!queue.isEmpty() && !truncated) {
            FrontierItem current = queue.removeFirst();
            if (current.hop >= options.depth()) {
                continue;
            }
            int nextHop = current.hop + 1;
            List<Edge> neighbors = collectNeighbors(current.entity, scope, closure, nextHop);
            for (Edge edge : neighbors) {
                String targetKey = entityKey(edge.target);
                String edgeKey = entityKey(edge.source) + "|" + edge.predicate + "|" + targetKey;
                if (!seenEdgeKeys.add(edgeKey)) {
                    continue;
                }
                if (!nodesByIri.containsKey(targetKey)) {
                    if (nodesByIri.size() >= options.maxNodes()) {
                        truncated = true;
                        break;
                    }
                    nodesByIri.put(targetKey, nodeJson(edge.target, nextHop, closure));
                    nodeHop.put(targetKey, nextHop);
                    if (nextHop < options.depth()) {
                        queue.addLast(new FrontierItem(edge.target, nextHop));
                    }
                }
                if (edgeRows.size() >= options.maxEdges()) {
                    truncated = true;
                    break;
                }
                Map<String, Object> edgeMap = new LinkedHashMap<>();
                edgeMap.put("source", edge.source.getIRI().toString());
                edgeMap.put("predicate", edge.predicate);
                edgeMap.put("target", edge.target.getIRI().toString());
                edgeMap.put("hop", edge.hop);
                edgeRows.add(edgeMap);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("depth", options.depth());
        out.put("nodes", List.copyOf(nodesByIri.values()));
        out.put("edges", List.copyOf(edgeRows));
        out.put("node_count", nodesByIri.size());
        out.put("edge_count", edgeRows.size());
        out.put("max_nodes", options.maxNodes());
        out.put("max_edges", options.maxEdges());
        out.put("truncated", truncated);
        return out;
    }

    private static List<Edge> collectNeighbors(OWLEntity source, Set<OWLOntology> scope,
            Set<OWLOntology> closure, int hop) {
        List<Edge> out = new ArrayList<>();
        if (source.isOWLClass()) {
            OWLClass c = source.asOWLClass();
            for (OWLClassExpression expr : EntitySearcher.getSuperClasses(c, scope)) {
                addClassExprNeighbors(source, "sub_class_of", "restriction_ref", expr, hop, out);
            }
            for (OWLClassExpression expr : EntitySearcher.getSubClasses(c, scope)) {
                addClassExprNeighbors(source, "super_class_of", "restriction_ref", expr, hop, out);
            }
            for (OWLClassExpression expr : EntitySearcher.getEquivalentClasses(c, scope)) {
                addClassExprNeighbors(source, "equivalent_to", "restriction_ref", expr, hop, out);
            }
            for (OWLClassExpression expr : EntitySearcher.getDisjointClasses(c, scope)) {
                addClassExprNeighbors(source, "disjoint_with", "restriction_ref", expr, hop, out);
            }
            for (OWLOntology ont : scope) {
                for (OWLIndividual ind : EntitySearcher.getIndividuals(c, ont)) {
                    if (ind.isNamed()) {
                        out.add(new Edge(source, "has_instance", ind.asOWLNamedIndividual(), hop));
                    }
                }
            }
        } else if (source.isOWLObjectProperty()) {
            OWLObjectProperty p = source.asOWLObjectProperty();
            for (OWLObjectPropertyExpression sup : EntitySearcher.getSuperProperties(p, scope)) {
                if (!sup.isAnonymous()) out.add(new Edge(source, "sub_property_of", sup.asOWLObjectProperty(), hop));
            }
            for (OWLObjectPropertyExpression sub : EntitySearcher.getSubProperties(p, scope)) {
                if (!sub.isAnonymous()) out.add(new Edge(source, "super_property_of", sub.asOWLObjectProperty(), hop));
            }
            for (OWLClassExpression dom : EntitySearcher.getDomains(p, scope)) {
                addClassExprNeighbors(source, "domain", "domain_ref", dom, hop, out);
            }
            for (OWLClassExpression rng : EntitySearcher.getRanges(p, scope)) {
                addClassExprNeighbors(source, "range", "range_ref", rng, hop, out);
            }
            for (OWLObjectPropertyExpression inv : EntitySearcher.getInverses(p, scope)) {
                if (!inv.isAnonymous()) out.add(new Edge(source, "inverse_of", inv.asOWLObjectProperty(), hop));
            }
        } else if (source.isOWLDataProperty()) {
            OWLDataProperty p = source.asOWLDataProperty();
            for (OWLDataPropertyExpression sup : EntitySearcher.getSuperProperties(p, scope)) {
                if (!sup.isAnonymous()) out.add(new Edge(source, "sub_property_of", sup.asOWLDataProperty(), hop));
            }
            for (OWLDataPropertyExpression sub : EntitySearcher.getSubProperties(p, scope)) {
                if (!sub.isAnonymous()) out.add(new Edge(source, "super_property_of", sub.asOWLDataProperty(), hop));
            }
            for (OWLClassExpression dom : EntitySearcher.getDomains(p, scope)) {
                addClassExprNeighbors(source, "domain", "domain_ref", dom, hop, out);
            }
        } else if (source.isOWLAnnotationProperty()) {
            OWLAnnotationProperty p = source.asOWLAnnotationProperty();
            for (OWLAnnotationProperty sup : EntitySearcher.getSuperProperties(p, scope)) {
                out.add(new Edge(source, "sub_property_of", sup, hop));
            }
            for (OWLAnnotationProperty sub : EntitySearcher.getSubProperties(p, scope)) {
                out.add(new Edge(source, "super_property_of", sub, hop));
            }
        } else if (source.isOWLNamedIndividual()) {
            OWLNamedIndividual ind = source.asOWLNamedIndividual();
            for (OWLClassExpression type : EntitySearcher.getTypes(ind, scope)) {
                addClassExprNeighbors(source, "type", "type_ref", type, hop, out);
            }
            for (OWLIndividual same : EntitySearcher.getSameIndividuals(ind, scope)) {
                if (same.isNamed() && !same.equals(ind)) {
                    out.add(new Edge(source, "same_as", same.asOWLNamedIndividual(), hop));
                }
            }
            for (OWLIndividual diff : EntitySearcher.getDifferentIndividuals(ind, scope)) {
                if (diff.isNamed()) {
                    out.add(new Edge(source, "different_from", diff.asOWLNamedIndividual(), hop));
                }
            }
            for (OWLOntology ont : scope) {
                EntitySearcher.getObjectPropertyValues(ind, ont).asMap().forEach((prop, vals) -> {
                    if (!prop.isAnonymous()) {
                        out.add(new Edge(source, "uses_property", prop.asOWLObjectProperty(), hop));
                    }
                    for (OWLIndividual val : vals) {
                        if (val.isNamed()) {
                            out.add(new Edge(source, "related_individual",
                                    val.asOWLNamedIndividual(), hop));
                        }
                    }
                });
            }
        }

        out.sort(Comparator
                .comparing((Edge e) -> HeadlessEntitySupport.renderObject(e.target, closure)
                        .toLowerCase(Locale.ROOT))
                .thenComparing(e -> e.target.getEntityType().getName())
                .thenComparing(e -> e.target.getIRI().toString())
                .thenComparing(Edge::predicate));
        return out;
    }

    private static void addClassExprNeighbors(OWLEntity source, String directPred,
            String refPred, OWLClassExpression expr, int hop, List<Edge> out) {
        if (!expr.isAnonymous()) {
            OWLClass c = expr.asOWLClass();
            if (!c.isOWLThing() && !c.isOWLNothing() && !c.equals(source)) {
                out.add(new Edge(source, directPred, c, hop));
            }
            return;
        }
        for (OWLEntity ref : expr.getSignature()) {
            if (!ref.isBuiltIn() && !ref.equals(source)) {
                out.add(new Edge(source, refPred, ref, hop));
            }
        }
    }

    private static Map<String, Object> buildInferred(OWLEntity entity, Set<OWLOntology> closure,
            int limit, OWLReasoner reasoner, String reasonerStatus) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (reasoner == null || (!"INITIALIZED".equals(reasonerStatus)
                && !"INCONSISTENT".equals(reasonerStatus))) {
            out.put("available", false);
            out.put("status", reasonerStatus == null ? "REASONER_NOT_INITIALIZED" : reasonerStatus);
            return out;
        }
        boolean consistent;
        try {
            consistent = reasoner.isConsistent();
        } catch (RuntimeException e) {
            out.put("available", false);
            out.put("status", "ERROR");
            return out;
        }
        out.put("available", consistent);
        out.put("consistent", consistent);
        if (!consistent) {
            return out;
        }
        int cap = Math.max(0, limit);
        if (entity.isOWLClass()) {
            OWLClass c = entity.asOWLClass();
            List<OWLClass> supers = reasoner.getSuperClasses(c, false).getFlattened().stream()
                    .filter(s -> !s.isOWLThing() && !s.isOWLNothing() && !s.equals(c))
                    .sorted(entityComparator(closure))
                    .limit(cap)
                    .toList();
            List<OWLClass> equivs = reasoner.getEquivalentClasses(c).getEntities().stream()
                    .filter(e -> !e.equals(c) && !e.isOWLNothing())
                    .sorted(entityComparator(closure))
                    .limit(cap)
                    .toList();
            out.put("super_classes", supers.stream()
                    .map(s -> HeadlessEntitySupport.entityJson(s, closure)).toList());
            out.put("equivalent_classes", equivs.stream()
                    .map(e -> HeadlessEntitySupport.entityJson(e, closure)).toList());
        } else if (entity.isOWLNamedIndividual()) {
            OWLNamedIndividual ind = entity.asOWLNamedIndividual();
            List<OWLClass> types = reasoner.getTypes(ind, false).getFlattened().stream()
                    .filter(t -> !t.isOWLThing() && !t.isOWLNothing())
                    .sorted(entityComparator(closure))
                    .limit(cap)
                    .toList();
            out.put("types", types.stream()
                    .map(t -> HeadlessEntitySupport.entityJson(t, closure)).toList());
        }
        return out;
    }

    private static Map<String, Object> nodeJson(OWLEntity entity, int hop, Set<OWLOntology> closure) {
        Map<String, Object> row = HeadlessEntitySupport.entityJson(entity, closure);
        row.put("hop", hop);
        return row;
    }

    private static String entityKey(OWLEntity e) {
        return e.getEntityType().getName() + "|" + e.getIRI();
    }

    private static <T extends OWLEntity> Comparator<T> entityComparator(Set<OWLOntology> closure) {
        return Comparator
                .comparing((T e) -> HeadlessEntitySupport.renderObject(e, closure)
                        .toLowerCase(Locale.ROOT))
                .thenComparing(e -> e.getEntityType().getName())
                .thenComparing(e -> e.getIRI().toString());
    }
}
