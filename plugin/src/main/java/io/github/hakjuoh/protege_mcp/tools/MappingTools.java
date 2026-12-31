package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.IRI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.hakjuoh.protege_mcp.contracts.api.SssomToolApi;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceFingerprints;
import io.github.hakjuoh.protege_mcp.sssom.SssomAlignmentTriageService;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityCheckSide;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndex;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndexes;
import io.github.hakjuoh.protege_mcp.sssom.SssomMappingStore;
import io.github.hakjuoh.protege_mcp.sssom.SssomPolicies;
import io.github.hakjuoh.protege_mcp.sssom.SssomStoreException;
import io.github.hakjuoh.protege_mcp.sssom.SssomToolService;
import io.github.hakjuoh.protege_mcp.sssom.SssomValidationPolicy;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Live Protege adapter for all shared SSSOM mapping and triage operations. */
public final class MappingTools implements SssomToolApi {

    private static final Logger LOG = LoggerFactory.getLogger(MappingTools.class);

    private static final Set<String> MUTATIONS = Set.of(
            "add_mapping", "update_mapping", "remove_mapping", "update_mapping_set_metadata",
            "extract_mappings_from_ontology", "import_sssom", "export_sssom",
            "stage_mapping_candidates", "commit_mapping_triage");

    private final ToolContext context;

    MappingTools(ToolContext context) {
        this.context = context;
    }

    public static void register(ToolRegistry tools, ToolContext context) {
        tools.registerAnnotated(new MappingTools(context));
    }

    @Override
    public ListMappingsOutput listMappings(ListMappingsInput input) {
        return invoke("list_mappings", input, ListMappingsOutput.class);
    }

    @Override
    public MappingMutationOutput addMapping(AddMappingInput input) {
        return invoke("add_mapping", input, MappingMutationOutput.class);
    }

    @Override
    public UpdateMappingOutput updateMapping(UpdateMappingInput input) {
        return invoke("update_mapping", input, UpdateMappingOutput.class);
    }

    @Override
    public MappingMutationOutput removeMapping(RemoveMappingInput input) {
        return invoke("remove_mapping", input, MappingMutationOutput.class);
    }

    @Override
    public UpdateMappingSetMetadataOutput updateMappingSetMetadata(UpdateMappingSetMetadataInput input) {
        return invoke("update_mapping_set_metadata", input, UpdateMappingSetMetadataOutput.class);
    }

    @Override
    public ExtractMappingsOutput extractMappingsFromOntology(ExtractMappingsInput input) {
        return invoke("extract_mappings_from_ontology", input, ExtractMappingsOutput.class);
    }

    @Override
    public ImportSssomOutput importSssom(ImportSssomInput input) {
        return invoke("import_sssom", input, ImportSssomOutput.class);
    }

    @Override
    public ExportSssomOutput exportSssom(ExportSssomInput input) {
        return invoke("export_sssom", input, ExportSssomOutput.class);
    }

    @Override
    public ValidateMappingsOutput validateMappings(ValidateMappingsInput input) {
        return invoke("validate_mappings", input, ValidateMappingsOutput.class);
    }

    @Override
    public StageMappingCandidatesOutput stageMappingCandidates(StageMappingCandidatesInput input) {
        return invoke("stage_mapping_candidates", input, StageMappingCandidatesOutput.class);
    }

    @Override
    public PreviewMappingTriageOutput previewMappingTriage(PreviewMappingTriageInput input) {
        return invoke("preview_mapping_triage", input, PreviewMappingTriageOutput.class);
    }

    @Override
    public CommitMappingTriageOutput commitMappingTriage(CommitMappingTriageInput input) {
        return invoke("commit_mapping_triage", input, CommitMappingTriageOutput.class);
    }

    private <T> T invoke(String tool, Object input, Class<T> outputType) {
        Map<String, Object> raw = ToolRegistry.currentArguments();
        Map<String, Object> args = raw.isEmpty() ? Tools.toArgMap(input) : raw;
        return Tools.unwrap(execute(tool, context, ToolRegistry.currentExchange(), args), outputType);
    }

    private static CallToolResult execute(String tool, ToolContext context,
            McpSyncServerExchange exchange, Map<String, Object> args) {
        boolean mutation = MUTATIONS.contains(tool);
        if (!mutation) {
            return run(tool, context, exchange, args,
                    resolve(context, exchange, args, false, true), false);
        }
        if (!Boolean.TRUE.equals(args.get("confirm"))) {
            throw new ToolArgException("confirmation_required",
                    "Mapping filesystem mutations require confirm=true.",
                    Map.of("effects_prevented", true), false);
        }
        Resolved preview = resolveBeforeMutation(context, exchange, args,
                !"export_sssom".equals(tool), false);
        boolean confirmationMode = context.controller().isConfirmWrites();
        Path confirmTarget = ("stage_mapping_candidates".equals(tool)
                || "extract_mappings_from_ontology".equals(tool))
                ? preview.candidateTarget : preview.target;
        requireMappingWriteAllowed(context, exchange,
                confirmationSummary(tool, context, preview, confirmTarget, args));
        if (confirmationMode != context.controller().isConfirmWrites()) {
            throw effectsPrevented(new ToolArgException("confirmation_state_changed",
                    "The live write-confirmation preference changed during authorization.", false));
        }
        if (context.controller().isReadOnly()) throw readOnlyDenied();
        context.writeLock().lock();
        try {
            if (context.controller().isReadOnly()) throw readOnlyDenied();
            if (confirmationMode != context.controller().isConfirmWrites()) {
                throw effectsPrevented(new ToolArgException("confirmation_state_changed",
                        "The live write-confirmation preference changed before execution.", false));
            }
            Resolved resolved = resolveBeforeMutation(context, exchange, args,
                    !"export_sssom".equals(tool), true);
            return run(tool, context, exchange, args, resolved, confirmationMode);
        } finally {
            context.writeLock().unlock();
        }
    }

    private static CallToolResult run(String tool, ToolContext context,
            McpSyncServerExchange exchange, Map<String, Object> args, Resolved resolved,
            boolean confirmationMode) {
        try {
            SssomMappingStore store = new SssomMappingStore(resolved.root, resolved.target);
            SssomMappingStore candidateStore = new SssomMappingStore(
                    resolved.root, resolved.candidateTarget);
            SssomMappingStore.MutationGuard guard = MUTATIONS.contains(tool)
                    ? mutationGuard(context, exchange, args, resolved,
                            !"export_sssom".equals(tool), confirmationMode)
                    : SssomMappingStore.MutationGuard.none();
            Map<String, Object> result = switch (tool) {
                case "list_mappings" -> SssomToolService.list(store, resolved.validation,
                        resolved.entities, limit(args), Tools.optString(args, "cursor"));
                case "validate_mappings" -> SssomToolService.validate(store, resolved.validation,
                        resolved.entities, limit(args), Tools.optString(args, "cursor"),
                        SssomEntityCheckSide.parse(Tools.optString(args, "entity_check_side")));
                case "add_mapping" -> SssomToolService.add(store,
                        Tools.reqString(args, "expected_mapping_revision"),
                        stringMap(args.get("mapping"), "mapping"), initialMetadata(args),
                        stringMap(args.get("prefix_map"), "prefix_map"),
                        resolved.validation, resolved.entities, guard);
                case "update_mapping" -> SssomToolService.update(store,
                        Tools.reqString(args, "expected_mapping_revision"),
                        Tools.reqString(args, "mapping_id"),
                        stringMap(args.get("patch"), "patch"),
                        Set.copyOf(stringList(args.get("clear_columns"), "clear_columns")),
                        resolved.validation, resolved.entities, guard);
                case "remove_mapping" -> SssomToolService.remove(store,
                        Tools.reqString(args, "expected_mapping_revision"),
                        Tools.reqString(args, "mapping_id"), resolved.validation,
                        resolved.entities, guard);
                case "update_mapping_set_metadata" -> SssomToolService.updateMetadata(store,
                        Tools.reqString(args, "expected_mapping_revision"),
                        objectMap(args.get("metadata"), "metadata"),
                        Set.copyOf(stringList(args.get("remove_metadata_keys"), "remove_metadata_keys")),
                        stringMap(args.get("prefix_map"), "prefix_map"),
                        Set.copyOf(stringList(args.get("remove_prefixes"), "remove_prefixes")),
                        resolved.validation, resolved.entities, guard);
                case "extract_mappings_from_ontology" -> {
                    boolean includeImports = Tools.optBool(args, "include_imports", false);
                    String justification = Tools.optString(args, "justification");
                    int maxMappings = intArg(args, "max_mappings",
                            io.github.hakjuoh.protege_mcp.sssom.SssomOntologyExtractor.DEFAULT_MAX_MAPPINGS);
                    Map<String, Object> meta = initialMetadata(args);
                    Map<String, String> extraPrefixes = stringMap(args.get("prefix_map"), "prefix_map");
                    var extracted = context.access().compute(mm -> {
                        var active = mm.getActiveOntology();
                        Map<String, String> prefixes = new java.util.LinkedHashMap<>(
                                resolved.validation.approvedPrefixes());
                        prefixes.putAll(SparqlTools.prefixMap(mm, active));
                        return io.github.hakjuoh.protege_mcp.sssom.SssomOntologyExtractor.extract(
                                active, active.getImportsClosure(), includeImports, prefixes,
                                justification, maxMappings, meta, extraPrefixes);
                    });
                    yield SssomAlignmentTriageService.stageExtracted(candidateStore,
                            Tools.reqString(args, "expected_candidate_revision"),
                            extracted, importMode(Tools.reqString(args, "mode")),
                            resolved.validation, resolved.entities, guard);
                }
                case "import_sssom" -> SssomToolService.importSssom(store,
                        Tools.reqString(args, "expected_mapping_revision"),
                        projectReadPath(resolved, Tools.reqString(args, "source")),
                        importMode(Tools.reqString(args, "mode")), resolved.validation,
                        resolved.entities, guard);
                case "export_sssom" -> SssomToolService.exportSssom(store,
                        Tools.reqString(args, "expected_mapping_revision"),
                        projectWritePath(resolved, Tools.reqString(args, "destination")),
                        Tools.optBool(args, "overwrite", false),
                        Tools.optString(args, "expected_target_digest"),
                        Tools.optBool(args, "spreadsheet_safe", false), resolved.validation,
                        resolved.entities, guard);
                case "stage_mapping_candidates" -> {
                    String rawSource = Tools.optString(args, "source");
                    Path sourcePath = rawSource == null ? null : projectReadPath(resolved, rawSource);
                    yield SssomAlignmentTriageService.stage(candidateStore,
                            Tools.reqString(args, "expected_candidate_revision"),
                            sourcePath, recordList(args.get("records")),
                            initialMetadata(args),
                            stringMap(args.get("prefix_map"), "prefix_map"),
                            importMode(Tools.reqString(args, "mode")),
                            resolved.validation, resolved.entities, guard);
                }
                case "preview_mapping_triage" -> {
                    String semanticCheck = Tools.optString(args, "semantic_check");
                    boolean useReasoner = "reasoner".equalsIgnoreCase(semanticCheck);
                    Object[] snapshot = context.access().compute(mm -> {
                        org.semanticweb.owlapi.model.OWLOntology isolated =
                                copyClosureSnapshot(mm.getActiveOntology());
                        IsolatedReasonerSpec spec = useReasoner
                                ? IsolatedReasonerSpec.capture(mm.getOWLReasonerManager()) : null;
                        return new Object[] { isolated, spec };
                    });
                    org.semanticweb.owlapi.model.OWLOntology isolatedOnt =
                            (org.semanticweb.owlapi.model.OWLOntology) snapshot[0];
                    IsolatedReasonerSpec spec = (IsolatedReasonerSpec) snapshot[1];
                    org.semanticweb.owlapi.reasoner.OWLReasonerFactory reasonerFactory = null;
                    if (useReasoner) {
                        reasonerFactory = spec != null
                                ? spec.configuredFactory()
                                : missingReasonerFactory();
                    }
                    yield SssomAlignmentTriageService.preview(store,
                            candidateStore, resolved.validation, resolved.entities,
                            intArg(args, "limit", SssomAlignmentTriageService.DEFAULT_PREVIEW_LIMIT),
                            intArg(args, "max_conflicts",
                                    SssomAlignmentTriageService.DEFAULT_MAX_CONFLICTS),
                            new SssomAlignmentTriageService.PreviewOptions(
                                    Tools.optString(args, "cursor"),
                                    dblArg(args, "min_confidence"),
                                    dblArg(args, "max_confidence"),
                                    Tools.optString(args, "subject_prefix"),
                                    Tools.optString(args, "object_prefix"),
                                    Tools.optString(args, "predicate_id"),
                                    Tools.optBool(args, "only_conflicts", false),
                                    Tools.optBool(args, "include_entity_context", false),
                                    semanticCheck),
                            isolatedOnt, reasonerFactory);
                }
                case "commit_mapping_triage" -> SssomAlignmentTriageService.commit(store,
                        candidateStore, Tools.reqString(args, "expected_mapping_revision"),
                        Tools.reqString(args, "expected_candidate_revision"),
                        stringList(args.get("accept_mapping_ids"), "accept_mapping_ids"),
                        stringList(args.get("reject_mapping_ids"), "reject_mapping_ids"),
                        parseRejectReasons(args.get("reject_reasons")),
                        initialMetadata(args), stringMap(args.get("prefix_map"), "prefix_map"),
                        resolved.validation, resolved.entities, guard);
                default -> throw new ToolArgException("Unknown mapping tool " + tool);
            };
            return Tools.ok(result);
        } catch (SssomStoreException failure) {
            throw toolFailure(failure);
        } catch (ToolArgException failure) {
            throw MUTATIONS.contains(tool) ? effectsPrevented(failure) : failure;
        } catch (IOException failure) {
            LOG.warn("SSSOM mapping tool '{}' failed with IOException: {}", tool, failure.getMessage(), failure);
            throw new ToolArgException("mapping_io_failed",
                    "Mapping filesystem operation failed before a successful result was established.",
                    Map.of("effects_prevented", !MUTATIONS.contains(tool),
                            "outcome_unknown", MUTATIONS.contains(tool),
                            "retry_requires_state_check", MUTATIONS.contains(tool)), false);
        } catch (IllegalArgumentException failure) {
            ToolArgException invalid = new ToolArgException(failure.getMessage());
            throw MUTATIONS.contains(tool) ? effectsPrevented(invalid) : invalid;
        }
    }

    private static Resolved resolveBeforeMutation(ToolContext context,
            McpSyncServerExchange exchange, Map<String, Object> args,
            boolean writeStore, boolean captureEntities) {
        try {
            return resolve(context, exchange, args, writeStore, captureEntities);
        } catch (ToolArgException refusal) {
            throw effectsPrevented(refusal);
        }
    }

    private static ToolArgException effectsPrevented(ToolArgException failure) {
        if (Boolean.TRUE.equals(failure.details().get("effects_prevented"))
                || Boolean.TRUE.equals(failure.details().get("outcome_unknown"))
                || Boolean.FALSE.equals(failure.details().get("effects_prevented"))) {
            return failure;
        }
        Map<String, Object> details = new LinkedHashMap<>(failure.details());
        details.remove("outcome_unknown");
        details.remove("mutation_outcome_unknown");
        details.remove("retry_requires_state_check");
        details.put("effects_prevented", true);
        ToolArgException prevented = new ToolArgException(failure.code(), failure.getMessage(),
                details, failure.retryable(), failure.secretCanaries());
        prevented.initCause(failure);
        return prevented;
    }

    private static void requireMappingWriteAllowed(ToolContext context,
            McpSyncServerExchange exchange, String summary) {
        if (context.controller().isReadOnly()) throw readOnlyDenied();
        if (!WriteAccessPolicy.confirmWrite(context, exchange, summary)) {
            throw new ToolArgException("write_declined", "Write declined by the user.",
                    Map.of("effects_prevented", true), false);
        }
    }

    private static ToolArgException readOnlyDenied() {
        return new ToolArgException("read_only",
                "Server is in read-only mode; writes are disabled.",
                Map.of("effects_prevented", true), false);
    }

    private static Resolved resolve(ToolContext context, McpSyncServerExchange exchange,
            Map<String, Object> args, boolean writeStore, boolean captureEntities) {
        String configuredPolicy = Tools.optString(args, "policy_path");
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(
                context, exchange, configuredPolicy);
        ProjectPolicy policy = rules.policy();
        if (policy.loaded() && !policy.valid()) {
            throw new ToolArgException("invalid_project_policy",
                    "Invalid project policy cannot authorize mapping access.", false);
        }
        Path root = policy.loaded() ? policy.projectRoot() : activeDocumentDirectory(context);
        if (root == null) {
            throw new ToolArgException("mapping_project_unavailable",
                    "No canonical local project directory is available for mappings.", false);
        }
        try {
            root = root.toRealPath();
        } catch (IOException unsafe) {
            throw new ToolArgException("mapping_project_unavailable",
                    "The mapping project directory is unavailable.", false);
        }
        String requested = Tools.optString(args, "path");
        String configured;
        if (policy.loaded() && policy.valid()) {
            Object mappings = policy.effective().get("mappings");
            if (!(mappings instanceof Map<?, ?> map)
                    || !(map.get("path") instanceof String governed)) {
                throw new ToolArgException("Policy mappings.path is unavailable.");
            }
            configured = governed;
            if (requested != null) {
                Path override = authorizeStorePath(rules, requested, writeStore);
                Path expected = authorizeStorePath(rules, configured, writeStore);
                if (!override.equals(expected)) {
                    throw new ToolArgException("Policy mapping path cannot be overridden.");
                }
            }
        } else {
            if (requested == null) {
                throw new ToolArgException(policy.loaded()
                        ? "Mapping operations without a governing project policy require explicit path."
                        : "Without a policy, mapping operations require an explicit path under the active document directory.");
            }
            configured = policy.loaded() ? requested : relativeToRoot(requested, root);
        }
        Path target = authorizeStorePath(rules, configured, writeStore);
        if (!target.normalize().startsWith(root)) {
            throw new ToolArgException("Mapping store must remain under the canonical project directory.");
        }
        String requestedCandidates = Tools.optString(args, "candidates_path");
        String defaultCandidates = SssomAlignmentTriageService.configuredCandidateRelativePath(
                policy, root.relativize(target));
        String chosenCandidates;
        if (policy.loaded() && policy.valid()) {
            chosenCandidates = defaultCandidates;
            if (requestedCandidates != null) {
                Path override = authorizeStorePath(rules, requestedCandidates, writeStore);
                Path expected = authorizeStorePath(rules, defaultCandidates, writeStore);
                if (!override.equals(expected)) {
                    throw new ToolArgException(
                            "Policy candidate mapping path cannot be overridden.");
                }
            }
        } else {
            chosenCandidates = requestedCandidates != null
                    ? (policy.loaded() ? requestedCandidates
                            : relativeToRoot(requestedCandidates, root))
                    : relativeToRoot(defaultCandidates, root);
        }
        Path candidateTarget = authorizeStorePath(rules, chosenCandidates, writeStore);
        if (!candidateTarget.normalize().startsWith(root)) {
            throw new ToolArgException(
                    "Candidate mapping store must remain under the canonical project directory.");
        }
        ModelCapture model = captureEntities ? context.access().compute(mm -> {
            var closure = mm.getActiveOntology().getImportsClosure();
            return new ModelCapture(SssomEntityIndexes.fromOntologies(closure),
                    WorkspaceFingerprints.closure(closure));
        }) : new ModelCapture(SssomEntityIndex.unavailable(), null);
        return new Resolved(policy, rules, root, target, candidateTarget,
                SssomPolicies.from(policy), model.entities(),
                configuredPolicy, model.closureFingerprint());
    }

    /**
     * The live-state guard every store mutation re-checks. It is "rebasable": a saga that edits the
     * ontology ITSELF (the mint-and-map flow adds classes before touching the stores) must not trip its own
     * guard on the closure fingerprint, so it re-baselines the expected fingerprint right after its own edit,
     * on the same model-thread hop. Any OTHER ontology change still fails the guard.
     */
    static final class RebasableGuard implements SssomMappingStore.MutationGuard {
        private final SssomMappingStore.MutationGuard delegate;
        private final java.util.concurrent.atomic.AtomicReference<String> expectedClosure;

        RebasableGuard(SssomMappingStore.MutationGuard delegate,
                java.util.concurrent.atomic.AtomicReference<String> expectedClosure) {
            this.delegate = delegate;
            this.expectedClosure = expectedClosure;
        }

        @Override
        public void check() throws IOException {
            delegate.check();
        }

        /** Accept the current closure of {@code active} as the expected one (call on the model thread). */
        void rebaseTo(org.semanticweb.owlapi.model.OWLOntology active) {
            expectedClosure.set(WorkspaceFingerprints.closure(active.getImportsClosure()));
        }
    }

    private static SssomMappingStore.MutationGuard mutationGuard(ToolContext context,
            McpSyncServerExchange exchange, Map<String, Object> args, Resolved captured,
            boolean writeStore, boolean confirmationMode) {
        java.util.concurrent.atomic.AtomicReference<String> expectedClosure =
                new java.util.concurrent.atomic.AtomicReference<>(captured.closureFingerprint);
        SssomMappingStore.MutationGuard check = () -> {
            try {
                if (context.controller().isReadOnly()) {
                    throw new IOException("server changed to read-only mode");
                }
                if (confirmationMode != context.controller().isConfirmWrites()) {
                    throw new IOException("write-confirmation preference changed");
                }
                Resolved current = resolve(context, exchange, args, writeStore, false);
                if (!captured.identity().equals(current.identity())) {
                    throw new IOException("mapping policy or project identity changed");
                }
                String currentModel = context.access().compute(mm ->
                        WorkspaceFingerprints.closure(
                                mm.getActiveOntology().getImportsClosure()));
                if (!java.util.Objects.equals(expectedClosure.get(), currentModel)) {
                    throw new IOException("ontology closure changed during mapping validation");
                }
                if (context.controller().isReadOnly()
                        || confirmationMode != context.controller().isConfirmWrites()) {
                    throw new IOException("mapping write authorization changed");
                }
            } catch (ToolArgException changed) {
                throw new IOException("mapping authorization changed", changed);
            }
        };
        return new RebasableGuard(check, expectedClosure);
    }

    private static Path authorizeStorePath(DirectAccessPolicy.Rules rules,
            String configured, boolean write) {
        return write ? rules.writePath(configured) : rules.readPath(configured);
    }

    private static Path projectReadPath(Resolved resolved, String configured) {
        Path path = resolved.rules.readPath(resolved.policy.loaded()
                ? configured : relativeToRoot(configured, resolved.root));
        if (!path.startsWith(resolved.root)) {
            throw new ToolArgException("SSSOM import source must remain inside the project.");
        }
        return path;
    }

    private static Path projectWritePath(Resolved resolved, String configured) {
        Path path = resolved.rules.writePath(resolved.policy.loaded()
                ? configured : relativeToRoot(configured, resolved.root));
        if (!path.startsWith(resolved.root)) {
            throw new ToolArgException("SSSOM export destination must remain inside the project.");
        }
        return path;
    }

    private static String relativeToRoot(String configured, Path root) {
        try {
            Path raw = Path.of(configured);
            return (raw.isAbsolute() ? raw : root.resolve(raw)).normalize().toString();
        } catch (java.nio.file.InvalidPathException invalid) {
            throw new ToolArgException("Invalid mapping path: " + invalid.getMessage());
        }
    }

    private static Path activeDocumentDirectory(ToolContext context) {
        return context.access().compute(mm -> {
            IRI document = mm.getOWLOntologyManager().getOntologyDocumentIRI(mm.getActiveOntology());
            if (document == null || !"file".equalsIgnoreCase(document.toURI().getScheme())) return null;
            File file = new File(document.toURI());
            return file.toPath().toAbsolutePath().normalize().getParent();
        });
    }

    private static String canonicalIdentity(Path path) {
        if (path == null) {
            throw new ToolArgException("Canonical proposal target identity is unavailable.");
        }
        try {
            return io.github.hakjuoh.protege_mcp.core.workspace.ConfinedPaths
                    .canonicalizePending(path).toString();
        } catch (IOException unsafe) {
            throw new ToolArgException("Canonical proposal target identity is unavailable.");
        }
    }

    private static int limit(Map<String, Object> args) {
        return intArg(args, "limit", SssomToolService.DEFAULT_PAGE_SIZE);
    }

    private static int intArg(Map<String, Object> args, String key, int defaultValue) {
        Object value = args.get(key);
        if (value == null) return defaultValue;
        if (!(value instanceof Number number) || number.doubleValue() != number.intValue()) {
            throw new ToolArgException(key + " must be an integer");
        }
        return number.intValue();
    }

    static String confirmationSummary(String tool, ToolContext context, Resolved preview,
            Path confirmTarget, Map<String, Object> args) {
        return tool.replace('_', ' ') + " at " + confirmTarget;
    }

    static Map<String, String> parseRejectReasons(Object raw) {
        try {
            return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.parseRejectReasons(raw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static Double dblArg(Map<String, Object> args, String key) {
        try {
            return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.dblArg(args, key);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static List<Map<String, String>> recordList(Object raw) {
        try {
            return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.recordList(raw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    static List<String> stringList(Object raw, String field) {
        try {
            return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.stringList(raw, field);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    static Map<String, Object> initialMetadata(Map<String, Object> args) {
        return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.initialMetadata(args);
    }

    private static Map<String, Object> objectMap(Object raw, String field) {
        try {
            return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.objectMap(raw, field);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    static Map<String, String> stringMap(Object raw, String field) {
        try {
            return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.stringMap(raw, field);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static SssomMappingStore.ImportMode importMode(String value) {
        try {
            return io.github.hakjuoh.protege_mcp.sssom.SssomRequestArgs.importMode(value);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static org.semanticweb.owlapi.model.OWLOntology copyClosureSnapshot(
            org.semanticweb.owlapi.model.OWLOntology active) {
        try {
            org.semanticweb.owlapi.model.OWLOntologyManager mgr =
                    io.github.hakjuoh.protege_mcp.core.owl.OwlManagers.create();
            org.semanticweb.owlapi.model.OWLOntologyID id = active.getOntologyID();
            org.semanticweb.owlapi.model.OWLOntology copy = mgr.createOntology(
                    id == null || id.isAnonymous()
                            ? new org.semanticweb.owlapi.model.OWLOntologyID() : id);
            for (org.semanticweb.owlapi.model.OWLOntology ont : active.getImportsClosure()) {
                mgr.addAxioms(copy, ont.getAxioms());
            }
            return copy;
        } catch (org.semanticweb.owlapi.model.OWLOntologyCreationException e) {
            throw new IllegalStateException(
                    "Could not snapshot active ontology for mapping triage: " + e.getMessage(), e);
        }
    }

    private static org.semanticweb.owlapi.reasoner.OWLReasonerFactory missingReasonerFactory() {
        return new org.semanticweb.owlapi.reasoner.OWLReasonerFactory() {
            @Override
            public String getReasonerName() {
                return "none";
            }

            @Override
            public org.semanticweb.owlapi.reasoner.OWLReasoner createNonBufferingReasoner(
                    org.semanticweb.owlapi.model.OWLOntology ontology) {
                throw noReasonerSelected();
            }

            @Override
            public org.semanticweb.owlapi.reasoner.OWLReasoner createReasoner(
                    org.semanticweb.owlapi.model.OWLOntology ontology) {
                throw noReasonerSelected();
            }

            @Override
            public org.semanticweb.owlapi.reasoner.OWLReasoner createNonBufferingReasoner(
                    org.semanticweb.owlapi.model.OWLOntology ontology,
                    org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration config) {
                throw noReasonerSelected();
            }

            @Override
            public org.semanticweb.owlapi.reasoner.OWLReasoner createReasoner(
                    org.semanticweb.owlapi.model.OWLOntology ontology,
                    org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration config) {
                throw noReasonerSelected();
            }

            private IllegalStateException noReasonerSelected() {
                return new IllegalStateException(
                        "No reasoner is selected in Protégé. Use set_reasoner (or the Reasoner menu) "
                                + "before running preview_mapping_triage with semantic_check='reasoner'.");
            }
        };
    }

    private static ToolArgException toolFailure(SssomStoreException failure) {
        io.github.hakjuoh.protege_mcp.sssom.SssomErrorDetails.Mapped mapped =
                io.github.hakjuoh.protege_mcp.sssom.SssomErrorDetails.from(failure);
        return new ToolArgException(mapped.code(), mapped.message(), mapped.details(), mapped.retryable());
    }

    private record Resolved(ProjectPolicy policy, DirectAccessPolicy.Rules rules,
            Path root, Path target, Path candidateTarget, SssomValidationPolicy validation,
            SssomEntityIndex entities, String configuredPolicy, String closureFingerprint) {
        Identity identity() {
            return new Identity(policy.loaded(), policy.digest(),
                    policy.path() == null ? "" : canonicalIdentity(policy.path()), root,
                    target, candidateTarget,
                    configuredPolicy == null ? "" : configuredPolicy);
        }
    }

    private record Identity(boolean policyLoaded, String policyDigest, String policySource,
            Path root, Path target, Path candidateTarget, String configuredPolicy) {
    }

    private record ModelCapture(SssomEntityIndex entities, String closureFingerprint) {
    }
}
