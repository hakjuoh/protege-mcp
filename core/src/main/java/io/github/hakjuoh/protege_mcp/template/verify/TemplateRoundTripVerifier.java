package io.github.hakjuoh.protege_mcp.template.verify;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLProperty;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessAxiomBuilder;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/**
 * Deterministic OWL round-trip verifier comparing axioms compiled from a template against the
 * active ontology's asserted axioms on the touched subject entities.
 */
public final class TemplateRoundTripVerifier {

    private static final int MAX_REPORTED_DIFFS = 100;
    private static final int MAX_REPORTED_SIBLINGS = 50;

    public record VerificationReport(
            int verifiedEntities,
            int matchedAxioms,
            List<String> missingInTemplate,
            List<String> extraInTemplate,
            List<String> buildErrors,
            double fidelityRatio,
            boolean reviewRequired,
            boolean singleEntityVerified,
            int unverifiedSiblingCount,
            List<String> unverifiedSiblings
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("verified_entities", verifiedEntities);
            m.put("matched_axioms", matchedAxioms);
            m.put("missing_in_template_count", missingInTemplate.size());
            m.put("extra_in_template_count", extraInTemplate.size());
            m.put("missing_in_template", missingInTemplate.stream().limit(MAX_REPORTED_DIFFS).toList());
            m.put("extra_in_template", extraInTemplate.stream().limit(MAX_REPORTED_DIFFS).toList());
            if (!buildErrors.isEmpty()) {
                m.put("build_errors", buildErrors.stream().limit(MAX_REPORTED_DIFFS).toList());
            }
            m.put("fidelity_ratio", fidelityRatio);
            m.put("single_entity_verified", singleEntityVerified);
            if (unverifiedSiblingCount > 0) {
                m.put("unverified_sibling_count", unverifiedSiblingCount);
                m.put("unverified_siblings", unverifiedSiblings.stream().limit(MAX_REPORTED_SIBLINGS).toList());
            }
            m.put("review_required", reviewRequired);
            return m;
        }
    }

    private TemplateRoundTripVerifier() {
    }

    public static VerificationReport verify(OWLOntology active, List<Map<String, Object>> operations) {
        if (active == null || operations == null || operations.isEmpty()) {
            return new VerificationReport(0, 0, List.of(), List.of(), List.of(), 0.0, true, false, 0, List.of());
        }
        Set<OWLOntology> closure = active.getImportsClosure();
        Set<OWLAxiom> templateAxioms = new LinkedHashSet<>();
        Set<IRI> touchedSubjects = new LinkedHashSet<>();
        Set<IRI> declaredSubjects = new LinkedHashSet<>();
        List<String> buildErrors = new ArrayList<>();

        for (Map<String, Object> op : operations) {
            if ("declaration".equals(op.get("axiom_type"))) {
                if (op.get("entity") instanceof String iri && !iri.isBlank()) {
                    declaredSubjects.add(IRI.create(iri));
                }
                continue;
            }
            try {
                OWLAxiom axiom = HeadlessAxiomBuilder.build(active, closure, op, false);
                if (axiom != null && !(axiom instanceof OWLDeclarationAxiom)) {
                    templateAxioms.add(axiom);
                    collectSubjectIri(op, touchedSubjects);
                }
            } catch (RuntimeException e) {
                buildErrors.add(op.get("axiom_type") + ": " + e.getMessage());
                collectSubjectIri(op, touchedSubjects);
            }
        }
        if (touchedSubjects.isEmpty()) {
            touchedSubjects.addAll(declaredSubjects);
        }

        // Collect all asserted non-declaration axioms in active ontology whose subject is in touchedSubjects.
        Set<OWLAxiom> ontologyAxioms = new LinkedHashSet<>();
        for (IRI subjectIri : touchedSubjects) {
            for (OWLAnnotationAssertionAxiom ann : active.getAnnotationAssertionAxioms(subjectIri)) {
                ontologyAxioms.add(ann);
            }
            for (OWLEntity e : active.getEntitiesInSignature(subjectIri)) {
                if (e instanceof OWLClass cls) {
                    ontologyAxioms.addAll(active.getSubClassAxiomsForSubClass(cls));
                    ontologyAxioms.addAll(active.getEquivalentClassesAxioms(cls));
                    ontologyAxioms.addAll(active.getDisjointClassesAxioms(cls));
                    ontologyAxioms.addAll(active.getDisjointUnionAxioms(cls));
                } else if (e instanceof OWLNamedIndividual ind) {
                    ontologyAxioms.addAll(active.getClassAssertionAxioms(ind));
                    ontologyAxioms.addAll(active.getObjectPropertyAssertionAxioms(ind));
                    ontologyAxioms.addAll(active.getDataPropertyAssertionAxioms(ind));
                    ontologyAxioms.addAll(active.getSameIndividualAxioms(ind));
                    ontologyAxioms.addAll(active.getDifferentIndividualAxioms(ind));
                } else if (e instanceof OWLProperty) {
                    for (OWLAxiom ax : active.getReferencingAxioms(e)) {
                        if (ax.isLogicalAxiom() && ax.getAxiomType() != AxiomType.DECLARATION) {
                            ontologyAxioms.add(ax);
                        }
                    }
                }
            }
        }

        int matched = 0;
        List<String> extra = new ArrayList<>();
        for (OWLAxiom ax : templateAxioms) {
            if (ontologyAxioms.contains(ax)) {
                matched++;
            } else {
                extra.add(HeadlessEntitySupport.renderAxiom(ax, closure));
            }
        }

        List<String> missing = new ArrayList<>();
        for (OWLAxiom ax : ontologyAxioms) {
            if (!templateAxioms.contains(ax)) {
                missing.add(HeadlessEntitySupport.renderAxiom(ax, closure));
            }
        }

        extra.sort(String::compareTo);
        missing.sort(String::compareTo);

        int denom = matched + missing.size() + extra.size() + buildErrors.size();
        double ratio = touchedSubjects.isEmpty()
                ? 0.0
                : (denom == 0 ? 1.0 : Math.round(((double) matched / denom) * 10_000.0) / 10_000.0);
        boolean singleEntityVerified = touchedSubjects.size() == 1;
        List<String> unverifiedSiblings = singleEntityVerified
                ? findUnverifiedSiblingClasses(active, touchedSubjects.iterator().next())
                : List.of();
        boolean reviewRequired = !missing.isEmpty() || !extra.isEmpty() || !buildErrors.isEmpty()
                || touchedSubjects.size() < 2;

        return new VerificationReport(
                touchedSubjects.size(),
                matched,
                List.copyOf(missing),
                List.copyOf(extra),
                List.copyOf(buildErrors),
                ratio,
                reviewRequired,
                singleEntityVerified,
                unverifiedSiblings.size(),
                unverifiedSiblings.stream().limit(MAX_REPORTED_SIBLINGS).toList());
    }

    private static List<String> findUnverifiedSiblingClasses(OWLOntology active, IRI subjectIri) {
        if (!active.containsClassInSignature(subjectIri)) {
            return List.of();
        }
        OWLClass subject = active.getOWLOntologyManager().getOWLDataFactory().getOWLClass(subjectIri);
        Set<OWLClass> parents = new LinkedHashSet<>();
        for (OWLSubClassOfAxiom ax : active.getSubClassAxiomsForSubClass(subject)) {
            OWLClassExpression sup = ax.getSuperClass();
            if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                parents.add(sup.asOWLClass());
            }
        }
        for (OWLEquivalentClassesAxiom eq : active.getEquivalentClassesAxioms(subject)) {
            for (OWLClassExpression expr : eq.getClassExpressions()) {
                if (expr instanceof OWLObjectIntersectionOf oi) {
                    for (OWLClassExpression conjunct : oi.asConjunctSet()) {
                        if (!conjunct.isAnonymous() && !conjunct.asOWLClass().isOWLThing()
                                && !conjunct.asOWLClass().equals(subject)) {
                            parents.add(conjunct.asOWLClass());
                        }
                    }
                }
            }
        }
        if (parents.isEmpty()) {
            return List.of();
        }

        Set<String> siblings = new LinkedHashSet<>();
        for (OWLClass parent : parents) {
            for (OWLSubClassOfAxiom ax : active.getSubClassAxiomsForSuperClass(parent)) {
                OWLClassExpression sub = ax.getSubClass();
                if (!sub.isAnonymous() && !sub.asOWLClass().isOWLNothing() && !sub.asOWLClass().equals(subject)) {
                    siblings.add(sub.asOWLClass().getIRI().toString());
                }
            }
        }
        for (OWLEquivalentClassesAxiom eq : active.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
            boolean sharesParent = false;
            for (OWLClassExpression expr : eq.getClassExpressions()) {
                if (expr instanceof OWLObjectIntersectionOf oi) {
                    for (OWLClassExpression conjunct : oi.asConjunctSet()) {
                        if (!conjunct.isAnonymous() && parents.contains(conjunct.asOWLClass())) {
                            sharesParent = true;
                            break;
                        }
                    }
                }
                if (sharesParent) {
                    break;
                }
            }
            if (!sharesParent) {
                continue;
            }
            for (OWLClassExpression expr : eq.getClassExpressions()) {
                if (!expr.isAnonymous() && !expr.asOWLClass().isOWLNothing()) {
                    OWLClass cls = expr.asOWLClass();
                    if (!cls.equals(subject) && !parents.contains(cls)) {
                        siblings.add(cls.getIRI().toString());
                    }
                }
            }
        }
        List<String> sorted = new ArrayList<>(siblings);
        sorted.sort(String::compareTo);
        return List.copyOf(sorted);
    }

    private static void collectSubjectIri(Map<String, Object> op, Set<IRI> out) {
        String axType = String.valueOf(op.getOrDefault("axiom_type", ""));
        String key = switch (axType) {
            case "subclass_of" -> "sub";
            case "annotation_assertion", "object_property_assertion", "data_property_assertion",
                    "negative_object_property_assertion", "negative_data_property_assertion" -> "subject";
            case "class_assertion" -> "individual";
            case "disjoint_union", "has_key" -> "class";
            case "declaration" -> "entity";
            case "sub_object_property_of", "sub_data_property_of", "sub_annotation_property_of",
                    "inverse_object_properties", "object_property_domain", "object_property_range",
                    "data_property_domain", "data_property_range",
                    "annotation_property_domain", "annotation_property_range",
                    "functional_object_property", "inverse_functional_object_property",
                    "transitive_object_property", "symmetric_object_property",
                    "asymmetric_object_property", "reflexive_object_property",
                    "irreflexive_object_property", "functional_data_property" -> "property";
            case "sub_property_chain_of" -> "super_property";
            case "datatype_definition" -> "datatype";
            default -> null;
        };
        if (key != null && op.get(key) instanceof String s) {
            addIfIri(s, out);
        } else if (("equivalent_classes".equals(axType) || "disjoint_classes".equals(axType))
                && op.get("classes") instanceof List<?> clsList) {
            for (Object item : clsList) {
                if (item instanceof String s) {
                    addIfIri(s, out);
                }
            }
        }
    }

    private static void addIfIri(String s, Set<IRI> out) {
        if (s == null || s.isBlank()) return;
        String clean = s.trim();
        if (clean.startsWith("<") && clean.endsWith(">")) {
            clean = clean.substring(1, clean.length() - 1);
        }
        if ((clean.contains("://") || clean.startsWith("urn:")) && !clean.contains(" ")) {
            out.add(IRI.create(clean));
        }
    }
}
