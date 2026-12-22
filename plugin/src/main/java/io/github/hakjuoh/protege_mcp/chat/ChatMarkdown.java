package io.github.hakjuoh.protege_mcp.chat;

import java.awt.Color;
import java.awt.Font;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

import javax.swing.text.AttributeSet;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;

import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableBody;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.Code;
import org.commonmark.node.Emphasis;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.node.ThematicBreak;
import org.commonmark.parser.Parser;

/**
 * Pure Markdown-to-styled-runs renderer for the chat transcript, split out of ChatView (a Swing
 * component) so it can be unit-tested headless. Assistant replies arrive as Markdown; this class
 * parses them with commonmark-java and walks the AST into a flat list of {@link Run}s (text +
 * {@code javax.swing.text} attributes) that the view inserts into its {@code StyledDocument}.
 *
 * <p>Designed for streaming: the view re-renders the in-flight message from its accumulated source
 * on every flush tick, so this must tolerate partial Markdown (an unclosed {@code **} renders as
 * literal text until the closer arrives; an unclosed fence renders as a code block to end-of-input
 * — both fall out of re-parsing the whole buffer). A renderer failure must never lose the reply:
 * {@link #render} falls back to one plain-text run instead of throwing.
 *
 * <p>Mapping notes: soft line breaks render as real line breaks (chat transcripts read like
 * terminals, not justified prose); the last block has no trailing newline (mirrors how plain
 * chunks stream today, so the view's end-of-line bookkeeping is unchanged); tables render as
 * monospace columns padded with spaces (Swing text panes have no usable table layout); links are
 * styled and carry {@link #LINK_URL} only for http(s) destinations, so nothing else ever becomes
 * clickable.
 */
public final class ChatMarkdown {

    /** Character-attribute key whose value is the clickable http(s) URL of a rendered link run. */
    public static final String LINK_URL = "io.github.hakjuoh.protege_mcp.chat.link-url";

    /** Character-attribute key whose value is the structured {@link TableModel} of a table run. */
    public static final String TABLE_MODEL = "io.github.hakjuoh.protege_mcp.chat.table-model";

    /** Column alignment for a Markdown table. */
    public enum TableAlignment {
        LEFT, CENTER, RIGHT
    }

    /** Structured representation of a Markdown table preserving styled inline cell runs. */
    public record TableModel(
            List<List<List<Run>>> headerRows,
            List<List<List<Run>>> bodyRows,
            List<TableAlignment> alignments,
            int baseFontSize,
            Palette palette) {
    }

    /** One styled slice of rendered output, in document order. */
    public record Run(String text, AttributeSet attributes) {
    }

    /** Theme-aware color palette for rendered Markdown. */
    public record Palette(Color text, Color quote, Color link, Color rule, Color codeBackground) {
        public static Palette light() {
            return new Palette(
                    Color.BLACK,
                    new Color(0x555555),
                    new Color(0x0B57D0),
                    new Color(0xAAAAAA),
                    new Color(0xF2F2F2));
        }

        public static Palette dark() {
            return new Palette(
                    new Color(0xE6E9EF),
                    new Color(0xA8B3C2),
                    new Color(0x7AB7FF),
                    new Color(0x5F6975),
                    new Color(0x2B3038));
        }

        public static boolean isDark(Color background) {
            return background != null && relativeLuminance(background) < 0.25;
        }

        public static Palette forBackground(Color background, Color foreground) {
            Palette base = isDark(background) ? dark() : light();
            if (foreground != null && (background == null || contrastRatio(foreground, background) >= 4.5)) {
                return new Palette(foreground, base.quote(), base.link(), base.rule(), base.codeBackground());
            }
            return base;
        }

        public static double relativeLuminance(Color c) {
            double r = linearize(c.getRed() / 255.0);
            double g = linearize(c.getGreen() / 255.0);
            double b = linearize(c.getBlue() / 255.0);
            return 0.2126 * r + 0.7152 * g + 0.0722 * b;
        }

        public static double contrastRatio(Color a, Color b) {
            double l1 = relativeLuminance(a);
            double l2 = relativeLuminance(b);
            double lighter = Math.max(l1, l2);
            double darker = Math.min(l1, l2);
            return (lighter + 0.05) / (darker + 0.05);
        }

        private static double linearize(double channel) {
            return channel <= 0.03928 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
        }
    }

    private static final String QUOTE_PREFIX = "│ ";      // │
    private static final String BULLET = "• ";            // •
    private static final int RULE_WIDTH = 24;                  // ─ repeated

    /** Nesting cap for the recursive walk. Model output is untrusted, and a few KB of repeated
     *  {@code >} or {@code -} markers nest thousands of levels deep — enough to overflow the EDT
     *  stack. Past the cap the subtree renders as flattened plain text (collected iteratively). */
    private static final int MAX_DEPTH = 80;

    /** Parser instances are immutable and safe to share; tables come from the GFM extension. */
    private static final Parser PARSER = Parser.builder()
            .extensions(List.of(TablesExtension.create()))
            .build();

    private ChatMarkdown() {
    }

    /**
     * Renders {@code markdown} into styled runs whose font sizes are derived from
     * {@code baseFontSize} (headings scale up from it). Never throws; a parser/renderer failure
     * falls back to the raw text as a single plain run.
     */
    public static List<Run> render(String markdown, int baseFontSize) {
        return render(markdown, baseFontSize, Palette.light());
    }

    /**
     * Renders {@code markdown} into styled runs using {@code palette} and font sizes derived from
     * {@code baseFontSize}. Never throws; a parser/renderer failure falls back to raw text.
     */
    public static List<Run> render(String markdown, int baseFontSize, Palette palette) {
        if (markdown == null || markdown.isEmpty()) {
            return List.of();
        }
        Palette resolved = palette == null ? Palette.light() : palette;
        try {
            Emitter out = new Emitter(resolved);
            blocks(out, PARSER.parse(markdown), "", Style.base(baseFontSize), true, 0);
            return out.finish();
        } catch (RuntimeException | StackOverflowError ex) {
            // StackOverflowError too: MAX_DEPTH bounds our own walk, but the parser itself is not
            // ours to bound, and "never lose the reply" must hold for whatever the model sends.
            return List.of(new Run(markdown, attrs(Style.base(baseFontSize), resolved)));
        }
    }

    // ------------------------------------------------------------------ block-level walk

    /**
     * Renders {@code parent}'s child blocks, separated by a blank line ({@code blank}) or a plain
     * line break. Every generated newline is followed by {@code indent} so nested content (list
     * bodies, quoted blocks) stays visually aligned on subsequent lines.
     */
    private static void blocks(Emitter out, Node parent, String indent, Style st, boolean blank,
            int depth) {
        if (depth > MAX_DEPTH) {
            out.emit(plainText(parent), out.attrs(st));
            return;
        }
        boolean first = true;
        for (Node n = parent.getFirstChild(); n != null; n = n.getNext()) {
            if (n instanceof LinkReferenceDefinition) {
                continue;   // definitions are invisible; the links that use them render inline
            }
            if (!first) {
                out.emit(blank ? "\n" + indent + "\n" + indent : "\n" + indent, out.attrs(st));
            }
            block(out, n, indent, st, depth);
            first = false;
        }
    }

    private static void block(Emitter out, Node n, String indent, Style st, int depth) {
        if (n instanceof Paragraph) {
            inlines(out, n, indent, st, depth + 1);
        } else if (n instanceof Heading h) {
            inlines(out, h, indent, st.heading(headingSizeDelta(h.getLevel())), depth + 1);
        } else if (n instanceof FencedCodeBlock f) {
            codeBlock(out, f.getLiteral(), indent, st);
        } else if (n instanceof IndentedCodeBlock i) {
            codeBlock(out, i.getLiteral(), indent, st);
        } else if (n instanceof BulletList || n instanceof OrderedList) {
            list(out, n, indent, st, depth);
        } else if (n instanceof BlockQuote) {
            out.emit(QUOTE_PREFIX, out.attrs(st.quoted()));
            blocks(out, n, indent + QUOTE_PREFIX, st.quoted(), true, depth + 1);
        } else if (n instanceof ThematicBreak) {
            SimpleAttributeSet a = out.attrs(st);
            StyleConstants.setForeground(a, out.palette.rule());
            out.emit("─".repeat(RULE_WIDTH), a);
        } else if (n instanceof TableBlock t) {
            table(out, t, indent, st, depth);
        } else if (n instanceof HtmlBlock hb) {
            String literal = stripTrailingNewline(hb.getLiteral() == null ? "" : hb.getLiteral());
            out.emit(literal.replace("\n", "\n" + indent), out.attrs(st));
        } else {
            blocks(out, n, indent, st, true, depth + 1);   // unknown block: render children as best effort
        }
    }

    private static int headingSizeDelta(int level) {
        switch (level) {
            case 1: return 6;
            case 2: return 4;
            case 3: return 2;
            default: return 0;                  // h4-h6: bold only
        }
    }

    private static void codeBlock(Emitter out, String literal, String indent, Style st) {
        String body = stripTrailingNewline(literal == null ? "" : literal);
        if (body.isEmpty()) {
            return;                             // e.g. a just-opened streaming fence: nothing to show yet
        }
        out.emit(body.replace("\n", "\n" + indent), out.attrs(st.coded()));
    }

    private static void list(Emitter out, Node listNode, String indent, Style st, int depth) {
        int number = -1;
        if (listNode instanceof OrderedList ol) {
            number = ol.getMarkerStartNumber() != null ? ol.getMarkerStartNumber() : 1;
        }
        boolean first = true;
        for (Node item = listNode.getFirstChild(); item != null; item = item.getNext()) {
            if (!first) {
                out.emit("\n" + indent, out.attrs(st));
            }
            String marker = number >= 0 ? (number++) + ". " : BULLET;
            out.emit(marker, out.attrs(st));
            // The item body hangs under its marker; loose and tight lists both render compactly
            // (single line breaks) — blank lines between items read as noise in a transcript.
            blocks(out, item, indent + " ".repeat(marker.length()), st, false, depth + 1);
            first = false;
        }
    }

    // ------------------------------------------------------------------ tables (monospace columns)

    private static void table(Emitter out, TableBlock tableNode, String indent, Style st, int depth) {
        List<List<String>> head = new ArrayList<>();
        List<List<String>> body = new ArrayList<>();
        List<List<List<Run>>> headRuns = new ArrayList<>();
        List<List<List<Run>>> bodyRuns = new ArrayList<>();
        List<TableCell.Alignment> aligns = new ArrayList<>();
        for (Node section = tableNode.getFirstChild(); section != null; section = section.getNext()) {
            boolean isHead = section instanceof TableHead;
            if (!isHead && !(section instanceof TableBody)) {
                continue;
            }
            for (Node row = section.getFirstChild(); row != null; row = row.getNext()) {
                if (!(row instanceof TableRow)) {
                    continue;
                }
                List<String> cells = new ArrayList<>();
                List<List<Run>> cellRuns = new ArrayList<>();
                Style cellStyle = isHead ? st.bolded() : st;
                for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNext()) {
                    if (cell instanceof TableCell tc) {
                        cells.add(plainText(tc));
                        Emitter cellEmitter = new Emitter(out.palette);
                        inlines(cellEmitter, tc, "", cellStyle, depth + 1);
                        cellRuns.add(List.copyOf(cellEmitter.finish()));
                        if (isHead && aligns.size() < cells.size()) {
                            aligns.add(tc.getAlignment());
                        }
                    }
                }
                (isHead ? head : body).add(cells);
                (isHead ? headRuns : bodyRuns).add(List.copyOf(cellRuns));
            }
        }
        int cols = 0;
        for (List<String> row : head) {
            cols = Math.max(cols, row.size());
        }
        for (List<String> row : body) {
            cols = Math.max(cols, row.size());
        }
        if (cols == 0) {
            return;
        }
        int[] width = new int[cols];
        for (int c = 0; c < cols; c++) {
            width[c] = 1;
        }
        for (List<String> row : head) {
            for (int c = 0; c < row.size(); c++) {
                width[c] = Math.max(width[c], displayWidth(row.get(c)));
            }
        }
        for (List<String> row : body) {
            for (int c = 0; c < row.size(); c++) {
                width[c] = Math.max(width[c], displayWidth(row.get(c)));
            }
        }

        List<String> lines = new ArrayList<>();
        for (List<String> row : head) {
            lines.add(tableLine(row, width, aligns));
        }
        if (!head.isEmpty()) {
            StringBuilder dash = new StringBuilder();
            for (int c = 0; c < cols; c++) {
                if (c > 0) {
                    dash.append("  ");
                }
                dash.append("─".repeat(width[c]));
            }
            lines.add(dash.toString());
        }
        for (List<String> row : body) {
            lines.add(tableLine(row, width, aligns));
        }

        List<TableAlignment> modelAlignments = new ArrayList<>(cols);
        for (int c = 0; c < cols; c++) {
            TableCell.Alignment a = c < aligns.size() ? aligns.get(c) : null;
            modelAlignments.add(toTableAlignment(a));
        }
        TableModel model = new TableModel(
                List.copyOf(headRuns),
                List.copyOf(bodyRuns),
                List.copyOf(modelAlignments),
                st.size(),
                out.palette);
        SimpleAttributeSet tableAttrs = out.attrs(st.monoed());
        tableAttrs.addAttribute(TABLE_MODEL, model);
        out.emit(String.join("\n" + indent, lines), tableAttrs);
    }

    private static TableAlignment toTableAlignment(TableCell.Alignment alignment) {
        if (alignment == TableCell.Alignment.RIGHT) {
            return TableAlignment.RIGHT;
        }
        if (alignment == TableCell.Alignment.CENTER) {
            return TableAlignment.CENTER;
        }
        return TableAlignment.LEFT;
    }

    static int displayWidth(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int width = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            if (type == Character.NON_SPACING_MARK
                    || type == Character.ENCLOSING_MARK
                    || type == Character.FORMAT) {
                continue;
            }
            width += isWideCodePoint(cp) ? 2 : 1;
        }
        return width;
    }

    private static boolean isWideCodePoint(int cp) {
        if (cp >= 0x1100 && cp <= 0x115F) {
            return true;
        }
        if (cp == 0x2329 || cp == 0x232A) {
            return true;
        }
        if (cp >= 0x2E80 && cp <= 0xA4CF && cp != 0x303F) {
            return true;
        }
        if (cp >= 0xAC00 && cp <= 0xD7A3) {
            return true;
        }
        if (cp >= 0xF900 && cp <= 0xFAFF) {
            return true;
        }
        if (cp >= 0xFE10 && cp <= 0xFE19) {
            return true;
        }
        if (cp >= 0xFE30 && cp <= 0xFE6F) {
            return true;
        }
        if (cp >= 0xFF00 && cp <= 0xFF60) {
            return true;
        }
        if (cp >= 0xFFE0 && cp <= 0xFFE6) {
            return true;
        }
        return cp >= 0x1F300 && cp <= 0x1FAFF || cp >= 0x20000 && cp <= 0x3FFFD;
    }

    private static String tableLine(List<String> row, int[] width, List<TableCell.Alignment> aligns) {
        StringBuilder line = new StringBuilder();
        for (int c = 0; c < width.length; c++) {
            if (c > 0) {
                line.append("  ");
            }
            String cell = c < row.size() ? row.get(c) : "";
            TableCell.Alignment align = c < aligns.size() ? aligns.get(c) : null;
            line.append(pad(cell, width[c], align));
        }
        // Trailing pad spaces on the last column are invisible noise (and would be copied).
        int end = line.length();
        while (end > 0 && line.charAt(end - 1) == ' ') {
            end--;
        }
        return line.substring(0, end);
    }

    private static String pad(String cell, int width, TableCell.Alignment align) {
        int gap = width - displayWidth(cell);
        if (gap <= 0) {
            return cell;
        }
        if (align == TableCell.Alignment.RIGHT) {
            return " ".repeat(gap) + cell;
        }
        if (align == TableCell.Alignment.CENTER) {
            return " ".repeat(gap / 2) + cell + " ".repeat(gap - gap / 2);
        }
        return cell + " ".repeat(gap);
    }

    // ------------------------------------------------------------------ inline-level walk

    private static void inlines(Emitter out, Node parent, String indent, Style st, int depth) {
        if (depth > MAX_DEPTH) {
            out.emit(plainText(parent), out.attrs(st));
            return;
        }
        for (Node n = parent.getFirstChild(); n != null; n = n.getNext()) {
            inline(out, n, indent, st, depth);
        }
    }

    private static void inline(Emitter out, Node n, String indent, Style st, int depth) {
        if (n instanceof Text t) {
            out.emit(t.getLiteral(), out.attrs(st));
        } else if (n instanceof StrongEmphasis) {
            inlines(out, n, indent, st.bolded(), depth + 1);
        } else if (n instanceof Emphasis) {
            inlines(out, n, indent, st.italicized(), depth + 1);
        } else if (n instanceof Code c) {
            out.emit(c.getLiteral(), out.attrs(st.coded()));
        } else if (n instanceof SoftLineBreak || n instanceof HardLineBreak) {
            out.emit("\n" + indent, out.attrs(st));
        } else if (n instanceof Link l) {
            String url = clickableUrl(l.getDestination());
            if (url == null) {
                inlines(out, l, indent, st, depth + 1);   // non-http(s): text only, never clickable
            } else if (l.getFirstChild() == null) {
                out.emit(url, out.attrs(st.linked(url)));
            } else {
                inlines(out, l, indent, st.linked(url), depth + 1);
            }
        } else if (n instanceof Image img) {
            String alt = plainText(img);
            out.emit(alt.isEmpty() ? "[image]" : alt, out.attrs(st.italicized()));
        } else if (n instanceof HtmlInline h) {
            out.emit(h.getLiteral(), out.attrs(st));
        } else {
            inlines(out, n, indent, st, depth + 1);   // unknown inline: render children as best effort
        }
    }

    /**
     * The destination if it is an allowed clickable scheme ({@code http(s)://} or internal
     * {@code protege://focus?...}), else null.
     */
    private static String clickableUrl(String destination) {
        if (destination == null) {
            return null;
        }
        String lower = destination.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || ProtegeFocusLinks.isFocusUrl(destination)) {
            return destination;
        }
        return null;
    }

    /**
     * The concatenated literal text under {@code parent}, breaks collapsed to spaces. Iterative
     * (explicit stack) on purpose: this is also the beyond-MAX_DEPTH degradation path, where the
     * subtree is exactly the pathologically deep one.
     */
    private static String plainText(Node parent) {
        StringBuilder sb = new StringBuilder();
        Deque<Node> stack = new ArrayDeque<>();
        pushChildrenReversed(parent, stack);
        while (!stack.isEmpty()) {
            Node n = stack.pop();
            if (n instanceof Text t) {
                sb.append(t.getLiteral());
            } else if (n instanceof Code c) {
                sb.append(c.getLiteral());
            } else if (n instanceof HtmlInline h) {
                sb.append(h.getLiteral());
            } else if (n instanceof SoftLineBreak || n instanceof HardLineBreak) {
                sb.append(' ');
            } else {
                pushChildrenReversed(n, stack);
            }
        }
        return sb.toString();
    }

    /** Pushes children so the stack pops them in document order. */
    private static void pushChildrenReversed(Node parent, Deque<Node> stack) {
        for (Node child = parent.getLastChild(); child != null; child = child.getPrevious()) {
            stack.push(child);
        }
    }

    private static String stripTrailingNewline(String s) {
        return s.endsWith("\n") ? s.substring(0, s.length() - 1) : s;
    }

    // ------------------------------------------------------------------ styles

    /** Immutable inline-style context threaded through the walk; each flag maps to attributes. */
    private record Style(int size, boolean bold, boolean italic, boolean code, boolean mono,
            boolean quote, String link) {

        static Style base(int size) {
            return new Style(size, false, false, false, false, false, null);
        }

        Style bolded() {
            return new Style(size, true, italic, code, mono, quote, link);
        }

        Style italicized() {
            return new Style(size, bold, true, code, mono, quote, link);
        }

        Style coded() {
            return new Style(size, bold, italic, true, mono, quote, link);
        }

        Style monoed() {
            return new Style(size, bold, italic, code, true, quote, link);
        }

        Style quoted() {
            return new Style(size, bold, italic, code, mono, true, link);
        }

        Style linked(String url) {
            return new Style(size, bold, italic, code, mono, quote, url);
        }

        Style heading(int sizeDelta) {
            return new Style(size + sizeDelta, true, italic, code, mono, quote, link);
        }
    }

    private static SimpleAttributeSet attrs(Style st, Palette palette) {
        SimpleAttributeSet a = new SimpleAttributeSet();
        StyleConstants.setFontSize(a, st.size());
        StyleConstants.setForeground(a,
                st.link() != null ? palette.link() : st.quote() ? palette.quote() : palette.text());
        if (st.bold()) {
            StyleConstants.setBold(a, true);
        }
        if (st.italic()) {
            StyleConstants.setItalic(a, true);
        }
        if (st.code() || st.mono()) {
            StyleConstants.setFontFamily(a, Font.MONOSPACED);
        }
        if (st.code()) {
            StyleConstants.setBackground(a, palette.codeBackground());
        }
        if (st.link() != null) {
            StyleConstants.setUnderline(a, true);
            a.addAttribute(LINK_URL, st.link());
        }
        return a;
    }

    // ------------------------------------------------------------------ run assembly

    /** Collects emitted text, coalescing adjacent slices whose attributes are equal. */
    private static final class Emitter {

        final Palette palette;
        private final List<Run> runs = new ArrayList<>();
        private StringBuilder pending;
        private AttributeSet pendingAttrs;

        Emitter(Palette palette) {
            this.palette = palette;
        }

        SimpleAttributeSet attrs(Style st) {
            return ChatMarkdown.attrs(st, palette);
        }

        void emit(String text, AttributeSet attributes) {
            if (text == null || text.isEmpty()) {
                return;
            }
            if (pending != null && pendingAttrs.equals(attributes)) {
                pending.append(text);
                return;
            }
            flush();
            pending = new StringBuilder(text);
            pendingAttrs = attributes;
        }

        private void flush() {
            if (pending != null) {
                runs.add(new Run(pending.toString(), pendingAttrs));
                pending = null;
                pendingAttrs = null;
            }
        }

        List<Run> finish() {
            flush();
            return runs;
        }
    }
}
