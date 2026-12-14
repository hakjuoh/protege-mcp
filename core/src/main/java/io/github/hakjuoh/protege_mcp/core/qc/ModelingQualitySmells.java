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

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Eight deterministic opt-in modeling quality smell checks for {@code validate_ontology} (ADR 0015):
 * {@code redundant_subclass_axiom}, {@code inconsistent_annotation_property},
 * {@code inconsistent_language_tags}, {@code sibling_pattern_asymmetry},
 * {@code missing_sibling_disjointness}, {@code top_property_attachment},
 * {@code near_duplicate_concepts}, and {@code unformalized_definition_mention}.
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
            "unformalized_definition_mention");

    private static final Set<String> DEFINITION_PROPERTY_IRIS = Set.of(
            "https://spec.industrialontologies.org/ontology/annotation/naturalLanguageDefinition",
            "https://spec.industrialontologies.org/ontology/core/meta/AnnotationVocabulary/naturalLanguageDefinition",
            "http://purl.obolibrary.org/obo/IAO_0000115",
            "http://www.w3.org/2004/02/skos/core#definition",
            "http://purl.org/dc/terms/description",
            "http://purl.org/dc/elements/1.1/description",
            "http://www.w3.org/2000/01/rdf-schema#comment");

    private ModelingQualitySmells() {
    }

    public static List<Map<String, Object>> run(OWLOntology active, boolean includeImports,
            Set<String> enabledChecks, int limit) {
        return run(active, includeImports, enabledChecks, limit, null);
    }

    public static List<Map<String, Object>> run(OWLOntology active, boolean includeImports,
            Set<String> enabledChecks, int limit, OWLReasoner classifiedReasoner) {
        if (active == null || enabledChecks == null || enabledChecks.isEmpty()) {
            return List.of();
        }
        Set<OWLOntology> scope = includeImports ? active.getImportsClosure() : Set.of(active);
        Set<OWLOntology> closure = active.getImportsClosure();
        int cap = Math.max(1, limit);
        List<Map<String, Object>> findings = new ArrayList<>();

        if (enabledChecks.contains("redundant_subclass_axiom")) {
            addIfNonEmpty(findings, checkRedundantSubclassAxiom(scope, cap, classifiedReasoner));
        }
        if (enabledChecks.contains("inconsistent_annotation_property")) {
            addIfNonEmpty(findings, checkInconsistentAnnotationProperty(scope, cap));
        }
        if (enabledChecks.contains("inconsistent_language_tags")) {
            addIfNonEmpty(findings, checkInconsistentLanguageTags(scope, cap));
        }
        if (enabledChecks.contains("sibling_pattern_asymmetry")) {
            addIfNonEmpty(findings, checkSiblingPatternAsymmetry(scope, cap));
        }
        if (enabledChecks.contains("missing_sibling_disjointness")) {
            addIfNonEmpty(findings, checkMissingSiblingDisjointness(scope, cap));
        }
        if (enabledChecks.contains("top_property_attachment")) {
            addIfNonEmpty(findings, checkTopPropertyAttachment(scope, closure, cap));
        }
        if (enabledChecks.contains("near_duplicate_concepts")) {
            addIfNonEmpty(findings, checkNearDuplicateConcepts(scope, closure, cap));
        }
        if (enabledChecks.contains("unformalized_definition_mention")) {
            addIfNonEmpty(findings, checkUnformalizedDefinitionMention(scope, closure, cap));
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
        if (examples.isEmpty()) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("severity", severity);
        m.put("count", examples.size());
        m.put("summary", summary);
        m.put("examples", examples);
        return m;
    }

    /**
     * 1. {@code redundant_subclass_axiom}: asserted {@code C SubClassOf P} already entailed by
     * {@code C EquivalentTo (P and ...)}, asserted transitive parent chains, or (when a classified
     * reasoner is available) reasoner-entailed indirect superclasses.
     */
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
                } else if (parents.size() >= 2 && reachableViaOtherParent(sub, sup, parents, directParents)) {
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
                // Non-fatal: keep syntactic findings if reasoner cannot answer.
            }
        }
        return smellCheck("redundant_subclass_axiom", "info",
                "Asserted SubClassOf axiom is already implied by EquivalentClasses, an ancestor chain, or reasoner entailment.",
                examples);
    }

    private static boolean reachableViaOtherParent(OWLClass sub, OWLClass target,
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

    /**
     * 2. {@code inconsistent_annotation_property}: owned classes using an alternate definition
     * annotation property (e.g., {@code dcterms:description}) instead of the dominant definition
     * property (e.g., {@code iof-av:naturalLanguageDefinition}).
     */
    private static Map<String, Object> checkInconsistentAnnotationProperty(
            Set<OWLOntology> scope, int cap) {
        Map<String, Integer> propCounts = new LinkedHashMap<>();
        Map<String, Set<String>> propByEntity = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                String propIri = ax.getProperty().getIRI().toString();
                if (!DEFINITION_PROPERTY_IRIS.contains(propIri)) continue;
                String subj = subjIri.toString();
                propByEntity.computeIfAbsent(subj, ignored -> new LinkedHashSet<>()).add(propIri);
                propCounts.merge(propIri, 1, Integer::sum);
            }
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
        List<Map<String, Object>> examples = new ArrayList<>();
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
     * 3. {@code inconsistent_language_tags}: mixed presence/absence or mismatched BCP-47 language
     * tags on {@code rdfs:label} or definition annotations across owned entities.
     */
    private static Map<String, Object> checkInconsistentLanguageTags(Set<OWLOntology> scope, int cap) {
        Map<String, Integer> langFreq = new LinkedHashMap<>();
        record TaggedAnn(String entity, String property, String lang) {}
        List<TaggedAnn> all = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                OWLAnnotationProperty prop = ax.getProperty();
                String propIri = prop.getIRI().toString();
                if (!prop.isLabel() && !DEFINITION_PROPERTY_IRIS.contains(propIri)) continue;
                if (!(ax.getValue() instanceof OWLLiteral lit)) continue;
                String lang = lit.hasLang() ? lit.getLang().toLowerCase(Locale.ROOT) : "";
                langFreq.merge(lang, 1, Integer::sum);
                all.add(new TaggedAnn(subjIri.toString(), propIri, lang));
            }
        }
        if (langFreq.size() < 2) {
            return null;
        }
        boolean hasTagged = langFreq.keySet().stream().anyMatch(l -> !l.isEmpty());
        boolean hasUntagged = langFreq.containsKey("");
        if (!hasTagged || (!hasUntagged && langFreq.size() < 2)) {
            return null;
        }
        String dominantTag = langFreq.entrySet().stream()
                .filter(e -> !e.getKey().isEmpty())
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("");
        List<Map<String, Object>> examples = new ArrayList<>();
        for (TaggedAnn ann : all) {
            if (examples.size() >= cap) break;
            if (!ann.lang().equals(dominantTag)) {
                examples.add(Map.of(
                        "entity", ann.entity(),
                        "property", ann.property(),
                        "language_tag", ann.lang().isEmpty() ? "(none)" : ann.lang(),
                        "expected_tag", dominantTag));
            }
        }
        return smellCheck("inconsistent_language_tags", "info",
                "Mixed or missing BCP-47 language tags on rdfs:label or definition annotations.",
                examples);
    }

    /**
     * 4. {@code sibling_pattern_asymmetry}: outlier sibling classes omitting existential/universal
     * restriction patterns shared by >=60% of siblings (minimum 3 siblings) under the same parent.
     */
    private static Map<String, Object> checkSiblingPatternAsymmetry(Set<OWLOntology> scope, int cap) {
        Map<OWLClass, Set<OWLClass>> childrenByParent = new LinkedHashMap<>();
        Map<OWLClass, Set<String>> restrictionsByClass = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (ax.getSubClass().isAnonymous()) continue;
                OWLClass sub = ax.getSubClass().asOWLClass();
                for (OWLClassExpression c : ax.getSuperClass().asConjunctSet()) {
                    if (!c.isAnonymous() && !c.asOWLClass().isOWLThing()) {
                        childrenByParent.computeIfAbsent(c.asOWLClass(), ignored -> new LinkedHashSet<>()).add(sub);
                    } else if (c instanceof OWLObjectSomeValuesFrom sv && !sv.getProperty().isAnonymous()) {
                        restrictionsByClass.computeIfAbsent(sub, ignored -> new LinkedHashSet<>())
                                .add(sv.getProperty().asOWLObjectProperty().getIRI().toString());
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
                if (pf.getValue() * 5 >= siblings.size() * 3 && pf.getValue() < siblings.size()) {
                    for (OWLClass sib : siblings) {
                        if (!restrictionsByClass.getOrDefault(sib, Set.of()).contains(pf.getKey())
                                && examples.size() < cap) {
                            examples.add(Map.of("parent", entry.getKey().getIRI().toString(),
                                    "outlier_class", sib.getIRI().toString(),
                                    "missing_property", pf.getKey()));
                        }
                    }
                }
            }
        }
        return smellCheck("sibling_pattern_asymmetry", "info",
                "Sibling class is missing a restriction pattern shared by >=60% of siblings.",
                examples);
    }

    /**
     * 5. {@code missing_sibling_disjointness}: partially disjoint sibling groups or unpartitioned
     * sibling clusters in ontologies that use {@code DisjointClasses}.
     */
    private static Map<String, Object> checkMissingSiblingDisjointness(Set<OWLOntology> scope, int cap) {
        Map<OWLClass, Set<OWLClass>> children = new LinkedHashMap<>();
        boolean ontologyUsesDisjointness = false;
        for (OWLOntology ont : scope) {
            if (!ont.getAxioms(AxiomType.DISJOINT_CLASSES).isEmpty()) {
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
        }
        if (!ontologyUsesDisjointness) {
            return null;
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (var entry : children.entrySet()) {
            List<OWLClass> subs = List.copyOf(entry.getValue());
            if (subs.size() < 2 || examples.size() >= cap) continue;
            int disjointCount = 0;
            List<String> nonDisjointSubs = new ArrayList<>();
            for (OWLClass s : subs) {
                if (!Collections.disjoint(disjointNamed(s, scope), subs)) {
                    disjointCount++;
                } else {
                    nonDisjointSubs.add(s.getIRI().toString());
                }
            }
            if (disjointCount == 0) {
                examples.add(Map.of(
                        "parent", entry.getKey().getIRI().toString(),
                        "status", "unpartitioned_siblings",
                        "subclasses", subs.stream().map(c -> c.getIRI().toString()).toList()));
            } else if (!nonDisjointSubs.isEmpty()) {
                examples.add(Map.of(
                        "parent", entry.getKey().getIRI().toString(),
                        "status", "partially_disjoint_siblings",
                        "missing_disjoint_subclasses", nonDisjointSubs));
            }
        }
        return smellCheck("missing_sibling_disjointness", "info",
                "Sibling partition is partially disjoint or lacks disjointness axioms.",
                examples);
    }

    private static Set<OWLClass> disjointNamed(OWLClass cls, Set<OWLOntology> scope) {
        Set<OWLClass> out = new LinkedHashSet<>();
        for (OWLDisjointClassesAxiom dj : scope.stream()
                .flatMap(o -> o.getDisjointClassesAxioms(cls).stream())
                .toList()) {
            for (OWLClassExpression ce : dj.getClassExpressions()) {
                if (!ce.isAnonymous() && !ce.asOWLClass().equals(cls)) {
                    out.add(ce.asOWLClass());
                }
            }
        }
        return out;
    }

    /**
     * 6. {@code top_property_attachment}: owned properties declared directly under
     * {@code owl:topObjectProperty} / {@code owl:topDataProperty} (or without any named super-property)
     * when sibling properties attach beneath non-top super-properties (e.g., BFO/IOF/RO).
     */
    private static Map<String, Object> checkTopPropertyAttachment(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        Set<OWLObjectProperty> ops = new LinkedHashSet<>();
        Set<OWLDataProperty> dps = new LinkedHashSet<>();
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
        List<Map<String, Object>> examples = new ArrayList<>();
        if (hasNonTopObjSuper) {
            for (OWLObjectProperty op : ops) {
                if (op.isBuiltIn() || examples.size() >= cap) continue;
                boolean attachedToNonTop = false;
                boolean explicitlyTop = false;
                for (OWLOntology ont : closure) {
                    for (OWLSubObjectPropertyOfAxiom ax : ont.getObjectSubPropertyAxiomsForSubProperty(op)) {
                        if (!ax.getSuperProperty().isAnonymous()) {
                            if (ax.getSuperProperty().asOWLObjectProperty().isOWLTopObjectProperty()) {
                                explicitlyTop = true;
                            } else {
                                attachedToNonTop = true;
                            }
                        }
                    }
                }
                if (!attachedToNonTop && explicitlyTop) {
                    examples.add(Map.of("property", op.getIRI().toString(),
                            "kind", "object_property",
                            "attached_to", "owl:topObjectProperty"));
                }
            }
        }
        if (hasNonTopDataSuper) {
            for (OWLDataProperty dp : dps) {
                if (dp.isBuiltIn() || examples.size() >= cap) continue;
                boolean attachedToNonTop = false;
                boolean explicitlyTop = false;
                for (OWLOntology ont : closure) {
                    for (OWLSubDataPropertyOfAxiom ax : ont.getDataSubPropertyAxiomsForSubProperty(dp)) {
                        if (ax.getSuperProperty().isOWLTopDataProperty()) {
                            explicitlyTop = true;
                        } else {
                            attachedToNonTop = true;
                        }
                    }
                }
                if (!attachedToNonTop && explicitlyTop) {
                    examples.add(Map.of("property", dp.getIRI().toString(),
                            "kind", "data_property",
                            "attached_to", "owl:topDataProperty"));
                }
            }
        }
        return smellCheck("top_property_attachment", "warn",
                "Owned property attaches directly to owl:topObjectProperty/topDataProperty while sibling properties use upper-ontology super-properties.",
                examples);
    }

    /**
     * 7. {@code near_duplicate_concepts}: bounded lexical, token-Jaccard, and Levenshtein-distance
     * detector across owned labels for typos and overlapping concept candidates.
     */
    private static Map<String, Object> checkNearDuplicateConcepts(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        record LabeledCls(OWLClass cls, String label, String norm, Set<String> tokens) {}
        List<LabeledCls> items = new ArrayList<>();
        Set<IRI> seen = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || !seen.add(cls.getIRI())) continue;
                String lbl = HeadlessEntitySupport.preferredLabel(cls, closure);
                if (lbl == null || lbl.isBlank()) {
                    lbl = cls.getIRI().getShortForm();
                }
                String lower = lbl.toLowerCase(Locale.ROOT).trim();
                String norm = lower.replaceAll("[^a-z0-9]", "");
                Set<String> tokens = new LinkedHashSet<>();
                for (String t : lower.split("[^a-z0-9]+")) {
                    if (!t.isEmpty()) tokens.add(t);
                }
                if (!norm.isEmpty()) {
                    items.add(new LabeledCls(cls, lbl, norm, tokens));
                }
                if (items.size() >= 600) break;
            }
            if (items.size() >= 600) break;
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (int i = 0; i < items.size() && examples.size() < cap; i++) {
            LabeledCls a = items.get(i);
            for (int j = i + 1; j < items.size() && examples.size() < cap; j++) {
                LabeledCls b = items.get(j);
                boolean exactNorm = a.norm().equals(b.norm());
                int dist = (!exactNorm && Math.abs(a.norm().length() - b.norm().length()) <= 2
                        && a.norm().length() >= 6)
                        ? levenshtein(a.norm(), b.norm(), 2) : 99;
                double jaccard = jaccard(a.tokens(), b.tokens());
                if (exactNorm || dist <= 2 || (jaccard >= 0.75 && a.tokens().size() >= 2)) {
                    examples.add(Map.of(
                            "classes", List.of(a.cls().getIRI().toString(), b.cls().getIRI().toString()),
                            "labels", List.of(a.label(), b.label()),
                            "reason", exactNorm ? "normalized_label_collision"
                                    : (dist <= 2 ? "edit_distance_" + dist : "high_token_overlap")));
                }
            }
        }
        return smellCheck("near_duplicate_concepts", "warn",
                "Distinct classes have identical normalized labels, near-typo edit distance, or high token overlap.",
                examples);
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
     * 8. {@code unformalized_definition_mention}: classes whose natural-language definition mentions
     * existing ontology class/property labels or relational cues while carrying zero property restrictions.
     */
    private static Map<String, Object> checkUnformalizedDefinitionMention(Set<OWLOntology> scope,
            Set<OWLOntology> closure, int cap) {
        Set<String> termLabels = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLClass c : ont.getClassesInSignature()) {
                if (c.isBuiltIn()) continue;
                String lbl = HeadlessEntitySupport.preferredLabel(c, closure);
                if (lbl != null && lbl.trim().length() >= 4) {
                    termLabels.add(lbl.trim().toLowerCase(Locale.ROOT));
                }
                if (termLabels.size() >= 1000) break;
            }
            if (termLabels.size() >= 1000) break;
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn() || examples.size() >= cap) continue;
                String def = HeadlessEntitySupport.compactDefinition(cls, closure);
                if (def == null) continue;
                String lower = def.toLowerCase(Locale.ROOT);
                boolean hasRestriction = false;
                for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, scope)) {
                    if (sup.isAnonymous()) {
                        hasRestriction = true;
                        break;
                    }
                }
                for (OWLClassExpression eq : EntitySearcher.getEquivalentClasses(cls, scope)) {
                    if (eq.isAnonymous()) {
                        hasRestriction = true;
                        break;
                    }
                }
                if (hasRestriction) continue;
                String ownLabel = HeadlessEntitySupport.preferredLabel(cls, closure);
                String ownLower = ownLabel == null ? "" : ownLabel.trim().toLowerCase(Locale.ROOT);
                List<String> mentioned = new ArrayList<>();
                for (String lbl : termLabels) {
                    if (!lbl.equals(ownLower) && lower.contains(lbl)) {
                        mentioned.add(lbl);
                        if (mentioned.size() >= 5) break;
                    }
                }
                boolean hasCue = !mentioned.isEmpty() || lower.contains("has part")
                        || lower.contains("part of") || lower.contains("participates in")
                        || lower.contains("uses ") || lower.contains("produces ");
                if (hasCue) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("class", cls.getIRI().toString());
                    row.put("definition", def);
                    if (!mentioned.isEmpty()) {
                        row.put("mentioned_labels", mentioned);
                    }
                    examples.add(row);
                }
            }
        }
        return smellCheck("unformalized_definition_mention", "warn",
                "Natural-language definition mentions ontology terms or relational cues without formal property restrictions.",
                examples);
    }
}
