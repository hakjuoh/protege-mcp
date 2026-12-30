package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLAsymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataExactCardinality;
import org.semanticweb.owlapi.model.OWLDataMaxCardinality;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointDataPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalDataPropertyAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLHasKeyAxiom;
import org.semanticweb.owlapi.model.OWLInverseFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLIrreflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLObjectComplementOf;
import org.semanticweb.owlapi.model.OWLObjectExactCardinality;
import org.semanticweb.owlapi.model.OWLObjectMaxCardinality;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Deterministic axiom-level TBox and RBox verification coverage audit comparing owned logical
 * axioms against competency questions, SHACL shapes, positive test suites, and negative conflict
 * suites.
 */
final class TboxAxiomCoverageAnalyzer {

    private static final int MAX_ENTITIES_PER_AXIOM = 32;
    private static final int MAX_MANCHESTER_LENGTH = 4096;

    private static final Set<AxiomType<?>> EXCLUDED_NON_TBOX = Set.of(
            AxiomType.CLASS_ASSERTION,
            AxiomType.OBJECT_PROPERTY_ASSERTION,
            AxiomType.DATA_PROPERTY_ASSERTION,
            AxiomType.NEGATIVE_OBJECT_PROPERTY_ASSERTION,
            AxiomType.NEGATIVE_DATA_PROPERTY_ASSERTION,
            AxiomType.SAME_INDIVIDUAL,
            AxiomType.DIFFERENT_INDIVIDUALS,
            AxiomType.SWRL_RULE,
            AxiomType.DATATYPE_DEFINITION);

    private enum Category {
        DEFINED_CLASS,
        NEGATIVE_CONSTRAINT,
        SCHEMA_AXIOM
    }

    private record AxiomEntry(
            OWLAxiom axiom,
            String axiomType,
            String manchester,
            Category category,
            List<OWLEntity> ownedEntities) {
    }

    record Result(
            int totalTboxAxioms,
            int coveredTboxAxioms,
            double tboxAxiomCoverageRatio,
            int definedClassTotal,
            int definedClassCovered,
            int negativeConstraintTotal,
            int negativeConstraintCovered,
            int schemaAxiomsTotal,
            int schemaAxiomsCovered,
            List<Map<String, Object>> byAxiomType,
            List<Map<String, Object>> untestedDefinedClasses,
            boolean untestedDefinedClassesTruncated,
            List<Map<String, Object>> untestedNegativeConstraints,
            boolean untestedNegativeConstraintsTruncated) {

        void appendToSummary(Map<String, Object> summary) {
            summary.put("total_tbox_axioms", totalTboxAxioms);
            summary.put("covered_tbox_axioms", coveredTboxAxioms);
            summary.put("tbox_axiom_coverage_ratio", tboxAxiomCoverageRatio);
            summary.put("defined_class_axioms_total", definedClassTotal);
            summary.put("defined_class_axioms_covered", definedClassCovered);
            summary.put("negative_constraint_axioms_total", negativeConstraintTotal);
            summary.put("negative_constraint_axioms_covered", negativeConstraintCovered);
            summary.put("schema_axioms_total", schemaAxiomsTotal);
            summary.put("schema_axioms_covered", schemaAxiomsCovered);
        }

        Map<String, Object> toAxiomCoverageMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("by_axiom_type", byAxiomType);
            out.put("untested_defined_classes", untestedDefinedClasses);
            if (untestedDefinedClassesTruncated) {
                out.put("untested_defined_classes_truncated", true);
            }
            out.put("untested_negative_constraints", untestedNegativeConstraints);
            if (untestedNegativeConstraintsTruncated) {
                out.put("untested_negative_constraints_truncated", true);
            }
            return out;
        }

        boolean hasReviewGaps() {
            return !untestedDefinedClasses.isEmpty() || !untestedNegativeConstraints.isEmpty();
        }
    }

    private TboxAxiomCoverageAnalyzer() {
    }

    static Result analyze(
            Set<OWLOntology> scope,
            Set<OWLOntology> closure,
            Map<String, OWLEntity> ownedByIri,
            Map<String, Set<String>> cqHits,
            Map<String, Set<String>> shaclHits,
            Map<String, Set<String>> testSuiteHits,
            Map<String, Set<String>> conflictSuiteHits,
            int sampleCap) {
        Set<OWLAxiom> uniqueAxioms = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            for (OWLAxiom ax : ont.getLogicalAxioms()) {
                if (!EXCLUDED_NON_TBOX.contains(ax.getAxiomType())) {
                    uniqueAxioms.add(ax);
                }
            }
        }

        List<AxiomEntry> entries = new ArrayList<>();
        for (OWLAxiom ax : uniqueAxioms) {
            List<OWLEntity> owned = ownedEntitiesIn(ax, ownedByIri);
            if (owned.isEmpty()) {
                continue;
            }
            Category category = classify(ax, ownedByIri);
            String rendered = renderBounded(ax, closure);
            entries.add(new AxiomEntry(ax, ax.getAxiomType().getName(), rendered, category, owned));
        }
        entries.sort(Comparator.comparing(AxiomEntry::axiomType).thenComparing(AxiomEntry::manchester));

        Map<String, int[]> countsByType = new TreeMap<>();
        int total = entries.size();
        int coveredTotal = 0;
        int definedTotal = 0;
        int definedCovered = 0;
        int negativeTotal = 0;
        int negativeCovered = 0;
        int schemaTotal = 0;
        int schemaCovered = 0;

        List<Map<String, Object>> untestedDefined = new ArrayList<>();
        int untestedDefinedTotal = 0;
        List<Map<String, Object>> untestedNegative = new ArrayList<>();
        int untestedNegativeTotal = 0;

        for (AxiomEntry entry : entries) {
            boolean covered = isCovered(entry, ownedByIri, cqHits, shaclHits, testSuiteHits, conflictSuiteHits);
            int[] pair = countsByType.computeIfAbsent(entry.axiomType(), ignored -> new int[2]);
            pair[0]++;
            if (covered) {
                pair[1]++;
                coveredTotal++;
            }
            switch (entry.category()) {
                case DEFINED_CLASS -> {
                    definedTotal++;
                    if (covered) {
                        definedCovered++;
                    } else {
                        untestedDefinedTotal++;
                        if (untestedDefined.size() < sampleCap) {
                            untestedDefined.add(axiomGapRow(entry, closure));
                        }
                    }
                }
                case NEGATIVE_CONSTRAINT -> {
                    negativeTotal++;
                    if (covered) {
                        negativeCovered++;
                    } else {
                        untestedNegativeTotal++;
                        if (untestedNegative.size() < sampleCap) {
                            untestedNegative.add(axiomGapRow(entry, closure));
                        }
                    }
                }
                case SCHEMA_AXIOM -> {
                    schemaTotal++;
                    if (covered) {
                        schemaCovered++;
                    }
                }
            }
        }

        List<Map<String, Object>> byType = new ArrayList<>(countsByType.size());
        for (Map.Entry<String, int[]> e : countsByType.entrySet()) {
            int typeTotal = e.getValue()[0];
            int typeCovered = e.getValue()[1];
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("axiom_type", e.getKey());
            row.put("total", typeTotal);
            row.put("covered", typeCovered);
            row.put("coverage_ratio", round4(typeTotal == 0 ? 1.0 : (double) typeCovered / typeTotal));
            byType.add(row);
        }

        double ratio = round4(total == 0 ? 1.0 : (double) coveredTotal / total);
        return new Result(
                total, coveredTotal, ratio,
                definedTotal, definedCovered,
                negativeTotal, negativeCovered,
                schemaTotal, schemaCovered,
                byType,
                untestedDefined, untestedDefinedTotal > untestedDefined.size(),
                untestedNegative, untestedNegativeTotal > untestedNegative.size());
    }

    private static List<OWLEntity> ownedEntitiesIn(OWLAxiom ax, Map<String, OWLEntity> ownedByIri) {
        List<OWLEntity> owned = new ArrayList<>();
        for (OWLEntity entity : ax.getSignature()) {
            if (!entity.isBuiltIn() && ownedByIri.containsKey(entity.getIRI().toString())) {
                owned.add(entity);
            }
        }
        owned.sort(Comparator.comparing(e -> e.getIRI().toString()));
        return owned;
    }

    private static Category classify(OWLAxiom ax, Map<String, OWLEntity> ownedByIri) {
        if (ax instanceof OWLEquivalentClassesAxiom eq) {
            boolean hasOwnedNamedClass = eq.getClassExpressions().stream()
                    .anyMatch(ce -> !ce.isAnonymous()
                            && ownedByIri.containsKey(ce.asOWLClass().getIRI().toString()));
            if (hasOwnedNamedClass && eq.getClassExpressions().size() >= 2) {
                return Category.DEFINED_CLASS;
            }
        }
        if (ax instanceof OWLDisjointClassesAxiom
                || ax instanceof OWLDisjointUnionAxiom
                || ax instanceof OWLDisjointObjectPropertiesAxiom
                || ax instanceof OWLDisjointDataPropertiesAxiom
                || ax instanceof OWLAsymmetricObjectPropertyAxiom
                || ax instanceof OWLIrreflexiveObjectPropertyAxiom
                || ax instanceof OWLFunctionalObjectPropertyAxiom
                || ax instanceof OWLInverseFunctionalObjectPropertyAxiom
                || ax instanceof OWLFunctionalDataPropertyAxiom
                || ax instanceof OWLHasKeyAxiom) {
            return Category.NEGATIVE_CONSTRAINT;
        }
        if (ax instanceof OWLSubClassOfAxiom sc && containsNegativeRestriction(sc.getSuperClass())) {
            return Category.NEGATIVE_CONSTRAINT;
        }
        return Category.SCHEMA_AXIOM;
    }

    private static boolean containsNegativeRestriction(OWLClassExpression expr) {
        if (expr == null) {
            return false;
        }
        for (OWLClassExpression conjunct : expr.asConjunctSet()) {
            if (conjunct instanceof OWLObjectMaxCardinality
                    || conjunct instanceof OWLObjectExactCardinality
                    || conjunct instanceof OWLDataMaxCardinality
                    || conjunct instanceof OWLDataExactCardinality
                    || conjunct instanceof OWLObjectComplementOf) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCovered(
            AxiomEntry entry,
            Map<String, OWLEntity> ownedByIri,
            Map<String, Set<String>> cqHits,
            Map<String, Set<String>> shaclHits,
            Map<String, Set<String>> testSuiteHits,
            Map<String, Set<String>> conflictSuiteHits) {
        OWLAxiom ax = entry.axiom();
        return switch (entry.category()) {
            case DEFINED_CLASS -> {
                OWLEquivalentClassesAxiom eq = (OWLEquivalentClassesAxiom) ax;
                for (OWLClassExpression ce : eq.getClassExpressions()) {
                    if (!ce.isAnonymous()) {
                        String iri = ce.asOWLClass().getIRI().toString();
                        if (ownedByIri.containsKey(iri)
                                && (hasHits(testSuiteHits, iri) || hasHits(cqHits, iri))) {
                            yield true;
                        }
                    }
                }
                yield false;
            }
            case NEGATIVE_CONSTRAINT -> isNegativeConstraintCovered(
                    ax, entry.ownedEntities(), ownedByIri, shaclHits, conflictSuiteHits);
            case SCHEMA_AXIOM -> {
                for (OWLEntity entity : entry.ownedEntities()) {
                    String iri = entity.getIRI().toString();
                    if (hasHits(cqHits, iri) || hasHits(shaclHits, iri)
                            || hasHits(testSuiteHits, iri) || hasHits(conflictSuiteHits, iri)) {
                        yield true;
                    }
                }
                yield false;
            }
        };
    }

    private static boolean isNegativeConstraintCovered(
            OWLAxiom ax,
            List<OWLEntity> ownedEntities,
            Map<String, OWLEntity> ownedByIri,
            Map<String, Set<String>> shaclHits,
            Map<String, Set<String>> conflictSuiteHits) {
        if (ax instanceof OWLDisjointClassesAxiom dj) {
            List<String> ownedClassIris = dj.getClassExpressions().stream()
                    .filter(ce -> !ce.isAnonymous())
                    .map(ce -> ce.asOWLClass().getIRI().toString())
                    .filter(ownedByIri::containsKey)
                    .distinct()
                    .toList();
            return isPairwiseConflictOrShaclCovered(ownedClassIris, shaclHits, conflictSuiteHits);
        }
        if (ax instanceof OWLDisjointUnionAxiom du) {
            Set<String> iris = new LinkedHashSet<>();
            String parentIri = du.getOWLClass().getIRI().toString();
            if (ownedByIri.containsKey(parentIri)) {
                iris.add(parentIri);
            }
            for (OWLClassExpression ce : du.getClassExpressions()) {
                if (!ce.isAnonymous()) {
                    String iri = ce.asOWLClass().getIRI().toString();
                    if (ownedByIri.containsKey(iri)) {
                        iris.add(iri);
                    }
                }
            }
            return isPairwiseConflictOrShaclCovered(List.copyOf(iris), shaclHits, conflictSuiteHits);
        }
        if (ax instanceof OWLDisjointObjectPropertiesAxiom djo) {
            List<String> iris = djo.getProperties().stream()
                    .filter(p -> !p.isAnonymous())
                    .map(p -> p.asOWLObjectProperty().getIRI().toString())
                    .filter(ownedByIri::containsKey)
                    .distinct()
                    .toList();
            return isPairwiseConflictOrShaclCovered(iris, shaclHits, conflictSuiteHits);
        }
        if (ax instanceof OWLDisjointDataPropertiesAxiom djd) {
            List<String> iris = djd.getProperties().stream()
                    .filter(p -> !p.isAnonymous())
                    .map(p -> p.asOWLDataProperty().getIRI().toString())
                    .filter(ownedByIri::containsKey)
                    .distinct()
                    .toList();
            return isPairwiseConflictOrShaclCovered(iris, shaclHits, conflictSuiteHits);
        }
        for (OWLEntity entity : ownedEntities) {
            String iri = entity.getIRI().toString();
            if (hasHits(conflictSuiteHits, iri) || hasHits(shaclHits, iri)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPairwiseConflictOrShaclCovered(
            List<String> participatingOwnedIris,
            Map<String, Set<String>> shaclHits,
            Map<String, Set<String>> conflictSuiteHits) {
        if (participatingOwnedIris.isEmpty()) {
            return false;
        }
        if (participatingOwnedIris.size() == 1) {
            String only = participatingOwnedIris.get(0);
            return hasHits(conflictSuiteHits, only) || hasHits(shaclHits, only);
        }
        Map<String, Integer> suiteCounts = new LinkedHashMap<>();
        for (String iri : participatingOwnedIris) {
            for (String suiteId : conflictSuiteHits.getOrDefault(iri, Set.of())) {
                int count = suiteCounts.merge(suiteId, 1, Integer::sum);
                if (count >= 2) {
                    return true;
                }
            }
        }
        for (String iri : participatingOwnedIris) {
            if (hasHits(shaclHits, iri)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasHits(Map<String, Set<String>> hits, String iri) {
        Set<String> set = hits.get(iri);
        return set != null && !set.isEmpty();
    }

    private static Map<String, Object> axiomGapRow(AxiomEntry entry, Set<OWLOntology> closure) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("axiom_type", entry.axiomType());
        row.put("manchester", entry.manchester());
        List<Map<String, Object>> entityRefs = new ArrayList<>();
        int count = Math.min(entry.ownedEntities().size(), MAX_ENTITIES_PER_AXIOM);
        for (int i = 0; i < count; i++) {
            OWLEntity entity = entry.ownedEntities().get(i);
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("iri", entity.getIRI().toString());
            ref.put("entity_type", entityTypeName(entity));
            String label = HeadlessEntitySupport.preferredLabel(entity, closure);
            if (label != null) {
                ref.put("label", label);
            }
            entityRefs.add(ref);
        }
        row.put("entities", entityRefs);
        return row;
    }

    private static String renderBounded(OWLAxiom ax, Set<OWLOntology> closure) {
        String rendered = HeadlessEntitySupport.renderObject(ax, closure);
        String normalized = (rendered == null ? ax.toString() : rendered)
                .replaceAll("\\s+", " ")
                .trim();
        if (normalized.length() > MAX_MANCHESTER_LENGTH) {
            return normalized.substring(0, MAX_MANCHESTER_LENGTH - 3) + "...";
        }
        return normalized;
    }

    private static String entityTypeName(OWLEntity entity) {
        if (entity instanceof OWLClass || entity.isOWLClass()) return "class";
        if (entity.isOWLObjectProperty()) return "object_property";
        if (entity.isOWLDataProperty()) return "data_property";
        return "entity";
    }

    private static double round4(double val) {
        return Math.round(val * 10000.0) / 10000.0;
    }
}
