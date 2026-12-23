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
import io.github.hakjuoh.protege_mcp.core.qc.EncryptedEntailmentCache;
import io.github.hakjuoh.protege_mcp.core.qc.EntailmentCacheConfig;
import io.github.hakjuoh.protege_mcp.core.qc.EntailmentCacheException;
import io.github.hakjuoh.protege_mcp.core.qc.EntailmentCacheKeyProvider;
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
            List<NormalizedChange> changes, String importLockDigest, String policyDigest) {
        QcSuiteStageExecutor.Phase1 p1 = ctx.access().compute(mm -> {
            QcSuiteStageExecutor.Phase1 captured =
                    QcSuiteStageExecutor.capturePhase1(mm, config, changes);
            OntologyFingerprint liveBaseline = OntologyFingerprints.compute(mm.getActiveOntology());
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
            } catch (IOException e) {
                cacheError = e instanceof EntailmentCacheException ece
                        ? ece.code() + ": " + ece.getMessage() : e.getMessage();
            }
        }
        QcSuiteStageExecutor.ReasoningOutcome reasoning;
        if (cacheError != null) {
            reasoning = new QcSuiteStageExecutor.ReasoningOutcome(
                    QcStageResult.errored(QcSuiteStageExecutor.REASONER, cacheError),
                    p1.validationSnapshot);
        } else if (cacheHit && !p1.needDl) {
            Map<String, Object> cachedDetails = new LinkedHashMap<>();
            cachedDetails.put("consistent", true);
            cachedDetails.put("cache_hit", true);
            reasoning = new QcSuiteStageExecutor.ReasoningOutcome(
                    config.stages.contains(QcSuiteStageExecutor.REASONER)
                            ? new QcStageResult(QcSuiteStageExecutor.REASONER, true,
                                    QcSuiteTools.PASS, cachedDetails, null)
                            : null,
                    p1.validationSnapshot);
        } else {
            reasoning = QcSuiteStageExecutor.runIsolatedReasoner(p1, config);
            p1.validationSnapshot = reasoning.snapshot();
            if (cache.isEnabled() && cacheKey != null && needInferred
                    && p1.validationSnapshot != null
                    && p1.validationSnapshot.queries().inferredAvailable()
                    && (reasoning.stage() == null || QcSuiteTools.PASS.equals(reasoning.stage().verdict))) {
                try {
                    cache.put(cacheKey, p1.validationSnapshot.queries().inferredTurtle());
                } catch (IOException e) {
                    String err = e instanceof EntailmentCacheException ece
                            ? ece.code() + ": " + ece.getMessage() : e.getMessage();
                    reasoning = new QcSuiteStageExecutor.ReasoningOutcome(
                            QcStageResult.errored(QcSuiteStageExecutor.REASONER, err),
                            p1.validationSnapshot);
                }
            }
        }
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
                    config.policyGovernance, projectChecks, config.evidencedExternalIris,
                    config.limit));
        }
        if (config.stages.contains(QcSuiteStageExecutor.STRUCTURAL)) {
            results.add(QcSuiteStageExecutor.structuralStage(p1.validationSnapshot,
                    config.disabledStructural, config.structuralSeverity, config.projectMode,
                    PolicyGovernanceConfig.policyHints(config.policy)));
        }
        int rowLimit = Math.max(config.limit, 1000);
        if (config.stages.contains(QcSuiteStageExecutor.INVARIANTS)) {
            QcStageResult invariantsResult = QcSuiteStageExecutor.invariantsStage(
                    p1.validationSnapshot.queries(), config.invariants, rowLimit, config.timeout);
            if (config.projectMode && invariantsResult.summary != null
                    && (QcSuiteStageExecutor.num(invariantsResult.summary.get("errors")) > 0
                            || QcSuiteStageExecutor.num(invariantsResult.summary.get("inference_caveats")) > 0)) {
                invariantsResult = QcStageResult.errored(QcSuiteStageExecutor.INVARIANTS,
                        "one or more required invariants could not execute with complete inferred data");
            }
            results.add(invariantsResult);
        }
        if (config.stages.contains(QcSuiteStageExecutor.CQS)) {
            QcStageResult cqResult = QcSuiteStageExecutor.cqsStage(
                    p1.validationSnapshot.queries(), p1.cqs, rowLimit,
                    config.timeout, config.graphMode, config.cqTier);
            if (config.projectMode && cqResult.summary != null
                    && (QcSuiteStageExecutor.num(cqResult.summary.get("errors")) > 0
                            || QcSuiteStageExecutor.num(cqResult.summary.get("inference_caveats")) > 0)) {
                cqResult = QcStageResult.errored(QcSuiteStageExecutor.CQS,
                        "one or more required competency questions could not execute with their requested data");
            }
            results.add(QcSuiteStageExecutor.withCqLoadWarnings(cqResult, p1.cqLoadSkipped));
        }
        if (config.stages.contains(QcSuiteStageExecutor.SHACL)) {
            results.add(QcSuiteStageExecutor.shaclOverGraphMode(config, p1, rowLimit));
        }
        if (config.stages.contains(QcSuiteStageExecutor.PROVIDER_EVIDENCE)) {
            results.add(QcStageResult.errored(QcSuiteStageExecutor.PROVIDER_EVIDENCE,
                    "provider_evidence_unavailable: the provider executor is not available on this "
                            + "execution surface", "provider_evidence_unavailable"));
        }
        if (config.stages.contains(QcSuiteStageExecutor.TEST_SUITES)) {
            if (config.policy == null) {
                results.add(QcStageResult.errored(QcSuiteStageExecutor.TEST_SUITES,
                        "test_suites requires a valid project policy"));
            } else {
                QcStageExecution testExec = TestSuiteService.evaluate(
                        config.policy, p1.validationSnapshot.closure(),
                        p1.reasonerSpec == null ? null : p1.reasonerSpec.configuredFactory(),
                        null, config.graphMode, config.timeout, rowLimit, 1);
                results.add(testExec.verdict().executionError()
                        ? QcStageResult.errored(QcSuiteStageExecutor.TEST_SUITES, testExec.message())
                        : new QcStageResult(QcSuiteStageExecutor.TEST_SUITES, testExec.verdict().ran(),
                                testExec.verdict().legacyVerdict(), testExec.details(),
                                testExec.message()));
            }
        }
        if (config.stages.contains(QcSuiteStageExecutor.CONFLICT_SUITES)) {
            if (config.policy == null || p1.reasonerSpec == null) {
                results.add(QcStageResult.errored(QcSuiteStageExecutor.CONFLICT_SUITES,
                        "conflict_suites requires a valid project policy and selected reasoner"));
            } else {
                QcStageExecution conflictExec = ConflictSuiteService.evaluate(
                        config.policy, p1.validationSnapshot.closure(),
                        p1.reasonerSpec.configuredFactory(), null, config.timeout, rowLimit);
                results.add(conflictExec.verdict().executionError()
                        ? QcStageResult.errored(QcSuiteStageExecutor.CONFLICT_SUITES, conflictExec.message())
                        : new QcStageResult(QcSuiteStageExecutor.CONFLICT_SUITES, conflictExec.verdict().ran(),
                                conflictExec.verdict().legacyVerdict(), conflictExec.details(),
                                conflictExec.message()));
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
}
