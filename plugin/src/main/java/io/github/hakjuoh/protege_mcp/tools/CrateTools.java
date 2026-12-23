package io.github.hakjuoh.protege_mcp.tools;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateService;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.protege.editor.owl.model.OWLModelManager;

/**
 * On-demand RO-Crate generation from live ontology state: {@code generate_project_crate}
 * previews by default (no writes, no release gate) and reports drift against any on-disk
 * crate; {@code write=true} persists {@code ro-crate-metadata.json} and
 * {@code ro-crate-preview.html} after self-validation. Emission honors the explicit
 * {@code interoperability.ro_crate} opt-in; when it is off, generation is refused.
 */
public final class CrateTools {

    private CrateTools() {
    }

    private static CallToolResult generate(OWLModelManager mm, String policyPathArg,
            String rootArtifactArg, String createdArg, boolean write) {
        try {
            OWLOntology active = mm.getActiveOntology();
            java.io.File documentFile = SidecarPaths.toFile(
                    mm.getOWLOntologyManager().getOntologyDocumentIRI(active));
            Path document = documentFile == null ? null : documentFile.toPath();
            ProjectPolicy policy = policyPathArg != null
                    ? ProjectPolicyLoader.load(Path.of(policyPathArg), document)
                    : ProjectPolicyLoader.load(null, document);
            if (policy.loaded() && !ProjectCrateService.crateOptIn(policy)) {
                return Tools.error("RO-Crate generation is not opted in: set "
                        + "interoperability.ro_crate: true in the project policy first.");
            }
            String projectId = policy.loaded()
                    ? String.valueOf(policy.effective().get("project_id")) : "my-project";
            ProjectCrateService.Generation generation = ProjectCrateService.generate(
                    active, null, policy.loaded() ? policy : null, projectId,
                    rootArtifactArg, null, createdArg, null);
            Map<String, Object> out = generation.toMap();
            out.put("wrote", false);
            if (write) {
                Path target = policy.loaded() && policy.projectRoot() != null
                        ? policy.projectRoot().resolve(generation.crate().version().metadataFile())
                        : Path.of(generation.crate().version().metadataFile());
                java.util.List<Path> written = ProjectCrateService.write(generation, target);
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
            try {
                return ctx.access().compute(mm -> generate(mm, policyPathArg, rootArtifactArg,
                        createdArg, write));
            } catch (RuntimeException e) {
                return Tools.error("crate generation failed: " + e.getMessage());
            }
        });
    }
}
