package io.github.hakjuoh.protege_mcp.core.workspace;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.Objects;

import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;

/**
 * Symlink-resistant atomic writer for project-confined files.
 *
 * <p>Writes bytes to an owner-only ({@code 0600}) sibling temporary file under a
 * {@link SecureTargetAnchor}, flushes file contents, and publishes either via no-clobber
 * hard-link {@code CREATE_NEW} semantics ({@link #writeNewFile}) or guarded atomic replacement
 * when {@code overwrite} is explicitly enabled ({@link #writeFile}).
 */
public final class SecureProjectFileWriter {

    private static final long MAX_OVERWRITE_BYTES = 64L * 1024 * 1024;

    private SecureProjectFileWriter() {
    }

    public static void writeNewFile(Path projectRoot, Path destination, byte[] bytes)
            throws IOException {
        writeFile(projectRoot, destination, bytes, false);
    }

    public static void writeFile(Path projectRoot, Path destination, byte[] bytes, boolean overwrite)
            throws IOException {
        Objects.requireNonNull(projectRoot, "projectRoot must not be null");
        Objects.requireNonNull(destination, "destination must not be null");
        Objects.requireNonNull(bytes, "bytes must not be null");

        try (SecureTargetAnchor anchor = SecureTargetAnchor.open(projectRoot, destination)) {
            Path targetName = anchor.targetName();
            boolean existed = anchor.exists(targetName);
            if (existed && !overwrite) {
                throw new FileAlreadyExistsException(destination.toString());
            }
            FilesystemProjectWorkspace.FileIdentity existingIdentity = existed
                    ? anchor.identity(targetName, MAX_OVERWRITE_BYTES)
                    : null;
            SecureTargetAnchor.CreatedFile temp =
                    anchor.createSibling("template-artifact", "write");
            try {
                try (temp) {
                    ByteBuffer buffer = ByteBuffer.wrap(bytes);
                    while (buffer.hasRemaining()) {
                        temp.channel().write(buffer);
                    }
                    temp.force();
                }
                FilesystemProjectWorkspace.FileIdentity expected =
                        new FilesystemProjectWorkspace.FileIdentity(
                                ArtifactStore.sha256(bytes), bytes.length);
                if (!existed) {
                    anchor.publishOwnedIfAbsent(temp.name(), targetName, expected, bytes.length);
                } else {
                    long maxBytes = Math.max((long) bytes.length, existingIdentity.bytes());
                    anchor.replaceGuarded(temp.name(), expected, targetName, existingIdentity, maxBytes);
                }
            } finally {
                anchor.deleteIfExists(temp.name());
            }
        }
    }
}
