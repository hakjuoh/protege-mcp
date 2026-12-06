package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

class PinnedOntologyHttpFetcherTest {

    @Test
    void sameProtocolHttpRedirectsAreRefusedWithoutFollowing() throws Exception {
        AtomicInteger targetHits = new AtomicInteger();
        HttpServer targetServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        targetServer.createContext("/secret.ttl", exchange -> {
            targetHits.incrementAndGet();
            byte[] body = "<http://example.org/S> a <http://www.w3.org/2002/07/owl#Class> .\n"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        targetServer.start();

        HttpServer redirectServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        redirectServer.createContext("/ont.ttl", exchange -> {
            exchange.getResponseHeaders().set(
                    "Location",
                    "http://127.0.0.1:" + targetServer.getAddress().getPort() + "/secret.ttl");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        redirectServer.start();

        try {
            URI uri = URI.create(
                    "http://public.example:" + redirectServer.getAddress().getPort() + "/ont.ttl");
            InetAddress[] pinned = new InetAddress[] {
                InetAddress.getByAddress("public.example", new byte[] {127, 0, 0, 1})
            };
            IOException ex = assertThrows(
                    IOException.class,
                    () -> PinnedOntologyHttpFetcher.fetch(uri, 5_000, pinned, 1024 * 1024));
            assertTrue(ex.getMessage().contains("redirect"), ex.getMessage());
            assertEquals(0, targetHits.get(), "redirect target must receive zero requests");
        } finally {
            redirectServer.stop(0);
            targetServer.stop(0);
        }
    }

    @Test
    void usesPinnedAddressesAndEnforcesMaxBodyBytes() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok.ttl", exchange -> {
            hits.incrementAndGet();
            byte[] body = "Ontology(<http://example.org/ok>)\n".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/owl-functional");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/large.ttl", exchange -> {
            byte[] body = new byte[4096];
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            // Unresolvable hostname succeeds ONLY because the fetcher uses the pinned address.
            InetAddress[] pinned = new InetAddress[] {
                InetAddress.getByAddress("unresolvable.invalid", new byte[] {127, 0, 0, 1})
            };
            URI okUri = URI.create(
                    "http://unresolvable.invalid:" + server.getAddress().getPort() + "/ok.ttl");
            PinnedOntologyHttpFetcher.FetchedDocument fetched =
                    PinnedOntologyHttpFetcher.fetch(okUri, 5_000, pinned, 1024);
            assertEquals(1, hits.get());
            assertEquals("Ontology(<http://example.org/ok>)\n",
                    new String(fetched.bytes(), StandardCharsets.UTF_8));

            URI largeUri = URI.create(
                    "http://unresolvable.invalid:" + server.getAddress().getPort() + "/large.ttl");
            IOException tooLarge = assertThrows(
                    IOException.class,
                    () -> PinnedOntologyHttpFetcher.fetch(largeUri, 5_000, pinned, 1024));
            assertTrue(tooLarge.getMessage().contains("exceeds maximum size"), tooLarge.getMessage());
        } finally {
            server.stop(0);
        }
    }
}
