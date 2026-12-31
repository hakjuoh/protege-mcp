package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

public final class MultipleDefinitionsSmell implements SmellCheck {

    @Override
    public String id() {
        return "multiple_definitions";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        boolean allowComment = ctx.hints().definitionProperties().size() == 1
                && ctx.hints().definitionProperties().contains(EntityVocabulary.RDFS_COMMENT);
        Map<String, Map<String, Integer>> counts = new LinkedHashMap<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                OWLAnnotationProperty prop = ax.getProperty();
                if (!EntityVocabulary.isDefinitionProperty(prop, ctx.defProps())) continue;
                if (prop.isComment() && !allowComment) continue;
                if (!(ax.getValue() instanceof OWLLiteral lit)) continue;
                String lang = lit.hasLang() ? lit.getLang().toLowerCase(Locale.ROOT) : "";
                String key = subjIri + "|" + prop.getIRI();
                counts.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).merge(lang, 1, Integer::sum);
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var entry : counts.entrySet()) {
            if (examples.size() >= ctx.cap()) break;
            for (var langCount : entry.getValue().entrySet()) {
                if (langCount.getValue() > 1) {
                    String[] parts = entry.getKey().split("\\|", 2);
                    examples.add(Map.of(
                            "entity", parts[0],
                            "property", parts[1],
                            "language_tag", langCount.getKey().isEmpty() ? "(none)" : langCount.getKey(),
                            "count", langCount.getValue()));
                    break;
                }
            }
        }
        return SmellCheck.smellCheck("multiple_definitions", "warn",
                "Entity carries more than one definition in the same language on a definition property.",
                examples);
    }
}
