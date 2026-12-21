package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.util.ReferenceFinder;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;

import com.google.common.base.Optional;

import io.github.hakjuoh.protege_mcp.core.owl.OntologySummaryService;
import io.github.hakjuoh.protege_mcp.core.owl.OwlDocumentSignature;
import io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope;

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
                        // Two loaded versions of one ontology share the id; the version IRI tells them apart.
                        entry.put("version_iri", o.getOntologyID().getVersionIRI().isPresent()
                                ? o.getOntologyID().getVersionIRI().get().toString() : null);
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
                    boolean includeGcis = Tools.optBool(a, "include_general_class_axioms", false);
                    return ctx.access().compute(mm -> Tools.ok(OntologySummaryService.summarize(
                            mm.getActiveOntology(), includeImports, limit, includePatterns, includeGcis)));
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
                    String rawType = Tools.optString(a, "type");
                    io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType parsedType;
                    try {
                        parsedType = io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType
                                .parseFilterStrict(rawType);
                    } catch (IllegalArgumentException invalid) {
                        throw new ToolArgException(invalid.getMessage());
                    }
                    String type = parsedType == null ? "all" : parsedType.wireName();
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
                            return Tools.error("No entity found for '" + ref
                                    + "'. Use search_entities to discover IRIs.");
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
                                        ? "The IRI or name matches several entities/puns." : null)
                                .result();
                    });
                });
        tools.tool("get_axioms_for_entity",
                (ex, req) -> {
                    Map<String, Object> a = Tools.args(req);
                    String ref = Tools.reqString(a, "entity");
                    boolean hasIncludeImports = a.containsKey("include_imports")
                            && a.get("include_imports") != null;
                    boolean includeImports = Tools.optBool(a, "include_imports", false);
                    String scopeRaw = Tools.optString(a, "scope");
                    WorkspaceScope parsedScope;
                    try {
                        parsedScope = WorkspaceScope.parse(
                                scopeRaw,
                                includeImports ? WorkspaceScope.IMPORTS_CLOSURE : WorkspaceScope.ACTIVE);
                    } catch (IllegalArgumentException invalid) {
                        throw new ToolArgException(invalid.getMessage());
                    }
                    if (scopeRaw != null && hasIncludeImports
                            && parsedScope == WorkspaceScope.ACTIVE && includeImports) {
                        throw new ToolArgException(
                                "'scope=active' conflicts with 'include_imports=true'.");
                    }
                    boolean effectiveIncludeImports =
                            parsedScope != WorkspaceScope.ACTIVE || includeImports;
                    boolean includeOntologySource = Tools.optBool(
                            a, "include_ontology_source", false);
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
                        Set<OWLEntity> found = Tools.findEntities(mm, ref);
                        if (parsedScope == WorkspaceScope.LOADED) {
                            // The finder only covers the active imports closure; a term declared solely in
                            // another loaded ontology is found by IRI/CURIE in every loaded signature.
                            found = withLoadedOntologyEntities(mm, ref, found);
                        }
                        if (found.isEmpty()) {
                            return Tools.error("No entity found for '" + ref
                                    + "'. Use search_entities to discover IRIs.");
                        }
                        // Every pun of the IRI: getReferencingAxioms is type-specific, so a single arbitrary
                        // pun would drop the other entity types' axioms.
                        List<OWLEntity> puns = io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport
                                .orderPuns(found);
                        OWLEntity e = puns.get(0);
                        OWLOntology active = mm.getActiveOntology();
                        List<OWLOntology> orderedScope = switch (parsedScope) {
                            case ACTIVE -> List.of(active);
                            case IMPORTS_CLOSURE -> sortOntologiesActiveFirst(
                                    active.getImportsClosure(), active);
                            case LOADED -> sortOntologiesActiveFirst(mm.getOntologies(), active);
                        };
                        Set<OWLOntology> scopeSet = new LinkedHashSet<>(orderedScope);
                        ReferenceFinder referenceFinder = new ReferenceFinder();
                        Map<OWLOntology, Collection<OWLAxiom>> refsByOntology = new LinkedHashMap<>();
                        Map<String, Integer> byOntology = new LinkedHashMap<>();
                        for (OWLOntology o : orderedScope) {
                            Collection<OWLAxiom> refs = referenceFinder
                                    .getReferenceSet(new LinkedHashSet<>(puns), o)
                                    .getReferencingAxioms();
                            refsByOntology.put(o, refs);
                            if (!refs.isEmpty()) {
                                byOntology.put(ontologyLabel(o), refs.size());
                            }
                        }
                        // logical_rendering rides on each logical axiom of THIS page (in page order), so it
                        // follows offset/limit and the page's sort instead of a separate capped list.
                        List<Map<String, Object>> pageRenderings = new ArrayList<>();
                        Set<OWLOntology> renderClosure = active.getImportsClosure();
                        java.util.function.Function<OWLAxiom, Map<String, Object>> toItem = ax -> {
                            Map<String, Object> item = new LinkedHashMap<>(Tools.axiomJson(mm, ax));
                            if (includeLogicalRenderings && ax.isLogicalAxiom()) {
                                Map<String, Object> rendering =
                                        io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService
                                                .renderAxiom(ax, renderClosure, folStyle);
                                item.put("logical_rendering", rendering);
                                pageRenderings.add(rendering);
                            }
                            return item;
                        };
                        Map<String, Object> axiomsPage;
                        if (includeOntologySource) {
                            record SourcedAxiom(String ontology, String rendering, OWLAxiom axiom) {}
                            List<SourcedAxiom> rows = new ArrayList<>();
                            for (OWLOntology o : orderedScope) {
                                String label = ontologyLabel(o);
                                for (OWLAxiom ax : refsByOntology.getOrDefault(o, List.of())) {
                                    rows.add(new SourcedAxiom(label, Tools.renderObject(mm, ax), ax));
                                }
                            }
                            rows.sort(Comparator
                                    .comparing(SourcedAxiom::rendering)
                                    .thenComparing(SourcedAxiom::ontology));
                            int total = rows.size();
                            int off = Math.min(Math.max(0, offset), total);
                            int max = Math.max(0, limit);
                            int end = (int) Math.min((long) total, (long) off + max);
                            List<Map<String, Object>> items = new ArrayList<>();
                            for (int i = off; i < end; i++) {
                                SourcedAxiom row = rows.get(i);
                                Map<String, Object> item = toItem.apply(row.axiom());
                                item.put("ontology", row.ontology());
                                items.add(item);
                            }
                            Map<String, Object> page = new LinkedHashMap<>();
                            page.put("count", total);
                            page.put("offset", off);
                            page.put("returned", items.size());
                            page.put("items", items);
                            if (!items.isEmpty() && off + items.size() < total) {
                                page.put("next_offset", off + items.size());
                            }
                            axiomsPage = page;
                        } else {
                            Set<OWLAxiom> axioms = new LinkedHashSet<>();
                            for (OWLOntology o : orderedScope) {
                                axioms.addAll(refsByOntology.getOrDefault(o, List.of()));
                            }
                            axiomsPage = Tools.axiomPage(mm, axioms, offset, limit, toItem);
                        }
                        Tools.Json out = Tools.json()
                                .put("entity", Tools.entityJson(mm, e))
                                .put("include_imports", effectiveIncludeImports)
                                .put("axioms", axiomsPage);
                        if (puns.size() > 1) {
                            List<Map<String, Object>> punCards = new ArrayList<>();
                            for (OWLEntity pun : puns) {
                                punCards.add(Tools.entityJson(mm, pun));
                            }
                            out.put("puns", punCards);
                        }
                        if (parsedScope == WorkspaceScope.LOADED || includeOntologySource) {
                            out.put("scope", parsedScope.wireName());
                            out.put("by_ontology", byOntology);
                        }
                        if (includeLogicalRenderings) {
                            if (e.isOWLClass()) {
                                out.put("is_primitive",
                                        io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService
                                                .isPrimitive(e, scopeSet));
                            }
                            out.put("logical_renderings", pageRenderings);
                        }
                        return out.result();
                    });
                });
    }

    /** {@code found} plus every entity with the reference's IRI in any loaded ontology's signature. */
    private static Set<OWLEntity> withLoadedOntologyEntities(OWLModelManager mm, String ref,
            Set<OWLEntity> found) {
        org.semanticweb.owlapi.model.IRI iri = EntityResolver.iriFor(mm, ref);
        if (iri == null) {
            return found;
        }
        Set<OWLEntity> all = new LinkedHashSet<>(found);
        for (OWLOntology o : mm.getOntologies()) {
            all.addAll(o.getEntitiesInSignature(iri));
        }
        return all;
    }

    private static List<OWLOntology> sortOntologiesActiveFirst(
            Set<OWLOntology> ontologies, OWLOntology active) {
        List<OWLOntology> sorted = new ArrayList<>(ontologies);
        sorted.sort(Comparator
                .comparing((OWLOntology o) -> !o.equals(active))
                .thenComparing(ReadTools::ontologyLabel));
        return sorted;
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
        io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType parsed =
                io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType.parseFilter(type);
        if (parsed == null) {
            return f.getMatchingOWLEntities(pattern);
        }
        return switch (parsed) {
            case CLASS -> f.getMatchingOWLClasses(pattern);
            case OBJECT_PROPERTY -> f.getMatchingOWLObjectProperties(pattern);
            case DATA_PROPERTY -> f.getMatchingOWLDataProperties(pattern);
            case ANNOTATION_PROPERTY -> f.getMatchingOWLAnnotationProperties(pattern);
            case INDIVIDUAL -> f.getMatchingOWLIndividuals(pattern);
            case DATATYPE -> f.getMatchingOWLDatatypes(pattern);
        };
    }

    private static io.modelcontextprotocol.spec.McpSchema.CallToolResult summarize(OWLOntology active,
            boolean includeImports, int limit) {
        return Tools.ok(OntologySummaryService.summarize(active, includeImports, limit));
    }

    /** The active ontology's signature, narrowed to one entity kind (used for match-all queries). */
    private static Set<? extends OWLEntity> signature(OWLModelManager mm, String type) {
        OWLOntology o = mm.getActiveOntology();
        io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType parsed =
                io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType.parseFilter(type);
        if (parsed == null) {
            // The per-type accessors below build fresh sets, but getSignature() answers from a cache
            // that a document load pollutes with imported entities — derive the all-kinds signature
            // from the active document's own content instead.
            return OwlDocumentSignature.of(o);
        }
        return switch (parsed) {
            case CLASS -> o.getClassesInSignature();
            case OBJECT_PROPERTY -> o.getObjectPropertiesInSignature();
            case DATA_PROPERTY -> o.getDataPropertiesInSignature();
            case ANNOTATION_PROPERTY -> o.getAnnotationPropertiesInSignature();
            case INDIVIDUAL -> o.getIndividualsInSignature();
            case DATATYPE -> o.getDatatypesInSignature();
        };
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
