package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataPropertyExpression;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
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
            boolean includeInferred,
            boolean includeVisualMetadata,
            boolean includeLogicalRenderings,
            String folStyle) {

        public Options(
                boolean includeSiblings,
                int depth,
                int maxNodes,
                int maxEdges,
                boolean includeInferred) {
            this(includeSiblings, depth, maxNodes, maxEdges, includeInferred, false, false,
                    LogicalRenderingService.FOL_STYLE_QUANTIFIED);
        }

        public Options(
                boolean includeSiblings,
                int depth,
                int maxNodes,
                int maxEdges,
                boolean includeInferred,
                boolean includeVisualMetadata,
                boolean includeLogicalRenderings) {
            this(includeSiblings, depth, maxNodes, maxEdges, includeInferred,
                    includeVisualMetadata, includeLogicalRenderings,
                    LogicalRenderingService.FOL_STYLE_QUANTIFIED);
        }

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
            folStyle = LogicalRenderingService.normalizeFolStyle(folStyle);
        }

        public static Options defaults() {
            return new Options(false, DEFAULT_DEPTH, DEFAULT_MAX_NODES, DEFAULT_MAX_EDGES, false,
                    false, false, LogicalRenderingService.FOL_STYLE_QUANTIFIED);
        }
    }

    public static void enrichCard(Map<String, Object> card, OWLEntity entity,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int limit,
            Options options, OWLReasoner reasoner, String reasonerStatus) {
        if (options == null) {
            return;
        }
        if (options.includeLogicalRenderings() && entity.isOWLClass()) {
            card.put("is_primitive", LogicalRenderingService.isPrimitive(entity, scope));
        }
        if (options.includeVisualMetadata()) {
            card.put("visual_metadata", buildVisualMetadata(entity, scope));
        }
        if (options.includeLogicalRenderings()) {
            card.put("logical_renderings", LogicalRenderingService.renderForEntity(
                    entity, scope, closure, limit, options.folStyle()));
        }
        if (options.includeInferred()) {
            card.put("inferred", buildInferred(entity, closure, limit, reasoner, reasonerStatus));
        }
        if (options.includeSiblings() && entity.isOWLClass()) {
            attachSiblings(card, entity.asOWLClass(), scope, closure, options.maxNodes());
        }
        if (options.depth() > 1 || options.includeVisualMetadata()) {
            card.put("neighborhood", buildNeighborhood(entity, scope, closure, options,
                    reasoner, reasonerStatus));
        }
    }

    private static Map<String, Object> buildVisualMetadata(OWLEntity entity,
            Set<OWLOntology> scope) {
        Map<String, Object> meta = new LinkedHashMap<>();
        if (entity.isOWLClass()) {
            OWLClass cls = entity.asOWLClass();
            meta.put("hierarchy_depth", computeClassDepth(cls, scope));
            int childCount = 0;
            for (OWLClassExpression sub : EntitySearcher.getSubClasses(cls, scope)) {
                if (!sub.isAnonymous() && !sub.asOWLClass().isOWLNothing()) {
                    childCount++;
                }
            }
            meta.put("child_count", childCount);
            Set<String> outgoing = new LinkedHashSet<>();
            Set<String> incoming = new LinkedHashSet<>();
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, scope)) {
                collectPropertyRefs(sup, outgoing);
            }
            for (OWLClassExpression eq : EntitySearcher.getEquivalentClasses(cls, scope)) {
                collectPropertyRefs(eq, outgoing);
            }
            for (OWLOntology ont : scope) {
                for (OWLObjectProperty op : ont.getObjectPropertiesInSignature()) {
                    for (OWLClassExpression dom : EntitySearcher.getDomains(op, scope)) {
                        if (!dom.isAnonymous() && dom.asOWLClass().equals(cls)) {
                            outgoing.add(op.getIRI().toString());
                        }
                    }
                    for (OWLClassExpression rng : EntitySearcher.getRanges(op, scope)) {
                        if (!rng.isAnonymous() && rng.asOWLClass().equals(cls)) {
                            incoming.add(op.getIRI().toString());
                        }
                    }
                }
            }
            meta.put("outgoing_object_properties", List.copyOf(outgoing));
            meta.put("incoming_object_properties", List.copyOf(incoming));
            meta.put("cluster_roots", computeClusterRoots(cls, scope));
        } else {
            meta.put("hierarchy_depth", 0);
            meta.put("child_count", 0);
            meta.put("outgoing_object_properties", List.of());
            meta.put("incoming_object_properties", List.of());
            meta.put("cluster_roots", List.of());
        }
        return meta;
    }

    private static int computeClassDepth(OWLClass cls, Set<OWLOntology> scope) {
        if (cls.isOWLThing()) {
            return 0;
        }
        Set<OWLClass> visited = new LinkedHashSet<>();
        Deque<OWLClass> queue = new ArrayDeque<>();
        Deque<Integer> depths = new ArrayDeque<>();
        queue.add(cls);
        depths.add(0);
        visited.add(cls);
        while (!queue.isEmpty()) {
            OWLClass current = queue.poll();
            int d = depths.poll();
            if (d >= 32) {
                return d;
            }
            boolean hasNamedParent = false;
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(current, scope)) {
                if (!sup.isAnonymous()) {
                    OWLClass p = sup.asOWLClass();
                    if (p.isOWLThing()) {
                        return d + 1;
                    }
                    hasNamedParent = true;
                    if (visited.add(p)) {
                        queue.add(p);
                        depths.add(d + 1);
                    }
                }
            }
            if (!hasNamedParent && d > 0) {
                return d;
            }
        }
        return 1;
    }

    private static List<String> computeClusterRoots(OWLClass cls, Set<OWLOntology> scope) {
        Set<OWLClass> visited = new LinkedHashSet<>();
        Deque<OWLClass> queue = new ArrayDeque<>();
        Set<String> roots = new LinkedHashSet<>();
        queue.add(cls);
        visited.add(cls);
        while (!queue.isEmpty() && visited.size() < 200) {
            OWLClass current = queue.poll();
            boolean hasParent = false;
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(current, scope)) {
                if (!sup.isAnonymous()) {
                    OWLClass p = sup.asOWLClass();
                    if (p.isOWLThing()) {
                        roots.add(current.getIRI().toString());
                    } else {
                        hasParent = true;
                        if (visited.add(p)) {
                            queue.add(p);
                        }
                    }
                }
            }
            if (!hasParent && !current.equals(cls)) {
                roots.add(current.getIRI().toString());
            }
        }
        return List.copyOf(roots);
    }

    private static void collectPropertyRefs(OWLClassExpression expr, Set<String> out) {
        if (expr == null) {
            return;
        }
        for (OWLObjectProperty op : expr.getObjectPropertiesInSignature()) {
            out.add(op.getIRI().toString());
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
        card.put("siblings_truncated", truncated);
        card.put("siblings", siblingRows);
    }

    private record Edge(OWLEntity source, String predicate, OWLEntity target, int hop) {
    }

    private record FrontierItem(OWLEntity entity, int hop) {
    }

    private static Map<String, Object> buildNeighborhood(OWLEntity root,
            Set<OWLOntology> scope, Set<OWLOntology> closure, Options options,
            OWLReasoner reasoner, String reasonerStatus) {
        Map<String, Map<String, Object>> nodesByIri = new LinkedHashMap<>();
        Map<String, Integer> nodeHop = new LinkedHashMap<>();
        List<Map<String, Object>> edgeRows = new ArrayList<>();
        Set<String> seenEdgeKeys = new LinkedHashSet<>();

        VisualHierarchyContext visualCtx = options.includeVisualMetadata()
                ? VisualHierarchyContext.of(scope, closure) : null;
        String rootKey = entityKey(root);
        nodesByIri.put(rootKey, nodeJson(root, 0, closure, options.includeVisualMetadata(), visualCtx));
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
                    nodesByIri.put(targetKey, nodeJson(edge.target, nextHop, closure,
                            options.includeVisualMetadata(), visualCtx));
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
                if (options.includeVisualMetadata()) {
                    edgeMap.put("relation_kind", relationKindForPredicate(edge.predicate));
                }
                edgeRows.add(edgeMap);
            }
        }

        if (!truncated && options.includeInferred() && options.includeVisualMetadata()
                && reasoner != null && ("INITIALIZED".equals(reasonerStatus)
                        || "INCONSISTENT".equals(reasonerStatus))) {
            try {
                if (reasoner.isConsistent()) {
                    List<Edge> inferredEdges = collectInferredEdges(root, reasoner, closure);
                    for (Edge edge : inferredEdges) {
                        String targetKey = entityKey(edge.target);
                        String edgeKey = entityKey(edge.source) + "|" + edge.predicate + "|" + targetKey;
                        if (!seenEdgeKeys.add(edgeKey)) continue;
                        if (!nodesByIri.containsKey(targetKey)) {
                            if (nodesByIri.size() >= options.maxNodes()) {
                                truncated = true;
                                break;
                            }
                            nodesByIri.put(targetKey, nodeJson(edge.target, 1, closure, true, visualCtx));
                        }
                        if (edgeRows.size() >= options.maxEdges()) {
                            truncated = true;
                            break;
                        }
                        Map<String, Object> edgeMap = new LinkedHashMap<>();
                        edgeMap.put("source", edge.source.getIRI().toString());
                        edgeMap.put("predicate", edge.predicate);
                        edgeMap.put("target", edge.target.getIRI().toString());
                        edgeMap.put("hop", 1);
                        edgeMap.put("relation_kind", "inferred");
                        edgeRows.add(edgeMap);
                    }
                }
            } catch (RuntimeException ignored) {
                // Non-fatal: keep asserted neighborhood if reasoner fails.
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("depth", options.depth());
        out.put("node_count", nodesByIri.size());
        out.put("edge_count", edgeRows.size());
        out.put("max_nodes", options.maxNodes());
        out.put("max_edges", options.maxEdges());
        out.put("truncated", truncated);
        out.put("nodes", List.copyOf(nodesByIri.values()));
        out.put("edges", List.copyOf(edgeRows));
        return out;
    }

    private static List<Edge> collectInferredEdges(OWLEntity root, OWLReasoner reasoner,
            Set<OWLOntology> closure) {
        List<Edge> out = new ArrayList<>();
        if (root.isOWLClass()) {
            OWLClass cls = root.asOWLClass();
            reasoner.getSuperClasses(cls, false).getFlattened().stream()
                    .filter(s -> !s.isOWLThing() && !s.isOWLNothing() && !s.equals(cls))
                    .sorted(entityComparator(closure))
                    .forEach(s -> out.add(new Edge(root, "sub_class_of", s, 1)));
            reasoner.getEquivalentClasses(cls).getEntities().stream()
                    .filter(e -> !e.isOWLNothing() && !e.equals(cls))
                    .sorted(entityComparator(closure))
                    .forEach(e -> out.add(new Edge(root, "equivalent_to", e, 1)));
        } else if (root.isOWLNamedIndividual()) {
            OWLNamedIndividual ind = root.asOWLNamedIndividual();
            reasoner.getTypes(ind, false).getFlattened().stream()
                    .filter(t -> !t.isOWLThing() && !t.isOWLNothing())
                    .sorted(entityComparator(closure))
                    .forEach(t -> out.add(new Edge(root, "type", t, 1)));
        }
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
            List<OWLClass> allSupers = reasoner.getSuperClasses(c, false).getFlattened().stream()
                    .filter(s -> !s.isOWLThing() && !s.isOWLNothing() && !s.equals(c))
                    .sorted(entityComparator(closure))
                    .toList();
            List<OWLClass> allEquivs = reasoner.getEquivalentClasses(c).getEntities().stream()
                    .filter(e -> !e.equals(c) && !e.isOWLNothing())
                    .sorted(entityComparator(closure))
                    .toList();
            List<OWLClass> supers = allSupers.size() > cap ? allSupers.subList(0, cap) : allSupers;
            List<OWLClass> equivs = allEquivs.size() > cap ? allEquivs.subList(0, cap) : allEquivs;
            boolean truncated = allSupers.size() > cap || allEquivs.size() > cap;
            out.put("truncated", truncated);
            out.put("limit", cap);
            out.put("super_classes_total", allSupers.size());
            out.put("equivalent_classes_total", allEquivs.size());
            out.put("super_classes", supers.stream()
                    .map(s -> HeadlessEntitySupport.entityJson(s, closure)).toList());
            out.put("equivalent_classes", equivs.stream()
                    .map(e -> HeadlessEntitySupport.entityJson(e, closure)).toList());
        } else if (entity.isOWLNamedIndividual()) {
            OWLNamedIndividual ind = entity.asOWLNamedIndividual();
            List<OWLClass> allTypes = reasoner.getTypes(ind, false).getFlattened().stream()
                    .filter(t -> !t.isOWLThing() && !t.isOWLNothing())
                    .sorted(entityComparator(closure))
                    .toList();
            List<OWLClass> types = allTypes.size() > cap ? allTypes.subList(0, cap) : allTypes;
            out.put("truncated", allTypes.size() > cap);
            out.put("limit", cap);
            out.put("types_total", allTypes.size());
            out.put("types", types.stream()
                    .map(t -> HeadlessEntitySupport.entityJson(t, closure)).toList());
        }
        return out;
    }

    private static Map<String, Object> nodeJson(OWLEntity entity, int hop,
            Set<OWLOntology> closure, boolean includeVisualMetadata, VisualHierarchyContext visualCtx) {
        Map<String, Object> row = HeadlessEntitySupport.entityJson(entity, closure);
        row.put("hop", hop);
        if (includeVisualMetadata) {
            Map<String, Object> visual = new LinkedHashMap<>();
            visual.put("label", HeadlessEntitySupport.display(entity, closure));
            visual.put("deprecated", io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService
                    .isDeprecated(entity, closure));
            if (entity.isOWLClass()) {
                OWLClass cls = entity.asOWLClass();
                visual.put("is_primitive", LogicalRenderingService.isPrimitive(cls,
                        visualCtx != null ? visualCtx.scope : closure));
                visual.put("category", visualCtx != null ? visualCtx.categoryFor(cls) : "Class");
            } else {
                visual.put("is_primitive", true);
                visual.put("category", entity.getEntityType().getName());
            }
            row.put("visual", visual);
        }
        return row;
    }

    private static final class VisualHierarchyContext {
        final Set<OWLOntology> scope;
        final Set<OWLOntology> closure;
        final Map<OWLClass, Set<OWLClass>> parents = new LinkedHashMap<>();
        final Map<OWLClass, Set<OWLClass>> children = new LinkedHashMap<>();
        final Set<OWLClass> disjointClasses = new LinkedHashSet<>();
        final Set<OWLClass> topRoots = new LinkedHashSet<>();
        final Map<OWLClass, Boolean> umbrellaCache = new LinkedHashMap<>();

        private VisualHierarchyContext(Set<OWLOntology> scope, Set<OWLOntology> closure) {
            this.scope = scope;
            this.closure = closure;
        }

        static VisualHierarchyContext of(Set<OWLOntology> scope, Set<OWLOntology> closure) {
            VisualHierarchyContext ctx = new VisualHierarchyContext(scope, closure);
            for (OWLOntology ont : scope) {
                for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                    if (!ax.getSubClass().isAnonymous() && !ax.getSuperClass().isAnonymous()) {
                        ctx.addEdge(ax.getSubClass().asOWLClass(), ax.getSuperClass().asOWLClass());
                    }
                }
                for (OWLEquivalentClassesAxiom ax : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                    List<OWLClass> named = new ArrayList<>();
                    List<OWLClassExpression> anon = new ArrayList<>();
                    for (OWLClassExpression ce : ax.getClassExpressions()) {
                        if (!ce.isAnonymous()) named.add(ce.asOWLClass());
                        else anon.add(ce);
                    }
                    for (OWLClass sub : named) {
                        for (OWLClassExpression ce : anon) {
                            for (OWLClassExpression conj : ce.asConjunctSet()) {
                                if (!conj.isAnonymous()) {
                                    ctx.addEdge(sub, conj.asOWLClass());
                                }
                            }
                        }
                    }
                }
                for (OWLDisjointClassesAxiom ax : ont.getAxioms(AxiomType.DISJOINT_CLASSES)) {
                    for (OWLClassExpression ce : ax.getClassExpressions()) {
                        if (!ce.isAnonymous() && !ce.asOWLClass().isBuiltIn()) {
                            ctx.disjointClasses.add(ce.asOWLClass());
                        }
                    }
                }
                for (OWLDisjointUnionAxiom ax : ont.getAxioms(AxiomType.DISJOINT_UNION)) {
                    for (OWLClassExpression ce : ax.getClassExpressions()) {
                        if (!ce.isAnonymous() && !ce.asOWLClass().isBuiltIn()) {
                            ctx.disjointClasses.add(ce.asOWLClass());
                        }
                    }
                }
            }
            for (OWLClass c : ctx.children.keySet()) {
                if (ctx.parents.getOrDefault(c, Set.of()).isEmpty()
                        && !ctx.children.getOrDefault(c, Set.of()).isEmpty()) {
                    ctx.topRoots.add(c);
                }
            }
            return ctx;
        }

        private void addEdge(OWLClass sub, OWLClass sup) {
            if (sub.isBuiltIn() || sup.isBuiltIn() || sub.isOWLThing() || sup.isOWLThing()
                    || sub.isOWLNothing() || sup.isOWLNothing() || sub.equals(sup)) {
                return;
            }
            parents.computeIfAbsent(sub, k -> new LinkedHashSet<>()).add(sup);
            children.computeIfAbsent(sup, k -> new LinkedHashSet<>()).add(sub);
        }

        String categoryFor(OWLClass cls) {
            if (cls.isBuiltIn() || parents.getOrDefault(cls, Set.of()).isEmpty()) {
                return "Class";
            }
            Map<OWLClass, OWLClass> childDown = new LinkedHashMap<>();
            Deque<OWLClass> queue = new ArrayDeque<>();
            Set<OWLClass> visited = new LinkedHashSet<>();
            queue.add(cls);
            visited.add(cls);
            OWLClass foundRoot = null;
            while (!queue.isEmpty() && visited.size() < 400) {
                OWLClass cur = queue.poll();
                Set<OWLClass> sups = parents.getOrDefault(cur, Set.of());
                if (sups.isEmpty()) {
                    foundRoot = cur;
                    break;
                }
                List<OWLClass> sortedSups = new ArrayList<>(sups);
                sortedSups.sort(Comparator.comparing(c -> c.getIRI().toString()));
                for (OWLClass sup : sortedSups) {
                    if (visited.add(sup)) {
                        childDown.put(sup, cur);
                        queue.add(sup);
                    }
                }
            }
            if (foundRoot == null) {
                return "Class";
            }
            List<OWLClass> path = new ArrayList<>();
            OWLClass step = foundRoot;
            while (step != null && path.size() < 64) {
                path.add(step);
                if (step.equals(cls)) break;
                step = childDown.get(step);
            }
            if (path.size() < 2 || !isUmbrellaRoot(foundRoot)) {
                return HeadlessEntitySupport.display(foundRoot, closure);
            }
            OWLClass chosen = path.get(1);
            if (path.size() >= 3 && children.getOrDefault(foundRoot, Set.of()).size() == 2) {
                int disjointChildCount = 0;
                for (OWLClass ch : children.getOrDefault(chosen, Set.of())) {
                    if (disjointClasses.contains(ch)) {
                        disjointChildCount++;
                    }
                }
                if (disjointChildCount >= 2) {
                    chosen = path.get(2);
                }
            }
            return HeadlessEntitySupport.display(chosen, closure);
        }

        private boolean isUmbrellaRoot(OWLClass root) {
            Boolean cached = umbrellaCache.get(root);
            if (cached != null) return cached;
            if (topRoots.size() == 1) {
                umbrellaCache.put(root, true);
                return true;
            }
            Set<OWLClass> ch = children.getOrDefault(root, Set.of());
            if (ch.size() < 2) {
                umbrellaCache.put(root, false);
                return false;
            }
            Set<OWLClass> desc = new LinkedHashSet<>();
            Deque<OWLClass> q = new ArrayDeque<>(ch);
            desc.addAll(ch);
            while (!q.isEmpty()) {
                OWLClass cur = q.poll();
                for (OWLClass next : children.getOrDefault(cur, Set.of())) {
                    if (desc.add(next)) q.add(next);
                }
            }
            int nonRootCount = Math.max(1, parents.size());
            boolean res = desc.size() >= 0.70 * nonRootCount;
            umbrellaCache.put(root, res);
            return res;
        }
    }

    private static String relationKindForPredicate(String predicate) {
        if ("disjoint_with".equals(predicate) || "different_from".equals(predicate)) {
            return "disjoint";
        }
        if ("restriction_ref".equals(predicate) || "domain_ref".equals(predicate)
                || "range_ref".equals(predicate) || "type_ref".equals(predicate)) {
            return "restriction";
        }
        return "asserted";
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
