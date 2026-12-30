package io.github.hakjuoh.protege_mcp.tools;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

/** Classification and entailment query tools: unsatisfiable classes, inferred relations, DL queries. */
final class ReasonerQueryTools {

    private ReasonerQueryTools() {
    }

    static void registerClassificationQueries(ToolRegistry tools, ToolContext ctx) {
        tools.tool("get_unsatisfiable_classes",
                (ex, req) -> {
                    boolean classifyRootCauses = Tools.optBool(
                            Tools.args(req), "classify_root_causes", false);
                    return ReasonerTools.guardInconsistency("get_unsatisfiable_classes", () -> {
                        if (!classifyRootCauses) {
                            return ctx.access().compute(mm ->
                                    Tools.ok(unsatisfiableClasses(mm, ReasonerTools.requireReasoner(mm), false)));
                        }
                        Object[] snap = ctx.access().compute(mm -> {
                            OWLReasoner r = ReasonerTools.requireReasoner(mm);
                            Set<OWLClass> unsat = r.getUnsatisfiableClasses().getEntitiesMinusBottom();
                            Map<String, Object> base = Tools.entityList(mm, unsat, Integer.MAX_VALUE);
                            base.put("coherent", unsat.isEmpty());
                            if (unsat.isEmpty()) {
                                return new Object[] {base, null, null, null};
                            }
                            IsolatedReasonerSpec spec = captureReasonerSpecSafely(mm);
                            OWLOntology working = ReasonerExplanationTools.isolatedClosure(mm.getActiveOntology());
                            return new Object[] {base, unsat, working, spec};
                        });
                        @SuppressWarnings("unchecked")
                        Map<String, Object> result = (Map<String, Object>) snap[0];
                        @SuppressWarnings("unchecked")
                        Set<OWLClass> unsat = (Set<OWLClass>) snap[1];
                        if (unsat == null || unsat.isEmpty()) {
                            result.put("root_cause_analysis",
                                    io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                                            .classifyRootCauses(null, Set.of()));
                            return Tools.ok(result);
                        }
                        OWLOntology working = (OWLOntology) snap[2];
                        IsolatedReasonerSpec spec = (IsolatedReasonerSpec) snap[3];
                        result.put("root_cause_analysis",
                                io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                                        .classifyRootCauses(working, unsat,
                                                spec == null ? null : spec.configuredFactory(), 15_000L));
                        return Tools.ok(result);
                    });
                });

        tools.tool("get_inferred_relations",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String entity = Tools.reqString(a, "entity");
                    String relation = Tools.optString(a, "relation");
                    boolean direct = Tools.optBool(a, "direct", true);
                    String rel = normalizeRelation(relation, "superclasses",
                            "superclasses", "subclasses", "equivalent", "types", "instances");
                    return ReasonerTools.guardInconsistency("get_inferred_relations",
                            () -> ctx.access().compute(mm ->
                                    Tools.ok(inferredRelation(mm, ReasonerTools.requireReasoner(mm), entity, rel, direct))));
                });
    }

    static void registerExecuteDlQuery(ToolRegistry tools, ToolContext ctx) {
        tools.tool("execute_dl_query",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String query = Tools.reqString(a, "query");
                    String relation = Tools.optString(a, "relation");
                    String rel = normalizeRelation(relation, "all",
                            "all", "equivalent", "superclasses", "subclasses", "instances");
                    boolean direct = Tools.optBool(a, "direct", true);
                    boolean complete = Tools.optBool(a, "complete", false);
                    int timeout = Tools.optInt(a, "timeout_ms", 60_000);
                    return ReasonerTools.guardInconsistency("execute_dl_query",
                            () -> ctx.access().compute(mm -> {
                                OWLReasoner r = ReasonerTools.requireReasoner(mm);
                                OWLClassExpression ce = Tools.resolveClassExpression(mm, query);
                                return Tools.ok(dlQuery(mm, r, query, ce, rel, direct, complete));
                            }, timeout));
                });
    }
    private static IsolatedReasonerSpec captureReasonerSpecSafely(OWLModelManager mm) {
        try {
            return IsolatedReasonerSpec.capture(mm.getOWLReasonerManager());
        } catch (UnsupportedOperationException ignored) {
            return null;
        }
    }

    static Map<String, Object> unsatisfiableClasses(OWLModelManager mm, OWLReasoner r) {
        return unsatisfiableClasses(mm, r, false);
    }

    static Map<String, Object> unsatisfiableClasses(OWLModelManager mm, OWLReasoner r,
            boolean classifyRootCauses) {
        Set<OWLClass> unsat = r.getUnsatisfiableClasses().getEntitiesMinusBottom();
        Map<String, Object> result = Tools.entityList(mm, unsat, Integer.MAX_VALUE);
        result.put("coherent", unsat.isEmpty());
        if (classifyRootCauses) {
            result.put("root_cause_analysis",
                    io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                            .classifyRootCauses(mm.getActiveOntology(), unsat));
        }
        return result;
    }

    /** Inferred {@code superclasses|subclasses|equivalent|types|instances} for {@code entity}. */
    static Map<String, Object> inferredRelation(OWLModelManager mm, OWLReasoner r, String entity,
            String rel, boolean direct) {
        Set<? extends OWLEntity> result;
        switch (rel) {
            case "subclasses":
                result = r.getSubClasses(Tools.resolveClass(mm, entity), direct).getFlattened();
                break;
            case "equivalent":
                result = r.getEquivalentClasses(Tools.resolveClass(mm, entity)).getEntities();
                break;
            case "types":
                OWLNamedIndividual ind = Tools.resolveIndividual(mm, entity);
                result = r.getTypes(ind, direct).getFlattened();
                break;
            case "instances":
                result = r.getInstances(Tools.resolveClass(mm, entity), direct).getFlattened();
                break;
            case "superclasses":
            default:
                result = r.getSuperClasses(Tools.resolveClass(mm, entity), direct).getFlattened();
                break;
        }
        Map<String, Object> out = Tools.entityList(mm, result, Integer.MAX_VALUE);
        out.put("relation", rel);
        out.put("entity", entity);
        out.put("direct", direct);
        return out;
    }

    /**
     * The documented {@code relation} value, case-insensitively (Locale.ROOT, so a Turkish default locale
     * cannot turn "INSTANCES" into "ınstances"). An unrecognised value used to fall through to the default
     * relation (or to no result section) while the payload echoed what the caller asked for.
     */
    static String normalizeRelation(String raw, String defaultValue, String... allowed) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String norm = raw.trim().toLowerCase(java.util.Locale.ROOT);
        for (String candidate : allowed) {
            if (candidate.equals(norm)) {
                return norm;
            }
        }
        throw new ToolArgException("Unknown relation '" + raw + "'. Use one of: "
                + String.join(", ", allowed) + ".");
    }

    static Map<String, Object> dlQuery(OWLModelManager mm, OWLReasoner r, String query,
            OWLClassExpression ce, String rel, boolean direct, boolean complete) {
        boolean all = "all".equals(rel);
        boolean subOrSuper = all || "subclasses".equals(rel) || "superclasses".equals(rel);
        // The combination where a reasoner (notably ELK) can under-report a COMPLEX expression:
        // subclass/superclass of an anonymous class expression, non-direct.
        boolean gap = ce.isAnonymous() && !direct && subOrSuper;
        boolean completed = complete && gap;
        Tools.Json json = Tools.json().put("query", query).put("direct", direct);
        if (all || "equivalent".equals(rel)) {
            json.put("equivalent",
                    Tools.entityList(mm, r.getEquivalentClasses(ce).getEntities(), Integer.MAX_VALUE));
        }
        if (all || "superclasses".equals(rel)) {
            Set<OWLClass> sup = completed
                    ? ReasonerTools.completeSuperClasses(r, ce)
                    : r.getSuperClasses(ce, direct).getFlattened();
            json.put("superclasses", Tools.entityList(mm, sup, Integer.MAX_VALUE));
        }
        if (all || "subclasses".equals(rel)) {
            Set<OWLClass> sub = completed
                    ? ReasonerTools.completeSubClasses(r, ce)
                    : r.getSubClasses(ce, direct).getFlattened();
            json.put("subclasses", Tools.entityList(mm, sub, Integer.MAX_VALUE));
        }
        if (all || "instances".equals(rel)) {
            json.put("instances",
                    Tools.entityList(mm, r.getInstances(ce, direct).getFlattened(), Integer.MAX_VALUE));
        }
        if (completed) {
            json.put("completed", true);
            json.put("note", "Complex-expression sub/superclasses were reconstructed as the reasoner's "
                    + "direct results unioned with each direct class's transitive descent, so the set is "
                    + "exhaustive but goes beyond a single raw reasoner call (and beyond what Protégé's DL "
                    + "Query tab shows for this reasoner).");
        } else if (gap && ReasonerTools.isElkReasoner(r)) {
            json.put("warning", "The active reasoner (ELK) can return an INCOMPLETE set of sub/superclasses "
                    + "for a complex (anonymous) class expression with direct=false — the DIRECT level may "
                    + "be missing (Protégé's DL Query tab shows the same). Re-run with direct=true to see the "
                    + "direct level, set complete=true to get the exhaustive set, or classify with a DL "
                    + "reasoner such as HermiT.");
        }
        return json.map();
    }

    /** Whether {@code r} is the ELK reasoner (which under-reports complex-expression sub/superclasses). */
}
