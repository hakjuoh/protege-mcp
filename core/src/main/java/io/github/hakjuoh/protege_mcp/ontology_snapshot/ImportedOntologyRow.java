package io.github.hakjuoh.protege_mcp.ontology_snapshot;

import java.util.Map;

/**
 * One imports-closure member, as observed from a loaded ontology graph. {@code role} is
 * {@code root} for the snapshot's own ontology, {@code direct} for depth-1 members and
 * {@code transitive} otherwise. All IRI fields are nullable when the member carries no such
 * coordinate; {@code depth} is the shortest import distance from the root.
 */
public record ImportedOntologyRow(
        String ontologyIri,
        String versionIri,
        String documentIri,
        String role,
        int depth,
        boolean resolved) {

    public ImportedOntologyRow {
        if (role == null || role.isBlank()) {
            throw new IllegalArgumentException("role must not be blank");
        }
        if (depth < 0) {
            throw new IllegalArgumentException("depth must not be negative");
        }
        if (ontologyIri == null && versionIri == null && documentIri == null) {
            throw new IllegalArgumentException("an import row needs at least one coordinate");
        }
    }

    /** Stable JSON-shaped projection used by drift reporting. */
    public Map<String, Object> toMap() {
        java.util.LinkedHashMap<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("ontology_iri", ontologyIri);
        row.put("version_iri", versionIri);
        row.put("document_iri", documentIri);
        row.put("role", role);
        row.put("depth", depth);
        row.put("resolved", resolved);
        return row;
    }
}
