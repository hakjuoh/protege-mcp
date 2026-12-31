package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import java.util.LinkedHashSet;
import org.semanticweb.owlapi.model.OWLDataAllValuesFrom;
import org.semanticweb.owlapi.model.OWLDataExactCardinality;
import org.semanticweb.owlapi.model.OWLDataMaxCardinality;
import org.semanticweb.owlapi.model.OWLDataMinCardinality;
import org.semanticweb.owlapi.model.OWLDataSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectMaxCardinality;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLProperty;

public final class SiblingPatternSmell implements SmellCheck {

    @Override
    public String id() {
        return "sibling_pattern_asymmetry";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Map<OWLClass, Set<OWLClass>> childrenByParent = new LinkedHashMap<>();
        Map<OWLClass, Set<String>> restrictionsByClass = new LinkedHashMap<>();
        Map<String, String> propLabels = new LinkedHashMap<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (ax.getSubClass().isAnonymous()) continue;
                collectClassPatternProps(ax.getSubClass().asOWLClass(), ax.getSuperClass(),
                        childrenByParent, restrictionsByClass, propLabels, ctx.closure());
            }
            for (OWLEquivalentClassesAxiom eq : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                List<OWLClassExpression> list = eq.getClassExpressionsAsList();
                for (OWLClassExpression lhs : list) {
                    if (lhs.isAnonymous()) continue;
                    for (OWLClassExpression rhs : list) {
                        if (!rhs.equals(lhs)) {
                            collectClassPatternProps(lhs.asOWLClass(), rhs,
                                    childrenByParent, restrictionsByClass, propLabels, ctx.closure());
                        }
                    }
                }
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var entry : childrenByParent.entrySet()) {
            Set<OWLClass> siblings = entry.getValue();
            if (siblings.size() < 3) continue;
            Map<String, Integer> propFreq = new LinkedHashMap<>();
            for (OWLClass sib : siblings) {
                for (String p : restrictionsByClass.getOrDefault(sib, Set.of())) {
                    propFreq.merge(p, 1, Integer::sum);
                }
            }
            for (var pf : propFreq.entrySet()) {
                int present = pf.getValue();
                int total = siblings.size();
                if (present * 5 >= total * 3 && present < total) {
                    double ratio = Math.round(((double) present / total) * 10_000.0) / 10_000.0;
                    for (OWLClass sib : siblings) {
                        if (!restrictionsByClass.getOrDefault(sib, Set.of()).contains(pf.getKey())
                                && examples.size() < ctx.cap()) {
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("parent", entry.getKey().getIRI().toString());
                            row.put("parent_label", HeadlessEntitySupport.display(entry.getKey(), ctx.closure()));
                            row.put("outlier_class", sib.getIRI().toString());
                            row.put("outlier_label", HeadlessEntitySupport.display(sib, ctx.closure()));
                            row.put("missing_property", pf.getKey());
                            row.put("missing_property_label", propLabels.getOrDefault(pf.getKey(), pf.getKey()));
                            row.put("present_count", present);
                            row.put("sibling_count", total);
                            row.put("coverage_ratio", ratio);
                            row.put("outlier_definition", SmellHelpers.compactDefOrEmpty(sib, ctx.closure(), ctx.defProps()));
                            row.put("outlier_axioms", SmellHelpers.sampleFormalAxioms(sib, ctx.scope(), ctx.closure(), 6));
                            examples.add(row);
                        }
                    }
                }
            }
        }
        return SmellCheck.smellReviewCheck("sibling_pattern_asymmetry", "info",
                "Sibling class is missing a restriction pattern shared by >=60% of siblings.",
                examples, false);
    }

    private static void collectClassPatternProps(OWLClass sub, OWLClassExpression expr,
            Map<OWLClass, Set<OWLClass>> childrenByParent,
            Map<OWLClass, Set<String>> restrictionsByClass,
            Map<String, String> propLabels, Set<OWLOntology> closure) {
        for (OWLClassExpression c : expr.asConjunctSet()) {
            if (!c.isAnonymous() && !c.asOWLClass().isOWLThing()) {
                childrenByParent.computeIfAbsent(c.asOWLClass(), ignored -> new LinkedHashSet<>()).add(sub);
            } else {
                String p = restrictionPropertyIri(c);
                if (p != null) {
                    restrictionsByClass.computeIfAbsent(sub, ignored -> new LinkedHashSet<>()).add(p);
                    if (!propLabels.containsKey(p)) {
                        for (OWLProperty prop : c.getObjectPropertiesInSignature()) {
                            if (prop.getIRI().toString().equals(p)) {
                                propLabels.put(p, HeadlessEntitySupport.display(prop, closure));
                            }
                        }
                        for (OWLProperty prop : c.getDataPropertiesInSignature()) {
                            if (prop.getIRI().toString().equals(p)) {
                                propLabels.put(p, HeadlessEntitySupport.display(prop, closure));
                            }
                        }
                    }
                }
            }
        }
    }

    private static String restrictionPropertyIri(OWLClassExpression expr) {
        if (expr instanceof OWLObjectSomeValuesFrom r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLObjectAllValuesFrom r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLObjectMinCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLObjectMaxCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLObjectExactCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataSomeValuesFrom r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataAllValuesFrom r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataMinCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataMaxCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataExactCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        return null;
    }
}
