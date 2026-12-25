package io.github.hakjuoh.protege_mcp.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;

/** Template commands: {@code template inspect|compile|export}. */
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
            throw new IOException("template commands require a valid project policy with a canonical root");
        }
        return policy;
    }

    static int template(String[] args, PrintStream out) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException("template requires a subcommand: inspect, compile, or export");
        }
        String subcommand = args[1];
        String[] subArgs = new String[args.length - 1];
        subArgs[0] = subcommand;
        System.arraycopy(args, 2, subArgs, 1, args.length - 2);

        return switch (subcommand) {
            case "inspect" -> templateInspect(subArgs, out);
            case "compile" -> templateCompile(subArgs, out);
            case "export" -> templateExport(subArgs, out);
            default -> throw new IllegalArgumentException("unknown template subcommand: " + subcommand);
        };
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
                Set.of("--no-network"));
        String source = CliSupport.required(opts, "--source");
        ProjectPolicy policy = loadTemplatePolicy(opts.values.get("--project"));
        Path projectRoot = policy.projectRoot().toRealPath();
        Path sourcePath = templateSourcePath(source, projectRoot);
        byte[] rawBytes = readTemplateBytes(projectRoot, sourcePath);
        var libraries = readTemplateLibraries(opts.values.get("--library"), projectRoot);
        String formatArg = opts.values.getOrDefault("--format", "auto");
        io.github.hakjuoh.protege_mcp.template.TemplateToolService.InspectResult inspected =
                io.github.hakjuoh.protege_mcp.template.TemplateToolService.inspect(
                        io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput.fromBytes(
                                source, rawBytes, libraries),
                        formatArg,
                        io.github.hakjuoh.protege_mcp.template.codec.TemplateContext.of(
                                io.github.hakjuoh.protege_mcp.template.TemplateToolService.policyPrefixes(policy)),
                        false);
        Map<String, Object> result = new LinkedHashMap<>(inspected.response());
        CliSupport.recordNoNetwork(opts, result);
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return inspected.valid() ? 0 : 1;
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
                        io.github.hakjuoh.protege_mcp.template.codec.TemplateContext.of(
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
                        "--output", "--instances-output"),
                Set.of("--no-network", "--overwrite"));
        String source = CliSupport.required(opts, "--source");
        String targetFormat = CliSupport.required(opts, "--format");
        ProjectPolicy policy = loadTemplatePolicy(opts.values.get("--project"));
        Path projectRoot = policy.projectRoot().toRealPath();
        Path sourcePath = templateSourcePath(source, projectRoot);
        byte[] rawBytes = readTemplateBytes(projectRoot, sourcePath);
        var libraries = readTemplateLibraries(opts.values.get("--library"), projectRoot);
        String outputArg = opts.values.get("--output");
        String instancesOutputArg = opts.values.get("--instances-output");
        boolean overwrite = opts.flags.contains("--overwrite");
        Path outputPath = outputArg != null ? templateOutputPath(outputArg, projectRoot) : null;
        Path instancesOutputPath = instancesOutputArg != null ? templateOutputPath(instancesOutputArg, projectRoot) : null;
        io.github.hakjuoh.protege_mcp.template.TemplateToolService.ExportResult exported =
                io.github.hakjuoh.protege_mcp.template.TemplateToolService.export(
                        io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput.fromBytes(
                                source, rawBytes, libraries),
                        opts.values.getOrDefault("--from-format", "auto"),
                        targetFormat,
                        io.github.hakjuoh.protege_mcp.template.codec.TemplateContext.of(
                                io.github.hakjuoh.protege_mcp.template.TemplateToolService.policyPrefixes(policy)),
                        io.github.hakjuoh.protege_mcp.template.codec.EmitOptions.defaults(),
                        List.of(), null, false, false, false,
                        projectRoot, outputArg, outputPath, instancesOutputArg, instancesOutputPath,
                        overwrite);
        Map<String, Object> result = new LinkedHashMap<>(exported.response());
        CliSupport.recordNoNetwork(opts, result);
        CliSupport.JSON.writeValue(out, result);
        out.println();
        return exported.exported() ? 0 : 1;
    }

}
