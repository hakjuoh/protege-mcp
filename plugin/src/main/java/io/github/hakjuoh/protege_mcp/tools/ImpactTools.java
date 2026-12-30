package io.github.hakjuoh.protege_mcp.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLOntology;

import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/**
 * Read-only syntactic impact analysis over a change — either a cached change-set preview (analyzed
 * from its stored normalized delta) or an asserted diff between two ontology artifacts (the same
 * left/right/right_document machinery as {@code diff_ontologies}/{@code semantic_diff}). Every
 * category reports SYNTACTIC reachability over asserted axioms with exact counts and bounded
 * samples; nothing here proves logical impact — the result says so ({@code analysis: "syntactic"})
 * and points to {@code semantic_diff mode=inferred|both} for entailment-level evidence.
 */
public final class ImpactTools {

    private final ToolContext ctx;

    ImpactTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    /** Default cap on samples per category. */
    private static final int DEFAULT_LIMIT = 50;

    /** Documented cap on the downstream breadth-first sweep depth (hops from an affected term). */
    static final int DOWNSTREAM_DEPTH_CAP = SyntacticImpactService.DOWNSTREAM_DEPTH_CAP;

    /** Documented cap on how many downstream terms the sweep may discover before stopping. */
    static final int DOWNSTREAM_SIZE_CAP = SyntacticImpactService.DOWNSTREAM_SIZE_CAP;

    /** Per-file text-scan bound for validation assets (larger files are skipped with a reason). */
    static final long MAX_ASSET_TEXT_BYTES = 1_048_576L;

    /** Total validation-asset files scanned before the textual search stops (disclosed). */
    static final int MAX_ASSET_TEXT_FILES = 100;

    /** How many affected IRIs the textual asset search matches against (disclosed). */
    static final int MAX_SEARCHED_IRIS = 500;

    private static final String NOTE = "Syntactic/asserted analysis only: every category reports "
            + "syntactic reachability over asserted axioms, never proven logical impact. For proven "
            + "logical impact (entailment deltas, satisfiability, policy stage deltas), run "
            + "semantic_diff mode=inferred|both.";

    public static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new ImpactTools(ctx));
    }

    record AnalyzeChangeImpactInput(
            @JsonProperty("change_set_id")
            @Param(description = "Cached preview to analyze (exactly one input form: this OR right/right_document).")
            String changeSetId,

            @Param(description = "Loaded ontology IRI/version (default active; pair form only).")
            String left,

            @Param(description = "Loaded ontology IRI/version to diff against (pair form; exactly one of this and right_document).")
            String right,

            @JsonProperty("right_document")
            @Param(description = "Document loaded privately for comparison, never attached to the workspace (pair form).")
            String rightDocument,

            @JsonProperty("include_imports")
            @Param(description = "Widen the pair diff and workspace reference scan to the imports closure (default false).")
            Boolean includeImports,

            @JsonProperty("include_inferred")
            @Param(description = "When change_set_id is given, run isolated inferred-diff-v1 analysis using the selected reasoner (default false).")
            Boolean includeInferred,

            @JsonProperty("dependent_modules")
            @Param(maxItems = 32,
                    description = "Optional project-confined relative module paths (max 32) to scan for referencing axioms on directly affected IRIs.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> dependentModules,

            @JsonProperty("timeout_ms")
            @Param(description = "Total budget in ms for include_inferred evaluation (default 60000).")
            Integer timeoutMs,

            @JsonProperty("policy_path")
            @Param(description = "Project policy file driving module attribution and validation asset reference scans.")
            String policyPath,

            @Param(min = 0, description = "Maximum samples per category (default 50); exact counts are always reported.")
            Integer limit,

            @Param(enumValues = {"deny", "allow"},
                    description = "Optional request-level network control for loading 'right_document'.")
            String network) {
    }

    @McpTool(
            tool = BuiltInTool.ANALYZE_CHANGE_IMPACT,
            title = "Analyze Change Impact",
            description = "Read-only impact analysis of a change: analyzes either a cached "
                    + "change_set_id preview or an asserted diff pair (left against right or "
                    + "right_document). Reports directly_affected entities, referencing_axioms, "
                    + "downstream_terms, foreign_reaxiomatization, deprecated_terms_in_use, and "
                    + "optional policy-driven module attribution, validation_references, "
                    + "external_mappings, dependent_modules, and inferred_impact.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    public CallToolResult analyzeChangeImpact(AnalyzeChangeImpactInput input) {
        return analyze(ctx, ToolRegistry.currentExchange(), Tools.toArgMap(input));
    }

    static CallToolResult analyze(ToolContext ctx, McpSyncServerExchange ex, Map<String, Object> a) {
        String changeSetId = Tools.optString(a, "change_set_id");
        String leftRef = Tools.optString(a, "left");
        String rightRef = Tools.optString(a, "right");
        String rightDocument = Tools.optString(a, "right_document");
        boolean includeImports = Tools.optBool(a, "include_imports", false);
        boolean includeInferred = Tools.optBool(a, "include_inferred", false);
        List<String> requestedModules = Tools.stringList(a, "dependent_modules");
        int timeoutMs = Tools.optPositiveInt(a, "timeout_ms", 60_000);
        int limit = Tools.optInt(a, "limit", DEFAULT_LIMIT);
        // Validate strictly even when no document is loaded: an invalid enum value is never
        // silently ignored (mirrors diff_ontologies/semantic_diff).
        String network = Tools.optString(a, "network");
        DirectAccessPolicy.requestNetworkDenies(network);
        if (changeSetId != null && (leftRef != null || rightRef != null || rightDocument != null)) {
            return Tools.error("Provide exactly one input form: change_set_id (a cached preview), "
                    + "or a left/right|right_document comparison pair — not both.");
        }
        if (changeSetId == null && rightRef == null && rightDocument == null) {
            return Tools.error("Provide exactly one input form: change_set_id (a cached preview), "
                    + "or a comparison pair via right or right_document.");
        }
        if (rightRef != null && rightDocument != null) {
            return Tools.error("Provide exactly one of right or right_document.");
        }
        // Capability gate (PROJECT_READ effective) plus policy_path authorization, exactly like
        // preview_change_set: resolve against the discovered project first, then rewrite the
        // argument to the canonical authorized path before loading that policy. A syntactically
        // invalid path keeps flowing so the policy-driven categories fail closed with the
        // structured invalid-path diagnostic instead of a bare gate error.
        String policyPath = Tools.optString(a, "policy_path");
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, ex, policyPath);
        RevisionTools.PolicyState policyState = null;
        if (policyPath != null) {
            policyState = RevisionTools.resolvePolicy(ctx,
                    Tools.optString(rules.authorizedPolicyArguments(a), "policy_path"));
        }
        boolean gatherWorkspaceCqs = policyState != null && policyError(policyState) == null;

        // Load the comparison document OFF the EDT (network/parse), like diff_ontologies.
        List<String> unresolved = new ArrayList<>();
        OWLOntology rightDocOntology = null;
        if (rightDocument != null) {
            // The explicit/discovered policy resolved above governs the WHOLE request. Re-resolving
            // here without policy_path could authorize the document under a different, weaker
            // discovered policy while policy-driven impact categories reported the explicit one.
            DirectAccessPolicy.Rules docRules = rules.withRequestNetwork(network);
            rightDocument = docRules.authorizeSource(rightDocument).value();
            List<OntologyImportMapping> mappings = ctx.access()
                    .compute(OntologyDocumentTools::workspaceImportMappings);
            OWLOntology loaded = DiffTools.loadDocument(rightDocument, mappings, unresolved,
                    docRules.importNetworkRule());
            rightDocOntology = loaded;
        }

        ChangeSetStore.Entry entry = null;
        if (changeSetId != null) {
            ChangeSetStore.Lookup lookup = ctx.changeSets().claim(changeSetId);
            if (lookup.entry() == null) {
                Map<String, Object> refused = new LinkedHashMap<>();
                refused.put("change_set_id", changeSetId);
                refused.put("analyzed", false);
                refused.put("error_code", lookup.error());
                return Tools.ok(refused);
            }
            entry = lookup.entry();
        }
        // The claim is held for the whole (read-only) analysis and released in the finally: a
        // claimed entry cannot be committed, discarded, swept, or evicted mid-read, and the entry
        // stays available afterwards — analysis never consumes it (mirrors rebase_change_set).
        try {
            final ChangeSetStore.Entry finalEntry = entry;
            final String finalLeftRef = leftRef;
            final String finalRightRef = rightRef;
            final OWLOntology finalRightDocOntology = rightDocOntology;
            final String finalRightDocument = rightDocument;
            Workspace ws = ctx.access().compute(mm -> analyzeWorkspace(mm, finalEntry, finalLeftRef,
                    finalRightRef, finalRightDocOntology, finalRightDocument, includeImports,
                    includeInferred, limit, gatherWorkspaceCqs));

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("analysis", "syntactic");
            result.put("note", NOTE);
            if (entry != null) {
                result.put("change_set_id", changeSetId);
                result.put("base_revision", RevisionTools.revisionJson(entry.baseRevision));
            } else {
                result.put("left", ws.leftLabel());
                result.put("right", ws.rightLabel());
                if (rightDocument != null) {
                    List<String> distinct = unresolved.stream().distinct().sorted().toList();
                    result.put("right_document_unresolved_imports", distinct);
                    if (includeImports && !distinct.isEmpty()) {
                        result.put("caveat", "The right side's imports closure is truncated - "
                                + "unresolved imports: " + String.join(", ", distinct)
                                + ". Axioms from those imports are invisible to this analysis and "
                                + "can add or remove impact in either direction.");
                    }
                }
            }
            result.put("include_imports", includeImports);
            Map<String, Object> delta = new LinkedHashMap<>();
            delta.put("added_axioms", ws.addedCount());
            delta.put("removed_axioms", ws.removedCount());
            result.put("delta", delta);
            Map<String, Object> directly = ws.directlyAffected();
            directly.put("modules", moduleAttribution(policyState, ws.affectedIris(), limit));
            result.put("directly_affected", directly);
            result.put("referencing_axioms", ws.referencingAxioms());
            result.put("downstream_terms", ws.downstreamTerms());
            result.put("foreign_reaxiomatization", ws.foreignReaxiomatization());
            result.put("deprecated_terms_in_use", ws.deprecatedInUse());
            // Asset text is read here, OFF the EDT (the workspace hop above gathered only the
            // in-memory CQ texts the stores could resolve on the model thread).
            result.put("validation_references", validationReferences(policyState, ws.affectedIris(),
                    ws.workspaceCqs(), ws.workspaceCqError(), limit));
            result.put("public_api_terms", InferredDiffOrchestrator.unavailable(
                    "policy v1 does not yet declare public API terms"));
            result.put("external_mappings", externalMappingsImpact(policyState, ws.affectedIris(), limit));
            result.put("dependent_modules", dependentModulesImpact(
                    policyState, rules, requestedModules, ws.loadedDependentModules(),
                    ws.affectedIris(), ws.analyzedIds(), limit));
            if (includeInferred && entry != null) {
                if (ws.inferredCaptureError() != null) {
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("available", false);
                    err.put("error", ws.inferredCaptureError());
                    result.put("inferred_impact", err);
                } else if (ws.inferredCaptured() != null) {
                    Map<String, Object> runOut = InferredDiffOrchestrator.run(
                            ws.inferredCaptured(), timeoutMs, limit);
                    Map<String, Object> inferredOut = new LinkedHashMap<>();
                    Object infSection = runOut.get("inferred");
                    boolean hasError = infSection instanceof Map<?, ?> m && m.containsKey("error");
                    inferredOut.put("available", !hasError);
                    if (hasError) {
                        inferredOut.put("error", ((Map<?, ?>) infSection).get("error"));
                    }
                    inferredOut.put("inferred", infSection);
                    if (runOut.containsKey("reasoner")) {
                        inferredOut.put("reasoner", runOut.get("reasoner"));
                    }
                    result.put("inferred_impact", inferredOut);
                    if (!hasError) {
                        result.put("analysis", "syntactic_and_inferred");
                        result.put("note", "Includes both syntactic/asserted reachability and "
                                + "isolated inferred-diff-v1 entailment deltas under inferred_impact.");
                    }
                }
            }
            return Tools.ok(result);
        } finally {
            if (entry != null) {
                ctx.changeSets().release(entry);
            }
        }
    }

    // ------------------------------------------------------------------ workspace analysis (one hop)

    private record Workspace(String leftLabel, String rightLabel, int addedCount, int removedCount,
            Map<String, Object> directlyAffected, List<String> affectedIris,
            Map<String, Object> referencingAxioms, Map<String, Object> downstreamTerms,
            Map<String, Object> foreignReaxiomatization, Map<String, Object> deprecatedInUse,
            List<WorkspaceCq> workspaceCqs, String workspaceCqError,
            List<Map<String, Object>> loadedDependentModules,
            Set<org.semanticweb.owlapi.model.OWLOntologyID> analyzedIds,
            InferredDiffOrchestrator.Captured inferredCaptured,
            String inferredCaptureError) { }

    record WorkspaceCq(String id, String convention, String text) { }

    private static Workspace analyzeWorkspace(OWLModelManager mm, ChangeSetStore.Entry entry,
            String leftRef, String rightRef, OWLOntology rightDocOntology, String rightDocLabel,
            boolean includeImports, boolean includeInferred, int limit, boolean gatherWorkspaceCqs) {
        OWLOntology active = mm.getActiveOntology();
        String leftLabel = null;
        String rightLabel = null;
        SyntacticImpactService.Result impact;
        // The ontologies under analysis and everything they import are the change's own context or upstream,
        // never its dependents: listing them (the right-hand ontology of a pair, a BFO import, the module
        // file of the edited ontology) just reports the delta back as "referencing".
        Set<OWLOntology> analyzed = new LinkedHashSet<>();
        if (entry != null) {
            Set<OWLAxiom> added = new LinkedHashSet<>();
            Set<OWLAxiom> removed = new LinkedHashSet<>();
            for (NormalizedChange change : entry.changes) {
                (change.operation() == NormalizedChange.Operation.ADD ? added : removed)
                        .add(change.axiom());
            }
            impact = SyntacticImpactService.analyze(active, active, added, removed,
                    includeImports);
            analyzed.addAll(active.getImportsClosure());
        } else {
            OWLOntology left = leftRef == null ? active
                    : OntologyDocumentTools.findLoadedOntology(mm, leftRef);
            if (left == null) {
                throw new ToolArgException("No loaded ontology matches left='" + leftRef
                        + "' (see list_ontologies).");
            }
            OWLOntology right;
            if (rightDocOntology != null) {
                right = rightDocOntology;
                rightLabel = rightDocLabel;
            } else {
                right = OntologyDocumentTools.findLoadedOntology(mm, rightRef);
                if (right == null) {
                    throw new ToolArgException("No loaded ontology matches right='" + rightRef
                            + "' (see list_ontologies).");
                }
                rightLabel = OntologyDocumentTools.ontologyLabel(right.getOntologyID());
            }
            leftLabel = OntologyDocumentTools.ontologyLabel(left.getOntologyID());
            impact = SyntacticImpactService.compare(left, right, includeImports);
            analyzed.addAll(left.getImportsClosure());
            analyzed.addAll(right.getImportsClosure());
        }
        Map<String, Object> directly = impact.directlyAffectedMap(limit);
        Map<String, Object> referencingJson = Tools.axiomList(mm, impact.referencingAxioms(), limit);
        Map<String, Object> downstreamJson = impact.downstream().toMap(limit);

        List<Map<String, Object>> foreignRows = new ArrayList<>();
        for (SyntacticImpactService.ForeignImpact foreign : impact.foreignReaxiomatization()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("operation", foreign.operation());
            row.put("subject", foreign.subjectIri());
            row.putAll(Tools.axiomJson(mm, foreign.axiom()));
            foreignRows.add(row);
        }
        // Renderer strings are presentation-only but continue to determine the released display
        // order. The core service already fixed semantic membership and subject attribution.
        foreignRows.sort(Comparator.comparing((Map<String, Object> row) -> String.valueOf(row.get("subject")))
                .thenComparing(row -> String.valueOf(row.get("rendering")))
                .thenComparing(row -> String.valueOf(row.get("operation"))));
        Map<String, Object> foreignJson = new LinkedHashMap<>();
        foreignJson.put("count", foreignRows.size());
        List<Map<String, Object>> foreignSample = foreignRows.size() > Math.max(0, limit)
                ? List.copyOf(foreignRows.subList(0, Math.max(0, limit))) : foreignRows;
        foreignJson.put("items", foreignSample);
        if (foreignRows.size() > foreignSample.size()) {
            foreignJson.put("truncated", foreignRows.size() - foreignSample.size());
        }

        Map<String, Object> deprecatedJson = Tools.entityList(mm, impact.deprecatedTerms(), limit);

        // In-workspace CQ text (id/question/query) for the textual validation search. The stores
        // must run on the model thread (they read model + sidecar context), matching
        // list_competency_questions; the substring matching itself happens off the hop.
        List<WorkspaceCq> cqs = new ArrayList<>();
        String cqError = null;
        if (gatherWorkspaceCqs) {
            try {
                CqContext c = CqContext.of(mm);
                for (CqStore store : CqStores.all()) {
                    if (!store.detect(c)) {
                        continue;
                    }
                    for (CompetencyQuestion cq : store.load(c).ok) {
                        cqs.add(new WorkspaceCq(cq.id, cq.convention,
                                nullToEmpty(cq.id) + "\n" + nullToEmpty(cq.text) + "\n"
                                        + nullToEmpty(cq.query)));
                    }
                }
            } catch (RuntimeException e) {
                cqError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        }

        List<Map<String, Object>> loadedDependentModules = new ArrayList<>();
        Set<String> affectedSet = new LinkedHashSet<>(impact.affectedIris());
        for (OWLOntology loadedOnt : mm.getOntologies()) {
            if (loadedOnt.equals(active) || analyzed.contains(loadedOnt)) {
                continue;
            }
            List<Map<String, Object>> refs = new ArrayList<>();
            int refCount = 0;
            for (OWLAxiom ax : loadedOnt.getAxioms()) {
                boolean touches = ax.getSignature().stream()
                        .anyMatch(e -> affectedSet.contains(e.getIRI().toString()));
                if (touches) {
                    refCount++;
                    if (refs.size() < limit) {
                        refs.add(Tools.axiomJson(mm, ax));
                    }
                }
            }
            if (refCount > 0) {
                Map<String, Object> modRow = new LinkedHashMap<>();
                modRow.put("module", OntologyDocumentTools.ontologyLabel(loadedOnt.getOntologyID()));
                modRow.put("source", "loaded_workspace");
                Map<String, Object> refObj = new LinkedHashMap<>();
                refObj.put("count", refCount);
                refObj.put("items", refs);
                if (refCount > refs.size()) {
                    refObj.put("truncated", refCount - refs.size());
                }
                modRow.put("referencing_axioms", refObj);
                loadedDependentModules.add(modRow);
            }
        }
        InferredDiffOrchestrator.Captured inferredCaptured = null;
        String inferredCaptureError = null;
        if (includeInferred && entry != null) {
            try {
                OWLOntology rightCopy = buildPreviewRightCopy(active, entry);
                inferredCaptured = InferredDiffOrchestrator.capture(
                        mm, active, rightCopy, includeImports, null);
            } catch (RuntimeException | org.semanticweb.owlapi.model.OWLOntologyCreationException ex) {
                inferredCaptureError = ex.getMessage() == null
                        ? ex.getClass().getSimpleName() : ex.getMessage();
            }
        }

        return new Workspace(leftLabel, rightLabel, impact.addedCount(), impact.removedCount(),
                directly, impact.affectedIris(), referencingJson, downstreamJson, foreignJson,
                deprecatedJson, cqs, cqError, loadedDependentModules,
                analyzedIds(analyzed),
                inferredCaptured, inferredCaptureError);
    }

    private static Set<org.semanticweb.owlapi.model.OWLOntologyID> analyzedIds(Set<OWLOntology> analyzed) {
        Set<org.semanticweb.owlapi.model.OWLOntologyID> ids = new LinkedHashSet<>();
        for (OWLOntology ontology : analyzed) {
            ids.add(ontology.getOntologyID());
        }
        return ids;
    }

    private static OWLOntology buildPreviewRightCopy(OWLOntology active, ChangeSetStore.Entry entry)
            throws org.semanticweb.owlapi.model.OWLOntologyCreationException {
        var mgr = OwlManagers.create();
        OWLOntology copy = mgr.createOntology(active.getOntologyID());
        mgr.addAxioms(copy, active.getAxioms());
        for (NormalizedChange c : entry.changes) {
            if (c.operation() == NormalizedChange.Operation.ADD) {
                mgr.addAxiom(copy, c.axiom());
            } else {
                mgr.removeAxiom(copy, c.axiom());
            }
        }
        for (OWLOntology imp : active.getImportsClosure()) {
            if (!imp.equals(active)) {
                mgr.addAxioms(copy, imp.getAxioms());
            }
        }
        return copy;
    }

    private static Map<String, Object> externalMappingsImpact(RevisionTools.PolicyState policyState,
            List<String> affectedIris, int limit) {
        if (policyState == null || policyError(policyState) != null
                || policyState.policy().projectRoot() == null) {
            return InferredDiffOrchestrator.unavailable(
                    "canonical mapping store requires a valid project policy");
        }
        try {
            java.nio.file.Path root = policyState.policy().projectRoot().toRealPath();
            java.nio.file.Path mapPath = root.resolve(".protege-mcp/mappings.sssom.tsv").normalize();
            if (policyState.policy().effective().get("mappings") instanceof Map<?, ?> mm
                    && mm.get("path") instanceof String mp && !mp.isBlank()) {
                java.nio.file.Path p = root.resolve(mp).normalize();
                if (p.startsWith(root)) mapPath = p;
            }
            if (!java.nio.file.Files.isRegularFile(mapPath)) {
                return InferredDiffOrchestrator.unavailable(
                        "canonical mapping store does not exist");
            }
            var store = new io.github.hakjuoh.protege_mcp.sssom.SssomMappingStore(root, mapPath);
            var snap = store.read(
                    io.github.hakjuoh.protege_mcp.sssom.SssomValidationPolicy.structural(),
                    io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndex.unavailable());
            Set<String> affected = new LinkedHashSet<>(affectedIris);
            List<Map<String, Object>> hits = new ArrayList<>();
            int totalCount = 0;
            for (var rec : snap.validation().document().records()) {
                if (affected.contains(rec.subjectId()) || affected.contains(rec.objectId())) {
                    totalCount++;
                    if (hits.size() < limit) {
                        hits.add(Map.of(
                                "mapping_id", rec.mappingId(),
                                "subject_id", rec.subjectId(),
                                "predicate_id", rec.predicateId(),
                                "object_id", rec.objectId()));
                    }
                }
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("available", true);
            out.put("count", totalCount);
            out.put("items", hits);
            if (totalCount > hits.size()) {
                out.put("truncated", totalCount - hits.size());
            }
            return out;
        } catch (java.io.IOException | RuntimeException ex) {
            return InferredDiffOrchestrator.unavailable(
                    "failed to inspect canonical mapping store: " + ex.getMessage());
        }
    }

    static Map<String, Object> dependentModulesImpact(RevisionTools.PolicyState policyState,
            DirectAccessPolicy.Rules rules, List<String> requestedModules,
            List<Map<String, Object>> loadedModules, List<String> affectedIris,
            Set<org.semanticweb.owlapi.model.OWLOntologyID> analyzedIds, int limit) {
        List<Map<String, Object>> items = new ArrayList<>(loadedModules);
        List<Map<String, Object>> skipped = new ArrayList<>();
        Set<String> candidatePaths = new LinkedHashSet<>();
        if (requestedModules != null) {
            candidatePaths.addAll(requestedModules);
        }
        if ((requestedModules == null || requestedModules.isEmpty())
                && policyState != null && policyError(policyState) == null
                && policyState.policy().effective().get("modules") instanceof List<?> mods) {
            for (Object mod : mods) {
                if (mod instanceof Map<?, ?> m && m.get("path") instanceof String p && !p.isBlank()) {
                    candidatePaths.add(p);
                }
            }
        }
        int cap = Math.max(0, limit);
        int unscanned = 0;
        if (!candidatePaths.isEmpty()) {
            Path root = (policyState != null && policyState.policy().projectRoot() != null)
                    ? policyState.policy().projectRoot() : null;
            Path realRoot = null;
            if (root != null) {
                try {
                    realRoot = root.toRealPath();
                } catch (IOException ex) {
                    realRoot = root.toAbsolutePath().normalize();
                }
            }
            Set<String> affectedSet = new LinkedHashSet<>(affectedIris);
            int scanned = 0;
            for (String rawPath : candidatePaths) {
                if (scanned >= 32) {
                    // Never silently drop the rest: an unscanned module may reference the changed term, so
                    // the result must say the scan was incomplete.
                    skipped.add(Map.of("path", rawPath, "reason", "scan_budget_exhausted"));
                    unscanned++;
                    continue;
                }
                scanned++;
                try {
                    Path resolved = realRoot != null
                            ? realRoot.resolve(rawPath).normalize()
                            : Path.of(rules.authorizeSource(rawPath).value()).normalize();
                    if (realRoot != null && !resolved.startsWith(realRoot)) {
                        skipped.add(Map.of("path", rawPath, "reason", "escapes_project_root"));
                        continue;
                    }
                    if (!Files.exists(resolved)) {
                        skipped.add(Map.of("path", rawPath, "reason", "missing_or_exceeds_8mib"));
                        continue;
                    }
                    Path realResolved = resolved.toRealPath();
                    if (realRoot != null && !realResolved.startsWith(realRoot)) {
                        skipped.add(Map.of("path", rawPath, "reason", "escapes_project_root"));
                        continue;
                    }
                    if (!Files.isRegularFile(realResolved) || Files.size(realResolved) > 8L * 1024 * 1024) {
                        skipped.add(Map.of("path", rawPath, "reason", "missing_or_exceeds_8mib"));
                        continue;
                    }
                    OWLOntology modOnt = DiffTools.loadDocument(
                            realResolved.toString(), List.of(), new ArrayList<>(),
                            rules.withRequestNetwork("deny").importNetworkRule());
                    if (analyzedIds != null && analyzedIds.contains(modOnt.getOntologyID())
                            && !modOnt.getOntologyID().isAnonymous()) {
                        // The module file of an ontology under analysis (its own saved copy) or of one of its
                        // imports is not a dependent of the change.
                        continue;
                    }
                    List<Map<String, Object>> refs = new ArrayList<>();
                    int refCount = 0;
                    for (OWLAxiom ax : modOnt.getAxioms()) {
                        boolean touches = ax.getSignature().stream()
                                .anyMatch(e -> affectedSet.contains(e.getIRI().toString()));
                        if (touches) {
                            refCount++;
                            if (refs.size() < cap) {
                                Map<String, Object> axMap = new LinkedHashMap<>();
                                axMap.put("axiom_type", ax.getAxiomType().getName());
                                axMap.put("rendering", ax.toString());
                                refs.add(axMap);
                            }
                        }
                    }
                    if (refCount > 0) {
                        Map<String, Object> modRow = new LinkedHashMap<>();
                        modRow.put("module", OntologyDocumentTools.ontologyLabel(modOnt.getOntologyID()));
                        modRow.put("path", rawPath);
                        modRow.put("source", "project_module_file");
                        Map<String, Object> refObj = new LinkedHashMap<>();
                        refObj.put("count", refCount);
                        refObj.put("items", refs);
                        if (refCount > refs.size()) {
                            refObj.put("truncated", refCount - refs.size());
                        }
                        modRow.put("referencing_axioms", refObj);
                        items.add(modRow);
                    }
                } catch (RuntimeException | IOException ex) {
                    skipped.add(Map.of("path", rawPath, "reason", String.valueOf(ex.getMessage())));
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("count", items.size());
        out.put("items", items.size() > cap ? List.copyOf(items.subList(0, cap)) : items);
        if (items.size() > cap) {
            out.put("truncated", items.size() - cap);
        }
        if (!skipped.isEmpty()) {
            out.put("skipped", skipped);
        }
        if (unscanned > 0) {
            out.put("scan_truncated", true);
            out.put("unscanned_modules", unscanned);
        }
        return out;
    }

    // ------------------------------------------------------------------ policy-driven categories

    /** Fail-closed policy triage shared by the two policy-driven categories (mirrors semantic_diff). */
    private static String policyError(RevisionTools.PolicyState state) {
        if (state.error() != null) {
            return state.error();
        }
        if (!state.policy().loaded()) {
            return "no project policy could be loaded from policy_path";
        }
        if (!state.policy().valid()) {
            return "the loaded project policy is invalid (see get_project_policy); "
                    + "policy-driven impact categories fail closed";
        }
        return null;
    }

    private static Map<String, Object> errored(String error) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", error);
        return out;
    }

    /**
     * Owning-module attribution for the directly-affected IRIs, using the released boundary-aware
     * most-specific {@code modules[].owned_namespaces} matcher (the same seam the inferred diff's
     * module_ownership category uses). No policy => present-but-unavailable; a policy that failed
     * to resolve, load, or validate => an error object, never a silently absent category.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> moduleAttribution(RevisionTools.PolicyState state,
            Collection<String> affectedIris, int limit) {
        if (state == null) {
            return InferredDiffOrchestrator.unavailable(
                    "pass policy_path to attribute affected terms to owning modules");
        }
        String error = policyError(state);
        if (error != null) {
            return errored(error);
        }
        Object modulesValue = state.policy().effective().get("modules");
        List<Map<String, Object>> modules = modulesValue instanceof List<?> list
                ? (List<Map<String, Object>>) list : List.of();
        Map<String, TreeSet<String>> owners = new LinkedHashMap<>();
        for (Map<String, Object> module : modules) {
            Object label = module.get("ontology_iri");
            Object namespaces = module.get("owned_namespaces");
            if (!(label instanceof String) || !(namespaces instanceof List<?>)) {
                continue;
            }
            for (Object namespace : (List<?>) namespaces) {
                if (namespace instanceof String ns) {
                    owners.computeIfAbsent(ns, key -> new TreeSet<>()).add((String) label);
                }
            }
        }
        if (owners.isEmpty()) {
            return InferredDiffOrchestrator.unavailable(
                    "no project policy with modules[].owned_namespaces was loaded");
        }
        TreeMap<String, TreeSet<String>> byModule = new TreeMap<>();
        TreeSet<String> unowned = new TreeSet<>();
        for (String iri : affectedIris) {
            String namespace = io.github.hakjuoh.protege_mcp.core.qc.ModuleGovernanceService
                    .mostSpecificOwnedNamespace(iri, owners.keySet());
            if (namespace == null) {
                unowned.add(iri);
            } else {
                byModule.computeIfAbsent(String.join(", ", owners.get(namespace)),
                        key -> new TreeSet<>()).add(iri);
            }
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map.Entry<String, TreeSet<String>> e : byModule.entrySet()) {
            if (items.size() >= Math.max(0, limit)) {
                break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("module", e.getKey());
            row.put("terms", boundedStrings(e.getValue(), limit));
            items.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("count", byModule.size());
        out.put("items", items);
        if (byModule.size() > items.size()) {
            out.put("truncated", byModule.size() - items.size());
        }
        out.put("unowned", boundedStrings(unowned, limit));
        return out;
    }

    /**
     * Textual search of the policy-resolved validation assets (invariants, SHACL shapes, CQ files)
     * and the in-workspace CQ stores for occurrences of affected IRIs. Plain substring matching on
     * the raw asset text — labelled {@code match: "textual"} — with disclosed file/byte/IRI budgets;
     * unreadable or oversized files are skipped with a reason, never silently.
     */
    static Map<String, Object> validationReferences(RevisionTools.PolicyState state,
            List<String> affectedIris, List<WorkspaceCq> workspaceCqs, String workspaceCqError,
            int limit) {
        if (state == null) {
            return InferredDiffOrchestrator.unavailable("pass policy_path to search the "
                    + "policy-resolved validation assets (invariants, SHACL shapes, competency "
                    + "questions) for changed IRIs");
        }
        String error = policyError(state);
        if (error != null) {
            return errored(error);
        }
        ProjectPolicy policy = state.policy();
        List<String> searched = affectedIris.size() > MAX_SEARCHED_IRIS
                ? affectedIris.subList(0, MAX_SEARCHED_IRIS) : affectedIris;
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        int[] scanned = {0};
        boolean scanTruncated = false;
        for (String key : List.of("invariants", "shacl", "cqs")) {
            for (Path path : policy.assets().getOrDefault(key, List.of())) {
                scanTruncated |= scanAsset(key, path, searched, limit, rows, skipped, scanned);
            }
        }
        for (WorkspaceCq cq : workspaceCqs) {
            List<String> matched = searched.stream().filter(cq.text()::contains).toList();
            if (!matched.isEmpty()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("source", "workspace_cq");
                row.put("ref", cq.id());
                row.put("convention", cq.convention());
                row.put("iris", boundedStrings(new TreeSet<>(matched), limit));
                rows.add(row);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("match", "textual");
        out.put("count", rows.size());
        List<Map<String, Object>> sample = rows.size() > Math.max(0, limit)
                ? List.copyOf(rows.subList(0, Math.max(0, limit))) : rows;
        out.put("items", sample);
        if (rows.size() > sample.size()) {
            out.put("truncated", rows.size() - sample.size());
        }
        out.put("files_scanned", scanned[0]);
        if (!skipped.isEmpty()) {
            Map<String, Object> skippedJson = new LinkedHashMap<>();
            skippedJson.put("count", skipped.size());
            List<Map<String, Object>> skippedSample = skipped.size() > 10
                    ? List.copyOf(skipped.subList(0, 10)) : skipped;
            skippedJson.put("items", skippedSample);
            if (skipped.size() > skippedSample.size()) {
                skippedJson.put("truncated", skipped.size() - skippedSample.size());
            }
            out.put("files_skipped", skippedJson);
        }
        if (scanTruncated) {
            out.put("scan_truncated", true);
            out.put("scan_note", "The textual search stopped after " + MAX_ASSET_TEXT_FILES
                    + " asset files; remaining assets were not searched.");
        }
        Map<String, Object> searchedJson = new LinkedHashMap<>();
        searchedJson.put("count", affectedIris.size());
        searchedJson.put("searched", searched.size());
        if (affectedIris.size() > searched.size()) {
            searchedJson.put("truncated", affectedIris.size() - searched.size());
        }
        out.put("searched_iris", searchedJson);
        if (workspaceCqError != null) {
            out.put("workspace_cq_error", workspaceCqError);
        }
        return out;
    }

    /** Scan one resolved asset (file or directory); returns true when the file budget stopped it. */
    private static boolean scanAsset(String key, Path path, List<String> searched, int limit,
            List<Map<String, Object>> rows, List<Map<String, Object>> skipped, int[] scanned) {
        List<Path> files = new ArrayList<>();
        try {
            if (Files.isDirectory(path)) {
                // Confinement mirrors the preflight digest: only regular files whose real path
                // stays under the asset directory's real path are read, so a symlinked child
                // cannot pull external file content into the search.
                Path base = path.toRealPath();
                try (Stream<Path> walk = Files.walk(path)) {
                    walk.filter(Files::isRegularFile).sorted().forEach(candidate -> {
                        try {
                            if (candidate.toRealPath().startsWith(base)) {
                                files.add(candidate);
                            } else {
                                skipped.add(skipRow(candidate, "outside the asset directory"));
                            }
                        } catch (IOException e) {
                            skipped.add(skipRow(candidate, "unreadable: " + e.getMessage()));
                        }
                    });
                }
            } else {
                files.add(path);
            }
        } catch (IOException e) {
            skipped.add(skipRow(path, "unreadable: " + e.getMessage()));
            return false;
        }
        for (Path file : files) {
            if (scanned[0] >= MAX_ASSET_TEXT_FILES) {
                return true;
            }
            String text;
            try {
                if (Files.size(file) > MAX_ASSET_TEXT_BYTES) {
                    skipped.add(skipRow(file, "exceeds the " + MAX_ASSET_TEXT_BYTES
                            + "-byte text-scan limit"));
                    continue;
                }
                text = Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                skipped.add(skipRow(file, "unreadable: " + e.getMessage()));
                continue;
            }
            // files_scanned counts only files whose text was actually read and searched; a
            // skipped file is accounted in files_skipped instead, never in both.
            scanned[0]++;
            List<String> matched = searched.stream().filter(text::contains).toList();
            if (!matched.isEmpty()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("source", key);
                row.put("ref", file.toString());
                row.put("iris", boundedStrings(new TreeSet<>(matched), limit));
                rows.add(row);
            }
        }
        return false;
    }

    private static Map<String, Object> skipRow(Path path, String reason) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("path", path.toString());
        row.put("reason", reason);
        return row;
    }

    /** The shared {@code {count, items, truncated?}} shape for a sorted string collection. */
    private static Map<String, Object> boundedStrings(TreeSet<String> values, int limit) {
        List<String> items = new ArrayList<>();
        for (String value : values) {
            if (items.size() >= Math.max(0, limit)) {
                break;
            }
            items.add(value);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", values.size());
        out.put("items", items);
        if (values.size() > items.size()) {
            out.put("truncated", values.size() - items.size());
        }
        return out;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
