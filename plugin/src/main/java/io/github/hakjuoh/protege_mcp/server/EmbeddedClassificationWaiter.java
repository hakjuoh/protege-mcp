package io.github.hakjuoh.protege_mcp.server;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.github.hakjuoh.protege_mcp.core.owl.PrecomputedInferenceType;

import org.protege.editor.owl.model.event.EventType;
import org.protege.editor.owl.model.event.OWLModelManagerListener;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

/**
 * Drives a classification and waits for it to finish.
 *
 * <p>{@code classifyAsynchronously} returns immediately (a background "Classification Thread"), so
 * we register an {@link OWLModelManagerListener}, start classification, and block off-EDT on a
 * {@link CountDownLatch} that the {@code ONTOLOGY_CLASSIFIED} event (delivered on the EDT) counts
 * down — never blocking the EDT itself. A bounded wait keeps a hung reasoner from hanging the tool.
 */
public final class EmbeddedClassificationWaiter {

    private EmbeddedClassificationWaiter() {
    }

    /**
     * Classify and wait, returning a structured result object. On a started run:
     * {@code {started:true, completed, classification_failed, reasoner, status, inconsistent,
     * unsatisfiable_count?, message}}. {@code classification_failed} is true when a run that signalled
     * completion left the reasoner UNINITIALIZED — Protégé caught a reasoner-factory exception and reset
     * to the Null reasoner (the exception is only in the Protégé log). If classification could not be
     * started (no reasoner, or one already running) the result is the shorter {@code {started:false, message}}.
     */
    public static Map<String, Object> runAndWait(OntologyAccess access, long timeoutMillis) {
        return runAndWait(access, timeoutMillis, EnumSet.allOf(InferenceType.class), false);
    }

    public static Map<String, Object> runAndWait(
            OntologyAccess access, long timeoutMillis, Set<InferenceType> inferenceTypes) {
        return runAndWait(access, timeoutMillis, inferenceTypes, true);
    }

    private static Map<String, Object> runAndWait(
            OntologyAccess access,
            long timeoutMillis,
            Set<InferenceType> inferenceTypes,
            boolean includeInferenceTypes) {
        EnumSet<InferenceType> effectiveTypes = (inferenceTypes == null || inferenceTypes.isEmpty())
                ? EnumSet.allOf(InferenceType.class)
                : EnumSet.copyOf(inferenceTypes);
        CountDownLatch latch = new CountDownLatch(1);
        OWLModelManagerListener listener = event -> {
            if (event.isType(EventType.ONTOLOGY_CLASSIFIED)) {
                latch.countDown();
            }
        };

        // Protégé classifies whichever ontology is active when this starts, but reports status and
        // unsatisfiable classes for whatever is active when asked: remember which one we classified.
        java.util.concurrent.atomic.AtomicReference<Object> classified =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<ReasonerStatus> statusBeforeStart =
                new java.util.concurrent.atomic.AtomicReference<>();
        Boolean started = access.compute(mm -> {
            OWLReasonerManager rm = mm.getOWLReasonerManager();
            statusBeforeStart.set(rm.getReasonerStatus());
            classified.set(mm.getActiveOntology());
            mm.addListener(listener);
            boolean ok = rm.classifyAsynchronously(effectiveTypes);
            if (!ok) {
                mm.removeListener(listener);
            }
            return ok;
        });

        if (started == null || !started) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("started", false);
            ReasonerStatus before = statusBeforeStart.get();
            if (before == ReasonerStatus.INITIALIZATION_IN_PROGRESS) {
                result.put("in_progress", true);
                result.put("status", before.name());
                result.put("message", "Classification is already running in Protégé "
                        + "(status INITIALIZATION_IN_PROGRESS) — wait for it to finish and retry.");
            } else {
                result.put("message", "Could not start classification — no reasoner is selected, "
                        + "or one is already running.");
            }
            return result;
        }

        boolean completed;
        try {
            completed = latch.await(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            completed = false;
        }
        final boolean done = completed;

        return access.compute(mm -> {
            mm.removeListener(listener);
            OWLReasonerManager rm = mm.getOWLReasonerManager();
            if (classified.get() != mm.getActiveOntology()) {
                // Fail closed rather than report the OTHER ontology's status / unsatisfiable classes.
                Map<String, Object> changed = new LinkedHashMap<>();
                changed.put("started", true);
                changed.put("completed", false);
                changed.put("classification_failed", false);
                changed.put("reasoner", rm.getCurrentReasonerName());
                changed.put("status", "UNKNOWN");
                if (includeInferenceTypes) {
                    changed.put("inference_types", PrecomputedInferenceType.toWireNames(effectiveTypes));
                }
                changed.put("inconsistent", false);
                changed.put("message", "The active ontology changed while classification was running, so "
                        + "the result cannot be attributed to the ontology that was classified. Re-run "
                        + "run_reasoner on the ontology you want.");
                return changed;
            }
            ReasonerStatus status = rm.getReasonerStatus();
            // A classification we started (started==true ⇒ a factory was selected) that signalled
            // completion but left the reasoner UNINITIALIZED means Protégé's ClassificationRunner caught
            // an exception from the reasoner factory and silently reset the ontology's reasoner to the
            // Null reasoner (the real exception — e.g. "HermiT does not support SWRL built-in atoms" — is
            // logged to ~/.Protege/logs/protege.log only). Flag it so callers report an error instead of a
            // benign-looking Null-reasoner no-op.
            boolean classificationFailed = done && status == ReasonerStatus.REASONER_NOT_INITIALIZED;
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("started", true);
            result.put("completed", done);
            result.put("classification_failed", classificationFailed);
            result.put("reasoner", rm.getCurrentReasonerName());
            result.put("status", String.valueOf(status));
            if (includeInferenceTypes) {
                result.put("inference_types", PrecomputedInferenceType.toWireNames(effectiveTypes));
            }
            result.put("inconsistent", status == ReasonerStatus.INCONSISTENT);
            StringBuilder message = new StringBuilder();
            if (!done) {
                message.append("Classification did not signal completion within ").append(timeoutMillis)
                        .append(" ms. ");
            }
            if (classificationFailed) {
                message.append("Classification FAILED: the reasoner rejected the ontology and was reset "
                        + "to the Null reasoner (a common cause is a SWRL rule using a built-in atom, which "
                        + "HermiT does not support). See ~/.Protege/logs/protege.log for the exact reasoner "
                        + "exception. ");
            }
            message.append("Reasoner: ").append(rm.getCurrentReasonerName())
                    .append(". Status: ").append(status).append('.');
            if (status == ReasonerStatus.INCONSISTENT) {
                message.append(" The ontology is INCONSISTENT — run explain_inconsistency to find "
                        + "a minimal set of axioms causing the contradiction.");
            } else if (status.isEnableStop() && effectiveTypes.contains(InferenceType.CLASS_HIERARCHY)) {
                // Only when the class hierarchy was precomputed: HermiT's getUnsatisfiableClasses() classifies
                // the classes itself, so asking after a subset run (e.g. only object_property_hierarchy) would
                // run the very classification the caller skipped synchronously on the Swing EDT and freeze it.
                try {
                    OWLReasoner reasoner = mm.getReasoner();
                    int unsat = reasoner.getUnsatisfiableClasses().getEntitiesMinusBottom().size();
                    result.put("unsatisfiable_count", unsat);
                    message.append(" Unsatisfiable classes: ").append(unsat).append('.');
                } catch (RuntimeException ignored) {
                    // reasoner may be unable to answer (e.g. mid-state); status line is enough
                }
            }
            if (status.isEnableStop() && !effectiveTypes.contains(InferenceType.CLASS_HIERARCHY)) {
                message.append(" Unsatisfiable classes were not counted because class_hierarchy was not among "
                        + "the requested inference types.");
            }
            result.put("message", message.toString());
            return result;
        });
    }
}
