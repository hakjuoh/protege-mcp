package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contract for syntactic-locality module extraction
 * ({@code extract_module}).
 */
public interface ModuleToolApi {

    @McpTool(
            tool = BuiltInTool.EXTRACT_MODULE,
            title = "Extract Module",
            description = "Extract a locality-based MODULE — a self-contained subset of the "
                    + "ontology that preserves everything the seed terms entail — using syntactic "
                    + "locality (STAR, BOT, or TOP). By default the module is loaded as a new "
                    + "ontology in the workspace with source prefix bindings inherited; pass "
                    + "'path' to save it to a file instead.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    ExtractModuleOutput extractModule(ExtractModuleInput input);

    // ---- Input ----

    record ExtractModuleInput(
            @Param(required = true, maxItems = 5000,
                    description = "Seed entities: names or full IRIs (classes, properties, individuals). A punned IRI contributes every sense.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> signature,

            @JsonProperty("module_type")
            @Param(enumValues = {"STAR", "BOT", "TOP"},
                    description = "STAR (default) | BOT | TOP.")
            String moduleType,

            @Param(enumValues = {"imports_closure", "active"},
                    description = "imports_closure (default) | active — which axioms to extract from.")
            String source,

            @Param(minLength = 1, maxLength = 2048,
                    description = "IRI for the new module ontology (optional; anonymous if omitted).")
            String iri,

            @Param(minLength = 1, maxLength = 4096,
                    description = "File to save the module to (save instead of loading into the workspace); format inferred from the extension.")
            String path,

            @JsonProperty("copy_prefixes")
            @Param(description = "Copy prefix bindings from the source ontology/closure into the extracted module's document format (default true).")
            Boolean copyPrefixes,

            @JsonProperty("timeout_ms")
            @Param(min = 1, max = 3_600_000,
                    description = "Time budget in ms for the on-EDT phases (default 60000).")
            Integer timeoutMs) {
    }

    // ---- Output ----

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ModuleIdentityOutput(
            @Param(nullable = true, minLength = 0, maxLength = 4096,
                    description = "Module ontology IRI, or null if anonymous.")
            String iri,

            @Param(required = true, description = "True when the extracted module has no explicit ontology IRI.")
            boolean anonymous) {
    }

    record ModuleSeedsOutput(
            @Param(required = true, min = 0, max = 100_000,
                    description = "Count of requested seed references.")
            int requested,

            @Param(required = true, min = 0, max = 100_000,
                    description = "Count of resolved seed entities.")
            int resolved,

            @Param(required = true, maxItems = 5000,
                    description = "Seed references that did not resolve to any entity in scope.")
            @Items(minLength = 0, maxLength = 2048)
            List<String> unresolved) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExtractModuleOutput(
            @Param(required = true, description = "Extracted module ontology coordinates.")
            ModuleIdentityOutput module,

            @JsonProperty("module_type")
            @Param(required = true, minLength = 1, maxLength = 32,
                    description = "Syntactic locality module type applied (STAR, BOT, or TOP).")
            String moduleType,

            @Param(required = true, minLength = 1, maxLength = 32,
                    description = "Source axiom scope used (imports_closure or active).")
            String source,

            @Param(required = true, description = "Seed resolution summary.")
            ModuleSeedsOutput seeds,

            @Param(required = true, min = 0, max = 10_000_000,
                    description = "Number of axioms in the extracted module.")
            int axioms,

            @Param(required = true, min = 0, max = 1_000_000,
                    description = "Number of distinct OWL entities in the extracted module signature.")
            int entities,

            @JsonProperty("prefixes_copied")
            @Param(min = 0, max = 10_000,
                    description = "Number of prefix bindings copied from the source scope when copy_prefixes=true.")
            Integer prefixesCopied,

            @Param(description = "True when saved directly to a file via path.")
            Boolean saved,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Target file path written when path was supplied.")
            String path,

            @Param(minLength = 1, maxLength = 128,
                    description = "OWL serialization format used when path was supplied.")
            String format,

            @Param(minLength = 1, maxLength = 64,
                    description = "Delivery target when loaded into the workspace ('workspace').")
            String loaded,

            @Param(minLength = 0, maxLength = 4096,
                    description = "Informational note.")
            String note) {
    }
}
