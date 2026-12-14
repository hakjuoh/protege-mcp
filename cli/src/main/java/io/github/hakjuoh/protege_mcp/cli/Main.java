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

import org.semanticweb.owlapi.apibinding.OWLManager;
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
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.diff.SemanticDiffService;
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
import io.github.hakjuoh.protege_mcp.core.release.ReleaseReports;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.ImportLockService;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.external.ExternalReuseLedger;
import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.template.OttrTemplateParser;
import io.github.hakjuoh.protege_mcp.template.RobotTemplateParser;
import io.github.hakjuoh.protege_mcp.template.TemplateColumn;
import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostics;
import io.github.hakjuoh.protege_mcp.template.TemplateDocument;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;
import io.github.hakjuoh.protege_mcp.template.TemplatePlanExport;
import io.github.hakjuoh.protege_mcp.template.TemplateArtifactWriter;
import io.github.hakjuoh.protege_mcp.template.TemplateProfile;

/**
 * Java 17 headless surface proving the core has no Protege runtime dependency.
 *
 * <p>Exit codes: {@code 0} a gate/command passed; {@code 1} a validation/release gate
 * FAILED (a clean, loaded, but non-passing result); {@code 2} a configuration/usage error; {@code 3}
 * an execution/infrastructure error. Adopting {@code 1} for an invalid-but-loaded policy is a
 * documented change from the {@code 0.6.1} mapping, which returned {@code 2}.
 */
public final class Main {

    public static final String VERSION = "0.8.5";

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
        Map<String, Object> result = policyResult(policy);
        recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        JSON.writeValue(out, result);
        out.println();
        return exitFor(policy);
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
        String sarifSource = obfuscate ? "ontology" : rootArtifact(policy);
        for (Map.Entry<String, Path> entry : outputFiles.entrySet()) {
            String rendered = renderProjectQcFormat(entry.getKey(), combined, result, sarifSource);
            writeAtomicOutputFile(entry.getValue(), rendered);
        }
        if (writeStdout) {
            out.print(renderProjectQcFormat(format, combined, result, sarifSource));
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

    private static String renderProjectQcFormat(String format, ProjectQcReport combined,
            Map<String, Object> result, String sarifSource) throws Exception {
        return switch (format) {
            case "json" -> ReleaseReports.projectJson(result) + System.lineSeparator();
            case "markdown" -> ReleaseReports.projectMarkdown(combined, result, 100);
            case "junit" -> ReleaseReports.projectJunit(combined, null);
            case "sarif" -> ReleaseReports.projectSarifJson(combined, sarifSource)
                    + System.lineSeparator();
            default -> throw new IllegalStateException("validated format was not handled");
        };
    }

    private static void writeAtomicOutputFile(Path target, String content) throws IOException {
        Path parent = target.getParent();
        Path tmp = Files.createTempFile(parent, "." + target.getFileName() + ".", ".tmp");
        try {
            Files.writeString(tmp, content, java.nio.charset.StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException fallback) {
                Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static int renderInvalidPolicy(ProjectPolicy policy, String format, Options opts,
            boolean noExternal, PrintStream out, boolean writeStdout,
            Map<String, Path> outputFiles) throws Exception {
        Map<String, Object> result = policyResult(policy);
        result.put("scope", "policy_validation");
        recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        for (Map.Entry<String, Path> entry : outputFiles.entrySet()) {
            writeAtomicOutputFile(entry.getValue(),
                    renderInvalidPolicyFormat(entry.getKey(), policy, result, opts, noExternal));
        }
        if (writeStdout) {
            out.print(renderInvalidPolicyFormat(format, policy, result, opts, noExternal));
        }
        return exitFor(policy);
    }

    private static String renderInvalidPolicyFormat(String format, ProjectPolicy policy,
            Map<String, Object> result, Options opts, boolean noExternal) throws Exception {
        return switch (format) {
            case "json" -> JSON.writeValueAsString(result) + System.lineSeparator();
            case "markdown" -> policyMarkdown(policy, opts.flags.contains("--no-network"), noExternal)
                    + System.lineSeparator();
            case "junit" -> policyJunit(policy);
            case "sarif" -> JSON.writeValueAsString(policySarif(policy)) + System.lineSeparator();
            default -> throw new IllegalStateException("validated format was not handled");
        };
    }

    private static int renderCaptureFailure(ProjectPolicy policy, IOException failure,
            String format, Options opts, boolean noExternal, PrintStream out,
            boolean writeStdout, Map<String, Path> outputFiles) throws Exception {
        Map<String, Object> result = captureErrorEnvelope(policy, failure, "project_qc",
                opts, noExternal);
        for (Map.Entry<String, Path> entry : outputFiles.entrySet()) {
            writeAtomicOutputFile(entry.getValue(),
                    renderCaptureFailureFormat(entry.getKey(), policy, failure, result, opts, noExternal));
        }
        if (writeStdout) {
            out.print(renderCaptureFailureFormat(format, policy, failure, result, opts, noExternal));
        }
        return 3;
    }

    private static String renderCaptureFailureFormat(String format, ProjectPolicy policy,
            IOException failure, Map<String, Object> result, Options opts,
            boolean noExternal) throws Exception {
        return switch (format) {
            case "json" -> ReleaseReports.projectJson(result) + System.lineSeparator();
            case "markdown" -> captureErrorMarkdown(policy, failure, opts, noExternal);
            case "junit" -> captureErrorJunit(policy, failure);
            case "sarif" -> JSON.writeValueAsString(captureErrorSarif(policy, failure))
                    + System.lineSeparator();
            default -> throw new IllegalStateException("validated format was not handled");
        };
    }

    private static Map<String, Object> captureErrorEnvelope(ProjectPolicy policy,
            IOException failure, String scope, Options opts, boolean noExternal) {
        String errorMessage = message(failure);
        boolean lockError = isImportLockError(policy, errorMessage);
        String source = lockError ? "imports" : "workspace";
        String findingId = lockError ? "imports.lock" : "workspace.capture";
        String lockRel = lockRelativePath(policy);
        Map<String, Object> finding = new LinkedHashMap<>();
        finding.put("id", findingId);
        finding.put("source", source);
        finding.put("severity", "error");
        finding.put("message", errorMessage);
        finding.put("focus_iri", null);
        finding.put("axiom", null);
        finding.put("path", lockError ? lockRel : rootArtifact(policy));
        finding.put("rule_id", findingId);
        finding.put("waiver", null);
        finding.put("details", Map.of("error", errorMessage));

        Map<String, Object> stage = new LinkedHashMap<>();
        stage.put("stage", source);
        stage.put("required", true);
        stage.put("status", "error");
        stage.put("message", errorMessage);
        stage.put("findings", List.of(finding));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scope", scope);
        result.put("gate", "error");
        result.put("policy_loaded", reportedLoaded(policy));
        if (policy.version() > 0) result.put("policy_version", policy.version());
        if (policy.digest() != null) result.put("policy_digest", policy.digest());
        result.put("project_id", policy.effective().get("project_id"));
        result.put("policy_path", portablePolicyPath(policy));
        result.put("project_root", ".");
        result.put("surface", "headless");
        result.put("snapshot_consistent", false);
        result.put("stages_ran", 0);
        result.put("stages_skipped", 0);
        result.put("stages", List.of(stage));
        result.put("findings", List.of(finding));
        result.put("error", errorMessage);
        result.put("error_code", lockError ? "import_lock_invalid" : "workspace_capture_failed");
        if (lockError || isLockedMode(policy)) {
            Map<String, Object> verification = new LinkedHashMap<>();
            verification.put("valid", false);
            verification.put("errors", List.of(errorMessage));
            if (lockRel != null) verification.put("lockfile", lockRel);
            result.put("import_lock_verification", verification);
        }
        recordNoNetwork(opts, result);
        if (noExternal) result.put("no_external_paths", true);
        return result;
    }

    private static boolean isLockedMode(ProjectPolicy policy) {
        if (policy == null || !policy.loaded()) return false;
        Object rawImports = policy.effective().get("imports");
        return rawImports instanceof Map<?, ?> map && "locked".equals(map.get("mode"));
    }

    private static boolean isImportLockError(ProjectPolicy policy, String errorMessage) {
        if (isLockedMode(policy)) return true;
        return errorMessage != null && errorMessage.toLowerCase(Locale.ROOT).contains("lock");
    }

    private static String lockRelativePath(ProjectPolicy policy) {
        if (policy == null) return null;
        List<Path> locks = policy.assets().getOrDefault("import_lock", List.of());
        if (locks.size() == 1 && policy.projectRoot() != null) {
            Path root = policy.projectRoot().toAbsolutePath().normalize();
            Path lock = locks.get(0).toAbsolutePath().normalize();
            if (lock.startsWith(root)) {
                return root.relativize(lock).toString().replace('\\', '/');
            }
        }
        return "imports.lock.json";
    }

    private static String portablePolicyPath(ProjectPolicy policy) {
        if (policy == null || policy.path() == null) return null;
        if (policy.projectRoot() != null) {
            Path root = policy.projectRoot().toAbsolutePath().normalize();
            Path path = policy.path().toAbsolutePath().normalize();
            if (path.startsWith(root)) {
                return root.relativize(path).toString().replace('\\', '/');
            }
        }
        Path name = policy.path().getFileName();
        return name == null ? "project.yaml" : name.toString();
    }

    private static String captureErrorMarkdown(ProjectPolicy policy, IOException failure,
            Options opts, boolean noExternal) {
        StringBuilder md = new StringBuilder("# Project QC: error\n\n");
        md.append("- Project: `").append(policy.effective().get("project_id")).append("`\n");
        if (opts.flags.contains("--no-network")) md.append("- Network: `deny`\n");
        if (noExternal) md.append("- External paths: `deny`\n");
        md.append("- Error: ").append(message(failure)).append('\n');
        return md.toString();
    }

    private static String captureErrorJunit(ProjectPolicy policy, IOException failure) {
        String id = isImportLockError(policy, message(failure)) ? "imports.lock" : "workspace.capture";
        String msg = message(failure);
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<testsuites name=\"protege-mcp-project-qc\" tests=\"1\" failures=\"0\" errors=\"1\" skipped=\"0\">\n"
                + "  <testsuite name=\"" + (isImportLockError(policy, msg) ? "imports" : "workspace")
                + "\" tests=\"1\" failures=\"0\" errors=\"1\" skipped=\"0\" time=\"0\">\n"
                + "    <testcase name=\"" + id + "\" classname=\"error\" time=\"0\">\n"
                + "      <error message=\"" + xmlText(msg).replace("\"", "&quot;") + "\">"
                + xmlText(msg) + "</error>\n"
                + "    </testcase>\n"
                + "  </testsuite>\n"
                + "</testsuites>\n";
    }

    private static Map<String, Object> captureErrorSarif(ProjectPolicy policy, IOException failure) {
        String msg = message(failure);
        String id = isImportLockError(policy, msg) ? "imports.lock" : "workspace.capture";
        String uri = isImportLockError(policy, msg) ? lockRelativePath(policy) : rootArtifact(policy);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ruleId", id);
        result.put("level", "error");
        result.put("message", Map.of("text", msg));
        result.put("locations", List.of(Map.of("physicalLocation", Map.of(
                "artifactLocation", Map.of("uri", uri == null ? "ontology" : uri),
                "region", Map.of("startLine", 1)))));
        return Map.of("$schema", "https://json.schemastore.org/sarif-2.1.0.json",
                "version", "2.1.0", "runs", List.of(Map.of(
                        "tool", Map.of("driver", Map.of("name", "protege-mcp",
                                "rules", List.of(Map.of("id", id,
                                        "shortDescription", Map.of("text", id))))),
                        "results", List.of(result))));
    }

    /**
     * The shared policy-validation JSON body (0.6.1 shape). One honesty refinement:
     * {@code policy_loaded} reports whether the policy actually reached evaluation (a digest
     * exists), so a missing or unparseable file -- which the loader deliberately models as a
     * loaded-invalid result so plugin callers cannot silently fall back -- no longer prints the
     * contradictory {@code policy_loaded:true} next to {@code policy_not_found}/{@code yaml_invalid}.
     * This aligns with the exit-code contract, where those states are {@code 2} (never evaluated).
     */
    /** Whether the policy actually reached evaluation (see {@link #policyResult}). */
    private static boolean reportedLoaded(ProjectPolicy policy) {
        return policy.loaded() && policy.digest() != null;
    }

    private static Map<String, Object> policyResult(ProjectPolicy policy) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("policy_loaded", reportedLoaded(policy));
        result.put("valid", policy.valid());
        result.put("policy_path", policy.path() == null ? null : policy.path().toString());
        result.put("project_root", policy.projectRoot() == null ? null : policy.projectRoot().toString());
        result.put("policy_digest", policy.digest());
        result.put("schema_version", policy.version() == 0 ? null : policy.version());
        if (policy.migration() != null) {
            result.put("migration", policy.migration().toJson());
        }
        result.put("errors", policy.issues().stream().filter(issue -> "error".equals(issue.severity()))
                .map(issue -> issue.toJson()).toList());
        result.put("warnings", policy.issues().stream().filter(issue -> !"error".equals(issue.severity()))
                .map(issue -> issue.toJson()).toList());
        return result;
    }

    private static String policyMarkdown(ProjectPolicy policy, boolean noNetwork, boolean noExternal) {
        StringBuilder md = new StringBuilder();
        md.append("# Policy validation: ").append(policy.valid() ? "valid" : "invalid").append("\n\n");
        md.append("- Scope: `policy_validation`\n");
        md.append("- Policy loaded: ").append(reportedLoaded(policy)).append("\n");
        md.append("- Policy path: ").append(policy.path() == null ? "_none_" : "`" + policy.path() + "`")
                .append("\n");
        md.append("- Project root: ")
                .append(policy.projectRoot() == null ? "_none_" : "`" + policy.projectRoot() + "`")
                .append("\n");
        md.append("- Policy digest: ")
                .append(policy.digest() == null ? "_none_" : "`" + policy.digest() + "`").append("\n");
        if (noNetwork) {
            md.append("- Network: `deny` (--no-network is a redundant affirmation)\n");
        }
        if (noExternal) {
            md.append("- External paths: `deny` (--no-external caller constraint)\n");
        }
        md.append('\n');
        appendIssueList(md, policy, "error", "Errors");
        appendIssueList(md, policy, "warning", "Warnings");
        return md.toString();
    }

    private static void appendIssueList(StringBuilder md, ProjectPolicy policy, String severity,
            String heading) {
        List<io.github.hakjuoh.protege_mcp.policy.PolicyIssue> matching = policy.issues().stream()
                .filter(issue -> severity.equals(issue.severity())).toList();
        md.append("## ").append(heading).append(" (").append(matching.size()).append(")\n\n");
        if (matching.isEmpty()) {
            md.append("_None._\n\n");
            return;
        }
        for (io.github.hakjuoh.protege_mcp.policy.PolicyIssue issue : matching) {
            md.append("- **").append(issue.code()).append("**");
            if (issue.path() != null) {
                md.append(" `").append(issue.path()).append('`');
            }
            md.append(" \u2014 ").append(issue.message().replace("\n", " ")).append('\n');
        }
        md.append('\n');
    }

    private static String rootArtifact(ProjectPolicy policy) {
        Object value = policy.effective().get("interoperability");
        if (value instanceof Map<?, ?> interoperability) {
            Object artifact = interoperability.get("root_artifact");
            if (artifact instanceof String string && !string.isBlank()) return string;
        }
        return "ontology";
    }

    private static String policyJunit(ProjectPolicy policy) {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<testsuites name=\"protege-mcp-policy\" tests=\"1\" failures=\"")
                .append(policy.digest() == null ? 0 : 1).append("\" errors=\"")
                .append(policy.digest() == null ? 1 : 0).append("\">\n")
                .append("  <testsuite name=\"policy\" tests=\"1\" failures=\"")
                .append(policy.digest() == null ? 0 : 1).append("\" errors=\"")
                .append(policy.digest() == null ? 1 : 0).append("\" skipped=\"0\" time=\"0\">\n")
                .append("  <testcase name=\"project-policy\" classname=\"policy\" time=\"0\">\n");
        String body = policy.issues().stream().map(issue -> issue.code() + ": " + issue.message())
                .reduce((left, right) -> left + "\n" + right).orElse("invalid project policy");
        String element = policy.digest() == null ? "error" : "failure";
        xml.append("    <").append(element).append(" message=\"invalid project policy\">")
                .append(xmlText(body)).append("</").append(element).append(">\n")
                .append("  </testcase>\n  </testsuite>\n</testsuites>\n");
        return xml.toString();
    }

    private static Map<String, Object> policySarif(ProjectPolicy policy) {
        List<Map<String, Object>> rules = new ArrayList<>();
        List<Map<String, Object>> results = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (var issue : policy.issues()) {
            String id = "policy." + issue.code();
            if (seen.add(id)) rules.add(Map.of("id", id,
                    "shortDescription", Map.of("text", issue.code())));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ruleId", id);
            result.put("level", "error".equals(issue.severity()) ? "error" : "warning");
            result.put("message", Map.of("text", issue.message()));
            result.put("locations", List.of(Map.of("physicalLocation", Map.of(
                    "artifactLocation", Map.of("uri", "project-policy"),
                    "region", Map.of("startLine", 1)))));
            results.add(result);
        }
        return Map.of("$schema", "https://json.schemastore.org/sarif-2.1.0.json",
                "version", "2.1.0", "runs", List.of(Map.of(
                        "tool", Map.of("driver", Map.of("name", "protege-mcp", "rules", rules)),
                        "results", results)));
    }

    private static String xmlText(String value) {
        StringBuilder safe = new StringBuilder(value.length());
        value.codePoints().filter(codePoint -> codePoint == 0x9 || codePoint == 0xA
                        || codePoint == 0xD || codePoint >= 0x20 && codePoint <= 0xD7FF
                        || codePoint >= 0xE000 && codePoint <= 0xFFFD
                        || codePoint >= 0x10000 && codePoint <= 0x10FFFF)
                .forEach(safe::appendCodePoint);
        return safe.toString().replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    /**
     * A valid policy passes (exit 0). An invalid policy that was still fully evaluated -- parsed,
     * schema-valid, semantic checks run, so a canonical {@code policy_digest} was computed -- is a
     * gate-style failure (exit 1). A policy that could not be brought to an evaluable form (missing,
     * unparseable, schema-invalid, oversized, unreadable) never gets a digest and is a configuration
     * error (exit 2).
     */
    private static int exitFor(ProjectPolicy policy) {
        if (policy.valid()) {
            return 0;
        }
        return policy.digest() != null ? 1 : 2;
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
            Map<String, Object> invalid = policyResult(policy);
            invalid.put("scope", "release");
            invalid.put("prepared", false);
            invalid.put("dry_run", dryRun);
            invalid.put("artifacts", List.of());
            recordNoNetwork(opts, invalid);
            if (noExternal) invalid.put("no_external_paths", true);
            JSON.writeValue(out, invalid);
            out.println();
            return exitFor(policy);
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
            Map<String, Object> errorResult = captureErrorEnvelope(policy, captureOrReleaseError,
                    "release", opts, noExternal);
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
        OWLOntology leftOntology = includeImports
                ? loadDocumentWithLocalImports(left, leftUnresolved)
                : loadDocument(left, leftUnresolved);
        OWLOntology rightOntology = includeImports
                ? loadDocumentWithLocalImports(right, rightUnresolved)
                : loadDocument(right, rightUnresolved);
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

    private static OWLOntology loadDocument(ResolvedOperand operand, List<String> unresolvedOut)
            throws Exception {
        Path path = operand.document();
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        // Map every import IRI to ONE private empty placeholder document, so an untrusted checkout
        // cannot make this asserted-only CLI contact localhost, cloud metadata, the public network,
        // or any local file it names -- and cannot amplify temp usage either: however many imports a
        // hostile document declares, the cost is exactly this placeholder file. Each import must
        // genuinely RESOLVE rather than merely fail under SILENT handling (OWLAPI's Manchester frame
        // parser dereferences each imported ontology without a null guard), and the placeholder must
        // stay ANONYMOUS (Turtle/RDF-XML set a root's own ontology IRI only at the END of the
        // streaming parse -- a placeholder claiming an import IRI would collide with a self-importing
        // root's trailing SetOntologyID). The first import loads the placeholder; the manager
        // resolves every further import IRI to that already-loaded ontology by document IRI
        // (loadImports requests allowExists=true). The primary document is a FileDocumentSource and
        // does not consult this mapper.
        Path placeholder = Files.createTempFile("protege-mcp-cli-blocked-imports-", ".ofn");
        try {
            Files.writeString(placeholder, "Ontology()\n", StandardCharsets.UTF_8);
            IRI placeholderIri = IRI.create(placeholder.toUri());
            manager.getIRIMappers().add(importIri -> placeholderIri);
            OWLOntologyLoaderConfiguration config = new OWLOntologyLoaderConfiguration()
                    .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                    .setFollowRedirects(false);
            // A manifest-verified operand parses the EXACT bytes its sha256 covered; a plain
            // document operand streams from the file as before.
            org.semanticweb.owlapi.io.OWLOntologyDocumentSource source =
                    operand.verifiedBytes() != null
                            ? new org.semanticweb.owlapi.io.StreamDocumentSource(
                                    new java.io.ByteArrayInputStream(operand.verifiedBytes()),
                                    IRI.create(path.toUri()))
                            : new FileDocumentSource(path.toFile());
            OWLOntology ontology = manager.loadOntologyFromOntologyDocument(source, config);
            // Every declared import was deliberately satisfied WITHOUT fetching its axioms; report
            // them all, sorted, so the omitted closure stays visible in the output.
            ontology.getImportsDeclarations().stream()
                    .map(declaration -> declaration.getIRI().toString())
                    .sorted()
                    .forEach(unresolvedOut::add);
            return ontology;
        } finally {
            try {
                Files.deleteIfExists(placeholder);
            } catch (IOException bestEffortTempCleanup) {
                // Cleanup of the private placeholder must neither fail a successful diff nor mask
                // the real load error.
            }
        }
    }

    private static OWLOntology loadDocumentWithLocalImports(ResolvedOperand operand,
            List<String> unresolvedOut) throws Exception {
        Path path = operand.document().toAbsolutePath().normalize();
        Path parentDir = path.getParent();
        Path realParent = parentDir == null ? null : parentDir.toRealPath();
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        Map<String, Path> localMappings = new LinkedHashMap<>();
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
        Path sentinelFile = Files.createTempFile("protege-mcp-cli-missing-imports-", ".ofn");
        try {
            Files.writeString(sentinelFile, "Ontology()\n", StandardCharsets.UTF_8);
            IRI sentinelIri = IRI.create(sentinelFile.toUri());
            for (var m : localMappings.entrySet()) {
                manager.getIRIMappers().add(new org.semanticweb.owlapi.util.SimpleIRIMapper(
                        IRI.create(m.getKey()), IRI.create(m.getValue().toUri())));
            }
            manager.getIRIMappers().add(iri -> {
                String text = iri.toString();
                if (!localMappings.containsKey(text)) {
                    String low = text.toLowerCase(Locale.ROOT);
                    if (low.startsWith("http://") || low.startsWith("https://")
                            || low.startsWith("ftp://")) {
                        return sentinelIri;
                    }
                }
                return null;
            });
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
            for (var decl : ontology.getImportsDeclarations()) {
                String declIri = decl.getIRI().toString();
                OWLOntology imp = manager.getImportedOntology(decl);
                if (imp == null || sentinelIri.equals(manager.getOntologyDocumentIRI(imp))) {
                    if (imp != null && manager.contains(imp)) {
                        manager.removeOntology(imp);
                    }
                    if (!unresolvedOut.contains(declIri)) {
                        unresolvedOut.add(declIri);
                    }
                }
            }
            java.util.Collections.sort(unresolvedOut);
            return ontology;
        } finally {
            try {
                Files.deleteIfExists(sentinelFile);
            } catch (IOException ignored) {
            }
        }
    }

    // ===================================================================== stdio MCP

    private static int serve(String[] args, InputStream in, PrintStream out) throws Exception {
        Options opts = parse(args,
                Set.of("--transport", "--project", "--capabilities", "--tool-profile"),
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
        HeadlessToolService service = new HeadlessToolService(policyPath,
                new org.semanticweb.HermiT.ReasonerFactory(), Clock.systemUTC());
        return HeadlessStdioServer.serve(in, out, service, capabilities, toolProfile);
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
        Path ancestor = parent;
        while (ancestor != null && !Files.exists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(ancestor)) {
                throw new IOException("template output has a symbolic-link parent: " + configured);
            }
            ancestor = ancestor.getParent();
        }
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
            throw new IllegalArgumentException("template requires a subcommand: inspect or compile");
        }
        String subcommand = args[1];
        String[] subArgs = new String[args.length - 1];
        subArgs[0] = subcommand;
        System.arraycopy(args, 2, subArgs, 1, args.length - 2);

        return switch (subcommand) {
            case "inspect" -> templateInspect(subArgs, out);
            case "compile" -> templateCompile(subArgs, out);
            default -> throw new IllegalArgumentException("unknown template subcommand: " + subcommand);
        };
    }

    private static int templateInspect(String[] args, PrintStream out) throws Exception {
        Options opts = parse(args, Set.of("--source", "--format", "--project"),
                Set.of("--no-network"));
        String source = required(opts, "--source");
        ProjectPolicy policy = loadTemplatePolicy(opts.values.get("--project"));
        Path projectRoot = policy.projectRoot().toRealPath();
        Path sourcePath = templateSourcePath(source, projectRoot);
        byte[] rawBytes = readTemplateBytes(projectRoot, sourcePath);
        String formatArg = opts.values.getOrDefault("--format", "auto");
        TemplateProfile profile = TemplateProfile.resolve(formatArg, source);
        TemplateDocument doc = profile == TemplateProfile.OTTR_1_0
                ? OttrTemplateParser.parse(rawBytes, source)
                : RobotTemplateParser.parse(rawBytes, source);

        Map<String, String> prefixMap = new LinkedHashMap<>();
        if (policy.effective() != null && policy.effective().get("prefixes") instanceof Map<?, ?> pMap) {
            for (Map.Entry<?, ?> e : pMap.entrySet()) {
                if (e.getKey() instanceof String k && e.getValue() instanceof String v) {
                    prefixMap.put(k, v);
                }
            }
        }
        TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, prefixMap);

        List<Map<String, Object>> columns = new ArrayList<>();
        for (TemplateColumn col : doc.columns()) {
            columns.add(Map.of(
                    "index", col.index(),
                    "header", col.header(),
                    "directive", col.rawDirective(),
                    "type", col.directive().type().name()
            ));
        }

        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", source);
        result.put("format", doc.profile().id());
        result.put("template_digest", doc.templateDigest());
        result.put("valid", !doc.hasErrors() && compiled.success());
        result.put("row_count", doc.rows().size());
        result.put("column_count", doc.columns().size());
        result.put("columns", columns);
        result.put("entity_count", compiled.generatedEntityCount());
        result.put("prefix_map", compiled.effectivePrefixes());
        result.put("diagnostics", rendered.diagnostics());
        result.put("diagnostics_truncated", rendered.truncated());

        recordNoNetwork(opts, result);
        JSON.writeValue(out, result);
        out.println();
        return (!doc.hasErrors() && compiled.success()) ? 0 : 1;
    }

    private static int templateCompile(String[] args, PrintStream out) throws Exception {
        Options opts = parse(args, Set.of("--source", "--format", "--project", "--output", "--limit"),
                Set.of("--no-network", "--dry-run"));
        String source = required(opts, "--source");
        ProjectPolicy policy = loadTemplatePolicy(opts.values.get("--project"));
        Path projectRoot = policy.projectRoot().toRealPath();
        Path sourcePath = templateSourcePath(source, projectRoot);
        byte[] rawBytes = readTemplateBytes(projectRoot, sourcePath);
        String formatArg = opts.values.getOrDefault("--format", "auto");
        TemplateProfile profile = TemplateProfile.resolve(formatArg, source);
        TemplateDocument doc = profile == TemplateProfile.OTTR_1_0
                ? OttrTemplateParser.parse(rawBytes, source)
                : RobotTemplateParser.parse(rawBytes, source);

        Map<String, String> prefixMap = new LinkedHashMap<>();
        if (policy.effective() != null && policy.effective().get("prefixes") instanceof Map<?, ?> pMap) {
            for (Map.Entry<?, ?> e : pMap.entrySet()) {
                if (e.getKey() instanceof String k && e.getValue() instanceof String v) {
                    prefixMap.put(k, v);
                }
            }
        }
        int limit = 10_000;
        if (opts.values.containsKey("--limit")) {
            try {
                limit = Integer.parseInt(opts.values.get("--limit"));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("--limit must be an integer between 1 and 10000");
            }
            if (limit < 1 || limit > 10_000) {
                throw new IllegalArgumentException("--limit must be between 1 and 10000");
            }
        }
        TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, prefixMap, limit);

        String outputArg = opts.values.get("--output");
        boolean dryRun = opts.flags.contains("--dry-run") || outputArg == null;
        boolean writeArtifact = !dryRun && outputArg != null && compiled.success();
        TemplatePlanExport.Prepared exported = TemplatePlanExport.prepare(
                source, doc.profile(), doc.templateDigest(), compiled, writeArtifact);
        String writtenArtifactPath = null;
        if (writeArtifact) {
            Path outputPath = templateOutputPath(outputArg, projectRoot);
            TemplateArtifactWriter.write(projectRoot, outputPath, exported.artifactBytes());
            writtenArtifactPath = outputArg;
        }

        TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", source);
        result.put("format", doc.profile().id());
        result.put("template_digest", doc.templateDigest());
        result.put("compiled", compiled.success());
        result.put("compiler_version", compiled.compilerVersion());
        result.put("plan_fingerprint", exported.planFingerprint());
        result.put("row_count", compiled.rowCount());
        result.put("entity_count", compiled.generatedEntityCount());
        result.put("axiom_count", compiled.generatedAxiomCount());
        result.put("operations", exported.inlineOperations());
        result.put("operations_truncated", exported.operationsTruncated());
        result.put("axiom_type_counts", compiled.axiomTypeCounts());
        if (writtenArtifactPath != null) {
            result.put("artifact_path", writtenArtifactPath);
        }
        result.put("diagnostics", rendered.diagnostics());
        result.put("diagnostics_truncated", rendered.truncated());

        recordNoNetwork(opts, result);
        JSON.writeValue(out, result);
        out.println();
        return compiled.success() ? 0 : 1;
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
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dry_run", exported.dryRun());
        result.put("written", exported.written());
        result.put("source_path", root.relativize(exported.sourcePath()).toString().replace('\\', '/'));
        result.put("output_path", root.relativize(exported.outputPath()).toString().replace('\\', '/'));
        result.put("record_count", exported.recordCount());
        result.put("bytes", exported.bytes());
        result.put("export_digest", exported.exportDigest());
        result.put("counts_by_type", exported.countsByType());
        result.put("latest_sequence", exported.latestSequence());
        result.put("reconciled", exported.reconciled());
        if (exported.dryRun() || exported.bytes() <= GroundingSignalStore.MAX_BYTES) {
            result.put("jsonl", exported.jsonl());
        }
        JSON.writeValue(out, result);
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
                "  protege-mcp-cli template inspect --source FILE --project FILE [--format auto|robot|ottr] [--no-network]",
                "  protege-mcp-cli template compile --source FILE --project FILE [--format auto|robot|ottr] [--output FILE] [--limit N] [--dry-run] [--no-network]",
                "  protege-mcp-cli export-grounding-signals --project FILE [--output FILE] [--dry-run] [--overwrite] [--expected-target-digest SHA] [--format json|jsonl] [--no-network]",
                "  protege-mcp-cli serve --transport stdio --project FILE [--capabilities CAP,...] [--tool-profile PROFILE]",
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
