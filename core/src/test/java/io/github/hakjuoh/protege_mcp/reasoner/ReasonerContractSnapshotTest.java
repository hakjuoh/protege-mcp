package io.github.hakjuoh.protege_mcp.reasoner;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas;
import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.api.MaterializationToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerCapabilityToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolSpec;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolCatalog;

class ReasonerContractSnapshotTest {

    private static Map<String, AnnotatedToolSpec> reasonerSpecs() {
        Map<String, AnnotatedToolSpec> specs = new LinkedHashMap<>();
        for (Class<?> api : List.of(ReasonerCapabilityToolApi.class, MaterializationToolApi.class)) {
            for (AnnotatedToolSpec spec : AnnotatedToolScanner.scan(api, SchemaViews.Base.class)) {
                specs.put(spec.name(), spec);
            }
        }
        return specs;
    }

    @Test
    void annotatedReasonerContractsValidateAsStrictClosedSchemas() {
        Map<String, AnnotatedToolSpec> specs = reasonerSpecs();
        assertEquals(4, specs.size());
        for (AnnotatedToolSpec spec : specs.values()) {
            ToolSchemaValidator.validateInput(spec.inputSchema(), spec.name() + " input");
            ToolSchemaValidator.validateTypedOutput(spec.outputSchema(), spec.name() + " output");
        }
    }

    @Test
    void headlessAdapterPublishesTheExactAnnotatedReasonerContract() {
        for (AnnotatedToolSpec spec : reasonerSpecs().values()) {
            HeadlessToolCatalog.Definition definition = HeadlessToolCatalog.definition(spec.name());
            assertEquals(spec.description(), definition.description(), spec.name());
            assertEquals(spec.inputSchema(), definition.inputSchema(), spec.name());
            assertEquals(spec.outputSchema(), definition.outputSchema(), spec.name());
            assertEquals(ToolContractSchemas.errorSchema(), definition.errorSchema(), spec.name());
        }
    }
}
