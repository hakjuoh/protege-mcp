package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

public final class RedundantRestrictionOrEquivalenceSmell implements SmellCheck {

    @Override
    public String id() {
        return "redundant_restriction_or_equivalence";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || examples.size() >= ctx.cap()) continue;
                if (!SmellHelpers.isOwnedClass(cls, ctx.includeImports(), ctx.ownedSig())) continue;
                Set<OWLClassExpression> ownRestrictions = new LinkedHashSet<>();
                Set<OWLClass> namedParents = new LinkedHashSet<>();
                for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, ctx.scope())) {
                    for (OWLClassExpression c : sup.asConjunctSet()) {
                        if (!c.isAnonymous() && !c.asOWLClass().isOWLThing()) {
                            namedParents.add(c.asOWLClass());
                        } else if (c.isAnonymous()) {
                            ownRestrictions.add(c);
                        }
                    }
                }
                for (OWLClassExpression eq : EntitySearcher.getEquivalentClasses(cls, ctx.scope())) {
                    for (OWLClassExpression c : eq.asConjunctSet()) {
                        if (c.isAnonymous()) {
                            ownRestrictions.add(c);
                        }
                    }
                }
                if (ownRestrictions.isEmpty()) continue;

                // Superclass identical restriction check
                Set<OWLClassExpression> parentRestrictions = new LinkedHashSet<>();
                for (OWLClass p : namedParents) {
                    for (OWLClassExpression ps : EntitySearcher.getSuperClasses(p, ctx.closure())) {
                        for (OWLClassExpression c : ps.asConjunctSet()) {
                            if (c.isAnonymous()) parentRestrictions.add(c);
                        }
                    }
                }
                for (OWLClassExpression r : ownRestrictions) {
                    if (examples.size() >= ctx.cap()) break;
                    if (parentRestrictions.contains(r)) {
                        examples.add(Map.of(
                                "class", cls.getIRI().toString(),
                                "reason", "identical_to_superclass_restriction",
                                "restriction", HeadlessEntitySupport.renderObject(r, ctx.closure())));
                    }
                }

                // Cardinality-implied someValuesFrom redundancy (min N >= 1 or exact N >= 1; excludes min 0)
                for (OWLClassExpression r : ownRestrictions) {
                    if (examples.size() >= ctx.cap()) break;
                    if (r instanceof OWLObjectSomeValuesFrom sv) {
                        for (OWLClassExpression other : ownRestrictions) {
                            int card = -1;
                            OWLObjectPropertyExpression prop = null;
                            OWLClassExpression filler = null;
                            if (other instanceof OWLObjectMinCardinality mc && mc.getCardinality() >= 1) {
                                card = mc.getCardinality();
                                prop = mc.getProperty();
                                filler = mc.getFiller();
                            } else if (other instanceof OWLObjectExactCardinality ec && ec.getCardinality() >= 1) {
                                card = ec.getCardinality();
                                prop = ec.getProperty();
                                filler = ec.getFiller();
                            }
                            if (card >= 1 && sv.getProperty().equals(prop) && sv.getFiller().equals(filler)) {
                                examples.add(Map.of(
                                        "class", cls.getIRI().toString(),
                                        "reason", "some_implied_by_cardinality_ge_1",
                                        "restriction", HeadlessEntitySupport.renderObject(r, ctx.closure())));
                                break;
                            }
                        }
                    }
                }
            }
        }
        return SmellCheck.smellCheck("redundant_restriction_or_equivalence", "info",
                "Class asserts a restriction already present on a superclass or implied by a >=1 cardinality.",
                examples);
    }
}
