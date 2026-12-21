package io.github.hakjuoh.protege_mcp.sssom;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Project-confined atomic JSON sidecar store ({@code .protege-mcp/mint-candidates.json}) for
 * staged new-term mint proposals paired with SSSOM triage.
 */
public final class MintCandidateStore {

    public static final String DEFAULT_RELATIVE_PATH = ".protege-mcp/mint-candidates.json";
    private static final ObjectMapper JSON = new ObjectMapper();

    private MintCandidateStore() {
    }

    public static Path resolveStorePath(Path projectRoot) {
        if (projectRoot == null) {
            return null;
        }
        Path p = projectRoot.resolve(DEFAULT_RELATIVE_PATH).normalize();
        if (!p.startsWith(projectRoot.normalize())) {
            throw new IllegalArgumentException("Mint candidate path escapes project_root");
        }
        return p;
    }

    public static List<MintCandidateRecord> read(Path projectRoot) throws IOException {
        Path path = resolveStorePath(projectRoot);
        if (path == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        Object parsed = JSON.readValue(path.toFile(), Object.class);
        if (!(parsed instanceof Map<?, ?> m)) {
            return List.of();
        }
        return MintCandidateRecord.fromRawList(m.get("mint_candidates"));
    }

    /**
     * SHA-256 hex digest of the mint-candidates sidecar file when present, or {@code null} when no
     * mint-candidates file exists. Included in candidate_revision so mint-only staging and commits
     * participate in optimistic concurrency checks.
     */
    public static String fileDigest(Path projectRoot) throws IOException {
        Path path = resolveStorePath(projectRoot);
        if (path == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        byte[] bytes = Files.readAllBytes(path);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static List<MintCandidateRecord> stage(Path projectRoot,
            List<MintCandidateRecord> incoming, boolean replace) throws IOException {
        Path path = resolveStorePath(projectRoot);
        if (path == null) {
            throw new IllegalArgumentException("projectRoot is required to stage mint candidates");
        }
        Map<String, MintCandidateRecord> byId = new LinkedHashMap<>();
        if (!replace) {
            for (MintCandidateRecord existing : read(projectRoot)) {
                byId.put(existing.mintId(), existing);
            }
        }
        if (incoming != null) {
            for (MintCandidateRecord rec : incoming) {
                byId.put(rec.mintId(), rec);
            }
        }
        List<MintCandidateRecord> result = List.copyOf(byId.values());
        write(path, result);
        return result;
    }

    public static DecidedMints decide(Path projectRoot, Set<String> acceptMintIds,
            Set<String> rejectMintIds) throws IOException {
        List<MintCandidateRecord> existing = read(projectRoot);
        if (existing.isEmpty()) {
            return new DecidedMints(List.of(), List.of(), List.of());
        }
        List<MintCandidateRecord> accepted = new ArrayList<>();
        List<MintCandidateRecord> rejected = new ArrayList<>();
        List<MintCandidateRecord> remaining = new ArrayList<>();
        for (MintCandidateRecord rec : existing) {
            if (acceptMintIds.contains(rec.mintId())) {
                accepted.add(rec);
            } else if (rejectMintIds.contains(rec.mintId())) {
                rejected.add(rec);
            } else {
                remaining.add(rec);
            }
        }
        if (!accepted.isEmpty() || !rejected.isEmpty()) {
            Path path = resolveStorePath(projectRoot);
            if (path != null) {
                write(path, remaining);
            }
        }
        return new DecidedMints(List.copyOf(accepted), List.copyOf(rejected), List.copyOf(remaining));
    }

    public record DecidedMints(
            List<MintCandidateRecord> accepted,
            List<MintCandidateRecord> rejected,
            List<MintCandidateRecord> remaining) {
    }

    private static void write(Path target, List<MintCandidateRecord> records) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("version", 1);
        payload.put("mint_candidates", records.stream().map(MintCandidateRecord::toJson).toList());
        String serialized = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(payload) + "\n";
        Path tmp = Files.createTempFile(parent != null ? parent : Path.of("."), ".mint-tmp-", ".tmp");
        try {
            Files.writeString(tmp, serialized, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
