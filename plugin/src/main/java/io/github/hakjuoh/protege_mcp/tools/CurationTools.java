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

import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerExplanationToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * High-level curation macros ({@code create_term}, {@code create_terms}, {@code create_property},
 * {@code create_properties}, {@code deprecate_entity}, and {@code move_class}). Each tool applies
 * its whole edit as one undoable transaction via {@link OWLModelManager#applyChanges}.
 */
public final class CurationTools {

    private final ToolContext ctx;

    CurationTools(ToolContext ctx) {
        this.ctx = ctx;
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
                    Tools.optBool(replay, "strict", false)));

    static final ChangeSetRecipe DEPRECATE_ENTITY_RECIPE = ChangeSetRecipe.of(
            CurationDeprecateMoveTools::planDeprecate);

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new CurationTools(ctx));
    }

    // ---- Inputs ----

    record TermSpecInput(
            @Param(description = "Short name — the IRI local part when minting, and the default label. Optional when a full 'iri' is given.")
            String name,
            @Param(description = "Full IRI to use (optional; overrides 'namespace').")
            String iri,
            @Param(description = "Namespace to mint the IRI in: IRI = namespace + name.")
            String namespace,
            @Param(description = "rdfs:label text (default: 'name').")
            String label,
            @JsonProperty("label_lang")
            @Param(description = "Language tag for the rdfs:label, e.g. 'en'.")
            String labelLang,
            @JsonProperty("no_label")
            @Param(description = "Do not add any rdfs:label (default false).")
            Boolean noLabel,
            @Param(description = "Definition text (optional).")
            String definition,
            @JsonProperty("definition_property")
            @Param(description = "Annotation property for the definition.")
            String definitionProperty,
            @JsonProperty("definition_lang")
            @Param(description = "Language tag for the definition literal.")
            String definitionLang,
            @Param(description = "Superclasses: each a class name, IRI or Manchester class expression.")
            List<String> parents,
            @JsonProperty("equivalent_to")
            @Param(description = "Equivalent class expressions for a defined class (optional).")
            List<String> equivalentTo,
            @Param(description = "Extra annotations (array of {property, value | value_iri, lang, datatype}).")
            List<ReasonerExplanationToolApi.AxiomAnnotationInput> annotations) {
    }

    record CreateTermsInput(
            @Param(required = true, description = "The classes to create; each item is a term field set (only 'name' or a full 'iri' is required).")
            List<TermSpecInput> terms,
            @Param(description = "Default namespace for any term that gives neither its own 'iri' nor 'namespace'.")
            String namespace,
            @JsonProperty("definition_property")
            @Param(description = "Default definition annotation property for any term that omits its own.")
            String definitionProperty,
            @Param(description = "If true, fail instead of minting a brand-new entity from an unrecognized reference (default false).")
            Boolean strict,
            @Param(description = "none (default) | report | rollback.")
            String verify,
            @JsonProperty("timeout_ms")
            @Param(description = "Timeout budget in ms for verify classification or preview preflight (1-3600000; default 60000).")
            Integer timeoutMs,
            @Param(description = "Create a memory-only isolated change-set preview instead of editing (default false).")
            Boolean preview,
            @JsonProperty("policy_path")
            @Param(description = "Optional project policy for preflight.")
            String policyPath,
            @Param(description = "Optional no-policy preview stages (as in preview_change_set).")
            @Items(description = "QC stage.")
            List<String> gates,
            @JsonProperty("ttl_seconds")
            @Param(description = "Preview lifetime in seconds (1-3600; default 900).")
            Integer ttlSeconds,
            @JsonProperty("include_impact")
            @Param(description = "none or asserted (default asserted).")
            String includeImpact,
            @JsonProperty("make_siblings_disjoint")
            @Param(description = "When true, assert pairwise DisjointClasses axioms among newly created classes sharing a named superclass (default false).")
            Boolean makeSiblingsDisjoint) {
    }

    record PropertySpecInput(
            @Param(description = "Short name — the IRI local part when minting, and the default label.")
            String name,
            @JsonProperty("property_type")
            @Param(description = "object (default) | data.")
            String propertyType,
            @Param(description = "Full IRI to use (optional; overrides 'namespace').")
            String iri,
            @Param(description = "Namespace to mint the IRI in: IRI = namespace + name.")
            String namespace,
            @Param(description = "rdfs:label text (default: 'name').")
            String label,
            @JsonProperty("label_lang")
            @Param(description = "Language tag for the rdfs:label.")
            String labelLang,
            @JsonProperty("no_label")
            @Param(description = "Do not add any rdfs:label (default false).")
            Boolean noLabel,
            @Param(description = "Definition text (optional).")
            String definition,
            @JsonProperty("definition_property")
            @Param(description = "Annotation property for the definition.")
            String definitionProperty,
            @JsonProperty("definition_lang")
            @Param(description = "Language tag for the definition literal.")
            String definitionLang,
            @Param(description = "Domain class expression (name, IRI or Manchester; optional).")
            String domain,
            @Param(description = "Range: class expression for object property, or datatype / Manchester data range for data property.")
            String range,
            @JsonProperty("super_properties")
            @Param(description = "Super-properties this is a subproperty of (optional).")
            List<String> superProperties,
            @Param(description = "Property characteristics to assert (optional).")
            List<String> characteristics,
            @JsonProperty("inverse_of")
            @Param(description = "Inverse object property (object properties only; optional).")
            String inverseOf,
            @Param(description = "Extra annotations (array of {property, value | value_iri, lang, datatype}).")
            List<ReasonerExplanationToolApi.AxiomAnnotationInput> annotations) {
    }

    record CreatePropertiesInput(
            @Param(required = true, description = "The properties to create; each item is a property field set (only 'name' or a full 'iri' is required).")
            List<PropertySpecInput> properties,
            @Param(description = "Default namespace for any item that gives neither its own 'iri' nor 'namespace'.")
            String namespace,
            @JsonProperty("definition_property")
            @Param(description = "Default definition annotation property for any item that omits its own.")
            String definitionProperty,
            @JsonProperty("property_type")
            @Param(description = "Default property_type (object|data) for any item that omits its own (else object).")
            String propertyType,
            @Param(description = "If true, fail instead of minting a brand-new entity from an unrecognized reference (default false).")
            Boolean strict,
            @Param(description = "none (default) | report | rollback.")
            String verify,
            @JsonProperty("timeout_ms")
            @Param(description = "Timeout budget in ms for verify classification or preview preflight (1-3600000; default 60000).")
            Integer timeoutMs,
            @Param(description = "Create a memory-only isolated change-set preview instead of editing (default false).")
            Boolean preview,
            @JsonProperty("policy_path")
            @Param(description = "Optional project policy for preflight.")
            String policyPath,
            @Param(description = "Optional no-policy preview stages (as in preview_change_set).")
            @Items(description = "QC stage.")
            List<String> gates,
            @JsonProperty("ttl_seconds")
            @Param(description = "Preview lifetime in seconds (1-3600; default 900).")
            Integer ttlSeconds,
            @JsonProperty("include_impact")
            @Param(description = "none or asserted (default asserted).")
            String includeImpact) {
    }

    record DeprecateEntityInput(
            @Param(required = true, description = "Term to deprecate: an IRI or display name.")
            String entity,
            @JsonProperty("replaced_by")
            @Param(description = "Replacement term: an IRI or display name (optional).")
            String replacedBy,
            @JsonProperty("replaced_by_property")
            @Param(description = "Annotation property for the replacement pointer (defaults to closure replacement property, else dcterms:isReplacedBy).")
            String replacedByProperty,
            @Param(description = "Extra annotations to add (e.g. a change note).")
            List<ReasonerExplanationToolApi.AxiomAnnotationInput> annotations,
            @JsonProperty("strip_logical_axioms")
            @Param(description = "Also remove logical axioms referencing the deprecated entity (default false).")
            Boolean stripLogicalAxioms,
            @JsonProperty("label_prefix")
            @Param(description = "Optional prefix (e.g. 'obsolete ') to prepend to existing preferred labels.")
            String labelPrefix,
            @Param(description = "Dry-run in isolated ChangeSet preflight and return change_set_id without mutating (default false).")
            Boolean preview,
            @JsonProperty("migrate_references")
            @Param(description = "Rewrite logical axiom references from the deprecated entity to replaced_by. Cannot be combined with strip_logical_axioms=true. Default false.")
            Boolean migrateReferences,
            @JsonProperty("copy_annotations")
            @Param(description = "Copy non-deprecation annotations from the deprecated entity to replaced_by. Default false.")
            Boolean copyAnnotations,
            @Param(enumValues = {"active", "imports_closure", "loaded"},
                    description = "Scope for strip_logical_axioms, migrate_references, or copy_annotations: active (default), imports_closure, or loaded.")
            String scope) {
    }

    record MoveClassInput(
            @Param(required = true, description = "Class to move: an IRI or display name.")
            String entity,
            @JsonProperty("new_parent")
            @Param(description = "New superclass: a class name, IRI or Manchester class expression (omit to detach to a root).")
            String newParent,
            @JsonProperty("keep_other_parents")
            @Param(description = "Add new_parent without removing existing named superclasses (default false: replace them).")
            Boolean keepOtherParents,
            @Param(description = "If true, fail instead of minting a brand-new class from an unrecognized new_parent (default false).")
            Boolean strict,
            @Param(description = "Dry-run in isolated ChangeSet preflight and return change_set_id without mutating (default false).")
            Boolean preview) {
    }

    @McpTool(
            tool = BuiltInTool.CREATE_TERMS,
            title = "Create Terms",
            description = "Create many classes atomically. The normal reviewed workflow is "
                    + "preview=true, inspect the returned change-set gate, then commit_change_set "
                    + "with the complete returned base_revision. With preview=false this is one "
                    + "direct live undoable transaction and should be used only when the user "
                    + "explicitly requests that bypass. verify=report|rollback is available only "
                    + "for direct mode; rollback undoes a reasoner regression.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public CallToolResult createTerms(CreateTermsInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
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
    }

    @McpTool(
            tool = BuiltInTool.CREATE_PROPERTIES,
            title = "Create Properties",
            description = "Create many object/data properties atomically. The normal reviewed "
                    + "workflow is preview=true, inspect the returned change-set gate, then "
                    + "commit_change_set with the complete returned base_revision. With "
                    + "preview=false this is one direct live undoable transaction and should be "
                    + "used only when the user explicitly requests that bypass. "
                    + "verify=report|rollback is available only for direct mode; rollback undoes "
                    + "a reasoner regression.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public CallToolResult createProperties(CreatePropertiesInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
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
    }

    @McpTool(
            tool = BuiltInTool.DEPRECATE_ENTITY,
            title = "Deprecate Entity",
            description = "Deprecate a term (the standard obsolescence pattern) in one undoable "
                    + "step: asserts owl:deprecated true, and optionally records a replaced_by "
                    + "pointer, strips or migrates logical axiom references, copies "
                    + "non-deprecation annotations to replaced_by, and prefixes labels.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public CallToolResult deprecateEntity(DeprecateEntityInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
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
    }

    @McpTool(
            tool = BuiltInTool.MOVE_CLASS,
            title = "Move Class",
            description = "Reparent a class (its subtree follows automatically): removes the "
                    + "class's asserted NAMED superclass axioms and asserts SubClassOf(class, "
                    + "new_parent). Anonymous restriction superclasses are left untouched. Pass "
                    + "keep_other_parents=true to ADD the new parent without removing existing "
                    + "ones; omit new_parent to detach the class to a root. One undoable change.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public CallToolResult moveClass(MoveClassInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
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
