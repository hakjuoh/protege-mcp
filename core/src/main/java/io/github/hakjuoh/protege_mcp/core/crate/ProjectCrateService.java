package io.github.hakjuoh.protege_mcp.core.crate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
            out.put("snapshot_hash", crate.snapshotHash());
            out.put("metadata", crate.metadata());
            out.put("drift", drift.toMap());
            if (!validation.valid()) {
                out.put("validation_issues", validation.issues().stream()
                        .map(issue -> Map.of("code", issue.code(), "path", issue.path(),
                                "message", issue.message()))
                        .toList());
            }
            return out;
        }
    }

    /**
     * Generate a crate from {@code ontology}. When {@code policy} is supplied, project id,
     * root artifact, additional profiles, and policy fallback metadata come from it;
     * otherwise {@code projectId}/{@code rootArtifact} are required. No disk access except
     * the drift comparison against an existing metadata file.
     */
    public static Generation generate(OWLOntology ontology, ProjectQcReport qc,
            ProjectPolicy policy, String projectId, String rootArtifact, String rootMediaType,
            String datePublished, Path metadataPath) throws IOException {
        if (ontology == null) {
            throw new IllegalArgumentException("ontology must not be null");
        }
        OntologySnapshot snapshot = OntologySnapshotFactory.snapshot(ontology, qc);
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
        CrateMetadataMapping.PolicyFallback fallback = policyFallback(policy);
        ProjectCrateGenerator.Options options = new ProjectCrateGenerator.Options(
                id, artifact, rootMediaType, date, null, null, null, extraProfiles,
                null, null, version);
        ProjectCrateGenerator.GeneratedCrate generated =
                ProjectCrateGenerator.generate(snapshot, options, fallback, List.of());
        Path target = metadataPath != null ? metadataPath
                : policy != null && policy.projectRoot() != null
                        ? policy.projectRoot().resolve(version.metadataFile()) : null;
        RoCrateValidationResult validation = validate(generated);
        CrateDrift.DriftReport drift = target == null
                ? new CrateDrift.DriftReport("missing", null, generated.snapshotHash(), List.of())
                : CrateDrift.check(target, snapshot);
        return new Generation(generated, validation, drift, optIn);
    }

    /** Persist a previously generated crate. Refuses when the crate failed self-validation. */
    public static List<Path> write(Generation generation, Path metadataPath) throws IOException {
        if (generation == null || metadataPath == null) {
            throw new IllegalArgumentException("generation and metadata path are required");
        }
        if (!generation.validation().valid()) {
            throw new IOException("refusing to write an invalid crate: "
                    + generation.validation().issues());
        }
        Path root = metadataPath.getParent();
        if (root != null) {
            Files.createDirectories(root);
        }
        Files.writeString(metadataPath, generation.crate().metadataJson(), StandardCharsets.UTF_8);
        Path preview = metadataPath.getParent() == null
                ? Path.of(ProjectCrateGenerator.PREVIEW_FILE)
                : metadataPath.getParent().resolve(ProjectCrateGenerator.PREVIEW_FILE);
        Files.writeString(preview, generation.crate().previewHtml(), StandardCharsets.UTF_8);
        return List.of(metadataPath, preview);
    }

    /** Self-validate the generated crate in memory. */
    public static RoCrateValidationResult validate(ProjectCrateGenerator.GeneratedCrate generated)
            throws IOException {
        // The validator requires the exact version metadata filename, so validate from a
        // temporary directory using that name rather than a random temp file.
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
        Map<String, Object> values = new LinkedHashMap<>();
        Object metadata = map(policy.effective().get("interoperability")).get("metadata");
        if (metadata instanceof Map<?, ?> map) {
            if (map.get("title") instanceof String t) values.put("title", t);
            if (map.get("description") instanceof String d) values.put("description", d);
            if (map.get("license") instanceof String l) values.put("license", l);
            if (map.get("creator") instanceof String c) values.put("creator", c);
        }
        return new CrateMetadataMapping.PolicyFallback(values);
    }

    private static Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }

    private static String string(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }

}
