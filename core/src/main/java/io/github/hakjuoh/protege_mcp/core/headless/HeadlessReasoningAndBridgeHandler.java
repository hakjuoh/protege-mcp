package io.github.hakjuoh.protege_mcp.core.headless;

import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.bool;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.integer;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.optText;
import static io.github.hakjuoh.protege_mcp.core.headless.HeadlessSessionWorkspace.stringList;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.io.StreamDocumentSource;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.MissingImportHandlingStrategy;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.BridgeBuildResult;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.ComplexAlignmentInput;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.IncomingOntology;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.MappingInput;
import io.github.hakjuoh.protege_mcp.core.owl.FolAlignmentService;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessAxiomBuilder;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat;
import io.github.hakjuoh.protege_mcp.core.owl.VerifiedOntologyRoundTrip;
import io.github.hakjuoh.protege_mcp.core.qc.MissingInferenceAbductionService;
import io.github.hakjuoh.protege_mcp.core.workspace.AtomicFiles;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileWriter;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndex;
import io.github.hakjuoh.protege_mcp.sssom.SssomMappingStore;
import io.github.hakjuoh.protege_mcp.sssom.SssomPolicies;
import io.github.hakjuoh.protege_mcp.sssom.SssomToolService;

/**
 * Headless stdio handlers for {@code validate_fol_alignment}, {@code diagnose_missing_inference},
 * {@code simulate_framework_merge}, {@code preview_bridge_module}, and
 * {@code compile_bridge_module}.
 */
final class HeadlessReasoningAndBridgeHandler {

    private static final long MAX_INPUT_ONTOLOGY_BYTES = 64L * 1024 * 1024;
    private static final String INERT_IMPORT_IRI = "urn:protege-mcp:inert-import";

    private HeadlessReasoningAndBridgeHandler() {
    }

    static Map<String, Object> validateFolAlignment(
            HeadlessSessionWorkspace session, OWLReasonerFactory reasonerFactory,
            Map<String, Object> args) throws IOException {
        String entityRef = optText(args, "entity");
        String folText = optText(args, "fol_text");
        String annProp = optText(args, "annotation_property");
        boolean hasEntity = entityRef != null && !entityRef.isBlank();
        boolean hasFolText = folText != null && !folText.isBlank();
        boolean hasItems = args.containsKey("items") && args.get("items") != null;
        if (hasItems && (hasEntity || hasFolText)) {
            throw failure("invalid_request", "Pass either 'items' or 'entity', not both.");
        }
        boolean includeImports = bool(args, "include_imports", false);
        int limit = integer(args, "limit", 50, 1, 500);

        OWLOntology active = session.activeOntology();
        Set<OWLOntology> closure = session.closure();
        if (hasItems) {
            List<Map<String, Object>> rawItems = objList(args, "items");
            if (rawItems.isEmpty() || rawItems.size() > FolAlignmentService.MAX_EXPLICIT_BATCH_ITEMS) {
                throw failure("invalid_request", "'items' must contain between 1 and "
                        + FolAlignmentService.MAX_EXPLICIT_BATCH_ITEMS + " entries.");
            }
            List<FolAlignmentService.BatchTarget> targets = new ArrayList<>(rawItems.size());
            for (int i = 0; i < rawItems.size(); i++) {
                Map<String, Object> item = rawItems.get(i);
                String itemRef = optText(item, "entity");
                if (itemRef == null || itemRef.isBlank()) {
                    throw failure("invalid_request", "Item " + i + ": missing required 'entity'.");
                }
                OWLEntity entity = resolveAnyEntity(active, closure, itemRef);
                if (entity == null) {
                    throw failure("entity_not_found",
                            "Item " + i + ": No entity found for '" + itemRef
                                    + "'. Use search_entities to discover IRIs.");
                }
                String itemFol = optText(item, "fol_text");
                String itemAnnProp = optText(item, "annotation_property");
                targets.add(new FolAlignmentService.BatchTarget(
                        entity, itemFol, itemAnnProp != null ? itemAnnProp : annProp));
            }
            return FolAlignmentService.validateExplicitBatch(active, targets, reasonerFactory, 10_000L);
        }
        if (hasEntity) {
            OWLEntity entity = resolveAnyEntity(active, closure, entityRef);
            if (entity == null) {
                throw failure("entity_not_found", "No entity found for '" + entityRef
                        + "'. Use search_entities to discover IRIs.");
            }
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("mode", "single");
            res.putAll(FolAlignmentService.validateSingle(active, entity, folText, annProp,
                    reasonerFactory, 10_000L));
            return res;
        }
        if (hasFolText) {
            throw failure("invalid_request", "'fol_text' requires 'entity'.");
        }
        return FolAlignmentService.validateBatch(active, includeImports, annProp, limit,
                reasonerFactory, 10_000L);
    }

    static Map<String, Object> diagnoseMissingInference(
            HeadlessSessionWorkspace session, OWLReasonerFactory reasonerFactory,
            Map<String, Object> args) throws IOException {
        int maxCandidates = integer(args, "max_candidates", 6, 1, 20);
        int timeoutMs = integer(args, "timeout_ms", 60_000, 100, 300_000);
        OWLOntology working = session.isolatedActiveCopy();
        OWLAxiom targetAxiom;
        try {
            targetAxiom = HeadlessAxiomBuilder.build(
                    working, working.getImportsClosure(), args, false);
        } catch (IllegalArgumentException invalid) {
            throw failure("invalid_request", invalid.getMessage());
        }
        TrackingReasonerFactory tracked = trackedFactory(reasonerFactory);
        return runWithTimeout(timeoutMs, "diagnose_missing_inference",
                () -> MissingInferenceAbductionService.diagnose(
                        working, targetAxiom, tracked, maxCandidates, timeoutMs),
                tracked::cancel);
    }

    static Map<String, Object> simulateFrameworkMerge(
            HeadlessSessionWorkspace session, OWLReasonerFactory reasonerFactory,
            Map<String, Object> args) throws IOException {
        HeadlessSuiteAuthoringHandler.requireFixedPolicyPath(session, args);
        List<String> sources = stringList(args, "sources");
        List<String> loadedIris = stringList(args, "loaded_ontologies");
        if (sources.isEmpty() && loadedIris.isEmpty()) {
            throw failure("invalid_request",
                    "Provide at least one entry in 'sources' or 'loaded_ontologies'.");
        }
        boolean withReasoner = bool(args, "with_reasoner", true);
        int timeoutMs = integer(args, "timeout_ms", 60_000, 100, 300_000);

        Path root = HeadlessSuiteAuthoringHandler.requireProjectRoot(session.policy());
        List<IncomingOntology> incoming = new ArrayList<>();
        for (String loadedRef : loadedIris) {
            OWLOntology found = session.findSessionOntology(loadedRef);
            if (found == null) {
                throw failure("ontology_not_found",
                        "Loaded ontology not found in headless session: '" + loadedRef + "'.");
            }
            incoming.add(new IncomingOntology(loadedRef, isolatedSingleCopy(found)));
        }
        for (String src : sources) {
            incoming.add(new IncomingOntology(src, loadConfinedOntology(root, src)));
        }

        OWLOntology activeCopy = session.isolatedActiveCopy();
        TrackingReasonerFactory tracked = withReasoner ? trackedFactory(reasonerFactory) : null;
        return runWithTimeout(timeoutMs, "simulate_framework_merge",
                () -> CrossFrameworkBridgeService.simulateMerge(
                        activeCopy, incoming, tracked, timeoutMs),
                tracked == null ? null : tracked::cancel);
    }

    static Map<String, Object> previewBridgeModule(
            HeadlessSessionWorkspace session, OWLReasonerFactory reasonerFactory,
            Map<String, Object> args) throws IOException {
        HeadlessSuiteAuthoringHandler.requireFixedPolicyPath(session, args);
        return buildBridgeIsolated(session, reasonerFactory, args, false).response();
    }

    static Map<String, Object> compileBridgeModule(
            HeadlessSessionWorkspace session, OWLReasonerFactory reasonerFactory,
            Map<String, Object> args) throws IOException {
        HeadlessSuiteAuthoringHandler.requireFixedPolicyPath(session, args);
        if (!Boolean.TRUE.equals(args.get("confirm"))) {
            throw failure("confirmation_required",
                    "compile_bridge_module requires confirm=true to write a bridge file.");
        }
        String outputArg = reqText(args, "output");
        String formatArg = optText(args, "format");
        boolean overwrite = bool(args, "overwrite", false);

        Path root = HeadlessSuiteAuthoringHandler.requireProjectRoot(session.policy());
        BridgeBuildResult built = buildBridgeIsolated(session, reasonerFactory, args, true);
        Path destination = resolveDestination(root, outputArg, overwrite);
        OntologySerializationFormat format = resolveFormat(formatArg, destination);
        OWLDocumentFormat docFormat = format.createFormat();

        VerifiedOntologyRoundTrip.Result serialized =
                VerifiedOntologyRoundTrip.serialize(built.bridgeOntology(), docFormat);
        Path parent = destination.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
            if (!parent.toRealPath().startsWith(root.toRealPath())) {
                throw failure("project_containment_violation",
                        "Output parent escapes project_root: " + outputArg);
            }
        }
        if (!overwrite) {
            SecureProjectFileWriter.writeNewFile(root, destination, serialized.content());
        } else {
            if (Files.isSymbolicLink(destination)) {
                throw failure("symlink_forbidden",
                        "Refusing to overwrite symbolic link: " + outputArg);
            }
            AtomicFiles.writeBytes(destination, serialized.content(), ".bridge-module-");
        }

        Map<String, Object> out = new LinkedHashMap<>(built.response());
        out.put("output_path", root.relativize(destination).toString().replace('\\', '/'));
        out.put("format", format.wireName());
        out.put("sha256", serialized.sha256());
        out.put("bytes", serialized.bytes());
        out.put("round_trip_class", serialized.roundTripClass());
        out.put("loaded_into_workspace", false);
        return out;
    }

    private static BridgeBuildResult buildBridgeIsolated(
            HeadlessSessionWorkspace session, OWLReasonerFactory reasonerFactory,
            Map<String, Object> args, boolean requireBridgeIri) throws IOException {
        String bridgeIri = optText(args, "bridge_ontology_iri");
        if (bridgeIri == null || bridgeIri.isBlank()) {
            if (requireBridgeIri) {
                throw failure("invalid_request", "'bridge_ontology_iri' is required.");
            }
            bridgeIri = "urn:protege-mcp:bridge-preview";
        }
        String bridgeVersionIri = optText(args, "bridge_version_iri");
        List<String> importIris = stringList(args, "import_iris");
        List<String> contextRefs = stringList(args, "context_ontologies");
        boolean useSssomStore = bool(args, "use_sssom_store", false);
        String rawExact = optText(args, "exact_match_axiom");
        String exactMatchAxiom = rawExact == null || rawExact.isBlank() ? "equivalent" : rawExact;
        boolean withReasoner = bool(args, "with_reasoner", true);
        int timeoutMs = integer(args, "timeout_ms", 60_000, 100, 300_000);

        List<MappingInput> mappings = new ArrayList<>(parseMappings(args.get("mappings")));
        List<ComplexAlignmentInput> alignments = parseAlignments(args.get("alignments"));

        ProjectPolicy policy = session.policy();
        Path root = HeadlessSuiteAuthoringHandler.requireProjectRoot(policy);
        OWLOntology activeCopy = session.isolatedActiveCopy();
        List<OWLOntology> extraContext = new ArrayList<>(contextRefs.size());
        for (String ref : contextRefs) {
            OWLOntology loaded = session.findSessionOntology(ref);
            if (loaded != null) {
                extraContext.add(isolatedSingleCopy(loaded));
            } else {
                extraContext.add(loadConfinedOntology(root, ref));
            }
        }

        Map<String, String> prefixMap = new LinkedHashMap<>();
        if (policy != null && policy.loaded() && policy.valid()) {
            prefixMap.putAll(SssomPolicies.from(policy).approvedPrefixes());
        }
        if (useSssomStore) {
            mappings.addAll(loadMappingsFromSssomStore(root, policy, prefixMap));
        }

        final String finalBridgeIri = bridgeIri;
        final Map<String, String> finalPrefixMap = Map.copyOf(prefixMap);
        TrackingReasonerFactory tracked = withReasoner ? trackedFactory(reasonerFactory) : null;
        return runWithTimeout(timeoutMs, "bridge_module_compilation",
                () -> CrossFrameworkBridgeService.compileBridge(
                        finalBridgeIri,
                        bridgeVersionIri,
                        importIris,
                        activeCopy,
                        extraContext,
                        mappings,
                        exactMatchAxiom,
                        alignments,
                        tracked,
                        finalPrefixMap),
                tracked == null ? null : tracked::cancel);
    }

    private static List<MappingInput> loadMappingsFromSssomStore(
            Path root, ProjectPolicy policy, Map<String, String> prefixOut) throws IOException {
        Object rawMappings = policy.effective().get("mappings");
        if (!(rawMappings instanceof Map<?, ?> m) || !(m.get("path") instanceof String relPath)
                || relPath.isBlank()) {
            throw failure("invalid_project_policy", "Policy mappings.path is unavailable.");
        }
        Path target = root.resolve(relPath).normalize();
        SssomMappingStore store = new SssomMappingStore(root, target);
        var validation = SssomPolicies.from(policy);
        if (prefixOut != null) {
            SssomMappingStore.Snapshot snapshot = store.read(
                    validation, new SssomEntityIndex(Set.of(), Set.of(), false));
            if (snapshot.exists() && snapshot.validation() != null
                    && snapshot.validation().document() != null) {
                prefixOut.putAll(snapshot.validation().document().prefixMap());
            }
        }
        List<MappingInput> out = new ArrayList<>();
        String cursor = null;
        int expected = -1;
        do {
            Map<String, Object> listed = SssomToolService.list(
                    store, validation, new SssomEntityIndex(Set.of(), Set.of(), false),
                    SssomToolService.MAX_PAGE_SIZE, cursor);
            if (expected < 0 && listed.get("record_count") instanceof Number total) {
                expected = total.intValue();
            }
            if (listed.get("items") instanceof List<?> rows) {
                for (Object rowObj : rows) {
                    if (rowObj instanceof Map<?, ?> row) {
                        Map<?, ?> cells = row.get("cells") instanceof Map<?, ?> c ? c : Map.of();
                        Double conf = null;
                        String rawConf = str(cells.get("confidence"));
                        if (rawConf != null && !rawConf.isBlank()) {
                            try {
                                conf = Double.valueOf(rawConf.trim());
                            } catch (NumberFormatException ignored) {
                                conf = null;
                            }
                        }
                        out.add(new MappingInput(
                                str(row.get("subject_id")),
                                str(row.get("predicate_id")),
                                str(row.get("object_id")),
                                str(cells.get("mapping_justification")),
                                conf,
                                str(cells.get("comment"))));
                    }
                }
            }
            cursor = listed.get("next_cursor") instanceof String next && !next.isBlank()
                    ? next : null;
        } while (cursor != null);
        if (expected > 0 && out.isEmpty()) {
            throw failure("sssom_read_error", "The SSSOM store reports " + expected
                    + " mapping(s) but none could be read.");
        }
        return out;
    }

    private static OWLEntity resolveAnyEntity(
            OWLOntology active, Set<OWLOntology> closure, String ref) {
        Set<OWLEntity> matches = HeadlessEntitySupport.findEntities(active, closure, ref);
        return matches.isEmpty() ? null : matches.iterator().next();
    }

    private static TrackingReasonerFactory trackedFactory(OWLReasonerFactory delegate) {
        return new TrackingReasonerFactory(delegate, () -> failure("timeout", "Reasoner cancelled."));
    }

    private static OWLOntology isolatedSingleCopy(OWLOntology source) {
        try {
            OWLOntologyManager copyMgr = OWLManager.createOWLOntologyManager();
            OWLOntology copy = copyMgr.createOntology(source.getOntologyID());
            copyMgr.addAxioms(copy, source.getAxioms());
            return copy;
        } catch (Exception e) {
            throw failure("workspace_copy_failed",
                    "Could not copy ontology: " + e.getMessage());
        }
    }

    private static OWLOntology loadConfinedOntology(Path root, String sourcePath)
            throws IOException {
        Path file = HeadlessSuiteAuthoringHandler.resolveConfinedFile(root, sourcePath, "source");
        byte[] bytes = SecureProjectFileReader.capture(
                root, file, MAX_INPUT_ONTOLOGY_BYTES).bytes();
        try {
            OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
            mgr.getIRIMappers().add(ignored -> IRI.create(INERT_IMPORT_IRI));
            OWLOntologyLoaderConfiguration cfg = new OWLOntologyLoaderConfiguration()
                    .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                    .setFollowRedirects(false);
            return mgr.loadOntologyFromOntologyDocument(
                    new StreamDocumentSource(new ByteArrayInputStream(bytes)), cfg);
        } catch (Exception e) {
            throw failure("ontology_parse_error",
                    "Could not parse project ontology '" + sourcePath + "': " + e.getMessage());
        }
    }

    private static Path resolveDestination(Path root, String outputArg, boolean overwrite)
            throws IOException {
        Path raw = Path.of(outputArg.trim());
        Path candidate = (raw.isAbsolute() ? raw : root.resolve(raw)).toAbsolutePath().normalize();
        if (!candidate.startsWith(root)) {
            throw failure("project_containment_violation",
                    "Output path must stay inside project_root: " + outputArg);
        }
        if (Files.isSymbolicLink(candidate)) {
            throw failure("symlink_forbidden",
                    "Output path cannot be a symbolic link: " + outputArg);
        }
        if (Files.exists(candidate) && !overwrite) {
            throw failure("file_already_exists",
                    "Output file already exists (pass overwrite=true to replace): " + outputArg);
        }
        return candidate;
    }

    private static OntologySerializationFormat resolveFormat(String formatArg, Path destination) {
        OntologySerializationFormat resolved;
        if (formatArg != null && !formatArg.isBlank()) {
            try {
                resolved = OntologySerializationFormat.parse(formatArg);
            } catch (IllegalArgumentException invalid) {
                throw failure("invalid_request", invalid.getMessage());
            }
        } else {
            OntologySerializationFormat inferred = OntologySerializationFormat.fromPathExtension(
                    destination.getFileName().toString());
            resolved = inferred != null ? inferred : OntologySerializationFormat.TURTLE;
        }
        if (resolved.isWriteOnly()) {
            throw failure("invalid_request",
                    "Bridge modules require a reloadable format; '" + resolved.wireName()
                            + "' is write-only.");
        }
        return resolved;
    }

    private static List<MappingInput> parseMappings(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw failure("invalid_request", "'mappings' must be an array.");
        }
        List<MappingInput> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                throw failure("invalid_request", "Each entry in 'mappings' must be an object.");
            }
            Double conf = m.get("confidence") instanceof Number n ? n.doubleValue() : null;
            out.add(new MappingInput(
                    str(m.get("subject_id")),
                    str(m.get("predicate_id")),
                    str(m.get("object_id")),
                    str(m.get("mapping_justification")),
                    conf,
                    str(m.get("comment"))));
        }
        return out;
    }

    private static List<ComplexAlignmentInput> parseAlignments(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw failure("invalid_request", "'alignments' must be an array.");
        }
        List<ComplexAlignmentInput> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                throw failure("invalid_request", "Each entry in 'alignments' must be an object.");
            }
            out.add(new ComplexAlignmentInput(
                    str(m.get("kind")),
                    str(m.get("lhs")),
                    str(m.get("rhs")),
                    str(m.get("comment")),
                    str(m.get("source"))));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objList(Map<String, Object> args, String key) {
        Object raw = args.get(key);
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw failure("invalid_request", "'" + key + "' must be an array.");
        }
        List<Map<String, Object>> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw failure("invalid_request", "Each item in '" + key + "' must be an object.");
            }
            out.add((Map<String, Object>) map);
        }
        return out;
    }

    private static String reqText(Map<String, Object> args, String key) {
        String value = optText(args, key);
        if (value == null || value.isBlank()) {
            throw failure("invalid_request", "Missing required argument '" + key + "'.");
        }
        return value;
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static <T> T runWithTimeout(int timeoutMs, String opName, Callable<T> work,
            Runnable onCancel) {
        FutureTask<T> task = new FutureTask<>(work);
        Thread worker = new Thread(task, "protege-mcp-headless-" + opName);
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(Math.max(timeoutMs, 100) + 5_000L, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            if (onCancel != null) {
                onCancel.run();
            }
            task.cancel(true);
            throw failure("timeout", opName + " timed out after " + timeoutMs + " ms.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (onCancel != null) {
                onCancel.run();
            }
            task.cancel(true);
            throw failure("interrupted", opName + " was interrupted.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HeadlessExecutionException typed) {
                throw typed;
            }
            Throwable root = cause == null ? e : cause;
            Map<String, Object> dtDetails = io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.detailsFor(root);
            if (!dtDetails.isEmpty()) {
                Map<String, Object> combined = new LinkedHashMap<>(dtDetails);
                combined.put("effects_prevented", true);
                throw new HeadlessExecutionException(
                        "unsupported_datatype",
                        io.github.hakjuoh.protege_mcp.reasoner.ReasonerErrors.formatMessage(
                                opName + " failed", root),
                        combined,
                        false,
                        root);
            }
            if (cause instanceof IllegalArgumentException invalid) {
                throw failure("invalid_request", invalid.getMessage());
            }
            throw failure("execution_failed",
                    opName + " failed: " + (cause == null ? e.getMessage() : cause.getMessage()));
        }
    }

    private static HeadlessExecutionException failure(String code, String message) {
        return new HeadlessExecutionException(code, message, Map.of("effects_prevented", true),
                false, null);
    }
}
