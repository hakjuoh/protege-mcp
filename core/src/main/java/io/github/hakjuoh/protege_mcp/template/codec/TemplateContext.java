package io.github.hakjuoh.protege_mcp.template.codec;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.semanticweb.owlapi.model.OWLOntology;

/** Shared compilation/inspection/emission context passed to {@link TemplateFormatCodec}. */
public record TemplateContext(
        Map<String, String> prefixes,
        OntologyVocabularyContext vocabulary,
        OWLOntology activeOntology
) {
    public TemplateContext {
        prefixes = prefixes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(prefixes));
        vocabulary = vocabulary != null ? vocabulary
                : (activeOntology != null ? OntologyVocabularyContext.from(activeOntology)
                        : OntologyVocabularyContext.empty());
    }

    public static TemplateContext of(Map<String, String> prefixes) {
        return new TemplateContext(prefixes, OntologyVocabularyContext.empty(), null);
    }

    public static TemplateContext of(Map<String, String> prefixes, OWLOntology activeOntology) {
        return new TemplateContext(prefixes, OntologyVocabularyContext.from(activeOntology), activeOntology);
    }
}
