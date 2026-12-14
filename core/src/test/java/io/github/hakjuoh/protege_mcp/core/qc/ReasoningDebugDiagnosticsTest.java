package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class ReasoningDebugDiagnosticsTest {

    @Test
    @SuppressWarnings("unchecked")
    void classifiesRootVsDerivedUnsatAndProposesRepairsAndMissingDiagnosis() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/dbg#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/dbg"));

        OWLClass root = df.getOWLClass(IRI.create(ns + "RootUnsat"));
        OWLClass derived = df.getOWLClass(IRI.create(ns + "DerivedUnsat"));
        OWLClass a = df.getOWLClass(IRI.create(ns + "A"));
        OWLClass b = df.getOWLClass(IRI.create(ns + "B"));

        OWLAxiom sub1 = df.getOWLSubClassOfAxiom(root, a);
        OWLAxiom sub2 = df.getOWLSubClassOfAxiom(root, b);
        OWLAxiom disj = df.getOWLDisjointClassesAxiom(a, b);
        OWLAxiom derSub = df.getOWLSubClassOfAxiom(derived, root);
        mgr.addAxiom(ont, sub1);
        mgr.addAxiom(ont, sub2);
        mgr.addAxiom(ont, disj);
        mgr.addAxiom(ont, derSub);

        Map<String, Object> rootCauses = ReasoningDebugDiagnostics.classifyRootCauses(
                ont, Set.of(root, derived));
        assertEquals(List.of(root.getIRI().toString()), rootCauses.get("root_unsatisfiable"));
        assertEquals(List.of(derived.getIRI().toString()), rootCauses.get("derived_unsatisfiable"));

        List<Map<String, Object>> steps = ReasoningDebugDiagnostics.buildDerivationSteps(
                Set.of(disj, sub1, sub2), ont.getImportsClosure());
        assertEquals(3, steps.size());

        List<Map<String, Object>> repairs = ReasoningDebugDiagnostics.proposeRepairCandidates(
                List.of(Set.of(disj, sub1, sub2)), ont);
        assertFalse(repairs.isEmpty());

        Map<String, Object> missing = ReasoningDebugDiagnostics.diagnoseMissingEntailment(
                ont, df.getOWLSubClassOfAxiom(derived, b));
        assertEquals(true, missing.get("diagnosed"));
        assertTrue(((List<?>) missing.get("open_world_hints")).size() == 1);
    }
}
