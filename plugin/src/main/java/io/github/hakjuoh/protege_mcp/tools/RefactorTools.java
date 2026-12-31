package io.github.hakjuoh.protege_mcp.tools;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.AxiomSummaryOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.BaseRevisionOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.ChangeOperationOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.ChangeSummaryOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords.PreflightOutput;
import io.github.hakjuoh.protege_mcp.contracts.api.OntologyRefactorToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Unified entity, axiom, and ontology refactoring tools ({@code rename_entity},
 * {@code rename_entities}, {@code delete_entity}, {@code refactor_axioms},
 * {@code normalize_annotations}, {@code transfer_axioms}, and {@code merge_ontologies}). All
 * mutations flow through {@link OWLModelManager#applyChanges} so they are GUI-visible and join
 * the shared undo stack.
 */
public final class RefactorTools implements OntologyRefactorToolApi {

    /** Axioms rendered in a preview sample before the list is truncated to a count. */
    static final int PREVIEW_SAMPLE_LIMIT = RefactorToolSupport.PREVIEW_SAMPLE_LIMIT;

    static final ChangeSetRecipe REFACTOR_AXIOMS_RECIPE = RefactorAxiomMaintenanceTools::planRefactorAxioms;
    static final ChangeSetRecipe NORMALIZE_ANNOTATIONS_RECIPE =
            RefactorAxiomMaintenanceTools::planNormalizeAnnotations;
    static final ChangeSetRecipe TRANSFER_AXIOMS_RECIPE = RefactorTransferMergeTools::planTransferAxioms;

    static final ChangeSetRecipe RENAME_ENTITY_RECIPE = ChangeSetRecipe.of(
            (mm, replay) -> RefactorRenameDeleteTools.planRename(
                    mm,
                    Tools.reqString(replay, "entity"),
                    Tools.reqString(replay, "new_iri"),
                    Tools.optString(replay, "scope")));

    static final ChangeSetRecipe RENAME_ENTITIES_RECIPE = ChangeSetRecipe.of(
            RefactorRenameDeleteTools::planRenameEntities);

    static final ChangeSetRecipe DELETE_ENTITY_RECIPE = ChangeSetRecipe.of(
            (mm, replay) -> RefactorRenameDeleteTools.planDelete(
                    mm,
                    Tools.reqString(replay, "entity"),
                    Tools.optString(replay, "entity_type"),
                    Tools.optString(replay, "scope")));

    private final ToolContext ctx;

    RefactorTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new RefactorTools(ctx));
    }

    @Override
    public RenameEntitiesOutput renameEntities(RenameEntitiesInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
        CallToolResult result;
        if (Boolean.TRUE.equals(input.preview())) {
            result = RefactorRenameDeleteTools.previewRenameEntities(ctx, a);
        } else {
            String mode = RefactorRenameDeleteTools.normalizeRenameMode(a);
            String scope = RefactorToolSupport.normalizeScope(input.scope());
            result = WriteTools.write(ctx, ToolRegistry.currentExchange(),
                    "rename_entities (" + mode + ", scope=" + scope + ")",
                    mm -> RefactorRenameDeleteTools.applyRenameEntities(mm, a));
        }
        return Tools.unwrap(result, RenameEntitiesOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.DELETE_ENTITY,
            title = "Delete Entity",
            description = "Delete an entity from the active ontology (or across the imports closure "
                    + "/ all loaded ontologies via 'scope'): removes its declaration and every "
                    + "axiom that references it. If the IRI is punned across several entity types, "
                    + "filter with 'entity_type'.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public CallToolResult deleteEntity(DeleteEntityInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
        String entityRef = Tools.reqString(a, "entity");
        String entityType = Tools.optString(a, "entity_type");
        String scope = RefactorToolSupport.normalizeScope(Tools.optString(a, "scope"));
        if (Boolean.TRUE.equals(input.preview())) {
            return RefactorRenameDeleteTools.previewDelete(ctx, a, entityRef, entityType, scope);
        }
        return WriteTools.write(ctx, ToolRegistry.currentExchange(), "delete entity " + entityRef
                + (entityType != null ? " (" + entityType + ")" : "")
                + ("active".equals(scope) ? "" : " (scope=" + scope + ")"),
                mm -> RefactorRenameDeleteTools.deleteEntity(mm, entityRef, entityType, scope, false));
    }

    @McpTool(
            tool = BuiltInTool.REFACTOR_AXIOMS,
            title = "Refactor Axioms",
            description = "Apply deterministic OWL axiom refactorings across the active ontology, "
                    + "imports closure, or all loaded ontologies: "
                    + "convert_pun_assertions_to_annotations, coerce_data_property_values, "
                    + "split_subclass_axioms, amalgamate_subclass_axioms, split_disjoint_classes, "
                    + "amalgamate_disjoint_classes, convert_min1_to_some, convert_to_primitive, "
                    + "convert_to_defined, add_covering_axiom, or remove_disjoint_axioms. Pass "
                    + "preview=true to inspect the exact delta and committable ChangeSet without mutating.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public RefactorAxiomsOutput refactorAxioms(RefactorAxiomsInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
        String opRaw = input.operation().wireName();
        String scope = RefactorToolSupport.normalizeScope(input.scope());
        CallToolResult result;
        if (Boolean.TRUE.equals(input.preview())) {
            result = RefactorAxiomMaintenanceTools.previewRefactorAxioms(ctx, a, opRaw, scope);
        } else {
            result = WriteTools.write(ctx, ToolRegistry.currentExchange(),
                    "refactor_axioms " + opRaw + " (scope=" + scope + ")",
                    mm -> RefactorAxiomMaintenanceTools.applyRefactorAxioms(mm, a, opRaw, scope));
        }
        return Tools.unwrap(result, RefactorAxiomsOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.NORMALIZE_ANNOTATIONS,
            title = "Normalize annotations",
            description = "Deterministically normalize annotation assertion axioms in bulk across "
                    + "the active ontology, imports closure, or all loaded ontologies: trim or "
                    + "collapse literal whitespace, standardize or strip BCP-47 language tags, "
                    + "and migrate annotations from one property to another while preserving axiom "
                    + "annotations. Pass preview=true to inspect the exact delta and committable "
                    + "ChangeSet without mutating.",
            readOnly = false,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public NormalizeAnnotationsOutput normalizeAnnotations(NormalizeAnnotationsInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
        String scope = RefactorToolSupport.normalizeScope(input.scope());
        CallToolResult result;
        if (Boolean.TRUE.equals(input.preview())) {
            result = RefactorAxiomMaintenanceTools.previewNormalizeAnnotations(ctx, a, scope);
        } else {
            result = WriteTools.write(ctx, ToolRegistry.currentExchange(),
                    "normalize_annotations (scope=" + scope + ")",
                    mm -> RefactorAxiomMaintenanceTools.applyNormalizeAnnotations(mm, a, scope));
        }
        return Tools.unwrap(result, NormalizeAnnotationsOutput.class);
    }

    @Override
    public TransferAxiomsOutput transferAxioms(TransferAxiomsInput input) {
        Map<String, Object> a = Tools.toArgMap(input);
        String actionRaw = Tools.reqString(a, "action");
        OntologyRefactorService.TransferAction action =
                RefactorTransferMergeTools.parseTransferAction(actionRaw);
        String targetRef = Tools.optString(a, "target_ontology");
        String newOntIri = Tools.optString(a, "new_ontology_iri");
        String newVerIri = Tools.optString(a, "new_version_iri");
        boolean keepActive = Boolean.TRUE.equals(input.keepActive());
        RefactorTransferMergeTools.validateTransferTargets(action, targetRef, newOntIri, newVerIri);

        CallToolResult result;
        if (Boolean.TRUE.equals(input.preview())) {
            if (newOntIri != null) {
                result = ctx.access().compute(mm -> RefactorTransferMergeTools.previewTransferToNew(
                        mm, a, action, newOntIri, newVerIri));
            } else {
                result = RefactorTransferMergeTools.previewTransferAxioms(ctx, a, action);
            }
        } else {
            WriteAccessPolicy.requireAllowed(ctx, ToolRegistry.currentExchange(),
                    "transfer_axioms " + actionRaw);
            result = ctx.access().compute(mm -> RefactorTransferMergeTools.applyTransferAxioms(
                    ctx, mm, a, action, targetRef, newOntIri, newVerIri, keepActive));
        }
        return Tools.unwrap(result, TransferAxiomsOutput.class);
    }

    @McpTool(
            tool = BuiltInTool.MERGE_ONTOLOGIES,
            title = "Merge Ontologies",
            description = "Merge multiple already-loaded workspace ontologies into an existing "
                    + "target ontology or a newly created ontology in a single undoable step "
                    + "(copying axioms, optional ontology annotations, and external imports while "
                    + "optionally removing redundant imports pointing to merged sources). Pass "
                    + "preview=true for a read-only dry-run.",
            readOnly = false,
            destructive = true,
            idempotent = false,
            openWorld = false)
    public MergeOntologiesOutput mergeOntologies(MergeOntologiesInput input) {
        List<String> sourceRefs = input.sourceOntologies() == null ? List.of() : input.sourceOntologies();
        if (sourceRefs.isEmpty()) {
            throw new ToolArgException("Provide at least one ontology in 'source_ontologies'.");
        }
        String targetRef = input.targetOntology();
        String newOntIri = input.newOntologyIri();
        String newVerIri = input.newVersionIri();
        boolean keepActive = Boolean.TRUE.equals(input.keepActive());
        boolean copyAnnotations = input.copyOntologyAnnotations() == null || input.copyOntologyAnnotations();
        boolean copyImports = input.copyImports() == null || input.copyImports();
        boolean removeMergedImports = input.removeMergedImports() == null || input.removeMergedImports();
        boolean preview = Boolean.TRUE.equals(input.preview());
        RefactorTransferMergeTools.validateMergeTargets(targetRef, newOntIri, newVerIri);

        CallToolResult result;
        if (preview) {
            result = ctx.access().compute(mm -> RefactorTransferMergeTools.executeMerge(
                    mm, sourceRefs, targetRef, newOntIri, newVerIri, keepActive,
                    copyAnnotations, copyImports, removeMergedImports, true));
        } else {
            WriteAccessPolicy.requireAllowed(ctx, ToolRegistry.currentExchange(), "merge_ontologies");
            result = ctx.access().compute(mm -> RefactorTransferMergeTools.executeMerge(
                    mm, sourceRefs, targetRef, newOntIri, newVerIri, keepActive,
                    copyAnnotations, copyImports, removeMergedImports, false));
        }
        return Tools.unwrap(result, MergeOntologiesOutput.class);
    }

    // ---- Live-Only Typed Input & Output Records ----

    public record DeleteEntityInput(
            @Param(required = true, description = "Entity to delete: an IRI or display name.")
            String entity,
            @JsonProperty("entity_type")
            @Param(description = "Optional: class | object_property | data_property | annotation_property | individual | datatype (narrows a punned IRI).")
            String entityType,
            @Param(description = "Dry-run: report what would be removed without applying anything (works in read-only mode). Default false.")
            Boolean preview,
            @Param(enumValues = {"active", "imports_closure", "loaded"},
                    description = "Which ontologies to delete from: active (default), imports_closure, or loaded.")
            String scope) {
    }

    public record RefactorAxiomsInput(
            @Param(required = true, minLength = 1, maxLength = 64,
                    description = "Deterministic axiom refactoring operation to apply.")
            OntologyRefactorService.AxiomRefactorOperation operation,
            @Param(minLength = 1, maxLength = 64, enumValues = {"active", "imports_closure", "loaded"},
                    description = "Which ontologies to refactor: active (default), imports_closure, or loaded.")
            String scope,
            @Param(maxItems = 500,
                    description = "Target entity IRIs/names. Required for convert_to_primitive, "
                            + "convert_to_defined, and add_covering_axiom; for remove_disjoint_axioms, "
                            + "pass parent class(es) to remove local subclass disjoints or omit to remove "
                            + "all disjoint axioms; optional filter for all other operations.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> entities,
            @Param(description = "Dry-run: compute the change plan and isolated preflight gate without mutating (works in read-only mode). Default false.")
            Boolean preview,
            @JsonProperty("include_impact")
            @Param(minLength = 1, maxLength = 64, enumValues = {"none", "asserted"},
                    description = "When preview=true: include asserted per-operation impact detail (default asserted).")
            String includeImpact,
            @Param(maxItems = 64,
                    description = "When preview=true without policy_path: optional preflight QC stages.")
            @Items(minLength = 1, maxLength = 64)
            List<String> gates,
            @JsonProperty("timeout_ms")
            @Param(min = 1, max = 3_600_000,
                    description = "When preview=true: preflight QC budget in milliseconds.")
            Integer timeoutMs,
            @JsonProperty("ttl_seconds")
            @Param(min = 1, max = 3600,
                    description = "When preview=true: ChangeSet cache TTL in seconds (default 900).")
            Integer ttlSeconds,
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "When preview=true: optional project policy path for preflight gating.")
            String policyPath) {
    }

    public record NormalizeAnnotationsInput(
            @Param(minLength = 1, maxLength = 64, enumValues = {"active", "imports_closure", "loaded"},
                    description = "Which ontologies to normalize: active (default), imports_closure, or loaded.")
            String scope,
            @Param(maxItems = 128,
                    description = "Optional annotation property IRIs/names to normalize (defaults to all annotation properties).")
            @Items(minLength = 1, maxLength = 2048)
            List<String> properties,
            @Param(maxItems = 500,
                    description = "Optional entity IRIs/names to restrict normalization to (defaults to all entities in scope).")
            @Items(minLength = 1, maxLength = 2048)
            List<String> entities,
            @JsonProperty("lang_filter")
            @Param(minLength = 0, maxLength = 64,
                    description = "Optional literal language filter: BCP-47 tag (e.g. 'en') or 'none'/empty for untagged literals.")
            String langFilter,
            @JsonProperty("trim_whitespace")
            @Param(description = "Trim leading and trailing whitespace on text annotation literals (default false).")
            Boolean trimWhitespace,
            @JsonProperty("collapse_whitespace")
            @Param(description = "Trim and collapse internal whitespace runs to single spaces on text literals (default false).")
            Boolean collapseWhitespace,
            @JsonProperty("set_lang")
            @Param(minLength = 1, maxLength = 64,
                    description = "Standardize text annotation literals to this BCP-47 language tag (e.g. 'en').")
            String setLang,
            @JsonProperty("overwrite_lang")
            @Param(description = "When set_lang is provided, overwrite differing existing language tags instead of only tagging untagged literals (default false).")
            Boolean overwriteLang,
            @JsonProperty("strip_lang")
            @Param(description = "Remove language tags from text annotation literals, converting them to plain strings (default false).")
            Boolean stripLang,
            @JsonProperty("from_property")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Source annotation property IRI/name to migrate from (requires to_property).")
            String fromProperty,
            @JsonProperty("to_property")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Target annotation property IRI/name to migrate to (requires from_property).")
            String toProperty,
            @Param(description = "Dry-run: compute the change plan and isolated preflight gate without mutating (works in read-only mode). Default false.")
            Boolean preview,
            @JsonProperty("include_impact")
            @Param(minLength = 1, maxLength = 64, enumValues = {"none", "asserted"},
                    description = "When preview=true: include asserted per-operation impact detail (default asserted).")
            String includeImpact,
            @Param(maxItems = 64,
                    description = "When preview=true without policy_path: optional preflight QC stages.")
            @Items(minLength = 1, maxLength = 64)
            List<String> gates,
            @JsonProperty("timeout_ms")
            @Param(min = 1, max = 3_600_000,
                    description = "When preview=true: preflight QC budget in milliseconds.")
            Integer timeoutMs,
            @JsonProperty("ttl_seconds")
            @Param(min = 1, max = 3600,
                    description = "When preview=true: ChangeSet cache TTL in seconds (default 900).")
            Integer ttlSeconds,
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "When preview=true: optional project policy path for preflight gating.")
            String policyPath) {
    }

    public record MergeOntologiesInput(
            @JsonProperty("source_ontologies")
            @Param(required = true, maxItems = 64,
                    description = "Loaded source ontology IRIs or versions to merge into the target ontology.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> sourceOntologies,
            @JsonProperty("target_ontology")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Existing loaded target ontology IRI/version to merge into.")
            String targetOntology,
            @JsonProperty("new_ontology_iri")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Create a new loaded ontology with this IRI and merge sources into it.")
            String newOntologyIri,
            @JsonProperty("new_version_iri")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional version IRI when creating a new target ontology.")
            String newVersionIri,
            @JsonProperty("keep_active")
            @Param(description = "When creating a new target ontology, keep the previous active ontology selected (default false).")
            Boolean keepActive,
            @JsonProperty("copy_ontology_annotations")
            @Param(description = "Copy ontology header annotations from sources (default true).")
            Boolean copyOntologyAnnotations,
            @JsonProperty("copy_imports")
            @Param(description = "Copy non-merged owl:imports declarations from sources (default true).")
            Boolean copyImports,
            @JsonProperty("remove_merged_imports")
            @Param(description = "Remove owl:imports declarations on the target that point to merged source IRIs (default true).")
            Boolean removeMergedImports,
            @Param(description = "Dry-run: report merge counts and samples without mutating (works in read-only mode). Default false.")
            Boolean preview) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RefactorAxiomsOutput(
            @Param(description = "True when evaluated as a non-mutating preview.")
            Boolean preview,
            @Param(minLength = 1, maxLength = 64, description = "Axiom refactoring operation applied.")
            String operation,
            @Param(minLength = 1, maxLength = 64, description = "Ontology scope processed.")
            String scope,
            @Param(min = 0, max = 10_000_000, description = "Total OWL changes produced.")
            Integer changes,
            @JsonProperty("axioms_removed")
            @Param(min = 0, max = 10_000_000, description = "Count of axioms removed.")
            Integer axiomsRemoved,
            @JsonProperty("axioms_added")
            @Param(min = 0, max = 10_000_000, description = "Count of axioms added.")
            Integer axiomsAdded,
            @JsonProperty("affected_ontologies")
            @Param(maxItems = 256, description = "Ontologies modified or impacted.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> affectedOntologies,
            @Param(maxItems = 256, description = "Non-fatal refactoring warnings.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> warnings,
            @JsonProperty("removed_axioms_sample")
            @Param(maxItems = 100, description = "Sample removed axioms.")
            List<AxiomSummaryOutput> removedAxiomsSample,
            @JsonProperty("added_axioms_sample")
            @Param(maxItems = 100, description = "Sample added axioms.")
            List<AxiomSummaryOutput> addedAxiomsSample,
            @Param(minLength = 0, maxLength = 4096, description = "Informational note.")
            String note,
            @JsonProperty("change_set_id")
            @Param(minLength = 1, maxLength = 128, description = "Staged ChangeSet identifier when preview=true.")
            String changeSetId,
            @JsonProperty("base_revision")
            @Param(description = "Workspace base revision captured at preview time.")
            BaseRevisionOutput baseRevision,
            @JsonProperty("normalized_changes")
            @Param(min = 0, max = 10_000_000, description = "Normalized change count in the staged ChangeSet.")
            Integer normalizedChanges,
            @JsonProperty("include_impact")
            @Param(minLength = 1, maxLength = 64, description = "Impact mode used during preview.")
            String includeImpact,
            @Param(maxItems = 100_000, description = "Detailed ChangeSet operations.")
            List<ChangeOperationOutput> operations,
            @Param(description = "Aggregated ChangeSet summary counts.")
            ChangeSummaryOutput summary,
            @Param(nullable = true, description = "Isolated preflight QC gate report.")
            PreflightOutput preflight,
            @JsonProperty("committable_reasons")
            @Param(maxItems = 1000, description = "Reasons explaining why the ChangeSet can or cannot be committed.")
            @Items(minLength = 0, maxLength = 1024)
            List<String> committableReasons,
            @JsonProperty("expires_at")
            @Param(minLength = 1, maxLength = 128, description = "ISO-8601 expiration timestamp of the staged ChangeSet.")
            String expiresAt,
            @Param(description = "True when the staged ChangeSet is eligible for commit_change_set.")
            Boolean committable,
            @JsonProperty("requires_inconsistency_confirmation")
            @Param(description = "True when committing requires explicit inconsistency confirmation.")
            Boolean requiresInconsistencyConfirmation,
            @JsonProperty("satisfiability_checked")
            @Param(description = "True when class satisfiability was checked during preflight.")
            Boolean satisfiabilityChecked,
            @JsonProperty("satisfiability_note")
            @Param(minLength = 0, maxLength = 4096, description = "Note explaining satisfiability check status.")
            String satisfiabilityNote,
            @JsonProperty("policy_loaded")
            @Param(description = "True when a project policy governed preflight.")
            Boolean policyLoaded,
            @JsonProperty("policy_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "SHA-256 digest of the active project policy.")
            String policyDigest,
            @JsonProperty("preflight_contract_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Digest of the preflight contract.")
            String preflightContractDigest,
            @JsonProperty("snapshot_consistent")
            @Param(description = "True when the isolated preview snapshot was logically consistent.")
            Boolean snapshotConsistent,
            @JsonProperty("live_mutated")
            @Param(description = "True if live state was mutated (false on preview).")
            Boolean liveMutated,
            @JsonProperty("rebased_from")
            @Param(minLength = 1, maxLength = 128, description = "Prior ChangeSet id if rebased.")
            String rebasedFrom,
            @JsonProperty("resolution_verified")
            @Param(description = "True when all entity references resolved deterministically.")
            Boolean resolutionVerified) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NormalizeAnnotationsOutput(
            @Param(description = "True when evaluated as a non-mutating preview.")
            Boolean preview,
            @Param(minLength = 1, maxLength = 64, description = "Ontology scope processed.")
            String scope,
            @JsonProperty("normalized_axioms")
            @Param(min = 0, max = 10_000_000, description = "Count of annotation axioms normalized.")
            Integer normalizedAxioms,
            @Param(min = 0, max = 10_000_000, description = "Total OWL changes produced.")
            Integer changes,
            @JsonProperty("axioms_removed")
            @Param(min = 0, max = 10_000_000, description = "Count of axioms removed.")
            Integer axiomsRemoved,
            @JsonProperty("axioms_added")
            @Param(min = 0, max = 10_000_000, description = "Count of axioms added.")
            Integer axiomsAdded,
            @JsonProperty("affected_ontologies")
            @Param(maxItems = 256, description = "Ontologies modified or impacted.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> affectedOntologies,
            @Param(maxItems = 256, description = "Non-fatal normalization warnings.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> warnings,
            @JsonProperty("removed_axioms_sample")
            @Param(maxItems = 100, description = "Sample removed annotation axioms.")
            List<AxiomSummaryOutput> removedAxiomsSample,
            @JsonProperty("added_axioms_sample")
            @Param(maxItems = 100, description = "Sample added annotation axioms.")
            List<AxiomSummaryOutput> addedAxiomsSample,
            @Param(minLength = 0, maxLength = 4096, description = "Informational note.")
            String note,
            @JsonProperty("change_set_id")
            @Param(minLength = 1, maxLength = 128, description = "Staged ChangeSet identifier when preview=true.")
            String changeSetId,
            @JsonProperty("base_revision")
            @Param(description = "Workspace base revision captured at preview time.")
            BaseRevisionOutput baseRevision,
            @JsonProperty("normalized_changes")
            @Param(min = 0, max = 10_000_000, description = "Normalized change count in the staged ChangeSet.")
            Integer normalizedChanges,
            @JsonProperty("include_impact")
            @Param(minLength = 1, maxLength = 64, description = "Impact mode used during preview.")
            String includeImpact,
            @Param(maxItems = 100_000, description = "Detailed ChangeSet operations.")
            List<ChangeOperationOutput> operations,
            @Param(description = "Aggregated ChangeSet summary counts.")
            ChangeSummaryOutput summary,
            @Param(nullable = true, description = "Isolated preflight QC gate report.")
            PreflightOutput preflight,
            @JsonProperty("committable_reasons")
            @Param(maxItems = 1000, description = "Reasons explaining why the ChangeSet can or cannot be committed.")
            @Items(minLength = 0, maxLength = 1024)
            List<String> committableReasons,
            @JsonProperty("expires_at")
            @Param(minLength = 1, maxLength = 128, description = "ISO-8601 expiration timestamp of the staged ChangeSet.")
            String expiresAt,
            @Param(description = "True when the staged ChangeSet is eligible for commit_change_set.")
            Boolean committable,
            @JsonProperty("requires_inconsistency_confirmation")
            @Param(description = "True when committing requires explicit inconsistency confirmation.")
            Boolean requiresInconsistencyConfirmation,
            @JsonProperty("satisfiability_checked")
            @Param(description = "True when class satisfiability was checked during preflight.")
            Boolean satisfiabilityChecked,
            @JsonProperty("satisfiability_note")
            @Param(minLength = 0, maxLength = 4096, description = "Note explaining satisfiability check status.")
            String satisfiabilityNote,
            @JsonProperty("policy_loaded")
            @Param(description = "True when a project policy governed preflight.")
            Boolean policyLoaded,
            @JsonProperty("policy_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "SHA-256 digest of the active project policy.")
            String policyDigest,
            @JsonProperty("preflight_contract_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Digest of the preflight contract.")
            String preflightContractDigest,
            @JsonProperty("snapshot_consistent")
            @Param(description = "True when the isolated preview snapshot was logically consistent.")
            Boolean snapshotConsistent,
            @JsonProperty("live_mutated")
            @Param(description = "True if live state was mutated (false on preview).")
            Boolean liveMutated,
            @JsonProperty("rebased_from")
            @Param(minLength = 1, maxLength = 128, description = "Prior ChangeSet id if rebased.")
            String rebasedFrom,
            @JsonProperty("resolution_verified")
            @Param(description = "True when all entity references resolved deterministically.")
            Boolean resolutionVerified) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MergeOntologiesOutput(
            @Param(description = "True when evaluated as a non-mutating preview.")
            Boolean preview,
            @Param(description = "True when source ontologies were merged into the target.")
            Boolean merged,
            @JsonProperty("source_ontologies")
            @Param(maxItems = 64, description = "Source ontologies merged.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> sourceOntologies,
            @JsonProperty("target_ontology")
            @Param(minLength = 0, maxLength = 4096, description = "Target ontology IRI.")
            String targetOntology,
            @JsonProperty("created_new_ontology")
            @Param(description = "True when a new target ontology was created.")
            Boolean createdNewOntology,
            @JsonProperty("axioms_added")
            @Param(min = 0, max = 10_000_000, description = "Count of axioms added to target.")
            Integer axiomsAdded,
            @JsonProperty("annotations_added")
            @Param(min = 0, max = 1_000_000, description = "Count of ontology header annotations copied.")
            Integer annotationsAdded,
            @JsonProperty("imports_added")
            @Param(min = 0, max = 10_000, description = "Count of external owl:imports declarations added.")
            Integer importsAdded,
            @JsonProperty("imports_removed")
            @Param(min = 0, max = 10_000, description = "Count of redundant merged owl:imports removed.")
            Integer importsRemoved,
            @Param(min = 0, max = 10_000_000, description = "Total OWL changes applied.")
            Integer changes,
            @JsonProperty("axioms_sample")
            @Param(maxItems = 100, description = "Sample merged axioms.")
            List<AxiomSummaryOutput> axiomsSample,
            @Param(minLength = 0, maxLength = 4096, description = "Informational note.")
            String note) {
    }

    // ------------------------------------------------------------------ Delegating seams

    static ChangePlanner.Plan planRefactorAxioms(OWLModelManager mm, Map<String, Object> a) {
        return RefactorAxiomMaintenanceTools.planRefactorAxioms(mm, a);
    }

    static ChangePlanner.Plan planNormalizeAnnotations(OWLModelManager mm, Map<String, Object> a) {
        return RefactorAxiomMaintenanceTools.planNormalizeAnnotations(mm, a);
    }

    static ChangePlanner.Plan planTransferAxioms(OWLModelManager mm, Map<String, Object> a) {
        return RefactorTransferMergeTools.planTransferAxioms(mm, a);
    }

    static ChangePlanner.Plan planRename(OWLModelManager mm, String entityRef, String newIriRef) {
        return RefactorRenameDeleteTools.planRename(mm, entityRef, newIriRef, "active");
    }

    static ChangePlanner.Plan planRename(OWLModelManager mm, String entityRef, String newIriRef,
            String scopeRaw) {
        return RefactorRenameDeleteTools.planRename(mm, entityRef, newIriRef, scopeRaw);
    }

    static ChangePlanner.Plan planDelete(OWLModelManager mm, String entityRef, String entityType) {
        return RefactorRenameDeleteTools.planDelete(mm, entityRef, entityType, "active");
    }

    static ChangePlanner.Plan planDelete(OWLModelManager mm, String entityRef, String entityType,
            String scopeRaw) {
        return RefactorRenameDeleteTools.planDelete(mm, entityRef, entityType, scopeRaw);
    }

    static ChangePlanner.Plan planRenameEntities(OWLModelManager mm, Map<String, Object> a) {
        return RefactorRenameDeleteTools.planRenameEntities(mm, a);
    }

    static List<OWLOntologyChange> deleteChanges(
            Set<OWLEntity> targets, Set<OWLOntology> ontTargets, String entityType) {
        return RefactorRenameDeleteTools.deleteChanges(targets, ontTargets, entityType);
    }

    static CallToolResult renameEntity(OWLModelManager mm, String entityRef, String newIriRef,
            boolean preview) {
        return RefactorRenameDeleteTools.renameEntity(mm, entityRef, newIriRef, "active", preview);
    }

    static CallToolResult renameEntity(OWLModelManager mm, String entityRef, String newIriRef,
            String scopeRaw, boolean preview) {
        return RefactorRenameDeleteTools.renameEntity(mm, entityRef, newIriRef, scopeRaw, preview);
    }

    static CallToolResult deleteEntity(OWLModelManager mm, String entityRef, String entityType,
            boolean preview) {
        return RefactorRenameDeleteTools.deleteEntity(mm, entityRef, entityType, "active", preview);
    }

    static CallToolResult deleteEntity(OWLModelManager mm, String entityRef, String entityType,
            String scopeRaw, boolean preview) {
        return RefactorRenameDeleteTools.deleteEntity(mm, entityRef, entityType, scopeRaw, preview);
    }

    static String normalizeScope(String raw) {
        return RefactorToolSupport.normalizeScope(raw);
    }

    static Set<OWLOntology> resolveScope(OWLModelManager mm, String scope) {
        return RefactorToolSupport.resolveScope(mm, scope);
    }

    static OWLOntology resolveTargetOntologyOrActive(
            OWLModelManager mm, String opOntRef, String defaultOntRef) {
        return RefactorToolSupport.resolveTargetOntologyOrActive(mm, opOntRef, defaultOntRef);
    }

    @SuppressWarnings("unused")
    private static Set<OWLEntity> resolveTargets(OWLModelManager mm, String entityRef, String entityType) {
        return RefactorRenameDeleteTools.resolveTargets(mm, entityRef, entityType);
    }

    @SuppressWarnings("unused")
    private static String typeKey(OWLEntity e) {
        return RefactorRenameDeleteTools.typeKey(e);
    }

    @SuppressWarnings("unused")
    private static Comparator<OWLEntity> byTypeThenIri() {
        return RefactorRenameDeleteTools.byTypeThenIri();
    }

    @SuppressWarnings("unused")
    private static String describe(OWLModelManager mm, Set<OWLEntity> targets) {
        return RefactorRenameDeleteTools.describe(mm, targets);
    }

    enum RenameMode {
        EXPLICIT("explicit"),
        SEARCH_REPLACE("search_replace"),
        IRIS_TO_LABELS("iris_to_labels");

        private final String wireName;

        RenameMode(String wireName) {
            this.wireName = wireName;
        }

        String wireName() {
            return wireName;
        }

        static RenameMode parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return SEARCH_REPLACE;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "explicit" -> EXPLICIT;
                case "search_replace" -> SEARCH_REPLACE;
                case "iris_to_labels" -> IRIS_TO_LABELS;
                default -> throw new ToolArgException("Unknown mode '" + raw
                        + "'. Use explicit, search_replace (default), or iris_to_labels.");
            };
        }
    }
}
