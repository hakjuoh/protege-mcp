package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataAllValuesFrom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectComplementOf;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectMaxCardinality;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubPropertyChainOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService;

/**
 * Deterministic reasoning diagnostics for {@code get_unsatisfiable_classes},
 * {@code get_explanations}/{@code explain_entailment}, and {@code explain_inconsistency}:
 * root-vs-derived unsatisfiability partitioning, missing-entailment diagnosis, dependency-ordered
 * derivation steps, and minimal hitting-set repair candidates.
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
        Set<String> seenEdges = new LinkedHashSet<>();
        for (OWLClass cls : unsat) {
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, closure)) {
                collectUnsatDeps(cls, sup, unsat, derived, edges, seenEdges, "subclass_of");
            }
            for (OWLClassExpression eq : EntitySearcher.getEquivalentClasses(cls, closure)) {
                collectUnsatDeps(cls, eq, unsat, derived, edges, seenEdges, "equivalent_class");
            }
            // Domain/range propagation from restrictions on cls
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, closure)) {
                collectDomainRangeUnsatDeps(cls, sup, closure, unsat, derived, edges, seenEdges);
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

    private static void collectUnsatDeps(OWLClass cls, OWLClassExpression expr,
            Set<OWLClass> unsat, Set<OWLClass> derived,
            List<Map<String, String>> edges, Set<String> seenEdges, String directVia) {
        for (OWLClassExpression c : expr.asConjunctSet()) {
            if (c instanceof OWLObjectIntersectionOf and) {
                for (OWLClassExpression op : and.getOperands()) {
                    collectUnsatDeps(cls, op, unsat, derived, edges, seenEdges, directVia);
                }
            } else if (!c.isAnonymous() && unsat.contains(c.asOWLClass()) && !c.asOWLClass().equals(cls)) {
                addUnsatEdge(cls, c.asOWLClass(), directVia, derived, edges, seenEdges);
            } else if (c instanceof OWLObjectSomeValuesFrom sv
                    && !sv.getFiller().isAnonymous() && unsat.contains(sv.getFiller().asOWLClass())) {
                addUnsatEdge(cls, sv.getFiller().asOWLClass(), "some_values_from", derived, edges, seenEdges);
            } else if (c instanceof OWLObjectMinCardinality mc && mc.getCardinality() >= 1
                    && !mc.getFiller().isAnonymous() && unsat.contains(mc.getFiller().asOWLClass())) {
                addUnsatEdge(cls, mc.getFiller().asOWLClass(), "min_cardinality", derived, edges, seenEdges);
            } else if (c instanceof OWLObjectExactCardinality ec && ec.getCardinality() >= 1
                    && !ec.getFiller().isAnonymous() && unsat.contains(ec.getFiller().asOWLClass())) {
                addUnsatEdge(cls, ec.getFiller().asOWLClass(), "exact_cardinality", derived, edges, seenEdges);
            }
        }
    }

    private static void collectDomainRangeUnsatDeps(OWLClass cls, OWLClassExpression expr,
            Set<OWLOntology> closure, Set<OWLClass> unsat, Set<OWLClass> derived,
            List<Map<String, String>> edges, Set<String> seenEdges) {
        for (OWLClassExpression c : expr.asConjunctSet()) {
            OWLObjectPropertyExpression prop = null;
            if (c instanceof OWLObjectSomeValuesFrom sv) prop = sv.getProperty();
            else if (c instanceof OWLObjectMinCardinality mc && mc.getCardinality() >= 1) prop = mc.getProperty();
            else if (c instanceof OWLObjectExactCardinality ec && ec.getCardinality() >= 1) prop = ec.getProperty();
            if (prop != null && !prop.isAnonymous()) {
                OWLObjectProperty op = prop.asOWLObjectProperty();
                for (OWLClassExpression dom : EntitySearcher.getDomains(op, closure)) {
                    if (!dom.isAnonymous() && unsat.contains(dom.asOWLClass()) && !dom.asOWLClass().equals(cls)) {
                        addUnsatEdge(cls, dom.asOWLClass(), "property_domain", derived, edges, seenEdges);
                    }
                }
                for (OWLClassExpression rng : EntitySearcher.getRanges(op, closure)) {
                    if (!rng.isAnonymous() && unsat.contains(rng.asOWLClass()) && !rng.asOWLClass().equals(cls)) {
                        addUnsatEdge(cls, rng.asOWLClass(), "property_range", derived, edges, seenEdges);
                    }
                }
            }
        }
    }

    private static void addUnsatEdge(OWLClass cls, OWLClass target, String via,
            Set<OWLClass> derived, List<Map<String, String>> edges, Set<String> seenEdges) {
        derived.add(cls);
        String key = cls.getIRI() + "|" + target.getIRI() + "|" + via;
        if (seenEdges.add(key)) {
            edges.add(Map.of(
                    "derived", cls.getIRI().toString(),
                    "depends_on", target.getIRI().toString(),
                    "via", via));
        }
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
                diag.put("lacks_equivalent_definition", true);
                diag.put("owa_blockers", List.of());
                diag.put("missing_conjuncts", List.of());
                diag.put("property_gaps", List.of());
            }
        } else if (target instanceof OWLClassAssertionAxiom ca
                && !ca.getClassExpression().isAnonymous() && ca.getIndividual().isNamed()) {
            diagnoseClassAssertion(active, closure, ca.getIndividual().asOWLNamedIndividual(),
                    ca.getClassExpression().asOWLClass(), diag);
        } else {
            diag.put("lacks_equivalent_definition", true);
            diag.put("owa_blockers", List.of());
            diag.put("missing_conjuncts", List.of());
            diag.put("property_gaps", List.of());
            diag.put("open_world_hints", List.of(
                    "Target axiom is not entailed under the active imports closure; check missing "
                            + "domain/range, SubClassOf, or EquivalentClasses axioms."));
        }
        return diag;
    }

    private static final int MAX_NEAREST_COMMON_ANCESTORS = 200;
    private static final int MAX_OWA_BLOCKERS = 100;
    private static final int MAX_MISSING_CONJUNCTS = 100;
    private static final int MAX_PROPERTY_GAPS = 100;
    private static final int MAX_MISSING_SUPERCLASS_CONDITIONS = 100;
    private static final int MAX_OPEN_WORLD_HINTS = 50;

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
        putBoundedList(diag, "open_world_hints", List.of(
                "OWL uses the Open World Assumption: asserted SubClassOf alone does not entail "
                        + "membership in a defined EquivalentClasses(sup, ...) unless all necessary "
                        + "and sufficient restrictions on sup are entailed for sub."),
                MAX_OPEN_WORLD_HINTS);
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
        putBoundedList(diag, "open_world_hints", List.of(
                "OWL uses the Open World Assumption: an individual is not inferred to belong to "
                        + "a defined class unless all required conjuncts (and existential fillers) "
                        + "are asserted or entailed for that individual."),
                MAX_OPEN_WORLD_HINTS);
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
                        "reason", "Universal/complement/max restrictions do not assert existence under OWA."));
            }
        }
    }

    private static List<Map<String, Object>> detectPropertyGaps(Set<OWLClassExpression> exprs,
            Set<OWLOntology> closure) {
        List<Map<String, Object>> gaps = new ArrayList<>();
        Set<OWLObjectProperty> props = new LinkedHashSet<>();
        for (OWLClassExpression c : exprs) {
            for (OWLObjectProperty op : c.getObjectPropertiesInSignature()) {
                if (!op.isBuiltIn()) props.add(op);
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

    public static List<Map<String, Object>> buildDerivationSteps(Set<OWLAxiom> justification,
            Set<OWLOntology> closure) {
        if (justification == null || justification.isEmpty()) {
            return List.of();
        }
        // Dependency-aware ordering: premises/assertions -> subclass/equivalence unfolding ->
        // domain/range & property chains -> disjointness clashes.
        List<OWLAxiom> remaining = new ArrayList<>(justification);
        remaining.sort(Comparator.comparingInt(ReasoningDebugDiagnostics::stepPriority)
                .thenComparing(OWLAxiom::toString));
        List<OWLAxiom> ordered = new ArrayList<>(remaining.size());
        Set<OWLEntity> activeSig = new LinkedHashSet<>();
        while (!remaining.isEmpty()) {
            int chosen = 0;
            if (!activeSig.isEmpty()) {
                for (int i = 0; i < remaining.size(); i++) {
                    OWLAxiom cand = remaining.get(i);
                    boolean overlaps = cand.getSignature().stream()
                            .anyMatch(e -> !e.isBuiltIn() && activeSig.contains(e));
                    if (overlaps) {
                        chosen = i;
                        break;
                    }
                }
            }
            OWLAxiom picked = remaining.remove(chosen);
            ordered.add(picked);
            picked.getSignature().stream().filter(e -> !e.isBuiltIn()).forEach(activeSig::add);
        }

        List<Map<String, Object>> steps = new ArrayList<>(ordered.size());
        int step = 1;
        for (OWLAxiom ax : ordered) {
            Map<String, Object> rendered = LogicalRenderingService.renderAxiom(ax, closure);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("step", step++);
            row.put("role", stepRole(ax));
            row.put("axiom_type", ax.getAxiomType().getName());
            row.put("manchester", rendered.get("manchester"));
            if (rendered.get("semi_formal") != null) {
                row.put("semi_formal", rendered.get("semi_formal"));
            }
            steps.add(row);
        }
        return steps;
    }

    private static String stepRole(OWLAxiom ax) {
        if (ax instanceof OWLClassAssertionAxiom || ax instanceof OWLObjectPropertyAssertionAxiom) {
            return "assertion";
        }
        if (ax instanceof OWLDisjointClassesAxiom) {
            return "disjointness_clash";
        }
        if (ax instanceof OWLObjectPropertyDomainAxiom || ax instanceof OWLObjectPropertyRangeAxiom) {
            return "domain_range_inference";
        }
        if (ax instanceof OWLSubPropertyChainOfAxiom || ax instanceof OWLSubObjectPropertyOfAxiom
                || ax instanceof OWLInverseObjectPropertiesAxiom) {
            return "property_chain";
        }
        if (ax instanceof OWLEquivalentClassesAxiom) {
            return "equivalence_unfolding";
        }
        if (ax instanceof OWLSubClassOfAxiom sc) {
            if (!sc.getSuperClass().isAnonymous()) {
                return "subclass_chain";
            }
            if (!sc.getSuperClass().getObjectPropertiesInSignature().isEmpty()) {
                return "existential_propagation";
            }
            return "premise";
        }
        return "premise";
    }

    public static List<Map<String, Object>> proposeRepairCandidates(
            List<Set<OWLAxiom>> justifications, OWLOntology active) {
        if (justifications == null || justifications.isEmpty() || active == null) {
            return List.of();
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        Set<OWLAxiom> allAxioms = new LinkedHashSet<>();
        for (Set<OWLAxiom> j : justifications) {
            allAxioms.addAll(j);
        }
        List<OWLAxiom> candidates = allAxioms.stream()
                .sorted(Comparator
                        .<OWLAxiom>comparingInt(ax -> coverageCount(ax, justifications)).reversed()
                        .thenComparing(ax -> !active.containsAxiom(ax))
                        .thenComparingInt(ax -> blastRadius(ax, active))
                        .thenComparing(OWLAxiom::toString))
                .limit(20)
                .toList();

        List<Set<OWLAxiom>> plans = new ArrayList<>();
        int totalJusts = justifications.size();
        // Size 1 hitting sets
        for (OWLAxiom a : candidates) {
            Set<OWLAxiom> s = Set.of(a);
            if (coversAll(s, justifications)) {
                plans.add(s);
            }
        }
        // Size 2 minimal hitting sets
        if (totalJusts > 1) {
            for (int i = 0; i < candidates.size(); i++) {
                for (int j = i + 1; j < candidates.size(); j++) {
                    Set<OWLAxiom> s = new LinkedHashSet<>(List.of(candidates.get(i), candidates.get(j)));
                    if (coversAll(s, justifications) && isMinimal(s, plans)) {
                        plans.add(s);
                    }
                }
            }
        }
        // Size 3 minimal hitting sets (only if < 5 plans found yet)
        if (totalJusts > 2 && plans.size() < 5) {
            int bound = Math.min(candidates.size(), 12);
            for (int i = 0; i < bound; i++) {
                for (int j = i + 1; j < bound; j++) {
                    for (int k = j + 1; k < bound; k++) {
                        Set<OWLAxiom> s = new LinkedHashSet<>(List.of(
                                candidates.get(i), candidates.get(j), candidates.get(k)));
                        if (coversAll(s, justifications) && isMinimal(s, plans)) {
                            plans.add(s);
                        }
                    }
                }
            }
        }
        // Fallback: if justifications > 3 could not be fully covered in size <= 3, rank top singles
        if (plans.isEmpty()) {
            for (OWLAxiom a : candidates) {
                plans.add(Set.of(a));
                if (plans.size() >= 10) break;
            }
        }

        return plans.stream()
                .sorted(Comparator
                        .<Set<OWLAxiom>>comparingInt(p -> coveredJustifications(p, justifications)).reversed()
                        .thenComparingInt(Set::size)
                        .thenComparing(p -> !allOwned(p, active))
                        .thenComparingInt(p -> totalBlastRadius(p, active))
                        .thenComparing(Object::toString))
                .limit(10)
                .map(plan -> {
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
                                r.put("owned", active.containsAxiom(ax));
                                return r;
                            })
                            .toList();
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("action", action);
                    m.put("plan_size", plan.size());
                    m.put("justifications_covered", coveredJustifications(plan, justifications));
                    m.put("owned_axioms_only", allOwned(plan, active));
                    m.put("blast_radius", totalBlastRadius(plan, active));
                    m.put("axiom_type", primary.getAxiomType().getName());
                    m.put("manchester", LogicalRenderingService.renderAxiom(primary, closure).get("manchester"));
                    m.put("axioms", axRows);
                    return m;
                })
                .toList();
    }

    private static boolean coversAll(Set<OWLAxiom> plan, List<Set<OWLAxiom>> justifications) {
        return coveredJustifications(plan, justifications) == justifications.size();
    }

    private static int coveredJustifications(Set<OWLAxiom> plan, List<Set<OWLAxiom>> justifications) {
        int count = 0;
        for (Set<OWLAxiom> j : justifications) {
            if (!java.util.Collections.disjoint(plan, j)) {
                count++;
            }
        }
        return count;
    }

    private static int coverageCount(OWLAxiom ax, List<Set<OWLAxiom>> justifications) {
        int c = 0;
        for (Set<OWLAxiom> j : justifications) {
            if (j.contains(ax)) c++;
        }
        return c;
    }

    private static boolean isMinimal(Set<OWLAxiom> candidate, List<Set<OWLAxiom>> existing) {
        for (Set<OWLAxiom> prev : existing) {
            if (candidate.containsAll(prev)) {
                return false;
            }
        }
        return true;
    }

    private static boolean allOwned(Set<OWLAxiom> plan, OWLOntology active) {
        for (OWLAxiom ax : plan) {
            if (!active.containsAxiom(ax)) return false;
        }
        return true;
    }

    private static int totalBlastRadius(Set<OWLAxiom> plan, OWLOntology active) {
        int sum = 0;
        for (OWLAxiom ax : plan) {
            sum += blastRadius(ax, active);
        }
        return sum;
    }

    private static int stepPriority(OWLAxiom ax) {
        if (ax instanceof OWLClassAssertionAxiom || ax instanceof OWLObjectPropertyAssertionAxiom) return 0;
        if (ax instanceof OWLSubClassOfAxiom) return 1;
        if (ax instanceof OWLEquivalentClassesAxiom) return 2;
        if (ax instanceof OWLObjectPropertyDomainAxiom || ax instanceof OWLObjectPropertyRangeAxiom) return 3;
        if (ax instanceof OWLSubPropertyChainOfAxiom || ax instanceof OWLSubObjectPropertyOfAxiom
                || ax instanceof OWLInverseObjectPropertiesAxiom) return 4;
        if (ax instanceof OWLDisjointClassesAxiom) return 5;
        return 6;
    }

    private static int blastRadius(OWLAxiom ax, OWLOntology active) {
        return ax.getSignature().stream()
                .mapToInt(e -> active.getReferencingAxioms(e).size())
                .sum();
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

    /**
     * Most specific common named ancestors of {@code sub} and {@code sup} (excluding
     * {@code owl:Thing}): removes any common ancestor that is strictly above another common
     * ancestor while staying cycle-safe for mutually equivalent/cyclic classes.
     */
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
