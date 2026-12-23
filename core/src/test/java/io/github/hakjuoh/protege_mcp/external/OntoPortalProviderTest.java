package io.github.hakjuoh.protege_mcp.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;

class OntoPortalProviderTest {

    private static final Instant FETCHED = Instant.parse("2026-07-20T01:00:00Z");

    @Test
    void rejectsMalformedDuplicateKeyAndOverTokenCountJson() {
        OntoPortalProvider provider = new OntoPortalProvider();
        ProviderSearchRequest request = new ProviderSearchRequest(
                "bioportal", "cell", List.of("go"), "en", 10, null);

        ProviderFailure malformed = assertThrows(ProviderFailure.class,
                () -> provider.search(request, r -> response("/search", "{not-json")));
        assertEquals("provider_response_invalid", malformed.code());
        assertNull(malformed.getCause());

        ProviderFailure duplicate = assertThrows(ProviderFailure.class,
                () -> provider.search(request, r -> response("/search",
                        "{\"totalCount\":0,\"totalCount\":0}")));
        assertEquals("provider_response_invalid", duplicate.code());
        assertNull(duplicate.getCause());

        String amplified = "{\"totalCount\":0,\"page\":1,\"pageCount\":0,\"collection\":["
                + "0,".repeat(ProviderJson.MAX_JSON_TOKENS + 1) + "0]}";
        ProviderFailure overTokens = assertThrows(ProviderFailure.class,
                () -> provider.search(request, r -> response("/search", amplified)));
        assertEquals("provider_response_invalid", overTokens.code());
        assertNull(overTokens.getCause());
    }

    @Test
    void rejectsTamperedWrongRequestAndDuplicateSeenDigestCursors() throws Exception {
        OntoPortalProvider provider = new OntoPortalProvider();
        ProviderSearchRequest pageOneRequest = new ProviderSearchRequest(
                "bioportal", "cell", List.of("go"), "en", 1, null);
        ProviderPage first = provider.search(pageOneRequest, r -> response("/search", """
                {"totalCount":2,"page":1,"pageCount":2,"nextPage":2,"collection":[{
                  "@id":"https://example.org/GO_1",
                  "prefLabel":"Cell",
                  "@type":"http://www.w3.org/2002/07/owl#Class",
                  "links":{"ontology":"https://data.bioontology.org/ontologies/GO"}
                }]}
                """));
        assertTrue(first.continuation().startsWith("v1.2."));

        ProviderFailure wrongRequest = assertThrows(ProviderFailure.class,
                () -> provider.search(new ProviderSearchRequest(
                                "bioportal", "other", List.of("go"), "en", 1, first.continuation()),
                        r -> { throw new AssertionError("rebound cursor must fail before I/O"); }));
        assertEquals("provider_cursor_invalid", wrongRequest.code());

        ProviderFailure tamperedPosition = assertThrows(ProviderFailure.class,
                () -> provider.search(new ProviderSearchRequest(
                                "bioportal", "cell", List.of("go"), "en", 1,
                                first.continuation().replaceFirst("^v1\\.2\\.", "v1.0.")),
                        r -> { throw new AssertionError("zero page cursor must fail before I/O"); }));
        assertEquals("provider_cursor_invalid", tamperedPosition.code());

        // Construct a cursor with the same 32-byte seen digest packed twice.
        String[] parts = first.continuation().split("\\.", -1);
        byte[] oneSeen = Base64.getUrlDecoder().decode(parts[3]);
        assertEquals(ProviderCursor.DIGEST_BYTES, oneSeen.length);
        byte[] duplicated = new byte[oneSeen.length * 2];
        System.arraycopy(oneSeen, 0, duplicated, 0, oneSeen.length);
        System.arraycopy(oneSeen, 0, duplicated, oneSeen.length, oneSeen.length);
        String duplicateSeenCursor = parts[0] + "." + parts[1] + "." + parts[2] + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(duplicated);

        ProviderFailure duplicateSeen = assertThrows(ProviderFailure.class,
                () -> provider.search(new ProviderSearchRequest(
                                "bioportal", "cell", List.of("go"), "en", 1, duplicateSeenCursor),
                        r -> { throw new AssertionError("duplicate seen digest must fail before I/O"); }));
        assertEquals("provider_cursor_invalid", duplicateSeen.code());
    }

    @Test
    void rejectsInconsistentPaginationMetadata() {
        OntoPortalProvider provider = new OntoPortalProvider();
        ProviderSearchRequest request = new ProviderSearchRequest(
                "bioportal", "cell", List.of("go"), "en", 5, null);

        ProviderFailure wrongPage = assertThrows(ProviderFailure.class,
                () -> provider.search(request, r -> response("/search",
                        "{\"totalCount\":1,\"page\":2,\"pageCount\":2,\"collection\":[]}")));
        assertEquals("provider_response_invalid", wrongPage.code());

        ProviderFailure pageCountMismatch = assertThrows(ProviderFailure.class,
                () -> provider.search(request, r -> response("/search",
                        "{\"totalCount\":0,\"page\":1,\"pageCount\":1,\"collection\":[]}")));
        assertEquals("provider_response_invalid", pageCountMismatch.code());

        ProviderFailure badNextPage = assertThrows(ProviderFailure.class,
                () -> provider.search(request, r -> response("/search", """
                        {"totalCount":2,"page":1,"pageCount":2,"nextPage":3,"collection":[{
                          "@id":"https://example.org/GO_1","prefLabel":"Cell",
                          "links":{"ontology":"https://data.bioontology.org/ontologies/GO"}
                        }]}
                        """)));
        assertEquals("provider_response_invalid", badNextPage.code());
    }

    @Test
    void inspectPreservesOntoPortalOffsetAndLocalTimestampDialects() throws Exception {
        OntoPortalProvider provider = new OntoPortalProvider();
        ProviderTransport transport = request -> {
            if (request.relativePath().endsWith("/latest_submission")) {
                return response(request.relativePath(), """
                        {"version":"2026-07","uri":"https://example.org/go.owl",
                         "released":"2026-07-20T03:00:00+02:00",
                         "links":{"ontology":"https://data.bioontology.org/ontologies/GO"}}
                        """);
            }
            if (request.relativePath().equals("/ontologies/GO")) {
                return response(request.relativePath(),
                        "{\"acronym\":\"GO\",\"name\":\"Gene Ontology\"}");
            }
            return response(request.relativePath(), """
                    {"@id":"https://example.org/GO_1","prefLabel":"Cell",
                     "@type":"http://www.w3.org/2002/07/owl#Class","obsolete":false}
                    """);
        };

        ProviderResult result = provider.inspect(new ProviderInspectRequest(
                "bioportal", "go", "https://example.org/GO_1", "en"), transport);
        assertEquals(Instant.parse("2026-07-20T01:00:00Z"), result.providerTimestamp());
    }

    private static ProviderResponse response(String path, String body) {
        return new ProviderResponse(body.getBytes(StandardCharsets.UTF_8),
                URI.create("https://data.bioontology.org" + path), FETCHED, 0);
    }
}
