package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/**
 * The context a {@link CqStore} operates in: the live model, the active ontology, and the folder of
 * its saved document. Built once per tool call on the model thread.
 */
final class CqContext {

    private final OWLModelManager mm;
    private final OWLOntology active;
    private final OWLOntologyManager om;
    private final File documentFolder;   // nullable
    private final File cqsDirOverride;   // nullable — policy-configured suite/CQ directory

    private CqContext(OWLModelManager mm, OWLOntology active, OWLOntologyManager om, File documentFolder,
            File cqsDirOverride) {
        this.mm = mm;
        this.active = active;
        this.om = om;
        this.documentFolder = documentFolder;
        this.cqsDirOverride = cqsDirOverride;
    }

    /** Build from a live model manager (call on the model thread). */
    static CqContext of(OWLModelManager mm) {
        OWLOntology active = mm.getActiveOntology();
        OWLOntologyManager om = mm.getOWLOntologyManager();
        File docFile = SidecarPaths.toFile(om.getOntologyDocumentIRI(active));
        File folder = docFile == null ? null : docFile.getParentFile();
        return new CqContext(mm, active, om, folder, null);
    }

    /** Return a copy directed at a policy-configured target directory. */
    CqContext withTargetPath(String convention, File path) {
        if (path == null) {
            return this;
        }
        if (Cq.CONV_ROBOT.equals(convention)) {
            return new CqContext(mm, active, om, documentFolder, path);
        }
        return this;
    }

    OWLModelManager mm() {
        return mm;
    }

    OWLOntology active() {
        return active;
    }

    OWLOntologyManager om() {
        return om;
    }

    /** The document folder, or {@code null} if the ontology has no saved local file. */
    File documentFolder() {
        return documentFolder;
    }

    /** The {@code cqs/} query folder (or policy-configured override; null when unsaved and unoverridden). */
    File cqsDir() {
        if (cqsDirOverride != null) {
            return cqsDirOverride;
        }
        return documentFolder == null ? null : new File(documentFolder, Cq.DIR);
    }
}
