package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.protege.editor.owl.model.OWLModelManager;

import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.template.OttrTemplateParser;
import io.github.hakjuoh.protege_mcp.template.RobotTemplateParser;
import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostics;
import io.github.hakjuoh.protege_mcp.template.TemplateDocument;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;
import io.github.hakjuoh.protege_mcp.template.TemplateProfile;
import io.github.hakjuoh.protege_mcp.template.TemplateToolService;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Live Protege adapter for deterministic ontology template inspection, compilation, and change-set preview. */
public final class TemplateTools {

    private TemplateTools() {
    }

    public static void register(ToolRegistry tools, ToolContext context) {
        tools.tool("inspect_ontology_template",
                (exchange, request) -> inspect(context, exchange, request));
        tools.tool("compile_ontology_template",
                (exchange, request) -> compile(context, exchange, request));
        tools.tool("preview_ontology_template",
                (exchange, request) -> preview(context, exchange, request));
    }

    private static CallToolResult inspect(ToolContext context, McpSyncServerExchange exchange,
            CallToolRequest request) {
        Map<String, Object> args = Tools.args(request);
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(context, exchange,
                Tools.optString(args, "policy_path"));
        DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);

        String sourceArg = Tools.reqString(args, "source");
        Path root = requireTemplateRoot(rules);
        Path sourcePath = resolveConfinedSource(sourceArg, root);

        try {
            SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                    root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES);
            String formatArg = Tools.optString(args, "format");
            Map<String, String> prefixMap = collectPrefixes(context, rules.policy());
            TemplateToolService.InspectResult inspected = TemplateToolService.inspect(
                    sourceArg, captured.bytes(), sourcePath.toString(), formatArg, prefixMap);
            return Tools.ok(inspected.response());
        } catch (IOException e) {
            throw new ToolArgException("template_io_error", "Failed to read template source: " + e.getMessage(), false);
        }
    }

    private static CallToolResult compile(ToolContext context, McpSyncServerExchange exchange,
            CallToolRequest request) {
        Map<String, Object> args = Tools.args(request);
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(context, exchange,
                Tools.optString(args, "policy_path"));
        DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);

        try {
            String sourceArg = Tools.reqString(args, "source");
            boolean dryRun = Tools.optBool(args, "dry_run", true);
            String outputArg = Tools.optString(args, "output");
            if (!dryRun && outputArg != null) {
                DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_WRITE);
            }

            Path root = requireTemplateRoot(rules);
            Path sourcePath = resolveConfinedSource(sourceArg, root);
            SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                    root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES);
            String formatArg = Tools.optString(args, "format");
            Map<String, String> prefixMap = collectPrefixes(context, rules.policy());
            int limit = Tools.optInt(args, "limit", TemplateLimits.MAX_OPERATIONS);
            if (limit < 1 || limit > TemplateLimits.MAX_OPERATIONS) {
                throw new ToolArgException("invalid_limit",
                        "Parameter 'limit' must be between 1 and " + TemplateLimits.MAX_OPERATIONS + ".",
                        Map.of("effects_prevented", true), false);
            }
            Path outputResolved = (!dryRun && outputArg != null)
                    ? resolveConfinedDestination(outputArg, root) : null;
            try {
                TemplateToolService.CompileResult compiled = TemplateToolService.compile(
                        sourceArg, captured.bytes(), sourcePath.toString(), formatArg,
                        prefixMap, limit, dryRun, outputArg, root, outputResolved);
                return Tools.ok(compiled.response());
            } catch (TemplateToolService.ArtifactExistsException exists) {
                throw new ToolArgException("output_exists", exists.getMessage(), exists.details(), false);
            } catch (IOException writeFailure) {
                if (outputResolved != null) {
                    throw new ToolArgException("template_io_error",
                            "Failed to write compiled template artifact: " + writeFailure.getMessage(),
                            false);
                }
                throw writeFailure;
            }
        } catch (ToolArgException e) {
            if ("template_io_error".equals(e.code())
                    && e.getMessage() != null
                    && e.getMessage().startsWith("Failed to write compiled template artifact:")) {
                throw e;
            }
            throw withEffectsPrevented(e);
        } catch (IOException e) {
            throw new ToolArgException("template_io_error",
                    "Failed to compile template: " + e.getMessage(),
                    Map.of("effects_prevented", true), false);
        }
    }

    private static CallToolResult preview(ToolContext context, McpSyncServerExchange exchange,
            CallToolRequest request) {
        Map<String, Object> args = Tools.args(request);
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(context, exchange,
                Tools.optString(args, "policy_path"));
        DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);

        String sourceArg = Tools.reqString(args, "source");
        Path root = requireTemplateRoot(rules);
        Path sourcePath = resolveConfinedSource(sourceArg, root);
        boolean strict = Tools.optBool(args, "strict", false);

        try {
            SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                    root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES);
            String formatArg = Tools.optString(args, "format");
            TemplateProfile profile = TemplateProfile.resolve(formatArg, sourcePath.toString());
            TemplateDocument doc = profile == TemplateProfile.OTTR_1_0
                    ? OttrTemplateParser.parse(captured.bytes(), sourcePath.toString())
                    : RobotTemplateParser.parse(captured.bytes(), sourcePath.toString());

            Map<String, String> prefixMap = collectPrefixes(context, rules.policy());
            // The preview planner has a stricter transport bound than offline compilation. Keep
            // the compiler bound aligned so an oversized template returns a diagnostic here rather
            // than doing QC work only to be rejected later by ChangePlanner.
            TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, prefixMap,
                    ChangePlanner.MAX_OPERATIONS);

            TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());
            if (!compiled.success()) {
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("source", sourceArg);
                failure.put("format", doc.profile().id());
                failure.put("template_digest", doc.templateDigest());
                failure.put("compiled", false);
                failure.put("diagnostics", rendered.diagnostics());
                failure.put("diagnostics_truncated", rendered.truncated());
                throw ToolArgException.prevented("template_compilation_failed",
                        "Template compilation failed with diagnostic errors.", failure);
            }

            Map<String, Object> replayArguments = new LinkedHashMap<>();
            replayArguments.put("source", sourceArg);
            replayArguments.put("template_digest", doc.templateDigest());
            replayArguments.put("format", doc.profile().id());
            replayArguments.put("compiler_version", compiled.compilerVersion());
            replayArguments.put("operations", compiled.operations());
            replayArguments.put("strict", strict);

            Map<String, Object> previewArguments = new LinkedHashMap<>(args);
            previewArguments.put("operations", compiled.operations());
            previewArguments = rules.authorizedPolicyArguments(previewArguments);

            Map<String, Object> extraResultFields = new LinkedHashMap<>();
            extraResultFields.put("source", sourceArg);
            extraResultFields.put("format", doc.profile().id());
            extraResultFields.put("template_digest", doc.templateDigest());
            extraResultFields.put("compiler_version", compiled.compilerVersion());
            extraResultFields.put("diagnostics", rendered.diagnostics());
            extraResultFields.put("diagnostics_truncated", rendered.truncated());

            CallToolResult previewResult = ChangeSetTools.previewPrepared(
                    context,
                    previewArguments,
                    mm -> ChangePlanner.plan(mm, compiled.operations(), strict),
                    TEMPLATE_RECIPE,
                    replayArguments,
                    null,
                    extraResultFields,
                    rules
            );
            String postQcDigest;
            try {
                postQcDigest = SecureProjectFileReader.digest(
                        root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES).replaceFirst("^sha256:", "");
            } catch (IOException | RuntimeException failure) {
                discardPreviewEntry(context, previewResult);
                throw new ToolArgException("template_io_error",
                        "Failed to re-verify template source after preview preflight: "
                                + failure.getMessage(),
                        Map.of("effects_prevented", true), false);
            }
            if (!doc.templateDigest().equals(postQcDigest)) {
                discardPreviewEntry(context, previewResult);
                throw new ToolArgException("template_source_conflict",
                        "Template source changed while preview preflight was running.",
                        Map.of("source", sourceArg,
                                "expected_template_digest", doc.templateDigest(),
                                "current_template_digest", postQcDigest,
                                "effects_prevented", true),
                        false);
            }
            return previewResult;
        } catch (IOException e) {
            throw ToolArgException.prevented("template_io_error",
                    "Failed to preview template: " + e.getMessage(), Map.of());
        }
    }

    private static Map<String, String> collectPrefixes(ToolContext context, ProjectPolicy policy) {
        Map<String, String> prefixMap = new LinkedHashMap<>();
        if (context.access() != null) {
            try {
                Map<String, String> ontPrefixes = context.access().compute(mm -> {
                    OWLOntology ont = mm.getActiveOntology();
                    if (ont != null) {
                        OWLDocumentFormat format = mm.getOWLOntologyManager().getOntologyFormat(ont);
                        if (format instanceof PrefixDocumentFormat pFormat) {
                            return new LinkedHashMap<>(pFormat.getPrefixName2PrefixMap());
                        }
                    }
                    return Collections.emptyMap();
                });
                if (ontPrefixes != null) {
                    for (Map.Entry<String, String> e : ontPrefixes.entrySet()) {
                        if (e.getKey() != null && e.getValue() != null) {
                            prefixMap.put(normalizePrefixKey(e.getKey()), e.getValue());
                        }
                    }
                }
            } catch (Exception failure) {
                throw new ToolArgException("prefix_read_failed",
                        "Failed to read the active ontology prefix map safely.",
                        Map.of("failure_type", failure.getClass().getSimpleName()), false);
            }
        }
        if (policy != null && policy.effective() != null && policy.effective().get("prefixes") instanceof Map<?, ?> pMap) {
            for (Map.Entry<?, ?> e : pMap.entrySet()) {
                if (e.getKey() instanceof String k && e.getValue() instanceof String v) {
                    prefixMap.put(normalizePrefixKey(k), v);
                }
            }
        }
        return prefixMap;
    }

    private static String normalizePrefixKey(String key) {
        return key.endsWith(":") ? key.substring(0, key.length() - 1) : key;
    }

    private static Path requireTemplateRoot(DirectAccessPolicy.Rules rules) {
        ProjectPolicy policy = rules == null ? null : rules.policy();
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            throw new ToolArgException("invalid_project_policy",
                    "Template tools require a loaded, valid project policy with a canonical root.",
                    false);
        }
        try {
            return policy.projectRoot().toRealPath();
        } catch (IOException e) {
            throw new ToolArgException("invalid_project_policy",
                    "The project policy root could not be resolved safely.", false);
        }
    }

    private static Path resolveConfinedSource(String configured, Path root) {
        Path raw = Path.of(configured);
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        if (Files.isSymbolicLink(candidate)) {
            throw new ToolArgException("symlink_forbidden", "Template source cannot be a symbolic link.", false);
        }
        try {
            if (!Files.exists(candidate)) {
                throw new ToolArgException("file_not_found", "Template source file does not exist: " + configured, false);
            }
            Path real = candidate.toRealPath();
            if (!real.startsWith(root.toRealPath()) || !Files.isRegularFile(real)) {
                throw new ToolArgException("project_containment_violation", "Template source is outside project root or not a regular file.", false);
            }
            return real;
        } catch (IOException e) {
            throw new ToolArgException("io_error", "Failed to resolve template path: " + e.getMessage(), false);
        }
    }

    private static Path resolveConfinedDestination(String configured, Path root) {
        Path raw = Path.of(configured);
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        Path parent = candidate.getParent();
        if (parent == null || Files.isSymbolicLink(parent) || Files.isSymbolicLink(candidate)) {
            throw new ToolArgException("invalid_destination", "Destination has no safe parent directory.", false);
        }
        try {
            Path realParent = parent.toRealPath();
            if (!realParent.startsWith(root.toRealPath())) {
                throw new ToolArgException("project_containment_violation", "Destination is outside project root.", false);
            }
            return realParent.resolve(candidate.getFileName());
        } catch (IOException e) {
            throw new ToolArgException("io_error", "Failed to resolve destination path: " + e.getMessage(), false);
        }
    }

    static final ChangeSetRecipe TEMPLATE_RECIPE = new ChangeSetRecipe() {
        @Override
        public ChangePlanner.Plan plan(OWLModelManager modelManager,
                Map<String, Object> replayArguments) {
            List<Map<String, Object>> operations = Tools.objList(replayArguments, "operations");
            boolean strict = Tools.optBool(replayArguments, "strict", false);
            return ChangePlanner.plan(modelManager, operations, strict);
        }

        @Override
        public CallToolResult customRebase(
                ToolContext ctx,
                io.modelcontextprotocol.server.McpSyncServerExchange ex,
                ChangeSetStore.Entry source,
                DirectAccessPolicy.Rules rules,
                Map<String, Object> previewArguments) {
            DirectAccessPolicy.requireCapability(ex, DirectAccessPolicy.PROJECT_READ);
            return rebaseTemplate(ctx, source, rules, previewArguments);
        }

        @Override
        public PreCommitConflict verifyBeforeCommit(ChangeSetStore.Entry entry, ProjectPolicy policy) {
            Map<String, Object> conflict = verifySourceDigest(entry, policy);
            return conflict == null ? null : new PreCommitConflict("template_source_conflict", conflict);
        }
    };

    /**
     * Recheck the exact source bytes captured by a live template preview immediately before commit.
     * A change-set contains operations, not a live file handle, so the source digest is the only
     * safe way to prevent an edited template from being applied under an old review.
     */
    static Map<String, Object> verifySourceDigest(ChangeSetStore.Entry entry, ProjectPolicy policy) {
        if (entry == null || entry.plannerArguments == null) {
            return null;
        }
        String source = Tools.optString(entry.plannerArguments, "source");
        String expected = Tools.optString(entry.plannerArguments, "template_digest");
        String compilerVersion = Tools.optString(entry.plannerArguments, "compiler_version");
        String format = Tools.optString(entry.plannerArguments, "format");
        if (source == null || expected == null) {
            return Map.of("reason", "template preview does not contain a source digest");
        }
        try {
            if (format == null || TemplateProfile.parse(format) == TemplateProfile.AUTO) {
                return Map.of("source", source, "reason", "template preview contains invalid format profile");
            }
        } catch (IllegalArgumentException invalidFormat) {
            return Map.of("source", source, "reason", "template preview contains invalid format profile");
        }
        if (!java.util.Objects.equals(TemplateCompiler.COMPILER_VERSION, compilerVersion)) {
            return Map.of("source", source, "expected_compiler_version", compilerVersion,
                    "current_compiler_version", TemplateCompiler.COMPILER_VERSION);
        }
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            return Map.of("source", source,
                    "reason", "template verification requires a loaded, valid project policy with a canonical root");
        }
        Path root = policy.projectRoot();
        try {
            root = root.toRealPath();
            Path raw = Path.of(source);
            Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
            if (Files.isSymbolicLink(candidate)) {
                return Map.of("source", source, "reason", "template source became a symbolic link");
            }
            String currentDigest = SecureProjectFileReader.digest(
                    root, candidate, TemplateLimits.MAX_SOURCE_BYTES).replaceFirst("^sha256:", "");
            if (!expected.equals(currentDigest)) {
                return Map.of("source", source, "expected_template_digest", expected,
                        "current_template_digest", currentDigest);
            }
            return null;
        } catch (IOException | RuntimeException failure) {
            return Map.of("source", source,
                    "reason", "template source could not be re-read safely: "
                            + (failure.getMessage() == null ? failure.getClass().getSimpleName()
                                    : failure.getMessage()));
        }
    }

    static CallToolResult rebaseTemplate(ToolContext context, ChangeSetStore.Entry source,
            DirectAccessPolicy.Rules rules, Map<String, Object> previewArguments) {
        String id = source.id;
        ProjectPolicy policy = rules == null ? null : rules.policy();
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            Map<String, Object> refused = new LinkedHashMap<>();
            refused.put("change_set_id", id);
            refused.put("rebased", false);
            refused.put("error_code", "template_source_conflict");
            refused.put("reason", "template rebase requires a loaded, valid project policy with a canonical root");
            return Tools.ok(refused);
        }
        String sourceArg = Tools.optString(source.plannerArguments, "source");
        String expectedDigest = Tools.optString(source.plannerArguments, "template_digest");
        String compilerVersion = Tools.optString(source.plannerArguments, "compiler_version");
        String formatArg = Tools.optString(source.plannerArguments, "format");
        boolean strict = Tools.optBool(source.plannerArguments, "strict", false);
        if (sourceArg == null || expectedDigest == null) {
            Map<String, Object> refused = new LinkedHashMap<>();
            refused.put("change_set_id", id);
            refused.put("rebased", false);
            refused.put("error_code", "template_source_conflict");
            refused.put("reason", "template preview does not contain a source digest");
            return Tools.ok(refused);
        }
        if (!java.util.Objects.equals(TemplateCompiler.COMPILER_VERSION, compilerVersion)) {
            Map<String, Object> refused = new LinkedHashMap<>();
            refused.put("change_set_id", id);
            refused.put("rebased", false);
            refused.put("error_code", "template_source_conflict");
            refused.put("source", sourceArg);
            refused.put("expected_compiler_version", compilerVersion);
            refused.put("current_compiler_version", TemplateCompiler.COMPILER_VERSION);
            return Tools.ok(refused);
        }
        try {
            Path root = requireTemplateRoot(rules);
            Path sourcePath = resolveConfinedSource(sourceArg, root);
            SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                    root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES);
            TemplateProfile profile = TemplateProfile.parse(formatArg);
            if (profile == TemplateProfile.AUTO) {
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("change_set_id", id);
                refused.put("rebased", false);
                refused.put("error_code", "template_source_conflict");
                refused.put("source", sourceArg);
                refused.put("reason", "template preview contains invalid format profile");
                return Tools.ok(refused);
            }
            TemplateDocument doc = profile == TemplateProfile.OTTR_1_0
                    ? OttrTemplateParser.parse(captured.bytes(), sourcePath.toString())
                    : RobotTemplateParser.parse(captured.bytes(), sourcePath.toString());
            if (!expectedDigest.equals(doc.templateDigest())) {
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("change_set_id", id);
                refused.put("rebased", false);
                refused.put("error_code", "template_source_conflict");
                refused.put("source", sourceArg);
                refused.put("expected_template_digest", expectedDigest);
                refused.put("current_template_digest", doc.templateDigest());
                return Tools.ok(refused);
            }
            Map<String, String> prefixMap = collectPrefixes(context, policy);
            TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, prefixMap,
                    ChangePlanner.MAX_OPERATIONS);
            TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());
            if (!compiled.success()) {
                Map<String, Object> failed = new LinkedHashMap<>();
                failed.put("change_set_id", id);
                failed.put("rebased", false);
                failed.put("error_code", "rebase_failed");
                failed.put("reason", "Template compilation failed during rebase.");
                failed.put("diagnostics", rendered.diagnostics());
                failed.put("diagnostics_truncated", rendered.truncated());
                failed.put("base_revision", RevisionTools.revisionJson(source.baseRevision));
                return Tools.ok(failed);
            }

            Map<String, Object> replayArguments = new LinkedHashMap<>();
            replayArguments.put("source", sourceArg);
            replayArguments.put("template_digest", doc.templateDigest());
            replayArguments.put("format", doc.profile().id());
            replayArguments.put("compiler_version", compiled.compilerVersion());
            replayArguments.put("operations", compiled.operations());
            replayArguments.put("strict", strict);

            Map<String, Object> refreshedPreview = new LinkedHashMap<>(previewArguments);
            refreshedPreview.put("operations", compiled.operations());
            refreshedPreview = rules.authorizedPolicyArguments(refreshedPreview);

            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("rebased_from", id);
            extra.put("resolution_verified", true);
            extra.put("source", sourceArg);
            extra.put("format", doc.profile().id());
            extra.put("template_digest", doc.templateDigest());
            extra.put("compiler_version", compiled.compilerVersion());
            extra.put("diagnostics", rendered.diagnostics());
            extra.put("diagnostics_truncated", rendered.truncated());

            CallToolResult previewResult = ChangeSetTools.previewPrepared(
                    context,
                    refreshedPreview,
                    mm -> ChangePlanner.plan(mm, compiled.operations(), strict),
                    TEMPLATE_RECIPE,
                    replayArguments,
                    source,
                    extra,
                    rules);
            String postQcDigest;
            try {
                postQcDigest = SecureProjectFileReader.digest(
                        root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES).replaceFirst("^sha256:", "");
            } catch (IOException | RuntimeException failure) {
                discardPreviewEntry(context, previewResult);
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("change_set_id", id);
                refused.put("rebased", false);
                refused.put("error_code", "template_source_conflict");
                refused.put("source", sourceArg);
                refused.put("reason", "template source could not be re-read after rebase preflight: "
                        + (failure.getMessage() == null ? failure.getClass().getSimpleName()
                                : failure.getMessage()));
                return Tools.ok(refused);
            }
            if (!doc.templateDigest().equals(postQcDigest)) {
                discardPreviewEntry(context, previewResult);
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("change_set_id", id);
                refused.put("rebased", false);
                refused.put("error_code", "template_source_conflict");
                refused.put("source", sourceArg);
                refused.put("expected_template_digest", doc.templateDigest());
                refused.put("current_template_digest", postQcDigest);
                return Tools.ok(refused);
            }
            return previewResult;
        } catch (ToolArgException e) {
            if ("template_source_conflict".equals(e.code()) || "symlink_forbidden".equals(e.code())
                    || "file_not_found".equals(e.code())
                    || "project_containment_violation".equals(e.code())) {
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("change_set_id", id);
                refused.put("rebased", false);
                refused.put("error_code", "template_source_conflict");
                refused.put("source", sourceArg);
                refused.put("reason", e.getMessage());
                return Tools.ok(refused);
            }
            Map<String, Object> failed = new LinkedHashMap<>();
            failed.put("change_set_id", id);
            failed.put("rebased", false);
            failed.put("error_code", "rebase_failed");
            failed.put("reason", e.getMessage());
            failed.put("base_revision", RevisionTools.revisionJson(source.baseRevision));
            return Tools.ok(failed);
        } catch (IOException | IllegalArgumentException failure) {
            Map<String, Object> refused = new LinkedHashMap<>();
            refused.put("change_set_id", id);
            refused.put("rebased", false);
            refused.put("error_code", "template_source_conflict");
            refused.put("source", sourceArg);
            refused.put("reason", "template source could not be re-read safely: "
                    + (failure.getMessage() == null ? failure.getClass().getSimpleName()
                            : failure.getMessage()));
            return Tools.ok(refused);
        }
    }

    private static void discardPreviewEntry(ToolContext context, CallToolResult previewResult) {
        if (previewResult != null
                && previewResult.structuredContent() instanceof Map<?, ?> sc
                && sc.get("change_set_id") instanceof String csId) {
            context.changeSets().discard(csId);
        }
    }

    private static ToolArgException withEffectsPrevented(ToolArgException e) {
        if (Boolean.TRUE.equals(e.details().get("effects_prevented"))) {
            return e;
        }
        Map<String, Object> details = new LinkedHashMap<>(e.details());
        details.put("effects_prevented", true);
        ToolArgException wrapped = new ToolArgException(
                e.code(), e.getMessage(), details, e.retryable(), e.secretCanaries());
        wrapped.initCause(e);
        return wrapped;
    }
}
