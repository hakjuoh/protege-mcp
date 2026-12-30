package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService;

/**
 * Reiter HS-Tree (breadth-first iterative minimal hitting-set) solver for computing
 * minimum-cardinality, subset-minimal repair plans across an arbitrary number of OWL
 * justifications, ranked by ownership and blast radius.
 */
final class MinimalHittingSetSolver {

    private static final int MAX_RETURNED_PLANS = 10;
    private static final int MAX_COLLECTED_PLANS = 40;
    private static final int MAX_TREE_NODES = 4_096;
    private static final int MAX_DEPTH = 12;

    private MinimalHittingSetSolver() {
    }

    static List<Map<String, Object>> proposeRepairCandidates(
            List<Set<OWLAxiom>> justifications, OWLOntology active) {
        if (justifications == null || justifications.isEmpty() || active == null) {
            return List.of();
        }
        List<Set<OWLAxiom>> nonEmpty = justifications.stream()
                .filter(j -> j != null && !j.isEmpty())
                .toList();
        if (nonEmpty.isEmpty()) {
            return List.of();
        }

        // Remove supersets among justifications: hitting a subset automatically hits every superset.
        List<Set<OWLAxiom>> minimalJusts = reduceSubsumed(nonEmpty);

        // Precompute axiom ranking scores (coverage, ownership, blast radius) once.
        Map<OWLAxiom, Integer> coverage = new HashMap<>();
        Map<OWLAxiom, Boolean> owned = new HashMap<>();
        Map<OWLAxiom, Integer> blast = new HashMap<>();
        Set<OWLAxiom> universe = new LinkedHashSet<>();
        for (Set<OWLAxiom> j : nonEmpty) {
            for (OWLAxiom ax : j) {
                universe.add(ax);
                coverage.merge(ax, 1, Integer::sum);
            }
        }
        for (OWLAxiom ax : universe) {
            owned.put(ax, active.containsAxiom(ax));
            blast.put(ax, blastRadius(ax, active));
        }

        Comparator<OWLAxiom> axiomOrder = Comparator
                .<OWLAxiom>comparingInt(ax -> coverage.getOrDefault(ax, 0)).reversed()
                .thenComparing(ax -> !owned.getOrDefault(ax, false))
                .thenComparingInt(ax -> blast.getOrDefault(ax, 0))
                .thenComparing(OWLAxiom::toString);

        // BFS Reiter HS-Tree: discovers minimal hitting sets in non-decreasing cardinality order.
        List<Set<OWLAxiom>> minimalPlans = new ArrayList<>();
        Set<Set<OWLAxiom>> visitedStates = new LinkedHashSet<>();
        Deque<Set<OWLAxiom>> queue = new ArrayDeque<>();
        queue.add(Set.of());
        visitedStates.add(Set.of());

        int nodesExpanded = 0;
        boolean searchComplete = true;

        while (!queue.isEmpty()) {
            if (nodesExpanded >= MAX_TREE_NODES || minimalPlans.size() >= MAX_COLLECTED_PLANS) {
                searchComplete = false;
                break;
            }
            Set<OWLAxiom> current = queue.poll();
            if (!isMinimal(current, minimalPlans)) {
                continue;
            }
            Set<OWLAxiom> uncovered = pickSmallestUncovered(current, minimalJusts);
            if (uncovered == null) {
                minimalPlans.add(current);
                continue;
            }
            if (current.size() >= MAX_DEPTH) {
                searchComplete = false;
                continue;
            }
            nodesExpanded++;
            List<OWLAxiom> sortedBranches = new ArrayList<>(uncovered);
            sortedBranches.sort(axiomOrder);
            for (OWLAxiom ax : sortedBranches) {
                Set<OWLAxiom> next = new LinkedHashSet<>(current);
                next.add(ax);
                if (isMinimal(next, minimalPlans) && visitedStates.add(next)) {
                    queue.add(next);
                }
            }
        }

        boolean exactMhs = !minimalPlans.isEmpty();
        List<Set<OWLAxiom>> plansToRank = new ArrayList<>(minimalPlans);
        if (plansToRank.isEmpty()) {
            // Budget fallback if minimal hitting set depth exceeded MAX_DEPTH or MAX_TREE_NODES
            List<OWLAxiom> topSingles = universe.stream()
                    .sorted(axiomOrder)
                    .limit(MAX_RETURNED_PLANS)
                    .toList();
            for (OWLAxiom ax : topSingles) {
                plansToRank.add(Set.of(ax));
            }
        }

        final boolean complete = searchComplete;
        Set<OWLOntology> closure = active.getImportsClosure();
        return plansToRank.stream()
                .sorted(Comparator
                        .<Set<OWLAxiom>>comparingInt(p -> coveredJustifications(p, nonEmpty)).reversed()
                        .thenComparingInt(Set::size)
                        .thenComparing(p -> !allOwned(p, owned))
                        .thenComparingInt(p -> totalBlastRadius(p, blast))
                        .thenComparing(Object::toString))
                .limit(MAX_RETURNED_PLANS)
                .map(plan -> renderPlan(plan, nonEmpty, owned, blast, closure, exactMhs, complete))
                .toList();
    }

    private static Map<String, Object> renderPlan(Set<OWLAxiom> plan,
            List<Set<OWLAxiom>> allJustifications, Map<OWLAxiom, Boolean> owned,
            Map<OWLAxiom, Integer> blast, Set<OWLOntology> closure,
            boolean exactMhs, boolean searchComplete) {
        OWLAxiom primary = plan.iterator().next();
        String action = primary instanceof OWLDisjointClassesAxiom
                ? "review_disjointness"
                : (primary instanceof OWLObjectPropertyDomainAxiom
                        || primary instanceof OWLObjectPropertyRangeAxiom)
                        ? "weaken_domain_range"
                        : "remove_or_weaken_axiom";
        List<Map<String, Object>> axRows = plan.stream()
                .map(ax -> {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("axiom_type", ax.getAxiomType().getName());
                    r.put("manchester", LogicalRenderingService.renderAxiom(ax, closure).get("manchester"));
                    r.put("owned", owned.getOrDefault(ax, false));
                    return r;
                })
                .toList();
        int covered = coveredJustifications(plan, allJustifications);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("action", action);
        m.put("plan_size", plan.size());
        m.put("justifications_covered", covered);
        m.put("minimal_hitting_set", exactMhs && covered == allJustifications.size());
        m.put("search_complete", searchComplete);
        m.put("owned_axioms_only", allOwned(plan, owned));
        m.put("blast_radius", totalBlastRadius(plan, blast));
        m.put("axiom_type", primary.getAxiomType().getName());
        m.put("manchester", LogicalRenderingService.renderAxiom(primary, closure).get("manchester"));
        m.put("axioms", axRows);
        return m;
    }

    private static List<Set<OWLAxiom>> reduceSubsumed(List<Set<OWLAxiom>> justifications) {
        List<Set<OWLAxiom>> sorted = new ArrayList<>(justifications);
        sorted.sort(Comparator.comparingInt(Set::size));
        List<Set<OWLAxiom>> minimal = new ArrayList<>();
        for (Set<OWLAxiom> cand : sorted) {
            boolean subsumed = false;
            for (Set<OWLAxiom> prev : minimal) {
                if (cand.containsAll(prev)) {
                    subsumed = true;
                    break;
                }
            }
            if (!subsumed) {
                minimal.add(cand);
            }
        }
        return minimal;
    }

    private static Set<OWLAxiom> pickSmallestUncovered(Set<OWLAxiom> current,
            List<Set<OWLAxiom>> justifications) {
        Set<OWLAxiom> smallest = null;
        for (Set<OWLAxiom> j : justifications) {
            if (Collections.disjoint(current, j)) {
                if (smallest == null || j.size() < smallest.size()) {
                    smallest = j;
                }
            }
        }
        return smallest;
    }

    private static int coveredJustifications(Set<OWLAxiom> plan, List<Set<OWLAxiom>> justifications) {
        int count = 0;
        for (Set<OWLAxiom> j : justifications) {
            if (!Collections.disjoint(plan, j)) {
                count++;
            }
        }
        return count;
    }

    private static boolean isMinimal(Set<OWLAxiom> candidate, List<Set<OWLAxiom>> existing) {
        for (Set<OWLAxiom> prev : existing) {
            if (candidate.containsAll(prev)) {
                return false;
            }
        }
        return true;
    }

    private static boolean allOwned(Set<OWLAxiom> plan, Map<OWLAxiom, Boolean> owned) {
        for (OWLAxiom ax : plan) {
            if (!owned.getOrDefault(ax, false)) {
                return false;
            }
        }
        return true;
    }

    private static int totalBlastRadius(Set<OWLAxiom> plan, Map<OWLAxiom, Integer> blast) {
        int sum = 0;
        for (OWLAxiom ax : plan) {
            sum += blast.getOrDefault(ax, 0);
        }
        return sum;
    }

    private static int blastRadius(OWLAxiom ax, OWLOntology active) {
        return ax.getSignature().stream()
                .mapToInt(e -> active.getReferencingAxioms(e).size())
                .sum();
    }
}
