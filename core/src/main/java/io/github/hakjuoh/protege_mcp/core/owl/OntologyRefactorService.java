package io.github.hakjuoh.protege_mcp.core.owl;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.semanticweb.owlapi.change.CoerceConstantsIntoDataPropertyRange;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLAsymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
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
import org.semanticweb.owlapi.model.OWLDisjointDataPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentDataPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalDataPropertyAxiom;
import org.semanticweb.owlapi.model.OWLFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLInverseFunctionalObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLIrreflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLNegativeDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLNegativeObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectMinCardinality;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLReflexiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubPropertyChainOfAxiom;
import org.semanticweb.owlapi.model.OWLSymmetricObjectPropertyAxiom;
import org.semanticweb.owlapi.model.OWLTransitiveObjectPropertyAxiom;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.RemoveImport;
import org.semanticweb.owlapi.model.SetOntologyID;
import org.semanticweb.owlapi.profiles.OWLProfileReport;
import org.semanticweb.owlapi.profiles.OWLProfileViolation;
import org.semanticweb.owlapi.profiles.Profiles;
import org.semanticweb.owlapi.util.OWLEntityRenamer;
import org.semanticweb.owlapi.util.OWLObjectDuplicator;

import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;

/**
 * Pure OWLAPI deterministic refactoring engine backing Protégé Refactor-menu parity.
 *
 * <p>All methods produce deterministic {@link OWLOntologyChange} lists without mutating live
 * ontologies directly, so callers can preview, preflight, and commit them atomically.
 */
public final class OntologyRefactorService {

    private static final Pattern CAMEL_BOUNDARY_1 = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])");
    private static final Pattern CAMEL_BOUNDARY_2 = Pattern.compile("(?<=[A-Z])(?=[A-Z][a-z])");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern DEFAULT_OPAQUE_ID = Pattern.compile("^[A-Za-z][A-Za-z0-9]*[_:-]\\d{4,}$");
    private static final Pattern COMPACT_ZERO_OPAQUE_ID = Pattern.compile("^[A-Za-z]{1,8}0\\d{3,}$");
    private static final Pattern COMPACT_LONG_OPAQUE_ID = Pattern.compile("^[A-Za-z]{1,6}\\d{5,}$");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^(?:[A-Za-z][A-Za-z0-9]*[_:-])?[0-9a-fA-F]{8}[_-][0-9a-fA-F]{4}[_-]"
                    + "[0-9a-fA-F]{4}[_-][0-9a-fA-F]{4}[_-][0-9a-fA-F]{12}$");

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

        public String wireName() {
            return wireName;
        }

        public static List<String> allWireNames() {
            return WIRE_NAMES;
        }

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
            String namespaceFilter) {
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
            Set<IRI> referencedEntities,
            Set<IRI> definedEntities,
            Profiles profileViolations,
            boolean includeAll) {
    }

    public record TransferResult(
            List<OWLOntologyChange> changes,
            int matchedAxioms,
            int axiomsRemoved,
            int axiomsAdded,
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

    // ------------------------------------------------------------------ 1. Single entity rename

    public static RenameEntityResult planRenameEntity(
            OWLOntologyManager om,
            Set<OWLOntology> targets,
            Set<OWLOntology> collisionScope,
            IRI oldIri,
            IRI newIri) {
        Objects.requireNonNull(om, "om");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(oldIri, "oldIri");
        Objects.requireNonNull(newIri, "newIri");
        if (oldIri.equals(newIri)) {
            throw new IllegalArgumentException("The entity already has IRI <" + newIri + ">.");
        }
        OWLEntityRenamer renamer = new OWLEntityRenamer(om, targets);
        List<OWLOntologyChange> changes = renamer.changeIRI(oldIri, newIri);
        boolean collision = false;
        if (collisionScope != null) {
            for (OWLOntology o : collisionScope) {
                if (o.containsEntityInSignature(newIri)) {
                    collision = true;
                    break;
                }
            }
        }
        return new RenameEntityResult(List.copyOf(changes), collision, affectedOntologyLabels(changes));
    }

    // ------------------------------------------------------------------ 2. Search/replace rename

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
        Objects.requireNonNull(om, "om");
        Objects.requireNonNull(targets, "targets");
        if (find == null || find.isEmpty()) {
            throw new IllegalArgumentException("'find' must be non-empty.");
        }
        String replacement = replace == null ? "" : replace;
        MatchTarget targetMode = matchTarget == null ? MatchTarget.IRI : matchTarget;
        Pattern compiled = null;
        if (regex) {
            try {
                compiled = Pattern.compile(find);
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("Invalid regular expression in 'find': " + e.getMessage());
            }
        }

        List<OWLEntity> candidates = collectFilteredEntities(targets, entityTypes, namespaceFilter);
        Map<IRI, IRI> iriMap = new LinkedHashMap<>();
        Map<OWLEntity, IRI> entityRenameMap = new LinkedHashMap<>();
        Set<IRI> signatureIris = collectSignatureIris(collisionScope != null ? collisionScope : targets);

        for (OWLEntity entity : candidates) {
            IRI oldIri = entity.getIRI();
            IRI mapped = iriMap.get(oldIri);
            if (mapped == null && !iriMap.containsKey(oldIri)) {
                String oldStr = oldIri.toString();
                String newStr;
                if (targetMode == MatchTarget.LOCAL_NAME) {
                    int split = splitIndex(oldStr);
                    String prefix = split >= 0 ? oldStr.substring(0, split + 1) : "";
                    String local = split >= 0 ? oldStr.substring(split + 1) : oldStr;
                    String updatedLocal = regex
                            ? compiled.matcher(local).replaceAll(replacement)
                            : local.replace(find, replacement);
                    newStr = prefix + updatedLocal;
                } else {
                    newStr = regex
                            ? compiled.matcher(oldStr).replaceAll(replacement)
                            : oldStr.replace(find, replacement);
                }
                if (newStr.equals(oldStr)) {
                    iriMap.put(oldIri, null);
                    continue;
                }
                IRI newIri = validateAbsoluteIri(newStr, oldStr);
                iriMap.put(oldIri, newIri);
                mapped = newIri;
            }
            if (mapped != null) {
                entityRenameMap.put(entity, mapped);
            }
        }

        if (entityRenameMap.isEmpty()) {
            return new BatchRenameResult(List.of(), List.of(), List.of(), List.of(), 0);
        }

        Set<String> collisions = new TreeSet<>();
        Map<IRI, Set<IRI>> reverseTargets = new LinkedHashMap<>();
        List<RenameMapping> mappings = new ArrayList<>();
        for (Map.Entry<IRI, IRI> entry : iriMap.entrySet()) {
            IRI oldIri = entry.getKey();
            IRI newIri = entry.getValue();
            if (newIri == null) {
                continue;
            }
            mappings.add(new RenameMapping(oldIri.toString(), newIri.toString(), null));
            reverseTargets.computeIfAbsent(newIri, k -> new LinkedHashSet<>()).add(oldIri);
            // iriMap also holds candidates whose IRI is unchanged (null value): only an entity that is itself
            // renamed away (non-null) frees its IRI, so an unchanged candidate at newIri is a real merge.
            if (signatureIris.contains(newIri) && iriMap.get(newIri) == null) {
                collisions.add(newIri + " (already exists in signature; rename merges with existing entity)");
            }
        }
        for (Map.Entry<IRI, Set<IRI>> entry : reverseTargets.entrySet()) {
            if (entry.getValue().size() > 1) {
                collisions.add(entry.getKey() + " (multiple entities map to the same target IRI)");
            }
        }

        OWLEntityRenamer renamer = new OWLEntityRenamer(om, targets);
        List<OWLOntologyChange> changes = renamer.changeIRI(entityRenameMap);
        return new BatchRenameResult(
                List.copyOf(changes),
                List.copyOf(mappings),
                List.copyOf(collisions),
                affectedOntologyLabels(changes),
                0);
    }

    // ------------------------------------------------------------------ 4. Convert entity IRIs to labels

    public static BatchRenameResult planConvertIrisToLabels(
            OWLOntologyManager om,
            OWLDataFactory df,
            Set<OWLOntology> targets,
            Set<OWLOntology> collisionScope,
            ConvertIrisConfig config) {
        Objects.requireNonNull(om, "om");
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(config, "config");

        String prefix = config.idPrefix();
        if (prefix == null || prefix.isBlank()) {
            throw new IllegalArgumentException("'id_prefix' is required for mode=iris_to_labels.");
        }
        validateAbsoluteIri(prefix, prefix);
        String token = config.idPrefixToken() == null ? "" : config.idPrefixToken();
        IdGenerator generator = config.idGenerator() == null ? IdGenerator.SEQUENTIAL : config.idGenerator();
        long counter = Math.max(1L, config.idStart());
        int digits = Math.max(0, config.idDigits());
        OWLAnnotationProperty labelProp = config.labelProperty() == null ? df.getRDFSLabel() : config.labelProperty();
        WordSeparator sep = config.wordSeparator() == null ? WordSeparator.SPACE : config.wordSeparator();
        Pattern tokenOpaquePattern = token.isEmpty()
                ? null
                : Pattern.compile("^" + Pattern.quote(token) + "\\d{2,}$");

        List<OWLEntity> candidates = collectFilteredEntities(targets, config.entityTypes(), config.namespaceFilter());
        Map<IRI, List<OWLEntity>> byIri = new LinkedHashMap<>();
        for (OWLEntity e : candidates) {
            byIri.computeIfAbsent(e.getIRI(), k -> new ArrayList<>()).add(e);
        }

        Set<IRI> usedIris = new LinkedHashSet<>(
                collectSignatureIris(collisionScope != null ? collisionScope : targets));
        Map<OWLEntity, IRI> renameMap = new LinkedHashMap<>();
        List<RenameMapping> mappings = new ArrayList<>();
        Map<IRI, String> newIriToLabel = new LinkedHashMap<>();
        Map<IRI, Set<OWLOntology>> newIriToTargetOntologies = new LinkedHashMap<>();
        int skipped = 0;

        boolean hasNamespaceFilter = config.namespaceFilter() != null && !config.namespaceFilter().isBlank();
        Set<String> scopeHosts = hasNamespaceFilter ? Set.of() : computeScopeHosts(targets);
        for (Map.Entry<IRI, List<OWLEntity>> entry : byIri.entrySet()) {
            IRI oldIri = entry.getKey();
            if (!hasNamespaceFilter && isExternalOrReserved(entry.getValue(), scopeHosts)) {
                skipped++;
                continue;
            }
            // Without an explicit namespace_filter only terms the target ontologies DECLARE are renamed: an
            // entity that is merely referenced (prov:Activity under SubClassOf, an imported upper-ontology
            // class) belongs to someone else, and renaming it would cut the active ontology off from its
            // definition and leave an orphan IRI.
            if (!hasNamespaceFilter && !isDeclaredIn(entry.getValue(), targets)) {
                skipped++;
                continue;
            }
            String local = localName(oldIri);
            if (local.isBlank()) {
                skipped++;
                continue;
            }
            if (!config.includeAlreadyOpaque() && isAlreadyOpaque(local, tokenOpaquePattern)) {
                skipped++;
                continue;
            }
            String label = localNameToLabel(local, sep);
            if (label.isBlank()) {
                skipped++;
                continue;
            }
            IRI newIri;
            if (generator == IdGenerator.UUID) {
                // Deterministic per old IRI (a name-based UUID, salted only on a collision) so the previewed
                // mapping, the cached change set a commit applies, the post-commit signals and every rebase
                // agree; random UUIDs made each planning run mint different IRIs.
                int attempt = 0;
                do {
                    String seed = oldIri + (attempt == 0 ? "" : "#" + attempt);
                    newIri = IRI.create(prefix + token
                            + UUID.nameUUIDFromBytes(seed.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    attempt++;
                } while (!usedIris.add(newIri));
            } else {
                do {
                    String num = digits > 0
                            ? String.format(Locale.ROOT, "%0" + digits + "d", counter++)
                            : Long.toString(counter++);
                    newIri = IRI.create(prefix + token + num);
                } while (!usedIris.add(newIri));
            }

            List<OWLEntity> group = entry.getValue();
            for (OWLEntity entity : group) {
                renameMap.put(entity, newIri);
            }
            mappings.add(new RenameMapping(oldIri.toString(), newIri.toString(), label));

            boolean alreadyLabeled = config.skipIfLabeled() && hasAnnotation(targets, oldIri, labelProp);
            if (!alreadyLabeled) {
                newIriToLabel.put(newIri, label);
                Set<OWLOntology> labelTargets = new LinkedHashSet<>();
                for (OWLOntology ont : targets) {
                    for (OWLEntity entity : group) {
                        if (ont.isDeclared(entity)) {
                            labelTargets.add(ont);
                        }
                    }
                }
                if (labelTargets.isEmpty()) {
                    for (OWLOntology ont : targets) {
                        if (ont.containsEntityInSignature(oldIri)) {
                            labelTargets.add(ont);
                            break;
                        }
                    }
                }
                newIriToTargetOntologies.put(newIri, labelTargets);
            }
        }

        if (renameMap.isEmpty()) {
            return new BatchRenameResult(List.of(), List.of(), List.of(), List.of(), skipped);
        }

        OWLEntityRenamer renamer = new OWLEntityRenamer(om, targets);
        List<OWLOntologyChange> changes = new ArrayList<>(renamer.changeIRI(renameMap));
        boolean needsPropDecl = !labelProp.isBuiltIn() && !isDeclaredAnywhere(targets, labelProp);
        boolean propDeclared = !needsPropDecl;

        for (Map.Entry<IRI, String> entry : newIriToLabel.entrySet()) {
            IRI newIri = entry.getKey();
            OWLLiteral lit = (config.lang() == null || config.lang().isBlank())
                    ? df.getOWLLiteral(entry.getValue())
                    : df.getOWLLiteral(entry.getValue(), config.lang());
            OWLAnnotationAssertionAxiom ax = df.getOWLAnnotationAssertionAxiom(labelProp, newIri, lit);
            for (OWLOntology ont : newIriToTargetOntologies.getOrDefault(newIri, Set.of())) {
                if (!propDeclared) {
                    changes.add(new AddAxiom(ont, df.getOWLDeclarationAxiom(labelProp)));
                    propDeclared = true;
                }
                changes.add(new AddAxiom(ont, ax));
            }
        }

        return new BatchRenameResult(
                List.copyOf(changes),
                List.copyOf(mappings),
                List.of(),
                affectedOntologyLabels(changes),
                skipped);
    }

    // ------------------------------------------------------------------ 3. Change ontology IRI

    public static OntologyIdChangeResult planChangeOntologyId(
            OWLOntologyManager om,
            OWLDataFactory df,
            OWLOntology target,
            Set<OWLOntology> entityScope,
            Set<OWLOntology> allLoaded,
            OWLOntologyID newId,
            boolean updateEntityIris,
            boolean updateImports) {
        Objects.requireNonNull(om, "om");
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(newId, "newId");

        OWLOntologyID oldId = target.getOntologyID();
        List<OWLOntologyChange> changes = new ArrayList<>();
        if (!oldId.equals(newId)) {
            changes.add(new SetOntologyID(target, newId));
        }

        int entityRenameCount = 0;
        List<RenameMapping> entitySamples = new ArrayList<>();
        if (updateEntityIris
                && oldId.getOntologyIRI().isPresent()
                && newId.getOntologyIRI().isPresent()) {
            String oldOntIri = oldId.getOntologyIRI().get().toString();
            String newOntIri = newId.getOntologyIRI().get().toString();
            String oldBase = stripTrailingSeparator(oldOntIri);
            String newBase = stripTrailingSeparator(newOntIri);
            if (!oldBase.equals(newBase)) {
                Set<OWLOntology> scope = (entityScope == null || entityScope.isEmpty())
                        ? Collections.singleton(target) : entityScope;
                Map<OWLEntity, IRI> renameMap = new LinkedHashMap<>();
                Set<IRI> seen = new LinkedHashSet<>();
                for (OWLEntity entity : collectFilteredEntities(scope, Set.of(), null)) {
                    IRI oldEntityIri = entity.getIRI();
                    String s = oldEntityIri.toString();
                    String suffix = matchBaseSuffix(s, oldBase);
                    if (suffix != null) {
                        IRI newEntityIri = IRI.create(newBase + suffix);
                        renameMap.put(entity, newEntityIri);
                        if (seen.add(oldEntityIri)) {
                            entityRenameCount++;
                            if (entitySamples.size() < 20) {
                                entitySamples.add(new RenameMapping(
                                        oldEntityIri.toString(), newEntityIri.toString(), null));
                            }
                        }
                    }
                }
                if (!renameMap.isEmpty()) {
                    changes.addAll(new OWLEntityRenamer(om, scope).changeIRI(renameMap));
                }
            }
        }

        int updatedImports = 0;
        if (updateImports && allLoaded != null) {
            IRI oldOntIri = oldId.getOntologyIRI().orNull();
            IRI newOntIri = newId.getOntologyIRI().orNull();
            IRI oldVerIri = oldId.getVersionIRI().orNull();
            IRI newVerIri = newId.getVersionIRI().orNull();
            for (OWLOntology other : allLoaded) {
                if (other.equals(target)) {
                    continue;
                }
                for (OWLImportsDeclaration decl : new ArrayList<>(other.getImportsDeclarations())) {
                    IRI imported = decl.getIRI();
                    IRI replacement = null;
                    if (oldOntIri != null && imported.equals(oldOntIri)
                            && newOntIri != null && !newOntIri.equals(oldOntIri)) {
                        replacement = newOntIri;
                    } else if (oldVerIri != null && imported.equals(oldVerIri)) {
                        IRI candidate = newVerIri != null ? newVerIri : newOntIri;
                        if (candidate != null && !candidate.equals(oldVerIri)) {
                            replacement = candidate;
                        }
                    }
                    if (replacement != null) {
                        changes.add(new RemoveImport(other, decl));
                        changes.add(new AddImport(other, df.getOWLImportsDeclaration(replacement)));
                        updatedImports++;
                    }
                }
            }
        }

        return new OntologyIdChangeResult(
                List.copyOf(changes),
                entityRenameCount,
                updatedImports,
                List.copyOf(entitySamples),
                affectedOntologyLabels(changes));
    }

    // ------------------------------------------------------------------ 5-11. Axiom refactorings

    public static AxiomRefactorResult planAxiomRefactoring(
            AxiomRefactorOperation op,
            OWLDataFactory df,
            Set<OWLOntology> targets,
            Set<OWLOntology> closure,
            Set<IRI> entityFilter) {
        OWLOntology defaultActive = (targets == null || targets.isEmpty())
                ? null : sortedOntologies(targets).get(0);
        return planAxiomRefactoring(op, df, defaultActive, targets, closure, entityFilter);
    }

    public static AxiomRefactorResult planAxiomRefactoring(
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

        for (OWLOntology ont : sortedOntologies(targets)) {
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
                for (OWLDataPropertyAssertionAxiom ax : sortedAxioms(ont.getDataPropertyAssertionAxioms(ind))) {
                    if (ax.getProperty().isAnonymous()) {
                        continue;
                    }
                    OWLDataProperty dp = ax.getProperty().asOWLDataProperty();
                    OWLAnnotationProperty ap = df.getOWLAnnotationProperty(dp.getIRI());
                    OWLAnnotationAssertionAxiom annAx = df.getOWLAnnotationAssertionAxiom(
                            ap, iri, ax.getObject(), ax.getAnnotations());
                    if (!ap.isBuiltIn() && !isDeclaredAnywhere(targets, ap) && declaredAnnProps.add(ap)) {
                        changes.add(new AddAxiom(ont, df.getOWLDeclarationAxiom(ap)));
                    }
                    changes.add(new RemoveAxiom(ont, ax));
                    changes.add(new AddAxiom(ont, annAx));
                    removedAxioms.add(ax);
                    usedDataProps.add(dp);
                    touchedIndividuals.add(ind);
                }
                for (OWLObjectPropertyAssertionAxiom ax : sortedAxioms(ont.getObjectPropertyAssertionAxioms(ind))) {
                    if (ax.getProperty().isAnonymous() || !ax.getObject().isNamed()) {
                        continue;
                    }
                    OWLObjectProperty op = ax.getProperty().asOWLObjectProperty();
                    OWLAnnotationProperty ap = df.getOWLAnnotationProperty(op.getIRI());
                    OWLAnnotationAssertionAxiom annAx = df.getOWLAnnotationAssertionAxiom(
                            ap, iri, ax.getObject().asOWLNamedIndividual().getIRI(), ax.getAnnotations());
                    if (!ap.isBuiltIn() && !isDeclaredAnywhere(targets, ap) && declaredAnnProps.add(ap)) {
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
        for (OWLOntology ont : sortedOntologies(targets)) {
            for (OWLNamedIndividual ind : touchedIndividuals) {
                boolean hasRemainingLogical = false;
                for (OWLAxiom ax : ont.getReferencingAxioms(ind)) {
                    if (!removedAxioms.contains(ax) && ax.isLogicalAxiom()) {
                        hasRemainingLogical = true;
                        break;
                    }
                }
                if (!hasRemainingLogical) {
                    for (OWLDeclarationAxiom decl : sortedAxioms(ont.getDeclarationAxioms(ind))) {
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
                if (stillUsed) break;
            }
            if (!stillUsed) {
                for (OWLOntology ont : sortedOntologies(targets)) {
                    for (OWLAxiom ax : sortedAxioms(ont.getAxioms(dp))) {
                        changes.add(new RemoveAxiom(ont, ax));
                    }
                    for (OWLDeclarationAxiom decl : sortedAxioms(ont.getDeclarationAxioms(dp))) {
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
                if (stillUsed) break;
            }
            if (!stillUsed) {
                for (OWLOntology ont : sortedOntologies(targets)) {
                    for (OWLAxiom ax : sortedAxioms(ont.getAxioms(op))) {
                        changes.add(new RemoveAxiom(ont, ax));
                    }
                    for (OWLDeclarationAxiom decl : sortedAxioms(ont.getDeclarationAxioms(op))) {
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
            if (first.isAxiomChange() && matchesEntityFilter(first.getAxiom(), filter)) {
                filtered.add(first);
                filtered.add(second);
            }
        }
        return summarizeAxiomChanges(filtered, List.of());
    }

    private static AxiomRefactorResult planSplitSubClassAxioms(
            OWLDataFactory df, Set<OWLOntology> targets, Set<IRI> filter) {
        List<OWLOntologyChange> changes = new ArrayList<>();
        for (OWLOntology ont : sortedOntologies(targets)) {
            for (OWLSubClassOfAxiom ax : sortedAxioms(ont.getAxioms(AxiomType.SUBCLASS_OF))) {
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
        for (OWLOntology ont : sortedOntologies(targets)) {
            Map<GroupKey, List<OWLSubClassOfAxiom>> groups = new LinkedHashMap<>();
            for (OWLSubClassOfAxiom ax : sortedAxioms(ont.getAxioms(AxiomType.SUBCLASS_OF))) {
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
        for (OWLOntology ont : sortedOntologies(targets)) {
            for (OWLDisjointClassesAxiom ax : sortedAxioms(ont.getAxioms(AxiomType.DISJOINT_CLASSES))) {
                if (!matchesEntityFilter(ax, filter)) {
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
        for (OWLOntology ont : sortedOntologies(targets)) {
            Map<Set<OWLAnnotation>, List<OWLDisjointClassesAxiom>> byAnns = new LinkedHashMap<>();
            for (OWLDisjointClassesAxiom ax : sortedAxioms(ont.getAxioms(AxiomType.DISJOINT_CLASSES))) {
                if (!matchesEntityFilter(ax, filter)) {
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
        for (OWLOntology ont : sortedOntologies(targets)) {
            for (OWLAxiom ax : sortedAxioms(ont.getLogicalAxioms())) {
                if (!matchesEntityFilter(ax, filter)) {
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
        for (OWLOntology ont : sortedOntologies(targets)) {
            Set<OWLAxiom> scheduledAdds = new LinkedHashSet<>();
            for (IRI iri : sortedIris) {
                OWLClass cls = df.getOWLClass(iri);
                for (OWLEquivalentClassesAxiom ax : sortedAxioms(ont.getEquivalentClassesAxioms(cls))) {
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
        OWLOntology dest = activeOntology != null ? activeOntology : sortedOntologies(targets).get(0);
        List<OWLOntology> orderedTargets = sortedOntologies(targets);
        List<OWLOntologyChange> changes = new ArrayList<>();
        Set<OWLAxiom> scheduledAdds = new LinkedHashSet<>();
        for (IRI iri : sortedIris(filter)) {
            OWLClass cls = df.getOWLClass(iri);
            Set<OWLClassExpression> supers = new LinkedHashSet<>();
            Set<OWLAnnotation> mergedAnns = new LinkedHashSet<>();
            for (OWLOntology ont : orderedTargets) {
                for (OWLSubClassOfAxiom ax : sortedAxioms(ont.getSubClassAxiomsForSubClass(cls))) {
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
        OWLOntology dest = activeOntology != null ? activeOntology : sortedOntologies(targets).get(0);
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
            for (OWLOntology ont : sortedOntologies(targets)) {
                for (OWLDisjointClassesAxiom ax : sortedAxioms(ont.getAxioms(AxiomType.DISJOINT_CLASSES))) {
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
        for (OWLOntology ont : sortedOntologies(targets)) {
            for (OWLDisjointClassesAxiom ax : sortedAxioms(ont.getAxioms(AxiomType.DISJOINT_CLASSES))) {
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

    // ------------------------------------------------------------------ 12. Copy / Move / Delete axioms

    public static Set<AxiomType<?>> resolveAxiomTypes(Collection<String> rawTypes) {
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

    public static Profiles resolveProfile(String raw) {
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

    public static TransferResult planTransferAxioms(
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
            sourceLabels.add(ontologyLabel(src));
            Set<OWLAxiom> profileViolatingAxioms = null;
            if (filter.profileViolations() != null) {
                profileViolatingAxioms = io.github.hakjuoh.protege_mcp.core.qc.ProfileQcService
                        .ownedViolatingAxioms(src, filter.profileViolations());
            }
            for (OWLAxiom ax : sortedAxioms(src.getAxioms())) {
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

        int removed = 0;
        int added = 0;
        for (OWLOntologyChange c : changes) {
            if (c.isRemoveAxiom()) removed++;
            else if (c.isAddAxiom()) added++;
        }
        return new TransferResult(List.copyOf(changes), matchedCount, removed, added,
                List.copyOf(sourceLabels));
    }

    // ------------------------------------------------------------------ 13. Merge ontologies

    public static MergeResult planMergeOntologies(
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
            sourceLabels.add(ontologyLabel(src));
            if (src.equals(targetOrNull)) {
                continue;
            }
            for (OWLAxiom ax : sortedAxioms(src.getAxioms())) {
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

    // ------------------------------------------------------------------ Helpers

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
                && !matchesEntityFilter(ax, filter.referencedEntities())) {
            return false;
        }
        if (filter.definedEntities() != null && !filter.definedEntities().isEmpty()
                && !matchesDefinedEntityFilter(ax, filter.definedEntities())) {
            return false;
        }
        return true;
    }

    private static boolean matchesEntityFilter(OWLAxiom ax, Set<IRI> filter) {
        if (filter.isEmpty()) {
            return true;
        }
        for (OWLEntity e : ax.getSignature()) {
            if (filter.contains(e.getIRI())) {
                return true;
            }
        }
        if (ax instanceof OWLAnnotationAssertionAxiom ann) {
            if (ann.getSubject() instanceof IRI s && filter.contains(s)) {
                return true;
            }
            if (ann.getValue() instanceof IRI v && filter.contains(v)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesSubClassFilter(OWLSubClassOfAxiom ax, Set<IRI> filter) {
        if (filter.isEmpty()) {
            return true;
        }
        if (!ax.getSubClass().isAnonymous()) {
            return filter.contains(ax.getSubClass().asOWLClass().getIRI());
        }
        return matchesEntityFilter(ax, filter);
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
        int removed = 0;
        int added = 0;
        for (OWLOntologyChange c : changes) {
            if (c.isRemoveAxiom()) removed++;
            else if (c.isAddAxiom()) added++;
        }
        return new AxiomRefactorResult(
                List.copyOf(changes),
                removed,
                added,
                affectedOntologyLabels(changes),
                List.copyOf(warnings));
    }

    private static List<OWLEntity> collectFilteredEntities(
            Set<OWLOntology> targets, Set<EntityType<?>> entityTypes, String namespaceFilter) {
        Set<OWLEntity> entities = new LinkedHashSet<>();
        for (OWLOntology ont : sortedOntologies(targets)) {
            for (OWLEntity e : ont.getSignature()) {
                if (e.isBuiltIn()) {
                    continue;
                }
                if (entityTypes != null && !entityTypes.isEmpty() && !entityTypes.contains(e.getEntityType())) {
                    continue;
                }
                if (namespaceFilter != null && !namespaceFilter.isEmpty()
                        && !e.getIRI().toString().startsWith(namespaceFilter)) {
                    continue;
                }
                entities.add(e);
            }
        }
        List<OWLEntity> sorted = new ArrayList<>(entities);
        sorted.sort(Comparator.comparing((OWLEntity e) -> e.getEntityType().getName())
                .thenComparing(e -> e.getIRI().toString()));
        return sorted;
    }

    private static Set<IRI> collectSignatureIris(Set<OWLOntology> ontologies) {
        Set<IRI> iris = new LinkedHashSet<>();
        for (OWLOntology ont : ontologies) {
            for (OWLEntity e : ont.getSignature()) {
                iris.add(e.getIRI());
            }
        }
        return iris;
    }

    private static boolean hasAnnotation(Set<OWLOntology> targets, IRI subject, OWLAnnotationProperty prop) {
        for (OWLOntology ont : targets) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(subject)) {
                if (ax.getProperty().equals(prop)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isDeclaredAnywhere(Set<OWLOntology> targets, OWLEntity entity) {
        for (OWLOntology ont : targets) {
            if (ont.isDeclared(entity)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> computeScopeHosts(Set<OWLOntology> targets) {
        Set<String> hosts = new LinkedHashSet<>();
        for (OWLOntology ont : targets) {
            var ontIri = ont.getOntologyID().getOntologyIRI();
            if (ontIri.isPresent()) {
                String host = hostOf(ontIri.get().toString());
                if (!host.isEmpty()) {
                    hosts.add(host);
                }
            }
        }
        if (hosts.isEmpty()) {
            for (OWLOntology ont : targets) {
                for (OWLEntity e : ont.getSignature()) {
                    if (e.isBuiltIn()) {
                        continue;
                    }
                    if ((e.isOWLClass() || e.isOWLObjectProperty() || e.isOWLDataProperty())
                            && ont.isDeclared(e)) {
                        String host = hostOf(e.getIRI().toString());
                        if (!host.isEmpty()) {
                            hosts.add(host);
                        }
                    }
                }
            }
        }
        return Set.copyOf(hosts);
    }

    private static boolean isDeclaredIn(List<OWLEntity> group, Set<OWLOntology> targets) {
        for (OWLEntity entity : group) {
            for (OWLOntology ont : targets) {
                if (ont.isDeclared(entity)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isExternalOrReserved(List<OWLEntity> group, Set<String> scopeHosts) {
        boolean allAnnotationProps = !group.isEmpty();
        for (OWLEntity entity : group) {
            if (EntityVocabulary.isReserved(entity)) {
                return true;
            }
            if (!entity.isOWLAnnotationProperty()) {
                allAnnotationProps = false;
            }
        }
        if (allAnnotationProps && !scopeHosts.isEmpty()) {
            String host = hostOf(group.get(0).getIRI().toString());
            if (!host.isEmpty() && !scopeHosts.contains(host)) {
                return true;
            }
        }
        return false;
    }

    private static String hostOf(String iri) {
        try {
            String host = URI.create(iri).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ignored) {
            return "";
        }
    }

    private static boolean isAlreadyOpaque(String local, Pattern tokenOpaquePattern) {
        if (tokenOpaquePattern != null && tokenOpaquePattern.matcher(local).matches()) {
            return true;
        }
        return DEFAULT_OPAQUE_ID.matcher(local).matches()
                || COMPACT_ZERO_OPAQUE_ID.matcher(local).matches()
                || COMPACT_LONG_OPAQUE_ID.matcher(local).matches()
                || UUID_PATTERN.matcher(local).matches();
    }

    static String localNameToLabel(String local, WordSeparator separator) {
        String decoded = local;
        try {
            decoded = URLDecoder.decode(local, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            decoded = local;
        }
        if (separator == WordSeparator.RAW) {
            return decoded.trim();
        }
        String spaced = decoded.replace('_', ' ').replace('-', ' ');
        spaced = CAMEL_BOUNDARY_1.matcher(spaced).replaceAll(" ");
        spaced = CAMEL_BOUNDARY_2.matcher(spaced).replaceAll(" ");
        return MULTI_SPACE.matcher(spaced).replaceAll(" ").trim();
    }

    private static String localName(IRI iri) {
        String s = iri.toString();
        int idx = splitIndex(s);
        return idx >= 0 && idx + 1 < s.length() ? s.substring(idx + 1) : "";
    }

    private static int splitIndex(String s) {
        int hash = s.lastIndexOf('#');
        int slash = s.lastIndexOf('/');
        return Math.max(hash, slash);
    }

    private static IRI validateAbsoluteIri(String candidate, String context) {
        if (candidate == null || candidate.isBlank()) {
            throw new IllegalArgumentException("Resulting IRI is blank for '" + context + "'.");
        }
        try {
            URI uri = URI.create(candidate);
            if (!uri.isAbsolute()) {
                throw new IllegalArgumentException("Resulting IRI is not absolute: '" + candidate + "'.");
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Resulting IRI is invalid ('" + candidate + "'): "
                    + e.getMessage());
        }
        return IRI.create(candidate);
    }

    private static String stripTrailingSeparator(String iri) {
        if (iri.endsWith("#") || iri.endsWith("/")) {
            return iri.substring(0, iri.length() - 1);
        }
        return iri;
    }

    private static String matchBaseSuffix(String entityIri, String oldBase) {
        if (!entityIri.startsWith(oldBase)) {
            return null;
        }
        String rest = entityIri.substring(oldBase.length());
        if (rest.startsWith("#") || rest.startsWith("/")) {
            return rest;
        }
        return null;
    }

    private static List<OWLOntology> sortedOntologies(Set<OWLOntology> ontologies) {
        List<OWLOntology> list = new ArrayList<>(ontologies);
        list.sort(Comparator.comparing(OntologyRefactorService::ontologyLabel));
        return list;
    }

    private static <T extends OWLAxiom> List<T> sortedAxioms(Collection<T> axioms) {
        List<T> list = new ArrayList<>(axioms);
        list.sort(Comparator.comparing(Object::toString));
        return list;
    }

    public static List<String> affectedOntologyLabels(List<? extends OWLOntologyChange> changes) {
        Set<String> labels = new LinkedHashSet<>();
        for (OWLOntologyChange c : changes) {
            labels.add(ontologyLabel(c.getOntology()));
        }
        return List.copyOf(labels);
    }

    public static String ontologyLabel(OWLOntology ont) {
        OWLOntologyID id = ont.getOntologyID();
        if (id.getOntologyIRI().isPresent()) {
            return id.getOntologyIRI().get().toString();
        }
        return "(anonymous)";
    }

    // ------------------------------------------------------------------ 14. Deprecation reference migration

    public static IRI discoverReplacedBy(
            Set<OWLOntology> closure,
            IRI entityIri,
            OWLAnnotationProperty preferredProp) {
        if (closure == null || entityIri == null) {
            return null;
        }
        Set<IRI> candidateProps = new LinkedHashSet<>();
        if (preferredProp != null) {
            candidateProps.add(preferredProp.getIRI());
        }
        List<String> discovered = new ArrayList<>();
        for (String propIri : EntityVocabulary.resolveReplacedByProperties(closure)) {
            if (!EntityVocabulary.DCTERMS_IS_REPLACED_BY.equals(propIri)) {
                discovered.add(propIri);
            }
        }
        Collections.sort(discovered);
        for (String propIri : discovered) {
            candidateProps.add(IRI.create(propIri));
        }
        candidateProps.add(IRI.create(EntityVocabulary.DCTERMS_IS_REPLACED_BY));

        for (IRI propIri : candidateProps) {
            for (OWLOntology ont : sortedOntologies(closure)) {
                for (OWLAnnotationAssertionAxiom ax : sortedAxioms(ont.getAnnotationAssertionAxioms(entityIri))) {
                    if (ax.getProperty().getIRI().equals(propIri)
                            && ax.getValue() instanceof IRI val) {
                        return val;
                    }
                }
            }
        }
        return null;
    }

    public static MigrateDeprecatedResult planMigrateDeprecatedReferences(
            OWLDataFactory df,
            Set<OWLOntology> targets,
            OWLEntity deprecatedEntity,
            IRI replacementIri) {
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(deprecatedEntity, "deprecatedEntity");
        Objects.requireNonNull(replacementIri, "replacementIri");
        if (deprecatedEntity.getIRI().equals(replacementIri)) {
            throw new IllegalArgumentException(
                    "Replacement IRI must differ from deprecated entity IRI <" + replacementIri + ">.");
        }
        OWLObjectDuplicator duplicator = new OWLObjectDuplicator(
                df, Map.of(deprecatedEntity.getIRI(), replacementIri));
        List<OWLOntologyChange> changes = new ArrayList<>();
        int migratedAxioms = 0;
        for (OWLOntology ont : sortedOntologies(targets)) {
            Set<OWLAxiom> queuedAdds = new LinkedHashSet<>();
            for (OWLAxiom ax : sortedAxioms(ont.getReferencingAxioms(deprecatedEntity))) {
                if (!ax.isLogicalAxiom()) {
                    continue;
                }
                OWLAxiom rewritten = duplicator.duplicateObject(ax);
                if (rewritten.equals(ax)) {
                    continue;
                }
                changes.add(new RemoveAxiom(ont, ax));
                if (!ont.containsAxiom(rewritten) && queuedAdds.add(rewritten)) {
                    changes.add(new AddAxiom(ont, rewritten));
                }
                migratedAxioms++;
            }
        }
        return new MigrateDeprecatedResult(
                List.copyOf(changes),
                migratedAxioms,
                affectedOntologyLabels(changes));
    }

    // ------------------------------------------------------------------ 15. Bulk annotation normalization

    public static AnnotationNormalizeResult planNormalizeAnnotations(
            OWLDataFactory df,
            Set<OWLOntology> targets,
            Set<OWLOntology> closure,
            AnnotationNormalizeConfig cfg) {
        Objects.requireNonNull(df, "df");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(cfg, "cfg");
        Set<OWLOntology> effectiveClosure = closure == null ? targets : closure;

        boolean hasSetLang = cfg.setLang() != null && !cfg.setLang().isBlank();
        boolean hasPropMove = cfg.fromProperty() != null || cfg.toProperty() != null;
        if ((cfg.fromProperty() == null) != (cfg.toProperty() == null)) {
            throw new IllegalArgumentException(
                    "Both 'from_property' and 'to_property' must be provided together.");
        }
        if (cfg.fromProperty() != null && cfg.fromProperty().equals(cfg.toProperty())) {
            throw new IllegalArgumentException("'from_property' and 'to_property' must differ.");
        }
        if (cfg.stripLang() && hasSetLang) {
            throw new IllegalArgumentException("'set_lang' and 'strip_lang' cannot be used together.");
        }
        if (!cfg.trimWhitespace() && !cfg.collapseWhitespace()
                && !hasSetLang && !cfg.stripLang() && !hasPropMove) {
            throw new IllegalArgumentException("Specify at least one normalization action "
                    + "(trim_whitespace, collapse_whitespace, set_lang, strip_lang, or "
                    + "from_property + to_property).");
        }

        Set<IRI> propFilter = cfg.propertyFilter() != null ? cfg.propertyFilter() : Set.of();
        Set<IRI> effectivePropFilter = !propFilter.isEmpty()
                ? propFilter
                : (cfg.fromProperty() != null ? Set.of(cfg.fromProperty().getIRI()) : Set.of());
        Set<IRI> entityFilter = cfg.entityFilter() != null ? cfg.entityFilter() : Set.of();
        String targetLang = hasSetLang ? cfg.setLang().trim() : null;

        List<OWLOntologyChange> changes = new ArrayList<>();
        int normalizedAxioms = 0;

        for (OWLOntology ont : sortedOntologies(targets)) {
            Set<OWLAxiom> queuedAdds = new LinkedHashSet<>();
            Set<OWLAnnotationProperty> declaredProps = new LinkedHashSet<>();
            for (OWLAnnotationAssertionAxiom ax : sortedAxioms(ont.getAxioms(AxiomType.ANNOTATION_ASSERTION))) {
                if (!entityFilter.isEmpty()) {
                    if (!(ax.getSubject() instanceof IRI subj) || !entityFilter.contains(subj)) {
                        continue;
                    }
                }
                if (!effectivePropFilter.isEmpty()
                        && !effectivePropFilter.contains(ax.getProperty().getIRI())) {
                    continue;
                }
                OWLAnnotationProperty newProp =
                        (cfg.fromProperty() != null && ax.getProperty().equals(cfg.fromProperty()))
                                ? cfg.toProperty()
                                : ax.getProperty();
                OWLAnnotationValue newVal = ax.getValue();
                if (ax.getValue() instanceof OWLLiteral lit) {
                    if (cfg.langFilter() != null) {
                        String lf = cfg.langFilter().trim();
                        if (lf.isEmpty() || "none".equalsIgnoreCase(lf)) {
                            if (lit.hasLang()) {
                                continue;
                            }
                        } else if (!lit.hasLang() || !lit.getLang().equalsIgnoreCase(lf)) {
                            continue;
                        }
                    }
                    boolean isTextLiteral = lit.isRDFPlainLiteral()
                            || lit.getDatatype().isString()
                            || lit.hasLang();
                    if (isTextLiteral) {
                        String text = lit.getLiteral();
                        if (cfg.collapseWhitespace()) {
                            text = MULTI_SPACE.matcher(text.trim()).replaceAll(" ");
                        } else if (cfg.trimWhitespace()) {
                            text = text.trim();
                        }
                        if (cfg.stripLang()) {
                            newVal = df.getOWLLiteral(text);
                        } else if (targetLang != null) {
                            if (!lit.hasLang() || cfg.overwriteLang()
                                    || lit.getLang().equalsIgnoreCase(targetLang)) {
                                newVal = df.getOWLLiteral(text, targetLang);
                            } else if (!text.equals(lit.getLiteral())) {
                                newVal = df.getOWLLiteral(text, lit.getLang());
                            }
                        } else if (!text.equals(lit.getLiteral())) {
                            if (lit.hasLang()) {
                                newVal = df.getOWLLiteral(text, lit.getLang());
                            } else if (lit.isRDFPlainLiteral()) {
                                newVal = df.getOWLLiteral(text, (String) null);
                            } else {
                                newVal = df.getOWLLiteral(text, lit.getDatatype());
                            }
                        }
                    }
                } else if (cfg.langFilter() != null) {
                    continue;
                }

                OWLAnnotationAssertionAxiom updated = df.getOWLAnnotationAssertionAxiom(
                        newProp, ax.getSubject(), newVal, ax.getAnnotations());
                if (!updated.equals(ax)) {
                    if (!newProp.equals(ax.getProperty()) && !newProp.isBuiltIn()
                            && !ont.isDeclared(newProp)
                            && (!effectiveClosure.contains(ont) || !isDeclaredAnywhere(effectiveClosure, newProp))
                            && declaredProps.add(newProp)) {
                        changes.add(new AddAxiom(ont, df.getOWLDeclarationAxiom(newProp)));
                    }
                    changes.add(new RemoveAxiom(ont, ax));
                    if (!ont.containsAxiom(updated) && queuedAdds.add(updated)) {
                        changes.add(new AddAxiom(ont, updated));
                    }
                    normalizedAxioms++;
                }
            }
        }

        int removed = 0;
        int added = 0;
        for (OWLOntologyChange c : changes) {
            if (c.isRemoveAxiom()) removed++;
            else if (c.isAddAxiom()) added++;
        }
        return new AnnotationNormalizeResult(
                List.copyOf(changes),
                normalizedAxioms,
                removed,
                added,
                affectedOntologyLabels(changes),
                List.of());
    }
}
