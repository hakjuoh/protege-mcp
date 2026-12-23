package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.contracts.ModelRevision;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.qc.QcFindingIdentity;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/** Attributes isolated QC findings to the proposed batch rather than the unchanged baseline. */
final class ChangeSetRegressionAttributor {

    private static final long INCONSISTENCY_EXPLANATION_BUDGET_MS = 3_000L;
    private static final int INCONSISTENCY_EXPLANATION_CAP = 25;
    private static final String INTEROP_CANON_PREFIX = "RDF dataset canonicalization failed:";
    private static final String ISOLATED_INCONSISTENT_PREFIX = "The isolated ontology is inconsistent;";

    private ChangeSetRegressionAttributor() {
    }

    /**
     * Returns true when a preflight verdict reflects a hard security, policy, or infrastructure
     * failure (import integrity, invalid policy, missing required stage, broken/timed-out reasoner)
     * that must always fail closed without baseline subtraction.
     */
    static boolean isHardInfrastructureOrSecurityError(Map<String, Object> preflight) {
        if (preflight == null) {
            return true;
        }
        Map<String, Object> reasonerDetails = ChangeSetPreflightView.stageDetails(preflight, "reasoner");
        boolean inconsistentReasoner = reasonerDetails != null
                && Boolean.FALSE.equals(reasonerDetails.get("consistent"));

        Set<String> softErroredStages = new LinkedHashSet<>();
        if (preflight.get("stages") instanceof List<?> stages) {
            for (Object item : stages) {
                if (!(item instanceof Map<?, ?> stage)) {
                    continue;
                }
                if (!"error".equals(stage.get("status"))) {
                    continue;
                }
                String stageName = stage.get("stage") == null ? "" : stage.get("stage").toString();
                String message = stageErrorMessage(stage);
                if ("interoperability".equals(stageName) && isInteroperabilityContentError(message)) {
                    softErroredStages.add(stageName);
                    continue;
                }
                if (inconsistentReasoner && message != null
                        && message.startsWith(ISOLATED_INCONSISTENT_PREFIX)) {
                    softErroredStages.add(stageName);
                    continue;
                }
                return true;
            }
        }
        if (hasHardMissingRequiredStage(preflight.get("missing_required_stages"), softErroredStages)) {
            return true;
        }
        if (preflight.get("details") instanceof Map<?, ?> details
                && hasHardMissingRequiredStage(details.get("missing_required_stages"), softErroredStages)) {
            return true;
        }
        if (preflight.get("findings") instanceof List<?> findings) {
            for (Object item : findings) {
                if (!(item instanceof Map<?, ?> f)) {
                    continue;
                }
                String source = f.get("source") == null ? "" : f.get("source").toString();
                String id = f.get("id") == null ? "" : f.get("id").toString();
                if ("imports".equals(source)
                        || id.startsWith("imports.")
                        || id.startsWith("policy.")
                        || id.startsWith("preflight.")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasHardMissingRequiredStage(Object rawMissing, Set<String> softErroredStages) {
        if (!(rawMissing instanceof List<?> missing) || missing.isEmpty()) {
            return false;
        }
        for (Object item : missing) {
            String stageName = item == null ? "" : item.toString();
            if (!softErroredStages.contains(stageName)) {
                return true;
            }
        }
        return false;
    }

    /** Re-run the same gate on the UNCHANGED baseline and subtract what it already fails. */
    static Attribution attributeAgainstBaseline(ToolContext ctx,
            QcRunConfig config, Map<String, Object> preflight,
            QcSuiteExecution changedExecution, ModelRevision changedRevision,
            String lockDigest, ProjectPolicy policy) {
        Map<String, Object> baseline;
        QcSuiteExecution baselineExecution;
        ModelRevision preBaseline;
        ModelRevision postBaseline;
        try {
            // The baseline re-run is a SECOND live snapshot taken after the changed run. Bracket it with
            // revision reads so a concurrent GUI edit that lands between the two runs (or during the
            // baseline run) cannot silently flip attribution and name innocent pre-existing findings as
            // this batch's: a moved revision drops to a fail-closed, unnamed, concurrent-flagged verdict.
            preBaseline = ctx.access().compute(mm ->
                    ctx.revisions().current(mm, lockDigest, policy.digest()).revision());
            baselineExecution = QcSuiteTools.execute(ctx, config);
            String version = policy.loaded() ? policy.pluginVersion() : null;
            baseline = QcGate.strictResult(baselineExecution, config.requiredStages, config.failOn,
                    version, policy.digest(), policy.loaded());
            postBaseline = ctx.access().compute(mm ->
                    ctx.revisions().current(mm, lockDigest, policy.digest()).revision());
        } catch (RuntimeException e) {
            // The pre-existing state cannot be proven — keep the fail-closed gate verdict.
            return Attribution.failClosedError(null, false);
        }
        if (!changedRevision.equals(preBaseline) || !preBaseline.equals(postBaseline)) {
            // The workspace moved between (or during) the changed and baseline runs: the two are not one
            // revision, so no finding can be honestly attributed to this batch. Fail closed, name nothing.
            return Attribution.failClosedError(String.valueOf(baseline.get("gate")), true);
        }
        String baselineGate = String.valueOf(baseline.get("gate"));
        Map<String, Object> changedReasoner = ChangeSetPreflightView.stageDetails(
                preflight, "reasoner");
        Map<String, Object> baselineReasoner = ChangeSetPreflightView.stageDetails(
                baseline, "reasoner");
        Boolean wasInconsistent = baselineReasoner == null || baselineReasoner.get("consistent") == null
                ? null : Boolean.FALSE.equals(baselineReasoner.get("consistent"));

        boolean reasonerRegression = false;
        boolean baselineInconsistentUnverified = false;
        boolean conservative = false;
        List<Map<String, Object>> newlyUnsatisfiable = List.of();
        List<String> preexistingFailingStages = new ArrayList<>();
        List<String> newlyFailingStages = new ArrayList<>();

        if (changedReasoner != null && Boolean.FALSE.equals(changedReasoner.get("consistent"))) {
            if (Boolean.TRUE.equals(wasInconsistent)) {
                baselineInconsistentUnverified = true;
                preexistingFailingStages.add("reasoner");
            } else {
                reasonerRegression = true;
                newlyFailingStages.add("reasoner");
            }
        } else if (changedReasoner != null && Boolean.TRUE.equals(wasInconsistent)) {
            // The batch made an INCONSISTENT baseline consistent. Under an inconsistent ontology every
            // class is unsatisfiable, so every class still unsatisfiable afterwards was unsatisfiable
            // before too — none is a fresh regression this batch introduced. A consistency repair that
            // leaves a legacy unsat class is a strict improvement, not something rollback should prevent.
            reasonerRegression = false;
            if (ChangeSetPreflightView.intValue(changedReasoner.get("unsatisfiable_count")) > 0) {
                preexistingFailingStages.add("reasoner");
            }
        } else if (changedReasoner != null) {
            int changedCount = ChangeSetPreflightView.intValue(
                    changedReasoner.get("unsatisfiable_count"));
            int baselineCount = baselineReasoner == null ? 0
                    : ChangeSetPreflightView.intValue(baselineReasoner.get("unsatisfiable_count"));
            List<Map<String, Object>> changedItems = ChangeSetPreflightView.unsatItems(changedReasoner);
            // Prefer the COMPLETE, uncapped IRI sets carried out-of-band by the reasoner stage. The
            // public unsatisfiable_classes.items list is capped at config.limit (25), so diffing it
            // would falsely flag pre-existing classes beyond the window as this batch's regression and
            // — worse — force a conservative regression on EVERY batch once >25 classes are unsat.
            Set<String> fullChanged = QcGate.reasonerUnsatIris(changedExecution);
            Set<String> fullBaseline = QcGate.reasonerUnsatIris(baselineExecution);
            if (fullChanged != null && fullBaseline != null) {
                Set<String> freshIris = new LinkedHashSet<>(fullChanged);
                freshIris.removeAll(fullBaseline);
                newlyUnsatisfiable = displayFresh(changedItems, freshIris, config);
                if (!freshIris.isEmpty() || changedCount > baselineCount) {
                    reasonerRegression = true;
                }
            } else if (fullChanged != null) {
                // The baseline unsatisfiable set is unknown (its reasoner stage did not run consistently
                // and the baseline is not inconsistent — that case is handled above). We cannot prove the
                // changed-run unsat classes pre-existed, so fail closed conservatively WITHOUT naming any
                // class as this batch's (an unproven attribution must not accuse an innocent class).
                if (changedCount > 0) {
                    reasonerRegression = true;
                    conservative = true;
                }
            } else {
                // Fallback only if the full sets are unavailable: the capped-window comparison with a
                // conservative truncation guard.
                Set<String> baselineIris = new LinkedHashSet<>();
                if (baselineReasoner != null) {
                    for (Map<String, Object> item : ChangeSetPreflightView.unsatItems(baselineReasoner)) {
                        Object iri = item.get("iri");
                        if (iri != null) baselineIris.add(iri.toString());
                    }
                }
                List<Map<String, Object>> fresh = new ArrayList<>();
                for (Map<String, Object> item : changedItems) {
                    Object iri = item.get("iri");
                    if (iri == null || !baselineIris.contains(iri.toString())) {
                        fresh.add(item);
                    }
                }
                newlyUnsatisfiable = List.copyOf(fresh);
                boolean truncated = changedItems.size() < changedCount
                        || (baselineReasoner != null
                                && ChangeSetPreflightView.unsatItems(baselineReasoner).size()
                                        < baselineCount);
                if (!fresh.isEmpty() || changedCount > baselineCount) {
                    reasonerRegression = true;
                } else if (truncated && changedCount > 0) {
                    // A truncated sample cannot prove the failure pre-existed — stay fail closed.
                    reasonerRegression = true;
                    conservative = true;
                }
            }
            if (reasonerRegression) {
                newlyFailingStages.add("reasoner");
            } else if (changedCount > 0) {
                preexistingFailingStages.add("reasoner");
            }
        }

        boolean nonReasonerReg = evaluateNonReasonerStages(preflight, baseline, changedExecution,
                baselineExecution, config, baselineInconsistentUnverified,
                preexistingFailingStages, newlyFailingStages);
        boolean regression = reasonerRegression || nonReasonerReg;

        Map<String, Object> inconsistencyExplanation = null;
        if (baselineInconsistentUnverified && !regression) {
            inconsistencyExplanation = explainBaselineInconsistency(ctx, config);
        }

        return new Attribution(regression, newlyUnsatisfiable, wasInconsistent, baselineGate,
                conservative, false, false, baselineInconsistentUnverified,
                List.copyOf(preexistingFailingStages), List.copyOf(newlyFailingStages),
                inconsistencyExplanation);
    }

    /** Attach factual structured baseline-attribution metadata onto a preflight map. */
    static void applyToPreflight(Map<String, Object> preflight, Attribution attribution) {
        if (preflight == null || attribution == null) {
            return;
        }
        if (attribution.baselineGate() != null) {
            preflight.put("baseline_gate", attribution.baselineGate());
        }
        preflight.put("regression", attribution.regression());
        if (!attribution.preexistingFailingStages().isEmpty()) {
            preflight.put("preexisting_failing_stages", attribution.preexistingFailingStages());
        }
        if (!attribution.newlyFailingStages().isEmpty()) {
            preflight.put("newly_failing_stages", attribution.newlyFailingStages());
        }
        if (attribution.baselineInconsistentUnverified()) {
            preflight.put("baseline_inconsistent", true);
            if (attribution.inconsistencyExplanation() != null) {
                preflight.put("inconsistency_explanation", attribution.inconsistencyExplanation());
            }
        }
    }

    /**
     * A display-capped list naming the genuinely-fresh unsatisfiable classes. It iterates the COMPLETE
     * fresh IRI set (not just the changed run's 25-item display window), so a fresh class that sorts
     * past the window is still named; the richer {@code changedItems} entry (with its label) is used
     * when present, otherwise a bare {@code {iri}} entry.
     */
    private static List<Map<String, Object>> displayFresh(List<Map<String, Object>> changedItems,
            Set<String> freshIris, QcRunConfig config) {
        Map<String, Map<String, Object>> rich = new LinkedHashMap<>();
        for (Map<String, Object> item : changedItems) {
            Object iri = item.get("iri");
            if (iri != null) {
                rich.put(iri.toString(), item);
            }
        }
        List<String> sorted = new ArrayList<>(freshIris);
        sorted.sort(java.util.Comparator.naturalOrder());
        int cap = config == null || config.limit <= 0 ? sorted.size() : config.limit;
        List<Map<String, Object>> out = new ArrayList<>();
        for (String iri : sorted) {
            if (out.size() >= cap) {
                break;
            }
            Map<String, Object> item = rich.get(iri);
            out.add(item != null ? item : Map.of("iri", iri));
        }
        return List.copyOf(out);
    }

    /**
     * Attribute all non-reasoner stages by comparing complete gating-finding identity sets (and
     * stage error messages for ontology-content canonicalization failures), recording both
     * newly-regressed and pre-existing failing stage names.
     */
    private static boolean evaluateNonReasonerStages(Map<String, Object> preflight,
            Map<String, Object> baseline, QcSuiteExecution changedExecution,
            QcSuiteExecution baselineExecution, QcRunConfig config,
            boolean baselineInconsistentUnverified,
            List<String> preexistingFailingStages, List<String> newlyFailingStages) {
        Object stages = preflight.get("stages");
        if (!(stages instanceof List<?>)) {
            return false;
        }
        boolean anyRegression = false;

        for (Object value : (List<?>) stages) {
            if (!(value instanceof Map<?, ?> row) || "reasoner".equals(row.get("stage"))) {
                continue;
            }
            String stage = row.get("stage") == null ? null : row.get("stage").toString();
            if (stage == null) {
                continue;
            }
            String status = row.get("status") == null ? "" : row.get("status").toString();
            // A stage that passed (or was skipped) under the configured fail_on threshold did not
            // fail the gate — e.g. warning-only findings when fail_on=error must not block commit.
            if (!"fail".equals(status) && !"error".equals(status)) {
                continue;
            }

            boolean stageRegressed;
            if ("error".equals(status)) {
                stageRegressed = erroredStageRegressed(stage, row, baseline, baselineInconsistentUnverified);
            } else {
                stageRegressed = nonReasonerStageRegressed(stage, preflight, baseline,
                        changedExecution, baselineExecution);
            }

            if (stageRegressed) {
                anyRegression = true;
                newlyFailingStages.add(stage);
            } else {
                preexistingFailingStages.add(stage);
            }
        }
        return anyRegression;
    }

    private static boolean erroredStageRegressed(String stage, Map<?, ?> changedRow,
            Map<String, Object> baseline, boolean baselineInconsistentUnverified) {
        String changedMsg = stageErrorMessage(changedRow);
        Map<?, ?> baselineRow = stageRow(baseline, stage);
        String baselineStatus = baselineRow == null || baselineRow.get("status") == null
                ? "" : baselineRow.get("status").toString();
        String baselineMsg = baselineRow == null ? null : stageErrorMessage(baselineRow);

        if ("interoperability".equals(stage) && isInteroperabilityContentError(changedMsg)) {
            return !("error".equals(baselineStatus) && Objects.equals(changedMsg, baselineMsg));
        }
        if (baselineInconsistentUnverified && changedMsg != null
                && changedMsg.startsWith(ISOLATED_INCONSISTENT_PREFIX)) {
            return !("error".equals(baselineStatus) && Objects.equals(changedMsg, baselineMsg));
        }
        return true;
    }

    private static boolean nonReasonerStageRegressed(String stage, Map<String, Object> preflight,
            Map<String, Object> baseline, QcSuiteExecution changedExecution,
            QcSuiteExecution baselineExecution) {
        // Preferred SOUND path: diff the COMPLETE gating-finding identity sets the stage recorded
        // out of band. A fresh identity present in the changed run but not the baseline is this
        // batch's regression whatever the TOTAL count did (so a batch that removes two standing
        // findings while adding one different finding — count DOWN — is still caught); a pure
        // removal (changed ⊆ baseline) is an improvement, never misattributed as a regression.
        Set<String> changedIds = QcGate.stageAttributionIdentities(changedExecution, stage);
        Set<String> baselineIds = QcGate.stageAttributionIdentities(baselineExecution, stage);
        if (changedIds != null && baselineIds != null) {
            for (String id : changedIds) {
                if (!baselineIds.contains(id)) {
                    return true;
                }
            }
            return false;
        }

        // Fallback for a stage without recorded identities: the per-check / checks-less count and
        // digest heuristic. It catches a fresh check, a higher count, and a same-count offender
        // swap, but cannot prove a subset when the count drops, so it is used only when the sound
        // identity sets are unavailable.
        Map<String, Object> changed = ChangeSetPreflightView.stageDetails(preflight, stage);
        Map<String, Object> base = ChangeSetPreflightView.stageDetails(baseline, stage);
        Map<String, CheckIdentity> changedChecks = gatingChecks(changed);
        Map<String, CheckIdentity> baseChecks = gatingChecks(base);
        if (!changedChecks.isEmpty() || !baseChecks.isEmpty()) {
            for (Map.Entry<String, CheckIdentity> entry : changedChecks.entrySet()) {
                CheckIdentity previous = baseChecks.get(entry.getKey());
                if (previous == null || entry.getValue().count > previous.count
                        || (entry.getValue().count == previous.count
                                && entry.getValue().count > 0
                                && entry.getValue().digest != null
                                && !Objects.equals(entry.getValue().digest, previous.digest))) {
                    return true;
                }
            }
            return false;
        }
        return gatingMagnitude(changed) > gatingMagnitude(base)
                || (gatingMagnitude(changed) == gatingMagnitude(base)
                        && gatingMagnitude(changed) > 0
                        && changedStageIdentity(changed, base));
    }

    private static Map<String, Object> explainBaselineInconsistency(ToolContext ctx, QcRunConfig config) {
        try {
            record SnapshotAndSpec(IsolatedValidationSnapshot snapshot, IsolatedReasonerSpec spec) { }
            SnapshotAndSpec captured = ctx.access().compute(mm -> {
                IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(mm.getOWLReasonerManager());
                if (spec == null) {
                    return null;
                }
                return new SnapshotAndSpec(IsolatedValidationSnapshot.capture(mm), spec);
            });
            if (captured == null) {
                return null;
            }
            long budget = config == null || config.timeout <= 0
                    ? INCONSISTENCY_EXPLANATION_BUDGET_MS
                    : Math.min(INCONSISTENCY_EXPLANATION_BUDGET_MS, config.timeout);
            OWLOntology working = captured.snapshot.queries().assertedOntology();
            ReasonerTools.InconsistencySearch search = ReasonerTools.findInconsistentSubset(
                    working, captured.spec, budget);
            if (search == null || search.consistent || search.axioms == null || search.axioms.isEmpty()) {
                return null;
            }
            Set<OWLOntology> closure = captured.snapshot.closure();
            boolean truncated = search.axioms.size() > INCONSISTENCY_EXPLANATION_CAP;
            List<OWLAxiom> slice = truncated
                    ? search.axioms.subList(0, INCONSISTENCY_EXPLANATION_CAP)
                    : search.axioms;
            List<String> rendered = new ArrayList<>(slice.size());
            for (OWLAxiom ax : slice) {
                rendered.add(HeadlessEntitySupport.renderAxiom(ax, closure));
            }
            rendered.sort(String::compareTo);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("minimal", search.minimal);
            out.put("axiom_count", search.axioms.size());
            out.put("axioms", List.copyOf(rendered));
            out.put("truncated", truncated);
            return out;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isInteroperabilityContentError(String message) {
        if (message == null || !message.startsWith(INTEROP_CANON_PREFIX)) {
            return false;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        return !lower.contains("timed out") && !lower.contains("timeout");
    }

    private static String stageErrorMessage(Map<?, ?> stage) {
        if (stage.get("message") instanceof String m && !m.isBlank()) {
            return m;
        }
        if (stage.get("reason") instanceof String r && !r.isBlank()) {
            return r;
        }
        return null;
    }

    private static Map<?, ?> stageRow(Map<String, Object> gateJson, String stageName) {
        if (gateJson == null || !(gateJson.get("stages") instanceof List<?> stages)) {
            return null;
        }
        for (Object item : stages) {
            if (item instanceof Map<?, ?> row && stageName.equals(row.get("stage"))) {
                return row;
            }
        }
        return null;
    }

    /** Per-check gating counts (error/warn severity) from a stage's {@code checks} detail list. */
    private static Map<String, CheckIdentity> gatingChecks(Map<String, Object> details) {
        Map<String, CheckIdentity> counts = new LinkedHashMap<>();
        if (details == null || !(details.get("checks") instanceof List<?> checks)) return counts;
        for (Object value : checks) {
            if (!(value instanceof Map<?, ?> check)) continue;
            String severity = String.valueOf(check.get("severity"));
            if (!"error".equals(severity) && !"warning".equals(severity) && !"warn".equals(severity)) {
                continue;
            }
            String id = String.valueOf(check.get("id"));
            String digest = check.get("identity_digest") instanceof String
                    ? (String) check.get("identity_digest") : null;
            CheckIdentity current = new CheckIdentity(
                    ChangeSetPreflightView.intValue(check.get("count")), digest);
            counts.merge(id, current, CheckIdentity::merge);
        }
        return counts;
    }

    /** Identity comparison for checks-less stages such as profile. */
    private static boolean changedStageIdentity(Map<String, Object> changed,
            Map<String, Object> baseline) {
        Object changedDigest = changed == null ? null : changed.get("identity_digest");
        Object baselineDigest = baseline == null ? null : baseline.get("identity_digest");
        return changedDigest instanceof String && !Objects.equals(changedDigest, baselineDigest);
    }

    /** Total gating magnitude for a checks-less stage; keys never overlap in these stage summaries. */
    private static int gatingMagnitude(Map<String, Object> details) {
        if (details == null) return 0;
        // profile/invariants/shacl report violations/errors/warnings; cqs reports failed. These key
        // sets are disjoint per stage, so summing never double-counts.
        return ChangeSetPreflightView.intValue(details.get("violations"))
                + ChangeSetPreflightView.intValue(details.get("errors"))
                + ChangeSetPreflightView.intValue(details.get("warnings"))
                + ChangeSetPreflightView.intValue(details.get("failed"));
    }

    /** The batch-attributed regression decision plus the reasoner evidence backing it. */
    record Attribution(
            boolean regression,
            List<Map<String, Object>> newlyUnsatisfiable,
            Boolean wasInconsistent,
            String baselineGate,
            boolean conservative,
            boolean gateError,
            boolean concurrentBaseline,
            boolean baselineInconsistentUnverified,
            List<String> preexistingFailingStages,
            List<String> newlyFailingStages,
            Map<String, Object> inconsistencyExplanation) {

        static Attribution gateBased(boolean regression) {
            return new Attribution(regression, List.of(), null, null, false, false, false,
                    false, List.of(), List.of(), null);
        }

        /** The gate could not produce a verdict; not a batch regression, but rollback fails closed. */
        static Attribution unverified() {
            return new Attribution(false, List.of(), null, null, false, true, false,
                    false, List.of(), List.of(), null);
        }

        static Attribution failClosedError(String baselineGate, boolean concurrentBaseline) {
            return new Attribution(true, List.of(), null, baselineGate, true, false,
                    concurrentBaseline, false, List.of(), List.of(), null);
        }
    }

    private record CheckIdentity(int count, String digest) {
        static CheckIdentity merge(CheckIdentity left, CheckIdentity right) {
            String combined = left.digest == null || right.digest == null ? null
                    : QcFindingIdentity.digest(List.of(left.digest, right.digest));
            return new CheckIdentity(left.count + right.count, combined);
        }
    }
}
