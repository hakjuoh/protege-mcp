package io.github.hakjuoh.protege_mcp.ui;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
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

import io.github.hakjuoh.protege_mcp.oauth.OAuthServlet;

/**
 * Out-of-band human confirmation gate for OAuth authorization requests: prompts in the active
 * Protégé workspace window and fails closed in headless environments or on timeout/dismissal.
 */
public final class SwingOAuthConsentApprover implements OAuthServlet.ConsentApprover {

    static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;
    private static final String ALLOW_OPTION = "Allow";
    private static final String DENY_OPTION = "Deny";

    private final Supplier<Component> ownerSupplier;
    private final long timeoutMillis;

    public SwingOAuthConsentApprover(Supplier<Component> ownerSupplier) {
        this(ownerSupplier, DEFAULT_TIMEOUT_MILLIS);
    }

    SwingOAuthConsentApprover(Supplier<Component> ownerSupplier, long timeoutMillis) {
        this.ownerSupplier = Objects.requireNonNull(ownerSupplier, "ownerSupplier");
        this.timeoutMillis = timeoutMillis;
    }

    @Override
    public boolean approve(OAuthServlet.ConsentRequest request) {
        if (request == null || GraphicsEnvironment.isHeadless()) {
            return false;
        }
        String summary = formatSummary(request);
        CompletableFuture<Boolean> outcome = new CompletableFuture<>();
        AtomicReference<Runnable> disposeDialog = new AtomicReference<>();
        if (SwingUtilities.isEventDispatchThread()) {
            showModalDialog(safeOwner(), summary, timeoutMillis, outcome, disposeDialog);
            return Boolean.TRUE.equals(outcome.getNow(false));
        }
        SwingUtilities.invokeLater(() -> {
            if (!outcome.isDone()) {
                showModalDialog(safeOwner(), summary, timeoutMillis, outcome, disposeDialog);
            }
        });
        try {
            if (timeoutMillis > 0) {
                return Boolean.TRUE.equals(
                        outcome.get(timeoutMillis + 2_000L, TimeUnit.MILLISECONDS));
            }
            return Boolean.TRUE.equals(outcome.get());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            outcome.cancel(true);
            Runnable dispose = disposeDialog.get();
            if (dispose != null) {
                SwingUtilities.invokeLater(dispose);
            }
            return false;
        } catch (Exception e) {
            outcome.cancel(true);
            Runnable dispose = disposeDialog.get();
            if (dispose != null) {
                SwingUtilities.invokeLater(dispose);
            }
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

    private static String formatSummary(OAuthServlet.ConsentRequest request) {
        StringBuilder sb = new StringBuilder();
        sb.append("An application is requesting OAuth access to Protégé MCP:\n\n");
        sb.append("Client: ").append(request.clientName()).append(" (").append(request.clientId()).append(")\n");
        sb.append("Redirect URI: ").append(request.redirectUri()).append('\n');
        sb.append("Scope: ").append(request.scope() == null || request.scope().isBlank()
                ? "mcp (default)" : request.scope()).append("\n\n");
        sb.append("Capabilities:\n");
        request.capabilities().stream().sorted().forEach(cap -> sb.append("  - ").append(cap).append('\n'));
        return sb.toString();
    }

    private static void showModalDialog(Component owner, String summary, long timeoutMillis,
            CompletableFuture<Boolean> outcome, AtomicReference<Runnable> disposeDialog) {
        JTextArea area = new JTextArea(summary);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        area.setBorder(null);
        JScrollPane scroll = new JScrollPane(area);
        scroll.setPreferredSize(new Dimension(460, 220));
        scroll.setBorder(null);

        Object[] options = {ALLOW_OPTION, DENY_OPTION};
        JOptionPane pane = new JOptionPane(
                scroll,
                JOptionPane.WARNING_MESSAGE,
                JOptionPane.YES_NO_OPTION,
                null,
                options,
                DENY_OPTION);
        JDialog dialog = pane.createDialog(owner, "Authorize Protégé MCP Client");
        dialog.setAlwaysOnTop(true);

        AtomicBoolean settled = new AtomicBoolean(false);
        AtomicReference<Timer> timerRef = new AtomicReference<>();
        Runnable finish = () -> {
            if (!settled.compareAndSet(false, true)) {
                return;
            }
            Timer timer = timerRef.get();
            if (timer != null) {
                timer.stop();
            }
            Object value = pane.getValue();
            outcome.complete(ALLOW_OPTION.equals(value));
            dialog.dispose();
        };
        if (disposeDialog != null) {
            disposeDialog.set(finish);
        }

        if (timeoutMillis > 0) {
            Timer timer = new Timer((int) Math.min(Integer.MAX_VALUE, timeoutMillis), e -> {
                pane.setValue(DENY_OPTION);
                finish.run();
            });
            timer.setRepeats(false);
            timerRef.set(timer);
            timer.start();
        }
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                Window w = SwingUtilities.getWindowAncestor(dialog);
                if (w != null) {
                    w.toFront();
                }
            }

            @Override
            public void windowClosing(WindowEvent e) {
                pane.setValue(DENY_OPTION);
                finish.run();
            }
        });
        dialog.setVisible(true);
        finish.run();
    }
}
