package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contract for loading and reloading OWL ontology documents
 * ({@code load_ontology}).
 */
public interface OntologyLoadToolApi {

    @McpTool(
            tool = BuiltInTool.LOAD_ONTOLOGY,
            title = "Load Ontology",
            description = "Load an OWL ontology document from a local path or IRI into the "
                    + "workspace (or omit 'source' with reload=true to reload the active ontology; "
                    + "supports keep_active, reload, force dirty-state protection, missing_imports, "
                    + "and request-level network control).",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = true)
    LoadOntologyOutput loadOntology(LoadOntologyInput input);

    record LoadOntologyInput(
            @Param(description = "Local path, file: IRI, or http(s) document IRI (optional when reload=true; project-confined offline path in headless stdio).")
            String source,

            @JsonProperty("keep_active")
            @Param(description = "Keep current active ontology unchanged (default false).")
            Boolean keepActive,

            @JsonProperty("connection_timeout_ms")
            @Param(description = "Connection timeout in ms (default 15000).")
            Integer connectionTimeoutMs,

            @JsonProperty("missing_imports")
            @Param(enumValues = {"warn", "error", "silent"},
                    description = "Missing-import policy: warn (default; report and continue), error (fail without changing session state), or silent.")
            String missingImports,

            @Param(enumValues = {"deny", "allow"},
                    description = "Optional request-level network control (always deny in headless stdio).")
            String network,

            @Param(description = "Reload if already open (default false).")
            Boolean reload,

            @Param(description = "Discard unsaved dirty edits when reloading (default false).")
            Boolean force) {
    }

    record ActiveOntologyCountsOutput(
            @Param(required = true, description = "Total axioms in the active ontology.")
            int axioms,

            @JsonProperty("logical_axioms")
            @Param(required = true, description = "Logical axioms in the active ontology.")
            int logicalAxioms,

            @JsonProperty("direct_imports")
            @Param(required = true, description = "Direct owl:imports declarations in the active ontology.")
            int directImports,

            @JsonProperty("ontology_annotations")
            @Param(required = true, description = "Ontology header annotations in the active ontology.")
            int ontologyAnnotations) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record UnresolvedImportDetailOutput(
            @Param(required = true, description = "Unresolved import IRI.")
            String iri,

            @Param(required = true, description = "Failure category or reason code.")
            String reason,

            @Param(nullable = true, description = "Human-readable failure detail, or null.")
            String detail) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LoadOntologyOutput(
            @JsonProperty("loaded_document")
            @Param(required = true, description = "Normalized source path or document IRI loaded.")
            String loadedDocument,

            @JsonProperty("loaded_ontology")
            @Param(required = true, description = "Loaded ontology label or IRI.")
            String loadedOntology,

            @JsonProperty("loaded_axioms")
            @Param(required = true, description = "Axiom count in the loaded ontology.")
            int loadedAxioms,

            @JsonProperty("active_ontology")
            @Param(required = true, description = "Active ontology label or IRI after load.")
            String activeOntology,

            @JsonProperty("kept_active")
            @Param(required = true, description = "True when the previously active ontology remained active.")
            boolean keptActive,

            @Param(required = true, description = "True when an existing open ontology was reloaded.")
            boolean reloaded,

            @Param(required = true, description = "True when force=true was requested.")
            boolean forced,

            @JsonProperty("dirty_discarded")
            @Param(required = true, description = "True when unsaved dirty edits were discarded during reload.")
            boolean dirtyDiscarded,

            @JsonProperty("document_iri")
            @Param(nullable = true, description = "Bound document IRI, or null.")
            String documentIri,

            @Param(required = true, description = "Axiom and import counts of the resulting active ontology.")
            ActiveOntologyCountsOutput active,

            @JsonProperty("added_ontologies")
            @Param(required = true, description = "Number of newly added ontologies in the workspace.")
            int addedOntologies,

            @JsonProperty("already_loaded")
            @Param(required = true, description = "Number of closure ontologies that were already loaded.")
            int alreadyLoaded,

            @JsonProperty("workspace_ontologies")
            @Param(required = true, description = "Total ontologies now loaded in the workspace.")
            int workspaceOntologies,

            @JsonProperty("missing_imports_mode")
            @Param(required = true, description = "Applied missing_imports policy (warn, error, or silent).")
            String missingImportsMode,

            @JsonProperty("resolved_imports")
            @Param(required = true, description = "Resolved import IRIs or import resolution descriptors.")
            @Items(anyOf = {String.class, Map.class}, jsonDepth = 3)
            List<Object> resolvedImports,

            @JsonProperty("unresolved_imports")
            @Param(required = true, description = "Unresolved import IRIs reported under missing_imports_mode.")
            List<String> unresolvedImports,

            @JsonProperty("unresolved_import_details")
            @Param(description = "Structured diagnostics for unresolved or network-blocked imports.")
            List<UnresolvedImportDetailOutput> unresolvedImportDetails,

            @JsonProperty("catalog_stub")
            @Param(jsonDepth = 3, description = "Offline catalog-v001.xml mapping stub when imports were network-blocked.")
            Map<String, Object> catalogStub,

            @Param(required = true, description = "Undo-stack and reload lifecycle note.")
            String note) {
    }
}
