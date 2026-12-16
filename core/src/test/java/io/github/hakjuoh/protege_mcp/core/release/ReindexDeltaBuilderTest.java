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

    @Test
    @SuppressWarnings("unchecked")
    void deltaAgainstAVerifiedBaselineListsRemovedAndOnlyChangedEntities() throws Exception {
        String ns = "http://example.org/ont#";
        // Baseline release: Kept (unchanged), Changed (SubClassOf Old), Obsolete.
        OWLOntologyManager baseMgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory bdf = baseMgr.getOWLDataFactory();
        OWLOntology baselineOnt = baseMgr.createOntology(IRI.create("http://example.org/ont"));
        OWLClass bKept = bdf.getOWLClass(IRI.create(ns + "Kept"));
        OWLClass bChanged = bdf.getOWLClass(IRI.create(ns + "Changed"));
        OWLClass bObsolete = bdf.getOWLClass(IRI.create(ns + "Obsolete"));
        OWLClass bOld = bdf.getOWLClass(IRI.create(ns + "Old"));
        for (OWLClass c : List.of(bKept, bChanged, bObsolete, bOld)) {
            baseMgr.addAxiom(baselineOnt, bdf.getOWLDeclarationAxiom(c));
        }
        baseMgr.addAxiom(baselineOnt, bdf.getOWLSubClassOfAxiom(bChanged, bOld));

        // Current release: Obsolete gone, New added, Changed now SubClassOf New (Kept is never mentioned).
        OWLOntologyManager curMgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = curMgr.getOWLDataFactory();
        OWLOntology current = curMgr.createOntology(IRI.create("http://example.org/ont"));
        OWLClass kept = df.getOWLClass(IRI.create(ns + "Kept"));
        OWLClass changed = df.getOWLClass(IRI.create(ns + "Changed"));
        OWLClass old = df.getOWLClass(IRI.create(ns + "Old"));
        OWLClass fresh = df.getOWLClass(IRI.create(ns + "New"));
        for (OWLClass c : List.of(kept, changed, old, fresh)) {
            curMgr.addAxiom(current, df.getOWLDeclarationAxiom(c));
        }
        curMgr.addAxiom(current, df.getOWLSubClassOfAxiom(changed, fresh));

        Map<String, Object> delta = ReindexDeltaBuilder.build(current,
                ReindexDeltaBuilder.Baseline.capture(baselineOnt, "sha256:previous"), List.of());

        assertEquals("compared", delta.get("baseline"));
        assertEquals("sha256:previous", delta.get("previous_fingerprint"));
        assertEquals(List.of(ns + "New"), delta.get("added_iris"));
        assertEquals(List.of(ns + "Obsolete"), delta.get("removed_iris"),
                "downstream re-indexers must see removed entities to purge them");
        assertEquals(List.of(ns + "Changed", ns + "Old"), delta.get("modified_iris"),
                "only entities whose axioms changed are modified (Kept is untouched)");
    }

    @Test
    void deltaWithoutABaselineIsMarkedNoneNotPresentedAsAChangeSet() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/ont"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create("http://example.org/ont#A"))));

        Map<String, Object> delta = ReindexDeltaBuilder.build(ont, (ReindexDeltaBuilder.Baseline) null, List.of());

        assertEquals("none", delta.get("baseline"));
        assertEquals(List.of(), delta.get("modified_iris"));
        assertEquals(List.of(), delta.get("removed_iris"));
    }
}
