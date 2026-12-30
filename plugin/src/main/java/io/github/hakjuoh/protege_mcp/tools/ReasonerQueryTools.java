package io.github.hakjuoh.protege_mcp.tools;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

import io.github.hakjuoh.protege_mcp.contracts.api.ReadToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerQueryToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Classification and entailment query tools: unsatisfiable classes, inferred relations, DL queries. */
final class ReasonerQueryTools implements ReasonerQueryToolApi {

    private final ToolContext ctx;

    ReasonerQueryTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new ReasonerQueryTools(ctx));
    }

    record GetInferredRelationsInput(
            @Param(required = true, description = "Class IRI/name (or individual for 'types').")
            String entity,

            @Param(description = "superclasses | subclasses | equivalent | types | instances")
            String relation,

            @Param(description = "Direct relations only (default true).")
            Boolean direct) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GetInferredRelationsOutput(
            @Param(required = true, description = "Number of inferred entities returned.")
            int count,

            @Param(required = true, description = "Inferred related entity descriptors.")
            List<ReadToolApi.EntityRefOutput> items,

            @Param(description = "Number of omitted items when truncated.")
            Integer truncated,

            @Param(required = true, description = "Normalized relation kind queried.")
            String relation,

            @Param(required = true, description = "Queried entity reference.")
            String entity,

            @Param(required = true, description = "Whether only direct relations were requested.")
            boolean direct) {
    }

    record ExecuteDlQueryInput(
            @Param(required = true,
                    description = "Manchester-syntax class expression, e.g. \"hasOwner some Person\" or \"Animal and (hasOwner some Person)\".")
            String query,

            @Param(description = "equivalent | subclasses | superclasses | instances | all (default all).")
            String relation,

            @Param(description = "Direct results only for sub/super/instances (default true).")
            Boolean direct,

            @Param(description = "For a complex (anonymous) expression with direct=false, reconstruct the exhaustive sub/superclass set (direct + named-class descent) instead of the raw reasoner call (default false).")
            Boolean complete,

            @JsonProperty("timeout_ms")
            @Param(description = "Max wait in ms for the query (default 60000).")
            Integer timeoutMs) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DlQueryEntityListOutput(
            @Param(required = true, description = "Number of matching entities.")
            int count,

            @Param(required = true, description = "Matching entity descriptors.")
            List<ReadToolApi.EntityRefOutput> items,

            @Param(description = "Number of omitted items when truncated.")
            Integer truncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ExecuteDlQueryOutput(
            @Param(required = true, description = "Evaluated Manchester-syntax class expression.")
            String query,

            @Param(required = true, description = "Whether direct results only were requested.")
            boolean direct,

            @Param(description = "Equivalent named classes.")
            DlQueryEntityListOutput equivalent,

            @Param(description = "Inferred superclasses.")
            DlQueryEntityListOutput superclasses,

            @Param(description = "Inferred subclasses.")
            DlQueryEntityListOutput subclasses,

            @Param(description = "Inferred named instances.")
            DlQueryEntityListOutput instances,

            @Param(description = "True when exhaustive named-class descent reconstruction was applied.")
            Boolean completed,

            @Param(description = "Explanation note when complete=true reconstruction was used.")
            String note,

            @Param(description = "Incompleteness warning when a reasoner may under-report complex expressions.")
            String warning) {
    }

    @Override
    public GetUnsatisfiableClassesOutput getUnsatisfiableClasses(GetUnsatisfiableClassesInput input) {
        boolean classifyRootCauses = Boolean.TRUE.equals(input.classifyRootCauses());
        CallToolResult result = ReasonerTools.guardInconsistency("get_unsatisfiable_classes", () -> {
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
            Map<String, Object> res = (Map<String, Object>) snap[0];
            @SuppressWarnings("unchecked")
            Set<OWLClass> unsat = (Set<OWLClass>) snap[1];
            if (unsat == null || unsat.isEmpty()) {
                res.put("root_cause_analysis",
                        io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                                .classifyRootCauses(null, Set.of()));
                return Tools.ok(res);
            }
            OWLOntology working = (OWLOntology) snap[2];
            IsolatedReasonerSpec spec = (IsolatedReasonerSpec) snap[3];
            res.put("root_cause_analysis",
                    io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics
                            .classifyRootCauses(working, unsat,
                                    spec == null ? null : spec.configuredFactory(), 15_000L));
            return Tools.ok(res);
        });
        return Tools.unwrap(result, GetUnsatisfiableClassesOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.GET_INFERRED_RELATIONS,
            title = "Get Inferred Relations",
            description = "Read inferred relations from the reasoner. 'relation' is one of "
                    + "superclasses (default), subclasses, equivalent, types (for an individual), "
                    + "instances (of a class). 'direct' limits to direct relations (default true).",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public GetInferredRelationsOutput getInferredRelations(GetInferredRelationsInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
        String entity = Tools.reqString(a, "entity");
        String relation = Tools.optString(a, "relation");
        boolean direct = Tools.optBool(a, "direct", true);
        String rel = normalizeRelation(relation, "superclasses",
                "superclasses", "subclasses", "equivalent", "types", "instances");
        CallToolResult result = ReasonerTools.guardInconsistency("get_inferred_relations",
                () -> ctx.access().compute(mm ->
                        Tools.ok(inferredRelation(mm, ReasonerTools.requireReasoner(mm), entity, rel, direct))));
        return Tools.unwrap(result, GetInferredRelationsOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.EXECUTE_DL_QUERY,
            title = "Execute Dl Query",
            description = "Run a Prot\u00e9g\u00e9 DL Query: given a Manchester-syntax class "
                    + "expression, return the reasoner's equivalent classes, subclasses, "
                    + "superclasses, and instances. 'relation' limits the result (equivalent | "
                    + "subclasses | superclasses | instances | all, default all); 'direct' limits "
                    + "sub/super/instance results to direct ones (default true). Set complete=true "
                    + "to reconstruct the exhaustive sub/superclass set for complex expressions "
                    + "with direct=false. Call run_reasoner first.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public ExecuteDlQueryOutput executeDlQuery(ExecuteDlQueryInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
        String query = Tools.reqString(a, "query");
        String relation = Tools.optString(a, "relation");
        String rel = normalizeRelation(relation, "all",
                "all", "equivalent", "superclasses", "subclasses", "instances");
        boolean direct = Tools.optBool(a, "direct", true);
        boolean complete = Tools.optBool(a, "complete", false);
        int timeout = Tools.optInt(a, "timeout_ms", 60_000);
        CallToolResult result = ReasonerTools.guardInconsistency("execute_dl_query",
                () -> ctx.access().compute(mm -> {
                    OWLReasoner r = ReasonerTools.requireReasoner(mm);
                    OWLClassExpression ce = Tools.resolveClassExpression(mm, query);
                    return Tools.ok(dlQuery(mm, r, query, ce, rel, direct, complete));
                }, timeout));
        return Tools.unwrap(result, ExecuteDlQueryOutput.class);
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
