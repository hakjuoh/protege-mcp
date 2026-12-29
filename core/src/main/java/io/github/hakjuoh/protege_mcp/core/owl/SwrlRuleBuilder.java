package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.SWRLAtom;
import org.semanticweb.owlapi.model.SWRLDArgument;
import org.semanticweb.owlapi.model.SWRLIArgument;
import org.semanticweb.owlapi.model.SWRLRule;
import org.semanticweb.owlapi.vocab.OWL2Datatype;

/**
 * Shared Protégé-free builder converting either SWRL text syntax ({@code rule}) or structured
 * {@code body}/{@code head} atom maps into an OWLAPI {@link SWRLRule}. Used by both the live
 * Protégé plugin ({@code RuleTools}, {@code Axioms}) and headless ChangeSet planning
 * ({@code HeadlessAxiomBuilder}) so atom parsing, data-range handling, and text resolution stay
 * 1:1 identical across surfaces.
 */
public final class SwrlRuleBuilder {

    /**
     * Default scheme-valid URN namespace for {@code ?name} variables when {@code variable_namespace}
     * is omitted.
     */
    public static final String DEFAULT_VARIABLE_NS = "urn:swrl:var#";
    public static final String SWRLB_NS = SwrlVocabulary.SWRLB_NS;
    public static final String SWRL_NS = SwrlVocabulary.SWRL_NS;
    public static final String SQWRL_NS = SwrlVocabulary.SQWRL_NS;

    private SwrlRuleBuilder() {
    }

    /** Adapter supplied by live or headless callers for entity, expression, and prefix resolution. */
    public interface Resolver {
        OWLDataFactory dataFactory();

        OWLClassExpression resolveClassExpression(String ref, boolean strict);

        OWLObjectPropertyExpression resolveObjectProperty(String ref, boolean strict);

        OWLDataProperty resolveDataProperty(String ref, boolean strict);

        OWLDataRange resolveDataRange(String ref, boolean strict);

        OWLNamedIndividual resolveIndividual(String ref, boolean strict);

        OWLDatatype resolveDatatype(String ref, boolean strict);

        IRI requireAbsoluteIri(String ref, String what);

        IRI variableIri(String arg, String variableNamespace);

        Set<OWLEntity> findEntities(String ref);

        RuntimeException invalidArgument(String message);
    }

    /**
     * Build a {@link SWRLRule} from an argument map accepting either {@code rule} (SWRL text syntax)
     * or structured {@code body}/{@code head} atom arrays, plus optional {@code variable_namespace}
     * and {@code annotations}.
     */
    public static SWRLRule build(Resolver resolver, Map<String, Object> args,
            Set<OWLAnnotation> annotations, boolean strict) {
        String ruleText = optString(args, "rule");
        List<Map<String, Object>> bodySpecs = objList(args, "body");
        List<Map<String, Object>> headSpecs = objList(args, "head");
        boolean hasText = ruleText != null;
        boolean hasStructured = !bodySpecs.isEmpty() || !headSpecs.isEmpty();
        if (hasText && hasStructured) {
            throw resolver.invalidArgument(
                    "Provide either 'rule' (SWRL text syntax) or structured 'body'/'head', not both.");
        }
        String varNs = optString(args, "variable_namespace");
        if (varNs == null) {
            varNs = DEFAULT_VARIABLE_NS;
        }
        Set<SWRLAtom> bodyAtoms;
        Set<SWRLAtom> headAtoms;
        if (hasText) {
            SwrlRuleTextParser.ParsedRule parsed;
            try {
                parsed = SwrlRuleTextParser.parse(ruleText);
            } catch (SwrlRuleTextParser.ParseException e) {
                throw resolver.invalidArgument(e.getMessage());
            }
            Set<String> dataVars = inferDataVariables(resolver, parsed);
            bodyAtoms = buildParsedAtoms(resolver, parsed.body(), varNs, strict, dataVars);
            headAtoms = buildParsedAtoms(resolver, parsed.head(), varNs, strict, dataVars);
        } else {
            if (headSpecs.isEmpty()) {
                throw resolver.invalidArgument(
                        "A SWRL rule needs either 'rule' text or at least one structured 'head' atom (body may be empty).");
            }
            bodyAtoms = buildStructuredAtoms(resolver, bodySpecs, varNs, strict);
            headAtoms = buildStructuredAtoms(resolver, headSpecs, varNs, strict);
        }
        OWLDataFactory df = resolver.dataFactory();
        return annotations == null || annotations.isEmpty()
                ? df.getSWRLRule(bodyAtoms, headAtoms)
                : df.getSWRLRule(bodyAtoms, headAtoms, annotations);
    }

    // ------------------------------------------------------------------ structured atoms

    public static Set<SWRLAtom> buildStructuredAtoms(Resolver resolver,
            List<Map<String, Object>> specs, String varNs, boolean strict) {
        Set<SWRLAtom> out = new LinkedHashSet<>();
        for (Map<String, Object> spec : specs) {
            out.add(buildStructuredAtom(resolver, spec, varNs, strict));
        }
        return out;
    }

    private static SWRLAtom buildStructuredAtom(Resolver resolver, Map<String, Object> spec,
            String varNs, boolean strict) {
        String rawType = reqString(resolver, spec, "type");
        SwrlAtomType type = SwrlAtomType.parse(rawType);
        if (type == null) {
            throw resolver.invalidArgument("Unknown atom type '" + rawType
                    + "'. Use class, object_property, data_property, data_range, same_as, "
                    + "different_from or builtin.");
        }
        OWLDataFactory df = resolver.dataFactory();
        return switch (type) {
            case CLASS -> df.getSWRLClassAtom(
                    resolver.resolveClassExpression(predicateRef(resolver, spec), strict),
                    iArg(resolver, reqString(resolver, spec, "arg1"), varNs, strict));
            case OBJECT_PROPERTY -> df.getSWRLObjectPropertyAtom(
                    resolver.resolveObjectProperty(predicateRef(resolver, spec), strict),
                    iArg(resolver, reqString(resolver, spec, "arg1"), varNs, strict),
                    iArg(resolver, reqString(resolver, spec, "arg2"), varNs, strict));
            case DATA_PROPERTY -> df.getSWRLDataPropertyAtom(
                    resolver.resolveDataProperty(predicateRef(resolver, spec), strict),
                    iArg(resolver, reqString(resolver, spec, "arg1"), varNs, strict),
                    dArg(resolver, spec, "arg2", varNs, strict));
            case DATA_RANGE -> df.getSWRLDataRangeAtom(
                    resolver.resolveDataRange(dataRangePredicateRef(resolver, spec), strict),
                    dArg(resolver, spec, "arg1", varNs, strict));
            case SAME_AS -> df.getSWRLSameIndividualAtom(
                    iArg(resolver, reqString(resolver, spec, "arg1"), varNs, strict),
                    iArg(resolver, reqString(resolver, spec, "arg2"), varNs, strict));
            case DIFFERENT_FROM -> df.getSWRLDifferentIndividualsAtom(
                    iArg(resolver, reqString(resolver, spec, "arg1"), varNs, strict),
                    iArg(resolver, reqString(resolver, spec, "arg2"), varNs, strict));
            case BUILTIN -> {
                IRI builtin = resolver.requireAbsoluteIri(
                        reqString(resolver, spec, "builtin"), "builtin");
                List<SWRLDArgument> args = new ArrayList<>();
                for (Object raw : rawList(spec, "args")) {
                    args.add(builtinArg(resolver, raw, varNs, strict));
                }
                if (args.isEmpty()) {
                    throw resolver.invalidArgument("builtin atom needs a non-empty 'args' list.");
                }
                yield df.getSWRLBuiltInAtom(builtin, args);
            }
        };
    }

    // ------------------------------------------------------------------ parsed text atoms

    private static Set<SWRLAtom> buildParsedAtoms(Resolver resolver,
            List<SwrlRuleTextParser.ParsedAtom> parsedAtoms, String varNs, boolean strict,
            Set<String> dataVars) {
        Set<SWRLAtom> out = new LinkedHashSet<>();
        for (SwrlRuleTextParser.ParsedAtom atom : parsedAtoms) {
            out.add(buildParsedAtom(resolver, atom, varNs, strict, dataVars));
        }
        return out;
    }

    private static SWRLAtom buildParsedAtom(Resolver resolver, SwrlRuleTextParser.ParsedAtom atom,
            String varNs, boolean strict, Set<String> dataVars) {
        OWLDataFactory df = resolver.dataFactory();
        String pred = atom.predicate();
        List<SwrlRuleTextParser.ParsedArg> args = atom.args();
        String lowerPred = pred.toLowerCase(Locale.ROOT);

        if (!atom.quotedPredicate()) {
            if ("sameas".equals(lowerPred) || "same_as".equals(lowerPred)
                    || "sameindividual".equals(lowerPred) || "same_individual".equals(lowerPred)) {
                requireArity(resolver, pred, args, 2);
                return df.getSWRLSameIndividualAtom(
                        parsedIArg(resolver, args.get(0), varNs, strict),
                        parsedIArg(resolver, args.get(1), varNs, strict));
            }
            if ("differentfrom".equals(lowerPred) || "different_from".equals(lowerPred)
                    || "differentindividuals".equals(lowerPred)
                    || "different_individuals".equals(lowerPred)) {
                requireArity(resolver, pred, args, 2);
                return df.getSWRLDifferentIndividualsAtom(
                        parsedIArg(resolver, args.get(0), varNs, strict),
                        parsedIArg(resolver, args.get(1), varNs, strict));
            }
            if (isBuiltInPredicate(resolver, pred) || args.size() > 2) {
                IRI builtinIri = resolver.requireAbsoluteIri(pred, "builtin");
                List<SWRLDArgument> dArgs = new ArrayList<>(args.size());
                for (SwrlRuleTextParser.ParsedArg arg : args) {
                    dArgs.add(parsedBuiltInArg(resolver, arg, varNs, strict));
                }
                return df.getSWRLBuiltInAtom(builtinIri, dArgs);
            }
        }

        if (args.size() == 1) {
            SwrlRuleTextParser.ParsedArg arg0 = args.get(0);
            if (arg0 instanceof SwrlRuleTextParser.LiteralArg
                    || isDataRangePredicate(resolver, pred, atom.quotedPredicate())) {
                return df.getSWRLDataRangeAtom(
                        resolver.resolveDataRange(pred, strict),
                        parsedDArg(resolver, arg0, varNs, strict));
            }
            return df.getSWRLClassAtom(
                    resolver.resolveClassExpression(pred, strict),
                    parsedIArg(resolver, arg0, varNs, strict));
        }

        if (args.size() == 2) {
            SwrlRuleTextParser.ParsedArg arg0 = args.get(0);
            SwrlRuleTextParser.ParsedArg arg1 = args.get(1);
            boolean isDataProp = isDataPropertyAtom(resolver, pred, arg1, dataVars);
            if (isDataProp) {
                return df.getSWRLDataPropertyAtom(
                        resolver.resolveDataProperty(pred, strict),
                        parsedIArg(resolver, arg0, varNs, strict),
                        parsedDArg(resolver, arg1, varNs, strict));
            }
            return df.getSWRLObjectPropertyAtom(
                    resolver.resolveObjectProperty(pred, strict),
                    parsedIArg(resolver, arg0, varNs, strict),
                    parsedIArg(resolver, arg1, varNs, strict));
        }

        throw resolver.invalidArgument("Unsupported arity (" + args.size() + ") for SWRL atom '"
                + pred + "'.");
    }

    /** Variables clearly bound to data values (used in built-ins or explicit data-range predicates). */
    private static Set<String> inferDataVariables(Resolver resolver,
            SwrlRuleTextParser.ParsedRule rule) {
        Set<String> vars = new HashSet<>();
        List<SwrlRuleTextParser.ParsedAtom> all = new ArrayList<>(rule.body());
        all.addAll(rule.head());
        for (SwrlRuleTextParser.ParsedAtom atom : all) {
            if (!atom.quotedPredicate()
                    && (isBuiltInPredicate(resolver, atom.predicate()) || atom.args().size() > 2)) {
                for (SwrlRuleTextParser.ParsedArg arg : atom.args()) {
                    if (arg instanceof SwrlRuleTextParser.VariableArg v) {
                        vars.add(v.rawWithQuestionMark());
                    }
                }
            } else if (atom.args().size() == 1 && looksLikeSyntacticDataRange(atom.predicate())
                    && atom.args().get(0) instanceof SwrlRuleTextParser.VariableArg v) {
                vars.add(v.rawWithQuestionMark());
            }
        }
        return vars;
    }

    private static boolean isBuiltInPredicate(Resolver resolver, String pred) {
        if (SwrlVocabulary.isBuiltInNamespace(pred)) {
            return true;
        }
        if (!SwrlVocabulary.hasBuiltInPrefix(pred)) {
            return false;
        }
        // Respect ontologies that declare their own domain class/property under a prefix such as
        // 'temporal:' rather than misclassifying a declared ontology property as a SWRL built-in.
        Set<OWLEntity> existing = resolver.findEntities(pred);
        boolean declaredAsOntologyPredicate = existing.stream().anyMatch(
                e -> e.isOWLClass() || e.isOWLObjectProperty() || e.isOWLDataProperty());
        return !declaredAsOntologyPredicate;
    }

    private static boolean isDataRangePredicate(Resolver resolver, String pred, boolean quoted) {
        if (quoted) {
            Set<OWLEntity> matches = resolver.findEntities(pred);
            return matches.stream().anyMatch(OWLEntity::isOWLDatatype)
                    && matches.stream().noneMatch(OWLEntity::isOWLClass);
        }
        if (looksLikeSyntacticDataRange(pred)) {
            return true;
        }
        Set<OWLEntity> matches = resolver.findEntities(pred);
        boolean hasDatatype = matches.stream().anyMatch(OWLEntity::isOWLDatatype);
        boolean hasClass = matches.stream().anyMatch(OWLEntity::isOWLClass);
        return hasDatatype && !hasClass;
    }

    private static boolean looksLikeSyntacticDataRange(String pred) {
        String s = pred.trim();
        if (s.contains("[") || (s.startsWith("{") && s.endsWith("}"))) {
            return true;
        }
        String clean = stripAngleBrackets(s);
        String lower = clean.toLowerCase(Locale.ROOT);
        if (lower.startsWith("xsd:") || lower.startsWith("http://www.w3.org/2001/xmlschema#")
                || "rdfs:literal".equals(lower) || "rdf:plainliteral".equals(lower)
                || "owl:real".equals(lower) || "owl:rational".equals(lower)) {
            return true;
        }
        for (OWL2Datatype dt : OWL2Datatype.values()) {
            if (dt.getShortForm().equals(s) || dt.getIRI().toString().equals(clean)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDataPropertyAtom(Resolver resolver, String pred,
            SwrlRuleTextParser.ParsedArg arg1, Set<String> dataVars) {
        if (arg1 instanceof SwrlRuleTextParser.LiteralArg) {
            return true;
        }
        Set<OWLEntity> matches = resolver.findEntities(pred);
        boolean hasData = matches.stream().anyMatch(OWLEntity::isOWLDataProperty);
        boolean hasObj = matches.stream().anyMatch(OWLEntity::isOWLObjectProperty);
        if (hasData && !hasObj) {
            return true;
        }
        if (hasObj && !hasData) {
            return false;
        }
        if (arg1 instanceof SwrlRuleTextParser.VariableArg v && dataVars.contains(v.rawWithQuestionMark())) {
            return true;
        }
        return false;
    }

    private static SWRLIArgument parsedIArg(Resolver resolver, SwrlRuleTextParser.ParsedArg arg,
            String varNs, boolean strict) {
        if (arg instanceof SwrlRuleTextParser.VariableArg v) {
            IRI varIri = resolver.variableIri(v.rawWithQuestionMark(), varNs);
            return resolver.dataFactory().getSWRLVariable(varIri);
        }
        if (arg instanceof SwrlRuleTextParser.TermArg t) {
            return resolver.dataFactory().getSWRLIndividualArgument(
                    resolver.resolveIndividual(t.ref(), strict));
        }
        if (arg instanceof SwrlRuleTextParser.LiteralArg l) {
            throw resolver.invalidArgument("Literal argument '" + l.lexical()
                    + "' cannot be used where an individual or variable is required.");
        }
        throw resolver.invalidArgument("Unsupported SWRL individual argument: " + arg);
    }

    /**
     * Resolve an argument to a {@link org.semanticweb.owlapi.model.SWRLBuiltInAtom}. Quoted
     * strings, numbers, and booleans remain {@code SWRLLiteralArgument}s; {@code ?}-variables
     * become {@code SWRLVariable}s; bare or angle-bracketed entity/IRI references (such as
     * {@code temporal:Minutes}, {@code ex:Person}, or declared ontology terms for {@code tbox:}/
     * {@code abox:}/{@code rbox:} built-ins) are encoded as {@code SWRLVariable(entityIri)} so
     * they serialize to RDF resource nodes matching SWRLAPI's built-in entity arguments.
     */
    private static SWRLDArgument parsedBuiltInArg(Resolver resolver,
            SwrlRuleTextParser.ParsedArg arg, String varNs, boolean strict) {
        OWLDataFactory df = resolver.dataFactory();
        if (arg instanceof SwrlRuleTextParser.TermArg t) {
            IRI entityIri = tryResolveBuiltInEntityArg(resolver, t.ref());
            if (entityIri != null) {
                return df.getSWRLVariable(entityIri);
            }
        }
        return parsedDArg(resolver, arg, varNs, strict);
    }

    private static IRI tryResolveBuiltInEntityArg(Resolver resolver, String ref) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        String clean = stripAngleBrackets(ref);
        // 1. Declared ontology entity (unambiguous single IRI — e.g. abox:caa(Person, ?i))
        Set<OWLEntity> matched = resolver.findEntities(ref);
        if (!matched.isEmpty()) {
            Set<IRI> distinctIris = new LinkedHashSet<>();
            for (OWLEntity e : matched) {
                distinctIris.add(e.getIRI());
            }
            if (distinctIris.size() == 1) {
                return distinctIris.iterator().next();
            }
        }
        // 2. Explicit <absoluteIRI> or well-known SWRL/SWRLAPI CURIE (e.g. temporal:Minutes)
        IRI wellKnown = SwrlVocabulary.expandWellKnownCurie(clean);
        if (wellKnown != null) {
            return wellKnown;
        }
        if (ref.trim().startsWith("<") && ref.trim().endsWith(">") && clean.contains(":")) {
            return IRI.create(clean);
        }
        // 3. Registered ontology prefix CURIE (e.g. ex:MyClass)
        int colon = clean.indexOf(':');
        if (colon >= 0 && colon < clean.length() - 1 && !clean.contains(" ")) {
            try {
                return resolver.requireAbsoluteIri(clean, "built-in entity argument");
            } catch (RuntimeException ignored) {
                // Fall back to plain literal if not an absolute IRI or registered prefix.
            }
        }
        return null;
    }

    /** True when the rule is a SQWRL query (head contains at least one {@code sqwrl:} built-in). */
    public static boolean isSqwrlQuery(SWRLRule rule) {
        if (rule == null) {
            return false;
        }
        for (SWRLAtom atom : rule.getHead()) {
            if (atom instanceof org.semanticweb.owlapi.model.SWRLBuiltInAtom bi
                    && bi.getPredicate().toString().startsWith(SwrlVocabulary.SQWRL_NS)) {
                return true;
            }
        }
        return false;
    }

    private static SWRLDArgument parsedDArg(Resolver resolver, SwrlRuleTextParser.ParsedArg arg,
            String varNs, boolean strict) {
        OWLDataFactory df = resolver.dataFactory();
        if (arg instanceof SwrlRuleTextParser.VariableArg v) {
            IRI varIri = resolver.variableIri(v.rawWithQuestionMark(), varNs);
            return df.getSWRLVariable(varIri);
        }
        if (arg instanceof SwrlRuleTextParser.LiteralArg l) {
            return df.getSWRLLiteralArgument(toLiteral(resolver, l.lexical(), l.datatype(), l.lang(), strict));
        }
        if (arg instanceof SwrlRuleTextParser.TermArg t) {
            return df.getSWRLLiteralArgument(df.getOWLLiteral(t.ref()));
        }
        throw resolver.invalidArgument("Unsupported SWRL data argument: " + arg);
    }

    // ------------------------------------------------------------------ shared helpers

    private static String predicateRef(Resolver resolver, Map<String, Object> spec) {
        String iri = optString(spec, "predicate_iri");
        return iri != null ? iri : reqString(resolver, spec, "predicate");
    }

    private static String dataRangePredicateRef(Resolver resolver, Map<String, Object> spec) {
        String iri = optString(spec, "predicate_iri");
        if (iri != null) return iri;
        String pred = optString(spec, "predicate");
        if (pred != null) return pred;
        String range = optString(spec, "range");
        if (range != null) return range;
        throw resolver.invalidArgument(
                "data_range atom requires 'predicate', 'predicate_iri', or 'range'.");
    }

    private static SWRLIArgument iArg(Resolver resolver, String arg, String varNs, boolean strict) {
        IRI varIri = resolver.variableIri(arg, varNs);
        if (varIri != null) {
            return resolver.dataFactory().getSWRLVariable(varIri);
        }
        return resolver.dataFactory().getSWRLIndividualArgument(
                resolver.resolveIndividual(arg, strict));
    }

    private static SWRLDArgument dArg(Resolver resolver, Map<String, Object> spec, String varKey,
            String varNs, boolean strict) {
        String varOrLit = optString(spec, varKey);
        if (varOrLit != null) {
            return dArgString(resolver, varOrLit, varNs);
        }
        String value = reqString(resolver, spec, "value");
        String datatype = optString(spec, "datatype");
        String lang = optString(spec, "lang");
        return resolver.dataFactory().getSWRLLiteralArgument(
                toLiteral(resolver, value, datatype, lang, strict));
    }

    private static SWRLDArgument dArgString(Resolver resolver, String ref, String varNs) {
        IRI varIri = resolver.variableIri(ref, varNs);
        if (varIri != null) {
            return resolver.dataFactory().getSWRLVariable(varIri);
        }
        return resolver.dataFactory().getSWRLLiteralArgument(
                resolver.dataFactory().getOWLLiteral(ref));
    }

    @SuppressWarnings("unchecked")
    private static SWRLDArgument builtinArg(Resolver resolver, Object raw, String varNs,
            boolean strict) {
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> litMap = (Map<String, Object>) map;
            String value = reqString(resolver, litMap, "value");
            String datatype = optString(litMap, "datatype");
            String lang = optString(litMap, "lang");
            return resolver.dataFactory().getSWRLLiteralArgument(
                    toLiteral(resolver, value, datatype, lang, strict));
        }
        return dArgString(resolver, String.valueOf(raw), varNs);
    }

    private static OWLLiteral toLiteral(Resolver resolver, String value, String datatype,
            String lang, boolean strict) {
        OWLDataFactory df = resolver.dataFactory();
        if (datatype != null) {
            return df.getOWLLiteral(value, resolver.resolveDatatype(datatype, strict));
        }
        if (lang != null) {
            return df.getOWLLiteral(value, lang);
        }
        return df.getOWLLiteral(value);
    }

    private static void requireArity(Resolver resolver, String pred,
            List<SwrlRuleTextParser.ParsedArg> args, int expected) {
        if (args.size() != expected) {
            throw resolver.invalidArgument("SWRL atom '" + pred + "' requires " + expected
                    + " arguments, got " + args.size() + ".");
        }
    }

    private static String stripAngleBrackets(String value) {
        String s = value.trim();
        return s.startsWith("<") && s.endsWith(">") && s.length() > 2
                ? s.substring(1, s.length() - 1).trim()
                : s;
    }

    private static String optString(Map<String, Object> map, String key) {
        Object v = map.get(key);
        if (v instanceof String s) {
            String trimmed = s.trim();
            return trimmed.isEmpty() ? null : trimmed;
        }
        return null;
    }

    private static String reqString(Resolver resolver, Map<String, Object> map, String key) {
        String v = optString(map, key);
        if (v == null) {
            throw resolver.invalidArgument("Missing required field '" + key + "'.");
        }
        return v;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objList(Map<String, Object> map, String key) {
        Object v = map.get(key);
        if (!(v instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                out.add((Map<String, Object>) m);
            }
        }
        return out;
    }

    private static List<Object> rawList(Map<String, Object> map, String key) {
        Object v = map.get(key);
        List<Object> out = new ArrayList<>();
        if (v instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    out.add(item);
                }
            }
        } else if (v != null) {
            out.add(v);
        }
        return out;
    }
}
