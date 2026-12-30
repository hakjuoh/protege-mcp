package io.github.hakjuoh.protege_mcp.contracts.schema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonView;

import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

class AnnotatedToolScannerTest {

    record SampleInput(
            @Param(required = true, minLength = 1, maxLength = 128, description = "Query string.")
            String query,
            @JsonView(SchemaViews.DynamicPolicy.class)
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096)
            String policyPath) {
    }

    record SampleOutput(
            @Param(required = true, description = "Whether the check succeeded.") boolean ok,
            @Param(required = true, min = 0, max = 1000, description = "Item count.") int count) {
    }

    interface SharedApi {
        @McpTool(
                tool = BuiltInTool.VALIDATE_CRATE,
                title = "Validate Crate",
                description = "Shared tool description.",
                readOnly = true,
                idempotent = true)
        SampleOutput validateCrate(SampleInput input);
    }

    static final class SharedProvider implements SharedApi {
        @Override
        public SampleOutput validateCrate(SampleInput input) {
            return new SampleOutput(true, 1);
        }

        @McpTool(
                tool = BuiltInTool.INSPECT_CRATE,
                title = "Inspect Crate",
                description = "Direct zero-arg tool.",
                readOnly = true)
        public SampleOutput inspectCrate() {
            return new SampleOutput(true, 0);
        }
    }

    static final class DuplicateProvider {
        @McpTool(tool = BuiltInTool.GET_UI_CONTEXT, title = "A", description = "Desc A")
        public SampleOutput first() {
            return new SampleOutput(true, 1);
        }

        @McpTool(tool = BuiltInTool.GET_UI_CONTEXT, title = "B", description = "Desc B")
        public SampleOutput second() {
            return new SampleOutput(true, 2);
        }
    }

    static final class UntypedNewToolProvider {
        @McpTool(tool = BuiltInTool.GET_UI_CONTEXT, title = "A", description = "Desc")
        public Map<String, Object> missingOutputRecord() {
            return Map.of("ok", true);
        }
    }

    static final class BadParamProvider {
        @McpTool(tool = BuiltInTool.GET_UI_CONTEXT, title = "A", description = "Desc")
        public SampleOutput badParam(String notARecord) {
            return new SampleOutput(true, 0);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void scansDirectAndInterfaceAnnotatedMethodsInBuiltInToolOrder() {
        List<AnnotatedToolSpec> liveSpecs = AnnotatedToolScanner.scan(
                SharedProvider.class, SchemaViews.DynamicPolicy.class);
        assertEquals(2, liveSpecs.size());
        // INSPECT_CRATE precedes VALIDATE_CRATE in BuiltInTool.
        assertEquals("inspect_crate", liveSpecs.get(0).name());
        assertNull(liveSpecs.get(0).inputType());
        assertEquals(RecordSchemaGenerator.emptyObjectSchema(), liveSpecs.get(0).inputSchema());

        AnnotatedToolSpec shared = liveSpecs.get(1);
        assertEquals("validate_crate", shared.name());
        assertEquals("Validate Crate", shared.title());
        assertEquals("Shared tool description.", shared.description());
        assertTrue(shared.readOnly());
        assertTrue(shared.idempotent());
        assertFalse(shared.destructive());
        assertEquals(SampleInput.class, shared.inputType());

        Map<String, Object> liveProps = (Map<String, Object>) shared.inputSchema().get("properties");
        assertTrue(liveProps.containsKey("policy_path"));

        // Scanning the interface directly with Base view drops DynamicPolicy-only fields.
        AnnotatedToolSpec baseSpec = AnnotatedToolScanner.scanOne(
                SharedApi.class, BuiltInTool.VALIDATE_CRATE, SchemaViews.Base.class);
        Map<String, Object> baseProps = (Map<String, Object>) baseSpec.inputSchema().get("properties");
        assertEquals(List.of("query"), List.copyOf(baseProps.keySet()));
        assertFalse(baseProps.containsKey("policy_path"));

        // Output descriptions are included by default and can be omitted via scanner Options.
        Map<String, Object> outPropsWithDesc = (Map<String, Object>) baseSpec.outputSchema().get("properties");
        assertTrue(((Map<String, Object>) outPropsWithDesc.get("ok")).containsKey("description"));

        AnnotatedToolSpec compactOutSpec = AnnotatedToolScanner.scanOne(
                SharedApi.class, BuiltInTool.VALIDATE_CRATE,
                AnnotatedToolScanner.Options.withoutOutputDescriptions(SchemaViews.Base.class));
        Map<String, Object> compactInProps = (Map<String, Object>) compactOutSpec.inputSchema().get("properties");
        Map<String, Object> compactOutProps = (Map<String, Object>) compactOutSpec.outputSchema().get("properties");
        assertTrue(((Map<String, Object>) compactInProps.get("query")).containsKey("description"));
        assertFalse(((Map<String, Object>) compactOutProps.get("ok")).containsKey("description"));
    }

    @Test
    void rejectsMalformedToolDeclarationsFailClosed() {
        assertThrows(IllegalStateException.class,
                () -> AnnotatedToolScanner.scan(DuplicateProvider.class));
        assertThrows(IllegalArgumentException.class,
                () -> AnnotatedToolScanner.scan(UntypedNewToolProvider.class));
        assertThrows(IllegalArgumentException.class,
                () -> AnnotatedToolScanner.scan(BadParamProvider.class));
    }
}
