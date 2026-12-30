package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.search.EntitySearcher;

import com.clarkparsia.owlapi.explanation.DefaultExplanationGenerator;
import com.clarkparsia.owlapi.explanation.util.SilentExplanationProgressMonitor;

import io.github.hakjuoh.protege_mcp.contracts.Deadline;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;

/**
 * Classifies unsatisfiable classes into root vs. derived unsatisfiable classes using either
 * justification subset/signature dominance (Kalyanpur/Horridge definition) when a reasoner
 * factory is available, or an SCC-aware structural dependency graph as fallback.
 */
final class UnsatisfiabilityRootClassifier {

    private static final int MAX_JUSTIFICATION_CLASSES = 40;

    private UnsatisfiabilityRootClassifier() {
    }

    static Map<String, Object> classify(OWLOntology active, Set<OWLClass> unsatClasses) {
        return classify(active, unsatClasses, null, 0L);
    }

    static Map<String, Object> classify(OWLOntology active, Set<OWLClass> unsatClasses,
            OWLReasonerFactory reasonerFactory, long timeoutMs) {
        if (active == null || unsatClasses == null || unsatClasses.isEmpty()) {
            return Map.of(
                    "root_unsatisfiable", List.of(),
                    "derived_unsatisfiable", List.of(),
                    "dependency_edges", List.of(),
                    "method", "structural");
        }
        Set<OWLClass> unsat = new LinkedHashSet<>();
        for (OWLClass c : unsatClasses) {
            if (!c.isOWLNothing()) {
                unsat.add(c);
            }
        }
        if (unsat.isEmpty()) {
            return Map.of(
                    "root_unsatisfiable", List.of(),
                    "derived_unsatisfiable", List.of(),
                    "dependency_edges", List.of(),
                    "method", "structural");
        }

        if (reasonerFactory != null && unsat.size() <= MAX_JUSTIFICATION_CLASSES && unsat.size() > 1) {
            Map<String, Object> justResult = tryJustificationBased(
                    active, unsat, reasonerFactory, timeoutMs > 0 ? timeoutMs : 15_000L);
            if (justResult != null) {
                return justResult;
            }
        }

        String fallbackReason = null;
        if (reasonerFactory != null && unsat.size() > MAX_JUSTIFICATION_CLASSES) {
            fallbackReason = "unsatisfiable_count_exceeds_justification_budget";
        } else if (reasonerFactory != null && unsat.size() > 1) {
            fallbackReason = "justification_budget_exhausted";
        }
        return classifyStructural(active, unsat, fallbackReason);
    }

    private static Map<String, Object> tryJustificationBased(OWLOntology active,
            Set<OWLClass> unsat, OWLReasonerFactory reasonerFactory, long timeoutMs) {
        Deadline deadline = Deadline.afterMillis(Math.max(timeoutMs, 500L));
        OWLOntology isolated = cloneClosure(active);
        if (isolated == null) {
            return null;
        }
        OWLOntologyManager isoMgr = isolated.getOWLOntologyManager();
        OWLDataFactory df = isoMgr.getOWLDataFactory();
        TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Root-cause explanation cancelled"));
        Map<OWLClass, Set<OWLAxiom>> justifications = new LinkedHashMap<>();
        try {
            DefaultExplanationGenerator gen = new DefaultExplanationGenerator(
                    isoMgr, tracking, isolated, new SilentExplanationProgressMonitor());
            List<OWLClass> sorted = unsat.stream()
                    .sorted(Comparator.comparing(c -> c.getIRI().toString()))
                    .toList();
            for (OWLClass cls : sorted) {
                if (deadline.remainingMillis() < 100L) {
                    return null;
                }
                OWLSubClassOfAxiom unsatAx = df.getOWLSubClassOfAxiom(cls, df.getOWLNothing());
                Set<OWLAxiom> j = gen.getExplanation(unsatAx);
                if (j == null || j.isEmpty()) {
                    return null;
                }
                justifications.put(cls, j);
            }
        } catch (RuntimeException e) {
            return null;
        } finally {
            tracking.disposeAll();
        }

        // Build dependency edges: cls depends on target if J(target) is a strict subset of J(cls),
        // or if J(target) == J(cls) and target != cls (mutually dependent root cycle),
        // or if target appears in J(cls)'s signature while cls does not appear in J(target).
        Map<OWLClass, Set<OWLClass>> deps = new LinkedHashMap<>();
        for (OWLClass c : unsat) {
            deps.put(c, new LinkedHashSet<>());
        }
        List<Map<String, String>> edges = new ArrayList<>();
        Set<String> seenEdges = new LinkedHashSet<>();

        for (OWLClass cls : justifications.keySet()) {
            Set<OWLAxiom> jCls = justifications.get(cls);
            Set<OWLEntity> sigCls = signatureOf(jCls);
            for (OWLClass other : justifications.keySet()) {
                if (cls.equals(other)) {
                    continue;
                }
                Set<OWLAxiom> jOther = justifications.get(other);
                if (jCls.containsAll(jOther) && jOther.size() < jCls.size()) {
                    addEdge(cls, other, "justification_superset", deps, edges, seenEdges);
                } else if (jCls.equals(jOther)) {
                    addEdge(cls, other, "equivalent_justification", deps, edges, seenEdges);
                } else if (sigCls.contains(other) && !signatureOf(jOther).contains(cls)) {
                    addEdge(cls, other, "justification_signature_reference", deps, edges, seenEdges);
                }
            }
        }

        // Supplement with structural edges when justifications only captured an indirect path
        // that still respects strict dependency direction.
        Map<String, Object> out = partitionByScc(unsat, deps, edges);
        out.put("method", "justification_based");
        return out;
    }

    private static Map<String, Object> classifyStructural(OWLOntology active,
            Set<OWLClass> unsat, String fallbackReason) {
        Set<OWLOntology> closure = active.getImportsClosure();
        Map<OWLClass, Set<OWLClass>> deps = new LinkedHashMap<>();
        for (OWLClass c : unsat) {
            deps.put(c, new LinkedHashSet<>());
        }
        List<Map<String, String>> edges = new ArrayList<>();
        Set<String> seenEdges = new LinkedHashSet<>();

        for (OWLClass cls : unsat) {
            Set<OWLObjectProperty> existentialProps = new LinkedHashSet<>();
            List<OWLClassExpression> superAndEquiv = new ArrayList<>();
            EntitySearcher.getSuperClasses(cls, closure).forEach(superAndEquiv::add);
            EntitySearcher.getEquivalentClasses(cls, closure).forEach(superAndEquiv::add);

            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, closure)) {
                collectUnsatDeps(cls, sup, unsat, deps, edges, seenEdges, "subclass_of", existentialProps);
            }
            for (OWLClassExpression eq : EntitySearcher.getEquivalentClasses(cls, closure)) {
                collectUnsatDeps(cls, eq, unsat, deps, edges, seenEdges, "equivalent_class", existentialProps);
            }
            for (OWLClassExpression expr : superAndEquiv) {
                collectDomainRangeUnsatDeps(cls, expr, closure, unsat, deps, edges, seenEdges);
                collectAllValuesUnsatDeps(cls, expr, existentialProps, unsat, deps, edges, seenEdges);
            }
        }

        // GCI propagation: (cls and ...) SubClassOf Unsat
        for (OWLOntology ont : closure) {
            for (OWLClassAxiom gciAx : ont.getGeneralClassAxioms()) {
                if (!(gciAx instanceof OWLSubClassOfAxiom gci)) {
                    continue;
                }
                for (OWLClassExpression lhsConj : gci.getSubClass().asConjunctSet()) {
                    if (!lhsConj.isAnonymous() && unsat.contains(lhsConj.asOWLClass())) {
                        OWLClass cls = lhsConj.asOWLClass();
                        collectUnsatDeps(cls, gci.getSuperClass(), unsat, deps, edges, seenEdges,
                                "gci_subclass", new LinkedHashSet<>());
                    }
                }
            }
        }

        Map<String, Object> out = partitionByScc(unsat, deps, edges);
        out.put("method", "structural");
        if (fallbackReason != null) {
            out.put("fallback_reason", fallbackReason);
        }
        return out;
    }

    /**
     * Partitions unsatisfiable classes using Tarjan's strongly connected components on the
     * dependency graph. An SCC with no outgoing edge to another SCC is a root SCC (so mutually
     * equivalent unsatisfiable classes are both preserved as roots rather than cancelling each
     * other out).
     */
    private static Map<String, Object> partitionByScc(Set<OWLClass> unsat,
            Map<OWLClass, Set<OWLClass>> deps, List<Map<String, String>> edges) {
        List<List<OWLClass>> sccs = tarjanSccs(unsat, deps);
        Map<OWLClass, Integer> nodeToScc = new HashMap<>();
        for (int i = 0; i < sccs.size(); i++) {
            for (OWLClass c : sccs.get(i)) {
                nodeToScc.put(c, i);
            }
        }

        Set<OWLClass> roots = new LinkedHashSet<>();
        Set<OWLClass> derived = new LinkedHashSet<>();
        List<List<String>> rootCycles = new ArrayList<>();

        for (int i = 0; i < sccs.size(); i++) {
            List<OWLClass> scc = sccs.get(i);
            boolean reachesOtherScc = false;
            for (OWLClass c : scc) {
                for (OWLClass target : deps.getOrDefault(c, Set.of())) {
                    Integer targetScc = nodeToScc.get(target);
                    if (targetScc != null && targetScc != i) {
                        reachesOtherScc = true;
                        break;
                    }
                }
                if (reachesOtherScc) {
                    break;
                }
            }
            if (reachesOtherScc) {
                derived.addAll(scc);
            } else {
                roots.addAll(scc);
                if (scc.size() > 1) {
                    rootCycles.add(scc.stream()
                            .map(c -> c.getIRI().toString())
                            .sorted()
                            .toList());
                }
            }
        }

        List<String> rootIris = roots.stream()
                .map(c -> c.getIRI().toString())
                .sorted()
                .toList();
        List<String> derivedIris = derived.stream()
                .map(c -> c.getIRI().toString())
                .sorted()
                .toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("root_unsatisfiable", rootIris);
        out.put("derived_unsatisfiable", derivedIris);
        out.put("dependency_edges", edges);
        if (!rootCycles.isEmpty()) {
            out.put("root_cycles", rootCycles);
        }
        return out;
    }

    private static List<List<OWLClass>> tarjanSccs(Set<OWLClass> nodes,
            Map<OWLClass, Set<OWLClass>> edges) {
        Map<OWLClass, Integer> indexMap = new HashMap<>();
        Map<OWLClass, Integer> lowlink = new HashMap<>();
        Set<OWLClass> onStack = new HashSet<>();
        Deque<OWLClass> stack = new ArrayDeque<>();
        List<List<OWLClass>> result = new ArrayList<>();
        int[] index = {0};

        List<OWLClass> orderedNodes = nodes.stream()
                .sorted(Comparator.comparing(c -> c.getIRI().toString()))
                .toList();
        for (OWLClass v : orderedNodes) {
            if (!indexMap.containsKey(v)) {
                strongConnect(v, edges, index, indexMap, lowlink, onStack, stack, result);
            }
        }
        return result;
    }

    private static void strongConnect(OWLClass v, Map<OWLClass, Set<OWLClass>> edges,
            int[] index, Map<OWLClass, Integer> indexMap, Map<OWLClass, Integer> lowlink,
            Set<OWLClass> onStack, Deque<OWLClass> stack, List<List<OWLClass>> result) {
        indexMap.put(v, index[0]);
        lowlink.put(v, index[0]);
        index[0]++;
        stack.push(v);
        onStack.add(v);

        for (OWLClass w : edges.getOrDefault(v, Set.of())) {
            if (!indexMap.containsKey(w)) {
                strongConnect(w, edges, index, indexMap, lowlink, onStack, stack, result);
                lowlink.put(v, Math.min(lowlink.get(v), lowlink.get(w)));
            } else if (onStack.contains(w)) {
                lowlink.put(v, Math.min(lowlink.get(v), indexMap.get(w)));
            }
        }

        if (lowlink.get(v).equals(indexMap.get(v))) {
            List<OWLClass> component = new ArrayList<>();
            while (true) {
                OWLClass w = stack.pop();
                onStack.remove(w);
                component.add(w);
                if (w.equals(v)) {
                    break;
                }
            }
            result.add(component);
        }
    }

    private static void collectUnsatDeps(OWLClass cls, OWLClassExpression expr,
            Set<OWLClass> unsat, Map<OWLClass, Set<OWLClass>> deps,
            List<Map<String, String>> edges, Set<String> seenEdges, String directVia,
            Set<OWLObjectProperty> existentialProps) {
        for (OWLClassExpression c : expr.asConjunctSet()) {
            if (c instanceof OWLObjectIntersectionOf and) {
                for (OWLClassExpression op : and.getOperands()) {
                    collectUnsatDeps(cls, op, unsat, deps, edges, seenEdges, directVia, existentialProps);
                }
            } else if (!c.isAnonymous() && unsat.contains(c.asOWLClass()) && !c.asOWLClass().equals(cls)) {
                addEdge(cls, c.asOWLClass(), directVia, deps, edges, seenEdges);
            } else if (c instanceof OWLObjectSomeValuesFrom sv) {
                if (!sv.getProperty().isAnonymous()) {
                    existentialProps.add(sv.getProperty().asOWLObjectProperty());
                }
                collectUnsatInFiller(cls, sv.getFiller(), "some_values_from", unsat, deps, edges, seenEdges);
            } else if (c instanceof OWLObjectMinCardinality mc && mc.getCardinality() >= 1) {
                if (!mc.getProperty().isAnonymous()) {
                    existentialProps.add(mc.getProperty().asOWLObjectProperty());
                }
                collectUnsatInFiller(cls, mc.getFiller(), "min_cardinality", unsat, deps, edges, seenEdges);
            } else if (c instanceof OWLObjectExactCardinality ec && ec.getCardinality() >= 1) {
                if (!ec.getProperty().isAnonymous()) {
                    existentialProps.add(ec.getProperty().asOWLObjectProperty());
                }
                collectUnsatInFiller(cls, ec.getFiller(), "exact_cardinality", unsat, deps, edges, seenEdges);
            }
        }
    }

    private static void collectUnsatInFiller(OWLClass cls, OWLClassExpression filler, String via,
            Set<OWLClass> unsat, Map<OWLClass, Set<OWLClass>> deps,
            List<Map<String, String>> edges, Set<String> seenEdges) {
        for (OWLClassExpression conj : filler.asConjunctSet()) {
            if (!conj.isAnonymous() && unsat.contains(conj.asOWLClass()) && !conj.asOWLClass().equals(cls)) {
                addEdge(cls, conj.asOWLClass(), via, deps, edges, seenEdges);
            }
        }
    }

    private static void collectAllValuesUnsatDeps(OWLClass cls, OWLClassExpression expr,
            Set<OWLObjectProperty> existentialProps, Set<OWLClass> unsat,
            Map<OWLClass, Set<OWLClass>> deps, List<Map<String, String>> edges,
            Set<String> seenEdges) {
        if (existentialProps.isEmpty()) {
            return;
        }
        for (OWLClassExpression c : expr.asConjunctSet()) {
            if (c instanceof OWLObjectAllValuesFrom av && !av.getProperty().isAnonymous()
                    && existentialProps.contains(av.getProperty().asOWLObjectProperty())) {
                collectUnsatInFiller(cls, av.getFiller(), "all_values_from", unsat, deps, edges, seenEdges);
            }
        }
    }

    private static void collectDomainRangeUnsatDeps(OWLClass cls, OWLClassExpression expr,
            Set<OWLOntology> closure, Set<OWLClass> unsat, Map<OWLClass, Set<OWLClass>> deps,
            List<Map<String, String>> edges, Set<String> seenEdges) {
        for (OWLClassExpression c : expr.asConjunctSet()) {
            OWLObjectPropertyExpression prop = null;
            if (c instanceof OWLObjectSomeValuesFrom sv) {
                prop = sv.getProperty();
            } else if (c instanceof OWLObjectMinCardinality mc && mc.getCardinality() >= 1) {
                prop = mc.getProperty();
            } else if (c instanceof OWLObjectExactCardinality ec && ec.getCardinality() >= 1) {
                prop = ec.getProperty();
            }
            if (prop != null && !prop.isAnonymous()) {
                for (OWLObjectProperty ancestorProp : propertyAndSuperProperties(
                        prop.asOWLObjectProperty(), closure)) {
                    for (OWLClassExpression dom : EntitySearcher.getDomains(ancestorProp, closure)) {
                        collectUnsatInFiller(cls, dom, "property_domain", unsat, deps, edges, seenEdges);
                    }
                    for (OWLClassExpression rng : EntitySearcher.getRanges(ancestorProp, closure)) {
                        collectUnsatInFiller(cls, rng, "property_range", unsat, deps, edges, seenEdges);
                    }
                }
            }
        }
    }

    private static Set<OWLObjectProperty> propertyAndSuperProperties(OWLObjectProperty prop,
            Set<OWLOntology> closure) {
        Set<OWLObjectProperty> visited = new LinkedHashSet<>();
        Deque<OWLObjectProperty> queue = new ArrayDeque<>();
        visited.add(prop);
        queue.add(prop);
        while (!queue.isEmpty()) {
            OWLObjectProperty cur = queue.poll();
            for (OWLObjectPropertyExpression sup : EntitySearcher.getSuperProperties(cur, closure)) {
                if (!sup.isAnonymous() && visited.add(sup.asOWLObjectProperty())) {
                    queue.add(sup.asOWLObjectProperty());
                }
            }
        }
        return visited;
    }

    private static void addEdge(OWLClass cls, OWLClass target, String via,
            Map<OWLClass, Set<OWLClass>> deps, List<Map<String, String>> edges,
            Set<String> seenEdges) {
        deps.computeIfAbsent(cls, k -> new LinkedHashSet<>()).add(target);
        String key = cls.getIRI() + "|" + target.getIRI() + "|" + via;
        if (seenEdges.add(key)) {
            edges.add(Map.of(
                    "derived", cls.getIRI().toString(),
                    "depends_on", target.getIRI().toString(),
                    "via", via));
        }
    }

    private static Set<OWLEntity> signatureOf(Set<OWLAxiom> axioms) {
        Set<OWLEntity> sig = new HashSet<>();
        for (OWLAxiom ax : axioms) {
            sig.addAll(ax.getSignature());
        }
        return sig;
    }

    private static OWLOntology cloneClosure(OWLOntology active) {
        Set<OWLAxiom> axioms = new LinkedHashSet<>();
        for (OWLOntology ont : active.getImportsClosure()) {
            axioms.addAll(ont.getAxioms());
        }
        OWLOntologyManager mgr = OwlManagers.create();
        try {
            return mgr.createOntology(axioms);
        } catch (OWLOntologyCreationException e) {
            return null;
        }
    }
}
