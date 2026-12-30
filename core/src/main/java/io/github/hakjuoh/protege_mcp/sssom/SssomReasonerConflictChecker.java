package io.github.hakjuoh.protege_mcp.sssom;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import io.github.hakjuoh.protege_mcp.contracts.Deadline;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.core.owl.PrefixExpansion;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.reasoner.InconsistentOntologyException;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.ReasonerInterruptedException;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;
import org.semanticweb.owlapi.reasoner.TimeOutException;

/**
 * Isolated reasoner conflict checker for SSSOM triage ({@code semantic_check="reasoner"}):
 * evaluates candidate OWL and SKOS mapping bridges on an isolated copy of the active ontology
 * (never mutating the live model) to flag inconsistency, newly unsatisfiable classes, and
 * object/data property kind mismatches. Enforces a bounded time budget and fails closed with
 * structured findings on timeout, missing reasoner, or reasoning errors.
 */
public final class SssomReasonerConflictChecker {

    private static final String OWL_EQUIVALENT_CLASS = "http://www.w3.org/2002/07/owl#equivalentClass";
    private static final String RDFS_SUBCLASS_OF = "http://www.w3.org/2000/01/rdf-schema#subClassOf";
    private static final String OWL_EQUIVALENT_PROPERTY = "http://www.w3.org/2002/07/owl#equivalentProperty";
    private static final String RDFS_SUBPROPERTY_OF = "http://www.w3.org/2000/01/rdf-schema#subPropertyOf";
    private static final String OWL_SAME_AS = "http://www.w3.org/2002/07/owl#sameAs";
    private static final String SKOS_EXACT_MATCH = "http://www.w3.org/2004/02/skos/core#exactMatch";
    private static final String SKOS_BROAD_MATCH = "http://www.w3.org/2004/02/skos/core#broadMatch";
    private static final String SKOS_NARROW_MATCH = "http://www.w3.org/2004/02/skos/core#narrowMatch";

    /** Maximum number of mapping candidates merged into one isolated reasoning run (never silent). */
    public static final int MAX_TESTED_CANDIDATES = 200;
    /** Default time budget for isolated reasoner conflict checking so large ontologies never hang. */
    public static final long DEFAULT_TIMEOUT_MS = 30_000L;
    /** Maximum additional reasoner probes used to isolate offending mappings on inconsistency. */
    private static final int MAX_ISOLATION_PROBES = 16;
    /** Maximum isolated culprit subset size reported per mapping before falling back to a batch finding. */
    private static final int MAX_ATTRIBUTED_CULPRITS = 4;

    private SssomReasonerConflictChecker() {
    }

    private enum EntityKind {
        CLASS,
        OBJECT_PROPERTY,
        DATA_PROPERTY,
        INDIVIDUAL
    }

    private record ProjectedBridge(
            MappingRecord record,
            OWLAxiom axiom,
            IRI subjectIri,
            IRI objectIri,
            String projectedOwlAxiom,
            boolean skosProjected) {
    }

    public static List<Map<String, Object>> check(OWLOntology activeOntology,
            List<MappingRecord> candidates, Map<String, String> prefixes, int maxFindings) {
        return check(activeOntology, candidates, prefixes, MAX_TESTED_CANDIDATES, maxFindings, null,
                DEFAULT_TIMEOUT_MS);
    }

    public static List<Map<String, Object>> check(OWLOntology activeOntology,
            List<MappingRecord> candidates, Map<String, String> prefixes, int maxTested, int maxFindings) {
        return check(activeOntology, candidates, prefixes, maxTested, maxFindings, null,
                DEFAULT_TIMEOUT_MS);
    }

    public static List<Map<String, Object>> check(OWLOntology activeOntology,
            List<MappingRecord> candidates, Map<String, String> prefixes, int maxTested,
            int maxFindings, OWLReasonerFactory reasonerFactory) {
        return check(activeOntology, candidates, prefixes, maxTested, maxFindings, reasonerFactory,
                DEFAULT_TIMEOUT_MS);
    }

    /**
     * Evaluate candidate mappings on an isolated copy of {@code activeOntology} within a bounded
     * time budget.
     *
     * @param maxTested       maximum number of bridge candidates merged into the isolated ontology
     *                        (independent of {@code maxFindings} so truncation is always explicit)
     * @param maxFindings     maximum number of findings to report
     * @param reasonerFactory optional configured reasoner factory (used in live Protégé OSGi to
     *                        respect the selected reasoner and avoid cross-bundle classloading);
     *                        when {@code null}, falls back to the headless HermiT factory
     * @param timeoutMs       positive wall-clock timeout budget in milliseconds
     */
    public static List<Map<String, Object>> check(OWLOntology activeOntology,
            List<MappingRecord> candidates, Map<String, String> prefixes, int maxTested,
            int maxFindings, OWLReasonerFactory reasonerFactory, long timeoutMs) {
        if (activeOntology == null || candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        long effectiveTimeoutMs = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        Deadline deadline = Deadline.afterMillis(effectiveTimeoutMs);
        int eligible = 0;
        List<Map<String, Object>> findings = new ArrayList<>();
        try {
            OWLOntologyManager mgr = OwlManagers.create();
            OWLDataFactory df = mgr.getOWLDataFactory();
            OWLOntology copy = mgr.createOntology();
            Set<OWLOntology> closure = activeOntology.getImportsClosure();
            for (OWLOntology o : closure) {
                mgr.addAxioms(copy, o.getAxioms());
            }
            Set<OWLAxiom> baselineAxioms = Set.copyOf(copy.getAxioms());
            Map<String, String> prefixMap = withStandardPrefixes(prefixes);

            List<ProjectedBridge> tested = new ArrayList<>();
            for (MappingRecord rec : candidates) {
                String expandedPred = resolvePredicateIri(rec.predicateId(), prefixMap);
                if (expandedPred == null || !isSupportedPredicate(expandedPred)) {
                    continue;
                }
                IRI subj = resolveIri(rec.subjectId(), prefixMap);
                IRI obj = resolveIri(rec.objectId(), prefixMap);
                if (subj == null || obj == null) {
                    continue;
                }
                if (isPropertyKindConflict(expandedPred, subj, obj, copy)) {
                    if (findings.size() < maxFindings) {
                        findings.add(propertyKindMismatchFinding(rec, expandedPred));
                    }
                    continue;
                }
                ProjectedBridge projected = projectMapping(rec, expandedPred, subj, obj, copy, df);
                if (projected == null) {
                    continue;
                }
                eligible++;
                if (tested.size() >= maxTested) {
                    continue; // counted as eligible-but-untested; reported below, never dropped silently
                }
                tested.add(projected);
            }
            if (tested.isEmpty()) {
                return findings;
            }
            if (eligible > tested.size() && findings.size() < maxFindings) {
                Map<String, Object> truncated = new LinkedHashMap<>();
                truncated.put("severity", "warning");
                truncated.put("kind", "reasoner_check_truncated");
                truncated.put("tested_count", tested.size());
                truncated.put("message", "The reasoner checked " + tested.size() + " of " + eligible
                        + " mapping candidates (cap " + maxTested + "); " + (eligible - tested.size())
                        + " were NOT checked. Narrow the preview (subject_prefix, min_confidence, cursor) "
                        + "and re-run before treating the rest as reasoner-clean.");
                findings.add(truncated);
            }

            OWLReasonerFactory effectiveFactory = reasonerFactory != null
                    ? reasonerFactory : reflectiveHermitFactory();
            TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                    effectiveFactory,
                    () -> new ReasonerInterruptedException("SSSOM reasoner conflict check timed out."));
            List<Map<String, Object>> reasonerFindings = runWithTimeout(
                    () -> evaluateWithReasoner(mgr, copy, baselineAxioms, tested, tracking,
                            deadline, maxFindings),
                    tracking, deadline, effectiveTimeoutMs, tested.size());
            for (Map<String, Object> f : reasonerFindings) {
                if (findings.size() >= maxFindings) {
                    break;
                }
                findings.add(f);
            }
        } catch (OWLOntologyCreationException | RuntimeException ex) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("severity", "error");
            f.put("kind", "reasoner_check_error");
            f.put("message", describeFailure(ex));
            findings.add(f);
        }
        return findings;
    }

    private static List<Map<String, Object>> runWithTimeout(
            java.util.concurrent.Callable<List<Map<String, Object>>> work,
            TrackingReasonerFactory tracking, Deadline deadline, long totalBudgetMs, int testedCount) {
        long remaining = deadline.remainingMillis();
        if (remaining <= 0L) {
            return List.of(timeoutFinding(testedCount, totalBudgetMs));
        }
        FutureTask<List<Map<String, Object>>> task = new FutureTask<>(work);
        Thread worker = new Thread(task, "protege-mcp-sssom-reasoner");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(remaining, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            tracking.cancel();
            task.cancel(true);
            return List.of(timeoutFinding(testedCount, totalBudgetMs));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            tracking.cancel();
            task.cancel(true);
            return List.of(timeoutFinding(testedCount, totalBudgetMs));
        } catch (ExecutionException exec) {
            Throwable cause = exec.getCause();
            if (isTimeoutOrCancel(cause)) {
                return List.of(timeoutFinding(testedCount, totalBudgetMs));
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(describeFailure(cause), cause);
        } finally {
            tracking.disposeAll();
        }
    }

    private static List<Map<String, Object>> evaluateWithReasoner(OWLOntologyManager mgr,
            OWLOntology copy, Set<OWLAxiom> baselineAxioms, List<ProjectedBridge> tested,
            TrackingReasonerFactory tracking, Deadline deadline, int maxFindings) {
        List<Map<String, Object>> out = new ArrayList<>();
        // Classify the UNMODIFIED ontology first so a candidate is only blamed for what its bridge
        // axioms newly cause, not for inconsistency / unsatisfiable classes that already existed.
        Set<IRI> baselineUnsat = new LinkedHashSet<>();
        OWLReasoner baseline = createReasoner(copy, tracking, deadline);
        try {
            if (!precomputeConsistent(baseline)) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("severity", "warning");
                f.put("kind", "baseline_inconsistent_ontology");
                f.put("tested_count", tested.size());
                f.put("message", "The active ontology is already inconsistent before any candidate "
                        + "mapping is applied, so the reasoner check cannot attribute conflicts to "
                        + "the candidates. Repair the ontology first.");
                out.add(f);
                return out;
            }
            for (OWLClass cls : baseline.getUnsatisfiableClasses().getEntitiesMinusBottom()) {
                baselineUnsat.add(cls.getIRI());
            }
        } finally {
            baseline.dispose();
        }

        List<OWLAxiom> addedAll = applyBridges(mgr, copy, baselineAxioms, tested);
        Set<IRI> newlyUnsat = new LinkedHashSet<>();
        boolean mergedConsistent;
        OWLReasoner reasoner = createReasoner(copy, tracking, deadline);
        try {
            mergedConsistent = precomputeConsistent(reasoner);
            if (mergedConsistent) {
                for (OWLClass cls : reasoner.getUnsatisfiableClasses().getEntitiesMinusBottom()) {
                    if (!cls.isOWLNothing() && !baselineUnsat.contains(cls.getIRI())) {
                        newlyUnsat.add(cls.getIRI());
                    }
                }
            }
        } finally {
            reasoner.dispose();
            removeAddedAxioms(mgr, copy, addedAll);
        }

        if (!mergedConsistent) {
            reportInconsistency(mgr, copy, baselineAxioms, tested, tracking, deadline, maxFindings, out);
            return out;
        }
        if (!newlyUnsat.isEmpty()) {
            reportUnsatisfiableClasses(mgr, copy, baselineAxioms, baselineUnsat, tested, newlyUnsat,
                    tracking, deadline, maxFindings, out);
        }
        return out;
    }

    private static Map<String, Object> timeoutFinding(int testedCount, long budgetMs) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("severity", "warning");
        f.put("kind", "reasoner_check_timeout");
        f.put("tested_count", testedCount);
        f.put("message", "Reasoner conflict check exceeded the " + budgetMs
                + " ms time budget; narrow the preview (subject_prefix, min_confidence, cursor) "
                + "before treating these candidates as reasoner-clean.");
        return f;
    }

    private static boolean isTimeoutOrCancel(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof TimeOutException
                    || cur instanceof ReasonerInterruptedException
                    || cur instanceof TimeoutException) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static String describeFailure(Throwable ex) {
        Throwable cur = ex;
        while (cur instanceof InvocationTargetException ite && ite.getCause() != null) {
            cur = ite.getCause();
        }
        if (cur == null) {
            return "Unknown reasoner failure.";
        }
        String msg = cur.getMessage();
        return (msg == null || msg.isBlank()) ? cur.getClass().getSimpleName() : msg;
    }

    private static void reportInconsistency(OWLOntologyManager mgr, OWLOntology copy,
            Set<OWLAxiom> baselineAxioms, List<ProjectedBridge> tested,
            TrackingReasonerFactory tracking, Deadline deadline, int maxFindings,
            List<Map<String, Object>> findings) {
        if (findings.size() >= maxFindings) {
            return;
        }
        int[] probesLeft = { MAX_ISOLATION_PROBES };
        List<ProjectedBridge> culprits = tested.size() <= 1 || deadline.remainingMillis() < 250L
                ? tested
                : isolateConflictingSubset(mgr, copy, baselineAxioms, List.of(), tested,
                        subset -> !isSubsetConsistent(mgr, copy, baselineAxioms, subset, tracking, deadline),
                        probesLeft, deadline);
        if (!culprits.isEmpty() && culprits.size() <= MAX_ATTRIBUTED_CULPRITS) {
            for (ProjectedBridge bridge : culprits) {
                if (findings.size() >= maxFindings) {
                    break;
                }
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("mapping_id", bridge.record().mappingId());
                f.put("severity", "error");
                f.put("kind", "inconsistent_ontology_on_merge");
                f.put("subject_id", bridge.record().subjectId());
                f.put("predicate_id", bridge.record().predicateId());
                f.put("object_id", bridge.record().objectId());
                f.put("tested_count", tested.size());
                f.put("message", culprits.size() == 1
                        ? "Applying candidate mapping caused the isolated ontology to become inconsistent."
                        : "Candidate mapping participates in a " + culprits.size()
                                + "-mapping subset that caused the isolated ontology to become inconsistent.");
                attachProjectionMetadata(f, bridge);
                findings.add(f);
            }
            return;
        }
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("severity", "error");
        f.put("kind", "inconsistent_ontology_on_merge");
        f.put("tested_count", tested.size());
        f.put("message", "Applying candidate mappings caused the isolated ontology to become inconsistent.");
        if (tested.stream().anyMatch(ProjectedBridge::skosProjected)) {
            f.put("review_required", true);
        }
        findings.add(f);
    }

    private static void reportUnsatisfiableClasses(OWLOntologyManager mgr, OWLOntology copy,
            Set<OWLAxiom> baselineAxioms, Set<IRI> baselineUnsat, List<ProjectedBridge> tested,
            Set<IRI> newlyUnsat, TrackingReasonerFactory tracking, Deadline deadline,
            int maxFindings, List<Map<String, Object>> findings) {
        List<String> unsatList = newlyUnsat.stream().map(IRI::toString).limit(10).toList();
        int attributed = 0;
        for (ProjectedBridge bridge : tested) {
            if (findings.size() >= maxFindings) {
                return;
            }
            if (newlyUnsat.contains(bridge.subjectIri()) || newlyUnsat.contains(bridge.objectIri())) {
                findings.add(unsatFindingForBridge(bridge, unsatList, tested.size()));
                attributed++;
            }
        }
        if (attributed > 0 || findings.size() >= maxFindings) {
            return;
        }
        // Indirect unsatisfiability (e.g., property mapping making a third class unsatisfiable).
        int[] probesLeft = { MAX_ISOLATION_PROBES };
        List<ProjectedBridge> culprits = tested.size() <= 1 || deadline.remainingMillis() < 250L
                ? tested
                : isolateConflictingSubset(mgr, copy, baselineAxioms, List.of(), tested,
                        subset -> subsetCausesNewUnsat(mgr, copy, baselineAxioms, baselineUnsat, subset,
                                tracking, deadline),
                        probesLeft, deadline);
        if (!culprits.isEmpty() && culprits.size() <= MAX_ATTRIBUTED_CULPRITS) {
            for (ProjectedBridge bridge : culprits) {
                if (findings.size() >= maxFindings) {
                    break;
                }
                findings.add(unsatFindingForBridge(bridge, unsatList, tested.size()));
            }
            return;
        }
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("severity", "error");
        f.put("kind", "unsatisfiable_class_on_merge");
        f.put("tested_count", tested.size());
        f.put("unsatisfiable_classes", unsatList);
        f.put("message", "Applying candidate mappings caused one or more classes to become unsatisfiable.");
        if (tested.stream().anyMatch(ProjectedBridge::skosProjected)) {
            f.put("review_required", true);
        }
        findings.add(f);
    }

    private static Map<String, Object> unsatFindingForBridge(ProjectedBridge bridge,
            List<String> unsatList, int testedCount) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("mapping_id", bridge.record().mappingId());
        f.put("severity", "error");
        f.put("kind", "unsatisfiable_class_on_merge");
        f.put("subject_id", bridge.record().subjectId());
        f.put("predicate_id", bridge.record().predicateId());
        f.put("object_id", bridge.record().objectId());
        f.put("tested_count", testedCount);
        f.put("unsatisfiable_classes", unsatList);
        attachProjectionMetadata(f, bridge);
        return f;
    }

    private static void attachProjectionMetadata(Map<String, Object> finding, ProjectedBridge bridge) {
        if (bridge.skosProjected()) {
            finding.put("projected_owl_axiom", bridge.projectedOwlAxiom());
            finding.put("review_required", true);
        }
    }

    /**
     * Bounded QuickXplain-style divide-and-conquer isolator returning a minimal subset of
     * {@code candidates} that triggers {@code fails} alongside {@code background}, stopping
     * gracefully when {@code probesLeft[0]} reaches zero or the time budget runs low.
     */
    private static List<ProjectedBridge> isolateConflictingSubset(
            OWLOntologyManager mgr, OWLOntology copy, Set<OWLAxiom> baselineAxioms,
            List<ProjectedBridge> background, List<ProjectedBridge> candidates,
            java.util.function.Predicate<List<ProjectedBridge>> fails, int[] probesLeft,
            Deadline deadline) {
        if (candidates.size() <= 1 || probesLeft[0] <= 0 || deadline.remainingMillis() < 250L) {
            return candidates;
        }
        int mid = candidates.size() / 2;
        List<ProjectedBridge> left = candidates.subList(0, mid);
        List<ProjectedBridge> right = candidates.subList(mid, candidates.size());

        List<ProjectedBridge> bgPlusLeft = concat(background, left);
        probesLeft[0]--;
        if (fails.test(bgPlusLeft)) {
            return isolateConflictingSubset(mgr, copy, baselineAxioms, background, left, fails,
                    probesLeft, deadline);
        }
        if (probesLeft[0] <= 0 || deadline.remainingMillis() < 250L) {
            return candidates;
        }
        List<ProjectedBridge> bgPlusRight = concat(background, right);
        probesLeft[0]--;
        if (fails.test(bgPlusRight)) {
            return isolateConflictingSubset(mgr, copy, baselineAxioms, background, right, fails,
                    probesLeft, deadline);
        }
        List<ProjectedBridge> neededRight = isolateConflictingSubset(
                mgr, copy, baselineAxioms, bgPlusLeft, right, fails, probesLeft, deadline);
        List<ProjectedBridge> neededLeft = isolateConflictingSubset(
                mgr, copy, baselineAxioms, concat(background, neededRight), left, fails,
                probesLeft, deadline);
        return concat(neededLeft, neededRight);
    }

    private static List<ProjectedBridge> concat(List<ProjectedBridge> a, List<ProjectedBridge> b) {
        List<ProjectedBridge> out = new ArrayList<>(a.size() + b.size());
        out.addAll(a);
        out.addAll(b);
        return out;
    }

    private static boolean isSubsetConsistent(OWLOntologyManager mgr, OWLOntology copy,
            Set<OWLAxiom> baselineAxioms, List<ProjectedBridge> subset,
            TrackingReasonerFactory tracking, Deadline deadline) {
        List<OWLAxiom> added = applyBridges(mgr, copy, baselineAxioms, subset);
        OWLReasoner reasoner = createReasoner(copy, tracking, deadline);
        try {
            return precomputeConsistent(reasoner);
        } finally {
            reasoner.dispose();
            removeAddedAxioms(mgr, copy, added);
        }
    }

    private static boolean subsetCausesNewUnsat(OWLOntologyManager mgr, OWLOntology copy,
            Set<OWLAxiom> baselineAxioms, Set<IRI> baselineUnsat, List<ProjectedBridge> subset,
            TrackingReasonerFactory tracking, Deadline deadline) {
        List<OWLAxiom> added = applyBridges(mgr, copy, baselineAxioms, subset);
        OWLReasoner reasoner = createReasoner(copy, tracking, deadline);
        try {
            if (!precomputeConsistent(reasoner)) {
                return true;
            }
            for (OWLClass cls : reasoner.getUnsatisfiableClasses().getEntitiesMinusBottom()) {
                if (!cls.isOWLNothing() && !baselineUnsat.contains(cls.getIRI())) {
                    return true;
                }
            }
            return false;
        } finally {
            reasoner.dispose();
            removeAddedAxioms(mgr, copy, added);
        }
    }

    private static List<OWLAxiom> applyBridges(OWLOntologyManager mgr, OWLOntology copy,
            Set<OWLAxiom> baselineAxioms, List<ProjectedBridge> bridges) {
        List<OWLAxiom> added = new ArrayList<>();
        Set<OWLAxiom> seen = new LinkedHashSet<>();
        for (ProjectedBridge bridge : bridges) {
            OWLAxiom ax = bridge.axiom();
            if (!baselineAxioms.contains(ax) && seen.add(ax)) {
                mgr.applyChange(new AddAxiom(copy, ax));
                added.add(ax);
            }
        }
        return added;
    }

    private static void removeAddedAxioms(OWLOntologyManager mgr, OWLOntology copy,
            List<OWLAxiom> added) {
        for (OWLAxiom ax : added) {
            mgr.applyChange(new RemoveAxiom(copy, ax));
        }
    }

    private static boolean isSupportedPredicate(String expandedPred) {
        return OWL_EQUIVALENT_CLASS.equals(expandedPred)
                || RDFS_SUBCLASS_OF.equals(expandedPred)
                || OWL_EQUIVALENT_PROPERTY.equals(expandedPred)
                || RDFS_SUBPROPERTY_OF.equals(expandedPred)
                || OWL_SAME_AS.equals(expandedPred)
                || SKOS_EXACT_MATCH.equals(expandedPred)
                || SKOS_BROAD_MATCH.equals(expandedPred)
                || SKOS_NARROW_MATCH.equals(expandedPred);
    }

    private static boolean isPropertyKindConflict(String expandedPred, IRI subj, IRI obj,
            OWLOntology copy) {
        boolean propertyPredicate = OWL_EQUIVALENT_PROPERTY.equals(expandedPred)
                || RDFS_SUBPROPERTY_OF.equals(expandedPred)
                || SKOS_EXACT_MATCH.equals(expandedPred)
                || SKOS_BROAD_MATCH.equals(expandedPred)
                || SKOS_NARROW_MATCH.equals(expandedPred);
        if (!propertyPredicate) {
            return false;
        }
        boolean subjObj = copy.containsObjectPropertyInSignature(subj);
        boolean subjData = copy.containsDataPropertyInSignature(subj);
        boolean objObj = copy.containsObjectPropertyInSignature(obj);
        boolean objData = copy.containsDataPropertyInSignature(obj);
        return (subjObj && !subjData && objData && !objObj)
                || (subjData && !subjObj && objObj && !objData);
    }

    private static Map<String, Object> propertyKindMismatchFinding(MappingRecord rec,
            String expandedPred) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("mapping_id", rec.mappingId());
        f.put("severity", "error");
        f.put("kind", "property_kind_mismatch");
        f.put("subject_id", rec.subjectId());
        f.put("predicate_id", rec.predicateId());
        f.put("object_id", rec.objectId());
        f.put("message", "Mapping aligns an object property with a data property, which violates OWL 2 DL.");
        if (expandedPred.startsWith("http://www.w3.org/2004/02/skos/core#")) {
            f.put("review_required", true);
        }
        return f;
    }

    private static ProjectedBridge projectMapping(MappingRecord rec, String expandedPred,
            IRI subj, IRI obj, OWLOntology copy, OWLDataFactory df) {
        return switch (expandedPred) {
            case OWL_EQUIVALENT_CLASS -> new ProjectedBridge(
                    rec, df.getOWLEquivalentClassesAxiom(df.getOWLClass(subj), df.getOWLClass(obj)),
                    subj, obj, "EquivalentClasses", false);
            case RDFS_SUBCLASS_OF -> new ProjectedBridge(
                    rec, df.getOWLSubClassOfAxiom(df.getOWLClass(subj), df.getOWLClass(obj)),
                    subj, obj, "SubClassOf", false);
            case OWL_EQUIVALENT_PROPERTY -> projectPropertyEquivalence(rec, subj, obj, copy, df, false);
            case RDFS_SUBPROPERTY_OF -> projectSubProperty(rec, subj, obj, copy, df, false);
            case OWL_SAME_AS -> new ProjectedBridge(
                    rec, df.getOWLSameIndividualAxiom(df.getOWLNamedIndividual(subj),
                            df.getOWLNamedIndividual(obj)),
                    subj, obj, "SameIndividual", false);
            case SKOS_EXACT_MATCH -> projectSkosExact(rec, subj, obj, copy, df);
            case SKOS_BROAD_MATCH -> projectSkosHierarchical(rec, subj, obj, copy, df);
            case SKOS_NARROW_MATCH -> projectSkosHierarchical(rec, obj, subj, copy, df);
            default -> null;
        };
    }

    private static ProjectedBridge projectPropertyEquivalence(MappingRecord rec, IRI subj, IRI obj,
            OWLOntology copy, OWLDataFactory df, boolean skosProjected) {
        if (copy.containsDataPropertyInSignature(subj) || copy.containsDataPropertyInSignature(obj)) {
            return new ProjectedBridge(
                    rec, df.getOWLEquivalentDataPropertiesAxiom(
                            df.getOWLDataProperty(subj), df.getOWLDataProperty(obj)),
                    subj, obj, "EquivalentDataProperties", skosProjected);
        }
        return new ProjectedBridge(
                rec, df.getOWLEquivalentObjectPropertiesAxiom(
                        df.getOWLObjectProperty(subj), df.getOWLObjectProperty(obj)),
                subj, obj, "EquivalentObjectProperties", skosProjected);
    }

    private static ProjectedBridge projectSubProperty(MappingRecord rec, IRI sub, IRI sup,
            OWLOntology copy, OWLDataFactory df, boolean skosProjected) {
        if (copy.containsDataPropertyInSignature(sub) || copy.containsDataPropertyInSignature(sup)) {
            return new ProjectedBridge(
                    rec, df.getOWLSubDataPropertyOfAxiom(
                            df.getOWLDataProperty(sub), df.getOWLDataProperty(sup)),
                    sub, sup, "SubDataPropertyOf", skosProjected);
        }
        return new ProjectedBridge(
                rec, df.getOWLSubObjectPropertyOfAxiom(
                        df.getOWLObjectProperty(sub), df.getOWLObjectProperty(sup)),
                sub, sup, "SubObjectPropertyOf", skosProjected);
    }

    private static ProjectedBridge projectSkosExact(MappingRecord rec, IRI subj, IRI obj,
            OWLOntology copy, OWLDataFactory df) {
        EntityKind kind = inferEntityKind(subj, obj, copy);
        return switch (kind) {
            case DATA_PROPERTY -> new ProjectedBridge(
                    rec, df.getOWLEquivalentDataPropertiesAxiom(
                            df.getOWLDataProperty(subj), df.getOWLDataProperty(obj)),
                    subj, obj, "EquivalentDataProperties", true);
            case OBJECT_PROPERTY -> new ProjectedBridge(
                    rec, df.getOWLEquivalentObjectPropertiesAxiom(
                            df.getOWLObjectProperty(subj), df.getOWLObjectProperty(obj)),
                    subj, obj, "EquivalentObjectProperties", true);
            case INDIVIDUAL -> new ProjectedBridge(
                    rec, df.getOWLSameIndividualAxiom(
                            df.getOWLNamedIndividual(subj), df.getOWLNamedIndividual(obj)),
                    subj, obj, "SameIndividual", true);
            case CLASS -> new ProjectedBridge(
                    rec, df.getOWLEquivalentClassesAxiom(df.getOWLClass(subj), df.getOWLClass(obj)),
                    subj, obj, "EquivalentClasses", true);
        };
    }

    private static ProjectedBridge projectSkosHierarchical(MappingRecord rec, IRI sub, IRI sup,
            OWLOntology copy, OWLDataFactory df) {
        EntityKind kind = inferEntityKind(sub, sup, copy);
        return switch (kind) {
            case DATA_PROPERTY -> new ProjectedBridge(
                    rec, df.getOWLSubDataPropertyOfAxiom(
                            df.getOWLDataProperty(sub), df.getOWLDataProperty(sup)),
                    sub, sup, "SubDataPropertyOf", true);
            case OBJECT_PROPERTY -> new ProjectedBridge(
                    rec, df.getOWLSubObjectPropertyOfAxiom(
                            df.getOWLObjectProperty(sub), df.getOWLObjectProperty(sup)),
                    sub, sup, "SubObjectPropertyOf", true);
            case CLASS, INDIVIDUAL -> new ProjectedBridge(
                    rec, df.getOWLSubClassOfAxiom(df.getOWLClass(sub), df.getOWLClass(sup)),
                    sub, sup, "SubClassOf", true);
        };
    }

    private static EntityKind inferEntityKind(IRI a, IRI b, OWLOntology copy) {
        boolean cls = copy.containsClassInSignature(a) || copy.containsClassInSignature(b);
        boolean objProp = copy.containsObjectPropertyInSignature(a)
                || copy.containsObjectPropertyInSignature(b);
        boolean dataProp = copy.containsDataPropertyInSignature(a)
                || copy.containsDataPropertyInSignature(b);
        boolean ind = copy.containsIndividualInSignature(a) || copy.containsIndividualInSignature(b);
        if (cls) {
            return EntityKind.CLASS;
        }
        if (objProp) {
            return EntityKind.OBJECT_PROPERTY;
        }
        if (dataProp) {
            return EntityKind.DATA_PROPERTY;
        }
        if (ind) {
            return EntityKind.INDIVIDUAL;
        }
        return EntityKind.CLASS;
    }

    private static Map<String, String> withStandardPrefixes(Map<String, String> prefixes) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("owl", "http://www.w3.org/2002/07/owl#");
        map.put("rdfs", "http://www.w3.org/2000/01/rdf-schema#");
        map.put("skos", "http://www.w3.org/2004/02/skos/core#");
        if (prefixes != null) {
            map.putAll(prefixes);
        }
        return map;
    }

    private static String resolvePredicateIri(String pred, Map<String, String> prefixes) {
        if (pred == null || pred.isBlank()) {
            return null;
        }
        return PrefixExpansion.expandLenient(pred.trim(), prefixes, false);
    }

    private static OWLReasoner createReasoner(OWLOntology copy, TrackingReasonerFactory tracking,
            Deadline deadline) {
        long remaining = deadline.remainingPositiveMillis();
        if (remaining <= 0L) {
            throw new TimeOutException();
        }
        return tracking.createNonBufferingReasoner(copy, new SimpleConfiguration(remaining));
    }

    private static OWLReasonerFactory reflectiveHermitFactory() {
        final Class<?> hermitClass;
        final Object factory;
        try {
            hermitClass = Class.forName("org.semanticweb.HermiT.ReasonerFactory");
            factory = hermitClass.getDeclaredConstructor().newInstance();
        } catch (Throwable ex) {
            Throwable cause = ex instanceof InvocationTargetException ite && ite.getCause() != null
                    ? ite.getCause() : ex;
            throw new IllegalStateException(
                    "HermiT DL reasoner is required for semantic_check='reasoner' but is unavailable: "
                            + describeFailure(cause), cause);
        }
        if (factory instanceof OWLReasonerFactory typed) {
            return typed;
        }
        return new OWLReasonerFactory() {
            @Override
            public String getReasonerName() {
                return "HermiT";
            }

            @Override
            public OWLReasoner createNonBufferingReasoner(OWLOntology ontology) {
                return invokeCreate(hermitClass, factory, ontology, null);
            }

            @Override
            public OWLReasoner createReasoner(OWLOntology ontology) {
                return invokeCreate(hermitClass, factory, ontology, null);
            }

            @Override
            public OWLReasoner createNonBufferingReasoner(OWLOntology ontology,
                    OWLReasonerConfiguration config) {
                return invokeCreate(hermitClass, factory, ontology, config);
            }

            @Override
            public OWLReasoner createReasoner(OWLOntology ontology,
                    OWLReasonerConfiguration config) {
                return invokeCreate(hermitClass, factory, ontology, config);
            }
        };
    }

    private static OWLReasoner invokeCreate(Class<?> hermitClass, Object factory,
            OWLOntology ontology, OWLReasonerConfiguration config) {
        try {
            if (config != null) {
                return (OWLReasoner) hermitClass.getMethod("createNonBufferingReasoner",
                                OWLOntology.class, OWLReasonerConfiguration.class)
                        .invoke(factory, ontology, config);
            }
            return (OWLReasoner) hermitClass.getMethod("createNonBufferingReasoner",
                    OWLOntology.class).invoke(factory, ontology);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause() != null ? ite.getCause() : ite;
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("HermiT reasoner failed: " + describeFailure(cause), cause);
        } catch (Throwable ex) {
            throw new IllegalStateException("HermiT reasoner failed: " + describeFailure(ex), ex);
        }
    }

    /** HermiT throws from precomputeInferences() on an inconsistent ontology instead of answering false. */
    private static boolean precomputeConsistent(OWLReasoner reasoner) {
        try {
            reasoner.precomputeInferences();
            return reasoner.isConsistent();
        } catch (InconsistentOntologyException inconsistent) {
            return false;
        }
    }

    private static IRI resolveIri(String curieOrIri, Map<String, String> prefixes) {
        String expanded = PrefixExpansion.expandLenient(curieOrIri, prefixes, false);
        return expanded == null ? null : IRI.create(expanded);
    }
}
