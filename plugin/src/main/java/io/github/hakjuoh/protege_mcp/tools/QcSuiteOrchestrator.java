package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprint;
import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.core.qc.ConflictSuiteService;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.ModuleGovernanceService;
import io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageExecution;
import io.github.hakjuoh.protege_mcp.core.qc.TestSuiteService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Collaborator orchestrating detached QC capture, entailment-cache coordination, and pipeline execution. */
final class QcSuiteOrchestrator {

    private QcSuiteOrchestrator() {
    }

    static CallToolResult runSuite(ToolContext ctx, Map<String, Object> a,
            DirectAccessPolicy.Rules rules) {
        if (Tools.optString(a, "policy_path") != null) {
            return ProjectQcTools.run(ctx, a, false, rules);
        }
        QcRunConfig config = QcRunConfig.legacy(a);
        QcSuiteExecution execution = QcSuiteTools.execute(ctx, config);
        boolean strictMissing = Tools.optBool(a, "error_on_missing_required", false);
        if (strictMissing || !config.requiredStages.isEmpty()) {
            Set<String> required = legacyRequiredStages(config, strictMissing);
            return Tools.ok(QcGate.strictResult(execution, required, config.failOn,
                    null, null, false));
        }
        return QcGate.aggregate(execution.results, config.failOn);
    }

    static Set<String> legacyRequiredStages(QcRunConfig config, boolean strictMissing) {
        return config.requiredStages.isEmpty() && strictMissing
                ? config.stages : config.requiredStages;
    }

    static QcSuiteTools.CapturedExecution capture(
            ToolContext ctx, QcRunConfig config, List<NormalizedChange> changes) {
        QcSuiteStageExecutor.Phase1 p1 = ctx.access().compute(
                mm -> QcSuiteStageExecutor.capturePhase1(mm, config, changes));
        return wrapCapture(p1, config);
    }

    static QcSuiteTools.CapturedExecution capture(ToolContext ctx, QcRunConfig config,
            List<NormalizedChange> changes, String policyDigest) {
        QcSuiteStageExecutor.Phase1 p1 = ctx.access().compute(mm -> {
            QcSuiteStageExecutor.Phase1 captured =
                    QcSuiteStageExecutor.capturePhase1(mm, config, changes);
            OntologyFingerprint liveBaseline = OntologyFingerprints.compute(mm.getActiveOntology());
            captured.modelRevision = ctx.revisions().current(
                    mm, policyDigest).revision();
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
        return wrapCapture(p1, config);
    }

    private static QcSuiteTools.CapturedExecution wrapCapture(
            QcSuiteStageExecutor.Phase1 p1, QcRunConfig config) {
        String preconditionError = null;
        if (config.projectMode && config.requiredOntologyIri != null
                && !config.requiredOntologyIri.equals(p1.activeOntologyIri)) {
            preconditionError = "active ontology does not match project policy: expected '"
                    + config.requiredOntologyIri + "', found '" + p1.activeOntologyIri + "'";
        }
        return new QcSuiteTools.CapturedExecution(p1, config, preconditionError);
    }

    static QcSuiteExecution execute(QcSuiteTools.CapturedExecution captured) {
        QcSuiteStageExecutor.Phase1 p1 = captured.phase1();
        QcRunConfig config = captured.config();
        QcSuiteStageExecutor.ReasoningOutcome reasoning = QcSuiteStageExecutor.runIsolatedReasoner(p1, config);
        p1.validationSnapshot = reasoning.snapshot();
        List<QcStageResult> results = new ArrayList<>();
        if (config.stages.contains(QcSuiteStageExecutor.INTEROPERABILITY)) {
            results.add(QcSuiteStageExecutor.interoperabilityStage(
                    p1.validationSnapshot, config.interoperability));
        }
        if (reasoning.stage() != null) {
            results.add(reasoning.stage());
        }
        if (config.stages.contains(QcSuiteStageExecutor.PROFILE)) {
            results.add(QcSuiteStageExecutor.profileStage(p1, config.profileName, config.limit));
        }
        if (config.stages.contains(QcSuiteStageExecutor.GOVERNANCE)) {
            List<Map<String, Object>> projectChecks = new ArrayList<>(config.projectGovernanceChecks);
            if (config.projectMode && p1.importReport != null) {
                projectChecks.addAll(ModuleGovernanceService.importChecks(
                        p1.importReport.cycles, p1.importReport.conflicts, config.limit));
            }
            results.add(QcSuiteStageExecutor.governanceStage(p1.validationSnapshot, config.iriPattern,
                    config.requiredNamespaces, config.requiredAnnotations, config.checkOwnership,
                    config.policyGovernance, projectChecks, config.limit));
        }
        if (config.stages.contains(QcSuiteStageExecutor.STRUCTURAL)) {
            results.add(QcSuiteStageExecutor.structuralStage(p1.validationSnapshot,
                    config.disabledStructural, config.structuralSeverity, config.projectMode,
                    PolicyGovernanceConfig.policyHints(config.policy),
                    config.includeQualitySmells));
        }
        int rowLimit = Math.max(config.limit, 1000);
        List<String> parallelCandidates = List.of(
                QcSuiteStageExecutor.INVARIANTS,
                QcSuiteStageExecutor.CQS,
                QcSuiteStageExecutor.SHACL,
                QcSuiteStageExecutor.TEST_SUITES,
                QcSuiteStageExecutor.CONFLICT_SUITES);
        List<String> enabledParallelStages = new ArrayList<>();
        for (String stage : parallelCandidates) {
            if (config.stages.contains(stage)) {
                enabledParallelStages.add(stage);
            }
        }
        int requestedWorkers = io.github.hakjuoh.protege_mcp.core.qc.SuiteExecutionSupport
                .boundWorkers(config.parallel);
        boolean runStagesInParallel = requestedWorkers > 1 && enabledParallelStages.size() > 1;
        if (runStagesInParallel && p1.validationSnapshot != null) {
            p1.validationSnapshot = p1.validationSnapshot.withMaterializedTurtle();
        }
        final List<org.semanticweb.owlapi.model.OWLAxiom> snapshottedBaseAxioms =
                (config.stages.contains(QcSuiteStageExecutor.TEST_SUITES)
                        || config.stages.contains(QcSuiteStageExecutor.CONFLICT_SUITES))
                        && p1.validationSnapshot != null
                        ? io.github.hakjuoh.protege_mcp.core.qc.SuiteExecutionSupport
                                .snapshotAxioms(p1.validationSnapshot.closure())
                        : List.of();
        int nestedSuiteParallel = runStagesInParallel
                ? Math.max(1, requestedWorkers / Math.max(1, enabledParallelStages.size()))
                : requestedWorkers;

        Map<String, QcStageResult> parallelResultsByStage = new LinkedHashMap<>();
        if (runStagesInParallel) {
            List<java.util.concurrent.Callable<QcStageResult>> tasks =
                    new ArrayList<>(enabledParallelStages.size());
            for (String stage : enabledParallelStages) {
                tasks.add(() -> runIndependentStage(stage, p1, config, rowLimit,
                        snapshottedBaseAxioms, nestedSuiteParallel));
            }
            List<QcStageResult> computed = io.github.hakjuoh.protege_mcp.core.qc.SuiteExecutionSupport
                    .runParallelTasks(tasks, requestedWorkers, "protege-mcp-live-qc-stage-worker",
                            error -> QcStageResult.errored("parallel_stage",
                                    error.getMessage() == null
                                            ? error.getClass().getSimpleName()
                                            : error.getMessage()));
            for (int i = 0; i < enabledParallelStages.size(); i++) {
                String stageName = enabledParallelStages.get(i);
                QcStageResult stageResult = computed.get(i);
                if (!stageName.equals(stageResult.stage)) {
                    stageResult = QcStageResult.errored(stageName, stageResult.reason);
                }
                parallelResultsByStage.put(stageName, stageResult);
            }
        }

        for (String stage : List.of(
                QcSuiteStageExecutor.INVARIANTS,
                QcSuiteStageExecutor.CQS,
                QcSuiteStageExecutor.SHACL,
                QcSuiteStageExecutor.PROVIDER_EVIDENCE,
                QcSuiteStageExecutor.TEST_SUITES,
                QcSuiteStageExecutor.CONFLICT_SUITES)) {
            if (!config.stages.contains(stage)) {
                continue;
            }
            if (QcSuiteStageExecutor.PROVIDER_EVIDENCE.equals(stage)) {
                results.add(QcStageResult.errored(QcSuiteStageExecutor.PROVIDER_EVIDENCE,
                        "provider_evidence_unavailable: the provider executor is not available on this "
                                + "execution surface", "provider_evidence_unavailable"));
                continue;
            }
            if (parallelResultsByStage.containsKey(stage)) {
                results.add(parallelResultsByStage.get(stage));
            } else {
                results.add(runIndependentStage(stage, p1, config, rowLimit,
                        snapshottedBaseAxioms, nestedSuiteParallel));
            }
        }
        if (config.projectMode) {
            results.add(QcSuiteStageExecutor.ruleValidationStage(p1));
        }
        List<String> isolatedStages = results.stream()
                .filter(result -> result.ran && !result.executionError)
                .map(result -> result.stage).toList();
        return new QcSuiteExecution(results, p1.fingerprint, true,
                p1.selectedReasoner, captured.preconditionError(),
                p1.validationSnapshot == null ? "none" : "isolated", isolatedStages,
                p1.validationSnapshot != null || config.stages.isEmpty(), p1.closureFingerprint,
                p1.missingImports, p1.importReport);
    }

    private static QcStageResult runIndependentStage(String stage, QcSuiteStageExecutor.Phase1 p1,
            QcRunConfig config, int rowLimit,
            List<org.semanticweb.owlapi.model.OWLAxiom> baseAxioms, int nestedSuiteParallel) {
        return switch (stage) {
            case QcSuiteStageExecutor.INVARIANTS -> {
                QcStageResult invariantsResult = QcSuiteStageExecutor.invariantsStage(
                        p1.validationSnapshot.queries(), config.invariants, rowLimit, config.timeout);
                if (config.projectMode && invariantsResult.summary != null
                        && (QcSuiteStageExecutor.num(invariantsResult.summary.get("errors")) > 0
                                || QcSuiteStageExecutor.num(invariantsResult.summary.get("inference_caveats")) > 0)) {
                    invariantsResult = QcStageResult.errored(QcSuiteStageExecutor.INVARIANTS,
                            "one or more required invariants could not execute with complete inferred data");
                }
                yield invariantsResult;
            }
            case QcSuiteStageExecutor.CQS -> {
                QcStageResult cqResult = QcSuiteStageExecutor.cqsStage(
                        p1.validationSnapshot.queries(), p1.cqs, rowLimit,
                        config.timeout, config.graphMode, config.cqTier);
                if (config.projectMode && cqResult.summary != null
                        && (QcSuiteStageExecutor.num(cqResult.summary.get("errors")) > 0
                                || QcSuiteStageExecutor.num(cqResult.summary.get("inference_caveats")) > 0)) {
                    cqResult = QcStageResult.errored(QcSuiteStageExecutor.CQS,
                            "one or more required competency questions could not execute with their requested data");
                }
                yield QcSuiteStageExecutor.withCqLoadWarnings(cqResult, p1.cqLoadSkipped);
            }
            case QcSuiteStageExecutor.SHACL ->
                    QcSuiteStageExecutor.shaclOverGraphMode(config, p1, rowLimit);
            case QcSuiteStageExecutor.TEST_SUITES -> {
                if (config.policy == null) {
                    yield QcStageResult.errored(QcSuiteStageExecutor.TEST_SUITES,
                            "test_suites requires a valid project policy");
                }
                QcStageExecution testExec = TestSuiteService.evaluateWithAxioms(
                        config.policy, baseAxioms,
                        p1.reasonerSpec == null ? null : p1.reasonerSpec.configuredFactory(),
                        null, config.graphMode, config.timeout, rowLimit, nestedSuiteParallel, null);
                yield testExec.verdict().executionError()
                        ? QcStageResult.errored(QcSuiteStageExecutor.TEST_SUITES, testExec.message())
                        : new QcStageResult(QcSuiteStageExecutor.TEST_SUITES, testExec.verdict().ran(),
                                testExec.verdict().legacyVerdict(), testExec.details(),
                                testExec.message());
            }
            case QcSuiteStageExecutor.CONFLICT_SUITES -> {
                if (config.policy == null || p1.reasonerSpec == null) {
                    yield QcStageResult.errored(QcSuiteStageExecutor.CONFLICT_SUITES,
                            "conflict_suites requires a valid project policy and selected reasoner");
                }
                QcStageExecution conflictExec = ConflictSuiteService.evaluateWithAxioms(
                        config.policy, baseAxioms,
                        p1.reasonerSpec.configuredFactory(), null, config.timeout, rowLimit,
                        nestedSuiteParallel, null);
                yield conflictExec.verdict().executionError()
                        ? QcStageResult.errored(QcSuiteStageExecutor.CONFLICT_SUITES, conflictExec.message())
                        : new QcStageResult(QcSuiteStageExecutor.CONFLICT_SUITES, conflictExec.verdict().ran(),
                                conflictExec.verdict().legacyVerdict(), conflictExec.details(),
                                conflictExec.message());
            }
            default -> throw new IllegalStateException("Unsupported independent QC stage: " + stage);
        };
    }
}
