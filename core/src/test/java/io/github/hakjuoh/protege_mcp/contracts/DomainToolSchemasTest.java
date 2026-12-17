package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

class DomainToolSchemasTest {

    @Test
    void uiFocusFolAbductionAndBridgeSchemasAreValidTypedInputAndOutputSchemas() {
        assertValidGroup(UiFocusToolSchemas.NAMES, 1,
                UiFocusToolSchemas::description, UiFocusToolSchemas::input, UiFocusToolSchemas::output);
        assertValidGroup(FolAlignmentToolSchemas.NAMES, 1,
                FolAlignmentToolSchemas::description, FolAlignmentToolSchemas::input, FolAlignmentToolSchemas::output);
        assertValidGroup(ModelingQualityToolSchemas.NAMES, 1,
                ModelingQualityToolSchemas::description, ModelingQualityToolSchemas::input, ModelingQualityToolSchemas::output);
        assertValidGroup(MissingInferenceToolSchemas.NAMES, 1,
                MissingInferenceToolSchemas::description, MissingInferenceToolSchemas::input, MissingInferenceToolSchemas::output);
        assertValidGroup(CrossFrameworkBridgeToolSchemas.NAMES, 3,
                CrossFrameworkBridgeToolSchemas::description, CrossFrameworkBridgeToolSchemas::input, CrossFrameworkBridgeToolSchemas::output);
        assertValidGroup(CoverageAuditToolSchemas.NAMES, 1,
                CoverageAuditToolSchemas::description, CoverageAuditToolSchemas::input, CoverageAuditToolSchemas::output);
        assertValidGroup(TestSuiteAuthoringToolSchemas.NAMES, 3,
                TestSuiteAuthoringToolSchemas::description, TestSuiteAuthoringToolSchemas::input, TestSuiteAuthoringToolSchemas::output);
        assertValidGroup(DesignPatternToolSchemas.NAMES, 1,
                DesignPatternToolSchemas::description, DesignPatternToolSchemas::input, DesignPatternToolSchemas::output);
    }

    private static void assertValidGroup(
            Set<String> names,
            int expectedCount,
            Function<String, String> descFn,
            Function<String, Map<String, Object>> inputFn,
            Function<String, Map<String, Object>> outputFn) {
        assertEquals(expectedCount, names.size());
        for (String name : names) {
            String desc = descFn.apply(name);
            assertNotNull(desc);
            assertFalse(desc.isBlank());

            Map<String, Object> input = inputFn.apply(name);
            ToolSchemaValidator.validateInput(input, "test.input." + name);

            Map<String, Object> output = outputFn.apply(name);
            ToolSchemaValidator.validateOutput(output, "test.output." + name);
            ToolSchemaValidator.validateTypedOutput(output, "test.typed." + name);
            assertTrue(Boolean.FALSE.equals(output.get("additionalProperties")));
        }
    }
}
