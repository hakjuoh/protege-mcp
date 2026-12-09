package io.github.hakjuoh.protege_mcp.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import javax.swing.JComponent;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

/**
 * State of the one in-flight assistant message inside the chat transcript, split out of ChatView (a
 * Swing component) so the segment invariants are unit-testable headless (a {@link StyledDocument} is
 * a plain model, not an AWT component). Single-threaded by design: the view only touches it on the
 * EDT.
 *
 * <p>Invariant: while open, the segment is always the <em>suffix</em> of the document — the view
 * closes it before appending any non-assistant kind — so a plain int start offset is stable (nothing
 * before it ever changes). During streaming, completed top-level blocks are frozen so only the
 * active tail is re-parsed and diffed against the document by run prefix, avoiding O(N^2) work and
 * preventing flicker on settled paragraphs. {@link #close(StyledDocument)} runs a final full-message
 * convergence pass so cross-block constructs (such as late link reference definitions) always match
 * {@link ChatMarkdown#render} identically.
 *
 * <p>Rendering is lossy (a copied selection yields the styled plain text, not the markup), so
 * {@link #close(StyledDocument)} tags the finished message's rendered range with {@link #SOURCE_MD}
 * — a character attribute carrying the original Markdown source — and hands that source back. The
 * view uses it for its copy-message affordances; {@link #sourceAt} looks it up again later at any
 * document position.
 */
public final class AssistantSegment {

    /** Character-attribute key whose value is the original Markdown source of a closed message. */
    public static final String SOURCE_MD = "io.github.hakjuoh.protege_mcp.chat.source-md";

    private final StringBuilder markdown = new StringBuilder();
    private final List<ChatMarkdown.Run> frozenRuns = new ArrayList<>();
    private List<ChatMarkdown.Run> tailRuns = List.of();
    private int start = -1;
    private int frozenSourceEnd = 0;
    private int frozenDocEnd = 0;
    private boolean pendingBlockSeparator = false;
    private int lastBaseFontSize = -1;
    private ChatMarkdown.Palette lastPalette = ChatMarkdown.Palette.light();
    private Function<ChatMarkdown.TableModel, JComponent> tableComponentFactory;

    public void setTableComponentFactory(Function<ChatMarkdown.TableModel, JComponent> factory) {
        this.tableComponentFactory = factory;
    }

    public boolean isOpen() {
        return start >= 0;
    }

    public int startOffset() {
        return start;
    }

    /**
     * Adjusts the open segment's start offset when an earlier document region (such as an inline
     * collapsible tool-detail block) grows or shrinks while streaming is active.
     */
    public void shiftOffset(int delta) {
        if (start >= 0 && delta != 0) {
            start = Math.max(0, start + delta);
        }
    }

    /**
     * Appends {@code text} to the message's Markdown source and updates the segment in place as
     * the suffix of {@code doc} (opening the segment at the current document end if none is open).
     *
     * @return whether the rendered segment now ends with a line break, or {@code null} when nothing
     *         was rendered (whitespace-only source) — the caller keeps its previous line state then.
     */
    public Boolean appendAndRender(StyledDocument doc, String text, int baseFontSize) {
        return appendAndRender(doc, text, baseFontSize, ChatMarkdown.Palette.light());
    }

    public Boolean appendAndRender(StyledDocument doc, String text, int baseFontSize,
            ChatMarkdown.Palette palette) {
        if (start < 0) {
            start = doc.getLength();
        }
        ChatMarkdown.Palette resolvedPalette = palette != null ? palette : ChatMarkdown.Palette.light();
        if (lastBaseFontSize != -1
                && (lastBaseFontSize != baseFontSize || !Objects.equals(lastPalette, resolvedPalette))) {
            resetFrozenToFullTail();
        }
        lastBaseFontSize = baseFontSize;
        lastPalette = resolvedPalette;
        markdown.append(text);

        String source = markdown.toString();
        int nextFreeze = findSafeFreezeEnd(source, frozenSourceEnd);
        if (nextFreeze > frozenSourceEnd) {
            List<ChatMarkdown.Run> newlyFrozen =
                    ChatMarkdown.render(source.substring(frozenSourceEnd, nextFreeze),
                            baseFontSize, resolvedPalette);
            List<ChatMarkdown.Run> nextTail =
                    ChatMarkdown.render(source.substring(nextFreeze), baseFontSize, resolvedPalette);

            List<ChatMarkdown.Run> addedFrozen = new ArrayList<>(newlyFrozen.size() + 2);
            if (!newlyFrozen.isEmpty()) {
                if (pendingBlockSeparator) {
                    addedFrozen.add(separatorRun(baseFontSize, resolvedPalette));
                    pendingBlockSeparator = false;
                }
                addedFrozen.addAll(newlyFrozen);
                if (!nextTail.isEmpty()) {
                    addedFrozen.add(separatorRun(baseFontSize, resolvedPalette));
                } else {
                    pendingBlockSeparator = true;
                }
            }

            List<ChatMarkdown.Run> replacement = new ArrayList<>(
                    addedFrozen.size() + nextTail.size());
            replacement.addAll(addedFrozen);
            replacement.addAll(nextTail);

            if (!applyRuns(doc, start + frozenDocEnd, tailRuns, replacement)) {
                return null;
            }
            int addedCount = addedFrozen.size();
            List<ChatMarkdown.Run> appliedFrozen = replacement.subList(0, addedCount);
            frozenRuns.addAll(appliedFrozen);
            frozenSourceEnd = nextFreeze;
            frozenDocEnd += sumChars(appliedFrozen);
            tailRuns = new ArrayList<>(replacement.subList(addedCount, replacement.size()));
        } else {
            String tailSource = frozenSourceEnd == 0 ? source : source.substring(frozenSourceEnd);
            List<ChatMarkdown.Run> renderedTail =
                    ChatMarkdown.render(tailSource, baseFontSize, resolvedPalette);
            List<ChatMarkdown.Run> nextTail = new ArrayList<>(renderedTail.size() + 1);
            if (pendingBlockSeparator && !renderedTail.isEmpty()) {
                nextTail.add(separatorRun(baseFontSize, resolvedPalette));
            }
            nextTail.addAll(renderedTail);
            if (!applyRuns(doc, start + frozenDocEnd, tailRuns, nextTail)) {
                return null;
            }
            tailRuns = nextTail;
        }

        if (!tailRuns.isEmpty()) {
            return tailRuns.get(tailRuns.size() - 1).text().endsWith("\n");
        }
        if (!frozenRuns.isEmpty()) {
            return frozenRuns.get(frozenRuns.size() - 1).text().endsWith("\n");
        }
        return null;
    }

    /** Ends the in-flight message; the next assistant text starts a fresh Markdown context. */
    public void close() {
        start = -1;
        markdown.setLength(0);
        frozenRuns.clear();
        tailRuns = List.of();
        frozenSourceEnd = 0;
        frozenDocEnd = 0;
        pendingBlockSeparator = false;
        lastBaseFontSize = -1;
        lastPalette = ChatMarkdown.Palette.light();
    }

    /**
     * Ends the in-flight message, converges the rendered document to the full-message
     * {@link ChatMarkdown#render} output, and tags its rendered range in {@code doc} with
     * {@link #SOURCE_MD} so the original markup stays recoverable after the source buffer is reset.
     *
     * @return the message's Markdown source, or {@code null} when there was nothing to keep (no
     *         open segment, a whitespace-only source, or a document cleared out from under the
     *         segment)
     */
    public String close(StyledDocument doc) {
        if (start < 0) {
            return null;
        }
        String source = markdown.toString();
        int from = start;
        if (!source.isBlank() && lastBaseFontSize > 0) {
            List<ChatMarkdown.Run> currentRuns = new ArrayList<>(frozenRuns.size() + tailRuns.size());
            currentRuns.addAll(frozenRuns);
            currentRuns.addAll(tailRuns);
            List<ChatMarkdown.Run> finalRawRuns =
                    new ArrayList<>(ChatMarkdown.render(source, lastBaseFontSize, lastPalette));
            applyRuns(doc, from, currentRuns, finalRawRuns);
        }
        int end = doc.getLength();   // suffix invariant: the open segment always ends the document
        close();
        if (source.isBlank() || from >= end) {
            return null;
        }
        SimpleAttributeSet tag = new SimpleAttributeSet();
        tag.addAttribute(SOURCE_MD, source);
        doc.setCharacterAttributes(from, end - from, tag, false);
        return source;
    }

    /** The original Markdown source of the closed message rendered at {@code pos}, or {@code null}. */
    public static String sourceAt(StyledDocument doc, int pos) {
        if (pos < 0 || pos >= doc.getLength()) {
            return null;
        }
        Object source = doc.getCharacterElement(pos).getAttributes().getAttribute(SOURCE_MD);
        return source instanceof String s ? s : null;
    }

    private void resetFrozenToFullTail() {
        List<ChatMarkdown.Run> combined = new ArrayList<>(frozenRuns.size() + tailRuns.size());
        combined.addAll(frozenRuns);
        combined.addAll(tailRuns);
        frozenRuns.clear();
        tailRuns = combined;
        frozenSourceEnd = 0;
        frozenDocEnd = 0;
        pendingBlockSeparator = false;
    }

    private static ChatMarkdown.Run separatorRun(int baseFontSize, ChatMarkdown.Palette palette) {
        SimpleAttributeSet sepAttrs = new SimpleAttributeSet();
        StyleConstants.setFontSize(sepAttrs, baseFontSize);
        StyleConstants.setForeground(sepAttrs, palette.text());
        return new ChatMarkdown.Run("\n\n", sepAttrs);
    }

    private boolean applyRuns(StyledDocument doc, int baseOffset,
            List<ChatMarkdown.Run> previous, List<ChatMarkdown.Run> next) {
        int prevRunIdx = 0;
        int prevCharIdx = 0;
        int nextRunIdx = 0;
        int nextCharIdx = 0;
        int prefixChars = 0;

        while (prevRunIdx < previous.size() && nextRunIdx < next.size()) {
            ChatMarkdown.Run prevRun = previous.get(prevRunIdx);
            ChatMarkdown.Run nextRun = next.get(nextRunIdx);
            Object prevTable = prevRun.attributes().getAttribute(ChatMarkdown.TABLE_MODEL);
            Object nextTable = nextRun.attributes().getAttribute(ChatMarkdown.TABLE_MODEL);
            if (prevTable != null || nextTable != null) {
                if (prevCharIdx == 0 && nextCharIdx == 0
                        && prevTable != null && Objects.equals(prevTable, nextTable)) {
                    next.set(nextRunIdx, prevRun);
                    prefixChars += prevRun.text().length();
                    prevRunIdx++;
                    nextRunIdx++;
                    continue;
                }
                break;
            }
            if (!prevRun.attributes().equals(nextRun.attributes())) {
                break;
            }
            String pt = prevRun.text();
            String nt = nextRun.text();
            int avail = Math.min(pt.length() - prevCharIdx, nt.length() - nextCharIdx);
            int matched = 0;
            while (matched < avail && pt.charAt(prevCharIdx + matched) == nt.charAt(nextCharIdx + matched)) {
                matched++;
            }
            prefixChars += matched;
            prevCharIdx += matched;
            nextCharIdx += matched;
            if (matched < avail) {
                break;
            }
            if (prevCharIdx == pt.length()) {
                prevRunIdx++;
                prevCharIdx = 0;
            }
            if (nextCharIdx == nt.length()) {
                nextRunIdx++;
                nextCharIdx = 0;
            }
        }

        int removeFrom = baseOffset + prefixChars;
        try {
            if (doc.getLength() > removeFrom) {
                doc.remove(removeFrom, doc.getLength() - removeFrom);
            }
            for (int i = nextRunIdx; i < next.size(); i++) {
                ChatMarkdown.Run run = next.get(i);
                int offset = (i == nextRunIdx) ? nextCharIdx : 0;
                if (offset == 0) {
                    ChatMarkdown.Run materialized = materializeRun(run);
                    next.set(i, materialized);
                    doc.insertString(doc.getLength(), materialized.text(), materialized.attributes());
                } else if (offset < run.text().length()) {
                    doc.insertString(doc.getLength(), run.text().substring(offset), run.attributes());
                }
            }
            return true;
        } catch (BadLocationException ex) {
            return false;
        }
    }

    private ChatMarkdown.Run materializeRun(ChatMarkdown.Run run) {
        if (tableComponentFactory == null) {
            return run;
        }
        Object raw = run.attributes().getAttribute(ChatMarkdown.TABLE_MODEL);
        if (raw instanceof ChatMarkdown.TableModel model
                && javax.swing.text.StyleConstants.getComponent(run.attributes()) == null) {
            JComponent component = tableComponentFactory.apply(model);
            if (component != null) {
                SimpleAttributeSet attrs = new SimpleAttributeSet();
                attrs.addAttribute(ChatMarkdown.TABLE_MODEL, model);
                StyleConstants.setComponent(attrs, component);
                return new ChatMarkdown.Run(" ", attrs);
            }
        }
        return run;
    }

    private List<ChatMarkdown.Run> materializeRuns(List<ChatMarkdown.Run> runs) {
        if (tableComponentFactory == null || runs.isEmpty()) {
            return runs;
        }
        List<ChatMarkdown.Run> out = new ArrayList<>(runs.size());
        for (ChatMarkdown.Run run : runs) {
            Object raw = run.attributes().getAttribute(ChatMarkdown.TABLE_MODEL);
            if (raw instanceof ChatMarkdown.TableModel model) {
                JComponent component = tableComponentFactory.apply(model);
                if (component != null) {
                    SimpleAttributeSet attrs = new SimpleAttributeSet();
                    attrs.addAttribute(ChatMarkdown.TABLE_MODEL, model);
                    StyleConstants.setComponent(attrs, component);
                    out.add(new ChatMarkdown.Run(" ", attrs));
                    continue;
                }
            }
            out.add(run);
        }
        return out;
    }

    private static boolean runsEqual(ChatMarkdown.Run a, ChatMarkdown.Run b) {
        if (!a.text().equals(b.text())) {
            return false;
        }
        Object ta = a.attributes().getAttribute(ChatMarkdown.TABLE_MODEL);
        Object tb = b.attributes().getAttribute(ChatMarkdown.TABLE_MODEL);
        if (ta != null || tb != null) {
            return Objects.equals(ta, tb);
        }
        return a.attributes().equals(b.attributes());
    }

    private static int sumChars(List<ChatMarkdown.Run> runs) {
        int total = 0;
        for (ChatMarkdown.Run run : runs) {
            total += run.text().length();
        }
        return total;
    }

    /**
     * Finds the last safe top-level blank-line boundary after {@code from} that is outside any
     * fenced code block and not followed by a list/blockquote/indented/setext continuation.
     */
    static int findSafeFreezeEnd(String source, int from) {
        int len = source.length();
        if (from >= len) {
            return from;
        }
        boolean inFence = false;
        char fenceChar = 0;
        int fenceLen = 0;
        String htmlBlockEndTag = null;
        int lastSafeBoundary = from;
        boolean sawBlankAfterContent = false;
        boolean hasContentSinceFrom = false;
        int blankLineEnd = -1;

        int pos = from;
        while (pos < len) {
            int lineEnd = source.indexOf('\n', pos);
            int nextPos = lineEnd < 0 ? len : lineEnd + 1;
            String line = source.substring(pos, lineEnd < 0 ? len : lineEnd);
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }

            if (htmlBlockEndTag != null) {
                if (closesHtmlBlock(line, htmlBlockEndTag)) {
                    htmlBlockEndTag = null;
                }
            } else if (!inFence) {
                FenceOpening open = parseFenceOpening(line);
                String htmlEnd = open == null ? parseHtmlBlockEndCondition(line) : null;
                if (open != null) {
                    if (sawBlankAfterContent && !startsContinuationOrSetext(line)) {
                        lastSafeBoundary = blankLineEnd;
                    }
                    sawBlankAfterContent = false;
                    hasContentSinceFrom = true;
                    inFence = true;
                    fenceChar = open.marker;
                    fenceLen = open.length;
                } else if (htmlEnd != null) {
                    if (sawBlankAfterContent && !startsContinuationOrSetext(line)) {
                        lastSafeBoundary = blankLineEnd;
                    }
                    sawBlankAfterContent = false;
                    hasContentSinceFrom = true;
                    if (!closesHtmlBlock(line, htmlEnd)) {
                        htmlBlockEndTag = htmlEnd;
                    }
                } else if (line.trim().isEmpty()) {
                    if (hasContentSinceFrom) {
                        sawBlankAfterContent = true;
                        blankLineEnd = nextPos;
                    }
                } else {
                    if (sawBlankAfterContent && !startsContinuationOrSetext(line)) {
                        lastSafeBoundary = blankLineEnd;
                    }
                    sawBlankAfterContent = false;
                    hasContentSinceFrom = true;
                }
            } else {
                if (isFenceClosing(line, fenceChar, fenceLen)) {
                    inFence = false;
                }
            }
            pos = nextPos;
        }
        return lastSafeBoundary;
    }

    private record FenceOpening(char marker, int length) {}

    private static FenceOpening parseFenceOpening(String line) {
        int indent = leadingSpaces(line);
        if (indent > 3 || indent >= line.length()) {
            return null;
        }
        char ch = line.charAt(indent);
        if (ch != '`' && ch != '~') {
            return null;
        }
        int i = indent;
        while (i < line.length() && line.charAt(i) == ch) {
            i++;
        }
        int runLen = i - indent;
        if (runLen < 3) {
            return null;
        }
        if (ch == '`' && line.indexOf('`', i) >= 0) {
            return null;
        }
        return new FenceOpening(ch, runLen);
    }

    private static boolean isFenceClosing(String line, char fenceChar, int minLen) {
        int indent = leadingSpaces(line);
        if (indent > 3 || indent >= line.length()) {
            return false;
        }
        int i = indent;
        while (i < line.length() && line.charAt(i) == fenceChar) {
            i++;
        }
        if (i - indent < minLen) {
            return false;
        }
        return line.substring(i).trim().isEmpty();
    }

    private static int leadingSpaces(String line) {
        int count = 0;
        while (count < line.length() && line.charAt(count) == ' ') {
            count++;
        }
        return count;
    }

    private static boolean startsContinuationOrSetext(String line) {
        if (line.isEmpty()) {
            return false;
        }
        char first = line.charAt(0);
        if (first == ' ' || first == '\t' || first == '-' || first == '*'
                || first == '+' || first == '>' || first == '=' || first == '[') {
            return true;
        }
        int i = 0;
        while (i < line.length() && Character.isDigit(line.charAt(i))) {
            i++;
        }
        return i > 0 && i < line.length() && (line.charAt(i) == '.' || line.charAt(i) == ')');
    }

    private static String parseHtmlBlockEndCondition(String line) {
        int indent = leadingSpaces(line);
        if (indent > 3 || indent >= line.length() || line.charAt(indent) != '<') {
            return null;
        }
        String rest = line.substring(indent);
        String lower = rest.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("<!--")) {
            return "-->";
        }
        if (lower.startsWith("<?")) {
            return "?>";
        }
        if (rest.startsWith("<![CDATA[")) {
            return "]]>";
        }
        if (rest.length() >= 3 && rest.charAt(1) == '!' && Character.isLetter(rest.charAt(2))) {
            return ">";
        }
        for (String tag : new String[] {"pre", "script", "style", "textarea"}) {
            if (lower.startsWith("<" + tag)) {
                int after = 1 + tag.length();
                if (after == lower.length()
                        || Character.isWhitespace(lower.charAt(after))
                        || lower.charAt(after) == '>') {
                    return "</" + tag + ">";
                }
            }
        }
        return null;
    }

    private static boolean closesHtmlBlock(String line, String endCondition) {
        if (endCondition.startsWith("</")) {
            return line.toLowerCase(java.util.Locale.ROOT).contains(endCondition);
        }
        return line.contains(endCondition);
    }
}
