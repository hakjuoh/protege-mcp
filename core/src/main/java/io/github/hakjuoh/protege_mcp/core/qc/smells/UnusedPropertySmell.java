package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLProperty;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.qc.OwnedSignature;

public final class UnusedPropertySmell implements SmellCheck {

    @Override
    public String id() {
        return "unused_property";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Set<OWLProperty> used = new LinkedHashSet<>();
        for (OWLOntology ont : ctx.closure()) {
            for (OWLAxiom ax : ont.getLogicalAxioms()) {
                if (isNonUsagePropertyAxiom(ax)) continue;
                used.addAll(ax.getObjectPropertiesInSignature());
                used.addAll(ax.getDataPropertiesInSignature());
            }
        }
        OwnedSignature sig = OwnedSignature.of(ctx.scope(), ctx.closure());
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLObjectProperty op : sig.objectProperties) {
            if (examples.size() >= ctx.cap()) break;
            if (!SyntacticImpactService.isDeprecated(op, ctx.closure()) && !used.contains(op)) {
                examples.add(Map.of("property", op.getIRI().toString(), "kind", "object"));
            }
        }
        for (OWLDataProperty dp : sig.dataProperties) {
            if (examples.size() >= ctx.cap()) break;
            if (!SyntacticImpactService.isDeprecated(dp, ctx.closure()) && !used.contains(dp)) {
                examples.add(Map.of("property", dp.getIRI().toString(), "kind", "data"));
            }
        }
        return SmellCheck.smellCheck("unused_property", "info",
                "Owned property is never referenced outside its declaration, annotations, domain/range, or characteristics.",
                examples);
    }

    private static boolean isNonUsagePropertyAxiom(OWLAxiom ax) {
        AxiomType<?> type = ax.getAxiomType();
        return type == AxiomType.OBJECT_PROPERTY_DOMAIN
                || type == AxiomType.OBJECT_PROPERTY_RANGE
                || type == AxiomType.DATA_PROPERTY_DOMAIN
                || type == AxiomType.DATA_PROPERTY_RANGE
                || type == AxiomType.FUNCTIONAL_OBJECT_PROPERTY
                || type == AxiomType.INVERSE_FUNCTIONAL_OBJECT_PROPERTY
                || type == AxiomType.TRANSITIVE_OBJECT_PROPERTY
                || type == AxiomType.SYMMETRIC_OBJECT_PROPERTY
                || type == AxiomType.ASYMMETRIC_OBJECT_PROPERTY
                || type == AxiomType.REFLEXIVE_OBJECT_PROPERTY
                || type == AxiomType.IRREFLEXIVE_OBJECT_PROPERTY
                || type == AxiomType.FUNCTIONAL_DATA_PROPERTY;
    }
}
