package io.github.hakjuoh.protege_mcp.template.ottr;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;

import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.AnonBlank;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Arg;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.BlankLabel;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Const;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Instance;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.ListTerm;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.None;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Param;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Pos;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Program;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Template;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Term;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Var;

/**
 * Expands stOTTR instances into an RDF triple set with the semantics of the OTTR reference implementation:
 * {@code none} handling, default values, per-expansion blank nodes, list terms (RDF collections) and the
 * {@code cross}/{@code zipMin}/{@code zipMax} expansion modes. The result is deterministic: blank nodes are
 * labelled in creation order.
 */
public final class OttrExpander {

    public static final String RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";
    public static final String OTTR_TRIPLE = StOttrParser.OTTR_NS + "Triple";
    public static final String OTTR_NULLABLE_TRIPLE = StOttrParser.OTTR_NS + "NullableTriple";

    static final int MAX_TRIPLES = 100_000;
    static final int MAX_EXPANSIONS = 200_000;
    static final int MAX_DEPTH = 64;

    private static final Map<String, Template> BUILTINS = OttrStandardLibrary.templates();
    private static final Set<String> NON_OVERRIDABLE_BUILTINS = OttrStandardLibrary.nonOverridableIris();

    private sealed interface Value permits NodeVal, NoneVal, ListVal {
    }

    private record NodeVal(Node node) implements Value {
    }

    private record NoneVal() implements Value {
    }

    private record ListVal(List<Value> items) implements Value {
    }

    /** Result of an expansion. */
    public record Result(List<Triple> triples, boolean success) {
    }

    private final Map<String, Template> templates = new LinkedHashMap<>();
    private final List<TemplateDiagnostic> diagnostics;
    private final Set<Triple> out = new LinkedHashSet<>();
    private int blankCounter;
    private int expansions;
    private boolean failed;

    private OttrExpander(List<TemplateDiagnostic> diagnostics) {
        this.diagnostics = diagnostics;
    }

    /** The IRIs of the templates available without an external library. */
    public static java.util.Set<String> builtinTemplateIris() {
        return BUILTINS.keySet();
    }

    /**
     * Expands every top-level instance of {@code program}. Additional template definitions (for example from a
     * separate library document) can be supplied in {@code libraries}. Redefining a core base template or defining
     * the same user template twice is a diagnostic.
     */
    public static Result expand(Program program, List<Program> libraries, List<TemplateDiagnostic> diagnostics) {
        OttrExpander ex = new OttrExpander(diagnostics);
        ex.templates.putAll(BUILTINS);
        Set<String> userDefined = new LinkedHashSet<>();
        List<Program> all = new ArrayList<>(libraries);
        all.add(program);
        for (Program p : all) {
            for (Template t : p.templates().values()) {
                if (NON_OVERRIDABLE_BUILTINS.contains(t.iri())) {
                    ex.error("redefined_builtin_template", "Template <" + t.iri()
                            + "> is built in and cannot be redefined.", t.pos(), t.iri());
                } else if (!userDefined.add(t.iri())) {
                    ex.error("duplicate_ottr_definition", "Template <" + t.iri() + "> is defined more than once.",
                            t.pos(), t.iri());
                } else {
                    ex.templates.put(t.iri(), t);
                }
            }
        }
        // Validate any bare signatures against the resolved template definitions.
        for (Program p : all) {
            for (Template sig : p.signatures().values()) {
                Template def = ex.templates.get(sig.iri());
                if (def == null) {
                    ex.error("unknown_ottr_template",
                            "Bare signature <" + sig.iri() + "> has no matching template definition.",
                            sig.pos(), sig.iri());
                } else if (def.params().size() != sig.params().size()) {
                    ex.error("signature_mismatch",
                            "Bare signature <" + sig.iri() + "> declares " + sig.params().size()
                                    + " parameter(s), but definition has " + def.params().size() + ".",
                            sig.pos(), sig.iri());
                } else {
                    for (int i = 0; i < sig.params().size(); i++) {
                        Param sp = sig.params().get(i);
                        Param dp = def.params().get(i);
                        if (sp.optional() != dp.optional() || sp.nonBlank() != dp.nonBlank()
                                || !java.util.Objects.equals(sp.type(), dp.type())) {
                            ex.error("signature_mismatch",
                                    "Bare signature <" + sig.iri() + "> parameter #" + (i + 1)
                                            + " does not match template definition.",
                                    sig.pos(), sig.iri());
                            break;
                        }
                    }
                }
            }
        }
        if (ex.failed) {
            return new Result(List.of(), false);
        }
        List<TemplateDiagnostic> typeDiagnostics = new ArrayList<>();
        if (!OttrTypeChecker.check(ex.templates, program.instances(), BUILTINS.keySet(), typeDiagnostics)) {
            typeDiagnostics.forEach(diagnostics::add);
            return new Result(List.of(), false);
        }
        BlankScope documentScope = ex.new BlankScope(false);
        for (Instance inst : program.instances()) {
            ex.expandInstance(inst, Map.of(), documentScope, 0);
            if (ex.failed && ex.out.size() >= MAX_TRIPLES) {
                break;
            }
        }
        return new Result(new ArrayList<>(ex.out), !ex.failed);
    }

    private final class BlankScope {
        private final Map<String, Node> labels = new HashMap<>();
        private final boolean inTemplate;

        BlankScope(boolean inTemplate) {
            this.inTemplate = inTemplate;
        }

        Node get(String label) {
            return labels.computeIfAbsent(label, l -> freshBlank());
        }
    }

    private Node freshBlank() {
        return NodeFactory.createBlankNode("b" + blankCounter++);
    }

    private void error(String code, String message, Pos pos, String raw) {
        failed = true;
        diagnostics.add(TemplateDiagnostic.error(code, message, pos == null ? 1 : pos.line(),
                pos == null ? 1 : pos.col(), null, null, raw));
    }

    private void expandInstance(Instance inst, Map<String, Value> env, BlankScope scope, int depth) {
        if (failed && out.size() >= MAX_TRIPLES) {
            return;
        }
        if (depth > MAX_DEPTH) {
            error("ottr_expansion_limit_exceeded", "Template expansion is nested deeper than " + MAX_DEPTH
                    + " levels (recursive template?).", inst.pos(), inst.templateIri());
            return;
        }
        if (++expansions > MAX_EXPANSIONS) {
            error("ottr_expansion_limit_exceeded", "OTTR expansion exceeds " + MAX_EXPANSIONS + " instances.",
                    inst.pos(), inst.templateIri());
            return;
        }
        Template template = templates.get(inst.templateIri());
        if (template == null) {
            String hint = inst.templateIri().equals(StOttrParser.OTTR_NS + "SubClassOf")
                    || inst.templateIri().equals(StOttrParser.OTTR_NS + "Type")
                            ? " ottr:SubClassOf and ottr:Type are not OTTR templates; use ax:SubClassOf"
                                    + " (http://tpl.ottr.xyz/owl/axiom/0.1/SubClassOf) and o-rdf:Type"
                                    + " (http://tpl.ottr.xyz/rdf/0.1/Type)."
                            : "";
            error("unknown_ottr_template", "No definition found for template <" + inst.templateIri()
                    + ">. Supply it in the same document or a template library." + hint, inst.pos(),
                    inst.templateIri());
            return;
        }
        if (template.params().size() != inst.args().size()) {
            error("invalid_ottr_arity", "Template <" + inst.templateIri() + "> takes " + template.params().size()
                    + " argument(s) but received " + inst.args().size() + ".", inst.pos(), inst.templateIri());
            return;
        }

        List<Value> values = new ArrayList<>(inst.args().size());
        List<Integer> expanderIdx = new ArrayList<>();
        for (int i = 0; i < inst.args().size(); i++) {
            Arg a = inst.args().get(i);
            Value v = eval(a.term(), env, scope, a.pos());
            if (v == null) {
                return;
            }
            if (a.expander()) {
                if (inst.modifier() == null) {
                    error("ottr_expander_without_mode", "'++' list expansion requires a cross, zipMin or zipMax mode.",
                            a.pos(), null);
                    return;
                }
                if (v instanceof NoneVal) {
                    v = new ListVal(List.of());
                } else if (!(v instanceof ListVal)) {
                    error("ottr_expander_not_list", "The '++' argument must be a list.", a.pos(), null);
                    return;
                }
                expanderIdx.add(i);
            }
            values.add(v);
        }
        if (inst.modifier() != null && expanderIdx.isEmpty()) {
            error("ottr_mode_without_expander", "Expansion mode '" + inst.modifier()
                    + "' needs at least one '++' argument.", inst.pos(), null);
            return;
        }

        if (expanderIdx.isEmpty()) {
            invoke(template, values, inst, depth);
            return;
        }
        List<List<Value>> lists = new ArrayList<>();
        for (int idx : expanderIdx) {
            lists.add(((ListVal) values.get(idx)).items());
        }
        List<List<Value>> combos = new ArrayList<>();
        switch (inst.modifier()) {
            case "cross" -> cross(lists, 0, new ArrayList<>(), combos);
            case "zipMin" -> {
                int n = lists.stream().mapToInt(List::size).min().orElse(0);
                for (int i = 0; i < n; i++) {
                    List<Value> row = new ArrayList<>();
                    for (List<Value> l : lists) {
                        row.add(l.get(i));
                    }
                    combos.add(row);
                }
            }
            default -> {
                int n = lists.stream().mapToInt(List::size).max().orElse(0);
                for (int i = 0; i < n; i++) {
                    List<Value> row = new ArrayList<>();
                    for (List<Value> l : lists) {
                        row.add(i < l.size() ? l.get(i) : new NoneVal());
                    }
                    combos.add(row);
                }
            }
        }
        for (List<Value> combo : combos) {
            List<Value> copy = new ArrayList<>(values);
            for (int k = 0; k < expanderIdx.size(); k++) {
                copy.set(expanderIdx.get(k), combo.get(k));
            }
            invoke(template, copy, inst, depth);
            if (failed && out.size() >= MAX_TRIPLES) {
                return;
            }
        }
    }

    private void cross(List<List<Value>> lists, int index, List<Value> current, List<List<Value>> out) {
        if (index == lists.size()) {
            out.add(new ArrayList<>(current));
            return;
        }
        for (Value v : lists.get(index)) {
            current.add(v);
            cross(lists, index + 1, current, out);
            current.remove(current.size() - 1);
            if (out.size() > MAX_EXPANSIONS) {
                return;
            }
        }
    }

    private void invoke(Template template, List<Value> args, Instance inst, int depth) {
        Map<String, Value> env = new HashMap<>();
        BlankScope scope = new BlankScope(true);
        for (int i = 0; i < template.params().size(); i++) {
            Param p = template.params().get(i);
            Value v = args.get(i);
            if (v instanceof NoneVal) {
                if (p.defaultValue() != null) {
                    v = eval(p.defaultValue(), Map.of(), scope, p.pos());
                    if (v == null) {
                        return;
                    }
                } else if (!p.optional()) {
                    // A non-optional parameter receiving none removes the whole instance.
                    return;
                }
            }
            if (p.nonBlank() && v instanceof NodeVal nv && nv.node().isBlank()) {
                error("ottr_nonblank_argument", "Parameter ?" + p.var() + " of <" + template.iri()
                        + "> is non-blank but received a blank node.", inst.pos(), null);
                return;
            }
            env.put(p.var(), v);
        }
        if (template.base()) {
            emitBase(template, env, inst);
            return;
        }
        for (Instance child : template.body()) {
            expandInstance(child, env, scope, depth + 1);
            if (failed && out.size() >= MAX_TRIPLES) {
                return;
            }
        }
    }

    private void emitBase(Template template, Map<String, Value> env, Instance inst) {
        boolean nullable = OTTR_NULLABLE_TRIPLE.equals(template.iri());
        if (!OTTR_TRIPLE.equals(template.iri()) && !nullable) {
            error("unsupported_base_template", "Base template <" + template.iri() + "> is not supported.",
                    inst.pos(), template.iri());
            return;
        }
        Value s = env.get("subject");
        Value p = env.get("predicate");
        Value o = env.get("object");
        Node sn = termNode(s, nullable);
        Node pn = termNode(p, nullable);
        Node on = termNode(o, nullable);
        if (sn == null || pn == null || on == null) {
            error("invalid_triple", "ottr:Triple arguments must be RDF terms.", inst.pos(), null);
            return;
        }
        if (sn.isLiteral()) {
            error("invalid_triple", "The subject of ottr:Triple must be an IRI or blank node.", inst.pos(), null);
            return;
        }
        if (!pn.isURI()) {
            error("invalid_triple", "The predicate of ottr:Triple must be an IRI.", inst.pos(), null);
            return;
        }
        if (out.size() >= MAX_TRIPLES) {
            error("ottr_expansion_limit_exceeded", "OTTR expansion exceeds " + MAX_TRIPLES + " triples.",
                    inst.pos(), null);
            return;
        }
        out.add(Triple.create(sn, pn, on));
    }

    /** RDF term for a value; list values are materialised as RDF collections. */
    private Node termNode(Value v, boolean nullable) {
        if (v instanceof NodeVal nv) {
            return nv.node();
        }
        if (v instanceof NoneVal && nullable) {
            return NodeFactory.createURI(StOttrParser.OTTR_NS + "none");
        }
        if (v instanceof ListVal lv) {
            if (lv.items().isEmpty()) {
                return NodeFactory.createURI(RDF + "nil");
            }
            Node head = null;
            Node previous = null;
            for (Value item : lv.items()) {
                Node cell = freshBlank();
                Node itemNode = termNode(item, nullable);
                if (itemNode == null) {
                    return null;
                }
                out.add(Triple.create(cell, NodeFactory.createURI(RDF + "first"), itemNode));
                if (previous != null) {
                    out.add(Triple.create(previous, NodeFactory.createURI(RDF + "rest"), cell));
                } else {
                    head = cell;
                }
                previous = cell;
            }
            out.add(Triple.create(previous, NodeFactory.createURI(RDF + "rest"), NodeFactory.createURI(RDF + "nil")));
            return head;
        }
        return null;
    }

    private Value eval(Term t, Map<String, Value> env, BlankScope scope, Pos pos) {
        if (t instanceof Const c) {
            return new NodeVal(c.node());
        }
        if (t instanceof Var v) {
            Value bound = env.get(v.name());
            if (bound == null && scope.inTemplate) {
                // A variable that is not a parameter of the enclosing template is an existential: a fresh blank
                // node per expansion, shared by every occurrence in that expansion.
                return new NodeVal(scope.get("?" + v.name()));
            }
            if (bound == null) {
                error("unbound_ottr_variable", "Variable ?" + v.name() + " is not bound by the template's parameters.",
                        pos, "?" + v.name());
            }
            return bound;
        }
        if (t instanceof BlankLabel b) {
            return new NodeVal(scope.get(b.label()));
        }
        if (t instanceof AnonBlank) {
            return new NodeVal(freshBlank());
        }
        if (t instanceof None) {
            return new NoneVal();
        }
        if (t instanceof ListTerm l) {
            List<Value> items = new ArrayList<>();
            for (Arg a : l.items()) {
                if (a.expander()) {
                    error("ottr_expander_in_list", "'++' is only allowed on instance arguments.", a.pos(), null);
                    return null;
                }
                Value v = eval(a.term(), env, scope, a.pos());
                if (v == null) {
                    return null;
                }
                items.add(v);
            }
            return new ListVal(items);
        }
        return null;
    }
}
