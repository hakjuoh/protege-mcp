package io.github.hakjuoh.protege_mcp.core.owl;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObject;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.search.EntitySearcher;
import org.semanticweb.owlapi.util.ShortFormProvider;

import io.github.hakjuoh.protege_mcp.contracts.Pagination;

/**
 * Protégé-free entity rendering, grounding, prefix management, Manchester parsing, and read/context
 * query operations shared by headless session services and parity tools.
 */
public final class HeadlessEntitySupport {

    private HeadlessEntitySupport() {
    }

    /** Typed Protégé-free resolution or lookup exception carrying an MCP error code and details. */
    public static final class ResolutionException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String code;
        private final Map<String, Object> details;
        private final boolean retryable;

        public ResolutionException(String code, String message, Map<String, Object> details,
                boolean retryable) {
            super(message);
            this.code = code;
            this.details = details == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(details));
            this.retryable = retryable;
        }

        public String code() {
            return code;
        }

        public Map<String, Object> details() {
            return details;
        }

        public boolean retryable() {
            return retryable;
        }
    }

    /** Human-readable display label (preferred label if present, else short form). */
    public static String display(OWLEntity entity, Set<OWLOntology> closure) {
        if (entity instanceof OWLClass cls) {
            if (cls.isOWLThing()) {
                return "owl:Thing";
            }
            if (cls.isOWLNothing()) {
                return "owl:Nothing";
            }
        }
        String label = preferredLabel(entity, closure);
        if (label != null) {
            return label;
        }
        String shortForm = entity.getIRI().getShortForm();
        return (shortForm == null || shortForm.isBlank()) ? entity.getIRI().toString() : shortForm;
    }

    /** Render any OWL object (entity, class expression, data range, axiom) in Manchester syntax. */
    public static String renderObject(OWLObject object, Set<OWLOntology> closure) {
        if (object instanceof OWLEntity entity) {
            return display(entity, closure);
        }
        ManchesterOWLSyntaxOWLObjectRendererImpl renderer =
                new ManchesterOWLSyntaxOWLObjectRendererImpl();
        renderer.setShortFormProvider(new ShortFormProvider() {
            @Override
            public String getShortForm(OWLEntity entity) {
                return display(entity, closure);
            }

            @Override
            public void dispose() {
            }
        });
        return renderer.render(object);
    }

    /** Render an axiom string matching plugin's Manchester object renderer without newlines. */
    public static String renderAxiom(OWLAxiom axiom, Set<OWLOntology> closure) {
        return renderObject(axiom, closure).replaceAll("\\s+", " ").trim();
    }

    /** Canonical entity JSON: {@code {iri, display, type}}. */
    public static Map<String, Object> entityJson(OWLEntity entity, Set<OWLOntology> closure) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("iri", entity.getIRI().toString());
        m.put("display", display(entity, closure));
        m.put("type", entity.getEntityType().getName());
        return m;
    }

    /** Canonical axiom JSON: {@code {axiom_type, rendering}}. */
    public static Map<String, Object> axiomJson(OWLAxiom axiom, Set<OWLOntology> closure) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("axiom_type", axiom.getAxiomType().getName());
        m.put("rendering", renderAxiom(axiom, closure));
        return m;
    }

    /** Canonical annotation JSON: {@code {property, property_iri, value|value_iri, lang?, datatype?, annotations?}}. */
    public static Map<String, Object> annotationJson(OWLAnnotation ann, Set<OWLOntology> closure) {
        return annotationJson(ann, closure, 0);
    }

    private static Map<String, Object> annotationJson(OWLAnnotation ann, Set<OWLOntology> closure, int depth) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("property", display(ann.getProperty(), closure));
        m.put("property_iri", ann.getProperty().getIRI().toString());
        if (ann.getValue().asLiteral().isPresent()) {
            OWLLiteral lit = ann.getValue().asLiteral().get();
            m.put("value", lit.getLiteral());
            if (lit.hasLang()) {
                m.put("lang", lit.getLang());
            } else if (!lit.isRDFPlainLiteral() && !lit.getDatatype().isString()) {
                m.put("datatype", lit.getDatatype().getIRI().toString());
            }
        } else {
            m.put("value_iri", ann.getValue().toString());
        }
        if (depth < 2 && !ann.getAnnotations().isEmpty()) {
            List<OWLAnnotation> sortedNested = new ArrayList<>(ann.getAnnotations());
            sortedNested.sort(Comparator.comparing(a -> a.getProperty().getIRI().toString()
                    + "\0" + a.getValue().toString()));
            List<Map<String, Object>> nestedJson = new ArrayList<>(sortedNested.size());
            for (OWLAnnotation nested : sortedNested) {
                nestedJson.add(annotationJson(nested, closure, depth + 1));
            }
            m.put("annotations", nestedJson);
        }
        return m;
    }

    public static Map<String, Object> entityList(Collection<? extends OWLEntity> entities,
            Set<OWLOntology> closure, int limit) {
        List<OWLEntity> sorted = sortedEntities(entities, closure);
        int max = Math.max(0, limit);
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < sorted.size() && i < max; i++) {
            items.add(entityJson(sorted.get(i), closure));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", entities.size());
        m.put("items", items);
        if (entities.size() > items.size()) {
            m.put("truncated", entities.size() - items.size());
        }
        return m;
    }

    public static Map<String, Object> axiomList(Collection<? extends OWLAxiom> axioms,
            Set<OWLOntology> closure, int limit) {
        List<OWLAxiom> sorted = sortedAxioms(axioms, closure);
        int max = Math.max(0, limit);
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < sorted.size() && i < max; i++) {
            items.add(axiomJson(sorted.get(i), closure));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", axioms.size());
        m.put("items", items);
        if (axioms.size() > items.size()) {
            m.put("truncated", axioms.size() - items.size());
        }
        return m;
    }

    public static Map<String, Object> axiomPage(Collection<? extends OWLAxiom> axioms,
            Set<OWLOntology> closure, int offset, int limit) {
        List<OWLAxiom> sorted = sortedAxioms(axioms, closure);
        return page(sorted, offset, limit, ax -> axiomJson(ax, closure));
    }

    static <T> Map<String, Object> page(List<T> sorted, int offset, int limit,
            Function<T, Map<String, Object>> toJson) {
        return Pagination.page(sorted, offset, limit, toJson);
    }

    static List<Map<String, Object>> members(Collection<? extends OWLObject> objects,
            Set<OWLOntology> closure, int limit) {
        List<OWLObject> sorted = new ArrayList<>(new LinkedHashSet<>(objects));
        sorted.sort((a, b) -> {
            String ar = renderObject(a, closure);
            String br = renderObject(b, closure);
            int cmp = ar.compareToIgnoreCase(br);
            return cmp != 0 ? cmp : a.toString().compareTo(b.toString());
        });
        List<Map<String, Object>> out = new ArrayList<>();
        int max = Math.max(0, limit);
        for (OWLObject obj : sorted) {
            if (out.size() >= max) {
                break;
            }
            if (obj instanceof OWLEntity entity) {
                out.add(entityJson(entity, closure));
            } else {
                Map<String, Object> anon = new LinkedHashMap<>();
                anon.put("expression", renderObject(obj, closure));
                anon.put("anonymous", true);
                out.add(anon);
            }
        }
        return out;
    }

    static Set<OWLClass> rootClasses(OWLOntology ont) {
        Set<OWLClass> roots = new TreeSet<>();
        for (OWLClass c : ont.getClassesInSignature()) {
            if (c.isOWLThing() || c.isOWLNothing() || c.isBuiltIn()) {
                continue;
            }
            boolean hasNamedSuper = false;
            for (OWLClassExpression sup : EntitySearcher.getSuperClasses(c, ont)) {
                if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                    hasNamedSuper = true;
                    break;
                }
            }
            if (!hasNamedSuper) {
                roots.add(c);
            }
        }
        return roots;
    }

    static List<OWLEntity> sortedEntities(Collection<? extends OWLEntity> entities,
            Set<OWLOntology> closure) {
        List<OWLEntity> sorted = new ArrayList<>(entities);
        sorted.sort(Comparator.comparing((OWLEntity e) -> display(e, closure).toLowerCase(Locale.ROOT))
                .thenComparing(e -> e.getIRI().toString()));
        return sorted;
    }

    static List<OWLAxiom> sortedAxioms(Collection<? extends OWLAxiom> axioms,
            Set<OWLOntology> closure) {
        List<OWLAxiom> sorted = new ArrayList<>(axioms);
        Map<OWLAxiom, String> renderings = new HashMap<>();
        for (OWLAxiom ax : sorted) {
            renderings.put(ax, renderAxiom(ax, closure));
        }
        sorted.sort(Comparator.comparing((OWLAxiom ax) -> renderings.get(ax))
                .thenComparing(Comparator.naturalOrder()));
        return sorted;
    }

    /** Extract merged prefix map from an ontology's format plus standard Semantic Web prefixes. */
    public static Map<String, String> prefixes(OWLOntology active) {
        return HeadlessEntityResolver.prefixes(active);
    }

    /**
     * Extract merged prefix map combining ontology format prefixes, explicit caller/policy prefixes
     * (with normalized prefix keys), and standard Semantic Web fallbacks.
     */
    public static Map<String, String> prefixes(OWLOntology active,
            Map<String, String> extraPrefixes) {
        return HeadlessEntityResolver.prefixes(active, extraPrefixes);
    }

    /** Resolve an IRI or CURIE reference against prefix map, returning null if not IRI/CURIE. */
    public static IRI expandIriOrCurie(String ref, Map<String, String> prefixes) {
        return HeadlessEntityResolver.expandIriOrCurie(ref, prefixes);
    }

    /** Find all punned/named entities matching {@code ref} in {@code closure}. */
    public static Set<OWLEntity> findEntities(OWLOntology active, Set<OWLOntology> closure,
            String ref) {
        return HeadlessEntityResolver.findEntities(active, closure, ref);
    }

    /**
     * Resolve one entity by IRI, CURIE, short form, or label, enforcing {@code strict=true}
     * {@code ambiguous_entity} rejection across all matching entities in {@code closure}.
     */
    public static <T extends OWLEntity> T resolveEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, EntityType<T> entityType, boolean strict, boolean createIfExplicitIri) {
        return HeadlessEntityResolver.resolveEntity(
                active, closure, ref, entityType, strict, createIfExplicitIri);
    }

    /** Parse a named class or Manchester OWL class expression cleanly with optional strict ambiguity check. */
    public static OWLClassExpression parseClassExpression(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        return HeadlessEntityResolver.parseClassExpression(active, closure, ref, strict);
    }

    /**
     * Parse a named class or Manchester OWL class expression using ontology format prefixes merged
     * with explicit policy/caller {@code extraPrefixes}.
     */
    public static OWLClassExpression parseClassExpression(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> extraPrefixes, String ref, boolean strict) {
        return HeadlessEntityResolver.parseClassExpression(active, closure, extraPrefixes, ref, strict);
    }

    /** Parse a class expression while also recognizing entities declared in the same pending batch. */
    public static OWLClassExpression parseClassExpression(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> extraPrefixes, String ref, boolean strict,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
        return HeadlessEntityResolver.parseClassExpression(
                active, closure, extraPrefixes, ref, strict, batchDeclared);
    }

    /** Parse a named datatype or Manchester data range. */
    public static OWLDataRange parseDataRange(OWLOntology active, Set<OWLOntology> closure,
            String ref) {
        return HeadlessEntityResolver.parseDataRange(active, closure, ref);
    }

    /** Full {@code get_ontology_context} result map matching live Protégé output schema. */
    public static Map<String, Object> ontologyContext(OWLOntology active, Set<OWLOntology> closure,
            Path documentPath, Map<String, Object> reasonerState, int limit, String writeProtection) {
        return HeadlessEntityCards.ontologyContext(
                active, closure, documentPath, reasonerState, limit, writeProtection);
    }

    /** Search entities across {@code closure} with lexical ranking, explanation, and grounding fields. */
    public static Map<String, Object> searchEntities(OWLOntology active, Set<OWLOntology> closure,
            String query, String type, int offset, int limit) {
        return HeadlessEntitySearcher.searchEntities(active, closure, query, type, offset, limit);
    }

    public static Map<String, Object> searchEntities(OWLOntology active, Set<OWLOntology> closure,
            String query, String type, int offset, int limit,
            boolean includeDefinitions, String domainFilter, String rangeFilter) {
        return HeadlessEntitySearcher.searchEntities(
                active, closure, query, type, offset, limit,
                includeDefinitions, domainFilter, rangeFilter);
    }

    public static Map<String, Object> searchEntitiesBatch(OWLOntology active, Set<OWLOntology> closure,
            List<String> queries, String type, int offset, int limit,
            boolean includeDefinitions, String domainFilter, String rangeFilter) {
        return HeadlessEntitySearcher.searchEntitiesBatch(
                active, closure, queries, type, offset, limit,
                includeDefinitions, domainFilter, rangeFilter);
    }

    public static String compactDefinition(OWLEntity entity, Set<OWLOntology> closure) {
        return HeadlessEntitySearcher.compactDefinition(entity, closure);
    }

    public static boolean matchesDomainRange(OWLEntity entity, Set<OWLOntology> closure,
            String domainFilter, String rangeFilter,
            Function<OWLClass, String> classLabeler) {
        return HeadlessEntitySearcher.matchesDomainRange(
                entity, closure, domainFilter, rangeFilter, classLabeler);
    }

    /** Full {@code get_entity} lookup supporting IRIs, CURIEs, short forms, and labels (pun-aware). */
    public static Map<String, Object> getEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref) {
        return HeadlessEntityCards.getEntity(active, closure, ref);
    }

    /** Full {@code get_entity_context} cards matching live Protégé structure. */
    public static Map<String, Object> entityContext(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int limit) {
        return HeadlessEntityCards.entityContext(active, closure, ref, includeImports, limit);
    }

    public static Map<String, Object> entityContext(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int limit,
            EntityContextService.Options options, OWLReasoner reasoner, String reasonerStatus) {
        return HeadlessEntityCards.entityContext(
                active, closure, ref, includeImports, limit, options, reasoner, reasonerStatus);
    }

    public static Map<String, Object> entityContextBatch(OWLOntology active, Set<OWLOntology> closure,
            List<String> refs, boolean includeImports, int limit,
            EntityContextService.Options options, OWLReasoner reasoner, String reasonerStatus) {
        return HeadlessEntityCards.entityContextBatch(
                active, closure, refs, includeImports, limit, options, reasoner, reasonerStatus);
    }

    /** Full {@code get_axioms_for_entity} paginated response matching live Protégé structure. */
    public static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int offset, int limit) {
        return HeadlessEntityCards.axiomsForEntity(active, closure, ref, includeImports, offset, limit);
    }

    public static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int offset, int limit,
            boolean includeLogicalRenderings) {
        return HeadlessEntityCards.axiomsForEntity(
                active, closure, ref, includeImports, offset, limit, includeLogicalRenderings);
    }

    public static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int offset, int limit,
            boolean includeLogicalRenderings, String folStyle) {
        return HeadlessEntityCards.axiomsForEntity(
                active, closure, ref, includeImports, offset, limit, includeLogicalRenderings, folStyle);
    }

    public static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            Set<OWLOntology> loadedOntologies,
            String ref, boolean includeImports, WorkspaceScope requestedScope,
            boolean includeOntologySource, int offset, int limit,
            boolean includeLogicalRenderings, String folStyle) {
        return HeadlessEntityCards.axiomsForEntity(
                active, closure, loadedOntologies, ref, includeImports, requestedScope,
                includeOntologySource, offset, limit, includeLogicalRenderings, folStyle);
    }

    /**
     * Deterministic ordering of the entities sharing one IRI (punning): class first, then properties,
     * individual, datatype. Lets callers pick a stable primary instead of a hash-order accident.
     */
    public static List<OWLEntity> orderPuns(Collection<? extends OWLEntity> entities) {
        return HeadlessEntityCards.orderPuns(entities);
    }

    public static String preferredLabel(OWLEntity entity, Set<OWLOntology> closure) {
        return HeadlessEntityCards.preferredLabel(entity, closure);
    }
}
