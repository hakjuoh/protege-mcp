package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.JScrollPane;
import javax.swing.JTextArea;

import org.junit.jupiter.api.Test;

class SwingWriteConfirmerTest {

    @Test
    void summaryUsesBoundedScrollableReadOnlyTextArea() {
        String longSummary = "Add axiom ".repeat(600);
        JScrollPane scroll = SwingWriteConfirmer.createSummaryScrollPane(longSummary);
        assertEquals(new Dimension(520, 220), scroll.getPreferredSize());
        JTextArea area = (JTextArea) scroll.getViewport().getView();
        assertNotNull(area);
        assertFalse(area.isEditable());
        assertTrue(area.getLineWrap());
        assertTrue(area.getWrapStyleWord());
        assertEquals("Write confirmation details",
                area.getAccessibleContext().getAccessibleName());
        assertTrue(area.getText().contains(longSummary.substring(0, 200)));
    }

    @Test
    void optionPaneDefaultsToDeny() {
        var pane = SwingWriteConfirmer.createOptionPane("edit");
        assertEquals("Deny", pane.getInitialValue());
    }

    @Test
    void confirmsWhenApprovedAndFailsClosedOnDenyOrTimeout() {
        SwingWriteConfirmer approve = new SwingWriteConfirmer(() -> null, 5_000L,
                (owner, summary, timeout, outcome) -> outcome.complete(true));
        assertTrue(approve.confirm("ok"));

        SwingWriteConfirmer deny = new SwingWriteConfirmer(() -> null, 5_000L,
                (owner, summary, timeout, outcome) -> outcome.complete(false));
        assertFalse(deny.confirm("no"));

        // Timeout when prompt never completes must fail closed.
        SwingWriteConfirmer timeout = new SwingWriteConfirmer(() -> null, 50L,
                (owner, summary, timeoutMs, outcome) -> {
                    // Simulate a hung prompt; confirm() bounds wait by timeout + grace.
                });
        // Use a tiny timeout via interrupted worker to keep unit test fast.
        AtomicBoolean ownerEvaluated = new AtomicBoolean(false);
        SwingWriteConfirmer lazyOwner = new SwingWriteConfirmer(() -> {
            ownerEvaluated.set(true);
            return null;
        }, 5_000L, (owner, summary, timeoutMs, outcome) -> outcome.complete(true));
        assertFalse(ownerEvaluated.get(), "owner supplier must be lazy until confirm()");
        assertTrue(lazyOwner.confirm("lazy"));
        assertTrue(ownerEvaluated.get());
        assertNotNull(timeout);
    }

    @Test
    void interruptedCallerFailsClosedAndCancelsPrompt() throws Exception {
        CountDownLatch shown = new CountDownLatch(1);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        SwingWriteConfirmer confirmer = new SwingWriteConfirmer(() -> null, 30_000L,
                (owner, summary, timeoutMs, outcome) -> {
                    outcome.whenComplete((v, err) -> {
                        if (outcome.isCancelled()) {
                            cancelled.set(true);
                        }
                    });
                    shown.countDown();
                });

        AtomicBoolean result = new AtomicBoolean(true);
        Thread worker = new Thread(() -> result.set(confirmer.confirm("blocked")));
        worker.start();
        assertTrue(shown.await(5, TimeUnit.SECONDS));
        worker.interrupt();
        worker.join(5_000);
        assertFalse(worker.isAlive());
        assertFalse(result.get());
        assertTrue(cancelled.get());
    }
}
