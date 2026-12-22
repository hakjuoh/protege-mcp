package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.expression.OWLEntityChecker;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.util.mansyntax.ManchesterOWLSyntaxParser;
import org.semanticweb.owlapi.vocab.OWL2Datatype;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport.ResolutionException;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

/**
 * Package-private collaborator for prefix extraction, CURIE expansion, entity lookup/resolution,
 * and Manchester OWL class-expression / data-range parsing.
 */
final class HeadlessEntityResolver {

    private static final String SKOS_PREF_LABEL = EntityVocabulary.SKOS_PREF_LABEL;
    private static final Pattern CURIE_PATTERN =
            Pattern.compile("(?<![\\w:<\"'])([A-Za-z_][\\w.-]*):([\\w][\\w.-]*)");

    private HeadlessEntityResolver() {
    }

    /** Extract merged prefix map from an ontology's format plus standard Semantic Web prefixes. */
    static Map<String, String> prefixes(OWLOntology active) {
        return prefixes(active, Map.of());
    }

    /**
     * Extract merged prefix map combining ontology format prefixes, explicit caller/policy prefixes
     * (with normalized prefix keys), and standard Semantic Web fallbacks.
     */
    static Map<String, String> prefixes(OWLOntology active, Map<String, String> extraPrefixes) {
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
    static IRI expandIriOrCurie(String ref, Map<String, String> prefixes) {
        if (ref == null) {
            return null;
        }
        String trimmed = stripAngleBrackets(ref.trim());
        if (trimmed.isEmpty()) {
            return null;
        }
        String expanded = PrefixExpansion.expandLenient(trimmed, prefixes, true);
        return expanded == null ? null : IRI.create(expanded);
    }

    /** Find all punned/named entities matching {@code ref} in {@code closure}. */
    static Set<OWLEntity> findEntities(OWLOntology active, Set<OWLOntology> closure, String ref) {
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
    static <T extends OWLEntity> T resolveEntity(OWLOntology active, Set<OWLOntology> closure,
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
    static OWLClassExpression parseClassExpression(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        return parseClassExpression(active, closure, Map.of(), ref, strict);
    }

    /**
     * Parse a named class or Manchester OWL class expression using ontology format prefixes merged
     * with explicit policy/caller {@code extraPrefixes}.
     */
    static OWLClassExpression parseClassExpression(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> extraPrefixes, String ref, boolean strict) {
        return parseClassExpression(active, closure, extraPrefixes, ref, strict, Map.of());
    }

    static OWLClassExpression parseClassExpression(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> extraPrefixes, String ref, boolean strict,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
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
            parser.setOWLEntityChecker(entityChecker(active, closure, prefixes, strict, batchDeclared));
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
    static OWLDataRange parseDataRange(OWLOntology active, Set<OWLOntology> closure, String ref) {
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

    private static OWLEntityChecker entityChecker(OWLOntology active, Set<OWLOntology> closure,
            boolean strict) {
        return entityChecker(active, closure, prefixes(active), strict);
    }

    private static OWLEntityChecker entityChecker(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> prefixes, boolean strict) {
        return entityChecker(active, closure, prefixes, strict, Map.of());
    }

    private static OWLEntityChecker entityChecker(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> prefixes, boolean strict, Map<IRI, Set<EntityType<?>>> batchDeclared) {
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
                    if (!strict && batchDeclared != null) {
                        Set<EntityType<?>> pendingTypes = batchDeclared.get(explicit);
                        if (pendingTypes != null && pendingTypes.contains(type)) {
                            return df.getOWLEntity(type, explicit);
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

    static String stripOuterQuotes(String s) {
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
}
