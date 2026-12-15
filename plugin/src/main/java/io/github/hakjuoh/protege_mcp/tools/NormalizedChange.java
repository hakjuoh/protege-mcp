package io.github.hakjuoh.protege_mcp.tools;

import java.util.Map;
import java.util.Objects;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;

/**
 * Manager-independent cached axiom delta; it deliberately retains no live ontology reference.
 *
 * <p>When {@code targetOntologyKey} is {@code null}, the change targets the active ontology;
 * otherwise it targets the loaded ontology whose {@code WorkspaceFingerprints.ontologyKey} matches.
 */
record NormalizedChange(Operation operation, OWLAxiom axiom, String targetOntologyKey) {

    enum Operation { ADD, REMOVE }

    NormalizedChange(Operation operation, OWLAxiom axiom) {
        this(operation, axiom, null);
    }

    NormalizedChange {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(axiom, "axiom");
    }

    OWLOntologyChange bind(OWLOntology target) {
        return operation == Operation.ADD ? new AddAxiom(target, axiom) : new RemoveAxiom(target, axiom);
    }

    OWLOntologyChange bind(OWLOntology defaultActive, Map<String, OWLOntology> loadedByKey) {
        if (targetOntologyKey == null) {
            return bind(defaultActive);
        }
        OWLOntology target = loadedByKey == null ? null : loadedByKey.get(targetOntologyKey);
        if (target == null) {
            throw new ToolArgException("Target ontology '" + targetOntologyKey
                    + "' is no longer loaded in the workspace.");
        }
        return bind(target);
    }
}
