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
import io.github.hakjuoh.protege_mcp.core.qc.EntailmentCacheKeyProvider;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessProjectQcService;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.core.release.HeadlessReleaseService;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.ImportLockService;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.external.ExternalReuseLedger;
import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore;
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
                    return validatePolicy(args, out);
                case "validate":
                    return validate(args, out);
                case "diff":
                    return diff(args, out);
                case "imports":
                    return imports(args, out);
                case "release":
                    return release(args, out);
                case "template":
                    return template(args, out);
                case "export-grounding-signals":
                    return exportGroundingSignals(args, out);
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

    // ===================================================================== validate-policy / validate

    private static int validatePolicy(String[] args, PrintStream out) throws Exception {
        Options opts = parse(args, Set.of("--project"),
                Set.of("--no-network", "--no-external"));
        // Headless policy syntax/asset validation has no installed Protege reasoner registry.
        // Runtime reasoner availability is checked by the adapter that executes project QC.
        boolean noExternal = opts.flags.contains("--no-external");
        ProjectPolicy policy = ProjectPolicyLoader.load(Path.of(required(opts, "--project")),
                null, null, null, noExternal);
        Map<String, Object> result = CliReportFormatter.policyResult(policy);
        recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        JSON.writeValue(out, result);
        out.println();
        return CliReportFormatter.exitFor(policy);
    }

    /** Validate policy first, then execute the complete offline project gate with bundled HermiT. */
    private static int validate(String[] args, PrintStream out) throws Exception {
        Options opts = parse(args,
                Set.of("--project", "--format", "--graph-mode", "--parallel",
                        "--output-json", "--output-junit", "--output-sarif", "--output-markdown"),
                Set.of("--no-network", "--no-external", "--obfuscate"));
        boolean explicitFormat = opts.values.containsKey("--format");
        String format = opts.values.getOrDefault("--format", "json");
        if (!Set.of("json", "markdown", "junit", "sarif").contains(format)) {
            throw new IllegalArgumentException("unknown --format '" + format
                    + "'; expected json, markdown, junit, or sarif");
        }
        int parallel = 1;
        if (opts.values.containsKey("--parallel")) {
            try {
                parallel = Integer.parseInt(opts.values.get("--parallel").trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("--parallel must be an integer between 1 and 64");
            }
            if (parallel < 1 || parallel > 64) {
                throw new IllegalArgumentException("--parallel must be between 1 and 64 (got "
                        + parallel + ")");
            }
        }
        Map<String, Path> outputFiles = resolveValidateOutputFiles(opts);
        boolean writeStdout = outputFiles.isEmpty() || explicitFormat;

        GraphMode graphMode = GraphMode.parse(opts.values.get("--graph-mode"), GraphMode.AUTO);
        boolean obfuscate = opts.flags.contains("--obfuscate");
        boolean noExternal = opts.flags.contains("--no-external");
        Path policyPath = Path.of(required(opts, "--project"));
        // Like `release` and `imports lock`, `validate` always confines assets to the project root:
        // the headless workspace capture enforces it regardless of the flag, so pre-validating
        // leniently would only trade a structured invalid-policy report (exit 1/2) for an
        // execution error (exit 3) with no report at all.
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        if (!policy.valid()) {
            return renderInvalidPolicy(policy, format, opts, noExternal, out, writeStdout, outputFiles);
        }

        FilesystemProjectWorkspace workspace = new FilesystemProjectWorkspace(policyPath);
        var factory = new org.semanticweb.HermiT.ReasonerFactory();
        final HeadlessProjectQcService.Result qc;
        try (WorkspaceSnapshot snapshot = workspace.capture()) {
            qc = HeadlessProjectQcService.runCaptured(workspace, snapshot, factory, 25,
                    LocalDate.now(ZoneOffset.UTC),
                    new HeadlessProjectQcService.Options(
                            graphMode, obfuscate, EntailmentCacheKeyProvider.fromEnvironment(), parallel));
        } catch (IOException captureFailure) {
            return renderCaptureFailure(policy, captureFailure, format, opts, noExternal, out,
                    writeStdout, outputFiles);
        }
        ProjectQcReport combined = qc.report();
        Map<String, Object> result = new LinkedHashMap<>(qc.output());
        result.put("scope", "project_qc");
        recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        if (obfuscate) result.put("obfuscated", true);
        String sarifSource = obfuscate ? "ontology" : CliReportFormatter.rootArtifact(policy);
        for (Map.Entry<String, Path> entry : outputFiles.entrySet()) {
            String rendered = CliReportFormatter.renderProjectQcFormat(entry.getKey(), combined, result, sarifSource);
            writeAtomicOutputFile(entry.getValue(), rendered);
        }
        if (writeStdout) {
            out.print(CliReportFormatter.renderProjectQcFormat(format, combined, result, sarifSource));
        }
        return switch (combined.gate()) {
            case PASS -> 0;
            case FAIL -> 1;
            case ERROR -> 3;
        };
    }

    private static Map<String, Path> resolveValidateOutputFiles(Options opts) throws IOException {
        Map<String, String> flagToFormat = new LinkedHashMap<>();
        flagToFormat.put("--output-json", "json");
        flagToFormat.put("--output-junit", "junit");
        flagToFormat.put("--output-sarif", "sarif");
        flagToFormat.put("--output-markdown", "markdown");
        Map<String, Path> resolved = new LinkedHashMap<>();
        java.util.Set<Path> seenTargets = new java.util.LinkedHashSet<>();
        for (Map.Entry<String, String> entry : flagToFormat.entrySet()) {
            String raw = opts.values.get(entry.getKey());
            if (raw == null) {
                continue;
            }
            if (raw.isBlank()) {
                throw new IllegalArgumentException(entry.getKey() + " must not be blank");
            }
            Path p = Path.of(raw).toAbsolutePath().normalize();
            Path parent = p.getParent();
            if (parent == null || !Files.isDirectory(parent)) {
                throw new IllegalArgumentException(entry.getKey()
                        + " parent directory does not exist: " + parent);
            }
            if (Files.isSymbolicLink(p) || Files.isDirectory(p)) {
                throw new IllegalArgumentException(entry.getKey()
                        + " target must not be a symlink or directory: " + p);
            }
            Path canonicalParent = parent.toRealPath();
            Path canonicalTarget = canonicalParent.resolve(p.getFileName()).normalize();
            if (!seenTargets.add(canonicalTarget)) {
                throw new IllegalArgumentException("Duplicate output path for " + entry.getKey()
                        + ": " + canonicalTarget);
            }
            resolved.put(entry.getValue(), canonicalTarget);
        }
        return resolved;
    }

    private static void writeAtomicOutputFile(Path target, String content) throws IOException {
        io.github.hakjuoh.protege_mcp.core.workspace.AtomicFiles.writeBytes(
                target,
                content.getBytes(StandardCharsets.UTF_8),
                "." + target.getFileName() + ".");
    }

    private static int renderInvalidPolicy(ProjectPolicy policy, String format, Options opts,
            boolean noExternal, PrintStream out, boolean writeStdout,
            Map<String, Path> outputFiles) throws Exception {
        Map<String, Object> result = CliReportFormatter.policyResult(policy);
        result.put("scope", "policy_validation");
        recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        boolean noNetwork = opts.flags.contains("--no-network");
        for (Map.Entry<String, Path> entry : outputFiles.entrySet()) {
            writeAtomicOutputFile(entry.getValue(),
                    CliReportFormatter.renderInvalidPolicyFormat(
                            JSON, entry.getKey(), policy, result, noNetwork, noExternal));
        }
        if (writeStdout) {
            out.print(CliReportFormatter.renderInvalidPolicyFormat(
                    JSON, format, policy, result, noNetwork, noExternal));
        }
        return CliReportFormatter.exitFor(policy);
    }

    private static int renderCaptureFailure(ProjectPolicy policy, IOException failure,
            String format, Options opts, boolean noExternal, PrintStream out,
            boolean writeStdout, Map<String, Path> outputFiles) throws Exception {
        Map<String, Object> result = CliReportFormatter.captureErrorEnvelope(
                policy, failure, "project_qc", noExternal);
        recordNoNetwork(opts, result);
        boolean noNetwork = opts.flags.contains("--no-network");
        for (Map.Entry<String, Path> entry : outputFiles.entrySet()) {
            writeAtomicOutputFile(entry.getValue(),
                    CliReportFormatter.renderCaptureFailureFormat(
                            JSON, entry.getKey(), policy, failure, result, noNetwork, noExternal));
        }
        if (writeStdout) {
            out.print(CliReportFormatter.renderCaptureFailureFormat(
                    JSON, format, policy, failure, result, noNetwork, noExternal));
        }
        return 3;
    }

    // ===================================================================== imports lock

    private static int imports(String[] args, PrintStream out) throws Exception {
        if (args.length < 2 || !"lock".equals(args[1])) {
            throw new IllegalArgumentException("imports requires the 'lock' subcommand");
        }
        String[] shifted = new String[args.length - 1];
        shifted[0] = "imports lock";
        if (args.length > 2) System.arraycopy(args, 2, shifted, 1, args.length - 2);
        Options opts = parse(shifted, Set.of("--project", "--output"),
                Set.of("--dry-run", "--no-network"));
        Path policyPath = Path.of(required(opts, "--project"));
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        if (!FilesystemProjectWorkspace.isImportLockBootstrapEligible(policy)) {
            throw new IllegalArgumentException("project policy is invalid for import-lock generation: "
                    + policy.issues().stream().filter(issue -> "error".equals(issue.severity()))
                            .map(io.github.hakjuoh.protege_mcp.policy.PolicyIssue::code)
                            .distinct().reduce((left, right) -> left + ", " + right)
                            .orElse("not loaded"));
        }
        Path output = opts.values.containsKey("--output")
                ? Path.of(opts.values.get("--output")) : null;
        ImportLockService.Result generated = ImportLockService.generate(
                new FilesystemProjectWorkspace(policyPath), output,
                opts.flags.contains("--dry-run"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("written", generated.written());
        result.put("dry_run", generated.dryRun());
        result.put("path", generated.path());
        result.put("sha256", generated.sha256());
        result.put("entry_count", generated.entryCount());
        result.put("bytes", generated.bytes());
        result.put("backup_path", generated.backupPath());
        result.put("candidate", JSON.readValue(generated.content(),
                new TypeReference<LinkedHashMap<String, Object>>() { }));
        recordNoNetwork(opts, result);
        JSON.writeValue(out, result);
        out.println();
        return 0;
    }

    // ===================================================================== release

    private static int release(String[] args, PrintStream out) throws Exception {
        Options opts = parse(args,
                Set.of("--project", "--output", "--baseline", "--created-at", "--limit"),
                Set.of("--dry-run", "--no-network", "--no-external"));
        Path policyPath = Path.of(required(opts, "--project"));
        boolean dryRun = opts.flags.contains("--dry-run");
        boolean noExternal = opts.flags.contains("--no-external");
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        if (!policy.valid()) {
            Map<String, Object> invalid = CliReportFormatter.policyResult(policy);
            invalid.put("scope", "release");
            invalid.put("prepared", false);
            invalid.put("dry_run", dryRun);
            invalid.put("artifacts", List.of());
            recordNoNetwork(opts, invalid);
            if (noExternal) invalid.put("no_external_paths", true);
            JSON.writeValue(out, invalid);
            out.println();
            return CliReportFormatter.exitFor(policy);
        }

        int limit = 100;
        if (opts.values.containsKey("--limit")) {
            try {
                limit = Integer.parseInt(opts.values.get("--limit"));
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException("--limit must be an integer");
            }
        }
        Path output = opts.values.containsKey("--output")
                ? Path.of(opts.values.get("--output")) : null;
        Path baseline = opts.values.containsKey("--baseline")
                ? Path.of(opts.values.get("--baseline")) : null;
        final HeadlessReleaseService.Result release;
        try {
            release = HeadlessReleaseService.execute(
                    new FilesystemProjectWorkspace(policyPath),
                    new org.semanticweb.HermiT.ReasonerFactory(),
                    new HeadlessReleaseService.Request(output, baseline, dryRun,
                            opts.values.get("--created-at"), limit),
                    Clock.systemUTC());
        } catch (IOException captureOrReleaseError) {
            Map<String, Object> errorResult = CliReportFormatter.captureErrorEnvelope(
                    policy, captureOrReleaseError, "release", noExternal);
            recordNoNetwork(opts, errorResult);
            errorResult.put("prepared", false);
            errorResult.put("dry_run", dryRun);
            errorResult.put("artifacts", List.of());
            JSON.writeValue(out, errorResult);
            out.println();
            return 3;
        }

        Map<String, Object> result = HeadlessReleaseResults.project(release);
        recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        JSON.writeValue(out, result);
        out.println();
        if (release.gate().gate() == GateStatus.PASS && !release.artifactsAvailable()) {
            return 3;
        }
        return switch (release.gate().gate()) {
            case PASS -> 0;
            case FAIL -> 1;
            case ERROR -> 3;
        };
    }

    static String boundedPreview(byte[] content) {
        return HeadlessReleaseResults.boundedPreview(content);
    }

    // ===================================================================== diff

    private static int diff(String[] args, PrintStream out) throws Exception {
        Options opts = parse(args,
                Set.of("--left", "--right", "--mode", "--policy", "--limit", "--timeout-ms"),
                Set.of("--check", "--no-network", "--include-imports"));
        ResolvedOperand left = resolveOperand(Path.of(required(opts, "--left")));
        ResolvedOperand right = resolveOperand(Path.of(required(opts, "--right")));
        String mode = io.github.hakjuoh.protege_mcp.core.diff.HeadlessInferredDiffService
                .normalizeMode(opts.values.get("--mode"));
        boolean includeImports = opts.flags.contains("--include-imports");
        int limit = opts.values.containsKey("--limit")
                ? parseBoundedInt(opts.values.get("--limit"), "--limit", 0, 10_000) : 100;
        int timeoutMs = opts.values.containsKey("--timeout-ms")
                ? parseBoundedInt(opts.values.get("--timeout-ms"), "--timeout-ms", 1, 3_600_000)
                : 120_000;
        String policyArg = opts.values.get("--policy");
        if (policyArg != null && "asserted".equals(mode)) {
            throw new IllegalArgumentException(
                    "--policy is only supported with --mode inferred or --mode both");
        }
        ProjectPolicy policy = policyArg == null ? null
                : ProjectPolicyLoader.load(Path.of(policyArg), null, null, null, true);

        List<String> leftUnresolved = new ArrayList<>();
        List<String> rightUnresolved = new ArrayList<>();
        OWLOntology leftOntology = loadDocument(left, leftUnresolved, includeImports);
        OWLOntology rightOntology = loadDocument(right, rightUnresolved, includeImports);
        Map<String, Object> result = new LinkedHashMap<>(
                io.github.hakjuoh.protege_mcp.core.diff.HeadlessInferredDiffService.evaluate(
                        leftOntology, rightOntology, includeImports, mode,
                        "asserted".equals(mode) ? null : new org.semanticweb.HermiT.ReasonerFactory(),
                        policy, rightUnresolved, true, timeoutMs, limit));
        result.put("left_unresolved_imports", List.copyOf(leftUnresolved));
        result.put("right_unresolved_imports", List.copyOf(rightUnresolved));
        if (left.manifest() != null) {
            result.put("left_manifest", left.manifest());
        }
        if (right.manifest() != null) {
            result.put("right_manifest", right.manifest());
        }
        recordNoNetwork(opts, result);
        JSON.writeValue(out, result);
        out.println();
        if (opts.flags.contains("--check") && diffCheckFailed(mode, result)) {
            return 1;
        }
        return 0;
    }

    private static int parseBoundedInt(String raw, String option, int min, int max) {
        final int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException bad) {
            throw new IllegalArgumentException(option + " must be an integer between "
                    + min + " and " + max + ", got '" + raw + "'");
        }
        if (value < min || value > max) {
            throw new IllegalArgumentException(option + " must be between "
                    + min + " and " + max + ", got " + value);
        }
        return value;
    }

    private static boolean diffCheckFailed(String mode, Map<String, Object> result) {
        if (!"inferred".equals(mode)) {
            return !Boolean.TRUE.equals(result.get("identical"));
        }
        Object rawCompat = result.get("compatibility");
        if (rawCompat instanceof Map<?, ?> compat
                && "potentially_breaking".equals(compat.get("classification"))) {
            return true;
        }
        return hasNonZeroDelta(result.get("inferred"))
                || hasNonZeroDelta(result.get("stage_deltas"));
    }

    private static boolean hasNonZeroDelta(Object section) {
        if (!(section instanceof Map<?, ?> map)) {
            return false;
        }
        if (map.containsKey("error")) {
            return true;
        }
        for (Object value : map.values()) {
            if (value instanceof Map<?, ?> child) {
                if (Boolean.TRUE.equals(child.get("changed"))) {
                    return true;
                }
                for (String key : List.of("count", "gained", "lost", "gained_pairs", "lost_pairs",
                        "newly_unsatisfiable", "no_longer_unsatisfiable", "entered", "left")) {
                    Object inner = child.get(key);
                    if (inner instanceof Number n && n.intValue() > 0) {
                        return true;
                    }
                    if (inner instanceof Map<?, ?> sub
                            && sub.get("count") instanceof Number n && n.intValue() > 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * A diff operand: the ontology document to load, plus optional resolved-from-manifest metadata.
     * For a manifest operand, {@code verifiedBytes} carries the exact byte array the sha256/length
     * verification consumed, and the load parses those bytes -- re-reading the path would let a
     * concurrent writer swap the content between verification and diff.
     */
    private record ResolvedOperand(Path document, Map<String, Object> manifest, byte[] verifiedBytes) {
    }

    /**
     * A {@code --left}/{@code --right} operand is a plain ontology document unless it is a {@code .json}
     * file that parses as a release manifest ({@code manifest_version} present). A manifest is resolved
     * to its PRIMARY ontology artifact ({@code artifacts[0]} -- the release manifest always lists the
     * ontology artifact first), whose recorded sha256 is verified against the file on disk and whose
     * path is re-validated for containment before any diff. A non-manifest {@code .json} (e.g. a
     * JSON-LD ontology) is loaded unchanged.
     */
    private static ResolvedOperand resolveOperand(Path path) throws IOException {
        if (!isJsonName(path)) {
            return new ResolvedOperand(path, null, null);
        }
        Map<String, Object> manifest = readManifestOrNull(path);
        if (manifest == null) {
            return new ResolvedOperand(path, null, null);
        }
        return resolveManifest(path, manifest);
    }

    private static boolean isJsonName(Path path) {
        Path name = path.getFileName();
        return name != null && name.toString().toLowerCase(Locale.ROOT).endsWith(".json");
    }

    /**
     * A release manifest is a small metadata file; a multi-gigabyte {@code .json} operand is never a
     * manifest. Cap the pre-read so an untrusted CI operand cannot exhaust the heap through the
     * whole-file buffer this manifest probe would otherwise create -- matching the loader's
     * {@code MAX_POLICY_BYTES} discipline. Oversized {@code .json} operands are simply not treated as
     * manifests and fall through to OWLAPI's streaming document loader.
     */
    static final long MAX_MANIFEST_BYTES = 1_048_576L;

    /** The manifest-verified primary artifact is diffed from ONE in-memory array (JVM array bound). */
    static final long MAX_VERIFIED_ARTIFACT_BYTES = Integer.MAX_VALUE - 8L;

    private static Map<String, Object> readManifestOrNull(Path path) {
        Map<String, Object> parsed;
        try {
            if (!Files.isRegularFile(path)) {
                return null;
            }
            // ONE bounded read: a size-then-read pair would let a concurrently growing .json bypass
            // the manifest-probe cap between the two calls.
            byte[] data;
            try (var in = Files.newInputStream(path)) {
                data = in.readNBytes((int) MAX_MANIFEST_BYTES + 1);
            }
            if (data.length > MAX_MANIFEST_BYTES) {
                return null;
            }
            parsed = ContractJson.mapper().readValue(data,
                    new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (IOException | RuntimeException notAManifest) {
            // A .json that is not parseable JSON is left to the OWLAPI document loader (e.g. RDF/JSON),
            // which reports its own bounded parse error if it too cannot read it.
            return null;
        }
        return parsed != null && parsed.containsKey("manifest_version") ? parsed : null;
    }

    private static ResolvedOperand resolveManifest(Path manifestPath, Map<String, Object> manifest)
            throws IOException {
        if (!(manifest.get("manifest_version") instanceof Integer version) || version != 1) {
            throw new IllegalStateException(
                    "release manifest_version must be the supported integer value 1: "
                            + manifestPath);
        }
        Path manifestDir = manifestPath.toAbsolutePath().normalize().getParent();
        if (manifestDir == null) {
            throw new IllegalStateException("release manifest has no parent directory: " + manifestPath);
        }
        Object artifactsValue = manifest.get("artifacts");
        if (!(artifactsValue instanceof List<?> artifacts) || artifacts.isEmpty()) {
            throw new IllegalStateException(
                    "release manifest lists no artifact to diff against: " + manifestPath);
        }
        if (!(artifacts.get(0) instanceof Map<?, ?> primary)) {
            throw new IllegalStateException("release manifest artifact entry is malformed: " + manifestPath);
        }
        String artifactPath = str(primary.get("path"));
        String recordedSha = str(primary.get("sha256"));
        Object recordedBytes = primary.get("bytes");
        long recorded = recordedBytes instanceof Integer || recordedBytes instanceof Long
                ? ((Number) recordedBytes).longValue() : -1L;
        if (recorded < 0 || recorded > MAX_VERIFIED_ARTIFACT_BYTES) {
            throw new IllegalStateException("release manifest byte-length mismatch for '"
                    + artifactPath + "': the recorded length (" + recordedBytes
                    + ") is missing, not an integer, or exceeds the in-memory verification bound.");
        }
        Path resolved = authorizeArtifact(manifestDir, artifactPath);
        // ONE bounded read backs the sha256, the byte-length check, AND the diff parse below --
        // hashing the path and re-reading it later would attest a hash for content the diff never
        // saw; one extra byte proves a longer file without buffering it.
        byte[] verifiedBytes;
        try (var in = Files.newInputStream(resolved)) {
            verifiedBytes = in.readNBytes((int) recorded + 1);
        }
        if (verifiedBytes.length != recorded) {
            throw new IllegalStateException("release manifest byte-length mismatch for '"
                    + artifactPath + "': the manifest records " + recorded
                    + " bytes but the file does not match.");
        }
        String actualSha = ArtifactStore.sha256(verifiedBytes);
        if (recordedSha == null || !actualSha.equalsIgnoreCase(recordedSha)) {
            throw new IllegalStateException("release manifest sha256 mismatch for '" + artifactPath
                    + "': the manifest records " + recordedSha + " but the file hashes to " + actualSha
                    + " (a tampered or moved artifact must not be silently diffed).");
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("version_iri", manifest.get("version_iri"));
        metadata.put("artifact_path", artifactPath);
        metadata.put("sha256_verified", true);
        metadata.put("bytes_verified", true);
        return new ResolvedOperand(resolved, metadata, verifiedBytes);
    }

    /**
     * Re-validate an untrusted, manifest-supplied artifact path (the same class of bug fixed in
     * ReleaseGate.compareBaseline): reject an absolute path outright, resolve it against the manifest
     * directory, and require the resolved and real paths to stay strictly beneath the manifest
     * directory's real path. A {@code ..} escape, an absolute path, or a symlink pointing outside is
     * refused before the artifact is diffed.
     */
    private static Path authorizeArtifact(Path manifestDir, String artifactPath) throws IOException {
        if (artifactPath == null || artifactPath.isBlank()) {
            throw new IllegalStateException("release manifest primary artifact has no path");
        }
        if (WINDOWS_ABSOLUTE.matcher(artifactPath).matches() || artifactPath.startsWith("\\\\")) {
            throw new IllegalStateException("release manifest artifact path must be relative to the "
                    + "manifest directory: " + artifactPath);
        }
        Path relative;
        try {
            relative = Path.of(artifactPath);
        } catch (InvalidPathException e) {
            throw new IllegalStateException("release manifest artifact path is invalid: " + artifactPath);
        }
        if (relative.isAbsolute()) {
            throw new IllegalStateException("release manifest artifact path must be relative to the "
                    + "manifest directory: " + artifactPath);
        }
        Path realManifestDir = manifestDir.toRealPath();
        Path resolved = realManifestDir.resolve(relative).normalize();
        if (!resolved.startsWith(realManifestDir)) {
            throw new IllegalStateException("release manifest artifact path escapes the manifest "
                    + "directory: " + artifactPath);
        }
        // Resolve symlinks BEFORE any existence branch and collapse the not-found and
        // symlink-escape outcomes into ONE indistinguishable message: probing isRegularFile first
        // would follow a link to an out-of-tree target and leak, through two distinct errors,
        // whether that target exists on the victim's filesystem.
        Path real;
        try {
            real = resolved.toRealPath();
        } catch (IOException notFound) {
            throw new IllegalStateException(
                    "release manifest artifact could not be resolved beside the manifest: "
                            + artifactPath);
        }
        if (!real.startsWith(realManifestDir) || !Files.isRegularFile(real)) {
            throw new IllegalStateException(
                    "release manifest artifact could not be resolved beside the manifest: "
                            + artifactPath);
        }
        return real;
    }

    private static OWLOntology loadDocument(ResolvedOperand operand, List<String> unresolvedOut,
            boolean allowLocalCatalog) throws Exception {
        Path path = operand.document().toAbsolutePath().normalize();
        OWLOntologyManager manager = io.github.hakjuoh.protege_mcp.core.owl.OwlManagers.create();
        Map<String, Path> localMappings = new LinkedHashMap<>();
        Path confinedImportRoot = null;   // file: imports may only resolve inside the operand's folder
        if (allowLocalCatalog) {
            Path parentDir = path.getParent();
            Path realParent = parentDir == null ? null : parentDir.toRealPath();
            confinedImportRoot = realParent;
            if (realParent != null) {
                Path siblingCatalog = realParent.resolve("catalog-v001.xml");
                if (Files.isRegularFile(siblingCatalog, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isSymbolicLink(siblingCatalog)) {
                    var catDoc = io.github.hakjuoh.protege_mcp.core.workspace.OfflineCatalog.read(
                            siblingCatalog.toRealPath());
                    for (var entry : catDoc.entries()) {
                        var resolved = entry.resolved();
                        if (resolved != null && "file".equalsIgnoreCase(resolved.getScheme())) {
                            Path target = Path.of(resolved).toAbsolutePath().normalize();
                            if (!Files.isSymbolicLink(target)
                                    && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                                Path realTarget = target.toRealPath();
                                if (realTarget.startsWith(realParent)) {
                                    localMappings.putIfAbsent(entry.name(), realTarget);
                                }
                            }
                        }
                    }
                }
            }
        }
        // Map blocked/network imports to ONE private empty placeholder document so an untrusted
        // checkout cannot contact the network or leak local files; placeholder stays ANONYMOUS.
        Path placeholder = Files.createTempFile("protege-mcp-cli-blocked-imports-", ".ofn");
        try {
            Files.writeString(placeholder, "Ontology()\n", StandardCharsets.UTF_8);
            IRI placeholderIri = IRI.create(placeholder.toUri());
            for (var m : localMappings.entrySet()) {
                manager.getIRIMappers().add(new org.semanticweb.owlapi.util.SimpleIRIMapper(
                        IRI.create(m.getKey()), IRI.create(m.getValue().toUri())));
            }
            if (allowLocalCatalog) {
                final Path importRoot = confinedImportRoot;
                manager.getIRIMappers().add(iri -> {
                    String text = iri.toString();
                    if (localMappings.containsKey(text)) {
                        return null;
                    }
                    // Fail closed for EVERY scheme (file:///elsewhere would load a local file outside the
                    // operand folder; jar:http://...!/x would make the JVM issue the request itself): only a
                    // file: import confined to the operand's folder is followed.
                    if (io.github.hakjuoh.protege_mcp.core.workspace.OfflineImportGuard
                            .isConfinedLocalFile(text, importRoot)) {
                        return null;
                    }
                    return placeholderIri;
                });
            } else {
                manager.getIRIMappers().add(importIri -> placeholderIri);
            }
            OWLOntologyLoaderConfiguration config = new OWLOntologyLoaderConfiguration()
                    .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                    .setFollowRedirects(false);
            org.semanticweb.owlapi.io.OWLOntologyDocumentSource source =
                    operand.verifiedBytes() != null
                            ? new org.semanticweb.owlapi.io.StreamDocumentSource(
                                    new java.io.ByteArrayInputStream(operand.verifiedBytes()),
                                    IRI.create(path.toUri()))
                            : new FileDocumentSource(path.toFile());
            OWLOntology ontology = manager.loadOntologyFromOntologyDocument(source, config);
            if (!allowLocalCatalog) {
                ontology.getImportsDeclarations().stream()
                        .map(declaration -> declaration.getIRI().toString())
                        .sorted()
                        .forEach(unresolvedOut::add);
            } else {
                for (var decl : ontology.getImportsDeclarations()) {
                    String declIri = decl.getIRI().toString();
                    OWLOntology imp = manager.getImportedOntology(decl);
                    if (imp == null || placeholderIri.equals(manager.getOntologyDocumentIRI(imp))) {
                        if (imp != null && manager.contains(imp)) {
                            manager.removeOntology(imp);
                        }
                        if (!unresolvedOut.contains(declIri)) {
                            unresolvedOut.add(declIri);
                        }
                    }
                }
                java.util.Collections.sort(unresolvedOut);
            }
            return ontology;
        } finally {
            try {
                Files.deleteIfExists(placeholder);
            } catch (IOException bestEffortTempCleanup) {
                // Best-effort temp cleanup.
            }
        }
    }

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
                ? parseBoundedInt(opts.values.get("--limit"), "--limit", 1, 10_000)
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

    private static int exportGroundingSignals(String[] args, PrintStream out) throws Exception {
        Options opts = parse(args,
                Set.of("--project", "--output", "--expected-target-digest", "--format",
                        "--signal-types", "--since-sequence", "--since-export-digest"),
                Set.of("--dry-run", "--overwrite", "--reconcile-active", "--no-network"));
        String projectArg = required(opts, "--project");
        String outputArg = opts.values.get("--output");
        String expectedDigest = opts.values.get("--expected-target-digest");
        String format = opts.values.getOrDefault("--format", "json").toLowerCase(Locale.ROOT);
        if (!"json".equals(format) && !"jsonl".equals(format)) {
            throw new IllegalArgumentException("--format must be json or jsonl");
        }
        String rawTypes = opts.values.get("--signal-types");
        List<String> signalTypes = (rawTypes == null || rawTypes.isBlank())
                ? List.of()
                : java.util.Arrays.stream(rawTypes.split(","))
                        .map(String::trim).filter(s -> !s.isEmpty()).toList();
        Long sinceSeq = opts.values.containsKey("--since-sequence")
                ? Long.parseLong(opts.values.get("--since-sequence"))
                : null;
        String sinceDigest = opts.values.get("--since-export-digest");
        boolean reconcileActive = opts.flags.contains("--reconcile-active");
        boolean dryRun = opts.flags.contains("--dry-run") || outputArg == null;
        boolean overwrite = opts.flags.contains("--overwrite");
        Path policyPath = Path.of(projectArg);
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        if (!policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            throw new IllegalArgumentException("valid project policy is required at " + policyPath);
        }
        Path root = policy.projectRoot().toRealPath();
        Path source = GroundingSignalStore.resolveStorePath(policy, root);
        Path dest = outputArg == null
                ? source
                : root.resolve(outputArg).normalize();
        if (!dest.startsWith(root)) {
            throw new IllegalArgumentException("--output escapes project root: " + outputArg);
        }
        List<ExternalReuseLedger.Entry> reuseEntries = ExternalReuseLedger.verifiedEntries(policy);
        GroundingSignalStore.ExportResult exported = GroundingSignalStore.export(
                root, source, dest, dryRun, overwrite, expectedDigest, reuseEntries,
                new GroundingSignalStore.ExportOptions(
                        signalTypes, sinceSeq, sinceDigest, reconcileActive));
        if ("jsonl".equals(format)) {
            out.print(exported.jsonl());
            return 0;
        }
        JSON.writeValue(out, exported.toMap(root));
        out.println();
        return 0;
    }

    private static String usage() {
        return String.join("\n",
                "Usage:",
                "  protege-mcp-cli --version",
                "  protege-mcp-cli --help",
                "  protege-mcp-cli validate-policy --project FILE [--no-network] [--no-external]",
                "  protege-mcp-cli validate --project FILE [--format json|markdown|junit|sarif] [--no-network] [--no-external]",
                "  protege-mcp-cli imports lock --project FILE [--dry-run] [--output FILE] [--no-network]",
                "  protege-mcp-cli release --project FILE [--dry-run] [--output DIR] [--baseline MANIFEST] [--created-at UTC] [--limit N] [--no-network] [--no-external]",
                "  protege-mcp-cli diff --left LEFT --right RIGHT [--mode asserted|inferred|both] [--include-imports] [--policy FILE] [--limit N] [--timeout-ms MS] [--check] [--no-network]",
                "  protege-mcp-cli template inspect --source FILE --project FILE [--format auto|robot|ottr|pattern_ir] [--library FILE] [--no-network]",
                "  protege-mcp-cli template compile --source FILE --project FILE [--format auto|robot|ottr|pattern_ir] [--library FILE] [--output FILE] [--limit N] [--dry-run] [--no-network]",
                "  protege-mcp-cli template export --source FILE --format ottr|robot|pattern_ir --project FILE [--from-format auto] [--library FILE] [--output FILE] [--instances-output FILE] [--overwrite] [--no-network]",
                "  protege-mcp-cli export-grounding-signals --project FILE [--output FILE] [--dry-run] [--overwrite] [--expected-target-digest SHA] [--format json|jsonl] [--no-network]",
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
