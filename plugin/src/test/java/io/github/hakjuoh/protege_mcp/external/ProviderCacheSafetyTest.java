package io.github.hakjuoh.protege_mcp.external;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The publication fence must reject credential-shaped values but let ordinary ontology vocabulary through: a
 * label, synonym or definition that merely STARTS with an auth-scheme word ("basic amino acid") used to fail the
 * whole page with provider_redaction_failed.
 */
class ProviderCacheSafetyTest {

    private static final Instant NOW = Instant.parse("2026-07-01T00:00:00Z");

    private static boolean safe(String label, List<String> synonyms, List<String> descriptions) throws Exception {
        ProviderResult result = ProviderResult.create("provider", "ols4", "chebi",
                "http://www.ebi.ac.uk/chebi", "http://purl.obolibrary.org/obo/CHEBI_22918", "class",
                List.of(new ProviderResult.LocalizedText(label, "en")),
                synonyms.stream().map(s -> new ProviderResult.LocalizedText(s, "en")).toList(),
                descriptions, null, "OLS4", "exact label", 1.0, "2026-07", NOW,
                URI.create("https://example.org/ols4/api/ontologies/chebi/terms/CHEBI_22918"),
                0, false, null);
        return ProviderCacheSafety.safe(ProviderCacheCodec.encodeResult(result), null, null);
    }

    @Test
    void ordinaryBiomedicalVocabularyIsNotMistakenForACredential() throws Exception {
        for (String label : new String[] {
                "basic amino acid", "dibasic acid", "Basic Helix-Loop-Helix Transcription Factor",
                "basic helix-loop-helix", "basic amino-acid", "basic FGF-2",
                "basic metabolism", "Basic Metabolism", "basic oxide.",
                "mutual information", "Mutual information.", "restriction digest products",
                "concealed penis", "hawk moth", "Hawk moth.",
                "digest", "oauth 2 grant types", "negotiate a settlement"}) {
            assertTrue(safe(label, List.of(), List.of()), "label must pass: " + label);
            assertTrue(safe("Visible", List.of(label), List.of()), "synonym must pass: " + label);
            assertTrue(safe("Visible", List.of(), List.of("A " + label + " is a kind of thing.")),
                    "mid-sentence definition must pass: " + label);
            assertTrue(safe("Visible", List.of(), List.of("A definition ending with " + label + ".")),
                    "sentence-final definition must pass: " + label);
        }
    }

    @Test
    void credentialShapedValuesAreStillRejected() throws Exception {
        for (String leaked : new String[] {
                "Bearer opaque-token", "Negotiate opaque-token", "DPoP opaque-token", "Mutual opaque-token",
                "HOBA opaque-token", "vapid opaque-token", "Basic dXNlcjpwYXNzd29yZA==",
                "Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.sig", "Authorization: Bearer abc",
                "Cookie: SID=opaque", "token=cursor-secret", "api_key=abc123"}) {
            assertFalse(safe("Visible", List.of(), List.of(leaked)), "must be rejected: " + leaked);
        }
    }

    /**
     * The accepted trade-off, pinned so it stays a deliberate decision: a purely alphabetic token shorter than
     * 20 characters after an auth-scheme word cannot be told apart from vocabulary ("mutual information"), so the
     * shape heuristic lets it through. Credentials the owner actually configured are still caught by the exact
     * canary check, which does not depend on the value's shape.
     */
    @Test
    void shapeHeuristicDefersToTheExactCanaryForPurelyAlphabeticTokens() throws Exception {
        ProviderResult result = ProviderResult.create("provider", "ols4", "chebi",
                "http://www.ebi.ac.uk/chebi", "http://purl.obolibrary.org/obo/CHEBI_22918", "class",
                List.of(new ProviderResult.LocalizedText("Visible", "en")), List.of(),
                List.of("Bearer abcdefghijkl"), null, "OLS4", "exact label", 1.0, "2026-07", NOW,
                URI.create("https://example.org/ols4/api/ontologies/chebi/terms/CHEBI_22918"),
                0, false, null);
        byte[] payload = ProviderCacheCodec.encodeResult(result);

        assertTrue(ProviderCacheSafety.safe(payload, null, null),
                "no configured credential: an alphabetic word after a scheme is vocabulary");
        assertFalse(ProviderCacheSafety.safe(payload, "abcdefghijkl".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                null), "the same text IS rejected once it equals a configured credential");
    }
}
