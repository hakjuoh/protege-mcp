package io.github.hakjuoh.protege_mcp.core.crate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectInteroperability;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateDocument;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateProjectProfile;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateProjectProfileValidator;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateValidationResult;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/**
 * Read-only RO-Crate inspection and multi-layer validation service shared by live, headless,
 * and CLI adapters. Supports directories, standalone metadata JSON/JSONLD files, plain ZIP
 * crates, and RFC 8493 BagIt-ZIP crates.
 */
public final class RoCrateInspector {

    private static final int DEFAULT_ENTITY_LIMIT = 100;
    private static final int MAX_ENTITY_LIMIT = 1_000;

    private RoCrateInspector() {
    }

    /** Loaded RO-Crate source coordinates alongside the parsed document. */
    public record LoadedCrate(
            String sourceType,
            Path crateRootDir,
            Path metadataPath,
            Set<String> archiveEntries,
            RoCrateDocument document,
            Boolean bagitVerified,
            List<String> bagitIssues) {

        public LoadedCrate(String sourceType, Path crateRootDir, Path metadataPath,
                Set<String> archiveEntries, RoCrateDocument document) {
            this(sourceType, crateRootDir, metadataPath, archiveEntries, document, null, List.of());
        }
    }

    /** Options for {@link #inspect}. */
    public record InspectOptions(
            boolean includeGraph,
            List<String> entityIds,
            String entityType,
            int limit) {

        public InspectOptions {
            entityIds = entityIds == null ? List.of() : List.copyOf(entityIds);
            if (limit <= 0) {
                limit = DEFAULT_ENTITY_LIMIT;
            }
            if (limit > MAX_ENTITY_LIMIT) {
                limit = MAX_ENTITY_LIMIT;
            }
        }

        public static InspectOptions summary() {
            return new InspectOptions(false, List.of(), null, DEFAULT_ENTITY_LIMIT);
        }
    }

    /** Options for {@link #validate}. */
    public record ValidateOptions(
            RoCrateVersion expectedVersion,
            boolean strictFiles,
            String shaclShapesText,
            String shaclShapesPath,
            boolean checkOntologyTerms,
            boolean includeOntologyImports,
            boolean checkProjectProfile,
            int limit) {

        public ValidateOptions {
            if (limit <= 0) {
                limit = 50;
            }
        }
    }

    /**
     * Resolve and load a RO-Crate from a directory, metadata JSON/JSONLD file, {@code .zip},
     * or BagIt {@code .zip}. Returns {@code null} when a directory has no metadata file yet.
     */
    public static LoadedCrate loadOrNull(Path cratePath) throws IOException {
        if (cratePath == null) {
            throw new IllegalArgumentException("cratePath must not be null");
        }
        Path normalized = cratePath.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized)) {
            throw new IOException("crate_path must not be a symbolic link: " + cratePath);
        }
        if (!Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        if (Files.isDirectory(normalized, LinkOption.NOFOLLOW_LINKS)) {
            Path json = normalized.resolve("ro-crate-metadata.json");
            Path jsonld = normalized.resolve("ro-crate-metadata.jsonld");
            Path chosen = Files.isRegularFile(json, LinkOption.NOFOLLOW_LINKS) ? json
                    : (Files.isRegularFile(jsonld, LinkOption.NOFOLLOW_LINKS) ? jsonld : null);
            if (chosen == null) {
                return null;
            }
            return new LoadedCrate("directory", normalized, chosen, null,
                    RoCrateDocument.parse(chosen));
        }
        String name = normalized.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".zip")) {
            RoCrateArchivePackager.ArchiveInspection archive =
                    RoCrateArchivePackager.readArchive(normalized);
            RoCrateDocument doc = RoCrateDocument.parse(archive.metadataBytes());
            return new LoadedCrate(archive.sourceType(), null, normalized,
                    archive.payloadEntries(), doc, archive.bagitVerified(), archive.bagitIssues());
        }
        Path parent = normalized.getParent();
        return new LoadedCrate("metadata_file", parent, normalized, null,
                RoCrateDocument.parse(normalized));
    }

    /** Inspect a RO-Crate and return a structured, bounded summary map. */
    public static Map<String, Object> inspect(Path cratePath, InspectOptions options,
            OWLOntology activeOntology) throws IOException {
        InspectOptions opts = options == null ? InspectOptions.summary() : options;
        LoadedCrate loaded = loadOrNull(cratePath);
        Map<String, Object> out = new LinkedHashMap<>();
        if (loaded == null) {
            out.put("found", false);
            out.put("source_type", "missing");
            out.put("crate_path", cratePath.toAbsolutePath().normalize().toString());
            out.put("entity_count", 0);
            out.put("warnings", List.of());
            return out;
        }
        RoCrateDocument doc = loaded.document();
        Map<String, Object> root = doc.root() != null ? doc.root() : Map.of();

        out.put("found", true);
        out.put("source_type", loaded.sourceType());
        out.put("crate_path", cratePath.toAbsolutePath().normalize().toString());
        if (loaded.crateRootDir() != null) {
            out.put("crate_root", loaded.crateRootDir().toString());
        }
        if (loaded.metadataPath() != null) {
            out.put("metadata_path", loaded.metadataPath().toString());
        }
        out.put("ro_crate_version", doc.version().version());
        out.put("root_id", doc.rootId());
        out.put("detached", doc.isDetached());
        out.put("context", doc.contextEntries());

        List<Map<String, Object>> profiles = new ArrayList<>();
        for (String profileId : doc.declaredProfiles()) {
            Map<String, Object> pe = doc.entity(profileId);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", profileId);
            if (pe != null) {
                if (pe.get("name") instanceof String n) row.put("name", n);
                if (pe.get("version") instanceof String v) row.put("version", v);
                row.put("types", RoCrateDocument.typesOf(pe));
            }
            profiles.add(row);
        }
        out.put("profiles", profiles);
        out.put("root", summarizeRoot(root));
        out.put("main_entities", doc.mainEntities());
        out.put("entity_count", doc.entityCount());
        if (!doc.duplicateIds().isEmpty()) {
            out.put("duplicate_id_count", doc.duplicateIds().size());
        }
        if (doc.missingIdCount() > 0) {
            out.put("missing_id_count", doc.missingIdCount());
        }

        Map<String, Integer> typeCounts = new LinkedHashMap<>();
        List<Map<String, Object>> dataEntities = new ArrayList<>();
        List<Map<String, Object>> actions = new ArrayList<>();
        List<Map<String, Object>> ontologies = new ArrayList<>();

        for (Map.Entry<String, Map<String, Object>> entry : doc.entities().entrySet()) {
            String id = entry.getKey();
            Map<String, Object> entity = entry.getValue();
            List<String> types = RoCrateDocument.typesOf(entity);
            for (String t : types) {
                typeCounts.merge(t, 1, Integer::sum);
            }
            if (id.equals(doc.descriptorId()) || id.equals(doc.rootId())) {
                continue;
            }
            if (entity.containsKey(RoCrateOntologyExtension.AXIOM_COUNT_KEY)
                    || RoCrateDocument.refIds(entity.get("conformsTo")).stream()
                            .anyMatch(c -> c.contains("owl2"))) {
                ontologies.add(summarizeOntology(entity));
            }
            if (types.stream().anyMatch(t -> t.endsWith("Action"))) {
                actions.add(summarizeAction(entity));
            }
            if (types.contains("File") || types.contains("Dataset")
                    || types.contains("ComputationalWorkflow")) {
                if (dataEntities.size() < opts.limit()) {
                    dataEntities.add(summarizeDataEntity(id, entity, loaded));
                }
            }
        }
        out.put("entity_type_counts", typeCounts);
        out.put("data_entities", dataEntities);
        out.put("actions", actions);
        if (!ontologies.isEmpty()) {
            out.put("ontologies", ontologies);
        }

        // Filtered or full @graph entities when requested
        if (opts.includeGraph() || !opts.entityIds().isEmpty()
                || (opts.entityType() != null && !opts.entityType().isBlank())) {
            List<Map<String, Object>> matched = new ArrayList<>();
            boolean truncated = false;
            for (Map.Entry<String, Map<String, Object>> entry : doc.entities().entrySet()) {
                if (!opts.entityIds().isEmpty() && !opts.entityIds().contains(entry.getKey())) {
                    continue;
                }
                if (opts.entityType() != null && !opts.entityType().isBlank()
                        && !RoCrateDocument.typesOf(entry.getValue()).contains(opts.entityType())) {
                    continue;
                }
                if (matched.size() >= opts.limit()) {
                    truncated = true;
                    break;
                }
                matched.add(entry.getValue());
            }
            out.put("entities", matched);
            out.put("entities_truncated", truncated);
        }

        // Optional drift check only when the crate actually tracks an ontology snapshot/profile
        // (avoids spurious drift findings on non-ontology RO-Crates such as workflow/archive crates).
        if (activeOntology != null && loaded.metadataPath() != null
                && ("directory".equals(loaded.sourceType())
                        || "metadata_file".equals(loaded.sourceType()))
                && tracksOntologySnapshot(doc)) {
            OntologySnapshot snapshot = OntologySnapshotFactory.snapshot(activeOntology);
            CrateDrift.DriftReport drift = CrateDrift.check(loaded.metadataPath(), snapshot);
            out.put("drift", drift.toMap());
        }

        RoCrateValidator.Report quick = RoCrateValidator.validate(doc, RoCrateValidator.Options.baseOnly());
        out.put("warnings", quick.warnings().stream().map(RoCrateValidator.Finding::toMap).toList());
        return out;
    }

    /** Multi-layer validation backing {@code validate_crate}. */
    public static Map<String, Object> validate(Path cratePath, ValidateOptions options,
            OWLOntology activeOntology, ProjectPolicy policy) throws IOException {
        ValidateOptions opts = options == null
                ? new ValidateOptions(null, true, null, null, false, false, false, 50)
                : options;
        LoadedCrate loaded = loadOrNull(cratePath);
        if (loaded == null) {
            throw new IOException("no RO-Crate metadata found at: " + cratePath);
        }
        RoCrateDocument doc = loaded.document();
        RoCrateValidator.Report report = RoCrateValidator.validate(doc,
                new RoCrateValidator.Options(
                        opts.expectedVersion(),
                        loaded.crateRootDir(),
                        loaded.archiveEntries(),
                        opts.strictFiles(),
                        opts.shaclShapesText(),
                        opts.shaclShapesPath(),
                        opts.limit(),
                        loaded.bagitVerified(),
                        loaded.bagitIssues()));

        RoCrateOntologyBridge.OntologyTermValidationResult ontologyVal =
                opts.checkOntologyTerms() && activeOntology != null
                        ? RoCrateOntologyBridge.validateOntologyTerms(
                                doc, activeOntology, opts.includeOntologyImports())
                        : RoCrateOntologyBridge.OntologyTermValidationResult.notRun();

        Map<String, Object> projectProfileReport = null;
        boolean projectProfileValid = true;
        if (opts.checkProjectProfile() && policy != null && policy.loaded()
                && loaded.metadataPath() != null
                && ("directory".equals(loaded.sourceType())
                        || "metadata_file".equals(loaded.sourceType()))) {
            Map<?, ?> interop = policy.effective().get("interoperability") instanceof Map<?, ?> m
                    ? m : Map.of();
            String projectId = policy.effective().get("project_id") instanceof String s ? s : null;
            String rootArtifact = interop.get("root_artifact") instanceof String s ? s : null;
            String rootOntology = policy.effective().get("root_ontology") instanceof String s ? s : null;
            String profileIri = interop.get("profile") instanceof String s && !s.isBlank()
                    ? s : ProjectInteroperability.PROFILE_IRI;
            List<String> additional = io.github.hakjuoh.protege_mcp.contracts.JsonMaps
                    .rawStrings(interop.get("additional_profiles"));
            if (projectId != null && rootArtifact != null && rootOntology != null) {
                RoCrateProjectProfile profile = new RoCrateProjectProfile(
                        projectId, rootArtifact, rootOntology, profileIri, additional,
                        ProjectInteroperability.OWL2_SPEC);
                RoCrateValidationResult pRes = RoCrateProjectProfileValidator.validate(
                        loaded.metadataPath(), report.version(), profile);
                projectProfileValid = pRes.valid();
                projectProfileReport = new LinkedHashMap<>();
                projectProfileReport.put("ran", true);
                projectProfileReport.put("valid", pRes.valid());
                projectProfileReport.put("issues", pRes.issues().stream()
                        .map(i -> Map.of("code", i.code(), "path", i.path(), "message", i.message()))
                        .toList());
            }
        }

        boolean overallValid = report.valid()
                && (!ontologyVal.ran() || ontologyVal.valid())
                && projectProfileValid;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("valid", overallValid);
        out.put("source_type", loaded.sourceType());
        out.put("crate_path", cratePath.toAbsolutePath().normalize().toString());
        out.put("ro_crate_version", report.version().version());
        out.put("root_id", report.rootId());
        out.put("detached", report.detached());
        out.put("profiles", report.profiles());
        out.put("base_validation", report.toBaseValidationMap());
        out.put("file_integrity", report.fileIntegrity().toMap());
        out.put("shacl_validation", report.shacl().toMap());
        out.put("ontology_validation", ontologyVal.toMap());
        if (projectProfileReport != null) {
            out.put("project_profile_validation", projectProfileReport);
        }
        out.put("warnings", report.warnings().stream().map(RoCrateValidator.Finding::toMap).toList());
        out.put("review_required", !overallValid || !report.warnings().isEmpty());
        return out;
    }

    private static boolean tracksOntologySnapshot(RoCrateDocument doc) {
        for (String profile : doc.declaredProfiles()) {
            if (profile.contains("ontology-project") || profile.contains("ontology-release")) {
                return true;
            }
        }
        for (Map<String, Object> entity : doc.entities().values()) {
            if (entity.containsKey(RoCrateOntologyExtension.SNAPSHOT_HASH_KEY)
                    || entity.containsKey(RoCrateOntologyExtension.AXIOM_COUNT_KEY)) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> summarizeRoot(Map<String, Object> root) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", root.get("@id"));
        out.put("types", RoCrateDocument.typesOf(root));
        for (String key : List.of("name", "description", "datePublished", "version", "license",
                "author", "creator", "publisher", "sourceOrganization",
                "identifier", "additionalType", "url", "keywords")) {
            if (root.containsKey(key)) {
                out.put(key, compactSummaryValue(root.get(key)));
            }
        }
        out.put("has_part_count", RoCrateDocument.refIds(root.get("hasPart")).size());
        out.put("mentions_count", RoCrateDocument.refIds(root.get("mentions")).size());
        return out;
    }

    private static Map<String, Object> summarizeDataEntity(String id, Map<String, Object> entity,
            LoadedCrate loaded) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("types", RoCrateDocument.typesOf(entity));
        String kind;
        boolean exists = false;
        if (RoCrateDocument.isRemoteOrAbsoluteIri(id)) {
            kind = "remote";
            exists = true;
        } else if (id.startsWith("#") || id.startsWith("_:")) {
            kind = "contextual";
            exists = true;
        } else {
            String rel = RoCrateValidator.normalizeLocalRelativePath(id);
            if (loaded.archiveEntries() != null && rel != null) {
                boolean isDir = id.endsWith("/") && RoCrateDocument.typesOf(entity).contains("Dataset");
                kind = isDir ? "directory" : "file";
                exists = isDir
                        ? loaded.archiveEntries().stream().anyMatch(e -> e.startsWith(rel))
                        : loaded.archiveEntries().contains(rel);
            } else if (loaded.crateRootDir() != null && rel != null) {
                String clean = rel.endsWith("/") ? rel.substring(0, rel.length() - 1) : rel;
                Path target = loaded.crateRootDir().resolve(clean).normalize();
                boolean inRoot = target.startsWith(loaded.crateRootDir());
                if (inRoot && Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
                    kind = "directory";
                    exists = true;
                } else if (inRoot && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    kind = "file";
                    exists = true;
                } else {
                    kind = id.endsWith("/") ? "directory" : "file";
                    exists = false;
                }
            } else {
                kind = id.endsWith("/") ? "directory" : "file";
            }
        }
        row.put("kind", kind);
        row.put("exists", exists);
        if (entity.get("encodingFormat") != null) {
            row.put("encoding_format", compactSummaryValue(entity.get("encodingFormat")));
        }
        if (entity.get("contentSize") != null) {
            row.put("content_size", compactSummaryValue(entity.get("contentSize")));
        }
        if (entity.get("name") != null) {
            row.put("name", compactSummaryValue(entity.get("name")));
        }
        if (entity.get("description") != null) {
            row.put("description", compactSummaryValue(entity.get("description")));
        }
        return row;
    }

    /** Flatten arbitrarily nested arrays/objects from external crates into bounded scalar/list summaries. */
    private static Object compactSummaryValue(Object value) {
        if (value == null || value instanceof String || value instanceof Number
                || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            if (map.get("@id") instanceof String id && !id.isBlank()) {
                return id;
            }
            if (map.get("@value") != null) {
                return String.valueOf(map.get("@value"));
            }
            return String.valueOf(map);
        }
        if (value instanceof List<?> list) {
            List<Object> flat = new ArrayList<>();
            flattenSummaryList(list, flat);
            if (flat.isEmpty()) {
                return List.of();
            }
            return flat.size() == 1 ? flat.get(0) : flat;
        }
        return String.valueOf(value);
    }

    private static void flattenSummaryList(List<?> list, List<Object> out) {
        for (Object item : list) {
            if (item == null) {
                continue;
            }
            if (item instanceof List<?> nested) {
                flattenSummaryList(nested, out);
            } else {
                Object compacted = compactSummaryValue(item);
                if (compacted instanceof List<?> nestedFlat) {
                    out.addAll(nestedFlat);
                } else {
                    out.add(compacted);
                }
            }
        }
    }

    private static Map<String, Object> summarizeAction(Map<String, Object> entity) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", entity.get("@id"));
        row.put("types", RoCrateDocument.typesOf(entity));
        if (entity.get("name") != null) row.put("name", entity.get("name"));
        if (entity.get("actionStatus") != null) row.put("action_status", entity.get("actionStatus"));
        if (entity.get("endTime") != null) row.put("end_time", entity.get("endTime"));
        row.put("instrument", RoCrateDocument.refIds(entity.get("instrument")));
        row.put("object", RoCrateDocument.refIds(entity.get("object")));
        row.put("result", RoCrateDocument.refIds(entity.get("result")));
        return row;
    }

    private static Map<String, Object> summarizeOntology(Map<String, Object> entity) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", entity.get("@id"));
        if (entity.get("name") != null) row.put("name", entity.get("name"));
        if (entity.get(RoCrateOntologyExtension.AXIOM_COUNT_KEY) != null) {
            row.put("axiom_count", entity.get(RoCrateOntologyExtension.AXIOM_COUNT_KEY));
        }
        if (entity.get(RoCrateOntologyExtension.LOGICAL_AXIOM_COUNT_KEY) != null) {
            row.put("logical_axiom_count", entity.get(RoCrateOntologyExtension.LOGICAL_AXIOM_COUNT_KEY));
        }
        if (entity.get(RoCrateOntologyExtension.QC_STATUS_KEY) != null) {
            row.put("qc_status", entity.get(RoCrateOntologyExtension.QC_STATUS_KEY));
        }
        return row;
    }
}
