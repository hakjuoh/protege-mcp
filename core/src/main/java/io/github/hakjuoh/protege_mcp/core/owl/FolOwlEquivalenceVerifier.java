package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;

/**
 * Verifies logical equivalence and directional entailment between OWL defining axioms of an
 * entity and FOL/CLIF formulas translated to the OWL 2 DL fragment, using an isolated reasoner
 * when available or canonical structural comparison otherwise.
 */
final class FolOwlEquivalenceVerifier {

    private static final long DEFAULT_TIMEOUT_MS = 10_000L;

    private FolOwlEquivalenceVerifier() {
    }

    static Map<String, Object> verify(OWLOntology active, Set<OWLOntology> closure,
            OWLEntity entity, Set<OWLAxiom> definingAxioms,
            FolOwlTranslator.TranslationResult translation,
            OWLReasonerFactory reasonerFactory, long timeoutMs) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (translation == null || !"owl_dl".equals(translation.expressibility())
                || translation.axioms().isEmpty()) {
            out.put("method", "none");
            out.put("verdict", "beyond_owl");
            return out;
        }
        Set<OWLAxiom> logicalDefining = new LinkedHashSet<>();
        for (OWLAxiom ax : definingAxioms) {
            if (ax.isLogicalAxiom()) {
                logicalDefining.add(ax.getAxiomWithoutAnnotations());
            }
        }
        if (logicalDefining.isEmpty()) {
            out.put("method", "none");
            out.put("verdict", "not_checked");
            return out;
        }

        List<OWLAxiom> folAxioms = translation.axioms().stream()
                .map(OWLAxiom::getAxiomWithoutAnnotations)
                .toList();

        if (reasonerFactory != null) {
            Map<String, Object> reasonerResult = verifyWithReasoner(
                    active, entity, logicalDefining, folAxioms, reasonerFactory,
                    timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS);
            if (reasonerResult != null) {
                return reasonerResult;
            }
        }

        // Fallback: structural canonical equivalence check (no reasoner required or timed out)
        String structuralVerdict = structuralVerdict(
                logicalDefining, folAxioms, active.getOWLOntologyManager().getOWLDataFactory());
        out.put("method", "structural_translation");
        out.put("verdict", structuralVerdict);
        return out;
    }

    private static Map<String, Object> verifyWithReasoner(OWLOntology active, OWLEntity entity,
            Set<OWLAxiom> logicalDefining, List<OWLAxiom> folAxioms,
            OWLReasonerFactory reasonerFactory, long timeoutMs) {
        TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("FOL equivalence check cancelled"));
        try {
            OWLOntology clone = cloneClosure(active);
            if (clone == null) {
                return null;
            }
            OWLReasoner baseReasoner = tracking.createNonBufferingReasoner(
                    clone, new SimpleConfiguration(timeoutMs));
            if (!baseReasoner.isConsistent()) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("method", "reasoner_entailment");
                out.put("verdict", "not_checked");
                return out;
            }
            // An unsatisfiable class vacuously entails every subclass axiom; refuse to report
            // logical equivalence when the target class itself is unsatisfiable.
            if (entity != null && entity.isOWLClass()
                    && !baseReasoner.isSatisfiable(entity.asOWLClass())) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("method", "reasoner_entailment");
                out.put("verdict", "unsatisfiable_entity");
                return out;
            }
            boolean owlEntailsFol = true;
            for (OWLAxiom folAx : folAxioms) {
                if (!baseReasoner.isEntailed(folAx)) {
                    owlEntailsFol = false;
                    break;
                }
            }

            // Direction 2: replace the entity's defining axioms with the translated FOL axioms
            // while keeping all background axioms, and test whether FOL entails OWL's defining axioms.
            OWLOntologyManager mgr = clone.getOWLOntologyManager();
            for (OWLAxiom def : logicalDefining) {
                for (OWLAxiom present : List.copyOf(clone.getAxioms())) {
                    if (present.getAxiomWithoutAnnotations().equals(def)) {
                        mgr.applyChange(new RemoveAxiom(clone, present));
                    }
                }
            }
            for (OWLAxiom folAx : folAxioms) {
                mgr.applyChange(new AddAxiom(clone, folAx));
            }
            OWLReasoner folReasoner = tracking.createNonBufferingReasoner(
                    clone, new SimpleConfiguration(timeoutMs));
            boolean folConsistent = folReasoner.isConsistent();
            boolean folEntailsOwl = false;
            if (folConsistent) {
                folEntailsOwl = true;
                for (OWLAxiom def : logicalDefining) {
                    if (!folReasoner.isEntailed(def)) {
                        folEntailsOwl = false;
                        break;
                    }
                }
            }

            String verdict;
            if (owlEntailsFol && folEntailsOwl) {
                verdict = "equivalent";
            } else if (folEntailsOwl) {
                verdict = "fol_stronger";
            } else if (owlEntailsFol) {
                verdict = "owl_stronger";
            } else {
                verdict = "divergent";
            }

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("method", "reasoner_entailment");
            out.put("verdict", verdict);
            out.put("owl_entails_fol", owlEntailsFol);
            out.put("fol_entails_owl", folEntailsOwl);
            return out;
        } catch (RuntimeException e) {
            return null;
        } finally {
            tracking.disposeAll();
        }
    }

    private static String structuralVerdict(Set<OWLAxiom> logicalDefining,
            List<OWLAxiom> folAxioms, org.semanticweb.owlapi.model.OWLDataFactory df) {
        Set<OWLAxiom> expandedOwl = expandConjunctiveSubclasses(logicalDefining, df);
        Set<OWLAxiom> expandedFol = expandConjunctiveSubclasses(new LinkedHashSet<>(folAxioms), df);
        boolean owlCoversFol = expandedOwl.containsAll(expandedFol);
        boolean folCoversOwl = expandedFol.containsAll(expandedOwl);
        if (owlCoversFol && folCoversOwl) {
            return "structurally_equivalent";
        }
        if (owlCoversFol) {
            return "owl_stronger";
        }
        if (folCoversOwl) {
            return "fol_stronger";
        }
        return "structural_mismatch";
    }

    private static Set<OWLAxiom> expandConjunctiveSubclasses(Set<OWLAxiom> axioms,
            org.semanticweb.owlapi.model.OWLDataFactory df) {
        Set<OWLAxiom> out = new LinkedHashSet<>();
        for (OWLAxiom ax : axioms) {
            if (ax instanceof OWLSubClassOfAxiom sc && !sc.getSubClass().isAnonymous()) {
                OWLClass sub = sc.getSubClass().asOWLClass();
                for (OWLClassExpression conj : sc.getSuperClass().asConjunctSet()) {
                    out.add(df.getOWLSubClassOfAxiom(sub, conj));
                }
            } else if (ax instanceof OWLEquivalentClassesAxiom eq) {
                out.add(eq.getAxiomWithoutAnnotations());
            } else {
                out.add(ax.getAxiomWithoutAnnotations());
            }
        }
        return out;
    }

    private static OWLOntology cloneClosure(OWLOntology active) {
        try {
            OWLOntologyManager mgr = OwlManagers.create();
            IRI iri = active.getOntologyID().getOntologyIRI()
                    .or(IRI.create("urn:protege-mcp:fol-equivalence-check"));
            OWLOntology clone = mgr.createOntology(new OWLOntologyID(iri, null));
            for (OWLOntology ont : active.getImportsClosure()) {
                mgr.addAxioms(clone, ont.getAxioms());
            }
            return clone;
        } catch (OWLOntologyCreationException e) {
            return null;
        }
    }
}
