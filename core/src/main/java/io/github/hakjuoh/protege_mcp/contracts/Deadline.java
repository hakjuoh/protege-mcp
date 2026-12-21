package io.github.hakjuoh.protege_mcp.contracts;

import java.util.concurrent.TimeUnit;

/**
 * Overflow-safe monotonic deadline backed by {@link System#nanoTime()} for computing remaining
 * time budgets across multi-step operations.
 */
public final class Deadline {

    private final long deadlineNanos;
    private final long totalTimeoutMs;

    private Deadline(long deadlineNanos, long totalTimeoutMs) {
        this.deadlineNanos = deadlineNanos;
        this.totalTimeoutMs = totalTimeoutMs;
    }

    /** Start a deadline expiring {@code timeoutMs} milliseconds from now. */
    public static Deadline afterMillis(long timeoutMs) {
        long clamped = Math.max(0L, timeoutMs);
        return new Deadline(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(clamped), clamped);
    }

    public long totalTimeoutMs() {
        return totalTimeoutMs;
    }

    public long remainingNanos() {
        return deadlineNanos - System.nanoTime();
    }

    /** Remaining budget in milliseconds (may be negative or zero once expired). */
    public long remainingMillis() {
        return TimeUnit.NANOSECONDS.toMillis(remainingNanos());
    }

    /** True once the deadline has elapsed ({@code remainingNanos() <= 0}). */
    public boolean isExpired() {
        return remainingNanos() <= 0L;
    }

    /**
     * Remaining budget in milliseconds floored to {@code 1}, or {@code 0} if already expired.
     * Useful when sub-millisecond remaining budgets should still pass a positive timeout downstream.
     */
    public long remainingPositiveMillis() {
        long nanos = remainingNanos();
        if (nanos <= 0L) {
            return 0L;
        }
        return Math.max(1L, TimeUnit.NANOSECONDS.toMillis(nanos));
    }
}
