package io.github.hakjuoh.protege_mcp.external;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/** Bounded adapter for the reviewed OntoPortal API dialect. */
public final class OntoPortalProvider implements ExternalTermProvider {

    public static final String PROFILE = "ontoportal";
    private static final String PROVIDER_LABEL = "OntoPortal";
    private static final ProviderJson JSON = new ProviderJson(PROVIDER_LABEL);

    @Override
    public String profile() {
        return PROFILE;
    }

    @Override
    public ProviderPage search(ProviderSearchRequest request, ProviderTransport transport)
            throws ProviderFailure {
        try {
            ProviderCursor cursor = ProviderCursor.decode(
                    request.continuation(), request, profile(), 1, PROVIDER_LABEL);
            int pageNumber = cursor.position();
            Map<String, String> query = jsonQuery();
            query.put("q", request.query());
            if (!request.ontologies().isEmpty()) {
                query.put("ontologies", String.join(",", request.ontologies()).toUpperCase(Locale.ROOT));
            }
            query.put("page", Integer.toString(pageNumber));
            query.put("pagesize", Integer.toString(request.limit()));
            query.put("include_views", "false");

            ProviderResponse response = transport.get(new ProviderRequest("/search", query));
            return mapSearch(request, cursor, response);
        } catch (ProviderFailure typed) {
            throw typed;
        } catch (IllegalArgumentException invalid) {
            throw JSON.malformed("OntoPortal search response violates the provider contract");
        }
    }

    @Override
    public ProviderResult inspect(ProviderInspectRequest request, ProviderTransport transport)
            throws ProviderFailure {
        try {
            String encodedIri = ProviderJson.encode(request.iri());
            String termPath = "/ontologies/" + request.ontology().toUpperCase(Locale.ROOT)
                    + "/classes/" + encodedIri;
            if (termPath.length() > ProviderRequest.MAX_PATH_LENGTH) {
                throw new ProviderFailure("provider_request_invalid",
                        "OntoPortal term IRI is too large for a bounded request", false);
            }
            Map<String, String> termQuery = jsonQuery();
            ProviderResponse termResponse = transport.get(new ProviderRequest(termPath, termQuery));
            Map<String, String> ontologyQuery = jsonQuery();
            ProviderResponse ontologyResponse = transport.get(new ProviderRequest(
                    "/ontologies/" + request.ontology().toUpperCase(Locale.ROOT), ontologyQuery));
            Map<String, String> submissionQuery = jsonQuery();
            ProviderResponse submissionResponse = transport.get(new ProviderRequest(
                    "/ontologies/" + request.ontology().toUpperCase(Locale.ROOT)
                            + "/latest_submission",
                    submissionQuery));
            return mapInspect(request, termResponse, ontologyResponse, submissionResponse);
        } catch (ProviderFailure typed) {
            throw typed;
        } catch (IllegalArgumentException invalid) {
            throw JSON.malformed("OntoPortal inspection response violates the provider contract");
        }
    }

    private static Map<String, String> jsonQuery() {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("format", "json");
        query.put("display_context", "false");
        query.put("display_links", "true");
        return query;
    }

    private ProviderPage mapSearch(ProviderSearchRequest request, ProviderCursor cursor,
            ProviderResponse response) throws ProviderFailure {
        JsonNode root = JSON.parse(response);
        long total = JSON.integer(root, "totalCount", 0, Integer.MAX_VALUE);
        long returnedPage = JSON.integer(root, "page", 1, ProviderCursor.MAX_POSITION);
        long pageCount = JSON.integer(root, "pageCount", 0, ProviderCursor.MAX_POSITION);
        if (returnedPage != cursor.position()) {
            throw JSON.malformed("OntoPortal returned the wrong page number");
        }
        JsonNode collection = JSON.array(root, "collection");
        if (collection.size() > request.limit()) {
            throw JSON.malformed("OntoPortal returned too many results");
        }
        if ((total == 0) != (pageCount == 0) || total < collection.size()
                || pageCount > total
                || pageCount > 0 && returnedPage > pageCount) {
            throw JSON.malformed("OntoPortal pagination metadata is inconsistent");
        }

        Set<String> seen = new LinkedHashSet<>(cursor.seen());
        List<ProviderResult> items = new ArrayList<>();
        int startIndex = cursor.seen().size();

        for (int index = 0; index < collection.size(); index++) {
            JsonNode doc = collection.get(index);
            if (!doc.isObject()) throw JSON.malformed("OntoPortal search result is not an object");

            String iri = JSON.absolute(doc, "@id");
            String ontology = extractOntology(doc);
            if (!request.ontologies().isEmpty()
                    && !request.ontologies().stream().anyMatch(o -> o.equalsIgnoreCase(ontology))) {
                throw JSON.malformed("OntoPortal result escaped the requested ontology filter");
            }

            String key = ProviderCursor.termDigest(ontology, iri);
            if (!seen.add(key)) continue;

            String label = JSON.required(doc, "prefLabel", 4_096);
            String type = ProviderJson.first(JSON.optional(doc, "@type", 256), "class");
            if (type.contains("#")) {
                type = type.substring(type.lastIndexOf('#') + 1).toLowerCase(Locale.ROOT);
            }

            List<ProviderResult.LocalizedText> synonyms = ProviderJson.localized(
                    JSON.strings(doc.get("synonym"), 512, 4_096), "und");
            List<String> definitions = JSON.strings(doc.get("definition"), 16, 8_192);

            int rank = startIndex + index;
            items.add(ProviderResult.create(request.providerId(), profile(), ontology, null,
                    iri, type, List.of(new ProviderResult.LocalizedText(label, "und")),
                    synonyms, definitions, null, "OntoPortal search result",
                    ProviderJson.explanation(request.query(), label, synonyms, rank),
                    ProviderJson.score(rank), null,
                    response.receivedAt(), termUrl(response.sourceUrl(), ontology, iri),
                    response.retries(), JSON.bool(doc, "obsolete", false), null));
        }

        JsonNode nextPageNode = root.get("nextPage");
        boolean hasNext = returnedPage < pageCount;
        if (hasNext && (nextPageNode == null || !nextPageNode.isIntegralNumber()
                || nextPageNode.longValue() != returnedPage + 1)
                || !hasNext && nextPageNode != null && !nextPageNode.isNull()) {
            throw JSON.malformed("OntoPortal next-page metadata is inconsistent");
        }

        String continuation = hasNext
                ? ProviderCursor.encode(cursor.position() + 1, cursor.requestDigest(), seen, PROVIDER_LABEL)
                : null;
        return new ProviderPage(items, total, continuation, response.receivedAt(), response.retries());
    }

    private ProviderResult mapInspect(ProviderInspectRequest request,
            ProviderResponse termResponse, ProviderResponse ontologyResponse,
            ProviderResponse submissionResponse)
            throws ProviderFailure {
        JsonNode term = JSON.parse(termResponse);
        JsonNode ontology = JSON.parse(ontologyResponse);
        JsonNode submission = JSON.parse(submissionResponse);

        String acronym = JSON.optional(ontology, "acronym", 64);
        if (acronym == null || !request.ontology().equalsIgnoreCase(acronym)) {
            throw JSON.malformed("OntoPortal ontology metadata does not match the request");
        }

        String iri = JSON.absolute(term, "@id");
        if (!request.iri().equals(iri)) {
            throw JSON.malformed("OntoPortal term IRI does not match the request");
        }

        String label = JSON.required(term, "prefLabel", 4_096);
        String type = ProviderJson.first(JSON.optional(term, "@type", 256), "class");
        if (type.contains("#")) {
            type = type.substring(type.lastIndexOf('#') + 1).toLowerCase(Locale.ROOT);
        }

        List<ProviderResult.LocalizedText> synonyms = ProviderJson.localized(
                JSON.strings(term.get("synonym"), 512, 4_096), "und");
        List<String> definitions = JSON.strings(term.get("definition"), 16, 8_192);

        requireOntologyLink(submission, acronym);
        String version = JSON.optional(submission, "version", 512);
        String ontologyIri = JSON.optionalAbsolute(submission, "uri");
        String provenance = JSON.optional(ontology, "name", 4_096);
        String license = ProviderJson.first(JSON.optional(submission, "hasLicense", 4_096),
                JSON.optional(submission, "license", 4_096));

        Instant timestamp = instant(ProviderJson.first(JSON.optional(submission, "released", 128),
                JSON.optional(submission, "creationDate", 128)), termResponse.receivedAt());

        JsonNode properties = JSON.optionalObject(term, "properties");
        String replacedBy = extractReplacement(properties);

        return ProviderResult.create(request.providerId(), profile(), acronym.toLowerCase(Locale.ROOT),
                ontologyIri, iri, type,
                List.of(new ProviderResult.LocalizedText(label, "und")),
                synonyms, definitions, license, provenance, "direct_iri_inspection",
                1.0, version, timestamp, termResponse.sourceUrl(),
                termResponse.retries() + ontologyResponse.retries() + submissionResponse.retries(),
                JSON.bool(term, "obsolete", false), replacedBy);
    }

    private static void requireOntologyLink(JsonNode document, String acronym)
            throws ProviderFailure {
        JsonNode links = JSON.optionalObject(document, "links");
        String ontologyLink = JSON.optional(links, "ontology", 4_096);
        if (ontologyLink == null || !ontologyLink.toUpperCase(Locale.ROOT)
                .endsWith("/" + acronym.toUpperCase(Locale.ROOT))) {
            throw JSON.malformed("OntoPortal submission metadata does not match the request");
        }
    }

    private static String extractOntology(JsonNode doc) throws ProviderFailure {
        JsonNode links = doc.get("links");
        if (links != null && links.isObject()) {
            JsonNode ontologyLink = links.get("ontology");
            if (ontologyLink != null && ontologyLink.isTextual()) {
                String uri = ontologyLink.textValue();
                int lastSlash = uri.lastIndexOf('/');
                if (lastSlash >= 0 && lastSlash < uri.length() - 1) {
                    return uri.substring(lastSlash + 1).toLowerCase(Locale.ROOT);
                }
            }
        }
        throw JSON.malformed("OntoPortal result does not specify an ontology");
    }

    private static String extractReplacement(JsonNode properties) throws ProviderFailure {
        if (properties == null || !properties.isObject()) return null;
        for (String key : List.of("http://purl.obolibrary.org/obo/IAO_0100001",
                "http://purl.org/dc/terms/isReplacedBy", "replacedBy", "term_replaced_by")) {
            JsonNode val = properties.get(key);
            if (val != null) {
                List<String> list = JSON.strings(val, 4, 4_096);
                if (!list.isEmpty()) return list.get(0);
            }
        }
        return null;
    }

    private static URI termUrl(URI source, String ontology, String iri) throws ProviderFailure {
        try {
            String path = source.getRawPath();
            if (!path.endsWith("/search")) throw new IllegalArgumentException();
            String base = path.substring(0, path.length() - "/search".length());
            String authority = source.getRawAuthority();
            String rawPath = base + "/ontologies/" + ontology.toUpperCase(Locale.ROOT)
                    + "/classes/" + ProviderJson.encode(iri);
            return URI.create("https://" + authority + rawPath);
        } catch (Exception invalid) {
            throw JSON.malformed("OntoPortal source URL is invalid");
        }
    }

    private static Instant instant(String value, Instant fallback) throws ProviderFailure {
        if (value == null) return fallback;
        try {
            return Instant.parse(value);
        } catch (RuntimeException notInstant) {
            try {
                return OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
            } catch (RuntimeException notOffset) {
                try {
                    return LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                            .toInstant(ZoneOffset.UTC);
                } catch (RuntimeException invalid) {
                    throw JSON.malformed("OntoPortal timestamp is invalid");
                }
            }
        }
    }
}
