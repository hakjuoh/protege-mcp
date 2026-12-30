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
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.api.TestSuiteAuthoringToolApi;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat;
import io.github.hakjuoh.protege_mcp.core.qc.ConflictSuiteService;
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
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Live Protégé adapters for {@code scaffold_abox_fixture}, {@code add_test_suite}, and
 * {@code add_conflict_suite}.
 */
final class TestSuiteAuthoringTools implements TestSuiteAuthoringToolApi {

    private static final ObjectMapper JSON = ContractJson.mapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ToolContext ctx;

    TestSuiteAuthoringTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new TestSuiteAuthoringTools(ctx));
    }

    @Override
    public ScaffoldAboxFixtureOutput scaffoldAboxFixture(ScaffoldAboxFixtureInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        Map<String, Object> args = JSON.convertValue(input, MAP_TYPE);
        return JSON.convertValue(scaffoldFixture(ctx, exchange, args), ScaffoldAboxFixtureOutput.class);
    }

    @Override
    public SuiteRegistrationOutput addTestSuite(AddTestSuiteInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        Map<String, Object> args = JSON.convertValue(input, MAP_TYPE);
        return JSON.convertValue(addSuite(ctx, exchange, args, false), SuiteRegistrationOutput.class);
    }

    @Override
    public SuiteRegistrationOutput addConflictSuite(AddConflictSuiteInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        Map<String, Object> args = JSON.convertValue(input, MAP_TYPE);
        return JSON.convertValue(addSuite(ctx, exchange, args, true), SuiteRegistrationOutput.class);
    }

    private static Map<String, Object> scaffoldFixture(ToolContext ctx, McpSyncServerExchange exchange,
            Map<String, Object> args) {
        boolean dryRun = Tools.optBool(args, "dry_run", true);
        boolean overwrite = Tools.optBool(args, "overwrite", false);
        String outputArg = Tools.optString(args, "output");
        String policyPath = Tools.optString(args, "policy_path");
        int timeoutMs = Tools.optInt(args, "timeout_ms", 30_000);

        DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);
        if (!dryRun) {
            if (!Boolean.TRUE.equals(args.get("confirm"))) {
                throw new ToolArgException("confirmation_required",
                        "scaffold_abox_fixture requires confirm=true when dry_run=false.",
                        Map.of("effects_prevented", true), false);
            }
            if (outputArg == null || outputArg.isBlank()) {
                throw new ToolArgException("invalid_request",
                        "Parameter 'output' is required when dry_run=false.",
                        Map.of("effects_prevented", true), false);
            }
            DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_WRITE);
            if (ctx.controller().isReadOnly()) {
                throw new ToolArgException("read_only", "Server is in read-only mode.",
                        Map.of("effects_prevented", true), false);
            }
        }

        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, exchange, policyPath);
        ProjectPolicy policy = rules.policy();
        List<String> shaclArgs = Tools.stringList(args, "shacl_paths");
        List<Path> shaclPaths = new ArrayList<>();
        if (!shaclArgs.isEmpty()) {
            Path root = requirePolicyRoot(policy, "shacl_paths");
            for (String sp : shaclArgs) {
                shaclPaths.add(resolveExistingConfinedFile(root, sp, "shacl_paths"));
            }
        } else if (policy != null && policy.loaded() && policy.valid()) {
            shaclPaths.addAll(policy.assets().getOrDefault("shacl", List.of()));
        }

        List<IndividualSpec> individuals = parseIndividuals(Tools.objList(args, "individuals"));
        List<ExtraAssertionInput> extras = parseExtraAssertions(Tools.objList(args, "extra_assertions"));
        String fixtureOntIri = Tools.optString(args, "ontology_iri");
        boolean importsActive = Tools.optBool(args, "imports_active", true);
        boolean allDifferent = Tools.optBool(args, "all_different", true);
        boolean allowUndeclared = Tools.optBool(args, "allow_undeclared", false);
        OntologySerializationFormat format = parseFormat(Tools.optString(args, "format"));

        record Captured(OWLOntology activeCopy, Map<String, String> prefixes,
                OWLReasonerFactory reasonerFactory) {
        }

        Captured captured = ctx.access().compute(mm -> {
            OWLReasonerFactory rf = null;
            IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(mm.getOWLReasonerManager());
            if (spec != null) {
                rf = spec.configuredFactory();
            }
            return new Captured(
                    BridgeTools.isolatedCopy(mm.getActiveOntology()),
                    collectPrefixes(mm, policy),
                    rf);
        });

        final ScaffoldResult built;
        try {
            built = runWithTimeout(timeoutMs, "scaffold_abox_fixture", () ->
                    TestSuiteAuthoringService.buildAboxFixture(
                            captured.activeCopy(), fixtureOntIri, importsActive,
                            individuals, allDifferent, extras, allowUndeclared,
                            format, captured.prefixes(), captured.reasonerFactory(),
                            shaclPaths, timeoutMs));
        } catch (TestSuiteAuthoringService.UnresolvedTBoxException e) {
            throw new ToolArgException("unresolved_tbox_references", e.getMessage(),
                    Map.of("unresolved_references", e.unresolvedReferences(),
                            "effects_prevented", true), false);
        }

        if (dryRun) {
            return built.response();
        }

        Path root = requirePolicyRoot(policy, "output");
        ctx.writeLock().lock();
        try {
            if (ctx.controller().isReadOnly()) {
                throw new ToolArgException("read_only", "Server is in read-only mode.",
                        Map.of("effects_prevented", true), false);
            }
            Path destination = resolveDestination(root, outputArg, overwrite);
            if (!WriteAccessPolicy.confirmWrite(ctx, exchange,
                    "write ABox fixture to " + destination)) {
                throw new ToolArgException("write_denied",
                        "User denied writing ABox fixture to " + destination,
                        Map.of("effects_prevented", true), false);
            }
            Path parent = destination.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
                if (!parent.toRealPath().startsWith(root.toRealPath())) {
                    throw new ToolArgException("project_containment_violation",
                            "Output parent escapes project_root.",
                            Map.of("effects_prevented", true), false);
                }
            }
            if (!overwrite) {
                SecureProjectFileWriter.writeNewFile(root, destination, built.serializedBytes());
            } else {
                if (Files.isSymbolicLink(destination)) {
                    throw new ToolArgException("symlink_forbidden",
                            "Refusing to overwrite symbolic link: " + outputArg,
                            Map.of("effects_prevented", true), false);
                }
                AtomicFiles.writeBytes(destination, built.serializedBytes(), ".abox-fixture-");
            }
            Map<String, Object> out = new LinkedHashMap<>(built.response());
            out.put("written", true);
            out.put("output_path", destination.toString());
            return out;
        } catch (IOException e) {
            throw new ToolArgException("io_error",
                    "Failed to write ABox fixture: " + e.getMessage(),
                    Map.of("effects_prevented", true), false);
        } finally {
            ctx.writeLock().unlock();
        }
    }

    private static Map<String, Object> addSuite(ToolContext ctx, McpSyncServerExchange exchange,
            Map<String, Object> args, boolean conflictSuite) {
        String id = Tools.reqString(args, "id");
        boolean dryRun = Tools.optBool(args, "dry_run", true);
        boolean verify = Tools.optBool(args, "verify", true);
        boolean requirePassing = Tools.optBool(args, "require_passing", true);
        boolean overwrite = Tools.optBool(args, "overwrite", false);
        String policyPathArg = Tools.optString(args, "policy_path");
        int timeoutMs = Tools.optInt(args, "timeout_ms", 30_000);

        DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);
        if (!dryRun) {
            if (!Boolean.TRUE.equals(args.get("confirm"))) {
                throw new ToolArgException("confirmation_required",
                        (conflictSuite ? "add_conflict_suite" : "add_test_suite")
                                + " requires confirm=true when dry_run=false.",
                        Map.of("effects_prevented", true), false);
            }
            DirectAccessPolicy.requireCapability(exchange,
                    io.github.hakjuoh.protege_mcp.core.auth.Capability.ONTOLOGY_ADMIN.value());
            DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_WRITE);
            WriteAccessPolicy.requireAllowed(ctx, exchange,
                    "register " + (conflictSuite ? "conflict" : "test") + " suite '" + id + "' in project.yaml");
        }

        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, exchange, policyPathArg);
        ProjectPolicy existingPolicy = rules.policy();
        if (existingPolicy == null || !existingPolicy.loaded() || !existingPolicy.valid()
                || existingPolicy.path() == null || existingPolicy.projectRoot() == null) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("effects_prevented", true);
            if (existingPolicy != null && existingPolicy.loaded()) {
                details.put("issues", existingPolicy.issues().stream()
                        .map(i -> Map.of("severity", i.severity(), "code", i.code(),
                                "path", i.path(), "message", i.message()))
                        .toList());
            }
            throw new ToolArgException("invalid_project_policy",
                    "Suite registration requires a loaded, valid .protege-mcp/project.yaml policy.",
                    details, false);
        }

        Path policyFile = existingPolicy.path();
        Path projectRoot = requirePolicyRoot(existingPolicy, "policy");

        // Validate referenced suite paths stay inside projectRoot before patching
        List<String> shaclPaths = Tools.stringList(args, "shacl_paths");
        for (String sp : shaclPaths) {
            resolveExistingConfinedFile(projectRoot, sp, "shacl_paths");
        }
        final java.util.function.Function<ProjectPolicy, Map<String, Object>> patchBuilder;
        if (conflictSuite) {
            String path = Tools.reqString(args, "path");
            resolveExistingConfinedFile(projectRoot, path, "path");
            String expectedFailure = Tools.reqString(args, "expected_failure");
            String description = Tools.optString(args, "description");
            String tier = Tools.optString(args, "tier");
            boolean privateData = Tools.optBool(args, "private_data", true);
            patchBuilder = policy -> TestSuiteAuthoringService.buildConflictSuitePatch(
                    policy, id, path, expectedFailure, description, shaclPaths, tier,
                    privateData, overwrite);
        } else {
            List<String> dataPaths = Tools.stringList(args, "data_paths");
            for (String dp : dataPaths) {
                resolveExistingConfinedFile(projectRoot, dp, "data_paths");
            }
            String cqConv = Tools.optString(args, "cq_convention");
            String cqPath = Tools.optString(args, "cq_path");
            if (cqPath != null && !cqPath.isBlank()) {
                resolveExistingConfinedPath(projectRoot, cqPath, "cq_path",
                        "robot-sparql-dir".equals(cqConv));
            }
            String domain = Tools.optString(args, "domain");
            String description = Tools.optString(args, "description");
            String tier = Tools.optString(args, "tier");
            String graphMode = Tools.optString(args, "graph_mode");
            boolean privateData = Tools.optBool(args, "private_data", true);
            patchBuilder = policy -> TestSuiteAuthoringService.buildTestSuitePatch(
                    policy, id, dataPaths, domain, description, shaclPaths, cqConv, cqPath, tier,
                    graphMode, privateData, overwrite);
        }
        // Early validation against the policy resolved now (duplicate ids, bad arguments), before the slow
        // snapshot; the patch that is actually written is rebuilt below from the policy bytes captured
        // under the write lock.
        patchBuilder.apply(existingPolicy);

        record LiveSnap(OWLOntology activeCopy, ProjectPolicyTools.PolicyContext policyContext,
                OWLReasonerFactory reasonerFactory) {
        }

        LiveSnap snap = ctx.access().compute(mm -> {
            OWLOntology active = mm.getActiveOntology();
            IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(mm.getOWLReasonerManager());
            return new LiveSnap(
                    BridgeTools.isolatedCopy(active),
                    ProjectPolicyTools.capture(mm),
                    spec == null ? null : spec.configuredFactory());
        });

        synchronized (ProjectPolicyTools.policyWriteLock(policyFile)) {
            final byte[] patchedBytes;
            final ProjectPolicy candidatePolicy;
            try {
                PolicySourcePin pin = ProjectPolicyLoader.pinCanonicalPolicy(
                        policyFile.toAbsolutePath().normalize(), projectRoot);
                CapturedPolicy capturedPolicy = ProjectPolicyLoader.captureStablePolicy(pin);
                String originalYaml = new String(capturedPolicy.bytes(), StandardCharsets.UTF_8);
                // The patch carries the FULL suites list; a list built before a concurrent call wrote its
                // suite would silently drop that suite, so rebuild it from the bytes under the lock.
                ProjectPolicy lockedPolicy = ProjectPolicyTools.validateCandidate(
                        policyFile, capturedPolicy.bytes(), snap.policyContext());
                Map<String, Object> patch = patchBuilder.apply(lockedPolicy);
                String patchedYaml = ProjectPolicyPatcher.apply(originalYaml, patch);
                patchedBytes = patchedYaml.getBytes(StandardCharsets.UTF_8);
                candidatePolicy = ProjectPolicyTools.validateCandidate(
                        policyFile, patchedBytes, snap.policyContext());
            } catch (IOException e) {
                throw new ToolArgException("policy_io_error",
                        "Failed to patch project policy: " + e.getMessage(),
                        Map.of("effects_prevented", true), false);
            }

            if (!candidatePolicy.valid()) {
                throw new ToolArgException("policy_invalid",
                        "Patched project policy failed validation without modifying project.yaml.",
                        Map.of("errors", candidatePolicy.issues().stream()
                                .map(i -> Map.of("code", i.code(), "path", i.path(), "message", i.message()))
                                .toList(),
                                "effects_prevented", true),
                        false);
            }

            boolean verified = false;
            boolean verificationPassed = true;
            String verdict = "skipped";
            Map<String, Object> verificationDetails = Map.of();

            if (verify) {
                QcStageExecution stage = runWithTimeout(timeoutMs,
                        conflictSuite ? "add_conflict_suite" : "add_test_suite",
                        () -> {
                            Set<OWLOntology> closure = snap.activeCopy().getImportsClosure();
                            if (conflictSuite) {
                                return ConflictSuiteService.evaluate(
                                        candidatePolicy, closure, snap.reasonerFactory(),
                                        null, timeoutMs, 100, 1, id.trim());
                            }
                            return TestSuiteService.evaluate(
                                    candidatePolicy, closure, snap.reasonerFactory(),
                                    null, GraphMode.AUTO, timeoutMs, 100, 1, id.trim());
                        });
                verified = true;
                verdict = stage.verdict().legacyVerdict() == null ? "skipped" : stage.verdict().legacyVerdict();
                Map<String, Object> suiteRow = findSuiteResultRow(stage.details(), id.trim());
                if (suiteRow != null) {
                    verificationDetails = compactVerificationDetails(suiteRow);
                    verificationPassed = Boolean.TRUE.equals(suiteRow.get("passed"));
                } else {
                    verificationPassed = stage.verdict() == QcStageVerdict.PASS
                            || stage.verdict() == QcStageVerdict.WARNING;
                }
                if (requirePassing && !verificationPassed) {
                    throw new ToolArgException("suite_verification_failed",
                            "Suite '" + id + "' failed isolated verification (" + verdict
                                    + "); project.yaml was not modified.",
                            Map.of("suite_id", id.trim(),
                                    "verdict", verdict,
                                    "verification_details", verificationDetails,
                                    "effects_prevented", true),
                            false);
                }
            }

            boolean written = false;
            if (!dryRun) {
                try {
                    ProjectPolicyTools.atomicWrite(policyFile, patchedBytes, true);
                    written = true;
                } catch (IOException e) {
                    throw new ToolArgException("policy_io_error",
                            "Failed to write updated project policy: " + e.getMessage(),
                            Map.of("effects_prevented", true), false);
                }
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
            String id = Tools.reqString(m, "id");
            List<String> types = Tools.stringList(m, "types");
            String label = Tools.optString(m, "label");
            List<PropertyValueInput> anns = parsePropValues(Tools.objList(m, "annotations"));
            List<PropertyValueInput> ops = parsePropValues(Tools.objList(m, "object_properties"));
            List<PropertyValueInput> dps = parsePropValues(Tools.objList(m, "data_properties"));
            specs.add(new IndividualSpec(id, types, label, anns, ops, dps));
        }
        return specs;
    }

    private static List<PropertyValueInput> parsePropValues(List<Map<String, Object>> rawList) {
        List<PropertyValueInput> out = new ArrayList<>(rawList.size());
        for (Map<String, Object> m : rawList) {
            out.add(new PropertyValueInput(
                    Tools.reqString(m, "property"),
                    Tools.reqString(m, "value"),
                    Tools.optString(m, "datatype"),
                    Tools.optString(m, "lang")));
        }
        return out;
    }

    private static List<ExtraAssertionInput> parseExtraAssertions(List<Map<String, Object>> rawList) {
        List<ExtraAssertionInput> out = new ArrayList<>(rawList.size());
        for (Map<String, Object> m : rawList) {
            out.add(new ExtraAssertionInput(
                    Tools.reqString(m, "kind"),
                    Tools.optString(m, "property"),
                    Tools.optString(m, "subject"),
                    Tools.optString(m, "object"),
                    Tools.optString(m, "value"),
                    Tools.optString(m, "datatype"),
                    Tools.optString(m, "lang"),
                    Tools.stringList(m, "individuals")));
        }
        return out;
    }

    private static OntologySerializationFormat parseFormat(String raw) {
        if (raw == null || raw.isBlank()) {
            return OntologySerializationFormat.TURTLE;
        }
        try {
            return OntologySerializationFormat.parse(raw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static Map<String, String> collectPrefixes(OWLModelManager mm, ProjectPolicy policy) {
        Map<String, String> prefixMap = new LinkedHashMap<>();
        OWLOntology ont = mm.getActiveOntology();
        if (ont != null) {
            OWLDocumentFormat format = mm.getOWLOntologyManager().getOntologyFormat(ont);
            if (format instanceof PrefixDocumentFormat pFormat) {
                for (Map.Entry<String, String> e : pFormat.getPrefixName2PrefixMap().entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        prefixMap.put(e.getKey(), e.getValue());
                    }
                }
            }
        }
        if (policy != null && policy.effective() != null
                && policy.effective().get("prefixes") instanceof Map<?, ?> pMap) {
            for (Map.Entry<?, ?> e : pMap.entrySet()) {
                if (e.getKey() instanceof String k && e.getValue() instanceof String v) {
                    prefixMap.put(k, v);
                }
            }
        }
        return Collections.unmodifiableMap(prefixMap);
    }

    private static Path requirePolicyRoot(ProjectPolicy policy, String fieldName) {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            throw new ToolArgException("invalid_project_policy",
                    "Parameter '" + fieldName + "' requires a loaded, valid project policy.",
                    Map.of("effects_prevented", true), false);
        }
        try {
            return policy.projectRoot().toRealPath();
        } catch (IOException e) {
            throw new ToolArgException("invalid_project_policy",
                    "Could not resolve project root: " + e.getMessage(),
                    Map.of("effects_prevented", true), false);
        }
    }

    private static Path resolveExistingConfinedFile(Path root, String configured, String fieldName) {
        return resolveExistingConfinedPath(root, configured, fieldName, false);
    }

    private static Path resolveExistingConfinedPath(Path root, String configured, String fieldName,
            boolean expectDirectory) {
        Path raw = Path.of(configured);
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        if (Files.isSymbolicLink(candidate)) {
            throw new ToolArgException("symlink_forbidden",
                    fieldName + " cannot be a symbolic link: " + configured,
                    Map.of("effects_prevented", true), false);
        }
        try {
            if (!Files.exists(candidate)) {
                throw new ToolArgException("file_not_found",
                        fieldName + " target does not exist: " + configured,
                        Map.of("effects_prevented", true), false);
            }
            Path real = candidate.toRealPath();
            boolean validKind = expectDirectory ? Files.isDirectory(real) : Files.isRegularFile(real);
            if (!real.startsWith(root) || !validKind) {
                throw new ToolArgException("project_containment_violation",
                        fieldName + " path is outside project_root or wrong file type: " + configured,
                        Map.of("effects_prevented", true), false);
            }
            return real;
        } catch (IOException e) {
            throw new ToolArgException("io_error",
                    "Failed to resolve " + fieldName + " path: " + e.getMessage(),
                    Map.of("effects_prevented", true), false);
        }
    }

    private static Path resolveDestination(Path root, String outputArg, boolean overwrite) {
        Path raw = Path.of(outputArg);
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        if (Files.isSymbolicLink(candidate)) {
            throw new ToolArgException("symlink_forbidden",
                    "Output path cannot be a symbolic link.",
                    Map.of("effects_prevented", true), false);
        }
        if (!candidate.startsWith(root)) {
            throw new ToolArgException("project_containment_violation",
                    "Output path must stay inside project_root.",
                    Map.of("effects_prevented", true), false);
        }
        if (!overwrite && Files.exists(candidate)) {
            throw new ToolArgException("output_exists",
                    "Output file already exists and overwrite=false: " + outputArg,
                    Map.of("effects_prevented", true), false);
        }
        return candidate;
    }

    private static <T> T runWithTimeout(int timeoutMs, String opName, java.util.concurrent.Callable<T> callable) {
        FutureTask<T> task = new FutureTask<>(callable);
        Thread t = new Thread(task, "protege-mcp-" + opName);
        t.setDaemon(true);
        t.start();
        try {
            return task.get(Math.max(100, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw new ToolArgException("timeout",
                    opName + " timed out after " + timeoutMs + " ms.",
                    Map.of("effects_prevented", true), true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.cancel(true);
            throw new ToolArgException("interrupted", opName + " was interrupted.",
                    Map.of("effects_prevented", true), true);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new ToolArgException(opName + " failed: "
                    + (cause == null ? e.getMessage() : cause.getMessage()));
        }
    }
}
