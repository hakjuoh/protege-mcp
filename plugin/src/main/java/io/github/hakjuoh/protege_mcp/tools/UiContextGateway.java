package io.github.hakjuoh.protege_mcp.tools;

import java.awt.Component;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import javax.swing.JTabbedPane;

import org.protege.editor.core.ui.view.View;
import org.protege.editor.core.ui.view.ViewMode;
import org.protege.editor.core.ui.view.ViewsPane;
import org.protege.editor.core.ui.workspace.WorkspaceTab;
import org.protege.editor.core.ui.workspace.WorkspaceViewsTab;
import org.protege.editor.owl.OWLEditorKit;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.OWLWorkspace;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.protege.editor.owl.model.selection.OWLSelectionModel;
import org.protege.editor.owl.model.util.OWLAxiomInstance;
import org.protege.editor.owl.ui.breadcrumb.Breadcrumb;
import org.protege.editor.owl.ui.breadcrumb.BreadcrumbTrailProvider;
import org.protege.editor.owl.ui.renderer.OWLModelManagerEntityRenderer;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObject;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Seam between {@link UiContextTools} and Protégé's {@link OWLWorkspace}, {@link OWLSelectionModel},
 * and {@link WorkspaceViewsTab} / {@link View} hierarchy, allowing headless unit tests to exercise
 * UI workspace/panel inspection without opening Swing windows.
 */
interface UiContextGateway {

    record Options(String tabId, boolean includeAllTabs, int historyLimit) {
    }

    Map<String, Object> readContext(OWLModelManager mm, Options options);

    default void attachIfAvailable() {
    }

    default void dispose() {
    }

    static UiContextGateway protegeDefault(io.github.hakjuoh.protege_mcp.server.OntologyAccess access) {
        return new ProtegeDefault(access);
    }

    final class ProtegeDefault implements UiContextGateway {

        private static final int MAX_TABS = 64;
        private static final int MAX_VIEWS = 64;
        private static final int MAX_BREADCRUMBS = 64;
        private static final int MAX_HIDDEN_ANNOTATIONS = 128;
        private static final int MAX_DIRTY_ONTOLOGIES = 256;
        private static final int MAX_MANCHESTER_CHARS = 65_536;
        private static final int MAX_SHORT_STRING = 4096;
        private static final int MAX_ID_STRING = 256;

        private final io.github.hakjuoh.protege_mcp.server.OntologyAccess access;
        private final UiContextTracker tracker = new UiContextTracker();

        ProtegeDefault(io.github.hakjuoh.protege_mcp.server.OntologyAccess access) {
            this.access = access;
        }

        @Override
        public Map<String, Object> readContext(OWLModelManager mm, Options options) {
            OWLWorkspace workspace = workspace();
            if (workspace == null) {
                return unavailable(mm);
            }
            tracker.attachIfNeeded(workspace);

            WorkspaceTab activeTab = workspace.getSelectedTab();
            tracker.recordActiveTab(activeTab);

            OWLSelectionModel sel = workspace.getOWLSelectionModel();
            if (sel != null) {
                tracker.recordSelection(sel.getSelectedEntity());
            }

            List<WorkspaceTab> orderedTabs = orderedOpenTabs(workspace);
            UiContextTracker.TabRef lastNonAssistant = tracker.lastNonAssistantTab();

            WorkspaceTab inspectedTab = resolveInspectedTab(
                    orderedTabs, activeTab, lastNonAssistant, options.tabId());

            List<Map<String, Object>> openTabsJson = new ArrayList<>(Math.min(orderedTabs.size(), MAX_TABS));
            for (WorkspaceTab tab : orderedTabs) {
                if (openTabsJson.size() >= MAX_TABS) {
                    break;
                }
                List<Map<String, Object>> tabViews = extractViews(tab);
                Map<String, Object> tabEntry = new LinkedHashMap<>();
                tabEntry.put("id", truncate(UiContextTracker.safeTabId(tab), MAX_ID_STRING));
                tabEntry.put("label", truncate(UiContextTracker.safeTabLabel(tab), MAX_ID_STRING));
                tabEntry.put("active", tab == activeTab);
                tabEntry.put("assistant_tab", UiContextTracker.isAssistantTab(tab));
                tabEntry.put("view_count", tabViews.size());
                if (options.includeAllTabs()) {
                    tabEntry.put("views", tabViews);
                }
                openTabsJson.add(tabEntry);
            }

            List<Map<String, Object>> viewsJson = inspectedTab == null
                    ? List.of()
                    : extractViews(inspectedTab);

            OWLEntity selectedEntity = sel == null ? null : sel.getSelectedEntity();
            OWLAxiomInstance selectedAxiom = sel == null ? null : sel.getLastSelectedAxiomInstance();
            OWLObject selectedObject = sel == null ? null : sel.getSelectedObject();

            Map<String, Object> lastSelectedByType = new LinkedHashMap<>();
            lastSelectedByType.put("class",
                    renderEntity(mm, sel == null ? null : sel.getLastSelectedClass()));
            lastSelectedByType.put("object_property",
                    renderEntity(mm, sel == null ? null : sel.getLastSelectedObjectProperty()));
            lastSelectedByType.put("data_property",
                    renderEntity(mm, sel == null ? null : sel.getLastSelectedDataProperty()));
            lastSelectedByType.put("annotation_property",
                    renderEntity(mm, sel == null ? null : sel.getLastSelectedAnnotationProperty()));
            lastSelectedByType.put("individual",
                    renderEntity(mm, sel == null ? null : sel.getLastSelectedIndividual()));
            lastSelectedByType.put("datatype",
                    renderEntity(mm, sel == null ? null : sel.getLastSelectedDatatype()));

            List<Map<String, Object>> recentSelections = new ArrayList<>();
            for (OWLEntity recent : tracker.recentSelections(options.historyLimit())) {
                Map<String, Object> rendered = renderEntity(mm, recent);
                if (rendered != null) {
                    recentSelections.add(rendered);
                }
            }

            List<Breadcrumb> rawCrumbs = readRawBreadcrumbs(workspace);
            if (!rawCrumbs.isEmpty()) {
                tracker.recordBreadcrumbs(rawCrumbs);
            } else if (activeTab != null && UiContextTracker.isAssistantTab(activeTab)) {
                String selIri = selectedEntity == null ? null : selectedEntity.getIRI().toString();
                rawCrumbs = tracker.cachedBreadcrumbsFor(selIri);
            }
            List<Map<String, Object>> breadcrumbs = renderBreadcrumbs(mm, rawCrumbs);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ui_available", true);
            out.put("active_tab", renderActiveTab(activeTab));
            out.put("last_non_assistant_tab", lastNonAssistant == null ? null : Map.of(
                    "id", truncate(lastNonAssistant.id(), MAX_ID_STRING),
                    "label", truncate(lastNonAssistant.label(), MAX_ID_STRING)));
            out.put("inspected_tab_id", inspectedTab == null
                    ? null : truncate(UiContextTracker.safeTabId(inspectedTab), MAX_ID_STRING));
            out.put("open_tabs", openTabsJson);
            out.put("views", viewsJson);
            out.put("selected_entity", renderEntity(mm, selectedEntity));
            out.put("selected_axiom", renderAxiomInstance(mm, selectedAxiom));
            out.put("selected_object", renderSelectedObject(mm, selectedObject));
            out.put("last_selected_by_type", lastSelectedByType);
            out.put("recent_selections", recentSelections);
            out.put("breadcrumb_trail", breadcrumbs);
            out.put("renderer", describeRenderer(mm));
            out.put("hidden_annotation_iris", extractHiddenAnnotations(workspace));
            out.put("workspace", buildWorkspaceSummary(mm));
            out.put("message", "Read Protégé Desktop UI workspace and panel context.");
            return out;
        }

        @Override
        public void attachIfAvailable() {
            OWLWorkspace workspace = workspace();
            if (workspace != null) {
                tracker.attachIfNeeded(workspace);
            }
        }

        @Override
        public void dispose() {
            tracker.dispose();
        }

        private OWLWorkspace workspace() {
            try {
                OWLEditorKit kit = access == null ? null : access.getEditorKit();
                return kit == null ? null : kit.getOWLWorkspace();
            } catch (RuntimeException ignored) {
                return null;
            }
        }

        static WorkspaceTab resolveInspectedTab(
                List<WorkspaceTab> orderedTabs,
                WorkspaceTab activeTab,
                UiContextTracker.TabRef lastNonAssistant,
                String requestedTabId) {
            if (requestedTabId != null && !requestedTabId.isBlank()) {
                String query = requestedTabId.trim();
                for (WorkspaceTab tab : orderedTabs) {
                    if (query.equals(UiContextTracker.safeTabId(tab))) {
                        return tab;
                    }
                }
                for (WorkspaceTab tab : orderedTabs) {
                    if (query.equalsIgnoreCase(UiContextTracker.safeTabLabel(tab))) {
                        return tab;
                    }
                }
                List<String> available = new ArrayList<>();
                for (WorkspaceTab tab : orderedTabs) {
                    available.add(UiContextTracker.safeTabId(tab)
                            + " (" + UiContextTracker.safeTabLabel(tab) + ")");
                }
                throw new ToolArgException("Unknown workspace tab '" + query
                        + "'. Open tabs: " + String.join(", ", available));
            }
            if (activeTab != null && UiContextTracker.isAssistantTab(activeTab)
                    && lastNonAssistant != null) {
                for (WorkspaceTab tab : orderedTabs) {
                    if (lastNonAssistant.id().equals(UiContextTracker.safeTabId(tab))) {
                        return tab;
                    }
                }
            }
            return activeTab;
        }

        private static List<WorkspaceTab> orderedOpenTabs(OWLWorkspace workspace) {
            List<WorkspaceTab> ordered = new ArrayList<>();
            JTabbedPane pane = UiContextTracker.findTabbedPane(workspace);
            if (pane != null) {
                int count = pane.getTabCount();
                for (int i = 0; i < count; i++) {
                    Component comp = pane.getComponentAt(i);
                    if (comp instanceof WorkspaceTab tab && !ordered.contains(tab)) {
                        ordered.add(tab);
                    }
                }
            }
            Set<WorkspaceTab> allTabs = workspace.getWorkspaceTabs();
            if (allTabs != null) {
                List<WorkspaceTab> remaining = new ArrayList<>();
                for (WorkspaceTab tab : allTabs) {
                    if (tab != null && !ordered.contains(tab)) {
                        remaining.add(tab);
                    }
                }
                remaining.sort(Comparator.comparing(UiContextTracker::safeTabLabel)
                        .thenComparing(UiContextTracker::safeTabId));
                ordered.addAll(remaining);
            }
            return ordered;
        }

        private static List<Map<String, Object>> extractViews(WorkspaceTab tab) {
            if (!(tab instanceof WorkspaceViewsTab viewsTab)) {
                return List.of();
            }
            ViewsPane pane = viewsTab.getViewsPane();
            if (pane == null) {
                return List.of();
            }
            Set<View> rawViews = pane.getViews();
            if (rawViews == null || rawViews.isEmpty()) {
                return List.of();
            }
            List<View> sorted = new ArrayList<>(rawViews);
            sorted.sort(Comparator.comparing((View v) -> !isViewActiveInTab(v, pane))
                    .thenComparing(v -> nonNull(v.getViewName()))
                    .thenComparing(v -> nonNull(v.getId())));

            List<Map<String, Object>> out = new ArrayList<>(Math.min(sorted.size(), MAX_VIEWS));
            for (View view : sorted) {
                if (out.size() >= MAX_VIEWS) {
                    break;
                }
                String id = view.getId();
                if (id == null || id.isBlank()) {
                    id = view.getClass().getSimpleName();
                }
                Optional<ViewMode> mode = Optional.empty();
                try {
                    mode = view.getViewMode();
                } catch (RuntimeException ignored) {
                    // Some third-party views may not initialize view modes.
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", truncate(id, MAX_ID_STRING));
                row.put("name", truncate(nonNull(view.getViewName()), MAX_ID_STRING));
                row.put("showing", isViewActiveInTab(view, pane));
                row.put("view_mode", mode.map(ViewMode::getName)
                        .filter(s -> !s.isBlank())
                        .map(s -> truncate(s, 64))
                        .orElse(null));
                row.put("pinned", view.isPinned());
                row.put("synchronizing", view.isSyncronizing());
                out.add(row);
            }
            return out;
        }

        /**
         * Returns true when {@code view} is the active front panel within its {@link ViewsPane},
         * even if the enclosing {@link WorkspaceTab} itself is currently behind another tab
         * (such as Ontology Assistant).
         */
        static boolean isViewActiveInTab(Component view, Component viewsPane) {
            if (view == null) {
                return false;
            }
            try {
                if (view.isShowing()) {
                    return true;
                }
                Component current = view;
                int depth = 0;
                while (current != null && depth < 32) {
                    if (!current.isVisible()) {
                        return false;
                    }
                    if (current == viewsPane) {
                        return true;
                    }
                    Component parent = current.getParent();
                    if (parent instanceof JTabbedPane tp && tp.getSelectedComponent() != current) {
                        return false;
                    }
                    current = parent;
                    depth++;
                }
                return false;
            } catch (RuntimeException ignored) {
                return false;
            }
        }

        private static Map<String, Object> renderActiveTab(WorkspaceTab tab) {
            if (tab == null) {
                return null;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", truncate(UiContextTracker.safeTabId(tab), MAX_ID_STRING));
            out.put("label", truncate(UiContextTracker.safeTabLabel(tab), MAX_ID_STRING));
            out.put("assistant_tab", UiContextTracker.isAssistantTab(tab));
            return out;
        }

        private static List<Breadcrumb> readRawBreadcrumbs(OWLWorkspace workspace) {
            Optional<BreadcrumbTrailProvider> providerOpt;
            try {
                providerOpt = workspace.getBreadcrumbTrailProvider();
            } catch (RuntimeException ignored) {
                return List.of();
            }
            if (providerOpt == null || providerOpt.isEmpty()) {
                return List.of();
            }
            try {
                List<Breadcrumb> crumbs = providerOpt.get().getBreadcrumbTrail();
                return crumbs == null ? List.of() : crumbs;
            } catch (RuntimeException ignored) {
                return List.of();
            }
        }

        private static List<Map<String, Object>> renderBreadcrumbs(
                OWLModelManager mm, List<Breadcrumb> crumbs) {
            if (crumbs == null || crumbs.isEmpty()) {
                return List.of();
            }
            Set<OWLOntology> closure = activeClosure(mm);
            List<Map<String, Object>> out = new ArrayList<>(Math.min(crumbs.size(), MAX_BREADCRUMBS));
            for (Breadcrumb crumb : crumbs) {
                if (out.size() >= MAX_BREADCRUMBS) {
                    break;
                }
                if (crumb == null || crumb.getObject() == null) {
                    continue;
                }
                OWLObject obj = crumb.getObject();
                Map<String, Object> row = new LinkedHashMap<>();
                if (obj instanceof OWLEntity entity) {
                    String rendered = renderEntityName(mm, entity);
                    String label = rendered != null && !rendered.isBlank()
                            ? rendered
                            : HeadlessEntitySupport.display(entity, closure);
                    row.put("label", truncate(nonNull(label), MAX_SHORT_STRING));
                    row.put("iri", truncate(entity.getIRI().toString(), MAX_SHORT_STRING));
                    row.put("entity_type", wireEntityType(entity));
                } else {
                    row.put("label", truncate(
                            nonNull(HeadlessEntitySupport.renderObject(obj, closure)), MAX_SHORT_STRING));
                    row.put("iri", null);
                    row.put("entity_type", null);
                }
                String rel = crumb.getParentRelationship()
                        .map(r -> r instanceof OWLObject owlRel
                                ? HeadlessEntitySupport.renderObject(owlRel, closure)
                                : r.toString())
                        .filter(s -> !s.isBlank())
                        .map(s -> truncate(s, MAX_SHORT_STRING))
                        .orElse(null);
                row.put("relationship", rel);
                out.add(row);
            }
            return out;
        }

        private static List<String> extractHiddenAnnotations(OWLWorkspace workspace) {
            Set<URI> hidden;
            try {
                hidden = workspace.getHiddenAnnotationURIs();
            } catch (RuntimeException ignored) {
                return List.of();
            }
            if (hidden == null || hidden.isEmpty()) {
                return List.of();
            }
            TreeSet<String> sorted = new TreeSet<>();
            for (URI uri : hidden) {
                if (uri != null) {
                    String s = uri.toString();
                    if (!s.isBlank()) {
                        sorted.add(truncate(s, MAX_SHORT_STRING));
                    }
                }
            }
            List<String> out = new ArrayList<>(Math.min(sorted.size(), MAX_HIDDEN_ANNOTATIONS));
            for (String s : sorted) {
                if (out.size() >= MAX_HIDDEN_ANNOTATIONS) {
                    break;
                }
                out.add(s);
            }
            return out;
        }

        static Map<String, Object> unavailable(OWLModelManager mm) {
            Map<String, Object> lastByType = new LinkedHashMap<>();
            lastByType.put("class", null);
            lastByType.put("object_property", null);
            lastByType.put("data_property", null);
            lastByType.put("annotation_property", null);
            lastByType.put("individual", null);
            lastByType.put("datatype", null);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ui_available", false);
            out.put("active_tab", null);
            out.put("last_non_assistant_tab", null);
            out.put("inspected_tab_id", null);
            out.put("open_tabs", List.of());
            out.put("views", List.of());
            out.put("selected_entity", null);
            out.put("selected_axiom", null);
            out.put("selected_object", null);
            out.put("last_selected_by_type", lastByType);
            out.put("recent_selections", List.of());
            out.put("breadcrumb_trail", List.of());
            out.put("renderer", describeRenderer(mm));
            out.put("hidden_annotation_iris", List.of());
            out.put("workspace", buildWorkspaceSummary(mm));
            out.put("message", "Protégé Desktop OWLWorkspace is not attached in this runtime; "
                    + "returned model workspace summary only.");
            return out;
        }

        static Map<String, Object> buildWorkspaceSummary(OWLModelManager mm) {
            OWLOntology active = mm == null ? null : mm.getActiveOntology();
            String activeIri = active == null ? null : ontologyIri(active);
            boolean activeDirty = false;
            int loadedCount = 0;
            List<String> dirtyIris = new ArrayList<>();
            if (mm != null) {
                if (active != null) {
                    try {
                        activeDirty = mm.isDirty(active);
                    } catch (RuntimeException ignored) {
                        activeDirty = false;
                    }
                }
                Set<OWLOntology> loaded = mm.getOntologies();
                loadedCount = loaded == null ? 0 : loaded.size();
                try {
                    Set<OWLOntology> dirty = mm.getDirtyOntologies();
                    if (dirty != null && !dirty.isEmpty()) {
                        TreeSet<String> sorted = new TreeSet<>();
                        for (OWLOntology ont : dirty) {
                            String iri = ontologyIri(ont);
                            if (iri != null) {
                                sorted.add(truncate(iri, MAX_SHORT_STRING));
                            }
                        }
                        for (String iri : sorted) {
                            if (dirtyIris.size() >= MAX_DIRTY_ONTOLOGIES) {
                                break;
                            }
                            dirtyIris.add(iri);
                        }
                    }
                } catch (RuntimeException ignored) {
                    // Keep empty list if dirty set unavailable.
                }
            }

            Map<String, Object> reasoner = new LinkedHashMap<>();
            String reasonerName = null;
            String reasonerStatus = "UNAVAILABLE";
            boolean classified = false;
            boolean inProgress = false;
            if (mm != null) {
                try {
                    OWLReasonerManager rm = mm.getOWLReasonerManager();
                    if (rm != null) {
                        String currentName = rm.getCurrentReasonerName();
                        if (currentName != null && !currentName.isBlank()) {
                            reasonerName = truncate(currentName, MAX_ID_STRING);
                        }
                        ReasonerStatus status = rm.getReasonerStatus();
                        if (status != null) {
                            reasonerStatus = status.name();
                        }
                        classified = rm.isClassified();
                        inProgress = rm.isClassificationInProgress();
                    }
                } catch (RuntimeException ignored) {
                    reasonerStatus = "UNAVAILABLE";
                }
            }
            reasoner.put("name", reasonerName);
            reasoner.put("status", reasonerStatus);
            reasoner.put("classified", classified);
            reasoner.put("in_progress", inProgress);

            Map<String, Object> ws = new LinkedHashMap<>();
            ws.put("active_ontology_iri", activeIri == null ? null : truncate(activeIri, MAX_SHORT_STRING));
            ws.put("active_ontology_dirty", activeDirty);
            ws.put("loaded_ontology_count", Math.min(loadedCount, 10_000));
            ws.put("dirty_ontology_iris", dirtyIris);
            ws.put("reasoner", reasoner);
            return ws;
        }

        static Map<String, Object> describeRenderer(OWLModelManager mm) {
            if (mm == null) {
                return null;
            }
            OWLModelManagerEntityRenderer renderer;
            try {
                renderer = mm.getOWLEntityRenderer();
            } catch (RuntimeException ignored) {
                return null;
            }
            if (renderer == null) {
                return null;
            }
            String name = renderer.getClass().getSimpleName();
            if (name == null || name.isBlank()) {
                name = renderer.getClass().getName();
            }
            String mode = classifyRendererMode(name);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("renderer_name", truncate(name, MAX_ID_STRING));
            out.put("display_mode", mode);
            return out;
        }

        static String classifyRendererMode(String rendererClassName) {
            if (rendererClassName == null || rendererClassName.isBlank()) {
                return "custom";
            }
            String lower = rendererClassName.toLowerCase(Locale.ROOT);
            if (lower.contains("prefixed") && lower.contains("annotation")) {
                return "prefixed_annotation_value";
            }
            if (lower.contains("annotation")) {
                return "annotation_value";
            }
            if (lower.contains("qname") || lower.contains("prefix")) {
                return "prefixed_name";
            }
            if (lower.contains("shortform") || lower.contains("iri") || lower.contains("fragment")) {
                return "iri_short_form";
            }
            return "custom";
        }

        static String wireEntityType(OWLEntity entity) {
            if (entity.isOWLClass()) return "class";
            if (entity.isOWLObjectProperty()) return "object_property";
            if (entity.isOWLDataProperty()) return "data_property";
            if (entity.isOWLAnnotationProperty()) return "annotation_property";
            if (entity.isOWLNamedIndividual()) return "individual";
            if (entity.isOWLDatatype()) return "datatype";
            return entity.getEntityType().getShortForm().toLowerCase(Locale.ROOT);
        }

        static String wireObjectType(OWLObject obj) {
            if (obj instanceof OWLEntity entity) return wireEntityType(entity);
            if (obj instanceof OWLAxiom) return "axiom";
            if (obj instanceof OWLClassExpression) return "class_expression";
            if (obj instanceof OWLOntology) return "ontology";
            if (obj instanceof OWLLiteral) return "literal";
            if (obj instanceof IRI) return "iri";
            return "owl_object";
        }

        static Map<String, Object> renderEntity(OWLModelManager mm, OWLEntity entity) {
            if (entity == null) {
                return null;
            }
            Set<OWLOntology> closure = activeClosure(mm);
            String label = closure.isEmpty()
                    ? null
                    : HeadlessEntitySupport.preferredLabel(entity, closure);
            String renderedName = renderEntityName(mm, entity);
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("iri", truncate(entity.getIRI().toString(), MAX_SHORT_STRING));
            map.put("entity_type", wireEntityType(entity));
            map.put("label", label == null ? null : truncate(label, MAX_SHORT_STRING));
            map.put("rendered_name", renderedName == null ? null : truncate(renderedName, MAX_SHORT_STRING));
            return map;
        }

        private static String renderEntityName(OWLModelManager mm, OWLEntity entity) {
            if (mm == null || entity == null) {
                return null;
            }
            try {
                OWLModelManagerEntityRenderer renderer = mm.getOWLEntityRenderer();
                if (renderer != null) {
                    String rendered = renderer.render(entity);
                    if (rendered != null && !rendered.isBlank()) {
                        return rendered;
                    }
                }
            } catch (RuntimeException ignored) {
                // Fall back to null if renderer is uninitialized.
            }
            return null;
        }

        static Map<String, Object> renderAxiomInstance(
                OWLModelManager mm, OWLAxiomInstance instance) {
            if (instance == null || instance.getAxiom() == null) {
                return null;
            }
            OWLAxiom axiom = instance.getAxiom();
            Set<OWLOntology> closure = activeClosure(mm);
            String rendered = HeadlessEntitySupport.renderObject(axiom, closure);
            String ontIri = instance.getOntology() == null ? null : ontologyIri(instance.getOntology());
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("axiom_type", truncate(axiom.getAxiomType().getName(), 128));
            map.put("manchester", truncate(nonNull(rendered), MAX_MANCHESTER_CHARS));
            map.put("ontology_iri", ontIri == null ? null : truncate(ontIri, MAX_SHORT_STRING));
            return map;
        }

        static Map<String, Object> renderSelectedObject(OWLModelManager mm, OWLObject obj) {
            if (obj == null) {
                return null;
            }
            Set<OWLOntology> closure = activeClosure(mm);
            String rendered = HeadlessEntitySupport.renderObject(obj, closure);
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("object_type", wireObjectType(obj));
            map.put("manchester", truncate(nonNull(rendered), MAX_MANCHESTER_CHARS));
            return map;
        }

        private static Set<OWLOntology> activeClosure(OWLModelManager mm) {
            if (mm == null || mm.getActiveOntology() == null) {
                return Set.of();
            }
            return mm.getActiveOntology().getImportsClosure();
        }

        private static String ontologyIri(OWLOntology ont) {
            if (ont == null) {
                return null;
            }
            IRI iri = ont.getOntologyID().getOntologyIRI().orNull();
            return iri == null ? null : iri.toString();
        }

        private static String nonNull(String s) {
            return s == null ? "" : s;
        }

        private static String truncate(String s, int maxChars) {
            if (s == null || s.length() <= maxChars) {
                return s;
            }
            return s.substring(0, maxChars);
        }
    }
}
