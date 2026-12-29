package io.github.hakjuoh.protege_mcp.tools;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.classexpression.OWLExpressionParserException;
import org.protege.editor.owl.model.find.OWLEntityFinder;
import org.protege.editor.owl.model.parser.ProtegeOWLEntityChecker;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.expression.OWLEntityChecker;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.util.mansyntax.ManchesterOWLSyntaxParser;

import io.github.hakjuoh.protege_mcp.core.owl.EntityGrounding;
import io.github.hakjuoh.protege_mcp.core.owl.EntityResolutionSupport;
import io.github.hakjuoh.protege_mcp.core.owl.SwrlVocabulary;

/**
 * Resolves textual references (display names or IRIs) to OWL entities / class expressions / data ranges,
 * minting from a full IRI when not yet declared and parsing Manchester syntax where applicable. Split out
 * of {@link Tools} as a focused unit; {@code Tools} keeps thin delegators for source compatibility.
 */
public final class EntityResolver {

    private EntityResolver() {
    }

    /** A CURIE token {@code prefix:local} outside angle brackets. The local part must start with an
     * alphanumeric/underscore, so a full IRI's {@code http://…} (colon followed by '/') never matches. */
    private static final Pattern CURIE_TOKEN =
            Pattern.compile("([A-Za-z][A-Za-z0-9_.-]*):([A-Za-z0-9_][A-Za-z0-9_.\\-]*)");

    /** Parse {@code ref} as an absolute IRI, or return null if it is not one (e.g. a display name). */
    public static IRI asIri(String ref) {
        if (ref == null) {
            return null;
        }
        String clean = ref.trim();
        if (clean.startsWith("<") && clean.endsWith(">") && clean.length() > 2) {
            clean = clean.substring(1, clean.length() - 1).trim();
        }
        try {
            URI u = new URI(clean);
            if (u.isAbsolute()) {
                return IRI.create(clean);
            }
        } catch (URISyntaxException ignored) {
            // not a syntactically valid absolute IRI (e.g. a display name)
        }
        return null;
    }

    /**
     * Expand a registered-prefix CURIE ({@code prefix:local}) to its full IRI using the active ontology's
     * prefix map, or return null when {@code ref} is not a CURIE against a known prefix. This is what makes
     * {@code ex:Thing_0001} resolve to the imported class instead of being (mis)read by {@link #asIri}
     * as an absolute IRI whose scheme happens to be {@code ex} — which would silently mint a junk entity
     * whose IRI is the literal string "ex:Thing_0001". Guards: a real hierarchical IRI ({@code scheme://…})
     * and an empty or whitespace-bearing local part are never treated as CURIEs, so full IRIs and display
     * phrases keep their existing behaviour.
     */
    static IRI expandCurie(OWLModelManager mm, String ref) {
        if (ref == null) {
            return null;
        }
        int colon = ref.indexOf(':');
        if (colon < 0) {
            return null;                                   // a bare display name, not a CURIE
        }
        String local = ref.substring(colon + 1);
        if (local.isEmpty() || local.startsWith("//") || local.indexOf(' ') >= 0) {
            return null;                                   // scheme://… , empty, or a phrase — not a CURIE
        }
        Map<String, String> prefixes;
        try {
            prefixes = SparqlTools.prefixMap(mm, mm.getActiveOntology());
        } catch (RuntimeException ignored) {
            return null;                                   // no active ontology / no prefix map available
        }
        // A normalized-prefix collision is an ambiguity and must not fall through to the misleading
        // absolute IRI "prefix:local".
        final IRI registered;
        try {
            registered = EntityGrounding.expandCurie(ref, prefixes);
        } catch (IllegalArgumentException ambiguous) {
            throw ToolArgException.prevented(ambiguous.getMessage());
        }
        if (registered != null) {
            return registered;
        }
        // Metadata vocabularies are routinely used before anyone registered a prefix for them (a brand-new
        // ontology only has owl/rdf/rdfs/xsd/xml): resolve the well-known ones to their real namespace
        // instead of letting "dcterms:title" fall through to a junk scheme-"dcterms" IRI.
        String namespace = WELL_KNOWN_PREFIXES.get(ref.substring(0, colon));
        return namespace == null ? null : IRI.create(namespace + local);
    }

    /** Well-known vocabulary prefixes resolved even when the active ontology has not registered them. */
    private static final Map<String, String> WELL_KNOWN_PREFIXES = buildWellKnownPrefixes();

    private static Map<String, String> buildWellKnownPrefixes() {
        Map<String, String> map = new java.util.LinkedHashMap<>();
        map.put("dcterms", "http://purl.org/dc/terms/");
        map.put("dc", "http://purl.org/dc/elements/1.1/");
        map.put("skos", "http://www.w3.org/2004/02/skos/core#");
        map.put("foaf", "http://xmlns.com/foaf/0.1/");
        map.put("prov", "http://www.w3.org/ns/prov#");
        map.putAll(SwrlVocabulary.ALL_PREFIXES);
        return Collections.unmodifiableMap(map);
    }

    /** URI schemes that are real schemes (so "scheme:rest" can legitimately be an absolute IRI). */
    private static final Set<String> KNOWN_URI_SCHEMES = Set.of(
            "http", "https", "urn", "file", "ftp", "mailto", "tag", "doi", "info", "did", "data", "jar",
            "ni", "tel", "ws", "wss", "ldap", "ssh", "git", "uuid");

    /**
     * {@code prefix:local} whose "prefix" is neither registered nor a real URI scheme. Treating it as an
     * absolute IRI would mint an entity whose IRI is the literal string "prefix:local" (e.g.
     * {@code <dcterms:title>}) — junk that survives a save/reload and that every consumer silently misses.
     */
    static boolean looksLikeUnregisteredCurie(String ref) {
        if (ref == null) {
            return false;
        }
        String clean = ref.trim();
        if (clean.startsWith("<") && clean.endsWith(">")) {
            return false;                                  // an explicit <absolute-IRI>
        }
        int colon = clean.indexOf(':');
        if (colon <= 0) {
            return false;
        }
        String scheme = clean.substring(0, colon);
        String rest = clean.substring(colon + 1);
        return scheme.matches("[A-Za-z][A-Za-z0-9_.-]*") && !rest.isEmpty() && !rest.startsWith("//")
                && rest.indexOf(' ') < 0 && !KNOWN_URI_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT));
    }

    /**
     * The absolute IRI a caller-supplied {@code iri}/{@code new_iri} denotes: a registered-prefix CURIE is
     * expanded, a full absolute IRI is taken as-is. A relative value, or a {@code prefix:local} whose prefix
     * is not registered (which would mint a junk scheme-"prefix" IRI), is refused.
     */
    static IRI requireAbsoluteIri(OWLModelManager mm, String ref, String what) {
        IRI curie = expandCurie(mm, ref);
        if (curie != null) {
            return curie;
        }
        IRI absolute = asIri(ref);
        if (absolute == null) {
            throw ToolArgException.prevented(what + " must be a full absolute IRI or a CURIE with a registered "
                    + "prefix: '" + ref + "'.");
        }
        if (looksLikeUnregisteredCurie(ref)) {
            throw ToolArgException.prevented("The prefix of " + what + " '" + ref + "' is not registered in the "
                    + "active ontology, so it cannot be expanded (it would otherwise become the literal "
                    + "IRI '" + ref + "'). Register it with set_prefix or pass a full IRI.");
        }
        return absolute;
    }

    /** A namespace given as a registered prefix ({@code "ex:"}) expanded to its IRI base, else unchanged. */
    static String expandNamespace(OWLModelManager mm, String namespace) {
        if (namespace == null || !namespace.matches("[A-Za-z][A-Za-z0-9_.-]*:")) {
            return namespace;
        }
        IRI probe = expandCurie(mm, namespace + "x");
        return probe == null ? namespace : probe.toString().substring(0, probe.toString().length() - 1);
    }

    /** A registered-prefix CURIE expanded to its IRI, else {@code ref} parsed as an absolute IRI (or null). */
    static IRI iriFor(OWLModelManager mm, String ref) {
        IRI curie = expandCurie(mm, ref);
        return curie != null ? curie : asIri(ref);
    }

    /** Resolve a single entity by IRI (preferred) or by Protégé display rendering. Null if none. */
    public static OWLEntity findEntity(OWLModelManager mm, String ref) {
        return findEntity(mm, ref, false);
    }

    public static OWLEntity findEntity(OWLModelManager mm, String ref, boolean strict) {
        if (strict && iriFor(mm, ref) == null) {
            requireUnambiguous(mm, ref, null, null);
        }
        Set<OWLEntity> es = findEntities(mm, ref);
        return es.isEmpty() ? null : es.iterator().next();
    }

    /** Check display-name / short-form ambiguity when {@code strict=true} and throw structured error. */
    static void requireUnambiguous(OWLModelManager mm, String ref,
            Class<? extends OWLEntity> expectedType, String typeLabel) {
        if (mm == null || ref == null || iriFor(mm, ref) != null) {
            return;
        }
        OWLOntology active = mm.getActiveOntology();
        if (active == null) {
            return;
        }
        Collection<OWLEntity> finderMatches = new LinkedHashSet<>();
        OWLEntityFinder finder = mm.getOWLEntityFinder();
        if (finder != null) {
            try {
                Set<OWLEntity> direct = finder.getOWLEntities(ref);
                if (direct != null) {
                    finderMatches.addAll(direct);
                }
            } catch (RuntimeException unsupportedInFakeOrOfflineFinder) {
                // FakeModelManager or restricted finders may not implement getOWLEntities(String).
            }
        }
        io.github.hakjuoh.protege_mcp.core.owl.EntityResolutionSupport.checkAmbiguity(
                active.getImportsClosure(), active, ref, expectedType, typeLabel, finderMatches)
                .ifPresent(report -> {
                    throw ToolArgException.prevented("ambiguous_entity", report.message(),
                            report.details());
                });
    }

    /** All entities matching {@code ref} (IRI may be "punned" across several entity types). */
    public static Set<OWLEntity> findEntities(OWLModelManager mm, String ref) {
        OWLEntityFinder finder = mm.getOWLEntityFinder();
        IRI iri = iriFor(mm, ref);
        if (iri != null) {
            Set<OWLEntity> es = finder.getEntities(iri);
            if (es != null && !es.isEmpty()) {
                return es;
            }
        }
        // Every entity sharing the rendering (a local and an imported "Person", a class and an individual
        // with one label), not just Protégé's first-match heuristic; headless returns all of them too.
        Set<OWLEntity> byRendering = null;
        try {
            byRendering = finder.getOWLEntities(ref);
        } catch (RuntimeException unsupportedInFakeOrOfflineFinder) {
            // finders without getOWLEntities(String) fall back to the single-match lookup below
        }
        if (byRendering != null && !byRendering.isEmpty()) {
            return byRendering;
        }
        OWLEntity e = finder.getOWLEntity(ref);
        if (e != null) {
            return Collections.singleton(e);
        }
        // Fallback across imports closure by exact short form, rdfs:label, or skos:prefLabel so
        // ontologies rendered by opaque IDs (e.g. OBO/BFO numeric IDs, UUID IRIs) can still be
        // authored by human labels regardless of Protégé's active renderer preference — only when
        // the label maps unambiguously to a single IRI (punned entities share one IRI; distinct
        // colliding IRIs never pick an arbitrary winner).
        if (iri == null && mm.getActiveOntology() != null) {
            Set<OWLEntity> byLabel = EntityResolutionSupport.findByExactNameOrLabel(
                    mm.getActiveOntology().getImportsClosure(), ref);
            long distinctIris = byLabel.stream().map(OWLEntity::getIRI).distinct().count();
            if (distinctIris == 1) {
                return byLabel;
            }
        }
        return Collections.<OWLEntity>emptySet();
    }

    private static <T extends OWLEntity> T resolve(OWLModelManager mm, String ref, Class<T> cls,
            Function<IRI, T> mint, String typeLabel, boolean strict) {
        if (strict && iriFor(mm, ref) == null) {
            requireUnambiguous(mm, ref, cls, typeLabel);
        }
        Set<OWLEntity> candidates = findEntities(mm, ref);
        // A punned IRI yields several entity types in hash order: prefer the requested type before
        // reporting a mismatch.
        for (OWLEntity candidate : candidates) {
            if (cls.isInstance(candidate)) {
                return cls.cast(candidate);
            }
        }
        OWLEntity e = candidates.isEmpty() ? null : candidates.iterator().next();
        if (e != null) {
            throw ToolArgException.prevented(
                    "'" + ref + "' is a " + e.getEntityType().getName() + ", not a " + typeLabel + ".");
        }
        IRI iri = iriFor(mm, ref);
        if (iri != null) {
            // Only when the ref was NOT expanded through a registered/well-known prefix: then asIri has
            // merely accepted the "prefix:local" text itself as a scheme-"prefix" IRI.
            if (expandCurie(mm, ref) == null && looksLikeUnregisteredCurie(ref)) {
                throw ToolArgException.prevented("The prefix of '" + ref + "' is not registered in the active "
                        + "ontology, so it cannot be expanded (it would otherwise mint a " + typeLabel
                        + " whose IRI is literally '" + ref + "'). Register it with set_prefix or pass a full IRI.");
            }
            return mint.apply(iri);
        }
        throw ToolArgException.prevented(
                typeLabel + " not found: '" + ref + "'. Pass a full IRI to reference a new one.");
    }

    public static OWLClass resolveClass(OWLModelManager mm, String ref) {
        return resolveClass(mm, ref, false);
    }

    public static OWLClass resolveClass(OWLModelManager mm, String ref, boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        return resolve(mm, ref, OWLClass.class, df::getOWLClass, "class", strict);
    }

    /**
     * Resolve {@code ref} to a class expression. A bare name or full IRI of an existing class
     * resolves to that named class (fast path); a full IRI for a not-yet-declared class mints a new
     * named class (as {@link #resolveClass} does); anything else is parsed as a Manchester OWL
     * syntax class expression, e.g. {@code "Animal and (hasOwner some Person)"}. Parsing uses
     * Protégé's own class-expression checker, so names resolve exactly as they render in the GUI.
     * Must run on the EDT (the checker touches Protégé renderers/entity finders).
     */
    public static OWLClassExpression resolveClassExpression(OWLModelManager mm, String ref) {
        return resolveClassExpression(mm, ref, false);
    }

    public static OWLClassExpression resolveClassExpression(OWLModelManager mm, String ref,
            boolean strict) {
        return resolveClassExpression(mm, ref, strict, Map.of());
    }

    public static OWLClassExpression resolveClassExpression(OWLModelManager mm, String ref,
            boolean strict, Map<IRI, Set<EntityType<?>>> batchDeclared) {
        OWLEntity e = findEntity(mm, ref, strict);
        if (e instanceof OWLClass) {
            return (OWLClass) e;
        }
        if (strict) {
            OWLClassExpression strictParsed = tryManchesterClassExpression(mm, ref, true, batchDeclared);
            if (strictParsed != null) {
                return strictParsed;
            }
        }
        try {
            return mm.getOWLExpressionCheckerFactory().getOWLClassExpressionChecker().createObject(ref);
        } catch (OWLExpressionParserException | RuntimeException parseError) {
            ToolArgException ambig = findAmbiguityException(parseError);
            if (ambig != null) {
                throw ambig;
            }
            // Fallback: the OWL API Manchester parser natively accepts full <IRI> tokens that Protégé's
            // class-expression checker rejects, while still resolving short names via a Protégé entity
            // checker — so a compound expression can reference terms by full IRI, e.g.
            // "<http://…/Identifier> and (<http://…/designates> some <http://…/Agent>)".
            OWLClassExpression viaApi = tryManchesterClassExpression(mm, ref, strict, batchDeclared);
            if (viaApi != null) {
                return viaApi;
            }
            if (e != null) {
                throw ToolArgException.prevented("'" + ref + "' is a " + e.getEntityType().getName()
                        + ", not a class expression.");
            }
            IRI iri = iriFor(mm, ref);
            if (iri != null) {
                return mm.getOWLDataFactory().getOWLClass(iri);
            }
            throw ToolArgException.prevented("Could not resolve class expression '" + ref + "': "
                    + parseError.getMessage() + " — pass a class name, a full IRI, or a "
                    + "Manchester-syntax class expression such as \"Animal and (hasOwner some Person)\".");
        }
    }

    /** Parse {@code ref} with the OWL API Manchester parser (full-IRI-, CURIE- and fragment-aware); null
     * if it cannot. */
    static OWLClassExpression tryManchesterClassExpression(OWLModelManager mm, String ref) {
        return tryManchesterClassExpression(mm, ref, false, Map.of());
    }

    static OWLClassExpression tryManchesterClassExpression(OWLModelManager mm, String ref,
            boolean strict) {
        return tryManchesterClassExpression(mm, ref, strict, Map.of());
    }

    static OWLClassExpression tryManchesterClassExpression(OWLModelManager mm, String ref,
            boolean strict, Map<IRI, Set<EntityType<?>>> batchDeclared) {
        AtomicReference<ToolArgException> ambiguity = new AtomicReference<>();
        try {
            ManchesterOWLSyntaxParser parser = OWLManager.createManchesterParser();
            parser.setOWLEntityChecker(prefixAwareChecker(mm, strict, ambiguity, batchDeclared));
            parser.setDefaultOntology(mm.getActiveOntology());
            parser.setStringToParse(expandCuriesForManchester(mm, ref));
            OWLClassExpression parsed = parser.parseClassExpression();
            if (ambiguity.get() != null) {
                throw ambiguity.get();
            }
            return parsed;
        } catch (RuntimeException e) {
            if (ambiguity.get() != null) {
                throw ambiguity.get();
            }
            ToolArgException ambig = findAmbiguityException(e);
            if (ambig != null) {
                throw ambig;
            }
            return null;
        }
    }

    static OWLEntityChecker prefixAwareChecker(OWLModelManager mm) {
        return prefixAwareChecker(mm, false, new AtomicReference<>(), Map.of());
    }

    static OWLEntityChecker prefixAwareChecker(OWLModelManager mm, boolean strict,
            AtomicReference<ToolArgException> ambiguity) {
        return prefixAwareChecker(mm, strict, ambiguity, Map.of());
    }

    static OWLEntityChecker prefixAwareChecker(OWLModelManager mm, boolean strict,
            AtomicReference<ToolArgException> ambiguity, Map<IRI, Set<EntityType<?>>> batchDeclared) {
        OWLEntityChecker delegate = new ProtegeOWLEntityChecker(mm.getOWLEntityFinder());
        return new OWLEntityChecker() {
            private <T extends OWLEntity> T lookup(String name, Class<T> cls, EntityType<T> entityType,
                    String typeLabel) {
                if (name == null) {
                    return null;
                }
                if (strict && iriFor(mm, name) == null) {
                    try {
                        requireUnambiguous(mm, name, cls, typeLabel);
                    } catch (ToolArgException ambig) {
                        ambiguity.compareAndSet(null, ambig);
                        throw ambig;
                    }
                }
                try {
                    IRI iri = iriFor(mm, name);   // CURIE→IRI, or an absolute IRI; null for a bare name/label
                    if (iri != null) {
                        for (OWLEntity ent : mm.getOWLEntityFinder().getEntities(iri)) {
                            if (cls.isInstance(ent)) {
                                return cls.cast(ent);
                            }
                        }
                        if (!strict && batchDeclared != null && !batchDeclared.isEmpty()) {
                            Set<EntityType<?>> pending = batchDeclared.get(iri);
                            if (pending != null && pending.contains(entityType)) {
                                return cls.cast(mm.getOWLDataFactory().getOWLEntity(entityType, iri));
                            }
                        }
                    }
                    if (name.indexOf(':') < 0 && name.indexOf(' ') < 0) {   // a bare local name / fragment
                        T match = null;
                        for (OWLOntology o : mm.getActiveOntologies()) {
                            for (OWLEntity ent : o.getSignature()) {
                                if (cls.isInstance(ent) && iriLocalName(ent.getIRI()).equals(name)) {
                                    if (match != null && !match.equals(ent)) {
                                        return null;   // ambiguous fragment → defer to the label delegate
                                    }
                                    match = cls.cast(ent);
                                }
                            }
                        }
                        if (match != null) {
                            return match;
                        }
                        if (!strict && batchDeclared != null && !batchDeclared.isEmpty()) {
                            IRI pendingMatch = null;
                            for (Map.Entry<IRI, Set<EntityType<?>>> entry : batchDeclared.entrySet()) {
                                if (entry.getValue().contains(entityType)
                                        && iriLocalName(entry.getKey()).equals(name)) {
                                    if (pendingMatch != null && !pendingMatch.equals(entry.getKey())) {
                                        return null;
                                    }
                                    pendingMatch = entry.getKey();
                                }
                            }
                            if (pendingMatch != null) {
                                return cls.cast(mm.getOWLDataFactory().getOWLEntity(entityType, pendingMatch));
                            }
                        }
                    }
                } catch (RuntimeException ignored) {
                    // A partial manager (e.g. a minimal test mock without a prefix map / imports closure)
                    // may not support an accessor used here; treat as "not resolved by this checker" and
                    // let the delegate (and the parser's native <IRI> handling) proceed.
                }
                return null;
            }

            @Override
            public OWLClass getOWLClass(String name) {
                return viaDelegate(lookup(name, OWLClass.class, EntityType.CLASS, "class"),
                        () -> delegate.getOWLClass(name));
            }

            @Override
            public OWLObjectProperty getOWLObjectProperty(String name) {
                return viaDelegate(lookup(name, OWLObjectProperty.class, EntityType.OBJECT_PROPERTY,
                        "object property"),
                        () -> delegate.getOWLObjectProperty(name));
            }

            @Override
            public OWLDataProperty getOWLDataProperty(String name) {
                return viaDelegate(lookup(name, OWLDataProperty.class, EntityType.DATA_PROPERTY,
                        "data property"),
                        () -> delegate.getOWLDataProperty(name));
            }

            @Override
            public OWLNamedIndividual getOWLIndividual(String name) {
                return viaDelegate(lookup(name, OWLNamedIndividual.class, EntityType.NAMED_INDIVIDUAL,
                        "individual"),
                        () -> delegate.getOWLIndividual(name));
            }

            @Override
            public OWLDatatype getOWLDatatype(String name) {
                return viaDelegate(lookup(name, OWLDatatype.class, EntityType.DATATYPE, "datatype"),
                        () -> delegate.getOWLDatatype(name));
            }

            @Override
            public OWLAnnotationProperty getOWLAnnotationProperty(String name) {
                return viaDelegate(lookup(name, OWLAnnotationProperty.class, EntityType.ANNOTATION_PROPERTY,
                        "annotation property"),
                        () -> delegate.getOWLAnnotationProperty(name));
            }
        };
    }

    private static ToolArgException findAmbiguityException(Throwable t) {
        while (t != null) {
            if (t instanceof ToolArgException tae && "ambiguous_entity".equals(tae.code())) {
                return tae;
            }
            t = t.getCause();
        }
        return null;
    }

    /** Return {@code resolved} if non-null, else the delegate's answer — treating a delegate that throws
     * (e.g. an entity finder that does not implement a by-rendering lookup) as "not found" rather than
     * letting it abort the parse. The OWL API parser probes several checker methods to type a token, so a
     * throwing delegate for the non-matching types would otherwise sink an otherwise-resolvable name. */
    private static <T> T viaDelegate(T resolved, java.util.function.Supplier<T> delegateLookup) {
        if (resolved != null) {
            return resolved;
        }
        try {
            return delegateLookup.get();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** IRI local part: the substring after the last '#' or '/'. */
    private static String iriLocalName(IRI iri) {
        String s = iri.toString();
        int cut = Math.max(s.lastIndexOf('#'), s.lastIndexOf('/'));
        return (cut >= 0 && cut < s.length() - 1) ? s.substring(cut + 1) : s;
    }

    /**
     * Rewrite every registered-prefix CURIE ({@code ex:Agent}) in a Manchester string to a full
     * {@code <IRI>}, which the OWL API Manchester parser handles natively. The parser resolves prefixed
     * names through its own prefix manager (defaults only: owl/rdf/rdfs/xsd) and does NOT consult the
     * entity checker for them — so a custom checker can add bare-fragment support but not CURIE support;
     * pre-expansion is what makes {@code ex:X} work inside a COMPOUND expression, matching what a
     * single-entity operand already accepts. Content inside {@code <…>} is untouched (a full IRI's only
     * colon is {@code http:}/{@code https:}, whose local part starts with '/', so it never matches).
     */
    static String expandCuriesForManchester(OWLModelManager mm, String ref) {
        if (ref == null || ref.indexOf(':') < 0) {
            return ref;
        }
        Map<String, String> prefixes;
        try {
            prefixes = SparqlTools.prefixMap(mm, mm.getActiveOntology());
        } catch (RuntimeException e) {
            return ref;   // a manager without a prefix map — skip expansion; labels/<IRI> still parse
        }
        if (prefixes == null || prefixes.isEmpty()) {
            return ref;
        }
        Matcher matcher = CURIE_TOKEN.matcher(ref);
        StringBuffer out = new StringBuffer(ref.length());
        while (matcher.find()) {
            String ns = prefixes.get(matcher.group(1) + ":");
            String replacement = ns != null ? "<" + ns + matcher.group(2) + ">" : matcher.group();
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    public static OWLNamedIndividual resolveIndividual(OWLModelManager mm, String ref) {
        return resolveIndividual(mm, ref, false);
    }

    public static OWLNamedIndividual resolveIndividual(OWLModelManager mm, String ref,
            boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        return resolve(mm, ref, OWLNamedIndividual.class, df::getOWLNamedIndividual, "individual",
                strict);
    }

    public static OWLObjectProperty resolveObjectProperty(OWLModelManager mm, String ref) {
        return resolveObjectProperty(mm, ref, false);
    }

    public static OWLObjectProperty resolveObjectProperty(OWLModelManager mm, String ref,
            boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        return resolve(mm, ref, OWLObjectProperty.class, df::getOWLObjectProperty,
                "object property", strict);
    }

    public static OWLDataProperty resolveDataProperty(OWLModelManager mm, String ref) {
        return resolveDataProperty(mm, ref, false);
    }

    public static OWLDataProperty resolveDataProperty(OWLModelManager mm, String ref,
            boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        return resolve(mm, ref, OWLDataProperty.class, df::getOWLDataProperty, "data property",
                strict);
    }

    public static OWLAnnotationProperty resolveAnnotationProperty(OWLModelManager mm, String ref) {
        return resolveAnnotationProperty(mm, ref, false);
    }

    public static OWLAnnotationProperty resolveAnnotationProperty(OWLModelManager mm, String ref,
            boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        return resolve(mm, ref, OWLAnnotationProperty.class, df::getOWLAnnotationProperty,
                "annotation property", strict);
    }

    public static OWLDatatype resolveDatatype(OWLModelManager mm, String ref) {
        return resolveDatatype(mm, ref, false);
    }

    public static OWLDatatype resolveDatatype(OWLModelManager mm, String ref, boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        return resolve(mm, ref, OWLDatatype.class, df::getOWLDatatype, "datatype", strict);
    }

    /**
     * Resolve {@code ref} to a data range. A named datatype (existing or a full IRI) resolves
     * directly (fast path); anything else is parsed as a Manchester OWL syntax data range, e.g.
     * {@code "xsd:integer[>= 0 , <= 130]"}, {@code "{1, 2, 3}"}, or {@code "xsd:string and not {\"\"}"}.
     * Parsing uses the OWL API Manchester parser with a Protégé entity checker, so datatype names
     * resolve exactly as they render in the GUI. Must run on the EDT (the checker touches Protégé
     * renderers/entity finders).
     */
    public static OWLDataRange resolveDataRange(OWLModelManager mm, String ref) {
        return resolveDataRange(mm, ref, false);
    }

    public static OWLDataRange resolveDataRange(OWLModelManager mm, String ref, boolean strict) {
        OWLEntity e = findEntity(mm, ref, strict);
        if (e instanceof OWLDatatype) {
            return (OWLDatatype) e;
        }
        AtomicReference<ToolArgException> ambiguity = new AtomicReference<>();
        try {
            ManchesterOWLSyntaxParser parser = OWLManager.createManchesterParser();
            parser.setOWLEntityChecker(prefixAwareChecker(mm, strict, ambiguity));
            parser.setDefaultOntology(mm.getActiveOntology());
            parser.setStringToParse(expandCuriesForManchester(mm, ref));
            OWLDataRange parsed = parser.parseDataRange();
            if (ambiguity.get() != null) {
                throw ambiguity.get();
            }
            return parsed;
        } catch (RuntimeException parseError) {
            if (ambiguity.get() != null) {
                throw ambiguity.get();
            }
            ToolArgException ambig = findAmbiguityException(parseError);
            if (ambig != null) {
                throw ambig;
            }
            if (e != null) {
                throw ToolArgException.prevented("'" + ref + "' is a " + e.getEntityType().getName()
                        + ", not a data range.");
            }
            IRI iri = iriFor(mm, ref);
            if (iri != null) {
                return mm.getOWLDataFactory().getOWLDatatype(iri);
            }
            throw ToolArgException.prevented("Could not resolve data range '" + ref + "': "
                    + parseError.getMessage() + " — pass a datatype name, a full IRI, or a "
                    + "Manchester-syntax data range such as \"xsd:integer[>= 0]\" or \"{1, 2, 3}\".");
        }
    }

    /** Resolve {@code ref} to a bare IRI: an existing entity's IRI, or an absolute IRI string. */
    public static IRI iriRef(OWLModelManager mm, String ref) {
        return iriRef(mm, ref, false);
    }

    public static IRI iriRef(OWLModelManager mm, String ref, boolean strict) {
        OWLEntity e = findEntity(mm, ref, strict);
        if (e != null) {
            return e.getIRI();
        }
        IRI iri = iriFor(mm, ref);
        if (iri != null) {
            return iri;
        }
        throw ToolArgException.prevented("Expected an entity name/IRI or an absolute IRI: '" + ref + "'.");
    }
}
