package io.github.hakjuoh.protege_mcp.core.workspace;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Shared owner-only filesystem permission primitives (POSIX {@code 0700}/{@code 0600} with
 * owner-only ACL fallback on non-POSIX filesystems such as Windows).
 *
 * <p>Callers that enforce fail-closed verification on existing trust roots (e.g. broker home or
 * macOS extended-ACL checks) compose their verification policies on top of these primitives.
 */
public final class OwnerOnlyFs {

    public static final Set<PosixFilePermission> DIR_PERMS = Collections.unmodifiableSet(
            EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE));

    public static final Set<PosixFilePermission> FILE_PERMS = Collections.unmodifiableSet(
            EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));

    private OwnerOnlyFs() {
    }

    /**
     * Create {@code dir} (and any missing parents) with owner-only permissions ({@code 0700} or
     * owner-only ACL fallback), tolerating a concurrent creation race only when the existing entry
     * is a non-symlink directory.
     */
    public static void createOwnerOnlyDirectory(Path dir) throws IOException {
        Path parent = dir.getParent();
        if (parent != null && !Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(parent);
        }
        try {
            Files.createDirectory(dir, PosixFilePermissions.asFileAttribute(DIR_PERMS));
        } catch (FileAlreadyExistsException raced) {
            if (Files.isSymbolicLink(dir) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                throw raced;
            }
        } catch (UnsupportedOperationException nonPosix) {
            try {
                Files.createDirectory(dir);
            } catch (FileAlreadyExistsException raced) {
                if (Files.isSymbolicLink(dir) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                    throw raced;
                }
            }
        }
        restrictDirectory(dir);
    }

    /** Create {@code path} with owner-only file permissions ({@code 0600} or ACL fallback). */
    public static void createOwnerOnlyFile(Path path) throws IOException {
        try {
            Files.createFile(path, PosixFilePermissions.asFileAttribute(FILE_PERMS));
        } catch (UnsupportedOperationException nonPosix) {
            Files.createFile(path);
            restrictFile(path);
        }
    }

    /** Apply {@code 0700} (or owner-only ACL fallback on non-POSIX filesystems) to {@code path}. */
    public static void restrictDirectory(Path path) throws IOException {
        try {
            Files.setPosixFilePermissions(path, DIR_PERMS);
            return;
        } catch (UnsupportedOperationException nonPosix) {
            // Fall through to ACL enforcement on non-POSIX filesystems (e.g. Windows).
        }
        applyOwnerOnlyAcl(path);
    }

    /** Apply {@code 0600} (or owner-only ACL fallback on non-POSIX filesystems) to {@code path}. */
    public static void restrictFile(Path path) throws IOException {
        try {
            Files.setPosixFilePermissions(path, FILE_PERMS);
            return;
        } catch (UnsupportedOperationException nonPosix) {
            // Fall through to ACL enforcement on non-POSIX filesystems (e.g. Windows).
        }
        applyOwnerOnlyAcl(path);
    }

    /**
     * Replace the ACL on {@code path} with a single owner-only {@code ALLOW} entry when an
     * {@link AclFileAttributeView} is supported.
     *
     * @return {@code true} if an ACL was written, {@code false} if the filesystem has no ACL view.
     */
    public static boolean applyOwnerOnlyAcl(Path path) throws IOException {
        AclFileAttributeView view = Files.getFileAttributeView(
                path, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (view == null) {
            return false;
        }
        UserPrincipal owner = Files.getOwner(path, LinkOption.NOFOLLOW_LINKS);
        AclEntry entry = AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                .build();
        view.setAcl(List.of(entry));
        return true;
    }
}
