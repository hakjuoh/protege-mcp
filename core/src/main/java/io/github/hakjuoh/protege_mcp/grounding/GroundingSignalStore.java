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

    public record ReconciliationContext(
            java.util.Set<String> activeEntityIris,
            java.util.Set<String> deprecatedEntityIris,
            java.util.Set<String> activeMappingIds,
            java.util.Set<String> activeMappingPairs) {

        /** Capture declared/signature and owl:deprecated entity IRIs from an ontology closure. */
        public static ReconciliationContext fromOntology(
                org.semanticweb.owlapi.model.OWLOntology activeOntology) {
            if (activeOntology == null) {
                return new ReconciliationContext(null, null, null, null);
            }
            java.util.Set<String> active = new java.util.LinkedHashSet<>();
            java.util.Set<String> deprecated = new java.util.LinkedHashSet<>();
            for (org.semanticweb.owlapi.model.OWLOntology ont : activeOntology.getImportsClosure()) {
                for (org.semanticweb.owlapi.model.OWLEntity entity : ont.getSignature()) {
                    active.add(entity.getIRI().toString());
                }
                for (org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom ax : ont.getAxioms(
                        org.semanticweb.owlapi.model.AxiomType.ANNOTATION_ASSERTION)) {
                    if (ax.getProperty().isDeprecated()
                            && ax.getSubject() instanceof org.semanticweb.owlapi.model.IRI subjIri
                            && ax.getValue() instanceof org.semanticweb.owlapi.model.OWLLiteral lit
                            && "true".equalsIgnoreCase(lit.getLiteral().trim())) {
                        deprecated.add(subjIri.toString());
                    }
                }
            }
            return new ReconciliationContext(
                    java.util.Set.copyOf(active), java.util.Set.copyOf(deprecated), null, null);
        }

        /** Enrich with active canonical SSSOM mappings from the policy's mapping store when present. */
        public ReconciliationContext withSssomStore(ProjectPolicy policy, Path projectRoot) {
            if (policy == null || projectRoot == null) {
                return this;
            }
            String rel = ".protege-mcp/mappings.sssom.tsv";
            if (policy.effective() != null
                    && policy.effective().get("mappings") instanceof Map<?, ?> m
                    && m.get("path") instanceof String p && !p.isBlank()) {
                rel = p.trim();
            }
            Path storePath = projectRoot.resolve(rel).normalize();
            if (!storePath.startsWith(projectRoot.normalize())
                    || !Files.isRegularFile(storePath, LinkOption.NOFOLLOW_LINKS)) {
                return new ReconciliationContext(activeEntityIris, deprecatedEntityIris,
                        java.util.Set.of(), java.util.Set.of());
            }
            try {
                io.github.hakjuoh.protege_mcp.sssom.SssomDocument doc =
                        io.github.hakjuoh.protege_mcp.sssom.SssomParser.readStable(storePath).document();
                Map<String, String> prefixes = doc.prefixMap();
                java.util.Set<String> ids = new java.util.LinkedHashSet<>();
                java.util.Set<String> pairs = new java.util.LinkedHashSet<>();
                for (io.github.hakjuoh.protege_mcp.sssom.MappingRecord rec : doc.records()) {
                    String mid = rec.mappingId();
                    if (mid != null && !mid.isBlank()) {
                        ids.add(mid);
                    }
                    String s = rec.subjectId();
                    String o = rec.objectId();
                    if (s != null && !s.isBlank() && o != null && !o.isBlank()) {
                        pairs.add(s + "|" + o);
                        String expS = expandCurie(s, prefixes);
                        String expO = expandCurie(o, prefixes);
                        pairs.add(expS + "|" + expO);
                    }
                }
                return new ReconciliationContext(activeEntityIris, deprecatedEntityIris,
                        java.util.Set.copyOf(ids), java.util.Set.copyOf(pairs));
            } catch (IOException | RuntimeException unreadable) {
                return this;
            }
        }

        private static String expandCurie(String ref, Map<String, String> prefixes) {
            if (ref == null || prefixes == null || ref.contains("://")) {
                return ref;
            }
            int colon = ref.indexOf(':');
            if (colon <= 0) {
                return ref;
            }
            String ns = prefixes.get(ref.substring(0, colon));
            return ns != null ? ns + ref.substring(colon + 1) : ref;
        }
    }

    public record ExportOptions(
            List<String> signalTypes,
            Long sinceSequence,
            String sinceExportDigest,
            boolean reconcileActive,
            ReconciliationContext reconciliationContext) {

        public ExportOptions(
                List<String> signalTypes,
                Long sinceSequence,
                String sinceExportDigest,
                boolean reconcileActive) {
            this(signalTypes, sinceSequence, sinceExportDigest, reconcileActive, null);
        }

        public static ExportOptions defaults() {
            return new ExportOptions(List.of(), null, null, false, null);
        }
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
            Map<String, Integer> countsByType,
            long latestSequence,
            boolean reconciled) {

        public ExportResult(
                boolean dryRun,
                boolean written,
                Path sourcePath,
                Path outputPath,
                int recordCount,
                long bytes,
                String exportDigest,
                String jsonl,
                Map<String, Integer> countsByType) {
            this(dryRun, written, sourcePath, outputPath, recordCount, bytes,
                    exportDigest, jsonl, countsByType, 0L, false);
        }

        public Map<String, Object> toMap(Path projectRoot) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("dry_run", dryRun);
            result.put("written", written);
            result.put("source_path",
                    io.github.hakjuoh.protege_mcp.core.workspace.PortablePaths.relativize(projectRoot, sourcePath));
            result.put("output_path",
                    io.github.hakjuoh.protege_mcp.core.workspace.PortablePaths.relativize(projectRoot, outputPath));
            result.put("record_count", recordCount);
            result.put("bytes", bytes);
            result.put("export_digest", exportDigest);
            result.put("counts_by_type", countsByType);
            result.put("latest_sequence", latestSequence);
            result.put("reconciled", reconciled);
            if (dryRun || bytes <= MAX_BYTES) {
                result.put("jsonl", jsonl);
            }
            return result;
        }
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
            List<String> existing = readLines(target);
            long maxSeq = 0L;
            java.util.Set<String> seenKeys = new java.util.LinkedHashSet<>();
            List<String> outLines = new ArrayList<>(existing);
            for (String line : existing) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = COMPACT_JSON.readValue(line, Map.class);
                Object seqObj = m.get("sequence");
                if (seqObj instanceof Number n) {
                    maxSeq = Math.max(maxSeq, n.longValue());
                }
                Map<String, Object> keyMap = new LinkedHashMap<>(m);
                keyMap.remove("sequence");
                seenKeys.add(COMPACT_JSON.writeValueAsString(keyMap));
            }
            for (GroundingSignalRecord record : records) {
                GroundingSignalRecord redacted = GroundingSignalRedactor.redact(record);
                if (redacted != null) {
                    Map<String, Object> map = new LinkedHashMap<>(redacted.toMap());
                    String key = COMPACT_JSON.writeValueAsString(map);
                    if (seenKeys.add(key)) {
                        map.put("sequence", ++maxSeq);
                        outLines.add(COMPACT_JSON.writeValueAsString(map));
                    }
                }
                if (outLines.size() > MAX_RECORDS) {
                    throw new IOException("Grounding signals store exceeds " + MAX_RECORDS + " records");
                }
            }
            byte[] bytes = renderLines(outLines);
            atomicWrite(realRoot, target, bytes);
            return null;
        });
    }

    public static ExportResult export(Path projectRoot, Path sourcePath, Path destination,
            boolean dryRun, boolean overwrite, String expectedTargetDigest,
            List<ExternalReuseLedger.Entry> reuseEntries) throws IOException {
        return export(projectRoot, sourcePath, destination, dryRun, overwrite,
                expectedTargetDigest, reuseEntries, ExportOptions.defaults());
    }

    @SuppressWarnings("unchecked")
    public static ExportResult export(Path projectRoot, Path sourcePath, Path destination,
            boolean dryRun, boolean overwrite, String expectedTargetDigest,
            List<ExternalReuseLedger.Entry> reuseEntries, ExportOptions options) throws IOException {
        if (projectRoot == null || sourcePath == null) {
            throw new IllegalArgumentException("projectRoot and sourcePath are required");
        }
        ExportOptions opts = options == null ? ExportOptions.defaults() : options;
        Path realRoot = projectRoot.toRealPath();
        Path confinedSource = confinePath(realRoot, sourcePath);
        Path confinedOut = destination == null ? confinedSource : confinePath(realRoot, destination);
        if (!dryRun && sameFile(confinedOut, confinedSource)) {
            // The export is a FILTERED (type/sequence/reconciled) view; writing it over the durable store
            // would permanently delete every record the filter excluded.
            throw new IOException("Refusing to overwrite the durable grounding-signal store with an export: "
                    + "pass an explicit 'output' path that differs from the store (" + confinedSource + ").");
        }

        TreeSet<String> allLines = new TreeSet<>(readLines(confinedSource));
        if (reuseEntries != null) {
            for (ExternalReuseLedger.Entry entry : reuseEntries) {
                GroundingSignalRecord r = GroundingSignalRedactor.redact(new GroundingSignalRecord(
                        1, "reuse_proposal_accepted", "reuse",
                        entry.entityIri(), null, null, null, null, List.of(),
                        null, null, null, null,
                        entry.termFingerprint(), entry.providerId(), entry.sourceOntology(),
                        null, Map.of("action", "reuse_iri")));
                allLines.add(COMPACT_JSON.writeValueAsString(r.toMap()));
            }
        }

        byte[] fullBytes = renderLines(allLines);
        String fullDigest = ArtifactStore.sha256(fullBytes);
        long latestSequence = 0L;
        List<Map<String, Object>> parsedRecords = new ArrayList<>(allLines.size());
        for (String line : allLines) {
            Map<String, Object> parsed = COMPACT_JSON.readValue(line, Map.class);
            if (parsed.get("sequence") instanceof Number n) {
                latestSequence = Math.max(latestSequence, n.longValue());
            }
            parsedRecords.add(parsed);
        }

        if (opts.sinceExportDigest() != null && !opts.sinceExportDigest().isBlank()
                && opts.sinceExportDigest().trim().equals(fullDigest)) {
            byte[] emptyBytes = new byte[0];
            return new ExportResult(dryRun, false, confinedSource, confinedOut,
                    0, 0L, fullDigest, "", Map.of(), latestSequence, opts.reconcileActive());
        }

        Map<String, String> supersededIriReason = new LinkedHashMap<>();
        Map<String, String> supersededMappingReason = new LinkedHashMap<>();
        if (opts.reconcileActive()) {
            for (Map<String, Object> rec : parsedRecords) {
                String type = String.valueOf(rec.getOrDefault("signal_type", ""));
                if (java.util.Set.of("term_deprecated", "term_renamed", "term_deleted").contains(type)) {
                    String reason = "superseded_by_" + type;
                    if (rec.get("subject_id") instanceof String s && !s.isBlank()) {
                        supersededIriReason.put(s, reason);
                    }
                    if (rec.get("minted_entity_iri") instanceof String m && !m.isBlank()) {
                        supersededIriReason.put(m, reason);
                    }
                } else if ("mapping_removed".equals(type)) {
                    String reason = "superseded_by_mapping_removed";
                    if (rec.get("metadata") instanceof Map<?, ?> meta
                            && meta.get("mapping_id") instanceof String mid && !mid.isBlank()) {
                        supersededMappingReason.put(mid, reason);
                    }
                    if (rec.get("subject_id") instanceof String s && !s.isBlank()
                            && rec.get("object_id") instanceof String o && !o.isBlank()) {
                        supersededMappingReason.put(s + "|" + o, reason);
                    }
                }
            }
        }

        ReconciliationContext liveCtx = opts.reconciliationContext();
        java.util.Set<String> typeFilter = opts.signalTypes() == null || opts.signalTypes().isEmpty()
                ? java.util.Set.of()
                : new java.util.LinkedHashSet<>(opts.signalTypes());
        List<String> filteredLines = new ArrayList<>();
        Map<String, Integer> counts = new TreeMap<>();
        for (Map<String, Object> rec : parsedRecords) {
            String type = String.valueOf(rec.getOrDefault("signal_type", "unknown"));
            if (!typeFilter.isEmpty() && !typeFilter.contains(type)) {
                continue;
            }
            if (opts.sinceSequence() != null) {
                long seq = rec.get("sequence") instanceof Number n ? n.longValue() : 0L;
                if (seq <= opts.sinceSequence()) {
                    continue;
                }
            }
            if (opts.reconcileActive()) {
                String inactiveReason = evaluateInactiveReason(
                        type, rec, liveCtx, supersededIriReason, supersededMappingReason);
                rec = new LinkedHashMap<>(rec);
                rec.put("still_active", inactiveReason == null);
                if (inactiveReason != null) {
                    rec.put("inactive_reason", inactiveReason);
                }
            }
            filteredLines.add(COMPACT_JSON.writeValueAsString(rec));
            counts.merge(type, 1, Integer::sum);
        }

        byte[] bytes = renderLines(filteredLines);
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
                    // Fail closed: the schema documents expected_target_digest as REQUIRED when
                    // overwriting, so an existing file (e.g. the ontology source) is never replaced blind.
                    if (expectedTargetDigest == null || expectedTargetDigest.isBlank()) {
                        throw new IOException("expected_target_digest is required to overwrite the "
                                + "existing file " + confinedOut);
                    }
                    String actual = ArtifactStore.sha256(confinedOut);
                    if (!expectedTargetDigest.equals(actual)) {
                        throw new IOException("expected_target_digest mismatch for " + confinedOut);
                    }
                }
                atomicWrite(realRoot, confinedOut, bytes);
                return null;
            });
            written = true;
        }
        return new ExportResult(dryRun, written, confinedSource, confinedOut,
                filteredLines.size(), bytes.length, digest, jsonl, Map.copyOf(counts),
                latestSequence, opts.reconcileActive());
    }

    private static boolean sameFile(Path a, Path b) throws IOException {
        if (a.equals(b)) {
            return true;
        }
        return Files.exists(a, LinkOption.NOFOLLOW_LINKS) && Files.exists(b, LinkOption.NOFOLLOW_LINKS)
                && Files.isSameFile(a, b);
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

    private static String evaluateInactiveReason(
            String type,
            Map<String, Object> rec,
            ReconciliationContext liveCtx,
            Map<String, String> supersededIriReason,
            Map<String, String> supersededMappingReason) {
        if (!java.util.Set.of(
                "mapping_triage_accepted", "reuse_proposal_accepted", "term_minted", "entity_created")
                .contains(type)) {
            return null;
        }
        String subj = rec.get("subject_id") instanceof String s && !s.isBlank() ? s : null;
        String minted = rec.get("minted_entity_iri") instanceof String m && !m.isBlank() ? m : null;
        String obj = rec.get("object_id") instanceof String o && !o.isBlank() ? o : null;
        String mid = rec.get("metadata") instanceof Map<?, ?> meta
                && meta.get("mapping_id") instanceof String m && !m.isBlank() ? m : null;

        if ("mapping_triage_accepted".equals(type)) {
            if (liveCtx != null && liveCtx.activeMappingIds() != null && liveCtx.activeMappingPairs() != null) {
                boolean present = (mid != null && liveCtx.activeMappingIds().contains(mid))
                        || (subj != null && obj != null
                                && liveCtx.activeMappingPairs().contains(subj + "|" + obj));
                if (!present) {
                    return "mapping_absent_from_store";
                }
            }
            if (liveCtx != null && liveCtx.activeEntityIris() != null && subj != null) {
                if (liveCtx.deprecatedEntityIris() != null && liveCtx.deprecatedEntityIris().contains(subj)) {
                    return "entity_deprecated_in_ontology";
                }
                if (!liveCtx.activeEntityIris().contains(subj)) {
                    return "entity_absent_from_ontology";
                }
                return null;
            }
            if (mid != null && supersededMappingReason.containsKey(mid)) {
                return supersededMappingReason.get(mid);
            }
            if (subj != null && obj != null && supersededMappingReason.containsKey(subj + "|" + obj)) {
                return supersededMappingReason.get(subj + "|" + obj);
            }
            if (subj != null && supersededIriReason.containsKey(subj)) {
                return supersededIriReason.get(subj);
            }
            return null;
        }

        // term_minted, entity_created, reuse_proposal_accepted
        String targetIri = minted != null ? minted : subj;
        if (liveCtx != null && liveCtx.activeEntityIris() != null && targetIri != null) {
            if (liveCtx.deprecatedEntityIris() != null && liveCtx.deprecatedEntityIris().contains(targetIri)) {
                return "entity_deprecated_in_ontology";
            }
            if (!liveCtx.activeEntityIris().contains(targetIri)) {
                return "entity_absent_from_ontology";
            }
            // Live ontology confirms entity is present and not deprecated (e.g. a prior deletion was undone).
            return null;
        }
        if (minted != null && supersededIriReason.containsKey(minted)) {
            return supersededIriReason.get(minted);
        }
        if (subj != null && supersededIriReason.containsKey(subj)) {
            return supersededIriReason.get(subj);
        }
        return null;
    }

    private static Path confinePath(Path realRoot, Path candidate) throws IOException {
        Path norm = candidate.toAbsolutePath().normalize();
        if (!norm.startsWith(realRoot)) {
            throw new IOException("Path escapes project root: " + candidate);
        }
        // Walk every ancestor under realRoot down to the nearest existing one so symlinked
        // ancestors cannot escape when intermediate directories do not yet exist.
        Path cursor = norm.getParent();
        while (cursor != null && cursor.startsWith(realRoot)) {
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(cursor) || !cursor.toRealPath().startsWith(realRoot)) {
                    throw new IOException("Ancestor directory resolves outside project root: " + cursor);
                }
                break;
            }
            cursor = cursor.getParent();
        }
        if (Files.exists(norm, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(norm)) {
            throw new IOException("Target must not be a symbolic link: " + norm);
        }
        return norm;
    }

    private static void atomicWrite(Path realRoot, Path target, byte[] bytes) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
            if (Files.isSymbolicLink(parent) || !parent.toRealPath().startsWith(realRoot)) {
                throw new IOException("Parent directory resolves outside project root: " + parent);
            }
        }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(target)) {
            throw new IOException("Target must not be a symbolic link: " + target);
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
