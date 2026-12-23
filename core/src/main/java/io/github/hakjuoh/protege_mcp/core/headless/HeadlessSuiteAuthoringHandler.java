package io.github.hakjuoh.protege_mcp.core.headless;

import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.bool;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.integer;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.optText;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.stringList;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat;
import io.github.hakjuoh.protege_mcp.core.qc.ConflictSuiteService;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.CqInput;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.Options;
import io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.SuiteFixtureInput;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageExecution;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageVerdict;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteAuthoringService;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteAuthoringService.ExtraAssertionInput;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteAuthoringService.IndividualSpec;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteAuthoringService.PropertyValueInput;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteAuthoringService.ScaffoldResult;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteService;
import io.github.hakjuoh.protege_mcp.core.workspace.AtomicFiles;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileWriter;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.CapturedPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.PolicySourcePin;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyPatcher;

/**
 * Headless stdio handlers for {@code analyze_cq_coverage}, {@code scaffold_abox_fixture},
 * {@code add_test_suite}, and {@code add_conflict_suite}.
 */
final class HeadlessSuiteAuthoringHandler {

    private HeadlessSuiteAuthoringHandler() {
    }

    static Map<String, Object> analyzeCqCoverage(
            HeadlessSessionWorkspace session, Map<String, Object> args) throws IOException {
        requireFixedPolicyPath(session, args);
        boolean includeImports = bool(args, "include_imports", false);
        String entityType = optText(args, "entity_type");
        boolean onlyUncovered = bool(args, "only_uncovered", false);
        int limit = integer(args, "limit", CoverageAuditService.DEFAULT_LIMIT, 1, 200);
        int offset = integer(args, "offset", 0, 0, Integer.MAX_VALUE);
        List<String> explicitShaclArgs = stringList(args, "shacl_paths");

        final Options options;
        try {
            options = new Options(includeImports, entityType, onlyUncovered, limit, offset);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage());
        }

        ProjectPolicy policy = session.policy();
        Path root = requireProjectRoot(policy);
        Set<Path> shaclPathSet = new LinkedHashSet<>();
        for (String raw : explicitShaclArgs) {
            shaclPathSet.add(resolveConfinedFile(root, raw, "shacl_paths"));
        }
        List<SuiteFixtureInput> testSuites = new ArrayList<>();
        List<SuiteFixtureInput> conflictSuites = new ArrayList<>();
        if (policy != null && policy.loaded() && policy.valid()) {
            shaclPathSet.addAll(policy.assets().getOrDefault("shacl", List.of()));
            shaclPathSet.addAll(policy.assets().getOrDefault("test_suite_shacl", List.of()));
            shaclPathSet.addAll(policy.assets().getOrDefault("conflict_shacl", List.of()));
            for (TestSuiteService.SuiteSpec spec : TestSuiteService.resolveSuites(policy, null)) {
                testSuites.add(new SuiteFixtureInput(spec.id(), spec.resolvedDataPaths()));
            }
            for (ConflictSuiteService.SuiteSpec spec : ConflictSuiteService.resolveSuites(policy, null)) {
                List<Path> paths = spec.resolvedPath() == null ? List.of() : List.of(spec.resolvedPath());
                conflictSuites.add(new SuiteFixtureInput(spec.id(), paths));
            }
        }

        OWLOntology isolated = session.isolatedActiveCopy();
        List<CqInput> cqs = session.loadCoverageCqs();
        Map<String, String> prefixes = session.collectPrefixes();
        return CoverageAuditService.analyze(
                isolated, cqs, prefixes, List.copyOf(shaclPathSet),
                testSuites, conflictSuites, options);
    }

    static Map<String, Object> scaffoldAboxFixture(
            HeadlessSessionWorkspace session, OWLReasonerFactory reasonerFactory,
            Map<String, Object> args) throws IOException {
        requireFixedPolicyPath(session, args);
        boolean dryRun = bool(args, "dry_run", true);
        boolean overwrite = bool(args, "overwrite", false);
        String outputArg = optText(args, "output");
        int timeoutMs = integer(args, "timeout_ms", 30_000, 100, 300_000);

        if (!dryRun) {
            if (!Boolean.TRUE.equals(args.get("confirm"))) {
                throw failure("confirmation_required",
                        "scaffold_abox_fixture requires confirm=true when dry_run=false.");
            }
            if (outputArg == null || outputArg.isBlank()) {
                throw failure("invalid_request",
                        "Parameter 'output' is required when dry_run=false.");
            }
        }

        ProjectPolicy policy = session.policy();
        Path root = requireProjectRoot(policy);
        List<String> shaclArgs = stringList(args, "shacl_paths");
        List<Path> shaclPaths = new ArrayList<>();
        if (!shaclArgs.isEmpty()) {
            for (String sp : shaclArgs) {
                shaclPaths.add(resolveConfinedFile(root, sp, "shacl_paths"));
            }
        } else if (policy != null && policy.loaded() && policy.valid()) {
            shaclPaths.addAll(policy.assets().getOrDefault("shacl", List.of()));
        }

        List<IndividualSpec> individuals = parseIndividuals(objList(args, "individuals"));
        List<ExtraAssertionInput> extras = parseExtraAssertions(objList(args, "extra_assertions"));
        String fixtureOntIri = optText(args, "ontology_iri");
        boolean importsActive = bool(args, "imports_active", true);
        boolean allDifferent = bool(args, "all_different", true);
        boolean allowUndeclared = bool(args, "allow_undeclared", false);
        OntologySerializationFormat format = parseFormat(optText(args, "format"));

        OWLOntology isolated = session.isolatedActiveCopy();
        Map<String, String> prefixes = session.collectPrefixes();

        final ScaffoldResult built;
        try {
            built = runWithTimeout(timeoutMs, "scaffold_abox_fixture", () ->
                    TestSuiteAuthoringService.buildAboxFixture(
                            isolated, fixtureOntIri, importsActive,
                            individuals, allDifferent, extras, allowUndeclared,
                            format, prefixes, reasonerFactory, shaclPaths, timeoutMs));
        } catch (TestSuiteAuthoringService.UnresolvedTBoxException e) {
            throw new HeadlessExecutionException("unresolved_tbox_references", e.getMessage(),
                    Map.of("unresolved_references", e.unresolvedReferences(),
                            "effects_prevented", true), false, e);
        }

        if (dryRun) {
            return built.response();
        }

        Path destination = resolveDestination(root, outputArg, overwrite);
        Path parent = destination.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
            if (!parent.toRealPath().startsWith(root.toRealPath())) {
                throw failure("project_containment_violation",
                        "Output parent escapes project_root.");
            }
        }
        if (!overwrite) {
            SecureProjectFileWriter.writeNewFile(root, destination, built.serializedBytes());
        } else {
            if (Files.isSymbolicLink(destination)) {
                throw failure("symlink_forbidden",
                        "Refusing to overwrite symbolic link: " + outputArg);
            }
            AtomicFiles.writeBytes(destination, built.serializedBytes(), ".abox-fixture-");
        }
        Map<String, Object> out = new LinkedHashMap<>(built.response());
        out.put("written", true);
        out.put("output_path", destination.toString());
        return out;
    }

    static Map<String, Object> addSuite(
            HeadlessSessionWorkspace session, OWLReasonerFactory reasonerFactory,
            Map<String, Object> args, boolean conflictSuite) throws IOException {
        requireFixedPolicyPath(session, args);
        String id = reqText(args, "id");
        boolean dryRun = bool(args, "dry_run", true);
        boolean verify = bool(args, "verify", true);
        boolean requirePassing = bool(args, "require_passing", true);
        boolean overwrite = bool(args, "overwrite", false);
        int timeoutMs = integer(args, "timeout_ms", 30_000, 100, 300_000);

        if (!dryRun && !Boolean.TRUE.equals(args.get("confirm"))) {
            throw failure("confirmation_required",
                    (conflictSuite ? "add_conflict_suite" : "add_test_suite")
                            + " requires confirm=true when dry_run=false.");
        }

        ProjectPolicy existingPolicy = session.policy();
        if (existingPolicy == null || !existingPolicy.loaded() || !existingPolicy.valid()
                || existingPolicy.path() == null || existingPolicy.projectRoot() == null) {
            throw failure("invalid_project_policy",
                    "Suite registration requires a loaded, valid .protege-mcp/project.yaml policy.");
        }
        Path policyFile = existingPolicy.path();
        Path projectRoot = requireProjectRoot(existingPolicy);

        List<String> shaclPaths = stringList(args, "shacl_paths");
        for (String sp : shaclPaths) {
            resolveConfinedFile(projectRoot, sp, "shacl_paths");
        }

        final Function<ProjectPolicy, Map<String, Object>> patchBuilder;
        if (conflictSuite) {
            String path = reqText(args, "path");
            resolveConfinedFile(projectRoot, path, "path");
            String expectedFailure = reqText(args, "expected_failure");
            String description = optText(args, "description");
            String tier = optText(args, "tier");
            boolean privateData = bool(args, "private_data", true);
            patchBuilder = policy -> TestSuiteAuthoringService.buildConflictSuitePatch(
                    policy, id, path, expectedFailure, description, shaclPaths, tier,
                    privateData, overwrite);
        } else {
            List<String> dataPaths = stringList(args, "data_paths");
            for (String dp : dataPaths) {
                resolveConfinedFile(projectRoot, dp, "data_paths");
            }
            String cqConv = optText(args, "cq_convention");
            String cqPath = optText(args, "cq_path");
            if (cqPath != null && !cqPath.isBlank()) {
                resolveConfinedPath(projectRoot, cqPath, "cq_path",
                        "robot-sparql-dir".equals(cqConv));
            }
            String domain = optText(args, "domain");
            String description = optText(args, "description");
            String tier = optText(args, "tier");
            String graphMode = optText(args, "graph_mode");
            boolean privateData = bool(args, "private_data", true);
            patchBuilder = policy -> TestSuiteAuthoringService.buildTestSuitePatch(
                    policy, id, dataPaths, domain, description, shaclPaths, cqConv, cqPath, tier,
                    graphMode, privateData, overwrite);
        }

        PolicySourcePin pin = ProjectPolicyLoader.pinCanonicalPolicy(
                policyFile.toAbsolutePath().normalize(), projectRoot);
        CapturedPolicy capturedPolicy = ProjectPolicyLoader.captureStablePolicy(pin);
        String originalYaml = new String(capturedPolicy.bytes(), StandardCharsets.UTF_8);

        ProjectPolicy lockedPolicy = ProjectPolicyLoader.load(
                policyFile, null, null, List.of("HermiT"), true);
        Map<String, Object> patch;
        try {
            patch = patchBuilder.apply(lockedPolicy);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage());
        }
        String patchedYaml = ProjectPolicyPatcher.apply(originalYaml, patch);
        byte[] patchedBytes = patchedYaml.getBytes(StandardCharsets.UTF_8);

        ProjectPolicy candidatePolicy = validateCandidate(policyFile, patchedBytes);
        if (!candidatePolicy.valid()) {
            throw new HeadlessExecutionException("policy_invalid",
                    "Patched project policy failed validation without modifying project.yaml.",
                    Map.of("errors", candidatePolicy.issues().stream()
                            .map(i -> Map.of("code", i.code(), "path", i.path(),
                                    "message", i.message()))
                            .toList(),
                            "effects_prevented", true),
                    false, null);
        }

        OWLOntology isolated = session.isolatedActiveCopy();
        boolean verified = false;
        boolean verificationPassed = true;
        String verdict = "skipped";
        Map<String, Object> verificationDetails = Map.of();
        if (verify) {
            QcStageExecution stage = runWithTimeout(timeoutMs,
                    conflictSuite ? "add_conflict_suite" : "add_test_suite",
                    () -> {
                        Set<OWLOntology> closure = isolated.getImportsClosure();
                        if (conflictSuite) {
                            return ConflictSuiteService.evaluate(
                                    candidatePolicy, closure, reasonerFactory,
                                    null, timeoutMs, 100, 1, id.trim());
                        }
                        return TestSuiteService.evaluate(
                                candidatePolicy, closure, reasonerFactory,
                                null, GraphMode.AUTO, timeoutMs, 100, 1, id.trim());
                    });
            verified = true;
            verdict = stage.verdict().legacyVerdict() == null ? "skipped"
                    : stage.verdict().legacyVerdict();
            Map<String, Object> suiteRow = findSuiteResultRow(stage.details(), id.trim());
            if (suiteRow != null) {
                verificationDetails = compactVerificationDetails(suiteRow);
                verificationPassed = Boolean.TRUE.equals(suiteRow.get("passed"));
            } else {
                verificationPassed = stage.verdict() == QcStageVerdict.PASS
                        || stage.verdict() == QcStageVerdict.WARNING;
            }
            if (requirePassing && !verificationPassed) {
                throw new HeadlessExecutionException("suite_verification_failed",
                        "Suite '" + id + "' failed isolated verification (" + verdict
                                + "); project.yaml was not modified.",
                        Map.of("suite_id", id.trim(),
                                "verdict", verdict,
                                "verification_details", verificationDetails,
                                "effects_prevented", true),
                        false, null);
            }
        }

        boolean written = false;
        if (!dryRun) {
            if (!capturedPolicy.isCurrent()) {
                throw failure("policy_changed",
                        "Project policy changed before suite registration could be committed.");
            }
            AtomicFiles.writeBytes(policyFile, patchedBytes, ".project-suite-");
            written = true;
            session.refreshPolicy(ProjectPolicyLoader.load(
                    policyFile, null, null, List.of("HermiT"), true));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("suite_id", id.trim());
        out.put("suite_kind", conflictSuite ? "conflict_suites" : "test_suites");
        out.put("policy_path", policyFile.toString());
        out.put("policy_valid", candidatePolicy.valid());
        if (candidatePolicy.digest() != null) {
            out.put("policy_digest", candidatePolicy.digest());
        }
        out.put("written", written);
        out.put("dry_run", dryRun);
        out.put("verified", verified);
        if (verified) {
            out.put("verification_passed", verificationPassed);
            out.put("verification_verdict", verdict);
            out.put("verification_details", verificationDetails);
        }
        out.put("review_required", !verificationPassed);
        return out;
    }

    private static ProjectPolicy validateCandidate(Path policyFile, byte[] bytes) throws IOException {
        Path normalized = policyFile.toAbsolutePath().normalize();
        Path parent = normalized.getParent();
        Path probe = Files.createTempFile(parent, ".project-candidate-", ".yaml");
        try {
            Files.write(probe, bytes);
            return ProjectPolicyLoader.load(probe, null, null, List.of("HermiT"), true);
        } finally {
            Files.deleteIfExists(probe);
        }
    }

    static void requireFixedPolicyPath(HeadlessSessionWorkspace session, Map<String, Object> args)
            throws IOException {
        String configured = optText(args, "policy_path");
        if (configured == null || configured.isBlank()) {
            return;
        }
        Path root = session.projectRoot();
        Path raw = Path.of(configured.trim());
        Path resolved = (raw.isAbsolute() ? raw : root.resolve(raw)).toAbsolutePath().normalize();
        Path fixed = session.policyPath().toAbsolutePath().normalize();
        if (!fixed.equals(resolved)) {
            throw failure("policy_path_mismatch",
                    "The headless adapter is fixed to its startup policy path.");
        }
    }

    static Path requireProjectRoot(ProjectPolicy policy) throws IOException {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            throw failure("invalid_project_policy",
                    "This operation requires a loaded, valid project policy.");
        }
        return policy.projectRoot().toRealPath();
    }

    static Path resolveConfinedFile(Path root, String configured, String fieldName) throws IOException {
        return resolveConfinedPath(root, configured, fieldName, false);
    }

    private static Path resolveConfinedPath(Path root, String configured, String fieldName,
            boolean expectDirectory) throws IOException {
        if (configured == null || configured.isBlank()) {
            throw failure("invalid_request", fieldName + " entry cannot be blank.");
        }
        Path raw = Path.of(configured.trim());
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        if (Files.isSymbolicLink(candidate)) {
            throw failure("symlink_forbidden",
                    fieldName + " entry cannot be a symbolic link: " + configured);
        }
        if (!Files.exists(candidate)) {
            throw failure("file_not_found", fieldName + " path does not exist: " + configured);
        }
        Path real = candidate.toRealPath();
        if (!real.startsWith(root)) {
            throw failure("project_containment_violation",
                    fieldName + " path must stay inside project_root: " + configured);
        }
        if (expectDirectory ? !Files.isDirectory(real) : !Files.isRegularFile(real)) {
            throw failure("invalid_request", fieldName + " must be a "
                    + (expectDirectory ? "directory" : "regular file") + ": " + configured);
        }
        return real;
    }

    private static Path resolveDestination(Path root, String outputArg, boolean overwrite)
            throws IOException {
        Path raw = Path.of(outputArg.trim());
        Path candidate = (raw.isAbsolute() ? raw : root.resolve(raw)).toAbsolutePath().normalize();
        if (!candidate.startsWith(root)) {
            throw failure("project_containment_violation",
                    "Output path must stay inside project_root: " + outputArg);
        }
        if (Files.isSymbolicLink(candidate)) {
            throw failure("symlink_forbidden",
                    "Output path cannot be a symbolic link: " + outputArg);
        }
        if (Files.exists(candidate) && !overwrite) {
            throw failure("file_already_exists",
                    "Output file already exists (pass overwrite=true to replace): " + outputArg);
        }
        return candidate;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findSuiteResultRow(Map<String, Object> details, String id) {
        if (details == null || !(details.get("suites") instanceof List<?> list)) {
            return null;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> m && id.equals(m.get("id"))) {
                return (Map<String, Object>) m;
            }
        }
        return null;
    }

    private static Map<String, Object> compactVerificationDetails(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : List.of("status", "passed", "verdict", "detected_by",
                "shacl_violation_count", "violation_count", "rule_id", "finding_code")) {
            Object val = row.get(key);
            if (val != null) {
                out.put(key, val);
            }
        }
        return out;
    }

    private static List<IndividualSpec> parseIndividuals(List<Map<String, Object>> rawList) {
        List<IndividualSpec> specs = new ArrayList<>(rawList.size());
        for (Map<String, Object> m : rawList) {
            String id = reqText(m, "id");
            List<String> types = stringList(m, "types");
            String label = optText(m, "label");
            List<PropertyValueInput> anns = parsePropValues(objList(m, "annotations"));
            List<PropertyValueInput> ops = parsePropValues(objList(m, "object_properties"));
            List<PropertyValueInput> dps = parsePropValues(objList(m, "data_properties"));
            specs.add(new IndividualSpec(id, types, label, anns, ops, dps));
        }
        return specs;
    }

    private static List<PropertyValueInput> parsePropValues(List<Map<String, Object>> rawList) {
        List<PropertyValueInput> out = new ArrayList<>(rawList.size());
        for (Map<String, Object> m : rawList) {
            String property = reqText(m, "property");
            Object valObj = m.get("value");
            String value = valObj == null ? null : String.valueOf(valObj);
            if (value == null || value.isBlank()) {
                throw failure("invalid_request", "Missing required 'value' for property " + property);
            }
            out.add(new PropertyValueInput(
                    property, value, optText(m, "datatype"), optText(m, "lang")));
        }
        return out;
    }

    private static List<ExtraAssertionInput> parseExtraAssertions(List<Map<String, Object>> rawList) {
        List<ExtraAssertionInput> out = new ArrayList<>(rawList.size());
        for (Map<String, Object> m : rawList) {
            out.add(new ExtraAssertionInput(
                    reqText(m, "kind"),
                    optText(m, "property"),
                    optText(m, "subject"),
                    optText(m, "object"),
                    optText(m, "value"),
                    optText(m, "datatype"),
                    optText(m, "lang"),
                    stringList(m, "individuals")));
        }
        return out;
    }

    private static OntologySerializationFormat parseFormat(String raw) {
        if (raw == null || raw.isBlank()) {
            return OntologySerializationFormat.TURTLE;
        }
        try {
            return OntologySerializationFormat.parse(raw);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objList(Map<String, Object> args, String key) {
        Object raw = args.get(key);
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw failure("invalid_request", "'" + key + "' must be an array.");
        }
        List<Map<String, Object>> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw failure("invalid_request", "Each item in '" + key + "' must be an object.");
            }
            out.add((Map<String, Object>) map);
        }
        return out;
    }

    private static String reqText(Map<String, Object> args, String key) {
        String value = optText(args, key);
        if (value == null || value.isBlank()) {
            throw failure("invalid_request", "Missing required argument '" + key + "'.");
        }
        return value;
    }

    private static <T> T runWithTimeout(int timeoutMs, String opName,
            java.util.concurrent.Callable<T> work) {
        FutureTask<T> task = new FutureTask<>(work);
        Thread worker = new Thread(task, "protege-mcp-headless-" + opName);
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(Math.max(timeoutMs, 100) + 5_000L, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw failure("timeout", opName + " timed out after " + timeoutMs + " ms.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.cancel(true);
            throw failure("interrupted", opName + " was interrupted.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HeadlessExecutionException typed) {
                throw typed;
            }
            if (cause instanceof TestSuiteAuthoringService.UnresolvedTBoxException unresolved) {
                throw unresolved;
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw failure("execution_failed",
                    opName + " failed: " + (cause == null ? e.getMessage() : cause.getMessage()));
        }
    }

    private static HeadlessExecutionException failure(String code, String message) {
        return new HeadlessExecutionException(code, message, Map.of("effects_prevented", true),
                false, null);
    }
}
