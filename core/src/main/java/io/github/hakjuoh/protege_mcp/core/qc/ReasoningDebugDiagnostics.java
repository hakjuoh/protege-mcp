package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService;

/**
 * Deterministic reasoning diagnostics for {@code get_unsatisfiable_classes},
 * {@code get_explanations}/{@code explain_entailment}, and {@code explain_inconsistency}:
 * root-vs-derived unsatisfiability partitioning, missing-entailment diagnosis, ordered derivation
 * steps, and blast-radius-ranked minimal repair candidates.
 */
public final class ReasoningDebugDiagnostics {

    private ReasoningDebugDiagnostics() {
    }

    public static Map<String, Object> classifyRootCauses(OWLOntology active,
            Set<OWLClass> unsatClasses) {
        if (active == null || unsatClasses == null || unsatClasses.isEmpty()) {
            return Map.of(
                    "root_unsatisfiable", List.of(),
                    "derived_unsatisfiable", List.of(),
                    "dependency_edges", List.of());
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        Set<OWLClass> unsat = new LinkedHashSet<>();
        for (OWLClass c : unsatClasses) {
            if (!c.isOWLNothing()) {
                unsat.add(c);
            }
        }
        List<Map<String, String>> edges = new ArrayList<>();
        Set<OWLClass> derived = new LinkedHashSet<>();
        for (OWLClass cls : unsat) {
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, closure)) {
                if (!sup.isAnonymous() && unsat.contains(sup.asOWLClass()) && !sup.asOWLClass().equals(cls)) {
                    derived.add(cls);
                    edges.add(Map.of(
                            "derived", cls.getIRI().toString(),
                            "depends_on", sup.asOWLClass().getIRI().toString(),
                            "via", "subclass_of"));
                } else if (sup instanceof OWLObjectSomeValuesFrom sv
                        && !sv.getFiller().isAnonymous()
                        && unsat.contains(sv.getFiller().asOWLClass())) {
                    derived.add(cls);
                    edges.add(Map.of(
                            "derived", cls.getIRI().toString(),
                            "depends_on", sv.getFiller().asOWLClass().getIRI().toString(),
                            "via", "some_values_from"));
                }
            }
        }
        List<String> roots = unsat.stream()
                .filter(c -> !derived.contains(c))
                .map(c -> c.getIRI().toString())
                .sorted().toList();
        List<String> derivedList = derived.stream()
                .map(c -> c.getIRI().toString())
                .sorted().toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("root_unsatisfiable", roots);
        out.put("derived_unsatisfiable", derivedList);
        out.put("dependency_edges", edges);
        return out;
    }

    public static Map<String, Object> diagnoseMissingEntailment(OWLOntology active, OWLAxiom target) {
        Map<String, Object> diag = new LinkedHashMap<>();
        if (active == null || target == null) {
            diag.put("diagnosed", false);
            return diag;
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        diag.put("diagnosed", true);
        diag.put("target_axiom_type", target.getAxiomType().getName());

        if (target instanceof OWLSubClassOfAxiom sc
                && !sc.getSubClass().isAnonymous()
                && !sc.getSuperClass().isAnonymous()) {
            OWLClass sub = sc.getSubClass().asOWLClass();
            OWLClass sup = sc.getSuperClass().asOWLClass();
            Set<OWLClass> subAnc = ancestors(sub, closure);
            Set<OWLClass> supAnc = ancestors(sup, closure);
            List<String> common = subAnc.stream()
                    .filter(supAnc::contains)
                    .filter(c -> !c.isOWLThing())
                    .map(c -> c.getIRI().toString())
                    .sorted().toList();
            diag.put("nearest_common_ancestors", common);

            List<String> supRestrictions = new ArrayList<>();
            for (OWLClassExpression expr : EntitySearcher.getSuperClasses(sup, closure)) {
                if (expr.isAnonymous()) {
                    supRestrictions.add(LogicalRenderingService.renderAxiom(
                            active.getOWLOntologyManager().getOWLDataFactory()
                                    .getOWLSubClassOfAxiom(sup, expr), closure)
                            .get("manchester").toString());
                }
            }
            for (OWLClassExpression expr : EntitySearcher.getEquivalentClasses(sup, closure)) {
                if (expr.isAnonymous()) {
                    supRestrictions.add(LogicalRenderingService.renderAxiom(
                            active.getOWLOntologyManager().getOWLDataFactory()
                                    .getOWLEquivalentClassesAxiom(sup, expr), closure)
                            .get("manchester").toString());
                }
            }
            diag.put("missing_superclass_conditions", supRestrictions);
            diag.put("open_world_hints", List.of(
                    "OWL uses the Open World Assumption: asserted SubClassOf alone does not entail "
                            + "membership in a defined EquivalentClasses(sup, ...) unless all necessary "
                            + "and sufficient restrictions on sup are entailed for sub."));
        } else {
            diag.put("open_world_hints", List.of(
                    "Target axiom is not entailed under the active imports closure; check missing "
                            + "domain/range, SubClassOf, or EquivalentClasses axioms."));
        }
        return diag;
    }

    public static List<Map<String, Object>> buildDerivationSteps(Set<OWLAxiom> justification,
            Set<OWLOntology> closure) {
        if (justification == null || justification.isEmpty()) {
            return List.of();
        }
        List<OWLAxiom> ordered = justification.stream()
                .sorted(Comparator.comparingInt(ReasoningDebugDiagnostics::stepPriority)
                        .thenComparing(OWLAxiom::toString))
                .toList();
        List<Map<String, Object>> steps = new ArrayList<>(ordered.size());
        int step = 1;
        for (OWLAxiom ax : ordered) {
            Map<String, Object> rendered = LogicalRenderingService.renderAxiom(ax, closure);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("step", step++);
            row.put("axiom_type", ax.getAxiomType().getName());
            row.put("manchester", rendered.get("manchester"));
            if (rendered.get("semi_formal") != null) {
                row.put("semi_formal", rendered.get("semi_formal"));
            }
            steps.add(row);
        }
        return steps;
    }

    public static List<Map<String, Object>> proposeRepairCandidates(
            List<Set<OWLAxiom>> justifications, OWLOntology active) {
        if (justifications == null || justifications.isEmpty() || active == null) {
            return List.of();
        }
        Map<OWLAxiom, Integer> hitCount = new LinkedHashMap<>();
        for (Set<OWLAxiom> just : justifications) {
            for (OWLAxiom ax : just) {
                hitCount.merge(ax, 1, Integer::sum);
            }
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        return hitCount.entrySet().stream()
                .sorted(Comparator.<Map.Entry<OWLAxiom, Integer>>comparingInt(Map.Entry::getValue)
                        .reversed()
                        .thenComparingInt(e -> blastRadius(e.getKey(), active))
                        .thenComparing(e -> e.getKey().toString()))
                .limit(10)
                .map(e -> {
                    OWLAxiom ax = e.getKey();
                    String action = ax instanceof OWLDisjointClassesAxiom
                            ? "review_disjointness"
                            : (ax instanceof OWLObjectPropertyDomainAxiom
                                    || ax instanceof OWLObjectPropertyRangeAxiom)
                                    ? "weaken_domain_range"
                                    : "remove_or_weaken_axiom";
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("action", action);
                    m.put("justifications_covered", e.getValue());
                    m.put("blast_radius", blastRadius(ax, active));
                    m.put("axiom_type", ax.getAxiomType().getName());
                    m.put("manchester", LogicalRenderingService.renderAxiom(ax, closure).get("manchester"));
                    return m;
                })
                .toList();
    }

    private static int stepPriority(OWLAxiom ax) {
        if (ax instanceof OWLSubClassOfAxiom) return 1;
        if (ax instanceof OWLEquivalentClassesAxiom) return 2;
        if (ax instanceof OWLObjectPropertyDomainAxiom || ax instanceof OWLObjectPropertyRangeAxiom) return 3;
        if (ax instanceof OWLDisjointClassesAxiom) return 4;
        return 5;
    }

    private static int blastRadius(OWLAxiom ax, OWLOntology active) {
        return ax.getSignature().stream()
                .mapToInt(e -> active.getReferencingAxioms(e).size())
                .sum();
    }

    private static Set<OWLClass> ancestors(OWLClass cls, Set<OWLOntology> closure) {
        Set<OWLClass> visited = new LinkedHashSet<>();
        java.util.ArrayDeque<OWLClass> q = new java.util.ArrayDeque<>();
        q.add(cls);
        while (!q.isEmpty()) {
            OWLClass cur = q.poll();
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cur, closure)) {
                if (!sup.isAnonymous() && visited.add(sup.asOWLClass())) {
                    q.add(sup.asOWLClass());
                }
            }
        }
        return visited;
    }
}
