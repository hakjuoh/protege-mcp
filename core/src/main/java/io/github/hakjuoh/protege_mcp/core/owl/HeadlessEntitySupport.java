package io.github.hakjuoh.protege_mcp.core.owl;

import java.nio.file.Files;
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
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.expression.OWLEntityChecker;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataPropertyExpression;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObject;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.search.EntitySearcher;
import org.semanticweb.owlapi.util.ShortFormProvider;
import org.semanticweb.owlapi.util.mansyntax.ManchesterOWLSyntaxParser;
import org.semanticweb.owlapi.vocab.OWL2Datatype;

import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl;

/**
 * Protégé-free entity rendering, grounding, prefix management, Manchester parsing, and read/context
 * query operations shared by headless session services and parity tools.
 */
public final class HeadlessEntitySupport {

    private static final String SKOS_PREF_LABEL =
            io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.SKOS_PREF_LABEL;
    private static final String SKOS_ALT_LABEL =
            io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.SKOS_ALT_LABEL;
    private static final Pattern CURIE_PATTERN =
            Pattern.compile("(?<![\\w:<\"'])([A-Za-z_][\\w.-]*):([\\w][\\w.-]*)");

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
        if (entity instanceof org.semanticweb.owlapi.model.OWLClass cls) {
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

    /** Canonical annotation JSON: {@code {property, property_iri, value|value_iri, lang?, datatype?}}. */
    public static Map<String, Object> annotationJson(OWLAnnotation ann, Set<OWLOntology> closure) {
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

    private static <T> Map<String, Object> page(List<T> sorted, int offset, int limit,
            Function<T, Map<String, Object>> toJson) {
        int total = sorted.size();
        int off = Math.min(Math.max(0, offset), total);
        int max = Math.max(0, limit);
        int end = (int) Math.min((long) total, (long) off + max);
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = off; i < end; i++) {
            items.add(toJson.apply(sorted.get(i)));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", total);
        m.put("offset", off);
        m.put("returned", items.size());
        m.put("items", items);
        if (!items.isEmpty() && off + items.size() < total) {
            m.put("next_offset", off + items.size());
        }
        return m;
    }

    /** Extract merged prefix map from an ontology's format plus standard Semantic Web prefixes. */
    public static Map<String, String> prefixes(OWLOntology active) {
        return prefixes(active, Map.of());
    }

    /**
     * Extract merged prefix map combining ontology format prefixes, explicit caller/policy prefixes
     * (with normalized prefix keys), and standard Semantic Web fallbacks.
     */
    public static Map<String, String> prefixes(OWLOntology active,
            Map<String, String> extraPrefixes) {
        Map<String, String> map = new TreeMap<>();
        if (active != null) {
            OWLOntologyManager mgr = active.getOWLOntologyManager();
            OWLDocumentFormat fmt = mgr.getOntologyFormat(active);
            if (fmt instanceof PrefixDocumentFormat pf) {
                pf.getPrefixName2PrefixMap().forEach((k, v) -> putNormalizedPrefix(map, k, v));
            }
        }
        if (extraPrefixes != null) {
            extraPrefixes.forEach((k, v) -> putNormalizedPrefix(map, k, v));
        }
        map.putIfAbsent("rdf", "http://www.w3.org/1999/02/22-rdf-syntax-ns#");
        map.putIfAbsent("rdfs", "http://www.w3.org/2000/01/rdf-schema#");
        map.putIfAbsent("owl", "http://www.w3.org/2002/07/owl#");
        map.putIfAbsent("xsd", "http://www.w3.org/2001/XMLSchema#");
        map.putIfAbsent("skos", "http://www.w3.org/2004/02/skos/core#");
        return map;
    }

    private static void putNormalizedPrefix(Map<String, String> target, String rawKey,
            String namespace) {
        if (rawKey == null || namespace == null || namespace.isBlank()) {
            return;
        }
        String key = rawKey.endsWith(":") ? rawKey.substring(0, rawKey.length() - 1) : rawKey;
        key = key.trim();
        if (!key.isEmpty()) {
            target.put(key, namespace);
        }
    }

    /** Resolve an IRI or CURIE reference against prefix map, returning null if not IRI/CURIE. */
    public static IRI expandIriOrCurie(String ref, Map<String, String> prefixes) {
        if (ref == null) {
            return null;
        }
        String trimmed = stripAngleBrackets(ref.trim());
        if (trimmed.isEmpty()) {
            return null;
        }
        int colon = trimmed.indexOf(':');
        if (colon > 0 && !trimmed.contains(" ") && !trimmed.startsWith("http:")
                && !trimmed.startsWith("https:") && !trimmed.startsWith("urn:")
                && !trimmed.startsWith("file:")) {
            String prefix = trimmed.substring(0, colon);
            String ns = prefixes.get(prefix);
            if (ns != null) {
                return IRI.create(ns + trimmed.substring(colon + 1));
            }
        }
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")
                || trimmed.startsWith("urn:") || trimmed.startsWith("file:")) {
            return IRI.create(trimmed);
        }
        return null;
    }

    /** Find all punned/named entities matching {@code ref} in {@code closure}. */
    public static Set<OWLEntity> findEntities(OWLOntology active, Set<OWLOntology> closure,
            String ref) {
        if (ref == null || ref.isBlank()) {
            return Collections.emptySet();
        }
        String trimmed = stripOuterQuotes(ref.trim());
        Map<String, String> prefixes = prefixes(active);
        IRI explicit = expandIriOrCurie(trimmed, prefixes);
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        if (explicit != null) {
            Set<OWLEntity> inClosure = new LinkedHashSet<>();
            for (OWLOntology ont : closure) {
                inClosure.addAll(ont.getEntitiesInSignature(explicit));
            }
            if (explicit.equals(df.getOWLThing().getIRI())) {
                inClosure.add(df.getOWLThing());
            } else if (explicit.equals(df.getOWLNothing().getIRI())) {
                inClosure.add(df.getOWLNothing());
            } else if (explicit.equals(df.getOWLTopObjectProperty().getIRI())) {
                inClosure.add(df.getOWLTopObjectProperty());
            } else if (explicit.equals(df.getOWLTopDataProperty().getIRI())) {
                inClosure.add(df.getOWLTopDataProperty());
            }
            return inClosure;
        }
        return new LinkedHashSet<>(findNamedMatches(closure, trimmed, OWLEntity.class));
    }

    /** Find all entities in {@code closure} matching {@code lookup} by short form, rdfs:label, or skos:prefLabel. */
    private static List<OWLEntity> findNamedMatches(Set<OWLOntology> closure, String lookup,
            Class<? extends OWLEntity> expectedType) {
        if (lookup == null || lookup.isBlank()) {
            return List.of();
        }
        Map<IRI, Set<OWLEntity>> byIri = new LinkedHashMap<>();
        Set<IRI> matchedIris = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLEntity entity : ont.getSignature()) {
                if (expectedType != null && !expectedType.isInstance(entity)) {
                    continue;
                }
                IRI iri = entity.getIRI();
                byIri.computeIfAbsent(iri, k -> new LinkedHashSet<>()).add(entity);
                if (EntityResolutionSupport.shortForm(iri).equals(lookup)) {
                    matchedIris.add(iri);
                }
            }
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!ax.getValue().asLiteral().isPresent()) {
                    continue;
                }
                OWLAnnotationProperty prop = ax.getProperty();
                if (!prop.isLabel() && !SKOS_PREF_LABEL.equals(prop.getIRI().toString())) {
                    continue;
                }
                String literal = ax.getValue().asLiteral().get().getLiteral();
                if (lookup.equals(literal) && ax.getSubject() instanceof IRI subjectIri) {
                    if (byIri.containsKey(subjectIri)) {
                        matchedIris.add(subjectIri);
                    }
                }
            }
        }
        List<OWLEntity> out = new ArrayList<>();
        for (IRI iri : matchedIris) {
            out.addAll(byIri.getOrDefault(iri, Set.of()));
        }
        return out;
    }

    private static Class<? extends OWLEntity> entityTypeClass(EntityType<?> entityType) {
        if (entityType == EntityType.CLASS) return OWLClass.class;
        if (entityType == EntityType.OBJECT_PROPERTY) return OWLObjectProperty.class;
        if (entityType == EntityType.DATA_PROPERTY) return OWLDataProperty.class;
        if (entityType == EntityType.ANNOTATION_PROPERTY) return OWLAnnotationProperty.class;
        if (entityType == EntityType.NAMED_INDIVIDUAL) return OWLNamedIndividual.class;
        if (entityType == EntityType.DATATYPE) return OWLDatatype.class;
        return OWLEntity.class;
    }

    /**
     * Resolve one entity by IRI, CURIE, short form, or label, enforcing {@code strict=true}
     * {@code ambiguous_entity} rejection across all matching entities in {@code closure}.
     */
    public static <T extends OWLEntity> T resolveEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, EntityType<T> entityType, boolean strict, boolean createIfExplicitIri) {
        if (ref == null || ref.isBlank()) {
            throw new ResolutionException("invalid_request", "Entity reference must not be blank.",
                    Map.of(), false);
        }
        String trimmed = stripOuterQuotes(ref.trim());
        Map<String, String> prefixes = prefixes(active);
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        IRI explicit = expandIriOrCurie(trimmed, prefixes);
        if (explicit != null) {
            if (entityType == null) {
                for (OWLOntology ont : closure) {
                    Set<OWLEntity> matches = ont.getEntitiesInSignature(explicit);
                    if (!matches.isEmpty()) {
                        @SuppressWarnings("unchecked")
                        T first = (T) matches.iterator().next();
                        return first;
                    }
                }
                throw new ResolutionException("entity_not_found",
                        "No entity found for '" + ref + "'.", Map.of(), false);
            }
            return df.getOWLEntity(entityType, explicit);
        }

        List<OWLEntity> typedMatches = findNamedMatches(closure, trimmed,
                entityType == null ? OWLEntity.class : entityTypeClass(entityType));
        if (strict) {
            var ambiguity = EntityResolutionSupport.checkAmbiguity(
                    closure, active, trimmed,
                    entityType == null ? OWLEntity.class : entityTypeClass(entityType),
                    entityType == null ? "entity" : entityType.getName().toLowerCase(Locale.ROOT),
                    typedMatches);
            if (ambiguity.isPresent()) {
                var report = ambiguity.get();
                throw new ResolutionException("ambiguous_entity", report.message(),
                        report.details(), false);
            }
        }
        if (!typedMatches.isEmpty()) {
            @SuppressWarnings("unchecked")
            T resolved = (T) typedMatches.get(0);
            return resolved;
        }
        if (strict || !createIfExplicitIri) {
            throw new ResolutionException("not_found",
                    "No " + (entityType == null ? "entity" : entityType.getName().toLowerCase(Locale.ROOT))
                            + " found for '" + ref + "'. Pass a full IRI or registered CURIE.",
                    Map.of("reference", ref), false);
        }
        String base = baseNamespace(active);
        return df.getOWLEntity(entityType, IRI.create(base + urlSafeLocal(trimmed)));
    }

    /** Parse a named class or Manchester OWL class expression cleanly with optional strict ambiguity check. */
    public static OWLClassExpression parseClassExpression(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        return parseClassExpression(active, closure, Map.of(), ref, strict);
    }

    /**
     * Parse a named class or Manchester OWL class expression using ontology format prefixes merged
     * with explicit policy/caller {@code extraPrefixes}.
     */
    public static OWLClassExpression parseClassExpression(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> extraPrefixes, String ref, boolean strict) {
        if (ref == null || ref.isBlank()) {
            throw new ResolutionException("invalid_request", "Class expression must not be blank.",
                    Map.of(), false);
        }
        String trimmed = ref.trim();
        Map<String, String> prefixes = prefixes(active, extraPrefixes);
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        IRI explicit = expandIriOrCurie(trimmed, prefixes);
        if (explicit != null) {
            return df.getOWLClass(explicit);
        }
        List<OWLClass> matchingClasses = findNamedMatches(closure, stripOuterQuotes(trimmed), OWLClass.class)
                .stream()
                .map(OWLEntity::asOWLClass)
                .toList();
        if (strict) {
            var ambiguity = EntityResolutionSupport.checkAmbiguity(
                    closure, active, trimmed, OWLClass.class, "class", matchingClasses);
            if (ambiguity.isPresent()) {
                var report = ambiguity.get();
                throw new ResolutionException("ambiguous_entity", report.message(),
                        report.details(), false);
            }
        }
        if (matchingClasses.size() == 1 && !looksCompoundManchester(trimmed)) {
            return matchingClasses.get(0);
        }
        try {
            ManchesterOWLSyntaxParser parser = OWLManager.createManchesterParser();
            parser.setDefaultOntology(active);
            parser.setOWLEntityChecker(entityChecker(active, closure, prefixes, strict));
            parser.setStringToParse(expandCuriesInText(trimmed, prefixes));
            return parser.parseClassExpression();
        } catch (ResolutionException rethrow) {
            throw rethrow;
        } catch (RuntimeException parseErr) {
            if (matchingClasses.size() == 1) {
                return matchingClasses.get(0);
            }
            throw new ResolutionException("invalid_request",
                    "Could not resolve class or Manchester expression '" + ref + "': "
                            + parseErr.getMessage(),
                    Map.of("expression", ref), false);
        }
    }

    /** Parse a named datatype or Manchester data range. */
    public static OWLDataRange parseDataRange(OWLOntology active, Set<OWLOntology> closure,
            String ref) {
        if (ref == null || ref.isBlank()) {
            throw new ResolutionException("invalid_request", "Data range must not be blank.",
                    Map.of(), false);
        }
        String trimmed = ref.trim();
        Map<String, String> prefixes = prefixes(active);
        IRI explicit = expandIriOrCurie(trimmed, prefixes);
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        if (explicit != null) {
            return df.getOWLDatatype(explicit);
        }
        OWL2Datatype builtIn = findBuiltInDatatype(trimmed);
        if (builtIn != null) {
            return df.getOWLDatatype(builtIn.getIRI());
        }
        try {
            ManchesterOWLSyntaxParser parser = OWLManager.createManchesterParser();
            parser.setDefaultOntology(active);
            parser.setOWLEntityChecker(entityChecker(active, closure, false));
            parser.setStringToParse(expandCuriesInText(trimmed, prefixes));
            return parser.parseDataRange();
        } catch (RuntimeException parseErr) {
            throw new ResolutionException("invalid_request",
                    "Could not parse data range '" + ref + "': " + parseErr.getMessage(),
                    Map.of("data_range", ref), false);
        }
    }

    /** Full {@code get_ontology_context} result map matching live Protégé output schema. */
    public static Map<String, Object> ontologyContext(OWLOntology active, Set<OWLOntology> closure,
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
            ontologyAnnotations.add(annotationJson(ann, closure));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("active_ontology", activeMap);
        result.put("counts", counts);
        result.put("imports", imports);
        result.put("ontology_annotations", ontologyAnnotations);
        result.put("root_classes", entityList(rootClasses(active), closure, limit));
        result.put("object_properties",
                entityList(active.getObjectPropertiesInSignature(), closure, limit));
        result.put("data_properties",
                entityList(active.getDataPropertiesInSignature(), closure, limit));
        result.put("reasoner", reasonerState);
        result.put("prefixes", prefixes(active));
        result.put("write_protection", writeProtection);
        result.put("note", "Asserted structure. Use get_entity_context for a term, validate_ontology "
                + "for quality issues, run_reasoner for inferences.");
        return result;
    }

    private record RankedHit(OWLEntity entity, double score, String type, String source,
            String value, String property, String language) {
    }

    /** Search entities across {@code closure} with lexical ranking, explanation, and grounding fields. */
    public static Map<String, Object> searchEntities(OWLOntology active, Set<OWLOntology> closure,
            String query, String type, int offset, int limit) {
        return searchEntities(active, closure, query, type, offset, limit, false, null, null);
    }

    public static Map<String, Object> searchEntities(OWLOntology active, Set<OWLOntology> closure,
            String query, String type, int offset, int limit,
            boolean includeDefinitions, String domainFilter, String rangeFilter) {
        String q = query == null ? "" : query.trim();
        StructuredEntityType parsedType = StructuredEntityType.parseFilterStrict(type);
        String normType = parsedType == null ? "all" : parsedType.wireName();
        Set<OWLEntity> candidates = allEntitiesByType(closure, parsedType);
        if ((domainFilter != null && !domainFilter.isBlank())
                || (rangeFilter != null && !rangeFilter.isBlank())) {
            // A registered-prefix CURIE ("xsd:string", "ex:Person") or <full IRI> filter is expanded first;
            // otherwise it matches neither the full IRI nor a substring of the short form.
            Map<String, String> filterPrefixes = prefixes(active);
            String domainIri = expandFilterIri(domainFilter, filterPrefixes);
            String rangeIri = expandFilterIri(rangeFilter, filterPrefixes);
            Set<OWLEntity> filtered = new LinkedHashSet<>();
            for (OWLEntity e : candidates) {
                if (matchesDomainRange(e, closure, domainIri, rangeIri)) {
                    filtered.add(e);
                }
            }
            candidates = filtered;
        }

        boolean wildcardAll = q.isEmpty() || q.chars().allMatch(c -> c == '*');
        boolean hasWildcard = !wildcardAll && q.indexOf('*') >= 0;
        String qLower = wildcardAll ? "" : q.toLowerCase(Locale.ROOT);
        String[] tokens = (!wildcardAll && !hasWildcard && qLower.contains(" "))
                ? qLower.split("\\s+") : new String[0];
        IRI curieIri = (!wildcardAll && !hasWildcard) ? expandIriOrCurie(q, prefixes(active)) : null;
        String expandedCurie = curieIri == null ? null : curieIri.toString();
        String expandedCurieLower = expandedCurie == null ? null : expandedCurie.toLowerCase(Locale.ROOT);
        AnnotationRoles annotationRoles = null;
        List<RankedHit> ranked = new ArrayList<>();
        Map<String, Set<String>> exactLabelOwners = new LinkedHashMap<>();

        for (OWLEntity entity : candidates) {
            if (entity.isBuiltIn() && !qLower.contains("thing") && !qLower.contains("nothing")
                    && !wildcardAll) {
                continue;
            }
            String iri = entity.getIRI().toString();
            String shortForm = entity.getIRI().getShortForm();
            String pref = preferredLabel(entity, closure);
            List<Map<String, String>> labels = lexicalValues(entity, closure);

            for (Map<String, String> lv : labels) {
                exactLabelOwners.computeIfAbsent(lv.get("value").toLowerCase(Locale.ROOT),
                        k -> new LinkedHashSet<>()).add(iri);
            }
            if (shortForm != null && !shortForm.isBlank()) {
                exactLabelOwners.computeIfAbsent(shortForm.toLowerCase(Locale.ROOT),
                        k -> new LinkedHashSet<>()).add(iri);
            }

            if (wildcardAll) {
                ranked.add(new RankedHit(entity, 1.0, "wildcard", "iri_short_form",
                        display(entity, closure), null, null));
                continue;
            }

            RankedHit bestHit = null;
            if (hasWildcard) {
                for (Map<String, String> lv : labels) {
                    String val = lv.get("value");
                    if (wildcardMatches(val.toLowerCase(Locale.ROOT), qLower)) {
                        bestHit = new RankedHit(entity, 40.0, "fallback",
                                lv.get("source"), val, lv.get("property"), lv.get("lang"));
                        break;
                    }
                }
                if (bestHit == null && shortForm != null
                        && wildcardMatches(shortForm.toLowerCase(Locale.ROOT), qLower)) {
                    bestHit = new RankedHit(entity, 40.0, "fallback", "iri_short_form",
                            shortForm, null, null);
                } else if (bestHit == null && wildcardMatches(iri.toLowerCase(Locale.ROOT), qLower)) {
                    bestHit = new RankedHit(entity, 40.0, "fallback", "iri", iri, null, null);
                }
            } else if (iri.equalsIgnoreCase(q)
                    || (expandedCurie != null && iri.equalsIgnoreCase(expandedCurie))) {
                bestHit = new RankedHit(entity, 100.0, "exact_iri", "iri", iri, null, null);
            } else if (shortForm != null && shortForm.equalsIgnoreCase(q)) {
                bestHit = new RankedHit(entity, 95.0, "exact_short_form", "iri_short_form",
                        shortForm, null, null);
            } else if (pref != null && pref.equalsIgnoreCase(q)) {
                bestHit = new RankedHit(entity, 92.0, "exact_label", "rdfs:label", pref,
                        "http://www.w3.org/2000/01/rdf-schema#label", null);
            } else {
                for (Map<String, String> lv : labels) {
                    String val = lv.get("value");
                    if (val.equalsIgnoreCase(q)) {
                        bestHit = new RankedHit(entity, 90.0, "exact_synonym",
                                lv.get("source"), val, lv.get("property"), lv.get("lang"));
                        break;
                    }
                    String valLower = val.toLowerCase(Locale.ROOT);
                    if (valLower.contains(qLower)) {
                        double sc = valLower.startsWith(qLower) ? 75.0 : 60.0;
                        if (bestHit == null || sc > bestHit.score()) {
                            bestHit = new RankedHit(entity, sc, "substring_label",
                                    lv.get("source"), val, lv.get("property"), lv.get("lang"));
                        }
                    }
                }
                if (bestHit == null && shortForm != null
                        && shortForm.toLowerCase(Locale.ROOT).contains(qLower)) {
                    bestHit = new RankedHit(entity,
                            shortForm.toLowerCase(Locale.ROOT).startsWith(qLower) ? 70.0 : 55.0,
                            "substring_short_form", "iri_short_form", shortForm, null, null);
                } else if (bestHit == null && (iri.toLowerCase(Locale.ROOT).contains(qLower)
                        || (expandedCurieLower != null
                                && iri.toLowerCase(Locale.ROOT).contains(expandedCurieLower)))) {
                    bestHit = new RankedHit(entity, 40.0, "substring_iri", "iri", iri, null, null);
                } else if (bestHit == null && tokens.length >= 2) {
                    for (Map<String, String> lv : labels) {
                        String val = lv.get("value");
                        if (matchesAllTokens(val.toLowerCase(Locale.ROOT), tokens)) {
                            bestHit = new RankedHit(entity, 40.0, "fallback",
                                    lv.get("source"), val, lv.get("property"), lv.get("lang"));
                            break;
                        }
                    }
                    if (bestHit == null && shortForm != null
                            && matchesAllTokens(shortForm.toLowerCase(Locale.ROOT), tokens)) {
                        bestHit = new RankedHit(entity, 40.0, "fallback", "iri_short_form",
                                shortForm, null, null);
                    }
                }
            }
            if (bestHit == null && includeDefinitions) {
                if (annotationRoles == null) {
                    annotationRoles = annotationRoles(closure);
                }
                bestHit = searchLiteralAnnotations(entity, closure, qLower, hasWildcard, tokens,
                        annotationRoles);
            }
            if (bestHit != null) {
                ranked.add(bestHit);
            }
        }

        ranked.sort(Comparator.comparingDouble(RankedHit::score).reversed()
                .thenComparing(h -> display(h.entity(), closure).toLowerCase(Locale.ROOT))
                .thenComparing(h -> h.entity().getIRI().toString()));

        int total = ranked.size();
        int off = Math.min(Math.max(0, offset), total);
        int max = Math.max(0, limit);
        int end = (int) Math.min((long) total, (long) off + max);

        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> exactCollisionIris = (wildcardAll || hasWildcard)
                ? Set.of()
                : exactLabelOwners.getOrDefault(qLower, Set.of());
        for (int i = off; i < end; i++) {
            RankedHit hit = ranked.get(i);
            Map<String, Object> item = entityJson(hit.entity(), closure);
            item.put("score", hit.score());
            item.put("match_type", hit.type());
            item.put("match_source", hit.source());
            item.put("matched_value", hit.value());
            if (hit.property() != null) {
                item.put("matched_property", hit.property());
            }
            item.put("language", hit.language());
            item.put("collision", exactCollisionIris.size() > 1
                    && exactCollisionIris.contains(hit.entity().getIRI().toString()));
            if (includeDefinitions) {
                String def = compactDefinition(hit.entity(), closure);
                if (def != null) {
                    item.put("definition", def);
                }
            }
            items.add(item);
        }

        boolean exactCollision = exactCollisionIris.size() > 1;
        OWLEntity best = !wildcardAll && !hasWildcard && !ranked.isEmpty() && !exactCollision
                ? ranked.get(0).entity() : null;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", query == null ? "" : query);
        out.put("type", normType);
        out.put("count", total);
        out.put("offset", off);
        out.put("returned", items.size());
        out.put("items", items);
        if (!items.isEmpty() && off + items.size() < total) {
            out.put("next_offset", off + items.size());
        }
        out.put("would_mint", !wildcardAll && best == null && !exactCollision);
        out.put("best_match", best == null ? null : best.getIRI().toString());
        out.put("mint_blocked_by_collision", exactCollision);
        return out;
    }

    /** Definition/example/note annotation-property sets, resolved once per search (each resolve scans the closure). */
    private record AnnotationRoles(Set<String> defProps, Set<String> exampleProps, Set<String> noteProps) {
    }

    private static AnnotationRoles annotationRoles(Set<OWLOntology> closure) {
        return new AnnotationRoles(
                io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.resolveDefinitionProperties(
                        closure, io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.PolicyHints.NONE),
                io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.resolveExampleProperties(closure),
                io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.resolveNoteProperties(closure));
    }

    private static RankedHit searchLiteralAnnotations(OWLEntity entity, Set<OWLOntology> closure,
            String qLower, boolean hasWildcard, String[] tokens, AnnotationRoles roles) {
        Set<String> defProps = roles.defProps();
        Set<String> exampleProps = roles.exampleProps();
        Set<String> noteProps = roles.noteProps();
        RankedHit fallback = null;
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(entity.getIRI())) {
                if (!(ax.getValue() instanceof OWLLiteral lit)) {
                    continue;
                }
                String propIri = ax.getProperty().getIRI().toString();
                if (ax.getProperty().isLabel()
                        || SKOS_PREF_LABEL.equals(propIri)
                        || SKOS_ALT_LABEL.equals(propIri)) {
                    continue;
                }
                String source;
                if (defProps.contains(propIri)) {
                    source = "definition";
                } else if (exampleProps.contains(propIri)) {
                    source = "example";
                } else if (noteProps.contains(propIri)) {
                    source = "explanatory_note";
                } else {
                    source = "annotation";
                }
                String raw = lit.getLiteral();
                String rawLower = raw.toLowerCase(Locale.ROOT);
                boolean matched = hasWildcard
                        ? wildcardMatches(rawLower, qLower)
                        : (rawLower.contains(qLower) || matchesAllTokens(rawLower, tokens));
                if (matched) {
                    String snippet = raw.length() > 160 ? raw.substring(0, 160) + "…" : raw;
                    RankedHit hit = new RankedHit(entity, 10.0, "fallback", source,
                            snippet, propIri, lit.getLang());
                    if (!"annotation".equals(source)) {
                        return hit;
                    }
                    if (fallback == null) {
                        fallback = hit;
                    }
                }
            }
        }
        return fallback;
    }

    private static boolean matchesAllTokens(String candidate, String[] tokens) {
        if (candidate == null || candidate.isEmpty() || tokens == null || tokens.length < 2) {
            return false;
        }
        for (String token : tokens) {
            if (!token.isEmpty() && !candidate.contains(token)) {
                return false;
            }
        }
        return true;
    }

    private static boolean wildcardMatches(String candidate, String pattern) {
        if (candidate == null || pattern == null || pattern.isEmpty()) {
            return false;
        }
        String[] parts = pattern.split("\\*", -1);
        if (parts.length == 1) {
            return candidate.contains(pattern);
        }
        int pos = 0;
        if (!parts[0].isEmpty()) {
            if (!candidate.startsWith(parts[0])) {
                return false;
            }
            pos = parts[0].length();
        }
        for (int i = 1; i < parts.length - 1; i++) {
            String mid = parts[i];
            if (mid.isEmpty()) {
                continue;
            }
            int found = candidate.indexOf(mid, pos);
            if (found < 0) {
                return false;
            }
            pos = found + mid.length();
        }
        String tail = parts[parts.length - 1];
        if (!tail.isEmpty()) {
            return pos <= candidate.length() - tail.length() && candidate.endsWith(tail);
        }
        return true;
    }

    public static Map<String, Object> searchEntitiesBatch(OWLOntology active, Set<OWLOntology> closure,
            List<String> queries, String type, int offset, int limit,
            boolean includeDefinitions, String domainFilter, String rangeFilter) {
        List<Map<String, Object>> results = new ArrayList<>();
        int totalMatches = 0;
        for (String q : queries) {
            Map<String, Object> single = searchEntities(
                    active, closure, q, type, offset, limit, includeDefinitions, domainFilter, rangeFilter);
            results.add(single);
            Object c = single.get("count");
            if (c instanceof Number n) {
                totalMatches += n.intValue();
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("results", results);
        out.put("query_count", results.size());
        out.put("total_matches", totalMatches);
        return out;
    }

    public static String compactDefinition(OWLEntity entity, Set<OWLOntology> closure) {
        Set<String> defProps = io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary
                .resolveDefinitionProperties(closure,
                        io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.PolicyHints.NONE);
        String commentFallback = null;
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(entity.getIRI())) {
                if (ax.getValue() instanceof OWLLiteral lit) {
                    OWLAnnotationProperty prop = ax.getProperty();
                    if (!io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary
                            .isDefinitionProperty(prop, defProps)) {
                        continue;
                    }
                    String val = lit.getLiteral().trim().replaceAll("\\s+", " ");
                    if (val.isEmpty()) {
                        continue;
                    }
                    String clipped = val.length() <= 240 ? val : val.substring(0, 237) + "...";
                    if (!prop.isComment()) {
                        return clipped;
                    }
                    if (commentFallback == null) {
                        commentFallback = clipped;
                    }
                }
            }
        }
        return commentFallback;
    }

    private static String expandFilterIri(String filter, Map<String, String> prefixes) {
        if (filter == null || filter.isBlank()) {
            return filter;
        }
        IRI iri = expandIriOrCurie(filter, prefixes);
        return iri == null ? filter : iri.toString();
    }

    private static boolean matchesDomainRange(OWLEntity entity, Set<OWLOntology> closure,
            String domainFilter, String rangeFilter) {
        return matchesDomainRange(entity, closure, domainFilter, rangeFilter,
                cls -> preferredLabel(cls, closure));
    }

    public static boolean matchesDomainRange(OWLEntity entity, Set<OWLOntology> closure,
            String domainFilter, String rangeFilter,
            java.util.function.Function<OWLClass, String> classLabeler) {
        if (domainFilter != null && !domainFilter.isBlank()) {
            if (!entity.isOWLObjectProperty() && !entity.isOWLDataProperty()) {
                return false;
            }
            Collection<OWLClassExpression> domains = entity.isOWLObjectProperty()
                    ? EntitySearcher.getDomains(entity.asOWLObjectProperty(), closure)
                    : EntitySearcher.getDomains(entity.asOWLDataProperty(), closure);
            if (!matchesClassExprFilter(domains, domainFilter.trim(), classLabeler)) {
                return false;
            }
        }
        if (rangeFilter != null && !rangeFilter.isBlank()) {
            if (entity.isOWLObjectProperty()) {
                if (!matchesClassExprFilter(
                        EntitySearcher.getRanges(entity.asOWLObjectProperty(), closure),
                        rangeFilter.trim(), classLabeler)) {
                    return false;
                }
            } else if (entity.isOWLDataProperty()) {
                String rf = rangeFilter.trim().toLowerCase(Locale.ROOT);
                boolean matched = false;
                for (OWLDataRange dr : EntitySearcher.getRanges(entity.asOWLDataProperty(), closure)) {
                    if (dr.isDatatype()) {
                        OWLDatatype dt = dr.asOWLDatatype();
                        if (dt.getIRI().toString().equalsIgnoreCase(rf)
                                || dt.getIRI().getShortForm().toLowerCase(Locale.ROOT).contains(rf)) {
                            matched = true;
                            break;
                        }
                    }
                }
                if (!matched) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesClassExprFilter(Collection<OWLClassExpression> exprs,
            String filter, java.util.function.Function<OWLClass, String> classLabeler) {
        String fl = filter.toLowerCase(Locale.ROOT);
        for (OWLClassExpression expr : exprs) {
            if (!expr.isAnonymous()) {
                OWLClass cls = expr.asOWLClass();
                if (cls.getIRI().toString().equalsIgnoreCase(filter)
                        || cls.getIRI().getShortForm().toLowerCase(Locale.ROOT).contains(fl)) {
                    return true;
                }
                String pref = classLabeler == null ? null : classLabeler.apply(cls);
                if (pref != null && pref.toLowerCase(Locale.ROOT).contains(fl)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Full {@code get_entity} lookup supporting IRIs, CURIEs, short forms, and labels (pun-aware). */
    public static Map<String, Object> getEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref) {
        Set<OWLEntity> found = findEntities(active, closure, ref);
        if (found.isEmpty()) {
            throw new ResolutionException("not_found", "No entity found for '" + ref + "'.",
                    Map.of("entity", ref), false);
        }
        List<Map<String, Object>> matches = new ArrayList<>();
        for (OWLEntity entity : found) {
            matches.add(entityJson(entity, closure));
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
    public static Map<String, Object> entityContext(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int limit) {
        return entityContext(active, closure, ref, includeImports, limit,
                EntityContextService.Options.defaults(), null, null);
    }

    public static Map<String, Object> entityContext(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int limit,
            EntityContextService.Options options,
            org.semanticweb.owlapi.reasoner.OWLReasoner reasoner,
            String reasonerStatus) {
        Set<OWLEntity> found = findEntities(active, closure, ref);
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

    public static Map<String, Object> entityContextBatch(OWLOntology active, Set<OWLOntology> closure,
            List<String> refs, boolean includeImports, int limit,
            EntityContextService.Options options,
            org.semanticweb.owlapi.reasoner.OWLReasoner reasoner,
            String reasonerStatus) {
        Set<OWLOntology> scope = includeImports ? closure : Collections.singleton(active);
        List<Map<String, Object>> cards = new ArrayList<>();
        List<String> notFound = new ArrayList<>();
        for (String ref : refs) {
            Set<OWLEntity> found = findEntities(active, closure, ref);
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
    public static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int offset, int limit) {
        return axiomsForEntity(active, closure, ref, includeImports, offset, limit, false);
    }

    public static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int offset, int limit,
            boolean includeLogicalRenderings) {
        return axiomsForEntity(active, closure, ref, includeImports, offset, limit,
                includeLogicalRenderings, LogicalRenderingService.FOL_STYLE_QUANTIFIED);
    }

    public static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean includeImports, int offset, int limit,
            boolean includeLogicalRenderings, String folStyle) {
        return axiomsForEntity(
                active, closure, active.getOWLOntologyManager().getOntologies(),
                ref, includeImports, null, false, offset, limit,
                includeLogicalRenderings, folStyle);
    }

    public static Map<String, Object> axiomsForEntity(OWLOntology active, Set<OWLOntology> closure,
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
        OWLEntity resolved = resolveEntity(active, resolveScope, ref, null, false, false);
        // A punned IRI names several entities (class + individual ...) and getReferencingAxioms is
        // type-specific, so gather references for every pun instead of an arbitrary one.
        List<OWLEntity> puns = orderPuns(punSiblings(resolveScope, resolved));
        OWLEntity entity = expandIriOrCurie(stripOuterQuotes(ref.trim()), prefixes(active)) != null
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
            Map<String, Object> item = new LinkedHashMap<>(axiomJson(ax, closure));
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
                    rows.add(new SourcedAxiom(label, renderAxiom(ax, closure), ax));
                }
            }
            rows.sort(Comparator
                    .comparing(SourcedAxiom::rendering)
                    .thenComparing(SourcedAxiom::ontology));
            axiomsPage = page(rows, offset, limit, row -> {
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
            axiomsPage = page(sortedAxioms(axioms, closure), offset, limit, toItem);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entity", entityJson(entity, closure));
        if (puns.size() > 1) {
            List<Map<String, Object>> punCards = new ArrayList<>();
            for (OWLEntity pun : puns) {
                punCards.add(entityJson(pun, closure));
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
    public static List<OWLEntity> orderPuns(java.util.Collection<? extends OWLEntity> entities) {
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
                .thenComparing(HeadlessEntitySupport::ontologyLabel));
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
        Map<String, Object> card = entityJson(entity, closure);
        card.put("deprecated", SyntacticImpactService.isDeprecated(entity, scope));
        card.put("referencing_axioms", active.getReferencingAxioms(entity).size());

        Map<String, Object> truncatedFields = new LinkedHashMap<>();
        Map<String, Object> body = new LinkedHashMap<>();
        List<Map<String, Object>> annotations = new ArrayList<>();
        for (OWLOntology ont : scope) {
            for (OWLAnnotation ann : EntitySearcher.getAnnotations(entity, ont)) {
                annotations.add(annotationJson(ann, closure));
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
        List<Map<String, Object>> bounded = members(unique, closure, limit);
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
            row.put("property", renderObject(en.getKey(), closure));
            row.put("values", en.getValue().stream()
                    .map(v -> renderObject(v, closure))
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
            row.put("property", renderObject(en.getKey(), closure));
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

    private static List<Map<String, Object>> members(Collection<? extends OWLObject> objects,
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

    private static Set<OWLClass> rootClasses(OWLOntology ont) {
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

    private static List<OWLEntity> sortedEntities(Collection<? extends OWLEntity> entities,
            Set<OWLOntology> closure) {
        List<OWLEntity> sorted = new ArrayList<>(entities);
        sorted.sort(Comparator.comparing((OWLEntity e) -> display(e, closure).toLowerCase(Locale.ROOT))
                .thenComparing(e -> e.getIRI().toString()));
        return sorted;
    }

    private static List<OWLAxiom> sortedAxioms(Collection<? extends OWLAxiom> axioms,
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

    private static Set<OWLEntity> allEntitiesByType(Set<OWLOntology> closure, StructuredEntityType type) {
        Set<OWLEntity> out = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            if (type == null) {
                out.addAll(ont.getSignature());
                continue;
            }
            switch (type) {
                case CLASS -> out.addAll(ont.getClassesInSignature());
                case OBJECT_PROPERTY -> out.addAll(ont.getObjectPropertiesInSignature());
                case DATA_PROPERTY -> out.addAll(ont.getDataPropertiesInSignature());
                case ANNOTATION_PROPERTY -> out.addAll(ont.getAnnotationPropertiesInSignature());
                case INDIVIDUAL -> out.addAll(ont.getIndividualsInSignature());
                case DATATYPE -> out.addAll(ont.getDatatypesInSignature());
            }
        }
        return out;
    }

    public static String preferredLabel(OWLEntity entity, Set<OWLOntology> closure) {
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

    private static List<Map<String, String>> lexicalValues(OWLEntity entity,
            Set<OWLOntology> closure) {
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

    private static OWLEntityChecker entityChecker(OWLOntology active, Set<OWLOntology> closure,
            boolean strict) {
        return entityChecker(active, closure, prefixes(active), strict);
    }

    private static OWLEntityChecker entityChecker(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> prefixes, boolean strict) {
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        return new OWLEntityChecker() {
            @Override
            public OWLClass getOWLClass(String name) {
                if (name != null) {
                    String unquoted = stripOuterQuotes(stripAngleBrackets(name.trim()));
                    IRI expanded = expandIriOrCurie(unquoted, prefixes);
                    if (expanded != null) {
                        if (expanded.equals(df.getOWLThing().getIRI())) {
                            return df.getOWLThing();
                        }
                        if (expanded.equals(df.getOWLNothing().getIRI())) {
                            return df.getOWLNothing();
                        }
                        return findTyped(EntityType.CLASS, name);
                    }
                    if ("Thing".equals(name) || "owl:Thing".equals(name)) {
                        return df.getOWLThing();
                    }
                    if ("Nothing".equals(name) || "owl:Nothing".equals(name)) {
                        return df.getOWLNothing();
                    }
                }
                return findTyped(EntityType.CLASS, name);
            }

            @Override
            public OWLObjectProperty getOWLObjectProperty(String name) {
                return findTyped(EntityType.OBJECT_PROPERTY, name);
            }

            @Override
            public OWLDataProperty getOWLDataProperty(String name) {
                return findTyped(EntityType.DATA_PROPERTY, name);
            }

            @Override
            public OWLNamedIndividual getOWLIndividual(String name) {
                return findTyped(EntityType.NAMED_INDIVIDUAL, name);
            }

            @Override
            public OWLDatatype getOWLDatatype(String name) {
                if (name != null) {
                    String unquoted = stripOuterQuotes(stripAngleBrackets(name.trim()));
                    IRI expanded = expandIriOrCurie(unquoted, prefixes);
                    if (expanded != null) {
                        for (OWL2Datatype dt : OWL2Datatype.values()) {
                            if (dt.getIRI().equals(expanded)) {
                                return df.getOWLDatatype(dt.getIRI());
                            }
                        }
                        return findTyped(EntityType.DATATYPE, name);
                    }
                }
                OWL2Datatype builtIn = findBuiltInDatatype(name);
                if (builtIn != null) {
                    return df.getOWLDatatype(builtIn.getIRI());
                }
                return findTyped(EntityType.DATATYPE, name);
            }

            @Override
            public OWLAnnotationProperty getOWLAnnotationProperty(String name) {
                return findTyped(EntityType.ANNOTATION_PROPERTY, name);
            }

            private <T extends OWLEntity> T findTyped(EntityType<T> type, String name) {
                if (name == null) {
                    return null;
                }
                String unquoted = stripOuterQuotes(stripAngleBrackets(name.trim()));
                IRI explicit = expandIriOrCurie(unquoted, prefixes);
                if (explicit != null) {
                    for (OWLOntology ont : closure) {
                        if (ont.containsEntityInSignature(explicit)) {
                            for (OWLEntity e : ont.getEntitiesInSignature(explicit)) {
                                if (e.getEntityType().equals(type)) {
                                    @SuppressWarnings("unchecked")
                                    T matched = (T) e;
                                    return matched;
                                }
                            }
                        }
                    }
                    return null;
                }
                List<OWLEntity> matches = findNamedMatches(
                        closure, unquoted, entityTypeClass(type));
                if (strict) {
                    var ambiguity = EntityResolutionSupport.checkAmbiguity(
                            closure, active, unquoted, entityTypeClass(type),
                            type.getName().toLowerCase(Locale.ROOT), matches);
                    if (ambiguity.isPresent()) {
                        var report = ambiguity.get();
                        throw new ResolutionException("ambiguous_entity",
                                report.message(), report.details(), false);
                    }
                }
                if (matches.isEmpty()) {
                    return null;
                }
                @SuppressWarnings("unchecked")
                T first = (T) matches.get(0);
                return first;
            }
        };
    }

    private static OWL2Datatype findBuiltInDatatype(String raw) {
        if (raw == null) {
            return null;
        }
        String norm = raw.trim();
        for (OWL2Datatype dt : OWL2Datatype.values()) {
            if (dt.getShortForm().equalsIgnoreCase(norm)
                    || ("xsd:" + dt.getShortForm()).equalsIgnoreCase(norm)
                    || dt.getPrefixedName().equalsIgnoreCase(norm)
                    || dt.getIRI().toString().equals(norm)) {
                return dt;
            }
        }
        return null;
    }

    private static String expandCuriesInText(String text, Map<String, String> prefixes) {
        Matcher m = CURIE_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String ns = prefixes.get(m.group(1));
            if (ns != null) {
                m.appendReplacement(sb, Matcher.quoteReplacement("<" + ns + m.group(2) + ">"));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean looksCompoundManchester(String ref) {
        String s = ref.trim();
        return s.contains(" some ") || s.contains(" only ") || s.contains(" and ")
                || s.contains(" or ") || s.contains(" not ") || s.contains(" min ")
                || s.contains(" max ") || s.contains(" exactly ") || s.contains(" value ")
                || s.startsWith("not ") || s.contains("(") || s.contains("{");
    }

    private static String baseNamespace(OWLOntology active) {
        if (!active.getOntologyID().isAnonymous()
                && active.getOntologyID().getOntologyIRI().isPresent()) {
            String base = active.getOntologyID().getOntologyIRI().get().toString();
            return (base.endsWith("#") || base.endsWith("/")) ? base : base + "#";
        }
        return "urn:protege-mcp:headless#";
    }

    private static String urlSafeLocal(String name) {
        return name.trim().replaceAll("\\s+", "_");
    }

    private static String stripOuterQuotes(String s) {
        if (s.length() >= 2 && s.startsWith("'") && s.endsWith("'")) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static String stripAngleBrackets(String s) {
        if (s.length() >= 2 && s.startsWith("<") && s.endsWith(">")) {
            String inner = s.substring(1, s.length() - 1);
            // "<a> some <b>" starts and ends with angle brackets but is a Manchester expression, not one IRI.
            if (inner.indexOf('<') < 0 && inner.indexOf('>') < 0 && inner.chars().noneMatch(Character::isWhitespace)) {
                return inner;
            }
        }
        return s;
    }

    private static boolean has(Set<OWLOntology> scope, java.util.function.Predicate<OWLOntology> pred) {
        for (OWLOntology o : scope) {
            if (pred.test(o)) {
                return true;
            }
        }
        return false;
    }
}
