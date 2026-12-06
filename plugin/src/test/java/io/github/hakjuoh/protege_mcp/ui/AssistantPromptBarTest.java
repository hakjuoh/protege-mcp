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
    void timeoutFailsClosedAndCancelAllUnwindsImmediately() throws Exception {
        AssistantPromptBar shortTimeoutBar = new AssistantPromptBar(p -> true, () -> false, null, 60L);
        CapabilityDecision timedOut = CompletableFuture.supplyAsync(() ->
                shortTimeoutBar.confirmCapability(
                        PRINCIPAL, "network:access", "example.org", "fetch"))
                .get(2, TimeUnit.SECONDS);
        assertEquals(CapabilityDecision.DENY, timedOut);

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
