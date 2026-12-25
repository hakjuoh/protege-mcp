package io.github.hakjuoh.protege_mcp.core.crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;

class SessionQcCacheTest {

    private static final String ONT = "https://example.org/ont/main";

    @Test
    void lookupReturnsAbsentFreshAndPerAxisStaleReasons(@TempDir Path temp) {
        SessionQcCache cache = new SessionQcCache();
        assertEquals(SessionQcCache.Status.ABSENT,
                cache.lookup(temp, ONT, "sem-1", "cls-1", "pol-1").status());

        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("structural", "pass", 0)),
                1, 0, 0, "sem-1", null, "pol-1", "HermiT", true);
        cache.put(temp, ONT, new SessionQcCache.CachedQcRecord(
                qc, "sem-1", "cls-1", "pol-1", Instant.parse("2026-12-25T12:00:00Z")));

        SessionQcCache.Lookup fresh = cache.lookup(temp, ONT, "sem-1", "cls-1", "pol-1");
        assertEquals(SessionQcCache.Status.FRESH, fresh.status());
        assertNotNull(fresh.record());
        assertTrue(fresh.staleReasons().isEmpty());

        SessionQcCache.Lookup staleSem = cache.lookup(temp, ONT, "sem-2", "cls-1", "pol-1");
        assertEquals(SessionQcCache.Status.STALE, staleSem.status());
        assertEquals(List.of("semantic_fingerprint_changed"), staleSem.staleReasons());

        SessionQcCache.Lookup staleAll = cache.lookup(temp, ONT, "sem-2", "cls-2", "pol-2");
        assertEquals(SessionQcCache.Status.STALE, staleAll.status());
        assertEquals(List.of("semantic_fingerprint_changed", "closure_fingerprint_changed",
                "policy_digest_changed"), staleAll.staleReasons());

        cache.clear();
        SessionQcCache.Lookup cleared = cache.lookup(temp, ONT, "sem-1", "cls-1", "pol-1");
        assertEquals(SessionQcCache.Status.ABSENT, cleared.status());
        assertNull(cleared.record());
    }
}
