package io.github.hakjuoh.protege_mcp.core.owl;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;

import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataPropertyExpression;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObject;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport.ResolutionException;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

/**
 * Package-private collaborator for ontology context, entity lookup/context cards, entity axiom
 * listings, pun ordering, and lexical/label extraction.
 */
final class HeadlessEntityCards {

    private static final String SKOS_PREF_LABEL = EntityVocabulary.SKOS_PREF_LABEL;
    private static final String SKOS_ALT_LABEL = EntityVocabulary.SKOS_ALT_LABEL;

    private HeadlessEntityCards() {
    }

    /** Full {@code get_ontology_context} result map matching live Protégé output schema. */
    static Map<String, Object> ontologyContext(OWLOntology active, Set<OWLOntology> closure,
            Path documentPath, Map<String, Object> reasonerState, int limit, String writeProtection) {
        OWLOntologyID id = active.getOntologyID();
        Map<String, Object> activeMap = new LinkedHashMap<>();
        activeMap.put("ontology_iri", id.getOntologyIRI().isPresent()
                ? id.getOntologyIRI().get().toString() : null);
        activeMap.put("version_iri", id.getVersionIRI().isPresent()
                ? id.getVersionIRI().get().toString() : null);
        activeMap.put("anonymous", id.isAnonymous());
        activeMap.put("document_path", documentPath == null ? null : documentPath.toString());
        activeMap.put("saved_to_disk", documentPath != null && Files.exists(documentPath));

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("axioms", active.getAxiomCount());
        counts.put("logical_axioms", active.getLogicalAxiomCount());
        counts.put("classes", active.getClassesInSignature().size());
        counts.put("object_properties", active.getObjectPropertiesInSignature().size());
        counts.put("data_properties", active.getDataPropertiesInSignature().size());
        counts.put("annotation_properties", active.getAnnotationPropertiesInSignature().size());
        counts.put("individuals", active.getIndividualsInSignature().size());
        counts.put("datatypes", active.getDatatypesInSignature().size());

        List<String> imports = new ArrayList<>();
        active.getImportsDeclarations().forEach(decl -> imports.add(decl.getIRI().toString()));

        List<Map<String, Object>> ontologyAnnotations = new ArrayList<>();
        for (OWLAnnotation ann : active.getAnnotations()) {
            ontologyAnnotations.add(HeadlessEntitySupport.annotationJson(ann, closure));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("active_ontology", activeMap);
        result.put("counts", counts);
        result.put("imports", imports);
        result.put("ontology_annotations", ontologyAnnotations);
        result.put("root_classes",
                HeadlessEntitySupport.entityList(HeadlessEntitySupport.rootClasses(active), closure, limit));
        result.put("object_properties",
                HeadlessEntitySupport.entityList(active.getObjectPropertiesInSignature(), closure, limit));
        result.put("data_properties",
                HeadlessEntitySupport.entityList(active.getDataPropertiesInSignature(), closure, limit));
        result.put("reasoner", reasonerState);
        result.put("prefixes", HeadlessEntityResolver.prefixes(active));
        result.put("write_protection", writeProtection);
        result.put("note", "Asserted structure. Use get_entity_context for a term, validate_ontology "
                + "for quality issues, run_reasoner for inferences.");
        return result;
    }

    /** Full {@code get_entity} lookup supporting IRIs, CURIEs, short forms, and labels (pun-aware). */
    static Map<String, Object> getEntity(OWLOntology active, Set<OWLOntology> closure, String ref) {
        Set<OWLEntity> found = HeadlessEntityResolver.findEntities(active, closure, ref);
        if (found.isEmpty()) {
            throw new ResolutionException("not_found", "No entity found for '" + ref + "'.",
                    Map.of("entity", ref), false);
        }
        List<Map<String, Object>> matches = new ArrayList<>();
        for (OWLEntity entity : found) {
            matches.add(HeadlessEntitySupport.entityJson(entity, closure));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", ref);
        out.put("count", matches.size());
        out.put("matches", matches);
        if (matches.size() > 1) {
            out.put("note", "The IRI or name matches several entities/puns.");
        }
        return out;
    }

    /** Full {@code get_entity_context} cards matching live Protégé structure. */
    static Map<String, Object> entityContext(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int limit) {
        return entityContext(active, closure, ref, includeImports, limit,
                EntityContextService.Options.defaults(), null, null);
    }

    static Map<String, Object> entityContext(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int limit,
            EntityContextService.Options options, OWLReasoner reasoner, String reasonerStatus) {
        Set<OWLEntity> found = HeadlessEntityResolver.findEntities(active, closure, ref);
        if (found.isEmpty()) {
            throw new ResolutionException("not_found", "No entity found for '" + ref + "'.",
                    Map.of("entity", ref), false);
        }
        Set<OWLOntology> scope = includeImports ? closure : Collections.singleton(active);
        List<Map<String, Object>> cards = new ArrayList<>();
        for (OWLEntity entity : found) {
            Map<String, Object> card = entityCard(entity, active, scope, closure, limit);
            EntityContextService.enrichCard(card, entity, scope, closure, limit,
                    options, reasoner, reasonerStatus);
            cards.add(card);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", ref);
        out.put("count", cards.size());
        out.put("include_imports", includeImports);
        out.put("entities", cards);
        return out;
    }

    static Map<String, Object> entityContextBatch(OWLOntology active, Set<OWLOntology> closure,
            List<String> refs, boolean includeImports, int limit,
            EntityContextService.Options options, OWLReasoner reasoner, String reasonerStatus) {
        Set<OWLOntology> scope = includeImports ? closure : Collections.singleton(active);
        List<Map<String, Object>> cards = new ArrayList<>();
        List<String> notFound = new ArrayList<>();
        for (String ref : refs) {
            Set<OWLEntity> found = HeadlessEntityResolver.findEntities(active, closure, ref);
            if (found.isEmpty()) {
                notFound.add(ref);
                continue;
            }
            for (OWLEntity entity : found) {
                Map<String, Object> card = entityCard(entity, active, scope, closure, limit);
                EntityContextService.enrichCard(card, entity, scope, closure, limit,
                        options, reasoner, reasonerStatus);
                cards.add(card);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", cards.size());
        out.put("include_imports", includeImports);
        out.put("not_found", notFound);
        out.put("entities", cards);
        return out;
    }

    /** Full {@code get_axioms_for_entity} paginated response matching live Protégé structure. */
    static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int offset, int limit) {
        return axiomsForEntity(active, closure, ref, includeImports, offset, limit, false);
    }

    static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int offset, int limit,
            boolean includeLogicalRenderings) {
        return axiomsForEntity(active, closure, ref, includeImports, offset, limit,
                includeLogicalRenderings, LogicalRenderingService.FOL_STYLE_QUANTIFIED);
    }

    static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int offset, int limit,
            boolean includeLogicalRenderings, String folStyle) {
        return axiomsForEntity(
                active, closure, active.getOWLOntologyManager().getOntologies(),
                ref, includeImports, null, false, offset, limit,
                includeLogicalRenderings, folStyle);
    }

    static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            Set<OWLOntology> loadedOntologies,
            String ref, boolean includeImports, WorkspaceScope requestedScope,
            boolean includeOntologySource, int offset, int limit,
            boolean includeLogicalRenderings, String folStyle) {
        // scope=loaded must also find terms declared only in a loaded ontology the active one does not
        // import, so resolve (and gather puns) over the union of the closure and every loaded ontology.
        Set<OWLOntology> resolveScope = closure;
        if (requestedScope == WorkspaceScope.LOADED && loadedOntologies != null) {
            resolveScope = new LinkedHashSet<>(closure);
            resolveScope.addAll(loadedOntologies);
        }
        OWLEntity resolved = HeadlessEntityResolver.resolveEntity(
                active, resolveScope, ref, null, false, false);
        // A punned IRI names several entities (class + individual ...) and getReferencingAxioms is
        // type-specific, so gather references for every pun instead of an arbitrary one.
        List<OWLEntity> puns = orderPuns(punSiblings(resolveScope, resolved));
        OWLEntity entity = HeadlessEntityResolver.expandIriOrCurie(
                HeadlessEntityResolver.stripOuterQuotes(ref.trim()),
                HeadlessEntityResolver.prefixes(active)) != null
                ? puns.get(0) : resolved;
        WorkspaceScope effectiveScope = requestedScope != null
                ? requestedScope
                : (includeImports ? WorkspaceScope.IMPORTS_CLOSURE : WorkspaceScope.ACTIVE);
        List<OWLOntology> orderedScope = switch (effectiveScope) {
            case ACTIVE -> List.of(active);
            case IMPORTS_CLOSURE -> sortOntologiesActiveFirst(closure, active);
            case LOADED -> sortOntologiesActiveFirst(
                    loadedOntologies != null ? loadedOntologies : closure, active);
        };
        Set<OWLOntology> scope = new LinkedHashSet<>(orderedScope);
        Map<String, Integer> byOntology = new LinkedHashMap<>();
        for (OWLOntology ont : orderedScope) {
            Set<OWLAxiom> refs = new LinkedHashSet<>();
            for (OWLEntity pun : puns) {
                refs.addAll(ont.getReferencingAxioms(pun));
            }
            if (!refs.isEmpty()) {
                byOntology.put(ontologyLabel(ont), refs.size());
            }
        }
        // logical_rendering rides on each logical axiom of THIS page (in page order), so it follows
        // offset/limit and the page's sort instead of a separate capped list.
        List<Map<String, Object>> pageRenderings = new ArrayList<>();
        Function<OWLAxiom, Map<String, Object>> toItem = ax -> {
            Map<String, Object> item = new LinkedHashMap<>(HeadlessEntitySupport.axiomJson(ax, closure));
            if (includeLogicalRenderings && ax.isLogicalAxiom()) {
                Map<String, Object> rendering = LogicalRenderingService.renderAxiom(ax, closure, folStyle);
                item.put("logical_rendering", rendering);
                pageRenderings.add(rendering);
            }
            return item;
        };
        Map<String, Object> axiomsPage;
        if (includeOntologySource) {
            record SourcedAxiom(String ontology, String rendering, OWLAxiom axiom) {}
            List<SourcedAxiom> rows = new ArrayList<>();
            for (OWLOntology ont : orderedScope) {
                String label = ontologyLabel(ont);
                Set<OWLAxiom> ontRefs = new LinkedHashSet<>();
                for (OWLEntity pun : puns) {
                    ontRefs.addAll(ont.getReferencingAxioms(pun));
                }
                for (OWLAxiom ax : ontRefs) {
                    rows.add(new SourcedAxiom(label, HeadlessEntitySupport.renderAxiom(ax, closure), ax));
                }
            }
            rows.sort(Comparator
                    .comparing(SourcedAxiom::rendering)
                    .thenComparing(SourcedAxiom::ontology));
            axiomsPage = HeadlessEntitySupport.page(rows, offset, limit, row -> {
                Map<String, Object> item = toItem.apply(row.axiom());
                item.put("ontology", row.ontology());
                return item;
            });
        } else {
            Set<OWLAxiom> axioms = new LinkedHashSet<>();
            for (OWLOntology ont : orderedScope) {
                for (OWLEntity pun : puns) {
                    axioms.addAll(ont.getReferencingAxioms(pun));
                }
            }
            axiomsPage = HeadlessEntitySupport.page(
                    HeadlessEntitySupport.sortedAxioms(axioms, closure), offset, limit, toItem);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entity", HeadlessEntitySupport.entityJson(entity, closure));
        if (puns.size() > 1) {
            List<Map<String, Object>> punCards = new ArrayList<>();
            for (OWLEntity pun : puns) {
                punCards.add(HeadlessEntitySupport.entityJson(pun, closure));
            }
            out.put("puns", punCards);
        }
        out.put("include_imports", effectiveScope != WorkspaceScope.ACTIVE || includeImports);
        out.put("axioms", axiomsPage);
        if (effectiveScope == WorkspaceScope.LOADED || includeOntologySource) {
            out.put("scope", effectiveScope.wireName());
            out.put("by_ontology", byOntology);
        }
        if (includeLogicalRenderings) {
            if (entity.isOWLClass()) {
                out.put("is_primitive", LogicalRenderingService.isPrimitive(entity, scope));
            }
            out.put("logical_renderings", pageRenderings);
        }
        return out;
    }

    /**
     * Deterministic ordering of the entities sharing one IRI (punning): class first, then properties,
     * individual, datatype. Lets callers pick a stable primary instead of a hash-order accident.
     */
    static List<OWLEntity> orderPuns(Collection<? extends OWLEntity> entities) {
        List<OWLEntity> sorted = new ArrayList<>(new LinkedHashSet<OWLEntity>(entities));
        List<String> order = List.of("Class", "ObjectProperty", "DataProperty", "AnnotationProperty",
                "NamedIndividual", "Datatype");
        sorted.sort(Comparator.comparingInt((OWLEntity e) -> {
            int i = order.indexOf(e.getEntityType().getName());
            return i < 0 ? order.size() : i;
        }));
        return sorted;
    }

    private static Set<OWLEntity> punSiblings(Set<OWLOntology> closure, OWLEntity entity) {
        Set<OWLEntity> all = new LinkedHashSet<>();
        all.add(entity);
        for (OWLOntology ont : closure) {
            all.addAll(ont.getEntitiesInSignature(entity.getIRI()));
        }
        return all;
    }

    private static List<OWLOntology> sortOntologiesActiveFirst(
            Set<OWLOntology> ontologies, OWLOntology active) {
        List<OWLOntology> sorted = new ArrayList<>(ontologies);
        sorted.sort(Comparator
                .comparing((OWLOntology o) -> !o.equals(active))
                .thenComparing(HeadlessEntityCards::ontologyLabel));
        return sorted;
    }

    private static String ontologyLabel(OWLOntology ont) {
        if (ont.getOntologyID().getOntologyIRI().isPresent()) {
            return ont.getOntologyID().getOntologyIRI().get().toString();
        }
        return String.valueOf(ont.getOntologyID());
    }

    private static Map<String, Object> entityCard(OWLEntity entity, OWLOntology active,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int limit) {
        Map<String, Object> card = HeadlessEntitySupport.entityJson(entity, closure);
        card.put("deprecated", SyntacticImpactService.isDeprecated(entity, scope));
        card.put("referencing_axioms", active.getReferencingAxioms(entity).size());

        Map<String, Object> truncatedFields = new LinkedHashMap<>();
        Map<String, Object> body = new LinkedHashMap<>();
        List<Map<String, Object>> annotations = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                annotations.add(HeadlessEntitySupport.annotationJson(ann, closure));
            }
        }
        body.put("annotations", annotations);

        if (entity.isOWLClass()) {
            OWLClass c = entity.asOWLClass();
            putBoundedMembers(body, truncatedFields, "super_classes",
                    EntitySearcher.getSuperClasses(c, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "sub_classes",
                    EntitySearcher.getSubClasses(c, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "equivalent_classes",
                    EntitySearcher.getEquivalentClasses(c, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "disjoint_classes",
                    EntitySearcher.getDisjointClasses(c, scope), closure, limit);
            Set<OWLNamedIndividual> instances = new TreeSet<>();
            for (OWLOntology ont : scope) {
                for (OWLIndividual ind : EntitySearcher.getIndividuals(c, ont)) {
                    if (ind.isNamed()) {
                        instances.add(ind.asOWLNamedIndividual());
                    }
                }
            }
            putBoundedMembers(body, truncatedFields, "instances", instances, closure, limit);
        } else if (entity.isOWLObjectProperty()) {
            OWLObjectProperty p = entity.asOWLObjectProperty();
            putBoundedMembers(body, truncatedFields, "domains",
                    EntitySearcher.getDomains(p, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "ranges",
                    EntitySearcher.getRanges(p, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "super_properties",
                    EntitySearcher.getSuperProperties(p, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "sub_properties",
                    EntitySearcher.getSubProperties(p, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "inverses",
                    EntitySearcher.getInverses(p, scope), closure, limit);
            body.put("characteristics", objectCharacteristics(p, scope));
        } else if (entity.isOWLDataProperty()) {
            OWLDataProperty p = entity.asOWLDataProperty();
            putBoundedMembers(body, truncatedFields, "domains",
                    EntitySearcher.getDomains(p, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "ranges",
                    EntitySearcher.getRanges(p, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "super_properties",
                    EntitySearcher.getSuperProperties(p, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "sub_properties",
                    EntitySearcher.getSubProperties(p, scope), closure, limit);
            body.put("functional", has(scope, ont -> EntitySearcher.isFunctional(p, ont)));
        } else if (entity.isOWLAnnotationProperty()) {
            OWLAnnotationProperty p = entity.asOWLAnnotationProperty();
            putBoundedMembers(body, truncatedFields, "super_properties",
                    EntitySearcher.getSuperProperties(p, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "sub_properties",
                    EntitySearcher.getSubProperties(p, scope), closure, limit);
            Set<String> domains = new LinkedHashSet<>();
            EntitySearcher.getDomains(p, scope).forEach(iri -> domains.add(iri.toString()));
            Set<String> ranges = new LinkedHashSet<>();
            EntitySearcher.getRanges(p, scope).forEach(iri -> ranges.add(iri.toString()));
            putBoundedStrings(body, truncatedFields, "domains", domains, limit);
            putBoundedStrings(body, truncatedFields, "ranges", ranges, limit);
        } else if (entity.isOWLNamedIndividual()) {
            OWLNamedIndividual ind = entity.asOWLNamedIndividual();
            putBoundedMembers(body, truncatedFields, "types",
                    EntitySearcher.getTypes(ind, scope), closure, limit);
            body.put("object_property_values",
                    objectPropertyValues(ind, scope, closure, limit));
            body.put("data_property_values",
                    dataPropertyValues(ind, scope, closure, limit));
            putBoundedMembers(body, truncatedFields, "same_as",
                    EntitySearcher.getSameIndividuals(ind, scope), closure, limit);
            putBoundedMembers(body, truncatedFields, "different_from",
                    EntitySearcher.getDifferentIndividuals(ind, scope), closure, limit);
        }
        if (!truncatedFields.isEmpty()) {
            card.put("truncated", true);
            card.put("limit", Math.max(0, limit));
            card.put("truncated_fields", truncatedFields);
        }
        card.putAll(body);
        return card;
    }

    private static void putBoundedMembers(Map<String, Object> target,
            Map<String, Object> truncatedFields, String field,
            Collection<? extends OWLObject> objects, Set<OWLOntology> closure, int limit) {
        Set<OWLObject> unique = new LinkedHashSet<>(objects);
        List<Map<String, Object>> bounded = HeadlessEntitySupport.members(unique, closure, limit);
        target.put(field, bounded);
        if (unique.size() > bounded.size()) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("shown", bounded.size());
            meta.put("total", unique.size());
            truncatedFields.put(field, meta);
        }
    }

    private static void putBoundedStrings(Map<String, Object> target,
            Map<String, Object> truncatedFields, String field,
            Collection<String> values, int limit) {
        List<String> sorted = new ArrayList<>(new LinkedHashSet<>(values));
        sorted.sort(String::compareToIgnoreCase);
        int cap = Math.max(0, limit);
        List<String> bounded = sorted.size() > cap ? new ArrayList<>(sorted.subList(0, cap)) : sorted;
        target.put(field, bounded);
        if (sorted.size() > bounded.size()) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("shown", bounded.size());
            meta.put("total", sorted.size());
            truncatedFields.put(field, meta);
        }
    }

    private static List<Map<String, Object>> objectPropertyValues(OWLNamedIndividual ind,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int limit) {
        Map<OWLObjectPropertyExpression, Set<OWLIndividual>> merged = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (var en : EntitySearcher.getObjectPropertyValues(ind, ont).entries()) {
                merged.computeIfAbsent(en.getKey(), ignored -> new LinkedHashSet<>())
                        .add(en.getValue());
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (var en : merged.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("property", HeadlessEntitySupport.renderObject(en.getKey(), closure));
            row.put("values", en.getValue().stream()
                    .map(v -> HeadlessEntitySupport.renderObject(v, closure))
                    .sorted()
                    .limit(Math.max(0, limit))
                    .toList());
            out.add(row);
        }
        return out;
    }

    private static List<Map<String, Object>> dataPropertyValues(OWLNamedIndividual ind,
            Set<OWLOntology> scope, Set<OWLOntology> closure, int limit) {
        Map<OWLDataPropertyExpression, Set<String>> merged = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (var en : EntitySearcher.getDataPropertyValues(ind, ont).entries()) {
                OWLLiteral lit = en.getValue();
                merged.computeIfAbsent(en.getKey(), ignored -> new LinkedHashSet<>())
                        .add(lit.hasLang() ? lit.getLiteral() + "@" + lit.getLang() : lit.getLiteral());
            }
        }
        int max = Math.max(0, limit);
        List<Map<String, Object>> out = new ArrayList<>();
        for (var en : merged.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("property", HeadlessEntitySupport.renderObject(en.getKey(), closure));
            List<String> vals = new ArrayList<>(en.getValue());
            row.put("values", vals.size() > max ? new ArrayList<>(vals.subList(0, max)) : vals);
            out.add(row);
        }
        return out;
    }

    private static List<String> objectCharacteristics(OWLObjectProperty p, Set<OWLOntology> scope) {
        List<String> chars = new ArrayList<>();
        if (has(scope, o -> EntitySearcher.isFunctional(p, o))) chars.add("functional");
        if (has(scope, o -> EntitySearcher.isInverseFunctional(p, o))) chars.add("inverse_functional");
        if (has(scope, o -> EntitySearcher.isTransitive(p, o))) chars.add("transitive");
        if (has(scope, o -> EntitySearcher.isSymmetric(p, o))) chars.add("symmetric");
        if (has(scope, o -> EntitySearcher.isAsymmetric(p, o))) chars.add("asymmetric");
        if (has(scope, o -> EntitySearcher.isReflexive(p, o))) chars.add("reflexive");
        if (has(scope, o -> EntitySearcher.isIrreflexive(p, o))) chars.add("irreflexive");
        return chars;
    }

    static String preferredLabel(OWLEntity entity, Set<OWLOntology> closure) {
        String skosPref = null;
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(entity.getIRI())) {
                if (!ax.getValue().asLiteral().isPresent()) {
                    continue;
                }
                String val = ax.getValue().asLiteral().get().getLiteral();
                if (val == null || val.isBlank()) {
                    continue;
                }
                OWLAnnotationProperty prop = ax.getProperty();
                if (prop.isLabel()) {
                    return val;
                }
                if (SKOS_PREF_LABEL.equals(prop.getIRI().toString()) && skosPref == null) {
                    skosPref = val;
                }
            }
        }
        return skosPref;
    }

    static List<Map<String, String>> lexicalValues(OWLEntity entity, Set<OWLOntology> closure) {
        List<Map<String, String>> out = new ArrayList<>();
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(entity.getIRI())) {
                if (!ax.getValue().asLiteral().isPresent()) {
                    continue;
                }
                OWLLiteral lit = ax.getValue().asLiteral().get();
                if (lit.getLiteral() == null || lit.getLiteral().isBlank()) {
                    continue;
                }
                String propIri = ax.getProperty().getIRI().toString();
                String source;
                if (ax.getProperty().isLabel()) {
                    source = "rdfs:label";
                } else if (SKOS_PREF_LABEL.equals(propIri)) {
                    source = "skos:prefLabel";
                } else if (SKOS_ALT_LABEL.equals(propIri)) {
                    source = "skos:altLabel";
                } else {
                    continue;
                }
                Map<String, String> row = new LinkedHashMap<>();
                row.put("value", lit.getLiteral());
                row.put("source", source);
                row.put("property", propIri);
                row.put("lang", lit.hasLang() ? lit.getLang() : "");
                out.add(row);
            }
        }
        return out;
    }

    private static boolean has(Set<OWLOntology> scope, Predicate<OWLOntology> pred) {
        for (OWLOntology o : scope) {
            if (pred.test(o)) {
                return true;
            }
        }
        return false;
    }
}
