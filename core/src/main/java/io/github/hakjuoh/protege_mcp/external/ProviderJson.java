package io.github.hakjuoh.protege_mcp.external;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Shared bounded JSON parser, field accessors, ranking, and URL encoding for external providers. */
final class ProviderJson {

    static final int MAX_JSON_TOKENS = 250_000;
    private static final ObjectMapper MAPPER = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxNestingDepth(32)
                    .maxStringLength(65_536)
                    .maxNumberLength(128)
                    .maxDocumentLength(ProviderResponse.MAX_BODY_BYTES)
                    .build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final String providerLabel;

    ProviderJson(String providerLabel) {
        this.providerLabel = providerLabel;
    }

    JsonNode parse(ProviderResponse response) throws ProviderFailure {
        byte[] body = response.body();
        try {
            try (JsonParser parser = MAPPER.getFactory().createParser(body)) {
                int tokens = 0;
                while (parser.nextToken() != null) {
                    if (++tokens > MAX_JSON_TOKENS) {
                        throw malformed(providerLabel + " response contains too many JSON tokens");
                    }
                }
            }
            JsonNode root = MAPPER.readTree(body);
            if (root == null || !root.isObject()) {
                throw malformed(providerLabel + " response is not an object");
            }
            return root;
        } catch (ProviderFailure typed) {
            throw typed;
        } catch (IOException | RuntimeException invalid) {
            throw new ProviderFailure("provider_response_invalid",
                    providerLabel + " returned a malformed bounded response", false);
        }
    }

    JsonNode object(JsonNode parent, String field) throws ProviderFailure {
        JsonNode value = parent.get(field);
        if (value == null || !value.isObject()) {
            throw malformed(providerLabel + " field " + field + " is invalid");
        }
        return value;
    }

    JsonNode optionalObject(JsonNode parent, String field) throws ProviderFailure {
        if (parent == null) return null;
        JsonNode value = parent.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isObject()) {
            throw malformed(providerLabel + " field " + field + " is invalid");
        }
        return value;
    }

    JsonNode array(JsonNode parent, String field) throws ProviderFailure {
        JsonNode value = parent.get(field);
        if (value == null || !value.isArray()) {
            throw malformed(providerLabel + " field " + field + " is invalid");
        }
        return value;
    }

    long integer(JsonNode parent, String field, long minimum, long maximum)
            throws ProviderFailure {
        JsonNode value = parent.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw malformed(providerLabel + " count is invalid");
        }
        long parsed = value.longValue();
        if (parsed < minimum || parsed > maximum) {
            throw malformed(providerLabel + " count is outside bounds");
        }
        return parsed;
    }

    String required(JsonNode parent, String field, int maximum) throws ProviderFailure {
        String value = optional(parent, field, maximum);
        if (value == null) {
            throw malformed(providerLabel + " required field " + field + " is missing");
        }
        return value;
    }

    String absolute(JsonNode parent, String field) throws ProviderFailure {
        String value = required(parent, field, 4_096);
        return requireAbsoluteUri(value, field);
    }

    String optionalAbsolute(JsonNode parent, String field) throws ProviderFailure {
        String value = optional(parent, field, 4_096);
        if (value == null) return null;
        return requireAbsoluteUri(value, field);
    }

    private String requireAbsoluteUri(String value, String field) throws ProviderFailure {
        try {
            if (!URI.create(value).isAbsolute()) throw new IllegalArgumentException();
            return value;
        } catch (IllegalArgumentException invalid) {
            throw malformed(providerLabel + " field " + field + " is not an absolute IRI");
        }
    }

    String optional(JsonNode parent, String field, int maximum) throws ProviderFailure {
        if (parent == null || !parent.isObject()) return null;
        JsonNode value = parent.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual() || value.textValue().isBlank()
                || value.textValue().codePointCount(0, value.textValue().length()) > maximum) {
            throw malformed(providerLabel + " field " + field + " is invalid");
        }
        return value.textValue();
    }

    List<String> strings(JsonNode value, int maximum, int maxLength) throws ProviderFailure {
        if (value == null || value.isNull()) return List.of();
        List<String> result = new ArrayList<>();
        if (value.isTextual()) {
            result.add(value.textValue());
        } else if (value.isArray()) {
            if (value.size() > maximum) {
                throw malformed(providerLabel + " list exceeds its bound");
            }
            for (JsonNode item : value) {
                if (!item.isTextual()) {
                    throw malformed(providerLabel + " list contains a non-string");
                }
                result.add(item.textValue());
            }
        } else {
            throw malformed(providerLabel + " string list is invalid");
        }
        for (String item : result) {
            if (item.isBlank() || item.codePointCount(0, item.length()) > maxLength) {
                throw malformed(providerLabel + " string exceeds its bound");
            }
        }
        return result.stream().distinct().limit(maximum).toList();
    }

    boolean bool(JsonNode parent, String field, boolean fallback) throws ProviderFailure {
        JsonNode value = parent.get(field);
        if (value == null || value.isNull()) return fallback;
        if (!value.isBoolean()) {
            throw malformed(providerLabel + " boolean field " + field + " is invalid");
        }
        return value.booleanValue();
    }

    ProviderFailure malformed(String message) {
        return new ProviderFailure("provider_response_invalid", message, false);
    }

    static List<ProviderResult.LocalizedText> localized(List<String> values, String language) {
        return values.stream().map(value -> new ProviderResult.LocalizedText(value, language)).toList();
    }

    static String first(String first, String second) {
        return first == null || first.isBlank() ? second : first;
    }

    static String explanation(String query, String label,
            List<ProviderResult.LocalizedText> synonyms, int rank) {
        String normalized = query.toLowerCase(Locale.ROOT);
        if (label.equalsIgnoreCase(query)) return "exact_label";
        if (synonyms.stream().anyMatch(value -> value.value().equalsIgnoreCase(query))) {
            return "exact_synonym";
        }
        if (label.toLowerCase(Locale.ROOT).contains(normalized)) return "label_contains_query";
        return "provider_rank:" + rank;
    }

    static double score(int rank) {
        return 1.0 / (rank + 1.0);
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static String doubleEncode(String value) {
        return encode(encode(value));
    }
}
