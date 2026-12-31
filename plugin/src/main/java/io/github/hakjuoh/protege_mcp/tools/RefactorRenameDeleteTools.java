package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.util.ReferenceFinder;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.RemoveOntologyAnnotation;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Collaborator handling {@code rename_entity}, {@code rename_entities}, and {@code delete_entity}. */
final class RefactorRenameDeleteTools {

    private RefactorRenameDeleteTools() {
    }

    // ------------------------------------------------------------------ rename_entity / delete_entity

    static ChangePlanner.Plan planRename(OWLModelManager mm, String entityRef, String newIriRef,
            String scopeRaw) {
        String scope = RefactorToolSupport.normalizeScope(scopeRaw);
        OWLEntity entity = Tools.findEntity(mm, entityRef);
        if (entity == null) {
            throw new ToolArgException("Entity not found: '" + entityRef + "'.");
        }
        IRI newIri = EntityResolver.requireAbsoluteIri(mm, newIriRef, "new_iri");
        IRI oldIri = entity.getIRI();
        if (oldIri.equals(newIri)) {
            throw new ToolArgException("The entity already has IRI <" + newIri + ">.");
        }
        Set<OWLOntology> targets = RefactorToolSupport.resolveScope(mm, scope);
        OntologyRefactorService.RenameEntityResult plan = OntologyRefactorService.planRenameEntity(
                mm.getOWLOntologyManager(), targets, renameCollisionScope(mm, targets),
                oldIri, newIri);
        if (plan.changes().isEmpty()) {
            throw new ToolArgException("Nothing to rename: <" + oldIri + "> is not referenced "
                    + "in scope '" + scope + "'.");
        }
        return ChangeSetTools.planFromChanges(mm, plan.changes());
    }

    static ChangePlanner.Plan planDelete(OWLModelManager mm, String entityRef, String entityType,
            String scopeRaw) {
        String scope = RefactorToolSupport.normalizeScope(scopeRaw);
        Set<OWLEntity> targets = resolveTargets(mm, entityRef, entityType);
        if (targets.isEmpty()) {
            throw new ToolArgException("Entity not found: '" + entityRef + "'"
                    + (entityType != null ? " of type " + entityType : "") + ".");
        }
        Set<OWLOntology> ontTargets = RefactorToolSupport.resolveScope(mm, scope);
        List<OWLOntologyChange> changes = deleteChanges(targets, ontTargets, entityType);
        if (changes.isEmpty()) {
            throw new ToolArgException("Nothing to delete: " + describe(mm, targets)
                    + " is not referenced in scope '" + scope + "'.");
        }
        return ChangeSetTools.planFromChanges(mm, changes);
    }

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

    static CallToolResult previewRename(ToolContext ctx, Map<String, Object> a,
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
            Set<OWLOntology> targets = RefactorToolSupport.resolveScope(mm, scope);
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
                if (sample.size() >= RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) break;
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
            if (RefactorToolSupport.hasOntologyAnnotationChanges(changes)) {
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
                RefactorTools.RENAME_ENTITY_RECIPE, replay, null, meta, null);
    }

    private static Set<OWLOntology> renameCollisionScope(OWLModelManager mm, Set<OWLOntology> targets) {
        Set<OWLOntology> scope = new LinkedHashSet<>(mm.getActiveOntology().getImportsClosure());
        scope.addAll(targets);
        return scope;
    }

    static CallToolResult previewDelete(ToolContext ctx, Map<String, Object> a,
            String entityRef, String entityType, String scope) {
        record DeleteMeta(Map<String, Object> extra, List<String> targetIris,
                boolean hasOntologyAnnotationChanges) {}
        DeleteMeta meta = ctx.access().compute(mm -> {
            Set<OWLEntity> targets = resolveTargets(mm, entityRef, entityType);
            if (targets.isEmpty()) {
                throw new ToolArgException("Entity not found: '" + entityRef + "'"
                        + (entityType != null ? " of type " + entityType : "") + ".");
            }
            Set<OWLOntology> ontTargets = RefactorToolSupport.resolveScope(mm, scope);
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
                    if (sample.size() < RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) {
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
                RefactorTools.DELETE_ENTITY_RECIPE, replay, null, meta.extra(), null);
    }

    static CallToolResult renameEntity(OWLModelManager mm, String entityRef, String newIriRef,
            String scopeRaw, boolean preview) {
        String scope = RefactorToolSupport.normalizeScope(scopeRaw);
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
        Set<OWLOntology> targets = RefactorToolSupport.resolveScope(mm, scope);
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
                if (sample.size() >= RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) {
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
        Tools.Json json = Tools.json()
                .put("renamed", true)
                .put("old_iri", oldIri.toString())
                .put("new_iri", newIri.toString())
                .put("changes", changes.size());
        if (res.collision()) {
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

    static CallToolResult deleteEntity(OWLModelManager mm, String entityRef, String entityType,
            String scopeRaw, boolean preview) {
        String scope = RefactorToolSupport.normalizeScope(scopeRaw);
        Set<OWLEntity> targets = resolveTargets(mm, entityRef, entityType);
        if (targets.isEmpty()) {
            return Tools.error("Entity not found: '" + entityRef + "'"
                    + (entityType != null ? " of type " + entityType : "") + ".");
        }
        Set<OWLOntology> ontTargets = RefactorToolSupport.resolveScope(mm, scope);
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
                if (sample.size() >= RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) {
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

    static Set<OWLEntity> resolveTargets(OWLModelManager mm, String entityRef, String entityType) {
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

    static String typeKey(OWLEntity e) {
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

    static Comparator<OWLEntity> byTypeThenIri() {
        return Comparator.comparing(e -> e.getEntityType().getName() + " " + e.getIRI());
    }

    static String describe(OWLModelManager mm, Set<OWLEntity> targets) {
        if (targets.size() == 1) {
            OWLEntity e = targets.iterator().next();
            return e.getEntityType().getName() + " " + Tools.renderEntity(mm, e);
        }
        StringBuilder sb = new StringBuilder(targets.size() + " entities at <");
        sb.append(targets.iterator().next().getIRI()).append(">");
        return sb.toString();
    }

    // ------------------------------------------------------------------ rename_entities

    static String normalizeRenameMode(String raw) {
        return RefactorTools.RenameMode.parse(raw).wireName();
    }

    static String normalizeRenameMode(Map<String, Object> a) {
        String raw = Tools.optString(a, "mode");
        if ((raw == null || raw.isBlank()) && a != null && a.containsKey("renames")) {
            return RefactorTools.RenameMode.EXPLICIT.wireName();
        }
        return normalizeRenameMode(raw);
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
        String mode = normalizeRenameMode(a);
        String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
        Set<OWLOntology> targets = RefactorToolSupport.resolveScope(mm, scope);
        Set<OWLOntology> collisionScope = "loaded".equals(scope)
                ? mm.getOntologies() : mm.getActiveOntology().getImportsClosure();
        if ("explicit".equals(mode)) {
            List<Map<String, Object>> renames = Tools.objList(a, "renames");
            if (renames.isEmpty()) {
                throw new ToolArgException("mode='explicit' requires a non-empty 'renames' array of {entity, new_iri}.");
            }
            Map<IRI, IRI> iriMap = new LinkedHashMap<>();
            List<OntologyRefactorService.RenameMapping> mappings = new ArrayList<>();
            List<String> collisions = new ArrayList<>();
            for (Map<String, Object> pair : renames) {
                String entityRef = Tools.reqString(pair, "entity");
                String newIriRef = Tools.reqString(pair, "new_iri");
                OWLEntity entity = Tools.findEntity(mm, entityRef);
                if (entity == null) {
                    throw new ToolArgException("Entity not found: '" + entityRef + "'.");
                }
                IRI newIri = EntityResolver.requireAbsoluteIri(mm, newIriRef, "new_iri");
                IRI oldIri = entity.getIRI();
                if (oldIri.equals(newIri)) {
                    throw new ToolArgException("The entity already has IRI <" + newIri + ">.");
                }
                if (iriMap.put(oldIri, newIri) != null) {
                    throw new ToolArgException("Duplicate source entity IRI in 'renames': <" + oldIri + ">.");
                }
                boolean collides = collisionScope.stream().anyMatch(o -> o.containsEntityInSignature(newIri));
                if (collides) {
                    collisions.add(newIri.toString());
                }
                mappings.add(new OntologyRefactorService.RenameMapping(
                        oldIri.toString(), newIri.toString(), Tools.renderEntity(mm, entity)));
            }
            Map<OWLEntity, IRI> entityMap = new LinkedHashMap<>();
            for (OWLOntology ont : targets) {
                for (OWLEntity e : ont.getSignature()) {
                    IRI replacement = iriMap.get(e.getIRI());
                    if (replacement != null) {
                        entityMap.put(e, replacement);
                    }
                }
            }
            org.semanticweb.owlapi.util.OWLEntityRenamer renamer =
                    new org.semanticweb.owlapi.util.OWLEntityRenamer(mm.getOWLOntologyManager(), targets);
            List<OWLOntologyChange> changes = renamer.changeIRI(entityMap);
            return new OntologyRefactorService.BatchRenameResult(
                    changes, mappings, collisions,
                    OntologyRefactorService.affectedOntologyLabels(changes), 0);
        }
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
            boolean addLabels = Tools.optBool(a, "add_labels", true);
            boolean skipIfLabeled = Tools.optBool(a, "skip_if_labeled", false);
            boolean includeOpaque = Tools.optBool(a, "include_already_opaque", false);
            var cfg = new OntologyRefactorService.ConvertIrisConfig(
                    idPrefix, idPrefixToken, gen, idStart, idDigits, labelProp, lang,
                    sep, skipIfLabeled, includeOpaque, entityTypes, nsFilter, addLabels);
            return OntologyRefactorService.planConvertIrisToLabels(
                    mm.getOWLOntologyManager(), mm.getOWLDataFactory(),
                    targets, collisionScope, cfg);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    static int effectiveMappingsLimit(Map<String, Object> a) {
        if (Tools.optBool(a, "include_all_mappings", false)) {
            return io.github.hakjuoh.protege_mcp.contracts.api.OntologyRefactorToolApi.MAX_MAPPINGS_LIMIT;
        }
        Object raw = a.get("mappings_limit");
        if (raw == null) {
            return RefactorToolSupport.PREVIEW_SAMPLE_LIMIT;
        }
        int limit = Tools.optInt(a, "mappings_limit", RefactorToolSupport.PREVIEW_SAMPLE_LIMIT);
        if (limit < 0 || limit > io.github.hakjuoh.protege_mcp.contracts.api.OntologyRefactorToolApi.MAX_MAPPINGS_LIMIT) {
            throw new ToolArgException("'mappings_limit' must be between 0 and "
                    + io.github.hakjuoh.protege_mcp.contracts.api.OntologyRefactorToolApi.MAX_MAPPINGS_LIMIT + ".");
        }
        return limit;
    }

    static ChangePlanner.Plan planRenameEntities(OWLModelManager mm, Map<String, Object> a) {
        OntologyRefactorService.BatchRenameResult res = computeBatchRename(mm, a);
        return ChangeSetTools.planFromChanges(mm, res.changes());
    }

    static CallToolResult previewRenameEntities(ToolContext ctx, Map<String, Object> a) {
        String mode = normalizeRenameMode(a);
        String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
        int mappingsLimit = effectiveMappingsLimit(a);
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
                if (sample.size() < mappingsLimit) {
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
            extra.put("mappings_truncated", res.mappings().size() > sample.size());
            boolean committable = !RefactorToolSupport.hasOntologyAnnotationChanges(res.changes());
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
                    RefactorTools.RENAME_ENTITIES_RECIPE, replay, null, meta.extra(), null);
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

    static CallToolResult applyRenameEntities(OWLModelManager mm, Map<String, Object> a) {
        String mode = normalizeRenameMode(a);
        String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
        int mappingsLimit = effectiveMappingsLimit(a);
        OntologyRefactorService.BatchRenameResult res = computeBatchRename(mm, a);
        if (!res.changes().isEmpty()) {
            mm.applyChanges(res.changes());
        }
        List<Map<String, Object>> sample = new ArrayList<>();
        for (OntologyRefactorService.RenameMapping m : res.mappings()) {
            if (sample.size() >= mappingsLimit) {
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
                .put("mappings_truncated", res.mappings().size() > sample.size())
                .put("note", res.changes().isEmpty()
                        ? "No matching entities required renaming."
                        : "Renamed " + res.mappings().size() + " entity/entities in one undoable transaction.")
                .result();
    }
}
