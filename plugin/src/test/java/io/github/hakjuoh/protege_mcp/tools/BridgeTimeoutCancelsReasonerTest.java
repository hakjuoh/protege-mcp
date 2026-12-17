package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** A bridge timeout must reach the reasoner, not merely abandon the worker thread that is running it. */
class BridgeTimeoutCancelsReasonerTest {

    @Test
    void aTimedOutOperationRunsTheCancelHook() throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean();
        CountDownLatch release = new CountDownLatch(1);

        ToolArgException timeout = assertThrows(ToolArgException.class, () ->
                BridgeTools.runWithTimeout(100, "bridge_test", () -> {
                    // Stands in for a reasoner that ignores Thread.interrupt and only stops via interrupt().
                    release.await(10, TimeUnit.SECONDS);
                    return "late";
                }, () -> {
                    cancelled.set(true);
                    release.countDown();
                }));

        assertTrue(timeout.getMessage().contains("timed out"), timeout.getMessage());
        assertTrue(cancelled.get(), "the reasoner-cancel hook ran when the budget expired");
    }
}
