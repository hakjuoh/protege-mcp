package io.github.hakjuoh.protege_mcp.chat;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Internal {@code protege://focus?...} link codec and Markdown entity linkifier used exclusively
 * by the in-Protégé Ontology Assistant transcript view.
 *
 * <p>External MCP clients never pass through this renderer and continue to receive standard
 * Markdown without Protégé-internal URI links.
 */
public final class ProtegeFocusLinks {

    public static final String FOCUS_PREFIX = "protege://focus?";

    /**
     * Candidate ontology entity tokens in Markdown prose:
     * <ol>
     *   <li>Full HTTP(S) IRIs</li>
     *   <li>Prefixed names / CURIEs (e.g. {@code iof-constr:MachineLearningTraining}, {@code rdfs:label})</li>
     *   <li>Identifier-like local names containing at least one uppercase letter, underscore, or digit
     *       (e.g. {@code MachineLearningTraining}, {@code hasConfigurationSettingAtSomeTime},
     *       {@code BFO_0000057})</li>
     * </ol>
     */
    private static final Pattern CANDIDATE_TOKEN = Pattern.compile(
            "(?<![A-Za-z0-9_:/.-])("
                    + "https?://[^\\s<>()\\[\\]\"'`]+"
                    + "|[A-Za-z][A-Za-z0-9._-]*:[A-Za-z0-9_][A-Za-z0-9._-]*"
                    + "|[A-Za-z][A-Za-z0-9_-]{2,}"
                    + ")");

    private ProtegeFocusLinks() {
    }

    /** Parsed focus target extracted from a {@code protege://focus?...} URI. */
    public record FocusTarget(String entity, String entityType) {
    }

    public static boolean isFocusUrl(String url) {
        return url != null && url.toLowerCase(Locale.ROOT).startsWith(FOCUS_PREFIX);
    }

    public static String buildFocusUrl(String entityIri) {
        if (entityIri == null || entityIri.isBlank()) {
            return null;
        }
        return FOCUS_PREFIX + "entity=" + URLEncoder.encode(entityIri, StandardCharsets.UTF_8);
    }

    public static FocusTarget parseFocusUrl(String url) {
        if (!isFocusUrl(url)) {
            return null;
        }
        String query = url.substring(FOCUS_PREFIX.length());
        String entity = null;
        String type = null;
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = decode(eq >= 0 ? pair.substring(0, eq) : pair);
            String val = eq >= 0 ? decode(pair.substring(eq + 1)) : "";
            if ("entity".equals(key) && !val.isBlank()) {
                entity = val;
            } else if ("type".equals(key) && !val.isBlank()) {
                type = val;
            }
        }
        return entity == null ? null : new FocusTarget(entity, type);
    }

    public static String tooltipFor(String url) {
        FocusTarget target = parseFocusUrl(url);
        if (target == null) {
            return url;
        }
        return "Focus in Protégé: " + target.entity();
    }

    /**
     * Rewrites ontology entity mentions in {@code markdown} into clickable
     * {@code [token](protege://focus?entity=...)} links whenever {@code tokenToIri} resolves the
     * token to a declared entity IRI in the active ontology.
     *
     * <p>Preserves fenced code blocks, existing Markdown links, and raw HTML tags untouched.
     * Single-backtick inline code spans whose entire content resolves to an entity are wrapped as
     * {@code [`token`](protege://focus?entity=...)} so inline-code styling is preserved.
     */
    public static String linkifyMarkdown(String markdown, Function<String, String> tokenToIri) {
        if (markdown == null || markdown.isEmpty() || tokenToIri == null) {
            return markdown;
        }
        StringBuilder out = new StringBuilder(markdown.length() + 64);
        String[] lines = markdown.split("\n", -1);
        boolean inFence = false;
        char fenceChar = 0;
        int fenceLen = 0;

        for (int idx = 0; idx < lines.length; idx++) {
            if (idx > 0) {
                out.append('\n');
            }
            String line = lines[idx];
            String trimmed = line.stripLeading();
            if (!inFence) {
                int markerLen = fenceMarkerLength(trimmed);
                if (markerLen >= 3) {
                    inFence = true;
                    fenceChar = trimmed.charAt(0);
                    fenceLen = markerLen;
                    out.append(line);
                    continue;
                }
            } else {
                if (isClosingFence(trimmed, fenceChar, fenceLen)) {
                    inFence = false;
                    fenceChar = 0;
                    fenceLen = 0;
                }
                out.append(line);
                continue;
            }
            // Skip link reference definitions: [id]: https://...
            if (trimmed.startsWith("[") && trimmed.contains("]:")) {
                out.append(line);
                continue;
            }
            out.append(linkifyLine(line, tokenToIri));
        }
        return out.toString();
    }

    private static String linkifyLine(String line, Function<String, String> tokenToIri) {
        StringBuilder out = new StringBuilder(line.length() + 32);
        int i = 0;
        int n = line.length();
        while (i < n) {
            char c = line.charAt(i);
            // 1. Existing Markdown link or image: [label](dest) or ![alt](dest)
            if ((c == '[' || (c == '!' && i + 1 < n && line.charAt(i + 1) == '['))) {
                int linkEnd = matchMarkdownLinkEnd(line, i);
                if (linkEnd > i) {
                    out.append(line, i, linkEnd);
                    i = linkEnd;
                    continue;
                }
            }
            // 2. Inline code span: `...` (or ``...``)
            if (c == '`') {
                int ticks = countChar(line, i, '`');
                int close = findClosingBackticks(line, i + ticks, ticks);
                if (close >= 0) {
                    String inner = line.substring(i + ticks, close);
                    String trimmedInner = inner.trim();
                    if (ticks == 1 && !trimmedInner.isEmpty() && !containsWhitespace(trimmedInner)) {
                        String iri = tokenToIri.apply(trimmedInner);
                        if (iri != null && !iri.isBlank()) {
                            out.append('[').append(line, i, close + ticks).append("](")
                                    .append(buildFocusUrl(iri)).append(')');
                            i = close + ticks;
                            continue;
                        }
                    }
                    out.append(line, i, close + ticks);
                    i = close + ticks;
                    continue;
                }
            }
            // 3. Autolink or raw HTML tag: <...>
            if (c == '<') {
                int close = line.indexOf('>', i + 1);
                if (close > i) {
                    out.append(line, i, close + 1);
                    i = close + 1;
                    continue;
                }
            }
            // 4. Plain text segment until next special Markdown delimiter
            int segStart = i;
            i++;
            while (i < n) {
                char ch = line.charAt(i);
                if (ch == '`' || ch == '[' || ch == '<'
                        || (ch == '!' && i + 1 < n && line.charAt(i + 1) == '[')) {
                    break;
                }
                i++;
            }
            linkifyPlainSegment(line.substring(segStart, i), tokenToIri, out);
        }
        return out.toString();
    }

    private static void linkifyPlainSegment(String segment, Function<String, String> tokenToIri,
            StringBuilder out) {
        Matcher m = CANDIDATE_TOKEN.matcher(segment);
        int lastEnd = 0;
        while (m.find()) {
            String raw = m.group(1);
            String token = stripTrailingPunctuation(raw);
            int tokenStart = m.start(1);
            int tokenEnd = tokenStart + token.length();
            if (token.isEmpty() || (!isCandidateToken(token)
                    && !isAdjacentToRelationSymbol(segment, tokenStart, tokenEnd))) {
                continue;
            }
            String iri = tokenToIri.apply(token);
            if (iri == null || iri.isBlank()) {
                continue;
            }
            out.append(segment, lastEnd, tokenStart);
            out.append('[').append(token).append("](").append(buildFocusUrl(iri)).append(')');
            lastEnd = tokenEnd;
        }
        out.append(segment, lastEnd, segment.length());
    }

    private static boolean isCandidateToken(String token) {
        if (token.startsWith("http://") || token.startsWith("https://")) {
            return true;
        }
        if (token.indexOf(':') > 0) {
            return true;
        }
        // Bare local name in prose: require at least one uppercase letter, underscore, or digit so
        // plain lowercase English words are not linkified outside code spans or relation pairs.
        if (token.length() < 3) {
            return false;
        }
        for (int i = 0; i < token.length(); i++) {
            char ch = token.charAt(i);
            if (Character.isUpperCase(ch) || ch == '_' || Character.isDigit(ch)) {
                return true;
            }
        }
        return false;
    }

    /** True when a bare lowercase token sits next to a relation arrow (e.g. {@code executed ↔ isExecutedIn}). */
    private static boolean isAdjacentToRelationSymbol(String segment, int tokenStart, int tokenEnd) {
        int left = tokenStart - 1;
        while (left >= 0 && Character.isWhitespace(segment.charAt(left))) {
            left--;
        }
        if (left >= 0 && isRelationSymbol(segment.charAt(left))) {
            return true;
        }
        int right = tokenEnd;
        while (right < segment.length() && Character.isWhitespace(segment.charAt(right))) {
            right++;
        }
        return right < segment.length() && isRelationSymbol(segment.charAt(right));
    }

    private static boolean isRelationSymbol(char ch) {
        return ch == '↔' || ch == '→' || ch == '←' || ch == '⊑' || ch == '≡';
    }

    private static String stripTrailingPunctuation(String token) {
        int end = token.length();
        while (end > 0) {
            char last = token.charAt(end - 1);
            if (last == '.' || last == ',' || last == ';' || last == ':' || last == ')'
                    || last == ']' || last == '!' || last == '?') {
                end--;
            } else {
                break;
            }
        }
        return token.substring(0, end);
    }

    private static int matchMarkdownLinkEnd(String line, int start) {
        int pos = line.charAt(start) == '!' ? start + 1 : start;
        if (pos >= line.length() || line.charAt(pos) != '[') {
            return -1;
        }
        int depth = 0;
        int closeBracket = -1;
        for (int i = pos; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '\\' && i + 1 < line.length()) {
                i++;
                continue;
            }
            if (ch == '[') {
                depth++;
            } else if (ch == ']') {
                depth--;
                if (depth == 0) {
                    closeBracket = i;
                    break;
                }
            }
        }
        if (closeBracket < 0 || closeBracket + 1 >= line.length()) {
            return -1;
        }
        if (line.charAt(closeBracket + 1) != '(') {
            return -1;
        }
        int parenDepth = 0;
        for (int i = closeBracket + 1; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '\\' && i + 1 < line.length()) {
                i++;
                continue;
            }
            if (ch == '(') {
                parenDepth++;
            } else if (ch == ')') {
                parenDepth--;
                if (parenDepth == 0) {
                    return i + 1;
                }
            }
        }
        return -1;
    }

    private static int fenceMarkerLength(String trimmed) {
        if (trimmed.length() < 3) {
            return 0;
        }
        char first = trimmed.charAt(0);
        if (first != '`' && first != '~') {
            return 0;
        }
        return countChar(trimmed, 0, first);
    }

    private static boolean isClosingFence(String trimmed, char fenceChar, int fenceLen) {
        int count = countChar(trimmed, 0, fenceChar);
        if (count < fenceLen) {
            return false;
        }
        for (int i = count; i < trimmed.length(); i++) {
            if (!Character.isWhitespace(trimmed.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static int countChar(String s, int from, char target) {
        int i = from;
        while (i < s.length() && s.charAt(i) == target) {
            i++;
        }
        return i - from;
    }

    private static int findClosingBackticks(String s, int from, int count) {
        int i = from;
        while (i < s.length()) {
            if (s.charAt(i) == '`') {
                int run = countChar(s, i, '`');
                if (run == count) {
                    return i;
                }
                i += run;
            } else {
                i++;
            }
        }
        return -1;
    }

    private static boolean containsWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static String decode(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException invalid) {
            return raw;
        }
    }
}
