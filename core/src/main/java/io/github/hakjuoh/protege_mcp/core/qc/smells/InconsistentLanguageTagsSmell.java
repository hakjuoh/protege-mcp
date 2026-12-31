package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

public final class InconsistentLanguageTagsSmell implements SmellCheck {

    @Override
    public String id() {
        return "inconsistent_language_tags";
    }

    @Override
    public Map<String, Object> run(SmellContext ctx) {
        Map<String, Integer> langFreq = new LinkedHashMap<>();
        Map<String, Map<String, Set<String>>> entityPropLangs = new LinkedHashMap<>();
        for (OWLOntology ont : ctx.scope()) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                OWLAnnotationProperty prop = ax.getProperty();
                String propIri = prop.getIRI().toString();
                if (!EntityVocabulary.isLabelProperty(prop, ctx.labelProps())
                        && !EntityVocabulary.isDefinitionProperty(prop, ctx.defProps())) {
                    continue;
                }
                if (!(ax.getValue() instanceof OWLLiteral lit)) continue;
                String lang = lit.hasLang() ? lit.getLang().toLowerCase(Locale.ROOT) : "";
                langFreq.merge(lang, 1, Integer::sum);
                entityPropLangs
                        .computeIfAbsent(subjIri.toString(), ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(propIri, ignored -> new LinkedHashSet<>())
                        .add(lang);
            }
        }
        if (langFreq.isEmpty()) {
            return null;
        }
        List<String> required = ctx.hints().requiredLanguages().stream()
                .map(l -> l.toLowerCase(Locale.ROOT)).toList();
        boolean hasTagged = langFreq.keySet().stream().anyMatch(l -> !l.isEmpty());
        boolean hasUntagged = langFreq.containsKey("");
        if (required.isEmpty() && (!hasTagged || !hasUntagged)) {
            return null;
        }
        String targetLang = !required.isEmpty() ? required.get(0)
                : langFreq.entrySet().stream()
                        .filter(e -> !e.getKey().isEmpty())
                        .max(Map.Entry.comparingByValue())
                        .map(Map.Entry::getKey)
                        .orElse("");
        if (targetLang.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var eEntry : entityPropLangs.entrySet()) {
            for (var pEntry : eEntry.getValue().entrySet()) {
                if (examples.size() >= ctx.cap()) break;
                Set<String> langs = pEntry.getValue();
                boolean mixesTaggedAndUntagged = langs.contains("") && langs.size() > 1;
                boolean onlyUntagged = langs.size() == 1 && langs.contains("");
                boolean missingRequired = !required.isEmpty()
                        && required.stream().noneMatch(r -> langs.stream()
                                .anyMatch(l -> l.equals(r) || l.startsWith(r + "-")));
                if (mixesTaggedAndUntagged || onlyUntagged || missingRequired) {
                    examples.add(Map.of(
                            "entity", eEntry.getKey(),
                            "property", pEntry.getKey(),
                            "language_tags", List.copyOf(langs),
                            "expected_tag", targetLang));
                }
            }
            if (examples.size() >= ctx.cap()) break;
        }
        return SmellCheck.smellCheck("inconsistent_language_tags", "info",
                "Missing required/dominant BCP-47 language tag or mixing tagged and untagged literals on the same property.",
                examples);
    }
}
