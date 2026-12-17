package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;

/**
 * Pure OWL structural summaries and entity-type filtering shared by governance validation in
 * {@code core} and {@code plugin}. Strictly ontology-agnostic: uses only OWL 2 entity types
 * and {@code owl:equivalentClass} axioms.
 */
public final class GovernanceSummary {

    private static final List<String> CANONICAL_ENTITY_TYPE_ORDER = List.of(
            "Class",
            "ObjectProperty",
            "DataProperty",
            "AnnotationProperty",
            "NamedIndividual");

    private GovernanceSummary() {
    }

    /**
     * Normalises optional {@code entity_types} filter values to canonical OWL API entity type names.
     * Returns an empty set when {@code rawTypes} is null or empty (meaning no filter).
     */
    public static Set<String> normalizeEntityTypes(List<String> rawTypes) {
        if (rawTypes == null || rawTypes.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : rawTypes) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException(
                        "Unknown entity_types value '" + raw + "'. Use one of: "
                                + String.join(", ", CANONICAL_ENTITY_TYPE_ORDER) + ".");
            }
            String token = raw.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "");
            String canonical = switch (token) {
                case "class", "classes" -> "Class";
                case "objectproperty", "objectproperties" -> "ObjectProperty";
                case "dataproperty", "dataproperties" -> "DataProperty";
                case "annotationproperty", "annotationproperties" -> "AnnotationProperty";
                case "namedindividual", "namedindividuals", "individual", "individuals" -> "NamedIndividual";
                default -> throw new IllegalArgumentException(
                        "Unknown entity_types value '" + raw + "'. Use one of: "
                                + String.join(", ", CANONICAL_ENTITY_TYPE_ORDER) + ".");
            };
            normalized.add(canonical);
        }
        return normalized;
    }

    /** Filters {@code entities} to those whose OWL entity type is in {@code entityTypes} (or all if empty). */
    public static <T extends OWLEntity> Set<T> filterByEntityTypes(Collection<T> entities,
            Set<String> entityTypes) {
        Set<T> out = new LinkedHashSet<>();
        if (entities == null) {
            return out;
        }
        if (entityTypes == null || entityTypes.isEmpty()) {
            out.addAll(entities);
            return out;
        }
        for (T entity : entities) {
            if (entityTypes.contains(entity.getEntityType().getName())) {
                out.add(entity);
            }
        }
        return out;
    }

    /** Counts {@code entities} grouped by canonical OWL entity type name, omitting zero counts. */
    public static Map<String, Integer> countByEntityType(Collection<? extends OWLEntity> entities) {
        Map<String, Integer> rawCounts = new LinkedHashMap<>();
        if (entities != null) {
            for (OWLEntity entity : entities) {
                String type = entity.getEntityType().getName();
                rawCounts.merge(type, 1, Integer::sum);
            }
        }
        Map<String, Integer> ordered = new LinkedHashMap<>();
        for (String type : CANONICAL_ENTITY_TYPE_ORDER) {
            Integer count = rawCounts.remove(type);
            if (count != null && count > 0) {
                ordered.put(type, count);
            }
        }
        for (Map.Entry<String, Integer> entry : rawCounts.entrySet()) {
            if (entry.getValue() > 0) {
                ordered.put(entry.getKey(), entry.getValue());
            }
        }
        return ordered;
    }

    /**
     * Builds a structured summary of the audited owned entities: total count, counts by OWL entity
     * type, and (when classes are present) defined vs. primitive class counts based on asserted
     * {@code owl:equivalentClass} axioms in {@code scope}.
     */
    public static Map<String, Object> summarizeAuditedEntities(Collection<? extends OWLEntity> entities,
            Set<OWLOntology> scope) {
        return summarizeAuditedEntities(entities, scope, false, false);
    }

    public static Map<String, Object> summarizeAuditedEntities(Collection<? extends OWLEntity> entities,
            Set<OWLOntology> scope, boolean includeImports) {
        return summarizeAuditedEntities(entities, scope, includeImports, false);
    }

    /**
     * Builds a structured summary of the audited owned entities: total count, counts by OWL entity
     * type, (when classes are present) defined vs. primitive class counts based on asserted
     * {@code owl:equivalentClass} axioms in {@code scope}, and a machine-readable {@code basis}
     * block describing the ownership, axiom, filter, and exactness semantics.
     */
    public static Map<String, Object> summarizeAuditedEntities(Collection<? extends OWLEntity> entities,
            Set<OWLOntology> scope, boolean includeImports, boolean filteredByEntityTypes) {
        Map<String, Object> summary = new LinkedHashMap<>();
        int total = entities == null ? 0 : entities.size();
        summary.put("total", total);
        summary.put("by_entity_type", countByEntityType(entities));

        int totalClasses = 0;
        int definedClasses = 0;
        if (entities != null) {
            for (OWLEntity entity : entities) {
                if (entity.isOWLClass()) {
                    totalClasses++;
                    if (hasEquivalentClassAxiom(entity.asOWLClass(), scope)) {
                        definedClasses++;
                    }
                }
            }
        }
        if (totalClasses > 0) {
            Map<String, Object> classSummary = new LinkedHashMap<>();
            classSummary.put("total", totalClasses);
            classSummary.put("defined", definedClasses);
            classSummary.put("primitive", totalClasses - definedClasses);
            classSummary.put("partition_basis", "asserted_owl_equivalent_class");
            summary.put("classes", classSummary);
        }
        Map<String, Object> basis = new LinkedHashMap<>();
        basis.put("ownership", includeImports
                ? "owl_declarations_in_imports_closure"
                : "owl_declarations_in_active_ontology");
        basis.put("axioms", "asserted_in_scope");
        basis.put("filtered_by_entity_types", filteredByEntityTypes);
        basis.put("exact", true);
        summary.put("basis", basis);
        return summary;
    }

    /** Builds one per-annotation coverage entry for {@code required_annotations}. */
    public static Map<String, Object> annotationCoverage(String annotationLabel, String iri,
            int auditedCount, int presentCount, Collection<? extends OWLEntity> missingEntities) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("annotation", annotationLabel);
        if (iri != null && !iri.isBlank()) {
            entry.put("iri", iri);
        }
        int missingCount = missingEntities == null ? Math.max(0, auditedCount - presentCount)
                : missingEntities.size();
        entry.put("audited_count", auditedCount);
        entry.put("present_count", presentCount);
        entry.put("missing_count", missingCount);
        if (missingEntities != null && !missingEntities.isEmpty()) {
            entry.put("missing_by_entity_type", countByEntityType(missingEntities));
        }
        return entry;
    }

    private static boolean hasEquivalentClassAxiom(OWLClass cls, Set<OWLOntology> scope) {
        if (scope == null) {
            return false;
        }
        for (OWLOntology ontology : scope) {
            if (!ontology.getEquivalentClassesAxioms(cls).isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
