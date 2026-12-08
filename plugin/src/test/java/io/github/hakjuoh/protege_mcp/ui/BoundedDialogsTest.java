package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.awt.Dimension;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.ScrollPaneConstants;

@ExtendWith(EdtTestExtension.class)
class BoundedDialogsTest {

    @Test
    void longSingleLineAndXmlStubAreWrappedAndBounded() {
        String longSingleLine = "Could not load ontology document:\n"
                + "/Users/example/very/deep/workspace/path/ontologies/era.ttl\n\n"
                + "remote import 'http://www.opengis.net/ont/geosparql#' was required, "
                + "but no project policy is loaded and remote fetches are denied. "
                + "details=".concat("x".repeat(1_500))
                + "\n<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<catalog prefer=\"public\" xmlns=\"urn:oasis:names:tc:entity:xmlns:xml:catalog\">\n"
                + "  <uri name=\"http://www.opengis.net/ont/geosparql#\" uri=\"imports/import-1.owl\"/>\n"
                + "</catalog>";

        JScrollPane scroll = BoundedDialogs.createMessageScrollPane(
                null, longSingleLine, "Open Ontology");
        Dimension pref = scroll.getPreferredSize();
        assertTrue(pref.width <= BoundedDialogs.DEFAULT_MAX_WIDTH,
                "width should be bounded: " + pref.width);
        assertTrue(pref.height <= BoundedDialogs.DEFAULT_MAX_HEIGHT,
                "height should be bounded: " + pref.height);
        assertEquals(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER,
                scroll.getHorizontalScrollBarPolicy());
        assertFalse(scroll.isOpaque());
        assertFalse(scroll.getViewport().isOpaque());
        assertEquals(null, scroll.getViewportBorder());
        assertNotNull(scroll.getBorder());
        assertEquals(new java.awt.Insets(0, 0, 0, 0), scroll.getBorder().getBorderInsets(scroll));

        JTextArea area = (JTextArea) scroll.getViewport().getView();
        assertNotNull(area);
        assertFalse(area.isEditable());
        assertFalse(area.isOpaque());
        assertTrue(area.getLineWrap());
        assertTrue(area.getWrapStyleWord());
        assertEquals(0, area.getCaretPosition());
        assertEquals("Open Ontology", area.getAccessibleContext().getAccessibleName());
        assertEquals(longSingleLine, area.getText());
    }

    @Test
    void manyLinesAreClampedToMaxHeight() {
        String manyLines = "line\n".repeat(200);
        JScrollPane scroll = BoundedDialogs.createMessageScrollPane(null, manyLines, "Error");
        Dimension pref = scroll.getPreferredSize();
        assertTrue(pref.width <= BoundedDialogs.DEFAULT_MAX_WIDTH);
        assertTrue(pref.height <= BoundedDialogs.DEFAULT_MAX_HEIGHT,
                "height should be clamped: " + pref.height);
    }

    @Test
    void shortMessageHasCompactHeight() {
        JScrollPane scroll = BoundedDialogs.createMessageScrollPane(
                null, "Short error message.", "Error");
        Dimension pref = scroll.getPreferredSize();
        assertTrue(pref.height >= BoundedDialogs.MIN_HEIGHT);
        assertTrue(pref.height < BoundedDialogs.DEFAULT_MAX_HEIGHT,
                "short message should stay compact: " + pref.height);
    }

    @Test
    void optionPaneFactoriesWrapScrollPaneWithFullText() {
        JOptionPane msgPane = BoundedDialogs.createMessageOptionPane(
                null, "Message body", "Title", JOptionPane.ERROR_MESSAGE);
        assertTrue(msgPane.getMessage() instanceof JScrollPane);
        JTextArea msgArea = (JTextArea) ((JScrollPane) msgPane.getMessage()).getViewport().getView();
        assertEquals("Message body", msgArea.getText());
        assertEquals(JOptionPane.ERROR_MESSAGE, msgPane.getMessageType());

        JOptionPane confirmPane = BoundedDialogs.createConfirmOptionPane(
                null, "Confirm body", "Confirm",
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        assertTrue(confirmPane.getMessage() instanceof JScrollPane);
        JTextArea confirmArea = (JTextArea) ((JScrollPane) confirmPane.getMessage())
                .getViewport().getView();
        assertEquals("Confirm body", confirmArea.getText());
        assertEquals(JOptionPane.YES_NO_OPTION, confirmPane.getOptionType());
        assertEquals(JOptionPane.QUESTION_MESSAGE, confirmPane.getMessageType());
    }
}
