package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class MissingInferenceAbductionServiceTest {

    private static final String NS = "https://example.org/abduction#";

    @Test
    void provesCounterModelAndFindsEquivalentClassUpgradeRepairWithHermit() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/abduction"));

        OWLClass parent = df.getOWLClass(IRI.create(NS + "Parent"));
        OWLClass person = df.getOWLClass(IRI.create(NS + "Person"));
        OWLClass aliceClass = df.getOWLClass(IRI.create(NS + "PersonWithChild"));
        OWLObjectProperty hasChild = df.getOWLObjectProperty(IRI.create(NS + "hasChild"));

        // Parent only has SubClassOf (primitive), so PersonWithChild is NOT inferred to be a Parent
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(parent, person));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(parent, df.getOWLObjectSomeValuesFrom(hasChild, person)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(aliceClass, person));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(aliceClass, df.getOWLObjectSomeValuesFrom(hasChild, person)));

        int initialAxioms = ont.getAxiomCount();
        Map<String, Object> res = MissingInferenceAbductionService.diagnose(
                ont,
                df.getOWLSubClassOfAxiom(aliceClass, parent),
                new ReasonerFactory(),
                6,
                30_000L);

        assertEquals(initialAxioms, ont.getAxiomCount(), "Input ontology must never be mutated");
        assertEquals(false, res.get("entailed"));
        assertEquals(true, res.get("baseline_consistent"));
        assertEquals(true, res.get("counter_model_exists"));
        assertEquals(true, res.get("review_required"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) res.get("abduction_candidates");
        assertFalse(candidates.isEmpty());
        Map<String, Object> top = candidates.get(0);
        assertEquals("upgrade_to_equivalent_class", top.get("kind"));
        assertEquals(true, top.get("achieves_entailment"));
        assertEquals(true, top.get("preserves_consistency"));
        assertTrue(((List<?>) top.get("new_unsatisfiable_classes")).isEmpty());
    }

    @Test
    void shortCircuitsWhenAlreadyEntailedAndFindsMissingConjunctRepair() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/abduction-conj"));

        OWLClass defined = df.getOWLClass(IRI.create(NS + "DefinedRole"));
        OWLClass agent = df.getOWLClass(IRI.create(NS + "Agent"));
        OWLClass active = df.getOWLClass(IRI.create(NS + "ActiveEntity"));
        OWLClass candidate = df.getOWLClass(IRI.create(NS + "Candidate"));

        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(defined,
                df.getOWLObjectIntersectionOf(agent, active)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(candidate, agent));

        Map<String, Object> missing = MissingInferenceAbductionService.diagnose(
                ont, df.getOWLSubClassOfAxiom(candidate, defined), new ReasonerFactory(), 6, 30_000L);
        assertEquals(false, missing.get("entailed"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) missing.get("abduction_candidates");
        assertTrue(candidates.stream().anyMatch(c ->
                "add_missing_conjunct".equals(c.get("kind"))
                        && Boolean.TRUE.equals(c.get("achieves_entailment"))
                        && Boolean.TRUE.equals(c.get("preserves_consistency"))));

        Map<String, Object> already = MissingInferenceAbductionService.diagnose(
                ont, df.getOWLSubClassOfAxiom(candidate, agent), new ReasonerFactory(), 6, 30_000L);
        assertEquals(true, already.get("entailed"));
        assertEquals(false, already.get("counter_model_exists"));
        assertEquals(false, already.get("review_required"));
        assertEquals(false, already.get("timed_out"));
    }

    @Test
    void abductsPropertyDomainAndRangeRepairsForClassAssertions() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/abduction-dom-rng"));

        OWLClass agent = df.getOWLClass(IRI.create(NS + "Agent"));
        OWLClass artifact = df.getOWLClass(IRI.create(NS + "Artifact"));
        OWLObjectProperty creates = df.getOWLObjectProperty(IRI.create(NS + "creates"));
        var alice = df.getOWLNamedIndividual(IRI.create(NS + "alice"));
        var widget = df.getOWLNamedIndividual(IRI.create(NS + "widget"));

        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(agent));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(artifact));
        mgr.addAxiom(ont, df.getOWLObjectPropertyAssertionAxiom(creates, alice, widget));

        Map<String, Object> domRes = MissingInferenceAbductionService.diagnose(
                ont, df.getOWLClassAssertionAxiom(agent, alice), new ReasonerFactory(), 6, 30_000L);
        assertEquals(false, domRes.get("entailed"));
        assertEquals(false, domRes.get("timed_out"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> domCands = (List<Map<String, Object>>) domRes.get("abduction_candidates");
        assertTrue(domCands.stream().anyMatch(c ->
                "add_property_domain".equals(c.get("kind"))
                        && Boolean.TRUE.equals(c.get("achieves_entailment"))
                        && Boolean.TRUE.equals(c.get("preserves_consistency"))));

        Map<String, Object> rngRes = MissingInferenceAbductionService.diagnose(
                ont, df.getOWLClassAssertionAxiom(artifact, widget), new ReasonerFactory(), 6, 30_000L);
        assertEquals(false, rngRes.get("entailed"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rngCands = (List<Map<String, Object>>) rngRes.get("abduction_candidates");
        assertTrue(rngCands.stream().anyMatch(c ->
                "add_property_range".equals(c.get("kind"))
                        && Boolean.TRUE.equals(c.get("achieves_entailment"))
                        && Boolean.TRUE.equals(c.get("preserves_consistency"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void extractsCounterModelWitnessAndAbductsFillerSubsumptionAndTransitivity() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/abduction-rich"));

        OWLClass condition = df.getOWLClass(IRI.create(NS + "Condition"));
        OWLClass organDisorder = df.getOWLClass(IRI.create(NS + "OrganDisorder"));
        OWLClass subTissue = df.getOWLClass(IRI.create(NS + "SubTissue"));
        OWLClass organ = df.getOWLClass(IRI.create(NS + "Organ"));
        OWLObjectProperty locatedIn = df.getOWLObjectProperty(IRI.create(NS + "locatedIn"));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(condition,
                df.getOWLObjectSomeValuesFrom(locatedIn, subTissue)));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(organDisorder,
                df.getOWLObjectSomeValuesFrom(locatedIn, organ)));

        Map<String, Object> fillerRes = MissingInferenceAbductionService.diagnose(
                ont, df.getOWLSubClassOfAxiom(condition, organDisorder),
                new ReasonerFactory(), 6, 30_000L);
        assertEquals(false, fillerRes.get("entailed"));
        assertEquals(true, fillerRes.get("counter_model_exists"));
        Map<String, Object> witness = (Map<String, Object>) fillerRes.get("counter_model_witness");
        assertEquals("class_expression_instance", witness.get("witness_kind"));
        assertTrue(((List<String>) witness.get("entailed_types")).contains(condition.getIRI().toString()));
        List<Map<String, Object>> fillerCands = (List<Map<String, Object>>) fillerRes.get("abduction_candidates");
        assertTrue(fillerCands.stream().anyMatch(c ->
                "add_filler_subsumption".equals(c.get("kind"))
                        && Boolean.TRUE.equals(c.get("achieves_entailment"))
                        && Boolean.TRUE.equals(c.get("preserves_consistency"))));

        // Transitivity abduction on property assertion chain a p b, b p c -> a p c
        OWLObjectProperty partOf = df.getOWLObjectProperty(IRI.create(NS + "partOf"));
        var a = df.getOWLNamedIndividual(IRI.create(NS + "a"));
        var b = df.getOWLNamedIndividual(IRI.create(NS + "b"));
        var c = df.getOWLNamedIndividual(IRI.create(NS + "c"));
        mgr.addAxiom(ont, df.getOWLObjectPropertyAssertionAxiom(partOf, a, b));
        mgr.addAxiom(ont, df.getOWLObjectPropertyAssertionAxiom(partOf, b, c));

        Map<String, Object> transRes = MissingInferenceAbductionService.diagnose(
                ont, df.getOWLObjectPropertyAssertionAxiom(partOf, a, c),
                new ReasonerFactory(), 6, 30_000L);
        assertEquals(false, transRes.get("entailed"));
        assertEquals(true, transRes.get("counter_model_exists"));
        Map<String, Object> transWitness = (Map<String, Object>) transRes.get("counter_model_witness");
        assertEquals("negative_property_assertion", transWitness.get("witness_kind"));
        List<Map<String, Object>> transCands = (List<Map<String, Object>>) transRes.get("abduction_candidates");
        assertTrue(transCands.stream().anyMatch(cand ->
                "add_transitive_property".equals(cand.get("kind"))
                        && Boolean.TRUE.equals(cand.get("achieves_entailment"))
                        && Boolean.TRUE.equals(cand.get("preserves_consistency"))));
    }
}
