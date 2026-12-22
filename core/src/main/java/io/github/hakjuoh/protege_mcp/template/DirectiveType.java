package io.github.hakjuoh.protege_mcp.template;

/** Types of directives recognized in template headers. */
public enum DirectiveType {
    ID,
    LABEL,
    /** ROBOT's row entity type supplied by the TYPE column. */
    ENTITY_TYPE,
    /** ROBOT's class-expression aggregation mode supplied by CLASS_TYPE. */
    CLASS_TYPE,
    SUBCLASS_OF,
    CLASS_EXPRESSION,
    EQUIVALENT_CLASSES,
    DISJOINT_CLASSES,
    ANNOTATION_ASSERTION,
    ANNOTATION_IRI,
    ANNOTATION_PAIR,
    AXIOM_ANNOTATION,
    AXIOM_ANNOTATION_IRI,
    DOMAIN,
    RANGE,
    CHARACTERISTIC,
    OBJECT_PROPERTY_ASSERTION,
    DATA_PROPERTY_ASSERTION,
    SUB_PROPERTY_OF,
    EQUIVALENT_PROPERTIES,
    DISJOINT_PROPERTIES,
    INVERSE_PROPERTY,
    INDIVIDUAL,
    SAME_INDIVIDUAL,
    DIFFERENT_INDIVIDUALS,
    TYPE_ASSERTION,
    OTTR_INSTANCE,
    IGNORE
}
