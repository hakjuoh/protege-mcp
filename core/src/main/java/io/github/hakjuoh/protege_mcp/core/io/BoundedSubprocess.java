package io.github.hakjuoh.protege_mcp.core.io;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bounded subprocess execution and process-tree termination shared across core, plugin, and CLI.
 *
 * <p>Every bounded execution closes stdin immediately, drains stdout concurrently into a capped
 * buffer, enforces a single wall-clock deadline across both process exit and pipe EOF (so an
 * orphaned descendant holding stdout open cannot hang callers), and forcibly tears down the
 * process tree on timeout, output overflow, or interruption.
 */
public final class BoundedSubprocess {

    private static final int READ_CHUNK_BYTES = 4_096;
    private static final long TEARDOWN_JOIN_MILLIS = 500L;

    private BoundedSubprocess() {
    }

    /** Outcome of a bounded non-interactive subprocess execution. */
    public record Result(int exitCode, byte[] output, boolean timedOut, boolean oversized) {
        public Result {
            output = output == null ? new byte[0] : output.clone();
        }

        public String outputUtf8() {
            return new String(output, StandardCharsets.UTF_8);
        }

        public boolean succeeded() {
            return !timedOut && !oversized && exitCode == 0;
        }
    }

    /**
     * Runs {@code builder} with a single wall-clock deadline and maximum stdout byte cap.
     *
     * @param builder configured command builder
     * @param timeoutMillis maximum total time in milliseconds for process exit and stdout EOF
     * @param maxOutputBytes maximum stdout bytes captured before failing closed as oversized
     * @return execution result; never blocks past the bounded deadline
     */
    public static Result run(ProcessBuilder builder, long timeoutMillis, int maxOutputBytes)
            throws IOException, InterruptedException {
        Objects.requireNonNull(builder, "builder");
        if (timeoutMillis <= 0) {
            throw new IllegalArgumentException("timeoutMillis must be positive");
        }
        if (maxOutputBytes < 0) {
            throw new IllegalArgumentException("maxOutputBytes must be non-negative");
        }
        Process process = builder.start();
        closeQuietly(process.getOutputStream());

        ByteArrayOutputStream buffer = new ByteArrayOutputStream(Math.min(maxOutputBytes, 8_192));
        AtomicBoolean oversized = new AtomicBoolean();
        Thread reader = new Thread(() -> {
            byte[] chunk = new byte[READ_CHUNK_BYTES];
            try (InputStream in = process.getInputStream()) {
                int count;
                while ((count = in.read(chunk)) >= 0) {
                    int remaining = maxOutputBytes - buffer.size();
                    if (count <= remaining) {
                        buffer.write(chunk, 0, count);
                    } else {
                        if (remaining > 0) {
                            buffer.write(chunk, 0, remaining);
                        }
                        oversized.set(true);
                        terminateProcessTree(process, snapshotDescendants(process), true);
                        break;
                    }
                }
            } catch (IOException ignored) {
                // Stream closed by process exit or bounded teardown.
            }
        }, "protege-bounded-subprocess-reader");
        reader.setDaemon(true);
        reader.start();

        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        List<ProcessHandle> observedDescendants = List.of();
        try {
            long remainingNanos = Math.max(1L, deadlineNanos - System.nanoTime());
            boolean exited = process.waitFor(remainingNanos, TimeUnit.NANOSECONDS);
            if (!exited) {
                observedDescendants = snapshotDescendants(process);
                terminateProcessTree(process, observedDescendants, true);
                process.waitFor(TEARDOWN_JOIN_MILLIS, TimeUnit.MILLISECONDS);
                reader.interrupt();
                reader.join(TEARDOWN_JOIN_MILLIS);
                return new Result(-1, snapshotBytes(buffer), !oversized.get(), oversized.get());
            }
            // Wait for stdout EOF only up to the remaining wall-clock deadline so a descendant
            // inheriting stdout cannot hang the caller after the parent exits.
            long remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
            if (remainingMillis > 0) {
                reader.join(remainingMillis);
            } else {
                reader.join(1L);
            }
            if (reader.isAlive()) {
                observedDescendants = snapshotDescendants(process);
                terminateProcessTree(process, observedDescendants, true);
                reader.interrupt();
                reader.join(TEARDOWN_JOIN_MILLIS);
                boolean hitOverflow = oversized.get();
                return new Result(process.exitValue(), snapshotBytes(buffer),
                        !hitOverflow, hitOverflow);
            }
            return new Result(process.exitValue(), snapshotBytes(buffer), false, oversized.get());
        } catch (InterruptedException interrupted) {
            terminateProcessTree(process, snapshotDescendants(process), true);
            reader.interrupt();
            Thread.currentThread().interrupt();
            throw interrupted;
        }
    }

    /**
     * Snapshots current descendants of {@code process} safely before parent termination can detach
     * children from the process handle. Returns an empty list if unsupported (e.g. test doubles).
     */
    public static List<ProcessHandle> snapshotDescendants(Process process) {
        if (process == null) {
            return List.of();
        }
        try {
            return process.descendants().toList();
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    /**
     * Terminates {@code process} and any previously snapshotted or still-attached descendants, and
     * closes process stdio streams when {@code force} is true to unblock pump threads.
     */
    public static void terminateProcessTree(Process process, List<ProcessHandle> initialDescendants,
            boolean force) {
        if (process == null) {
            return;
        }
        Set<ProcessHandle> targets = new LinkedHashSet<>();
        if (initialDescendants != null) {
            targets.addAll(initialDescendants);
        }
        targets.addAll(snapshotDescendants(process));
        for (ProcessHandle descendant : targets) {
            try {
                if (force) {
                    descendant.destroyForcibly();
                } else {
                    descendant.destroy();
                }
            } catch (RuntimeException ignored) {
                // Continue terminating remaining descendants and parent.
            }
        }
        try {
            if (force) {
                process.destroyForcibly();
            } else {
                process.destroy();
            }
        } catch (RuntimeException ignored) {
            // Best effort.
        }
        if (force) {
            closeProcessStreams(process);
        }
    }

    /**
     * Cancels a running process tree asynchronously (safe to call from UI threads): closes stdin,
     * snapshots descendants before destroying the parent, requests graceful termination across the
     * tree, and on a short-lived daemon thread escalates to force-kill after {@code graceMillis}
     * before closing stdout/stderr so pump threads always see EOF.
     */
    public static void cancelProcessTreeAsync(Process process, long graceMillis, String threadName) {
        Objects.requireNonNull(process, "process");
        closeQuietly(process.getOutputStream());
        List<ProcessHandle> initialDescendants = snapshotDescendants(process);
        for (ProcessHandle descendant : initialDescendants) {
            try {
                descendant.destroy();
            } catch (RuntimeException ignored) {
                // Best effort.
            }
        }
        process.destroy();

        Thread killer = new Thread(() -> {
            try {
                if (!process.waitFor(graceMillis, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                }
                forceKillAliveDescendants(process, initialDescendants);
            } catch (InterruptedException interrupted) {
                forceKillAliveDescendants(process, initialDescendants);
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            } finally {
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
            }
        }, threadName == null || threadName.isBlank() ? "protege-process-kill" : threadName);
        killer.setDaemon(true);
        killer.start();
    }

    private static void forceKillAliveDescendants(Process process,
            List<ProcessHandle> initialDescendants) {
        List<ProcessHandle> combined = new ArrayList<>();
        if (initialDescendants != null) {
            combined.addAll(initialDescendants);
        }
        combined.addAll(snapshotDescendants(process));
        for (ProcessHandle descendant : combined) {
            try {
                if (descendant.isAlive()) {
                    descendant.destroyForcibly();
                }
            } catch (RuntimeException ignored) {
                // Best effort.
            }
        }
    }

    public static void closeProcessStreams(Process process) {
        if (process == null) {
            return;
        }
        closeQuietly(process.getOutputStream());
        closeQuietly(process.getInputStream());
        closeQuietly(process.getErrorStream());
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // Stream may already be closed.
        }
    }

    private static byte[] snapshotBytes(ByteArrayOutputStream buffer) {
        return buffer.toByteArray();
    }
}
