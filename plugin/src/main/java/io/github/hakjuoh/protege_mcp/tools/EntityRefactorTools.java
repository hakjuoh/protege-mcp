package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.util.OWLEntityRemover;
import org.semanticweb.owlapi.util.OWLEntityRenamer;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * High-level entity edits that span many axioms: renaming an entity's IRI and deleting an entity.
 * Both compute their {@link OWLOntologyChange}s with the OWL API utilities and apply them via
 * {@link OWLModelManager#applyChanges}, so they are GUI-visible and join the shared undo stack like
 * every other write tool. They operate on the <em>active</em> ontology only (imported ontologies are
 * not edited). Gated by the same read-only/confirmation switches as the other write tools.
 */
public final class EntityRefactorTools {

    private EntityRefactorTools() {
    }

    /** Axioms rendered in a preview sample before the list is truncated to a count. */
    static final int PREVIEW_SAMPLE_LIMIT = 20;

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("rename_entity",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entityRef = Tools.reqString(a, "entity");
                    String newIriRef = Tools.reqString(a, "new_iri");
                    if (Tools.optBool(a, "preview", false)) {
                        return previewRename(ctx, a, entityRef, newIriRef);
                    }
                    return WriteTools.write(ctx, ex, "rename " + entityRef + " to " + newIriRef,
                            mm -> renameEntity(mm, entityRef, newIriRef, false));
                });
        tools.tool("delete_entity",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entityRef = Tools.reqString(a, "entity");
                    String entityType = Tools.optString(a, "entity_type");
                    if (Tools.optBool(a, "preview", false)) {
                        return previewDelete(ctx, a, entityRef, entityType);
                    }
                    return WriteTools.write(ctx, ex, "delete entity " + entityRef
                            + (entityType != null ? " (" + entityType + ")" : ""),
                            mm -> deleteEntity(mm, entityRef, entityType, false));
                });
    }

    static ChangePlanner.Plan planRename(OWLModelManager mm, String entityRef, String newIriRef) {
        OWLEntity entity = Tools.findEntity(mm, entityRef);
        if (entity == null) {
            throw new ToolArgException("Entity not found: '" + entityRef + "'.");
        }
        IRI newIri = Tools.asIri(newIriRef);
        if (newIri == null) {
            throw new ToolArgException("new_iri must be a full absolute IRI: '" + newIriRef + "'.");
        }
        IRI oldIri = entity.getIRI();
        if (oldIri.equals(newIri)) {
            throw new ToolArgException("The entity already has IRI <" + newIri + ">.");
        }
        OWLOntology active = mm.getActiveOntology();
        OWLEntityRenamer renamer = new OWLEntityRenamer(
                mm.getOWLOntologyManager(), Collections.singleton(active));
        List<OWLOntologyChange> changes = renamer.changeIRI(oldIri, newIri);
        if (changes.isEmpty()) {
            throw new ToolArgException("Nothing to rename: <" + oldIri + "> is not referenced "
                    + "in the active ontology.");
        }
        return ChangeSetTools.planFromChanges(mm, changes, ChangeSetTools.KIND_RENAME_ENTITY);
    }

    static ChangePlanner.Plan planDelete(OWLModelManager mm, String entityRef, String entityType) {
        Set<OWLEntity> targets = resolveTargets(mm, entityRef, entityType);
        if (targets.isEmpty()) {
            throw new ToolArgException("Entity not found: '" + entityRef + "'"
                    + (entityType != null ? " of type " + entityType : "") + ".");
        }
        OWLOntology active = mm.getActiveOntology();
        OWLEntityRemover remover = new OWLEntityRemover(Collections.singleton(active));
        for (OWLEntity e : targets) {
            e.accept(remover);
        }
        List<RemoveAxiom> changes = remover.getChanges();
        if (changes.isEmpty()) {
            throw new ToolArgException("Nothing to delete: " + describe(mm, targets)
                    + " is not referenced in the active ontology.");
        }
        return ChangeSetTools.planFromChanges(mm, changes, ChangeSetTools.KIND_DELETE_ENTITY);
    }

    private static CallToolResult previewRename(ToolContext ctx, Map<String, Object> a,
            String entityRef, String newIriRef) {
        Map<String, Object> meta = ctx.access().compute(mm -> {
            OWLEntity entity = Tools.findEntity(mm, entityRef);
            if (entity == null) {
                throw new ToolArgException("Entity not found: '" + entityRef + "'.");
            }
            IRI newIri = Tools.asIri(newIriRef);
            if (newIri == null) {
                throw new ToolArgException("new_iri must be a full absolute IRI: '" + newIriRef + "'.");
            }
            IRI oldIri = entity.getIRI();
            if (oldIri.equals(newIri)) {
                throw new ToolArgException("The entity already has IRI <" + newIri + ">.");
            }
            OWLOntology active = mm.getActiveOntology();
            OWLEntityRenamer renamer = new OWLEntityRenamer(
                    mm.getOWLOntologyManager(), Collections.singleton(active));
            List<OWLOntologyChange> changes = renamer.changeIRI(oldIri, newIri);
            if (changes.isEmpty()) {
                throw new ToolArgException("Nothing to rename: <" + oldIri + "> is not referenced "
                        + "in the active ontology.");
            }
            boolean collision = false;
            for (OWLOntology o : active.getImportsClosure()) {
                if (o.containsEntityInSignature(newIri)) {
                    collision = true;
                    break;
                }
            }
            List<Map<String, Object>> sample = new ArrayList<>();
            for (OWLOntologyChange c : changes) {
                if (sample.size() >= PREVIEW_SAMPLE_LIMIT) break;
                if (c.isAddAxiom()) sample.add(Tools.axiomJson(mm, c.getAxiom()));
            }
            Map<String, Object> extra = new java.util.LinkedHashMap<>();
            extra.put("preview", true);
            extra.put("old_iri", oldIri.toString());
            extra.put("new_iri", newIri.toString());
            extra.put("changes", changes.size());
            extra.put("new_iri_already_in_signature", collision);
            extra.put("rewritten_axioms_sample", sample);
            extra.put("note", "Nothing was changed. Call commit_change_set with change_set_id "
                    + "to apply atomically.");
            return extra;
        });
        Map<String, Object> replay = new java.util.LinkedHashMap<>();
        replay.put("entity", entityRef);
        replay.put("new_iri", newIriRef);
        replay.put("old_iri", meta.get("old_iri"));
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planRename(mm, entityRef, newIriRef),
                ChangeSetTools.KIND_RENAME_ENTITY, replay, null, meta, null);
    }

    private static CallToolResult previewDelete(ToolContext ctx, Map<String, Object> a,
            String entityRef, String entityType) {
        record DeleteMeta(Map<String, Object> extra, List<String> targetIris) {}
        DeleteMeta meta = ctx.access().compute(mm -> {
            Set<OWLEntity> targets = resolveTargets(mm, entityRef, entityType);
            if (targets.isEmpty()) {
                throw new ToolArgException("Entity not found: '" + entityRef + "'"
                        + (entityType != null ? " of type " + entityType : "") + ".");
            }
            OWLOntology active = mm.getActiveOntology();
            OWLEntityRemover remover = new OWLEntityRemover(Collections.singleton(active));
            for (OWLEntity e : targets) {
                e.accept(remover);
            }
            List<RemoveAxiom> changes = remover.getChanges();
            if (changes.isEmpty()) {
                throw new ToolArgException("Nothing to delete: " + describe(mm, targets)
                        + " is not referenced in the active ontology.");
            }
            List<Map<String, Object>> targetsJson = new ArrayList<>();
            List<String> iris = new ArrayList<>();
            for (OWLEntity e : targets) {
                targetsJson.add(Tools.entityJson(mm, e));
                iris.add(e.getIRI().toString());
            }
            List<Map<String, Object>> sample = new ArrayList<>();
            for (RemoveAxiom c : changes) {
                if (sample.size() >= PREVIEW_SAMPLE_LIMIT) break;
                sample.add(Tools.axiomJson(mm, c.getAxiom()));
            }
            Map<String, Object> extra = new java.util.LinkedHashMap<>();
            extra.put("preview", true);
            extra.put("would_delete", targetsJson);
            extra.put("removed_axioms", changes.size());
            extra.put("removed_axioms_sample", sample);
            extra.put("note", "Nothing was deleted. Call commit_change_set with change_set_id "
                    + "to apply atomically.");
            return new DeleteMeta(extra, iris);
        });
        Map<String, Object> replay = new java.util.LinkedHashMap<>();
        replay.put("entity", entityRef);
        if (entityType != null) replay.put("entity_type", entityType);
        replay.put("target_iris", meta.targetIris());
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planDelete(mm, entityRef, entityType),
                ChangeSetTools.KIND_DELETE_ENTITY, replay, null, meta.extra(), null);
    }

    /**
     * Compute (and unless {@code preview}, apply) the rename. The change list is the same either
     * way, so what the preview reports is exactly what an apply would do.
     */
    static CallToolResult renameEntity(OWLModelManager mm, String entityRef, String newIriRef,
            boolean preview) {
        OWLEntity entity = Tools.findEntity(mm, entityRef);
        if (entity == null) {
            return Tools.error("Entity not found: '" + entityRef + "'.");
        }
        IRI newIri = Tools.asIri(newIriRef);
        if (newIri == null) {
            return Tools.error("new_iri must be a full absolute IRI: '" + newIriRef + "'.");
        }
        IRI oldIri = entity.getIRI();
        if (oldIri.equals(newIri)) {
            return Tools.error("The entity already has IRI <" + newIri + ">.");
        }
        OWLOntology active = mm.getActiveOntology();
        OWLEntityRenamer renamer = new OWLEntityRenamer(
                mm.getOWLOntologyManager(), Collections.singleton(active));
        List<OWLOntologyChange> changes = renamer.changeIRI(oldIri, newIri);
        if (changes.isEmpty()) {
            return Tools.error("Nothing to rename: <" + oldIri + "> is not referenced "
                    + "in the active ontology.");
        }
        if (preview) {
            boolean collision = false;
            for (OWLOntology o : active.getImportsClosure()) {
                if (o.containsEntityInSignature(newIri)) {
                    collision = true;
                    break;
                }
            }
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
                    .put("changes", changes.size())
                    .put("new_iri_already_in_signature", collision)
                    .put("rewritten_axioms_sample", sample)
                    .put("note", "Nothing was changed. The sample shows how referencing axioms "
                            + "would read after the rename"
                            + (collision ? "; the new IRI already occurs in the signature, so "
                                    + "renaming would merge the two entities" : "")
                            + ". Re-run without 'preview' to apply.")
                    .result();
        }
        mm.applyChanges(changes);
        emitCompensatingSignal(mm, "term_renamed", oldIri.toString(),
                Map.of("superseded_by", newIri.toString(), "action", "rename_entity"));
        return Tools.json()
                .put("renamed", true)
                .put("old_iri", oldIri.toString())
                .put("new_iri", newIri.toString())
                .put("changes", changes.size())
                .result();
    }

    /**
     * Compute (and unless {@code preview}, apply) the delete. The change list is the same either
     * way, so the previewed blast radius is exactly what an apply would remove.
     */
    static CallToolResult deleteEntity(OWLModelManager mm, String entityRef, String entityType,
            boolean preview) {
        Set<OWLEntity> targets = resolveTargets(mm, entityRef, entityType);
        if (targets.isEmpty()) {
            return Tools.error("Entity not found: '" + entityRef + "'"
                    + (entityType != null ? " of type " + entityType : "") + ".");
        }
        OWLOntology active = mm.getActiveOntology();
        OWLEntityRemover remover = new OWLEntityRemover(Collections.singleton(active));
        for (OWLEntity e : targets) {
            e.accept(remover);
        }
        List<RemoveAxiom> changes = remover.getChanges();
        if (changes.isEmpty()) {
            return Tools.error("Nothing to delete: " + describe(mm, targets)
                    + " is not referenced in the active ontology.");
        }
        List<Map<String, Object>> targetsJson = new ArrayList<>();
        for (OWLEntity e : targets) {
            targetsJson.add(Tools.entityJson(mm, e));
        }
        if (preview) {
            List<Map<String, Object>> sample = new ArrayList<>();
            for (RemoveAxiom c : changes) {
                if (sample.size() >= PREVIEW_SAMPLE_LIMIT) {
                    break;
                }
                sample.add(Tools.axiomJson(mm, c.getAxiom()));
            }
            return Tools.json()
                    .put("preview", true)
                    .put("would_delete", targetsJson)
                    .put("removed_axioms", changes.size())
                    .put("removed_axioms_sample", sample)
                    .put("note", "Nothing was deleted. Every counted axiom would be removed from "
                            + "the active ontology. Re-run without 'preview' to apply.")
                    .result();
        }
        mm.applyChanges(new ArrayList<OWLOntologyChange>(changes));
        for (OWLEntity target : targets) {
            emitCompensatingSignal(mm, "term_deleted", target.getIRI().toString(),
                    Map.of("action", "delete_entity"));
        }
        return Tools.json()
                .put("deleted", targetsJson)
                .put("removed_axioms", changes.size())
                .result();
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
}
