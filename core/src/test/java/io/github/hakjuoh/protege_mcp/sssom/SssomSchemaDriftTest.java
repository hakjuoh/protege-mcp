package io.github.hakjuoh.protege_mcp.sssom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Offline schema-drift and license-boundary verification against checked-in SSSOM 1.0 LinkML
 * schema metadata.
 */
class SssomSchemaDriftTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void vocabulariesMatchOfficialSssom10LinkmlMetadata() throws Exception {
        Map<String, Object> expected;
        try (InputStream in = SssomSchemaDriftTest.class.getResourceAsStream(
                "/sssom/sssom-1.0-linkml-schema-metadata.json")) {
            assertNotNull(in, "missing sssom-1.0-linkml-schema-metadata.json");
            expected = JSON.readValue(in, new TypeReference<>() { });
        }

        assertEquals(stringList(expected, "standard_columns"), SssomDocument.STANDARD_COLUMNS);
        assertEquals(stringList(expected, "required_columns"), SssomDocument.REQUIRED_COLUMNS);
        assertEquals(Set.copyOf(stringList(expected, "propagatable_columns")),
                SssomDocument.PROPAGATABLE_COLUMNS);
        assertEquals(Set.copyOf(stringList(expected, "base_predicates")),
                SssomValidator.basePredicates());
        assertEquals(Set.copyOf(stringList(expected, "justifications")),
                SssomValidator.justifications());
        assertEquals(Set.copyOf(stringList(expected, "entity_types")),
                SssomValidator.entityTypes());
        assertEquals(Set.copyOf(stringList(expected, "cardinalities")),
                SssomValidator.cardinalities());
        assertEquals(stringMap(expected, "builtin_prefixes"), SssomParser.BUILTIN_PREFIXES);
        assertEquals(stringMap(expected, "standard_prefixes"), SssomValidator.standardPrefixes());
    }

    @Test
    void officialV10FixturesRoundTripLosslesslyThroughParserAndRenderer() throws Exception {
        for (String fixture : List.of("v1.0-full.sssom.tsv", "v1.0-extensions.sssom.tsv",
                "v1.0-literals.sssom.tsv", "v1.0-no-term-found.sssom.tsv")) {
            try (InputStream in = SssomSchemaDriftTest.class.getResourceAsStream(
                    "/sssom/" + fixture)) {
                assertNotNull(in, () -> "missing fixture " + fixture);
                byte[] bytes = in.readAllBytes();
                SssomDocument parsed = SssomParser.parse(bytes);
                SssomValidator.Report report = SssomValidator.validate(parsed,
                        SssomValidationPolicy.structural(), SssomEntityIndex.unavailable());
                assertTrue(report.valid(), () -> fixture + " errors: " + report.findings());
                byte[] rendered = SssomParser.render(parsed);
                SssomDocument reparsed = SssomParser.parse(rendered);
                assertEquals(parsed.canonical().records(), reparsed.canonical().records());
                assertEquals(parsed.canonical().metadata(), reparsed.canonical().metadata());
                assertEquals(parsed.canonical().prefixMap(), reparsed.canonical().prefixMap());
            }
        }
    }

    @Test
    void separatesSssom10StructuralConformanceFromProjectPolicyFindings() {
        SssomDocument doc = new SssomDocument(
                Map.of("mapping_set_id", "https://example.org/mappings/set",
                        "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", "https://example.org/"),
                List.of("mapping_id", "subject_id", "predicate_id", "object_id",
                        "mapping_justification", "license"),
                List.of(new MappingRecord(Map.of(
                        "mapping_id", "urn:uuid:11111111-1111-4111-8111-111111111111",
                        "subject_id", "ex:A",
                        "predicate_id", "ex:customMatch",
                        "object_id", "ex:B",
                        "mapping_justification", "semapv:LexicalMatching",
                        "license", "https://creativecommons.org/licenses/by/4.0/"))));

        SssomValidator.Report structural = SssomValidator.validate(
                doc, SssomValidationPolicy.structural(), SssomEntityIndex.unavailable());
        assertTrue(structural.valid(), () -> "structural errors: " + structural.findings());

        SssomValidationPolicy strictPolicy = new SssomValidationPolicy(
                Set.of("skos:exactMatch"),
                Set.of(), Set.of("https://spdx.org/licenses/CC0-1.0"), true,
                Set.of("license_not_allowed"), Map.of(), List.of(),
                Map.of("ex", "https://example.org/"), true);
        SssomValidator.Report governed = SssomValidator.validate(
                doc, strictPolicy, SssomEntityIndex.unavailable());
        assertFalse(governed.valid());
        assertTrue(structural.findings().isEmpty());
        assertTrue(governed.findings().stream()
                .anyMatch(f -> "predicate_not_allowed".equals(f.code())));
        assertTrue(governed.findings().stream()
                .anyMatch(f -> "license_not_allowed".equals(f.code())));
    }

    @Test
    void noGplSssomJavaDependenciesAreLinkedInAnyPom() throws Exception {
        for (Path pom : List.of(Path.of("pom.xml"), Path.of("core/pom.xml"),
                Path.of("plugin/pom.xml"), Path.of("cli/pom.xml"))) {
            String xml = Files.readString(pom, StandardCharsets.UTF_8);
            assertFalse(xml.contains("sssom-java"), () -> "GPL sssom-java found in " + pom);
            assertFalse(xml.contains("org.incenp"), () -> "GPL org.incenp found in " + pom);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> stringList(Map<String, Object> map, String key) {
        return (List<String>) map.get(key);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> stringMap(Map<String, Object> map, String key) {
        return (Map<String, String>) map.get(key);
    }
}
