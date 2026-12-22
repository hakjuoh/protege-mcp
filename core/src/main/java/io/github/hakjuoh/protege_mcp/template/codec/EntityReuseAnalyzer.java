package io.github.hakjuoh.protege_mcp.template.codec;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.IriNames;

/**
 * Format-agnostic entity reuse and lexical similarity analyzer over compiled template operations
 * against an active ontology and its imports closure.
 */
public final class EntityReuseAnalyzer {

    private static final int MAX_SIMILAR_PER_ENTITY = 5;
    private static final int MAX_SIMILAR_TOTAL = 500;
    private static final int MAX_REPORTED_ENTITIES = 200;
    private static final double SIMILARITY_THRESHOLD = 0.5;
    private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";

    public record Report(
            List<Map<String, Object>> reusedEntities,
            List<Map<String, Object>> mintedEntities,
            List<Map<String, Object>> existingSimilarEntities,
            boolean reviewRequired
    ) {
        public static Report empty() {
            return new Report(List.of(), List.of(), List.of(), false);
        }
    }

    private record IndexedEntity(String iri, String entityType, String label, Set<String> tokens) {
    }

    private EntityReuseAnalyzer() {
    }

    public static Report analyze(OWLOntology active, List<Map<String, Object>> operations) {
        if (active == null || operations == null || operations.isEmpty()) {
            return Report.empty();
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        Map<String, IndexedEntity> byTypedIri = new LinkedHashMap<>();
        List<IndexedEntity> allEntities = new ArrayList<>();
        Set<OWLEntity> seen = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLEntity e : ont.getSignature()) {
                if (e.isBuiltIn() || !seen.add(e)) {
                    continue;
                }
                String iri = e.getIRI().toString();
                String type = entityTypeWireName(e);
                String label = HeadlessEntitySupport.preferredLabel(e, closure);
                Set<String> tokens = new LinkedHashSet<>();
                tokenize(IriNames.localName(iri), tokens);
                if (label != null) {
                    tokenize(label, tokens);
                }
                IndexedEntity indexed = new IndexedEntity(iri, type, label, tokens);
                byTypedIri.putIfAbsent(type + "|" + iri, indexed);
                allEntities.add(indexed);
            }
        }

        // Collect labels attached by the template to declared entities.
        Map<String, String> templateLabels = new LinkedHashMap<>();
        for (Map<String, Object> op : operations) {
            if ("annotation_assertion".equals(op.get("axiom_type"))
                    && op.get("subject") instanceof String subj
                    && op.get("property") instanceof String prop
                    && ("rdfs:label".equals(prop) || RDFS_LABEL.equals(prop))
                    && op.get("value") instanceof String val
                    && !val.isBlank()) {
                templateLabels.putIfAbsent(subj, val);
            }
        }

        List<Map<String, Object>> reused = new ArrayList<>();
        List<Map<String, Object>> minted = new ArrayList<>();
        List<Map<String, Object>> similar = new ArrayList<>();
        Set<String> seenDecls = new LinkedHashSet<>();

        for (Map<String, Object> op : operations) {
            if (!"declaration".equals(op.get("axiom_type"))) {
                continue;
            }
            if (!(op.get("entity") instanceof String iri) || iri.isBlank()) {
                continue;
            }
            String type = op.get("entity_type") instanceof String t && !t.isBlank() ? t : "class";
            String key = type + "|" + iri;
            if (!seenDecls.add(key)) {
                continue;
            }
            IndexedEntity existing = byTypedIri.get(key);
            if (existing != null) {
                if (reused.size() < MAX_REPORTED_ENTITIES) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("iri", iri);
                    row.put("entity_type", type);
                    if (existing.label() != null) {
                        row.put("label", existing.label());
                    }
                    reused.add(row);
                }
            } else {
                String label = templateLabels.get(iri);
                if (minted.size() < MAX_REPORTED_ENTITIES) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("iri", iri);
                    row.put("entity_type", type);
                    if (label != null) {
                        row.put("label", label);
                    }
                    minted.add(row);
                }
                if (similar.size() < MAX_SIMILAR_TOTAL) {
                    List<Map<String, Object>> hits = findSimilar(iri, label, IriNames.localName(iri), allEntities);
                    for (Map<String, Object> hit : hits) {
                        if (similar.size() >= MAX_SIMILAR_TOTAL) {
                            break;
                        }
                        similar.add(hit);
                    }
                }
            }
        }

        return new Report(List.copyOf(reused), List.copyOf(minted), List.copyOf(similar), !similar.isEmpty());
    }

    private static List<Map<String, Object>> findSimilar(String entityIri, String label, String localName,
            List<IndexedEntity> allEntities) {
        Set<String> queryTokens = new LinkedHashSet<>();
        if (label != null) tokenize(label, queryTokens);
        if (localName != null) tokenize(localName, queryTokens);
        if (queryTokens.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> hits = new ArrayList<>();
        for (IndexedEntity cand : allEntities) {
            if (cand.tokens().isEmpty() || cand.iri().equals(entityIri)) {
                continue;
            }
            Set<String> intersection = new LinkedHashSet<>(queryTokens);
            intersection.retainAll(cand.tokens());
            if (intersection.isEmpty()) {
                continue;
            }
            Set<String> union = new LinkedHashSet<>(queryTokens);
            union.addAll(cand.tokens());
            double jaccard = (double) intersection.size() / union.size();
            if (jaccard >= SIMILARITY_THRESHOLD) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("entity_iri", entityIri);
                m.put("candidate_iri", cand.iri());
                m.put("candidate_entity_type", cand.entityType());
                if (cand.label() != null) {
                    m.put("candidate_label", cand.label());
                }
                m.put("overlap_tokens", List.copyOf(intersection));
                hits.add(m);
            }
        }
        hits.sort(Comparator.comparing(m -> String.valueOf(m.get("candidate_iri"))));
        return hits.size() > MAX_SIMILAR_PER_ENTITY ? hits.subList(0, MAX_SIMILAR_PER_ENTITY) : hits;
    }

    private static String entityTypeWireName(OWLEntity e) {
        if (e.isOWLClass()) return "class";
        if (e.isOWLObjectProperty()) return "object_property";
        if (e.isOWLDataProperty()) return "data_property";
        if (e.isOWLAnnotationProperty()) return "annotation_property";
        if (e.isOWLNamedIndividual()) return "individual";
        if (e.isOWLDatatype()) return "datatype";
        return "class";
    }

    private static void tokenize(String text, Set<String> out) {
        if (text == null || text.isBlank()) {
            return;
        }
        String splitCamel = text.replaceAll("([a-z])([A-Z])", "$1 $2");
        for (String tok : splitCamel.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (tok.length() >= 2) {
                out.add(tok);
            }
        }
    }
}
