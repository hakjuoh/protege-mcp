package io.github.hakjuoh.protege_mcp.tools;

import org.semanticweb.owlapi.model.IRI;

/** Immutable logical-to-document IRI mapping shared by document loaders. */
public final class OntologyImportMapping {
    public final IRI logical;
    public final IRI document;

    public OntologyImportMapping(IRI logical, IRI document) {
        this.logical = logical;
        this.document = document;
    }
}
