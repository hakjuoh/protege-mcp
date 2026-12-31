package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.qc.OwnedSignature;

public final class PropertyCharacteristicConflictSmell implements SmellCheck {

    @Override
    public String id() {
        return "property_characteristic_conflict";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLObjectProperty op : OwnedSignature.of(ctx.scope(), ctx.closure()).objectProperties) {
            if (examples.size() >= ctx.cap()) break;
            if (SyntacticImpactService.isDeprecated(op, ctx.closure())) continue;
            boolean sym = false, asym = false, refl = false, irrefl = false;
            boolean trans = false, func = false, invFunc = false;
            Set<IRI> inverses = new LinkedHashSet<>();
            for (OWLOntology ont : ctx.closure()) {
                sym |= !ont.getSymmetricObjectPropertyAxioms(op).isEmpty();
                asym |= !ont.getAsymmetricObjectPropertyAxioms(op).isEmpty();
                refl |= !ont.getReflexiveObjectPropertyAxioms(op).isEmpty();
                irrefl |= !ont.getIrreflexiveObjectPropertyAxioms(op).isEmpty();
                trans |= !ont.getTransitiveObjectPropertyAxioms(op).isEmpty();
                func |= !ont.getFunctionalObjectPropertyAxioms(op).isEmpty();
                invFunc |= !ont.getInverseFunctionalObjectPropertyAxioms(op).isEmpty();
                for (OWLInverseObjectPropertiesAxiom ax : ont.getInverseObjectPropertyAxioms(op)) {
                    for (OWLObjectPropertyExpression other : ax.getProperties()) {
                        if (other.isAnonymous()) continue;
                        if (ax.getFirstProperty().equals(op) && ax.getSecondProperty().equals(op)) {
                            inverses.add(op.getIRI());
                        } else if (!other.asOWLObjectProperty().equals(op)) {
                            inverses.add(other.asOWLObjectProperty().getIRI());
                        }
                    }
                }
            }
            String prop = op.getIRI().toString();
            if (inverses.contains(op.getIRI()) && !sym) {
                examples.add(Map.of("property", prop, "reason", "self_inverse_without_symmetric"));
            }
            if (sym && inverses.stream().anyMatch(inv -> !inv.equals(op.getIRI()))) {
                examples.add(Map.of("property", prop, "reason", "symmetric_with_distinct_inverse"));
            }
            if (sym && asym) {
                examples.add(Map.of("property", prop, "reason", "symmetric_and_asymmetric"));
            }
            if (refl && irrefl) {
                examples.add(Map.of("property", prop, "reason", "reflexive_and_irreflexive"));
            }
            if (asym && refl) {
                examples.add(Map.of("property", prop, "reason", "asymmetric_and_reflexive"));
            }
            if (trans && (func || invFunc || asym || irrefl)) {
                examples.add(Map.of("property", prop, "reason", "transitive_non_simple_conflict"));
            }
        }
        return SmellCheck.smellCheck("property_characteristic_conflict", "warn",
                "Object property declares contradictory or non-simple OWL 2 DL characteristic combinations.",
                examples);
    }
}
