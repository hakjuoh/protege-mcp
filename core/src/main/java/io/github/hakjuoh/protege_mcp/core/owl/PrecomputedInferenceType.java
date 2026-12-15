package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.semanticweb.owlapi.reasoner.InferenceType;

/**
 * Type-safe single source of truth mapping wire-level inference names to OWLAPI
 * {@link InferenceType}s (matching Protégé's Reasoner precompute configuration).
 */
public enum PrecomputedInferenceType {

    CLASS_HIERARCHY("class_hierarchy", InferenceType.CLASS_HIERARCHY),
    OBJECT_PROPERTY_HIERARCHY("object_property_hierarchy", InferenceType.OBJECT_PROPERTY_HIERARCHY),
    DATA_PROPERTY_HIERARCHY("data_property_hierarchy", InferenceType.DATA_PROPERTY_HIERARCHY),
    CLASS_ASSERTIONS("class_assertions", InferenceType.CLASS_ASSERTIONS),
    OBJECT_PROPERTY_ASSERTIONS("object_property_assertions", InferenceType.OBJECT_PROPERTY_ASSERTIONS),
    DATA_PROPERTY_ASSERTIONS("data_property_assertions", InferenceType.DATA_PROPERTY_ASSERTIONS),
    SAME_INDIVIDUAL("same_individual", InferenceType.SAME_INDIVIDUAL),
    DIFFERENT_INDIVIDUALS("different_individuals", InferenceType.DIFFERENT_INDIVIDUALS),
    DISJOINT_CLASSES("disjoint_classes", InferenceType.DISJOINT_CLASSES);

    private final String wireName;
    private final InferenceType inferenceType;

    PrecomputedInferenceType(String wireName, InferenceType inferenceType) {
        this.wireName = wireName;
        this.inferenceType = inferenceType;
    }

    public String wireName() {
        return wireName;
    }

    public InferenceType inferenceType() {
        return inferenceType;
    }

    public static List<String> wireNames() {
        return Arrays.stream(values()).map(PrecomputedInferenceType::wireName).toList();
    }

    public static PrecomputedInferenceType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(
                    "inference_types entries must not be blank; supported: "
                            + String.join(", ", wireNames()) + ".");
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        for (PrecomputedInferenceType value : values()) {
            if (value.wireName.equals(norm)) {
                return value;
            }
        }
        throw new IllegalArgumentException(
                "Unknown inference_type '" + raw + "'. Supported: "
                        + String.join(", ", wireNames()) + ".");
    }

    public static EnumSet<InferenceType> parseSet(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IllegalArgumentException(
                    "inference_types must be a non-empty array of: "
                            + String.join(", ", wireNames()) + ".");
        }
        EnumSet<InferenceType> result = EnumSet.noneOf(InferenceType.class);
        for (String item : raw) {
            result.add(parse(item).inferenceType());
        }
        return result;
    }

    public static List<String> toWireNames(Set<InferenceType> types) {
        if (types == null || types.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (PrecomputedInferenceType value : values()) {
            if (types.contains(value.inferenceType)) {
                out.add(value.wireName);
            }
        }
        return List.copyOf(out);
    }
}
