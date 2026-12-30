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
import org.semanticweb.owlapi.model.OWLObjectProperty;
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
        assertEquals(true, missing.get("review_required"));
        assertFalse(missing.containsKey("open_world_hints"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void tracesEquivalentAndDomainRangeUnsatBuildsRoleStepsAndMinimalHittingSets() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/dbg2#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/dbg2"));

        OWLClass root = df.getOWLClass(IRI.create(ns + "RootUnsat"));
        OWLClass eqDerived = df.getOWLClass(IRI.create(ns + "EqDerived"));
        OWLClass domDerived = df.getOWLClass(IRI.create(ns + "DomDerived"));
        OWLClass entity = df.getOWLClass(IRI.create(ns + "Entity"));
        OWLClass process = df.getOWLClass(IRI.create(ns + "Process"));
        OWLClass material = df.getOWLClass(IRI.create(ns + "Material"));
        OWLClass definedProc = df.getOWLClass(IRI.create(ns + "DefinedProcess"));
        OWLClass subProc = df.getOWLClass(IRI.create(ns + "SubProcess"));
        OWLObjectProperty rel = df.getOWLObjectProperty(IRI.create(ns + "hasPart"));

        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(eqDerived,
                df.getOWLObjectIntersectionOf(entity, root)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(domDerived,
                df.getOWLObjectSomeValuesFrom(rel, entity)));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(rel, root));

        Map<String, Object> rootCauses = ReasoningDebugDiagnostics.classifyRootCauses(
                ont, Set.of(root, eqDerived, domDerived));
        assertEquals(List.of(root.getIRI().toString()), rootCauses.get("root_unsatisfiable"));
        assertTrue(((List<?>) rootCauses.get("derived_unsatisfiable")).contains(eqDerived.getIRI().toString()));
        assertTrue(((List<?>) rootCauses.get("derived_unsatisfiable")).contains(domDerived.getIRI().toString()));

        // Missing entailment with OWA only-blocker and missing conjunct
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(definedProc,
                df.getOWLObjectIntersectionOf(process, df.getOWLObjectSomeValuesFrom(rel, material))));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(subProc, process));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(subProc, df.getOWLObjectAllValuesFrom(rel, material)));

        Map<String, Object> missing = ReasoningDebugDiagnostics.diagnoseMissingEntailment(
                ont, df.getOWLSubClassOfAxiom(subProc, definedProc));
        assertEquals(true, missing.get("review_required"));
        assertEquals(false, missing.get("lacks_equivalent_definition"));
        assertFalse(((List<?>) missing.get("owa_blockers")).isEmpty());
        assertFalse(((List<?>) missing.get("missing_conjuncts")).isEmpty());
        assertFalse(((List<?>) missing.get("property_gaps")).isEmpty());

        Map<String, Object> selfMissing = ReasoningDebugDiagnostics.diagnoseMissingEntailment(
                ont, df.getOWLSubClassOfAxiom(process, definedProc));
        assertEquals(true, selfMissing.get("review_required"));
        List<Map<String, Object>> selfConjuncts = (List<Map<String, Object>>) selfMissing.get("missing_conjuncts");
        assertTrue(selfConjuncts.stream().noneMatch(c -> "Process".equals(c.get("manchester"))));

        // Derivation steps have causal roles
        OWLAxiom j1a = df.getOWLSubClassOfAxiom(root, process);
        OWLAxiom j1b = df.getOWLSubClassOfAxiom(root, material);
        OWLAxiom j2a = df.getOWLSubClassOfAxiom(eqDerived, entity);
        OWLAxiom j2b = df.getOWLDisjointClassesAxiom(process, material);
        mgr.addAxiom(ont, j1a);
        mgr.addAxiom(ont, j1b);
        mgr.addAxiom(ont, j2a);
        mgr.addAxiom(ont, j2b);
        List<Map<String, Object>> steps = ReasoningDebugDiagnostics.buildDerivationSteps(
                Set.of(j1a, j1b, j2b), ont.getImportsClosure());
        assertTrue(steps.stream().allMatch(s -> s.get("role") != null));

        // 2-justification hitting set of size 2 when no single axiom covers both
        List<Map<String, Object>> repairs = ReasoningDebugDiagnostics.proposeRepairCandidates(
                List.of(Set.of(j1a, j1b), Set.of(j2a)), ont);
        assertFalse(repairs.isEmpty());
        assertEquals(2, repairs.get(0).get("plan_size"));
        assertEquals(2, repairs.get(0).get("justifications_covered"));
        assertEquals(true, repairs.get(0).get("owned_axioms_only"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void diagnoseMissingEntailmentReturnsTrulyNearestCommonAncestorsAndCapsAtSchemaLimit()
            throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/nca#";
        OWLOntology chainOnt = mgr.createOntology(IRI.create("http://example.org/nca-chain"));
        OWLClass a = df.getOWLClass(IRI.create(ns + "A"));
        OWLClass b = df.getOWLClass(IRI.create(ns + "B"));
        OWLClass prev = df.getOWLClass(IRI.create(ns + "C0"));
        mgr.addAxiom(chainOnt, df.getOWLSubClassOfAxiom(a, prev));
        mgr.addAxiom(chainOnt, df.getOWLSubClassOfAxiom(b, prev));
        for (int i = 1; i <= 250; i++) {
            OWLClass next = df.getOWLClass(IRI.create(ns + "C" + i));
            mgr.addAxiom(chainOnt, df.getOWLSubClassOfAxiom(prev, next));
            prev = next;
        }
        Map<String, Object> chainDiag = ReasoningDebugDiagnostics.diagnoseMissingEntailment(
                chainOnt, df.getOWLSubClassOfAxiom(a, b));
        assertEquals(List.of(ns + "C0"), chainDiag.get("nearest_common_ancestors"),
                "only the single most specific common ancestor should be reported");
        assertFalse(chainDiag.containsKey("nearest_common_ancestors_truncated"));

        OWLOntology wideOnt = mgr.createOntology(IRI.create("http://example.org/nca-wide"));
        for (int i = 0; i < 210; i++) {
            OWLClass p = df.getOWLClass(IRI.create(ns + "P" + i));
            mgr.addAxiom(wideOnt, df.getOWLSubClassOfAxiom(a, p));
            mgr.addAxiom(wideOnt, df.getOWLSubClassOfAxiom(b, p));
        }
        Map<String, Object> wideDiag = ReasoningDebugDiagnostics.diagnoseMissingEntailment(
                wideOnt, df.getOWLSubClassOfAxiom(a, b));
        List<String> capped = (List<String>) wideDiag.get("nearest_common_ancestors");
        assertEquals(200, capped.size(), "nearest_common_ancestors must stay within schema maxItems");
        assertEquals(true, wideDiag.get("nearest_common_ancestors_truncated"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void preservesMutuallyEquivalentRootUnsatCycleAndUsesJustificationClassificationWithHermit()
            throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/scc#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/scc"));

        OWLClass a = df.getOWLClass(IRI.create(ns + "A"));
        OWLClass b = df.getOWLClass(IRI.create(ns + "B"));
        OWLClass root1 = df.getOWLClass(IRI.create(ns + "RootOne"));
        OWLClass root2 = df.getOWLClass(IRI.create(ns + "RootTwo"));
        OWLClass child = df.getOWLClass(IRI.create(ns + "ChildDerived"));

        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(a, b));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(root1, a));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(root1, b));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(root1, root2));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(child, root2));

        // Structural SCC mode: mutually equivalent root1 & root2 must both remain roots (never empty!)
        Map<String, Object> structural = ReasoningDebugDiagnostics.classifyRootCauses(
                ont, Set.of(root1, root2, child));
        assertEquals("structural", structural.get("method"));
        assertEquals(List.of(root1.getIRI().toString(), root2.getIRI().toString()),
                structural.get("root_unsatisfiable"));
        assertEquals(List.of(child.getIRI().toString()), structural.get("derived_unsatisfiable"));
        assertTrue(structural.containsKey("root_cycles"));

        // Justification-based mode with real HermiT reasoner
        Map<String, Object> justified = ReasoningDebugDiagnostics.classifyRootCauses(
                ont, Set.of(root1, root2, child),
                new org.semanticweb.HermiT.ReasonerFactory(), 15_000L);
        assertEquals("justification_based", justified.get("method"));
        assertEquals(List.of(root1.getIRI().toString()), justified.get("root_unsatisfiable"));
        List<String> derivedList = (List<String>) justified.get("derived_unsatisfiable");
        assertTrue(derivedList.contains(root2.getIRI().toString()));
        assertTrue(derivedList.contains(child.getIRI().toString()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void solvesSizeFourMinimalHittingSetAndBuildsCausalDerivationConclusions() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/mhs#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/mhs"));

        OWLClass z = df.getOWLClass(IRI.create(ns + "Zeta"));
        OWLClass m = df.getOWLClass(IRI.create(ns + "Mid"));
        OWLClass a = df.getOWLClass(IRI.create(ns + "Alpha"));
        OWLClass x1 = df.getOWLClass(IRI.create(ns + "X1"));
        OWLClass x2 = df.getOWLClass(IRI.create(ns + "X2"));
        OWLClass x3 = df.getOWLClass(IRI.create(ns + "X3"));
        OWLClass x4 = df.getOWLClass(IRI.create(ns + "X4"));

        OWLAxiom s1 = df.getOWLSubClassOfAxiom(z, m);
        OWLAxiom s2 = df.getOWLSubClassOfAxiom(m, a);
        OWLAxiom j1 = df.getOWLSubClassOfAxiom(x1, a);
        OWLAxiom j2 = df.getOWLSubClassOfAxiom(x2, a);
        OWLAxiom j3 = df.getOWLSubClassOfAxiom(x3, a);
        OWLAxiom j4 = df.getOWLSubClassOfAxiom(x4, a);
        for (OWLAxiom ax : List.of(s1, s2, j1, j2, j3, j4)) {
            mgr.addAxiom(ont, ax);
        }

        // 4 disjoint justifications require an exact size-4 minimal hitting set
        List<Map<String, Object>> repairs = ReasoningDebugDiagnostics.proposeRepairCandidates(
                List.of(Set.of(j1), Set.of(j2), Set.of(j3), Set.of(j4)), ont);
        assertFalse(repairs.isEmpty());
        Map<String, Object> best = repairs.get(0);
        assertEquals(4, best.get("plan_size"));
        assertEquals(4, best.get("justifications_covered"));
        assertEquals(true, best.get("minimal_hitting_set"));
        assertEquals(true, best.get("search_complete"));

        // Causal derivation steps order Zeta -> Mid before Mid -> Alpha and emit derived_conclusion
        List<Map<String, Object>> steps = ReasoningDebugDiagnostics.buildDerivationSteps(
                Set.of(s2, s1), ont.getImportsClosure());
        assertEquals(2, steps.size());
        assertEquals(List.of(), steps.get(0).get("premise_steps"));
        assertEquals(List.of(1), steps.get(1).get("premise_steps"));
        assertEquals("subclass_transitivity", steps.get(1).get("inference_rule"));
        assertTrue(String.valueOf(steps.get(1).get("derived_conclusion")).contains("Zeta"));
        assertTrue(String.valueOf(steps.get(1).get("derived_conclusion")).contains("Alpha"));
    }
}
