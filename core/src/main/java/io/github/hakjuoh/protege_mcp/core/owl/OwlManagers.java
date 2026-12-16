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

    /**
     * Placeholder every {@code owl:imports} IRI is redirected to by {@link #createWithoutImportResolution()}.
     * It is a nonexistent local file on purpose: OWLAPI turns a failed read into a (silenced) missing
     * import, whereas a scheme with no document factory (a {@code urn:}) aborts the whole load.
     */
    public static final String INERT_IMPORT_DOCUMENT =
            "file:///nonexistent/protege-mcp-import-resolution-disabled.owl";

    /**
     * A fresh manager that never dereferences {@code owl:imports}: every import IRI is mapped to
     * {@link #INERT_IMPORT_DOCUMENT}, so loading a document reads only that document. Use it wherever
     * project files are parsed under a policy that governs network access. {@code
     * MissingImportHandlingStrategy.SILENT} alone is NOT enough — it only hides fetch failures.
     */
    public static OWLOntologyManager createWithoutImportResolution() {
        OWLOntologyManager manager = create();
        manager.getIRIMappers().add(ignored -> org.semanticweb.owlapi.model.IRI.create(INERT_IMPORT_DOCUMENT));
        // The redirected imports can never load, so tolerate them by default (and never follow redirects).
        manager.setOntologyLoaderConfiguration(new org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration()
                .setMissingImportHandlingStrategy(
                        org.semanticweb.owlapi.model.MissingImportHandlingStrategy.SILENT)
                .setFollowRedirects(false));
        return manager;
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
