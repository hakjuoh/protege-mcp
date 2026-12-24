package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.external.ProviderConfigurationStore;
import io.github.hakjuoh.protege_mcp.external.ProviderFailure;
import io.github.hakjuoh.protege_mcp.external.ProviderPolicyBindings;
import io.github.hakjuoh.protege_mcp.policy.PolicyIssue;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.CapturedPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.PolicySourcePin;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Policy discovery and validation tools; filesystem work always runs off the Protégé model thread. */
public final class ProjectPolicyTools {

    private static final Object[] POLICY_WRITE_LOCKS = writeLocks();

    private ProjectPolicyTools() {
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("get_project_policy", (ex, req) -> {
                    Map<String, Object> arguments = Tools.args(req);
                    DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, ex,
                            Tools.optString(arguments, "policy_path"));
                    boolean requirePolicy = Tools.optBool(arguments, "require_policy", false);
                    return run(ctx, rules.authorizedPolicyArguments(arguments), requirePolicy);
                });
        tools.tool("run_project_qc",
                (ex, req) -> {
                    Map<String, Object> arguments = Tools.args(req);
                    String policyPath = Tools.optString(arguments, "policy_path");
                    boolean hasAdHocSuiteArgs = arguments.containsKey("stages")
                            || arguments.containsKey("required_stages")
                            || arguments.containsKey("fail_on")
                            || arguments.containsKey("owl_profile")
                            || arguments.containsKey("iri_pattern")
                            || arguments.containsKey("required_namespaces")
                            || arguments.containsKey("required_annotations")
                            || arguments.containsKey("check_ownership")
                            || arguments.containsKey("invariants")
                            || arguments.containsKey("shacl_shapes")
                            || arguments.containsKey("shacl_shapes_path")
                            || arguments.containsKey("error_on_missing_required");
                    if (hasAdHocSuiteArgs && policyPath == null) {
                        DirectAccessPolicy.Rules rules = null;
                        String shapes = Tools.optString(arguments, "shacl_shapes_path");
                        if (shapes != null) {
                            rules = DirectAccessPolicy.resolve(ctx, ex);
                            arguments = new LinkedHashMap<>(arguments);
                            arguments.put("shacl_shapes_path", rules.readPath(shapes).toString());
                        }
                        return QcSuiteOrchestrator.runSuite(ctx, arguments, rules);
                    }
                    DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, ex, policyPath);
                    return ProjectQcTools.run(ctx, rules.authorizedPolicyArguments(arguments), true,
                            rules);
                });
        tools.tool("write_project_policy",
                (ex, req) -> writePolicy(ctx, ex, Tools.args(req)));
    }

    /**
     * Generate a commented, schema-valid starter {@code .protege-mcp/project.yaml} for review and
     * commit. This scaffolds a NEW policy file (it never mutates the ontology or an existing policy in
     * place); the write is authorized like every other file-writing tool — read-only mode, the
     * confirm-write gate, the {@code filesystem:project:write} capability, and canonical containment
     * under {@code project_root} (or the local-admin no-policy compatibility path). The generated
     * template uses the saved active ontology as {@code root_artifact} and validates the result
     * before returning. It does not itself create RO-Crate metadata (metadata_created=false);
     * raw-yaml and patch bootstrap paths pre-create it when the candidate opts in.
     */
    static CallToolResult writeTemplate(ToolContext ctx, McpSyncServerExchange ex,
            Map<String, Object> arguments) {
        boolean overwrite = Tools.optBool(arguments, "overwrite", false);
        String configuredPath = Tools.optString(arguments, "path");
        String configuredProjectId = Tools.optString(arguments, "project_id");
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, ex);
        CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex, "scaffold a project policy"
                + (configuredPath == null ? "" : " at " + configuredPath));
        if (denied != null) {
            return denied;
        }

        // Only small immutable coordinates come off the live model on the EDT; rendering, containment,
        // and the atomic write all run after compute returns.
        PolicyContext live = ctx.access().compute(ProjectPolicyTools::capture);
        final Path target;
        if (configuredPath != null) {
            String anchored = anchorRelativePath(rules, live, configuredPath);
            if (anchored == null) {
                return Tools.error("'path' is relative but there is no loaded policy and the active "
                        + "ontology has no local document folder to resolve it against; pass an "
                        + "absolute 'path'.");
            }
            target = authorizeTarget(rules, ex, anchored, null);
        } else {
            // Discovery walks UP from the document folder, so the governing policy may live in a parent
            // directory. Without a path, target THAT file: scaffolding a second policy beside the document
            // would shadow (and silently stop) the reviewed parent policy, since discovery finds the
            // nearest file first.
            ProjectPolicy discovered = rules.policy();
            Path defaultTarget = discovered != null && discovered.loaded() && discovered.path() != null
                    ? discovered.path().toAbsolutePath().normalize()
                    : defaultTemplatePath(live);
            if (defaultTarget == null) {
                return Tools.error("The active ontology has no local document folder, so no default "
                        + "policy location can be derived; pass 'path' to choose where to write the "
                        + "starter policy.");
            }
            target = authorizeTarget(rules, ex, null, defaultTarget);
        }

        ProjectPolicyScaffold.Scaffold scaffold = ProjectPolicyScaffold.prepare(target,
                live.documentPath(), live.activeOntologyIri(), live.installedReasoners(),
                live.selectedReasoner(), configuredProjectId, live.snapshot());
        byte[] bytes = scaffold.policyBytes();
        synchronized (policyWriteLock(target)) {
            if (!overwrite && Files.exists(target)) {
                return policyExists(target);
            }
            ProjectPolicy candidate;
            try {
                candidate = validateCandidate(target, bytes, live);
            } catch (IOException e) {
                return Tools.error("Could not validate project policy starter: " + e.getMessage());
            }

            List<Map<String, Object>> errors = new ArrayList<>();
            List<Map<String, Object>> warnings = new ArrayList<>();
            collectIssues(candidate, errors, warnings);
            if (!candidate.valid()) {
                return templateWriteResult(false, target, scaffold, bytes,
                        candidate, errors, warnings)
                        .put("error_code", "policy_invalid")
                        .put("note", "The generated candidate was rejected without modifying the "
                                + "existing policy.")
                        .result();
            }
            try {
                atomicWrite(target, bytes, overwrite);
            } catch (FileAlreadyExistsException exists) {
                return policyExists(target);
            } catch (IOException e) {
                return Tools.error("Could not write project policy starter: " + e.getMessage());
            }

            ProjectPolicy policy = ProjectPolicyLoader.load(target, live.documentPath(),
                    live.activeOntologyIri(), live.installedReasoners());
            errors.clear();
            warnings.clear();
            collectIssues(policy, errors, warnings);
            return templateWriteResult(true, target, scaffold, bytes, policy,
                    errors, warnings)
                    .put("note", "The generated policy is valid. Review and commit it like source code.")
                    .result();
        }
    }

    private static Tools.Json templateWriteResult(boolean written, Path target,
            ProjectPolicyScaffold.Scaffold scaffold, byte[] bytes, ProjectPolicy policy,
            List<Map<String, Object>> errors, List<Map<String, Object>> warnings) {
        List<String> hints = new ArrayList<>(ProjectPolicyTemplate.validationHint(scaffold.template()));
        ProjectPolicyScaffold.CatalogBoundaryHint catalogBoundary = scaffold.catalogBoundary();
        if (catalogBoundary != null && catalogBoundary.hasExternalImports()) {
            hints.add(catalogBoundary.guidanceMessage());
        }
        Tools.Json result = Tools.json()
                .put("written", written)
                .put("path", target.toString())
                .put("project_id", scaffold.projectId())
                .put("plugin_version", scaffold.pluginVersion())
                .put("bytes", bytes.length)
                .put("sha256", sha256(bytes))
                .put("policy_loaded", policy.loaded())
                .put("valid", policy.valid())
                .put("errors", errors)
                .put("warnings", warnings)
                .put("update_mode", "scaffold")
                .put("preserved_existing_content", false)
                .put("created_from_template", true)
                .put("root_artifact", scaffold.rootArtifact())
                .put("metadata_created", false)
                .put("validation_hint", hints);
        if (catalogBoundary != null && catalogBoundary.hasExternalImports()) {
            result.put("external_catalog_imports", catalogBoundary.externalCatalogImports());
            if (catalogBoundary.recommendedProjectRoot() != null) {
                result.put("recommended_project_root",
                        catalogBoundary.recommendedProjectRoot().toString());
            }
        }
        if (policy.digest() != null) {
            result.put("policy_digest", policy.digest());
        }
        return result;
    }

    /**
     * Write or update a .protege-mcp/project.yaml file from authored YAML content, a recursive
     * merge patch, or starter scaffolding ({@code scaffold=true}). A patch merges objects, replaces
     * arrays/scalars, and removes keys whose patch value is null. Only affected top-level YAML
     * sections are rendered again, preserving comments, order, and bytes elsewhere. Every candidate
     * is validated before the original file is changed.
     */
    static CallToolResult writePolicy(ToolContext ctx, McpSyncServerExchange ex,
            Map<String, Object> arguments) {
        boolean scaffold = Tools.optBool(arguments, "scaffold", false);
        String yaml = Tools.optString(arguments, "yaml");
        Object rawPatch = arguments.get("patch");
        int modes = (scaffold ? 1 : 0) + (yaml != null ? 1 : 0) + (rawPatch != null ? 1 : 0);
        if (modes != 1) {
            return Tools.error("Pass exactly one of 'yaml', 'patch', or 'scaffold=true'. Use patch "
                    + "for a recursive partial update that preserves unaffected policy content, or "
                    + "scaffold=true to generate a neutral starter policy.");
        }
        if (scaffold) {
            return writeTemplate(ctx, ex, arguments);
        }
        boolean overwrite = Tools.optBool(arguments, "overwrite", true);
        String configuredPath = Tools.optString(arguments, "path");
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, ex);
        CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex, "write project policy"
                + (configuredPath == null ? "" : " to " + configuredPath));
        if (denied != null) {
            return denied;
        }

        PolicyContext live = ctx.access().compute(ProjectPolicyTools::capture);
        final Path target;
        if (configuredPath != null) {
            String anchored = anchorRelativePath(rules, live, configuredPath);
            if (anchored == null) {
                return Tools.error("'path' is relative but there is no loaded policy and the active "
                        + "ontology has no local document folder to resolve it against; pass an "
                        + "absolute 'path'.");
            }
            target = authorizeTarget(rules, ex, anchored, null);
        } else {
            // Discovery walks UP from the document folder, so the governing policy may live in a parent
            // directory. Without a path, target THAT file: scaffolding a second policy beside the document
            // would shadow (and silently stop) the reviewed parent policy, since discovery finds the
            // nearest file first.
            ProjectPolicy discovered = rules.policy();
            Path defaultTarget = discovered != null && discovered.loaded() && discovered.path() != null
                    ? discovered.path().toAbsolutePath().normalize()
                    : defaultTemplatePath(live);
            if (defaultTarget == null) {
                return Tools.error("The active ontology has no local document folder, so no default "
                        + "policy location can be derived; pass 'path' to choose where to write the "
                        + "policy.");
            }
            target = authorizeTarget(rules, ex, null, defaultTarget);
        }

        synchronized (policyWriteLock(target)) {
            return writePolicyLocked(target, yaml, rawPatch, overwrite, live, rules, ex);
        }
    }

    private static CallToolResult writePolicyLocked(Path target, String yaml, Object rawPatch,
            boolean overwrite, PolicyContext live, DirectAccessPolicy.Rules rules,
            McpSyncServerExchange ex) {
        if (!overwrite && Files.exists(target)) {
            return policyExists(target);
        }
        if (rawPatch != null && !Files.exists(target)) {
            return writePatchedScaffold(target, rawPatch, live, rules, ex);
        }
        String updateMode = "replace";
        CapturedPolicy captured = null;
        byte[] sourceBytes = null;
        if (rawPatch != null) {
            if (!Files.isRegularFile(target)) {
                return Tools.error("Patch mode requires an existing project policy; "
                        + "create it first with write_project_policy (scaffold=true).");
            }
            try {
                PolicySourcePin pin = ProjectPolicyLoader.pinCanonicalPolicy(
                        target.toAbsolutePath().normalize(),
                        ProjectPolicyLoader.canonicalProjectAnchor(target));
                captured = ProjectPolicyLoader.captureStablePolicy(pin);
                sourceBytes = captured.bytes();
                yaml = ProjectPolicyPatcher.apply(new String(sourceBytes, StandardCharsets.UTF_8),
                        rawPatch);
                updateMode = "patch";
            } catch (IOException e) {
                return Tools.error("Could not safely read existing project policy: " + e.getMessage());
            } catch (IllegalArgumentException e) {
                return Tools.error(e.getMessage());
            }
        }
        byte[] bytes = yaml.getBytes(StandardCharsets.UTF_8);
        // Crate bootstrap: a candidate (raw YAML or patch, new policy or existing)
        // that opts in to RO-Crate with a default metadata path/format needs the
        // manifest to exist before strict validation can pass. When the metadata file
        // does not yet exist, pre-create it from the live snapshot in the requested
        // format (the same bytes the patch scaffold uses), validate strictly, and roll
        // back on any failure. An existing metadata file is never overwritten, and a
        // custom path/format never bootstraps.
        Path bootstrappedMetadata = null;
        Path bootstrappedPreview = null;
        boolean bootstrapped = false;
        boolean bootstrappedPreviewFile = false;
        byte[] bootstrappedBytes = null;
        byte[] bootstrappedPreviewBytes = null;
        io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion bootVersion = bootableCrateVersion(bytes);
        if (bootVersion != null) {
            try {
                // The manifest's root identifier must equal the authored project_id,
                // so derive the scaffold from the candidate's own project_id.
                String authoredProjectId = authoredProjectId(bytes);
                ProjectPolicyScaffold.Scaffold scaffold = ProjectPolicyScaffold.prepare(target,
                        live.documentPath(), live.activeOntologyIri(), live.installedReasoners(),
                        live.selectedReasoner(), authoredProjectId, live.snapshot(), bootVersion);
                bootstrappedMetadata = authorizeDerivedTarget(rules, ex, scaffold.metadataPath());
                if (!Files.exists(bootstrappedMetadata)) {
                    bootstrappedBytes = scaffold.metadataBytes();
                    bootstrapped = createMetadata(bootstrappedMetadata, bootstrappedBytes);
                }
                // The scaffolded crate carries a preview entity with a digest, so the
                // preview file itself must exist beside the manifest.
                if (scaffold.previewHtmlBytes() != null) {
                    bootstrappedPreview = authorizeDerivedTarget(rules, ex,
                            scaffold.projectRoot().resolve(
                                    io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.PREVIEW_FILE));
                    if (!Files.exists(bootstrappedPreview)) {
                        bootstrappedPreviewBytes = scaffold.previewHtmlBytes();
                        bootstrappedPreviewFile =
                                createMetadata(bootstrappedPreview, bootstrappedPreviewBytes);
                    }
                }
            } catch (IOException | RuntimeException unavailable) {
                // No saved document / ontology IRI: fall through to strict validation,
                // which rejects the candidate as today, with no partial metadata.
                rollbackCreatedMetadata(bootstrappedPreview, bootstrappedPreviewFile,
                        bootstrappedPreviewBytes);
                rollbackCreatedMetadata(bootstrappedPreview, bootstrappedPreviewFile,
                    bootstrappedPreviewBytes);
            rollbackCreatedMetadata(bootstrappedMetadata, bootstrapped, bootstrappedBytes);
                bootstrappedMetadata = null;
                bootstrappedPreview = null;
                bootstrapped = false;
                bootstrappedPreviewFile = false;
                bootstrappedBytes = null;
                bootstrappedPreviewBytes = null;
            }
        }
        ProjectPolicy candidate;
        try {
            candidate = validateCandidate(target, bytes, live);
        } catch (IOException e) {
            rollbackCreatedMetadata(bootstrappedPreview, bootstrappedPreviewFile,
                    bootstrappedPreviewBytes);
            rollbackCreatedMetadata(bootstrappedMetadata, bootstrapped, bootstrappedBytes);
            return Tools.error("Could not validate project policy candidate: " + e.getMessage());
        }
        List<Map<String, Object>> errors = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();
        collectIssues(candidate, errors, warnings);
        if (!candidate.valid()) {
            rollbackCreatedMetadata(bootstrappedPreview, bootstrappedPreviewFile,
                    bootstrappedPreviewBytes);
            rollbackCreatedMetadata(bootstrappedMetadata, bootstrapped, bootstrappedBytes);
            return policyWriteResult(false, target, bytes, candidate, errors, warnings, updateMode,
                    false)
                    .put("error_code", "policy_invalid")
                    .put("note", "The candidate was rejected without modifying the existing policy.")
                    .result();
        }
        if (captured != null) {
            try {
                if (!captured.isCurrent()) {
                    rollbackCreatedMetadata(bootstrappedPreview, bootstrappedPreviewFile,
                            bootstrappedPreviewBytes);
                    rollbackCreatedMetadata(bootstrappedMetadata, bootstrapped, bootstrappedBytes);
                    return policyChanged(target);
                }
                PolicySourcePin currentPin = ProjectPolicyLoader.pinCanonicalPolicy(
                        target.toAbsolutePath().normalize(),
                        ProjectPolicyLoader.canonicalProjectAnchor(target));
                byte[] currentBytes = ProjectPolicyLoader.captureStablePolicy(currentPin).bytes();
                if (!Arrays.equals(sourceBytes, currentBytes)) {
                    rollbackCreatedMetadata(bootstrappedPreview, bootstrappedPreviewFile,
                            bootstrappedPreviewBytes);
                    rollbackCreatedMetadata(bootstrappedMetadata, bootstrapped, bootstrappedBytes);
                    return policyChanged(target);
                }
            } catch (IOException e) {
                rollbackCreatedMetadata(bootstrappedPreview, bootstrappedPreviewFile,
                        bootstrappedPreviewBytes);
                rollbackCreatedMetadata(bootstrappedMetadata, bootstrapped, bootstrappedBytes);
                return policyChanged(target);
            }
        }
        try {
            atomicWrite(target, bytes, overwrite);
        } catch (FileAlreadyExistsException exists) {
            rollbackCreatedMetadata(bootstrappedPreview, bootstrappedPreviewFile,
                    bootstrappedPreviewBytes);
            rollbackCreatedMetadata(bootstrappedMetadata, bootstrapped, bootstrappedBytes);
            return policyExists(target);
        } catch (IOException e) {
            rollbackCreatedMetadata(bootstrappedPreview, bootstrappedPreviewFile,
                    bootstrappedPreviewBytes);
            rollbackCreatedMetadata(bootstrappedMetadata, bootstrapped, bootstrappedBytes);
            return Tools.error("Could not write project policy: " + e.getMessage());
        }

        ProjectPolicy policy = ProjectPolicyLoader.load(target, live.documentPath(),
                live.activeOntologyIri(), live.installedReasoners());
        errors.clear();
        warnings.clear();
        collectIssues(policy, errors, warnings);
        Tools.Json ok = policyWriteResult(true, target, bytes, policy, errors, warnings,
                updateMode, false);
        if (bootstrappedMetadata != null) {
            ok.put("metadata_created", bootstrapped);
            ok.put("metadata_path", bootstrappedMetadata.toString());
            // Surface the same non-blocking license signal a generated crate would
            // carry, detected from the scaffolded metadata bytes (fail-soft when the
            // bytes cannot be inspected). Policy-issue warnings stay separate.
            if (bootstrappedBytes != null) {
                List<Map<String, Object>> crateWarnings =
                        io.github.hakjuoh.protege_mcp.core.crate.CrateWarnings
                                .forMetadataBytes(bootstrappedBytes);
                if (!crateWarnings.isEmpty()) {
                    ok.put("crate_warnings", crateWarnings);
                }
            }
        }
        return ok.result();
    }

    /** The candidate's authored {@code project_id}, or null when absent/unparsable. */
    private static String authoredProjectId(byte[] yaml) {
        try {
            ObjectMapper mapper = io.github.hakjuoh.protege_mcp.policy.PolicyYaml
                    .readerMapper((int) io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader
                            .MAX_POLICY_BYTES);
            io.github.hakjuoh.protege_mcp.policy.PolicyYaml.rejectAliases(mapper, yaml, "policy");
            Object root = mapper.readValue(yaml, Object.class);
            if (root instanceof Map<?, ?> map && map.get("project_id") instanceof String id
                    && !id.isBlank()) {
                return id.trim();
            }
        } catch (IOException | RuntimeException unparsable) {
            // Strict validation reports the parse problem; bootstrap simply skips.
        }
        return null;
    }

    /**
     * The metadata file name a crate opt-in can be bootstrapped into, or {@code null}
     * when the candidate must not receive pre-created metadata. The candidate must opt
     * in ({@code interoperability.ro_crate: true}), and its effective metadata
     * path/format must be the defaults for one of the four supported formats
     * (path = the filename that format implies: {@code ro-crate-metadata.jsonld} for
     * 1.0, {@code ro-crate-metadata.json} for 1.1/1.2/1.3). {@code metadata.path} and
     * {@code metadata.format} each default independently (format to ro-crate-1.1), so
     * a block that omits one or both still bootstraps; an explicit non-default path or
     * an unsupported format refuses, because custom shapes must not receive
     * default-format bytes.
     */
    private static String bootableCrateMetadataPath(byte[] yaml) {
        try {
            ObjectMapper mapper = io.github.hakjuoh.protege_mcp.policy.PolicyYaml
                    .readerMapper((int) io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader
                            .MAX_POLICY_BYTES);
            io.github.hakjuoh.protege_mcp.policy.PolicyYaml.rejectAliases(mapper, yaml, "policy");
            Object root = mapper.readValue(yaml, Object.class);
            if (!(root instanceof Map<?, ?> map) || !(map.get("interoperability")
                    instanceof Map<?, ?> interop) || !Boolean.TRUE.equals(interop.get("ro_crate"))) {
                return null;
            }
            Object metadata = interop.get("metadata");
            if (metadata != null && !(metadata instanceof Map)) {
                return null;
            }
            Map<?, ?> block = metadata instanceof Map<?, ?> m ? m : Map.of();
            String format = block.get("format") instanceof String f ? f : "ro-crate-1.1";
            io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion version;
            try {
                version = io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion.fromFormat(format);
            } catch (IllegalArgumentException unsupported) {
                return null;
            }
            String path = block.get("path") instanceof String p ? p : version.metadataFile();
            return version.metadataFile().equals(path) ? path : null;
        } catch (IOException | RuntimeException unparsable) {
            return null;
        }
    }

    /**
     * The crate version a bootable candidate requests, if any. The version comes from
     * the candidate's effective {@code metadata.format} (defaulting to ro-crate-1.1),
     * not from the metadata path: 1.1/1.2/1.3 all share {@code ro-crate-metadata.json},
     * so a path lookup could not distinguish them. Returns null when the candidate is
     * not bootable (see {@link #bootableCrateMetadataPath(byte[])}).
     */
    private static io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion bootableCrateVersion(
            byte[] yaml) {
        if (bootableCrateMetadataPath(yaml) == null) return null;
        try {
            ObjectMapper mapper = io.github.hakjuoh.protege_mcp.policy.PolicyYaml
                    .readerMapper((int) io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader
                            .MAX_POLICY_BYTES);
            io.github.hakjuoh.protege_mcp.policy.PolicyYaml.rejectAliases(mapper, yaml, "policy");
            Object root = mapper.readValue(yaml, Object.class);
            if (root instanceof Map<?, ?> map && map.get("interoperability")
                    instanceof Map<?, ?> interop && interop.get("metadata")
                    instanceof Map<?, ?> block && block.get("format") instanceof String f) {
                return io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion.fromFormat(f);
            }
            return io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion.V1_1;
        } catch (IOException | RuntimeException unparsable) {
            return null;
        }
    }

    /** Build a starter in memory, apply the caller's general patch, then publish only if valid. */
    private static CallToolResult writePatchedScaffold(Path target, Object rawPatch,
            PolicyContext live, DirectAccessPolicy.Rules rules, McpSyncServerExchange ex) {
        ProjectPolicyScaffold.Scaffold scaffold = ProjectPolicyScaffold.prepare(target,
                live.documentPath(), live.activeOntologyIri(), live.installedReasoners(),
                live.selectedReasoner(), null, live.snapshot());
        final String yaml;
        try {
            yaml = ProjectPolicyPatcher.apply(
                    new String(scaffold.policyBytes(), StandardCharsets.UTF_8), rawPatch);
        } catch (IOException | IllegalArgumentException e) {
            return Tools.error(e.getMessage());
        }
        byte[] bytes = yaml.getBytes(StandardCharsets.UTF_8);
        boolean patchCreatesInterop = rawPatch instanceof Map<?, ?> m
                && m.get("interoperability") instanceof Map<?, ?>;
        // Crate files are created only when the patched policy opts in to RO-Crate.
        boolean crateOptIn = patchCreatesInterop
                && Boolean.TRUE.equals(((Map<?, ?>) ((Map<?, ?>) rawPatch).get("interoperability"))
                        .get("ro_crate"));
        Path metadata = crateOptIn
                ? authorizeDerivedTarget(rules, ex,
                        scaffold.projectRoot().resolve(ProjectPolicyScaffold.RO_CRATE_METADATA))
                : null;
        Path preview = crateOptIn && scaffold.previewHtmlBytes() != null
                ? authorizeDerivedTarget(rules, ex,
                        scaffold.projectRoot().resolve(
                                io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.PREVIEW_FILE))
                : null;
        boolean createdMetadata = false;
        boolean createdPreview = false;
        ProjectPolicy candidate;
        try {
            if (metadata != null && !Files.exists(metadata)) {
                createdMetadata = createMetadata(metadata, scaffold.metadataBytes());
            }
            if (preview != null && !Files.exists(preview)) {
                createdPreview = createMetadata(preview, scaffold.previewHtmlBytes());
            }
            candidate = validateCandidate(target, bytes, live);
        } catch (IOException e) {
            if (preview != null) {
                rollbackCreatedMetadata(preview, createdPreview, scaffold.previewHtmlBytes());
            }
            if (metadata != null) {
                rollbackCreatedMetadata(metadata, createdMetadata, scaffold.metadataBytes());
            }
            return Tools.error("Could not validate project policy candidate: " + e.getMessage());
        }
        List<Map<String, Object>> errors = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();
        collectIssues(candidate, errors, warnings);
        if (!candidate.valid()) {
            if (preview != null) {
                rollbackCreatedMetadata(preview, createdPreview, scaffold.previewHtmlBytes());
            }
            if (metadata != null) {
                rollbackCreatedMetadata(metadata, createdMetadata, scaffold.metadataBytes());
            }
            Tools.Json rejected = policyWriteResult(false, target, bytes, candidate, errors,
                    warnings, "patch", true)
                    .put("metadata_created", false)
                    .put("error_code", "policy_invalid")
                    .put("note", "The scaffolded candidate was rejected without creating a policy.");
            if (metadata != null) {
                rejected.put("metadata_path", metadata.toString());
            }
            return rejected.result();
        }
        try {
            // A fresh scaffold never replaces a policy that appeared after the initial absence check.
            atomicWrite(target, bytes, false);
        } catch (FileAlreadyExistsException exists) {
            if (preview != null) {
                rollbackCreatedMetadata(preview, createdPreview, scaffold.previewHtmlBytes());
            }
            if (metadata != null) {
                rollbackCreatedMetadata(metadata, createdMetadata, scaffold.metadataBytes());
            }
            return policyChanged(target);
        } catch (IOException e) {
            if (preview != null) {
                rollbackCreatedMetadata(preview, createdPreview, scaffold.previewHtmlBytes());
            }
            if (metadata != null) {
                rollbackCreatedMetadata(metadata, createdMetadata, scaffold.metadataBytes());
            }
            return Tools.error("Could not write project policy: " + e.getMessage());
        }

        ProjectPolicy policy = ProjectPolicyLoader.load(target, live.documentPath(),
                live.activeOntologyIri(), live.installedReasoners());
        errors.clear();
        warnings.clear();
        collectIssues(policy, errors, warnings);
        Tools.Json ok = policyWriteResult(true, target, bytes, policy, errors, warnings, "patch", true)
                .put("metadata_created", createdMetadata)
                .put("note", "A valid policy was scaffolded and patched in one operation.");
        if (metadata != null) {
            ok.put("metadata_path", metadata.toString());
            // Same non-blocking license signal as the bootstrap path, detected from
            // the scaffolded metadata bytes (fail-soft when not inspectable).
            List<Map<String, Object>> crateWarnings =
                    io.github.hakjuoh.protege_mcp.core.crate.CrateWarnings
                            .forMetadataBytes(scaffold.metadataBytes());
            if (!crateWarnings.isEmpty()) {
                ok.put("crate_warnings", crateWarnings);
            }
        }
        return ok.result();
    }

    private static Tools.Json policyWriteResult(boolean written, Path target,
            byte[] bytes, ProjectPolicy policy, List<Map<String, Object>> errors,
            List<Map<String, Object>> warnings, String updateMode, boolean createdFromTemplate) {
        Tools.Json result = Tools.json()
                .put("written", written)
                .put("path", target.toString())
                .put("bytes", bytes.length)
                .put("sha256", sha256(bytes))
                .put("policy_loaded", policy.loaded())
                .put("valid", policy.valid())
                .put("plugin_version", policy.pluginVersion())
                .put("errors", errors)
                .put("warnings", warnings)
                .put("update_mode", updateMode)
                .put("preserved_existing_content", "patch".equals(updateMode)
                        && !createdFromTemplate)
                .put("created_from_template", createdFromTemplate);
        if (policy.digest() != null) {
            result.put("policy_digest", policy.digest());
        }
        return result;
    }

    private static void collectIssues(ProjectPolicy policy, List<Map<String, Object>> errors,
            List<Map<String, Object>> warnings) {
        for (PolicyIssue issue : policy.issues()) {
            ("error".equals(issue.severity()) ? errors : warnings).add(issue.toJson());
        }
        capPublicIssues(errors, warnings);
    }

    private static CallToolResult policyExists(Path target) {
        return Tools.json()
                .put("written", false)
                .put("error_code", "policy_exists")
                .put("path", target.toString())
                .put("note", "A file already exists here; pass overwrite=true to replace it.")
                .result();
    }

    private static CallToolResult policyChanged(Path target) {
        return Tools.json()
                .put("written", false)
                .put("error_code", "policy_changed")
                .put("path", target.toString())
                .put("note", "The policy changed while the patch was being prepared; read the "
                        + "current policy and retry the patch.")
                .result();
    }

    private static Object[] writeLocks() {
        Object[] locks = new Object[64];
        Arrays.setAll(locks, ignored -> new Object());
        return locks;
    }

    static Object policyWriteLock(Path target) {
        int index = Math.floorMod(target.toAbsolutePath().normalize().hashCode(),
                POLICY_WRITE_LOCKS.length);
        return POLICY_WRITE_LOCKS[index];
    }

    static boolean createMetadata(Path metadata, byte[] expected) throws IOException {
        try {
            atomicWrite(metadata, expected, false);
            return true;
        } catch (FileAlreadyExistsException concurrentlyCreated) {
            return false;
        }
    }

    /** Delete only the exact sidecar this call created; never remove a concurrent replacement. */
    static void rollbackCreatedMetadata(Path metadata, boolean created, byte[] expected) {
        if (!created) return;
        try {
            if (!Files.isSymbolicLink(metadata) && Files.isRegularFile(metadata)
                    && Files.size(metadata) == expected.length
                    && Arrays.equals(Files.readAllBytes(metadata), expected)) {
                Files.deleteIfExists(metadata);
            }
        } catch (IOException ignored) {
            // The policy itself was not written. A changed or unavailable sidecar belongs to another
            // actor and must be preserved for explicit inspection.
        }
    }

    static ProjectPolicy validateCandidate(Path target, byte[] bytes, PolicyContext live)
            throws IOException {
        Path parent = target.toAbsolutePath().normalize().getParent();
        if (parent == null) {
            throw new IOException("policy path has no parent directory: " + target);
        }
        Files.createDirectories(parent);
        Path candidate = Files.createTempFile(parent, ".project-candidate.", ".yaml");
        try {
            Files.write(candidate, bytes);
            return ProjectPolicyLoader.load(candidate, live.documentPath(),
                    live.activeOntologyIri(), live.installedReasoners());
        } finally {
            Files.deleteIfExists(candidate);
        }
    }

    /**
     * With no loaded policy a relative {@code path} used to resolve against the JVM working directory
     * (often {@code /} when Protégé is launched from Finder, or $HOME from a shell). Anchor it at the
     * active document's folder, the same anchor the default target uses. Returns null when it cannot
     * be anchored.
     */
    static String anchorRelativePath(DirectAccessPolicy.Rules rules, PolicyContext live,
            String configuredPath) {
        ProjectPolicy discovered = rules.policy();
        boolean policyKnown = discovered != null && discovered.loaded();
        Path raw;
        try {
            raw = Path.of(configuredPath);
        } catch (RuntimeException invalid) {
            return configuredPath;
        }
        if (policyKnown || raw.isAbsolute()) {
            return configuredPath;
        }
        if (live.documentPath() == null) {
            return null;
        }
        Path documentDir = live.documentPath().toAbsolutePath().normalize().getParent();
        return documentDir == null ? null : documentDir.resolve(raw).normalize().toString();
    }

    /** The default beside-document location: {@code <document dir>/.protege-mcp/project.yaml}. */
    private static Path defaultTemplatePath(PolicyContext live) {
        if (live.documentPath() == null) {
            return null;
        }
        Path documentDir = live.documentPath().toAbsolutePath().normalize().getParent();
        if (documentDir == null) {
            return null;
        }
        return documentDir.resolve(ProjectPolicyLoader.DEFAULT_RELATIVE_PATH);
    }

    /**
     * Authorize the template target. An explicit path uses the caller-selected {@code writePath} rules;
     * the derived default uses {@code implicitPath} (exempt from the no-policy compatibility opt-in,
     * like every beside-document target). Because this tool CREATES the policy that would validate a
     * project, a discovered-but-invalid policy must not fail-close the write: in that one state the
     * target is authorized by canonical containment under the (invalid) policy's root without trusting
     * it to widen access — the same bootstrap {@code write_import_lock} uses for its declared lockfile.
     */
    private static Path authorizeTarget(DirectAccessPolicy.Rules rules, McpSyncServerExchange ex,
            String configuredPath, Path defaultTarget) {
        ProjectPolicy discovered = rules.policy();
        boolean invalidDiscovered = discovered.loaded() && !discovered.valid();
        if (configuredPath != null) {
            return invalidDiscovered
                    ? bootstrapContainedPath(discovered, ex, configuredPath)
                    : rules.writePath(configuredPath);
        }
        return invalidDiscovered
                ? bootstrapContainedPath(discovered, ex, defaultTarget.toString())
                : rules.implicitPath(defaultTarget, true);
    }

    /** Authorize a sidecar path derived by this tool rather than supplied by the caller. */
    private static Path authorizeDerivedTarget(DirectAccessPolicy.Rules rules,
            McpSyncServerExchange ex, Path target) {
        ProjectPolicy discovered = rules.policy();
        return discovered.loaded() && !discovered.valid()
                ? bootstrapContainedPath(discovered, ex, target.toString())
                : rules.implicitPath(target, true);
    }

    /**
     * Containment-only write authorization used while the discovered policy is loaded but invalid: the
     * invalid policy is trusted only to name its root, never to widen access ({@code allow_external_paths}
     * is deliberately ignored), so a candidate policy file inside the project can still be written to
     * fix it. Capability and canonical project-root containment are enforced.
     */
    private static Path bootstrapContainedPath(ProjectPolicy policy, McpSyncServerExchange ex,
            String configured) {
        DirectAccessPolicy.requireCapability(ex, DirectAccessPolicy.PROJECT_WRITE);
        Path root = policy.projectRoot() != null ? policy.projectRoot()
                : conventionalProjectRoot(policy.path());
        if (root == null) {
            throw new ToolArgException("The discovered project policy is invalid and names no "
                    + "canonical project_root, so a policy path cannot be contained. Fix the policy "
                    + "first (get_project_policy).");
        }
        final Path raw;
        try {
            raw = Path.of(configured);
        } catch (InvalidPathException e) {
            throw new ToolArgException("Invalid filesystem path '" + configured + "': " + e.getMessage());
        }
        Path canonicalRoot = DirectAccessPolicy.canonicalCandidate(root.toAbsolutePath().normalize());
        Path canonical = DirectAccessPolicy.canonicalCandidate(
                (raw.isAbsolute() ? raw : canonicalRoot.resolve(raw)).normalize());
        if (!canonical.startsWith(canonicalRoot)) {
            throw new ToolArgException("Path is outside project_root and the invalid project policy "
                    + "cannot authorize external paths: " + canonical);
        }
        return canonical;
    }

    /**
     * The conventional project directory for a discovered policy file whose {@code project_root} is
     * unresolvable: strip {@link ProjectPolicyLoader#DEFAULT_RELATIVE_PATH} (discovery only ever finds a
     * policy at {@code <root>/.protege-mcp/project.yaml}); fall back to the file's own directory.
     */
    private static Path conventionalProjectRoot(Path policyFile) {
        if (policyFile == null) {
            return null;
        }
        Path relative = Path.of(ProjectPolicyLoader.DEFAULT_RELATIVE_PATH);
        if (policyFile.getNameCount() > relative.getNameCount() && policyFile.endsWith(relative)) {
            Path root = policyFile;
            for (int i = 0; i < relative.getNameCount() && root != null; i++) {
                root = root.getParent();
            }
            if (root != null) {
                return root;
            }
        }
        return policyFile.getParent();
    }

    /**
     * Write {@code bytes} to {@code target} via a temp file and an atomic move, so a partial policy
     * never lands. With {@code overwrite} false the move refuses an existing target (no
     * {@code REPLACE_EXISTING}), surfacing {@link FileAlreadyExistsException} for the {@code policy_exists}
     * result; with it true the target is replaced.
     */
    static void atomicWrite(Path target, byte[] bytes, boolean overwrite) throws IOException {
        Path normalized = target.toAbsolutePath().normalize();
        Path parent = normalized.getParent();
        if (parent == null) {
            throw new IOException("policy path has no parent directory: " + normalized);
        }
        if (!overwrite && Files.exists(normalized)) {
            throw new FileAlreadyExistsException(normalized.toString());
        }
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, ".project.", ".yaml.tmp");
        try {
            Files.write(temp, bytes);
            if (overwrite) {
                Files.move(temp, normalized, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(temp, normalized, StandardCopyOption.ATOMIC_MOVE);
            }
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            if (overwrite) {
                Files.move(temp, normalized, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(temp, normalized);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder out = new StringBuilder(64);
            for (byte b : hash) {
                out.append(Character.forDigit((b >>> 4) & 0xf, 16));
                out.append(Character.forDigit(b & 0xf, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }


    static CallToolResult run(ToolContext ctx, Map<String, Object> arguments, boolean requirePolicy) {
        String configured = Tools.optString(arguments, "policy_path");
        final Path explicit;
        if (configured == null) {
            explicit = null;
        } else {
            try {
                explicit = Path.of(configured);
            } catch (InvalidPathException e) {
                return Tools.ok(invalidPathResult(configured, e.getMessage()));
            }
        }

        // Only take small immutable coordinates from the live model while on the EDT. Parsing, schema
        // validation, glob expansion, checksums, and all filesystem reads happen after compute returns.
        PolicyContext live = ctx.access().compute(ProjectPolicyTools::capture);
        ProjectPolicy policy = ProjectPolicyLoader.load(explicit, live.documentPath,
                live.activeOntologyIri, live.installedReasoners);
        boolean compatibility = ctx.controller() == null
                || ctx.controller().isUnrestrictedNoPolicyPathsAllowed();
        Map<String, Object> result = toJson(policy, live, requirePolicy, compatibility);
        appendOwnerProviderWarnings(result, policy);
        return Tools.ok(result);
    }

    @SuppressWarnings("unchecked")
    static void appendOwnerProviderWarnings(Map<String, Object> result, ProjectPolicy policy) {
        if (policy == null || !policy.loaded()
                || !policy.valid() || providerCount(policy) == 0) {
            return;
        }
        List<Map<String, Object>> errors = (List<Map<String, Object>>) result.get("errors");
        List<Map<String, Object>> warnings = (List<Map<String, Object>>) result.get("warnings");
        try {
            appendOwnerProviderWarnings(result, policy, new ProviderConfigurationStore().load());
            return;
        } catch (ProviderFailure failure) {
            warnings.add(new PolicyIssue("warning", "provider_configuration_unavailable",
                    "external_terms.providers",
                    "Owner terminology registry settings could not be read (" + failure.code()
                            + "). Review Preferences ▸ MCP ▸ Externals.").toJson());
        }
        capPublicIssues(errors, warnings);
    }

    @SuppressWarnings("unchecked")
    static void appendOwnerProviderWarnings(Map<String, Object> result, ProjectPolicy policy,
            io.github.hakjuoh.protege_mcp.external.ProviderOwnerConfig owner) {
        List<Map<String, Object>> errors = (List<Map<String, Object>>) result.get("errors");
        List<Map<String, Object>> warnings = (List<Map<String, Object>>) result.get("warnings");
        ProviderPolicyBindings.warnings(policy, owner).stream()
                .map(PolicyIssue::toJson).forEach(warnings::add);
        capPublicIssues(errors, warnings);
    }

    private static int providerCount(ProjectPolicy policy) {
        Object external = policy.effective().get("external_terms");
        if (!(external instanceof Map<?, ?> map)) return 0;
        Object providers = map.get("providers");
        return providers instanceof List<?> list ? list.size() : 0;
    }

    static PolicyContext capture(org.protege.editor.owl.model.OWLModelManager mm) {
        OWLOntology active = mm.getActiveOntology();
        String ontologyIri = active.getOntologyID().getOntologyIRI().orNull() == null ? null
                : active.getOntologyID().getOntologyIRI().orNull().toString();
        File document = SidecarPaths.toFile(mm.getOWLOntologyManager().getOntologyDocumentIRI(active));
        List<String> reasoners = new ArrayList<>();
        String selectedReasoner = selectedReasoner(mm);
        try {
            for (var info : mm.getOWLReasonerManager().getInstalledReasonerFactories()) {
                if (info.getReasonerName() != null) {
                    reasoners.add(info.getReasonerName());
                }
            }
        } catch (RuntimeException unavailableInHeadlessAdapter) {
            // The live adapter supplies the registry. A partial/headless adapter has no installed plugin
            // registry; required-reasoner policy then correctly validates as unavailable.
        }
        Collections.sort(reasoners, String.CASE_INSENSITIVE_ORDER);
        io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshot = null;
        try {
            snapshot = io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory
                    .snapshot(active);
        } catch (RuntimeException snapshotUnavailable) {
            // Identity-only scaffold fallback; crate content generation needs no snapshot here.
        }
        return new PolicyContext(document == null ? null : document.toPath(), ontologyIri,
                reasoners, selectedReasoner, snapshot);
    }

    static String selectedReasoner(org.protege.editor.owl.model.OWLModelManager mm) {
        try {
            String selectedId = mm.getOWLReasonerManager().getCurrentReasonerFactoryId();
            if (selectedId != null) {
                for (var info : mm.getOWLReasonerManager().getInstalledReasonerFactories()) {
                    if (selectedId.equals(info.getReasonerId())) {
                        return info.getReasonerName();
                    }
                }
            }
            return mm.getOWLReasonerManager().getCurrentReasonerName();
        } catch (RuntimeException unavailableInHeadlessAdapter) {
            return null;
        }
    }

    static Map<String, Object> toJson(ProjectPolicy policy, PolicyContext live,
            boolean requirePolicy, boolean unrestrictedNoPolicyPaths) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("policy_loaded", policy.loaded());
        json.put("valid", policy.valid());
        json.put("discovery", policy.discovery());
        json.put("path_mode", policy.loaded() ? "policy_confined"
                : unrestrictedNoPolicyPaths ? "legacy_local_admin_unrestricted" : "policy_required");
        json.put("active_ontology_iri", live.activeOntologyIri);
        if (live.documentPath != null) {
            json.put("document_path", live.documentPath.toString());
        }
        if (policy.path() != null) {
            json.put("policy_path", policy.path().toString());
        }
        if (policy.projectRoot() != null) {
            json.put("project_root", policy.projectRoot().toString());
        }
        if (policy.digest() != null) {
            json.put("policy_digest", policy.digest());
        }
        if (!policy.effective().isEmpty()) {
            if (policy.pluginVersion() != null) {
                json.put("plugin_version", policy.pluginVersion());
            }
            json.put("policy", policy.effective());
        }
        Map<String, List<String>> assetJson = new LinkedHashMap<>();
        policy.assets().forEach((key, paths) -> assetJson.put(key,
                paths.stream().map(Path::toString).toList()));
        json.put("resolved_assets", assetJson);

        List<Map<String, Object>> errors = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();
        if (requirePolicy && !policy.loaded()) {
            errors.add(new PolicyIssue("error", "policy_not_found", null,
                    "No project policy was discovered; pass policy_path or add "
                            + ProjectPolicyLoader.DEFAULT_RELATIVE_PATH + ".").toJson());
            json.put("valid", false);
        }
        if (policy.loaded() && live.activeOntologyIri == null) {
            errors.add(new PolicyIssue("error", "active_ontology_anonymous", "root_ontology",
                    "The active ontology has no ontology IRI, so policy root_ontology cannot be verified.")
                    .toJson());
            json.put("valid", false);
        }
        for (PolicyIssue issue : policy.issues()) {
            ("error".equals(issue.severity()) ? errors : warnings).add(issue.toJson());
        }
        capPublicIssues(errors, warnings);
        json.put("errors", errors);
        json.put("warnings", warnings);
        return json;
    }

    private static void capPublicIssues(List<Map<String, Object>> errors,
            List<Map<String, Object>> warnings) {
        if (errors.size() + warnings.size() <= ProjectPolicyLoader.MAX_POLICY_ISSUES) return;
        int retained = ProjectPolicyLoader.MAX_POLICY_ISSUES - 1;
        while (errors.size() > retained) errors.remove(errors.size() - 1);
        while (errors.size() + warnings.size() > retained) warnings.remove(warnings.size() - 1);
        errors.add(new PolicyIssue("error", "policy_issues_truncated", null,
                "Policy validation produced more than " + ProjectPolicyLoader.MAX_POLICY_ISSUES
                        + " issues; remaining issues were omitted.").toJson());
    }

    private static Map<String, Object> invalidPathResult(String configured, String message) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("policy_loaded", true);
        json.put("valid", false);
        json.put("discovery", "explicit");
        json.put("path_mode", "policy_confined");
        json.put("resolved_assets", Collections.emptyMap());
        json.put("errors", List.of(new PolicyIssue("error", "policy_path_invalid", "policy_path",
                "Invalid policy_path '" + configured + "': " + message).toJson()));
        json.put("warnings", Collections.emptyList());
        return json;
    }

    static record PolicyContext(Path documentPath, String activeOntologyIri,
            List<String> installedReasoners, String selectedReasoner,
            io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshot) {

        PolicyContext(Path documentPath, String activeOntologyIri,
                List<String> installedReasoners, String selectedReasoner) {
            this(documentPath, activeOntologyIri, installedReasoners, selectedReasoner, null);
        }
    }
}
