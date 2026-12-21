package io.github.hakjuoh.protege_mcp.tools;

import java.util.LinkedHashMap;
import java.util.Map;

import org.protege.editor.owl.OWLEditorKit;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.OWLWorkspace;
import org.protege.editor.owl.model.selection.OWLSelectionModel;
import org.protege.editor.owl.model.util.OWLAxiomInstance;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Seam between {@link UiFocusTools} and Protégé's {@link OWLWorkspace} / {@link OWLSelectionModel},
 * allowing headless unit tests to exercise UI selection sync without opening Swing windows.
 */
interface UiFocusGateway {

    Map<String, Object> getSelection(OWLModelManager mm);

    Map<String, Object> focus(OWLModelManager mm, OWLEntity entity, OWLAxiom axiom);

    static UiFocusGateway protegeDefault(io.github.hakjuoh.protege_mcp.server.OntologyAccess access) {
        return new ProtegeDefault(access);
    }

    final class ProtegeDefault implements UiFocusGateway {
        private final io.github.hakjuoh.protege_mcp.server.OntologyAccess access;

        ProtegeDefault(io.github.hakjuoh.protege_mcp.server.OntologyAccess access) {
            this.access = access;
        }

        @Override
        public Map<String, Object> getSelection(OWLModelManager mm) {
            OWLWorkspace workspace = workspace();
            if (workspace == null) {
                return unavailable("get");
            }
            OWLSelectionModel sel = workspace.getOWLSelectionModel();
            if (sel == null) {
                return unavailable("get");
            }
            OWLEntity selectedEntity = sel.getSelectedEntity();
            OWLAxiomInstance selectedAxiom = sel.getLastSelectedAxiomInstance();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("action", "get");
            out.put("ui_available", true);
            out.put("focused", selectedEntity != null || selectedAxiom != null);
            out.put("selected_entity", renderEntity(mm, selectedEntity));
            out.put("selected_axiom", renderAxiom(mm, selectedAxiom == null ? null : selectedAxiom.getAxiom()));
            out.put("message", selectedEntity == null && selectedAxiom == null
                    ? "No entity or axiom is currently selected in Protégé."
                    : "Read current Protégé UI selection.");
            return out;
        }

        @Override
        public Map<String, Object> focus(OWLModelManager mm, OWLEntity entity, OWLAxiom axiom) {
            OWLWorkspace workspace = workspace();
            if (workspace == null) {
                return unavailable("focus");
            }
            OWLSelectionModel sel = workspace.getOWLSelectionModel();
            if (sel == null) {
                return unavailable("focus");
            }
            if (entity != null) {
                sel.setSelectedEntity(entity);
                workspace.displayOWLEntity(entity);
            }
            if (axiom != null) {
                OWLOntology owner = findOwningOntology(mm, axiom);
                sel.setSelectedAxiom(new OWLAxiomInstance(axiom, owner));
                sel.setSelectedObject(axiom);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("action", "focus");
            out.put("ui_available", true);
            out.put("focused", entity != null || axiom != null);
            out.put("selected_entity", renderEntity(mm, entity != null ? entity : sel.getSelectedEntity()));
            out.put("selected_axiom", renderAxiom(mm, axiom));
            out.put("message", "Updated Protégé UI selection.");
            return out;
        }

        private OWLWorkspace workspace() {
            try {
                OWLEditorKit kit = access == null ? null : access.getEditorKit();
                return kit == null ? null : kit.getOWLWorkspace();
            } catch (RuntimeException ignored) {
                return null;
            }
        }

        private static OWLOntology findOwningOntology(OWLModelManager mm, OWLAxiom axiom) {
            OWLOntology active = mm.getActiveOntology();
            if (active.containsAxiom(axiom)) {
                return active;
            }
            for (OWLOntology ont : active.getImportsClosure()) {
                if (ont.containsAxiom(axiom)) {
                    return ont;
                }
            }
            return active;
        }

        private static Map<String, Object> unavailable(String action) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("action", action);
            out.put("ui_available", false);
            out.put("focused", false);
            out.put("selected_entity", null);
            out.put("selected_axiom", null);
            out.put("message", "Protégé Desktop OWLWorkspace is not attached in this runtime.");
            return out;
        }

        static String wireEntityType(OWLEntity entity) {
            if (entity.isOWLClass()) return "class";
            if (entity.isOWLObjectProperty()) return "object_property";
            if (entity.isOWLDataProperty()) return "data_property";
            if (entity.isOWLAnnotationProperty()) return "annotation_property";
            if (entity.isOWLNamedIndividual()) return "individual";
            if (entity.isOWLDatatype()) return "datatype";
            return entity.getEntityType().getShortForm().toLowerCase(java.util.Locale.ROOT);
        }

        private static Map<String, Object> renderEntity(OWLModelManager mm, OWLEntity entity) {
            if (entity == null) {
                return null;
            }
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("iri", entity.getIRI().toString());
            map.put("entity_type", wireEntityType(entity));
            map.put("label", HeadlessEntitySupport.preferredLabel(
                    entity, mm.getActiveOntology().getImportsClosure()));
            return map;
        }

        private static Map<String, Object> renderAxiom(OWLModelManager mm, OWLAxiom axiom) {
            if (axiom == null) {
                return null;
            }
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("axiom_type", axiom.getAxiomType().getName());
            map.put("manchester", HeadlessEntitySupport.renderObject(
                    axiom, mm.getActiveOntology().getImportsClosure()));
            return map;
        }
    }
}
