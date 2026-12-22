package io.github.hakjuoh.protege_mcp.template;

import java.util.Objects;

/** Parsed template directive instruction for a column. */
public record TemplateDirective(
        DirectiveType type,
        String rawDirective,
        String propertyRef,
        String expressionTemplate,
        String datatype,
        String languageTag,
        String splitDelimiter,
        boolean isIri
) {
    public TemplateDirective {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(rawDirective, "rawDirective must not be null");
    }

    public static TemplateDirective ignore(String raw) {
        return new TemplateDirective(DirectiveType.IGNORE, raw, null, null, null, null, null, false);
    }

    public static TemplateDirective id(String raw, String expressionTemplate) {
        return new TemplateDirective(DirectiveType.ID, raw, null, expressionTemplate, null, null, null, true);
    }

    public static TemplateDirective entityType(String raw) {
        return new TemplateDirective(DirectiveType.ENTITY_TYPE, raw, null, null, null, null, null, false);
    }

    public static TemplateDirective classType(String raw) {
        return new TemplateDirective(DirectiveType.CLASS_TYPE, raw, null, null, null, null, null, false);
    }

    public static TemplateDirective subClassOf(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.SUBCLASS_OF, raw, null, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective classExpression(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.CLASS_EXPRESSION, raw, null, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective equivalentClasses(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.EQUIVALENT_CLASSES, raw, null, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective disjointClasses(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.DISJOINT_CLASSES, raw, null, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective annotation(String raw, String propertyRef, String datatype, String lang, String split) {
        return new TemplateDirective(DirectiveType.ANNOTATION_ASSERTION, raw, propertyRef, null, datatype, lang, split, false);
    }

    public static TemplateDirective annotationIri(String raw, String propertyRef, String split) {
        return new TemplateDirective(DirectiveType.ANNOTATION_IRI, raw, propertyRef, null, null, null, split, true);
    }

    public static TemplateDirective annotationPair(String raw, String split) {
        return new TemplateDirective(DirectiveType.ANNOTATION_PAIR, raw, null, "%", null, null, split, false);
    }

    public static TemplateDirective axiomAnnotation(String raw, String propertyRef, String datatype, String lang, String split) {
        return new TemplateDirective(DirectiveType.AXIOM_ANNOTATION, raw, propertyRef, "%", datatype, lang, split, false);
    }

    public static TemplateDirective axiomAnnotationIri(String raw, String propertyRef, String split) {
        return new TemplateDirective(DirectiveType.AXIOM_ANNOTATION_IRI, raw, propertyRef, null, null, null, split, true);
    }

    public static TemplateDirective domain(String raw, String split) {
        return new TemplateDirective(DirectiveType.DOMAIN, raw, null, "%", null, null, split, false);
    }

    public static TemplateDirective range(String raw, String split) {
        return new TemplateDirective(DirectiveType.RANGE, raw, null, "%", null, null, split, false);
    }

    public static TemplateDirective characteristic(String raw, String split) {
        return new TemplateDirective(DirectiveType.CHARACTERISTIC, raw, null, null, null, null, split, false);
    }

    public static TemplateDirective objectProperty(String raw, String propertyRef, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.OBJECT_PROPERTY_ASSERTION, raw, propertyRef, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective dataProperty(String raw, String propertyRef, String datatype, String lang, String split) {
        return new TemplateDirective(DirectiveType.DATA_PROPERTY_ASSERTION, raw, propertyRef, null, datatype, lang, split, false);
    }

    public static TemplateDirective subPropertyOf(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.SUB_PROPERTY_OF, raw, null, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective equivalentProperties(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.EQUIVALENT_PROPERTIES, raw, null, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective disjointProperties(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.DISJOINT_PROPERTIES, raw, null, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective inverseProperty(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.INVERSE_PROPERTY, raw, null, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective individual(String raw, String propertyRef, String split) {
        return new TemplateDirective(DirectiveType.INDIVIDUAL, raw, propertyRef, null, null, null, split, true);
    }

    public static TemplateDirective sameIndividual(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.SAME_INDIVIDUAL, raw, null, expressionTemplate, null, null, split, true);
    }

    public static TemplateDirective differentIndividuals(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.DIFFERENT_INDIVIDUALS, raw, null, expressionTemplate, null, null, split, true);
    }

    public static TemplateDirective typeAssertion(String raw, String expressionTemplate, String split) {
        return new TemplateDirective(DirectiveType.TYPE_ASSERTION, raw, null, expressionTemplate, null, null, split, false);
    }

    public static TemplateDirective ottrInstance(String raw, String templateRef) {
        return new TemplateDirective(DirectiveType.OTTR_INSTANCE, raw, templateRef, null, null, null, null, false);
    }
}
