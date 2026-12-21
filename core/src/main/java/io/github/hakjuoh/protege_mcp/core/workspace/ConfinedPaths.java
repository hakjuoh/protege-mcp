package io.github.hakjuoh.protege_mcp.core.workspace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Shared symlink-aware path canonicalization and root-confinement helpers for both existing files
 * and not-yet-created target paths.
 */
public final class ConfinedPaths {

    private ConfinedPaths() {
    }

    /** Return the deepest existing ancestor (without following symlinks) of {@code candidate}, or {@code null}. */
    public static Path nearestExistingAncestor(Path candidate) {
        Path current = candidate;
        while (current != null && !Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
            current = current.getParent();
        }
        return current;
    }

    /**
     * Canonicalize {@code candidate} even when its leaf (or trailing parent directories) does not
     * exist yet: resolves the deepest existing ancestor via {@link Path#toRealPath} and appends
     * any non-existent trailing path segments.
     */
    public static Path canonicalizePending(Path candidate) throws IOException {
        Path normalized = candidate.toAbsolutePath().normalize();
        if (Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)) {
            return normalized.toRealPath();
        }
        Deque<Path> suffix = new ArrayDeque<>();
        Path existing = normalized;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            Path name = existing.getFileName();
            if (name != null) {
                suffix.push(name);
            }
            existing = existing.getParent();
        }
        Path base = existing != null ? existing.toRealPath() : normalized.getRoot();
        if (base == null) {
            throw new IOException("No existing ancestor for path: " + candidate);
        }
        while (!suffix.isEmpty()) {
            base = base.resolve(suffix.pop());
        }
        return base.normalize();
    }

    /**
     * Same as {@link #canonicalizePending(Path)}, but returns {@code null} when no existing
     * ancestor exists or when the deepest existing ancestor is itself a symbolic link.
     */
    public static Path canonicalizePendingNoSymlinkAncestor(Path candidate) throws IOException {
        Path normalized = candidate.toAbsolutePath().normalize();
        Deque<Path> suffix = new ArrayDeque<>();
        Path existing = normalized;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            Path name = existing.getFileName();
            if (name != null) {
                suffix.push(name);
            }
            existing = existing.getParent();
        }
        if (existing == null || Files.isSymbolicLink(existing)) {
            return null;
        }
        Path canonical = existing.toRealPath();
        while (!suffix.isEmpty()) {
            canonical = canonical.resolve(suffix.pop());
        }
        return canonical.normalize();
    }

    /** True when {@code canonicalTarget} is equal to or nested beneath {@code realRoot}. */
    public static boolean isWithinRoot(Path canonicalTarget, Path realRoot) {
        return canonicalTarget != null && realRoot != null && canonicalTarget.startsWith(realRoot);
    }

    /** True when {@code canonicalTarget} is strictly nested beneath {@code realRoot}. */
    public static boolean isStrictlyWithinRoot(Path canonicalTarget, Path realRoot) {
        return isWithinRoot(canonicalTarget, realRoot) && !canonicalTarget.equals(realRoot);
    }
}
