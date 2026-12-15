package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;

import com.google.common.base.Optional;

import io.github.hakjuoh.protege_mcp.core.owl.OntologySummaryService;
import io.github.hakjuoh.protege_mcp.core.owl.OwlDocumentSignature;

/** Read-only tools: list/inspect ontologies, classes, entities and their axioms. All return JSON. */
public final class ReadTools {

    private ReadTools() {
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.tool("list_ontologies",
                (ex, req) -> ctx.access().compute(mm -> {
                    OWLOntology active = mm.getActiveOntology();
                    Set<OWLOntology> onts = mm.getOntologies();
                    Set<OWLOntology> dirty = mm.getDirtyOntologies();
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (OWLOntology o : onts) {
                        Map<String, Object> entry = new LinkedHashMap<>();
                        entry.put("id", ontologyLabel(o));
                        entry.put("anonymous", o.getOntologyID().isAnonymous());
                        entry.put("active", o.equals(active));
                        entry.put("dirty", dirty.contains(o));
                        entry.put("axioms", o.getAxiomCount());
                        entry.put("logical_axioms", o.getLogicalAxiomCount());
                        entry.put("document", String.valueOf(
                                mm.getOWLOntologyManager().getOntologyDocumentIRI(o)));
                        list.add(entry);
                    }
                    return Tools.json()
                            .put("count", onts.size())
                            .put("active", ontologyLabel(active))
                            .put("dirty_count", dirty.size())
                            .put("ontologies", list)
                            .put("note", "The active ontology is the target of edits. 'dirty' = "
                                    + "unsaved changes (save_ontology writes the active ontology; "
                                    + "all=true saves every dirty one).")
                            .result();
                }));

        tools.tool("get_active_ontology",
                (ex, req) -> ctx.access().compute(mm -> {
                    String writeProtection = ctx.controller().isReadOnly()
                            ? "read-only (plugin setting)" : "writable";
                    return Tools.ok(OntologySummaryService.activeOntologySummary(
                            mm.getActiveOntology(), writeProtection));
                }));

        tools.tool("summarize_ontology",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    boolean includeImports = Tools.optBool(a, "include_imports", false);
                    int limit = Tools.optInt(a, "limit", 80);
                    boolean includePatterns = Tools.optBool(a, "include_patterns", false);
                    return ctx.access().compute(mm -> Tools.ok(OntologySummaryService.summarize(
                            mm.getActiveOntology(), includeImports, limit, includePatterns)));
                });
        tools.tool("list_classes",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    int limit = Tools.optInt(a, "limit", 200);
                    int offset = Tools.optInt(a, "offset", 0);
                    return ctx.access().compute(mm -> {
                        Set<OWLClass> classes = mm.getActiveOntology().getClassesInSignature();
                        return Tools.ok(Tools.entityPage(mm, classes, offset, limit));
                    });
                });
        tools.tool("search_entities",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String query = Tools.optString(a, "query");
                    List<String> queries = Tools.stringList(a, "queries");
                    boolean hasQuery = a.containsKey("query") && a.get("query") != null;
                    boolean hasQueries = a.containsKey("queries") && a.get("queries") != null;
                    if (hasQuery && hasQueries) {
                        return Tools.error("Pass either 'query' or 'queries', not both.");
                    }
                    if (!hasQuery && !hasQueries) {
                        return Tools.error("Missing required argument: pass 'query' or 'queries'.");
                    }
                    if (hasQueries && (queries.isEmpty() || queries.size() > 256)) {
                        return Tools.error("'queries' must contain between 1 and 256 non-blank entries.");
                    }
                    String type = Tools.optString(a, "type");
                    int limit = Tools.optInt(a, "limit", 50);
                    int offset = Tools.optInt(a, "offset", 0);
                    boolean includeDefinitions = Tools.optBool(a, "include_definitions", false);
                    String domain = Tools.optString(a, "domain");
                    String range = Tools.optString(a, "range");
                    ProjectPolicyTools.PolicyContext live =
                            ctx.access().compute(ProjectPolicyTools::capture);
                    EntitySearch.Settings settings = ctx.entitySearchPolicy().resolve(live);
                    return ctx.access().compute(mm -> {
                        ctx.revisions().installIfNeeded(mm);
                        EntitySearch.Settings effectiveSettings = sameWorkspace(live, mm)
                                ? settings : EntitySearch.Settings.defaults();
                        if (hasQueries) {
                            List<Map<String, Object>> results = new ArrayList<>();
                            int totalMatches = 0;
                            for (String q : queries) {
                                Set<? extends OWLEntity> matches = search(mm, q, type);
                                Map<String, Object> r = EntitySearch.enrichedSearch(
                                        mm, q, matches, offset, limit, type,
                                        effectiveSettings, ctx.entitySearchCache(),
                                        ctx.revisions().version(),
                                        includeDefinitions, domain, range);
                                r.put("query", q);
                                r.put("type", type == null ? "all" : type);
                                results.add(r);
                                Object c = r.get("count");
                                if (c instanceof Number n) {
                                    totalMatches += n.intValue();
                                }
                            }
                            return Tools.json()
                                    .put("results", results)
                                    .put("query_count", results.size())
                                    .put("total_matches", totalMatches)
                                    .result();
                        }
                        String singleQuery = query == null ? "" : query;
                        Set<? extends OWLEntity> matches = search(mm, singleQuery, type);
                        Map<String, Object> result =
                                EntitySearch.enrichedSearch(mm, singleQuery, matches, offset, limit, type,
                                        effectiveSettings, ctx.entitySearchCache(),
                                        ctx.revisions().version(),
                                        includeDefinitions, domain, range);
                        result.put("query", singleQuery);
                        result.put("type", type == null ? "all" : type);
                        return Tools.ok(result);
                    });
                });
        tools.tool("get_entity",
                (ex, req) -> {
                    String ref = Tools.reqString(Tools.args(req), "entity");
                    return ctx.access().compute(mm -> {
                        Set<OWLEntity> es = Tools.findEntities(mm, ref);
                        if (es.isEmpty()) {
                            return Tools.error("No entity found for '" + ref + "'.");
                        }
                        List<Map<String, Object>> matches = new ArrayList<>();
                        for (OWLEntity e : es) {
                            matches.add(Tools.entityJson(mm, e));
                        }
                        return Tools.json()
                                .put("query", ref)
                                .put("count", matches.size())
                                .put("matches", matches)
                                .putIfNotNull("note", matches.size() > 1
                                        ? "The IRI is punned across several entity types." : null)
                                .result();
                    });
                });
        tools.tool("get_axioms_for_entity",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String ref = Tools.reqString(a, "entity");
                    boolean includeImports = Tools.optBool(a, "include_imports", false);
                    int limit = Tools.optInt(a, "limit", 100);
                    int offset = Tools.optInt(a, "offset", 0);
                    boolean includeLogicalRenderings = Tools.optBool(a, "include_logical_renderings", false);
                    String folStyle;
                    try {
                        folStyle = io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService
                                .normalizeFolStyle(Tools.optString(a, "fol_style"));
                    } catch (IllegalArgumentException invalid) {
                        throw new ToolArgException(invalid.getMessage());
                    }
                    return ctx.access().compute(mm -> {
                        OWLEntity e = Tools.findEntity(mm, ref);
                        if (e == null) {
                            return Tools.error("No entity found for '" + ref + "'.");
                        }
                        OWLOntology active = mm.getActiveOntology();
                        Set<OWLOntology> scope = includeImports
                                ? active.getImportsClosure()
                                : Collections.singleton(active);
                        Set<OWLAxiom> axioms = new LinkedHashSet<>();
                        for (OWLOntology o : scope) {
                            axioms.addAll(o.getReferencingAxioms(e));
                        }
                        Tools.Json out = Tools.json()
                                .put("entity", Tools.entityJson(mm, e))
                                .put("include_imports", includeImports)
                                .put("axioms", Tools.axiomPage(mm, axioms, offset, limit));
                        if (includeLogicalRenderings) {
                            if (e.isOWLClass()) {
                                out.put("is_primitive",
                                        io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService
                                                .isPrimitive(e, scope));
                            }
                            out.put("logical_renderings",
                                    io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService
                                            .renderForEntity(e, scope, active.getImportsClosure(), limit,
                                                    folStyle));
                        }
                        return out.result();
                    });
                });
    }

    private static boolean sameWorkspace(ProjectPolicyTools.PolicyContext captured,
            OWLModelManager current) {
        OWLOntology active = current.getActiveOntology();
        String ontologyIri = active.getOntologyID().getOntologyIRI().orNull() == null ? null
                : active.getOntologyID().getOntologyIRI().orNull().toString();
        java.io.File document = SidecarPaths.toFile(
                current.getOWLOntologyManager().getOntologyDocumentIRI(active));
        return Objects.equals(captured.documentPath(), document == null ? null : document.toPath())
                && Objects.equals(captured.activeOntologyIri(), ontologyIri);
    }

    private static Set<? extends OWLEntity> search(OWLModelManager mm, String query, String type) {
        String q = query == null ? "" : query.trim();
        // A blank or wildcard-only query enumerates the whole signature: Protégé's entity finder
        // returns nothing for a bare '*', so list the active ontology ourselves.
        if (q.isEmpty() || q.chars().allMatch(c -> c == '*')) {
            return signature(mm, type);
        }
        // A fragment with no explicit wildcard is wrapped so it matches as a substring; the finder
        // otherwise misses substrings (e.g. 'neuron' would not find ':..._neuron_042').
        String pattern = q.indexOf('*') < 0 ? "*" + q + "*" : q;
        org.protege.editor.owl.model.find.OWLEntityFinder f = mm.getOWLEntityFinder();
        String t = type == null ? "all" : type.toLowerCase();
        switch (t) {
            case "class":
            case "classes":
                return f.getMatchingOWLClasses(pattern);
            case "object_property":
            case "objectproperty":
                return f.getMatchingOWLObjectProperties(pattern);
            case "data_property":
            case "dataproperty":
                return f.getMatchingOWLDataProperties(pattern);
            case "annotation_property":
            case "annotationproperty":
                return f.getMatchingOWLAnnotationProperties(pattern);
            case "individual":
            case "individuals":
                return f.getMatchingOWLIndividuals(pattern);
            case "datatype":
            case "datatypes":
                return f.getMatchingOWLDatatypes(pattern);
            default:
                return f.getMatchingOWLEntities(pattern);
        }
    }

    private static io.modelcontextprotocol.spec.McpSchema.CallToolResult summarize(OWLOntology active,
            boolean includeImports, int limit) {
        return Tools.ok(OntologySummaryService.summarize(active, includeImports, limit));
    }

    /** The active ontology's signature, narrowed to one entity kind (used for match-all queries). */
    private static Set<? extends OWLEntity> signature(OWLModelManager mm, String type) {
        OWLOntology o = mm.getActiveOntology();
        String t = type == null ? "all" : type.toLowerCase();
        switch (t) {
            case "class":
            case "classes":
                return o.getClassesInSignature();
            case "object_property":
            case "objectproperty":
                return o.getObjectPropertiesInSignature();
            case "data_property":
            case "dataproperty":
                return o.getDataPropertiesInSignature();
            case "annotation_property":
            case "annotationproperty":
                return o.getAnnotationPropertiesInSignature();
            case "individual":
            case "individuals":
                return o.getIndividualsInSignature();
            case "datatype":
            case "datatypes":
                return o.getDatatypesInSignature();
            default:
                // The per-type accessors above build fresh sets, but getSignature() answers from a cache
                // that a document load pollutes with imported entities — derive the all-kinds signature
                // from the active document's own content instead.
                return OwlDocumentSignature.of(o);
        }
    }

    /** Display label for an ontology: its IRI, or a placeholder when anonymous. */
    static String ontologyLabel(OWLOntology o) {
        OWLOntologyID id = o.getOntologyID();
        if (id.isAnonymous()) {
            return "(anonymous ontology)";
        }
        Optional<org.semanticweb.owlapi.model.IRI> iri = id.getOntologyIRI();
        return iri.isPresent() ? iri.get().toString() : id.toString();
    }
}
