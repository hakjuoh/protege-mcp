package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.InconsistentOntologyException;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.ReasonerInterruptedException;

import com.clarkparsia.owlapi.explanation.DefaultExplanationGenerator;
import com.clarkparsia.owlapi.explanation.util.SilentExplanationProgressMonitor;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.api.MissingInferenceToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerExplanationToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.core.qc.MissingInferenceAbductionService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Explanation and justification tools: get_explanations, explain_inconsistency, diagnose_missing_inference. */
final class ReasonerExplanationTools implements MissingInferenceToolApi, ReasonerExplanationToolApi {

    private static final ObjectMapper JSON = ContractJson.mapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ToolContext ctx;

    ReasonerExplanationTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    /**
     * The {@code axiom_type}s {@code get_explanations} can actually justify: the clarkparsia
     * {@code SatisfiabilityConverter}/{@code AxiomConverter} only converts these axiom kinds; every
     * other kind throws "Not implemented" inside the generator, so we reject them up front with a
     * clear message rather than surfacing the raw exception.
     */
    static final Set<String> EXPLAINABLE_AXIOM_TYPES = new LinkedHashSet<>(Arrays.asList(
            "subclass_of", "equivalent_classes", "disjoint_classes", "class_assertion",
            "object_property_assertion", "data_property_assertion",
            "negative_object_property_assertion", "negative_data_property_assertion",
            "same_individual", "different_individuals",
            "object_property_domain", "object_property_range",
            "data_property_domain", "data_property_range"));

    @Override
    public DiagnoseMissingInferenceOutput diagnoseMissingInference(DiagnoseMissingInferenceInput input) {
        Map<String, Object> a = JSON.convertValue(input, MAP_TYPE);
        int maxCandidates = input.maxCandidates() == null ? 6 : input.maxCandidates();
        int timeout = input.timeoutMs() == null ? 60_000 : input.timeoutMs();
        Object[] snap = ctx.access().compute(mm -> {
            OWLReasonerManager rm = mm.getOWLReasonerManager();
            IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(rm);
            if (spec == null) {
                return null;
            }
            OWLAxiom ax = Axioms.build(mm, a);
            OWLOntology working = isolatedClosure(mm.getActiveOntology());
            return new Object[] {spec, ax, working};
        });
        if (snap == null) {
            throw new ToolArgException("No reasoner is selected in Protégé. Use set_reasoner "
                    + "(or the Reasoner menu) to choose one first.");
        }
        IsolatedReasonerSpec spec = (IsolatedReasonerSpec) snap[0];
        OWLAxiom ax = (OWLAxiom) snap[1];
        OWLOntology working = (OWLOntology) snap[2];
        FutureTask<Map<String, Object>> task = new FutureTask<>(() ->
                MissingInferenceAbductionService.diagnose(
                        working, ax, spec.configuredFactory(), maxCandidates, timeout));
        Thread worker = new Thread(task, "protege-mcp-abduction");
        worker.setDaemon(true);
        worker.start();
        try {
            Map<String, Object> raw = task.get(Math.max(timeout, 100) + 5_000L, TimeUnit.MILLISECONDS);
            return JSON.convertValue(raw, DiagnoseMissingInferenceOutput.class);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw new ToolArgException("Missing inference abduction timed out after " + timeout + " ms.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.cancel(true);
            throw new ToolArgException("Missing inference abduction interrupted.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            Map<String, Object> dtDetails =
                    io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.detailsFor(cause);
            if (!dtDetails.isEmpty()) {
                throw new ToolArgException("unsupported_datatype",
                        io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.formatMessage(
                                "Abduction failed", cause),
                        dtDetails, false);
            }
            throw new ToolArgException("Abduction failed: " + cause.getMessage());
        }
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new ReasonerExplanationTools(ctx));
    }

    record ExplainInconsistencyInput(
            @JsonProperty("timeout_ms")
            @Param(description = "Time budget in ms for the whole search (default 60000). On expiry the current still-inconsistent axiom set is returned with minimal=false.")
            Integer timeoutMs,

            @JsonProperty("include_derivation_steps")
            @Param(description = "Include ordered derivation steps over the inconsistent axiom set (default false).")
            Boolean includeDerivationSteps,

            @JsonProperty("include_repair_candidates")
            @Param(description = "Include blast-radius-ranked minimal repair candidates (default false).")
            Boolean includeRepairCandidates) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExplainInconsistencyOutput(
            @Param(required = true, description = "True when the ontology is inconsistent.")
            boolean inconsistent,

            @Param(required = true, description = "Reasoner name used for the consistency probes.")
            String reasoner,

            @Param(description = "True when the returned inconsistent subset is fully minimized.")
            Boolean minimal,

            @JsonProperty("consistency_checks")
            @Param(description = "Number of reasoner consistency probes executed.")
            Integer consistencyChecks,

            @JsonProperty("axiom_count")
            @Param(description = "Total number of axioms in the found inconsistent subset.")
            Integer axiomCount,

            @Param(jsonDepth = 3, description = "Rendered axioms forming the inconsistent subset (capped at 100).")
            Map<String, Object> justification,

            @JsonProperty("justification_truncated")
            @Param(description = "True when the rendered justification list was capped.")
            Boolean justificationTruncated,

            @JsonProperty("derivation_steps")
            @Param(description = "Ordered derivation steps when include_derivation_steps=true and justification is minimal and untruncated.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> derivationSteps,

            @JsonProperty("repair_candidates")
            @Param(description = "Blast-radius-ranked repair candidates when include_repair_candidates=true and justification is minimal and untruncated.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> repairCandidates,

            @JsonProperty("diagnostics_skipped")
            @Param(description = "Reason why derivation_steps/repair_candidates were skipped.")
            String diagnosticsSkipped,

            @JsonProperty("reasoner_configuration")
            @Param(jsonDepth = 3, description = "Isolated reasoner configuration metadata.")
            Map<String, Object> reasonerConfiguration,

            @Param(required = true, description = "Explanation note about minimality and scope.")
            String note) {
    }

    @Override
    public GetExplanationsOutput getExplanations(GetExplanationsInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
        return Tools.unwrap(getExplanationsResult(ctx, a), GetExplanationsOutput.class);
    }

    private static CallToolResult getExplanationsResult(ToolContext ctx, Map<String, Object> a) {
                    boolean includeJustifications = Tools.optBool(a, "include_justifications", true);
                    boolean diagnoseMissing = Tools.optBool(a, "diagnose_missing", false);
                    if (!includeJustifications) {
                        return ReasonerTools.guardInconsistency("get_explanations",
                                () -> ctx.access().compute(mm ->
                                        Tools.ok(explainEntailment(mm, ReasonerTools.requireReasoner(mm),
                                                Axioms.build(mm, a), diagnoseMissing))));
                    }
                    String axiomType = Tools.reqString(a, "axiom_type").toLowerCase();
                    if (!EXPLAINABLE_AXIOM_TYPES.contains(axiomType)) {
                        int fallbackTimeout = Tools.optInt(a, "timeout_ms", 60_000);
                        return ReasonerTools.guardInconsistency("get_explanations",
                                () -> ctx.access().compute(mm -> {
                                    OWLReasoner r = ReasonerTools.requireReasoner(mm);
                                    OWLAxiom ax = Axioms.build(mm, a);
                                    boolean nonLogical = !ax.isLogicalAxiom();
                                    boolean present = nonLogical
                                            ? isAssertedInClosure(mm.getActiveOntology(), ax)
                                            : r.isEntailed(ax);
                                    return Tools.ok(structuralExplanation(mm, ax, axiomType,
                                            present, nonLogical));
                                }, fallbackTimeout));
                    }
                    int max = Tools.optInt(a, "max", 3);
                    int timeout = Tools.optInt(a, "timeout_ms", 60_000);
                    boolean includeDerivationSteps = Tools.optBool(a, "include_derivation_steps", false);
                    boolean includeRepairCandidates = Tools.optBool(a, "include_repair_candidates", false);
                    return ReasonerTools.guardInconsistency("get_explanations", () -> {
                        Object[] snap = ctx.access().compute(mm -> {
                            OWLReasonerManager rm = mm.getOWLReasonerManager();
                            IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(rm);
                            if (spec == null) {
                                return null;
                            }
                            OWLAxiom ax = Axioms.build(mm, a);
                            // Isolate the search from Protégé's live model: the multi-justification (HST)
                            // search transiently removes/re-adds real axioms via the ontology's manager,
                            // which would otherwise land on Protégé's undo stack and dirty-state and leak a
                            // throwaway debugging ontology into the live manager. Run over a private copy of
                            // the active ontology's imports closure instead — all churn and the temporary
                            // reasoners then live in a manager we discard.
                            OWLOntology working = isolatedClosure(mm.getActiveOntology());
                            return new Object[] {spec, ax, working};
                        });
                        if (snap == null) {
                            return Tools.error("No reasoner is selected in Protégé. Use set_reasoner "
                                    + "(or the Reasoner menu) to choose one first.");
                        }
                        IsolatedReasonerSpec spec = (IsolatedReasonerSpec) snap[0];
                        OWLAxiom ax = (OWLAxiom) snap[1];
                        OWLOntology working = (OWLOntology) snap[2];
                        ReasonerTools.TrackingReasonerFactory tracking = new ReasonerTools.TrackingReasonerFactory(
                                spec.configuredFactory());
                        FutureTask<Set<Set<OWLAxiom>>> task = new FutureTask<>(() -> {
                            try {
                                DefaultExplanationGenerator gen = new DefaultExplanationGenerator(
                                        working.getOWLOntologyManager(), tracking, working,
                                        new SilentExplanationProgressMonitor());
                                return max > 0 ? gen.getExplanations(ax, max)
                                        : gen.getExplanations(ax);
                            } finally {
                                tracking.disposeAll();
                            }
                        });
                        Thread worker = new Thread(task, "protege-mcp-isolated-explanation");
                        worker.setDaemon(true);
                        worker.start();
                        Set<Set<OWLAxiom>> explanations;
                        try {
                            explanations = task.get(Math.max(timeout, 1), TimeUnit.MILLISECONDS);
                        } catch (TimeoutException e) {
                            task.cancel(true);
                            tracking.cancel();
                            return Tools.error("Explanation search timed out after " + timeout
                                    + " ms; the private search was cancelled — its reasoners were "
                                    + "interrupted and further reasoner creation refused — and no "
                                    + "live state was changed.");
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            task.cancel(true);
                            tracking.cancel();
                            return Tools.error("Explanation search was interrupted; the private "
                                    + "search was cancelled and no live state was changed.");
                        } catch (ExecutionException e) {
                            Throwable cause = e.getCause();
                            Throwable root = cause == null ? e : cause;
                            Map<String, Object> dtDetails =
                                    io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.detailsFor(root);
                            if (!dtDetails.isEmpty()) {
                                throw new ToolArgException("unsupported_datatype",
                                        io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.formatMessage(
                                                "Explanation search failed", root),
                                        dtDetails, false);
                            }
                            if (cause instanceof RuntimeException) {
                                throw (RuntimeException) cause;
                            }
                            throw new ToolArgException("Explanation search failed: "
                                    + (cause == null || cause.getMessage() == null
                                            ? (cause == null ? e.getClass().getSimpleName()
                                                    : cause.getClass().getSimpleName())
                                            : cause.getMessage()));
                        }
                        return ctx.access().compute(mm -> {
                            Map<String, Object> result = explanationsJson(mm, ax, explanations,
                                    diagnoseMissing, includeDerivationSteps, includeRepairCandidates);
                            Map<String, Object> configuration = spec.metadata(
                                    org.semanticweb.owlapi.reasoner.BufferingMode.NON_BUFFERING);
                            if (spec.selectedBuffering()
                                    != org.semanticweb.owlapi.reasoner.BufferingMode.NON_BUFFERING) {
                                configuration.put("buffering_caveat", "The OWLAPI explanation algorithm "
                                        + "requires a non-buffering reasoner while it adds/removes axioms; "
                                        + "the selected plugin configuration is preserved, but its recommended "
                                        + "buffering mode cannot be used for this operation.");
                            }
                            result.put("reasoner_configuration", configuration);
                            return Tools.ok(result);
                        }, timeout);
                    });
    }

    @McpTool(
            tool = BuiltInTool.EXPLAIN_INCONSISTENCY,
            title = "Explain Inconsistency",
            description = "Explain WHY the ontology is INCONSISTENT: find a set of asserted "
                    + "logical axioms that together cause the contradiction. The result's "
                    + "'minimal' flag reports whether the set was fully minimized within the time "
                    + "budget (false = still jointly inconsistent, but reduced-not-minimal). Runs "
                    + "the selected reasoner over a private copy of the imports closure (off the "
                    + "UI thread; the live reasoner state is untouched). If the ontology is "
                    + "consistent it says so. Use after run_reasoner reports INCONSISTENT — the "
                    + "other explanation/query tools cannot run over an inconsistent ontology.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public ExplainInconsistencyOutput explainInconsistency(ExplainInconsistencyInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
        int timeout = Tools.optInt(a, "timeout_ms", 60_000);
        boolean includeDerivationSteps = Tools.optBool(a, "include_derivation_steps", false);
        boolean includeRepairCandidates = Tools.optBool(a, "include_repair_candidates", false);
        // Phase 1 (EDT): capture the selected factory + a private closure snapshot.
        Object[] snap = ctx.access().compute(mm -> {
            OWLReasonerManager rm = mm.getOWLReasonerManager();
            IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(rm);
            if (spec == null) {
                return null;
            }
            return new Object[] {
                    spec,
                    isolatedClosure(mm.getActiveOntology())
            };
        });
        if (snap == null) {
            throw new ToolArgException("No reasoner is selected in Protégé. Use set_reasoner "
                    + "(or the Reasoner menu) to choose one first.");
        }
        IsolatedReasonerSpec spec = (IsolatedReasonerSpec) snap[0];
        OWLOntology working = (OWLOntology) snap[1];
        // Phase 2 (off the EDT): the contraction search — many fresh reasoners over
        // throwaway subsets; would freeze the UI if run in a compute.
        ReasonerTools.InconsistencySearch s = findInconsistentSubset(working, spec, timeout);
        // Phase 3 (EDT): render with Protégé's (non-thread-safe) entity renderer.
        CallToolResult result = ctx.access().compute(mm -> {
            Map<String, Object> res = inconsistencyJson(mm, s, spec.reasonerName(),
                    includeDerivationSteps, includeRepairCandidates);
            res.put("reasoner_configuration", spec.metadata(spec.selectedBuffering()));
            return Tools.ok(res);
        });
        return Tools.unwrap(result, ExplainInconsistencyOutput.class);
    }

    static OWLOntology isolatedClosure(OWLOntology active) {
        Set<OWLAxiom> axioms = new HashSet<>();
        for (OWLOntology o : active.getImportsClosure()) {
            axioms.addAll(o.getAxioms());
        }
        OWLOntologyManager priv = OwlManagers.create();
        try {
            return priv.createOntology(axioms);
        } catch (OWLOntologyCreationException e) {
            throw new ToolArgException("Could not prepare an explanation workspace: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    static Map<String, Object> explanationsJson(OWLModelManager mm, OWLAxiom ax,
            Set<Set<OWLAxiom>> explanations) {
        return explanationsJson(mm, ax, explanations, false, false, false);
    }

    private static Map<String, Object> explanationsJson(OWLModelManager mm, OWLAxiom ax,
            Set<Set<OWLAxiom>> explanations, boolean diagnoseMissing,
            boolean includeDerivationSteps, boolean includeRepairCandidates) {
        OWLOntology active = mm.getActiveOntology();
        Set<OWLOntology> closure = active.getImportsClosure();
        List<Map<String, Object>> justifications = new ArrayList<>();
        for (Set<OWLAxiom> justification : explanations) {
            List<Map<String, Object>> axioms = new ArrayList<>();
            for (OWLAxiom jx : justification) {
                axioms.add(Tools.axiomJson(mm, jx));
            }
            axioms.sort(java.util.Comparator.comparing(a -> String.valueOf(a.get("rendering"))));
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("size", justification.size());
            j.put("axioms", axioms);
            if (includeDerivationSteps) {
                j.put("derivation_steps",
                        io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                                .buildDerivationSteps(justification, closure));
            }
            justifications.add(j);
        }
        Tools.Json out = Tools.json()
                .put("axiom", Tools.axiomJson(mm, ax))
                .put("entailed", !explanations.isEmpty())
                .put("justification_count", explanations.size())
                .put("justifications", justifications);
        if (explanations.isEmpty() && diagnoseMissing) {
            out.put("missing_entailment_diagnosis",
                    io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                            .diagnoseMissingEntailment(active, ax));
        }
        if (!explanations.isEmpty() && includeRepairCandidates) {
            out.put("repair_candidates",
                    io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                            .proposeRepairCandidates(new ArrayList<>(explanations), active));
        }
        return out.map();
    }

    /**
     * The fallback for an axiom_type the justification generator cannot handle: report whether the
     * reasoner entails the axiom and, when it does, the asserted logical axioms in the imports closure
     * that mention the same entities — a structural neighbourhood to inspect, explicitly NOT a minimal
     * justification. (The clarkparsia SatisfiabilityConverter only converts the {@link
     * #EXPLAINABLE_AXIOM_TYPES}; other entailments would otherwise get no answer at all.)
     */
    static Map<String, Object> structuralExplanation(OWLModelManager mm, OWLAxiom ax,
            String axiomType, boolean entailed) {
        return structuralExplanation(mm, ax, axiomType, entailed, !ax.isLogicalAxiom());
    }

    static Map<String, Object> structuralExplanation(OWLModelManager mm, OWLAxiom ax,
            String axiomType, boolean entailed, boolean nonLogical) {
        Tools.Json json = Tools.json()
                .put("axiom", Tools.axiomJson(mm, ax))
                .put("entailed", entailed)
                .put("justification_available", false);
        if (nonLogical) {
            json.put("non_logical", true);
            json.put("asserted", entailed);
            json.put("note", "OWL logical entailment is vacuous for non-logical axiom_type '"
                    + axiomType + "'; 'entailed'/'asserted' reports asserted presence in the "
                    + "imports closure instead of delegating to the reasoner.");
        } else {
            json.put("note", "No minimal justification is available for axiom_type '" + axiomType
                    + "' (the explanation generator supports only: "
                    + String.join(", ", EXPLAINABLE_AXIOM_TYPES) + "). "
                    + (entailed
                            ? "The axiom is entailed; 'related_axioms' lists the asserted axioms "
                                    + "that mention the same entities — a structural neighbourhood to "
                                    + "inspect, not a minimal justification."
                            : "The axiom is NOT entailed, so there is nothing to justify."));
        }
        if (entailed && !nonLogical) {
            Set<OWLAxiom> related = relatedAssertedAxioms(mm.getActiveOntology(), ax);
            json.put("related_axioms", Tools.axiomList(mm, related, RELATED_AXIOM_SAMPLE));
        }
        return json.map();
    }

    private static boolean isAssertedInClosure(OWLOntology active, OWLAxiom ax) {
        for (OWLOntology ont : active.getImportsClosure()) {
            if (ont.containsAxiomIgnoreAnnotations(ax)) {
                return true;
            }
        }
        return false;
    }

    /** Structural-context sample sizes: how many referencing axioms to collect / to render. */
    private static final int RELATED_AXIOM_SAMPLE = 50;
    private static final int RELATED_AXIOM_CAP = 500;

    /**
     * Asserted logical axioms across the imports closure that reference any entity in {@code ax}, capped
     * at {@link #RELATED_AXIOM_CAP}. The cap is on the COLLECTION (not just the rendered sample) so a
     * heavily-referenced entity in a large closure cannot make the on-EDT rendering cost proportional to
     * its full referencing set — this is a best-effort neighbourhood, not an exhaustive listing.
     */
    static Set<OWLAxiom> relatedAssertedAxioms(OWLOntology active, OWLAxiom ax) {
        Set<OWLAxiom> out = new LinkedHashSet<>();
        for (OWLEntity e : ax.getSignature()) {
            if (e.isBuiltIn()) {
                continue;
            }
            for (OWLOntology o : active.getImportsClosure()) {
                for (OWLAxiom ref : o.getReferencingAxioms(e)) {
                    if (ref.isLogicalAxiom()) {
                        out.add(ref);
                        if (out.size() >= RELATED_AXIOM_CAP) {
                            return out;
                        }
                    }
                }
            }
        }
        return out;
    }

    // ---- Reasoner-backed cores, split out with the reasoner injected so they can be exercised
    // ---- headless against an OWL API StructuralReasoner (see the *_internal tests). Each returns the
    // ---- raw result map; the tool bodies wrap it with Tools.ok(...) exactly as Json.result() would.

    /** Unsatisfiable (≡ owl:Nothing) classes as {@code {count, items, coherent}}. */
    /** Whether the reasoner entails {@code ax}, as {@code {entailed, axiom}}. */
    static Map<String, Object> explainEntailment(OWLModelManager mm, OWLReasoner r, OWLAxiom ax) {
        return explainEntailment(mm, r, ax, false);
    }

    static Map<String, Object> explainEntailment(OWLModelManager mm, OWLReasoner r, OWLAxiom ax,
            boolean diagnoseMissing) {
        if (!ax.isLogicalAxiom()) {
            boolean asserted = isAssertedInClosure(mm.getActiveOntology(), ax);
            return Tools.json()
                    .put("entailed", asserted)
                    .put("asserted", asserted)
                    .put("non_logical", true)
                    .put("axiom", Tools.axiomJson(mm, ax))
                    .put("note", "OWL logical entailment is vacuous for non-logical axioms "
                            + "(annotations and declarations); 'entailed'/'asserted' reflects "
                            + "asserted presence in the imports closure.")
                    .map();
        }
        boolean entailed = r.isEntailed(ax);
        Tools.Json out = Tools.json()
                .put("entailed", entailed)
                .put("axiom", Tools.axiomJson(mm, ax));
        if (!entailed && diagnoseMissing) {
            out.put("missing_entailment_diagnosis",
                    io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                            .diagnoseMissingEntailment(mm.getActiveOntology(), ax));
        }
        return out.map();
    }

    /** Fast-pruning window count: candidates are dropped in chunks of size/N before one-by-one. */
    private static final int FAST_PRUNE_WINDOWS = 20;
    /** How many justification axioms to render (a MINIMAL set is far smaller in practice). */
    private static final int INCONSISTENCY_RENDER_CAP = 100;

    /**
     * Contraction-only search for a minimal inconsistent subset of {@code working}'s logical
     * axioms. Uses {@code OWLReasoner.isConsistent()} as the sole oracle — the one query reasoners
     * answer over an inconsistent ontology without throwing {@link InconsistentOntologyException}
     * (the clarkparsia black-box generator cannot be used here: its very first satisfiability
     * probe throws). Correctness rests on monotonicity — every subset of a consistent set is
     * consistent — so an axiom verified droppable/necessary against the current candidate set
     * stays so for every later, smaller set; one fast window pass plus one one-by-one pass
     * therefore yields a genuinely minimal set. Time-bounded: on expiry the current (still
     * jointly inconsistent) candidates are returned with {@code minimal=false}.
     */
    static ReasonerTools.InconsistencySearch findInconsistentSubset(OWLOntology working,
            OWLReasonerFactory factory, long budgetMs) {
        return findInconsistentSubset(working,
                ontology -> factory.createNonBufferingReasoner(ontology), budgetMs);
    }

    /** Configuration-equivalent production path for isolated inconsistency probes. */
    static ReasonerTools.InconsistencySearch findInconsistentSubset(OWLOntology working,
            IsolatedReasonerSpec spec, long budgetMs) {
        return findInconsistentSubset(working, spec::create, budgetMs);
    }

    private static ReasonerTools.InconsistencySearch findInconsistentSubset(OWLOntology working,
            ReasonerCreator creator, long budgetMs) {
        long deadline = System.nanoTime() + budgetMs * 1_000_000L;
        OWLOntologyManager mgr = working.getOWLOntologyManager();
        ReasonerTools.InconsistencySearch s = new ReasonerTools.InconsistencySearch();
        List<OWLAxiom> current = new ArrayList<>(working.getLogicalAxioms());
        // The INITIAL full-set probe must not swallow a reasoner failure: answering "consistent —
        // nothing to explain" about an ontology the reasoner could not even evaluate is a wrong
        // verdict (e.g. HermiT throwing on a SWRL built-in atom). Inside the prune loops a throw
        // only means "keep the chunk" — conservative and correct — so those stay swallowed.
        if (!subsetInconsistent(mgr, creator, current, s, true)) {
            s.consistent = true;
            return s;
        }
        // Fast pruning: drop window-sized chunks whose removal keeps the rest inconsistent.
        int window = Math.max(current.size() / FAST_PRUNE_WINDOWS, 1);
        if (window > 1) {
            for (int i = 0; i < current.size();) {
                if (System.nanoTime() > deadline) {
                    s.axioms = current;
                    return s;
                }
                int end = Math.min(i + window, current.size());
                List<OWLAxiom> rest = new ArrayList<>(current.subList(0, i));
                rest.addAll(current.subList(end, current.size()));
                if (subsetInconsistent(mgr, creator, rest, s, false)) {
                    current = rest;            // chunk dropped; next chunk now starts at i
                } else {
                    i = end;                   // chunk (partly) needed; keep and move on
                }
            }
        }
        // Slow pruning: drop axioms one by one; what survives a full pass is minimal.
        for (int i = 0; i < current.size();) {
            if (System.nanoTime() > deadline) {
                s.axioms = current;
                return s;
            }
            List<OWLAxiom> rest = new ArrayList<>(current);
            rest.remove(i);
            if (subsetInconsistent(mgr, creator, rest, s, false)) {
                current = rest;
            } else {
                i++;
            }
        }
        s.minimal = true;
        s.axioms = current;
        return s;
    }

    /**
     * Whether {@code axioms} alone are inconsistent under a fresh reasoner over a throwaway
     * ontology. On a reasoner failure: with {@code rethrowFailure} the error surfaces as a
     * {@link ToolArgException} (the initial full-set probe, where a swallow would misreport
     * "consistent"); without it the failure counts as consistent — conservative: the caller then
     * keeps the axioms it tried to drop, preserving the candidate set's inconsistency invariant.
     */
    private static boolean subsetInconsistent(OWLOntologyManager mgr, ReasonerCreator creator,
            Collection<OWLAxiom> axioms, ReasonerTools.InconsistencySearch s, boolean rethrowFailure) {
        s.checks++;
        OWLOntology probe = null;
        OWLReasoner r = null;
        try {
            probe = mgr.createOntology(new LinkedHashSet<>(axioms));
            r = creator.create(probe);
            return !r.isConsistent();
        } catch (OWLOntologyCreationException | RuntimeException e) {
            if (rethrowFailure) {
                throw new ToolArgException("The selected reasoner could not evaluate the ontology: "
                        + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())
                        + ". Choose another reasoner (set_reasoner) and re-run "
                        + "explain_inconsistency.");
            }
            return false;
        } finally {
            if (r != null) {
                try {
                    r.dispose();
                } catch (RuntimeException ignored) {
                    // a broken reasoner must not mask the probe result
                }
            }
            if (probe != null) {
                mgr.removeOntology(probe);
            }
        }
    }

    @FunctionalInterface
    private interface ReasonerCreator {
        OWLReasoner create(OWLOntology ontology);
    }

    /** Render the search outcome (on the EDT — the entity renderer is not thread-safe). */
    static Map<String, Object> inconsistencyJson(OWLModelManager mm, ReasonerTools.InconsistencySearch s,
            String reasonerName) {
        return inconsistencyJson(mm, s, reasonerName, false, false);
    }

    static Map<String, Object> inconsistencyJson(OWLModelManager mm, ReasonerTools.InconsistencySearch s,
            String reasonerName, boolean includeDerivationSteps, boolean includeRepairCandidates) {
        if (s.consistent) {
            return Tools.json()
                    .put("inconsistent", false)
                    .put("reasoner", reasonerName)
                    .put("note", "The ontology (imports closure) is consistent under " + reasonerName
                            + " — there is no inconsistency to explain.")
                    .map();
        }
        // Cap the COLLECTION before rendering, not just the rendered window: axiomList renders
        // every input axiom to build its sort key, and a budget-expired result can still hold
        // thousands of axioms — rendering them all would stall the EDT (mirrors
        // relatedAssertedAxioms' collection cap). The true size is reported as axiom_count.
        boolean truncated = s.axioms.size() > INCONSISTENCY_RENDER_CAP;
        List<OWLAxiom> capped = truncated
                ? s.axioms.subList(0, INCONSISTENCY_RENDER_CAP)
                : s.axioms;
        Tools.Json out = Tools.json()
                .put("inconsistent", true)
                .put("reasoner", reasonerName)
                .put("minimal", s.minimal)
                .put("consistency_checks", s.checks)
                .put("axiom_count", s.axioms.size())
                .put("justification", Tools.axiomList(mm,
                        new LinkedHashSet<>(capped), INCONSISTENCY_RENDER_CAP))
                .put("justification_truncated", truncated)
                .put("note", s.minimal
                        ? "A minimal set of asserted logical axioms that are jointly inconsistent: "
                                + "removing any one of them breaks THIS contradiction (others may "
                                + "remain — fix and re-run). Note a reasoner that ignores axioms it "
                                + "does not support (e.g. ELK) minimizes only what it sees."
                        : "The time budget expired before full minimization: the listed axioms are "
                                + "still jointly inconsistent but not necessarily all needed. "
                                + "Re-run with a larger timeout_ms, or extract_module around the "
                                + "suspect terms and diagnose the smaller module.");
        if (truncated) {
            // The listed window is an arbitrary slice: only the full axiom_count set is known to be
            // jointly inconsistent, so say so instead of presenting the slice as the justification.
            out.put("note", out.map().get("note") + " Only the first " + INCONSISTENCY_RENDER_CAP + " of "
                    + s.axioms.size() + " axioms are listed (an arbitrary slice): only the FULL set of "
                    + s.axioms.size() + " axioms is known to be jointly inconsistent, not the listed ones.");
        }
        OWLOntology active = mm.getActiveOntology();
        // Derivation steps and repair candidates are meaningful only for a MINIMAL, complete justification:
        // over an unminimized or capped set every axiom "covers" it, so each would be proposed as a
        // single-axiom repair that generally does not restore consistency.
        boolean sound = s.minimal && !truncated;
        if (includeDerivationSteps && sound) {
            out.put("derivation_steps",
                    io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                            .buildDerivationSteps(new LinkedHashSet<>(capped), active.getImportsClosure()));
        }
        if (includeRepairCandidates && sound) {
            out.put("repair_candidates",
                    io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                            .proposeRepairCandidates(List.of(new LinkedHashSet<>(capped)), active));
        }
        if ((includeDerivationSteps || includeRepairCandidates) && !sound) {
            out.put("diagnostics_skipped", "derivation_steps / repair_candidates are computed only for a "
                    + "minimal, untruncated justification; this result is "
                    + (s.minimal ? "truncated" : "not minimal (the time budget expired)")
                    + ". Re-run with a larger timeout_ms.");
        }
        return out.map();
    }

}
