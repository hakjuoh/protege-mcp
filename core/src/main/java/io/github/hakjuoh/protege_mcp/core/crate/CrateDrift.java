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
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;

/**
 * Compares an on-disk crate against a freshly built snapshot and reports drift:
 * ontology IRI, version IRI, counts, bound file digests, QC status/evidence, descriptions,
 * and the embedded snapshot hash. A missing crate reports {@code missing} rather than drift;
 * a present-but-unparseable crate reports {@code unreadable}.
 */
public final class CrateDrift {

    private CrateDrift() {
    }

    public record DriftReport(
            String status,
            String storedSnapshotHash,
            String currentSnapshotHash,
            List<String> differences) {

        public boolean drifted() {
            return "drifted".equals(status);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", status);
            out.put("drifted", drifted());
            out.put("stored_snapshot_hash", storedSnapshotHash);
            out.put("current_snapshot_hash", currentSnapshotHash);
            out.put("differences", new ArrayList<>(differences));
            return out;
        }
    }

    /**
     * Read existing {@code description} strings keyed by entity {@code @id} from an on-disk
     * RO-Crate manifest (NOFOLLOW regular file). Returns an empty map when absent or unreadable.
     */
    public static Map<String, String> readStoredDescriptions(Path metadata) {
        if (metadata == null || !Files.isRegularFile(metadata, LinkOption.NOFOLLOW_LINKS)) {
            return Map.of();
        }
        Set<OpenOption> options = Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try (SeekableByteChannel channel = Files.newByteChannel(metadata, options);
                InputStream in = Channels.newInputStream(channel)) {
            JsonNode document = ContractJson.mapper().readTree(in);
            JsonNode graph = document == null ? null : document.get("@graph");
            if (graph == null || !graph.isArray()) {
                return Map.of();
            }
            Map<String, String> descriptions = new LinkedHashMap<>();
            for (JsonNode entity : graph) {
                String id = text(entity.get("@id"));
                String description = text(entity.get("description"));
                if (id != null && description != null) {
                    descriptions.put(id, description);
                }
            }
            return Collections.unmodifiableMap(descriptions);
        } catch (IOException | RuntimeException unreadable) {
            return Map.of();
        }
    }

    public static DriftReport check(Path metadata, OntologySnapshot snapshot) {
        return check(metadata, snapshot, Map.of(), List.of());
    }

    public static DriftReport check(Path metadata, OntologySnapshot snapshot,
            Map<String, byte[]> artifactBytesByPath) {
        return check(metadata, snapshot, artifactBytesByPath, List.of());
    }

    /**
     * Drift check with artifact bytes for digest comparison and extra (bound non-root) snapshots.
     */
    public static DriftReport check(Path metadata, OntologySnapshot snapshot,
            Map<String, byte[]> artifactBytesByPath, List<OntologySnapshot> extraSnapshots) {
        Map<String, FileDigest> digests = new LinkedHashMap<>();
        if (artifactBytesByPath != null) {
            for (Map.Entry<String, byte[]> entry : artifactBytesByPath.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    digests.put(entry.getKey(), FileDigest.ofBytes(entry.getValue()));
                }
            }
        }
        return checkWithDigests(metadata, snapshot, digests, extraSnapshots, Set.of(), Map.of());
    }

    /**
     * Drift check using pre-computed streaming {@link FileDigest}s (O(1) memory per file),
     * expected bound file paths, and resolved non-fallback descriptions.
     */
    public static DriftReport checkWithDigests(Path metadata, OntologySnapshot snapshot,
            Map<String, FileDigest> fileDigestsByPath, List<OntologySnapshot> extraSnapshots,
            Set<String> expectedFilePaths, Map<String, String> expectedDescriptions) {
        if (metadata == null || snapshot == null) {
            throw new IllegalArgumentException("metadata path and snapshot are required");
        }
        Map<String, FileDigest> digestsByPath = fileDigestsByPath == null
                ? Map.of() : fileDigestsByPath;
        List<OntologySnapshot> extras = extraSnapshots == null
                ? List.of() : extraSnapshots.stream().filter(java.util.Objects::nonNull).toList();
        Set<String> requiredFiles = expectedFilePaths == null ? Set.of() : expectedFilePaths;
        Map<String, String> descriptions = expectedDescriptions == null
                ? Map.of() : expectedDescriptions;

        String currentHash = ProjectCrateGenerator.snapshotHash(snapshot);
        if (!Files.isRegularFile(metadata, LinkOption.NOFOLLOW_LINKS)) {
            return new DriftReport("missing", null, currentHash, List.of("no crate at " + metadata));
        }
        JsonNode document;
        Set<OpenOption> options = Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try (SeekableByteChannel channel = Files.newByteChannel(metadata, options);
                InputStream in = Channels.newInputStream(channel)) {
            document = ContractJson.mapper().readTree(in);
        } catch (IOException | RuntimeException e) {
            return new DriftReport("unreadable", null, currentHash,
                    List.of("crate is not parseable JSON-LD"));
        }
        JsonNode graph = document == null ? null : document.get("@graph");
        if (graph == null || !graph.isArray()) {
            return new DriftReport("unreadable", null, currentHash, List.of("crate has no @graph"));
        }
        String storedHash = null;
        List<String> differences = new ArrayList<>();
        Map<String, Boolean> foundByIri = new LinkedHashMap<>();
        Set<String> foundFileIds = new LinkedHashSet<>();
        for (JsonNode entity : graph) {
            String id = entity.path("@id").asText();
            if ("./".equals(id)) {
                storedHash = text(entity.get(RoCrateOntologyExtension.SNAPSHOT_HASH_KEY));
            }
            if (descriptions.containsKey(id)) {
                String expectedDesc = descriptions.get(id);
                String storedDesc = text(entity.get("description"));
                if (!java.util.Objects.equals(storedDesc, expectedDesc)) {
                    differences.add("description changed for " + id);
                }
            }
            OntologySnapshot matched = match(id, snapshot, extras);
            if (matched != null) {
                foundByIri.put(id, Boolean.TRUE);
                boolean isPrimary = matched == snapshot;
                compareOntologyEntity(entity, matched, isPrimary, differences);
            }
            if (isFileEntity(entity)) {
                foundFileIds.add(id);
                compareFileDigest(entity, digestsByPath, differences);
            }
        }
        if (snapshot.ontologyIri() != null && !foundByIri.containsKey(snapshot.ontologyIri())) {
            differences.add("ontology entity not found: " + snapshot.ontologyIri());
        }
        for (OntologySnapshot extra : extras) {
            if (extra.ontologyIri() != null && !foundByIri.containsKey(extra.ontologyIri())) {
                differences.add("ontology entity not found: " + extra.ontologyIri());
            }
        }
        for (String expectedFile : requiredFiles) {
            if (!foundFileIds.contains(expectedFile)) {
                differences.add("file entity not found: " + expectedFile);
            }
        }
        if (storedHash == null) {
            differences.add("stored crate has no snapshotHash (unverifiable)");
        } else if (!storedHash.equals(currentHash)) {
            differences.add("snapshotHash stored=" + storedHash + " current=" + currentHash);
        }
        return new DriftReport(differences.isEmpty() ? "clean" : "drifted",
                storedHash, currentHash, List.copyOf(differences));
    }

    private static OntologySnapshot match(String id, OntologySnapshot primary,
            List<OntologySnapshot> extras) {
        if (primary.ontologyIri() != null && primary.ontologyIri().equals(id)) {
            return primary;
        }
        for (OntologySnapshot extra : extras) {
            if (extra.ontologyIri() != null && extra.ontologyIri().equals(id)) {
                return extra;
            }
        }
        return null;
    }

    private static void compareOntologyEntity(JsonNode entity, OntologySnapshot snapshot,
            boolean isPrimary, List<String> differences) {
        compareCount(entity, RoCrateOntologyExtension.AXIOM_COUNT_KEY, snapshot.axiomCount(),
                "axiomCount", differences);
        compareCount(entity, RoCrateOntologyExtension.LOGICAL_AXIOM_COUNT_KEY,
                snapshot.logicalAxiomCount(), "logicalAxiomCount", differences);
        compareCount(entity, RoCrateOntologyExtension.SIGNATURE_ENTITY_COUNT_KEY,
                snapshot.signatureEntityCount(), "signatureEntityCount", differences);
        compareCount(entity, RoCrateOntologyExtension.ONTOLOGY_ANNOTATION_COUNT_KEY,
                snapshot.ontologyAnnotationCount(), "ontologyAnnotationCount", differences);
        String storedVersion = text(entity.get(RoCrateOntologyExtension.VERSION_IRI_KEY));
        if (!java.util.Objects.equals(storedVersion, snapshot.versionIri())) {
            differences.add("versionIri stored=" + storedVersion
                    + " current=" + snapshot.versionIri());
        }
        String storedEntityHash = text(entity.get(RoCrateOntologyExtension.SNAPSHOT_HASH_KEY));
        String currentEntityHash = ProjectCrateGenerator.snapshotHash(snapshot);
        if (storedEntityHash == null) {
            differences.add("ontology entity has no snapshotHash: " + snapshot.ontologyIri());
        } else if (!storedEntityHash.equals(currentEntityHash)) {
            differences.add("snapshotHash stored=" + storedEntityHash + " current="
                    + currentEntityHash + " for " + snapshot.ontologyIri());
        }
        compareQc(entity, snapshot.qc(), snapshot.ontologyIri(), isPrimary, differences);
        compareDigestPresence(entity, differences);
    }

    private static void compareQc(JsonNode entity, OntologySnapshot.QcEvidence qc,
            String iri, boolean isPrimary, List<String> differences) {
        String storedStatus = text(entity.get(RoCrateOntologyExtension.QC_STATUS_KEY));
        boolean hasStoredQc = entity.get(RoCrateOntologyExtension.QC_GATE_KEY) != null
                || entity.get(RoCrateOntologyExtension.QC_STAGES_KEY) != null
                || entity.get(RoCrateOntologyExtension.QC_STAGES_RAN_KEY) != null
                || entity.get(RoCrateOntologyExtension.QC_STAGES_SKIPPED_KEY) != null
                || entity.get(RoCrateOntologyExtension.QC_FINDING_COUNT_KEY) != null
                || entity.get(RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY) != null
                || entity.get(RoCrateOntologyExtension.RDF_DATASET_FINGERPRINT_KEY) != null
                || entity.get(RoCrateOntologyExtension.POLICY_SHA256_KEY) != null
                || entity.get(RoCrateOntologyExtension.REASONER_KEY) != null
                || entity.get(RoCrateOntologyExtension.RELEASE_STABLE_KEY) != null;
        if (qc == null) {
            if (isPrimary && RoCrateOntologyExtension.QC_STATUS_VERIFIED.equals(storedStatus)) {
                differences.add("qcStatus stored=verified current=not_run"
                        + (iri != null ? " for " + iri : ""));
            }
            if (hasStoredQc) {
                differences.add("stored crate carries QC evidence but current snapshot has none"
                        + (iri != null ? " for " + iri : ""));
            }
            return;
        }
        if (isPrimary && RoCrateOntologyExtension.QC_STATUS_NOT_RUN.equals(storedStatus)) {
            differences.add("qcStatus stored=not_run current=verified"
                    + (iri != null ? " for " + iri : ""));
        }
        if (!hasStoredQc) {
            differences.add("stored crate has no QC evidence but current snapshot carries QC"
                    + (iri != null ? " for " + iri : ""));
            return;
        }
        compareText(entity, RoCrateOntologyExtension.QC_GATE_KEY, qc.gate(), "qcGate", differences);
        compareText(entity, RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY,
                qc.semanticFingerprint(), "semanticFingerprint", differences);
        compareText(entity, RoCrateOntologyExtension.POLICY_SHA256_KEY, qc.policySha256(),
                "policySha256", differences);
        compareText(entity, RoCrateOntologyExtension.REASONER_KEY, qc.reasoner(), "reasoner",
                differences);
        String currentRdfFp = qc.rdfDatasetFingerprint() == null
                ? null : String.valueOf(qc.rdfDatasetFingerprint());
        compareText(entity, RoCrateOntologyExtension.RDF_DATASET_FINGERPRINT_KEY,
                currentRdfFp, "rdfDatasetFingerprint", differences);
        JsonNode storedReleaseStable = entity.get(RoCrateOntologyExtension.RELEASE_STABLE_KEY);
        Boolean storedBool = storedReleaseStable != null && storedReleaseStable.isBoolean()
                ? storedReleaseStable.booleanValue() : null;
        if (!java.util.Objects.equals(storedBool, qc.releaseStable())) {
            differences.add("releaseStable stored="
                    + (storedReleaseStable == null ? null : storedReleaseStable.asText())
                    + " current=" + qc.releaseStable());
        }
        compareInt(entity, RoCrateOntologyExtension.QC_FINDING_COUNT_KEY, qc.findingCount(),
                "qcFindingCount", differences);
        compareStringSet(entity, RoCrateOntologyExtension.QC_STAGES_RAN_KEY,
                stageNames(qc, false), "qcStagesRan", differences);
        compareStringSet(entity, RoCrateOntologyExtension.QC_STAGES_SKIPPED_KEY,
                stageNames(qc, true), "qcStagesSkipped", differences);
    }

    private static List<String> stageNames(OntologySnapshot.QcEvidence qc, boolean skipped) {
        List<String> names = new ArrayList<>();
        for (OntologySnapshot.QcEvidence.StageEvidence stage : qc.stages()) {
            if (skipped == "skipped".equals(stage.status())) {
                names.add(stage.stage());
            }
        }
        return names;
    }

    private static void compareText(JsonNode entity, String property, String current,
            String label, List<String> differences) {
        String stored = text(entity.get(property));
        if (!java.util.Objects.equals(stored, current)) {
            differences.add(label + " stored=" + stored + " current=" + current);
        }
    }

    private static void compareInt(JsonNode entity, String property, int current,
            String label, List<String> differences) {
        JsonNode value = entity.get(property);
        if (value == null || !value.isIntegralNumber() || value.numberValue().intValue() != current) {
            differences.add(label + " stored=" + (value == null ? null : value.asText())
                    + " current=" + current);
        }
    }

    private static void compareStringSet(JsonNode entity, String property, List<String> current,
            String label, List<String> differences) {
        JsonNode value = entity.get(property);
        java.util.Set<String> stored = new java.util.TreeSet<>();
        if (value != null && value.isArray()) {
            for (JsonNode entry : value) {
                if (entry.isTextual()) {
                    stored.add(entry.textValue());
                }
            }
        }
        if (!stored.equals(new java.util.TreeSet<>(current))) {
            differences.add(label + " stored=" + stored + " current=" + new java.util.TreeSet<>(current));
        }
    }

    private static void compareDigestPresence(JsonNode entity, List<String> differences) {
        String digest = storedDigest(entity);
        if (digest != null && digest.isBlank()) {
            differences.add("stored digest is blank");
        }
    }

    private static void compareFileDigest(JsonNode entity, Map<String, FileDigest> digestsByPath,
            List<String> differences) {
        String id = entity.path("@id").asText();
        FileDigest digest = digestsByPath.get(id);
        if (digest == null) {
            compareDigestPresence(entity, differences);
            return;
        }
        String stored = storedDigest(entity);
        String current = digest.sha256();
        if (stored == null || stored.isBlank()) {
            differences.add("digest stored=(missing) current=" + current + " for " + id);
        } else if (!stripPrefix(stored).equalsIgnoreCase(stripPrefix(current))) {
            differences.add("digest stored=" + stored + " current=" + current + " for " + id);
        }
    }

    private static boolean isFileEntity(JsonNode entity) {
        JsonNode type = entity.get("@type");
        if (type == null) {
            return false;
        }
        if (type.isTextual()) {
            return "File".equals(type.textValue());
        }
        if (type.isArray()) {
            for (JsonNode entry : type) {
                if ("File".equals(entry.textValue())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String storedDigest(JsonNode entity) {
        JsonNode value = entity.get(RoCrateOntologyExtension.SHA256_KEY);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    private static String stripPrefix(String digest) {
        return digest != null && digest.startsWith("sha256:") ? digest.substring(7) : digest;
    }

    private static void compareCount(JsonNode entity, String property, int current,
            String label, List<String> differences) {
        JsonNode value = entity.get(property);
        if (value != null && value.isIntegralNumber() && value.numberValue().intValue() != current) {
            differences.add(label + " stored=" + value.numberValue().intValue()
                    + " current=" + current);
        }
    }

    private static String text(JsonNode value) {
        return value != null && value.isTextual() && !value.textValue().isBlank()
                ? value.textValue() : null;
    }

}
