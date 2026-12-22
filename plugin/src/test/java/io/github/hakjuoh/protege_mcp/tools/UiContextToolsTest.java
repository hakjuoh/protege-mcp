package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.protege.editor.core.ui.workspace.WorkspaceTab;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.util.OWLAxiomInstance;
import org.protege.editor.owl.ui.breadcrumb.Breadcrumb;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.UiContextToolSchemas;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class UiContextToolsTest {

    private static final String NS = "https://example.org/ui-context#";

    @Test
    @SuppressWarnings("unchecked")
    void getUiContextSupportsUnavailableFallbackAndFullPanelSnapshot() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/ui-context"));
        OWLClass animal = df.getOWLClass(IRI.create(NS + "Animal"));
        OWLClass dog = df.getOWLClass(IRI.create(NS + "Dog"));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(dog, animal));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), dog.getIRI(), df.getOWLLiteral("Domestic Dog", "en")));

        OWLModelManager mm = FakeModelManager.over(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));

        var specs = ToolCatalog.buildAll(ctx);
        var uiSpec = specs.stream()
                .filter(s -> UiContextToolSchemas.TOOL_GET_UI_CONTEXT.equals(s.tool().name()))
                .findFirst()
                .orElseThrow();

        // 1. Default gateway without an attached OWLWorkspace returns ui_available=false + model summary
        CallToolResult unavail = uiSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest(UiContextToolSchemas.TOOL_GET_UI_CONTEXT, Map.of()));
        assertFalse(Boolean.TRUE.equals(unavail.isError()));
        Map<String, Object> unavailBody = (Map<String, Object>) unavail.structuredContent();
        assertEquals(false, unavailBody.get("ui_available"));
        assertEquals(List.of(), unavailBody.get("open_tabs"));
        assertEquals(List.of(), unavailBody.get("views"));
        Map<String, Object> ws = (Map<String, Object>) unavailBody.get("workspace");
        assertEquals("https://example.org/ui-context", ws.get("active_ontology_iri"));
        assertEquals(1, ws.get("loaded_ontology_count"));
        validateOutputSchema(unavailBody);

        // 2. Inject headless UiContextGateway stub and verify options + rich panel snapshot
        AtomicReference<UiContextGateway.Options> seenOptions = new AtomicReference<>();
        ctx.setUiContextGateway((modelMgr, options) -> {
            seenOptions.set(options);
            Map<String, Object> dogRef = UiContextGateway.ProtegeDefault.renderEntity(modelMgr, dog);
            Map<String, Object> animalRef = UiContextGateway.ProtegeDefault.renderEntity(modelMgr, animal);
            Map<String, Object> lastByType = new LinkedHashMap<>();
            lastByType.put("class", dogRef);
            lastByType.put("object_property", null);
            lastByType.put("data_property", null);
            lastByType.put("annotation_property", null);
            lastByType.put("individual", null);
            lastByType.put("datatype", null);

            List<Map<String, Object>> entityViews = List.of(
                    Map.of("id", "org.protege.editor.owl.OWLAssertedClassHierarchy",
                            "name", "Class hierarchy",
                            "showing", true,
                            "view_mode", "Asserted",
                            "pinned", false,
                            "synchronizing", true),
                    Map.of("id", "org.protege.editor.owl.OWLClassDescription",
                            "name", "Description",
                            "showing", true,
                            "view_mode", "Inferred",
                            "pinned", true,
                            "synchronizing", false));

            Map<String, Object> entitiesTab = new LinkedHashMap<>();
            entitiesTab.put("id", "org.protege.editor.owl.OWLEntitiesTab");
            entitiesTab.put("label", "Entities");
            entitiesTab.put("active", false);
            entitiesTab.put("assistant_tab", false);
            entitiesTab.put("view_count", entityViews.size());
            if (options.includeAllTabs()) {
                entitiesTab.put("views", entityViews);
            }

            Map<String, Object> assistantTab = new LinkedHashMap<>();
            assistantTab.put("id", UiContextTracker.ASSISTANT_TAB_ID);
            assistantTab.put("label", UiContextTracker.ASSISTANT_TAB_LABEL);
            assistantTab.put("active", true);
            assistantTab.put("assistant_tab", true);
            assistantTab.put("view_count", 1);
            if (options.includeAllTabs()) {
                assistantTab.put("views", List.of(Map.of(
                        "id", "io.github.hakjuoh.protege-mcp.ChatView",
                        "name", "Ontology Assistant",
                        "showing", true,
                        "pinned", false,
                        "synchronizing", false)));
            }

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ui_available", true);
            out.put("active_tab", Map.of(
                    "id", UiContextTracker.ASSISTANT_TAB_ID,
                    "label", UiContextTracker.ASSISTANT_TAB_LABEL,
                    "assistant_tab", true));
            out.put("last_non_assistant_tab", Map.of(
                    "id", "org.protege.editor.owl.OWLEntitiesTab",
                    "label", "Entities"));
            out.put("inspected_tab_id", "org.protege.editor.owl.OWLEntitiesTab");
            out.put("open_tabs", List.of(entitiesTab, assistantTab));
            out.put("views", entityViews);
            out.put("selected_entity", dogRef);
            out.put("selected_axiom", Map.of(
                    "axiom_type", "SubClassOf",
                    "manchester", "Dog SubClassOf Animal",
                    "ontology_iri", "https://example.org/ui-context"));
            out.put("selected_object", Map.of(
                    "object_type", "class",
                    "manchester", "Dog"));
            out.put("last_selected_by_type", lastByType);
            out.put("recent_selections", options.historyLimit() == 0
                    ? List.of() : List.of(dogRef, animalRef));
            out.put("breadcrumb_trail", List.of(
                    Map.of("label", "Animal", "iri", animal.getIRI().toString(), "entity_type", "class"),
                    Map.of("label", "Domestic Dog", "iri", dog.getIRI().toString(),
                            "entity_type", "class", "relationship", "SubClassOf")));
            out.put("renderer", Map.of(
                    "renderer_name", "OWLEntityAnnotationValueRenderer",
                    "display_mode", "annotation_value"));
            out.put("hidden_annotation_iris", List.of());
            out.put("workspace", UiContextGateway.ProtegeDefault.buildWorkspaceSummary(modelMgr));
            out.put("message", "Read Protégé Desktop UI workspace and panel context.");
            return out;
        });

        CallToolResult snapshot = uiSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest(UiContextToolSchemas.TOOL_GET_UI_CONTEXT, Map.of(
                        "tab_id", "Entities",
                        "include_all_tabs", true,
                        "history_limit", 5)));
        assertFalse(Boolean.TRUE.equals(snapshot.isError()));
        assertEquals("Entities", seenOptions.get().tabId());
        assertTrue(seenOptions.get().includeAllTabs());
        assertEquals(5, seenOptions.get().historyLimit());

        Map<String, Object> body = (Map<String, Object>) snapshot.structuredContent();
        assertEquals(true, body.get("ui_available"));
        assertEquals("org.protege.editor.owl.OWLEntitiesTab", body.get("inspected_tab_id"));
        assertEquals(2, ((List<?>) body.get("views")).size());
        assertEquals(2, ((List<?>) body.get("recent_selections")).size());
        validateOutputSchema(body);

        // 3. Invalid history_limit fails closed
        CallToolResult badLimit = uiSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest(UiContextToolSchemas.TOOL_GET_UI_CONTEXT,
                        Map.of("history_limit", 100)));
        assertTrue(Boolean.TRUE.equals(badLimit.isError()));

        CallToolResult negativeLimit = uiSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest(UiContextToolSchemas.TOOL_GET_UI_CONTEXT,
                        Map.of("history_limit", -1)));
        assertTrue(Boolean.TRUE.equals(negativeLimit.isError()));

        // 4. Static helper classification checks
        assertEquals("object_property", UiContextGateway.ProtegeDefault.wireEntityType(
                df.getOWLObjectProperty(IRI.create(NS + "owns"))));
        assertEquals("individual", UiContextGateway.ProtegeDefault.wireEntityType(
                df.getOWLNamedIndividual(IRI.create(NS + "Fido"))));
        assertEquals("axiom", UiContextGateway.ProtegeDefault.wireObjectType(
                df.getOWLSubClassOfAxiom(dog, animal)));
        assertEquals("annotation_value",
                UiContextGateway.ProtegeDefault.classifyRendererMode("OWLEntityAnnotationValueRenderer"));
        assertEquals("prefixed_annotation_value",
                UiContextGateway.ProtegeDefault.classifyRendererMode("PrefixedOWLEntityAnnotationValueRenderer"));
        assertEquals("prefixed_name",
                UiContextGateway.ProtegeDefault.classifyRendererMode("OWLEntityQNameRenderer"));
        assertEquals("iri_short_form",
                UiContextGateway.ProtegeDefault.classifyRendererMode("OWLShortFormRenderer"));

        Map<String, Object> axiomJson = UiContextGateway.ProtegeDefault.renderAxiomInstance(
                mm, new OWLAxiomInstance(df.getOWLSubClassOfAxiom(dog, animal), ont));
        assertNotNull(axiomJson);
        assertEquals("SubClassOf", axiomJson.get("axiom_type"));
        assertEquals("https://example.org/ui-context", axiomJson.get("ontology_iri"));
        assertFalse(String.valueOf(axiomJson.get("manchester")).isBlank());

        Map<String, Object> objectJson = UiContextGateway.ProtegeDefault.renderSelectedObject(mm, dog);
        assertNotNull(objectJson);
        assertEquals("class", objectJson.get("object_type"));
        assertFalse(String.valueOf(objectJson.get("manchester")).isBlank());
    }

    @Test
    void resolveInspectedTabHandlesAssistantFallbackExplicitTabAndUnknownTab() {
        WorkspaceTab entities = fakeTab("org.protege.editor.owl.OWLEntitiesTab", "Entities");
        WorkspaceTab classes = fakeTab("org.protege.editor.owl.OWLClassesTab", "Classes");
        WorkspaceTab assistant = fakeTab(UiContextTracker.ASSISTANT_TAB_ID, UiContextTracker.ASSISTANT_TAB_LABEL);
        List<WorkspaceTab> tabs = List.of(entities, classes, assistant);
        UiContextTracker.TabRef lastWorking = new UiContextTracker.TabRef(
                "org.protege.editor.owl.OWLEntitiesTab", "Entities");

        // When Ontology Assistant is active and tab_id is omitted, inspect last non-assistant tab
        assertEquals(entities, UiContextGateway.ProtegeDefault.resolveInspectedTab(
                tabs, assistant, lastWorking, null));

        // When a non-assistant tab is active and tab_id is omitted, inspect the active tab
        assertEquals(classes, UiContextGateway.ProtegeDefault.resolveInspectedTab(
                tabs, classes, lastWorking, null));

        // Explicit tab_id resolves by exact ID or case-insensitive label
        assertEquals(classes, UiContextGateway.ProtegeDefault.resolveInspectedTab(
                tabs, assistant, lastWorking, "org.protege.editor.owl.OWLClassesTab"));
        assertEquals(classes, UiContextGateway.ProtegeDefault.resolveInspectedTab(
                tabs, assistant, lastWorking, "classes"));

        // Unknown tab_id fails closed
        ToolArgException ex = assertThrows(ToolArgException.class,
                () -> UiContextGateway.ProtegeDefault.resolveInspectedTab(
                        tabs, assistant, lastWorking, "NoSuchTab"));
        assertTrue(ex.getMessage().contains("Entities"));
    }

    private static WorkspaceTab fakeTab(String id, String label) {
        return new WorkspaceTab() {
            private static final long serialVersionUID = 1L;

            @Override
            public String getId() {
                return id;
            }

            @Override
            public String getLabel() {
                return label;
            }

            @Override
            public void initialise() {
            }

            @Override
            public void dispose() {
            }
        };
    }

    @Test
    void uiContextTrackerDeduplicatesBoundsHistoryAndTracksLastNonAssistantTab() {
        OWLDataFactory df = OWLManager.getOWLDataFactory();
        UiContextTracker tracker = new UiContextTracker();

        // Assistant tab switches never clobber last non-assistant tab
        tracker.recordTab("org.protege.editor.owl.OWLEntitiesTab", "Entities", false);
        tracker.recordTab(UiContextTracker.ASSISTANT_TAB_ID, UiContextTracker.ASSISTANT_TAB_LABEL, true);
        assertNotNull(tracker.lastNonAssistantTab());
        assertEquals("org.protege.editor.owl.OWLEntitiesTab", tracker.lastNonAssistantTab().id());
        assertEquals("Entities", tracker.lastNonAssistantTab().label());

        // Switching to another working tab updates lastNonAssistantTab
        tracker.recordTab("org.protege.editor.owl.OWLClassesTab", "Classes", false);
        assertEquals("org.protege.editor.owl.OWLClassesTab", tracker.lastNonAssistantTab().id());

        // Recent selections keep most-recent-first order, deduplicate, and bound at MAX_RECENT_SELECTIONS
        for (int i = 0; i < 30; i++) {
            tracker.recordSelection(df.getOWLClass(IRI.create(NS + "C" + i)));
        }
        assertEquals(UiContextTracker.MAX_RECENT_SELECTIONS,
                tracker.recentSelections(UiContextTracker.MAX_RECENT_SELECTIONS).size());
        assertEquals(NS + "C29", tracker.recentSelections(5).get(0).getIRI().toString());
        assertEquals(List.of(), tracker.recentSelections(0));

        // Re-selecting an earlier entity promotes it to the front without duplicates
        OWLClass c20 = df.getOWLClass(IRI.create(NS + "C20"));
        tracker.recordSelection(c20);
        assertEquals(c20, tracker.recentSelections(5).get(0));
        assertEquals(UiContextTracker.MAX_RECENT_SELECTIONS,
                tracker.recentSelections(UiContextTracker.MAX_RECENT_SELECTIONS).size());

        // Breadcrumb caching returns trail only for matching leaf entity
        List<Breadcrumb> trail = List.of(
                new Breadcrumb(df.getOWLThing(), null),
                new Breadcrumb(c20, null));
        tracker.recordBreadcrumbs(trail);
        assertEquals(2, tracker.cachedBreadcrumbsFor(NS + "C20").size());
        assertTrue(tracker.cachedBreadcrumbsFor(NS + "Other").isEmpty());

        tracker.dispose();
        assertNull(tracker.lastNonAssistantTab());
        assertTrue(tracker.recentSelections(10).isEmpty());
        assertTrue(tracker.cachedBreadcrumbsFor(NS + "C20").isEmpty());
    }

    @Test
    void isViewActiveInTabDetectsFrontPanelEvenWhenEnclosingTabIsInactive() {
        javax.swing.JPanel viewsPane = new javax.swing.JPanel();
        javax.swing.JTabbedPane dockTabs = new javax.swing.JTabbedPane();
        javax.swing.JPanel frontView = new javax.swing.JPanel();
        javax.swing.JPanel hiddenSibling = new javax.swing.JPanel();
        dockTabs.addTab("Front", frontView);
        dockTabs.addTab("Hidden", hiddenSibling);
        dockTabs.setSelectedComponent(frontView);
        viewsPane.add(dockTabs);

        assertTrue(UiContextGateway.ProtegeDefault.isViewActiveInTab(frontView, viewsPane));
        assertFalse(UiContextGateway.ProtegeDefault.isViewActiveInTab(hiddenSibling, viewsPane));
    }

    private static void validateOutputSchema(Map<String, Object> body) {
        var validator = ToolSchemaValidator.compile(
                UiContextToolSchemas.output(UiContextToolSchemas.TOOL_GET_UI_CONTEXT));
        var errors = validator.violations(body);
        assertTrue(errors.isEmpty(), () -> "Output schema violations: " + errors);
    }
}
