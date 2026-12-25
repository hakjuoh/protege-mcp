package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.core.crate.FileDigest;
import io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator;
import io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateService;
import io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceFingerprints;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * On-demand RO-Crate generation from live ontology state: {@code generate_project_crate}
 * previews by default (no writes, no release gate) and reports drift against any on-disk
 * crate; {@code write=true} persists {@code ro-crate-metadata.json} and
 * {@code ro-crate-preview.html} after self-validation. Emission honors the explicit
 * {@code interoperability.ro_crate} opt-in; when it is off, generation is refused.
 *
 * <p>Description authoring via {@code description}/{@code module_descriptions} applies strictly
 * to the RO-Crate layer and never modifies ontology or policy files. QC handling is controlled
 * by {@code qc_mode}: {@code auto} (default) reuses a fresh session QC result matching the
 * current semantic, closure, and policy fingerprints, or pauses with
 * {@code qc_decision_required=true} (without writing) when no fresh QC exists; {@code run}
 * executes strict project QC and caches it; {@code skip} explicitly emits a Pre-QC
 * ({@code pmcp:qcStatus: "not_run"}) crate.
 */
public final class CrateTools {

    private CrateTools() {
    }

    /** Immutable coordinates captured on the EDT; everything else runs off-thread. */
    private record Live(
            OWLOntology active,
            Path document,
            OntologySnapshot snapshot,
            String semanticFingerprint,
            String closureFingerprint) {
    }

    private static Live capture(OWLModelManager mm) {
        OWLOntology active = mm.getActiveOntology();
        File documentFile = SidecarPaths.toFile(
                mm.getOWLOntologyManager().getOntologyDocumentIRI(active));
        OntologySnapshot snapshot = null;
        String semanticFingerprint = null;
        String closureFingerprint = null;
        try {
            snapshot = OntologySnapshotFactory.snapshot(active);
        } catch (RuntimeException unavailable) {
            // Generation falls back to deriving the snapshot from the ontology reference.
        }
        try {
            semanticFingerprint = OntologyFingerprints.compute(active).semanticFingerprint();
            closureFingerprint = WorkspaceFingerprints.closure(active.getImportsClosure());
        } catch (RuntimeException unavailable) {
            // Freshness check fails closed to absent/stale when fingerprints are unavailable.
        }
        return new Live(active, documentFile == null ? null : documentFile.toPath(),
                snapshot, semanticFingerprint, closureFingerprint);
    }

    private static CallToolResult generate(ToolContext ctx, McpSyncServerExchange ex,
            String policyPathArg, String rootArtifactArg, String createdArg, boolean write,
            String descriptionArg, Map<String, String> moduleDescriptions,
            boolean overrideDescriptions, String qcMode, List<String> attachedFiles,
            Map<String, Object> metadataOverridesMap, String archivePathArg,
            String archiveFormatArg) {
        try {
            if (!"auto".equals(qcMode) && !"run".equals(qcMode) && !"skip".equals(qcMode)) {
                return Tools.error("qc_mode must be one of 'auto', 'run', or 'skip' (got '"
                        + qcMode + "').");
            }
            String archiveFormat = archivePathArg != null
                    ? io.github.hakjuoh.protege_mcp.core.crate.RoCrateArchivePackager
                            .normalizeFormat(archiveFormatArg)
                    : null;
            DirectAccessPolicy.Rules rules = policyPathArg != null
                    ? DirectAccessPolicy.resolve(ctx, ex, policyPathArg)
                    : DirectAccessPolicy.resolve(ctx, ex);
            if (write) {
                // Headless/test contexts have no controller; only gate when one exists.
                if (ctx.controller() != null) {
                    CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex,
                            "write project RO-Crate metadata");
                    if (denied != null) {
                        return denied;
                    }
                }
                DirectAccessPolicy.requireCapability(ex, DirectAccessPolicy.PROJECT_WRITE);
            }
            Live live = ctx.access().compute(CrateTools::capture);
            Path policyPath = null;
            if (policyPathArg != null) {
                Object authorized = rules.authorizedPolicyArguments(
                        Map.of("policy_path", policyPathArg)).get("policy_path");
                policyPath = authorized instanceof String text ? Path.of(text)
                        : rules.readPath(policyPathArg);
            }
            ProjectPolicy policy = ProjectPolicyLoader.loadForCrateBootstrap(
                    policyPath, live.document(), null, null, true);
            if (!policy.loaded() || policy.projectRoot() == null) {
                return Tools.error("RO-Crate generation requires a loaded project policy "
                        + "with a project root; load a project policy first.");
            }
            if (!ProjectCrateService.crateOptIn(policy)) {
                return Tools.error("RO-Crate generation is not opted in: set "
                        + "interoperability.ro_crate: true in the project policy first.");
            }
            if (write) {
                if (ctx.controller() != null && ctx.controller().isReadOnly()) {
                    return WriteTools.readOnlyDenied();
                }
                DirectAccessPolicy.requireCapability(ex, DirectAccessPolicy.PROJECT_WRITE);
            }

            OntologySnapshot baseSnapshot = live.snapshot() != null
                    ? live.snapshot() : OntologySnapshotFactory.snapshot(live.active());
            SessionQcCache.Lookup cacheLookup = ctx.sessionQcCache().lookup(
                    policy.projectRoot(), baseSnapshot.ontologyIri(),
                    live.semanticFingerprint(), live.closureFingerprint(), policy.digest());

            OntologySnapshot.QcEvidence qcEvidence = null;
            String qcSource;
            boolean qcDecisionRequired = false;
            switch (qcMode) {
                case "auto" -> {
                    if (cacheLookup.status() == SessionQcCache.Status.FRESH) {
                        qcEvidence = cacheLookup.record().qc();
                        qcSource = "session_cache";
                    } else {
                        qcSource = cacheLookup.status() == SessionQcCache.Status.STALE
                                ? "stale_session_cache" : "none";
                        qcDecisionRequired = true;
                    }
                }
                case "run" -> {
                    SessionQcCache.CachedQcRecord executed =
                            ProjectQcTools.runForCrate(ctx, policy);
                    qcEvidence = executed.qc();
                    qcSource = "executed";
                }
                case "skip" -> qcSource = "skipped";
                default -> throw new IllegalStateException("unexpected qc_mode: " + qcMode);
            }

            OntologySnapshot effectiveSnapshot = qcEvidence != null
                    ? SessionQcCache.withQc(baseSnapshot, qcEvidence) : baseSnapshot;

            String projectId = String.valueOf(policy.effective().get("project_id"));
            Map<String, FileDigest> artifactDigests = new LinkedHashMap<>();
            Path document = live.document();
            if (document != null && Files.isRegularFile(document, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    FileDigest digest = FileDigest.compute(document);
                    String key = rootArtifactArg != null ? rootArtifactArg
                            : document.toAbsolutePath().normalize()
                                    .startsWith(policy.projectRoot().toAbsolutePath().normalize())
                                    ? policy.projectRoot().toAbsolutePath().normalize()
                                            .relativize(document.toAbsolutePath().normalize())
                                            .toString().replace('\\', '/') : null;
                    if (key != null && !key.isBlank()) {
                        artifactDigests.put(key, digest);
                    }
                } catch (IOException unreadable) {
                    // Drift falls back to presence-only when the digest cannot be computed.
                }
            }

            ProjectCrateGenerator.DescriptionOverrides overrides =
                    new ProjectCrateGenerator.DescriptionOverrides(
                            descriptionArg, moduleDescriptions, overrideDescriptions, Map.of());
            ProjectCrateService.GenerationOptions genOptions =
                    new ProjectCrateService.GenerationOptions(
                            overrides,
                            attachedFiles,
                            io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping
                                    .PolicyFallback.fromMetadataMap(metadataOverridesMap));
            ProjectCrateService.Generation generation =
                    ProjectCrateService.generateWithOptions(
                            effectiveSnapshot, policy, projectId, rootArtifactArg, null,
                            createdArg, null, artifactDigests, List.of(), genOptions);

            Map<String, Object> out = generation.toMap();
            out.put("qc_source", qcSource);
            out.put("qc_decision_required", qcDecisionRequired);
            if (qcDecisionRequired) {
                out.put("review_required", true);
                out.put("qc_cache_state", cacheLookup.toStateMap());
                out.put("available_qc_modes", List.of("run", "skip"));
            }
            out.put("wrote", false);
            if (archivePathArg != null) {
                Path archiveTarget = io.github.hakjuoh.protege_mcp.core.crate.RoCrateArchivePackager
                        .resolveArchivePath(policy.projectRoot(), archivePathArg);
                if (write && !qcDecisionRequired) {
                    Path target = policy.projectRoot().resolve(
                            generation.crate().version().metadataFile());
                    List<Path> written = ProjectCrateService.write(generation, target);
                    var archive = io.github.hakjuoh.protege_mcp.core.crate.RoCrateArchivePackager
                            .writeArchive(generation, policy.projectRoot(), archiveTarget,
                                    archiveFormat);
                    out.put("wrote", true);
                    out.put("written", written.stream().map(Path::toString).toList());
                    out.put("archive", archive.toMap());
                } else {
                    out.put("archive_preview", Map.of("path", archiveTarget.toString(),
                            "format", archiveFormat));
                }
            } else if (write && !qcDecisionRequired) {
                Path target = policy.projectRoot().resolve(
                        generation.crate().version().metadataFile());
                List<Path> written = ProjectCrateService.write(generation, target);
                out.put("wrote", true);
                out.put("written", written.stream().map(Path::toString).toList());
            }
            return Tools.ok(out);
        } catch (IOException | RuntimeException e) {
            return Tools.error("crate generation failed: " + e.getMessage());
        }
    }

    private static Map<String, String> parseStringMap(Map<String, Object> args, String key) {
        Object raw = args.get(key);
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(key + " must be an object mapping ontology IRI to description string.");
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String k) || k.isBlank()
                    || !(entry.getValue() instanceof String v)) {
                throw new IllegalArgumentException(key + " entries must map non-blank ontology IRI strings to strings.");
            }
            out.put(k, v);
        }
        return out;
    }

    private static List<String> parseStringList(Map<String, Object> args, String key) {
        Object raw = args.get(key);
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(key + " must be an array of project-relative path strings.");
        }
        List<String> out = new java.util.ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String s) || s.isBlank()) {
                throw new IllegalArgumentException(key + " entries must be non-blank path strings.");
            }
            out.add(s.trim());
        }
        return List.copyOf(out);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseObjectMap(Map<String, Object> args, String key) {
        Object raw = args.get(key);
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(key + " must be a JSON object.");
        }
        return (Map<String, Object>) map;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("generate_project_crate", (ex, req) -> {
            Map<String, Object> a = Tools.args(req);
            boolean write = Tools.optBool(a, "write", false);
            String policyPathArg = Tools.optString(a, "policy_path");
            String rootArtifactArg = Tools.optString(a, "root_artifact");
            String createdArg = Tools.optString(a, "created_at");
            String descriptionArg = Tools.optString(a, "description");
            boolean overrideDescriptions = Tools.optBool(a, "override_descriptions", false);
            String qcMode = Tools.optString(a, "qc_mode");
            if (qcMode == null) {
                qcMode = "auto";
            }
            String archivePathArg = Tools.optString(a, "archive_path");
            String archiveFormatArg = Tools.optString(a, "archive_format");
            final Map<String, String> moduleDescriptions;
            final List<String> attachedFiles;
            final Map<String, Object> metadataOverrides;
            try {
                moduleDescriptions = parseStringMap(a, "module_descriptions");
                attachedFiles = parseStringList(a, "attached_files");
                metadataOverrides = parseObjectMap(a, "metadata");
            } catch (IllegalArgumentException invalid) {
                return Tools.error(invalid.getMessage());
            }
            return generate(ctx, ex, policyPathArg, rootArtifactArg, createdArg, write,
                    descriptionArg, moduleDescriptions, overrideDescriptions, qcMode,
                    attachedFiles, metadataOverrides, archivePathArg, archiveFormatArg);
        });
    }
}
