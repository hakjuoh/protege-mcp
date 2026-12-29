package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.vocab.OWLRDFVocabulary;

/**
 * Shared Protégé-free strict entity ambiguity detection and bounded candidate formatting.
 */
public final class EntityResolutionSupport {

    public static final int MAX_AMBIGUOUS_CANDIDATES = 25;
    private static final IRI SKOS_PREF_LABEL = IRI.create("http://www.w3.org/2004/02/skos/core#prefLabel");

    public record Candidate(String iri, String label, String ontologyIri, boolean deprecated,
            boolean inActive) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("iri", iri);
            map.put("label", label);
            map.put("ontology_iri", ontologyIri);
            map.put("deprecated", deprecated);
            return Collections.unmodifiableMap(map);
        }
    }

    public record AmbiguityReport(String ref, String entityType, List<Candidate> candidates,
            int totalCandidates, boolean truncated, String message, Map<String, Object> details) {
    }

    private EntityResolutionSupport() {
    }

    /**
     * Detect whether an unqualified display reference {@code ref} matches two or more distinct
     * entities across {@code closure} (plus any extra live finder matches).
     */
    public static Optional<AmbiguityReport> checkAmbiguity(Set<OWLOntology> closure,
            OWLOntology activeOntology, String ref, Class<? extends OWLEntity> expectedType,
            String entityTypeLabel, Collection<? extends OWLEntity> extraFinderMatches) {
        if (ref == null || closure == null || closure.isEmpty()) {
            return Optional.empty();
        }
        String lookup = stripWrappingQuotes(ref.trim());
        if (lookup.isEmpty()) {
            return Optional.empty();
        }

        // Collect all entities matching the expected type in the closure, plus any labels/deprecated flags.
        Map<IRI, Set<OWLEntity>> entitiesByIri = new LinkedHashMap<>();
        Map<IRI, Boolean> inActiveByIri = new LinkedHashMap<>();
        Map<IRI, String> declaringOntologyByIri = new LinkedHashMap<>();
        Map<IRI, String> rdfsLabelByIri = new LinkedHashMap<>();
        Map<IRI, String> skosLabelByIri = new LinkedHashMap<>();
        Set<IRI> deprecatedIris = new LinkedHashSet<>();
        Set<IRI> matchedIris = new LinkedHashSet<>();

        List<OWLOntology> orderedOntologies = orderedOntologies(closure, activeOntology);
        for (OWLOntology ont : orderedOntologies) {
            boolean isActive = ont.equals(activeOntology);
            String ontIri = ontologyIdentifier(ont);
            for (OWLEntity entity : ont.getSignature()) {
                if (expectedType != null && !expectedType.isInstance(entity)) {
                    continue;
                }
                IRI iri = entity.getIRI();
                entitiesByIri.computeIfAbsent(iri, k -> new LinkedHashSet<>()).add(entity);
                boolean declaredHere = ont.isDeclared(entity);
                if (declaredHere) {
                    if (isActive) {
                        inActiveByIri.put(iri, true);
                        declaringOntologyByIri.put(iri, ontIri);
                    } else {
                        declaringOntologyByIri.putIfAbsent(iri, ontIri);
                    }
                } else {
                    declaringOntologyByIri.putIfAbsent(iri, ontIri);
                }
                if (shortForm(iri).equals(lookup)) {
                    matchedIris.add(iri);
                }
            }
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subject)) {
                    continue;
                }
                IRI propIri = ax.getProperty().getIRI();
                com.google.common.base.Optional<OWLLiteral> litOpt = ax.getValue().asLiteral();
                if (!litOpt.isPresent()) {
                    continue;
                }
                String text = litOpt.get().getLiteral().trim();
                if (OWLRDFVocabulary.OWL_DEPRECATED.getIRI().equals(propIri)) {
                    if ("true".equalsIgnoreCase(text)) {
                        deprecatedIris.add(subject);
                    }
                } else if (OWLRDFVocabulary.RDFS_LABEL.getIRI().equals(propIri)) {
                    recordLabel(subject, text, lookup, rdfsLabelByIri, matchedIris);
                } else if (SKOS_PREF_LABEL.equals(propIri)) {
                    recordLabel(subject, text, lookup, skosLabelByIri, matchedIris);
                }
            }
        }

        if (extraFinderMatches != null) {
            for (OWLEntity entity : extraFinderMatches) {
                if (entity == null || (expectedType != null && !expectedType.isInstance(entity))) {
                    continue;
                }
                IRI iri = entity.getIRI();
                entitiesByIri.computeIfAbsent(iri, k -> new LinkedHashSet<>()).add(entity);
                matchedIris.add(iri);
            }
        }

        // Only count matched IRIs that actually belong to the expected entity type in signature.
        List<Candidate> candidates = new ArrayList<>();
        for (IRI iri : matchedIris) {
            if (!entitiesByIri.containsKey(iri)) {
                continue;
            }
            String label = rdfsLabelByIri.getOrDefault(iri,
                    skosLabelByIri.getOrDefault(iri, shortForm(iri)));
            String ontIri = declaringOntologyByIri.getOrDefault(iri,
                    activeOntology == null ? "anonymous" : ontologyIdentifier(activeOntology));
            boolean deprecated = deprecatedIris.contains(iri);
            boolean inActive = Boolean.TRUE.equals(inActiveByIri.get(iri));
            candidates.add(new Candidate(iri.toString(), label, ontIri, deprecated, inActive));
        }

        if (candidates.size() < 2) {
            return Optional.empty();
        }

        candidates.sort(Comparator
                .comparing(Candidate::deprecated)
                .thenComparing((Candidate c) -> !c.inActive())
                .thenComparing(Candidate::iri));

        int total = candidates.size();
        boolean truncated = total > MAX_AMBIGUOUS_CANDIDATES;
        List<Candidate> bounded = truncated
                ? List.copyOf(candidates.subList(0, MAX_AMBIGUOUS_CANDIDATES))
                : List.copyOf(candidates);

        List<Map<String, Object>> candidateMaps = bounded.stream().map(Candidate::toMap).toList();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("ref", ref);
        if (entityTypeLabel != null && !entityTypeLabel.isBlank()) {
            details.put("entity_type", entityTypeLabel);
        }
        details.put("candidates", candidateMaps);
        details.put("total_candidates", total);
        details.put("candidates_truncated", truncated);

        StringBuilder msg = new StringBuilder("Ambiguous ");
        msg.append(entityTypeLabel != null && !entityTypeLabel.isBlank() ? entityTypeLabel : "entity");
        msg.append(" reference '").append(ref).append("' matches ").append(total)
                .append(" entities in strict mode; disambiguate with a full IRI or registered CURIE. Candidates: ");
        int previewCount = Math.min(3, bounded.size());
        for (int i = 0; i < previewCount; i++) {
            if (i > 0) msg.append(", ");
            Candidate c = bounded.get(i);
            msg.append('<').append(c.iri()).append('>');
            if (c.deprecated()) msg.append(" [deprecated]");
        }
        if (total > previewCount) {
            msg.append(" (+").append(total - previewCount).append(" more)");
        }
        msg.append('.');

        return Optional.of(new AmbiguityReport(ref, entityTypeLabel, bounded, total, truncated,
                msg.toString(), Collections.unmodifiableMap(details)));
    }

    /**
     * Find all entities in {@code closure} whose IRI short form, {@code rdfs:label}, or
     * {@code skos:prefLabel} matches {@code ref} (unquoted) exactly.
     */
    public static Set<OWLEntity> findByExactNameOrLabel(Set<OWLOntology> closure, String ref) {
        if (closure == null || closure.isEmpty() || ref == null || ref.isBlank()) {
            return Collections.emptySet();
        }
        String lookup = stripWrappingQuotes(ref.trim());
        if (lookup.isEmpty()) {
            return Collections.emptySet();
        }
        Map<IRI, Set<OWLEntity>> byIri = new LinkedHashMap<>();
        Set<IRI> matchedIris = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLEntity entity : ont.getSignature()) {
                IRI iri = entity.getIRI();
                byIri.computeIfAbsent(iri, k -> new LinkedHashSet<>()).add(entity);
                if (shortForm(iri).equals(lookup)) {
                    matchedIris.add(iri);
                }
            }
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjectIri)) {
                    continue;
                }
                IRI propIri = ax.getProperty().getIRI();
                if (!OWLRDFVocabulary.RDFS_LABEL.getIRI().equals(propIri)
                        && !SKOS_PREF_LABEL.equals(propIri)) {
                    continue;
                }
                com.google.common.base.Optional<OWLLiteral> litOpt = ax.getValue().asLiteral();
                if (litOpt.isPresent() && lookup.equals(litOpt.get().getLiteral().trim())) {
                    matchedIris.add(subjectIri);
                }
            }
        }
        Set<OWLEntity> out = new LinkedHashSet<>();
        for (IRI iri : matchedIris) {
            Set<OWLEntity> entities = byIri.get(iri);
            if (entities != null) {
                out.addAll(entities);
            }
        }
        return out;
    }

    public static String shortForm(IRI iri) {
        if (iri == null) {
            return "";
        }
        String s = iri.toString();
        int hash = s.lastIndexOf('#');
        int slash = s.lastIndexOf('/');
        int cut = Math.max(hash, slash);
        return (cut >= 0 && cut < s.length() - 1) ? s.substring(cut + 1) : s;
    }

    public static String ontologyIdentifier(OWLOntology ontology) {
        if (ontology == null) {
            return "anonymous";
        }
        if (ontology.getOntologyID().getOntologyIRI().isPresent()) {
            return ontology.getOntologyID().getOntologyIRI().get().toString();
        }
        return "anonymous";
    }

    private static void recordLabel(IRI subject, String text, String lookup,
            Map<IRI, String> labelsByIri, Set<IRI> matchedIris) {
        if (text.isEmpty()) {
            return;
        }
        labelsByIri.putIfAbsent(subject, text);
        if (text.equals(lookup)) {
            matchedIris.add(subject);
        }
    }

    private static List<OWLOntology> orderedOntologies(Set<OWLOntology> closure, OWLOntology active) {
        List<OWLOntology> rest = new ArrayList<>();
        for (OWLOntology ont : closure) {
            if (!ont.equals(active)) {
                rest.add(ont);
            }
        }
        rest.sort(Comparator.comparing(EntityResolutionSupport::ontologyIdentifier));
        List<OWLOntology> ordered = new ArrayList<>(closure.size());
        if (active != null && closure.contains(active)) {
            ordered.add(active);
        }
        ordered.addAll(rest);
        return ordered;
    }

    private static String stripWrappingQuotes(String ref) {
        if (ref.length() >= 2) {
            char first = ref.charAt(0);
            char last = ref.charAt(ref.length() - 1);
            if ((first == '\'' && last == '\'') || (first == '"' && last == '"')) {
                return ref.substring(1, ref.length() - 1).trim();
            }
        }
        return ref;
    }
}
