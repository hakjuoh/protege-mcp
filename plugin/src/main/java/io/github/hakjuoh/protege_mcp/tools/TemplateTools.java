package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.contracts.api.TemplateToolApi;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostics;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;
import io.github.hakjuoh.protege_mcp.template.TemplateToolService;
import io.github.hakjuoh.protege_mcp.template.codec.EmitOptions;
import io.github.hakjuoh.protege_mcp.template.codec.EntityReuseAnalyzer;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateContext;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateFormatRegistry;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Live Protégé adapter for unified bidirectional ontology template export, inspection,
 * verification, and change-set preview across all registered {@link TemplateFormatCodec}s.
 */
public final class TemplateTools implements TemplateToolApi {

    private final ToolContext context;

    TemplateTools(ToolContext context) {
        this.context = context;
    }

    public static void register(ToolRegistry tools, ToolContext context) {
        tools.registerAnnotated(new TemplateTools(context));
    }

    @Override
    public ExportOntologyTemplateOutput exportOntologyTemplate(ExportOntologyTemplateInput input) {
        return Tools.unwrap(export(context, ToolRegistry.currentExchange(), rawOrMapped(input)),
                ExportOntologyTemplateOutput.class);
    }

    @Override
    public InspectOntologyTemplateOutput inspectOntologyTemplate(InspectOntologyTemplateInput input) {
        return Tools.unwrap(inspect(context, ToolRegistry.currentExchange(), rawOrMapped(input)),
                InspectOntologyTemplateOutput.class);
    }

    @Override
    public PreviewOntologyTemplateOutput previewOntologyTemplate(PreviewOntologyTemplateInput input) {
        return Tools.unwrap(preview(context, ToolRegistry.currentExchange(), rawOrMapped(input)),
                PreviewOntologyTemplateOutput.class);
    }

    private static Map<String, Object> rawOrMapped(Object input) {
        Map<String, Object> raw = ToolRegistry.currentArguments();
        return raw.isEmpty() ? Tools.toArgMap(input) : raw;
    }

    /** The ontology a template is compiled against: the named target when given, else the active one. */
    static OWLOntology compileOntology(OWLModelManager mm, String targetRef) {
        if (targetRef == null || targetRef.isBlank()) {
            return mm.getActiveOntology();
        }
        OWLOntology target = OntologyDocumentTools.findLoadedOntology(mm, targetRef.trim());
        if (target == null) {
            throw new ToolArgException("Target ontology not loaded: '" + targetRef + "'.");
        }
        return target;
    }

    @SuppressWarnings("unchecked")
    private static CallToolResult export(ToolContext context, McpSyncServerExchange exchange,
            Map<String, Object> args) {
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(context, exchange,
                Tools.optString(args, "policy_path"));

        String formatArg = Tools.optString(args, "format");
        List<?> rawTargets = args.get("targets") instanceof List<?> l ? l : null;
        boolean hasFormat = formatArg != null && !formatArg.isBlank();
        boolean hasTargets = rawTargets != null && !rawTargets.isEmpty();
        if (hasFormat == hasTargets) {
            throw withEffectsPrevented(new ToolArgException("invalid_argument",
                    "Provide either 'format' or non-empty 'targets' (not both).", false));
        }

        String outputArg = Tools.optString(args, "output");
        String instancesOutputArg = Tools.optString(args, "instances_output");
        boolean writesFile = (outputArg != null && !outputArg.isBlank())
                || (instancesOutputArg != null && !instancesOutputArg.isBlank());
        if (hasTargets) {
            for (Object item : rawTargets) {
                if (item instanceof Map<?, ?> tm) {
                    if ((tm.get("output") instanceof String s && !s.isBlank())
                            || (tm.get("instances_output") instanceof String s2 && !s2.isBlank())) {
                        writesFile = true;
                        break;
                    }
                }
            }
        }
        if (writesFile) {
            DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_WRITE);
        }

        try {
            ResolvedInput resolved = resolveInput(args, rules, exchange, writesFile, true);
            Path root = resolved.projectRoot();
            String fromFormatArg = Tools.optString(args, "from_format");

            boolean extractRequested = args.get("extract_instances_from") instanceof Map<?, ?>;
            List<String> parsedExtractEntities = List.of();
            String parsedExtractRootClass = null;
            boolean parsedExtractIncludeImports = false;
            if (args.get("extract_instances_from") instanceof Map<?, ?> extMap) {
                if (extMap.get("entities") instanceof List<?> list) {
                    List<String> ents = new ArrayList<>();
                    for (Object o : list) if (o instanceof String s && !s.isBlank()) ents.add(s.trim());
                    parsedExtractEntities = ents;
                }
                if (extMap.get("root_class") instanceof String s && !s.isBlank()) {
                    parsedExtractRootClass = s.trim();
                }
                if (extMap.get("include_imports") instanceof Boolean b) {
                    parsedExtractIncludeImports = b;
                }
            }
            final List<String> extractEntities = parsedExtractEntities;
            final String extractRootClass = parsedExtractRootClass;
            final boolean extractIncludeImports = parsedExtractIncludeImports;
            Boolean verify = args.get("verify_against_ontology") instanceof Boolean b ? b : null;
            boolean overwrite = Tools.optBool(args, "overwrite", false);

            List<TemplateToolService.ExportTarget> resolvedTargets = new ArrayList<>();
            if (hasTargets) {
                for (Object item : rawTargets) {
                    if (!(item instanceof Map<?, ?> tm)) {
                        throw new ToolArgException("invalid_argument", "Each target must be an object.", false);
                    }
                    String tFmt = tm.get("format") instanceof String s && !s.isBlank() ? s.trim() : null;
                    if (tFmt == null) {
                        throw new ToolArgException("invalid_argument", "Each target requires 'format'.", false);
                    }
                    String tOut = tm.get("output") instanceof String s && !s.isBlank() ? s.trim() : null;
                    String tInstOut = tm.get("instances_output") instanceof String s && !s.isBlank() ? s.trim() : null;
                    EmitOptions tOpts = tm.get("options") instanceof Map<?, ?> optMap
                            ? EmitOptions.fromMap((Map<String, Object>) optMap)
                            : EmitOptions.defaults();
                    resolvedTargets.add(new TemplateToolService.ExportTarget(
                            tFmt, tOpts, tOut,
                            tOut != null ? resolveConfinedDestination(tOut, root) : null,
                            tInstOut,
                            tInstOut != null ? resolveConfinedDestination(tInstOut, root) : null));
                }
            }

            final Path outputResolved = (!hasTargets && outputArg != null && !outputArg.isBlank())
                    ? resolveConfinedDestination(outputArg, root) : null;
            final Path instancesOutputResolved = (!hasTargets && instancesOutputArg != null && !instancesOutputArg.isBlank())
                    ? resolveConfinedDestination(instancesOutputArg, root) : null;
            final EmitOptions emitOptions = args.get("options") instanceof Map<?, ?> optMap
                    ? EmitOptions.fromMap((Map<String, Object>) optMap)
                    : EmitOptions.defaults();

            TemplateToolService.ExportResult exported = context.access().compute(mm -> {
                OWLOntology active = mm.getActiveOntology();
                Map<String, String> prefixes = collectPrefixes(mm, rules.policy());
                TemplateContext templateCtx = active != null
                        ? TemplateContext.of(prefixes, active) : TemplateContext.of(prefixes);
                try {
                    if (hasTargets) {
                        return TemplateToolService.exportBatch(
                                resolved.input(), fromFormatArg, resolvedTargets, templateCtx,
                                extractEntities, extractRootClass, extractIncludeImports, extractRequested,
                                verify, root, overwrite);
                    }
                    return TemplateToolService.export(
                            resolved.input(), fromFormatArg, formatArg, templateCtx, emitOptions,
                            extractEntities, extractRootClass, extractIncludeImports, extractRequested,
                            verify, root, outputArg, outputResolved, instancesOutputArg, instancesOutputResolved,
                            overwrite);
                } catch (TemplateToolService.ArtifactExistsException exists) {
                    throw new ToolArgException("output_exists", exists.getMessage(), exists.details(), false);
                } catch (IOException ioe) {
                    throw new ToolArgException("template_io_error",
                            "Failed to export template: " + ioe.getMessage(), false);
                }
            });
            return Tools.ok(exported.response());
        } catch (ToolArgException e) {
            throw withEffectsPrevented(e);
        } catch (IOException | IllegalArgumentException e) {
            throw new ToolArgException(e instanceof IOException ? "template_io_error" : "invalid_argument",
                    e.getMessage(), Map.of("effects_prevented", true), false);
        }
    }

    private static CallToolResult inspect(ToolContext context, McpSyncServerExchange exchange,
            Map<String, Object> args) {
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(context, exchange,
                Tools.optString(args, "policy_path"));

        try {
            ResolvedInput resolved = resolveInput(args, rules, exchange, false, false);
            String formatArg = Tools.optString(args, "format");
            boolean verify = Tools.optBool(args, "verify_against_ontology", false);

            TemplateToolService.InspectResult inspected = context.access().compute(mm -> {
                OWLOntology active = mm.getActiveOntology();
                Map<String, String> prefixes = collectPrefixes(mm, rules.policy());
                TemplateContext templateCtx = active != null
                        ? TemplateContext.of(prefixes, active) : TemplateContext.of(prefixes);
                return TemplateToolService.inspect(resolved.input(), formatArg, templateCtx, verify);
            });
            return Tools.ok(inspected.response());
        } catch (ToolArgException e) {
            throw e;
        } catch (IOException | IllegalArgumentException e) {
            throw new ToolArgException(e instanceof IOException ? "template_io_error" : "invalid_argument",
                    "Failed to inspect template: " + e.getMessage(), false);
        }
    }

    private static CallToolResult preview(ToolContext context, McpSyncServerExchange exchange,
            Map<String, Object> args) {
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(context, exchange,
                Tools.optString(args, "policy_path"));

        boolean strict = Tools.optBool(args, "strict", false);
        String targetOntology = Tools.optString(args, "ontology");
        String formatArg = Tools.optString(args, "format");

        try {
            ResolvedInput resolved = resolveInput(args, rules, exchange, false, false);
            TemplateFormatCodec codec = TemplateFormatRegistry.defaults().resolve(formatArg, resolved.input());

            record CompiledWithReuse(TemplateCompiler.Result compiled, EntityReuseAnalyzer.Report reuse) {}

            CompiledWithReuse compiledWithReuse = context.access().compute(mm -> {
                OWLOntology compileAgainst = compileOntology(mm, targetOntology);
                Map<String, String> prefixMap = collectPrefixes(mm, rules.policy());
                TemplateContext templateCtx = compileAgainst != null
                        ? TemplateContext.of(prefixMap, compileAgainst) : TemplateContext.of(prefixMap);
                TemplateCompiler.Result comp = codec.compile(resolved.input(), templateCtx,
                        ChangePlanner.MAX_OPERATIONS);
                EntityReuseAnalyzer.Report reuse = comp.success()
                        ? EntityReuseAnalyzer.analyze(compileAgainst, comp.operations())
                        : EntityReuseAnalyzer.Report.empty();
                return new CompiledWithReuse(comp, reuse);
            });

            TemplateCompiler.Result compiled = compiledWithReuse.compiled();
            EntityReuseAnalyzer.Report reuse = compiledWithReuse.reuse();
            TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());

            if (!compiled.success()) {
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("source", resolved.input().sourceLabel());
                failure.put("format", codec.id());
                failure.put("template_digest", compiled.templateDigest());
                failure.put("compiled", false);
                failure.put("diagnostics", rendered.diagnostics());
                failure.put("diagnostics_truncated", rendered.truncated());
                throw ToolArgException.prevented("template_compilation_failed",
                        "Template compilation failed with diagnostic errors.", failure);
            }
            if (compiled.operations().isEmpty()) {
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("source", resolved.input().sourceLabel());
                failure.put("format", codec.id());
                failure.put("template_digest", compiled.templateDigest());
                failure.put("compiled", true);
                failure.put("diagnostics", rendered.diagnostics());
                failure.put("diagnostics_truncated", rendered.truncated());
                throw ToolArgException.prevented("template_empty_expansion",
                        "Template produced 0 operations (no instances or matching rows). For a definition-only OTTR template, pass 'bindings' or an instances file with 'libraries'.",
                        failure);
            }

            List<Map<String, Object>> libDigests = new ArrayList<>();
            for (TemplateLibrarySource lib : resolved.input().libraries()) {
                libDigests.add(Map.of("name", lib.name(), "digest", lib.digest()));
            }

            Map<String, Object> replayArguments = new LinkedHashMap<>();
            replayArguments.put("source", resolved.input().sourceLabel());
            replayArguments.put("is_file_source", resolved.isFileSource());
            if (!resolved.isFileSource()) {
                if (args.get("content") instanceof String rawContent) {
                    replayArguments.put("raw_content", rawContent);
                }
            }
            if (args.get("libraries") instanceof List<?> rawLibs && !rawLibs.isEmpty()) {
                replayArguments.put("raw_libraries", new ArrayList<>(rawLibs));
            }
            if (!resolved.input().bindings().isEmpty()) {
                replayArguments.put("bindings", new LinkedHashMap<>(resolved.input().bindings()));
            }
            replayArguments.put("template_digest", compiled.templateDigest());
            replayArguments.put("library_digests", libDigests);
            replayArguments.put("file_libraries", resolved.fileLibraryDigests());
            replayArguments.put("format", codec.id());
            replayArguments.put("compiler_version", compiled.compilerVersion());
            replayArguments.put("operations", compiled.operations());
            replayArguments.put("strict", strict);
            if (targetOntology != null && !targetOntology.isBlank()) {
                replayArguments.put("ontology", targetOntology);
            }

            Map<String, Object> previewArguments = new LinkedHashMap<>(args);
            previewArguments.put("operations", compiled.operations());
            previewArguments = rules.authorizedPolicyArguments(previewArguments);

            Map<String, Object> extraResultFields = new LinkedHashMap<>();
            extraResultFields.put("source", resolved.input().sourceLabel());
            extraResultFields.put("format", codec.id());
            extraResultFields.put("template_digest", compiled.templateDigest());
            extraResultFields.put("library_digests", libDigests);
            extraResultFields.put("compiler_version", compiled.compilerVersion());
            extraResultFields.put("reused_entities", reuse.reusedEntities());
            extraResultFields.put("minted_entities", reuse.mintedEntities());
            extraResultFields.put("existing_similar_entities", reuse.existingSimilarEntities());
            extraResultFields.put("review_required", reuse.reviewRequired());
            extraResultFields.put("diagnostics", rendered.diagnostics());
            extraResultFields.put("diagnostics_truncated", rendered.truncated());

            CallToolResult previewResult = ChangeSetTools.previewPrepared(
                    context,
                    previewArguments,
                    mm -> ChangePlanner.plan(mm, compiled.operations(), strict, targetOntology),
                    TEMPLATE_RECIPE,
                    replayArguments,
                    null,
                    extraResultFields,
                    rules);

            if (resolved.isFileSource() || !resolved.fileLibraryDigests().isEmpty()) {
                Map<String, Object> drift = verifyFileDigests(
                        resolved.isFileSource() ? resolved.input().sourceLabel() : null,
                        compiled.templateDigest(),
                        resolved.fileLibraryDigests(),
                        rules.policy());
                if (drift != null) {
                    discardPreviewEntry(context, previewResult);
                    Map<String, Object> details = new LinkedHashMap<>(drift);
                    details.put("effects_prevented", true);
                    throw new ToolArgException("template_source_conflict",
                            "Template source or library changed while preview preflight was running.",
                            details, false);
                }
            }
            return previewResult;
        } catch (ToolArgException e) {
            throw e;
        } catch (IOException | IllegalArgumentException e) {
            throw ToolArgException.prevented(e instanceof IOException ? "template_io_error" : "invalid_argument",
                    "Failed to preview template: " + e.getMessage(), Map.of());
        }
    }

    private record ResolvedInput(
            TemplateSourceInput input,
            Path projectRoot,
            boolean isFileSource,
            Map<String, String> fileLibraryDigests) {
    }

    @SuppressWarnings("unchecked")
    private static ResolvedInput resolveInput(
            Map<String, Object> args,
            DirectAccessPolicy.Rules rules,
            McpSyncServerExchange exchange,
            boolean requireProjectRoot,
            boolean allowPattern) throws IOException {
        String sourceArg = Tools.optString(args, "source");
        String contentArg = Tools.optString(args, "content");
        Object patternObj = allowPattern ? args.get("pattern") : null;
        if (!allowPattern && args.get("pattern") != null) {
            throw new ToolArgException("invalid_argument",
                    "'pattern' is only supported by export_ontology_template; provide 'source' or 'content' in stOTTR or ROBOT TSV/CSV format.",
                    false);
        }
        int provided = (sourceArg != null ? 1 : 0) + (contentArg != null ? 1 : 0) + (patternObj != null ? 1 : 0);
        if (provided != 1) {
            throw new ToolArgException("invalid_argument",
                    allowPattern
                            ? "Provide exactly one of 'source', 'content', or 'pattern'."
                            : "Provide exactly one of 'source' or 'content'.",
                    false);
        }

        List<Object> rawLibs = args.get("libraries") instanceof List<?> l ? new ArrayList<>(l) : List.of();
        boolean needsFileRead = sourceArg != null;
        for (Object item : rawLibs) {
            if (item instanceof String) {
                needsFileRead = true;
                break;
            }
        }

        Path root = null;
        if (needsFileRead || requireProjectRoot) {
            if (needsFileRead) {
                DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);
            }
            root = requireTemplateRoot(rules);
        }

        List<TemplateLibrarySource> libraries = new ArrayList<>();
        Map<String, String> fileLibraryDigests = new LinkedHashMap<>();
        for (Object item : rawLibs) {
            if (item instanceof String libPathStr && !libPathStr.isBlank()) {
                Path libPath = resolveConfinedSource(libPathStr, root);
                SecureProjectFileReader.Captured cap = SecureProjectFileReader.capture(
                        root, libPath, TemplateLimits.MAX_SOURCE_BYTES);
                TemplateLibrarySource lib = TemplateLibrarySource.fromBytes(libPathStr, cap.bytes());
                libraries.add(lib);
                fileLibraryDigests.put(libPathStr, lib.digest());
            } else if (item instanceof Map<?, ?> libMap) {
                String libName = libMap.get("name") instanceof String s && !s.isBlank() ? s : "<inline-library>";
                String libContent = libMap.get("content") instanceof String s ? s : "";
                libraries.add(TemplateLibrarySource.fromInline(libName, libContent));
            }
        }

        Map<String, String> bindings = new LinkedHashMap<>();
        if (args.get("bindings") instanceof Map<?, ?> bMap) {
            for (Map.Entry<?, ?> e : bMap.entrySet()) {
                if (e.getKey() instanceof String k && e.getValue() != null) {
                    bindings.put(k, String.valueOf(e.getValue()));
                }
            }
        }
        String targetOntology = Tools.optString(args, "ontology");

        if (patternObj instanceof Map<?, ?> pMap) {
            PatternBundle bundle = PatternBundle.fromMap((Map<String, Object>) pMap);
            return new ResolvedInput(
                    TemplateSourceInput.fromBundle("<inline>", bundle, bindings, targetOntology),
                    root, false, fileLibraryDigests);
        }
        if (contentArg != null) {
            return new ResolvedInput(
                    new TemplateSourceInput("<inline>", contentArg.getBytes(StandardCharsets.UTF_8),
                            null, null, libraries, bindings, targetOntology),
                    root, false, fileLibraryDigests);
        }

        Path sourcePath = resolveConfinedSource(sourceArg, root);
        SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES);
        return new ResolvedInput(
                new TemplateSourceInput(sourceArg, captured.bytes(), null, null, libraries,
                        bindings, targetOntology),
                root, true, fileLibraryDigests);
    }

    private static Map<String, String> collectPrefixes(OWLModelManager mm, ProjectPolicy policy) {
        Map<String, String> prefixMap = new LinkedHashMap<>();
        if (mm != null) {
            OWLOntology ont = mm.getActiveOntology();
            if (ont != null) {
                OWLDocumentFormat format = mm.getOWLOntologyManager().getOntologyFormat(ont);
                if (format instanceof PrefixDocumentFormat pFormat) {
                    for (Map.Entry<String, String> e : pFormat.getPrefixName2PrefixMap().entrySet()) {
                        if (e.getKey() != null && e.getValue() != null) {
                            prefixMap.put(normalizePrefixKey(e.getKey()), e.getValue());
                        }
                    }
                }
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
                    "File-based template operations require a loaded, valid project policy with a canonical root.",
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
                throw new ToolArgException("project_containment_violation",
                        "Template source is outside project root or not a regular file.", false);
            }
            return real;
        } catch (IOException e) {
            throw new ToolArgException("io_error", "Failed to resolve template path: " + e.getMessage(), false);
        }
    }

    private static Path resolveConfinedDestination(String configured, Path root) {
        Path raw = Path.of(configured);
        try {
            Path realRoot = root.toRealPath();
            Path candidate = raw.isAbsolute() ? raw.normalize() : realRoot.resolve(raw).normalize();
            Path parent = candidate.getParent();
            if (parent == null) {
                throw new ToolArgException("invalid_destination",
                        "Destination has no safe parent directory.", false);
            }
            if (Files.isSymbolicLink(candidate)) {
                throw new ToolArgException("invalid_destination",
                        "Destination must not be a symbolic link.", false);
            }
            // Walk up to nearest existing ancestor inside realRoot, rejecting symlinks along the path.
            Path ancestor = parent;
            while (ancestor != null && !Files.exists(ancestor, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(ancestor)) {
                    throw new ToolArgException("invalid_destination",
                            "Destination has a symbolic link parent.", false);
                }
                ancestor = ancestor.getParent();
            }
            if (ancestor == null || Files.isSymbolicLink(ancestor)) {
                throw new ToolArgException("invalid_destination",
                        "Destination has no safe parent directory.", false);
            }
            Path realAncestor = ancestor.toRealPath();
            if (!realAncestor.startsWith(realRoot)) {
                throw new ToolArgException("project_containment_violation",
                        "Destination is outside project root.", false);
            }
            Path resolved = realAncestor.resolve(ancestor.relativize(candidate)).normalize();
            if (!resolved.startsWith(realRoot) || resolved.equals(realRoot)) {
                throw new ToolArgException("project_containment_violation",
                        "Destination is outside project root.", false);
            }
            return resolved;
        } catch (ToolArgException e) {
            throw e;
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
            String defaultOnt = Tools.optString(replayArguments, "ontology");
            return ChangePlanner.plan(modelManager, operations, strict, defaultOnt);
        }

        @Override
        public CallToolResult customRebase(
                ToolContext ctx,
                McpSyncServerExchange ex,
                ChangeSetStore.Entry source,
                DirectAccessPolicy.Rules rules,
                Map<String, Object> previewArguments) {
            boolean isFile = Boolean.TRUE.equals(source.plannerArguments.get("is_file_source"));
            if (isFile) {
                DirectAccessPolicy.requireCapability(ex, DirectAccessPolicy.PROJECT_READ);
            }
            return rebaseTemplate(ctx, source, rules, previewArguments);
        }

        @Override
        public PreCommitConflict verifyBeforeCommit(ChangeSetStore.Entry entry, ProjectPolicy policy) {
            Map<String, Object> conflict = verifySourceDigest(entry, policy);
            return conflict == null ? null : new PreCommitConflict("template_source_conflict", conflict);
        }
    };

    @SuppressWarnings("unchecked")
    static Map<String, Object> verifySourceDigest(ChangeSetStore.Entry entry, ProjectPolicy policy) {
        if (entry == null || entry.plannerArguments == null) {
            return null;
        }
        boolean isFileSource = Boolean.TRUE.equals(entry.plannerArguments.get("is_file_source"));
        Map<String, String> fileLibs = entry.plannerArguments.get("file_libraries") instanceof Map<?, ?> m
                ? (Map<String, String>) m : Map.of();
        if (!isFileSource && fileLibs.isEmpty()) {
            return null;
        }
        String source = Tools.optString(entry.plannerArguments, "source");
        String expected = Tools.optString(entry.plannerArguments, "template_digest");
        String compilerVersion = Tools.optString(entry.plannerArguments, "compiler_version");
        if (!java.util.Objects.equals(TemplateCompiler.COMPILER_VERSION, compilerVersion)) {
            return Map.of("source", String.valueOf(source), "expected_compiler_version", String.valueOf(compilerVersion),
                    "current_compiler_version", TemplateCompiler.COMPILER_VERSION);
        }
        return verifyFileDigests(isFileSource ? source : null, expected, fileLibs, policy);
    }

    private static Map<String, Object> verifyFileDigests(
            String source, String expectedSourceDigest, Map<String, String> fileLibs, ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            return Map.of("source", String.valueOf(source),
                    "reason", "template verification requires a loaded, valid project policy with a canonical root");
        }
        try {
            Path root = policy.projectRoot().toRealPath();
            if (source != null) {
                Path raw = Path.of(source);
                Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
                if (Files.isSymbolicLink(candidate)) {
                    return Map.of("source", source, "reason", "template source became a symbolic link");
                }
                String currentDigest = SecureProjectFileReader.digest(
                        root, candidate, TemplateLimits.MAX_SOURCE_BYTES).replaceFirst("^sha256:", "");
                if (!expectedSourceDigest.equals(currentDigest)) {
                    return Map.of("source", source, "expected_template_digest", expectedSourceDigest,
                            "current_template_digest", currentDigest);
                }
            }
            for (Map.Entry<String, String> lib : fileLibs.entrySet()) {
                Path raw = Path.of(lib.getKey());
                Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
                if (Files.isSymbolicLink(candidate)) {
                    return Map.of("source", lib.getKey(), "reason", "template library became a symbolic link");
                }
                String currentDigest = SecureProjectFileReader.digest(
                        root, candidate, TemplateLimits.MAX_SOURCE_BYTES).replaceFirst("^sha256:", "");
                if (!lib.getValue().equals(currentDigest)) {
                    return Map.of("source", lib.getKey(), "expected_template_digest", lib.getValue(),
                            "current_template_digest", currentDigest);
                }
            }
            return null;
        } catch (IOException | RuntimeException failure) {
            return Map.of("source", String.valueOf(source),
                    "reason", "template source or library could not be re-read safely: "
                            + (failure.getMessage() == null ? failure.getClass().getSimpleName()
                                    : failure.getMessage()));
        }
    }

    @SuppressWarnings("unchecked")
    private static CallToolResult rebaseTemplate(ToolContext context, ChangeSetStore.Entry source,
            DirectAccessPolicy.Rules rules, Map<String, Object> previewArguments) {
        String id = source.id;
        ProjectPolicy policy = rules == null ? null : rules.policy();
        Map<String, Object> drift = verifySourceDigest(source, policy);
        if (drift != null) {
            Map<String, Object> refused = new LinkedHashMap<>();
            refused.put("change_set_id", id);
            refused.put("rebased", false);
            refused.put("error_code", "template_source_conflict");
            refused.putAll(drift);
            return Tools.ok(refused);
        }

        boolean isFileSource = Boolean.TRUE.equals(source.plannerArguments.get("is_file_source"));
        Map<String, String> fileLibs = source.plannerArguments.get("file_libraries") instanceof Map<?, ?> m
                ? (Map<String, String>) m : Map.of();
        String sourceLabel = Tools.optString(source.plannerArguments, "source");
        String formatId = Tools.optString(source.plannerArguments, "format");
        String expectedDigest = Tools.optString(source.plannerArguments, "template_digest");
        boolean strict = Tools.optBool(source.plannerArguments, "strict", false);
        String targetOntology = Tools.optString(source.plannerArguments, "ontology");

        TemplateSourceInput recompileInput;
        try {
            Path root = (isFileSource || !fileLibs.isEmpty()) ? requireTemplateRoot(rules) : null;
            List<TemplateLibrarySource> libraries = new ArrayList<>();
            if (source.plannerArguments.get("raw_libraries") instanceof List<?> rawLibs) {
                for (Object item : rawLibs) {
                    if (item instanceof String libPathStr && !libPathStr.isBlank()) {
                        Path libPath = resolveConfinedSource(libPathStr, root);
                        SecureProjectFileReader.Captured cap = SecureProjectFileReader.capture(
                                root, libPath, TemplateLimits.MAX_SOURCE_BYTES);
                        libraries.add(TemplateLibrarySource.fromBytes(libPathStr, cap.bytes()));
                    } else if (item instanceof Map<?, ?> libMap) {
                        String libName = libMap.get("name") instanceof String s && !s.isBlank()
                                ? s : "<inline-library>";
                        String libContent = libMap.get("content") instanceof String s ? s : "";
                        libraries.add(TemplateLibrarySource.fromInline(libName, libContent));
                    }
                }
            }
            Map<String, String> bindings = new LinkedHashMap<>();
            if (source.plannerArguments.get("bindings") instanceof Map<?, ?> bMap) {
                for (Map.Entry<?, ?> e : bMap.entrySet()) {
                    if (e.getKey() instanceof String k && e.getValue() != null) {
                        bindings.put(k, String.valueOf(e.getValue()));
                    }
                }
            }
            if (isFileSource) {
                Path sourcePath = resolveConfinedSource(sourceLabel, root);
                SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                        root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES);
                recompileInput = new TemplateSourceInput(
                        sourceLabel, captured.bytes(), null, null, libraries, bindings, targetOntology);
            } else if (source.plannerArguments.get("raw_content") instanceof String rawContent) {
                recompileInput = new TemplateSourceInput(
                        sourceLabel == null ? "<inline>" : sourceLabel,
                        rawContent.getBytes(StandardCharsets.UTF_8),
                        null, null, libraries, bindings, targetOntology);
            } else {
                recompileInput = null;
            }
        } catch (IOException | RuntimeException failure) {
            Map<String, Object> refused = new LinkedHashMap<>();
            refused.put("change_set_id", id);
            refused.put("rebased", false);
            refused.put("error_code", "template_source_conflict");
            refused.put("source", String.valueOf(sourceLabel));
            refused.put("reason", failure.getMessage() == null
                    ? failure.getClass().getSimpleName() : failure.getMessage());
            return Tools.ok(refused);
        }

        List<Map<String, Object>> operations;
        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(List.of());
        EntityReuseAnalyzer.Report reuse = EntityReuseAnalyzer.Report.empty();
        if (recompileInput != null) {
            TemplateFormatCodec codec = TemplateFormatRegistry.defaults().resolve(formatId, recompileInput);
            record Recompiled(TemplateCompiler.Result compiled, EntityReuseAnalyzer.Report reuse) {}
            Recompiled recompiled = context.access().compute(mm -> {
                OWLOntology compileAgainst = compileOntology(mm, targetOntology);
                Map<String, String> prefixMap = collectPrefixes(mm, policy);
                TemplateContext templateCtx = compileAgainst != null
                        ? TemplateContext.of(prefixMap, compileAgainst) : TemplateContext.of(prefixMap);
                TemplateCompiler.Result comp = codec.compile(recompileInput, templateCtx,
                        ChangePlanner.MAX_OPERATIONS);
                EntityReuseAnalyzer.Report r = comp.success()
                        ? EntityReuseAnalyzer.analyze(compileAgainst, comp.operations())
                        : EntityReuseAnalyzer.Report.empty();
                return new Recompiled(comp, r);
            });
            TemplateCompiler.Result compiled = recompiled.compiled();
            reuse = recompiled.reuse();
            rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());
            if (!compiled.success()) {
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("change_set_id", id);
                refused.put("rebased", false);
                refused.put("error_code", "template_compilation_failed");
                refused.put("source", sourceLabel);
                refused.put("format", codec.id());
                refused.put("diagnostics", rendered.diagnostics());
                refused.put("diagnostics_truncated", rendered.truncated());
                return Tools.ok(refused);
            }
            if (isFileSource && expectedDigest != null && !expectedDigest.equals(compiled.templateDigest())) {
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("change_set_id", id);
                refused.put("rebased", false);
                refused.put("error_code", "template_source_conflict");
                refused.put("source", sourceLabel);
                refused.put("expected_template_digest", expectedDigest);
                refused.put("current_template_digest", compiled.templateDigest());
                return Tools.ok(refused);
            }
            operations = compiled.operations();
        } else {
            operations = Tools.objList(source.plannerArguments, "operations");
        }

        Map<String, Object> refreshedReplay = new LinkedHashMap<>(source.plannerArguments);
        refreshedReplay.put("operations", operations);

        Map<String, Object> refreshedPreview = new LinkedHashMap<>(previewArguments);
        refreshedPreview.put("operations", operations);
        refreshedPreview = rules.authorizedPolicyArguments(refreshedPreview);

        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("rebased_from", id);
        extra.put("resolution_verified", true);
        extra.put("source", source.plannerArguments.get("source"));
        extra.put("format", source.plannerArguments.get("format"));
        extra.put("template_digest", source.plannerArguments.get("template_digest"));
        extra.put("library_digests", source.plannerArguments.getOrDefault("library_digests", List.of()));
        extra.put("compiler_version", source.plannerArguments.get("compiler_version"));
        extra.put("reused_entities", reuse.reusedEntities());
        extra.put("minted_entities", reuse.mintedEntities());
        extra.put("existing_similar_entities", reuse.existingSimilarEntities());
        extra.put("review_required", reuse.reviewRequired());
        extra.put("diagnostics", rendered.diagnostics());
        extra.put("diagnostics_truncated", rendered.truncated());

        CallToolResult previewResult = ChangeSetTools.previewPrepared(
                context,
                refreshedPreview,
                mm -> ChangePlanner.plan(mm, operations, strict, targetOntology),
                TEMPLATE_RECIPE,
                refreshedReplay,
                source,
                extra,
                rules);

        if (isFileSource || !fileLibs.isEmpty()) {
            Map<String, Object> postDrift = verifySourceDigest(source, policy);
            if (postDrift != null) {
                discardPreviewEntry(context, previewResult);
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("change_set_id", id);
                refused.put("rebased", false);
                refused.put("error_code", "template_source_conflict");
                refused.putAll(postDrift);
                return Tools.ok(refused);
            }
        }
        return previewResult;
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
