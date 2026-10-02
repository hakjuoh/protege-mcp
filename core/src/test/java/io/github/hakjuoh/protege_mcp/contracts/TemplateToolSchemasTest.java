package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

class TemplateToolSchemasTest {

    @Test
    void templateSchemasPassValidation() {
        for (String name : TemplateToolSchemas.NAMES) {
            Map<String, Object> input = TemplateToolSchemas.input(name, false);
            assertNotNull(input);
            assertDoesNotThrow(() -> ToolSchemaValidator.compile(input));

            Map<String, Object> inputWithPolicy = TemplateToolSchemas.input(name, true);
            assertNotNull(inputWithPolicy);
            assertDoesNotThrow(() -> ToolSchemaValidator.compile(inputWithPolicy));

            Map<String, Object> output = TemplateToolSchemas.output(name);
            assertNotNull(output);
            assertDoesNotThrow(() -> ToolSchemaValidator.validateTypedOutput(output, name + " output"));
            assertDoesNotThrow(() -> ToolSchemaValidator.compile(output));

            String desc = TemplateToolSchemas.description(name);
            assertNotNull(desc);
            assertTrue(desc.length() > 20);
        }
    }
}
