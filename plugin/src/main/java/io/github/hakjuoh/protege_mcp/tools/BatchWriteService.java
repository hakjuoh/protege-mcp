package io.github.hakjuoh.protege_mcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plans, simulates and commits multi-axiom writes as one undoable transaction. */
final class BatchWriteService {

    private BatchWriteService() {}

    /**
     * Total asserted axioms across all loaded ontologies — a simple "what changed" delta for
     * undo/redo.
     */
    static long totalAxioms(OWLModelManager mm) {
        long n = 0;
        for (OWLOntology o : mm.getOntologies()) {
            n += o.getAxiomCount();
        }
        return n;
    }

    /**
     * Apply each operation in {@code operations} (add/remove) against the active ontology as ONE
     * undoable transaction. A first pass builds + strict-checks each axiom and records
     * per-operation results against a simulated copy of the batch's effect; a single {@link
     * OWLModelManager#applyChanges} then commits every resulting change at once, so the whole batch
     * reverts in a single {@code undo_change}. Because nothing is applied until that final pass, an
     * operation referencing an entity introduced by an earlier operation in the same batch must
     * refer to it by full IRI.
     */
    static CallToolResult applyBatch(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict) {
        return applyBatch(mm, operations, strict, null);
    }

    static CallToolResult applyBatch(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict,
            String defaultOntologyRef) {
        return Tools.ok(applyBatchData(mm, operations, strict, defaultOntologyRef));
    }

    /**
     * The batch-apply core, returning the raw result map ({@code {operations, summary}}) rather
     * than a wrapped {@link CallToolResult}, so direct and change-set-verified paths share one live
     * commit implementation. See {@link #applyBatch} for the behaviour contract.
     */
    static Map<String, Object> applyBatchData(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict) {
        return applyBatchData(mm, operations, strict, null);
    }

    static Map<String, Object> applyBatchData(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict,
            String defaultOntologyRef) {
        return batchData(mm, operations, strict, defaultOntologyRef, true);
    }

    /** Build the released apply_changes payload against the live revision without mutating it. */
    static Map<String, Object> simulateBatchData(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict) {
        return simulateBatchData(mm, operations, strict, null);
    }

    static Map<String, Object> simulateBatchData(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict,
            String defaultOntologyRef) {
        return batchData(mm, operations, strict, defaultOntologyRef, false);
    }

    private static Map<String, Object> batchData(
            OWLModelManager mm,
            List<Map<String, Object>> operations,
            boolean strict,
            String defaultOntologyRef,
            boolean apply) {
        OWLOntology active = mm.getActiveOntology();
        RefactorTools.resolveTargetOntologyOrActive(mm, null, defaultOntologyRef);
        Map<OWLOntology, Set<OWLOntology>> closureByOnt = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        List<OWLOntologyChange> toApply = new ArrayList<>();
        Map<OWLOntology, Set<OWLAxiom>> simAddedByOnt = new LinkedHashMap<>();
        Map<OWLOntology, Set<OWLAxiom>> simRemovedByOnt = new LinkedHashMap<>();
        boolean multiOntology = false;
        int added = 0;
        int removed = 0;
        int noOps = 0;
        int errors = 0;
        for (int i = 0; i < operations.size(); i++) {
            Map<String, Object> item = operations.get(i);
            String opRaw = Tools.optString(item, "op");
            String op = opRaw == null ? "add" : opRaw.toLowerCase();
            String opOntRef = Tools.optString(item, "ontology");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("index", i);
            row.put("op", op);
            if (!"add".equals(op) && !"remove".equals(op)) {
                row.put("error", "Unsupported op '" + op + "'. Use add or remove.");
                errors++;
                rows.add(row);
                continue;
            }
            try {
                OWLOntology targetOnt = RefactorTools.resolveTargetOntologyOrActive(
                        mm, opOntRef, defaultOntologyRef);
                if (!targetOnt.equals(active)) {
                    multiOntology = true;
                }
                if ((opOntRef != null && !opOntRef.isBlank()) || !targetOnt.equals(active)) {
                    row.put("ontology",
                            io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService
                                    .ontologyLabel(targetOnt));
                }
                Set<OWLAxiom> simAdded = simAddedByOnt.computeIfAbsent(
                        targetOnt, k -> new LinkedHashSet<>());
                Set<OWLAxiom> simRemoved = simRemovedByOnt.computeIfAbsent(
                        targetOnt, k -> new LinkedHashSet<>());
                OWLAxiom ax = Axioms.build(mm, item, strict);
                row.put("axiom", Tools.axiomJson(mm, ax));
                // Present == in the target ontology now, plus/minus what earlier ops in this batch plan.
                boolean present =
                        (targetOnt.containsAxiom(ax) || simAdded.contains(ax))
                                && !simRemoved.contains(ax);
                if ("remove".equals(op)) {
                    if (present) {
                        toApply.add(new RemoveAxiom(targetOnt, ax));
                        if (targetOnt.containsAxiom(ax)) {
                            simRemoved.add(ax);
                        }
                        simAdded.remove(ax);
                        row.put("removed", true);
                        removed++;
                    } else {
                        row.put("removed", false);
                        List<Map<String, Object>> variants = annotatedVariants(mm, targetOnt, ax, simRemoved);
                        if (!variants.isEmpty()) {
                            row.put("note", "not present (present with axiom annotations; pass matching "
                                    + "annotations=[...] to remove)");
                            row.put("annotated_variants", variants);
                        } else {
                            row.put("note", "not present");
                        }
                        noOps++;
                    }
                } else {
                    Set<OWLOntology> targetClosure = closureByOnt.computeIfAbsent(
                            targetOnt, OWLOntology::getImportsClosure);
                    Set<OWLEntity> minted = newEntitiesAfterSimulatedAdds(targetClosure, simAdded, ax);
                    if (strict && !minted.isEmpty()) {
                        row.put(
                                "error",
                                "strict: would mint " + EntityRendering.renderMinted(mm, minted));
                        errors++;
                    } else if (present) {
                        row.put("applied", true);
                        row.put("note", "already present");
                        noOps++;
                    } else {
                        toApply.add(new AddAxiom(targetOnt, ax));
                        simAdded.add(ax);
                        simRemoved.remove(ax);
                        row.put("applied", true);
                        added++;
                        if (!minted.isEmpty()) {
                            List<Map<String, Object>> ne = new ArrayList<>();
                            for (OWLEntity e : minted) {
                                ne.add(Tools.entityJson(mm, e));
                            }
                            row.put("new_entities", ne);
                        }
                    }
                }
            } catch (RuntimeException e) {
                if (e instanceof ToolArgException tae && "ambiguous_entity".equals(tae.code())) {
                    throw tae;
                }
                String msg = e.getMessage();
                row.put("error", msg == null ? e.getClass().getSimpleName() : msg);
                errors++;
            }
            rows.add(row);
        }
        // Compute net-new entities per target ontology against its own imports closure before
        // applying changes. Afterwards they already exist in the target closure and would
        // incorrectly disappear from summary.new_entities.
        Set<OWLEntity> mintedAll = new LinkedHashSet<>();
        for (Map.Entry<OWLOntology, Set<OWLAxiom>> entry : simAddedByOnt.entrySet()) {
            OWLOntology targetOnt = entry.getKey();
            Set<OWLAxiom> ontAdds = entry.getValue();
            if (ontAdds.isEmpty()) {
                continue;
            }
            Set<OWLOntology> targetClosure = closureByOnt.computeIfAbsent(
                    targetOnt, OWLOntology::getImportsClosure);
            Set<OWLEntity> ontMinted = newEntitiesIntroducedByAxioms(targetClosure, ontAdds);
            mintedAll.addAll(ontMinted);
            List<OWLOntologyChange> ontDeclPlan = new ArrayList<>();
            for (OWLAxiom ax : ontAdds) {
                ontDeclPlan.add(new AddAxiom(targetOnt, ax));
            }
            EntityWriteService.declareMinted(
                    mm.getOWLDataFactory(), targetOnt, ontMinted, ontDeclPlan);
            EntityWriteService.declareUsedAnnotationProperties(
                    mm.getOWLDataFactory(), targetOnt, ontDeclPlan);
            for (OWLOntologyChange ch : ontDeclPlan) {
                if (ch.isAddAxiom() && ch.getAxiom().isOfType(
                        org.semanticweb.owlapi.model.AxiomType.DECLARATION)) {
                    toApply.add(ch);
                }
            }
        }
        if (apply && !toApply.isEmpty()) {
            mm.applyChanges(toApply); // one broadcast → one Protégé undo entry for the whole batch
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("operations", operations.size());
        summary.put("added", added);
        summary.put("removed", removed);
        summary.put("no_ops", noOps);
        summary.put("errors", errors);
        summary.put("single_undo", !toApply.isEmpty());
        summary.put("new_entities", Tools.entityList(mm, mintedAll, Integer.MAX_VALUE));
        if (multiOntology && !toApply.isEmpty()) {
            summary.put("affected_ontologies",
                    io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService
                            .affectedOntologyLabels(toApply));
        }
        return Tools.json().put("operations", rows).put("summary", summary).map();
    }

    /**
     * Entities in {@code ax} that are not already known now or by earlier net additions in the
     * batch.
     */
    static Set<OWLEntity> newEntitiesAfterSimulatedAdds(
            Set<OWLOntology> closure, Set<OWLAxiom> simAdded, OWLAxiom ax) {
        Set<OWLEntity> out = PreviewTools.newEntities(closure, ax);
        if (out.isEmpty() || simAdded.isEmpty()) {
            return out;
        }
        out.removeAll(newEntitiesIntroducedByAxioms(closure, simAdded));
        return out;
    }

    /** Axioms in {@code ont} structurally equal to {@code ax} but carrying different annotations. */
    static List<Map<String, Object>> annotatedVariants(
            OWLModelManager mm, OWLOntology ont, OWLAxiom ax, Set<OWLAxiom> excluded) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (OWLAxiom match : ont.getAxiomsIgnoreAnnotations(ax)) {
            if (match.equals(ax) || (excluded != null && excluded.contains(match))) {
                continue;
            }
            out.add(Tools.axiomJson(mm, match));
        }
        return out;
    }

    /** New entities introduced by the simulated net-add axiom set. */
    static Set<OWLEntity> newEntitiesIntroducedByAxioms(
            Set<OWLOntology> closure, Set<OWLAxiom> axioms) {
        Set<OWLEntity> out = new LinkedHashSet<>();
        for (OWLAxiom ax : axioms) {
            out.addAll(PreviewTools.newEntities(closure, ax));
        }
        return out;
    }

}
