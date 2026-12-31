package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLProperty;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;

public final class TopPropertyAttachmentSmell implements SmellCheck {

    @Override
    public String id() {
        return "top_property_attachment";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Set<OWLObjectProperty> ops = new LinkedHashSet<>();
        Set<OWLDataProperty> dps = new LinkedHashSet<>();
        Set<OWLOntology> importedOnts = new LinkedHashSet<>(ctx.closure());
        importedOnts.remove(ctx.active());
        boolean hasNonTopObjSuper = false;
        boolean hasNonTopDataSuper = false;
        for (OWLOntology ont : ctx.scope()) {
            ops.addAll(ont.getObjectPropertiesInSignature());
            dps.addAll(ont.getDataPropertiesInSignature());
        }
        for (OWLOntology ont : ctx.closure()) {
            for (OWLSubObjectPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_OBJECT_PROPERTY)) {
                if (!ax.getSuperProperty().isAnonymous()
                        && !ax.getSuperProperty().asOWLObjectProperty().isOWLTopObjectProperty()) {
                    hasNonTopObjSuper = true;
                }
            }
            for (OWLSubDataPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_DATA_PROPERTY)) {
                if (!ax.getSuperProperty().isOWLTopDataProperty()) {
                    hasNonTopDataSuper = true;
                }
            }
        }
        int ownedObjTotal = 0;
        int ownedObjUnderImported = 0;
        for (OWLObjectProperty op : ops) {
            if (op.isBuiltIn()) continue;
            ownedObjTotal++;
            for (OWLOntology ont : ctx.scope()) {
                for (OWLSubObjectPropertyOfAxiom ax : ont.getObjectSubPropertyAxiomsForSubProperty(op)) {
                    if (!ax.getSuperProperty().isAnonymous()) {
                        OWLObjectProperty sup = ax.getSuperProperty().asOWLObjectProperty();
                        if (!sup.isOWLTopObjectProperty() && SmellHelpers.declaredIn(sup, importedOnts)) {
                            ownedObjUnderImported++;
                            break;
                        }
                    }
                }
            }
        }
        boolean flagUnparentedObj = ownedObjTotal >= 2 && ownedObjUnderImported * 5 >= ownedObjTotal * 3;
        List<Map<String, Object>> examples = new ArrayList<>();
        if (hasNonTopObjSuper || flagUnparentedObj) {
            for (OWLObjectProperty op : ops) {
                if (op.isBuiltIn() || examples.size() >= ctx.cap()) continue;
                boolean explicitTop = false;
                boolean hasNonTop = false;
                for (OWLOntology ont : ctx.closure()) {
                    for (OWLSubObjectPropertyOfAxiom ax : ont.getObjectSubPropertyAxiomsForSubProperty(op)) {
                        if (!ax.getSuperProperty().isAnonymous()) {
                            if (ax.getSuperProperty().asOWLObjectProperty().isOWLTopObjectProperty()) {
                                explicitTop = true;
                            } else {
                                hasNonTop = true;
                            }
                        }
                    }
                }
                if (!hasNonTop && explicitTop) {
                    examples.add(Map.of("property", op.getIRI().toString(),
                            "kind", "object_property", "attached_to", "owl:topObjectProperty"));
                } else if (!hasNonTop && flagUnparentedObj && !SmellHelpers.declaredIn(op, importedOnts)) {
                    examples.add(Map.of("property", op.getIRI().toString(),
                            "kind", "object_property", "attached_to", "unparented_root"));
                }
            }
        }
        if (hasNonTopDataSuper) {
            collectTopPropertyAttachments(dps, "data_property", "owl:topDataProperty", ctx.cap(), examples,
                    dp -> ctx.closure().stream()
                            .flatMap(ont -> ont.getDataSubPropertyAxiomsForSubProperty(dp).stream())
                            .map(ax -> ax.getSuperProperty().isOWLTopDataProperty()));
        }
        return SmellCheck.smellCheck("top_property_attachment", "warn",
                "Owned property attaches directly to owl:top*Property or lacks an upper-ontology super-property where sibling properties use imported super-properties.",
                examples);
    }

    private static <P extends OWLProperty> void collectTopPropertyAttachments(
            Set<P> props, String kind, String topName, int cap, List<Map<String, Object>> examples,
            java.util.function.Function<P, java.util.stream.Stream<Boolean>> superIsTopStream) {
        for (P prop : props) {
            if (prop.isBuiltIn() || examples.size() >= cap) {
                continue;
            }
            boolean[] flags = { false, false };
            superIsTopStream.apply(prop).forEach(isTop -> {
                if (isTop) flags[0] = true;
                else flags[1] = true;
            });
            if (!flags[1] && flags[0]) {
                examples.add(Map.of("property", prop.getIRI().toString(),
                        "kind", kind, "attached_to", topName));
            }
        }
    }
}
