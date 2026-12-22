package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataAllValuesFrom;
import org.semanticweb.owlapi.model.OWLDataExactCardinality;
import org.semanticweb.owlapi.model.OWLDataMaxCardinality;
import org.semanticweb.owlapi.model.OWLDataMinCardinality;
import org.semanticweb.owlapi.model.OWLDataSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectMaxCardinality;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;

/**
 * Extracts recurring structural modeling patterns (restriction templates, twin-class patterns,
 * sibling coverage ratios, and relation signatures) from an OWL ontology or imports closure.
 */
public final class ModelingPatternExtractor {

    private static final int MAX_PATTERNS = 50;
    private static final int MAX_FILLER_DEPTH = 2;

    private record PatternKey(String parentIri, String propertyIri, String quantifier, String fillerIri) {
    }

    private record VariableFillerKey(String parentIri, String propertyIri, String quantifier) {
    }

    private record TwinKey(String sourceParentIri, String propertyIri, String targetParentIri) {
    }

    private record CompositeProfileKey(String parentIri, List<String> logicalSkeleton,
            List<String> annotationProperties) {
    }

    private ModelingPatternExtractor() {
    }

    public static Map<String, Object> extract(OWLOntology active, boolean includeImports) {
        if (active == null) {
            return Map.of(
                    "restriction_patterns", List.of(),
                    "variable_filler_patterns", List.of(),
                    "composite_class_profiles", List.of(),
                    "twin_patterns", List.of(),
                    "relation_signatures", List.of());
        }
        Set<OWLOntology> scope = includeImports ? active.getImportsClosure() : Set.of(active);
        Set<OWLOntology> closure = active.getImportsClosure();

        Map<String, String> parentByClass = new LinkedHashMap<>();
        Map<String, Set<String>> siblingsByParent = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn()) {
                    continue;
                }
                String clsIri = cls.getIRI().toString();
                if (!parentByClass.containsKey(clsIri)) {
                    String parentIri = findNamedParent(cls, scope);
                    parentByClass.put(clsIri, parentIri);
                    if (parentIri != null) {
                        siblingsByParent.computeIfAbsent(parentIri, ignored -> new LinkedHashSet<>())
                                .add(clsIri);
                    }
                }
            }
        }

        Map<PatternKey, Set<String>> patternClasses = new LinkedHashMap<>();
        Map<VariableFillerKey, Set<String>> varFillerSubjects = new LinkedHashMap<>();
        Map<VariableFillerKey, Set<String>> varFillerFillers = new LinkedHashMap<>();
        Map<VariableFillerKey, Set<String>> varFillerExamples = new LinkedHashMap<>();
        Map<String, Set<String>> logicalSkeletonByClass = new LinkedHashMap<>();
        Map<TwinKey, Set<String>> twinSubjects = new LinkedHashMap<>();
        Map<TwinKey, Set<String>> twinExamples = new LinkedHashMap<>();

        for (OWLOntology ont : scope) {
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (ax.getSubClass().isAnonymous()) {
                    continue;
                }
                OWLClass sub = ax.getSubClass().asOWLClass();
                String subIri = sub.getIRI().toString();
                String parentIri = parentByClass.get(subIri);
                collectRestrictionPatterns(subIri, parentIri, ax.getSuperClass(), 0,
                        scope, closure, parentByClass, patternClasses, varFillerSubjects,
                        varFillerFillers, varFillerExamples, logicalSkeletonByClass,
                        "subclass", twinSubjects, twinExamples);
            }
            for (OWLEquivalentClassesAxiom ax : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                List<OWLClassExpression> exprs = ax.getClassExpressionsAsList();
                for (OWLClassExpression lhs : exprs) {
                    if (lhs.isAnonymous()) {
                        continue;
                    }
                    OWLClass sub = lhs.asOWLClass();
                    String subIri = sub.getIRI().toString();
                    String parentIri = parentByClass.get(subIri);
                    for (OWLClassExpression rhs : exprs) {
                        if (!rhs.equals(lhs)) {
                            collectRestrictionPatterns(subIri, parentIri, rhs, 0,
                                    scope, closure, parentByClass, patternClasses, varFillerSubjects,
                                    varFillerFillers, varFillerExamples, logicalSkeletonByClass,
                                    "equivalent", twinSubjects, twinExamples);
                        }
                    }
                }
            }
        }

        List<Map<String, Object>> restrictionPatterns = patternClasses.entrySet().stream()
                .filter(e -> e.getValue().size() >= 2)
                .sorted(Comparator.<Map.Entry<PatternKey, Set<String>>>comparingInt(
                                e -> e.getValue().size()).reversed()
                        .thenComparing(e -> e.getKey().propertyIri())
                        .thenComparing(e -> e.getKey().fillerIri()))
                .limit(MAX_PATTERNS)
                .map(e -> {
                    String parentIri = e.getKey().parentIri();
                    int covered = e.getValue().size();
                    Map<String, Object> m = new LinkedHashMap<>();
                    if (parentIri != null) {
                        m.put("parent_iri", parentIri);
                        int totalSiblings = siblingsByParent
                                .getOrDefault(parentIri, Set.of()).size();
                        m.put("covered_siblings", covered);
                        m.put("total_siblings", totalSiblings);
                        if (totalSiblings > 0) {
                            m.put("coverage_ratio", round4((double) covered / totalSiblings));
                        }
                    }
                    m.put("property_iri", e.getKey().propertyIri());
                    m.put("quantifier", e.getKey().quantifier());
                    m.put("filler_iri", e.getKey().fillerIri());
                    m.put("support_count", covered);
                    m.put("example_classes", e.getValue().stream().limit(5).toList());
                    return m;
                })
                .toList();

        List<Map<String, Object>> twinPatterns = twinSubjects.entrySet().stream()
                .filter(e -> e.getValue().size() >= 2)
                .sorted(Comparator.<Map.Entry<TwinKey, Set<String>>>comparingInt(
                                e -> e.getValue().size()).reversed()
                        .thenComparing(e -> e.getKey().sourceParentIri())
                        .thenComparing(e -> e.getKey().propertyIri())
                        .thenComparing(e -> e.getKey().targetParentIri()))
                .limit(MAX_PATTERNS)
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("source_parent_iri", e.getKey().sourceParentIri());
                    m.put("property_iri", e.getKey().propertyIri());
                    m.put("target_parent_iri", e.getKey().targetParentIri());
                    m.put("support_count", e.getValue().size());
                    m.put("example_pairs", twinExamples.getOrDefault(e.getKey(), Set.of())
                            .stream().limit(5).toList());
                    return m;
                })
                .toList();

        List<Map<String, Object>> variableFillerPatterns = varFillerSubjects.entrySet().stream()
                .filter(e -> e.getValue().size() >= 2
                        && varFillerFillers.getOrDefault(e.getKey(), Set.of()).size() >= 2)
                .sorted(Comparator.<Map.Entry<VariableFillerKey, Set<String>>>comparingInt(
                                e -> e.getValue().size()).reversed()
                        .thenComparing(e -> e.getKey().propertyIri())
                        .thenComparing(e -> e.getKey().quantifier()))
                .limit(MAX_PATTERNS)
                .map(e -> {
                    String parentIri = e.getKey().parentIri();
                    int covered = e.getValue().size();
                    Set<String> fillers = varFillerFillers.getOrDefault(e.getKey(), Set.of());
                    Set<String> fillerParents = new LinkedHashSet<>();
                    for (String f : fillers) {
                        String fp = parentByClass.get(f);
                        if (fp != null) fillerParents.add(fp);
                    }
                    Map<String, Object> m = new LinkedHashMap<>();
                    if (parentIri != null) {
                        m.put("parent_iri", parentIri);
                        int totalSiblings = siblingsByParent.getOrDefault(parentIri, Set.of()).size();
                        m.put("covered_siblings", covered);
                        m.put("total_siblings", totalSiblings);
                        if (totalSiblings > 0) {
                            m.put("coverage_ratio", round4((double) covered / totalSiblings));
                        }
                    }
                    m.put("property_iri", e.getKey().propertyIri());
                    m.put("quantifier", e.getKey().quantifier());
                    m.put("distinct_filler_count", fillers.size());
                    if (!fillerParents.isEmpty()) {
                        m.put("filler_common_parents", fillerParents.stream().sorted().limit(5).toList());
                    }
                    m.put("support_count", covered);
                    m.put("example_pairs", varFillerExamples.getOrDefault(e.getKey(), Set.of())
                            .stream().limit(5).toList());
                    return m;
                })
                .toList();

        List<Map<String, Object>> compositeProfiles = buildCompositeClassProfiles(
                scope, parentByClass, siblingsByParent, logicalSkeletonByClass);

        List<Map<String, Object>> relationSignatures = buildRelationSignatures(scope, closure);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("restriction_patterns", restrictionPatterns);
        out.put("variable_filler_patterns", variableFillerPatterns);
        out.put("composite_class_profiles", compositeProfiles);
        out.put("twin_patterns", twinPatterns);
        out.put("relation_signatures", relationSignatures);
        return out;
    }

    private static List<Map<String, Object>> buildCompositeClassProfiles(
            Set<OWLOntology> scope,
            Map<String, String> parentByClass,
            Map<String, Set<String>> siblingsByParent,
            Map<String, Set<String>> logicalSkeletonByClass) {
        Map<String, Set<String>> annPropsByClass = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLClass cls : ont.getClassesInSignature()) {
                if (cls.isBuiltIn()) continue;
                String iri = cls.getIRI().toString();
                Set<String> props = annPropsByClass.computeIfAbsent(iri, k -> new LinkedHashSet<>());
                for (org.semanticweb.owlapi.model.OWLAnnotation ann : EntitySearcher.getAnnotations(cls, ont)) {
                    props.add(ann.getProperty().getIRI().toString());
                }
            }
        }
        Map<CompositeProfileKey, Set<String>> clusters = new LinkedHashMap<>();
        for (String clsIri : parentByClass.keySet()) {
            String parentIri = parentByClass.get(clsIri);
            List<String> logic = logicalSkeletonByClass.getOrDefault(clsIri, Set.of())
                    .stream().sorted().toList();
            List<String> anns = annPropsByClass.getOrDefault(clsIri, Set.of())
                    .stream().sorted().toList();
            if (parentIri == null && logic.isEmpty() && anns.isEmpty()) {
                continue;
            }
            CompositeProfileKey key = new CompositeProfileKey(parentIri, logic, anns);
            clusters.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(clsIri);
        }
        return clusters.entrySet().stream()
                .filter(e -> e.getValue().size() >= 2)
                .sorted(Comparator.<Map.Entry<CompositeProfileKey, Set<String>>>comparingInt(
                                e -> e.getValue().size()).reversed()
                        .thenComparing(e -> e.getKey().logicalSkeleton().size(), Comparator.reverseOrder())
                        .thenComparing(e -> String.valueOf(e.getKey().parentIri())))
                .limit(MAX_PATTERNS)
                .map(e -> {
                    CompositeProfileKey k = e.getKey();
                    int covered = e.getValue().size();
                    Map<String, Object> m = new LinkedHashMap<>();
                    if (k.parentIri() != null) {
                        m.put("parent_iri", k.parentIri());
                        int totalSiblings = siblingsByParent.getOrDefault(k.parentIri(), Set.of()).size();
                        m.put("total_siblings", totalSiblings);
                        if (totalSiblings > 0) {
                            m.put("coverage_ratio", round4((double) covered / totalSiblings));
                        }
                    }
                    m.put("logical_skeleton", k.logicalSkeleton());
                    m.put("annotation_properties", k.annotationProperties());
                    m.put("support_count", covered);
                    m.put("example_classes", e.getValue().stream().limit(5).toList());
                    return m;
                })
                .toList();
    }

    private static List<Map<String, Object>> buildRelationSignatures(Set<OWLOntology> scope,
            Set<OWLOntology> closure) {
        List<Map<String, Object>> relationSignatures = new ArrayList<>();
        Set<OWLObjectProperty> seenProps = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            seenProps.addAll(ont.getObjectPropertiesInSignature());
        }
        for (OWLObjectProperty op : seenProps) {
            if (op.isBuiltIn() || relationSignatures.size() >= MAX_PATTERNS) {
                continue;
            }
            Set<OWLClassExpression> domExprs = new LinkedHashSet<>(EntitySearcher.getDomains(op, scope));
            Set<OWLClassExpression> rngExprs = new LinkedHashSet<>(EntitySearcher.getRanges(op, scope));
            List<String> domains = domExprs.stream()
                    .map(d -> classExprKey(d, closure))
                    .distinct().sorted().toList();
            List<String> ranges = rngExprs.stream()
                    .map(r -> classExprKey(r, closure))
                    .distinct().sorted().toList();
            List<String> characteristics = propertyCharacteristics(op, scope);
            OWLObjectProperty inverseProp = findNamedInverse(op, scope);

            if (!domains.isEmpty() || !ranges.isEmpty()
                    || inverseProp != null || !characteristics.isEmpty()) {
                Map<String, Object> sig = new LinkedHashMap<>();
                sig.put("property_iri", op.getIRI().toString());
                String label = HeadlessEntitySupport.preferredLabel(op, closure);
                if (label != null) {
                    sig.put("label", label);
                }
                sig.put("domains", domains);
                sig.put("ranges", ranges);
                if (!characteristics.isEmpty()) {
                    sig.put("characteristics", characteristics);
                }
                if (inverseProp != null) {
                    sig.put("inverse_property", inverseProp.getIRI().toString());
                    Set<OWLClassExpression> invDom = new LinkedHashSet<>(
                            EntitySearcher.getDomains(inverseProp, scope));
                    Set<OWLClassExpression> invRng = new LinkedHashSet<>(
                            EntitySearcher.getRanges(inverseProp, scope));
                    if (!domExprs.isEmpty() || !rngExprs.isEmpty()
                            || !invDom.isEmpty() || !invRng.isEmpty()) {
                        boolean symmetric = domExprs.equals(invRng) && rngExprs.equals(invDom);
                        sig.put("inverse_symmetry_note",
                                symmetric ? "symmetric_domain_range" : "asymmetric_domain_range");
                    }
                }
                relationSignatures.add(sig);
            }
        }
        return relationSignatures;
    }

    private static List<String> propertyCharacteristics(OWLObjectProperty op, Set<OWLOntology> scope) {
        List<String> list = new ArrayList<>();
        if (EntitySearcher.isFunctional(op, scope)) list.add("functional");
        if (EntitySearcher.isInverseFunctional(op, scope)) list.add("inverse_functional");
        if (EntitySearcher.isTransitive(op, scope)) list.add("transitive");
        if (EntitySearcher.isSymmetric(op, scope)) list.add("symmetric");
        if (EntitySearcher.isAsymmetric(op, scope)) list.add("asymmetric");
        if (EntitySearcher.isReflexive(op, scope)) list.add("reflexive");
        if (EntitySearcher.isIrreflexive(op, scope)) list.add("irreflexive");
        return list;
    }

    private static OWLObjectProperty findNamedInverse(OWLObjectProperty op, Set<OWLOntology> scope) {
        for (OWLObjectPropertyExpression inv : EntitySearcher.getInverses(op, scope)) {
            if (!inv.isAnonymous()) {
                return inv.asOWLObjectProperty();
            }
        }
        return null;
    }

    private static String findNamedParent(OWLClass sub, Set<OWLOntology> scope) {
        for (OWLClassExpression sup : EntitySearcher.getSuperClasses(sub, scope)) {
            if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                return sup.asOWLClass().getIRI().toString();
            }
        }
        return null;
    }

    private static void collectRestrictionPatterns(String subIri, String parentIri,
            OWLClassExpression expr, int depth, Set<OWLOntology> scope, Set<OWLOntology> closure,
            Map<String, String> parentByClass, Map<PatternKey, Set<String>> out,
            Map<VariableFillerKey, Set<String>> varFillerSubjects,
            Map<VariableFillerKey, Set<String>> varFillerFillers,
            Map<VariableFillerKey, Set<String>> varFillerExamples,
            Map<String, Set<String>> logicalSkeletonByClass,
            String axiomKind,
            Map<TwinKey, Set<String>> twinSubjects, Map<TwinKey, Set<String>> twinExamples) {
        if (expr == null || depth > MAX_FILLER_DEPTH) {
            return;
        }
        for (OWLClassExpression conjunct : expr.asConjunctSet()) {
            if (conjunct instanceof OWLObjectIntersectionOf and) {
                for (OWLClassExpression op : and.getOperands()) {
                    collectRestrictionPatterns(subIri, parentIri, op, depth + 1,
                            scope, closure, parentByClass, out, varFillerSubjects,
                            varFillerFillers, varFillerExamples, logicalSkeletonByClass,
                            axiomKind, twinSubjects, twinExamples);
                }
            } else if (conjunct instanceof OWLObjectSomeValuesFrom sv) {
                recordObjectRestriction(subIri, parentIri, sv.getProperty(), "some",
                        sv.getFiller(), depth, closure, parentByClass, out,
                        varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind, twinSubjects, twinExamples);
            } else if (conjunct instanceof OWLObjectAllValuesFrom av) {
                recordObjectRestriction(subIri, parentIri, av.getProperty(), "only",
                        av.getFiller(), depth, closure, parentByClass, out,
                        varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind, twinSubjects, twinExamples);
            } else if (conjunct instanceof OWLObjectMinCardinality mc) {
                recordObjectRestriction(subIri, parentIri, mc.getProperty(),
                        "min_" + mc.getCardinality(), mc.getFiller(), depth, closure,
                        parentByClass, out, varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind, twinSubjects, twinExamples);
            } else if (conjunct instanceof OWLObjectMaxCardinality mc) {
                recordObjectRestriction(subIri, parentIri, mc.getProperty(),
                        "max_" + mc.getCardinality(), mc.getFiller(), depth, closure,
                        parentByClass, out, varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind, twinSubjects, twinExamples);
            } else if (conjunct instanceof OWLObjectExactCardinality ec) {
                recordObjectRestriction(subIri, parentIri, ec.getProperty(),
                        "exact_" + ec.getCardinality(), ec.getFiller(), depth, closure,
                        parentByClass, out, varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind, twinSubjects, twinExamples);
            } else if (conjunct instanceof OWLDataSomeValuesFrom dsv
                    && !dsv.getProperty().isAnonymous()) {
                recordDataRestriction(subIri, parentIri,
                        dsv.getProperty().asOWLDataProperty().getIRI().toString(),
                        "data_some", HeadlessEntitySupport.renderObject(dsv.getFiller(), closure),
                        out, varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind);
            } else if (conjunct instanceof OWLDataAllValuesFrom dav
                    && !dav.getProperty().isAnonymous()) {
                recordDataRestriction(subIri, parentIri,
                        dav.getProperty().asOWLDataProperty().getIRI().toString(),
                        "data_only", HeadlessEntitySupport.renderObject(dav.getFiller(), closure),
                        out, varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind);
            } else if (conjunct instanceof OWLDataMinCardinality dmc
                    && !dmc.getProperty().isAnonymous()) {
                recordDataRestriction(subIri, parentIri,
                        dmc.getProperty().asOWLDataProperty().getIRI().toString(),
                        "data_min_" + dmc.getCardinality(),
                        HeadlessEntitySupport.renderObject(dmc.getFiller(), closure),
                        out, varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind);
            } else if (conjunct instanceof OWLDataMaxCardinality dmc
                    && !dmc.getProperty().isAnonymous()) {
                recordDataRestriction(subIri, parentIri,
                        dmc.getProperty().asOWLDataProperty().getIRI().toString(),
                        "data_max_" + dmc.getCardinality(),
                        HeadlessEntitySupport.renderObject(dmc.getFiller(), closure),
                        out, varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind);
            } else if (conjunct instanceof OWLDataExactCardinality dec
                    && !dec.getProperty().isAnonymous()) {
                recordDataRestriction(subIri, parentIri,
                        dec.getProperty().asOWLDataProperty().getIRI().toString(),
                        "data_exact_" + dec.getCardinality(),
                        HeadlessEntitySupport.renderObject(dec.getFiller(), closure),
                        out, varFillerSubjects, varFillerFillers, varFillerExamples,
                        logicalSkeletonByClass, axiomKind);
            }
        }
    }

    private static void recordDataRestriction(String subIri, String parentIri, String propIri,
            String quantifier, String fillerKey, Map<PatternKey, Set<String>> out,
            Map<VariableFillerKey, Set<String>> varFillerSubjects,
            Map<VariableFillerKey, Set<String>> varFillerFillers,
            Map<VariableFillerKey, Set<String>> varFillerExamples,
            Map<String, Set<String>> logicalSkeletonByClass,
            String axiomKind) {
        PatternKey key = new PatternKey(parentIri, propIri, quantifier, fillerKey);
        out.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(subIri);
        VariableFillerKey vfk = new VariableFillerKey(parentIri, propIri, quantifier);
        varFillerSubjects.computeIfAbsent(vfk, ignored -> new LinkedHashSet<>()).add(subIri);
        varFillerFillers.computeIfAbsent(vfk, ignored -> new LinkedHashSet<>()).add(fillerKey);
        varFillerExamples.computeIfAbsent(vfk, ignored -> new LinkedHashSet<>()).add(subIri + " -> " + fillerKey);
        logicalSkeletonByClass.computeIfAbsent(subIri, ignored -> new LinkedHashSet<>())
                .add(axiomKind + ":" + propIri + ":" + quantifier);
    }

    private static void recordObjectRestriction(String subIri, String parentIri,
            OWLObjectPropertyExpression prop, String quantifier, OWLClassExpression filler,
            int depth, Set<OWLOntology> closure, Map<String, String> parentByClass,
            Map<PatternKey, Set<String>> out,
            Map<VariableFillerKey, Set<String>> varFillerSubjects,
            Map<VariableFillerKey, Set<String>> varFillerFillers,
            Map<VariableFillerKey, Set<String>> varFillerExamples,
            Map<String, Set<String>> logicalSkeletonByClass,
            String axiomKind,
            Map<TwinKey, Set<String>> twinSubjects,
            Map<TwinKey, Set<String>> twinExamples) {
        if (filler.isAnonymous() && depth >= MAX_FILLER_DEPTH) {
            return;
        }
        String propKey = objectPropKey(prop);
        String fillerKey = classExprKey(filler, closure);
        PatternKey key = new PatternKey(parentIri, propKey, quantifier, fillerKey);
        out.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(subIri);

        VariableFillerKey vfk = new VariableFillerKey(parentIri, propKey, quantifier);
        varFillerSubjects.computeIfAbsent(vfk, ignored -> new LinkedHashSet<>()).add(subIri);
        varFillerFillers.computeIfAbsent(vfk, ignored -> new LinkedHashSet<>()).add(fillerKey);
        varFillerExamples.computeIfAbsent(vfk, ignored -> new LinkedHashSet<>())
                .add(subIri + " -> " + fillerKey);
        logicalSkeletonByClass.computeIfAbsent(subIri, ignored -> new LinkedHashSet<>())
                .add(axiomKind + ":" + propKey + ":" + quantifier);

        if (parentIri != null && !filler.isAnonymous()) {
            String targetIri = filler.asOWLClass().getIRI().toString();
            String targetParent = parentByClass.get(targetIri);
            if (targetParent != null) {
                TwinKey tk = new TwinKey(parentIri, propKey, targetParent);
                twinSubjects.computeIfAbsent(tk, ignored -> new LinkedHashSet<>()).add(subIri);
                twinExamples.computeIfAbsent(tk, ignored -> new LinkedHashSet<>())
                        .add(subIri + " -> " + targetIri);
            }
        }
    }

    private static String objectPropKey(OWLObjectPropertyExpression prop) {
        return prop.isAnonymous()
                ? "inverse(" + prop.getNamedProperty().getIRI() + ")"
                : prop.asOWLObjectProperty().getIRI().toString();
    }

    private static String classExprKey(OWLClassExpression expr, Set<OWLOntology> closure) {
        return !expr.isAnonymous()
                ? expr.asOWLClass().getIRI().toString()
                : HeadlessEntitySupport.renderObject(expr, closure);
    }

    private static double round4(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }
}
