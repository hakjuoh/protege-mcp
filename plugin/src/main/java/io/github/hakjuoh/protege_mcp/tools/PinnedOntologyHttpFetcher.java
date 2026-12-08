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
import java.util.List;
import java.util.concurrent.TimeUnit;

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
final class PinnedOntologyHttpFetcher {

    static final int MAX_DOCUMENT_BYTES = 64 * 1024 * 1024;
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

    private PinnedOntologyHttpFetcher() {}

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

    static final class RedirectBlockedException extends IOException {
        RedirectBlockedException(String message) {
            super(message);
        }
    }
}
