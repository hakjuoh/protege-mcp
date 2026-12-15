package io.github.hakjuoh.protege_mcp.ui;

import java.awt.Dimension;
import java.awt.Insets;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;

import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Two-slot responsive top bar that places left and right components on one row when space permits
 * and wraps the right component onto a second row below a narrow width threshold.
 */
final class ResponsiveTopBar extends JPanel {

    private static final long serialVersionUID = 1L;
    private final JComponent left;
    private final JComponent right;

    ResponsiveTopBar(JComponent left, JComponent right) {
        this.left = left;
        this.right = right;
        setLayout(null);
        setOpaque(false);
        add(left);
        add(right);
        addComponentListener(new ComponentAdapter() {
            private boolean lastWrapped = false;

            @Override
            public void componentResized(ComponentEvent e) {
                boolean wrapped = isWrapped(getWidth());
                if (wrapped != lastWrapped) {
                    lastWrapped = wrapped;
                    revalidate();
                    repaint();
                }
            }
        });
    }

    boolean isWrapped(int width) {
        int leftW = left.getPreferredSize().width;
        int rightW = right.getPreferredSize().width;
        return width > 0 && width < (leftW + rightW + 8);
    }

    @Override
    public Dimension getPreferredSize() {
        int leftW = left.getPreferredSize().width;
        int rightW = right.getPreferredSize().width;
        int leftH = left.getPreferredSize().height;
        int rightH = right.getPreferredSize().height;
        int rowH = Math.max(leftH, rightH);
        int parentW = getWidth();
        if (parentW == 0 && getParent() != null) {
            parentW = getParent().getWidth();
        }
        if (isWrapped(parentW)) {
            return new Dimension(Math.max(leftW, rightW), rowH * 2 + 4);
        }
        return new Dimension(leftW + rightW + 8, rowH);
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public void doLayout() {
        Insets insets = getInsets();
        int availW = getWidth() - insets.left - insets.right;
        int leftW = left.getPreferredSize().width;
        int rightW = right.getPreferredSize().width;
        int leftH = left.getPreferredSize().height;
        int rightH = right.getPreferredSize().height;
        int rowH = Math.max(leftH, rightH);

        if (isWrapped(availW)) {
            left.setBounds(insets.left, insets.top, Math.min(leftW, availW), leftH);
            right.setBounds(insets.left, insets.top + rowH + 4, Math.min(rightW, availW), rightH);
        } else {
            left.setBounds(insets.left, insets.top + (rowH - leftH) / 2, leftW, leftH);
            int rightX = insets.left + availW - rightW;
            right.setBounds(Math.max(insets.left + leftW + 6, rightX), insets.top + (rowH - rightH) / 2, rightW, rightH);
        }
    }
}
