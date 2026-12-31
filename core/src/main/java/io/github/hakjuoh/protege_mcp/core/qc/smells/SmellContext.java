package io.github.hakjuoh.protege_mcp.core.qc.smells;

import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.OwnedSignature;

/**
 * Immutable, precomputed inputs shared by every {@link SmellCheck} in one
 * {@link ModelingQualitySmells#run} invocation: the ontology scope/closure, the owned-signature
 * snapshot, resolved label/definition property vocabularies, the policy hints, the example cap,
 * and the classified reasoner (possibly {@code null}). Checks read only; they never mutate it.
 */
public record SmellContext(OWLOntology active, Set<OWLOntology> scope, Set<OWLOntology> closure,
        boolean includeImports, OwnedSignature ownedSig, Set<String> labelProps,
        Set<String> defProps, EntityVocabulary.PolicyHints hints, int cap,
        OWLReasoner reasoner) {
}
