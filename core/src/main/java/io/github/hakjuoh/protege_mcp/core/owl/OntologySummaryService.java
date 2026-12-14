package io.github.hakjuoh.protege_mcp.core.owl;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
import java.util.TreeMap;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;

/**
 * Shared Protégé-free ontology inspection and WiseOWL ontology-quality metrics summary
 * ({@code get_active_ontology}, {@code summarize_ontology}).
 */
public final class OntologySummaryService {

    private static final String SKOS_PREF_LABEL =
            "http://www.w3.org/2004/02/skos/core#prefLabel";
    private static final String IAO_PREF_LABEL =
            "http://purl.obolibrary.org/obo/IAO_0000111";
    private static final String SKOS_DEFINITION =
            "http://www.w3.org/2004/02/skos/core#definition";
    private static final String IAO_DEFINITION =
            "http://purl.obolibrary.org/obo/IAO_0000115";
    private static final String DCTERMS_DESCRIPTION =
            "http://purl.org/dc/terms/description";
    private static final String DC_DESCRIPTION =
            "http://purl.org/dc/elements/1.1/description";
    private static final String[] RESERVED_PREFIXES = {
            "http://www.w3.org/2002/07/owl#",
            "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
            "http://www.w3.org/2000/01/rdf-schema#",
            "http://www.w3.org/2001/XMLSchema#"
    };
    private static final String[] TOOL_INTERNAL_PREFIXES = {
            "https://hakjuoh.github.io/protege-mcp/"
    };
    private static final String[] WELL_KNOWN_ANNOTATION_PREFIXES = {
            "http://purl.org/dc/terms/", "http://purl.org/dc/elements/1.1/",
            "http://www.w3.org/2004/02/skos/core#", "http://xmlns.com/foaf/0.1/",
            "http://www.w3.org/ns/prov#",
            "http://www.geneontology.org/formats/oboInOwl#",
            "http://purl.obolibrary.org/obo/IAO_"
    };

    private OntologySummaryService() {
    }

    /** Metadata summary of the active ontology matching live {@code get_active_ontology}. */
    public static Map<String, Object> activeOntologySummary(OWLOntology active,
            String writeProtection) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        OWLOntologyID id = active.getOntologyID();
        List<String> imports = new ArrayList<>();
        for (OWLImportsDeclaration decl : active.getImportsDeclarations()) {
            imports.add(decl.getIRI().toString());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ontology_iri", id.getOntologyIRI().isPresent()
                ? id.getOntologyIRI().get().toString() : null);
        result.put("version_iri", id.getVersionIRI().isPresent()
                ? id.getVersionIRI().get().toString() : null);
        result.put("anonymous", id.isAnonymous());
        result.put("axioms", active.getAxiomCount());
        result.put("logical_axioms", active.getLogicalAxiomCount());
        result.put("direct_imports", imports);
        result.put("write_protection", writeProtection);
        return result;
    }

    /**
     * Full ontology summary matching {@code summarize_ontology}, enriched with WiseOWL
     * relational density, documentation coverage, and hierarchy balance metrics.
     */
    public static Map<String, Object> summarize(OWLOntology active, boolean includeImports,
            int limit) {
        return summarize(active, includeImports, limit, false);
    }

    public static Map<String, Object> summarize(OWLOntology active, boolean includeImports,
            int limit, boolean includePatterns) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        Set<OWLOntology> scope = includeImports ? closure : Collections.singleton(active);
        Set<OWLAxiom> axioms = new LinkedHashSet<>();
        Set<OWLEntity> signature = new LinkedHashSet<>();
        int ontologyAnnotations = 0;
        int importDeclarations = 0;
        for (OWLOntology ont : scope) {
            axioms.addAll(ont.getAxioms());
            // OwlDocumentSignature avoids OWLAPI 4's cached cross-closure signature bleed on active-only scope.
            signature.addAll(OwlDocumentSignature.of(ont));
            ontologyAnnotations += ont.getAnnotations().size();
            importDeclarations += ont.getImportsDeclarations().size();
        }

        Map<String, Integer> entityTypes = new TreeMap<>();
        for (OWLEntity entity : signature) {
            increment(entityTypes, entity.getEntityType().getName());
        }

        Map<String, Integer> axiomTypes = new TreeMap<>();
        int logicalAxioms = logicalAxiomCount(axioms);
        for (OWLAxiom axiom : axioms) {
            increment(axiomTypes, axiom.getAxiomType().getName());
        }

        Map<String, Integer> axiomTypesShown = new LinkedHashMap<>();
        int max = Math.max(0, limit);
        int shown = 0;
        for (Map.Entry<String, Integer> entry : axiomTypes.entrySet()) {
            if (shown >= max) {
                break;
            }
            axiomTypesShown.put(entry.getKey(), entry.getValue());
            shown++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scope", includeImports ? "imports_closure" : "active");
        result.put("ontologies", scope.size());
        result.put("axioms", axioms.size());
        result.put("logical_axioms", logicalAxioms);
        result.put("ontology_annotations", ontologyAnnotations);
        result.put("import_declarations", importDeclarations);
        result.put("signature_entities", signature.size());
        result.put("entity_types", entityTypes);
        result.put("axiom_types", axiomTypesShown);
        if (axiomTypes.size() > axiomTypesShown.size()) {
            result.put("axiom_types_truncated", axiomTypes.size() - axiomTypesShown.size());
        }
        result.put("relational_density", relationalDensity(axioms, logicalAxioms));
        result.put("documentation_coverage", documentationCoverage(scope, closure, signature));
        result.put("hierarchy_balance", hierarchyBalance(scope, closure, signature));
        if (includePatterns) {
            result.put("modeling_patterns", ModelingPatternExtractor.extract(active, includeImports));
        }
        return result;
    }

    private static Map<String, Object> relationalDensity(Set<OWLAxiom> axioms, int logicalAxioms) {
        int subClassOfAxioms = 0;
        int namedTaxonomicSubClassOf = 0;
        int restrictionSubClassOf = 0;
        int objectPropertyAxioms = 0;
        int dataPropertyAxioms = 0;

        for (OWLAxiom axiom : axioms) {
            if (axiom instanceof OWLSubClassOfAxiom sub) {
                subClassOfAxioms++;
                if (sub.getSubClass().isAnonymous() || sub.getSuperClass().isAnonymous()) {
                    restrictionSubClassOf++;
                } else {
                    namedTaxonomicSubClassOf++;
                }
            }
            AxiomType<?> type = axiom.getAxiomType();
            if (type == AxiomType.OBJECT_PROPERTY_DOMAIN
                    || type == AxiomType.OBJECT_PROPERTY_RANGE
                    || type == AxiomType.SUB_OBJECT_PROPERTY
                    || type == AxiomType.EQUIVALENT_OBJECT_PROPERTIES
                    || type == AxiomType.DISJOINT_OBJECT_PROPERTIES
                    || type == AxiomType.INVERSE_OBJECT_PROPERTIES
                    || type == AxiomType.FUNCTIONAL_OBJECT_PROPERTY
                    || type == AxiomType.INVERSE_FUNCTIONAL_OBJECT_PROPERTY
                    || type == AxiomType.TRANSITIVE_OBJECT_PROPERTY
                    || type == AxiomType.SYMMETRIC_OBJECT_PROPERTY
                    || type == AxiomType.ASYMMETRIC_OBJECT_PROPERTY
                    || type == AxiomType.REFLEXIVE_OBJECT_PROPERTY
                    || type == AxiomType.IRREFLEXIVE_OBJECT_PROPERTY
                    || type == AxiomType.SUB_PROPERTY_CHAIN_OF) {
                objectPropertyAxioms++;
            } else if (type == AxiomType.DATA_PROPERTY_DOMAIN
                    || type == AxiomType.DATA_PROPERTY_RANGE
                    || type == AxiomType.SUB_DATA_PROPERTY
                    || type == AxiomType.EQUIVALENT_DATA_PROPERTIES
                    || type == AxiomType.DISJOINT_DATA_PROPERTIES
                    || type == AxiomType.FUNCTIONAL_DATA_PROPERTY) {
                dataPropertyAxioms++;
            }
        }
        int nonTaxonomicLogical = Math.max(0, logicalAxioms - namedTaxonomicSubClassOf);
        double ratio = logicalAxioms == 0 ? 0.0 : round4((double) nonTaxonomicLogical / logicalAxioms);
        double nonTaxRatio = namedTaxonomicSubClassOf == 0
                ? (double) nonTaxonomicLogical
                : round4((double) nonTaxonomicLogical / namedTaxonomicSubClassOf);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sub_class_of_axioms", subClassOfAxioms);
        out.put("named_taxonomic_sub_class_of_axioms", namedTaxonomicSubClassOf);
        out.put("restriction_sub_class_of_axioms", restrictionSubClassOf);
        out.put("non_taxonomic_logical_axioms", nonTaxonomicLogical);
        out.put("object_property_axioms", objectPropertyAxioms);
        out.put("data_property_axioms", dataPropertyAxioms);
        out.put("ratio", ratio);
        out.put("non_taxonomic_to_taxonomic_ratio", nonTaxRatio);
        return out;
    }

    private static Map<String, Object> documentationCoverage(Set<OWLOntology> scope,
            Set<OWLOntology> closure, Set<OWLEntity> signature) {
        Set<OWLEntity> declaredInScope = declarations(scope);
        Set<OWLEntity> declaredInClosure = declarations(closure);

        int ownedEntities = 0;
        int definableEntities = 0;
        int preferredLabelCount = 0;
        int definitionCount = 0;

        for (OWLEntity entity : signature) {
            if (isReserved(entity)) {
                continue;
            }
            if (!declaredInScope.contains(entity) && declaredInClosure.contains(entity)) {
                continue;
            }
            boolean labelable = entity.isOWLClass() || entity.isOWLObjectProperty()
                    || entity.isOWLDataProperty() || entity.isOWLNamedIndividual();
            boolean definable = entity.isOWLClass() || entity.isOWLObjectProperty()
                    || entity.isOWLDataProperty() || entity.isOWLAnnotationProperty();
            if (labelable) {
                ownedEntities++;
                if (hasPreferredLabel(entity, scope)) {
                    preferredLabelCount++;
                }
            }
            if (definable) {
                definableEntities++;
                if (hasDefinition(entity, scope)) {
                    definitionCount++;
                }
            }
        }

        double prefRate = ownedEntities == 0 ? 1.0
                : round4((double) preferredLabelCount / ownedEntities);
        double defRate = definableEntities == 0 ? 1.0
                : round4((double) definitionCount / definableEntities);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("owned_entities", ownedEntities);
        out.put("definable_entities", definableEntities);
        out.put("preferred_label_count", preferredLabelCount);
        out.put("preferred_label_rate", prefRate);
        out.put("definition_count", definitionCount);
        out.put("definition_rate", defRate);
        return out;
    }

    private static Map<String, Object> hierarchyBalance(Set<OWLOntology> scope,
            Set<OWLOntology> closure, Set<OWLEntity> signature) {
        Set<OWLEntity> declaredInScope = declarations(scope);
        Set<OWLEntity> declaredInClosure = declarations(closure);
        Set<OWLClass> classes = new LinkedHashSet<>();
        for (OWLEntity entity : signature) {
            if (entity instanceof OWLClass cls && !isReserved(cls)
                    && (declaredInScope.contains(cls) || !declaredInClosure.contains(cls))) {
                classes.add(cls);
            }
        }

        Map<OWLClass, Set<OWLClass>> children = new LinkedHashMap<>();
        Map<OWLClass, Set<OWLClass>> parents = new LinkedHashMap<>();
        for (OWLClass cls : classes) {
            children.put(cls, new LinkedHashSet<>());
            parents.put(cls, new LinkedHashSet<>());
        }
        for (OWLClass cls : classes) {
            for (OWLOntology ont : scope) {
                for (OWLClassExpression expr : EntitySearcher.getSuperClasses(cls, ont)) {
                    if (!expr.isAnonymous()) {
                        OWLClass sup = expr.asOWLClass();
                        if (!sup.isOWLThing() && !sup.equals(cls) && classes.contains(sup)) {
                            parents.get(cls).add(sup);
                            children.get(sup).add(cls);
                        }
                    }
                }
            }
        }

        int rootCount = 0;
        int leafCount = 0;
        int isolatedCount = 0;
        int internalParents = 0;
        int totalChildrenOfInternal = 0;
        int maxBranching = 0;
        List<OWLClass> roots = new ArrayList<>();

        for (OWLClass cls : classes) {
            boolean hasParent = !parents.get(cls).isEmpty();
            boolean hasChild = !children.get(cls).isEmpty();
            if (!hasParent) {
                rootCount++;
                roots.add(cls);
            }
            if (!hasChild) {
                leafCount++;
            } else {
                internalParents++;
                int branch = children.get(cls).size();
                totalChildrenOfInternal += branch;
                if (branch > maxBranching) {
                    maxBranching = branch;
                }
            }
            if (!hasParent && !hasChild && !referencedByLogicalAxiom(cls, scope)) {
                isolatedCount++;
            }
        }

        // Cycle-safe BFS shortest/max path distances from roots (fall back to depth 1 for pure cycles).
        Map<OWLClass, Integer> maxDepthByClass = new LinkedHashMap<>();
        Deque<OWLClass> queue = new ArrayDeque<>();
        for (OWLClass root : roots) {
            maxDepthByClass.put(root, 1);
            queue.add(root);
        }
        // Traverse edges without infinite loops on cycles.
        Set<String> relaxedEdges = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            OWLClass current = queue.poll();
            int currentDepth = maxDepthByClass.get(current);
            for (OWLClass child : children.get(current)) {
                String edgeKey = current.getIRI() + "->" + child.getIRI();
                if (!relaxedEdges.add(edgeKey)) {
                    continue;
                }
                int candidate = currentDepth + 1;
                Integer existing = maxDepthByClass.get(child);
                if (existing == null || candidate > existing) {
                    maxDepthByClass.put(child, candidate);
                    queue.add(child);
                }
            }
        }
        for (OWLClass cls : classes) {
            maxDepthByClass.putIfAbsent(cls, 1);
        }

        int maxDepth = 0;
        long sumDepth = 0;
        for (int d : maxDepthByClass.values()) {
            if (d > maxDepth) {
                maxDepth = d;
            }
            sumDepth += d;
        }
        double meanDepth = classes.isEmpty() ? 0.0 : round4((double) sumDepth / classes.size());
        double meanBranching = internalParents == 0 ? 0.0
                : round4((double) totalChildrenOfInternal / internalParents);
        double isolatedRatio = classes.isEmpty() ? 0.0
                : round4((double) isolatedCount / classes.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("class_count", classes.size());
        out.put("root_class_count", rootCount);
        out.put("leaf_class_count", leafCount);
        out.put("max_depth", maxDepth);
        out.put("mean_depth", meanDepth);
        out.put("mean_branching_factor", meanBranching);
        out.put("max_branching_factor", maxBranching);
        out.put("isolated_class_count", isolatedCount);
        out.put("isolated_class_ratio", isolatedRatio);
        return out;
    }

    private static Set<OWLEntity> declarations(Set<OWLOntology> ontologies) {
        Set<OWLEntity> declared = new LinkedHashSet<>();
        for (OWLOntology ont : ontologies) {
            for (OWLDeclarationAxiom axiom : ont.getAxioms(AxiomType.DECLARATION)) {
                declared.add(axiom.getEntity());
            }
        }
        return declared;
    }

    private static boolean hasPreferredLabel(OWLEntity entity, Set<OWLOntology> scope) {
        for (OWLOntology ont : scope) {
            for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                OWLAnnotationProperty prop = ann.getProperty();
                String iri = prop.getIRI().toString();
                if ((prop.isLabel() || SKOS_PREF_LABEL.equals(iri) || IAO_PREF_LABEL.equals(iri))
                        && ann.getValue().asLiteral().isPresent()
                        && !ann.getValue().asLiteral().get().getLiteral().isBlank()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasDefinition(OWLEntity entity, Set<OWLOntology> scope) {
        for (OWLOntology ont : scope) {
            for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                OWLAnnotationProperty prop = ann.getProperty();
                String iri = prop.getIRI().toString();
                String shortForm = prop.getIRI().getShortForm();
                boolean defProp = prop.isComment()
                        || SKOS_DEFINITION.equals(iri)
                        || IAO_DEFINITION.equals(iri)
                        || DCTERMS_DESCRIPTION.equals(iri)
                        || DC_DESCRIPTION.equals(iri)
                        || (shortForm != null
                                && shortForm.toLowerCase(Locale.ROOT).endsWith("definition"));
                if (defProp && ann.getValue().asLiteral().isPresent()
                        && !ann.getValue().asLiteral().get().getLiteral().isBlank()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean referencedByLogicalAxiom(OWLClass cls, Set<OWLOntology> scope) {
        for (OWLOntology ont : scope) {
            for (OWLAxiom axiom : ont.getReferencingAxioms(cls)) {
                if (axiom.isLogicalAxiom()) {
                    if (axiom instanceof OWLSubClassOfAxiom sub
                            && !sub.getSubClass().isAnonymous()
                            && !sub.getSuperClass().isAnonymous()) {
                        continue;
                    }
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isReserved(OWLEntity entity) {
        if (entity.isBuiltIn()) {
            return true;
        }
        String iri = entity.getIRI().toString();
        for (String prefix : RESERVED_PREFIXES) {
            if (iri.startsWith(prefix)) {
                return true;
            }
        }
        for (String prefix : TOOL_INTERNAL_PREFIXES) {
            if (iri.startsWith(prefix)) {
                return true;
            }
        }
        if (entity.isOWLAnnotationProperty()) {
            for (String prefix : WELL_KNOWN_ANNOTATION_PREFIXES) {
                if (iri.startsWith(prefix)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static int logicalAxiomCount(Set<OWLAxiom> axioms) {
        if (axioms == null || axioms.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (OWLAxiom axiom : axioms) {
            if (axiom != null && axiom.isLogicalAxiom()) {
                count++;
            }
        }
        return count;
    }

    public static void increment(Map<String, Integer> counts, String key) {
        counts.merge(key, 1, Integer::sum);
    }

    private static double round4(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }
}
