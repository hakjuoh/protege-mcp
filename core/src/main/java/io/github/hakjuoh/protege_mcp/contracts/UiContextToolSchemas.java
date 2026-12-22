package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.array;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.bool;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boolType;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integer;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integerWithDesc;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.nullableObject;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.nullableString;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.object;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.string;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.stringWithDesc;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict input/output JSON Schemas for reading Protégé Desktop UI workspace and panel context. */
public final class UiContextToolSchemas {

    public static final String TOOL_GET_UI_CONTEXT = "get_ui_context";
    public static final Set<String> NAMES = Set.of(TOOL_GET_UI_CONTEXT);

    private UiContextToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return "Read the current Protégé Desktop UI workspace and panel context, including the active "
                + "tab, last non-assistant working tab, open tabs and visible views (with showing, "
                + "view_mode Asserted/Inferred, pinned, and synchronizing flags), selected entity, "
                + "selected axiom, selected OWL object, per-entity-type last selections, recent "
                + "selection history, breadcrumb hierarchy trail, active entity renderer, hidden "
                + "annotation IRIs, and workspace/reasoner summary. Strictly read-only; returns "
                + "ui_available=false when no Protégé Desktop OWLWorkspace is attached.";
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("tab_id", stringWithDesc(1, 256,
                "Optional Protégé workspace tab ID or label whose panels to inspect in 'views'. "
                        + "When omitted, inspects the active tab (or the last non-assistant tab "
                        + "when the Ontology Assistant tab is currently active)."));
        p.put("include_all_tabs", bool(
                "When true, include each open tab's panel list under open_tabs[].views (default false)."));
        p.put("history_limit", integerWithDesc(0, 25,
                "Maximum number of recent Protégé UI entity selections to return in "
                        + "recent_selections (default 10; 0 omits history entries)."));
        return object(p, List.of());
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> uiEntityRef = uiEntityRefSchema();
        Map<String, Object> nullableUiEntityRef = nullableObject(uiEntityRefProperties());
        Map<String, Object> viewSchema = viewSchema();

        Map<String, Object> activeTabProps = new LinkedHashMap<>();
        activeTabProps.put("id", string(1, 256));
        activeTabProps.put("label", string(0, 256));
        activeTabProps.put("assistant_tab", boolType());

        Map<String, Object> lastTabProps = new LinkedHashMap<>();
        lastTabProps.put("id", string(1, 256));
        lastTabProps.put("label", string(0, 256));

        Map<String, Object> openTabProps = new LinkedHashMap<>();
        openTabProps.put("id", string(1, 256));
        openTabProps.put("label", string(0, 256));
        openTabProps.put("active", boolType());
        openTabProps.put("assistant_tab", boolType());
        openTabProps.put("view_count", integer(0, 256));
        openTabProps.put("views", array(viewSchema, 64));
        Map<String, Object> openTabSchema = object(openTabProps,
                List.of("id", "label", "active", "assistant_tab", "view_count"));

        Map<String, Object> selectedAxiomProps = new LinkedHashMap<>();
        selectedAxiomProps.put("axiom_type", string(1, 128));
        selectedAxiomProps.put("manchester", string(0, 65536));
        selectedAxiomProps.put("ontology_iri", nullableString(1, 4096));

        Map<String, Object> selectedObjectProps = new LinkedHashMap<>();
        selectedObjectProps.put("object_type", string(1, 64));
        selectedObjectProps.put("manchester", string(0, 65536));

        Map<String, Object> lastByTypeProps = new LinkedHashMap<>();
        lastByTypeProps.put("class", nullableUiEntityRef);
        lastByTypeProps.put("object_property", nullableUiEntityRef);
        lastByTypeProps.put("data_property", nullableUiEntityRef);
        lastByTypeProps.put("annotation_property", nullableUiEntityRef);
        lastByTypeProps.put("individual", nullableUiEntityRef);
        lastByTypeProps.put("datatype", nullableUiEntityRef);

        Map<String, Object> breadcrumbProps = new LinkedHashMap<>();
        breadcrumbProps.put("label", string(0, 4096));
        breadcrumbProps.put("iri", nullableString(1, 4096));
        breadcrumbProps.put("entity_type", nullableString(1, 64));
        breadcrumbProps.put("relationship", nullableString(0, 4096));
        Map<String, Object> breadcrumbSchema = object(breadcrumbProps, List.of("label"));

        Map<String, Object> rendererProps = new LinkedHashMap<>();
        rendererProps.put("renderer_name", string(1, 256));
        rendererProps.put("display_mode", string(1, 64));

        Map<String, Object> reasonerProps = new LinkedHashMap<>();
        reasonerProps.put("name", nullableString(1, 256));
        reasonerProps.put("status", string(1, 64));
        reasonerProps.put("classified", boolType());
        reasonerProps.put("in_progress", boolType());

        Map<String, Object> workspaceProps = new LinkedHashMap<>();
        workspaceProps.put("active_ontology_iri", nullableString(1, 4096));
        workspaceProps.put("active_ontology_dirty", boolType());
        workspaceProps.put("loaded_ontology_count", integer(0, 10000));
        workspaceProps.put("dirty_ontology_iris", array(string(1, 4096), 256));
        workspaceProps.put("reasoner", object(reasonerProps,
                List.of("status", "classified", "in_progress")));

        Map<String, Object> p = new LinkedHashMap<>();
        p.put("ui_available", boolType());
        p.put("active_tab", nullableObject(activeTabProps));
        p.put("last_non_assistant_tab", nullableObject(lastTabProps));
        p.put("inspected_tab_id", nullableString(1, 256));
        p.put("open_tabs", array(openTabSchema, 64));
        p.put("views", array(viewSchema, 64));
        p.put("selected_entity", nullableUiEntityRef);
        p.put("selected_axiom", nullableObject(selectedAxiomProps));
        p.put("selected_object", nullableObject(selectedObjectProps));
        p.put("last_selected_by_type", object(lastByTypeProps, List.of()));
        p.put("recent_selections", array(uiEntityRef, 25));
        p.put("breadcrumb_trail", array(breadcrumbSchema, 64));
        p.put("renderer", nullableObject(rendererProps));
        p.put("hidden_annotation_iris", array(string(1, 4096), 128));
        p.put("workspace", object(workspaceProps,
                List.of("active_ontology_dirty", "loaded_ontology_count",
                        "dirty_ontology_iris", "reasoner")));
        p.put("message", string(0, 4096));
        return object(p, List.of("ui_available", "open_tabs", "views", "last_selected_by_type",
                "recent_selections", "breadcrumb_trail", "hidden_annotation_iris",
                "workspace", "message"));
    }

    private static Map<String, Object> uiEntityRefProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("iri", string(1, 4096));
        props.put("entity_type", string(1, 64));
        props.put("label", nullableString(0, 4096));
        props.put("rendered_name", nullableString(0, 4096));
        return props;
    }

    private static Map<String, Object> uiEntityRefSchema() {
        return object(uiEntityRefProperties(), List.of("iri", "entity_type"));
    }

    private static Map<String, Object> viewSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", string(1, 256));
        props.put("name", string(0, 256));
        props.put("showing", boolType());
        props.put("view_mode", nullableString(1, 64));
        props.put("pinned", boolType());
        props.put("synchronizing", boolType());
        return object(props, List.of("id", "name", "showing", "pinned", "synchronizing"));
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown UI context tool: " + name);
        }
    }
}
