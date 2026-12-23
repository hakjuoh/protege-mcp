package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;

import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * High-level curation macros ({@code create_term}, {@code create_terms}, {@code create_property},
 * {@code create_properties}, {@code deprecate_entity}, and {@code move_class}). Each tool applies
 * its whole edit as one undoable transaction via {@link OWLModelManager#applyChanges}.
 */
public final class CurationTools {

    private CurationTools() {
    }

    /**
     * Fallback "term replaced by" annotation property for {@code deprecate_entity} when the caller
     * does not name one via {@code replaced_by_property} and the active ontology closure does not
     * declare its own replacement property (DCMI {@code dcterms:isReplacedBy}).
     */
    static final IRI TERM_REPLACED_BY = IRI.create(EntityVocabulary.DCTERMS_IS_REPLACED_BY);

    static final ChangeSetRecipe CREATE_TERMS_RECIPE = (mm, replay) -> CurationBatchBuilder.planTerms(
            mm,
            Tools.objList(replay, "terms"),
            Tools.optBool(replay, "strict", false),
            Tools.optString(replay, "namespace"),
            Tools.optString(replay, "definition_property"),
            Tools.optBool(replay, "make_siblings_disjoint", false),
            true);

    static final ChangeSetRecipe CREATE_PROPERTIES_RECIPE =
            (mm, replay) -> CurationBatchBuilder.planProperties(
                    mm,
                    Tools.objList(replay, "properties"),
                    Tools.optBool(replay, "strict", false),
                    Tools.optString(replay, "namespace"),
                    Tools.optString(replay, "definition_property"),
                    Tools.optString(replay, "property_type"),
                    true);

    static final ChangeSetRecipe MOVE_CLASS_RECIPE = ChangeSetRecipe.of(
            (mm, replay) -> CurationDeprecateMoveTools.planMoveClass(
                    mm,
                    Tools.reqString(replay, "entity"),
                    Tools.optString(replay, "new_parent"),
                    Tools.optBool(replay, "keep_other_parents", false),
                    Tools.optBool(replay, "strict", false)),
            (mm, entry) -> {
                if (entry.plannerArguments == null) return;
                String clsIri = Tools.optString(entry.plannerArguments, "entity_iri");
                String supIri = Tools.optString(entry.plannerArguments, "new_parent_iri");
                if (clsIri != null) {
                    RefactorTools.emitCompensatingSignal(mm, "parent_reassigned", clsIri,
                            supIri != null
                                    ? Map.of("action", "move_class", "superseded_by", supIri)
                                    : Map.of("action", "move_class"));
                }
            });

    static final ChangeSetRecipe DEPRECATE_ENTITY_RECIPE = ChangeSetRecipe.of(
            CurationDeprecateMoveTools::planDeprecate,
            (mm, entry) -> {
                if (entry.plannerArguments == null) return;
                String targetIri = Tools.optString(entry.plannerArguments, "entity_iri");
                String replacedBy = Tools.optString(entry.plannerArguments, "replaced_by_iri");
                if (targetIri != null) {
                    RefactorTools.emitCompensatingSignal(mm, "term_deprecated", targetIri,
                            replacedBy != null
                                    ? Map.of("action", "deprecate_entity", "superseded_by", replacedBy)
                                    : Map.of("action", "deprecate_entity"));
                }
            });

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("create_term",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    boolean strict = Tools.optBool(a, "strict", false);
                    return WriteTools.write(ctx, ex, "create_term " + WriteTools.summaryName(a),
                            mm -> CurationBatchBuilder.createSingleTerm(mm, a, strict));
                });

        tools.tool("create_terms",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    List<Map<String, Object>> termSpecs = Tools.objList(a, "terms");
                    if (termSpecs.isEmpty()) {
                        return Tools.error("Provide at least one term in 'terms' (each: 'name' plus "
                                + "optional iri/namespace/label/definition/parents/equivalent_to/...).");
                    }
                    boolean preview = Tools.optBool(a, "preview", false);
                    if (preview && termSpecs.size() > ChangePlanner.MAX_OPERATIONS) {
                        return Tools.error("terms exceeds the preview maximum of "
                                + ChangePlanner.MAX_OPERATIONS + " items.");
                    }
                    boolean strict = Tools.optBool(a, "strict", false);
                    boolean makeSiblingsDisjoint = Tools.optBool(a, "make_siblings_disjoint", false);
                    String defaultNamespace = Tools.optString(a, "namespace");
                    String defaultDefProp = Tools.optString(a, "definition_property");
                    String verify = ApplyVerify.normalizeMode(Tools.optString(a, "verify"));
                    if (preview) {
                        if (!ApplyVerify.MODE_NONE.equals(verify)) {
                            return Tools.error("preview=true cannot be combined with verify; isolated "
                                    + "change-set preflight replaces post-apply verification.");
                        }
                        Map<String, Object> replay = new LinkedHashMap<>();
                        replay.put("terms", termSpecs);
                        replay.put("strict", strict);
                        if (makeSiblingsDisjoint) {
                            replay.put("make_siblings_disjoint", true);
                        }
                        if (defaultNamespace != null) {
                            replay.put("namespace", defaultNamespace);
                        }
                        if (defaultDefProp != null) {
                            replay.put("definition_property", defaultDefProp);
                        }
                        return ChangeSetTools.previewPrepared(ctx, a,
                                mm -> CurationBatchBuilder.planTerms(mm, termSpecs, strict,
                                        defaultNamespace, defaultDefProp, makeSiblingsDisjoint, true),
                                CREATE_TERMS_RECIPE, replay);
                    }
                    String summary = "create_terms (" + termSpecs.size() + ")"
                            + (ApplyVerify.MODE_NONE.equals(verify) ? "" : " (verify=" + verify + ")");
                    if (ApplyVerify.MODE_NONE.equals(verify)) {
                        return WriteTools.write(ctx, ex, summary, mm -> CurationBatchBuilder.asResult(
                                CurationBatchBuilder.createTermsBatch(mm, termSpecs, strict,
                                        defaultNamespace, defaultDefProp, makeSiblingsDisjoint)));
                    }
                    Integer requestedTimeout = ChangeSetTools.requestedTimeout(a);
                    int timeout = requestedTimeout == null ? 60_000 : requestedTimeout;
                    return ApplyVerify.verifiedApply(ctx, ex, verify, timeout, summary, "create_terms",
                            mm -> CurationBatchBuilder.createTermsBatch(mm, termSpecs, strict,
                                    defaultNamespace, defaultDefProp, makeSiblingsDisjoint));
                });

        tools.tool("create_property",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    boolean strict = Tools.optBool(a, "strict", false);
                    String type = CurationBatchBuilder.propertyType(a);
                    return WriteTools.write(ctx, ex,
                            "create_property " + type + " " + WriteTools.summaryName(a),
                            mm -> CurationBatchBuilder.createSingleProperty(mm, a, type, strict));
                });

        tools.tool("create_properties",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    List<Map<String, Object>> specs = Tools.objList(a, "properties");
                    if (specs.isEmpty()) {
                        return Tools.error("Provide at least one property in 'properties'.");
                    }
                    boolean preview = Tools.optBool(a, "preview", false);
                    if (preview && specs.size() > ChangePlanner.MAX_OPERATIONS) {
                        return Tools.error("properties exceeds the preview maximum of "
                                + ChangePlanner.MAX_OPERATIONS + " items.");
                    }
                    boolean strict = Tools.optBool(a, "strict", false);
                    String defNs = Tools.optString(a, "namespace");
                    String defDef = Tools.optString(a, "definition_property");
                    String defType = Tools.optString(a, "property_type");
                    String verify = ApplyVerify.normalizeMode(Tools.optString(a, "verify"));
                    if (preview) {
                        if (!ApplyVerify.MODE_NONE.equals(verify)) {
                            return Tools.error("preview=true cannot be combined with verify; isolated "
                                    + "change-set preflight replaces post-apply verification.");
                        }
                        Map<String, Object> replay = new LinkedHashMap<>();
                        replay.put("properties", specs);
                        replay.put("strict", strict);
                        if (defNs != null) {
                            replay.put("namespace", defNs);
                        }
                        if (defDef != null) {
                            replay.put("definition_property", defDef);
                        }
                        if (defType != null) {
                            replay.put("property_type", defType);
                        }
                        return ChangeSetTools.previewPrepared(ctx, a,
                                mm -> CurationBatchBuilder.planProperties(
                                        mm, specs, strict, defNs, defDef, defType, true),
                                CREATE_PROPERTIES_RECIPE, replay);
                    }
                    String summary = "create_properties (" + specs.size() + ")"
                            + (ApplyVerify.MODE_NONE.equals(verify) ? "" : " (verify=" + verify + ")");
                    if (ApplyVerify.MODE_NONE.equals(verify)) {
                        return WriteTools.write(ctx, ex, summary, mm -> CurationBatchBuilder.asResult(
                                CurationBatchBuilder.createPropertiesBatch(
                                        mm, specs, strict, defNs, defDef, defType)));
                    }
                    Integer requestedTimeout = ChangeSetTools.requestedTimeout(a);
                    int timeout = requestedTimeout == null ? 60_000 : requestedTimeout;
                    return ApplyVerify.verifiedApply(ctx, ex, verify, timeout, summary, "create_properties",
                            mm -> CurationBatchBuilder.createPropertiesBatch(
                                    mm, specs, strict, defNs, defDef, defType));
                });

        tools.tool("deprecate_entity",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entityRef = Tools.reqString(a, "entity");
                    boolean stripLogical = Tools.optBool(a, "strip_logical_axioms", false);
                    boolean migrateRefs = Tools.optBool(a, "migrate_references", false);
                    boolean copyAnnotations = Tools.optBool(a, "copy_annotations", false);
                    String scope = RefactorTools.normalizeScope(Tools.optString(a, "scope"));
                    if (stripLogical && migrateRefs) {
                        throw new ToolArgException("Cannot combine strip_logical_axioms=true with "
                                + "migrate_references=true; use strip_logical_axioms to drop "
                                + "references or migrate_references to rewrite them to replaced_by.");
                    }
                    String labelPrefix = Tools.optString(a, "label_prefix");
                    if (Tools.optBool(a, "preview", false)) {
                        return CurationDeprecateMoveTools.previewDeprecate(ctx, a, entityRef,
                                stripLogical, migrateRefs, copyAnnotations, scope, labelPrefix);
                    }
                    return WriteTools.write(ctx, ex, "deprecate " + entityRef,
                            mm -> CurationDeprecateMoveTools.applyDeprecate(mm, a, entityRef,
                                    stripLogical, migrateRefs, copyAnnotations, scope, labelPrefix));
                });

        tools.tool("move_class",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entityRef = Tools.reqString(a, "entity");
                    String newParentRef = Tools.optString(a, "new_parent");
                    boolean keepOthers = Tools.optBool(a, "keep_other_parents", false);
                    boolean strict = Tools.optBool(a, "strict", false);
                    if (Tools.optBool(a, "preview", false)) {
                        return CurationDeprecateMoveTools.previewMoveClass(
                                ctx, a, entityRef, newParentRef, keepOthers, strict);
                    }
                    return WriteTools.write(ctx, ex, "move_class " + entityRef,
                            mm -> CurationDeprecateMoveTools.applyMoveClass(
                                    mm, entityRef, newParentRef, keepOthers, strict));
                });
    }

    // ------------------------------------------------------------------ Delegating seams

    static List<OWLOntologyChange> termAxioms(OWLDataFactory df, OWLOntology ont, OWLClass cls,
            List<OWLClassExpression> parents, List<OWLClassExpression> equivalents,
            OWLAnnotationProperty defProp, String defText, String defLang, Set<OWLAnnotation> extra) {
        return CurationBatchBuilder.termAxioms(df, ont, cls, parents, equivalents,
                defProp, defText, defLang, extra);
    }

    static List<OWLOntologyChange> deprecationChanges(OWLDataFactory df, OWLOntology ont,
            OWLEntity target, IRI replacedBy, OWLAnnotationProperty replacedByProp,
            Set<OWLAnnotation> extra) {
        return deprecationChanges(df, ont, target, replacedBy, replacedByProp, extra, false, null);
    }

    static List<OWLOntologyChange> deprecationChanges(OWLDataFactory df, OWLOntology ont,
            OWLEntity target, IRI replacedBy, OWLAnnotationProperty replacedByProp,
            Set<OWLAnnotation> extra, boolean stripLogicalAxioms, String labelPrefix) {
        return deprecationChanges(df, ont, target, replacedBy, replacedByProp, extra,
                stripLogicalAxioms, false, Set.of(ont), labelPrefix);
    }

    static List<OWLOntologyChange> deprecationChanges(OWLDataFactory df, OWLOntology ont,
            OWLEntity target, IRI replacedBy, OWLAnnotationProperty replacedByProp,
            Set<OWLAnnotation> extra, boolean stripLogicalAxioms, boolean migrateReferences,
            Set<OWLOntology> scopeOntologies, String labelPrefix) {
        return deprecationChanges(df, ont, target, replacedBy, replacedByProp, extra,
                stripLogicalAxioms, migrateReferences, scopeOntologies, labelPrefix, false);
    }

    static List<OWLOntologyChange> deprecationChanges(OWLDataFactory df, OWLOntology ont,
            OWLEntity target, IRI replacedBy, OWLAnnotationProperty replacedByProp,
            Set<OWLAnnotation> extra, boolean stripLogicalAxioms, boolean migrateReferences,
            Set<OWLOntology> scopeOntologies, String labelPrefix, boolean copyAnnotations) {
        return CurationDeprecateMoveTools.deprecationChanges(df, ont, target, replacedBy,
                replacedByProp, extra, stripLogicalAxioms, migrateReferences, scopeOntologies,
                labelPrefix, copyAnnotations);
    }

    static void copyNonDeprecationAnnotations(List<OWLOntologyChange> changes, OWLDataFactory df,
            OWLOntology ont, OWLEntity target, IRI replacedBy,
            OWLAnnotationProperty replacedByProp, Set<OWLOntology> effectiveScope) {
        CurationDeprecateMoveTools.copyNonDeprecationAnnotations(
                changes, df, ont, target, replacedBy, replacedByProp, effectiveScope);
    }

    static ChangePlanner.Plan planDeprecate(OWLModelManager mm, Map<String, Object> a) {
        return CurationDeprecateMoveTools.planDeprecate(mm, a);
    }

    static ChangePlanner.Plan planMoveClass(OWLModelManager mm, String entityRef,
            String newParentRef, boolean keepOthers) {
        return CurationDeprecateMoveTools.planMoveClass(mm, entityRef, newParentRef, keepOthers, false);
    }

    static ChangePlanner.Plan planMoveClass(OWLModelManager mm, String entityRef,
            String newParentRef, boolean keepOthers, boolean strict) {
        return CurationDeprecateMoveTools.planMoveClass(mm, entityRef, newParentRef, keepOthers, strict);
    }

    static List<OWLOntologyChange> moveClassChanges(OWLDataFactory df, OWLOntology ont, OWLClass cls,
            OWLClassExpression newParent, boolean keepOthers) {
        return CurationDeprecateMoveTools.moveClassChanges(df, ont, cls, newParent, keepOthers);
    }

    static CallToolResult applyCuration(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, OWLEntity created, Tools.Json result) {
        return CurationBatchBuilder.applyCuration(mm, ont, changes, strict, created, result);
    }

    static Map<String, Object> withDefaults(Map<String, Object> spec, String defaultNamespace,
            String defaultDefProp) {
        return CurationBatchBuilder.withDefaults(spec, defaultNamespace, defaultDefProp);
    }

    static Map<String, Object> withDefaults(Map<String, Object> spec, String defaultNamespace,
            String defaultDefProp, String defaultPropertyType) {
        return CurationBatchBuilder.withDefaults(
                spec, defaultNamespace, defaultDefProp, defaultPropertyType);
    }

    static Object createTermsBatch(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp) {
        return CurationBatchBuilder.createTermsBatch(
                mm, termSpecs, strict, defaultNamespace, defaultDefProp, false);
    }

    static Object createTermsBatch(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint) {
        return CurationBatchBuilder.createTermsBatch(
                mm, termSpecs, strict, defaultNamespace, defaultDefProp, makeSiblingsDisjoint);
    }

    static ChangePlanner.Plan planTerms(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp) {
        return CurationBatchBuilder.planTerms(
                mm, termSpecs, strict, defaultNamespace, defaultDefProp, false, false);
    }

    static ChangePlanner.Plan planTerms(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint) {
        return CurationBatchBuilder.planTerms(
                mm, termSpecs, strict, defaultNamespace, defaultDefProp, makeSiblingsDisjoint, false);
    }

    static ChangePlanner.Plan planTerms(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint, boolean preview) {
        return CurationBatchBuilder.planTerms(
                mm, termSpecs, strict, defaultNamespace, defaultDefProp, makeSiblingsDisjoint, preview);
    }

    static Object createPropertiesBatch(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType) {
        return CurationBatchBuilder.createPropertiesBatch(mm, specs, strict, defNs, defDef, defType);
    }

    static ChangePlanner.Plan planProperties(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType) {
        return CurationBatchBuilder.planProperties(mm, specs, strict, defNs, defDef, defType, false);
    }

    static ChangePlanner.Plan planProperties(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType, boolean preview) {
        return CurationBatchBuilder.planProperties(mm, specs, strict, defNs, defDef, defType, preview);
    }

    static CallToolResult applyBatchCuration(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created) {
        return CurationBatchBuilder.applyBatchCuration(mm, ont, changes, strict, createdSet, created);
    }

    static Object applyBatchCurationData(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created) {
        return CurationBatchBuilder.applyBatchCurationData(
                mm, ont, changes, strict, createdSet, created, Set.of());
    }

    static Object applyBatchCurationData(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created, Set<OWLOntologyChange> creationMetadata) {
        return CurationBatchBuilder.applyBatchCurationData(
                mm, ont, changes, strict, createdSet, created, creationMetadata);
    }

    static OWLAxiom objectCharacteristicAxiom(OWLDataFactory df, String name, OWLObjectProperty p) {
        return CurationBatchBuilder.objectCharacteristicAxiom(df, name, p);
    }

    static OWLAxiom dataCharacteristicAxiom(OWLDataFactory df, String name, OWLDataProperty p) {
        return CurationBatchBuilder.dataCharacteristicAxiom(df, name, p);
    }

    /**
     * Change list that additionally records the intended resolution sequence — every axiom a spec
     * resolved to, before the already-asserted filter drops it from the change list.
     */
    static final class CurationChanges extends ArrayList<OWLOntologyChange> {
        private static final long serialVersionUID = 1L;
        private final List<String> resolution = new ArrayList<>();
        private final Set<OWLOntologyChange> creationMetadata = new LinkedHashSet<>();

        void addIntended(OWLOntology ont, OWLAxiom ax) {
            resolution.add("add" + ChangePlanner.RESOLVED_SEPARATOR + ax);
            if (!ont.containsAxiom(ax)) {
                super.add(new AddAxiom(ont, ax));
            }
        }

        void addUnrecorded(Collection<? extends OWLOntologyChange> extra) {
            creationMetadata.addAll(extra);
            super.addAll(extra);
        }

        boolean isCreationMetadata(OWLOntologyChange change) {
            return creationMetadata.contains(change);
        }

        Set<OWLOntologyChange> creationMetadata() {
            return Set.copyOf(creationMetadata);
        }

        @Override
        public boolean add(OWLOntologyChange change) {
            record(change);
            return super.add(change);
        }

        @Override
        public boolean addAll(Collection<? extends OWLOntologyChange> other) {
            if (other instanceof CurationChanges nested) {
                resolution.addAll(nested.resolution);
                creationMetadata.addAll(nested.creationMetadata);
                boolean changed = false;
                for (OWLOntologyChange change : other) {
                    changed |= super.add(change);
                }
                return changed;
            }
            boolean changed = false;
            for (OWLOntologyChange change : other) {
                changed |= add(change);
            }
            return changed;
        }

        private void record(OWLOntologyChange change) {
            if (change.isAxiomChange()) {
                resolution.add((change.isAddAxiom() ? "add" : "remove")
                        + ChangePlanner.RESOLVED_SEPARATOR + change.getAxiom());
            }
        }

        List<String> resolution() {
            return List.copyOf(resolution);
        }
    }

    enum ObjectPropertyCharacteristic {
        FUNCTIONAL,
        INVERSE_FUNCTIONAL,
        TRANSITIVE,
        SYMMETRIC,
        ASYMMETRIC,
        REFLEXIVE,
        IRREFLEXIVE;

        static ObjectPropertyCharacteristic parse(String name) {
            return switch (name.trim().toLowerCase(Locale.ROOT)) {
                case "functional" -> FUNCTIONAL;
                case "inverse_functional" -> INVERSE_FUNCTIONAL;
                case "transitive" -> TRANSITIVE;
                case "symmetric" -> SYMMETRIC;
                case "asymmetric" -> ASYMMETRIC;
                case "reflexive" -> REFLEXIVE;
                case "irreflexive" -> IRREFLEXIVE;
                default -> throw new ToolArgException("Unknown object property characteristic '" + name
                        + "'. Use functional, inverse_functional, transitive, symmetric, asymmetric, "
                        + "reflexive or irreflexive.");
            };
        }

        OWLAxiom toAxiom(OWLDataFactory df, OWLObjectProperty p) {
            return switch (this) {
                case FUNCTIONAL -> df.getOWLFunctionalObjectPropertyAxiom(p);
                case INVERSE_FUNCTIONAL -> df.getOWLInverseFunctionalObjectPropertyAxiom(p);
                case TRANSITIVE -> df.getOWLTransitiveObjectPropertyAxiom(p);
                case SYMMETRIC -> df.getOWLSymmetricObjectPropertyAxiom(p);
                case ASYMMETRIC -> df.getOWLAsymmetricObjectPropertyAxiom(p);
                case REFLEXIVE -> df.getOWLReflexiveObjectPropertyAxiom(p);
                case IRREFLEXIVE -> df.getOWLIrreflexiveObjectPropertyAxiom(p);
            };
        }
    }
}
