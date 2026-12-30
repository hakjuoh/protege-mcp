package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.api.CoverageAuditToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.CrossFrameworkBridgeToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.FolAlignmentToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.MissingInferenceToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.TestSuiteAuthoringToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolSpec;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

class DomainToolSchemasTest {

    @Test
    void folAbductionBridgeAndAnnotatedApiSchemasAreValidTypedInputAndOutputSchemas() {
        assertValidAnnotated(AnnotatedToolScanner.scanOne(
                CoverageAuditToolApi.class, BuiltInTool.ANALYZE_CQ_COVERAGE));
        assertValidAnnotated(AnnotatedToolScanner.scanOne(
                FolAlignmentToolApi.class, BuiltInTool.VALIDATE_FOL_ALIGNMENT));
        assertValidAnnotated(AnnotatedToolScanner.scanOne(
                MissingInferenceToolApi.class, BuiltInTool.DIAGNOSE_MISSING_INFERENCE));
        var bridgeSpecs = AnnotatedToolScanner.scan(CrossFrameworkBridgeToolApi.class);
        assertEquals(3, bridgeSpecs.size());
        bridgeSpecs.forEach(DomainToolSchemasTest::assertValidAnnotated);
        var suiteSpecs = AnnotatedToolScanner.scan(TestSuiteAuthoringToolApi.class);
        assertEquals(3, suiteSpecs.size());
        suiteSpecs.forEach(DomainToolSchemasTest::assertValidAnnotated);
    }

    private static void assertValidAnnotated(AnnotatedToolSpec spec) {
        assertValidGroup(Set.of(spec.name()), 1,
                ignored -> spec.description(),
                ignored -> spec.inputSchema(),
                ignored -> spec.outputSchema());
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
