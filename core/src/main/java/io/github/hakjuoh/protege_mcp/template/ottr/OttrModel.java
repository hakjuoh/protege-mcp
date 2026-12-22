package io.github.hakjuoh.protege_mcp.template.ottr;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.jena.graph.Node;

/** Parsed stOTTR program: prefixes, template definitions, bare signatures, and top-level instances. */
public final class OttrModel {

    private OttrModel() {
    }

    /** A source position (1-based). */
    public record Pos(int line, int col) {
    }

    /** A term as written in a template body or an instance, before variable substitution. */
    public sealed interface Term permits Const, BlankLabel, AnonBlank, Var, None, ListTerm {
    }

    /** An IRI or literal. */
    public record Const(Node node) implements Term {
    }

    /** A labelled blank node ({@code _:b}); scoped to its template expansion or document. */
    public record BlankLabel(String label) implements Term {
    }

    /** An anonymous blank node ({@code []}); fresh on every evaluation. */
    public record AnonBlank() implements Term {
    }

    public record Var(String name) implements Term {
    }

    /** The OTTR {@code none} value. */
    public record None() implements Term {
    }

    public record ListTerm(List<Arg> items) implements Term {
    }

    /** An argument; {@code expander} marks {@code ++term} list expansion. */
    public record Arg(Term term, boolean expander, Pos pos) {
    }

    /** A declared parameter type: a class/datatype IRI optionally wrapped in List / NEList / LUB. */
    public record Type(String kind, String iri, Type inner) {
        public static Type basic(String iri) {
            return new Type("basic", iri, null);
        }

        public static Type wrapped(String kind, Type inner) {
            return new Type(kind, null, inner);
        }
    }

    public record Param(String var, Type type, boolean nonBlank, boolean optional, Term defaultValue, Pos pos) {
    }

    /** A template call: optional expansion modifier, resolved template IRI and arguments. */
    public record Instance(String modifier, String templateIri, List<Arg> args, Pos pos) {
    }

    public record Template(String iri, List<Param> params, List<Instance> body, boolean base,
            List<Instance> annotations, Pos pos) {
        public Template(String iri, List<Param> params, List<Instance> body, boolean base, Pos pos) {
            this(iri, params, body, base, List.of(), pos);
        }

        public Template {
            params = params == null ? List.of() : List.copyOf(params);
            body = body == null ? List.of() : List.copyOf(body);
            annotations = annotations == null ? List.of() : List.copyOf(annotations);
        }
    }

    /** A parsed document. */
    public record Program(
            Map<String, String> prefixes,
            Map<String, Template> templates,
            Map<String, Template> signatures,
            List<Instance> instances) {

        public Program(Map<String, String> prefixes, Map<String, Template> templates, List<Instance> instances) {
            this(prefixes, templates, Map.of(), instances);
        }

        public Program {
            prefixes = new LinkedHashMap<>(prefixes == null ? Map.of() : prefixes);
            templates = new LinkedHashMap<>(templates == null ? Map.of() : templates);
            signatures = new LinkedHashMap<>(signatures == null ? Map.of() : signatures);
            instances = instances == null ? List.of() : List.copyOf(instances);
        }
    }
}
