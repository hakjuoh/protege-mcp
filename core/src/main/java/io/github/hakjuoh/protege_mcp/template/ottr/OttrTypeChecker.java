package io.github.hakjuoh.protege_mcp.template.ottr;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.jena.graph.Node;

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
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Template;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Term;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Type;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Var;

/**
 * Static type checking of OTTR templates and instances. Basic types form the OTTR standard type hierarchy
 * (resources, IRIs, the OWL entity types, literals and the XSD datatypes); IRI constants are typed
 * {@code LUB<ottr:IRI>}, blank nodes {@code LUB<rdfs:Resource>} and {@code none} the bottom type, so a constant
 * fits any parameter type it could belong to. A variable carries its parameter's declared type (untyped
 * parameters are {@code rdfs:Resource}).
 */
final class OttrTypeChecker {

    static final String RDFS = "http://www.w3.org/2000/01/rdf-schema#";
    static final String OWL = "http://www.w3.org/2002/07/owl#";
    static final String RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";
    static final String XSD = StOttrParser.XSD;
    static final String OTTR = StOttrParser.OTTR_NS;

    static final String RESOURCE = RDFS + "Resource";
    static final String LITERAL = RDFS + "Literal";
    static final String IRI = OTTR + "IRI";
    static final String BOT = OTTR + "Bot";

    private static final Map<String, Set<String>> SUPERS = buildHierarchy();

    private OttrTypeChecker() {
    }

    private static Map<String, Set<String>> buildHierarchy() {
        String[][] edges = {
            {IRI, RESOURCE}, {LITERAL, RESOURCE},
            {OWL + "Class", IRI}, {OWL + "ObjectProperty", IRI}, {OWL + "DatatypeProperty", IRI},
            {OWL + "AnnotationProperty", IRI}, {OWL + "NamedIndividual", IRI}, {RDFS + "Datatype", IRI},
            {OTTR + "string", LITERAL}, {XSD + "string", OTTR + "string"}, {RDF + "langString", OTTR + "string"},
            {XSD + "normalizedString", XSD + "string"}, {XSD + "token", XSD + "normalizedString"},
            {XSD + "language", XSD + "token"}, {XSD + "Name", XSD + "token"}, {XSD + "NCName", XSD + "Name"},
            {XSD + "NMTOKEN", XSD + "Name"},
            {OWL + "real", LITERAL}, {OWL + "rational", OWL + "real"}, {XSD + "decimal", OWL + "rational"},
            {XSD + "integer", XSD + "decimal"}, {XSD + "long", XSD + "integer"}, {XSD + "int", XSD + "long"},
            {XSD + "short", XSD + "int"}, {XSD + "byte", XSD + "short"},
            {XSD + "nonNegativeInteger", XSD + "integer"}, {XSD + "nonPositiveInteger", XSD + "integer"},
            {XSD + "negativeInteger", XSD + "nonPositiveInteger"}, {XSD + "positiveInteger", XSD + "nonNegativeInteger"},
            {XSD + "unsignedLong", XSD + "positiveInteger"}, {XSD + "unsignedInt", XSD + "unsignedLong"},
            {XSD + "unsignedShort", XSD + "unsignedInt"}, {XSD + "unsignedByte", XSD + "unsignedShort"},
            {XSD + "dateTime", LITERAL}, {XSD + "dateTimeStamp", XSD + "dateTime"},
            {XSD + "duration", LITERAL}, {XSD + "dayTimeDuration", XSD + "duration"},
            {XSD + "yearMonthDuration", XSD + "duration"},
            {XSD + "boolean", LITERAL}, {XSD + "date", LITERAL}, {XSD + "time", LITERAL}, {XSD + "double", LITERAL},
            {XSD + "float", LITERAL}, {XSD + "gDay", LITERAL}, {XSD + "gMonth", LITERAL}, {XSD + "gMonthDay", LITERAL},
            {XSD + "gYear", LITERAL}, {XSD + "gYearMonth", LITERAL}, {XSD + "anyURI", LITERAL},
            {XSD + "base64Binary", LITERAL}, {XSD + "hexBinary", LITERAL},
            {RDF + "HTML", LITERAL}, {RDF + "XMLLiteral", LITERAL},
        };
        Map<String, Set<String>> direct = new HashMap<>();
        direct.computeIfAbsent(RESOURCE, k -> new HashSet<>());
        for (String[] e : edges) {
            direct.computeIfAbsent(e[0], k -> new HashSet<>()).add(e[1]);
            direct.computeIfAbsent(e[1], k -> new HashSet<>());
        }
        Map<String, Set<String>> closure = new HashMap<>();
        for (String t : direct.keySet()) {
            Set<String> all = new HashSet<>();
            collect(t, direct, all);
            closure.put(t, all);
        }
        return closure;
    }

    private static void collect(String t, Map<String, Set<String>> direct, Set<String> into) {
        for (String s : direct.getOrDefault(t, Set.of())) {
            if (into.add(s)) {
                collect(s, direct, into);
            }
        }
    }

    static boolean known(String iri) {
        return SUPERS.containsKey(iri) || BOT.equals(iri);
    }

    static boolean isSub(String sub, String sup) {
        return BOT.equals(sub) || sub.equals(sup) || SUPERS.getOrDefault(sub, Set.of()).contains(sup);
    }

    /** Whether a value of type {@code arg} may be passed to a parameter of type {@code param}. */
    static boolean compatible(Type arg, Type param) {
        if (arg.kind().equals("basic") && BOT.equals(arg.iri())) {
            return true; // none fits every type
        }
        if (param.kind().equals("basic") && param.iri().equals(RESOURCE)) {
            return true;
        }
        switch (arg.kind()) {
            case "basic":
                return param.kind().equals("basic") && isSub(arg.iri(), param.iri());
            case "LUB": {
                String inner = arg.inner().iri();
                if (param.kind().equals("LUB")) {
                    String q = param.inner().iri();
                    return inner.equals(q) || isSub(q, inner);
                }
                return param.kind().equals("basic") && (isSub(inner, param.iri()) || isSub(param.iri(), inner));
            }
            case "List":
                return param.kind().equals("List") && compatible(arg.inner(), param.inner());
            case "NEList":
                return (param.kind().equals("List") || param.kind().equals("NEList"))
                        && compatible(arg.inner(), param.inner());
            default:
                return false;
        }
    }

    static String show(Type t) {
        return t.kind().equals("basic") ? "<" + t.iri() + ">" : t.kind() + "<" + show(t.inner()) + ">";
    }

    private static Type paramType(Param p) {
        return p.type() == null ? Type.basic(RESOURCE) : p.type();
    }

    /** The type of an argument term, or null when it cannot be determined (an error was reported). */
    private static Type argType(Term t, Map<String, Param> params) {
        if (t instanceof Const c) {
            Node n = c.node();
            if (n.isURI()) {
                return Type.wrapped("LUB", Type.basic(IRI));
            }
            String dt = n.getLiteralLanguage() != null && !n.getLiteralLanguage().isEmpty()
                    ? RDF + "langString" : n.getLiteralDatatypeURI();
            return Type.basic(known(dt) ? dt : LITERAL);
        }
        if (t instanceof BlankLabel || t instanceof AnonBlank) {
            return Type.wrapped("LUB", Type.basic(RESOURCE));
        }
        if (t instanceof None) {
            return Type.basic(BOT);
        }
        if (t instanceof Var v) {
            Param p = params.get(v.name());
            return p == null ? null : paramType(p);
        }
        return null;
    }

    /** Checks a (possibly list-valued) argument against the parameter type; returns a message or null. */
    private static String checkArg(Arg arg, Type paramType, Map<String, Param> params) {
        Term term = arg.term();
        if (term instanceof ListTerm lt) {
            if (arg.expander()) {
                return checkListItems(lt, paramType, params);
            }
            if (paramType.kind().equals("basic") && paramType.iri().equals(RESOURCE)) {
                return null;
            }
            if (paramType.kind().equals("basic") || paramType.kind().equals("LUB")) {
                return "a list is not compatible with parameter type " + show(paramType) + ".";
            }
            if (lt.items().isEmpty() && paramType.kind().equals("NEList")) {
                return "an empty list is not compatible with " + show(paramType) + ".";
            }
            return checkListItems(lt, paramType, params);
        }
        Type at = argType(term, params);
        if (at == null) {
            return null; // unbound variables are reported by the expander
        }
        Type effective = at;
        if (arg.expander()) {
            if (!(at.kind().equals("List") || at.kind().equals("NEList"))) {
                return "'++' needs a list-typed argument but found " + show(at) + ".";
            }
            effective = at.inner();
        }
        return compatible(effective, paramType) ? null
                : "argument of type " + show(effective) + " is not compatible with parameter type "
                        + show(paramType) + ".";
    }

    private static String checkListItems(ListTerm lt, Type paramType, Map<String, Param> params) {
        Type inner = paramType.inner();
        if (inner == null) {
            return null;
        }
        for (Arg item : lt.items()) {
            String m = checkArg(new Arg(item.term(), false, item.pos()), inner, params);
            if (m != null) {
                return "list element: " + m;
            }
        }
        return null;
    }

    private static void checkInstance(Instance inst, Map<String, Template> templates, Map<String, Param> scope,
            List<TemplateDiagnostic> out) {
        Template callee = templates.get(inst.templateIri());
        if (callee == null || callee.params().size() != inst.args().size()) {
            return; // reported by the expander
        }
        for (int i = 0; i < inst.args().size(); i++) {
            Arg a = inst.args().get(i);
            Param p = callee.params().get(i);
            String msg = checkArg(a, paramType(p), scope);
            if (msg != null) {
                out.add(TemplateDiagnostic.error("ottr_type_mismatch", "Argument " + (i + 1) + " of <"
                        + inst.templateIri() + ">: " + msg, a.pos().line(), a.pos().col(), null, null, null));
            }
            if (p.nonBlank()) {
                Term t = a.term();
                if (t instanceof BlankLabel || t instanceof AnonBlank) {
                    out.add(TemplateDiagnostic.error("ottr_nonblank_mismatch", "Argument " + (i + 1) + " of <"
                            + inst.templateIri() + "> is non-blank but a blank node was given.",
                            a.pos().line(), a.pos().col(), null, null, null));
                } else if (t instanceof Var v && scope.containsKey(v.name()) && !scope.get(v.name()).nonBlank()) {
                    out.add(TemplateDiagnostic.error("ottr_nonblank_mismatch", "Parameter ?" + v.name()
                            + " is used as a non-blank argument (position " + (i + 1) + " of <" + inst.templateIri()
                            + ">) but is not declared non-blank; write '! ?" + v.name() + "'.",
                            a.pos().line(), a.pos().col(), null, null, null));
                }
            }
        }
    }

    /** Checks parameter types, template bodies and top-level instances. Returns true when no error was found. */
    static boolean check(Map<String, Template> templates, List<Instance> topLevel, Set<String> builtins,
            List<TemplateDiagnostic> out) {
        int before = out.size();
        for (Template t : templates.values()) {
            if (builtins.contains(t.iri())) {
                continue;
            }
            Map<String, Param> scope = new HashMap<>();
            for (Param p : t.params()) {
                scope.put(p.var(), p);
                if (p.type() != null) {
                    checkDeclaredType(p.type(), p.pos(), out);
                }
            }
            for (Instance inst : t.body()) {
                checkInstance(inst, templates, scope, out);
            }
        }
        for (Instance inst : topLevel) {
            checkInstance(inst, templates, Map.of(), out);
        }
        return out.size() == before;
    }

    private static void checkDeclaredType(Type type, Pos pos, List<TemplateDiagnostic> out) {
        Type t = type;
        while (t != null && !t.kind().equals("basic")) {
            t = t.inner();
        }
        if (t != null && !known(t.iri())) {
            out.add(TemplateDiagnostic.error("unknown_ottr_type", "Unrecognized OTTR type <" + t.iri()
                    + ">. Use rdfs:Resource, ottr:IRI, an OWL entity type, rdfs:Literal or an XSD datatype.",
                    pos.line(), pos.col(), null, null, null));
        }
    }
}
