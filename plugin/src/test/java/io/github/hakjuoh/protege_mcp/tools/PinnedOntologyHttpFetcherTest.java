package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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

    @Test
    void fetchWithValidatedRedirectsSendsRdfAcceptAndFollowsSameHostRedirect() throws Exception {
        AtomicReference<String> seenAccept = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ont", exchange -> {
            exchange.getResponseHeaders().set("Location", "/ont.ttl");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/ont.ttl", exchange -> {
            seenAccept.set(exchange.getRequestHeaders().getFirst("Accept"));
            byte[] body = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n<http://example.org/o> a owl:Ontology .\n"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/turtle");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            InetAddress[] pinned = new InetAddress[] {
                InetAddress.getByAddress("public.example", new byte[] {127, 0, 0, 1})
            };
            URI startUri = URI.create(
                    "http://public.example:" + server.getAddress().getPort() + "/ont");
            PinnedOntologyHttpFetcher.DownloadedDocument doc =
                    PinnedOntologyHttpFetcher.fetchWithValidatedRedirects(
                            startUri, 5_000, Set.of(), u -> pinned, 5, 1024 * 1024);
            assertTrue(seenAccept.get() != null && seenAccept.get().contains("text/turtle"));
            assertTrue(doc.finalUri().toString().endsWith("/ont.ttl"));
            assertTrue(new String(doc.bytes(), StandardCharsets.UTF_8).contains("owl:Ontology"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void fetchWithValidatedRedirectsFollowsAllowlistedHostAndBlocksUnapprovedHost()
            throws Exception {
        AtomicInteger unapprovedHits = new AtomicInteger();
        HttpServer targetServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        targetServer.createContext("/allowed.ttl", exchange -> {
            byte[] body = "Ontology(<http://example.org/allowed>)\n"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        targetServer.createContext("/evil.ttl", exchange -> {
            unapprovedHits.incrementAndGet();
            byte[] body = "Ontology(<http://example.org/evil>)\n"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        targetServer.start();

        HttpServer redirectServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        redirectServer.createContext("/to-allowed", exchange -> {
            exchange.getResponseHeaders().set("Location",
                    "http://mirror.example:" + targetServer.getAddress().getPort() + "/allowed.ttl");
            exchange.sendResponseHeaders(301, -1);
            exchange.close();
        });
        redirectServer.createContext("/to-evil", exchange -> {
            exchange.getResponseHeaders().set("Location",
                    "http://evil.example:" + targetServer.getAddress().getPort() + "/evil.ttl");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        redirectServer.start();

        try {
            InetAddress[] publicPinned = new InetAddress[] {
                InetAddress.getByAddress("public.example", new byte[] {127, 0, 0, 1})
            };
            InetAddress[] mirrorPinned = new InetAddress[] {
                InetAddress.getByAddress("mirror.example", new byte[] {127, 0, 0, 1})
            };
            PinnedOntologyHttpFetcher.PinResolver resolver = u -> switch (u.getHost()) {
                case "public.example" -> publicPinned;
                case "mirror.example" -> mirrorPinned;
                default -> throw new AssertionError("unexpected host lookup: " + u.getHost());
            };

            URI allowedStart = URI.create(
                    "http://public.example:" + redirectServer.getAddress().getPort() + "/to-allowed");
            PinnedOntologyHttpFetcher.DownloadedDocument doc =
                    PinnedOntologyHttpFetcher.fetchWithValidatedRedirects(
                            allowedStart,
                            5_000,
                            Set.of("public.example", "mirror.example"),
                            resolver,
                            5,
                            1024 * 1024);
            assertEquals("mirror.example", doc.finalUri().getHost());

            URI evilStart = URI.create(
                    "http://public.example:" + redirectServer.getAddress().getPort() + "/to-evil");
            PinnedOntologyHttpFetcher.RedirectBlockedException blocked = assertThrows(
                    PinnedOntologyHttpFetcher.RedirectBlockedException.class,
                    () -> PinnedOntologyHttpFetcher.fetchWithValidatedRedirects(
                            evilStart,
                            5_000,
                            Set.of("public.example", "mirror.example"),
                            resolver,
                            5,
                            1024 * 1024));
            assertTrue(blocked.getMessage().contains("unapproved host"), blocked.getMessage());
            var unapprovedEx = org.junit.jupiter.api.Assertions.assertInstanceOf(
                    PinnedOntologyHttpFetcher.UnapprovedRedirectHostException.class, blocked);
            assertEquals("evil.example", unapprovedEx.targetHost());
            assertEquals(0, unapprovedHits.get(), "unapproved host must receive zero requests");

            PinnedOntologyHttpFetcher.DownloadedDocument starDoc =
                    PinnedOntologyHttpFetcher.fetchWithValidatedRedirects(
                            allowedStart,
                            5_000,
                            Set.of("*"),
                            resolver,
                            5,
                            1024 * 1024);
            assertEquals("mirror.example", starDoc.finalUri().getHost());
        } finally {
            redirectServer.stop(0);
            targetServer.stop(0);
        }
    }

    @Test
    void fetchWithValidatedRedirectsFollowsSubdomainWildcardRedirect() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ont/geosparql", exchange -> {
            exchange.getResponseHeaders().set("Location",
                    "http://defs.opengis.net:" + server.getAddress().getPort() + "/defs.ttl");
            exchange.sendResponseHeaders(303, -1);
            exchange.close();
        });
        server.createContext("/defs.ttl", exchange -> {
            byte[] body = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n<http://www.opengis.net/ont/geosparql> a owl:Ontology .\n"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/turtle");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            InetAddress[] wwwPinned = new InetAddress[] {
                InetAddress.getByAddress("www.opengis.net", new byte[] {127, 0, 0, 1})
            };
            InetAddress[] defsPinned = new InetAddress[] {
                InetAddress.getByAddress("defs.opengis.net", new byte[] {127, 0, 0, 1})
            };
            PinnedOntologyHttpFetcher.PinResolver resolver = u -> switch (u.getHost()) {
                case "www.opengis.net" -> wwwPinned;
                case "defs.opengis.net" -> defsPinned;
                default -> throw new AssertionError("unexpected host: " + u.getHost());
            };
            URI start = URI.create(
                    "http://www.opengis.net:" + server.getAddress().getPort() + "/ont/geosparql");
            PinnedOntologyHttpFetcher.DownloadedDocument doc =
                    PinnedOntologyHttpFetcher.fetchWithValidatedRedirects(
                            start, 5_000, Set.of("*.opengis.net"), resolver, 5, 1024 * 1024);
            assertEquals("defs.opengis.net", doc.finalUri().getHost());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void fetchWithValidatedRedirectsBlocksLoopsAndMaxHops() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/a", exchange -> {
            exchange.getResponseHeaders().set("Location", "/b");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/b", exchange -> {
            exchange.getResponseHeaders().set("Location", "/a");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();

        try {
            InetAddress[] pinned = new InetAddress[] {
                InetAddress.getByAddress("public.example", new byte[] {127, 0, 0, 1})
            };
            URI start = URI.create(
                    "http://public.example:" + server.getAddress().getPort() + "/a");
            PinnedOntologyHttpFetcher.RedirectBlockedException loop = assertThrows(
                    PinnedOntologyHttpFetcher.RedirectBlockedException.class,
                    () -> PinnedOntologyHttpFetcher.fetchWithValidatedRedirects(
                            start, 5_000, Set.of(), u -> pinned, 5, 1024 * 1024));
            assertTrue(loop.getMessage().contains("loop"), loop.getMessage());

            PinnedOntologyHttpFetcher.RedirectBlockedException tooMany = assertThrows(
                    PinnedOntologyHttpFetcher.RedirectBlockedException.class,
                    () -> PinnedOntologyHttpFetcher.fetchWithValidatedRedirects(
                            start, 5_000, Set.of(), u -> pinned, 1, 1024 * 1024));
            assertTrue(tooMany.getMessage().contains("Too many"), tooMany.getMessage());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void resolveAndValidateRedirectTargetAllowsHttpToHttpsToHttpButBlocksHttpsInitialDowngrade()
            throws Exception {
        Set<URI> visited = new java.util.HashSet<>();
        URI initialHttp = URI.create("http://purl.org/NET/c4dm/event.owl");
        visited.add(initialHttp);

        URI hop1 = PinnedOntologyHttpFetcher.resolveAndValidateRedirectTarget(
                initialHttp,
                initialHttp,
                301,
                "https://purl.archive.org/NET/c4dm/event.owl",
                Set.of("purl.org", "purl.archive.org", "motools.sourceforge.net"),
                visited);
        assertEquals("https", hop1.getScheme());

        URI hop2 = PinnedOntologyHttpFetcher.resolveAndValidateRedirectTarget(
                initialHttp,
                hop1,
                302,
                "http://motools.sourceforge.net/event/",
                Set.of("purl.org", "purl.archive.org", "motools.sourceforge.net"),
                visited);
        assertEquals("http", hop2.getScheme());
        assertEquals("motools.sourceforge.net", hop2.getHost());

        URI initialHttps = URI.create("https://secure.example/ont.ttl");
        PinnedOntologyHttpFetcher.RedirectBlockedException downgrade = assertThrows(
                PinnedOntologyHttpFetcher.RedirectBlockedException.class,
                () -> PinnedOntologyHttpFetcher.resolveAndValidateRedirectTarget(
                        initialHttps,
                        initialHttps,
                        302,
                        "http://secure.example/ont.ttl",
                        Set.of("secure.example"),
                        new java.util.HashSet<>()));
        assertTrue(downgrade.getMessage().contains("downgrade"), downgrade.getMessage());
    }
}
