package io.github.hakjuoh.protege_mcp.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas;
import io.github.hakjuoh.protege_mcp.contracts.UntypedOutputTools;
import io.github.hakjuoh.protege_mcp.contracts.api.SssomToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpPrompt;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpResource;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.prompts.PromptCatalog;
import io.github.hakjuoh.protege_mcp.resources.ResourceCatalog;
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
        Set<String> registeredResources = new LinkedHashSet<>();
        ResourceCatalog.buildAll().forEach(spec -> registeredResources.add(spec.resource().uri()));

        assertTrue(catalog.toolNames().containsAll(UntypedOutputTools.liveTools()),
                "the current catalog must contain every untyped-output tool");
        assertEquals(15, catalog.promptNames().size());
        assertEquals(4, catalog.resourceUris().size());
        assertEquals(catalog.toolNames(), registeredTools,
                "every catalog tool definition must have exactly one handler registration");
        assertEquals(catalog.promptNames(), registeredPrompts,
                "every catalog prompt definition must have exactly one renderer registration");
        assertEquals(catalog.resourceUris(), registeredResources,
                "every catalog resource definition must have exactly one supplier registration");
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
        for (var expected : AnnotatedToolScanner.scan(
                SssomToolApi.class, SchemaViews.DynamicPolicy.class)) {
            assertEquals(expected.inputSchema(), catalog.tool(expected.name()).inputSchema(), expected.name());
            assertEquals(expected.outputSchema(), catalog.tool(expected.name()).outputSchema(), expected.name());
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
        assertThrows(UnsupportedOperationException.class,
                () -> catalog.resourceUris().remove("protege-mcp://guides/exploration"));
    }

    @Test
    void unknownRegistrationNamesFailWithAUsefulMessage() {
        IllegalArgumentException tool = assertThrows(IllegalArgumentException.class,
                () -> McpCatalog.get().tool("missing_tool"));
        IllegalArgumentException prompt = assertThrows(IllegalArgumentException.class,
                () -> McpCatalog.get().prompt("missing_prompt"));
        IllegalArgumentException resource = assertThrows(IllegalArgumentException.class,
                () -> McpCatalog.get().resource("protege-mcp://guides/missing"));
        assertTrue(tool.getMessage().contains("missing_tool"));
        assertTrue(prompt.getMessage().contains("missing_prompt"));
        assertTrue(resource.getMessage().contains("protege-mcp://guides/missing"));
    }

    @Test
    void builderRegistersToolsPromptsAndResourcesUniformlyFromSameProviderClass() {
        McpCatalog catalog = McpCatalog.builder()
                .register(CombinedProvider.class)
                .build();
        assertEquals(Set.of("get_ui_context"), catalog.toolNames());
        assertEquals(Set.of("sample_prompt"), catalog.promptNames());
        assertEquals(Set.of("protege://sample/guide"), catalog.resourceUris());
        assertEquals("Sample prompt", catalog.prompt("sample_prompt").description());
        assertEquals(1, catalog.prompt("sample_prompt").arguments().size());
        assertEquals("topic", catalog.prompt("sample_prompt").arguments().get(0).name());
        assertEquals("sample-guide", catalog.resource("protege://sample/guide").name());
        assertEquals("text/markdown", catalog.resource("protege://sample/guide").mimeType());
    }

    @Test
    void builderRejectsUnannotatedProviderClass() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> McpCatalog.builder().register(EmptyProvider.class));
        assertTrue(error.getMessage().contains("declares no @McpTool, @McpPrompt, or @McpResource methods"));
    }

    @Test
    void builderRejectsDuplicateToolPromptAndResourceRegistrationsAcrossProviders() {
        IllegalStateException duplicateTool = assertThrows(IllegalStateException.class,
                () -> McpCatalog.builder()
                        .register(CombinedProvider.class)
                        .register(DuplicateToolProvider.class));
        assertTrue(duplicateTool.getMessage().contains("duplicate tool name 'get_ui_context'"));

        IllegalStateException duplicatePrompt = assertThrows(IllegalStateException.class,
                () -> McpCatalog.builder()
                        .register(CombinedProvider.class)
                        .register(DuplicatePromptProvider.class));
        assertTrue(duplicatePrompt.getMessage().contains("duplicate prompt name 'sample_prompt'"));

        IllegalStateException duplicateResourceUri = assertThrows(IllegalStateException.class,
                () -> McpCatalog.builder()
                        .register(CombinedProvider.class)
                        .register(DuplicateResourceUriProvider.class));
        assertTrue(duplicateResourceUri.getMessage().contains("duplicate resource uri 'protege://sample/guide'"));

        IllegalStateException duplicateResourceName = assertThrows(IllegalStateException.class,
                () -> McpCatalog.builder()
                        .register(CombinedProvider.class)
                        .register(DuplicateResourceNameProvider.class));
        assertTrue(duplicateResourceName.getMessage().contains("duplicate resource name 'sample-guide'"));
    }

    @Test
    void builderRejectsInternalRoadmapIdentifiersInPublicDescriptions() {
        IllegalStateException adrInTool = assertThrows(IllegalStateException.class,
                () -> McpCatalog.builder().register(AdrToolProvider.class));
        assertTrue(adrInTool.getMessage().contains("without internal roadmap identifiers"));

        IllegalStateException sectionInParam = assertThrows(IllegalStateException.class,
                () -> McpCatalog.builder().register(SectionParamToolProvider.class));
        assertTrue(sectionInParam.getMessage().contains("without internal roadmap identifiers"));

        IllegalStateException adrInPrompt = assertThrows(IllegalStateException.class,
                () -> McpCatalog.builder().register(AdrPromptProvider.class));
        assertTrue(adrInPrompt.getMessage().contains("without internal roadmap identifiers"));

        IllegalStateException adrInResource = assertThrows(IllegalStateException.class,
                () -> McpCatalog.builder().register(AdrResourceProvider.class));
        assertTrue(adrInResource.getMessage().contains("without internal roadmap identifiers"));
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
                    // Exclude pure catalog definitions so unreferenced dead schema keys fail.
                    if (name.equals("HeadlessToolCatalog.java") || name.equals("McpCatalog.java")) {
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
                if (!corpus.contains("\"" + prop + "\"")
                        && !corpus.contains("." + prop + "()")
                        && !corpus.contains("." + toCamelCase(prop) + "()")) {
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

    private static String toCamelCase(String snake) {
        StringBuilder sb = new StringBuilder(snake.length());
        boolean upper = false;
        for (int i = 0; i < snake.length(); i++) {
            char c = snake.charAt(i);
            if (c == '_') {
                upper = true;
            } else {
                sb.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return sb.toString();
    }

    // ---- Test fixtures for McpCatalog.builder() -----------------------------------------------

    record SampleOutput(@Param(required = true, description = "Ok flag.") boolean ok) {
    }

    record SamplePromptArgs(@Param(required = true, description = "Topic name.") String topic) {
    }

    record SectionParamInput(@Param(description = "See \u00A79.3 for details.") String note) {
    }

    static final class EmptyProvider {
    }

    static final class CombinedProvider {
        @McpTool(tool = BuiltInTool.GET_UI_CONTEXT, title = "UI Context",
                description = "Read UI context.", readOnly = true, idempotent = true)
        SampleOutput getUiContext() {
            return new SampleOutput(true);
        }

        @McpPrompt(name = "sample_prompt", description = "Sample prompt")
        String samplePrompt(SamplePromptArgs args) {
            return args.topic();
        }

        @McpResource(uri = "protege://sample/guide", name = "sample-guide",
                title = "Sample Guide", description = "Sample resource", mimeType = "text/markdown")
        String sampleGuide() {
            return "# Sample";
        }
    }

    static final class DuplicateToolProvider {
        @McpTool(tool = BuiltInTool.GET_UI_CONTEXT, title = "UI Context",
                description = "Duplicate tool.", readOnly = true, idempotent = true)
        SampleOutput duplicate() {
            return new SampleOutput(true);
        }
    }

    static final class DuplicatePromptProvider {
        @McpPrompt(name = "sample_prompt", description = "Duplicate prompt")
        String duplicate() {
            return "dup";
        }
    }

    static final class DuplicateResourceUriProvider {
        @McpResource(uri = "protege://sample/guide", name = "other-guide",
                description = "Duplicate URI")
        String duplicateUri() {
            return "dup";
        }
    }

    static final class DuplicateResourceNameProvider {
        @McpResource(uri = "protege://sample/other", name = "sample-guide",
                description = "Duplicate name")
        String duplicateName() {
            return "dup";
        }
    }

    static final class AdrToolProvider {
        @McpTool(tool = BuiltInTool.GET_UI_CONTEXT, title = "UI Context",
                description = "See ADR 0006 for details.", readOnly = true, idempotent = true)
        SampleOutput leakyTool() {
            return new SampleOutput(true);
        }
    }

    static final class SectionParamToolProvider {
        @McpTool(tool = BuiltInTool.GET_UI_CONTEXT, title = "UI Context",
                description = "Public description.", readOnly = true, idempotent = true)
        SampleOutput leakyParam(SectionParamInput input) {
            return new SampleOutput(true);
        }
    }

    static final class AdrPromptProvider {
        @McpPrompt(name = "leaky_prompt", description = "See ADR-0006 for details.")
        String leakyPrompt() {
            return "text";
        }
    }

    static final class AdrResourceProvider {
        @McpResource(uri = "protege://sample/leaky", name = "leaky-resource",
                description = "See ADR-0006 for details.")
        String leakyResource() {
            return "text";
        }
    }
}
