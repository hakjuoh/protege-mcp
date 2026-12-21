package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAsymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointDataPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentDataPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalDataPropertyAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLInverseFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLIrreflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLNegativeDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLNegativeObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLReflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubPropertyChainOfAxiom;
import org.semanticweb.owlapi.model.OWLSymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLTransitiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.RemoveImport;
import org.semanticweb.owlapi.profiles.Profiles;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.MergeResult;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.TransferAction;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.TransferFilter;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.TransferResult;
import io.github.hakjuoh.protege_mcp.core.qc.ProfileQcService;

/**
 * Deterministic planners for copying, moving, deleting axioms across ontologies and merging
 * ontologies.
 */
final class OntologyTransferMergeRefactorer {

    private OntologyTransferMergeRefactorer() {
    }

    static Set<AxiomType<?>> resolveAxiomTypes(Collection<String> rawTypes) {
        if (rawTypes == null || rawTypes.isEmpty()) {
            return Set.of();
        }
        Set<AxiomType<?>> result = new LinkedHashSet<>();
        for (String raw : rawTypes) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String norm = raw.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
            switch (norm) {
                case "logical" -> result.addAll(AxiomType.AXIOM_TYPES.stream()
                        .filter(AxiomType::isLogical).toList());
                case "tbox" -> result.addAll(AxiomType.TBoxAxiomTypes);
                case "abox" -> result.addAll(AxiomType.ABoxAxiomTypes);
                case "rbox" -> result.addAll(AxiomType.RBoxAxiomTypes);
                case "annotations", "annotation" -> {
                    result.add(AxiomType.ANNOTATION_ASSERTION);
                    result.add(AxiomType.SUB_ANNOTATION_PROPERTY_OF);
                    result.add(AxiomType.ANNOTATION_PROPERTY_DOMAIN);
                    result.add(AxiomType.ANNOTATION_PROPERTY_RANGE);
                }
                default -> {
                    AxiomType<?> matched = null;
                    for (AxiomType<?> t : AxiomType.AXIOM_TYPES) {
                        String candidate = t.getName().toLowerCase(Locale.ROOT)
                                .replace("_", "").replace("-", "");
                        if (candidate.equals(norm)) {
                            matched = t;
                            break;
                        }
                    }
                    if (matched == null) {
                        throw new IllegalArgumentException("Unknown axiom_type filter '" + raw + "'.");
                    }
                    result.add(matched);
                }
            }
        }
        return Collections.unmodifiableSet(result);
    }

    static Profiles resolveProfile(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT).replace("-", "_")) {
            case "OWL2_EL", "EL" -> Profiles.OWL2_EL;
            case "OWL2_QL", "QL" -> Profiles.OWL2_QL;
            case "OWL2_RL", "RL" -> Profiles.OWL2_RL;
            case "OWL2_DL", "DL" -> Profiles.OWL2_DL;
            default -> throw new IllegalArgumentException("Unknown profile_violations '" + raw
                    + "'. Use OWL2_EL, OWL2_QL, OWL2_RL, or OWL2_DL.");
        };
    }

    static TransferResult planTransferAxioms(
            TransferAction action,
            List<OWLOntology> sources,
            OWLOntology targetOrNull,
            TransferFilter filter) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(sources, "sources");
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("Provide at least one source ontology.");
        }
        boolean hasFilter = filter != null && (
                (filter.axiomTypes() != null && !filter.axiomTypes().isEmpty())
                        || (filter.referencedEntities() != null && !filter.referencedEntities().isEmpty())
                        || (filter.definedEntities() != null && !filter.definedEntities().isEmpty())
                        || filter.profileViolations() != null
                        || filter.includeAll());
        if (!hasFilter) {
            throw new IllegalArgumentException("Specify at least one filter (axiom_types,"
                    + " referenced_entities, defined_entities, or profile_violations), or set"
                    + " include_all=true explicitly.");
        }

        List<OWLOntologyChange> changes = new ArrayList<>();
        Set<OWLAxiom> addedToTarget = new LinkedHashSet<>();
        int matchedCount = 0;
        List<String> sourceLabels = new ArrayList<>();

        for (OWLOntology src : sources) {
            sourceLabels.add(OntologyRefactorSupport.ontologyLabel(src));
            Set<OWLAxiom> profileViolatingAxioms = null;
            if (filter.profileViolations() != null) {
                profileViolatingAxioms = ProfileQcService.ownedViolatingAxioms(src, filter.profileViolations());
            }
            for (OWLAxiom ax : OntologyRefactorSupport.sortedAxioms(src.getAxioms())) {
                if (!matchesTransferFilter(ax, filter, profileViolatingAxioms)) {
                    continue;
                }
                matchedCount++;
                if (action == TransferAction.DELETE) {
                    changes.add(new RemoveAxiom(src, ax));
                } else {
                    if (targetOrNull != null && src.equals(targetOrNull)) {
                        continue;
                    }
                    if (action == TransferAction.MOVE) {
                        changes.add(new RemoveAxiom(src, ax));
                    }
                    if ((targetOrNull == null || !targetOrNull.containsAxiom(ax))
                            && addedToTarget.add(ax)) {
                        changes.add(new AddAxiom(targetOrNull != null ? targetOrNull : src, ax));
                    }
                }
            }
        }

        OntologyRefactorSupport.AxiomChangeCounts counts = OntologyRefactorSupport.countAxiomChanges(changes);
        return new TransferResult(List.copyOf(changes), matchedCount, counts.removed(), counts.added(),
                List.copyOf(sourceLabels));
    }

    static MergeResult planMergeOntologies(
            OWLDataFactory df,
            List<OWLOntology> sources,
            OWLOntology targetOrNull,
            boolean copyAnnotations,
            boolean copyImports,
            boolean removeMergedImports) {
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(sources, "sources");
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("Provide at least one source ontology in 'source_ontologies'.");
        }

        Set<IRI> mergedIris = new LinkedHashSet<>();
        for (OWLOntology src : sources) {
            if (src.getOntologyID().getOntologyIRI().isPresent()) {
                mergedIris.add(src.getOntologyID().getOntologyIRI().get());
            }
            if (src.getOntologyID().getVersionIRI().isPresent()) {
                mergedIris.add(src.getOntologyID().getVersionIRI().get());
            }
        }
        if (targetOrNull != null) {
            if (targetOrNull.getOntologyID().getOntologyIRI().isPresent()) {
                mergedIris.add(targetOrNull.getOntologyID().getOntologyIRI().get());
            }
            if (targetOrNull.getOntologyID().getVersionIRI().isPresent()) {
                mergedIris.add(targetOrNull.getOntologyID().getVersionIRI().get());
            }
        }

        OWLOntology placeholderTarget = targetOrNull != null ? targetOrNull : sources.get(0);
        List<OWLOntologyChange> changes = new ArrayList<>();
        Set<OWLAxiom> addedAxioms = new LinkedHashSet<>();
        Set<OWLAnnotation> addedAnnotations = new LinkedHashSet<>();
        Set<OWLImportsDeclaration> addedImports = new LinkedHashSet<>();
        List<String> sourceLabels = new ArrayList<>();

        for (OWLOntology src : sources) {
            sourceLabels.add(OntologyRefactorSupport.ontologyLabel(src));
            if (src.equals(targetOrNull)) {
                continue;
            }
            for (OWLAxiom ax : OntologyRefactorSupport.sortedAxioms(src.getAxioms())) {
                if ((targetOrNull == null || !targetOrNull.containsAxiom(ax)) && addedAxioms.add(ax)) {
                    changes.add(new AddAxiom(placeholderTarget, ax));
                }
            }
            if (copyAnnotations) {
                for (OWLAnnotation ann : src.getAnnotations()) {
                    if ((targetOrNull == null || !targetOrNull.getAnnotations().contains(ann))
                            && addedAnnotations.add(ann)) {
                        changes.add(new AddOntologyAnnotation(placeholderTarget, ann));
                    }
                }
            }
            if (copyImports) {
                for (OWLImportsDeclaration decl : src.getImportsDeclarations()) {
                    if (!mergedIris.contains(decl.getIRI())
                            && (targetOrNull == null || !targetOrNull.getImportsDeclarations().contains(decl))
                            && addedImports.add(decl)) {
                        changes.add(new AddImport(placeholderTarget, decl));
                    }
                }
            }
        }

        int importsRemoved = 0;
        if (targetOrNull != null && removeMergedImports) {
            for (OWLImportsDeclaration decl : new ArrayList<>(targetOrNull.getImportsDeclarations())) {
                if (mergedIris.contains(decl.getIRI())) {
                    changes.add(new RemoveImport(targetOrNull, decl));
                    importsRemoved++;
                }
            }
        }

        return new MergeResult(
                List.copyOf(changes),
                addedAxioms.size(),
                addedAnnotations.size(),
                addedImports.size(),
                importsRemoved,
                List.copyOf(sourceLabels));
    }

    private static boolean matchesTransferFilter(
            OWLAxiom ax, TransferFilter filter, Set<OWLAxiom> profileViolatingAxioms) {
        if (filter.axiomTypes() != null && !filter.axiomTypes().isEmpty()
                && !filter.axiomTypes().contains(ax.getAxiomType())) {
            return false;
        }
        if (profileViolatingAxioms != null && !profileViolatingAxioms.contains(ax)) {
            return false;
        }
        if (filter.referencedEntities() != null && !filter.referencedEntities().isEmpty()
                && !OntologyRefactorSupport.matchesEntityFilter(ax, filter.referencedEntities())) {
            return false;
        }
        if (filter.definedEntities() != null && !filter.definedEntities().isEmpty()
                && !matchesDefinedEntityFilter(ax, filter.definedEntities())) {
            return false;
        }
        return true;
    }

    private static boolean matchesDefinedEntityFilter(OWLAxiom ax, Set<IRI> defined) {
        if (ax instanceof OWLDeclarationAxiom decl) {
            return defined.contains(decl.getEntity().getIRI());
        }
        if (ax instanceof OWLSubClassOfAxiom sub) {
            return !sub.getSubClass().isAnonymous()
                    && defined.contains(sub.getSubClass().asOWLClass().getIRI());
        }
        if (ax instanceof OWLEquivalentClassesAxiom eq) {
            for (OWLClassExpression ce : eq.getClassExpressions()) {
                if (!ce.isAnonymous() && defined.contains(ce.asOWLClass().getIRI())) {
                    return true;
                }
            }
            return false;
        }
        if (ax instanceof OWLDisjointClassesAxiom disj) {
            for (OWLClassExpression ce : disj.getClassExpressions()) {
                if (!ce.isAnonymous() && defined.contains(ce.asOWLClass().getIRI())) {
                    return true;
                }
            }
            return false;
        }
        if (ax instanceof OWLDisjointUnionAxiom du) {
            return defined.contains(du.getOWLClass().getIRI());
        }
        if (ax instanceof OWLClassAssertionAxiom ca) {
            return ca.getIndividual().isNamed()
                    && defined.contains(ca.getIndividual().asOWLNamedIndividual().getIRI());
        }
        if (ax instanceof OWLObjectPropertyAssertionAxiom opa) {
            return opa.getSubject().isNamed()
                    && defined.contains(opa.getSubject().asOWLNamedIndividual().getIRI());
        }
        if (ax instanceof OWLDataPropertyAssertionAxiom dpa) {
            return dpa.getSubject().isNamed()
                    && defined.contains(dpa.getSubject().asOWLNamedIndividual().getIRI());
        }
        if (ax instanceof OWLNegativeObjectPropertyAssertionAxiom nopa) {
            return nopa.getSubject().isNamed()
                    && defined.contains(nopa.getSubject().asOWLNamedIndividual().getIRI());
        }
        if (ax instanceof OWLNegativeDataPropertyAssertionAxiom ndpa) {
            return ndpa.getSubject().isNamed()
                    && defined.contains(ndpa.getSubject().asOWLNamedIndividual().getIRI());
        }
        if (ax instanceof OWLAnnotationAssertionAxiom ann) {
            return ann.getSubject() instanceof IRI s && defined.contains(s);
        }
        if (ax instanceof OWLSubObjectPropertyOfAxiom sp) {
            return !sp.getSubProperty().isAnonymous()
                    && defined.contains(sp.getSubProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLSubDataPropertyOfAxiom sdp) {
            return !sdp.getSubProperty().isAnonymous()
                    && defined.contains(sdp.getSubProperty().asOWLDataProperty().getIRI());
        }
        if (ax instanceof OWLSubPropertyChainOfAxiom spc) {
            return !spc.getSuperProperty().isAnonymous()
                    && defined.contains(spc.getSuperProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLObjectPropertyDomainAxiom d) {
            return !d.getProperty().isAnonymous()
                    && defined.contains(d.getProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLObjectPropertyRangeAxiom r) {
            return !r.getProperty().isAnonymous()
                    && defined.contains(r.getProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLDataPropertyDomainAxiom d) {
            return !d.getProperty().isAnonymous()
                    && defined.contains(d.getProperty().asOWLDataProperty().getIRI());
        }
        if (ax instanceof OWLDataPropertyRangeAxiom r) {
            return !r.getProperty().isAnonymous()
                    && defined.contains(r.getProperty().asOWLDataProperty().getIRI());
        }
        if (ax instanceof OWLEquivalentObjectPropertiesAxiom eq) {
            return eq.getProperties().stream().anyMatch(
                    p -> !p.isAnonymous() && defined.contains(p.asOWLObjectProperty().getIRI()));
        }
        if (ax instanceof OWLEquivalentDataPropertiesAxiom eq) {
            return eq.getProperties().stream().anyMatch(
                    p -> !p.isAnonymous() && defined.contains(p.asOWLDataProperty().getIRI()));
        }
        if (ax instanceof OWLDisjointObjectPropertiesAxiom dj) {
            return dj.getProperties().stream().anyMatch(
                    p -> !p.isAnonymous() && defined.contains(p.asOWLObjectProperty().getIRI()));
        }
        if (ax instanceof OWLDisjointDataPropertiesAxiom dj) {
            return dj.getProperties().stream().anyMatch(
                    p -> !p.isAnonymous() && defined.contains(p.asOWLDataProperty().getIRI()));
        }
        if (ax instanceof OWLInverseObjectPropertiesAxiom inv) {
            return (!inv.getFirstProperty().isAnonymous()
                    && defined.contains(inv.getFirstProperty().asOWLObjectProperty().getIRI()))
                    || (!inv.getSecondProperty().isAnonymous()
                    && defined.contains(inv.getSecondProperty().asOWLObjectProperty().getIRI()));
        }
        if (ax instanceof OWLFunctionalObjectPropertyAxiom f) {
            return !f.getProperty().isAnonymous()
                    && defined.contains(f.getProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLInverseFunctionalObjectPropertyAxiom f) {
            return !f.getProperty().isAnonymous()
                    && defined.contains(f.getProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLTransitiveObjectPropertyAxiom f) {
            return !f.getProperty().isAnonymous()
                    && defined.contains(f.getProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLSymmetricObjectPropertyAxiom f) {
            return !f.getProperty().isAnonymous()
                    && defined.contains(f.getProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLAsymmetricObjectPropertyAxiom f) {
            return !f.getProperty().isAnonymous()
                    && defined.contains(f.getProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLReflexiveObjectPropertyAxiom f) {
            return !f.getProperty().isAnonymous()
                    && defined.contains(f.getProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLIrreflexiveObjectPropertyAxiom f) {
            return !f.getProperty().isAnonymous()
                    && defined.contains(f.getProperty().asOWLObjectProperty().getIRI());
        }
        if (ax instanceof OWLFunctionalDataPropertyAxiom f) {
            return !f.getProperty().isAnonymous()
                    && defined.contains(f.getProperty().asOWLDataProperty().getIRI());
        }
        return false;
    }
}
