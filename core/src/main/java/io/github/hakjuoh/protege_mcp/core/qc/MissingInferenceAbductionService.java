package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.ReasonerInterruptedException;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;
import org.semanticweb.owlapi.reasoner.TimeOutException;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;

/**
 * Isolated what-if abduction and counter-model prover for diagnosing missing entailments.
 * Never mutates the caller's ontology or manager.
 */
public final class MissingInferenceAbductionService {

    private static final int DEFAULT_MAX_CANDIDATES = 6;
    private static final int MAX_CANDIDATES_CAP = 15;
    private static final int MAX_UNSAT_CLASSES = 50;

    private MissingInferenceAbductionService() {
    }

    private record CandidateSpec(String kind, List<OWLAxiom> axioms) {
    }

    public static Map<String, Object> diagnose(OWLOntology active, OWLAxiom targetAxiom,
            OWLReasonerFactory reasonerFactory, int requestedMaxCandidates, long timeoutMs) {
        if (active == null || targetAxiom == null || reasonerFactory == null) {
            throw new IllegalArgumentException("active, targetAxiom, and reasonerFactory must not be null");
        }
        int maxCandidates = requestedMaxCandidates <= 0
                ? DEFAULT_MAX_CANDIDATES
                : Math.min(requestedMaxCandidates, MAX_CANDIDATES_CAP);
        long budgetMs = Math.max(timeoutMs, 100L);
        io.github.hakjuoh.protege_mcp.contracts.Deadline softDeadline =
                io.github.hakjuoh.protege_mcp.contracts.Deadline.afterMillis(
                        Math.max(100L, (long) (budgetMs * 0.80)));

        Set<OWLOntology> closure = active.getImportsClosure();
        String targetRendered = HeadlessEntitySupport.renderObject(targetAxiom, closure);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("target_axiom", targetRendered);
        out.put("target_axiom_type", targetAxiom.getAxiomType().getName());

        TrackingReasonerFactory baselineTracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Abduction baseline cancelled"));
        boolean entailed;
        boolean baselineConsistent;
        Set<String> baselineUnsat = new TreeSet<>();
        Set<OWLClass> baselineSubSuperclasses = Set.of();
        boolean counterModelExists = false;

        try {
            OWLOntology baselineClone = cloneClosure(active);
            OWLReasoner baseline = baselineTracking.createNonBufferingReasoner(baselineClone);
            baselineConsistent = baseline.isConsistent();
            entailed = baselineConsistent && baseline.isEntailed(targetAxiom);
            if (baselineConsistent) {
                for (OWLClass unsat : baseline.getUnsatisfiableClasses().getEntities()) {
                    if (!unsat.isOWLNothing()) {
                        baselineUnsat.add(unsat.getIRI().toString());
                    }
                }
                if (targetAxiom instanceof OWLSubClassOfAxiom sc && !sc.getSubClass().isAnonymous()) {
                    baselineSubSuperclasses = baseline.getSuperClasses(sc.getSubClass().asOWLClass(), false)
                            .getFlattened();
                }
                if (!entailed) {
                    counterModelExists = proveCounterModel(active, targetAxiom, reasonerFactory, baseline);
                }
            }
        } finally {
            baselineTracking.disposeAll();
        }

        out.put("entailed", entailed);
        out.put("baseline_consistent", baselineConsistent);
        out.put("counter_model_exists", counterModelExists);

        if (entailed || !baselineConsistent) {
            out.put("static_diagnosis", Map.of("diagnosed", false));
            out.put("abduction_candidates", List.of());
            out.put("tested_candidates", 0);
            out.put("truncated", false);
            out.put("timed_out", false);
            out.put("review_required", !baselineConsistent);
            return out;
        }

        Map<String, Object> staticDiagnosis = ReasoningDebugDiagnostics.diagnoseMissingEntailment(active, targetAxiom);
        out.put("static_diagnosis", staticDiagnosis);

        List<CandidateSpec> generated = generateCandidates(active, closure, targetAxiom);
        boolean truncated = generated.size() > maxCandidates;
        boolean timedOut = false;
        List<CandidateSpec> toTest = generated.subList(0, Math.min(generated.size(), maxCandidates));

        List<Map<String, Object>> evaluated = new ArrayList<>();
        int testedCount = 0;
        OWLOntology reusableClone = cloneClosure(active);
        for (CandidateSpec spec : toTest) {
            long remainingMs = softDeadline.remainingMillis();
            if (remainingMs < 50L) {
                truncated = true;
                timedOut = true;
                break;
            }
            try {
                Map<String, Object> eval = evaluateCandidate(
                        reusableClone, closure, targetAxiom, spec, reasonerFactory,
                        baselineUnsat, baselineSubSuperclasses, remainingMs);
                evaluated.add(eval);
                testedCount++;
            } catch (TimeOutException | ReasonerInterruptedException e) {
                truncated = true;
                timedOut = true;
                break;
            }
        }

        evaluated.sort(Comparator
                .<Map<String, Object>, Boolean>comparing(m -> isSafeRepair(m)).reversed()
                .thenComparing(Comparator.<Map<String, Object>, Boolean>comparing(
                        m -> Boolean.TRUE.equals(m.get("achieves_entailment"))).reversed())
                .thenComparingInt(m -> ((Number) m.get("axiom_count")).intValue())
                .thenComparingInt(m -> ((List<?>) m.get("new_unsatisfiable_classes")).size()));

        out.put("abduction_candidates", evaluated);
        out.put("tested_candidates", testedCount);
        out.put("truncated", truncated);
        out.put("timed_out", timedOut);
        out.put("review_required", true);
        return out;
    }

    private static boolean isSafeRepair(Map<String, Object> m) {
        return Boolean.TRUE.equals(m.get("achieves_entailment"))
                && Boolean.TRUE.equals(m.get("preserves_consistency"))
                && ((List<?>) m.get("new_unsatisfiable_classes")).isEmpty();
    }

    private static boolean proveCounterModel(OWLOntology active, OWLAxiom targetAxiom,
            OWLReasonerFactory reasonerFactory, OWLReasoner baseline) {
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        if (targetAxiom instanceof OWLSubClassOfAxiom sc) {
            OWLClassExpression witness = df.getOWLObjectIntersectionOf(
                    sc.getSubClass(), df.getOWLObjectComplementOf(sc.getSuperClass()));
            return baseline.isSatisfiable(witness);
        }
        if (targetAxiom instanceof OWLClassAssertionAxiom ca) {
            TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Abduction cancelled"));
            try {
                OWLOntology probe = cloneClosure(active);
                OWLDataFactory probeDf = probe.getOWLOntologyManager().getOWLDataFactory();
                probe.getOWLOntologyManager().applyChange(new AddAxiom(probe,
                        probeDf.getOWLClassAssertionAxiom(
                                probeDf.getOWLObjectComplementOf(ca.getClassExpression()),
                                ca.getIndividual())));
                OWLReasoner r = tracking.createNonBufferingReasoner(probe);
                return r.isConsistent();
            } finally {
                tracking.disposeAll();
            }
        }
        if (targetAxiom instanceof OWLEquivalentClassesAxiom eq) {
            List<OWLClassExpression> exprs = eq.getClassExpressionsAsList();
            if (exprs.size() >= 2) {
                OWLClassExpression a = exprs.get(0);
                OWLClassExpression b = exprs.get(1);
                return !baseline.isEntailed(df.getOWLSubClassOfAxiom(a, b))
                        || !baseline.isEntailed(df.getOWLSubClassOfAxiom(b, a));
            }
        }
        return true;
    }

    private static List<CandidateSpec> generateCandidates(OWLOntology active, Set<OWLOntology> closure,
            OWLAxiom targetAxiom) {
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        List<CandidateSpec> raw = new ArrayList<>();

        if (targetAxiom instanceof OWLSubClassOfAxiom sc
                && !sc.getSubClass().isAnonymous() && !sc.getSuperClass().isAnonymous()) {
            OWLClass sub = sc.getSubClass().asOWLClass();
            OWLClass sup = sc.getSuperClass().asOWLClass();
            collectInclusionCandidates(active, sub, sup, null, closure, df, raw);
        } else if (targetAxiom instanceof OWLClassAssertionAxiom ca
                && !ca.getClassExpression().isAnonymous() && ca.getIndividual().isNamed()) {
            OWLClass sup = ca.getClassExpression().asOWLClass();
            OWLNamedIndividual ind = ca.getIndividual().asOWLNamedIndividual();
            collectInclusionCandidates(active, null, sup, ind, closure, df, raw);
        } else if (targetAxiom instanceof OWLEquivalentClassesAxiom eq) {
            List<OWLClassExpression> named = eq.getClassExpressionsAsList().stream()
                    .filter(e -> !e.isAnonymous()).toList();
            if (named.size() >= 2) {
                OWLClass a = named.get(0).asOWLClass();
                OWLClass b = named.get(1).asOWLClass();
                raw.add(new CandidateSpec("add_missing_direction", List.of(df.getOWLSubClassOfAxiom(a, b))));
                raw.add(new CandidateSpec("add_missing_direction", List.of(df.getOWLSubClassOfAxiom(b, a))));
                collectInclusionCandidates(active, a, b, null, closure, df, raw);
            }
        }

        // Deduplicate by exact normalized axiom set
        Set<Set<OWLAxiom>> seen = new LinkedHashSet<>();
        List<CandidateSpec> deduped = new ArrayList<>();
        for (CandidateSpec spec : raw) {
            if (spec.axioms().isEmpty()) {
                continue;
            }
            Set<OWLAxiom> key = new LinkedHashSet<>(spec.axioms());
            if (seen.add(key)) {
                deduped.add(spec);
            }
        }
        return deduped;
    }

    private static void collectInclusionCandidates(OWLOntology active, OWLClass sub, OWLClass sup,
            OWLNamedIndividual ind, Set<OWLOntology> closure, OWLDataFactory df,
            List<CandidateSpec> out) {
        boolean hasEquiv = !EntitySearcher.getEquivalentClasses(sup, closure).isEmpty();
        if (!hasEquiv) {
            List<OWLClassExpression> supParents = new ArrayList<>();
            boolean hasRestrictionOrMulti = false;
            for (OWLClassExpression expr : EntitySearcher.getSuperClasses(sup, closure)) {
                if (!expr.isOWLThing()) {
                    supParents.add(expr);
                    if (expr.isAnonymous()) {
                        hasRestrictionOrMulti = true;
                    }
                }
            }
            if (supParents.size() >= 2) {
                hasRestrictionOrMulti = true;
            }
            if (!supParents.isEmpty() && hasRestrictionOrMulti) {
                OWLClassExpression defExpr = supParents.size() == 1
                        ? supParents.get(0)
                        : df.getOWLObjectIntersectionOf(new LinkedHashSet<>(supParents));
                out.add(new CandidateSpec("upgrade_to_equivalent_class",
                        List.of(df.getOWLEquivalentClassesAxiom(sup, defExpr))));
            }
        }

        // Missing conjuncts from EquivalentClasses(sup, ...)
        Set<OWLClassExpression> existingConjuncts = new LinkedHashSet<>();
        if (sub != null) {
            existingConjuncts.add(sub);
            for (OWLClassExpression e : EntitySearcher.getSuperClasses(sub, closure)) {
                existingConjuncts.addAll(e.asConjunctSet());
            }
            for (OWLClassExpression e : EntitySearcher.getEquivalentClasses(sub, closure)) {
                existingConjuncts.addAll(e.asConjunctSet());
            }
        } else if (ind != null) {
            for (OWLClassExpression e : EntitySearcher.getTypes(ind, closure)) {
                existingConjuncts.addAll(e.asConjunctSet());
            }
        }

        List<OWLAxiom> missingSingleAxioms = new ArrayList<>();
        for (OWLClassExpression eqExpr : EntitySearcher.getEquivalentClasses(sup, closure)) {
            for (OWLClassExpression conj : eqExpr.asConjunctSet()) {
                if (!existingConjuncts.contains(conj) && !conj.equals(sup)) {
                    OWLAxiom ax = sub != null
                            ? df.getOWLSubClassOfAxiom(sub, conj)
                            : df.getOWLClassAssertionAxiom(conj, ind);
                    missingSingleAxioms.add(ax);
                }
            }
        }
        if (missingSingleAxioms.size() == 1) {
            out.add(new CandidateSpec("add_missing_conjunct", List.copyOf(missingSingleAxioms)));
        } else if (missingSingleAxioms.size() >= 2 && missingSingleAxioms.size() <= 4) {
            out.add(new CandidateSpec("add_all_missing_conjuncts", List.copyOf(missingSingleAxioms)));
        }

        // Property-gap candidates: inverseOf / subPropertyOf / domain / range (owned properties only
        // to avoid proposing foreign re-axiomatization of imported upper-ontology properties).
        if (sub != null) {
            List<OWLObjectSomeValuesFrom> subExistentials = collectExistentials(sub, closure);
            List<OWLObjectSomeValuesFrom> supExistentials = collectExistentials(sup, closure);
            for (OWLObjectSomeValuesFrom subEx : subExistentials) {
                OWLObjectPropertyExpression subProp = subEx.getProperty();
                if (subProp.isAnonymous()) {
                    continue;
                }
                OWLObjectProperty srcP = subProp.asOWLObjectProperty();
                if (isOwnedProperty(active, closure, srcP)
                        && !EntitySearcher.getDomains(srcP, closure).contains(sup)) {
                    out.add(new CandidateSpec("add_property_domain",
                            List.of(df.getOWLObjectPropertyDomainAxiom(srcP, sup))));
                }
            }
            for (OWLObjectSomeValuesFrom supEx : supExistentials) {
                OWLObjectPropertyExpression supProp = supEx.getProperty();
                if (supProp.isAnonymous()) {
                    continue;
                }
                OWLObjectProperty targetP = supProp.asOWLObjectProperty();
                for (OWLObjectSomeValuesFrom subEx : subExistentials) {
                    OWLObjectPropertyExpression subProp = subEx.getProperty();
                    if (subProp.isAnonymous()) {
                        continue;
                    }
                    OWLObjectProperty srcP = subProp.asOWLObjectProperty();
                    if (!srcP.equals(targetP) && isOwnedProperty(active, closure, srcP)
                            && EntitySearcher.getInverses(srcP, closure).isEmpty()) {
                        out.add(new CandidateSpec("add_inverse_property",
                                List.of(df.getOWLInverseObjectPropertiesAxiom(srcP, targetP))));
                        out.add(new CandidateSpec("add_sub_property",
                                List.of(df.getOWLSubObjectPropertyOfAxiom(srcP, targetP))));
                    }
                }
            }
        } else if (ind != null) {
            for (OWLOntology ont : closure) {
                for (OWLObjectPropertyAssertionAxiom opa : ont.getObjectPropertyAssertionAxioms(ind)) {
                    if (opa.getProperty().isAnonymous()) {
                        continue;
                    }
                    OWLObjectProperty p = opa.getProperty().asOWLObjectProperty();
                    if (isOwnedProperty(active, closure, p)
                            && !EntitySearcher.getDomains(p, closure).contains(sup)) {
                        out.add(new CandidateSpec("add_property_domain",
                                List.of(df.getOWLObjectPropertyDomainAxiom(p, sup))));
                    }
                }
                for (OWLObjectPropertyAssertionAxiom opa : ont.getAxioms(AxiomType.OBJECT_PROPERTY_ASSERTION)) {
                    if (opa.getObject().equals(ind) && !opa.getProperty().isAnonymous()) {
                        OWLObjectProperty p = opa.getProperty().asOWLObjectProperty();
                        if (isOwnedProperty(active, closure, p)
                                && !EntitySearcher.getRanges(p, closure).contains(sup)) {
                            out.add(new CandidateSpec("add_property_range",
                                    List.of(df.getOWLObjectPropertyRangeAxiom(p, sup))));
                        }
                    }
                }
            }
        }
    }

    private static boolean isOwnedProperty(OWLOntology active, Set<OWLOntology> closure,
            OWLObjectProperty prop) {
        if (prop.isBuiltIn()) {
            return false;
        }
        for (OWLOntology ont : closure) {
            if (!ont.equals(active) && ont.isDeclared(prop)) {
                return false;
            }
        }
        return true;
    }

    private static List<OWLObjectSomeValuesFrom> collectExistentials(OWLClass cls, Set<OWLOntology> closure) {
        List<OWLObjectSomeValuesFrom> out = new ArrayList<>();
        for (OWLClassExpression e : EntitySearcher.getSuperClasses(cls, closure)) {
            for (OWLClassExpression conj : e.asConjunctSet()) {
                if (conj instanceof OWLObjectSomeValuesFrom svf) {
                    out.add(svf);
                }
            }
        }
        for (OWLClassExpression e : EntitySearcher.getEquivalentClasses(cls, closure)) {
            for (OWLClassExpression conj : e.asConjunctSet()) {
                if (conj instanceof OWLObjectSomeValuesFrom svf) {
                    out.add(svf);
                }
            }
        }
        return out;
    }

    private static Map<String, Object> evaluateCandidate(OWLOntology reusableClone,
            Set<OWLOntology> closure, OWLAxiom targetAxiom, CandidateSpec spec,
            OWLReasonerFactory reasonerFactory, Set<String> baselineUnsat,
            Set<OWLClass> baselineSubSuperclasses, long remainingMs) {
        TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Abduction cancelled"));
        boolean achieves = false;
        boolean consistent = false;
        Set<String> newUnsat = new TreeSet<>();
        int additionalSuperCount = 0;

        OWLOntologyManager mgr = reusableClone.getOWLOntologyManager();
        List<OWLAxiom> actuallyAdded = new ArrayList<>();
        try {
            for (OWLAxiom ax : spec.axioms()) {
                if (!reusableClone.containsAxiom(ax)) {
                    mgr.applyChange(new AddAxiom(reusableClone, ax));
                    actuallyAdded.add(ax);
                }
            }
            OWLReasoner r = tracking.createNonBufferingReasoner(
                    reusableClone, new SimpleConfiguration(Math.max(50L, remainingMs)));
            consistent = r.isConsistent();
            if (consistent) {
                achieves = r.isEntailed(targetAxiom);
                for (OWLClass unsat : r.getUnsatisfiableClasses().getEntities()) {
                    if (!unsat.isOWLNothing()) {
                        String iri = unsat.getIRI().toString();
                        if (!baselineUnsat.contains(iri)) {
                            newUnsat.add(iri);
                        }
                    }
                }
                if (targetAxiom instanceof OWLSubClassOfAxiom sc && !sc.getSubClass().isAnonymous()) {
                    Set<OWLClass> after = r.getSuperClasses(sc.getSubClass().asOWLClass(), false).getFlattened();
                    for (OWLClass cls : after) {
                        if (!baselineSubSuperclasses.contains(cls)) {
                            additionalSuperCount++;
                        }
                    }
                }
            }
        } finally {
            tracking.disposeAll();
            for (OWLAxiom ax : actuallyAdded) {
                mgr.applyChange(new RemoveAxiom(reusableClone, ax));
            }
        }

        List<String> renderedAxioms = new ArrayList<>();
        for (OWLAxiom ax : spec.axioms()) {
            Map<String, Object> rendered = LogicalRenderingService.renderAxiom(ax, closure);
            renderedAxioms.add(String.valueOf(rendered.get("manchester")));
        }

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("kind", spec.kind());
        row.put("added_axioms", renderedAxioms);
        row.put("axiom_count", spec.axioms().size());
        row.put("achieves_entailment", achieves);
        row.put("preserves_consistency", consistent);
        row.put("new_unsatisfiable_classes", newUnsat.stream().limit(MAX_UNSAT_CLASSES).toList());
        row.put("additional_inferred_superclasses_count", additionalSuperCount);
        return row;
    }

    private static OWLOntology cloneClosure(OWLOntology active) {
        try {
            OWLOntologyManager mgr = OwlManagers.create();
            IRI iri = active.getOntologyID().getOntologyIRI()
                    .or(IRI.create("urn:protege-mcp:isolated-abduction"));
            OWLOntology clone = mgr.createOntology(new OWLOntologyID(iri, null));
            for (OWLOntology ont : active.getImportsClosure()) {
                mgr.addAxioms(clone, ont.getAxioms());
            }
            return clone;
        } catch (OWLOntologyCreationException e) {
            throw new IllegalStateException("Failed to create isolated abduction clone", e);
        }
    }
}
