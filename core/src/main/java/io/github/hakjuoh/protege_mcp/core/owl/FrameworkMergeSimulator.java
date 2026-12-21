package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.IncomingOntology;
import io.github.hakjuoh.protege_mcp.core.qc.ImportGraphAnalysisService;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;

/**
 * Isolated cross-framework merge simulator that clones source closures into a fresh
 * {@link OWLOntologyManager} to report IRI collisions, punning conflicts, domain/range
 * divergences, and optional reasoner impact without mutating live ontologies.
 */
final class FrameworkMergeSimulator {

    private FrameworkMergeSimulator() {
    }

    static Map<String, Object> simulateMerge(OWLOntology active,
            List<IncomingOntology> incomingList, OWLReasonerFactory reasonerFactory, long timeoutMs) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        if (incomingList == null || incomingList.isEmpty()) {
            throw new IllegalArgumentException("at least one incoming ontology is required");
        }

        OWLOntologyManager simMgr = OwlManagers.create();
        OWLDataFactory df = simMgr.getOWLDataFactory();
        try {
            Map<OWLOntology, OWLOntology> copied = new LinkedHashMap<>();
            List<String> idCollisions = new ArrayList<>();
            OWLOntology activeCopy = CrossFrameworkBridgeService.copyOntologyClosure(
                    active, simMgr, copied, idCollisions);
            List<OWLOntology> incomingRoots = new ArrayList<>();
            List<String> simulatedSources = new ArrayList<>();
            for (IncomingOntology inc : incomingList) {
                simulatedSources.add(inc.label());
                incomingRoots.add(CrossFrameworkBridgeService.copyOntologyClosure(
                        inc.ontology(), simMgr, copied, idCollisions));
            }

            IRI syntheticIri = IRI.create("urn:protege-mcp:merge-simulation");
            OWLOntology syntheticRoot = simMgr.createOntology(new OWLOntologyID(syntheticIri, null));
            CrossFrameworkBridgeService.addImportIfHasIri(simMgr, df, syntheticRoot, activeCopy);
            for (OWLOntology incRoot : incomingRoots) {
                CrossFrameworkBridgeService.addImportIfHasIri(simMgr, df, syntheticRoot, incRoot);
            }

            Map<String, Object> frameworkConflicts = CrossFrameworkBridgeService.withIdCollisionHazards(
                    ImportGraphAnalysisService.analyzeFrameworkConflicts(syntheticRoot), idCollisions);

            Set<OWLOntology> activeClosure = activeCopy.getImportsClosure();
            Set<OWLOntology> incomingClosure = new LinkedHashSet<>();
            for (OWLOntology incRoot : incomingRoots) {
                incomingClosure.addAll(incRoot.getImportsClosure());
            }

            Map<String, Set<String>> activeTypes = CrossFrameworkBridgeService.collectEntityTypesByIri(activeClosure);
            Map<String, Set<String>> incomingTypes = CrossFrameworkBridgeService.collectEntityTypesByIri(
                    incomingClosure);

            List<Map<String, Object>> sharedIris = new ArrayList<>();
            List<Map<String, Object>> punningConflicts = new ArrayList<>();
            for (Map.Entry<String, Set<String>> entry : activeTypes.entrySet()) {
                String iri = entry.getKey();
                Set<String> incT = incomingTypes.get(iri);
                if (incT == null) {
                    continue;
                }
                Set<String> actT = entry.getValue();
                Set<String> combined = new LinkedHashSet<>(actT);
                combined.addAll(incT);
                boolean punning = combined.size() > 1;
                if (sharedIris.size() < CrossFrameworkBridgeService.MAX_REPORTED_CONFLICTS) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("iri", iri);
                    row.put("active_types", List.copyOf(actT));
                    row.put("incoming_types", List.copyOf(incT));
                    row.put("punning_conflict", punning);
                    sharedIris.add(row);
                }
                if (punning && punningConflicts.size() < CrossFrameworkBridgeService.MAX_REPORTED_CONFLICTS) {
                    punningConflicts.add(Map.of(
                            "iri", iri,
                            "active_types", List.copyOf(actT),
                            "incoming_types", List.copyOf(incT)));
                }
            }

            List<Map<String, Object>> domainRangeDivergences =
                    CrossFrameworkBridgeService.computeDomainRangeDivergences(
                            activeClosure, incomingClosure, simMgr);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("simulated_sources", simulatedSources);
            out.put("merged_ontology_count", syntheticRoot.getImportsClosure().size());
            out.put("framework_conflicts", frameworkConflicts);
            out.put("shared_iris", sharedIris);
            out.put("shared_iri_count", sharedIris.size());
            out.put("punning_conflicts", punningConflicts);
            out.put("domain_range_divergences", domainRangeDivergences);

            boolean reasonerIssue = false;
            if (reasonerFactory != null) {
                Map<String, Object> reasoning = runMergeReasoningCheck(
                        activeCopy, syntheticRoot, reasonerFactory);
                out.put("reasoning", reasoning);
                boolean mergedConsistent = Boolean.TRUE.equals(reasoning.get("merged_consistent"));
                List<?> newUnsat = (List<?>) reasoning.getOrDefault("new_unsatisfiable_classes", List.of());
                reasonerIssue = !mergedConsistent || !newUnsat.isEmpty();
            } else {
                out.put("reasoning", Map.of("checked", false));
            }

            Object hazardsObj = frameworkConflicts.get("cross_framework_hazards");
            boolean hasHazards = hazardsObj instanceof List<?> list && !list.isEmpty();
            Object collisionsObj = frameworkConflicts.get("label_collisions");
            boolean hasCollisions = collisionsObj instanceof List<?> list && !list.isEmpty();
            boolean reviewRequired = hasHazards || hasCollisions
                    || !punningConflicts.isEmpty() || !domainRangeDivergences.isEmpty() || reasonerIssue;
            out.put("review_required", reviewRequired);
            return out;
        } catch (OWLOntologyCreationException e) {
            throw new IllegalStateException("Failed to simulate framework merge: " + e.getMessage(), e);
        }
    }

    private static Map<String, Object> runMergeReasoningCheck(OWLOntology activeCopy,
            OWLOntology syntheticRoot, OWLReasonerFactory reasonerFactory) {
        TrackingReasonerFactory tracking = new TrackingReasonerFactory(
                reasonerFactory, () -> new IllegalStateException("Bridge reasoning cancelled"));
        try {
            OWLReasoner baseReasoner = tracking.createNonBufferingReasoner(activeCopy);
            boolean baseConsistent = baseReasoner.isConsistent();
            Set<String> baseUnsat = new TreeSet<>();
            if (baseConsistent) {
                for (OWLClass c : baseReasoner.getUnsatisfiableClasses().getEntities()) {
                    if (!c.isOWLNothing()) {
                        baseUnsat.add(c.getIRI().toString());
                    }
                }
            }

            OWLReasoner mergedReasoner = tracking.createNonBufferingReasoner(syntheticRoot);
            boolean mergedConsistent = mergedReasoner.isConsistent();
            Set<String> mergedUnsat = new TreeSet<>();
            List<String> newUnsat = new ArrayList<>();
            if (mergedConsistent) {
                for (OWLClass c : mergedReasoner.getUnsatisfiableClasses().getEntities()) {
                    if (!c.isOWLNothing()) {
                        String iri = c.getIRI().toString();
                        mergedUnsat.add(iri);
                        if (!baseUnsat.contains(iri)
                                && newUnsat.size() < CrossFrameworkBridgeService.MAX_UNSAT_CLASSES) {
                            newUnsat.add(iri);
                        }
                    }
                }
            }

            Map<String, Object> reasoning = new LinkedHashMap<>();
            reasoning.put("checked", true);
            reasoning.put("baseline_consistent", baseConsistent);
            reasoning.put("merged_consistent", mergedConsistent);
            reasoning.put("baseline_unsatisfiable_count", baseUnsat.size());
            reasoning.put("merged_unsatisfiable_count", mergedUnsat.size());
            reasoning.put("new_unsatisfiable_classes", newUnsat);
            return reasoning;
        } finally {
            tracking.disposeAll();
        }
    }
}
