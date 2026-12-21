package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.semanticweb.owlapi.change.CoerceConstantsIntoDataPropertyRange;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAsymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataMinCardinality;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalDataPropertyAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLInverseFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLIrreflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLReflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLTransitiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.util.OWLObjectDuplicator;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.AxiomRefactorOperation;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.AxiomRefactorResult;

/**
 * Deterministic planners for structural OWL axiom refactoring operations.
 */
final class OntologyAxiomRefactorer {

    private OntologyAxiomRefactorer() {
    }

    static AxiomRefactorResult planAxiomRefactoring(
            AxiomRefactorOperation op,
            OWLDataFactory df,
            Set<OWLOntology> targets,
            Set<OWLOntology> closure,
            Set<IRI> entityFilter) {
        OWLOntology defaultActive = (targets == null || targets.isEmpty())
                ? null : OntologyRefactorSupport.sortedOntologies(targets).get(0);
        return planAxiomRefactoring(op, df, defaultActive, targets, closure, entityFilter);
    }

    static AxiomRefactorResult planAxiomRefactoring(
            AxiomRefactorOperation op,
            OWLDataFactory df,
            OWLOntology activeOntology,
            Set<OWLOntology> targets,
            Set<OWLOntology> closure,
            Set<IRI> entityFilter) {
        Objects.requireNonNull(op, "op");
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(targets, "targets");
        Set<OWLOntology> effectiveClosure = closure == null ? targets : closure;
        Set<IRI> filter = entityFilter == null ? Set.of() : entityFilter;

        return switch (op) {
            case CONVERT_PUN_ASSERTIONS_TO_ANNOTATIONS ->
                    planConvertPunAssertions(df, targets, effectiveClosure, filter);
            case COERCE_DATA_PROPERTY_VALUES ->
                    planCoerceDataValues(df, targets, filter);
            case SPLIT_SUBCLASS_AXIOMS ->
                    planSplitSubClassAxioms(df, targets, filter);
            case AMALGAMATE_SUBCLASS_AXIOMS ->
                    planAmalgamateSubClassAxioms(df, targets, filter);
            case SPLIT_DISJOINT_CLASSES ->
                    planSplitDisjointClasses(df, targets, filter);
            case AMALGAMATE_DISJOINT_CLASSES ->
                    planAmalgamateDisjointClasses(df, targets, filter);
            case CONVERT_MIN1_TO_SOME ->
                    planConvertMin1ToSome(df, targets, filter);
            case CONVERT_TO_PRIMITIVE ->
                    planConvertToPrimitive(df, targets, filter);
            case CONVERT_TO_DEFINED ->
                    planConvertToDefined(df, activeOntology, targets, filter);
            case ADD_COVERING_AXIOM ->
                    planAddCoveringAxiom(df, activeOntology, targets, filter);
            case REMOVE_DISJOINT_AXIOMS ->
                    planRemoveDisjointAxioms(df, targets, filter);
        };
    }

    private static AxiomRefactorResult planConvertPunAssertions(
            OWLDataFactory df, Set<OWLOntology> targets, Set<OWLOntology> closure, Set<IRI> filter) {
        Set<IRI> declaredClasses = new LinkedHashSet<>();
        for (OWLOntology o : closure) {
            for (OWLClass c : o.getClassesInSignature()) {
                declaredClasses.add(c.getIRI());
            }
        }
        List<OWLOntologyChange> changes = new ArrayList<>();
        Set<OWLAxiom> removedAxioms = new LinkedHashSet<>();
        Set<OWLDataProperty> usedDataProps = new LinkedHashSet<>();
        Set<OWLObjectProperty> usedObjProps = new LinkedHashSet<>();
        Set<OWLNamedIndividual> touchedIndividuals = new LinkedHashSet<>();
        Set<OWLAnnotationProperty> declaredAnnProps = new LinkedHashSet<>();

        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            List<OWLNamedIndividual> individuals = new ArrayList<>(ont.getIndividualsInSignature());
            individuals.sort(Comparator.comparing(e -> e.getIRI().toString()));
            for (OWLNamedIndividual ind : individuals) {
                IRI iri = ind.getIRI();
                if (!declaredClasses.contains(iri)) {
                    continue;
                }
                if (!filter.isEmpty() && !filter.contains(iri)) {
                    continue;
                }
                for (OWLDataPropertyAssertionAxiom ax : OntologyRefactorSupport.sortedAxioms(
                        ont.getDataPropertyAssertionAxioms(ind))) {
                    if (ax.getProperty().isAnonymous()) {
                        continue;
                    }
                    OWLDataProperty dp = ax.getProperty().asOWLDataProperty();
                    OWLAnnotationProperty ap = df.getOWLAnnotationProperty(dp.getIRI());
                    OWLAnnotationAssertionAxiom annAx = df.getOWLAnnotationAssertionAxiom(
                            ap, iri, ax.getObject(), ax.getAnnotations());
                    if (!ap.isBuiltIn() && !OntologyRefactorSupport.isDeclaredAnywhere(targets, ap)
                            && declaredAnnProps.add(ap)) {
                        changes.add(new AddAxiom(ont, df.getOWLDeclarationAxiom(ap)));
                    }
                    changes.add(new RemoveAxiom(ont, ax));
                    changes.add(new AddAxiom(ont, annAx));
                    removedAxioms.add(ax);
                    usedDataProps.add(dp);
                    touchedIndividuals.add(ind);
                }
                for (OWLObjectPropertyAssertionAxiom ax : OntologyRefactorSupport.sortedAxioms(
                        ont.getObjectPropertyAssertionAxioms(ind))) {
                    if (ax.getProperty().isAnonymous() || !ax.getObject().isNamed()) {
                        continue;
                    }
                    OWLObjectProperty op = ax.getProperty().asOWLObjectProperty();
                    OWLAnnotationProperty ap = df.getOWLAnnotationProperty(op.getIRI());
                    OWLAnnotationAssertionAxiom annAx = df.getOWLAnnotationAssertionAxiom(
                            ap, iri, ax.getObject().asOWLNamedIndividual().getIRI(), ax.getAnnotations());
                    if (!ap.isBuiltIn() && !OntologyRefactorSupport.isDeclaredAnywhere(targets, ap)
                            && declaredAnnProps.add(ap)) {
                        changes.add(new AddAxiom(ont, df.getOWLDeclarationAxiom(ap)));
                    }
                    changes.add(new RemoveAxiom(ont, ax));
                    changes.add(new AddAxiom(ont, annAx));
                    removedAxioms.add(ax);
                    usedObjProps.add(op);
                    touchedIndividuals.add(ind);
                }
            }
        }

        if (changes.isEmpty()) {
            return new AxiomRefactorResult(List.of(), 0, 0, List.of(), List.of());
        }

        // Remove individual declarations only when no non-removed logical axioms reference the individual.
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            for (OWLNamedIndividual ind : touchedIndividuals) {
                boolean hasRemainingLogical = false;
                for (OWLAxiom ax : ont.getReferencingAxioms(ind)) {
                    if (!removedAxioms.contains(ax) && ax.isLogicalAxiom()) {
                        hasRemainingLogical = true;
                        break;
                    }
                }
                if (!hasRemainingLogical) {
                    for (OWLDeclarationAxiom decl : OntologyRefactorSupport.sortedAxioms(
                            ont.getDeclarationAxioms(ind))) {
                        changes.add(new RemoveAxiom(ont, decl));
                        removedAxioms.add(decl);
                    }
                }
            }
        }

        List<String> warnings = new ArrayList<>();
        for (OWLDataProperty dp : usedDataProps) {
            boolean stillUsed = false;
            for (OWLOntology ont : targets) {
                for (OWLAxiom ax : ont.getReferencingAxioms(dp)) {
                    if (!removedAxioms.contains(ax) && !(ax instanceof OWLDeclarationAxiom)
                            && !isDataPropertySchemaAxiom(ax, dp)) {
                        stillUsed = true;
                        break;
                    }
                }
                if (stillUsed) {
                    break;
                }
            }
            if (!stillUsed) {
                for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
                    for (OWLAxiom ax : OntologyRefactorSupport.sortedAxioms(ont.getAxioms(dp))) {
                        changes.add(new RemoveAxiom(ont, ax));
                    }
                    for (OWLDeclarationAxiom decl : OntologyRefactorSupport.sortedAxioms(
                            ont.getDeclarationAxioms(dp))) {
                        changes.add(new RemoveAxiom(ont, decl));
                    }
                }
            } else {
                warnings.add("DataProperty <" + dp.getIRI() + "> is still referenced in other logical"
                        + " axioms; its property declaration was retained.");
            }
        }
        for (OWLObjectProperty op : usedObjProps) {
            boolean stillUsed = false;
            for (OWLOntology ont : targets) {
                for (OWLAxiom ax : ont.getReferencingAxioms(op)) {
                    if (!removedAxioms.contains(ax) && !(ax instanceof OWLDeclarationAxiom)
                            && !isObjectPropertySchemaAxiom(ax, op)) {
                        stillUsed = true;
                        break;
                    }
                }
                if (stillUsed) {
                    break;
                }
            }
            if (!stillUsed) {
                for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
                    for (OWLAxiom ax : OntologyRefactorSupport.sortedAxioms(ont.getAxioms(op))) {
                        changes.add(new RemoveAxiom(ont, ax));
                    }
                    for (OWLDeclarationAxiom decl : OntologyRefactorSupport.sortedAxioms(
                            ont.getDeclarationAxioms(op))) {
                        changes.add(new RemoveAxiom(ont, decl));
                    }
                }
            } else {
                warnings.add("ObjectProperty <" + op.getIRI() + "> is still referenced in other logical"
                        + " axioms; its property declaration was retained.");
            }
        }

        return summarizeAxiomChanges(changes, warnings);
    }

    private static AxiomRefactorResult planCoerceDataValues(
            OWLDataFactory df, Set<OWLOntology> targets, Set<IRI> filter) {
        CoerceConstantsIntoDataPropertyRange coercer = new CoerceConstantsIntoDataPropertyRange(df, targets);
        List<OWLOntologyChange> raw = coercer.getChanges();
        if (filter.isEmpty()) {
            return summarizeAxiomChanges(raw, List.of());
        }
        List<OWLOntologyChange> filtered = new ArrayList<>();
        for (int i = 0; i + 1 < raw.size(); i += 2) {
            OWLOntologyChange first = raw.get(i);
            OWLOntologyChange second = raw.get(i + 1);
            if (first.isAxiomChange() && OntologyRefactorSupport.matchesEntityFilter(first.getAxiom(), filter)) {
                filtered.add(first);
                filtered.add(second);
            }
        }
        return summarizeAxiomChanges(filtered, List.of());
    }

    private static AxiomRefactorResult planSplitSubClassAxioms(
            OWLDataFactory df, Set<OWLOntology> targets, Set<IRI> filter) {
        List<OWLOntologyChange> changes = new ArrayList<>();
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            for (OWLSubClassOfAxiom ax : OntologyRefactorSupport.sortedAxioms(
                    ont.getAxioms(AxiomType.SUBCLASS_OF))) {
                if (!matchesSubClassFilter(ax, filter)) {
                    continue;
                }
                if (!(ax.getSuperClass() instanceof OWLObjectIntersectionOf)) {
                    continue;
                }
                NavigableSet<OWLClassExpression> conjuncts = new TreeSet<>();
                flattenIntersection(ax.getSuperClass(), conjuncts);
                if (conjuncts.size() <= 1) {
                    continue;
                }
                changes.add(new RemoveAxiom(ont, ax));
                for (OWLClassExpression c : conjuncts) {
                    changes.add(new AddAxiom(ont, df.getOWLSubClassOfAxiom(
                            ax.getSubClass(), c, ax.getAnnotations())));
                }
            }
        }
        return summarizeAxiomChanges(changes, List.of());
    }

    private static AxiomRefactorResult planAmalgamateSubClassAxioms(
            OWLDataFactory df, Set<OWLOntology> targets, Set<IRI> filter) {
        record GroupKey(OWLClassExpression subClass, Set<OWLAnnotation> annotations) {
        }
        List<OWLOntologyChange> changes = new ArrayList<>();
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            Map<GroupKey, List<OWLSubClassOfAxiom>> groups = new LinkedHashMap<>();
            for (OWLSubClassOfAxiom ax : OntologyRefactorSupport.sortedAxioms(
                    ont.getAxioms(AxiomType.SUBCLASS_OF))) {
                if (!matchesSubClassFilter(ax, filter)) {
                    continue;
                }
                groups.computeIfAbsent(new GroupKey(ax.getSubClass(), ax.getAnnotations()),
                        k -> new ArrayList<>()).add(ax);
            }
            for (Map.Entry<GroupKey, List<OWLSubClassOfAxiom>> entry : groups.entrySet()) {
                List<OWLSubClassOfAxiom> list = entry.getValue();
                if (list.size() < 2) {
                    continue;
                }
                NavigableSet<OWLClassExpression> conjuncts = new TreeSet<>();
                for (OWLSubClassOfAxiom ax : list) {
                    flattenIntersection(ax.getSuperClass(), conjuncts);
                }
                if (conjuncts.size() < 2) {
                    continue;
                }
                OWLClassExpression merged = df.getOWLObjectIntersectionOf(conjuncts);
                for (OWLSubClassOfAxiom ax : list) {
                    changes.add(new RemoveAxiom(ont, ax));
                }
                changes.add(new AddAxiom(ont, df.getOWLSubClassOfAxiom(
                        entry.getKey().subClass(), merged, entry.getKey().annotations())));
            }
        }
        return summarizeAxiomChanges(changes, List.of());
    }

    private static AxiomRefactorResult planSplitDisjointClasses(
            OWLDataFactory df, Set<OWLOntology> targets, Set<IRI> filter) {
        List<OWLOntologyChange> changes = new ArrayList<>();
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            for (OWLDisjointClassesAxiom ax : OntologyRefactorSupport.sortedAxioms(
                    ont.getAxioms(AxiomType.DISJOINT_CLASSES))) {
                if (!OntologyRefactorSupport.matchesEntityFilter(ax, filter)) {
                    continue;
                }
                List<OWLClassExpression> classes = new ArrayList<>(ax.getClassExpressions());
                if (classes.size() < 3) {
                    continue;
                }
                Collections.sort(classes);
                changes.add(new RemoveAxiom(ont, ax));
                for (int i = 0; i < classes.size(); i++) {
                    for (int j = i + 1; j < classes.size(); j++) {
                        changes.add(new AddAxiom(ont, df.getOWLDisjointClassesAxiom(
                                Set.of(classes.get(i), classes.get(j)), ax.getAnnotations())));
                    }
                }
            }
        }
        return summarizeAxiomChanges(changes, List.of());
    }

    private static AxiomRefactorResult planAmalgamateDisjointClasses(
            OWLDataFactory df, Set<OWLOntology> targets, Set<IRI> filter) {
        record Edge(OWLClassExpression u, OWLClassExpression v) implements Comparable<Edge> {
            static Edge of(OWLClassExpression a, OWLClassExpression b) {
                return a.compareTo(b) <= 0 ? new Edge(a, b) : new Edge(b, a);
            }

            @Override
            public int compareTo(Edge o) {
                int c = u.compareTo(o.u);
                return c != 0 ? c : v.compareTo(o.v);
            }
        }

        List<OWLOntologyChange> changes = new ArrayList<>();
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            Map<Set<OWLAnnotation>, List<OWLDisjointClassesAxiom>> byAnns = new LinkedHashMap<>();
            for (OWLDisjointClassesAxiom ax : OntologyRefactorSupport.sortedAxioms(
                    ont.getAxioms(AxiomType.DISJOINT_CLASSES))) {
                if (!OntologyRefactorSupport.matchesEntityFilter(ax, filter)) {
                    continue;
                }
                if (ax.getClassExpressions().size() >= 2) {
                    byAnns.computeIfAbsent(ax.getAnnotations(), k -> new ArrayList<>()).add(ax);
                }
            }
            for (Map.Entry<Set<OWLAnnotation>, List<OWLDisjointClassesAxiom>> entry : byAnns.entrySet()) {
                List<OWLDisjointClassesAxiom> origAxioms = entry.getValue();
                if (origAxioms.size() < 2) {
                    continue;
                }
                Map<OWLClassExpression, NavigableSet<OWLClassExpression>> adj = new LinkedHashMap<>();
                NavigableSet<Edge> remainingEdges = new TreeSet<>();
                for (OWLDisjointClassesAxiom ax : origAxioms) {
                    List<OWLClassExpression> members = new ArrayList<>(ax.getClassExpressions());
                    Collections.sort(members);
                    for (int i = 0; i < members.size(); i++) {
                        for (int j = i + 1; j < members.size(); j++) {
                            OWLClassExpression a = members.get(i);
                            OWLClassExpression b = members.get(j);
                            adj.computeIfAbsent(a, k -> new TreeSet<>()).add(b);
                            adj.computeIfAbsent(b, k -> new TreeSet<>()).add(a);
                            remainingEdges.add(Edge.of(a, b));
                        }
                    }
                }
                if (remainingEdges.isEmpty()) {
                    continue;
                }

                List<OWLDisjointClassesAxiom> mergedAxioms = new ArrayList<>();
                while (!remainingEdges.isEmpty()) {
                    Edge seed = remainingEdges.first();
                    NavigableSet<OWLClassExpression> clique = new TreeSet<>();
                    clique.add(seed.u());
                    clique.add(seed.v());

                    // Candidate vertices adjacent to every member of the current seed.
                    NavigableSet<OWLClassExpression> candidates = new TreeSet<>(
                            adj.getOrDefault(seed.u(), Collections.emptyNavigableSet()));
                    candidates.retainAll(adj.getOrDefault(seed.v(), Collections.emptyNavigableSet()));
                    candidates.removeAll(clique);

                    while (!candidates.isEmpty()) {
                        OWLClassExpression best = null;
                        int bestUncovered = -1;
                        for (OWLClassExpression cand : candidates) {
                            NavigableSet<OWLClassExpression> candAdj = adj.get(cand);
                            if (candAdj == null || !candAdj.containsAll(clique)) {
                                continue;
                            }
                            int uncovered = 0;
                            for (OWLClassExpression member : clique) {
                                if (remainingEdges.contains(Edge.of(cand, member))) {
                                    uncovered++;
                                }
                            }
                            if (uncovered > bestUncovered
                                    || (uncovered == bestUncovered && best != null && cand.compareTo(best) < 0)) {
                                best = cand;
                                bestUncovered = uncovered;
                            }
                        }
                        if (best == null) {
                            break;
                        }
                        clique.add(best);
                        candidates.remove(best);
                    }

                    List<OWLClassExpression> cliqueList = new ArrayList<>(clique);
                    for (int i = 0; i < cliqueList.size(); i++) {
                        for (int j = i + 1; j < cliqueList.size(); j++) {
                            remainingEdges.remove(Edge.of(cliqueList.get(i), cliqueList.get(j)));
                        }
                    }
                    mergedAxioms.add(df.getOWLDisjointClassesAxiom(clique, entry.getKey()));
                }

                Set<OWLDisjointClassesAxiom> origSet = new LinkedHashSet<>(origAxioms);
                Set<OWLDisjointClassesAxiom> mergedSet = new LinkedHashSet<>(mergedAxioms);
                if (mergedSet.size() >= origSet.size() || origSet.equals(mergedSet)) {
                    continue;
                }
                for (OWLDisjointClassesAxiom ax : origSet) {
                    if (!mergedSet.contains(ax)) {
                        changes.add(new RemoveAxiom(ont, ax));
                    }
                }
                for (OWLDisjointClassesAxiom ax : mergedSet) {
                    if (!origSet.contains(ax)) {
                        changes.add(new AddAxiom(ont, ax));
                    }
                }
            }
        }
        return summarizeAxiomChanges(changes, List.of());
    }

    private static AxiomRefactorResult planConvertMin1ToSome(
            OWLDataFactory df, Set<OWLOntology> targets, Set<IRI> filter) {
        OWLObjectDuplicator duplicator = new OWLObjectDuplicator(df) {
            @Override
            public void visit(OWLObjectMinCardinality ce) {
                if (ce.getCardinality() == 1 && ce.isQualified()) {
                    visit(df.getOWLObjectSomeValuesFrom(ce.getProperty(), ce.getFiller()));
                } else {
                    super.visit(ce);
                }
            }

            @Override
            public void visit(OWLDataMinCardinality ce) {
                if (ce.getCardinality() == 1 && ce.isQualified()) {
                    OWLDataRange range = ce.getFiller();
                    visit(df.getOWLDataSomeValuesFrom(ce.getProperty(), range));
                } else {
                    super.visit(ce);
                }
            }
        };

        List<OWLOntologyChange> changes = new ArrayList<>();
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            for (OWLAxiom ax : OntologyRefactorSupport.sortedAxioms(ont.getLogicalAxioms())) {
                if (!OntologyRefactorSupport.matchesEntityFilter(ax, filter)) {
                    continue;
                }
                OWLAxiom rewritten = duplicator.duplicateObject(ax);
                if (!rewritten.equals(ax)) {
                    changes.add(new RemoveAxiom(ont, ax));
                    changes.add(new AddAxiom(ont, rewritten));
                }
            }
        }
        return summarizeAxiomChanges(changes, List.of());
    }

    private static AxiomRefactorResult planConvertToPrimitive(
            OWLDataFactory df, Set<OWLOntology> targets, Set<IRI> filter) {
        if (filter.isEmpty()) {
            throw new IllegalArgumentException(
                    "convert_to_primitive requires at least one class in 'entities'.");
        }
        List<IRI> sortedIris = sortedIris(filter);
        List<OWLOntologyChange> changes = new ArrayList<>();
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            Set<OWLAxiom> scheduledAdds = new LinkedHashSet<>();
            for (IRI iri : sortedIris) {
                OWLClass cls = df.getOWLClass(iri);
                for (OWLEquivalentClassesAxiom ax : OntologyRefactorSupport.sortedAxioms(
                        ont.getEquivalentClassesAxioms(cls))) {
                    changes.add(new RemoveAxiom(ont, ax));
                    List<OWLClassExpression> exprs = new ArrayList<>(ax.getClassExpressions());
                    exprs.sort(Comparator.comparing(Object::toString));
                    for (OWLClassExpression expr : exprs) {
                        if (expr.equals(cls)) {
                            continue;
                        }
                        if (expr instanceof OWLObjectIntersectionOf inter) {
                            List<OWLClassExpression> ops = new ArrayList<>(inter.getOperands());
                            ops.sort(Comparator.comparing(Object::toString));
                            for (OWLClassExpression opExpr : ops) {
                                addSubClassIfAbsent(df, ont, cls, opExpr, ax.getAnnotations(),
                                        scheduledAdds, changes);
                            }
                        } else {
                            addSubClassIfAbsent(df, ont, cls, expr, ax.getAnnotations(),
                                    scheduledAdds, changes);
                        }
                    }
                }
            }
        }
        return summarizeAxiomChanges(changes, List.of());
    }

    private static void addSubClassIfAbsent(
            OWLDataFactory df,
            OWLOntology ont,
            OWLClass sub,
            OWLClassExpression sup,
            Set<OWLAnnotation> annotations,
            Set<OWLAxiom> scheduledAdds,
            List<OWLOntologyChange> changes) {
        OWLSubClassOfAxiom ax = annotations.isEmpty()
                ? df.getOWLSubClassOfAxiom(sub, sup)
                : df.getOWLSubClassOfAxiom(sub, sup, annotations);
        if (!ont.containsAxiom(ax) && scheduledAdds.add(ax)) {
            changes.add(new AddAxiom(ont, ax));
        }
    }

    private static AxiomRefactorResult planConvertToDefined(
            OWLDataFactory df, OWLOntology activeOntology, Set<OWLOntology> targets, Set<IRI> filter) {
        if (filter.isEmpty()) {
            throw new IllegalArgumentException(
                    "convert_to_defined requires at least one class in 'entities'.");
        }
        if (targets.isEmpty()) {
            return summarizeAxiomChanges(List.of(), List.of());
        }
        OWLOntology dest = activeOntology != null
                ? activeOntology : OntologyRefactorSupport.sortedOntologies(targets).get(0);
        List<OWLOntology> orderedTargets = OntologyRefactorSupport.sortedOntologies(targets);
        List<OWLOntologyChange> changes = new ArrayList<>();
        Set<OWLAxiom> scheduledAdds = new LinkedHashSet<>();
        for (IRI iri : sortedIris(filter)) {
            OWLClass cls = df.getOWLClass(iri);
            Set<OWLClassExpression> supers = new LinkedHashSet<>();
            Set<OWLAnnotation> mergedAnns = new LinkedHashSet<>();
            for (OWLOntology ont : orderedTargets) {
                for (OWLSubClassOfAxiom ax : OntologyRefactorSupport.sortedAxioms(
                        ont.getSubClassAxiomsForSubClass(cls))) {
                    changes.add(new RemoveAxiom(ont, ax));
                    supers.add(ax.getSuperClass());
                    mergedAnns.addAll(ax.getAnnotations());
                }
            }
            if (!supers.isEmpty()) {
                OWLClassExpression rhs = supers.size() == 1
                        ? supers.iterator().next()
                        : df.getOWLObjectIntersectionOf(supers);
                OWLEquivalentClassesAxiom eq = mergedAnns.isEmpty()
                        ? df.getOWLEquivalentClassesAxiom(cls, rhs)
                        : df.getOWLEquivalentClassesAxiom(Set.of(cls, rhs), mergedAnns);
                if (!dest.containsAxiom(eq) && scheduledAdds.add(eq)) {
                    changes.add(new AddAxiom(dest, eq));
                }
            }
        }
        return summarizeAxiomChanges(changes, List.of());
    }

    private static AxiomRefactorResult planAddCoveringAxiom(
            OWLDataFactory df, OWLOntology activeOntology, Set<OWLOntology> targets, Set<IRI> filter) {
        if (filter.isEmpty()) {
            throw new IllegalArgumentException(
                    "add_covering_axiom requires at least one parent class in 'entities'.");
        }
        if (targets.isEmpty()) {
            return summarizeAxiomChanges(List.of(), List.of());
        }
        OWLOntology dest = activeOntology != null
                ? activeOntology : OntologyRefactorSupport.sortedOntologies(targets).get(0);
        List<OWLOntologyChange> changes = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<OWLAxiom> scheduledAdds = new LinkedHashSet<>();
        for (IRI iri : sortedIris(filter)) {
            OWLClass parent = df.getOWLClass(iri);
            Set<OWLClass> children = directAssertedNamedSubclasses(parent, targets);
            if (children.size() < 2) {
                warnings.add("Skipped covering axiom for " + parent.getIRI()
                        + ": requires at least 2 direct asserted subclasses (found "
                        + children.size() + ").");
                continue;
            }
            OWLSubClassOfAxiom covering = df.getOWLSubClassOfAxiom(
                    parent, df.getOWLObjectUnionOf(children));
            if (!dest.containsAxiomIgnoreAnnotations(covering) && scheduledAdds.add(covering)) {
                changes.add(new AddAxiom(dest, covering));
            }
        }
        return summarizeAxiomChanges(changes, warnings);
    }

    private static AxiomRefactorResult planRemoveDisjointAxioms(
            OWLDataFactory df, Set<OWLOntology> targets, Set<IRI> filter) {
        List<OWLOntologyChange> changes = new ArrayList<>();
        if (filter.isEmpty()) {
            for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
                for (OWLDisjointClassesAxiom ax : OntologyRefactorSupport.sortedAxioms(
                        ont.getAxioms(AxiomType.DISJOINT_CLASSES))) {
                    changes.add(new RemoveAxiom(ont, ax));
                }
            }
            return summarizeAxiomChanges(changes, List.of());
        }
        Set<OWLClassExpression> matchTargets = new LinkedHashSet<>();
        for (IRI iri : sortedIris(filter)) {
            OWLClass cls = df.getOWLClass(iri);
            Set<OWLClass> children = directAssertedNamedSubclasses(cls, targets);
            if (!children.isEmpty()) {
                matchTargets.addAll(children);
            } else {
                matchTargets.add(cls);
            }
        }
        for (OWLOntology ont : OntologyRefactorSupport.sortedOntologies(targets)) {
            for (OWLDisjointClassesAxiom ax : OntologyRefactorSupport.sortedAxioms(
                    ont.getAxioms(AxiomType.DISJOINT_CLASSES))) {
                boolean matches = false;
                for (OWLClassExpression expr : ax.getClassExpressions()) {
                    if (matchTargets.contains(expr)) {
                        matches = true;
                        break;
                    }
                }
                if (matches) {
                    changes.add(new RemoveAxiom(ont, ax));
                }
            }
        }
        return summarizeAxiomChanges(changes, List.of());
    }

    private static Set<OWLClass> directAssertedNamedSubclasses(
            OWLClass parent, Set<OWLOntology> ontologies) {
        Set<OWLClass> children = new TreeSet<>(Comparator.comparing(c -> c.getIRI().toString()));
        for (OWLOntology ont : ontologies) {
            for (OWLSubClassOfAxiom ax : ont.getSubClassAxiomsForSuperClass(parent)) {
                if (!ax.getSubClass().isAnonymous()) {
                    OWLClass child = ax.getSubClass().asOWLClass();
                    if (!child.equals(parent) && !child.isOWLNothing()) {
                        children.add(child);
                    }
                }
            }
            for (OWLEquivalentClassesAxiom ax : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                boolean hasParentIntersection = false;
                for (OWLClassExpression expr : ax.getClassExpressions()) {
                    if (expr instanceof OWLObjectIntersectionOf inter
                            && inter.getOperands().contains(parent)) {
                        hasParentIntersection = true;
                        break;
                    }
                }
                if (hasParentIntersection) {
                    for (OWLClass named : ax.getNamedClasses()) {
                        if (!named.equals(parent) && !named.isOWLNothing()) {
                            children.add(named);
                        }
                    }
                }
            }
        }
        return children;
    }

    private static List<IRI> sortedIris(Set<IRI> iris) {
        List<IRI> list = new ArrayList<>(iris);
        list.sort(Comparator.comparing(IRI::toString));
        return list;
    }

    private static boolean matchesSubClassFilter(OWLSubClassOfAxiom ax, Set<IRI> filter) {
        if (filter.isEmpty()) {
            return true;
        }
        if (!ax.getSubClass().isAnonymous()) {
            return filter.contains(ax.getSubClass().asOWLClass().getIRI());
        }
        return OntologyRefactorSupport.matchesEntityFilter(ax, filter);
    }

    private static boolean isDataPropertySchemaAxiom(OWLAxiom ax, OWLDataProperty dp) {
        return (ax instanceof OWLDataPropertyDomainAxiom d && d.getProperty().equals(dp))
                || (ax instanceof OWLDataPropertyRangeAxiom r && r.getProperty().equals(dp))
                || (ax instanceof OWLSubDataPropertyOfAxiom s && s.getSubProperty().equals(dp))
                || (ax instanceof OWLFunctionalDataPropertyAxiom f && f.getProperty().equals(dp));
    }

    private static boolean isObjectPropertySchemaAxiom(OWLAxiom ax, OWLObjectProperty op) {
        return (ax instanceof OWLObjectPropertyDomainAxiom d && d.getProperty().equals(op))
                || (ax instanceof OWLObjectPropertyRangeAxiom r && r.getProperty().equals(op))
                || (ax instanceof OWLSubObjectPropertyOfAxiom s && s.getSubProperty().equals(op))
                || (ax instanceof OWLFunctionalObjectPropertyAxiom f && f.getProperty().equals(op))
                || (ax instanceof OWLInverseFunctionalObjectPropertyAxiom f && f.getProperty().equals(op))
                || (ax instanceof OWLTransitiveObjectPropertyAxiom t && t.getProperty().equals(op))
                || (ax instanceof OWLSymmetricObjectPropertyAxiom s && s.getProperty().equals(op))
                || (ax instanceof OWLAsymmetricObjectPropertyAxiom a && a.getProperty().equals(op))
                || (ax instanceof OWLReflexiveObjectPropertyAxiom r && r.getProperty().equals(op))
                || (ax instanceof OWLIrreflexiveObjectPropertyAxiom i && i.getProperty().equals(op));
    }

    private static void flattenIntersection(OWLClassExpression expr, Set<OWLClassExpression> out) {
        if (expr instanceof OWLObjectIntersectionOf inter) {
            for (OWLClassExpression op : inter.getOperands()) {
                flattenIntersection(op, out);
            }
        } else {
            out.add(expr);
        }
    }

    private static AxiomRefactorResult summarizeAxiomChanges(
            List<OWLOntologyChange> changes, List<String> warnings) {
        OntologyRefactorSupport.AxiomChangeCounts counts = OntologyRefactorSupport.countAxiomChanges(changes);
        return new AxiomRefactorResult(
                List.copyOf(changes),
                counts.removed(),
                counts.added(),
                OntologyRefactorSupport.affectedOntologyLabels(changes),
                List.copyOf(warnings));
    }
}
