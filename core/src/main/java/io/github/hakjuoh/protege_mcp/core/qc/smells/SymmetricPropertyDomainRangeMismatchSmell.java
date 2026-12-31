package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;

public final class SymmetricPropertyDomainRangeMismatchSmell implements SmellCheck {

    @Override
    public String id() {
        return "symmetric_property_domain_range_mismatch";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        List<Map<String, Object>> examples = new ArrayList<>();
        Set<OWLObjectProperty> props = new LinkedHashSet<>();
        for (OWLOntology ont : ctx.scope()) {
            props.addAll(ont.getObjectPropertiesInSignature());
        }
        for (OWLObjectProperty op : props) {
            if (op.isBuiltIn() || examples.size() >= ctx.cap()) continue;
            boolean sym = EntitySearcher.isSymmetric(op, ctx.closure());
            boolean asym = EntitySearcher.isAsymmetric(op, ctx.closure());
            boolean refl = EntitySearcher.isReflexive(op, ctx.closure());
            boolean irrefl = EntitySearcher.isIrreflexive(op, ctx.closure());
            if ((sym && asym) || (refl && irrefl)) {
                examples.add(Map.of(
                        "property", op.getIRI().toString(),
                        "reason", "contradictory_property_characteristics"));
                continue;
            }
            if (sym) {
                Set<OWLClassExpression> doms = new LinkedHashSet<>(EntitySearcher.getDomains(op, ctx.closure()));
                Set<OWLClassExpression> rngs = new LinkedHashSet<>(EntitySearcher.getRanges(op, ctx.closure()));
                if ((!doms.isEmpty() || !rngs.isEmpty()) && !doms.equals(rngs)) {
                    examples.add(Map.of(
                            "property", op.getIRI().toString(),
                            "reason", "symmetric_domain_range_mismatch"));
                }
            }
        }
        return SmellCheck.smellCheck("symmetric_property_domain_range_mismatch", "warn",
                "Symmetric property has mismatched domain/range or property declares contradictory characteristics.",
                examples);
    }
}
