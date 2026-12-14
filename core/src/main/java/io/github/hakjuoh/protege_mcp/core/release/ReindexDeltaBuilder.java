package io.github.hakjuoh.protege_mcp.core.release;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Computes a deterministic reindex-delta manifest for downstream knowledge-graph / search
 * consumers when {@code release.emit_reindex_delta: true} is enabled in project policy.
 */
public final class ReindexDeltaBuilder {

    private ReindexDeltaBuilder() {
    }

    public static Map<String, Object> build(OWLOntology activeOntology,
            String baselineFingerprint, List<String> baselineIris,
            List<String> mappingIds) {
        String ontologyIri = activeOntology != null
                && activeOntology.getOntologyID().getOntologyIRI().isPresent()
                ? activeOntology.getOntologyID().getOntologyIRI().get().toString()
                : null;
        String currentFingerprint = activeOntology != null
                ? OntologyFingerprints.compute(activeOntology).semanticFingerprint()
                : null;

        Set<String> currentIris = new LinkedHashSet<>();
        List<String> deprecatedIris = new ArrayList<>();
        Map<String, Map<String, Object>> metadataByIri = new LinkedHashMap<>();
        Set<OWLOntology> closure = activeOntology == null
                ? Set.of() : activeOntology.getImportsClosure();
        if (activeOntology != null) {
            for (OWLEntity e : activeOntology.getSignature()) {
                if (e.isBuiltIn()) {
                    continue;
                }
                String iri = e.getIRI().toString();
                currentIris.add(iri);
                boolean dep = EntitySearcher.getAnnotationAssertionAxioms(e.getIRI(), activeOntology)
                        .stream()
                        .anyMatch(ax -> ax.getProperty().isDeprecated()
                                && ax.getValue().asLiteral().isPresent()
                                && "true".equalsIgnoreCase(ax.getValue().asLiteral().get().getLiteral()));
                if (dep) {
                    deprecatedIris.add(iri);
                }
                if (e.isOWLClass() && metadataByIri.size() < 10_000) {
                    OWLClass cls = e.asOWLClass();
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("iri", iri);
                    String lbl = HeadlessEntitySupport.preferredLabel(cls, closure);
                    if (lbl != null) {
                        entry.put("preferred_label", lbl);
                    }
                    String def = HeadlessEntitySupport.compactDefinition(cls, closure);
                    if (def != null) {
                        entry.put("definition", def);
                    }
                    List<String> parents = new ArrayList<>();
                    for (OWLClassExpression sup : EntitySearcher.getSuperClasses(cls, closure)) {
                        if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                            parents.add(sup.asOWLClass().getIRI().toString());
                        }
                    }
                    entry.put("parent_iris", parents.stream().distinct().sorted().toList());
                    entry.put("deprecated", dep);
                    metadataByIri.put(iri, entry);
                }
            }
        }
        Set<String> prev = baselineIris == null ? Set.of() : new LinkedHashSet<>(baselineIris);
        List<String> added = currentIris.stream().filter(i -> !prev.contains(i)).sorted().toList();
        List<String> removed = prev.stream().filter(i -> !currentIris.contains(i)).sorted().toList();
        List<String> modified = currentIris.stream().filter(prev::contains).sorted().toList();

        List<Map<String, Object>> entityMetadata = new ArrayList<>();
        for (String iri : currentIris.stream().sorted().toList()) {
            Map<String, Object> m = metadataByIri.get(iri);
            if (m != null) {
                entityMetadata.add(m);
            }
        }

        Map<String, Object> delta = new LinkedHashMap<>();
        delta.put("schema_version", 1);
        if (ontologyIri != null) {
            delta.put("ontology_iri", ontologyIri);
        }
        if (baselineFingerprint != null) {
            delta.put("previous_fingerprint", baselineFingerprint);
        }
        if (currentFingerprint != null) {
            delta.put("current_fingerprint", currentFingerprint);
        }
        delta.put("added_iris", added);
        delta.put("removed_iris", removed);
        delta.put("deprecated_iris", deprecatedIris.stream().sorted().toList());
        delta.put("modified_iris", modified);
        delta.put("entity_metadata", entityMetadata);
        delta.put("mapping_changes", mappingIds == null ? List.of() : mappingIds.stream().sorted().toList());
        return delta;
    }
}
