package io.github.hakjuoh.protege_mcp.template.ottr;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Tokenizer for stOTTR text. Errors are reported through {@link LexException}. */
final class StOttrLexer {

    enum Kind { IRI, NAME, BNODE, VAR, STRING, LANGTAG, INT, DEC, DBL, PUNCT, EOF }

    record Token(Kind kind, String text, int line, int col) {
        boolean is(String punct) {
            return kind == Kind.PUNCT && text.equals(punct);
        }

        boolean isWord(String word) {
            return kind == Kind.NAME && text.equals(word);
        }
    }

    static final class LexException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int line;
        final int col;

        LexException(String message, int line, int col) {
            super(message);
            this.line = line;
            this.col = col;
        }
    }

    private static final Set<String> TYPE_WRAPPERS = Set.of("List", "NEList", "LUB");

    private final String src;
    private int pos;
    private int line = 1;
    private int col = 1;

    StOttrLexer(String src) {
        this.src = src;
    }

    List<Token> tokenize(int maxTokens) {
        List<Token> out = new ArrayList<>();
        while (true) {
            skipSpaceAndComments();
            if (pos >= src.length()) {
                out.add(new Token(Kind.EOF, "", line, col));
                return out;
            }
            if (out.size() >= maxTokens) {
                throw new LexException("stOTTR source exceeds " + maxTokens + " tokens.", line, col);
            }
            out.add(next(out.isEmpty() ? null : out.get(out.size() - 1)));
        }
    }

    private void skipSpaceAndComments() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == '#') {
                while (pos < src.length() && src.charAt(pos) != '\n') {
                    advance();
                }
            } else if (Character.isWhitespace(c) || c == '﻿') {
                advance();
            } else {
                return;
            }
        }
    }

    private void advance() {
        char c = src.charAt(pos++);
        if (c == '\n') {
            line++;
            col = 1;
        } else {
            col++;
        }
    }

    private char peek(int offset) {
        int i = pos + offset;
        return i < src.length() ? src.charAt(i) : '\0';
    }

    private Token next(Token previous) {
        int startLine = line;
        int startCol = col;
        char c = src.charAt(pos);

        if (c == '<') {
            if (previous != null && previous.kind() == Kind.NAME && TYPE_WRAPPERS.contains(previous.text())) {
                advance();
                return new Token(Kind.PUNCT, "<", startLine, startCol);
            }
            advance();
            StringBuilder iri = new StringBuilder();
            while (true) {
                if (pos >= src.length() || src.charAt(pos) == '\n') {
                    throw new LexException("Unterminated IRI reference.", startLine, startCol);
                }
                char d = src.charAt(pos);
                if (d == '>') {
                    advance();
                    break;
                }
                if (Character.isWhitespace(d)) {
                    throw new LexException("Whitespace is not allowed in an IRI reference.", line, col);
                }
                iri.append(d);
                advance();
            }
            return new Token(Kind.IRI, iri.toString(), startLine, startCol);
        }
        if (c == '"' || c == '\'') {
            return string(c, startLine, startCol);
        }
        if (c == '_' && peek(1) == ':') {
            advance();
            advance();
            StringBuilder label = new StringBuilder();
            while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_'
                    || src.charAt(pos) == '-')) {
                label.append(src.charAt(pos));
                advance();
            }
            if (label.length() == 0) {
                throw new LexException("Empty blank node label.", startLine, startCol);
            }
            return new Token(Kind.BNODE, label.toString(), startLine, startCol);
        }
        if (c == '?' && isVarChar(peek(1))) {
            advance();
            StringBuilder name = new StringBuilder();
            while (pos < src.length() && isVarChar(src.charAt(pos))) {
                name.append(src.charAt(pos));
                advance();
            }
            return new Token(Kind.VAR, name.toString(), startLine, startCol);
        }
        if (c == '@' && peek(1) == '@') {
            advance();
            advance();
            return new Token(Kind.PUNCT, "@@", startLine, startCol);
        }
        if (c == '@') {
            advance();
            StringBuilder tag = new StringBuilder();
            while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '-')) {
                tag.append(src.charAt(pos));
                advance();
            }
            if (tag.length() == 0) {
                throw new LexException("Expected a language tag or directive after '@'.", startLine, startCol);
            }
            return new Token(Kind.LANGTAG, tag.toString(), startLine, startCol);
        }
        if (Character.isDigit(c)
                || ((c == '+' || c == '-') && (Character.isDigit(peek(1))
                        || (peek(1) == '.' && Character.isDigit(peek(2)))))
                || (c == '.' && Character.isDigit(peek(1)))) {
            return number(startLine, startCol);
        }
        if (c == '+' && peek(1) == '+') {
            advance();
            advance();
            return new Token(Kind.PUNCT, "++", startLine, startCol);
        }
        if (c == ':' && peek(1) == ':') {
            advance();
            advance();
            return new Token(Kind.PUNCT, "::", startLine, startCol);
        }
        if (c == '^' && peek(1) == '^') {
            advance();
            advance();
            return new Token(Kind.PUNCT, "^^", startLine, startCol);
        }
        if ("()[]{},.|!?=<>".indexOf(c) >= 0) {
            advance();
            return new Token(Kind.PUNCT, String.valueOf(c), startLine, startCol);
        }
        if (isNameStart(c)) {
            return name(startLine, startCol);
        }
        throw new LexException("Unexpected character '" + c + "'.", startLine, startCol);
    }

    private static boolean isVarChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static boolean isNameStart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == ':' || c > 0x7f;
    }

    private static boolean isNameChar(char c) {
        return isNameStart(c) || c == '-' || c == '.' || c == '%';
    }

    private Token name(int startLine, int startCol) {
        int start = pos;
        while (pos < src.length() && isNameChar(src.charAt(pos))) {
            // A '.' belongs to the name only when more name characters follow; otherwise it ends the statement.
            // A "::" after a template name is the definition operator, not part of the name.
            if (src.charAt(pos) == '.' && !(pos + 1 < src.length() && isNameChar(src.charAt(pos + 1))
                    && src.charAt(pos + 1) != '.')) {
                break;
            }
            if (src.charAt(pos) == ':' && peek(1) == ':' && pos > start) {
                break;
            }
            advance();
        }
        return new Token(Kind.NAME, src.substring(start, pos), startLine, startCol);
    }

    private Token number(int startLine, int startCol) {
        StringBuilder sb = new StringBuilder();
        boolean dec = false;
        boolean dbl = false;
        if (src.charAt(pos) == '+' || src.charAt(pos) == '-') {
            sb.append(src.charAt(pos));
            advance();
        }
        while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
            sb.append(src.charAt(pos));
            advance();
        }
        if (pos < src.length() && src.charAt(pos) == '.' && Character.isDigit(peek(1))) {
            dec = true;
            sb.append('.');
            advance();
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
                sb.append(src.charAt(pos));
                advance();
            }
        }
        if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')
                && (Character.isDigit(peek(1)) || ((peek(1) == '+' || peek(1) == '-') && Character.isDigit(peek(2))))) {
            dbl = true;
            sb.append(src.charAt(pos));
            advance();
            if (src.charAt(pos) == '+' || src.charAt(pos) == '-') {
                sb.append(src.charAt(pos));
                advance();
            }
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
                sb.append(src.charAt(pos));
                advance();
            }
        }
        return new Token(dbl ? Kind.DBL : dec ? Kind.DEC : Kind.INT, sb.toString(), startLine, startCol);
    }

    private Token string(char quote, int startLine, int startCol) {
        boolean isLong = peek(1) == quote && peek(2) == quote;
        advance();
        if (isLong) {
            advance();
            advance();
        }
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= src.length()) {
                throw new LexException("Unterminated string literal.", startLine, startCol);
            }
            char c = src.charAt(pos);
            if (c == quote) {
                if (!isLong) {
                    advance();
                    break;
                }
                if (peek(1) == quote && peek(2) == quote) {
                    advance();
                    advance();
                    advance();
                    break;
                }
                sb.append(c);
                advance();
                continue;
            }
            if (!isLong && (c == '\n' || c == '\r')) {
                throw new LexException("Unterminated string literal.", startLine, startCol);
            }
            if (c == '\\') {
                advance();
                if (pos >= src.length()) {
                    throw new LexException("Dangling escape in string literal.", line, col);
                }
                char e = src.charAt(pos);
                switch (e) {
                    case 't' -> sb.append('\t');
                    case 'b' -> sb.append('\b');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 'f' -> sb.append('\f');
                    case '"' -> sb.append('"');
                    case '\'' -> sb.append('\'');
                    case '\\' -> sb.append('\\');
                    case 'u', 'U' -> {
                        int len = e == 'u' ? 4 : 8;
                        int end = pos + 1 + len;
                        if (end > src.length()) {
                            throw new LexException("Truncated unicode escape.", line, col);
                        }
                        String hex = src.substring(pos + 1, end);
                        if (!hex.matches("[0-9A-Fa-f]+")) {
                            throw new LexException("Invalid unicode escape.", line, col);
                        }
                        int cp = Integer.parseInt(hex, 16);
                        if (!Character.isValidCodePoint(cp)) {
                            throw new LexException("Invalid unicode code point.", line, col);
                        }
                        sb.appendCodePoint(cp);
                        for (int i = 0; i < len; i++) {
                            advance();
                        }
                    }
                    default -> throw new LexException("Unknown escape '\\" + e + "'.", line, col);
                }
                advance();
                continue;
            }
            sb.append(c);
            advance();
        }
        return new Token(Kind.STRING, sb.toString(), startLine, startCol);
    }
}
