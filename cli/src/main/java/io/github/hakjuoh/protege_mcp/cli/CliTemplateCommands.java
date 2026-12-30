package io.github.hakjuoh.protege_mcp.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.headless.HeadlessExecutionException;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;
import io.github.hakjuoh.protege_mcp.template.codec.EmitOptions;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateContext;

/** Template commands: {@code template inspect|preview|compile|apply|export}. */
final class CliTemplateCommands {

    private CliTemplateCommands() {
    }

    private static final long MAX_TEMPLATE_BYTES = TemplateLimits.MAX_SOURCE_BYTES;

    private static Path templateSourcePath(String configured, Path root) throws IOException {
        Path raw = Path.of(configured);
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        if (Files.isSymbolicLink(candidate)) {
            throw new IOException("template source cannot be a symbolic link: " + configured);
        }
        Path real = candidate.toRealPath();
        if (!real.startsWith(root) || !Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("template source is outside the project root: " + configured);
        }
        return real;
    }

    private static byte[] readTemplateBytes(Path root, Path source) throws IOException {
        return SecureProjectFileReader.capture(root, source, MAX_TEMPLATE_BYTES).bytes();
    }

    private static Path templateOutputPath(String configured, Path root) throws IOException {
        Path raw = Path.of(configured);
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        Path parent = candidate.getParent();
        if (parent == null || Files.isSymbolicLink(candidate)) {
            throw new IOException("template output has an unsafe parent: " + configured);
        }
        // Walk from candidate.getParent() up to the deepest existing ancestor, rejecting any symlinks.
        Path ancestor = io.github.hakjuoh.protege_mcp.core.workspace.ConfinedPaths
                .nearestExistingAncestor(parent);
        if (ancestor == null || Files.isSymbolicLink(ancestor)) {
            throw new IOException("template output has an unsafe parent: " + configured);
        }
        Path realAncestor = ancestor.toRealPath();
        if (!realAncestor.startsWith(root)) {
            throw new IOException("template output is outside the project root: " + configured);
        }
        if (!Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(parent);
        }
        if (Files.isSymbolicLink(parent)) {
            throw new IOException("template output has a symbolic-link parent: " + configured);
        }
        Path realParent = parent.toRealPath();
        if (!realParent.startsWith(root)) {
            throw new IOException("template output is outside the project root: " + configured);
        }
        return realParent.resolve(candidate.getFileName());
    }

    private static ProjectPolicy loadTemplatePolicy(String projectArg) throws IOException {
        if (projectArg == null || projectArg.isBlank()) {
            throw new IOException("template commands require --project so access remains project-confined");
        }
        ProjectPolicy policy = ProjectPolicyLoader.load(Path.of(projectArg), null, null, null, true);
        if (!policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            String summary = formatPolicyIssues(policy);
            String msg = "template commands require a valid project policy with a canonical root";
            if (!summary.isEmpty()) {
                msg = msg + ": " + summary;
            }
            throw new IOException(msg);
        }
        return policy;
    }

    private static String formatPolicyIssues(ProjectPolicy policy) {
        if (policy == null || policy.issues() == null || policy.issues().isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (var issue : policy.issues()) {
            if (parts.size() >= 3) {
                break;
            }
            String loc = issue.path() != null && !issue.path().isBlank() ? " (" + issue.path() + ")" : "";
            parts.add("[" + issue.code() + "]" + loc + " " + issue.message());
        }
        int remaining = policy.issues().size() - parts.size();
        String joined = String.join("; ", parts);
        return remaining > 0 ? joined + " (+" + remaining + " more)" : joined;
    }

    static int template(String[] args, PrintStream out) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "template requires a subcommand: inspect, preview, compile, apply, or export");
        }
        String subcommand = args[1];
        String[] subArgs = new String[args.length - 1];
        subArgs[0] = subcommand;
        System.arraycopy(args, 2, subArgs, 1, args.length - 2);

        return switch (subcommand) {
            case "inspect" -> templateInspect(subArgs, out);
            case "preview" -> templatePreview(subArgs, out);
            case "compile" -> templateCompile(subArgs, out);
            case "apply" -> templateApply(subArgs, out);
            case "export" -> templateExport(subArgs, out);
            default -> throw new IllegalArgumentException("unknown template subcommand: " + subcommand);
        };
    }

    private static List<String> parseCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static Map<String, String> collectContextPrefixes(ProjectPolicy policy, OWLOntology ontology) {
        Map<String, String> prefixes = new LinkedHashMap<>();
        if (ontology != null && ontology.getOWLOntologyManager() != null) {
            var fmt = ontology.getOWLOntologyManager().getOntologyFormat(ontology);
            if (fmt instanceof PrefixDocumentFormat pf) {
                for (Map.Entry<String, String> e : pf.getPrefixName2PrefixMap().entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        String k = e.getKey().endsWith(":")
                                ? e.getKey().substring(0, e.getKey().length() - 1) : e.getKey();
                        prefixes.put(k, e.getValue());
                    }
                }
            }
        }
        prefixes.putAll(io.github.hakjuoh.protege_mcp.template.TemplateToolService.policyPrefixes(policy));
        return prefixes;
    }

    private static List<io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource> readTemplateLibraries(
            String rawLibs, Path projectRoot) throws IOException {
        if (rawLibs == null || rawLibs.isBlank()) {
            return List.of();
        }
        List<io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource> out = new ArrayList<>();
        for (String part : rawLibs.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            Path libPath = templateSourcePath(trimmed, projectRoot);
            byte[] libBytes = readTemplateBytes(projectRoot, libPath);
            out.add(io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource.fromBytes(trimmed, libBytes));
        }
        return out;
    }

    private static int templateInspect(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args, Set.of("--source", "--format", "--project", "--library"),
                Set.of("--no-network", "--verify"));
        String source = CliSupport.required(opts, "--source");
        String projectArg = CliSupport.required(opts, "--project");
        ProjectPolicy policy = loadTemplatePolicy(projectArg);
        Path projectRoot = policy.projectRoot().toRealPath();
        Path sourcePath = templateSourcePath(source, projectRoot);
        byte[] rawBytes = readTemplateBytes(projectRoot, sourcePath);
        var libraries = readTemplateLibraries(opts.values.get("--library"), projectRoot);
        String formatArg = opts.values.getOrDefault("--format", "auto");
        boolean verify = opts.flags.contains("--verify");

        final io.github.hakjuoh.protege_mcp.template.TemplateToolService.InspectResult inspected;
        if (verify) {
            FilesystemProjectWorkspace workspace = new FilesystemProjectWorkspace(Path.of(projectArg));
            try (WorkspaceSnapshot snapshot = workspace.capture()) {
                TemplateContext ctx = TemplateContext.of(
                        collectContextPrefixes(policy, snapshot.root()), snapshot.root());
                inspected = io.github.hakjuoh.protege_mcp.template.TemplateToolService.inspect(
                        io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput.fromBytes(
                                source, rawBytes, libraries),
                        formatArg, ctx, true);
            }
        } else {
            inspected = io.github.hakjuoh.protege_mcp.template.TemplateToolService.inspect(
                    io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput.fromBytes(
                            source, rawBytes, libraries),
                    formatArg,
                    TemplateContext.of(
                            io.github.hakjuoh.protege_mcp.template.TemplateToolService.policyPrefixes(policy)),
                    false);
        }
        Map<String, Object> result = new LinkedHashMap<>(inspected.response());
        CliSupport.recordNoNetwork(opts, result);
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return inspected.valid() ? 0 : 1;
    }

    private static Map<String, Object> buildPreviewToolArgs(CliSupport.Options opts) {
        Map<String, Object> toolArgs = new LinkedHashMap<>();
        toolArgs.put("source", CliSupport.required(opts, "--source"));
        String formatArg = opts.values.get("--format");
        if (formatArg != null && !formatArg.isBlank()) {
            toolArgs.put("format", formatArg.trim());
        }
        List<String> libs = parseCsv(opts.values.get("--library"));
        if (!libs.isEmpty()) {
            toolArgs.put("libraries", libs);
        }
        List<String> gates = parseCsv(opts.values.get("--gates"));
        if (!gates.isEmpty()) {
            toolArgs.put("gates", gates);
        }
        if (opts.flags.contains("--strict")) {
            toolArgs.put("strict", true);
        }
        if (opts.values.containsKey("--timeout-ms")) {
            toolArgs.put("timeout_ms", CliDiffCommands.parseBoundedInt(
                    opts.values.get("--timeout-ms"), "--timeout-ms", 1, 3_600_000));
        }
        return toolArgs;
    }

    private static int templatePreview(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args,
                Set.of("--source", "--format", "--project", "--reasoner", "--library", "--gates", "--timeout-ms"),
                Set.of("--no-network", "--strict"));
        String projectArg = CliSupport.required(opts, "--project");
        ProjectPolicy policy = loadTemplatePolicy(projectArg);
        Map<String, Object> toolArgs = buildPreviewToolArgs(opts);
        var factory = io.github.hakjuoh.protege_mcp.core.headless.HeadlessReasonerRegistry
                .defaultRegistry()
                .resolveForStartup(opts.values.get("--reasoner"), policy)
                .factory();
        HeadlessToolService service = new HeadlessToolService(
                Path.of(projectArg), factory, Clock.systemUTC());
        try {
            Map<String, Object> preview = new LinkedHashMap<>(service.execute(
                    "preview_ontology_template", toolArgs,
                    HeadlessToolService.DEFAULT_CAPABILITIES, 4 * 1024 * 1024, 16 * 1024 * 1024));
            CliSupport.recordNoNetwork(opts, preview);
            CliSupport.JSON.writeValue(out, preview);
            out.println();
            return Boolean.TRUE.equals(preview.get("committable")) ? 0 : 1;
        } catch (HeadlessExecutionException failed) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("committable", false);
            err.put("error_code", failed.code());
            err.put("message", failed.getMessage());
            err.putAll(failed.details());
            CliSupport.recordNoNetwork(opts, err);
            CliSupport.JSON.writeValue(out, err);
            out.println();
            return 1;
        }
    }

    private static int templateApply(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args,
                Set.of("--source", "--format", "--project", "--reasoner", "--library", "--gates", "--timeout-ms",
                        "--output", "--ontology-format"),
                Set.of("--no-network", "--strict", "--dry-run", "--backup"));
        String projectArg = CliSupport.required(opts, "--project");
        ProjectPolicy policy = loadTemplatePolicy(projectArg);
        boolean dryRun = opts.flags.contains("--dry-run");
        boolean backup = opts.flags.contains("--backup");
        Map<String, Object> previewArgs = buildPreviewToolArgs(opts);
        var factory = io.github.hakjuoh.protege_mcp.core.headless.HeadlessReasonerRegistry
                .defaultRegistry()
                .resolveForStartup(opts.values.get("--reasoner"), policy)
                .factory();
        HeadlessToolService service = new HeadlessToolService(
                Path.of(projectArg), factory, Clock.systemUTC());
        final Map<String, Object> preview;
        try {
            preview = new LinkedHashMap<>(service.execute(
                    "preview_ontology_template", previewArgs,
                    HeadlessToolService.DEFAULT_CAPABILITIES, 4 * 1024 * 1024, 16 * 1024 * 1024));
        } catch (HeadlessExecutionException failed) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("applied", false);
            err.put("dry_run", dryRun);
            err.put("effects_prevented", true);
            err.put("error_code", failed.code());
            err.put("message", failed.getMessage());
            err.putAll(failed.details());
            CliSupport.recordNoNetwork(opts, err);
            CliSupport.JSON.writeValue(out, err);
            out.println();
            return 1;
        }

        boolean committable = Boolean.TRUE.equals(preview.get("committable"));
        if (dryRun || !committable) {
            Map<String, Object> res = new LinkedHashMap<>(preview);
            res.put("applied", false);
            res.put("dry_run", dryRun);
            if (!committable) {
                res.put("effects_prevented", true);
            }
            CliSupport.recordNoNetwork(opts, res);
            CliSupport.JSON.writeValue(out, res);
            out.println();
            return committable ? 0 : 1;
        }

        Map<String, Object> commitArgs = new LinkedHashMap<>();
        commitArgs.put("change_set_id", preview.get("change_set_id"));
        commitArgs.put("expected_revision", preview.get("base_revision"));
        Map<String, Object> committed = service.execute(
                "commit_change_set", commitArgs,
                HeadlessToolService.DEFAULT_CAPABILITIES, 4 * 1024 * 1024, 16 * 1024 * 1024);

        Map<String, Object> saveArgs = new LinkedHashMap<>();
        String outputArg = opts.values.get("--output");
        if (outputArg != null && !outputArg.isBlank()) {
            saveArgs.put("path", outputArg.trim());
        }
        String ontFormatArg = opts.values.get("--ontology-format");
        if (ontFormatArg != null && !ontFormatArg.isBlank()) {
            saveArgs.put("format", ontFormatArg.trim());
        }
        saveArgs.put("verify_round_trip", true);
        saveArgs.put("atomic", true);
        saveArgs.put("backup", backup);
        saveArgs.put("on_lossy", "fail");
        Map<String, Object> saved = service.execute(
                "save_ontology", saveArgs,
                HeadlessToolService.DEFAULT_CAPABILITIES, 4 * 1024 * 1024, 16 * 1024 * 1024);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("applied", true);
        res.put("dry_run", false);
        res.put("source", preview.get("source"));
        res.put("format", preview.get("format"));
        res.put("template_digest", preview.get("template_digest"));
        res.put("change_set_id", committed.get("change_set_id"));
        res.put("applied_changes", committed.get("applied_changes"));
        res.put("added_axioms", committed.get("added_axioms"));
        res.put("removed_axioms", committed.get("removed_axioms"));
        res.put("saved", saved);
        res.put("preflight", preview.get("preflight"));
        res.put("reused_entities", preview.get("reused_entities"));
        res.put("minted_entities", preview.get("minted_entities"));
        res.put("diagnostics", preview.get("diagnostics"));
        CliSupport.recordNoNetwork(opts, res);
        CliSupport.JSON.writeValue(out, res);
        out.println();
        return 0;
    }

    private static int templateCompile(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args, Set.of("--source", "--format", "--project", "--output", "--limit", "--library"),
                Set.of("--no-network", "--dry-run"));
        String source = CliSupport.required(opts, "--source");
        ProjectPolicy policy = loadTemplatePolicy(opts.values.get("--project"));
        Path projectRoot = policy.projectRoot().toRealPath();
        Path sourcePath = templateSourcePath(source, projectRoot);
        byte[] rawBytes = readTemplateBytes(projectRoot, sourcePath);
        var libraries = readTemplateLibraries(opts.values.get("--library"), projectRoot);
        String formatArg = opts.values.getOrDefault("--format", "auto");
        int limit = opts.values.containsKey("--limit")
                ? CliDiffCommands.parseBoundedInt(opts.values.get("--limit"), "--limit", 1, 10_000)
                : 10_000;
        String outputArg = opts.values.get("--output");
        boolean dryRun = opts.flags.contains("--dry-run") || outputArg == null;
        Path outputPath = (!dryRun && outputArg != null) ? templateOutputPath(outputArg, projectRoot) : null;
        io.github.hakjuoh.protege_mcp.template.TemplateToolService.CompileResult compiled =
                io.github.hakjuoh.protege_mcp.template.TemplateToolService.compile(
                        io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput.fromBytes(
                                source, rawBytes, libraries),
                        formatArg,
                        TemplateContext.of(
                                io.github.hakjuoh.protege_mcp.template.TemplateToolService.policyPrefixes(policy)),
                        limit, dryRun, outputArg, projectRoot, outputPath);
        Map<String, Object> result = new LinkedHashMap<>(compiled.response());
        CliSupport.recordNoNetwork(opts, result);
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return compiled.compiled() ? 0 : 1;
    }

    private static int templateExport(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args,
                Set.of("--source", "--from-format", "--format", "--project", "--library",
                        "--output", "--instances-output", "--root-class", "--entities",
                        "--delimiter", "--ottr-library-mode"),
                Set.of("--no-network", "--overwrite", "--verify", "--include-imports", "--split-instances"));
        String source = CliSupport.required(opts, "--source");
        String targetFormat = CliSupport.required(opts, "--format");
        String projectArg = CliSupport.required(opts, "--project");
        ProjectPolicy policy = loadTemplatePolicy(projectArg);
        Path projectRoot = policy.projectRoot().toRealPath();
        Path sourcePath = templateSourcePath(source, projectRoot);
        byte[] rawBytes = readTemplateBytes(projectRoot, sourcePath);
        var libraries = readTemplateLibraries(opts.values.get("--library"), projectRoot);
        String outputArg = opts.values.get("--output");
        String instancesOutputArg = opts.values.get("--instances-output");
        boolean overwrite = opts.flags.contains("--overwrite");
        Path outputPath = outputArg != null ? templateOutputPath(outputArg, projectRoot) : null;
        Path instancesOutputPath = instancesOutputArg != null ? templateOutputPath(instancesOutputArg, projectRoot) : null;

        String rootClass = opts.values.get("--root-class");
        List<String> extractEntities = parseCsv(opts.values.get("--entities"));
        boolean extractIncludeImports = opts.flags.contains("--include-imports");
        boolean extractRequested = (rootClass != null && !rootClass.isBlank()) || !extractEntities.isEmpty();
        boolean verifyFlag = opts.flags.contains("--verify");
        Boolean verify = verifyFlag ? Boolean.TRUE : (extractRequested ? Boolean.TRUE : Boolean.FALSE);

        Map<String, Object> emitOptMap = new LinkedHashMap<>();
        if (opts.flags.contains("--split-instances")) {
            emitOptMap.put("split_instances", true);
        }
        if (opts.values.containsKey("--delimiter")) {
            emitOptMap.put("delimiter", opts.values.get("--delimiter").trim());
        }
        if (opts.values.containsKey("--ottr-library-mode")) {
            emitOptMap.put("ottr_library_mode", opts.values.get("--ottr-library-mode").trim());
        }
        EmitOptions emitOptions = emitOptMap.isEmpty()
                ? EmitOptions.defaults() : EmitOptions.fromMap(emitOptMap);

        final io.github.hakjuoh.protege_mcp.template.TemplateToolService.ExportResult exported;
        if (extractRequested || verifyFlag) {
            FilesystemProjectWorkspace workspace = new FilesystemProjectWorkspace(Path.of(projectArg));
            try (WorkspaceSnapshot snapshot = workspace.capture()) {
                TemplateContext ctx = TemplateContext.of(
                        collectContextPrefixes(policy, snapshot.root()), snapshot.root());
                exported = io.github.hakjuoh.protege_mcp.template.TemplateToolService.export(
                        io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput.fromBytes(
                                source, rawBytes, libraries),
                        opts.values.getOrDefault("--from-format", "auto"),
                        targetFormat, ctx, emitOptions,
                        extractEntities, rootClass, extractIncludeImports, extractRequested,
                        verify, projectRoot, outputArg, outputPath,
                        instancesOutputArg, instancesOutputPath, overwrite);
            }
        } else {
            exported = io.github.hakjuoh.protege_mcp.template.TemplateToolService.export(
                    io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput.fromBytes(
                            source, rawBytes, libraries),
                    opts.values.getOrDefault("--from-format", "auto"),
                    targetFormat,
                    TemplateContext.of(
                            io.github.hakjuoh.protege_mcp.template.TemplateToolService.policyPrefixes(policy)),
                    emitOptions,
                    List.of(), null, false, false, false,
                    projectRoot, outputArg, outputPath, instancesOutputArg, instancesOutputPath,
                    overwrite);
        }
        Map<String, Object> result = new LinkedHashMap<>(exported.response());
        CliSupport.recordNoNetwork(opts, result);
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return exported.exported() ? 0 : 1;
    }

}
