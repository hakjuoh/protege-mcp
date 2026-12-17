package io.github.hakjuoh.protege_mcp.core.workspace;

import java.io.IOException;

/**
 * A workspace capture failed because of the import lock itself (unreadable or invalid lock file, a
 * locked import whose checksum or location no longer matches, or a loaded closure that differs from the
 * lock). Parse and I/O failures of the root ontology or other project files are plain
 * {@link IOException}s, so reports can tell a stale lock from an unrelated capture failure.
 */
public final class ImportLockException extends IOException {

    private static final long serialVersionUID = 1L;

    public ImportLockException(String message) {
        super(message);
    }

    public ImportLockException(String message, Throwable cause) {
        super(message, cause);
    }

    /** True when {@code failure} or any of its causes is an {@link ImportLockException}. */
    public static boolean isCausedByLock(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof ImportLockException) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
