package io.github.hakjuoh.protege_mcp.template.ottr;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.jena.datatypes.RDFDatatype;
import org.apache.jena.datatypes.TypeMapper;
import org.apache.jena.datatypes.xsd.XSDDatatype;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;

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
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Type;
import io.github.hakjuoh.protege_mcp.template.ottr.OttrModel.Var;
import io.github.hakjuoh.protege_mcp.template.ottr.StOttrLexer.Kind;
import io.github.hakjuoh.protege_mcp.template.ottr.StOttrLexer.LexException;
import io.github.hakjuoh.protege_mcp.template.ottr.StOttrLexer.Token;

/**
 * Parser for the stOTTR textual syntax (template definitions, base-template signatures and instances).
 * Template names and datatypes are resolved to absolute IRIs while parsing, so later stages never compare
 * prefix spellings.
 */
public final class StOttrParser {

    public static final String XSD = "http://www.w3.org/2001/XMLSchema#";
    public static final String OTTR_NS = "http://ns.ottr.xyz/0.4/";

    static final int MAX_TOKENS = 2_000_000;
    static final int MAX_DEFINITIONS = 1_000;
    static final int MAX_PARAMS = 100;
    static final int MAX_BODY_INSTANCES = 1_000;
    static final int MAX_INSTANCES = 100_000;

    private static final Set<String> MODIFIERS = Set.of("cross", "zipMin", "zipMax");

    private final List<Token> tokens;
    private final List<TemplateDiagnostic> diagnostics;
    private final Map<String, String> prefixes = new LinkedHashMap<>();
    private final Map<String, Template> templates = new LinkedHashMap<>();
    private final Map<String, Template> signatures = new LinkedHashMap<>();
    private final List<Instance> instances = new ArrayList<>();
    private String baseIri;
    private int pos;

    private StOttrParser(List<Token> tokens, Map<String, String> initialPrefixes,
            List<TemplateDiagnostic> diagnostics) {
        this.tokens = tokens;
        this.diagnostics = diagnostics;
        this.prefixes.putAll(initialPrefixes);
    }

    /** Parses {@code text}; syntax problems are appended to {@code diagnostics}. */
    public static Program parse(String text, Map<String, String> initialPrefixes,
            List<TemplateDiagnostic> diagnostics) {
        List<Token> tokens;
        try {
            tokens = new StOttrLexer(text).tokenize(MAX_TOKENS);
        } catch (LexException e) {
            diagnostics.add(TemplateDiagnostic.error("malformed_stottr_syntax", e.getMessage(), e.line, e.col));
            return new Program(initialPrefixes, Map.of(), List.of());
        }
        StOttrParser parser = new StOttrParser(tokens, initialPrefixes, diagnostics);
        parser.parseDocument();
        return new Program(parser.prefixes, parser.templates, parser.signatures, parser.instances);
    }

    /** Parses one stOTTR term (a tabular cell); returns null after reporting a diagnostic at {@code line}. */
    public static Term parseTermText(String text, Map<String, String> prefixes, List<TemplateDiagnostic> diagnostics,
            int line, int column) {
        try {
            StOttrParser p = new StOttrParser(new StOttrLexer(text).tokenize(10_000), prefixes, diagnostics);
            Term t = p.parseTerm();
            if (p.peek().kind() != Kind.EOF) {
                throw new SyntaxError("malformed_stottr_syntax", "Unexpected '" + describe(p.peek())
                        + "' after the term.", p.peek());
            }
            return t;
        } catch (SyntaxError e) {
            diagnostics.add(TemplateDiagnostic.error(e.code, e.getMessage(), line, column, null, null, text));
        } catch (LexException e) {
            diagnostics.add(TemplateDiagnostic.error("malformed_stottr_syntax", e.getMessage(), line, column,
                    null, null, text));
        }
        return null;
    }

    /** Resolves a template name (IRI or prefixed name); returns null after reporting a diagnostic. */
    public static String resolveTemplateText(String text, Map<String, String> prefixes,
            List<TemplateDiagnostic> diagnostics, int line, int column) {
        try {
            List<Token> tokens = new StOttrLexer(text).tokenize(100);
            StOttrParser p = new StOttrParser(tokens, prefixes, diagnostics);
            Token t = p.take();
            if ((t.kind() != Kind.NAME && t.kind() != Kind.IRI) || p.peek().kind() != Kind.EOF) {
                throw new SyntaxError("unresolved_ottr_template", "'" + text + "' is not a template IRI or prefixed name.", t);
            }
            return p.resolveName(t);
        } catch (SyntaxError e) {
            diagnostics.add(TemplateDiagnostic.error(e.code, e.getMessage(), line, column, null, null, text));
        } catch (LexException e) {
            diagnostics.add(TemplateDiagnostic.error("unresolved_ottr_template", e.getMessage(), line, column,
                    null, null, text));
        }
        return null;
    }

    private static final class SyntaxError extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final Token at;
        final String code;

        SyntaxError(String code, String message, Token at) {
            super(message);
            this.code = code;
            this.at = at;
        }
    }

    private Token peek() {
        return tokens.get(pos);
    }

    private Token peek(int offset) {
        return tokens.get(Math.min(pos + offset, tokens.size() - 1));
    }

    private Token take() {
        Token t = tokens.get(pos);
        if (t.kind() != Kind.EOF) {
            pos++;
        }
        return t;
    }

    private Token expect(String punct) {
        Token t = peek();
        if (!t.is(punct)) {
            throw new SyntaxError("malformed_stottr_syntax", "Expected '" + punct + "' but found '" + describe(t) + "'.", t);
        }
        return take();
    }

    private static String describe(Token t) {
        return t.kind() == Kind.EOF ? "end of input" : t.text();
    }

    private void parseDocument() {
        while (peek().kind() != Kind.EOF) {
            int start = pos;
            try {
                parseStatement();
            } catch (SyntaxError e) {
                diagnostics.add(TemplateDiagnostic.error(e.code, e.getMessage(), e.at.line(), e.at.col()));
                recover(start);
            }
        }
    }

    /** Skips to just after the next statement terminator ('.') at nesting depth zero. */
    private void recover(int start) {
        if (pos == start) {
            take();
        }
        int depth = 0;
        while (peek().kind() != Kind.EOF) {
            Token t = take();
            if (t.is("(") || t.is("[") || t.is("{")) {
                depth++;
            } else if (t.is(")") || t.is("]") || t.is("}")) {
                depth = Math.max(0, depth - 1);
            } else if (t.is(".") && depth == 0) {
                return;
            }
        }
    }

    private void parseStatement() {
        Token t = peek();
        if (t.kind() == Kind.LANGTAG && (t.text().equals("prefix") || t.text().equals("base"))) {
            parseDirective();
            return;
        }
        if (t.kind() == Kind.NAME && MODIFIERS.contains(t.text()) && peek(1).is("|")) {
            if (instances.size() >= MAX_INSTANCES) {
                throw new SyntaxError("ottr_expansion_limit_exceeded",
                        "stOTTR instances exceed the maximum of " + MAX_INSTANCES + ".", t);
            }
            instances.add(parseInstance());
            expect(".");
            return;
        }
        if (t.kind() != Kind.NAME && t.kind() != Kind.IRI) {
            throw new SyntaxError("malformed_stottr_statement", "Unexpected '" + describe(t) + "' at the start of a statement.", t);
        }
        Token afterName = peek(1);
        if (afterName.is("[")) {
            parseSignatureOrTemplate();
        } else if (afterName.is("(")) {
            if (instances.size() >= MAX_INSTANCES) {
                throw new SyntaxError("ottr_expansion_limit_exceeded",
                        "stOTTR instances exceed the maximum of " + MAX_INSTANCES + ".", t);
            }
            instances.add(parseInstance());
            if (!peek().is(".")) {
                throw new SyntaxError("invalid_stottr_statement", "stOTTR instance calls must end with '.'.", peek());
            }
            take();
        } else {
            throw new SyntaxError("malformed_stottr_statement",
                    "Expected '(' (instance) or '[' (template signature) after '" + t.text() + "'.", afterName);
        }
    }

    private void parseDirective() {
        Token kw = take();
        if (kw.text().equals("prefix")) {
            Token name = take();
            if (name.kind() != Kind.NAME || !name.text().endsWith(":") || name.text().indexOf(':') != name.text().length() - 1) {
                throw new SyntaxError("malformed_prefix", "Expected a prefix name ending in ':'.", name);
            }
            Token iri = take();
            if (iri.kind() != Kind.IRI) {
                throw new SyntaxError("malformed_prefix", "Expected an IRI reference in @prefix.", iri);
            }
            expect(".");
            prefixes.put(name.text().substring(0, name.text().length() - 1), iri.text());
        } else {
            Token iri = take();
            if (iri.kind() != Kind.IRI) {
                throw new SyntaxError("malformed_prefix", "Expected an IRI reference in @base.", iri);
            }
            expect(".");
            baseIri = resolveIriText(iri.text(), iri);
            prefixes.put("", baseIri);
        }
    }

    private String resolveIriText(String raw, Token at) {
        if (raw.contains("://") || raw.startsWith("urn:") || raw.startsWith("mailto:") || raw.startsWith("doi:")) {
            return raw;
        }
        throw new SyntaxError("malformed_iri",
                "Expected an absolute RDF IRI in '<" + raw + ">' (use empty-prefix ':name' with @base).", at);
    }

    private String resolveName(Token t) {
        if (t.kind() == Kind.IRI) {
            return resolveIriText(t.text(), t);
        }
        int colon = t.text().indexOf(':');
        if (colon < 0) {
            throw new SyntaxError("unresolved_ottr_template", "'" + t.text() + "' is not an IRI or prefixed name.", t);
        }
        String prefix = t.text().substring(0, colon);
        String base = prefixes.get(prefix);
        if (base == null) {
            throw new SyntaxError("unresolved_prefix", "Unrecognized prefix '" + prefix + "' in '" + t.text() + "'.", t);
        }
        return base + t.text().substring(colon + 1);
    }

    private void parseSignatureOrTemplate() {
        Token nameTok = take();
        String iri = resolveName(nameTok);
        Pos pos0 = new Pos(nameTok.line(), nameTok.col());
        expect("[");
        List<Param> params = new ArrayList<>();
        if (!peek().is("]")) {
            while (true) {
                if (params.size() >= MAX_PARAMS) {
                    throw new SyntaxError("ottr_expansion_limit_exceeded",
                            "Template '" + nameTok.text() + "' exceeds " + MAX_PARAMS + " parameters.", peek());
                }
                params.add(parseParam());
                if (peek().is(",")) {
                    take();
                    continue;
                }
                break;
            }
        }
        expect("]");
        Set<String> seen = new java.util.HashSet<>();
        for (Param p : params) {
            if (!seen.add(p.var())) {
                throw new SyntaxError("duplicate_ottr_parameter",
                        "Template '" + nameTok.text() + "' declares duplicate parameter ?" + p.var() + ".", nameTok);
            }
        }
        List<Instance> annotations = new ArrayList<>();
        while (peek().is("@@")) {
            take();
            annotations.add(parseInstance());
            if (peek().is(",")) {
                take();
            }
        }
        if (!peek().is("::")) {
            // A bare signature declares the template without a body (it must match a definition elsewhere).
            expect(".");
            signatures.put(iri, new Template(iri, params, List.of(), false, annotations, pos0));
            return;
        }
        take();
        boolean base = false;
        List<Instance> body = new ArrayList<>();
        if (peek().isWord("BASE")) {
            take();
            base = true;
        } else {
            expect("{");
            if (!peek().is("}")) {
                while (true) {
                    if (body.size() >= MAX_BODY_INSTANCES) {
                        throw new SyntaxError("ottr_expansion_limit_exceeded",
                                "Template '" + nameTok.text() + "' body exceeds " + MAX_BODY_INSTANCES + " instances.",
                                peek());
                    }
                    body.add(parseInstance());
                    if (peek().is(",")) {
                        take();
                        continue;
                    }
                    break;
                }
            }
            expect("}");
        }
        expect(".");
        if (templates.size() >= MAX_DEFINITIONS) {
            throw new SyntaxError("ottr_expansion_limit_exceeded",
                    "stOTTR template definitions exceed the maximum of " + MAX_DEFINITIONS + ".", nameTok);
        }
        if (templates.containsKey(iri)) {
            throw new SyntaxError("duplicate_ottr_definition",
                    "OTTR template definition '" + nameTok.text() + "' is declared more than once.", nameTok);
        }
        templates.put(iri, new Template(iri, params, body, base, annotations, pos0));
    }

    private Param parseParam() {
        Token start = peek();
        boolean nonBlank = false;
        boolean optional = false;
        while (peek().is("!") || peek().is("?")) {
            if (take().is("!")) {
                nonBlank = true;
            } else {
                optional = true;
            }
        }
        Type type = null;
        if (peek().kind() != Kind.VAR) {
            type = parseType();
        }
        Token v = take();
        if (v.kind() != Kind.VAR) {
            throw new SyntaxError("malformed_ottr_definition", "Expected a parameter variable (?name) but found '"
                    + describe(v) + "'.", v);
        }
        Term dflt = null;
        if (peek().is("=")) {
            take();
            dflt = parseTerm();
        }
        return new Param(v.text(), type, nonBlank, optional, dflt, new Pos(start.line(), start.col()));
    }

    private Type parseType() {
        Token t = take();
        if (t.kind() == Kind.NAME && (t.text().equals("List") || t.text().equals("NEList") || t.text().equals("LUB"))
                && peek().is("<")) {
            take();
            Type inner = parseType();
            expect(">");
            return Type.wrapped(t.text(), inner);
        }
        if (t.kind() == Kind.IRI || t.kind() == Kind.NAME) {
            return Type.basic(resolveName(t));
        }
        throw new SyntaxError("malformed_ottr_definition", "Expected a parameter type but found '" + describe(t) + "'.", t);
    }

    private Instance parseInstance() {
        Token first = peek();
        String modifier = null;
        if (first.kind() == Kind.NAME && MODIFIERS.contains(first.text()) && peek(1).is("|")) {
            modifier = take().text();
            take();
        }
        Token nameTok = take();
        if (nameTok.kind() != Kind.NAME && nameTok.kind() != Kind.IRI) {
            throw new SyntaxError("malformed_stottr_statement", "Expected a template name but found '"
                    + describe(nameTok) + "'.", nameTok);
        }
        String iri = resolveName(nameTok);
        expect("(");
        List<Arg> args = new ArrayList<>();
        if (!peek().is(")")) {
            while (true) {
                args.add(parseArg());
                if (peek().is(",")) {
                    take();
                    continue;
                }
                break;
            }
        }
        expect(")");
        return new Instance(modifier, iri, args, new Pos(first.line(), first.col()));
    }

    private Arg parseArg() {
        Token start = peek();
        boolean expander = false;
        if (peek().is("++")) {
            take();
            expander = true;
        }
        return new Arg(parseTerm(), expander, new Pos(start.line(), start.col()));
    }

    private Term parseTerm() {
        Token t = take();
        switch (t.kind()) {
            case VAR:
                return new Var(t.text());
            case BNODE:
                return new BlankLabel(t.text());
            case IRI: {
                String resolvedIri = resolveIriText(t.text(), t);
                if ((OTTR_NS + "none").equals(resolvedIri)) {
                    return new None();
                }
                return new Const(NodeFactory.createURI(resolvedIri));
            }
            case INT:
                return literal(t, t.text(), XSD + "integer");
            case DEC:
                return literal(t, t.text(), XSD + "decimal");
            case DBL:
                return literal(t, t.text(), XSD + "double");
            case STRING:
                return stringLiteral(t);
            case NAME:
                if (t.text().equals("none")) {
                    return new None();
                }
                if (t.text().equals("true") || t.text().equals("false")) {
                    return literal(t, t.text(), XSD + "boolean");
                }
                String resolved = resolveName(t);
                if ((OTTR_NS + "none").equals(resolved)) {
                    return new None();
                }
                return new Const(NodeFactory.createURI(resolved));
            case PUNCT:
                if (t.is("[")) {
                    expect("]");
                    return new AnonBlank();
                }
                if (t.is("(")) {
                    List<Arg> items = new ArrayList<>();
                    if (!peek().is(")")) {
                        while (true) {
                            items.add(parseArg());
                            if (peek().is(",")) {
                                take();
                                continue;
                            }
                            break;
                        }
                    }
                    expect(")");
                    return new ListTerm(items);
                }
                throw new SyntaxError("malformed_stottr_syntax", "Unexpected '" + t.text() + "' where a term was expected.", t);
            default:
                throw new SyntaxError("malformed_stottr_syntax", "Unexpected " + describe(t) + " where a term was expected.", t);
        }
    }

    private Term stringLiteral(Token t) {
        if (peek().kind() == Kind.LANGTAG) {
            Token tag = take();
            String canonical = Locale.forLanguageTag(tag.text()).toLanguageTag();
            if (canonical.equals("und")) {
                throw new SyntaxError("invalid_language_tag", "Invalid language tag '" + tag.text() + "'.", tag);
            }
            return new Const(NodeFactory.createLiteral(t.text(), canonical));
        }
        if (peek().is("^^")) {
            take();
            Token dt = take();
            if (dt.kind() != Kind.NAME && dt.kind() != Kind.IRI) {
                throw new SyntaxError("malformed_stottr_syntax", "Expected a datatype after '^^'.", dt);
            }
            return literal(t, t.text(), resolveName(dt));
        }
        return new Const(NodeFactory.createLiteral(t.text()));
    }

    private Term literal(Token at, String lexical, String datatypeIri) {
        RDFDatatype dt = TypeMapper.getInstance().getSafeTypeByName(datatypeIri);
        if (datatypeIri.startsWith(XSD) && dt instanceof XSDDatatype && !dt.isValid(lexical)) {
            throw new SyntaxError("invalid_literal_lexical", "The value '" + lexical
                    + "' is not in the lexical space of its datatype <" + datatypeIri + ">.", at);
        }
        Node node = NodeFactory.createLiteral(lexical, dt);
        return new Const(node);
    }
}
