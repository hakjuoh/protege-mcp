package io.github.hakjuoh.protege_mcp.external;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

/** An OntoPortal inspection makes three requests, so its aggregate retry count can reach 6. */
class ProviderCacheRetriesTest {

    @Test
    void cacheRoundTripsTheMaximumAggregateRetryCount() throws Exception {
        ProviderResult result = ProviderResult.create("provider", "ontoportal", "chebi",
                "http://www.ebi.ac.uk/chebi", "http://purl.obolibrary.org/obo/CHEBI_22918", "class",
                List.of(new ProviderResult.LocalizedText("alkane", "en")), List.of(), List.of(), null,
                "OntoPortal", "exact label", 1.0, "2026-07", Instant.parse("2026-07-01T00:00:00Z"),
                URI.create("https://example.org/ontologies/CHEBI/classes/CHEBI_22918"),
                ProviderResult.MAX_RESULT_RETRIES, false, null);

        assertEquals(6, ProviderResult.MAX_RESULT_RETRIES);
        assertEquals(6, ProviderCacheCodec.decodeResult(ProviderCacheCodec.encodeResult(result)).retries());
    }
}
