package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.search.EntitySearcher;

/**
 * Isolated cross-framework merge simulator and standalone OWL bridge module compiler.
 * Supports 1:1 SSSOM mappings and complex Manchester pattern-to-pattern alignments without
 * mutating source ontologies.
 */
public final class CrossFrameworkBridgeService {

    static final int MAX_REPORTED_CONFLICTS = 100;
    static final int MAX_UNSAT_CLASSES = 50;

    private CrossFrameworkBridgeService() {
    }

    public record IncomingOntology(String label, OWLOntology ontology) {
    }

    public record MappingInput(
            String subjectId,
            String predicateId,
            String objectId,
            String justification,
            Double confidence,
            String comment) {
    }

    public record ComplexAlignmentInput(
            String kind,
            String lhs,
            String rhs,
            String comment,
            String source) {
    }

    public record BridgeBuildResult(OWLOntology bridgeOntology, Map<String, Object> response) {
    }

    // ---- 1. Simulate Framework Merge ----

    public static Map<String, Object> simulateMerge(OWLOntology active,
            List<IncomingOntology> incomingList, OWLReasonerFactory reasonerFactory, long timeoutMs) {
        return FrameworkMergeSimulator.simulateMerge(active, incomingList, reasonerFactory, timeoutMs);
    }

    // ---- 2. Compile / Preview Bridge Module ----

    public static BridgeBuildResult compileBridge(
            String bridgeOntologyIri,
            String bridgeVersionIri,
            List<String> importIris,
            OWLOntology active,
            List<OWLOntology> extraContextOntologies,
            List<MappingInput> mappings,
            String exactMatchAxiom,
            List<ComplexAlignmentInput> alignments,
            OWLReasonerFactory reasonerFactory) {
        return compileBridge(bridgeOntologyIri, bridgeVersionIri, importIris, active,
                extraContextOntologies, mappings, exactMatchAxiom, alignments,
                reasonerFactory, Map.of());
    }

    public static BridgeBuildResult compileBridge(
            String bridgeOntologyIri,
            String bridgeVersionIri,
            List<String> importIris,
            OWLOntology active,
            List<OWLOntology> extraContextOntologies,
            List<MappingInput> mappings,
            String exactMatchAxiom,
            List<ComplexAlignmentInput> alignments,
            OWLReasonerFactory reasonerFactory,
            Map<String, String> prefixMap) {
        return BridgeModuleCompiler.compileBridge(
                bridgeOntologyIri, bridgeVersionIri, importIris, active,
                extraContextOntologies, mappings, exactMatchAxiom, alignments,
                reasonerFactory, prefixMap);
    }

    // ---- Shared Ontology Cloning & Divergence Helpers ----

    static OWLOntology copyOntologyClosure(OWLOntology root, OWLOntologyManager targetMgr,
            Map<OWLOntology, OWLOntology> copied, List<String> idCollisions)
            throws OWLOntologyCreationException {
        OWLOntology existing = copied.get(root);
        if (existing != null) {
            return existing;
        }
        Map<OWLOntology, OWLOntology> newlyCopied = new LinkedHashMap<>();
        for (OWLOntology member : root.getImportsClosure()) {
            if (copied.containsKey(member)) {
                continue;
            }
            OWLOntologyID id = member.getOntologyID();
            if (id.isAnonymous()) {
                id = new OWLOntologyID(IRI.create("urn:protege-mcp:anon:" + copied.size()), null);
            } else if (targetMgr.contains(id)) {
                OWLOntology sameIdCopy = targetMgr.getOntology(id);
                // OWLOntologyManager.contains/getOntology match on the ontology IRI alone, so two distinct
                // sources (e.g. different versions of the same upstream) would collapse onto one copy and
                // the later one's axioms would be dropped unexamined. Reuse only a genuinely identical
                // ontology; otherwise keep both and surface the collision for review.
                if (sameIdCopy != null && sameOntology(sameIdCopy, member)) {
                    copied.put(member, sameIdCopy);
                    continue;
                }
                idCollisions.add(describeCollision(member, sameIdCopy));
                id = new OWLOntologyID(IRI.create("urn:protege-mcp:dup:" + copied.size() + ":"
                        + id.getOntologyIRI().get()), null);
            }
            OWLOntology copy = targetMgr.createOntology(id);
            targetMgr.addAxioms(copy, member.getAxioms());
            for (OWLAnnotation ann : member.getAnnotations()) {
                targetMgr.applyChange(new AddOntologyAnnotation(copy, ann));
            }
            copied.put(member, copy);
            newlyCopied.put(member, copy);
        }
        // Keep the import structure: without these declarations the copy's imports closure collapses to
        // itself, so every later closure-based step (entity typing, punning/divergence analysis,
        // reasoning, mapping resolution) silently ignores everything the compared ontologies import.
        OWLDataFactory df = targetMgr.getOWLDataFactory();
        for (Map.Entry<OWLOntology, OWLOntology> entry : newlyCopied.entrySet()) {
            for (OWLOntology directImport : entry.getKey().getDirectImports()) {
                OWLOntology importCopy = copied.get(directImport);
                if (importCopy == null) {
                    continue;
                }
                IRI target = importCopy.getOntologyID().getDefaultDocumentIRI().orNull();
                if (target != null) {
                    targetMgr.applyChange(new AddImport(entry.getValue(),
                            df.getOWLImportsDeclaration(target)));
                }
            }
        }
        return copied.get(root);
    }

    static boolean sameOntology(OWLOntology existing, OWLOntology candidate) {
        return existing.getOntologyID().equals(candidate.getOntologyID())
                && existing.getAxioms().equals(candidate.getAxioms())
                && existing.getAnnotations().equals(candidate.getAnnotations());
    }

    static String describeCollision(OWLOntology member, OWLOntology existing) {
        String version = member.getOntologyID().getVersionIRI().isPresent()
                ? member.getOntologyID().getVersionIRI().get().toString() : "none";
        String existingVersion = existing == null || !existing.getOntologyID().getVersionIRI().isPresent()
                ? "none" : existing.getOntologyID().getVersionIRI().get().toString();
        return member.getOntologyID().getOntologyIRI().isPresent()
                ? member.getOntologyID().getOntologyIRI().get() + " (version " + existingVersion + " vs "
                        + version + ")"
                : String.valueOf(member.getOntologyID());
    }

    /** Append a review-required hazard for ontologies that share an IRI but differ in content/version. */
    static Map<String, Object> withIdCollisionHazards(Map<String, Object> frameworkConflicts,
            List<String> idCollisions) {
        if (idCollisions.isEmpty()) {
            return frameworkConflicts;
        }
        Map<String, Object> out = new LinkedHashMap<>(frameworkConflicts);
        List<Object> hazards = new ArrayList<>();
        if (frameworkConflicts.get("cross_framework_hazards") instanceof List<?> existing) {
            hazards.addAll(existing);
        }
        Map<String, Object> hazard = new LinkedHashMap<>();
        hazard.put("kind", "same_ontology_iri_different_content");
        hazard.put("review_required", true);
        hazard.put("frameworks", List.of());
        hazard.put("subjects", List.copyOf(idCollisions));
        hazards.add(hazard);
        out.put("cross_framework_hazards", hazards);
        out.put("clean", false);
        return out;
    }

    static void addImportIfHasIri(OWLOntologyManager mgr, OWLDataFactory df,
            OWLOntology target, OWLOntology imported) {
        var opt = imported.getOntologyID().getOntologyIRI();
        if (opt.isPresent()) {
            mgr.applyChange(new AddImport(target, df.getOWLImportsDeclaration(opt.get())));
        }
    }

    static Map<String, Set<String>> collectEntityTypesByIri(Set<OWLOntology> closure) {
        Map<String, Set<String>> types = new LinkedHashMap<>();
        for (OWLOntology ont : closure) {
            for (OWLDeclarationAxiom decl : ont.getAxioms(AxiomType.DECLARATION)) {
                OWLEntity e = decl.getEntity();
                if (e.isBuiltIn()) {
                    continue;
                }
                String t = e.isOWLClass() ? "class"
                        : e.isOWLObjectProperty() ? "object_property"
                        : e.isOWLDataProperty() ? "data_property"
                        : e.isOWLAnnotationProperty() ? "annotation_property"
                        : e.isOWLNamedIndividual() ? "individual"
                        : e.isOWLDatatype() ? "datatype" : "entity";
                types.computeIfAbsent(e.getIRI().toString(), ignored -> new LinkedHashSet<>()).add(t);
            }
        }
        return types;
    }

    static List<Map<String, Object>> computeDomainRangeDivergences(
            Set<OWLOntology> activeClosure, Set<OWLOntology> incomingClosure, OWLOntologyManager mgr) {
        List<Map<String, Object>> divergences = new ArrayList<>();
        Set<OWLOntology> combined = new LinkedHashSet<>(activeClosure);
        combined.addAll(incomingClosure);

        Set<OWLObjectProperty> activeObjProps = new LinkedHashSet<>();
        for (OWLOntology ont : activeClosure) {
            activeObjProps.addAll(ont.getObjectPropertiesInSignature());
        }
        for (OWLObjectProperty prop : activeObjProps) {
            if (prop.isBuiltIn()) {
                continue;
            }
            boolean inIncoming = false;
            for (OWLOntology ont : incomingClosure) {
                if (ont.containsObjectPropertyInSignature(prop.getIRI())) {
                    inIncoming = true;
                    break;
                }
            }
            if (!inIncoming) {
                continue;
            }
            Set<OWLClassExpression> actDom = new LinkedHashSet<>(EntitySearcher.getDomains(prop, activeClosure));
            Set<OWLClassExpression> incDom = new LinkedHashSet<>(EntitySearcher.getDomains(prop, incomingClosure));
            Set<OWLClassExpression> actRng = new LinkedHashSet<>(EntitySearcher.getRanges(prop, activeClosure));
            Set<OWLClassExpression> incRng = new LinkedHashSet<>(EntitySearcher.getRanges(prop, incomingClosure));
            boolean domDiff = !actDom.isEmpty() && !incDom.isEmpty() && !actDom.equals(incDom);
            boolean rngDiff = !actRng.isEmpty() && !incRng.isEmpty() && !actRng.equals(incRng);
            if ((domDiff || rngDiff) && divergences.size() < MAX_REPORTED_CONFLICTS) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("property_iri", prop.getIRI().toString());
                row.put("domain_divergent", domDiff);
                row.put("range_divergent", rngDiff);
                row.put("active_domains", actDom.stream()
                        .map(d -> HeadlessEntitySupport.renderObject(d, combined)).sorted().toList());
                row.put("incoming_domains", incDom.stream()
                        .map(d -> HeadlessEntitySupport.renderObject(d, combined)).sorted().toList());
                row.put("active_ranges", actRng.stream()
                        .map(r -> HeadlessEntitySupport.renderObject(r, combined)).sorted().toList());
                row.put("incoming_ranges", incRng.stream()
                        .map(r -> HeadlessEntitySupport.renderObject(r, combined)).sorted().toList());
                divergences.add(row);
            }
        }
        divergences.sort(Comparator.comparing(m -> String.valueOf(m.get("property_iri"))));
        return divergences;
    }
}
