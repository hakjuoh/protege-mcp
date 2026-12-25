package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.InconsistentOntologyException;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.ReasonerInterruptedException;

import io.github.hakjuoh.protege_mcp.core.qc.SwrlReasonerSupport;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Reasoning tools: select the reasoner, run classification, list unsatisfiable classes, read
 * inferred relations, run DL queries, check entailment, and generate justifications (explanations).
 * All results are JSON objects.
 */
public final class ReasonerTools {

    private ReasonerTools() {
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        ReasonerLifecycleTools.registerRunReasoner(tools, ctx);
        ReasonerQueryTools.registerClassificationQueries(tools, ctx);
        ReasonerExplanationTools.register(tools, ctx);
        ReasonerQueryTools.registerExecuteDlQuery(tools, ctx);
        ReasonerLifecycleTools.registerReasonerManagement(tools, ctx);
    }

    static OWLReasoner requireReasoner(OWLModelManager mm) {
        OWLReasonerManager rm = mm.getOWLReasonerManager();
        ReasonerStatus status = rm.getReasonerStatus();
        if (status == ReasonerStatus.NO_REASONER_FACTORY_CHOSEN) {
            throw new ToolArgException("No reasoner is selected in Protégé (Reasoner menu).");
        }
        if (status == ReasonerStatus.INITIALIZATION_IN_PROGRESS) {
            throw new ToolArgException("reasoner_busy",
                    "Reasoner classification is still running in Protégé "
                            + "(status INITIALIZATION_IN_PROGRESS) — wait for it to finish and retry.",
                    Map.of("reasoner_status", status.name()), true);
        }
        if (!status.isEnableStop()) {
            throw new ToolArgException("The reasoner has no current results — run_reasoner was not called, "
                    + "or the last classification failed and reset to the Null reasoner (check "
                    + "~/.Protege/logs/protege.log). Run run_reasoner first.");
        }
        if (status == ReasonerStatus.OUT_OF_SYNC) {
            // OUT_OF_SYNC also enables Stop but means the buffering reasoner has pending edits and still
            // answers from the last classification — never serve those as current (parity with the
            // headless reasoner_not_classified refusal and ContextTools' results_available=false).
            throw new ToolArgException("The reasoner results are stale — the ontology changed since the last "
                    + "classification (status OUT_OF_SYNC). Run run_reasoner to synchronize, then retry.");
        }
        return mm.getReasoner();
    }

    /** DL-query results (equivalent/super/sub/instances) for the resolved class expression {@code ce}. */
    static boolean isElkReasoner(OWLReasoner r) {
        return isElkName(r.getReasonerName());
    }

    private static boolean isElkName(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).contains("elk");
    }

    /**
     * Advisory for run_reasoner / run_qc_suite when the SELECTED reasoner silently ignores SWRL
     * rules: ELK has no SWRL support, so classification succeeds but every rule-derived inference
     * is missing — invisible unless surfaced (HermiT, by contrast, fails loudly on unsupported
     * built-in atoms, which classification_failed already reports). Returns null when there is
     * nothing to warn about. Matches the selected FACTORY (name and id), not the live reasoner
     * instance — the instance reads "Protégé Null Reasoner" before classification and after a
     * failed one, exactly when this warning matters.
     */
    static String swrlIgnoredWarning(OWLModelManager mm) {
        Set<OWLOntology> closure = mm.getActiveOntology().getImportsClosure();
        int rules = closure.stream().mapToInt(o -> o.getAxiomCount(AxiomType.SWRL_RULE)).sum();
        if (rules == 0) {
            return null;
        }
        OWLReasonerManager rm = mm.getOWLReasonerManager();
        String id = rm.getCurrentReasonerFactoryId();
        String name = null;
        if (id != null) {
            for (ProtegeOWLReasonerInfo info : rm.getInstalledReasonerFactories()) {
                if (id.equals(info.getReasonerId())) {
                    name = info.getReasonerName();
                    break;
                }
            }
        }
        return swrlIgnoredWarning(rules, name, id);
    }

    /** Snapshot-safe counterpart used after the live model boundary has been released. */
    static String swrlIgnoredWarning(Set<OWLOntology> closure, String name, String id) {
        return SwrlReasonerSupport.ignoredWarning(closure, name, id);
    }

    private static String swrlIgnoredWarning(int rules, String name, String id) {
        return SwrlReasonerSupport.ignoredWarning(rules, name, id);
    }

    /** The warning text itself; parameterized so tests need no live reasoner manager. */
    static String swrlIgnoredWarning(int rules, String reasonerName) {
        return SwrlReasonerSupport.ignoredWarning(rules, reasonerName);
    }

    /**
     * Exhaustive subclasses of a (possibly anonymous) class expression, robust to reasoners that
     * under-report complex-expression queries: the reasoner's own non-direct and direct results, plus
     * the transitive descent of each direct subclass (getSubClasses of a NAMED class is reliable even
     * for ELK). owl:Nothing is a subclass of everything, so it is carried through but not descended.
     */
    static Set<OWLClass> completeSubClasses(OWLReasoner r, OWLClassExpression ce) {
        Set<OWLClass> out = new HashSet<>(r.getSubClasses(ce, false).getFlattened());
        for (OWLClass direct : r.getSubClasses(ce, true).getFlattened()) {
            out.add(direct);
            if (!direct.isOWLNothing()) {
                out.addAll(r.getSubClasses(direct, false).getFlattened());
            }
        }
        return out;
    }

    /** Exhaustive superclasses of {@code ce}; the {@link #completeSubClasses} counterpart (ascends). */
    static Set<OWLClass> completeSuperClasses(OWLReasoner r, OWLClassExpression ce) {
        Set<OWLClass> out = new HashSet<>(r.getSuperClasses(ce, false).getFlattened());
        for (OWLClass direct : r.getSuperClasses(ce, true).getFlattened()) {
            out.add(direct);
            if (!direct.isOWLThing()) {
                out.addAll(r.getSuperClasses(direct, false).getFlattened());
            }
        }
        return out;
    }

    /**
     * Run {@code body} and convert the {@link InconsistentOntologyException} reasoners throw for
     * queries over an inconsistent ontology into a pointed, actionable error ({@code what} names
     * the failing tool). Without this, callers get the raw one-line exception and no way forward.
     */

    static CallToolResult guardInconsistency(String what,
            Supplier<CallToolResult> body) {
        try {
            return body.get();
        } catch (InconsistentOntologyException e) {
            return Tools.error("The ontology is INCONSISTENT, so " + what + " cannot run (an "
                    + "inconsistent ontology entails everything, and reasoners refuse such "
                    + "queries). Run explain_inconsistency to find a minimal set of axioms "
                    + "causing the contradiction.");
        }
    }


    // Delegation seams for ReasonerQueryTools (kept so package-private tests
    // calling ReasonerTools.<helper> keep working unmodified).
    static Map<String, Object> unsatisfiableClasses(OWLModelManager mm, OWLReasoner r) {
        return ReasonerQueryTools.unsatisfiableClasses(mm, r);
    }

    static Map<String, Object> unsatisfiableClasses(OWLModelManager mm, OWLReasoner r,
            boolean classifyRootCauses) {
        return ReasonerQueryTools.unsatisfiableClasses(mm, r, classifyRootCauses);
    }

    static Map<String, Object> inferredRelation(OWLModelManager mm, OWLReasoner r, String entity,
            String rel, boolean direct) {
        return ReasonerQueryTools.inferredRelation(mm, r, entity, rel, direct);
    }

    static String normalizeRelation(String raw, String defaultValue, String... allowed) {
        return ReasonerQueryTools.normalizeRelation(raw, defaultValue, allowed);
    }

    static Map<String, Object> dlQuery(OWLModelManager mm, OWLReasoner r, String query,
            OWLClassExpression ce, String rel, boolean direct, boolean complete) {
        return ReasonerQueryTools.dlQuery(mm, r, query, ce, rel, direct, complete);
    }

    // Delegation seams for ReasonerExplanationTools (kept so package-private and
    // reflection tests calling ReasonerTools keep working unmodified).
    @SuppressWarnings("unused")
    private static final Set<String> EXPLAINABLE_AXIOM_TYPES =
            ReasonerExplanationTools.EXPLAINABLE_AXIOM_TYPES;

    @SuppressWarnings("unused")
    private static OWLOntology isolatedClosure(OWLOntology active) {
        return ReasonerExplanationTools.isolatedClosure(active);
    }

    @SuppressWarnings("unused")
    private static Map<String, Object> explanationsJson(OWLModelManager mm, OWLAxiom ax,
            Set<Set<OWLAxiom>> explanations) {
        return ReasonerExplanationTools.explanationsJson(mm, ax, explanations);
    }

    static Map<String, Object> structuralExplanation(OWLModelManager mm, OWLAxiom ax,
            String axiomType, boolean entailed) {
        return ReasonerExplanationTools.structuralExplanation(mm, ax, axiomType, entailed);
    }

    static Map<String, Object> structuralExplanation(OWLModelManager mm, OWLAxiom ax,
            String axiomType, boolean entailed, boolean nonLogical) {
        return ReasonerExplanationTools.structuralExplanation(mm, ax, axiomType, entailed, nonLogical);
    }

    static Set<OWLAxiom> relatedAssertedAxioms(OWLOntology active, OWLAxiom ax) {
        return ReasonerExplanationTools.relatedAssertedAxioms(active, ax);
    }

    static Map<String, Object> explainEntailment(OWLModelManager mm, OWLReasoner r, OWLAxiom ax) {
        return ReasonerExplanationTools.explainEntailment(mm, r, ax);
    }

    static Map<String, Object> explainEntailment(OWLModelManager mm, OWLReasoner r, OWLAxiom ax,
            boolean diagnoseMissing) {
        return ReasonerExplanationTools.explainEntailment(mm, r, ax, diagnoseMissing);
    }

    /** Outcome of {@link #findInconsistentSubset}: a still-inconsistent axiom set, or 'consistent'. */
    static class InconsistencySearch {
        boolean consistent;
        boolean minimal;
        int checks;
        List<OWLAxiom> axioms = new ArrayList<>();
    }

    /**
     * Tracks reasoners hidden inside the OWLAPI explanation engine so timeout cleanup is possible.
     */
    static class TrackingReasonerFactory
            extends io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory {
        TrackingReasonerFactory(OWLReasonerFactory delegate) {
            super(delegate, () -> new ReasonerInterruptedException(
                    "The private explanation search was cancelled; it may not create further reasoners."));
        }
    }

    static InconsistencySearch findInconsistentSubset(OWLOntology working,
            IsolatedReasonerSpec spec, long budgetMs) {
        return ReasonerExplanationTools.findInconsistentSubset(working, spec, budgetMs);
    }

    static InconsistencySearch findInconsistentSubset(OWLOntology working,
            OWLReasonerFactory factory, long budgetMs) {
        return ReasonerExplanationTools.findInconsistentSubset(working, factory, budgetMs);
    }

    static Map<String, Object> inconsistencyJson(OWLModelManager mm, InconsistencySearch s,
            String reasonerName) {
        return ReasonerExplanationTools.inconsistencyJson(mm, s, reasonerName);
    }

    static Map<String, Object> inconsistencyJson(OWLModelManager mm, InconsistencySearch s,
            String reasonerName, boolean includeDerivationSteps, boolean includeRepairCandidates) {
        return ReasonerExplanationTools.inconsistencyJson(mm, s, reasonerName,
                includeDerivationSteps, includeRepairCandidates);
    }
}
