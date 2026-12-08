package io.github.hakjuoh.protege_mcp.core.audit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.ConcurrentHashMap;

/** JVM- and process-wide serialization for one project's append/rotate/export boundary. */
final class AuditFileMutex {

    private static final ConcurrentHashMap<Path, Object> JVM_LOCKS = new ConcurrentHashMap<>();
    private static final long LOCK_TIMEOUT_NANOS = 1_000_000_000L;
    private static final int INITIAL_BACKOFF_MILLIS = 2;
    private static final int MAX_BACKOFF_MILLIS = 50;

    @FunctionalInterface
    interface IoOperation<T> {
        T run() throws IOException;
    }

    private AuditFileMutex() {
    }

    static <T> T withLock(Path auditRoot, String projectHash, IoOperation<T> operation) {
        if (projectHash == null || !projectHash.matches("^[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("invalid audit project hash");
        }
        Path normalizedRoot = auditRoot.toAbsolutePath().normalize();
        Path canonicalRoot;
        try {
            if (Files.exists(normalizedRoot, LinkOption.NOFOLLOW_LINKS)
                    && Files.isSymbolicLink(normalizedRoot)) {
                throw new IllegalStateException("audit root must not be a symbolic link");
            }
            canonicalRoot = canonicalizeAuditRoot(normalizedRoot);
        } catch (IOException e) {
            throw new UncheckedIOException("could not prepare the audit lock directory", e);
        }
        Path lockDirectory = canonicalRoot.resolve(".locks").normalize();
        try {
            if (Files.exists(lockDirectory, LinkOption.NOFOLLOW_LINKS)
                    && Files.isSymbolicLink(lockDirectory)) {
                throw new IllegalStateException("audit lock directory must not be a symbolic link");
            }
            try {
                Files.createDirectories(lockDirectory);
            } catch (FileAlreadyExistsException raced) {
                if (Files.isSymbolicLink(lockDirectory) || !Files.isDirectory(lockDirectory)) {
                    throw raced;
                }
            }
            AuditLog.restrictDirectory(lockDirectory);
        } catch (IOException e) {
            throw new UncheckedIOException("could not prepare the audit lock directory", e);
        }
        // Exactly 256 possible shard files bound both disk use and in-process lock identities.
        Path lock = lockDirectory.resolve(projectHash.substring(0, 2) + ".lock");
        Object monitor = JVM_LOCKS.computeIfAbsent(lock, ignored -> new Object());
        synchronized (monitor) {
            try {
                if (Files.exists(lock, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(lock)) {
                    throw new IllegalStateException("audit project lock must not be a symbolic link");
                }
                if (!Files.exists(lock, LinkOption.NOFOLLOW_LINKS)) {
                    try {
                        try {
                            Files.createFile(lock, PosixFilePermissions.asFileAttribute(
                                    PosixFilePermissions.fromString("rw-------")));
                        } catch (FileAlreadyExistsException raced) {
                            // Another process created the same project lock after our existence check.
                        }
                    } catch (UnsupportedOperationException nonPosix) {
                        try {
                            Files.createFile(lock);
                        } catch (FileAlreadyExistsException raced) {
                            // Same cross-process first-use race on a non-POSIX filesystem.
                        }
                    }
                }
                AuditLog.restrictFile(lock);
                try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.WRITE,
                        LinkOption.NOFOLLOW_LINKS);
                        FileLock ignored = acquireWithBackoff(channel)) {
                    return operation.run();
                }
            } catch (IOException e) {
                throw new UncheckedIOException("could not acquire the audit project lock", e);
            }
        }
    }

    private static Path canonicalizeAuditRoot(Path normalizedRoot) throws IOException {
        if (Files.exists(normalizedRoot, LinkOption.NOFOLLOW_LINKS)) {
            return normalizedRoot.toRealPath();
        }
        java.util.List<Path> pending = new java.util.ArrayList<>();
        Path probe = normalizedRoot;
        while (probe != null && !Files.exists(probe, LinkOption.NOFOLLOW_LINKS)) {
            if (probe.getFileName() != null) {
                pending.add(probe.getFileName());
            }
            probe = probe.getParent();
        }
        Path base = probe != null ? probe.toRealPath() : normalizedRoot.getRoot();
        for (int i = pending.size() - 1; i >= 0; i--) {
            base = base.resolve(pending.get(i));
        }
        return base.normalize();
    }

    private static FileLock acquireWithBackoff(FileChannel channel) throws IOException {
        long deadline = System.nanoTime() + LOCK_TIMEOUT_NANOS;
        int backoffMillis = INITIAL_BACKOFF_MILLIS;
        while (true) {
            try {
                FileLock lock = channel.tryLock();
                if (lock != null) {
                    return lock;
                }
            } catch (OverlappingFileLockException contended) {
                // Retry with bounded backoff when another channel briefly holds the OS file lock.
            }
            if (System.nanoTime() >= deadline) {
                throw new IOException("timed out waiting for audit project lock");
            }
            try {
                Thread.sleep(backoffMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted waiting for audit project lock", interrupted);
            }
            backoffMillis = Math.min(MAX_BACKOFF_MILLIS, backoffMillis * 2);
        }
    }
}
