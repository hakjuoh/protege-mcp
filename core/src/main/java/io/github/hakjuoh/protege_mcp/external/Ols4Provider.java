package io.github.hakjuoh.protege_mcp.external;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/** Supported OLS4 REST adapter. It cannot select an origin or access credentials directly. */
public final class Ols4Provider implements ExternalTermProvider {

    public static final String PROFILE = "ols4";
    private static final String PROVIDER_LABEL = "OLS4";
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
                    request.continuation(), request, PROFILE, 0, PROVIDER_LABEL);
            Map<String, String> query = new LinkedHashMap<>();
            query.put("q", request.query());
            if (!request.ontologies().isEmpty()) {
                query.put("ontology", String.join(",", request.ontologies()));
            }
            query.put("lang", request.language());
            query.put("start", Integer.toString(cursor.position()));
            query.put("rows", Integer.toString(request.limit()));
            query.put("fieldList", "iri,ontology_name,ontology_prefix,short_form,description,"
                    + "label,obo_id,type,is_obsolete,synonym");
            ProviderResponse response = transport.get(new ProviderRequest("/api/search", query));
            return mapSearch(request, cursor, response);
        } catch (ProviderFailure typed) {
            throw typed;
        } catch (IllegalArgumentException invalid) {
            throw JSON.malformed("OLS4 search response violates the provider contract");
        }
    }

    @Override
    public ProviderResult inspect(ProviderInspectRequest request, ProviderTransport transport)
            throws ProviderFailure {
        try {
            String termPath = "/api/ontologies/" + request.ontology() + "/terms/"
                    + ProviderJson.doubleEncode(request.iri());
            if (termPath.length() > ProviderRequest.MAX_PATH_LENGTH) {
                throw new ProviderFailure("provider_request_invalid",
                        "OLS4 term IRI is too large for a bounded request", false);
            }
            ProviderResponse termResponse = transport.get(new ProviderRequest(termPath,
                    Map.of("lang", request.language())));
            ProviderResponse ontologyResponse = transport.get(new ProviderRequest(
                    "/api/ontologies/" + request.ontology(), Map.of("lang", request.language())));
            return mapInspect(request, termResponse, ontologyResponse);
        } catch (ProviderFailure typed) {
            throw typed;
        } catch (IllegalArgumentException invalid) {
            throw JSON.malformed("OLS4 inspection response violates the provider contract");
        }
    }

    private static ProviderPage mapSearch(ProviderSearchRequest request, ProviderCursor cursor,
            ProviderResponse response) throws ProviderFailure {
        JsonNode root = JSON.parse(response);
        JsonNode result = JSON.object(root, "response");
        long total = JSON.integer(result, "numFound", 0, Integer.MAX_VALUE);
        long returnedStart = JSON.integer(result, "start", 0, ProviderCursor.MAX_POSITION);
        if (returnedStart != cursor.position()) {
            throw JSON.malformed("OLS4 returned the wrong page offset");
        }
        JsonNode docs = JSON.array(result, "docs");
        if (docs.size() > request.limit()) {
            throw JSON.malformed("OLS4 returned too many results");
        }
        long next = (long) cursor.position() + docs.size();
        if (cursor.position() > total || next > total || (next < total && docs.isEmpty())) {
            throw JSON.malformed("OLS4 pagination metadata is inconsistent");
        }
        Set<String> seen = new LinkedHashSet<>(cursor.seen());
        List<ProviderResult> items = new ArrayList<>();
        for (int index = 0; index < docs.size(); index++) {
            JsonNode doc = docs.get(index);
            if (!doc.isObject()) throw JSON.malformed("OLS4 search result is not an object");
            String ontology = JSON.required(doc, "ontology_name", 64).toLowerCase(Locale.ROOT);
            if (!request.ontologies().isEmpty() && !request.ontologies().contains(ontology)) {
                throw JSON.malformed("OLS4 result escaped the requested ontology filter");
            }
            String iri = JSON.absolute(doc, "iri");
            String key = ProviderCursor.termDigest(ontology, iri);
            if (!seen.add(key)) continue;
            String label = JSON.required(doc, "label", 4_096);
            String type = ProviderJson.first(JSON.optional(doc, "type", 64), "class");
            List<ProviderResult.LocalizedText> synonyms = ProviderJson.localized(
                    JSON.strings(doc.get("synonym"), 512, 4_096), request.language());
            int rank = cursor.position() + index;
            items.add(ProviderResult.create(request.providerId(), PROFILE, ontology, null,
                    iri, type, List.of(new ProviderResult.LocalizedText(label, request.language())),
                    synonyms, JSON.strings(doc.get("description"), 16, 8_192), null,
                    "OLS4 search result", ProviderJson.explanation(request.query(), label, synonyms, rank),
                    ProviderJson.score(rank), null, response.receivedAt(),
                    termUrl(response.sourceUrl(), ontology, iri), response.retries(),
                    JSON.bool(doc, "is_obsolete", false), null));
        }
        String continuation = next < total
                ? ProviderCursor.encode(Math.toIntExact(next), cursor.requestDigest(), seen, PROVIDER_LABEL)
                : null;
        return new ProviderPage(items, total, continuation, response.receivedAt(), response.retries());
    }

    private static ProviderResult mapInspect(ProviderInspectRequest request,
            ProviderResponse termResponse, ProviderResponse ontologyResponse)
            throws ProviderFailure {
        JsonNode term = JSON.parse(termResponse);
        JsonNode ontology = JSON.parse(ontologyResponse);
        JsonNode config = JSON.optionalObject(ontology, "config");
        JsonNode annotations = JSON.optionalObject(config, "annotations");
        String ontologyId = JSON.optional(term, "ontology_name", 64);
        if (ontologyId == null || !request.ontology().equalsIgnoreCase(ontologyId)) {
            throw JSON.malformed("OLS4 term ontology does not match the request");
        }
        String metadataId = JSON.required(ontology, "ontologyId", 64);
        if (!request.ontology().equalsIgnoreCase(metadataId)) {
            throw JSON.malformed("OLS4 ontology metadata does not match the request");
        }
        String iri = JSON.absolute(term, "iri");
        if (!request.iri().equals(iri)) {
            throw JSON.malformed("OLS4 term IRI does not match the request");
        }
        String language = ProviderJson.first(JSON.optional(term, "lang", 64), request.language());
        String version = ProviderJson.first(JSON.optional(ontology, "version", 512),
                JSON.optional(config, "version", 512));
        String ontologyIri = JSON.optional(term, "ontology_iri", 4_096);
        String provenance = JSON.optional(config, "versionIri", 4_096);
        String license = ProviderJson.first(JSON.optional(config, "license", 4_096),
                annotation(annotations, "license"));
        Instant timestamp = instant(ProviderJson.first(JSON.optional(ontology, "updated", 128),
                JSON.optional(ontology, "loaded", 128)), termResponse.receivedAt());
        return ProviderResult.create(request.providerId(), PROFILE, ontologyId, ontologyIri,
                iri, ProviderJson.first(JSON.optional(term, "type", 64), "class"),
                ProviderJson.localized(List.of(JSON.required(term, "label", 4_096)), language),
                ProviderJson.localized(JSON.strings(term.get("synonyms"), 512, 4_096), language),
                JSON.strings(term.get("description"), 16, 8_192), license, provenance,
                "direct_iri_inspection", 1.0, version, timestamp, termResponse.sourceUrl(),
                termResponse.retries() + ontologyResponse.retries(),
                JSON.bool(term, "is_obsolete", false), replacement(term.get("term_replaced_by")));
    }

    private static URI termUrl(URI source, String ontology, String iri) throws ProviderFailure {
        try {
            String path = source.getRawPath();
            String searchSuffix = "/api/search";
            if (path == null || !path.endsWith(searchSuffix)) {
                throw new IllegalArgumentException();
            }
            String base = path.substring(0, path.length() - searchSuffix.length());
            String authority = source.getRawAuthority();
            String rawPath = base + "/api/ontologies/" + ontology
                    + "/terms/" + ProviderJson.doubleEncode(iri);
            return URI.create("https://" + authority + rawPath);
        } catch (Exception invalid) {
            throw JSON.malformed("OLS4 source URL is invalid");
        }
    }

    private static String replacement(JsonNode value) throws ProviderFailure {
        if (value == null || value.isNull()) return null;
        if (value.isTextual()) return replacementText(value.textValue());
        if (value.isArray() && value.size() == 1 && value.get(0).isTextual()) {
            return replacementText(value.get(0).textValue());
        }
        throw JSON.malformed("OLS4 replacement field is invalid");
    }

    private static String replacementText(String value) throws ProviderFailure {
        if (value.isBlank() || value.codePointCount(0, value.length()) > 4_096) {
            throw JSON.malformed("OLS4 replacement field is invalid");
        }
        return value;
    }

    private static String annotation(JsonNode annotations, String field) throws ProviderFailure {
        if (annotations == null || !annotations.isObject()) return null;
        JsonNode value = annotations.get(field);
        if (value == null || value.isNull()) return null;
        List<String> values = JSON.strings(value, 4, 4_096);
        return values.isEmpty() ? null : values.get(0);
    }

    private static Instant instant(String value, Instant fallback) throws ProviderFailure {
        if (value == null) return fallback;
        try {
            return Instant.parse(value.endsWith("Z") ? value : value + "Z");
        } catch (RuntimeException invalid) {
            throw JSON.malformed("OLS4 timestamp is invalid");
        }
    }
}
