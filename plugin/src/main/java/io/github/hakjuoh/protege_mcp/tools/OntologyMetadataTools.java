package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerExplanationToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.modelcontextprotocol.server.McpSyncServerExchange;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveImport;
import org.semanticweb.owlapi.model.RemoveOntologyAnnotation;
import org.semanticweb.owlapi.model.SetOntologyID;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Ontology-level metadata writes — the ontology IRI/version, import declarations, and ontology
 * annotations. These are {@link org.semanticweb.owlapi.model.OWLOntologyChange}s, not
 * {@link org.semanticweb.owlapi.model.OWLAxiom}s, so they are not expressible via add_axiom; together
 * with add_axiom/add_annotation they let an ontology header be reconstructed incrementally. Most
 * changes flow through {@link OWLModelManager#applyChange} (GUI-visible, undoable); the exceptions are
 * set_prefix/remove_prefix, which mutate the document format's prefix map directly (no
 * OWLOntologyChange, no model event, not on the undo stack). All are gated by the same
 * read-only/confirmation switches as the other write tools.
 */
public final class OntologyMetadataTools {

    private final ToolContext ctx;

    OntologyMetadataTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    /** Undo this call's AddImport when its document could not be loaded (a pre-existing declaration stays). */
    private static void rollbackImport(ToolContext ctx, OWLImportsDeclaration decl, boolean alreadyPresent) {
        if (alreadyPresent) {
            return;
        }
        ctx.access().compute(mm -> {
            mm.applyChange(new org.semanticweb.owlapi.model.RemoveImport(mm.getActiveOntology(), decl));
            return null;
        });
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new OntologyMetadataTools(ctx));
    }

    // ---- Inputs ----

    record SetOntologyIdInput(
            @JsonProperty("ontology_iri")
            @Param(required = true, description = "New ontology IRI.")
            String ontologyIri,
            @JsonProperty("version_iri")
            @Param(description = "Optional version IRI.")
            String versionIri,
            @JsonProperty("update_entity_iris")
            @Param(description = "Also rename entities whose IRIs start with the old ontology IRI base (default false).")
            Boolean updateEntityIris,
            @JsonProperty("update_imports")
            @Param(description = "Also update owl:imports declarations in other loaded ontologies pointing to the old ontology/version IRI (default false).")
            Boolean updateImports,
            @Param(enumValues = {"active", "imports_closure", "loaded"},
                    description = "When update_entity_iris=true, which ontologies to scan for entity renames: active (default), imports_closure, or loaded.")
            String scope,
            @Param(description = "Dry-run: report the ontology ID change, entity renames, and import updates without applying anything (default false).")
            Boolean preview) {
    }

    record AddImportInput(
            @Param(required = true, description = "Imported ontology IRI.")
            String iri,
            @Param(description = "Optional path/URL/IRI of the import's document to load now so the import resolves (keeps active ontology unchanged).")
            String document,
            @JsonProperty("connection_timeout_ms")
            @Param(description = "Document connection timeout when 'document' is given (default 15000).")
            Integer connectionTimeoutMs,
            @Param(enumValues = {"deny", "allow"},
                    description = "Optional request-level network control for loading 'document'.")
            String network) {
    }

    record SetPrefixInput(
            @Param(required = true, description = "Prefix name, with or without a trailing ':' (e.g. 'ex' or 'ex:'); use ':' for the default namespace.")
            String prefix,
            @Param(required = true, description = "Namespace IRI the prefix expands to.")
            String namespace) {
    }

    record RemovePrefixInput(
            @Param(required = true, description = "Prefix name to remove, with or without a trailing ':' (e.g. 'ex' or 'ex:'); use ':' for the default namespace.")
            String prefix) {
    }

    record RemoveImportInput(
            @Param(required = true, description = "Imported ontology IRI to remove.")
            String iri) {
    }

    record OntologyAnnotationInput(
            @Param(description = "Annotation property: 'rdfs:label', 'rdfs:comment', or an IRI/name (default rdfs:label).")
            String property,
            @Param(description = "Literal text value (omit if value_iri is given).")
            String value,
            @JsonProperty("value_iri")
            @Param(description = "IRI-valued annotation: an entity name/IRI or absolute IRI.")
            String valueIri,
            @Param(description = "Optional language tag for a literal value, e.g. 'en'.")
            String lang,
            @Param(description = "Optional datatype IRI/name for a typed literal value.")
            String datatype,
            @Param(description = "Optional nested annotations on this annotation.")
            List<ReasonerExplanationToolApi.AxiomAnnotationInput> annotations) {
    }

    @McpTool(
            tool = BuiltInTool.SET_ONTOLOGY_ID,
            title = "Set Ontology Id",
            description = "Set the active ontology's IRI and (optionally) version IRI. Optionally "
                    + "cascade the base IRI change to entities whose IRIs share the old ontology "
                    + "IRI prefix (update_entity_iris=true) and/or update owl:imports "
                    + "declarations in other loaded ontologies (update_imports=true). Pass "
                    + "preview=true for a read-only dry-run.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public CallToolResult setOntologyId(SetOntologyIdInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
                    String ontologyIri = Tools.reqString(a, "ontology_iri");
                    String versionIri = Tools.optString(a, "version_iri");
                    boolean updateEntityIris = Tools.optBool(a, "update_entity_iris", false);
                    boolean updateImports = Tools.optBool(a, "update_imports", false);
                    String scope = RefactorTools.normalizeScope(Tools.optString(a, "scope"));
                    boolean preview = Tools.optBool(a, "preview", false);
                    if (preview) {
                        return ctx.access().compute(mm -> executeSetOntologyId(
                                mm, ontologyIri, versionIri, updateEntityIris, updateImports,
                                scope, true));
                    }
                    return WriteTools.write(ctx, ex, "set ontology id " + ontologyIri, mm ->
                            executeSetOntologyId(mm, ontologyIri, versionIri, updateEntityIris,
                                    updateImports, scope, false));
    }

    @McpTool(
            tool = BuiltInTool.ADD_IMPORT,
            title = "Add Import",
            description = "Add an owl:imports declaration to the active ontology. The result's "
                    + "'resolved' flag reports whether the document actually loaded into the "
                    + "workspace. Pass 'document' (a path/URL/IRI) to resolve the import NOW by "
                    + "loading that document without changing your active edit target.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public CallToolResult addImport(AddImportInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
                    String iri = Tools.reqString(a, "iri");
                    String configuredDocument = Tools.optString(a, "document");
                    // Validate strictly even without 'document' (nothing is fetched then): an
                    // invalid enum value is never silently ignored.
                    String network = Tools.optString(a, "network");
                    DirectAccessPolicy.requestNetworkDenies(network);
                    DirectAccessPolicy.Rules accessRules = configuredDocument == null ? null
                            : DirectAccessPolicy.resolve(ctx, ex).withRequestNetwork(network);
                    final String document = configuredDocument == null ? null
                            : accessRules.authorizeSource(configuredDocument).value();
                    int timeoutMs = Tools.optInt(a, "connection_timeout_ms", 15_000);
                    CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex, "add import " + iri);
                    if (denied != null) {
                        return denied;
                    }
                    OWLImportsDeclaration decl = ctx.access().compute(mm ->
                            mm.getOWLDataFactory().getOWLImportsDeclaration(IRI.create(iri)));
                    boolean[] alreadyPresent = {false};
                    boolean resolved = ctx.access().compute(mm -> {
                        OWLOntology ont = mm.getActiveOntology();
                        alreadyPresent[0] = ont.getImportsDeclarations().contains(decl);
                        mm.applyChange(new AddImport(ont, decl));
                        // Did Protégé resolve the declaration to a loaded ontology? In a catalog-less
                        // workspace a remote/unmapped IRI stays unresolved.
                        return mm.getOWLOntologyManager().getImportedOntology(decl) != null;
                    });
                    if (!resolved && document != null) {
                        CallToolResult loadResult;
                        try {
                            loadResult = OntologyDocumentLoader.doLoad(ctx, ex, document,
                                    timeoutMs, true, MissingImportsMode.WARN,
                                    accessRules.importNetworkRule(), accessRules);
                        } catch (RuntimeException loadFailure) {
                            rollbackImport(ctx, decl, alreadyPresent[0]);
                            throw loadFailure;
                        }
                        if (Boolean.TRUE.equals(loadResult.isError())) {
                            // The declaration was applied before the document was fetched; do not leave a
                            // dangling owl:imports behind a failed call (parse error, denied network, a
                            // declined second prompt).
                            rollbackImport(ctx, decl, alreadyPresent[0]);
                            return loadResult;
                        }
                        resolved = ctx.access().compute(mm ->
                                mm.getOWLOntologyManager().getImportedOntology(decl) != null);
                    }
                    Tools.Json json = Tools.json()
                            .put("added", !alreadyPresent[0])
                            .put("iri", iri)
                            .put("already_present", alreadyPresent[0])
                            .put("resolved", resolved);
                    if (document != null) {
                        json.put("document", document);
                    }
                    if (!resolved) {
                        json.put("note", "Import declaration added, but the document is not in the "
                                + "workspace, so imported terms won't appear in lookups or reasoning "
                                + "until it is loaded — pass 'document', or use load_ontology with "
                                + "keep_active=true, or add a catalog mapping for the IRI.");
                    }
                    return json.result();
    }

    @McpTool(
            tool = BuiltInTool.SET_PREFIX,
            title = "Set Prefix",
            description = "Register or update a prefix in the active ontology's prefix map, so "
                    + "CURIEs render and parse and the document serializes with the prefix. Not "
                    + "on the undo stack.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public CallToolResult setPrefix(SetPrefixInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
                    String prefix = Tools.reqString(a, "prefix");
                    String namespace = Tools.reqString(a, "namespace");
                    CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex, "set prefix " + prefix);
                    if (denied != null) {
                        return denied;
                    }
                    return ctx.access().compute(mm -> {
                        OWLOntology ont = mm.getActiveOntology();
                        OWLDocumentFormat fmt = mm.getOWLOntologyManager().getOntologyFormat(ont);
                        if (fmt == null || !fmt.isPrefixOWLOntologyFormat()) {
                            return Tools.error("The active ontology's document format has no prefix map "
                                    + "(format: " + (fmt == null ? "none" : fmt.getClass().getSimpleName())
                                    + ").");
                        }
                        String name = prefix.endsWith(":") ? prefix : prefix + ":";
                        String invalid = prefixBindingProblem(name, namespace);
                        if (invalid != null) {
                            // Nothing is mutated: a bad binding would make the next save write an
                            // unreadable or semantically altered document.
                            return Tools.error("invalid_request: " + invalid);
                        }
                        fmt.asPrefixOWLOntologyFormat().setPrefix(name, namespace);
                        // A prefix edit mutates the document format directly — no OWLOntologyChange, no
                        // model event — so the SPARQL snapshot cache (which caches the prefix map) would
                        // otherwise keep serving the pre-edit prefixes. Invalidate it explicitly.
                        ctx.sparqlCache().invalidate();
                        // Like Protégé's own prefix editor, mark the ontology modified: without it save-all,
                        // the close/reload dirty_ontology guards, list_ontologies and the exit prompt all
                        // treat a prefix-only edit as clean and silently drop it.
                        mm.setDirty(ont);
                        // Snapshot the map: getPrefixName2PrefixMap() is a live view over the format's
                        // mutable backing map, and the result is serialized later off the model thread —
                        // a copy avoids a concurrent-modification read if another prefix edit lands.
                        return Tools.json()
                                .put("prefix", name)
                                .put("namespace", namespace)
                                .put("prefixes", new LinkedHashMap<>(
                                        fmt.asPrefixOWLOntologyFormat().getPrefixName2PrefixMap()))
                                .result();
                    });
    }

    @McpTool(
            tool = BuiltInTool.REMOVE_PREFIX,
            title = "Remove Prefix",
            description = "Remove a prefix binding from the active ontology's prefix map. "
                    + "Axioms are unaffected because IRIs are stored in full; not on the undo "
                    + "stack.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public CallToolResult removePrefix(RemovePrefixInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
                    String prefix = Tools.reqString(a, "prefix");
                    CallToolResult denied = WriteTools.checkWriteAllowed(ctx, ex, "remove prefix " + prefix);
                    if (denied != null) {
                        return denied;
                    }
                    return ctx.access().compute(mm -> {
                        OWLOntology ont = mm.getActiveOntology();
                        OWLDocumentFormat fmt = mm.getOWLOntologyManager().getOntologyFormat(ont);
                        if (fmt == null || !fmt.isPrefixOWLOntologyFormat()) {
                            return Tools.error("The active ontology's document format has no prefix map "
                                    + "(format: " + (fmt == null ? "none" : fmt.getClass().getSimpleName())
                                    + ").");
                        }
                        PrefixDocumentFormat prefixes = fmt.asPrefixOWLOntologyFormat();
                        String name = prefix.endsWith(":") ? prefix : prefix + ":";
                        Map<String, String> current = prefixes.getPrefixName2PrefixMap();
                        if (!current.containsKey(name)) {
                            return Tools.error("Prefix not registered in the active ontology's prefix map: "
                                    + name);
                        }
                        // OWLAPI 4.x PrefixManager has no remove-by-name, and unregisterNamespace removes
                        // by namespace VALUE (which would also drop any sibling prefix bound to the same
                        // namespace). Rebuild the map without this one binding: copy the (unmodifiable)
                        // view, drop the name, clear, then re-set every survivor (this also re-seeds the
                        // standard rdf/rdfs/owl/xsd/xml prefixes, which clear() does not restore on its own).
                        Map<String, String> remaining = new LinkedHashMap<>(current);
                        String namespace = remaining.remove(name);
                        prefixes.clear();
                        remaining.forEach(prefixes::setPrefix);
                        // Like set_prefix, this mutates the document format directly — no OWLOntologyChange,
                        // no model event — so invalidate the SPARQL snapshot cache's stored prefix map.
                        ctx.sparqlCache().invalidate();
                        mm.setDirty(ont);
                        return Tools.json()
                                .put("removed", true)
                                .put("prefix", name)
                                .put("namespace", namespace)
                                // Snapshot the live view: it is serialized later off the model thread.
                                .put("prefixes", new LinkedHashMap<>(prefixes.getPrefixName2PrefixMap()))
                                .put("note", "Not undoable; CURIEs using " + name + " no longer parse or "
                                        + "render — axioms are unaffected because IRIs are stored in full. "
                                        + "Re-add with set_prefix to restore.")
                                .result();
                    });
    }

    @McpTool(
            tool = BuiltInTool.REMOVE_IMPORT,
            title = "Remove Import",
            description = "Remove an owl:imports declaration from the active ontology.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public CallToolResult removeImport(RemoveImportInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
                    String iri = Tools.reqString(a, "iri");
                    return WriteTools.write(ctx, ex, "remove import " + iri, mm -> {
                        OWLOntology ont = mm.getActiveOntology();
                        OWLImportsDeclaration decl = mm.getOWLDataFactory()
                                .getOWLImportsDeclaration(IRI.create(iri));
                        if (!ont.getImportsDeclarations().contains(decl)) {
                            return Tools.error("Import not present in the active ontology: " + iri);
                        }
                        mm.applyChange(new RemoveImport(ont, decl));
                        return Tools.json().put("removed", true).put("iri", iri).result();
                    });
    }

    @McpTool(
            tool = BuiltInTool.ADD_ONTOLOGY_ANNOTATION,
            title = "Add Ontology Annotation",
            description = "Add an ontology-level annotation (e.g. dcterms:title, "
                    + "owl:versionInfo). The value is a literal (optionally typed with 'datatype' "
                    + "or tagged with 'lang') or, with 'value_iri', an IRI.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public CallToolResult addOntologyAnnotation(OntologyAnnotationInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
                    return WriteTools.write(ctx, ex, "add ontology annotation", mm -> {
                        OWLOntology ont = mm.getActiveOntology();
                        OWLDataFactory df = mm.getOWLDataFactory();
                        OWLAnnotation annotation = df.getOWLAnnotation(
                                Tools.annotationProperty(mm, Tools.optString(a, "property")),
                                Tools.annotationValue(mm, a),
                                Tools.annotationSet(mm, a, "annotations"));
                        boolean alreadyPresent = ont.getAnnotations().contains(annotation);
                        List<OWLOntologyChange> changes = new ArrayList<>();
                        changes.add(new AddOntologyAnnotation(ont, annotation));
                        // Keep the ontology in OWL 2 DL: an ontology annotation is not an axiom, so the
                        // axiom-scanning declare pass never sees its property — declare it here when the
                        // property is non-built-in and undeclared across the imports closure.
                        WriteTools.declareAnnotationProperties(df, ont,
                                annotation.getAnnotationPropertiesInSignature(), changes);
                        mm.applyChanges(changes);
                        return Tools.json()
                                .put("added", !alreadyPresent)
                                .put("annotation", Tools.annotationJson(mm, annotation))
                                .put("already_present", alreadyPresent)
                                .result();
                    });
    }

    @McpTool(
            tool = BuiltInTool.REMOVE_ONTOLOGY_ANNOTATION,
            title = "Remove Ontology Annotation",
            description = "Remove an ontology-level annotation (same arguments as "
                    + "add_ontology_annotation).",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public CallToolResult removeOntologyAnnotation(OntologyAnnotationInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
                    return WriteTools.write(ctx, ex, "remove ontology annotation", mm -> {
                        OWLOntology ont = mm.getActiveOntology();
                        OWLDataFactory df = mm.getOWLDataFactory();
                        OWLAnnotation annotation = df.getOWLAnnotation(
                                Tools.annotationProperty(mm, Tools.optString(a, "property")),
                                Tools.annotationValue(mm, a),
                                Tools.annotationSet(mm, a, "annotations"));
                        if (!ont.getAnnotations().contains(annotation)) {
                            return Tools.error("Ontology annotation not present: " + render(mm, annotation));
                        }
                        mm.applyChange(new RemoveOntologyAnnotation(ont, annotation));
                        return Tools.json()
                                .put("removed", true)
                                .put("annotation", Tools.annotationJson(mm, annotation))
                                .result();
                    });
    }

    /**
     * If {@code newId} is already bound to a <em>different</em> ontology loaded in Protégé's shared
     * manager, return a friendly error message; otherwise {@code null}. This avoids the raw
     * {@code OWLOntologyRenameException} that {@link SetOntologyID} throws on such a collision.
     */
    static String idCollision(OWLModelManager mm, OWLOntology active, OWLOntologyID newId) {
        if (newId.isAnonymous()) {
            return null;
        }
        OWLOntologyManager om = mm.getOWLOntologyManager();
        if (om.contains(newId) && !active.equals(om.getOntology(newId))) {
            return "Ontology id " + label(newId) + " is already in use by another ontology loaded in "
                    + "Protégé (e.g. an import). Choose a different IRI/version.";
        }
        return null;
    }

    private static CallToolResult executeSetOntologyId(
            OWLModelManager mm,
            String ontologyIri,
            String versionIri,
            boolean updateEntityIris,
            boolean updateImports,
            String scope,
            boolean preview) {
        OWLOntology ont = mm.getActiveOntology();
        OWLOntologyID oldId = ont.getOntologyID();
        OWLOntologyID newId = versionIri != null
                ? new OWLOntologyID(IRI.create(ontologyIri), IRI.create(versionIri))
                : new OWLOntologyID(IRI.create(ontologyIri));
        String collision = idCollision(mm, ont, newId);
        if (collision != null) {
            return Tools.error(collision);
        }
        Set<OWLOntology> entityScope = RefactorTools.resolveScope(mm, scope);
        OntologyRefactorService.OntologyIdChangeResult plan =
                OntologyRefactorService.planChangeOntologyId(
                        mm.getOWLOntologyManager(),
                        mm.getOWLDataFactory(),
                        ont,
                        entityScope,
                        mm.getOntologies(),
                        newId,
                        updateEntityIris,
                        updateImports);
        if (preview) {
            List<Map<String, Object>> sample = new ArrayList<>();
            for (OntologyRefactorService.RenameMapping m : plan.entityRenameSamples()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("old_iri", m.oldIri());
                row.put("new_iri", m.newIri());
                sample.add(row);
            }
            return Tools.json()
                    .put("preview", true)
                    .put("old_ontology_iri", oldId.getOntologyIRI().isPresent()
                            ? oldId.getOntologyIRI().get().toString() : null)
                    .putIfNotNull("old_version_iri", oldId.getVersionIRI().isPresent()
                            ? oldId.getVersionIRI().get().toString() : null)
                    .put("ontology_iri", newId.getOntologyIRI().isPresent()
                            ? newId.getOntologyIRI().get().toString() : null)
                    .putIfNotNull("version_iri", newId.getVersionIRI().isPresent()
                            ? newId.getVersionIRI().get().toString() : null)
                    .put("entity_renames", plan.entityRenameCount())
                    .put("updated_imports", plan.updatedImportCount())
                    .put("changes", plan.changes().size())
                    .put("affected_ontologies", plan.affectedOntologies())
                    .put("entity_renames_sample", sample)
                    .put("note", "Nothing was changed. Re-run without 'preview' to apply.")
                    .result();
        }
        if (!plan.changes().isEmpty()) {
            mm.applyChanges(plan.changes());
        }
        Tools.Json json = Tools.json()
                .put("ontology_iri", newId.getOntologyIRI().isPresent()
                        ? newId.getOntologyIRI().get().toString() : null)
                .putIfNotNull("version_iri", newId.getVersionIRI().isPresent()
                        ? newId.getVersionIRI().get().toString() : null)
                .put("message", "Set ontology id to " + label(newId) + ".");
        if (updateEntityIris || updateImports) {
            json.put("entity_renames", plan.entityRenameCount())
                    .put("updated_imports", plan.updatedImportCount())
                    .put("changes", plan.changes().size())
                    .put("affected_ontologies", plan.affectedOntologies());
        }
        return json.result();
    }

    private static String label(OWLOntologyID id) {
        StringBuilder sb = new StringBuilder();
        sb.append(id.getOntologyIRI().isPresent() ? id.getOntologyIRI().get().toString() : "(anonymous)");
        if (id.getVersionIRI().isPresent()) {
            sb.append(" version ").append(id.getVersionIRI().get());
        }
        return sb.toString();
    }

    private static String render(OWLModelManager mm, OWLAnnotation annotation) {
        return mm.getRendering(annotation.getProperty()) + " = " + annotation.getValue();
    }

    /** Turtle/SPARQL PN_PREFIX (also a valid XML NCName): a letter first, no trailing dot, no colon. */
    private static final java.util.regex.Pattern PN_PREFIX = java.util.regex.Pattern.compile(
            "\\p{L}(?:[\\p{L}\\p{N}_.\\-\\u00B7]*[\\p{L}\\p{N}_\\-\\u00B7])?");

    /** Namespaces the reserved W3C prefixes may be bound to (any other binding corrupts the document). */
    private static final Map<String, String> RESERVED_PREFIXES = Map.of(
            "rdf:", "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
            "rdfs:", "http://www.w3.org/2000/01/rdf-schema#",
            "owl:", "http://www.w3.org/2002/07/owl#",
            "xsd:", "http://www.w3.org/2001/XMLSchema#",
            "xml:", "http://www.w3.org/XML/1998/namespace");

    /**
     * Why {@code name} (with its trailing colon) bound to {@code namespace} cannot be saved safely, or
     * {@code null} when it is acceptable: the name must be the empty default prefix or a valid PN_PREFIX,
     * the namespace an absolute IRI, and the reserved rdf/rdfs/owl/xsd/xml prefixes may not be rebound.
     */
    static String prefixBindingProblem(String name, String namespace) {
        String bare = name.endsWith(":") ? name.substring(0, name.length() - 1) : name;
        if (!bare.isEmpty() && !PN_PREFIX.matcher(bare).matches()) {
            return "'" + bare + "' is not a valid prefix name (use an NCName such as 'ex'; ':' is only "
                    + "allowed as the trailing separator).";
        }
        if (namespace == null || namespace.isBlank() || namespace.chars().anyMatch(Character::isWhitespace)) {
            return "namespace must be an absolute IRI without whitespace.";
        }
        try {
            if (new java.net.URI(namespace).getScheme() == null) {
                return "namespace '" + namespace + "' is not an absolute IRI.";
            }
        } catch (java.net.URISyntaxException e) {
            return "namespace '" + namespace + "' is not a valid IRI: " + e.getReason() + ".";
        }
        String reserved = RESERVED_PREFIXES.get(name);
        if (reserved != null && !reserved.equals(namespace)) {
            return "'" + name + "' is reserved and must stay bound to <" + reserved + ">.";
        }
        return null;
    }
}
