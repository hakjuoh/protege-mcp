package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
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
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.vocab.OWLRDFVocabulary;

import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalRecord;
import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * High-level curation macros: the multi-axiom modelling moves that are otherwise several low-level
 * {@code add_axiom} / {@code apply_changes} calls. Each tool applies its whole edit as ONE undoable
 * transaction (via {@link OWLModelManager#applyChanges}), so it appears in the GUI and reverts in a
 * single {@code undo_change}, like {@code create_class}.
 *
 * <ul>
 *   <li>{@code create_term} — a class with a label, a definition, an arbitrary annotation suite,
 *       parent(s) (named or a Manchester restriction), and optional equivalent-class (defined-class)
 *       expressions, in one step.</li>
 *   <li>{@code create_terms} — a batch of {@code create_term}s applied as ONE undoable transaction
 *       (term-request intake), with optional shared {@code namespace}/{@code definition_property}
 *       defaults; the whole batch is atomic (all terms or none).</li>
 *   <li>{@code create_property} — an object/data property with a label, definition, domain, range,
 *       super-properties, characteristics (functional, transitive, …) and an inverse, in one step.</li>
 *   <li>{@code deprecate_entity} — the standard obsolescence pattern: {@code owl:deprecated true} plus
 *       an optional "term replaced by" pointer and any extra curation annotations.</li>
 *   <li>{@code move_class} — reparent a class (its subtree follows), replacing its asserted named
 *       superclasses with a new parent.</li>
 * </ul>
 *
 * <p>The change-computation is factored into static, Protégé-free helpers so it is unit-tested on a
 * hand-built ontology; the tool handlers only resolve name/IRI/Manchester operands (which needs the
 * live Protégé entity finder) before delegating to them.
 */
public final class CurationTools {

    private CurationTools() {
    }

    /**
     * Fallback "term replaced by" annotation property for {@code deprecate_entity} when the caller
     * does not name one via {@code replaced_by_property} and the active ontology closure does not
     * declare its own replacement property (DCMI {@code dcterms:isReplacedBy}).
     */
    static final IRI TERM_REPLACED_BY = IRI.create(
            io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.DCTERMS_IS_REPLACED_BY);

    static final ChangeSetRecipe CREATE_TERMS_RECIPE = (mm, replay) -> planTerms(
            mm,
            Tools.objList(replay, "terms"),
            Tools.optBool(replay, "strict", false),
            Tools.optString(replay, "namespace"),
            Tools.optString(replay, "definition_property"),
            Tools.optBool(replay, "make_siblings_disjoint", false),
            true);

    static final ChangeSetRecipe CREATE_PROPERTIES_RECIPE = (mm, replay) -> planProperties(
            mm,
            Tools.objList(replay, "properties"),
            Tools.optBool(replay, "strict", false),
            Tools.optString(replay, "namespace"),
            Tools.optString(replay, "definition_property"),
            Tools.optString(replay, "property_type"),
            true);

    static final ChangeSetRecipe MOVE_CLASS_RECIPE = ChangeSetRecipe.of(
            (mm, replay) -> planMoveClass(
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
            CurationTools::planDeprecate,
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

    private static OWLAnnotationProperty defaultReplacedByProperty(OWLDataFactory df, OWLOntology ont) {
        String resolved = io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary
                .resolveReplacedByProperty(ont.getImportsClosure(),
                        io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.PolicyHints.NONE);
        return df.getOWLAnnotationProperty(IRI.create(resolved));
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("create_term",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    boolean strict = Tools.optBool(a, "strict", false);
                    return WriteTools.write(ctx, ex, "create_term " + WriteTools.summaryName(a), mm -> {
                        OWLDataFactory df = mm.getOWLDataFactory();
                        OWLOntology ont = mm.getActiveOntology();
                        CurationChanges changes = new CurationChanges();
                        OWLClass cls = (OWLClass) WriteTools.createEntity(mm, "class", a, changes);
                        List<OWLClassExpression> parents = classExprs(mm, a, "parents", "parent", strict);
                        List<OWLClassExpression> equivalents =
                                classExprs(mm, a, "equivalent_to", null, strict);
                        OWLAnnotationProperty defProp = definitionProperty(mm, a, strict);
                        String defText = Tools.optString(a, "definition");
                        String defLang = Tools.optString(a, "definition_lang");
                        Set<OWLAnnotation> extra = Tools.annotationSet(mm, a, "annotations", strict);
                        changes.addAll(termAxioms(df, ont, cls, parents, equivalents,
                                defProp, defText, defLang, extra));
                        return applyCuration(mm, ont, changes, strict, cls, Tools.json());
                    });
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
                                mm -> planTerms(mm, termSpecs, strict, defaultNamespace,
                                        defaultDefProp, makeSiblingsDisjoint, true),
                                CREATE_TERMS_RECIPE, replay);
                    }
                    String summary = "create_terms (" + termSpecs.size() + ")"
                            + (ApplyVerify.MODE_NONE.equals(verify) ? "" : " (verify=" + verify + ")");
                    if (ApplyVerify.MODE_NONE.equals(verify)) {
                        return WriteTools.write(ctx, ex, summary, mm -> asResult(
                                createTermsBatch(mm, termSpecs, strict, defaultNamespace,
                                        defaultDefProp, makeSiblingsDisjoint)));
                    }
                    Integer requestedTimeout = ChangeSetTools.requestedTimeout(a);
                    int timeout = requestedTimeout == null ? 60_000 : requestedTimeout;
                    return ApplyVerify.verifiedApply(ctx, ex, verify, timeout, summary, "create_terms",
                            mm -> createTermsBatch(mm, termSpecs, strict, defaultNamespace,
                                    defaultDefProp, makeSiblingsDisjoint));
                });
        tools.tool("create_property",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    boolean strict = Tools.optBool(a, "strict", false);
                    String type = propertyType(a);
                    return WriteTools.write(ctx, ex, "create_property " + type + " " + WriteTools.summaryName(a), mm -> {
                        OWLDataFactory df = mm.getOWLDataFactory();
                        OWLOntology ont = mm.getActiveOntology();
                        CurationChanges changes = new CurationChanges();
                        OWLEntity prop = WriteTools.createEntity(mm, type + "_property", a, changes);
                        changes.addAll("data".equals(type)
                                ? dataPropertyAxioms(mm, df, ont, (OWLDataProperty) prop, a, strict)
                                : objectPropertyAxioms(mm, df, ont, (OWLObjectProperty) prop, a,
                                        strict));
                        return applyCuration(mm, ont, changes, strict, prop, Tools.json());
                    });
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
                                mm -> planProperties(mm, specs, strict, defNs, defDef, defType, true),
                                CREATE_PROPERTIES_RECIPE, replay);
                    }
                    String summary = "create_properties (" + specs.size() + ")"
                            + (ApplyVerify.MODE_NONE.equals(verify) ? "" : " (verify=" + verify + ")");
                    if (ApplyVerify.MODE_NONE.equals(verify)) {
                        return WriteTools.write(ctx, ex, summary, mm -> asResult(
                                createPropertiesBatch(mm, specs, strict, defNs, defDef, defType)));
                    }
                    Integer requestedTimeout = ChangeSetTools.requestedTimeout(a);
                    int timeout = requestedTimeout == null ? 60_000 : requestedTimeout;
                    return ApplyVerify.verifiedApply(ctx, ex, verify, timeout, summary, "create_properties",
                            mm -> createPropertiesBatch(mm, specs, strict, defNs, defDef, defType));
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
                        return previewDeprecate(ctx, a, entityRef, stripLogical, migrateRefs,
                                copyAnnotations, scope, labelPrefix);
                    }
                    return WriteTools.write(ctx, ex, "deprecate " + entityRef, mm -> {
                        OWLDataFactory df = mm.getOWLDataFactory();
                        OWLOntology ont = mm.getActiveOntology();
                        OWLEntity target = Tools.findEntity(mm, entityRef, true);
                        if (target == null) {
                            return Tools.error("Entity not found: '" + entityRef + "'.");
                        }
                        String rbpRef = Tools.optString(a, "replaced_by_property");
                        OWLAnnotationProperty replacedByProp = rbpRef != null
                                ? Tools.resolveAnnotationProperty(mm, rbpRef)
                                : defaultReplacedByProperty(df, ont);
                        IRI replacedBy = resolveDeprecationReplacedBy(
                                mm, ont, target, a, replacedByProp, migrateRefs, copyAnnotations);
                        Set<OWLOntology> scopeOnts = RefactorTools.resolveScope(mm, scope);
                        Set<OWLAnnotation> extra = Tools.annotationSet(mm, a, "annotations");
                        List<OWLOntologyChange> changes = deprecationChanges(df, ont, target, replacedBy,
                                replacedByProp, extra, stripLogical, migrateRefs, scopeOnts,
                                labelPrefix, copyAnnotations);
                        if (changes.isEmpty()) {
                            Tools.Json res = Tools.json()
                                    .put("deprecated", Tools.entityJson(mm, target))
                                    .put("applied", 0);
                            if (migrateRefs || copyAnnotations || !"active".equals(scope)) {
                                res.put("scope", scope);
                            }
                            if (migrateRefs || !"active".equals(scope)) {
                                res.put("migrated_references", 0);
                            }
                            if (copyAnnotations) {
                                res.put("copied_annotations", 0);
                            }
                            return res.put("note", "Already deprecated with the requested annotations"
                                    + (migrateRefs ? " and no logical references to migrate" : "")
                                    + (copyAnnotations ? " and no annotations to copy" : "")
                                    + " — nothing to change.")
                                    .result();
                        }
                        WriteTools.declareMintedFromChanges(mm, ont, changes, target);
                        mm.applyChanges(changes);
                        RefactorTools.emitCompensatingSignal(mm, "term_deprecated",
                                target.getIRI().toString(),
                                replacedBy == null
                                        ? Map.of("action", "deprecate_entity")
                                        : Map.of("action", "deprecate_entity",
                                                "superseded_by", replacedBy.toString()));
                        Tools.Json res = Tools.json()
                                .put("deprecated", Tools.entityJson(mm, target))
                                .putIfNotNull("replaced_by", replacedBy == null ? null : replacedBy.toString())
                                .put("applied", changes.size());
                        if (migrateRefs || copyAnnotations || !"active".equals(scope)) {
                            res.put("scope", scope)
                                    .put("affected_ontologies",
                                            io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService
                                                    .affectedOntologyLabels(changes));
                        }
                        if (migrateRefs || !"active".equals(scope)) {
                            res.put("migrated_references", countMigratedLogicalRemovals(changes));
                        }
                        if (copyAnnotations) {
                            res.put("copied_annotations", countCopiedAnnotations(changes, replacedBy));
                        }
                        return res.result();
                    });
                });
        tools.tool("move_class",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entityRef = Tools.reqString(a, "entity");
                    String newParentRef = Tools.optString(a, "new_parent");
                    boolean keepOthers = Tools.optBool(a, "keep_other_parents", false);
                    boolean strict = Tools.optBool(a, "strict", false);
                    if (Tools.optBool(a, "preview", false)) {
                        return previewMoveClass(ctx, a, entityRef, newParentRef, keepOthers, strict);
                    }
                    return WriteTools.write(ctx, ex, "move_class " + entityRef, mm -> {
                        OWLDataFactory df = mm.getOWLDataFactory();
                        OWLOntology ont = mm.getActiveOntology();
                        OWLClass cls = requireExistingClass(
                                mm, ont, Tools.resolveClass(mm, entityRef, true), entityRef);
                        OWLClassExpression newParent = newParentRef == null
                                ? null : Tools.resolveClassExpression(mm, newParentRef, strict);
                        if (newParent == null && keepOthers) {
                            return Tools.error("Nothing to do: provide new_parent, or omit "
                                    + "keep_other_parents to detach the class to a root.");
                        }
                        List<OWLOntologyChange> changes = moveClassChanges(df, ont, cls, newParent, keepOthers);
                        int removed = 0;
                        for (OWLOntologyChange ch : changes) {
                            if (ch instanceof RemoveAxiom) {
                                removed++;
                            }
                        }
                        if (changes.isEmpty()) {
                            return Tools.json().put("moved", Tools.entityJson(mm, cls))
                                    .put("removed_parents", 0).put("applied", 0)
                                    .put("note", "No change — the class already has exactly this parent.")
                                    .result();
                        }
                        Set<OWLEntity> minted = mintedByChanges(ont, changes, cls);
                        if (strict && !minted.isEmpty()) {
                            return Tools.error("Refusing to apply (strict): new_parent would mint "
                                    + EntityRendering.renderMinted(mm, minted)
                                    + " — likely a typo'd IRI/name. Fix the reference or set strict=false.");
                        }
                        WriteTools.declareMintedFromChanges(mm, ont, changes, cls);
                        mm.applyChanges(changes);
                        RefactorTools.emitCompensatingSignal(mm, "parent_reassigned",
                                cls.getIRI().toString(),
                                newParent != null && !newParent.isAnonymous()
                                        ? Map.of("action", "move_class",
                                                "superseded_by", newParent.asOWLClass().getIRI().toString())
                                        : Map.of("action", "move_class"));
                        return Tools.json()
                                .put("moved", Tools.entityJson(mm, cls))
                                .putIfNotNull("new_parent", newParent == null ? null
                                        : Tools.renderObject(mm, newParent))
                                .put("removed_parents", removed)
                                .put("applied", changes.size())
                                .putIfNotNull("new_entities", mintedJson(mm, minted))
                                .result();
                    });
                });
    }

    // ================================================================== change builders (Protégé-free)

    /**
     * The axioms for a curated term: parent SubClassOf axioms, an EquivalentClasses axiom for each
     * defined-class expression, a definition annotation, and the extra annotation suite. Pure OWL API.
     */
    static List<OWLOntologyChange> termAxioms(OWLDataFactory df, OWLOntology ont, OWLClass cls,
            List<OWLClassExpression> parents, List<OWLClassExpression> equivalents,
            OWLAnnotationProperty defProp, String defText, String defLang, Set<OWLAnnotation> extra) {
        CurationChanges changes = new CurationChanges();
        for (OWLClassExpression parent : parents) {
            add(changes, ont, df.getOWLSubClassOfAxiom(cls, parent));
        }
        for (OWLClassExpression equiv : equivalents) {
            add(changes, ont, df.getOWLEquivalentClassesAxiom(cls, equiv));
        }
        addAnnotationAxioms(changes, df, ont, cls, defProp, defText, defLang, extra);
        return changes;
    }

    /** Object-property axioms from the create_property operands (resolution needs the model manager). */
    private static List<OWLOntologyChange> objectPropertyAxioms(OWLModelManager mm, OWLDataFactory df,
            OWLOntology ont, OWLObjectProperty prop, Map<String, Object> a, boolean strict) {
        CurationChanges changes = new CurationChanges();
        String domain = Tools.optString(a, "domain");
        if (domain != null) {
            add(changes, ont, df.getOWLObjectPropertyDomainAxiom(prop,
                    Tools.resolveClassExpression(mm, domain, strict)));
        }
        String range = Tools.optString(a, "range");
        if (range != null) {
            add(changes, ont, df.getOWLObjectPropertyRangeAxiom(prop,
                    Tools.resolveClassExpression(mm, range, strict)));
        }
        for (String sup : Tools.stringList(a, "super_properties")) {
            add(changes, ont, df.getOWLSubObjectPropertyOfAxiom(prop,
                    Tools.resolveObjectProperty(mm, sup, strict)));
        }
        for (String ch : Tools.stringList(a, "characteristics")) {
            add(changes, ont, objectCharacteristicAxiom(df, ch, prop));
        }
        String inverse = Tools.optString(a, "inverse_of");
        if (inverse != null) {
            add(changes, ont, df.getOWLInverseObjectPropertiesAxiom(prop,
                    Tools.resolveObjectProperty(mm, inverse, strict)));
        }
        addAnnotationAxioms(changes, df, ont, prop, definitionProperty(mm, a, strict),
                Tools.optString(a, "definition"), Tools.optString(a, "definition_lang"),
                Tools.annotationSet(mm, a, "annotations", strict));
        return changes;
    }

    /** Data-property axioms from the create_property operands (resolution needs the model manager). */
    private static List<OWLOntologyChange> dataPropertyAxioms(OWLModelManager mm, OWLDataFactory df,
            OWLOntology ont, OWLDataProperty prop, Map<String, Object> a, boolean strict) {
        CurationChanges changes = new CurationChanges();
        String domain = Tools.optString(a, "domain");
        if (domain != null) {
            add(changes, ont, df.getOWLDataPropertyDomainAxiom(prop,
                    Tools.resolveClassExpression(mm, domain, strict)));
        }
        String range = Tools.optString(a, "range");
        if (range != null) {
            OWLDataRange dr = Tools.resolveDataRange(mm, range, strict);
            add(changes, ont, df.getOWLDataPropertyRangeAxiom(prop, dr));
        }
        for (String sup : Tools.stringList(a, "super_properties")) {
            add(changes, ont, df.getOWLSubDataPropertyOfAxiom(prop,
                    Tools.resolveDataProperty(mm, sup, strict)));
        }
        for (String ch : Tools.stringList(a, "characteristics")) {
            add(changes, ont, dataCharacteristicAxiom(df, ch, prop));
        }
        if (Tools.optString(a, "inverse_of") != null) {
            throw new ToolArgException("inverse_of applies to object properties only; a data property "
                    + "has no inverse.");
        }
        addAnnotationAxioms(changes, df, ont, prop, definitionProperty(mm, a, strict),
                Tools.optString(a, "definition"), Tools.optString(a, "definition_lang"),
                Tools.annotationSet(mm, a, "annotations", strict));
        return changes;
    }

    /**
     * The obsolescence changes for {@code target}: {@code owl:deprecated true}, an optional
     * "term replaced by" pointer, and any extra annotations — each added only if not already present, so
     * re-deprecating is a no-op. Pure OWL API.
     */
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
        List<OWLOntologyChange> changes = new ArrayList<>();
        OWLAnnotationProperty deprecated =
                df.getOWLAnnotationProperty(OWLRDFVocabulary.OWL_DEPRECATED.getIRI());
        add(changes, ont, df.getOWLAnnotationAssertionAxiom(deprecated, target.getIRI(),
                df.getOWLLiteral(true)));
        if (replacedBy != null) {
            add(changes, ont, df.getOWLAnnotationAssertionAxiom(replacedByProp, target.getIRI(),
                    replacedBy));
        }
        for (OWLAnnotation ann : extra) {
            add(changes, ont, df.getOWLAnnotationAssertionAxiom(ann.getProperty(), target.getIRI(),
                    ann.getValue()));
        }
        Set<OWLOntology> effectiveScope = (scopeOntologies == null || scopeOntologies.isEmpty())
                ? Set.of(ont) : scopeOntologies;
        if (stripLogicalAxioms) {
            for (OWLOntology scoped : effectiveScope) {
                for (OWLAxiom ax : scoped.getReferencingAxioms(target)) {
                    if (ax.isLogicalAxiom()) {
                        changes.add(new RemoveAxiom(scoped, ax));
                    }
                }
            }
        } else if (migrateReferences && replacedBy != null) {
            var migrated = io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService
                    .planMigrateDeprecatedReferences(df, effectiveScope, target, replacedBy);
            changes.addAll(migrated.changes());
        }
        if (labelPrefix != null && !labelPrefix.isBlank()) {
            String lowerPrefix = labelPrefix.toLowerCase(Locale.ROOT);
            Set<String> labelProps = io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary
                    .resolveLabelProperties(ont.getImportsClosure(),
                            io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.PolicyHints.NONE);
            for (var ax : ont.getAnnotationAssertionAxioms(target.getIRI())) {
                if (io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.isLabelProperty(
                        ax.getProperty(), labelProps)
                        && ax.getValue() instanceof OWLLiteral lit) {
                    String val = lit.getLiteral();
                    if (!val.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                        changes.add(new RemoveAxiom(ont, ax));
                        OWLLiteral updated = lit.hasLang()
                                ? df.getOWLLiteral(labelPrefix + val, lit.getLang())
                                : df.getOWLLiteral(labelPrefix + val);
                        changes.add(new AddAxiom(ont,
                                df.getOWLAnnotationAssertionAxiom(
                                        ax.getProperty(), target.getIRI(), updated, ax.getAnnotations())));
                    }
                }
            }
        }
        if (copyAnnotations && replacedBy != null) {
            copyNonDeprecationAnnotations(
                    changes, df, ont, target, replacedBy, replacedByProp, effectiveScope);
        }
        return changes;
    }

    static void copyNonDeprecationAnnotations(
            List<OWLOntologyChange> changes,
            OWLDataFactory df,
            OWLOntology ont,
            OWLEntity target,
            IRI replacedBy,
            OWLAnnotationProperty replacedByProp,
            Set<OWLOntology> effectiveScope) {
        Set<String> labelProps = io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary
                .resolveLabelProperties(ont.getImportsClosure(),
                        io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.PolicyHints.NONE);
        record PropVal(IRI prop, OWLAnnotationValue val) {}
        Set<PropVal> existingOnTarget = new LinkedHashSet<>();
        Set<IRI> replacementLabelPropIris = new LinkedHashSet<>();
        Set<IRI> replacementPropIris = new LinkedHashSet<>();
        // What the replacement already carries is judged over the whole imports closure (plus the copy scope):
        // replacing a local term by an imported reference term is the common case, and its label/definition
        // live in the import. Only where the new axioms land depends on the scope.
        Set<OWLOntology> existenceScope = new LinkedHashSet<>(ont.getImportsClosure());
        existenceScope.addAll(effectiveScope);
        for (OWLOntology scoped : existenceScope) {
            for (OWLAnnotationAssertionAxiom ax : scoped.getAnnotationAssertionAxioms(replacedBy)) {
                existingOnTarget.add(new PropVal(ax.getProperty().getIRI(), ax.getValue()));
                replacementPropIris.add(ax.getProperty().getIRI());
                if (io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.isLabelProperty(
                        ax.getProperty(), labelProps)) {
                    replacementLabelPropIris.add(ax.getProperty().getIRI());
                }
            }
        }
        List<OWLOntology> orderedScope = new ArrayList<>(effectiveScope);
        orderedScope.sort((a, b) -> a.getOntologyID().toString().compareTo(b.getOntologyID().toString()));
        for (OWLOntology scoped : orderedScope) {
            List<OWLAnnotationAssertionAxiom> sourceAnns =
                    new ArrayList<>(scoped.getAnnotationAssertionAxioms(target.getIRI()));
            sourceAnns.sort((a, b) -> a.toString().compareTo(b.toString()));
            for (OWLAnnotationAssertionAxiom ax : sourceAnns) {
                IRI propIri = ax.getProperty().getIRI();
                if (propIri.equals(OWLRDFVocabulary.OWL_DEPRECATED.getIRI())
                        || propIri.equals(replacedByProp.getIRI())) {
                    continue;
                }
                if (io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.isLabelProperty(
                        ax.getProperty(), labelProps)
                        && replacementLabelPropIris.contains(propIri)) {
                    continue;
                }
                // A definition is single-valued in spirit: do not stack a second one on a replacement that
                // already carries a definition under the same property.
                if (io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.DEDICATED_DEFINITION_PROPERTIES
                                .contains(propIri.toString())
                        && replacementPropIris.contains(propIri)) {
                    continue;
                }
                PropVal key = new PropVal(propIri, ax.getValue());
                if (!existingOnTarget.add(key)) {
                    continue;
                }
                changes.add(new AddAxiom(scoped, df.getOWLAnnotationAssertionAxiom(
                        ax.getProperty(), replacedBy, ax.getValue(), ax.getAnnotations())));
            }
        }
    }

    private static boolean existsInClosure(OWLOntology ont, IRI iri) {
        for (OWLOntology o : ont.getImportsClosure()) {
            if (o.containsEntityInSignature(iri)) {
                return true;
            }
        }
        return false;
    }

    private static IRI resolveDeprecationReplacedBy(
            OWLModelManager mm, OWLOntology ont, OWLEntity target, Map<String, Object> a,
            OWLAnnotationProperty replacedByProp, boolean migrateRefs, boolean copyAnnotations) {
        IRI replacedBy = null;
        String replacedByRef = Tools.optString(a, "replaced_by");
        if (replacedByRef != null) {
            replacedBy = Tools.iriRef(mm, replacedByRef);
        } else if (migrateRefs || copyAnnotations) {
            replacedBy = io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService
                    .discoverReplacedBy(ont.getImportsClosure(), target.getIRI(), replacedByProp);
        }
        if ((migrateRefs || copyAnnotations) && replacedBy == null) {
            String flag = migrateRefs ? "migrate_references=true" : "copy_annotations=true";
            throw new ToolArgException(flag + " requires 'replaced_by' (or an "
                    + "existing replaced_by annotation on the entity).");
        }
        if ((migrateRefs || copyAnnotations) && !existsInClosure(ont, replacedBy)) {
            String flag = migrateRefs ? "migrate_references=true" : "copy_annotations=true";
            throw new ToolArgException("replaced_by <" + replacedBy + "> does not exist in the imports "
                    + "closure, so " + flag + " would point references at an undeclared entity (a typo'd "
                    + "IRI?). Declare the replacement first or fix the IRI.");
        }
        if ((migrateRefs || copyAnnotations) && replacedBy.equals(target.getIRI())) {
            throw new ToolArgException(
                    "replaced_by must differ from the deprecated entity's own IRI.");
        }
        return replacedBy;
    }

    private static int countCopiedAnnotations(List<OWLOntologyChange> changes, IRI replacedBy) {
        if (replacedBy == null) {
            return 0;
        }
        int count = 0;
        for (OWLOntologyChange ch : changes) {
            if (ch.isAddAxiom() && ch.getAxiom() instanceof OWLAnnotationAssertionAxiom ax
                    && replacedBy.equals(ax.getSubject())) {
                count++;
            }
        }
        return count;
    }

    private static int countMigratedLogicalRemovals(List<OWLOntologyChange> changes) {
        int count = 0;
        for (OWLOntologyChange ch : changes) {
            if (ch.isRemoveAxiom() && ch.getAxiom().isLogicalAxiom()) {
                count++;
            }
        }
        return count;
    }

    static ChangePlanner.Plan planDeprecate(OWLModelManager mm, Map<String, Object> a) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        String entityRef = Tools.reqString(a, "entity");
        OWLEntity target = Tools.findEntity(mm, entityRef, true);
        if (target == null) {
            throw new ToolArgException("Entity not found: '" + entityRef + "'.");
        }
        boolean stripLogical = Tools.optBool(a, "strip_logical_axioms", false);
        boolean migrateRefs = Tools.optBool(a, "migrate_references", false);
        boolean copyAnnotations = Tools.optBool(a, "copy_annotations", false);
        if (stripLogical && migrateRefs) {
            throw new ToolArgException("Cannot combine strip_logical_axioms=true with "
                    + "migrate_references=true.");
        }
        String scope = RefactorTools.normalizeScope(Tools.optString(a, "scope"));
        Set<OWLOntology> scopeOnts = RefactorTools.resolveScope(mm, scope);
        String rbpRef = Tools.optString(a, "replaced_by_property");
        OWLAnnotationProperty replacedByProp = rbpRef != null
                ? Tools.resolveAnnotationProperty(mm, rbpRef)
                : defaultReplacedByProperty(df, ont);
        IRI replacedBy = resolveDeprecationReplacedBy(
                mm, ont, target, a, replacedByProp, migrateRefs, copyAnnotations);
        Set<OWLAnnotation> extra = Tools.annotationSet(mm, a, "annotations");
        String labelPrefix = Tools.optString(a, "label_prefix");
        List<OWLOntologyChange> changes = deprecationChanges(df, ont, target, replacedBy,
                replacedByProp, extra, stripLogical, migrateRefs, scopeOnts, labelPrefix,
                copyAnnotations);
        WriteTools.declareMintedFromChanges(mm, ont, changes, target);
        return ChangeSetTools.planFromChanges(mm, changes);
    }

    static ChangePlanner.Plan planMoveClass(OWLModelManager mm, String entityRef,
            String newParentRef, boolean keepOthers) {
        return planMoveClass(mm, entityRef, newParentRef, keepOthers, false);
    }

    static ChangePlanner.Plan planMoveClass(OWLModelManager mm, String entityRef,
            String newParentRef, boolean keepOthers, boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        OWLClass cls = requireExistingClass(
                mm, ont, Tools.resolveClass(mm, entityRef, true), entityRef);
        OWLClassExpression newParent = newParentRef == null
                ? null : Tools.resolveClassExpression(mm, newParentRef, strict);
        if (newParent == null && keepOthers) {
            throw new ToolArgException("Nothing to do: provide new_parent, or omit "
                    + "keep_other_parents to detach the class to a root.");
        }
        List<OWLOntologyChange> changes = moveClassChanges(df, ont, cls, newParent, keepOthers);
        Set<OWLEntity> minted = mintedByChanges(ont, changes, cls);
        if (strict && !minted.isEmpty()) {
            throw new ToolArgException("Refusing to plan (strict): new_parent would mint "
                    + EntityRendering.renderMinted(mm, minted)
                    + " — likely a typo'd IRI/name. Fix the reference or set strict=false.");
        }
        WriteTools.declareMintedFromChanges(mm, ont, changes, cls);
        return ChangeSetTools.planFromChanges(mm, changes);
    }

    private static CallToolResult previewDeprecate(ToolContext ctx, Map<String, Object> a,
            String entityRef, boolean stripLogical, boolean migrateRefs, boolean copyAnnotations,
            String scope, String labelPrefix) {
        record DepMeta(Map<String, Object> extra, String entityIri, String replacedByIri) {}
        DepMeta meta = ctx.access().compute(mm -> {
            OWLDataFactory df = mm.getOWLDataFactory();
            OWLOntology ont = mm.getActiveOntology();
            OWLEntity target = Tools.findEntity(mm, entityRef, true);
            if (target == null) {
                throw new ToolArgException("Entity not found: '" + entityRef + "'.");
            }
            String rbpRef = Tools.optString(a, "replaced_by_property");
            OWLAnnotationProperty replacedByProp = rbpRef != null
                    ? Tools.resolveAnnotationProperty(mm, rbpRef)
                    : defaultReplacedByProperty(df, ont);
            IRI replacedBy = resolveDeprecationReplacedBy(
                    mm, ont, target, a, replacedByProp, migrateRefs, copyAnnotations);
            Set<OWLOntology> scopeOnts = RefactorTools.resolveScope(mm, scope);
            Set<OWLAnnotation> extraAnn = Tools.annotationSet(mm, a, "annotations");
            List<OWLOntologyChange> changes = deprecationChanges(df, ont, target, replacedBy,
                    replacedByProp, extraAnn, stripLogical, migrateRefs, scopeOnts, labelPrefix,
                    copyAnnotations);
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("preview", true);
            extra.put("would_deprecate", Tools.entityJson(mm, target));
            if (replacedBy != null) {
                extra.put("replaced_by", replacedBy.toString());
            }
            if (migrateRefs || copyAnnotations || !"active".equals(scope)) {
                extra.put("scope", scope);
                extra.put("affected_ontologies",
                        io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService
                                .affectedOntologyLabels(changes));
            }
            if (migrateRefs || !"active".equals(scope)) {
                extra.put("migrated_references", countMigratedLogicalRemovals(changes));
            }
            if (copyAnnotations) {
                extra.put("copied_annotations", countCopiedAnnotations(changes, replacedBy));
            }
            extra.put("planned_changes", changes.size());
            return new DepMeta(extra, target.getIRI().toString(),
                    replacedBy == null ? null : replacedBy.toString());
        });
        Map<String, Object> replay = new LinkedHashMap<>();
        replay.put("entity", entityRef);
        replay.put("entity_iri", meta.entityIri());
        if (meta.replacedByIri() != null) replay.put("replaced_by_iri", meta.replacedByIri());
        if (Tools.optString(a, "replaced_by") != null) replay.put("replaced_by", Tools.optString(a, "replaced_by"));
        if (Tools.optString(a, "replaced_by_property") != null) {
            replay.put("replaced_by_property", Tools.optString(a, "replaced_by_property"));
        }
        if (a.containsKey("annotations")) replay.put("annotations", a.get("annotations"));
        replay.put("strip_logical_axioms", stripLogical);
        replay.put("migrate_references", migrateRefs);
        replay.put("copy_annotations", copyAnnotations);
        replay.put("scope", scope);
        if (labelPrefix != null) replay.put("label_prefix", labelPrefix);
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planDeprecate(mm, replay),
                DEPRECATE_ENTITY_RECIPE, replay, null, meta.extra(), null);
    }

    private static CallToolResult previewMoveClass(ToolContext ctx, Map<String, Object> a,
            String entityRef, String newParentRef, boolean keepOthers, boolean strict) {
        record MoveMeta(Map<String, Object> extra, String entityIri, String newParentIri) {}
        MoveMeta meta = ctx.access().compute(mm -> {
            OWLDataFactory df = mm.getOWLDataFactory();
            OWLOntology ont = mm.getActiveOntology();
            OWLClass cls = requireExistingClass(
                    mm, ont, Tools.resolveClass(mm, entityRef, true), entityRef);
            OWLClassExpression newParent = newParentRef == null
                    ? null : Tools.resolveClassExpression(mm, newParentRef, strict);
            if (newParent == null && keepOthers) {
                throw new ToolArgException("Nothing to do: provide new_parent, or omit "
                        + "keep_other_parents to detach the class to a root.");
            }
            List<OWLOntologyChange> changes = moveClassChanges(df, ont, cls, newParent, keepOthers);
            Set<OWLEntity> mintedParents = mintedByChanges(ont, changes, cls);
            if (strict && !mintedParents.isEmpty()) {
                throw new ToolArgException("Refusing to preview (strict): new_parent would mint "
                        + EntityRendering.renderMinted(mm, mintedParents)
                        + " — likely a typo'd IRI/name. Fix the reference or set strict=false.");
            }
            int removed = 0;
            for (OWLOntologyChange ch : changes) {
                if (ch instanceof RemoveAxiom) removed++;
            }
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("preview", true);
            extra.put("would_move", Tools.entityJson(mm, cls));
            if (newParent != null) extra.put("new_parent", Tools.renderObject(mm, newParent));
            extra.put("removed_parents", removed);
            extra.put("planned_changes", changes.size());
            if (!mintedParents.isEmpty()) {
                extra.put("new_entities", mintedJson(mm, mintedParents));
            }
            String npIri = newParent != null && !newParent.isAnonymous()
                    ? newParent.asOWLClass().getIRI().toString() : null;
            return new MoveMeta(extra, cls.getIRI().toString(), npIri);
        });
        Map<String, Object> replay = new LinkedHashMap<>();
        replay.put("entity", entityRef);
        replay.put("entity_iri", meta.entityIri());
        if (newParentRef != null) replay.put("new_parent", newParentRef);
        if (meta.newParentIri() != null) replay.put("new_parent_iri", meta.newParentIri());
        replay.put("keep_other_parents", keepOthers);
        if (strict) replay.put("strict", true);
        return ChangeSetTools.previewPrepared(ctx, a,
                mm -> planMoveClass(mm, entityRef, newParentRef, keepOthers, strict),
                MOVE_CLASS_RECIPE, replay, null, meta.extra(), null);
    }

    /**
     * Reparent {@code cls}: remove its asserted NAMED-superclass axioms (unless {@code keepOthers}) and,
     * when {@code newParent} is given, assert {@code SubClassOf(cls, newParent)}. Anonymous (restriction)
     * superclasses are preserved, and an existing named parent equal to {@code newParent} is kept. Pure
     * OWL API.
     */
    static List<OWLOntologyChange> moveClassChanges(OWLDataFactory df, OWLOntology ont, OWLClass cls,
            OWLClassExpression newParent, boolean keepOthers) {
        List<OWLOntologyChange> changes = new ArrayList<>();
        if (!keepOthers) {
            for (OWLSubClassOfAxiom ax : ont.getSubClassAxiomsForSubClass(cls)) {
                OWLClassExpression sup = ax.getSuperClass();
                if (sup.isAnonymous() || sup.equals(newParent)) {
                    continue;   // keep restriction supers, and the target parent if already present
                }
                changes.add(new RemoveAxiom(ont, ax));
            }
        }
        if (newParent != null) {
            add(changes, ont, df.getOWLSubClassOfAxiom(cls, newParent));
        }
        return changes;
    }

    // ================================================================== shared helpers

    /** The class {@code cls} resolved from {@code ref}, which must already exist: moving an unknown IRI is never meaningful. */
    private static OWLClass requireExistingClass(
            OWLModelManager mm, OWLOntology ont, OWLClass cls, String ref) {
        for (OWLOntology o : ont.getImportsClosure()) {
            if (o.containsEntityInSignature(cls)) {
                return cls;
            }
        }
        throw new ToolArgException("Class not found: '" + ref + "'. Only an existing class can be moved; "
                + "pass a new_parent IRI to mint a parent, not an entity.");
    }

    /** Entities the added axioms would introduce into the imports closure (excluding {@code exclude}). */
    private static Set<OWLEntity> mintedByChanges(
            OWLOntology ont, List<OWLOntologyChange> changes, OWLEntity exclude) {
        Set<OWLEntity> out = new LinkedHashSet<>();
        for (OWLOntologyChange change : changes) {
            if (change.isAddAxiom()) {
                out.addAll(PreviewTools.newEntities(ont.getImportsClosure(), change.getAxiom()));
            }
        }
        out.remove(exclude);
        return out;
    }

    private static List<Map<String, Object>> mintedJson(OWLModelManager mm, Set<OWLEntity> minted) {
        if (minted.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (OWLEntity e : minted) {
            out.add(Tools.entityJson(mm, e));
        }
        return out;
    }

    /** Add an {@link AddAxiom} for {@code ax} unless the ontology already asserts it. */
    private static void add(List<OWLOntologyChange> changes, OWLOntology ont, OWLAxiom ax) {
        if (changes instanceof CurationChanges recording) {
            recording.addIntended(ont, ax);
            return;
        }
        if (!ont.containsAxiom(ax)) {
            changes.add(new AddAxiom(ont, ax));
        }
    }

    /**
     * Change list that additionally records the INTENDED resolution sequence — every axiom a spec
     * resolved to, BEFORE the already-asserted filter drops it from the change list. A curation
     * rebase compares this sequence, not the state-dependent filtered changes: an axiom that a
     * concurrent commit already asserted must rebase as a no-op (mirroring the operations planner's
     * pre-simulation signature), and injected declarations must not perturb positions. Only the
     * batch builders use this type; the direct create_* paths keep plain lists and are unaffected.
     */
    static final class CurationChanges extends ArrayList<OWLOntologyChange> {
        private static final long serialVersionUID = 1L;
        private final List<String> resolution = new ArrayList<>();
        private final Set<OWLOntologyChange> creationMetadata = new LinkedHashSet<>();

        /** Record the intended axiom, then append the add only when the ontology lacks it. */
        void addIntended(OWLOntology ont, OWLAxiom ax) {
            resolution.add("add" + ChangePlanner.RESOLVED_SEPARATOR + ax);
            if (!ont.containsAxiom(ax)) {
                super.add(new AddAxiom(ont, ax));
            }
        }

        /**
         * Append {@code extra} to the change list WITHOUT recording it in the resolution signature. For
         * time- or state-dependent provenance (Protégé's creation-date/creator metadata): re-planning at
         * rebase time stamps a new value, which must not read as a different resolution.
         */
        void addUnrecorded(java.util.Collection<? extends OWLOntologyChange> extra) {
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
        public boolean addAll(java.util.Collection<? extends OWLOntologyChange> other) {
            if (other instanceof CurationChanges nested) {
                // The nested builder already recorded its intended sequence, including entries the
                // filter dropped from its change list — merge the record, copy the changes as-is.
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

    /** Append a definition annotation (if {@code defText} present) and the extra annotation suite. */
    private static void addAnnotationAxioms(List<OWLOntologyChange> changes, OWLDataFactory df,
            OWLOntology ont, OWLEntity subject, OWLAnnotationProperty defProp, String defText,
            String defLang, Set<OWLAnnotation> extra) {
        if (defText != null) {
            OWLLiteral lit = defLang != null ? df.getOWLLiteral(defText, defLang) : df.getOWLLiteral(defText);
            add(changes, ont, df.getOWLAnnotationAssertionAxiom(defProp, subject.getIRI(), lit));
        }
        for (OWLAnnotation ann : extra) {
            OWLAnnotationValue value = ann.getValue();
            add(changes, ont, df.getOWLAnnotationAssertionAxiom(ann.getProperty(), subject.getIRI(), value));
        }
    }

    /**
     * Apply a curation batch as one transaction. Computes the entities the operands would mint (against
     * the imports closure, before applying) minus {@code created} itself; with {@code strict} and a
     * non-empty set, nothing is applied. Otherwise the batch is committed and the result reports the
     * created entity and any {@code new_entities}.
     */
    static CallToolResult applyCuration(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, OWLEntity created, Tools.Json result) {
        Set<OWLOntology> closure = ont.getImportsClosure();
        Set<OWLEntity> minted = new LinkedHashSet<>();
        for (OWLOntologyChange ch : changes) {
            if (ch instanceof AddAxiom
                    && !(changes instanceof CurationChanges cc && cc.isCreationMetadata(ch))) {
                minted.addAll(PreviewTools.newEntities(closure, ((AddAxiom) ch).getAxiom()));
            }
        }
        minted.remove(created);
        if (strict && !minted.isEmpty()) {
            return Tools.error("Refusing to apply (strict): the operand(s) "
                    + EntityRendering.renderMinted(mm, minted) + " are not declared anywhere in the "
                    + "imports closure and would be created as new, empty entities — likely a typo. Fix "
                    + "the reference, create it first, or set strict=false.");
        }
        WriteTools.declareMinted(mm.getOWLDataFactory(), ont, minted, changes);  // declare side-effect operands
        WriteTools.declareUsedAnnotationProperties(mm.getOWLDataFactory(), ont, changes);
        mm.applyChanges(changes);
        String changeSetDigest = GroundingSignalStore.computeChangeSetDigest(
                changes.stream().map(Object::toString).toList());
        recordCurationMintSignal(mm, created, changes, changeSetDigest);
        // Render the created entity AFTER applying so its rdfs:label is already in the ontology and
        // 'created.display' shows the label, not the bare IRI fragment — matching the batch path.
        result.put("created", Tools.entityJson(mm, created));
        if (!minted.isEmpty()) {
            result.put("new_entities", Tools.entityList(mm, minted, Integer.MAX_VALUE));
        }
        return result.put("applied", changes.size())
                .put("change_set_digest", changeSetDigest)
                .result();
    }

    private static void recordCurationMintSignal(OWLModelManager mm, OWLEntity created,
            List<OWLOntologyChange> changes, String changeSetDigest) {
        if (created == null || !created.isOWLClass()) {
            return;
        }
        try {
            ProjectPolicy policy = ChangeSetTools.effectivePolicy(mm, null);
            if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
                return;
            }
            String iri = created.getIRI().toString();
            String label = null;
            Set<String> parents = new java.util.TreeSet<>();
            for (OWLOntologyChange ch : changes) {
                if (!(ch instanceof AddAxiom add)) {
                    continue;
                }
                OWLAxiom ax = add.getAxiom();
                if (ax instanceof org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom ann
                        && ann.getSubject().equals(created.getIRI())
                        && ann.getProperty().isLabel()
                        && ann.getValue() instanceof OWLLiteral lit
                        && label == null) {
                    label = lit.getLiteral();
                } else if (ax instanceof OWLSubClassOfAxiom sub
                        && sub.getSubClass().equals(created)
                        && !sub.getSuperClass().isAnonymous()) {
                    parents.add(sub.getSuperClass().asOWLClass().getIRI().toString());
                }
            }
            java.nio.file.Path root = policy.projectRoot().toRealPath();
            java.nio.file.Path store = GroundingSignalStore.resolveStorePath(policy, root);
            GroundingSignalStore.append(root, store, List.of(new GroundingSignalRecord(
                    1, "term_minted", "mint",
                    null, null, null,
                    iri, label, List.copyOf(parents),
                    null, null, changeSetDigest, null,
                    null, null, null, null, Map.of("tool", "create_term"))));
        } catch (java.io.IOException | RuntimeException ignored) {
            // Post-commit grounding signal recording is best-effort.
        }
    }

    private static void recordBatchMintSignals(OWLModelManager mm, List<? extends OWLEntity> created,
            Set<OWLEntity> preexisting, List<OWLOntologyChange> changes, String changeSetDigest) {
        if (created == null || created.isEmpty()) {
            return;
        }
        List<OWLClass> mintedClasses = new ArrayList<>();
        for (OWLEntity entity : created) {
            if (entity != null && entity.isOWLClass()
                    && (preexisting == null || !preexisting.contains(entity))) {
                mintedClasses.add(entity.asOWLClass());
            }
        }
        if (mintedClasses.isEmpty()) {
            return;
        }
        try {
            ProjectPolicy policy = ChangeSetTools.effectivePolicy(mm, null);
            if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
                return;
            }
            List<GroundingSignalRecord> records = new ArrayList<>(mintedClasses.size());
            for (OWLClass cls : mintedClasses) {
                String iri = cls.getIRI().toString();
                String label = null;
                Set<String> parents = new java.util.TreeSet<>();
                for (OWLOntologyChange ch : changes) {
                    if (!(ch instanceof AddAxiom add)) {
                        continue;
                    }
                    OWLAxiom ax = add.getAxiom();
                    if (ax instanceof org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom ann
                            && ann.getSubject().equals(cls.getIRI())
                            && ann.getProperty().isLabel()
                            && ann.getValue() instanceof OWLLiteral lit
                            && label == null) {
                        label = lit.getLiteral();
                    } else if (ax instanceof OWLSubClassOfAxiom sub
                            && sub.getSubClass().equals(cls)
                            && !sub.getSuperClass().isAnonymous()) {
                        parents.add(sub.getSuperClass().asOWLClass().getIRI().toString());
                    }
                }
                records.add(new GroundingSignalRecord(
                        1, "term_minted", "mint",
                        null, null, null,
                        iri, label, List.copyOf(parents),
                        null, null, changeSetDigest, null,
                        null, null, null, null, Map.of("tool", "create_terms")));
            }
            java.nio.file.Path root = policy.projectRoot().toRealPath();
            java.nio.file.Path store = GroundingSignalStore.resolveStorePath(policy, root);
            GroundingSignalStore.append(root, store, records);
        } catch (java.io.IOException | RuntimeException ignored) {
            // Post-commit grounding signal recording is best-effort.
        }
    }

    // ================================================================== create_terms (batch)

    /**
     * A copy of {@code spec} with the batch-level defaults filled in: {@code namespace} only when the term
     * gives neither its own {@code namespace} nor an explicit {@code iri} (so an explicit IRI is never
     * overridden), and {@code definition_property} only when absent. Never mutates the caller's map.
     */
    static Map<String, Object> withDefaults(Map<String, Object> spec, String defaultNamespace,
            String defaultDefProp) {
        Map<String, Object> merged = new LinkedHashMap<>(spec);
        if (defaultNamespace != null && Tools.optString(merged, "namespace") == null
                && Tools.optString(merged, "iri") == null) {
            merged.put("namespace", defaultNamespace);
        }
        if (defaultDefProp != null && Tools.optString(merged, "definition_property") == null) {
            merged.put("definition_property", defaultDefProp);
        }
        return merged;
    }

    /**
     * As {@link #withDefaults(Map, String, String)} plus a {@code property_type} default (for
     * {@code create_properties}), applied only when the item omits its own. The 3-arg form is kept
     * unchanged for {@code create_terms}.
     */
    static Map<String, Object> withDefaults(Map<String, Object> spec, String defaultNamespace,
            String defaultDefProp, String defaultPropertyType) {
        Map<String, Object> merged = withDefaults(spec, defaultNamespace, defaultDefProp);
        if (defaultPropertyType != null && Tools.optString(merged, "property_type") == null) {
            merged.put("property_type", defaultPropertyType);
        }
        return merged;
    }

    /** " ('name')" for error context, or "" when the term has no name to report. */
    private static String termLabel(Map<String, Object> spec) {
        String name = Tools.optString(spec, "name");
        return name == null ? "" : " ('" + name + "')";
    }

    /** The batch cores return a payload map, or a decline {@link CallToolResult}; wrap the former. */
    @SuppressWarnings("unchecked")
    private static CallToolResult asResult(Object batchOutcome) {
        return batchOutcome instanceof CallToolResult
                ? (CallToolResult) batchOutcome
                : Tools.ok((Map<String, Object>) batchOutcome);
    }

    /**
     * The create_terms batch body: build every term's changes (atomic — any malformed item aborts
     * the whole batch), then commit as ONE transaction. Returns the payload map, or a decline
     * {@link CallToolResult} (strict refusal). Split out of the handler so the verify=report|rollback
     * path can inject it into {@link ApplyVerify#verifiedApply} unchanged.
     */
    static Object createTermsBatch(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp) {
        return createTermsBatch(mm, termSpecs, strict, defaultNamespace, defaultDefProp, false);
    }

    static Object createTermsBatch(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint) {
        BuiltBatch batch = buildTermsBatch(mm, termSpecs, strict, defaultNamespace, defaultDefProp,
                makeSiblingsDisjoint);
        Object result = applyBatchCurationData(
                mm, mm.getActiveOntology(), new ArrayList<>(batch.changes), strict,
                batch.createdSet, batch.created, batch.creationMetadata);
        if (makeSiblingsDisjoint && result instanceof Map<?, ?>) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) result;
            map.put("disjoint_groups_added", batch.disjointGroupsAdded);
        }
        return result;
    }

    static ChangePlanner.Plan planTerms(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp) {
        return planTerms(mm, termSpecs, strict, defaultNamespace, defaultDefProp, false);
    }

    static ChangePlanner.Plan planTerms(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint) {
        return planTerms(mm, termSpecs, strict, defaultNamespace, defaultDefProp,
                makeSiblingsDisjoint, false);
    }

    static ChangePlanner.Plan planTerms(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint, boolean preview) {
        return planBatchCuration(mm,
                buildTermsBatch(mm, termSpecs, strict, defaultNamespace, defaultDefProp,
                        makeSiblingsDisjoint, preview),
                strict, "terms");
    }

    private static BuiltBatch buildTermsBatch(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint) {
        return buildTermsBatch(mm, termSpecs, strict, defaultNamespace, defaultDefProp,
                makeSiblingsDisjoint, false);
    }

    private static BuiltBatch buildTermsBatch(OWLModelManager mm, List<Map<String, Object>> termSpecs,
            boolean strict, String defaultNamespace, String defaultDefProp,
            boolean makeSiblingsDisjoint, boolean preview) {
        int factoryMinted = countFactoryMintedSpecs(termSpecs, defaultNamespace);
        boolean useFactoryPreview = preview && factoryMinted <= 1;
        return EntityWriteService.withAutoIdPreviewGuard(mm, preview && factoryMinted > 0,
                () -> buildTermsBatchInternal(mm, termSpecs, strict, defaultNamespace,
                        defaultDefProp, makeSiblingsDisjoint, useFactoryPreview));
    }

    private static BuiltBatch buildTermsBatchInternal(OWLModelManager mm,
            List<Map<String, Object>> termSpecs, boolean strict, String defaultNamespace,
            String defaultDefProp, boolean makeSiblingsDisjoint, boolean useFactoryPreview) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        CurationChanges changes = new CurationChanges();
        List<OWLClass> created = new ArrayList<>();
        Set<OWLEntity> createdSet = new LinkedHashSet<>();
        Map<String, Set<OWLClass>> siblingGroups = new LinkedHashMap<>();
        // Named superclasses (asserted parents and named genus conjuncts of equivalent_to) per term, used to
        // keep a class from being declared disjoint with a batch-internal ancestor.
        Map<OWLClass, Set<OWLClass>> batchSupers = new LinkedHashMap<>();
        for (int i = 0; i < termSpecs.size(); i++) {
            Map<String, Object> spec =
                    withDefaults(termSpecs.get(i), defaultNamespace, defaultDefProp);
            try {
                OWLClass cls = (OWLClass) WriteTools.createEntity(
                        mm, "class", spec, changes, useFactoryPreview);
                List<OWLClassExpression> parents = classExprs(mm, spec, "parents", "parent", strict);
                List<OWLClassExpression> equivalents =
                        classExprs(mm, spec, "equivalent_to", null, strict);
                OWLAnnotationProperty defProp = definitionProperty(mm, spec, strict);
                if (!createdSet.add(cls)) {
                    // Two specs resolving to the same IRI would otherwise silently merge
                    // into one class (accumulating both labels/definitions) yet be
                    // reported as two created terms. Reject the collision instead.
                    throw new ToolArgException("duplicates an earlier term in this batch "
                            + "(IRI <" + cls.getIRI() + ">) — each term must mint a "
                            + "distinct IRI.");
                }
                changes.addAll(termAxioms(df, ont, cls, parents, equivalents, defProp,
                        Tools.optString(spec, "definition"),
                        Tools.optString(spec, "definition_lang"),
                        Tools.annotationSet(mm, spec, "annotations", strict)));
                if (makeSiblingsDisjoint) {
                    Set<OWLClass> supers = new LinkedHashSet<>();
                    for (OWLClassExpression parent : parents) {
                        collectNamedGenus(parent, supers);
                    }
                    for (OWLClassExpression equivalent : equivalents) {
                        collectNamedGenus(equivalent, supers);
                    }
                    batchSupers.put(cls, supers);
                    boolean hadNamedParent = false;
                    for (OWLClassExpression parent : parents) {
                        if (!parent.isAnonymous()) {
                            hadNamedParent = true;
                            siblingGroups.computeIfAbsent(
                                    parent.asOWLClass().getIRI().toString(),
                                    k -> new LinkedHashSet<>()).add(cls);
                        }
                    }
                    if (!hadNamedParent) {
                        siblingGroups.computeIfAbsent(
                                "__root__", k -> new LinkedHashSet<>()).add(cls);
                    }
                }
                created.add(cls);
            } catch (ToolArgException e) {
                if ("ambiguous_entity".equals(e.code())) {
                    throw new ToolArgException(e.code(),
                            "terms[" + i + "]" + termLabel(spec) + ": " + e.getMessage()
                                    + " Nothing was applied.",
                            e.details(), false);
                }
                throw new ToolArgException("terms[" + i + "]" + termLabel(spec) + ": "
                        + e.getMessage() + " Nothing was applied.");
            }
        }
        int disjointGroupsAdded = 0;
        if (makeSiblingsDisjoint) {
            for (Set<OWLClass> rawGroup : siblingGroups.values()) {
                Set<OWLClass> group = unrelatedMembers(rawGroup, batchSupers);
                if (group.size() >= 2) {
                    OWLAxiom disjoint = df.getOWLDisjointClassesAxiom(group);
                    if (!ont.containsAxiom(disjoint)) {
                        changes.add(new AddAxiom(ont, disjoint));
                        disjointGroupsAdded++;
                    }
                }
            }
        }
        return new BuiltBatch(changes, createdSet, created, changes.resolution(),
                disjointGroupsAdded, changes.creationMetadata());
    }

    /** The named classes {@code expr} is subsumed by outright: itself, or the named conjuncts of an intersection. */
    private static void collectNamedGenus(OWLClassExpression expr, Set<OWLClass> out) {
        if (!expr.isAnonymous()) {
            out.add(expr.asOWLClass());
        } else if (expr instanceof org.semanticweb.owlapi.model.OWLObjectIntersectionOf intersection) {
            for (OWLClassExpression operand : intersection.getOperands()) {
                collectNamedGenus(operand, out);
            }
        }
    }

    /**
     * The members of a would-be sibling group that are pairwise unrelated by in-batch subsumption: a class
     * and one of its batch-internal superclasses (asserted or the genus of an equivalent_to) must never be
     * declared disjoint, which would make the subclass unsatisfiable.
     */
    private static Set<OWLClass> unrelatedMembers(
            Set<OWLClass> group, Map<OWLClass, Set<OWLClass>> supers) {
        Set<OWLClass> kept = new LinkedHashSet<>();
        for (OWLClass candidate : group) {
            boolean related = false;
            for (OWLClass other : kept) {
                if (reaches(candidate, other, supers) || reaches(other, candidate, supers)) {
                    related = true;
                    break;
                }
            }
            if (!related) {
                kept.add(candidate);
            }
        }
        return kept;
    }

    private static boolean reaches(
            OWLClass from, OWLClass to, Map<OWLClass, Set<OWLClass>> supers) {
        Set<OWLClass> seen = new LinkedHashSet<>();
        java.util.ArrayDeque<OWLClass> queue = new java.util.ArrayDeque<>(
                supers.getOrDefault(from, Set.of()));
        while (!queue.isEmpty()) {
            OWLClass next = queue.poll();
            if (next.equals(to)) {
                return true;
            }
            if (seen.add(next)) {
                queue.addAll(supers.getOrDefault(next, Set.of()));
            }
        }
        return false;
    }

    /** Count batch specs that will mint via Protégé's OWLEntityFactory (neither explicit iri nor namespace). */
    private static int countFactoryMintedSpecs(List<Map<String, Object>> specs, String defaultNamespace) {
        if (defaultNamespace != null) {
            return 0;
        }
        int count = 0;
        for (Map<String, Object> spec : specs) {
            if (Tools.optString(spec, "iri") == null && Tools.optString(spec, "namespace") == null) {
                count++;
            }
        }
        return count;
    }

    /** The create_properties batch body; see {@link #createTermsBatch}. */
    static Object createPropertiesBatch(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType) {
        BuiltBatch batch = buildPropertiesBatch(mm, specs, strict, defNs, defDef, defType);
        return applyBatchCurationData(mm, mm.getActiveOntology(), new ArrayList<>(batch.changes), strict,
                batch.createdSet, batch.created, batch.creationMetadata);
    }

    static ChangePlanner.Plan planProperties(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType) {
        return planProperties(mm, specs, strict, defNs, defDef, defType, false);
    }

    static ChangePlanner.Plan planProperties(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType, boolean preview) {
        return planBatchCuration(mm,
                buildPropertiesBatch(mm, specs, strict, defNs, defDef, defType, preview), strict,
                "properties");
    }

    private static BuiltBatch buildPropertiesBatch(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType) {
        return buildPropertiesBatch(mm, specs, strict, defNs, defDef, defType, false);
    }

    private static BuiltBatch buildPropertiesBatch(OWLModelManager mm, List<Map<String, Object>> specs,
            boolean strict, String defNs, String defDef, String defType, boolean preview) {
        int factoryMinted = countFactoryMintedSpecs(specs, defNs);
        boolean useFactoryPreview = preview && factoryMinted <= 1;
        return EntityWriteService.withAutoIdPreviewGuard(mm, preview && factoryMinted > 0,
                () -> buildPropertiesBatchInternal(mm, specs, strict, defNs, defDef, defType,
                        useFactoryPreview));
    }

    private static BuiltBatch buildPropertiesBatchInternal(OWLModelManager mm,
            List<Map<String, Object>> specs, boolean strict, String defNs, String defDef,
            String defType, boolean useFactoryPreview) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        CurationChanges changes = new CurationChanges();
        List<OWLEntity> created = new ArrayList<>();
        Set<OWLEntity> createdSet = new LinkedHashSet<>();
        Set<IRI> createdIris = new LinkedHashSet<>();
        for (int i = 0; i < specs.size(); i++) {
            Map<String, Object> spec = withDefaults(specs.get(i), defNs, defDef, defType);
            try {
                String type = propertyType(spec);
                OWLEntity prop = WriteTools.createEntity(
                        mm, type + "_property", spec, changes, useFactoryPreview);
                // Compare IRIs, not typed entities: ObjectProperty(ex:p) and DataProperty(ex:p) are different
                // entities, but declaring both is illegal punning under OWL 2 DL.
                if (!createdIris.add(prop.getIRI()) || !createdSet.add(prop)) {
                    throw new ToolArgException("duplicates an earlier property in this "
                            + "batch (IRI <" + prop.getIRI() + ">) — each must mint a "
                            + "distinct IRI.");
                }
                changes.addAll("data".equals(type)
                        ? dataPropertyAxioms(mm, df, ont, (OWLDataProperty) prop, spec, strict)
                        : objectPropertyAxioms(mm, df, ont, (OWLObjectProperty) prop, spec, strict));
                created.add(prop);
            } catch (ToolArgException e) {
                if ("ambiguous_entity".equals(e.code())) {
                    throw new ToolArgException(e.code(),
                            "properties[" + i + "]" + termLabel(spec) + ": " + e.getMessage()
                                    + " Nothing was applied.",
                            e.details(), false);
                }
                throw new ToolArgException("properties[" + i + "]" + termLabel(spec) + ": "
                        + e.getMessage() + " Nothing was applied.");
            }
        }
        return new BuiltBatch(changes, createdSet, created, changes.resolution(),
                0, changes.creationMetadata());
    }

    private static ChangePlanner.Plan planBatchCuration(OWLModelManager mm, BuiltBatch batch,
            boolean strict, String kind) {
        OWLOntology ontology = mm.getActiveOntology();
        List<OWLOntologyChange> changes = new ArrayList<>(batch.changes);
        Set<OWLEntity> minted = new LinkedHashSet<>();
        for (OWLOntologyChange change : changes) {
            if (change instanceof AddAxiom && !batch.creationMetadata.contains(change)) {
                minted.addAll(PreviewTools.newEntities(ontology.getImportsClosure(),
                        ((AddAxiom) change).getAxiom()));
            }
        }
        minted.removeAll(batch.createdSet);
        if (strict && !minted.isEmpty()) {
            throw new ToolArgException("Refusing to preview (strict): the operand(s) "
                    + EntityRendering.renderMinted(mm, minted)
                    + " would be minted as new empty entities.");
        }
        WriteTools.declareMinted(mm.getOWLDataFactory(), ontology, minted, changes);
        WriteTools.declareUsedAnnotationProperties(mm.getOWLDataFactory(), ontology, changes);
        // The rebase signature comes from the builder's intended-resolution record, NOT this change
        // list: the injected declarations above and the already-asserted filter are ontology-state
        // artifacts, and signing them would conflict a rebase on unrelated concurrent edits.
        return ChangePlanner.prepared(mm, changes, batch.created, kind, batch.resolution);
    }


    private record BuiltBatch(List<OWLOntologyChange> changes, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created, List<String> resolution, int disjointGroupsAdded,
            Set<OWLOntologyChange> creationMetadata) {
        BuiltBatch(List<OWLOntologyChange> changes, Set<OWLEntity> createdSet,
                List<? extends OWLEntity> created, List<String> resolution) {
            this(changes, createdSet, created, resolution, 0, Set.of());
        }
    }

    /**
     * Apply a whole batch of curated terms as ONE transaction. Mirrors {@link #applyCuration} but for many
     * created entities: the minted-operand set is every entity the batch's adds introduce minus the terms
     * the batch itself creates (so a term referencing an earlier same-batch term BY FULL IRI is not a
     * false strict violation). With {@code strict} and a non-empty remainder, nothing is applied.
     */
    static CallToolResult applyBatchCuration(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created) {
        return asResult(applyBatchCurationData(mm, ont, changes, strict, createdSet, created));
    }

    /**
     * {@link #applyBatchCuration} with the outcome left raw for {@link ApplyVerify}: the payload
     * map on success, or the strict-refusal {@link CallToolResult} (nothing applied) verbatim.
     */
    static Object applyBatchCurationData(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created) {
        return applyBatchCurationData(mm, ont, changes, strict, createdSet, created, Set.of());
    }

    static Object applyBatchCurationData(OWLModelManager mm, OWLOntology ont,
            List<OWLOntologyChange> changes, boolean strict, Set<OWLEntity> createdSet,
            List<? extends OWLEntity> created, Set<OWLOntologyChange> creationMetadata) {
        Set<OWLOntology> closure = ont.getImportsClosure();
        Set<OWLEntity> minted = new LinkedHashSet<>();
        for (OWLOntologyChange ch : changes) {
            if (ch instanceof AddAxiom
                    && (creationMetadata == null || !creationMetadata.contains(ch))
                    && !(changes instanceof CurationChanges cc && cc.isCreationMetadata(ch))) {
                minted.addAll(PreviewTools.newEntities(closure, ((AddAxiom) ch).getAxiom()));
            }
        }
        minted.removeAll(createdSet);
        if (strict && !minted.isEmpty()) {
            return Tools.error("Refusing to apply (strict): the operand(s) "
                    + EntityRendering.renderMinted(mm, minted) + " are not declared anywhere in the "
                    + "imports closure and would be created as new, empty entities — likely a typo. Fix "
                    + "the reference, create it first (or reference a same-batch term by its full IRI), or "
                    + "set strict=false. Nothing was applied.");
        }
        WriteTools.declareMinted(mm.getOWLDataFactory(), ont, minted, changes);  // declare side-effect operands
        WriteTools.declareUsedAnnotationProperties(mm.getOWLDataFactory(), ont, changes);
        // The same FINAL-SET simulation the preview planner runs: a change duplicated within the
        // batch, already asserted in the target ontology, or cancelled by a later opposite change
        // is a no-op, and reporting it as applied would overstate the delta (OWL set semantics hide
        // the surplus applies in the ontology itself).
        Set<OWLAxiom> initial = new LinkedHashSet<>(ont.getAxioms());
        Set<OWLAxiom> simulated = new LinkedHashSet<>(initial);
        List<OWLOntologyChange> effective = new ArrayList<>();
        int axiomChanges = 0;
        for (OWLOntologyChange ch : changes) {
            if (ch instanceof AddAxiom) {
                axiomChanges++;
                simulated.add(ch.getAxiom());
            } else if (ch instanceof RemoveAxiom) {
                axiomChanges++;
                simulated.remove(ch.getAxiom());
            } else {
                effective.add(ch);
            }
        }
        Set<OWLAxiom> adds = new LinkedHashSet<>(simulated);
        adds.removeAll(initial);
        Set<OWLAxiom> removes = new LinkedHashSet<>(initial);
        removes.removeAll(simulated);
        for (OWLAxiom ax : removes) {
            effective.add(new RemoveAxiom(ont, ax));
        }
        for (OWLAxiom ax : adds) {
            effective.add(new AddAxiom(ont, ax));
        }
        int noOps = axiomChanges - adds.size() - removes.size();
        // Capture which batch entities pre-date the batch BEFORE the apply mutates the signature.
        Set<OWLEntity> preexisting = new LinkedHashSet<>();
        for (OWLEntity c : created) {
            for (OWLOntology o : closure) {
                if (o.containsEntityInSignature(c)) {
                    preexisting.add(c);
                    break;
                }
            }
        }
        if (!effective.isEmpty()) {
            mm.applyChanges(effective);   // one broadcast → one Protégé undo entry for the whole batch
        }
        String changeSetDigest = GroundingSignalStore.computeChangeSetDigest(
                effective.stream().map(Object::toString).toList());
        recordBatchMintSignals(mm, created, preexisting, effective, changeSetDigest);
        List<Map<String, Object>> createdJson = new ArrayList<>();
        for (OWLEntity c : created) {
            Map<String, Object> row = Tools.entityJson(mm, c);
            if (preexisting.contains(c)) {
                row.put("already_existed", true);
            }
            createdJson.add(row);
        }
        Tools.Json result = Tools.json()
                .put("created", createdJson)
                .put("count", created.size())
                .put("applied", effective.size());
        if (noOps > 0) {
            result.put("no_ops", noOps);
        }
        if (!minted.isEmpty()) {
            result.put("new_entities", Tools.entityList(mm, minted, Integer.MAX_VALUE));
        }
        return result.map();
    }

    /** Resolve the class expressions named by {@code key} (and an optional singular {@code singularKey}). */
    private static List<OWLClassExpression> classExprs(OWLModelManager mm, Map<String, Object> a,
            String key, String singularKey, boolean strict) {
        List<String> refs = new ArrayList<>(Tools.stringList(a, key));
        if (singularKey != null) {
            String single = Tools.optString(a, singularKey);
            if (single != null) {
                refs.add(single);
            }
        }
        List<OWLClassExpression> out = new ArrayList<>();
        for (String ref : refs) {
            out.add(Tools.resolveClassExpression(mm, ref, strict));
        }
        return out;
    }

    /** The definition annotation property: the named 'definition_property', or rdfs:comment by default. */
    private static OWLAnnotationProperty definitionProperty(OWLModelManager mm, Map<String, Object> a,
            boolean strict) {
        String ref = Tools.optString(a, "definition_property");
        return ref == null
                ? mm.getOWLDataFactory().getRDFSComment()
                : Tools.annotationProperty(mm, ref, strict);
    }

    private static String propertyType(Map<String, Object> a) {
        String raw = Tools.optString(a, "property_type");
        if (raw == null) {
            return "object";
        }
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if (t.equals("object") || t.equals("data")) {
            return t;
        }
        throw new ToolArgException("property_type must be 'object' or 'data', not '" + raw + "'.");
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

    static OWLAxiom objectCharacteristicAxiom(OWLDataFactory df, String name,
            OWLObjectProperty p) {
        return ObjectPropertyCharacteristic.parse(name).toAxiom(df, p);
    }

    static OWLAxiom dataCharacteristicAxiom(OWLDataFactory df, String name, OWLDataProperty p) {
        if ("functional".equals(name.trim().toLowerCase(Locale.ROOT))) {
            return df.getOWLFunctionalDataPropertyAxiom(p);
        }
        throw new ToolArgException("Unknown data property characteristic '" + name
                + "'. A data property can only be 'functional'.");
    }
}
