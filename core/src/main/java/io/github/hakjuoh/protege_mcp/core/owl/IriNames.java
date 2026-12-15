package io.github.hakjuoh.protege_mcp.core.owl;

/** Shared IRI short-form / local-name helpers. */
public final class IriNames {

    private IriNames() {
    }

    public static String localName(String iri) {
        if (iri == null || iri.isEmpty()) {
            return "";
        }
        int hash = iri.lastIndexOf('#');
        int slash = iri.lastIndexOf('/');
        int idx = Math.max(hash, slash);
        return idx >= 0 && idx + 1 < iri.length() ? iri.substring(idx + 1) : iri;
    }
}
