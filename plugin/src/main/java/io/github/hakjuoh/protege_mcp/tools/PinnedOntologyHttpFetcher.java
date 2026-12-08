package io.github.hakjuoh.protege_mcp.tools;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import okhttp3.Authenticator;
import okhttp3.ConnectionPool;
import okhttp3.ConnectionSpec;
import okhttp3.CookieJar;
import okhttp3.EventListener;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * SSRF-hardened HTTP/HTTPS fetcher for ontology documents and imports.
 *
 * <p>Uses validated pinned {@link InetAddress}es, {@link Proxy#NO_PROXY}, disabled redirects
 * ({@code followRedirects(false)} and {@code followSslRedirects(false)}), and a strict byte limit
 * so OWLAPI never uses {@code HttpURLConnection} with implicit redirect following or unpinned DNS.
 */
public final class PinnedOntologyHttpFetcher {

    private static final Logger log = LoggerFactory.getLogger(PinnedOntologyHttpFetcher.class);

    static final int MAX_DOCUMENT_BYTES = 64 * 1024 * 1024;
    static final int DEFAULT_MAX_REDIRECTS = 5;
    static final String RDF_ACCEPT_HEADER =
            "text/turtle, application/rdf+xml;q=0.9, application/owl+xml;q=0.9, "
                    + "text/owl-functional;q=0.8, application/ld+json;q=0.8, "
                    + "application/xml;q=0.5, */*;q=0.1";
    private static final int DEFAULT_TIMEOUT_MS = 30_000;

    private static final OkHttpClient BASE_CLIENT = new OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .proxyAuthenticator(Authenticator.NONE)
            .authenticator(Authenticator.NONE)
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            .eventListener(EventListener.NONE)
            .connectionPool(new ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
            .connectionSpecs(List.of(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build();

    record FetchedDocument(byte[] bytes, String contentType) {}

    record DownloadedDocument(byte[] bytes, String contentType, URI finalUri) {}

    @FunctionalInterface
    interface PinResolver {
        InetAddress[] resolve(URI uri) throws IOException;
    }

    private PinnedOntologyHttpFetcher() {}

    static DownloadedDocument fetchWithValidatedRedirects(
            URI uri, int timeoutMs, DirectAccessPolicy.NetworkRule rule) throws IOException {
        return fetchWithValidatedRedirects(
                uri, timeoutMs, rule, DEFAULT_MAX_REDIRECTS, MAX_DOCUMENT_BYTES);
    }

    static DownloadedDocument fetchWithValidatedRedirects(
            URI uri,
            int timeoutMs,
            DirectAccessPolicy.NetworkRule rule,
            int maxRedirects,
            int maxBytes) throws IOException {
        if (rule == null) {
            throw new IOException("No network policy rule available for '" + uri + "'");
        }
        return fetchWithValidatedRedirects(
                uri,
                timeoutMs,
                rule.allowedHosts(),
                rule::resolveValidatedAddresses,
                maxRedirects,
                maxBytes);
    }

    static DownloadedDocument fetchWithValidatedRedirects(
            URI uri,
            int timeoutMs,
            Set<String> allowedHosts,
            PinResolver pinResolver,
            int maxRedirects,
            int maxBytes) throws IOException {
        if (uri == null) {
            throw new IOException("Invalid remote ontology fetch target: null");
        }
        if (pinResolver == null) {
            throw new IOException("No address resolver available for '" + uri + "'");
        }
        int effectiveMaxRedirects = Math.max(0, maxRedirects);
        int effectiveTimeoutMs = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        URI current = uri;
        Set<URI> visited = new HashSet<>();
        visited.add(stripFragment(current));

        for (int hop = 0; hop <= effectiveMaxRedirects; hop++) {
            InetAddress[] pinnedAddresses = pinResolver.resolve(current);
            if (current.getHost() == null || pinnedAddresses == null
                    || pinnedAddresses.length == 0) {
                throw new IOException("Invalid remote ontology fetch target: " + current);
            }
            String scheme = current.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                throw new IOException("Unsupported remote ontology scheme: " + scheme);
            }
            Duration timeout = Duration.ofMillis(effectiveTimeoutMs);
            String expectedHost = current.getHost();
            InetAddress[] safeAddresses = pinnedAddresses.clone();

            OkHttpClient client = BASE_CLIENT.newBuilder()
                    .dns(host -> {
                        if (!host.equalsIgnoreCase(expectedHost)) {
                            throw new UnknownHostException(host);
                        }
                        return Arrays.asList(safeAddresses);
                    })
                    .connectTimeout(timeout)
                    .readTimeout(timeout)
                    .callTimeout(timeout)
                    .build();

            Request request = new Request.Builder()
                    .url(current.toASCIIString())
                    .header("Accept", RDF_ACCEPT_HEADER)
                    .header("User-Agent", "protege-mcp")
                    .get()
                    .build();

            try (Response response = client.newCall(request).execute()) {
                int code = response.code();
                if (isRedirectStatus(code)) {
                    if (hop >= effectiveMaxRedirects) {
                        throw new RedirectBlockedException(
                                "Too many HTTP redirects (>" + effectiveMaxRedirects
                                        + ") from '" + uri + "'");
                    }
                    String location = response.header("Location");
                    URI next = resolveAndValidateRedirectTarget(
                            uri, current, code, location, allowedHosts, visited);
                    log.info("protege-mcp: following HTTP {} redirect {} -> {}", code, current, next);
                    current = next;
                    continue;
                }
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code + " fetching '" + current + "'");
                }
                ResponseBody body = response.body();
                long contentLength = body == null ? 0L : body.contentLength();
                if (contentLength > maxBytes) {
                    throw new IOException(
                            "Remote ontology '" + current + "' exceeds maximum size ("
                                    + maxBytes + " bytes)");
                }
                byte[] bytes = body == null
                        ? new byte[0]
                        : readBounded(body.byteStream(), maxBytes, current);
                String contentType = response.header("Content-Type");
                return new DownloadedDocument(bytes, contentType, current);
            } finally {
                client.connectionPool().evictAll();
            }
        }
        throw new RedirectBlockedException(
                "Too many HTTP redirects (>" + effectiveMaxRedirects + ") from '" + uri + "'");
    }

    static URI resolveAndValidateRedirectTarget(
            URI initialUri,
            URI current,
            int code,
            String location,
            Set<String> allowedHosts,
            Set<URI> visited) throws RedirectBlockedException {
        if (location == null || location.isBlank()) {
            throw new RedirectBlockedException(
                    "HTTP redirect (" + code + ") from '" + current
                            + "' is missing a Location header");
        }
        final URI next;
        try {
            next = current.resolve(location.trim());
        } catch (IllegalArgumentException invalidLocation) {
            throw new RedirectBlockedException(
                    "HTTP redirect (" + code + ") from '" + current
                            + "' has an invalid Location header");
        }
        String nextScheme = next.getScheme();
        if (!"http".equalsIgnoreCase(nextScheme)
                && !"https".equalsIgnoreCase(nextScheme)) {
            throw new RedirectBlockedException(
                    "HTTP redirect from '" + current
                            + "' to unsupported scheme '" + nextScheme + "'");
        }
        if (next.getUserInfo() != null) {
            throw new RedirectBlockedException(
                    "HTTP redirect from '" + current
                            + "' with embedded userinfo is not permitted");
        }
        boolean startedHttps = initialUri != null && "https".equalsIgnoreCase(initialUri.getScheme());
        if (startedHttps && !"https".equalsIgnoreCase(nextScheme)) {
            throw new RedirectBlockedException(
                    "HTTP redirect downgrade from HTTPS '" + current
                            + "' to HTTP '" + next + "' is not permitted");
        }
        String currentHost = normalizeHost(current.getHost());
        String nextHost = normalizeHost(next.getHost());
        if (nextHost == null || nextHost.isBlank()) {
            throw new RedirectBlockedException(
                    "HTTP redirect from '" + current + "' is missing a target host");
        }
        boolean sameHost = nextHost.equals(currentHost);
        boolean allowlistedHost = DirectAccessPolicy.hostMatchesAllowlist(allowedHosts, nextHost);
        if (!sameHost && !allowlistedHost) {
            String message = "HTTP redirect from '" + current
                    + "' to unapproved host '" + nextHost + "' is not permitted";
            if (UiOntologyImportResolver.isPromptableRemoteImportIri(next.toASCIIString())) {
                throw new UnapprovedRedirectHostException(current, next, nextHost, message);
            }
            throw new RedirectBlockedException(message);
        }
        if (visited != null && !visited.add(stripFragment(next))) {
            throw new RedirectBlockedException(
                    "HTTP redirect loop detected at '" + next + "'");
        }
        return next;
    }

    private static boolean isRedirectStatus(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private static URI stripFragment(URI uri) {
        if (uri.getRawFragment() == null) {
            return uri;
        }
        String raw = uri.toASCIIString();
        int hash = raw.indexOf('#');
        return hash < 0 ? uri : URI.create(raw.substring(0, hash));
    }

    private static String normalizeHost(String host) {
        if (host == null) {
            return null;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        while (lower.endsWith(".")) {
            lower = lower.substring(0, lower.length() - 1);
        }
        return lower;
    }

    static FetchedDocument fetch(URI uri, int timeoutMs, DirectAccessPolicy.NetworkRule rule)
            throws IOException {
        if (rule == null) {
            throw new IOException("No network policy rule available for '" + uri + "'");
        }
        InetAddress[] addresses = rule.resolveValidatedAddresses(uri);
        return fetch(uri, timeoutMs, addresses, MAX_DOCUMENT_BYTES);
    }

    static FetchedDocument fetch(
            URI uri, int timeoutMs, InetAddress[] pinnedAddresses, int maxBytes)
            throws IOException {
        if (uri == null || uri.getHost() == null || pinnedAddresses == null
                || pinnedAddresses.length == 0) {
            throw new IOException("Invalid remote ontology fetch target: " + uri);
        }
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new IOException("Unsupported remote ontology scheme: " + scheme);
        }
        int effectiveTimeoutMs = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        Duration timeout = Duration.ofMillis(effectiveTimeoutMs);
        String expectedHost = uri.getHost();
        InetAddress[] safeAddresses = pinnedAddresses.clone();

        OkHttpClient client = BASE_CLIENT.newBuilder()
                .dns(host -> {
                    if (!host.equalsIgnoreCase(expectedHost)) {
                        throw new UnknownHostException(host);
                    }
                    return Arrays.asList(safeAddresses);
                })
                .connectTimeout(timeout)
                .readTimeout(timeout)
                .callTimeout(timeout)
                .build();

        Request request = new Request.Builder()
                .url(uri.toASCIIString())
                .get()
                .build();

        try (Response response = client.newCall(request).execute()) {
            int code = response.code();
            if (code >= 300 && code < 400) {
                throw new RedirectBlockedException(
                        "Unchecked HTTP redirect (" + code + ") from '" + uri + "' is not permitted");
            }
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " fetching '" + uri + "'");
            }
            ResponseBody body = response.body();
            long contentLength = body == null ? 0L : body.contentLength();
            if (contentLength > maxBytes) {
                throw new IOException(
                        "Remote ontology '" + uri + "' exceeds maximum size (" + maxBytes + " bytes)");
            }
            byte[] bytes = body == null
                    ? new byte[0]
                    : readBounded(body.byteStream(), maxBytes, uri);
            String contentType = response.header("Content-Type");
            return new FetchedDocument(bytes, contentType);
        } finally {
            client.connectionPool().evictAll();
        }
    }

    private static byte[] readBounded(InputStream in, int maxBytes, URI uri) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException(
                        "Remote ontology '" + uri + "' exceeds maximum size (" + maxBytes + " bytes)");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    static sealed class RedirectBlockedException extends IOException
            permits UnapprovedRedirectHostException {
        RedirectBlockedException(String message) {
            super(message);
        }
    }

    public static final class UnapprovedRedirectHostException extends RedirectBlockedException {
        private final URI sourceUri;
        private final URI targetUri;
        private final String targetHost;

        public UnapprovedRedirectHostException(
                URI sourceUri, URI targetUri, String targetHost, String message) {
            super(message);
            this.sourceUri = sourceUri;
            this.targetUri = targetUri;
            this.targetHost = targetHost;
        }

        public URI sourceUri() {
            return sourceUri;
        }

        public URI targetUri() {
            return targetUri;
        }

        public String targetHost() {
            return targetHost;
        }
    }
}
