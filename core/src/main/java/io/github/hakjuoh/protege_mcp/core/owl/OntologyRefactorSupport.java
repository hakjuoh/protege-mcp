package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyID;

/**
 * Shared deterministic ordering, filtering, and change-summary helpers for ontology refactorers.
 */
final class OntologyRefactorSupport {

    static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    private OntologyRefactorSupport() {
    }

    record AxiomChangeCounts(int removed, int added) {
    }

    static AxiomChangeCounts countAxiomChanges(List<? extends OWLOntologyChange> changes) {
        int removed = 0;
        int added = 0;
        for (OWLOntologyChange c : changes) {
            if (c.isRemoveAxiom()) {
                removed++;
            } else if (c.isAddAxiom()) {
                added++;
            }
        }
        return new AxiomChangeCounts(removed, added);
    }

    static boolean matchesEntityFilter(OWLAxiom ax, Set<IRI> filter) {
        if (filter.isEmpty()) {
            return true;
        }
        for (OWLEntity e : ax.getSignature()) {
            if (filter.contains(e.getIRI())) {
                return true;
            }
        }
        if (ax instanceof OWLAnnotationAssertionAxiom ann) {
            if (ann.getSubject() instanceof IRI s && filter.contains(s)) {
                return true;
            }
            if (ann.getValue() instanceof IRI v && filter.contains(v)) {
                return true;
            }
        }
        return false;
    }

    static boolean isDeclaredAnywhere(Set<OWLOntology> targets, OWLEntity entity) {
        for (OWLOntology ont : targets) {
            if (ont.isDeclared(entity)) {
                return true;
            }
        }
        return false;
    }

    static List<OWLOntology> sortedOntologies(Set<OWLOntology> ontologies) {
        List<OWLOntology> list = new ArrayList<>(ontologies);
        list.sort(Comparator.comparing(OntologyRefactorSupport::ontologyLabel));
        return list;
    }

    static <T extends OWLAxiom> List<T> sortedAxioms(Collection<T> axioms) {
        List<T> list = new ArrayList<>(axioms);
        list.sort(Comparator.comparing(Object::toString));
        return list;
    }

    static List<String> affectedOntologyLabels(List<? extends OWLOntologyChange> changes) {
        Set<String> labels = new LinkedHashSet<>();
        for (OWLOntologyChange c : changes) {
            labels.add(ontologyLabel(c.getOntology()));
        }
        return List.copyOf(labels);
    }

    static String ontologyLabel(OWLOntology ont) {
        OWLOntologyID id = ont.getOntologyID();
        if (id.getOntologyIRI().isPresent()) {
            return id.getOntologyIRI().get().toString();
        }
        return "(anonymous)";
    }
}
