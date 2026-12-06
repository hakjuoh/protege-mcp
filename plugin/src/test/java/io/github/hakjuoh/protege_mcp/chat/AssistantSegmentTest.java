package io.github.hakjuoh.protege_mcp.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.AttributeSet;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.Element;
import javax.swing.text.StyledDocument;

/** Tests for {@link AssistantSegment} incremental streaming and final convergence. */
class AssistantSegmentTest {

    @Test
    void streamingFiftyParagraphsDoesNotRewriteSettledPrefix() {
        DefaultStyledDocument doc = new DefaultStyledDocument();
        List<Integer> removeOffsets = new ArrayList<>();
        doc.addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                removeOffsets.add(e.getOffset());
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        });

        AssistantSegment segment = new AssistantSegment();
        StringBuilder full = new StringBuilder();
        int firstParaSettledOffset = -1;
        for (int p = 0; p < 50; p++) {
            String para = (p > 0 ? "\n\n" : "") + "Paragraph " + p + " with **bold** and `code`.";
            full.append(para);
            for (int i = 0; i < para.length(); i += 7) {
                String chunk = para.substring(i, Math.min(para.length(), i + 7));
                segment.appendAndRender(doc, chunk, 13);
            }
            if (p == 1) {
                firstParaSettledOffset = doc.getLength();
                removeOffsets.clear();
            }
        }

        assertTrue(firstParaSettledOffset > 0);
        for (int offset : removeOffsets) {
            assertTrue(offset >= firstParaSettledOffset,
                    "Settled prefix was removed at offset " + offset
                            + " (< " + firstParaSettledOffset + ")");
        }

        String closed = segment.close(doc);
        assertEquals(full.toString(), closed);
        assertMatchesFullRender(doc, full.toString(), 13);
    }

    @Test
    void closeConvergesIdenticallyForCrossBlockAndUnclosedMarkdown() throws Exception {
        String[] cases = {
            "Unclosed **bold text",
            "```java\nint a = 1;\n\nint b = 2;\n",
            "Setext Heading\n---",
            "[click][r]\n\nMiddle paragraph.\n\n[r]: https://example.org"
        };

        for (String md : cases) {
            DefaultStyledDocument doc = new DefaultStyledDocument();
            AssistantSegment segment = new AssistantSegment();
            for (int i = 0; i < md.length(); i += 5) {
                segment.appendAndRender(doc, md.substring(i, Math.min(md.length(), i + 5)), 13);
            }
            assertEquals(md, segment.close(doc));
            assertMatchesFullRender(doc, md, 13);
            assertEquals(md, AssistantSegment.sourceAt(doc, 0));
        }
    }

    @Test
    void safeFreezeBoundaryNeverSplitsInsideOpenFence() {
        String insideFence = "Intro\n\n```python\ndef f():\n\n    return 1\n";
        int boundary = AssistantSegment.findSafeFreezeEnd(insideFence, 0);
        assertEquals("Intro\n\n".length(), boundary);
        assertFalse(insideFence.substring(0, boundary).contains("def f()"));

        String insideHtmlComment = "Intro\n\n<!-- comment\n\nstill comment\n";
        assertEquals("Intro\n\n".length(),
                AssistantSegment.findSafeFreezeEnd(insideHtmlComment, 0));

        String insidePre = "Intro\n\n<pre>\nline1\n\nline2\n";
        assertEquals("Intro\n\n".length(),
                AssistantSegment.findSafeFreezeEnd(insidePre, 0));
    }

    @Test
    void preservesSeparatorForInitiallyEmptyNextBlockAndKeepsSettledTablesOnClose() {
        DefaultStyledDocument doc = new DefaultStyledDocument();
        List<Integer> removeOffsets = new ArrayList<>();
        doc.addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) {}
            @Override public void changedUpdate(DocumentEvent e) {}

            @Override
            public void removeUpdate(DocumentEvent e) {
                removeOffsets.add(e.getOffset());
            }
        });

        java.util.concurrent.atomic.AtomicInteger tableCreations =
                new java.util.concurrent.atomic.AtomicInteger();
        AssistantSegment segment = new AssistantSegment();
        segment.setTableComponentFactory(model -> {
            tableCreations.incrementAndGet();
            return new javax.swing.JLabel("table");
        });

        segment.appendAndRender(doc, "First paragraph\n\n> ", 13);
        segment.appendAndRender(doc, "Quoted text", 13);
        assertEquals("First paragraph\n\n> Quoted text", segment.close(doc));
        assertMatchesFullRender(doc, "First paragraph\n\n> Quoted text", 13);

        // Multi-block with a table: close() must not rebuild the table or delete the settled prefix.
        DefaultStyledDocument tableDoc = new DefaultStyledDocument();
        tableDoc.addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) {}
            @Override public void changedUpdate(DocumentEvent e) {}

            @Override
            public void removeUpdate(DocumentEvent e) {
                throw new AssertionError("Unexpected removal during close at offset " + e.getOffset());
            }
        });
        AssistantSegment tableSeg = new AssistantSegment();
        tableSeg.setTableComponentFactory(model -> {
            tableCreations.incrementAndGet();
            return new javax.swing.JLabel("table");
        });
        tableCreations.set(0);
        String md = "| A | B |\n| - | - |\n| 1 | 2 |\n\nAfter table";
        tableSeg.appendAndRender(tableDoc, "| A | B |\n| - | - |\n| 1 | 2 |\n\n", 13);
        int tablesBeforeTail = tableCreations.get();
        assertEquals(1, tablesBeforeTail);
        tableSeg.appendAndRender(tableDoc, "After table", 13);
        assertEquals(md, tableSeg.close(tableDoc));
        assertEquals(1, tableCreations.get());
    }

    private static void assertMatchesFullRender(
            StyledDocument doc, String markdown, int baseFontSize) {
        List<ChatMarkdown.Run> expected = ChatMarkdown.render(markdown, baseFontSize);
        StringBuilder expectedText = new StringBuilder();
        for (ChatMarkdown.Run run : expected) {
            expectedText.append(run.text());
        }
        try {
            assertEquals(expectedText.toString(), doc.getText(0, doc.getLength()));
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }

        int pos = 0;
        for (ChatMarkdown.Run run : expected) {
            for (int i = 0; i < run.text().length(); i++) {
                Element el = doc.getCharacterElement(pos + i);
                AttributeSet actual = el.getAttributes();
                java.util.Enumeration<?> names = run.attributes().getAttributeNames();
                while (names.hasMoreElements()) {
                    Object key = names.nextElement();
                    assertEquals(run.attributes().getAttribute(key), actual.getAttribute(key),
                            "Mismatch for attribute " + key + " at offset " + (pos + i));
                }
            }
            pos += run.text().length();
        }
    }
}
