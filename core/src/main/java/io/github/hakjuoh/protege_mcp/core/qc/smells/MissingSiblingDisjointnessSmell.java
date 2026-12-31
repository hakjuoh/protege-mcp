package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;

public final class MissingSiblingDisjointnessSmell implements SmellCheck {

    @Override
    public String id() {
        return "missing_sibling_disjointness";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Map<OWLClass, Set<OWLClass>> children = new LinkedHashMap<>();
        boolean ontologyUsesDisjointness = false;
        for (OWLOntology ont : ctx.scope()) {
            if (!ont.getAxioms(AxiomType.DISJOINT_CLASSES).isEmpty()
                    || !ont.getAxioms(AxiomType.DISJOINT_UNION).isEmpty()) {
                ontologyUsesDisjointness = true;
            }
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (!ax.getSubClass().isAnonymous() && !ax.getSuperClass().isAnonymous()) {
                    OWLClass sup = ax.getSuperClass().asOWLClass();
                    if (!sup.isOWLThing()) {
                        children.computeIfAbsent(sup, ignored -> new LinkedHashSet<>())
                                .add(ax.getSubClass().asOWLClass());
                    }
                }
            }
            for (OWLDisjointUnionAxiom du : ont.getAxioms(AxiomType.DISJOINT_UNION)) {
                OWLClass parent = du.getOWLClass();
                for (OWLClassExpression ce : du.getClassExpressions()) {
                    if (!ce.isAnonymous()) {
                        children.computeIfAbsent(parent, ignored -> new LinkedHashSet<>())
                                .add(ce.asOWLClass());
                    }
                }
            }
        }
        if (!ontologyUsesDisjointness) {
            return null;
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var entry : children.entrySet()) {
            List<OWLClass> subs = List.copyOf(entry.getValue());
            if (subs.size() < 2 || examples.size() >= ctx.cap()) continue;
            int disjointCount = 0;
            List<OWLClass> nonDisjointSubs = new ArrayList<>();
            for (OWLClass s : subs) {
                if (!Collections.disjoint(disjointNamed(s, ctx.scope()), subs)) {
                    disjointCount++;
                } else {
                    nonDisjointSubs.add(s);
                }
            }
            if (disjointCount == 0) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("parent", entry.getKey().getIRI().toString());
                row.put("parent_label", HeadlessEntitySupport.display(entry.getKey(), ctx.closure()));
                row.put("status", "unpartitioned_siblings");
                row.put("subclasses", subs.stream().map(c -> c.getIRI().toString()).toList());
                row.put("subclass_labels", subs.stream()
                        .map(c -> HeadlessEntitySupport.display(c, ctx.closure())).toList());
                examples.add(row);
            } else if (!nonDisjointSubs.isEmpty()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("parent", entry.getKey().getIRI().toString());
                row.put("parent_label", HeadlessEntitySupport.display(entry.getKey(), ctx.closure()));
                row.put("status", "partially_disjoint_siblings");
                row.put("missing_disjoint_subclasses",
                        nonDisjointSubs.stream().map(c -> c.getIRI().toString()).toList());
                row.put("missing_disjoint_labels", nonDisjointSubs.stream()
                        .map(c -> HeadlessEntitySupport.display(c, ctx.closure())).toList());
                examples.add(row);
            }
        }
        return SmellCheck.smellReviewCheck("missing_sibling_disjointness", "info",
                "Sibling partition is partially disjoint or lacks disjointness axioms.",
                examples, false);
    }

    private static Set<OWLClass> disjointNamed(OWLClass cls, Set<OWLOntology> scope) {
        Set<OWLClass> out = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLDisjointClassesAxiom dj : ont.getDisjointClassesAxioms(cls)) {
                for (OWLClassExpression ce : dj.getClassExpressions()) {
                    if (!ce.isAnonymous() && !ce.asOWLClass().equals(cls)) {
                        out.add(ce.asOWLClass());
                    }
                }
            }
            for (OWLDisjointUnionAxiom du : ont.getAxioms(AxiomType.DISJOINT_UNION)) {
                Set<OWLClass> members = new LinkedHashSet<>();
                for (OWLClassExpression ce : du.getClassExpressions()) {
                    if (!ce.isAnonymous()) members.add(ce.asOWLClass());
                }
                if (members.contains(cls)) {
                    for (OWLClass m : members) {
                        if (!m.equals(cls)) out.add(m);
                    }
                }
            }
        }
        return out;
    }
}
