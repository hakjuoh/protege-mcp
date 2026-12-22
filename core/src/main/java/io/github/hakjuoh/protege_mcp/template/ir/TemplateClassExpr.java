package io.github.hakjuoh.protege_mcp.template.ir;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight, ontology-agnostic AST for Manchester-style OWL class expression templates that
 * may contain {@code {{param}}} placeholders in class, property, or individual positions and
 * {@code {{@role}}} slot references.
 */
public sealed interface TemplateClassExpr {

    Pattern SINGLE_PLACEHOLDER = Pattern.compile("^\\{\\{\\s*([^}]+?)\\s*\\}\\}$");
    Pattern RESTRICTION_PATTERN = Pattern.compile(
            "^(.+?)\\s+(some|only|value|min\\s+\\d+|max\\s+\\d+|exactly\\s+\\d+)\\s+(.+)$",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    Pattern INVERSE_PATTERN = Pattern.compile(
            "^(?:inverse|ObjectInverseOf)\\s*\\(\\s*(.+?)\\s*\\)$",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    enum Quantifier {
        SOME, ONLY, MIN, MAX, EXACTLY
    }

    sealed interface PropRef {
        record NamedProp(String rawRef) implements PropRef {}
        record VarProp(String paramName) implements PropRef {}
        record InverseProp(PropRef inner) implements PropRef {}
    }

    sealed interface TermRef {
        record NamedTerm(String rawRef) implements TermRef {}
        record VarTerm(String paramName) implements TermRef {}
    }

    record NamedClass(String rawRef) implements TemplateClassExpr {}
    record VarClass(String paramName) implements TemplateClassExpr {}
    record SlotRef(String role) implements TemplateClassExpr {}
    record Intersection(List<TemplateClassExpr> operands) implements TemplateClassExpr {}
    record Union(List<TemplateClassExpr> operands) implements TemplateClassExpr {}
    record Complement(TemplateClassExpr operand) implements TemplateClassExpr {}
    record ObjRestriction(PropRef property, Quantifier quantifier, int cardinality, TemplateClassExpr filler)
            implements TemplateClassExpr {}
    record ObjHasValue(PropRef property, TermRef individual) implements TemplateClassExpr {}

    default boolean hasPlaceholders() {
        if (this instanceof VarClass) return true;
        if (this instanceof NamedClass || this instanceof SlotRef) return false;
        if (this instanceof Complement c) return c.operand().hasPlaceholders();
        if (this instanceof Intersection inter) {
            return inter.operands().stream().anyMatch(TemplateClassExpr::hasPlaceholders);
        }
        if (this instanceof Union u) {
            return u.operands().stream().anyMatch(TemplateClassExpr::hasPlaceholders);
        }
        if (this instanceof ObjRestriction r) {
            return propHasPlaceholder(r.property()) || r.filler().hasPlaceholders();
        }
        if (this instanceof ObjHasValue hv) {
            return propHasPlaceholder(hv.property()) || hv.individual() instanceof TermRef.VarTerm;
        }
        return false;
    }

    static boolean propHasPlaceholder(PropRef prop) {
        if (prop instanceof PropRef.VarProp) return true;
        if (prop instanceof PropRef.InverseProp inv) return propHasPlaceholder(inv.inner());
        return false;
    }

    static TemplateClassExpr parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = stripOuterParens(raw.trim());
        if (trimmed.isEmpty()) {
            return null;
        }

        // Top-level 'or' has lower precedence than 'and' in Manchester syntax
        List<String> orParts = splitTopLevelKeyword(trimmed, "or");
        if (orParts.size() > 1) {
            List<TemplateClassExpr> ops = new ArrayList<>(orParts.size());
            for (String p : orParts) {
                TemplateClassExpr sub = parse(p);
                if (sub == null) return null;
                ops.add(sub);
            }
            return new Union(List.copyOf(ops));
        }

        List<String> andParts = splitTopLevelKeyword(trimmed, "and");
        if (andParts.size() > 1) {
            List<TemplateClassExpr> ops = new ArrayList<>(andParts.size());
            for (String p : andParts) {
                TemplateClassExpr sub = parse(p);
                if (sub == null) return null;
                ops.add(sub);
            }
            return new Intersection(List.copyOf(ops));
        }

        if (trimmed.length() > 4 && trimmed.substring(0, 4).equalsIgnoreCase("not ")) {
            TemplateClassExpr inner = parse(trimmed.substring(4));
            return inner == null ? null : new Complement(inner);
        }

        Matcher rm = RESTRICTION_PATTERN.matcher(trimmed);
        if (rm.matches()) {
            String propRaw = rm.group(1).trim();
            String quantRaw = rm.group(2).trim().toLowerCase(Locale.ROOT);
            String fillerRaw = rm.group(3).trim();

            PropRef prop = parseProperty(propRaw);
            if (prop == null) return null;

            if ("value".equals(quantRaw)) {
                TermRef term = parseTerm(fillerRaw);
                return term == null ? null : new ObjHasValue(prop, term);
            }
            TemplateClassExpr filler = parse(fillerRaw);
            if (filler == null) return null;

            if ("some".equals(quantRaw)) {
                return new ObjRestriction(prop, Quantifier.SOME, 0, filler);
            }
            if ("only".equals(quantRaw)) {
                return new ObjRestriction(prop, Quantifier.ONLY, 0, filler);
            }
            String[] parts = quantRaw.split("\\s+");
            int card = Integer.parseInt(parts[1]);
            Quantifier q = switch (parts[0]) {
                case "min" -> Quantifier.MIN;
                case "max" -> Quantifier.MAX;
                default -> Quantifier.EXACTLY;
            };
            return new ObjRestriction(prop, q, card, filler);
        }

        Matcher pm = SINGLE_PLACEHOLDER.matcher(trimmed);
        if (pm.matches()) {
            String inner = pm.group(1).trim();
            if (inner.startsWith("@")) {
                return new SlotRef(inner.substring(1).trim());
            }
            return new VarClass(inner);
        }
        return new NamedClass(trimmed);
    }

    static PropRef parseProperty(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = stripOuterParens(raw.trim());
        Matcher inv = INVERSE_PATTERN.matcher(trimmed);
        if (inv.matches()) {
            PropRef inner = parseProperty(inv.group(1));
            return inner == null ? null : new PropRef.InverseProp(inner);
        }
        Matcher pm = SINGLE_PLACEHOLDER.matcher(trimmed);
        if (pm.matches()) {
            return new PropRef.VarProp(pm.group(1).trim());
        }
        return new PropRef.NamedProp(trimmed);
    }

    static TermRef parseTerm(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = stripOuterParens(raw.trim());
        Matcher pm = SINGLE_PLACEHOLDER.matcher(trimmed);
        if (pm.matches()) {
            return new TermRef.VarTerm(pm.group(1).trim());
        }
        return new TermRef.NamedTerm(trimmed);
    }

    static String stripOuterParens(String s) {
        String cur = s;
        while (cur.startsWith("(") && cur.endsWith(")")) {
            int depth = 0;
            boolean closesAtEnd = true;
            for (int i = 0; i < cur.length(); i++) {
                char c = cur.charAt(i);
                if (c == '(') depth++;
                else if (c == ')') {
                    depth--;
                    if (depth == 0 && i < cur.length() - 1) {
                        closesAtEnd = false;
                        break;
                    }
                }
            }
            if (!closesAtEnd || depth != 0) break;
            cur = cur.substring(1, cur.length() - 1).trim();
        }
        return cur;
    }

    static List<String> splitTopLevelKeyword(String expr, String keyword) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        String lower = expr.toLowerCase(Locale.ROOT);
        int kwLen = keyword.length();
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            } else if (depth == 0 && Character.isWhitespace(c)
                    && i + 1 + kwLen < expr.length()
                    && lower.startsWith(keyword, i + 1)
                    && Character.isWhitespace(expr.charAt(i + 1 + kwLen))) {
                parts.add(expr.substring(start, i).trim());
                i += kwLen + 1;
                start = i + 1;
            }
        }
        parts.add(expr.substring(start).trim());
        return parts;
    }
}
