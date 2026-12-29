package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Single source of truth for structured {@code axiom_type} names shared by {@code Axioms},
 * {@code HeadlessAxiomBuilder}, and tool schema contracts.
 */
public enum StructuredAxiomType {
    SUBCLASS_OF("subclass_of"),
    EQUIVALENT_CLASSES("equivalent_classes"),
    DISJOINT_CLASSES("disjoint_classes"),
    DISJOINT_UNION("disjoint_union"),
    CLASS_ASSERTION("class_assertion"),
    OBJECT_PROPERTY_ASSERTION("object_property_assertion"),
    DATA_PROPERTY_ASSERTION("data_property_assertion"),
    NEGATIVE_OBJECT_PROPERTY_ASSERTION("negative_object_property_assertion"),
    NEGATIVE_DATA_PROPERTY_ASSERTION("negative_data_property_assertion"),
    SAME_INDIVIDUAL("same_individual"),
    DIFFERENT_INDIVIDUALS("different_individuals"),
    SUB_OBJECT_PROPERTY_OF("sub_object_property_of"),
    SUB_DATA_PROPERTY_OF("sub_data_property_of"),
    SUB_PROPERTY_CHAIN_OF("sub_property_chain_of"),
    EQUIVALENT_OBJECT_PROPERTIES("equivalent_object_properties"),
    EQUIVALENT_DATA_PROPERTIES("equivalent_data_properties"),
    DISJOINT_OBJECT_PROPERTIES("disjoint_object_properties"),
    DISJOINT_DATA_PROPERTIES("disjoint_data_properties"),
    INVERSE_OBJECT_PROPERTIES("inverse_object_properties"),
    TRANSITIVE_OBJECT_PROPERTY("transitive_object_property"),
    FUNCTIONAL_OBJECT_PROPERTY("functional_object_property"),
    INVERSE_FUNCTIONAL_OBJECT_PROPERTY("inverse_functional_object_property"),
    SYMMETRIC_OBJECT_PROPERTY("symmetric_object_property"),
    ASYMMETRIC_OBJECT_PROPERTY("asymmetric_object_property"),
    REFLEXIVE_OBJECT_PROPERTY("reflexive_object_property"),
    IRREFLEXIVE_OBJECT_PROPERTY("irreflexive_object_property"),
    FUNCTIONAL_DATA_PROPERTY("functional_data_property"),
    HAS_KEY("has_key"),
    OBJECT_PROPERTY_DOMAIN("object_property_domain"),
    OBJECT_PROPERTY_RANGE("object_property_range"),
    DATA_PROPERTY_DOMAIN("data_property_domain"),
    DATA_PROPERTY_RANGE("data_property_range"),
    ANNOTATION_ASSERTION("annotation_assertion"),
    SUB_ANNOTATION_PROPERTY_OF("sub_annotation_property_of"),
    ANNOTATION_PROPERTY_DOMAIN("annotation_property_domain"),
    ANNOTATION_PROPERTY_RANGE("annotation_property_range"),
    DECLARATION("declaration"),
    DATATYPE_DEFINITION("datatype_definition"),
    SWRL_RULE("swrl_rule");

    private static final Map<String, StructuredAxiomType> BY_WIRE_NAME;
    private static final String SUPPORTED_CSV;

    static {
        Map<String, StructuredAxiomType> byName = new LinkedHashMap<>();
        for (StructuredAxiomType value : values()) {
            byName.put(value.wireName, value);
        }
        BY_WIRE_NAME = Collections.unmodifiableMap(byName);
        SUPPORTED_CSV = Stream.of(values())
                .map(StructuredAxiomType::wireName)
                .collect(Collectors.joining(", "));
    }

    private final String wireName;

    StructuredAxiomType(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    /** Parse {@code raw} case-insensitively, returning {@code null} when unknown. */
    public static StructuredAxiomType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return BY_WIRE_NAME.get(raw.trim().toLowerCase(Locale.ROOT));
    }

    /** Comma-separated canonical list matching the public {@code axiom_type} contract. */
    public static String supportedCsv() {
        return SUPPORTED_CSV;
    }
}
