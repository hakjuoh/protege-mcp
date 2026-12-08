package io.github.hakjuoh.protege_mcp.ui;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;

interface OpenProgressHandle {
    OpenProgressHandle NO_OP = new OpenProgressHandle() {
        @Override
        public void update(String status, int completed, int total) {}

        @Override
        public void hideForPrompt() {}

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void close() {}
    };

    void update(String status, int completed, int total);

    void hideForPrompt();

    boolean isCancelled();

    void close();
}

/**
 * Modeless, non-blocking progress dialog shown while opening an ontology from Project Explorer
 * and resolving/downloading external imports.
 */
final class OntologyOpenProgressDialog implements OpenProgressHandle {

    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Component owner;
    private final String fileName;

    private JDialog dialog;
    private JLabel titleLabel;
    private JTextArea statusArea;
    private JProgressBar progressBar;
    private JLabel elapsedLabel;
    private JLabel countLabel;
    private JButton cancelButton;
    private Timer elapsedTimer;
    private long startNanos;

    OntologyOpenProgressDialog(Component owner, Path documentPath) {
        this.owner = owner;
        this.fileName = documentPath != null && documentPath.getFileName() != null
                ? documentPath.getFileName().toString()
                : "Ontology";
    }

    @Override
    public void update(String status, int completed, int total) {
        if (closed.get()) {
            return;
        }
        runOnEdt(() -> {
            if (closed.get()) {
                return;
            }
            ensureBuilt();
            if (!cancelled.get()) {
                statusArea.setText(status == null ? "" : status);
            }
            if (total > 1) {
                int clamped = Math.max(0, Math.min(completed, total));
                progressBar.setIndeterminate(false);
                progressBar.setMaximum(total);
                progressBar.setValue(clamped);
                progressBar.setStringPainted(false);
                countLabel.setText(clamped + " / " + total);
            } else {
                progressBar.setStringPainted(false);
                progressBar.setIndeterminate(true);
                countLabel.setText("");
            }
            if (!dialog.isVisible()) {
                dialog.pack();
                dialog.setLocationRelativeTo(ownerWindow());
                dialog.setVisible(true);
            }
            if (elapsedTimer != null && !elapsedTimer.isRunning()) {
                elapsedTimer.start();
            }
        });
    }

    @Override
    public void hideForPrompt() {
        if (closed.get()) {
            return;
        }
        runOnEdt(() -> {
            if (dialog != null && dialog.isVisible()) {
                dialog.setVisible(false);
            }
        });
    }

    @Override
    public boolean isCancelled() {
        return cancelled.get();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        runOnEdt(() -> {
            if (elapsedTimer != null) {
                elapsedTimer.stop();
                elapsedTimer = null;
            }
            if (dialog != null) {
                dialog.setVisible(false);
                dialog.dispose();
            }
        });
    }

    void requestCancel() {
        if (!cancelled.compareAndSet(false, true)) {
            return;
        }
        runOnEdt(() -> {
            if (cancelButton != null) {
                cancelButton.setEnabled(false);
            }
            if (statusArea != null) {
                statusArea.setText("Cancelling…");
            }
        });
    }

    private void ensureBuilt() {
        if (dialog != null) {
            return;
        }
        Window parentWindow = ownerWindow();
        dialog = new JDialog(parentWindow, "Opening Ontology", Dialog.ModalityType.MODELESS);
        dialog.setResizable(false);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                requestCancel();
            }
        });

        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        titleLabel = new JLabel(fileName);
        titleLabel.setFont(titleLabel.getFont().deriveFont(Font.BOLD));
        content.add(titleLabel, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout(0, 8));
        statusArea = new JTextArea("Preparing…");
        statusArea.setEditable(false);
        statusArea.setFocusable(false);
        statusArea.setLineWrap(true);
        statusArea.setWrapStyleWord(true);
        statusArea.setOpaque(false);
        statusArea.setBorder(BorderFactory.createEmptyBorder());
        statusArea.setFont(new JLabel().getFont());
        statusArea.setForeground(new JLabel().getForeground());
        statusArea.setPreferredSize(new Dimension(400, 56));
        center.add(statusArea, BorderLayout.CENTER);

        progressBar = new JProgressBar();
        progressBar.setIndeterminate(true);
        progressBar.setPreferredSize(new Dimension(400, progressBar.getPreferredSize().height));

        JPanel metaRow = new JPanel(new BorderLayout(8, 0));
        elapsedLabel = new JLabel("Elapsed: 0s");
        countLabel = new JLabel("");
        metaRow.add(elapsedLabel, BorderLayout.WEST);
        metaRow.add(countLabel, BorderLayout.EAST);

        JPanel progressBlock = new JPanel(new BorderLayout(0, 6));
        progressBlock.add(progressBar, BorderLayout.NORTH);
        progressBlock.add(metaRow, BorderLayout.SOUTH);
        center.add(progressBlock, BorderLayout.SOUTH);
        content.add(center, BorderLayout.CENTER);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        cancelButton = new JButton("Cancel");
        cancelButton.addActionListener(e -> requestCancel());
        footer.add(cancelButton);
        content.add(footer, BorderLayout.SOUTH);

        dialog.setContentPane(content);
        dialog.pack();
        dialog.setLocationRelativeTo(parentWindow);

        startNanos = System.nanoTime();
        elapsedTimer = new Timer(1_000, e -> {
            if (!closed.get() && elapsedLabel != null) {
                long secs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000_000L);
                elapsedLabel.setText("Elapsed: " + secs + "s");
            }
        });
    }

    private Window ownerWindow() {
        return owner == null ? null : SwingUtilities.getWindowAncestor(owner);
    }

    private static void runOnEdt(Runnable task) {
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            SwingUtilities.invokeLater(task);
        }
    }

    JDialog dialog() {
        return dialog;
    }

    JTextArea statusArea() {
        return statusArea;
    }

    JProgressBar progressBar() {
        return progressBar;
    }

    JButton cancelButton() {
        return cancelButton;
    }

    JLabel elapsedLabel() {
        return elapsedLabel;
    }

    JLabel countLabel() {
        return countLabel;
    }
}
