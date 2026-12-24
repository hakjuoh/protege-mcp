package io.github.hakjuoh.protege_mcp.ontology_snapshot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves recognized ontology-header annotations into crate metadata. Pure and
 * dependency-clean: it reads only the {@link OntologySnapshot} and a policy fallback map.
 *
 * <p>Precedence is ontology annotations first, then policy values, then nothing — a missing
 * source yields an absent field, never placeholder text. Language handling prefers
 * {@code en}, then {@code x-default}, then the first declared language, deterministically.
 * Creators become contextual {@code Person}/{@code Organization} entities when an IRI or a
 * non-blank name is available; a license becomes a contextual {@code CreativeWork} entity
 * only when it is an IRI, otherwise a plain string. Nothing is invented.
 */
public final class CrateMetadataMapping {

    public static final String DCT_TITLE = "http://purl.org/dc/terms/title";
    public static final String DCT_DESCRIPTION = "http://purl.org/dc/terms/description";
    public static final String DCT_LICENSE = "http://purl.org/dc/terms/license";
    public static final String DCT_CREATOR = "http://purl.org/dc/terms/creator";
    public static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
    public static final String RDFS_COMMENT = "http://www.w3.org/2000/01/rdf-schema#comment";
    public static final String OWL_VERSION_INFO = "http://www.w3.org/2002/07/owl#versionInfo";

    private CrateMetadataMapping() {
    }

    /**
     * Policy fallback keys consulted when the ontology lacks a value: {@code title},
     * {@code description}, {@code license} (string or {@code {@code @id}} map), {@code creator}
     * (string, {@code {@code @id}} map, or list of those). Policy values are used only when
     * the corresponding ontology annotation is absent.
     */
    public record PolicyFallback(Map<String, Object> values) {
        public PolicyFallback {
            values = values == null ? Map.of() : Map.copyOf(values);
        }

        public static PolicyFallback none() {
            return new PolicyFallback(Map.of());
        }
    }

    public record Creator(String id, String name, boolean organization) {
        public Creator {
            if ((id == null || id.isBlank()) && (name == null || name.isBlank())) {
                throw new IllegalArgumentException("a creator needs an IRI or a name");
            }
        }

        /** JSON-LD entity for the creator; {@code name} omitted when unknown. */
        public Map<String, Object> toEntity() {
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("@id", id != null && !id.isBlank() ? id : "#creator-" + indexOf(name));
            entity.put("@type", organization ? "Organization" : "Person");
            if (name != null && !name.isBlank()) {
                entity.put("name", name);
            }
            return entity;
        }

        private static String indexOf(String name) {
            int hash = 0;
            for (int i = 0; i < name.length(); i++) {
                hash = 31 * hash + name.charAt(i);
            }
            return Integer.toUnsignedString(hash);
        }
    }

    /** Mapped metadata; {@code null} fields are absent in the crate. */
    public record MappedMetadata(
            String title,
            String description,
            Object license,
            List<Creator> creators,
            String versionInfo,
            List<Map<String, Object>> creatorEntities,
            Map<String, Object> licenseEntity) {

        public boolean hasAny() {
            return title != null || description != null || license != null
                    || !creators.isEmpty() || versionInfo != null;
        }
    }

    public static MappedMetadata map(OntologySnapshot snapshot, PolicyFallback policy) {
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        PolicyFallback fallback = policy == null ? PolicyFallback.none() : policy;
        String title = firstLiteral(snapshot, DCT_TITLE, RDFS_LABEL)
                .or(() -> policyString(fallback, "title")).orElse(null);
        String description = firstLiteral(snapshot, DCT_DESCRIPTION, RDFS_COMMENT)
                .or(() -> policyString(fallback, "description")).orElse(null);
        String versionInfo = firstLiteral(snapshot, OWL_VERSION_INFO).orElse(null);
        Object license = license(snapshot, fallback);
        List<Creator> creators = creators(snapshot, fallback);
        List<Map<String, Object>> creatorEntities = new ArrayList<>();
        for (Creator creator : creators) {
            creatorEntities.add(creator.toEntity());
        }
        Map<String, Object> licenseEntity = license instanceof Map<?, ?> map
                && map.get("@id") instanceof String id
                ? licenseEntity(id, map.get("name") instanceof String n ? n : null) : null;
        return new MappedMetadata(title, description, license, List.copyOf(creators),
                versionInfo, List.copyOf(creatorEntities), licenseEntity);
    }

    private static java.util.Optional<String> policyString(PolicyFallback fallback, String key) {
        Object value = fallback.values().get(key);
        return value instanceof String text && !text.isBlank()
                ? java.util.Optional.of(text) : java.util.Optional.empty();
    }

    private static Object license(OntologySnapshot snapshot, PolicyFallback fallback) {
        for (OntologyAnnotation annotation : snapshot.annotations()) {
            if (!DCT_LICENSE.equals(annotation.propertyIri())) {
                continue;
            }
            if (annotation.isIri()) {
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("@id", annotation.iriValue());
                return ref;
            }
            if (annotation.isLiteral() && annotation.literalValue() != null
                    && !annotation.literalValue().isBlank()) {
                return annotation.literalValue();
            }
        }
        Object policyLicense = fallback.values().get("license");
        if (policyLicense instanceof String text && !text.isBlank()) {
            if (isAbsoluteIri(text)) {
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("@id", text);
                return ref;
            }
            return text;
        }
        if (policyLicense instanceof Map<?, ?> map && map.get("@id") instanceof String id
                && !id.isBlank()) {
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("@id", id);
            if (map.get("name") instanceof String name && !name.isBlank()) {
                ref.put("name", name);
            }
            return ref;
        }
        return null;
    }

    private static List<Creator> creators(OntologySnapshot snapshot, PolicyFallback fallback) {
        List<Creator> creators = new ArrayList<>();
        for (OntologyAnnotation annotation : snapshot.annotations()) {
            if (!DCT_CREATOR.equals(annotation.propertyIri())) {
                continue;
            }
            if (annotation.isIri()) {
                creators.add(new Creator(annotation.iriValue(), null, false));
            } else if (annotation.isLiteral() && annotation.literalValue() != null
                    && !annotation.literalValue().isBlank()) {
                creators.add(new Creator(null, annotation.literalValue(), false));
            }
        }
        if (!creators.isEmpty()) {
            return creators;
        }
        Object policyCreator = fallback.values().get("creator");
        if (policyCreator instanceof String text && !text.isBlank()) {
            creators.add(new Creator(null, text, false));
        } else if (policyCreator instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String text && !text.isBlank()) {
                    creators.add(new Creator(null, text, false));
                } else if (item instanceof Map<?, ?> map
                        && map.get("@id") instanceof String id && !id.isBlank()) {
                    creators.add(new Creator(id, map.get("name") instanceof String n ? n : null,
                            "Organization".equals(map.get("@type"))));
                }
            }
        } else if (policyCreator instanceof Map<?, ?> map
                && map.get("@id") instanceof String id && !id.isBlank()) {
            creators.add(new Creator(id, map.get("name") instanceof String n ? n : null,
                    "Organization".equals(map.get("@type"))));
        }
        return creators;
    }

    private static boolean isAbsoluteIri(String value) {
        return value.matches("^[A-Za-z][A-Za-z0-9+.-]*:\\S+$");
    }

    private static Map<String, Object> licenseEntity(String id, String name) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", id);
        entity.put("@type", "CreativeWork");
        if (name != null && !name.isBlank()) {
            entity.put("name", name);
        }
        return entity;
    }

    /**
     * First non-blank literal among the given properties in language preference order
     * (en, then x-default, then no-language, then first declared language). Duplicate values
     * collapse by taking the first in snapshot order. Property priority is outer: a
     * higher-priority property wins over any language preference for a lower-priority
     * property (e.g. dcterms:title over rdfs:label).
     */
    public static java.util.Optional<String> firstLiteral(OntologySnapshot snapshot,
            String... properties) {
        // Property priority is outer: a higher-priority property wins over any language
        // preference for a lower-priority property (e.g. dcterms:title over rdfs:label).
        for (String property : properties) {
            List<OntologyAnnotation> candidates = new ArrayList<>();
            for (OntologyAnnotation annotation : snapshot.annotations()) {
                if (property.equals(annotation.propertyIri()) && annotation.isLiteral()
                        && annotation.literalValue() != null
                        && !annotation.literalValue().isBlank()) {
                    candidates.add(annotation);
                }
            }
            for (String language : new String[] { "en", "x-default", null }) {
                for (OntologyAnnotation candidate : candidates) {
                    if (language == null ? candidate.language() == null
                            : language.equalsIgnoreCase(candidate.language() == null ? "" : candidate.language())) {
                        return java.util.Optional.of(candidate.literalValue());
                    }
                }
            }
            if (!candidates.isEmpty()) {
                return java.util.Optional.of(candidates.get(0).literalValue());
            }
        }
        return java.util.Optional.empty();
    }
}
