package io.github.hakjuoh.protege_mcp.tools;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReadToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.WorkspaceEditToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat;
import io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.history.HistoryManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.RemoveAxiom;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Mutating tools. Every change is applied via {@link OWLModelManager#applyChanges} so it flows
 * through Protégé's {@code HistoryManager} (the shared, GUI-visible undo stack) exactly like a
 * manual edit. Writes are gated by a live read-only switch and an optional write-confirmation
 * dialog; {@code applyChanges} may drop/merge changes (ChangeListMinimizer), so each tool
 * re-queries the resulting state to report what actually took effect.
 */
public final class WriteTools implements WorkspaceEditToolApi {

    private final ToolContext ctx;

    WriteTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    // ---- Live-Only Records ----

    record CreateEntityInput(
            @JsonProperty("entity_type")
            @Param(required = true,
                    description = "class | object_property | data_property | annotation_property | individual | datatype")
            String entityType,

            @Param(description = "Short name — the IRI local part when minting, and the default rdfs:label. Optional when a full 'iri' is given.")
            String name,

            @Param(description = "Full IRI to use (optional; overrides 'namespace').")
            String iri,

            @Param(description = "Namespace to mint the IRI in: IRI becomes namespace + name (optional).")
            String namespace,

            @Param(description = "rdfs:label text (default: 'name').")
            String label,

            @JsonProperty("label_lang")
            @Param(description = "Language tag for the rdfs:label, e.g. 'en-US' (default: none).")
            String labelLang,

            @JsonProperty("no_label")
            @Param(description = "Do not add any rdfs:label (default false).")
            Boolean noLabel) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CreateEntityOutput(
            @Param(required = true, description = "Created or resolved OWL entity descriptor.")
            ReadToolApi.EntityRefOutput created,

            @JsonProperty("already_existed")
            @Param(description = "True when the entity was already present in the imports closure.")
            Boolean alreadyExisted) {
    }

    record ApplyChangesInput(
            @Param(required = true, description = "Structured axiom add/remove operations to apply as one undoable transaction.")
            List<ChangeSetToolApi.StructuredAxiomOperationInput> operations,

            @Param(description = "Optional default target ontology IRI/version (must be loaded; defaults to active ontology).")
            String ontology,

            @Param(description = "If true, fail instead of minting a brand-new entity from an unrecognized reference (default false).")
            Boolean strict,

            @Param(description = "none (default) | report | rollback. With report or rollback, run the isolated policy/change-set gate before commit.")
            String verify,

            @JsonProperty("timeout_ms")
            @Param(description = "Time budget in ms for the isolated preflight gate (1-3600000; default 60000).")
            Integer timeoutMs) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ApplyChangesOutput(
            @Param(required = true, description = "Per-operation execution results.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> operations,

            @Param(required = true, jsonDepth = 4, description = "Aggregate batch summary (added, removed, no_ops, errors, single_undo, new_entities).")
            Map<String, Object> summary,

            @Param(jsonDepth = 4, description = "Isolated preflight verification outcome when verify=report or verify=rollback.")
            Map<String, Object> verify,

            @Param(description = "Optional advisory note.")
            String note) {
    }

    record GatherOntologiesInput(
            @JsonProperty("gather_dir")
            @Param(required = true, description = "Directory path to write the gathered ontology copies and catalog-v001.xml into.")
            String gatherDir,

            @Param(enumValues = {"imports_closure", "loaded"},
                    description = "Ontology scope to gather: 'imports_closure' (default) or 'loaded'.")
            String scope,

            @Param(enumValues = {"rdf_xml", "turtle", "owl_xml", "manchester", "functional", "obo",
                            "json_ld", "n_triples"},
                    description = "Optional explicit target serialization format for gathered files.")
            String format,

            @JsonProperty("write_catalog")
            @Param(description = "Write catalog-v001.xml inside gather_dir (default true).")
            Boolean writeCatalog,

            @JsonProperty("on_lossy")
            @Param(enumValues = {"warn", "fail"},
                    description = "How to handle a target format that cannot represent an ontology without loss (default warn; 'fail' refuses before writing).")
            String onLossy) {
    }

    record LossyFormatWarningOutput(
            @Param(description = "Target serialization format.")
            String format,
            @Param(description = "Recommended lossless format.")
            String recommendation,
            @Param(description = "Constructs that may lose fidelity in this format.")
            List<String> reasons) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OboIssueOutput(
            @Param(description = "OBO compatibility issue kind.")
            String kind,
            @JsonProperty("focus_iri")
            @Param(description = "Affected entity IRI.")
            String focusIri,
            @Param(description = "Human-readable detail.")
            String detail) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OboCompatibilityOutput(
            @Param(description = "True when ontology is OBO-compatible.")
            Boolean compatible,
            @Param(description = "Detected OBO compatibility issues.")
            List<OboIssueOutput> issues,
            @Param(description = "Issue counts grouped by kind.")
            Map<String, Integer> counts) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GatheredOntologyRowOutput(
            @Param(required = true, description = "Gathered ontology label or IRI.")
            String ontology,
            @Param(required = true, description = "Written file path.")
            String path,
            @Param(required = true, description = "OWL serialization format used.")
            String format,
            @JsonProperty("lossy_format_warning")
            @Param(description = "Lossy serialization warning if applicable.")
            LossyFormatWarningOutput lossyFormatWarning,
            @JsonProperty("obo_compatibility")
            @Param(description = "OBO compatibility report if applicable.")
            OboCompatibilityOutput oboCompatibility) {
    }

    record GatherSkippedImportOutput(
            @JsonProperty("import")
            @Param(required = true, description = "Import IRI skipped from catalog generation.")
            String importIri,
            @Param(required = true, description = "Reason the import could not be mapped.")
            String reason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GatherOntologiesOutput(
            @Param(required = true, description = "True when ontologies were gathered successfully.")
            boolean gathered,
            @JsonProperty("gather_dir")
            @Param(required = true, description = "Canonical destination directory path.")
            String gatherDir,
            @Param(required = true, description = "Evaluated ontology scope.")
            String scope,
            @JsonProperty("ontology_count")
            @Param(required = true, description = "Number of ontologies saved.")
            int ontologyCount,
            @Param(required = true, description = "Details for each gathered ontology copy.")
            List<GatheredOntologyRowOutput> saved,
            @Param(description = "Path to generated catalog-v001.xml when write_catalog=true.")
            String catalog,
            @JsonProperty("catalog_entry_count")
            @Param(description = "Number of URI mappings written to catalog-v001.xml.")
            Integer catalogEntryCount,
            @Param(description = "Import declarations skipped from catalog generation.")
            List<GatherSkippedImportOutput> skipped) {
    }

    private static List<Map<String, Object>> newEntitiesJson(
            OWLModelManager mm, Set<OWLEntity> minted) {
        if (minted == null || minted.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (OWLEntity e : minted) {
            out.add(Tools.entityJson(mm, e));
        }
        return out;
    }

    /** Whether {@code e} is already in the signature of the ontology or anything it imports. */
    private static boolean alreadyInClosure(OWLOntology ont, OWLEntity e) {
        for (OWLOntology o : ont.getImportsClosure()) {
            if (o.containsEntityInSignature(e)) {
                return true;
            }
        }
        return false;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new WriteTools(ctx));
    }

    @McpTool(
            tool = BuiltInTool.CREATE_ENTITY,
            title = "Create Entity",
            description = "Create a named entity of a given type: class, object_property, "
                    + "data_property, annotation_property, individual or datatype. Give a full "
                    + "'iri', or a 'namespace' to mint it in (IRI = namespace + name), else the "
                    + "IRI is minted from 'name'. An rdfs:label ('label' or 'name', tagged with "
                    + "'label_lang') is added unless 'no_label'.",
            readOnly = false,
            destructive = false,
            idempotent = false,
            openWorld = false)
    public CreateEntityOutput createEntity(CreateEntityInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
        String type = Tools.reqString(a, "entity_type");
        CallToolResult result = write(
                ctx,
                ex,
                "create_entity " + type + " " + summaryName(a),
                mm -> {
                    List<OWLOntologyChange> changes = new ArrayList<>();
                    OWLEntity e = createEntity(mm, type, a, changes);
                    boolean existed = alreadyInClosure(mm.getActiveOntology(), e);
                    mm.applyChanges(changes);
                    return Tools.json()
                            .put("created", Tools.entityJson(mm, e))
                            .putIfNotNull("already_existed", existed ? Boolean.TRUE : null)
                            .result();
                });
        return Tools.unwrap(result, CreateEntityOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.APPLY_CHANGES,
            title = "Apply Changes",
            description = "Apply a batch of axiom add/remove operations in ONE direct live call — "
                    + "the same 'operations' array as preview_change_set (each item: axiom_type + "
                    + "operands, optional op=add|remove, default add). The whole batch is one "
                    + "undoable transaction. Normally call preview_change_set, review its gate, "
                    + "then commit_change_set; use this direct tool only after explicit user "
                    + "approval of the bypass. verify=report runs the isolated gate but still "
                    + "commits; verify=rollback prevents a failing batch from reaching the live "
                    + "ontology (default none has no gate).",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public ApplyChangesOutput applyChanges(ApplyChangesInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        Map<String, Object> a = Tools.toArgMap(input);
        return Tools.unwrap(applyChangesResult(ctx, ex, a), ApplyChangesOutput.class);
    }

    private static CallToolResult applyChangesResult(ToolContext ctx, McpSyncServerExchange ex,
            Map<String, Object> a) {
        List<Map<String, Object>> operations = Tools.objList(a, "operations");
        if (operations.isEmpty()) {
            return Tools.error(
                    "Provide at least one operation in 'operations' "
                            + "(each: axiom_type + operands, optional op=add|remove).");
        }
        boolean strict = Tools.optBool(a, "strict", false);
        String defaultOnt = Tools.optString(a, "ontology");
        String verify = ApplyVerify.normalizeMode(Tools.optString(a, "verify"));
        String summary =
                "apply "
                        + operations.size()
                        + " change(s)"
                        + (ApplyVerify.MODE_NONE.equals(verify)
                                ? ""
                                : " (verify=" + verify + ")");
        if (ApplyVerify.MODE_NONE.equals(verify)) {
            return write(ctx, ex, summary,
                    mm -> BatchWriteService.applyBatch(mm, operations, strict, defaultOnt));
        }
        Integer requestedTimeout = ChangeSetTools.requestedTimeout(a);
        int timeout = requestedTimeout == null ? 60_000 : requestedTimeout;
        DirectAccessPolicy.requireCapability(ex, DirectAccessPolicy.PROJECT_READ);
        return ChangeSetApplyVerify.apply(
                ctx, ex, verify, timeout, summary, operations, strict, defaultOnt);
    }

    @Override
    public UndoChangeOutput undoChange(UndoChangeInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        CallToolResult result;
        if (Boolean.TRUE.equals(input.peek())) {
            result = ctx.access().compute(WriteTools::peekUndo);
        } else {
            result = write(
                    ctx,
                    ex,
                    "undo last change",
                    mm -> {
                        HistoryManager hm = mm.getHistoryManager();
                        if (!hm.canUndo()) {
                            return Tools.error("Nothing to undo.");
                        }
                        long before = totalAxioms(mm);
                        hm.undo();
                        long after = totalAxioms(mm);
                        boolean dirty =
                                mm.getDirtyOntologies().contains(mm.getActiveOntology());
                        return Tools.json()
                                .put("undone", true)
                                .put("message", "Undid the last change.")
                                .put("axioms_before", before)
                                .put("axioms_after", after)
                                .put("net_axiom_change", after - before)
                                .put("undo_depth", hm.getLoggedChanges().size())
                                .put("can_undo", hm.canUndo())
                                .put("can_redo", hm.canRedo())
                                .put("dirty", dirty)
                                .put(
                                        "dirty_note",
                                        "Protégé keeps the ontology marked dirty after Undo"
                                            + " until the next save, even when content"
                                            + " returns to its loaded fingerprint.")
                                .result();
                    });
        }
        return Tools.unwrap(result, UndoChangeOutput.class);
    }

    @Override
    public RedoChangeOutput redoChange(RedoChangeInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        CallToolResult result = write(
                ctx,
                ex,
                "redo last change",
                mm -> {
                    HistoryManager hm = mm.getHistoryManager();
                    if (!hm.canRedo()) {
                        return Tools.error("Nothing to redo.");
                    }
                    long before = totalAxioms(mm);
                    hm.redo();
                    long after = totalAxioms(mm);
                    return Tools.json()
                            .put("redone", true)
                            .put("message", "Redid the last undone change.")
                            .put("axioms_before", before)
                            .put("axioms_after", after)
                            .put("net_axiom_change", after - before)
                            .put("undo_depth", hm.getLoggedChanges().size())
                            .put("can_undo", hm.canUndo())
                            .put("can_redo", hm.canRedo())
                            .result();
                });
        return Tools.unwrap(result, RedoChangeOutput.class);
    }

    @Override
    public SaveOntologyOutput saveOntology(SaveOntologyInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        return Tools.unwrap(saveOntologyResult(ctx, ex, Tools.toArgMap(input)),
                SaveOntologyOutput.class);
    }

    private static CallToolResult saveOntologyResult(ToolContext ctx, McpSyncServerExchange ex,
            Map<String, Object> a) {
                    String ontologyIri = Tools.optString(a, "ontology_iri");
                    String configuredPath = Tools.optString(a, "path");
                    boolean all = Tools.optBool(a, "all", false);
                    boolean verifyRoundTrip = Tools.optBool(a, "verify_round_trip", false);
                    boolean atomic = Tools.optBool(a, "atomic", false);
                    boolean backup = Tools.optBool(a, "backup", false);
                    boolean policyBootstrap = Tools.optBool(a, "policy_bootstrap", false);
                    String formatRaw = Tools.optString(a, "format");
                    OntologySerializationFormat requestedFormat = null;
                    if (formatRaw != null) {
                        try {
                            requestedFormat = OntologySerializationFormat.parse(formatRaw);
                        } catch (IllegalArgumentException invalid) {
                            return Tools.error(invalid.getMessage());
                        }
                    }
                    String onLossy = normalizeOnLossy(Tools.optString(a, "on_lossy"));
                    if (onLossy == null) {
                        return Tools.error("'on_lossy' must be 'warn' (default) or 'fail'.");
                    }
                    if (all && (ontologyIri != null || configuredPath != null || requestedFormat != null)) {
                        return Tools.error(
                                "'all' saves every dirty ontology to its own existing document and"
                                    + " cannot be combined with 'ontology_iri', 'path', or 'format'.");
                    }
                    if (policyBootstrap && configuredPath == null) {
                        return Tools.error(
                                "'policy_bootstrap' requires an explicit 'path': it exists to"
                                    + " create a policy-referenced artifact (e.g. the"
                                    + " root_artifact) inside the invalid policy's project root.");
                    }
                    DirectAccessPolicy.Rules accessRules;
                    ProjectPolicy invalidDiscovered = null;
                    try {
                        accessRules = DirectAccessPolicy.resolve(ctx, ex);
                    } catch (ToolArgException refusal) {
                        // Older DirectAccessPolicy revisions reject a loaded-but-invalid discovered
                        // policy at resolve() time. Only the explicit bootstrap request shape may
                        // continue, and only after the invalid-policy cause is independently
                        // re-verified — any other refusal is never downgraded.
                        if (!policyBootstrap) throw refusal;
                        accessRules = null;
                        invalidDiscovered =
                                DirectAccessPolicy.verifiedInvalidDiscovery(ctx, ex, refusal);
                    }
                    final String path;
                    Map<String, Object> bootstrapNote = null;
                    // Argument-less / all=true targets authorized below; the write hop re-derives them and
                    // refuses any that were not (a switch of the active ontology or a newly dirty one while
                    // the confirmation dialog was open would otherwise write an unchecked path).
                    List<String> authorizedImplicit = null;
                    if (configuredPath != null) {
                        ProjectPolicy discovered =
                                accessRules != null ? accessRules.policy() : invalidDiscovered;
                        boolean invalidState =
                                discovered != null && discovered.loaded() && !discovered.valid();
                        if (policyBootstrap && invalidState) {
                            path =
                                    DirectAccessPolicy.bootstrapExplicitPath(
                                                    discovered, ex, configuredPath, true, "save")
                                            .toString();
                            bootstrapNote = bootstrapNote(discovered);
                        } else {
                            try {
                                path = accessRules.writePath(configuredPath).toString();
                            } catch (ToolArgException refusal) {
                                // Hint only on the invalid-policy refusal itself — never on a
                                // capability or containment refusal, which the bootstrap would not
                                // lift either.
                                if (!policyBootstrap
                                        && invalidState
                                        && refusal.getMessage() != null
                                        && refusal.getMessage()
                                                .startsWith(
                                                        "The effective project policy is"
                                                            + " invalid")) {
                                    throw new ToolArgException(
                                            refusal.getMessage()
                                                    + " To create a policy-referenced artifact"
                                                    + " (e.g. the root_artifact) at an explicit"
                                                    + " path inside the project root while the"
                                                    + " policy is still invalid, pass"
                                                    + " policy_bootstrap=true.");
                                }
                                throw refusal;
                            }
                            if (policyBootstrap) {
                                bootstrapNote = new LinkedHashMap<>();
                                bootstrapNote.put("used", false);
                                bootstrapNote.put(
                                        "reason",
                                        discovered != null && discovered.loaded()
                                                ? "the effective project policy is valid; normal "
                                                        + "authorization applied"
                                                : "no project policy is loaded; normal"
                                                      + " authorization applied");
                            }
                        }
                    } else {
                        // Argument-less saves and all=true write back to documents already open in
                        // Protégé: derived targets, not caller-selected paths. Authorize each one
                        // before confirmation or serialization.
                        List<String> targets = ctx.access().compute(
                                mm -> OntologySaveService.saveTargets(mm, all, ontologyIri));
                        for (String target : targets) {
                            accessRules.implicitPath(java.nio.file.Path.of(target), true);
                        }
                        authorizedImplicit = List.copyOf(targets);
                        path = null;
                    }
                    if (all) {
                        if (verifyRoundTrip || atomic || backup) {
                            return Tools.error(
                                    "Verified/atomic/backup save currently targets one "
                                            + "ontology; it cannot be combined with all=true.");
                        }
                        final List<String> authorizedAll = authorizedImplicit;
                        return write(
                                ctx,
                                ex,
                                "save all modified ontologies to disk",
                                mm -> {
                                    OntologySaveService.requireAuthorizedTargets(mm, true, authorizedAll);
                                    return saveAllDirty(mm);
                                },
                                SAVE_TIMEOUT_MS);
                    }
                    String targetDesc = ontologyIri != null
                            ? "ontology <" + ontologyIri + ">"
                            : "the active ontology";
                    String summary =
                            path != null
                                    ? "save " + targetDesc + " to " + path
                                    : "save " + targetDesc + " to disk";
                    if (verifyRoundTrip || atomic || backup) {
                        return OntologySaveService.verifiedSave(
                                ctx, ex, summary, path, atomic, backup, onLossy,
                                bootstrapNote, requestedFormat, authorizedImplicit, ontologyIri);
                    }
                    final String lossyMode = onLossy;
                    final Map<String, Object> bootstrapInfo = bootstrapNote;
                    final OntologySerializationFormat finalFormat = requestedFormat;
                    final List<String> authorizedPlain = authorizedImplicit;
                    return write(
                            ctx,
                            ex,
                            summary,
                            mm -> {
                                if (path == null) {
                                    OntologySaveService.requireAuthorizedTargets(
                                            mm, false, ontologyIri, authorizedPlain);
                                }
                                return OntologySaveService.saveOntology(
                                        mm, path, lossyMode, bootstrapInfo, finalFormat, ontologyIri);
                            },
                            SAVE_TIMEOUT_MS);
    }

    @McpTool(
            tool = BuiltInTool.GATHER_ONTOLOGIES,
            title = "Gather Ontologies",
            description = "Gather copies of the active ontology's imports closure (or all loaded "
                    + "ontologies via scope='loaded') into one directory with an offline "
                    + "catalog-v001.xml (write_catalog=true by default) without rebinding the live "
                    + "workspace's document IRIs.",
            readOnly = false,
            destructive = false,
            idempotent = true,
            openWorld = true)
    public GatherOntologiesOutput gatherOntologies(GatherOntologiesInput input) {
        McpSyncServerExchange ex = ToolRegistry.currentExchange();
        return Tools.unwrap(gatherOntologiesResult(ctx, ex, Tools.toArgMap(input)),
                GatherOntologiesOutput.class);
    }

    private static CallToolResult gatherOntologiesResult(ToolContext ctx, McpSyncServerExchange ex,
            Map<String, Object> a) {
                    String gatherDirRaw = Tools.reqString(a, "gather_dir");
                    String scopeRaw = Tools.optString(a, "scope");
                    WorkspaceScope gatherScope;
                    try {
                        gatherScope = WorkspaceScope.parse(scopeRaw, WorkspaceScope.IMPORTS_CLOSURE);
                    } catch (IllegalArgumentException invalid) {
                        return Tools.error(invalid.getMessage());
                    }
                    if (gatherScope == WorkspaceScope.ACTIVE) {
                        return Tools.error(
                                "'scope=active' is not valid for gather_ontologies; use 'imports_closure' (default) or 'loaded'.");
                    }
                    String formatRaw = Tools.optString(a, "format");
                    OntologySerializationFormat requestedFormat = null;
                    if (formatRaw != null) {
                        try {
                            requestedFormat = OntologySerializationFormat.parse(formatRaw);
                        } catch (IllegalArgumentException invalid) {
                            return Tools.error(invalid.getMessage());
                        }
                    }
                    boolean writeCatalog = Tools.optBool(a, "write_catalog", true);
                    String onLossy = normalizeOnLossy(Tools.optString(a, "on_lossy"));
                    if (onLossy == null) {
                        return Tools.error("'on_lossy' must be 'warn' (default) or 'fail'.");
                    }
                    DirectAccessPolicy.Rules accessRules = DirectAccessPolicy.resolve(ctx, ex);
                    java.nio.file.Path gatherDir = accessRules.writePath(gatherDirRaw);
                    final OntologySerializationFormat finalFormat = requestedFormat;
                    return write(
                            ctx,
                            ex,
                            "gather ontologies into " + gatherDir,
                            mm -> OntologySaveService.gatherOntologies(
                                    mm, gatherDir, gatherScope, finalFormat,
                                    writeCatalog, onLossy),
                            SAVE_TIMEOUT_MS);
    }

    // ------------------------------------------------------------------ shared helpers

    /**
     * Serializing a big ontology — worse, EVERY dirty ontology under all=true — can legitimately
     * outlive the default EDT wait, and a "timed out" report while the files keep being written is
     * a false failure. Same rationale (and value) as the document tools' merge/load bound.
     */
    private static final long SAVE_TIMEOUT_MS = 120_000L;

    /**
     * {@code on_lossy} values: warn (default, additive warning) or fail (refuse before writing).
     */
    static final String ON_LOSSY_WARN = OntologySaveService.ON_LOSSY_WARN;

    static final String ON_LOSSY_FAIL = OntologySaveService.ON_LOSSY_FAIL;

    static String normalizeOnLossy(String raw) {
        return OntologySaveService.normalizeOnLossy(raw);
    }

    private static List<String> saveTargets(OWLModelManager mm, boolean all) {
        return OntologySaveService.saveTargets(mm, all);
    }

    /** Apply the read-only + confirmation gates, then run {@code body} on the EDT. */
    static CallToolResult write(
            ToolContext ctx, String summary, Function<OWLModelManager, CallToolResult> body) {
        return write(ctx, null, summary, body);
    }

    static CallToolResult write(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String summary,
            Function<OWLModelManager, CallToolResult> body) {
        CallToolResult denied = checkWriteAllowed(ctx, exchange, summary);
        if (denied != null) {
            return denied;
        }
        return ctx.access().compute(body);
    }

    /** {@link #write(ToolContext, String, Function)} with an explicit EDT wait bound. */
    static CallToolResult write(
            ToolContext ctx,
            String summary,
            Function<OWLModelManager, CallToolResult> body,
            long boundMillis) {
        return write(ctx, null, summary, body, boundMillis);
    }

    static CallToolResult write(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String summary,
            Function<OWLModelManager, CallToolResult> body,
            long boundMillis) {
        CallToolResult denied = checkWriteAllowed(ctx, exchange, summary);
        if (denied != null) {
            return denied;
        }
        return ctx.access().compute(body, boundMillis);
    }

    static CallToolResult checkWriteAllowed(ToolContext ctx, String summary) {
        return WriteAccessPolicy.check(ctx, summary);
    }

    static CallToolResult checkWriteAllowed(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String summary) {
        return WriteAccessPolicy.check(ctx, exchange, summary);
    }

    /** The uniform read-only refusal every write gate returns. */
    static CallToolResult readOnlyDenied() {
        return WriteAccessPolicy.readOnlyDenied();
    }

    static void declareMinted(
            OWLDataFactory df,
            OWLOntology ont,
            Set<OWLEntity> minted,
            List<OWLOntologyChange> out) {
        EntityWriteService.declareMinted(df, ont, minted, out);
    }

    static String summaryName(Map<String, Object> arguments) {
        return EntityWriteService.summaryName(arguments);
    }

    static void declareUsedAnnotationProperties(
            OWLDataFactory df, OWLOntology ont, List<OWLOntologyChange> changes) {
        EntityWriteService.declareUsedAnnotationProperties(df, ont, changes);
    }

    static void declareAnnotationProperties(
            OWLDataFactory df,
            OWLOntology ont,
            Set<OWLAnnotationProperty> used,
            List<OWLOntologyChange> changes) {
        EntityWriteService.declareAnnotationProperties(df, ont, used, changes);
    }

    static void declareMintedFromChanges(
            OWLModelManager mm,
            OWLOntology ont,
            List<OWLOntologyChange> changes,
            OWLEntity exclude) {
        EntityWriteService.declareMintedFromChanges(mm, ont, changes, exclude);
    }

    private static CallToolResult applyAxiom(
            OWLModelManager mm, OWLOntology ont, OWLAxiom ax, boolean strict) {
        Set<OWLEntity> minted = PreviewTools.newEntities(ont.getImportsClosure(), ax);
        if (strict && !minted.isEmpty()) {
            return mintError(mm, minted);
        }
        // An already-asserted axiom adds nothing (OWLAPI does not broadcast a no-op), so no undo entry is
        // recorded for it; say so instead of reporting it like a real add.
        boolean wasPresent = ont.containsAxiom(ax);
        List<OWLOntologyChange> changes = new ArrayList<>();
        changes.add(new AddAxiom(ont, ax));
        declareMinted(mm.getOWLDataFactory(), ont, minted, changes);
        declareUsedAnnotationProperties(mm.getOWLDataFactory(), ont, changes);
        mm.applyChanges(
                changes); // axiom + any declarations for side-effect entities, one undo unit
        return applied(mm, ont, ax, minted, wasPresent);
    }

    private static CallToolResult applied(
            OWLModelManager mm, OWLOntology ont, OWLAxiom ax, Set<OWLEntity> minted) {
        return applied(mm, ont, ax, minted, false);
    }

    private static CallToolResult applied(
            OWLModelManager mm,
            OWLOntology ont,
            OWLAxiom ax,
            Set<OWLEntity> minted,
            boolean wasPresent) {
        boolean present = ont.containsAxiom(ax);
        Tools.Json json =
                Tools.json().put("applied", present).put("axiom", Tools.axiomJson(mm, ax));
        if (minted != null && !minted.isEmpty()) {
            List<Map<String, Object>> ne = new ArrayList<>();
            for (OWLEntity e : minted) {
                ne.add(Tools.entityJson(mm, e));
            }
            json.put("new_entities", ne);
        }
        if (wasPresent) {
            json.put("already_present", true);
        }
        return json.putIfNotNull(
                        "note",
                        !present
                                ? "No effect — already present or minimized away."
                                : wasPresent
                                        ? "Already present — nothing new was added, so this call has no "
                                                + "undo entry (undo_change would revert an earlier edit)."
                                        : null)
                .result();
    }

    private static CallToolResult mintError(OWLModelManager mm, Set<OWLEntity> minted) {
        return Tools.error(
                "Refusing to apply (strict): the reference(s) "
                        + EntityRendering.renderMinted(mm, minted)
                        + " are not declared anywhere in the imports closure and would be created"
                        + " as new, empty entities — likely a typo'd IRI/name. Fix the reference,"
                        + " create the entity first, or set strict=false to allow minting.");
    }

    private static long totalAxioms(OWLModelManager mm) {
        return BatchWriteService.totalAxioms(mm);
    }

    private static CallToolResult applyBatch(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict) {
        return BatchWriteService.applyBatch(mm, operations, strict);
    }

    static Map<String, Object> applyBatchData(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict) {
        return BatchWriteService.applyBatchData(mm, operations, strict);
    }

    static Map<String, Object> simulateBatchData(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict) {
        return BatchWriteService.simulateBatchData(mm, operations, strict);
    }

    static Map<String, Object> simulateBatchData(
            OWLModelManager mm, List<Map<String, Object>> operations, boolean strict,
            String defaultOntologyRef) {
        return BatchWriteService.simulateBatchData(mm, operations, strict, defaultOntologyRef);
    }

    private static Set<OWLEntity> newEntitiesAfterSimulatedAdds(
            Set<OWLOntology> closure, Set<OWLAxiom> simulatedAdds, OWLAxiom axiom) {
        return BatchWriteService.newEntitiesAfterSimulatedAdds(closure, simulatedAdds, axiom);
    }

    private static Set<OWLEntity> newEntitiesIntroducedByAxioms(
            Set<OWLOntology> closure, Set<OWLAxiom> axioms) {
        return BatchWriteService.newEntitiesIntroducedByAxioms(closure, axioms);
    }

    private static CallToolResult saveOntology(OWLModelManager mm, String path) {
        return OntologySaveService.saveOntology(mm, path);
    }

    private static Map<String, Object> bootstrapNote(ProjectPolicy discovered) {
        return OntologySaveService.bootstrapNote(discovered);
    }

    private static CallToolResult saveOntology(
            OWLModelManager mm,
            String path,
            String onLossy,
            Map<String, Object> bootstrapInfo) {
        return saveOntology(mm, path, onLossy, bootstrapInfo, null);
    }

    private static CallToolResult saveOntology(
            OWLModelManager mm,
            String path,
            String onLossy,
            Map<String, Object> bootstrapInfo,
            OntologySerializationFormat requestedFormat) {
        return OntologySaveService.saveOntology(
                mm, path, onLossy, bootstrapInfo, requestedFormat);
    }

    private static CallToolResult verifiedSave(
            ToolContext ctx,
            String summary,
            String path,
            boolean atomic,
            boolean backup,
            String onLossy,
            Map<String, Object> bootstrapInfo) {
        return verifiedSave(
                ctx, null, summary, path, atomic, backup, onLossy, bootstrapInfo, null);
    }

    private static CallToolResult verifiedSave(
            ToolContext ctx,
            io.modelcontextprotocol.server.McpSyncServerExchange exchange,
            String summary,
            String path,
            boolean atomic,
            boolean backup,
            String onLossy,
            Map<String, Object> bootstrapInfo,
            OntologySerializationFormat requestedFormat) {
        return OntologySaveService.verifiedSave(
                ctx, exchange, summary, path, atomic, backup, onLossy,
                bootstrapInfo, requestedFormat);
    }

    /** How many of a transaction's changes {@link #peekUndo} renders. */
    private static final int UNDO_PEEK_SAMPLE_LIMIT = 20;

    /**
     * Read-only view of the next-undo transaction: Protégé's {@code HistoryManager} keeps the undo
     * stack as forward change lists ({@code getLoggedChanges()}, oldest first), so the LAST entry
     * is what {@code undo()} would revert — adds get removed, removes re-added. The redo stack has
     * no public accessor, so redo stays a boolean.
     */
    static CallToolResult peekUndo(OWLModelManager mm) {
        HistoryManager hm = mm.getHistoryManager();
        List<List<OWLOntologyChange>> logged = hm.getLoggedChanges();
        Tools.Json json =
                Tools.json()
                        .put("peek", true)
                        .put("can_undo", hm.canUndo())
                        .put("can_redo", hm.canRedo())
                        .put("undo_depth", logged.size());
        if (logged.isEmpty()) {
            return json.put("note", "The undo stack is empty — nothing to undo.").result();
        }
        List<OWLOntologyChange> next = logged.get(logged.size() - 1);
        Map<String, Object> nextUndo = new LinkedHashMap<>();
        nextUndo.put("changes", next.size());
        List<Map<String, Object>> sample = new ArrayList<>();
        int other = 0;
        for (OWLOntologyChange c : next) {
            if (!c.isAxiomChange()) {
                // Import, ontology-annotation and ontology-id changes are counted, not rendered.
                other++;
                continue;
            }
            if (sample.size() >= UNDO_PEEK_SAMPLE_LIMIT) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("op", c.isAddAxiom() ? "add" : "remove");
            row.put("axiom", Tools.axiomJson(mm, c.getAxiom()));
            sample.add(row);
        }
        nextUndo.put("sample", sample);
        if (other > 0) {
            nextUndo.put("non_axiom_changes", other);
        }
        return json.put("next_undo", nextUndo)
                .put(
                        "note",
                        "Nothing was undone. 'next_undo' is the transaction undo_change would"
                            + " revert — each listed 'add' would be removed and each 'remove'"
                            + " re-added.")
                .result();
    }

    private static CallToolResult saveAllDirty(OWLModelManager mm) {
        return OntologySaveService.saveAllDirty(mm);
    }

    private static boolean isFileDocument(IRI iri) {
        return OntologySaveService.isFileDocument(iri);
    }

    static OWLDocumentFormat formatForPath(String path, OWLDocumentFormat current) {
        return OntologySaveService.formatForPath(path, current);
    }

    static OWLEntity createEntity(
            OWLModelManager mm,
            String type,
            Map<String, Object> arguments,
            List<OWLOntologyChange> changes) {
        return EntityWriteService.createEntity(mm, type, arguments, changes);
    }

    static OWLEntity createEntity(
            OWLModelManager mm,
            String type,
            Map<String, Object> arguments,
            List<OWLOntologyChange> changes,
            boolean preview) {
        return EntityWriteService.createEntity(mm, type, arguments, changes, preview);
    }

    private static boolean isLabelChangeFor(OWLOntologyChange change, OWLEntity entity) {
        return EntityWriteService.isLabelChangeFor(change, entity);
    }

    private static OWLLiteral label(OWLDataFactory df, String text, String lang) {
        return EntityWriteService.label(df, text, lang);
    }

    private static String joinNamespace(String namespace, String name) {
        return EntityWriteService.joinNamespace(namespace, name);
    }

    public static String localName(String iri) {
        return EntityWriteService.localName(iri);
    }

    private static OWLEntity entityAtIri(OWLDataFactory df, String type, IRI iri) {
        return EntityWriteService.entityAtIri(df, type, iri);
    }
}
