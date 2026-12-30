package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contract for unsatisfiable class reporting
 * ({@code get_unsatisfiable_classes}).
 */
public interface ReasonerQueryToolApi {

    @McpTool(
            tool = BuiltInTool.GET_UNSATISFIABLE_CLASSES,
            title = "Get Unsatisfiable Classes",
            description = "List unsatisfiable (equivalent to owl:Nothing) classes from the "
                    + "classified reasoner. If the whole ontology is INCONSISTENT, use "
                    + "explain_inconsistency instead.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    GetUnsatisfiableClassesOutput getUnsatisfiableClasses(GetUnsatisfiableClassesInput input);

    record GetUnsatisfiableClassesInput(
            @JsonProperty("classify_root_causes")
            @Param(description = "Partition unsatisfiable classes into root vs derived causes (default false).")
            Boolean classifyRootCauses) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GetUnsatisfiableClassesOutput(
            @Param(required = true, description = "Total unsatisfiable named classes (excluding owl:Nothing).")
            int count,

            @Param(required = true, description = "Unsatisfiable class descriptors.")
            List<ReadToolApi.EntityRefOutput> items,

            @Param(description = "Number of omitted items when truncated.")
            Integer truncated,

            @Param(required = true, description = "True when no named classes are unsatisfiable.")
            boolean coherent,

            @JsonProperty("root_cause_analysis")
            @Param(jsonDepth = 4, description = "Root vs. derived unsatisfiability partition when classify_root_causes=true.")
            Map<String, Object> rootCauseAnalysis) {
    }
}
