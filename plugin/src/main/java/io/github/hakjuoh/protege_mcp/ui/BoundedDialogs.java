package io.github.hakjuoh.protege_mcp.ui;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.Rectangle;

import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.ScrollPaneConstants;

/**
 * Screen-bounded, line-wrapped Swing message and confirmation dialogs so long paths,
 * stack/validation messages, and XML stubs never overflow horizontally or vertically.
 */
final class BoundedDialogs {

    static final int DEFAULT_MAX_WIDTH = 540;
    static final int MIN_WIDTH = 240;
    static final int DEFAULT_MAX_HEIGHT = 340;
    static final int MIN_HEIGHT = 64;

    private BoundedDialogs() { }

    static JScrollPane createMessageScrollPane(
            Component owner, String message, String accessibleName) {
        JTextArea area = new JTextArea(message == null ? "" : message);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        JLabel defaults = new JLabel();
        area.setFont(defaults.getFont());
        area.setForeground(defaults.getForeground());
        area.setOpaque(false);
        area.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        area.setCaretPosition(0);
        if (accessibleName != null && !accessibleName.isBlank()) {
            area.getAccessibleContext().setAccessibleName(accessibleName);
        }

        GraphicsConfiguration configuration = owner == null ? null : owner.getGraphicsConfiguration();
        Rectangle bounds = configuration == null
                ? new Rectangle(0, 0, 1024, 768)
                : configuration.getBounds();
        int maxWidth = Math.max(
                MIN_WIDTH,
                Math.min(DEFAULT_MAX_WIDTH, bounds.width - Math.min(200, bounds.width / 4)));
        int maxHeight = Math.max(
                120,
                Math.min(DEFAULT_MAX_HEIGHT, bounds.height - Math.min(240, bounds.height / 3)));

        int measureWidth = Math.max(120, maxWidth - 28);
        area.setSize(new Dimension(measureWidth, Short.MAX_VALUE));
        int prefHeight = Math.max(
                MIN_HEIGHT,
                Math.min(maxHeight, area.getPreferredSize().height + 16));

        JScrollPane scroll = new JScrollPane(
                area,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setViewportBorder(null);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setPreferredSize(new Dimension(maxWidth, prefHeight));
        scroll.setMaximumSize(new Dimension(maxWidth, maxHeight));
        return scroll;
    }

    static JOptionPane createMessageOptionPane(
            Component owner, String message, String title, int messageType) {
        return new JOptionPane(createMessageScrollPane(owner, message, title), messageType);
    }

    static void showMessageDialog(
            Component owner, String message, String title, int messageType) {
        JOptionPane pane = createMessageOptionPane(owner, message, title, messageType);
        JDialog dialog = pane.createDialog(owner, title);
        dialog.setResizable(true);
        dialog.setVisible(true);
        dialog.dispose();
    }

    static JOptionPane createConfirmOptionPane(
            Component owner, String message, String title, int optionType, int messageType) {
        return new JOptionPane(
                createMessageScrollPane(owner, message, title), messageType, optionType);
    }

    static int showConfirmDialog(
            Component owner, String message, String title, int optionType, int messageType) {
        JOptionPane pane = createConfirmOptionPane(owner, message, title, optionType, messageType);
        JDialog dialog = pane.createDialog(owner, title);
        dialog.setResizable(true);
        dialog.setVisible(true);
        dialog.dispose();
        Object value = pane.getValue();
        return value instanceof Integer selected ? selected : JOptionPane.CLOSED_OPTION;
    }

    static JOptionPane createOptionPane(
            Component owner,
            String message,
            String title,
            int messageType,
            Object[] options,
            Object initialValue) {
        return new JOptionPane(
                createMessageScrollPane(owner, message, title),
                messageType,
                JOptionPane.DEFAULT_OPTION,
                null,
                options,
                initialValue);
    }

    static int showOptionDialog(
            Component owner,
            String message,
            String title,
            int messageType,
            Object[] options,
            Object initialValue) {
        JOptionPane pane = createOptionPane(
                owner, message, title, messageType, options, initialValue);
        JDialog dialog = pane.createDialog(owner, title);
        dialog.setResizable(true);
        dialog.setVisible(true);
        dialog.dispose();
        Object selected = pane.getValue();
        if (selected == null || options == null) {
            return JOptionPane.CLOSED_OPTION;
        }
        for (int i = 0; i < options.length; i++) {
            if (options[i] != null && options[i].equals(selected)) {
                return i;
            }
        }
        return JOptionPane.CLOSED_OPTION;
    }
}
