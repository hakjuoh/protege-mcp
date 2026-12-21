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
