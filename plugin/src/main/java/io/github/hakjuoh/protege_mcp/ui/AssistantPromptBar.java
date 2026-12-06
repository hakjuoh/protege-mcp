package io.github.hakjuoh.protege_mcp.ui;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/**
 * Inline, non-modal docked prompt bar rendered above the chat composer for interactive Assistant
 * write confirmations, narrow capability escalations, and {@code ask_user_choice} questions.
 */
final class AssistantPromptBar extends JPanel implements InteractivePromptGateway {

    private static final long serialVersionUID = 1L;
    static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;

    private sealed interface PendingPrompt permits WritePrompt, CapabilityPrompt, ChoicePrompt {
        String grantId();

        void cancel();
    }

    private record WritePrompt(
            String grantId,
            String summary,
            CompletableFuture<WriteDecision> future) implements PendingPrompt {
        @Override
        public void cancel() {
            future.complete(WriteDecision.DENY);
        }
    }

    private record CapabilityPrompt(
            String grantId,
            String capability,
            String target,
            String reason,
            CompletableFuture<CapabilityDecision> future) implements PendingPrompt {
        @Override
        public void cancel() {
            future.complete(CapabilityDecision.DENY);
        }
    }

    private record ChoicePrompt(
            String grantId,
            ChoiceRequest request,
            CompletableFuture<ChoiceResponse> future) implements PendingPrompt {
        @Override
        public void cancel() {
            future.complete(new ChoiceResponse(false, null, null, null, "cancelled"));
        }
    }

    private final Predicate<AuthenticatedPrincipal> principalFilter;
    private final long timeoutMillis;
    private final BooleanSupplier disposedSupplier;
    private final Runnable onGrantStateChanged;
    private final Deque<PendingPrompt> queue = new ArrayDeque<>();

    private final JLabel headerLabel = new JLabel();
    private final JLabel bodyLabel = new JLabel();
    private final JPanel buttonsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
    private final JTextField customInputField = new JTextField(24);
    private final JPanel customRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));

    AssistantPromptBar(
            Predicate<AuthenticatedPrincipal> principalFilter,
            BooleanSupplier disposedSupplier,
            Runnable onGrantStateChanged) {
        this(principalFilter, disposedSupplier, onGrantStateChanged, DEFAULT_TIMEOUT_MILLIS);
    }

    AssistantPromptBar(
            Predicate<AuthenticatedPrincipal> principalFilter,
            BooleanSupplier disposedSupplier,
            Runnable onGrantStateChanged,
            long timeoutMillis) {
        super(new BorderLayout(4, 4));
        this.principalFilter = Objects.requireNonNull(principalFilter, "principalFilter");
        this.disposedSupplier = disposedSupplier != null ? disposedSupplier : () -> false;
        this.onGrantStateChanged = onGrantStateChanged;
        this.timeoutMillis = timeoutMillis;

        ChatPalette palette = ChatPalette.forComponent(this);
        setOpaque(true);
        setBackground(palette.surface);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 1, 1, 1, palette.border),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));

        JPanel textBox = new JPanel();
        textBox.setLayout(new BoxLayout(textBox, BoxLayout.Y_AXIS));
        textBox.setOpaque(false);
        headerLabel.setFont(headerLabel.getFont().deriveFont(Font.BOLD, 12f));
        headerLabel.setForeground(palette.accent);
        bodyLabel.setForeground(palette.text);
        textBox.add(headerLabel);
        textBox.add(Box.createVerticalStrut(2));
        textBox.add(bodyLabel);

        buttonsPanel.setOpaque(false);
        customRow.setOpaque(false);
        customRow.add(new JLabel("Custom:"));
        customRow.add(customInputField);
        customRow.setVisible(false);

        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.add(customRow, BorderLayout.NORTH);
        south.add(buttonsPanel, BorderLayout.CENTER);

        add(textBox, BorderLayout.NORTH);
        add(south, BorderLayout.CENTER);
        setVisible(false);
    }

    @Override
    public boolean handles(AuthenticatedPrincipal principal) {
        return !disposedSupplier.getAsBoolean()
                && principal != null
                && principalFilter.test(principal);
    }

    @Override
    public WriteDecision confirmWrite(AuthenticatedPrincipal principal, String summary) {
        if (!handles(principal)) {
            return WriteDecision.DENY;
        }
        CompletableFuture<WriteDecision> future = new CompletableFuture<>();
        WritePrompt prompt = new WritePrompt(principal.grantId(), summary, future);
        enqueue(prompt);
        try {
            return future.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            future.complete(WriteDecision.DENY);
            return WriteDecision.DENY;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            future.complete(WriteDecision.DENY);
            return WriteDecision.DENY;
        } catch (ExecutionException ex) {
            return WriteDecision.DENY;
        } finally {
            removeAndRefresh(prompt);
        }
    }

    @Override
    public CapabilityDecision confirmCapability(
            AuthenticatedPrincipal principal,
            String capability,
            String target,
            String reason) {
        if (!handles(principal)) {
            return CapabilityDecision.DENY;
        }
        CompletableFuture<CapabilityDecision> future = new CompletableFuture<>();
        CapabilityPrompt prompt = new CapabilityPrompt(
                principal.grantId(), capability, target, reason, future);
        enqueue(prompt);
        try {
            CapabilityDecision decision = future.get(timeoutMillis, TimeUnit.MILLISECONDS);
            if (decision == CapabilityDecision.ALLOW_SESSION && onGrantStateChanged != null) {
                SwingUtilities.invokeLater(onGrantStateChanged);
            }
            return decision;
        } catch (TimeoutException ex) {
            future.complete(CapabilityDecision.DENY);
            return CapabilityDecision.DENY;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            future.complete(CapabilityDecision.DENY);
            return CapabilityDecision.DENY;
        } catch (ExecutionException ex) {
            return CapabilityDecision.DENY;
        } finally {
            removeAndRefresh(prompt);
        }
    }

    @Override
    public ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request) {
        if (!handles(principal) || request == null) {
            return new ChoiceResponse(false, null, null, null, "unavailable");
        }
        CompletableFuture<ChoiceResponse> future = new CompletableFuture<>();
        ChoicePrompt prompt = new ChoicePrompt(principal.grantId(), request, future);
        enqueue(prompt);
        try {
            return future.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            ChoiceResponse timeout = new ChoiceResponse(false, null, null, null, "timeout");
            future.complete(timeout);
            return timeout;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            ChoiceResponse interrupted = new ChoiceResponse(false, null, null, null, "interrupted");
            future.complete(interrupted);
            return interrupted;
        } catch (ExecutionException ex) {
            return new ChoiceResponse(false, null, null, null, "error");
        } finally {
            removeAndRefresh(prompt);
        }
    }

    void cancelPendingForGrant(String grantId) {
        if (grantId == null) {
            return;
        }
        synchronized (queue) {
            queue.removeIf(prompt -> {
                if (grantId.equals(prompt.grantId())) {
                    prompt.cancel();
                    return true;
                }
                return false;
            });
        }
        scheduleRefresh();
    }

    void cancelAllPending() {
        synchronized (queue) {
            while (!queue.isEmpty()) {
                queue.pollFirst().cancel();
            }
        }
        scheduleRefresh();
    }

    int queueSize() {
        synchronized (queue) {
            return queue.size();
        }
    }

    JTextField customInputField() {
        return customInputField;
    }

    List<JButton> buttons() {
        List<JButton> list = new ArrayList<>();
        for (int i = 0; i < buttonsPanel.getComponentCount(); i++) {
            if (buttonsPanel.getComponent(i) instanceof JButton b) {
                list.add(b);
            }
        }
        return list;
    }

    private void enqueue(PendingPrompt prompt) {
        synchronized (queue) {
            queue.addLast(prompt);
        }
        scheduleRefresh();
    }

    private void removeAndRefresh(PendingPrompt prompt) {
        synchronized (queue) {
            queue.remove(prompt);
        }
        scheduleRefresh();
    }

    private void scheduleRefresh() {
        if (SwingUtilities.isEventDispatchThread()) {
            refreshCard();
        } else {
            SwingUtilities.invokeLater(this::refreshCard);
        }
    }

    private void refreshCard() {
        PendingPrompt head;
        int total;
        synchronized (queue) {
            head = queue.peekFirst();
            total = queue.size();
        }
        buttonsPanel.removeAll();
        customRow.setVisible(false);
        customInputField.setText("");

        if (head == null) {
            setVisible(false);
            revalidate();
            repaint();
            return;
        }

        String queueSuffix = total > 1 ? " (1 of " + total + " pending)" : "";
        if (head instanceof WritePrompt wp) {
            headerLabel.setText("Confirm Ontology Write" + queueSuffix);
            bodyLabel.setText(wp.summary() == null ? "Allow ontology modification?" : wp.summary());
            addButton("Allow once", () -> completeAndAdvance(wp, () -> wp.future().complete(WriteDecision.ALLOW_ONCE)));
            addButton("Allow for this turn", () -> completeAndAdvance(wp, () -> wp.future().complete(WriteDecision.ALLOW_TURN)));
            addButton("Deny", () -> completeAndAdvance(wp, () -> wp.future().complete(WriteDecision.DENY)));
        } else if (head instanceof CapabilityPrompt cp) {
            headerLabel.setText("Approve Scoped Capability: " + cp.capability() + queueSuffix);
            bodyLabel.setText("Target: " + cp.target());
            addButton("Allow once", () -> completeAndAdvance(cp, () -> cp.future().complete(CapabilityDecision.ALLOW_ONCE)));
            addButton("Allow for this session", () -> completeAndAdvance(cp, () -> cp.future().complete(CapabilityDecision.ALLOW_SESSION)));
            addButton("Deny", () -> completeAndAdvance(cp, () -> cp.future().complete(CapabilityDecision.DENY)));
        } else if (head instanceof ChoicePrompt ch) {
            ChoiceRequest req = ch.request();
            headerLabel.setText("Assistant Question" + queueSuffix);
            bodyLabel.setText(req.question());
            for (ChoiceOption opt : req.options()) {
                String label = opt.description() != null && !opt.description().isBlank()
                        ? opt.label() + " — " + opt.description()
                        : opt.label();
                JButton btn = addButton(label, () -> completeAndAdvance(ch, () -> ch.future().complete(
                        new ChoiceResponse(true, opt.id(), opt.label(), null, null))));
                if (opt.id().equals(req.defaultOption())) {
                    btn.setFont(btn.getFont().deriveFont(Font.BOLD));
                }
            }
            if (req.allowCustom()) {
                customRow.setVisible(true);
                addButton("Submit custom", () -> {
                    String text = customInputField.getText().trim();
                    if (!text.isEmpty()) {
                        completeAndAdvance(ch, () -> ch.future().complete(
                                new ChoiceResponse(true, "__custom__", text, text, null)));
                    }
                });
            }
            addButton("Cancel", () -> completeAndAdvance(ch, () -> ch.future().complete(
                    new ChoiceResponse(false, null, null, null, "cancelled"))));
        }

        setVisible(true);
        revalidate();
        repaint();
    }

    private JButton addButton(String text, Runnable action) {
        JButton button = new JButton(text);
        button.addActionListener(e -> action.run());
        buttonsPanel.add(button);
        return button;
    }

    private void completeAndAdvance(PendingPrompt prompt, Runnable completion) {
        synchronized (queue) {
            queue.remove(prompt);
        }
        completion.run();
        refreshCard();
    }
}
