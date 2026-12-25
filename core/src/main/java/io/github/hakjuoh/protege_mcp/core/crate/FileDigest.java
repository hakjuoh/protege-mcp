package io.github.hakjuoh.protege_mcp.core.crate;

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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.Set;

/**
 * Lightweight streaming SHA-256 and byte-length digest for a regular file.
 *
 * <p>Opens one file descriptor at a time with {@link LinkOption#NOFOLLOW_LINKS}, streams through
 * a fixed 16 KB buffer, and closes immediately so multi-ontology projects scale to OS file-access
 * limits without retaining raw file byte arrays or multiple open descriptors in memory.
 */
public record FileDigest(long bytes, String sha256) {

    private static final int BUFFER_BYTES = 16_384;

    public FileDigest {
        if (bytes < 0) {
            throw new IllegalArgumentException("bytes must not be negative");
        }
        if (sha256 == null || sha256.isBlank()) {
            throw new IllegalArgumentException("sha256 must not be blank");
        }
        sha256 = sha256.startsWith("sha256:") ? sha256.substring(7) : sha256;
    }

    /** Compute the streaming SHA-256 and byte length of a regular file without following symlinks. */
    public static FileDigest compute(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile()) {
            throw new IOException("not a regular file: " + file);
        }
        MessageDigest digest = sha256Digest();
        long total = 0L;
        Set<OpenOption> options = Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try (SeekableByteChannel channel = Files.newByteChannel(file, options);
                InputStream in = Channels.newInputStream(channel)) {
            byte[] buf = new byte[BUFFER_BYTES];
            int read;
            while ((read = in.read(buf)) >= 0) {
                if (read > 0) {
                    digest.update(buf, 0, read);
                    total += read;
                }
            }
        }
        return new FileDigest(total, toHex(digest.digest()));
    }

    /** Compute the digest from an in-memory byte array. */
    public static FileDigest ofBytes(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        return new FileDigest(bytes.length, toHex(sha256Digest().digest(bytes)));
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String toHex(byte[] digest) {
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            hex.append(Character.forDigit((b >> 4) & 0xF, 16));
            hex.append(Character.forDigit(b & 0xF, 16));
        }
        return hex.toString();
    }
}
