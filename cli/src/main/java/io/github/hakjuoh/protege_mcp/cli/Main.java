package io.github.hakjuoh.protege_mcp.cli;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.io.FileDocumentSource;
import org.semanticweb.owlapi.model.MissingImportHandlingStrategy;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.GateStatus;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessReleaseResults;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.github.hakjuoh.protege_mcp.core.owl.OwlParsingErrors;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessProjectQcService;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.core.release.HeadlessReleaseService;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;

/**
 * Java 17 headless surface proving the core has no Protege runtime dependency.
 *
 * <p>Exit codes: {@code 0} a gate/command passed; {@code 1} a validation/release gate
 * FAILED (a clean, loaded, but non-passing result); {@code 2} a configuration/usage error; {@code 3}
 * an execution/infrastructure error. Adopting {@code 1} for an invalid-but-loaded policy is a
 * documented change from the {@code 0.6.1} mapping, which returned {@code 2}.
 */
public final class Main {

    public static final String VERSION = "0.9.0-dev";

    /** Delegation seam: manifest size bound now lives in {@link CliDiffCommands}. */
    static final long MAX_MANIFEST_BYTES = CliDiffCommands.MAX_MANIFEST_BYTES;

    /** Delegation seam: bounded preview now lives in {@link CliReleaseCommands}. */
    static String boundedPreview(byte[] content) {
        return CliReleaseCommands.boundedPreview(content);
    }

    /** Windows drive-letter absolute path (e.g. {@code C:\a}); Path.of on POSIX does not flag it. */
    private static final Pattern WINDOWS_ABSOLUTE = Pattern.compile("^[A-Za-z]:[\\\\/].*");

    /** The headless CLI is already network=deny, so --no-network is a redundant affirmation. */
    private static final String NO_NETWORK_NOTE =
            "accepted redundant affirmation: the headless CLI performs no network access, so --no-network "
                    + "(network=deny) already holds.";

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            // writeValue(out, ...) must not close System.out: the trailing out.println() that
            // terminates the JSON document with a newline runs after it.
            .disable(com.fasterxml.jackson.core.JsonGenerator.Feature.AUTO_CLOSE_TARGET);

    private Main() {
    }

    public static void main(String[] args) {
        int code = run(args, System.out, System.err);
        if (code != 0) {
            System.exit(code);
        }
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        return run(args, System.in, out, err);
    }

    static int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
        try {
            if (args.length == 0) {
                err.println(usage());
                return 2;
            }
            switch (args[0]) {
                case "--version":
                case "version":
                    if (args.length == 1) {
                        out.println("protege-mcp-cli " + VERSION);
                        return 0;
                    }
                    break;
                case "--help":
                case "-h":
                case "help":
                    if (args.length == 1) {
                        out.println(usage());
                        return 0;
                    }
                    break;
                case "validate-policy":
                    return CliValidateCommands.validatePolicy(args, out);
                case "validate":
                    return CliValidateCommands.validate(args, out);
                case "diff":
                    return CliDiffCommands.diff(args, out);
                case "release":
                    return CliReleaseCommands.release(args, out);
                case "crate":
                    return CliCrateCommand.crate(args, out);
                case "template":
                    return template(args, out);
                case "serve":
                    return serve(args, in, out);
                default:
                    break;
            }
            err.println(usage());
            return 2;
        } catch (IllegalArgumentException e) {
            err.println("configuration error: " + message(e));
            return 2;
        } catch (Exception e) {
            err.println("execution error: " + message(e));
            return 3;
        }
    }

    // ===================================================================== release

    // ===================================================================== stdio MCP

    private static int serve(String[] args, InputStream in, PrintStream out) throws Exception {
        Options opts = parse(args,
                Set.of("--transport", "--project", "--capabilities", "--tool-profile",
                        "--output-schema"),
                Set.of());
        String transport = required(opts, "--transport");
        if (!"stdio".equals(transport)) {
            throw new IllegalArgumentException("unsupported --transport '" + transport
                    + "'; expected stdio");
        }
        Path policyPath = Path.of(required(opts, "--project"));
        Set<String> capabilities = opts.values.containsKey("--capabilities")
                ? parseCapabilities(opts.values.get("--capabilities"))
                : HeadlessToolService.DEFAULT_CAPABILITIES;
        ToolProfile toolProfile = opts.values.containsKey("--tool-profile")
                ? ToolProfile.parse(opts.values.get("--tool-profile"))
                : ToolProfile.FULL;
        OutputSchemaProfile outputSchemaProfile = opts.values.containsKey("--output-schema")
                ? OutputSchemaProfile.parse(opts.values.get("--output-schema"))
                : OutputSchemaProfile.fromConfig(System.getenv("PROTEGE_MCP_OUTPUT_SCHEMA"));
        HeadlessToolService service = new HeadlessToolService(policyPath,
                new org.semanticweb.HermiT.ReasonerFactory(), Clock.systemUTC());
        return HeadlessStdioServer.serve(
                in, out, service, capabilities, toolProfile, outputSchemaProfile);
    }

    private static Set<String> parseCapabilities(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("--capabilities must list at least one exact capability");
        }
        Set<String> parsed = new LinkedHashSet<>();
        for (String token : value.trim().split("[,\\s]+")) {
            parsed.add(Capability.fromValue(token).value());
        }
        return Set.copyOf(parsed);
    }

    // ===================================================================== template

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

    private static int template(String[] args, PrintStream out) throws Exception {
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
        Options opts = parse(args, Set.of("--source", "--format", "--project", "--library"),
                Set.of("--no-network"));
        String source = required(opts, "--source");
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
        recordNoNetwork(opts, result);
        JSON.writeValue(out, result);
        out.println();
        return inspected.valid() ? 0 : 1;
    }

    private static int templateCompile(String[] args, PrintStream out) throws Exception {
        Options opts = parse(args, Set.of("--source", "--format", "--project", "--output", "--limit", "--library"),
                Set.of("--no-network", "--dry-run"));
        String source = required(opts, "--source");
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
        recordNoNetwork(opts, result);
        JSON.writeValue(out, result);
        out.println();
        return compiled.compiled() ? 0 : 1;
    }

    private static int templateExport(String[] args, PrintStream out) throws Exception {
        Options opts = parse(args,
                Set.of("--source", "--from-format", "--format", "--project", "--library",
                        "--output", "--instances-output"),
                Set.of("--no-network", "--overwrite"));
        String source = required(opts, "--source");
        String targetFormat = required(opts, "--format");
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
        recordNoNetwork(opts, result);
        JSON.writeValue(out, result);
        out.println();
        return exported.exported() ? 0 : 1;
    }

    // ===================================================================== shared helpers

    private static void recordNoNetwork(Options opts, Map<String, Object> result) {
        if (opts.flags.contains("--no-network")) {
            result.put("no_network", NO_NETWORK_NOTE);
        }
    }

    private static String usage() {
        return String.join("\n",
                "Usage:",
                "  protege-mcp-cli --version",
                "  protege-mcp-cli --help",
                "  protege-mcp-cli validate-policy --project FILE [--no-network] [--no-external]",
                "  protege-mcp-cli validate --project FILE [--format json|markdown|junit|sarif] [--no-network] [--no-external]",
                "  protege-mcp-cli release --project FILE [--dry-run] [--output DIR] [--baseline MANIFEST] [--created-at UTC] [--limit N] [--no-network] [--no-external]",
                "  protege-mcp-cli crate generate --project FILE --ontology FILE [--created-at UTC] [--write] [--no-network] [--no-external]",
                "  protege-mcp-cli diff --left LEFT --right RIGHT [--mode asserted|inferred|both] [--include-imports] [--policy FILE] [--limit N] [--timeout-ms MS] [--check] [--no-network]",
                "  protege-mcp-cli template inspect --source FILE --project FILE [--format auto|robot|ottr] [--library FILE] [--no-network]",
                "  protege-mcp-cli template compile --source FILE --project FILE [--format auto|robot|ottr] [--library FILE] [--output FILE] [--limit N] [--dry-run] [--no-network]",
                "  protege-mcp-cli template export --source FILE --format ottr|robot --project FILE [--from-format auto] [--library FILE] [--output FILE] [--instances-output FILE] [--overwrite] [--no-network]",
                "  protege-mcp-cli serve --transport stdio --project FILE [--capabilities CAP,...] [--tool-profile PROFILE] [--output-schema full|compact|off]",
                "      LEFT/RIGHT is an ontology document or a release manifest.json (resolved to its",
                "      primary ontology artifact after sha256 + containment verification).",
                "      stdio is always offline and project-confined; CAP values are exact public",
                "      capabilities, and PROFILE is full (default), authoring, qc-only, or read-only.",
                "",
                "Exit codes: 0 passed; 1 validation/gate failed; 2 configuration/usage error; "
                + "3 execution/infrastructure error.");
    }

    /** Parse {@code --key value} options and boolean flags after the command word (args[0]). */
    private static Options parse(String[] args, Set<String> valueKeys, Set<String> boolFlags) {
        Options opts = new Options();
        int i = 1;
        while (i < args.length) {
            String arg = args[i];
            if (boolFlags.contains(arg)) {
                if (!opts.flags.add(arg)) {
                    throw new IllegalArgumentException("repeated flag " + arg);
                }
                i++;
            } else if (valueKeys.contains(arg)) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("missing value for " + arg);
                }
                if (opts.values.put(arg, args[i + 1]) != null) {
                    throw new IllegalArgumentException("repeated option " + arg);
                }
                i += 2;
            } else {
                throw new IllegalArgumentException("unexpected argument: " + arg);
            }
        }
        return opts;
    }

    private static String required(Options opts, String key) {
        String value = opts.values.get(key);
        if (value == null) {
            throw new IllegalArgumentException("missing required option " + key);
        }
        return value;
    }

    private static String str(Object value) {
        return value instanceof String ? (String) value : null;
    }

    private static String message(Throwable error) {
        return OwlParsingErrors.conciseMessage(error);
    }

    private static final class Options {
        private final Map<String, String> values = new LinkedHashMap<>();
        private final Set<String> flags = new LinkedHashSet<>();
    }
}
