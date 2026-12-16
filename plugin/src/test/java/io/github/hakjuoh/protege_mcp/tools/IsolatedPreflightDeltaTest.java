package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;

class IsolatedPreflightDeltaTest {

    @Test
    void proposedDeltaChangesOnlyThePrivateValidationSnapshot() throws Exception {
        var manager = OWLManager.createOWLOntologyManager();
        var ontology = manager.createOntology(IRI.create("http://example.org/preflight"));
        var df = manager.getOWLDataFactory();
        var axiom = df.getOWLSubClassOfAxiom(
                df.getOWLClass(IRI.create("http://example.org/preflight#A")),
                df.getOWLClass(IRI.create("http://example.org/preflight#B")));
        IsolatedValidationSnapshot before = IsolatedValidationSnapshot.capture(
                FakeModelManager.over(ontology));

        IsolatedValidationSnapshot proposed = before.withChanges(List.of(
                new NormalizedChange(NormalizedChange.Operation.ADD, axiom)));

        assertEquals(0, ontology.getAxiomCount(), "live ontology stays unchanged");
        assertTrue(proposed.active().containsAxiom(axiom));
        assertNotEquals(before.fingerprint().semanticFingerprint(),
                proposed.fingerprint().semanticFingerprint());
        assertNotEquals(before.closureFingerprint(), proposed.closureFingerprint());
    }

    @Test
    void changeTargetingAnOntologyOutsideTheClosureFailsClosed() throws Exception {
        var manager = OWLManager.createOWLOntologyManager();
        var active = manager.createOntology(IRI.create("http://example.org/preflight"));
        var outside = manager.createOntology(IRI.create("http://example.org/outside"));
        var df = manager.getOWLDataFactory();
        var axiom = df.getOWLSubClassOfAxiom(
                df.getOWLClass(IRI.create("http://example.org/preflight#A")),
                df.getOWLClass(IRI.create("http://example.org/preflight#B")));
        IsolatedValidationSnapshot before = IsolatedValidationSnapshot.capture(
                FakeModelManager.over(active));
        String outsideKey = io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceFingerprints
                .ontologyKey(outside);

        IllegalStateException refused = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> before.withChanges(List.of(new NormalizedChange(
                        NormalizedChange.Operation.ADD, axiom, outsideKey))));
        assertTrue(refused.getMessage().contains("outside the active imports closure"),
                refused.getMessage());
    }
}
