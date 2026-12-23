package io.github.hakjuoh.protege_mcp.tools;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;

/** Shared scope, ontology/entity lookup, summary, and signal helpers for refactoring tools. */
final class RefactorToolSupport {

    static final int PREVIEW_SAMPLE_LIMIT = 20;

    private RefactorToolSupport() {
    }

    static String normalizeScope(String raw) {
        try {
            return io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope
                    .parse(raw, io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope.ACTIVE)
                    .wireName();
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException(invalid.getMessage());
        }
    }

    static Set<OWLOntology> resolveScope(OWLModelManager mm, String scope) {
        io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope parsed;
        try {
            parsed = io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope
                    .parse(scope, io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope.ACTIVE);
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException(invalid.getMessage());
        }
        return switch (parsed) {
            case ACTIVE -> Collections.singleton(mm.getActiveOntology());
            case IMPORTS_CLOSURE -> mm.getActiveOntology().getImportsClosure();
            case LOADED -> mm.getOntologies();
        };
    }

    static OWLOntology resolveTargetOntologyOrActive(
            OWLModelManager mm, String opOntRef, String defaultOntRef) {
        String ref = (opOntRef != null && !opOntRef.isBlank()) ? opOntRef : defaultOntRef;
        if (ref == null || ref.isBlank()) {
            return mm.getActiveOntology();
        }
        OWLOntology ont = OntologyDocumentTools.findLoadedOntology(mm, ref);
        if (ont == null) {
            throw new ToolArgException("No loaded ontology matches ontology='" + ref
                    + "'. See list_ontologies for loaded ontology ids.");
        }
        return ont;
    }

    static Set<IRI> resolveEntityIris(OWLModelManager mm, List<String> refs) {
        if (refs.isEmpty()) {
            return Set.of();
        }
        Set<IRI> iris = new LinkedHashSet<>();
        for (String ref : refs) {
            Set<OWLEntity> found = Tools.findEntities(mm, ref);
            if (!found.isEmpty()) {
                for (OWLEntity e : found) {
                    iris.add(e.getIRI());
                }
            } else {
                IRI iri = Tools.asIri(ref);
                if (iri == null) {
                    throw new ToolArgException("Entity not found: '" + ref + "'.");
                }
                iris.add(iri);
            }
        }
        return Collections.unmodifiableSet(iris);
    }

    static Set<IRI> resolveAnnotationPropertyIris(OWLModelManager mm, List<String> refs) {
        if (refs.isEmpty()) {
            return Set.of();
        }
        Set<IRI> iris = new LinkedHashSet<>();
        for (String ref : refs) {
            iris.add(Tools.annotationProperty(mm, ref, false).getIRI());
        }
        return Collections.unmodifiableSet(iris);
    }

    static Map<String, Object> axiomSummary(OWLModelManager mm, OWLAxiom ax) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("axiom_type", ax.getAxiomType().getName());
        row.put("rendering", Tools.renderAxiom(mm, ax));
        return row;
    }

    static boolean hasOntologyAnnotationChanges(List<OWLOntologyChange> changes) {
        for (OWLOntologyChange change : changes) {
            if (!change.isAxiomChange()) {
                return true;
            }
        }
        return false;
    }
}
