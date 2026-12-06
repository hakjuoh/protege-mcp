package io.github.hakjuoh.protege_mcp.core.workspace;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.Objects;

import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;

/**
 * Symlink-resistant, no-clobber atomic writer for new project-confined files.
 *
 * <p>Writes bytes to an owner-only ({@code 0600}) sibling temporary file under a
 * {@link SecureTargetAnchor}, flushes file contents, and publishes via hard-link
 * {@code CREATE_NEW} semantics so an existing destination is never overwritten.
 */
public final class SecureProjectFileWriter {

    private SecureProjectFileWriter() {
    }

    public static void writeNewFile(Path projectRoot, Path destination, byte[] bytes)
            throws IOException {
        Objects.requireNonNull(projectRoot, "projectRoot must not be null");
        Objects.requireNonNull(destination, "destination must not be null");
        Objects.requireNonNull(bytes, "bytes must not be null");

        try (SecureTargetAnchor anchor = SecureTargetAnchor.open(projectRoot, destination)) {
            Path targetName = anchor.targetName();
            if (anchor.exists(targetName)) {
                throw new FileAlreadyExistsException(destination.toString());
            }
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
                anchor.publishOwnedIfAbsent(temp.name(), targetName, expected, bytes.length);
            } finally {
                anchor.deleteIfExists(temp.name());
            }
        }
    }
}
