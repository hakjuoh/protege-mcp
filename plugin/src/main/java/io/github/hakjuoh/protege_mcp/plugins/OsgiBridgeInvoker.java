package io.github.hakjuoh.protege_mcp.plugins;

import java.lang.reflect.InvocationTargetException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.osgi.framework.Bundle;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/**
 * Shared OSGi reflection and isolation helper used by every {@link ExternalPluginBridge}.
 *
 * <p>Provides safe {@link Bundle#loadClass(String)} access (which resolves embedded/private
 * classes inside a target plugin bundle without requiring compile-time {@code Import-Package}),
 * deterministic Thread Context ClassLoader (TCCL) switching for engines such as Drools/KIE,
 * bounded timeout enforcement, and detached OWL ontology snapshotting so external plugins never
 * mutate Protégé's live {@code OWLModelManager} directly.
 */
public final class OsgiBridgeInvoker {

    /** Checked-style runtime failure normalized from reflection, timeout, or external plugin errors. */
    public static final class BridgeInvocationException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final boolean timedOut;

        public BridgeInvocationException(String message, Throwable cause, boolean timedOut) {
            super(message, cause);
            this.timedOut = timedOut;
        }

        public boolean timedOut() {
            return timedOut;
        }
    }

    /** Load a class from an OSGi bundle (resolving both exported and bundle-embedded classes). */
    public Class<?> loadClass(Bundle bundle, String className) throws ClassNotFoundException {
        Objects.requireNonNull(bundle, "bundle");
        Objects.requireNonNull(className, "className");
        return bundle.loadClass(className);
    }

    /**
     * Resolve an invokable {@code public} method declared on a {@code public} class or interface
     * implemented by {@code type}. Avoids {@link IllegalAccessException} when a plugin factory
     * returns a package-private implementation class (such as SWRLAPI's
     * {@code DefaultSWRLRuleAndQueryEngine}) implementing a public API interface.
     */
    public static java.lang.reflect.Method findPublicMethod(Class<?> type, String name,
            Class<?>... params) {
        if (type == null) {
            return null;
        }
        if (java.lang.reflect.Modifier.isPublic(type.getModifiers())) {
            try {
                return type.getMethod(name, params);
            } catch (NoSuchMethodException ignored) {
                // Fall through to interface/superclass walk.
            }
        }
        for (Class<?> iface : type.getInterfaces()) {
            java.lang.reflect.Method m = findPublicMethod(iface, name, params);
            if (m != null) {
                return m;
            }
        }
        return findPublicMethod(type.getSuperclass(), name, params);
    }

    /**
     * Execute {@code task} on a bounded daemon worker thread while temporarily setting the thread's
     * context classloader to {@code classLoader}. Unwraps {@link InvocationTargetException} so
     * callers receive the underlying plugin error message cleanly.
     */
    public <T> T callWithClassLoader(ClassLoader classLoader, long timeoutMs, Callable<T> task) {
        Objects.requireNonNull(task, "task");
        long boundedTimeout = Math.max(100L, timeoutMs);
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "protege-mcp-plugin-bridge");
            t.setDaemon(true);
            return t;
        });
        try {
            Future<T> future = executor.submit(() -> {
                Thread current = Thread.currentThread();
                ClassLoader previous = current.getContextClassLoader();
                if (classLoader != null) {
                    current.setContextClassLoader(classLoader);
                }
                try {
                    return task.call();
                } finally {
                    current.setContextClassLoader(previous);
                }
            });
            return future.get(boundedTimeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new BridgeInvocationException(
                    "External plugin bridge call timed out after " + boundedTimeout + " ms.",
                    e, true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BridgeInvocationException("External plugin bridge call was interrupted.", e, false);
        } catch (ExecutionException e) {
            Throwable cause = unwrap(e.getCause());
            if (cause instanceof BridgeInvocationException bie) {
                throw bie;
            }
            String msg = cause.getMessage() != null && !cause.getMessage().isBlank()
                    ? cause.getClass().getSimpleName() + ": " + cause.getMessage()
                    : cause.getClass().getName();
            throw new BridgeInvocationException(msg, cause, false);
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Create a completely detached {@link OWLOntology} snapshot containing the active ontology's
     * axioms (and optionally all axioms from its imports closure) plus prefix declarations and
     * ontology annotations. External plugin bridges execute against this snapshot so the live
     * Protégé workspace is never mutated unexpectedly.
     */
    public OWLOntology cloneOntologySnapshot(OWLOntology active, boolean includeImports) {
        Objects.requireNonNull(active, "active");
        try {
            OWLOntologyManager detached = OWLManager.createOWLOntologyManager();
            OWLOntologyID id = active.getOntologyID();
            OWLOntology snapshot = id.isAnonymous()
                    ? detached.createOntology()
                    : detached.createOntology(id);
            OWLDocumentFormat sourceFormat = active.getOWLOntologyManager().getOntologyFormat(active);
            OWLDocumentFormat targetFormat = detached.getOntologyFormat(snapshot);
            if (targetFormat instanceof PrefixDocumentFormat targetPrefixes) {
                if (sourceFormat instanceof PrefixDocumentFormat sourcePrefixes) {
                    targetPrefixes.copyPrefixesFrom(sourcePrefixes);
                }
                if (targetPrefixes.getDefaultPrefix() == null) {
                    IRI ontIri = id.getOntologyIRI().orNull();
                    if (ontIri != null) {
                        String base = ontIri.toString();
                        String defaultNs = (base.endsWith("#") || base.endsWith("/")) ? base : base + "#";
                        targetPrefixes.setDefaultPrefix(defaultNs);
                    }
                }
            }
            for (OWLAnnotation ann : active.getAnnotations()) {
                detached.applyChange(new AddOntologyAnnotation(snapshot, ann));
            }
            if (includeImports) {
                Set<OWLOntology> closure = active.getImportsClosure();
                for (OWLOntology member : closure) {
                    detached.addAxioms(snapshot, member.getAxioms());
                    if (!member.equals(active)) {
                        OWLDocumentFormat memberFormat = member.getOWLOntologyManager().getOntologyFormat(member);
                        if (memberFormat instanceof PrefixDocumentFormat mp
                                && detached.getOntologyFormat(snapshot) instanceof PrefixDocumentFormat tp) {
                            for (var entry : mp.getPrefixName2PrefixMap().entrySet()) {
                                if (!tp.containsPrefixMapping(entry.getKey())) {
                                    tp.setPrefix(entry.getKey(), entry.getValue());
                                }
                            }
                        }
                    }
                }
            } else {
                detached.addAxioms(snapshot, active.getAxioms());
            }
            return snapshot;
        } catch (OWLOntologyCreationException e) {
            throw new BridgeInvocationException(
                    "Failed to create isolated ontology snapshot: " + e.getMessage(), e, false);
        }
    }

    /** Human-readable OSGi bundle lifecycle state name. */
    public static String bundleStateName(int state) {
        return switch (state) {
            case Bundle.UNINSTALLED -> "UNINSTALLED";
            case Bundle.INSTALLED -> "INSTALLED";
            case Bundle.RESOLVED -> "RESOLVED";
            case Bundle.STARTING -> "STARTING";
            case Bundle.STOPPING -> "STOPPING";
            case Bundle.ACTIVE -> "ACTIVE";
            default -> "UNKNOWN(" + state + ")";
        };
    }

    /** True when the bundle is in a classloading-capable state (RESOLVED, STARTING, or ACTIVE). */
    public static boolean isUsableBundleState(int state) {
        return state == Bundle.ACTIVE || state == Bundle.STARTING || state == Bundle.RESOLVED;
    }

    /** Extract the ontology IRI if present, else null. */
    public static IRI ontologyIriOrNull(OWLOntology ontology) {
        return ontology.getOntologyID().getOntologyIRI().orNull();
    }

    public static Throwable unwrap(Throwable t) {
        Throwable cur = t;
        while (cur instanceof InvocationTargetException ite && ite.getTargetException() != null) {
            cur = ite.getTargetException();
        }
        return cur == null ? new IllegalStateException("Unknown error") : cur;
    }
}
