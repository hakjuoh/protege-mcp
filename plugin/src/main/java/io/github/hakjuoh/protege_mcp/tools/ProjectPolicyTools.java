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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.contracts.api.ProjectPolicyToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaCustomizer;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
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
public final class ProjectPolicyTools implements ProjectPolicyToolApi {

    private static final Object[] POLICY_WRITE_LOCKS = writeLocks();

    private final ToolContext ctx;

    ProjectPolicyTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new ProjectPolicyTools(ctx));
    }

    // ---- Live-Only Records for write_project_policy ----

    /** Preserves the authoritative external_terms.providers schema inside open policy patch objects. */
    static final class PolicyPatchSchemaCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            Map<String, Object> providerProps = new LinkedHashMap<>();
            providerProps.put("id", Map.of(
                    "type", "string", "minLength", 1, "maxLength", 64,
                    "pattern", "^[a-z][a-z0-9_-]{0,63}$",
                    "description", "Stable project provider id; use id, never provider_id."));
            providerProps.put("profile", Map.of(
                    "type", "string", "enum", List.of("ols4", "ontoportal"),
                    "description", "BioPortal, AgroPortal, IndustryPortal, and MatPortal use ontoportal; EMBL-EBI OLS uses ols4."));
            providerProps.put("enabled", Map.of("type", "boolean"));
            providerProps.put("origin_alias", Map.of(
                    "type", "string", "minLength", 1, "maxLength", 64,
                    "pattern", "^[a-z][a-z0-9_-]{0,63}$",
                    "description", "Opaque alias already present in the owner registry; never put an endpoint here."));
            providerProps.put("credential_id", Map.of(
                    "type", "string", "minLength", 1, "maxLength", 64,
                    "pattern", "^[A-Za-z][A-Za-z0-9._-]{0,63}$",
                    "description", "Opaque owner credential reference. Required for ontoportal; omit for an anonymous ols4 binding."));
            providerProps.put("ontologies", Map.of(
                    "type", "array", "maxItems", 64, "uniqueItems", true,
                    "items", Map.of("type", "string", "pattern", "^[A-Za-z][A-Za-z0-9_.-]{0,63}$")));
            providerProps.put("languages", Map.of(
                    "type", "array", "maxItems", 16, "uniqueItems", true,
                    "items", Map.of("type", "string", "maxLength", 64,
                            "pattern", "^[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*$")));
            providerProps.put("ttl_seconds", Map.of("type", "integer", "minimum", 0, "maximum", 86400));
            providerProps.put("freshness", Map.of("type", "string", "enum", List.of("cache_ok", "fresh_required")));
            providerProps.put("required_evidence_for", Map.of(
                    "type", "array", "uniqueItems", true,
                    "items", Map.of("type", "string", "enum", List.of("reuse", "mint", "provider_evidence"))));
            providerProps.put("max_results", Map.of("type", "integer", "minimum", 1, "maximum", 100));

            Map<String, Object> providerItem = new LinkedHashMap<>();
            providerItem.put("type", "object");
            providerItem.put("required", List.of("id", "profile", "enabled", "origin_alias"));
            providerItem.put("additionalProperties", false);
            providerItem.put("properties", providerProps);
            providerItem.put("anyOf", List.of(
                    Map.of("type", "object",
                            "properties", Map.of("profile", Map.of("const", "ols4")),
                            "required", List.of("profile")),
                    Map.of("type", "object",
                            "properties", Map.of(
                                    "profile", Map.of("const", "ontoportal"),
                                    "credential_id", Map.of("type", "string")),
                            "required", List.of("profile", "credential_id"))));

            Map<String, Object> providersField = new LinkedHashMap<>();
            providersField.put("type", "array");
            providersField.put("description",
                    "Complete provider declaration list. Use {id, profile, enabled, origin_alias} "
                            + "and credential_id whenever profile is ontoportal.");
            providersField.put("maxItems", 16);
            providersField.put("uniqueItems", true);
            providersField.put("items", providerItem);

            Map<String, Object> externalTerms = new LinkedHashMap<>();
            externalTerms.put("type", "object");
            externalTerms.put("description",
                    "External terminology policy section. The providers array replaces the existing array.");
            externalTerms.put("properties", Map.of("providers", providersField));
            externalTerms.put("additionalProperties", false);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("type", "object");
            out.put("properties", Map.of("external_terms", externalTerms));
            out.put("additionalProperties", true);
            return ImmutableJson.map(out);
        }
    }

    record WriteProjectPolicyInput(
            @Param(description = "Complete authored project policy YAML content. Mutually exclusive with patch and scaffold.")
            String yaml,

            @Param(description = "When true, generate a commented, schema-valid neutral starter .protege-mcp/project.yaml. Mutually exclusive with yaml and patch.")
            Boolean scaffold,

            @JsonProperty("project_id")
            @Param(description = "Optional project identifier used when scaffold=true.")
            String projectId,

            @Param(description = "Recursive partial update for any policy field. Object values merge, arrays/scalars replace, and null removes a field.")
            @SchemaCustomizer.Use(PolicyPatchSchemaCustomizer.class)
            Map<String, Object> patch,

            @Param(description = "Explicit project-relative or absolute policy path to write. Default: .protege-mcp/project.yaml beside the active ontology document.")
            String path,

            @Param(description = "Replace an existing file at the target path. Default true for yaml/patch, false for scaffold=true.")
            Boolean overwrite) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PolicyValidationIssueOutput(
            @Param(required = true, description = "Issue severity (error or warning).")
            String severity,

            @Param(required = true, description = "Machine-readable policy validation code.")
            String code,

            @Param(description = "Policy YAML field path.")
            String path,

            @Param(required = true, description = "Human-readable issue explanation.")
            String message) {
    }

    record PolicyCrateWarningOutput(
            @Param(required = true, description = "Machine-readable crate warning code.")
            String code,

            @Param(required = true, description = "Warning severity.")
            String severity,

            @Param(required = true, description = "Human-readable crate warning message.")
            String message) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record WriteProjectPolicyOutput(
            @Param(required = true, description = "True when the policy file was written to disk.")
            boolean written,

            @Param(required = true, description = "Resolved target policy file path.")
            String path,

            @JsonProperty("project_id")
            @Param(description = "Effective project identifier.")
            String projectId,

            @Param(description = "Written policy file size in bytes.")
            Integer bytes,

            @Param(description = "SHA-256 hex digest of the written policy file.")
            String sha256,

            @JsonProperty("policy_loaded")
            @Param(description = "Whether the candidate policy parsed and loaded.")
            Boolean policyLoaded,

            @Param(description = "Whether the candidate policy passed schema and semantic validation.")
            Boolean valid,

            @JsonProperty("policy_digest")
            @Param(description = "SHA-256 digest of the validated policy.")
            String policyDigest,

            @JsonProperty("plugin_version")
            @Param(nullable = true, description = "Plugin version recorded in the policy, or null.")
            String pluginVersion,

            @Param(description = "Blocking policy validation errors.")
            List<PolicyValidationIssueOutput> errors,

            @Param(description = "Non-blocking policy validation warnings.")
            List<PolicyValidationIssueOutput> warnings,

            @JsonProperty("error_code")
            @Param(description = "Machine-readable refusal code when written=false.")
            String errorCode,

            @Param(description = "Lifecycle or refusal note.")
            String note,

            @JsonProperty("update_mode")
            @Param(enumValues = {"replace", "patch", "scaffold"},
                    description = "Applied write mode: replace, patch, or scaffold.")
            String updateMode,

            @JsonProperty("preserved_existing_content")
            @Param(description = "True when unaffected top-level YAML sections preserved original formatting.")
            Boolean preservedExistingContent,

            @JsonProperty("created_from_template")
            @Param(description = "True when a starter policy template was built before applying patch.")
            Boolean createdFromTemplate,

            @JsonProperty("root_artifact")
            @Param(description = "Configured root ontology artifact path.")
            String rootArtifact,

            @JsonProperty("metadata_path")
            @Param(description = "Bootstrapped RO-Crate metadata path when created.")
            String metadataPath,

            @JsonProperty("metadata_created")
            @Param(description = "True when RO-Crate metadata was created during bootstrap.")
            Boolean metadataCreated,

            @JsonProperty("crate_warnings")
            @Param(description = "Non-blocking warnings about a bootstrapped/scaffolded RO-Crate.")
            List<PolicyCrateWarningOutput> crateWarnings,

            @JsonProperty("validation_hint")
            @Param(description = "Follow-up validation hints.")
            List<String> validationHint,

            @JsonProperty("external_catalog_imports")
            @Param(description = "Catalog-mapped imports outside the project root.")
            List<String> externalCatalogImports,

            @JsonProperty("recommended_project_root")
            @Param(description = "Recommended parent project root when catalog imports lie outside the current folder.")
            String recommendedProjectRoot) {
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> getProjectPolicy(GetProjectPolicyInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> arguments = Tools.toArgMap(input);
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, ex,
                Tools.optString(arguments, "policy_path"));
        boolean requirePolicy = Tools.optBool(arguments, "require_policy", false);
        return Tools.unwrap(run(ctx, rules.authorizedPolicyArguments(arguments), requirePolicy),
                Map.class);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> runProjectQc(RunProjectQcInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> arguments = Tools.toArgMap(input);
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
        CallToolResult result;
        if (hasAdHocSuiteArgs && policyPath == null) {
            DirectAccessPolicy.Rules rules = null;
            String shapes = Tools.optString(arguments, "shacl_shapes_path");
            if (shapes != null) {
                rules = DirectAccessPolicy.resolve(ctx, ex);
                arguments = new LinkedHashMap<>(arguments);
                arguments.put("shacl_shapes_path", rules.readPath(shapes).toString());
            }
            result = QcSuiteOrchestrator.runSuite(ctx, arguments, rules);
        } else {
            DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, ex, policyPath);
            result = ProjectQcTools.run(ctx, rules.authorizedPolicyArguments(arguments), true, rules);
        }
        return Tools.unwrap(result, Map.class);
    }

    @McpTool(
            tool = BuiltInTool.WRITE_PROJECT_POLICY,
            title = "Write Project Policy",
            description = "Write, patch, or scaffold a project policy file "
                    + "(.protege-mcp/project.yaml). Pass exactly one of yaml (replace full "
                    + "authored document), patch (recursive partial update), or scaffold=true "
                    + "(generate a commented, schema-valid neutral starter policy with opt-in "
                    + "RO-Crate interoperability commented out). If patch is used and no policy "
                    + "exists, a valid starter is generated in memory, the patch is applied, and "
                    + "the policy is published only after validation. Patch objects merge "
                    + "recursively, arrays and scalars replace, and null removes a field. For "
                    + "external terms, each provider row uses id, profile, enabled, origin_alias, "
                    + "and credential_id for ontoportal. Invalid input leaves existing content "
                    + "unchanged and leaves no generated policy behind.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    public WriteProjectPolicyOutput writeProjectPolicy(WriteProjectPolicyInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        // Use raw arguments map so explicit JSON nulls inside 'patch' are preserved for field deletion.
        return Tools.unwrap(writePolicy(ctx, ex, ToolRegistry.currentArguments()),
                WriteProjectPolicyOutput.class);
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
        BootstrappedCrate bootstrap = bootstrapCrateIfOptedIn(target, bytes, live, rules, ex);
        ProjectPolicy candidate;
        try {
            candidate = validateCandidate(target, bytes, live);
        } catch (IOException e) {
            bootstrap.rollback();
            return Tools.error("Could not validate project policy candidate: " + e.getMessage());
        }
        List<Map<String, Object>> errors = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();
        collectIssues(candidate, errors, warnings);
        if (!candidate.valid()) {
            bootstrap.rollback();
            return policyWriteResult(false, target, bytes, candidate, errors, warnings, updateMode,
                    false)
                    .put("error_code", "policy_invalid")
                    .put("note", "The candidate was rejected without modifying the existing policy.")
                    .result();
        }
        if (captured != null) {
            try {
                if (!captured.isCurrent()) {
                    bootstrap.rollback();
                    return policyChanged(target);
                }
                PolicySourcePin currentPin = ProjectPolicyLoader.pinCanonicalPolicy(
                        target.toAbsolutePath().normalize(),
                        ProjectPolicyLoader.canonicalProjectAnchor(target));
                byte[] currentBytes = ProjectPolicyLoader.captureStablePolicy(currentPin).bytes();
                if (!Arrays.equals(sourceBytes, currentBytes)) {
                    bootstrap.rollback();
                    return policyChanged(target);
                }
            } catch (IOException e) {
                bootstrap.rollback();
                return policyChanged(target);
            }
        }
        try {
            atomicWrite(target, bytes, overwrite);
        } catch (FileAlreadyExistsException exists) {
            bootstrap.rollback();
            return policyExists(target);
        } catch (IOException e) {
            bootstrap.rollback();
            return Tools.error("Could not write project policy: " + e.getMessage());
        }

        ProjectPolicy policy = ProjectPolicyLoader.load(target, live.documentPath(),
                live.activeOntologyIri(), live.installedReasoners());
        errors.clear();
        warnings.clear();
        collectIssues(policy, errors, warnings);
        Tools.Json ok = policyWriteResult(true, target, bytes, policy, errors, warnings,
                updateMode, false);
        bootstrap.appendResultFields(ok);
        return ok.result();
    }

    private record CrateBootstrapPlan(
            io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion version,
            String projectId,
            io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping.PolicyFallback fallback) {
    }

    private record BootstrappedCrate(
            Path metadataPath,
            Path previewPath,
            boolean createdMetadata,
            boolean createdPreview,
            byte[] metadataBytes,
            byte[] previewBytes) {

        static final BootstrappedCrate NONE = new BootstrappedCrate(null, null, false, false, null, null);

        void rollback() {
            if (previewPath != null) {
                rollbackCreatedMetadata(previewPath, createdPreview, previewBytes);
            }
            if (metadataPath != null) {
                rollbackCreatedMetadata(metadataPath, createdMetadata, metadataBytes);
            }
        }

        void appendResultFields(Tools.Json result) {
            if (metadataPath == null) {
                return;
            }
            result.put("metadata_created", createdMetadata);
            result.put("metadata_path", metadataPath.toString());
            if (createdMetadata && metadataBytes != null) {
                List<Map<String, Object>> crateWarnings =
                        io.github.hakjuoh.protege_mcp.core.crate.CrateWarnings
                                .forMetadataBytes(metadataBytes);
                if (!crateWarnings.isEmpty()) {
                    result.put("crate_warnings", crateWarnings);
                }
            }
        }
    }

    /**
     * Parse candidate YAML once and return a bootstrap plan when the candidate opts into
     * RO-Crate with the default metadata filename for a supported format (1.0–1.3).
     * Custom metadata paths or unsupported formats return {@code null} so bootstrap never
     * writes default-format bytes to custom targets.
     */
    private static CrateBootstrapPlan crateBootstrapPlan(byte[] yaml) {
        try {
            ObjectMapper mapper = io.github.hakjuoh.protege_mcp.policy.PolicyYaml
                    .readerMapper((int) io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader
                            .MAX_POLICY_BYTES);
            io.github.hakjuoh.protege_mcp.policy.PolicyYaml.rejectAliases(mapper, yaml, "policy");
            Object root = mapper.readValue(yaml, Object.class);
            if (!(root instanceof Map<?, ?> map)
                    || !(map.get("interoperability") instanceof Map<?, ?> interop)
                    || !Boolean.TRUE.equals(interop.get("ro_crate"))) {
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
            if (!version.metadataFile().equals(path)) {
                return null;
            }
            String projectId = map.get("project_id") instanceof String id && !id.isBlank()
                    ? id.trim() : null;
            io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping.PolicyFallback fallback =
                    io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping.PolicyFallback
                            .fromMetadataMap(block);
            return new CrateBootstrapPlan(version, projectId, fallback);
        } catch (IOException | RuntimeException unparsable) {
            return null;
        }
    }

    /**
     * Pre-create the default RO-Crate manifest (and companion preview when the manifest itself
     * was created) before strict candidate validation. Existing manifests are never overwritten
     * and never paired with a newly fabricated preview; any setup error rolls back cleanly.
     */
    private static BootstrappedCrate bootstrapCrateIfOptedIn(Path target, byte[] bytes,
            PolicyContext live, DirectAccessPolicy.Rules rules, McpSyncServerExchange ex) {
        CrateBootstrapPlan plan = crateBootstrapPlan(bytes);
        if (plan == null) {
            return BootstrappedCrate.NONE;
        }
        Path bootstrappedMetadata = null;
        Path bootstrappedPreview = null;
        boolean createdMetadata = false;
        boolean createdPreview = false;
        byte[] metadataBytes = null;
        byte[] previewBytes = null;
        try {
            ProjectPolicyScaffold.Scaffold scaffold = ProjectPolicyScaffold.prepare(target,
                    live.documentPath(), live.activeOntologyIri(), live.installedReasoners(),
                    live.selectedReasoner(), plan.projectId(), live.snapshot(), plan.version(),
                    plan.fallback());
            bootstrappedMetadata = authorizeDerivedTarget(rules, ex, scaffold.metadataPath());
            if (!Files.exists(bootstrappedMetadata, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                metadataBytes = scaffold.metadataBytes();
                createdMetadata = createMetadata(bootstrappedMetadata, metadataBytes);
            }
            if (createdMetadata && scaffold.previewHtmlBytes() != null) {
                bootstrappedPreview = authorizeDerivedTarget(rules, ex,
                        scaffold.projectRoot().resolve(
                                io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.PREVIEW_FILE));
                if (!Files.exists(bootstrappedPreview, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    previewBytes = scaffold.previewHtmlBytes();
                    createdPreview = createMetadata(bootstrappedPreview, previewBytes);
                }
            }
            return new BootstrappedCrate(bootstrappedMetadata, bootstrappedPreview,
                    createdMetadata, createdPreview, metadataBytes, previewBytes);
        } catch (IOException | RuntimeException unavailable) {
            if (bootstrappedPreview != null) {
                rollbackCreatedMetadata(bootstrappedPreview, createdPreview, previewBytes);
            }
            if (bootstrappedMetadata != null) {
                rollbackCreatedMetadata(bootstrappedMetadata, createdMetadata, metadataBytes);
            }
            return BootstrappedCrate.NONE;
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
        BootstrappedCrate bootstrap = bootstrapCrateIfOptedIn(target, bytes, live, rules, ex);
        ProjectPolicy candidate;
        try {
            candidate = validateCandidate(target, bytes, live);
        } catch (IOException e) {
            bootstrap.rollback();
            return Tools.error("Could not validate project policy candidate: " + e.getMessage());
        }
        List<Map<String, Object>> errors = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();
        collectIssues(candidate, errors, warnings);
        if (!candidate.valid()) {
            bootstrap.rollback();
            Tools.Json rejected = policyWriteResult(false, target, bytes, candidate, errors,
                    warnings, "patch", true)
                    .put("metadata_created", false)
                    .put("error_code", "policy_invalid")
                    .put("note", "The scaffolded candidate was rejected without creating a policy.");
            if (bootstrap.metadataPath() != null) {
                rejected.put("metadata_path", bootstrap.metadataPath().toString());
            }
            return rejected.result();
        }
        try {
            // A fresh scaffold never replaces a policy that appeared after the initial absence check.
            atomicWrite(target, bytes, false);
        } catch (FileAlreadyExistsException exists) {
            bootstrap.rollback();
            return policyChanged(target);
        } catch (IOException e) {
            bootstrap.rollback();
            return Tools.error("Could not write project policy: " + e.getMessage());
        }

        ProjectPolicy policy = ProjectPolicyLoader.load(target, live.documentPath(),
                live.activeOntologyIri(), live.installedReasoners());
        errors.clear();
        warnings.clear();
        collectIssues(policy, errors, warnings);
        Tools.Json ok = policyWriteResult(true, target, bytes, policy, errors, warnings, "patch", true)
                .put("metadata_created", bootstrap.createdMetadata())
                .put("note", "A valid policy was scaffolded and patched in one operation.");
        bootstrap.appendResultFields(ok);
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
