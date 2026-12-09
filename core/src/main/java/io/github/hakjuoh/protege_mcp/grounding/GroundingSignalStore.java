package io.github.hakjuoh.protege_mcp.grounding;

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
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;
import io.github.hakjuoh.protege_mcp.core.workspace.ProjectFileLock;
import io.github.hakjuoh.protege_mcp.external.ExternalReuseLedger;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Project-confined durable store and deterministic JSONL exporter for grounding and minting
 * training signals.
 */
public final class GroundingSignalStore {

    public static final String DEFAULT_RELATIVE_PATH = ".protege-mcp/grounding-signals.jsonl";
    public static final long MAX_BYTES = 16L * 1024L * 1024L;
    public static final int MAX_RECORDS = 50_000;

    private static final ObjectMapper COMPACT_JSON = ContractJson.mapper().copy()
            .disable(SerializationFeature.INDENT_OUTPUT);

    private GroundingSignalStore() {
    }

    public record ExportResult(
            boolean dryRun,
            boolean written,
            Path sourcePath,
            Path outputPath,
            int recordCount,
            long bytes,
            String exportDigest,
            String jsonl,
            Map<String, Integer> countsByType) {
    }

    public static Path resolveStorePath(ProjectPolicy policy, Path projectRoot) {
        Path root = projectRoot.toAbsolutePath().normalize();
        String rel = DEFAULT_RELATIVE_PATH;
        if (policy != null && policy.loaded() && policy.valid()) {
            Object raw = policy.effective().get("grounding_signals");
            if (raw instanceof Map<?, ?> m && m.get("path") instanceof String s && !s.isBlank()) {
                rel = s.trim();
            }
        }
        Path resolved = root.resolve(rel).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("grounding_signals.path escapes project root");
        }
        return resolved;
    }

    public static String computeChangeSetDigest(Collection<String> descriptions) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<String> sorted = descriptions == null ? List.of() : descriptions.stream().sorted().toList();
            for (String item : sorted) {
                byte[] b = (item == null ? "" : item).getBytes(StandardCharsets.UTF_8);
                md.update(ByteBuffer.allocate(4).putInt(b.length).array());
                md.update(b);
            }
            return "sha256:" + HexFormat.of().formatHex(md.digest());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static void append(Path projectRoot, Path storePath,
            List<GroundingSignalRecord> records) throws IOException {
        if (projectRoot == null || storePath == null || records == null || records.isEmpty()) {
            return;
        }
        Path realRoot = projectRoot.toRealPath();
        Path target = confinePath(realRoot, storePath);
        ProjectFileLock.withLock(realRoot, realRoot, () -> {
            TreeSet<String> lines = new TreeSet<>(readLines(target));
            for (GroundingSignalRecord record : records) {
                GroundingSignalRecord redacted = GroundingSignalRedactor.redact(record);
                if (redacted != null) {
                    lines.add(COMPACT_JSON.writeValueAsString(redacted.toMap()));
                }
                if (lines.size() > MAX_RECORDS) {
                    throw new IOException("Grounding signals store exceeds " + MAX_RECORDS + " records");
                }
            }
            byte[] bytes = renderLines(lines);
            atomicWrite(target, bytes);
            return null;
        });
    }

    public static ExportResult export(Path projectRoot, Path sourcePath, Path destination,
            boolean dryRun, boolean overwrite, String expectedTargetDigest,
            List<ExternalReuseLedger.Entry> reuseEntries) throws IOException {
        if (projectRoot == null || sourcePath == null) {
            throw new IllegalArgumentException("projectRoot and sourcePath are required");
        }
        Path realRoot = projectRoot.toRealPath();
        Path confinedSource = confinePath(realRoot, sourcePath);
        Path confinedOut = destination == null ? confinedSource : confinePath(realRoot, destination);

        TreeSet<String> lines = new TreeSet<>(readLines(confinedSource));
        if (reuseEntries != null) {
            for (ExternalReuseLedger.Entry entry : reuseEntries) {
                GroundingSignalRecord r = GroundingSignalRedactor.redact(new GroundingSignalRecord(
                        1, "reuse_proposal_accepted", "reuse",
                        entry.entityIri(), null, null, null, null, List.of(),
                        null, null, null, null,
                        entry.termFingerprint(), entry.providerId(), entry.sourceOntology(),
                        null, Map.of("action", "reuse_iri")));
                lines.add(COMPACT_JSON.writeValueAsString(r.toMap()));
            }
        }

        Map<String, Integer> counts = new TreeMap<>();
        for (String line : lines) {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = COMPACT_JSON.readValue(line, Map.class);
            String type = String.valueOf(parsed.getOrDefault("signal_type", "unknown"));
            counts.merge(type, 1, Integer::sum);
        }

        byte[] bytes = renderLines(lines);
        String digest = ArtifactStore.sha256(bytes);
        String jsonl = new String(bytes, StandardCharsets.UTF_8);

        boolean written = false;
        if (!dryRun) {
            ProjectFileLock.withLock(realRoot, realRoot, () -> {
                if (Files.exists(confinedOut, LinkOption.NOFOLLOW_LINKS)) {
                    if (Files.isSymbolicLink(confinedOut)) {
                        throw new IOException("Output path must not be a symbolic link: " + confinedOut);
                    }
                    if (!overwrite) {
                        throw new IOException("Destination already exists (pass overwrite=true): "
                                + confinedOut);
                    }
                    if (expectedTargetDigest != null && !expectedTargetDigest.isBlank()) {
                        String actual = ArtifactStore.sha256(confinedOut);
                        if (!expectedTargetDigest.equals(actual)) {
                            throw new IOException("expected_target_digest mismatch for " + confinedOut);
                        }
                    }
                }
                atomicWrite(confinedOut, bytes);
                return null;
            });
            written = true;
        }
        return new ExportResult(dryRun, written, confinedSource, confinedOut,
                lines.size(), bytes.length, digest, jsonl, Map.copyOf(counts));
    }

    private static List<String> readLines(Path path) throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Grounding signals path must be a regular non-symlink file: " + path);
        }
        long size = Files.size(path);
        if (size > MAX_BYTES) {
            throw new IOException("Grounding signals file exceeds " + MAX_BYTES + " bytes");
        }
        List<String> raw = Files.readAllLines(path, StandardCharsets.UTF_8);
        List<String> out = new ArrayList<>();
        for (String line : raw) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out;
    }

    private static byte[] renderLines(Collection<String> lines) throws IOException {
        if (lines.isEmpty()) {
            return new byte[0];
        }
        String joined = String.join("\n", lines) + "\n";
        byte[] bytes = joined.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) {
            throw new IOException("Grounding signals export exceeds " + MAX_BYTES + " bytes");
        }
        return bytes;
    }

    private static Path confinePath(Path realRoot, Path candidate) throws IOException {
        Path norm = candidate.toAbsolutePath().normalize();
        if (!norm.startsWith(realRoot)) {
            throw new IOException("Path escapes project root: " + candidate);
        }
        Path parent = norm.getParent();
        if (parent != null && Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(parent) || !parent.toRealPath().startsWith(realRoot)) {
                throw new IOException("Parent directory resolves outside project root: " + parent);
            }
        }
        if (Files.exists(norm, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(norm)) {
            throw new IOException("Target must not be a symbolic link: " + norm);
        }
        return norm;
    }

    private static void atomicWrite(Path target, byte[] bytes) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = Files.createTempFile(parent, "." + target.getFileName() + ".", ".tmp");
        try {
            try (FileChannel ch = FileChannel.open(tmp,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buf = ByteBuffer.wrap(bytes);
                while (buf.hasRemaining()) {
                    ch.write(buf);
                }
                ch.force(true);
            }
            try {
                Files.move(tmp, target,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException fallback) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
