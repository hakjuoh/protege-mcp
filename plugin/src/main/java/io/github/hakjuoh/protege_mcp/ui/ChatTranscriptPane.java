package io.github.hakjuoh.protege_mcp.ui;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.awt.datatransfer.StringSelection;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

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
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import io.github.hakjuoh.protege_mcp.chat.AssistantSegment;
import io.github.hakjuoh.protege_mcp.chat.ChatMarkdown;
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

    enum Kind { USER, ASSISTANT_START, ASSISTANT, TOOL, THINKING, ERROR, SYSTEM }

    private record MessageMargins(float above, float below) { }

    private final BooleanSupplier turnActive;
    private final AssistantSegment assistantSegment = new AssistantSegment();

    private boolean atLineStart = true;
    private Kind lastRenderedKind;
    private int thinkingBlockStart = -1;
    private int thinkingBlockEnd = -1;
    private float thinkingBlockSpaceAbove = -1F;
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

    /** Appends a structured tool-activity row, with an inline collapsible detail panel when present. */
    void appendToolActivity(ToolActivity activity) {
        if (activity == null) {
            return;
        }
        if (!activity.hasDetails()) {
            append(activity.status() == ToolActivity.Status.FAILED ? Kind.ERROR : Kind.TOOL,
                    "  ⚙ " + activity.compactSummary() + "\n");
            return;
        }
        resetThinkingBlock();
        closeAssistantSegment(false);
        boolean followBottom = isNearBottom();
        StyledDocument doc = getStyledDocument();
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setComponent(attrs, toolActivityComponent(activity));
        try {
            if (!atLineStart) {
                doc.insertString(doc.getLength(), "\n", null);
            }
            doc.insertString(doc.getLength(), " ", attrs);
            doc.insertString(doc.getLength(), "\n", null);
        } catch (BadLocationException ignored) {
            return;
        }
        atLineStart = true;
        lastRenderedKind = Kind.TOOL;
        if (followBottom) {
            scrollToBottom();
        }
    }

    private javax.swing.JPanel toolActivityComponent(ToolActivity activity) {
        ChatPalette palette = ChatPalette.forComponent(this);
        javax.swing.JPanel wrapper = new javax.swing.JPanel(new java.awt.BorderLayout(0, 4));
        wrapper.setOpaque(false);
        wrapper.setAlignmentX(0.0f);
        wrapper.setAlignmentY(0.85f);
        wrapper.setBorder(javax.swing.BorderFactory.createEmptyBorder(1, 8, 2, 4));

        String summary = activity.compactSummary();
        JButton toggle = new JButton("▸ ⚙ " + summary);
        toggle.setBorderPainted(false);
        toggle.setContentAreaFilled(false);
        toggle.setFocusPainted(false);
        toggle.setFocusable(false);
        toggle.setOpaque(false);
        toggle.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        toggle.setMargin(new java.awt.Insets(0, 0, 0, 0));
        toggle.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        toggle.setFont(getFont().deriveFont(Font.ITALIC, Math.max(11f, transcriptFontSize() - 0.5f)));
        toggle.setForeground(activity.status() == ToolActivity.Status.FAILED
                ? palette.error : palette.toolLabel);
        toggle.setToolTipText("Click to show/hide tool input and result details");

        javax.swing.JTextArea detailArea = new javax.swing.JTextArea(activity.formattedDetails());
        detailArea.setEditable(false);
        detailArea.setLineWrap(true);
        detailArea.setWrapStyleWord(true);
        detailArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN,
                Math.max(11, transcriptFontSize() - 1)));
        detailArea.setForeground(palette.text);
        detailArea.setBackground(palette.surface);
        detailArea.setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createLineBorder(palette.border, 1),
                javax.swing.BorderFactory.createEmptyBorder(6, 8, 6, 8)));

        javax.swing.JScrollPane detailScroll = new javax.swing.JScrollPane(detailArea);
        detailScroll.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 14, 2, 0));
        detailScroll.setOpaque(false);
        detailScroll.getViewport().setOpaque(false);
        detailScroll.setVisible(false);

        toggle.addActionListener(e -> {
            boolean expanding = !detailScroll.isVisible();
            detailScroll.setVisible(expanding);
            toggle.setText((expanding ? "▾ ⚙ " : "▸ ⚙ ") + summary);
            int maxWidth = Math.max(260, getWidth() - 48);
            if (expanding) {
                detailArea.setSize(maxWidth - 24, Short.MAX_VALUE);
                int prefH = Math.min(240, Math.max(48, detailArea.getPreferredSize().height + 8));
                detailScroll.setPreferredSize(new java.awt.Dimension(maxWidth, prefH));
            }
            wrapper.revalidate();
            revalidate();
            repaint();
        });

        wrapper.add(toggle, java.awt.BorderLayout.NORTH);
        wrapper.add(detailScroll, java.awt.BorderLayout.CENTER);
        return wrapper;
    }

    /** Ends the current assistant segment and optionally adds its copy-as-Markdown button. */
    String closeAssistantSegment(boolean offerCopy) {
        String source = assistantSegment.close(getStyledDocument());
        if (offerCopy && source != null) {
            insertCopyAffordance(source);
        }
        return source;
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

    private void scrollToBottom() {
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
            public void mouseClicked(MouseEvent event) {
                boolean macPopupGesture = event.isControlDown() && IS_MAC;
                if (SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 1
                        && !macPopupGesture) {
                    String url = linkAt(event.getPoint());
                    if (url != null) {
                        openLink(url);
                    }
                }
            }
        });
        addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent event) {
                String url = linkAt(event.getPoint());
                setToolTipText(url);
                setCursor(Cursor.getPredefinedCursor(
                        url != null ? Cursor.HAND_CURSOR : Cursor.TEXT_CURSOR));
            }
        });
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

    JComponent buildTableComponent(ChatMarkdown.TableModel model) {
        ChatPalette palette = ChatPalette.forComponent(this);
        int cols = model.alignments().size();
        JPanel table = new JPanel(new GridBagLayout());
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
