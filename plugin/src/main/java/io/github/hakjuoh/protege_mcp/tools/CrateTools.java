package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateService;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.protege.editor.owl.model.OWLModelManager;

/**
 * On-demand RO-Crate generation from live ontology state: {@code generate_project_crate}
 * previews by default (no writes, no release gate) and reports drift against any on-disk
 * crate; {@code write=true} persists {@code ro-crate-metadata.json} and
 * {@code ro-crate-preview.html} after self-validation. Emission honors the explicit
 * {@code interoperability.ro_crate} opt-in; when it is off, generation is refused.
 *
 * <p>Only the OWL model read runs on the EDT; policy loading, generation, drift, and
 * writes run on the calling thread. Writes require the read-only/confirmation gate and
 * the PROJECT_WRITE capability, and always target the loaded policy's project root.
 */
public final class CrateTools {

    private CrateTools() {
    }

    /** Immutable coordinates captured on the EDT; everything else runs off-thread. */
    private record Live(OWLOntology active, Path document, OntologySnapshot snapshot) {
    }

    private static Live capture(OWLModelManager mm) {
        OWLOntology active = mm.getActiveOntology();
        File documentFile = SidecarPaths.toFile(
                mm.getOWLOntologyManager().getOntologyDocumentIRI(active));
        OntologySnapshot snapshot = null;
        try {
            snapshot = OntologySnapshotFactory.snapshot(active);
        } catch (RuntimeException unavailable) {
            // Generation falls back to deriving the snapshot from the ontology reference.
        }
        return new Live(active, documentFile == null ? null : documentFile.toPath(), snapshot);
    }

    private static CallToolResult generate(ToolContext ctx, McpSyncServerExchange ex,
            String policyPathArg, String rootArtifactArg, String createdArg, boolean write) {
        try {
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
            // Use the path authorized by DirectAccessPolicy.resolve (containment-checked)
            // and a bootstrap-tolerant load: first-run generation creates the manifest,
            // so its absence must not invalidate the policy here.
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
                // Re-check after the EDT capture: read-only can flip mid-call.
                if (ctx.controller() != null && ctx.controller().isReadOnly()) {
                    return WriteTools.readOnlyDenied();
                }
                DirectAccessPolicy.requireCapability(ex, DirectAccessPolicy.PROJECT_WRITE);
            }
            String projectId = String.valueOf(policy.effective().get("project_id"));
            // The ontology file was already loaded from disk; pass its bytes when the
            // resolved root artifact is that file so drift can verify real digests.
            java.util.Map<String, byte[]> artifactBytes = java.util.Map.of();
            java.nio.file.Path document = live.document();
            if (document != null && java.nio.file.Files.isRegularFile(document,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                try {
                    byte[] bytes = io.github.hakjuoh.protege_mcp.core.io.BoundedFiles.readBounded(
                            document, io.github.hakjuoh.protege_mcp.core.owl.VerifiedOntologyRoundTrip
                                    .MAX_ARTIFACT_BYTES, false, "Ontology document");
                    String key = rootArtifactArg != null ? rootArtifactArg
                            : policy.projectRoot() != null
                                    && document.toAbsolutePath().normalize()
                                            .startsWith(policy.projectRoot().toAbsolutePath().normalize())
                                    ? policy.projectRoot().toAbsolutePath().normalize()
                                            .relativize(document.toAbsolutePath().normalize())
                                            .toString().replace('\\', '/') : null;
                    if (key != null && !key.isBlank()) {
                        artifactBytes = java.util.Map.of(key, bytes);
                    }
                } catch (java.io.IOException unreadable) {
                    // Drift falls back to presence-only when the bytes cannot be read.
                }
            }
            // Prefer the immutable snapshot captured on the EDT; only when capture
            // failed, fall back to deriving it from the live ontology off-thread.
            ProjectCrateService.Generation generation = live.snapshot() != null
                    ? ProjectCrateService.generate(live.snapshot(), policy, projectId,
                            rootArtifactArg, null, createdArg, null, artifactBytes)
                    : ProjectCrateService.generate(live.active(), null, policy, projectId,
                            rootArtifactArg, null, createdArg, null, artifactBytes);
            Map<String, Object> out = generation.toMap();
            out.put("wrote", false);
            if (write) {
                Path target = policy.projectRoot().resolve(
                        generation.crate().version().metadataFile());
                List<Path> written = ProjectCrateService.write(generation, target);
                out.put("wrote", true);
                out.put("written", written.stream().map(Path::toString).toList());
            }
            return Tools.ok(out);
        } catch (java.io.IOException | RuntimeException e) {
            return Tools.error("crate generation failed: " + e.getMessage());
        }
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("generate_project_crate", (ex, req) -> {
            Map<String, Object> a = Tools.args(req);
            boolean write = Tools.optBool(a, "write", false);
            String policyPathArg = Tools.optString(a, "policy_path");
            String rootArtifactArg = Tools.optString(a, "root_artifact");
            String createdArg = Tools.optString(a, "created_at");
            return generate(ctx, ex, policyPathArg, rootArtifactArg, createdArg, write);
        });
    }
}
