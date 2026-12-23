package io.github.hakjuoh.protege_mcp.core.io;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.Set;

/**
 * Size-bounded, regular-file read primitives shared across core, plugin, and CLI surfaces.
 *
 * <p>Every read checks file type and byte length before opening the file and continues enforcing the
 * cap while streaming so concurrent file growth after the attribute check cannot exhaust the heap.
 */
public final class BoundedFiles {

    private static final int COPY_BUFFER_BYTES = 16_384;

    private BoundedFiles() {
    }

    /** Typed {@link IOException} thrown when a file exceeds its configured byte bound. */
    public static final class FileTooLargeException extends IOException {
        private final long maxBytes;

        public FileTooLargeException(String message, long maxBytes) {
            super(message);
            this.maxBytes = maxBytes;
        }

        public long maxBytes() {
            return maxBytes;
        }
    }

    /**
     * Reads at most {@code maxBytes} bytes from a regular file.
     *
     * @param path file to read
     * @param maxBytes inclusive maximum byte length (must be {@code >= 0} and {@code < Integer.MAX_VALUE})
     * @param followLinks whether symbolic links may be followed
     * @param label human-readable description used in error messages
     * @return the file contents
     * @throws FileTooLargeException if the file size or read stream exceeds {@code maxBytes}
     * @throws IOException if the path is not a regular file or cannot be read
     */
    public static byte[] readBounded(Path path, long maxBytes, boolean followLinks, String label)
            throws IOException {
        Objects.requireNonNull(path, "path");
        requireMaxBytes(maxBytes);
        String name = label == null || label.isBlank() ? "File" : label;
        BasicFileAttributes attrs = checkRegularAndSize(path, maxBytes, followLinks, name);
        int initialCapacity = (int) Math.min(Math.max(attrs.size(), 0L), 65_536L);
        try (InputStream in = openChannelStream(path, followLinks)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(initialCapacity);
            byte[] buf = new byte[COPY_BUFFER_BYTES];
            long total = 0L;
            while (true) {
                int remaining = (int) Math.min(buf.length, (maxBytes - total) + 1L);
                int read = in.read(buf, 0, remaining);
                if (read < 0) {
                    break;
                }
                total += read;
                if (total > maxBytes) {
                    throw tooLarge(name, path, maxBytes);
                }
                out.write(buf, 0, read);
            }
            return out.toByteArray();
        }
    }

    /**
     * Opens a streaming {@link InputStream} that enforces both a pre-open size check and a running
     * byte cap while reading.
     */
    public static InputStream openBoundedStream(Path path, long maxBytes, boolean followLinks,
            String label) throws IOException {
        Objects.requireNonNull(path, "path");
        requireMaxBytes(maxBytes);
        String name = label == null || label.isBlank() ? "File" : label;
        checkRegularAndSize(path, maxBytes, followLinks, name);
        InputStream raw = openChannelStream(path, followLinks);
        return new BoundedInputStream(raw, path, maxBytes, name);
    }

    private static void requireMaxBytes(long maxBytes) {
        if (maxBytes < 0 || maxBytes >= Integer.MAX_VALUE) {
            throw new IllegalArgumentException("maxBytes out of range: " + maxBytes);
        }
    }

    private static BasicFileAttributes checkRegularAndSize(Path path, long maxBytes,
            boolean followLinks, String label) throws IOException {
        LinkOption[] linkOptions = followLinks
                ? new LinkOption[0]
                : new LinkOption[] { LinkOption.NOFOLLOW_LINKS };
        BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, linkOptions);
        if (!attrs.isRegularFile()) {
            throw new IOException(label + " is not a regular file: " + path);
        }
        if (attrs.size() > maxBytes) {
            throw tooLarge(label, path, maxBytes);
        }
        return attrs;
    }

    private static InputStream openChannelStream(Path path, boolean followLinks) throws IOException {
        if (followLinks) {
            return Files.newInputStream(path, StandardOpenOption.READ);
        }
        try {
            SeekableByteChannel channel = Files.newByteChannel(
                    path, Set.<OpenOption>of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
            return Channels.newInputStream(channel);
        } catch (UnsupportedOperationException fallback) {
            // Some filesystems (e.g. Windows without O_NOFOLLOW support) reject NOFOLLOW_LINKS on open.
            if (Files.isSymbolicLink(path)) {
                throw new IOException("Symbolic links are not allowed: " + path);
            }
            return Files.newInputStream(path, StandardOpenOption.READ);
        }
    }

    private static FileTooLargeException tooLarge(String label, Path path, long maxBytes) {
        return new FileTooLargeException(
                label + " exceeds the maximum allowed size of " + maxBytes + " bytes: " + path,
                maxBytes);
    }

    private static final class BoundedInputStream extends FilterInputStream {
        private final Path path;
        private final long maxBytes;
        private final String label;
        private long readCount;

        BoundedInputStream(InputStream in, Path path, long maxBytes, String label) {
            super(in);
            this.path = path;
            this.maxBytes = maxBytes;
            this.label = label;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                advance(1);
            }
            return value;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            long remaining = maxBytes - readCount;
            int allowed = (int) Math.min(len, remaining + 1L);
            int n = super.read(b, off, allowed);
            if (n > 0) {
                advance(n);
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            if (n <= 0) {
                return 0;
            }
            long remaining = maxBytes - readCount;
            long allowed = Math.min(n, remaining + 1L);
            long skipped = super.skip(allowed);
            if (skipped > 0) {
                advance(skipped);
            }
            return skipped;
        }

        private void advance(long delta) throws IOException {
            readCount += delta;
            if (readCount > maxBytes) {
                throw tooLarge(label, path, maxBytes);
            }
        }
    }
}
