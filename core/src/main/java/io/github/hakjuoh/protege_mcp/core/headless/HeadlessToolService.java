package io.github.hakjuoh.protege_mcp.core.headless;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.core.audit.AuditEvent;
import io.github.hakjuoh.protege_mcp.core.audit.AuditExportService;
import io.github.hakjuoh.protege_mcp.core.audit.AuditFacts;
import io.github.hakjuoh.protege_mcp.core.audit.AuditLog;
import io.github.hakjuoh.protege_mcp.core.audit.AuditSettings;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessProjectQcService;
import io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService;
import io.github.hakjuoh.protege_mcp.core.release.HeadlessReleaseGateService;
import io.github.hakjuoh.protege_mcp.core.release.HeadlessReleaseService;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndex;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndexes;
import io.github.hakjuoh.protege_mcp.sssom.SssomMappingStore;
import io.github.hakjuoh.protege_mcp.sssom.SssomPolicies;
import io.github.hakjuoh.protege_mcp.sssom.SssomStoreException;
import io.github.hakjuoh.protege_mcp.sssom.SssomAlignmentTriageService;
import io.github.hakjuoh.protege_mcp.sssom.SssomToolService;
import io.github.hakjuoh.protege_mcp.sssom.SssomValidationPolicy;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityReport;
import io.github.hakjuoh.protege_mcp.reasoner.RuleValidationService;

/** Serialized application-service adapter behind the project-confined stdio tool subset. */
public final class HeadlessToolService {

    private static final ObjectMapper JSON = ContractJson.mapper();
    private static final Set<String> CONFIRMED_MAPPING_MUTATIONS = Set.of(
            "add_mapping", "update_mapping", "remove_mapping", "update_mapping_set_metadata",
            "extract_mappings_from_ontology", "import_sssom", "export_sssom",
            "stage_mapping_candidates", "commit_mapping_triage");
    private static final Map<String, ToolSchemaValidator.Compiled> INPUT_CONTRACTS =
            HeadlessToolCatalog.definitions().stream().collect(
                    java.util.stream.Collectors.toUnmodifiableMap(
                            HeadlessToolCatalog.Definition::name,
                            definition -> ToolSchemaValidator.compile(
                                    definition.inputSchema())));
    private static final Map<String, ToolSchemaValidator.Compiled> OUTPUT_CONTRACTS =
            HeadlessToolCatalog.definitions().stream().collect(
                    java.util.stream.Collectors.toUnmodifiableMap(
                            HeadlessToolCatalog.Definition::name,
                            definition -> ToolSchemaValidator.compile(
                                    definition.outputSchema())));

    public static final Set<String> DEFAULT_CAPABILITIES = Set.of(
            Capability.ONTOLOGY_READ.value(), Capability.ONTOLOGY_CURATE.value(),
            Capability.ONTOLOGY_ADMIN.value(),
            Capability.ONTOLOGY_RELEASE.value(), Capability.FILESYSTEM_PROJECT_READ.value(),
            // Intentional: stdio's OS child-process boundary is the principal, and the fixed surface
            // has no generic server-admin operation. This scope enables only explicit audit export;
            // network and external-filesystem authority remain absent.
            Capability.FILESYSTEM_PROJECT_WRITE.value(), Capability.SERVER_ADMIN.value());

    private final Path policyPath;
    private final Clock clock;
    private final String workspaceId = "stdio-" + UUID.randomUUID();
    private FilesystemProjectWorkspace projectWorkspace;
    private final HeadlessMaterializationService materializations;
    private final HeadlessSessionWorkspace sessionWorkspace;
    private final io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache sessionQcCache =
            new io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache();
    private Path cachedAuditRoot;
    private AuditSettings cachedAuditSettings;
    private AuditLog cachedAuditLog;

    public HeadlessToolService(Path policyPath, OWLReasonerFactory reasonerFactory, Clock clock) {
        if (policyPath == null || reasonerFactory == null || clock == null) {
            throw new IllegalArgumentException("headless tool service arguments must not be null");
        }
        this.policyPath = policyPath.toAbsolutePath().normalize();
        this.clock = clock.withZone(ZoneOffset.UTC);
        this.sessionWorkspace = new HeadlessSessionWorkspace(
                this.policyPath, this.workspaceId, reasonerFactory, this.clock, this::workspace);
        this.materializations = new HeadlessMaterializationService(
                this.policyPath, this.sessionWorkspace::reasonerFactory, this.clock, this::workspace);
    }

    public Path policyPath() {
        return policyPath;
    }

    /** Serialize workspace reads/writes so one stdio session cannot race its own transactions. */
    public synchronized Map<String, Object> execute(String tool, Map<String, Object> arguments,
            Set<String> effectiveCapabilities, int maxInboundBytes, int maxOutboundBytes)
            throws IOException {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        Set<String> capabilities = effectiveCapabilities == null ? Set.of()
                : Set.copyOf(effectiveCapabilities);
        HeadlessToolCatalog.Definition definition = HeadlessToolCatalog.definition(tool);
        requireMutationConfirmation(tool, args);
        List<String> inputViolations = INPUT_CONTRACTS.get(tool).violations(args);
        if (!inputViolations.isEmpty()) {
            throw new HeadlessExecutionException("invalid_request",
                    "Tool '" + tool + "' arguments violate the advertised input schema.",
                    Map.of("violations", inputViolations, "effects_prevented", true),
                    false, null);
        }
        boolean mutation = mutationExpected(definition.requiredCapabilities());
        final AuditState audit;
        try {
            audit = auditState(false);
        } catch (RuntimeException auditFailure) {
            throw new HeadlessExecutionException("audit_failed_before_execution",
                    "Audit attribution failed before '" + tool
                            + "' started; the tool body was not executed.",
                    Map.of("effects_prevented", true), true, auditFailure);
        }
        AuditEvent.Actor actor = actor(capabilities);
        List<String> confirmations = AuditFacts.confirmationReferences(args);
        try {
            audit.log().append(event(tool, AuditEvent.Outcome.STARTED, actor, audit.ontologyIri(),
                    null, null, Map.of(), confirmations, null));
        } catch (RuntimeException auditFailure) {
            throw new HeadlessExecutionException("audit_failed_before_execution",
                    "Audit attribution failed before '" + tool
                            + "' started; the tool body was not executed.",
                    Map.of("effects_prevented", true), true, auditFailure);
        }
        final Map<String, Object> result;
        try {
            Map<String, Object> rawResult = switch (tool) {
                case HeadlessToolCatalog.SURFACE_TOOL -> surface(capabilities,
                        maxInboundBytes, maxOutboundBytes);
                case "get_project_policy" -> policyResult(loadPolicy());
                case "get_reasoner_capabilities" -> reasonerCapabilities(args);
                case "validate_rules" -> validateRules(args);
                case "materialize_inferences" -> materializations.preview(args);
                case "commit_materialization" -> materializations.commit(args);
                case "list_mappings", "add_mapping", "update_mapping", "remove_mapping",
                        "update_mapping_set_metadata", "extract_mappings_from_ontology",
                        "import_sssom", "export_sssom", "validate_mappings",
                        "stage_mapping_candidates", "preview_mapping_triage",
                        "commit_mapping_triage" -> mapping(tool, args);
                case "export_ontology_template" -> exportTemplate(args, capabilities);
                case "inspect_ontology_template" -> inspectTemplate(args, capabilities);
                case "preview_ontology_template" -> previewTemplate(args, capabilities);
                case "run_project_qc" -> runProjectQc(args);
                case "run_release_gate" -> release(args, true);
                case "prepare_release" -> release(args, bool(args, "dry_run", true));
                case "export_audit_log" -> exportAudit(args);
                case "inspect_crate" -> inspectCrate(args);
                case "manage_crate" -> manageCrate(args);
                case "validate_crate" -> validateCrate(args);
                case "summarize_ontology", "get_ontology_context",
                        "search_entities", "get_entity", "get_entity_context",
                        "get_axioms_for_entity", "sparql_schema", "sparql_validate",
                        "sparql_query", "load_ontology", "list_reasoners", "set_reasoner",
                        "run_reasoner",
                        "get_unsatisfiable_classes", "get_explanations",
                        "validate_ontology", "semantic_diff", "preview_change_set",
                        "commit_change_set", "discard_change_set", "rebase_change_set",
                        "undo_change", "redo_change", "save_ontology",
                        "list_competency_questions", "add_competency_question",
                        "remove_competency_question", "run_competency_questions" -> executeParity(tool, args);
                case "analyze_cq_coverage" -> HeadlessSuiteAuthoringHandler.analyzeCqCoverage(
                        sessionWorkspace, args);
                case "scaffold_abox_fixture" -> HeadlessSuiteAuthoringHandler.scaffoldAboxFixture(
                        sessionWorkspace, sessionWorkspace.reasonerFactory(), args);
                case "add_test_suite" -> HeadlessSuiteAuthoringHandler.addSuite(
                        sessionWorkspace, sessionWorkspace.reasonerFactory(), args, false);
                case "add_conflict_suite" -> HeadlessSuiteAuthoringHandler.addSuite(
                        sessionWorkspace, sessionWorkspace.reasonerFactory(), args, true);
                case "validate_fol_alignment" -> HeadlessReasoningAndBridgeHandler.validateFolAlignment(
                        sessionWorkspace, sessionWorkspace.reasonerFactory(), args);
                case "diagnose_missing_inference" -> HeadlessReasoningAndBridgeHandler.diagnoseMissingInference(
                        sessionWorkspace, sessionWorkspace.reasonerFactory(), args);
                case "simulate_framework_merge" -> HeadlessReasoningAndBridgeHandler.simulateFrameworkMerge(
                        sessionWorkspace, sessionWorkspace.reasonerFactory(), args);
                case "preview_bridge_module" -> HeadlessReasoningAndBridgeHandler.previewBridgeModule(
                        sessionWorkspace, sessionWorkspace.reasonerFactory(), args);
                case "compile_bridge_module" -> HeadlessReasoningAndBridgeHandler.compileBridgeModule(
                        sessionWorkspace, sessionWorkspace.reasonerFactory(), args);
                case "extract_module" -> HeadlessRefactorAndModuleHandler.extractModule(
                        sessionWorkspace, args);
                case "transfer_axioms" -> HeadlessRefactorAndModuleHandler.transferAxioms(
                        sessionWorkspace, args);
                case "rename_entities" -> HeadlessRefactorAndModuleHandler.renameEntities(
                        sessionWorkspace, args);
                default -> throw new IllegalArgumentException("Unknown headless tool: " + tool);
            };
            result = canonicalResult(tool, rawResult, mutation);
        } catch (IOException | RuntimeException failure) {
            try {
                boolean prevented = effectsPrevented(failure);
                boolean outcomeKnown = mutationOutcomeKnown(failure);
                audit.log().append(event(tool, AuditEvent.Outcome.FAILED, actor, audit.ontologyIri(),
                        mutation && prevented ? Boolean.FALSE
                                : mutation && outcomeKnown ? Boolean.TRUE : null, null,
                        Map.of("failure_type", failure.getClass().getSimpleName(),
                                "effects_prevented", prevented,
                                "outcome_unknown", mutation && !prevented && !outcomeKnown),
                        confirmations, null));
            } catch (RuntimeException auditFailure) {
                String originalCode = failure instanceof HeadlessExecutionException typed
                        ? typed.code() : failure.getClass().getSimpleName();
                throw new HeadlessExecutionException(
                        "audit_failed_while_recording_failure",
                        "Audit attribution failed while recording the failure of '" + tool
                                + "'; the tool's own error still stands.",
                        Map.of("tool_error_code", originalCode,
                                "outcome_unknown", mutation,
                                "retry_requires_state_check", mutation),
                        false, auditFailure);
            }
            if (mutation && !effectsPrevented(failure) && !mutationOutcomeKnown(failure)) {
                throw withOutcomeEvidence(tool, failure);
            }
            throw failure;
        }
        try {
            audit.log().append(event(tool, AuditEvent.Outcome.SUCCEEDED, actor, audit.ontologyIri(),
                    AuditFacts.committed(result, mutation), AuditFacts.gate(result),
                    AuditFacts.summary(result), confirmations,
                    AuditFacts.releaseManifest(tool, result)));
        } catch (RuntimeException auditFailure) {
            HeadlessExecutionException attribution = new HeadlessExecutionException(
                    "audit_failed_after_completion",
                    "Audit attribution failed after '" + tool + "' completed; its outcome \u2014 "
                    + "including any committed changes \u2014 still stands and was NOT rolled back. "
                    + "Do not retry before checking the current state. " + rootMessage(auditFailure),
                    Map.of("tool_completed", true, "outcome_unknown", mutation,
                            "retry_requires_state_check", mutation), false, auditFailure);
            throw attribution;
        }
        return result;
    }

    static Map<String, Object> canonicalResult(String tool, Map<String, Object> result,
            boolean mutation) {
        final Map<String, Object> snapshot;
        try {
            Map<String, Object> normalized = JSON.convertValue(
                    result == null ? Map.of() : result,
                    new TypeReference<Map<String, Object>>() { });
            snapshot = ImmutableJson.resultMap(normalized);
        } catch (RuntimeException nonJson) {
            String reason = String.valueOf(nonJson.getMessage());
            if (reason.contains("too large") || reason.contains("too deep")) {
                throw new HeadlessExecutionException("result_too_large",
                        "Tool '" + tool + "' produced a result that is too large to return (" + reason
                                + "). Lower 'limit' or paginate, then retry.",
                        Map.of("outcome_unknown", mutation), false, nonJson);
            }
            throw new HeadlessExecutionException("result_contract_violation",
                    "Tool '" + tool + "' returned a result that is not canonical JSON.",
                    Map.of("outcome_unknown", mutation), false, nonJson);
        }
        ToolSchemaValidator.Compiled outputContract = OUTPUT_CONTRACTS.get(tool);
        List<String> violations = (outputContract != null ? outputContract
                : ToolSchemaValidator.compile(HeadlessToolCatalog.definition(tool).outputSchema()))
                .violations(snapshot);
        if (!violations.isEmpty()) {
            throw new HeadlessExecutionException("result_contract_violation",
                    "Tool '" + tool + "' returned a result that violates its advertised "
                            + "output schema.",
                    Map.of("violations", violations, "outcome_unknown", mutation),
                    false, null);
        }
        return snapshot;
    }

    private static HeadlessExecutionException withOutcomeEvidence(String tool, Exception failure) {
        Map<String, Object> details = new LinkedHashMap<>();
        String code = "mutation_outcome_unknown";
        String message = "Tool '" + tool + "' failed after execution began; its mutation outcome "
                + "is unknown. Check current state before retrying.";
        if (failure instanceof HeadlessExecutionException typed) {
            details.putAll(typed.details());
            code = typed.code();
            message = typed.getMessage();
        }
        details.put("outcome_unknown", true);
        details.put("mutation_outcome_unknown", true);
        details.put("retry_requires_state_check", true);
        details.remove("effects_prevented");
        return new HeadlessExecutionException(code, message, details, false, failure);
    }

    static boolean mutationOutcomeKnown(Exception failure) {
        return failure instanceof HeadlessExecutionException typed
                && Boolean.TRUE.equals(typed.details().get("outcome_known"));
    }

    private static boolean effectsPrevented(Exception failure) {
        return failure instanceof HeadlessExecutionException typed
                && Boolean.TRUE.equals(typed.details().get("effects_prevented"));
    }

    /** Attribute an authorization refusal that never enters {@link #execute}. */
    public synchronized void recordDenied(String tool, Set<String> effectiveCapabilities,
            Set<String> requiredCapabilities) {
        AuditState audit = auditState(false);
        boolean mutation = mutationExpected(requiredCapabilities);
        audit.log().append(event(tool, AuditEvent.Outcome.DENIED,
                actor(effectiveCapabilities == null ? Set.of() : effectiveCapabilities),
                audit.ontologyIri(), mutation ? Boolean.FALSE : null, null,
                Map.of("required_capabilities", requiredCapabilities.stream().sorted().toList()),
                List.of(), null));
    }

    private Map<String, Object> surface(Set<String> effectiveCapabilities,
            int maxInboundBytes, int maxOutboundBytes) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("transport", "stdio");
        result.put("policy_path", policyPath.toString());
        result.put("project_confined", true);
        result.put("network", "deny");
        result.put("external_paths", "deny");
        result.put("gui", false);
        result.put("undo", true);
        result.put("effective_capabilities", effectiveCapabilities.stream().sorted().toList());
        result.put("max_inbound_message_bytes", maxInboundBytes);
        result.put("max_outbound_message_bytes", maxOutboundBytes);
        List<Map<String, Object>> supported = new ArrayList<>();
        for (HeadlessToolCatalog.Definition definition : HeadlessToolCatalog.definitions()) {
            supported.add(Map.of("name", definition.name(), "required_capabilities",
                    definition.requiredCapabilities().stream().sorted().toList()));
        }
        result.put("supported_tools", supported);
        result.put("unavailable_live_tools", HeadlessToolCatalog.unavailableLiveToolNames());
        result.put("unavailable_reason", "These operations require the live Prot\u00e9g\u00e9 adapter or have "
                + "no project-confined headless implementation; use the in-Prot\u00e9g\u00e9 MCP server.");
        return result;
    }

    private Map<String, Object> executeParity(String tool, Map<String, Object> args)
            throws IOException {
        try {
            return switch (tool) {
                case "summarize_ontology" -> sessionWorkspace.summarizeOntology(args);
                case "get_ontology_context" -> sessionWorkspace.getOntologyContext(args);
                case "search_entities" -> sessionWorkspace.searchEntities(args);
                case "get_entity" -> sessionWorkspace.getEntity(args);
                case "get_entity_context" -> sessionWorkspace.getEntityContext(args);
                case "get_axioms_for_entity" -> sessionWorkspace.getAxiomsForEntity(args);
                case "sparql_schema" -> sessionWorkspace.sparqlSchema(args);
                case "sparql_validate" -> sessionWorkspace.sparqlValidate(args);
                case "sparql_query" -> sessionWorkspace.sparqlQuery(args);
                case "load_ontology" -> sessionWorkspace.loadOntology(args);
                case "list_reasoners" -> sessionWorkspace.listReasoners();
                case "set_reasoner" -> sessionWorkspace.setReasoner(args);
                case "run_reasoner" -> sessionWorkspace.runReasoner(args);
                case "get_unsatisfiable_classes" -> sessionWorkspace.getUnsatisfiableClasses(args);
                case "get_explanations" -> sessionWorkspace.getExplanations(args);
                case "validate_ontology" -> sessionWorkspace.validateOntology(args);
                case "semantic_diff" -> sessionWorkspace.semanticDiff(args);
                case "preview_change_set" -> sessionWorkspace.previewChangeSet(args);
                case "commit_change_set" -> sessionWorkspace.commitChangeSet(args);
                case "discard_change_set" -> sessionWorkspace.discardChangeSet(args);
                case "rebase_change_set" -> sessionWorkspace.rebaseChangeSet(args);
                case "undo_change" -> sessionWorkspace.undoChange(args);
                case "redo_change" -> sessionWorkspace.redoChange();
                case "save_ontology" -> sessionWorkspace.saveOntology(args);
                case "list_competency_questions" -> sessionWorkspace.listCompetencyQuestions(args);
                case "add_competency_question" -> sessionWorkspace.addCompetencyQuestion(args);
                case "remove_competency_question" -> sessionWorkspace.removeCompetencyQuestion(args);
                case "run_competency_questions" -> sessionWorkspace.runCompetencyQuestions(args);
                default -> throw new IllegalArgumentException("Unknown parity tool: " + tool);
            };
        } catch (HeadlessEntitySupport.ResolutionException resolution) {
            Map<String, Object> details = new LinkedHashMap<>(resolution.details());
            details.put("effects_prevented", true);
            throw new HeadlessExecutionException(resolution.code(), resolution.getMessage(),
                    details, resolution.retryable(), resolution);
        } catch (RdfQueryService.QueryException queryError) {
            throw new HeadlessExecutionException("sparql_query_failed",
                    message(queryError), Map.of("effects_prevented", true), false, queryError);
        } catch (IllegalArgumentException invalid) {
            throw new HeadlessExecutionException("invalid_request",
                    message(invalid), Map.of("effects_prevented", true), false, invalid);
        }
    }

    private Map<String, Object> runProjectQc(Map<String, Object> args) throws IOException {
        int limit = integer(args, "limit", 25);
        GraphMode graphMode = GraphMode.parse(string(args, "graph_mode"), GraphMode.AUTO);
        boolean obfuscate = bool(args, "obfuscate", false);
        int parallel = integer(args, "parallel", 1, 1, 64);
        Boolean includeQualitySmells = args != null && args.containsKey("include_quality_smells")
                && args.get("include_quality_smells") != null
                ? bool(args, "include_quality_smells", false)
                : null;
        List<String> reportFormats = io.github.hakjuoh.protege_mcp.core.release.ReleaseReports
                .normalizeProjectReportFormats(
                        args != null && args.get("report_formats") != null
                                ? stringList(args.get("report_formats"), "report_formats")
                                : List.of());
        ProjectPolicy policy = loadPolicy();
        boolean unsafePolicySource = HeadlessSessionWorkspace.isUnsafePolicySource(policy);
        if (!unsafePolicySource
                && (!policy.loaded() || !policy.valid() || policy.projectRoot() == null)) {
            throw HeadlessSessionWorkspace.invalidPolicyFailure(policy, policyPath);
        }
        final HeadlessProjectQcService.Result result;
        try {
            result = HeadlessProjectQcService.run(
                    workspace(), sessionWorkspace.reasonerFactory(), limit, LocalDate.now(clock),
                    new HeadlessProjectQcService.Options(graphMode, obfuscate, parallel, includeQualitySmells));
        } catch (IOException captureFailure) {
            if (unsafePolicySource || (captureFailure.getMessage() != null
                    && captureFailure.getMessage().contains("secure path validation"))) {
                throw captureFailure;
            }
            throw HeadlessSessionWorkspace.workspaceCaptureFailure(
                    captureFailure, policy.projectRoot());
        }
        org.semanticweb.owlapi.model.OWLOntology active = sessionWorkspace.activeOntologyOrNull();
        if (policy.loaded() && policy.projectRoot() != null && active != null
                && active.getOntologyID().getOntologyIRI().isPresent()) {
            sessionQcCache.put(policy.projectRoot(),
                    active.getOntologyID().getOntologyIRI().get().toString(),
                    io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache.fromReport(
                            result.report(), clock.instant()));
        }
        Map<String, Object> out = new LinkedHashMap<>(result.output());
        if (!reportFormats.isEmpty()) {
            String sarifSource = obfuscate ? "ontology" : policyRootArtifact(policy);
            out.put("reports", io.github.hakjuoh.protege_mcp.core.release.ReleaseReports
                    .renderProjectReports(result.report(), out, reportFormats, sarifSource,
                            Math.max(limit, 100)));
        }
        return out;
    }

    private static String policyRootArtifact(ProjectPolicy policy) {
        if (policy == null || policy.effective() == null) {
            return "ontology";
        }
        Object interop = policy.effective().get("interoperability");
        if (interop instanceof Map<?, ?> map && map.get("root_artifact") instanceof String path
                && !path.isBlank()) {
            return path;
        }
        Object root = policy.effective().get("root_ontology");
        return root instanceof String s && !s.isBlank() ? s : "ontology";
    }

    private Map<String, Object> reasonerCapabilities(Map<String, Object> args) {
        String requested = string(args, "reasoner");
        OWLReasonerFactory targetFactory;
        if (requested != null && !requested.isBlank()) {
            try {
                targetFactory = sessionWorkspace.reasonerRegistry().resolve(requested).factory();
            } catch (IllegalArgumentException invalid) {
                throw new HeadlessExecutionException("invalid_request", invalid.getMessage(),
                        Map.of("effects_prevented", true), false, invalid);
            }
        } else {
            targetFactory = sessionWorkspace.reasonerFactory();
        }
        return new LinkedHashMap<>(HeadlessReasonerProfiles.report(targetFactory, loadPolicy()).toMap());
    }

    private Map<String, Object> validateRules(Map<String, Object> args) throws IOException {
        boolean includeImports = bool(args, "include_imports", true);
        int offset = integer(args, "offset", 0, 0, RuleValidationService.MAX_UNIQUE_RULES);
        int limit = integer(args, "limit", RuleValidationService.MAX_PAGE,
                1, RuleValidationService.MAX_PAGE);
        String expectedSnapshot = string(args, "snapshot_fingerprint");
        if (offset > 0 && expectedSnapshot == null) {
            throw new HeadlessExecutionException("rule_validation_snapshot_required",
                    "snapshot_fingerprint is required when offset is greater than zero",
                    Map.of("effects_prevented", true), false, null);
        }
        try (WorkspaceSnapshot snapshot = workspace().capture()) {
            var ontologies = includeImports ? snapshot.closure() : Set.of(snapshot.root());
            return RuleValidationService.validate(RuleValidationService.capture(
                            RuleValidationService.snapshot(ontologies, includeImports)),
                    reasonerProfile(snapshot.policy()), offset, limit, expectedSnapshot);
        } catch (RuleValidationService.BudgetExceededException exceeded) {
            throw new HeadlessExecutionException("rule_validation_budget_exceeded",
                    exceeded.getMessage(), Map.of("budget", exceeded.budget(),
                            "maximum", exceeded.maximum(), "observed", exceeded.observed(),
                            "effects_prevented", true), false, exceeded);
        } catch (RuleValidationService.SnapshotMismatchException changed) {
            throw new HeadlessExecutionException("rule_validation_snapshot_changed",
                    changed.getMessage(), Map.of("effects_prevented", true), true, changed);
        } catch (RuleValidationService.SnapshotRequiredException required) {
            throw new HeadlessExecutionException("rule_validation_snapshot_required",
                    required.getMessage(), Map.of("effects_prevented", true), false, required);
        }
    }

    private ReasonerCapabilityReport reasonerProfile(ProjectPolicy policy) {
        return HeadlessReasonerProfiles.report(sessionWorkspace.reasonerFactory(), policy);
    }

    private Map<String, Object> mapping(String tool, Map<String, Object> args) {
        boolean mutation = CONFIRMED_MAPPING_MUTATIONS.contains(tool);
        if (mutation && !Boolean.TRUE.equals(args.get("confirm"))) {
            throw new HeadlessExecutionException("confirmation_required",
                    "Mapping filesystem mutations require confirm=true.",
                    Map.of("effects_prevented", true), false, null);
        }
        FilesystemProjectWorkspace mappingWorkspace = workspace();
        try (WorkspaceSnapshot snapshot = mappingWorkspace.capture()) {
            ProjectPolicy policy = snapshot.policy();
            if (!policy.valid() || policy.projectRoot() == null) {
                throw new HeadlessExecutionException("invalid_project_policy",
                        "A valid project policy is required for headless mapping operations.",
                        Map.of("effects_prevented", true), false, null);
            }
            Path root = policy.projectRoot().toRealPath();
            Path target = mappingStorePath(policy, args, root);
            Path candidateTarget = candidateStorePath(policy, args, root, target);
            SssomMappingStore store = new SssomMappingStore(root, target);
            SssomMappingStore candidateStore = new SssomMappingStore(root, candidateTarget);
            SssomValidationPolicy validation = SssomPolicies.from(policy);
            SssomEntityIndex entities = SssomEntityIndexes.fromOntologies(snapshot.closure());
            SssomMappingStore.MutationGuard guard = mutationGuard(
                    mappingWorkspace, snapshot, policy, target, candidateTarget);
            return switch (tool) {
                case "list_mappings" -> SssomToolService.list(store, validation, entities,
                        mappingLimit(args), string(args, "cursor"));
                case "validate_mappings" -> SssomToolService.validate(store, validation, entities,
                        mappingLimit(args), string(args, "cursor"),
                        io.github.hakjuoh.protege_mcp.sssom.SssomEntityCheckSide.parse(
                                string(args, "entity_check_side")));
                case "add_mapping" -> SssomToolService.add(store,
                        requiredString(args, "expected_mapping_revision"),
                        stringMap(args.get("mapping"), "mapping"), initialMetadata(args),
                        stringMap(args.get("prefix_map"), "prefix_map"), validation, entities, guard);
                case "update_mapping" -> SssomToolService.update(store,
                        requiredString(args, "expected_mapping_revision"),
                        requiredMappingId(args),
                        stringMap(args.get("patch"), "patch"),
                        Set.copyOf(stringList(args.get("clear_columns"), "clear_columns")),
                        validation, entities, guard);
                case "remove_mapping" -> SssomToolService.remove(store,
                        requiredString(args, "expected_mapping_revision"),
                        requiredMappingId(args), validation, entities, guard);
                case "update_mapping_set_metadata" -> SssomToolService.updateMetadata(store,
                        requiredString(args, "expected_mapping_revision"),
                        objectMap(args.get("metadata"), "metadata"),
                        Set.copyOf(stringList(args.get("remove_metadata_keys"), "remove_metadata_keys")),
                        stringMap(args.get("prefix_map"), "prefix_map"),
                        Set.copyOf(stringList(args.get("remove_prefixes"), "remove_prefixes")),
                        validation, entities, guard);
                case "extract_mappings_from_ontology" -> {
                    var extracted = io.github.hakjuoh.protege_mcp.sssom.SssomOntologyExtractor.extract(
                            snapshot.root(), snapshot.closure(),
                            bool(args, "include_imports", false),
                            validation.approvedPrefixes(),
                            string(args, "justification"),
                            intArg(args, "max_mappings",
                                    io.github.hakjuoh.protege_mcp.sssom.SssomOntologyExtractor.DEFAULT_MAX_MAPPINGS),
                            initialMetadata(args),
                            stringMap(args.get("prefix_map"), "prefix_map"));
                    yield SssomAlignmentTriageService.stageExtracted(candidateStore,
                            requiredString(args, "expected_candidate_revision"),
                            extracted, importMode(requiredString(args, "mode")),
                            validation, entities, guard);
                }
                case "import_sssom" -> SssomToolService.importSssom(store,
                        requiredString(args, "expected_mapping_revision"),
                        confinedExistingFile(requiredString(args, "source"), root),
                        importMode(requiredString(args, "mode")), validation, entities, guard);
                case "export_sssom" -> SssomToolService.exportSssom(store,
                        requiredString(args, "expected_mapping_revision"),
                        confinedDestination(requiredString(args, "destination"), root),
                        bool(args, "overwrite", false), string(args, "expected_target_digest"),
                        bool(args, "spreadsheet_safe", false), validation, entities, guard);
                case "stage_mapping_candidates" -> {
                    String rawSource = string(args, "source");
                    Path sourcePath = rawSource == null ? null : confinedExistingFile(rawSource, root);
                    yield SssomAlignmentTriageService.stage(candidateStore,
                            requiredString(args, "expected_candidate_revision"), sourcePath,
                            recordList(args.get("records")),
                            initialMetadata(args),
                            stringMap(args.get("prefix_map"), "prefix_map"),
                            importMode(requiredString(args, "mode")), validation, entities, guard);
                }
                case "preview_mapping_triage" -> {
                    String semanticCheck = string(args, "semantic_check");
                    boolean includeEntityContext = bool(args, "include_entity_context", false);
                    boolean needsOntology = includeEntityContext
                            || !"none".equalsIgnoreCase(semanticCheck);
                    org.semanticweb.owlapi.model.OWLOntology triageOnt = needsOntology
                            ? sessionWorkspace.activeOntology()
                            : sessionWorkspace.activeOntologyOrNull();
                    yield SssomAlignmentTriageService.preview(store,
                            candidateStore, validation, entities,
                            intArg(args, "limit", SssomAlignmentTriageService.DEFAULT_PREVIEW_LIMIT),
                            intArg(args, "max_conflicts", SssomAlignmentTriageService.DEFAULT_MAX_CONFLICTS),
                            new SssomAlignmentTriageService.PreviewOptions(
                                    string(args, "cursor"),
                                    dblArg(args, "min_confidence"),
                                    dblArg(args, "max_confidence"),
                                    string(args, "subject_prefix"),
                                    string(args, "object_prefix"),
                                    string(args, "predicate_id"),
                                    bool(args, "only_conflicts", false),
                                    includeEntityContext,
                                    semanticCheck),
                            triageOnt);
                }
                case "commit_mapping_triage" -> SssomAlignmentTriageService.commit(store,
                        candidateStore, requiredString(args, "expected_mapping_revision"),
                        requiredString(args, "expected_candidate_revision"),
                        stringList(args.get("accept_mapping_ids"), "accept_mapping_ids"),
                        stringList(args.get("reject_mapping_ids"), "reject_mapping_ids"),
                        parseRejectReasons(args.get("reject_reasons")),
                        initialMetadata(args), stringMap(args.get("prefix_map"), "prefix_map"),
                        validation, entities, guard);
                default -> throw new IllegalArgumentException("Unknown mapping tool " + tool);
            };
        } catch (HeadlessExecutionException typed) {
            throw typed;
        } catch (SssomStoreException failure) {
            throw mappingFailure(failure);
        } catch (IOException failure) {
            throw new HeadlessExecutionException("mapping_io_failed",
                    "Mapping operation failed before a successful result was established.",
                    Map.of("effects_prevented", !mutation,
                            "outcome_unknown", mutation,
                            "retry_requires_state_check", mutation), false, failure);
        } catch (IllegalArgumentException failure) {
            throw new HeadlessExecutionException("invalid_request", failure.getMessage(),
                    Map.of("effects_prevented", true), false, failure);
        }
    }

    private static void requireMutationConfirmation(String tool, Map<String, Object> args) {
        boolean requiresConfirm = CONFIRMED_MAPPING_MUTATIONS.contains(tool)
                || "commit_materialization".equals(tool)
                || "compile_bridge_module".equals(tool)
                || (("scaffold_abox_fixture".equals(tool)
                        || "add_test_suite".equals(tool)
                        || "add_conflict_suite".equals(tool))
                        && Boolean.FALSE.equals(args.get("dry_run")));
        if (requiresConfirm && !Boolean.TRUE.equals(args.get("confirm"))) {
            throw new HeadlessExecutionException("confirmation_required",
                    "This filesystem mutation requires confirm=true.",
                    Map.of("effects_prevented", true), false, null);
        }
    }

    private SssomMappingStore.MutationGuard mutationGuard(FilesystemProjectWorkspace workspace,
            WorkspaceSnapshot snapshot, ProjectPolicy captured, Path target, Path candidateTarget) {
        return () -> {
            if (!workspace.isCurrent(snapshot)) {
                throw new IOException("ontology project sources changed during the mapping transaction");
            }
            ProjectPolicy current = loadPolicy();
            boolean changed = !current.valid()
                    || !java.util.Objects.equals(captured.digest(), current.digest())
                    || current.projectRoot() == null
                    || !captured.projectRoot().toRealPath().equals(current.projectRoot().toRealPath());
            if (!changed && current.loaded() && current.valid()) {
                Path nextTarget = mappingStorePath(current, Map.of(), current.projectRoot());
                changed = !target.equals(nextTarget)
                        || !candidateTarget.equals(candidateStorePath(
                                current, Map.of(), current.projectRoot(), nextTarget));
            }
            if (changed) {
                throw new IOException("mapping policy identity changed during the transaction");
            }
        };
    }

    private static Path mappingStorePath(ProjectPolicy policy, Map<String, Object> args, Path root)
            throws IOException {
        String explicit = string(args, "path");
        if (policy.loaded() && policy.valid()) {
            Object mappings = policy.effective().get("mappings");
            if (!(mappings instanceof Map<?, ?> map) || !(map.get("path") instanceof String configured)) {
                throw new IllegalArgumentException("policy mappings.path is unavailable");
            }
            Path governed = confinedDestination(configured, root);
            if (explicit != null && !governed.equals(confinedDestination(explicit, root))) {
                throw new IllegalArgumentException("policy mapping path cannot be overridden");
            }
            return governed;
        }
        if (explicit == null) {
            throw new IllegalArgumentException("mapping operations without a governing project policy require explicit path");
        }
        return confinedDestination(explicit, root);
    }

    private static Path candidateStorePath(ProjectPolicy policy, Map<String, Object> args,
            Path root, Path canonicalTarget) throws IOException {
        String explicit = string(args, "candidates_path");
        String defaultRel = SssomAlignmentTriageService.configuredCandidateRelativePath(
                policy, root.toRealPath().relativize(canonicalTarget));
        Path derived = confinedDestination(defaultRel, root);
        if (policy.loaded() && policy.valid()) {
            if (explicit != null && !derived.equals(confinedDestination(explicit, root))) {
                throw new IllegalArgumentException(
                        "policy candidate mapping path cannot be overridden");
            }
            return derived;
        }
        return explicit != null ? confinedDestination(explicit, root) : derived;
    }

    private static Path confinedExistingFile(String configured, Path root) throws IOException {
        Path raw = Path.of(configured);
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        if (Files.isSymbolicLink(candidate)) throw new IOException("mapping source is a symbolic link");
        Path real = candidate.toRealPath();
        if (!real.startsWith(root.toRealPath()) || !Files.isRegularFile(real)) {
            throw new IOException("mapping source is outside the project or not a regular file");
        }
        return real;
    }

    private static Path confinedDestination(String configured, Path root) throws IOException {
        Path raw = Path.of(configured);
        Path realRoot = root.toRealPath();
        Path candidate = raw.isAbsolute() ? raw.normalize() : realRoot.resolve(raw).normalize();
        Path parent = candidate.getParent();
        if (parent == null) {
            throw new IOException("destination has no safe parent");
        }
        if (Files.isSymbolicLink(candidate)) {
            throw new IOException("destination must not be a symbolic link");
        }
        Path ancestor = parent;
        while (ancestor != null && !Files.exists(ancestor, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(ancestor)) {
                throw new IOException("destination has a symbolic link parent");
            }
            ancestor = ancestor.getParent();
        }
        if (ancestor == null || Files.isSymbolicLink(ancestor)) {
            throw new IOException("destination has no safe parent");
        }
        Path realAncestor = ancestor.toRealPath();
        if (!realAncestor.startsWith(realRoot)) {
            throw new IOException("destination is outside the project");
        }
        Path resolved = realAncestor.resolve(ancestor.relativize(candidate)).normalize();
        if (!resolved.startsWith(realRoot) || resolved.equals(realRoot)) {
            throw new IOException("destination is outside the project");
        }
        return resolved;
    }

    private static SssomMappingStore.ImportMode importMode(String value) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.importMode(value);
    }

    private static int mappingLimit(Map<String, Object> args) {
        return intArg(args, "limit", SssomToolService.DEFAULT_PAGE_SIZE);
    }

    private static int intArg(Map<String, Object> args, String key, int defaultValue) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.intArg(args, key, defaultValue);
    }

    private static Double dblArg(Map<String, Object> args, String key) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.dblArg(args, key);
    }

    private static List<Map<String, String>> recordList(Object raw) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.recordList(raw);
    }

    private static List<String> stringList(Object raw, String field) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.stringList(raw, field);
    }

    private static Map<String, Object> initialMetadata(Map<String, Object> args) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.initialMetadata(args);
    }

    private static Map<String, Object> objectMap(Object raw, String field) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.objectMap(raw, field);
    }

    private static Map<String, String> parseRejectReasons(Object raw) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.parseRejectReasons(raw);
    }

    private static Map<String, String> stringMap(Object raw, String field) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.stringMap(raw, field);
    }

    private static String requiredString(Map<String, Object> args, String key) {
        String value = string(args, key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(key + " is required");
        return value;
    }

    private static String requiredMappingId(Map<String, Object> args) {
        Object value = args.get("mapping_id");
        if (!(value instanceof String text) || text.isBlank() || text.length() > 65_536) {
            throw new IllegalArgumentException(
                    "mapping_id must be a non-blank string of at most 65536 characters");
        }
        return text;
    }

    private static HeadlessExecutionException mappingFailure(SssomStoreException failure) {
        io.github.hakjuoh.protege_mcp.sssom.SssomErrorDetails.Mapped mapped =
                io.github.hakjuoh.protege_mcp.sssom.SssomErrorDetails.from(failure);
        return new HeadlessExecutionException(mapped.code(), mapped.message(),
                mapped.details(), mapped.retryable(), failure);
    }

    private Map<String, Object> release(Map<String, Object> args, boolean dryRun) throws IOException {
        int limit = integer(args, "limit", 50);
        Path output = path(args, "output_dir");
        Path baseline = path(args, "baseline_manifest");
        String createdAt = string(args, "created_at");
        if (dryRun && createdAt == null) createdAt = HeadlessReleaseGateService.PREVIEW;
        HeadlessReleaseService.Result release = HeadlessReleaseService.execute(
                workspace(), sessionWorkspace.reasonerFactory(),
                new HeadlessReleaseService.Request(output, baseline, dryRun, createdAt, limit), clock);
        return HeadlessReleaseResults.project(release);
    }

    private Map<String, Object> exportAudit(Map<String, Object> args) {
        boolean dryRun = bool(args, "dry_run", true);
        String output = string(args, "output");
        AuditState audit = auditState(true);
        String target = AuditExportService.previewOutput(audit.projectRoot(), output);
        if (dryRun) return new LinkedHashMap<>(Map.of(
                "exported", false, "dry_run", true, "path", target));
        AuditExportService.Result exported = AuditExportService.export(
                audit.log().projectAuditDirectory(), audit.projectRoot(), output);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exported", true);
        result.put("dry_run", false);
        result.put("path", exported.path());
        result.put("sha256", exported.sha256());
        result.put("bytes", exported.bytes());
        result.put("event_count", exported.eventCount());
        result.put("source_count", exported.sourceCount());
        return result;
    }

    private Map<String, Object> inspectTemplate(Map<String, Object> args, Set<String> capabilities)
            throws IOException {
        try {
            ProjectPolicy policy = loadPolicy();
            TemplateInputResolution resolved = resolveTemplateInput(args, policy, capabilities, false, false);
            org.semanticweb.owlapi.model.OWLOntology active = sessionWorkspace.activeOntologyOrNull();
            Map<String, String> prefixes = collectTemplatePrefixes(policy, active);
            io.github.hakjuoh.protege_mcp.template.codec.TemplateContext ctx = active != null
                    ? io.github.hakjuoh.protege_mcp.template.codec.TemplateContext.of(prefixes, active)
                    : io.github.hakjuoh.protege_mcp.template.codec.TemplateContext.of(prefixes);
            boolean verify = bool(args, "verify_against_ontology", false);
            return io.github.hakjuoh.protege_mcp.template.TemplateToolService
                    .inspect(resolved.input(), string(args, "format"), ctx, verify)
                    .response();
        } catch (HeadlessExecutionException typed) {
            throw typed;
        } catch (IllegalArgumentException | IOException failure) {
            throw new HeadlessExecutionException(
                    failure instanceof IOException ? "template_io_error" : "invalid_argument",
                    failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage(),
                    Map.of("effects_prevented", true), false, failure);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> exportTemplate(Map<String, Object> args, Set<String> capabilities)
            throws IOException {
        try {
            ProjectPolicy policy = loadPolicy();
            String formatArg = string(args, "format");
            List<?> rawTargets = args.get("targets") instanceof List<?> l ? l : null;
            boolean hasFormat = formatArg != null && !formatArg.isBlank();
            boolean hasTargets = rawTargets != null && !rawTargets.isEmpty();
            if (hasFormat == hasTargets) {
                throw new IllegalArgumentException("Provide either 'format' or non-empty 'targets' (not both).");
            }

            String outputArg = string(args, "output");
            String instancesOutputArg = string(args, "instances_output");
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
            if (writesFile && !capabilities.contains(Capability.FILESYSTEM_PROJECT_WRITE.value())) {
                throw new HeadlessExecutionException("capability_denied",
                        "Writing exported template files requires capability 'filesystem.project.write'.",
                        Map.of("effects_prevented", true), false, null);
            }
            TemplateInputResolution resolved = resolveTemplateInput(args, policy, capabilities, writesFile, true);
            Path root = resolved.projectRoot();

            org.semanticweb.owlapi.model.OWLOntology active = sessionWorkspace.activeOntologyOrNull();
            Map<String, String> prefixes = collectTemplatePrefixes(policy, active);
            io.github.hakjuoh.protege_mcp.template.codec.TemplateContext ctx = active != null
                    ? io.github.hakjuoh.protege_mcp.template.codec.TemplateContext.of(prefixes, active)
                    : io.github.hakjuoh.protege_mcp.template.codec.TemplateContext.of(prefixes);

            boolean extractRequested = args.get("extract_instances_from") instanceof Map<?, ?>;
            List<String> extractEntities = List.of();
            String extractRootClass = null;
            boolean extractIncludeImports = false;
            if (args.get("extract_instances_from") instanceof Map<?, ?> extMap) {
                if (extMap.get("entities") instanceof List<?> list) {
                    List<String> ents = new ArrayList<>();
                    for (Object o : list) if (o instanceof String s && !s.isBlank()) ents.add(s.trim());
                    extractEntities = ents;
                }
                if (extMap.get("root_class") instanceof String s && !s.isBlank()) {
                    extractRootClass = s.trim();
                }
                if (extMap.get("include_imports") instanceof Boolean b) {
                    extractIncludeImports = b;
                }
            }
            Boolean verify = args.get("verify_against_ontology") instanceof Boolean b ? b : null;
            boolean overwrite = bool(args, "overwrite", false);

            try {
                if (hasTargets) {
                    List<io.github.hakjuoh.protege_mcp.template.TemplateToolService.ExportTarget> resolvedTargets =
                            new ArrayList<>();
                    for (Object item : rawTargets) {
                        if (!(item instanceof Map<?, ?> tm)) {
                            throw new IllegalArgumentException("Each target must be an object.");
                        }
                        String tFmt = tm.get("format") instanceof String s && !s.isBlank() ? s.trim() : null;
                        if (tFmt == null) {
                            throw new IllegalArgumentException("Each target requires 'format'.");
                        }
                        String tOut = tm.get("output") instanceof String s && !s.isBlank() ? s.trim() : null;
                        String tInstOut = tm.get("instances_output") instanceof String s && !s.isBlank() ? s.trim() : null;
                        io.github.hakjuoh.protege_mcp.template.codec.EmitOptions tOpts =
                                tm.get("options") instanceof Map<?, ?> optMap
                                        ? io.github.hakjuoh.protege_mcp.template.codec.EmitOptions.fromMap(
                                                (Map<String, Object>) optMap)
                                        : io.github.hakjuoh.protege_mcp.template.codec.EmitOptions.defaults();
                        resolvedTargets.add(new io.github.hakjuoh.protege_mcp.template.TemplateToolService.ExportTarget(
                                tFmt, tOpts, tOut,
                                tOut != null ? confinedDestination(tOut, root) : null,
                                tInstOut,
                                tInstOut != null ? confinedDestination(tInstOut, root) : null));
                    }
                    return io.github.hakjuoh.protege_mcp.template.TemplateToolService.exportBatch(
                            resolved.input(), string(args, "from_format"), resolvedTargets, ctx,
                            extractEntities, extractRootClass, extractIncludeImports, extractRequested,
                            verify, root, overwrite).response();
                }

                Path outputResolved = (outputArg != null && !outputArg.isBlank())
                        ? confinedDestination(outputArg, root) : null;
                Path instancesOutputResolved = (instancesOutputArg != null && !instancesOutputArg.isBlank())
                        ? confinedDestination(instancesOutputArg, root) : null;
                io.github.hakjuoh.protege_mcp.template.codec.EmitOptions emitOptions =
                        args.get("options") instanceof Map<?, ?> optMap
                                ? io.github.hakjuoh.protege_mcp.template.codec.EmitOptions.fromMap(
                                        (Map<String, Object>) optMap)
                                : io.github.hakjuoh.protege_mcp.template.codec.EmitOptions.defaults();
                return io.github.hakjuoh.protege_mcp.template.TemplateToolService.export(
                        resolved.input(),
                        string(args, "from_format"),
                        formatArg,
                        ctx, emitOptions,
                        extractEntities, extractRootClass, extractIncludeImports, extractRequested,
                        verify, root, outputArg, outputResolved, instancesOutputArg, instancesOutputResolved,
                        overwrite)
                        .response();
            } catch (io.github.hakjuoh.protege_mcp.template.TemplateToolService.ArtifactExistsException exists) {
                throw new HeadlessExecutionException("output_exists", exists.getMessage(),
                        exists.details(), false, exists);
            }
        } catch (HeadlessExecutionException typed) {
            throw typed;
        } catch (IllegalArgumentException | IOException failure) {
            throw new HeadlessExecutionException(
                    failure instanceof IOException ? "template_io_error" : "invalid_argument",
                    failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage(),
                    Map.of("effects_prevented", true), false, failure);
        }
    }

    private Map<String, Object> previewTemplate(Map<String, Object> args, Set<String> capabilities)
            throws IOException {
        try {
            ProjectPolicy policy = loadPolicy();
            TemplateInputResolution resolved = resolveTemplateInput(args, policy, capabilities, false, false);
            org.semanticweb.owlapi.model.OWLOntology active = sessionWorkspace.activeOntologyOrNull();
            Map<String, String> prefixes = collectTemplatePrefixes(policy, active);
            io.github.hakjuoh.protege_mcp.template.codec.TemplateContext ctx = active != null
                    ? io.github.hakjuoh.protege_mcp.template.codec.TemplateContext.of(prefixes, active)
                    : io.github.hakjuoh.protege_mcp.template.codec.TemplateContext.of(prefixes);

            io.github.hakjuoh.protege_mcp.template.codec.TemplateFormatCodec codec =
                    io.github.hakjuoh.protege_mcp.template.codec.TemplateFormatRegistry.defaults()
                            .resolve(string(args, "format"), resolved.input());
            io.github.hakjuoh.protege_mcp.template.TemplateCompiler.Result compiled = codec.compile(
                    resolved.input(), ctx, TemplateLimits.MAX_OPERATIONS);
            io.github.hakjuoh.protege_mcp.template.TemplateDiagnostics.Rendered rendered =
                    io.github.hakjuoh.protege_mcp.template.TemplateDiagnostics.renderBounded(compiled.diagnostics());
            if (!compiled.success()) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("source", resolved.input().sourceLabel());
                details.put("format", codec.id());
                details.put("template_digest", compiled.templateDigest());
                details.put("compiled", false);
                details.put("diagnostics", rendered.diagnostics());
                details.put("diagnostics_truncated", rendered.truncated());
                details.put("effects_prevented", true);
                throw new HeadlessExecutionException("template_compilation_failed",
                        "Template compilation failed with diagnostic errors.", details, false, null);
            }
            if (compiled.operations().isEmpty()) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("source", resolved.input().sourceLabel());
                details.put("format", codec.id());
                details.put("template_digest", compiled.templateDigest());
                details.put("compiled", true);
                details.put("diagnostics", rendered.diagnostics());
                details.put("diagnostics_truncated", rendered.truncated());
                details.put("effects_prevented", true);
                throw new HeadlessExecutionException("template_empty_expansion",
                        "Template produced 0 operations (no instances or matching rows). For a definition-only OTTR template, pass 'bindings' or an instances file with 'libraries'.",
                        details, false, null);
            }

            List<Map<String, Object>> libDigests = new ArrayList<>();
            for (var lib : resolved.input().libraries()) {
                libDigests.add(Map.of("name", lib.name(), "digest", lib.digest()));
            }
            HeadlessChangeSetStore.TemplateSourcePin sourcePin = new HeadlessChangeSetStore.TemplateSourcePin(
                    resolved.sourceFile(),
                    resolved.input().sourceLabel(),
                    resolved.sourceFileDigest(),
                    resolved.fileLibraryDigests(),
                    codec.id(),
                    compiled.compilerVersion());

            Map<String, Object> previewArgs = new LinkedHashMap<>(args);
            previewArgs.put("operations", compiled.operations());
            Map<String, Object> previewResult = new LinkedHashMap<>(
                    sessionWorkspace.previewChangeSet(previewArgs, sourcePin, null));
            // Align with live preview_ontology_template contract (strip preview_change_set-only keys).
            previewResult.remove("ttl_seconds");
            previewResult.remove("active_ontology");
            previewResult.remove("impact");

            if (sourcePin.hasPinnedFiles() && resolved.projectRoot() != null) {
                Map<String, Object> drift = sourcePin.verifyUnchanged(resolved.projectRoot());
                if (drift != null) {
                    Object csId = previewResult.get("change_set_id");
                    if (csId instanceof String idStr) {
                        sessionWorkspace.discardChangeSetById(idStr);
                    }
                    throw new HeadlessExecutionException("template_source_conflict",
                            "Template source or library changed while preview preflight was running.",
                            drift, false, null);
                }
            }

            io.github.hakjuoh.protege_mcp.template.codec.EntityReuseAnalyzer.Report reuse =
                    io.github.hakjuoh.protege_mcp.template.codec.EntityReuseAnalyzer.analyze(
                            sessionWorkspace.activeOntologyOrNull(), compiled.operations());

            previewResult.put("source", resolved.input().sourceLabel());
            previewResult.put("format", codec.id());
            previewResult.put("template_digest", compiled.templateDigest());
            previewResult.put("library_digests", libDigests);
            previewResult.put("compiler_version", compiled.compilerVersion());
            previewResult.put("reused_entities", reuse.reusedEntities());
            previewResult.put("minted_entities", reuse.mintedEntities());
            previewResult.put("existing_similar_entities", reuse.existingSimilarEntities());
            previewResult.put("review_required", reuse.reviewRequired());
            previewResult.put("diagnostics", rendered.diagnostics());
            previewResult.put("diagnostics_truncated", rendered.truncated());
            return previewResult;
        } catch (HeadlessExecutionException typed) {
            throw typed;
        } catch (IllegalArgumentException | IOException failure) {
            throw new HeadlessExecutionException(
                    failure instanceof IOException ? "template_io_error" : "invalid_argument",
                    failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage(),
                    Map.of("effects_prevented", true), false, failure);
        }
    }

    private record TemplateInputResolution(
            io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput input,
            Path projectRoot,
            Path sourceFile,
            String sourceFileDigest,
            Map<Path, String> fileLibraryDigests) {
    }

    @SuppressWarnings("unchecked")
    private TemplateInputResolution resolveTemplateInput(
            Map<String, Object> args, ProjectPolicy policy, Set<String> capabilities,
            boolean requireProjectRoot, boolean allowPattern) throws IOException {
        String sourceArg = string(args, "source");
        String contentArg = string(args, "content");
        Object patternObj = allowPattern ? args.get("pattern") : null;
        if (!allowPattern && args.get("pattern") != null) {
            throw new IllegalArgumentException(
                    "'pattern' is only supported by export_ontology_template; provide 'source' or 'content' in stOTTR or ROBOT TSV/CSV format.");
        }
        int provided = (sourceArg != null ? 1 : 0) + (contentArg != null ? 1 : 0) + (patternObj != null ? 1 : 0);
        if (provided != 1) {
            throw new IllegalArgumentException(allowPattern
                    ? "Provide exactly one of 'source', 'content', or 'pattern'."
                    : "Provide exactly one of 'source' or 'content'.");
        }
        boolean needsFileRead = sourceArg != null;
        List<Object> rawLibs = args.get("libraries") instanceof List<?> l ? new ArrayList<>(l) : List.of();
        for (Object libItem : rawLibs) {
            if (libItem instanceof String) {
                needsFileRead = true;
                break;
            }
        }
        Path root = null;
        if (needsFileRead || requireProjectRoot) {
            if (needsFileRead && !capabilities.contains(Capability.FILESYSTEM_PROJECT_READ.value())) {
                throw new HeadlessExecutionException("capability_denied",
                        "Reading template or library files requires capability 'filesystem.project.read'.",
                        Map.of("effects_prevented", true), false, null);
            }
            requireValidTemplatePolicy(policy);
            root = policy.projectRoot() != null ? policy.projectRoot().toRealPath()
                    : policyPath.getParent().toRealPath();
        }

        List<io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource> libs = new ArrayList<>();
        Map<Path, String> fileLibraryDigests = new LinkedHashMap<>();
        for (Object libItem : rawLibs) {
            if (libItem instanceof String libPathStr && !libPathStr.isBlank()) {
                Path libPath = confinedExistingFile(libPathStr, root);
                SecureProjectFileReader.Captured cap = SecureProjectFileReader.capture(
                        root, libPath, TemplateLimits.MAX_SOURCE_BYTES);
                libs.add(io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource
                        .fromBytes(libPathStr, cap.bytes()));
                fileLibraryDigests.put(libPath, cap.sha256());
            } else if (libItem instanceof Map<?, ?> libMap) {
                String libName = libMap.get("name") instanceof String s && !s.isBlank() ? s : "<inline-library>";
                String libContent = libMap.get("content") instanceof String s ? s : "";
                libs.add(io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource
                        .fromInline(libName, libContent));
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
        String targetOntology = string(args, "ontology");

        if (patternObj instanceof Map<?, ?> pMap) {
            io.github.hakjuoh.protege_mcp.template.ir.PatternBundle bundle =
                    io.github.hakjuoh.protege_mcp.template.ir.PatternBundle.fromMap((Map<String, Object>) pMap);
            return new TemplateInputResolution(
                    io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput.fromBundle(
                            "<inline>", bundle, bindings, targetOntology),
                    root, null, null, fileLibraryDigests);
        }
        if (contentArg != null) {
            return new TemplateInputResolution(
                    new io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput(
                            "<inline>", contentArg.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                            null, null, libs, bindings, targetOntology),
                    root, null, null, fileLibraryDigests);
        }
        Path sourcePath = confinedExistingFile(sourceArg, root);
        SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES);
        return new TemplateInputResolution(
                new io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput(
                        sourceArg, captured.bytes(), null, null, libs, bindings, targetOntology),
                root, sourcePath, captured.sha256(), fileLibraryDigests);
    }

    private static Map<String, String> collectTemplatePrefixes(
            ProjectPolicy policy, org.semanticweb.owlapi.model.OWLOntology active) {
        Map<String, String> prefixes = new LinkedHashMap<>();
        if (active != null && active.getOWLOntologyManager() != null) {
            var fmt = active.getOWLOntologyManager().getOntologyFormat(active);
            if (fmt instanceof org.semanticweb.owlapi.formats.PrefixDocumentFormat pf) {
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

    private static void requireValidTemplatePolicy(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            throw new IllegalArgumentException(
                    "a valid project policy with a canonical project root is required for template operations");
        }
    }

    private AuditState auditState(boolean requireValidPolicy) {
        ProjectPolicy policy = loadPolicy();
        if (requireValidPolicy && (!policy.loaded() || !policy.valid() || policy.projectRoot() == null)) {
            throw new IllegalArgumentException(
                    "a valid project policy is required to export the project audit log");
        }
        Path root = policy.projectRoot();
        if (root == null || !Files.exists(root)) root = nearestExisting(policyPath.getParent());
        AuditSettings settings = policy.valid() ? AuditSettings.from(policy) : AuditSettings.defaults();
        root = root.toAbsolutePath().normalize();
        if (cachedAuditLog == null || !root.equals(cachedAuditRoot)
                || !settings.equals(cachedAuditSettings)) {
            cachedAuditLog = AuditLog.create(root, workspaceId, settings);
            cachedAuditRoot = root;
            cachedAuditSettings = settings;
        }
        String ontologyIri = policy.effective().get("root_ontology") instanceof String value
                ? value : null;
        return new AuditState(cachedAuditLog, root, ontologyIri);
    }

    private static Path nearestExisting(Path candidate) {
        Path current = candidate;
        while (current != null && !Files.exists(current)) current = current.getParent();
        if (current != null) return current;
        return Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
    }

    private static AuditEvent event(String operation, AuditEvent.Outcome outcome,
            AuditEvent.Actor actor, String ontologyIri, Boolean committed, String gate,
            Map<String, Object> summary, List<String> confirmations, String releaseManifest) {
        return new AuditEvent(operation, outcome, actor, ontologyIri, null, gate, committed,
                summary, confirmations, releaseManifest);
    }

    private static AuditEvent.Actor actor(Set<String> capabilities) {
        return new AuditEvent.Actor("stdio-local", "Local stdio client", "stdio", capabilities);
    }

    private static boolean mutationExpected(Set<String> required) {
        return required.contains(Capability.ONTOLOGY_CURATE.value())
                || required.contains(Capability.ONTOLOGY_ADMIN.value())
                || required.contains(Capability.FILESYSTEM_PROJECT_WRITE.value());
    }

    private record AuditState(AuditLog log, Path projectRoot, String ontologyIri) {
    }

    private synchronized FilesystemProjectWorkspace workspace() {
        if (projectWorkspace == null) {
            projectWorkspace = new FilesystemProjectWorkspace(policyPath);
        }
        return projectWorkspace;
    }

    private ProjectPolicy loadPolicy() {
        return ProjectPolicyLoader.load(policyPath, null, null, null, true);
    }

    private Path resolveHeadlessCratePath(Map<String, Object> args, Path projectRoot) {
        String raw = string(args, "crate_path");
        if (raw == null || raw.isBlank()) {
            return projectRoot;
        }
        Path p = Path.of(raw);
        Path resolved = p.isAbsolute() ? p.normalize() : projectRoot.resolve(p).normalize();
        if (!resolved.startsWith(projectRoot)) {
            throw new IllegalArgumentException("crate_path escapes project root: " + raw);
        }
        return resolved;
    }

    private ProjectPolicy loadOptionalPolicy() {
        try {
            return ProjectPolicyLoader.loadForCrateBootstrap(policyPath, null, null, null, true);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private Map<String, Object> inspectCrate(Map<String, Object> args) throws IOException {
        ProjectPolicy policy = loadOptionalPolicy();
        Path projectRoot = policy != null && policy.projectRoot() != null
                ? policy.projectRoot().toAbsolutePath().normalize()
                : policyPath.toAbsolutePath().normalize().getParent();
        Path target = resolveHeadlessCratePath(args, projectRoot);
        var opts = io.github.hakjuoh.protege_mcp.core.crate.RoCrateToolArgs.parseInspectOptions(args);
        return io.github.hakjuoh.protege_mcp.core.crate.RoCrateInspector.inspect(
                target, opts, sessionWorkspace.activeOntologyOrNull());
    }

    private Map<String, Object> validateCrate(Map<String, Object> args) throws IOException {
        ProjectPolicy policy = loadOptionalPolicy();
        Path projectRoot = policy != null && policy.projectRoot() != null
                ? policy.projectRoot().toAbsolutePath().normalize()
                : policyPath.toAbsolutePath().normalize().getParent();
        Path target = resolveHeadlessCratePath(args, projectRoot);
        String rawShacl = string(args, "shacl_shapes_path");
        String resolvedShacl = null;
        if (rawShacl != null && !rawShacl.isBlank()) {
            Path sp = Path.of(rawShacl);
            Path resolved = sp.isAbsolute() ? sp.normalize() : projectRoot.resolve(sp).normalize();
            if (!resolved.startsWith(projectRoot)) {
                throw new IllegalArgumentException("shacl_shapes_path escapes project root: " + rawShacl);
            }
            resolvedShacl = resolved.toString();
        }
        var opts = io.github.hakjuoh.protege_mcp.core.crate.RoCrateToolArgs
                .parseValidateOptions(args, resolvedShacl);
        return io.github.hakjuoh.protege_mcp.core.crate.RoCrateInspector.validate(
                target, opts, sessionWorkspace.activeOntologyOrNull(), policy);
    }

    private Map<String, Object> manageCrate(Map<String, Object> args) throws IOException {
        ProjectPolicy policy = loadOptionalPolicy();
        Path projectRoot = policy != null && policy.projectRoot() != null
                ? policy.projectRoot().toAbsolutePath().normalize()
                : policyPath.toAbsolutePath().normalize().getParent();
        Path target = resolveHeadlessCratePath(args, projectRoot);
        Path crateRoot = Files.isRegularFile(target) ? target.getParent() : target;

        org.semanticweb.owlapi.model.OWLOntology active = sessionWorkspace.activeOntologyOrNull();
        var overlay = io.github.hakjuoh.protege_mcp.core.crate.RoCrateToolArgs.parseOverlay(args);

        io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot effectiveSnapshot = null;
        String qcSource = null;
        boolean qcDecisionRequired = false;
        io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache.Lookup cacheLookup = null;

        if (overlay.enabled()) {
            if (active == null) {
                throw new IllegalArgumentException(
                        "manage_crate with ontology_overlay requires an active ontology");
            }
            String qcMode = overlay.qcMode() != null
                    ? overlay.qcMode()
                    : (policy != null && policy.loaded() ? "auto" : "skip");
            io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot baseSnapshot =
                    io.github.hakjuoh.protege_mcp.core.owl.OntologySnapshotFactory.snapshot(active);
            io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot.QcEvidence qcEvidence = null;
            if (policy != null && policy.loaded() && policy.projectRoot() != null) {
                String semFp = io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints
                        .compute(active).semanticFingerprint();
                String cloFp = io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceFingerprints
                        .closure(active.getImportsClosure());
                cacheLookup = sessionQcCache.lookup(policy.projectRoot(), baseSnapshot.ontologyIri(),
                        semFp, cloFp, policy.digest());
            }
            switch (qcMode) {
                case "auto" -> {
                    if (cacheLookup != null && cacheLookup.status()
                            == io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache.Status.FRESH) {
                        qcEvidence = cacheLookup.record().qc();
                        qcSource = "session_cache";
                    } else if (policy != null && policy.loaded()) {
                        qcSource = cacheLookup != null && cacheLookup.status()
                                == io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache.Status.STALE
                                ? "stale_session_cache" : "none";
                        qcDecisionRequired = true;
                    } else {
                        qcSource = "skipped";
                    }
                }
                case "run" -> {
                    if (policy == null || !policy.loaded()) {
                        throw new IllegalArgumentException(
                                "ontology_overlay.qc_mode='run' requires a loaded project policy");
                    }
                    FilesystemProjectWorkspace ws = workspace();
                    HeadlessProjectQcService.Result qcResult;
                    try (WorkspaceSnapshot snap = ws.captureForCrateBootstrap()) {
                        qcResult = HeadlessProjectQcService.runCaptured(
                                ws, snap, sessionWorkspace.reasonerFactory(), 25, LocalDate.now(clock),
                                HeadlessProjectQcService.Options.defaults());
                    }
                    var record = io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache
                            .fromReport(qcResult.report(), clock.instant());
                    if (baseSnapshot.ontologyIri() != null) {
                        sessionQcCache.put(policy.projectRoot(), baseSnapshot.ontologyIri(), record);
                    }
                    qcEvidence = record.qc();
                    qcSource = "executed";
                }
                case "skip" -> qcSource = "skipped";
                default -> throw new IllegalArgumentException("unsupported qc_mode: " + qcMode);
            }
            effectiveSnapshot = qcEvidence != null
                    ? io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache
                            .withQc(baseSnapshot, qcEvidence)
                    : baseSnapshot;
        }

        Path existingMeta = crateRoot.resolve("ro-crate-metadata.json");
        Map<String, String> preserved = Files.isRegularFile(existingMeta)
                ? io.github.hakjuoh.protege_mcp.core.crate.CrateDrift
                        .readStoredDescriptions(existingMeta)
                : Map.of();
        var request = io.github.hakjuoh.protege_mcp.core.crate.RoCrateToolArgs.parseManageRequest(
                crateRoot, args, overlay, List.of(), preserved);
        var outcome = io.github.hakjuoh.protege_mcp.core.crate.RoCrateManager.execute(
                request, active, effectiveSnapshot, policy, qcDecisionRequired);
        Map<String, Object> result = outcome.toMap(crateRoot);
        if (qcSource != null) {
            result.put("qc_source", qcSource);
            result.put("qc_decision_required", qcDecisionRequired);
            if (qcDecisionRequired) {
                result.put("review_required", true);
                if (cacheLookup != null) {
                    result.put("qc_cache_state", cacheLookup.toStateMap());
                }
                result.put("available_qc_modes", List.of("run", "skip"));
            }
        }
        return result;
    }

    private static List<String> parseStringList(Map<String, Object> args, String key) {
        Object raw = args.get(key);
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException(key + " must be an array of path strings");
        }
        List<String> out = new java.util.ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String s) || s.isBlank()) {
                throw new IllegalArgumentException(key + " entries must be non-blank strings");
            }
            out.add(s.trim());
        }
        return List.copyOf(out);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseObjectMap(Map<String, Object> args, String key) {
        Object raw = args.get(key);
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(key + " must be a JSON object");
        }
        return (Map<String, Object>) map;
    }

    private static Map<String, String> parseStringMap(Map<String, Object> args, String key) {
        Object raw = args.get(key);
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(key + " must be an object mapping ontology IRI to string");
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String k) || k.isBlank()
                    || !(entry.getValue() instanceof String v)) {
                throw new IllegalArgumentException(key + " entries must map non-blank strings to strings");
            }
            out.put(k, v);
        }
        return out;
    }

    private static Map<String, Object> policyResult(ProjectPolicy policy) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("policy_loaded", policy.loaded() && policy.digest() != null);
        result.put("valid", policy.valid());
        result.put("policy_path", policy.path() == null ? null : policy.path().toString());
        result.put("project_root", policy.projectRoot() == null ? null : policy.projectRoot().toString());
        result.put("policy_digest", policy.digest());
        result.put("plugin_version", policy.pluginVersion());
        result.put("errors", policy.issues().stream().filter(issue -> "error".equals(issue.severity()))
                .map(issue -> issue.toJson()).toList());
        result.put("warnings", policy.issues().stream().filter(issue -> !"error".equals(issue.severity()))
                .map(issue -> issue.toJson()).toList());
        result.put("network", "deny");
        result.put("external_paths", "deny");
        return result;
    }

    private static int integer(Map<String, Object> args, String key, int fallback) {
        return integer(args, key, fallback, 0, 1000);
    }

    private static int integer(Map<String, Object> args, String key, int fallback,
            int minimum, int maximum) {
        Object value = args.get(key);
        if (value == null) return fallback;
        if (!(value instanceof Number number)) throw new IllegalArgumentException(key + " must be an integer");
        int parsed = number.intValue();
        if (parsed < minimum || parsed > maximum || number.doubleValue() != parsed) {
            throw new IllegalArgumentException(key + " must be an integer between "
                    + minimum + " and " + maximum);
        }
        return parsed;
    }

    private static boolean bool(Map<String, Object> args, String key, boolean fallback) {
        Object value = args.get(key);
        if (value == null) return fallback;
        if (!(value instanceof Boolean flag)) throw new IllegalArgumentException(key + " must be boolean");
        return flag;
    }

    private static String string(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) return null;
        if (!(value instanceof String text) || text.isBlank() || text.length() > 4096) {
            throw new IllegalArgumentException(key + " must be a non-blank bounded string");
        }
        return text;
    }

    private static Path path(Map<String, Object> args, String key) {
        String value = string(args, key);
        return value == null ? null : Path.of(value);
    }

    private static Map<String, Object> object(Object value) {
        return io.github.hakjuoh.protege_mcp.contracts.JsonMaps.asObjectMap(value);
    }

    private static String message(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    /**
     * The deepest causal message: AuditFileMutex labels every wrapped I/O failure as a
     * lock-acquisition problem, but the root cause (e.g. a corrupted stream) is the actionable one.
     */
    private static String rootMessage(Throwable failure) {
        Throwable deepest = failure;
        while (deepest.getCause() != null) deepest = deepest.getCause();
        String message = deepest.getMessage();
        return message == null || message.isBlank() ? message(failure) : message;
    }
}
