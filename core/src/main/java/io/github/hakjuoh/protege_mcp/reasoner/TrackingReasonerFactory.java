package io.github.hakjuoh.protege_mcp.reasoner;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

/**
 * Cancellation-aware {@link OWLReasonerFactory} wrapper that tracks every created reasoner so a
 * timed-out or cancelled explanation search can interrupt and dispose all in-flight instances.
 */
public class TrackingReasonerFactory implements OWLReasonerFactory {

    private final OWLReasonerFactory delegate;
    private final Supplier<RuntimeException> cancelledException;
    private final Set<OWLReasoner> instances = ConcurrentHashMap.newKeySet();
    private volatile boolean cancelled;

    public TrackingReasonerFactory(OWLReasonerFactory delegate,
            Supplier<RuntimeException> cancelledException) {
        this.delegate = delegate;
        this.cancelledException = cancelledException;
    }

    @Override
    public String getReasonerName() {
        return delegate.getReasonerName();
    }

    @Override
    public OWLReasoner createReasoner(OWLOntology ontology) {
        failIfCancelled();
        return track(delegate.createReasoner(ontology));
    }

    @Override
    public OWLReasoner createNonBufferingReasoner(OWLOntology ontology) {
        failIfCancelled();
        return track(delegate.createNonBufferingReasoner(ontology));
    }

    @Override
    public OWLReasoner createReasoner(OWLOntology ontology,
            OWLReasonerConfiguration configuration) {
        failIfCancelled();
        return track(delegate.createReasoner(ontology, configuration));
    }

    @Override
    public OWLReasoner createNonBufferingReasoner(OWLOntology ontology,
            OWLReasonerConfiguration configuration) {
        failIfCancelled();
        return track(delegate.createNonBufferingReasoner(ontology, configuration));
    }

    private void failIfCancelled() {
        if (cancelled) {
            throw cancelledException.get();
        }
    }

    private OWLReasoner track(OWLReasoner reasoner) {
        instances.add(reasoner);
        if (cancelled) {
            instances.remove(reasoner);
            interruptQuietly(reasoner);
            disposeQuietly(reasoner);
            failIfCancelled();
        }
        return reasoner;
    }

    public void cancel() {
        cancelled = true;
        for (OWLReasoner reasoner : instances) {
            interruptQuietly(reasoner);
        }
    }

    public void disposeAll() {
        for (OWLReasoner reasoner : instances) {
            disposeQuietly(reasoner);
        }
        instances.clear();
    }

    private static void interruptQuietly(OWLReasoner reasoner) {
        try {
            reasoner.interrupt();
        } catch (RuntimeException ignored) {
            // A non-interruptible reasoner remains confined to the private workspace.
        }
    }

    private static void disposeQuietly(OWLReasoner reasoner) {
        try {
            reasoner.dispose();
        } catch (RuntimeException ignored) {
            // Cleanup must not replace the explanation result.
        }
    }
}
