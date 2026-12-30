package io.github.hakjuoh.protege_mcp.tools;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.ModelRevision;
import io.github.hakjuoh.protege_mcp.contracts.api.OntologyLoadToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.owl.OwlParsingErrors;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.event.EventType;
import org.semanticweb.owlapi.io.OWLOntologyDocumentSource;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.RemoveImport;
import org.semanticweb.owlapi.model.RemoveOntologyAnnotation;
import org.semanticweb.owlapi.model.SetOntologyID;
import org.semanticweb.owlapi.model.UnloadableImportException;

import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/**
 * Tools that load complete OWL documents into the workspace: {@code load_ontology} opens a document
 * as its own loaded ontology and makes it active, while {@code merge_ontology_document} copies a
 * document's content into the already-active ontology.
 */
public final class OntologyDocumentTools implements OntologyLoadToolApi {

    private final ToolContext ctx;

    OntologyDocumentTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new OntologyDocumentTools(ctx));
    }

    // ---- Live-Only Records ----

    record CloseOntologyInput(
            @JsonProperty("ontology_iri")
            @Param(description = "Ontology IRI, version IRI, or document IRI of the loaded ontology to close (defaults to the active ontology).")
            String ontologyIri,

            @Param(description = "Discard unsaved in-memory edits when closing a dirty ontology (default false).")
            Boolean force,

            @JsonProperty("force_imported")
            @Param(description = "Allow unloading an ontology that is imported by another open ontology (default false).")
            Boolean forceImported) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CloseOntologyOutput(
            @Param(required = true, description = "True when the ontology was removed from the workspace.")
            boolean closed,

            @JsonProperty("closed_ontology_iri")
            @Param(required = true, description = "Closed ontology IRI or label.")
            String closedOntologyIri,

            @JsonProperty("active_ontology_iri")
            @Param(required = true, description = "Active ontology IRI or label after closing.")
            String activeOntologyIri,

            @JsonProperty("remaining_count")
            @Param(required = true, description = "Number of ontologies still loaded in the workspace.")
            int remainingCount,

            @JsonProperty("was_active")
            @Param(required = true, description = "Whether the closed ontology was previously the active ontology.")
            boolean wasActive,

            @Param(required = true, description = "Whether force=true was passed.")
            boolean forced,

            @JsonProperty("dirty_discarded")
            @Param(required = true, description = "Whether unsaved in-memory edits were discarded.")
            boolean dirtyDiscarded,

            @JsonProperty("affected_importers")
            @Param(description = "Loaded ontologies whose imports closure included the closed ontology (present when force_imported=true).")
            List<String> affectedImporters,

            @Param(description = "Warning when closing an imported ontology leaves an importer's closure unresolved.")
            String warning,

            @Param(required = true, description = "Lifecycle note regarding the undo stack and dirty-state handling.")
            String note) {
    }

    record MergeOntologyDocumentInput(
            @Param(required = true, description = "Local file path, file: IRI, http(s) document IRI, or GitHub blob URL.")
            String source,

            @JsonProperty("replace_active")
            @Param(description = "Remove active ontology axioms/imports/ontology annotations first (default false).")
            Boolean replaceActive,

            @JsonProperty("copy_ontology_id")
            @Param(description = "Copy source ontology IRI/version to the active ontology. Defaults to replace_active.")
            Boolean copyOntologyId,

            @Param(description = "Dry-run: report what the merge would copy/remove without applying anything (works in read-only mode). Default false.")
            Boolean preview,

            @JsonProperty("connection_timeout_ms")
            @Param(description = "Remote document connection timeout (default 15000).")
            Integer connectionTimeoutMs,

            @JsonProperty("missing_imports")
            @Param(enumValues = {"warn", "error", "silent"},
                    description = "Missing-import policy: warn (default), error, or silent.")
            String missingImports,

            @Param(enumValues = {"deny", "allow"},
                    description = "Optional request-level network control (most-restrictive-wins).")
            String network) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MergeOntologyDocumentOutput(
            @Param(description = "True when preview=true dry-run ran without applying changes.")
            Boolean preview,

            @JsonProperty("merged_document")
            @Param(required = true, description = "Source path or document IRI merged.")
            String mergedDocument,

            @JsonProperty("source_ontology")
            @Param(required = true, description = "Source ontology label or IRI.")
            String sourceOntology,

            @JsonProperty("replace_active")
            @Param(required = true, description = "Whether replace_active=true was used.")
            boolean replaceActive,

            @Param(jsonDepth = 2, description = "Counts of removed axioms/imports/annotations when replace_active=true.")
            Map<String, Object> removed,

            @JsonProperty("would_remove")
            @Param(jsonDepth = 2, description = "Counts that would be removed under preview=true with replace_active=true.")
            Map<String, Object> wouldRemove,

            @Param(jsonDepth = 2, description = "Counts of copied axioms/imports/annotations and whether ontology_id was copied.")
            Map<String, Object> copied,

            @JsonProperty("would_copy")
            @Param(jsonDepth = 2, description = "Counts that would be copied under preview=true.")
            Map<String, Object> wouldCopy,

            @JsonProperty("skipped_ontology_id")
            @Param(description = "Reason ontology_id copy was skipped due to collision.")
            String skippedOntologyId,

            @JsonProperty("missing_imports_mode")
            @Param(required = true, description = "Applied missing_imports policy.")
            String missingImportsMode,

            @JsonProperty("resolved_imports")
            @Param(required = true, description = "Resolved imports descriptors from the merged document.")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> resolvedImports,

            @JsonProperty("unresolved_imports")
            @Param(required = true, description = "Unresolved import IRIs.")
            List<String> unresolvedImports,

            @JsonProperty("unresolved_import_details")
            @Param(description = "Structured diagnostics for unresolved or network-blocked imports.")
            List<UnresolvedImportDetailOutput> unresolvedImportDetails,

            @JsonProperty("catalog_stub")
            @Param(jsonDepth = 3, description = "Offline catalog-v001.xml mapping stub when imports were network-blocked.")
            Map<String, Object> catalogStub,

            @JsonProperty("already_present_axioms")
            @Param(description = "Count of source axioms already present in active ontology during preview.")
            Integer alreadyPresentAxioms,

            @JsonProperty("total_changes")
            @Param(description = "Total OWLAPI ontology changes planned under preview=true.")
            Integer totalChanges,

            @Param(description = "Active ontology axiom/import counts after merge.")
            ActiveOntologyCountsOutput active,

            @Param(description = "Preview advisory note.")
            String note) {
    }

    record SetActiveOntologyInput(
            @JsonProperty("ontology_iri")
            @Param(required = true, description = "Ontology IRI or version IRI of a loaded ontology (see list_ontologies).")
            String ontologyIri) {
    }

    record SetActiveOntologyOutput(
            @JsonProperty("active_ontology")
            @Param(required = true, description = "Active ontology label or IRI.")
            String activeOntology,

            @Param(required = true, description = "True when the active ontology changed.")
            boolean changed,

            @Param(required = true, description = "Total axioms in the active ontology.")
            int axioms,

            @JsonProperty("logical_axioms")
            @Param(required = true, description = "Logical axioms in the active ontology.")
            int logicalAxioms,

            @JsonProperty("direct_imports")
            @Param(required = true, description = "Direct owl:imports declarations in the active ontology.")
            int directImports) {
    }

    record CreateOntologyInput(
            @JsonProperty("ontology_iri")
            @Param(required = true, description = "IRI of the new ontology.")
            String ontologyIri,

            @JsonProperty("version_iri")
            @Param(description = "Optional version IRI.")
            String versionIri,

            @Param(description = "Optional file path to bind the new ontology to.")
            String path,

            @JsonProperty("keep_active")
            @Param(description = "Keep the current active ontology instead of switching to the new one (default false).")
            Boolean keepActive) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CreateOntologyOutput(
            @JsonProperty("created_ontology")
            @Param(required = true, description = "Created ontology label or IRI.")
            String createdOntology,

            @JsonProperty("active_ontology")
            @Param(required = true, description = "Active ontology label or IRI after creation.")
            String activeOntology,

            @JsonProperty("kept_active")
            @Param(required = true, description = "True when the previously active ontology remained active.")
            boolean keptActive,

            @JsonProperty("document_iri")
            @Param(description = "Bound document IRI when path was supplied.")
            String documentIri,

            @JsonProperty("workspace_ontologies")
            @Param(required = true, description = "Total loaded ontologies in the workspace.")
            int workspaceOntologies,

            @Param(required = true, description = "Undo-stack lifecycle note.")
            String note) {
    }

    @Override
    public LoadOntologyOutput loadOntology(LoadOntologyInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
        String source = Tools.optString(a, "source");
        boolean keepActive = Tools.optBool(a, "keep_active", false);
        boolean reload = Tools.optBool(a, "reload", false);
        boolean force = Tools.optBool(a, "force", false);
        if (source == null) {
            if (!reload) {
                throw new ToolArgException(
                        "'source' is required unless reload=true.");
            }
            source = ctx.access().compute(mm -> {
                OWLOntology active = mm.getActiveOntology();
                IRI docIri = mm.getOWLOntologyManager().getOntologyDocumentIRI(active);
                if (docIri == null) {
                    throw new ToolArgException(
                            "Active ontology has no document IRI to reload from; pass 'source'.");
                }
                java.io.File localFile = SidecarPaths.toFile(docIri);
                if (localFile != null) {
                    if (!localFile.isFile()) {
                        throw new ToolArgException(
                                "Active ontology document file does not exist on disk: "
                                        + localFile);
                    }
                    return localFile.getAbsolutePath();
                }
                String raw = docIri.toString();
                if (raw.startsWith("http://") || raw.startsWith("https://")) {
                    return raw;
                }
                throw new ToolArgException(
                        "Active ontology has no reloadable file or HTTP(S) document source ("
                                + raw + "); pass 'source'.");
            });
        }
        int timeoutMs = Tools.optInt(a, "connection_timeout_ms", 15_000);
        MissingImportsMode missingImports =
                MissingImportsMode.parse(Tools.optString(a, "missing_imports"));
        DirectAccessPolicy.Rules accessRules =
                DirectAccessPolicy.resolve(ctx, ex)
                        .withRequestNetwork(Tools.optString(a, "network"));
        DirectAccessPolicy.Source authorized = accessRules.authorizeSource(source);
        CallToolResult result = OntologyDocumentLoader.doLoad(
                ctx,
                ex,
                authorized.value(),
                timeoutMs,
                keepActive,
                missingImports,
                accessRules.importNetworkRule(),
                accessRules,
                reload,
                force);
        return Tools.unwrap(result, LoadOntologyOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.CLOSE_ONTOLOGY,
            title = "Close Ontology",
            description = "Close a loaded ontology from the Prot\u00e9g\u00e9 workspace cleanly. "
                    + "Refuses to close a dirty ontology unless force=true, refuses to close the "
                    + "last open ontology, and refuses to close an ontology imported by another "
                    + "open ontology unless force_imported=true.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public CloseOntologyOutput closeOntology(CloseOntologyInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
        String ontologyIri = Tools.optString(a, "ontology_iri");
        boolean force = Tools.optBool(a, "force", false);
        boolean forceImported = Tools.optBool(a, "force_imported", false);
        return Tools.unwrap(
                OntologyDocumentLoader.doClose(ctx, ex, ontologyIri, force, forceImported),
                CloseOntologyOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.MERGE_ONTOLOGY_DOCUMENT,
            title = "Merge Ontology Document",
            description = "Load an OWL ontology document from a local file path or document "
                    + "IRI/URL and copy its axioms, direct import declarations, and ontology "
                    + "annotations into the active ontology. Pass preview=true to report what the "
                    + "merge would do without changing anything.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = true)
    public MergeOntologyDocumentOutput mergeOntologyDocument(MergeOntologyDocumentInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
        String source = Tools.reqString(a, "source");
        boolean replaceActive = Tools.optBool(a, "replace_active", false);
        boolean copyOntologyId = Tools.optBool(a, "copy_ontology_id", replaceActive);
        boolean preview = Tools.optBool(a, "preview", false);
        int timeoutMs = Tools.optInt(a, "connection_timeout_ms", 15_000);
        MissingImportsMode missingImports =
                MissingImportsMode.parse(Tools.optString(a, "missing_imports"));
        DirectAccessPolicy.Rules accessRules =
                DirectAccessPolicy.resolve(ctx, ex)
                        .withRequestNetwork(Tools.optString(a, "network"));
        DirectAccessPolicy.Source authorized = accessRules.authorizeSource(source);
        source = authorized.value();
        String summary =
                replaceActive
                        ? "replace active ontology — delete ALL its axioms, imports and"
                              + " ontology annotations — with "
                                + source
                        : "merge ontology document " + source;
        if (!preview) {
            CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex, summary);
            if (denied != null) {
                return Tools.unwrap(denied, MergeOntologyDocumentOutput.class);
            }
        }
        MergePreparation preparation =
                ctx.access()
                        .compute(
                                mm ->
                                        new MergePreparation(
                                                workspaceImportMappings(mm),
                                                preview
                                                        ? null
                                                        : captureMergeCoordinates(
                                                                ctx, mm)));
        LoadedOntology loaded =
                load(
                        source,
                        timeoutMs,
                        missingImports,
                        preparation.workspaceMappings(),
                        accessRules.importNetworkRule());
        CallToolResult result = ctx.access()
                .compute(
                        mm ->
                                apply(
                                        ctx,
                                        mm,
                                        loaded,
                                        replaceActive,
                                        copyOntologyId,
                                        preview,
                                        preparation.coordinates()),
                        MERGE_TIMEOUT_MS);
        return Tools.unwrap(result, MergeOntologyDocumentOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.SET_ACTIVE_ONTOLOGY,
            title = "Set Active Ontology",
            description = "Select which already-loaded ontology is the ACTIVE edit target (every "
                    + "edit tool writes to the active ontology). Resolve by ontology IRI or "
                    + "version IRI (see list_ontologies).",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public SetActiveOntologyOutput setActiveOntology(SetActiveOntologyInput input) {
        String ref = Tools.reqString(Tools.toArgMap(input), "ontology_iri");
        CallToolResult result = ctx.access().compute(mm -> {
            OWLOntology target = findLoadedOntology(mm, ref);
            if (target == null) {
                return Tools.error(
                        "No loaded ontology matches '"
                                + ref
                                + "'. See list_ontologies for the loaded ontology ids.");
            }
            boolean changed = !target.equals(mm.getActiveOntology());
            if (changed) {
                mm.setActiveOntology(target);
                mm.fireEvent(EventType.ACTIVE_ONTOLOGY_CHANGED);
            }
            return Tools.json()
                    .put("active_ontology", ontologyLabel(target.getOntologyID()))
                    .put("changed", changed)
                    .put("axioms", target.getAxiomCount())
                    .put("logical_axioms", target.getLogicalAxiomCount())
                    .put("direct_imports", target.getImportsDeclarations().size())
                    .result();
        });
        return Tools.unwrap(result, SetActiveOntologyOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.CREATE_ONTOLOGY,
            title = "Create Ontology",
            description = "Create a brand-new empty ontology in the workspace and make it the "
                    + "active edit target. Give its 'ontology_iri' and optionally a 'version_iri' "
                    + "and 'path'. Creating an ontology is not on the undo stack.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public CreateOntologyOutput createOntology(CreateOntologyInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
        String ontologyIri = Tools.reqString(a, "ontology_iri");
        String versionIri = Tools.optString(a, "version_iri");
        String configuredPath = Tools.optString(a, "path");
        final String path =
                configuredPath == null
                        ? null
                        : DirectAccessPolicy.resolve(ctx, ex)
                                .writePath(configuredPath)
                                .toString();
        boolean keepActive = Tools.optBool(a, "keep_active", false);
        CallToolResult denied =
                WriteTools.checkWriteAllowed(ctx, ex, "create new ontology " + ontologyIri);
        if (denied != null) {
            return Tools.unwrap(denied, CreateOntologyOutput.class);
        }
        return Tools.unwrap(
                ctx.access().compute(mm -> createOntology(mm, ontologyIri, versionIri, path, keepActive)),
                CreateOntologyOutput.class);
    }

    /**
     * Mint a new empty ontology via Protégé's {@link OWLModelManager#createNewOntology} (which sets
     * it active and fires ONTOLOGY_CREATED). When {@code path} is given the ontology is bound to
     * that file document; with {@code keepActive} the previously-active ontology is restored as the
     * edit target.
     */
    private static CallToolResult createOntology(
            OWLModelManager mm,
            String ontologyIri,
            String versionIri,
            String path,
            boolean keepActive) {
        OWLOntologyID newId =
                versionIri != null
                        ? new OWLOntologyID(IRI.create(ontologyIri), IRI.create(versionIri))
                        : new OWLOntologyID(IRI.create(ontologyIri));
        String collision = OntologyMetadataTools.idCollision(mm, mm.getActiveOntology(), newId);
        if (collision != null) {
            return Tools.error(collision);
        }
        OWLOntology prevActive = mm.getActiveOntology();
        URI physicalUri = null;
        if (path != null) {
            File file = new File(path).getAbsoluteFile();
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
                return Tools.error("Cannot create directory: " + dir);
            }
            physicalUri = file.toURI();
        }
        OWLOntology created;
        try {
            created = mm.createNewOntology(newId, physicalUri);
        } catch (OWLOntologyCreationException e) {
            throw new ToolArgException(
                    "Could not create ontology "
                            + ontologyIri
                            + ": "
                            + (e.getMessage() == null
                                    ? e.getClass().getSimpleName()
                                    : e.getMessage()));
        }
        applyFormatForPath(mm.getOWLOntologyManager(), created, path);
        boolean keptActive =
                keepActive
                        && prevActive != null
                        && !prevActive.equals(created)
                        && mm.getOntologies().contains(prevActive);
        if (keptActive) {
            mm.setActiveOntology(prevActive);
        }
        OWLOntology active = keptActive ? prevActive : created;
        return Tools.json()
                .put("created_ontology", ontologyLabel(created.getOntologyID()))
                .put("active_ontology", ontologyLabel(active.getOntologyID()))
                .put("kept_active", keptActive)
                .putIfNotNull(
                        "document_iri",
                        physicalUri == null
                                ? null
                                : mm.getOWLOntologyManager()
                                        .getOntologyDocumentIRI(created)
                                        .toString())
                .put("workspace_ontologies", mm.getOntologies().size())
                .put(
                        "note",
                        "New ontology created; this is not on the undo stack (undo_change cannot "
                                + "revert it).")
                .result();
    }

    /**
     * OWLAPI gives every new ontology an RDF/XML format whatever its document IRI says, so an
     * argument-less save of a {@code .ttl}-bound ontology wrote RDF/XML into the Turtle-named file.
     * Derive the format from a recognised extension (prefixes carried over); an unrecognised or missing
     * extension keeps the default and leaves any error to save_ontology.
     */
    static void applyFormatForPath(
            org.semanticweb.owlapi.model.OWLOntologyManager om, OWLOntology created, String path) {
        if (path == null) {
            return;
        }
        io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat parsed;
        try {
            parsed = io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat
                    .fromPathExtension(path);
        } catch (IllegalArgumentException unrecognised) {
            return;
        }
        if (parsed == null) {
            return;
        }
        org.semanticweb.owlapi.model.OWLDocumentFormat previous = om.getOntologyFormat(created);
        org.semanticweb.owlapi.model.OWLDocumentFormat format = parsed.createFormat();
        if (previous != null && previous.isPrefixOWLOntologyFormat() && format.isPrefixOWLOntologyFormat()) {
            format.asPrefixOWLOntologyFormat().copyPrefixesFrom(previous.asPrefixOWLOntologyFormat());
        }
        om.setOntologyFormat(created, format);
    }

    /**
     * Find a loaded ontology by version IRI, ontology IRI, or document IRI (exact match); null
     * matches nothing. An exact version-IRI match wins, followed by ontology IRI, then document IRI
     * (which gives anonymous ontologies a stable addressable handle matching {@code list_ontologies}).
     * When several loaded ontologies match at the winning level, the reference is ambiguous and is
     * refused with the candidates instead of silently picking whichever iterates first.
     */
    static OWLOntology findLoadedOntology(OWLModelManager mm, String ref) {
        if (ref == null) {
            return null;
        }
        List<OWLOntology> byVersion = new ArrayList<>();
        List<OWLOntology> byOntologyIri = new ArrayList<>();
        List<OWLOntology> byDocument = new ArrayList<>();
        for (OWLOntology o : mm.getOntologies()) {
            OWLOntologyID id = o.getOntologyID();
            if (id.getVersionIRI().isPresent() && id.getVersionIRI().get().toString().equals(ref)) {
                byVersion.add(o);
            } else if (id.getOntologyIRI().isPresent()
                    && id.getOntologyIRI().get().toString().equals(ref)) {
                byOntologyIri.add(o);
            } else {
                IRI doc = mm.getOWLOntologyManager().getOntologyDocumentIRI(o);
                if (doc != null && doc.toString().equals(ref)) {
                    byDocument.add(o);
                }
            }
        }
        List<OWLOntology> matches = !byVersion.isEmpty() ? byVersion
                : (!byOntologyIri.isEmpty() ? byOntologyIri : byDocument);
        if (matches.size() <= 1) {
            return matches.isEmpty() ? null : matches.get(0);
        }
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (OWLOntology o : matches) {
            Map<String, Object> candidate = new java.util.LinkedHashMap<>();
            OWLOntologyID id = o.getOntologyID();
            candidate.put("ontology_iri", id.getOntologyIRI().isPresent()
                    ? id.getOntologyIRI().get().toString() : null);
            candidate.put("version_iri", id.getVersionIRI().isPresent()
                    ? id.getVersionIRI().get().toString() : null);
            candidate.put("document", String.valueOf(mm.getOWLOntologyManager().getOntologyDocumentIRI(o)));
            candidates.add(candidate);
        }
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("reference", ref);
        details.put("candidates", candidates);
        throw ToolArgException.prevented("ambiguous_ontology",
                "'" + ref + "' matches " + matches.size() + " loaded ontologies. "
                        + "Pass a version IRI or document IRI to choose one; see the candidates.",
                details);
    }

    static CallToolResult doLoad(
            ToolContext ctx, String source, int timeoutMs, boolean keepActive) {
        return OntologyDocumentLoader.doLoad(ctx, source, timeoutMs, keepActive);
    }

    static CallToolResult doLoad(
            ToolContext ctx,
            String source,
            int timeoutMs,
            boolean keepActive,
            MissingImportsMode missingImports) {
        return OntologyDocumentLoader.doLoad(ctx, source, timeoutMs, keepActive, missingImports);
    }

    static CallToolResult doLoad(
            ToolContext ctx,
            String source,
            int timeoutMs,
            boolean keepActive,
            MissingImportsMode missingImports,
            DirectAccessPolicy.NetworkRule networkRule) {
        return OntologyDocumentLoader.doLoad(
                ctx, source, timeoutMs, keepActive, missingImports, networkRule);
    }

    static CallToolResult doLoad(
            ToolContext ctx,
            String source,
            int timeoutMs,
            boolean keepActive,
            MissingImportsMode missingImports,
            DirectAccessPolicy.NetworkRule networkRule,
            DirectAccessPolicy.Rules accessRules) {
        return OntologyDocumentLoader.doLoad(
                ctx,
                source,
                timeoutMs,
                keepActive,
                missingImports,
                networkRule,
                accessRules);
    }

    private static final long MERGE_TIMEOUT_MS = 120_000L;

    // ------------------------------------------------------------------ merge_ontology_document

    private static LoadedOntology load(String source, int timeoutMs) {
        return load(
                source,
                timeoutMs,
                MissingImportsMode.WARN,
                List.of(),
                new DirectAccessPolicy.NetworkRule(true, Set.of(), true, true));
    }

    /** Compatibility overload retained for reflection-based callers and tests. */
    private static LoadedOntology load(
            String source,
            int timeoutMs,
            MissingImportsMode missingImports,
            List<OntologyImportMapping> workspaceMappings) {
        return load(
                source,
                timeoutMs,
                missingImports,
                workspaceMappings,
                new DirectAccessPolicy.NetworkRule(true, Set.of(), true, true));
    }

    private static LoadedOntology load(
            String source,
            int timeoutMs,
            MissingImportsMode missingImports,
            List<OntologyImportMapping> workspaceMappings,
            DirectAccessPolicy.NetworkRule networkRule) {
        String normalized = normalizeSource(source);
        OWLOntologyManager manager = OwlManagers.create();
        // WARN and SILENT both let OWLAPI finish parsing; ERROR makes an unresolved import abort
        // before any change can be applied to the live active ontology.
        List<String> unresolvedImports = new ArrayList<>();
        List<OntologyNetworkSupport.BlockedImport> blockedImports = new ArrayList<>();
        manager.addMissingImportListener(
                event -> unresolvedImports.add(event.getImportedOntologyURI().toString()));
        OWLOntologyLoaderConfiguration config =
                new OWLOntologyLoaderConfiguration()
                        .setMissingImportHandlingStrategy(missingImports.strategy())
                        .setFollowRedirects(networkRule.followRedirects())
                        .setConnectionTimeout(timeoutMs);
        try (OntologyNetworkSupport.NetworkImportBlocker blocker =
                        OntologyNetworkSupport.NetworkImportBlocker.install(
                                manager, networkRule, timeoutMs);
                OntologyNetworkSupport.UnsupportedImportFallback fallback =
                        OntologyNetworkSupport.UnsupportedImportFallback.install(manager)) {
            addWorkspaceImportMappers(manager, workspaceMappings, blocker);
            // The sibling catalog is the project source of truth and must override workspace hints.
            addFolderCatalogMapper(manager, normalized, blocker);
            OWLOntology sourceOntology =
                    manager.loadOntologyFromOntologyDocument(
                            OntologyImportResolver.documentSource(
                                    normalized, timeoutMs, networkRule),
                            config);
            OntologyNetworkSupport.finishUnsupportedImports(
                    sourceOntology, fallback, unresolvedImports, missingImports, normalized);
            blocker.resolveBlocked(normalized, unresolvedImports, missingImports, false,
                    blockedImports);
            ImportTools.ImportReport imports = ImportTools.analyze(sourceOntology);
            return new LoadedOntology(
                    normalized,
                    sourceOntology.getOntologyID(),
                    new LinkedHashSet<>(sourceOntology.getAxioms()),
                    new LinkedHashSet<>(sourceOntology.getImportsDeclarations()),
                    new LinkedHashSet<>(sourceOntology.getAnnotations()),
                    unresolvedImports,
                    imports,
                    missingImports,
                    blockedImports);
        } catch (UnloadableImportException e) {
            throw strictImportFailure(normalized, e);
        } catch (OWLOntologyCreationException e) {
            throw new ToolArgException(
                    "Could not load ontology document '"
                            + normalized
                            + "': "
                            + OwlParsingErrors.conciseMessage(e));
        }
    }

    static ToolArgException strictImportFailure(
            String normalized, UnloadableImportException failure) {
        return OntologyDocumentLoader.strictImportFailure(normalized, failure);
    }

    /**
     * Snapshot reusable logical/version/declaration IRI mappings from the live workspace. The
     * throwaway loaders receive only immutable IRI pairs, never live ontology objects, so parsing
     * remains off the EDT while already-loaded file/http documents can resolve exactly as they do
     * in the workspace. Untitled {@code owlapi:} documents are deliberately excluded: they are not
     * reproducible document sources and strict loading must not pretend otherwise.
     */
    static List<OntologyImportMapping> workspaceImportMappings(OWLModelManager mm) {
        return OntologyImportResolver.workspaceImportMappings(mm);
    }

    static void addWorkspaceImportMappers(
            OWLOntologyManager manager,
            List<OntologyImportMapping> mappings,
            OntologyNetworkSupport.NetworkImportBlocker blocker) {
        OntologyImportResolver.addWorkspaceImportMappers(manager, mappings, blocker);
    }

    static IRI authorizedMappedDocument(IRI document, DirectAccessPolicy.NetworkRule networkRule) {
        return OntologyImportResolver.authorizedMappedDocument(document, networkRule);
    }

    static OWLOntologyDocumentSource documentSource(String source) {
        return OntologyImportResolver.documentSource(source);
    }

    static File localFile(String source) {
        return OntologyImportResolver.localFile(source);
    }

    static void addFolderCatalogMapper(OWLOntologyManager manager, String source) {
        OntologyImportResolver.addFolderCatalogMapper(manager, source);
    }

    static void addFolderCatalogMapper(
            OWLOntologyManager manager,
            String source,
            OntologyNetworkSupport.NetworkImportBlocker blocker) {
        OntologyImportResolver.addFolderCatalogMapper(manager, source, blocker);
    }

    static String normalizeSource(String source) {
        return OntologyImportResolver.normalizeSource(source);
    }

    private static CallToolResult apply(
            ToolContext ctx,
            OWLModelManager mm,
            LoadedOntology loaded,
            boolean replaceActive,
            boolean copyOntologyId,
            boolean preview,
            MergeCoordinates coordinates) {
        if (!preview) {
            CallToolResult refused = validateMergeCoordinates(ctx, mm, coordinates);
            if (refused != null) {
                return refused;
            }
        }
        return apply(mm, loaded, replaceActive, copyOntologyId, preview);
    }

    static MergeCoordinates captureMergeCoordinates(ToolContext ctx, OWLModelManager mm) {
        return new MergeCoordinates(
                mm.getActiveOntology(), ctx.revisions().current(mm, null).revision());
    }

    /** Revalidate the mutable workspace immediately before a previously prepared merge applies. */
    static CallToolResult validateMergeCoordinates(
            ToolContext ctx, OWLModelManager mm, MergeCoordinates expected) {
        if (ctx.controller().isReadOnly()) {
            return WriteTools.readOnlyDenied();
        }
        ModelRevision current = ctx.revisions().current(mm, null).revision();
        if (expected == null
                || mm.getActiveOntology() != expected.activeIdentity()
                || !expected.revision().equals(current)) {
            return Tools.json()
                    .put("merged", false)
                    .put("error_code", "revision_conflict")
                    .putIfNotNull(
                            "base_revision",
                            expected == null
                                    ? null
                                    : RevisionTools.revisionJson(expected.revision()))
                    .put("current_revision", RevisionTools.revisionJson(current))
                    .result();
        }
        return null;
    }

    private static CallToolResult apply(
            OWLModelManager mm,
            LoadedOntology loaded,
            boolean replaceActive,
            boolean copyOntologyId,
            boolean preview) {
        OWLOntology active = mm.getActiveOntology();
        List<OWLOntologyChange> changes = new ArrayList<>();
        int removedAxioms = 0;
        int removedImports = 0;
        int removedAnnotations = 0;

        if (replaceActive) {
            for (OWLAxiom ax : new LinkedHashSet<>(active.getAxioms())) {
                changes.add(new RemoveAxiom(active, ax));
                removedAxioms++;
            }
            for (OWLImportsDeclaration declaration :
                    new LinkedHashSet<>(active.getImportsDeclarations())) {
                changes.add(new RemoveImport(active, declaration));
                removedImports++;
            }
            for (OWLAnnotation annotation : new LinkedHashSet<>(active.getAnnotations())) {
                changes.add(new RemoveOntologyAnnotation(active, annotation));
                removedAnnotations++;
            }
        }

        boolean ontologyIdCopied = false;
        String idCollisionSkip = null;
        if (copyOntologyId && !loaded.ontologyId.isAnonymous()) {
            idCollisionSkip = OntologyMetadataTools.idCollision(mm, active, loaded.ontologyId);
            if (idCollisionSkip == null) {
                changes.add(new SetOntologyID(active, loaded.ontologyId));
                ontologyIdCopied = true;
            }
        }
        for (OWLImportsDeclaration declaration : loaded.importsDeclarations) {
            changes.add(new AddImport(active, declaration));
        }
        for (OWLAnnotation annotation : loaded.annotations) {
            changes.add(new AddOntologyAnnotation(active, annotation));
        }
        for (OWLAxiom ax : loaded.axioms) {
            changes.add(new AddAxiom(active, ax));
        }

        // In a plain merge, adds of already-asserted axioms are no-ops — count them so a preview
        // says how much of the document is actually new. Irrelevant under replace_active (the
        // active axioms are all queued for removal first).
        int alreadyPresent = 0;
        if (preview && !replaceActive) {
            for (OWLAxiom ax : loaded.axioms) {
                if (active.containsAxiom(ax)) {
                    alreadyPresent++;
                }
            }
        }

        if (!preview) {
            mm.applyChanges(changes);
        }

        Map<String, Object> copied = new LinkedHashMap<>();
        copied.put("axioms", loaded.axioms.size());
        copied.put("imports", loaded.importsDeclarations.size());
        copied.put("ontology_annotations", loaded.annotations.size());
        copied.put("ontology_id", ontologyIdCopied);

        Tools.Json json = Tools.json();
        if (preview) {
            json.put("preview", true);
        }
        json.put("merged_document", loaded.source)
                .put("source_ontology", ontologyLabel(loaded.ontologyId))
                .put("replace_active", replaceActive);
        if (replaceActive) {
            Map<String, Object> removed = new LinkedHashMap<>();
            removed.put("axioms", removedAxioms);
            removed.put("imports", removedImports);
            removed.put("ontology_annotations", removedAnnotations);
            json.put(preview ? "would_remove" : "removed", removed);
        }
        json.put(preview ? "would_copy" : "copied", copied)
                .putIfNotNull("skipped_ontology_id", idCollisionSkip)
                .put("missing_imports_mode", loaded.missingImports.value())
                .put("resolved_imports", loaded.resolvedImports)
                .put("unresolved_imports", loaded.missingImports.reported(loaded.unresolvedImports));
        List<Map<String, Object>> importDetails = OntologyNetworkSupport.importFailureDetails(
                loaded.unresolvedImports, loaded.blockedImports, loaded.missingImports);
        if (!importDetails.isEmpty()) {
            json.put("unresolved_import_details", importDetails);
        }
        if (!loaded.blockedImports.isEmpty()) {
            json.put("catalog_stub", OntologyNetworkSupport.writeCatalogGuidance(
                    loaded.blockedImports.stream()
                            .map(OntologyNetworkSupport.BlockedImport::iri)
                            .toList()));
        }
        if (preview) {
            if (!replaceActive) {
                json.put("already_present_axioms", alreadyPresent);
            }
            return json.put("total_changes", changes.size())
                    .put(
                            "note",
                            "Nothing was changed. Re-run without 'preview' to apply the "
                                    + "merge as one undoable change.")
                    .result();
        }

        Map<String, Object> activeCounts = new LinkedHashMap<>();
        activeCounts.put("axioms", active.getAxiomCount());
        activeCounts.put("logical_axioms", active.getLogicalAxiomCount());
        activeCounts.put("direct_imports", active.getImportsDeclarations().size());
        activeCounts.put("ontology_annotations", active.getAnnotations().size());
        json.put("active", activeCounts);
        return json.result();
    }

    static String ontologyLabel(OWLOntologyID id) {
        return OntologyImportResolver.ontologyLabel(id);
    }

    record MergeCoordinates(OWLOntology activeIdentity, ModelRevision revision) {}

    private record MergePreparation(
            List<OntologyImportMapping> workspaceMappings, MergeCoordinates coordinates) {}

    private static final class LoadedOntology {
        final String source;
        final OWLOntologyID ontologyId;
        final Set<OWLAxiom> axioms;
        final Set<OWLImportsDeclaration> importsDeclarations;
        final Set<OWLAnnotation> annotations;
        final List<String> unresolvedImports;

        /** Full parsed-closure analysis, retained so lock_mode can verify before the apply hop. */
        final ImportTools.ImportReport importReport;

        final List<Map<String, Object>> resolvedImports;
        final MissingImportsMode missingImports;
        final List<OntologyNetworkSupport.BlockedImport> blockedImports;

        LoadedOntology(
                String source,
                OWLOntologyID ontologyId,
                Set<OWLAxiom> axioms,
                Set<OWLImportsDeclaration> importsDeclarations,
                Set<OWLAnnotation> annotations,
                List<String> unresolvedImports,
                ImportTools.ImportReport importReport,
                MissingImportsMode missingImports) {
            this(source, ontologyId, axioms, importsDeclarations, annotations, unresolvedImports,
                    importReport, missingImports, List.of());
        }

        LoadedOntology(
                String source,
                OWLOntologyID ontologyId,
                Set<OWLAxiom> axioms,
                Set<OWLImportsDeclaration> importsDeclarations,
                Set<OWLAnnotation> annotations,
                List<String> unresolvedImports,
                ImportTools.ImportReport importReport,
                MissingImportsMode missingImports,
                List<OntologyNetworkSupport.BlockedImport> blockedImports) {
            this.source = source;
            this.ontologyId = ontologyId;
            this.axioms = axioms;
            this.importsDeclarations = importsDeclarations;
            this.annotations = annotations;
            this.unresolvedImports = unresolvedImports;
            this.importReport = importReport;
            this.resolvedImports = importReport.resolvedImports;
            this.missingImports = missingImports;
            this.blockedImports = blockedImports == null ? List.of() : List.copyOf(blockedImports);
        }

        /**
         * Compatibility constructor retained for reflection-based tests; carries no full report.
         */
        LoadedOntology(
                String source,
                OWLOntologyID ontologyId,
                Set<OWLAxiom> axioms,
                Set<OWLImportsDeclaration> importsDeclarations,
                Set<OWLAnnotation> annotations,
                List<String> unresolvedImports,
                List<Map<String, Object>> resolvedImports,
                MissingImportsMode missingImports) {
            this.source = source;
            this.ontologyId = ontologyId;
            this.axioms = axioms;
            this.importsDeclarations = importsDeclarations;
            this.annotations = annotations;
            this.unresolvedImports = unresolvedImports;
            this.importReport = null;
            this.resolvedImports = resolvedImports;
            this.missingImports = missingImports;
            this.blockedImports = List.of();
        }
    }
}
