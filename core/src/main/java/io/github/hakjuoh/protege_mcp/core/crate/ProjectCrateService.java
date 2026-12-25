package io.github.hakjuoh.protege_mcp.core.crate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateProjectProfileValidator;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateValidationResult;

/**
 * Shared on-demand project-crate generation over a loaded ontology plus an optional
 * policy. Used by both the plugin tool and the headless CLI so preview/write/drift
 * behavior is identical. Writes are explicit: {@link #generate} never touches disk,
 * {@link #write} persists only after a successful self-validation.
 */
public final class ProjectCrateService {

    private ProjectCrateService() {
    }

    /** Outcome of a generation: the crate, its validation, and drift against any on-disk crate. */
    public record Generation(
            ProjectCrateGenerator.GeneratedCrate crate,
            RoCrateValidationResult validation,
            CrateDrift.DriftReport drift,
            boolean optIn) {

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("valid", validation.valid());
            out.put("opt_in", optIn);
            out.put("qc_status", crate.qcStatus());
            out.put("snapshot_hash", crate.snapshotHash());
            out.put("metadata", crate.metadata());
            out.put("drift", drift.toMap());
            if (!crate.metadataGaps().isEmpty()) {
                out.put("metadata_gaps", crate.metadataGaps().stream()
                        .map(ProjectCrateGenerator.MetadataGap::toMap).toList());
            }
            // Non-blocking license signal: the RO-Crate specs make root license
            // SHOULD-level, but stricter external validators require it, so surface the
            // structured warning without gating generation or write.
            List<Map<String, Object>> warnings = CrateWarnings.forCrate(crate);
            if (!warnings.isEmpty()) {
                out.put("warnings", warnings);
            }
            if (!validation.valid()) {
                out.put("validation_issues", validation.issues().stream()
                        .map(issue -> Map.of("code", issue.code(), "path", issue.path(),
                                "message", issue.message()))
                        .toList());
            }
            return out;
        }
    }

    public static Generation generate(OWLOntology ontology, ProjectQcReport qc,
            ProjectPolicy policy, String projectId, String rootArtifact, String rootMediaType,
            String datePublished, Path metadataPath) throws IOException {
        return generate(ontology, qc, policy, projectId, rootArtifact, rootMediaType,
                datePublished, metadataPath, Map.of());
    }

    public static Generation generate(OWLOntology ontology, ProjectQcReport qc,
            ProjectPolicy policy, String projectId, String rootArtifact, String rootMediaType,
            String datePublished, Path metadataPath,
            Map<String, byte[]> artifactBytesByPath) throws IOException {
        if (ontology == null) {
            throw new IllegalArgumentException("ontology must not be null");
        }
        return generate(OntologySnapshotFactory.snapshot(ontology, qc), policy, projectId,
                rootArtifact, rootMediaType, datePublished, metadataPath, artifactBytesByPath);
    }

    public static Generation generate(OntologySnapshot snapshot, ProjectPolicy policy,
            String projectId, String rootArtifact, String rootMediaType,
            String datePublished, Path metadataPath,
            Map<String, byte[]> artifactBytesByPath,
            List<OntologySnapshot> extraSnapshots) throws IOException {
        return generateWithDescriptions(snapshot, policy, projectId, rootArtifact, rootMediaType,
                datePublished, metadataPath, toDigests(artifactBytesByPath), extraSnapshots,
                ProjectCrateGenerator.DescriptionOverrides.none());
    }

    public static Generation generate(OntologySnapshot snapshot, ProjectPolicy policy,
            String projectId, String rootArtifact, String rootMediaType,
            String datePublished, Path metadataPath,
            Map<String, byte[]> artifactBytesByPath) throws IOException {
        return generateWithDescriptions(snapshot, policy, projectId, rootArtifact, rootMediaType,
                datePublished, metadataPath, toDigests(artifactBytesByPath), List.of(),
                ProjectCrateGenerator.DescriptionOverrides.none());
    }

    /**
     * Optional RO-Crate-layer inputs beyond descriptions: non-ontology project files to attach
     * as {@code File} Data Entities and RO-Crate-layer metadata overrides (never mutating
     * ontology or policy files).
     */
    public record GenerationOptions(
            ProjectCrateGenerator.DescriptionOverrides descriptions,
            List<String> attachedFiles,
            CrateMetadataMapping.PolicyFallback metadataOverrides) {

        public GenerationOptions {
            descriptions = descriptions == null
                    ? ProjectCrateGenerator.DescriptionOverrides.none() : descriptions;
            attachedFiles = attachedFiles == null ? List.of() : List.copyOf(attachedFiles);
            metadataOverrides = metadataOverrides == null
                    ? CrateMetadataMapping.PolicyFallback.none() : metadataOverrides;
        }

        public static GenerationOptions ofDescriptions(
                ProjectCrateGenerator.DescriptionOverrides descriptions) {
            return new GenerationOptions(descriptions, List.of(),
                    CrateMetadataMapping.PolicyFallback.none());
        }
    }

    /**
     * Full generation entrypoint supporting streaming {@link FileDigest}s, bound module File
     * entities (no artificial count cap — bounded only by OS file access limits), and
     * RO-Crate-layer description overrides with automatic preservation of previously authored
     * on-disk crate descriptions.
     */
    public static Generation generateWithDescriptions(OntologySnapshot snapshot,
            ProjectPolicy policy, String projectId, String rootArtifact, String rootMediaType,
            String datePublished, Path metadataPath,
            Map<String, FileDigest> artifactDigestsByPath,
            List<OntologySnapshot> extraSnapshots,
            ProjectCrateGenerator.DescriptionOverrides callerOverrides) throws IOException {
        return generateWithOptions(snapshot, policy, projectId, rootArtifact, rootMediaType,
                datePublished, metadataPath, artifactDigestsByPath, extraSnapshots,
                GenerationOptions.ofDescriptions(callerOverrides));
    }

    /**
     * Full generation entrypoint with attached non-ontology project files and optional
     * RO-Crate-layer metadata overrides.
     */
    public static Generation generateWithOptions(OntologySnapshot snapshot,
            ProjectPolicy policy, String projectId, String rootArtifact, String rootMediaType,
            String datePublished, Path metadataPath,
            Map<String, FileDigest> artifactDigestsByPath,
            List<OntologySnapshot> extraSnapshots,
            GenerationOptions genOptions) throws IOException {
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        GenerationOptions resolvedOpts = genOptions == null
                ? GenerationOptions.ofDescriptions(null) : genOptions;
        ProjectCrateGenerator.DescriptionOverrides callerOverrides = resolvedOpts.descriptions();
        String id = policy != null && policy.loaded()
                ? string(policy.effective().get("project_id")) : projectId;
        String artifact = policy != null && policy.loaded()
                ? rootArtifactFromPolicy(policy, rootArtifact) : rootArtifact;
        if (id == null || id.isBlank() || artifact == null || artifact.isBlank()) {
            throw new IllegalArgumentException("project id and root artifact are required");
        }
        String date = datePublished == null || datePublished.isBlank()
                ? LocalDate.now(ZoneOffset.UTC).toString() : datePublished;
        List<String> extraProfiles = policy != null && policy.loaded()
                ? io.github.hakjuoh.protege_mcp.contracts.JsonMaps.rawStrings(
                        map(policy.effective().get("interoperability")).get("additional_profiles"))
                : List.of();
        String format = string(map(map(policy.effective().get("interoperability")).get("metadata"))
                .get("format"));
        io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion version = format == null
                ? io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion.V1_1
                : io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion.fromFormat(format);
        boolean optIn = crateOptIn(policy);
        CrateMetadataMapping.PolicyFallback fallback = CrateMetadataMapping.PolicyFallback.merge(
                policyFallback(policy), resolvedOpts.metadataOverrides());

        Map<String, FileDigest> digests = new LinkedHashMap<>();
        if (artifactDigestsByPath != null) {
            digests.putAll(artifactDigestsByPath);
        }
        FileDigest rootDigest = digests.get(artifact);
        if (rootDigest == null && policy != null && policy.projectRoot() != null
                && isRelativePath(artifact)) {
            rootDigest = computeRelativeDigestOrNull(policy.projectRoot(), artifact);
            if (rootDigest != null) {
                digests.put(artifact, rootDigest);
            }
        }

        List<ProjectCrateGenerator.BoundOntology> boundOntologies = new ArrayList<>();
        List<OntologySnapshot> allExtraSnapshots = new ArrayList<>();
        Set<String> expectedBoundFilePaths = new LinkedHashSet<>();
        if (extraSnapshots != null) {
            for (OntologySnapshot extra : extraSnapshots) {
                if (extra != null) {
                    boundOntologies.add(ProjectCrateGenerator.BoundOntology.snapshotOnly(extra));
                    allExtraSnapshots.add(extra);
                }
            }
        }
        if (policy != null && policy.loaded() && policy.projectRoot() != null) {
            for (String document : boundDocuments(policy, artifact)) {
                Path file = resolveBoundDocument(policy.projectRoot(), document);
                FileDigest digest = FileDigest.compute(file);
                OntologySnapshot boundSnap = loadBoundSnapshot(file, document);
                digests.put(document, digest);
                expectedBoundFilePaths.add(document);
                boundOntologies.add(new ProjectCrateGenerator.BoundOntology(
                        boundSnap, document, ProjectCrateGenerator.defaultMediaType(document),
                        digest.bytes(), digest.sha256()));
                allExtraSnapshots.add(boundSnap);
            }
        }

        List<ProjectCrateGenerator.AttachedFile> attachedFiles = resolveAttachedFiles(
                policy, artifact, expectedBoundFilePaths, resolvedOpts.attachedFiles(), digests);
        for (ProjectCrateGenerator.AttachedFile attached : attachedFiles) {
            expectedBoundFilePaths.add(attached.path());
        }

        Path target = metadataPath != null ? metadataPath
                : policy != null && policy.projectRoot() != null
                        ? policy.projectRoot().resolve(version.metadataFile()) : null;
        Map<String, String> preserved = target != null
                ? CrateDrift.readStoredDescriptions(target) : Map.of();
        ProjectCrateGenerator.DescriptionOverrides effectiveOverrides = callerOverrides == null
                ? new ProjectCrateGenerator.DescriptionOverrides(null, Map.of(), false, preserved)
                : new ProjectCrateGenerator.DescriptionOverrides(
                        callerOverrides.rootDescription(),
                        callerOverrides.moduleDescriptions(),
                        callerOverrides.overrideExisting(),
                        preserved.isEmpty() ? callerOverrides.preservedDescriptions() : preserved);

        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                id, artifact, rootMediaType, date, null, null, null, extraProfiles,
                null, null, version,
                rootDigest == null ? null : rootDigest.bytes(),
                rootDigest == null ? null : rootDigest.sha256(),
                io.github.hakjuoh.protege_mcp.policy.PolicyVersionRange.runtimeVersion());
        ProjectCrateGenerator.GeneratedCrate generated = ProjectCrateGenerator.generateBound(
                snapshot, options, fallback, attachedFiles, boundOntologies, effectiveOverrides);
        RoCrateValidationResult validation = validate(generated);
        CrateDrift.DriftReport drift = target == null
                ? new CrateDrift.DriftReport("missing", null, generated.snapshotHash(), List.of())
                : CrateDrift.checkWithDigests(target, snapshot, digests, allExtraSnapshots,
                        expectedBoundFilePaths, generated.resolvedDescriptions());
        return new Generation(generated, validation, drift, optIn);
    }

    private static Map<String, FileDigest> toDigests(Map<String, byte[]> bytesByPath) {
        if (bytesByPath == null || bytesByPath.isEmpty()) {
            return Map.of();
        }
        Map<String, FileDigest> out = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : bytesByPath.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                out.put(entry.getKey(), FileDigest.ofBytes(entry.getValue()));
            }
        }
        return out;
    }

    /**
     * True for a normalized relative path with at least one segment and no {@code ..}
     * segment, so nested root artifacts such as {@code src/ontology.ttl} are readable
     * while escapes outside the project root are refused.
     */
    private static boolean isRelativePath(String artifact) {
        if (artifact == null || artifact.isBlank() || artifact.contains("\\")
                || artifact.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) {
            return false;
        }
        try {
            Path path = Path.of(artifact);
            if (path.isAbsolute() || path.getNameCount() < 1
                    || !path.normalize().equals(path)) {
                return false;
            }
            for (Path segment : path) {
                if ("..".equals(segment.toString())) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    /** Resolve non-ontology attached files from policy and caller args with strict containment. */
    private static List<ProjectCrateGenerator.AttachedFile> resolveAttachedFiles(
            ProjectPolicy policy, String rootArtifact, Set<String> boundPaths,
            List<String> callerAttached, Map<String, FileDigest> digests) throws IOException {
        Set<String> requested = new LinkedHashSet<>();
        if (policy != null && policy.loaded()) {
            requested.addAll(io.github.hakjuoh.protege_mcp.contracts.JsonMaps.rawStrings(
                    map(policy.effective().get("interoperability")).get("attached_files")));
        }
        if (callerAttached != null) {
            for (String path : callerAttached) {
                if (path != null && !path.isBlank()) {
                    requested.add(path.trim());
                }
            }
        }
        if (requested.isEmpty()) {
            return List.of();
        }
        if (policy == null || policy.projectRoot() == null) {
            throw new IOException("attached_files require a project root");
        }
        Path projectRoot = policy.projectRoot().toAbsolutePath().normalize();
        List<ProjectCrateGenerator.AttachedFile> attached = new ArrayList<>();
        for (String relative : requested) {
            if (relative.equals(rootArtifact) || boundPaths.contains(relative)
                    || ProjectCrateGenerator.PREVIEW_FILE.equals(relative)
                    || "ro-crate-metadata.json".equals(relative)
                    || "ro-crate-metadata.jsonld".equals(relative)) {
                continue;
            }
            if (!isRelativePath(relative)) {
                throw new IOException("attached file is not a project-relative path: " + relative);
            }
            Path file = projectRoot.resolve(relative).normalize();
            if (!file.startsWith(projectRoot)) {
                throw new IOException("attached file escapes the project root: " + relative);
            }
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("attached file is not a regular file: " + relative);
            }
            FileDigest digest = FileDigest.compute(file);
            digests.put(relative, digest);
            String mediaType = ProjectCrateGenerator.defaultMediaType(relative);
            attached.add(new ProjectCrateGenerator.AttachedFile(
                    relative,
                    mediaType != null ? mediaType : "application/octet-stream",
                    digest.sha256(),
                    digest.bytes()));
        }
        return attached;
    }

    /** First documents of {@code workspace.ontologies} bindings, excluding the root artifact. */
    private static List<String> boundDocuments(ProjectPolicy policy, String rootArtifact) {
        List<String> documents = new ArrayList<>();
        if (policy.effective().get("workspace") instanceof Map<?, ?> workspace
                && workspace.get("ontologies") instanceof List<?> rows) {
            for (Object row : rows) {
                if (row instanceof Map<?, ?> binding && binding.get("documents") instanceof List<?> docs
                        && !docs.isEmpty() && docs.get(0) instanceof String first
                        && !first.isBlank() && !first.equals(rootArtifact)
                        && !documents.contains(first)) {
                    documents.add(first);
                }
            }
        }
        return documents;
    }

    /** Resolve a bound document under the project root; refuse absolute or escaping paths. */
    private static Path resolveBoundDocument(Path projectRoot, String document) throws IOException {
        if (!isRelativePath(document)) {
            throw new IOException("workspace.ontologies document is not a project-relative "
                    + "path: " + document);
        }
        Path file = projectRoot.resolve(document).normalize();
        if (!file.startsWith(projectRoot)) {
            throw new IOException("workspace.ontologies document escapes the project root: "
                    + document);
        }
        return file;
    }

    /** Load one bound document (imports inert) and snapshot it; failure is fatal, not dropped. */
    private static OntologySnapshot loadBoundSnapshot(Path file, String document)
            throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("workspace.ontologies document is not a regular file: "
                    + document);
        }
        try {
            org.semanticweb.owlapi.model.OWLOntologyManager manager =
                    io.github.hakjuoh.protege_mcp.core.owl.OwlManagers
                            .createWithoutImportResolution();
            org.semanticweb.owlapi.model.OWLOntology loaded = manager
                    .loadOntologyFromOntologyDocument(
                            new org.semanticweb.owlapi.io.FileDocumentSource(file.toFile()));
            return OntologySnapshotFactory.snapshot(loaded);
        } catch (org.semanticweb.owlapi.model.OWLOntologyCreationException | RuntimeException failure) {
            throw new IOException("failed to load workspace.ontologies document " + document
                    + ": " + failure.getMessage(), failure);
        }
    }

    /** Streaming NOFOLLOW digest of a relative artifact under the project root; null when unavailable. */
    private static FileDigest computeRelativeDigestOrNull(Path projectRoot, String artifact) {
        Path file = projectRoot.resolve(artifact).normalize();
        if (!file.startsWith(projectRoot) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        try {
            return FileDigest.compute(file);
        } catch (IOException unavailable) {
            return null;
        }
    }

    @FunctionalInterface
    interface FileMover {
        void move(Path source, Path target) throws IOException;
    }

    /**
     * Persist a previously generated crate. Refuses when the crate failed
     * self-validation, when either target is a symlink or directory, or when a
     * target escapes its parent directory. Both files are staged as temporary
     * siblings and atomically moved into place; if the second move fails, the
     * first target is restored (or removed if newly created) and no temp files
     * remain.
     */
    public static List<Path> write(Generation generation, Path metadataPath) throws IOException {
        return write(generation, metadataPath, ProjectCrateService::moveIntoPlace);
    }

    static List<Path> write(Generation generation, Path metadataPath, FileMover mover)
            throws IOException {
        if (generation == null || metadataPath == null) {
            throw new IllegalArgumentException("generation and metadata path are required");
        }
        if (!generation.validation().valid()) {
            throw new IOException("refusing to write an invalid crate: "
                    + generation.validation().issues());
        }
        Path parent = metadataPath.getParent();
        Path preview = parent == null
                ? Path.of(ProjectCrateGenerator.PREVIEW_FILE)
                : parent.resolve(ProjectCrateGenerator.PREVIEW_FILE);
        rejectUnsafeTarget(metadataPath);
        rejectUnsafeTarget(preview);
        if (parent != null) {
            Files.createDirectories(parent);
            rejectUnsafeTarget(metadataPath);
            rejectUnsafeTarget(preview);
        }
        Path metadataTemp = null;
        Path previewTemp = null;
        Path metadataBackup = null;
        boolean metadataReplaced = false;
        boolean metadataPreviouslyExisted = Files.isRegularFile(metadataPath,
                LinkOption.NOFOLLOW_LINKS);
        try {
            metadataTemp = stage(metadataPath, generation.crate().metadataJson());
            previewTemp = stage(preview, generation.crate().previewHtml());
            if (metadataPreviouslyExisted) {
                metadataBackup = stageBackup(metadataPath);
            }
            mover.move(metadataTemp, metadataPath);
            metadataTemp = null;
            metadataReplaced = true;
            mover.move(previewTemp, preview);
            previewTemp = null;
            return List.of(metadataPath, preview);
        } catch (IOException | RuntimeException failure) {
            if (metadataReplaced) {
                if (metadataBackup != null) {
                    try {
                        moveIntoPlace(metadataBackup, metadataPath);
                        metadataBackup = null;
                    } catch (IOException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                    }
                } else {
                    deleteQuietly(metadataPath);
                }
            }
            throw failure;
        } finally {
            deleteQuietly(metadataTemp);
            deleteQuietly(previewTemp);
            deleteQuietly(metadataBackup);
        }
    }

    private static void rejectUnsafeTarget(Path target) throws IOException {
        if (target.getFileName() == null) {
            throw new IOException("crate target has no filename: " + target);
        }
        if (Files.isSymbolicLink(target)) {
            throw new IOException("refusing to write crate through a symlink: " + target);
        }
        if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("refusing to overwrite directory with crate file: " + target);
        }
        Path parent = target.getParent();
        if (parent != null) {
            if (Files.isSymbolicLink(parent)) {
                throw new IOException("refusing to write crate through a symlink directory: " + parent);
            }
            if (Files.isDirectory(parent)) {
                Path realParent = parent.toRealPath();
                Path resolved = realParent.resolve(target.getFileName()).normalize();
                if (!resolved.startsWith(realParent)) {
                    throw new IOException("crate target escapes its parent directory: " + target);
                }
            }
        }
    }

    private static Path stage(Path target, String content) throws IOException {
        Path parent = target.getParent();
        Path temp = parent == null
                ? Files.createTempFile(target.getFileName().toString() + ".", ".tmp")
                : Files.createTempFile(parent, target.getFileName().toString() + ".", ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        return temp;
    }

    private static Path stageBackup(Path target) throws IOException {
        Path parent = target.getParent();
        Path backup = parent == null
                ? Files.createTempFile(target.getFileName().toString() + ".bak.", ".tmp")
                : Files.createTempFile(parent, target.getFileName().toString() + ".bak.", ".tmp");
        Files.copy(target, backup, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return backup;
    }

    private static void moveIntoPlace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
            Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                // Best-effort cleanup of a staging file.
            }
        }
    }

    /** Self-validate the generated crate in memory. */
    public static RoCrateValidationResult validate(ProjectCrateGenerator.GeneratedCrate generated)
            throws IOException {
        Path dir = Files.createTempDirectory("protege-mcp-crate-");
        try {
            Path manifest = dir.resolve(generated.version().metadataFile());
            Files.writeString(manifest, generated.metadataJson(), StandardCharsets.UTF_8);
            return RoCrateProjectProfileValidator.validate(manifest, generated.version(),
                    generated.profile());
        } finally {
            Files.deleteIfExists(dir.resolve(generated.version().metadataFile()));
            Files.deleteIfExists(dir);
        }
    }

    public static boolean crateOptIn(ProjectPolicy policy) {
        return policy != null && policy.loaded()
                && policy.effective().get("interoperability") instanceof Map<?, ?> interop
                && Boolean.TRUE.equals(interop.get("ro_crate"));
    }

    private static String rootArtifactFromPolicy(ProjectPolicy policy, String fallback) {
        Object interop = policy.effective().get("interoperability");
        if (interop instanceof Map<?, ?> map && map.get("root_artifact") instanceof String value
                && !value.isBlank()) {
            return value;
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback;
        }
        Object workspace = policy.effective().get("workspace");
        if (workspace instanceof Map<?, ?> map && map.get("ontologies") instanceof List<?> rows) {
            for (Object row : rows) {
                if (row instanceof Map<?, ?> binding && binding.get("documents") instanceof List<?> docs
                        && !docs.isEmpty() && docs.get(0) instanceof String first) {
                    return first;
                }
            }
        }
        return fallback;
    }

    private static CrateMetadataMapping.PolicyFallback policyFallback(ProjectPolicy policy) {
        if (policy == null || !policy.loaded()) {
            return CrateMetadataMapping.PolicyFallback.none();
        }
        Object metadata = map(policy.effective().get("interoperability")).get("metadata");
        return metadata instanceof Map<?, ?> map
                ? CrateMetadataMapping.PolicyFallback.fromMetadataMap(map)
                : CrateMetadataMapping.PolicyFallback.none();
    }

    private static Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }

    private static String string(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }

}
