package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.parameters.AxiomAnnotations;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.util.InferredAxiomGenerator;
import org.semanticweb.owlapi.util.InferredClassAssertionAxiomGenerator;
import org.semanticweb.owlapi.util.InferredEquivalentClassAxiomGenerator;
import org.semanticweb.owlapi.util.InferredSubClassAxiomGenerator;
import org.semanticweb.owlapi.util.InferredSubDataPropertyAxiomGenerator;
import org.semanticweb.owlapi.util.InferredSubObjectPropertyAxiomGenerator;

/** Budgeted inferred-axiom preflight and materialization for offline RDF query snapshots. */
final class RdfInferredMaterializer {

    static final long MAX_INFERENCE_REASONER_QUERIES = 250_000L;
    static final long MAX_INFERRED_AXIOMS_PER_CATEGORY = 10_000_000L;

    private RdfInferredMaterializer() {
    }

    static RdfQueryService.MaterializationBudgets defaultBudgets() {
        return new RdfQueryService.MaterializationBudgets(
                MAX_INFERRED_AXIOMS_PER_CATEGORY,
                MAX_INFERRED_AXIOMS_PER_CATEGORY,
                MAX_INFERRED_AXIOMS_PER_CATEGORY,
                MAX_INFERRED_AXIOMS_PER_CATEGORY);
    }

    static RdfQueryService.MaterializationBudgets withPropertyAssertionBudget(
            long propertyAssertionBudget) {
        return new RdfQueryService.MaterializationBudgets(
                MAX_INFERRED_AXIOMS_PER_CATEGORY,
                MAX_INFERRED_AXIOMS_PER_CATEGORY,
                MAX_INFERRED_AXIOMS_PER_CATEGORY,
                propertyAssertionBudget);
    }

    static String materialize(OWLOntologyManager manager, OWLOntology isolated,
            OWLReasoner reasoner, RdfQueryService.MaterializationBudgets budgets) {
        RdfQueryService.MaterializationPlan plan = materializationPlan(isolated);
        return combineNotes(plan.note(), materializeInferredCategories(
                manager, isolated, reasoner, plan, budgets));
    }

    /** Conservative preflight used before asking a reasoner to enumerate inferred axioms. */
    static RdfQueryService.MaterializationPlan materializationPlan(OWLOntology ontology) {
        return materializationPlan(
                ontology.getClassesInSignature().size(),
                ontology.getIndividualsInSignature().size(),
                ontology.getObjectPropertiesInSignature().size(),
                ontology.getDataPropertiesInSignature().size());
    }

    static RdfQueryService.MaterializationPlan materializationPlan(long classes, long individuals,
            long objectProperties, long dataProperties) {
        if (classes < 0 || individuals < 0 || objectProperties < 0 || dataProperties < 0) {
            throw new IllegalArgumentException("materialization cardinalities must not be negative");
        }
        long properties = saturatedAdd(objectProperties, dataProperties);
        // OWLAPI's hierarchy/type generators query direct results once per signature subject; they do
        // not enumerate the Cartesian product. Property assertions ask for every individual/property
        // pair, so their reasoner work is that product. Result sizes are data-dependent and cannot be
        // estimated soundly up front (a theoretical n^2*p worst case would reject ordinary sparse
        // ABoxes). Every admitted category therefore receives a separate actual result budget during
        // materialization rather than relying on a theoretical worst case.
        long classHierarchyEstimate = saturatedMultiply(classes, 2);
        long classAssertionEstimate = individuals;
        long propertyHierarchyEstimate = properties;
        long propertyQueryEstimate = saturatedMultiply(individuals, properties);

        boolean classHierarchy = classHierarchyEstimate <= MAX_INFERENCE_REASONER_QUERIES;
        boolean classAssertions = classAssertionEstimate <= MAX_INFERENCE_REASONER_QUERIES;
        boolean propertyHierarchy = propertyHierarchyEstimate <= MAX_INFERENCE_REASONER_QUERIES;
        boolean propertyAssertions = propertyQueryEstimate <= MAX_INFERENCE_REASONER_QUERIES;
        List<String> skipped = new ArrayList<>();
        if (!classHierarchy) skipped.add("subclass/equivalent-class hierarchy (query estimate "
                + estimate(classHierarchyEstimate) + ")");
        if (!classAssertions) skipped.add("class assertions (query estimate "
                + estimate(classAssertionEstimate) + ")");
        if (!propertyHierarchy) skipped.add("property hierarchy (query estimate "
                + estimate(propertyHierarchyEstimate) + ")");
        if (!propertyAssertions) skipped.add("property assertions (query estimate "
                + estimate(propertyQueryEstimate) + ")");
        String note = skipped.isEmpty() ? null
                : "Some inferred categories were skipped before materialization because conservative "
                        + "cardinality estimates exceeded memory budgets: "
                        + String.join("; ", skipped) + ". Targeted reasoner tools remain available.";
        return new RdfQueryService.MaterializationPlan(classHierarchy, classAssertions,
                propertyHierarchy, propertyAssertions, note);
    }

    static String materializeInferredCategories(OWLOntologyManager manager,
            OWLOntology isolated, OWLReasoner reasoner, RdfQueryService.MaterializationPlan plan,
            RdfQueryService.MaterializationBudgets budgets) {
        List<String> notes = new ArrayList<>();
        if (plan.classHierarchy()) {
            ResultBudget budget = new ResultBudget(budgets.classHierarchy());
            addNote(notes, materializeCategory(manager, isolated, reasoner,
                    "subclass/equivalent-class hierarchy", budgets.classHierarchy(), List.of(
                            new BudgetedSubClassGenerator(budget),
                            new BudgetedEquivalentClassGenerator(budget))));
        }
        if (plan.classAssertions()) {
            ResultBudget budget = new ResultBudget(budgets.classAssertions());
            addNote(notes, materializeCategory(manager, isolated, reasoner,
                    "class assertions", budgets.classAssertions(),
                    List.of(new BudgetedClassAssertionGenerator(budget))));
        }
        if (plan.propertyHierarchy()) {
            ResultBudget budget = new ResultBudget(budgets.propertyHierarchy());
            addNote(notes, materializeCategory(manager, isolated, reasoner,
                    "property hierarchy", budgets.propertyHierarchy(), List.of(
                            new BudgetedSubObjectPropertyGenerator(budget),
                            new BudgetedSubDataPropertyGenerator(budget))));
        }
        if (plan.propertyAssertions()) {
            addNote(notes, materializePropertyAssertions(manager, isolated, reasoner,
                    budgets.propertyAssertions()));
        }
        return notes.isEmpty() ? null : String.join(" ", notes);
    }

    private static String materializeCategory(OWLOntologyManager manager,
            OWLOntology isolated, OWLReasoner reasoner, String category, long budget,
            List<InferredAxiomGenerator<? extends OWLAxiom>> generators) {
        Set<OWLAxiom> results = new HashSet<>();
        List<String> failures = new ArrayList<>();
        for (InferredAxiomGenerator<? extends OWLAxiom> generator : generators) {
            try {
                results.addAll(generator.createAxioms(manager.getOWLDataFactory(), reasoner));
            } catch (ResultBudgetExceeded exceeded) {
                // The budget bounds the whole category: drop it atomically rather than keep a
                // partial graph whose missing remainder is unpredictable.
                return categoryBudgetNote(category, budget);
            } catch (Exception failure) {
                // Match OWLAPI fillOntology's per-generator containment: one unanswerable
                // enumeration (e.g. ELK's data-property hierarchy) must not discard the sibling
                // generator's answered axioms.
                failures.add(generator.getLabel() + " — " + failure.getClass().getSimpleName()
                        + ": " + message(failure));
            }
        }
        addReferenceCompatibleAxioms(manager, isolated, results);
        return failures.isEmpty() ? null : categoryFailureNote(category, failures);
    }

    private static void addNote(List<String> notes, String note) {
        if (note != null) notes.add(note);
    }

    /**
     * Materializes inferred property assertions exactly like OWLAPI's
     * {@code InferredPropertyAssertionGenerator}, but drops the whole category and reports a
     * truncation note once the actual number of inferred assertions exceeds {@code budget}.
     * Result sizes are data-dependent, so this is the earliest point at which a sound memory bound
     * can be enforced without rejecting ordinary sparse ABoxes whose theoretical worst case is large.
     *
     * @return a truncation note when the category was dropped, otherwise {@code null}
     */
    static String materializePropertyAssertions(OWLOntologyManager manager,
            OWLOntology isolated, OWLReasoner reasoner, long budget) {
        OWLDataFactory dataFactory = manager.getOWLDataFactory();
        OWLOntology root = reasoner.getRootOntology();
        Set<OWLNamedIndividual> processed = new HashSet<>();
        Set<OWLAxiom> results = new BoundedAxiomSet<>(new ResultBudget(budget));
        try {
            for (OWLOntology ontology : root.getImportsClosure()) {
                for (OWLNamedIndividual individual : ontology.getIndividualsInSignature()) {
                    if (!processed.add(individual)) continue;
                    for (OWLObjectProperty property
                            : root.getObjectPropertiesInSignature(Imports.INCLUDED)) {
                        for (OWLNamedIndividual value : reasoner
                                .getObjectPropertyValues(individual, property).getFlattened()) {
                            results.add(dataFactory.getOWLObjectPropertyAssertionAxiom(
                                    property, individual, value));
                        }
                    }
                    for (OWLDataProperty property
                            : root.getDataPropertiesInSignature(Imports.INCLUDED)) {
                        for (OWLLiteral value
                                : reasoner.getDataPropertyValues(individual, property)) {
                            results.add(dataFactory.getOWLDataPropertyAssertionAxiom(
                                    property, individual, value));
                        }
                    }
                }
            }
        } catch (ResultBudgetExceeded exceeded) {
            return propertyAssertionTruncationNote(budget);
        } catch (Exception failure) {
            // OWLAPI's InferredOntologyGenerator.fillOntology contains each generator's failure so
            // one unsupported query (e.g. ELK's getObjectPropertyValues) or an inconsistent
            // ontology cannot take down the other inferred categories. Match that containment while
            // disclosing the dropped category instead of skipping silently.
            return "Some inferred categories were dropped during materialization because the "
                    + "active reasoner could not enumerate them: property assertions ("
                    + failure.getClass().getSimpleName() + ": " + message(failure)
                    + "). Targeted reasoner tools remain available.";
        }
        addReferenceCompatibleAxioms(manager, isolated, results);
        return null;
    }

    /** Match OWLAPI fillOntology's annotation-insensitive already-present check. */
    private static void addReferenceCompatibleAxioms(OWLOntologyManager manager,
            OWLOntology isolated, Set<? extends OWLAxiom> results) {
        Set<OWLAxiom> additions = new HashSet<>();
        for (OWLAxiom axiom : results) {
            if (!isolated.containsAxiom(axiom, Imports.INCLUDED,
                    AxiomAnnotations.IGNORE_AXIOM_ANNOTATIONS)) {
                additions.add(axiom);
            }
        }
        manager.addAxioms(isolated, additions);
    }

    private static String propertyAssertionTruncationNote(long budget) {
        return "Some inferred categories were dropped during materialization because they exceeded "
                + "memory budgets: property assertions (more than " + budget
                + " inferred assertions). Targeted reasoner tools remain available.";
    }

    private static String categoryBudgetNote(String category, long budget) {
        return "Some inferred categories were dropped during materialization because they exceeded "
                + "memory budgets: " + category + " (more than " + budget
                + " inferred axioms). Targeted reasoner tools remain available.";
    }

    private static String categoryFailureNote(String category, List<String> failures) {
        return "Some inferred categories were dropped during materialization because the "
                + "active reasoner could not fully enumerate them: " + category + " ("
                + String.join("; ", failures)
                + "); axioms the reasoner did answer were kept. "
                + "Targeted reasoner tools remain available.";
    }

    private static String combineNotes(String first, String second) {
        if (first == null) return second;
        if (second == null) return first;
        return first + " " + second;
    }

    @FunctionalInterface
    private interface EntitySource<E extends OWLEntity> {
        Set<E> entities(OWLOntology ontology);
    }

    @FunctionalInterface
    private interface EntityAxiomAdder<E extends OWLEntity, A extends OWLAxiom> {
        void add(E entity, Set<A> results);
    }

    private static <E extends OWLEntity, A extends OWLAxiom> Set<A> createBudgetedAxioms(
            OWLReasoner reasoner, ResultBudget budget, EntitySource<E> source,
            EntityAxiomAdder<E, A> adder) {
        long checkpoint = budget.checkpoint();
        Set<E> processed = new HashSet<>();
        Set<A> results = new BoundedAxiomSet<>(budget);
        try {
            for (OWLOntology ontology : reasoner.getRootOntology().getImportsClosure()) {
                for (E entity : source.entities(ontology)) {
                    if (processed.add(entity)) adder.add(entity, results);
                }
            }
            return results;
        } catch (ResultBudgetExceeded exceeded) {
            // The caller drops the whole category, so no later generator may reuse this budget.
            throw exceeded;
        } catch (RuntimeException | Error failure) {
            // createAxioms discards this generator's partial set when it fails. Its tentative
            // claims must be discarded with it or a later successful sibling can spuriously
            // overflow even though the category's retained result set is within budget.
            budget.restore(checkpoint);
            throw failure;
        }
    }

    private static final class BudgetedSubClassGenerator
            extends InferredSubClassAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedSubClassGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLSubClassOfAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class BudgetedEquivalentClassGenerator
            extends InferredEquivalentClassAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedEquivalentClassGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLEquivalentClassesAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class BudgetedClassAssertionGenerator
            extends InferredClassAssertionAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedClassAssertionGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLClassAssertionAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class BudgetedSubObjectPropertyGenerator
            extends InferredSubObjectPropertyAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedSubObjectPropertyGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLSubObjectPropertyOfAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class BudgetedSubDataPropertyGenerator
            extends InferredSubDataPropertyAxiomGenerator {
        private final ResultBudget budget;

        private BudgetedSubDataPropertyGenerator(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public Set<OWLSubDataPropertyOfAxiom> createAxioms(OWLDataFactory dataFactory,
                OWLReasoner reasoner) {
            return createBudgetedAxioms(reasoner, budget, ontology -> getEntities(ontology),
                    (entity, results) -> addAxioms(entity, reasoner, dataFactory, results));
        }
    }

    private static final class ResultBudget {
        private final long limit;
        private long used;

        private ResultBudget(long limit) {
            if (limit < 0) {
                throw new IllegalArgumentException("materialization budget must not be negative");
            }
            this.limit = limit;
        }

        private void claim() {
            if (used >= limit) throw new ResultBudgetExceeded();
            used++;
        }

        private long checkpoint() {
            return used;
        }

        private void restore(long checkpoint) {
            if (checkpoint < 0 || checkpoint > used) {
                throw new IllegalArgumentException("invalid materialization budget checkpoint");
            }
            used = checkpoint;
        }
    }

    private static final class ResultBudgetExceeded extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static final class BoundedAxiomSet<A extends OWLAxiom> extends AbstractSet<A> {
        private final Set<A> delegate = new HashSet<>();
        private final ResultBudget budget;

        private BoundedAxiomSet(ResultBudget budget) {
            this.budget = budget;
        }

        @Override
        public boolean add(A axiom) {
            if (delegate.contains(axiom)) return false;
            budget.claim();
            return delegate.add(axiom);
        }

        @Override
        public Iterator<A> iterator() {
            return delegate.iterator();
        }

        @Override
        public int size() {
            return delegate.size();
        }
    }

    private static long saturatedMultiply(long left, long right) {
        if (left == 0 || right == 0) return 0;
        return left > Long.MAX_VALUE / right ? Long.MAX_VALUE : left * right;
    }

    private static long saturatedAdd(long left, long right) {
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private static String estimate(long value) {
        return value == Long.MAX_VALUE ? ">=" + Long.MAX_VALUE : Long.toString(value);
    }

    private static String message(Throwable error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
