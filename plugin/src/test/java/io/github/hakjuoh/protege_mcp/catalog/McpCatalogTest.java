package io.github.hakjuoh.protege_mcp.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.prompts.PromptCatalog;
import io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas;
import io.github.hakjuoh.protege_mcp.contracts.UntypedOutputTools;
import io.github.hakjuoh.protege_mcp.contracts.SssomToolSchemas;
import io.github.hakjuoh.protege_mcp.tools.ToolCatalog;
import io.github.hakjuoh.protege_mcp.tools.ToolContext;

class McpCatalogTest {

    @Test
    void packagedCatalogMatchesEveryRegisteredToolAndPrompt() {
        McpCatalog catalog = McpCatalog.get();
        Set<String> registeredTools = new LinkedHashSet<>();
        ToolCatalog.buildAll(new ToolContext(null, null)).forEach(
                spec -> registeredTools.add(spec.tool().name()));
        Set<String> registeredPrompts = new LinkedHashSet<>();
        PromptCatalog.buildAll().forEach(spec -> registeredPrompts.add(spec.prompt().name()));

        assertTrue(catalog.toolNames().containsAll(UntypedOutputTools.liveTools()),
                "the current catalog must contain every untyped-output tool");
        assertEquals(14, catalog.promptNames().size());
        assertEquals(catalog.toolNames(), registeredTools,
                "every JSON tool definition must have exactly one handler registration");
        assertEquals(catalog.promptNames(), registeredPrompts,
                "every JSON prompt definition must have exactly one renderer registration");
        catalog.toolNames().forEach(name -> {
            assertTrue(catalog.tool(name).annotations() != null, name + " annotations");
            assertTrue(catalog.tool(name).annotations().readOnlyHint() != null,
                    name + " readOnlyHint");
            assertTrue(catalog.tool(name).annotations().destructiveHint() != null,
                    name + " destructiveHint");
            assertTrue(!catalog.tool(name).outputSchema().isEmpty(), name + " output schema");
            assertEquals(ToolContractSchemas.errorSchema(), catalog.tool(name).errorSchema());
        });
        catalog.toolNames().stream()
                .filter(name -> !UntypedOutputTools.liveTools().contains(name))
                .forEach(name -> assertTrue(!catalog.tool(name).outputSchema().isEmpty(),
                        name + " tool outside the untyped-output allowlist must declare typed output"));
    }

    @Test
    void liveMappingInputsUseTheCrossSurfaceSchemasExactly() {
        McpCatalog catalog = McpCatalog.get();
        for (String name : SssomToolSchemas.NAMES) {
            assertEquals(SssomToolSchemas.input(name, true), catalog.tool(name).inputSchema(), name);
            assertEquals(SssomToolSchemas.output(name), catalog.tool(name).outputSchema(), name);
        }
    }

    @Test
    void definitionsAndNestedSchemasAreImmutable() {
        McpCatalog catalog = McpCatalog.get();
        assertThrows(UnsupportedOperationException.class,
                () -> catalog.toolNames().remove("list_ontologies"));
        assertThrows(UnsupportedOperationException.class,
                () -> catalog.tool("search_entities").inputSchema().put("extra", true));
        @SuppressWarnings("unchecked")
        var properties = (java.util.Map<String, Object>)
                catalog.tool("search_entities").inputSchema().get("properties");
        assertThrows(UnsupportedOperationException.class,
                () -> properties.put("extra", java.util.Map.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> catalog.tool("search_entities").outputSchema().put("extra", true));
        assertThrows(UnsupportedOperationException.class,
                () -> catalog.tool("search_entities").errorSchema().put("extra", true));
        assertThrows(UnsupportedOperationException.class,
                () -> catalog.prompt("audit_ontology").arguments().clear());
    }

    @Test
    void unknownRegistrationNamesFailWithAUsefulMessage() {
        IllegalArgumentException tool = assertThrows(IllegalArgumentException.class,
                () -> McpCatalog.get().tool("missing_tool"));
        IllegalArgumentException prompt = assertThrows(IllegalArgumentException.class,
                () -> McpCatalog.get().prompt("missing_prompt"));
        assertTrue(tool.getMessage().contains("missing_tool"));
        assertTrue(prompt.getMessage().contains("missing_prompt"));
    }

    @Test
    void parserRejectsUnknownFields() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"tools":[{"name":"a","description":"d",
                 "annotations":{"title":"A","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","additionalProperties":false},"typo":true}],
                 "prompts":[{"name":"p","description":"d","arguments":[]}]}
                """));
        assertTrue(error.getMessage().contains("unknown=[typo]"));
    }

    @Test
    void parserRequiresCompleteBooleanToolAnnotations() {
        IllegalStateException missing = assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"tools":[{"name":"a","description":"d",
                 "input_schema":{"type":"object","additionalProperties":false}}],
                 "prompts":[{"name":"p","description":"d","arguments":[]}]}
                """));
        assertTrue(missing.getMessage().contains("annotations"));

        IllegalStateException nonBoolean = assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"tools":[{"name":"a","description":"d",
                 "annotations":{"title":"A","readOnlyHint":"true","destructiveHint":false,
                   "idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","additionalProperties":false}}],
                 "prompts":[{"name":"p","description":"d","arguments":[]}]}
                """));
        assertTrue(nonBoolean.getMessage().contains("readOnlyHint must be a boolean"));
    }

    @Test
    void parserRejectsDuplicateNames() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"tools":[
                 {"name":"a","description":"d","annotations":{"title":"A","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","additionalProperties":false},
                  "output_schema":{"type":"object","properties":{"ok":{"type":"boolean"}},"additionalProperties":false}},
                 {"name":"a","description":"d","annotations":{"title":"A","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","additionalProperties":false},
                  "output_schema":{"type":"object","properties":{"ok":{"type":"boolean"}},"additionalProperties":false}}],
                 "prompts":[{"name":"p","description":"d","arguments":[]}]}
                """));
        assertTrue(error.getMessage().contains("duplicate tool name 'a'"));
    }

    @Test
    void parserRequiresExplicitTypedOutputForPost072Tools() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"tools":[{"name":"brand_new_tool","description":"d",
                 "annotations":{"title":"A","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","additionalProperties":false}}],
                 "prompts":[{"name":"p","description":"d","arguments":[]}]}
                """));
        assertTrue(error.getMessage().contains("output_schema is required"));
    }

    @Test
    void parserRejectsRequiredSchemaFieldsWithoutProperties() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"tools":[{"name":"a","description":"d",
                 "annotations":{"title":"A","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","required":["missing"],"additionalProperties":false}}],
                 "prompts":[{"name":"p","description":"d","arguments":[]}]}
                """));
        assertTrue(error.getMessage().contains("missing property 'missing'"));
    }

    @Test
    void parserAcceptsTypedOutputAndRejectsInvalidNestedSchemas() {
        McpCatalog parsed = parse("""
                {"version":1,"tools":[{"name":"a","description":"d",
                 "annotations":{"title":"A","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","additionalProperties":false},
                 "output_schema":{"type":"object","properties":{"items":{"type":"array",
                   "items":{"type":"string"}}},"required":["items"],"additionalProperties":false}}],
                 "prompts":[{"name":"p","description":"d","arguments":[]}]}
                """);
        assertEquals("array", ((java.util.Map<?, ?>) parsed.tool("a").outputSchema()
                .get("properties")).get("items") instanceof java.util.Map<?, ?> item
                ? item.get("type") : null);

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"tools":[{"name":"a","description":"d",
                 "annotations":{"title":"A","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","properties":{"nested":{"type":"object",
                   "required":["missing"],"properties":{}}},"additionalProperties":false}}],
                 "prompts":[{"name":"p","description":"d","arguments":[]}]}
                """));
        assertTrue(error.getMessage().contains("missing property 'missing'"));
    }

    @Test
    void parserRejectsDuplicateJsonFields() {
        assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"version":1,"tools":[],"prompts":[]}
                """));
    }

    @Test
    void parserRejectsInternalRoadmapIdentifiersInPublicDescriptions() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"tools":[{"name":"a","description":"See ADR 0006",
                 "annotations":{"title":"A","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","additionalProperties":false}}],
                 "prompts":[{"name":"p","description":"public behavior","arguments":[]}]}
                """));
        assertTrue(error.getMessage().contains("without internal roadmap identifiers"));

        assertThrows(IllegalStateException.class, () -> parse("""
                {"version":1,"tools":[{"name":"a","description":"See §9.3",
                 "annotations":{"title":"A","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false},
                 "input_schema":{"type":"object","additionalProperties":false}}],
                 "prompts":[{"name":"p","description":"public behavior","arguments":[]}]}
                """));
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyAdvertisedInputPropertyIsReferencedInHandlerCode() throws Exception {
        java.nio.file.Path pluginRoot = java.nio.file.Path.of("src/main/java").toAbsolutePath().normalize();
        if (!java.nio.file.Files.isDirectory(pluginRoot)) {
            pluginRoot = java.nio.file.Path.of("plugin/src/main/java").toAbsolutePath().normalize();
        }
        java.nio.file.Path coreRoot = pluginRoot.resolve("../../../../core/src/main/java").normalize();
        if (!java.nio.file.Files.isDirectory(coreRoot)) {
            coreRoot = java.nio.file.Path.of("core/src/main/java").toAbsolutePath().normalize();
        }
        StringBuilder handlerCorpus = new StringBuilder();
        for (java.nio.file.Path root : java.util.List.of(pluginRoot, coreRoot)) {
            if (!java.nio.file.Files.isDirectory(root)) continue;
            try (var stream = java.nio.file.Files.walk(root)) {
                for (java.nio.file.Path p : stream.filter(f -> f.toString().endsWith(".java")).toList()) {
                    String name = p.getFileName().toString();
                    // Exclude pure schema/catalog definitions so unreferenced dead schema keys fail.
                    if (name.endsWith("ToolSchemas.java") || name.equals("HeadlessToolCatalog.java")
                            || name.equals("McpCatalog.java")) {
                        continue;
                    }
                    handlerCorpus.append(java.nio.file.Files.readString(p)).append('\n');
                }
            }
        }
        String corpus = handlerCorpus.toString();
        McpCatalog catalog = McpCatalog.get();
        java.util.List<String> unreferenced = new java.util.ArrayList<>();
        for (String toolName : catalog.toolNames()) {
            java.util.Map<String, Object> schema = catalog.tool(toolName).inputSchema();
            Object rawProps = schema.get("properties");
            if (!(rawProps instanceof java.util.Map<?, ?> props)) continue;
            for (var entry : props.entrySet()) {
                String prop = String.valueOf(entry.getKey());
                if (!corpus.contains("\"" + prop + "\"")) {
                    unreferenced.add(toolName + "." + prop);
                }
                if (entry.getValue() instanceof java.util.Map<?, ?> propSchema
                        && propSchema.containsKey("default")) {
                    Object def = propSchema.get("default");
                    if (propSchema.get("enum") instanceof java.util.List<?> allowed) {
                        assertTrue(allowed.contains(def),
                                toolName + "." + prop + " default " + def + " must be in enum " + allowed);
                    }
                    if (def instanceof Number n) {
                        if (propSchema.get("minimum") instanceof Number min) {
                            assertTrue(n.doubleValue() >= min.doubleValue(),
                                    toolName + "." + prop + " default below minimum");
                        }
                        if (propSchema.get("maximum") instanceof Number max) {
                            assertTrue(n.doubleValue() <= max.doubleValue(),
                                    toolName + "." + prop + " default above maximum");
                        }
                    }
                }
            }
        }
        assertEquals(java.util.List.of(), unreferenced,
                "every advertised catalog input property must be read by production handler code");
    }

    private static McpCatalog parse(String json) {
        return McpCatalog.parse(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }
}
