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

    /**
     * What a verified baseline release contributes to the delta: its entity IRIs, a per-IRI digest of the
     * axioms that mention the entity (so an entity whose axioms changed is reported as modified, not merely
     * "present in both"), and the manifest's semantic fingerprint.
     */
    public record Baseline(Set<String> iris, Map<String, String> axiomDigestByIri, String fingerprint) {

        /** Capture the baseline's (non-built-in) entity signature and per-entity axiom digests. */
        public static Baseline capture(OWLOntology baselineOntology, String fingerprint) {
            Set<String> iris = new LinkedHashSet<>();
            Map<String, java.util.List<String>> axiomsByIri = new LinkedHashMap<>();
            for (OWLEntity e : baselineOntology.getSignature()) {
                if (e.isBuiltIn()) {
                    continue;
                }
                String iri = e.getIRI().toString();
                iris.add(iri);
                List<String> rendered = axiomsByIri.computeIfAbsent(iri, k -> new ArrayList<>());
                for (org.semanticweb.owlapi.model.OWLAxiom axiom : baselineOntology.getReferencingAxioms(e)) {
                    rendered.add(axiom.toString());
                }
            }
            return new Baseline(iris, digests(axiomsByIri), fingerprint);
        }
    }

    private static Map<String, String> digests(Map<String, java.util.List<String>> axiomsByIri) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, java.util.List<String>> entry : axiomsByIri.entrySet()) {
            List<String> sorted = new ArrayList<>(entry.getValue());
            java.util.Collections.sort(sorted);
            try {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                for (String line : sorted) {
                    md.update(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    md.update((byte) '\n');
                }
                out.put(entry.getKey(), java.util.HexFormat.of().formatHex(md.digest()));
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 unavailable", e);
            }
        }
        return out;
    }

    /**
     * Delta against a verified baseline release: {@code removed_iris} are entities the baseline had and the
     * current release lacks, {@code modified_iris} only those whose axioms differ. {@code baseline} may be
     * {@code null} (no baseline compared): the delta is then marked {@code "baseline": "none"} and lists the
     * whole signature as added, which is NOT a change set against any prior release.
     */
    public static Map<String, Object> build(OWLOntology activeOntology, Baseline baseline,
            List<String> mappingIds) {
        return build(activeOntology, baseline == null ? null : baseline.fingerprint(),
                baseline == null ? null : baseline.iris(), baseline == null ? null : baseline.axiomDigestByIri(),
                mappingIds, baseline != null);
    }

    public static Map<String, Object> build(OWLOntology activeOntology,
            String baselineFingerprint, List<String> baselineIris,
            List<String> mappingIds) {
        return build(activeOntology, baselineFingerprint, baselineIris == null ? null : new LinkedHashSet<>(baselineIris),
                null, mappingIds, baselineIris != null);
    }

    private static Map<String, Object> build(OWLOntology activeOntology,
            String baselineFingerprint, Set<String> baselineIris, Map<String, String> baselineDigests,
            List<String> mappingIds, boolean hasBaseline) {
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
                boolean dep = io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService
                        .isDeprecated(e, java.util.Set.of(activeOntology));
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
        final Map<String, String> currentDigests = new LinkedHashMap<>();
        if (baselineDigests != null && activeOntology != null) {
            Map<String, java.util.List<String>> axiomsByIri = new LinkedHashMap<>();
            for (OWLEntity e : activeOntology.getSignature()) {
                if (e.isBuiltIn() || !prev.contains(e.getIRI().toString())) {
                    continue;
                }
                List<String> rendered = axiomsByIri.computeIfAbsent(e.getIRI().toString(), k -> new ArrayList<>());
                for (org.semanticweb.owlapi.model.OWLAxiom axiom : activeOntology.getReferencingAxioms(e)) {
                    rendered.add(axiom.toString());
                }
            }
            currentDigests.putAll(digests(axiomsByIri));
        }
        // With per-entity axiom digests "modified" means the entity's axioms actually changed; without them
        // (IRI-only baseline) the best available statement is "present in both".
        List<String> modified = currentIris.stream().filter(prev::contains)
                .filter(i -> baselineDigests == null
                        || !java.util.Objects.equals(baselineDigests.get(i), currentDigests.get(i)))
                .sorted().toList();

        List<Map<String, Object>> entityMetadata = new ArrayList<>();
        for (String iri : currentIris.stream().sorted().toList()) {
            Map<String, Object> m = metadataByIri.get(iri);
            if (m != null) {
                entityMetadata.add(m);
            }
        }

        Map<String, Object> delta = new LinkedHashMap<>();
        delta.put("schema_version", 1);
        delta.put("baseline", hasBaseline ? "compared" : "none");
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
