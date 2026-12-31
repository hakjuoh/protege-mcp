package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

import io.github.hakjuoh.protege_mcp.core.qc.smells.SmellCheck;
import io.github.hakjuoh.protege_mcp.core.qc.smells.SmellContext;
import io.github.hakjuoh.protege_mcp.core.qc.smells.*;


/**
 * Registry of the 28 deterministic, opt-in, ontology-agnostic modeling quality smell checks for
 * {@code validate_ontology} and {@code run_project_qc}. Each check is a
 * {@link SmellCheck} implementation; {@link #REGISTRY} is the single source of truth for both
 * dispatch order and {@link #SMELL_IDS}. To add a check, implement {@link SmellCheck} and append it
 * here.
 */
public final class ModelingQualitySmells {

    /** All checks, in the order their findings are reported. */
    static final List<SmellCheck> REGISTRY = List.of(
            new RedundantSubclassSmell(),
            new InconsistentAnnotationPropertySmell(),
            new InconsistentLanguageTagsSmell(),
            new SiblingPatternSmell(),
            new MissingSiblingDisjointnessSmell(),
            new TopPropertyAttachmentSmell(),
            new NearDuplicateConceptsSmell(),
            new UnformalizedDefinitionMentionSmell(),
            new AsymmetricInversePropertySmell(),
            new RedundantRestrictionOrEquivalenceSmell(),
            new DuplicateDefinitionSmell(),
            new MultipleDefinitionsSmell(),
            new ImportedLabelCollisionSmell(),
            new AnnotationWhitespaceSmell(),
            new CircularDefinitionSmell(),
            new SubpropertyDomainRangeMismatchSmell(),
            new MultipleDomainOrRangeSmell(),
            new SymmetricPropertyDomainRangeMismatchSmell(),
            new PunningUsageSmell(),
            new SkosLabelDisjointnessSmell(),
            new UniversalWithoutExistentialSmell(),
            new PropertyCharacteristicConflictSmell(),
            new PlaceholderDefinitionSmell(),
            new DanglingReplacementSmell(),
            new VacuousAxiomSmell(),
            new UnusedPropertySmell(),
            new UnusedImportSmell(),
            new MissingOntologyMetadataSmell());

    public static final Set<String> SMELL_IDS = REGISTRY.stream()
            .map(SmellCheck::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    private ModelingQualitySmells() {
    }

    public static List<Map<String, Object>> run(OWLOntology active, boolean includeImports,
            Set<String> enabledChecks, int limit) {
        return run(active, includeImports, enabledChecks, limit, null,
                EntityVocabulary.PolicyHints.NONE);
    }

    public static List<Map<String, Object>> run(OWLOntology active, boolean includeImports,
            Set<String> enabledChecks, int limit, OWLReasoner classifiedReasoner) {
        return run(active, includeImports, enabledChecks, limit, classifiedReasoner,
                EntityVocabulary.PolicyHints.NONE);
    }

    public static List<Map<String, Object>> run(OWLOntology active, boolean includeImports,
            Set<String> enabledChecks, int limit, OWLReasoner classifiedReasoner,
            EntityVocabulary.PolicyHints policyHints) {
        if (active == null || enabledChecks == null || enabledChecks.isEmpty()) {
            return List.of();
        }
        EntityVocabulary.PolicyHints hints = policyHints == null
                ? EntityVocabulary.PolicyHints.NONE : policyHints;
        Set<OWLOntology> scope = includeImports ? active.getImportsClosure() : Set.of(active);
        Set<OWLOntology> closure = active.getImportsClosure();
        OwnedSignature ownedSig = includeImports ? null : OwnedSignature.of(scope, closure);
        Set<String> labelProps = EntityVocabulary.resolveLabelProperties(closure, hints);
        Set<String> defProps = EntityVocabulary.resolveDefinitionProperties(closure, hints);
        int cap = Math.max(1, limit);
        SmellContext ctx = new SmellContext(active, scope, closure, includeImports, ownedSig,
                labelProps, defProps, hints, cap, classifiedReasoner);
        List<Map<String, Object>> findings = new ArrayList<>();
        for (SmellCheck check : REGISTRY) {
            if (enabledChecks.contains(check.id())) {
                Map<String, Object> result = check.run(ctx);
                if (result != null) {
                    findings.add(result);
                }
            }
        }
        return findings;
    }
}
