package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import java.util.ArrayDeque;
import java.util.Deque;

public final class RedundantSubclassSmell implements SmellCheck {

    @Override
    public String id() {
        return "redundant_subclass_axiom";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Map<OWLClass, Set<OWLClass>> directParents = new LinkedHashMap<>();
        Map<OWLClass, Set<OWLClass>> equivConjunctParents = new LinkedHashMap<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (!ax.getSubClass().isAnonymous() && !ax.getSuperClass().isAnonymous()) {
                    OWLClass sub = ax.getSubClass().asOWLClass();
                    OWLClass sup = ax.getSuperClass().asOWLClass();
                    if (!sup.isOWLThing() && !sub.equals(sup)) {
                        directParents.computeIfAbsent(sub, ignored -> new LinkedHashSet<>()).add(sup);
                    }
                }
            }
            for (OWLEquivalentClassesAxiom eq : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                List<OWLClass> named = new ArrayList<>();
                List<OWLClassExpression> exprs = new ArrayList<>();
                for (OWLClassExpression ce : eq.getClassExpressions()) {
                    if (!ce.isAnonymous()) {
                        named.add(ce.asOWLClass());
                    } else {
                        exprs.add(ce);
                    }
                }
                for (OWLClass cls : named) {
                    for (OWLClassExpression ce : exprs) {
                        for (OWLClassExpression conj : ce.asConjunctSet()) {
                            if (!conj.isAnonymous() && !conj.asOWLClass().isOWLThing()) {
                                equivConjunctParents
                                        .computeIfAbsent(cls, ignored -> new LinkedHashSet<>())
                                        .add(conj.asOWLClass());
                            }
                        }
                    }
                }
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        Set<String> seenPairs = new LinkedHashSet<>();
        for (var entry : directParents.entrySet()) {
            OWLClass sub = entry.getKey();
            Set<OWLClass> parents = entry.getValue();
            Set<OWLClass> eqParents = equivConjunctParents.getOrDefault(sub, Set.of());
            for (OWLClass sup : parents) {
                if (examples.size() >= ctx.cap()) break;
                String pairKey = sub.getIRI() + "|" + sup.getIRI();
                if (eqParents.contains(sup)) {
                    seenPairs.add(pairKey);
                    examples.add(Map.of(
                            "sub_class", sub.getIRI().toString(),
                            "redundant_super_class", sup.getIRI().toString(),
                            "reason", "entailed_by_equivalent_class_conjunct"));
                } else if (parents.size() >= 2 && reachableViaOtherParent(sup, parents, directParents)) {
                    seenPairs.add(pairKey);
                    examples.add(Map.of(
                            "sub_class", sub.getIRI().toString(),
                            "redundant_super_class", sup.getIRI().toString(),
                            "reason", "entailed_by_asserted_ancestor_chain"));
                }
            }
        }
        if (ctx.reasoner() != null && examples.size() < ctx.cap()) {
            try {
                if (ctx.reasoner().isConsistent()) {
                    for (var entry : directParents.entrySet()) {
                        OWLClass sub = entry.getKey();
                        Set<OWLClass> parents = entry.getValue();
                        if (parents.size() < 2) continue;
                        Set<OWLClass> directInf = ctx.reasoner().getSuperClasses(sub, true).getFlattened();
                        for (OWLClass sup : parents) {
                            if (examples.size() >= ctx.cap()) break;
                            String pairKey = sub.getIRI() + "|" + sup.getIRI();
                            if (!seenPairs.contains(pairKey) && !directInf.contains(sup)
                                    && ctx.reasoner().getSuperClasses(sub, false).containsEntity(sup)) {
                                seenPairs.add(pairKey);
                                examples.add(Map.of(
                                        "sub_class", sub.getIRI().toString(),
                                        "redundant_super_class", sup.getIRI().toString(),
                                        "reason", "entailed_indirect_superclass_by_reasoner"));
                            }
                        }
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
        return SmellCheck.smellCheck("redundant_subclass_axiom", "info",
                "Asserted SubClassOf axiom is already implied by EquivalentClasses, an ancestor chain, or ctx.reasoner() entailment.",
                examples);
    }

    private static boolean reachableViaOtherParent(OWLClass target,
            Set<OWLClass> direct, Map<OWLClass, Set<OWLClass>> graph) {
        Set<OWLClass> visited = new LinkedHashSet<>();
        Deque<OWLClass> queue = new ArrayDeque<>();
        for (OWLClass p : direct) {
            if (!p.equals(target) && visited.add(p)) {
                queue.add(p);
            }
        }
        while (!queue.isEmpty()) {
            OWLClass cur = queue.poll();
            for (OWLClass next : graph.getOrDefault(cur, Set.of())) {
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
}
