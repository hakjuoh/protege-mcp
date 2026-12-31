package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLOntology;

public final class VacuousAxiomSmell implements SmellCheck {

    @Override
    public String id() {
        return "vacuous_axiom";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLAxiom ax : ont.getLogicalAxioms()) {
                if (examples.size() >= ctx.cap()) break;
                String kind = null;
                if (ax instanceof OWLObjectPropertyDomainAxiom d && d.getDomain().isOWLThing()) {
                    kind = "object_domain_owl_thing";
                } else if (ax instanceof OWLObjectPropertyRangeAxiom r && r.getRange().isOWLThing()) {
                    kind = "object_range_owl_thing";
                } else if (ax instanceof OWLDataPropertyDomainAxiom d && d.getDomain().isOWLThing()) {
                    kind = "data_domain_owl_thing";
                } else if (ax instanceof OWLDataPropertyRangeAxiom r && r.getRange().isTopDatatype()) {
                    kind = "data_range_top_datatype";
                } else if (ax instanceof OWLDisjointClassesAxiom dc
                        && dc.getClassExpressionsAsList().stream().distinct().count() < 2) {
                    kind = "singleton_disjoint_classes";
                } else if (ax instanceof OWLEquivalentClassesAxiom ec
                        && ec.getClassExpressionsAsList().stream().distinct().count() < 2) {
                    kind = "singleton_equivalent_classes";
                }
                if (kind != null) {
                    examples.add(Map.of("kind", kind, "axiom", ax.toString()));
                }
            }
            if (examples.size() >= ctx.cap()) break;
        }
        return SmellCheck.smellCheck("vacuous_axiom", "info",
                "Axiom is logically vacuous (e.g., domain/range owl:Thing or singleton equivalence/disjointness).",
                examples);
    }
}
