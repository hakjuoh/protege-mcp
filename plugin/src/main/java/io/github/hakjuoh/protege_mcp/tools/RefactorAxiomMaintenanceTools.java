package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Collaborator handling {@code refactor_axioms} and {@code normalize_annotations}. */
final class RefactorAxiomMaintenanceTools {

    private RefactorAxiomMaintenanceTools() {
    }

    // ------------------------------------------------------------------ refactor_axioms

    static ChangePlanner.Plan planRefactorAxioms(OWLModelManager mm, Map<String, Object> a) {
        String opRaw = Tools.reqString(a, "operation");
        String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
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
        Set<OWLOntology> targets = RefactorToolSupport.resolveScope(mm, scope);
        Set<IRI> filter = RefactorToolSupport.resolveEntityIris(mm, Tools.stringList(a, "entities"));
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

    static CallToolResult previewRefactorAxioms(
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
                RefactorTools.REFACTOR_AXIOMS_RECIPE, replay, null, meta, null);
    }

    static CallToolResult applyRefactorAxioms(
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
            if (c.isRemoveAxiom() && removedSample.size() < RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) {
                removedSample.add(RefactorToolSupport.axiomSummary(mm, c.getAxiom()));
            } else if (c.isAddAxiom() && addedSample.size() < RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) {
                addedSample.add(RefactorToolSupport.axiomSummary(mm, c.getAxiom()));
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
        String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
        OntologyRefactorService.AnnotationNormalizeResult res = computeNormalizeAnnotations(mm, a, scope);
        return ChangeSetTools.planFromChanges(mm, res.changes());
    }

    private static OntologyRefactorService.AnnotationNormalizeResult computeNormalizeAnnotations(
            OWLModelManager mm, Map<String, Object> a, String scope) {
        Set<OWLOntology> targets = RefactorToolSupport.resolveScope(mm, scope);
        Set<IRI> propFilter = RefactorToolSupport.resolveAnnotationPropertyIris(
                mm, Tools.stringList(a, "properties"));
        Set<IRI> entityFilter = RefactorToolSupport.resolveEntityIris(
                mm, Tools.stringList(a, "entities"));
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

    static CallToolResult previewNormalizeAnnotations(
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
                RefactorTools.NORMALIZE_ANNOTATIONS_RECIPE, replay, null, meta, null);
    }

    static CallToolResult applyNormalizeAnnotations(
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
            if (c.isRemoveAxiom() && removedSample.size() < RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) {
                removedSample.add(RefactorToolSupport.axiomSummary(mm, c.getAxiom()));
            } else if (c.isAddAxiom() && addedSample.size() < RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) {
                addedSample.add(RefactorToolSupport.axiomSummary(mm, c.getAxiom()));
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
}
