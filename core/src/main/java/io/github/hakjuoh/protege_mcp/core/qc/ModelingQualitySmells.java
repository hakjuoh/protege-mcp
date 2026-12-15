package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataAllValuesFrom;
import org.semanticweb.owlapi.model.OWLDataExactCardinality;
import org.semanticweb.owlapi.model.OWLDataHasValue;
import org.semanticweb.owlapi.model.OWLDataMaxCardinality;
import org.semanticweb.owlapi.model.OWLDataMinCardinality;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLDataSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectHasSelf;
import org.semanticweb.owlapi.model.OWLObjectHasValue;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectMaxCardinality;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLProperty;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Twenty-eight deterministic opt-in, ontology-agnostic modeling quality smell checks for
 * {@code validate_ontology} and {@code run_project_qc} (ADR 0015 + ADR 0016).
 */
public final class ModelingQualitySmells {

    public static final Set<String> SMELL_IDS = Set.of(
            "redundant_subclass_axiom",
            "inconsistent_annotation_property",
            "inconsistent_language_tags",
            "sibling_pattern_asymmetry",
            "missing_sibling_disjointness",
            "top_property_attachment",
            "near_duplicate_concepts",
            "unformalized_definition_mention",
            "asymmetric_inverse_property",
            "redundant_restriction_or_equivalence",
            "duplicate_definition",
            "multiple_definitions",
            "imported_label_collision",
            "annotation_whitespace",
            "circular_definition",
            "subproperty_domain_range_mismatch",
            "multiple_domain_or_range",
            "symmetric_property_domain_range_mismatch",
            "punning_usage",
            "skos_label_disjointness",
            "universal_without_existential",
            "property_characteristic_conflict",
            "placeholder_definition",
            "dangling_replacement",
            "vacuous_axiom",
            "unused_property",
            "unused_import",
            "missing_ontology_metadata");

    private static final int MAX_INDEXED_CLASSES = 5000;
    private static final Pattern OPAQUE_ID_PATTERN = Pattern.compile(
            "^[A-Za-z]{1,12}[_-]?[0-9a-fA-F]{3,}(?:[_-][0-9a-fA-F]{3,})*$");
    private static final Pattern EQ_DEF_PATTERN = Pattern.compile("=\\s*def\\.?");
    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "with", "that", "this", "from", "into", "onto",
            "upon", "each", "every", "some", "only", "none", "more", "less", "than",
            "such", "when", "where", "which", "whose", "within", "without", "between",
            "about", "over", "under", "used", "using", "have", "has", "been", "being",
            "are", "was", "were", "entity", "thing", "class", "type", "kind");

    private ModelingQualitySmells() {
    }

    public static List<Map<String, Object>> run(OWLOntology active, boolean includeImports,
            Set<String> enabledChecks, int limit) {
        return run(active, includeImports, enabledChecks, limit, null, EntityVocabulary.PolicyHints.NONE);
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
        List<Map<String, Object>> findings = new ArrayList<>();

        if (enabledChecks.contains("redundant_subclass_axiom")) {
            addIfNonEmpty(findings, checkRedundantSubclassAxiom(scope, cap, classifiedReasoner));
        }
        if (enabledChecks.contains("inconsistent_annotation_property")) {
            addIfNonEmpty(findings, checkInconsistentAnnotationProperty(scope, closure, defProps, hints, cap));
        }
        if (enabledChecks.contains("inconsistent_language_tags")) {
            addIfNonEmpty(findings, checkInconsistentLanguageTags(scope, labelProps, defProps, hints, cap));
        }
        if (enabledChecks.contains("sibling_pattern_asymmetry")) {
            addIfNonEmpty(findings, checkSiblingPatternAsymmetry(scope, closure, defProps, cap));
        }
        if (enabledChecks.contains("missing_sibling_disjointness")) {
            addIfNonEmpty(findings, checkMissingSiblingDisjointness(scope, closure, cap));
        }
        if (enabledChecks.contains("top_property_attachment")) {
            addIfNonEmpty(findings, checkTopPropertyAttachment(active, scope, closure, cap));
        }
        if (enabledChecks.contains("near_duplicate_concepts")) {
            addIfNonEmpty(findings, checkNearDuplicateConcepts(
                    scope, closure, includeImports, ownedSig, defProps, cap));
        }
        if (enabledChecks.contains("unformalized_definition_mention")) {
            addIfNonEmpty(findings, checkUnformalizedDefinitionMention(
                    scope, closure, includeImports, ownedSig, defProps, cap));
        }
        if (enabledChecks.contains("asymmetric_inverse_property")) {
            addIfNonEmpty(findings, checkAsymmetricInverseProperty(scope, closure, cap));
        }
        if (enabledChecks.contains("redundant_restriction_or_equivalence")) {
            addIfNonEmpty(findings, checkRedundantRestrictionOrEquivalence(
                    scope, closure, includeImports, ownedSig, cap));
        }
        if (enabledChecks.contains("duplicate_definition")) {
            addIfNonEmpty(findings, checkDuplicateDefinition(scope, defProps, cap));
        }
        if (enabledChecks.contains("multiple_definitions")) {
            addIfNonEmpty(findings, checkMultipleDefinitions(scope, defProps, hints, cap));
        }
        if (enabledChecks.contains("imported_label_collision")) {
            addIfNonEmpty(findings, checkImportedLabelCollision(active, closure, cap));
        }
        if (enabledChecks.contains("annotation_whitespace")) {
            addIfNonEmpty(findings, checkAnnotationWhitespace(scope, labelProps, defProps, cap));
        }
        if (enabledChecks.contains("circular_definition")) {
            addIfNonEmpty(findings, checkCircularDefinition(
                    scope, closure, includeImports, ownedSig, defProps, cap));
        }
        if (enabledChecks.contains("subproperty_domain_range_mismatch")) {
            addIfNonEmpty(findings, checkSubpropertyDomainRangeMismatch(scope, closure, cap));
        }
        if (enabledChecks.contains("multiple_domain_or_range")) {
            addIfNonEmpty(findings, checkMultipleDomainOrRange(scope, cap));
        }
        if (enabledChecks.contains("symmetric_property_domain_range_mismatch")) {
            addIfNonEmpty(findings, checkSymmetricPropertyDomainRangeMismatch(scope, closure, cap));
        }
        if (enabledChecks.contains("punning_usage")) {
            addIfNonEmpty(findings, checkPunningUsage(scope, cap));
        }
        if (enabledChecks.contains("skos_label_disjointness")) {
            addIfNonEmpty(findings, checkSkosLabelDisjointness(scope, closure, cap));
        }
        if (enabledChecks.contains("universal_without_existential")) {
            addIfNonEmpty(findings, checkUniversalWithoutExistential(scope, closure, cap));
        }
        if (enabledChecks.contains("property_characteristic_conflict")) {
            addIfNonEmpty(findings, checkPropertyCharacteristicConflict(scope, closure, cap));
        }
        if (enabledChecks.contains("placeholder_definition")) {
            addIfNonEmpty(findings, checkPlaceholderDefinition(scope, closure, defProps, cap));
        }
        if (enabledChecks.contains("dangling_replacement")) {
            addIfNonEmpty(findings, checkDanglingReplacement(scope, closure, cap));
        }
        if (enabledChecks.contains("vacuous_axiom")) {
            addIfNonEmpty(findings, checkVacuousAxiom(scope, cap));
        }
        if (enabledChecks.contains("unused_property")) {
            addIfNonEmpty(findings, checkUnusedProperty(scope, closure, cap));
        }
        if (enabledChecks.contains("unused_import")) {
            addIfNonEmpty(findings, checkUnusedImport(active, closure, cap));
        }
        if (enabledChecks.contains("missing_ontology_metadata")) {
            addIfNonEmpty(findings, checkMissingOntologyMetadata(active, closure, cap));
        }
        return findings;
    }

    private static void addIfNonEmpty(List<Map<String, Object>> out, Map<String, Object> check) {
        if (check != null) {
            out.add(check);
        }
    }

    private static Map<String, Object> smellCheck(String id, String severity, String summary,
            List<Map<String, Object>> examples) {
        return smellCheck(id, severity, summary, examples, false);
    }

    private static Map<String, Object> smellCheck(String id, String severity, String summary,
            List<Map<String, Object>> examples, boolean truncated) {
        if (examples.isEmpty()) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("severity", severity);
        m.put("count", examples.size());
        m.put("summary", summary);
        if (truncated) {
            m.put("truncated", true);
        }
        m.put("examples", examples);
        return m;
    }

    private static Map<String, Object> smellReviewCheck(String id, String severity, String summary,
            List<Map<String, Object>> examples, boolean truncated) {
        Map<String, Object> m = smellCheck(id, severity, summary, examples, truncated);
        if (m == null) {
            return null;
        }
        m.put("review_required", true);
        return m;
    }

    /** 1. {@code redundant_subclass_axiom} */
    private static Map<String, Object> checkRedundantSubclassAxiom(Set<OWLOntology> scope,
            int cap, OWLReasoner reasoner) {
        Map<OWLClass, Set<OWLClass>> directParents = new LinkedHashMap<>();
        Map<OWLClass, Set<OWLClass>> equivConjunctParents = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (!ax.getSubClass().isAnonymous() && !ax.getSuperClass().isAnonymous()) {
                    OWLClass sub = ax.getSubClass().asOWLClass();
                    OWLClass sup = ax.getSuperClass().asOWLClass();
                    if (!sup.isOWLThing() && !sub.equals(sup)) {
                        directParents.computeIfAbsent(sub, ignored -> new LinkedHashSet<>()).add(sup);
                    }
                }
            }
            for (OWLEquivalentClassesAxiom eq : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                List<OWLClass> named = new ArrayList<>();
                List<OWLClassExpression> exprs = new ArrayList<>();
                for (OWLClassExpression ce : eq.getClassExpressions()) {
                    if (!ce.isAnonymous()) {
                        named.add(ce.asOWLClass());
                    } else {
                        exprs.add(ce);
                    }
                }
                for (OWLClass cls : named) {
                    for (OWLClassExpression ce : exprs) {
                        for (OWLClassExpression conj : ce.asConjunctSet()) {
                            if (!conj.isAnonymous() && !conj.asOWLClass().isOWLThing()) {
                                equivConjunctParents
                                        .computeIfAbsent(cls, ignored -> new LinkedHashSet<>())
                                        .add(conj.asOWLClass());
                            }
                        }
                    }
                }
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        Set<String> seenPairs = new LinkedHashSet<>();
        for (var entry : directParents.entrySet()) {
            OWLClass sub = entry.getKey();
            Set<OWLClass> parents = entry.getValue();
            Set<OWLClass> eqParents = equivConjunctParents.getOrDefault(sub, Set.of());
            for (OWLClass sup : parents) {
                if (examples.size() >= cap) break;
                String pairKey = sub.getIRI() + "|" + sup.getIRI();
                if (eqParents.contains(sup)) {
                    seenPairs.add(pairKey);
                    examples.add(Map.of(
                            "sub_class", sub.getIRI().toString(),
                            "redundant_super_class", sup.getIRI().toString(),
                            "reason", "entailed_by_equivalent_class_conjunct"));
                } else if (parents.size() >= 2 && reachableViaOtherParent(sup, parents, directParents)) {
                    seenPairs.add(pairKey);
                    examples.add(Map.of(
                            "sub_class", sub.getIRI().toString(),
                            "redundant_super_class", sup.getIRI().toString(),
                            "reason", "entailed_by_asserted_ancestor_chain"));
                }
            }
        }
        if (reasoner != null && examples.size() < cap) {
            try {
                if (reasoner.isConsistent()) {
                    for (var entry : directParents.entrySet()) {
                        OWLClass sub = entry.getKey();
                        Set<OWLClass> parents = entry.getValue();
                        if (parents.size() < 2) continue;
                        Set<OWLClass> directInf = reasoner.getSuperClasses(sub, true).getFlattened();
                        for (OWLClass sup : parents) {
                            if (examples.size() >= cap) break;
                            String pairKey = sub.getIRI() + "|" + sup.getIRI();
                            if (!seenPairs.contains(pairKey) && !directInf.contains(sup)
                                    && reasoner.getSuperClasses(sub, false).containsEntity(sup)) {
                                seenPairs.add(pairKey);
                                examples.add(Map.of(
                                        "sub_class", sub.getIRI().toString(),
                                        "redundant_super_class", sup.getIRI().toString(),
                                        "reason", "entailed_indirect_superclass_by_reasoner"));
                            }
                        }
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
        return smellCheck("redundant_subclass_axiom", "info",
                "Asserted SubClassOf axiom is already implied by EquivalentClasses, an ancestor chain, or reasoner entailment.",
                examples);
    }

    private static boolean reachableViaOtherParent(OWLClass target,
            Set<OWLClass> direct, Map<OWLClass, Set<OWLClass>> graph) {
        Set<OWLClass> visited = new LinkedHashSet<>();
        Deque<OWLClass> queue = new ArrayDeque<>();
        for (OWLClass p : direct) {
            if (!p.equals(target) && visited.add(p)) {
                queue.add(p);
            }
        }
        while (!queue.isEmpty()) {
            OWLClass cur = queue.poll();
            for (OWLClass next : graph.getOrDefault(cur, Set.of())) {
                if (next.equals(target)) {
                    return true;
                }
                if (visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return false;
    }

    /** 2. {@code inconsistent_annotation_property} (policy-aware). */
    private static Map<String, Object> checkInconsistentAnnotationProperty(
            Set<OWLOntology> scope, Set<OWLOntology> closure, Set<String> defProps,
            EntityVocabulary.PolicyHints hints, int cap) {
        Set<IRI> tboxIris = new LinkedHashSet<>();
        Set<IRI> individualIris = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            ont.getClassesInSignature().forEach(e -> tboxIris.add(e.getIRI()));
            ont.getObjectPropertiesInSignature().forEach(e -> tboxIris.add(e.getIRI()));
            ont.getDataPropertiesInSignature().forEach(e -> tboxIris.add(e.getIRI()));
            ont.getAnnotationPropertiesInSignature().forEach(e -> tboxIris.add(e.getIRI()));
            ont.getIndividualsInSignature().forEach(e -> individualIris.add(e.getIRI()));
        }
        Map<String, Integer> propCounts = new LinkedHashMap<>();
        Map<String, Set<String>> propByEntity = new LinkedHashMap<>();
        Set<String> allDefCandidates = new LinkedHashSet<>(defProps);
        allDefCandidates.addAll(EntityVocabulary.DEDICATED_DEFINITION_PROPERTIES);
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                if (individualIris.contains(subjIri) && !tboxIris.contains(subjIri)) continue;
                String propIri = ax.getProperty().getIRI().toString();
                if (!allDefCandidates.contains(propIri)) continue;
                String subj = subjIri.toString();
                propByEntity.computeIfAbsent(subj, ignored -> new LinkedHashSet<>()).add(propIri);
                propCounts.merge(propIri, 1, Integer::sum);
            }
        }
        if (propCounts.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        if (!hints.definitionProperties().isEmpty()) {
            for (var entry : propByEntity.entrySet()) {
                if (examples.size() >= cap) break;
                Set<String> used = entry.getValue();
                boolean hasPolicyDef = used.stream().anyMatch(hints.definitionProperties()::contains);
                if (!hasPolicyDef) {
                    examples.add(Map.of(
                            "entity", entry.getKey(),
                            "used_properties", List.copyOf(used),
                            "expected_properties", List.copyOf(hints.definitionProperties())));
                }
            }
            return smellCheck("inconsistent_annotation_property", "warn",
                    "Entities use a definition property outside the project policy's configured definition properties.",
                    examples);
        }
        if (propCounts.size() < 2) {
            return null;
        }
        String dominant = propCounts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
        if (dominant == null) {
            return null;
        }
        for (var entry : propByEntity.entrySet()) {
            if (examples.size() >= cap) break;
            Set<String> used = entry.getValue();
            if (!used.contains(dominant)) {
                examples.add(Map.of(
                        "entity", entry.getKey(),
                        "used_properties", List.copyOf(used),
                        "dominant_property", dominant));
            }
        }
        return smellCheck("inconsistent_annotation_property", "warn",
                "Entities use an alternate definition property instead of the dominant ontology definition property.",
                examples);
    }

    /**
     * 3. {@code inconsistent_language_tags}: distinguishes genuine inconsistency (mixing tagged
     * and untagged literals on the same property, or missing the dominant/policy-required language)
     * from valid multilingualism/localization (e.g., {@code @en} + {@code @en-gb}/{@code @fr}).
     */
    private static Map<String, Object> checkInconsistentLanguageTags(Set<OWLOntology> scope,
            Set<String> labelProps, Set<String> defProps,
            EntityVocabulary.PolicyHints hints, int cap) {
        Map<String, Integer> langFreq = new LinkedHashMap<>();
        Map<String, Map<String, Set<String>>> entityPropLangs = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                OWLAnnotationProperty prop = ax.getProperty();
                String propIri = prop.getIRI().toString();
                if (!EntityVocabulary.isLabelProperty(prop, labelProps)
                        && !EntityVocabulary.isDefinitionProperty(prop, defProps)) {
                    continue;
                }
                if (!(ax.getValue() instanceof OWLLiteral lit)) continue;
                String lang = lit.hasLang() ? lit.getLang().toLowerCase(Locale.ROOT) : "";
                langFreq.merge(lang, 1, Integer::sum);
                entityPropLangs
                        .computeIfAbsent(subjIri.toString(), ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(propIri, ignored -> new LinkedHashSet<>())
                        .add(lang);
            }
        }
        if (langFreq.isEmpty()) {
            return null;
        }
        List<String> required = hints.requiredLanguages().stream()
                .map(l -> l.toLowerCase(Locale.ROOT)).toList();
        boolean hasTagged = langFreq.keySet().stream().anyMatch(l -> !l.isEmpty());
        boolean hasUntagged = langFreq.containsKey("");
        if (required.isEmpty() && (!hasTagged || !hasUntagged)) {
            return null;
        }
        String targetLang = !required.isEmpty() ? required.get(0)
                : langFreq.entrySet().stream()
                        .filter(e -> !e.getKey().isEmpty())
                        .max(Map.Entry.comparingByValue())
                        .map(Map.Entry::getKey)
                        .orElse("");
        if (targetLang.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var eEntry : entityPropLangs.entrySet()) {
            for (var pEntry : eEntry.getValue().entrySet()) {
                if (examples.size() >= cap) break;
                Set<String> langs = pEntry.getValue();
                boolean mixesTaggedAndUntagged = langs.contains("") && langs.size() > 1;
                boolean onlyUntagged = langs.size() == 1 && langs.contains("");
                boolean missingRequired = !required.isEmpty()
                        && required.stream().noneMatch(r -> langs.stream()
                                .anyMatch(l -> l.equals(r) || l.startsWith(r + "-")));
                if (mixesTaggedAndUntagged || onlyUntagged || missingRequired) {
                    examples.add(Map.of(
                            "entity", eEntry.getKey(),
                            "property", pEntry.getKey(),
                            "language_tags", List.copyOf(langs),
                            "expected_tag", targetLang));
                }
            }
            if (examples.size() >= cap) break;
        }
        return smellCheck("inconsistent_language_tags", "info",
                "Missing required/dominant BCP-47 language tag or mixing tagged and untagged literals on the same property.",
                examples);
    }

    /** 4. {@code sibling_pattern_asymmetry} (SubClassOf + EquivalentClasses; some/only/cardinality/data). */
    private static Map<String, Object> checkSiblingPatternAsymmetry(Set<OWLOntology> scope,
            Set<OWLOntology> closure, Set<String> defProps, int cap) {
        Map<OWLClass, Set<OWLClass>> childrenByParent = new LinkedHashMap<>();
        Map<OWLClass, Set<String>> restrictionsByClass = new LinkedHashMap<>();
        Map<String, String> propLabels = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (ax.getSubClass().isAnonymous()) continue;
                collectClassPatternProps(ax.getSubClass().asOWLClass(), ax.getSuperClass(),
                        childrenByParent, restrictionsByClass, propLabels, closure);
            }
            for (OWLEquivalentClassesAxiom eq : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                List<OWLClassExpression> list = eq.getClassExpressionsAsList();
                for (OWLClassExpression lhs : list) {
                    if (lhs.isAnonymous()) continue;
                    for (OWLClassExpression rhs : list) {
                        if (!rhs.equals(lhs)) {
                            collectClassPatternProps(lhs.asOWLClass(), rhs,
                                    childrenByParent, restrictionsByClass, propLabels, closure);
                        }
                    }
                }
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var entry : childrenByParent.entrySet()) {
            Set<OWLClass> siblings = entry.getValue();
            if (siblings.size() < 3) continue;
            Map<String, Integer> propFreq = new LinkedHashMap<>();
            for (OWLClass sib : siblings) {
                for (String p : restrictionsByClass.getOrDefault(sib, Set.of())) {
                    propFreq.merge(p, 1, Integer::sum);
                }
            }
            for (var pf : propFreq.entrySet()) {
                int present = pf.getValue();
                int total = siblings.size();
                if (present * 5 >= total * 3 && present < total) {
                    double ratio = Math.round(((double) present / total) * 10_000.0) / 10_000.0;
                    for (OWLClass sib : siblings) {
                        if (!restrictionsByClass.getOrDefault(sib, Set.of()).contains(pf.getKey())
                                && examples.size() < cap) {
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("parent", entry.getKey().getIRI().toString());
                            row.put("parent_label", HeadlessEntitySupport.display(entry.getKey(), closure));
                            row.put("outlier_class", sib.getIRI().toString());
                            row.put("outlier_label", HeadlessEntitySupport.display(sib, closure));
                            row.put("missing_property", pf.getKey());
                            row.put("missing_property_label", propLabels.getOrDefault(pf.getKey(), pf.getKey()));
                            row.put("present_count", present);
                            row.put("sibling_count", total);
                            row.put("coverage_ratio", ratio);
                            row.put("outlier_definition", compactDefOrEmpty(sib, closure, defProps));
                            row.put("outlier_axioms", sampleFormalAxioms(sib, scope, closure, 6));
                            examples.add(row);
                        }
                    }
                }
            }
        }
        return smellReviewCheck("sibling_pattern_asymmetry", "info",
                "Sibling class is missing a restriction pattern shared by >=60% of siblings.",
                examples, false);
    }

    private static void collectClassPatternProps(OWLClass sub, OWLClassExpression expr,
            Map<OWLClass, Set<OWLClass>> childrenByParent,
            Map<OWLClass, Set<String>> restrictionsByClass,
            Map<String, String> propLabels, Set<OWLOntology> closure) {
        for (OWLClassExpression c : expr.asConjunctSet()) {
            if (!c.isAnonymous() && !c.asOWLClass().isOWLThing()) {
                childrenByParent.computeIfAbsent(c.asOWLClass(), ignored -> new LinkedHashSet<>()).add(sub);
            } else {
                String p = restrictionPropertyIri(c);
                if (p != null) {
                    restrictionsByClass.computeIfAbsent(sub, ignored -> new LinkedHashSet<>()).add(p);
                    if (!propLabels.containsKey(p)) {
                        for (OWLProperty prop : c.getObjectPropertiesInSignature()) {
                            if (prop.getIRI().toString().equals(p)) {
                                propLabels.put(p, HeadlessEntitySupport.display(prop, closure));
                            }
                        }
                        for (OWLProperty prop : c.getDataPropertiesInSignature()) {
                            if (prop.getIRI().toString().equals(p)) {
                                propLabels.put(p, HeadlessEntitySupport.display(prop, closure));
                            }
                        }
                    }
                }
            }
        }
    }

    private static String restrictionPropertyIri(OWLClassExpression expr) {
        if (expr instanceof OWLObjectSomeValuesFrom r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLObjectAllValuesFrom r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLObjectMinCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLObjectMaxCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLObjectExactCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLObjectProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataSomeValuesFrom r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataAllValuesFrom r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataMinCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataMaxCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        if (expr instanceof OWLDataExactCardinality r && !r.getProperty().isAnonymous()) {
            return r.getProperty().asOWLDataProperty().getIRI().toString();
        }
        return null;
    }

    /** 5. {@code missing_sibling_disjointness} (recognizes {@code OWLDisjointUnionAxiom}). */
    private static Map<String, Object> checkMissingSiblingDisjointness(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        Map<OWLClass, Set<OWLClass>> children = new LinkedHashMap<>();
        boolean ontologyUsesDisjointness = false;
        for (OWLOntology ont : scope) {
            if (!ont.getAxioms(AxiomType.DISJOINT_CLASSES).isEmpty()
                    || !ont.getAxioms(AxiomType.DISJOINT_UNION).isEmpty()) {
                ontologyUsesDisjointness = true;
            }
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (!ax.getSubClass().isAnonymous() && !ax.getSuperClass().isAnonymous()) {
                    OWLClass sup = ax.getSuperClass().asOWLClass();
                    if (!sup.isOWLThing()) {
                        children.computeIfAbsent(sup, ignored -> new LinkedHashSet<>())
                                .add(ax.getSubClass().asOWLClass());
                    }
                }
            }
            for (OWLDisjointUnionAxiom du : ont.getAxioms(AxiomType.DISJOINT_UNION)) {
                OWLClass parent = du.getOWLClass();
                for (OWLClassExpression ce : du.getClassExpressions()) {
                    if (!ce.isAnonymous()) {
                        children.computeIfAbsent(parent, ignored -> new LinkedHashSet<>())
                                .add(ce.asOWLClass());
                    }
                }
            }
        }
        if (!ontologyUsesDisjointness) {
            return null;
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var entry : children.entrySet()) {
            List<OWLClass> subs = List.copyOf(entry.getValue());
            if (subs.size() < 2 || examples.size() >= cap) continue;
            int disjointCount = 0;
            List<OWLClass> nonDisjointSubs = new ArrayList<>();
            for (OWLClass s : subs) {
                if (!Collections.disjoint(disjointNamed(s, scope), subs)) {
                    disjointCount++;
                } else {
                    nonDisjointSubs.add(s);
                }
            }
            if (disjointCount == 0) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("parent", entry.getKey().getIRI().toString());
                row.put("parent_label", HeadlessEntitySupport.display(entry.getKey(), closure));
                row.put("status", "unpartitioned_siblings");
                row.put("subclasses", subs.stream().map(c -> c.getIRI().toString()).toList());
                row.put("subclass_labels", subs.stream()
                        .map(c -> HeadlessEntitySupport.display(c, closure)).toList());
                examples.add(row);
            } else if (!nonDisjointSubs.isEmpty()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("parent", entry.getKey().getIRI().toString());
                row.put("parent_label", HeadlessEntitySupport.display(entry.getKey(), closure));
                row.put("status", "partially_disjoint_siblings");
                row.put("missing_disjoint_subclasses",
                        nonDisjointSubs.stream().map(c -> c.getIRI().toString()).toList());
                row.put("missing_disjoint_labels", nonDisjointSubs.stream()
                        .map(c -> HeadlessEntitySupport.display(c, closure)).toList());
                examples.add(row);
            }
        }
        return smellReviewCheck("missing_sibling_disjointness", "info",
                "Sibling partition is partially disjoint or lacks disjointness axioms.",
                examples, false);
    }

    private static Set<OWLClass> disjointNamed(OWLClass cls, Set<OWLOntology> scope) {
        Set<OWLClass> out = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLDisjointClassesAxiom dj : ont.getDisjointClassesAxioms(cls)) {
                for (OWLClassExpression ce : dj.getClassExpressions()) {
                    if (!ce.isAnonymous() && !ce.asOWLClass().equals(cls)) {
                        out.add(ce.asOWLClass());
                    }
                }
            }
            for (OWLDisjointUnionAxiom du : ont.getAxioms(AxiomType.DISJOINT_UNION)) {
                Set<OWLClass> members = new LinkedHashSet<>();
                for (OWLClassExpression ce : du.getClassExpressions()) {
                    if (!ce.isAnonymous()) members.add(ce.asOWLClass());
                }
                if (members.contains(cls)) {
                    for (OWLClass m : members) {
                        if (!m.equals(cls)) out.add(m);
                    }
                }
            }
        }
        return out;
    }

    /**
     * 6. {@code top_property_attachment}: always flags explicit {@code subPropertyOf owl:top*Property}
     * when non-top super-properties are used; flags unparented owned properties only when >=60% of
     * owned properties attach beneath imported super-properties.
     */
    private static Map<String, Object> checkTopPropertyAttachment(OWLOntology active,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int cap) {
        Set<OWLObjectProperty> ops = new LinkedHashSet<>();
        Set<OWLDataProperty> dps = new LinkedHashSet<>();
        Set<OWLOntology> importedOnts = new LinkedHashSet<>(closure);
        importedOnts.remove(active);
        boolean hasNonTopObjSuper = false;
        boolean hasNonTopDataSuper = false;
        for (OWLOntology ont : scope) {
            ops.addAll(ont.getObjectPropertiesInSignature());
            dps.addAll(ont.getDataPropertiesInSignature());
        }
        for (OWLOntology ont : closure) {
            for (OWLSubObjectPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_OBJECT_PROPERTY)) {
                if (!ax.getSuperProperty().isAnonymous()
                        && !ax.getSuperProperty().asOWLObjectProperty().isOWLTopObjectProperty()) {
                    hasNonTopObjSuper = true;
                }
            }
            for (OWLSubDataPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_DATA_PROPERTY)) {
                if (!ax.getSuperProperty().isOWLTopDataProperty()) {
                    hasNonTopDataSuper = true;
                }
            }
        }
        int ownedObjTotal = 0;
        int ownedObjUnderImported = 0;
        for (OWLObjectProperty op : ops) {
            if (op.isBuiltIn()) continue;
            ownedObjTotal++;
            for (OWLOntology ont : scope) {
                for (OWLSubObjectPropertyOfAxiom ax : ont.getObjectSubPropertyAxiomsForSubProperty(op)) {
                    if (!ax.getSuperProperty().isAnonymous()) {
                        OWLObjectProperty sup = ax.getSuperProperty().asOWLObjectProperty();
                        if (!sup.isOWLTopObjectProperty() && declaredIn(sup, importedOnts)) {
                            ownedObjUnderImported++;
                            break;
                        }
                    }
                }
            }
        }
        boolean flagUnparentedObj = ownedObjTotal >= 2 && ownedObjUnderImported * 5 >= ownedObjTotal * 3;
        List<Map<String, Object>> examples = new ArrayList<>();
        if (hasNonTopObjSuper || flagUnparentedObj) {
            for (OWLObjectProperty op : ops) {
                if (op.isBuiltIn() || examples.size() >= cap) continue;
                boolean explicitTop = false;
                boolean hasNonTop = false;
                for (OWLOntology ont : closure) {
                    for (OWLSubObjectPropertyOfAxiom ax : ont.getObjectSubPropertyAxiomsForSubProperty(op)) {
                        if (!ax.getSuperProperty().isAnonymous()) {
                            if (ax.getSuperProperty().asOWLObjectProperty().isOWLTopObjectProperty()) {
                                explicitTop = true;
                            } else {
                                hasNonTop = true;
                            }
                        }
                    }
                }
                if (!hasNonTop && explicitTop) {
                    examples.add(Map.of("property", op.getIRI().toString(),
                            "kind", "object_property", "attached_to", "owl:topObjectProperty"));
                } else if (!hasNonTop && flagUnparentedObj && !declaredIn(op, importedOnts)) {
                    examples.add(Map.of("property", op.getIRI().toString(),
                            "kind", "object_property", "attached_to", "unparented_root"));
                }
            }
        }
        if (hasNonTopDataSuper) {
            collectTopPropertyAttachments(dps, "data_property", "owl:topDataProperty", cap, examples,
                    dp -> closure.stream()
                            .flatMap(ont -> ont.getDataSubPropertyAxiomsForSubProperty(dp).stream())
                            .map(ax -> ax.getSuperProperty().isOWLTopDataProperty()));
        }
        return smellCheck("top_property_attachment", "warn",
                "Owned property attaches directly to owl:top*Property or lacks an upper-ontology super-property where sibling properties use imported super-properties.",
                examples);
    }

    private static boolean declaredIn(OWLEntity entity, Set<OWLOntology> onts) {
        for (OWLOntology o : onts) {
            if (o.containsEntityInSignature(entity)) {
                return true;
            }
        }
        return false;
    }

    private static <P extends OWLProperty> void collectTopPropertyAttachments(
            Set<P> props, String kind, String topName, int cap, List<Map<String, Object>> examples,
            java.util.function.Function<P, java.util.stream.Stream<Boolean>> superIsTopStream) {
        for (P prop : props) {
            if (prop.isBuiltIn() || examples.size() >= cap) {
                continue;
            }
            boolean[] flags = { false, false };
            superIsTopStream.apply(prop).forEach(isTop -> {
                if (isTop) flags[0] = true;
                else flags[1] = true;
            });
            if (!flags[1] && flags[0]) {
                examples.add(Map.of("property", prop.getIRI().toString(),
                        "kind", kind, "attached_to", topName));
            }
        }
    }

    /** 7. {@code near_duplicate_concepts} (bounded token/prefix blocking + synonyms + truncated flag). */
    private static Map<String, Object> checkNearDuplicateConcepts(Set<OWLOntology> scope,
            Set<OWLOntology> closure, boolean includeImports, OwnedSignature ownedSig,
            Set<String> defProps, int cap) {
        record LabeledCls(OWLClass cls, String label, String norm, Set<String> tokens) {}
        List<LabeledCls> items = new ArrayList<>();
        Set<IRI> seen = new LinkedHashSet<>();
        boolean truncated = false;
        for (OWLOntology ont : scope) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || !seen.add(cls.getIRI())) continue;
                if (items.size() >= MAX_INDEXED_CLASSES) {
                    truncated = true;
                    break;
                }
                List<String> candidateLabels = new ArrayList<>();
                String pref = HeadlessEntitySupport.preferredLabel(cls, closure);
                if (pref != null && !pref.isBlank()) {
                    candidateLabels.add(pref);
                } else {
                    String shortForm = cls.getIRI().getShortForm();
                    if (shortForm != null && !OPAQUE_ID_PATTERN.matcher(shortForm).matches()) {
                        candidateLabels.add(shortForm);
                    }
                }
                for (OWLOntology o : closure) {
                    for (OWLAnnotationAssertionAxiom ax : o.getAnnotationAssertionAxioms(cls.getIRI())) {
                        if (EntityVocabulary.STANDARD_SYNONYM_PROPERTIES.contains(
                                ax.getProperty().getIRI().toString())
                                && ax.getValue() instanceof OWLLiteral lit
                                && !lit.getLiteral().isBlank()) {
                            candidateLabels.add(lit.getLiteral());
                        }
                    }
                }
                for (String lbl : candidateLabels) {
                    String lower = lbl.toLowerCase(Locale.ROOT).trim();
                    String norm = lower.replaceAll("[^a-z0-9]", "");
                    Set<String> tokens = new LinkedHashSet<>();
                    for (String t : lower.split("[^a-z0-9]+")) {
                        if (!t.isEmpty()) tokens.add(t);
                    }
                    if (!norm.isEmpty()) {
                        items.add(new LabeledCls(cls, lbl, norm, tokens));
                    }
                }
            }
            if (truncated) break;
        }
        Set<String> disjointPairs = collectDisjointPairKeys(closure);
        Set<String> restrictionLinkedPairs = collectRestrictionLinkedPairKeys(closure);
        Map<IRI, Set<IRI>> ancestorCache = new LinkedHashMap<>();
        Map<String, List<Integer>> buckets = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            LabeledCls it = items.get(i);
            String prefix = it.norm().substring(0, Math.min(3, it.norm().length()));
            buckets.computeIfAbsent("p:" + prefix, ignored -> new ArrayList<>()).add(i);
            for (String tok : it.tokens()) {
                if (tok.length() >= 3) {
                    buckets.computeIfAbsent("t:" + tok, ignored -> new ArrayList<>()).add(i);
                }
            }
        }
        Set<String> seenPairs = new LinkedHashSet<>();
        List<Map<String, Object>> examples = new ArrayList<>();
        for (List<Integer> bucket : buckets.values()) {
            if (bucket.size() < 2 || bucket.size() > 200) continue;
            for (int bi = 0; bi < bucket.size() && examples.size() < cap; bi++) {
                LabeledCls a = items.get(bucket.get(bi));
                for (int bj = bi + 1; bj < bucket.size() && examples.size() < cap; bj++) {
                    LabeledCls b = items.get(bucket.get(bj));
                    String iriA = a.cls().getIRI().toString();
                    String iriB = b.cls().getIRI().toString();
                    if (iriA.equals(iriB)) continue;
                    if (!isOwnedClass(a.cls(), includeImports, ownedSig)
                            && !isOwnedClass(b.cls(), includeImports, ownedSig)) {
                        continue;
                    }
                    String pairKey = canonicalPairKey(iriA, iriB);
                    if (!seenPairs.add(pairKey)) continue;
                    boolean exactNorm = a.norm().equals(b.norm());
                    int dist = (!exactNorm && Math.abs(a.norm().length() - b.norm().length()) <= 2
                            && a.norm().length() >= 6)
                            ? levenshtein(a.norm(), b.norm(), 2) : 99;
                    double jaccard = jaccard(a.tokens(), b.tokens());
                    boolean isDisjoint = disjointPairs.contains(pairKey);
                    if (!exactNorm && isDisjoint) {
                        continue;
                    }
                    Set<IRI> ancA = ancestorCache.computeIfAbsent(
                            a.cls().getIRI(), k -> namedAncestors(a.cls(), closure));
                    Set<IRI> ancB = ancestorCache.computeIfAbsent(
                            b.cls().getIRI(), k -> namedAncestors(b.cls(), closure));
                    boolean isAncestorDescendant = ancA.contains(b.cls().getIRI())
                            || ancB.contains(a.cls().getIRI());
                    boolean isRestrictionLinked = restrictionLinkedPairs.contains(pairKey);
                    if (!exactNorm && dist > 2 && (isAncestorDescendant || isRestrictionLinked)) {
                        continue;
                    }
                    if (exactNorm || dist <= 2 || (jaccard >= 0.75 && a.tokens().size() >= 2)) {
                        List<String> parentsA = directNamedParentLabels(a.cls(), closure);
                        List<String> parentsB = directNamedParentLabels(b.cls(), closure);
                        List<String> rels = new ArrayList<>();
                        if (isDisjoint) rels.add("disjoint");
                        if (isAncestorDescendant) rels.add("ancestor_descendant");
                        if (isRestrictionLinked) rels.add("restriction_linked");
                        if (!Collections.disjoint(parentsA, parentsB)) rels.add("shared_parent");
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("classes", List.of(iriA, iriB));
                        row.put("labels", List.of(a.label(), b.label()));
                        row.put("reason", exactNorm ? "normalized_label_collision"
                                : (dist <= 2 ? "edit_distance_" + dist : "high_token_overlap"));
                        row.put("definitions", List.of(
                                compactDefOrEmpty(a.cls(), closure, defProps),
                                compactDefOrEmpty(b.cls(), closure, defProps)));
                        row.put("parents", List.of(parentsA, parentsB));
                        row.put("structural_relations", rels);
                        examples.add(row);
                    }
                }
            }
            if (examples.size() >= cap) break;
        }
        return smellReviewCheck("near_duplicate_concepts", "warn",
                "Distinct classes have identical normalized labels/synonyms, near-typo edit distance, or high token overlap.",
                examples, truncated);
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        int inter = 0;
        for (String t : a) {
            if (b.contains(t)) inter++;
        }
        int union = a.size() + b.size() - inter;
        return union == 0 ? 0.0 : (double) inter / union;
    }

    private static int levenshtein(String s, String t, int maxDist) {
        int n = s.length();
        int m = t.length();
        if (Math.abs(n - m) > maxDist) return maxDist + 1;
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            curr[0] = i;
            int rowMin = curr[0];
            for (int j = 1; j <= m; j++) {
                int cost = s.charAt(i - 1) == t.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                rowMin = Math.min(rowMin, curr[j]);
            }
            if (rowMin > maxDist) return maxDist + 1;
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[m];
    }

    /**
     * 8. {@code unformalized_definition_mention}: detects both {@code unformalized} (0 restrictions)
     * and {@code partially_formalized} (>=1 restriction, yet definition mentions additional vocabulary
     * absent from all logical axiom signatures), using a bounded inverted token index.
     */
    private static Map<String, Object> checkUnformalizedDefinitionMention(Set<OWLOntology> scope,
            Set<OWLOntology> closure, boolean includeImports, OwnedSignature ownedSig,
            Set<String> defProps, int cap) {
        record VocabTerm(IRI iri, String labelLower, Set<String> tokens) {}
        List<VocabTerm> vocab = new ArrayList<>();
        Map<String, List<Integer>> tokenIndex = new LinkedHashMap<>();
        Set<IRI> seenVocab = new LinkedHashSet<>();
        boolean truncated = false;
        for (OWLOntology ont : closure) {
            for (OWLClass c : ont.getClassesInSignature()) {
                if (c.isBuiltIn() || !seenVocab.add(c.getIRI())) continue;
                if (vocab.size() >= MAX_INDEXED_CLASSES) {
                    truncated = true;
                    break;
                }
                String lbl = HeadlessEntitySupport.preferredLabel(c, closure);
                if (lbl != null && lbl.trim().length() >= 4) {
                    String lower = lbl.trim().toLowerCase(Locale.ROOT);
                    if (!STOP_WORDS.contains(lower)) {
                        Set<String> toks = significantTokens(lower);
                        if (!toks.isEmpty()) {
                            int idx = vocab.size();
                            vocab.add(new VocabTerm(c.getIRI(), lower, toks));
                            for (String t : toks) {
                                tokenIndex.computeIfAbsent(t, ignored -> new ArrayList<>()).add(idx);
                            }
                        }
                    }
                }
            }
            if (truncated) break;
        }

        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || examples.size() >= cap) continue;
                if (!isOwnedClass(cls, includeImports, ownedSig)) continue;
                String def = firstDefinitionText(cls, closure, defProps);
                if (def == null) continue;
                String lower = def.toLowerCase(Locale.ROOT);
                boolean hasRestriction = false;
                Set<IRI> logicalSig = new LinkedHashSet<>();
                for (OWLOntology o : scope) {
                    for (var ax : o.getAxioms(cls)) {
                        if (ax.isLogicalAxiom()) {
                            ax.getSignature().forEach(e -> logicalSig.add(e.getIRI()));
                            if (ax instanceof OWLSubClassOfAxiom sc && sc.getSuperClass().isAnonymous()) {
                                hasRestriction = true;
                            } else if (ax instanceof OWLEquivalentClassesAxiom) {
                                hasRestriction = true;
                            }
                        }
                    }
                }
                Set<IRI> ancestors = namedAncestors(cls, closure);
                String ownLabel = HeadlessEntitySupport.preferredLabel(cls, closure);
                String ownLower = ownLabel == null ? "" : ownLabel.trim().toLowerCase(Locale.ROOT);
                Set<Integer> candidates = new LinkedHashSet<>();
                for (String t : significantTokens(lower)) {
                    List<Integer> list = tokenIndex.get(t);
                    if (list != null && list.size() <= 150) {
                        candidates.addAll(list);
                    }
                }
                List<String> mentioned = new ArrayList<>();
                List<Map<String, String>> mentionedEntities = new ArrayList<>();
                for (int idx : candidates) {
                    VocabTerm vt = vocab.get(idx);
                    if (vt.iri().equals(cls.getIRI()) || ancestors.contains(vt.iri())
                            || vt.labelLower().equals(ownLower)) {
                        continue;
                    }
                    if (hasRestriction && logicalSig.contains(vt.iri())) {
                        continue;
                    }
                    if (containsWholePhrase(lower, vt.labelLower())) {
                        mentioned.add(vt.labelLower());
                        mentionedEntities.add(Map.of(
                                "iri", vt.iri().toString(),
                                "label", vt.labelLower()));
                        if (mentioned.size() >= 5) break;
                    }
                }
                if (!mentioned.isEmpty()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("class", cls.getIRI().toString());
                    row.put("label", HeadlessEntitySupport.display(cls, closure));
                    row.put("status", hasRestriction ? "partially_formalized" : "unformalized");
                    row.put("definition", def);
                    row.put("parents", directNamedParentLabels(cls, closure));
                    row.put("existing_logical_axioms", sampleFormalAxioms(cls, scope, closure, 8));
                    row.put("mentioned_labels", mentioned);
                    row.put("mentioned_entities", mentionedEntities);
                    examples.add(row);
                }
            }
        }
        return smellReviewCheck("unformalized_definition_mention", "warn",
                "Natural-language definition mentions ontology terms missing from formal restrictions.",
                examples, truncated);
    }

    /** 9. {@code asymmetric_inverse_property}: explicit {@code owl:inverseOf} pairs with unequal domain/range. */
    private static Map<String, Object> checkAsymmetricInverseProperty(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        List<Map<String, Object>> examples = new ArrayList<>();
        Set<String> seenPairs = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLInverseObjectPropertiesAxiom ax : ont.getAxioms(AxiomType.INVERSE_OBJECT_PROPERTIES)) {
                if (examples.size() >= cap) break;
                if (ax.getFirstProperty().isAnonymous() || ax.getSecondProperty().isAnonymous()) continue;
                OWLObjectProperty p = ax.getFirstProperty().asOWLObjectProperty();
                OWLObjectProperty q = ax.getSecondProperty().asOWLObjectProperty();
                String key = p.getIRI().toString().compareTo(q.getIRI().toString()) <= 0
                        ? p.getIRI() + "|" + q.getIRI() : q.getIRI() + "|" + p.getIRI();
                if (!seenPairs.add(key)) continue;
                Set<OWLClassExpression> domP = new LinkedHashSet<>(EntitySearcher.getDomains(p, closure));
                Set<OWLClassExpression> rngP = new LinkedHashSet<>(EntitySearcher.getRanges(p, closure));
                Set<OWLClassExpression> domQ = new LinkedHashSet<>(EntitySearcher.getDomains(q, closure));
                Set<OWLClassExpression> rngQ = new LinkedHashSet<>(EntitySearcher.getRanges(q, closure));
                if (domP.isEmpty() && rngP.isEmpty() && domQ.isEmpty() && rngQ.isEmpty()) continue;
                if (!domP.equals(rngQ) || !rngP.equals(domQ)) {
                    examples.add(Map.of(
                            "property", p.getIRI().toString(),
                            "inverse_property", q.getIRI().toString(),
                            "domain_matches_inverse_range", domP.equals(rngQ),
                            "range_matches_inverse_domain", rngP.equals(domQ)));
                }
            }
        }
        return smellCheck("asymmetric_inverse_property", "warn",
                "Explicit owl:inverseOf property pair has asymmetric or one-sided domain/range declarations.",
                examples);
    }

    /** 10. {@code redundant_restriction_or_equivalence}: superclass restriction duplicates & min>=1 vs some. */
    private static Map<String, Object> checkRedundantRestrictionOrEquivalence(
            Set<OWLOntology> scope, Set<OWLOntology> closure,
            boolean includeImports, OwnedSignature ownedSig, int cap) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || examples.size() >= cap) continue;
                if (!isOwnedClass(cls, includeImports, ownedSig)) continue;
                Set<OWLClassExpression> ownRestrictions = new LinkedHashSet<>();
                Set<OWLClass> namedParents = new LinkedHashSet<>();
                for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, scope)) {
                    for (OWLClassExpression c : sup.asConjunctSet()) {
                        if (!c.isAnonymous() && !c.asOWLClass().isOWLThing()) {
                            namedParents.add(c.asOWLClass());
                        } else if (c.isAnonymous()) {
                            ownRestrictions.add(c);
                        }
                    }
                }
                for (OWLClassExpression eq : EntitySearcher.getEquivalentClasses(cls, scope)) {
                    for (OWLClassExpression c : eq.asConjunctSet()) {
                        if (c.isAnonymous()) {
                            ownRestrictions.add(c);
                        }
                    }
                }
                if (ownRestrictions.isEmpty()) continue;

                // Superclass identical restriction check
                Set<OWLClassExpression> parentRestrictions = new LinkedHashSet<>();
                for (OWLClass p : namedParents) {
                    for (OWLClassExpression ps : EntitySearcher.getSuperClasses(p, closure)) {
                        for (OWLClassExpression c : ps.asConjunctSet()) {
                            if (c.isAnonymous()) parentRestrictions.add(c);
                        }
                    }
                }
                for (OWLClassExpression r : ownRestrictions) {
                    if (examples.size() >= cap) break;
                    if (parentRestrictions.contains(r)) {
                        examples.add(Map.of(
                                "class", cls.getIRI().toString(),
                                "reason", "identical_to_superclass_restriction",
                                "restriction", HeadlessEntitySupport.renderObject(r, closure)));
                    }
                }

                // Cardinality-implied someValuesFrom redundancy (min N >= 1 or exact N >= 1; excludes min 0)
                for (OWLClassExpression r : ownRestrictions) {
                    if (examples.size() >= cap) break;
                    if (r instanceof OWLObjectSomeValuesFrom sv) {
                        for (OWLClassExpression other : ownRestrictions) {
                            int card = -1;
                            OWLObjectPropertyExpression prop = null;
                            OWLClassExpression filler = null;
                            if (other instanceof OWLObjectMinCardinality mc && mc.getCardinality() >= 1) {
                                card = mc.getCardinality();
                                prop = mc.getProperty();
                                filler = mc.getFiller();
                            } else if (other instanceof OWLObjectExactCardinality ec && ec.getCardinality() >= 1) {
                                card = ec.getCardinality();
                                prop = ec.getProperty();
                                filler = ec.getFiller();
                            }
                            if (card >= 1 && sv.getProperty().equals(prop) && sv.getFiller().equals(filler)) {
                                examples.add(Map.of(
                                        "class", cls.getIRI().toString(),
                                        "reason", "some_implied_by_cardinality_ge_1",
                                        "restriction", HeadlessEntitySupport.renderObject(r, closure)));
                                break;
                            }
                        }
                    }
                }
            }
        }
        return smellCheck("redundant_restriction_or_equivalence", "info",
                "Class asserts a restriction already present on a superclass or implied by a >=1 cardinality.",
                examples);
    }

    /** 11. {@code duplicate_definition}: distinct owned entities sharing identical normalized definitions. */
    private static Map<String, Object> checkDuplicateDefinition(Set<OWLOntology> scope,
            Set<String> defProps, int cap) {
        Map<String, Set<String>> byDef = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                if (!EntityVocabulary.isDefinitionProperty(ax.getProperty(), defProps)) continue;
                if (!(ax.getValue() instanceof OWLLiteral lit)) continue;
                String norm = lit.getLiteral().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
                if (norm.length() < 8) continue;
                byDef.computeIfAbsent(norm, ignored -> new LinkedHashSet<>()).add(subjIri.toString());
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var e : byDef.entrySet()) {
            if (examples.size() >= cap) break;
            if (e.getValue().size() > 1) {
                examples.add(Map.of(
                        "entities", List.copyOf(e.getValue()),
                        "definition", e.getKey()));
            }
        }
        return smellCheck("duplicate_definition", "warn",
                "Distinct entities share identical normalized textual definitions.",
                examples);
    }

    /** 12. {@code multiple_definitions}: >1 definition in the same language on a dedicated/policy definition property. */
    private static Map<String, Object> checkMultipleDefinitions(Set<OWLOntology> scope,
            Set<String> defProps, EntityVocabulary.PolicyHints hints, int cap) {
        boolean allowComment = hints.definitionProperties().size() == 1
                && hints.definitionProperties().contains(EntityVocabulary.RDFS_COMMENT);
        Map<String, Map<String, Integer>> counts = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                OWLAnnotationProperty prop = ax.getProperty();
                if (!EntityVocabulary.isDefinitionProperty(prop, defProps)) continue;
                if (prop.isComment() && !allowComment) continue;
                if (!(ax.getValue() instanceof OWLLiteral lit)) continue;
                String lang = lit.hasLang() ? lit.getLang().toLowerCase(Locale.ROOT) : "";
                String key = subjIri + "|" + prop.getIRI();
                counts.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).merge(lang, 1, Integer::sum);
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var entry : counts.entrySet()) {
            if (examples.size() >= cap) break;
            for (var langCount : entry.getValue().entrySet()) {
                if (langCount.getValue() > 1) {
                    String[] parts = entry.getKey().split("\\|", 2);
                    examples.add(Map.of(
                            "entity", parts[0],
                            "property", parts[1],
                            "language_tag", langCount.getKey().isEmpty() ? "(none)" : langCount.getKey(),
                            "count", langCount.getValue()));
                    break;
                }
            }
        }
        return smellCheck("multiple_definitions", "warn",
                "Entity carries more than one definition in the same language on a definition property.",
                examples);
    }

    /** 13. {@code imported_label_collision}: owned entity duplicating preferred label of an imported entity. */
    private static Map<String, Object> checkImportedLabelCollision(OWLOntology active,
            Set<OWLOntology> closure, int cap) {
        Set<OWLOntology> imported = new LinkedHashSet<>(closure);
        imported.remove(active);
        if (imported.isEmpty()) return null;
        Map<String, String> importedLabels = new LinkedHashMap<>();
        for (OWLOntology ont : imported) {
            for (OWLEntity e : ont.getSignature()) {
                if (e.isBuiltIn() || active.containsEntityInSignature(e.getIRI())) continue;
                String lbl = HeadlessEntitySupport.preferredLabel(e, closure);
                if (lbl != null && !lbl.isBlank()) {
                    importedLabels.putIfAbsent(
                            lbl.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT),
                            e.getIRI().toString());
                }
            }
        }
        if (importedLabels.isEmpty()) return null;
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLEntity e : active.getSignature()) {
            if (e.isBuiltIn() || examples.size() >= cap) continue;
            if (declaredIn(e, imported)) continue;
            String lbl = HeadlessEntitySupport.preferredLabel(e, closure);
            if (lbl == null || lbl.isBlank()) continue;
            String norm = lbl.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            String impIri = importedLabels.get(norm);
            if (impIri != null && !impIri.equals(e.getIRI().toString())) {
                examples.add(Map.of(
                        "owned_entity", e.getIRI().toString(),
                        "imported_entity", impIri,
                        "label", lbl));
            }
        }
        return smellCheck("imported_label_collision", "warn",
                "Owned entity duplicates the preferred label of an imported upstream entity.",
                examples);
    }

    /** 14. {@code annotation_whitespace}: leading/trailing/double spaces or blank label/definition literals. */
    private static Map<String, Object> checkAnnotationWhitespace(Set<OWLOntology> scope,
            Set<String> labelProps, Set<String> defProps, int cap) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (examples.size() >= cap) break;
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                OWLAnnotationProperty prop = ax.getProperty();
                if (!EntityVocabulary.isLabelProperty(prop, labelProps)
                        && !EntityVocabulary.isDefinitionProperty(prop, defProps)) {
                    continue;
                }
                if (!(ax.getValue() instanceof OWLLiteral lit)) continue;
                String raw = lit.getLiteral();
                if (raw.isBlank() || !raw.equals(raw.trim()) || raw.contains("  ")) {
                    examples.add(Map.of(
                            "entity", subjIri.toString(),
                            "property", prop.getIRI().toString(),
                            "value", raw));
                }
            }
        }
        return smellCheck("annotation_whitespace", "info",
                "Label or definition literal has leading/trailing whitespace, consecutive spaces, or is blank.",
                examples);
    }

    /** 15. {@code circular_definition}: definiens body directly contains entity's own preferred label. */
    private static Map<String, Object> checkCircularDefinition(Set<OWLOntology> scope,
            Set<OWLOntology> closure, boolean includeImports, OwnedSignature ownedSig,
            Set<String> defProps, int cap) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || examples.size() >= cap) continue;
                if (!isOwnedClass(cls, includeImports, ownedSig)) continue;
                String label = HeadlessEntitySupport.preferredLabel(cls, closure);
                if (label == null || label.trim().length() < 3) continue;
                String lblLower = label.trim().toLowerCase(Locale.ROOT);
                boolean hasDedicatedDef = false;
                List<OWLAnnotationAssertionAxiom> candidates = new ArrayList<>();
                for (OWLOntology o : closure) {
                    for (OWLAnnotationAssertionAxiom ax : o.getAnnotationAssertionAxioms(cls.getIRI())) {
                        if (isFormalLogicDefinitionProperty(ax.getProperty(), closure)) {
                            continue;
                        }
                        if (EntityVocabulary.isDefinitionProperty(ax.getProperty(), defProps)
                                && ax.getValue() instanceof OWLLiteral lit
                                && !lit.getLiteral().isBlank()) {
                            candidates.add(ax);
                            if (!ax.getProperty().isComment()) {
                                hasDedicatedDef = true;
                            }
                        }
                    }
                }
                for (OWLAnnotationAssertionAxiom ax : candidates) {
                    if (hasDedicatedDef && ax.getProperty().isComment()) continue;
                    String def = ((OWLLiteral) ax.getValue()).getLiteral().trim();
                    String defLower = def.toLowerCase(Locale.ROOT);
                    String body = definiensBody(defLower, lblLower);
                    if (containsWholePhrase(body, lblLower)) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("entity", cls.getIRI().toString());
                        row.put("label", label);
                        row.put("property", ax.getProperty().getIRI().toString());
                        row.put("definition", def);
                        row.put("parents", directNamedParentLabels(cls, closure));
                        row.put("formal_axioms", sampleFormalAxioms(cls, closure, closure, 5));
                        examples.add(row);
                        break;
                    }
                }
            }
        }
        return smellReviewCheck("circular_definition", "warn",
                "Entity's natural-language definition directly contains its own preferred label.",
                examples, false);
    }

    private static final Pattern PARENTHETICAL_EXAMPLE_START = Pattern.compile(
            "\\((?:examples?\\s*:|e\\.g\\.?[,\\s])");

    private static String stripParentheticalExamples(String text) {
        var m = PARENTHETICAL_EXAMPLE_START.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        int pos = 0;
        do {
            if (m.start() < pos) {
                continue;
            }
            sb.append(text, pos, m.start());
            int depth = 1;
            int i = m.start() + 1;
            while (i < text.length() && depth > 0) {
                char ch = text.charAt(i++);
                if (ch == '(') {
                    depth++;
                } else if (ch == ')') {
                    depth--;
                }
            }
            sb.append(' ');
            pos = i;
        } while (m.find());
        if (pos < text.length()) {
            sb.append(text, pos, text.length());
        }
        return sb.toString();
    }

    private static String definiensBody(String defLower, String lblLower) {
        String cleaned = stripParentheticalExamples(defLower);
        var eqDefMatcher = EQ_DEF_PATTERN.matcher(cleaned);
        if (eqDefMatcher.find()) {
            cleaned = cleaned.substring(eqDefMatcher.end()).trim();
        } else {
            Pattern leadingDefiniendum = Pattern.compile(
                    "^\\s*(?:\\(elucidation\\)\\s*)?(?:[a-z]\\s+is\\s+(?:a|an)\\s+|(?:a|an|the)\\s+)?'?"
                            + Pattern.quote(lblLower)
                            + "'?(?:\\s+[a-z])?(?:\\s+entity)?"
                            + "\\s*(?:is\\s+(?:a|an|the)\\b|is\\b|means\\b:?|refers\\s+to\\b|denotes\\b|holds\\s+between\\b|iff\\b|if\\b|:|\\()");
            var matcher = leadingDefiniendum.matcher(cleaned);
            if (matcher.find()) {
                cleaned = cleaned.substring(matcher.end()).trim();
            }
        }
        Pattern restatement = Pattern.compile(
                "(?:^|\\.\\s+)(?:a|an|the)\\s+"
                        + Pattern.quote(lblLower)
                        + "(?:\\s+[a-z])?(?:\\s+entity)?\\s+(?:is|can\\s+be|may\\s+be|refers\\s+to|denotes)\\b");
        return restatement.matcher(cleaned).replaceAll(" ").trim();
    }

    /** 16. {@code subproperty_domain_range_mismatch}: subProperty has wider domain/range than superProperty. */
    private static Map<String, Object> checkSubpropertyDomainRangeMismatch(
            Set<OWLOntology> scope, Set<OWLOntology> closure, int cap) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLSubObjectPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_OBJECT_PROPERTY)) {
                if (examples.size() >= cap) break;
                if (ax.getSubProperty().isAnonymous() || ax.getSuperProperty().isAnonymous()) continue;
                OWLObjectProperty sub = ax.getSubProperty().asOWLObjectProperty();
                OWLObjectProperty sup = ax.getSuperProperty().asOWLObjectProperty();
                checkCrossedDomainRange(sub.getIRI().toString(), sup.getIRI().toString(),
                        EntitySearcher.getDomains(sub, closure), EntitySearcher.getDomains(sup, closure),
                        "domain", closure, examples, cap);
                checkCrossedDomainRange(sub.getIRI().toString(), sup.getIRI().toString(),
                        EntitySearcher.getRanges(sub, closure), EntitySearcher.getRanges(sup, closure),
                        "range", closure, examples, cap);
            }
        }
        return smellCheck("subproperty_domain_range_mismatch", "warn",
                "Sub-property declares a domain or range that is a proper superclass of its super-property's domain or range.",
                examples);
    }

    private static void checkCrossedDomainRange(String subIri, String supIri,
            Iterable<OWLClassExpression> subExprs, Iterable<OWLClassExpression> supExprs,
            String slot, Set<OWLOntology> closure,
            List<Map<String, Object>> examples, int cap) {
        for (OWLClassExpression subE : subExprs) {
            if (subE.isAnonymous()) continue;
            OWLClass subDom = subE.asOWLClass();
            for (OWLClassExpression supE : supExprs) {
                if (supE.isAnonymous()) continue;
                OWLClass supDom = supE.asOWLClass();
                if (!subDom.equals(supDom) && namedAncestors(supDom, closure).contains(subDom.getIRI())) {
                    if (examples.size() < cap) {
                        examples.add(Map.of(
                                "sub_property", subIri,
                                "super_property", supIri,
                                "slot", slot,
                                "sub_property_class", subDom.getIRI().toString(),
                                "super_property_class", supDom.getIRI().toString()));
                    }
                }
            }
        }
    }

    /** 17. {@code multiple_domain_or_range} (OOPS! P19 intersection pitfall). */
    private static Map<String, Object> checkMultipleDomainOrRange(Set<OWLOntology> scope, int cap) {
        Map<String, Integer> domCounts = new LinkedHashMap<>();
        Map<String, Integer> rngCounts = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLObjectPropertyDomainAxiom ax : ont.getAxioms(AxiomType.OBJECT_PROPERTY_DOMAIN)) {
                if (!ax.getProperty().isAnonymous()) {
                    domCounts.merge(ax.getProperty().asOWLObjectProperty().getIRI().toString(), 1, Integer::sum);
                }
            }
            for (OWLObjectPropertyRangeAxiom ax : ont.getAxioms(AxiomType.OBJECT_PROPERTY_RANGE)) {
                if (!ax.getProperty().isAnonymous()) {
                    rngCounts.merge(ax.getProperty().asOWLObjectProperty().getIRI().toString(), 1, Integer::sum);
                }
            }
            for (OWLDataPropertyDomainAxiom ax : ont.getAxioms(AxiomType.DATA_PROPERTY_DOMAIN)) {
                if (!ax.getProperty().isAnonymous()) {
                    domCounts.merge(ax.getProperty().asOWLDataProperty().getIRI().toString(), 1, Integer::sum);
                }
            }
            for (OWLDataPropertyRangeAxiom ax : ont.getAxioms(AxiomType.DATA_PROPERTY_RANGE)) {
                if (!ax.getProperty().isAnonymous()) {
                    rngCounts.merge(ax.getProperty().asOWLDataProperty().getIRI().toString(), 1, Integer::sum);
                }
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        domCounts.forEach((p, c) -> {
            if (c >= 2 && examples.size() < cap) {
                examples.add(Map.of("property", p, "slot", "domain", "axiom_count", c));
            }
        });
        rngCounts.forEach((p, c) -> {
            if (c >= 2 && examples.size() < cap) {
                examples.add(Map.of("property", p, "slot", "range", "axiom_count", c));
            }
        });
        return smellCheck("multiple_domain_or_range", "warn",
                "Property declares >=2 separate domain or range axioms (OWL semantics intersects them rather than forming a union).",
                examples);
    }

    /** 18. {@code symmetric_property_domain_range_mismatch} & characteristic contradictions. */
    private static Map<String, Object> checkSymmetricPropertyDomainRangeMismatch(
            Set<OWLOntology> scope, Set<OWLOntology> closure, int cap) {
        List<Map<String, Object>> examples = new ArrayList<>();
        Set<OWLObjectProperty> props = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            props.addAll(ont.getObjectPropertiesInSignature());
        }
        for (OWLObjectProperty op : props) {
            if (op.isBuiltIn() || examples.size() >= cap) continue;
            boolean sym = EntitySearcher.isSymmetric(op, closure);
            boolean asym = EntitySearcher.isAsymmetric(op, closure);
            boolean refl = EntitySearcher.isReflexive(op, closure);
            boolean irrefl = EntitySearcher.isIrreflexive(op, closure);
            if ((sym && asym) || (refl && irrefl)) {
                examples.add(Map.of(
                        "property", op.getIRI().toString(),
                        "reason", "contradictory_property_characteristics"));
                continue;
            }
            if (sym) {
                Set<OWLClassExpression> doms = new LinkedHashSet<>(EntitySearcher.getDomains(op, closure));
                Set<OWLClassExpression> rngs = new LinkedHashSet<>(EntitySearcher.getRanges(op, closure));
                if ((!doms.isEmpty() || !rngs.isEmpty()) && !doms.equals(rngs)) {
                    examples.add(Map.of(
                            "property", op.getIRI().toString(),
                            "reason", "symmetric_domain_range_mismatch"));
                }
            }
        }
        return smellCheck("symmetric_property_domain_range_mismatch", "warn",
                "Symmetric property has mismatched domain/range or property declares contradictory characteristics.",
                examples);
    }

    /** 19. {@code punning_usage}: owned IRI declared/used with >=2 OWL entity types. */
    private static Map<String, Object> checkPunningUsage(Set<OWLOntology> scope, int cap) {
        Map<IRI, Set<String>> typesByIri = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLEntity e : ont.getSignature()) {
                if (e.isBuiltIn() || EntityVocabulary.isReserved(e)) continue;
                typesByIri.computeIfAbsent(e.getIRI(), ignored -> new LinkedHashSet<>())
                        .add(e.getEntityType().getName());
            }
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var entry : typesByIri.entrySet()) {
            if (examples.size() >= cap) break;
            if (entry.getValue().size() >= 2) {
                examples.add(Map.of(
                        "iri", entry.getKey().toString(),
                        "entity_types", List.copyOf(entry.getValue())));
            }
        }
        return smellCheck("punning_usage", "info",
                "IRI is punned across multiple OWL entity types (e.g., Class and NamedIndividual).",
                examples);
    }

    /** 20. {@code skos_label_disjointness}: W3C SKOS S13 lexical label disjointness violation. */
    private static Map<String, Object> checkSkosLabelDisjointness(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        Set<String> skosLexicalProps = Set.of(
                EntityVocabulary.SKOS_PREF_LABEL,
                EntityVocabulary.SKOS_ALT_LABEL,
                EntityVocabulary.SKOS_HIDDEN_LABEL);
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLEntity entity : OwnedSignature.of(scope, closure).labelBearing) {
            if (examples.size() >= cap) break;
            if (SyntacticImpactService.isDeprecated(entity, closure)) continue;
            Map<String, Set<String>> propsByLabelLang = new LinkedHashMap<>();
            Map<String, String> rawLabels = new LinkedHashMap<>();
            Map<String, String> langs = new LinkedHashMap<>();
            for (OWLOntology ont : scope) {
                for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                    String propIri = ann.getProperty().getIRI().toString();
                    if (!skosLexicalProps.contains(propIri)) continue;
                    if (!(ann.getValue() instanceof OWLLiteral lit)) continue;
                    String lang = lit.hasLang() ? lit.getLang().trim().toLowerCase(Locale.ROOT) : "";
                    String key = lit.getLiteral() + "\u0001" + lang;
                    propsByLabelLang.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(propIri);
                    rawLabels.putIfAbsent(key, lit.getLiteral());
                    langs.putIfAbsent(key, lang);
                }
            }
            for (var entry : propsByLabelLang.entrySet()) {
                if (examples.size() >= cap) break;
                if (entry.getValue().size() >= 2) {
                    examples.add(Map.of(
                            "entity", entity.getIRI().toString(),
                            "label", rawLabels.get(entry.getKey()),
                            "language_tag", langs.get(entry.getKey()),
                            "properties", List.copyOf(entry.getValue())));
                }
            }
        }
        return smellCheck("skos_label_disjointness", "warn",
                "Entity reuses the same literal and language tag across multiple disjoint SKOS lexical label properties (W3C SKOS S13).",
                examples);
    }

    /** 21. {@code universal_without_existential}: defined class has only-restriction without companion some/cardinality restriction. */
    private static Map<String, Object> checkUniversalWithoutExistential(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        Map<IRI, Set<IRI>> objectSubProps = collectSubObjectProperties(closure);
        Map<IRI, Set<IRI>> dataSubProps = collectSubDataProperties(closure);
        List<Map<String, Object>> examples = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLEquivalentClassesAxiom ax : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                for (OWLClassExpression ce : ax.getClassExpressions()) {
                    if (ce.isAnonymous()) continue;
                    OWLClass cls = ce.asOWLClass();
                    if (cls.isOWLThing() || cls.isOWLNothing()
                            || SyntacticImpactService.isDeprecated(cls, closure)) {
                        continue;
                    }
                    Set<IRI> existentialObj = new LinkedHashSet<>();
                    Set<IRI> existentialData = new LinkedHashSet<>();
                    collectInheritedExistentials(cls, closure, existentialObj, existentialData);
                    for (OWLClassExpression def : ax.getClassExpressionsMinus(cls)) {
                        if (!def.isAnonymous()) continue;
                        for (OWLClassExpression conj : conjuncts(def)) {
                            if (conj instanceof OWLObjectAllValuesFrom all
                                    && !all.getFiller().isOWLNothing()
                                    && !all.getProperty().isAnonymous()) {
                                IRI propIri = all.getProperty().asOWLObjectProperty().getIRI();
                                if (!hasPropertyOrSub(propIri, existentialObj, objectSubProps)
                                        && seen.add(cls.getIRI() + "|obj|" + propIri)) {
                                    examples.add(Map.of(
                                            "class", cls.getIRI().toString(),
                                            "property", propIri.toString(),
                                            "kind", "object"));
                                    if (examples.size() >= cap) break;
                                }
                            } else if (conj instanceof OWLDataAllValuesFrom all
                                    && !all.getProperty().isAnonymous()) {
                                IRI propIri = all.getProperty().asOWLDataProperty().getIRI();
                                if (!hasPropertyOrSub(propIri, existentialData, dataSubProps)
                                        && seen.add(cls.getIRI() + "|data|" + propIri)) {
                                    examples.add(Map.of(
                                            "class", cls.getIRI().toString(),
                                            "property", propIri.toString(),
                                            "kind", "data"));
                                    if (examples.size() >= cap) break;
                                }
                            }
                        }
                        if (examples.size() >= cap) break;
                    }
                    if (examples.size() >= cap) break;
                }
                if (examples.size() >= cap) break;
            }
            if (examples.size() >= cap) break;
        }
        return smellCheck("universal_without_existential", "warn",
                "Defined class uses owl:allValuesFrom ('only') without a companion existential ('some' / min>=1) restriction.",
                examples);
    }

    /** 22. {@code property_characteristic_conflict}: contradictory or invalid OWL 2 DL object property characteristics. */
    private static Map<String, Object> checkPropertyCharacteristicConflict(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLObjectProperty op : OwnedSignature.of(scope, closure).objectProperties) {
            if (examples.size() >= cap) break;
            if (SyntacticImpactService.isDeprecated(op, closure)) continue;
            boolean sym = false, asym = false, refl = false, irrefl = false;
            boolean trans = false, func = false, invFunc = false;
            Set<IRI> inverses = new LinkedHashSet<>();
            for (OWLOntology ont : closure) {
                sym |= !ont.getSymmetricObjectPropertyAxioms(op).isEmpty();
                asym |= !ont.getAsymmetricObjectPropertyAxioms(op).isEmpty();
                refl |= !ont.getReflexiveObjectPropertyAxioms(op).isEmpty();
                irrefl |= !ont.getIrreflexiveObjectPropertyAxioms(op).isEmpty();
                trans |= !ont.getTransitiveObjectPropertyAxioms(op).isEmpty();
                func |= !ont.getFunctionalObjectPropertyAxioms(op).isEmpty();
                invFunc |= !ont.getInverseFunctionalObjectPropertyAxioms(op).isEmpty();
                for (OWLInverseObjectPropertiesAxiom ax : ont.getInverseObjectPropertyAxioms(op)) {
                    for (OWLObjectPropertyExpression other : ax.getProperties()) {
                        if (other.isAnonymous()) continue;
                        if (ax.getFirstProperty().equals(op) && ax.getSecondProperty().equals(op)) {
                            inverses.add(op.getIRI());
                        } else if (!other.asOWLObjectProperty().equals(op)) {
                            inverses.add(other.asOWLObjectProperty().getIRI());
                        }
                    }
                }
            }
            String prop = op.getIRI().toString();
            if (inverses.contains(op.getIRI()) && !sym) {
                examples.add(Map.of("property", prop, "reason", "self_inverse_without_symmetric"));
            }
            if (sym && inverses.stream().anyMatch(inv -> !inv.equals(op.getIRI()))) {
                examples.add(Map.of("property", prop, "reason", "symmetric_with_distinct_inverse"));
            }
            if (sym && asym) {
                examples.add(Map.of("property", prop, "reason", "symmetric_and_asymmetric"));
            }
            if (refl && irrefl) {
                examples.add(Map.of("property", prop, "reason", "reflexive_and_irreflexive"));
            }
            if (asym && refl) {
                examples.add(Map.of("property", prop, "reason", "asymmetric_and_reflexive"));
            }
            if (trans && (func || invFunc || asym || irrefl)) {
                examples.add(Map.of("property", prop, "reason", "transitive_non_simple_conflict"));
            }
        }
        return smellCheck("property_characteristic_conflict", "warn",
                "Object property declares contradictory or non-simple OWL 2 DL characteristic combinations.",
                examples);
    }

    /** 23. {@code placeholder_definition}: definition annotation is blank or contains a placeholder token. */
    private static Map<String, Object> checkPlaceholderDefinition(Set<OWLOntology> scope,
            Set<OWLOntology> closure, Set<String> defProps, int cap) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLEntity entity : OwnedSignature.of(scope, closure).definable) {
            if (examples.size() >= cap) break;
            if (SyntacticImpactService.isDeprecated(entity, closure)) continue;
            for (OWLOntology ont : scope) {
                for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                    if (!EntityVocabulary.isDefinitionProperty(ann.getProperty(), defProps)) continue;
                    if (!(ann.getValue() instanceof OWLLiteral lit)) continue;
                    if (EntityVocabulary.isPlaceholderDefinition(lit.getLiteral())) {
                        examples.add(Map.of(
                                "entity", entity.getIRI().toString(),
                                "property", ann.getProperty().getIRI().toString(),
                                "value", lit.getLiteral()));
                        if (examples.size() >= cap) break;
                    }
                }
                if (examples.size() >= cap) break;
            }
        }
        return smellCheck("placeholder_definition", "warn",
                "Entity carries an empty or placeholder definition (e.g., TODO, TBD, N/A).",
                examples);
    }

    /** 24. {@code dangling_replacement}: replacement pointer targets self, a deprecated term, or an undeclared IRI. */
    private static Map<String, Object> checkDanglingReplacement(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        Set<String> replacedByProps = EntityVocabulary.resolveReplacedByProperties(closure);
        boolean hasUnloadedImports = hasUnloadedImports(closure);
        Set<IRI> declaredIris = collectDeclaredIris(closure);
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLEntity entity : OwnedSignature.of(scope, closure).all) {
            if (examples.size() >= cap) break;
            if (EntityVocabulary.isReserved(entity)) continue;
            for (OWLOntology ont : scope) {
                for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                    if (!replacedByProps.contains(ann.getProperty().getIRI().toString())) continue;
                    IRI target = ann.getValue().asIRI().orNull();
                    if (target == null) continue;
                    String reason = null;
                    if (target.equals(entity.getIRI())) {
                        reason = "self_replacement";
                    } else if (isDeprecatedIri(target, closure)) {
                        reason = "target_deprecated";
                    } else if (!hasUnloadedImports && !declaredIris.contains(target)
                            && !isCoreBuiltinIri(target.toString())) {
                        reason = "target_undeclared";
                    }
                    if (reason != null) {
                        examples.add(Map.of(
                                "entity", entity.getIRI().toString(),
                                "target", target.toString(),
                                "reason", reason));
                        if (examples.size() >= cap) break;
                    }
                }
                if (examples.size() >= cap) break;
            }
        }
        return smellCheck("dangling_replacement", "warn",
                "Replacement pointer references itself, a deprecated term, or an undeclared IRI.",
                examples);
    }

    /** 25. {@code vacuous_axiom}: logically vacuous domain/range (owl:Thing/rdfs:Literal) or singleton equivalence/disjointness. */
    private static Map<String, Object> checkVacuousAxiom(Set<OWLOntology> scope, int cap) {
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLAxiom ax : ont.getLogicalAxioms()) {
                if (examples.size() >= cap) break;
                String kind = null;
                if (ax instanceof OWLObjectPropertyDomainAxiom d && d.getDomain().isOWLThing()) {
                    kind = "object_domain_owl_thing";
                } else if (ax instanceof OWLObjectPropertyRangeAxiom r && r.getRange().isOWLThing()) {
                    kind = "object_range_owl_thing";
                } else if (ax instanceof OWLDataPropertyDomainAxiom d && d.getDomain().isOWLThing()) {
                    kind = "data_domain_owl_thing";
                } else if (ax instanceof OWLDataPropertyRangeAxiom r && r.getRange().isTopDatatype()) {
                    kind = "data_range_top_datatype";
                } else if (ax instanceof OWLDisjointClassesAxiom dc
                        && dc.getClassExpressionsAsList().stream().distinct().count() < 2) {
                    kind = "singleton_disjoint_classes";
                } else if (ax instanceof OWLEquivalentClassesAxiom ec
                        && ec.getClassExpressionsAsList().stream().distinct().count() < 2) {
                    kind = "singleton_equivalent_classes";
                }
                if (kind != null) {
                    examples.add(Map.of("kind", kind, "axiom", ax.toString()));
                }
            }
            if (examples.size() >= cap) break;
        }
        return smellCheck("vacuous_axiom", "info",
                "Axiom is logically vacuous (e.g., domain/range owl:Thing or singleton equivalence/disjointness).",
                examples);
    }

    /** 26. {@code unused_property}: owned property never referenced in class/ABox/rule/hierarchy/inverse/chain axioms. */
    private static Map<String, Object> checkUnusedProperty(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        Set<OWLProperty> used = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLAxiom ax : ont.getLogicalAxioms()) {
                if (isNonUsagePropertyAxiom(ax)) continue;
                used.addAll(ax.getObjectPropertiesInSignature());
                used.addAll(ax.getDataPropertiesInSignature());
            }
        }
        OwnedSignature sig = OwnedSignature.of(scope, closure);
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLObjectProperty op : sig.objectProperties) {
            if (examples.size() >= cap) break;
            if (!SyntacticImpactService.isDeprecated(op, closure) && !used.contains(op)) {
                examples.add(Map.of("property", op.getIRI().toString(), "kind", "object"));
            }
        }
        for (OWLDataProperty dp : sig.dataProperties) {
            if (examples.size() >= cap) break;
            if (!SyntacticImpactService.isDeprecated(dp, closure) && !used.contains(dp)) {
                examples.add(Map.of("property", dp.getIRI().toString(), "kind", "data"));
            }
        }
        return smellCheck("unused_property", "info",
                "Owned property is never referenced outside its declaration, annotations, domain/range, or characteristics.",
                examples);
    }

    /** 27. {@code unused_import}: direct owl:imports target whose closure contributes zero referenced IRIs. */
    private static Map<String, Object> checkUnusedImport(OWLOntology active,
            Set<OWLOntology> closure, int cap) {
        if (active.getLogicalAxiomCount() == 0) {
            return smellCheck("unused_import", "info",
                    "Direct owl:imports module has no entities referenced by the active ontology.",
                    List.of());
        }
        Set<IRI> referenced = new LinkedHashSet<>();
        for (OWLEntity e : active.getSignature()) {
            referenced.add(e.getIRI());
        }
        for (OWLAnnotation ann : active.getAnnotations()) {
            referenced.add(ann.getProperty().getIRI());
            IRI iriVal = ann.getValue().asIRI().orNull();
            if (iriVal != null) referenced.add(iriVal);
        }
        for (OWLAnnotationAssertionAxiom ax : active.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
            IRI iriVal = ax.getValue().asIRI().orNull();
            if (iriVal != null) referenced.add(iriVal);
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLImportsDeclaration decl : active.getImportsDeclarations()) {
            if (examples.size() >= cap) break;
            OWLOntology imported = findLoadedOntology(decl.getIRI(), closure);
            if (imported == null) continue;
            Set<IRI> importedDeclared = collectDeclaredIris(imported.getImportsClosure());
            if (importedDeclared.isEmpty()) continue;
            boolean anyUsed = false;
            for (IRI iri : importedDeclared) {
                if (referenced.contains(iri)) {
                    anyUsed = true;
                    break;
                }
            }
            if (!anyUsed) {
                examples.add(Map.of(
                        "imported_iri", decl.getIRI().toString(),
                        "declared_entities", importedDeclared.size()));
            }
        }
        return smellCheck("unused_import", "info",
                "Direct owl:imports module has no entities referenced by the active ontology.",
                examples);
    }

    /** 28. {@code missing_ontology_metadata}: missing versionIRI, title, description, or license on ontology header. */
    private static Map<String, Object> checkMissingOntologyMetadata(OWLOntology active,
            Set<OWLOntology> closure, int cap) {
        Set<String> titleProps = new LinkedHashSet<>(Set.of(
                EntityVocabulary.DCTERMS_TITLE, EntityVocabulary.DC_TITLE,
                EntityVocabulary.RDFS_LABEL, EntityVocabulary.SKOS_PREF_LABEL));
        Set<String> descProps = new LinkedHashSet<>(Set.of(
                EntityVocabulary.DCTERMS_DESCRIPTION, EntityVocabulary.DC_DESCRIPTION,
                EntityVocabulary.RDFS_COMMENT, EntityVocabulary.SKOS_DEFINITION));
        Set<String> licenseProps = new LinkedHashSet<>(Set.of(
                EntityVocabulary.DCTERMS_LICENSE, EntityVocabulary.DCTERMS_RIGHTS,
                EntityVocabulary.DC_RIGHTS));
        for (OWLOntology ont : closure) {
            for (OWLAnnotationProperty ap : ont.getAnnotationPropertiesInSignature()) {
                String sf = ap.getIRI().getShortForm();
                if (sf != null) {
                    String lower = sf.toLowerCase(Locale.ROOT);
                    if (lower.contains("license") || lower.contains("rights")) {
                        licenseProps.add(ap.getIRI().toString());
                    }
                }
            }
        }
        boolean hasVersion = active.getOntologyID().getVersionIRI().isPresent();
        boolean hasTitle = false, hasDesc = false, hasLicense = false;
        for (OWLAnnotation ann : active.getAnnotations()) {
            String propIri = ann.getProperty().getIRI().toString();
            if (titleProps.contains(propIri)) hasTitle = true;
            if (descProps.contains(propIri)) hasDesc = true;
            if (licenseProps.contains(propIri)) hasLicense = true;
        }
        String ontIri = active.getOntologyID().getOntologyIRI()
                .transform(IRI::toString).or("(anonymous)");
        List<String> missing = new ArrayList<>();
        if (!hasVersion) missing.add("version_iri");
        if (!hasTitle) missing.add("title");
        if (!hasDesc) missing.add("description");
        if (!hasLicense) missing.add("license");
        List<Map<String, Object>> examples = new ArrayList<>();
        for (String field : missing) {
            if (examples.size() >= cap) break;
            examples.add(Map.of("ontology_iri", ontIri, "missing_field", field));
        }
        return smellCheck("missing_ontology_metadata", "info",
                "Ontology header is missing standard FAIR metadata (versionIRI, title, description, or license).",
                examples);
    }

    private static List<OWLClassExpression> conjuncts(OWLClassExpression expr) {
        if (expr instanceof OWLObjectIntersectionOf inter) {
            return inter.getOperandsAsList();
        }
        return List.of(expr);
    }

    private static void collectInheritedExistentials(OWLClass root, Set<OWLOntology> closure,
            Set<IRI> outObj, Set<IRI> outData) {
        Set<OWLClass> visited = new LinkedHashSet<>();
        Deque<OWLClass> q = new ArrayDeque<>();
        visited.add(root);
        q.add(root);
        while (!q.isEmpty()) {
            OWLClass cur = q.poll();
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cur, closure)) {
                enqueueAndCollectExistentials(sup, visited, q, outObj, outData);
            }
            for (OWLOntology ont : closure) {
                for (OWLEquivalentClassesAxiom eq : ont.getEquivalentClassesAxioms(cur)) {
                    for (OWLClassExpression other : eq.getClassExpressionsMinus(cur)) {
                        enqueueAndCollectExistentials(other, visited, q, outObj, outData);
                    }
                }
            }
        }
    }

    private static void enqueueAndCollectExistentials(OWLClassExpression expr, Set<OWLClass> visited,
            Deque<OWLClass> q, Set<IRI> outObj, Set<IRI> outData) {
        for (OWLClassExpression conj : conjuncts(expr)) {
            if (!conj.isAnonymous()) {
                OWLClass named = conj.asOWLClass();
                if (!named.isOWLThing() && visited.add(named)) {
                    q.add(named);
                }
            } else if (conj instanceof OWLObjectSomeValuesFrom svf && !svf.getProperty().isAnonymous()) {
                outObj.add(svf.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLObjectMinCardinality min && min.getCardinality() >= 1
                    && !min.getProperty().isAnonymous()) {
                outObj.add(min.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLObjectExactCardinality exact && exact.getCardinality() >= 1
                    && !exact.getProperty().isAnonymous()) {
                outObj.add(exact.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLObjectHasValue hv && !hv.getProperty().isAnonymous()) {
                outObj.add(hv.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLObjectHasSelf hs && !hs.getProperty().isAnonymous()) {
                outObj.add(hs.getProperty().asOWLObjectProperty().getIRI());
            } else if (conj instanceof OWLDataSomeValuesFrom svf && !svf.getProperty().isAnonymous()) {
                outData.add(svf.getProperty().asOWLDataProperty().getIRI());
            } else if (conj instanceof OWLDataMinCardinality min && min.getCardinality() >= 1
                    && !min.getProperty().isAnonymous()) {
                outData.add(min.getProperty().asOWLDataProperty().getIRI());
            } else if (conj instanceof OWLDataExactCardinality exact && exact.getCardinality() >= 1
                    && !exact.getProperty().isAnonymous()) {
                outData.add(exact.getProperty().asOWLDataProperty().getIRI());
            } else if (conj instanceof OWLDataHasValue hv && !hv.getProperty().isAnonymous()) {
                outData.add(hv.getProperty().asOWLDataProperty().getIRI());
            }
        }
    }

    private static Map<IRI, Set<IRI>> collectSubObjectProperties(Set<OWLOntology> closure) {
        Map<IRI, Set<IRI>> children = new LinkedHashMap<>();
        for (OWLOntology ont : closure) {
            for (OWLSubObjectPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_OBJECT_PROPERTY)) {
                if (!ax.getSubProperty().isAnonymous() && !ax.getSuperProperty().isAnonymous()) {
                    children.computeIfAbsent(ax.getSuperProperty().asOWLObjectProperty().getIRI(),
                                    ignored -> new LinkedHashSet<>())
                            .add(ax.getSubProperty().asOWLObjectProperty().getIRI());
                }
            }
        }
        return children;
    }

    private static Map<IRI, Set<IRI>> collectSubDataProperties(Set<OWLOntology> closure) {
        Map<IRI, Set<IRI>> children = new LinkedHashMap<>();
        for (OWLOntology ont : closure) {
            for (OWLSubDataPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_DATA_PROPERTY)) {
                if (!ax.getSubProperty().isAnonymous() && !ax.getSuperProperty().isAnonymous()) {
                    children.computeIfAbsent(ax.getSuperProperty().asOWLDataProperty().getIRI(),
                                    ignored -> new LinkedHashSet<>())
                            .add(ax.getSubProperty().asOWLDataProperty().getIRI());
                }
            }
        }
        return children;
    }

    private static boolean hasPropertyOrSub(IRI rootProp, Set<IRI> candidates,
            Map<IRI, Set<IRI>> subProps) {
        if (candidates.contains(rootProp)) return true;
        Set<IRI> visited = new LinkedHashSet<>();
        Deque<IRI> q = new ArrayDeque<>();
        visited.add(rootProp);
        q.add(rootProp);
        while (!q.isEmpty()) {
            IRI cur = q.poll();
            for (IRI child : subProps.getOrDefault(cur, Set.of())) {
                if (candidates.contains(child)) return true;
                if (visited.add(child)) q.add(child);
            }
        }
        return false;
    }

    private static boolean hasUnloadedImports(Set<OWLOntology> closure) {
        Set<IRI> loaded = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            IRI ontIri = ont.getOntologyID().getOntologyIRI().orNull();
            if (ontIri != null) loaded.add(ontIri);
            IRI verIri = ont.getOntologyID().getVersionIRI().orNull();
            if (verIri != null) loaded.add(verIri);
        }
        for (OWLOntology ont : closure) {
            for (OWLImportsDeclaration decl : ont.getImportsDeclarations()) {
                if (!loaded.contains(decl.getIRI())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static OWLOntology findLoadedOntology(IRI importIri, Set<OWLOntology> closure) {
        for (OWLOntology ont : closure) {
            if (ont.getOntologyID().getOntologyIRI().asSet().contains(importIri)
                    || ont.getOntologyID().getVersionIRI().asSet().contains(importIri)) {
                return ont;
            }
        }
        return null;
    }

    private static Set<IRI> collectDeclaredIris(Set<OWLOntology> ontologies) {
        Set<IRI> declared = new LinkedHashSet<>();
        for (OWLOntology ont : ontologies) {
            for (var ax : ont.getAxioms(AxiomType.DECLARATION)) {
                OWLEntity e = ax.getEntity();
                if (!e.isBuiltIn() && !EntityVocabulary.isReserved(e)) {
                    declared.add(e.getIRI());
                }
            }
        }
        return declared;
    }

    private static boolean isDeprecatedIri(IRI target, Set<OWLOntology> closure) {
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(target)) {
                if (ax.getProperty().isDeprecated() && ax.getValue() instanceof OWLLiteral lit) {
                    if ("true".equalsIgnoreCase(lit.getLiteral().trim())) return true;
                }
            }
        }
        return false;
    }

    private static boolean isCoreBuiltinIri(String iri) {
        return iri.startsWith("http://www.w3.org/2002/07/owl#")
                || iri.startsWith("http://www.w3.org/1999/02/22-rdf-syntax-ns#")
                || iri.startsWith("http://www.w3.org/2000/01/rdf-schema#")
                || iri.startsWith("http://www.w3.org/2001/XMLSchema#");
    }

    private static boolean isNonUsagePropertyAxiom(OWLAxiom ax) {
        AxiomType<?> type = ax.getAxiomType();
        return type == AxiomType.OBJECT_PROPERTY_DOMAIN
                || type == AxiomType.OBJECT_PROPERTY_RANGE
                || type == AxiomType.DATA_PROPERTY_DOMAIN
                || type == AxiomType.DATA_PROPERTY_RANGE
                || type == AxiomType.FUNCTIONAL_OBJECT_PROPERTY
                || type == AxiomType.INVERSE_FUNCTIONAL_OBJECT_PROPERTY
                || type == AxiomType.TRANSITIVE_OBJECT_PROPERTY
                || type == AxiomType.SYMMETRIC_OBJECT_PROPERTY
                || type == AxiomType.ASYMMETRIC_OBJECT_PROPERTY
                || type == AxiomType.REFLEXIVE_OBJECT_PROPERTY
                || type == AxiomType.IRREFLEXIVE_OBJECT_PROPERTY
                || type == AxiomType.FUNCTIONAL_DATA_PROPERTY;
    }

    private static String firstDefinitionText(OWLClass cls, Set<OWLOntology> closure,
            Set<String> defProps) {
        String compact = HeadlessEntitySupport.compactDefinition(cls, closure);
        if (compact != null) return compact;
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(cls.getIRI())) {
                if (EntityVocabulary.isDefinitionProperty(ax.getProperty(), defProps)
                        && ax.getValue() instanceof OWLLiteral lit
                        && !lit.getLiteral().isBlank()) {
                    return lit.getLiteral().trim();
                }
            }
        }
        return null;
    }

    private static Set<IRI> namedAncestors(OWLClass cls, Set<OWLOntology> closure) {
        Set<IRI> visited = new LinkedHashSet<>();
        Deque<OWLClass> q = new ArrayDeque<>();
        q.add(cls);
        while (!q.isEmpty()) {
            OWLClass cur = q.poll();
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cur, closure)) {
                if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                    OWLClass p = sup.asOWLClass();
                    if (visited.add(p.getIRI())) {
                        q.add(p);
                    }
                }
            }
        }
        return visited;
    }

    private static Set<String> significantTokens(String text) {
        Set<String> out = new LinkedHashSet<>();
        for (String tok : text.split("[^a-z0-9]+")) {
            if (tok.length() >= 3 && !STOP_WORDS.contains(tok)) {
                out.add(tok);
            }
        }
        return out;
    }

    private static boolean containsWholePhrase(String haystack, String phrase) {
        Pattern pat = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(phrase) + "(?![a-z0-9])");
        return pat.matcher(haystack).find();
    }

    private static boolean isOwnedClass(OWLClass cls, boolean includeImports, OwnedSignature ownedSig) {
        return includeImports || ownedSig == null || ownedSig.ownedClasses.contains(cls);
    }

    private static boolean isFormalLogicDefinitionProperty(OWLAnnotationProperty prop,
            Set<OWLOntology> closure) {
        String sf = prop.getIRI().getShortForm();
        if (sf != null) {
            String compact = sf.toLowerCase(Locale.ROOT).replaceAll("[_-]", "");
            if (compact.contains("firstorderlogic") || compact.contains("semiformal")
                    || compact.contains("formaldefinition") || compact.contains("foldefinition")
                    || compact.contains("folaxiom")) {
                return true;
            }
        }
        String lbl = HeadlessEntitySupport.preferredLabel(prop, closure);
        if (lbl != null) {
            String lower = lbl.toLowerCase(Locale.ROOT);
            return lower.contains("first order logic") || lower.contains("semi-formal")
                    || lower.contains("semiformal");
        }
        return false;
    }

    private static String canonicalPairKey(String iriA, String iriB) {
        return iriA.compareTo(iriB) <= 0 ? iriA + "|" + iriB : iriB + "|" + iriA;
    }

    private static Set<String> collectDisjointPairKeys(Set<OWLOntology> closure) {
        Set<String> pairs = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLDisjointClassesAxiom ax : ont.getAxioms(AxiomType.DISJOINT_CLASSES)) {
                addDisjointOperandPairs(ax.getClassExpressions(), pairs);
            }
            for (OWLDisjointUnionAxiom ax : ont.getAxioms(AxiomType.DISJOINT_UNION)) {
                addDisjointOperandPairs(ax.getClassExpressions(), pairs);
            }
        }
        return pairs;
    }

    private static void addDisjointOperandPairs(Set<OWLClassExpression> exprs, Set<String> pairs) {
        if (exprs.size() > 32) return;
        List<String> iris = new ArrayList<>();
        for (OWLClassExpression ce : exprs) {
            if (!ce.isAnonymous() && !ce.asOWLClass().isOWLThing() && !ce.asOWLClass().isOWLNothing()) {
                iris.add(ce.asOWLClass().getIRI().toString());
            }
        }
        for (int i = 0; i < iris.size(); i++) {
            for (int j = i + 1; j < iris.size(); j++) {
                pairs.add(canonicalPairKey(iris.get(i), iris.get(j)));
            }
        }
    }

    private static Set<String> collectRestrictionLinkedPairKeys(Set<OWLOntology> closure) {
        Set<String> pairs = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (!ax.getSubClass().isAnonymous() && ax.getSuperClass().isAnonymous()) {
                    addRestrictionLinks(ax.getSubClass().asOWLClass(), ax.getSuperClass(), pairs);
                }
            }
            for (OWLEquivalentClassesAxiom ax : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                List<OWLClass> named = new ArrayList<>();
                List<OWLClassExpression> anon = new ArrayList<>();
                for (OWLClassExpression ce : ax.getClassExpressions()) {
                    if (!ce.isAnonymous()) {
                        named.add(ce.asOWLClass());
                    } else {
                        anon.add(ce);
                    }
                }
                for (OWLClass subj : named) {
                    for (OWLClassExpression ce : anon) {
                        addRestrictionLinks(subj, ce, pairs);
                    }
                }
            }
        }
        return pairs;
    }

    private static void addRestrictionLinks(OWLClass subj, OWLClassExpression expr, Set<String> pairs) {
        if (subj.isBuiltIn()) return;
        String subjIri = subj.getIRI().toString();
        for (OWLClassExpression conj : expr.asConjunctSet()) {
            if (!conj.isAnonymous()) continue;
            for (OWLClass ref : conj.getClassesInSignature()) {
                if (!ref.isBuiltIn() && !ref.equals(subj)) {
                    pairs.add(canonicalPairKey(subjIri, ref.getIRI().toString()));
                }
            }
        }
    }

    private static String compactDefOrEmpty(OWLClass cls, Set<OWLOntology> closure,
            Set<String> defProps) {
        String def = firstDefinitionText(cls, closure, defProps);
        return def == null ? "" : def;
    }

    private static List<String> directNamedParentLabels(OWLClass cls, Set<OWLOntology> closure) {
        Set<String> labels = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, closure)) {
            if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing() && !sup.asOWLClass().isOWLNothing()) {
                labels.add(HeadlessEntitySupport.display(sup.asOWLClass(), closure));
            }
        }
        return labels.stream().limit(10).toList();
    }

    private static List<String> sampleFormalAxioms(OWLClass cls, Set<OWLOntology> scope,
            Set<OWLOntology> closure, int max) {
        List<String> axioms = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLSubClassOfAxiom ax : ont.getSubClassAxiomsForSubClass(cls)) {
                String rendered = HeadlessEntitySupport.renderObject(ax, closure)
                        .replaceAll("\\s+", " ").trim();
                if (seen.add(rendered)) {
                    axioms.add(rendered);
                    if (axioms.size() >= max) return axioms;
                }
            }
            for (OWLEquivalentClassesAxiom ax : ont.getEquivalentClassesAxioms(cls)) {
                String rendered = HeadlessEntitySupport.renderObject(ax, closure)
                        .replaceAll("\\s+", " ").trim();
                if (seen.add(rendered)) {
                    axioms.add(rendered);
                    if (axioms.size() >= max) return axioms;
                }
            }
        }
        return axioms;
    }
}
