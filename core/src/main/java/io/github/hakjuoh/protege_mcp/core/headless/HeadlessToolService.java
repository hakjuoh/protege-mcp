package io.github.hakjuoh.protege_mcp.core.headless;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.audit.AuditEvent;
import io.github.hakjuoh.protege_mcp.core.audit.AuditExportService;
import io.github.hakjuoh.protege_mcp.core.audit.AuditFacts;
import io.github.hakjuoh.protege_mcp.core.audit.AuditLog;
import io.github.hakjuoh.protege_mcp.core.audit.AuditSettings;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.qc.EntailmentCacheKeyProvider;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessProjectQcService;
import io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService;
import io.github.hakjuoh.protege_mcp.core.release.HeadlessReleaseGateService;
import io.github.hakjuoh.protege_mcp.core.release.HeadlessReleaseService;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.ImportLockService;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.external.ExternalReuseLedger;
import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore;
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

    public static final Set<String> DEFAULT_CAPABILITIES = Set.of(
            Capability.ONTOLOGY_READ.value(), Capability.ONTOLOGY_CURATE.value(),
            Capability.ONTOLOGY_ADMIN.value(),
            Capability.ONTOLOGY_RELEASE.value(), Capability.FILESYSTEM_PROJECT_READ.value(),
            // Intentional: stdio's OS child-process boundary is the principal, and the fixed surface
            // has no generic server-admin operation. This scope enables only explicit audit export;
            // network and external-filesystem authority remain absent.
            Capability.FILESYSTEM_PROJECT_WRITE.value(), Capability.SERVER_ADMIN.value());

    private final Path policyPath;
    private final OWLReasonerFactory reasonerFactory;
    private final Clock clock;
    private final String workspaceId = "stdio-" + UUID.randomUUID();
    private FilesystemProjectWorkspace projectWorkspace;
    private final HeadlessMaterializationService materializations;
    private final HeadlessSessionWorkspace sessionWorkspace;
    private Path cachedAuditRoot;
    private AuditSettings cachedAuditSettings;
    private AuditLog cachedAuditLog;

    public HeadlessToolService(Path policyPath, OWLReasonerFactory reasonerFactory, Clock clock) {
        if (policyPath == null || reasonerFactory == null || clock == null) {
            throw new IllegalArgumentException("headless tool service arguments must not be null");
        }
        this.policyPath = policyPath.toAbsolutePath().normalize();
        this.reasonerFactory = reasonerFactory;
        this.clock = clock.withZone(ZoneOffset.UTC);
        this.materializations = new HeadlessMaterializationService(
                this.policyPath, reasonerFactory, this.clock, this::workspace);
        this.sessionWorkspace = new HeadlessSessionWorkspace(
                this.policyPath, this.workspaceId, reasonerFactory, this.clock, this::workspace);
    }

    public Path policyPath() {
        return policyPath;
    }

    /** Serialize workspace reads/writes so one stdio session cannot race its own transactions. */
    public synchronized Map<String, Object> execute(String tool, Map<String, Object> arguments,
            Set<String> effectiveCapabilities, int maxInboundBytes, int maxOutboundBytes)
            throws IOException {
        return execute(tool, arguments, effectiveCapabilities, ToolProfile.FULL, maxInboundBytes,
                maxOutboundBytes);
    }

    /** Execute one headless tool under an explicit {@link ToolProfile} and capability grant set. */
    public synchronized Map<String, Object> execute(String tool, Map<String, Object> arguments,
            Set<String> effectiveCapabilities, ToolProfile toolProfile,
            int maxInboundBytes, int maxOutboundBytes) throws IOException {
        ToolProfile activeProfile = toolProfile == null ? ToolProfile.FULL : toolProfile;
        if (!activeProfile.allows(tool)) {
            throw new HeadlessExecutionException("unknown_tool",
                    "Tool '" + tool + "' is not exposed under tool profile '"
                            + activeProfile.id() + "'.",
                    Map.of("tool", tool, "tool_profile", activeProfile.id(),
                            "effects_prevented", true),
                    false, null);
        }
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
                case HeadlessToolCatalog.SURFACE_TOOL -> surface(capabilities, activeProfile,
                        maxInboundBytes, maxOutboundBytes);
                case "validate_project_policy" -> policyResult(loadPolicy());
                case "get_reasoner_capabilities" -> reasonerCapabilities();
                case "validate_rules" -> validateRules(args);
                case "materialize_inferences" -> materializations.preview(args);
                case "commit_materialization" -> materializations.commit(args);
                case "list_mappings", "add_mapping", "update_mapping", "remove_mapping",
                        "update_mapping_set_metadata", "extract_mappings_from_ontology",
                        "import_sssom", "export_sssom", "validate_mappings",
                        "stage_mapping_candidates", "preview_mapping_triage",
                        "commit_mapping_triage" -> mapping(tool, args);
                case "inspect_ontology_template" -> inspectTemplate(args);
                case "compile_ontology_template" -> compileTemplate(args);
                case "run_project_qc" -> runProjectQc(args);
                case "verify_import_lock" -> verifyImportLock();
                case "write_import_lock" -> writeImportLock(args);
                case "run_release_gate" -> release(args, true);
                case "prepare_release" -> release(args, bool(args, "dry_run", true));
                case "export_audit_log" -> exportAudit(args);
                case "export_grounding_signals" -> exportGroundingSignals(args);
                case "get_active_ontology", "summarize_ontology", "get_ontology_context",
                        "search_entities", "get_entity", "get_entity_context",
                        "get_axioms_for_entity", "sparql_schema", "sparql_validate",
                        "sparql_query", "load_ontology", "run_reasoner",
                        "get_unsatisfiable_classes", "get_explanations",
                        "validate_ontology", "semantic_diff", "preview_change_set",
                        "list_competency_questions", "add_competency_question",
                        "remove_competency_question", "run_competency_questions" -> executeParity(tool, args);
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
            throw new HeadlessExecutionException("result_contract_violation",
                    "Tool '" + tool + "' returned a result that is not canonical JSON.",
                    Map.of("outcome_unknown", mutation), false, nonJson);
        }
        List<String> violations = ToolSchemaValidator
                .compile(HeadlessToolCatalog.definition(tool).outputSchema())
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
            ToolProfile toolProfile, int maxInboundBytes, int maxOutboundBytes) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("transport", "stdio");
        result.put("policy_path", policyPath.toString());
        result.put("project_confined", true);
        result.put("network", "deny");
        result.put("external_paths", "deny");
        result.put("gui", false);
        result.put("undo", false);
        result.put("tool_profile", toolProfile.id());
        result.put("effective_capabilities", effectiveCapabilities.stream().sorted().toList());
        result.put("max_inbound_message_bytes", maxInboundBytes);
        result.put("max_outbound_message_bytes", maxOutboundBytes);
        List<Map<String, Object>> supported = new ArrayList<>();
        for (HeadlessToolCatalog.Definition definition : HeadlessToolCatalog.definitions()) {
            if (!toolProfile.allows(definition.name())) {
                continue;
            }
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
                case "get_active_ontology" -> sessionWorkspace.getActiveOntology();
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
                case "run_reasoner" -> sessionWorkspace.runReasoner(args);
                case "get_unsatisfiable_classes" -> sessionWorkspace.getUnsatisfiableClasses(args);
                case "get_explanations" -> sessionWorkspace.getExplanations(args);
                case "validate_ontology" -> sessionWorkspace.validateOntology(args);
                case "semantic_diff" -> sessionWorkspace.semanticDiff(args);
                case "preview_change_set" -> sessionWorkspace.previewChangeSet(args);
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
        HeadlessProjectQcService.Result result = HeadlessProjectQcService.run(
                workspace(), reasonerFactory, limit, LocalDate.now(clock),
                new HeadlessProjectQcService.Options(
                        graphMode, obfuscate, EntailmentCacheKeyProvider.fromEnvironment()));
        return new LinkedHashMap<>(result.output());
    }

    private Map<String, Object> reasonerCapabilities() {
        return new LinkedHashMap<>(reasonerProfile(loadPolicy()).toMap());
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
        return HeadlessReasonerProfiles.report(reasonerFactory, policy);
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
                        mappingLimit(args), string(args, "cursor"));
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
                            io.github.hakjuoh.protege_mcp.sssom.MintCandidateRecord.fromRawList(
                                    args.get("mint_candidates")),
                            initialMetadata(args),
                            stringMap(args.get("prefix_map"), "prefix_map"),
                            importMode(requiredString(args, "mode")), validation, entities, guard);
                }
                case "preview_mapping_triage" -> SssomAlignmentTriageService.preview(store,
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
                                bool(args, "include_entity_context", false),
                                string(args, "semantic_check")),
                        sessionWorkspace.activeOntologyOrNull());
                case "commit_mapping_triage" -> {
                    List<String> acceptMints = stringList(args.get("accept_mint_ids"), "accept_mint_ids");
                    if (acceptMints != null && !acceptMints.isEmpty()) {
                        throw new HeadlessExecutionException("mint_and_map_requires_live_editor",
                                "accept_mint_ids requires a live writable Protégé ontology editor; "
                                        + "use preview_change_set or live commit_mapping_triage.",
                                Map.of("effects_prevented", true), false, null);
                    }
                    yield SssomAlignmentTriageService.commit(store,
                            candidateStore, requiredString(args, "expected_mapping_revision"),
                            requiredString(args, "expected_candidate_revision"),
                            stringList(args.get("accept_mapping_ids"), "accept_mapping_ids"),
                            stringList(args.get("reject_mapping_ids"), "reject_mapping_ids"),
                            parseRejectReasons(args.get("reject_reasons")),
                            List.of(),
                            stringList(args.get("reject_mint_ids"), "reject_mint_ids"),
                            initialMetadata(args), stringMap(args.get("prefix_map"), "prefix_map"),
                            validation, entities, guard);
                }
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
        if ((CONFIRMED_MAPPING_MUTATIONS.contains(tool)
                || "commit_materialization".equals(tool))
                && !Boolean.TRUE.equals(args.get("confirm"))) {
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
            if (!changed && current.version() >= 2) {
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
        if (policy.version() >= 2) {
            Object mappings = policy.effective().get("mappings");
            if (!(mappings instanceof Map<?, ?> map) || !(map.get("path") instanceof String configured)) {
                throw new IllegalArgumentException("policy v2 mappings.path is unavailable");
            }
            Path governed = confinedDestination(configured, root);
            if (explicit != null && !governed.equals(confinedDestination(explicit, root))) {
                throw new IllegalArgumentException("policy v2 mapping path cannot be overridden");
            }
            return governed;
        }
        if (explicit == null) {
            throw new IllegalArgumentException("policy v1 mapping operations require explicit path");
        }
        return confinedDestination(explicit, root);
    }

    private static Path candidateStorePath(ProjectPolicy policy, Map<String, Object> args,
            Path root, Path canonicalTarget) throws IOException {
        String explicit = string(args, "candidates_path");
        String defaultRel = SssomAlignmentTriageService.configuredCandidateRelativePath(
                policy, root.toRealPath().relativize(canonicalTarget));
        Path derived = confinedDestination(defaultRel, root);
        if (policy.version() >= 2) {
            if (explicit != null && !derived.equals(confinedDestination(explicit, root))) {
                throw new IllegalArgumentException(
                        "policy v2 candidate mapping path cannot be overridden");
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
        Path candidate = raw.isAbsolute() ? raw.normalize() : root.resolve(raw).normalize();
        Path parent = candidate.getParent();
        if (parent == null || Files.isSymbolicLink(parent) || Files.isSymbolicLink(candidate)) {
            throw new IOException("mapping destination has no safe parent");
        }
        Path realParent = parent.toRealPath();
        if (!realParent.startsWith(root.toRealPath())) {
            throw new IOException("mapping destination is outside the project");
        }
        return realParent.resolve(candidate.getFileName());
    }

    private static SssomMappingStore.ImportMode importMode(String value) {
        return switch (value) {
            case "replace" -> SssomMappingStore.ImportMode.REPLACE;
            case "merge" -> SssomMappingStore.ImportMode.MERGE;
            default -> throw new IllegalArgumentException("mode must be replace or merge");
        };
    }

    private static int mappingLimit(Map<String, Object> args) {
        return intArg(args, "limit", SssomToolService.DEFAULT_PAGE_SIZE);
    }

    private static int intArg(Map<String, Object> args, String key, int defaultValue) {
        Object value = args.get(key);
        if (value == null) return defaultValue;
        if (!(value instanceof Number number) || number.doubleValue() != number.intValue()) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        return number.intValue();
    }

    private static Double dblArg(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) return null;
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException(key + " must be a number");
        }
        return number.doubleValue();
    }

    private static List<Map<String, String>> recordList(Object raw) {
        if (raw == null) return null;
        if (!(raw instanceof List<?> items) || items.isEmpty() || items.size() > 5_000) {
            throw new IllegalArgumentException("records must be a non-empty array of at most 5000 rows");
        }
        List<Map<String, String>> result = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            result.add(stringMap(items.get(i), "records[" + i + "]"));
        }
        return result;
    }

    private static List<String> stringList(Object raw, String field) {
        if (raw == null) return List.of();
        if (!(raw instanceof List<?> items) || items.size() > 5_000) {
            throw new IllegalArgumentException(field + " must be an array of at most 5000 strings");
        }
        List<String> result = new ArrayList<>(items.size());
        for (Object item : items) {
            if (!(item instanceof String text) || text.isBlank() || text.length() > 65_536) {
                throw new IllegalArgumentException(field + " entries must be bounded non-blank strings");
            }
            result.add(text);
        }
        return result;
    }

    private static Map<String, Object> initialMetadata(Map<String, Object> args) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        String set = string(args, "mapping_set_id");
        String license = string(args, "license");
        if (set != null) metadata.put("mapping_set_id", set);
        if (license != null) metadata.put("license", license);
        return metadata;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> objectMap(Object raw, String field) {
        if (raw == null) return Map.of();
        if (!(raw instanceof Map<?, ?> map) || map.size() > 128) {
            throw new IllegalArgumentException(field + " must be an object with at most 128 entries");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String name) || name.isBlank()) {
                throw new IllegalArgumentException(field + " requires non-blank string keys");
            }
            result.put(name, value);
        });
        return result;
    }

    private static Map<String, String> parseRejectReasons(Object raw) {
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map) || map.size() > 5_000) {
            throw new IllegalArgumentException("reject_reasons must be an object with at most 5000 entries");
        }
        Map<String, String> result = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String id) || id.isBlank()) {
                throw new IllegalArgumentException("reject_reasons keys must be non-blank mapping_ids");
            }
            if (value instanceof String s) {
                result.put(id.trim(), s.trim());
            } else if (value instanceof Map<?, ?> obj) {
                Object codeObj = obj.get("code");
                if (!(codeObj instanceof String code) || code.isBlank()) {
                    throw new IllegalArgumentException("reject_reasons['" + id + "'].code must be a non-blank string");
                }
                Object noteObj = obj.get("note");
                String combined = (noteObj instanceof String note && !note.isBlank())
                        ? code.trim() + ": " + note.trim()
                        : code.trim();
                result.put(id.trim(), combined);
            } else {
                throw new IllegalArgumentException("reject_reasons['" + id + "'] must be a code string or {code, note}");
            }
        });
        return result;
    }

    private static Map<String, String> stringMap(Object raw, String field) {
        if (raw == null) return Map.of();
        if (!(raw instanceof Map<?, ?> map) || map.size() > 128) {
            throw new IllegalArgumentException(field + " must be an object with at most 128 entries");
        }
        Map<String, String> result = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String name) || name.isBlank()
                    || !(value instanceof String text) || text.length() > 65_536) {
                throw new IllegalArgumentException(field + " requires bounded string keys and values");
            }
            result.put(name, text);
        });
        return result;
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
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("effects_prevented", failure.effectsPrevented());
        details.put("outcome_unknown", failure.outcomeUnknown());
        if (failure.outcomeUnknown()) details.put("retry_requires_state_check", true);
        if (!failure.findings().isEmpty()) {
            details.put("findings", failure.findings().stream().limit(25)
                    .map(finding -> finding.toJson()).toList());
            details.put("findings_truncated", failure.findings().size() > 25);
        }
        boolean retryable = Set.of("mapping_revision_conflict", "candidate_revision_conflict",
                "project_lock_unavailable", "cursor_revision_conflict").contains(failure.code());
        return new HeadlessExecutionException(failure.code(), failure.getMessage(),
                details, retryable, failure);
    }

    private Map<String, Object> verifyImportLock() {
        Map<String, Object> result = new LinkedHashMap<>();
        ProjectPolicy policy = loadPolicy();
        result.put("policy_loaded", policy.loaded());
        result.put("policy_valid", policy.valid());
        if (!policy.valid()) {
            result.put("valid", false);
            result.put("verified", false);
            result.put("errors", policyResult(policy).get("errors"));
            return result;
        }
        Map<String, Object> imports = object(policy.effective().get("imports"));
        if (!"locked".equals(imports.get("mode"))) {
            result.put("valid", true);
            result.put("verified", false);
            result.put("reason", "imports.mode is not locked");
            return result;
        }
        try (WorkspaceSnapshot snapshot = workspace().capture()) {
            result.put("valid", true);
            result.put("verified", true);
            result.put("import_lock_digest", snapshot.importLockDigest());
            result.put("closure_fingerprint", snapshot.closureFingerprint());
            result.put("semantic_fingerprint", snapshot.fingerprint().semanticFingerprint());
        } catch (IOException | RuntimeException invalid) {
            result.put("valid", false);
            result.put("verified", true);
            result.put("error", message(invalid));
        }
        return result;
    }

    private Map<String, Object> writeImportLock(Map<String, Object> args) throws IOException {
        ProjectPolicy policy = loadPolicy();
        if (!FilesystemProjectWorkspace.isImportLockBootstrapEligible(policy)) {
            throw new IllegalArgumentException("project policy is invalid for import-lock generation");
        }
        Path output = path(args, "output");
        boolean dryRun = bool(args, "dry_run", true);
        ImportLockService.Result generated = ImportLockService.generate(workspace(), output, dryRun);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("written", generated.written());
        result.put("dry_run", generated.dryRun());
        result.put("path", generated.path());
        result.put("sha256", generated.sha256());
        result.put("entry_count", generated.entryCount());
        result.put("bytes", generated.bytes());
        result.put("backup_path", generated.backupPath());
        result.put("candidate", ContractJson.mapper().readValue(generated.content(),
                new TypeReference<LinkedHashMap<String, Object>>() { }));
        result.put("network", "deny");
        return result;
    }

    private Map<String, Object> release(Map<String, Object> args, boolean dryRun) throws IOException {
        int limit = integer(args, "limit", 50);
        Path output = path(args, "output_dir");
        Path baseline = path(args, "baseline_manifest");
        String createdAt = string(args, "created_at");
        if (dryRun && createdAt == null) createdAt = HeadlessReleaseGateService.PREVIEW;
        HeadlessReleaseService.Result release = HeadlessReleaseService.execute(
                workspace(), reasonerFactory,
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

    private Map<String, Object> exportGroundingSignals(Map<String, Object> args) throws IOException {
        boolean dryRun = bool(args, "dry_run", true);
        boolean overwrite = bool(args, "overwrite", false);
        boolean confirm = bool(args, "confirm", false);
        if (!dryRun && !confirm) {
            throw new HeadlessExecutionException("confirmation_required",
                    "export_grounding_signals with dry_run=false requires confirm=true.",
                    Map.of("effects_prevented", true), false, null);
        }
        ProjectPolicy policy = loadPolicy();
        if (!policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            throw new HeadlessExecutionException("policy_invalid",
                    "export_grounding_signals requires a valid project policy.",
                    Map.of("effects_prevented", true), false, null);
        }
        Path root = policy.projectRoot().toRealPath();
        String output = string(args, "output");
        String expectedTargetDigest = string(args, "expected_target_digest");
        Path source = GroundingSignalStore.resolveStorePath(policy, root);
        Path dest = output == null ? source : confinedDestination(output, root);
        List<ExternalReuseLedger.Entry> reuseEntries = ExternalReuseLedger.verifiedEntries(policy);
        List<String> signalTypes = stringList(args.get("signal_types"), "signal_types");
        Long sinceSequence = args.get("since_sequence") instanceof Number n ? n.longValue() : null;
        String sinceExportDigest = string(args, "since_export_digest");
        boolean reconcileActive = bool(args, "reconcile_active", false);
        GroundingSignalStore.ExportResult exported = GroundingSignalStore.export(
                root, source, dest, dryRun, overwrite, expectedTargetDigest, reuseEntries,
                new GroundingSignalStore.ExportOptions(
                        signalTypes, sinceSequence, sinceExportDigest, reconcileActive));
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
        return result;
    }

    private Map<String, Object> inspectTemplate(Map<String, Object> args) throws IOException {
        ProjectPolicy policy = loadPolicy();
        requireValidTemplatePolicy(policy);
        Path root = policy.projectRoot() != null ? policy.projectRoot().toRealPath() : policyPath.getParent().toRealPath();
        Path sourcePath = confinedExistingFile(requiredString(args, "source"), root);
        SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES);
        String formatArg = string(args, "format");
        TemplateProfile profile = TemplateProfile.resolve(formatArg, sourcePath.toString());
        TemplateDocument doc = profile == TemplateProfile.OTTR_1_0
                ? OttrTemplateParser.parse(captured.bytes(), sourcePath.toString())
                : RobotTemplateParser.parse(captured.bytes(), sourcePath.toString());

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
        result.put("source", string(args, "source"));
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
        return result;
    }

    private Map<String, Object> compileTemplate(Map<String, Object> args) throws IOException {
        try {
            ProjectPolicy policy = loadPolicy();
            requireValidTemplatePolicy(policy);
            Path root = policy.projectRoot().toRealPath();
            Path sourcePath = confinedExistingFile(requiredString(args, "source"), root);
            SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                    root, sourcePath, TemplateLimits.MAX_SOURCE_BYTES);
            String formatArg = string(args, "format");
            TemplateProfile profile = TemplateProfile.resolve(formatArg, sourcePath.toString());
            TemplateDocument doc = profile == TemplateProfile.OTTR_1_0
                    ? OttrTemplateParser.parse(captured.bytes(), sourcePath.toString())
                    : RobotTemplateParser.parse(captured.bytes(), sourcePath.toString());

            Map<String, String> prefixMap = new LinkedHashMap<>();
            if (policy.effective() != null && policy.effective().get("prefixes") instanceof Map<?, ?> pMap) {
                for (Map.Entry<?, ?> e : pMap.entrySet()) {
                    if (e.getKey() instanceof String k && e.getValue() instanceof String v) {
                        prefixMap.put(k, v);
                    }
                }
            }
            int limit = integer(args, "limit", TemplateLimits.MAX_OPERATIONS, 1, TemplateLimits.MAX_OPERATIONS);
            TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, prefixMap, limit);

            String outputArg = string(args, "output");
            boolean dryRun = bool(args, "dry_run", true);
            boolean writeArtifact = !dryRun && outputArg != null && compiled.success();
            TemplatePlanExport.Prepared exported = TemplatePlanExport.prepare(
                    string(args, "source"), doc.profile(), doc.templateDigest(), compiled, writeArtifact);
            String writtenArtifactPath = null;

            if (writeArtifact) {
                Path outputResolved = confinedDestination(outputArg, root);
                try {
                    TemplateArtifactWriter.write(root, outputResolved, exported.artifactBytes());
                } catch (FileAlreadyExistsException exists) {
                    throw new HeadlessExecutionException(
                            "output_exists",
                            "Compiled artifact destination already exists: " + outputArg,
                            Map.of("artifact_path", outputArg, "effects_prevented", true),
                            false, exists);
                } catch (IOException writeFailure) {
                    throw new HeadlessExecutionException(
                            "template_io_error",
                            "Failed to write compiled template artifact: " + writeFailure.getMessage(),
                            Map.of(),
                            false, writeFailure);
                }
                writtenArtifactPath = outputArg;
            }

            TemplateDiagnostics.Rendered rendered = TemplateDiagnostics.renderBounded(compiled.diagnostics());

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("source", string(args, "source"));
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
            return result;
        } catch (HeadlessExecutionException typed) {
            throw typed;
        } catch (IllegalArgumentException | IOException failure) {
            throw new HeadlessExecutionException(
                    failure instanceof IOException ? "template_io_error" : "invalid_argument",
                    failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage(),
                    Map.of("effects_prevented", true),
                    false, failure);
        }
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

    private static Map<String, Object> policyResult(ProjectPolicy policy) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("policy_loaded", policy.loaded() && policy.digest() != null);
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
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
