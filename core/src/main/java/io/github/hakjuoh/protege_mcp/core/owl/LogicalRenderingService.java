package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl;
import org.semanticweb.owlapi.model.OWLAsymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataAllValuesFrom;
import org.semanticweb.owlapi.model.OWLDataComplementOf;
import org.semanticweb.owlapi.model.OWLDataExactCardinality;
import org.semanticweb.owlapi.model.OWLDataHasValue;
import org.semanticweb.owlapi.model.OWLDataIntersectionOf;
import org.semanticweb.owlapi.model.OWLDataMaxCardinality;
import org.semanticweb.owlapi.model.OWLDataMinCardinality;
import org.semanticweb.owlapi.model.OWLDataOneOf;
import org.semanticweb.owlapi.model.OWLDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyExpression;
import org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDataSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLDataUnionOf;
import org.semanticweb.owlapi.model.OWLDatatypeDefinitionAxiom;
import org.semanticweb.owlapi.model.OWLDatatypeRestriction;
import org.semanticweb.owlapi.model.OWLDifferentIndividualsAxiom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointDataPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentDataPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLFacetRestriction;
import org.semanticweb.owlapi.model.OWLFunctionalDataPropertyAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLHasKeyAxiom;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLInverseFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLIrreflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNegativeDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLNegativeObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectComplementOf;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectHasSelf;
import org.semanticweb.owlapi.model.OWLObjectHasValue;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectMaxCardinality;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectOneOf;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectUnionOf;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLPropertyExpression;
import org.semanticweb.owlapi.model.OWLReflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLSameIndividualAxiom;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubPropertyChainOfAxiom;
import org.semanticweb.owlapi.model.OWLSymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLTransitiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.SWRLArgument;
import org.semanticweb.owlapi.model.SWRLAtom;
import org.semanticweb.owlapi.model.SWRLBuiltInAtom;
import org.semanticweb.owlapi.model.SWRLClassAtom;
import org.semanticweb.owlapi.model.SWRLDataPropertyAtom;
import org.semanticweb.owlapi.model.SWRLDataRangeAtom;
import org.semanticweb.owlapi.model.SWRLDifferentIndividualsAtom;
import org.semanticweb.owlapi.model.SWRLIndividualArgument;
import org.semanticweb.owlapi.model.SWRLLiteralArgument;
import org.semanticweb.owlapi.model.SWRLObjectPropertyAtom;
import org.semanticweb.owlapi.model.SWRLRule;
import org.semanticweb.owlapi.model.SWRLSameIndividualAtom;
import org.semanticweb.owlapi.model.SWRLVariable;
import org.semanticweb.owlapi.util.ShortFormProvider;

/**
 * Deterministic OWL -> Manchester, semi-formal controlled English, and First-Order Logic (FOL)
 * renderings for ontology annotation authoring without hallucinating unsupported constructs.
 */
public final class LogicalRenderingService {

    public static final String FOL_STYLE_QUANTIFIED = "quantified";
    public static final String FOL_STYLE_DEFINITION_BODY = "definition_body";

    private LogicalRenderingService() {
    }

    public static String normalizeFolStyle(String raw) {
        if (raw == null || raw.isBlank()) {
            return FOL_STYLE_QUANTIFIED;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (FOL_STYLE_QUANTIFIED.equals(norm) || FOL_STYLE_DEFINITION_BODY.equals(norm)) {
            return norm;
        }
        throw new IllegalArgumentException(
                "fol_style must be 'quantified' or 'definition_body' (got '" + raw + "').");
    }

    /**
     * Returns all logical axioms that directly define {@code entity} (where {@code entity} is the
     * subject/defined term, excluding incoming references from other classes' axioms or GCIs).
     */
    public static Set<OWLAxiom> definingAxioms(OWLEntity entity, Set<OWLOntology> scope) {
        Set<OWLAxiom> logical = new LinkedHashSet<>();
        if (entity == null || scope == null) {
            return logical;
        }
        for (OWLOntology ont : scope) {
            Set<? extends OWLAxiom> raw;
            if (entity.isOWLClass()) {
                raw = ont.getAxioms(entity.asOWLClass());
            } else if (entity.isOWLObjectProperty()) {
                raw = ont.getAxioms(entity.asOWLObjectProperty());
            } else if (entity.isOWLDataProperty()) {
                raw = ont.getAxioms(entity.asOWLDataProperty());
            } else if (entity.isOWLAnnotationProperty()) {
                raw = ont.getAxioms(entity.asOWLAnnotationProperty());
            } else if (entity.isOWLNamedIndividual()) {
                raw = ont.getAxioms(entity.asOWLNamedIndividual());
            } else if (entity.isOWLDatatype()) {
                raw = ont.getAxioms(entity.asOWLDatatype());
            } else {
                raw = Set.of();
            }
            for (OWLAxiom ax : raw) {
                if (ax.isLogicalAxiom()) {
                    logical.add(ax);
                }
            }
        }
        return logical;
    }

    /**
     * Renders every defining logical axiom of {@code entity} without truncation.
     */
    public static List<Map<String, Object>> renderDefiningForEntity(OWLEntity entity,
            Set<OWLOntology> scope, Set<OWLOntology> closure, String folStyle) {
        String normalizedStyle = normalizeFolStyle(folStyle);
        Set<OWLAxiom> defining = definingAxioms(entity, scope);
        List<Map<String, Object>> out = new ArrayList<>(defining.size());
        for (OWLAxiom ax : defining) {
            out.add(renderAxiom(ax, closure, normalizedStyle));
        }
        return out;
    }

    /**
     * Counts logical axioms in {@code scope} that reference {@code entity} without directly
     * defining it (for example, other classes' restrictions or GCIs).
     */
    public static int countIncomingReferencingAxioms(OWLEntity entity, Set<OWLOntology> scope,
            Set<OWLAxiom> definingAxioms) {
        if (entity == null || scope == null) {
            return 0;
        }
        Set<OWLAxiom> incoming = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLAxiom ax : ont.getReferencingAxioms(entity)) {
                if (ax.isLogicalAxiom() && (definingAxioms == null || !definingAxioms.contains(ax))) {
                    incoming.add(ax);
                }
            }
        }
        return incoming.size();
    }

    public static List<Map<String, Object>> renderForEntity(OWLEntity entity,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int limit) {
        return renderForEntity(entity, scope, closure, limit, FOL_STYLE_QUANTIFIED);
    }

    public static List<Map<String, Object>> renderForEntity(OWLEntity entity,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int limit, String folStyle) {
        String normalizedStyle = normalizeFolStyle(folStyle);
        if (entity == null || scope == null) {
            return List.of();
        }
        Set<OWLAxiom> logical;
        if (FOL_STYLE_DEFINITION_BODY.equals(normalizedStyle)) {
            logical = definingAxioms(entity, scope);
        } else {
            logical = new LinkedHashSet<>();
            for (OWLOntology ont : scope) {
                for (OWLAxiom ax : ont.getReferencingAxioms(entity)) {
                    if (ax.isLogicalAxiom()) {
                        logical.add(ax);
                    }
                }
            }
        }
        int cap = Math.max(1, limit);
        List<Map<String, Object>> out = new ArrayList<>();
        for (OWLAxiom ax : logical) {
            if (out.size() >= cap) {
                break;
            }
            out.add(renderAxiom(ax, closure, normalizedStyle, entity));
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
        return renderAxiom(axiom, closure, FOL_STYLE_QUANTIFIED);
    }

    public static Map<String, Object> renderAxiom(OWLAxiom axiom, Set<OWLOntology> closure,
            String folStyle) {
        return renderAxiom(axiom, closure, folStyle, null);
    }

    private static Map<String, Object> renderAxiom(OWLAxiom axiom, Set<OWLOntology> closure,
            String folStyle, OWLEntity focusEntity) {
        String normalizedStyle = normalizeFolStyle(folStyle);
        Set<String> unsupported = new LinkedHashSet<>();
        String manchester = renderManchester(axiom, closure);
        String semiFormal = renderSemiFormal(axiom, closure, unsupported);
        String fol = renderFol(axiom, closure, unsupported, normalizedStyle, focusEntity);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("axiom_type", axiom.getAxiomType().getName());
        out.put("manchester", manchester);
        if (axiom instanceof OWLEquivalentClassesAxiom) {
            out.put("is_primitive", false);
        } else if (axiom instanceof OWLSubClassOfAxiom sc) {
            if (sc.getSubClass().isAnonymous()) {
                out.put("is_gci", true);
            } else {
                out.put("is_primitive", true);
            }
        }
        if (semiFormal != null) {
            out.put("semi_formal", semiFormal);
        }
        if (fol != null) {
            out.put("fol", fol);
        }
        out.put("unsupported_constructs", List.copyOf(unsupported));
        out.put("referenced_entities", referencedEntities(axiom, closure));
        return out;
    }

    private static List<Map<String, Object>> referencedEntities(OWLAxiom axiom,
            Set<OWLOntology> closure) {
        return axiom.getSignature().stream()
                .filter(e -> !e.isBuiltIn())
                .sorted(Comparator.comparing(e -> e.getIRI().toString()))
                .map(e -> HeadlessEntitySupport.entityJson(e, closure))
                .toList();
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
            if (list.size() > 2) {
                List<String> parts = list.stream()
                        .map(e -> exprToEnglish(e, closure, unsupported)).toList();
                return "The classes " + String.join(", ", parts) + " are mutually equivalent.";
            }
        }
        if (ax instanceof OWLDisjointClassesAxiom dj) {
            List<String> parts = dj.getClassExpressionsAsList().stream()
                    .map(e -> exprToEnglish(e, closure, unsupported)).toList();
            if (parts.size() > 2) {
                return "The classes " + String.join(", ", parts) + " are pairwise disjoint.";
            }
            return "No entity is simultaneously " + String.join(" and ", parts) + ".";
        }
        if (ax instanceof OWLDisjointUnionAxiom du) {
            List<String> parts = du.getClassExpressions().stream()
                    .map(e -> exprToEnglish(e, closure, unsupported)).toList();
            return labelOrShortForm(du.getOWLClass(), closure)
                    + " is the disjoint union of " + String.join(", ", parts) + ".";
        }
        if (ax instanceof OWLObjectPropertyDomainAxiom dom) {
            return "If " + objPropSentence(dom.getProperty(), "x", "y", closure)
                    + ", then x is " + exprToEnglish(dom.getDomain(), closure, unsupported) + ".";
        }
        if (ax instanceof OWLObjectPropertyRangeAxiom rng) {
            return "If " + objPropSentence(rng.getProperty(), "x", "y", closure)
                    + ", then y is " + exprToEnglish(rng.getRange(), closure, unsupported) + ".";
        }
        if (ax instanceof OWLDataPropertyDomainAxiom dom) {
            return "If x has " + dataPropName(dom.getProperty(), closure, unsupported)
                    + " v, then x is " + exprToEnglish(dom.getDomain(), closure, unsupported) + ".";
        }
        if (ax instanceof OWLDataPropertyRangeAxiom rng) {
            return "Every value of " + dataPropName(rng.getProperty(), closure, unsupported)
                    + " has datatype " + dataRangeToEnglish(rng.getRange(), unsupported) + ".";
        }
        if (ax instanceof OWLSubObjectPropertyOfAxiom sub) {
            return "If " + objPropSentence(sub.getSubProperty(), "x", "y", closure)
                    + ", then " + objPropSentence(sub.getSuperProperty(), "x", "y", closure) + ".";
        }
        if (ax instanceof OWLSubDataPropertyOfAxiom sub) {
            return "If x has " + dataPropName(sub.getSubProperty(), closure, unsupported)
                    + " v, then x has " + dataPropName(sub.getSuperProperty(), closure, unsupported) + " v.";
        }
        if (ax instanceof OWLSubPropertyChainOfAxiom chain) {
            List<OWLObjectPropertyExpression> steps = chain.getPropertyChain();
            List<String> clauses = new ArrayList<>(steps.size());
            for (int i = 0; i < steps.size(); i++) {
                String left = i == 0 ? "x" : "z" + i;
                String right = i == steps.size() - 1 ? "y" : "z" + (i + 1);
                clauses.add(objPropSentence(steps.get(i), left, right, closure));
            }
            return "If " + String.join(" and ", clauses) + ", then "
                    + objPropSentence(chain.getSuperProperty(), "x", "y", closure) + ".";
        }
        if (ax instanceof OWLEquivalentObjectPropertiesAxiom eqp) {
            List<String> parts = eqp.getProperties().stream()
                    .map(p -> objPropName(p, closure)).toList();
            return "The object properties " + String.join(" and ", parts) + " are equivalent.";
        }
        if (ax instanceof OWLEquivalentDataPropertiesAxiom eqp) {
            List<String> parts = eqp.getProperties().stream()
                    .map(p -> dataPropName(p, closure, unsupported)).toList();
            return "The data properties " + String.join(" and ", parts) + " are equivalent.";
        }
        if (ax instanceof OWLDisjointObjectPropertiesAxiom djp) {
            List<String> parts = djp.getProperties().stream()
                    .map(p -> objPropName(p, closure)).toList();
            if (parts.size() > 2) {
                return "The object properties " + String.join(", ", parts) + " are pairwise disjoint.";
            }
            return "No pair of entities is related by both " + String.join(" and ", parts) + ".";
        }
        if (ax instanceof OWLDisjointDataPropertiesAxiom djp) {
            List<String> parts = djp.getProperties().stream()
                    .map(p -> dataPropName(p, closure, unsupported)).toList();
            if (parts.size() > 2) {
                return "The data properties " + String.join(", ", parts) + " are pairwise disjoint.";
            }
            return "No entity has the same literal value for both " + String.join(" and ", parts) + ".";
        }
        if (ax instanceof OWLInverseObjectPropertiesAxiom inv) {
            return objPropName(inv.getFirstProperty(), closure)
                    + " is the inverse relation of "
                    + objPropName(inv.getSecondProperty(), closure) + ".";
        }
        if (ax instanceof OWLHasKeyAxiom hk) {
            List<String> keys = new ArrayList<>();
            for (OWLPropertyExpression p : hk.getPropertyExpressions()) {
                if (p instanceof OWLObjectPropertyExpression ope) {
                    keys.add(objPropName(ope, closure));
                } else if (p instanceof OWLDataPropertyExpression dpe) {
                    keys.add(dataPropName(dpe, closure, unsupported));
                }
            }
            return "Every " + exprToEnglish(hk.getClassExpression(), closure, unsupported)
                    + " is uniquely identified by key (" + String.join(", ", keys) + ").";
        }
        if (ax instanceof OWLClassAssertionAxiom ca) {
            return individualName(ca.getIndividual(), closure) + " is an instance of "
                    + exprToEnglish(ca.getClassExpression(), closure, unsupported) + ".";
        }
        if (ax instanceof OWLObjectPropertyAssertionAxiom opa) {
            return objPropSentence(opa.getProperty(),
                    individualName(opa.getSubject(), closure),
                    individualName(opa.getObject(), closure), closure) + ".";
        }
        if (ax instanceof OWLNegativeObjectPropertyAssertionAxiom npa) {
            return "It is not the case that " + objPropSentence(npa.getProperty(),
                    individualName(npa.getSubject(), closure),
                    individualName(npa.getObject(), closure), closure) + ".";
        }
        if (ax instanceof OWLDataPropertyAssertionAxiom dpa) {
            return individualName(dpa.getSubject(), closure) + " has "
                    + dataPropName(dpa.getProperty(), closure, unsupported)
                    + " equal to " + formatLiteral(dpa.getObject()) + ".";
        }
        if (ax instanceof OWLNegativeDataPropertyAssertionAxiom ndpa) {
            return individualName(ndpa.getSubject(), closure) + " does not have "
                    + dataPropName(ndpa.getProperty(), closure, unsupported)
                    + " equal to " + formatLiteral(ndpa.getObject()) + ".";
        }
        if (ax instanceof OWLSameIndividualAxiom si) {
            List<String> inds = si.getIndividualsAsList().stream()
                    .map(i -> individualName(i, closure)).toList();
            return String.join(", ", inds) + " denote the same individual.";
        }
        if (ax instanceof OWLDifferentIndividualsAxiom di) {
            List<String> inds = di.getIndividualsAsList().stream()
                    .map(i -> individualName(i, closure)).toList();
            return String.join(", ", inds) + " are pairwise distinct individuals.";
        }
        if (ax instanceof OWLTransitiveObjectPropertyAxiom tr) {
            return objPropName(tr.getProperty(), closure) + " is transitive.";
        }
        if (ax instanceof OWLSymmetricObjectPropertyAxiom sy) {
            return objPropName(sy.getProperty(), closure) + " is symmetric.";
        }
        if (ax instanceof OWLAsymmetricObjectPropertyAxiom as) {
            return objPropName(as.getProperty(), closure) + " is asymmetric.";
        }
        if (ax instanceof OWLFunctionalObjectPropertyAxiom fn) {
            return objPropName(fn.getProperty(), closure) + " is functional.";
        }
        if (ax instanceof OWLInverseFunctionalObjectPropertyAxiom ifn) {
            return objPropName(ifn.getProperty(), closure) + " is inverse functional.";
        }
        if (ax instanceof OWLReflexiveObjectPropertyAxiom rf) {
            return objPropName(rf.getProperty(), closure) + " is reflexive.";
        }
        if (ax instanceof OWLIrreflexiveObjectPropertyAxiom irf) {
            return objPropName(irf.getProperty(), closure) + " is irreflexive.";
        }
        if (ax instanceof OWLFunctionalDataPropertyAxiom fdp) {
            return dataPropName(fdp.getProperty(), closure, unsupported) + " is functional.";
        }
        if (ax instanceof OWLDatatypeDefinitionAxiom dtDef) {
            return "Datatype " + labelOrShortForm(dtDef.getDatatype(), closure)
                    + " is defined as " + dataRangeToEnglish(dtDef.getDataRange(), unsupported) + ".";
        }
        if (ax instanceof SWRLRule rule) {
            List<String> body = rule.getBody().stream()
                    .map(a -> swrlAtomToEnglish(a, closure, unsupported)).toList();
            List<String> head = rule.getHead().stream()
                    .map(a -> swrlAtomToEnglish(a, closure, unsupported)).toList();
            String cond = body.isEmpty() ? "always" : "If " + String.join(" and ", body);
            return cond + ", then " + String.join(" and ", head) + ".";
        }
        unsupported.add("axiom:" + ax.getAxiomType().getName());
        return null;
    }

    private static String renderFol(OWLAxiom ax, Set<OWLOntology> closure,
            Set<String> unsupported, String folStyle, OWLEntity focusEntity) {
        if (FOL_STYLE_DEFINITION_BODY.equals(folStyle)) {
            if (ax instanceof OWLEquivalentClassesAxiom eq) {
                List<OWLClassExpression> list = eq.getClassExpressionsAsList();
                if (list.size() == 2) {
                    OWLClassExpression rhs;
                    if (focusEntity != null && focusEntity.isOWLClass()
                            && list.get(0).equals(focusEntity.asOWLClass())) {
                        rhs = list.get(1);
                    } else if (focusEntity != null && focusEntity.isOWLClass()
                            && list.get(1).equals(focusEntity.asOWLClass())) {
                        rhs = list.get(0);
                    } else {
                        rhs = !list.get(0).isAnonymous() ? list.get(1)
                                : (!list.get(1).isAnonymous() ? list.get(0) : null);
                    }
                    if (rhs != null) {
                        return exprToFol(rhs, "x", 0, closure, unsupported);
                    }
                }
            } else if (ax instanceof OWLSubClassOfAxiom sc && !sc.getSubClass().isAnonymous()
                    && (focusEntity == null || sc.getSubClass().equals(focusEntity))) {
                return exprToFol(sc.getSuperClass(), "x", 0, closure, unsupported);
            } else if (ax instanceof OWLDatatypeDefinitionAxiom dtDef
                    && (focusEntity == null || dtDef.getDatatype().equals(focusEntity))) {
                return dataRangeToFol(dtDef.getDataRange(), "v", unsupported);
            }
        }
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
            if (list.size() > 2) {
                List<String> equivs = new ArrayList<>();
                for (int i = 1; i < list.size(); i++) {
                    equivs.add("(" + exprToFol(list.get(0), "x", 0, closure, unsupported)
                            + " ↔ " + exprToFol(list.get(i), "x", 0, closure, unsupported) + ")");
                }
                return "∀x (" + String.join(" ∧ ", equivs) + ")";
            }
        }
        if (ax instanceof OWLDisjointClassesAxiom dj) {
            List<OWLClassExpression> list = dj.getClassExpressionsAsList();
            if (list.size() >= 2) {
                List<String> atoms = list.stream()
                        .map(e -> exprToFol(e, "x", 0, closure, unsupported))
                        .toList();
                return "∀x " + pairwiseDisjointFol(atoms);
            }
        }
        if (ax instanceof OWLDisjointUnionAxiom du) {
            List<OWLClassExpression> list = new ArrayList<>(du.getClassExpressions());
            List<String> disj = list.stream()
                    .map(e -> exprToFol(e, "x", 0, closure, unsupported)).toList();
            String unionFormula = "(" + exprToFol(du.getOWLClass(), "x", 0, closure, unsupported)
                    + " ↔ (" + String.join(" ∨ ", disj) + "))";
            if (disj.size() < 2) {
                return "∀x " + unionFormula;
            }
            if (disj.size() > MAX_EXPLICIT_PAIRWISE_DISJOINT) {
                return "∀x (" + unionFormula + " ∧ " + pairwiseDisjointFol(disj) + ")";
            }
            List<String> pairs = new ArrayList<>();
            for (int i = 0; i < disj.size(); i++) {
                for (int j = i + 1; j < disj.size(); j++) {
                    pairs.add("¬(" + disj.get(i) + " ∧ " + disj.get(j) + ")");
                }
            }
            return "∀x (" + unionFormula + " ∧ " + String.join(" ∧ ", pairs) + ")";
        }
        if (ax instanceof OWLObjectPropertyDomainAxiom dom) {
            return "∀x ∀y (" + objPropAtomFol(dom.getProperty(), "x", "y", closure) + " → "
                    + exprToFol(dom.getDomain(), "x", 0, closure, unsupported) + ")";
        }
        if (ax instanceof OWLObjectPropertyRangeAxiom rng) {
            return "∀x ∀y (" + objPropAtomFol(rng.getProperty(), "x", "y", closure) + " → "
                    + exprToFol(rng.getRange(), "y", 0, closure, unsupported) + ")";
        }
        if (ax instanceof OWLDataPropertyDomainAxiom dom) {
            String p = pred(dataPropName(dom.getProperty(), closure, unsupported));
            return "∀x ∀v (" + p + "(x, v) → "
                    + exprToFol(dom.getDomain(), "x", 0, closure, unsupported) + ")";
        }
        if (ax instanceof OWLDataPropertyRangeAxiom rng) {
            String p = pred(dataPropName(rng.getProperty(), closure, unsupported));
            return "∀x ∀v (" + p + "(x, v) → "
                    + dataRangeToFol(rng.getRange(), "v", unsupported) + ")";
        }
        if (ax instanceof OWLSubObjectPropertyOfAxiom sub) {
            return "∀x ∀y (" + objPropAtomFol(sub.getSubProperty(), "x", "y", closure)
                    + " → " + objPropAtomFol(sub.getSuperProperty(), "x", "y", closure) + ")";
        }
        if (ax instanceof OWLSubDataPropertyOfAxiom sub) {
            String p1 = pred(dataPropName(sub.getSubProperty(), closure, unsupported));
            String p2 = pred(dataPropName(sub.getSuperProperty(), closure, unsupported));
            return "∀x ∀v (" + p1 + "(x, v) → " + p2 + "(x, v))";
        }
        if (ax instanceof OWLSubPropertyChainOfAxiom chain) {
            List<OWLObjectPropertyExpression> steps = chain.getPropertyChain();
            StringBuilder quant = new StringBuilder("∀x ");
            List<String> atoms = new ArrayList<>(steps.size());
            for (int i = 0; i < steps.size(); i++) {
                String left = i == 0 ? "x" : "z" + i;
                String right = i == steps.size() - 1 ? "y" : "z" + (i + 1);
                if (i < steps.size() - 1) {
                    quant.append("∀z").append(i + 1).append(" ");
                }
                atoms.add(objPropAtomFol(steps.get(i), left, right, closure));
            }
            quant.append("∀y ((").append(String.join(" ∧ ", atoms)).append(") → ")
                    .append(objPropAtomFol(chain.getSuperProperty(), "x", "y", closure)).append(")");
            return quant.toString();
        }
        if (ax instanceof OWLEquivalentObjectPropertiesAxiom eqp) {
            List<OWLObjectPropertyExpression> list = new ArrayList<>(eqp.getProperties());
            List<String> equivs = new ArrayList<>();
            for (int i = 1; i < list.size(); i++) {
                equivs.add("(" + objPropAtomFol(list.get(0), "x", "y", closure)
                        + " ↔ " + objPropAtomFol(list.get(i), "x", "y", closure) + ")");
            }
            return "∀x ∀y (" + String.join(" ∧ ", equivs) + ")";
        }
        if (ax instanceof OWLEquivalentDataPropertiesAxiom eqp) {
            List<OWLDataPropertyExpression> list = new ArrayList<>(eqp.getProperties());
            List<String> equivs = new ArrayList<>();
            String p0 = pred(dataPropName(list.get(0), closure, unsupported));
            for (int i = 1; i < list.size(); i++) {
                String pi = pred(dataPropName(list.get(i), closure, unsupported));
                equivs.add("(" + p0 + "(x, v) ↔ " + pi + "(x, v))");
            }
            return "∀x ∀v (" + String.join(" ∧ ", equivs) + ")";
        }
        if (ax instanceof OWLDisjointObjectPropertiesAxiom djp) {
            List<String> atoms = djp.getProperties().stream()
                    .map(p -> objPropAtomFol(p, "x", "y", closure)).toList();
            if (atoms.size() >= 2) {
                return "∀x ∀y " + pairwiseDisjointFol(atoms);
            }
        }
        if (ax instanceof OWLDisjointDataPropertiesAxiom djp) {
            List<String> atoms = djp.getProperties().stream()
                    .map(p -> pred(dataPropName(p, closure, unsupported)) + "(x, v)").toList();
            if (atoms.size() >= 2) {
                return "∀x ∀v " + pairwiseDisjointFol(atoms);
            }
        }
        if (ax instanceof OWLInverseObjectPropertiesAxiom inv) {
            return "∀x ∀y (" + objPropAtomFol(inv.getFirstProperty(), "x", "y", closure)
                    + " ↔ " + objPropAtomFol(inv.getSecondProperty(), "y", "x", closure) + ")";
        }
        if (ax instanceof OWLHasKeyAxiom hk) {
            List<String> keyConds = new ArrayList<>();
            int idx = 1;
            for (OWLPropertyExpression p : hk.getPropertyExpressions()) {
                String kv = "k" + idx++;
                if (p instanceof OWLObjectPropertyExpression ope) {
                    keyConds.add("∃" + kv + " (" + objPropAtomFol(ope, "x", kv, closure)
                            + " ∧ " + objPropAtomFol(ope, "y", kv, closure) + ")");
                } else if (p instanceof OWLDataPropertyExpression dpe) {
                    String dp = pred(dataPropName(dpe, closure, unsupported));
                    keyConds.add("∃" + kv + " (" + dp + "(x, " + kv + ") ∧ " + dp + "(y, " + kv + "))");
                }
            }
            String cx = exprToFol(hk.getClassExpression(), "x", 0, closure, unsupported);
            String cy = exprToFol(hk.getClassExpression(), "y", 0, closure, unsupported);
            return "∀x ∀y ((" + cx + " ∧ " + cy
                    + (keyConds.isEmpty() ? "" : " ∧ " + String.join(" ∧ ", keyConds))
                    + ") → x = y)";
        }
        if (ax instanceof OWLClassAssertionAxiom ca) {
            return exprToFol(ca.getClassExpression(),
                    pred(individualName(ca.getIndividual(), closure)), 0, closure, unsupported);
        }
        if (ax instanceof OWLObjectPropertyAssertionAxiom opa) {
            return objPropAtomFol(opa.getProperty(),
                    pred(individualName(opa.getSubject(), closure)),
                    pred(individualName(opa.getObject(), closure)), closure);
        }
        if (ax instanceof OWLNegativeObjectPropertyAssertionAxiom npa) {
            return "¬" + objPropAtomFol(npa.getProperty(),
                    pred(individualName(npa.getSubject(), closure)),
                    pred(individualName(npa.getObject(), closure)), closure);
        }
        if (ax instanceof OWLDataPropertyAssertionAxiom dpa) {
            String p = pred(dataPropName(dpa.getProperty(), closure, unsupported));
            return p + "(" + pred(individualName(dpa.getSubject(), closure))
                    + ", " + formatLiteral(dpa.getObject()) + ")";
        }
        if (ax instanceof OWLNegativeDataPropertyAssertionAxiom ndpa) {
            String p = pred(dataPropName(ndpa.getProperty(), closure, unsupported));
            return "¬" + p + "(" + pred(individualName(ndpa.getSubject(), closure))
                    + ", " + formatLiteral(ndpa.getObject()) + ")";
        }
        if (ax instanceof OWLSameIndividualAxiom si) {
            List<OWLIndividual> inds = si.getIndividualsAsList();
            List<String> eqs = new ArrayList<>();
            for (int i = 1; i < inds.size(); i++) {
                eqs.add(pred(individualName(inds.get(0), closure))
                        + " = " + pred(individualName(inds.get(i), closure)));
            }
            return String.join(" ∧ ", eqs);
        }
        if (ax instanceof OWLDifferentIndividualsAxiom di) {
            List<OWLIndividual> inds = di.getIndividualsAsList();
            List<String> neqs = new ArrayList<>();
            for (int i = 0; i < inds.size(); i++) {
                for (int j = i + 1; j < inds.size(); j++) {
                    neqs.add(pred(individualName(inds.get(i), closure))
                            + " ≠ " + pred(individualName(inds.get(j), closure)));
                }
            }
            return String.join(" ∧ ", neqs);
        }
        if (ax instanceof OWLTransitiveObjectPropertyAxiom tr) {
            return "∀x ∀y ∀z ((" + objPropAtomFol(tr.getProperty(), "x", "y", closure)
                    + " ∧ " + objPropAtomFol(tr.getProperty(), "y", "z", closure) + ") → "
                    + objPropAtomFol(tr.getProperty(), "x", "z", closure) + ")";
        }
        if (ax instanceof OWLSymmetricObjectPropertyAxiom sy) {
            return "∀x ∀y (" + objPropAtomFol(sy.getProperty(), "x", "y", closure)
                    + " → " + objPropAtomFol(sy.getProperty(), "y", "x", closure) + ")";
        }
        if (ax instanceof OWLAsymmetricObjectPropertyAxiom as) {
            return "∀x ∀y (" + objPropAtomFol(as.getProperty(), "x", "y", closure)
                    + " → ¬" + objPropAtomFol(as.getProperty(), "y", "x", closure) + ")";
        }
        if (ax instanceof OWLFunctionalObjectPropertyAxiom fn) {
            return "∀x ∀y ∀z ((" + objPropAtomFol(fn.getProperty(), "x", "y", closure)
                    + " ∧ " + objPropAtomFol(fn.getProperty(), "x", "z", closure) + ") → y = z)";
        }
        if (ax instanceof OWLInverseFunctionalObjectPropertyAxiom ifn) {
            return "∀x ∀y ∀z ((" + objPropAtomFol(ifn.getProperty(), "x", "z", closure)
                    + " ∧ " + objPropAtomFol(ifn.getProperty(), "y", "z", closure) + ") → x = y)";
        }
        if (ax instanceof OWLReflexiveObjectPropertyAxiom rf) {
            return "∀x " + objPropAtomFol(rf.getProperty(), "x", "x", closure);
        }
        if (ax instanceof OWLIrreflexiveObjectPropertyAxiom irf) {
            return "∀x ¬" + objPropAtomFol(irf.getProperty(), "x", "x", closure);
        }
        if (ax instanceof OWLFunctionalDataPropertyAxiom fdp) {
            String p = pred(dataPropName(fdp.getProperty(), closure, unsupported));
            return "∀x ∀v1 ∀v2 ((" + p + "(x, v1) ∧ " + p + "(x, v2)) → v1 = v2)";
        }
        if (ax instanceof OWLDatatypeDefinitionAxiom dtDef) {
            return "∀v (" + pred(labelOrShortForm(dtDef.getDatatype(), closure)) + "(v) ↔ "
                    + dataRangeToFol(dtDef.getDataRange(), "v", unsupported) + ")";
        }
        if (ax instanceof SWRLRule rule) {
            Set<String> vars = new LinkedHashSet<>();
            rule.getBody().forEach(a -> collectSwrlVars(a, vars));
            rule.getHead().forEach(a -> collectSwrlVars(a, vars));
            String quant = vars.isEmpty() ? ""
                    : String.join(" ", vars.stream().map(v -> "∀" + v).toList()) + " ";
            List<String> body = rule.getBody().stream()
                    .map(a -> swrlAtomToFol(a, closure, unsupported)).toList();
            List<String> head = rule.getHead().stream()
                    .map(a -> swrlAtomToFol(a, closure, unsupported)).toList();
            String bodyExpr = body.size() > 1 ? "(" + String.join(" ∧ ", body) + ")"
                    : (body.isEmpty() ? "⊤" : body.get(0));
            String headExpr = head.size() > 1 ? "(" + String.join(" ∧ ", head) + ")"
                    : (head.isEmpty() ? "⊥" : head.get(0));
            return quant + "(" + bodyExpr + " → " + headExpr + ")";
        }
        return null;
    }

    /** Maximum operand count expanded into explicit O(n^2) pairwise conjunctions in FOL. */
    private static final int MAX_EXPLICIT_PAIRWISE_DISJOINT = 6;

    private static String pairwiseDisjointFol(List<String> atoms) {
        if (atoms.size() == 2) {
            return "¬(" + atoms.get(0) + " ∧ " + atoms.get(1) + ")";
        }
        if (atoms.size() > MAX_EXPLICIT_PAIRWISE_DISJOINT) {
            return "pairwise_disjoint(" + String.join(", ", atoms) + ")";
        }
        List<String> pairs = new ArrayList<>();
        for (int i = 0; i < atoms.size(); i++) {
            for (int j = i + 1; j < atoms.size(); j++) {
                pairs.add("¬(" + atoms.get(i) + " ∧ " + atoms.get(j) + ")");
            }
        }
        return "(" + String.join(" ∧ ", pairs) + ")";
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
        if (expr instanceof OWLObjectOneOf oneOf) {
            List<String> inds = oneOf.getIndividuals().stream()
                    .map(i -> individualName(i, closure)).sorted().toList();
            return "one of {" + String.join(", ", inds) + "}";
        }
        if (expr instanceof OWLObjectHasSelf hs) {
            return "something that " + objPropName(hs.getProperty(), closure) + " itself";
        }
        if (expr instanceof OWLObjectSomeValuesFrom sv) {
            return "something that " + objPropName(sv.getProperty(), closure)
                    + " some " + exprToEnglish(sv.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLObjectAllValuesFrom av) {
            return "something that " + objPropName(av.getProperty(), closure)
                    + " only " + exprToEnglish(av.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLObjectHasValue hv) {
            return "something that " + objPropName(hv.getProperty(), closure)
                    + " value " + individualName(hv.getFiller(), closure);
        }
        if (expr instanceof OWLObjectMinCardinality mc) {
            if (mc.getCardinality() == 0) {
                return "something that may have zero or more " + objPropName(mc.getProperty(), closure)
                        + " " + exprToEnglish(mc.getFiller(), closure, unsupported);
            }
            return "something that " + objPropName(mc.getProperty(), closure)
                    + " at least " + mc.getCardinality() + " "
                    + exprToEnglish(mc.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLObjectMaxCardinality mc) {
            return "something that " + objPropName(mc.getProperty(), closure)
                    + " at most " + mc.getCardinality() + " "
                    + exprToEnglish(mc.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLObjectExactCardinality ec) {
            return "something that " + objPropName(ec.getProperty(), closure)
                    + " exactly " + ec.getCardinality() + " "
                    + exprToEnglish(ec.getFiller(), closure, unsupported);
        }
        if (expr instanceof OWLDataSomeValuesFrom dsv) {
            return "something that has " + dataPropName(dsv.getProperty(), closure, unsupported)
                    + " in " + dataRangeToEnglish(dsv.getFiller(), unsupported);
        }
        if (expr instanceof OWLDataAllValuesFrom dav) {
            return "something that has " + dataPropName(dav.getProperty(), closure, unsupported)
                    + " only in " + dataRangeToEnglish(dav.getFiller(), unsupported);
        }
        if (expr instanceof OWLDataHasValue dhv) {
            return "something that has " + dataPropName(dhv.getProperty(), closure, unsupported)
                    + " equal to " + formatLiteral(dhv.getFiller());
        }
        if (expr instanceof OWLDataMinCardinality dmc) {
            if (dmc.getCardinality() == 0) {
                return "something that may have zero or more "
                        + dataPropName(dmc.getProperty(), closure, unsupported)
                        + " values in " + dataRangeToEnglish(dmc.getFiller(), unsupported);
            }
            return "something that has at least " + dmc.getCardinality() + " "
                    + dataPropName(dmc.getProperty(), closure, unsupported)
                    + " values in " + dataRangeToEnglish(dmc.getFiller(), unsupported);
        }
        if (expr instanceof OWLDataMaxCardinality dmc) {
            return "something that has at most " + dmc.getCardinality() + " "
                    + dataPropName(dmc.getProperty(), closure, unsupported)
                    + " values in " + dataRangeToEnglish(dmc.getFiller(), unsupported);
        }
        if (expr instanceof OWLDataExactCardinality dec) {
            return "something that has exactly " + dec.getCardinality() + " "
                    + dataPropName(dec.getProperty(), closure, unsupported)
                    + " values in " + dataRangeToEnglish(dec.getFiller(), unsupported);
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
        if (expr instanceof OWLObjectOneOf oneOf) {
            List<String> eqs = oneOf.getIndividuals().stream()
                    .map(i -> var + " = " + pred(individualName(i, closure)))
                    .sorted().toList();
            return "(" + String.join(" ∨ ", eqs) + ")";
        }
        if (expr instanceof OWLObjectHasSelf hs) {
            return objPropAtomFol(hs.getProperty(), var, var, closure);
        }
        String nextVar = "y" + (depth == 0 ? "" : Integer.toString(depth));
        if (expr instanceof OWLObjectSomeValuesFrom sv) {
            return "∃" + nextVar + " (" + objPropAtomFol(sv.getProperty(), var, nextVar, closure) + " ∧ "
                    + exprToFol(sv.getFiller(), nextVar, depth + 1, closure, unsupported) + ")";
        }
        if (expr instanceof OWLObjectAllValuesFrom av) {
            return "∀" + nextVar + " (" + objPropAtomFol(av.getProperty(), var, nextVar, closure) + " → "
                    + exprToFol(av.getFiller(), nextVar, depth + 1, closure, unsupported) + ")";
        }
        if (expr instanceof OWLObjectHasValue hv) {
            String ind = pred(individualName(hv.getFiller(), closure));
            return objPropAtomFol(hv.getProperty(), var, ind, closure);
        }
        if (expr instanceof OWLObjectMinCardinality mc) {
            String q = mc.getCardinality() == 1 ? "∃" : "∃≥" + mc.getCardinality() + " ";
            return q + nextVar + " (" + objPropAtomFol(mc.getProperty(), var, nextVar, closure) + " ∧ "
                    + exprToFol(mc.getFiller(), nextVar, depth + 1, closure, unsupported) + ")";
        }
        if (expr instanceof OWLObjectMaxCardinality mc) {
            return "∃≤" + mc.getCardinality() + " " + nextVar + " ("
                    + objPropAtomFol(mc.getProperty(), var, nextVar, closure) + " ∧ "
                    + exprToFol(mc.getFiller(), nextVar, depth + 1, closure, unsupported) + ")";
        }
        if (expr instanceof OWLObjectExactCardinality ec) {
            return "∃=" + ec.getCardinality() + " " + nextVar + " ("
                    + objPropAtomFol(ec.getProperty(), var, nextVar, closure) + " ∧ "
                    + exprToFol(ec.getFiller(), nextVar, depth + 1, closure, unsupported) + ")";
        }
        if (expr instanceof OWLDataSomeValuesFrom dsv) {
            String p = pred(dataPropName(dsv.getProperty(), closure, unsupported));
            return "∃" + nextVar + " (" + p + "(" + var + ", " + nextVar + ") ∧ "
                    + dataRangeToFol(dsv.getFiller(), nextVar, unsupported) + ")";
        }
        if (expr instanceof OWLDataAllValuesFrom dav) {
            String p = pred(dataPropName(dav.getProperty(), closure, unsupported));
            return "∀" + nextVar + " (" + p + "(" + var + ", " + nextVar + ") → "
                    + dataRangeToFol(dav.getFiller(), nextVar, unsupported) + ")";
        }
        if (expr instanceof OWLDataHasValue dhv) {
            String p = pred(dataPropName(dhv.getProperty(), closure, unsupported));
            return p + "(" + var + ", " + formatLiteral(dhv.getFiller()) + ")";
        }
        if (expr instanceof OWLDataMinCardinality dmc) {
            String p = pred(dataPropName(dmc.getProperty(), closure, unsupported));
            String q = dmc.getCardinality() == 1 ? "∃" : "∃≥" + dmc.getCardinality() + " ";
            return q + nextVar + " (" + p + "(" + var + ", " + nextVar + ") ∧ "
                    + dataRangeToFol(dmc.getFiller(), nextVar, unsupported) + ")";
        }
        if (expr instanceof OWLDataMaxCardinality dmc) {
            String p = pred(dataPropName(dmc.getProperty(), closure, unsupported));
            return "∃≤" + dmc.getCardinality() + " " + nextVar + " (" + p + "(" + var + ", " + nextVar + ") ∧ "
                    + dataRangeToFol(dmc.getFiller(), nextVar, unsupported) + ")";
        }
        if (expr instanceof OWLDataExactCardinality dec) {
            String p = pred(dataPropName(dec.getProperty(), closure, unsupported));
            return "∃=" + dec.getCardinality() + " " + nextVar + " (" + p + "(" + var + ", " + nextVar + ") ∧ "
                    + dataRangeToFol(dec.getFiller(), nextVar, unsupported) + ")";
        }
        unsupported.add("class_expression:" + expr.getClassExpressionType().getName());
        return "Unsupported(" + var + ")";
    }

    private static String objPropName(OWLObjectPropertyExpression prop, Set<OWLOntology> closure) {
        if (!prop.isAnonymous()) {
            return labelOrShortForm(prop.asOWLObjectProperty(), closure);
        }
        return "inverse of " + objPropName(prop.getInverseProperty(), closure);
    }

    private static String objPropSentence(OWLObjectPropertyExpression prop, String subj, String obj,
            Set<OWLOntology> closure) {
        if (!prop.isAnonymous()) {
            return subj + " " + labelOrShortForm(prop.asOWLObjectProperty(), closure) + " " + obj;
        }
        return objPropSentence(prop.getInverseProperty(), obj, subj, closure);
    }

    private static String objPropAtomFol(OWLObjectPropertyExpression prop, String subj, String obj,
            Set<OWLOntology> closure) {
        if (!prop.isAnonymous()) {
            return pred(labelOrShortForm(prop.asOWLObjectProperty(), closure)) + "(" + subj + ", " + obj + ")";
        }
        return objPropAtomFol(prop.getInverseProperty(), obj, subj, closure);
    }

    private static String dataPropName(OWLDataPropertyExpression prop, Set<OWLOntology> closure,
            Set<String> unsupported) {
        if (!prop.isAnonymous()) {
            return labelOrShortForm(prop.asOWLDataProperty(), closure);
        }
        unsupported.add("data_property_expression:anonymous");
        return prop.toString();
    }

    private static String individualName(OWLIndividual ind, Set<OWLOntology> closure) {
        return ind.isNamed() ? labelOrShortForm(ind.asOWLNamedIndividual(), closure) : "anon";
    }

    private static String formatLiteral(OWLLiteral lit) {
        return "\"" + lit.getLiteral().replace("\"", "\\\"") + "\"";
    }

    private static String dataRangeToEnglish(OWLDataRange range, Set<String> unsupported) {
        if (range.isDatatype()) {
            return range.asOWLDatatype().getIRI().getShortForm();
        }
        if (range instanceof OWLDataOneOf oneOf) {
            List<String> vals = oneOf.getValues().stream()
                    .map(LogicalRenderingService::formatLiteral).sorted().toList();
            return "one of {" + String.join(", ", vals) + "}";
        }
        if (range instanceof OWLDatatypeRestriction dr) {
            List<String> facets = new ArrayList<>();
            for (OWLFacetRestriction fr : dr.getFacetRestrictions()) {
                facets.add(facetSymbol(fr) + " " + fr.getFacetValue().getLiteral());
            }
            return dr.getDatatype().getIRI().getShortForm() + "[" + String.join(", ", facets) + "]";
        }
        if (range instanceof OWLDataIntersectionOf and) {
            return "(" + String.join(" and ", and.getOperands().stream()
                    .map(op -> dataRangeToEnglish(op, unsupported)).toList()) + ")";
        }
        if (range instanceof OWLDataUnionOf or) {
            return "(" + String.join(" or ", or.getOperands().stream()
                    .map(op -> dataRangeToEnglish(op, unsupported)).toList()) + ")";
        }
        if (range instanceof OWLDataComplementOf not) {
            return "not (" + dataRangeToEnglish(not.getDataRange(), unsupported) + ")";
        }
        unsupported.add("data_range:" + range.getDataRangeType().getName());
        return range.getDataRangeType().getName();
    }

    private static String dataRangeToFol(OWLDataRange range, String var, Set<String> unsupported) {
        if (range.isDatatype()) {
            return pred(range.asOWLDatatype().getIRI().getShortForm()) + "(" + var + ")";
        }
        if (range instanceof OWLDataOneOf oneOf) {
            List<String> eqs = oneOf.getValues().stream()
                    .map(v -> var + " = " + formatLiteral(v)).sorted().toList();
            return "(" + String.join(" ∨ ", eqs) + ")";
        }
        if (range instanceof OWLDatatypeRestriction dr) {
            List<String> conds = new ArrayList<>();
            conds.add(pred(dr.getDatatype().getIRI().getShortForm()) + "(" + var + ")");
            for (OWLFacetRestriction fr : dr.getFacetRestrictions()) {
                conds.add(var + " " + facetSymbol(fr) + " " + fr.getFacetValue().getLiteral());
            }
            return "(" + String.join(" ∧ ", conds) + ")";
        }
        if (range instanceof OWLDataIntersectionOf and) {
            return "(" + String.join(" ∧ ", and.getOperands().stream()
                    .map(op -> dataRangeToFol(op, var, unsupported)).toList()) + ")";
        }
        if (range instanceof OWLDataUnionOf or) {
            return "(" + String.join(" ∨ ", or.getOperands().stream()
                    .map(op -> dataRangeToFol(op, var, unsupported)).toList()) + ")";
        }
        if (range instanceof OWLDataComplementOf not) {
            return "¬(" + dataRangeToFol(not.getDataRange(), var, unsupported) + ")";
        }
        unsupported.add("data_range:" + range.getDataRangeType().getName());
        return pred(range.getDataRangeType().getName()) + "(" + var + ")";
    }

    private static String facetSymbol(OWLFacetRestriction fr) {
        return switch (fr.getFacet()) {
            case MIN_INCLUSIVE -> "≥";
            case MAX_INCLUSIVE -> "≤";
            case MIN_EXCLUSIVE -> ">";
            case MAX_EXCLUSIVE -> "<";
            case LENGTH -> "length =";
            case MIN_LENGTH -> "length ≥";
            case MAX_LENGTH -> "length ≤";
            case PATTERN -> "matches";
            default -> fr.getFacet().getSymbolicForm();
        };
    }

    private static void collectSwrlVars(SWRLAtom atom, Set<String> vars) {
        for (SWRLArgument arg : atom.getAllArguments()) {
            if (arg instanceof SWRLVariable var) {
                vars.add(swrlVarName(var));
            }
        }
    }

    private static String swrlVarName(SWRLVariable var) {
        String sf = var.getIRI().getShortForm();
        if (sf == null || sf.isBlank()) {
            return "x";
        }
        return sf.startsWith("?") ? sf.substring(1) : sf;
    }

    private static String swrlArgToString(SWRLArgument arg, Set<OWLOntology> closure) {
        if (arg instanceof SWRLVariable var) {
            return swrlVarName(var);
        }
        if (arg instanceof SWRLIndividualArgument ind) {
            return individualName(ind.getIndividual(), closure);
        }
        if (arg instanceof SWRLLiteralArgument lit) {
            return formatLiteral(lit.getLiteral());
        }
        return String.valueOf(arg);
    }

    private static String swrlAtomToEnglish(SWRLAtom atom, Set<OWLOntology> closure, Set<String> unsupported) {
        if (atom instanceof SWRLClassAtom ca) {
            return swrlArgToString(ca.getArgument(), closure) + " is "
                    + exprToEnglish(ca.getPredicate(), closure, unsupported);
        }
        if (atom instanceof SWRLObjectPropertyAtom opa) {
            return objPropSentence(opa.getPredicate(),
                    swrlArgToString(opa.getFirstArgument(), closure),
                    swrlArgToString(opa.getSecondArgument(), closure), closure);
        }
        if (atom instanceof SWRLDataPropertyAtom dpa) {
            return swrlArgToString(dpa.getFirstArgument(), closure) + " has "
                    + dataPropName(dpa.getPredicate(), closure, unsupported) + " equal to "
                    + swrlArgToString(dpa.getSecondArgument(), closure);
        }
        if (atom instanceof SWRLDataRangeAtom dra) {
            return swrlArgToString(dra.getArgument(), closure) + " is in "
                    + dataRangeToEnglish(dra.getPredicate(), unsupported);
        }
        if (atom instanceof SWRLSameIndividualAtom same) {
            return swrlArgToString(same.getFirstArgument(), closure) + " is the same individual as "
                    + swrlArgToString(same.getSecondArgument(), closure);
        }
        if (atom instanceof SWRLDifferentIndividualsAtom diff) {
            return swrlArgToString(diff.getFirstArgument(), closure) + " is different from "
                    + swrlArgToString(diff.getSecondArgument(), closure);
        }
        if (atom instanceof SWRLBuiltInAtom bi) {
            List<String> args = bi.getArguments().stream()
                    .map(a -> swrlArgToString(a, closure)).toList();
            return bi.getPredicate().getShortForm() + "(" + String.join(", ", args) + ")";
        }
        unsupported.add("swrl_atom:" + atom.getClass().getSimpleName());
        return atom.toString();
    }

    private static String swrlAtomToFol(SWRLAtom atom, Set<OWLOntology> closure, Set<String> unsupported) {
        if (atom instanceof SWRLClassAtom ca) {
            return exprToFol(ca.getPredicate(),
                    swrlArgToString(ca.getArgument(), closure), 0, closure, unsupported);
        }
        if (atom instanceof SWRLObjectPropertyAtom opa) {
            return objPropAtomFol(opa.getPredicate(),
                    swrlArgToString(opa.getFirstArgument(), closure),
                    swrlArgToString(opa.getSecondArgument(), closure), closure);
        }
        if (atom instanceof SWRLDataPropertyAtom dpa) {
            return pred(dataPropName(dpa.getPredicate(), closure, unsupported))
                    + "(" + swrlArgToString(dpa.getFirstArgument(), closure) + ", "
                    + swrlArgToString(dpa.getSecondArgument(), closure) + ")";
        }
        if (atom instanceof SWRLDataRangeAtom dra) {
            return dataRangeToFol(dra.getPredicate(),
                    swrlArgToString(dra.getArgument(), closure), unsupported);
        }
        if (atom instanceof SWRLSameIndividualAtom same) {
            return swrlArgToString(same.getFirstArgument(), closure) + " = "
                    + swrlArgToString(same.getSecondArgument(), closure);
        }
        if (atom instanceof SWRLDifferentIndividualsAtom diff) {
            return swrlArgToString(diff.getFirstArgument(), closure) + " ≠ "
                    + swrlArgToString(diff.getSecondArgument(), closure);
        }
        if (atom instanceof SWRLBuiltInAtom bi) {
            List<String> args = bi.getArguments().stream()
                    .map(a -> swrlArgToString(a, closure)).toList();
            return pred(bi.getPredicate().getShortForm()) + "(" + String.join(", ", args) + ")";
        }
        unsupported.add("swrl_atom:" + atom.getClass().getSimpleName());
        return atom.toString();
    }

    private static String pred(String raw) {
        if (raw == null) {
            return "Term";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "Term";
        }
        String sanitized = trimmed.replaceAll("[^A-Za-z0-9_]", "_");
        if (containsAlphanumeric(sanitized)) {
            return sanitized;
        }
        return switch (trimmed) {
            case "<=" -> "le";
            case ">=" -> "ge";
            case "!=", "<>" -> "neq";
            case "==", "=" -> "eq";
            case "<" -> "lt";
            case ">" -> "gt";
            case "+" -> "plus";
            case "-" -> "minus";
            case "*" -> "times";
            case "/" -> "div";
            default -> {
                StringBuilder hex = new StringBuilder("sym");
                for (int i = 0; i < trimmed.length(); i++) {
                    hex.append('_').append(Integer.toHexString(trimmed.charAt(i)));
                }
                yield hex.toString();
            }
        };
    }

    private static boolean containsAlphanumeric(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                return true;
            }
        }
        return false;
    }
}
