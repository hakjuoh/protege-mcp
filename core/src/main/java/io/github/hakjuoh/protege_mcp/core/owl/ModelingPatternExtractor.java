package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLObjectAllValuesFrom;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.search.EntitySearcher;

/**
 * Extracts recurring structural modeling patterns (restriction templates and relation signatures)
 * from an OWL ontology or imports closure.
 */
public final class ModelingPatternExtractor {

    private static final int MAX_PATTERNS = 50;

    private record PatternKey(String parentIri, String propertyIri, String quantifier, String fillerIri) {
    }

    private ModelingPatternExtractor() {
    }

    public static Map<String, Object> extract(OWLOntology active, boolean includeImports) {
        if (active == null) {
            return Map.of("restriction_patterns", List.of(), "relation_signatures", List.of());
        }
        Set<OWLOntology> scope = includeImports ? active.getImportsClosure() : Set.of(active);
        Set<OWLOntology> closure = active.getImportsClosure();

        Map<PatternKey, List<String>> patternClasses = new LinkedHashMap<>();
        for (OWLOntology ont : scope) {
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (ax.getSubClass().isAnonymous()) {
                    continue;
                }
                OWLClass sub = ax.getSubClass().asOWLClass();
                String parentIri = findNamedParent(sub, scope);
                collectRestrictionPatterns(sub.getIRI().toString(), parentIri,
                        ax.getSuperClass(), patternClasses);
            }
        }

        List<Map<String, Object>> restrictionPatterns = patternClasses.entrySet().stream()
                .filter(e -> e.getValue().size() >= 2)
                .sorted(Comparator.<Map.Entry<PatternKey, List<String>>>comparingInt(
                                e -> e.getValue().size()).reversed()
                        .thenComparing(e -> e.getKey().propertyIri())
                        .thenComparing(e -> e.getKey().fillerIri()))
                .limit(MAX_PATTERNS)
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    if (e.getKey().parentIri() != null) {
                        m.put("parent_iri", e.getKey().parentIri());
                    }
                    m.put("property_iri", e.getKey().propertyIri());
                    m.put("quantifier", e.getKey().quantifier());
                    m.put("filler_iri", e.getKey().fillerIri());
                    m.put("support_count", e.getValue().size());
                    m.put("example_classes", e.getValue().stream().limit(5).toList());
                    return m;
                })
                .toList();

        List<Map<String, Object>> relationSignatures = new ArrayList<>();
        Set<OWLObjectProperty> seenProps = new LinkedHashSet<>();
        for (OWLOntology ont : scope) {
            seenProps.addAll(ont.getObjectPropertiesInSignature());
        }
        for (OWLObjectProperty op : seenProps) {
            if (op.isBuiltIn() || relationSignatures.size() >= MAX_PATTERNS) {
                continue;
            }
            List<String> domains = EntitySearcher.getDomains(op, scope).stream()
                    .filter(d -> !d.isAnonymous())
                    .map(d -> d.asOWLClass().getIRI().toString())
                    .distinct().sorted().toList();
            List<String> ranges = EntitySearcher.getRanges(op, scope).stream()
                    .filter(r -> !r.isAnonymous())
                    .map(r -> r.asOWLClass().getIRI().toString())
                    .distinct().sorted().toList();
            if (!domains.isEmpty() || !ranges.isEmpty()) {
                Map<String, Object> sig = new LinkedHashMap<>();
                sig.put("property_iri", op.getIRI().toString());
                String label = HeadlessEntitySupport.preferredLabel(op, closure);
                if (label != null) {
                    sig.put("label", label);
                }
                sig.put("domains", domains);
                sig.put("ranges", ranges);
                relationSignatures.add(sig);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("restriction_patterns", restrictionPatterns);
        out.put("relation_signatures", relationSignatures);
        return out;
    }

    private static String findNamedParent(OWLClass sub, Set<OWLOntology> scope) {
        for (OWLClassExpression sup : EntitySearcher.getSuperClasses(sub, scope)) {
            if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                return sup.asOWLClass().getIRI().toString();
            }
        }
        return null;
    }

    private static void collectRestrictionPatterns(String subIri, String parentIri,
            OWLClassExpression expr, Map<PatternKey, List<String>> out) {
        for (OWLClassExpression conjunct : expr.asConjunctSet()) {
            if (conjunct instanceof OWLObjectSomeValuesFrom sv
                    && !sv.getProperty().isAnonymous()
                    && !sv.getFiller().isAnonymous()) {
                PatternKey key = new PatternKey(parentIri,
                        sv.getProperty().asOWLObjectProperty().getIRI().toString(),
                        "some", sv.getFiller().asOWLClass().getIRI().toString());
                out.computeIfAbsent(key, ignored -> new ArrayList<>()).add(subIri);
            } else if (conjunct instanceof OWLObjectAllValuesFrom av
                    && !av.getProperty().isAnonymous()
                    && !av.getFiller().isAnonymous()) {
                PatternKey key = new PatternKey(parentIri,
                        av.getProperty().asOWLObjectProperty().getIRI().toString(),
                        "only", av.getFiller().asOWLClass().getIRI().toString());
                out.computeIfAbsent(key, ignored -> new ArrayList<>()).add(subIri);
            }
        }
    }
}
