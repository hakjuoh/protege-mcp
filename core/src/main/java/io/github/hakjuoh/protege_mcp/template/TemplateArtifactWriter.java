package io.github.hakjuoh.protege_mcp.template;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.UUID;
import java.nio.file.attribute.BasicFileAttributes;

/** Symlink-resistant atomic publication for compiled template artifacts. */
public final class TemplateArtifactWriter {

    private TemplateArtifactWriter() {
    }

    public static void write(Path destination, byte[] bytes) throws IOException {
        Path parent = destination.toAbsolutePath().normalize().getParent();
        if (parent == null || Files.isSymbolicLink(parent)
                || !Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("artifact parent is not a real directory");
        }
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("artifact destination already exists");
        }

        // Keep the directory open across the temporary-file creation and rename. Resolving parent
        // and then moving through a pathname leaves a TOCTOU window in which a replaced parent can
        // redirect the artifact elsewhere, so providers without secure directory handles fail closed.
        try (DirectoryStream<Path> opened = Files.newDirectoryStream(parent)) {
            if (opened instanceof SecureDirectoryStream<Path> secure) {
                writeSecure(secure, destination.getFileName(), bytes);
                return;
            }
        }

        // macOS's default provider does not expose SecureDirectoryStream. Keep the fallback bounded
        // and no-clobber: pin the directory identity before and after creating the temporary file,
        // then use a non-replacing atomic rename. Providers that expose file keys get a useful
        // identity check; providers that do not are rejected rather than silently weakening it.
        BasicFileAttributes before = Files.readAttributes(parent, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!before.isDirectory() || before.fileKey() == null) {
            throw new IOException("artifact parent identity cannot be pinned safely");
        }
        Path temporary = Files.createTempFile(parent, ".template-artifact-", ".tmp");
        try {
            Files.write(temporary, bytes);
            BasicFileAttributes after = Files.readAttributes(parent, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!after.isDirectory() || !before.fileKey().equals(after.fileKey())) {
                throw new IOException("artifact parent changed while publishing");
            }
            Files.move(temporary, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void writeSecure(SecureDirectoryStream<Path> directory, Path destination,
            byte[] bytes) throws IOException {
        Path temporary = Path.of(".template-artifact-" + UUID.randomUUID() + ".tmp");
        try {
            try (SeekableByteChannel channel = directory.newByteChannel(temporary,
                    Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE))) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
            }
            directory.move(temporary, directory, destination);
        } finally {
            try {
                directory.deleteFile(temporary);
            } catch (java.nio.file.NoSuchFileException ignored) {
                // The rename succeeded; the temporary name no longer exists.
            }
        }
    }
}
