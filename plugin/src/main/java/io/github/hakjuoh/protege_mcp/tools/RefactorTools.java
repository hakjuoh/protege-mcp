package io.github.hakjuoh.protege_mcp.tools;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Unified entity, axiom, and ontology refactoring tools ({@code rename_entity},
 * {@code rename_entities}, {@code delete_entity}, {@code refactor_axioms},
 * {@code normalize_annotations}, {@code transfer_axioms}, and {@code merge_ontologies}). All
 * mutations flow through {@link OWLModelManager#applyChanges} so they are GUI-visible and join
 * the shared undo stack.
 */
public final class RefactorTools {

    /** Axioms rendered in a preview sample before the list is truncated to a count. */
    static final int PREVIEW_SAMPLE_LIMIT = RefactorToolSupport.PREVIEW_SAMPLE_LIMIT;

    static final ChangeSetRecipe REFACTOR_AXIOMS_RECIPE = RefactorAxiomMaintenanceTools::planRefactorAxioms;
    static final ChangeSetRecipe NORMALIZE_ANNOTATIONS_RECIPE =
            RefactorAxiomMaintenanceTools::planNormalizeAnnotations;
    static final ChangeSetRecipe TRANSFER_AXIOMS_RECIPE = RefactorTransferMergeTools::planTransferAxioms;

    static final ChangeSetRecipe RENAME_ENTITY_RECIPE = ChangeSetRecipe.of(
            (mm, replay) -> RefactorRenameDeleteTools.planRename(
                    mm,
                    Tools.reqString(replay, "entity"),
                    Tools.reqString(replay, "new_iri"),
                    Tools.optString(replay, "scope")),
            (mm, entry) -> {
                if (entry.plannerArguments == null) return;
                String oldIri = Tools.optString(entry.plannerArguments, "old_iri");
                String newIri = Tools.optString(entry.plannerArguments, "new_iri");
                if (oldIri != null && newIri != null) {
                    RefactorToolSupport.emitCompensatingSignal(mm, "term_renamed", oldIri,
                            Map.of("superseded_by", newIri, "action", "rename_entity"));
                }
            });

    static final ChangeSetRecipe RENAME_ENTITIES_RECIPE = ChangeSetRecipe.of(
            RefactorRenameDeleteTools::planRenameEntities,
            (mm, entry) -> {
                if (entry.plannerArguments == null) return;
                for (Map<String, Object> pair : Tools.objList(entry.plannerArguments, "renamed_pairs")) {
                    String oldIri = Tools.optString(pair, "old_iri");
                    String newIri = Tools.optString(pair, "new_iri");
                    if (oldIri != null && newIri != null) {
                        RefactorToolSupport.emitCompensatingSignal(mm, "term_renamed", oldIri,
                                Map.of("superseded_by", newIri, "action", "rename_entities"));
                    }
                }
            });

    static final ChangeSetRecipe DELETE_ENTITY_RECIPE = ChangeSetRecipe.of(
            (mm, replay) -> RefactorRenameDeleteTools.planDelete(
                    mm,
                    Tools.reqString(replay, "entity"),
                    Tools.optString(replay, "entity_type"),
                    Tools.optString(replay, "scope")),
            (mm, entry) -> {
                if (entry.plannerArguments == null) return;
                for (String iri : Tools.stringList(entry.plannerArguments, "target_iris")) {
                    RefactorToolSupport.emitCompensatingSignal(mm, "term_deleted", iri,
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
                    String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
                    if (Tools.optBool(a, "preview", false)) {
                        return RefactorRenameDeleteTools.previewRename(ctx, a, entityRef, newIriRef, scope);
                    }
                    return WriteTools.write(ctx, ex, "rename " + entityRef + " to " + newIriRef,
                            mm -> RefactorRenameDeleteTools.renameEntity(mm, entityRef, newIriRef, scope, false));
                });

        tools.tool("rename_entities",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    if (Tools.optBool(a, "preview", false)) {
                        return RefactorRenameDeleteTools.previewRenameEntities(ctx, a);
                    }
                    String mode = RefactorRenameDeleteTools.normalizeRenameMode(Tools.optString(a, "mode"));
                    String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
                    return WriteTools.write(ctx, ex, "rename_entities (" + mode + ", scope=" + scope + ")",
                            mm -> RefactorRenameDeleteTools.applyRenameEntities(mm, a));
                });

        tools.tool("delete_entity",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entityRef = Tools.reqString(a, "entity");
                    String entityType = Tools.optString(a, "entity_type");
                    String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
                    if (Tools.optBool(a, "preview", false)) {
                        return RefactorRenameDeleteTools.previewDelete(ctx, a, entityRef, entityType, scope);
                    }
                    return WriteTools.write(ctx, ex, "delete entity " + entityRef
                            + (entityType != null ? " (" + entityType + ")" : "")
                            + ("active".equals(scope) ? "" : " (scope=" + scope + ")"),
                            mm -> RefactorRenameDeleteTools.deleteEntity(mm, entityRef, entityType, scope, false));
                });

        tools.tool("refactor_axioms",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String opRaw = Tools.reqString(a, "operation");
                    String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
                    if (Tools.optBool(a, "preview", false)) {
                        return RefactorAxiomMaintenanceTools.previewRefactorAxioms(ctx, a, opRaw, scope);
                    }
                    return WriteTools.write(ctx, ex, "refactor_axioms " + opRaw + " (scope=" + scope + ")",
                            mm -> RefactorAxiomMaintenanceTools.applyRefactorAxioms(mm, a, opRaw, scope));
                });

        tools.tool("normalize_annotations",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
                    if (Tools.optBool(a, "preview", false)) {
                        return RefactorAxiomMaintenanceTools.previewNormalizeAnnotations(ctx, a, scope);
                    }
                    return WriteTools.write(ctx, ex, "normalize_annotations (scope=" + scope + ")",
                            mm -> RefactorAxiomMaintenanceTools.applyNormalizeAnnotations(mm, a, scope));
                });

        tools.tool("transfer_axioms",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String actionRaw = Tools.reqString(a, "action");
                    OntologyRefactorService.TransferAction action =
                            RefactorTransferMergeTools.parseTransferAction(actionRaw);
                    String targetRef = Tools.optString(a, "target_ontology");
                    String newOntIri = Tools.optString(a, "new_ontology_iri");
                    String newVerIri = Tools.optString(a, "new_version_iri");
                    boolean keepActive = Tools.optBool(a, "keep_active", false);
                    RefactorTransferMergeTools.validateTransferTargets(action, targetRef, newOntIri, newVerIri);

                    boolean preview = Tools.optBool(a, "preview", false);
                    if (preview) {
                        if (newOntIri != null) {
                            return ctx.access().compute(mm -> RefactorTransferMergeTools.previewTransferToNew(
                                    mm, a, action, newOntIri));
                        }
                        return RefactorTransferMergeTools.previewTransferAxioms(ctx, a, action);
                    }

                    CallToolResult denied = WriteTools.checkWriteAllowed(
                            ctx, ex, "transfer_axioms " + actionRaw);
                    if (denied != null) {
                        return denied;
                    }
                    return ctx.access().compute(mm -> RefactorTransferMergeTools.applyTransferAxioms(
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
                    RefactorTransferMergeTools.validateMergeTargets(targetRef, newOntIri, newVerIri);

                    if (preview) {
                        return ctx.access().compute(mm -> RefactorTransferMergeTools.executeMerge(
                                mm, sourceRefs, targetRef, newOntIri, newVerIri, keepActive,
                                copyAnnotations, copyImports, removeMergedImports, true));
                    }
                    CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex, "merge_ontologies");
                    if (denied != null) {
                        return denied;
                    }
                    return ctx.access().compute(mm -> RefactorTransferMergeTools.executeMerge(
                            mm, sourceRefs, targetRef, newOntIri, newVerIri, keepActive,
                            copyAnnotations, copyImports, removeMergedImports, false));
                });
    }

    // ------------------------------------------------------------------ Delegating seams

    static ChangePlanner.Plan planRefactorAxioms(OWLModelManager mm, Map<String, Object> a) {
        return RefactorAxiomMaintenanceTools.planRefactorAxioms(mm, a);
    }

    static ChangePlanner.Plan planNormalizeAnnotations(OWLModelManager mm, Map<String, Object> a) {
        return RefactorAxiomMaintenanceTools.planNormalizeAnnotations(mm, a);
    }

    static ChangePlanner.Plan planTransferAxioms(OWLModelManager mm, Map<String, Object> a) {
        return RefactorTransferMergeTools.planTransferAxioms(mm, a);
    }

    static ChangePlanner.Plan planRename(OWLModelManager mm, String entityRef, String newIriRef) {
        return RefactorRenameDeleteTools.planRename(mm, entityRef, newIriRef, "active");
    }

    static ChangePlanner.Plan planRename(OWLModelManager mm, String entityRef, String newIriRef,
            String scopeRaw) {
        return RefactorRenameDeleteTools.planRename(mm, entityRef, newIriRef, scopeRaw);
    }

    static ChangePlanner.Plan planDelete(OWLModelManager mm, String entityRef, String entityType) {
        return RefactorRenameDeleteTools.planDelete(mm, entityRef, entityType, "active");
    }

    static ChangePlanner.Plan planDelete(OWLModelManager mm, String entityRef, String entityType,
            String scopeRaw) {
        return RefactorRenameDeleteTools.planDelete(mm, entityRef, entityType, scopeRaw);
    }

    static ChangePlanner.Plan planRenameEntities(OWLModelManager mm, Map<String, Object> a) {
        return RefactorRenameDeleteTools.planRenameEntities(mm, a);
    }

    static List<OWLOntologyChange> deleteChanges(
            Set<OWLEntity> targets, Set<OWLOntology> ontTargets, String entityType) {
        return RefactorRenameDeleteTools.deleteChanges(targets, ontTargets, entityType);
    }

    static CallToolResult renameEntity(OWLModelManager mm, String entityRef, String newIriRef,
            boolean preview) {
        return RefactorRenameDeleteTools.renameEntity(mm, entityRef, newIriRef, "active", preview);
    }

    static CallToolResult renameEntity(OWLModelManager mm, String entityRef, String newIriRef,
            String scopeRaw, boolean preview) {
        return RefactorRenameDeleteTools.renameEntity(mm, entityRef, newIriRef, scopeRaw, preview);
    }

    static CallToolResult deleteEntity(OWLModelManager mm, String entityRef, String entityType,
            boolean preview) {
        return RefactorRenameDeleteTools.deleteEntity(mm, entityRef, entityType, "active", preview);
    }

    static CallToolResult deleteEntity(OWLModelManager mm, String entityRef, String entityType,
            String scopeRaw, boolean preview) {
        return RefactorRenameDeleteTools.deleteEntity(mm, entityRef, entityType, scopeRaw, preview);
    }

    static void emitCompensatingSignal(OWLModelManager mm, String signalType,
            String subjectIri, Map<String, Object> metadata) {
        RefactorToolSupport.emitCompensatingSignal(mm, signalType, subjectIri, metadata);
    }

    static String normalizeScope(String raw) {
        return RefactorToolSupport.normalizeScope(raw);
    }

    static Set<OWLOntology> resolveScope(OWLModelManager mm, String scope) {
        return RefactorToolSupport.resolveScope(mm, scope);
    }

    static OWLOntology resolveTargetOntologyOrActive(
            OWLModelManager mm, String opOntRef, String defaultOntRef) {
        return RefactorToolSupport.resolveTargetOntologyOrActive(mm, opOntRef, defaultOntRef);
    }

    @SuppressWarnings("unused")
    private static Set<OWLEntity> resolveTargets(OWLModelManager mm, String entityRef, String entityType) {
        return RefactorRenameDeleteTools.resolveTargets(mm, entityRef, entityType);
    }

    @SuppressWarnings("unused")
    private static String typeKey(OWLEntity e) {
        return RefactorRenameDeleteTools.typeKey(e);
    }

    @SuppressWarnings("unused")
    private static Comparator<OWLEntity> byTypeThenIri() {
        return RefactorRenameDeleteTools.byTypeThenIri();
    }

    @SuppressWarnings("unused")
    private static String describe(OWLModelManager mm, Set<OWLEntity> targets) {
        return RefactorRenameDeleteTools.describe(mm, targets);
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
}
