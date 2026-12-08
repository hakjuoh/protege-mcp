package io.github.hakjuoh.protege_mcp.core.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuditFileMutexConcurrencyTest {

    @Test
    void concurrentLocksAcrossSymlinkAliasAndRealParentSerializeWithoutOverlappingLockError(
            @TempDir Path temp) throws Exception {
        Path realBase = Files.createDirectories(temp.toRealPath().resolve("real-base"));
        Path realAudit = Files.createDirectories(realBase.resolve("audit"));
        Path aliasBase = temp.resolve("alias-base");
        try {
            Files.createSymbolicLink(aliasBase, realBase);
        } catch (UnsupportedOperationException | SecurityException unsupported) {
            Assumptions.assumeTrue(false, "symlinks unsupported in test filesystem");
        }
        Path aliasAudit = aliasBase.resolve("audit");
        assertTrue(Files.isDirectory(aliasAudit));
        assertFalse(Files.isSymbolicLink(realAudit), "audit root itself is not a symlink");

        String projectHash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        int threads = 12;
        int iterations = 25;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger completed = new AtomicInteger();
        List<Future<Throwable>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                Path root = (t % 2 == 0) ? realAudit : aliasAudit;
                Callable<Throwable> task = () -> {
                    ready.countDown();
                    start.await();
                    for (int i = 0; i < iterations; i++) {
                        AuditFileMutex.withLock(root, projectHash, () -> {
                            completed.incrementAndGet();
                            return null;
                        });
                    }
                    return null;
                };
                futures.add(pool.submit(() -> {
                    try {
                        return task.call();
                    } catch (Throwable error) {
                        return error;
                    }
                }));
            }
            ready.await();
            start.countDown();
            for (Future<Throwable> future : futures) {
                Throwable err = future.get();
                if (err != null) {
                    throw new AssertionError("concurrent AuditFileMutex failed: " + err, err);
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(threads * iterations, completed.get());
    }

    @Test
    void transientContentionBacksOffAndAcquiresLockCleanly(@TempDir Path temp) throws Exception {
        Path realAudit = Files.createDirectories(temp.toRealPath().resolve("backoff-audit"));
        Path locksDir = Files.createDirectories(realAudit.resolve(".locks"));
        String projectHash = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
        Path lockFile = locksDir.resolve(projectHash.substring(0, 2) + ".lock");
        Files.createFile(lockFile);

        CountDownLatch locked = new CountDownLatch(1);
        ExecutorService holder = Executors.newSingleThreadExecutor();
        try {
            Future<?> holdFuture = holder.submit(() -> {
                try (FileChannel ch = FileChannel.open(lockFile, StandardOpenOption.WRITE);
                        FileLock ignored = ch.lock()) {
                    locked.countDown();
                    Thread.sleep(60);
                }
                return null;
            });
            locked.await();
            String result = AuditFileMutex.withLock(realAudit, projectHash, () -> "acquired");
            assertEquals("acquired", result);
            holdFuture.get();
        } finally {
            holder.shutdownNow();
        }
    }
}
