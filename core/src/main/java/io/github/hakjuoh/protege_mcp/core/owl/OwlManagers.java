package io.github.hakjuoh.protege_mcp.core.owl;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/**
 * Creates fresh OWL API ontology managers with the thread context classloader (TCCL) temporarily set
 * to the OWL API bundle's classloader so OSGi service-loading resolves cleanly without log noise.
 */
public final class OwlManagers {

    private OwlManagers() {
    }

    /** A fresh {@link OWLOntologyManager}, created with the OWL API bundle classloader as TCCL. */
    public static OWLOntologyManager create() {
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(OWLManager.class.getClassLoader());
            return OWLManager.createOWLOntologyManager();
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    /** A fresh concurrent {@link OWLOntologyManager}, created with the OWL API bundle classloader as TCCL. */
    public static OWLOntologyManager createConcurrent() {
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(OWLManager.class.getClassLoader());
            return OWLManager.createConcurrentOWLOntologyManager();
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }
}
