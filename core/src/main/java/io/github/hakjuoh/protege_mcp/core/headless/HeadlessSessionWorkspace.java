package io.github.hakjuoh.protege_mcp.core.headless;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import org.semanticweb.owlapi.io.StreamDocumentSource;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.MissingImportHandlingStrategy;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.RemoveAxiom;
import org.semanticweb.owlapi.model.parameters.OntologyCopy;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;
import org.semanticweb.owlapi.util.SimpleIRIMapper;

import com.clarkparsia.owlapi.explanation.DefaultExplanationGenerator;
import com.clarkparsia.owlapi.explanation.util.SilentExplanationProgressMonitor;

import io.github.hakjuoh.protege_mcp.contracts.ModelRevision;
import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprint;
import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessAxiomBuilder;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySummaryService;
import io.github.hakjuoh.protege_mcp.core.owl.OwlParsingErrors;
import io.github.hakjuoh.protege_mcp.core.owl.PrecomputedInferenceType;
import io.github.hakjuoh.protege_mcp.core.owl.WorkspaceScope;
import org.semanticweb.owlapi.reasoner.InferenceType;
import io.github.hakjuoh.protege_mcp.core.qc.CompetencyQuestionService;
import io.github.hakjuoh.protege_mcp.core.qc.GovernanceQcService;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessQcStageService;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessSparqlService;
import io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceService;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcReport;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcRequest;
import io.github.hakjuoh.protege_mcp.core.qc.ProjectQcService;
import io.github.hakjuoh.protege_mcp.core.qc.QcReportObfuscator;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageExecution;
import io.github.hakjuoh.protege_mcp.core.qc.QuerySnapshot;
import io.github.hakjuoh.protege_mcp.core.qc.ReasoningDebugDiagnostics;
import io.github.hakjuoh.protege_mcp.core.qc.StructuralQcService;
import io.github.hakjuoh.protege_mcp.core.qc.ValidationSupport;
import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.core.workspace.OfflineCatalog;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceSnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/**
 * Project-confined in-memory session workspace and reasoning/validation/preview engine backing the
 * headless parity tools in {@link HeadlessToolService}.
 */
final class HeadlessSessionWorkspace {

    private static final long MAX_DOCUMENT_BYTES = 128L * 1024 * 1024;
    private static final Set<String> EXPLANATION_AXIOM_TYPES = Set.of(
            "subclass_of", "equivalent_classes", "disjoint_classes", "class_assertion",
            "object_property_assertion", "data_property_assertion",
            "negative_object_property_assertion", "negative_data_property_assertion",
            "same_individual", "different_individuals",
            "object_property_domain", "object_property_range",
            "data_property_domain", "data_property_range");

    private final Path policyPath;
    private final String workspaceId;
    private final HeadlessReasonerRegistry reasonerRegistry;
    private OWLReasonerFactory reasonerFactory;
    private final Clock clock;
    private final Supplier<FilesystemProjectWorkspace> fsWorkspaces;
    private final HeadlessCompetencyQuestionStore competencyQuestions =
            new HeadlessCompetencyQuestionStore();
    private final HeadlessChangeSetStore changeSets;
    private final HeadlessSessionHistory history = new HeadlessSessionHistory();
    private final AtomicLong sessionRevision = new AtomicLong(1);

    private ProjectPolicy loadedPolicy;
    private Path projectRoot;
    private OWLOntologyManager manager;
    private OWLOntology activeOntology;
    private Path activeDocumentPath;
    private final Map<OWLOntology, Path> documentPaths = new LinkedHashMap<>();
    private final Set<OWLOntologyID> dirtyIds = new LinkedHashSet<>();

    private String reasonerStatus = "REASONER_NOT_INITIALIZED";
    private boolean lastConsistent;
    private java.util.EnumSet<InferenceType> sessionPrecomputedTypes =
            java.util.EnumSet.allOf(InferenceType.class);
    private List<IRI> lastUnsatisfiable = List.of();
    private QuerySnapshot classifiedSnapshot;
    private String lastSwrlWarning;

    HeadlessSessionWorkspace(Path policyPath, String workspaceId, OWLReasonerFactory reasonerFactory,
            Clock clock, Supplier<FilesystemProjectWorkspace> fsWorkspaces) {
        this.policyPath = policyPath;
        String candidate = workspaceId != null && workspaceId.startsWith("stdio-")
                ? workspaceId.substring("stdio-".length()) : workspaceId;
        this.workspaceId = candidate != null ? UUID.fromString(candidate).toString()
                : UUID.randomUUID().toString();
        this.reasonerRegistry = HeadlessReasonerRegistry.withPrimary(reasonerFactory);
        this.reasonerFactory = reasonerFactory;
        this.clock = clock;
        this.fsWorkspaces = fsWorkspaces;
        this.changeSets = new HeadlessChangeSetStore(clock);
    }

    OWLReasonerFactory reasonerFactory() {
        return reasonerFactory;
    }

    HeadlessReasonerRegistry reasonerRegistry() {
        return reasonerRegistry;
    }

    OWLOntology activeOntology() throws IOException {
        ensureLoaded();
        return activeOntology;
    }

    Set<OWLOntology> closure() throws IOException {
        ensureLoaded();
        return activeOntology.getImportsClosure();
    }

    Path activeDocumentPath() throws IOException {
        ensureLoaded();
        return activeDocumentPath;
    }

    OWLOntology activeOntologyOrNull() {
        return activeOntology;
    }

    ProjectPolicy policy() throws IOException {
        ensureLoaded();
        return loadedPolicy;
    }

    OWLOntologyManager manager() throws IOException {
        ensureLoaded();
        return manager;
    }

    Set<OWLOntology> loadedOntologies() throws IOException {
        ensureLoaded();
        return manager.getOntologies();
    }

    void registerCreatedOntology(OWLOntology created, boolean makeActive) {
        dirtyIds.add(created.getOntologyID());
        if (makeActive) {
            activeOntology = created;
            activeDocumentPath = documentPaths.get(created);
        }
        sessionRevision.incrementAndGet();
        invalidateClassification();
    }

    void applyAndRecordChanges(String label, List<OWLOntologyChange> changes) {
        if (changes == null || changes.isEmpty()) {
            return;
        }
        manager.applyChanges(changes);
        history.record(HeadlessSessionHistory.Transaction.ofChanges(label, changes));
        for (OWLOntologyChange c : changes) {
            if (c.getOntology() != null) {
                dirtyIds.add(c.getOntology().getOntologyID());
            }
        }
        sessionRevision.incrementAndGet();
        invalidateClassification();
    }

    Map<String, Object> stageAxiomChangePreview(
            List<OWLOntologyChange> plannedChanges,
            Map<String, Object> args,
            Map<String, Object> extraFields) throws IOException {
        ensureLoaded();
        List<String> requestedGates = stringList(args, "gates");
        Integer requestedTimeout = args.get("timeout_ms") == null ? null
                : integer(args, "timeout_ms", 120_000, 1, 3_600_000);
        String includeImpact = optEnum(args, "include_impact", "asserted", Set.of("asserted", "none"));
        int ttlSeconds = integer(args, "ttl_seconds", 900, 1, 3_600);

        List<OWLAxiom> addedAxioms = new ArrayList<>();
        List<OWLAxiom> removedAxioms = new ArrayList<>();
        List<Map<String, Object>> opRows = new ArrayList<>();
        Set<OWLOntology> baseClosure = activeOntology.getImportsClosure();
        int idx = 0;
        for (OWLOntologyChange c : plannedChanges) {
            if (c instanceof AddAxiom add) {
                addedAxioms.add(add.getAxiom());
                if ("asserted".equals(includeImpact) && opRows.size() < 200) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("index", idx);
                    row.put("op", "add");
                    row.put("axiom", HeadlessEntitySupport.axiomJson(add.getAxiom(), baseClosure));
                    row.put("effect", "add");
                    opRows.add(row);
                }
            } else if (c instanceof RemoveAxiom rem) {
                removedAxioms.add(rem.getAxiom());
                if ("asserted".equals(includeImpact) && opRows.size() < 200) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("index", idx);
                    row.put("op", "remove");
                    row.put("axiom", HeadlessEntitySupport.axiomJson(rem.getAxiom(), baseClosure));
                    row.put("effect", "remove");
                    opRows.add(row);
                }
            }
            idx++;
        }

        // Run isolated preflight gates against a clone with the active-ontology changes applied.
        OWLOntologyManager isolatedMgr = OwlManagers.create();
        OWLOntology isolatedRoot;
        try {
            isolatedRoot = cloneClosure(isolatedMgr, activeOntology, baseClosure);
        } catch (OWLOntologyCreationException e) {
            throw failure("preview_failed", "Could not clone closure for isolated preview: "
                    + e.getMessage(), false);
        }
        Map<OWLOntologyID, OWLOntology> isolatedById = new LinkedHashMap<>();
        for (OWLOntology iso : isolatedMgr.getOntologies()) {
            isolatedById.put(iso.getOntologyID(), iso);
        }
        List<OWLOntologyChange> isoChanges = new ArrayList<>();
        for (OWLOntologyChange c : plannedChanges) {
            OWLOntology isoTarget = c.getOntology().equals(activeOntology)
                    ? isolatedRoot
                    : isolatedById.get(c.getOntology().getOntologyID());
            if (isoTarget == null) {
                continue;
            }
            if (c instanceof AddAxiom add) {
                isoChanges.add(new AddAxiom(isoTarget, add.getAxiom()));
            } else if (c instanceof RemoveAxiom rem) {
                isoChanges.add(new RemoveAxiom(isoTarget, rem.getAxiom()));
            }
        }
        if (!isoChanges.isEmpty()) {
            isolatedMgr.applyChanges(isoChanges);
        }

        Map<String, Object> preflight = runPreflightGates(
                isolatedRoot, requestedGates, requestedTimeout);
        List<String> reasons = new ArrayList<>();
        String gateStatus = String.valueOf(preflight.get("gate"));
        boolean requiresInconsistencyConfirmation = false;
        if (!"pass".equals(gateStatus)) {
            if (isOnlyReasonerInconsistentWithBaseline(preflight, requestedTimeout)) {
                requiresInconsistencyConfirmation = true;
                preflight.put("baseline_inconsistent", true);
            } else {
                reasons.add("preflight_gate_" + gateStatus);
            }
        }
        boolean satisfiability = satisfiabilityChecked(preflight);
        boolean committable = reasons.isEmpty();

        ModelRevision baseRev = currentRevision();
        String policyDigest = loadedPolicy != null ? loadedPolicy.digest() : null;
        HeadlessChangeSetStore.Entry entry = changeSets.store(
                HeadlessChangeSetStore.KIND_REFACTOR, ttlSeconds, activeOntology.getOntologyID(),
                baseRev, policyDigest, committable, reasons, requiresInconsistencyConfirmation,
                addedAxioms, removedAxioms, plannedChanges, List.of(), false,
                requestedGates, requestedTimeout, includeImpact, List.of(), null, null);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("requested_operations", plannedChanges.size());
        summary.put("normalized_changes", plannedChanges.size());
        summary.put("adds", addedAxioms.size());
        summary.put("removes", removedAxioms.size());
        summary.put("no_ops", 0);
        summary.put("errors", 0);

        Map<String, Object> out = new LinkedHashMap<>(extraFields);
        out.put("change_set_id", entry.id);
        out.put("base_revision", revisionMap(baseRev));
        out.put("normalized_changes", plannedChanges.size());
        out.put("include_impact", includeImpact);
        if ("asserted".equals(includeImpact)) {
            out.put("operations", opRows);
        }
        out.put("summary", summary);
        out.put("preflight", preflight);
        out.put("committable_reasons", reasons);
        out.put("expires_at", entry.expiresAt.toString());
        out.put("committable", committable);
        out.put("requires_inconsistency_confirmation", requiresInconsistencyConfirmation);
        out.put("satisfiability_checked", satisfiability);
        if (!satisfiability) {
            out.put("satisfiability_note", "The preflight gate did not produce a reasoner verdict.");
        }
        out.put("policy_loaded", loadedPolicy != null && loadedPolicy.loaded());
        if (policyDigest != null) {
            out.put("policy_digest", policyDigest);
        }
        out.put("snapshot_consistent", true);
        out.put("live_mutated", false);
        return out;
    }

    Path projectRoot() throws IOException {
        ensureLoaded();
        return projectRoot;
    }

    Path policyPath() {
        return policyPath;
    }

    OWLOntology isolatedActiveCopy() throws IOException {
        ensureLoaded();
        try {
            OWLOntologyManager copyMgr = OWLManager.createOWLOntologyManager();
            return cloneClosure(copyMgr, activeOntology, activeOntology.getImportsClosure());
        } catch (OWLOntologyCreationException e) {
            throw failure("workspace_copy_failed",
                    "Could not copy active ontology closure: " + e.getMessage(), false);
        }
    }

    Map<String, String> collectPrefixes() throws IOException {
        ensureLoaded();
        Map<String, String> prefixMap = new LinkedHashMap<>();
        OWLDocumentFormat format = manager.getOntologyFormat(activeOntology);
        if (format instanceof PrefixDocumentFormat pFormat) {
            for (Map.Entry<String, String> e : pFormat.getPrefixName2PrefixMap().entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    prefixMap.put(e.getKey(), e.getValue());
                }
            }
        }
        if (loadedPolicy != null && loadedPolicy.effective() != null
                && loadedPolicy.effective().get("prefixes") instanceof Map<?, ?> pMap) {
            for (Map.Entry<?, ?> e : pMap.entrySet()) {
                if (e.getKey() instanceof String k && e.getValue() instanceof String v) {
                    prefixMap.put(k, v);
                }
            }
        }
        return java.util.Collections.unmodifiableMap(prefixMap);
    }

    List<io.github.hakjuoh.protege_mcp.core.qc.CoverageAuditService.CqInput> loadCoverageCqs()
            throws IOException {
        ensureLoaded();
        return competencyQuestions.loadCoverageInputs(loadedPolicy, projectRoot, activeOntology);
    }

    void refreshPolicy(ProjectPolicy updated) {
        if (updated != null) {
            this.loadedPolicy = updated;
        }
    }

    OWLOntology findSessionOntology(String ref) throws IOException {
        ensureLoaded();
        if (ref == null || ref.isBlank()) {
            return null;
        }
        String trimmed = ref.trim();
        for (OWLOntology ont : activeOntology.getImportsClosure()) {
            if (matchesOntologyRef(ont, trimmed)) {
                return ont;
            }
        }
        for (OWLOntology ont : manager.getOntologies()) {
            if (matchesOntologyRef(ont, trimmed)) {
                return ont;
            }
        }
        return null;
    }

    private static boolean matchesOntologyRef(OWLOntology ont, String ref) {
        var ontIri = ont.getOntologyID().getOntologyIRI();
        var verIri = ont.getOntologyID().getVersionIRI();
        return (ontIri.isPresent() && ref.equals(ontIri.get().toString()))
                || (verIri.isPresent() && ref.equals(verIri.get().toString()));
    }

    Map<String, Object> reasonerState() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("selected_id", reasonerFactory.getClass().getName());
        r.put("selected_name", reasonerName());
        r.put("status", reasonerStatus);
        boolean current = "INITIALIZED".equals(reasonerStatus)
                || "INCONSISTENT".equals(reasonerStatus);
        r.put("results_available", current);
        if ("OUT_OF_SYNC".equals(reasonerStatus)) {
            r.put("stale", true);
        }
        return r;
    }

    Map<String, Object> getActiveOntology() throws IOException {
        ensureLoaded();
        return OntologySummaryService.activeOntologySummary(
                activeOntology, "read-only (headless session)");
    }

    Map<String, Object> summarizeOntology(Map<String, Object> args) throws IOException {
        ensureLoaded();
        boolean includeImports = bool(args, "include_imports", false);
        int limit = integer(args, "limit", 80, 0, 1000);
        boolean includePatterns = bool(args, "include_patterns", false);
        boolean includeGcis = bool(args, "include_general_class_axioms", false);
        return OntologySummaryService.summarize(
                activeOntology, includeImports, limit, includePatterns, includeGcis);
    }

    Map<String, Object> getOntologyContext(Map<String, Object> args) throws IOException {
        ensureLoaded();
        int limit = integer(args, "limit", 50, 0, 1000);
        return HeadlessEntitySupport.ontologyContext(
                activeOntology, activeOntology.getImportsClosure(), activeDocumentPath,
                reasonerState(), limit, "read-only");
    }

    Map<String, Object> searchEntities(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String query = optText(args, "query");
        List<String> queries = stringList(args, "queries");
        boolean hasQuery = args.containsKey("query") && args.get("query") != null;
        boolean hasQueries = args.containsKey("queries") && args.get("queries") != null;
        if (hasQuery && hasQueries) {
            throw failure("invalid_request",
                    "Pass either 'query' or 'queries', not both.", false);
        }
        if (!hasQuery && !hasQueries) {
            throw failure("invalid_request",
                    "Missing required argument: pass 'query' or 'queries'.", false);
        }
        String rawType = optText(args, "type");
        io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType parsedType;
        try {
            parsedType = io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType
                    .parseFilterStrict(rawType);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
        String type = parsedType == null ? "all" : parsedType.wireName();
        int offset = integer(args, "offset", 0, 0, 100_000);
        int limit = integer(args, "limit", 50, 0, 1000);
        boolean includeDefinitions = bool(args, "include_definitions", false);
        String domain = optText(args, "domain");
        String range = optText(args, "range");
        if (hasQueries) {
            if (queries.isEmpty() || queries.size() > 256) {
                throw failure("invalid_request",
                        "'queries' must contain between 1 and 256 non-blank entries.", false);
            }
            return HeadlessEntitySupport.searchEntitiesBatch(
                    activeOntology, activeOntology.getImportsClosure(),
                    queries, type, offset, limit, includeDefinitions, domain, range);
        }
        return HeadlessEntitySupport.searchEntities(
                activeOntology, activeOntology.getImportsClosure(),
                query == null ? "" : query, type, offset, limit, includeDefinitions, domain, range);
    }

    Map<String, Object> getEntity(Map<String, Object> args) throws IOException {
        ensureLoaded();
        return HeadlessEntitySupport.getEntity(
                activeOntology, activeOntology.getImportsClosure(), reqNonBlank(args, "entity"));
    }

    Map<String, Object> getEntityContext(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String ref = optText(args, "entity");
        List<String> refs = stringList(args, "entities");
        boolean hasEntity = ref != null && !ref.isBlank();
        boolean hasEntities = args.containsKey("entities") && args.get("entities") != null;
        if (hasEntity && hasEntities) {
            throw failure("invalid_request",
                    "Pass either 'entity' or 'entities', not both.", false);
        }
        if (!hasEntity && !hasEntities) {
            throw failure("invalid_request",
                    "Missing required argument: pass 'entity' or 'entities'.", false);
        }
        if (hasEntities && (refs.isEmpty() || refs.size() > 64)) {
            throw failure("invalid_request",
                    "'entities' must contain between 1 and 64 non-blank entries.", false);
        }
        boolean includeImports = bool(args, "include_imports", true);
        int limit = integer(args, "limit", 50, 0, 1000);
        boolean includeSiblings = bool(args, "include_siblings", false);
        int depth = integer(args, "depth",
                io.github.hakjuoh.protege_mcp.core.owl.EntityContextService.DEFAULT_DEPTH,
                1, io.github.hakjuoh.protege_mcp.core.owl.EntityContextService.MAX_DEPTH);
        int maxNodes = integer(args, "max_nodes",
                io.github.hakjuoh.protege_mcp.core.owl.EntityContextService.DEFAULT_MAX_NODES,
                1, io.github.hakjuoh.protege_mcp.core.owl.EntityContextService.MAX_NODES_CAP);
        int maxEdges = integer(args, "max_edges",
                io.github.hakjuoh.protege_mcp.core.owl.EntityContextService.DEFAULT_MAX_EDGES,
                1, io.github.hakjuoh.protege_mcp.core.owl.EntityContextService.MAX_EDGES_CAP);
        boolean includeInferred = bool(args, "include_inferred", false);
        boolean includeVisualMetadata = bool(args, "include_visual_metadata", false);
        boolean includeLogicalRenderings = bool(args, "include_logical_renderings", false);
        String folStyle;
        try {
            folStyle = io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService
                    .normalizeFolStyle(optText(args, "fol_style"));
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
        var options = new io.github.hakjuoh.protege_mcp.core.owl.EntityContextService.Options(
                includeSiblings, depth, maxNodes, maxEdges, includeInferred,
                includeVisualMetadata, includeLogicalRenderings, folStyle);
        org.semanticweb.owlapi.reasoner.OWLReasoner tempReasoner = null;
        try {
            if (includeInferred && "INITIALIZED".equals(reasonerStatus) && reasonerFactory != null) {
                tempReasoner = reasonerFactory.createReasoner(activeOntology);
            }
            if (hasEntities) {
                return HeadlessEntitySupport.entityContextBatch(
                        activeOntology, activeOntology.getImportsClosure(), refs, includeImports, limit,
                        options, tempReasoner, reasonerStatus);
            }
            return HeadlessEntitySupport.entityContext(
                    activeOntology, activeOntology.getImportsClosure(), ref, includeImports, limit,
                    options, tempReasoner, reasonerStatus);
        } finally {
            if (tempReasoner != null) {
                try {
                    tempReasoner.dispose();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    Map<String, Object> getAxiomsForEntity(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String ref = reqNonBlank(args, "entity");
        boolean hasIncludeImports = args.containsKey("include_imports")
                && args.get("include_imports") != null;
        boolean includeImports = bool(args, "include_imports", false);
        String scopeRaw = optText(args, "scope");
        WorkspaceScope parsedScope;
        try {
            parsedScope = WorkspaceScope.parse(
                    scopeRaw,
                    includeImports ? WorkspaceScope.IMPORTS_CLOSURE : WorkspaceScope.ACTIVE);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
        if (scopeRaw != null && hasIncludeImports
                && parsedScope == WorkspaceScope.ACTIVE && includeImports) {
            throw failure("invalid_request",
                    "'scope=active' conflicts with 'include_imports=true'.", false);
        }
        boolean includeOntologySource = bool(args, "include_ontology_source", false);
        int offset = integer(args, "offset", 0, 0, 100_000);
        int limit = integer(args, "limit", 100, 0, 1000);
        boolean includeLogicalRenderings = bool(args, "include_logical_renderings", false);
        String folStyle;
        try {
            folStyle = io.github.hakjuoh.protege_mcp.core.owl.LogicalRenderingService
                    .normalizeFolStyle(optText(args, "fol_style"));
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
        return HeadlessEntitySupport.axiomsForEntity(
                activeOntology, activeOntology.getImportsClosure(), manager.getOntologies(),
                ref, includeImports, parsedScope, includeOntologySource, offset, limit,
                includeLogicalRenderings, folStyle);
    }

    Map<String, Object> sparqlSchema(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String keyword = optText(args, "keyword");
        int limit = integer(args, "limit", 100, 0, 1000);
        boolean includeImports = bool(args, "include_imports", true);
        boolean includeIndividuals = bool(args, "include_individuals", true);
        boolean includeExamples = bool(args, "include_examples", true);
        return HeadlessSparqlService.sparqlSchema(activeOntology,
                activeOntology.getImportsClosure(), keyword, limit, includeImports,
                includeIndividuals, includeExamples);
    }

    Map<String, Object> sparqlValidate(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String query = reqTextOrEmpty(args, "query");
        boolean dryRun = bool(args, "dry_run", false);
        int sampleLimit = integer(args, "sample_limit", 5, 1, 1000);
        int timeoutMs = integer(args, "timeout_ms", 120_000, 1, 3_600_000);
        return HeadlessSparqlService.sparqlValidate(activeOntology,
                activeOntology.getImportsClosure(), query, dryRun, sampleLimit, timeoutMs);
    }

    Map<String, Object> sparqlQuery(Map<String, Object> args) throws IOException {
        ensureLoaded();
        boolean hasQuery = args != null && args.get("query") != null;
        boolean hasQueries = args != null && args.get("queries") != null;
        if (hasQuery && hasQueries) {
            throw failure("invalid_request", "Pass either 'query' or 'queries', not both.", false);
        }
        if (!hasQuery && !hasQueries) {
            throw failure("invalid_request", "Missing required argument: pass 'query' or 'queries'.", false);
        }
        boolean includeInferred = bool(args, "include_inferred", false);
        int limit = integer(args, "limit", 1000, 1, 10_000);
        int timeoutMs = integer(args, "timeout_ms", 120_000, 1, 3_600_000);
        if (includeInferred && (!"INITIALIZED".equals(reasonerStatus)
                || classifiedSnapshot == null || !classifiedSnapshot.inferredAvailable())) {
            throw failure("reasoner_not_classified",
                    "Reasoner inferences are not current or consistent; call run_reasoner first "
                            + "before querying with include_inferred=true.",
                    false);
        }
        if (hasQueries) {
            List<String> queries = stringList(args, "queries");
            if (queries.isEmpty() || queries.size() > 64) {
                throw failure("invalid_request",
                        "'queries' must contain between 1 and 64 non-blank SPARQL queries.", false);
            }
            return HeadlessSparqlService.sparqlQueryBatch(activeOntology,
                    activeOntology.getImportsClosure(), classifiedSnapshot,
                    includeInferred, limit, timeoutMs, queries);
        }
        String query = reqTextOrEmpty(args, "query");
        return HeadlessSparqlService.sparqlQuery(activeOntology, activeOntology.getImportsClosure(),
                classifiedSnapshot, includeInferred, limit, timeoutMs, query);
    }

    Map<String, Object> loadOntology(Map<String, Object> args) throws IOException {
        String sourceRaw = optText(args, "source");
        if (activeOntology == null && sourceRaw != null) {
            ensurePolicyLoaded();
        } else {
            ensureLoaded();
        }
        boolean keepActive = bool(args, "keep_active", false);
        String missingMode = optEnum(args, "missing_imports", "warn",
                Set.of("warn", "error", "silent"));
        String networkMode = optEnum(args, "network", "deny", Set.of("deny", "allow"));
        if ("allow".equals(networkMode)) {
            throw failure("network_denied",
                    "Headless stdio runs strictly offline (--no-network); network='allow' is prohibited.",
                    false);
        }
        boolean reload = bool(args, "reload", false);
        boolean force = bool(args, "force", false);
        if (sourceRaw == null) {
            if (!reload) {
                throw failure("invalid_request",
                        "'source' is required unless reload=true.", false);
            }
            if (activeDocumentPath == null || !java.nio.file.Files.isRegularFile(activeDocumentPath)) {
                throw failure("invalid_request",
                        "Active ontology has no reloadable document path on disk; pass 'source'.",
                        false);
            }
            sourceRaw = activeDocumentPath.toString();
        }

        Path targetFile = authorizeLocalSource(sourceRaw);
        ScratchLoaded loaded = loadIsolatedDocument(targetFile, reload);

        if ("error".equals(missingMode) && !loaded.unresolvedImports().isEmpty()) {
            Map<String, Object> errorDetails = new LinkedHashMap<>();
            errorDetails.put("unresolved_imports", loaded.unresolvedImports());
            errorDetails.put("unresolved_import_details", loaded.unresolvedDetails());
            errorDetails.put("effects_prevented", true);
            List<String> uniqueBlocked = new ArrayList<>(new LinkedHashSet<>(loaded.blockedIris()));
            if (!uniqueBlocked.isEmpty()) {
                errorDetails.put("catalog_stub", Map.of(
                        "recommended_tool", "write_catalog",
                        "blocked_import_iris", uniqueBlocked,
                        "note", "Map blocked remote imports to local project files using catalog-v001.xml."));
            }
            throw new HeadlessExecutionException("missing_imports",
                    "Missing or network-blocked imports prevent loading '" + sourceRaw + "': "
                            + String.join(", ", loaded.unresolvedImports()),
                    errorDetails, false, null);
        }

        OWLOntologyManager scratch = loaded.scratch();
        OWLOntology parsedRoot = loaded.parsedRoot();
        List<String> resolvedImports = loaded.resolvedImports();
        List<String> unresolvedImports = loaded.unresolvedImports();
        List<Map<String, Object>> unresolvedDetails = loaded.unresolvedDetails();
        List<String> blockedIris = loaded.blockedIris();

        OWLOntologyID primaryId = parsedRoot.getOntologyID();
        OWLOntology stale = findLoadedByIdOrDoc(primaryId, targetFile);
        boolean reloaded = false;
        boolean dirtyDiscarded = false;
        if (stale != null && reload) {
            boolean dirty = dirtyIds.contains(stale.getOntologyID());
            if (dirty && !force) {
                throw new HeadlessExecutionException("dirty_ontology",
                        "Session ontology '" + ontologyLabel(stale.getOntologyID())
                                + "' has unsaved edits; pass force=true to discard and reload.",
                        Map.of("ontology_iri", ontologyLabel(stale.getOntologyID()),
                                "dirty", true, "reload", true),
                        false, null);
            }
            dirtyDiscarded = dirty;
            dirtyIds.remove(stale.getOntologyID());
            manager.removeOntology(stale);
            documentPaths.remove(stale);
            reloaded = true;
        }

        OWLOntology primaryManaged = null;
        int added = 0;
        int alreadyLoaded = 0;
        for (OWLOntology ont : new ArrayList<>(scratch.getOntologies())) {
            boolean isPrimary = ont.getOntologyID().equals(primaryId);
            OWLOntology existing = manager.getOntology(ont.getOntologyID());
            if (existing != null) {
                alreadyLoaded++;
                if (isPrimary) {
                    primaryManaged = existing;
                }
            } else {
                try {
                    OWLOntology moved = manager.copyOntology(ont, OntologyCopy.MOVE);
                    added++;
                    if (isPrimary) {
                        primaryManaged = moved;
                        documentPaths.put(moved, targetFile);
                    }
                } catch (OWLOntologyCreationException e) {
                    throw failure("load_failed", "Could not copy ontology into session: "
                            + e.getMessage(), false);
                }
            }
        }
        if (primaryManaged == null) {
            primaryManaged = activeOntology;
        }
        OWLOntology prevActive = activeOntology;
        boolean keptActive = keepActive && prevActive != null && !prevActive.equals(stale)
                && manager.contains(prevActive);
        activeOntology = keptActive ? prevActive : primaryManaged;
        activeDocumentPath = documentPaths.getOrDefault(activeOntology, targetFile);
        if (reloaded || added > 0 || !keptActive) {
            if (reloaded || dirtyDiscarded) {
                history.clear();
            }
            invalidateClassification();
            sessionRevision.incrementAndGet();
        }

        Map<String, Object> activeMap = new LinkedHashMap<>();
        activeMap.put("axioms", activeOntology.getAxiomCount());
        activeMap.put("logical_axioms", activeOntology.getLogicalAxiomCount());
        activeMap.put("direct_imports", activeOntology.getImportsDeclarations().size());
        activeMap.put("ontology_annotations", activeOntology.getAnnotations().size());

        List<String> reportedUnresolved = "silent".equals(missingMode) ? List.of() : unresolvedImports;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("loaded_document", targetFile.toString());
        out.put("loaded_ontology", ontologyLabel(primaryManaged.getOntologyID()));
        out.put("loaded_axioms", primaryManaged.getAxiomCount());
        out.put("active_ontology", ontologyLabel(activeOntology.getOntologyID()));
        out.put("kept_active", keptActive);
        out.put("reloaded", reloaded);
        out.put("forced", force);
        out.put("dirty_discarded", dirtyDiscarded);
        out.put("document_iri", targetFile.toUri().toString());
        out.put("active", activeMap);
        out.put("added_ontologies", added);
        out.put("already_loaded", alreadyLoaded);
        out.put("workspace_ontologies", manager.getOntologies().size());
        out.put("missing_imports_mode", missingMode);
        out.put("resolved_imports", resolvedImports);
        out.put("unresolved_imports", reportedUnresolved);
        List<Map<String, Object>> reportedDetails = "silent".equals(missingMode)
                ? unresolvedDetails.stream()
                        .filter(d -> "network_denied".equals(d.get("reason")))
                        .toList()
                : unresolvedDetails;
        if (!reportedDetails.isEmpty()) {
            out.put("unresolved_import_details", reportedDetails);
        }
        List<String> uniqueBlocked = new ArrayList<>(new LinkedHashSet<>(blockedIris));
        if (!uniqueBlocked.isEmpty()) {
            out.put("catalog_stub", Map.of(
                    "recommended_tool", "write_catalog",
                    "blocked_import_iris", uniqueBlocked,
                    "note", "Map blocked remote imports to local project files using catalog-v001.xml."));
        }
        String note = reloaded
                ? "Reloaded from project disk file into the headless session without altering project.yaml."
                : "Loaded into the headless session in memory without altering project.yaml or disk files.";
        out.put("note", note);
        return out;
    }

    Map<String, Object> semanticDiff(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String networkMode = optEnum(args, "network", "deny", Set.of("deny", "allow"));
        if ("allow".equals(networkMode)) {
            throw failure("network_denied",
                    "Headless stdio runs strictly offline (--no-network); network='allow' is prohibited.",
                    false);
        }
        String leftRef = optText(args, "left");
        String rightRef = optText(args, "right");
        String rightDocument = optText(args, "right_document");
        if (rightRef != null && rightDocument != null) {
            throw failure("invalid_request",
                    "Pass either right OR right_document to compare, not both.", false);
        }
        if (rightRef == null && rightDocument == null) {
            throw failure("invalid_request",
                    "Pass right (loaded ontology IRI/version) or right_document (local file).",
                    false);
        }
        boolean includeImports = bool(args, "include_imports", false);
        String modeRaw = optText(args, "mode");
        final String mode;
        try {
            mode = io.github.hakjuoh.protege_mcp.core.diff.HeadlessInferredDiffService
                    .normalizeMode(modeRaw);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
        String reasonerRef = optText(args, "reasoner");
        int timeoutRaw = integer(args, "timeout_ms", 120_000, Integer.MIN_VALUE, 3_600_000);
        int timeoutMs = timeoutRaw <= 0 ? 120_000 : timeoutRaw;
        int limit = integer(args, "limit", 50, 0, 10_000);
        String policyArg = optText(args, "policy_path");

        if ("asserted".equals(mode) && policyArg != null) {
            throw failure("invalid_request",
                    "policy_path drives the module_ownership and stage_deltas categories of "
                            + "mode=inferred|both; mode=asserted does not evaluate it, so the "
                            + "request is refused rather than silently ignored.",
                    false);
        }
        OWLReasonerFactory diffFactory = "asserted".equals(mode)
                ? null
                : (reasonerRef != null ? resolveHeadlessReasoner(reasonerRef) : reasonerFactory);

        ProjectPolicy diffPolicy = policyArg == null ? null : resolvePolicyForDiff(policyArg);

        OWLOntology left = leftRef == null ? activeOntology : findLoadedOntology(leftRef);
        if (left == null) {
            throw failure("not_found", "No loaded session ontology matches left='" + leftRef + "'.",
                    false);
        }

        OWLOntology right;
        List<String> unresolvedRight = List.of();
        boolean rightIsDoc = rightDocument != null;
        if (rightDocument != null) {
            Path rightPath = authorizeLocalSource(rightDocument);
            ScratchLoaded loaded = loadIsolatedDocument(rightPath, false);
            right = loaded.parsedRoot();
            unresolvedRight = loaded.unresolvedImports();
        } else {
            right = findLoadedOntology(rightRef);
            if (right == null) {
                throw failure("not_found",
                        "No loaded session ontology matches right='" + rightRef + "'.", false);
            }
        }

        try {
            return io.github.hakjuoh.protege_mcp.core.diff.HeadlessInferredDiffService.evaluate(
                    left, right, includeImports, mode,
                    diffFactory,
                    diffPolicy, unresolvedRight, rightIsDoc, timeoutMs, limit);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
    }

    private record ScratchLoaded(
            OWLOntologyManager scratch,
            OWLOntology parsedRoot,
            List<String> resolvedImports,
            List<String> unresolvedImports,
            List<Map<String, Object>> unresolvedDetails,
            List<String> blockedIris) {
    }

    private ScratchLoaded loadIsolatedDocument(Path targetFile, boolean skipSamePathMapping)
            throws IOException {
        OWLOntologyManager scratch = OwlManagers.create();
        List<String> resolvedImports = new ArrayList<>();
        List<String> unresolvedImports = new ArrayList<>();
        List<Map<String, Object>> unresolvedDetails = new ArrayList<>();
        List<String> blockedIris = new ArrayList<>();
        OWLOntology parsedRoot;
        try {
            byte[] rootBytes = SecureProjectFileReader.capture(
                    projectRoot, targetFile, MAX_DOCUMENT_BYTES).bytes();
            Map<String, Path> catalogMappings = collectCatalogMappings(projectRoot, targetFile);
            for (var m : catalogMappings.entrySet()) {
                scratch.getIRIMappers().add(new SimpleIRIMapper(
                        IRI.create(m.getKey()), IRI.create(m.getValue().toUri())));
            }
            for (var e : documentPaths.entrySet()) {
                if (skipSamePathMapping && targetFile.equals(e.getValue())) {
                    continue;
                }
                if (!e.getKey().getOntologyID().isAnonymous()
                        && e.getKey().getOntologyID().getOntologyIRI().isPresent()
                        && e.getValue() != null) {
                    scratch.getIRIMappers().add(new SimpleIRIMapper(
                            e.getKey().getOntologyID().getOntologyIRI().get(),
                            IRI.create(e.getValue().toUri())));
                }
            }
            OWLOntologyLoaderConfiguration cfg = new OWLOntologyLoaderConfiguration()
                    .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                    .setFollowRedirects(false);
            IRI blockedOfflineSentinel = IRI.create(
                    projectRoot.resolve(".protege-mcp-blocked-" + UUID.randomUUID() + ".ofn").toUri());
            Path realProjectRoot = projectRoot.toRealPath();
            scratch.getIRIMappers().add(iri -> {
                String text = iri.toString();
                if (catalogMappings.containsKey(text)) {
                    return null;
                }
                // Fail closed for EVERY scheme: only a confined local file may be dereferenced. Mapping just
                // http/https/ftp let file:///elsewhere load an arbitrary local file into results, and
                // jar:http://host/x.jar!/a.ttl make the JVM issue the request itself.
                if (io.github.hakjuoh.protege_mcp.core.workspace.OfflineImportGuard
                        .isConfinedLocalFile(text, realProjectRoot)) {
                    return null;
                }
                blockedIris.add(text);
                return blockedOfflineSentinel;
            });
            parsedRoot = scratch.loadOntologyFromOntologyDocument(
                    new StreamDocumentSource(new ByteArrayInputStream(rootBytes),
                            IRI.create(targetFile.toUri())),
                    cfg);
            for (OWLImportsDeclaration decl : parsedRoot.getImportsDeclarations()) {
                String declIri = decl.getIRI().toString();
                OWLOntology imp = scratch.getImportedOntology(decl);
                boolean placeholder = imp == null
                        || blockedOfflineSentinel.equals(scratch.getOntologyDocumentIRI(imp));
                if (placeholder) {
                    if (imp != null && scratch.contains(imp)) {
                        scratch.removeOntology(imp);
                    }
                    if (!unresolvedImports.contains(declIri)) {
                        unresolvedImports.add(declIri);
                        String reason = isRemoteScheme(declIri) ? "network_denied" : "missing";
                        unresolvedDetails.add(Map.of(
                                "iri", declIri,
                                "reason", reason,
                                "detail", "network_denied".equals(reason)
                                        ? "Remote import blocked under offline --no-network stdio mode."
                                        : "Import could not be resolved locally within project root."));
                    }
                } else if (!resolvedImports.contains(declIri)) {
                    resolvedImports.add(declIri);
                }
            }
            return new ScratchLoaded(scratch, parsedRoot, resolvedImports, unresolvedImports,
                    unresolvedDetails, blockedIris);
        } catch (OWLOntologyCreationException e) {
            throw failure("parse_failed", OwlParsingErrors.conciseMessage(e), false);
        } catch (RuntimeException e) {
            throw failure("parse_failed",
                    "Could not parse '" + targetFile + "': " + e.getMessage(), false);
        }
    }

    private OWLOntology findLoadedOntology(String ref) {
        String trimmed = ref.trim();
        List<OWLOntology> byVersion = new ArrayList<>();
        List<OWLOntology> others = new ArrayList<>();
        for (OWLOntology candidate : manager.getOntologies()) {
            OWLOntologyID id = candidate.getOntologyID();
            String ont = id.getOntologyIRI().isPresent()
                    ? id.getOntologyIRI().get().toString() : null;
            String ver = id.getVersionIRI().isPresent()
                    ? id.getVersionIRI().get().toString() : null;
            if (trimmed.equals(ver)) {
                byVersion.add(candidate);
                continue;
            }
            if (trimmed.equals(ont)
                    || (ont != null && ver != null && trimmed.equals(ont + " @ " + ver))) {
                others.add(candidate);
                continue;
            }
            Path doc = documentPaths.get(candidate);
            if (doc != null && (trimmed.equals(doc.toString())
                    || trimmed.equals(doc.toUri().toString())
                    || (projectRoot != null && doc.startsWith(projectRoot)
                            && trimmed.equals(projectRoot.relativize(doc).toString()
                                    .replace('\\', '/')))
                    || (doc.getFileName() != null
                            && trimmed.equals(doc.getFileName().toString())))) {
                others.add(candidate);
            }
        }
        List<OWLOntology> matches = byVersion.isEmpty() ? others : byVersion;
        if (matches.size() > 1) {
            List<String> labels = new ArrayList<>();
            for (OWLOntology match : matches) {
                labels.add(match.getOntologyID().getOntologyIRI().isPresent()
                        ? match.getOntologyID().getOntologyIRI().get()
                                + (match.getOntologyID().getVersionIRI().isPresent()
                                        ? " @ " + match.getOntologyID().getVersionIRI().get() : "")
                        : String.valueOf(documentPaths.get(match)));
            }
            throw failure("ambiguous_ontology", "'" + trimmed + "' matches " + matches.size()
                    + " loaded ontologies (" + String.join(", ", labels)
                    + "). Pass a version IRI (or 'ontology IRI @ version IRI') to choose one.", false);
        }
        return matches.isEmpty() ? null : matches.get(0);
    }

    private OWLReasonerFactory resolveHeadlessReasoner(String requested) {
        try {
            return reasonerRegistry.resolve(requested).factory();
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
    }

    Map<String, Object> listReasoners() {
        ProjectPolicy policy = loadedPolicy != null
                ? loadedPolicy
                : ProjectPolicyLoader.load(policyPath, null, null, null, true);
        String currentId = reasonerFactory.getClass().getName();
        List<Map<String, Object>> items = new ArrayList<>();
        for (HeadlessReasonerRegistry.Entry entry : reasonerRegistry.entries()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", entry.name());
            row.put("id", entry.id());
            row.put("current", entry.id().equals(currentId));
            try {
                var report = HeadlessReasonerProfiles.report(entry.factory(), policy);
                Map<String, Object> summary = io.github.hakjuoh.protege_mcp.reasoner
                        .ReasonerCapabilitySummaries.summarize(report);
                if (!summary.isEmpty()) {
                    row.put("capabilities", summary);
                }
            } catch (RuntimeException ignored) {
                // Keep listing available reasoners even if capability capture fails on a custom factory.
            }
            items.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", items.size());
        out.put("reasoners", items);
        out.put("current_id", currentId);
        out.put("status", reasonerStatus);
        out.put("classified", "INITIALIZED".equals(reasonerStatus)
                || "INCONSISTENT".equals(reasonerStatus));
        out.put("in_progress", false);
        out.put("precomputed_inferences", PrecomputedInferenceType.toWireNames(sessionPrecomputedTypes));
        return out;
    }

    Map<String, Object> setReasoner(Map<String, Object> args) {
        String requested = reqNonBlank(args, "reasoner");
        final HeadlessReasonerRegistry.Entry match;
        try {
            match = reasonerRegistry.resolve(requested);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
        String previousId = reasonerFactory.getClass().getName();
        String previousName = reasonerName();
        this.reasonerFactory = match.factory();
        this.reasonerStatus = "REASONER_NOT_INITIALIZED";
        this.lastConsistent = false;
        this.lastUnsatisfiable = List.of();
        this.classifiedSnapshot = null;
        this.lastSwrlWarning = null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("previous_id", previousId);
        out.put("previous_name", previousName);
        out.put("current_id", match.id());
        out.put("current_name", match.name());
        out.put("status", reasonerStatus);
        out.put("message", "Selected headless reasoner '" + match.name()
                + "'. Call run_reasoner to classify.");
        return out;
    }

    private ProjectPolicy resolvePolicyForDiff(String raw) throws IOException {
        final Path candidate;
        try {
            Path p = Path.of(raw);
            candidate = p.isAbsolute() ? p.normalize() : projectRoot.resolve(p).normalize();
        } catch (InvalidPathException e) {
            throw failure("invalid_request", "Invalid policy_path '" + raw + "'.", false);
        }
        if (Files.isSymbolicLink(candidate)) {
            throw failure("path_outside_project", "Invalid policy_path '" + raw + "'.", false);
        }
        if (!candidate.startsWith(projectRoot)) {
            throw failure("path_outside_project", "policy_path escapes project_root.", false);
        }
        if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            Path real = candidate.toRealPath();
            if (!real.startsWith(projectRoot)) {
                throw failure("path_outside_project", "policy_path escapes project_root.", false);
            }
            return ProjectPolicyLoader.load(real, null, null, null, true);
        }
        return ProjectPolicyLoader.load(candidate, null, null, null, true);
    }

    Map<String, Object> runReasoner(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String action = optEnum(args, "action", "start", Set.of("start", "sync", "stop"));
        boolean hasInferenceTypes = args.containsKey("inference_types")
                && args.get("inference_types") != null;
        java.util.EnumSet<InferenceType> selectedTypes = null;
        if (hasInferenceTypes) {
            try {
                selectedTypes = PrecomputedInferenceType.parseSet(
                        stringList(args, "inference_types"));
            } catch (IllegalArgumentException invalid) {
                throw failure("invalid_request", invalid.getMessage(), false);
            }
        }
        boolean savePreferences = bool(args, "save_preferences", false);
        if ("stop".equals(action)) {
            if (hasInferenceTypes) {
                throw failure("invalid_request",
                        "'inference_types' cannot be combined with action='stop'.", false);
            }
            if (savePreferences) {
                throw failure("invalid_request",
                        "'save_preferences' cannot be combined with action='stop'.", false);
            }
            reasonerStatus = "REASONER_NOT_INITIALIZED";
            lastConsistent = false;
            lastUnsatisfiable = List.of();
            classifiedSnapshot = null;
            lastSwrlWarning = null;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("stopped", true);
            out.put("reasoner", reasonerName());
            out.put("status", reasonerStatus);
            out.put("message", "Stopped the active reasoner and cleared inferred state.");
            return out;
        }
        if (savePreferences && selectedTypes == null) {
            throw failure("invalid_request",
                    "'save_preferences=true' requires 'inference_types'.", false);
        }
        if (savePreferences && selectedTypes != null) {
            sessionPrecomputedTypes = java.util.EnumSet.copyOf(selectedTypes);
        }
        java.util.EnumSet<InferenceType> effectiveTypes = selectedTypes != null
                ? selectedTypes
                : java.util.EnumSet.copyOf(sessionPrecomputedTypes);
        int timeoutMs = integer(args, "timeout_ms", 60_000, 1, 3_600_000);
        long startNanos = System.nanoTime();
        QuerySnapshot querySnap = QuerySnapshot.capture(
                activeOntology, activeOntology.getImportsClosure(),
                HeadlessEntitySupport.prefixes(activeOntology));
        HeadlessQcStageService.ReasoningOutcome outcome = HeadlessQcStageService.reason(
                activeOntology, reasonerFactory, null, timeoutMs, 1_000, querySnap, true,
                effectiveTypes);
        QcStageExecution exec = outcome.execution();
        Map<String, Object> details = exec.details() == null ? Map.of() : exec.details();

        if (exec.verdict().executionError()) {
            reasonerStatus = "OUT_OF_SYNC";
            classifiedSnapshot = null;
            String code = "unsupported_datatype".equals(details.get("error_kind"))
                    ? "unsupported_datatype"
                    : "reasoner_failed";
            String msg = exec.message() == null ? "Reasoner execution failed." : exec.message();
            if (!details.isEmpty()) {
                throw new HeadlessExecutionException(code, msg, details, false, null);
            }
            throw failure(code, msg, false);
        }

        boolean consistent = Boolean.TRUE.equals(details.get("consistent"));
        int unsatCount = details.get("unsatisfiable_count") instanceof Number n ? n.intValue() : 0;
        List<IRI> unsatIris = new ArrayList<>();
        Object unsatRaw = details.get("unsatisfiable_classes");
        Object unsatItems = unsatRaw instanceof Map<?, ?> m ? m.get("items") : unsatRaw;
        if (unsatItems instanceof List<?> rows) {
            for (Object item : rows) {
                if (item != null) {
                    unsatIris.add(IRI.create(String.valueOf(item)));
                }
            }
        }
        reasonerStatus = consistent ? "INITIALIZED" : "INCONSISTENT";
        lastConsistent = consistent;
        lastUnsatisfiable = List.copyOf(unsatIris);
        classifiedSnapshot = outcome.querySnapshot();
        lastSwrlWarning = details.get("warning") instanceof String w ? w : null;
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("started", true);
        out.put("completed", true);
        out.put("classification_failed", false);
        out.put("reasoner", reasonerName());
        out.put("status", reasonerStatus);
        out.put("inference_types", PrecomputedInferenceType.toWireNames(effectiveTypes));
        out.put("inconsistent", !consistent);
        if (savePreferences) {
            out.put("preferences_saved", true);
        }
        if (consistent) {
            out.put("unsatisfiable_count", unsatCount);
        }
        out.put("message", consistent
                ? "Classification completed in " + elapsedMs + " ms: ontology is consistent"
                        + (unsatCount == 0 ? ", all classes satisfiable."
                                : ", " + unsatCount + " unsatisfiable class(es).")
                : "Classification completed in " + elapsedMs + " ms: ontology is INCONSISTENT.");
        if (lastSwrlWarning != null) {
            out.put("warning", lastSwrlWarning);
        }
        return out;
    }

    Map<String, Object> listCompetencyQuestions(Map<String, Object> args) throws IOException {
        ensureLoaded();
        return competencyQuestions.list(args, loadedPolicy, projectRoot, activeOntology);
    }

    Map<String, Object> addCompetencyQuestion(Map<String, Object> args) throws IOException {
        ensureLoaded();
        return competencyQuestions.add(args, loadedPolicy, projectRoot, activeOntology);
    }

    Map<String, Object> removeCompetencyQuestion(Map<String, Object> args) throws IOException {
        ensureLoaded();
        return competencyQuestions.remove(args, loadedPolicy, projectRoot, activeOntology);
    }

    Map<String, Object> runCompetencyQuestions(Map<String, Object> args) throws IOException {
        ensureLoaded();
        int limit = integer(args, "limit", 1000, 1, 10_000);
        String failOn = CompetencyQuestionService.normalizeFailOn(optText(args, "fail_on"));
        GraphMode graphMode = GraphMode.parse(optText(args, "graph_mode"), GraphMode.AUTO);
        boolean obfuscate = bool(args, "obfuscate", false);

        HeadlessCompetencyQuestionStore.RunSelection selection =
                competencyQuestions.selectForRun(args, loadedPolicy, projectRoot, activeOntology);
        List<CompetencyQuestionService.Question> questions = selection.questions();

        QuerySnapshot snapshot;
        if (classifiedSnapshot != null && "INITIALIZED".equals(reasonerStatus)) {
            snapshot = classifiedSnapshot;
        } else {
            snapshot = QuerySnapshot.capture(activeOntology, activeOntology.getImportsClosure(),
                    HeadlessEntitySupport.prefixes(activeOntology));
        }
        if (questions.stream().anyMatch(CompetencyQuestionService.Question::isDl)
                && !snapshot.dlAvailable()) {
            if (lastConsistent && "INITIALIZED".equals(reasonerStatus) && reasonerFactory != null) {
                snapshot = snapshot.withDlReasonerFactory(reasonerFactory,
                        HeadlessQcStageService.displayReasonerName(
                                reasonerFactory, reasonerFactory.getReasonerName()));
            }
        }
        Map<String, Object> result = CompetencyQuestionService.run(
                snapshot, questions, limit, 120_000L, failOn, graphMode, selection.defaultTier());
        CompetencyQuestionService.flagMissingIds(result, selection.wantedIds(),
                questions.stream().map(CompetencyQuestionService.Question::id).toList(), failOn);
        return obfuscate
                ? QcReportObfuscator.obfuscateCompetencyQuestionsResult(result)
                : result;
    }

    Map<String, Object> getUnsatisfiableClasses(Map<String, Object> args) throws IOException {
        ensureLoaded();
        if (!"INITIALIZED".equals(reasonerStatus) && !"INCONSISTENT".equals(reasonerStatus)) {
            throw failure("reasoner_not_classified",
                    "Reasoner results are not current (status=" + reasonerStatus
                            + "). Call run_reasoner first.",
                    false);
        }
        if ("INCONSISTENT".equals(reasonerStatus) || !lastConsistent) {
            throw failure("ontology_inconsistent",
                    "Ontology is INCONSISTENT — unsatisfiable classes are undefined while inconsistent.",
                    false);
        }
        boolean classifyRootCauses = bool(args, "classify_root_causes", false);
        Set<OWLOntology> closure = activeOntology.getImportsClosure();
        List<OWLClass> classes = lastUnsatisfiable.stream()
                .map(iri -> manager.getOWLDataFactory().getOWLClass(iri))
                .toList();
        Map<String, Object> out = HeadlessEntitySupport.entityList(
                classes, closure, Integer.MAX_VALUE);
        out.put("coherent", classes.isEmpty());
        if (classifyRootCauses) {
            out.put("root_cause_analysis", ReasoningDebugDiagnostics.classifyRootCauses(
                    activeOntology, new LinkedHashSet<>(classes), reasonerFactory, 15_000L));
        }
        return out;
    }

    Map<String, Object> getExplanations(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String axiomType = reqNonBlank(args, "axiom_type").toLowerCase(Locale.ROOT);
        int max = integer(args, "max", 3, 0, 100);
        boolean includeJustifications = bool(args, "include_justifications", true);
        int timeoutMs = integer(args, "timeout_ms", 60_000, 1, 3_600_000);
        boolean diagnoseMissing = bool(args, "diagnose_missing", false);
        boolean includeDerivationSteps = bool(args, "include_derivation_steps", false);
        boolean includeRepairCandidates = bool(args, "include_repair_candidates", false);

        Set<OWLOntology> closure = activeOntology.getImportsClosure();
        OWLAxiom targetAxiom = HeadlessAxiomBuilder.build(activeOntology, closure, args, false);

        OWLOntology flattened = HeadlessQcStageService.flatten(activeOntology);
        io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory tracking =
                new io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory(
                        reasonerFactory,
                        () -> new HeadlessExecutionException("explanation_interrupted",
                                "Explanation search was cancelled.", Map.of(), true, null));
        FutureTask<Map<String, Object>> task = new FutureTask<>(() -> {
            OWLReasoner probe = null;
            try {
                probe = tracking.createReasoner(flattened, new SimpleConfiguration(timeoutMs));
                if (!probe.isConsistent()) {
                    throw failure("ontology_inconsistent",
                            "Ontology is INCONSISTENT; resolve inconsistency before explaining entailments.",
                            false);
                }
                if (!includeJustifications) {
                    boolean nonLogical = !targetAxiom.isLogicalAxiom();
                    boolean entailed = nonLogical
                            ? closure.stream().anyMatch(o -> o.containsAxiomIgnoreAnnotations(targetAxiom))
                            : probe.isEntailed(targetAxiom);
                    Map<String, Object> res = new LinkedHashMap<>();
                    res.put("axiom", HeadlessEntitySupport.axiomJson(targetAxiom, closure));
                    res.put("entailed", entailed);
                    if (nonLogical) {
                        res.put("asserted", entailed);
                        res.put("non_logical", true);
                    }
                    res.put("justification_count", 0);
                    res.put("justifications", List.of());
                    if (!entailed && diagnoseMissing) {
                        res.put("missing_entailment_diagnosis",
                                ReasoningDebugDiagnostics.diagnoseMissingEntailment(activeOntology, targetAxiom));
                    }
                    return res;
                }
                if (!EXPLANATION_AXIOM_TYPES.contains(axiomType)) {
                    boolean nonLogical = !targetAxiom.isLogicalAxiom();
                    boolean entailed = nonLogical
                            ? closure.stream().anyMatch(o -> o.containsAxiomIgnoreAnnotations(targetAxiom))
                            : probe.isEntailed(targetAxiom);
                    Set<OWLAxiom> related = nonLogical ? Set.of()
                            : relatedLogicalAxioms(targetAxiom, closure, 25);
                    Map<String, Object> res = new LinkedHashMap<>();
                    res.put("axiom", HeadlessEntitySupport.axiomJson(targetAxiom, closure));
                    res.put("entailed", entailed);
                    if (nonLogical) {
                        res.put("asserted", entailed);
                        res.put("non_logical", true);
                    }
                    res.put("justification_available", false);
                    res.put("related_axioms", HeadlessEntitySupport.axiomList(related, closure, 25));
                    res.put("note", nonLogical
                            ? "OWL logical entailment is vacuous for non-logical axiom_type '"
                                    + axiomType + "'; 'entailed'/'asserted' reports asserted presence."
                            : "No minimal justification is computed for axiom_type '"
                                    + axiomType + "'; entailed status and structural context returned.");
                    return res;
                }
                OWLOntologyManager isolatedMgr = flattened.getOWLOntologyManager();
                DefaultExplanationGenerator generator = new DefaultExplanationGenerator(
                        isolatedMgr, tracking, flattened, new SilentExplanationProgressMonitor());
                Set<Set<OWLAxiom>> explanations = max > 0
                        ? generator.getExplanations(targetAxiom, max)
                        : generator.getExplanations(targetAxiom);
                List<Map<String, Object>> justifications = new ArrayList<>();
                for (Set<OWLAxiom> set : explanations) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("size", set.size());
                    row.put("axioms", set.stream()
                            .map(ax -> HeadlessEntitySupport.axiomJson(ax, closure))
                            .toList());
                    if (includeDerivationSteps) {
                        row.put("derivation_steps",
                                ReasoningDebugDiagnostics.buildDerivationSteps(set, closure));
                    }
                    justifications.add(row);
                }
                Map<String, Object> res = new LinkedHashMap<>();
                res.put("axiom", HeadlessEntitySupport.axiomJson(targetAxiom, closure));
                res.put("entailed", !explanations.isEmpty());
                res.put("justification_count", explanations.size());
                res.put("justifications", justifications);
                if (explanations.isEmpty() && diagnoseMissing) {
                    res.put("missing_entailment_diagnosis",
                            ReasoningDebugDiagnostics.diagnoseMissingEntailment(activeOntology, targetAxiom));
                }
                if (!explanations.isEmpty() && includeRepairCandidates) {
                    res.put("repair_candidates",
                            ReasoningDebugDiagnostics.proposeRepairCandidates(
                                    new ArrayList<>(explanations), activeOntology));
                }
                return res;
            } finally {
                if (probe != null) {
                    try {
                        probe.dispose();
                    } catch (RuntimeException ignored) {
                    }
                }
                tracking.disposeAll();
            }
        });
        Thread worker = new Thread(task, "protege-mcp-headless-explanation");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            tracking.cancel();
            task.cancel(true);
            throw failure("explanation_timeout",
                    "Explanation search timed out after " + timeoutMs + " ms.", true);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            tracking.cancel();
            task.cancel(true);
            throw failure("explanation_interrupted", "Explanation search was interrupted.", true);
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof HeadlessExecutionException hee) {
                throw hee;
            }
            if (cause instanceof HeadlessEntitySupport.ResolutionException re) {
                throw new HeadlessExecutionException(re.code(), re.getMessage(), re.details(),
                        re.retryable(), re);
            }
            Throwable root = cause == null ? failed : cause;
            Map<String, Object> errDetails = io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.detailsFor(root);
            String errCode = errDetails.isEmpty() ? "explanation_failed" : "unsupported_datatype";
            throw new HeadlessExecutionException(
                    errCode,
                    io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.formatMessage(
                            "Explanation search failed", root),
                    errDetails,
                    false,
                    root);
        }
    }

    Map<String, Object> validateOntology(Map<String, Object> args) throws IOException {
        ensureLoaded();
        boolean includeImports = bool(args, "include_imports", false);
        boolean withReasoner = bool(args, "with_reasoner", false);
        boolean checkProfile = bool(args, "check_profile", false);
        String explicitProfileRaw = optText(args, "owl_profile");
        final String explicitProfile;
        if (explicitProfileRaw != null) {
            try {
                explicitProfile = ValidationSupport.normalizeOwlProfileForValidation(explicitProfileRaw);
            } catch (IllegalArgumentException invalid) {
                throw failure("invalid_request", invalid.getMessage(), false);
            }
        } else {
            explicitProfile = null;
        }
        List<String> requestedChecks = stringList(args, "checks");
        try {
            StructuralQcService.requireKnownChecks(requestedChecks);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
        boolean hasExplicitQualitySmells = args.containsKey("include_quality_smells")
                && args.get("include_quality_smells") != null;
        boolean explicitQualitySmells = bool(args, "include_quality_smells", false);
        int limit = integer(args, "limit", 25, 0, 10_000);

        Set<OWLOntology> closure = activeOntology.getImportsClosure();
        io.github.hakjuoh.protege_mcp.core.qc.EntityVocabulary.PolicyHints policyHints =
                io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig.policyHints(loadedPolicy);
        io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig.StructuralSettings structuralSettings =
                io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig.structuralSettings(loadedPolicy);
        boolean includeQualitySmells = hasExplicitQualitySmells
                ? explicitQualitySmells
                : structuralSettings.includeQualitySmells();
        StructuralQcService.InspectionResult inspected = StructuralQcService.inspect(
                activeOntology, closure, includeImports, requestedChecks, limit,
                includeQualitySmells, policyHints, structuralSettings);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scope", includeImports ? "imports_closure" : "active");
        out.put("total_issues", inspected.totalIssues());
        out.put("checks", inspected.checksJson());

        if (withReasoner) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("status", reasonerStatus);
            boolean current = "INITIALIZED".equals(reasonerStatus)
                    || "INCONSISTENT".equals(reasonerStatus);
            r.put("results_available", current);
            if (!current) {
                r.put("note", "No current reasoner results — call run_reasoner first for a logical verdict.");
            } else {
                r.put("consistent", lastConsistent);
                if (lastConsistent) {
                    List<OWLClass> unsat = lastUnsatisfiable.stream()
                            .map(iri -> manager.getOWLDataFactory().getOWLClass(iri))
                            .toList();
                    r.put("unsatisfiable_count", unsat.size());
                    r.put("unsatisfiable_classes",
                            HeadlessEntitySupport.entityList(unsat, closure, limit));
                } else {
                    r.put("note", "Ontology is INCONSISTENT — everything is entailed.");
                }
            }
            out.put("reasoner", r);
        }

        io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.Builder policyEffects =
                io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.builder()
                        .addAll(inspected.policyEffects());
        if (!hasExplicitQualitySmells && structuralSettings.includeQualitySmells()) {
            policyEffects.record("validation.structural.include_quality_smells",
                    io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_DEFAULTED,
                    "true",
                    io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.DEFAULT_INCLUDE_QUALITY_SMELLS_REASON);
        }

        if (checkProfile) {
            OWLOntology flattened = HeadlessQcStageService.flatten(
                    activeOntology.getOntologyID(), closure);
            Set<OWLAxiom> ownedAxioms;
            Set<OWLAnnotation> ownedHeaders;
            if (includeImports) {
                ownedAxioms = flattened.getAxioms();
                ownedHeaders = flattened.getAnnotations();
            } else {
                ownedAxioms = new LinkedHashSet<>(activeOntology.getAxioms());
                ownedHeaders = new LinkedHashSet<>(activeOntology.getAnnotations());
            }
            if (ValidationSupport.OWL_PROFILE_ALL.equals(explicitProfile)) {
                Map<String, Object> allProfiles = HeadlessQcStageService.allProfilesSnapshot(
                        flattened, ownedAxioms, ownedHeaders, limit);
                out.put("profiles", allProfiles.get("profiles"));
                out.put("conforming_profiles", allProfiles.get("conforming_profiles"));
                out.put("owned_conforming_profiles", allProfiles.get("owned_conforming_profiles"));
            } else {
                String targetProfile = explicitProfile != null
                        ? explicitProfile
                        : ValidationSupport.policyOwlProfile(loadedPolicy);
                if (explicitProfile == null && loadedPolicy != null && loadedPolicy.loaded()) {
                    policyEffects.record("reasoning.owl_profile",
                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.EFFECT_DEFAULTED,
                            targetProfile,
                            io.github.hakjuoh.protege_mcp.core.policy.PolicyEffects.DEFAULT_OWL_PROFILE_REASON);
                }
                QcStageExecution prof = HeadlessQcStageService.profileSnapshot(
                        flattened, ownedAxioms, ownedHeaders, targetProfile, limit);
                out.put("profile", prof.details());
            }
        }

        out.put("recommended_next_step", ValidationSupport.recommendedNextStep(loadedPolicy));
        Map<String, Object> batchHint = ValidationSupport.batchRemediationHint(
                inspected.mechanicalCounts());
        if (batchHint != null) {
            out.put("batch_remediation_hint", batchHint);
        }
        policyEffects.putInto(out);
        out.put("reasoner_note", "These are modelling-quality checks. For logical "
                + "consistency/satisfiability run run_reasoner then get_unsatisfiable_classes "
                + "(or pass with_reasoner=true).");
        return out;
    }

    Map<String, Object> previewChangeSet(Map<String, Object> args) throws IOException {
        return previewChangeSet(args, null, null);
    }

    Map<String, Object> previewChangeSet(Map<String, Object> args,
            HeadlessChangeSetStore.TemplateSourcePin templatePin,
            Map<String, Object> extraTemplateFields) throws IOException {
        ensureLoaded();
        Object rawOps = args.get("operations");
        if (!(rawOps instanceof List<?> opList) || opList.isEmpty()) {
            throw failure("invalid_request", "preview_change_set requires a non-empty 'operations' array.", false);
        }
        boolean strict = bool(args, "strict", false);
        String explicitPolicyRaw = optText(args, "policy_path");
        if (explicitPolicyRaw != null) {
            Path resolvedExplicit = authorizePolicyPath(explicitPolicyRaw);
            if (!resolvedExplicit.equals(policyPath.toRealPath())) {
                throw failure("policy_mismatch",
                        "Headless preview_change_set is pinned to the server policy '" + policyPath + "'.",
                        false);
            }
        }
        List<String> requestedGates = stringList(args, "gates");
        Integer requestedTimeout = args.get("timeout_ms") == null ? null
                : integer(args, "timeout_ms", 120_000, 1, 3_600_000);
        String includeImpact = optEnum(args, "include_impact", "asserted", Set.of("asserted", "none"));
        int ttlSeconds = integer(args, "ttl_seconds", 900, 1, 3_600);

        Set<OWLOntology> baseClosure = activeOntology.getImportsClosure();
        List<OWLOntologyChange> plannedChanges = new ArrayList<>();
        List<Map<String, Object>> opRows = new ArrayList<>();
        List<OWLAxiom> addedAxioms = new ArrayList<>();
        List<OWLAxiom> removedAxioms = new ArrayList<>();
        List<Map<String, Object>> replayOps = new ArrayList<>(opList.size());
        List<String> resolvedSignature = new ArrayList<>(opList.size());
        int noOps = 0;

        OWLOntologyManager isolatedMgr = OwlManagers.create();
        OWLOntology isolatedRoot;
        try {
            isolatedRoot = cloneClosure(isolatedMgr, activeOntology, baseClosure);
        } catch (OWLOntologyCreationException e) {
            throw failure("preview_failed", "Could not clone closure for isolated preview: "
                    + e.getMessage(), false);
        }

        Map<IRI, Set<org.semanticweb.owlapi.model.EntityType<?>>> batchDeclared =
                collectBatchDeclarations(isolatedRoot, opList, strict);

        int adds = 0;
        int removes = 0;
        for (int i = 0; i < opList.size(); i++) {
            Object rawOp = opList.get(i);
            if (!(rawOp instanceof Map<?, ?> map)) {
                throw failure("invalid_request", "Operation at index " + i + " must be an object.", false);
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> opMap = (Map<String, Object>) map;
            replayOps.add(new LinkedHashMap<>(opMap));
            String op = optEnum(opMap, "op", "add", Set.of("add", "remove"));
            OWLAxiom axiom = HeadlessAxiomBuilder.build(isolatedRoot,
                    isolatedRoot.getImportsClosure(), opMap, strict, batchDeclared);
            resolvedSignature.add(op + "|" + axiom);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("index", i);
            row.put("op", op);
            row.put("axiom", HeadlessEntitySupport.axiomJson(axiom, baseClosure));
            if ("add".equals(op)) {
                if (isolatedRoot.containsAxiom(axiom)) {
                    row.put("effect", "no-op (already present)");
                    noOps++;
                } else {
                    row.put("effect", "add");
                    plannedChanges.add(new AddAxiom(isolatedRoot, axiom));
                    addedAxioms.add(axiom);
                    adds++;
                }
            } else {
                if (!isolatedRoot.containsAxiom(axiom)) {
                    row.put("effect", "no-op (not present)");
                    noOps++;
                } else {
                    row.put("effect", "remove");
                    plannedChanges.add(new RemoveAxiom(isolatedRoot, axiom));
                    removedAxioms.add(axiom);
                    removes++;
                }
            }
            opRows.add(row);
        }

        if (!plannedChanges.isEmpty()) {
            isolatedMgr.applyChanges(plannedChanges);
        }

        SyntacticImpactService.Result syntacticImpact = SyntacticImpactService.analyze(
                activeOntology, isolatedRoot, addedAxioms, removedAxioms, false);

        Map<String, Object> preflight = runPreflightGates(
                isolatedRoot, requestedGates, requestedTimeout);
        List<String> reasons = new ArrayList<>();
        String gateStatus = String.valueOf(preflight.get("gate"));
        boolean requiresInconsistencyConfirmation = false;
        if (!"pass".equals(gateStatus)) {
            if (isOnlyReasonerInconsistentWithBaseline(preflight, requestedTimeout)) {
                requiresInconsistencyConfirmation = true;
                preflight.put("baseline_inconsistent", true);
            } else {
                reasons.add("preflight_gate_" + gateStatus);
            }
        }
        boolean satisfiability = satisfiabilityChecked(preflight);
        boolean committable = reasons.isEmpty();

        ModelRevision baseRev = currentRevision();
        OWLOntologyID oid = activeOntology.getOntologyID();

        String kind = templatePin != null
                ? HeadlessChangeSetStore.KIND_TEMPLATE
                : HeadlessChangeSetStore.KIND_OPERATIONS;
        String policyDigest = loadedPolicy != null ? loadedPolicy.digest() : null;
        HeadlessChangeSetStore.Entry entry = changeSets.store(
                kind, ttlSeconds, oid, baseRev, policyDigest, committable, reasons,
                requiresInconsistencyConfirmation, addedAxioms, removedAxioms,
                replayOps, strict, requestedGates, requestedTimeout, includeImpact,
                resolvedSignature, templatePin, extraTemplateFields);

        Map<String, Object> activeObj = new LinkedHashMap<>();
        activeObj.put("iri", oid.getOntologyIRI().isPresent() ? oid.getOntologyIRI().get().toString() : null);
        activeObj.put("version_iri", oid.getVersionIRI().isPresent() ? oid.getVersionIRI().get().toString() : null);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("requested_operations", opList.size());
        summary.put("normalized_changes", plannedChanges.size());
        summary.put("adds", adds);
        summary.put("removes", removes);
        summary.put("no_ops", noOps);
        summary.put("errors", 0);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("change_set_id", entry.id);
        out.put("committable", committable);
        out.put("committable_reasons", reasons);
        out.put("requires_inconsistency_confirmation", requiresInconsistencyConfirmation);
        out.put("satisfiability_checked", satisfiability);
        if (!satisfiability) {
            out.put("satisfiability_note", "The preflight gate did not produce a reasoner verdict.");
        }
        out.put("expires_at", entry.expiresAt.toString());
        out.put("ttl_seconds", ttlSeconds);
        out.put("normalized_changes", plannedChanges.size());
        out.put("summary", summary);
        out.put("include_impact", includeImpact);
        out.put("policy_loaded", loadedPolicy != null && loadedPolicy.loaded());
        if (policyDigest != null) {
            out.put("policy_digest", policyDigest);
        }
        out.put("snapshot_consistent", true);
        out.put("live_mutated", false);
        out.put("active_ontology", activeObj);
        out.put("base_revision", revisionMap(baseRev));
        out.put("preflight", preflight);
        if ("asserted".equals(includeImpact)) {
            out.put("impact", impactSummary(syntacticImpact, baseClosure));
            out.put("operations", opRows);
        }
        return out;
    }

    boolean discardChangeSetById(String id) {
        return changeSets.discard(id);
    }

    Map<String, Object> commitChangeSet(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String id = reqNonBlank(args, "change_set_id");
        Map<String, Object> expectedRevMap = object(args.get("expected_revision"));
        if (expectedRevMap.isEmpty()) {
            throw failure("invalid_request", "commit_change_set requires 'expected_revision'.", false);
        }
        String confirmPolicyDigest = optText(args, "confirm_policy_digest");
        boolean confirmInconsistency = bool(args, "confirm_preexisting_inconsistency", false);

        HeadlessChangeSetStore.Entry entry = changeSets.lookup(id);
        if (entry == null || entry.discarded) {
            throw failure("unknown_change_set",
                    "Change set '" + id + "' does not exist or was discarded.", false);
        }
        if (entry.committed) {
            throw failure("change_set_already_committed",
                    "Change set '" + id + "' was already committed.", false);
        }
        if (entry.isExpired(changeSets.now())) {
            changeSets.discard(id);
            throw failure("change_set_expired",
                    "Change set '" + id + "' expired at " + entry.expiresAt + "; preview again.", false);
        }
        if (!entry.committable) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("error_code", "change_set_not_committable");
            details.put("committable_reasons", entry.committableReasons);
            details.put("effects_prevented", true);
            throw new HeadlessExecutionException("change_set_not_committable",
                    "Change set '" + id + "' is not committable: " + entry.committableReasons,
                    details, false, null);
        }
        if (entry.requiresInconsistencyConfirmation && !confirmInconsistency) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("error_code", "inconsistency_confirmation_required");
            details.put("requires_inconsistency_confirmation", true);
            details.put("effects_prevented", true);
            throw new HeadlessExecutionException("inconsistency_confirmation_required",
                    "Preview was flagged with requires_inconsistency_confirmation=true; pass "
                            + "confirm_preexisting_inconsistency=true only after explicit confirmation.",
                    details, false, null);
        }
        if (entry.templatePin != null) {
            Map<String, Object> drift = entry.templatePin.verifyUnchanged(projectRoot);
            if (drift != null) {
                throw new HeadlessExecutionException("template_source_conflict",
                        String.valueOf(drift.get("reason")), drift, false, null);
            }
        }
        String currentPolicyDigest = loadedPolicy != null ? loadedPolicy.digest() : null;
        if (confirmPolicyDigest != null && !confirmPolicyDigest.equals(currentPolicyDigest)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("error_code", "policy_digest_mismatch");
            details.put("expected_policy_digest", confirmPolicyDigest);
            details.put("current_policy_digest", currentPolicyDigest);
            details.put("effects_prevented", true);
            throw new HeadlessExecutionException("policy_digest_mismatch",
                    "confirm_policy_digest does not match the active project policy digest.",
                    details, false, null);
        }

        ModelRevision current = currentRevision();
        if (!matchesRevision(expectedRevMap, current) || !entry.baseRevision.equals(current)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("error_code", "revision_conflict");
            details.put("expected_revision", expectedRevMap);
            details.put("base_revision", revisionMap(entry.baseRevision));
            details.put("current_revision", revisionMap(current));
            details.put("effects_prevented", true);
            throw new HeadlessExecutionException("revision_conflict",
                    "Active ontology revision changed since preview; call rebase_change_set or preview again.",
                    details, true, null);
        }

        List<OWLOntologyChange> toApply = new ArrayList<>();
        List<OWLAxiom> actuallyAdded = new ArrayList<>();
        List<OWLAxiom> actuallyRemoved = new ArrayList<>();
        if (!entry.stagedChanges.isEmpty()) {
            for (OWLOntologyChange c : entry.stagedChanges) {
                OWLOntology target = c.getOntology();
                if (target == null || !manager.contains(target)) {
                    throw failure("ontology_not_loaded",
                            "Staged target ontology is no longer loaded in the headless workspace.",
                            false);
                }
                if (c instanceof AddAxiom add && !target.containsAxiom(add.getAxiom())) {
                    toApply.add(add);
                    actuallyAdded.add(add.getAxiom());
                } else if (c instanceof RemoveAxiom rem && target.containsAxiom(rem.getAxiom())) {
                    toApply.add(rem);
                    actuallyRemoved.add(rem.getAxiom());
                }
            }
            if (!toApply.isEmpty()) {
                applyAndRecordChanges("commit change set " + entry.id, toApply);
            }
        } else {
            Set<OWLOntology> closure = activeOntology.getImportsClosure();
            var df = manager.getOWLDataFactory();
            Set<OWLEntity> toDeclare = new LinkedHashSet<>();

            for (OWLAxiom ax : entry.addedAxioms) {
                if (!activeOntology.containsAxiom(ax)) {
                    toApply.add(new AddAxiom(activeOntology, ax));
                    actuallyAdded.add(ax);
                    if (!entry.strict) {
                        for (OWLEntity ent : ax.getSignature()) {
                            if (!ent.isBuiltIn() && !isDeclaredInClosure(ent, closure)) {
                                toDeclare.add(ent);
                            }
                        }
                    }
                }
            }
            for (OWLEntity ent : toDeclare) {
                OWLAxiom decl = df.getOWLDeclarationAxiom(ent);
                if (!activeOntology.containsAxiom(decl) && !actuallyAdded.contains(decl)) {
                    toApply.add(new AddAxiom(activeOntology, decl));
                    actuallyAdded.add(decl);
                }
            }
            for (OWLAxiom ax : entry.removedAxioms) {
                if (activeOntology.containsAxiom(ax)) {
                    toApply.add(new RemoveAxiom(activeOntology, ax));
                    actuallyRemoved.add(ax);
                }
            }

            if (!toApply.isEmpty()) {
                manager.applyChanges(toApply);
                String txLabel = HeadlessChangeSetStore.KIND_TEMPLATE.equals(entry.kind)
                        ? "commit template change set " + entry.id
                        : "commit change set " + entry.id;
                history.record(new HeadlessSessionHistory.Transaction(
                        txLabel, activeOntology.getOntologyID(), actuallyAdded, actuallyRemoved));
                dirtyIds.add(activeOntology.getOntologyID());
                sessionRevision.incrementAndGet();
                invalidateClassification();
            }
        }
        entry.committed = true;

        ModelRevision updated = currentRevision();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("change_set_id", entry.id);
        out.put("committed", true);
        out.put("applied_changes", toApply.size());
        out.put("added_axioms", actuallyAdded.size());
        out.put("removed_axioms", actuallyRemoved.size());
        out.put("base_revision", revisionMap(entry.baseRevision));
        out.put("new_revision", revisionMap(updated));
        out.put("undo_depth", history.undoDepth());
        out.put("can_undo", history.canUndo());
        out.put("can_redo", history.canRedo());
        out.put("dirty", dirtyIds.contains(activeOntology.getOntologyID()));
        return out;
    }

    Map<String, Object> discardChangeSet(Map<String, Object> args) {
        String id = reqNonBlank(args, "change_set_id");
        boolean discarded = changeSets.discard(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("change_set_id", id);
        out.put("discarded", discarded);
        if (!discarded) {
            out.put("error_code", "unknown_change_set");
        }
        return out;
    }

    Map<String, Object> rebaseChangeSet(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String id = reqNonBlank(args, "change_set_id");
        int ttlSeconds = integer(args, "ttl_seconds", 900, 1, 3_600);
        HeadlessChangeSetStore.Entry source = changeSets.lookup(id);
        if (source == null || source.discarded) {
            throw failure("unknown_change_set",
                    "Change set '" + id + "' does not exist or was discarded.", false);
        }
        if (source.committed) {
            throw failure("change_set_already_committed",
                    "Change set '" + id + "' was already committed and cannot be rebased.", false);
        }
        if (source.isExpired(changeSets.now())) {
            changeSets.discard(id);
            throw failure("change_set_expired",
                    "Change set '" + id + "' expired at " + source.expiresAt + "; preview again.", false);
        }
        if (source.templatePin != null) {
            Map<String, Object> drift = source.templatePin.verifyUnchanged(projectRoot);
            if (drift != null) {
                throw new HeadlessExecutionException("template_source_conflict",
                        String.valueOf(drift.get("reason")), drift, false, null);
            }
        }

        // Re-resolve operations against current ontology without mutating live state.
        OWLOntologyManager probeMgr = OwlManagers.create();
        OWLOntology probeRoot;
        try {
            probeRoot = cloneClosure(probeMgr, activeOntology, activeOntology.getImportsClosure());
        } catch (OWLOntologyCreationException e) {
            throw failure("rebase_failed", "Could not clone closure for rebase: " + e.getMessage(), false);
        }
        Map<IRI, Set<org.semanticweb.owlapi.model.EntityType<?>>> batchDeclared =
                collectBatchDeclarations(probeRoot, source.replayOperations, source.strict);
        List<String> currentResolved = new ArrayList<>(source.replayOperations.size());
        try {
            for (Map<String, Object> opMap : source.replayOperations) {
                String op = optEnum(opMap, "op", "add", Set.of("add", "remove"));
                OWLAxiom axiom = HeadlessAxiomBuilder.build(probeRoot,
                        probeRoot.getImportsClosure(), opMap, source.strict, batchDeclared);
                currentResolved.add(op + "|" + axiom);
            }
        } catch (RuntimeException reResolveErr) {
            Map<String, Object> failed = new LinkedHashMap<>();
            failed.put("change_set_id", source.id);
            failed.put("rebased", false);
            failed.put("error_code", "rebase_failed");
            failed.put("reason", reResolveErr.getMessage() == null
                    ? reResolveErr.getClass().getSimpleName() : reResolveErr.getMessage());
            failed.put("base_revision", revisionMap(source.baseRevision));
            failed.put("current_revision", revisionMap(currentRevision()));
            return failed;
        }

        if (!currentResolved.equals(source.resolvedSignature)) {
            List<Map<String, Object>> conflicts = new ArrayList<>();
            int total = 0;
            int count = Math.max(source.resolvedSignature.size(), currentResolved.size());
            for (int i = 0; i < count; i++) {
                String was = i < source.resolvedSignature.size() ? source.resolvedSignature.get(i) : null;
                String now = i < currentResolved.size() ? currentResolved.get(i) : null;
                if (java.util.Objects.equals(was, now)) continue;
                total++;
                if (conflicts.size() < 25) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("position", i);
                    row.put("was", was);
                    row.put("now", now);
                    conflicts.add(row);
                }
            }
            OWLOntologyID oid = activeOntology.getOntologyID();
            Map<String, Object> activeObj = new LinkedHashMap<>();
            activeObj.put("iri", oid.getOntologyIRI().isPresent() ? oid.getOntologyIRI().get().toString() : null);
            activeObj.put("version_iri", oid.getVersionIRI().isPresent() ? oid.getVersionIRI().get().toString() : null);
            Map<String, Object> conflictOut = new LinkedHashMap<>();
            conflictOut.put("change_set_id", source.id);
            conflictOut.put("rebased", false);
            conflictOut.put("error_code", "rebase_conflict");
            conflictOut.put("reason", "Re-resolution at the current revision produced a different result; "
                    + "review the differing positions, then preview the corrected request explicitly.");
            conflictOut.put("conflicts", conflicts);
            conflictOut.put("total_conflicts", total);
            if (total > conflicts.size()) {
                conflictOut.put("conflicts_truncated", true);
            }
            conflictOut.put("active_ontology", activeObj);
            conflictOut.put("base_revision", revisionMap(source.baseRevision));
            conflictOut.put("current_revision", revisionMap(currentRevision()));
            return conflictOut;
        }

        Map<String, Object> replayArgs = new LinkedHashMap<>();
        replayArgs.put("operations", source.replayOperations);
        replayArgs.put("strict", source.strict);
        if (!source.requestedGates.isEmpty()) {
            replayArgs.put("gates", source.requestedGates);
        }
        if (source.requestedTimeout != null) {
            replayArgs.put("timeout_ms", source.requestedTimeout);
        }
        replayArgs.put("include_impact", source.includeImpact);
        replayArgs.put("ttl_seconds", ttlSeconds);

        Map<String, Object> rebased = new LinkedHashMap<>(
                previewChangeSet(replayArgs, source.templatePin, source.extraTemplateFields));
        rebased.put("rebased", true);
        rebased.put("previous_change_set_id", source.id);
        rebased.put("resolution_verified", true);
        return rebased;
    }

    Map<String, Object> undoChange(Map<String, Object> args) throws IOException {
        ensureLoaded();
        if (bool(args, "peek", false)) {
            return history.peekUndo(activeOntology.getImportsClosure());
        }
        HeadlessSessionHistory.StepOutcome step = history.undo(manager, activeOntology);
        if (step == null) {
            throw failure("nothing_to_undo", "Nothing to undo.", false);
        }
        if (step.affectedOntologyIds().isEmpty()) {
            dirtyIds.add(activeOntology.getOntologyID());
        } else {
            dirtyIds.addAll(step.affectedOntologyIds());
        }
        sessionRevision.incrementAndGet();
        invalidateClassification();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("undone", true);
        out.put("message", "Undid the last change (" + step.label() + ").");
        out.put("axioms_before", step.axiomsBefore());
        out.put("axioms_after", step.axiomsAfter());
        out.put("net_axiom_change", step.axiomsAfter() - step.axiomsBefore());
        out.put("undo_depth", step.undoDepth());
        out.put("can_undo", step.canUndo());
        out.put("can_redo", step.canRedo());
        out.put("dirty", dirtyIds.contains(activeOntology.getOntologyID()));
        out.put("new_revision", revisionMap(currentRevision()));
        return out;
    }

    Map<String, Object> redoChange() throws IOException {
        ensureLoaded();
        HeadlessSessionHistory.StepOutcome step = history.redo(manager, activeOntology);
        if (step == null) {
            throw failure("nothing_to_redo", "Nothing to redo.", false);
        }
        if (step.affectedOntologyIds().isEmpty()) {
            dirtyIds.add(activeOntology.getOntologyID());
        } else {
            dirtyIds.addAll(step.affectedOntologyIds());
        }
        sessionRevision.incrementAndGet();
        invalidateClassification();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("redone", true);
        out.put("message", "Redid the last undone change (" + step.label() + ").");
        out.put("axioms_before", step.axiomsBefore());
        out.put("axioms_after", step.axiomsAfter());
        out.put("net_axiom_change", step.axiomsAfter() - step.axiomsBefore());
        out.put("undo_depth", step.undoDepth());
        out.put("can_undo", step.canUndo());
        out.put("can_redo", step.canRedo());
        out.put("dirty", dirtyIds.contains(activeOntology.getOntologyID()));
        out.put("new_revision", revisionMap(currentRevision()));
        return out;
    }

    Map<String, Object> saveOntology(Map<String, Object> args) throws IOException {
        ensureLoaded();
        String ontologyIri = optText(args, "ontology_iri");
        String pathArg = optText(args, "path");
        String formatArg = optText(args, "format");
        boolean all = bool(args, "all", false);
        boolean verifyRoundTrip = bool(args, "verify_round_trip", false);
        boolean atomic = bool(args, "atomic", false);
        boolean backup = bool(args, "backup", false);
        boolean policyBootstrap = bool(args, "policy_bootstrap", false);
        String onLossy = optEnum(args, "on_lossy", "warn", Set.of("warn", "fail"));

        if (policyBootstrap && pathArg == null) {
            throw failure("invalid_request",
                    "'policy_bootstrap' requires an explicit 'path'.", false);
        }

        if (all && (ontologyIri != null || pathArg != null || formatArg != null)) {
            throw failure("invalid_request",
                    "'all' saves every dirty ontology to its existing document and cannot be combined with 'ontology_iri', 'path', or 'format'.",
                    false);
        }
        io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat explicitFormat = null;
        if (formatArg != null) {
            try {
                explicitFormat = io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat.parse(formatArg);
            } catch (IllegalArgumentException invalid) {
                throw failure("invalid_request", invalid.getMessage(), false);
            }
        }
        HeadlessOntologySaver.Options saveOpts = new HeadlessOntologySaver.Options(
                explicitFormat, verifyRoundTrip, atomic, backup, onLossy);

        if (all) {
            List<Map<String, Object>> savedRows = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            for (OWLOntology ont : new ArrayList<>(manager.getOntologies())) {
                if (!dirtyIds.contains(ont.getOntologyID())) continue;
                Path target = documentPaths.get(ont);
                if (target == null) {
                    skipped.add(ontologyLabel(ont.getOntologyID()));
                    continue;
                }
                HeadlessOntologySaver.SaveOutcome outcome = saveOneOntology(ont, target, saveOpts);
                dirtyIds.remove(ont.getOntologyID());
                savedRows.add(outcome.toMap());
            }
            if (!savedRows.isEmpty()) {
                sessionRevision.incrementAndGet();
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("saved", true);
            out.put("all", true);
            out.put("saved_count", savedRows.size());
            out.put("saved_ontologies", savedRows);
            out.put("skipped", skipped);
            out.put("dirty", dirtyIds.contains(activeOntology.getOntologyID()));
            out.put("new_revision", revisionMap(currentRevision()));
            return out;
        }

        OWLOntology targetOntology;
        if (ontologyIri != null) {
            targetOntology = findSessionOntology(ontologyIri);
            if (targetOntology == null) {
                throw failure("ontology_not_found",
                        "No loaded ontology matches ontology_iri='" + ontologyIri + "'.", false);
            }
        } else {
            targetOntology = activeOntology;
        }

        Path boundPath = documentPaths.get(targetOntology);
        if (boundPath == null && targetOntology == activeOntology) {
            boundPath = activeDocumentPath;
        }
        Path targetPath;
        if (pathArg != null) {
            try {
                targetPath = HeadlessOntologySaver.resolveConfinedDestination(projectRoot, pathArg);
            } catch (IOException escape) {
                throw failure("path_outside_project", escape.getMessage(), false);
            }
        } else if (boundPath != null) {
            targetPath = boundPath;
        } else {
            throw failure("no_document_path",
                    "Target ontology has no bound local document path; pass a project-relative 'path'.",
                    false);
        }

        boolean writeOnlyExport = false;
        if (explicitFormat != null) {
            writeOnlyExport = explicitFormat.isWriteOnly();
        } else if (pathArg != null) {
            try {
                var inferred = io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat
                        .fromPathExtension(targetPath.getFileName().toString());
                writeOnlyExport = inferred != null && inferred.isWriteOnly();
            } catch (IllegalArgumentException invalid) {
                throw failure("invalid_request", invalid.getMessage(), false);
            }
        }
        if (writeOnlyExport && pathArg == null) {
            throw failure("invalid_request",
                    "Write-only export formats require an explicit 'path' so the ontology document is not overwritten.",
                    false);
        }

        HeadlessOntologySaver.SaveOutcome outcome = saveOneOntology(targetOntology, targetPath, saveOpts);
        if (!writeOnlyExport) {
            if (targetOntology == activeOntology) {
                activeDocumentPath = outcome.path();
            }
            documentPaths.put(targetOntology, outcome.path());
            dirtyIds.remove(targetOntology.getOntologyID());
            sessionRevision.incrementAndGet();
        }

        Map<String, Object> out = new LinkedHashMap<>(outcome.toMap());
        if (ontologyIri != null) {
            out.put("ontology", ontologyLabel(targetOntology.getOntologyID()));
        }
        out.put("dirty", dirtyIds.contains(targetOntology.getOntologyID()));
        out.put("new_revision", revisionMap(currentRevision()));
        return out;
    }

    private HeadlessOntologySaver.SaveOutcome saveOneOntology(OWLOntology ont, Path target,
            HeadlessOntologySaver.Options saveOpts) throws IOException {
        try {
            return HeadlessOntologySaver.save(manager, ont, projectRoot, target, saveOpts);
        } catch (HeadlessOntologySaver.LossyFormatException lossy) {
            throw new HeadlessExecutionException("lossy_format_refused",
                    lossy.getMessage(), lossy.details(), false, lossy);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage(), false);
        }
    }

    private ModelRevision currentRevision() {
        OntologyFingerprint fp = OntologyFingerprints.compute(activeOntology);
        return new ModelRevision(workspaceId, sessionRevision.get(),
                fp.semanticFingerprint(), fp.documentFingerprint());
    }

    private static Map<String, Object> revisionMap(ModelRevision rev) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("workspace_id", rev.workspaceId());
        m.put("session_revision", rev.sessionRevision());
        m.put("semantic_fingerprint", rev.semanticFingerprint());
        m.put("document_fingerprint", rev.documentFingerprint());
        return m;
    }

    private static boolean matchesRevision(Map<String, Object> expected, ModelRevision actual) {
        Object ws = expected.get("workspace_id");
        Object sr = expected.get("session_revision");
        Object sf = expected.get("semantic_fingerprint");
        Object df = expected.get("document_fingerprint");
        if (!(ws instanceof String wsStr) || !(sr instanceof Number srNum)
                || !(sf instanceof String sfStr) || !(df instanceof String dfStr)) {
            return false;
        }
        return actual.workspaceId().equals(wsStr)
                && actual.sessionRevision() == srNum.longValue()
                && actual.semanticFingerprint().equals(sfStr)
                && actual.documentFingerprint().equals(dfStr);
    }

    private static boolean isDeclaredInClosure(OWLEntity entity, Set<OWLOntology> closure) {
        for (OWLOntology ont : closure) {
            if (ont.isDeclared(entity)) {
                return true;
            }
        }
        return false;
    }

    private static Map<IRI, Set<org.semanticweb.owlapi.model.EntityType<?>>> collectBatchDeclarations(
            OWLOntology isolatedRoot, List<?> opList, boolean strict) {
        Map<IRI, Set<org.semanticweb.owlapi.model.EntityType<?>>> batchDeclared = new LinkedHashMap<>();
        if (strict) {
            return batchDeclared;
        }
        for (Object rawOp : opList) {
            if (!(rawOp instanceof Map<?, ?> m)) continue;
            Object rawOpType = m.get("op");
            String opKind = rawOpType instanceof String s ? s.trim().toLowerCase(Locale.ROOT) : "add";
            if (!"add".equals(opKind)) continue;
            Object axType = m.get("axiom_type");
            if (!(axType instanceof String s) || !"declaration".equalsIgnoreCase(s.trim())) continue;
            Object entRef = m.get("entity");
            Object entType = m.get("entity_type");
            if (!(entRef instanceof String) || !(entType instanceof String)) continue;
            try {
                @SuppressWarnings("unchecked")
                OWLAxiom declAx = HeadlessAxiomBuilder.build(isolatedRoot, isolatedRoot.getImportsClosure(),
                        (Map<String, Object>) m, false);
                if (declAx instanceof org.semanticweb.owlapi.model.OWLDeclarationAxiom da) {
                    OWLEntity de = da.getEntity();
                    batchDeclared.computeIfAbsent(de.getIRI(), ignored -> new LinkedHashSet<>())
                            .add(de.getEntityType());
                }
            } catch (RuntimeException ignored) {
                // Individual operation errors are reported cleanly during main loop.
            }
        }
        return batchDeclared;
    }

    private boolean isOnlyReasonerInconsistentWithBaseline(Map<String, Object> preflight,
            Integer requestedTimeout) {
        if (!(preflight.get("stages") instanceof List<?> stageList)) {
            return false;
        }
        boolean reasonerFailedInconsistent = false;
        for (Object item : stageList) {
            if (!(item instanceof Map<?, ?> row)) continue;
            String stage = String.valueOf(row.get("stage"));
            String status = String.valueOf(row.get("status"));
            if ("reasoner".equals(stage)) {
                if (!"fail".equals(status)) return false;
                if (row.get("details") instanceof Map<?, ?> details
                        && Boolean.FALSE.equals(details.get("consistent"))) {
                    reasonerFailedInconsistent = true;
                } else {
                    return false;
                }
            } else if ("fail".equals(status) || "error".equals(status)) {
                return false;
            }
        }
        if (!reasonerFailedInconsistent) {
            return false;
        }
        try {
            int timeoutMs = requestedTimeout != null ? requestedTimeout : 120_000;
            QcStageExecution baseReason = HeadlessQcStageService.reason(
                    activeOntology, reasonerFactory, null, timeoutMs, 5, null, false).execution();
            return baseReason.details() != null
                    && Boolean.FALSE.equals(baseReason.details().get("consistent"));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private Map<String, Object> runPreflightGates(OWLOntology isolatedRoot,
            List<String> requestedGates, Integer requestedTimeout) {
        Set<OWLOntology> closure = isolatedRoot.getImportsClosure();
        boolean usePolicy = loadedPolicy != null && loadedPolicy.loaded() && loadedPolicy.valid()
                && requestedGates.isEmpty();
        int timeoutMs = requestedTimeout != null ? requestedTimeout : 120_000;
        String failOn = "warn";
        String profileName = "DL";
        Set<String> stages;

        if (usePolicy) {
            Map<String, Object> validation = object(loadedPolicy.effective().get("validation"));
            Map<String, Object> reasoning = object(loadedPolicy.effective().get("reasoning"));
            failOn = validation.get("fail_on") instanceof String f ? f : "warn";
            if (reasoning.get("timeout_ms") instanceof Number n) {
                timeoutMs = requestedTimeout == null
                        ? n.intValue() : Math.min(requestedTimeout, n.intValue());
            }
            profileName = ValidationSupport.policyOwlProfile(loadedPolicy);
            stages = new LinkedHashSet<>();
            if (validation.get("required_stages") instanceof List<?> req) {
                for (Object s : req) {
                    if (s != null) {
                        stages.add(String.valueOf(s));
                    }
                }
            }
            if (stages.isEmpty()) {
                stages = new LinkedHashSet<>(List.of("reasoner", "profile", "governance", "structural"));
            }
        } else {
            if (!requestedGates.isEmpty()) {
                stages = new LinkedHashSet<>();
                for (String g : requestedGates) {
                    if ("invariants".equals(g) || "shacl".equals(g) || "cqs".equals(g)) {
                        throw failure("invalid_request",
                                "Preflight gate '" + g + "' is not supported in headless "
                                        + "preview_change_set; run run_project_qc for "
                                        + "policy-backed invariants/cqs/shacl.",
                                false);
                    }
                    if (!Set.of("reasoner", "profile", "governance", "structural").contains(g)) {
                        throw failure("invalid_request", "Unknown preflight gate '" + g + "'.", false);
                    }
                    stages.add(g);
                }
            } else {
                stages = new LinkedHashSet<>(List.of("reasoner", "profile", "governance", "structural"));
            }
        }

        List<QcStageExecution> executions = new ArrayList<>();
        if (stages.contains("reasoner")) {
            executions.add(HeadlessQcStageService.reason(
                    isolatedRoot, reasonerFactory, null, timeoutMs, 25, null, false).execution());
        }
        if (stages.contains("profile")) {
            executions.add(HeadlessQcStageService.profile(isolatedRoot, profileName, 25));
        }
        if (stages.contains("governance")) {
            if (loadedPolicy != null && loadedPolicy.loaded() && loadedPolicy.valid()) {
                io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig gov =
                        io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig
                                .fromPolicy(loadedPolicy);
                executions.add(GovernanceQcService.evaluate(
                        isolatedRoot, closure, gov.iriPattern(), gov.requiredNamespaces(),
                        gov.requiredAnnotations(), true, gov.rules(), LocalDate.now(clock),
                        List.of(), 25,
                        GovernanceQcService.Presentation.canonical()).execution());
            } else {
                executions.add(GovernanceQcService.evaluate(
                        isolatedRoot, closure, null, List.of(), List.of(), true,
                        PolicyGovernanceService.Rules.empty(), LocalDate.now(clock), List.of(), 25,
                        GovernanceQcService.Presentation.canonical()).execution());
            }
        }
        if (stages.contains("structural")) {
            io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig.StructuralSettings structural =
                    io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig.structuralSettings(loadedPolicy);
            executions.add(StructuralQcService.evaluate(
                    isolatedRoot, closure, structural.disabled(), structural.severityOverrides(), true,
                    io.github.hakjuoh.protege_mcp.core.qc.PolicyGovernanceConfig.policyHints(loadedPolicy))
                    .execution());
        }
        if (stages.contains("interoperability") && loadedPolicy != null && loadedPolicy.valid()
                && loadedPolicy.effective().get("interoperability") instanceof Map<?, ?>) {
            executions.add(HeadlessQcStageService.interoperability(isolatedRoot, loadedPolicy));
        }

        OntologyFingerprint fp = OntologyFingerprints.compute(isolatedRoot);
        List<String> snapshotStages = executions.stream()
                .filter(e -> e.verdict().ran() && !e.verdict().executionError())
                .map(QcStageExecution::stage).toList();
        ProjectQcRequest req = new ProjectQcRequest(
                loadedPolicy != null && loadedPolicy.loaded(),
                loadedPolicy == null ? null : loadedPolicy.pluginVersion(),
                loadedPolicy == null ? null : loadedPolicy.digest(),
                new ArrayList<>(stages), failOn, fp, reasonerName(), true,
                null, "isolated", snapshotStages, true, fp.semanticFingerprint());
        ProjectQcReport report = ProjectQcService.aggregate(req, executions);
        return new LinkedHashMap<>(report.toMap());
    }

    private void ensurePolicyLoaded() throws IOException {
        if (loadedPolicy != null && projectRoot != null && manager != null) {
            return;
        }
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        if (!policy.loaded() || !policy.valid() || policy.projectRoot() == null) {
            throw invalidPolicyFailure(policy, policyPath);
        }
        this.loadedPolicy = policy;
        this.projectRoot = policy.projectRoot().toRealPath();
        if (this.manager == null) {
            this.manager = OwlManagers.create();
        }
    }

    private void ensureLoaded() throws IOException {
        if (activeOntology != null) {
            return;
        }
        ensurePolicyLoaded();
        try (WorkspaceSnapshot snapshot = fsWorkspaces.get().capture()) {
            this.manager = OwlManagers.create();
            this.activeOntology = cloneClosure(manager, snapshot.root(), snapshot.closure());
            List<Path> rootAssets = loadedPolicy.assets().getOrDefault("root_artifact", List.of());
            this.activeDocumentPath = rootAssets.isEmpty() ? null : rootAssets.get(0);
            if (activeDocumentPath != null) {
                documentPaths.put(activeOntology, activeDocumentPath);
            }
        } catch (OWLOntologyCreationException e) {
            throw new HeadlessExecutionException("load_failed",
                    "Could not initialize headless session workspace: " + e.getMessage(),
                    Map.of("effects_prevented", true), false, e);
        } catch (IOException e) {
            throw workspaceCaptureFailure(e, this.projectRoot);
        }
    }

    static boolean isUnsafePolicySource(ProjectPolicy policy) {
        return policy != null && policy.issues() != null && policy.issues().stream().anyMatch(issue ->
                "policy_symlink_forbidden".equals(issue.code())
                        || "policy_symlink_escape".equals(issue.code())
                        || "policy_changed_during_read".equals(issue.code()));
    }

    static HeadlessExecutionException invalidPolicyFailure(ProjectPolicy policy, Path policyPath) {
        List<Map<String, Object>> issueRows = new ArrayList<>();
        List<Map<String, Object>> errorRows = new ArrayList<>();
        List<String> summaryParts = new ArrayList<>();
        if (policy != null && policy.issues() != null) {
            for (var issue : policy.issues()) {
                String safeMsg = sanitizeDiagnosticText(issue.message(), policy.projectRoot());
                if (issueRows.size() < 16) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("severity", issue.severity());
                    row.put("code", issue.code());
                    if (issue.path() != null && !issue.path().isBlank()) {
                        row.put("path", issue.path());
                    }
                    row.put("message", safeMsg);
                    issueRows.add(row);
                }
                if ("error".equalsIgnoreCase(issue.severity())) {
                    if (errorRows.size() < 10) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("code", issue.code());
                        if (issue.path() != null && !issue.path().isBlank()) {
                            row.put("path", issue.path());
                        }
                        row.put("message", safeMsg);
                        errorRows.add(row);
                    }
                    if (summaryParts.size() < 4) {
                        String where = issue.path() == null || issue.path().isBlank()
                                ? issue.code() : issue.code() + " (" + issue.path() + ")";
                        summaryParts.add(where + ": " + safeMsg);
                    }
                }
            }
        }
        String suffix = summaryParts.isEmpty()
                ? (policy == null || !policy.loaded()
                        ? " Policy file could not be loaded."
                        : "")
                : " Issues: " + String.join("; ", summaryParts);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("effects_prevented", true);
        if (!issueRows.isEmpty()) {
            details.put("policy_issues", issueRows);
        }
        if (!errorRows.isEmpty()) {
            details.put("policy_errors", errorRows);
        }
        return new HeadlessExecutionException(
                "policy_invalid",
                "Headless session workspace requires a valid project policy at '"
                        + (policyPath == null ? "" : policyPath.getFileName()) + "'." + suffix,
                details, false, null);
    }

    static HeadlessExecutionException workspaceCaptureFailure(IOException error, Path projectRoot) {
        String detail = sanitizeDiagnosticText(
                error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage(),
                projectRoot);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("effects_prevented", true);
        details.put("hint",
                "Verify root_ontology IRI and local catalog-v001.xml mappings for all owl:imports.");
        return new HeadlessExecutionException(
                "workspace_capture_failed",
                "Could not capture project workspace: " + detail,
                details, false, error);
    }

    static String sanitizeDiagnosticText(String raw, Path projectRoot) {
        if (raw == null || raw.isBlank()) {
            return "unknown error";
        }
        String sanitized = raw;
        if (projectRoot != null) {
            Path norm = projectRoot.toAbsolutePath().normalize();
            String rootStr = norm.toString();
            sanitized = sanitized.replace(norm.toUri().toString(), "./")
                    .replace(rootStr + java.io.File.separator, "./")
                    .replace(rootStr, ".");
        }
        // Scrub any remaining non-project absolute paths while keeping IRIs (http://, https://, urn:) intact
        sanitized = sanitized.replaceAll("(?<![A-Za-z0-9_:])/(?:Users|home|var|tmp|private|etc|opt)/[^\\s'\"\\]\\),;]+", "[PATH]");
        if (sanitized.length() > 1024) {
            sanitized = sanitized.substring(0, 1021) + "...";
        }
        return sanitized;
    }

    private static OWLOntology cloneClosure(OWLOntologyManager targetMgr, OWLOntology root,
            Set<OWLOntology> closure) throws OWLOntologyCreationException {
        OWLOntology clonedRoot = null;
        Map<OWLOntology, OWLOntology> clones = new LinkedHashMap<>();
        for (OWLOntology src : closure) {
            OWLOntology copy = targetMgr.createOntology(src.getOntologyID());
            targetMgr.addAxioms(copy, src.getAxioms());
            src.getAnnotations().forEach(ann ->
                    targetMgr.applyChange(new AddOntologyAnnotation(copy, ann)));
            OWLDocumentFormat srcFmt = src.getOWLOntologyManager().getOntologyFormat(src);
            if (srcFmt instanceof PrefixDocumentFormat srcPrefix) {
                OWLDocumentFormat dstFmt = targetMgr.getOntologyFormat(copy);
                if (dstFmt instanceof PrefixDocumentFormat dstPrefix) {
                    dstPrefix.copyPrefixesFrom(srcPrefix);
                } else {
                    org.semanticweb.owlapi.formats.TurtleDocumentFormat ttl =
                            new org.semanticweb.owlapi.formats.TurtleDocumentFormat();
                    ttl.copyPrefixesFrom(srcPrefix);
                    targetMgr.setOntologyFormat(copy, ttl);
                }
            }
            clones.put(src, copy);
            if (src.equals(root)) {
                clonedRoot = copy;
            }
        }
        for (var entry : clones.entrySet()) {
            OWLOntology src = entry.getKey();
            OWLOntology copy = entry.getValue();
            for (OWLImportsDeclaration decl : src.getImportsDeclarations()) {
                targetMgr.applyChange(new AddImport(copy, decl));
            }
        }
        return clonedRoot != null ? clonedRoot : targetMgr.createOntology(root.getOntologyID());
    }

    private Path authorizeLocalSource(String source) throws IOException {
        String trimmed = source.trim();
        if (isRemoteScheme(trimmed)) {
            throw failure("network_denied",
                    "Remote URL '" + source + "' is rejected: stdio runs strictly offline (--no-network).",
                    false);
        }
        Path candidate;
        try {
            if (trimmed.startsWith("file:")) {
                candidate = Path.of(URI.create(trimmed));
            } else {
                Path p = Path.of(trimmed);
                candidate = p.isAbsolute() ? p.normalize() : projectRoot.resolve(p).normalize();
            }
        } catch (IllegalArgumentException e) {
            throw failure("invalid_request", "Invalid local path '" + source + "': " + e.getMessage(),
                    false);
        }
        if (Files.isSymbolicLink(candidate)) {
            throw failure("path_outside_project",
                    "Symbolic links are not permitted: '" + source + "'.", false);
        }
        if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            throw failure("not_found", "Ontology file does not exist: '" + source + "'.", false);
        }
        Path real = candidate.toRealPath();
        if (!real.startsWith(projectRoot) || !Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS)) {
            throw failure("path_outside_project",
                    "Source '" + source + "' escapes canonical project_root '" + projectRoot + "'.",
                    false);
        }
        return real;
    }

    private Path authorizePolicyPath(String raw) throws IOException {
        try {
            Path p = Path.of(raw);
            Path candidate = p.isAbsolute() ? p.normalize() : projectRoot.resolve(p).normalize();
            if (Files.isSymbolicLink(candidate) || !Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
                throw failure("path_outside_project", "Invalid policy_path '" + raw + "'.", false);
            }
            Path real = candidate.toRealPath();
            if (!real.startsWith(projectRoot)) {
                throw failure("path_outside_project", "policy_path escapes project_root.", false);
            }
            return real;
        } catch (InvalidPathException e) {
            throw failure("invalid_request", "Invalid policy_path '" + raw + "'.", false);
        }
    }

    private static Map<String, Object> impactSummary(SyntacticImpactService.Result impact,
            Set<OWLOntology> closure) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("added_count", impact.addedCount());
        out.put("removed_count", impact.removedCount());
        out.put("directly_affected", impact.directlyAffectedMap(25));
        out.put("referencing_axioms", HeadlessEntitySupport.axiomList(
                impact.referencingAxioms(), closure, 25));
        out.put("downstream", impact.downstream().toMap(25));
        out.put("foreign_reaxiomatization_count", impact.foreignReaxiomatization().size());
        out.put("deprecated_terms_count", impact.deprecatedTerms().size());
        return out;
    }

    private static Map<String, Path> collectCatalogMappings(Path projectRoot, Path targetFile)
            throws IOException {
        Map<String, Path> mappings = new LinkedHashMap<>();
        List<Path> seeds = new ArrayList<>();
        if (targetFile.getParent() != null) {
            seeds.add(targetFile.getParent().resolve("catalog-v001.xml"));
        }
        Path rootCat = projectRoot.resolve("catalog-v001.xml");
        if (!seeds.contains(rootCat)) {
            seeds.add(rootCat);
        }
        Set<Path> visited = new LinkedHashSet<>();
        List<Path> queue = new ArrayList<>(seeds);
        for (int i = 0; i < queue.size() && visited.size() < 16; i++) {
            Path candidate = queue.get(i).toAbsolutePath().normalize();
            if (!candidate.startsWith(projectRoot)
                    || Files.isSymbolicLink(candidate)
                    || !Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            Path realCat = candidate.toRealPath();
            if (!realCat.startsWith(projectRoot) || !visited.add(realCat)) {
                continue;
            }
            OfflineCatalog.Document doc = OfflineCatalog.read(realCat);
            for (OfflineCatalog.Entry entry : doc.entries()) {
                URI resolved = entry.resolved();
                if (resolved != null && "file".equalsIgnoreCase(resolved.getScheme())) {
                    try {
                        Path target = Path.of(resolved).toAbsolutePath().normalize();
                        if (target.startsWith(projectRoot) && !Files.isSymbolicLink(target)
                                && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                            Path realTarget = target.toRealPath();
                            if (realTarget.startsWith(projectRoot)) {
                                mappings.putIfAbsent(entry.name(), realTarget);
                            }
                        }
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            for (URI next : doc.nextCatalogs()) {
                if (next != null && "file".equalsIgnoreCase(next.getScheme())) {
                    try {
                        queue.add(Path.of(next));
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        }
        return mappings;
    }

    private OWLOntology findLoadedByIdOrDoc(OWLOntologyID id, Path docFile) {
        if (!id.isAnonymous() && manager.contains(id)) {
            return manager.getOntology(id);
        }
        for (Map.Entry<OWLOntology, Path> e : documentPaths.entrySet()) {
            if (docFile.equals(e.getValue())) {
                return e.getKey();
            }
        }
        return null;
    }

    private void invalidateClassification() {
        if (!"REASONER_NOT_INITIALIZED".equals(reasonerStatus)) {
            reasonerStatus = "OUT_OF_SYNC";
        }
        classifiedSnapshot = null;
        lastUnsatisfiable = List.of();
        lastSwrlWarning = null;
    }

    private String reasonerName() {
        return HeadlessReasonerRegistry.displayName(reasonerFactory);
    }

    private static Set<OWLAxiom> relatedLogicalAxioms(OWLAxiom target, Set<OWLOntology> closure,
            int max) {
        Set<OWLAxiom> out = new LinkedHashSet<>();
        for (OWLEntity entity : target.getSignature()) {
            for (OWLOntology ont : closure) {
                for (OWLAxiom ax : ont.getReferencingAxioms(entity)) {
                    if (ax.isLogicalAxiom()) {
                        out.add(ax);
                        if (out.size() >= max) {
                            return out;
                        }
                    }
                }
            }
        }
        return out;
    }

    private static boolean satisfiabilityChecked(Map<String, Object> preflight) {
        if (!(preflight.get("stages") instanceof List<?> list)) {
            return false;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> row && "reasoner".equals(row.get("stage"))) {
                return Boolean.TRUE.equals(row.get("ran"))
                        && !Boolean.TRUE.equals(row.get("error"));
            }
        }
        return false;
    }

    private static boolean isRemoteScheme(String ref) {
        String low = ref.toLowerCase(Locale.ROOT);
        return low.startsWith("http://") || low.startsWith("https://") || low.startsWith("ftp://");
    }

    private static String ontologyLabel(OWLOntologyID id) {
        if (id.isAnonymous()) {
            return "<anonymous>";
        }
        return id.getOntologyIRI().isPresent() ? id.getOntologyIRI().get().toString() : "<anonymous>";
    }

    static HeadlessExecutionException failure(String code, String msg, boolean retryable) {
        return new HeadlessExecutionException(code, msg, Map.of("effects_prevented", true),
                retryable, null);
    }

    private static String reqNonBlank(Map<String, Object> a, String key) {
        Object v = a.get(key);
        if (!(v instanceof String s) || s.isBlank()) {
            throw failure("invalid_request", "Missing or blank required parameter '" + key + "'.",
                    false);
        }
        return s.trim();
    }

    private static String reqTextOrEmpty(Map<String, Object> a, String key) {
        Object v = a.get(key);
        if (!(v instanceof String s)) {
            throw failure("invalid_request", "Missing required string parameter '" + key + "'.",
                    false);
        }
        return s;
    }

    static String optText(Map<String, Object> a, String key) {
        Object v = a.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static String optEnum(Map<String, Object> a, String key, String fallback,
            Set<String> allowed) {
        String v = optText(a, key);
        if (v == null) {
            return fallback;
        }
        String norm = v.toLowerCase(Locale.ROOT);
        if (!allowed.contains(norm)) {
            throw failure("invalid_request",
                    "Invalid value '" + v + "' for '" + key + "'. Expected one of: " + allowed,
                    false);
        }
        return norm;
    }

    static boolean bool(Map<String, Object> a, String key, boolean fallback) {
        Object v = a.get(key);
        if (v == null) {
            return fallback;
        }
        if (!(v instanceof Boolean b)) {
            throw failure("invalid_request", key + " must be a boolean.", false);
        }
        return b;
    }

    static int integer(Map<String, Object> a, String key, int fallback, int min, int max) {
        Object v = a.get(key);
        if (v == null) {
            return fallback;
        }
        if (!(v instanceof Number n)) {
            throw failure("invalid_request", key + " must be an integer.", false);
        }
        int val = n.intValue();
        if (val < min || val > max || n.doubleValue() != val) {
            throw failure("invalid_request",
                    key + " must be an integer between " + min + " and " + max + ".", false);
        }
        return val;
    }

    static List<String> stringList(Map<String, Object> a, String key) {
        Object v = a.get(key);
        if (!(v instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String s && !s.isBlank()) {
                out.add(s.trim());
            }
        }
        return out;
    }

    private static Map<String, Object> object(Object v) {
        return io.github.hakjuoh.protege_mcp.contracts.JsonMaps.asObjectMap(v);
    }
}
