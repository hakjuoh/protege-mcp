package io.github.hakjuoh.protege_mcp.ui;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import io.github.hakjuoh.protege_mcp.tools.WriteConfirmer;

/**
 * The runtime {@link WriteConfirmer}: a modal Swing confirmation parented to the Protégé workspace
 * frame, rendered inside a bounded scroll pane, brought to the front, and guarded by a fail-closed
 * timeout.
 */
public final class SwingWriteConfirmer implements WriteConfirmer {

    static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;
    private static final String ALLOW_OPTION = "Allow";
    private static final String DENY_OPTION = "Deny";

    @FunctionalInterface
    interface PromptRunner {
        void show(Component owner, String summary, long timeoutMillis,
                CompletableFuture<Boolean> outcome);
    }

    private final Supplier<Component> ownerSupplier;
    private final long timeoutMillis;
    private final PromptRunner promptRunner;

    public SwingWriteConfirmer() {
        this(() -> null, DEFAULT_TIMEOUT_MILLIS);
    }

    public SwingWriteConfirmer(Supplier<Component> ownerSupplier) {
        this(ownerSupplier, DEFAULT_TIMEOUT_MILLIS);
    }

    SwingWriteConfirmer(Supplier<Component> ownerSupplier, long timeoutMillis) {
        this(ownerSupplier, timeoutMillis, SwingWriteConfirmer::showModalDialog);
    }

    SwingWriteConfirmer(Supplier<Component> ownerSupplier, long timeoutMillis,
            PromptRunner promptRunner) {
        this.ownerSupplier = Objects.requireNonNull(ownerSupplier);
        this.timeoutMillis = timeoutMillis;
        this.promptRunner = Objects.requireNonNull(promptRunner);
    }

    @Override
    public boolean confirm(String summary) {
        CompletableFuture<Boolean> outcome = new CompletableFuture<>();
        if (SwingUtilities.isEventDispatchThread()) {
            promptRunner.show(safeOwner(), summary, timeoutMillis, outcome);
            return outcome.getNow(false);
        }
        SwingUtilities.invokeLater(() -> promptRunner.show(safeOwner(), summary, timeoutMillis, outcome));
        try {
            if (timeoutMillis > 0) {
                return Boolean.TRUE.equals(
                        outcome.get(timeoutMillis + 2_000L, TimeUnit.MILLISECONDS));
            }
            return Boolean.TRUE.equals(outcome.get());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            outcome.cancel(true);
            return false;
        } catch (Exception e) {
            outcome.cancel(true);
            return false;
        }
    }

    private Component safeOwner() {
        try {
            return ownerSupplier.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    static JScrollPane createSummaryScrollPane(String summary) {
        JTextArea area = new JTextArea("An MCP client requests this action:\n\n"
                + (summary == null ? "" : summary));
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setCaretPosition(0);
        area.getAccessibleContext().setAccessibleName("Write confirmation details");
        JScrollPane scroll = new JScrollPane(area);
        scroll.setPreferredSize(new Dimension(520, 220));
        return scroll;
    }

    static JDialog buildDialog(Component owner, String summary, JOptionPane optionPane) {
        Window ownerWindow = owner == null ? null
                : (owner instanceof Window w ? w : SwingUtilities.getWindowAncestor(owner));
        if (ownerWindow != null && ownerWindow.isDisplayable()) {
            ownerWindow.toFront();
        }
        JDialog dialog = optionPane.createDialog(ownerWindow, "protege-mcp — confirm write");
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.toFront();
        return dialog;
    }

    static JOptionPane createOptionPane(String summary) {
        Object[] options = {ALLOW_OPTION, DENY_OPTION};
        JOptionPane optionPane = new JOptionPane(
                createSummaryScrollPane(summary),
                JOptionPane.WARNING_MESSAGE,
                JOptionPane.YES_NO_OPTION,
                null,
                options,
                DENY_OPTION);
        return optionPane;
    }

    private static void showModalDialog(Component owner, String summary, long timeoutMillis,
            CompletableFuture<Boolean> outcome) {
        if (outcome.isDone()) {
            return;
        }
        JOptionPane optionPane = createOptionPane(summary);
        JDialog dialog = buildDialog(owner, summary, optionPane);
        AtomicBoolean timedOut = new AtomicBoolean(false);
        AtomicReference<Timer> timerRef = new AtomicReference<>();

        if (timeoutMillis > 0 && timeoutMillis <= Integer.MAX_VALUE) {
            Timer timer = new Timer((int) timeoutMillis, e -> {
                timedOut.set(true);
                outcome.complete(false);
                dialog.dispose();
            });
            timer.setRepeats(false);
            timerRef.set(timer);
            timer.start();
        }

        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                Timer t = timerRef.get();
                if (t != null) {
                    t.stop();
                }
            }
        });
        outcome.whenComplete((ignored, err) -> {
            if (outcome.isCancelled()) {
                SwingUtilities.invokeLater(dialog::dispose);
            }
        });

        try {
            dialog.setVisible(true);
            if (timedOut.get() || outcome.isDone()) {
                outcome.complete(false);
                return;
            }
            outcome.complete(ALLOW_OPTION.equals(optionPane.getValue()));
        } finally {
            Timer t = timerRef.get();
            if (t != null) {
                t.stop();
            }
        }
    }
}
