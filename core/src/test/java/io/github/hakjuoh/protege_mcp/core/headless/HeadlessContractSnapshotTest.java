package io.github.hakjuoh.protege_mcp.core.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas;

/**
 * Drift guard for the headless stdio tool surface. 0.9.0 keeps no backward compatibility with earlier
 * releases, so only the golden of the version under development is checked. Regenerate it after an
 * intentional contract change with {@code -Dprotege.headless.contract.snapshot.update=true}.
 */
class HeadlessContractSnapshotTest {

    private static final String VERSION = "0.9.0";
    private static final String UPDATE = "protege.headless.contract.snapshot.update";
    private static final Path SNAPSHOT = Path.of("core", "src", "test", "resources",
            "contracts", "v" + VERSION + "-headless-tools.json");

    @SuppressWarnings("deprecation")
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    @Test
    void currentSurfaceMatchesTheGolden() throws IOException {
        String current = canonical(capture());
        if (Boolean.getBoolean(UPDATE)) {
            Files.createDirectories(SNAPSHOT.getParent());
            Files.writeString(SNAPSHOT, current, StandardCharsets.UTF_8);
        }
        assertTrue(Files.isRegularFile(SNAPSHOT), "missing headless contract golden: " + SNAPSHOT);
        assertEquals(Files.readString(SNAPSHOT), current,
                "the headless tool contract drifted from the " + VERSION + " golden");
    }

    @Test
    void everyDefinitionPublishesTheSharedErrorSchemaAndAUniqueName() {
        Set<String> names = new java.util.LinkedHashSet<>();
        for (HeadlessToolCatalog.Definition definition : HeadlessToolCatalog.definitions()) {
            assertTrue(names.add(definition.name()), "duplicate headless tool " + definition.name());
            assertEquals(ToolContractSchemas.errorSchema(), definition.errorSchema());
        }
        assertTrue(names.contains(HeadlessToolCatalog.SURFACE_TOOL));
    }

    @Test
    void schemasAndDefinitionsAreImmutable() {
        HeadlessToolCatalog.Definition definition = HeadlessToolCatalog.definitions().get(0);
        assertThrows(UnsupportedOperationException.class,
                () -> definition.outputSchema().put("x", "y"));
        assertThrows(UnsupportedOperationException.class,
                () -> definition.errorSchema().put("x", "y"));
        assertFalse(definition.requiredCapabilities().contains(null));
    }

    @Test
    void newHeadlessDefinitionDeepCopiesSchemasInsideCompositionLists() {
        Map<String, Object> branch = new LinkedHashMap<>(Map.of("type", "string"));
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("type", "object");
        output.put("properties", Map.of("value", Map.of("anyOf",
                new ArrayList<>(List.of(branch)))));
        output.put("additionalProperties", false);
        HeadlessToolCatalog.Definition definition = new HeadlessToolCatalog.Definition(
                "new_headless_test", "test", Map.of("type", "object",
                        "additionalProperties", false), output,
                ToolContractSchemas.errorSchema(), Set.of("server:admin"));
        branch.put("type", "integer");
        @SuppressWarnings("unchecked")
        Map<String, Object> value = (Map<String, Object>) ((Map<?, ?>)
                definition.outputSchema().get("properties")).get("value");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> choices = (List<Map<String, Object>>) value.get("anyOf");
        assertEquals("string", choices.get(0).get("type"));
        assertThrows(UnsupportedOperationException.class,
                () -> choices.get(0).put("type", "number"));
    }

    private static Map<String, Object> capture() {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (HeadlessToolCatalog.Definition definition : HeadlessToolCatalog.definitions()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", definition.name());
            row.put("description", definition.description());
            row.put("input_schema", definition.inputSchema());
            row.put("output_schema", ToolContractSchemas.wireOutputSchema(definition.outputSchema()));
            row.put("error_schema", definition.errorSchema());
            row.put("required_capabilities",
                    definition.requiredCapabilities().stream().sorted().toList());
            tools.add(row);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("snapshot_version", 1);
        root.put("product_version", VERSION);
        root.put("tools", tools);
        return root;
    }

    private static String canonical(Object value) throws IOException {
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter();
        printer.indentObjectsWith(new DefaultIndenter("  ", "\n"));
        return JSON.writer(printer).writeValueAsString(value) + "\n";
    }
}
