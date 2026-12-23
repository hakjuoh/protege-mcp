package io.github.hakjuoh.protege_mcp.core.qc;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import io.github.hakjuoh.protege_mcp.core.workspace.ProjectFileLock;

/**
 * Project-confined, AES-256-GCM authenticated entailment cache keyed by canonical ontology closure,
 * fixture, and reasoner configuration digests.
 */
public final class EncryptedEntailmentCache {

    private static final byte[] MAGIC = "PMCPENC1".getBytes(StandardCharsets.US_ASCII);
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String ENTRY_SUFFIX = ".enc";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path projectRoot;
    private final EntailmentCacheConfig config;
    private final EntailmentCacheKeyProvider keyProvider;

    public EncryptedEntailmentCache(Path projectRoot, EntailmentCacheConfig config,
            EntailmentCacheKeyProvider keyProvider) {
        this.projectRoot = projectRoot == null ? null : projectRoot.toAbsolutePath().normalize();
        this.config = config == null ? EntailmentCacheConfig.disabled() : config;
        this.keyProvider = keyProvider == null
                ? EntailmentCacheKeyProvider.fromEnvironment() : keyProvider;
    }

    /** Compute deterministic cache key digest from closure, fixture, and reasoner config digests. */
    public static String computeCacheKey(String closureFingerprint, String fixtureDigest,
            String reasonerConfigFingerprint) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            updateLengthPrefixed(md, "pmcp-entailment-cache-v1");
            updateLengthPrefixed(md, closureFingerprint == null ? "" : closureFingerprint);
            updateLengthPrefixed(md, fixtureDigest == null ? "" : fixtureDigest);
            updateLengthPrefixed(md, reasonerConfigFingerprint == null ? "" : reasonerConfigFingerprint);
            return HexFormat.of().formatHex(md.digest());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public boolean isEnabled() {
        return config.enabled() && projectRoot != null && config.cacheDir() != null;
    }

    public Optional<byte[]> get(String cacheKey) throws IOException {
        if (!isEnabled()) {
            return Optional.empty();
        }
        requireValidKeyHex(cacheKey);
        Path dir = resolveConfinedCacheDir(false);
        if (dir == null || !Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        Path entry = dir.resolve(cacheKey + ENTRY_SUFFIX).normalize();
        if (!entry.startsWith(dir) || !Files.exists(entry, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        if (Files.isSymbolicLink(entry) || !Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
            throw new EntailmentCacheException("cache_symlink_rejected",
                    "Entailment cache entry must be a regular non-symlink file.");
        }
        byte[] keyBytes = keyProvider.resolveKey(config);
        try {
            byte[] fileBytes;
            try {
                fileBytes = io.github.hakjuoh.protege_mcp.core.io.BoundedFiles.readBounded(
                        entry, config.maxTotalBytes(), false, "Entailment cache entry");
            } catch (io.github.hakjuoh.protege_mcp.core.io.BoundedFiles.FileTooLargeException tooLarge) {
                throw new EntailmentCacheException("cache_entry_too_large",
                        "Entailment cache entry exceeds max_total_bytes ("
                                + config.maxTotalBytes() + " bytes).");
            }
            return Optional.of(decrypt(fileBytes, keyBytes, cacheKey));
        } finally {
            Arrays.fill(keyBytes, (byte) 0);
        }
    }

    public void put(String cacheKey, byte[] plaintextTurtle) throws IOException {
        if (!isEnabled() || plaintextTurtle == null) {
            return;
        }
        requireValidKeyHex(cacheKey);
        byte[] keyBytes = keyProvider.resolveKey(config);
        try {
            byte[] encrypted = encrypt(plaintextTurtle, keyBytes, cacheKey);
            if (encrypted.length > config.maxTotalBytes()) {
                return;
            }
            ProjectFileLock.withLock(projectRoot, projectRoot, () -> {
                Path dir = resolveConfinedCacheDir(true);
                Path target = dir.resolve(cacheKey + ENTRY_SUFFIX).normalize();
                if (!target.startsWith(dir)) {
                    throw new EntailmentCacheException("cache_path_escape",
                            "Cache entry escapes confined cache directory.");
                }
                if (Files.isSymbolicLink(target)) {
                    throw new EntailmentCacheException("cache_symlink_rejected",
                            "Cache entry cannot overwrite a symbolic link.");
                }
                evictIfNeeded(dir, target, encrypted.length);
                Path tmp = Files.createTempFile(dir, "." + cacheKey + ".", ".tmp");
                try {
                    try (FileChannel ch = FileChannel.open(tmp,
                            StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                        ByteBuffer buf = ByteBuffer.wrap(encrypted);
                        while (buf.hasRemaining()) {
                            ch.write(buf);
                        }
                        ch.force(true);
                    }
                    setOwnerOnlyPermissions(tmp);
                    try {
                        Files.move(tmp, target,
                                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException fallback) {
                        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    setOwnerOnlyPermissions(target);
                } finally {
                    Files.deleteIfExists(tmp);
                }
                return null;
            });
        } finally {
            Arrays.fill(keyBytes, (byte) 0);
        }
    }

    private Path resolveConfinedCacheDir(boolean create) throws IOException {
        Path realRoot = projectRoot.toRealPath();
        Path configured = config.cacheDir().toAbsolutePath().normalize();
        if (!configured.startsWith(projectRoot) && !configured.startsWith(realRoot)) {
            throw new EntailmentCacheException("cache_path_escape",
                    "Entailment cache directory must remain inside project root.");
        }
        if (Files.exists(configured, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(configured) || !Files.isDirectory(configured, LinkOption.NOFOLLOW_LINKS)) {
                throw new EntailmentCacheException("cache_symlink_rejected",
                        "Entailment cache directory must be a real non-symlink directory.");
            }
            Path realDir = configured.toRealPath();
            if (!realDir.startsWith(realRoot)) {
                throw new EntailmentCacheException("cache_path_escape",
                        "Entailment cache directory resolves outside project root.");
            }
            return realDir;
        }
        if (!create) {
            return null;
        }
        Files.createDirectories(configured);
        setOwnerOnlyDirPermissions(configured);
        Path realDir = configured.toRealPath();
        if (!realDir.startsWith(realRoot)) {
            throw new EntailmentCacheException("cache_path_escape",
                    "Entailment cache directory resolves outside project root.");
        }
        return realDir;
    }

    private void evictIfNeeded(Path dir, Path incomingTarget, long incomingBytes) throws IOException {
        List<Path> existing = new ArrayList<>();
        long totalBytes = 0L;
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path p : stream.toList()) {
                if (p.equals(incomingTarget)) {
                    continue;
                }
                if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
                        && p.getFileName().toString().endsWith(ENTRY_SUFFIX)) {
                    existing.add(p);
                    totalBytes += Files.size(p);
                }
            }
        }
        existing.sort(Comparator.comparingLong(p -> {
            try {
                return Files.getLastModifiedTime(p, LinkOption.NOFOLLOW_LINKS).toMillis();
            } catch (IOException e) {
                return 0L;
            }
        }));
        int idx = 0;
        while (idx < existing.size()
                && (existing.size() - idx >= config.maxEntries()
                        || totalBytes + incomingBytes > config.maxTotalBytes())) {
            Path victim = existing.get(idx++);
            long sz = Files.size(victim);
            Files.deleteIfExists(victim);
            totalBytes -= sz;
        }
    }

    private static byte[] encrypt(byte[] plaintext, byte[] keyBytes, String cacheKey)
            throws EntailmentCacheException {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aadBytes(cacheKey));
            byte[] ciphertext = cipher.doFinal(plaintext);
            byte[] out = new byte[MAGIC.length + IV_BYTES + ciphertext.length];
            System.arraycopy(MAGIC, 0, out, 0, MAGIC.length);
            System.arraycopy(iv, 0, out, MAGIC.length, IV_BYTES);
            System.arraycopy(ciphertext, 0, out, MAGIC.length + IV_BYTES, ciphertext.length);
            return out;
        } catch (GeneralSecurityException e) {
            throw new EntailmentCacheException("cache_encryption_failed",
                    "Failed to encrypt entailment cache entry.", e);
        }
    }

    private static byte[] decrypt(byte[] fileBytes, byte[] keyBytes, String cacheKey)
            throws EntailmentCacheException {
        if (fileBytes == null || fileBytes.length <= MAGIC.length + IV_BYTES + 16) {
            throw new EntailmentCacheException("cache_integrity_error",
                    "Entailment cache entry is truncated or malformed.");
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (fileBytes[i] != MAGIC[i]) {
                throw new EntailmentCacheException("cache_integrity_error",
                        "Entailment cache entry has invalid magic header.");
            }
        }
        byte[] iv = Arrays.copyOfRange(fileBytes, MAGIC.length, MAGIC.length + IV_BYTES);
        byte[] ciphertext = Arrays.copyOfRange(fileBytes, MAGIC.length + IV_BYTES, fileBytes.length);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aadBytes(cacheKey));
            return cipher.doFinal(ciphertext);
        } catch (AEADBadTagException badTag) {
            throw new EntailmentCacheException("cache_integrity_error",
                    "Entailment cache GCM authentication tag mismatch.", badTag);
        } catch (GeneralSecurityException e) {
            throw new EntailmentCacheException("cache_integrity_error",
                    "Failed to decrypt entailment cache entry.", e);
        }
    }

    private static byte[] aadBytes(String cacheKey) {
        return ("PMCP-ENTAIL-V1|" + cacheKey).getBytes(StandardCharsets.UTF_8);
    }

    private static void requireValidKeyHex(String cacheKey) throws EntailmentCacheException {
        if (cacheKey == null || cacheKey.length() != 64) {
            throw new EntailmentCacheException("cache_key_invalid", "Invalid cache key digest.");
        }
        for (int i = 0; i < cacheKey.length(); i++) {
            char c = cacheKey.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                throw new EntailmentCacheException("cache_key_invalid", "Invalid cache key digest.");
            }
        }
    }

    private static void updateLengthPrefixed(MessageDigest md, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        md.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        md.update(bytes);
    }

    private static void setOwnerOnlyPermissions(Path path) {
        try {
            Set<PosixFilePermission> perms = EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
            Files.setPosixFilePermissions(path, perms);
        } catch (UnsupportedOperationException | IOException ignored) {
            // non-POSIX filesystem
        }
    }

    private static void setOwnerOnlyDirPermissions(Path path) {
        try {
            Set<PosixFilePermission> perms = EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE);
            Files.setPosixFilePermissions(path, perms);
        } catch (UnsupportedOperationException | IOException ignored) {
            // non-POSIX filesystem
        }
    }
}
