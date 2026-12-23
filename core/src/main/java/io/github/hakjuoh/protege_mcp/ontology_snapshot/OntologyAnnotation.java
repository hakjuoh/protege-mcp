package io.github.hakjuoh.protege_mcp.ontology_snapshot;

/**
 * One ontology-header annotation in dependency-clean form. {@code valueKind} is
 * {@code literal} (with {@code literalValue} and optional {@code language} / {@code datatypeIri})
 * or {@code iri} (with {@code iriValue}).
 */
public record OntologyAnnotation(
        String propertyIri,
        String valueKind,
        String literalValue,
        String language,
        String datatypeIri,
        String iriValue) {

    public OntologyAnnotation {
        if (propertyIri == null || propertyIri.isBlank()) {
            throw new IllegalArgumentException("propertyIri must not be blank");
        }
        if (!"literal".equals(valueKind) && !"iri".equals(valueKind)) {
            throw new IllegalArgumentException("valueKind must be 'literal' or 'iri'");
        }
        if ("literal".equals(valueKind) && literalValue == null) {
            throw new IllegalArgumentException("a literal annotation needs a value");
        }
        if ("iri".equals(valueKind) && (iriValue == null || iriValue.isBlank())) {
            throw new IllegalArgumentException("an IRI annotation needs a value");
        }
    }

    public static OntologyAnnotation literal(String propertyIri, String value,
            String language, String datatypeIri) {
        return new OntologyAnnotation(propertyIri, "literal", value, language, datatypeIri, null);
    }

    public static OntologyAnnotation iri(String propertyIri, String value) {
        return new OntologyAnnotation(propertyIri, "iri", null, null, null, value);
    }

    public boolean isLiteral() {
        return "literal".equals(valueKind);
    }

    public boolean isIri() {
        return "iri".equals(valueKind);
    }
}
