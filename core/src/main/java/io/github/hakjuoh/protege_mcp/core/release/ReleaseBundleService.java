package io.github.hakjuoh.protege_mcp.core.release;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.GateResult;
import io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectInteroperability;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/** Deterministic construction of the complete verified release artifact graph. */
public final class ReleaseBundleService {

    private ReleaseBundleService() {
    }

    public record Request(String projectId, String ontologyIri, String versionIri,
            String createdAt, Object license, String policySha256,
            String semanticFingerprint, boolean releaseStable, GateResult gate,
            byte[] ontologyBytes, String ontologyArtifactPath, String ontologyMediaType,
            Map<String, Object> baselineDiff, String baselineVersionIri, int findingLimit,
            List<Artifact> extraArtifacts, boolean emitCrate, Object rdfDatasetFingerprint,
            String reasoner,
            List<io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow> importsClosure,
            OntologySnapshot snapshot) {

        public Request(String projectId, String ontologyIri, String versionIri,
                String createdAt, Object license, String policySha256,
                String semanticFingerprint, boolean releaseStable, GateResult gate,
                byte[] ontologyBytes, String ontologyArtifactPath, String ontologyMediaType,
                Map<String, Object> baselineDiff, String baselineVersionIri, int findingLimit) {
            this(projectId, ontologyIri, versionIri, createdAt, license, policySha256,
                    semanticFingerprint, releaseStable, gate, ontologyBytes,
                    ontologyArtifactPath, ontologyMediaType, baselineDiff, baselineVersionIri,
                    findingLimit, List.of(), false, null, null, List.of(), null);
        }

        public Request(String projectId, String ontologyIri, String versionIri,
                String createdAt, Object license, String policySha256,
                String semanticFingerprint, boolean releaseStable, GateResult gate,
                byte[] ontologyBytes, String ontologyArtifactPath, String ontologyMediaType,
                Map<String, Object> baselineDiff, String baselineVersionIri, int findingLimit,
                List<Artifact> extraArtifacts) {
            this(projectId, ontologyIri, versionIri, createdAt, license, policySha256,
                    semanticFingerprint, releaseStable, gate, ontologyBytes,
                    ontologyArtifactPath, ontologyMediaType, baselineDiff, baselineVersionIri,
                    findingLimit, extraArtifacts, false, null, null, List.of(), null);
        }

        public Request(String projectId, String ontologyIri, String versionIri,
                String createdAt, Object license, String policySha256,
                String semanticFingerprint, boolean releaseStable, GateResult gate,
                byte[] ontologyBytes, String ontologyArtifactPath, String ontologyMediaType,
                Map<String, Object> baselineDiff, String baselineVersionIri, int findingLimit,
                List<Artifact> extraArtifacts, boolean emitCrate, Object rdfDatasetFingerprint,
                String reasoner) {
            this(projectId, ontologyIri, versionIri, createdAt, license, policySha256,
                    semanticFingerprint, releaseStable, gate, ontologyBytes,
                    ontologyArtifactPath, ontologyMediaType, baselineDiff, baselineVersionIri,
                    findingLimit, extraArtifacts, emitCrate, rdfDatasetFingerprint, reasoner,
                    List.of(), null);
        }

        /**
         * Full convenience constructor without a snapshot. Crate emission synthesizes an
         * identity-only snapshot when {@code snapshot} is null; gate callers should pass a
         * real snapshot (see {@code releaseSnapshot} in {@code build}).
         */
        public Request(String projectId, String ontologyIri, String versionIri,
                String createdAt, Object license, String policySha256,
                String semanticFingerprint, boolean releaseStable, GateResult gate,
                byte[] ontologyBytes, String ontologyArtifactPath, String ontologyMediaType,
                Map<String, Object> baselineDiff, String baselineVersionIri, int findingLimit,
                List<Artifact> extraArtifacts, boolean emitCrate, Object rdfDatasetFingerprint,
                String reasoner,
                List<io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow> importsClosure) {
            this(projectId, ontologyIri, versionIri, createdAt, license, policySha256,
                    semanticFingerprint, releaseStable, gate, ontologyBytes,
                    ontologyArtifactPath, ontologyMediaType, baselineDiff, baselineVersionIri,
                    findingLimit, extraArtifacts, emitCrate, rdfDatasetFingerprint, reasoner,
                    importsClosure, null);
        }

        public Request {
            if (projectId == null || projectId.isBlank() || createdAt == null || createdAt.isBlank()
                    || semanticFingerprint == null || gate == null || ontologyBytes == null
                    || ontologyArtifactPath == null || ontologyMediaType == null) {
                throw new IllegalArgumentException("required release bundle inputs must not be blank");
            }
            if (findingLimit < 0 || findingLimit > 10_000) {
                throw new IllegalArgumentException("findingLimit must be between 0 and 10000");
            }
            requireOntologyArtifactPath(ontologyArtifactPath);
            if (!semanticFingerprint.equals(gate.semanticFingerprint())) {
                throw new IllegalArgumentException(
                        "semanticFingerprint must match the release gate");
            }
            ontologyBytes = ontologyBytes.clone();
            baselineDiff = baselineDiff == null ? null
                    : immutableMap(baselineDiff);
            extraArtifacts = extraArtifacts == null ? List.of() : List.copyOf(extraArtifacts);
            importsClosure = importsClosure == null ? List.of() : List.copyOf(importsClosure);
        }

        @Override
        public byte[] ontologyBytes() {
            return ontologyBytes.clone();
        }
    }

    public record Artifact(String path, String mediaType, byte[] content,
            String sha256, long bytes) {
        public Artifact {
            if (path == null || path.isBlank() || mediaType == null || content == null
                    || sha256 == null || bytes != content.length) {
                throw new IllegalArgumentException("invalid release artifact");
            }
            content = content.clone();
            if (!ArtifactStore.sha256(content).equals(sha256)) {
                throw new IllegalArgumentException("release artifact digest does not match content");
            }
        }

        @Override
        public byte[] content() {
            return content.clone();
        }
    }

    public record Bundle(List<Artifact> artifacts, Map<String, Object> manifest,
            List<Map<String, Object>> warnings) {
        public Bundle {
            artifacts = List.copyOf(artifacts);
            manifest = immutableMap(manifest);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        /** Bundle without crate warnings (no crate emitted, or a licensed crate). */
        public Bundle(List<Artifact> artifacts, Map<String, Object> manifest) {
            this(artifacts, manifest, List.of());
        }
    }

    /** Build ontology, reports, optional diff, RO-Crate metadata, and the terminal manifest. */
    public static Bundle build(Request request) {
        if (request == null) throw new IllegalArgumentException("request must not be null");
        List<Artifact> files = new ArrayList<>();
        files.add(artifact(request.ontologyArtifactPath(), request.ontologyMediaType(),
                request.ontologyBytes()));
        files.add(text("reports/qc.json", "application/json",
                ReleaseReports.json(request.gate())));
        files.add(text("reports/qc.md", "text/markdown",
                ReleaseReports.markdown(request.gate(), request.versionIri(),
                        request.findingLimit())));
        files.add(text("reports/qc.xml", "application/xml",
                ReleaseReports.junit(request.gate(), request.createdAt())));
        files.add(text("reports/qc.sarif", "application/sarif+json",
                ReleaseReports.sarifJson(request.gate(), request.ontologyArtifactPath())));
        if (request.baselineDiff() != null) {
            files.add(text("reports/diff.json", "application/json",
                    prettyJson(request.baselineDiff())));
        }
        if (request.extraArtifacts() != null) {
            files.addAll(request.extraArtifacts());
        }

        // Non-blocking crate warnings (e.g. a missing root license) are carried on the
        // Bundle so prepare_release / CLI release surface the same signal as
        // generate_project_crate; they never gate the bundle.
        List<Map<String, Object>> crateWarnings = List.of();
        // Crate emission is gated by the explicit interoperability.ro_crate opt-in, never by
        // license presence. The crate is generated by the unified ProjectCrateGenerator from a
        // real snapshot, so it carries counts, QC evidence, detached imports, and a preview
        // whose digest matches the shipped ro-crate-preview.html bytes.
        if (request.emitCrate()) {
            OntologySnapshot snapshot = releaseSnapshot(request);
            List<ProjectCrateGenerator.AttachedFile> attached = new ArrayList<>();
            for (Artifact file : files) {
                if (!file.path().equals(request.ontologyArtifactPath())) {
                    attached.add(new ProjectCrateGenerator.AttachedFile(file.path(),
                            file.mediaType(), file.sha256(), file.bytes()));
                }
            }
            ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                    request.projectId(), request.ontologyArtifactPath(), request.ontologyMediaType(),
                    request.createdAt(), "#release-action", "protege-mcp release preparation",
                    request.createdAt(), List.of(), ProjectInteroperability.RELEASE_PROFILE,
                    ProjectInteroperability.OWL2_SPEC, RoCrateVersion.V1_1,
                    (long) request.ontologyBytes().length,
                    ArtifactStore.sha256(request.ontologyBytes()),
                    io.github.hakjuoh.protege_mcp.policy.PolicyVersionRange.runtimeVersion());
            ProjectCrateGenerator.GeneratedCrate generated = ProjectCrateGenerator.generate(
                    snapshot, options, releaseFallback(request.license()), attached);
            crateWarnings = io.github.hakjuoh.protege_mcp.core.crate.CrateWarnings
                    .forCrate(generated);
            validateCrateOrThrow(generated, request);
            files.add(text(ProjectCrateGenerator.PREVIEW_FILE, "text/html", generated.previewHtml()));
            files.add(text("ro-crate-metadata.json", "application/ld+json", generated.metadataJson()));
        }

        List<ReleaseManifest.Artifact> manifestArtifacts = new ArrayList<>();
        for (Artifact file : files) {
            manifestArtifacts.add(new ReleaseManifest.Artifact(
                    file.path(), file.sha256(), file.bytes()));
        }
        ReleaseManifest.Baseline baseline = request.baselineDiff() == null ? null
                : new ReleaseManifest.Baseline(request.baselineVersionIri(), "reports/diff.json");
        Map<String, Object> manifest = ReleaseManifest.build(request.projectId(),
                request.ontologyIri(), request.versionIri(), request.createdAt(),
                request.policySha256(), request.semanticFingerprint(),
                request.releaseStable(), manifestArtifacts, request.gate().gate().json(),
                "reports/qc.json", baseline);
        files.add(text("manifest.json", "application/json", ReleaseManifest.toJson(manifest)));
        return new Bundle(files, manifest, crateWarnings);
    }

    /**
     * Self-validate a generated release crate with the shared project-crate validator and
     * abort the bundle on any issue. Dry-run previews stamp the deterministic PREVIEW
     * marker instead of a date; that single placeholder is not a crate defect. Real
     * timestamps are validated strictly.
     */
    static void validateCrateOrThrow(ProjectCrateGenerator.GeneratedCrate generated,
            Request request) {
        try {
            io.github.hakjuoh.protege_mcp.ro_crate.RoCrateValidationResult result =
                    io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateService.validate(generated);
            if (!result.valid()) {
                boolean previewOnly = "PREVIEW".equals(request.createdAt())
                        && result.issues().stream()
                                .allMatch(issue -> "root_date_published_invalid".equals(issue.code())
                                        || "root_date_published".equals(issue.code()));
                if (!previewOnly) {
                    throw new IllegalStateException(
                            "generated release crate failed self-validation: " + result.issues());
                }
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("generated release crate failed self-validation", e);
        }
    }

    /**
     * The snapshot for release-crate generation. Gate callers supply a real snapshot built
     * via {@code OntologySnapshotFactory}; when none is supplied, synthesize an identity-only
     * snapshot from the request (counts explicitly 0, empty annotations) so the crate still
     * validates, with QC evidence attached from the gate. A null ontology IRI yields an
     * anonymous snapshot, which the generator keys by the root artifact.
     */
    private static OntologySnapshot releaseSnapshot(Request request) {
        OntologySnapshot.QcEvidence qc = qcEvidence(request);
        if (request.snapshot() != null) {
            // Always re-attach evidence derived from the aggregated request.gate(), even
            // when the caller supplied a snapshot: a caller-built snapshot may carry no
            // QC or QC from a pre-aggregation report, and the crate must reflect the gate.
            OntologySnapshot supplied = request.snapshot();
            return new OntologySnapshot(supplied.ontologyIri(), supplied.versionIri(),
                    supplied.anonymous(), supplied.axiomCount(), supplied.logicalAxiomCount(),
                    supplied.entityTypeCounts(), supplied.signatureEntityCount(),
                    supplied.ontologyAnnotationCount(), supplied.directImports(),
                    supplied.importsClosure(), supplied.annotations(), qc,
                    supplied.agentLabels());
        }
        if (request.ontologyIri() == null) {
            return new OntologySnapshot(null, null, true, 0, 0, Map.of(), 0, 0, List.of(),
                    request.importsClosure(), List.of(), qc);
        }
        return new OntologySnapshot(request.ontologyIri(), request.versionIri(), false, 0, 0,
                Map.of(), 0, 0, List.of(), request.importsClosure(), List.of(), qc);
    }

    private static OntologySnapshot.QcEvidence qcEvidence(Request request) {
        GateResult gate = request.gate();
        List<OntologySnapshot.QcEvidence.StageEvidence> stages = new ArrayList<>();
        for (io.github.hakjuoh.protege_mcp.contracts.StageResult stage : gate.stages()) {
            stages.add(new OntologySnapshot.QcEvidence.StageEvidence(stage.stage(),
                    stage.status().json(), stage.findings().size(),
                    io.github.hakjuoh.protege_mcp.core.qc.ProjectQcStageReport
                            .summarizeMessage(stage.message(), stage.findings())));
        }
        return new OntologySnapshot.QcEvidence(gate.gate().json(), stages, gate.stagesRan(),
                gate.stagesSkipped(), gate.findings().size(), request.semanticFingerprint(),
                request.rdfDatasetFingerprint(), request.policySha256(), request.reasoner(),
                request.releaseStable());
    }

    /** License fallback for the generator: the reviewed release license, if any. */
    private static CrateMetadataMapping.PolicyFallback releaseFallback(Object license) {
        if (license == null) {
            return CrateMetadataMapping.PolicyFallback.none();
        }
        return new CrateMetadataMapping.PolicyFallback(Map.of("license", license));
    }

    /** Collect opt-in release artifacts gated by {@code release.include_mappings}. */
    public static List<Artifact> collectOptInArtifacts(
            io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy) throws java.io.IOException {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            return List.of();
        }
        Object rawRel = policy.effective().get("release");
        if (!(rawRel instanceof Map<?, ?> rel)) {
            return List.of();
        }
        boolean includeMappings = Boolean.TRUE.equals(rel.get("include_mappings"));
        if (!includeMappings) {
            return List.of();
        }
        Path root = policy.projectRoot().toRealPath();
        Path mapPath = root.resolve(".protege-mcp/mappings.sssom.tsv").normalize();
        if (policy.effective().get("mappings") instanceof Map<?, ?> mm
                && mm.get("path") instanceof String mp && !mp.isBlank()) {
            Path p = root.resolve(mp).normalize();
            if (p.startsWith(root)) {
                mapPath = p;
            } else {
                throw new java.io.IOException("release.include_mappings=true but mappings.path '" + mp
                        + "' resolves outside the project root.");
            }
        }
        boolean present = java.nio.file.Files.isRegularFile(
                mapPath, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        if (!present) {
            throw new java.io.IOException("release.include_mappings=true but the canonical SSSOM store "
                    + "is missing or not a regular file: " + root.relativize(mapPath));
        }
        byte[] bytes = io.github.hakjuoh.protege_mcp.core.io.BoundedFiles.readBounded(
                mapPath,
                io.github.hakjuoh.protege_mcp.sssom.SssomParser.MAX_BYTES,
                false,
                "Canonical SSSOM store (" + root.relativize(mapPath) + ")");
        var store = new io.github.hakjuoh.protege_mcp.sssom.SssomMappingStore(root, mapPath);
        var snap = store.read(
                io.github.hakjuoh.protege_mcp.sssom.SssomValidationPolicy.structural(),
                io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndex.unavailable());
        if (!snap.validation().valid()) {
            throw new java.io.IOException("release.include_mappings=true but the canonical SSSOM "
                    + "store does not pass validate_mappings; fix it before releasing.");
        }
        return List.of(artifact("mappings/mappings.sssom.tsv", "text/tab-separated-values", bytes));
    }

    private static Artifact artifact(String path, String mediaType, byte[] content) {
        return new Artifact(path, mediaType, content, ArtifactStore.sha256(content), content.length);
    }

    private static void requireOntologyArtifactPath(String value) {
        if (value == null || value.isBlank() || value.indexOf('\\') >= 0
                || value.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) {
            throw new IllegalArgumentException("ontologyArtifactPath must be a portable file name");
        }
        final Path path;
        try {
            path = Path.of(value);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("ontologyArtifactPath is invalid", invalid);
        }
        if (path.isAbsolute() || path.getNameCount() != 1 || !path.normalize().equals(path)
                || ".".equals(value) || "..".equals(value)
                || value.endsWith(".") || value.endsWith(" ")
                || "manifest.json".equalsIgnoreCase(value)
                || "ro-crate-metadata.json".equalsIgnoreCase(value)
                || "reports".equalsIgnoreCase(value) || windowsDeviceName(value)) {
            throw new IllegalArgumentException(
                    "ontologyArtifactPath must be a non-reserved release-root file name");
        }
    }

    private static boolean windowsDeviceName(String value) {
        String stem = value;
        int dot = stem.indexOf('.');
        if (dot >= 0) stem = stem.substring(0, dot);
        String upper = stem.toUpperCase(java.util.Locale.ROOT);
        return upper.equals("CON") || upper.equals("PRN") || upper.equals("AUX")
                || upper.equals("NUL") || upper.equals("CLOCK$")
                || upper.matches("COM[1-9]") || upper.matches("LPT[1-9]");
    }

    private static Map<String, Object> immutableMap(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((key, value) -> copy.put(key, immutable(value)));
        return Collections.unmodifiableMap(copy);
    }

    private static Object immutable(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, item) -> copy.put(String.valueOf(key), immutable(item)));
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> list) {
            return List.copyOf(list.stream().map(ReleaseBundleService::immutable).toList());
        }
        return value;
    }

    private static Artifact text(String path, String mediaType, String content) {
        return artifact(path, mediaType, content.getBytes(StandardCharsets.UTF_8));
    }

    private static String prettyJson(Map<String, Object> map) {
        try {
            return ContractJson.mapper().copy()
                    .enable(SerializationFeature.INDENT_OUTPUT)
                    .writeValueAsString(map);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("could not render release diff report", error);
        }
    }
}
