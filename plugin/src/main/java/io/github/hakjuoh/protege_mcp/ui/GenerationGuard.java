package io.github.hakjuoh.protege_mcp.ui;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe monotonic generation counter used by Swing panels and controllers to discard stale
 * asynchronous worker completions after a newer request or disposal supersedes them.
 */
final class GenerationGuard {

    private final AtomicLong generation = new AtomicLong();

    /** Advance the generation and return the new token for an in-flight operation. */
    long next() {
        return generation.incrementAndGet();
    }

    /** Invalidate any previously issued token without needing its value. */
    void invalidate() {
        generation.incrementAndGet();
    }

    /** Return the current generation token without advancing it. */
    long current() {
        return generation.get();
    }

    /** Return {@code true} iff {@code token} still matches the current generation. */
    boolean isCurrent(long token) {
        return generation.get() == token;
    }

    /** Run {@code action} only if {@code token} is still current. */
    void ifCurrent(long token, Runnable action) {
        if (isCurrent(token)) {
            action.run();
        }
    }
}
