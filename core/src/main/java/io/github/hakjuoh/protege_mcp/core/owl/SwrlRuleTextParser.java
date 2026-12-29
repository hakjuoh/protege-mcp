package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure-Java recursive-descent parser for SWRL rule text syntax ({@code body -> head} or
 * {@code body → head}), supporting {@code ^}, {@code ,}, {@code ∧}, and SQWRL collection
 * {@code °} (U+00B0) atom conjunctions, variables ({@code ?x}, {@code ?prefix:x}, {@code ?<IRI>}),
 * quoted/typed/language/numeric/boolean literals, single-quoted display names, angle-bracket IRIs,
 * Manchester class expressions in parentheses, and data-range facet expressions.
 */
public final class SwrlRuleTextParser {

    /** Canonical SWRLAPI SQWRL collection phase separator (RING ABOVE, U+02DA). */
    public static final char SQWRL_RING_CHAR = '\u02DA';
    /** Common user-typed substitute for the SQWRL ring operator (DEGREE SIGN, U+00B0). */
    public static final char SQWRL_DEGREE_CHAR = '\u00B0';

    /** True when {@code text} contains either the canonical {@code ˚} (U+02DA) or {@code °} (U+00B0) outside quotes. */
    public static boolean containsSqwrlRing(String text) {
        if (text == null || (text.indexOf(SQWRL_RING_CHAR) < 0 && text.indexOf(SQWRL_DEGREE_CHAR) < 0)) {
            return false;
        }
        ScanState scan = new ScanState();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!scan.inStringOrQuote() && (c == SQWRL_RING_CHAR || c == SQWRL_DEGREE_CHAR)) {
                return true;
            }
            scan.advance(text, i);
            if (scan.consumedEscape) {
                i++;
            }
        }
        return false;
    }

    /**
     * Normalize any unquoted SQWRL ring character ({@code °} U+00B0 or {@code ˚} U+02DA) to
     * {@code '.'}, which SWRLAPI's {@code SWRLTokenizer} accepts as the ASCII SQWRL collection
     * phase separator without hitting {@code StreamTokenizer}'s Latin-1 word-char pitfall.
     */
    public static String normalizeSqwrlRingForSwrlApi(String text) {
        if (text == null || (text.indexOf(SQWRL_DEGREE_CHAR) < 0 && text.indexOf(SQWRL_RING_CHAR) < 0)) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        ScanState scan = new ScanState();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!scan.inStringOrQuote() && (c == SQWRL_DEGREE_CHAR || c == SQWRL_RING_CHAR)) {
                out.append('.');
                continue;
            }
            out.append(c);
            scan.advance(text, i);
            if (scan.consumedEscape && i + 1 < text.length()) {
                out.append(text.charAt(++i));
            }
        }
        return out.toString();
    }

    private static final String XSD_NS = "http://www.w3.org/2001/XMLSchema#";
    private static final Pattern INTEGER_LITERAL = Pattern.compile("^[+-]?[0-9]+$");
    private static final Pattern DECIMAL_LITERAL = Pattern.compile("^[+-]?[0-9]+\\.[0-9]+$");
    private static final Pattern DOUBLE_LITERAL = Pattern.compile(
            "^[+-]?(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)[eE][+-]?[0-9]+$");

    private SwrlRuleTextParser() {
    }

    /** Syntax error thrown when a SWRL text string cannot be parsed. */
    public static final class ParseException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        public ParseException(String message) {
            super(message);
        }
    }

    /** Parsed SWRL rule consisting of body (may be empty) and head (non-empty) atoms. */
    public record ParsedRule(List<ParsedAtom> body, List<ParsedAtom> head) {
        public ParsedRule {
            body = List.copyOf(body);
            head = List.copyOf(head);
        }
    }

    /** Parsed SWRL atom: predicate token/expression and ordered parsed arguments. */
    public record ParsedAtom(String predicate, boolean quotedPredicate, List<ParsedArg> args) {
        public ParsedAtom {
            args = List.copyOf(args);
        }
    }

    /** One parsed argument inside a SWRL atom. */
    public sealed interface ParsedArg permits VariableArg, LiteralArg, TermArg {
    }

    /** A {@code ?}-prefixed variable argument (e.g. {@code ?x}, {@code ?ex:v}, {@code ?<IRI>}). */
    public record VariableArg(String rawWithQuestionMark) implements ParsedArg {
    }

    /** An explicit literal argument (quoted string, typed/lang literal, number, or boolean). */
    public record LiteralArg(String lexical, String datatype, String lang, boolean booleanOrNumeric)
            implements ParsedArg {
    }

    /** An unquoted/single-quoted/angle-bracketed entity or bare reference (individual or string). */
    public record TermArg(String ref, boolean quoted) implements ParsedArg {
    }

    /** Parse SWRL text syntax ({@code body -> head}) into its syntactic AST. */
    public static ParsedRule parse(String text) {
        if (text == null || text.isBlank()) {
            throw new ParseException("SWRL rule text must not be blank.");
        }
        String input = text.trim();
        int arrowIndex = -1;
        int arrowLength = 0;
        ScanState scan = new ScanState();
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (!scan.inStringOrQuote() && scan.atTopLevel()) {
                if (c == '-' && i + 1 < input.length() && input.charAt(i + 1) == '>') {
                    if (arrowIndex >= 0) {
                        throw new ParseException("SWRL rule must contain exactly one '->' implication arrow.");
                    }
                    arrowIndex = i;
                    arrowLength = 2;
                    i++;
                    continue;
                }
                if (c == '\u2192') {
                    if (arrowIndex >= 0) {
                        throw new ParseException("SWRL rule must contain exactly one implication arrow.");
                    }
                    arrowIndex = i;
                    arrowLength = 1;
                    continue;
                }
            }
            scan.advance(input, i);
            if (scan.consumedEscape) {
                i++;
            }
        }
        scan.verifyBalanced("SWRL rule");
        if (arrowIndex < 0) {
            throw new ParseException(
                    "SWRL rule must contain an implication arrow ('->' or '→') separating body and head.");
        }
        String bodyText = input.substring(0, arrowIndex).trim();
        String headText = input.substring(arrowIndex + arrowLength).trim();
        if (headText.isEmpty()) {
            throw new ParseException("A SWRL rule needs at least one head atom after '->'.");
        }
        List<ParsedAtom> body = bodyText.isEmpty() ? List.of() : parseAtomList(bodyText, "body");
        List<ParsedAtom> head = parseAtomList(headText, "head");
        if (head.isEmpty()) {
            throw new ParseException("A SWRL rule needs at least one head atom after '->'.");
        }
        return new ParsedRule(body, head);
    }

    private static List<ParsedAtom> parseAtomList(String section, String where) {
        List<String> rawAtoms = splitTopLevel(section, true);
        List<ParsedAtom> atoms = new ArrayList<>(rawAtoms.size());
        for (String raw : rawAtoms) {
            if (raw.isBlank()) {
                throw new ParseException("Empty atom in SWRL " + where + " near '" + section + "'.");
            }
            atoms.add(parseAtom(raw.trim(), where));
        }
        return atoms;
    }

    private static ParsedAtom parseAtom(String raw, String where) {
        if (!raw.endsWith(")")) {
            throw new ParseException("Invalid SWRL atom in " + where
                    + " (expected predicate(args...)): '" + raw + "'.");
        }
        // Locate the opening '(' matching the final ')' so parenthesized predicate expressions
        // such as (Person and hasAge some xsd:int)(?x) or inverse(hasParent)(?x, ?y) stay intact.
        int openParen = findMatchingOpenParen(raw, raw.length() - 1);
        if (openParen <= 0) {
            throw new ParseException("Missing predicate before arguments in SWRL " + where
                    + " atom: '" + raw + "'.");
        }
        String rawPredicate = raw.substring(0, openParen).trim();
        if (rawPredicate.isEmpty()) {
            throw new ParseException("Missing predicate in SWRL " + where + " atom: '" + raw + "'.");
        }
        boolean quotedPredicate = false;
        String predicate = rawPredicate;
        if (rawPredicate.length() >= 2 && rawPredicate.charAt(0) == '\''
                && rawPredicate.charAt(rawPredicate.length() - 1) == '\''
                && isSingleQuotedSpan(rawPredicate)) {
            quotedPredicate = true;
            predicate = unquote(rawPredicate, '\'');
        }
        String rawArgs = raw.substring(openParen + 1, raw.length() - 1).trim();
        if (rawArgs.isEmpty()) {
            throw new ParseException("SWRL atom '" + raw + "' must have at least one argument.");
        }
        List<String> argTokens = splitTopLevel(rawArgs, false);
        List<ParsedArg> args = new ArrayList<>(argTokens.size());
        for (String token : argTokens) {
            if (token.isBlank()) {
                throw new ParseException("Empty argument in SWRL atom '" + raw + "'.");
            }
            args.add(parseArg(token.trim()));
        }
        return new ParsedAtom(predicate, quotedPredicate, args);
    }

    private static ParsedArg parseArg(String token) {
        if (token.startsWith("?")) {
            if (token.length() == 1 || token.substring(1).isBlank()) {
                throw new ParseException("Empty variable name in '" + token + "'.");
            }
            return new VariableArg(token);
        }
        if (token.startsWith("\"")) {
            return parseQuotedLiteral(token);
        }
        if (token.length() >= 2 && token.charAt(0) == '\'' && token.charAt(token.length() - 1) == '\''
                && isSingleQuotedSpan(token)) {
            return new TermArg(unquote(token, '\''), true);
        }
        if (token.startsWith("<") && token.endsWith(">") && token.length() > 2) {
            return new TermArg(token, false);
        }
        String lower = token.toLowerCase(Locale.ROOT);
        if ("true".equals(lower) || "false".equals(lower)) {
            return new LiteralArg(lower, XSD_NS + "boolean", null, true);
        }
        if (INTEGER_LITERAL.matcher(token).matches()) {
            return new LiteralArg(token, XSD_NS + "integer", null, true);
        }
        if (DECIMAL_LITERAL.matcher(token).matches()) {
            return new LiteralArg(token, XSD_NS + "decimal", null, true);
        }
        if (DOUBLE_LITERAL.matcher(token).matches()) {
            return new LiteralArg(token, XSD_NS + "double", null, true);
        }
        return new TermArg(token, false);
    }

    private static LiteralArg parseQuotedLiteral(String token) {
        int closingQuote = -1;
        StringBuilder lexical = new StringBuilder();
        for (int i = 1; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '\\') {
                if (i + 1 >= token.length()) {
                    throw new ParseException("Unterminated escape in literal: " + token);
                }
                char next = token.charAt(++i);
                lexical.append(switch (next) {
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case 't' -> '\t';
                    case '"' -> '"';
                    case '\\' -> '\\';
                    default -> next;
                });
            } else if (c == '"') {
                closingQuote = i;
                break;
            } else {
                lexical.append(c);
            }
        }
        if (closingQuote < 0) {
            throw new ParseException("Unterminated string literal: " + token);
        }
        String suffix = token.substring(closingQuote + 1).trim();
        if (suffix.isEmpty()) {
            return new LiteralArg(lexical.toString(), null, null, false);
        }
        if (suffix.startsWith("^^")) {
            String datatype = suffix.substring(2).trim();
            if (datatype.isEmpty()) {
                throw new ParseException("Missing datatype after '^^' in literal: " + token);
            }
            return new LiteralArg(lexical.toString(), datatype, null, false);
        }
        if (suffix.startsWith("@")) {
            String lang = suffix.substring(1).trim();
            if (lang.isEmpty()) {
                throw new ParseException("Missing language tag after '@' in literal: " + token);
            }
            return new LiteralArg(lexical.toString(), null, lang, false);
        }
        throw new ParseException("Unexpected trailing text after string literal: " + token);
    }

    private static List<String> splitTopLevel(String text, boolean allowCaretAndWedge) {
        List<String> parts = new ArrayList<>();
        ScanState scan = new ScanState();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!scan.inStringOrQuote() && scan.atTopLevel()) {
                boolean isSep = c == ','
                        || (allowCaretAndWedge && (c == '^' || c == '\u2227'
                                || c == SQWRL_RING_CHAR || c == SQWRL_DEGREE_CHAR));
                if (isSep) {
                    parts.add(text.substring(start, i));
                    start = i + 1;
                    continue;
                }
            }
            scan.advance(text, i);
            if (scan.consumedEscape) {
                i++;
            }
        }
        scan.verifyBalanced("SWRL expression");
        parts.add(text.substring(start));
        return parts;
    }

    private static int findMatchingOpenParen(String s, int closeIdx) {
        int lastOpenAtTop = -1;
        ScanState scan = new ScanState();
        for (int i = 0; i <= closeIdx; i++) {
            char c = s.charAt(i);
            if (!scan.inStringOrQuote()) {
                if (c == '(' && scan.parenDepth == 0 && scan.bracketDepth == 0 && scan.braceDepth == 0) {
                    lastOpenAtTop = i;
                }
            }
            scan.advance(s, i);
            if (scan.consumedEscape) {
                i++;
            }
        }
        scan.verifyBalanced("SWRL atom");
        return lastOpenAtTop;
    }

    private static boolean isSingleQuotedSpan(String s) {
        for (int i = 1; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '\'') {
                return false;
            }
        }
        return true;
    }

    private static String unquote(String quoted, char quoteChar) {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < quoted.length() - 1; i++) {
            char c = quoted.charAt(i);
            if (c == '\\' && i + 1 < quoted.length() - 1) {
                char next = quoted.charAt(++i);
                if (next == quoteChar || next == '\\') {
                    out.append(next);
                } else {
                    out.append('\\').append(next);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static final class ScanState {
        boolean inDoubleQuote;
        boolean inSingleQuote;
        boolean inAngleIri;
        int parenDepth;
        int bracketDepth;
        int braceDepth;
        boolean consumedEscape;

        boolean inStringOrQuote() {
            return inDoubleQuote || inSingleQuote || inAngleIri;
        }

        boolean atTopLevel() {
            return parenDepth == 0 && bracketDepth == 0 && braceDepth == 0;
        }

        void advance(String text, int index) {
            consumedEscape = false;
            char c = text.charAt(index);
            if (inDoubleQuote) {
                if (c == '\\') {
                    consumedEscape = index + 1 < text.length();
                } else if (c == '"') {
                    inDoubleQuote = false;
                }
                return;
            }
            if (inSingleQuote) {
                if (c == '\\') {
                    consumedEscape = index + 1 < text.length();
                } else if (c == '\'') {
                    inSingleQuote = false;
                }
                return;
            }
            if (inAngleIri) {
                if (c == '>') {
                    inAngleIri = false;
                }
                return;
            }
            switch (c) {
                case '"' -> inDoubleQuote = true;
                case '\'' -> inSingleQuote = true;
                case '<' -> {
                    if (looksLikeAngleIriStart(text, index)) {
                        inAngleIri = true;
                    }
                }
                case '(' -> parenDepth++;
                case ')' -> {
                    parenDepth--;
                    if (parenDepth < 0) {
                        throw new ParseException("Unmatched ')' in SWRL expression.");
                    }
                }
                case '[' -> bracketDepth++;
                case ']' -> {
                    bracketDepth--;
                    if (bracketDepth < 0) {
                        throw new ParseException("Unmatched ']' in SWRL expression.");
                    }
                }
                case '{' -> braceDepth++;
                case '}' -> {
                    braceDepth--;
                    if (braceDepth < 0) {
                        throw new ParseException("Unmatched '}' in SWRL expression.");
                    }
                }
                default -> { }
            }
        }

        void verifyBalanced(String context) {
            if (inDoubleQuote) {
                throw new ParseException("Unterminated double-quoted literal in " + context + ".");
            }
            if (inSingleQuote) {
                throw new ParseException("Unterminated single-quoted name in " + context + ".");
            }
            if (inAngleIri) {
                throw new ParseException("Unterminated '<IRI>' in " + context + ".");
            }
            if (parenDepth != 0) {
                throw new ParseException("Unbalanced parentheses in " + context + ".");
            }
            if (bracketDepth != 0) {
                throw new ParseException("Unbalanced square brackets in " + context + ".");
            }
            if (braceDepth != 0) {
                throw new ParseException("Unbalanced curly braces in " + context + ".");
            }
        }

        /** Distinguish {@code <http://...>} IRI delimiters from Manchester facet operators like {@code < 10} / {@code <= 10}. */
        private static boolean looksLikeAngleIriStart(String text, int index) {
            if (index + 1 >= text.length()) {
                return false;
            }
            char next = text.charAt(index + 1);
            if (next == '=' || Character.isWhitespace(next) || Character.isDigit(next)) {
                return false;
            }
            int close = text.indexOf('>', index + 1);
            if (close < 0) {
                return false;
            }
            String inside = text.substring(index + 1, close);
            return inside.contains(":") && !inside.contains(" ");
        }
    }
}
