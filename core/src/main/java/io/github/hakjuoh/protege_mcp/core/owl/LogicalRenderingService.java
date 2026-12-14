package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl;
import org.semanticweb.owlapi.model.OWLAsymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataAllValuesFrom;
import org.semanticweb.owlapi.model.OWLDataHasValue;
import org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyExpression;
import org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDataSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalDataPropertyAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLInverseFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLIrreflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectComplementOf;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectHasValue;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectMaxCardinality;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectUnionOf;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLReflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLTransitiveObjectPropertyAxiom;
import org.semanticweb.owlapi.util.ShortFormProvider;

/**
 * Deterministic OWL -> Manchester, semi-formal controlled English, and First-Order Logic (FOL)
 * renderings for IOF annotation authoring ({@code iof-av:semiFormalNaturalLanguageAxiom} /
 * {@code iof-av:firstOrderLogicAxiom}) without hallucinating unsupported constructs.
 */
public final class LogicalRenderingService {

    private LogicalRenderingService() {
    }

    public static List<Map<String, Object>> renderForEntity(OWLEntity entity,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int limit) {
        if (entity == null || scope == null) {
            return List.of();
        }
        Set<OWLAxiom> logical = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLAxiom ax : ont.getReferencingAxioms(entity)) {
                if (ax.isLogicalAxiom()) {
                    logical.add(ax);
                }
            }
        }
        int cap = Math.max(1, limit);
        List<Map<String, Object>> out = new ArrayList<>();
        for (OWLAxiom ax : logical) {
            if (out.size() >= cap) {
                break;
            }
            out.add(renderAxiom(ax, closure));
        }
        return out;
    }

    public static boolean isPrimitive(OWLEntity entity, Set<OWLOntology> scope) {
        if (!(entity instanceof OWLClass cls) || scope == null) {
            return true;
        }
        for (OWLOntology ont : scope) {
            if (!ont.getEquivalentClassesAxioms(cls).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    public static Map<String, Object> renderAxiom(OWLAxiom axiom, Set<OWLOntology> closure) {
        Set<String> unsupported = new LinkedHashSet<>();
        String manchester = renderManchester(axiom, closure);
        String semiFormal = renderSemiFormal(axiom, closure, unsupported);
        String fol = renderFol(axiom, closure, unsupported);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("axiom_type", axiom.getAxiomType().getName());
        out.put("manchester", manchester);
        if (axiom instanceof OWLEquivalentClassesAxiom) {
            out.put("is_primitive", false);
        } else if (axiom instanceof OWLSubClassOfAxiom) {
            out.put("is_primitive", true);
        }
        if (semiFormal != null) {
            out.put("semi_formal", semiFormal);
        }
        if (fol != null) {
            out.put("fol", fol);
        }
        out.put("unsupported_constructs", List.copyOf(unsupported));
        return out;
    }

    private static String renderManchester(OWLAxiom axiom, Set<OWLOntology> closure) {
        ManchesterOWLSyntaxOWLObjectRendererImpl renderer =
                new ManchesterOWLSyntaxOWLObjectRendererImpl();
        renderer.setShortFormProvider(shortFormProvider(closure));
        return renderer.render(axiom).replaceAll("\\s+", " ").trim();
    }

    private static ShortFormProvider shortFormProvider(Set<OWLOntology> closure) {
        return new ShortFormProvider() {
            @Override
            public String getShortForm(OWLEntity entity) {
                return labelOrShortForm(entity, closure);
            }

            @Override
            public void dispose() {
            }
        };
    }

    private static String labelOrShortForm(OWLEntity entity, Set<OWLOntology> closure) {
        if (closure != null && !closure.isEmpty()) {
            String pref = HeadlessEntitySupport.preferredLabel(entity, closure);
            if (pref != null && !pref.isBlank()) {
                return pref.trim();
            }
        }
        return entity.getIRI().getShortForm();
    }

    private static String renderSemiFormal(OWLAxiom ax, Set<OWLOntology> closure,
            Set<String> unsupported) {
        if (ax instanceof OWLSubClassOfAxiom sc) {
            return "Every " + exprToEnglish(sc.getSubClass(), closure, unsupported)
                    + " is " + exprToEnglish(sc.getSuperClass(), closure, unsupported) + ".";
        }
        if (ax instanceof OWLEquivalentClassesAxiom eq) {
            List<OWLClassExpression> list = eq.getClassExpressionsAsList();
            if (list.size() == 2) {
                return "An entity is " + exprToEnglish(list.get(0), closure, unsupported)
                        + " if and only if it is "
                        + exprToEnglish(list.get(1), closure, unsupported) + ".";
            }
        }
        if (ax instanceof OWLDisjointClassesAxiom dj) {
            List<String> parts = dj.getClassExpressionsAsList().stream()
                    .map(e -> exprToEnglish(e, closure, unsupported)).toList();
            return "No entity is simultaneously " + String.join(" and ", parts) + ".";
        }
        if (ax instanceof OWLObjectPropertyDomainAxiom dom) {
            return "If x " + propName(dom.getProperty(), closure, unsupported)
                    + " y, then x is " + exprToEnglish(dom.getDomain(), closure, unsupported) + ".";
        }
        if (ax instanceof OWLObjectPropertyRangeAxiom rng) {
            return "If x " + propName(rng.getProperty(), closure, unsupported)
                    + " y, then y is " + exprToEnglish(rng.getRange(), closure, unsupported) + ".";
        }
        if (ax instanceof OWLDataPropertyDomainAxiom dom) {
            return "If x has " + dataPropName(dom.getProperty(), closure, unsupported)
                    + " v, then x is " + exprToEnglish(dom.getDomain(), closure, unsupported) + ".";
        }
        if (ax instanceof OWLDataPropertyRangeAxiom rng) {
            return "Every value of " + dataPropName(rng.getProperty(), closure, unsupported)
                    + " has datatype " + dataRangeName(rng.getRange(), unsupported) + ".";
        }
        if (ax instanceof OWLSubObjectPropertyOfAxiom sub) {
            return "If x " + propName(sub.getSubProperty(), closure, unsupported)
                    + " y, then x " + propName(sub.getSuperProperty(), closure, unsupported) + " y.";
        }
        if (ax instanceof OWLInverseObjectPropertiesAxiom inv) {
            return propName(inv.getFirstProperty(), closure, unsupported)
                    + " is the inverse relation of "
                    + propName(inv.getSecondProperty(), closure, unsupported) + ".";
        }
        if (ax instanceof OWLTransitiveObjectPropertyAxiom tr) {
            return propName(tr.getProperty(), closure, unsupported) + " is transitive.";
        }
        if (ax instanceof OWLSymmetricObjectPropertyAxiom sy) {
            return propName(sy.getProperty(), closure, unsupported) + " is symmetric.";
        }
        if (ax instanceof OWLAsymmetricObjectPropertyAxiom as) {
            return propName(as.getProperty(), closure, unsupported) + " is asymmetric.";
        }
        if (ax instanceof OWLFunctionalObjectPropertyAxiom fn) {
            return propName(fn.getProperty(), closure, unsupported) + " is functional.";
        }
        if (ax instanceof OWLInverseFunctionalObjectPropertyAxiom ifn) {
            return propName(ifn.getProperty(), closure, unsupported) + " is inverse functional.";
        }
        if (ax instanceof OWLReflexiveObjectPropertyAxiom rf) {
            return propName(rf.getProperty(), closure, unsupported) + " is reflexive.";
        }
        if (ax instanceof OWLIrreflexiveObjectPropertyAxiom irf) {
            return propName(irf.getProperty(), closure, unsupported) + " is irreflexive.";
        }
        if (ax instanceof OWLFunctionalDataPropertyAxiom fdp) {
            return dataPropName(fdp.getProperty(), closure, unsupported) + " is functional.";
        }
        unsupported.add("axiom:" + ax.getAxiomType().getName());
        return null;
    }

    private static String renderFol(OWLAxiom ax, Set<OWLOntology> closure,
            Set<String> unsupported) {
        if (ax instanceof OWLSubClassOfAxiom sc) {
            return "∀x (" + exprToFol(sc.getSubClass(), "x", 0, closure, unsupported)
                    + " → " + exprToFol(sc.getSuperClass(), "x", 0, closure, unsupported) + ")";
        }
        if (ax instanceof OWLEquivalentClassesAxiom eq) {
            List<OWLClassExpression> list = eq.getClassExpressionsAsList();
            if (list.size() == 2) {
                return "∀x (" + exprToFol(list.get(0), "x", 0, closure, unsupported)
                        + " ↔ " + exprToFol(list.get(1), "x", 0, closure, unsupported) + ")";
            }
        }
        if (ax instanceof OWLDisjointClassesAxiom dj) {
            List<OWLClassExpression> list = dj.getClassExpressionsAsList();
            if (list.size() >= 2) {
                List<String> conj = list.stream()
                        .map(e -> exprToFol(e, "x", 0, closure, unsupported))
                        .toList();
                return "∀x ¬(" + String.join(" ∧ ", conj) + ")";
            }
        }
        if (ax instanceof OWLObjectPropertyDomainAxiom dom) {
            String p = pred(propName(dom.getProperty(), closure, unsupported));
            return "∀x ∀y (" + p + "(x, y) → "
                    + exprToFol(dom.getDomain(), "x", 0, closure, unsupported) + ")";
        }
        if (ax instanceof OWLObjectPropertyRangeAxiom rng) {
            String p = pred(propName(rng.getProperty(), closure, unsupported));
            return "∀x ∀y (" + p + "(x, y) → "
                    + exprToFol(rng.getRange(), "y", 0, closure, unsupported) + ")";
        }
        if (ax instanceof OWLDataPropertyDomainAxiom dom) {
            String p = pred(dataPropName(dom.getProperty(), closure, unsupported));
            return "∀x ∀v (" + p + "(x, v) → "
                    + exprToFol(dom.getDomain(), "x", 0, closure, unsupported) + ")";
        }
        if (ax instanceof OWLDataPropertyRangeAxiom rng) {
            String p = pred(dataPropName(rng.getProperty(), closure, unsupported));
            String dt = pred(dataRangeName(rng.getRange(), unsupported));
            return "∀x ∀v (" + p + "(x, v) → " + dt + "(v))";
        }
        if (ax instanceof OWLSubObjectPropertyOfAxiom sub) {
            String p1 = pred(propName(sub.getSubProperty(), closure, unsupported));
            String p2 = pred(propName(sub.getSuperProperty(), closure, unsupported));
            return "∀x ∀y (" + p1 + "(x, y) → " + p2 + "(x, y))";
        }
        if (ax instanceof OWLInverseObjectPropertiesAxiom inv) {
            String p1 = pred(propName(inv.getFirstProperty(), closure, unsupported));
            String p2 = pred(propName(inv.getSecondProperty(), closure, unsupported));
            return "∀x ∀y (" + p1 + "(x, y) ↔ " + p2 + "(y, x))";
        }
        if (ax instanceof OWLTransitiveObjectPropertyAxiom tr) {
            String p = pred(propName(tr.getProperty(), closure, unsupported));
            return "∀x ∀y ∀z ((" + p + "(x, y) ∧ " + p + "(y, z)) → " + p + "(x, z))";
        }
        if (ax instanceof OWLSymmetricObjectPropertyAxiom sy) {
            String p = pred(propName(sy.getProperty(), closure, unsupported));
            return "∀x ∀y (" + p + "(x, y) → " + p + "(y, x))";
        }
        if (ax instanceof OWLAsymmetricObjectPropertyAxiom as) {
            String p = pred(propName(as.getProperty(), closure, unsupported));
            return "∀x ∀y (" + p + "(x, y) → ¬" + p + "(y, x))";
        }
        if (ax instanceof OWLFunctionalObjectPropertyAxiom fn) {
            String p = pred(propName(fn.getProperty(), closure, unsupported));
            return "∀x ∀y ∀z ((" + p + "(x, y) ∧ " + p + "(x, z)) → y = z)";
        }
        if (ax instanceof OWLInverseFunctionalObjectPropertyAxiom ifn) {
            String p = pred(propName(ifn.getProperty(), closure, unsupported));
            return "∀x ∀y ∀z ((" + p + "(x, z) ∧ " + p + "(y, z)) → x = y)";
        }
        if (ax instanceof OWLReflexiveObjectPropertyAxiom rf) {
            String p = pred(propName(rf.getProperty(), closure, unsupported));
            return "∀x " + p + "(x, x)";
        }
        if (ax instanceof OWLIrreflexiveObjectPropertyAxiom irf) {
            String p = pred(propName(irf.getProperty(), closure, unsupported));
            return "∀x ¬" + p + "(x, x)";
        }
        if (ax instanceof OWLFunctionalDataPropertyAxiom fdp) {
            String p = pred(dataPropName(fdp.getProperty(), closure, unsupported));
            return "∀x ∀v1 ∀v2 ((" + p + "(x, v1) ∧ " + p + "(x, v2)) → v1 = v2)";
        }
        return null;
    }

    private static String exprToEnglish(OWLClassExpression expr, Set<OWLOntology> closure,
            Set<String> unsupported) {
        if (!expr.isAnonymous()) {
            OWLClass cls = expr.asOWLClass();
            if (cls.isOWLThing()) return "Thing";
            if (cls.isOWLNothing()) return "Nothing";
            return labelOrShortForm(cls, closure);
        }
        if (expr instanceof OWLObjectIntersectionOf and) {
            return "(" + String.join(" and ", and.getOperandsAsList().stream()
                    .map(op -> exprToEnglish(op, closure, unsupported)).toList()) + ")";
        }
        if (expr instanceof OWLObjectUnionOf or) {
            return "(" + String.join(" or ", or.getOperandsAsList().stream()
                    .map(op -> exprToEnglish(op, closure, unsupported)).toList()) + ")";
        }
        if (expr instanceof OWLObjectComplementOf not) {
            return "not (" + exprToEnglish(not.getOperand(), closure, unsupported) + ")";
        }
        if (expr instanceof OWLObjectSomeValuesFrom sv) {
            return "something that " + propName(sv.getProperty(), closure, unsupported)
                    + " some " + exprToEnglish(sv.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLObjectAllValuesFrom av) {
            return "something that " + propName(av.getProperty(), closure, unsupported)
                    + " only " + exprToEnglish(av.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLObjectHasValue hv) {
            return "something that " + propName(hv.getProperty(), closure, unsupported)
                    + " value " + hv.getFiller().toStringID();
        }
        if (expr instanceof OWLObjectMinCardinality mc) {
            return "something that " + propName(mc.getProperty(), closure, unsupported)
                    + " at least " + mc.getCardinality() + " "
                    + exprToEnglish(mc.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLObjectMaxCardinality mc) {
            return "something that " + propName(mc.getProperty(), closure, unsupported)
                    + " at most " + mc.getCardinality() + " "
                    + exprToEnglish(mc.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLObjectExactCardinality ec) {
            return "something that " + propName(ec.getProperty(), closure, unsupported)
                    + " exactly " + ec.getCardinality() + " "
                    + exprToEnglish(ec.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLDataSomeValuesFrom dsv) {
            return "something that has " + dataPropName(dsv.getProperty(), closure, unsupported)
                    + " in " + dataRangeName(dsv.getFiller(), unsupported);
        }
        if (expr instanceof OWLDataAllValuesFrom dav) {
            return "something that has " + dataPropName(dav.getProperty(), closure, unsupported)
                    + " only in " + dataRangeName(dav.getFiller(), unsupported);
        }
        if (expr instanceof OWLDataHasValue dhv) {
            return "something that has " + dataPropName(dhv.getProperty(), closure, unsupported)
                    + " equal to " + dhv.getFiller().getLiteral();
        }
        unsupported.add("class_expression:" + expr.getClassExpressionType().getName());
        return "<unsupported:" + expr.getClassExpressionType().getName() + ">";
    }

    private static String exprToFol(OWLClassExpression expr, String var, int depth,
            Set<OWLOntology> closure, Set<String> unsupported) {
        if (!expr.isAnonymous()) {
            OWLClass cls = expr.asOWLClass();
            if (cls.isOWLThing()) return "⊤";
            if (cls.isOWLNothing()) return "⊥";
            return pred(labelOrShortForm(cls, closure)) + "(" + var + ")";
        }
        if (expr instanceof OWLObjectIntersectionOf and) {
            return "(" + String.join(" ∧ ", and.getOperandsAsList().stream()
                    .map(op -> exprToFol(op, var, depth, closure, unsupported)).toList()) + ")";
        }
        if (expr instanceof OWLObjectUnionOf or) {
            return "(" + String.join(" ∨ ", or.getOperandsAsList().stream()
                    .map(op -> exprToFol(op, var, depth, closure, unsupported)).toList()) + ")";
        }
        if (expr instanceof OWLObjectComplementOf not) {
            return "¬(" + exprToFol(not.getOperand(), var, depth, closure, unsupported) + ")";
        }
        String nextVar = "y" + (depth == 0 ? "" : Integer.toString(depth));
        if (expr instanceof OWLObjectSomeValuesFrom sv) {
            String p = pred(propName(sv.getProperty(), closure, unsupported));
            return "∃" + nextVar + " (" + p + "(" + var + ", " + nextVar + ") ∧ "
                    + exprToFol(sv.getFiller(), nextVar, depth + 1, closure, unsupported) + ")";
        }
        if (expr instanceof OWLObjectAllValuesFrom av) {
            String p = pred(propName(av.getProperty(), closure, unsupported));
            return "∀" + nextVar + " (" + p + "(" + var + ", " + nextVar + ") → "
                    + exprToFol(av.getFiller(), nextVar, depth + 1, closure, unsupported) + ")";
        }
        if (expr instanceof OWLObjectHasValue hv) {
            String p = pred(propName(hv.getProperty(), closure, unsupported));
            String ind = hv.getFiller().isNamed()
                    ? pred(hv.getFiller().asOWLNamedIndividual().getIRI().getShortForm())
                    : "anon";
            return p + "(" + var + ", " + ind + ")";
        }
        if (expr instanceof OWLObjectMinCardinality mc && mc.getCardinality() == 1) {
            String p = pred(propName(mc.getProperty(), closure, unsupported));
            return "∃" + nextVar + " (" + p + "(" + var + ", " + nextVar + ") ∧ "
                    + exprToFol(mc.getFiller(), nextVar, depth + 1, closure, unsupported) + ")";
        }
        if (expr instanceof OWLDataSomeValuesFrom dsv) {
            String p = pred(dataPropName(dsv.getProperty(), closure, unsupported));
            String dt = pred(dataRangeName(dsv.getFiller(), unsupported));
            return "∃" + nextVar + " (" + p + "(" + var + ", " + nextVar + ") ∧ " + dt + "(" + nextVar + "))";
        }
        if (expr instanceof OWLDataAllValuesFrom dav) {
            String p = pred(dataPropName(dav.getProperty(), closure, unsupported));
            String dt = pred(dataRangeName(dav.getFiller(), unsupported));
            return "∀" + nextVar + " (" + p + "(" + var + ", " + nextVar + ") → " + dt + "(" + nextVar + "))";
        }
        if (expr instanceof OWLDataHasValue dhv) {
            String p = pred(dataPropName(dhv.getProperty(), closure, unsupported));
            return p + "(" + var + ", \"" + dhv.getFiller().getLiteral() + "\")";
        }
        unsupported.add("class_expression:" + expr.getClassExpressionType().getName());
        return "Unsupported(" + var + ")";
    }

    private static String propName(OWLObjectPropertyExpression prop, Set<OWLOntology> closure,
            Set<String> unsupported) {
        if (!prop.isAnonymous()) {
            return labelOrShortForm(prop.asOWLObjectProperty(), closure);
        }
        unsupported.add("object_property_expression:inverse");
        return "inverse(" + labelOrShortForm(prop.getNamedProperty(), closure) + ")";
    }

    private static String dataPropName(OWLDataPropertyExpression prop, Set<OWLOntology> closure,
            Set<String> unsupported) {
        if (!prop.isAnonymous()) {
            return labelOrShortForm(prop.asOWLDataProperty(), closure);
        }
        unsupported.add("data_property_expression:anonymous");
        return prop.toString();
    }

    private static String dataRangeName(OWLDataRange range, Set<String> unsupported) {
        if (range.isDatatype()) {
            return range.asOWLDatatype().getIRI().getShortForm();
        }
        unsupported.add("data_range:" + range.getDataRangeType().getName());
        return range.getDataRangeType().getName();
    }

    private static String pred(String raw) {
        return raw == null ? "Term" : raw.trim().replaceAll("[^A-Za-z0-9_]", "_");
    }
}
