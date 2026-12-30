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

import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.base.Optional;

import io.github.hakjuoh.protege_mcp.contracts.Pagination;
import io.github.hakjuoh.protege_mcp.contracts.api.ReadToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySummaryService;
import io.github.hakjuoh.protege_mcp.core.owl.OwlDocumentSignature;
import io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Read-only tools: list/inspect ontologies, classes, entities and their axioms. All return JSON. */
public final class ReadTools implements ReadToolApi {

    private final ToolContext ctx;

    ReadTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new ReadTools(ctx));
    }

    public record LoadedOntologyOutput(
            @Param(required = true, description = "Ontology IRI or anonymous placeholder.")
            String id,
            @JsonProperty("version_iri")
            @Param(required = true, nullable = true, description = "Ontology version IRI, or null.")
            String versionIri,
            @Param(required = true, description = "True when the ontology has no IRI.")
            boolean anonymous,
            @Param(required = true, description = "True when this ontology is currently active.")
            boolean active,
            @Param(required = true, description = "True when this ontology has unsaved edits.")
            boolean dirty,
            @Param(required = true, description = "Total axiom count.")
            int axioms,
            @JsonProperty("logical_axioms")
            @Param(required = true, description = "Total logical axiom count.")
            int logicalAxioms,
            @Param(required = true, description = "Document IRI backing this ontology.")
            String document) {
    }

    public record ListOntologiesOutput(
            @Param(required = true, description = "Number of loaded workspace ontologies.")
            int count,
            @Param(required = true, description = "Label/IRI of the active ontology.")
            String active,
            @JsonProperty("dirty_count")
            @Param(required = true, description = "Number of loaded ontologies with unsaved changes.")
            int dirtyCount,
            @Param(required = true, description = "Every ontology loaded in the workspace.")
            List<LoadedOntologyOutput> ontologies,
            @Param(required = true, description = "Summary note explaining active and dirty flags.")
            String note) {
    }

    @McpTool(
            tool = BuiltInTool.LIST_ONTOLOGIES,
            title = "List Ontologies",
            description = "List EVERY ontology loaded in the Protégé workspace — the active "
                    + "ontology, its imports closure, and any other loaded ontologies. Marks "
                    + "which one is active, which have unsaved changes (dirty), and where each "
                    + "is saved (document).",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public ListOntologiesOutput listOntologies() {
        return ctx.access().compute(mm -> {
            OWLOntology active = mm.getActiveOntology();
            Set<OWLOntology> onts = mm.getOntologies();
            Set<OWLOntology> dirty = mm.getDirtyOntologies();
            List<LoadedOntologyOutput> list = new ArrayList<>();
            for (OWLOntology o : onts) {
                list.add(new LoadedOntologyOutput(
                        ontologyLabel(o),
                        o.getOntologyID().getVersionIRI().isPresent()
                                ? o.getOntologyID().getVersionIRI().get().toString() : null,
                        o.getOntologyID().isAnonymous(),
                        o.equals(active),
                        dirty.contains(o),
                        o.getAxiomCount(),
                        o.getLogicalAxiomCount(),
                        String.valueOf(mm.getOWLOntologyManager().getOntologyDocumentIRI(o))));
            }
            return new ListOntologiesOutput(
                    onts.size(),
                    ontologyLabel(active),
                    dirty.size(),
                    list,
                    "The active ontology is the target of edits. 'dirty' = "
                            + "unsaved changes (save_ontology writes the active ontology; "
                            + "all=true saves every dirty one).");
        });
    }

    @Override
    public SummarizeOntologyOutput summarizeOntology(SummarizeOntologyInput input) {
        boolean includeImports = Boolean.TRUE.equals(input.includeImports());
        int limit = input.limit() == null ? 80 : input.limit();
        boolean includePatterns = Boolean.TRUE.equals(input.includePatterns());
        boolean includeGcis = Boolean.TRUE.equals(input.includeGeneralClassAxioms());
        CallToolResult result = ctx.access().compute(mm -> Tools.ok(OntologySummaryService.summarize(
                mm.getActiveOntology(), includeImports, limit, includePatterns, includeGcis)));
        return Tools.unwrap(result, SummarizeOntologyOutput.class);
    }

    @Override
    public SearchEntitiesOutput searchEntities(SearchEntitiesInput input) {
        Map<String, Object> a = ToolRegistry.currentArguments().isEmpty()
                ? Tools.toArgMap(input) : ToolRegistry.currentArguments();
        String query = input.query();
        List<String> queries = input.queries() == null ? List.of() : input.queries();
        boolean hasQuery = a.containsKey("query") && a.get("query") != null;
        boolean hasQueries = a.containsKey("queries") && a.get("queries") != null;
        if (hasQuery && hasQueries) {
            throw new ToolArgException("Pass either 'query' or 'queries', not both.");
        }
        if (!hasQuery && !hasQueries) {
            throw new ToolArgException("Missing required argument: pass 'query' or 'queries'.");
        }
        if (hasQueries && (queries.isEmpty() || queries.size() > 256)) {
            throw new ToolArgException("'queries' must contain between 1 and 256 non-blank entries.");
        }
        String rawType = input.type();
        io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType parsedType;
        try {
            parsedType = io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType
                    .parseFilterStrict(rawType);
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException(invalid.getMessage());
        }
        String type = parsedType == null ? "all" : parsedType.wireName();
        int limit = input.limit() == null ? 50 : input.limit();
        int offset = input.offset() == null ? 0 : input.offset();
        boolean includeDefinitions = Boolean.TRUE.equals(input.includeDefinitions());
        String domain = input.domain();
        String range = input.range();
        ProjectPolicyTools.PolicyContext live =
                ctx.access().compute(ProjectPolicyTools::capture);
        EntitySearch.Settings settings = ctx.entitySearchPolicy().resolve(live);
        CallToolResult result = ctx.access().compute(mm -> {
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
            Map<String, Object> r =
                    EntitySearch.enrichedSearch(mm, singleQuery, matches, offset, limit, type,
                            effectiveSettings, ctx.entitySearchCache(),
                            ctx.revisions().version(),
                            includeDefinitions, domain, range);
            r.put("query", singleQuery);
            r.put("type", type == null ? "all" : type);
            return Tools.ok(r);
        });
        return Tools.unwrap(result, SearchEntitiesOutput.class);
    }

    @Override
    public GetEntityOutput getEntity(GetEntityInput input) {
        String ref = input.entity();
        if (ref == null || ref.isBlank()) {
            throw new ToolArgException("Missing required argument: 'entity'.");
        }
        CallToolResult result = ctx.access().compute(mm -> {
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
        return Tools.unwrap(result, GetEntityOutput.class);
    }

    @Override
    public GetAxiomsForEntityOutput getAxiomsForEntity(GetAxiomsForEntityInput input) {
        String ref = input.entity();
        if (ref == null || ref.isBlank()) {
            throw new ToolArgException("Missing required argument: 'entity'.");
        }
        boolean hasIncludeImports = input.includeImports() != null;
        boolean includeImports = Boolean.TRUE.equals(input.includeImports());
        String scopeRaw = input.scope();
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
        boolean includeOntologySource = Boolean.TRUE.equals(input.includeOntologySource());
        int limit = input.limit() == null ? 100 : input.limit();
        int offset = input.offset() == null ? 0 : input.offset();
        boolean includeLogicalRenderings = Boolean.TRUE.equals(input.includeLogicalRenderings());
        String folStyle;
        try {
            folStyle = io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService
                    .normalizeFolStyle(input.folStyle());
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException(invalid.getMessage());
        }
        CallToolResult result = ctx.access().compute(mm -> {
            Set<OWLEntity> found = Tools.findEntities(mm, ref);
            if (parsedScope == WorkspaceScope.LOADED) {
                found = withLoadedOntologyEntities(mm, ref, found);
            }
            if (found.isEmpty()) {
                return Tools.error("No entity found for '" + ref
                        + "'. Use search_entities to discover IRIs.");
            }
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
                axiomsPage = Pagination.page(rows, offset, limit, row -> {
                    Map<String, Object> item = toItem.apply(row.axiom());
                    item.put("ontology", row.ontology());
                    return item;
                });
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
        return Tools.unwrap(result, GetAxiomsForEntityOutput.class);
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
