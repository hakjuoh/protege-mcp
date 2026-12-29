package io.github.hakjuoh.protege_mcp.core.crate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateDocument;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/**
 * Unified, project-policy-independent RO-Crate authoring, management, OWL bridging, preview,
 * atomic persistence, and archive packaging service backing {@code manage_crate}.
 *
 * <p>Supports both:
 * <ul>
 *   <li><b>Scenario A</b>: packaging OWL ontologies (with optional policy, bound modules, QC
 *       provenance, and RDFC-1.0 fingerprints) for general FAIR repositories and tools.</li>
 *   <li><b>Scenario B</b>: composing and iteratively managing domain/profile-specific RO-Crates
 *       (workflows, ISA/ARC, TRE/Five Safes, imaging, archives, etc.) with custom {@code @context},
 *       arbitrary profiles, non-{@code ./} roots, open {@code @graph} entities, nested directory
 *       {@code Dataset} trees, per-file role metadata, OWL vocabulary binding, and ABox/SPARQL
 *       projection — with or without {@code .protege-mcp/project.yaml}.</li>
 * </ul>
 */
public final class RoCrateManager {

    private static final int MAX_RECURSIVE_ATTACH_FILES = 2_000;

    private RoCrateManager() {
    }

    /** Profile declaration input for root {@code conformsTo} and contextual {@code Profile} entity. */
    public record ProfileSpec(
            String id,
            String name,
            String version,
            String description,
            List<String> types) {
    }

    /** File or nested directory Dataset attachment specification with per-entity role metadata. */
    public record AttachPathSpec(
            String path,
            List<String> types,
            String name,
            String description,
            String encodingFormat,
            String additionalType,
            String about,
            String conformsTo,
            Map<String, Object> properties,
            boolean recursive,
            boolean includeInHasPart,
            String parentDatasetId) {
    }

    /** Complete, immutable request for {@link #execute}. */
    public record Request(
            Path crateRoot,
            String mode,
            RoCrateVersion version,
            String rootId,
            List<String> rootTypes,
            String createdAt,
            List<Object> addContexts,
            List<String> removeContexts,
            List<ProfileSpec> profiles,
            boolean replaceProfiles,
            boolean hasMainEntity,
            String mainEntity,
            Map<String, Object> rootProperties,
            List<Map<String, Object>> upsertEntities,
            boolean mergeEntities,
            List<String> removeEntities,
            boolean pruneReferences,
            List<AttachPathSpec> attachPaths,
            RoCrateOntologyBridge.VocabularyBindingOptions vocabularyBinding,
            boolean applyOntologyOverlay,
            String ontologyProfileMode,
            String ontologyRootArtifact,
            boolean ontologySetMainEntity,
            ProjectCrateGenerator.DescriptionOverrides ontologyDescriptions,
            CrateMetadataMapping.PolicyFallback ontologyMetadataOverrides,
            List<ProjectCrateGenerator.BoundOntology> boundOntologies,
            RoCrateOntologyBridge.AboxProjectionOptions aboxProjection,
            boolean write,
            boolean writePreview,
            String archivePath,
            String archiveFormat) {
    }

    /** Result of executing {@link #execute}. */
    public record Outcome(
            RoCrateDocument document,
            String previewHtml,
            RoCrateValidator.Report validation,
            int attachedCount,
            Map<String, String> boundPrefixes,
            Map<String, String> boundTerms,
            int projectedEntityCount,
            List<String> projectedEntityIds,
            boolean projectionTruncated,
            String snapshotHash,
            String qcStatus,
            List<ProjectCrateGenerator.MetadataGap> metadataGaps,
            boolean wrote,
            List<Path> writtenPaths,
            RoCrateArchivePackager.ArchiveResult archive,
            Map<String, Object> archivePreview) {

        public Map<String, Object> toMap(Path crateRoot) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("valid", validation.valid());
            out.put("ro_crate_version", document.version().version());
            out.put("root_id", document.rootId());
            out.put("detached", document.isDetached());
            out.put("crate_root", crateRoot.toAbsolutePath().normalize().toString());
            out.put("metadata_path", crateRoot.toAbsolutePath().normalize()
                    .resolve(document.version().metadataFile()).toString());
            out.put("profiles", document.declaredProfiles());
            out.put("entity_count", document.entityCount());
            out.put("attached_count", attachedCount);
            out.put("metadata", document.toMap());
            if (!boundPrefixes.isEmpty()) {
                out.put("bound_prefixes", boundPrefixes);
            }
            if (!boundTerms.isEmpty()) {
                out.put("bound_terms", boundTerms);
            }
            if (projectedEntityCount > 0) {
                out.put("projected_entity_count", projectedEntityCount);
                out.put("projected_entity_ids", projectedEntityIds);
                out.put("projection_truncated", projectionTruncated);
            }
            if (snapshotHash != null) {
                out.put("snapshot_hash", snapshotHash);
            }
            if (qcStatus != null) {
                out.put("qc_status", qcStatus);
            }
            if (!metadataGaps.isEmpty()) {
                out.put("metadata_gaps", metadataGaps.stream()
                        .map(ProjectCrateGenerator.MetadataGap::toMap).toList());
            }
            if (!validation.errors().isEmpty()) {
                out.put("validation_issues", validation.errors().stream()
                        .map(RoCrateValidator.Finding::toMap).toList());
            }
            if (!validation.warnings().isEmpty()) {
                out.put("warnings", validation.warnings().stream()
                        .map(RoCrateValidator.Finding::toMap).toList());
            }
            out.put("file_integrity", validation.fileIntegrity().toMap());
            out.put("wrote", wrote);
            if (!writtenPaths.isEmpty()) {
                out.put("written", writtenPaths.stream().map(Path::toString).toList());
            }
            if (archive != null) {
                out.put("archive", archive.toMap());
            } else if (archivePreview != null) {
                out.put("archive_preview", archivePreview);
            }
            return out;
        }
    }

    /**
     * Execute one crate create/update/overlay/projection/preview/persist/package operation.
     * Writes nothing to disk when {@code request.write()} is {@code false}.
     */
    public static Outcome execute(Request request, OWLOntology activeOntology,
            OntologySnapshot ontologySnapshot, ProjectPolicy policy,
            boolean pauseWriteForQcDecision) throws IOException {
        if (request == null || request.crateRoot() == null) {
            throw new IllegalArgumentException("request and crateRoot are required");
        }
        Path rootDir = request.crateRoot().toAbsolutePath().normalize();
        String mode = (request.mode() == null || request.mode().isBlank())
                ? "upsert" : request.mode().trim();
        if (!"upsert".equals(mode) && !"replace".equals(mode)) {
            throw new IllegalArgumentException("mode must be 'upsert' or 'replace' (got '" + mode + "')");
        }
        String effectiveDate = (request.createdAt() == null || request.createdAt().isBlank())
                ? LocalDate.now(ZoneOffset.UTC).toString()
                : request.createdAt().trim();

        // 1. Load existing crate in upsert mode, or create fresh.
        RoCrateDocument doc = null;
        if ("upsert".equals(mode)) {
            RoCrateInspector.LoadedCrate existing = RoCrateInspector.loadOrNull(rootDir);
            if (existing != null) {
                doc = existing.document();
            }
        }
        if (doc == null) {
            RoCrateVersion initialVersion = request.version() != null
                    ? request.version() : RoCrateVersion.V1_2;
            doc = RoCrateDocument.createEmpty(initialVersion, request.rootId(),
                    request.rootTypes(), null, null, effectiveDate);
        } else {
            if (request.version() != null) {
                doc.setVersion(request.version());
            }
            if (request.rootId() != null && !request.rootId().isBlank()) {
                doc.setRootId(request.rootId());
            }
            if (request.rootTypes() != null && !request.rootTypes().isEmpty()) {
                doc.setRootTypes(request.rootTypes());
            }
            if (request.createdAt() != null && !request.createdAt().isBlank()) {
                doc.updateRootProperties(Map.of("datePublished", effectiveDate));
            }
        }

        // 2. Context edits & OWL Vocabulary -> @context binding (bound first so prefixes apply
        //    to overlay, ABox projection, attachments, and caller entities).
        if (request.removeContexts() != null) {
            for (String rm : request.removeContexts()) {
                doc.removeContext(rm);
            }
        }
        if (request.addContexts() != null) {
            for (Object entry : request.addContexts()) {
                doc.addContext(entry);
            }
        }
        Map<String, String> boundPrefixes = Map.of();
        Map<String, String> boundTerms = Map.of();
        if (request.vocabularyBinding() != null) {
            if (activeOntology == null) {
                throw new IllegalArgumentException(
                        "bind_ontology_vocabulary requires an active OWL ontology");
            }
            RoCrateOntologyBridge.VocabularyBindingResult binding =
                    RoCrateOntologyBridge.bindVocabulary(doc, activeOntology,
                            request.vocabularyBinding());
            boundPrefixes = binding.boundPrefixes();
            boundTerms = binding.boundTerms();
        }

        // 3. Profiles
        if (request.replaceProfiles()) {
            doc.clearRootProfiles();
        }
        if (request.profiles() != null) {
            for (ProfileSpec prof : request.profiles()) {
                doc.declareProfile(prof.id(), prof.name(), prof.version(),
                        prof.description(), prof.types());
            }
        }

        // 4. Optional Ontology Project / Release packaging overlay (Scenario A baseline)
        String snapshotHash = null;
        String qcStatus = null;
        List<ProjectCrateGenerator.MetadataGap> metadataGaps = List.of();
        if (request.applyOntologyOverlay()) {
            OntologySnapshot effectiveSnap = ontologySnapshot != null
                    ? ontologySnapshot
                    : (activeOntology != null ? OntologySnapshotFactory.snapshot(activeOntology) : null);
            if (effectiveSnap == null) {
                throw new IllegalArgumentException(
                        "ontology_overlay requires an active OWL ontology");
            }
            String rootArtifact = request.ontologyRootArtifact();
            if ((rootArtifact == null || rootArtifact.isBlank()) && policy != null && policy.loaded()
                    && policy.effective().get("interoperability") instanceof Map<?, ?> interop
                    && interop.get("root_artifact") instanceof String ra && !ra.isBlank()) {
                rootArtifact = ra;
            }
            FileDigest rootDigest = null;
            if (rootArtifact != null && !rootArtifact.isBlank()) {
                String rel = RoCrateValidator.normalizeLocalRelativePath(rootArtifact);
                if (rel != null) {
                    Path p = rootDir.resolve(rel).normalize();
                    if (p.startsWith(rootDir) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                        rootDigest = FileDigest.compute(p);
                    }
                }
            }
            RoCrateOntologyBridge.OverlayOptions overlayOpts =
                    new RoCrateOntologyBridge.OverlayOptions(
                            null,
                            rootArtifact,
                            effectiveDate,
                            request.ontologyProfileMode(),
                            request.ontologySetMainEntity(),
                            request.ontologyDescriptions(),
                            request.ontologyMetadataOverrides(),
                            request.boundOntologies(),
                            rootDigest);
            RoCrateOntologyBridge.OverlayResult overlayRes =
                    RoCrateOntologyBridge.applyOntologyOverlay(doc, effectiveSnap, overlayOpts, policy);
            snapshotHash = overlayRes.snapshotHash();
            qcStatus = overlayRes.qcStatus();
            metadataGaps = overlayRes.metadataGaps();
        }

        // 5. Optional OWL ABox / SPARQL CONSTRUCT -> @graph projection (runs before caller
        //    upsert_entities so explicit caller multi-@type and properties always take precedence).
        int projectedCount = 0;
        List<String> projectedIds = List.of();
        boolean projectionTruncated = false;
        if (request.aboxProjection() != null) {
            if (activeOntology == null) {
                throw new IllegalArgumentException("project_abox requires an active OWL ontology");
            }
            RoCrateOntologyBridge.AboxProjectionResult proj =
                    RoCrateOntologyBridge.projectAbox(doc, activeOntology, request.aboxProjection());
            projectedCount = proj.projectedEntityCount();
            projectedIds = proj.projectedEntityIds();
            projectionTruncated = proj.truncated();
        }

        // 6. Open @graph entity CRUD (explicit caller edits win over overlay & ABox projection)
        if (request.removeEntities() != null) {
            for (String id : request.removeEntities()) {
                doc.removeEntity(id, request.pruneReferences());
            }
        }
        if (request.upsertEntities() != null) {
            for (Map<String, Object> entity : request.upsertEntities()) {
                doc.upsertEntity(entity, request.mergeEntities());
            }
        }

        // 7. Attach local files & nested directory Dataset trees (with role metadata & SHA-256;
        //    preserves any multi-@type already authored on matching @ids).
        int attachedCount = 0;
        if (request.attachPaths() != null && !request.attachPaths().isEmpty()) {
            attachedCount = attachPaths(doc, rootDir, request.attachPaths());
        }

        // 8. Explicit caller root properties & mainEntity (always take final precedence over overlay)
        if (request.rootProperties() != null && !request.rootProperties().isEmpty()) {
            doc.updateRootProperties(request.rootProperties());
        }
        if (request.hasMainEntity()) {
            doc.setMainEntity(request.mainEntity());
        }

        // 10. Universal HTML preview + preview contextual entity
        String previewHtml = RoCratePreview.renderDocument(doc);
        if (request.writePreview()) {
            Map<String, Object> previewEntity = new LinkedHashMap<>();
            previewEntity.put("@id", ProjectCrateGenerator.PREVIEW_FILE);
            previewEntity.put("@type", "CreativeWork");
            previewEntity.put("name", ProjectCrateGenerator.PREVIEW_FILE);
            previewEntity.put("about", RoCrateDocument.ref(doc.rootId()));
            previewEntity.put("encodingFormat", "text/html");
            previewEntity.put("contentSize",
                    Long.toString(previewHtml.getBytes(StandardCharsets.UTF_8).length));
            doc.upsertEntity(previewEntity, true);
        }

        // 11. Self-validate (base spec + file integrity when root exists)
        boolean checkFiles = Files.isDirectory(rootDir, LinkOption.NOFOLLOW_LINKS);
        RoCrateValidator.Report validation = RoCrateValidator.validate(doc,
                new RoCrateValidator.Options(doc.version(), checkFiles ? rootDir : null, null,
                        checkFiles, null, null, 50));

        // 12. Optional persistence & archive packaging
        boolean wrote = false;
        List<Path> writtenPaths = List.of();
        RoCrateArchivePackager.ArchiveResult archiveResult = null;
        Map<String, Object> archivePreview = null;

        String archiveFormat = request.archivePath() != null && !request.archivePath().isBlank()
                ? RoCrateArchivePackager.normalizeFormat(request.archiveFormat()) : null;
        Path archiveTarget = request.archivePath() != null && !request.archivePath().isBlank()
                ? RoCrateArchivePackager.resolveArchivePath(rootDir, request.archivePath()) : null;

        if (request.write() && !pauseWriteForQcDecision) {
            if (!validation.valid()) {
                throw new IOException("refusing to write invalid RO-Crate: "
                        + validation.errors().stream().map(RoCrateValidator.Finding::message).toList());
            }
            Path metadataPath = rootDir.resolve(doc.version().metadataFile());
            writtenPaths = writeAtomic(metadataPath, doc.toJson(),
                    request.writePreview() ? previewHtml : null);
            wrote = true;
            if (archiveTarget != null) {
                archiveResult = RoCrateArchivePackager.writeArchive(
                        doc, request.writePreview() ? previewHtml : null,
                        rootDir, archiveTarget, archiveFormat);
            }
        } else if (archiveTarget != null) {
            archivePreview = Map.of("path", archiveTarget.toString(), "format", archiveFormat);
        }

        return new Outcome(doc, previewHtml, validation, attachedCount, boundPrefixes, boundTerms,
                projectedCount, projectedIds, projectionTruncated, snapshotHash, qcStatus,
                metadataGaps, wrote, writtenPaths, archiveResult, archivePreview);
    }

    private static int attachPaths(RoCrateDocument doc, Path rootDir, List<AttachPathSpec> specs)
            throws IOException {
        int count = 0;
        Set<String> seen = new LinkedHashSet<>();
        for (AttachPathSpec spec : specs) {
            if (spec == null || spec.path() == null || spec.path().isBlank()) {
                continue;
            }
            String rawPath = spec.path().trim();
            // Remote URI data entity support (e.g. WorkflowHub remote workflow or DataDownload)
            if (RoCrateDocument.isRemoteOrAbsoluteIri(rawPath)) {
                List<String> types = mergeExistingTypes(doc, rawPath,
                        spec.types() != null && !spec.types().isEmpty()
                                ? spec.types() : List.of("File"));
                Map<String, Object> entity = buildDataEntityMap(rawPath, types,
                        spec, null, null, null);
                doc.upsertEntity(entity, true);
                if (spec.includeInHasPart()) {
                    doc.addHasPart(spec.parentDatasetId(), rawPath);
                }
                count++;
                continue;
            }
            String rel = RoCrateValidator.normalizeLocalRelativePath(rawPath);
            if (rel == null) {
                throw new IOException("attach path is not a crate-relative path: " + rawPath);
            }
            String cleanRel = rel.endsWith("/") ? rel.substring(0, rel.length() - 1) : rel;
            Path target = rootDir.resolve(cleanRel).normalize();
            if (!target.startsWith(rootDir)) {
                throw new IOException("attach path escapes crate root: " + rawPath);
            }
            if (Files.isSymbolicLink(target)) {
                throw new IOException("refusing to attach symlink: " + rawPath);
            }
            if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
                String dirId = cleanRel + "/";
                List<String> dirTypes = mergeExistingTypes(doc, dirId,
                        (spec.types() != null && !spec.types().isEmpty())
                                ? spec.types() : List.of("Dataset"));
                Map<String, Object> dirEntity = buildDataEntityMap(dirId, dirTypes, spec, null, null, null);
                doc.upsertEntity(dirEntity, true);
                if (spec.includeInHasPart()) {
                    doc.addHasPart(spec.parentDatasetId(), dirId);
                }
                if (seen.add(dirId)) {
                    count++;
                }
                if (spec.recursive()) {
                    count += attachDirectoryTree(doc, rootDir, target, dirId, seen);
                }
            } else if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                FileDigest digest = FileDigest.compute(target);
                List<String> fileTypes = mergeExistingTypes(doc, cleanRel,
                        (spec.types() != null && !spec.types().isEmpty())
                                ? spec.types() : List.of("File"));
                String media = spec.encodingFormat() != null && !spec.encodingFormat().isBlank()
                        ? spec.encodingFormat()
                        : ProjectCrateGenerator.defaultMediaType(cleanRel);
                Map<String, Object> fileEntity = buildDataEntityMap(cleanRel, fileTypes, spec,
                        media != null ? media : "application/octet-stream", digest,
                        ensureDigestKey(doc));
                doc.upsertEntity(fileEntity, true);
                if (spec.includeInHasPart()) {
                    doc.addHasPart(spec.parentDatasetId(), cleanRel);
                }
                if (seen.add(cleanRel)) {
                    count++;
                }
            } else {
                throw new IOException("attached path does not exist under crate root: " + rawPath);
            }
        }
        return count;
    }

    private static int attachDirectoryTree(RoCrateDocument doc, Path rootDir, Path dir,
            String dirEntityId, Set<String> seen) throws IOException {
        int added = 0;
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> children = walk.filter(p -> !p.equals(dir)).sorted().toList();
            for (Path child : children) {
                if (seen.size() >= MAX_RECURSIVE_ATTACH_FILES) {
                    throw new IOException("recursive attach exceeded maximum of "
                            + MAX_RECURSIVE_ATTACH_FILES + " entries");
                }
                if (Files.isSymbolicLink(child)) {
                    continue;
                }
                String childRel = rootDir.relativize(child).toString().replace('\\', '/');
                Path parentPath = child.getParent();
                String parentId = parentPath.equals(dir) ? dirEntityId
                        : rootDir.relativize(parentPath).toString().replace('\\', '/') + "/";
                if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                    String subId = childRel + "/";
                    List<String> subTypes = mergeExistingTypes(doc, subId, List.of("Dataset"));
                    Map<String, Object> subEntity = new LinkedHashMap<>();
                    subEntity.put("@id", subId);
                    subEntity.put("@type", subTypes.size() == 1 ? subTypes.get(0) : subTypes);
                    subEntity.put("name", child.getFileName().toString());
                    doc.upsertEntity(subEntity, true);
                    doc.addHasPart(parentId, subId);
                    if (seen.add(subId)) {
                        added++;
                    }
                } else if (Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) {
                    String fn = child.getFileName().toString();
                    if ("ro-crate-metadata.json".equals(fn) || "ro-crate-metadata.jsonld".equals(fn)
                            || ProjectCrateGenerator.PREVIEW_FILE.equals(fn)) {
                        continue;
                    }
                    FileDigest digest = FileDigest.compute(child);
                    String media = ProjectCrateGenerator.defaultMediaType(childRel);
                    List<String> fileTypes = mergeExistingTypes(doc, childRel, List.of("File"));
                    Map<String, Object> fileEntity = new LinkedHashMap<>();
                    fileEntity.put("@id", childRel);
                    fileEntity.put("@type", fileTypes.size() == 1 ? fileTypes.get(0) : fileTypes);
                    fileEntity.put("name", fn);
                    fileEntity.put("encodingFormat",
                            media != null ? media : "application/octet-stream");
                    fileEntity.put("contentSize", Long.toString(digest.bytes()));
                    fileEntity.put(ensureDigestKey(doc), stripSha256Prefix(digest.sha256()));
                    doc.upsertEntity(fileEntity, true);
                    doc.addHasPart(parentId, childRel);
                    if (seen.add(childRel)) {
                        added++;
                    }
                }
            }
        }
        return added;
    }

    private static List<String> mergeExistingTypes(RoCrateDocument doc, String id,
            List<String> addedTypes) {
        Set<String> merged = new LinkedHashSet<>();
        Map<String, Object> existing = doc.entity(id);
        if (existing != null) {
            merged.addAll(RoCrateDocument.typesOf(existing));
        }
        if (addedTypes != null) {
            merged.addAll(addedTypes);
        }
        return List.copyOf(merged);
    }

    private static String ensureDigestKey(RoCrateDocument doc) {
        if (doc.inlineTermDefinitions().containsKey("sha256")) {
            return "sha256";
        }
        if (doc.inlinePrefixBindings().containsKey(RoCrateOntologyExtension.WFRUN_PREFIX)) {
            return RoCrateOntologyExtension.SHA256_KEY;
        }
        doc.addContext(Map.of(RoCrateOntologyExtension.WFRUN_PREFIX,
                RoCrateOntologyExtension.WFRUN_NAMESPACE));
        return RoCrateOntologyExtension.SHA256_KEY;
    }

    private static Map<String, Object> buildDataEntityMap(String id, List<String> types,
            AttachPathSpec spec, String mediaType, FileDigest digest, String digestKey) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", id);
        entity.put("@type", types.size() == 1 ? types.get(0) : List.copyOf(types));
        if (spec.name() != null && !spec.name().isBlank()) {
            entity.put("name", spec.name().trim());
        } else {
            entity.put("name", id);
        }
        if (spec.description() != null && !spec.description().isBlank()) {
            entity.put("description", spec.description().trim());
        }
        if (mediaType != null && !mediaType.isBlank()) {
            entity.put("encodingFormat", mediaType);
        } else if (spec.encodingFormat() != null && !spec.encodingFormat().isBlank()) {
            entity.put("encodingFormat", spec.encodingFormat().trim());
        }
        if (spec.additionalType() != null && !spec.additionalType().isBlank()) {
            entity.put("additionalType", spec.additionalType().trim());
        }
        if (spec.about() != null && !spec.about().isBlank()) {
            entity.put("about", RoCrateDocument.ref(spec.about().trim()));
        }
        if (spec.conformsTo() != null && !spec.conformsTo().isBlank()) {
            entity.put("conformsTo", RoCrateDocument.ref(spec.conformsTo().trim()));
        }
        if (digest != null) {
            entity.put("contentSize", Long.toString(digest.bytes()));
            entity.put(digestKey != null ? digestKey : RoCrateOntologyExtension.SHA256_KEY,
                    stripSha256Prefix(digest.sha256()));
        }
        if (spec.properties() != null) {
            for (Map.Entry<String, Object> kv : spec.properties().entrySet()) {
                if (!"@id".equals(kv.getKey()) && kv.getValue() != null) {
                    entity.put(kv.getKey(), kv.getValue());
                }
            }
        }
        return entity;
    }

    private static List<Path> writeAtomic(Path metadataPath, String metadataJson,
            String previewHtml) throws IOException {
        Path parent = metadataPath.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        rejectUnsafeTarget(metadataPath);
        Path previewPath = previewHtml == null ? null
                : (parent == null ? Path.of(ProjectCrateGenerator.PREVIEW_FILE)
                        : parent.resolve(ProjectCrateGenerator.PREVIEW_FILE));
        if (previewPath != null) {
            rejectUnsafeTarget(previewPath);
        }

        Path metaTmp = null;
        Path prevTmp = null;
        Path metaBackup = null;
        boolean metaReplaced = false;
        boolean metaExisted = Files.isRegularFile(metadataPath, LinkOption.NOFOLLOW_LINKS);
        try {
            metaTmp = stage(metadataPath, metadataJson);
            if (previewPath != null) {
                prevTmp = stage(previewPath, previewHtml);
            }
            if (metaExisted) {
                metaBackup = Files.createTempFile(parent, "ro-crate-meta.bak.", ".tmp");
                Files.copy(metadataPath, metaBackup, StandardCopyOption.REPLACE_EXISTING);
            }
            moveAtomically(metaTmp, metadataPath);
            metaTmp = null;
            metaReplaced = true;
            if (previewPath != null && prevTmp != null) {
                moveAtomically(prevTmp, previewPath);
                prevTmp = null;
                return List.of(metadataPath, previewPath);
            }
            return List.of(metadataPath);
        } catch (IOException | RuntimeException failure) {
            if (metaReplaced) {
                if (metaBackup != null) {
                    try {
                        moveAtomically(metaBackup, metadataPath);
                        metaBackup = null;
                    } catch (IOException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                    }
                } else {
                    deleteQuietly(metadataPath);
                }
            }
            throw failure;
        } finally {
            deleteQuietly(metaTmp);
            deleteQuietly(prevTmp);
            deleteQuietly(metaBackup);
        }
    }

    private static void rejectUnsafeTarget(Path target) throws IOException {
        if (Files.isSymbolicLink(target) || Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("refusing to write RO-Crate file through symlink or directory: "
                    + target);
        }
        Path parent = target.getParent();
        if (parent != null && Files.isSymbolicLink(parent)) {
            throw new IOException("refusing to write RO-Crate into symlink directory: " + parent);
        }
    }

    private static Path stage(Path target, String content) throws IOException {
        Path parent = target.getParent();
        Path temp = parent == null
                ? Files.createTempFile("ro-crate.", ".tmp")
                : Files.createTempFile(parent, target.getFileName().toString() + ".", ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        return temp;
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException unsupported) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
            }
        }
    }

    private static String stripSha256Prefix(String digest) {
        return digest.startsWith("sha256:") ? digest.substring(7) : digest;
    }
}
