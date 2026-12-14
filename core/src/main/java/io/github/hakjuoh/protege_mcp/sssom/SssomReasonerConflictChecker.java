package io.github.hakjuoh.protege_mcp.sssom;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

/**
 * Isolated reasoner conflict checker for SSSOM triage ({@code semantic_check="reasoner"}):
 * evaluates candidate {@code owl:equivalentClass} / {@code rdfs:subClassOf} mappings on an isolated
 * copy of the active ontology (never mutating the live model) to flag inconsistency or
 * unsatisfiable classes. Fails closed with a structured error finding if no DL reasoner is
 * available or if reasoning throws.
 */
public final class SssomReasonerConflictChecker {

    private SssomReasonerConflictChecker() {
    }

    public static List<Map<String, Object>> check(OWLOntology activeOntology,
            List<MappingRecord> candidates, Map<String, String> prefixes, int maxFindings) {
        if (activeOntology == null || candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> findings = new ArrayList<>();
        try {
            OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
            OWLDataFactory df = mgr.getOWLDataFactory();
            OWLOntology copy = mgr.createOntology();
            for (OWLOntology o : activeOntology.getImportsClosure()) {
                mgr.addAxioms(copy, o.getAxioms());
            }
            Map<String, String> prefixMap = prefixes == null ? Map.of() : prefixes;
            List<MappingRecord> tested = new ArrayList<>();
            for (MappingRecord rec : candidates) {
                if (tested.size() >= maxFindings) {
                    break;
                }
                String pred = rec.predicateId();
                if (pred == null || (!pred.equals("owl:equivalentClass")
                        && !pred.equals("rdfs:subClassOf")
                        && !pred.equals("http://www.w3.org/2002/07/owl#equivalentClass")
                        && !pred.equals("http://www.w3.org/2000/01/rdf-schema#subClassOf"))) {
                    continue;
                }
                IRI subj = resolveIri(rec.subjectId(), prefixMap);
                IRI obj = resolveIri(rec.objectId(), prefixMap);
                if (subj == null || obj == null) {
                    continue;
                }
                OWLClass sCls = df.getOWLClass(subj);
                OWLClass oCls = df.getOWLClass(obj);
                OWLAxiom bridge = pred.endsWith("equivalentClass")
                        ? df.getOWLEquivalentClassesAxiom(sCls, oCls)
                        : df.getOWLSubClassOfAxiom(sCls, oCls);
                mgr.applyChange(new AddAxiom(copy, bridge));
                tested.add(rec);
            }
            if (tested.isEmpty()) {
                return List.of();
            }
            OWLReasoner reasoner = createHermitReasoner(copy);
            try {
                reasoner.precomputeInferences();
                if (!reasoner.isConsistent()) {
                    Map<String, Object> f = new LinkedHashMap<>();
                    f.put("severity", "error");
                    f.put("kind", "inconsistent_ontology_on_merge");
                    f.put("tested_count", tested.size());
                    f.put("message", "Applying candidate mappings caused the isolated ontology to become inconsistent.");
                    findings.add(f);
                    return findings;
                }
                Set<IRI> unsat = new LinkedHashSet<>();
                for (OWLClass cls : reasoner.getUnsatisfiableClasses().getEntitiesMinusBottom()) {
                    if (!cls.isOWLNothing()) {
                        unsat.add(cls.getIRI());
                    }
                }
                if (!unsat.isEmpty()) {
                    for (MappingRecord rec : tested) {
                        IRI subj = resolveIri(rec.subjectId(), prefixMap);
                        IRI obj = resolveIri(rec.objectId(), prefixMap);
                        if ((subj != null && unsat.contains(subj))
                                || (obj != null && unsat.contains(obj))) {
                            Map<String, Object> f = new LinkedHashMap<>();
                            f.put("mapping_id", rec.mappingId());
                            f.put("severity", "error");
                            f.put("kind", "unsatisfiable_class_on_merge");
                            f.put("subject_id", rec.subjectId());
                            f.put("predicate_id", rec.predicateId());
                            f.put("object_id", rec.objectId());
                            f.put("unsatisfiable_classes", unsat.stream().map(IRI::toString).limit(10).toList());
                            findings.add(f);
                            if (findings.size() >= maxFindings) {
                                break;
                            }
                        }
                    }
                }
            } finally {
                reasoner.dispose();
            }
        } catch (OWLOntologyCreationException | RuntimeException ex) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("severity", "error");
            f.put("kind", "reasoner_check_error");
            f.put("message", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            findings.add(f);
        }
        return findings;
    }

    private static OWLReasoner createHermitReasoner(OWLOntology copy) {
        try {
            Class<?> hermitClass = Class.forName("org.semanticweb.HermiT.ReasonerFactory");
            Object factory = hermitClass.getDeclaredConstructor().newInstance();
            return (OWLReasoner) hermitClass.getMethod("createReasoner", OWLOntology.class)
                    .invoke(factory, copy);
        } catch (Throwable ex) {
            throw new IllegalStateException(
                    "HermiT DL reasoner is required for semantic_check='reasoner' but is unavailable: "
                            + ex.getMessage(), ex);
        }
    }

    private static IRI resolveIri(String curieOrIri, Map<String, String> prefixes) {
        if (curieOrIri == null || curieOrIri.isBlank()) {
            return null;
        }
        String trimmed = curieOrIri.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")
                || trimmed.startsWith("urn:")) {
            return IRI.create(trimmed);
        }
        int idx = trimmed.indexOf(':');
        if (idx > 0) {
            String pfx = trimmed.substring(0, idx);
            String ns = prefixes.get(pfx);
            if (ns != null) {
                return IRI.create(ns + trimmed.substring(idx + 1));
            }
        }
        return null;
    }
}
