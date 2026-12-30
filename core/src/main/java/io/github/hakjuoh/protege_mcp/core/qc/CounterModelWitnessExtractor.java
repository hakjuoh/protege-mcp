package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;

/**
 * Extracts a structured counter-model witness in an isolated ontology copy whenever an expected
 * OWL axiom is not entailed.
 */
final class CounterModelWitnessExtractor {

    private static final IRI WITNESS_IRI = IRI.create("urn:protege-mcp:counter-model-witness");
    private static final int MAX_WITNESS_TYPES = 50;

    private CounterModelWitnessExtractor() {
    }

    record CounterModelResult(boolean exists, Map<String, Object> witness) {
    }

    static CounterModelResult extract(OWLOntology active, Set<OWLOntology> closure,
            OWLAxiom targetAxiom, OWLReasonerFactory reasonerFactory, OWLReasoner baseline,
            long timeoutMs) {
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        if (targetAxiom instanceof OWLSubClassOfAxiom sc) {
            OWLClassExpression witnessExpr = df.getOWLObjectIntersectionOf(
                    sc.getSubClass(), df.getOWLObjectComplementOf(sc.getSuperClass()));
            if (!baseline.isSatisfiable(witnessExpr)) {
                return new CounterModelResult(false, null);
            }
            Map<String, Object> witness = probeClassWitness(
                    active, closure, witnessExpr, df.getOWLObjectComplementOf(sc.getSuperClass()),
                    "class_expression_instance", null, reasonerFactory, timeoutMs);
            return new CounterModelResult(true, witness);
        }
        if (targetAxiom instanceof OWLClassAssertionAxiom ca) {
            return probeIndividualNegation(active, closure, ca, reasonerFactory, timeoutMs);
        }
        if (targetAxiom instanceof OWLEquivalentClassesAxiom eq) {
            List<OWLClassExpression> exprs = eq.getClassExpressionsAsList();
            if (exprs.size() >= 2) {
                OWLClassExpression a = exprs.get(0);
                OWLClassExpression b = exprs.get(1);
                OWLClassExpression forward = df.getOWLObjectIntersectionOf(a, df.getOWLObjectComplementOf(b));
                if (baseline.isSatisfiable(forward)) {
                    Map<String, Object> witness = probeClassWitness(
                            active, closure, forward, df.getOWLObjectComplementOf(b),
                            "equivalence_asymmetry", "forward", reasonerFactory, timeoutMs);
                    return new CounterModelResult(true, witness);
                }
                OWLClassExpression reverse = df.getOWLObjectIntersectionOf(b, df.getOWLObjectComplementOf(a));
                if (baseline.isSatisfiable(reverse)) {
                    Map<String, Object> witness = probeClassWitness(
                            active, closure, reverse, df.getOWLObjectComplementOf(a),
                            "equivalence_asymmetry", "reverse", reasonerFactory, timeoutMs);
                    return new CounterModelResult(true, witness);
                }
                return new CounterModelResult(false, null);
            }
        }
        if (targetAxiom instanceof OWLDisjointClassesAxiom disj) {
            List<OWLClassExpression> exprs = disj.getClassExpressionsAsList();
            for (int i = 0; i < exprs.size(); i++) {
                for (int j = i + 1; j < exprs.size(); j++) {
                    OWLClassExpression overlap = df.getOWLObjectIntersectionOf(exprs.get(i), exprs.get(j));
                    if (baseline.isSatisfiable(overlap)) {
                        Map<String, Object> witness = probeClassWitness(
                                active, closure, overlap, null,
                                "shared_instance", null, reasonerFactory, timeoutMs);
                        return new CounterModelResult(true, witness);
                    }
                }
            }
            return new CounterModelResult(false, null);
        }
        if (targetAxiom instanceof OWLObjectPropertyAssertionAxiom opa) {
            return probeNegativePropertyAssertion(active, closure, opa, reasonerFactory, timeoutMs);
        }
        Map<String, Object> generic = new LinkedHashMap<>();
        generic.put("witness_kind", "unentailed_axiom");
        generic.put("witness_condition", HeadlessEntitySupport.renderObject(targetAxiom, closure));
        generic.put("entailed_types", List.of());
        return new CounterModelResult(true, generic);
    }

    private static Map<String, Object> probeClassWitness(OWLOntology active,
            Set<OWLOntology> closure, OWLClassExpression witnessExpr,
            OWLClassExpression negatedTarget, String witnessKind, String failingDirection,
            OWLReasonerFactory reasonerFactory, long timeoutMs) {
        Map<String, Object> witness = new LinkedHashMap<>();
        witness.put("witness_kind", witnessKind);
        if (failingDirection != null) {
            witness.put("failing_direction", failingDirection);
        }
        witness.put("witness_condition", HeadlessEntitySupport.renderObject(witnessExpr, closure));
        if (negatedTarget != null) {
            witness.put("negated_target", HeadlessEntitySupport.renderObject(negatedTarget, closure));
        }

        List<String> entailedTypes = new ArrayList<>();
        TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Counter-model witness cancelled"));
        try {
            OWLOntology probe = cloneClosure(active);
            OWLDataFactory probeDf = probe.getOWLOntologyManager().getOWLDataFactory();
            OWLNamedIndividual witnessInd = probeDf.getOWLNamedIndividual(WITNESS_IRI);
            probe.getOWLOntologyManager().applyChange(
                    new AddAxiom(probe, probeDf.getOWLClassAssertionAxiom(witnessExpr, witnessInd)));
            OWLReasoner r = tracking.createNonBufferingReasoner(
                    probe, new SimpleConfiguration(Math.max(100L, timeoutMs)));
            if (r.isConsistent()) {
                entailedTypes = collectNamedTypes(r, witnessInd);
            }
        } catch (RuntimeException ignored) {
            // Fall back to witness condition without enriched type list if probe times out.
        } finally {
            tracking.disposeAll();
        }
        witness.put("entailed_types", entailedTypes);
        return witness;
    }

    private static CounterModelResult probeIndividualNegation(OWLOntology active,
            Set<OWLOntology> closure, OWLClassAssertionAxiom ca,
            OWLReasonerFactory reasonerFactory, long timeoutMs) {
        TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Counter-model witness cancelled"));
        try {
            OWLOntology probe = cloneClosure(active);
            OWLDataFactory probeDf = probe.getOWLOntologyManager().getOWLDataFactory();
            OWLClassExpression negated = probeDf.getOWLObjectComplementOf(ca.getClassExpression());
            probe.getOWLOntologyManager().applyChange(new AddAxiom(probe,
                    probeDf.getOWLClassAssertionAxiom(negated, ca.getIndividual())));
            OWLReasoner r = tracking.createNonBufferingReasoner(
                    probe, new SimpleConfiguration(Math.max(100L, timeoutMs)));
            if (!r.isConsistent()) {
                return new CounterModelResult(false, null);
            }
            Map<String, Object> witness = new LinkedHashMap<>();
            witness.put("witness_kind", "existing_individual");
            if (ca.getIndividual().isNamed()) {
                witness.put("individual", ca.getIndividual().asOWLNamedIndividual().getIRI().toString());
            }
            witness.put("witness_condition",
                    HeadlessEntitySupport.renderObject(ca.getIndividual(), closure)
                            + " Type " + HeadlessEntitySupport.renderObject(negated, closure));
            witness.put("negated_target", HeadlessEntitySupport.renderObject(negated, closure));
            witness.put("entailed_types", ca.getIndividual().isNamed()
                    ? collectNamedTypes(r, ca.getIndividual().asOWLNamedIndividual())
                    : List.of());
            return new CounterModelResult(true, witness);
        } finally {
            tracking.disposeAll();
        }
    }

    private static CounterModelResult probeNegativePropertyAssertion(OWLOntology active,
            Set<OWLOntology> closure, OWLObjectPropertyAssertionAxiom opa,
            OWLReasonerFactory reasonerFactory, long timeoutMs) {
        TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Counter-model witness cancelled"));
        try {
            OWLOntology probe = cloneClosure(active);
            OWLDataFactory probeDf = probe.getOWLOntologyManager().getOWLDataFactory();
            OWLAxiom negAx = probeDf.getOWLNegativeObjectPropertyAssertionAxiom(
                    opa.getProperty(), opa.getSubject(), opa.getObject());
            probe.getOWLOntologyManager().applyChange(new AddAxiom(probe, negAx));
            OWLReasoner r = tracking.createNonBufferingReasoner(
                    probe, new SimpleConfiguration(Math.max(100L, timeoutMs)));
            if (!r.isConsistent()) {
                return new CounterModelResult(false, null);
            }
            Map<String, Object> witness = new LinkedHashMap<>();
            witness.put("witness_kind", "negative_property_assertion");
            OWLIndividual subj = opa.getSubject();
            if (subj.isNamed()) {
                witness.put("individual", subj.asOWLNamedIndividual().getIRI().toString());
            }
            witness.put("witness_condition", HeadlessEntitySupport.renderObject(negAx, closure));
            witness.put("entailed_types", subj.isNamed()
                    ? collectNamedTypes(r, subj.asOWLNamedIndividual())
                    : List.of());
            return new CounterModelResult(true, witness);
        } finally {
            tracking.disposeAll();
        }
    }

    private static List<String> collectNamedTypes(OWLReasoner reasoner, OWLNamedIndividual ind) {
        Set<String> types = new TreeSet<>();
        for (OWLClass cls : reasoner.getTypes(ind, false).getFlattened()) {
            if (!cls.isOWLThing() && !cls.isOWLNothing()) {
                types.add(cls.getIRI().toString());
            }
        }
        return types.stream().limit(MAX_WITNESS_TYPES).toList();
    }

    private static OWLOntology cloneClosure(OWLOntology active) {
        try {
            OWLOntologyManager mgr = OwlManagers.create();
            IRI iri = active.getOntologyID().getOntologyIRI()
                    .or(IRI.create("urn:protege-mcp:isolated-counter-model"));
            OWLOntology clone = mgr.createOntology(new OWLOntologyID(iri, null));
            for (OWLOntology ont : active.getImportsClosure()) {
                mgr.addAxioms(clone, ont.getAxioms());
            }
            return clone;
        } catch (OWLOntologyCreationException e) {
            throw new IllegalStateException("Failed to create isolated counter-model clone", e);
        }
    }
}
