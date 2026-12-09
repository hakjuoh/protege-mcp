package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Shared reasoner-backed evaluator for {@code query_lang="dl"} competency questions, formatting DL
 * class-expression results into the {@code SELECT}-compatible row envelope judged by
 * {@link CompetencyQuestionService}.
 */
public final class HeadlessDlQueryService {

    private HeadlessDlQueryService() {
    }

    public static boolean isCompatibleFactory(OWLReasonerFactory factory, String reasonerName) {
        if (factory == null) {
            return false;
        }
        return isCompatibleIdentifiers(factory.getClass().getName(),
                reasonerName == null ? safeName(factory) : reasonerName);
    }

    public static boolean isCompatibleReasoner(OWLReasoner reasoner) {
        if (reasoner == null) {
            return false;
        }
        String name;
        try {
            name = reasoner.getReasonerName();
        } catch (RuntimeException ignored) {
            name = null;
        }
        return isCompatibleIdentifiers(reasoner.getClass().getName(), name);
    }

    private static boolean isCompatibleIdentifiers(String className, String reasonerName) {
        String cls = className == null ? "" : className.toLowerCase(Locale.ROOT);
        String name = reasonerName == null ? "" : reasonerName.toLowerCase(Locale.ROOT);
        if (cls.contains("noopreasoner") || cls.contains("nullreasoner")
                || cls.contains("structuralreasoner")) {
            return false;
        }
        return !"none".equals(name) && !"null".equals(name)
                && !name.contains("no-op") && !name.contains("structural");
    }

    private static String safeName(OWLReasonerFactory factory) {
        try {
            return factory.getReasonerName();
        } catch (RuntimeException ignored) {
            return factory.getClass().getSimpleName();
        }
    }

    /** Execute a Manchester OWL class-expression query against an isolated snapshot via {@code factory}. */
    public static Map<String, Object> executeWithFactory(OWLOntology ontology,
            OWLReasonerFactory factory, String query, int limit, long timeoutMs) {
        return executeWithFactory(ontology, Map.of(), factory, query, limit, timeoutMs);
    }

    /**
     * Execute a Manchester OWL class-expression query against an isolated snapshot via {@code factory},
     * binding explicit policy/ontology {@code prefixes}.
     */
    public static Map<String, Object> executeWithFactory(OWLOntology ontology,
            Map<String, String> prefixes, OWLReasonerFactory factory, String query, int limit,
            long timeoutMs) {
        if (ontology == null) {
            throw new IllegalArgumentException("ontology must not be null");
        }
        if (factory == null) {
            throw new IllegalStateException(
                    "No compatible OWL reasoner is available to execute query_lang='dl'.");
        }
        OWLReasoner reasoner = factory.createReasoner(ontology,
                new SimpleConfiguration(Math.max(1L, timeoutMs)));
        try {
            if (!isCompatibleReasoner(reasoner)) {
                throw new IllegalStateException("Selected reasoner is not a compatible DL reasoner "
                        + "for query_lang='dl' competency questions.");
            }
            return execute(ontology, ontology.getImportsClosure(), prefixes, reasoner, query,
                    limit);
        } finally {
            try {
                reasoner.dispose();
            } catch (RuntimeException ignored) {
            }
        }
    }

    /** Evaluate a Manchester OWL class-expression query over asserted structure only. */
    static Map<String, Object> executeAsserted(OWLOntology ontology,
            Map<String, String> prefixes, String query, int limit) {
        if (ontology == null) {
            throw new IllegalArgumentException("ontology must not be null");
        }
        OWLReasoner reasoner = new org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory()
                .createReasoner(ontology);
        try {
            return execute(ontology, ontology.getImportsClosure(), prefixes, reasoner, query, limit);
        } finally {
            try {
                reasoner.dispose();
            } catch (RuntimeException ignored) {
            }
        }
    }

    /** Evaluate a Manchester OWL class-expression query over a classified, consistent {@code reasoner}. */
    public static Map<String, Object> execute(OWLOntology active, Set<OWLOntology> closure,
            OWLReasoner reasoner, String query, int limit) {
        return execute(active, closure, Map.of(), reasoner, query, limit);
    }

    /**
     * Evaluate a Manchester OWL class-expression query over a classified, consistent {@code reasoner},
     * resolving CURIEs against ontology prefixes merged with explicit {@code prefixes}.
     */
    public static Map<String, Object> execute(OWLOntology active, Set<OWLOntology> closure,
            Map<String, String> prefixes, OWLReasoner reasoner, String query, int limit) {
        if (active == null || closure == null || reasoner == null) {
            throw new IllegalArgumentException("active, closure, and reasoner must not be null");
        }
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("DL competency question query must not be blank");
        }
        if (!isCompatibleReasoner(reasoner)) {
            throw new IllegalStateException("Selected reasoner is not a compatible DL reasoner "
                    + "for query_lang='dl' competency questions.");
        }
        if (!reasoner.isConsistent()) {
            throw new IllegalStateException("Ontology is inconsistent; query_lang='dl' "
                    + "competency questions cannot execute soundly.");
        }

        final OWLClassExpression ce;
        try {
            ce = HeadlessEntitySupport.parseClassExpression(active, closure, prefixes, query, false);
        } catch (HeadlessEntitySupport.ResolutionException invalid) {
            throw new IllegalArgumentException(invalid.getMessage(), invalid);
        }

        Set<OWLClass> matchingClasses = new LinkedHashSet<>();
        for (OWLClass eq : reasoner.getEquivalentClasses(ce).getEntitiesMinusBottom()) {
            if (!eq.isOWLThing() && (ce.isAnonymous() || !eq.equals(ce.asOWLClass()))) {
                matchingClasses.add(eq);
            }
        }
        for (OWLClass sub : reasoner.getSubClasses(ce, false).getFlattened()) {
            if (!sub.isOWLNothing() && !sub.isOWLThing()) {
                matchingClasses.add(sub);
            }
        }

        Set<OWLNamedIndividual> matchingIndividuals = new LinkedHashSet<>(
                reasoner.getInstances(ce, false).getFlattened());

        record Entry(String kind, String iri, String label) {
        }
        Map<String, Entry> deduplicated = new LinkedHashMap<>();
        for (OWLClass cls : matchingClasses) {
            String iri = cls.getIRI().toString();
            deduplicated.put("Class|" + iri,
                    new Entry("Class", iri, HeadlessEntitySupport.display(cls, closure)));
        }
        for (OWLNamedIndividual ind : matchingIndividuals) {
            String iri = ind.getIRI().toString();
            deduplicated.put("NamedIndividual|" + iri,
                    new Entry("NamedIndividual", iri, HeadlessEntitySupport.display(ind, closure)));
        }

        List<Entry> sorted = new ArrayList<>(deduplicated.values());
        sorted.sort(Comparator.comparing(Entry::kind).thenComparing(Entry::iri));

        int max = Math.max(0, limit);
        List<Map<String, Object>> bindings = new ArrayList<>();
        boolean truncated = false;
        for (Entry entry : sorted) {
            if (bindings.size() >= max) {
                truncated = true;
                break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("entity", uriCell(entry.iri()));
            row.put("kind", literalCell(entry.kind()));
            row.put("label", literalCell(entry.label()));
            bindings.add(row);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query_type", "SELECT");
        out.put("vars", List.of("entity", "kind", "label"));
        out.put("count", bindings.size());
        out.put("bindings", bindings);
        if (truncated) {
            out.put("truncated", true);
        }
        return out;
    }

    private static Map<String, Object> uriCell(String value) {
        Map<String, Object> cell = new LinkedHashMap<>();
        cell.put("type", "uri");
        cell.put("value", value);
        return cell;
    }

    private static Map<String, Object> literalCell(String value) {
        Map<String, Object> cell = new LinkedHashMap<>();
        cell.put("type", "literal");
        cell.put("value", value == null ? "" : value);
        return cell;
    }
}
