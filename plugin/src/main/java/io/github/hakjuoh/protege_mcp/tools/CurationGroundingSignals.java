package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;

import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalRecord;
import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/** Best-effort post-commit grounding signal recording for curation macros. */
final class CurationGroundingSignals {

    private CurationGroundingSignals() {
    }

    static void recordCurationMintSignal(OWLModelManager mm, OWLEntity created,
            List<OWLOntologyChange> changes, String changeSetDigest) {
        if (created == null || !created.isOWLClass()) {
            return;
        }
        recordMintedClasses(mm, List.of(created.asOWLClass()), changes, changeSetDigest, "create_term");
    }

    static void recordBatchMintSignals(OWLModelManager mm, List<? extends OWLEntity> created,
            Set<OWLEntity> preexisting, List<OWLOntologyChange> changes, String changeSetDigest) {
        if (created == null || created.isEmpty()) {
            return;
        }
        List<OWLClass> mintedClasses = new ArrayList<>();
        for (OWLEntity entity : created) {
            if (entity != null && entity.isOWLClass()
                    && (preexisting == null || !preexisting.contains(entity))) {
                mintedClasses.add(entity.asOWLClass());
            }
        }
        if (mintedClasses.isEmpty()) {
            return;
        }
        recordMintedClasses(mm, mintedClasses, changes, changeSetDigest, "create_terms");
    }

    private static void recordMintedClasses(OWLModelManager mm, List<OWLClass> mintedClasses,
            List<OWLOntologyChange> changes, String changeSetDigest, String toolName) {
        try {
            ProjectPolicy policy = ChangeSetTools.effectivePolicy(mm, null);
            if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
                return;
            }
            List<GroundingSignalRecord> records = new ArrayList<>(mintedClasses.size());
            for (OWLClass cls : mintedClasses) {
                String iri = cls.getIRI().toString();
                String label = null;
                Set<String> parents = new TreeSet<>();
                for (OWLOntologyChange ch : changes) {
                    if (!(ch instanceof AddAxiom add)) {
                        continue;
                    }
                    OWLAxiom ax = add.getAxiom();
                    if (ax instanceof OWLAnnotationAssertionAxiom ann
                            && ann.getSubject().equals(cls.getIRI())
                            && ann.getProperty().isLabel()
                            && ann.getValue() instanceof OWLLiteral lit
                            && label == null) {
                        label = lit.getLiteral();
                    } else if (ax instanceof OWLSubClassOfAxiom sub
                            && sub.getSubClass().equals(cls)
                            && !sub.getSuperClass().isAnonymous()) {
                        parents.add(sub.getSuperClass().asOWLClass().getIRI().toString());
                    }
                }
                records.add(new GroundingSignalRecord(
                        1, "term_minted", "mint",
                        null, null, null,
                        iri, label, List.copyOf(parents),
                        null, null, changeSetDigest, null,
                        null, null, null, null, Map.of("tool", toolName)));
            }
            Path root = policy.projectRoot().toRealPath();
            Path store = GroundingSignalStore.resolveStorePath(policy, root);
            GroundingSignalStore.append(root, store, records);
        } catch (IOException | RuntimeException ignored) {
            // Post-commit grounding signal recording is best-effort.
        }
    }
}
