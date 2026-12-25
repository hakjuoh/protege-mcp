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
    public static final String DCT_BIBLIOGRAPHIC_CITATION =
            "http://purl.org/dc/terms/bibliographicCitation";
    public static final String SCHEMA_CITATION = "http://schema.org/citation";
    public static final String SCHEMA_CITATION_HTTPS = "https://schema.org/citation";
    public static final String SCHEMA_FUNDER = "http://schema.org/funder";
    public static final String SCHEMA_FUNDER_HTTPS = "https://schema.org/funder";
    public static final String FOAF_FUNDED_BY = "http://xmlns.com/foaf/0.1/fundedBy";
    public static final String SCHEMA_MAINTAINER = "http://schema.org/maintainer";
    public static final String SCHEMA_MAINTAINER_HTTPS = "https://schema.org/maintainer";
    public static final String PROV_WAS_DERIVED_FROM = "http://www.w3.org/ns/prov#wasDerivedFrom";
    public static final String SCHEMA_IS_BASED_ON = "http://schema.org/isBasedOn";
    public static final String SCHEMA_IS_BASED_ON_HTTPS = "https://schema.org/isBasedOn";
    public static final String OWL_SAME_AS = "http://www.w3.org/2002/07/owl#sameAs";
    public static final String SCHEMA_SAME_AS = "http://schema.org/sameAs";
    public static final String SCHEMA_SAME_AS_HTTPS = "https://schema.org/sameAs";
    public static final String XSD_ANY_URI = "http://www.w3.org/2001/XMLSchema#anyURI";

    private CrateMetadataMapping() {
    }

    /**
     * Policy fallback keys consulted when the ontology lacks a value: {@code title},
     * {@code description}, {@code license}, {@code creator}, {@code publisher}, {@code maintainer},
     * {@code version}, {@code keywords}, {@code url}, {@code contact_point}, {@code doi},
     * {@code citation}, {@code funder}, {@code is_based_on}, and {@code same_as}.
     */
    public record PolicyFallback(Map<String, Object> values) {
        public PolicyFallback {
            values = values == null ? Map.of() : Map.copyOf(values);
        }

        public static PolicyFallback none() {
            return new PolicyFallback(Map.of());
        }

        /** Layer {@code overlay} keys on top of {@code base} without mutating either map. */
        public static PolicyFallback merge(PolicyFallback base, PolicyFallback overlay) {
            if (overlay == null || overlay.values().isEmpty()) {
                return base == null ? none() : base;
            }
            if (base == null || base.values().isEmpty()) {
                return overlay;
            }
            Map<String, Object> merged = new LinkedHashMap<>(base.values());
            merged.putAll(overlay.values());
            return new PolicyFallback(merged);
        }

        /** Extract recognized metadata fallback keys from a policy {@code interoperability.metadata} block. */
        public static PolicyFallback fromMetadataMap(Map<?, ?> metadata) {
            if (metadata == null || metadata.isEmpty()) {
                return none();
            }
            Map<String, Object> values = new LinkedHashMap<>();
            for (String stringKey : List.of("title", "description", "version", "url", "doi")) {
                if (metadata.get(stringKey) instanceof String s && !s.isBlank()) {
                    values.put(stringKey, s);
                }
            }
            Object license = metadata.get("license");
            if (license instanceof String || license instanceof Map<?, ?>) {
                values.put("license", license);
            }
            for (String multiKey : List.of("creator", "publisher", "maintainer", "citation", "funder")) {
                Object value = metadata.get(multiKey);
                if (value instanceof String || value instanceof Map<?, ?> || value instanceof List<?>) {
                    values.put(multiKey, value);
                }
            }
            for (String listKey : List.of("keywords", "is_based_on", "same_as")) {
                Object value = metadata.get(listKey);
                if (value instanceof String || value instanceof List<?>) {
                    values.put(listKey, value);
                }
            }
            Object contactPoint = metadata.get("contact_point");
            if (contactPoint instanceof String || contactPoint instanceof Map<?, ?>) {
                values.put("contact_point", contactPoint);
            }
            return values.isEmpty() ? none() : new PolicyFallback(values);
        }
    }

    public record Creator(String id, String name, boolean organization, Creator affiliation) {
        public Creator(String id, String name, boolean organization) {
            this(id, name, organization, null);
        }

        public Creator {
            if ((id == null || id.isBlank()) && (name == null || name.isBlank())) {
                throw new IllegalArgumentException("a creator needs an IRI or a name");
            }
        }

        /** JSON-LD entity for the creator/contributor/publisher/maintainer; {@code name} omitted when unknown. */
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
            if (!organization && affiliation != null) {
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("@id", String.valueOf(affiliation.toEntity().get("@id")));
                entity.put("affiliation", ref);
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
            List<Creator> maintainers,
            String versionInfo,
            List<String> keywords,
            String url,
            Map<String, Object> contactPointEntity,
            Map<String, Object> doiEntity,
            List<Object> citationValues,
            List<Map<String, Object>> citationEntities,
            List<Map<String, Object>> funderEntities,
            List<Map<String, Object>> grantEntities,
            List<Map<String, Object>> affiliationEntities,
            List<String> isBasedOn,
            List<String> sameAs,
            List<Map<String, Object>> creatorEntities,
            List<Map<String, Object>> contributorEntities,
            List<Map<String, Object>> publisherEntities,
            List<Map<String, Object>> maintainerEntities,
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
                List<String> keywords,
                String url,
                Map<String, Object> contactPointEntity,
                List<Map<String, Object>> creatorEntities,
                List<Map<String, Object>> contributorEntities,
                List<Map<String, Object>> publisherEntities,
                Map<String, Object> licenseEntity) {
            this(title, description, descriptionSource, license, creators, contributors, publishers,
                    List.of(), versionInfo, keywords, url, contactPointEntity, null, List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                    creatorEntities, contributorEntities, publisherEntities, List.of(),
                    licenseEntity);
        }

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
                    List.of(), versionInfo, List.of(), null, null, null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), creatorEntities,
                    contributorEntities, publisherEntities, List.of(), licenseEntity);
        }

        public MappedMetadata(
                String title,
                String description,
                Object license,
                List<Creator> creators,
                String versionInfo,
                List<Map<String, Object>> creatorEntities,
                Map<String, Object> licenseEntity) {
            this(title, description, null, license, creators, List.of(), List.of(), List.of(),
                    versionInfo, List.of(), null, null, null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), creatorEntities, List.of(),
                    List.of(), List.of(), licenseEntity);
        }

        public boolean hasAny() {
            return title != null || description != null || license != null
                    || !creators.isEmpty() || !contributors.isEmpty()
                    || !publishers.isEmpty() || !maintainers.isEmpty()
                    || versionInfo != null || !keywords.isEmpty() || url != null
                    || contactPointEntity != null || doiEntity != null
                    || !citationValues.isEmpty() || !funderEntities.isEmpty()
                    || !grantEntities.isEmpty() || !isBasedOn.isEmpty() || !sameAs.isEmpty();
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
        Map<String, Object> doiEntity = doiEntity(fallback);
        Object license = license(snapshot, fallback);
        List<Creator> creators = creators(snapshot, fallback);
        List<Creator> contributors = contributors(snapshot, creators);
        List<Creator> publishers = publishers(snapshot, fallback);
        List<Creator> maintainers = maintainers(snapshot, fallback);
        CitationsResult citations = citations(snapshot, fallback);
        FundingResult funding = funding(snapshot, fallback);
        List<String> isBasedOn = iriOrStringList(snapshot, fallback, "is_based_on",
                PROV_WAS_DERIVED_FROM, SCHEMA_IS_BASED_ON, SCHEMA_IS_BASED_ON_HTTPS);
        List<String> sameAs = iriOrStringList(snapshot, fallback, "same_as",
                OWL_SAME_AS, SCHEMA_SAME_AS, SCHEMA_SAME_AS_HTTPS);

        List<Map<String, Object>> creatorEntities = toEntities(creators);
        List<Map<String, Object>> contributorEntities = toEntities(contributors);
        List<Map<String, Object>> publisherEntities = toEntities(publishers);
        List<Map<String, Object>> maintainerEntities = toEntities(maintainers);
        List<Map<String, Object>> affiliationEntities = collectAffiliationEntities(
                creators, contributors, maintainers);

        Map<String, Object> licenseEntity = license instanceof Map<?, ?> map
                && map.get("@id") instanceof String id
                ? licenseEntity(id,
                        map.get("name") instanceof String n ? n : null,
                        map.get("description") instanceof String d ? d : null,
                        map.get("identifier") instanceof String i ? i : null)
                : null;
        return new MappedMetadata(title, description, descriptionSource, license,
                List.copyOf(creators), List.copyOf(contributors), List.copyOf(publishers),
                List.copyOf(maintainers), versionInfo, List.copyOf(keywords), url,
                contactPointEntity, doiEntity, List.copyOf(citations.values()),
                List.copyOf(citations.entities()), List.copyOf(funding.funders()),
                List.copyOf(funding.grants()), List.copyOf(affiliationEntities),
                List.copyOf(isBasedOn), List.copyOf(sameAs),
                List.copyOf(creatorEntities), List.copyOf(contributorEntities),
                List.copyOf(publisherEntities), List.copyOf(maintainerEntities), licenseEntity);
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

    private static List<Creator> maintainers(OntologySnapshot snapshot, PolicyFallback fallback) {
        List<Creator> maintainers = collectAgents(snapshot, false,
                SCHEMA_MAINTAINER, SCHEMA_MAINTAINER_HTTPS);
        if (!maintainers.isEmpty()) {
            return maintainers;
        }
        return collectPolicyAgents(fallback.values().get("maintainer"), false);
    }

    private static List<Map<String, Object>> collectAffiliationEntities(
            List<Creator> creators, List<Creator> contributors, List<Creator> maintainers) {
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (List<Creator> group : List.of(creators, contributors, maintainers)) {
            for (Creator agent : group) {
                if (agent.affiliation() != null) {
                    Map<String, Object> org = agent.affiliation().toEntity();
                    if (seen.add(String.valueOf(org.get("@id")))) {
                        out.add(org);
                    }
                }
            }
        }
        return out;
    }

    private static Creator parsePolicyAffiliation(Object raw) {
        if (raw instanceof String text && !text.isBlank()) {
            String trimmed = text.trim();
            return isAbsoluteIri(trimmed)
                    ? new Creator(trimmed, null, true)
                    : new Creator(null, trimmed, true);
        }
        if (raw instanceof Map<?, ?> map) {
            String id = map.get("@id") instanceof String s && !s.isBlank() ? s.trim() : null;
            String name = map.get("name") instanceof String s && !s.isBlank() ? s.trim() : null;
            if (id != null || name != null) {
                return new Creator(id, name, true);
            }
        }
        return null;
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
                } else if (item instanceof Map<?, ?> map) {
                    Creator parsed = creatorFromPolicyMap(map, defaultOrg);
                    if (parsed != null) {
                        agents.add(parsed);
                    }
                }
            }
        } else if (policyValue instanceof Map<?, ?> map) {
            Creator parsed = creatorFromPolicyMap(map, defaultOrg);
            if (parsed != null) {
                agents.add(parsed);
            }
        }
        return agents;
    }

    private static Creator creatorFromPolicyMap(Map<?, ?> map, boolean defaultOrg) {
        String id = map.get("@id") instanceof String s && !s.isBlank() ? s.trim() : null;
        String name = map.get("name") instanceof String s && !s.isBlank() ? s.trim() : null;
        if (id == null && name == null) {
            return null;
        }
        boolean org = defaultOrg || "Organization".equals(map.get("@type"));
        Creator affiliation = org ? null : parsePolicyAffiliation(map.get("affiliation"));
        return new Creator(id, name, org, affiliation);
    }

    private static Map<String, Object> doiEntity(PolicyFallback fallback) {
        String raw = policyString(fallback, "doi").orElse(null);
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        String doiValue;
        String doiUrl;
        if (trimmed.regionMatches(true, 0, "https://doi.org/", 0, 16)) {
            doiValue = trimmed.substring(16).trim();
            doiUrl = "https://doi.org/" + doiValue;
        } else if (trimmed.regionMatches(true, 0, "http://doi.org/", 0, 15)) {
            doiValue = trimmed.substring(15).trim();
            doiUrl = "https://doi.org/" + doiValue;
        } else if (trimmed.regionMatches(true, 0, "doi:", 0, 4)) {
            doiValue = trimmed.substring(4).trim();
            doiUrl = "https://doi.org/" + doiValue;
        } else if (trimmed.startsWith("10.")) {
            doiValue = trimmed;
            doiUrl = "https://doi.org/" + doiValue;
        } else if (isHttpUrl(trimmed)) {
            doiValue = trimmed;
            doiUrl = trimmed;
        } else {
            return null;
        }
        if (doiValue.isEmpty()) {
            return null;
        }
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", doiUrl);
        entity.put("@type", "PropertyValue");
        entity.put("propertyID", "https://registry.identifiers.org/registry/doi");
        entity.put("name", "DOI");
        entity.put("value", doiValue);
        entity.put("url", doiUrl);
        return entity;
    }

    private record CitationsResult(List<Object> values, List<Map<String, Object>> entities) {
    }

    private static CitationsResult citations(OntologySnapshot snapshot, PolicyFallback fallback) {
        List<Object> values = new ArrayList<>();
        List<Map<String, Object>> entities = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();
        for (String prop : new String[] {
                DCT_BIBLIOGRAPHIC_CITATION, SCHEMA_CITATION, SCHEMA_CITATION_HTTPS }) {
            for (OntologyAnnotation ann : snapshot.annotations()) {
                if (!prop.equals(ann.propertyIri())) {
                    continue;
                }
                if (ann.isIri() && ann.iriValue() != null) {
                    addCitationString(ann.iriValue().trim(), values, entities, seenKeys);
                } else if (ann.isLiteral() && ann.literalValue() != null
                        && !ann.literalValue().isBlank()) {
                    addCitationString(ann.literalValue().trim(), values, entities, seenKeys);
                }
            }
        }
        if (values.isEmpty()) {
            Object raw = fallback.values().get("citation");
            if (raw instanceof String s && !s.isBlank()) {
                addCitationString(s.trim(), values, entities, seenKeys);
            } else if (raw instanceof Map<?, ?> m) {
                addCitationMap(m, values, entities, seenKeys);
            } else if (raw instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof String s && !s.isBlank()) {
                        addCitationString(s.trim(), values, entities, seenKeys);
                    } else if (item instanceof Map<?, ?> m) {
                        addCitationMap(m, values, entities, seenKeys);
                    }
                }
            }
        }
        return new CitationsResult(values, entities);
    }

    private static void addCitationString(String raw, List<Object> values,
            List<Map<String, Object>> entities, Set<String> seenKeys) {
        String normalizedIri = normalizeCitationIri(raw);
        if (normalizedIri != null) {
            if (seenKeys.add(normalizedIri)) {
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("@id", normalizedIri);
                values.add(ref);
                Map<String, Object> article = new LinkedHashMap<>();
                article.put("@id", normalizedIri);
                article.put("@type", "ScholarlyArticle");
                article.put("name", normalizedIri);
                article.put("url", normalizedIri);
                entities.add(article);
            }
        } else if (seenKeys.add("lit:" + raw)) {
            values.add(raw);
        }
    }

    private static void addCitationMap(Map<?, ?> map, List<Object> values,
            List<Map<String, Object>> entities, Set<String> seenKeys) {
        String rawId = map.get("@id") instanceof String s && !s.isBlank() ? s.trim() : null;
        String name = map.get("name") instanceof String s && !s.isBlank() ? s.trim() : null;
        String id = rawId != null ? (normalizeCitationIri(rawId) != null ? normalizeCitationIri(rawId) : rawId)
                : (name != null ? "#citation-" + Integer.toUnsignedString(name.hashCode()) : null);
        if (id == null || !seenKeys.add(id)) {
            return;
        }
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("@id", id);
        values.add(ref);
        Map<String, Object> article = new LinkedHashMap<>();
        article.put("@id", id);
        String type = map.get("@type") instanceof String t && !t.isBlank() ? t.trim() : "ScholarlyArticle";
        article.put("@type", type);
        article.put("name", name != null ? name : id);
        if (map.get("url") instanceof String u && isHttpUrl(u.trim())) {
            article.put("url", u.trim());
        } else if (isHttpUrl(id)) {
            article.put("url", id);
        }
        if (map.get("datePublished") instanceof String dp && !dp.isBlank()) {
            article.put("datePublished", dp.trim());
        }
        if (map.get("identifier") instanceof String ident && !ident.isBlank()) {
            article.put("identifier", ident.trim());
        }
        entities.add(article);
    }

    private static String normalizeCitationIri(String raw) {
        if (isHttpUrl(raw)) {
            return raw;
        }
        if (raw.regionMatches(true, 0, "doi:", 0, 4) && raw.length() > 4) {
            return "https://doi.org/" + raw.substring(4).trim();
        }
        if (raw.startsWith("10.") && raw.contains("/") && !raw.contains(" ")) {
            return "https://doi.org/" + raw;
        }
        return null;
    }

    private record FundingResult(List<Map<String, Object>> funders, List<Map<String, Object>> grants) {
    }

    private static FundingResult funding(OntologySnapshot snapshot, PolicyFallback fallback) {
        List<Map<String, Object>> funders = new ArrayList<>();
        List<Map<String, Object>> grants = new ArrayList<>();
        Set<String> seenFunders = new LinkedHashSet<>();
        Set<String> seenGrants = new LinkedHashSet<>();
        for (Creator org : collectAgents(snapshot, true,
                SCHEMA_FUNDER, SCHEMA_FUNDER_HTTPS, FOAF_FUNDED_BY)) {
            Map<String, Object> entity = org.toEntity();
            if (seenFunders.add(String.valueOf(entity.get("@id")))) {
                funders.add(entity);
            }
        }
        if (funders.isEmpty()) {
            Object raw = fallback.values().get("funder");
            List<Object> items = raw instanceof List<?> l ? new ArrayList<>(l)
                    : (raw != null ? List.of(raw) : List.of());
            for (Object item : items) {
                if (item instanceof String s && !s.isBlank()) {
                    String trimmed = s.trim();
                    Creator org = isAbsoluteIri(trimmed)
                            ? new Creator(trimmed, null, true)
                            : new Creator(null, trimmed, true);
                    Map<String, Object> entity = org.toEntity();
                    if (seenFunders.add(String.valueOf(entity.get("@id")))) {
                        funders.add(entity);
                    }
                } else if (item instanceof Map<?, ?> m) {
                    String type = m.get("@type") instanceof String t ? t.trim() : null;
                    boolean isGrant = "Grant".equals(type) || "MonetaryGrant".equals(type)
                            || m.containsKey("grant_id") || m.containsKey("funder");
                    if (isGrant) {
                        addGrantFromMap(m, funders, grants, seenFunders, seenGrants);
                    } else {
                        Creator org = creatorFromPolicyMap(m, true);
                        if (org != null) {
                            Map<String, Object> entity = org.toEntity();
                            if (m.get("url") instanceof String u && isHttpUrl(u.trim())) {
                                entity.put("url", u.trim());
                            }
                            if (seenFunders.add(String.valueOf(entity.get("@id")))) {
                                funders.add(entity);
                            }
                        }
                    }
                }
            }
        }
        return new FundingResult(funders, grants);
    }

    private static void addGrantFromMap(Map<?, ?> map, List<Map<String, Object>> funders,
            List<Map<String, Object>> grants, Set<String> seenFunders, Set<String> seenGrants) {
        String id = map.get("@id") instanceof String s && !s.isBlank() ? s.trim() : null;
        String name = map.get("name") instanceof String s && !s.isBlank() ? s.trim() : null;
        String identifier = map.get("identifier") instanceof String s && !s.isBlank() ? s.trim()
                : (map.get("grant_id") instanceof String g && !g.isBlank() ? g.trim() : null);
        if (id == null) {
            String seed = identifier != null ? identifier : name;
            if (seed == null) {
                return;
            }
            id = "#grant-" + Integer.toUnsignedString(seed.hashCode());
        }
        Map<String, Object> grant = new LinkedHashMap<>();
        grant.put("@id", id);
        String type = map.get("@type") instanceof String t && !t.isBlank() ? t.trim() : "Grant";
        grant.put("@type", type);
        grant.put("name", name != null ? name : (identifier != null ? identifier : id));
        if (identifier != null) {
            grant.put("identifier", identifier);
        }
        Object nestedFunder = map.get("funder");
        if (nestedFunder != null) {
            for (Creator org : collectPolicyAgents(nestedFunder, true)) {
                Map<String, Object> orgEntity = org.toEntity();
                String orgId = String.valueOf(orgEntity.get("@id"));
                if (seenFunders.add(orgId)) {
                    funders.add(orgEntity);
                }
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("@id", orgId);
                grant.put("funder", ref);
            }
        }
        if (seenGrants.add(id)) {
            grants.add(grant);
        }
    }

    private static List<String> iriOrStringList(OntologySnapshot snapshot, PolicyFallback fallback,
            String policyKey, String... properties) {
        Set<String> collected = new LinkedHashSet<>();
        for (String prop : properties) {
            for (OntologyAnnotation ann : snapshot.annotations()) {
                if (!prop.equals(ann.propertyIri())) {
                    continue;
                }
                if (ann.isIri() && ann.iriValue() != null && !ann.iriValue().isBlank()) {
                    collected.add(ann.iriValue().trim());
                } else if (ann.isLiteral() && ann.literalValue() != null
                        && !ann.literalValue().isBlank()) {
                    collected.add(ann.literalValue().trim());
                }
            }
        }
        if (collected.isEmpty()) {
            Object raw = fallback.values().get(policyKey);
            if (raw instanceof String s && !s.isBlank()) {
                collected.add(s.trim());
            } else if (raw instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof String s && !s.isBlank()) {
                        collected.add(s.trim());
                    }
                }
            }
        }
        return List.copyOf(collected);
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
