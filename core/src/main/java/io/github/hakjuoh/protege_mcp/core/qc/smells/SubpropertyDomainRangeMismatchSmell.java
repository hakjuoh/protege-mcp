package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;

public final class SubpropertyDomainRangeMismatchSmell implements SmellCheck {

    @Override
    public String id() {
        return "subproperty_domain_range_mismatch";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLSubObjectPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_OBJECT_PROPERTY)) {
                if (examples.size() >= ctx.cap()) break;
                if (ax.getSubProperty().isAnonymous() || ax.getSuperProperty().isAnonymous()) continue;
                OWLObjectProperty sub = ax.getSubProperty().asOWLObjectProperty();
                OWLObjectProperty sup = ax.getSuperProperty().asOWLObjectProperty();
                checkCrossedDomainRange(sub.getIRI().toString(), sup.getIRI().toString(),
                        EntitySearcher.getDomains(sub, ctx.closure()), EntitySearcher.getDomains(sup, ctx.closure()),
                        "domain", ctx.closure(), examples, ctx.cap());
                checkCrossedDomainRange(sub.getIRI().toString(), sup.getIRI().toString(),
                        EntitySearcher.getRanges(sub, ctx.closure()), EntitySearcher.getRanges(sup, ctx.closure()),
                        "range", ctx.closure(), examples, ctx.cap());
            }
        }
        return SmellCheck.smellCheck("subproperty_domain_range_mismatch", "warn",
                "Sub-property declares a domain or range that is a proper superclass of its super-property's domain or range.",
                examples);
    }

    private static void checkCrossedDomainRange(String subIri, String supIri,
            Iterable<OWLClassExpression> subExprs, Iterable<OWLClassExpression> supExprs,
            String slot, Set<OWLOntology> closure,
            List<Map<String, Object>> examples, int cap) {
        for (OWLClassExpression subE : subExprs) {
            if (subE.isAnonymous()) continue;
            OWLClass subDom = subE.asOWLClass();
            for (OWLClassExpression supE : supExprs) {
                if (supE.isAnonymous()) continue;
                OWLClass supDom = supE.asOWLClass();
                if (!subDom.equals(supDom) && SmellHelpers.namedAncestors(supDom, closure).contains(subDom.getIRI())) {
                    if (examples.size() < cap) {
                        examples.add(Map.of(
                                "sub_property", subIri,
                                "super_property", supIri,
                                "slot", slot,
                                "sub_property_class", subDom.getIRI().toString(),
                                "super_property_class", supDom.getIRI().toString()));
                    }
                }
            }
        }
    }
}
