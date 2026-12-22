package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.CapabilityDecision;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.ChoiceOption;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.ChoiceRequest;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.ChoiceResponse;
import io.github.hakjuoh.protege_mcp.tools.InteractivePromptGateway.WriteDecision;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;
import javax.swing.SwingUtilities;

/** Headless Swing tests for {@link AssistantPromptBar} FIFO queue, actions, timeout, and cancel. */
class AssistantPromptBarTest {

    private static final AuthenticatedPrincipal PRINCIPAL = new AuthenticatedPrincipal(
            1, "assistant:claude", "assistant-w1-c1", "Assistant", Set.of(), "assistant-grant-1");

    @Test
    void queuesParallelPromptsFifoAndResolvesOnEdtClicks() throws Exception {
        AssistantPromptBar bar = new AssistantPromptBar(p -> true, () -> false, null, 5_000L);

        CompletableFuture<WriteDecision> writeFuture = CompletableFuture.supplyAsync(
                () -> bar.confirmWrite(PRINCIPAL, "Add subclass axiom"));
        waitForQueueSize(bar, 1);

        CompletableFuture<ChoiceResponse> choiceFuture = CompletableFuture.supplyAsync(
                () -> bar.askChoice(PRINCIPAL, new ChoiceRequest(
                        "Choose reasoner",
                        List.of(
                                new ChoiceOption("hermit", "HermiT", null),
                                new ChoiceOption("elk", "ELK", null)),
                        false,
                        "hermit")));
        waitForQueueSize(bar, 2);

        SwingUtilities.invokeAndWait(() -> {
            assertTrue(bar.isVisible());
            JButton allowTurn = bar.buttons().stream()
                    .filter(b -> b.getText().equals("Allow for this turn"))
                    .findFirst().orElseThrow();
            allowTurn.doClick();
        });
        assertEquals(WriteDecision.ALLOW_TURN, writeFuture.get(2, TimeUnit.SECONDS));

        SwingUtilities.invokeAndWait(() -> {
            assertTrue(bar.isVisible());
            JButton elk = bar.buttons().stream()
                    .filter(b -> b.getText().equals("ELK"))
                    .findFirst().orElseThrow();
            elk.doClick();
        });
        ChoiceResponse choice = choiceFuture.get(2, TimeUnit.SECONDS);
        assertTrue(choice.answered());
        assertEquals("elk", choice.selectedId());

        SwingUtilities.invokeAndWait(() -> assertFalse(bar.isVisible()));
    }

    @Test
    void allowTurnAndAllowSessionResolveMatchingQueuedCardsAndTimeoutStartsAtHead() throws Exception {
        AssistantPromptBar bar = new AssistantPromptBar(p -> true, () -> false, null, 5_000L);

        CompletableFuture<WriteDecision> w1 = CompletableFuture.supplyAsync(
                () -> bar.confirmWrite(PRINCIPAL, "Create class A"));
        waitForQueueSize(bar, 1);
        CompletableFuture<WriteDecision> w2 = CompletableFuture.supplyAsync(
                () -> bar.confirmWrite(PRINCIPAL, "Create class B"));
        waitForQueueSize(bar, 2);

        SwingUtilities.invokeAndWait(() -> {
            JButton allowTurn = bar.buttons().stream()
                    .filter(b -> b.getText().equals("Allow for this turn"))
                    .findFirst().orElseThrow();
            allowTurn.doClick();
        });
        assertEquals(WriteDecision.ALLOW_TURN, w1.get(2, TimeUnit.SECONDS));
        assertEquals(WriteDecision.ALLOW_TURN, w2.get(2, TimeUnit.SECONDS),
                "queued write card for the same grantId must resolve immediately on Allow for this turn");
        SwingUtilities.invokeAndWait(() -> assertFalse(bar.isVisible()));

        // Same for Allow for this session across queued matching capability prompts.
        CompletableFuture<CapabilityDecision> c1 = CompletableFuture.supplyAsync(
                () -> bar.confirmCapability(PRINCIPAL, "network:access", "example.org", "fetch 1"));
        waitForQueueSize(bar, 1);
        CompletableFuture<CapabilityDecision> c2 = CompletableFuture.supplyAsync(
                () -> bar.confirmCapability(PRINCIPAL, "network:access", "example.org", "fetch 2"));
        waitForQueueSize(bar, 2);
        SwingUtilities.invokeAndWait(() -> {
            JButton allowSession = bar.buttons().stream()
                    .filter(b -> b.getText().equals("Allow for this session"))
                    .findFirst().orElseThrow();
            allowSession.doClick();
        });
        assertEquals(CapabilityDecision.ALLOW_SESSION, c1.get(2, TimeUnit.SECONDS));
        assertEquals(CapabilityDecision.ALLOW_SESSION, c2.get(2, TimeUnit.SECONDS),
                "queued capability card for the same target must resolve immediately on Allow for this session");

        // Unseen queued card behind a slow head gets its own full timeout once it becomes head.
        AssistantPromptBar headTimeoutBar = new AssistantPromptBar(p -> true, () -> false, null, 500L);
        CompletableFuture<WriteDecision> first = CompletableFuture.supplyAsync(
                () -> headTimeoutBar.confirmWrite(PRINCIPAL, "First"));
        waitForQueueSize(headTimeoutBar, 1);
        CompletableFuture<WriteDecision> second = CompletableFuture.supplyAsync(
                () -> headTimeoutBar.confirmWrite(PRINCIPAL, "Second"));
        waitForQueueSize(headTimeoutBar, 2);
        // Wait 300 ms while first is head, then click Allow once on first.
        Thread.sleep(300L);
        SwingUtilities.invokeAndWait(() -> {
            JButton allowOnce = headTimeoutBar.buttons().stream()
                    .filter(b -> b.getText().equals("Allow once"))
                    .findFirst().orElseThrow();
            allowOnce.doClick();
        });
        assertEquals(WriteDecision.ALLOW_ONCE, first.get(2, TimeUnit.SECONDS));
        // 250 ms later (550 ms after second was queued, > 500 ms timeout), second must STILL be alive!
        Thread.sleep(250L);
        assertFalse(second.isDone(),
                "second card's timeout must start when it becomes head, not when queued");
        SwingUtilities.invokeAndWait(() -> {
            JButton allowOnce = headTimeoutBar.buttons().stream()
                    .filter(b -> b.getText().equals("Allow once"))
                    .findFirst().orElseThrow();
            allowOnce.doClick();
        });
        assertEquals(WriteDecision.ALLOW_ONCE, second.get(2, TimeUnit.SECONDS));
    }

    @Test
    void timeoutFailsClosedAndCancelAllUnwindsImmediately() throws Exception {
        AssistantPromptBar shortTimeoutBar = new AssistantPromptBar(p -> true, () -> false, null, 60L);
        CapabilityDecision timedOut = CompletableFuture.supplyAsync(() ->
                shortTimeoutBar.confirmCapability(
                        PRINCIPAL, "network:access", "example.org", "fetch"))
                .get(2, TimeUnit.SECONDS);
        assertEquals(CapabilityDecision.TIMED_OUT, timedOut);

        AssistantPromptBar cancelBar = new AssistantPromptBar(p -> true, () -> false, null, 5_000L);
        CompletableFuture<ChoiceResponse> pending = CompletableFuture.supplyAsync(() ->
                cancelBar.askChoice(PRINCIPAL, new ChoiceRequest(
                        "Pick", List.of(
                                new ChoiceOption("a", "A", null),
                                new ChoiceOption("b", "B", null)),
                        false, null)));
        waitForQueueSize(cancelBar, 1);
        SwingUtilities.invokeAndWait(cancelBar::cancelAllPending);
        ChoiceResponse cancelled = pending.get(2, TimeUnit.SECONDS);
        assertFalse(cancelled.answered());
        assertEquals("cancelled", cancelled.reason());
    }

    @Test
    void disablesHtmlRenderingFailsClosedOnEdtPreservesCustomInputShowsReasonAndDefersGrantNotify()
            throws Exception {
        AtomicInteger grantNotifications = new AtomicInteger();
        AtomicBoolean disposed = new AtomicBoolean(false);
        AssistantPromptBar bar = new AssistantPromptBar(
                p -> true, disposed::get, grantNotifications::incrementAndGet, 5_000L);

        // EDT calls fail closed immediately without deadlocking.
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(WriteDecision.DENY, bar.confirmWrite(PRINCIPAL, "Write"));
            assertEquals(CapabilityDecision.DENY,
                    bar.confirmCapability(PRINCIPAL, "network:access", "example.org", "reason"));
            ChoiceResponse edtChoice = bar.askChoice(PRINCIPAL, new ChoiceRequest(
                    "Pick",
                    List.of(new ChoiceOption("a", "A", null), new ChoiceOption("b", "B", null)),
                    false,
                    null));
            assertFalse(edtChoice.answered());
            assertEquals("edt_blocked", edtChoice.reason());
        });

        // HTML payloads never enable Swing HTML rendering on labels or buttons.
        CompletableFuture<ChoiceResponse> choiceFuture = CompletableFuture.supplyAsync(
                () -> bar.askChoice(PRINCIPAL, new ChoiceRequest(
                        "<html><img src=\"http://127.0.0.1:9/x\">Pick?</html>",
                        List.of(
                                new ChoiceOption("a", "<html><b>Opt A</b></html>", null),
                                new ChoiceOption("b", "Opt B", null)),
                        true,
                        "a")));
        waitForQueueSize(bar, 1);

        SwingUtilities.invokeAndWait(() -> {
            assertEquals(Boolean.TRUE, bar.headerLabel().getClientProperty("html.disable"));
            assertTrue(bar.bodyText().contains("<html><img src=\"http://127.0.0.1:9/x\">Pick?</html>"));
            for (JButton button : bar.buttons()) {
                assertEquals(Boolean.TRUE, button.getClientProperty("html.disable"));
            }
            bar.customInputField().setText("in-progress custom answer");
        });

        // Enqueueing a second prompt behind the active choice must NOT wipe customInputField or buttons.
        CompletableFuture<CapabilityDecision> capFuture = CompletableFuture.supplyAsync(
                () -> bar.confirmCapability(
                        PRINCIPAL, "network:access", "example.org", "Fetch external ontology"));
        waitForQueueSize(bar, 2);

        SwingUtilities.invokeAndWait(() -> {
            assertEquals("in-progress custom answer", bar.customInputField().getText());
            assertTrue(bar.headerText().contains("(1 of 2 pending)"));
            JButton submitCustom = bar.buttons().stream()
                    .filter(b -> b.getText().equals("Submit custom"))
                    .findFirst().orElseThrow();
            submitCustom.doClick();
        });
        ChoiceResponse customResponse = choiceFuture.get(2, TimeUnit.SECONDS);
        assertTrue(customResponse.answered());
        assertEquals("in-progress custom answer", customResponse.customText());

        // CapabilityPrompt must display reason and must NOT fire onGrantStateChanged prematurely.
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(bar.bodyText().contains("Target: example.org"));
            assertTrue(bar.bodyText().contains("Fetch external ontology"));
            JButton allowSession = bar.buttons().stream()
                    .filter(b -> b.getText().equals("Allow for this session"))
                    .findFirst().orElseThrow();
            allowSession.doClick();
        });
        assertEquals(CapabilityDecision.ALLOW_SESSION, capFuture.get(2, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {});
        assertEquals(0, grantNotifications.get());
        bar.notifyGrantStateChanged();
        SwingUtilities.invokeAndWait(() -> {});
        assertEquals(1, grantNotifications.get());

        // Disposed bar rejects new prompts immediately.
        disposed.set(true);
        assertEquals(WriteDecision.DENY, CompletableFuture.supplyAsync(
                () -> bar.confirmWrite(PRINCIPAL, "after dispose")).get(2, TimeUnit.SECONDS));
    }

    @Test
    void choiceQuestionForwardsToTranscriptPlacesCustomLastWithAdjacentSubmitAndWrapsLongOptions()
            throws Exception {
        java.util.List<String> transcriptQuestions = new java.util.ArrayList<>();
        java.util.List<ChoiceResponse> answeredCallbacks = new java.util.ArrayList<>();
        AssistantPromptBar bar = new AssistantPromptBar(
                p -> true, () -> false, null, 5_000L, transcriptQuestions::add, answeredCallbacks::add);
        bar.setSize(420, 300);

        String longOption = "OTTR (stOTTR) — Full OWL expressivity including nested class expressions "
                + "(e.g., MachineLearningTrainingAlgorithm) with split template + instances.";
        CompletableFuture<ChoiceResponse> choiceFuture = CompletableFuture.supplyAsync(
                () -> bar.askChoice(PRINCIPAL, new ChoiceRequest(
                        "Which export format would you like?",
                        List.of(
                                new ChoiceOption("ottr", longOption, null),
                                new ChoiceOption("robot", "ROBOT TSV", null)),
                        true,
                        "ottr")));
        waitForQueueSize(bar, 1);

        SwingUtilities.invokeAndWait(() -> {
            bar.doLayout();
            assertEquals(List.of("Which export format would you like?"), transcriptQuestions,
                    "question text must be forwarded to the main chat transcript");
            assertFalse(bar.textBoxPanel().isVisible(),
                    "duplicate top question panel must stay hidden for single transcript-backed choice");

            List<JButton> buttons = bar.buttons();
            assertEquals(4, buttons.size());
            assertEquals(longOption, buttons.get(0).getText());
            assertEquals("ROBOT TSV", buttons.get(1).getText());
            assertEquals("Submit custom", buttons.get(2).getText());
            assertEquals("Cancel", buttons.get(3).getText());
            for (JButton b : buttons) {
                assertEquals(Boolean.TRUE, b.getClientProperty("html.disable"));
            }

            // Custom input row must sit below option buttons with Submit custom directly inside it.
            assertTrue(SwingUtilities.isDescendingFrom(buttons.get(2), bar.customRowPanel()),
                    "Submit custom must live directly beside Custom input field");
            assertTrue(SwingUtilities.isDescendingFrom(bar.customInputField(), bar.customRowPanel()),
                    "Custom input field must live inside customRowPanel");
            int lastOptionY = SwingUtilities.convertPoint(buttons.get(1), 0, 0, bar).y;
            int customRowY = SwingUtilities.convertPoint(bar.customRowPanel(), 0, 0, bar).y;
            assertTrue(customRowY >= lastOptionY,
                    "Custom row (y=" + customRowY + ") must appear below option buttons (y=" + lastOptionY + ")");

            // Long option wraps onto >= 2 lines and never overflows container width.
            JButton ottrBtn = buttons.get(0);
            ottrBtn.setSize(380, 20);
            var fm = ottrBtn.getFontMetrics(ottrBtn.getFont());
            List<String> wrapped = AssistantPromptBar.WrappingOptionButton.wrapLines(
                    longOption, fm, 360);
            assertTrue(wrapped.size() >= 2, "long option should wrap to 2+ lines: " + wrapped);
            for (String line : wrapped) {
                assertTrue(fm.stringWidth(line) <= 360,
                        "wrapped line exceeds width: " + line);
            }
            assertTrue(ottrBtn.getPreferredSize().width <= 420,
                    "wrapping option button must not overflow container width");
            assertTrue(ottrBtn.getPreferredSize().height > buttons.get(1).getPreferredSize().height,
                    "multi-line option must be taller than single-line option");

            buttons.get(0).doClick();
        });
        ChoiceResponse response = choiceFuture.get(2, TimeUnit.SECONDS);
        assertTrue(response.answered());
        assertEquals("ottr", response.selectedId());
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(1, answeredCallbacks.size(), "choice answer callback must fire once");
            assertEquals(response, answeredCallbacks.get(0));
            assertEquals(longOption + " (selected_id: ottr)",
                    ChatView.formatChoiceResponse(answeredCallbacks.get(0)));
            assertEquals("my custom answer (selected_id: __custom__)",
                    ChatView.formatChoiceResponse(new ChoiceResponse(
                            true, "__custom__", "my custom answer", "my custom answer", null)));
            assertEquals("(answered: false, reason: cancelled)",
                    ChatView.formatChoiceResponse(new ChoiceResponse(
                            false, null, null, null, "cancelled")));
        });
    }

    private static void waitForQueueSize(AssistantPromptBar bar, int expected) throws Exception {
        long deadline = System.currentTimeMillis() + 2_000L;
        while (System.currentTimeMillis() < deadline) {
            if (bar.queueSize() >= expected) {
                return;
            }
            Thread.sleep(10L);
        }
        throw new AssertionError("Timed out waiting for queueSize >= " + expected);
    }
}
