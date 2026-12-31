package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLOntology;

public final class MultipleDomainOrRangeSmell implements SmellCheck {

    @Override
    public String id() {
        return "multiple_domain_or_range";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Map<String, Integer> domCounts = new LinkedHashMap<>();
        Map<String, Integer> rngCounts = new LinkedHashMap<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLObjectPropertyDomainAxiom ax : ont.getAxioms(AxiomType.OBJECT_PROPERTY_DOMAIN)) {
                if (!ax.getProperty().isAnonymous()) {
                    domCounts.merge(ax.getProperty().asOWLObjectProperty().getIRI().toString(), 1, Integer::sum);
                }
            }
            for (OWLObjectPropertyRangeAxiom ax : ont.getAxioms(AxiomType.OBJECT_PROPERTY_RANGE)) {
                if (!ax.getProperty().isAnonymous()) {
                    rngCounts.merge(ax.getProperty().asOWLObjectProperty().getIRI().toString(), 1, Integer::sum);
                }
            }
            for (OWLDataPropertyDomainAxiom ax : ont.getAxioms(AxiomType.DATA_PROPERTY_DOMAIN)) {
                if (!ax.getProperty().isAnonymous()) {
                    domCounts.merge(ax.getProperty().asOWLDataProperty().getIRI().toString(), 1, Integer::sum);
                }
            }
            for (OWLDataPropertyRangeAxiom ax : ont.getAxioms(AxiomType.DATA_PROPERTY_RANGE)) {
                if (!ax.getProperty().isAnonymous()) {
                    rngCounts.merge(ax.getProperty().asOWLDataProperty().getIRI().toString(), 1, Integer::sum);
                }
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        domCounts.forEach((p, c) -> {
            if (c >= 2 && examples.size() < ctx.cap()) {
                examples.add(Map.of("property", p, "slot", "domain", "axiom_count", c));
            }
        });
        rngCounts.forEach((p, c) -> {
            if (c >= 2 && examples.size() < ctx.cap()) {
                examples.add(Map.of("property", p, "slot", "range", "axiom_count", c));
            }
        });
        return SmellCheck.smellCheck("multiple_domain_or_range", "warn",
                "Property declares >=2 separate domain or range axioms (OWL semantics intersects them rather than forming a union).",
                examples);
    }
}
