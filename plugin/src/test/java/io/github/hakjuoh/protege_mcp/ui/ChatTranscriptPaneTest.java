package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.util.List;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.chat.AssistantSegment;
import io.github.hakjuoh.protege_mcp.ui.ChatTranscriptPane.Kind;

class ChatTranscriptPaneTest {

    private static ChatTranscriptPane transcript() {
        return new ChatTranscriptPane(() -> false);
    }

    @Test
    void transcriptHasAccessibleName() {
        assertEquals("Conversation transcript",
                transcript().getAccessibleContext().getAccessibleName());
    }

    @Test
    void streamingAppendsPreserveSelectionAndScrolledUpViewport() throws Exception {
        ChatTranscriptPane[] holder = new ChatTranscriptPane[1];
        javax.swing.JScrollPane[] scrollHolder = new javax.swing.JScrollPane[1];
        SwingUtilities.invokeAndWait(() -> {
            ChatTranscriptPane pane = transcript();
            javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(
                    pane,
                    javax.swing.ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS,
                    javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.setSize(320, 120);
            scroll.doLayout();
            pane.setSize(300, 120);
            for (int i = 0; i < 30; i++) {
                pane.append(Kind.SYSTEM, "Line " + i + " of prior transcript output.\n");
            }
            holder[0] = pane;
            scrollHolder[0] = scroll;
        });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> {
            ChatTranscriptPane pane = holder[0];
            javax.swing.JScrollPane scroll = scrollHolder[0];
            java.awt.Dimension pref = pane.getPreferredSize();
            pane.setSize(pref);
            scroll.getViewport().setExtentSize(new java.awt.Dimension(300, 120));
            scroll.getViewport().setViewSize(pref);
            scroll.validate();
            scroll.doLayout();

            // Select text in an earlier message and scroll up to the top.
            pane.select(0, 10);
            scroll.getVerticalScrollBar().setValue(0);
            assertFalse(pane.isNearBottom());

            pane.append(Kind.ASSISTANT, "Streaming reply chunk 1 ");
            pane.append(Kind.ASSISTANT, "Streaming reply chunk 2");
            pane.append(Kind.SYSTEM, "Active ontology switched.\n");

            assertEquals(0, pane.getSelectionStart());
            assertEquals(10, pane.getSelectionEnd());
            assertEquals(0, scroll.getVerticalScrollBar().getValue());

            // Sending a new user message scrolls back to bottom.
            pane.append(Kind.USER, "Next question\n");
        });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JScrollBar bar = scrollHolder[0].getVerticalScrollBar();
            assertEquals(0, holder[0].getSelectionStart());
            assertEquals(10, holder[0].getSelectionEnd());
            assertTrue(holder[0].isNearBottom());
            assertTrue(bar.getValue() > 0);
        });
    }

    @Test
    void messageKindsKeepTheirExistingStyles() {
        SimpleAttributeSet user = ChatTranscriptPane.styleFor(Kind.USER);
        assertTrue(StyleConstants.isBold(user));
        assertEquals(new Color(0x1A4F8B), StyleConstants.getForeground(user));

        SimpleAttributeSet tool = ChatTranscriptPane.styleFor(Kind.TOOL);
        assertTrue(StyleConstants.isItalic(tool));
        assertEquals(new Color(0x507030), StyleConstants.getForeground(tool));

        SimpleAttributeSet thinking = ChatTranscriptPane.styleFor(Kind.THINKING);
        assertTrue(StyleConstants.isItalic(thinking));
        assertEquals(new Color(0x888888), StyleConstants.getForeground(thinking));
        assertEquals(new Color(0xB00020),
                StyleConstants.getForeground(ChatTranscriptPane.styleFor(Kind.ERROR)));
        assertEquals(new Color(0x666666),
                StyleConstants.getForeground(ChatTranscriptPane.styleFor(Kind.SYSTEM)));

        SimpleAttributeSet assistant = ChatTranscriptPane.styleFor(Kind.ASSISTANT);
        assertFalse(assistant.isDefined(StyleConstants.Foreground));
        assertFalse(StyleConstants.isBold(assistant));
    }

    @Test
    void reasoningAndToolRunsOwnLineBoundariesWithoutSplittingDeltas() {
        ChatTranscriptPane pane = transcript();
        pane.append(Kind.ASSISTANT, "answer");
        pane.append(Kind.THINKING, "first");
        pane.append(Kind.THINKING, " second");
        pane.append(Kind.TOOL, "tool\n");
        pane.append(Kind.ASSISTANT, "done");

        assertEquals("answer\nfirst second\ntool\ndone", pane.getText());
    }

    @Test
    void leadingPlainBreaksCollapseAtMessageBoundaries() {
        ChatTranscriptPane pane = transcript();
        pane.append(Kind.USER, "plain\n");
        pane.append(Kind.ERROR, "\n\nerror\n");
        assertEquals("plain\nerror\n", pane.getText());
    }

    @Test
    void plainMessagesOwnOneVisualBlankLineWithoutAddingTextLines() {
        ChatTranscriptPane pane = transcript();
        StyledDocument doc = pane.getStyledDocument();
        pane.append(Kind.USER, "> question\n");
        pane.append(Kind.ASSISTANT, "working");
        pane.append(Kind.TOOL, "  ⚙ first\n");
        pane.append(Kind.TOOL, "  ⚙ second\n");
        pane.append(Kind.ASSISTANT, "done");

        String rendered = pane.getText();
        assertEquals("> question\nworking\n  ⚙ first\n  ⚙ second\ndone", rendered);
        float lineHeight = pane.getFontMetrics(pane.getFont()).getHeight();
        assertParagraphSpacing(doc, rendered.indexOf("> question"), 0F, lineHeight);
        assertParagraphSpacing(doc, rendered.indexOf("working"), 0F, 0F);
        assertParagraphSpacing(doc, rendered.indexOf("⚙ first"), lineHeight, lineHeight);
        assertParagraphSpacing(doc, rendered.indexOf("⚙ second"), 0F, lineHeight);
        assertParagraphSpacing(doc, rendered.indexOf("done"), 0F, 0F);
    }

    @Test
    void streamedReasoningKeepsOnlyOuterMargins() {
        ChatTranscriptPane pane = transcript();
        StyledDocument doc = pane.getStyledDocument();
        pane.append(Kind.ASSISTANT, "answer");
        pane.append(Kind.THINKING, "first paragraph\n");
        pane.append(Kind.THINKING, "\n");
        pane.append(Kind.THINKING, "second paragraph");

        String rendered = pane.getText();
        int first = rendered.indexOf("first");
        int second = rendered.indexOf("second");
        float lineHeight = pane.getFontMetrics(pane.getFont()).getHeight();
        assertParagraphSpacing(doc, first, lineHeight, 0F);
        assertParagraphSpacing(doc, second, 0F, lineHeight);
    }

    @Test
    void messageGapMatchesAnActualBlankLineInSwingLayout() throws Exception {
        double[] actualAndExpected = new double[2];
        SwingUtilities.invokeAndWait(() -> {
            try {
                Font font = new Font(Font.SANS_SERIF, Font.PLAIN, 20);
                ChatTranscriptPane messages = transcript();
                messages.setFont(font);
                messages.append(Kind.USER, "first\n");
                messages.append(Kind.SYSTEM, "second");
                messages.setSize(400, 400);

                javax.swing.JTextPane blankLine = new javax.swing.JTextPane();
                blankLine.setFont(font);
                blankLine.setText("first\n\nsecond");
                blankLine.setSize(400, 400);

                actualAndExpected[0] = messages.modelToView2D(6).getY()
                        - messages.modelToView2D(0).getY();
                actualAndExpected[1] = blankLine.modelToView2D(7).getY()
                        - blankLine.modelToView2D(0).getY();
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
        assertEquals(actualAndExpected[1], actualAndExpected[0]);
    }

    @Test
    void markdownKeepsRendererOwnedParagraphSpacing() {
        ChatTranscriptPane pane = transcript();
        pane.append(Kind.ASSISTANT, "first\n\n- one\n- two\n\nlast");

        StyledDocument doc = pane.getStyledDocument();
        String rendered = pane.getText();
        for (String text : List.of("first", "• one", "• two", "last")) {
            assertParagraphSpacing(doc, rendered.indexOf(text), 0F, 0F);
        }
    }

    @Test
    void adjacentProviderMessagesAreDistinctMarkdownSegments() {
        ChatTranscriptPane pane = transcript();
        pane.append(Kind.ASSISTANT_START, "");
        pane.append(Kind.ASSISTANT, "**one.**");
        pane.append(Kind.ASSISTANT_START, "");
        pane.append(Kind.ASSISTANT, "_Two._");
        pane.closeAssistantSegment(false);

        String rendered = pane.getText();
        assertEquals("one.\n\nTwo.", rendered);
        assertEquals("**one.**", AssistantSegment.sourceAt(
                pane.getStyledDocument(), rendered.indexOf("one.")));
        assertEquals("_Two._", AssistantSegment.sourceAt(
                pane.getStyledDocument(), rendered.indexOf("Two.")));
    }

    @Test
    void visibleToolAlreadySeparatesAdjacentAssistantMessages() {
        ChatTranscriptPane pane = transcript();
        pane.append(Kind.ASSISTANT, "first");
        pane.append(Kind.TOOL, "tool\n");
        pane.append(Kind.ASSISTANT_START, "");
        pane.append(Kind.ASSISTANT, "second");
        assertEquals("first\ntool\nsecond", pane.getText());
    }

    @Test
    void finalReplyCloseAddsATaggedCopyButtonLine() {
        ChatTranscriptPane pane = transcript();
        pane.append(Kind.ASSISTANT, "**reply**");
        pane.closeAssistantSegment(true);

        StyledDocument doc = pane.getStyledDocument();
        String text = pane.getText();
        assertTrue(text.startsWith("reply\n"));
        assertTrue(text.endsWith("\n"));
        int buttonPosition = text.length() - 2;
        assertTrue(StyleConstants.getComponent(
                doc.getCharacterElement(buttonPosition).getAttributes()) instanceof JButton);
        assertEquals("**reply**", AssistantSegment.sourceAt(doc, buttonPosition));
        assertTrue(pane.isAtLineStart());
    }

    @Test
    void interimCloseTagsSourceWithoutAddingAButton() {
        ChatTranscriptPane pane = transcript();
        pane.append(Kind.ASSISTANT, "interim");
        pane.closeAssistantSegment(false);

        assertEquals("interim", pane.getText());
        assertEquals("interim", AssistantSegment.sourceAt(pane.getStyledDocument(), 0));
    }

    @Test
    void emptyCloseChangesNothing() {
        ChatTranscriptPane pane = transcript();
        assertNull(pane.closeAssistantSegment(true));
        assertEquals("", pane.getText());
    }

    @Test
    void copyButtonDoesNotStealFocus() {
        JButton button = transcript().copyMessageButton("# md");
        assertFalse(button.isFocusable());
        assertNotNull(button.getIcon());
        assertTrue(button.getToolTipText().contains("Markdown"));
    }

    @Test
    void resetClearsDocumentSegmentAndBoundaryState() {
        ChatTranscriptPane pane = transcript();
        pane.append(Kind.ASSISTANT, "answer");
        pane.append(Kind.THINKING, "reasoning");

        pane.resetTranscript();
        pane.append(Kind.SYSTEM, "fresh");

        assertEquals("fresh", pane.getText());
        assertFalse(pane.isAtLineStart());
        assertNull(AssistantSegment.sourceAt(pane.getStyledDocument(), 0));
    }

    @Test
    void darkBackgroundTranscriptUsesHighContrastForegrounds() {
        java.awt.Color darkBg = new java.awt.Color(0x1E1E1E);
        ChatPalette dark = ChatPalette.forBackground(darkBg, java.awt.Color.WHITE);
        for (Kind kind : new Kind[] {Kind.USER, Kind.TOOL, Kind.THINKING, Kind.ERROR, Kind.SYSTEM}) {
            java.awt.Color fg = StyleConstants.getForeground(
                    ChatTranscriptPane.styleFor(kind, dark));
            assertTrue(io.github.hakjuoh.protege_mcp.chat.ChatMarkdown.Palette.contrastRatio(
                    darkBg, fg) >= 4.5,
                    kind + " contrast too low: " + fg);
        }

        ChatTranscriptPane pane = transcript();
        pane.setOpaque(true);
        pane.setBackground(darkBg);
        pane.setForeground(java.awt.Color.WHITE);
        pane.append(Kind.USER, "You: ");
        pane.append(Kind.ASSISTANT, "Hello `world`");

        StyledDocument doc = pane.getStyledDocument();
        java.awt.Color userFg = StyleConstants.getForeground(doc.getCharacterElement(0).getAttributes());
        assertTrue(io.github.hakjuoh.protege_mcp.chat.ChatMarkdown.Palette.contrastRatio(
                darkBg, userFg) >= 4.5);
        java.awt.Color mdFg = StyleConstants.getForeground(
                doc.getCharacterElement(5).getAttributes());
        assertTrue(io.github.hakjuoh.protege_mcp.chat.ChatMarkdown.Palette.contrastRatio(
                darkBg, mdFg) >= 4.5);
    }

    @Test
    void assistantMarkdownTableEmbedsSwingTableComponentWithLinksAndSource() {
        ChatTranscriptPane pane = transcript();
        String md = "| Term | Link |\n| --- | --- |\n| **Owl** | [docs](https://example.org) |";
        pane.append(Kind.ASSISTANT, md);
        String closed = pane.closeAssistantSegment(false);
        assertEquals(md, closed);

        StyledDocument doc = pane.getStyledDocument();
        java.awt.Component embedded = null;
        for (int i = 0; i < doc.getLength(); i++) {
            java.awt.Component comp = StyleConstants.getComponent(
                    doc.getCharacterElement(i).getAttributes());
            if (comp != null) {
                embedded = comp;
                break;
            }
        }
        assertNotNull(embedded, "Expected embedded Swing table component");
        assertTrue(embedded instanceof javax.swing.JPanel);
        javax.swing.JPanel panel = (javax.swing.JPanel) embedded;
        assertEquals(4, panel.getComponentCount());

        javax.swing.JTextPane linkCell = (javax.swing.JTextPane) panel.getComponent(3);
        assertEquals("docs", linkCell.getText());
        assertEquals("https://example.org",
                linkCell.getStyledDocument().getCharacterElement(0).getAttributes()
                        .getAttribute(io.github.hakjuoh.protege_mcp.chat.ChatMarkdown.LINK_URL));
        assertEquals(md, AssistantSegment.sourceAt(doc, 0));

        // Selecting across the embedded table serializes it as a Markdown table instead of a blank space
        pane.selectAll();
        String selected = pane.getSelectedText();
        assertNotNull(selected);
        assertTrue(selected.contains("| Term | Link |"), () -> "Missing header row in: " + selected);
        assertTrue(selected.contains("| --- | --- |"), () -> "Missing separator row in: " + selected);
        assertTrue(selected.contains("| Owl | docs |"), () -> "Missing body row in: " + selected);
    }

    @Test
    void toolActivityRendersSelectableTextAndTogglesInlineDetailsWithBottomBar() {
        ChatTranscriptPane pane = transcript();
        var first = new io.github.hakjuoh.protege_mcp.chat.ToolActivity(
                "protege / validate_project_policy", null,
                io.github.hakjuoh.protege_mcp.chat.ToolActivity.Status.SUCCEEDED,
                0.699, "{\"policy_path\":null}", "valid=true, plugin_version=3",
                "{\"valid\":true,\"plugin_version\":3}");
        var second = new io.github.hakjuoh.protege_mcp.chat.ToolActivity(
                "protege / get_entity_context", "CultureMedium",
                io.github.hakjuoh.protege_mcp.chat.ToolActivity.Status.FAILED,
                0.469, "{\"entity\":\"CultureMedium\"}", "No entity found",
                "{\"error\":\"No entity found\"}");

        pane.appendToolActivity(first);
        pane.appendToolActivity(second);

        String collapsed = pane.getText();
        assertEquals(
                "  ▸ ⚙ protege / validate_project_policy ✓\n"
                        + "  ▸ ⚙ protege / get_entity_context(CultureMedium) ✗\n",
                collapsed);

        // Zero embedded Swing components so parent scrolling and drag-copy work natively.
        StyledDocument doc = pane.getStyledDocument();
        for (int i = 0; i < doc.getLength(); i++) {
            assertNull(StyleConstants.getComponent(doc.getCharacterElement(i).getAttributes()));
        }

        // Expand first row and verify Input, Result, and bottom bar appear inline as plain text.
        ChatTranscriptPane.ToolToggleEntry entry1 = pane.toolToggleAtOffset(4);
        assertNotNull(entry1);
        assertTrue(pane.toggleToolDetails(entry1));

        String expanded = pane.getText();
        assertTrue(expanded.startsWith("  ▾ ⚙ protege / validate_project_policy ✓\n    • Status: Succeeded"));
        assertTrue(expanded.contains("Duration: 699ms"));
        assertTrue(expanded.contains("Summary: valid=true, plugin_version=3"));
        assertFalse(expanded.contains("──"));
        assertTrue(expanded.contains("    Input:\n"));
        assertTrue(expanded.contains("    Result:\n"));
        assertTrue(expanded.endsWith("  ▸ ⚙ protege / get_entity_context(CultureMedium) ✗\n"));

        // Collapse first row and verify exact original text AND paragraph spacing are restored.
        assertFalse(pane.toggleToolDetails(entry1));
        assertEquals(collapsed, pane.getText());
        int secondRowOffset = collapsed.indexOf("  ▸ ⚙ protege / get_entity_context");
        assertEquals(0F, StyleConstants.getSpaceAbove(
                doc.getParagraphElement(secondRowOffset).getAttributes()),
                "collapsing a tool row must not add extra top margin to the following row");
        assertTrue(StyleConstants.getSpaceBelow(
                doc.getParagraphElement(secondRowOffset).getAttributes()) > 0F,
                "collapsing a tool row must preserve the following row's bottom margin");
    }

    @Test
    void expandingAndCollapsingToolRowMidStreamDoesNotCorruptAssistantOrLeaveExtraGap() {
        ChatTranscriptPane pane = transcript();
        var tool = new io.github.hakjuoh.protege_mcp.chat.ToolActivity(
                "protege / write_project_policy", null,
                io.github.hakjuoh.protege_mcp.chat.ToolActivity.Status.SUCCEEDED,
                0.5, "{\"patch\":{\"k\":\"v\"}}", "written=true", "{\"written\":true}");
        var second = new io.github.hakjuoh.protege_mcp.chat.ToolActivity(
                "read_file", "conflict.ttl",
                io.github.hakjuoh.protege_mcp.chat.ToolActivity.Status.SUCCEEDED,
                0.1, "{\"Path\":\"conflict.ttl\"}", "10 lines", "10 lines");

        pane.appendToolActivity(tool);
        pane.appendToolActivity(second);
        // Start streaming an assistant message while the turn is active.
        pane.append(Kind.ASSISTANT_START, "");
        pane.append(Kind.ASSISTANT, "Hello ");

        // Expand the first tool row mid-stream, stream more assistant text, then collapse it.
        ChatTranscriptPane.ToolToggleEntry entry1 = pane.toolToggleAtOffset(4);
        assertNotNull(entry1);
        assertTrue(pane.toggleToolDetails(entry1));
        pane.append(Kind.ASSISTANT, "world!");
        assertFalse(pane.toggleToolDetails(entry1));

        // No detail remnants should remain, and the streamed assistant message must be intact.
        String text = pane.getText();
        assertFalse(text.contains("Input:"));
        assertFalse(text.contains("written=true"));
        assertTrue(text.contains("Hello world!"));

        // Even though lastRenderedKind is now ASSISTANT, collapsing must not inject extra top
        // margin onto the following tool row.
        int secondRowOffset = text.indexOf("  ▸ ⚙ read_file(conflict.ttl) ✓");
        assertEquals(0F, StyleConstants.getSpaceAbove(
                pane.getStyledDocument().getParagraphElement(secondRowOffset).getAttributes()));
    }

    @Test
    void choiceQuestionLeavesOneLineGapAndRecordsUserSelectionBelow() throws Exception {
        ChatTranscriptPane pane = transcript();
        pane.appendChoiceQuestion("Which format would you like?");
        String afterQuestion = pane.getText();
        int qOffset = afterQuestion.indexOf("Which format would you like?");
        assertTrue(qOffset >= 0);
        float lineHeight = pane.getFontMetrics(pane.getFont()).getHeight();
        assertTrue(StyleConstants.getSpaceBelow(
                pane.getStyledDocument().getParagraphElement(qOffset).getAttributes()) >= lineHeight,
                "choice question must have at least one line of bottom margin");

        pane.appendChoiceAnswer("> OTTR (stOTTR) (selected_id: ottr)");
        String afterAnswer = pane.getText();
        int ansOffset = afterAnswer.indexOf("> OTTR (stOTTR) (selected_id: ottr)");
        assertTrue(ansOffset > qOffset, "selected choice must appear below the question");
        assertParagraphSpacing(pane.getStyledDocument(), ansOffset, 0F, lineHeight);
    }

    private static void assertParagraphSpacing(StyledDocument doc, int offset,
            float expectedAbove, float expectedBelow) {
        assertEquals(expectedAbove, StyleConstants.getSpaceAbove(
                doc.getParagraphElement(offset).getAttributes()));
        assertEquals(expectedBelow, StyleConstants.getSpaceBelow(
                doc.getParagraphElement(offset).getAttributes()));
    }
}
