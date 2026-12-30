package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;

class OutputSchemaAndSuggestionTest {

    @Test
    void outputSchemaProfileProjectsFullCompactAndOff() {
        assertEquals(OutputSchemaProfile.FULL, OutputSchemaProfile.fromConfig(""));
        assertEquals(OutputSchemaProfile.COMPACT, OutputSchemaProfile.parse("compact"));
        assertEquals(OutputSchemaProfile.OFF, OutputSchemaProfile.parse("OFF"));
        assertThrows(IllegalArgumentException.class, () -> OutputSchemaProfile.parse("bogus"));

        Map<String, Object> hugeProps = new LinkedHashMap<>();
        for (int i = 0; i < 160; i++) {
            hugeProps.put("field_" + i, Map.of(
                    "type", "string",
                    "description", "Detailed contract description for field " + i));
        }
        Map<String, Object> largeOutput = Map.of(
                "type", "object",
                "properties", hugeProps,
                "additionalProperties", false);
        Tool tool = Tool.builder("accept_reuse_proposal", Map.of("type", "object"))
                .description("Accept external term reuse proposal")
                .outputSchema(largeOutput)
                .annotations(new ToolAnnotations("Accept", false, true, false, false, null))
                .meta(Map.of(
                        ToolContractSchemas.SUCCESS_SCHEMA_META_KEY, largeOutput,
                        ToolContractSchemas.ERROR_SCHEMA_META_KEY, ToolContractSchemas.errorSchema(),
                        "custom_key", "keep"))
                .build();

        Tool full = OutputSchemaProfile.FULL.project(tool);
        assertEquals(largeOutput, full.outputSchema());
        assertEquals(3, full.meta().size());

        Tool compact = OutputSchemaProfile.COMPACT.project(tool);
        assertNotNull(compact.outputSchema());
        assertFalse(compact.outputSchema().containsKey("properties"));
        assertEquals(Map.of("custom_key", "keep"), compact.meta());

        Tool off = OutputSchemaProfile.OFF.project(tool);
        assertNull(off.outputSchema());
        assertEquals(Map.of("custom_key", "keep"), off.meta());
    }

    @Test
    @SuppressWarnings("unchecked")
    void compactProfileStripsOutputDescriptionsWhilePreservingTypedFieldsAndLiteralDescriptionProperty() {
        Map<String, Object> describedOutput = Map.of(
                "type", "object",
                "properties", Map.of(
                        "ok", Map.of("type", "boolean", "description", "Operation status."),
                        "description", Map.of("type", "string", "description", "Entity description text.")),
                "required", List.of("ok"),
                "additionalProperties", false);
        Tool tool = Tool.builder("sample_tool", Map.of("type", "object"))
                .description("Sample tool")
                .outputSchema(describedOutput)
                .build();

        Tool compact = OutputSchemaProfile.COMPACT.project(tool);
        Map<String, Object> props = (Map<String, Object>) compact.outputSchema().get("properties");
        assertNotNull(props);
        assertTrue(props.containsKey("ok"));
        assertTrue(props.containsKey("description"),
                "a JSON property literally named 'description' must be preserved");
        assertFalse(((Map<String, Object>) props.get("ok")).containsKey("description"));
        assertFalse(((Map<String, Object>) props.get("description")).containsKey("description"));
    }

    @Test
    void toolNameSuggesterRanksCloseMatchesAndFormatsMessage() {
        List<Tool> tools = List.of(
                Tool.builder("get_ontology_context", Map.of("type", "object"))
                        .description("Orientation overview of the active ontology.")
                        .build(),
                Tool.builder("gather_ontologies", Map.of("type", "object"))
                        .description("Gather ontology copies and catalog-v001.xml into a directory.")
                        .build(),
                Tool.builder("run_release_gate", Map.of("type", "object"))
                        .description("Read-only release gate over the active ontology.")
                        .build());

        List<ToolNameSuggester.Candidate> candidates = ToolNameSuggester.fromTools(tools);
        List<String> suggestions = ToolNameSuggester.suggest("gather_ontology", candidates, 3);
        assertEquals("gather_ontologies", suggestions.get(0));

        String msg = ToolNameSuggester.formatUnknownToolMessage("gather_ontology", candidates);
        assertTrue(msg.contains("Unknown MCP tool 'gather_ontology'."));
        assertTrue(msg.contains("Did you mean: gather_ontologies"));
        assertFalse(msg.contains("discover_tools"));

        assertEquals(List.of(), ToolNameSuggester.suggest("   ", candidates, 5));
        assertEquals(List.of(), ToolNameSuggester.suggest("x".repeat(129), candidates, 5));
    }
}
