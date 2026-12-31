package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.OwnedSignature;

public final class PlaceholderDefinitionSmell implements SmellCheck {

    @Override
    public String id() {
        return "placeholder_definition";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLEntity entity : OwnedSignature.of(ctx.scope(), ctx.closure()).definable) {
            if (examples.size() >= ctx.cap()) break;
            if (SyntacticImpactService.isDeprecated(entity, ctx.closure())) continue;
            for (OWLOntology ont : ctx.scope()) {
                for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                    if (!EntityVocabulary.isDefinitionProperty(ann.getProperty(), ctx.defProps())) continue;
                    if (!(ann.getValue() instanceof OWLLiteral lit)) continue;
                    if (EntityVocabulary.isPlaceholderDefinition(lit.getLiteral())) {
                        examples.add(Map.of(
                                "entity", entity.getIRI().toString(),
                                "property", ann.getProperty().getIRI().toString(),
                                "value", lit.getLiteral()));
                        if (examples.size() >= ctx.cap()) break;
                    }
                }
                if (examples.size() >= ctx.cap()) break;
            }
        }
        return SmellCheck.smellCheck("placeholder_definition", "warn",
                "Entity carries an empty or placeholder definition (e.g., TODO, TBD, N/A).",
                examples);
    }
}
