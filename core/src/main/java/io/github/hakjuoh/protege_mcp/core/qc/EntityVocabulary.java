package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.Locale;

import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLEntity;

/** Shared reserved-namespace and definition-property predicates for structural and governance QC. */
public final class EntityVocabulary {

    public static final String SKOS_DEFINITION = "http://www.w3.org/2004/02/skos/core#definition";

    private static final String[] RESERVED = {
            "http://www.w3.org/2002/07/owl#",
            "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
            "http://www.w3.org/2000/01/rdf-schema#",
            "http://www.w3.org/2001/XMLSchema#"};

    private static final String[] TOOL_INTERNAL = {
            "https://hakjuoh.github.io/protege-mcp/"};

    private static final String[] WELL_KNOWN = {
            "http://purl.org/dc/terms/", "http://purl.org/dc/elements/1.1/",
            "http://www.w3.org/2004/02/skos/core#", "http://xmlns.com/foaf/0.1/",
            "http://www.w3.org/ns/prov#", "http://www.geneontology.org/formats/oboInOwl#",
            "http://purl.obolibrary.org/obo/IAO_"};

    private EntityVocabulary() {
    }

    public static boolean isDefinitionProperty(OWLAnnotationProperty property) {
        if (property == null) {
            return false;
        }
        if (property.isComment() || SKOS_DEFINITION.equals(property.getIRI().toString())) {
            return true;
        }
        String shortForm = property.getIRI().getShortForm();
        return shortForm != null && shortForm.toLowerCase(Locale.ROOT).endsWith("definition");
    }

    public static boolean isReserved(OWLEntity entity) {
        if (entity == null || entity.isBuiltIn()) {
            return true;
        }
        String iri = entity.getIRI().toString();
        for (String prefix : RESERVED) {
            if (iri.startsWith(prefix)) return true;
        }
        for (String prefix : TOOL_INTERNAL) {
            if (iri.startsWith(prefix)) return true;
        }
        if (entity.isOWLAnnotationProperty()) {
            for (String prefix : WELL_KNOWN) {
                if (iri.startsWith(prefix)) return true;
            }
        }
        return false;
    }
}
