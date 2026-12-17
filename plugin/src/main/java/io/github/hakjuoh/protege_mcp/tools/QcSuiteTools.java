package io.github.hakjuoh.protege_mcp.tools;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.profiles.Profiles;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.contracts.ModelRevision;
import io.github.hakjuoh.protege_mcp.policy.ReasonerNames;
import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprint;
import io.github.hakjuoh.protege_mcp.contracts.RdfDatasetFingerprint;
import io.github.hakjuoh.protege_mcp.contracts.RdfDatasetFingerprints;
import io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionService;
import io.github.hakjuoh.protege_mcp.core.qc.ConflictSuiteService;
import io.github.hakjuoh.protege_mcp.core.qc.EncryptedEntailmentCache;
import io.github.hakjuoh.protege_mcp.core.qc.EntailmentCacheConfig;
import io.github.hakjuoh.protege_mcp.core.qc.EntailmentCacheException;
import io.github.hakjuoh.protege_mcp.core.qc.EntailmentCacheKeyProvider;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteService;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageExecution;
import io.github.hakjuoh.protege_mcp.core.qc.GovernanceQcService;
import io.github.hakjuoh.protege_mcp.core.qc.InvariantQcService;
import io.github.hakjuoh.protege_mcp.core.qc.ShaclValidationService;
import io.github.hakjuoh.protege_mcp.core.qc.StructuralQcService;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityRegistry;
import io.github.hakjuoh.protege_mcp.reasoner.RuleValidationService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceService;

/**
 * {@code run_qc_suite} (F5): one umbrella gate over the already-shipping QC cores — the reasoner verdict,
 * OWL 2 profile conformance, the structural {@code validate_ontology} checks, the {@code verify_ontology}
 * invariants, and the competency-question suite — collapsed into a single {@code gate}. Every stage,
 * including reasoning and inferred-query materialization, evaluates one isolated point-in-time snapshot
 * using a point-in-time capture of Protégé's selected reasoner configuration. It composes the plain-data
 * cores directly (the established idiom:
 * {@code validate_ontology} composes {@code reasonerVerdict}, the curation macros compose {@code
 * WriteTools} cores), never the MCP tool lambdas.
 *
 * <p>Graceful-skip is the contract: a stage whose backing data is absent — no selected reasoner, no
 * invariants supplied, no competency questions stored, SHACL not built — returns {@code ran:false} with a
 * reason, never a thrown exception. The overall gate is the worst <em>ran</em> stage versus {@code fail_on}.
 */
public final class QcSuiteTools {

    private QcSuiteTools() {
    }

    private static final String INTEROPERABILITY = "interoperability";
    private static final String REASONER = "reasoner";
    private static final String PROFILE = "profile";
    private static final String GOVERNANCE = "governance";
    private static final String STRUCTURAL = "structural";
    private static final String INVARIANTS = "invariants";
    private static final String CQS = "cqs";
    private static final String SHACL = "shacl";
    private static final String PROVIDER_EVIDENCE = "provider_evidence";
    private static final String TEST_SUITES = "test_suites";
    private static final String CONFLICT_SUITES = "conflict_suites";
    private static final String RULES = "rules";

    static final String PASS = "pass";
    static final String INFO = "info";
    static final String WARN = "warn";
    static final String FAIL = "fail";

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("run_qc_suite",
                (ex, req) -> {
                    String shapes = Tools.optString(Tools.args(req), "shacl_shapes_path");
                    Map<String, Object> arguments = Tools.args(req);
                    String policyPath = Tools.optString(arguments, "policy_path");
                    DirectAccessPolicy.Rules rules = null;
                    if (policyPath != null) {
                        rules = DirectAccessPolicy.resolve(ctx, ex, policyPath);
                        arguments = rules.authorizedPolicyArguments(arguments);
                    }
                    if (shapes != null) {
                        if (rules == null) rules = DirectAccessPolicy.resolve(ctx, ex);
                        arguments = new LinkedHashMap<>(arguments);
                        arguments.put("shacl_shapes_path", rules.readPath(shapes).toString());
                    }
                    return runSuite(ctx, arguments, rules);
                });
    }

    // ================================================================== orchestration

    private static CallToolResult runSuite(ToolContext ctx, Map<String, Object> a,
            DirectAccessPolicy.Rules rules) {
        // Parsed on BOTH branches: an invalid value is rejected with the same ToolArgException the
        // strict surfaces use (the catalog schema enum is advisory — the server does not validate
        // tool inputs), and a request the legacy branch cannot honor is refused explicitly rather
        // than silently ignored.
        LockMode lockMode = LockMode.parse(Tools.optString(a, "lock_mode"));
        if (Tools.optString(a, "policy_path") != null) {
            return ProjectQcTools.run(ctx, a, false, rules);
        }
        if (lockMode.requested()) {
            return Tools.error("lock_mode=" + lockMode.value() + " requires the strict policy "
                    + "branch: pass policy_path (or call run_project_qc). The legacy inline gate "
                    + "performs no lock verification, so the request is refused rather than "
                    + "silently ignored.");
        }
        QcRunConfig config = QcRunConfig.legacy(a);
        QcSuiteExecution execution = execute(ctx, config);
        boolean strictMissing = Tools.optBool(a, "error_on_missing_required", false);
        if (strictMissing || !config.requiredStages.isEmpty()) {
            Set<String> required = legacyRequiredStages(config, strictMissing);
            return Tools.ok(QcGate.strictResult(execution, required, config.failOn,
                    null, null, false));
        }
        return QcGate.aggregate(execution.results, config.failOn);
    }

    /** Explicit required_stages wins; strict mode promotes all requested stages only as a fallback. */
    static Set<String> legacyRequiredStages(QcRunConfig config, boolean strictMissing) {
        return config.requiredStages.isEmpty() && strictMissing
                ? config.stages : config.requiredStages;
    }

    /** Shared orchestration used by legacy run_qc_suite and strict run_project_qc. */
    static QcSuiteExecution execute(ToolContext ctx, QcRunConfig config) {
        return execute(ctx, config, Collections.emptyList());
    }

    /** Execute the existing isolated QC pipeline after applying an exact private preflight delta. */
    static QcSuiteExecution execute(ToolContext ctx, QcRunConfig config, List<NormalizedChange> changes) {
        return execute(capture(ctx, config, changes));
    }

    /**
     * Capture every live-model input in one model-thread hop. The returned value is detached from
     * Protégé and may be evaluated later by the per-window job executor.
     */
    static CapturedExecution capture(
            ToolContext ctx, QcRunConfig config, List<NormalizedChange> changes) {
        Phase1 p1 = ctx.access().compute(mm -> phase1(mm, config, changes));
        String preconditionError = null;
        if (config.projectMode && config.requiredOntologyIri != null
                && !config.requiredOntologyIri.equals(p1.activeOntologyIri)) {
            preconditionError = "active ontology does not match project policy: expected '"
                    + config.requiredOntologyIri + "', found '" + p1.activeOntologyIri + "'";
        }
        return new CapturedExecution(p1, config, preconditionError);
    }

    /**
     * Job capture variant that binds the advertised revision to the exact model-thread snapshot
     * hop, including the policy/import coordinates used by later publication guards.
     */
    static CapturedExecution capture(ToolContext ctx, QcRunConfig config,
            List<NormalizedChange> changes, String importLockDigest, String policyDigest) {
        Phase1 p1 = ctx.access().compute(mm -> {
            Phase1 captured = phase1(mm, config, changes);
            OntologyFingerprint liveBaseline =
                    OntologyFingerprints.compute(mm.getActiveOntology());
            captured.modelRevision = ctx.revisions().current(
                    mm, importLockDigest, policyDigest).revision();
            if (!captured.fingerprint.semanticFingerprint().equals(
                            liveBaseline.semanticFingerprint())
                    || !captured.fingerprint.documentFingerprint().equals(
                            liveBaseline.documentFingerprint())) {
                throw new ToolArgException("job_input_changed",
                        "The ontology changed while the project-QC snapshot was captured.",
                        Map.of("effects_prevented", true), true);
            }
            return captured;
        });
        String preconditionError = null;
        if (config.projectMode && config.requiredOntologyIri != null
                && !config.requiredOntologyIri.equals(p1.activeOntologyIri)) {
            preconditionError = "active ontology does not match project policy: expected '"
                    + config.requiredOntologyIri + "', found '" + p1.activeOntologyIri + "'";
        }
        return new CapturedExecution(p1, config, preconditionError);
    }

    /** Evaluate a previously captured private QC snapshot without consulting live model state. */
    static QcSuiteExecution execute(CapturedExecution captured) {
        Phase1 p1 = captured.phase1;
        QcRunConfig config = captured.config;
        boolean needInferred = p1.needInferred
                || config.graphMode == GraphMode.ENTAILED
                || config.graphMode == GraphMode.BOTH;
        EntailmentCacheConfig cacheConfig = EntailmentCacheConfig.fromPolicy(config.policy);
        EncryptedEntailmentCache cache = new EncryptedEntailmentCache(
                config.policy == null ? null : config.policy.projectRoot(),
                cacheConfig, EntailmentCacheKeyProvider.fromEnvironment());
        String cacheKey = null;
        boolean cacheHit = false;
        String cacheError = null;
        if (cache.isEnabled() && needInferred && p1.validationSnapshot != null) {
            String reasonerSig = (p1.selectedReasoner == null ? "" : p1.selectedReasoner) + "|"
                    + config.profileName + "|" + config.timeout;
            cacheKey = EncryptedEntailmentCache.computeCacheKey(
                    p1.closureFingerprint, config.policy.digest(), reasonerSig);
            try {
                var hit = cache.get(cacheKey);
                if (hit.isPresent()) {
                    p1.validationSnapshot = p1.validationSnapshot.withPrebuiltInferences(hit.get(), null);
                    cacheHit = true;
                }
            } catch (java.io.IOException e) {
                cacheError = e instanceof EntailmentCacheException ece
                        ? ece.code() + ": " + ece.getMessage() : e.getMessage();
            }
        }
        ReasoningOutcome reasoning;
        if (cacheError != null) {
            reasoning = new ReasoningOutcome(
                    QcStageResult.errored(REASONER, cacheError), p1.validationSnapshot);
        } else if (cacheHit && !p1.needDl) {
            Map<String, Object> cachedDetails = new LinkedHashMap<>();
            cachedDetails.put("consistent", true);
            cachedDetails.put("cache_hit", true);
            reasoning = new ReasoningOutcome(
                    config.stages.contains(REASONER)
                            ? new QcStageResult(REASONER, true, PASS, cachedDetails, null) : null,
                    p1.validationSnapshot);
        } else {
            reasoning = runIsolatedReasoner(p1, config);
            p1.validationSnapshot = reasoning.snapshot;
            if (cache.isEnabled() && cacheKey != null && needInferred
                    && p1.validationSnapshot != null
                    && p1.validationSnapshot.queries().inferredAvailable()
                    && (reasoning.stage == null || PASS.equals(reasoning.stage.verdict))) {
                try {
                    cache.put(cacheKey, p1.validationSnapshot.queries().inferredTurtle());
                } catch (java.io.IOException e) {
                    String err = e instanceof EntailmentCacheException ece
                            ? ece.code() + ": " + ece.getMessage() : e.getMessage();
                    reasoning = new ReasoningOutcome(
                            QcStageResult.errored(REASONER, err), p1.validationSnapshot);
                }
            }
        }
        List<QcStageResult> results = new ArrayList<>();
        if (config.stages.contains(INTEROPERABILITY)) {
            results.add(interoperabilityStage(p1.validationSnapshot, config.interoperability));
        }
        // reasoning.stage is non-null when the stage was scheduled, and ALSO when an inferences-only
        // run (needInferred without the reasoner stage) produced a project-mode gate error — e.g. SWRL
        // rules the selected reasoner silently ignores. That error must surface and gate even though
        // 'reasoner' is not a configured stage: dropping it would let include_inferred invariants/CQs
        // false-pass over a rule-blind inferred snapshot. A successful inferences-only run yields no
        // stage result, so no phantom reasoner stage is ever added.
        if (reasoning.stage != null) {
            results.add(reasoning.stage);
        }
        if (config.stages.contains(PROFILE)) {
            results.add(profileStage(p1, config.profileName, config.limit));
        }
        if (config.stages.contains(GOVERNANCE)) {
            List<Map<String, Object>> projectChecks = new ArrayList<>(config.projectGovernanceChecks);
            // Project-mode contract only: a legacy gate that captured the import report solely for a
            // request-level lock_mode must not gain module governance checks it never ran before.
            if (config.projectMode && p1.importReport != null) {
                projectChecks.addAll(io.github.hakjuoh.protege_mcp.core.qc.ModuleGovernanceService
                        .importChecks(p1.importReport.cycles, p1.importReport.conflicts, config.limit));
            }
            results.add(governanceStage(p1.validationSnapshot, config.iriPattern,
                    config.requiredNamespaces, config.requiredAnnotations, config.checkOwnership,
                    config.policyGovernance, projectChecks, config.evidencedExternalIris,
                    config.limit));
        }
        if (config.stages.contains(STRUCTURAL)) {
            results.add(structuralStage(p1.validationSnapshot, config.disabledStructural,
                    config.structuralSeverity, config.projectMode,
                    io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig.policyHints(config.policy)));
        }
        int rowLimit = Math.max(config.limit, 1000);
        if (config.stages.contains(INVARIANTS)) {
            QcStageResult invariantsResult = invariantsStage(p1.validationSnapshot.queries(), config.invariants,
                    rowLimit, config.timeout);
            if (config.projectMode && invariantsResult.summary != null
                    && (num(invariantsResult.summary.get("errors")) > 0
                            || num(invariantsResult.summary.get("inference_caveats")) > 0)) {
                // Fail closed exactly like the CQ stage: an include_inferred invariant that ran over a
                // TRUNCATED inferred snapshot could miss an inference-only violation and false-pass, so
                // in project mode a truncation caveat is a gate error, not a silent pass.
                invariantsResult = QcStageResult.errored(INVARIANTS,
                        "one or more required invariants could not execute with complete inferred data");
            }
            results.add(invariantsResult);
        }
        if (config.stages.contains(CQS)) {
            QcStageResult cqResult = cqsStage(p1.validationSnapshot.queries(), p1.cqs, rowLimit,
                    config.timeout, config.graphMode, config.cqTier);
            if (config.projectMode && cqResult.summary != null
                    && (num(cqResult.summary.get("errors")) > 0
                            || num(cqResult.summary.get("inference_caveats")) > 0)) {
                cqResult = QcStageResult.errored(CQS,
                        "one or more required competency questions could not execute with their requested data");
            }
            results.add(withCqLoadWarnings(cqResult, p1.cqLoadSkipped));
        }
        if (config.stages.contains(SHACL)) {
            results.add(shaclOverGraphMode(config, p1, rowLimit));
        }
        if (config.stages.contains(PROVIDER_EVIDENCE)) {
            results.add(QcStageResult.errored(PROVIDER_EVIDENCE,
                    "provider_evidence_unavailable: the provider executor is not available on this "
                            + "execution surface", "provider_evidence_unavailable"));
        }
        if (config.stages.contains(TEST_SUITES)) {
            if (config.policy == null) {
                results.add(QcStageResult.errored(TEST_SUITES,
                        "test_suites requires a valid project policy"));
            } else {
                QcStageExecution testExec = TestSuiteService.evaluate(
                        config.policy, p1.validationSnapshot.closure(),
                        p1.reasonerSpec == null ? null : p1.reasonerSpec.configuredFactory(),
                        null, config.graphMode, config.timeout, rowLimit, 1);
                results.add(testExec.verdict().executionError()
                        ? QcStageResult.errored(TEST_SUITES, testExec.message())
                        : new QcStageResult(TEST_SUITES, testExec.verdict().ran(),
                                testExec.verdict().legacyVerdict(), testExec.details(),
                                testExec.message()));
            }
        }
        if (config.stages.contains(CONFLICT_SUITES)) {
            if (config.policy == null || p1.reasonerSpec == null) {
                results.add(QcStageResult.errored(CONFLICT_SUITES,
                        "conflict_suites requires a valid project policy and selected reasoner"));
            } else {
                QcStageExecution conflictExec = ConflictSuiteService.evaluate(
                        config.policy, p1.validationSnapshot.closure(),
                        p1.reasonerSpec.configuredFactory(), null, config.timeout, rowLimit);
                results.add(conflictExec.verdict().executionError()
                        ? QcStageResult.errored(CONFLICT_SUITES, conflictExec.message())
                        : new QcStageResult(CONFLICT_SUITES, conflictExec.verdict().ran(),
                                conflictExec.verdict().legacyVerdict(), conflictExec.details(),
                                conflictExec.message()));
            }
        }
        if (config.projectMode) {
            results.add(ruleValidationStage(p1));
        }
        List<String> isolatedStages = results.stream()
                .filter(result -> result.ran && !result.executionError)
                .map(result -> result.stage).toList();
        return new QcSuiteExecution(results, p1.fingerprint, true,
                p1.selectedReasoner, captured.preconditionError,
                p1.validationSnapshot == null ? "none" : "isolated", isolatedStages,
                p1.validationSnapshot != null || config.stages.isEmpty(), p1.closureFingerprint,
                p1.missingImports, p1.importReport);
    }

    /** Immutable ownership wrapper for one detached phase-one QC capture. */
    static final class CapturedExecution {
        private final Phase1 phase1;
        private final QcRunConfig config;
        private final String preconditionError;

        private CapturedExecution(
                Phase1 phase1, QcRunConfig config, String preconditionError) {
            this.phase1 = phase1;
            this.config = config;
            this.preconditionError = preconditionError;
        }

        io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprint fingerprint() {
            return phase1.fingerprint;
        }

        String closureFingerprint() {
            return phase1.closureFingerprint;
        }

        IsolatedReasonerSpec reasonerSpec() {
            return phase1.reasonerSpec;
        }

        /**
         * Whether this run will actually reason (the reasoner stage, inferred CQs or DL queries). The
         * reasoner spec is captured for every project-mode run, so its presence alone must not demand
         * proven bounded cancellation.
         */
        boolean reasoningRequired() {
            return config.stages.contains(REASONER) || phase1.needInferred || phase1.needDl;
        }

        ModelRevision modelRevision() {
            if (phase1.modelRevision == null) {
                throw new IllegalStateException(
                        "this QC capture is not bound to a job model revision");
            }
            return phase1.modelRevision;
        }

        QcSuiteExecution identityExecution() {
            return new QcSuiteExecution(List.of(), phase1.fingerprint, true,
                    phase1.selectedReasoner, preconditionError, "isolated", List.of(), true,
                    phase1.closureFingerprint, phase1.missingImports,
                    phase1.importReport);
        }
    }

    /** Release a detached capture that was rejected before its worker could execute. */
    static void discard(CapturedExecution captured) {
        if (captured == null || captured.phase1.validationSnapshot == null) return;
        OWLOntology active = captured.phase1.validationSnapshot.active();
        org.semanticweb.owlapi.model.OWLOntologyManager manager =
                active.getOWLOntologyManager();
        for (OWLOntology ontology : new ArrayList<>(manager.getOntologies())) {
            manager.removeOntology(ontology);
        }
        captured.phase1.validationSnapshot = null;
    }

    /** Everything phase 1 gathers on the model thread. */
    private static final class Phase1 {
        List<CompetencyQuestion> cqs;
        /** Legacy discovery: "source: reason" for each CQ entry that could not be loaded. */
        List<String> cqLoadSkipped = new ArrayList<>();
        IsolatedValidationSnapshot validationSnapshot;
        OntologyFingerprint fingerprint;
        String closureFingerprint;
        String selectedReasoner;
        String activeOntologyIri;
        IsolatedReasonerSpec reasonerSpec;
        String reasonerCaptureError;
        boolean needInferred;
        boolean needDl;
        List<Map<String, Object>> missingImports = Collections.emptyList();
        ImportTools.ImportReport importReport;
        ModelRevision modelRevision;
    }

    private static Phase1 phase1(OWLModelManager mm, QcRunConfig config,
            List<NormalizedChange> changes) {
        Phase1 p1 = new Phase1();
        p1.selectedReasoner = ProjectPolicyTools.selectedReasoner(mm);
        p1.activeOntologyIri = mm.getActiveOntology().getOntologyID().getOntologyIRI().orNull() == null
                ? null : mm.getActiveOntology().getOntologyID().getOntologyIRI().orNull().toString();
        p1.needInferred = (config.policyCqs != null
                && config.policyCqs.stream().anyMatch(CompetencyQuestion::needsInferences))
                || config.invariants.stream().anyMatch(InvariantQcService.Invariant::includeInferred);
        // The effective graph mode alone can require inferences (SHACL over the entailed graph, CQs in
        // entailed/both mode): schedule materialization exactly like the headless engine, instead of letting
        // those stages silently fall back to asserted triples.
        if (config.graphMode == GraphMode.ENTAILED || config.graphMode == GraphMode.BOTH) {
            p1.needInferred = true;
        }
        p1.needDl = config.policyCqs != null
                && config.policyCqs.stream().anyMatch(cq -> "dl".equalsIgnoreCase(cq.queryLang));
        if (config.stages.contains(CQS)) {
            // Project mode with a resolved policy CQ asset supplies policyCqs directly. Project mode
            // with the ontology-annotations convention leaves policyCqs null but MUST read only the
            // annotations store — never aggregate stray robot-dir/sidecar CQs sitting beside the
            // document (outside the policy's declared, project-root-confined assets). Legacy mode with
            // no policy keeps discovering across every convention.
            p1.cqs = config.policyCqs != null ? config.policyCqs
                    : config.projectMode ? loadAnnotationCqs(mm) : loadCqs(mm, p1.cqLoadSkipped);
            if (p1.cqs.stream().anyMatch(CompetencyQuestion::needsInferences)) {
                p1.needInferred = true;
            }
            if (p1.cqs.stream().anyMatch(cq -> "dl".equalsIgnoreCase(cq.queryLang))) {
                p1.needDl = true;
            }
        }
        if (config.stages.contains(REASONER) || p1.needInferred || p1.needDl || config.projectMode) {
            // A successful manager capture with no current factory is Protégé's None selection, not
            // a capture error: nothing is selected, so the stage skips. Every lookup/capture exception
            // is an error — a damaged live registry must never be reinterpreted as a deliberate None
            // selection based on its exception subtype.
            OWLReasonerManager reasonerManager = null;
            try {
                reasonerManager = mm.getOWLReasonerManager();
            } catch (RuntimeException e) {
                p1.reasonerCaptureError = e.getMessage() == null
                        ? e.getClass().getSimpleName() : e.getMessage();
            }
            if (reasonerManager == null && p1.reasonerCaptureError == null) {
                p1.reasonerCaptureError = "reasoner manager lookup returned null";
            }
            if (reasonerManager != null) {
                try {
                    p1.reasonerSpec = IsolatedReasonerSpec.capture(reasonerManager);
                    if (p1.selectedReasoner == null && p1.reasonerSpec != null) {
                        p1.selectedReasoner = p1.reasonerSpec.reasonerName();
                    }
                } catch (RuntimeException e) {
                    p1.reasonerCaptureError = e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage();
                }
            }
        }
        if (config.projectMode || config.captureImportReport) {
            // Capture the import-closure state in the SAME model-thread hop as the snapshot below, so a
            // concurrent edit cannot resolve a missing import between QC and a fail-closed import check.
            // A request-level lock_mode also needs this outside project mode; the missing-import list
            // stays a project-mode contract (no-policy gates do not fail closed on it).
            p1.importReport = ImportTools.analyze(mm.getActiveOntology());
            if (config.projectMode) {
                p1.missingImports = p1.importReport.missingImports;
            }
        }
        boolean needSnapshot = !config.stages.isEmpty();
        if (needSnapshot) {
            p1.validationSnapshot = IsolatedValidationSnapshot.capture(mm, config.policyPrefixes);
            p1.validationSnapshot = p1.validationSnapshot.withChanges(changes);
            p1.fingerprint = p1.validationSnapshot.fingerprint();
            p1.closureFingerprint = p1.validationSnapshot.closureFingerprint();
        } else {
            p1.fingerprint = OntologyFingerprints.compute(mm.getActiveOntology());
            p1.closureFingerprint = IsolatedValidationSnapshot.closureFingerprint(
                    mm.getActiveOntology().getImportsClosure());
        }
        return p1;
    }

    /** Validate every captured SWRL rule against the exact selected reasoner profile. */
    private static QcStageResult ruleValidationStage(Phase1 p1) {
        try {
            if (p1.validationSnapshot == null) {
                return QcStageResult.errored(RULES,
                        "SWRL validation has no coherent ontology snapshot.",
                        "rule_validation_snapshot_unavailable");
            }
            RuleValidationService.CapturedCorpus corpus = RuleValidationService.capture(
                    RuleValidationService.snapshot(p1.validationSnapshot.closure(), true));
            if (corpus.totalRules() == 0) {
                Map<String, Object> summary = new LinkedHashMap<>();
                summary.put("executed_rules", false);
                summary.put("parsed_every_atom", true);
                summary.put("compatible", true);
                summary.put("coverage_complete", true);
                summary.put("total_rules", 0);
                summary.put("reasoner_required", false);
                summary.put("snapshot_fingerprint", corpus.corpusFingerprint());
                return new QcStageResult(RULES, true, PASS, summary, null);
            }
            if (p1.reasonerCaptureError != null) {
                return QcStageResult.errored(RULES,
                        "SWRL rules cannot be validated because selected reasoner capture failed: "
                                + p1.reasonerCaptureError,
                        "rule_validation_reasoner_unavailable");
            }
            if (p1.reasonerSpec == null) {
                return QcStageResult.errored(RULES,
                        "SWRL rules require a selected reasoner capability profile.",
                        "rule_validation_reasoner_unavailable");
            }
            Map<String, Object> validation = RuleValidationService.validate(corpus,
                    new ReasonerCapabilityRegistry().report(
                            p1.reasonerSpec.capabilityIdentity()),
                    0, RuleValidationService.MAX_PAGE);
            return new QcStageResult(RULES, true,
                    Boolean.TRUE.equals(validation.get("compatible")) ? PASS : FAIL,
                    validation, null);
        } catch (RuleValidationService.BudgetExceededException exceeded) {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("error_code", "rule_validation_budget_exceeded");
            summary.put("budget", exceeded.budget());
            summary.put("maximum", exceeded.maximum());
            summary.put("observed", exceeded.observed());
            return QcStageResult.erroredWithDetails(RULES,
                    "rule_validation_budget_exceeded: " + exceeded.getMessage(), summary);
        } catch (RuntimeException | LinkageError failure) {
            return QcStageResult.errored(RULES,
                    "SWRL validation failed: " + (failure.getMessage() == null
                            ? failure.getClass().getSimpleName() : failure.getMessage()),
                    "rule_validation_failed");
        }
    }

    /**
     * Run logical validation and optional inferred materialization over the captured flattened closure.
     * No live reasoner state, ontology, import, renderer, or Undo history is touched after phase 1.
     */
    private static ReasoningOutcome runIsolatedReasoner(Phase1 p1, QcRunConfig config) {
        boolean stageRequested = config.stages.contains(REASONER);
        boolean reasoningNeeded = stageRequested || p1.needInferred || p1.needDl;
        if (!reasoningNeeded) {
            return new ReasoningOutcome(null, p1.validationSnapshot);
        }
        if (p1.reasonerCaptureError != null) {
            return reasoningUnavailable(p1, stageRequested,
                    "could not capture selected reasoner configuration: " + p1.reasonerCaptureError);
        }
        if (p1.reasonerSpec == null) {
            return reasoningUnavailable(p1, stageRequested, "no reasoner is selected in Protégé.");
        }
        if (config.projectMode && config.requiredReasoner != null
                && !reasonerMatches(config.requiredReasoner, p1.reasonerSpec, p1.selectedReasoner)) {
            return reasoningUnavailable(p1, stageRequested, "policy requires reasoner '"
                    + config.requiredReasoner + "' but '" + p1.reasonerSpec.reasonerName()
                    + "' is selected");
        }

        AtomicReference<OWLReasoner> running = new AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        FutureTask<ReasoningOutcome> task = new FutureTask<>(
                () -> computeIsolatedReasoner(p1, config, stageRequested, running, cancelled));
        Thread worker = new Thread(task, "protege-mcp-isolated-qc-reasoner");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(Math.max(config.timeout, 1), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // Signal cancellation BEFORE disposing: if the timeout fired while the worker was still
            // inside the reasoner factory (no reference yet), the flag makes it abandon the now-pointless
            // classification and dispose the freshly built reasoner instead of running it to completion.
            cancelled.set(true);
            task.cancel(true);
            stopPrivateReasoner(running);
            return reasoningUnavailable(p1, stageRequested, "isolated classification timed out after "
                    + config.timeout + " ms; no live state or result was applied");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            cancelled.set(true);
            task.cancel(true);
            stopPrivateReasoner(running);
            return reasoningUnavailable(p1, stageRequested,
                    "isolated classification was interrupted; no result was applied");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            return reasoningUnavailable(p1, stageRequested, "isolated classification failed: "
                    + (cause == null || cause.getMessage() == null
                            ? (cause == null ? e.getClass().getSimpleName()
                                    : cause.getClass().getSimpleName())
                            : cause.getMessage()));
        }
    }

    private static ReasoningOutcome computeIsolatedReasoner(Phase1 p1, QcRunConfig config,
            boolean stageRequested, AtomicReference<OWLReasoner> running,
            java.util.concurrent.atomic.AtomicBoolean cancelled) {
        OWLReasoner reasoner = null;
        IsolatedValidationSnapshot snapshot = p1.validationSnapshot;
        try {
            reasoner = p1.reasonerSpec.create(snapshot.queries().assertedOntology());
            running.set(reasoner);
            if (cancelled.get()) {
                // The caller already timed out/was interrupted while the factory was still building the
                // reasoner. Abandon classification now; the finally block (or the timeout path's
                // stopPrivateReasoner, whichever wins the CAS) disposes the reasoner exactly once.
                return reasoningUnavailable(p1, stageRequested,
                        "isolated classification was cancelled before it started");
            }
            boolean consistent = reasoner.isConsistent();
            int unsat = 0;
            Map<String, Object> unsatisfiable = Map.of("count", 0, "items", List.of());
            Set<String> unsatIris = null;
            if (consistent) {
                Set<org.semanticweb.owlapi.model.OWLClass> classes =
                        reasoner.getUnsatisfiableClasses().getEntitiesMinusBottom();
                unsat = classes.size();
                unsatisfiable = Tools.entityList(snapshot.modelManager(), classes, config.limit);
                // Capture the COMPLETE IRI set (the display list above is capped at config.limit) so
                // verified-apply attribution can diff full sets instead of a truncated window.
                unsatIris = new java.util.LinkedHashSet<>();
                for (org.semanticweb.owlapi.model.OWLClass cls : classes) {
                    unsatIris.add(cls.getIRI().toString());
                }
            }
            if (p1.needInferred) {
                snapshot = consistent
                        ? snapshot.withInferences(reasoner)
                        : snapshot.withInferenceError("The isolated ontology is inconsistent; inferred "
                                + "query data cannot be materialized soundly.");
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("status", "ISOLATED");
            summary.put("consistent", consistent);
            summary.put("unsatisfiable_count", unsat);
            summary.put("unsatisfiable_classes", unsatisfiable);
            summary.put("reasoner_configuration",
                    p1.reasonerSpec.metadata(reasoner));
            String swrl = ReasonerTools.swrlIgnoredWarning(snapshot.closure(),
                    p1.reasonerSpec.reasonerName(), p1.reasonerSpec.reasonerId());
            if (p1.needDl) {
                if (!consistent) {
                    snapshot = snapshot.withDlError("The isolated ontology is inconsistent; "
                            + "query_lang='dl' competency questions cannot execute soundly.");
                } else if (swrl != null) {
                    snapshot = snapshot.withDlError(swrl);
                } else {
                    snapshot = snapshot.withDlReasonerFactory(
                            p1.reasonerSpec.configuredFactory(), p1.reasonerSpec.reasonerName());
                }
            }
            if (swrl != null) {
                summary.put("warning", swrl);
                if (config.projectMode) {
                    return new ReasoningOutcome(QcStageResult.errored(REASONER, swrl), snapshot);
                }
            }
            QcStageResult stage = stageRequested
                    ? new QcStageResult(REASONER, true,
                            consistent && unsat == 0 ? PASS : FAIL, summary, null)
                    : null;
            if (stage != null && unsatIris != null) {
                stage.attributionUnsatIris = java.util.Set.copyOf(unsatIris);
            }
            return new ReasoningOutcome(stage, snapshot);
        } catch (RuntimeException e) {
            String message = "isolated classification failed: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            return reasoningUnavailable(p1, stageRequested, message);
        } finally {
            if (reasoner != null && running.compareAndSet(reasoner, null)) {
                dispose(reasoner);
            }
        }
    }

    /** Transfer timeout cleanup ownership away from the worker before interrupting/disposal. */
    private static void stopPrivateReasoner(AtomicReference<OWLReasoner> running) {
        OWLReasoner reasoner = running.getAndSet(null);
        if (reasoner == null) {
            return;
        }
        try {
            reasoner.interrupt();
        } catch (RuntimeException ignored) {
            // Continue to dispose: some third-party reasoners do not implement cooperative interruption.
        }
        dispose(reasoner);
    }

    private static void dispose(OWLReasoner reasoner) {
        try {
            reasoner.dispose();
        } catch (RuntimeException ignored) {
            // A broken third-party dispose must not hide the already-computed gate/timeout result.
        }
    }

    private static ReasoningOutcome reasoningUnavailable(Phase1 p1, boolean stageRequested,
            String reason) {
        IsolatedValidationSnapshot snapshot = p1.needInferred
                ? p1.validationSnapshot.withInferenceError(reason) : p1.validationSnapshot;
        if (p1.needDl) {
            snapshot = snapshot.withDlError(reason);
        }
        QcStageResult stage = stageRequested
                ? (p1.reasonerSpec == null && p1.reasonerCaptureError == null
                        ? QcStageResult.skipped(REASONER, reason)
                        : QcStageResult.errored(REASONER, reason))
                : null;
        return new ReasoningOutcome(stage, snapshot);
    }

    static boolean reasonerMatches(String required, IsolatedReasonerSpec spec,
            String selectedName) {
        List<ReasonerNames.Candidate> selection = new ArrayList<>();
        selection.add(new ReasonerNames.Candidate(spec.reasonerName(), spec.reasonerId()));
        if (selectedName != null) {
            selection.add(new ReasonerNames.Candidate(selectedName, null));
        }
        return !ReasonerNames.resolve(required, selection).candidates().isEmpty();
    }

    private record ReasoningOutcome(QcStageResult stage, IsolatedValidationSnapshot snapshot) { }

    static QcStageResult interoperabilityStage(IsolatedValidationSnapshot snapshot,
            QcInteroperabilityConfig interoperability) {
        if (interoperability == null) {
            return QcStageResult.skipped(INTEROPERABILITY,
                    "interoperability requires a validated project policy");
        }
        try {
            if (!RdfDatasetFingerprints.CANONICALIZATION_ALGORITHM.equals(
                    interoperability.canonicalizationAlgorithm)
                    || !RdfDatasetFingerprints.HASH_ALGORITHM.equals(interoperability.hashAlgorithm)
                    || !RdfDatasetFingerprints.SCOPE.equals(interoperability.scope)) {
                return QcStageResult.errored(INTEROPERABILITY,
                        "unsupported RDF dataset identity contract");
            }
            RdfDatasetFingerprint fingerprint = RdfDatasetFingerprints.compute(snapshot.active(),
                    snapshot.activeImportIris(), interoperability.timeoutMs);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("profile", interoperability.profile);
            summary.put("additional_profiles", interoperability.additionalProfiles);
            summary.put("ro_crate_format", interoperability.roCrateFormat);
            summary.put("manifest_path", interoperability.manifestPath);
            summary.put("root_artifact", interoperability.rootArtifact);
            summary.put("canonicalization_algorithm", fingerprint.canonicalizationAlgorithm());
            summary.put("hash_algorithm", fingerprint.hashAlgorithm());
            summary.put("scope", fingerprint.scope());
            summary.put("rdf_dataset_fingerprint", fingerprint.rdfDatasetFingerprint());
            summary.put("canonical_nquads_bytes", fingerprint.canonicalNQuadsBytes());
            return new QcStageResult(INTEROPERABILITY, true, PASS, summary, null);
        } catch (RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return QcStageResult.errored(INTEROPERABILITY,
                    "RDF dataset canonicalization failed: " + message);
        }
    }

    // ================================================================== stages

    static QcStageResult structuralStage(OWLModelManager mm) {
        return structuralStage(mm, Collections.emptySet(), Collections.emptyMap(), false);
    }

    static QcStageResult structuralStage(OWLModelManager mm, Set<String> disabled,
            Map<String, String> severityOverrides, boolean surfaceInfo) {
        OWLOntology active = mm.getActiveOntology();
        return structuralStage(StructuralQcService.evaluate(active, active.getImportsClosure(),
                disabled, severityOverrides, surfaceInfo));
    }

    static QcStageResult structuralStage(IsolatedValidationSnapshot snapshot, Set<String> disabled,
            Map<String, String> severityOverrides, boolean surfaceInfo) {
        return structuralStage(snapshot, disabled, severityOverrides, surfaceInfo,
                io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.PolicyHints.NONE);
    }

    static QcStageResult structuralStage(IsolatedValidationSnapshot snapshot, Set<String> disabled,
            Map<String, String> severityOverrides, boolean surfaceInfo,
            io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.PolicyHints policyHints) {
        return structuralStage(StructuralQcService.evaluate(snapshot.active(),
                snapshot.closure(), disabled, severityOverrides, surfaceInfo, policyHints));
    }

    private static QcStageResult structuralStage(StructuralQcService.Result shared) {
        QcStageExecution execution = shared.execution();
        QcStageResult stage = new QcStageResult(STRUCTURAL, true,
                execution.verdict().legacyVerdict(), execution.details(), null);
        stage.attributionIdentities = shared.gatingIdentities();
        return stage;
    }

    static QcStageResult governanceStage(IsolatedValidationSnapshot snapshot, Pattern iriPattern,
            List<String> requiredNamespaces, List<String> requiredAnnotations,
            boolean checkOwnership, int limit) {
        return governanceStage(snapshot, iriPattern, requiredNamespaces, requiredAnnotations,
                checkOwnership, PolicyGovernanceService.Rules.empty(), List.of(), limit);
    }

    static QcStageResult governanceStage(IsolatedValidationSnapshot snapshot, Pattern iriPattern,
            List<String> requiredNamespaces, List<String> requiredAnnotations,
            boolean checkOwnership, PolicyGovernanceService.Rules rules,
            List<Map<String, Object>> projectChecks, int limit) {
        return governanceStage(snapshot, iriPattern, requiredNamespaces, requiredAnnotations,
                checkOwnership, rules, projectChecks, Set.of(), limit);
    }

    static QcStageResult governanceStage(IsolatedValidationSnapshot snapshot, Pattern iriPattern,
            List<String> requiredNamespaces, List<String> requiredAnnotations,
            boolean checkOwnership, PolicyGovernanceService.Rules rules,
            List<Map<String, Object>> projectChecks, Set<String> evidencedExternalIris,
            int limit) {
        return governanceStage(GovernanceQcService.evaluate(snapshot.active(), snapshot.closure(),
                iriPattern, requiredNamespaces, requiredAnnotations, checkOwnership,
                rules, LocalDate.now(ZoneOffset.UTC), projectChecks, evidencedExternalIris,
                limit, new GovernancePresentation(snapshot.modelManager())));
    }

    private static QcStageResult governanceStage(GovernanceQcService.Result shared) {
        QcStageExecution execution = shared.execution();
        QcStageResult stage = new QcStageResult(GOVERNANCE, true,
                execution.verdict().legacyVerdict(), execution.details(), null);
        stage.attributionIdentities = shared.gatingIdentities();
        return stage;
    }

    private static QcStageResult profileStage(Phase1 p1, String profileName, int limit) {
        Profiles profile = GovernanceTools.profileFor(profileName);
        if (profile == null || p1.validationSnapshot == null) {
            return QcStageResult.skipped(PROFILE, "profile check skipped (owl_profile=" + profileName + ").");
        }
        Set<String> profileIdentities = new LinkedHashSet<>();
        Map<String, Object> check = GovernanceTools.profileCheck(profile, profileName,
                p1.validationSnapshot.queries().assertedOntology(),
                p1.validationSnapshot.active().getAxioms(),
                p1.validationSnapshot.active().getAnnotations(), limit, profileIdentities);
        // Gate on OWNED conformance: a module that merely imports a non-DL upstream (e.g. BFO) must not fail
        // this stage — only its OWN axioms leaving the profile should. Imported violations are context only.
        boolean ownedInProfile = Boolean.TRUE.equals(check.get("owned_in_profile"));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("profile", profileName);
        summary.put("in_profile", check.get("in_profile"));
        summary.put("owned_in_profile", ownedInProfile);
        summary.put("violations", check.get("count"));
        summary.put("identity_digest", check.get("identity_digest"));
        if (check.get("imported_violations") != null) {
            summary.put("imported_violations", check.get("imported_violations"));
        }
        QcStageResult stage = new QcStageResult(PROFILE, true, ownedInProfile ? PASS : FAIL, summary, null);
        stage.attributionIdentities = Set.copyOf(profileIdentities);
        return stage;
    }

    static QcStageResult invariantsStage(SuiteSnapshot snap, List<InvariantQcService.Invariant> invariants,
            int limit, long timeout) {
        InvariantQcService.Result shared = InvariantQcService.evaluate(snap.shared(),
                invariants, limit, timeout);
        QcStageExecution execution = shared.execution();
        if (!execution.verdict().ran()) {
            return QcStageResult.skipped(INVARIANTS, execution.message());
        }
        QcStageResult stage = new QcStageResult(INVARIANTS, execution.verdict().ran(),
                execution.verdict().legacyVerdict(), execution.details(), execution.message());
        stage.attributionIdentities = shared.gatingIdentities();
        return stage;
    }

    static QcStageResult cqsStage(SuiteSnapshot snap, List<CompetencyQuestion> cqs, int limit,
            long timeout) {
        return cqsStage(snap, cqs, limit, timeout, GraphMode.AUTO, "release");
    }

    static QcStageResult cqsStage(SuiteSnapshot snap, List<CompetencyQuestion> cqs, int limit,
            long timeout, GraphMode graphMode, String cqTier) {
        CompetencyQuestionService.Result shared = CompetencyQuestionService.evaluate(snap.shared(),
                cqs == null ? null : cqs.stream().map(CqRunner::shared).toList(),
                limit, timeout, graphMode, cqTier);
        QcStageExecution execution = shared.execution();
        if (!execution.verdict().ran()) {
            return QcStageResult.skipped(CQS, execution.message());
        }
        QcStageResult stage = new QcStageResult(CQS, true,
                execution.verdict().legacyVerdict(), execution.details(), execution.message());
        stage.attributionIdentities = shared.gatingIdentities();
        return stage;
    }

    /**
     * The complete per-row identity strings of the FAILED result rows (a CQ that did not pass, an
     * invariant that was violated or errored), with volatile execution timing removed — exactly the
     * strings {@code resultIdentityDigest} folds into the public digest, now also published through
     * the {@code QcStageResult.attributionIdentities} side channel (ADR 0004 decision 3).
     */
    static List<String> resultIdentities(Object value, String verdictKey) {
        return InvariantQcService.resultIdentities(value, verdictKey);
    }

    static int countCqErrors(Object questions) {
        return CompetencyQuestionService.countErrors(questions);
    }

    static int countInferenceCaveats(Object questions) {
        return InvariantQcService.countInferenceCaveats(questions);
    }

    private static List<CompetencyQuestion> loadCqs(OWLModelManager mm, List<String> skipped) {
        CqContext c = CqContext.of(mm);
        List<CompetencyQuestion> out = new ArrayList<>();
        for (CqStore store : CqStores.all()) {
            if (store.detect(c)) {
                CqStore.LoadResult loaded = store.load(c);
                out.addAll(loaded.ok);
                for (CqStore.LoadWarning warning : loaded.skipped) {
                    skipped.add(warning.source + ": " + warning.reason);
                }
            }
        }
        return out;
    }

    /**
     * Legacy discovery used to drop unreadable/invalid CQs silently and judge the stage over the
     * survivors. Surface them in the stage summary and never leave a clean pass behind them.
     */
    static QcStageResult withCqLoadWarnings(QcStageResult stage, List<String> skipped) {
        if (skipped == null || skipped.isEmpty() || !stage.ran) {
            return stage;
        }
        Map<String, Object> summary = new java.util.LinkedHashMap<>(
                stage.summary == null ? Map.of() : stage.summary);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String entry : skipped) {
            int split = entry.indexOf(": ");
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("source", split < 0 ? entry : entry.substring(0, split));
            row.put("reason", split < 0 ? "" : entry.substring(split + 2));
            rows.add(row);
        }
        summary.put("skipped", rows);
        String message = skipped.size() + " competency question(s) could not be loaded and were not run: "
                + String.join("; ", skipped);
        QcStageResult adjusted = new QcStageResult(stage.stage, true,
                "pass".equals(stage.verdict) ? "warn" : stage.verdict, summary,
                stage.reason == null || stage.reason.isBlank() ? message : stage.reason + " " + message);
        adjusted.attributionIdentities = stage.attributionIdentities;
        adjusted.attributionUnsatIris = stage.attributionUnsatIris;
        return adjusted;
    }

    /** Project-mode ontology-annotations convention: load only the in-ontology annotation CQ store. */
    static List<CompetencyQuestion> loadAnnotationCqs(OWLModelManager mm) {
        CqContext c = CqContext.of(mm);
        CqStore store = CqStores.byId(Cq.CONV_ANNOTATIONS);
        if (!store.detect(c)) {
            return new ArrayList<>();
        }
        CqStore.LoadResult loaded = store.load(c);
        if (!loaded.skipped.isEmpty()) {
            List<String> errors = loaded.skipped.stream()
                    .map(warning -> warning.source + ": " + warning.reason).toList();
            throw new ToolArgException("Ontology-annotation competency questions contain unreadable "
                    + "entries: " + String.join("; ", errors));
        }
        Set<String> ids = new LinkedHashSet<>();
        for (CompetencyQuestion cq : loaded.ok) {
            if (!ids.add(cq.id)) {
                throw new ToolArgException("Duplicate ontology-annotation competency-question id: "
                        + cq.id);
            }
        }
        return new ArrayList<>(loaded.ok);
    }

    /** Validate the captured data snapshot against the supplied SHACL shapes (graceful when none). */
    /**
     * The SHACL stage over the graph the effective graph mode asks for. ENTAILED validates the inferred
     * graph, BOTH validates the asserted and the inferred graph and merges the outcome (the headless
     * engine does the same). When inferences are required but unavailable, a project-mode gate errors
     * rather than silently validating asserted data while still reporting the requested mode.
     */
    private static QcStageResult shaclOverGraphMode(QcRunConfig config, Phase1 p1, int rowLimit) {
        var queries = p1.validationSnapshot.queries();
        GraphMode mode = config.graphMode;
        boolean wantsInferred = mode == GraphMode.ENTAILED || mode == GraphMode.BOTH;
        boolean inferred = queries.inferredAvailable();
        if (wantsInferred && !inferred && config.projectMode) {
            return QcStageResult.errored(SHACL, "graph_mode=" + mode.name().toLowerCase(java.util.Locale.ROOT)
                    + " requires inferred data, but none is available (select a reasoner and make sure it "
                    + "classifies); SHACL was not run over the asserted triples instead.");
        }
        java.util.function.Function<byte[], QcStageResult> run = data -> config.shaclPaths.isEmpty()
                ? shaclStage(hasText(config.shaclShapes, config.shaclShapesPath) ? data : null,
                        config.shaclShapes, config.shaclShapesPath, rowLimit, config.timeout)
                : shaclStage(data, config.shaclPaths, rowLimit, config.timeout);
        if (mode == GraphMode.ENTAILED && inferred) {
            return run.apply(queries.inferredTurtle());
        }
        if (mode == GraphMode.BOTH && inferred) {
            QcStageResult asserted = run.apply(p1.validationSnapshot.assertedTurtle());
            QcStageResult entailed = run.apply(queries.inferredTurtle());
            if (!asserted.ran || asserted.executionError) return asserted;
            if (!entailed.ran || entailed.executionError) return entailed;
            Map<String, Object> merged = new LinkedHashMap<>(
                    entailed.summary == null ? Map.of() : entailed.summary);
            merged.put("graph_mode", "both");
            merged.put("asserted_violation_count", num(asserted.summary == null
                    ? null : asserted.summary.get("violations")));
            merged.put("entailed_violation_count", num(entailed.summary == null
                    ? null : entailed.summary.get("violations")));
            String verdict = FAIL.equals(asserted.verdict) || FAIL.equals(entailed.verdict) ? FAIL
                    : (WARN.equals(asserted.verdict) || WARN.equals(entailed.verdict) ? WARN : PASS);
            QcStageResult stage = new QcStageResult(SHACL, true, verdict, merged, null);
            Set<String> identities = new LinkedHashSet<>();
            if (asserted.attributionIdentities != null) identities.addAll(asserted.attributionIdentities);
            if (entailed.attributionIdentities != null) identities.addAll(entailed.attributionIdentities);
            stage.attributionIdentities = identities;
            return stage;
        }
        return run.apply(p1.validationSnapshot.assertedTurtle());
    }

    static QcStageResult shaclStage(byte[] dataTurtle, String shapesText, String shapesPath,
            int limit, long timeout) {
        return adaptShacl(ShaclValidationService.evaluate(dataTurtle, shapesText, shapesPath,
                limit, timeout));
    }

    /** Strict project stage over the union of every policy-referenced shapes file. */
    static QcStageResult shaclStage(byte[] dataTurtle, List<Path> shapesPaths, int limit, long timeout) {
        return adaptShacl(ShaclValidationService.evaluatePolicy(
                dataTurtle, shapesPaths, limit, timeout));
    }

    private static QcStageResult adaptShacl(ShaclValidationService.Result shared) {
        QcStageExecution execution = shared.execution();
        if (!execution.verdict().ran()) {
            return QcStageResult.skipped(SHACL, execution.message());
        }
        if (execution.verdict().executionError()) {
            return QcStageResult.errored(SHACL, execution.message());
        }
        QcStageResult stage = new QcStageResult(SHACL, true,
                execution.verdict().legacyVerdict(), execution.details(), null);
        stage.attributionIdentities = shared.gatingIdentities();
        return stage;
    }

    private static boolean hasText(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return true;
        }
        return false;
    }

    private static int num(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

}
