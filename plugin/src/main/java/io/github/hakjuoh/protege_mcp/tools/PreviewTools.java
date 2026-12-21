package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;

/**
 * A non-mutating dry-run. Given a batch of axiom add/remove operations (the same operands as
 * add_axiom / remove_axiom), {@code preview_changes} reports, per operation, the rendered axiom,
 * whether it is already present (an add that is a no-op, or a remove that would actually take
 * effect), and which new entities an add would introduce — <em>without applying anything</em>. This
 * lets an assistant interpret a natural-language request as N concrete changes and show the diff for
 * review before calling the write tools. Read-only (works even in read-only mode).
 */
public final class PreviewTools {

    private PreviewTools() {
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("preview_changes",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    List<Map<String, Object>> operations = Tools.objList(a, "operations");
                    if (operations.isEmpty()) {
                        return Tools.error("Provide at least one operation in 'operations' "
                                + "(each: axiom_type + operands, optional op=add|remove).");
                    }
                    boolean strict = Tools.optBool(a, "strict", false);
                    String defaultOnt = Tools.optString(a, "ontology");
                    return ctx.access().compute(mm -> preview(mm, operations, strict, defaultOnt));
                });
    }

    static io.modelcontextprotocol.spec.McpSchema.CallToolResult preview(OWLModelManager mm,
            List<Map<String, Object>> operations, boolean strict, String defaultOnt) {
        OWLOntology active = mm.getActiveOntology();
        RefactorTools.resolveTargetOntologyOrActive(mm, null, defaultOnt);
        Map<OWLOntology, Set<OWLOntology>> closureByOnt = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        Set<OWLEntity> allNew = new LinkedHashSet<>();
        int adds = 0;
        int removes = 0;
        int noOps = 0;
        int errors = 0;
        // Operations are evaluated in order against what earlier ones in the batch plan, exactly as
        // apply_changes and preview_change_set do, so the preview predicts the real outcome for
        // [remove Y, add Y], [add X, remove X] and [add X, add X].
        Map<OWLOntology, Set<OWLAxiom>> simAddedByOnt = new java.util.LinkedHashMap<>();
        Map<OWLOntology, Set<OWLAxiom>> simRemovedByOnt = new java.util.LinkedHashMap<>();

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
                        mm, opOntRef, defaultOnt);
                if ((opOntRef != null && !opOntRef.isBlank()) || !targetOnt.equals(active)) {
                    row.put("ontology",
                            io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService
                                    .ontologyLabel(targetOnt));
                }
                OWLAxiom ax = Axioms.build(mm, item, strict);
                row.put("axiom", Tools.axiomJson(mm, ax));
                Set<OWLAxiom> simAdded = simAddedByOnt.computeIfAbsent(
                        targetOnt, k -> new LinkedHashSet<>());
                Set<OWLAxiom> simRemoved = simRemovedByOnt.computeIfAbsent(
                        targetOnt, k -> new LinkedHashSet<>());
                boolean present = (targetOnt.containsAxiom(ax) || simAdded.contains(ax))
                        && !simRemoved.contains(ax);
                if ("remove".equals(op)) {
                    row.put("present", present);
                    if (present) {
                        row.put("effect", "would remove");
                        if (targetOnt.containsAxiom(ax)) {
                            simRemoved.add(ax);
                        }
                        simAdded.remove(ax);
                        removes++;
                    } else {
                        List<Map<String, Object>> variants = BatchWriteService.annotatedVariants(
                                mm, targetOnt, ax, simRemoved);
                        if (!variants.isEmpty()) {
                            row.put("effect", "no-op (not present; annotated variant(s) exist — pass "
                                    + "matching annotations=[...] to remove)");
                            row.put("annotated_variants", variants);
                        } else {
                            row.put("effect", "no-op (not present)");
                        }
                        noOps++;
                    }
                } else {
                    Set<OWLOntology> targetClosure = closureByOnt.computeIfAbsent(
                            targetOnt, OWLOntology::getImportsClosure);
                    Set<OWLEntity> ne = BatchWriteService.newEntitiesAfterSimulatedAdds(
                            targetClosure, simAdded, ax);
                    if (strict && !ne.isEmpty()) {
                        row.put("error", "strict: would mint " + EntityRendering.renderMinted(mm, ne));
                        errors++;
                        rows.add(row);
                        continue;
                    }
                    List<Map<String, Object>> neJson = new ArrayList<>();
                    for (OWLEntity e : ne) {
                        neJson.add(Tools.entityJson(mm, e));
                    }
                    row.put("already_present", present);
                    row.put("new_entities", neJson);
                    row.put("effect", present ? "no-op (already present)" : "would add");
                    allNew.addAll(ne);
                    if (present) {
                        noOps++;
                    } else {
                        simAdded.add(ax);
                        simRemoved.remove(ax);
                        adds++;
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

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("operations", operations.size());
        summary.put("adds", adds);
        summary.put("removes", removes);
        summary.put("no_ops", noOps);
        summary.put("errors", errors);
        summary.put("new_entities", Tools.entityList(mm, allNew, Integer.MAX_VALUE));

        return Tools.json()
                .put("operations", rows)
                .put("summary", summary)
                .put("note", "Nothing was applied. Use add_axiom / remove_axiom to apply.")
                .result();
    }

    /**
     * Entities in {@code ax}'s signature that do not yet exist anywhere in {@code closure} (neither
     * declared nor present in any signature) and are not built-in — i.e. those an add would introduce.
     */
    static Set<OWLEntity> newEntities(Set<OWLOntology> closure, OWLAxiom ax) {
        Set<OWLEntity> out = new LinkedHashSet<>();
        for (OWLEntity e : ax.getSignature()) {
            if (e.isBuiltIn()) {
                continue;
            }
            boolean known = false;
            for (OWLOntology o : closure) {
                if (o.isDeclared(e) || o.containsEntityInSignature(e)) {
                    known = true;
                    break;
                }
            }
            if (!known) {
                out.add(e);
            }
        }
        return out;
    }

}
