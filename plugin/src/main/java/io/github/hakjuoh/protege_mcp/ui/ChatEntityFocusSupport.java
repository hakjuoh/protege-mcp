package io.github.hakjuoh.protege_mcp.ui;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.OWLWorkspace;
import org.protege.editor.owl.model.selection.OWLSelectionModel;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.parameters.Imports;

import io.github.hakjuoh.protege_mcp.chat.ProtegeFocusLinks;

/**
 * Bridges Ontology Assistant Markdown entity mentions and {@code protege://focus?...} clicks to
 * Protégé's live {@link OWLModelManager} and {@link OWLWorkspace}.
 */
final class ChatEntityFocusSupport {

    private static final String AMBIGUOUS = "\u0000AMBIGUOUS";

    private OWLOntologyID cachedOntologyId;
    private int cachedAxiomCount = -1;
    private int cachedClosureSize = -1;
    private Map<String, String> cachedIndex = Map.of();

    void invalidate() {
        cachedOntologyId = null;
        cachedAxiomCount = -1;
        cachedClosureSize = -1;
        cachedIndex = Map.of();
    }

    /** Resolves a Markdown token (IRI, CURIE, or unambiguous local name) to an entity IRI. */
    String resolveEntityIri(OWLModelManager mm, String token) {
        if (mm == null || token == null || token.isBlank()) {
            return null;
        }
        OWLOntology active = mm.getActiveOntology();
        if (active == null) {
            return null;
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        OWLOntologyID id = active.getOntologyID();
        int axiomCount = active.getAxiomCount();
        int closureSize = closure.size();
        if (!id.equals(cachedOntologyId)
                || axiomCount != cachedAxiomCount
                || closureSize != cachedClosureSize) {
            cachedIndex = buildTokenIndex(mm, active, closure);
            cachedOntologyId = id;
            cachedAxiomCount = axiomCount;
            cachedClosureSize = closureSize;
        }
        String resolved = cachedIndex.get(token);
        return resolved == null || AMBIGUOUS.equals(resolved) ? null : resolved;
    }

    /** Navigates Protégé's selection and active view to the entity encoded in {@code url}. */
    static boolean focusFromUrl(OWLModelManager mm, OWLWorkspace workspace, String url) {
        if (mm == null || workspace == null) {
            return false;
        }
        ProtegeFocusLinks.FocusTarget target = ProtegeFocusLinks.parseFocusUrl(url);
        if (target == null) {
            return false;
        }
        OWLOntology active = mm.getActiveOntology();
        if (active == null) {
            return false;
        }
        OWLEntity entity = resolveEntity(active, target.entity(), target.entityType());
        if (entity == null) {
            return false;
        }
        OWLSelectionModel sel = workspace.getOWLSelectionModel();
        if (sel != null) {
            sel.setSelectedEntity(entity);
        }
        workspace.displayOWLEntity(entity);
        return true;
    }

    static Map<String, String> buildTokenIndex(
            OWLModelManager mm, OWLOntology active, Set<OWLOntology> closure) {
        Map<String, String> prefixToNs = new HashMap<>();
        for (OWLOntology ont : closure) {
            OWLDocumentFormat fmt = mm.getOWLOntologyManager().getOntologyFormat(ont);
            if (fmt instanceof PrefixDocumentFormat pfx) {
                for (Map.Entry<String, String> entry : pfx.getPrefixName2PrefixMap().entrySet()) {
                    String prefixName = entry.getKey();
                    String ns = entry.getValue();
                    if (prefixName != null && ns != null && !ns.isEmpty() && !":".equals(prefixName)) {
                        prefixToNs.putIfAbsent(prefixName, ns);
                    }
                }
            }
        }

        Map<String, String> index = new HashMap<>();
        for (OWLOntology ont : closure) {
            for (OWLEntity entity : ont.getSignature()) {
                String iriStr = entity.getIRI().toString();
                index.put(iriStr, iriStr);

                String local = localNameOf(iriStr);
                if (local != null && !local.isEmpty()) {
                    putUnambiguous(index, local, iriStr);
                }

                for (Map.Entry<String, String> pfx : prefixToNs.entrySet()) {
                    String ns = pfx.getValue();
                    if (iriStr.startsWith(ns) && iriStr.length() > ns.length()) {
                        String curie = pfx.getKey() + iriStr.substring(ns.length());
                        putUnambiguous(index, curie, iriStr);
                    }
                }
            }
        }
        return index;
    }

    private static void putUnambiguous(Map<String, String> index, String key, String iri) {
        String existing = index.get(key);
        if (existing == null) {
            index.put(key, iri);
        } else if (!existing.equals(iri)) {
            index.put(key, AMBIGUOUS);
        }
    }

    private static String localNameOf(String iri) {
        int hash = iri.lastIndexOf('#');
        int slash = iri.lastIndexOf('/');
        int cut = Math.max(hash, slash);
        return cut >= 0 && cut + 1 < iri.length() ? iri.substring(cut + 1) : null;
    }

    private static OWLEntity resolveEntity(OWLOntology active, String entityRef, String entityType) {
        IRI iri;
        try {
            iri = IRI.create(entityRef);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        Set<OWLEntity> matches = active.getEntitiesInSignature(iri, Imports.INCLUDED);
        if (matches.isEmpty()) {
            return null;
        }
        if (entityType != null && !entityType.isBlank()) {
            EntityType<?> wanted = parseEntityType(entityType);
            if (wanted != null) {
                for (OWLEntity match : matches) {
                    if (match.getEntityType() == wanted) {
                        return match;
                    }
                }
            }
        }
        return matches.iterator().next();
    }

    private static EntityType<?> parseEntityType(String raw) {
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "class" -> EntityType.CLASS;
            case "object_property" -> EntityType.OBJECT_PROPERTY;
            case "data_property" -> EntityType.DATA_PROPERTY;
            case "annotation_property" -> EntityType.ANNOTATION_PROPERTY;
            case "individual" -> EntityType.NAMED_INDIVIDUAL;
            case "datatype" -> EntityType.DATATYPE;
            default -> null;
        };
    }
}
