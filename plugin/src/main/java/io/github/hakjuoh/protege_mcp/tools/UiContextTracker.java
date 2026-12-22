package io.github.hakjuoh.protege_mcp.tools;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.swing.JTabbedPane;
import javax.swing.event.ChangeListener;

import org.protege.editor.core.ui.workspace.TabbedWorkspace;
import org.protege.editor.core.ui.workspace.WorkspaceTab;
import org.protege.editor.owl.model.OWLWorkspace;
import org.protege.editor.owl.model.selection.OWLSelectionModel;
import org.protege.editor.owl.model.selection.OWLSelectionModelListener;
import org.protege.editor.owl.ui.breadcrumb.Breadcrumb;
import org.protege.editor.owl.ui.breadcrumb.BreadcrumbTrailProvider;
import org.semanticweb.owlapi.model.OWLEntity;

import io.github.hakjuoh.protege_mcp.ui.ChatTab;

/**
 * Tracks bounded Protégé Desktop UI navigation history (recent entity selections and the last
 * non-assistant working tab) for {@link UiContextGateway}.
 *
 * <p>All live workspace listener attachment, detachment, and reads happen on the Swing EDT via
 * {@link io.github.hakjuoh.protege_mcp.server.OntologyAccess}.
 */
final class UiContextTracker {

    static final int MAX_RECENT_SELECTIONS = 25;
    static final String ASSISTANT_TAB_ID = "io.github.hakjuoh.protege-mcp.OntologyAssistantTab";
    static final String ASSISTANT_TAB_LABEL = "Ontology Assistant";

    record TabRef(String id, String label) {
    }

    private final Deque<OWLEntity> recentSelections = new ArrayDeque<>(MAX_RECENT_SELECTIONS);
    private TabRef lastNonAssistantTab;
    private String lastBreadcrumbLeafIri;
    private List<Breadcrumb> lastBreadcrumbs = List.of();

    private OWLWorkspace attachedWorkspace;
    private OWLSelectionModel attachedSelectionModel;
    private OWLSelectionModelListener selectionListener;
    private JTabbedPane attachedTabbedPane;
    private ChangeListener tabChangeListener;

    synchronized void attachIfNeeded(OWLWorkspace workspace) {
        if (workspace == null) {
            return;
        }
        if (attachedWorkspace == workspace) {
            return;
        }
        detachListeners();
        attachedWorkspace = workspace;

        OWLSelectionModel sel = workspace.getOWLSelectionModel();
        if (sel != null) {
            OWLSelectionModelListener listener = () -> {
                try {
                    recordSelection(sel.getSelectedEntity());
                    captureBreadcrumbsFromWorkspace(workspace);
                } catch (RuntimeException ignored) {
                    // Best-effort tracking; never interrupt Protégé selection dispatch.
                }
            };
            sel.addListener(listener);
            attachedSelectionModel = sel;
            selectionListener = listener;
            recordSelection(sel.getSelectedEntity());
            captureBreadcrumbsFromWorkspace(workspace);
        }

        recordActiveTab(workspace.getSelectedTab());
        JTabbedPane tabbedPane = findTabbedPane(workspace);
        if (tabbedPane != null) {
            ChangeListener listener = e -> {
                try {
                    recordActiveTab(workspace.getSelectedTab());
                    captureBreadcrumbsFromWorkspace(workspace);
                } catch (RuntimeException ignored) {
                    // Best-effort tracking; never interrupt Protégé tab switching.
                }
            };
            tabbedPane.addChangeListener(listener);
            attachedTabbedPane = tabbedPane;
            tabChangeListener = listener;
        }
    }

    synchronized void recordSelection(OWLEntity entity) {
        if (entity == null) {
            return;
        }
        recentSelections.remove(entity);
        recentSelections.addFirst(entity);
        while (recentSelections.size() > MAX_RECENT_SELECTIONS) {
            recentSelections.removeLast();
        }
    }

    synchronized void recordActiveTab(WorkspaceTab tab) {
        if (tab == null) {
            return;
        }
        String id = safeTabId(tab);
        String label = safeTabLabel(tab);
        recordTab(id, label, isAssistantTab(tab));
    }

    synchronized void recordTab(String id, String label, boolean assistantTab) {
        if (assistantTab || id == null || id.isBlank()) {
            return;
        }
        lastNonAssistantTab = new TabRef(id, label == null ? "" : label);
    }

    synchronized TabRef lastNonAssistantTab() {
        return lastNonAssistantTab;
    }

    synchronized void captureBreadcrumbsFromWorkspace(OWLWorkspace workspace) {
        if (workspace == null) {
            return;
        }
        try {
            Optional<BreadcrumbTrailProvider> providerOpt = workspace.getBreadcrumbTrailProvider();
            if (providerOpt == null || providerOpt.isEmpty()) {
                return;
            }
            List<Breadcrumb> crumbs = providerOpt.get().getBreadcrumbTrail();
            recordBreadcrumbs(crumbs);
        } catch (RuntimeException ignored) {
            // Best-effort tracking.
        }
    }

    synchronized void recordBreadcrumbs(List<Breadcrumb> crumbs) {
        if (crumbs == null || crumbs.isEmpty()) {
            return;
        }
        Breadcrumb last = crumbs.get(crumbs.size() - 1);
        String leafIri = last != null && last.getObject() instanceof OWLEntity entity
                ? entity.getIRI().toString()
                : null;
        this.lastBreadcrumbLeafIri = leafIri;
        this.lastBreadcrumbs = List.copyOf(crumbs);
    }

    synchronized List<Breadcrumb> cachedBreadcrumbsFor(String selectedEntityIri) {
        if (lastBreadcrumbs.isEmpty()) {
            return List.of();
        }
        if (lastBreadcrumbLeafIri != null && selectedEntityIri != null
                && !lastBreadcrumbLeafIri.equals(selectedEntityIri)) {
            return List.of();
        }
        return lastBreadcrumbs;
    }

    synchronized List<OWLEntity> recentSelections(int limit) {
        if (limit <= 0 || recentSelections.isEmpty()) {
            return List.of();
        }
        int capped = Math.min(limit, recentSelections.size());
        List<OWLEntity> result = new ArrayList<>(capped);
        for (OWLEntity entity : recentSelections) {
            if (result.size() >= capped) {
                break;
            }
            result.add(entity);
        }
        return result;
    }

    synchronized void dispose() {
        detachListeners();
        recentSelections.clear();
        lastNonAssistantTab = null;
        lastBreadcrumbLeafIri = null;
        lastBreadcrumbs = List.of();
    }

    private void detachListeners() {
        if (attachedSelectionModel != null && selectionListener != null) {
            try {
                attachedSelectionModel.removeListener(selectionListener);
            } catch (RuntimeException ignored) {
                // Workspace may already be tearing down.
            }
        }
        if (attachedTabbedPane != null && tabChangeListener != null) {
            try {
                attachedTabbedPane.removeChangeListener(tabChangeListener);
            } catch (RuntimeException ignored) {
                // Workspace may already be tearing down.
            }
        }
        attachedWorkspace = null;
        attachedSelectionModel = null;
        selectionListener = null;
        attachedTabbedPane = null;
        tabChangeListener = null;
    }

    static boolean isAssistantTab(WorkspaceTab tab) {
        if (tab == null) {
            return false;
        }
        if (tab instanceof ChatTab) {
            return true;
        }
        String id = tab.getId();
        if (ASSISTANT_TAB_ID.equals(id) || (id != null && id.endsWith(".OntologyAssistantTab"))) {
            return true;
        }
        return ASSISTANT_TAB_LABEL.equals(tab.getLabel());
    }

    static String safeTabId(WorkspaceTab tab) {
        String id = tab.getId();
        if (id != null && !id.isBlank()) {
            return id;
        }
        String label = tab.getLabel();
        if (label != null && !label.isBlank()) {
            return label;
        }
        return tab.getClass().getSimpleName();
    }

    static String safeTabLabel(WorkspaceTab tab) {
        String label = tab.getLabel();
        if (label != null && !label.isBlank()) {
            return label;
        }
        return Objects.requireNonNullElse(tab.getId(), "");
    }

    static JTabbedPane findTabbedPane(TabbedWorkspace workspace) {
        if (workspace == null) {
            return null;
        }
        return findTabbedPaneRecursive(workspace, 0);
    }

    private static JTabbedPane findTabbedPaneRecursive(Container container, int depth) {
        if (container == null || depth > 4) {
            return null;
        }
        for (Component child : container.getComponents()) {
            if (child instanceof JTabbedPane pane) {
                return pane;
            }
            if (child instanceof Container nested) {
                JTabbedPane found = findTabbedPaneRecursive(nested, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
