package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.protege.editor.owl.model.inference.NoOpReasonerInfo;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo;
import org.semanticweb.owlapi.model.OWLOntology;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerCapabilityToolApi;
import io.github.hakjuoh.protege_mcp.policy.ReasonerNames;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityRegistry;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityReport;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerIdentity;
import io.github.hakjuoh.protege_mcp.reasoner.RuleValidationService;

/** Live adapter for exact reasoner reporting and non-executing SWRL validation. */
public final class ReasonerCapabilityTools implements ReasonerCapabilityToolApi {

    private static final ReasonerCapabilityRegistry PROFILES = new ReasonerCapabilityRegistry();
    private static final ObjectMapper JSON = ContractJson.mapper();

    private final ToolContext context;

    ReasonerCapabilityTools(ToolContext context) {
        this.context = context;
    }

    public static void register(ToolRegistry tools, ToolContext context) {
        tools.registerAnnotated(new ReasonerCapabilityTools(context));
    }

    @Override
    public ReasonerCapabilityReportOutput getReasonerCapabilities(GetReasonerCapabilitiesInput input) {
        String requestedReasoner = normalizeOptionalReasoner(input.reasoner());
        IsolatedReasonerSpec target = context.access().compute(manager -> requestedReasoner == null
                ? selected(manager.getOWLReasonerManager())
                : resolveInstalled(manager.getOWLReasonerManager(), requestedReasoner));
        ReasonerIdentity identity = target.capabilityIdentity();
        return JSON.convertValue(PROFILES.report(identity).toMap(), ReasonerCapabilityReportOutput.class);
    }

    @Override
    public ValidateRulesOutput validateRules(ValidateRulesInput input) {
        boolean includeImports = input.includeImports() == null || input.includeImports();
        int offset = input.offset() == null ? 0 : input.offset();
        int limit = input.limit() == null ? RuleValidationService.MAX_PAGE : input.limit();
        String expectedSnapshot = input.snapshotFingerprint();
        if (offset > 0 && expectedSnapshot == null) {
            throw new ToolArgException("rule_validation_snapshot_required",
                    "snapshot_fingerprint is required when offset is greater than zero",
                    Map.of("effects_prevented", true), false);
        }
        try {
            Captured captured = context.access().compute(manager -> {
                IsolatedReasonerSpec selected = selected(manager.getOWLReasonerManager());
                OWLOntology active = manager.getActiveOntology();
                Set<OWLOntology> ontologies = includeImports
                        ? RuleValidationService.boundedImportsClosure(active) : Set.of(active);
                return new Captured(selected,
                        RuleValidationService.snapshot(ontologies, includeImports));
            });
            ReasonerCapabilityReport report = PROFILES.report(
                    captured.selected().capabilityIdentity());
            Map<String, Object> validated = RuleValidationService.validate(
                    RuleValidationService.capture(captured.snapshot()), report,
                    offset, limit, expectedSnapshot);
            return JSON.convertValue(validated, ValidateRulesOutput.class);
        } catch (RuleValidationService.BudgetExceededException exceeded) {
            throw new ToolArgException("rule_validation_budget_exceeded",
                    exceeded.getMessage(), Map.of("budget", exceeded.budget(),
                            "maximum", exceeded.maximum(), "observed", exceeded.observed(),
                            "effects_prevented", true), false);
        } catch (RuleValidationService.SnapshotMismatchException changed) {
            throw new ToolArgException("rule_validation_snapshot_changed",
                    changed.getMessage(), Map.of("effects_prevented", true), true);
        } catch (RuleValidationService.SnapshotRequiredException required) {
            throw new ToolArgException("rule_validation_snapshot_required",
                    required.getMessage(), Map.of("effects_prevented", true), false);
        }
    }

    private static String normalizeOptionalReasoner(String raw) {
        if (raw == null) {
            return null;
        }
        if (raw.isBlank() || raw.length() > 512) {
            throw new ToolArgException("Argument 'reasoner' must be a non-blank string of at most 512 characters.");
        }
        return raw.trim();
    }

    private static IsolatedReasonerSpec selected(OWLReasonerManager manager) {
        IsolatedReasonerSpec selected = IsolatedReasonerSpec.capture(manager);
        if (selected == null) {
            throw new ToolArgException("No reasoner is selected in Protege. Choose one from the "
                    + "Reasoner menu, then retry.");
        }
        return selected;
    }

    private static IsolatedReasonerSpec resolveInstalled(OWLReasonerManager manager, String ref) {
        TreeSet<String> available = new TreeSet<>();
        List<ReasonerNames.Candidate> installed = new ArrayList<>();
        List<ProtegeOWLReasonerInfo> infos = new ArrayList<>();
        for (ProtegeOWLReasonerInfo info : manager.getInstalledReasonerFactories()) {
            available.add(info.getReasonerName() + " [" + info.getReasonerId() + "]");
            installed.add(new ReasonerNames.Candidate(info.getReasonerName(), info.getReasonerId()));
            infos.add(info);
        }
        ReasonerNames.Resolution resolution = ReasonerNames.resolve(ref, installed);
        if (resolution.ambiguous()) {
            throw new ToolArgException("Reasoner reference '" + ref
                    + "' matches more than one installed reasoner ("
                    + String.join(", ", resolution.candidateLabels())
                    + "). Use a full display name or factory id that identifies one installed reasoner.");
        }
        if (!resolution.unique()) {
            throw new ToolArgException("No reasoner matches '" + ref + "'. Available: "
                    + String.join(", ", available) + ".");
        }
        int matchIdx = installed.indexOf(resolution.match());
        ProtegeOWLReasonerInfo match = infos.get(matchIdx);
        if (NoOpReasonerInfo.NULL_REASONER_ID.equals(match.getReasonerId())) {
            throw new ToolArgException("Reasoner '" + match.getReasonerName()
                    + "' is the NoOp placeholder and has no OWL reasoner capabilities.");
        }
        return IsolatedReasonerSpec.capture(match);
    }

    private record Captured(IsolatedReasonerSpec selected,
            RuleValidationService.RuleSnapshot snapshot) { }
}
