package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLObject;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubPropertyChainOfAxiom;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService;

/**
 * Synthesizes dependency-ordered causal derivation steps from a minimal OWL justification,
 * tracking premise step links, OWL inference rules, and derived intermediate conclusions.
 */
final class CausalDerivationBuilder {

    private CausalDerivationBuilder() {
    }

    private record DerivedSub(OWLClassExpression sub, OWLClassExpression sup, int step) {
    }

    private record DerivedType(OWLIndividual ind, OWLClassExpression cls, int step) {
    }

    private record DerivedLink(OWLIndividual subj, OWLObjectPropertyExpression prop,
            OWLIndividual obj, int step) {
    }

    static List<Map<String, Object>> build(Set<OWLAxiom> justification, Set<OWLOntology> closure) {
        if (justification == null || justification.isEmpty()) {
            return List.of();
        }
        List<OWLAxiom> ordered = orderByCausalDependency(justification);
        List<Map<String, Object>> steps = new ArrayList<>(ordered.size());

        // Track known facts with the step that produced them so later steps link causally.
        List<DerivedSub> knownSubs = new ArrayList<>();
        List<DerivedType> knownTypes = new ArrayList<>();
        List<DerivedLink> knownLinks = new ArrayList<>();

        int stepNum = 1;
        for (OWLAxiom ax : ordered) {
            Map<String, Object> rendered = LogicalRenderingService.renderAxiom(ax, closure);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("step", stepNum);
            row.put("role", stepRole(ax));
            row.put("axiom_type", ax.getAxiomType().getName());
            row.put("manchester", rendered.get("manchester"));
            if (rendered.get("semi_formal") != null) {
                row.put("semi_formal", rendered.get("semi_formal"));
            }

            InferenceMatch match = applyCausalStep(
                    ax, stepNum, closure, knownSubs, knownTypes, knownLinks);
            row.put("premise_steps", match.premiseSteps());
            if (match.rule() != null) {
                row.put("inference_rule", match.rule());
            }
            if (match.conclusion() != null) {
                row.put("derived_conclusion", match.conclusion());
            }

            steps.add(row);
            stepNum++;
        }
        return steps;
    }

    private record InferenceMatch(List<Integer> premiseSteps, String rule, String conclusion) {
        static InferenceMatch premise() {
            return new InferenceMatch(List.of(), null, null);
        }
    }

    private static InferenceMatch applyCausalStep(OWLAxiom ax, int stepNum, Set<OWLOntology> closure,
            List<DerivedSub> knownSubs, List<DerivedType> knownTypes, List<DerivedLink> knownLinks) {
        if (ax instanceof OWLClassAssertionAxiom ca) {
            knownTypes.add(new DerivedType(ca.getIndividual(), ca.getClassExpression(), stepNum));
            return InferenceMatch.premise();
        }
        if (ax instanceof OWLObjectPropertyAssertionAxiom opa) {
            knownLinks.add(new DerivedLink(opa.getSubject(), opa.getProperty(), opa.getObject(), stepNum));
            return InferenceMatch.premise();
        }
        if (ax instanceof OWLSubClassOfAxiom sc) {
            OWLClassExpression sub = sc.getSubClass();
            OWLClassExpression sup = sc.getSuperClass();
            knownSubs.add(new DerivedSub(sub, sup, stepNum));

            // 1. ClassAssertion(a, sub) + SubClassOf(sub, sup) => ClassAssertion(a, sup)
            for (DerivedType dt : List.copyOf(knownTypes)) {
                if (dt.cls().equals(sub)) {
                    knownTypes.add(new DerivedType(dt.ind(), sup, stepNum));
                    return new InferenceMatch(
                            List.of(dt.step()),
                            "class_assertion_subsumption",
                            render(dt.ind(), closure) + " Type " + render(sup, closure));
                }
            }
            // 2. SubClassOf(X, sub) + SubClassOf(sub, sup) => SubClassOf(X, sup)
            for (DerivedSub ds : List.copyOf(knownSubs)) {
                if (ds.step() < stepNum && ds.sup().equals(sub) && !ds.sub().equals(sup)) {
                    knownSubs.add(new DerivedSub(ds.sub(), sup, stepNum));
                    return new InferenceMatch(
                            List.of(ds.step()),
                            "subclass_transitivity",
                            render(ds.sub(), closure) + " SubClassOf " + render(sup, closure));
                }
            }
            // 3. SubClassOf(X, p some sub) + SubClassOf(sub, sup) => SubClassOf(X, p some sup)
            for (DerivedSub ds : List.copyOf(knownSubs)) {
                if (ds.step() < stepNum && ds.sup() instanceof OWLObjectSomeValuesFrom sv
                        && sv.getFiller().equals(sub)) {
                    return new InferenceMatch(
                            List.of(ds.step()),
                            "existential_filler_propagation",
                            render(ds.sub(), closure) + " SubClassOf ("
                                    + render(sv.getProperty(), closure) + " some " + render(sup, closure) + ")");
                }
            }
            return InferenceMatch.premise();
        }
        if (ax instanceof OWLEquivalentClassesAxiom eq) {
            List<OWLClassExpression> exprs = eq.getClassExpressionsAsList();
            for (int i = 0; i < exprs.size(); i++) {
                for (int j = 0; j < exprs.size(); j++) {
                    if (i == j) continue;
                    knownSubs.add(new DerivedSub(exprs.get(i), exprs.get(j), stepNum));
                    for (OWLClassExpression conj : exprs.get(j).asConjunctSet()) {
                        knownSubs.add(new DerivedSub(exprs.get(i), conj, stepNum));
                    }
                }
            }
            for (DerivedSub ds : List.copyOf(knownSubs)) {
                if (ds.step() < stepNum) {
                    for (int i = 0; i < exprs.size(); i++) {
                        if (ds.sup().equals(exprs.get(i))) {
                            OWLClassExpression other = exprs.get((i + 1) % exprs.size());
                            knownSubs.add(new DerivedSub(ds.sub(), other, stepNum));
                            return new InferenceMatch(
                                    List.of(ds.step()),
                                    "equivalence_unfolding",
                                    render(ds.sub(), closure) + " SubClassOf " + render(other, closure));
                        }
                    }
                }
            }
            for (DerivedType dt : List.copyOf(knownTypes)) {
                for (int i = 0; i < exprs.size(); i++) {
                    if (dt.cls().equals(exprs.get(i))) {
                        OWLClassExpression other = exprs.get((i + 1) % exprs.size());
                        knownTypes.add(new DerivedType(dt.ind(), other, stepNum));
                        return new InferenceMatch(
                                List.of(dt.step()),
                                "equivalence_unfolding",
                                render(dt.ind(), closure) + " Type " + render(other, closure));
                    }
                }
            }
            return InferenceMatch.premise();
        }
        if (ax instanceof OWLObjectPropertyDomainAxiom dom) {
            OWLObjectPropertyExpression prop = dom.getProperty();
            OWLClassExpression domainCls = dom.getDomain();
            for (DerivedLink dl : List.copyOf(knownLinks)) {
                if (dl.prop().equals(prop)) {
                    knownTypes.add(new DerivedType(dl.subj(), domainCls, stepNum));
                    return new InferenceMatch(
                            List.of(dl.step()),
                            "domain_inference",
                            render(dl.subj(), closure) + " Type " + render(domainCls, closure));
                }
            }
            for (DerivedSub ds : List.copyOf(knownSubs)) {
                if (ds.sup() instanceof OWLObjectSomeValuesFrom sv && sv.getProperty().equals(prop)) {
                    knownSubs.add(new DerivedSub(ds.sub(), domainCls, stepNum));
                    return new InferenceMatch(
                            List.of(ds.step()),
                            "domain_inference",
                            render(ds.sub(), closure) + " SubClassOf " + render(domainCls, closure));
                }
            }
            return InferenceMatch.premise();
        }
        if (ax instanceof OWLObjectPropertyRangeAxiom rng) {
            OWLObjectPropertyExpression prop = rng.getProperty();
            OWLClassExpression rangeCls = rng.getRange();
            for (DerivedLink dl : List.copyOf(knownLinks)) {
                if (dl.prop().equals(prop)) {
                    knownTypes.add(new DerivedType(dl.obj(), rangeCls, stepNum));
                    return new InferenceMatch(
                            List.of(dl.step()),
                            "range_inference",
                            render(dl.obj(), closure) + " Type " + render(rangeCls, closure));
                }
            }
            return InferenceMatch.premise();
        }
        if (ax instanceof OWLSubObjectPropertyOfAxiom sp) {
            for (DerivedLink dl : List.copyOf(knownLinks)) {
                if (dl.prop().equals(sp.getSubProperty())) {
                    knownLinks.add(new DerivedLink(dl.subj(), sp.getSuperProperty(), dl.obj(), stepNum));
                    return new InferenceMatch(
                            List.of(dl.step()),
                            "property_hierarchy",
                            render(dl.subj(), closure) + " " + render(sp.getSuperProperty(), closure)
                                    + " " + render(dl.obj(), closure));
                }
            }
            return InferenceMatch.premise();
        }
        if (ax instanceof OWLInverseObjectPropertiesAxiom inv) {
            for (DerivedLink dl : List.copyOf(knownLinks)) {
                if (dl.prop().equals(inv.getFirstProperty())) {
                    knownLinks.add(new DerivedLink(dl.obj(), inv.getSecondProperty(), dl.subj(), stepNum));
                    return new InferenceMatch(
                            List.of(dl.step()),
                            "inverse_property",
                            render(dl.obj(), closure) + " " + render(inv.getSecondProperty(), closure)
                                    + " " + render(dl.subj(), closure));
                }
                if (dl.prop().equals(inv.getSecondProperty())) {
                    knownLinks.add(new DerivedLink(dl.obj(), inv.getFirstProperty(), dl.subj(), stepNum));
                    return new InferenceMatch(
                            List.of(dl.step()),
                            "inverse_property",
                            render(dl.obj(), closure) + " " + render(inv.getFirstProperty(), closure)
                                    + " " + render(dl.subj(), closure));
                }
            }
            return InferenceMatch.premise();
        }
        if (ax instanceof OWLSubPropertyChainOfAxiom chain) {
            List<OWLObjectPropertyExpression> props = chain.getPropertyChain();
            if (props.size() == 2) {
                for (DerivedLink first : List.copyOf(knownLinks)) {
                    if (!first.prop().equals(props.get(0))) continue;
                    for (DerivedLink second : List.copyOf(knownLinks)) {
                        if (second.prop().equals(props.get(1)) && first.obj().equals(second.subj())) {
                            knownLinks.add(new DerivedLink(
                                    first.subj(), chain.getSuperProperty(), second.obj(), stepNum));
                            return new InferenceMatch(
                                    List.of(first.step(), second.step()),
                                    "property_chain_composition",
                                    render(first.subj(), closure) + " "
                                            + render(chain.getSuperProperty(), closure)
                                            + " " + render(second.obj(), closure));
                        }
                    }
                }
            }
            return InferenceMatch.premise();
        }
        if (ax instanceof OWLDisjointClassesAxiom disj) {
            Set<OWLClassExpression> members = disj.getClassExpressions();
            // Check individual contradiction: ind : A and ind : B with Disjoint(A, B)
            Map<OWLIndividual, List<DerivedType>> byInd = new LinkedHashMap<>();
            for (DerivedType dt : knownTypes) {
                if (members.contains(dt.cls())) {
                    byInd.computeIfAbsent(dt.ind(), k -> new ArrayList<>()).add(dt);
                }
            }
            for (Map.Entry<OWLIndividual, List<DerivedType>> entry : byInd.entrySet()) {
                List<DerivedType> hits = distinctByClass(entry.getValue());
                if (hits.size() >= 2) {
                    return new InferenceMatch(
                            List.of(hits.get(0).step(), hits.get(1).step()),
                            "disjointness_contradiction",
                            render(entry.getKey(), closure) + " Type owl:Nothing (inconsistent)");
                }
            }
            // Check class contradiction: X SubClassOf A and X SubClassOf B with Disjoint(A, B)
            Map<OWLClassExpression, List<DerivedSub>> bySub = new LinkedHashMap<>();
            for (DerivedSub ds : knownSubs) {
                if (members.contains(ds.sup())) {
                    bySub.computeIfAbsent(ds.sub(), k -> new ArrayList<>()).add(ds);
                }
            }
            for (Map.Entry<OWLClassExpression, List<DerivedSub>> entry : bySub.entrySet()) {
                List<DerivedSub> hits = distinctBySuper(entry.getValue());
                if (hits.size() >= 2) {
                    return new InferenceMatch(
                            List.of(hits.get(0).step(), hits.get(1).step()),
                            "disjointness_contradiction",
                            render(entry.getKey(), closure) + " SubClassOf owl:Nothing");
                }
            }
        }
        return InferenceMatch.premise();
    }

    private static List<DerivedType> distinctByClass(List<DerivedType> items) {
        Map<OWLClassExpression, DerivedType> seen = new LinkedHashMap<>();
        for (DerivedType item : items) {
            seen.putIfAbsent(item.cls(), item);
        }
        return new ArrayList<>(seen.values());
    }

    private static List<DerivedSub> distinctBySuper(List<DerivedSub> items) {
        Map<OWLClassExpression, DerivedSub> seen = new LinkedHashMap<>();
        for (DerivedSub item : items) {
            seen.putIfAbsent(item.sup(), item);
        }
        return new ArrayList<>(seen.values());
    }

    private static String render(OWLObject obj, Set<OWLOntology> closure) {
        if (obj instanceof OWLClass cls && cls.isOWLNothing()) {
            return "owl:Nothing";
        }
        return HeadlessEntitySupport.renderObject(obj, closure);
    }

    private static List<OWLAxiom> orderByCausalDependency(Set<OWLAxiom> justification) {
        List<OWLAxiom> remaining = new ArrayList<>(justification);
        Set<OWLClassExpression> superTargets = new LinkedHashSet<>();
        for (OWLAxiom ax : remaining) {
            if (ax instanceof OWLSubClassOfAxiom sc) {
                superTargets.add(sc.getSuperClass());
            }
        }
        remaining.sort(Comparator.comparingInt(CausalDerivationBuilder::stepPriority)
                .thenComparingInt(ax -> isChainStart(ax, superTargets) ? 0 : 1)
                .thenComparing(OWLAxiom::toString));
        List<OWLAxiom> ordered = new ArrayList<>(remaining.size());
        Set<OWLEntity> activeSig = new LinkedHashSet<>();
        Set<OWLClassExpression> reachedSupers = new LinkedHashSet<>();
        while (!remaining.isEmpty()) {
            int chosen = 0;
            if (!activeSig.isEmpty()) {
                int best = -1;
                for (int i = 0; i < remaining.size(); i++) {
                    OWLAxiom cand = remaining.get(i);
                    if (cand instanceof OWLSubClassOfAxiom sc && reachedSupers.contains(sc.getSubClass())) {
                        best = i;
                        break;
                    }
                }
                if (best < 0) {
                    for (int i = 0; i < remaining.size(); i++) {
                        OWLAxiom cand = remaining.get(i);
                        boolean overlaps = cand.getSignature().stream()
                                .anyMatch(e -> !e.isBuiltIn() && activeSig.contains(e));
                        if (overlaps) {
                            best = i;
                            break;
                        }
                    }
                }
                if (best >= 0) {
                    chosen = best;
                }
            }
            OWLAxiom picked = remaining.remove(chosen);
            ordered.add(picked);
            if (picked instanceof OWLSubClassOfAxiom sc) {
                reachedSupers.add(sc.getSuperClass());
            } else if (picked instanceof OWLClassAssertionAxiom ca) {
                reachedSupers.add(ca.getClassExpression());
            }
            picked.getSignature().stream().filter(e -> !e.isBuiltIn()).forEach(activeSig::add);
        }
        return ordered;
    }

    private static boolean isChainStart(OWLAxiom ax, Set<OWLClassExpression> superTargets) {
        return ax instanceof OWLSubClassOfAxiom sc && !superTargets.contains(sc.getSubClass());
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
}
