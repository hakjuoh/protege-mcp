package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLAsymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLDatatypeDefinitionAxiom;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.OWLDifferentIndividualsAxiom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointDataPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentDataPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalDataPropertyAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLHasKeyAxiom;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLInverseFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLIrreflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNegativeDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLNegativeObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLReflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLSameIndividualAxiom;
import org.semanticweb.owlapi.model.OWLSubAnnotationPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubPropertyChainOfAxiom;
import org.semanticweb.owlapi.model.OWLSymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLTransitiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.RemoveImport;
import org.semanticweb.owlapi.profiles.Profiles;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.ClassExpressionKind;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.MergeResult;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.TransferAction;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.TransferFilter;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService.TransferOptions;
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
                case "annotationpropertyrange" -> result.add(AxiomType.ANNOTATION_PROPERTY_RANGE);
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
            OWLDataFactory dfOrNull,
            TransferAction action,
            List<OWLOntology> sources,
            OWLOntology targetOrNull,
            TransferFilter filter,
            TransferOptions optionsOrNull) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(sources, "sources");
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("Provide at least one source ontology.");
        }
        TransferOptions options = optionsOrNull == null ? TransferOptions.DEFAULT : optionsOrNull;
        if (action == TransferAction.DELETE) {
            if (options.stripAxiomAnnotations()) {
                throw new IllegalArgumentException(
                        "'strip_axiom_annotations' applies to copy or move actions, not delete.");
            }
            if (options.includeDeclarations()) {
                throw new IllegalArgumentException(
                        "'include_declarations' applies to copy or move actions, not delete.");
            }
            if (options.includeAllSourceDeclarations()) {
                throw new IllegalArgumentException(
                        "'include_all_source_declarations' applies to copy or move actions, not delete.");
            }
            if (options.copyOntologyAnnotations()) {
                throw new IllegalArgumentException(
                        "'copy_ontology_annotations' applies to copy or move actions, not delete.");
            }
            if (options.copyImports()) {
                throw new IllegalArgumentException(
                        "'copy_imports' applies to copy or move actions, not delete.");
            }
        }
        List<TransferFilter> unionClauses = (filter != null && filter.filters() != null)
                ? filter.filters() : List.of();
        boolean hasDirect = hasDirectCriteria(filter);
        if (!unionClauses.isEmpty()) {
            if (hasDirect) {
                throw new IllegalArgumentException(
                        "'filters' cannot be combined with top-level filter criteria; place all"
                                + " criteria inside 'filters' clauses.");
            }
            if (filter.includeAll()) {
                throw new IllegalArgumentException(
                        "'filters' cannot be combined with 'include_all'.");
            }
            for (int i = 0; i < unionClauses.size(); i++) {
                TransferFilter clause = unionClauses.get(i);
                if (clause == null) {
                    throw new IllegalArgumentException("filters[" + i + "] must not be null.");
                }
                if (clause.includeAll() || clause.invert() || !clause.filters().isEmpty()) {
                    throw new IllegalArgumentException(
                            "filters[" + i + "] must contain only direct filter criteria (no"
                                    + " include_all, invert, or nested filters).");
                }
                if (!hasDirectCriteria(clause)) {
                    throw new IllegalArgumentException(
                            "filters[" + i + "] must specify at least one filter criterion.");
                }
            }
        }
        boolean hasSpecificFilter = hasDirect || !unionClauses.isEmpty();
        if (filter != null && filter.invert()) {
            if (filter.includeAll()) {
                throw new IllegalArgumentException("'invert' cannot be combined with 'include_all'.");
            }
            if (!hasSpecificFilter) {
                throw new IllegalArgumentException("'invert' requires at least one filter criterion.");
            }
        }
        if (!hasSpecificFilter && (filter == null || !filter.includeAll())) {
            throw new IllegalArgumentException("Specify at least one filter (axiom_types,"
                    + " exclude_axiom_types, referenced_entities, defined_entities,"
                    + " annotation_properties, exclude_annotation_properties, annotation_lang,"
                    + " class_expression_kind, subject_entity_types, profile_violations, or"
                    + " filters), or set include_all=true explicitly.");
        }

        OWLDataFactory df = dfOrNull != null
                ? dfOrNull
                : sources.get(0).getOWLOntologyManager().getOWLDataFactory();

        Map<IRI, Set<OWLEntity>> sourceEntityIndex = needsSourceEntityIndex(filter, options)
                ? buildSourceEntityIndex(sources)
                : Map.of();

        OWLOntology placeholderTarget = targetOrNull != null ? targetOrNull : sources.get(0);
        List<OWLOntologyChange> changes = new ArrayList<>();
        Set<OWLAxiom> addedToTarget = new LinkedHashSet<>();
        Set<OWLEntity> declaredInTarget = new LinkedHashSet<>();
        if (targetOrNull != null) {
            for (OWLDeclarationAxiom decl : targetOrNull.getAxioms(AxiomType.DECLARATION)) {
                declaredInTarget.add(decl.getEntity());
            }
        }
        Set<OWLEntity> entitiesNeedingDeclarations = new LinkedHashSet<>();
        int matchedCount = 0;
        int axiomAnnotationsStripped = 0;
        List<String> sourceLabels = new ArrayList<>();
        Set<Profiles> requiredProfiles = collectProfiles(filter);

        for (OWLOntology src : sources) {
            sourceLabels.add(OntologyRefactorSupport.ontologyLabel(src));
            Map<Profiles, Set<OWLAxiom>> violationsByProfile = requiredProfiles.isEmpty()
                    ? Map.of() : new LinkedHashMap<>();
            for (Profiles profile : requiredProfiles) {
                violationsByProfile.put(profile, ProfileQcService.ownedViolatingAxioms(src, profile));
            }
            if (action != TransferAction.DELETE && options.includeAllSourceDeclarations()
                    && (targetOrNull == null || !src.equals(targetOrNull))) {
                for (OWLDeclarationAxiom decl : src.getAxioms(AxiomType.DECLARATION)) {
                    if (!decl.getEntity().isBuiltIn()) {
                        entitiesNeedingDeclarations.add(decl.getEntity());
                    }
                }
            }
            for (OWLAxiom ax : OntologyRefactorSupport.sortedAxioms(src.getAxioms())) {
                if (!matchesTransferFilter(ax, filter, violationsByProfile, sourceEntityIndex)) {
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
                    OWLAxiom toAdd = ax;
                    if (options.stripAxiomAnnotations() && !ax.getAnnotations().isEmpty()) {
                        toAdd = ax.getAxiomWithoutAnnotations();
                        axiomAnnotationsStripped++;
                    }
                    if ((targetOrNull == null || !targetOrNull.containsAxiom(toAdd))
                            && addedToTarget.add(toAdd)) {
                        changes.add(new AddAxiom(placeholderTarget, toAdd));
                        if (toAdd instanceof OWLDeclarationAxiom decl) {
                            declaredInTarget.add(decl.getEntity());
                        }
                    }
                    if (options.includeDeclarations()) {
                        collectEntitiesForDeclaration(toAdd, sourceEntityIndex, entitiesNeedingDeclarations);
                    }
                }
            }
        }

        int declarationsAdded = 0;
        if (action != TransferAction.DELETE
                && (options.includeDeclarations() || options.includeAllSourceDeclarations())) {
            List<OWLDeclarationAxiom> declAxioms = new ArrayList<>();
            for (OWLEntity entity : entitiesNeedingDeclarations) {
                if (!entity.isBuiltIn() && !declaredInTarget.contains(entity)) {
                    declAxioms.add(df.getOWLDeclarationAxiom(entity));
                }
            }
            for (OWLDeclarationAxiom decl : OntologyRefactorSupport.sortedAxioms(declAxioms)) {
                if ((targetOrNull == null || !targetOrNull.containsAxiom(decl))
                        && addedToTarget.add(decl)) {
                    changes.add(new AddAxiom(placeholderTarget, decl));
                    declaredInTarget.add(decl.getEntity());
                    declarationsAdded++;
                }
            }
        }

        int annotationsAdded = 0;
        int importsAdded = 0;
        if (action != TransferAction.DELETE
                && (options.copyOntologyAnnotations() || options.copyImports())) {
            Set<IRI> targetIris = new LinkedHashSet<>();
            if (targetOrNull != null) {
                if (targetOrNull.getOntologyID().getOntologyIRI().isPresent()) {
                    targetIris.add(targetOrNull.getOntologyID().getOntologyIRI().get());
                }
                if (targetOrNull.getOntologyID().getVersionIRI().isPresent()) {
                    targetIris.add(targetOrNull.getOntologyID().getVersionIRI().get());
                }
            }
            Set<OWLAnnotation> addedOntologyAnns = new LinkedHashSet<>();
            Set<OWLImportsDeclaration> addedImports = new LinkedHashSet<>();
            for (OWLOntology src : sources) {
                if (targetOrNull != null && src.equals(targetOrNull)) {
                    continue;
                }
                if (options.copyOntologyAnnotations()) {
                    List<OWLAnnotation> sortedAnns = new ArrayList<>(src.getAnnotations());
                    sortedAnns.sort(Comparator.comparing(Object::toString));
                    for (OWLAnnotation ann : sortedAnns) {
                        if ((targetOrNull == null || !targetOrNull.getAnnotations().contains(ann))
                                && addedOntologyAnns.add(ann)) {
                            changes.add(new AddOntologyAnnotation(placeholderTarget, ann));
                            annotationsAdded++;
                        }
                    }
                }
                if (options.copyImports()) {
                    List<OWLImportsDeclaration> sortedImports = new ArrayList<>(src.getImportsDeclarations());
                    sortedImports.sort(Comparator.comparing(d -> d.getIRI().toString()));
                    for (OWLImportsDeclaration imp : sortedImports) {
                        if (!targetIris.contains(imp.getIRI())
                                && (targetOrNull == null || !targetOrNull.getImportsDeclarations().contains(imp))
                                && addedImports.add(imp)) {
                            changes.add(new AddImport(placeholderTarget, imp));
                            importsAdded++;
                        }
                    }
                }
            }
        }

        OntologyRefactorSupport.AxiomChangeCounts counts = OntologyRefactorSupport.countAxiomChanges(changes);
        return new TransferResult(
                List.copyOf(changes),
                matchedCount,
                counts.removed(),
                counts.added(),
                declarationsAdded,
                axiomAnnotationsStripped,
                annotationsAdded,
                importsAdded,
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

    private static boolean hasDirectCriteria(TransferFilter filter) {
        if (filter == null) {
            return false;
        }
        boolean hasClassExprKind = filter.classExpressionKind() != null
                && filter.classExpressionKind() != ClassExpressionKind.ANY;
        return (filter.axiomTypes() != null && !filter.axiomTypes().isEmpty())
                || (filter.excludeAxiomTypes() != null && !filter.excludeAxiomTypes().isEmpty())
                || (filter.referencedEntities() != null && !filter.referencedEntities().isEmpty())
                || (filter.definedEntities() != null && !filter.definedEntities().isEmpty())
                || (filter.annotationProperties() != null && !filter.annotationProperties().isEmpty())
                || (filter.excludeAnnotationProperties() != null && !filter.excludeAnnotationProperties().isEmpty())
                || filter.annotationLang() != null
                || hasClassExprKind
                || (filter.subjectEntityTypes() != null && !filter.subjectEntityTypes().isEmpty())
                || filter.profileViolations() != null;
    }

    private static Set<Profiles> collectProfiles(TransferFilter filter) {
        if (filter == null) {
            return Set.of();
        }
        Set<Profiles> profiles = new LinkedHashSet<>();
        if (filter.profileViolations() != null) {
            profiles.add(filter.profileViolations());
        }
        for (TransferFilter clause : filter.filters()) {
            if (clause != null && clause.profileViolations() != null) {
                profiles.add(clause.profileViolations());
            }
        }
        return profiles;
    }

    private static boolean needsSourceEntityIndex(TransferFilter filter, TransferOptions options) {
        if (options.includeDeclarations()) {
            return true;
        }
        if (filter == null) {
            return false;
        }
        if (filter.subjectEntityTypes() != null && !filter.subjectEntityTypes().isEmpty()) {
            return true;
        }
        for (TransferFilter clause : filter.filters()) {
            if (clause != null && clause.subjectEntityTypes() != null
                    && !clause.subjectEntityTypes().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static Map<IRI, Set<OWLEntity>> buildSourceEntityIndex(List<OWLOntology> sources) {
        Map<IRI, Set<OWLEntity>> index = new LinkedHashMap<>();
        Set<OWLOntology> visited = new LinkedHashSet<>();
        for (OWLOntology src : sources) {
            for (OWLOntology ont : src.getImportsClosure()) {
                if (!visited.add(ont)) {
                    continue;
                }
                for (OWLEntity e : ont.getSignature()) {
                    index.computeIfAbsent(e.getIRI(), k -> new LinkedHashSet<>()).add(e);
                }
            }
        }
        return index;
    }

    private static void collectEntitiesForDeclaration(
            OWLAxiom ax,
            Map<IRI, Set<OWLEntity>> sourceEntityIndex,
            Set<OWLEntity> out) {
        for (OWLEntity e : ax.getSignature()) {
            if (!e.isBuiltIn()) {
                out.add(e);
            }
        }
        if (ax instanceof OWLAnnotationAssertionAxiom ann) {
            if (ann.getSubject() instanceof IRI subj) {
                Set<OWLEntity> subjectEntities = sourceEntityIndex.get(subj);
                if (subjectEntities != null) {
                    for (OWLEntity e : subjectEntities) {
                        if (!e.isBuiltIn()) {
                            out.add(e);
                        }
                    }
                }
            }
            if (ann.getValue() instanceof IRI val) {
                Set<OWLEntity> valueEntities = sourceEntityIndex.get(val);
                if (valueEntities != null) {
                    for (OWLEntity e : valueEntities) {
                        if (!e.isBuiltIn()) {
                            out.add(e);
                        }
                    }
                }
            }
        }
    }

    private static boolean matchesTransferFilter(
            OWLAxiom ax,
            TransferFilter filter,
            Map<Profiles, Set<OWLAxiom>> violationsByProfile,
            Map<IRI, Set<OWLEntity>> sourceEntityIndex) {
        boolean matched;
        if (filter != null && !filter.filters().isEmpty()) {
            matched = false;
            for (TransferFilter clause : filter.filters()) {
                Set<OWLAxiom> violations = clause.profileViolations() == null
                        ? null : violationsByProfile.get(clause.profileViolations());
                if (matchesCriteria(ax, clause, violations, sourceEntityIndex)) {
                    matched = true;
                    break;
                }
            }
        } else {
            Set<OWLAxiom> violations = (filter == null || filter.profileViolations() == null)
                    ? null : violationsByProfile.get(filter.profileViolations());
            matched = matchesCriteria(ax, filter, violations, sourceEntityIndex);
        }
        return filter != null && filter.invert() ? !matched : matched;
    }

    private static boolean matchesCriteria(
            OWLAxiom ax,
            TransferFilter filter,
            Set<OWLAxiom> profileViolatingAxioms,
            Map<IRI, Set<OWLEntity>> sourceEntityIndex) {
        if (filter.axiomTypes() != null && !filter.axiomTypes().isEmpty()
                && !filter.axiomTypes().contains(ax.getAxiomType())) {
            return false;
        }
        if (filter.excludeAxiomTypes() != null && !filter.excludeAxiomTypes().isEmpty()
                && filter.excludeAxiomTypes().contains(ax.getAxiomType())) {
            return false;
        }
        if (profileViolatingAxioms != null && !profileViolatingAxioms.contains(ax)) {
            return false;
        }
        if (filter.annotationProperties() != null && !filter.annotationProperties().isEmpty()) {
            if (!(ax instanceof OWLAnnotationAssertionAxiom ann)
                    || !filter.annotationProperties().contains(ann.getProperty().getIRI())) {
                return false;
            }
        }
        if (filter.excludeAnnotationProperties() != null && !filter.excludeAnnotationProperties().isEmpty()) {
            if (ax instanceof OWLAnnotationAssertionAxiom ann
                    && filter.excludeAnnotationProperties().contains(ann.getProperty().getIRI())) {
                return false;
            }
        }
        if (filter.annotationLang() != null && !matchesAnnotationLang(ax, filter.annotationLang())) {
            return false;
        }
        if (filter.classExpressionKind() != null
                && filter.classExpressionKind() != ClassExpressionKind.ANY
                && !matchesClassExpressionKind(ax, filter.classExpressionKind())) {
            return false;
        }
        if (filter.subjectEntityTypes() != null && !filter.subjectEntityTypes().isEmpty()
                && !matchesSubjectEntityTypes(ax, filter.subjectEntityTypes(), sourceEntityIndex)) {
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

    private static boolean matchesAnnotationLang(OWLAxiom ax, String langFilter) {
        if (!(ax instanceof OWLAnnotationAssertionAxiom ann)) {
            return false;
        }
        if (!(ann.getValue() instanceof OWLLiteral lit)) {
            return false;
        }
        String trimmed = langFilter.trim();
        if (trimmed.isEmpty() || "none".equalsIgnoreCase(trimmed)) {
            return !lit.hasLang();
        }
        return lit.hasLang() && lit.getLang().equalsIgnoreCase(trimmed);
    }

    private static boolean matchesClassExpressionKind(OWLAxiom ax, ClassExpressionKind kind) {
        boolean hasClassExpressions = false;
        boolean hasAnonymous = false;
        boolean isGci = false;

        if (ax instanceof OWLSubClassOfAxiom sub) {
            hasClassExpressions = true;
            hasAnonymous = sub.getSubClass().isAnonymous() || sub.getSuperClass().isAnonymous();
            isGci = sub.isGCI();
        } else if (ax instanceof OWLEquivalentClassesAxiom eq) {
            hasClassExpressions = true;
            hasAnonymous = eq.getClassExpressions().stream().anyMatch(OWLClassExpression::isAnonymous);
        } else if (ax instanceof OWLDisjointClassesAxiom disj) {
            hasClassExpressions = true;
            hasAnonymous = disj.getClassExpressions().stream().anyMatch(OWLClassExpression::isAnonymous);
        } else if (ax instanceof OWLDisjointUnionAxiom du) {
            hasClassExpressions = true;
            hasAnonymous = du.getClassExpressions().stream().anyMatch(OWLClassExpression::isAnonymous);
        } else if (ax instanceof OWLObjectPropertyDomainAxiom dom) {
            hasClassExpressions = true;
            hasAnonymous = dom.getDomain().isAnonymous();
        } else if (ax instanceof OWLObjectPropertyRangeAxiom rng) {
            hasClassExpressions = true;
            hasAnonymous = rng.getRange().isAnonymous();
        } else if (ax instanceof OWLDataPropertyDomainAxiom dom) {
            hasClassExpressions = true;
            hasAnonymous = dom.getDomain().isAnonymous();
        } else if (ax instanceof OWLClassAssertionAxiom ca) {
            hasClassExpressions = true;
            hasAnonymous = ca.getClassExpression().isAnonymous();
        } else if (ax instanceof OWLHasKeyAxiom hk) {
            hasClassExpressions = true;
            hasAnonymous = hk.getClassExpression().isAnonymous();
        }

        return switch (kind) {
            case ANY -> true;
            case NAMED_ONLY -> hasClassExpressions && !hasAnonymous;
            case ANONYMOUS_ONLY -> hasClassExpressions && hasAnonymous;
            case GCI_ONLY -> isGci;
            case NO_ANONYMOUS -> !hasAnonymous;
        };
    }

    private static boolean matchesSubjectEntityTypes(
            OWLAxiom ax,
            Set<EntityType<?>> allowed,
            Map<IRI, Set<OWLEntity>> sourceEntityIndex) {
        if (ax instanceof OWLDeclarationAxiom decl) {
            return allowed.contains(decl.getEntity().getEntityType());
        }
        if (ax instanceof OWLAnnotationAssertionAxiom ann) {
            if (ann.getSubject() instanceof IRI subj) {
                Set<OWLEntity> entities = sourceEntityIndex.get(subj);
                if (entities != null) {
                    for (OWLEntity e : entities) {
                        if (allowed.contains(e.getEntityType())) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
        if (ax instanceof OWLSubClassOfAxiom
                || ax instanceof OWLEquivalentClassesAxiom
                || ax instanceof OWLDisjointClassesAxiom
                || ax instanceof OWLDisjointUnionAxiom
                || ax instanceof OWLHasKeyAxiom) {
            return allowed.contains(EntityType.CLASS);
        }
        if (ax instanceof OWLSubObjectPropertyOfAxiom
                || ax instanceof OWLSubPropertyChainOfAxiom
                || ax instanceof OWLObjectPropertyDomainAxiom
                || ax instanceof OWLObjectPropertyRangeAxiom
                || ax instanceof OWLEquivalentObjectPropertiesAxiom
                || ax instanceof OWLDisjointObjectPropertiesAxiom
                || ax instanceof OWLInverseObjectPropertiesAxiom
                || ax instanceof OWLFunctionalObjectPropertyAxiom
                || ax instanceof OWLInverseFunctionalObjectPropertyAxiom
                || ax instanceof OWLTransitiveObjectPropertyAxiom
                || ax instanceof OWLSymmetricObjectPropertyAxiom
                || ax instanceof OWLAsymmetricObjectPropertyAxiom
                || ax instanceof OWLReflexiveObjectPropertyAxiom
                || ax instanceof OWLIrreflexiveObjectPropertyAxiom) {
            return allowed.contains(EntityType.OBJECT_PROPERTY);
        }
        if (ax instanceof OWLSubDataPropertyOfAxiom
                || ax instanceof OWLDataPropertyDomainAxiom
                || ax instanceof OWLDataPropertyRangeAxiom
                || ax instanceof OWLEquivalentDataPropertiesAxiom
                || ax instanceof OWLDisjointDataPropertiesAxiom
                || ax instanceof OWLFunctionalDataPropertyAxiom) {
            return allowed.contains(EntityType.DATA_PROPERTY);
        }
        if (ax instanceof OWLSubAnnotationPropertyOfAxiom
                || ax instanceof OWLAnnotationPropertyDomainAxiom
                || ax instanceof OWLAnnotationPropertyRangeAxiom) {
            return allowed.contains(EntityType.ANNOTATION_PROPERTY);
        }
        if (ax instanceof OWLClassAssertionAxiom
                || ax instanceof OWLObjectPropertyAssertionAxiom
                || ax instanceof OWLDataPropertyAssertionAxiom
                || ax instanceof OWLNegativeObjectPropertyAssertionAxiom
                || ax instanceof OWLNegativeDataPropertyAssertionAxiom
                || ax instanceof OWLSameIndividualAxiom
                || ax instanceof OWLDifferentIndividualsAxiom) {
            return allowed.contains(EntityType.NAMED_INDIVIDUAL);
        }
        if (ax instanceof OWLDatatypeDefinitionAxiom) {
            return allowed.contains(EntityType.DATATYPE);
        }
        return false;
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
        if (ax instanceof OWLHasKeyAxiom hk) {
            return !hk.getClassExpression().isAnonymous()
                    && defined.contains(hk.getClassExpression().asOWLClass().getIRI());
        }
        if (ax instanceof OWLDatatypeDefinitionAxiom dt) {
            return defined.contains(dt.getDatatype().getIRI());
        }
        if (ax instanceof OWLSameIndividualAxiom si) {
            for (OWLIndividual ind : si.getIndividuals()) {
                if (ind.isNamed() && defined.contains(ind.asOWLNamedIndividual().getIRI())) {
                    return true;
                }
            }
            return false;
        }
        if (ax instanceof OWLDifferentIndividualsAxiom di) {
            for (OWLIndividual ind : di.getIndividuals()) {
                if (ind.isNamed() && defined.contains(ind.asOWLNamedIndividual().getIRI())) {
                    return true;
                }
            }
            return false;
        }
        if (ax instanceof OWLSubAnnotationPropertyOfAxiom sap) {
            return defined.contains(sap.getSubProperty().getIRI());
        }
        if (ax instanceof OWLAnnotationPropertyDomainAxiom apd) {
            return defined.contains(apd.getProperty().getIRI());
        }
        if (ax instanceof OWLAnnotationPropertyRangeAxiom apr) {
            return defined.contains(apr.getProperty().getIRI());
        }
        return false;
    }
}
