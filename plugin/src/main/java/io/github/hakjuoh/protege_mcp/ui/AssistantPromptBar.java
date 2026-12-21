package io.github.hakjuoh.protege_mcp.ui;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Insets;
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
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToolTip;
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

        CompletableFuture<Void> headActivated();

        void cancel();
    }

    private record WritePrompt(
            String grantId,
            String summary,
            CompletableFuture<WriteDecision> future,
            CompletableFuture<Void> headActivated) implements PendingPrompt {
        @Override
        public void cancel() {
            future.complete(WriteDecision.DENY);
        }
    }

    private record CapabilityPrompt(
            String clientId,
            String grantId,
            String capability,
            String target,
            String reason,
            CompletableFuture<CapabilityDecision> future,
            CompletableFuture<Void> headActivated) implements PendingPrompt {
        @Override
        public void cancel() {
            future.complete(CapabilityDecision.DENY);
        }
    }

    private record ChoicePrompt(
            String grantId,
            ChoiceRequest request,
            CompletableFuture<ChoiceResponse> future,
            CompletableFuture<Void> headActivated) implements PendingPrompt {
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
    private final JTextArea bodyArea = new JTextArea();
    private final JScrollPane bodyScrollPane;
    private final JPanel buttonsPanel = new JPanel(new WrapFlowLayout(FlowLayout.LEFT, 6, 4));
    private final JScrollPane buttonsScrollPane;
    private final JTextField customInputField = new JTextField(24);
    private final JPanel customRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
    private PendingPrompt displayedHead;
    private int displayedTotal;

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
        headerLabel.putClientProperty("html.disable", Boolean.TRUE);
        headerLabel.setFont(headerLabel.getFont().deriveFont(Font.BOLD, 12f));
        headerLabel.setForeground(palette.accent);
        headerLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        bodyArea.setLineWrap(true);
        bodyArea.setWrapStyleWord(true);
        bodyArea.setEditable(false);
        bodyArea.setOpaque(false);
        bodyArea.setFocusable(false);
        bodyArea.setBorder(null);
        bodyArea.setFont(headerLabel.getFont().deriveFont(Font.PLAIN, 12f));
        bodyArea.setForeground(palette.text);
        bodyScrollPane = new JScrollPane(
                bodyArea,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        bodyScrollPane.setBorder(BorderFactory.createEmptyBorder());
        bodyScrollPane.setOpaque(false);
        bodyScrollPane.getViewport().setOpaque(false);
        bodyScrollPane.setAlignmentX(Component.LEFT_ALIGNMENT);
        bodyScrollPane.setMaximumSize(new Dimension(Integer.MAX_VALUE, 110));

        textBox.add(headerLabel);
        textBox.add(Box.createVerticalStrut(2));
        textBox.add(bodyScrollPane);

        buttonsPanel.setOpaque(false);
        buttonsScrollPane = new JScrollPane(
                buttonsPanel,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        buttonsScrollPane.setBorder(BorderFactory.createEmptyBorder());
        buttonsScrollPane.setOpaque(false);
        buttonsScrollPane.getViewport().setOpaque(false);
        buttonsScrollPane.setMaximumSize(new Dimension(Integer.MAX_VALUE, 140));

        customRow.setOpaque(false);
        JLabel customLabel = new JLabel("Custom:");
        customLabel.putClientProperty("html.disable", Boolean.TRUE);
        customRow.add(customLabel);
        customRow.add(customInputField);
        customRow.setVisible(false);

        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.add(customRow, BorderLayout.NORTH);
        south.add(buttonsScrollPane, BorderLayout.CENTER);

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
        if (SwingUtilities.isEventDispatchThread() || !handles(principal)) {
            return WriteDecision.DENY;
        }
        CompletableFuture<WriteDecision> future = new CompletableFuture<>();
        WritePrompt prompt = new WritePrompt(
                principal.grantId(), summary, future, new CompletableFuture<>());
        if (!enqueue(prompt)) {
            return WriteDecision.DENY;
        }
        return awaitDecision(prompt, future, WriteDecision.TIMED_OUT, WriteDecision.DENY,
                WriteDecision.DENY);
    }

    @Override
    public CapabilityDecision confirmCapability(
            AuthenticatedPrincipal principal,
            String capability,
            String target,
            String reason) {
        if (SwingUtilities.isEventDispatchThread() || !handles(principal)) {
            return CapabilityDecision.DENY;
        }
        CompletableFuture<CapabilityDecision> future = new CompletableFuture<>();
        CapabilityPrompt prompt = new CapabilityPrompt(
                principal.clientId(), principal.grantId(), capability, target, reason, future,
                new CompletableFuture<>());
        if (!enqueue(prompt)) {
            return CapabilityDecision.DENY;
        }
        return awaitDecision(prompt, future, CapabilityDecision.TIMED_OUT, CapabilityDecision.DENY,
                CapabilityDecision.DENY);
    }

    @Override
    public ChoiceResponse askChoice(AuthenticatedPrincipal principal, ChoiceRequest request) {
        if (SwingUtilities.isEventDispatchThread()) {
            return new ChoiceResponse(false, null, null, null, "edt_blocked");
        }
        if (!handles(principal) || request == null) {
            return new ChoiceResponse(false, null, null, null, "unavailable");
        }
        CompletableFuture<ChoiceResponse> future = new CompletableFuture<>();
        ChoicePrompt prompt = new ChoicePrompt(
                principal.grantId(), request, future, new CompletableFuture<>());
        if (!enqueue(prompt)) {
            return new ChoiceResponse(false, null, null, null, "cancelled");
        }
        return awaitDecision(prompt, future,
                new ChoiceResponse(false, null, null, null, "timeout"),
                new ChoiceResponse(false, null, null, null, "interrupted"),
                new ChoiceResponse(false, null, null, null, "error"));
    }

    private <T> T awaitDecision(
            PendingPrompt prompt,
            CompletableFuture<T> future,
            T onTimeout,
            T onInterrupt,
            T onError) {
        try {
            // Do not start the user's timeout clock while this prompt is unseen behind earlier
            // queued cards; wake immediately if a covering grant/cancellation resolves it first.
            CompletableFuture.anyOf(future, prompt.headActivated()).get();
            if (future.isDone()) {
                return future.get();
            }
            return future.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            future.complete(onTimeout);
            return future.getNow(onTimeout);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            future.complete(onInterrupt);
            return future.getNow(onInterrupt);
        } catch (ExecutionException ex) {
            return onError;
        } finally {
            removeAndRefresh(prompt);
        }
    }

    @Override
    public void cancelPendingForGrant(String grantId) {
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
            activateHeadLocked();
        }
        scheduleRefresh();
    }

    @Override
    public void cancelAllPending() {
        synchronized (queue) {
            while (!queue.isEmpty()) {
                queue.pollFirst().cancel();
            }
        }
        scheduleRefresh();
    }

    @Override
    public void notifyGrantStateChanged() {
        if (onGrantStateChanged != null) {
            if (SwingUtilities.isEventDispatchThread()) {
                onGrantStateChanged.run();
            } else {
                SwingUtilities.invokeLater(onGrantStateChanged);
            }
        }
    }

    int queueSize() {
        synchronized (queue) {
            return queue.size();
        }
    }

    JTextField customInputField() {
        return customInputField;
    }

    JLabel headerLabel() {
        return headerLabel;
    }

    String headerText() {
        return headerLabel.getText();
    }

    String bodyText() {
        return bodyArea.getText();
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

    private boolean enqueue(PendingPrompt prompt) {
        synchronized (queue) {
            if (disposedSupplier.getAsBoolean()) {
                prompt.cancel();
                return false;
            }
            queue.addLast(prompt);
            activateHeadLocked();
        }
        scheduleRefresh();
        return true;
    }

    private void removeAndRefresh(PendingPrompt prompt) {
        synchronized (queue) {
            queue.remove(prompt);
            activateHeadLocked();
        }
        scheduleRefresh();
    }

    private void activateHeadLocked() {
        PendingPrompt head = queue.peekFirst();
        if (head != null) {
            head.headActivated().complete(null);
        }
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

        if (head == displayedHead) {
            if (head == null) {
                if (isVisible()) {
                    setVisible(false);
                    revalidate();
                    repaint();
                }
                return;
            }
            if (total != displayedTotal) {
                displayedTotal = total;
                headerLabel.setText(headerTitle(head, total));
                revalidate();
                repaint();
            }
            return;
        }

        displayedHead = head;
        displayedTotal = total;
        buttonsPanel.removeAll();
        customRow.setVisible(false);
        customInputField.setText("");

        if (head == null) {
            setVisible(false);
            revalidate();
            repaint();
            return;
        }

        headerLabel.setText(headerTitle(head, total));
        if (head instanceof WritePrompt wp) {
            bodyArea.setText(wp.summary() == null ? "Allow ontology modification?" : wp.summary());
            addButton("Allow once", () -> completeAndAdvance(wp, () -> wp.future().complete(WriteDecision.ALLOW_ONCE)));
            addButton("Allow for this turn", () -> completeWriteTurnAndAdvance(wp));
            addButton("Deny", () -> completeAndAdvance(wp, () -> wp.future().complete(WriteDecision.DENY)));
        } else if (head instanceof CapabilityPrompt cp) {
            String targetLine = "Target: " + cp.target();
            String body = cp.reason() != null && !cp.reason().isBlank()
                    ? targetLine + "\n" + cp.reason()
                    : targetLine;
            bodyArea.setText(body);
            addButton("Allow once", () -> completeAndAdvance(cp, () -> cp.future().complete(CapabilityDecision.ALLOW_ONCE)));
            addButton("Allow for this session", () -> completeCapabilitySessionAndAdvance(cp));
            addButton("Deny", () -> completeAndAdvance(cp, () -> cp.future().complete(CapabilityDecision.DENY)));
        } else if (head instanceof ChoicePrompt ch) {
            ChoiceRequest req = ch.request();
            bodyArea.setText(req.question());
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
        bodyArea.setCaretPosition(0);

        setVisible(true);
        revalidate();
        repaint();
    }

    private static String headerTitle(PendingPrompt head, int total) {
        String queueSuffix = total > 1 ? " (1 of " + total + " pending)" : "";
        if (head instanceof WritePrompt) {
            return "Confirm Ontology Write" + queueSuffix;
        }
        if (head instanceof CapabilityPrompt cp) {
            return "Approve Scoped Capability: " + cp.capability() + queueSuffix;
        }
        return "Assistant Question" + queueSuffix;
    }

    private JButton addButton(String text, Runnable action) {
        JButton button = new JButton(text) {
            private static final long serialVersionUID = 1L;

            @Override
            public JToolTip createToolTip() {
                JToolTip tip = super.createToolTip();
                tip.putClientProperty("html.disable", Boolean.TRUE);
                return tip;
            }
        };
        button.putClientProperty("html.disable", Boolean.TRUE);
        button.addActionListener(e -> action.run());
        buttonsPanel.add(button);
        return button;
    }

    private static final class WrapFlowLayout extends FlowLayout {
        private static final long serialVersionUID = 1L;

        WrapFlowLayout(int align, int hgap, int vgap) {
            super(align, hgap, vgap);
        }

        @Override
        public Dimension preferredLayoutSize(Container target) {
            return layoutSize(target, true);
        }

        @Override
        public Dimension minimumLayoutSize(Container target) {
            Dimension minimum = layoutSize(target, false);
            minimum.width -= (getHgap() + 1);
            return minimum;
        }

        private Dimension layoutSize(Container target, boolean preferred) {
            synchronized (target.getTreeLock()) {
                int targetWidth = target.getSize().width;
                Container container = target;
                while (targetWidth == 0 && container.getParent() != null) {
                    container = container.getParent();
                    targetWidth = container.getSize().width;
                }
                if (targetWidth <= 0) {
                    targetWidth = Integer.MAX_VALUE;
                }
                int hgap = getHgap();
                int vgap = getVgap();
                Insets insets = target.getInsets();
                int horizontalInsetsAndGap = insets.left + insets.right + (hgap * 2);
                int maxWidth = targetWidth == Integer.MAX_VALUE
                        ? Integer.MAX_VALUE : targetWidth - horizontalInsetsAndGap;
                Dimension dim = new Dimension(0, 0);
                int rowWidth = 0;
                int rowHeight = 0;
                int count = target.getComponentCount();
                for (int i = 0; i < count; i++) {
                    Component m = target.getComponent(i);
                    if (!m.isVisible()) {
                        continue;
                    }
                    Dimension d = preferred ? m.getPreferredSize() : m.getMinimumSize();
                    if (rowWidth + d.width > maxWidth && rowWidth > 0) {
                        dim.width = Math.max(dim.width, rowWidth);
                        if (dim.height > 0) {
                            dim.height += vgap;
                        }
                        dim.height += rowHeight;
                        rowWidth = 0;
                        rowHeight = 0;
                    }
                    if (rowWidth != 0) {
                        rowWidth += hgap;
                    }
                    rowWidth += d.width;
                    rowHeight = Math.max(rowHeight, d.height);
                }
                dim.width = Math.max(dim.width, rowWidth);
                if (dim.height > 0) {
                    dim.height += vgap;
                }
                dim.height += rowHeight;
                dim.width += horizontalInsetsAndGap;
                dim.height += insets.top + insets.bottom + vgap * 2;
                return dim;
            }
        }
    }

    private void completeAndAdvance(PendingPrompt prompt, Runnable completion) {
        synchronized (queue) {
            queue.remove(prompt);
            activateHeadLocked();
        }
        completion.run();
        refreshCard();
    }

    private void completeWriteTurnAndAdvance(WritePrompt head) {
        List<WritePrompt> covered = new ArrayList<>();
        synchronized (queue) {
            queue.remove(head);
            queue.removeIf(p -> {
                if (p instanceof WritePrompt wp && Objects.equals(head.grantId(), wp.grantId())) {
                    covered.add(wp);
                    return true;
                }
                return false;
            });
            activateHeadLocked();
        }
        head.future().complete(WriteDecision.ALLOW_TURN);
        for (WritePrompt wp : covered) {
            wp.future().complete(WriteDecision.ALLOW_TURN);
        }
        refreshCard();
    }

    private void completeCapabilitySessionAndAdvance(CapabilityPrompt head) {
        List<CapabilityPrompt> covered = new ArrayList<>();
        synchronized (queue) {
            queue.remove(head);
            queue.removeIf(p -> {
                if (p instanceof CapabilityPrompt cp
                        && Objects.equals(head.clientId(), cp.clientId())
                        && Objects.equals(head.capability(), cp.capability())
                        && Objects.equals(head.target(), cp.target())) {
                    covered.add(cp);
                    return true;
                }
                return false;
            });
            activateHeadLocked();
        }
        head.future().complete(CapabilityDecision.ALLOW_SESSION);
        for (CapabilityPrompt cp : covered) {
            cp.future().complete(CapabilityDecision.ALLOW_SESSION);
        }
        refreshCard();
    }
}
