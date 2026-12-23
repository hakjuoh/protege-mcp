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
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.vocab.OWLRDFVocabulary;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Collaborator handling {@code deprecate_entity} and {@code move_class}. */
final class CurationDeprecateMoveTools {

    private CurationDeprecateMoveTools() {
    }

    private static OWLAnnotationProperty defaultReplacedByProperty(OWLDataFactory df, OWLOntology ont) {
        String resolved = EntityVocabulary.resolveReplacedByProperty(
                ont.getImportsClosure(), EntityVocabulary.PolicyHints.NONE);
        return df.getOWLAnnotationProperty(IRI.create(resolved));
    }

    static CallToolResult applyDeprecate(OWLModelManager mm, Map<String, Object> a, String entityRef,
            boolean stripLogical, boolean migrateRefs, boolean copyAnnotations,
            String scope, String labelPrefix) {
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
                            OntologyRefactorService.affectedOntologyLabels(changes));
        }
        if (migrateRefs || !"active".equals(scope)) {
            res.put("migrated_references", countMigratedLogicalRemovals(changes));
        }
        if (copyAnnotations) {
            res.put("copied_annotations", countCopiedAnnotations(changes, replacedBy));
        }
        return res.result();
    }

    static CallToolResult previewDeprecate(ToolContext ctx, Map<String, Object> a,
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
                        OntologyRefactorService.affectedOntologyLabels(changes));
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
                CurationTools.DEPRECATE_ENTITY_RECIPE, replay, null, meta.extra(), null);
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

    static List<OWLOntologyChange> deprecationChanges(OWLDataFactory df, OWLOntology ont,
            OWLEntity target, IRI replacedBy, OWLAnnotationProperty replacedByProp,
            Set<OWLAnnotation> extra, boolean stripLogicalAxioms, boolean migrateReferences,
            Set<OWLOntology> scopeOntologies, String labelPrefix, boolean copyAnnotations) {
        List<OWLOntologyChange> changes = new ArrayList<>();
        OWLAnnotationProperty deprecated =
                df.getOWLAnnotationProperty(OWLRDFVocabulary.OWL_DEPRECATED.getIRI());
        CurationBatchBuilder.add(changes, ont, df.getOWLAnnotationAssertionAxiom(
                deprecated, target.getIRI(), df.getOWLLiteral(true)));
        if (replacedBy != null) {
            CurationBatchBuilder.add(changes, ont, df.getOWLAnnotationAssertionAxiom(
                    replacedByProp, target.getIRI(), replacedBy));
        }
        for (OWLAnnotation ann : extra) {
            CurationBatchBuilder.add(changes, ont, df.getOWLAnnotationAssertionAxiom(
                    ann.getProperty(), target.getIRI(), ann.getValue()));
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
            var migrated = OntologyRefactorService.planMigrateDeprecatedReferences(
                    df, effectiveScope, target, replacedBy);
            changes.addAll(migrated.changes());
        }
        if (labelPrefix != null && !labelPrefix.isBlank()) {
            String lowerPrefix = labelPrefix.toLowerCase(Locale.ROOT);
            Set<String> labelProps = EntityVocabulary.resolveLabelProperties(
                    ont.getImportsClosure(), EntityVocabulary.PolicyHints.NONE);
            for (var ax : ont.getAnnotationAssertionAxioms(target.getIRI())) {
                if (EntityVocabulary.isLabelProperty(ax.getProperty(), labelProps)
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
        Set<String> labelProps = EntityVocabulary.resolveLabelProperties(
                ont.getImportsClosure(), EntityVocabulary.PolicyHints.NONE);
        record PropVal(IRI prop, OWLAnnotationValue val) {}
        Set<PropVal> existingOnTarget = new LinkedHashSet<>();
        Set<IRI> replacementLabelPropIris = new LinkedHashSet<>();
        Set<IRI> replacementPropIris = new LinkedHashSet<>();
        Set<OWLOntology> existenceScope = new LinkedHashSet<>(ont.getImportsClosure());
        existenceScope.addAll(effectiveScope);
        for (OWLOntology scoped : existenceScope) {
            for (OWLAnnotationAssertionAxiom ax : scoped.getAnnotationAssertionAxioms(replacedBy)) {
                existingOnTarget.add(new PropVal(ax.getProperty().getIRI(), ax.getValue()));
                replacementPropIris.add(ax.getProperty().getIRI());
                if (EntityVocabulary.isLabelProperty(ax.getProperty(), labelProps)) {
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
                if (EntityVocabulary.isLabelProperty(ax.getProperty(), labelProps)
                        && replacementLabelPropIris.contains(propIri)) {
                    continue;
                }
                if (EntityVocabulary.DEDICATED_DEFINITION_PROPERTIES.contains(propIri.toString())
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
            replacedBy = OntologyRefactorService.discoverReplacedBy(
                    ont.getImportsClosure(), target.getIRI(), replacedByProp);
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

    // ------------------------------------------------------------------ move_class

    static CallToolResult applyMoveClass(OWLModelManager mm, String entityRef,
            String newParentRef, boolean keepOthers, boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        OWLClass cls = requireExistingClass(ont, Tools.resolveClass(mm, entityRef, true), entityRef);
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
    }

    static CallToolResult previewMoveClass(ToolContext ctx, Map<String, Object> a,
            String entityRef, String newParentRef, boolean keepOthers, boolean strict) {
        record MoveMeta(Map<String, Object> extra, String entityIri, String newParentIri) {}
        MoveMeta meta = ctx.access().compute(mm -> {
            OWLDataFactory df = mm.getOWLDataFactory();
            OWLOntology ont = mm.getActiveOntology();
            OWLClass cls = requireExistingClass(ont, Tools.resolveClass(mm, entityRef, true), entityRef);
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
                CurationTools.MOVE_CLASS_RECIPE, replay, null, meta.extra(), null);
    }

    static ChangePlanner.Plan planMoveClass(OWLModelManager mm, String entityRef,
            String newParentRef, boolean keepOthers, boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLOntology ont = mm.getActiveOntology();
        OWLClass cls = requireExistingClass(ont, Tools.resolveClass(mm, entityRef, true), entityRef);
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

    static List<OWLOntologyChange> moveClassChanges(OWLDataFactory df, OWLOntology ont, OWLClass cls,
            OWLClassExpression newParent, boolean keepOthers) {
        List<OWLOntologyChange> changes = new ArrayList<>();
        if (!keepOthers) {
            for (OWLSubClassOfAxiom ax : ont.getSubClassAxiomsForSubClass(cls)) {
                OWLClassExpression sup = ax.getSuperClass();
                if (sup.isAnonymous() || sup.equals(newParent)) {
                    continue;
                }
                changes.add(new RemoveAxiom(ont, ax));
            }
        }
        if (newParent != null) {
            CurationBatchBuilder.add(changes, ont, df.getOWLSubClassOfAxiom(cls, newParent));
        }
        return changes;
    }

    private static OWLClass requireExistingClass(OWLOntology ont, OWLClass cls, String ref) {
        for (OWLOntology o : ont.getImportsClosure()) {
            if (o.containsEntityInSignature(cls)) {
                return cls;
            }
        }
        throw new ToolArgException("Class not found: '" + ref + "'. Only an existing class can be moved; "
                + "pass a new_parent IRI to mint a parent, not an entity.");
    }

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
}
