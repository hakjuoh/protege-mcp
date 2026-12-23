package io.github.hakjuoh.protege_mcp.tools;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.profiles.Profiles;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

import io.github.hakjuoh.protege_mcp.contracts.ModelRevision;
import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprint;
import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.contracts.RdfDatasetFingerprint;
import io.github.hakjuoh.protege_mcp.contracts.RdfDatasetFingerprints;
import io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionService;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.github.hakjuoh.protege_mcp.core.qc.GovernanceQcService;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.InvariantQcService;
import io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceService;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageExecution;
import io.github.hakjuoh.protege_mcp.core.qc.ShaclValidationService;
import io.github.hakjuoh.protege_mcp.core.qc.StructuralQcService;
import io.github.hakjuoh.protege_mcp.policy.ReasonerNames;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityRegistry;
import io.github.hakjuoh.protege_mcp.reasoner.RuleValidationService;

/** Collaborator owning phase-1 snapshot capture, isolated reasoning, and individual QC stage runners. */
final class QcSuiteStageExecutor {

    static final String INTEROPERABILITY = "interoperability";
    static final String REASONER = "reasoner";
    static final String PROFILE = "profile";
    static final String GOVERNANCE = "governance";
    static final String STRUCTURAL = "structural";
    static final String INVARIANTS = "invariants";
    static final String CQS = "cqs";
    static final String SHACL = "shacl";
    static final String PROVIDER_EVIDENCE = "provider_evidence";
    static final String TEST_SUITES = "test_suites";
    static final String CONFLICT_SUITES = "conflict_suites";
    static final String RULES = "rules";

    private QcSuiteStageExecutor() {
    }

    /** Everything phase 1 gathers on the model thread. */
    static final class Phase1 {
        List<CompetencyQuestion> cqs;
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

    record ReasoningOutcome(QcStageResult stage, IsolatedValidationSnapshot snapshot) {
    }

    static Phase1 capturePhase1(OWLModelManager mm, QcRunConfig config,
            List<NormalizedChange> changes) {
        Phase1 p1 = new Phase1();
        p1.selectedReasoner = ProjectPolicyTools.selectedReasoner(mm);
        p1.activeOntologyIri = mm.getActiveOntology().getOntologyID().getOntologyIRI().orNull() == null
                ? null : mm.getActiveOntology().getOntologyID().getOntologyIRI().orNull().toString();
        p1.needInferred = (config.policyCqs != null
                && config.policyCqs.stream().anyMatch(CompetencyQuestion::needsInferences))
                || config.invariants.stream().anyMatch(InvariantQcService.Invariant::includeInferred);
        if (config.graphMode == GraphMode.ENTAILED || config.graphMode == GraphMode.BOTH) {
            p1.needInferred = true;
        }
        p1.needDl = config.policyCqs != null
                && config.policyCqs.stream().anyMatch(cq -> "dl".equalsIgnoreCase(cq.queryLang));
        if (config.stages.contains(CQS)) {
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

    static void discardSnapshot(Phase1 phase1) {
        if (phase1 == null || phase1.validationSnapshot == null) return;
        OWLOntology active = phase1.validationSnapshot.active();
        OWLOntologyManager manager = active.getOWLOntologyManager();
        for (OWLOntology ontology : new ArrayList<>(manager.getOntologies())) {
            manager.removeOntology(ontology);
        }
        phase1.validationSnapshot = null;
    }

    static QcStageResult ruleValidationStage(Phase1 p1) {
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
                return new QcStageResult(RULES, true, QcSuiteTools.PASS, summary, null);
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
                    Boolean.TRUE.equals(validation.get("compatible"))
                            ? QcSuiteTools.PASS : QcSuiteTools.FAIL,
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

    static ReasoningOutcome runIsolatedReasoner(Phase1 p1, QcRunConfig config) {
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
        AtomicBoolean cancelled = new AtomicBoolean(false);
        FutureTask<ReasoningOutcome> task = new FutureTask<>(
                () -> computeIsolatedReasoner(p1, config, stageRequested, running, cancelled));
        Thread worker = new Thread(task, "protege-mcp-isolated-qc-reasoner");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(Math.max(config.timeout, 1), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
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
            AtomicBoolean cancelled) {
        OWLReasoner reasoner = null;
        IsolatedValidationSnapshot snapshot = p1.validationSnapshot;
        try {
            reasoner = p1.reasonerSpec.create(snapshot.queries().assertedOntology());
            running.set(reasoner);
            if (cancelled.get()) {
                return reasoningUnavailable(p1, stageRequested,
                        "isolated classification was cancelled before it started");
            }
            boolean consistent = reasoner.isConsistent();
            int unsat = 0;
            Map<String, Object> unsatisfiable = Map.of("count", 0, "items", List.of());
            Set<String> unsatIris = null;
            if (consistent) {
                Set<OWLClass> classes = reasoner.getUnsatisfiableClasses().getEntitiesMinusBottom();
                unsat = classes.size();
                unsatisfiable = Tools.entityList(snapshot.modelManager(), classes, config.limit);
                unsatIris = new LinkedHashSet<>();
                for (OWLClass cls : classes) {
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
            summary.put("reasoner_configuration", p1.reasonerSpec.metadata(reasoner));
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
                            consistent && unsat == 0 ? QcSuiteTools.PASS : QcSuiteTools.FAIL,
                            summary, null)
                    : null;
            if (stage != null && unsatIris != null) {
                stage.attributionUnsatIris = Set.copyOf(unsatIris);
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
            return new QcStageResult(INTEROPERABILITY, true, QcSuiteTools.PASS, summary, null);
        } catch (RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return QcStageResult.errored(INTEROPERABILITY,
                    "RDF dataset canonicalization failed: " + message);
        }
    }

    static QcStageResult structuralStage(OWLModelManager mm, Set<String> disabled,
            Map<String, String> severityOverrides, boolean surfaceInfo) {
        OWLOntology active = mm.getActiveOntology();
        return structuralStage(StructuralQcService.evaluate(active, active.getImportsClosure(),
                disabled, severityOverrides, surfaceInfo));
    }

    static QcStageResult structuralStage(IsolatedValidationSnapshot snapshot, Set<String> disabled,
            Map<String, String> severityOverrides, boolean surfaceInfo,
            EntityVocabulary.PolicyHints policyHints) {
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

    static QcStageResult profileStage(Phase1 p1, String profileName, int limit) {
        Profiles profile = GovernanceTools.profileFor(profileName);
        if (profile == null || p1.validationSnapshot == null) {
            return QcStageResult.skipped(PROFILE,
                    "profile check skipped (owl_profile=" + profileName + ").");
        }
        Set<String> profileIdentities = new LinkedHashSet<>();
        Map<String, Object> check = GovernanceTools.profileCheck(profile, profileName,
                p1.validationSnapshot.queries().assertedOntology(),
                p1.validationSnapshot.active().getAxioms(),
                p1.validationSnapshot.active().getAnnotations(), limit, profileIdentities);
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
        QcStageResult stage = new QcStageResult(PROFILE, true,
                ownedInProfile ? QcSuiteTools.PASS : QcSuiteTools.FAIL, summary, null);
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

    static QcStageResult withCqLoadWarnings(QcStageResult stage, List<String> skipped) {
        if (skipped == null || skipped.isEmpty() || !stage.ran) {
            return stage;
        }
        Map<String, Object> summary = new LinkedHashMap<>(
                stage.summary == null ? Map.of() : stage.summary);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String entry : skipped) {
            int split = entry.indexOf(": ");
            Map<String, Object> row = new LinkedHashMap<>();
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

    static QcStageResult shaclOverGraphMode(QcRunConfig config, Phase1 p1, int rowLimit) {
        var queries = p1.validationSnapshot.queries();
        GraphMode mode = config.graphMode;
        boolean wantsInferred = mode == GraphMode.ENTAILED || mode == GraphMode.BOTH;
        boolean inferred = queries.inferredAvailable();
        if (wantsInferred && !inferred && config.projectMode) {
            return QcStageResult.errored(SHACL, "graph_mode=" + mode.name().toLowerCase(Locale.ROOT)
                    + " requires inferred data, but none is available (select a reasoner and make sure it "
                    + "classifies); SHACL was not run over the asserted triples instead.");
        }
        Function<byte[], QcStageResult> run = data -> config.shaclPaths.isEmpty()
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
            String verdict = QcSuiteTools.FAIL.equals(asserted.verdict)
                    || QcSuiteTools.FAIL.equals(entailed.verdict) ? QcSuiteTools.FAIL
                    : (QcSuiteTools.WARN.equals(asserted.verdict)
                            || QcSuiteTools.WARN.equals(entailed.verdict)
                            ? QcSuiteTools.WARN : QcSuiteTools.PASS);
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

    static int num(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }
}
