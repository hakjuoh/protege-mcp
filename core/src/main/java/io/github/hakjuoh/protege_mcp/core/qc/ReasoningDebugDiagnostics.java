package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataAllValuesFrom;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectComplementOf;
import org.semanticweb.owlapi.model.OWLObjectMaxCardinality;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService;

/**
 * Deterministic reasoning diagnostics facade for {@code get_unsatisfiable_classes},
 * {@code get_explanations}/{@code explain_entailment}, and {@code explain_inconsistency}:
 * root-vs-derived unsatisfiability partitioning, missing-entailment structural diagnosis,
 * causal derivation steps, and Reiter HS-Tree minimal hitting-set repair candidates.
 */
public final class ReasoningDebugDiagnostics {

    private static final int MAX_NEAREST_COMMON_ANCESTORS = 200;
    private static final int MAX_OWA_BLOCKERS = 100;
    private static final int MAX_MISSING_CONJUNCTS = 100;
    private static final int MAX_PROPERTY_GAPS = 100;
    private static final int MAX_MISSING_SUPERCLASS_CONDITIONS = 100;

    private ReasoningDebugDiagnostics() {
    }

    public static Map<String, Object> classifyRootCauses(OWLOntology active,
            Set<OWLClass> unsatClasses) {
        return UnsatisfiabilityRootClassifier.classify(active, unsatClasses);
    }

    public static Map<String, Object> classifyRootCauses(OWLOntology active,
            Set<OWLClass> unsatClasses, OWLReasonerFactory reasonerFactory, long timeoutMs) {
        return UnsatisfiabilityRootClassifier.classify(active, unsatClasses, reasonerFactory, timeoutMs);
    }

    public static List<Map<String, Object>> buildDerivationSteps(Set<OWLAxiom> justification,
            Set<OWLOntology> closure) {
        return CausalDerivationBuilder.build(justification, closure);
    }

    public static List<Map<String, Object>> proposeRepairCandidates(
            List<Set<OWLAxiom>> justifications, OWLOntology active) {
        return MinimalHittingSetSolver.proposeRepairCandidates(justifications, active);
    }

    public static Map<String, Object> diagnoseMissingEntailment(OWLOntology active, OWLAxiom target) {
        Map<String, Object> diag = new LinkedHashMap<>();
        if (active == null || target == null) {
            diag.put("diagnosed", false);
            return diag;
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        diag.put("diagnosed", true);
        diag.put("review_required", true);
        diag.put("target_axiom_type", target.getAxiomType().getName());

        if (target instanceof OWLSubClassOfAxiom sc
                && !sc.getSubClass().isAnonymous() && !sc.getSuperClass().isAnonymous()) {
            diagnoseClassInclusion(active, closure, sc.getSubClass().asOWLClass(),
                    sc.getSuperClass().asOWLClass(), diag);
        } else if (target instanceof OWLEquivalentClassesAxiom eq) {
            List<OWLClassExpression> named = eq.getClassExpressionsAsList().stream()
                    .filter(e -> !e.isAnonymous()).toList();
            if (named.size() >= 2) {
                diagnoseClassInclusion(active, closure, named.get(0).asOWLClass(),
                        named.get(1).asOWLClass(), diag);
            } else {
                emptyMissingFields(diag);
            }
        } else if (target instanceof OWLClassAssertionAxiom ca
                && !ca.getClassExpression().isAnonymous() && ca.getIndividual().isNamed()) {
            diagnoseClassAssertion(active, closure, ca.getIndividual().asOWLNamedIndividual(),
                    ca.getClassExpression().asOWLClass(), diag);
        } else {
            emptyMissingFields(diag);
        }
        return diag;
    }

    private static void emptyMissingFields(Map<String, Object> diag) {
        diag.put("lacks_equivalent_definition", true);
        diag.put("owa_blockers", List.of());
        diag.put("missing_conjuncts", List.of());
        diag.put("property_gaps", List.of());
    }

    private static void diagnoseClassInclusion(OWLOntology active, Set<OWLOntology> closure,
            OWLClass sub, OWLClass sup, Map<String, Object> diag) {
        Set<OWLClass> subAnc = ancestors(sub, closure);
        Set<OWLClass> supAnc = ancestors(sup, closure);
        List<String> common = nearestCommonAncestors(subAnc, supAnc, closure).stream()
                .map(c -> c.getIRI().toString())
                .sorted().toList();
        putBoundedList(diag, "nearest_common_ancestors", common, MAX_NEAREST_COMMON_ANCESTORS);

        boolean hasEquiv = !EntitySearcher.getEquivalentClasses(sup, closure).isEmpty();
        diag.put("lacks_equivalent_definition", !hasEquiv);

        Set<OWLClassExpression> subExprs = collectClassConjuncts(sub, closure);
        List<Map<String, Object>> missingConjuncts = new ArrayList<>();
        List<String> supRestrictions = new ArrayList<>();
        List<Map<String, Object>> owaBlockers = new ArrayList<>();

        for (OWLClassExpression expr : subExprs) {
            collectOwaBlockers(expr, closure, owaBlockers);
        }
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
                for (OWLClassExpression conj : expr.asConjunctSet()) {
                    if (!subExprs.contains(conj) && (conj.isAnonymous()
                            || (!sub.equals(conj.asOWLClass()) && !subAnc.contains(conj.asOWLClass())))) {
                        var ax = active.getOWLOntologyManager().getOWLDataFactory()
                                .getOWLSubClassOfAxiom(sub, conj);
                        var rendered = LogicalRenderingService.renderAxiom(ax, closure);
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("manchester", HeadlessEntitySupport.renderObject(conj, closure));
                        if (rendered.get("semi_formal") != null) {
                            row.put("semi_formal", rendered.get("semi_formal"));
                        }
                        missingConjuncts.add(row);
                    }
                }
            }
        }

        List<Map<String, Object>> propertyGaps = detectPropertyGaps(subExprs, closure);
        putBoundedList(diag, "missing_superclass_conditions", supRestrictions,
                MAX_MISSING_SUPERCLASS_CONDITIONS);
        putBoundedList(diag, "owa_blockers", owaBlockers, MAX_OWA_BLOCKERS);
        putBoundedList(diag, "missing_conjuncts", missingConjuncts, MAX_MISSING_CONJUNCTS);
        putBoundedList(diag, "property_gaps", propertyGaps, MAX_PROPERTY_GAPS);
    }

    private static void diagnoseClassAssertion(OWLOntology active, Set<OWLOntology> closure,
            OWLNamedIndividual ind, OWLClass targetCls, Map<String, Object> diag) {
        boolean hasEquiv = !EntitySearcher.getEquivalentClasses(targetCls, closure).isEmpty();
        diag.put("lacks_equivalent_definition", !hasEquiv);
        Set<OWLClassExpression> indTypes = new LinkedHashSet<>(EntitySearcher.getTypes(ind, closure));
        List<Map<String, Object>> owaBlockers = new ArrayList<>();
        for (OWLClassExpression t : indTypes) {
            collectOwaBlockers(t, closure, owaBlockers);
        }
        List<Map<String, Object>> missingConjuncts = new ArrayList<>();
        Set<OWLObjectProperty> assertedProps = new LinkedHashSet<>();
        for (OWLOntology o : closure) {
            for (OWLObjectPropertyAssertionAxiom opa : o.getObjectPropertyAssertionAxioms(ind)) {
                if (!opa.getProperty().isAnonymous()) {
                    assertedProps.add(opa.getProperty().asOWLObjectProperty());
                }
            }
        }
        for (OWLClassExpression eq : EntitySearcher.getEquivalentClasses(targetCls, closure)) {
            for (OWLClassExpression conj : eq.asConjunctSet()) {
                boolean satisfied = indTypes.contains(conj);
                if (!satisfied && conj instanceof OWLObjectSomeValuesFrom sv
                        && !sv.getProperty().isAnonymous()
                        && assertedProps.contains(sv.getProperty().asOWLObjectProperty())) {
                    satisfied = true;
                }
                if (!satisfied) {
                    missingConjuncts.add(Map.of(
                            "manchester", HeadlessEntitySupport.renderObject(conj, closure)));
                }
            }
        }
        putBoundedList(diag, "owa_blockers", owaBlockers, MAX_OWA_BLOCKERS);
        putBoundedList(diag, "missing_conjuncts", missingConjuncts, MAX_MISSING_CONJUNCTS);
        diag.put("property_gaps", List.of());
    }

    private static Set<OWLClassExpression> collectClassConjuncts(OWLClass cls, Set<OWLOntology> closure) {
        Set<OWLClassExpression> out = new LinkedHashSet<>();
        for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, closure)) {
            out.addAll(sup.asConjunctSet());
        }
        for (OWLClassExpression eq : EntitySearcher.getEquivalentClasses(cls, closure)) {
            out.addAll(eq.asConjunctSet());
        }
        return out;
    }

    private static void collectOwaBlockers(OWLClassExpression expr, Set<OWLOntology> closure,
            List<Map<String, Object>> out) {
        for (OWLClassExpression c : expr.asConjunctSet()) {
            if (c instanceof OWLObjectAllValuesFrom || c instanceof OWLDataAllValuesFrom
                    || c instanceof OWLObjectComplementOf || c instanceof OWLObjectMaxCardinality) {
                out.add(Map.of(
                        "construct", c.getClassExpressionType().getName(),
                        "manchester", HeadlessEntitySupport.renderObject(c, closure),
                        "owa_effect", "non_existential_constraint"));
            }
        }
    }

    private static List<Map<String, Object>> detectPropertyGaps(Set<OWLClassExpression> exprs,
            Set<OWLOntology> closure) {
        List<Map<String, Object>> gaps = new ArrayList<>();
        Set<OWLObjectProperty> props = new LinkedHashSet<>();
        for (OWLClassExpression c : exprs) {
            for (OWLObjectProperty op : c.getObjectPropertiesInSignature()) {
                if (!op.isBuiltIn()) {
                    props.add(op);
                }
            }
        }
        for (OWLObjectProperty op : props) {
            if (EntitySearcher.getInverses(op, closure).isEmpty()) {
                gaps.add(Map.of("property", op.getIRI().toString(), "gap", "missing_inverse_of"));
            }
            if (EntitySearcher.getSuperProperties(op, closure).isEmpty()) {
                gaps.add(Map.of("property", op.getIRI().toString(), "gap", "missing_sub_property_of"));
            }
        }
        return gaps;
    }

    private static <T> void putBoundedList(Map<String, Object> target, String key,
            List<T> items, int maxItems) {
        if (items.size() > maxItems) {
            target.put(key, new ArrayList<>(items.subList(0, maxItems)));
            target.put(key + "_truncated", true);
        } else {
            target.put(key, items);
        }
    }

    private static Set<OWLClass> nearestCommonAncestors(Set<OWLClass> subAnc, Set<OWLClass> supAnc,
            Set<OWLOntology> closure) {
        Set<OWLClass> common = new LinkedHashSet<>();
        for (OWLClass cls : subAnc) {
            if (!cls.isOWLThing() && supAnc.contains(cls)) {
                common.add(cls);
            }
        }
        if (common.size() <= 1) {
            return common;
        }
        Map<OWLClass, Set<OWLClass>> parentsInCommon = new LinkedHashMap<>();
        for (OWLClass cls : common) {
            Set<OWLClass> parents = new LinkedHashSet<>();
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, closure)) {
                if (!sup.isAnonymous()) {
                    OWLClass parent = sup.asOWLClass();
                    if (!parent.equals(cls) && common.contains(parent)) {
                        parents.add(parent);
                    }
                }
            }
            parentsInCommon.put(cls, parents);
        }
        Set<OWLClass> strictlyDominated = new LinkedHashSet<>();
        for (Map.Entry<OWLClass, Set<OWLClass>> entry : parentsInCommon.entrySet()) {
            OWLClass child = entry.getKey();
            for (OWLClass parent : entry.getValue()) {
                if (!strictlyDominated.contains(parent)
                        && !reachesInCommon(parent, child, parentsInCommon)) {
                    strictlyDominated.add(parent);
                }
            }
        }
        Set<OWLClass> nearest = new LinkedHashSet<>(common);
        nearest.removeAll(strictlyDominated);
        return nearest.isEmpty() ? common : nearest;
    }

    private static boolean reachesInCommon(OWLClass start, OWLClass target,
            Map<OWLClass, Set<OWLClass>> parentsInCommon) {
        Set<OWLClass> visited = new LinkedHashSet<>();
        Deque<OWLClass> queue = new ArrayDeque<>();
        queue.add(start);
        visited.add(start);
        while (!queue.isEmpty()) {
            OWLClass cur = queue.poll();
            for (OWLClass next : parentsInCommon.getOrDefault(cur, Set.of())) {
                if (next.equals(target)) {
                    return true;
                }
                if (visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return false;
    }

    private static Set<OWLClass> ancestors(OWLClass cls, Set<OWLOntology> closure) {
        Set<OWLClass> visited = new LinkedHashSet<>();
        Deque<OWLClass> q = new ArrayDeque<>();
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
