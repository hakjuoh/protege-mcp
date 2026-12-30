package io.github.hakjuoh.protege_mcp.tools;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.qc.ShaclValidationService;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Tool registration and legacy exception adapter for shared offline SHACL validation. */
public final class ShaclTools {

    private final ToolContext context;

    ShaclTools(ToolContext context) {
        this.context = context;
    }

    public static void register(ToolRegistry tools, ToolContext context) {
        tools.registerAnnotated(new ShaclTools(context));
    }

    record ShaclValidateInput(
            @Param(description = "SHACL shapes graph as Turtle text (inline). Either this or 'shapes_path' is required.")
            String shapes,

            @JsonProperty("shapes_path")
            @Param(description = "Path to a LOCAL SHACL shapes document (Turtle/RDF-XML/etc.). Alternative to 'shapes'.")
            String shapesPath,

            @JsonProperty("include_inferred")
            @Param(description = "Validate over the active reasoner's inferred triples (default false; requires a classified reasoner).")
            Boolean includeInferred,

            @Param(description = "Max validation results to return (default 1000).")
            Integer limit,

            @JsonProperty("timeout_ms")
            @Param(description = "Time budget in ms for snapshot and SHACL validation (default 120000).")
            Integer timeoutMs) {
    }

    @McpTool(
            tool = BuiltInTool.SHACL_VALIDATE,
            title = "Shacl Validate",
            description = "Validate the active ontology (its imports-closure RDF) against a "
                    + "SHACL shapes graph using the embedded Apache Jena SHACL engine. Provide "
                    + "shapes inline as Turtle in 'shapes' or a local file path in 'shapes_path' "
                    + "(remote fetch is disabled). Set include_inferred=true to validate over "
                    + "materialised reasoner inferences.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public CallToolResult shaclValidate(ShaclValidateInput input) {
        McpSyncServerExchange executor = ToolRegistry.currentExchange();
        Map<String, Object> arguments = Tools.toArgMap(input);
        String shapesText = Tools.optString(arguments, "shapes");
        String shapesPath = Tools.optString(arguments, "shapes_path");
        if (!isBlank(shapesPath)) {
            shapesPath = DirectAccessPolicy.resolve(context, executor)
                    .readPath(shapesPath).toString();
        }
        boolean includeInferred = Tools.optBool(arguments, "include_inferred", false);
        int limit = Tools.optInt(arguments, "limit", 1000);
        int timeout = Tools.optPositiveInt(arguments, "timeout_ms", 120_000);
        if (isBlank(shapesText) && isBlank(shapesPath)) {
            return Tools.error("Provide a SHACL shapes graph: pass 'shapes' (inline Turtle) or "
                    + "'shapes_path' (a local file).");
        }
        final int snapshotTimeout = timeout;
        byte[] dataTurtle = context.access().compute(modelManager -> SparqlTools.toTurtleBytes(
                SparqlTools.snapshot(modelManager, includeInferred).ontology()), snapshotTimeout);
        return Tools.ok(validate(dataTurtle, shapesText, shapesPath, limit, snapshotTimeout));
    }

    static Map<String, Object> validate(byte[] dataTurtle, String shapesText,
            String shapesPath, int limit) {
        return validate(dataTurtle, shapesText, shapesPath, limit, 0L);
    }

    static Map<String, Object> validate(byte[] dataTurtle, String shapesText,
            String shapesPath, int limit, long timeoutMs) {
        return validate(dataTurtle, shapesText, shapesPath, limit, timeoutMs, null);
    }

    static Map<String, Object> validate(byte[] dataTurtle, String shapesText,
            String shapesPath, int limit, long timeoutMs, Collection<String> identitiesOut) {
        try {
            ShaclValidationService.Validation validation = ShaclValidationService.validate(
                    dataTurtle, shapesText, shapesPath, limit, timeoutMs);
            if (identitiesOut != null) identitiesOut.addAll(validation.gatingIdentities());
            return validation.report();
        } catch (ShaclValidationService.ValidationException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    static Map<String, Object> validate(byte[] dataTurtle, List<Path> shapesPaths,
            int limit, long timeoutMs) {
        return validate(dataTurtle, shapesPaths, limit, timeoutMs, null);
    }

    static Map<String, Object> validate(byte[] dataTurtle, List<Path> shapesPaths,
            int limit, long timeoutMs, Collection<String> identitiesOut) {
        try {
            ShaclValidationService.Validation validation = ShaclValidationService.validate(
                    dataTurtle, shapesPaths, limit, timeoutMs);
            if (identitiesOut != null) identitiesOut.addAll(validation.gatingIdentities());
            return validation.report();
        } catch (ShaclValidationService.ValidationException error) {
            throw new ToolArgException(error.getMessage());
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
