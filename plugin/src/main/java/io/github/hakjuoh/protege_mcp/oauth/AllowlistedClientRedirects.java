package io.github.hakjuoh.protege_mcp.oauth;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Resource-backed exact-match allowlist of fixed HTTPS or custom-scheme OAuth redirect URIs used
 * by known MCP clients that do not rely solely on loopback HTTP callbacks.
 */
final class AllowlistedClientRedirects {

    static final String RESOURCE =
            "/io/github/hakjuoh/protege_mcp/oauth/allowlisted-client-redirects.json";
    private static final int FORMAT_VERSION = 1;
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final List<Entry> entries;

    private AllowlistedClientRedirects(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    static AllowlistedClientRedirects get() {
        return Holder.INSTANCE;
    }

    boolean allows(String redirectUri, int maxLength) {
        return findEntry(redirectUri, maxLength) != null;
    }

    String clientNameFor(String redirectUri, int maxLength) {
        Entry entry = findEntry(redirectUri, maxLength);
        return entry == null ? null : entry.clientName();
    }

    private Entry findEntry(String redirectUri, int maxLength) {
        if (redirectUri == null || redirectUri.length() > maxLength) {
            return null;
        }
        try {
            URI uri = new URI(redirectUri);
            for (Entry entry : entries) {
                if (entry.matches(uri)) {
                    return entry;
                }
            }
            return null;
        } catch (URISyntaxException invalid) {
            return null;
        }
    }

    List<Entry> entries() {
        return entries;
    }

    static AllowlistedClientRedirects loadFromResource() {
        try (InputStream stream = AllowlistedClientRedirects.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing OAuth redirect allowlist resource: " + RESOURCE);
            }
            return parse(stream);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load OAuth redirect allowlist: " + RESOURCE, e);
        }
    }

    static AllowlistedClientRedirects parse(InputStream stream) throws IOException {
        JsonNode root = JSON.readTree(stream);
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("OAuth redirect allowlist root must be a JSON object");
        }
        if (root.path("version").asInt(-1) != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported OAuth redirect allowlist version");
        }
        JsonNode redirects = root.path("redirects");
        if (!redirects.isArray() || redirects.isEmpty()) {
            throw new IllegalArgumentException("OAuth redirect allowlist must contain a non-empty redirects array");
        }
        List<Entry> parsed = new ArrayList<>(redirects.size());
        for (JsonNode item : redirects) {
            if (!item.isObject()) {
                throw new IllegalArgumentException("Each redirect allowlist entry must be a JSON object");
            }
            JsonNode rawUri = item.path("uri");
            if (!rawUri.isTextual() || rawUri.asText().isBlank()) {
                throw new IllegalArgumentException("Each redirect allowlist entry requires a non-blank uri");
            }
            JsonNode rawClient = item.path("client");
            String clientName = rawClient.isTextual() && !rawClient.asText().isBlank()
                    ? rawClient.asText().trim() : null;
            parsed.add(Entry.parse(clientName, rawUri.asText()));
        }
        return new AllowlistedClientRedirects(parsed);
    }

    record Entry(String clientName, String scheme, String host, String path) {

        static Entry parse(String rawUri) {
            return parse(null, rawUri);
        }

        static Entry parse(String clientName, String rawUri) {
            URI uri;
            try {
                uri = new URI(rawUri);
            } catch (URISyntaxException e) {
                throw new IllegalArgumentException("Invalid allowlisted redirect URI: " + rawUri, e);
            }
            String scheme = uri.getScheme();
            String host = uri.getHost();
            String path = uri.getRawPath();
            if (scheme == null || scheme.isBlank() || "http".equalsIgnoreCase(scheme)) {
                throw new IllegalArgumentException(
                        "Allowlisted redirect URI must use https or a custom scheme: " + rawUri);
            }
            if (host == null || host.isBlank()
                    || uri.getPort() != -1
                    || uri.getUserInfo() != null
                    || path == null || path.isEmpty()
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                throw new IllegalArgumentException(
                        "Allowlisted redirect URI must specify exact host and path without port, userInfo, query, or fragment: "
                                + rawUri);
            }
            return new Entry(clientName, scheme, host, path);
        }

        boolean matches(URI uri) {
            return scheme.equalsIgnoreCase(uri.getScheme())
                    && host.equalsIgnoreCase(uri.getHost())
                    && uri.getPort() == -1
                    && uri.getUserInfo() == null
                    && path.equals(uri.getRawPath())
                    && uri.getRawQuery() == null
                    && uri.getRawFragment() == null;
        }
    }

    private static final class Holder {
        private static final AllowlistedClientRedirects INSTANCE = loadFromResource();
    }
}
