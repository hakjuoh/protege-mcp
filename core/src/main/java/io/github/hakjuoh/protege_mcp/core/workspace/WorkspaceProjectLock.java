package io.github.hakjuoh.protege_mcp.core.workspace;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;

/**
 * One authoritative advisory process lock shared by every mutation of a project root.
 *
 * <p>Uses a single owner-only {@code .protege-mcp.lock} file in the canonical project root whose
 * contents carry the authenticated project-root identity digest. The lock file is deleted on
 * {@link Handle#close()} while the OS lock is still held so idle workspaces remain clean; acquire
 * re-verifies the locked inode after {@code tryLock()} and retries transparently if a concurrent
 * holder unlinked the file right before closing.
 */
final class WorkspaceProjectLock {

    static final String LOCK_FILENAME = ".protege-mcp.lock";
    private static final int MAX_ACQUIRE_ATTEMPTS = 16;
    private static final long PUBLISH_RACE_BACKOFF_NANOS = 2_000_000L;
    private static final Set<Path> PROCESS_LOCKS = new HashSet<>();

    private WorkspaceProjectLock() {
    }

    static Handle acquire(Path compatibilityStateRoot, Path projectRoot) throws IOException {
        Path root = protectedProjectRoot(compatibilityStateRoot, projectRoot);
        Path path = root.resolve(LOCK_FILENAME);
        synchronized (PROCESS_LOCKS) {
            if (!PROCESS_LOCKS.add(path)) {
                throw new ProjectFileLock.UnavailableException(
                        "workspace transaction lock is already held");
            }
        }
        boolean complete = false;
        try {
            IOException lastDetach = null;
            for (int attempt = 0; attempt < MAX_ACQUIRE_ATTEMPTS; attempt++) {
                FileChannel channel = null;
                FileLock lock = null;
                try {
                    ensureLockFile(root);
                    BasicFileAttributes before;
                    try {
                        before = validateLockFile(root);
                    } catch (NoSuchFileException unlinkedByClosingHolder) {
                        lastDetach = unlinkedByClosingHolder;
                        continue;
                    } catch (TransientLinkCountException concurrentPublishOrUnlink) {
                        // Two transient link-count races can occur under concurrent processes:
                        // - nlink == 2: ensureLockFile is between createLink(lockPath, temp) and
                        //   deleteIfExists(temp);
                        // - nlink == 0: Handle.close() unlinked lockPath on Linux VFS and lstat
                        //   briefly observed i_nlink == 0 before dentry removal.
                        // Retry briefly before failing closed.
                        lastDetach = new IOException(concurrentPublishOrUnlink.getMessage());
                        LockSupport.parkNanos(PUBLISH_RACE_BACKOFF_NANOS);
                        continue;
                    }
                    try {
                        channel = FileChannel.open(path,
                                StandardOpenOption.READ, StandardOpenOption.WRITE,
                                LinkOption.NOFOLLOW_LINKS);
                    } catch (NoSuchFileException unlinkedByClosingHolder) {
                        lastDetach = unlinkedByClosingHolder;
                        continue;
                    }
                    BasicFileAttributes opened;
                    try {
                        opened = Files.readAttributes(path,
                                BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    } catch (NoSuchFileException unlinkedByClosingHolder) {
                        closeQuietly(channel);
                        lastDetach = unlinkedByClosingHolder;
                        continue;
                    }
                    if (!before.fileKey().equals(opened.fileKey())) {
                        closeQuietly(channel);
                        lastDetach = new IOException("workspace lock pathname detached during acquisition");
                        continue;
                    }
                    try {
                        lock = channel.tryLock();
                    } catch (OverlappingFileLockException held) {
                        lock = null;
                    }
                    if (lock == null) {
                        closeQuietly(channel);
                        throw new ProjectFileLock.UnavailableException(
                                "workspace transaction lock is already held");
                    }
                    BasicFileAttributes locked;
                    try {
                        locked = Files.readAttributes(path,
                                BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    } catch (NoSuchFileException unlinkedByClosingHolder) {
                        releaseQuietly(lock, channel);
                        lastDetach = unlinkedByClosingHolder;
                        continue;
                    }
                    if (!before.fileKey().equals(locked.fileKey())) {
                        releaseQuietly(lock, channel);
                        lastDetach = new IOException("workspace lock pathname detached during acquisition");
                        continue;
                    }
                    Handle handle = new Handle(channel, lock, root, path, before.fileKey());
                    complete = true;
                    return handle;
                } catch (ProjectFileLock.UnavailableException held) {
                    throw held;
                } catch (IOException | RuntimeException failure) {
                    releaseQuietly(lock, channel);
                    throw failure;
                }
            }
            throw lastDetach != null ? lastDetach
                    : new IOException("workspace lock pathname detached during acquisition");
        } finally {
            if (!complete) {
                releaseProcessReservation(path);
            }
        }
    }

    static Path path(Path compatibilityStateRoot, Path projectRoot) throws IOException {
        Path root = protectedProjectRoot(compatibilityStateRoot, projectRoot);
        return root.resolve(LOCK_FILENAME);
    }

    static boolean isReservedLockFile(Path candidate) throws IOException {
        if (candidate.getFileName() == null
                || !LOCK_FILENAME.equals(candidate.getFileName().toString())) {
            return false;
        }
        try {
            Path root = candidate.getParent().toRealPath();
            if (processReserved(candidate)) {
                PosixFileAttributes rootAttributes = Files.readAttributes(root,
                        PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                validateLockAttributes(candidate, rootAttributes, identityBytes(root));
                return true;
            }
            validateLockFile(root);
            return true;
        } catch (IOException invalidOrIncomplete) {
            return false;
        }
    }

    private static Path protectedProjectRoot(Path compatibilityStateRoot, Path projectRoot)
            throws IOException {
        java.util.Objects.requireNonNull(compatibilityStateRoot, "compatibilityStateRoot");
        Path root = projectRoot.toRealPath();
        PosixFileAttributes attributes;
        try {
            attributes = Files.readAttributes(root, PosixFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
        } catch (UnsupportedOperationException unsupported) {
            throw new IOException("workspace locking requires protected POSIX project roots",
                    unsupported);
        }
        Set<PosixFilePermission> permissions = attributes.permissions();
        if (!attributes.isDirectory() || attributes.isSymbolicLink()
                || permissions.contains(PosixFilePermission.GROUP_WRITE)
                || permissions.contains(PosixFilePermission.OTHERS_WRITE)) {
            throw new IOException("workspace project root is shared-writable: " + root);
        }
        return root;
    }

    private static void ensureLockFile(Path root) throws IOException {
        Path lockPath = root.resolve(LOCK_FILENAME);
        if (Files.exists(lockPath, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        byte[] content = identityBytes(root);
        Path temporary = root.resolve("." + LOCK_FILENAME + "-" + UUID.randomUUID());
        try {
            writeNew(temporary, content);
            try {
                Files.createLink(lockPath, temporary);
            } catch (FileAlreadyExistsException raced) {
                // Another process published the lock file first; caller will validate it.
            }
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
                // Best-effort temp cleanup.
            }
        }
        forceDirectory(root);
    }

    private static BasicFileAttributes validateLockFile(Path root) throws IOException {
        PosixFileAttributes rootAttributes = Files.readAttributes(root,
                PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        Path lockPath = root.resolve(LOCK_FILENAME);
        byte[] expected = identityBytes(root);
        PosixFileAttributes attributes = validateLockAttributes(lockPath, rootAttributes, expected);
        byte[] actual = Files.readAllBytes(lockPath);
        if (!java.util.Arrays.equals(expected, actual)) {
            throw new IOException("workspace lock content does not match project identity: "
                    + lockPath);
        }
        return attributes;
    }

    private static PosixFileAttributes validateLockAttributes(Path path,
            PosixFileAttributes rootAttributes, byte[] expected) throws IOException {
        PosixFileAttributes attributes = Files.readAttributes(path,
                PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile() || attributes.isSymbolicLink()
                || attributes.fileKey() == null
                || !attributes.owner().equals(rootAttributes.owner())
                || !attributes.permissions().equals(
                        PosixFilePermissions.fromString("rw-------"))
                || attributes.size() != expected.length) {
            throw new IOException("workspace lock file is not trusted: " + path);
        }
        Object links;
        try {
            links = Files.getAttribute(path, "unix:nlink", LinkOption.NOFOLLOW_LINKS);
        } catch (UnsupportedOperationException unsupported) {
            throw new IOException("workspace lock hard-link evidence is unavailable", unsupported);
        }
        if (!(links instanceof Number number) || number.intValue() != 1) {
            String message = "workspace lock inode has unexpected link count (" + links + "): " + path;
            if (links instanceof Number count && isTransientLinkCount(count.intValue())) {
                throw new TransientLinkCountException(message);
            }
            throw new IOException(message);
        }
        return attributes;
    }

    static boolean isTransientLinkCount(int count) {
        return count == 0 || count == 2;
    }

    private static final class TransientLinkCountException extends IOException {
        TransientLinkCountException(String message) {
            super(message);
        }
    }

    private static byte[] identityBytes(Path root) {
        String digest = ArtifactStore.sha256(root.toString().getBytes(StandardCharsets.UTF_8));
        return ("protege-mcp-workspace-lock-v1\n" + digest + "\n")
                .getBytes(StandardCharsets.US_ASCII);
    }

    private static void writeNew(Path path, byte[] content) throws IOException {
        try (FileChannel channel = FileChannel.open(path,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            Files.setPosixFilePermissions(path,
                    PosixFilePermissions.fromString("rw-------"));
            ByteBuffer buffer = ByteBuffer.wrap(content);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
    }

    private static void forceDirectory(Path directory) {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException | UnsupportedOperationException ignored) {
            // Directory forcing is provider-specific; metadata validation still fails closed.
        }
    }

    private static void closeQuietly(FileChannel channel) {
        if (channel != null && channel.isOpen()) {
            try {
                channel.close();
            } catch (IOException ignored) {
                // Best-effort cleanup on retry/failure path.
            }
        }
    }

    private static void releaseQuietly(FileLock lock, FileChannel channel) {
        if (lock != null && lock.isValid()) {
            try {
                lock.release();
            } catch (IOException ignored) {
                // Best-effort cleanup on retry/failure path.
            }
        }
        closeQuietly(channel);
    }

    private static void releaseProcessReservation(Path path) {
        synchronized (PROCESS_LOCKS) {
            PROCESS_LOCKS.remove(path);
        }
    }

    private static boolean processReserved(Path path) {
        synchronized (PROCESS_LOCKS) {
            return PROCESS_LOCKS.contains(path);
        }
    }

    record Handle(FileChannel channel, FileLock lock, Path projectRoot, Path lockPath,
            Object lockFileKey) implements AutoCloseable {
        boolean covers(Path requestedProjectRoot, Path expectedLockPath) throws IOException {
            BasicFileAttributes attributes = Files.readAttributes(lockPath,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return lock.isValid()
                    && projectRoot.equals(requestedProjectRoot.toRealPath())
                    && lockPath.equals(expectedLockPath.toRealPath())
                    && attributes.isRegularFile() && !attributes.isSymbolicLink()
                    && lockFileKey.equals(attributes.fileKey());
        }

        @Override
        public void close() throws IOException {
            try {
                try {
                    unlinkIfStillOwned();
                } finally {
                    try {
                        lock.release();
                    } finally {
                        channel.close();
                    }
                }
            } finally {
                releaseProcessReservation(lockPath);
            }
        }

        private void unlinkIfStillOwned() {
            try {
                BasicFileAttributes current = Files.readAttributes(lockPath,
                        BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (current.isRegularFile() && !current.isSymbolicLink()
                        && lockFileKey.equals(current.fileKey())) {
                    Files.deleteIfExists(lockPath);
                }
            } catch (IOException ignored) {
                // Never fail close or delete an unrelated/replaced file.
            }
        }
    }
}
