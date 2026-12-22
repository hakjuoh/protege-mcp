package io.github.hakjuoh.protege_mcp.ui;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.geom.RoundRectangle2D;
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
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonModel;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToolTip;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

/**
 * Inline, non-modal docked prompt bar rendered above the chat composer for interactive Assistant
 * write confirmations, narrow capability escalations, and {@code ask_user_choice} questions.
 */
final class AssistantPromptBar extends JPanel implements InteractivePromptGateway {

    private static final long serialVersionUID = 1L;
    static final long DEFAULT_TIMEOUT_MILLIS = 120_000L;
    private static final int MAX_BODY_HEIGHT = 110;
    private static final int MAX_OPTIONS_HEIGHT = 240;
    private static final int OPTION_GAP = 4;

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
    private final Consumer<String> onChoiceQuestionDisplayed;
    private final Consumer<ChoiceResponse> onChoiceAnswered;
    private final Deque<PendingPrompt> queue = new ArrayDeque<>();

    private final JPanel textBox = new JPanel();
    private final JLabel headerLabel = new JLabel();
    private final JTextArea bodyArea = new JTextArea();
    private final JScrollPane bodyScrollPane;

    private final JPanel centerSlot = new JPanel(new BorderLayout());
    private final ScrollableOptionsPanel optionsPanel = new ScrollableOptionsPanel();
    private final JScrollPane optionsScrollPane;
    private final JPanel actionButtonsPanel = new JPanel(new WrapFlowLayout(FlowLayout.LEFT, 6, 4));

    private final JPanel footerPanel = new JPanel(new BorderLayout(6, 0));
    private final JPanel customRow = new JPanel(new BorderLayout(6, 0));
    private final JTextField customInputField = new JTextField();
    private final JPanel customButtonsPanel = new JPanel(new BorderLayout(6, 0));
    private final JPanel cancelOnlyRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));

    private PendingPrompt displayedHead;
    private int displayedTotal;
    private Runnable activeCustomSubmit;

    AssistantPromptBar(
            Predicate<AuthenticatedPrincipal> principalFilter,
            BooleanSupplier disposedSupplier,
            Runnable onGrantStateChanged) {
        this(principalFilter, disposedSupplier, onGrantStateChanged, DEFAULT_TIMEOUT_MILLIS, null, null);
    }

    AssistantPromptBar(
            Predicate<AuthenticatedPrincipal> principalFilter,
            BooleanSupplier disposedSupplier,
            Runnable onGrantStateChanged,
            long timeoutMillis) {
        this(principalFilter, disposedSupplier, onGrantStateChanged, timeoutMillis, null, null);
    }

    AssistantPromptBar(
            Predicate<AuthenticatedPrincipal> principalFilter,
            BooleanSupplier disposedSupplier,
            Runnable onGrantStateChanged,
            Consumer<String> onChoiceQuestionDisplayed) {
        this(principalFilter, disposedSupplier, onGrantStateChanged, DEFAULT_TIMEOUT_MILLIS,
                onChoiceQuestionDisplayed, null);
    }

    AssistantPromptBar(
            Predicate<AuthenticatedPrincipal> principalFilter,
            BooleanSupplier disposedSupplier,
            Runnable onGrantStateChanged,
            Consumer<String> onChoiceQuestionDisplayed,
            Consumer<ChoiceResponse> onChoiceAnswered) {
        this(principalFilter, disposedSupplier, onGrantStateChanged, DEFAULT_TIMEOUT_MILLIS,
                onChoiceQuestionDisplayed, onChoiceAnswered);
    }

    AssistantPromptBar(
            Predicate<AuthenticatedPrincipal> principalFilter,
            BooleanSupplier disposedSupplier,
            Runnable onGrantStateChanged,
            long timeoutMillis,
            Consumer<String> onChoiceQuestionDisplayed) {
        this(principalFilter, disposedSupplier, onGrantStateChanged, timeoutMillis,
                onChoiceQuestionDisplayed, null);
    }

    AssistantPromptBar(
            Predicate<AuthenticatedPrincipal> principalFilter,
            BooleanSupplier disposedSupplier,
            Runnable onGrantStateChanged,
            long timeoutMillis,
            Consumer<String> onChoiceQuestionDisplayed,
            Consumer<ChoiceResponse> onChoiceAnswered) {
        super(new BorderLayout(0, 6));
        this.principalFilter = Objects.requireNonNull(principalFilter, "principalFilter");
        this.disposedSupplier = disposedSupplier != null ? disposedSupplier : () -> false;
        this.onGrantStateChanged = onGrantStateChanged;
        this.timeoutMillis = timeoutMillis;
        this.onChoiceQuestionDisplayed = onChoiceQuestionDisplayed;
        this.onChoiceAnswered = onChoiceAnswered;

        ChatPalette palette = ChatPalette.forComponent(this);
        setOpaque(true);
        setBackground(palette.surface);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 1, 1, 1, palette.border),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));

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
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER) {
            private static final long serialVersionUID = 1L;

            @Override
            public Dimension getPreferredSize() {
                Dimension pref = super.getPreferredSize();
                int width = getViewport().getWidth();
                if (width <= 0) {
                    width = AssistantPromptBar.this.getWidth() - 24;
                }
                if (width > 60) {
                    bodyArea.setSize(width, Short.MAX_VALUE);
                    int contentHeight = bodyArea.getPreferredSize().height;
                    int clamped = Math.min(Math.max(contentHeight + 2, 18), MAX_BODY_HEIGHT);
                    return new Dimension(Math.min(pref.width, width), clamped);
                }
                return new Dimension(pref.width, Math.min(pref.height, MAX_BODY_HEIGHT));
            }
        };
        bodyScrollPane.setBorder(BorderFactory.createEmptyBorder());
        bodyScrollPane.setOpaque(false);
        bodyScrollPane.getViewport().setOpaque(false);
        bodyScrollPane.setAlignmentX(Component.LEFT_ALIGNMENT);

        textBox.add(headerLabel);
        textBox.add(Box.createVerticalStrut(2));
        textBox.add(bodyScrollPane);

        optionsPanel.setLayout(new BoxLayout(optionsPanel, BoxLayout.Y_AXIS));
        optionsPanel.setOpaque(false);
        optionsScrollPane = new JScrollPane(
                optionsPanel,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER) {
            private static final long serialVersionUID = 1L;

            @Override
            public Dimension getPreferredSize() {
                int viewportWidth = getViewport().getWidth();
                if (viewportWidth <= 0) {
                    viewportWidth = AssistantPromptBar.this.getWidth() - 20;
                }
                if (viewportWidth > 40) {
                    optionsPanel.setSize(viewportWidth, optionsPanel.getHeight());
                }
                Dimension content = optionsPanel.getPreferredSize();
                int height = Math.min(content.height, MAX_OPTIONS_HEIGHT);
                int width = viewportWidth > 40 ? viewportWidth : content.width;
                return new Dimension(width, height);
            }
        };
        optionsScrollPane.setBorder(BorderFactory.createEmptyBorder());
        optionsScrollPane.setOpaque(false);
        optionsScrollPane.getViewport().setOpaque(false);
        optionsScrollPane.getViewport().addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                optionsPanel.revalidate();
                optionsScrollPane.revalidate();
                AssistantPromptBar.this.revalidate();
                AssistantPromptBar.this.repaint();
            }
        });

        actionButtonsPanel.setOpaque(false);
        centerSlot.setOpaque(false);

        customRow.setOpaque(false);
        JLabel customLabel = new JLabel("Custom:");
        customLabel.putClientProperty("html.disable", Boolean.TRUE);
        customButtonsPanel.setOpaque(false);
        customInputField.addActionListener(e -> {
            if (activeCustomSubmit != null) {
                activeCustomSubmit.run();
            }
        });
        customRow.add(customLabel, BorderLayout.WEST);
        customRow.add(customInputField, BorderLayout.CENTER);
        customRow.add(customButtonsPanel, BorderLayout.EAST);

        cancelOnlyRow.setOpaque(false);
        footerPanel.setOpaque(false);

        add(textBox, BorderLayout.NORTH);
        add(centerSlot, BorderLayout.CENTER);
        add(footerPanel, BorderLayout.SOUTH);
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
            if (future.complete(onTimeout) && prompt instanceof ChoicePrompt && onTimeout instanceof ChoiceResponse cr) {
                notifyChoiceAnswered(cr);
            }
            return future.getNow(onTimeout);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (future.complete(onInterrupt) && prompt instanceof ChoicePrompt && onInterrupt instanceof ChoiceResponse cr) {
                notifyChoiceAnswered(cr);
            }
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

    JPanel customRowPanel() {
        return customRow;
    }

    JPanel textBoxPanel() {
        return textBox;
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
        collectButtons(optionsPanel, list);
        collectButtons(actionButtonsPanel, list);
        collectButtons(footerPanel, list);
        return list;
    }

    private static void collectButtons(Container container, List<JButton> target) {
        for (int i = 0; i < container.getComponentCount(); i++) {
            Component c = container.getComponent(i);
            if (c instanceof JButton b) {
                target.add(b);
            } else if (c instanceof Container nested) {
                collectButtons(nested, target);
            }
        }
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
                if (head instanceof ChoicePrompt && onChoiceQuestionDisplayed != null) {
                    textBox.setVisible(total > 1);
                }
                revalidate();
                repaint();
            }
            return;
        }

        displayedHead = head;
        displayedTotal = total;
        optionsPanel.removeAll();
        actionButtonsPanel.removeAll();
        customButtonsPanel.removeAll();
        cancelOnlyRow.removeAll();
        centerSlot.removeAll();
        footerPanel.removeAll();
        footerPanel.setVisible(false);
        customInputField.setText("");
        activeCustomSubmit = null;

        if (head == null) {
            setVisible(false);
            revalidate();
            repaint();
            return;
        }

        headerLabel.setText(headerTitle(head, total));
        if (head instanceof WritePrompt wp) {
            textBox.setVisible(true);
            bodyScrollPane.setVisible(true);
            bodyArea.setText(wp.summary() == null ? "Allow ontology modification?" : wp.summary());
            actionButtonsPanel.add(plainButton("Allow once",
                    () -> completeAndAdvance(wp, () -> wp.future().complete(WriteDecision.ALLOW_ONCE))));
            actionButtonsPanel.add(plainButton("Allow for this turn", () -> completeWriteTurnAndAdvance(wp)));
            actionButtonsPanel.add(plainButton("Deny",
                    () -> completeAndAdvance(wp, () -> wp.future().complete(WriteDecision.DENY))));
            centerSlot.add(actionButtonsPanel, BorderLayout.CENTER);
        } else if (head instanceof CapabilityPrompt cp) {
            textBox.setVisible(true);
            bodyScrollPane.setVisible(true);
            String targetLine = "Target: " + cp.target();
            String body = cp.reason() != null && !cp.reason().isBlank()
                    ? targetLine + "\n" + cp.reason()
                    : targetLine;
            bodyArea.setText(body);
            actionButtonsPanel.add(plainButton("Allow once",
                    () -> completeAndAdvance(cp, () -> cp.future().complete(CapabilityDecision.ALLOW_ONCE))));
            actionButtonsPanel.add(plainButton("Allow for this session",
                    () -> completeCapabilitySessionAndAdvance(cp)));
            actionButtonsPanel.add(plainButton("Deny",
                    () -> completeAndAdvance(cp, () -> cp.future().complete(CapabilityDecision.DENY))));
            centerSlot.add(actionButtonsPanel, BorderLayout.CENTER);
        } else if (head instanceof ChoicePrompt ch) {
            ChoiceRequest req = ch.request();
            bodyArea.setText(req.question());
            if (onChoiceQuestionDisplayed != null) {
                onChoiceQuestionDisplayed.accept(req.question());
                bodyScrollPane.setVisible(false);
                textBox.setVisible(total > 1);
            } else {
                bodyScrollPane.setVisible(true);
                textBox.setVisible(true);
            }

            List<ChoiceOption> opts = req.options();
            for (int i = 0; i < opts.size(); i++) {
                ChoiceOption opt = opts.get(i);
                String label = opt.description() != null && !opt.description().isBlank()
                        ? opt.label() + " — " + opt.description()
                        : opt.label();
                boolean isDefault = opt.id().equals(req.defaultOption());
                WrappingOptionButton btn = new WrappingOptionButton(label, isDefault,
                        () -> completeChoiceAndAdvance(ch,
                                new ChoiceResponse(true, opt.id(), opt.label(), null, null)));
                btn.setAlignmentX(Component.LEFT_ALIGNMENT);
                optionsPanel.add(btn);
                if (i + 1 < opts.size()) {
                    optionsPanel.add(Box.createVerticalStrut(OPTION_GAP));
                }
            }
            centerSlot.add(optionsScrollPane, BorderLayout.CENTER);

            JButton cancelButton = plainButton("Cancel", () -> completeChoiceAndAdvance(ch,
                    new ChoiceResponse(false, null, null, null, "cancelled")));
            if (req.allowCustom()) {
                activeCustomSubmit = () -> {
                    String text = customInputField.getText().trim();
                    if (!text.isEmpty()) {
                        completeChoiceAndAdvance(ch,
                                new ChoiceResponse(true, "__custom__", text, text, null));
                    }
                };
                JButton submitCustom = plainButton("Submit custom", activeCustomSubmit);
                customButtonsPanel.add(submitCustom, BorderLayout.WEST);
                customButtonsPanel.add(cancelButton, BorderLayout.EAST);
                footerPanel.add(customRow, BorderLayout.CENTER);
            } else {
                cancelOnlyRow.add(cancelButton);
                footerPanel.add(cancelOnlyRow, BorderLayout.CENTER);
            }
            footerPanel.setVisible(true);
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

    private static JButton plainButton(String text, Runnable action) {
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
        return button;
    }

    /**
     * Plain-text multi-line option button that wraps long labels cleanly inside the available
     * viewport width without ever enabling Swing HTML rendering.
     */
    static final class WrappingOptionButton extends JButton {
        private static final long serialVersionUID = 1L;
        private static final int LINE_GAP = 2;
        private static final int FALLBACK_WIDTH = 440;
        private final boolean recommended;

        WrappingOptionButton(String text, boolean recommended, Runnable action) {
            super(text);
            this.recommended = recommended;
            putClientProperty("html.disable", Boolean.TRUE);
            setContentAreaFilled(false);
            setOpaque(false);
            setFocusPainted(true);
            setHorizontalAlignment(SwingConstants.LEFT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
            if (recommended) {
                setFont(getFont().deriveFont(Font.BOLD));
            }
            addActionListener(e -> action.run());
        }

        @Override
        public JToolTip createToolTip() {
            JToolTip tip = super.createToolTip();
            tip.putClientProperty("html.disable", Boolean.TRUE);
            return tip;
        }

        private int availableWidth() {
            int w = getWidth();
            if (w <= 0 && getParent() != null) {
                w = getParent().getWidth();
            }
            if (w <= 0) {
                Container p = getParent();
                while (p != null && w <= 0) {
                    w = p.getWidth();
                    p = p.getParent();
                }
            }
            return w > 40 ? w : FALLBACK_WIDTH;
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            Insets in = getInsets();
            int avail = availableWidth();
            int textMax = Math.max(40, avail - in.left - in.right);
            List<String> lines = wrapLines(getText(), fm, textMax);
            int maxLineWidth = 0;
            for (String line : lines) {
                maxLineWidth = Math.max(maxLineWidth, fm.stringWidth(line));
            }
            int lineHeight = fm.getHeight();
            int height = in.top + in.bottom
                    + Math.max(1, lines.size()) * lineHeight
                    + Math.max(0, lines.size() - 1) * LINE_GAP;
            int width = getParent() != null && getParent().getWidth() > 40
                    ? avail
                    : Math.min(avail, maxLineWidth + in.left + in.right + 2);
            return new Dimension(width, height);
        }

        @Override
        public Dimension getMinimumSize() {
            Dimension pref = getPreferredSize();
            return new Dimension(Math.min(120, pref.width), pref.height);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                        RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

                ChatPalette palette = ChatPalette.forComponent(this);
                ButtonModel model = getModel();
                Color fill = buttonFill(palette, model);
                Color stroke = recommended || model.isRollover() || isFocusOwner()
                        ? palette.accent : palette.border;

                int w = getWidth();
                int h = getHeight();
                RoundRectangle2D shape = new RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, 8f, 8f);
                g2.setColor(fill);
                g2.fill(shape);
                g2.setStroke(new BasicStroke(recommended ? 1.5f : 1f));
                g2.setColor(stroke);
                g2.draw(shape);

                Insets in = getInsets();
                FontMetrics fm = g2.getFontMetrics(getFont());
                int textMax = Math.max(20, w - in.left - in.right);
                List<String> lines = wrapLines(getText(), fm, textMax);
                g2.setFont(getFont());
                g2.setColor(isEnabled() ? palette.text : palette.muted);
                int y = in.top + fm.getAscent();
                for (String line : lines) {
                    g2.drawString(line, in.left, y);
                    y += fm.getHeight() + LINE_GAP;
                }
            } finally {
                g2.dispose();
            }
        }

        private static Color buttonFill(ChatPalette palette, ButtonModel model) {
            if (palette.dark) {
                if (model.isArmed() && model.isPressed()) {
                    return blend(palette.surface, palette.accent, 0.28f);
                }
                if (model.isRollover()) {
                    return blend(palette.surface, Color.WHITE, 0.10f);
                }
                return blend(palette.surface, Color.WHITE, 0.05f);
            }
            if (model.isArmed() && model.isPressed()) {
                return blend(palette.surface, palette.accent, 0.16f);
            }
            if (model.isRollover()) {
                return new Color(0xF0F4F8);
            }
            return new Color(0xF9FAFB);
        }

        private static Color blend(Color base, Color tint, float ratio) {
            float inv = 1f - ratio;
            int r = Math.min(255, Math.max(0, Math.round(base.getRed() * inv + tint.getRed() * ratio)));
            int g = Math.min(255, Math.max(0, Math.round(base.getGreen() * inv + tint.getGreen() * ratio)));
            int b = Math.min(255, Math.max(0, Math.round(base.getBlue() * inv + tint.getBlue() * ratio)));
            return new Color(r, g, b);
        }

        static List<String> wrapLines(String text, FontMetrics fm, int maxWidth) {
            if (text == null || text.isEmpty()) {
                return List.of("");
            }
            int limit = Math.max(20, maxWidth);
            List<String> lines = new ArrayList<>();
            String[] paragraphs = text.split("\r?\n", -1);
            for (String paragraph : paragraphs) {
                if (paragraph.isEmpty()) {
                    lines.add("");
                    continue;
                }
                if (fm.stringWidth(paragraph) <= limit) {
                    lines.add(paragraph);
                    continue;
                }
                StringBuilder current = new StringBuilder();
                int idx = 0;
                int len = paragraph.length();
                while (idx < len) {
                    int space = paragraph.indexOf(' ', idx);
                    String word = space < 0 ? paragraph.substring(idx) : paragraph.substring(idx, space);
                    idx = space < 0 ? len : space + 1;
                    if (word.isEmpty()) {
                        continue;
                    }
                    String candidate = current.isEmpty() ? word : current + " " + word;
                    if (fm.stringWidth(candidate) <= limit) {
                        current.setLength(0);
                        current.append(candidate);
                    } else {
                        if (!current.isEmpty()) {
                            lines.add(current.toString());
                            current.setLength(0);
                        }
                        if (fm.stringWidth(word) <= limit) {
                            current.append(word);
                        } else {
                            // Break an oversized single token (e.g. a long IRI) across lines.
                            StringBuilder chunk = new StringBuilder();
                            for (int c = 0; c < word.length(); c++) {
                                char ch = word.charAt(c);
                                if (!chunk.isEmpty() && fm.stringWidth(chunk.toString() + ch) > limit) {
                                    lines.add(chunk.toString());
                                    chunk.setLength(0);
                                }
                                chunk.append(ch);
                            }
                            if (!chunk.isEmpty()) {
                                current.append(chunk);
                            }
                        }
                    }
                }
                if (!current.isEmpty()) {
                    lines.add(current.toString());
                }
            }
            return lines.isEmpty() ? List.of("") : lines;
        }
    }

    private static final class ScrollableOptionsPanel extends JPanel implements Scrollable {
        private static final long serialVersionUID = 1L;

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 20;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(40, visibleRect.height - 20);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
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

    private void completeChoiceAndAdvance(ChoicePrompt prompt, ChoiceResponse response) {
        synchronized (queue) {
            queue.remove(prompt);
            activateHeadLocked();
        }
        if (prompt.future().complete(response)) {
            notifyChoiceAnswered(response);
        }
        refreshCard();
    }

    private void notifyChoiceAnswered(ChoiceResponse response) {
        if (onChoiceAnswered == null || response == null) {
            return;
        }
        if (SwingUtilities.isEventDispatchThread()) {
            onChoiceAnswered.accept(response);
        } else {
            SwingUtilities.invokeLater(() -> onChoiceAnswered.accept(response));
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
