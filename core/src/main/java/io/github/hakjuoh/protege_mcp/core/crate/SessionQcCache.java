package io.github.hakjuoh.protege_mcp.core.crate;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;

/**
 * Per-session cache of strict project-QC verdicts, shared by Live MCP ({@code ToolContext})
 * and Headless MCP ({@code HeadlessToolService}).
 *
 * <p>Entries are keyed by {@code (projectRoot, ontologyIri)} and are only reusable as
 * {@link Status#FRESH} when {@code semanticFingerprint}, {@code closureFingerprint}, and
 * {@code policyDigest} all match the current live state byte-for-byte. Any mismatch marks
 * the entry {@link Status#STALE} so stale QC evidence is never embedded into a crate.
 */
public final class SessionQcCache {

    public enum Status {
        FRESH("fresh"),
        STALE("stale"),
        ABSENT("absent");

        private final String json;

        Status(String json) {
            this.json = json;
        }

        public String json() {
            return json;
        }
    }

    public record CachedQcRecord(
            OntologySnapshot.QcEvidence qc,
            String semanticFingerprint,
            String closureFingerprint,
            String policyDigest,
            Instant recordedAt) {

        public CachedQcRecord {
            Objects.requireNonNull(qc, "qc");
            Objects.requireNonNull(recordedAt, "recordedAt");
        }
    }

    public record Lookup(Status status, CachedQcRecord record, List<String> staleReasons) {
        public Lookup {
            Objects.requireNonNull(status, "status");
            staleReasons = staleReasons == null ? List.of() : List.copyOf(staleReasons);
        }

        public Map<String, Object> toStateMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", status.json());
            if (record != null) {
                out.put("recorded_at", record.recordedAt().toString());
            }
            out.put("stale_reasons", staleReasons);
            return out;
        }
    }

    private record Key(String projectRoot, String ontologyIri) {
    }

    private final ConcurrentHashMap<Key, CachedQcRecord> entries = new ConcurrentHashMap<>();

    public void put(Path projectRoot, String ontologyIri, CachedQcRecord record) {
        if (projectRoot == null || ontologyIri == null || ontologyIri.isBlank() || record == null) {
            return;
        }
        entries.put(key(projectRoot, ontologyIri), record);
    }

    public Lookup lookup(Path projectRoot, String ontologyIri,
            String semanticFingerprint, String closureFingerprint, String policyDigest) {
        if (projectRoot == null || ontologyIri == null || ontologyIri.isBlank()) {
            return new Lookup(Status.ABSENT, null, List.of());
        }
        CachedQcRecord cached = entries.get(key(projectRoot, ontologyIri));
        if (cached == null) {
            return new Lookup(Status.ABSENT, null, List.of());
        }
        List<String> staleReasons = new ArrayList<>();
        if (semanticFingerprint == null || !semanticFingerprint.equals(cached.semanticFingerprint())) {
            staleReasons.add("semantic_fingerprint_changed");
        }
        if (closureFingerprint == null || !closureFingerprint.equals(cached.closureFingerprint())) {
            staleReasons.add("closure_fingerprint_changed");
        }
        if (policyDigest == null || !policyDigest.equals(cached.policyDigest())) {
            staleReasons.add("policy_digest_changed");
        }
        if (!staleReasons.isEmpty()) {
            return new Lookup(Status.STALE, cached, staleReasons);
        }
        return new Lookup(Status.FRESH, cached, List.of());
    }

    public void clear() {
        entries.clear();
    }

    /** Convert an adapter-neutral {@link ProjectQcReport} into a {@link CachedQcRecord}. */
    public static CachedQcRecord fromReport(ProjectQcReport report, Instant recordedAt) {
        Objects.requireNonNull(report, "report");
        List<OntologySnapshot.QcEvidence.StageEvidence> stages = new ArrayList<>();
        for (var stage : report.stages()) {
            stages.add(new OntologySnapshot.QcEvidence.StageEvidence(
                    stage.execution().stage(), stage.status().json(), stage.findings().size(),
                    io.github.hakjuoh.protege_mcp.core.qc.ProjectQcStageReport
                            .summarizeMessage(stage.message(), stage.findings())));
        }
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence(
                report.gate().json(), stages, report.stagesRan(), report.stagesSkipped(),
                report.findings().size(), report.request().fingerprint().semanticFingerprint(),
                report.rdfDatasetFingerprint(), report.request().policyDigest(),
                report.request().selectedReasoner(), report.request().fingerprint().releaseStable());
        return new CachedQcRecord(
                qc,
                report.request().fingerprint().semanticFingerprint(),
                report.request().closureFingerprint(),
                report.request().policyDigest(),
                recordedAt == null ? Instant.now() : recordedAt);
    }

    /**
     * Extract a {@link CachedQcRecord} from the canonical {@code run_project_qc} JSON map
     * produced by {@code QcGate.strictResult(...)}. Returns {@code null} when the map lacks a
     * valid gate or validation-snapshot fingerprints (e.g. configuration error responses).
     */
    public static CachedQcRecord fromStrictQcMap(Map<String, Object> result, Instant recordedAt) {
        if (result == null) {
            return null;
        }
        String gate = stringOrNull(result.get("gate"));
        if (gate == null || (!"pass".equals(gate) && !"fail".equals(gate) && !"error".equals(gate))) {
            return null;
        }
        String semanticFp = stringOrNull(result.get("semantic_fingerprint"));
        String policyDigest = stringOrNull(result.get("policy_digest"));
        String closureFp = null;
        if (result.get("validation_snapshot") instanceof Map<?, ?> snap) {
            closureFp = stringOrNull(snap.get("closure_fingerprint"));
            if (semanticFp == null) {
                semanticFp = stringOrNull(snap.get("semantic_fingerprint"));
            }
        }
        if (semanticFp == null || closureFp == null || policyDigest == null) {
            return null;
        }
        List<OntologySnapshot.QcEvidence.StageEvidence> stages = new ArrayList<>();
        if (result.get("stages") instanceof List<?> rawStages) {
            for (Object item : rawStages) {
                if (!(item instanceof Map<?, ?> stageMap)) {
                    continue;
                }
                String name = stringOrNull(stageMap.get("stage"));
                String status = stringOrNull(stageMap.get("status"));
                if (name == null || status == null) {
                    continue;
                }
                int stageFindings = 0;
                if (stageMap.get("findings") instanceof List<?> f) {
                    stageFindings = f.size();
                } else if (stageMap.get("finding_count") instanceof Number n) {
                    stageFindings = Math.max(0, n.intValue());
                }
                List<?> stageFindingsList = stageMap.get("findings") instanceof List<?> f
                        ? f : List.of();
                String message = io.github.hakjuoh.protege_mcp.core.qc.ProjectQcStageReport
                        .summarizeMessageFromMaps(stringOrNull(stageMap.get("message")),
                                stageFindingsList);
                stages.add(new OntologySnapshot.QcEvidence.StageEvidence(
                        name, status, stageFindings, message));
            }
        }
        int stagesRan = intOrZero(result.get("stages_ran"));
        int stagesSkipped = intOrZero(result.get("stages_skipped"));
        int findingCount = result.get("findings") instanceof List<?> f ? f.size() : 0;
        Object rdfFp = result.get("rdf_dataset_fingerprint");
        String reasoner = stringOrNull(result.get("reasoner"));
        Boolean releaseStable = result.get("release_stable") instanceof Boolean b ? b : null;

        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence(
                gate, stages, stagesRan, stagesSkipped, findingCount,
                semanticFp, rdfFp, policyDigest, reasoner, releaseStable);
        return new CachedQcRecord(qc, semanticFp, closureFp, policyDigest,
                recordedAt == null ? Instant.now() : recordedAt);
    }

    /** Attach {@code qc} to an existing immutable {@link OntologySnapshot}. */
    public static OntologySnapshot withQc(OntologySnapshot snapshot, OntologySnapshot.QcEvidence qc) {
        Objects.requireNonNull(snapshot, "snapshot");
        return new OntologySnapshot(
                snapshot.ontologyIri(),
                snapshot.versionIri(),
                snapshot.anonymous(),
                snapshot.axiomCount(),
                snapshot.logicalAxiomCount(),
                snapshot.entityTypeCounts(),
                snapshot.signatureEntityCount(),
                snapshot.ontologyAnnotationCount(),
                snapshot.directImports(),
                snapshot.importsClosure(),
                snapshot.annotations(),
                qc,
                snapshot.agentLabels());
    }

    private static Key key(Path projectRoot, String ontologyIri) {
        Path normalized = projectRoot.toAbsolutePath().normalize();
        try {
            normalized = normalized.toRealPath();
        } catch (java.io.IOException ignored) {
            // Keep normalized path when realpath is unavailable (e.g. temp/unmounted paths).
        }
        return new Key(normalized.toString(), ontologyIri);
    }

    private static String stringOrNull(Object value) {
        return value instanceof String s && !s.isBlank() ? s : null;
    }

    private static int intOrZero(Object value) {
        return value instanceof Number n ? Math.max(0, n.intValue()) : 0;
    }
}
