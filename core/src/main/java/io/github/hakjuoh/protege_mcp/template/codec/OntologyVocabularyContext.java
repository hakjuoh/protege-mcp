package io.github.hakjuoh.protege_mcp.template.codec;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;

/**
 * Read-only snapshot of declared entity types from an active ontology and its imports closure.
 * Used during isolated RDF-to-OWL parsing so pre-declared imported object/data/annotation
 * properties and classes resolve without redundant declarations inside template expansions.
 */
public final class OntologyVocabularyContext {

    private static final OntologyVocabularyContext EMPTY =
            new OntologyVocabularyContext(Map.of(), "https://example.org/ontology#");

    private final Map<String, Set<String>> entityTypesByIri;
    private final String defaultNamespace;

    private OntologyVocabularyContext(Map<String, Set<String>> entityTypesByIri, String defaultNamespace) {
        Map<String, Set<String>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> e : entityTypesByIri.entrySet()) {
            copy.put(e.getKey(), Collections.unmodifiableSet(new LinkedHashSet<>(e.getValue())));
        }
        this.entityTypesByIri = Collections.unmodifiableMap(copy);
        this.defaultNamespace = defaultNamespace;
    }

    public static OntologyVocabularyContext empty() {
        return EMPTY;
    }

    public static OntologyVocabularyContext from(OWLOntology active) {
        if (active == null) {
            return EMPTY;
        }
        Map<String, Set<String>> types = new LinkedHashMap<>();
        for (OWLOntology ont : active.getImportsClosure()) {
            for (OWLEntity e : ont.getSignature()) {
                if (e.isBuiltIn()) {
                    continue;
                }
                String kind = entityTypeWireName(e);
                if (kind != null) {
                    types.computeIfAbsent(e.getIRI().toString(), k -> new LinkedHashSet<>()).add(kind);
                }
            }
        }
        return new OntologyVocabularyContext(types, defaultNamespace(active));
    }

    public static OntologyVocabularyContext of(Map<String, Set<String>> typesByIri, String defaultNamespace) {
        return new OntologyVocabularyContext(typesByIri == null ? Map.of() : typesByIri,
                (defaultNamespace == null || defaultNamespace.isBlank())
                        ? "https://example.org/ontology#" : defaultNamespace);
    }

    public boolean isEmpty() {
        return entityTypesByIri.isEmpty();
    }

    public Map<String, Set<String>> entityTypesByIri() {
        return entityTypesByIri;
    }

    public Set<String> typesOf(String iri) {
        return entityTypesByIri.getOrDefault(iri, Set.of());
    }

    public String defaultNamespace() {
        return defaultNamespace;
    }

    private static String entityTypeWireName(OWLEntity e) {
        if (e.isOWLClass()) return "class";
        if (e.isOWLObjectProperty()) return "object_property";
        if (e.isOWLDataProperty()) return "data_property";
        if (e.isOWLAnnotationProperty()) return "annotation_property";
        if (e.isOWLNamedIndividual()) return "individual";
        if (e.isOWLDatatype()) return "datatype";
        return null;
    }

    private static String defaultNamespace(OWLOntology active) {
        IRI iri = active.getOntologyID().getOntologyIRI().orNull();
        if (iri == null) {
            return "https://example.org/ontology#";
        }
        String s = iri.toString();
        return (s.endsWith("#") || s.endsWith("/")) ? s : s + "#";
    }
}
