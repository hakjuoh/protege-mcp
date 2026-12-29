package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.Locale;

/** Canonical SWRL atom kinds supported by structured rule authoring and text parsing. */
public enum SwrlAtomType {
    CLASS("class"),
    OBJECT_PROPERTY("object_property"),
    DATA_PROPERTY("data_property"),
    DATA_RANGE("data_range"),
    SAME_AS("same_as"),
    DIFFERENT_FROM("different_from"),
    BUILTIN("builtin");

    private final String wireName;

    SwrlAtomType(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    /** Parse an atom type string, returning {@code null} when unrecognized. */
    public static SwrlAtomType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT).replace('-', '_')) {
            case "class" -> CLASS;
            case "object_property" -> OBJECT_PROPERTY;
            case "data_property" -> DATA_PROPERTY;
            case "data_range", "datarange" -> DATA_RANGE;
            case "same_as", "same_individual" -> SAME_AS;
            case "different_from", "different_individuals" -> DIFFERENT_FROM;
            case "builtin", "built_in" -> BUILTIN;
            default -> null;
        };
    }
}
