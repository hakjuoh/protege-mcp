package io.github.hakjuoh.protege_mcp.ontology_snapshot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves recognized ontology-header annotations into crate metadata. Pure and
 * dependency-clean: it reads only the {@link OntologySnapshot} and a policy fallback map.
 *
 * <p>Supports both W3C/DCMI {@code dcterms:} ({@code http://purl.org/dc/terms/}) and legacy
 * {@code dc:} ({@code http://purl.org/dc/elements/1.1/}) terms alongside {@code rdfs:label},
 * {@code rdfs:comment}, and {@code owl:versionInfo}. Precedence is ontology annotations first,
 * then policy values, then nothing — a missing source yields an absent field, never placeholder
 * text. Language handling prefers {@code en}, then {@code en-*}, then {@code x-default}, then
 * no-language, then the first declared language, deterministically.
 */
public final class CrateMetadataMapping {

    public static final String DCT_TITLE = "http://purl.org/dc/terms/title";
    public static final String DC_TITLE = "http://purl.org/dc/elements/1.1/title";
    public static final String DCT_DESCRIPTION = "http://purl.org/dc/terms/description";
    public static final String DC_DESCRIPTION = "http://purl.org/dc/elements/1.1/description";
    public static final String DCT_ABSTRACT = "http://purl.org/dc/terms/abstract";
    public static final String DCT_LICENSE = "http://purl.org/dc/terms/license";
    public static final String DC_LICENSE = "http://purl.org/dc/elements/1.1/license";
    public static final String DCT_CREATOR = "http://purl.org/dc/terms/creator";
    public static final String DC_CREATOR = "http://purl.org/dc/elements/1.1/creator";
    public static final String DCT_CONTRIBUTOR = "http://purl.org/dc/terms/contributor";
    public static final String DC_CONTRIBUTOR = "http://purl.org/dc/elements/1.1/contributor";
    public static final String DCT_PUBLISHER = "http://purl.org/dc/terms/publisher";
    public static final String DC_PUBLISHER = "http://purl.org/dc/elements/1.1/publisher";
    public static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
    public static final String RDFS_COMMENT = "http://www.w3.org/2000/01/rdf-schema#comment";
    public static final String OWL_VERSION_INFO = "http://www.w3.org/2002/07/owl#versionInfo";
    public static final String DCAT_KEYWORD = "http://www.w3.org/ns/dcat#keyword";
    public static final String SCHEMA_KEYWORDS = "http://schema.org/keywords";
    public static final String SCHEMA_KEYWORDS_HTTPS = "https://schema.org/keywords";
    public static final String DCT_SUBJECT = "http://purl.org/dc/terms/subject";
    public static final String DC_SUBJECT = "http://purl.org/dc/elements/1.1/subject";
    public static final String FOAF_HOMEPAGE = "http://xmlns.com/foaf/0.1/homepage";
    public static final String SCHEMA_URL = "http://schema.org/url";
    public static final String SCHEMA_URL_HTTPS = "https://schema.org/url";
    public static final String DOAP_HOMEPAGE = "http://usefulinc.com/ns/doap#homepage";
    public static final String DCAT_CONTACT_POINT = "http://www.w3.org/ns/dcat#contactPoint";
    public static final String SCHEMA_CONTACT_POINT = "http://schema.org/contactPoint";
    public static final String SCHEMA_CONTACT_POINT_HTTPS = "https://schema.org/contactPoint";
    public static final String FOAF_MBOX = "http://xmlns.com/foaf/0.1/mbox";
    public static final String VCARD_HAS_EMAIL = "http://www.w3.org/2006/vcard/ns#hasEmail";
    public static final String XSD_ANY_URI = "http://www.w3.org/2001/XMLSchema#anyURI";

    private CrateMetadataMapping() {
    }

    /**
     * Policy fallback keys consulted when the ontology lacks a value: {@code title},
     * {@code description}, {@code license} (string or {@code {@code @id}} map), {@code creator}
     * (string, {@code {@code @id}} map, or list of those), {@code publisher}, {@code version},
     * {@code keywords} (string or list of strings), {@code url}, and {@code contact_point}
     * (string or map).
     */
    public record PolicyFallback(Map<String, Object> values) {
        public PolicyFallback {
            values = values == null ? Map.of() : Map.copyOf(values);
        }

        public static PolicyFallback none() {
            return new PolicyFallback(Map.of());
        }

        /** Extract recognized metadata fallback keys from a policy {@code interoperability.metadata} block. */
        public static PolicyFallback fromMetadataMap(Map<?, ?> metadata) {
            if (metadata == null || metadata.isEmpty()) {
                return none();
            }
            Map<String, Object> values = new LinkedHashMap<>();
            if (metadata.get("title") instanceof String t && !t.isBlank()) {
                values.put("title", t);
            }
            if (metadata.get("description") instanceof String d && !d.isBlank()) {
                values.put("description", d);
            }
            Object license = metadata.get("license");
            if (license instanceof String || license instanceof Map<?, ?>) {
                values.put("license", license);
            }
            Object creator = metadata.get("creator");
            if (creator instanceof String || creator instanceof Map<?, ?> || creator instanceof List<?>) {
                values.put("creator", creator);
            }
            Object publisher = metadata.get("publisher");
            if (publisher instanceof String || publisher instanceof Map<?, ?> || publisher instanceof List<?>) {
                values.put("publisher", publisher);
            }
            if (metadata.get("version") instanceof String v && !v.isBlank()) {
                values.put("version", v);
            }
            Object keywords = metadata.get("keywords");
            if (keywords instanceof String || keywords instanceof List<?>) {
                values.put("keywords", keywords);
            }
            if (metadata.get("url") instanceof String u && !u.isBlank()) {
                values.put("url", u);
            }
            Object contactPoint = metadata.get("contact_point");
            if (contactPoint instanceof String || contactPoint instanceof Map<?, ?>) {
                values.put("contact_point", contactPoint);
            }
            return values.isEmpty() ? none() : new PolicyFallback(values);
        }
    }

    public record Creator(String id, String name, boolean organization) {
        public Creator {
            if ((id == null || id.isBlank()) && (name == null || name.isBlank())) {
                throw new IllegalArgumentException("a creator needs an IRI or a name");
            }
        }

        /** JSON-LD entity for the creator/contributor/publisher; {@code name} omitted when unknown. */
        public Map<String, Object> toEntity() {
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("@id", id != null && !id.isBlank() ? id : "#creator-" + indexOf(name));
            entity.put("@type", organization ? "Organization" : "Person");
            if (name != null && !name.isBlank()) {
                entity.put("name", name);
            }
            if (organization && id != null && isHttpUrl(id)) {
                entity.put("url", id);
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
            String descriptionSource,
            Object license,
            List<Creator> creators,
            List<Creator> contributors,
            List<Creator> publishers,
            String versionInfo,
            List<String> keywords,
            String url,
            Map<String, Object> contactPointEntity,
            List<Map<String, Object>> creatorEntities,
            List<Map<String, Object>> contributorEntities,
            List<Map<String, Object>> publisherEntities,
            Map<String, Object> licenseEntity) {

        public MappedMetadata(
                String title,
                String description,
                String descriptionSource,
                Object license,
                List<Creator> creators,
                List<Creator> contributors,
                List<Creator> publishers,
                String versionInfo,
                List<Map<String, Object>> creatorEntities,
                List<Map<String, Object>> contributorEntities,
                List<Map<String, Object>> publisherEntities,
                Map<String, Object> licenseEntity) {
            this(title, description, descriptionSource, license, creators, contributors, publishers,
                    versionInfo, List.of(), null, null, creatorEntities, contributorEntities,
                    publisherEntities, licenseEntity);
        }

        public MappedMetadata(
                String title,
                String description,
                Object license,
                List<Creator> creators,
                String versionInfo,
                List<Map<String, Object>> creatorEntities,
                Map<String, Object> licenseEntity) {
            this(title, description, null, license, creators, List.of(), List.of(),
                    versionInfo, List.of(), null, null, creatorEntities, List.of(), List.of(),
                    licenseEntity);
        }

        public boolean hasAny() {
            return title != null || description != null || license != null
                    || !creators.isEmpty() || !contributors.isEmpty()
                    || !publishers.isEmpty() || versionInfo != null
                    || !keywords.isEmpty() || url != null || contactPointEntity != null;
        }
    }

    public static MappedMetadata map(OntologySnapshot snapshot, PolicyFallback policy) {
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        PolicyFallback fallback = policy == null ? PolicyFallback.none() : policy;
        String title = firstLiteral(snapshot, DCT_TITLE, DC_TITLE, RDFS_LABEL)
                .or(() -> policyString(fallback, "title")).orElse(null);
        String description = null;
        String descriptionSource = null;
        var fromDctDesc = firstLiteral(snapshot, DCT_DESCRIPTION);
        if (fromDctDesc.isPresent()) {
            description = fromDctDesc.get();
            descriptionSource = "dcterms:description";
        } else {
            var fromDcDesc = firstLiteral(snapshot, DC_DESCRIPTION);
            if (fromDcDesc.isPresent()) {
                description = fromDcDesc.get();
                descriptionSource = "dc:description";
            } else {
                var fromAbstract = firstLiteral(snapshot, DCT_ABSTRACT);
                if (fromAbstract.isPresent()) {
                    description = fromAbstract.get();
                    descriptionSource = "dcterms:abstract";
                } else {
                    var fromComment = firstLiteral(snapshot, RDFS_COMMENT);
                    if (fromComment.isPresent()) {
                        description = fromComment.get();
                        descriptionSource = "rdfs:comment";
                    } else {
                        var fromPolicy = policyString(fallback, "description");
                        if (fromPolicy.isPresent()) {
                            description = fromPolicy.get();
                            descriptionSource = "interoperability.metadata.description";
                        }
                    }
                }
            }
        }
        String versionInfo = firstLiteral(snapshot, OWL_VERSION_INFO)
                .or(() -> policyString(fallback, "version")).orElse(null);
        List<String> keywords = keywords(snapshot, fallback);
        String url = homepageUrl(snapshot, fallback);
        Map<String, Object> contactPointEntity = contactPoint(snapshot, fallback);
        Object license = license(snapshot, fallback);
        List<Creator> creators = creators(snapshot, fallback);
        List<Creator> contributors = contributors(snapshot, creators);
        List<Creator> publishers = publishers(snapshot, fallback);

        List<Map<String, Object>> creatorEntities = toEntities(creators);
        List<Map<String, Object>> contributorEntities = toEntities(contributors);
        List<Map<String, Object>> publisherEntities = toEntities(publishers);

        Map<String, Object> licenseEntity = license instanceof Map<?, ?> map
                && map.get("@id") instanceof String id
                ? licenseEntity(id,
                        map.get("name") instanceof String n ? n : null,
                        map.get("description") instanceof String d ? d : null,
                        map.get("identifier") instanceof String i ? i : null)
                : null;
        return new MappedMetadata(title, description, descriptionSource, license,
                List.copyOf(creators), List.copyOf(contributors), List.copyOf(publishers),
                versionInfo, List.copyOf(keywords), url, contactPointEntity,
                List.copyOf(creatorEntities), List.copyOf(contributorEntities),
                List.copyOf(publisherEntities), licenseEntity);
    }

    private static List<Map<String, Object>> toEntities(List<Creator> agents) {
        List<Map<String, Object>> entities = new ArrayList<>();
        for (Creator agent : agents) {
            entities.add(agent.toEntity());
        }
        return entities;
    }

    private static java.util.Optional<String> policyString(PolicyFallback fallback, String key) {
        Object value = fallback.values().get(key);
        return value instanceof String text && !text.isBlank()
                ? java.util.Optional.of(text) : java.util.Optional.empty();
    }

    private static Object license(OntologySnapshot snapshot, PolicyFallback fallback) {
        for (String prop : new String[] { DCT_LICENSE, DC_LICENSE }) {
            for (OntologyAnnotation annotation : snapshot.annotations()) {
                if (!prop.equals(annotation.propertyIri())) {
                    continue;
                }
                if (annotation.isIri()) {
                    Map<String, Object> ref = new LinkedHashMap<>();
                    ref.put("@id", annotation.iriValue());
                    return ref;
                }
                if (annotation.isLiteral() && annotation.literalValue() != null
                        && !annotation.literalValue().isBlank()) {
                    String trimmed = annotation.literalValue().trim();
                    if (isAbsoluteIri(trimmed)) {
                        Map<String, Object> ref = new LinkedHashMap<>();
                        ref.put("@id", trimmed);
                        return ref;
                    }
                    return annotation.literalValue();
                }
            }
        }
        Object policyLicense = fallback.values().get("license");
        if (policyLicense instanceof String text && !text.isBlank()) {
            String trimmed = text.trim();
            if (isAbsoluteIri(trimmed)) {
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("@id", trimmed);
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
            if (map.get("description") instanceof String desc && !desc.isBlank()) {
                ref.put("description", desc);
            }
            if (map.get("identifier") instanceof String ident && !ident.isBlank()) {
                ref.put("identifier", ident);
            }
            return ref;
        }
        return null;
    }

    private static List<Creator> creators(OntologySnapshot snapshot, PolicyFallback fallback) {
        List<Creator> creators = collectAgents(snapshot, false, DCT_CREATOR, DC_CREATOR);
        if (!creators.isEmpty()) {
            return creators;
        }
        return collectPolicyAgents(fallback.values().get("creator"), false);
    }

    private static List<Creator> contributors(OntologySnapshot snapshot, List<Creator> creators) {
        Set<String> creatorKeys = new LinkedHashSet<>();
        for (Creator creator : creators) {
            creatorKeys.add(String.valueOf(creator.toEntity().get("@id")));
        }
        List<Creator> raw = collectAgents(snapshot, false, DCT_CONTRIBUTOR, DC_CONTRIBUTOR);
        List<Creator> filtered = new ArrayList<>();
        for (Creator c : raw) {
            String id = String.valueOf(c.toEntity().get("@id"));
            if (!creatorKeys.contains(id)) {
                filtered.add(c);
            }
        }
        return filtered;
    }

    private static List<Creator> publishers(OntologySnapshot snapshot, PolicyFallback fallback) {
        List<Creator> publishers = collectAgents(snapshot, true, DCT_PUBLISHER, DC_PUBLISHER);
        if (!publishers.isEmpty()) {
            return publishers;
        }
        return collectPolicyAgents(fallback.values().get("publisher"), true);
    }

    private static List<Creator> collectAgents(OntologySnapshot snapshot, boolean organization,
            String... properties) {
        List<Creator> agents = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        for (String prop : properties) {
            for (OntologyAnnotation annotation : snapshot.annotations()) {
                if (!prop.equals(annotation.propertyIri())) {
                    continue;
                }
                Creator candidate = null;
                if (annotation.isIri()) {
                    String iri = annotation.iriValue();
                    candidate = new Creator(iri, snapshot.agentLabels().get(iri), organization);
                } else if (annotation.isLiteral() && annotation.literalValue() != null
                        && !annotation.literalValue().isBlank()) {
                    String trimmed = annotation.literalValue().trim();
                    if (isAbsoluteIri(trimmed)) {
                        candidate = new Creator(trimmed, snapshot.agentLabels().get(trimmed),
                                organization);
                    } else {
                        candidate = new Creator(null, trimmed, organization);
                    }
                }
                if (candidate != null) {
                    String entityId = String.valueOf(candidate.toEntity().get("@id"));
                    if (seenIds.add(entityId)) {
                        agents.add(candidate);
                    }
                }
            }
        }
        return agents;
    }

    private static List<Creator> collectPolicyAgents(Object policyValue, boolean defaultOrg) {
        List<Creator> agents = new ArrayList<>();
        if (policyValue instanceof String text && !text.isBlank()) {
            String trimmed = text.trim();
            agents.add(isAbsoluteIri(trimmed)
                    ? new Creator(trimmed, null, defaultOrg)
                    : new Creator(null, trimmed, defaultOrg));
        } else if (policyValue instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String text && !text.isBlank()) {
                    String trimmed = text.trim();
                    agents.add(isAbsoluteIri(trimmed)
                            ? new Creator(trimmed, null, defaultOrg)
                            : new Creator(null, trimmed, defaultOrg));
                } else if (item instanceof Map<?, ?> map
                        && map.get("@id") instanceof String id && !id.isBlank()) {
                    agents.add(new Creator(id, map.get("name") instanceof String n ? n : null,
                            defaultOrg || "Organization".equals(map.get("@type"))));
                }
            }
        } else if (policyValue instanceof Map<?, ?> map
                && map.get("@id") instanceof String id && !id.isBlank()) {
            agents.add(new Creator(id, map.get("name") instanceof String n ? n : null,
                    defaultOrg || "Organization".equals(map.get("@type"))));
        }
        return agents;
    }

    private static List<String> keywords(OntologySnapshot snapshot, PolicyFallback fallback) {
        Set<String> collected = new LinkedHashSet<>();
        for (String prop : new String[] {
                DCAT_KEYWORD, SCHEMA_KEYWORDS, SCHEMA_KEYWORDS_HTTPS, DCT_SUBJECT, DC_SUBJECT }) {
            for (OntologyAnnotation annotation : snapshot.annotations()) {
                if (prop.equals(annotation.propertyIri()) && annotation.isLiteral()
                        && annotation.literalValue() != null) {
                    String trimmed = annotation.literalValue().trim();
                    if (!trimmed.isEmpty()) {
                        collected.add(trimmed);
                    }
                }
            }
        }
        if (!collected.isEmpty()) {
            return List.copyOf(collected);
        }
        Object policyKeywords = fallback.values().get("keywords");
        if (policyKeywords instanceof String text && !text.isBlank()) {
            collected.add(text.trim());
        } else if (policyKeywords instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String text && !text.isBlank()) {
                    collected.add(text.trim());
                }
            }
        }
        return List.copyOf(collected);
    }

    private static String homepageUrl(OntologySnapshot snapshot, PolicyFallback fallback) {
        for (String prop : new String[] {
                FOAF_HOMEPAGE, SCHEMA_URL, SCHEMA_URL_HTTPS, DOAP_HOMEPAGE }) {
            for (OntologyAnnotation annotation : snapshot.annotations()) {
                if (!prop.equals(annotation.propertyIri())) {
                    continue;
                }
                if (annotation.isIri() && isHttpUrl(annotation.iriValue())) {
                    return annotation.iriValue();
                }
                if (annotation.isLiteral() && annotation.literalValue() != null) {
                    String trimmed = annotation.literalValue().trim();
                    if (isHttpUrl(trimmed)) {
                        return trimmed;
                    }
                }
            }
        }
        String fromPolicy = policyString(fallback, "url").orElse(null);
        return fromPolicy != null && isHttpUrl(fromPolicy.trim()) ? fromPolicy.trim() : null;
    }

    private static Map<String, Object> contactPoint(OntologySnapshot snapshot,
            PolicyFallback fallback) {
        for (String prop : new String[] {
                DCAT_CONTACT_POINT, SCHEMA_CONTACT_POINT, SCHEMA_CONTACT_POINT_HTTPS,
                FOAF_MBOX, VCARD_HAS_EMAIL }) {
            for (OntologyAnnotation annotation : snapshot.annotations()) {
                if (!prop.equals(annotation.propertyIri())) {
                    continue;
                }
                if (annotation.isIri() && annotation.iriValue() != null) {
                    String iri = annotation.iriValue().trim();
                    return contactPointFromString(iri, snapshot.agentLabels().get(iri));
                }
                if (annotation.isLiteral() && annotation.literalValue() != null
                        && !annotation.literalValue().isBlank()) {
                    return contactPointFromString(annotation.literalValue().trim(), null);
                }
            }
        }
        Object policyContact = fallback.values().get("contact_point");
        if (policyContact instanceof String text && !text.isBlank()) {
            return contactPointFromString(text.trim(), null);
        }
        if (policyContact instanceof Map<?, ?> map) {
            return contactPointFromMap(map);
        }
        return null;
    }

    private static Map<String, Object> contactPointFromString(String raw, String resolvedLabel) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Map<String, Object> entity = new LinkedHashMap<>();
        if (raw.regionMatches(true, 0, "mailto:", 0, 7)) {
            String email = raw.substring(7).trim();
            if (email.isEmpty()) {
                return null;
            }
            entity.put("@id", "mailto:" + email);
            entity.put("@type", "ContactPoint");
            entity.put("name", resolvedLabel != null && !resolvedLabel.isBlank()
                    ? resolvedLabel : email);
            entity.put("contactType", "maintainer");
            entity.put("email", email);
            return entity;
        }
        if (looksLikeEmail(raw)) {
            entity.put("@id", "mailto:" + raw);
            entity.put("@type", "ContactPoint");
            entity.put("name", resolvedLabel != null && !resolvedLabel.isBlank()
                    ? resolvedLabel : raw);
            entity.put("contactType", "maintainer");
            entity.put("email", raw);
            return entity;
        }
        if (isHttpUrl(raw)) {
            entity.put("@id", raw);
            entity.put("@type", "ContactPoint");
            entity.put("name", resolvedLabel != null && !resolvedLabel.isBlank()
                    ? resolvedLabel : raw);
            entity.put("contactType", "maintainer");
            entity.put("url", raw);
            return entity;
        }
        entity.put("@id", "#contact-point");
        entity.put("@type", "ContactPoint");
        entity.put("name", raw);
        entity.put("contactType", "maintainer");
        return entity;
    }

    private static Map<String, Object> contactPointFromMap(Map<?, ?> map) {
        String id = map.get("@id") instanceof String s && !s.isBlank() ? s.trim() : null;
        String email = map.get("email") instanceof String s && !s.isBlank() ? s.trim() : null;
        String url = map.get("url") instanceof String s && !s.isBlank() ? s.trim() : null;
        String name = map.get("name") instanceof String s && !s.isBlank() ? s.trim() : null;
        String contactType = map.get("contactType") instanceof String s && !s.isBlank()
                ? s.trim() : "maintainer";
        if (id == null) {
            if (email != null) {
                id = email.regionMatches(true, 0, "mailto:", 0, 7) ? email : "mailto:" + email;
            } else if (url != null && isHttpUrl(url)) {
                id = url;
            } else if (name != null) {
                id = "#contact-point";
            } else {
                return null;
            }
        }
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", id);
        entity.put("@type", "ContactPoint");
        entity.put("name", name != null ? name : (email != null ? email : (url != null ? url : id)));
        entity.put("contactType", contactType);
        if (email != null) {
            entity.put("email", email.regionMatches(true, 0, "mailto:", 0, 7)
                    ? email.substring(7).trim() : email);
        }
        if (url != null && isHttpUrl(url)) {
            entity.put("url", url);
        }
        return entity;
    }

    private static boolean looksLikeEmail(String value) {
        int at = value.indexOf('@');
        return at > 0 && at < value.length() - 2 && !value.contains(" ") && value.indexOf('.', at) > at + 1;
    }

    private static boolean isHttpUrl(String value) {
        return value != null && (value.startsWith("http://") || value.startsWith("https://"))
                && !value.contains(" ");
    }

    private static boolean isAbsoluteIri(String value) {
        return value.matches("^[A-Za-z][A-Za-z0-9+.-]*:\\S+$");
    }

    private static Map<String, Object> licenseEntity(String id, String explicitName,
            String explicitDescription, String explicitIdentifier) {
        Optional<KnownLicenseCatalog.LicenseInfo> known = KnownLicenseCatalog.lookup(id);
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", id);
        entity.put("@type", "CreativeWork");
        String resolvedName = explicitName != null && !explicitName.isBlank()
                ? explicitName
                : known.map(KnownLicenseCatalog.LicenseInfo::name).orElse(id);
        entity.put("name", resolvedName);
        String resolvedIdentifier = explicitIdentifier != null && !explicitIdentifier.isBlank()
                ? explicitIdentifier
                : known.map(KnownLicenseCatalog.LicenseInfo::spdxId).orElse(null);
        if (resolvedIdentifier != null) {
            entity.put("identifier", resolvedIdentifier);
        }
        String resolvedDescription = explicitDescription != null && !explicitDescription.isBlank()
                ? explicitDescription
                : known.map(KnownLicenseCatalog.LicenseInfo::description).orElse(null);
        if (resolvedDescription != null) {
            entity.put("description", resolvedDescription);
        }
        return entity;
    }

    /**
     * First non-blank literal among the given properties in language preference order
     * (en, then en-*, then x-default, then no-language, then first declared language).
     */
    public static java.util.Optional<String> firstLiteral(OntologySnapshot snapshot,
            String... properties) {
        for (String property : properties) {
            List<OntologyAnnotation> candidates = new ArrayList<>();
            for (OntologyAnnotation annotation : snapshot.annotations()) {
                if (property.equals(annotation.propertyIri()) && annotation.isLiteral()
                        && annotation.literalValue() != null
                        && !annotation.literalValue().isBlank()) {
                    candidates.add(annotation);
                }
            }
            for (OntologyAnnotation candidate : candidates) {
                if ("en".equalsIgnoreCase(candidate.language())) {
                    return java.util.Optional.of(candidate.literalValue());
                }
            }
            for (OntologyAnnotation candidate : candidates) {
                String lang = candidate.language();
                if (lang != null && lang.length() > 3
                        && lang.regionMatches(true, 0, "en-", 0, 3)) {
                    return java.util.Optional.of(candidate.literalValue());
                }
            }
            for (OntologyAnnotation candidate : candidates) {
                if ("x-default".equalsIgnoreCase(candidate.language())) {
                    return java.util.Optional.of(candidate.literalValue());
                }
            }
            for (OntologyAnnotation candidate : candidates) {
                if (candidate.language() == null) {
                    return java.util.Optional.of(candidate.literalValue());
                }
            }
            if (!candidates.isEmpty()) {
                return java.util.Optional.of(candidates.get(0).literalValue());
            }
        }
        return java.util.Optional.empty();
    }
}
