package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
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
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.SWRLArgument;
import org.semanticweb.owlapi.model.SWRLAtom;
import org.semanticweb.owlapi.model.SWRLBuiltInAtom;
import org.semanticweb.owlapi.model.SWRLClassAtom;
import org.semanticweb.owlapi.model.SWRLDArgument;
import org.semanticweb.owlapi.model.SWRLDataPropertyAtom;
import org.semanticweb.owlapi.model.SWRLDataRangeAtom;
import org.semanticweb.owlapi.model.SWRLDifferentIndividualsAtom;
import org.semanticweb.owlapi.model.SWRLIndividualArgument;
import org.semanticweb.owlapi.model.SWRLLiteralArgument;
import org.semanticweb.owlapi.model.SWRLObjectPropertyAtom;
import org.semanticweb.owlapi.model.SWRLRule;
import org.semanticweb.owlapi.model.SWRLSameIndividualAtom;
import org.semanticweb.owlapi.model.SWRLVariable;

import io.github.hakjuoh.protege_mcp.core.owl.SwrlRuleBuilder;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Structured and text-syntax read/add/remove for SWRL rules ({@link SWRLRule} axioms).
 *
 * <p>Rules may be supplied either in structured {@code body}/{@code head} atom form (preserving
 * exact variable IRIs and all atom kinds including {@code data_range}) or in SWRL text syntax
 * via {@code rule} (e.g. {@code Person(?x) ^ hasAge(?x, ?a) -> Adult(?x)}). Rule-level
 * annotations ({@code rdfs:label}, {@code dcterms:description}, ...) are carried via the same
 * {@code annotations} operand as the other write tools.
 *
 * <p>An argument string starting with {@code ?} is a variable: {@code ?name} resolves to
 * {@code variable_namespace + name} (default {@value #DEFAULT_VARIABLE_NS}), {@code ?prefix:name}
 * expands registered prefixes, and {@code ?<absoluteIRI>} uses that exact IRI. {@code list_rules}
 * emits variable arguments as {@code ?<absoluteIRI>}, so a listed rule round-trips through
 * {@code add_rule} with no namespace hint.
 */
public final class RuleTools {

    private RuleTools() {
    }

    /** Default scheme-valid URN namespace for {@code ?name} variables when omitted. */
    static final String DEFAULT_VARIABLE_NS = SwrlRuleBuilder.DEFAULT_VARIABLE_NS;

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("list_rules",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    boolean includeImports = Tools.optBool(a, "include_imports", false);
                    return ctx.access().compute(mm -> listRules(mm, includeImports));
                });
        tools.tool("add_rule",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String ruleText = Tools.optString(a, "rule");
                    List<Map<String, Object>> head = Tools.objList(a, "head");
                    if (ruleText == null && head.isEmpty()) {
                        throw ToolArgException.prevented(
                                "A SWRL rule needs either 'rule' text or at least one head atom (body may be empty).");
                    }
                    return WriteTools.write(ctx, ex, "add SWRL rule", mm -> addRule(mm, a));
                });
        tools.tool("remove_rule",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String ruleText = Tools.optString(a, "rule");
                    List<Map<String, Object>> body = Tools.objList(a, "body");
                    List<Map<String, Object>> head = Tools.objList(a, "head");
                    Integer index = a.containsKey("index") ? Tools.optInt(a, "index", -1) : null;
                    String label = Tools.optString(a, "label");
                    if (ruleText == null && body.isEmpty() && head.isEmpty() && index == null && label == null) {
                        return Tools.error("Identify the rule to remove: pass 'index' and/or 'label', "
                                + "'rule' text, or the structured 'body'/'head' of the rule.");
                    }
                    return WriteTools.write(ctx, ex, "remove SWRL rule", mm -> removeRule(mm, a));
                });
    }

    // ------------------------------------------------------------------ shared builder

    static SWRLRule buildRule(OWLModelManager mm, Map<String, Object> a,
            Set<OWLAnnotation> annotations, boolean strict,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
        return SwrlRuleBuilder.build(liveResolver(mm, batchDeclared), a, annotations, strict);
    }

    private static SwrlRuleBuilder.Resolver liveResolver(OWLModelManager mm,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
        Map<IRI, Set<EntityType<?>>> declared = batchDeclared == null ? Map.of() : batchDeclared;
        return new SwrlRuleBuilder.Resolver() {
            @Override
            public OWLDataFactory dataFactory() {
                return mm.getOWLDataFactory();
            }

            @Override
            public OWLClassExpression resolveClassExpression(String ref, boolean strict) {
                return EntityResolver.resolveClassExpression(mm, ref, strict, declared);
            }

            @Override
            public OWLObjectPropertyExpression resolveObjectProperty(String ref, boolean strict) {
                return Tools.resolveObjectProperty(mm, ref, strict);
            }

            @Override
            public OWLDataProperty resolveDataProperty(String ref, boolean strict) {
                return Tools.resolveDataProperty(mm, ref, strict);
            }

            @Override
            public OWLDataRange resolveDataRange(String ref, boolean strict) {
                return Tools.resolveDataRange(mm, ref, strict);
            }

            @Override
            public OWLNamedIndividual resolveIndividual(String ref, boolean strict) {
                return Tools.resolveIndividual(mm, ref, strict);
            }

            @Override
            public OWLDatatype resolveDatatype(String ref, boolean strict) {
                return Tools.resolveDatatype(mm, ref, strict);
            }

            @Override
            public IRI requireAbsoluteIri(String ref, String what) {
                return EntityResolver.requireAbsoluteIri(mm, ref, what);
            }

            @Override
            public IRI variableIri(String arg, String variableNamespace) {
                return RuleTools.variableIri(mm, arg, variableNamespace);
            }

            @Override
            public Set<OWLEntity> findEntities(String ref) {
                return EntityResolver.findEntities(mm, ref);
            }

            @Override
            public RuntimeException invalidArgument(String message) {
                return new ToolArgException(message);
            }
        };
    }

    // ------------------------------------------------------------------ remove

    static CallToolResult removeRule(OWLModelManager mm, Map<String, Object> a) {
        String ruleText = Tools.optString(a, "rule");
        List<Map<String, Object>> head = Tools.objList(a, "head");
        Integer index = a.containsKey("index") ? Tools.optInt(a, "index", -1) : null;
        String label = Tools.optString(a, "label");
        boolean removeAll = Tools.optBool(a, "all", false);
        OWLOntology ont = mm.getActiveOntology();
        if (ruleText != null || !head.isEmpty()) {
            Set<OWLAnnotation> annotations = Tools.annotationSet(mm, a, "annotations");
            SWRLRule rule = buildRule(mm, a, annotations, false, Map.of());
            if (!ont.containsAxiom(rule)) {
                return Tools.error("No such rule in the active ontology: "
                        + renderRule(mm, rule));
            }
            mm.applyChange(new RemoveAxiom(ont, rule));
            return Tools.json().put("removed", 1)
                    .put("rule", ruleJson(mm, rule, -1)).result();
        }
        List<SWRLRule> sorted = sortedRules(mm, ont);
        List<SWRLRule> targets = new ArrayList<>();
        if (index != null) {
            if (index < 0 || index >= sorted.size()) {
                return Tools.error("index " + index + " is out of range (0.."
                        + (sorted.size() - 1) + "); see list_rules.");
            }
            SWRLRule indexed = sorted.get(index);
            if (label != null && !hasLabel(indexed, label)) {
                return Tools.error("Rule at index " + index + " does not have rdfs:label '" + label
                        + "'; nothing removed. See list_rules.");
            }
            targets.add(indexed);
        } else if (label != null) {
            List<Integer> matchedIndices = new ArrayList<>();
            for (int i = 0; i < sorted.size(); i++) {
                SWRLRule r = sorted.get(i);
                if (hasLabel(r, label)) {
                    targets.add(r);
                    matchedIndices.add(i);
                }
            }
            if (targets.isEmpty()) {
                return Tools.error("No rule has rdfs:label '" + label + "'; see list_rules.");
            }
            if (targets.size() > 1 && !removeAll) {
                return Tools.error("Multiple rules (" + targets.size() + ") have rdfs:label '" + label
                        + "' at indices " + matchedIndices + "; pass 'index' to remove a single rule "
                        + "or all=true to remove all matching rules.");
            }
        }
        List<Map<String, Object>> removed = new ArrayList<>();
        for (SWRLRule r : targets) {
            mm.applyChange(new RemoveAxiom(ont, r));
            removed.add(ruleJson(mm, r, -1));
        }
        return Tools.json().put("removed", removed.size())
                .put("rules", removed).result();
    }

    // ------------------------------------------------------------------ add

    static CallToolResult addRule(OWLModelManager mm, Map<String, Object> a) {
        String ruleText = Tools.optString(a, "rule");
        List<Map<String, Object>> head = Tools.objList(a, "head");
        if (ruleText == null && head.isEmpty()) {
            throw ToolArgException.prevented(
                    "A SWRL rule needs either 'rule' text or at least one head atom (body may be empty).");
        }
        boolean strict = Tools.optBool(a, "strict", false);
        OWLOntology ont = mm.getActiveOntology();
        OWLDataFactory df = mm.getOWLDataFactory();
        Set<OWLAnnotation> annotations = Tools.annotationSet(mm, a, "annotations", strict);
        SWRLRule rule = buildRule(mm, a, annotations, strict, Map.of());
        Set<OWLEntity> minted = PreviewTools.newEntities(
                ont.getImportsClosure(), rule.getAxiomWithoutAnnotations());
        if (strict && !minted.isEmpty()) {
            throw ToolArgException.prevented(
                    "Refusing to add rule (strict): the reference(s) "
                            + EntityRendering.renderMinted(mm, minted)
                            + " are not declared anywhere in the imports closure and would be created"
                            + " as new, empty entities — likely a typo'd IRI/name. Fix the reference,"
                            + " create the entity first, or set strict=false to allow minting.");
        }
        boolean already = ont.containsAxiom(rule);
        List<OWLOntologyChange> changes = new ArrayList<>();
        changes.add(new AddAxiom(ont, rule));
        EntityWriteService.declareMinted(df, ont, minted, changes);
        EntityWriteService.declareUsedAnnotationProperties(df, ont, changes);
        mm.applyChanges(changes);
        Tools.Json out = Tools.json()
                .put("added", !already)
                .put("already_present", already)
                .put("rule", ruleJson(mm, rule, -1));
        if (!minted.isEmpty()) {
            List<Map<String, Object>> ne = new ArrayList<>();
            for (OWLEntity e : minted) {
                ne.add(Tools.entityJson(mm, e));
            }
            out.put("new_entities", ne);
        }
        return out.result();
    }

    // ------------------------------------------------------------------ list

    private static CallToolResult listRules(OWLModelManager mm, boolean includeImports) {
        OWLOntology ont = mm.getActiveOntology();
        Set<SWRLRule> rules = new LinkedHashSet<>(ont.getAxioms(AxiomType.SWRL_RULE));
        if (includeImports) {
            for (OWLOntology o : ont.getImportsClosure()) {
                rules.addAll(o.getAxioms(AxiomType.SWRL_RULE));
            }
        }
        List<SWRLRule> sorted = new ArrayList<>(rules);
        sorted.sort(Comparator.comparing(r -> renderRule(mm, r)));
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            items.add(ruleJson(mm, sorted.get(i), i));
        }
        return Tools.json()
                .put("count", sorted.size())
                .put("rules", items)
                .result();
    }

    /**
     * Rules of an ontology in the SAME deterministic order {@code list_rules} returns — sorted by the
     * rendered string, so an {@code index} a caller saw in list_rules (without include_imports) selects
     * the same rule here.
     */
    private static List<SWRLRule> sortedRules(OWLModelManager mm, OWLOntology ont) {
        List<SWRLRule> sorted = new ArrayList<>(ont.getAxioms(AxiomType.SWRL_RULE));
        sorted.sort(Comparator.comparing(r -> renderRule(mm, r)));
        return sorted;
    }

    // ------------------------------------------------------------------ helpers (retained for unit tests)

    /**
     * The predicate reference for a class/object/data atom: {@code predicate_iri} (preferred, so
     * list_rules output replays verbatim across ontologies) else the display-name {@code predicate}.
     */
    static String predicateRef(Map<String, Object> spec) {
        String iri = Tools.optString(spec, "predicate_iri");
        return iri != null ? iri : Tools.reqString(spec, "predicate");
    }

    /**
     * The variable IRI for a {@code ?}-prefixed argument, or {@code null} when {@code arg} is not a
     * variable. {@code ?<absoluteIRI>} uses that IRI exactly; {@code ?name} expands against
     * {@code varNs}.
     */
    static IRI variableIri(String arg, String varNs) {
        return variableIri(null, arg, varNs);
    }

    /**
     * {@link #variableIri(String, String)} that also expands a registered-prefix CURIE ({@code ?ex:process1})
     * against the ontology's prefix map and refuses an unregistered {@code ?prefix:name}.
     */
    static IRI variableIri(OWLModelManager mm, String arg, String varNs) {
        if (arg == null || arg.isEmpty() || arg.charAt(0) != '?') {
            return null;
        }
        String name = arg.substring(1).trim();
        if (name.isEmpty()) {
            throw new ToolArgException("Empty variable name in '" + arg + "'.");
        }
        if (mm != null) {
            IRI curie = EntityResolver.expandCurie(mm, name);
            if (curie != null) {
                return curie;
            }
            if (Tools.asIri(name) != null && EntityResolver.looksLikeUnregisteredCurie(name)) {
                throw new ToolArgException("The prefix of variable '" + arg + "' is not registered in the active "
                        + "ontology. Register it with set_prefix, use a full ?<IRI>, or use a plain ?name.");
            }
        }
        IRI asIri = Tools.asIri(name);
        if (asIri != null) {
            return asIri;
        }
        String ns = varNs == null ? DEFAULT_VARIABLE_NS : varNs;
        return IRI.create(ns + name);
    }

    // ------------------------------------------------------------------ render rules (SWRL → structured)

    static Map<String, Object> ruleJson(OWLModelManager mm, SWRLRule rule, int index) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (index >= 0) {
            m.put("index", index);
        }
        m.put("body", atomsJson(mm, rule.getBody()));
        m.put("head", atomsJson(mm, rule.getHead()));
        List<String> vars = new ArrayList<>();
        for (SWRLVariable v : rule.getVariables()) {
            vars.add(v.getIRI().toString());
        }
        m.put("variables", vars);
        List<Map<String, Object>> anns = new ArrayList<>();
        for (OWLAnnotation ann : rule.getAnnotations()) {
            anns.add(Tools.annotationJson(mm, ann));
        }
        if (!anns.isEmpty()) {
            m.put("annotations", anns);
        }
        m.put("rendering", renderRule(mm, rule));
        return m;
    }

    private static List<Map<String, Object>> atomsJson(OWLModelManager mm, Set<SWRLAtom> atoms) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (SWRLAtom atom : atoms) {
            out.add(atomJson(mm, atom));
        }
        return out;
    }

    private static Map<String, Object> atomJson(OWLModelManager mm, SWRLAtom atom) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (atom instanceof SWRLClassAtom a) {
            m.put("type", "class");
            m.put("predicate", Tools.renderObject(mm, a.getPredicate()));
            if (!a.getPredicate().isAnonymous()) {
                m.put("predicate_iri", a.getPredicate().asOWLClass().getIRI().toString());
            }
            m.put("arg1", argString(a.getArgument()));
        } else if (atom instanceof SWRLObjectPropertyAtom a) {
            m.put("type", "object_property");
            m.put("predicate", Tools.renderObject(mm, a.getPredicate()));
            if (!a.getPredicate().isAnonymous()) {
                m.put("predicate_iri", a.getPredicate().asOWLObjectProperty().getIRI().toString());
            }
            m.put("arg1", argString(a.getFirstArgument()));
            m.put("arg2", argString(a.getSecondArgument()));
        } else if (atom instanceof SWRLDataPropertyAtom a) {
            m.put("type", "data_property");
            m.put("predicate", Tools.renderObject(mm, a.getPredicate()));
            if (!a.getPredicate().isAnonymous()) {
                m.put("predicate_iri", a.getPredicate().asOWLDataProperty().getIRI().toString());
            }
            m.put("arg1", argString(a.getFirstArgument()));
            putDataArg(m, "arg2", a.getSecondArgument());
        } else if (atom instanceof SWRLDataRangeAtom a) {
            m.put("type", "data_range");
            m.put("predicate", renderDataRange(mm, a.getPredicate()));
            if (a.getPredicate().isDatatype()) {
                m.put("predicate_iri", a.getPredicate().asOWLDatatype().getIRI().toString());
            }
            putDataArg(m, "arg1", a.getArgument());
        } else if (atom instanceof SWRLSameIndividualAtom a) {
            m.put("type", "same_as");
            m.put("arg1", argString(a.getFirstArgument()));
            m.put("arg2", argString(a.getSecondArgument()));
        } else if (atom instanceof SWRLDifferentIndividualsAtom a) {
            m.put("type", "different_from");
            m.put("arg1", argString(a.getFirstArgument()));
            m.put("arg2", argString(a.getSecondArgument()));
        } else if (atom instanceof SWRLBuiltInAtom a) {
            m.put("type", "builtin");
            m.put("builtin", a.getPredicate().toString());
            List<Object> args = new ArrayList<>();
            for (SWRLDArgument d : a.getArguments()) {
                args.add(dArgJson(d));
            }
            m.put("args", args);
        } else {
            m.put("type", "unknown");
            m.put("rendering", atom.toString());
        }
        return m;
    }

    /** A single SWRL argument as a string: a variable as {@code ?<IRI>}, an individual IRI, or a literal. */
    private static String argString(SWRLArgument arg) {
        if (arg instanceof SWRLVariable v) {
            return "?" + v.getIRI().toString();
        }
        if (arg instanceof SWRLIndividualArgument ind) {
            return ind.getIndividual().toStringID();
        }
        if (arg instanceof SWRLLiteralArgument lit) {
            return lit.getLiteral().getLiteral();
        }
        return arg.toString();
    }

    /**
     * Emit a data argument so it round-trips: a {@code ?}-variable under {@code varKey}; a literal
     * as {@code value} plus {@code lang}/{@code datatype} when non-plain.
     */
    private static void putDataArg(Map<String, Object> m, String varKey, SWRLDArgument arg) {
        if (arg instanceof SWRLLiteralArgument litArg) {
            OWLLiteral lit = litArg.getLiteral();
            m.put("value", lit.getLiteral());
            if (lit.hasLang()) {
                m.put("lang", lit.getLang());
            } else if (!lit.getDatatype().isString()) {
                m.put("datatype", lit.getDatatype().getIRI().toString());
            }
        } else {
            m.put(varKey, argString(arg));
        }
    }

    /**
     * A builtin d-argument as JSON: a {@code ?}variable or a plain (xsd:string) literal as a String, a
     * typed/lang literal as {@code {value, datatype|lang}} so it round-trips through add_rule.
     */
    static Object dArgJson(SWRLDArgument arg) {
        if (arg instanceof SWRLLiteralArgument litArg) {
            OWLLiteral lit = litArg.getLiteral();
            if (lit.hasLang()) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("value", lit.getLiteral());
                o.put("lang", lit.getLang());
                return o;
            }
            if (!lit.getDatatype().isString()) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("value", lit.getLiteral());
                o.put("datatype", lit.getDatatype().getIRI().toString());
                return o;
            }
            String lexical = lit.getLiteral();
            if (lexical.startsWith("?")) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("value", lexical);
                return o;
            }
            return lexical;
        }
        return argString(arg);
    }

    private static final String SWRLB_NS = SwrlRuleBuilder.SWRLB_NS;
    private static final String SQWRL_NS = SwrlRuleBuilder.SQWRL_NS;

    /** Render a rule as {@code body -> head} with each atom {@code predicate(args)}. */
    static String renderRule(OWLModelManager mm, SWRLRule rule) {
        return renderAtoms(mm, rule.getBody()) + " -> " + renderAtoms(mm, rule.getHead());
    }

    private static String renderAtoms(OWLModelManager mm, Set<SWRLAtom> atoms) {
        StringBuilder sb = new StringBuilder();
        for (SWRLAtom atom : atoms) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(renderAtom(mm, atom));
        }
        return sb.toString();
    }

    private static String renderAtom(OWLModelManager mm, SWRLAtom atom) {
        if (atom instanceof SWRLClassAtom a) {
            return Tools.renderObject(mm, a.getPredicate()) + "(" + renderArg(mm, a.getArgument()) + ")";
        }
        if (atom instanceof SWRLObjectPropertyAtom a) {
            return Tools.renderObject(mm, a.getPredicate()) + "(" + renderArg(mm, a.getFirstArgument())
                    + ", " + renderArg(mm, a.getSecondArgument()) + ")";
        }
        if (atom instanceof SWRLDataPropertyAtom a) {
            return Tools.renderObject(mm, a.getPredicate()) + "(" + renderArg(mm, a.getFirstArgument())
                    + ", " + renderArg(mm, a.getSecondArgument()) + ")";
        }
        if (atom instanceof SWRLDataRangeAtom a) {
            return renderDataRange(mm, a.getPredicate()) + "(" + renderArg(mm, a.getArgument()) + ")";
        }
        if (atom instanceof SWRLSameIndividualAtom a) {
            return "sameAs(" + renderArg(mm, a.getFirstArgument()) + ", "
                    + renderArg(mm, a.getSecondArgument()) + ")";
        }
        if (atom instanceof SWRLDifferentIndividualsAtom a) {
            return "differentFrom(" + renderArg(mm, a.getFirstArgument()) + ", "
                    + renderArg(mm, a.getSecondArgument()) + ")";
        }
        if (atom instanceof SWRLBuiltInAtom a) {
            StringBuilder sb = new StringBuilder(renderBuiltin(a.getPredicate())).append("(");
            boolean first = true;
            for (SWRLDArgument d : a.getArguments()) {
                if (!first) {
                    sb.append(", ");
                }
                sb.append(renderArg(mm, d));
                first = false;
            }
            return sb.append(")").toString();
        }
        return atom.toString();
    }

    /** Render an {@link OWLDataRange} in round-trippable Manchester syntax (e.g. {@code xsd:integer[>= 18]}). */
    private static String renderDataRange(OWLModelManager mm, OWLDataRange range) {
        if (range.isDatatype()) {
            return Tools.renderObject(mm, range);
        }
        org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl renderer =
                new org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl();
        return renderer.render(range).replaceAll("\\s+", " ").trim();
    }

    private static String renderArg(OWLModelManager mm, SWRLArgument arg) {
        if (arg instanceof SWRLVariable v) {
            return "?" + shortName(v.getIRI());
        }
        if (arg instanceof SWRLIndividualArgument ind) {
            return Tools.renderObject(mm, ind.getIndividual());
        }
        if (arg instanceof SWRLLiteralArgument lit) {
            return lit.getLiteral().getLiteral();
        }
        return arg.toString();
    }

    private static String renderBuiltin(IRI builtin) {
        String s = builtin.toString();
        if (s.startsWith(SWRLB_NS)) {
            return "swrlb:" + s.substring(SWRLB_NS.length());
        }
        if (s.startsWith(SQWRL_NS)) {
            return "sqwrl:" + s.substring(SQWRL_NS.length());
        }
        return shortName(builtin);
    }

    private static String shortName(IRI iri) {
        String frag = iri.getFragment();
        if (frag != null && !frag.isEmpty()) {
            return frag;
        }
        String s = iri.toString();
        int slash = s.lastIndexOf('/');
        return slash >= 0 && slash < s.length() - 1 ? s.substring(slash + 1) : s;
    }

    private static boolean hasLabel(SWRLRule rule, String label) {
        for (OWLAnnotation ann : rule.getAnnotations()) {
            if (ann.getProperty().isLabel() && ann.getValue().asLiteral().isPresent()
                    && label.equals(ann.getValue().asLiteral().get().getLiteral())) {
                return true;
            }
        }
        return false;
    }
}
