package io.github.hakjuoh.protege_mcp.tools;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Live Protégé Desktop workspace, panel, and selection inspection tool ({@code get_ui_context}).
 */
final class UiContextTools {

    static final String TOOL_GET_UI_CONTEXT = BuiltInTool.GET_UI_CONTEXT.wireName();
    private static final ObjectMapper JSON = ContractJson.mapper();
    private static final int DEFAULT_HISTORY_LIMIT = 10;
    private static final int MAX_HISTORY_LIMIT = UiContextTracker.MAX_RECENT_SELECTIONS;

    private final ToolContext ctx;

    UiContextTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    @McpTool(
            tool = BuiltInTool.GET_UI_CONTEXT,
            title = "Get UI Context",
            description = "Read the current Protégé Desktop UI workspace and panel context, "
                    + "including the active tab, last non-assistant working tab, open tabs and "
                    + "visible views (with showing, view_mode Asserted/Inferred, pinned, and "
                    + "synchronizing flags), selected entity, selected axiom, selected OWL object, "
                    + "per-entity-type last selections, recent selection history, breadcrumb "
                    + "hierarchy trail, active entity renderer, hidden annotation IRIs, and "
                    + "workspace/reasoner summary. Strictly read-only; returns ui_available=false "
                    + "when no Protégé Desktop OWLWorkspace is attached.",
            readOnly = true,
            idempotent = true)
    public GetUiContextOutput getUiContext(GetUiContextInput input) {
        String tabId = input.tabId();
        boolean includeAllTabs = Boolean.TRUE.equals(input.includeAllTabs());
        int historyLimit = input.historyLimit() == null ? DEFAULT_HISTORY_LIMIT : input.historyLimit();
        if (historyLimit < 0 || historyLimit > MAX_HISTORY_LIMIT) {
            throw new ToolArgException("history_limit must be between 0 and "
                    + MAX_HISTORY_LIMIT + " (got " + historyLimit + ").");
        }
        UiContextGateway.Options options = new UiContextGateway.Options(
                tabId == null || tabId.isBlank() ? null : tabId.trim(),
                includeAllTabs,
                historyLimit);
        UiContextGateway gateway = ctx.uiContextGateway();
        Map<String, Object> raw = ctx.access().compute(mm -> gateway.readContext(mm, options));
        return JSON.convertValue(raw, GetUiContextOutput.class);
    }

    public record GetUiContextInput(
            @JsonProperty("tab_id")
            @Param(minLength = 1, maxLength = 256,
                    description = "Optional Protégé workspace tab ID or label whose panels to "
                            + "inspect in 'views'. When omitted, inspects the active tab (or the "
                            + "last non-assistant tab when the Ontology Assistant tab is currently "
                            + "active).")
            String tabId,

            @JsonProperty("include_all_tabs")
            @Param(description = "When true, include each open tab's panel list under open_tabs[].views (default false).")
            Boolean includeAllTabs,

            @JsonProperty("history_limit")
            @Param(min = 0, max = 25,
                    description = "Maximum number of recent Protégé UI entity selections to return "
                            + "in recent_selections (default 10; 0 omits history entries).")
            Integer historyLimit) {
    }

    public record GetUiContextOutput(
            @JsonProperty("ui_available")
            @Param(required = true, description = "True when a live Protégé Desktop OWLWorkspace is attached.")
            boolean uiAvailable,

            @JsonProperty("active_tab")
            @Param(nullable = true, description = "Currently selected workspace tab, or null when UI is unavailable.")
            ActiveTab activeTab,

            @JsonProperty("last_non_assistant_tab")
            @Param(nullable = true, description = "Most recently visited non-assistant workspace tab, or null.")
            TabRef lastNonAssistantTab,

            @JsonProperty("inspected_tab_id")
            @Param(nullable = true, minLength = 1, maxLength = 256,
                    description = "Workspace tab ID whose panels are reported in 'views', or null.")
            String inspectedTabId,

            @JsonProperty("open_tabs")
            @Param(required = true, maxItems = 64,
                    description = "All currently open Protégé workspace tabs.")
            List<OpenTab> openTabs,

            @Param(required = true, maxItems = 64,
                    description = "Panels/views within the inspected workspace tab.")
            List<ViewSummary> views,

            @JsonProperty("selected_entity")
            @Param(nullable = true, description = "Currently selected OWL entity in the workspace, or null.")
            NullableUiEntityRef selectedEntity,

            @JsonProperty("selected_axiom")
            @Param(nullable = true, description = "Currently selected OWL axiom instance, or null.")
            SelectedAxiom selectedAxiom,

            @JsonProperty("selected_object")
            @Param(nullable = true, description = "Currently selected OWL object rendered in Manchester syntax, or null.")
            SelectedObject selectedObject,

            @JsonProperty("last_selected_by_type")
            @Param(required = true, description = "Most recently selected entity per OWL entity kind.")
            LastSelectedByType lastSelectedByType,

            @JsonProperty("recent_selections")
            @Param(required = true, maxItems = 25,
                    description = "Most-recent-first bounded history of selected entities.")
            List<UiEntityRef> recentSelections,

            @JsonProperty("breadcrumb_trail")
            @Param(required = true, maxItems = 64,
                    description = "Hierarchy breadcrumb trail leading to the selected entity.")
            List<BreadcrumbEntry> breadcrumbTrail,

            @Param(nullable = true, description = "Active entity renderer configuration, or null.")
            RendererSummary renderer,

            @JsonProperty("hidden_annotation_iris")
            @Param(required = true, maxItems = 128,
                    description = "Annotation property IRIs hidden by Protégé UI preferences.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> hiddenAnnotationIris,

            @Param(required = true, description = "Loaded workspace ontologies and reasoner status summary.")
            WorkspaceSummary workspace,

            @Param(required = true, minLength = 0, maxLength = 4096,
                    description = "Human-readable status summary of the UI context read.")
            String message) {
    }

    public record ActiveTab(
            @Param(minLength = 1, maxLength = 256, description = "Protégé workspace tab identifier.")
            String id,
            @Param(minLength = 0, maxLength = 256, description = "Display label of the workspace tab.")
            String label,
            @JsonProperty("assistant_tab")
            @Param(description = "True if this tab is the Ontology Assistant tab.")
            Boolean assistantTab) {
    }

    public record TabRef(
            @Param(minLength = 1, maxLength = 256, description = "Protégé workspace tab identifier.")
            String id,
            @Param(minLength = 0, maxLength = 256, description = "Display label of the workspace tab.")
            String label) {
    }

    public record OpenTab(
            @Param(required = true, minLength = 1, maxLength = 256, description = "Protégé workspace tab identifier.")
            String id,
            @Param(required = true, minLength = 0, maxLength = 256, description = "Display label of the workspace tab.")
            String label,
            @Param(required = true, description = "True if this tab is currently active.")
            boolean active,
            @JsonProperty("assistant_tab")
            @Param(required = true, description = "True if this tab is the Ontology Assistant tab.")
            boolean assistantTab,
            @JsonProperty("view_count")
            @Param(required = true, min = 0, max = 256, description = "Number of panels/views docked in this tab.")
            int viewCount,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Param(maxItems = 64, description = "Docked views in this tab (populated when include_all_tabs=true).")
            List<ViewSummary> views) {
    }

    public record ViewSummary(
            @Param(required = true, minLength = 1, maxLength = 256, description = "Protégé view plugin identifier.")
            String id,
            @Param(required = true, minLength = 0, maxLength = 256, description = "Visible panel title.")
            String name,
            @Param(required = true, description = "True when the view is currently showing on screen.")
            boolean showing,
            @JsonProperty("view_mode")
            @Param(nullable = true, minLength = 1, maxLength = 64,
                    description = "Asserted/Inferred view mode when applicable, or null.")
            String viewMode,
            @Param(required = true, description = "True when the view is pinned to a fixed entity.")
            boolean pinned,
            @Param(required = true, description = "True when the view synchronizes with global workspace selection.")
            boolean synchronizing) {
    }

    public record UiEntityRef(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Full entity IRI.")
            String iri,
            @JsonProperty("entity_type")
            @Param(required = true, minLength = 1, maxLength = 64, description = "OWL entity type wire name.")
            String entityType,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Preferred rdfs:label or null.")
            String label,
            @JsonProperty("rendered_name")
            @Param(nullable = true, minLength = 0, maxLength = 4096,
                    description = "Name produced by the active Protégé entity renderer, or null.")
            String renderedName) {
    }

    public record NullableUiEntityRef(
            @Param(minLength = 1, maxLength = 4096, description = "Full entity IRI.")
            String iri,
            @JsonProperty("entity_type")
            @Param(minLength = 1, maxLength = 64, description = "OWL entity type wire name.")
            String entityType,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Preferred rdfs:label or null.")
            String label,
            @JsonProperty("rendered_name")
            @Param(nullable = true, minLength = 0, maxLength = 4096,
                    description = "Name produced by the active Protégé entity renderer, or null.")
            String renderedName) {
    }

    public record SelectedAxiom(
            @JsonProperty("axiom_type")
            @Param(minLength = 1, maxLength = 128, description = "OWL axiom type name.")
            String axiomType,
            @Param(minLength = 0, maxLength = 65536, description = "Manchester syntax rendering of the axiom.")
            String manchester,
            @JsonProperty("ontology_iri")
            @Param(nullable = true, minLength = 1, maxLength = 4096,
                    description = "IRI of the ontology containing the selected axiom, or null.")
            String ontologyIri) {
    }

    public record SelectedObject(
            @JsonProperty("object_type")
            @Param(minLength = 1, maxLength = 64, description = "Kind of selected OWL object.")
            String objectType,
            @Param(minLength = 0, maxLength = 65536, description = "Manchester syntax rendering of the selected object.")
            String manchester) {
    }

    public record LastSelectedByType(
            @JsonProperty("class")
            @Param(nullable = true, description = "Last selected OWL class, or null.")
            NullableUiEntityRef owlClass,
            @JsonProperty("object_property")
            @Param(nullable = true, description = "Last selected OWL object property, or null.")
            NullableUiEntityRef objectProperty,
            @JsonProperty("data_property")
            @Param(nullable = true, description = "Last selected OWL data property, or null.")
            NullableUiEntityRef dataProperty,
            @JsonProperty("annotation_property")
            @Param(nullable = true, description = "Last selected OWL annotation property, or null.")
            NullableUiEntityRef annotationProperty,
            @Param(nullable = true, description = "Last selected OWL named individual, or null.")
            NullableUiEntityRef individual,
            @Param(nullable = true, description = "Last selected OWL datatype, or null.")
            NullableUiEntityRef datatype) {
    }

    public record BreadcrumbEntry(
            @Param(required = true, minLength = 0, maxLength = 4096, description = "Rendered breadcrumb step label.")
            String label,
            @Param(nullable = true, minLength = 1, maxLength = 4096, description = "Entity IRI for this step, or null.")
            String iri,
            @JsonProperty("entity_type")
            @Param(nullable = true, minLength = 1, maxLength = 64, description = "Entity type for this step, or null.")
            String entityType,
            @Param(nullable = true, minLength = 0, maxLength = 4096,
                    description = "Connecting relation from the previous step, or null.")
            String relationship) {
    }

    public record RendererSummary(
            @JsonProperty("renderer_name")
            @Param(minLength = 1, maxLength = 256, description = "Simple class name of the active entity renderer.")
            String rendererName,
            @JsonProperty("display_mode")
            @Param(minLength = 1, maxLength = 64, description = "Normalized display mode classification.")
            String displayMode) {
    }

    public record ReasonerSummary(
            @Param(nullable = true, minLength = 1, maxLength = 256, description = "Active reasoner name, or null.")
            String name,
            @Param(required = true, minLength = 1, maxLength = 64, description = "Current reasoner status.")
            String status,
            @Param(required = true, description = "True if the active ontology is classified.")
            boolean classified,
            @JsonProperty("in_progress")
            @Param(required = true, description = "True while a classification run is in progress.")
            boolean inProgress) {
    }

    public record WorkspaceSummary(
            @JsonProperty("active_ontology_iri")
            @Param(nullable = true, minLength = 1, maxLength = 4096,
                    description = "Active ontology IRI, or null for an anonymous ontology.")
            String activeOntologyIri,
            @JsonProperty("active_ontology_dirty")
            @Param(required = true, description = "True when the active ontology has unsaved edits.")
            boolean activeOntologyDirty,
            @JsonProperty("loaded_ontology_count")
            @Param(required = true, min = 0, max = 10000, description = "Total ontologies loaded in the workspace.")
            int loadedOntologyCount,
            @JsonProperty("dirty_ontology_iris")
            @Param(required = true, maxItems = 256, description = "IRIs of loaded ontologies with unsaved edits.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> dirtyOntologyIris,
            @Param(required = true, description = "Current workspace reasoner status summary.")
            ReasonerSummary reasoner) {
    }
}
