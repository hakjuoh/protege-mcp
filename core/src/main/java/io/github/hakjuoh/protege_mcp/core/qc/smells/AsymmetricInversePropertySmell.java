package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;

public final class AsymmetricInversePropertySmell implements SmellCheck {

    @Override
    public String id() {
        return "asymmetric_inverse_property";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        List<Map<String, Object>> examples = new ArrayList<>();
        Set<String> seenPairs = new LinkedHashSet<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLInverseObjectPropertiesAxiom ax : ont.getAxioms(AxiomType.INVERSE_OBJECT_PROPERTIES)) {
                if (examples.size() >= ctx.cap()) break;
                if (ax.getFirstProperty().isAnonymous() || ax.getSecondProperty().isAnonymous()) continue;
                OWLObjectProperty p = ax.getFirstProperty().asOWLObjectProperty();
                OWLObjectProperty q = ax.getSecondProperty().asOWLObjectProperty();
                String key = p.getIRI().toString().compareTo(q.getIRI().toString()) <= 0
                        ? p.getIRI() + "|" + q.getIRI() : q.getIRI() + "|" + p.getIRI();
                if (!seenPairs.add(key)) continue;
                Set<OWLClassExpression> domP = new LinkedHashSet<>(EntitySearcher.getDomains(p, ctx.closure()));
                Set<OWLClassExpression> rngP = new LinkedHashSet<>(EntitySearcher.getRanges(p, ctx.closure()));
                Set<OWLClassExpression> domQ = new LinkedHashSet<>(EntitySearcher.getDomains(q, ctx.closure()));
                Set<OWLClassExpression> rngQ = new LinkedHashSet<>(EntitySearcher.getRanges(q, ctx.closure()));
                if (domP.isEmpty() && rngP.isEmpty() && domQ.isEmpty() && rngQ.isEmpty()) continue;
                if (!domP.equals(rngQ) || !rngP.equals(domQ)) {
                    examples.add(Map.of(
                            "property", p.getIRI().toString(),
                            "inverse_property", q.getIRI().toString(),
                            "domain_matches_inverse_range", domP.equals(rngQ),
                            "range_matches_inverse_domain", rngP.equals(domQ)));
                }
            }
        }
        return SmellCheck.smellCheck("asymmetric_inverse_property", "warn",
                "Explicit owl:inverseOf property pair has asymmetric or one-sided domain/range declarations.",
                examples);
    }
}
