package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

import org.protege.editor.owl.model.event.EventType;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo;
import org.protege.editor.owl.model.inference.ReasonerPreferences;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.semanticweb.owlapi.reasoner.InferenceType;

import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerLifecycleToolApi;
import io.github.hakjuoh.protege_mcp.core.owl.PrecomputedInferenceType;
import io.github.hakjuoh.protege_mcp.policy.ReasonerNames;
import io.github.hakjuoh.protege_mcp.server.EmbeddedClassificationWaiter;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Reasoner lifecycle tools: run/stop classification, list, and select the reasoner. */
final class ReasonerLifecycleTools implements ReasonerLifecycleToolApi {

    private final ToolContext ctx;

    ReasonerLifecycleTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new ReasonerLifecycleTools(ctx));
    }

    static void registerReasonerManagement(ToolRegistry tools, ToolContext ctx) {
        register(tools, ctx);
    }

    private enum ReasonerAction {
        START("start"),
        SYNC("sync"),
        STOP("stop");

        private final String wireName;

        ReasonerAction(String wireName) {
            this.wireName = wireName;
        }

        static ReasonerAction parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return START;
            }
            String norm = raw.trim().toLowerCase(Locale.ROOT);
            for (ReasonerAction action : values()) {
                if (action.wireName.equals(norm)) {
                    return action;
                }
            }
            throw new ToolArgException("Unknown action '" + raw + "'. Use start (default), sync, or stop.");
        }
    }


    @Override
    public RunReasonerOutput runReasoner(RunReasonerInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
        return Tools.unwrap(runReasonerResult(ctx, ex, a), RunReasonerOutput.class);
    }

    private static CallToolResult runReasonerResult(ToolContext ctx, McpSyncServerExchange ex,
            Map<String, Object> a) {
                    ReasonerAction action = ReasonerAction.parse(Tools.optString(a, "action"));
                    boolean hasInferenceTypes = a.containsKey("inference_types")
                            && a.get("inference_types") != null;
                    EnumSet<InferenceType> selectedTypes = null;
                    if (hasInferenceTypes) {
                        try {
                            selectedTypes = PrecomputedInferenceType.parseSet(
                                    Tools.stringList(a, "inference_types"));
                        } catch (IllegalArgumentException invalid) {
                            throw new ToolArgException(invalid.getMessage());
                        }
                    }
                    boolean savePreferences = Tools.optBool(a, "save_preferences", false);
                    if (action == ReasonerAction.STOP) {
                        if (hasInferenceTypes) {
                            throw new ToolArgException("'inference_types' cannot be combined with action='stop'.");
                        }
                        if (savePreferences) {
                            throw new ToolArgException("'save_preferences' cannot be combined with action='stop'.");
                        }
                        return ctx.access().compute(mm -> {
                            OWLReasonerManager rm = mm.getOWLReasonerManager();
                            if (rm.isClassificationInProgress()) {
                                rm.killCurrentClassification();
                            }
                            rm.killCurrentReasoner();
                            mm.fireEvent(EventType.REASONER_CHANGED);
                            return Tools.json()
                                    .put("stopped", true)
                                    .put("reasoner", rm.getCurrentReasonerName())
                                    .put("status", String.valueOf(rm.getReasonerStatus()))
                                    .put("message", "Stopped the active reasoner and cleared inferred state.")
                                    .result();
                        });
                    }
                    if (savePreferences && selectedTypes == null) {
                        throw new ToolArgException("'save_preferences=true' requires 'inference_types'.");
                    }
                    if (savePreferences) {
                        // save_preferences rewrites the user's persisted Protégé reasoner preferences (and can
                        // disallow class_hierarchy for every later GUI classification): a configuration
                        // mutation like set_reasoner, so it needs the same capability and write gates rather
                        // than the read-only run_reasoner capability.
                        DirectAccessPolicy.requireCapability(ex,
                                io.github.hakjuoh.protege_mcp.core.auth.Capability.ONTOLOGY_ADMIN.value());
                        CallToolResult denied = WriteTools.checkWriteAllowed(
                                ctx, ex, "save the reasoner inference-type preferences");
                        if (denied != null) {
                            return denied;
                        }
                    }
                    int timeout = Tools.optInt(a, "timeout_ms", 60_000);
                    final EnumSet<InferenceType> requestedTypes = selectedTypes;
                    Map<String, Object> pre = ctx.access().compute(mm -> {
                        OWLReasonerManager rm = mm.getOWLReasonerManager();
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("no_reasoner",
                                rm.getReasonerStatus() == ReasonerStatus.NO_REASONER_FACTORY_CHOSEN);
                        m.put("swrl_warning", ReasonerTools.swrlIgnoredWarning(mm));
                        // Persist only for a run that can actually start: a "no reasoner selected" refusal must
                        // not leave the preferences rewritten behind it.
                        if (savePreferences && requestedTypes != null
                                && !Boolean.TRUE.equals(m.get("no_reasoner"))) {
                            ReasonerPreferences prefs = null;
                            try {
                                prefs = rm.getReasonerPreferences();
                            } catch (RuntimeException ignored) {
                                // mocked/headless managers may not provide preferences
                            }
                            if (prefs != null) {
                                for (InferenceType t : InferenceType.values()) {
                                    prefs.setRequired(t, requestedTypes.contains(t));
                                    prefs.setDisallowed(t, !requestedTypes.contains(t));
                                }
                                prefs.save();
                                prefs.fireChanged();
                                m.put("preferences_saved", true);
                            }
                        }
                        return m;
                    });
                    if (Boolean.TRUE.equals(pre.get("no_reasoner"))) {
                        return Tools.error("No reasoner is selected in Protégé. Choose one from the "
                                + "Reasoner menu, then retry.");
                    }
                    EnumSet<InferenceType> effectiveTypes = requestedTypes != null
                            ? requestedTypes
                            : EnumSet.allOf(InferenceType.class);
                    Map<String, Object> res = EmbeddedClassificationWaiter.runAndWait(
                            ctx.access(), timeout, effectiveTypes);
                    // Surface a hard failure as an error instead of a benign-looking success envelope: a
                    // classification that could not start, or that completed only by resetting to the Null
                    // reasoner (classification_failed — e.g. HermiT rejecting a SWRL built-in atom).
                    if (Boolean.FALSE.equals(res.get("started"))
                            || Boolean.TRUE.equals(res.get("classification_failed"))) {
                        return Tools.error(String.valueOf(res.get("message")));
                    }
                    if (pre.get("swrl_warning") != null) {
                        res.put("warning", pre.get("swrl_warning"));
                    }
                    if (Boolean.TRUE.equals(pre.get("preferences_saved"))) {
                        res.put("preferences_saved", true);
                    }
                    return Tools.ok(res);
    }

    @Override
    public ListReasonersOutput listReasoners(ListReasonersInput input) {
        return Tools.unwrap(listReasonersResult(ctx), ListReasonersOutput.class);
    }

    private static CallToolResult listReasonersResult(ToolContext ctx) {
        return ctx.access().compute(mm -> {
                    OWLReasonerManager rm = mm.getOWLReasonerManager();
                    String currentId = rm.getCurrentReasonerFactoryId();
                    List<ProtegeOWLReasonerInfo> infos =
                            new ArrayList<>(rm.getInstalledReasonerFactories());
                    infos.sort(Comparator
                            .comparing(ProtegeOWLReasonerInfo::getReasonerName,
                                    Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER))
                            .thenComparing(ProtegeOWLReasonerInfo::getReasonerId,
                                    Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER)));
                    io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityRegistry registry =
                            new io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityRegistry();
                    List<Map<String, Object>> reasoners = new ArrayList<>();
                    for (ProtegeOWLReasonerInfo info : infos) {
                        Map<String, Object> entry = new LinkedHashMap<>();
                        entry.put("name", info.getReasonerName());
                        entry.put("id", info.getReasonerId());
                        entry.put("current", Objects.equals(info.getReasonerId(), currentId));
                        if (!org.protege.editor.owl.model.inference.NoOpReasonerInfo.NULL_REASONER_ID
                                .equals(info.getReasonerId())) {
                            try {
                                IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(info);
                                Map<String, Object> summary = io.github.hakjuoh.protege_mcp.reasoner
                                        .ReasonerCapabilitySummaries.summarize(
                                                registry.report(spec.capabilityIdentity()));
                                if (!summary.isEmpty()) {
                                    entry.put("capabilities", summary);
                                }
                            } catch (RuntimeException ignored) {
                                // Minimal mock reasoner infos or broken plugins still list cleanly.
                            }
                        }
                        reasoners.add(entry);
                    }
                    if (reasoners.isEmpty()) {
                        return Tools.error("No reasoner plugins are installed in Protégé.");
                    }
                    String statusStr = null;
                    Boolean classified = null;
                    Boolean inProgress = null;
                    try {
                        statusStr = String.valueOf(rm.getReasonerStatus());
                    } catch (RuntimeException ignored) {
                        // minimal mock reasoner managers may not stub status
                    }
                    try {
                        classified = rm.isClassified();
                    } catch (RuntimeException ignored) {
                        // minimal mock reasoner managers may not stub classified flag
                    }
                    try {
                        inProgress = rm.isClassificationInProgress();
                    } catch (RuntimeException ignored) {
                        // minimal mock reasoner managers may not stub in-progress flag
                    }
                    List<String> precomputed = null;
                    try {
                        ReasonerPreferences prefs = rm.getReasonerPreferences();
                        if (prefs != null && prefs.getPrecomputedInferences() != null) {
                            precomputed = PrecomputedInferenceType.toWireNames(
                                    prefs.getPrecomputedInferences());
                        }
                    } catch (RuntimeException ignored) {
                        // mocked/headless managers may not provide preferences
                    }
                    return Tools.json()
                            .put("count", reasoners.size())
                            .put("reasoners", reasoners)
                            .putIfNotNull("current_id", currentId)
                            .putIfNotNull("status", statusStr)
                            .putIfNotNull("classified", classified)
                            .putIfNotNull("in_progress", inProgress)
                            .putIfNotNull("precomputed_inferences", precomputed)
                            .result();
                });
    }

    @Override
    public SetReasonerOutput setReasoner(SetReasonerInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
        String ref = Tools.reqString(a, "reasoner");
        CallToolResult result = WriteTools.write(ctx, ex, "set reasoner to " + ref, mm -> {
                        OWLReasonerManager rm = mm.getOWLReasonerManager();
                        TreeSet<String> available = new TreeSet<>();
                        // Candidates and infos stay index-parallel: the winning candidate maps back
                        // to ITS factory even when several factories share one display name (the
                        // name alone is not a key — only an exact id reference resolves then).
                        List<ReasonerNames.Candidate> installed = new ArrayList<>();
                        List<ProtegeOWLReasonerInfo> infos = new ArrayList<>();
                        for (ProtegeOWLReasonerInfo info : rm.getInstalledReasonerFactories()) {
                            available.add(info.getReasonerName() + " [" + info.getReasonerId() + "]");
                            installed.add(new ReasonerNames.Candidate(
                                    info.getReasonerName(), info.getReasonerId()));
                            infos.add(info);
                        }
                        ReasonerNames.Resolution resolution = ReasonerNames.resolve(ref, installed);
                        if (resolution.ambiguous()) {
                            return Tools.error("Reasoner reference '" + ref
                                    + "' matches more than one installed reasoner ("
                                    + String.join(", ", resolution.candidateLabels())
                                    + "). Use a full display name or factory id that identifies one"
                                    + " installed reasoner.");
                        }
                        if (!resolution.unique()) {
                            return Tools.error("No reasoner matches '" + ref + "'. Available: "
                                    + String.join(", ", available) + ".");
                        }
                        ProtegeOWLReasonerInfo match =
                                infos.get(installed.indexOf(resolution.match()));
                        rm.setCurrentReasonerFactoryId(match.getReasonerId());
                        Map<String, Object> selected = new LinkedHashMap<>();
                        selected.put("name", match.getReasonerName());
                        selected.put("id", match.getReasonerId());
                        return Tools.json()
                                .put("selected", selected)
                                .put("message", "Selected reasoner. Call run_reasoner to classify.")
                                .result();
                    });
        return Tools.unwrap(result, SetReasonerOutput.class);
    }
}
