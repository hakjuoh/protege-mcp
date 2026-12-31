package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.profiles.Profiles;

/**
 * Pure OWLAPI deterministic refactoring engine backing Protégé Refactor-menu parity.
 *
 * <p>All methods produce deterministic {@link OWLOntologyChange} lists without mutating live
 * ontologies directly, so callers can preview, preflight, and commit them atomically.
 */
public final class OntologyRefactorService {

    private OntologyRefactorService() {
    }

    public enum MatchTarget {
        IRI, LOCAL_NAME
    }

    public enum IdGenerator {
        SEQUENTIAL, UUID
    }

    public enum WordSeparator {
        SPACE, RAW
    }

    public enum AxiomRefactorOperation {
        CONVERT_PUN_ASSERTIONS_TO_ANNOTATIONS("convert_pun_assertions_to_annotations"),
        COERCE_DATA_PROPERTY_VALUES("coerce_data_property_values"),
        SPLIT_SUBCLASS_AXIOMS("split_subclass_axioms"),
        AMALGAMATE_SUBCLASS_AXIOMS("amalgamate_subclass_axioms"),
        SPLIT_DISJOINT_CLASSES("split_disjoint_classes"),
        AMALGAMATE_DISJOINT_CLASSES("amalgamate_disjoint_classes"),
        CONVERT_MIN1_TO_SOME("convert_min1_to_some"),
        CONVERT_TO_PRIMITIVE("convert_to_primitive"),
        CONVERT_TO_DEFINED("convert_to_defined"),
        ADD_COVERING_AXIOM("add_covering_axiom"),
        REMOVE_DISJOINT_AXIOMS("remove_disjoint_axioms");

        private static final Map<String, AxiomRefactorOperation> BY_WIRE_NAME;
        private static final List<String> WIRE_NAMES;

        static {
            Map<String, AxiomRefactorOperation> byName = new LinkedHashMap<>();
            List<String> names = new ArrayList<>();
            for (AxiomRefactorOperation op : values()) {
                byName.put(op.wireName, op);
                names.add(op.wireName);
            }
            BY_WIRE_NAME = Collections.unmodifiableMap(byName);
            WIRE_NAMES = Collections.unmodifiableList(names);
        }

        private final String wireName;

        AxiomRefactorOperation(String wireName) {
            this.wireName = wireName;
        }

        @JsonValue
        public String wireName() {
            return wireName;
        }

        public static List<String> allWireNames() {
            return WIRE_NAMES;
        }

        @JsonCreator
        public static AxiomRefactorOperation parse(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("operation is required.");
            }
            AxiomRefactorOperation parsed = BY_WIRE_NAME.get(raw.trim().toLowerCase(Locale.ROOT));
            if (parsed == null) {
                throw new IllegalArgumentException("Unknown refactor operation '" + raw
                        + "'. Use " + String.join(", ", WIRE_NAMES) + ".");
            }
            return parsed;
        }
    }

    public enum TransferAction {
        COPY, MOVE, DELETE;

        public static TransferAction parse(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("action is required.");
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "copy" -> COPY;
                case "move" -> MOVE;
                case "delete" -> DELETE;
                default -> throw new IllegalArgumentException(
                        "Unknown transfer action '" + raw + "'. Use copy, move, or delete.");
            };
        }
    }

    public enum ClassExpressionKind {
        ANY("any"),
        NAMED_ONLY("named_only"),
        ANONYMOUS_ONLY("anonymous_only"),
        GCI_ONLY("gci_only"),
        NO_ANONYMOUS("no_anonymous");

        private final String wireName;

        ClassExpressionKind(String wireName) {
            this.wireName = wireName;
        }

        @JsonValue
        public String wireName() {
            return wireName;
        }

        @JsonCreator
        public static ClassExpressionKind parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return ANY;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT).replace("-", "_")) {
                case "any" -> ANY;
                case "named_only" -> NAMED_ONLY;
                case "anonymous_only" -> ANONYMOUS_ONLY;
                case "gci_only" -> GCI_ONLY;
                case "no_anonymous" -> NO_ANONYMOUS;
                default -> throw new IllegalArgumentException("Unknown class_expression_kind '" + raw
                        + "'. Use any, named_only, anonymous_only, gci_only, or no_anonymous.");
            };
        }
    }

    public record RenameMapping(String oldIri, String newIri, String label) {
    }

    public record RenameEntityResult(
            List<OWLOntologyChange> changes,
            boolean collision,
            List<String> affectedOntologies) {
    }

    public record BatchRenameResult(
            List<OWLOntologyChange> changes,
            List<RenameMapping> mappings,
            List<String> collisions,
            List<String> affectedOntologies,
            int skippedCount) {
    }

    public record ConvertIrisConfig(
            String idPrefix,
            String idPrefixToken,
            IdGenerator idGenerator,
            long idStart,
            int idDigits,
            OWLAnnotationProperty labelProperty,
            String lang,
            WordSeparator wordSeparator,
            boolean skipIfLabeled,
            boolean includeAlreadyOpaque,
            Set<EntityType<?>> entityTypes,
            String namespaceFilter,
            boolean addLabels) {

        public ConvertIrisConfig(
                String idPrefix,
                String idPrefixToken,
                IdGenerator idGenerator,
                long idStart,
                int idDigits,
                OWLAnnotationProperty labelProperty,
                String lang,
                WordSeparator wordSeparator,
                boolean skipIfLabeled,
                boolean includeAlreadyOpaque,
                Set<EntityType<?>> entityTypes,
                String namespaceFilter) {
            this(idPrefix, idPrefixToken, idGenerator, idStart, idDigits, labelProperty, lang,
                    wordSeparator, skipIfLabeled, includeAlreadyOpaque, entityTypes, namespaceFilter,
                    true);
        }
    }

    public record OntologyIdChangeResult(
            List<OWLOntologyChange> changes,
            int entityRenameCount,
            int updatedImportCount,
            List<RenameMapping> entityRenameSamples,
            List<String> affectedOntologies) {
    }

    public record AxiomRefactorResult(
            List<OWLOntologyChange> changes,
            int axiomsRemoved,
            int axiomsAdded,
            List<String> affectedOntologies,
            List<String> warnings) {
    }

    public record MigrateDeprecatedResult(
            List<OWLOntologyChange> changes,
            int migratedAxioms,
            List<String> affectedOntologies) {
    }

    public record AnnotationNormalizeConfig(
            Set<IRI> propertyFilter,
            Set<IRI> entityFilter,
            String langFilter,
            boolean trimWhitespace,
            boolean collapseWhitespace,
            String setLang,
            boolean overwriteLang,
            boolean stripLang,
            OWLAnnotationProperty fromProperty,
            OWLAnnotationProperty toProperty) {
    }

    public record AnnotationNormalizeResult(
            List<OWLOntologyChange> changes,
            int normalizedAxioms,
            int axiomsRemoved,
            int axiomsAdded,
            List<String> affectedOntologies,
            List<String> warnings) {
    }

    public record TransferFilter(
            Set<AxiomType<?>> axiomTypes,
            Set<AxiomType<?>> excludeAxiomTypes,
            Set<IRI> referencedEntities,
            Set<IRI> definedEntities,
            Set<IRI> annotationProperties,
            Set<IRI> excludeAnnotationProperties,
            String annotationLang,
            ClassExpressionKind classExpressionKind,
            Set<EntityType<?>> subjectEntityTypes,
            Profiles profileViolations,
            boolean includeAll,
            boolean invert,
            List<TransferFilter> filters) {

        public TransferFilter {
            filters = filters == null ? List.of() : List.copyOf(filters);
        }

        public TransferFilter(
                Set<AxiomType<?>> axiomTypes,
                Set<AxiomType<?>> excludeAxiomTypes,
                Set<IRI> referencedEntities,
                Set<IRI> definedEntities,
                Set<IRI> annotationProperties,
                Set<IRI> excludeAnnotationProperties,
                String annotationLang,
                ClassExpressionKind classExpressionKind,
                Set<EntityType<?>> subjectEntityTypes,
                Profiles profileViolations,
                boolean includeAll,
                boolean invert) {
            this(axiomTypes, excludeAxiomTypes, referencedEntities, definedEntities,
                    annotationProperties, excludeAnnotationProperties, annotationLang,
                    classExpressionKind, subjectEntityTypes, profileViolations,
                    includeAll, invert, List.of());
        }

        public TransferFilter(
                Set<AxiomType<?>> axiomTypes,
                Set<IRI> referencedEntities,
                Set<IRI> definedEntities,
                Profiles profileViolations,
                boolean includeAll) {
            this(axiomTypes, Set.of(), referencedEntities, definedEntities,
                    Set.of(), Set.of(), null, ClassExpressionKind.ANY, Set.of(),
                    profileViolations, includeAll, false, List.of());
        }

        public static TransferFilter union(List<TransferFilter> clauses, boolean invert) {
            return new TransferFilter(
                    Set.of(), Set.of(), Set.of(), Set.of(),
                    Set.of(), Set.of(), null, ClassExpressionKind.ANY, Set.of(),
                    null, false, invert, clauses == null ? List.of() : List.copyOf(clauses));
        }
    }

    public record TransferOptions(
            boolean stripAxiomAnnotations,
            boolean includeDeclarations,
            boolean copyOntologyAnnotations,
            boolean copyImports,
            boolean includeAllSourceDeclarations) {

        public TransferOptions(
                boolean stripAxiomAnnotations,
                boolean includeDeclarations,
                boolean copyOntologyAnnotations,
                boolean copyImports) {
            this(stripAxiomAnnotations, includeDeclarations, copyOntologyAnnotations, copyImports, false);
        }

        public static final TransferOptions DEFAULT =
                new TransferOptions(false, false, false, false, false);
    }

    public record TransferResult(
            List<OWLOntologyChange> changes,
            int matchedAxioms,
            int axiomsRemoved,
            int axiomsAdded,
            int declarationsAdded,
            int axiomAnnotationsStripped,
            int annotationsAdded,
            int importsAdded,
            List<String> sourceOntologies) {
    }

    public record MergeResult(
            List<OWLOntologyChange> changes,
            int axiomsAdded,
            int annotationsAdded,
            int importsAdded,
            int importsRemoved,
            List<String> sourceOntologies) {
    }

    // ---- Entity & Ontology IRI Renaming ----

    public static RenameEntityResult planRenameEntity(
            OWLOntologyManager om,
            Set<OWLOntology> targets,
            Set<OWLOntology> collisionScope,
            IRI oldIri,
            IRI newIri) {
        return OntologyRenameRefactorer.planRenameEntity(om, targets, collisionScope, oldIri, newIri);
    }

    public static BatchRenameResult planSearchReplaceRename(
            OWLOntologyManager om,
            Set<OWLOntology> targets,
            Set<OWLOntology> collisionScope,
            String find,
            String replace,
            boolean regex,
            MatchTarget matchTarget,
            Set<EntityType<?>> entityTypes,
            String namespaceFilter) {
        return OntologyRenameRefactorer.planSearchReplaceRename(
                om, targets, collisionScope, find, replace, regex, matchTarget, entityTypes, namespaceFilter);
    }

    public static BatchRenameResult planConvertIrisToLabels(
            OWLOntologyManager om,
            OWLDataFactory df,
            Set<OWLOntology> targets,
            Set<OWLOntology> collisionScope,
            ConvertIrisConfig config) {
        return OntologyRenameRefactorer.planConvertIrisToLabels(om, df, targets, collisionScope, config);
    }

    public static OntologyIdChangeResult planChangeOntologyId(
            OWLOntologyManager om,
            OWLDataFactory df,
            OWLOntology target,
            Set<OWLOntology> entityScope,
            Set<OWLOntology> allLoaded,
            OWLOntologyID newId,
            boolean updateEntityIris,
            boolean updateImports) {
        return OntologyRenameRefactorer.planChangeOntologyId(
                om, df, target, entityScope, allLoaded, newId, updateEntityIris, updateImports);
    }

    // ---- Structural Axiom Refactorings ----

    public static AxiomRefactorResult planAxiomRefactoring(
            AxiomRefactorOperation op,
            OWLDataFactory df,
            Set<OWLOntology> targets,
            Set<OWLOntology> closure,
            Set<IRI> entityFilter) {
        return OntologyAxiomRefactorer.planAxiomRefactoring(op, df, targets, closure, entityFilter);
    }

    public static AxiomRefactorResult planAxiomRefactoring(
            AxiomRefactorOperation op,
            OWLDataFactory df,
            OWLOntology activeOntology,
            Set<OWLOntology> targets,
            Set<OWLOntology> closure,
            Set<IRI> entityFilter) {
        return OntologyAxiomRefactorer.planAxiomRefactoring(
                op, df, activeOntology, targets, closure, entityFilter);
    }

    // ---- Axiom Transfer & Ontology Merging ----

    public static Set<AxiomType<?>> resolveAxiomTypes(Collection<String> rawTypes) {
        return OntologyTransferMergeRefactorer.resolveAxiomTypes(rawTypes);
    }

    public static Profiles resolveProfile(String raw) {
        return OntologyTransferMergeRefactorer.resolveProfile(raw);
    }

    public static TransferResult planTransferAxioms(
            TransferAction action,
            List<OWLOntology> sources,
            OWLOntology targetOrNull,
            TransferFilter filter) {
        return OntologyTransferMergeRefactorer.planTransferAxioms(
                null, action, sources, targetOrNull, filter, TransferOptions.DEFAULT);
    }

    public static TransferResult planTransferAxioms(
            OWLDataFactory df,
            TransferAction action,
            List<OWLOntology> sources,
            OWLOntology targetOrNull,
            TransferFilter filter,
            TransferOptions options) {
        return OntologyTransferMergeRefactorer.planTransferAxioms(
                df, action, sources, targetOrNull, filter, options);
    }

    public static MergeResult planMergeOntologies(
            OWLDataFactory df,
            List<OWLOntology> sources,
            OWLOntology targetOrNull,
            boolean copyAnnotations,
            boolean copyImports,
            boolean removeMergedImports) {
        return OntologyTransferMergeRefactorer.planMergeOntologies(
                df, sources, targetOrNull, copyAnnotations, copyImports, removeMergedImports);
    }

    // ---- Deprecation Migration & Annotation Normalization ----

    public static IRI discoverReplacedBy(
            Set<OWLOntology> closure,
            IRI entityIri,
            OWLAnnotationProperty preferredProp) {
        return OntologyMaintenanceRefactorer.discoverReplacedBy(closure, entityIri, preferredProp);
    }

    public static MigrateDeprecatedResult planMigrateDeprecatedReferences(
            OWLDataFactory df,
            Set<OWLOntology> targets,
            OWLEntity deprecatedEntity,
            IRI replacementIri) {
        return OntologyMaintenanceRefactorer.planMigrateDeprecatedReferences(
                df, targets, deprecatedEntity, replacementIri);
    }

    public static AnnotationNormalizeResult planNormalizeAnnotations(
            OWLDataFactory df,
            Set<OWLOntology> targets,
            Set<OWLOntology> closure,
            AnnotationNormalizeConfig cfg) {
        return OntologyMaintenanceRefactorer.planNormalizeAnnotations(df, targets, closure, cfg);
    }

    // ---- Shared Summary Helpers ----

    static String localNameToLabel(String local, WordSeparator separator) {
        return OntologyRenameRefactorer.localNameToLabel(local, separator);
    }

    public static List<String> affectedOntologyLabels(List<? extends OWLOntologyChange> changes) {
        return OntologyRefactorSupport.affectedOntologyLabels(changes);
    }

    public static String ontologyLabel(OWLOntology ont) {
        return OntologyRefactorSupport.ontologyLabel(ont);
    }
}
