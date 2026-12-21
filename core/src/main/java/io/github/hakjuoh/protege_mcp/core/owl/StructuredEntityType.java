package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.semanticweb.owlapi.model.EntityType;

/**
 * Single source of truth for OWL entity type names and search-filter aliases across live and
 * headless tools.
 */
public enum StructuredEntityType {
    CLASS("class", EntityType.CLASS, "class", "classes"),
    OBJECT_PROPERTY("object_property", EntityType.OBJECT_PROPERTY,
            "object_property", "object_properties", "objectproperty", "objectproperties"),
    DATA_PROPERTY("data_property", EntityType.DATA_PROPERTY,
            "data_property", "data_properties", "dataproperty", "dataproperties"),
    ANNOTATION_PROPERTY("annotation_property", EntityType.ANNOTATION_PROPERTY,
            "annotation_property", "annotation_properties", "annotationproperty", "annotationproperties"),
    INDIVIDUAL("individual", EntityType.NAMED_INDIVIDUAL,
            "individual", "individuals", "named_individual", "named_individuals"),
    DATATYPE("datatype", EntityType.DATATYPE, "datatype", "datatypes");

    private static final Map<String, StructuredEntityType> STRICT_NAMES;
    private static final Map<String, StructuredEntityType> FILTER_NAMES;

    static {
        Map<String, StructuredEntityType> strict = new LinkedHashMap<>();
        Map<String, StructuredEntityType> filter = new LinkedHashMap<>();
        for (StructuredEntityType value : values()) {
            strict.put(value.wireName, value);
            for (String alias : value.filterAliases) {
                filter.put(alias, value);
            }
        }
        STRICT_NAMES = Collections.unmodifiableMap(strict);
        FILTER_NAMES = Collections.unmodifiableMap(filter);
    }

    private final String wireName;
    private final EntityType<?> owlEntityType;
    private final String[] filterAliases;

    StructuredEntityType(String wireName, EntityType<?> owlEntityType, String... filterAliases) {
        this.wireName = wireName;
        this.owlEntityType = owlEntityType;
        this.filterAliases = filterAliases;
    }

    public String wireName() {
        return wireName;
    }

    public EntityType<?> owlEntityType() {
        return owlEntityType;
    }

    /** Parse a canonical {@code entity_type} (case-insensitive), returning {@code null} if invalid. */
    public static StructuredEntityType parseStrict(String raw) {
        return parseStrict(raw, false);
    }

    /** Parse a canonical {@code entity_type}, optionally accepting {@code named_individual}. */
    public static StructuredEntityType parseStrict(String raw, boolean allowNamedIndividual) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (allowNamedIndividual && "named_individual".equals(norm)) {
            return INDIVIDUAL;
        }
        return STRICT_NAMES.get(norm);
    }

    /** Parse a search/listing filter (accepting plurals and un-underscored names); {@code null} means all. */
    public static StructuredEntityType parseFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return FILTER_NAMES.get(raw.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Parse a search/listing filter strictly: blank or {@code "all"} returns {@code null} (every
     * entity type), known canonical/plural/un-underscored names return the matching type, and any
     * other value throws {@link IllegalArgumentException}.
     */
    public static StructuredEntityType parseFilterStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if ("all".equals(norm)) {
            return null;
        }
        StructuredEntityType parsed = FILTER_NAMES.get(norm);
        if (parsed == null) {
            throw new IllegalArgumentException(
                    "Unknown type filter '" + raw + "'. Accepted values: all, class, object_property, "
                            + "data_property, annotation_property, individual, datatype (and their plural forms).");
        }
        return parsed;
    }
}
