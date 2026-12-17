package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.util.ReferenceFinder;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.RemoveOntologyAnnotation;
import org.semanticweb.owlapi.profiles.Profiles;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Unified entity, axiom, and ontology refactoring tools ({@code rename_entity},
 * {@code rename_entities}, {@code delete_entity}, {@code refactor_axioms}, {@code transfer_axioms},
 * and {@code merge_ontologies}). All mutations flow through {@link OWLModelManager#applyChanges} so
 * they are GUI-visible and join the shared undo stack.
 */
public final class RefactorTools {

    /** Axioms rendered in a preview sample before the list is truncated to a count. */
    static final int PREVIEW_SAMPLE_LIMIT = 20;

    static final ChangeSetRecipe REFACTOR_AXIOMS_RECIPE = RefactorTools::planRefactorAxioms;
    static final ChangeSetRecipe NORMALIZE_ANNOTATIONS_RECIPE = RefactorTools::planNormalizeAnnotations;
    static final ChangeSetRecipe TRANSFER_AXIOMS_RECIPE = RefactorTools::planTransferAxioms;

    static final ChangeSetRecipe RENAME_ENTITY_RECIPE = ChangeSetRecipe.of(
            (mm, replay) -> planRename(
                    mm,
                    Tools.reqString(replay, "entity"),
                    Tools.reqString(replay, "new_iri"),
                    Tools.optString(replay, "scope")),
            (mm, entry) -> {
                if (entry.plannerArguments == null) return;
                String oldIri = Tools.optString(entry.plannerArguments, "old_iri");
                String newIri = Tools.optString(entry.plannerArguments, "new_iri");
                if (oldIri != null && newIri != null) {
                    emitCompensatingSignal(mm, "term_renamed", oldIri,
                            Map.of("superseded_by", newIri, "action", "rename_entity"));
                }
            });

    static final ChangeSetRecipe RENAME_ENTITIES_RECIPE = ChangeSetRecipe.of(
            RefactorTools::planRenameEntities,
            (mm, entry) -> {
                if (entry.plannerArguments == null) return;
                for (Map<String, Object> pair : Tools.objList(entry.plannerArguments, "renamed_pairs")) {
                    String oldIri = Tools.optString(pair, "old_iri");
                    String newIri = Tools.optString(pair, "new_iri");
                    if (oldIri != null && newIri != null) {
                        emitCompensatingSignal(mm, "term_renamed", oldIri,
                                Map.of("superseded_by", newIri, "action", "rename_entities"));
                    }
                }
            });

    static final ChangeSetRecipe DELETE_ENTITY_RECIPE = ChangeSetRecipe.of(
            (mm, replay) -> planDelete(
                    mm,
                    Tools.reqString(replay, "entity"),
                    Tools.optString(replay, "entity_type"),
                    Tools.optString(replay, "scope")),
            (mm, entry) -> {
                if (entry.plannerArguments == null) return;
                for (String iri : Tools.stringList(entry.plannerArguments, "target_iris")) {
                    emitCompensatingSignal(mm, "term_deleted", iri,
                            Map.of("action", "delete_entity"));
                }
            });

    private RefactorTools() {
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("rename_entity",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entityRef = Tools.reqString(a, "entity");
                    String newIriRef = Tools.reqString(a, "new_iri");
                    String scope = normalizeScope(Tools.optString(a, "scope"));
                    if (Tools.optBool(a, "preview", false)) {
                        return previewRename(ctx, a, entityRef, newIriRef, scope);
                    }
                    return WriteTools.write(ctx, ex, "rename " + entityRef + " to " + newIriRef,
                            mm -> renameEntity(mm, entityRef, newIriRef, scope, false));
                });

        tools.tool("rename_entities",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    if (Tools.optBool(a, "preview", false)) {
                        return previewRenameEntities(ctx, a);
                    }
                    String mode = normalizeRenameMode(Tools.optString(a, "mode"));
                    String scope = normalizeScope(Tools.optString(a, "scope"));
                    return WriteTools.write(ctx, ex, "rename_entities (" + mode + ", scope=" + scope + ")",
                            mm -> applyRenameEntities(mm, a));
                });

        tools.tool("delete_entity",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entityRef = Tools.reqString(a, "entity");
                    String entityType = Tools.optString(a, "entity_type");
                    String scope = normalizeScope(Tools.optString(a, "scope"));
                    if (Tools.optBool(a, "preview", false)) {
                        return previewDelete(ctx, a, entityRef, entityType, scope);
                    }
                    return WriteTools.write(ctx, ex, "delete entity " + entityRef
                            + (entityType != null ? " (" + entityType + ")" : "")
                            + ("active".equals(scope) ? "" : " (scope=" + scope + ")"),
                            mm -> deleteEntity(mm, entityRef, entityType, scope, false));
                });

        tools.tool("refactor_axioms",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String opRaw = Tools.reqString(a, "operation");
                    String scope = normalizeScope(Tools.optString(a, "scope"));
                    if (Tools.optBool(a, "preview", false)) {
                        return previewRefactorAxioms(ctx, a, opRaw, scope);
                    }
                    return WriteTools.write(ctx, ex, "refactor_axioms " + opRaw + " (scope=" + scope + ")",
                            mm -> applyRefactorAxioms(mm, a, opRaw, scope));
                });

        tools.tool("normalize_annotations",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String scope = normalizeScope(Tools.optString(a, "scope"));
                    if (Tools.optBool(a, "preview", false)) {
                        return previewNormalizeAnnotations(ctx, a, scope);
                    }
                    return WriteTools.write(ctx, ex, "normalize_annotations (scope=" + scope + ")",
                            mm -> applyNormalizeAnnotations(mm, a, scope));
                });

        tools.tool("transfer_axioms",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String actionRaw = Tools.reqString(a, "action");
                    OntologyRefactorService.TransferAction action = parseTransferAction(actionRaw);
                    String targetRef = Tools.optString(a, "target_ontology");
                    String newOntIri = Tools.optString(a, "new_ontology_iri");
                    String newVerIri = Tools.optString(a, "new_version_iri");
                    boolean keepActive = Tools.optBool(a, "keep_active", false);
                    validateTransferTargets(action, targetRef, newOntIri, newVerIri);

                    boolean preview = Tools.optBool(a, "preview", false);
                    if (preview) {
                        if (newOntIri != null) {
                            return ctx.access().compute(mm -> previewTransferToNew(
                                    mm, a, action, newOntIri));
                        }
                        return previewTransferAxioms(ctx, a, action);
                    }

                    CallToolResult denied = WriteTools.checkWriteAllowed(
                            ctx, ex, "transfer_axioms " + actionRaw);
                    if (denied != null) {
                        return denied;
                    }
                    return ctx.access().compute(mm -> applyTransferAxioms(
                            mm, a, action, targetRef, newOntIri, newVerIri, keepActive));
                });

        tools.tool("merge_ontologies",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    List<String> sourceRefs = Tools.stringList(a, "source_ontologies");
                    if (sourceRefs.isEmpty()) {
                        throw new ToolArgException("Provide at least one ontology in 'source_ontologies'.");
                    }
                    String targetRef = Tools.optString(a, "target_ontology");
                    String newOntIri = Tools.optString(a, "new_ontology_iri");
                    String newVerIri = Tools.optString(a, "new_version_iri");
                    boolean keepActive = Tools.optBool(a, "keep_active", false);
                    boolean copyAnnotations = Tools.optBool(a, "copy_ontology_annotations", true);
                    boolean copyImports = Tools.optBool(a, "copy_imports", true);
                    boolean removeMergedImports = Tools.optBool(a, "remove_merged_imports", true);
                    boolean preview = Tools.optBool(a, "preview", false);
                    validateMergeTargets(targetRef, newOntIri, newVerIri);

                    if (preview) {
                        return ctx.access().compute(mm -> executeMerge(
                                mm, sourceRefs, targetRef, newOntIri, newVerIri, keepActive,
                                copyAnnotations, copyImports, removeMergedImports, true));
                    }
                    CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex, "merge_ontologies");
                    if (denied != null) {
                        return denied;
                    }
                    return ctx.access().compute(mm -> executeMerge(
                            mm, sourceRefs, targetRef, newOntIri, newVerIri, keepActive,
                            copyAnnotations, copyImports, removeMergedImports, false));
                });
    }

    // ------------------------------------------------------------------ refactor_axioms

    static ChangePlanner.Plan planRefactorAxioms(OWLModelManager mm, Map<String, Object> a) {
        String opRaw = Tools.reqString(a, "operation");
        String scope = normalizeScope(Tools.optString(a, "scope"));
        OntologyRefactorService.AxiomRefactorResult res = computeAxiomRefactor(mm, a, opRaw, scope);
        return ChangeSetTools.planFromChanges(mm, res.changes());
    }

    private static OntologyRefactorService.AxiomRefactorResult computeAxiomRefactor(
            OWLModelManager mm, Map<String, Object> a, String opRaw, String scope) {
        OntologyRefactorService.AxiomRefactorOperation op;
        try {
            op = OntologyRefactorService.AxiomRefactorOperation.parse(opRaw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
        Set<OWLOntology> targets = resolveScope(mm, scope);
        Set<IRI> filter = resolveEntityIris(mm, Tools.stringList(a, "entities"));
        try {
            return OntologyRefactorService.planAxiomRefactoring(
                    op,
                    mm.getOWLDataFactory(),
                    mm.getActiveOntology(),
                    targets,
                    mm.getActiveOntology().getImportsClosure(),
                    filter);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static CallToolResult previewRefactorAxioms(
            ToolContext ctx, Map<String, Object> a, String opRaw, String scope) {
        Map<String, Object> meta = ctx.access().compute(mm -> {
            OntologyRefactorService.AxiomRefactorResult res = computeAxiomRefactor(mm, a, opRaw, scope);
            return buildRefactorMeta(mm, opRaw, scope, res, true,
                    res.changes().isEmpty()
                            ? "No axioms matched this refactoring."
                            : "Nothing was changed. Call commit_change_set with change_set_id to apply atomically.");
        });
        Map<String, Object> replay = new LinkedHashMap<>(a);
        replay.put("operation", opRaw);
        replay.put("scope", scope);
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planRefactorAxioms(mm, replay),
                REFACTOR_AXIOMS_RECIPE, replay, null, meta, null);
    }

    private static CallToolResult applyRefactorAxioms(
            OWLModelManager mm, Map<String, Object> a, String opRaw, String scope) {
        OntologyRefactorService.AxiomRefactorResult res = computeAxiomRefactor(mm, a, opRaw, scope);
        if (!res.changes().isEmpty()) {
            mm.applyChanges(res.changes());
        }
        String note = res.changes().isEmpty()
                ? "No axioms matched this refactoring."
                : "Applied " + opRaw + " (" + res.axiomsRemoved() + " removed, "
                        + res.axiomsAdded() + " added) in one undoable transaction.";
        return Tools.ok(buildRefactorMeta(mm, opRaw, scope, res, false, note));
    }

    private static Map<String, Object> buildRefactorMeta(
            OWLModelManager mm,
            String opRaw,
            String scope,
            OntologyRefactorService.AxiomRefactorResult res,
            boolean preview,
            String note) {
        List<Map<String, Object>> removedSample = new ArrayList<>();
        List<Map<String, Object>> addedSample = new ArrayList<>();
        for (OWLOntologyChange c : res.changes()) {
            if (c.isRemoveAxiom() && removedSample.size() < PREVIEW_SAMPLE_LIMIT) {
                removedSample.add(axiomSummary(mm, c.getAxiom()));
            } else if (c.isAddAxiom() && addedSample.size() < PREVIEW_SAMPLE_LIMIT) {
                addedSample.add(axiomSummary(mm, c.getAxiom()));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("preview", preview);
        out.put("operation", opRaw);
        out.put("scope", scope);
        out.put("changes", res.changes().size());
        out.put("axioms_removed", res.axiomsRemoved());
        out.put("axioms_added", res.axiomsAdded());
        out.put("affected_ontologies", res.affectedOntologies());
        out.put("warnings", res.warnings());
        out.put("removed_axioms_sample", removedSample);
        out.put("added_axioms_sample", addedSample);
        out.put("note", note);
        return out;
    }

    // ------------------------------------------------------------------ normalize_annotations

    static ChangePlanner.Plan planNormalizeAnnotations(OWLModelManager mm, Map<String, Object> a) {
        String scope = normalizeScope(Tools.optString(a, "scope"));
        OntologyRefactorService.AnnotationNormalizeResult res = computeNormalizeAnnotations(mm, a, scope);
        return ChangeSetTools.planFromChanges(mm, res.changes());
    }

    private static OntologyRefactorService.AnnotationNormalizeResult computeNormalizeAnnotations(
            OWLModelManager mm, Map<String, Object> a, String scope) {
        Set<OWLOntology> targets = resolveScope(mm, scope);
        Set<IRI> propFilter = resolveAnnotationPropertyIris(mm, Tools.stringList(a, "properties"));
        Set<IRI> entityFilter = resolveEntityIris(mm, Tools.stringList(a, "entities"));
        String langFilter = Tools.optString(a, "lang_filter");
        // Tools.optString maps "" to null (= no filter), but the documented contract is that an empty
        // lang_filter means "untagged literals only" — keep that intent instead of widening to every language.
        if (langFilter == null && a.get("lang_filter") != null) {
            langFilter = "none";
        }
        boolean trimWhitespace = Tools.optBool(a, "trim_whitespace", false);
        boolean collapseWhitespace = Tools.optBool(a, "collapse_whitespace", false);
        String setLang = Tools.optString(a, "set_lang");
        boolean overwriteLang = Tools.optBool(a, "overwrite_lang", false);
        boolean stripLang = Tools.optBool(a, "strip_lang", false);
        String fromPropRef = Tools.optString(a, "from_property");
        String toPropRef = Tools.optString(a, "to_property");
        OWLAnnotationProperty fromProp = fromPropRef == null
                ? null : Tools.annotationProperty(mm, fromPropRef, false);
        OWLAnnotationProperty toProp = toPropRef == null
                ? null : Tools.annotationProperty(mm, toPropRef, false);
        var cfg = new OntologyRefactorService.AnnotationNormalizeConfig(
                propFilter, entityFilter, langFilter, trimWhitespace, collapseWhitespace,
                setLang, overwriteLang, stripLang, fromProp, toProp);
        try {
            return OntologyRefactorService.planNormalizeAnnotations(
                    mm.getOWLDataFactory(),
                    targets,
                    mm.getActiveOntology().getImportsClosure(),
                    cfg);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static Set<IRI> resolveAnnotationPropertyIris(OWLModelManager mm, List<String> refs) {
        if (refs.isEmpty()) {
            return Set.of();
        }
        Set<IRI> iris = new LinkedHashSet<>();
        for (String ref : refs) {
            iris.add(Tools.annotationProperty(mm, ref, false).getIRI());
        }
        return Collections.unmodifiableSet(iris);
    }

    private static CallToolResult previewNormalizeAnnotations(
            ToolContext ctx, Map<String, Object> a, String scope) {
        Map<String, Object> meta = ctx.access().compute(mm -> {
            OntologyRefactorService.AnnotationNormalizeResult res =
                    computeNormalizeAnnotations(mm, a, scope);
            return buildNormalizeMeta(mm, scope, res, true,
                    res.changes().isEmpty()
                            ? "No annotations matched normalization criteria."
                            : "Nothing was changed. Call commit_change_set with change_set_id to apply atomically.");
        });
        Map<String, Object> replay = new LinkedHashMap<>(a);
        replay.put("scope", scope);
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planNormalizeAnnotations(mm, replay),
                NORMALIZE_ANNOTATIONS_RECIPE, replay, null, meta, null);
    }

    private static CallToolResult applyNormalizeAnnotations(
            OWLModelManager mm, Map<String, Object> a, String scope) {
        OntologyRefactorService.AnnotationNormalizeResult res =
                computeNormalizeAnnotations(mm, a, scope);
        if (!res.changes().isEmpty()) {
            mm.applyChanges(res.changes());
        }
        String note = res.changes().isEmpty()
                ? "No annotations matched normalization criteria."
                : "Normalized " + res.normalizedAxioms() + " annotation axiom(s) ("
                        + res.axiomsRemoved() + " removed, " + res.axiomsAdded()
                        + " added) in one undoable transaction.";
        return Tools.ok(buildNormalizeMeta(mm, scope, res, false, note));
    }

    private static Map<String, Object> buildNormalizeMeta(
            OWLModelManager mm,
            String scope,
            OntologyRefactorService.AnnotationNormalizeResult res,
            boolean preview,
            String note) {
        List<Map<String, Object>> removedSample = new ArrayList<>();
        List<Map<String, Object>> addedSample = new ArrayList<>();
        for (OWLOntologyChange c : res.changes()) {
            if (c.isRemoveAxiom() && removedSample.size() < PREVIEW_SAMPLE_LIMIT) {
                removedSample.add(axiomSummary(mm, c.getAxiom()));
            } else if (c.isAddAxiom() && addedSample.size() < PREVIEW_SAMPLE_LIMIT) {
                addedSample.add(axiomSummary(mm, c.getAxiom()));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("preview", preview);
        out.put("scope", scope);
        out.put("normalized_axioms", res.normalizedAxioms());
        out.put("changes", res.changes().size());
        out.put("axioms_removed", res.axiomsRemoved());
        out.put("axioms_added", res.axiomsAdded());
        out.put("affected_ontologies", res.affectedOntologies());
        out.put("warnings", res.warnings());
        out.put("removed_axioms_sample", removedSample);
        out.put("added_axioms_sample", addedSample);
        out.put("note", note);
        return out;
    }

    // ------------------------------------------------------------------ transfer_axioms

    static ChangePlanner.Plan planTransferAxioms(OWLModelManager mm, Map<String, Object> a) {
        OntologyRefactorService.TransferAction action = parseTransferAction(Tools.reqString(a, "action"));
        String targetRef = Tools.optString(a, "target_ontology");
        List<OWLOntology> sources = resolveSourceOntologies(mm, Tools.stringList(a, "source_ontologies"));
        OWLOntology target = action == OntologyRefactorService.TransferAction.DELETE
                ? null : resolveTargetOntology(mm, targetRef);
        OntologyRefactorService.TransferFilter filter = parseTransferFilter(mm, a);
        OntologyRefactorService.TransferResult res = computeTransfer(action, sources, target, filter);
        return ChangeSetTools.planFromChanges(mm, res.changes());
    }

    private static CallToolResult previewTransferAxioms(
            ToolContext ctx, Map<String, Object> a, OntologyRefactorService.TransferAction action) {
        String targetRef = Tools.optString(a, "target_ontology");
        Map<String, Object> meta = ctx.access().compute(mm -> {
            List<OWLOntology> sources = resolveSourceOntologies(mm, Tools.stringList(a, "source_ontologies"));
            OWLOntology target = action == OntologyRefactorService.TransferAction.DELETE
                    ? null : resolveTargetOntology(mm, targetRef);
            OntologyRefactorService.TransferFilter filter = parseTransferFilter(mm, a);
            OntologyRefactorService.TransferResult res = computeTransfer(action, sources, target, filter);
            return buildTransferMeta(mm, action, res, target == null ? null : OntologyRefactorService.ontologyLabel(target),
                    false, true,
                    res.changes().isEmpty()
                            ? "No axioms matched the transfer filter."
                            : "Nothing was changed. Call commit_change_set with change_set_id to apply atomically.");
        });
        Map<String, Object> replay = new LinkedHashMap<>(a);
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planTransferAxioms(mm, replay),
                TRANSFER_AXIOMS_RECIPE, replay, null, meta, null);
    }

    private static CallToolResult previewTransferToNew(
            OWLModelManager mm,
            Map<String, Object> a,
            OntologyRefactorService.TransferAction action,
            String newOntIri) {
        List<OWLOntology> sources = resolveSourceOntologies(mm, Tools.stringList(a, "source_ontologies"));
        OntologyRefactorService.TransferFilter filter = parseTransferFilter(mm, a);
        OntologyRefactorService.TransferResult res = computeTransfer(action, sources, null, filter);
        return Tools.ok(buildTransferMeta(mm, action, res, newOntIri, false, true,
                "Nothing was changed (a new ontology <" + newOntIri + "> would be created on apply). "
                        + "Re-run without 'preview' to apply."));
    }

    private static CallToolResult applyTransferAxioms(
            OWLModelManager mm,
            Map<String, Object> a,
            OntologyRefactorService.TransferAction action,
            String targetRef,
            String newOntIri,
            String newVerIri,
            boolean keepActive) {
        List<OWLOntology> sources = resolveSourceOntologies(mm, Tools.stringList(a, "source_ontologies"));
        OntologyRefactorService.TransferFilter filter = parseTransferFilter(mm, a);
        OWLOntology existingTarget = action == OntologyRefactorService.TransferAction.DELETE || newOntIri != null
                ? null : resolveTargetOntology(mm, targetRef);

        if (newOntIri != null) {
            OWLOntologyID newId = newVerIri != null
                    ? new OWLOntologyID(IRI.create(newOntIri), IRI.create(newVerIri))
                    : new OWLOntologyID(IRI.create(newOntIri));
            String collision = OntologyMetadataTools.idCollision(mm, mm.getActiveOntology(), newId);
            if (collision != null) {
                return Tools.error(collision);
            }
            OntologyRefactorService.TransferResult plan = computeTransfer(action, sources, null, filter);
            OWLOntology prevActive = mm.getActiveOntology();
            OWLOntology created;
            try {
                created = mm.createNewOntology(newId, null);
            } catch (OWLOntologyCreationException e) {
                throw new ToolArgException("Could not create target ontology '" + newOntIri + "': "
                        + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
            if (keepActive && prevActive != null && mm.getOntologies().contains(prevActive)) {
                mm.setActiveOntology(prevActive);
            }
            List<OWLOntologyChange> bound = new ArrayList<>(plan.changes().size());
            for (OWLOntologyChange c : plan.changes()) {
                if (c.isRemoveAxiom()) {
                    bound.add(c);
                } else if (c.isAddAxiom()) {
                    bound.add(new AddAxiom(created, c.getAxiom()));
                }
            }
            if (!bound.isEmpty()) {
                mm.applyChanges(bound);
            }
            return Tools.ok(buildTransferMeta(mm, action, plan,
                    OntologyRefactorService.ontologyLabel(created), true, false,
                    "Created ontology <" + newOntIri + "> and applied " + bound.size() + " change(s)."));
        }

        OntologyRefactorService.TransferResult plan = computeTransfer(action, sources, existingTarget, filter);
        if (!plan.changes().isEmpty()) {
            mm.applyChanges(plan.changes());
        }
        String targetLabel = existingTarget == null ? null
                : OntologyRefactorService.ontologyLabel(existingTarget);
        return Tools.ok(buildTransferMeta(mm, action, plan, targetLabel, false, false,
                plan.changes().isEmpty()
                        ? "No axioms matched the transfer filter."
                        : "Applied " + action.name().toLowerCase(java.util.Locale.ROOT)
                                + " (" + plan.changes().size() + " change(s)) in one undoable transaction."));
    }

    private static OntologyRefactorService.TransferResult computeTransfer(
            OntologyRefactorService.TransferAction action,
            List<OWLOntology> sources,
            OWLOntology targetOrNull,
            OntologyRefactorService.TransferFilter filter) {
        try {
            return OntologyRefactorService.planTransferAxioms(action, sources, targetOrNull, filter);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static Map<String, Object> buildTransferMeta(
            OWLModelManager mm,
            OntologyRefactorService.TransferAction action,
            OntologyRefactorService.TransferResult res,
            String targetLabel,
            boolean createdNew,
            boolean preview,
            String note) {
        List<Map<String, Object>> sample = new ArrayList<>();
        Set<OWLAxiom> sampled = new LinkedHashSet<>();
        for (OWLOntologyChange c : res.changes()) {
            if (sample.size() >= PREVIEW_SAMPLE_LIMIT) break;
            if (c.isAxiomChange() && sampled.add(c.getAxiom())) {
                sample.add(axiomSummary(mm, c.getAxiom()));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("preview", preview);
        out.put("action", action.name().toLowerCase(java.util.Locale.ROOT));
        out.put("source_ontologies", res.sourceOntologies());
        out.put("target_ontology", targetLabel);
        out.put("created_new_ontology", createdNew);
        out.put("matched_axioms", res.matchedAxioms());
        out.put("axioms_removed", res.axiomsRemoved());
        out.put("axioms_added", res.axiomsAdded());
        out.put("changes", res.changes().size());
        out.put("axioms_sample", sample);
        out.put("note", note);
        return out;
    }

    // ------------------------------------------------------------------ merge_ontologies

    private static CallToolResult executeMerge(
            OWLModelManager mm,
            List<String> sourceRefs,
            String targetRef,
            String newOntIri,
            String newVerIri,
            boolean keepActive,
            boolean copyAnnotations,
            boolean copyImports,
            boolean removeMergedImports,
            boolean preview) {
        List<OWLOntology> sources = resolveSourceOntologies(mm, sourceRefs);
        OWLOntology existingTarget = newOntIri != null ? null : resolveTargetOntology(mm, targetRef);

        if (preview) {
            OntologyRefactorService.MergeResult plan = OntologyRefactorService.planMergeOntologies(
                    mm.getOWLDataFactory(), sources, existingTarget,
                    copyAnnotations, copyImports, removeMergedImports);
            String targetLabel = existingTarget != null
                    ? OntologyRefactorService.ontologyLabel(existingTarget) : newOntIri;
            return Tools.ok(buildMergeMeta(mm, plan, targetLabel, false, true, false,
                    "Nothing was changed. Re-run without 'preview' to apply."));
        }

        if (newOntIri != null) {
            OWLOntologyID newId = newVerIri != null
                    ? new OWLOntologyID(IRI.create(newOntIri), IRI.create(newVerIri))
                    : new OWLOntologyID(IRI.create(newOntIri));
            String collision = OntologyMetadataTools.idCollision(mm, mm.getActiveOntology(), newId);
            if (collision != null) {
                return Tools.error(collision);
            }
            OntologyRefactorService.MergeResult plan = OntologyRefactorService.planMergeOntologies(
                    mm.getOWLDataFactory(), sources, null,
                    copyAnnotations, copyImports, false);
            OWLOntology prevActive = mm.getActiveOntology();
            OWLOntology created;
            try {
                created = mm.createNewOntology(newId, null);
            } catch (OWLOntologyCreationException e) {
                throw new ToolArgException("Could not create target ontology '" + newOntIri + "': "
                        + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
            if (keepActive && prevActive != null && mm.getOntologies().contains(prevActive)) {
                mm.setActiveOntology(prevActive);
            }
            List<OWLOntologyChange> bound = new ArrayList<>(plan.changes().size());
            for (OWLOntologyChange c : plan.changes()) {
                if (c instanceof AddAxiom add) {
                    bound.add(new AddAxiom(created, add.getAxiom()));
                } else if (c instanceof AddOntologyAnnotation ann) {
                    bound.add(new AddOntologyAnnotation(created, ann.getAnnotation()));
                } else if (c instanceof AddImport imp) {
                    bound.add(new AddImport(created, imp.getImportDeclaration()));
                }
            }
            if (!bound.isEmpty()) {
                mm.applyChanges(bound);
            }
            return Tools.ok(buildMergeMeta(mm, plan, OntologyRefactorService.ontologyLabel(created),
                    true, false, true,
                    "Merged " + sources.size() + " ontology/ontologies into new ontology <"
                            + newOntIri + ">."));
        }

        OntologyRefactorService.MergeResult plan = OntologyRefactorService.planMergeOntologies(
                mm.getOWLDataFactory(), sources, existingTarget,
                copyAnnotations, copyImports, removeMergedImports);
        if (!plan.changes().isEmpty()) {
            mm.applyChanges(plan.changes());
        }
        String targetLabel = OntologyRefactorService.ontologyLabel(existingTarget);
        return Tools.ok(buildMergeMeta(mm, plan, targetLabel, false, false, true,
                plan.changes().isEmpty()
                        ? "Target ontology already contains all axioms, annotations, and imports."
                        : "Merged " + sources.size() + " ontology/ontologies into <"
                                + targetLabel + "> in one undoable transaction."));
    }

    private static Map<String, Object> buildMergeMeta(
            OWLModelManager mm,
            OntologyRefactorService.MergeResult plan,
            String targetLabel,
            boolean createdNew,
            boolean preview,
            boolean merged,
            String note) {
        List<Map<String, Object>> sample = new ArrayList<>();
        for (OWLOntologyChange c : plan.changes()) {
            if (sample.size() >= PREVIEW_SAMPLE_LIMIT) break;
            if (c.isAddAxiom()) {
                sample.add(axiomSummary(mm, c.getAxiom()));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("preview", preview);
        out.put("merged", merged);
        out.put("source_ontologies", plan.sourceOntologies());
        out.put("target_ontology", targetLabel);
        out.put("created_new_ontology", createdNew);
        out.put("axioms_added", plan.axiomsAdded());
        out.put("annotations_added", plan.annotationsAdded());
        out.put("imports_added", plan.importsAdded());
        out.put("imports_removed", plan.importsRemoved());
        out.put("changes", plan.changes().size());
        out.put("axioms_sample", sample);
        out.put("note", note);
        return out;
    }

    // ------------------------------------------------------------------ Helpers

    private static OntologyRefactorService.TransferAction parseTransferAction(String raw) {
        try {
            return OntologyRefactorService.TransferAction.parse(raw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static void validateTransferTargets(
            OntologyRefactorService.TransferAction action,
            String targetRef,
            String newOntIri,
            String newVerIri) {
        if (action == OntologyRefactorService.TransferAction.DELETE) {
            if (targetRef != null || newOntIri != null || newVerIri != null) {
                throw new ToolArgException("action=delete does not accept target_ontology,"
                        + " new_ontology_iri, or new_version_iri.");
            }
            return;
        }
        if ((targetRef == null) == (newOntIri == null)) {
            throw new ToolArgException("Specify exactly one of 'target_ontology' or"
                    + " 'new_ontology_iri' for action=" + action.name().toLowerCase(java.util.Locale.ROOT) + ".");
        }
        if (newVerIri != null && newOntIri == null) {
            throw new ToolArgException("'new_version_iri' requires 'new_ontology_iri'.");
        }
    }

    private static void validateMergeTargets(String targetRef, String newOntIri, String newVerIri) {
        if ((targetRef == null) == (newOntIri == null)) {
            throw new ToolArgException("Specify exactly one of 'target_ontology' or 'new_ontology_iri'.");
        }
        if (newVerIri != null && newOntIri == null) {
            throw new ToolArgException("'new_version_iri' requires 'new_ontology_iri'.");
        }
    }

    private static List<OWLOntology> resolveSourceOntologies(OWLModelManager mm, List<String> refs) {
        if (refs.isEmpty()) {
            return List.of(mm.getActiveOntology());
        }
        List<OWLOntology> result = new ArrayList<>();
        Set<OWLOntology> seen = new LinkedHashSet<>();
        for (String ref : refs) {
            OWLOntology ont = OntologyDocumentTools.findLoadedOntology(mm, ref);
            if (ont == null) {
                throw new ToolArgException("No loaded ontology matches '" + ref
                        + "'. See list_ontologies for loaded ontology ids.");
            }
            if (seen.add(ont)) {
                result.add(ont);
            }
        }
        return result;
    }

    private static OWLOntology resolveTargetOntology(OWLModelManager mm, String ref) {
        if (ref == null || ref.isBlank()) {
            throw new ToolArgException("'target_ontology' is required.");
        }
        OWLOntology ont = OntologyDocumentTools.findLoadedOntology(mm, ref);
        if (ont == null) {
            throw new ToolArgException("No loaded ontology matches target_ontology='" + ref
                    + "'. See list_ontologies for loaded ontology ids.");
        }
        return ont;
    }

    static OWLOntology resolveTargetOntologyOrActive(
            OWLModelManager mm, String opOntRef, String defaultOntRef) {
        String ref = (opOntRef != null && !opOntRef.isBlank()) ? opOntRef : defaultOntRef;
        if (ref == null || ref.isBlank()) {
            return mm.getActiveOntology();
        }
        OWLOntology ont = OntologyDocumentTools.findLoadedOntology(mm, ref);
        if (ont == null) {
            throw new ToolArgException("No loaded ontology matches ontology='" + ref
                    + "'. See list_ontologies for loaded ontology ids.");
        }
        return ont;
    }

    private static OntologyRefactorService.TransferFilter parseTransferFilter(
            OWLModelManager mm, Map<String, Object> a) {
        try {
            Set<AxiomType<?>> types = OntologyRefactorService.resolveAxiomTypes(
                    Tools.stringList(a, "axiom_types"));
            Set<IRI> referenced = resolveEntityIris(mm, Tools.stringList(a, "referenced_entities"));
            Set<IRI> defined = resolveEntityIris(mm, Tools.stringList(a, "defined_entities"));
            Profiles profile = OntologyRefactorService.resolveProfile(
                    Tools.optString(a, "profile_violations"));
            boolean includeAll = Tools.optBool(a, "include_all", false);
            return new OntologyRefactorService.TransferFilter(types, referenced, defined, profile, includeAll);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static Set<IRI> resolveEntityIris(OWLModelManager mm, List<String> refs) {
        if (refs.isEmpty()) {
            return Set.of();
        }
        Set<IRI> iris = new LinkedHashSet<>();
        for (String ref : refs) {
            Set<OWLEntity> found = Tools.findEntities(mm, ref);
            if (!found.isEmpty()) {
                for (OWLEntity e : found) {
                    iris.add(e.getIRI());
                }
            } else {
                IRI iri = Tools.asIri(ref);
                if (iri == null) {
                    throw new ToolArgException("Entity not found: '" + ref + "'.");
                }
                iris.add(iri);
            }
        }
        return Collections.unmodifiableSet(iris);
    }

    private static Map<String, Object> axiomSummary(OWLModelManager mm, OWLAxiom ax) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("axiom_type", ax.getAxiomType().getName());
        row.put("rendering", Tools.renderAxiom(mm, ax));
        return row;
    }

    // ------------------------------------------------------------------ rename_entity / delete_entity

    static ChangePlanner.Plan planRename(OWLModelManager mm, String entityRef, String newIriRef) {
        return planRename(mm, entityRef, newIriRef, "active");
    }

    static ChangePlanner.Plan planRename(OWLModelManager mm, String entityRef, String newIriRef,
            String scopeRaw) {
        String scope = normalizeScope(scopeRaw);
        OWLEntity entity = Tools.findEntity(mm, entityRef);
        if (entity == null) {
            throw new ToolArgException("Entity not found: '" + entityRef + "'.");
        }
        IRI newIri = EntityResolver.requireAbsoluteIri(mm, newIriRef, "new_iri");
        IRI oldIri = entity.getIRI();
        if (oldIri.equals(newIri)) {
            throw new ToolArgException("The entity already has IRI <" + newIri + ">.");
        }
        Set<OWLOntology> targets = resolveScope(mm, scope);
        OntologyRefactorService.RenameEntityResult plan = OntologyRefactorService.planRenameEntity(
                mm.getOWLOntologyManager(), targets, renameCollisionScope(mm, targets),
                oldIri, newIri);
        if (plan.changes().isEmpty()) {
            throw new ToolArgException("Nothing to rename: <" + oldIri + "> is not referenced "
                    + "in scope '" + scope + "'.");
        }
        return ChangeSetTools.planFromChanges(mm, plan.changes());
    }

    static ChangePlanner.Plan planDelete(OWLModelManager mm, String entityRef, String entityType) {
        return planDelete(mm, entityRef, entityType, "active");
    }

    static ChangePlanner.Plan planDelete(OWLModelManager mm, String entityRef, String entityType,
            String scopeRaw) {
        String scope = normalizeScope(scopeRaw);
        Set<OWLEntity> targets = resolveTargets(mm, entityRef, entityType);
        if (targets.isEmpty()) {
            throw new ToolArgException("Entity not found: '" + entityRef + "'"
                    + (entityType != null ? " of type " + entityType : "") + ".");
        }
        Set<OWLOntology> ontTargets = resolveScope(mm, scope);
        List<OWLOntologyChange> changes = deleteChanges(targets, ontTargets, entityType);
        if (changes.isEmpty()) {
            throw new ToolArgException("Nothing to delete: " + describe(mm, targets)
                    + " is not referenced in scope '" + scope + "'.");
        }
        return ChangeSetTools.planFromChanges(mm, changes);
    }

    /**
     * Collect all deletion changes across {@code ontTargets} using Protégé's {@link ReferenceFinder}
     * so referencing axioms (including annotation assertions whose subject or value is the target
     * IRI) and referencing ontology annotations are removed consistently with Protégé's
     * {@code OWLEntityDeleter}. When {@code entityType} restricts deletion to a single punned type
     * and another type with the same IRI survives in an ontology, IRI-level annotations belonging to
     * the surviving entity are preserved.
     */
    static List<OWLOntologyChange> deleteChanges(
            Set<OWLEntity> targets, Set<OWLOntology> ontTargets, String entityType) {
        ReferenceFinder finder = new ReferenceFinder();
        List<OWLOntologyChange> changes = new ArrayList<>();
        for (OWLOntology ont : ontTargets) {
            boolean partialPun = entityType != null && hasSurvivingPunnedEntity(ont, targets);
            if (!partialPun) {
                ReferenceFinder.ReferenceSet refs = finder.getReferenceSet(targets, ont);
                for (OWLAxiom ax : refs.getReferencingAxioms()) {
                    changes.add(new RemoveAxiom(ont, ax));
                }
                for (OWLAnnotation ann : refs.getReferencingOntologyAnnotations()) {
                    changes.add(new RemoveOntologyAnnotation(ont, ann));
                }
            } else {
                Set<OWLAxiom> removedAxioms = new LinkedHashSet<>();
                for (OWLEntity target : targets) {
                    removedAxioms.addAll(ont.getReferencingAxioms(target));
                }
                for (OWLAxiom ax : removedAxioms) {
                    changes.add(new RemoveAxiom(ont, ax));
                }
                for (OWLAnnotation ann : ont.getAnnotations()) {
                    if (targets.contains(ann.getProperty())) {
                        changes.add(new RemoveOntologyAnnotation(ont, ann));
                    }
                }
            }
        }
        return changes;
    }

    private static boolean hasSurvivingPunnedEntity(OWLOntology ont, Set<OWLEntity> targets) {
        for (OWLEntity target : targets) {
            for (OWLEntity inSig : ont.getEntitiesInSignature(target.getIRI())) {
                if (!targets.contains(inSig)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static CallToolResult previewRename(ToolContext ctx, Map<String, Object> a,
            String entityRef, String newIriRef, String scope) {
        Map<String, Object> meta = ctx.access().compute(mm -> {
            OWLEntity entity = Tools.findEntity(mm, entityRef);
            if (entity == null) {
                throw new ToolArgException("Entity not found: '" + entityRef + "'.");
            }
            IRI newIri = EntityResolver.requireAbsoluteIri(mm, newIriRef, "new_iri");
            IRI oldIri = entity.getIRI();
            if (oldIri.equals(newIri)) {
                throw new ToolArgException("The entity already has IRI <" + newIri + ">.");
            }
            Set<OWLOntology> targets = resolveScope(mm, scope);
            OntologyRefactorService.RenameEntityResult res = OntologyRefactorService.planRenameEntity(
                    mm.getOWLOntologyManager(), targets, renameCollisionScope(mm, targets),
                    oldIri, newIri);
            List<OWLOntologyChange> changes = res.changes();
            if (changes.isEmpty()) {
                throw new ToolArgException("Nothing to rename: <" + oldIri + "> is not referenced "
                        + "in scope '" + scope + "'.");
            }
            List<Map<String, Object>> sample = new ArrayList<>();
            for (OWLOntologyChange c : changes) {
                if (sample.size() >= PREVIEW_SAMPLE_LIMIT) break;
                if (c.isAddAxiom()) sample.add(Tools.axiomJson(mm, c.getAxiom()));
            }
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("preview", true);
            extra.put("old_iri", oldIri.toString());
            extra.put("new_iri", newIri.toString());
            extra.put("scope", scope);
            extra.put("affected_ontologies", res.affectedOntologies());
            extra.put("changes", changes.size());
            extra.put("new_iri_already_in_signature", res.collision());
            extra.put("rewritten_axioms_sample", sample);
            if (hasOntologyAnnotationChanges(changes)) {
                // A change set carries axiom changes only; an ontology header annotation that references
                // the entity is rewritten too, so report the rewrite without a committable change set (as
                // delete_entity does) instead of failing the whole preview.
                extra.put("committable", false);
                extra.put("note", "Nothing was changed. An ontology annotation references this entity, so "
                        + "this rename cannot be staged as a change set; re-run without 'preview' to apply "
                        + "(it rewrites the header annotation too).");
            } else {
                extra.put("note", "Nothing was changed. Call commit_change_set with change_set_id "
                        + "to apply atomically.");
            }
            return extra;
        });
        if (Boolean.FALSE.equals(meta.get("committable"))) {
            return Tools.ok(meta);
        }
        Map<String, Object> replay = new LinkedHashMap<>();
        replay.put("entity", entityRef);
        replay.put("new_iri", newIriRef);
        replay.put("old_iri", meta.get("old_iri"));
        replay.put("scope", scope);
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planRename(mm, entityRef, newIriRef, scope),
                RENAME_ENTITY_RECIPE, replay, null, meta, null);
    }

    /** Where a rename's new IRI may already exist: the active imports closure plus every ontology being rewritten. */
    private static Set<OWLOntology> renameCollisionScope(OWLModelManager mm, Set<OWLOntology> targets) {
        Set<OWLOntology> scope = new LinkedHashSet<>(mm.getActiveOntology().getImportsClosure());
        scope.addAll(targets);
        return scope;
    }

    private static boolean hasOntologyAnnotationChanges(List<OWLOntologyChange> changes) {
        for (OWLOntologyChange change : changes) {
            if (!change.isAxiomChange()) {
                return true;
            }
        }
        return false;
    }

    private static CallToolResult previewDelete(ToolContext ctx, Map<String, Object> a,
            String entityRef, String entityType, String scope) {
        record DeleteMeta(Map<String, Object> extra, List<String> targetIris,
                boolean hasOntologyAnnotationChanges) {}
        DeleteMeta meta = ctx.access().compute(mm -> {
            Set<OWLEntity> targets = resolveTargets(mm, entityRef, entityType);
            if (targets.isEmpty()) {
                throw new ToolArgException("Entity not found: '" + entityRef + "'"
                        + (entityType != null ? " of type " + entityType : "") + ".");
            }
            Set<OWLOntology> ontTargets = resolveScope(mm, scope);
            List<OWLOntologyChange> changes = deleteChanges(targets, ontTargets, entityType);
            if (changes.isEmpty()) {
                throw new ToolArgException("Nothing to delete: " + describe(mm, targets)
                        + " is not referenced in scope '" + scope + "'.");
            }
            List<Map<String, Object>> targetsJson = new ArrayList<>();
            List<String> iris = new ArrayList<>();
            for (OWLEntity e : targets) {
                targetsJson.add(Tools.entityJson(mm, e));
                iris.add(e.getIRI().toString());
            }
            int removedAxioms = 0;
            int removedOntologyAnnotations = 0;
            List<Map<String, Object>> sample = new ArrayList<>();
            for (OWLOntologyChange c : changes) {
                if (c.isRemoveAxiom()) {
                    removedAxioms++;
                    if (sample.size() < PREVIEW_SAMPLE_LIMIT) {
                        sample.add(Tools.axiomJson(mm, c.getAxiom()));
                    }
                } else if (c instanceof RemoveOntologyAnnotation) {
                    removedOntologyAnnotations++;
                }
            }
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("preview", true);
            extra.put("would_delete", targetsJson);
            extra.put("scope", scope);
            extra.put("affected_ontologies", OntologyRefactorService.affectedOntologyLabels(changes));
            extra.put("removed_axioms", removedAxioms);
            if (removedOntologyAnnotations > 0) {
                extra.put("removed_ontology_annotations", removedOntologyAnnotations);
            }
            extra.put("removed_axioms_sample", sample);
            extra.put("note", removedOntologyAnnotations > 0
                    ? "Nothing was deleted. Re-run without 'preview' to apply (includes ontology annotation removals)."
                    : "Nothing was deleted. Call commit_change_set with change_set_id to apply atomically.");
            return new DeleteMeta(extra, iris, removedOntologyAnnotations > 0);
        });
        if (meta.hasOntologyAnnotationChanges()) {
            return Tools.ok(meta.extra());
        }
        Map<String, Object> replay = new LinkedHashMap<>();
        replay.put("entity", entityRef);
        if (entityType != null) replay.put("entity_type", entityType);
        replay.put("scope", scope);
        replay.put("target_iris", meta.targetIris());
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planDelete(mm, entityRef, entityType, scope),
                DELETE_ENTITY_RECIPE, replay, null, meta.extra(), null);
    }

    /**
     * Compute (and unless {@code preview}, apply) the rename. The change list is the same either
     * way, so what the preview reports is exactly what an apply would do.
     */
    static CallToolResult renameEntity(OWLModelManager mm, String entityRef, String newIriRef,
            boolean preview) {
        return renameEntity(mm, entityRef, newIriRef, "active", preview);
    }

    static CallToolResult renameEntity(OWLModelManager mm, String entityRef, String newIriRef,
            String scopeRaw, boolean preview) {
        String scope = normalizeScope(scopeRaw);
        OWLEntity entity = Tools.findEntity(mm, entityRef);
        if (entity == null) {
            return Tools.error("Entity not found: '" + entityRef + "'.");
        }
        IRI newIri;
        try {
            newIri = EntityResolver.requireAbsoluteIri(mm, newIriRef, "new_iri");
        } catch (ToolArgException invalid) {
            return Tools.error(invalid.getMessage());
        }
        IRI oldIri = entity.getIRI();
        if (oldIri.equals(newIri)) {
            return Tools.error("The entity already has IRI <" + newIri + ">.");
        }
        Set<OWLOntology> targets = resolveScope(mm, scope);
        OntologyRefactorService.RenameEntityResult res = OntologyRefactorService.planRenameEntity(
                mm.getOWLOntologyManager(), targets, renameCollisionScope(mm, targets),
                oldIri, newIri);
        List<OWLOntologyChange> changes = res.changes();
        if (changes.isEmpty()) {
            return Tools.error("Nothing to rename: <" + oldIri + "> is not referenced "
                    + "in scope '" + scope + "'.");
        }
        if (preview) {
            List<Map<String, Object>> sample = new ArrayList<>();
            for (OWLOntologyChange c : changes) {
                if (sample.size() >= PREVIEW_SAMPLE_LIMIT) {
                    break;
                }
                if (c.isAddAxiom()) {
                    sample.add(Tools.axiomJson(mm, c.getAxiom()));
                }
            }
            return Tools.json()
                    .put("preview", true)
                    .put("old_iri", oldIri.toString())
                    .put("new_iri", newIri.toString())
                    .put("scope", scope)
                    .put("affected_ontologies", res.affectedOntologies())
                    .put("changes", changes.size())
                    .put("new_iri_already_in_signature", res.collision())
                    .put("rewritten_axioms_sample", sample)
                    .put("note", "Nothing was changed. The sample shows how referencing axioms "
                            + "would read after the rename"
                            + (res.collision() ? "; the new IRI already occurs in the signature, so "
                                    + "renaming would merge the two entities" : "")
                            + ". Re-run without 'preview' to apply.")
                    .result();
        }
        mm.applyChanges(changes);
        emitCompensatingSignal(mm, "term_renamed", oldIri.toString(),
                Map.of("superseded_by", newIri.toString(), "action", "rename_entity"));
        Tools.Json json = Tools.json()
                .put("renamed", true)
                .put("old_iri", oldIri.toString())
                .put("new_iri", newIri.toString())
                .put("changes", changes.size());
        if (res.collision()) {
            // The new IRI already existed, so the two entities are now one (labels and axioms merged).
            json.put("new_iri_already_in_signature", true);
            json.put("warning", "The new IRI already occurred in the signature, so this rename merged the "
                    + "two entities. Use undo_change if that was not intended.");
        }
        if (!"active".equals(scope)) {
            json.put("scope", scope);
            json.put("affected_ontologies", res.affectedOntologies());
        }
        return json.result();
    }

    /**
     * Compute (and unless {@code preview}, apply) the delete. The change list is the same either
     * way, so the previewed blast radius is exactly what an apply would remove.
     */
    static CallToolResult deleteEntity(OWLModelManager mm, String entityRef, String entityType,
            boolean preview) {
        return deleteEntity(mm, entityRef, entityType, "active", preview);
    }

    static CallToolResult deleteEntity(OWLModelManager mm, String entityRef, String entityType,
            String scopeRaw, boolean preview) {
        String scope = normalizeScope(scopeRaw);
        Set<OWLEntity> targets = resolveTargets(mm, entityRef, entityType);
        if (targets.isEmpty()) {
            return Tools.error("Entity not found: '" + entityRef + "'"
                    + (entityType != null ? " of type " + entityType : "") + ".");
        }
        Set<OWLOntology> ontTargets = resolveScope(mm, scope);
        List<OWLOntologyChange> changes = deleteChanges(targets, ontTargets, entityType);
        if (changes.isEmpty()) {
            return Tools.error("Nothing to delete: " + describe(mm, targets)
                    + ("active".equals(scope)
                            ? " is not referenced in the active ontology."
                            : " is not referenced in scope '" + scope + "'."));
        }
        int removedAxioms = 0;
        int removedOntologyAnnotations = 0;
        for (OWLOntologyChange c : changes) {
            if (c.isRemoveAxiom()) {
                removedAxioms++;
            } else if (c instanceof RemoveOntologyAnnotation) {
                removedOntologyAnnotations++;
            }
        }
        List<Map<String, Object>> targetsJson = new ArrayList<>();
        for (OWLEntity e : targets) {
            targetsJson.add(Tools.entityJson(mm, e));
        }
        if (preview) {
            List<Map<String, Object>> sample = new ArrayList<>();
            for (OWLOntologyChange c : changes) {
                if (sample.size() >= PREVIEW_SAMPLE_LIMIT) {
                    break;
                }
                if (c.isRemoveAxiom()) {
                    sample.add(Tools.axiomJson(mm, c.getAxiom()));
                }
            }
            Tools.Json json = Tools.json()
                    .put("preview", true)
                    .put("would_delete", targetsJson)
                    .put("scope", scope)
                    .put("affected_ontologies", OntologyRefactorService.affectedOntologyLabels(changes))
                    .put("removed_axioms", removedAxioms);
            if (removedOntologyAnnotations > 0) {
                json.put("removed_ontology_annotations", removedOntologyAnnotations);
            }
            return json
                    .put("removed_axioms_sample", sample)
                    .put("note", "Nothing was deleted. Every counted axiom would be removed from "
                            + ("active".equals(scope) ? "the active ontology" : "scope '" + scope + "'")
                            + ". Re-run without 'preview' to apply.")
                    .result();
        }
        mm.applyChanges(changes);
        for (OWLEntity target : targets) {
            emitCompensatingSignal(mm, "term_deleted", target.getIRI().toString(),
                    Map.of("action", "delete_entity"));
        }
        Tools.Json json = Tools.json()
                .put("deleted", targetsJson)
                .put("removed_axioms", removedAxioms);
        if (removedOntologyAnnotations > 0) {
            json.put("removed_ontology_annotations", removedOntologyAnnotations);
        }
        if (!"active".equals(scope)) {
            json.put("scope", scope);
            json.put("affected_ontologies", OntologyRefactorService.affectedOntologyLabels(changes));
        }
        return json.result();
    }

    static void emitCompensatingSignal(OWLModelManager mm, String signalType,
            String subjectIri, Map<String, Object> metadata) {
        try {
            java.io.File docFolder = SidecarPaths.documentFolder(mm.getOWLOntologyManager(), mm.getActiveOntology());
            if (docFolder == null) {
                return;
            }
            java.nio.file.Path docFile = SidecarPaths.toFile(
                    mm.getOWLOntologyManager().getOntologyDocumentIRI(mm.getActiveOntology())).toPath();
            io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy =
                    io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(null, docFile);
            if (policy == null || !policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
                return;
            }
            java.nio.file.Path root = policy.projectRoot().toRealPath();
            java.nio.file.Path store = io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore
                    .resolveStorePath(policy, root);
            io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore.append(root, store,
                    List.of(new io.github.hakjuoh.protege_mcp.grounding.GroundingSignalRecord(
                            1, signalType, "retract",
                            subjectIri, null, null, null, null, List.of(),
                            null, null, null, null, null, null, null, null, metadata)));
        } catch (java.io.IOException | RuntimeException ignored) {
            // Best-effort compensating signal.
        }
    }

    /** Resolve the entities to delete: all puns at the IRI, or just the one matching {@code entityType}. */
    private static Set<OWLEntity> resolveTargets(OWLModelManager mm, String entityRef, String entityType) {
        Set<OWLEntity> all = Tools.findEntities(mm, entityRef);
        if (entityType == null) {
            return all;
        }
        String want = entityType.toLowerCase();
        Set<OWLEntity> filtered = new TreeSet<>(byTypeThenIri());
        for (OWLEntity e : all) {
            if (typeKey(e).equals(want)) {
                filtered.add(e);
            }
        }
        return filtered;
    }

    private static String typeKey(OWLEntity e) {
        if (e.isOWLClass()) {
            return "class";
        }
        if (e.isOWLObjectProperty()) {
            return "object_property";
        }
        if (e.isOWLDataProperty()) {
            return "data_property";
        }
        if (e.isOWLAnnotationProperty()) {
            return "annotation_property";
        }
        if (e.isOWLNamedIndividual()) {
            return "individual";
        }
        if (e.isOWLDatatype()) {
            return "datatype";
        }
        return e.getEntityType().getName().toLowerCase();
    }

    private static java.util.Comparator<OWLEntity> byTypeThenIri() {
        return java.util.Comparator.comparing(e -> e.getEntityType().getName() + " " + e.getIRI());
    }

    private static String describe(OWLModelManager mm, Set<OWLEntity> targets) {
        if (targets.size() == 1) {
            OWLEntity e = targets.iterator().next();
            return e.getEntityType().getName() + " " + Tools.renderEntity(mm, e);
        }
        StringBuilder sb = new StringBuilder(targets.size() + " entities at <");
        sb.append(targets.iterator().next().getIRI()).append(">");
        return sb.toString();
    }

    // ------------------------------------------------------------------ rename_entities / scope

    static String normalizeScope(String raw) {
        try {
            return io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope
                    .parse(raw, io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope.ACTIVE)
                    .wireName();
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException(invalid.getMessage());
        }
    }

    static Set<OWLOntology> resolveScope(OWLModelManager mm, String scope) {
        io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope parsed;
        try {
            parsed = io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope
                    .parse(scope, io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope.ACTIVE);
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException(invalid.getMessage());
        }
        return switch (parsed) {
            case ACTIVE -> Collections.singleton(mm.getActiveOntology());
            case IMPORTS_CLOSURE -> mm.getActiveOntology().getImportsClosure();
            case LOADED -> mm.getOntologies();
        };
    }

    enum RenameMode {
        SEARCH_REPLACE("search_replace"),
        IRIS_TO_LABELS("iris_to_labels");

        private final String wireName;

        RenameMode(String wireName) {
            this.wireName = wireName;
        }

        String wireName() {
            return wireName;
        }

        static RenameMode parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return SEARCH_REPLACE;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "search_replace" -> SEARCH_REPLACE;
                case "iris_to_labels" -> IRIS_TO_LABELS;
                default -> throw new ToolArgException("Unknown mode '" + raw
                        + "'. Use search_replace (default) or iris_to_labels.");
            };
        }
    }

    private static String normalizeRenameMode(String raw) {
        return RenameMode.parse(raw).wireName();
    }

    private static Set<EntityType<?>> parseEntityTypes(Map<String, Object> a) {
        List<String> raw = Tools.stringList(a, "entity_types");
        if (raw.isEmpty()) {
            return Set.of();
        }
        Set<EntityType<?>> types = new LinkedHashSet<>();
        for (String item : raw) {
            var parsed = io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType.parseStrict(item);
            if (parsed == null) {
                throw new ToolArgException("Unknown entity_type '" + item + "'.");
            }
            types.add(parsed.owlEntityType());
        }
        return Collections.unmodifiableSet(types);
    }

    private static OntologyRefactorService.BatchRenameResult computeBatchRename(
            OWLModelManager mm, Map<String, Object> a) {
        String mode = normalizeRenameMode(Tools.optString(a, "mode"));
        String scope = normalizeScope(Tools.optString(a, "scope"));
        Set<OWLOntology> targets = resolveScope(mm, scope);
        Set<OWLOntology> collisionScope = "loaded".equals(scope)
                ? mm.getOntologies() : mm.getActiveOntology().getImportsClosure();
        Set<EntityType<?>> entityTypes = parseEntityTypes(a);
        String nsFilter = Tools.optString(a, "namespace_filter");
        try {
            if ("search_replace".equals(mode)) {
                String find = Tools.reqString(a, "find");
                String replace = Tools.optString(a, "replace");
                boolean regex = Tools.optBool(a, "regex", false);
                String matchTargetRaw = Tools.optString(a, "match_target");
                OntologyRefactorService.MatchTarget matchTarget = matchTargetRaw == null
                        ? OntologyRefactorService.MatchTarget.IRI
                        : switch (matchTargetRaw.trim().toLowerCase(Locale.ROOT)) {
                            case "iri" -> OntologyRefactorService.MatchTarget.IRI;
                            case "local_name" -> OntologyRefactorService.MatchTarget.LOCAL_NAME;
                            default -> throw new ToolArgException("Unknown match_target '"
                                    + matchTargetRaw + "'. Use iri or local_name.");
                        };
                return OntologyRefactorService.planSearchReplaceRename(
                        mm.getOWLOntologyManager(), targets, collisionScope,
                        find, replace, regex, matchTarget, entityTypes, nsFilter);
            }
            String idPrefix = Tools.reqString(a, "id_prefix");
            String idPrefixToken = Tools.optString(a, "id_prefix_token");
            String genRaw = Tools.optString(a, "id_generator");
            OntologyRefactorService.IdGenerator gen = genRaw == null
                    ? OntologyRefactorService.IdGenerator.SEQUENTIAL
                    : switch (genRaw.trim().toLowerCase(Locale.ROOT)) {
                        case "sequential" -> OntologyRefactorService.IdGenerator.SEQUENTIAL;
                        case "uuid" -> OntologyRefactorService.IdGenerator.UUID;
                        default -> throw new ToolArgException("Unknown id_generator '"
                                + genRaw + "'. Use sequential or uuid.");
                    };
            long idStart = Tools.optInt(a, "id_start", 1);
            int idDigits = Tools.optInt(a, "id_digits", 7);
            String labelPropRef = Tools.optString(a, "label_property");
            OWLAnnotationProperty labelProp = labelPropRef == null
                    ? mm.getOWLDataFactory().getRDFSLabel()
                    : Tools.annotationProperty(mm, labelPropRef, false);
            String lang = Tools.optString(a, "lang");
            String sepRaw = Tools.optString(a, "word_separator");
            OntologyRefactorService.WordSeparator sep = sepRaw == null
                    ? OntologyRefactorService.WordSeparator.SPACE
                    : switch (sepRaw.trim().toLowerCase(Locale.ROOT)) {
                        case "space" -> OntologyRefactorService.WordSeparator.SPACE;
                        case "raw" -> OntologyRefactorService.WordSeparator.RAW;
                        default -> throw new ToolArgException("Unknown word_separator '"
                                + sepRaw + "'. Use space or raw.");
                    };
            boolean skipIfLabeled = Tools.optBool(a, "skip_if_labeled", false);
            boolean includeOpaque = Tools.optBool(a, "include_already_opaque", false);
            var cfg = new OntologyRefactorService.ConvertIrisConfig(
                    idPrefix, idPrefixToken, gen, idStart, idDigits, labelProp, lang,
                    sep, skipIfLabeled, includeOpaque, entityTypes, nsFilter);
            return OntologyRefactorService.planConvertIrisToLabels(
                    mm.getOWLOntologyManager(), mm.getOWLDataFactory(),
                    targets, collisionScope, cfg);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    static ChangePlanner.Plan planRenameEntities(OWLModelManager mm, Map<String, Object> a) {
        OntologyRefactorService.BatchRenameResult res = computeBatchRename(mm, a);
        return ChangeSetTools.planFromChanges(mm, res.changes());
    }

    private static CallToolResult previewRenameEntities(ToolContext ctx, Map<String, Object> a) {
        String mode = normalizeRenameMode(Tools.optString(a, "mode"));
        String scope = normalizeScope(Tools.optString(a, "scope"));
        record BatchMeta(Map<String, Object> extra, List<Map<String, String>> renamedPairs,
                boolean committable) {}
        BatchMeta meta = ctx.access().compute(mm -> {
            OntologyRefactorService.BatchRenameResult res = computeBatchRename(mm, a);
            List<Map<String, Object>> sample = new ArrayList<>();
            List<Map<String, String>> pairs = new ArrayList<>(res.mappings().size());
            for (OntologyRefactorService.RenameMapping m : res.mappings()) {
                Map<String, String> pair = new LinkedHashMap<>();
                pair.put("old_iri", m.oldIri());
                pair.put("new_iri", m.newIri());
                pairs.add(pair);
                if (sample.size() < PREVIEW_SAMPLE_LIMIT) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("old_iri", m.oldIri());
                    row.put("new_iri", m.newIri());
                    row.put("label", m.label());
                    sample.add(row);
                }
            }
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("preview", true);
            extra.put("mode", mode);
            extra.put("scope", scope);
            extra.put("renamed_entities", res.mappings().size());
            extra.put("changes", res.changes().size());
            extra.put("skipped", res.skippedCount());
            extra.put("collisions", res.collisions());
            extra.put("affected_ontologies", res.affectedOntologies());
            extra.put("mappings_sample", sample);
            boolean committable = !hasOntologyAnnotationChanges(res.changes());
            if (!committable) {
                extra.put("committable", false);
            }
            extra.put("note", res.changes().isEmpty()
                    ? "No matching entities required renaming."
                    : !committable
                            ? "Nothing was changed. An ontology annotation references a renamed entity, so "
                                    + "this batch cannot be staged as a change set; re-run without "
                                    + "'preview' to apply (it rewrites the header annotation too)."
                            : "Nothing was changed. Call commit_change_set with change_set_id to apply atomically.");
            return new BatchMeta(extra, pairs, committable);
        });
        if (!meta.committable()) {
            return Tools.ok(meta.extra());
        }
        Map<String, Object> replay = new LinkedHashMap<>(a);
        replay.put("mode", mode);
        replay.put("scope", scope);
        replay.put("renamed_pairs", meta.renamedPairs());
        try {
            return ChangeSetTools.previewPrepared(ctx, a, mm -> planRenameEntities(mm, replay),
                    RENAME_ENTITIES_RECIPE, replay, null, meta.extra(), null);
        } catch (ToolArgException e) {
            String msg = e.getMessage() == null ? "" : e.getMessage();
            if (!msg.contains("per-preview memory limit")
                    && !msg.contains("normalized change set is too large")) {
                throw e;
            }
            Map<String, Object> fallback = new LinkedHashMap<>(meta.extra());
            fallback.put("note", "Nothing was changed. This batch exceeded the cached ChangeSet "
                    + "preview limit (" + msg + "); narrow the selection with 'namespace_filter' "
                    + "or 'entity_types' for a committable ChangeSet preview, or re-run without "
                    + "'preview' to apply in one undoable transaction.");
            return Tools.ok(fallback);
        }
    }

    private static CallToolResult applyRenameEntities(OWLModelManager mm, Map<String, Object> a) {
        String mode = normalizeRenameMode(Tools.optString(a, "mode"));
        String scope = normalizeScope(Tools.optString(a, "scope"));
        OntologyRefactorService.BatchRenameResult res = computeBatchRename(mm, a);
        if (!res.changes().isEmpty()) {
            mm.applyChanges(res.changes());
            for (OntologyRefactorService.RenameMapping m : res.mappings()) {
                emitCompensatingSignal(mm, "term_renamed", m.oldIri(),
                        Map.of("superseded_by", m.newIri(), "action", "rename_entities"));
            }
        }
        List<Map<String, Object>> sample = new ArrayList<>();
        for (OntologyRefactorService.RenameMapping m : res.mappings()) {
            if (sample.size() >= PREVIEW_SAMPLE_LIMIT) {
                break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("old_iri", m.oldIri());
            row.put("new_iri", m.newIri());
            row.put("label", m.label());
            sample.add(row);
        }
        return Tools.json()
                .put("preview", false)
                .put("mode", mode)
                .put("scope", scope)
                .put("renamed_entities", res.mappings().size())
                .put("changes", res.changes().size())
                .put("skipped", res.skippedCount())
                .put("collisions", res.collisions())
                .put("affected_ontologies", res.affectedOntologies())
                .put("mappings_sample", sample)
                .put("note", res.changes().isEmpty()
                        ? "No matching entities required renaming."
                        : "Renamed " + res.mappings().size() + " entity/entities in one undoable transaction.")
                .result();
    }
}
