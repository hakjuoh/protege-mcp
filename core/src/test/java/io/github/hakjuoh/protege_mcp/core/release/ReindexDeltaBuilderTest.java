package io.github.hakjuoh.protege_mcp.core.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class ReindexDeltaBuilderTest {

    @Test
    @SuppressWarnings("unchecked")
    void buildComputesAddedRemovedDeprecatedAndModifiedIris() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/ont#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/ont"));
        OWLClass kept = df.getOWLClass(IRI.create(ns + "Kept"));
        OWLClass added = df.getOWLClass(IRI.create(ns + "Added"));
        OWLClass deprecated = df.getOWLClass(IRI.create(ns + "Deprecated"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(kept));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(added));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(deprecated));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getOWLDeprecated(), deprecated.getIRI(), df.getOWLLiteral(true)));

        Map<String, Object> delta = ReindexDeltaBuilder.build(
                ont, "sha256:prev",
                List.of(ns + "Kept", ns + "Removed"),
                List.of("m1"));
        assertEquals(List.of(ns + "Added", ns + "Deprecated"), delta.get("added_iris"));
        assertEquals(List.of(ns + "Removed"), delta.get("removed_iris"));
        assertEquals(List.of(ns + "Deprecated"), delta.get("deprecated_iris"));
        assertEquals(List.of(ns + "Kept"), delta.get("modified_iris"));
        assertEquals(List.of("m1"), delta.get("mapping_changes"));
        assertTrue(delta.get("entity_metadata") instanceof List<?> meta && meta.size() == 3);
        assertTrue(String.valueOf(delta.get("current_fingerprint")).startsWith("sha256:"));
    }
}
