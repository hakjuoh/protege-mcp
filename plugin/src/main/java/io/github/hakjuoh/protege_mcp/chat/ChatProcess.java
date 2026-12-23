package io.github.hakjuoh.protege_mcp.chat;

import java.util.concurrent.atomic.AtomicBoolean;

import io.github.hakjuoh.protege_mcp.core.io.BoundedSubprocess;

/**
 * A handle to a running provider turn: the spawned CLI {@link Process} plus the daemon worker that
 * pumps its output. Used by the panel to {@link #cancel()} an in-flight turn (Stop button / view
 * dispose). Construction is package-private — only {@link CliSupport#spawn} makes these.
 */
public final class ChatProcess {

    private final Process process;
    private final Thread worker;
    private final AtomicBoolean cancelled = new AtomicBoolean();

    ChatProcess(Process process, Thread worker) {
        this.process = process;
        this.worker = worker;
    }

    public boolean isAlive() {
        return process.isAlive();
    }

    /** True once {@link #cancel()} has been requested for this process. */
    public boolean isCancelled() {
        return cancelled.get();
    }

    /**
     * Stop the turn. Returns immediately (safe to call on the EDT): closes stdin, snapshots and
     * requests termination of the entire process tree, escalates to a force-kill on a short-lived
     * daemon thread if any process does not exit promptly, and closes stdout/stderr so pump threads
     * always complete. Idempotent — repeated calls are no-ops.
     */
    public void cancel() {
        if (!cancelled.compareAndSet(false, true)) {
            return;
        }
        BoundedSubprocess.cancelProcessTreeAsync(process, 1500L, "protege-chat-kill");
    }
}
