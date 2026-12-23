package io.github.hakjuoh.protege_mcp.contracts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict JSON Schemas for the public external-term tools. */
public final class ExternalTermToolSchemas {

    public static final Set<String> NAMES = Set.of(
            "search_external_terms", "inspect_external_term");

    private ExternalTermToolSchemas() {
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("provider_id", described(identifier(),
                "Exact enabled external_terms.providers[].id from project policy. This tool input "
                + "is named provider_id, but the policy row field is id (not provider_id). If the "
                + "provider is absent, call get_project_policy, then write_project_policy once with "
                + "a patch containing the complete replacement providers array; do not infer "
                + "endpoints, credentials, or provider configuration from local files."));
        properties.put("policy_path", described(string(1, 4096),
                "Optional explicit project policy path. Normally omit it so project policy is "
                + "discovered from the active ontology."));
        properties.put("network", Map.of("type", "string",
                "enum", List.of("deny", "allow"),
                "description", "Per-call network override: 'allow' permits outbound provider requests when policy allows, 'deny' forces offline/cache-only."));
        if ("search_external_terms".equals(name)) {
            properties.put("query", described(string(1, 512),
                    "Literal search text to send to the declared provider; never substitute a "
                    + "locally inferred term."));
            properties.put("ontologies", described(array(identifier(), 16),
                    "Optional provider ontology IDs. Omit to use the provider's configured scope."));
            properties.put("language", described(language(),
                    "Optional BCP 47 language preference supported by the provider."));
            properties.put("limit", described(integer(1, 100),
                    "Maximum results requested from this provider call (1-100)."));
            properties.put("cursor", described(string(1, 512),
                    "Opaque next_cursor from an earlier result. When present, send cursor alone; "
                    + "do not repeat provider_id, query, ontologies, language, or limit."));
            Map<String, Object> schema = new LinkedHashMap<>(object(properties, List.of()));
            schema.put("oneOf", List.of(
                    mode(Map.of(), List.of("provider_id", "query"), "cursor"),
                    mode(Map.of(), List.of("cursor"), "provider_id", "query", "ontologies",
                            "language", "limit")));
            return ImmutableJson.map(schema);
        }
        properties.put("ontology", described(identifier(),
                "Target ontology identifier within the selected external provider."));
        properties.put("iri", described(absoluteIri(),
                "Absolute IRI of the external term to inspect."));
        properties.put("language", described(language(),
                "Optional BCP 47 language preference for term labels and definitions."));
        properties.put("fresh", Map.of("type", "boolean",
                "description", "When true, bypass the local cache and fetch a fresh record from the provider (default false)."));
        return object(properties, List.of("provider_id", "ontology", "iri"));
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> properties = new LinkedHashMap<>();
        if ("search_external_terms".equals(name)) {
            properties.put("provider_id", identifier());
            properties.put("profile", identifier());
            properties.put("items", array(providerResult(), 100));
            properties.put("total", integer(0, Integer.MAX_VALUE));
            properties.put("returned", integer(0, 100));
            properties.put("fetched_at", timestamp());
            properties.put("retries", integer(0, 2));
            properties.put("cache_hit", Map.of("type", "boolean"));
            properties.put("next_cursor", string(1, 512));
            properties.put("cursor_expires_in_seconds", integer(1, 300));
            Map<String, Object> schema = new LinkedHashMap<>(object(properties,
                    List.of("provider_id", "profile", "items", "total", "returned",
                            "fetched_at", "retries", "cache_hit")));
            schema.put("oneOf", List.of(
                    mode(Map.of(), List.of("next_cursor", "cursor_expires_in_seconds")),
                    mode(Map.of(), List.of(), "next_cursor", "cursor_expires_in_seconds")));
            return ImmutableJson.map(schema);
        }
        properties.put("result", providerResult());
        properties.put("cache_hit", Map.of("type", "boolean"));
        return object(properties, List.of("result", "cache_hit"));
    }

    private static Map<String, Object> providerResult() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("provider_id", identifier());
        properties.put("profile", identifier());
        properties.put("source_ontology", identifier());
        properties.put("source_ontology_iri", absoluteIri());
        properties.put("entity_iri", absoluteIri());
        properties.put("entity_type", identifier());
        properties.put("labels", array(localizedText(), 1, 16));
        properties.put("synonyms", array(localizedText(), 512));
        properties.put("descriptions", array(string(1, 8192), 16));
        properties.put("license", string(1, 4096));
        properties.put("provenance", string(1, 4096));
        properties.put("match_explanation", string(1, 1024));
        properties.put("score", Map.of("type", "number", "minimum", 0, "maximum", 1));
        properties.put("provider_version", string(1, 512));
        properties.put("provider_timestamp", timestamp());
        properties.put("source_url", httpsUrl());
        properties.put("retries", integer(0,
                io.github.hakjuoh.protege_mcp.external.ProviderResult.MAX_RESULT_RETRIES));
        properties.put("deprecated", Map.of("type", "boolean"));
        properties.put("replaced_by", absoluteIri());
        properties.put("term_fingerprint", digest());
        properties.put("result_fingerprint", digest());
        return object(properties, List.of("provider_id", "profile", "source_ontology",
                "entity_iri", "entity_type", "labels", "synonyms", "descriptions",
                "match_explanation", "score", "provider_timestamp", "source_url", "retries",
                "deprecated", "term_fingerprint", "result_fingerprint"));
    }

    private static Map<String, Object> localizedText() {
        return object(Map.of("value", string(1, 4096), "language", language()),
                List.of("value", "language"));
    }

    private static Map<String, Object> identifier() {
        return Map.of("type", "string", "pattern", "^[A-Za-z][A-Za-z0-9_.-]{0,63}$");
    }

    private static Map<String, Object> language() {
        return Map.of("type", "string", "maxLength", 64,
                "pattern", "^[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*$");
    }

    private static Map<String, Object> absoluteIri() {
        return Map.of("type", "string", "minLength", 3, "maxLength", 4096,
                "pattern", "^[A-Za-z][A-Za-z0-9+.-]*:.+$");
    }

    private static Map<String, Object> httpsUrl() {
        return Map.of("type", "string", "minLength", 9, "maxLength", 16_384,
                "pattern", "^[Hh][Tt][Tt][Pp][Ss]://.+$");
    }

    private static Map<String, Object> timestamp() {
        return Map.of("type", "string", "minLength", 10, "maxLength", 128);
    }

    private static Map<String, Object> digest() {
        return Map.of("type", "string", "pattern", "^sha256:[0-9a-f]{64}$");
    }

    private static Map<String, Object> array(Map<String, Object> items, int maximum) {
        return Map.of("type", "array", "items", items, "maxItems", maximum);
    }

    private static Map<String, Object> array(Map<String, Object> items, int minimum, int maximum) {
        return Map.of("type", "array", "items", items,
                "minItems", minimum, "maxItems", maximum);
    }

    private static Map<String, Object> string(int minimum, int maximum) {
        return Map.of("type", "string", "minLength", minimum, "maxLength", maximum);
    }

    private static Map<String, Object> integer(long minimum, long maximum) {
        return Map.of("type", "integer", "minimum", minimum, "maximum", maximum);
    }

    private static Map<String, Object> described(Map<String, Object> schema,
            String description) {
        Map<String, Object> described = new LinkedHashMap<>(schema);
        described.put("description", description);
        return Map.copyOf(described);
    }

    private static Map<String, Object> mode(Map<String, Object> constraints,
            List<String> required, String... forbidden) {
        Map<String, Object> mode = new LinkedHashMap<>();
        if (!constraints.isEmpty()) {
            mode.put("properties", constraints);
        }
        if (!required.isEmpty()) {
            mode.put("required", required);
        }
        if (forbidden.length > 0) {
            mode.put("not", Map.of("anyOf", java.util.Arrays.stream(forbidden)
                    .map(field -> Map.<String, Object>of("required", List.of(field)))
                    .toList()));
        }
        return mode;
    }

    private static Map<String, Object> object(Map<String, Object> properties,
            List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", new LinkedHashMap<>(properties));
        if (!required.isEmpty()) schema.put("required", new ArrayList<>(required));
        schema.put("additionalProperties", false);
        return ImmutableJson.map(schema);
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("unknown external term tool " + name);
        }
    }
}
