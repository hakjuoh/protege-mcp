package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolSpec;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

class ExternalTermToolSchemasTest {

    private static AnnotatedToolSpec spec(BuiltInTool tool) {
        return AnnotatedToolScanner.scanOne(ExternalTermTools.class, tool);
    }

    @Test
    void everySchemaIsStrictTypedAndCompilable() {
        List<AnnotatedToolSpec> specs = AnnotatedToolScanner.scan(ExternalTermTools.class);
        assertEquals(2, specs.size());
        for (AnnotatedToolSpec s : specs) {
            Map<String, Object> input = s.inputSchema();
            Map<String, Object> output = s.outputSchema();
            ToolSchemaValidator.validateInput(input, s.name() + " input");
            ToolSchemaValidator.validateOutput(output, s.name() + " output");
            ToolSchemaValidator.validateTypedOutput(output, s.name() + " output");
            assertEquals(false, input.get("additionalProperties"));
            assertEquals(false, output.get("additionalProperties"));
        }
    }

    @Test
    void searchContractSeparatesOpaqueCursorFromProviderContinuation() {
        Map<String, Object> input = spec(BuiltInTool.SEARCH_EXTERNAL_TERMS).inputSchema();
        Map<String, Object> output = spec(BuiltInTool.SEARCH_EXTERNAL_TERMS).outputSchema();
        Map<String, Object> inputProperties = properties(input);
        Map<String, Object> outputProperties = properties(output);

        assertTrue(inputProperties.containsKey("cursor"));
        assertTrue(outputProperties.containsKey("next_cursor"));
        assertFalse(inputProperties.containsKey("continuation"));
        assertFalse(outputProperties.containsKey("continuation"));
        assertFalse(String.valueOf(output).contains("authorization"));
        assertFalse(String.valueOf(output).contains("credential"));
    }

    @Test
    void searchInputAcceptsExactlyOneRequestMode() {
        ToolSchemaValidator.Compiled schema = ToolSchemaValidator.compile(
                spec(BuiltInTool.SEARCH_EXTERNAL_TERMS).inputSchema());

        assertTrue(schema.violations(Map.of("provider_id", "ols", "query", "heart")).isEmpty());
        assertTrue(schema.violations(Map.of("cursor", "opaque-cursor")).isEmpty());
        assertFalse(schema.violations(Map.of()).isEmpty());
        assertFalse(schema.violations(Map.of("provider_id", "ols")).isEmpty());
        assertFalse(schema.violations(Map.of("query", "heart")).isEmpty());
        assertFalse(schema.violations(Map.of("cursor", "opaque-cursor",
                "provider_id", "ols", "query", "heart")).isEmpty());
        assertFalse(schema.violations(Map.of("cursor", "opaque-cursor", "limit", 10)).isEmpty());
    }

    @Test
    void resultContractRequiresEvidenceFingerprintAndSourceMetadata() {
        Map<String, Object> output = spec(BuiltInTool.INSPECT_EXTERNAL_TERM).outputSchema();
        Map<String, Object> result = properties(output);
        Map<String, Object> evidence = cast(result.get("result"));
        List<String> required = list(evidence.get("required"));

        assertTrue(required.contains("term_fingerprint"));
        assertTrue(required.contains("result_fingerprint"));
        assertTrue(required.contains("provider_timestamp"));
        assertTrue(required.contains("source_url"));
        assertTrue(required.contains("match_explanation"));
    }

    @Test
    void directInspectionCanExplicitlyBypassCache() {
        ToolSchemaValidator.Compiled inspect = ToolSchemaValidator.compile(
                spec(BuiltInTool.INSPECT_EXTERNAL_TERM).inputSchema());
        Map<String, Object> request = Map.of(
                "provider_id", "ols", "ontology", "efo",
                "iri", "https://example.org/EFO_1", "fresh", true);

        assertTrue(inspect.violations(request).isEmpty());
        assertFalse(ToolSchemaValidator.compile(
                spec(BuiltInTool.SEARCH_EXTERNAL_TERMS).inputSchema())
                .violations(Map.of("provider_id", "ols", "query", "heart", "fresh", true))
                .isEmpty());
    }

    @Test
    void searchOutputCouplesCursorMetadataAndRequiresAtLeastOneLabel() {
        ToolSchemaValidator.Compiled schema = ToolSchemaValidator.compile(
                spec(BuiltInTool.SEARCH_EXTERNAL_TERMS).outputSchema());
        Map<String, Object> result = providerResult();
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("provider_id", "ols");
        base.put("profile", "ols4");
        base.put("items", List.of(result));
        base.put("total", 1);
        base.put("returned", 1);
        base.put("fetched_at", "2026-07-21T00:00:00Z");
        base.put("retries", 0);
        base.put("cache_hit", false);

        assertTrue(schema.violations(base).isEmpty());
        Map<String, Object> cursorOnly = new LinkedHashMap<>(base);
        cursorOnly.put("next_cursor", "opaque");
        assertFalse(schema.violations(cursorOnly).isEmpty());
        Map<String, Object> expiryOnly = new LinkedHashMap<>(base);
        expiryOnly.put("cursor_expires_in_seconds", 300);
        assertFalse(schema.violations(expiryOnly).isEmpty());
        Map<String, Object> cursorPage = new LinkedHashMap<>(cursorOnly);
        cursorPage.put("cursor_expires_in_seconds", 300);
        assertTrue(schema.violations(cursorPage).isEmpty());

        Map<String, Object> noLabels = new LinkedHashMap<>(result);
        noLabels.put("labels", List.of());
        Map<String, Object> invalidPage = new LinkedHashMap<>(base);
        invalidPage.put("items", List.of(noLabels));
        assertFalse(schema.violations(invalidPage).isEmpty());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> properties(Map<String, Object> schema) {
        return (Map<String, Object>) schema.get("properties");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<String> list(Object value) {
        return (List<String>) value;
    }

    private static Map<String, Object> providerResult() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("provider_id", "ols");
        result.put("profile", "ols4");
        result.put("source_ontology", "efo");
        result.put("entity_iri", "https://example.org/EFO_1");
        result.put("entity_type", "class");
        result.put("labels", List.of(Map.of("value", "Term", "language", "en")));
        result.put("synonyms", List.of());
        result.put("descriptions", List.of());
        result.put("match_explanation", "exact_label");
        result.put("score", 1.0);
        result.put("provider_timestamp", "2026-07-21T00:00:00Z");
        result.put("source_url", "https://example.org/ols4/term");
        result.put("retries", 0);
        result.put("deprecated", false);
        result.put("term_fingerprint", "sha256:" + "1".repeat(64));
        result.put("result_fingerprint", "sha256:" + "0".repeat(64));
        return result;
    }
}
