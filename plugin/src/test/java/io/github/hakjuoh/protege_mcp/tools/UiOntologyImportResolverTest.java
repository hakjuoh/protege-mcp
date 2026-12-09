package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.core.workspace.OfflineCatalog;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

class UiOntologyImportResolverTest {

    @Test
    void isPromptableRemoteImportIriRejectsLocalhostAndPrivateIps() {
        assertTrue(UiOntologyImportResolver.isPromptableRemoteImportIri(
                "http://www.opengis.net/ont/geosparql#"));
        assertTrue(UiOntologyImportResolver.isPromptableRemoteImportIri(
                "https://w3id.org/example/ont.ttl"));
        assertFalse(UiOntologyImportResolver.isPromptableRemoteImportIri(
                "http://localhost/ont.ttl"));
        assertFalse(UiOntologyImportResolver.isPromptableRemoteImportIri(
                "http://127.0.0.1:8080/ont.ttl"));
        assertFalse(UiOntologyImportResolver.isPromptableRemoteImportIri(
                "http://10.0.0.1/ont.ttl"));
        assertFalse(UiOntologyImportResolver.isPromptableRemoteImportIri(
                "http://169.254.169.254/latest/meta-data"));
        assertFalse(UiOntologyImportResolver.isPromptableRemoteImportIri(
                "http://user:pass@example.org/ont.ttl"));
        assertFalse(UiOntologyImportResolver.isPromptableRemoteImportIri(
                "file:///tmp/ont.ttl"));
    }

    @Test
    void findLocalMatchesAndMergeCatalogPreservesExistingEntriesAndUnblocksLoad(@TempDir Path dir)
            throws Exception {
        Path importsDir = Files.createDirectories(dir.resolve("imports"));
        Path geoFile = Files.writeString(importsDir.resolve("geosparql.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://www.opengis.net/ont/geosparql> a owl:Ontology ;
                    owl:versionIRI <http://www.opengis.net/ont/geosparql/1.1> .
                """);
        Path otherFile = Files.writeString(importsDir.resolve("other.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/other> a owl:Ontology .
                """);
        Files.createSymbolicLink(importsDir.resolve("symlink.ttl"), otherFile);

        Files.writeString(dir.resolve("catalog-v001.xml"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <catalog prefer="public" xmlns="urn:oasis:names:tc:entity:xmlns:xml:catalog">
                  <uri name="https://example.org/other" uri="imports/other.ttl"/>
                </catalog>
                """);

        Path root = Files.writeString(dir.resolve("era.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://data.europa.eu/949/> a owl:Ontology ;
                    owl:imports <http://www.opengis.net/ont/geosparql#> ,
                                <https://example.org/other> .
                """);

        OntologyDocumentLoader.UiLoadAttempt initial =
                OntologyDocumentLoader.tryFetchLocalForUi(root, List.of(), null);
        var blocked = assertInstanceOf(
                OntologyDocumentLoader.UiLoadAttempt.BlockedRemoteImports.class, initial);
        assertEquals(List.of("http://www.opengis.net/ont/geosparql#"), blocked.blockedImportIris());

        List<UiOntologyImportResolver.LocalImportMatch> matches =
                UiOntologyImportResolver.findLocalMatches(
                        root, blocked.governingPolicy(), blocked.blockedImportIris());
        assertEquals(1, matches.size());
        assertEquals(geoFile.toAbsolutePath().normalize(), matches.get(0).localFile());

        Path catalogPath = UiOntologyImportResolver.mergeLocalMatchesIntoCatalog(root, matches);
        OfflineCatalog.Document catalog = OfflineCatalog.read(catalogPath);
        assertTrue(catalog.entries().stream()
                .anyMatch(e -> "https://example.org/other".equals(e.name())),
                "existing catalog entry must be preserved");
        assertTrue(catalog.entries().stream()
                .anyMatch(e -> "http://www.opengis.net/ont/geosparql#".equals(e.name())));

        OntologyDocumentLoader.UiLoadAttempt afterCatalog =
                OntologyDocumentLoader.tryFetchLocalForUi(root, List.of(), null);
        assertInstanceOf(OntologyDocumentLoader.UiLoadAttempt.Loaded.class, afterCatalog);
    }

    @Test
    void allowRemoteHostsInPolicyCreatesNewValidPolicyAndUpdatesExisting(@TempDir Path dir)
            throws Exception {
        Path root = Files.writeString(dir.resolve("era.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://data.europa.eu/949/> a owl:Ontology ;
                    owl:imports <http://www.opengis.net/ont/geosparql#> .
                """);

        UiOntologyImportResolver.PolicyUpdateResult created =
                UiOntologyImportResolver.allowRemoteHostsInPolicy(
                        root,
                        "http://data.europa.eu/949/",
                        ProjectPolicy.notFound(),
                        List.of("http://www.opengis.net/ont/geosparql#"),
                        List.of("HermiT"),
                        "HermiT");
        assertTrue(created.createdNewPolicy());
        assertTrue(Files.isRegularFile(created.policyPath()));
        assertTrue(Files.isRegularFile(dir.resolve("ro-crate-metadata.json")));
        assertTrue(created.policy().valid());
        assertEquals("allow",
                ((Map<?, ?>) created.policy().effective().get("imports")).get("network"));
        assertEquals(List.of("www.opengis.net"),
                ((Map<?, ?>) created.policy().effective().get("network")).get("allowed_hosts"));

        UiOntologyImportResolver.PolicyUpdateResult updated =
                UiOntologyImportResolver.allowRemoteHostsInPolicy(
                        root,
                        "http://data.europa.eu/949/",
                        created.policy(),
                        List.of("https://xmlns.com/foaf/0.1/"),
                        List.of("HermiT"),
                        "HermiT");
        assertFalse(updated.createdNewPolicy());
        assertTrue(updated.policy().valid());
        assertEquals(List.of("www.opengis.net", "xmlns.com"),
                ((Map<?, ?>) updated.policy().effective().get("network")).get("allowed_hosts"));
    }

    @Test
    void downloadAndCatalogRemoteImportsValidatesOwlAndWritesCatalog(@TempDir Path dir)
            throws Exception {
        Path root = Files.writeString(dir.resolve("era.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://data.europa.eu/949/> a owl:Ontology ;
                    owl:imports <http://www.opengis.net/ont/geosparql#> .
                """);

        UiOntologyImportResolver.PolicyUpdateResult policyUpdate =
                UiOntologyImportResolver.allowRemoteHostsInPolicy(
                        root,
                        "http://data.europa.eu/949/",
                        ProjectPolicy.notFound(),
                        List.of("http://www.opengis.net/ont/geosparql#"),
                        List.of(),
                        null);

        byte[] invalidHtml = "<html><body>Not an ontology</body></html>"
                .getBytes(StandardCharsets.UTF_8);
        IOException parseError = assertThrows(
                IOException.class,
                () -> UiOntologyImportResolver.downloadAndCatalogRemoteImports(
                        root,
                        policyUpdate.policy(),
                        List.of("http://www.opengis.net/ont/geosparql#"),
                        5_000,
                        (uri, timeoutMs, rule) -> new PinnedOntologyHttpFetcher.DownloadedDocument(
                                invalidHtml, "text/html", uri)));
        assertTrue(parseError.getMessage().contains("not a valid OWL/RDF ontology"),
                parseError.getMessage());
        assertFalse(Files.exists(dir.resolve("catalog-v001.xml")));
        assertTrue(Files.isRegularFile(policyUpdate.policyPath()),
                "project.yaml must remain after download failure");

        byte[] validTurtle = """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://www.opengis.net/ont/geosparql> a owl:Ontology .
                """.getBytes(StandardCharsets.UTF_8);
        UiOntologyImportResolver.DownloadResult result =
                UiOntologyImportResolver.downloadAndCatalogRemoteImports(
                        root,
                        policyUpdate.policy(),
                        List.of("http://www.opengis.net/ont/geosparql#"),
                        5_000,
                        (uri, timeoutMs, rule) -> new PinnedOntologyHttpFetcher.DownloadedDocument(
                                validTurtle,
                                "text/turtle",
                                URI.create("https://www.opengis.net/ont/geosparql.ttl")));
        assertEquals(1, result.downloads().size());
        assertTrue(Files.isRegularFile(result.downloads().get(0).localFile()));
        assertTrue(result.downloads().get(0).localFile().getFileName().toString().endsWith(".ttl"));
        assertTrue(Files.isRegularFile(result.catalogPath()));

        OntologyDocumentLoader.UiLoadAttempt afterDownload =
                OntologyDocumentLoader.tryFetchLocalForUi(root, List.of(), policyUpdate.policy());
        assertInstanceOf(OntologyDocumentLoader.UiLoadAttempt.Loaded.class, afterDownload);
    }

    @Test
    void wildcardHostHelpersAndAllowHostPatternsInPolicy(@TempDir Path dir) throws Exception {
        assertEquals("*.opengis.net",
                UiOntologyImportResolver.wildcardHostPattern("www.opengis.net"));
        assertEquals("*.opengis.net",
                UiOntologyImportResolver.wildcardHostPattern("opengis.net"));
        assertEquals(null, UiOntologyImportResolver.wildcardHostPattern("localhost"));
        assertEquals(null, UiOntologyImportResolver.wildcardHostPattern("127.0.0.1"));

        assertTrue(UiOntologyImportResolver.isValidAllowedHostPattern("*.opengis.net"));
        assertTrue(UiOntologyImportResolver.isValidAllowedHostPattern("*"));
        assertFalse(UiOntologyImportResolver.isValidAllowedHostPattern("*.com"));
        assertFalse(UiOntologyImportResolver.isValidAllowedHostPattern("*.*.opengis.net"));
        assertFalse(UiOntologyImportResolver.isValidAllowedHostPattern("*.localhost"));

        Path root = Files.writeString(dir.resolve("era.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://data.europa.eu/949/> a owl:Ontology ;
                    owl:imports <http://www.opengis.net/ont/geosparql#> .
                """);

        UiOntologyImportResolver.PolicyUpdateResult wildcardResult =
                UiOntologyImportResolver.allowHostPatternsInPolicy(
                        root,
                        "http://data.europa.eu/949/",
                        ProjectPolicy.notFound(),
                        List.of("*.opengis.net"),
                        List.of(),
                        null);
        assertTrue(wildcardResult.policy().valid());
        assertEquals(List.of("*.opengis.net"),
                ((Map<?, ?>) wildcardResult.policy().effective().get("network")).get("allowed_hosts"));

        UiOntologyImportResolver.PolicyUpdateResult starResult =
                UiOntologyImportResolver.allowHostPatternsInPolicy(
                        root,
                        "http://data.europa.eu/949/",
                        wildcardResult.policy(),
                        List.of("*"),
                        List.of(),
                        null);
        assertTrue(starResult.policy().valid());
        assertEquals(List.of("*.opengis.net", "*"),
                ((Map<?, ?>) starResult.policy().effective().get("network")).get("allowed_hosts"));
    }

    @Test
    void downloadBestEffortPersistsValidImportsAndTolerantLoaderOpensWithoutFailedOnes(
            @TempDir Path dir) throws Exception {
        Path root = Files.writeString(dir.resolve("music.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://purl.org/ontology/mo/> a owl:Ontology ;
                    owl:imports <http://www.w3.org/2006/time> ,
                                <http://purl.org/NET/c4dm/event.owl> ,
                                <http://purl.org/NET/c4dm/keys.owl> .
                """);

        UiOntologyImportResolver.PolicyUpdateResult policyUpdate =
                UiOntologyImportResolver.allowHostPatternsInPolicy(
                        root,
                        "http://purl.org/ontology/mo/",
                        ProjectPolicy.notFound(),
                        List.of("www.w3.org", "purl.org"),
                        List.of(),
                        null);

        byte[] timeTurtle = """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://www.w3.org/2006/time> a owl:Ontology .
                """.getBytes(StandardCharsets.UTF_8);

        java.util.concurrent.atomic.AtomicInteger fetchCount =
                new java.util.concurrent.atomic.AtomicInteger();

        // Import 1 succeeds, Import 2 throws UnapprovedRedirectHostException -> import 1 must be flushed
        assertThrows(
                PinnedOntologyHttpFetcher.UnapprovedRedirectHostException.class,
                () -> UiOntologyImportResolver.downloadAndCatalogRemoteImportsBestEffort(
                        root,
                        policyUpdate.policy(),
                        List.of(
                                "http://www.w3.org/2006/time",
                                "http://purl.org/NET/c4dm/event.owl",
                                "http://purl.org/NET/c4dm/keys.owl"),
                        5_000,
                        (uri, timeout, rule) -> {
                            fetchCount.incrementAndGet();
                            if ("www.w3.org".equals(uri.getHost())) {
                                return new PinnedOntologyHttpFetcher.DownloadedDocument(
                                        timeTurtle, "text/turtle", uri);
                            }
                            throw new PinnedOntologyHttpFetcher.UnapprovedRedirectHostException(
                                    uri,
                                    URI.create("http://motools.sourceforge.net/event/"),
                                    "motools.sourceforge.net",
                                    "unapproved redirect");
                        }));
        assertTrue(Files.isRegularFile(dir.resolve("catalog-v001.xml")));
        assertEquals(2, fetchCount.get());

        // Retry with Import 2 succeeding and Import 3 failing 404: Import 1 is skipped (cached in catalog)
        byte[] eventTurtle = """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://purl.org/NET/c4dm/event.owl> a owl:Ontology .
                """.getBytes(StandardCharsets.UTF_8);
        UiOntologyImportResolver.BatchDownloadResult batch =
                UiOntologyImportResolver.downloadAndCatalogRemoteImportsBestEffort(
                        root,
                        policyUpdate.policy(),
                        List.of(
                                "http://www.w3.org/2006/time",
                                "http://purl.org/NET/c4dm/event.owl",
                                "http://purl.org/NET/c4dm/keys.owl"),
                        5_000,
                        (uri, timeout, rule) -> {
                            fetchCount.incrementAndGet();
                            if ("www.w3.org".equals(uri.getHost())) {
                                throw new AssertionError("already cataloged import must not be re-fetched");
                            }
                            if (uri.toString().endsWith("event.owl")) {
                                return new PinnedOntologyHttpFetcher.DownloadedDocument(
                                        eventTurtle, "text/turtle", uri);
                            }
                            throw new IOException("HTTP 404 fetching keys.owl");
                        });
        assertTrue(batch.hasFailures());
        assertEquals(1, batch.downloads().size());
        assertEquals(1, batch.failures().size());
        assertEquals("http://purl.org/NET/c4dm/keys.owl", batch.failures().get(0).importIri());
        assertEquals(4, fetchCount.get());

        OntologyDocumentLoader.LoadedDocument tolerant =
                OntologyDocumentLoader.fetchLocalForUiToleratingFailedRemoteImports(
                        root, List.of(), policyUpdate.policy());
        assertEquals(List.of("http://purl.org/NET/c4dm/keys.owl"), tolerant.unresolvedImports);
    }

    @Test
    void downloadBestEffortReportsProgressAndSupportsCancellation(@TempDir Path dir)
            throws Exception {
        Path root = Files.writeString(dir.resolve("music.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://purl.org/ontology/mo/> a owl:Ontology ;
                    owl:imports <http://www.w3.org/2006/time> ,
                                <http://xmlns.com/foaf/0.1/> .
                """);

        UiOntologyImportResolver.PolicyUpdateResult policyUpdate =
                UiOntologyImportResolver.allowHostPatternsInPolicy(
                        root,
                        "http://purl.org/ontology/mo/",
                        ProjectPolicy.notFound(),
                        List.of("www.w3.org", "xmlns.com"),
                        List.of(),
                        null);

        byte[] turtle = """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://www.w3.org/2006/time> a owl:Ontology .
                """.getBytes(StandardCharsets.UTF_8);

        List<String> progressEvents = new java.util.ArrayList<>();
        UiOntologyImportResolver.BatchDownloadResult result =
                UiOntologyImportResolver.downloadAndCatalogRemoteImportsBestEffort(
                        root,
                        policyUpdate.policy(),
                        List.of("http://www.w3.org/2006/time", "http://xmlns.com/foaf/0.1/"),
                        5_000,
                        (uri, timeout, rule) -> new PinnedOntologyHttpFetcher.DownloadedDocument(
                                turtle, "text/turtle", uri),
                        (completed, total, msg) -> progressEvents.add(
                                completed + "/" + total + ":" + msg.lines().findFirst().orElse("")),
                        () -> false);
        assertEquals(2, result.downloads().size());
        assertTrue(progressEvents.stream().anyMatch(e -> e.startsWith("0/2:Downloading import:")));
        assertTrue(progressEvents.stream().anyMatch(e -> e.startsWith("1/2:Downloading import:")));
        assertTrue(progressEvents.stream().anyMatch(e -> e.startsWith("2/2:Saving downloaded import(s)")));

        java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        assertThrows(
                java.util.concurrent.CancellationException.class,
                () -> UiOntologyImportResolver.downloadAndCatalogRemoteImportsBestEffort(
                        root,
                        policyUpdate.policy(),
                        List.of("https://example.org/a.ttl", "https://example.org/b.ttl"),
                        5_000,
                        (uri, timeout, rule) -> {
                            cancelled.set(true);
                            return new PinnedOntologyHttpFetcher.DownloadedDocument(
                                    turtle, "text/turtle", uri);
                        },
                        null,
                        cancelled::get));
    }

    @Test
    void tryFetchLocalForUiResolvesParentRelativeCatalogImportsWithoutPolicy(@TempDir Path dir)
            throws Exception {
        Path coreDir = Files.createDirectories(dir.resolve("core"));
        Path biopharmaDir = Files.createDirectories(dir.resolve("biopharma"));
        Files.writeString(coreDir.resolve("Core.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/core/Core/> a owl:Ontology .
                """);
        Path equipment = Files.writeString(biopharmaDir.resolve("Equipment.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/biopharma/Equipment/> a owl:Ontology ;
                    owl:imports <https://example.org/core/Core/> .
                """);
        Files.writeString(biopharmaDir.resolve("catalog-v001.xml"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <catalog xmlns="urn:oasis:names:tc:entity:xmlns:xml:catalog">
                  <uri name="https://example.org/core/Core/" uri="../core/Core.ttl"/>
                </catalog>
                """);

        OntologyDocumentLoader.UiLoadAttempt attempt =
                OntologyDocumentLoader.tryFetchLocalForUi(equipment, List.of(), null);
        assertTrue(attempt instanceof OntologyDocumentLoader.UiLoadAttempt.Loaded,
                () -> "expected parent-relative catalog import to load cleanly without policy: "
                        + attempt);
        OntologyDocumentLoader.LoadedDocument loaded =
                ((OntologyDocumentLoader.UiLoadAttempt.Loaded) attempt).document();
        assertEquals(0, loaded.unresolvedImports().size());
        assertEquals(1, loaded.resolvedImportCount());
    }
}
