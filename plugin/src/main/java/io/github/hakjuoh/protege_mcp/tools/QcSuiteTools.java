package io.github.hakjuoh.protege_mcp.tools;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.protege.editor.owl.model.OWLModelManager;

import io.github.hakjuoh.protege_mcp.contracts.ModelRevision;
import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprint;
import io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionService;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.InvariantQcService;
import io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceService;

/**
 * Umbrella QC gate ({@code run_qc_suite}) composing isolated reasoning, OWL 2 profile conformance,
 * governance, structural checks, invariants, competency questions, SHACL, test suites, conflict
 * suites, and SWRL rule validation into a single {@code gate}.
 */
public final class QcSuiteTools {

    private QcSuiteTools() {
    }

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
                    return QcSuiteOrchestrator.runSuite(ctx, arguments, rules);
                });
    }

    /** Immutable ownership wrapper for one detached phase-one QC capture. */
    static final class CapturedExecution {
        private final QcSuiteStageExecutor.Phase1 phase1;
        private final QcRunConfig config;
        private final String preconditionError;

        CapturedExecution(QcSuiteStageExecutor.Phase1 phase1, QcRunConfig config,
                String preconditionError) {
            this.phase1 = phase1;
            this.config = config;
            this.preconditionError = preconditionError;
        }

        QcSuiteStageExecutor.Phase1 phase1() {
            return phase1;
        }

        QcRunConfig config() {
            return config;
        }

        String preconditionError() {
            return preconditionError;
        }

        OntologyFingerprint fingerprint() {
            return phase1.fingerprint;
        }

        String closureFingerprint() {
            return phase1.closureFingerprint;
        }

        IsolatedReasonerSpec reasonerSpec() {
            return phase1.reasonerSpec;
        }

        boolean reasoningRequired() {
            return config.stages.contains(QcSuiteStageExecutor.REASONER)
                    || phase1.needInferred || phase1.needDl;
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

    // ------------------------------------------------------------------ Delegating seams

    static Set<String> legacyRequiredStages(QcRunConfig config, boolean strictMissing) {
        return QcSuiteOrchestrator.legacyRequiredStages(config, strictMissing);
    }

    static QcSuiteExecution execute(ToolContext ctx, QcRunConfig config) {
        return execute(ctx, config, Collections.emptyList());
    }

    static QcSuiteExecution execute(ToolContext ctx, QcRunConfig config,
            List<NormalizedChange> changes) {
        return execute(capture(ctx, config, changes));
    }

    static CapturedExecution capture(ToolContext ctx, QcRunConfig config,
            List<NormalizedChange> changes) {
        return QcSuiteOrchestrator.capture(ctx, config, changes);
    }

    static CapturedExecution capture(ToolContext ctx, QcRunConfig config,
            List<NormalizedChange> changes, String importLockDigest, String policyDigest) {
        return QcSuiteOrchestrator.capture(ctx, config, changes, importLockDigest, policyDigest);
    }

    static QcSuiteExecution execute(CapturedExecution captured) {
        return QcSuiteOrchestrator.execute(captured);
    }

    static void discard(CapturedExecution captured) {
        if (captured != null) {
            QcSuiteStageExecutor.discardSnapshot(captured.phase1());
        }
    }

    static boolean reasonerMatches(String required, IsolatedReasonerSpec spec, String selectedName) {
        return QcSuiteStageExecutor.reasonerMatches(required, spec, selectedName);
    }

    static QcStageResult interoperabilityStage(IsolatedValidationSnapshot snapshot,
            QcInteroperabilityConfig interoperability) {
        return QcSuiteStageExecutor.interoperabilityStage(snapshot, interoperability);
    }

    static QcStageResult structuralStage(OWLModelManager mm) {
        return structuralStage(mm, Collections.emptySet(), Collections.emptyMap(), false);
    }

    static QcStageResult structuralStage(OWLModelManager mm, Set<String> disabled,
            Map<String, String> severityOverrides, boolean surfaceInfo) {
        return QcSuiteStageExecutor.structuralStage(mm, disabled, severityOverrides, surfaceInfo);
    }

    static QcStageResult structuralStage(IsolatedValidationSnapshot snapshot, Set<String> disabled,
            Map<String, String> severityOverrides, boolean surfaceInfo) {
        return structuralStage(snapshot, disabled, severityOverrides, surfaceInfo,
                EntityVocabulary.PolicyHints.NONE);
    }

    static QcStageResult structuralStage(IsolatedValidationSnapshot snapshot, Set<String> disabled,
            Map<String, String> severityOverrides, boolean surfaceInfo,
            EntityVocabulary.PolicyHints policyHints) {
        return QcSuiteStageExecutor.structuralStage(
                snapshot, disabled, severityOverrides, surfaceInfo, policyHints);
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
        return QcSuiteStageExecutor.governanceStage(snapshot, iriPattern, requiredNamespaces,
                requiredAnnotations, checkOwnership, rules, projectChecks, evidencedExternalIris,
                limit);
    }

    static QcStageResult invariantsStage(SuiteSnapshot snap,
            List<InvariantQcService.Invariant> invariants, int limit, long timeout) {
        return QcSuiteStageExecutor.invariantsStage(snap, invariants, limit, timeout);
    }

    static QcStageResult cqsStage(SuiteSnapshot snap, List<CompetencyQuestion> cqs, int limit,
            long timeout) {
        return QcSuiteStageExecutor.cqsStage(snap, cqs, limit, timeout, GraphMode.AUTO, "release");
    }

    static QcStageResult cqsStage(SuiteSnapshot snap, List<CompetencyQuestion> cqs, int limit,
            long timeout, GraphMode graphMode, String cqTier) {
        return QcSuiteStageExecutor.cqsStage(snap, cqs, limit, timeout, graphMode, cqTier);
    }

    static List<String> resultIdentities(Object value, String verdictKey) {
        return InvariantQcService.resultIdentities(value, verdictKey);
    }

    static int countCqErrors(Object questions) {
        return CompetencyQuestionService.countErrors(questions);
    }

    static int countInferenceCaveats(Object questions) {
        return InvariantQcService.countInferenceCaveats(questions);
    }

    static QcStageResult withCqLoadWarnings(QcStageResult stage, List<String> skipped) {
        return QcSuiteStageExecutor.withCqLoadWarnings(stage, skipped);
    }

    static List<CompetencyQuestion> loadAnnotationCqs(OWLModelManager mm) {
        return QcSuiteStageExecutor.loadAnnotationCqs(mm);
    }

    static QcStageResult shaclStage(byte[] dataTurtle, String shapesText, String shapesPath,
            int limit, long timeout) {
        return QcSuiteStageExecutor.shaclStage(dataTurtle, shapesText, shapesPath, limit, timeout);
    }

    static QcStageResult shaclStage(byte[] dataTurtle, List<Path> shapesPaths, int limit,
            long timeout) {
        return QcSuiteStageExecutor.shaclStage(dataTurtle, shapesPaths, limit, timeout);
    }
}
