package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataAllValuesFrom;
import org.semanticweb.owlapi.model.OWLDataExactCardinality;
import org.semanticweb.owlapi.model.OWLDataHasValue;
import org.semanticweb.owlapi.model.OWLDataMinCardinality;
import org.semanticweb.owlapi.model.OWLDataSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectHasSelf;
import org.semanticweb.owlapi.model.OWLObjectHasValue;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;

public final class UniversalWithoutExistentialSmell implements SmellCheck {

    @Override
    public String id() {
        return "universal_without_existential";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Map<IRI, Set<IRI>> objectSubProps = SmellHelpers.collectSubObjectProperties(ctx.closure());
        Map<IRI, Set<IRI>> dataSubProps = SmellHelpers.collectSubDataProperties(ctx.closure());
        List<Map<String, Object>> examples = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLEquivalentClassesAxiom ax : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                for (OWLClassExpression ce : ax.getClassExpressions()) {
                    if (ce.isAnonymous()) continue;
                    OWLClass cls = ce.asOWLClass();
                    if (cls.isOWLThing() || cls.isOWLNothing()
                            || SyntacticImpactService.isDeprecated(cls, ctx.closure())) {
                        continue;
                    }
                    Set<IRI> existentialObj = new LinkedHashSet<>();
                    Set<IRI> existentialData = new LinkedHashSet<>();
                    collectInheritedExistentials(cls, ctx.closure(), existentialObj, existentialData);
                    for (OWLClassExpression def : ax.getClassExpressionsMinus(cls)) {
                        if (!def.isAnonymous()) continue;
                        for (OWLClassExpression conj : SmellHelpers.conjuncts(def)) {
                            if (conj instanceof OWLObjectAllValuesFrom all
                                    && !all.getFiller().isOWLNothing()
                                    && !all.getProperty().isAnonymous()) {
                                IRI propIri = all.getProperty().asOWLObjectProperty().getIRI();
                                if (!SmellHelpers.hasPropertyOrSub(propIri, existentialObj, objectSubProps)
                                        && seen.add(cls.getIRI() + "|obj|" + propIri)) {
                                    examples.add(Map.of(
                                            "class", cls.getIRI().toString(),
                                            "property", propIri.toString(),
                                            "kind", "object"));
                                    if (examples.size() >= ctx.cap()) break;
                                }
                            } else if (conj instanceof OWLDataAllValuesFrom all
                                    && !all.getProperty().isAnonymous()) {
                                IRI propIri = all.getProperty().asOWLDataProperty().getIRI();
                                if (!SmellHelpers.hasPropertyOrSub(propIri, existentialData, dataSubProps)
                                        && seen.add(cls.getIRI() + "|data|" + propIri)) {
                                    examples.add(Map.of(
                                            "class", cls.getIRI().toString(),
                                            "property", propIri.toString(),
                                            "kind", "data"));
                                    if (examples.size() >= ctx.cap()) break;
                                }
                            }
                        }
                        if (examples.size() >= ctx.cap()) break;
                    }
                    if (examples.size() >= ctx.cap()) break;
                }
                if (examples.size() >= ctx.cap()) break;
            }
            if (examples.size() >= ctx.cap()) break;
        }
        return SmellCheck.smellCheck("universal_without_existential", "warn",
                "Defined class uses owl:allValuesFrom ('only') without a companion existential ('some' / min>=1) restriction.",
                examples);
    }

    private static void collectInheritedExistentials(OWLClass root, Set<OWLOntology> closure,
            Set<IRI> outObj, Set<IRI> outData) {
        Set<OWLClass> visited = new LinkedHashSet<>();
        Deque<OWLClass> q = new ArrayDeque<>();
        visited.add(root);
        q.add(root);
        while (!q.isEmpty()) {
            OWLClass cur = q.poll();
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cur, closure)) {
                enqueueAndCollectExistentials(sup, visited, q, outObj, outData);
            }
            for (OWLOntology ont : closure) {
                for (OWLEquivalentClassesAxiom eq : ont.getEquivalentClassesAxioms(cur)) {
                    for (OWLClassExpression other : eq.getClassExpressionsMinus(cur)) {
                        enqueueAndCollectExistentials(other, visited, q, outObj, outData);
                    }
                }
            }
        }
    }

    private static void enqueueAndCollectExistentials(OWLClassExpression expr, Set<OWLClass> visited,
            Deque<OWLClass> q, Set<IRI> outObj, Set<IRI> outData) {
        for (OWLClassExpression conj : SmellHelpers.conjuncts(expr)) {
            if (!conj.isAnonymous()) {
                OWLClass named = conj.asOWLClass();
                if (!named.isOWLThing() && visited.add(named)) {
                    q.add(named);
                }
            } else if (conj instanceof OWLObjectSomeValuesFrom svf && !svf.getProperty().isAnonymous()) {
                outObj.add(svf.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLObjectMinCardinality min && min.getCardinality() >= 1
                    && !min.getProperty().isAnonymous()) {
                outObj.add(min.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLObjectExactCardinality exact && exact.getCardinality() >= 1
                    && !exact.getProperty().isAnonymous()) {
                outObj.add(exact.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLObjectHasValue hv && !hv.getProperty().isAnonymous()) {
                outObj.add(hv.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLObjectHasSelf hs && !hs.getProperty().isAnonymous()) {
                outObj.add(hs.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLDataSomeValuesFrom svf && !svf.getProperty().isAnonymous()) {
                outData.add(svf.getProperty().asOWLDataProperty().getIRI());
            } else if (conj instanceof OWLDataMinCardinality min && min.getCardinality() >= 1
                    && !min.getProperty().isAnonymous()) {
                outData.add(min.getProperty().asOWLDataProperty().getIRI());
            } else if (conj instanceof OWLDataExactCardinality exact && exact.getCardinality() >= 1
                    && !exact.getProperty().isAnonymous()) {
                outData.add(exact.getProperty().asOWLDataProperty().getIRI());
            } else if (conj instanceof OWLDataHasValue hv && !hv.getProperty().isAnonymous()) {
                outData.add(hv.getProperty().asOWLDataProperty().getIRI());
            }
        }
    }
}
