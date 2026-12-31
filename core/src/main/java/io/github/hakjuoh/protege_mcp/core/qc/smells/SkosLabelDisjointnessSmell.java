package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.OwnedSignature;

public final class SkosLabelDisjointnessSmell implements SmellCheck {

    @Override
    public String id() {
        return "skos_label_disjointness";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Set<String> skosLexicalProps = Set.of(
                EntityVocabulary.SKOS_PREF_LABEL,
                EntityVocabulary.SKOS_ALT_LABEL,
                EntityVocabulary.SKOS_HIDDEN_LABEL);
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLEntity entity : OwnedSignature.of(ctx.scope(), ctx.closure()).labelBearing) {
            if (examples.size() >= ctx.cap()) break;
            if (SyntacticImpactService.isDeprecated(entity, ctx.closure())) continue;
            Map<String, Set<String>> propsByLabelLang = new LinkedHashMap<>();
            Map<String, String> rawLabels = new LinkedHashMap<>();
            Map<String, String> langs = new LinkedHashMap<>();
            for (OWLOntology ont : ctx.scope()) {
                for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                    String propIri = ann.getProperty().getIRI().toString();
                    if (!skosLexicalProps.contains(propIri)) continue;
                    if (!(ann.getValue() instanceof OWLLiteral lit)) continue;
                    String lang = lit.hasLang() ? lit.getLang().trim().toLowerCase(Locale.ROOT) : "";
                    String key = lit.getLiteral() + "\u0001" + lang;
                    propsByLabelLang.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(propIri);
                    rawLabels.putIfAbsent(key, lit.getLiteral());
                    langs.putIfAbsent(key, lang);
                }
            }
            for (var entry : propsByLabelLang.entrySet()) {
                if (examples.size() >= ctx.cap()) break;
                if (entry.getValue().size() >= 2) {
                    examples.add(Map.of(
                            "entity", entity.getIRI().toString(),
                            "label", rawLabels.get(entry.getKey()),
                            "language_tag", langs.get(entry.getKey()),
                            "properties", List.copyOf(entry.getValue())));
                }
            }
        }
        return SmellCheck.smellCheck("skos_label_disjointness", "warn",
                "Entity reuses the same literal and language tag across multiple disjoint SKOS lexical label properties (W3C SKOS S13).",
                examples);
    }
}
