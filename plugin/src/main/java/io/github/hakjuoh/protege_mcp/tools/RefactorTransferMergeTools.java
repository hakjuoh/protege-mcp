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
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.profiles.Profiles;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Collaborator handling {@code transfer_axioms} and {@code merge_ontologies}. */
final class RefactorTransferMergeTools {

    private RefactorTransferMergeTools() {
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

    static CallToolResult previewTransferAxioms(
            ToolContext ctx, Map<String, Object> a, OntologyRefactorService.TransferAction action) {
        String targetRef = Tools.optString(a, "target_ontology");
        Map<String, Object> meta = ctx.access().compute(mm -> {
            List<OWLOntology> sources = resolveSourceOntologies(mm, Tools.stringList(a, "source_ontologies"));
            OWLOntology target = action == OntologyRefactorService.TransferAction.DELETE
                    ? null : resolveTargetOntology(mm, targetRef);
            OntologyRefactorService.TransferFilter filter = parseTransferFilter(mm, a);
            OntologyRefactorService.TransferResult res = computeTransfer(action, sources, target, filter);
            return buildTransferMeta(mm, action, res,
                    target == null ? null : OntologyRefactorService.ontologyLabel(target),
                    false, true,
                    res.changes().isEmpty()
                            ? "No axioms matched the transfer filter."
                            : "Nothing was changed. Call commit_change_set with change_set_id to apply atomically.");
        });
        Map<String, Object> replay = new LinkedHashMap<>(a);
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planTransferAxioms(mm, replay),
                RefactorTools.TRANSFER_AXIOMS_RECIPE, replay, null, meta, null);
    }

    static CallToolResult previewTransferToNew(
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

    static CallToolResult applyTransferAxioms(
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
                        : "Applied " + action.name().toLowerCase(Locale.ROOT)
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
            if (sample.size() >= RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) break;
            if (c.isAxiomChange() && sampled.add(c.getAxiom())) {
                sample.add(RefactorToolSupport.axiomSummary(mm, c.getAxiom()));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("preview", preview);
        out.put("action", action.name().toLowerCase(Locale.ROOT));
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

    static CallToolResult executeMerge(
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
            if (sample.size() >= RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) break;
            if (c.isAddAxiom()) {
                sample.add(RefactorToolSupport.axiomSummary(mm, c.getAxiom()));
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

    static OntologyRefactorService.TransferAction parseTransferAction(String raw) {
        try {
            return OntologyRefactorService.TransferAction.parse(raw);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    static void validateTransferTargets(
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
                    + " 'new_ontology_iri' for action=" + action.name().toLowerCase(Locale.ROOT) + ".");
        }
        if (newVerIri != null && newOntIri == null) {
            throw new ToolArgException("'new_version_iri' requires 'new_ontology_iri'.");
        }
    }

    static void validateMergeTargets(String targetRef, String newOntIri, String newVerIri) {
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

    private static OntologyRefactorService.TransferFilter parseTransferFilter(
            OWLModelManager mm, Map<String, Object> a) {
        try {
            Set<AxiomType<?>> types = OntologyRefactorService.resolveAxiomTypes(
                    Tools.stringList(a, "axiom_types"));
            Set<IRI> referenced = RefactorToolSupport.resolveEntityIris(
                    mm, Tools.stringList(a, "referenced_entities"));
            Set<IRI> defined = RefactorToolSupport.resolveEntityIris(
                    mm, Tools.stringList(a, "defined_entities"));
            Profiles profile = OntologyRefactorService.resolveProfile(
                    Tools.optString(a, "profile_violations"));
            boolean includeAll = Tools.optBool(a, "include_all", false);
            return new OntologyRefactorService.TransferFilter(types, referenced, defined, profile, includeAll);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }
}
