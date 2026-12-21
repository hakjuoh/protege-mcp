package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

/**
 * Package-private collaborator for lexical entity search, literal annotation search, batch search,
 * compact definition extraction, and property domain/range filtering.
 */
final class HeadlessEntitySearcher {

    private static final String SKOS_PREF_LABEL = EntityVocabulary.SKOS_PREF_LABEL;
    private static final String SKOS_ALT_LABEL = EntityVocabulary.SKOS_ALT_LABEL;

    private HeadlessEntitySearcher() {
    }

    private record RankedHit(OWLEntity entity, double score, String type, String source,
            String value, String property, String language) {
    }

    /** Definition/example/note annotation-property sets, resolved once per search (each resolve scans the closure). */
    private record AnnotationRoles(Set<String> defProps, Set<String> exampleProps, Set<String> noteProps) {
    }

    /** Search entities across {@code closure} with lexical ranking, explanation, and grounding fields. */
    static Map<String, Object> searchEntities(OWLOntology active, Set<OWLOntology> closure,
            String query, String type, int offset, int limit) {
        return searchEntities(active, closure, query, type, offset, limit, false, null, null);
    }

    static Map<String, Object> searchEntities(OWLOntology active, Set<OWLOntology> closure,
            String query, String type, int offset, int limit,
            boolean includeDefinitions, String domainFilter, String rangeFilter) {
        String q = query == null ? "" : query.trim();
        StructuredEntityType parsedType = StructuredEntityType.parseFilterStrict(type);
        String normType = parsedType == null ? "all" : parsedType.wireName();
        Set<OWLEntity> candidates = allEntitiesByType(closure, parsedType);
        if ((domainFilter != null && !domainFilter.isBlank())
                || (rangeFilter != null && !rangeFilter.isBlank())) {
            // A registered-prefix CURIE ("xsd:string", "ex:Person") or <full IRI> filter is expanded first;
            // otherwise it matches neither the full IRI nor a substring of the short form.
            Map<String, String> filterPrefixes = HeadlessEntityResolver.prefixes(active);
            String domainIri = expandFilterIri(domainFilter, filterPrefixes);
            String rangeIri = expandFilterIri(rangeFilter, filterPrefixes);
            Set<OWLEntity> filtered = new LinkedHashSet<>();
            for (OWLEntity e : candidates) {
                if (matchesDomainRange(e, closure, domainIri, rangeIri)) {
                    filtered.add(e);
                }
            }
            candidates = filtered;
        }

        boolean wildcardAll = q.isEmpty() || q.chars().allMatch(c -> c == '*');
        boolean hasWildcard = !wildcardAll && q.indexOf('*') >= 0;
        String qLower = wildcardAll ? "" : q.toLowerCase(Locale.ROOT);
        String[] tokens = (!wildcardAll && !hasWildcard && qLower.contains(" "))
                ? qLower.split("\\s+") : new String[0];
        IRI curieIri = (!wildcardAll && !hasWildcard)
                ? HeadlessEntityResolver.expandIriOrCurie(q, HeadlessEntityResolver.prefixes(active))
                : null;
        String expandedCurie = curieIri == null ? null : curieIri.toString();
        String expandedCurieLower = expandedCurie == null ? null : expandedCurie.toLowerCase(Locale.ROOT);
        AnnotationRoles annotationRoles = null;
        List<RankedHit> ranked = new ArrayList<>();
        Map<String, Set<String>> exactLabelOwners = new LinkedHashMap<>();

        for (OWLEntity entity : candidates) {
            if (entity.isBuiltIn() && !qLower.contains("thing") && !qLower.contains("nothing")
                    && !wildcardAll) {
                continue;
            }
            String iri = entity.getIRI().toString();
            String shortForm = entity.getIRI().getShortForm();
            String pref = HeadlessEntityCards.preferredLabel(entity, closure);
            List<Map<String, String>> labels = HeadlessEntityCards.lexicalValues(entity, closure);

            for (Map<String, String> lv : labels) {
                exactLabelOwners.computeIfAbsent(lv.get("value").toLowerCase(Locale.ROOT),
                        k -> new LinkedHashSet<>()).add(iri);
            }
            if (shortForm != null && !shortForm.isBlank()) {
                exactLabelOwners.computeIfAbsent(shortForm.toLowerCase(Locale.ROOT),
                        k -> new LinkedHashSet<>()).add(iri);
            }

            if (wildcardAll) {
                ranked.add(new RankedHit(entity, 1.0, "wildcard", "iri_short_form",
                        HeadlessEntitySupport.display(entity, closure), null, null));
                continue;
            }

            RankedHit bestHit = scoreCandidate(entity, iri, shortForm, pref, labels,
                    q, qLower, hasWildcard, tokens, expandedCurie, expandedCurieLower);
            if (bestHit == null && includeDefinitions) {
                if (annotationRoles == null) {
                    annotationRoles = annotationRoles(closure);
                }
                bestHit = searchLiteralAnnotations(entity, closure, qLower, hasWildcard, tokens,
                        annotationRoles);
            }
            if (bestHit != null) {
                ranked.add(bestHit);
            }
        }

        ranked.sort(Comparator.comparingDouble(RankedHit::score).reversed()
                .thenComparing(h -> HeadlessEntitySupport.display(h.entity(), closure).toLowerCase(Locale.ROOT))
                .thenComparing(h -> h.entity().getIRI().toString()));

        int total = ranked.size();
        int off = Math.min(Math.max(0, offset), total);
        int max = Math.max(0, limit);
        int end = (int) Math.min((long) total, (long) off + max);

        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> exactCollisionIris = (wildcardAll || hasWildcard)
                ? Set.of()
                : exactLabelOwners.getOrDefault(qLower, Set.of());
        for (int i = off; i < end; i++) {
            RankedHit hit = ranked.get(i);
            Map<String, Object> item = HeadlessEntitySupport.entityJson(hit.entity(), closure);
            item.put("score", hit.score());
            item.put("match_type", hit.type());
            item.put("match_source", hit.source());
            item.put("matched_value", hit.value());
            if (hit.property() != null) {
                item.put("matched_property", hit.property());
            }
            item.put("language", hit.language());
            item.put("collision", exactCollisionIris.size() > 1
                    && exactCollisionIris.contains(hit.entity().getIRI().toString()));
            if (includeDefinitions) {
                String def = compactDefinition(hit.entity(), closure);
                if (def != null) {
                    item.put("definition", def);
                }
            }
            items.add(item);
        }

        boolean exactCollision = exactCollisionIris.size() > 1;
        OWLEntity best = !wildcardAll && !hasWildcard && !ranked.isEmpty() && !exactCollision
                ? ranked.get(0).entity() : null;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", query == null ? "" : query);
        out.put("type", normType);
        out.put("count", total);
        out.put("offset", off);
        out.put("returned", items.size());
        out.put("items", items);
        if (!items.isEmpty() && off + items.size() < total) {
            out.put("next_offset", off + items.size());
        }
        out.put("would_mint", !wildcardAll && best == null && !exactCollision);
        out.put("best_match", best == null ? null : best.getIRI().toString());
        out.put("mint_blocked_by_collision", exactCollision);
        return out;
    }

    private static RankedHit scoreCandidate(OWLEntity entity, String iri, String shortForm,
            String pref, List<Map<String, String>> labels, String q, String qLower,
            boolean hasWildcard, String[] tokens, String expandedCurie, String expandedCurieLower) {
        if (hasWildcard) {
            for (Map<String, String> lv : labels) {
                String val = lv.get("value");
                if (wildcardMatches(val.toLowerCase(Locale.ROOT), qLower)) {
                    return new RankedHit(entity, 40.0, "fallback",
                            lv.get("source"), val, lv.get("property"), lv.get("lang"));
                }
            }
            if (shortForm != null && wildcardMatches(shortForm.toLowerCase(Locale.ROOT), qLower)) {
                return new RankedHit(entity, 40.0, "fallback", "iri_short_form",
                        shortForm, null, null);
            }
            if (wildcardMatches(iri.toLowerCase(Locale.ROOT), qLower)) {
                return new RankedHit(entity, 40.0, "fallback", "iri", iri, null, null);
            }
            return null;
        }
        if (iri.equalsIgnoreCase(q)
                || (expandedCurie != null && iri.equalsIgnoreCase(expandedCurie))) {
            return new RankedHit(entity, 100.0, "exact_iri", "iri", iri, null, null);
        }
        if (shortForm != null && shortForm.equalsIgnoreCase(q)) {
            return new RankedHit(entity, 95.0, "exact_short_form", "iri_short_form",
                    shortForm, null, null);
        }
        if (pref != null && pref.equalsIgnoreCase(q)) {
            return new RankedHit(entity, 92.0, "exact_label", "rdfs:label", pref,
                    "http://www.w3.org/2000/01/rdf-schema#label", null);
        }
        RankedHit bestHit = null;
        for (Map<String, String> lv : labels) {
            String val = lv.get("value");
            if (val.equalsIgnoreCase(q)) {
                return new RankedHit(entity, 90.0, "exact_synonym",
                        lv.get("source"), val, lv.get("property"), lv.get("lang"));
            }
            String valLower = val.toLowerCase(Locale.ROOT);
            if (valLower.contains(qLower)) {
                double sc = valLower.startsWith(qLower) ? 75.0 : 60.0;
                if (bestHit == null || sc > bestHit.score()) {
                    bestHit = new RankedHit(entity, sc, "substring_label",
                            lv.get("source"), val, lv.get("property"), lv.get("lang"));
                }
            }
        }
        if (bestHit != null) {
            return bestHit;
        }
        if (shortForm != null && shortForm.toLowerCase(Locale.ROOT).contains(qLower)) {
            return new RankedHit(entity,
                    shortForm.toLowerCase(Locale.ROOT).startsWith(qLower) ? 70.0 : 55.0,
                    "substring_short_form", "iri_short_form", shortForm, null, null);
        }
        if (iri.toLowerCase(Locale.ROOT).contains(qLower)
                || (expandedCurieLower != null
                        && iri.toLowerCase(Locale.ROOT).contains(expandedCurieLower))) {
            return new RankedHit(entity, 40.0, "substring_iri", "iri", iri, null, null);
        }
        if (tokens.length >= 2) {
            for (Map<String, String> lv : labels) {
                String val = lv.get("value");
                if (matchesAllTokens(val.toLowerCase(Locale.ROOT), tokens)) {
                    return new RankedHit(entity, 40.0, "fallback",
                            lv.get("source"), val, lv.get("property"), lv.get("lang"));
                }
            }
            if (shortForm != null && matchesAllTokens(shortForm.toLowerCase(Locale.ROOT), tokens)) {
                return new RankedHit(entity, 40.0, "fallback", "iri_short_form",
                        shortForm, null, null);
            }
        }
        return null;
    }

    private static AnnotationRoles annotationRoles(Set<OWLOntology> closure) {
        return new AnnotationRoles(
                EntityVocabulary.resolveDefinitionProperties(closure, EntityVocabulary.PolicyHints.NONE),
                EntityVocabulary.resolveExampleProperties(closure),
                EntityVocabulary.resolveNoteProperties(closure));
    }

    private static RankedHit searchLiteralAnnotations(OWLEntity entity, Set<OWLOntology> closure,
            String qLower, boolean hasWildcard, String[] tokens, AnnotationRoles roles) {
        Set<String> defProps = roles.defProps();
        Set<String> exampleProps = roles.exampleProps();
        Set<String> noteProps = roles.noteProps();
        RankedHit fallback = null;
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(entity.getIRI())) {
                if (!(ax.getValue() instanceof OWLLiteral lit)) {
                    continue;
                }
                String propIri = ax.getProperty().getIRI().toString();
                if (ax.getProperty().isLabel()
                        || SKOS_PREF_LABEL.equals(propIri)
                        || SKOS_ALT_LABEL.equals(propIri)) {
                    continue;
                }
                String source;
                if (defProps.contains(propIri)) {
                    source = "definition";
                } else if (exampleProps.contains(propIri)) {
                    source = "example";
                } else if (noteProps.contains(propIri)) {
                    source = "explanatory_note";
                } else {
                    source = "annotation";
                }
                String raw = lit.getLiteral();
                String rawLower = raw.toLowerCase(Locale.ROOT);
                boolean matched = hasWildcard
                        ? wildcardMatches(rawLower, qLower)
                        : (rawLower.contains(qLower) || matchesAllTokens(rawLower, tokens));
                if (matched) {
                    String snippet = raw.length() > 160 ? raw.substring(0, 160) + "…" : raw;
                    RankedHit hit = new RankedHit(entity, 10.0, "fallback", source,
                            snippet, propIri, lit.getLang());
                    if (!"annotation".equals(source)) {
                        return hit;
                    }
                    if (fallback == null) {
                        fallback = hit;
                    }
                }
            }
        }
        return fallback;
    }

    private static boolean matchesAllTokens(String candidate, String[] tokens) {
        if (candidate == null || candidate.isEmpty() || tokens == null || tokens.length < 2) {
            return false;
        }
        for (String token : tokens) {
            if (!token.isEmpty() && !candidate.contains(token)) {
                return false;
            }
        }
        return true;
    }

    private static boolean wildcardMatches(String candidate, String pattern) {
        if (candidate == null || pattern == null || pattern.isEmpty()) {
            return false;
        }
        String[] parts = pattern.split("\\*", -1);
        if (parts.length == 1) {
            return candidate.contains(pattern);
        }
        int pos = 0;
        if (!parts[0].isEmpty()) {
            if (!candidate.startsWith(parts[0])) {
                return false;
            }
            pos = parts[0].length();
        }
        for (int i = 1; i < parts.length - 1; i++) {
            String mid = parts[i];
            if (mid.isEmpty()) {
                continue;
            }
            int found = candidate.indexOf(mid, pos);
            if (found < 0) {
                return false;
            }
            pos = found + mid.length();
        }
        String tail = parts[parts.length - 1];
        if (!tail.isEmpty()) {
            return pos <= candidate.length() - tail.length() && candidate.endsWith(tail);
        }
        return true;
    }

    static Map<String, Object> searchEntitiesBatch(OWLOntology active, Set<OWLOntology> closure,
            List<String> queries, String type, int offset, int limit,
            boolean includeDefinitions, String domainFilter, String rangeFilter) {
        List<Map<String, Object>> results = new ArrayList<>();
        int totalMatches = 0;
        for (String q : queries) {
            Map<String, Object> single = searchEntities(
                    active, closure, q, type, offset, limit, includeDefinitions, domainFilter, rangeFilter);
            results.add(single);
            Object c = single.get("count");
            if (c instanceof Number n) {
                totalMatches += n.intValue();
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("results", results);
        out.put("query_count", results.size());
        out.put("total_matches", totalMatches);
        return out;
    }

    static String compactDefinition(OWLEntity entity, Set<OWLOntology> closure) {
        Set<String> defProps = EntityVocabulary.resolveDefinitionProperties(
                closure, EntityVocabulary.PolicyHints.NONE);
        String commentFallback = null;
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(entity.getIRI())) {
                if (ax.getValue() instanceof OWLLiteral lit) {
                    OWLAnnotationProperty prop = ax.getProperty();
                    if (!EntityVocabulary.isDefinitionProperty(prop, defProps)) {
                        continue;
                    }
                    String val = lit.getLiteral().trim().replaceAll("\\s+", " ");
                    if (val.isEmpty()) {
                        continue;
                    }
                    String clipped = val.length() <= 240 ? val : val.substring(0, 237) + "...";
                    if (!prop.isComment()) {
                        return clipped;
                    }
                    if (commentFallback == null) {
                        commentFallback = clipped;
                    }
                }
            }
        }
        return commentFallback;
    }

    private static String expandFilterIri(String filter, Map<String, String> prefixes) {
        if (filter == null || filter.isBlank()) {
            return filter;
        }
        IRI iri = HeadlessEntityResolver.expandIriOrCurie(filter, prefixes);
        return iri == null ? filter : iri.toString();
    }

    private static boolean matchesDomainRange(OWLEntity entity, Set<OWLOntology> closure,
            String domainFilter, String rangeFilter) {
        return matchesDomainRange(entity, closure, domainFilter, rangeFilter,
                cls -> HeadlessEntityCards.preferredLabel(cls, closure));
    }

    static boolean matchesDomainRange(OWLEntity entity, Set<OWLOntology> closure,
            String domainFilter, String rangeFilter, Function<OWLClass, String> classLabeler) {
        if (domainFilter != null && !domainFilter.isBlank()) {
            if (!entity.isOWLObjectProperty() && !entity.isOWLDataProperty()) {
                return false;
            }
            Collection<OWLClassExpression> domains = entity.isOWLObjectProperty()
                    ? EntitySearcher.getDomains(entity.asOWLObjectProperty(), closure)
                    : EntitySearcher.getDomains(entity.asOWLDataProperty(), closure);
            if (!matchesClassExprFilter(domains, domainFilter.trim(), classLabeler)) {
                return false;
            }
        }
        if (rangeFilter != null && !rangeFilter.isBlank()) {
            if (entity.isOWLObjectProperty()) {
                if (!matchesClassExprFilter(
                        EntitySearcher.getRanges(entity.asOWLObjectProperty(), closure),
                        rangeFilter.trim(), classLabeler)) {
                    return false;
                }
            } else if (entity.isOWLDataProperty()) {
                String rf = rangeFilter.trim().toLowerCase(Locale.ROOT);
                boolean matched = false;
                for (OWLDataRange dr : EntitySearcher.getRanges(entity.asOWLDataProperty(), closure)) {
                    if (dr.isDatatype()) {
                        OWLDatatype dt = dr.asOWLDatatype();
                        if (dt.getIRI().toString().equalsIgnoreCase(rf)
                                || dt.getIRI().getShortForm().toLowerCase(Locale.ROOT).contains(rf)) {
                            matched = true;
                            break;
                        }
                    }
                }
                if (!matched) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesClassExprFilter(Collection<OWLClassExpression> exprs,
            String filter, Function<OWLClass, String> classLabeler) {
        String fl = filter.toLowerCase(Locale.ROOT);
        for (OWLClassExpression expr : exprs) {
            if (!expr.isAnonymous()) {
                OWLClass cls = expr.asOWLClass();
                if (cls.getIRI().toString().equalsIgnoreCase(filter)
                        || cls.getIRI().getShortForm().toLowerCase(Locale.ROOT).contains(fl)) {
                    return true;
                }
                String pref = classLabeler == null ? null : classLabeler.apply(cls);
                if (pref != null && pref.toLowerCase(Locale.ROOT).contains(fl)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Set<OWLEntity> allEntitiesByType(Set<OWLOntology> closure, StructuredEntityType type) {
        Set<OWLEntity> out = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            if (type == null) {
                out.addAll(ont.getSignature());
                continue;
            }
            switch (type) {
                case CLASS -> out.addAll(ont.getClassesInSignature());
                case OBJECT_PROPERTY -> out.addAll(ont.getObjectPropertiesInSignature());
                case DATA_PROPERTY -> out.addAll(ont.getDataPropertiesInSignature());
                case ANNOTATION_PROPERTY -> out.addAll(ont.getAnnotationPropertiesInSignature());
                case INDIVIDUAL -> out.addAll(ont.getIndividualsInSignature());
                case DATATYPE -> out.addAll(ont.getDatatypesInSignature());
            }
        }
        return out;
    }
}
