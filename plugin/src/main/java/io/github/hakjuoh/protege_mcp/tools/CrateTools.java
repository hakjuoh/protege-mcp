package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.contracts.api.CrateToolApi;
import io.github.hakjuoh.protege_mcp.core.crate.CrateDrift;
import io.github.hakjuoh.protege_mcp.core.crate.FileDigest;
import io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator;
import io.github.hakjuoh.protege_mcp.core.crate.RoCrateInspector;
import io.github.hakjuoh.protege_mcp.core.crate.RoCrateManager;
import io.github.hakjuoh.protege_mcp.core.crate.RoCrateToolArgs;
import io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceFingerprints;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * General-purpose RO-Crate inspection, authoring/packaging, and validation tools:
 * {@code inspect_crate}, {@code manage_crate}, and {@code validate_crate}.
 *
 * <p>Works independently of {@code .protege-mcp/project.yaml} for arbitrary RO-Crate profiles
 * (workflows, ISA/ARC, TRE/Five Safes, imaging, archives, etc.) while seamlessly integrating
 * with the live active OWL ontology (vocabulary binding, ontology packaging overlay, ABox/SPARQL
 * projection, and ontology term validation) and optional project policies.
 */
public final class CrateTools implements CrateToolApi {

    private final ToolContext ctx;

    CrateTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new CrateTools(ctx));
    }

    @Override
    public InspectCrateOutput inspectCrate(InspectCrateInput input) {
        Map<String, Object> args = rawOrMapped(input);
        return Tools.unwrap(inspect(ctx, ToolRegistry.currentExchange(), args), InspectCrateOutput.class);
    }

    @Override
    public ManageCrateOutput manageCrate(ManageCrateInput input) {
        Map<String, Object> args = rawOrMapped(input);
        return Tools.unwrap(manage(ctx, ToolRegistry.currentExchange(), args), ManageCrateOutput.class);
    }

    @Override
    public ValidateCrateOutput validateCrate(ValidateCrateInput input) {
        Map<String, Object> args = rawOrMapped(input);
        return Tools.unwrap(validate(ctx, ToolRegistry.currentExchange(), args), ValidateCrateOutput.class);
    }

    private static Map<String, Object> rawOrMapped(Object input) {
        Map<String, Object> raw = ToolRegistry.currentArguments();
        return raw.isEmpty() ? Tools.toArgMap(input) : raw;
    }

    /** Immutable coordinates captured on the EDT; all I/O runs off-thread. */
    private record Live(
            OWLOntology active,
            Path document,
            OntologySnapshot snapshot,
            String semanticFingerprint,
            String closureFingerprint) {
    }

    private static Live capture(OWLModelManager mm) {
        OWLOntology active = mm.getActiveOntology();
        if (active == null) {
            return new Live(null, null, null, null, null);
        }
        File documentFile = SidecarPaths.toFile(
                mm.getOWLOntologyManager().getOntologyDocumentIRI(active));
        OntologySnapshot snapshot = null;
        String semanticFingerprint = null;
        String closureFingerprint = null;
        try {
            snapshot = OntologySnapshotFactory.snapshot(active);
        } catch (RuntimeException unavailable) {
            // Fall back to deriving snapshot lazily if needed.
        }
        try {
            semanticFingerprint = OntologyFingerprints.compute(active).semanticFingerprint();
            closureFingerprint = WorkspaceFingerprints.closure(active.getImportsClosure());
        } catch (RuntimeException unavailable) {
            // Freshness check fails closed when fingerprints are unavailable.
        }
        return new Live(active, documentFile == null ? null : documentFile.toPath(),
                snapshot, semanticFingerprint, closureFingerprint);
    }

    private static CallToolResult inspect(ToolContext ctx, McpSyncServerExchange ex,
            Map<String, Object> args) {
        try {
            String cratePathArg = RoCrateToolArgs.optString(args, "crate_path");
            String policyPathArg = RoCrateToolArgs.optString(args, "policy_path");
            DirectAccessPolicy.Rules rules = resolveRules(ctx, ex, policyPathArg);
            Live live = ctx.access().compute(CrateTools::capture);
            ProjectPolicy policy = loadOptionalPolicy(rules, policyPathArg, live.document());
            Path target = resolveCratePath(rules, cratePathArg, policy, live.document(), false);
            RoCrateInspector.InspectOptions opts = RoCrateToolArgs.parseInspectOptions(args);
            return Tools.ok(RoCrateInspector.inspect(target, opts, live.active()));
        } catch (IOException | RuntimeException e) {
            return Tools.error("crate inspection failed: " + e.getMessage());
        }
    }

    private static CallToolResult validate(ToolContext ctx, McpSyncServerExchange ex,
            Map<String, Object> args) {
        try {
            String cratePathArg = RoCrateToolArgs.optString(args, "crate_path");
            String policyPathArg = RoCrateToolArgs.optString(args, "policy_path");
            String shaclPathArg = RoCrateToolArgs.optString(args, "shacl_shapes_path");
            DirectAccessPolicy.Rules rules = resolveRules(ctx, ex, policyPathArg);
            Live live = ctx.access().compute(CrateTools::capture);
            ProjectPolicy policy = loadOptionalPolicy(rules, policyPathArg, live.document());
            Path target = resolveCratePath(rules, cratePathArg, policy, live.document(), false);
            String resolvedShacl = shaclPathArg != null
                    ? rules.readPath(shaclPathArg).toString() : null;
            RoCrateInspector.ValidateOptions opts =
                    RoCrateToolArgs.parseValidateOptions(args, resolvedShacl);
            return Tools.ok(RoCrateInspector.validate(target, opts, live.active(), policy));
        } catch (IOException | RuntimeException e) {
            return Tools.error("crate validation failed: " + e.getMessage());
        }
    }

    private static CallToolResult manage(ToolContext ctx, McpSyncServerExchange ex,
            Map<String, Object> args) {
        try {
            String cratePathArg = RoCrateToolArgs.optString(args, "crate_path");
            String policyPathArg = RoCrateToolArgs.optString(args, "policy_path");
            boolean write = RoCrateToolArgs.optBool(args, "write", false);
            DirectAccessPolicy.Rules rules = resolveRules(ctx, ex, policyPathArg);

            if (write) {
                if (ctx.controller() != null) {
                    CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex,
                            "write RO-Crate metadata and preview");
                    if (denied != null) {
                        return denied;
                    }
                }
                DirectAccessPolicy.requireCapability(ex, DirectAccessPolicy.PROJECT_WRITE);
            }

            Live live = ctx.access().compute(CrateTools::capture);
            ProjectPolicy policy = loadOptionalPolicy(rules, policyPathArg, live.document());
            Path target = resolveCratePath(rules, cratePathArg, policy, live.document(), write);
            Path crateRoot = Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    ? target.getParent() : target;

            if (write && ctx.controller() != null && ctx.controller().isReadOnly()) {
                return WriteTools.readOnlyDenied();
            }

            RoCrateToolArgs.ParsedOverlay overlay = RoCrateToolArgs.parseOverlay(args);
            OntologySnapshot effectiveSnapshot = null;
            String qcSource = null;
            boolean qcDecisionRequired = false;
            SessionQcCache.Lookup cacheLookup = null;
            List<ProjectCrateGenerator.BoundOntology> boundOntologies = List.of();

            if (overlay.enabled()) {
                if (live.active() == null) {
                    return Tools.error("manage_crate with ontology_overlay requires an active ontology.");
                }
                OntologySnapshot baseSnapshot = live.snapshot() != null
                        ? live.snapshot() : OntologySnapshotFactory.snapshot(live.active());
                String qcMode = overlay.qcMode() != null
                        ? overlay.qcMode()
                        : (policy != null && policy.loaded() ? "auto" : "skip");

                OntologySnapshot.QcEvidence qcEvidence = null;
                if (policy != null && policy.loaded() && policy.projectRoot() != null) {
                    cacheLookup = ctx.sessionQcCache().lookup(
                            policy.projectRoot(), baseSnapshot.ontologyIri(),
                            live.semanticFingerprint(), live.closureFingerprint(), policy.digest());
                }
                switch (qcMode) {
                    case "auto" -> {
                        if (cacheLookup != null
                                && cacheLookup.status() == SessionQcCache.Status.FRESH) {
                            qcEvidence = cacheLookup.record().qc();
                            qcSource = "session_cache";
                        } else if (policy != null && policy.loaded()) {
                            qcSource = cacheLookup != null
                                    && cacheLookup.status() == SessionQcCache.Status.STALE
                                    ? "stale_session_cache" : "none";
                            qcDecisionRequired = true;
                        } else {
                            qcSource = "skipped";
                        }
                    }
                    case "run" -> {
                        if (policy == null || !policy.loaded()) {
                            return Tools.error(
                                    "ontology_overlay.qc_mode='run' requires a loaded project policy.");
                        }
                        SessionQcCache.CachedQcRecord executed =
                                ProjectQcTools.runForCrate(ctx, policy);
                        qcEvidence = executed.qc();
                        qcSource = "executed";
                    }
                    case "skip" -> qcSource = "skipped";
                    default -> throw new IllegalArgumentException("unsupported qc_mode: " + qcMode);
                }
                effectiveSnapshot = qcEvidence != null
                        ? SessionQcCache.withQc(baseSnapshot, qcEvidence) : baseSnapshot;

                String effectiveRootArtifact = overlay.rootArtifact();
                if ((effectiveRootArtifact == null || effectiveRootArtifact.isBlank())
                        && live.document() != null
                        && live.document().toAbsolutePath().normalize().startsWith(crateRoot)) {
                    effectiveRootArtifact = crateRoot.relativize(
                            live.document().toAbsolutePath().normalize())
                            .toString().replace('\\', '/');
                    overlay = new RoCrateToolArgs.ParsedOverlay(
                            overlay.enabled(), effectiveRootArtifact, overlay.profileMode(),
                            overlay.setMainEntity(), overlay.qcMode(), overlay.description(),
                            overlay.moduleDescriptions(), overlay.overrideDescriptions(),
                            overlay.metadataOverrides());
                }
                if (policy != null && policy.loaded() && policy.projectRoot() != null) {
                    boundOntologies = loadBoundOntologies(policy, effectiveRootArtifact);
                }
            }

            Path existingMeta = crateRoot.resolve("ro-crate-metadata.json");
            Map<String, String> preserved = Files.isRegularFile(existingMeta, LinkOption.NOFOLLOW_LINKS)
                    ? CrateDrift.readStoredDescriptions(existingMeta) : Map.of();
            RoCrateManager.Request request = RoCrateToolArgs.parseManageRequest(
                    crateRoot, args, overlay, boundOntologies, preserved);
            RoCrateManager.Outcome outcome = RoCrateManager.execute(
                    request, live.active(), effectiveSnapshot, policy, qcDecisionRequired);

            Map<String, Object> out = outcome.toMap(crateRoot);
            if (qcSource != null) {
                out.put("qc_source", qcSource);
                out.put("qc_decision_required", qcDecisionRequired);
                if (qcDecisionRequired) {
                    out.put("review_required", true);
                    if (cacheLookup != null) {
                        out.put("qc_cache_state", cacheLookup.toStateMap());
                    }
                    out.put("available_qc_modes", List.of("run", "skip"));
                }
            }
            return Tools.ok(out);
        } catch (IOException | RuntimeException e) {
            return Tools.error("crate management failed: " + e.getMessage());
        }
    }

    private static DirectAccessPolicy.Rules resolveRules(ToolContext ctx,
            McpSyncServerExchange ex, String policyPathArg) {
        return policyPathArg != null
                ? DirectAccessPolicy.resolve(ctx, ex, policyPathArg)
                : DirectAccessPolicy.resolve(ctx, ex);
    }

    private static ProjectPolicy loadOptionalPolicy(DirectAccessPolicy.Rules rules,
            String policyPathArg, Path activeDocument) {
        try {
            Path explicitPolicy = null;
            if (policyPathArg != null) {
                Object authorized = rules.authorizedPolicyArguments(
                        Map.of("policy_path", policyPathArg)).get("policy_path");
                explicitPolicy = authorized instanceof String text ? Path.of(text)
                        : rules.readPath(policyPathArg);
            }
            ProjectPolicy loaded = ProjectPolicyLoader.loadForCrateBootstrap(
                    explicitPolicy, activeDocument, null, null, true);
            return loaded != null && loaded.loaded() ? loaded : null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static Path resolveCratePath(DirectAccessPolicy.Rules rules, String cratePathArg,
            ProjectPolicy policy, Path activeDocument, boolean forWrite) {
        if (cratePathArg != null && !cratePathArg.isBlank()) {
            return forWrite ? rules.writePath(cratePathArg) : rules.readPath(cratePathArg);
        }
        if (policy != null && policy.loaded() && policy.projectRoot() != null) {
            return policy.projectRoot().toAbsolutePath().normalize();
        }
        if (activeDocument != null && activeDocument.toAbsolutePath().normalize().getParent() != null) {
            return activeDocument.toAbsolutePath().normalize().getParent();
        }
        throw new IllegalArgumentException(
                "crate_path is required when no project policy or saved active ontology document is available.");
    }

    private static List<ProjectCrateGenerator.BoundOntology> loadBoundOntologies(
            ProjectPolicy policy, String rootArtifact) throws IOException {
        List<ProjectCrateGenerator.BoundOntology> out = new ArrayList<>();
        if (!(policy.effective().get("workspace") instanceof Map<?, ?> ws)
                || !(ws.get("ontologies") instanceof List<?> rows)) {
            return out;
        }
        Path projectRoot = policy.projectRoot().toAbsolutePath().normalize();
        List<String> seen = new ArrayList<>();
        for (Object row : rows) {
            if (row instanceof Map<?, ?> binding && binding.get("documents") instanceof List<?> docs
                    && !docs.isEmpty() && docs.get(0) instanceof String docPath
                    && !docPath.isBlank() && !docPath.equals(rootArtifact)
                    && !seen.contains(docPath)) {
                seen.add(docPath);
                Path file = projectRoot.resolve(docPath).normalize();
                if (!file.startsWith(projectRoot)
                        || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                try {
                    var manager = OwlManagers.createWithoutImportResolution();
                    OWLOntology loaded = manager.loadOntologyFromOntologyDocument(
                            new org.semanticweb.owlapi.io.FileDocumentSource(file.toFile()));
                    FileDigest digest = FileDigest.compute(file);
                    out.add(new ProjectCrateGenerator.BoundOntology(
                            OntologySnapshotFactory.snapshot(loaded),
                            docPath,
                            ProjectCrateGenerator.defaultMediaType(docPath),
                            digest.bytes(),
                            digest.sha256()));
                } catch (org.semanticweb.owlapi.model.OWLOntologyCreationException e) {
                    throw new IOException("failed to load bound ontology " + docPath + ": "
                            + e.getMessage(), e);
                }
            }
        }
        return out;
    }
}
