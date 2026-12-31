package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.formats.RDFXMLDocumentFormat;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.profiles.Profiles;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType;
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
        OntologyRefactorService.TransferOptions options = parseTransferOptions(a);
        resolveCopyPrefixes(action, a, false);
        OntologyRefactorService.TransferResult res = computeTransfer(mm, action, sources, target, filter, options);
        return ChangeSetTools.planFromChanges(mm, res.changes());
    }

    static CallToolResult previewTransferAxioms(
            ToolContext ctx, Map<String, Object> a, OntologyRefactorService.TransferAction action) {
        String targetRef = Tools.optString(a, "target_ontology");
        record PreviewMeta(Map<String, Object> meta, boolean stageable) {
        }
        PreviewMeta previewMeta = ctx.access().compute(mm -> {
            List<OWLOntology> sources = resolveSourceOntologies(mm, Tools.stringList(a, "source_ontologies"));
            OWLOntology target = action == OntologyRefactorService.TransferAction.DELETE
                    ? null : resolveTargetOntology(mm, targetRef);
            OntologyRefactorService.TransferFilter filter = parseTransferFilter(mm, a);
            OntologyRefactorService.TransferOptions options = parseTransferOptions(a);
            boolean copyPrefixes = resolveCopyPrefixes(action, a, false);
            OntologyRefactorService.TransferResult res = computeTransfer(mm, action, sources, target, filter, options);
            int prefixesToCopy = copyPrefixes ? countCopyablePrefixes(mm, sources, target) : 0;
            boolean hasNonAxiomChanges = RefactorToolSupport.hasOntologyAnnotationChanges(res.changes())
                    || prefixesToCopy > 0;
            boolean stageable = !hasNonAxiomChanges;
            String note = res.changes().isEmpty() && prefixesToCopy == 0
                    ? "No axioms matched the transfer filter."
                    : hasNonAxiomChanges
                            ? "Nothing was changed. Header annotations, imports, or prefix bindings "
                                    + "cannot be staged as an axiom-only change set; re-run without "
                                    + "'preview' to apply."
                            : "Nothing was changed. Call commit_change_set with change_set_id to apply atomically.";
            Map<String, Object> meta = buildTransferMeta(
                    mm, action, res, options,
                    target == null ? null : OntologyRefactorService.ontologyLabel(target),
                    false, true, res.importsAdded(), copyPrefixes, prefixesToCopy, note);
            if (!stageable) {
                meta.put("committable", false);
            }
            return new PreviewMeta(meta, stageable);
        });
        if (!previewMeta.stageable()) {
            return Tools.ok(previewMeta.meta());
        }
        Map<String, Object> replay = new LinkedHashMap<>(a);
        return ChangeSetTools.previewPrepared(ctx, a, mm -> planTransferAxioms(mm, replay),
                RefactorTools.TRANSFER_AXIOMS_RECIPE, replay, null, previewMeta.meta(), null);
    }

    static CallToolResult previewTransferToNew(
            OWLModelManager mm,
            Map<String, Object> a,
            OntologyRefactorService.TransferAction action,
            String newOntIri,
            String newVerIri) {
        List<OWLOntology> sources = resolveSourceOntologies(mm, Tools.stringList(a, "source_ontologies"));
        OntologyRefactorService.TransferFilter filter = parseTransferFilter(mm, a);
        OntologyRefactorService.TransferOptions options = parseTransferOptions(a);
        boolean copyPrefixes = resolveCopyPrefixes(action, a, true);
        OntologyRefactorService.TransferResult res = computeTransfer(mm, action, sources, null, filter, options);
        Set<IRI> newTargetIris = newTargetIris(newOntIri, newVerIri);
        int effectiveImportsAdded = countNonSelfImports(res.changes(), newTargetIris);
        int prefixesToCopy = copyPrefixes ? countCopyablePrefixes(mm, sources, null) : 0;
        return Tools.ok(buildTransferMeta(mm, action, res, options, newOntIri, false, true,
                effectiveImportsAdded, copyPrefixes, prefixesToCopy,
                "Nothing was changed (a new ontology <" + newOntIri + "> would be created on apply). "
                        + "Re-run without 'preview' to apply."));
    }

    static CallToolResult applyTransferAxioms(
            ToolContext ctx,
            OWLModelManager mm,
            Map<String, Object> a,
            OntologyRefactorService.TransferAction action,
            String targetRef,
            String newOntIri,
            String newVerIri,
            boolean keepActive) {
        List<OWLOntology> sources = resolveSourceOntologies(mm, Tools.stringList(a, "source_ontologies"));
        OntologyRefactorService.TransferFilter filter = parseTransferFilter(mm, a);
        OntologyRefactorService.TransferOptions options = parseTransferOptions(a);
        boolean copyPrefixes = resolveCopyPrefixes(action, a, newOntIri != null);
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
            OntologyRefactorService.TransferResult plan = computeTransfer(mm, action, sources, null, filter, options);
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
            Set<IRI> newTargetIris = newTargetIris(newOntIri, newVerIri);
            List<OWLOntologyChange> bound = new ArrayList<>(plan.changes().size());
            int effectiveImportsAdded = 0;
            for (OWLOntologyChange c : plan.changes()) {
                if (c.isRemoveAxiom()) {
                    bound.add(c);
                } else if (c.isAddAxiom()) {
                    bound.add(new AddAxiom(created, c.getAxiom()));
                } else if (c instanceof AddOntologyAnnotation ann) {
                    bound.add(new AddOntologyAnnotation(created, ann.getAnnotation()));
                } else if (c instanceof AddImport imp) {
                    if (!newTargetIris.contains(imp.getImportDeclaration().getIRI())) {
                        bound.add(new AddImport(created, imp.getImportDeclaration()));
                        effectiveImportsAdded++;
                    }
                }
            }
            if (!bound.isEmpty()) {
                mm.applyChanges(bound);
            }
            int prefixesCopied = copyPrefixes ? copyPrefixes(mm, sources, created) : 0;
            if (prefixesCopied > 0) {
                ctx.sparqlCache().invalidate();
            }
            return Tools.ok(buildTransferMeta(mm, action, plan, options,
                    OntologyRefactorService.ontologyLabel(created), true, false,
                    effectiveImportsAdded, copyPrefixes, prefixesCopied,
                    "Created ontology <" + newOntIri + "> and applied " + bound.size() + " change(s)."));
        }

        OntologyRefactorService.TransferResult plan = computeTransfer(mm, action, sources, existingTarget, filter, options);
        if (!plan.changes().isEmpty()) {
            mm.applyChanges(plan.changes());
        }
        int prefixesCopied = (copyPrefixes && existingTarget != null)
                ? copyPrefixes(mm, sources, existingTarget)
                : 0;
        if (prefixesCopied > 0 && existingTarget != null) {
            ctx.sparqlCache().invalidate();
            mm.setDirty(existingTarget);
        }
        String targetLabel = existingTarget == null ? null
                : OntologyRefactorService.ontologyLabel(existingTarget);
        return Tools.ok(buildTransferMeta(mm, action, plan, options, targetLabel, false, false,
                plan.importsAdded(), copyPrefixes, prefixesCopied,
                plan.changes().isEmpty() && prefixesCopied == 0
                        ? "No axioms matched the transfer filter."
                        : "Applied " + action.name().toLowerCase(Locale.ROOT)
                                + " (" + plan.changes().size() + " change(s)) in one undoable transaction."));
    }

    private static OntologyRefactorService.TransferResult computeTransfer(
            OWLModelManager mm,
            OntologyRefactorService.TransferAction action,
            List<OWLOntology> sources,
            OWLOntology targetOrNull,
            OntologyRefactorService.TransferFilter filter,
            OntologyRefactorService.TransferOptions options) {
        try {
            return OntologyRefactorService.planTransferAxioms(
                    mm.getOWLDataFactory(), action, sources, targetOrNull, filter, options);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static Map<String, Object> buildTransferMeta(
            OWLModelManager mm,
            OntologyRefactorService.TransferAction action,
            OntologyRefactorService.TransferResult res,
            OntologyRefactorService.TransferOptions options,
            String targetLabel,
            boolean createdNew,
            boolean preview,
            int effectiveImportsAdded,
            boolean copyPrefixes,
            int prefixesCopied,
            String note) {
        List<Map<String, Object>> sample = new ArrayList<>();
        Set<OWLAxiom> sampled = new LinkedHashSet<>();
        for (OWLOntologyChange c : res.changes()) {
            if (sample.size() >= RefactorToolSupport.PREVIEW_SAMPLE_LIMIT) break;
            if (c.isAxiomChange() && sampled.add(c.getAxiom())) {
                sample.add(RefactorToolSupport.axiomSummary(mm, c.getAxiom()));
            }
        }
        int totalChanges = res.changes().size() - (res.importsAdded() - effectiveImportsAdded);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("preview", preview);
        out.put("action", action.name().toLowerCase(Locale.ROOT));
        out.put("source_ontologies", res.sourceOntologies());
        out.put("target_ontology", targetLabel);
        out.put("created_new_ontology", createdNew);
        out.put("matched_axioms", res.matchedAxioms());
        out.put("axioms_removed", res.axiomsRemoved());
        out.put("axioms_added", res.axiomsAdded());
        if (options.includeDeclarations()
                || options.includeAllSourceDeclarations()
                || res.declarationsAdded() > 0) {
            out.put("declarations_added", res.declarationsAdded());
        }
        if (options.stripAxiomAnnotations() || res.axiomAnnotationsStripped() > 0) {
            out.put("axiom_annotations_stripped", res.axiomAnnotationsStripped());
        }
        if (options.copyOntologyAnnotations() || res.annotationsAdded() > 0) {
            out.put("annotations_added", res.annotationsAdded());
        }
        if (options.copyImports() || effectiveImportsAdded > 0) {
            out.put("imports_added", effectiveImportsAdded);
        }
        if (copyPrefixes || prefixesCopied > 0) {
            out.put("prefixes_copied", prefixesCopied);
        }
        out.put("changes", totalChanges);
        out.put("axioms_sample", sample);
        out.put("note", note);
        return out;
    }

    private static Set<IRI> newTargetIris(String newOntIri, String newVerIri) {
        Set<IRI> iris = new LinkedHashSet<>();
        if (newOntIri != null && !newOntIri.isBlank()) {
            iris.add(IRI.create(newOntIri));
        }
        if (newVerIri != null && !newVerIri.isBlank()) {
            iris.add(IRI.create(newVerIri));
        }
        return iris;
    }

    private static int countNonSelfImports(List<OWLOntologyChange> changes, Set<IRI> newTargetIris) {
        int count = 0;
        for (OWLOntologyChange c : changes) {
            if (c instanceof AddImport imp && !newTargetIris.contains(imp.getImportDeclaration().getIRI())) {
                count++;
            }
        }
        return count;
    }

    private static int countCopyablePrefixes(
            OWLModelManager mm, List<OWLOntology> sources, OWLOntology targetOrNull) {
        Set<String> existing = new LinkedHashSet<>();
        if (targetOrNull != null) {
            OWLDocumentFormat targetFmt = mm.getOWLOntologyManager().getOntologyFormat(targetOrNull);
            if (targetFmt == null) {
                existing.addAll(new RDFXMLDocumentFormat().getPrefixName2PrefixMap().keySet());
            } else if (targetFmt instanceof PrefixDocumentFormat targetPfx) {
                existing.addAll(targetPfx.getPrefixName2PrefixMap().keySet());
            } else {
                return 0;
            }
        } else {
            existing.addAll(new RDFXMLDocumentFormat().getPrefixName2PrefixMap().keySet());
        }
        Set<String> toAdd = new LinkedHashSet<>();
        for (OWLOntology src : sources) {
            if (targetOrNull != null && src.equals(targetOrNull)) {
                continue;
            }
            OWLDocumentFormat srcFmt = mm.getOWLOntologyManager().getOntologyFormat(src);
            if (srcFmt instanceof PrefixDocumentFormat srcPfx) {
                for (Map.Entry<String, String> entry : srcPfx.getPrefixName2PrefixMap().entrySet()) {
                    if (entry.getValue() != null && !existing.contains(entry.getKey())) {
                        toAdd.add(entry.getKey());
                    }
                }
            }
        }
        return toAdd.size();
    }

    private static int copyPrefixes(OWLModelManager mm, List<OWLOntology> sources, OWLOntology target) {
        OWLDocumentFormat targetFmt = mm.getOWLOntologyManager().getOntologyFormat(target);
        if (targetFmt == null) {
            targetFmt = new RDFXMLDocumentFormat();
            mm.getOWLOntologyManager().setOntologyFormat(target, targetFmt);
        }
        if (!(targetFmt instanceof PrefixDocumentFormat targetPfx)) {
            return 0;
        }
        int copied = 0;
        for (OWLOntology src : sources) {
            if (src.equals(target)) {
                continue;
            }
            OWLDocumentFormat srcFmt = mm.getOWLOntologyManager().getOntologyFormat(src);
            if (srcFmt instanceof PrefixDocumentFormat srcPfx) {
                for (Map.Entry<String, String> entry : srcPfx.getPrefixName2PrefixMap().entrySet()) {
                    String name = entry.getKey();
                    String ns = entry.getValue();
                    if (ns != null && !targetPfx.containsPrefixMapping(name)) {
                        targetPfx.setPrefix(name, ns);
                        copied++;
                    }
                }
            }
        }
        return copied;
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
            OntologyRefactorService.TransferFilter base = parseSingleFilterClause(
                    mm, a, Tools.optBool(a, "include_all", false), Tools.optBool(a, "invert", false));
            List<Map<String, Object>> rawClauses = Tools.objList(a, "filters");
            if (rawClauses.isEmpty()) {
                Object rawFilters = a.get("filters");
                if (rawFilters instanceof List<?> list && list.isEmpty()) {
                    throw new ToolArgException("'filters' must contain at least one filter clause.");
                }
                return base;
            }
            List<OntologyRefactorService.TransferFilter> clauses = new ArrayList<>(rawClauses.size());
            for (Map<String, Object> clauseMap : rawClauses) {
                clauses.add(parseSingleFilterClause(mm, clauseMap, false, false));
            }
            return new OntologyRefactorService.TransferFilter(
                    base.axiomTypes(), base.excludeAxiomTypes(),
                    base.referencedEntities(), base.definedEntities(),
                    base.annotationProperties(), base.excludeAnnotationProperties(),
                    base.annotationLang(), base.classExpressionKind(),
                    base.subjectEntityTypes(), base.profileViolations(),
                    base.includeAll(), base.invert(), clauses);
        } catch (IllegalArgumentException e) {
            throw new ToolArgException(e.getMessage());
        }
    }

    private static OntologyRefactorService.TransferFilter parseSingleFilterClause(
            OWLModelManager mm, Map<String, Object> a, boolean includeAll, boolean invert) {
        Set<AxiomType<?>> types = OntologyRefactorService.resolveAxiomTypes(
                Tools.stringList(a, "axiom_types"));
        Set<AxiomType<?>> excludeTypes = OntologyRefactorService.resolveAxiomTypes(
                Tools.stringList(a, "exclude_axiom_types"));
        Set<IRI> referenced = RefactorToolSupport.resolveEntityIris(
                mm, Tools.stringList(a, "referenced_entities"));
        Set<IRI> defined = RefactorToolSupport.resolveEntityIris(
                mm, Tools.stringList(a, "defined_entities"));
        Set<IRI> annotationProps = RefactorToolSupport.resolveAnnotationPropertyIris(
                mm, Tools.stringList(a, "annotation_properties"));
        Set<IRI> excludeAnnotationProps = RefactorToolSupport.resolveAnnotationPropertyIris(
                mm, Tools.stringList(a, "exclude_annotation_properties"));
        String annotationLang = Tools.optString(a, "annotation_lang");
        if (annotationLang == null && a.get("annotation_lang") != null) {
            annotationLang = "none";
        }
        OntologyRefactorService.ClassExpressionKind classExprKind =
                OntologyRefactorService.ClassExpressionKind.parse(
                        Tools.optString(a, "class_expression_kind"));
        Set<EntityType<?>> subjectEntityTypes = parseSubjectEntityTypes(a);
        Profiles profile = OntologyRefactorService.resolveProfile(
                Tools.optString(a, "profile_violations"));
        return new OntologyRefactorService.TransferFilter(
                types, excludeTypes, referenced, defined,
                annotationProps, excludeAnnotationProps, annotationLang,
                classExprKind, subjectEntityTypes, profile, includeAll, invert);
    }

    private static OntologyRefactorService.TransferOptions parseTransferOptions(Map<String, Object> a) {
        return new OntologyRefactorService.TransferOptions(
                Tools.optBool(a, "strip_axiom_annotations", false),
                Tools.optBool(a, "include_declarations", false),
                Tools.optBool(a, "copy_ontology_annotations", false),
                Tools.optBool(a, "copy_imports", false),
                Tools.optBool(a, "include_all_source_declarations", false));
    }

    private static boolean resolveCopyPrefixes(
            OntologyRefactorService.TransferAction action, Map<String, Object> a, boolean creatingNew) {
        Object raw = a.get("copy_prefixes");
        if (action == OntologyRefactorService.TransferAction.DELETE) {
            if (Tools.optBool(a, "copy_prefixes", false)) {
                throw new ToolArgException("'copy_prefixes' applies to copy or move actions, not delete.");
            }
            return false;
        }
        return raw == null ? creatingNew : Tools.optBool(a, "copy_prefixes", creatingNew);
    }

    private static Set<EntityType<?>> parseSubjectEntityTypes(Map<String, Object> a) {
        List<String> raw = Tools.stringList(a, "subject_entity_types");
        if (raw.isEmpty()) {
            return Set.of();
        }
        Set<EntityType<?>> types = new LinkedHashSet<>();
        for (String item : raw) {
            StructuredEntityType parsed = StructuredEntityType.parseStrict(item);
            if (parsed == null) {
                throw new ToolArgException("Unknown subject_entity_types entry '" + item + "'.");
            }
            types.add(parsed.owlEntityType());
        }
        return Collections.unmodifiableSet(types);
    }
}
