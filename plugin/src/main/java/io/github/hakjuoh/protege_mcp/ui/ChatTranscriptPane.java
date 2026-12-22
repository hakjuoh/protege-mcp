package io.github.hakjuoh.protege_mcp.ui;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.awt.datatransfer.StringSelection;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultCaret;
import javax.swing.text.Element;
import javax.swing.text.Position;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import io.github.hakjuoh.protege_mcp.chat.AssistantSegment;
import io.github.hakjuoh.protege_mcp.chat.ChatMarkdown;
import io.github.hakjuoh.protege_mcp.chat.ProtegeFocusLinks;
import io.github.hakjuoh.protege_mcp.chat.ToolActivity;
import io.github.hakjuoh.protege_mcp.chat.TranscriptMessageSpacing;

/**
 * Owns the chat transcript's document state and interactions.
 *
 * <p>All methods that mutate the document are EDT-only. Assistant replies are accumulated as
 * Markdown and re-rendered in place while streaming. Plain transcript events retain their visual
 * message boundaries without changing renderer-owned Markdown paragraph attributes.
 */
final class ChatTranscriptPane extends JTextPane {

    private static final long serialVersionUID = 1L;
    private static final boolean IS_MAC =
            System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("mac");
    private static final String TOOL_TOGGLE = "io.github.hakjuoh.protege_mcp.chat.tool-toggle";

    enum Kind { USER, ASSISTANT_START, ASSISTANT, TOOL, THINKING, ERROR, SYSTEM }

    private record MessageMargins(float above, float below) { }

    static final class ToolToggleEntry {
        final ToolActivity activity;
        final Position headerStart;
        final Position headerNewline;
        boolean expanded;
        int detailLength;
        boolean hasSavedFollowingMargins;
        float savedFollowingSpaceAbove;
        float savedFollowingSpaceBelow;

        ToolToggleEntry(ToolActivity activity, Position headerStart, Position headerNewline) {
            this.activity = activity;
            this.headerStart = headerStart;
            this.headerNewline = headerNewline;
        }
    }

    private final BooleanSupplier turnActive;
    private final AssistantSegment assistantSegment = new AssistantSegment();
    private Consumer<String> protegeLinkHandler;

    private boolean atLineStart = true;
    private Kind lastRenderedKind;
    private int thinkingBlockStart = -1;
    private int thinkingBlockEnd = -1;
    private float thinkingBlockSpaceAbove = -1F;
    private Point mousePressedPoint;
    private boolean scrollPending;

    ChatTranscriptPane(BooleanSupplier turnActive) {
        this.turnActive = Objects.requireNonNull(turnActive);
        setEditable(false);
        if (getCaret() instanceof DefaultCaret caret) {
            caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        }
        getAccessibleContext().setAccessibleName("Conversation transcript");
        assistantSegment.setTableComponentFactory(this::buildTableComponent);
        installLinkHandlers();
        installContextMenu();
    }

    void setEntityLinkPreprocessor(UnaryOperator<String> preprocessor) {
        assistantSegment.setMarkdownPreprocessor(preprocessor);
    }

    void setProtegeLinkHandler(Consumer<String> handler) {
        this.protegeLinkHandler = handler;
    }

    boolean isAtLineStart() {
        return atLineStart;
    }

    /** Clears the document and every offset or boundary derived from it. */
    void resetTranscript() {
        setText("");
        assistantSegment.close();
        atLineStart = true;
        lastRenderedKind = null;
        resetThinkingBlock();
        setCaretPosition(0);
        scrollToTop();
    }

    void append(Kind kind, String text) {
        if (kind == Kind.ASSISTANT_START) {
            startAssistantMessage();
            return;
        }
        if (text == null || text.isEmpty()) {
            return;
        }
        if (kind == Kind.ASSISTANT) {
            appendAssistant(text);
            return;
        }
        if (kind != Kind.THINKING) {
            text = normalizeLeadingBoundaryBreaks(text, atLineStart);
            if (text.isEmpty()) {
                return;
            }
        }
        boolean continuingThinking = kind == Kind.THINKING
                && lastRenderedKind == Kind.THINKING && thinkingBlockSpaceAbove >= 0F;
        if (!continuingThinking) {
            resetThinkingBlock();
        }
        closeAssistantSegment(false);
        if (needsTranscriptLineBreak(kind, text)) {
            text = "\n" + text;
        }
        boolean followBottom = kind == Kind.USER || isNearBottom();
        StyledDocument doc = getStyledDocument();
        int insertionStart = doc.getLength();
        SimpleAttributeSet attributes = styleFor(kind, ChatPalette.forComponent(this));
        MessageMargins margins = plainMessageMargins();
        if (kind == Kind.THINKING) {
            if (!continuingThinking) {
                thinkingBlockSpaceAbove = margins.above();
            } else {
                margins = new MessageMargins(thinkingBlockSpaceAbove, margins.below());
            }
        }
        try {
            if (continuingThinking && thinkingBlockEnd > thinkingBlockStart) {
                TranscriptMessageSpacing.apply(doc, thinkingBlockStart, thinkingBlockEnd, 0F);
            }
            doc.insertString(insertionStart, text, attributes);
            int firstContent = firstContentOffset(text);
            int lastContent = lastContentOffset(text);
            if (kind == Kind.THINKING) {
                if (firstContent < lastContent) {
                    if (thinkingBlockStart < 0) {
                        thinkingBlockStart = insertionStart + firstContent;
                    }
                    thinkingBlockEnd = insertionStart + lastContent;
                }
                if (thinkingBlockEnd > thinkingBlockStart) {
                    TranscriptMessageSpacing.apply(doc, thinkingBlockStart,
                            thinkingBlockEnd, margins.above(), margins.below());
                }
            } else if (firstContent < lastContent) {
                TranscriptMessageSpacing.apply(doc, insertionStart + firstContent,
                        insertionStart + lastContent, margins.above(), margins.below());
            }
        } catch (BadLocationException ignored) {
            return;
        }
        atLineStart = text.endsWith("\n");
        lastRenderedKind = kind;
        if (followBottom) {
            scrollToBottom();
        }
    }

    /**
     * Appends a structured tool-activity row as native styled text (2-space indent, concise header
     * with status badge only, drag-selectable and copyable). Clicking the row expands or collapses
     * its redacted Input/Result and bottom status bar inline as plain document text so parent
     * scrolling is never interrupted.
     */
    void appendToolActivity(ToolActivity activity) {
        if (activity == null) {
            return;
        }
        if (!activity.hasDetails()) {
            append(activity.status() == ToolActivity.Status.FAILED ? Kind.ERROR : Kind.TOOL,
                    "  ⚙ " + activity.headerSummary() + "\n");
            return;
        }
        resetThinkingBlock();
        closeAssistantSegment(false);
        boolean followBottom = isNearBottom();
        StyledDocument doc = getStyledDocument();
        ChatPalette palette = ChatPalette.forComponent(this);
        SimpleAttributeSet attrs = styleFor(
                activity.status() == ToolActivity.Status.FAILED ? Kind.ERROR : Kind.TOOL,
                palette);
        try {
            if (!atLineStart) {
                doc.insertString(doc.getLength(), "\n", null);
            }
            int headerStartOffset = doc.getLength();
            String headerText = "  ▸ ⚙ " + activity.headerSummary() + "\n";
            doc.insertString(headerStartOffset, headerText, attrs);
            int newlineOffset = headerStartOffset + headerText.length() - 1;
            ToolToggleEntry entry = new ToolToggleEntry(
                    activity,
                    doc.createPosition(headerStartOffset),
                    doc.createPosition(newlineOffset));
            SimpleAttributeSet toggleAttr = new SimpleAttributeSet(attrs);
            toggleAttr.addAttribute(TOOL_TOGGLE, entry);
            // Tag the entire header line (excluding trailing newline) for reliable click targeting.
            doc.setCharacterAttributes(headerStartOffset, headerText.length() - 1, toggleAttr, false);
            MessageMargins margins = plainMessageMargins();
            TranscriptMessageSpacing.apply(doc, headerStartOffset, newlineOffset,
                    margins.above(), margins.below());
        } catch (BadLocationException ignored) {
            return;
        }
        atLineStart = true;
        lastRenderedKind = Kind.TOOL;
        if (followBottom) {
            scrollToBottom();
        }
    }

    boolean toggleToolDetails(ToolToggleEntry entry) {
        if (entry == null) {
            return false;
        }
        StyledDocument doc = getStyledDocument();
        ChatPalette palette = ChatPalette.forComponent(this);
        try {
            int arrowOffset = entry.headerStart.getOffset() + 2;
            int detailInsertAt = entry.headerNewline.getOffset() + 1;
            if (entry.expanded) {
                int removed = entry.detailLength;
                if (removed > 0 && detailInsertAt + removed <= doc.getLength()) {
                    doc.remove(detailInsertAt, removed);
                    shiftActiveOffsets(detailInsertAt, -removed);
                    // Removing a range ending with '\n' merges the removed block's tight
                    // paragraph attributes onto the surviving following paragraph; restore its
                    // exact pre-expansion margins so spacing never grows or collapses.
                    if (detailInsertAt < doc.getLength() && entry.hasSavedFollowingMargins) {
                        TranscriptMessageSpacing.apply(doc, detailInsertAt, detailInsertAt + 1,
                                entry.savedFollowingSpaceAbove, entry.savedFollowingSpaceBelow);
                    }
                }
                replaceToggleArrow(doc, arrowOffset, "▸", entry, palette);
                entry.detailLength = 0;
                entry.expanded = false;
                return false;
            }
            if (detailInsertAt < doc.getLength()) {
                javax.swing.text.AttributeSet nextPara =
                        doc.getParagraphElement(detailInsertAt).getAttributes();
                entry.savedFollowingSpaceAbove = StyleConstants.getSpaceAbove(nextPara);
                entry.savedFollowingSpaceBelow = StyleConstants.getSpaceBelow(nextPara);
                entry.hasSavedFollowingMargins = true;
            } else {
                entry.hasSavedFollowingMargins = false;
            }
            replaceToggleArrow(doc, arrowOffset, "▾", entry, palette);
            int inserted = insertExpandedToolDetails(doc, detailInsertAt, entry.activity, palette);
            shiftActiveOffsets(detailInsertAt, inserted);
            entry.detailLength = inserted;
            entry.expanded = true;
            return true;
        } catch (BadLocationException ignored) {
            return entry.expanded;
        }
    }

    private void shiftActiveOffsets(int editOffset, int delta) {
        if (delta == 0) {
            return;
        }
        if (assistantSegment.isOpen() && editOffset <= assistantSegment.startOffset()) {
            assistantSegment.shiftOffset(delta);
        }
        if (thinkingBlockStart >= 0 && editOffset <= thinkingBlockStart) {
            thinkingBlockStart = Math.max(0, thinkingBlockStart + delta);
            thinkingBlockEnd = Math.max(thinkingBlockStart, thinkingBlockEnd + delta);
        }
    }

    private void replaceToggleArrow(StyledDocument doc, int offset, String arrow,
            ToolToggleEntry entry, ChatPalette palette) throws BadLocationException {
        if (offset < 0 || offset >= doc.getLength()) {
            return;
        }
        SimpleAttributeSet attrs = styleFor(
                entry.activity.status() == ToolActivity.Status.FAILED ? Kind.ERROR : Kind.TOOL,
                palette);
        attrs.addAttribute(TOOL_TOGGLE, entry);
        doc.remove(offset, 1);
        doc.insertString(offset, arrow, attrs);
    }

    private int insertExpandedToolDetails(StyledDocument doc, int offset, ToolActivity activity,
            ChatPalette palette) throws BadLocationException {
        int pos = offset;
        String body = activity.formattedDetails();
        int monoSize = Math.max(11, transcriptFontSize() - 1);

        SimpleAttributeSet bodyStyle = new SimpleAttributeSet();
        StyleConstants.setFontFamily(bodyStyle, Font.MONOSPACED);
        StyleConstants.setFontSize(bodyStyle, monoSize);
        StyleConstants.setForeground(bodyStyle, palette.text);

        SimpleAttributeSet barStyle = new SimpleAttributeSet();
        StyleConstants.setFontFamily(barStyle, Font.MONOSPACED);
        StyleConstants.setFontSize(barStyle, Math.max(10, monoSize - 1));
        StyleConstants.setItalic(barStyle, true);
        StyleConstants.setForeground(barStyle,
                activity.status() == ToolActivity.Status.FAILED ? palette.error : palette.muted);

        int statusStart = pos;
        String statusLine = "    • " + activity.statusBarSummary() + "\n";
        doc.insertString(pos, statusLine, barStyle);
        pos += statusLine.length();

        if (!body.isEmpty()) {
            String indentedBody = indentBlock(body, "    ") + "\n";
            doc.insertString(pos, indentedBody, bodyStyle);
            pos += indentedBody.length();
        }

        // Keep consecutive detail lines tight (0 spacing), and restore bottom margin only on
        // the very last line of the expanded block so there is a clean gap before the next row.
        int inserted = pos - offset;
        SimpleAttributeSet tightParagraph = new SimpleAttributeSet();
        StyleConstants.setSpaceAbove(tightParagraph, 0F);
        StyleConstants.setSpaceBelow(tightParagraph, 0F);
        StyleConstants.setLineSpacing(tightParagraph, 0F);
        doc.setParagraphAttributes(statusStart, Math.max(1, inserted - 1), tightParagraph, false);

        int lastLineStart = Math.max(statusStart, pos - 2);
        MessageMargins margins = plainMessageMargins();
        SimpleAttributeSet lastLineParagraph = new SimpleAttributeSet(tightParagraph);
        StyleConstants.setSpaceBelow(lastLineParagraph, margins.below());
        doc.setParagraphAttributes(lastLineStart, 1, lastLineParagraph, false);

        return inserted;
    }

    private static String indentBlock(String text, String indent) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        return indent + normalized.replace("\n", "\n" + indent);
    }

    /** Ends the current assistant segment and optionally adds its copy-as-Markdown button. */
    String closeAssistantSegment(boolean offerCopy) {
        String source = assistantSegment.close(getStyledDocument());
        if (offerCopy && source != null) {
            insertCopyAffordance(source);
        }
        return source;
    }

    /**
     * Renders an interactive {@code ask_user_choice} question seamlessly as assistant prose and
     * adds a clean one-line bottom margin so there is breathing room before the picker or answer.
     */
    void appendChoiceQuestion(String question) {
        if (question == null || question.isBlank()) {
            return;
        }
        String normalized = question.stripTrailing() + "\n";
        appendAssistant(normalized);
        closeAssistantSegment(false);
        StyledDocument doc = getStyledDocument();
        int len = doc.getLength();
        if (len > 0) {
            int probe = len - 1;
            try {
                while (probe > 0 && doc.getText(probe, 1).equals("\n")) {
                    probe--;
                }
            } catch (BadLocationException ignored) {
                probe = Math.max(0, len - 1);
            }
            javax.swing.text.Element para = doc.getParagraphElement(probe);
            float existingAbove = StyleConstants.getSpaceAbove(para.getAttributes());
            Font font = getFont();
            int lineHeight = font == null ? 13 : getFontMetrics(font).getHeight();
            float targetBelow = Math.max(StyleConstants.getSpaceBelow(para.getAttributes()), lineHeight);
            TranscriptMessageSpacing.apply(doc, para.getStartOffset(),
                    Math.max(para.getStartOffset() + 1, para.getEndOffset() - 1),
                    existingAbove, targetBelow);
        }
        SwingUtilities.invokeLater(this::scrollToBottom);
    }

    /**
     * Appends the user's resolved {@code ask_user_choice} selection in {@link Kind#USER} style
     * directly below the question (reusing the question's one-line bottom margin and adding a
     * one-line bottom margin before the following tool row).
     */
    void appendChoiceAnswer(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        resetThinkingBlock();
        closeAssistantSegment(false);
        String line = text.endsWith("\n") ? text : text + "\n";
        if (!atLineStart) {
            line = "\n" + line;
        }
        StyledDocument doc = getStyledDocument();
        int insertionStart = doc.getLength();
        SimpleAttributeSet attributes = styleFor(Kind.USER, ChatPalette.forComponent(this));
        Font font = getFont();
        int lineHeight = font == null ? 13 : getFontMetrics(font).getHeight();
        try {
            doc.insertString(insertionStart, line, attributes);
            int firstContent = firstContentOffset(line);
            int lastContent = lastContentOffset(line);
            if (firstContent < lastContent) {
                TranscriptMessageSpacing.apply(doc, insertionStart + firstContent,
                        insertionStart + lastContent, 0F, lineHeight);
            }
        } catch (BadLocationException ignored) {
            return;
        }
        atLineStart = true;
        lastRenderedKind = Kind.USER;
        SwingUtilities.invokeLater(this::scrollToBottom);
    }

    private void startAssistantMessage() {
        StyledDocument doc = getStyledDocument();
        String previous = closeAssistantSegment(false);
        if (previous == null) {
            return;
        }
        boolean followBottom = isNearBottom();
        try {
            doc.insertString(doc.getLength(), atLineStart ? "\n" : "\n\n", null);
            atLineStart = true;
            if (followBottom) {
                scrollToBottom();
            }
        } catch (BadLocationException ignored) {
            // The source segments remain distinct even if their visual separator could not be added.
        }
    }

    boolean needsTranscriptLineBreak(Kind kind, String text) {
        if (atLineStart || text.startsWith("\n")) {
            return false;
        }
        return kind == Kind.TOOL
                || (kind == Kind.THINKING) != (lastRenderedKind == Kind.THINKING);
    }

    static int firstContentOffset(String text) {
        int offset = 0;
        while (offset < text.length() && (text.charAt(offset) == '\n' || text.charAt(offset) == '\r')) {
            offset++;
        }
        return offset;
    }

    static int lastContentOffset(String text) {
        int offset = text.length();
        while (offset > 0 && (text.charAt(offset - 1) == '\n' || text.charAt(offset - 1) == '\r')) {
            offset--;
        }
        return offset;
    }

    static String normalizeLeadingBoundaryBreaks(String text, boolean atLineStart) {
        int content = firstContentOffset(text);
        if (content == 0) {
            return text;
        }
        return (atLineStart ? "" : "\n") + text.substring(content);
    }

    private void appendAssistant(String text) {
        boolean followBottom = isNearBottom();
        StyledDocument doc = getStyledDocument();
        if (lastRenderedKind == Kind.THINKING && !atLineStart) {
            try {
                doc.insertString(doc.getLength(), "\n", null);
                atLineStart = true;
            } catch (BadLocationException ignored) {
                // Worst case, the reply begins on the reasoning line.
            }
        }
        resetThinkingBlock();
        Boolean endsWithBreak = assistantSegment.appendAndRender(
                doc, text, transcriptFontSize(), ChatPalette.forComponent(this).markdown);
        if (endsWithBreak != null) {
            atLineStart = endsWithBreak;
        }
        lastRenderedKind = Kind.ASSISTANT;
        if (followBottom) {
            scrollToBottom();
        }
    }

    private void resetThinkingBlock() {
        thinkingBlockStart = -1;
        thinkingBlockEnd = -1;
        thinkingBlockSpaceAbove = -1F;
    }

    private void insertCopyAffordance(String markdown) {
        boolean followBottom = isNearBottom();
        StyledDocument doc = getStyledDocument();
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setComponent(attrs, copyMessageButton(markdown));
        attrs.addAttribute(AssistantSegment.SOURCE_MD, markdown);
        SimpleAttributeSet sourceOnly = new SimpleAttributeSet();
        sourceOnly.addAttribute(AssistantSegment.SOURCE_MD, markdown);
        try {
            if (!atLineStart) {
                doc.insertString(doc.getLength(), "\n", sourceOnly);
            }
            doc.insertString(doc.getLength(), " ", attrs);
            doc.insertString(doc.getLength(), "\n", sourceOnly);
        } catch (BadLocationException ignored) {
            return;
        }
        atLineStart = true;
        if (followBottom) {
            scrollToBottom();
        }
    }

    boolean isNearBottom() {
        JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(
                JScrollPane.class, this);
        if (scrollPane == null) {
            return true;
        }
        JScrollBar bar = scrollPane.getVerticalScrollBar();
        if (bar == null) {
            return true;
        }
        int extent = bar.getModel().getExtent();
        int max = bar.getMaximum();
        if (max <= extent) {
            return true;
        }
        return bar.getValue() + extent >= max - 16;
    }

    void scrollToBottom() {
        if (scrollPending) {
            return;
        }
        scrollPending = true;
        SwingUtilities.invokeLater(() -> {
            scrollPending = false;
            JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(
                    JScrollPane.class, this);
            if (scrollPane != null) {
                java.awt.Dimension pref = getPreferredSize();
                if (pref != null && pref.height > getHeight()) {
                    setSize(Math.max(getWidth(), pref.width), pref.height);
                    scrollPane.getViewport().setViewSize(getSize());
                }
                scrollPane.validate();
                JScrollBar bar = scrollPane.getVerticalScrollBar();
                if (bar != null) {
                    bar.setValue(Math.max(0, bar.getMaximum() - bar.getModel().getExtent()));
                }
            }
        });
    }

    private void scrollToTop() {
        JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(
                JScrollPane.class, this);
        if (scrollPane == null) {
            return;
        }
        JScrollBar bar = scrollPane.getVerticalScrollBar();
        if (bar != null) {
            bar.setValue(0);
        }
    }

    JButton copyMessageButton(String markdown) {
        Icon copyIcon = ChatIcons.icon(
                ChatIcons.Glyph.COPY, 16, c -> ChatPalette.forComponent(c).iconMuted, null);
        Icon copiedIcon = ChatIcons.icon(
                ChatIcons.Glyph.CHECK, 16, c -> ChatPalette.forComponent(c).success, null);
        String tooltip = "Copy message (original Markdown)";
        JButton button = ChatIcons.iconButton(copyIcon, tooltip);
        button.setFocusable(false);
        button.setAlignmentY(0.8f);
        Timer revert = new Timer(1500, event -> {
            button.setIcon(copyIcon);
            button.setToolTipText(tooltip);
        });
        revert.setRepeats(false);
        button.addActionListener(event -> {
            if (!copyToClipboard(markdown)) {
                return;
            }
            button.setIcon(copiedIcon);
            button.setToolTipText("Copied");
            revert.restart();
        });
        return button;
    }

    private boolean copyToClipboard(String text) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(text), null);
            return true;
        } catch (IllegalStateException ex) {
            reportTransientUiError("\nCould not access the system clipboard — try again.\n");
            return false;
        }
    }

    private void reportTransientUiError(String message) {
        if (turnActive.getAsBoolean()) {
            Toolkit.getDefaultToolkit().beep();
        } else {
            append(Kind.ERROR, message);
        }
    }

    private int transcriptFontSize() {
        Font font = getFont();
        return font != null ? font.getSize() : 13;
    }

    MessageMargins plainMessageMargins() {
        Font font = getFont();
        int lineHeight = font == null ? 13 : getFontMetrics(font).getHeight();
        return lastRenderedKind == Kind.ASSISTANT
                ? new MessageMargins(lineHeight, lineHeight)
                : new MessageMargins(0F, lineHeight);
    }

    private void installLinkHandlers() {
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                mousePressedPoint = event.getPoint();
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                Point pressed = mousePressedPoint;
                mousePressedPoint = null;
                boolean macPopupGesture = event.isControlDown() && IS_MAC;
                if (!SwingUtilities.isLeftMouseButton(event) || macPopupGesture) {
                    return;
                }
                boolean shortClick = pressed == null
                        || pressed.distance(event.getPoint()) <= 5.0;
                if (!shortClick || getSelectionStart() != getSelectionEnd()) {
                    return;
                }
                String url = linkAt(event.getPoint());
                if (url != null) {
                    openLink(url);
                    return;
                }
                ToolToggleEntry toggle = toolToggleAt(event.getPoint());
                if (toggle != null) {
                    toggleToolDetails(toggle);
                }
            }
        });
        addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent event) {
                String url = linkAt(event.getPoint());
                if (url != null) {
                    setToolTipText(ProtegeFocusLinks.isFocusUrl(url)
                            ? ProtegeFocusLinks.tooltipFor(url) : url);
                    setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    return;
                }
                ToolToggleEntry toggle = toolToggleAt(event.getPoint());
                if (toggle != null) {
                    setToolTipText("Click to show/hide tool details (drag to select and copy)");
                    setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    return;
                }
                setToolTipText(null);
                setCursor(Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR));
            }
        });
    }

    ToolToggleEntry toolToggleAt(Point point) {
        int position = viewToModel2D(point);
        StyledDocument doc = getStyledDocument();
        if (position < 0 || position >= doc.getLength()) {
            return null;
        }
        Element element = doc.getCharacterElement(position);
        Object raw = element.getAttributes().getAttribute(TOOL_TOGGLE);
        if (!(raw instanceof ToolToggleEntry entry)) {
            return null;
        }
        try {
            Rectangle2D bounds = modelToView2D(position);
            if (bounds == null) {
                return null;
            }
            if (point.getY() < bounds.getY() || point.getY() > bounds.getY() + bounds.getHeight()) {
                return null;
            }
        } catch (BadLocationException ignored) {
            return null;
        }
        return entry;
    }

    ToolToggleEntry toolToggleAtOffset(int offset) {
        StyledDocument doc = getStyledDocument();
        if (offset < 0 || offset >= doc.getLength()) {
            return null;
        }
        Object raw = doc.getCharacterElement(offset).getAttributes().getAttribute(TOOL_TOGGLE);
        return raw instanceof ToolToggleEntry entry ? entry : null;
    }

    String linkAt(Point point) {
        int position = viewToModel2D(point);
        StyledDocument doc = getStyledDocument();
        if (position < 0 || position >= doc.getLength()) {
            return null;
        }
        Element element = doc.getCharacterElement(position);
        Object url = element.getAttributes().getAttribute(ChatMarkdown.LINK_URL);
        if (!(url instanceof String value)) {
            return null;
        }
        try {
            Rectangle2D bounds = modelToView2D(position);
            Rectangle2D next = modelToView2D(position + 1);
            if (bounds == null || next == null) {
                return null;
            }
            double x1 = Math.min(bounds.getX(), next.getX()) - 1;
            double x2 = Math.max(bounds.getX(), next.getX()) + 1;
            if (point.getY() < bounds.getY() || point.getY() > bounds.getY() + bounds.getHeight()
                    || point.getX() < x1 || point.getX() > x2) {
                return null;
            }
        } catch (BadLocationException ex) {
            return null;
        }
        return value;
    }

    private void installContextMenu() {
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                maybeShowContextMenu(event);
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                maybeShowContextMenu(event);
            }
        });
    }

    private void maybeShowContextMenu(MouseEvent event) {
        maybeShowContextMenu(event, getSelectedText(), event.getPoint());
    }

    private void maybeShowContextMenu(MouseEvent event, String selected, Point transcriptPoint) {
        if (!event.isPopupTrigger()) {
            return;
        }
        JPopupMenu menu = new JPopupMenu();
        JMenuItem copySelection = new JMenuItem("Copy");
        copySelection.setEnabled(selected != null && !selected.isEmpty());
        copySelection.addActionListener(ignored -> {
            if (selected != null && !selected.isEmpty()) {
                copyToClipboard(selected);
            }
        });
        menu.add(copySelection);

        int position = viewToModel2D(transcriptPoint);
        String atPosition = AssistantSegment.sourceAt(getStyledDocument(), position);
        String source = atPosition != null ? atPosition
                : AssistantSegment.sourceAt(getStyledDocument(), position - 1);
        JMenuItem copyMessage = new JMenuItem("Copy message as Markdown");
        copyMessage.setEnabled(source != null);
        copyMessage.addActionListener(ignored -> {
            if (source != null) {
                copyToClipboard(source);
            }
        });
        menu.add(copyMessage);
        menu.show(this, transcriptPoint.x, transcriptPoint.y);
    }

    private static final String TABLE_MARKDOWN_KEY = "protege.mcp.tableMarkdown";

    @Override
    public String getSelectedText() {
        int start = getSelectionStart();
        int end = getSelectionEnd();
        if (start >= end) {
            return null;
        }
        return extractTextWithEmbeddedTables(start, end);
    }

    @Override
    public void copy() {
        String selected = getSelectedText();
        if (selected != null && !selected.isEmpty()) {
            copyToClipboard(selected);
        }
    }

    private String extractTextWithEmbeddedTables(int start, int end) {
        StyledDocument doc = getStyledDocument();
        int clampedStart = Math.max(0, start);
        int clampedEnd = Math.min(doc.getLength(), end);
        StringBuilder out = new StringBuilder(clampedEnd - clampedStart);
        int pos = clampedStart;
        while (pos < clampedEnd) {
            Element elem = doc.getCharacterElement(pos);
            int runEnd = Math.min(elem.getEndOffset(), clampedEnd);
            if (runEnd <= pos) {
                runEnd = pos + 1;
            }
            java.awt.Component comp = StyleConstants.getComponent(elem.getAttributes());
            if (comp instanceof JComponent jc) {
                Object tableMarkdown = jc.getClientProperty(TABLE_MARKDOWN_KEY);
                if (tableMarkdown instanceof String md && !md.isEmpty()) {
                    out.append(md);
                }
            } else {
                try {
                    out.append(doc.getText(pos, runEnd - pos));
                } catch (BadLocationException ignored) {
                    // Best-effort selection extraction.
                }
            }
            pos = runEnd;
        }
        return out.toString();
    }

    static String renderTableMarkdown(ChatMarkdown.TableModel model) {
        int cols = model.alignments().size();
        if (cols <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (List<List<ChatMarkdown.Run>> row : model.headerRows()) {
            appendMarkdownRow(sb, row, cols);
        }
        sb.append('|');
        for (int col = 0; col < cols; col++) {
            ChatMarkdown.TableAlignment align = model.alignments().get(col);
            String sep = switch (align) {
                case CENTER -> " :---: |";
                case RIGHT -> " ---: |";
                case LEFT -> " --- |";
            };
            sb.append(sep);
        }
        sb.append('\n');
        for (List<List<ChatMarkdown.Run>> row : model.bodyRows()) {
            appendMarkdownRow(sb, row, cols);
        }
        if (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\n') {
            sb.setLength(sb.length() - 1);
        }
        return sb.toString();
    }

    private static void appendMarkdownRow(StringBuilder sb, List<List<ChatMarkdown.Run>> row, int cols) {
        sb.append('|');
        for (int col = 0; col < cols; col++) {
            List<ChatMarkdown.Run> runs = col < row.size() ? row.get(col) : List.of();
            StringBuilder cell = new StringBuilder();
            for (ChatMarkdown.Run run : runs) {
                if (run.text() != null) {
                    cell.append(run.text());
                }
            }
            String text = cell.toString()
                    .replace("\r\n", " ")
                    .replace('\n', ' ')
                    .replace("|", "\\|")
                    .trim();
            sb.append(' ').append(text).append(" |");
        }
        sb.append('\n');
    }

    JComponent buildTableComponent(ChatMarkdown.TableModel model) {
        ChatPalette palette = ChatPalette.forComponent(this);
        int cols = model.alignments().size();
        JPanel table = new JPanel(new GridBagLayout());
        table.putClientProperty(TABLE_MARKDOWN_KEY, renderTableMarkdown(model));
        table.setOpaque(true);
        table.setBackground(palette.surface);
        table.setBorder(BorderFactory.createMatteBorder(1, 1, 0, 0, palette.border));
        table.setAlignmentY(0.85f);

        Color headerBg = model.palette() != null
                ? model.palette().codeBackground()
                : palette.markdown.codeBackground();

        int rowIndex = 0;
        for (List<List<ChatMarkdown.Run>> row : model.headerRows()) {
            addTableRow(table, row, cols, model.alignments(), rowIndex++, true, headerBg, palette);
        }
        for (List<List<ChatMarkdown.Run>> row : model.bodyRows()) {
            addTableRow(table, row, cols, model.alignments(), rowIndex++, false, palette.surface, palette);
        }
        return table;
    }

    private void addTableRow(
            JPanel table,
            List<List<ChatMarkdown.Run>> row,
            int cols,
            List<ChatMarkdown.TableAlignment> alignments,
            int rowIndex,
            boolean header,
            Color cellBackground,
            ChatPalette palette) {
        for (int col = 0; col < cols; col++) {
            List<ChatMarkdown.Run> cellRuns = col < row.size() ? row.get(col) : List.of();
            ChatMarkdown.TableAlignment alignment = col < alignments.size()
                    ? alignments.get(col) : ChatMarkdown.TableAlignment.LEFT;

            JTextPane cell = new JTextPane();
            cell.setEditable(false);
            cell.setOpaque(true);
            cell.setBackground(cellBackground);
            cell.setForeground(palette.text);
            cell.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, header ? 2 : 1, 1, palette.border),
                    BorderFactory.createEmptyBorder(4, 7, 4, 7)));

            StyledDocument cellDoc = cell.getStyledDocument();
            try {
                for (ChatMarkdown.Run run : cellRuns) {
                    cellDoc.insertString(cellDoc.getLength(), run.text(), run.attributes());
                }
            } catch (BadLocationException ignored) {
                // Best-effort cell population.
            }
            SimpleAttributeSet paraAttrs = new SimpleAttributeSet();
            int swingAlign = switch (alignment) {
                case CENTER -> StyleConstants.ALIGN_CENTER;
                case RIGHT -> StyleConstants.ALIGN_RIGHT;
                case LEFT -> StyleConstants.ALIGN_LEFT;
            };
            StyleConstants.setAlignment(paraAttrs, swingAlign);
            cellDoc.setParagraphAttributes(0, cellDoc.getLength(), paraAttrs, false);

            installTableCellHandlers(cell);

            GridBagConstraints gbc = new GridBagConstraints();
            gbc.gridx = col;
            gbc.gridy = rowIndex;
            gbc.weightx = 1.0 / Math.max(1, cols);
            gbc.fill = GridBagConstraints.BOTH;
            table.add(cell, gbc);
        }
    }

    private void installTableCellHandlers(JTextPane cell) {
        MouseAdapter handler = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent event) {
                String url = linkAtInPane(cell, event.getPoint());
                cell.setToolTipText(url == null ? null
                        : (ProtegeFocusLinks.isFocusUrl(url)
                                ? ProtegeFocusLinks.tooltipFor(url) : url));
                cell.setCursor(url != null
                        ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                        : Cursor.getDefaultCursor());
            }

            @Override
            public void mouseClicked(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event)
                        && event.getClickCount() == 1
                        && !(event.isControlDown() && isMacOs())) {
                    String url = linkAtInPane(cell, event.getPoint());
                    if (url != null) {
                        openLink(url);
                    }
                }
            }

            @Override
            public void mousePressed(MouseEvent event) {
                forwardPopup(event);
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                forwardPopup(event);
            }

            private void forwardPopup(MouseEvent event) {
                if (!event.isPopupTrigger()) {
                    return;
                }
                Point converted = SwingUtilities.convertPoint(cell, event.getPoint(), ChatTranscriptPane.this);
                String selected = cell.getSelectedText();
                if (selected == null || selected.isEmpty()) {
                    selected = getSelectedText();
                }
                maybeShowContextMenu(event, selected, converted);
            }
        };
        cell.addMouseListener(handler);
        cell.addMouseMotionListener(handler);
    }

    private static String linkAtInPane(JTextPane pane, Point point) {
        int position = pane.viewToModel2D(point);
        if (position < 0 || position >= pane.getDocument().getLength()) {
            return null;
        }
        Element element = pane.getStyledDocument().getCharacterElement(position);
        Object raw = element.getAttributes().getAttribute(ChatMarkdown.LINK_URL);
        if (!(raw instanceof String value) || value.isEmpty()) {
            return null;
        }
        try {
            Rectangle2D bounds = pane.modelToView2D(position);
            if (bounds == null) {
                return null;
            }
            double y = point.getY();
            if (y < bounds.getY() || y > bounds.getY() + bounds.getHeight()) {
                return null;
            }
            double x1 = Double.POSITIVE_INFINITY;
            double x2 = Double.NEGATIVE_INFINITY;
            for (int off = element.getStartOffset(); off < element.getEndOffset(); off++) {
                Rectangle2D charStart = pane.modelToView2D(off);
                Rectangle2D charEnd = pane.modelToView2D(off + 1);
                if (charStart == null || Math.abs(charStart.getY() - bounds.getY()) > 1.0) {
                    continue;
                }
                x1 = Math.min(x1, charStart.getX());
                if (charEnd != null && Math.abs(charEnd.getY() - bounds.getY()) <= 1.0
                        && charEnd.getX() > charStart.getX()) {
                    x2 = Math.max(x2, charEnd.getX());
                } else {
                    x2 = Math.max(x2, charStart.getX() + Math.max(1.0, charStart.getWidth()));
                }
            }
            if (x1 > x2 || point.getX() < x1 || point.getX() > x2) {
                return null;
            }
        } catch (BadLocationException ex) {
            return null;
        }
        return value;
    }

    private static boolean isMacOs() {
        return System.getProperty("os.name", "")
                .toLowerCase(java.util.Locale.ROOT)
                .contains("mac");
    }

    private void openLink(String url) {
        if (ProtegeFocusLinks.isFocusUrl(url)) {
            if (protegeLinkHandler != null) {
                protegeLinkHandler.accept(url);
            }
            return;
        }
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return;
        }
        String shown = url.length() > 300 ? url.substring(0, 300) + "…" : url;
        int choice = JOptionPane.showConfirmDialog(this,
                "Open this link in your browser?\n\n" + shown,
                "Open link", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
            }
        } catch (Exception ex) {
            reportTransientUiError("\nCould not open link: " + url + "\n");
        }
    }

    static SimpleAttributeSet styleFor(Kind kind) {
        return styleFor(kind, ChatPalette.light());
    }

    static SimpleAttributeSet styleFor(Kind kind, ChatPalette palette) {
        ChatPalette resolved = palette != null ? palette : ChatPalette.light();
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        switch (kind) {
            case USER -> {
                StyleConstants.setBold(attributes, true);
                StyleConstants.setForeground(attributes, resolved.userLabel);
            }
            case TOOL -> {
                StyleConstants.setItalic(attributes, true);
                StyleConstants.setForeground(attributes, resolved.toolLabel);
            }
            case THINKING -> {
                StyleConstants.setItalic(attributes, true);
                StyleConstants.setForeground(attributes, resolved.thinkingLabel);
            }
            case ERROR -> StyleConstants.setForeground(attributes, resolved.error);
            case SYSTEM -> StyleConstants.setForeground(attributes, resolved.systemLabel);
            default -> {
            }
        }
        return attributes;
    }
}
