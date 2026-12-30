package io.github.hakjuoh.protege_mcp.tools;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.io.StreamDocumentSource;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AddOntologyAnnotation;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.MissingImportHandlingStrategy;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.api.CrossFrameworkBridgeToolApi;
import io.github.hakjuoh.protege_mcp.reasoner.TrackingReasonerFactory;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.BridgeBuildResult;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.ComplexAlignmentInput;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.IncomingOntology;
import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService.MappingInput;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat;
import io.github.hakjuoh.protege_mcp.core.owl.VerifiedOntologyRoundTrip;
import io.github.hakjuoh.protege_mcp.core.workspace.AtomicFiles;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileWriter;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndex;
import io.github.hakjuoh.protege_mcp.sssom.SssomMappingStore;
import io.github.hakjuoh.protege_mcp.sssom.SssomPolicies;
import io.github.hakjuoh.protege_mcp.sssom.SssomToolService;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Live Protégé adapters for {@code simulate_framework_merge}, {@code preview_bridge_module},
 * and {@code compile_bridge_module}.
 */
public final class BridgeTools implements CrossFrameworkBridgeToolApi {

    private static final long MAX_INPUT_ONTOLOGY_BYTES = 64L * 1024 * 1024;
    private static final ObjectMapper JSON = ContractJson.mapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ToolContext ctx;

    BridgeTools(ToolContext ctx) {
        this.ctx = ctx;
    }

    static void register(ToolRegistry tools, ToolContext ctx) {
        tools.registerAnnotated(new BridgeTools(ctx));
    }

    @Override
    public SimulateFrameworkMergeOutput simulateFrameworkMerge(SimulateFrameworkMergeInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        List<String> sources = input.sources() == null ? List.of() : input.sources();
        List<String> loadedIris = input.loadedOntologies() == null ? List.of() : input.loadedOntologies();
        if (sources.isEmpty() && loadedIris.isEmpty()) {
            throw new ToolArgException("Provide at least one entry in 'sources' or 'loaded_ontologies'.");
        }
        boolean withReasoner = input.withReasoner() == null || input.withReasoner();
        int timeoutMs = input.timeoutMs() == null ? 60_000 : input.timeoutMs();
        String policyPath = input.policyPath();
        if (!sources.isEmpty()) {
            DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);
        }

        record Captured(OWLOntology activeCopy, List<IncomingOntology> incoming,
                OWLReasonerFactory reasonerFactory) {
        }

        DirectAccessPolicy.Rules rules = sources.isEmpty() ? null
                : DirectAccessPolicy.resolve(ctx, exchange, policyPath);

        // Parse project files OFF the Protégé UI thread: confined byte capture + parsing of large
        // documents must not freeze the EDT.
        List<IncomingOntology> fileIncoming = new ArrayList<>();
        if (!sources.isEmpty()) {
            Path root = requireProjectRoot(rules);
            for (String src : sources) {
                fileIncoming.add(new IncomingOntology(src, loadConfinedOntology(root, src)));
            }
        }

        Captured captured = ctx.access().compute(mm -> {
            List<IncomingOntology> incoming = new ArrayList<>();
            for (String loadedRef : loadedIris) {
                OWLOntology found = findLoadedOntology(mm, loadedRef);
                if (found == null) {
                    throw new ToolArgException("Loaded ontology not found: '" + loadedRef + "'.");
                }
                incoming.add(new IncomingOntology(loadedRef, isolatedCopy(found)));
            }
            incoming.addAll(fileIncoming);
            OWLReasonerFactory rf = null;
            if (withReasoner) {
                IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(mm.getOWLReasonerManager());
                if (spec != null) {
                    rf = spec.configuredFactory();
                }
            }
            return new Captured(isolatedCopy(mm.getActiveOntology()), incoming, rf);
        });

        // The timeout must reach the reasoner: a worker thread that is merely abandoned keeps classifying
        // (HermiT honours OWLReasoner.interrupt, not Thread.interrupt) and every retry stacks another one.
        TrackingReasonerFactory tracked = trackedFactory(captured.reasonerFactory());
        Map<String, Object> result = runWithTimeout(timeoutMs, "simulate_framework_merge", () ->
                CrossFrameworkBridgeService.simulateMerge(
                        captured.activeCopy(), captured.incoming(), tracked, timeoutMs),
                tracked == null ? null : tracked::cancel);
        return JSON.convertValue(result, SimulateFrameworkMergeOutput.class);
    }

    @Override
    public PreviewBridgeModuleOutput previewBridgeModule(PreviewBridgeModuleInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        Map<String, Object> args = JSON.convertValue(input, MAP_TYPE);
        BridgeBuildResult built = buildBridgeIsolated(ctx, exchange, args, false);
        return JSON.convertValue(built.response(), PreviewBridgeModuleOutput.class);
    }

    @Override
    public CompileBridgeModuleOutput compileBridgeModule(CompileBridgeModuleInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        if (!Boolean.TRUE.equals(input.confirm())) {
            throw new ToolArgException("confirmation_required",
                    "compile_bridge_module requires confirm=true to write a bridge file.",
                    Map.of("effects_prevented", true), false);
        }
        String outputArg = input.output();
        if (outputArg == null || outputArg.isBlank()) {
            throw new ToolArgException("Missing required argument: 'output'.");
        }
        String formatArg = input.format();
        boolean overwrite = Boolean.TRUE.equals(input.overwrite());
        boolean loadIntoWorkspace = Boolean.TRUE.equals(input.loadIntoWorkspace());
        Map<String, Object> args = JSON.convertValue(input, MAP_TYPE);
        DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);
        DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_WRITE);

        if (ctx.controller().isReadOnly()) {
            throw new ToolArgException("read_only", "Server is in read-only mode.",
                    Map.of("effects_prevented", true), false);
        }

        ctx.writeLock().lock();
        try {
            if (ctx.controller().isReadOnly()) {
                throw new ToolArgException("read_only", "Server is in read-only mode.",
                        Map.of("effects_prevented", true), false);
            }
            DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(
                    ctx, exchange, Tools.optString(args, "policy_path"));
            BridgeBuildResult built = buildBridgeIsolated(ctx, exchange, args, true);
            Path root = requireProjectRoot(rules);

            Path destination = resolveDestination(root, outputArg, overwrite);
            OntologySerializationFormat format = resolveFormat(formatArg, destination);
            OWLDocumentFormat docFormat = format.createFormat();

            if (!WriteAccessPolicy.confirmWrite(ctx, exchange,
                    "compile_bridge_module to " + root.relativize(destination))) {
                throw new ToolArgException("write_denied",
                        "Write confirmation denied for compile_bridge_module.",
                        Map.of("effects_prevented", true), false);
            }

            VerifiedOntologyRoundTrip.Result serialized;
            try {
                serialized = VerifiedOntologyRoundTrip.serialize(built.bridgeOntology(), docFormat);
                Path parent = destination.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                    if (!parent.toRealPath().startsWith(root.toRealPath())) {
                        throw new ToolArgException("Output parent escapes project_root: " + outputArg);
                    }
                }
                if (!overwrite) {
                    SecureProjectFileWriter.writeNewFile(root, destination, serialized.content());
                } else {
                    if (Files.isSymbolicLink(destination)) {
                        throw new ToolArgException("Refusing to overwrite symbolic link: " + outputArg);
                    }
                    AtomicFiles.writeBytes(destination, serialized.content(), ".bridge-module-");
                }
            } catch (IOException e) {
                throw new ToolArgException("Failed to write bridge ontology: " + e.getMessage());
            }

            boolean loaded = false;
            if (loadIntoWorkspace) {
                loaded = ctx.access().computeMutation(mm -> {
                    OWLOntology previousActive = mm.getActiveOntology();
                    try {
                        OWLOntologyManager workspaceManager = mm.getOWLOntologyManager();
                        // Imports already loaded in the workspace still resolve; anything else must not be
                        // fetched (network/sibling files) outside the project network policy.
                        org.semanticweb.owlapi.model.OWLOntologyIRIMapper inert =
                                ignored -> IRI.create(INERT_IMPORT_IRI);
                        workspaceManager.getIRIMappers().add(inert);
                        try {
                            workspaceManager.loadOntologyFromOntologyDocument(
                                    new org.semanticweb.owlapi.io.FileDocumentSource(destination.toFile()),
                                    new OWLOntologyLoaderConfiguration()
                                            .setMissingImportHandlingStrategy(
                                                    MissingImportHandlingStrategy.SILENT)
                                            .setFollowRedirects(false));
                        } finally {
                            workspaceManager.getIRIMappers().remove(inert);
                        }
                        if (previousActive != null && mm.getOntologies().contains(previousActive)) {
                            mm.setActiveOntology(previousActive);
                        }
                        return true;
                    } catch (Exception e) {
                        throw new ToolArgException(
                                "Bridge file was written, but failed to load into workspace: " + e.getMessage());
                    }
                }, 30_000L);
            }

            Map<String, Object> out = new LinkedHashMap<>(built.response());
            out.put("output_path", root.relativize(destination).toString().replace('\\', '/'));
            out.put("format", format.wireName());
            out.put("sha256", serialized.sha256());
            out.put("bytes", serialized.bytes());
            out.put("round_trip_class", serialized.roundTripClass());
            out.put("loaded_into_workspace", loaded);
            return JSON.convertValue(out, CompileBridgeModuleOutput.class);
        } finally {
            ctx.writeLock().unlock();
        }
    }

    private static BridgeBuildResult buildBridgeIsolated(ToolContext ctx, McpSyncServerExchange exchange,
            Map<String, Object> args, boolean requireBridgeIri) {
        String bridgeIri = Tools.optString(args, "bridge_ontology_iri");
        if (bridgeIri == null || bridgeIri.isBlank()) {
            if (requireBridgeIri) {
                throw new ToolArgException("'bridge_ontology_iri' is required.");
            }
            bridgeIri = "urn:protege-mcp:bridge-preview";
        }
        String bridgeVersionIri = Tools.optString(args, "bridge_version_iri");
        List<String> importIris = Tools.stringList(args, "import_iris");
        List<String> contextRefs = Tools.stringList(args, "context_ontologies");
        boolean useSssomStore = Tools.optBool(args, "use_sssom_store", false);
        String rawExact = Tools.optString(args, "exact_match_axiom");
        String exactMatchAxiom = rawExact == null || rawExact.isBlank() ? "equivalent" : rawExact;
        boolean withReasoner = Tools.optBool(args, "with_reasoner", true);
        int timeoutMs = Tools.optInt(args, "timeout_ms", 60_000);
        String policyPath = Tools.optString(args, "policy_path");

        if (useSssomStore || !contextRefs.isEmpty()) {
            DirectAccessPolicy.requireCapability(exchange, DirectAccessPolicy.PROJECT_READ);
        }

        List<MappingInput> mappings = new ArrayList<>(parseMappings(args.get("mappings")));
        List<ComplexAlignmentInput> alignments = parseAlignments(args.get("alignments"));

        record Captured(
                OWLOntology activeCopy,
                List<OWLOntology> extraContext,
                OWLReasonerFactory reasonerFactory,
                Path projectRoot,
                ProjectPolicy policy) {
        }

        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(ctx, exchange, policyPath);
        Path root = rules != null && rules.policy() != null ? rules.policy().projectRoot() : null;

        Captured captured = ctx.access().compute(mm -> {
            OWLOntology activeCopy = isolatedCopy(mm.getActiveOntology());
            List<OWLOntology> extras = new ArrayList<>();
            for (String ref : contextRefs) {
                OWLOntology loaded = findLoadedOntology(mm, ref);
                if (loaded != null) {
                    extras.add(isolatedCopy(loaded));
                } else {
                    if (root == null) {
                        throw new ToolArgException(
                                "Project root is required to load external context ontology '" + ref + "'.");
                    }
                    // Placeholder: the file is parsed off the EDT after this hop (see below).
                    extras.add(null);
                }
            }
            OWLReasonerFactory rf = null;
            if (withReasoner) {
                IsolatedReasonerSpec spec = IsolatedReasonerSpec.capture(mm.getOWLReasonerManager());
                if (spec != null) {
                    rf = spec.configuredFactory();
                }
            }
            return new Captured(activeCopy, extras, rf, root, rules == null ? null : rules.policy());
        });

        for (int i = 0; i < captured.extraContext().size(); i++) {
            if (captured.extraContext().get(i) == null) {
                captured.extraContext().set(i, loadConfinedOntology(root, contextRefs.get(i)));
            }
        }

        Map<String, String> prefixMap = new LinkedHashMap<>();
        if (captured.policy() != null && captured.policy().loaded() && captured.policy().valid()) {
            prefixMap.putAll(SssomPolicies.from(captured.policy()).approvedPrefixes());
        }
        if (useSssomStore) {
            if (captured.projectRoot() == null || captured.policy() == null) {
                throw new ToolArgException("use_sssom_store=true requires a valid loaded project policy.");
            }
            mappings.addAll(loadMappingsFromSssomStore(captured.projectRoot(), captured.policy(), prefixMap));
        }

        final String finalBridgeIri = bridgeIri;
        final Map<String, String> finalPrefixMap = Map.copyOf(prefixMap);
        TrackingReasonerFactory tracked = trackedFactory(captured.reasonerFactory());
        return runWithTimeout(timeoutMs, "bridge_module_compilation", () ->
                CrossFrameworkBridgeService.compileBridge(
                        finalBridgeIri,
                        bridgeVersionIri,
                        importIris,
                        captured.activeCopy(),
                        captured.extraContext(),
                        mappings,
                        exactMatchAxiom,
                        alignments,
                        tracked,
                        finalPrefixMap),
                tracked == null ? null : tracked::cancel);
    }

    static List<MappingInput> loadMappingsFromSssomStore(Path root, ProjectPolicy policy) {
        return loadMappingsFromSssomStore(root, policy, null);
    }

    @SuppressWarnings("unchecked")
    static List<MappingInput> loadMappingsFromSssomStore(
            Path root, ProjectPolicy policy, Map<String, String> prefixOut) {
        try {
            Object rawMappings = policy.effective().get("mappings");
            if (!(rawMappings instanceof Map<?, ?> m) || !(m.get("path") instanceof String relPath)
                    || relPath.isBlank()) {
                throw new ToolArgException("Policy mappings.path is unavailable.");
            }
            Path target = root.resolve(relPath).normalize();
            SssomMappingStore store = new SssomMappingStore(root, target);
            var validation = SssomPolicies.from(policy);
            if (prefixOut != null) {
                SssomMappingStore.Snapshot snapshot = store.read(
                        validation, new SssomEntityIndex(Set.of(), Set.of(), false));
                if (snapshot.exists() && snapshot.validation() != null && snapshot.validation().document() != null) {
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
                // list() pages its rows under "items"; justification/confidence/comment sit in each
                // row's "cells" (not as top-level keys).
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
                cursor = listed.get("next_cursor") instanceof String next && !next.isBlank() ? next : null;
            } while (cursor != null);
            if (expected > 0 && out.isEmpty()) {
                // A non-empty store that yields no mappings must never compile into an "empty" success.
                throw new ToolArgException("The SSSOM store reports " + expected
                        + " mapping(s) but none could be read.");
            }
            return out;
        } catch (ToolArgException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new ToolArgException("Failed to load SSSOM mappings from store: " + e.getMessage());
        }
    }

    private static List<MappingInput> parseMappings(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new ToolArgException("'mappings' must be an array.");
        }
        List<MappingInput> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                throw new ToolArgException("Each entry in 'mappings' must be an object.");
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
            throw new ToolArgException("'alignments' must be an array.");
        }
        List<ComplexAlignmentInput> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                throw new ToolArgException("Each entry in 'alignments' must be an object.");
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

    private static String str(Object o) {
        return o instanceof String s ? s : null;
    }

    private static Path requireProjectRoot(DirectAccessPolicy.Rules rules) {
        if (rules == null || rules.policy() == null || rules.policy().projectRoot() == null) {
            throw new ToolArgException("A loaded project policy with project_root is required.");
        }
        return rules.policy().projectRoot().toAbsolutePath().normalize();
    }

    private static Path resolveDestination(Path root, String outputArg, boolean overwrite) {
        Path normalized = root.resolve(outputArg).normalize();
        if (!normalized.startsWith(root) || normalized.equals(root)) {
            throw new ToolArgException("Output path must stay inside project_root: '" + outputArg + "'.");
        }
        if (Files.exists(normalized) && !overwrite) {
            throw new ToolArgException("Output file already exists (pass overwrite=true): '" + outputArg + "'.");
        }
        return normalized;
    }

    private static OntologySerializationFormat resolveFormat(String formatArg, Path destination) {
        OntologySerializationFormat resolved;
        if (formatArg != null && !formatArg.isBlank()) {
            resolved = OntologySerializationFormat.parse(formatArg);
        } else {
            OntologySerializationFormat inferred =
                    OntologySerializationFormat.fromPathExtension(destination.toString());
            resolved = inferred != null ? inferred : OntologySerializationFormat.TURTLE;
        }
        if (resolved.isWriteOnly()) {
            throw new ToolArgException(
                    "Bridge modules require a reloadable format; '" + resolved.wireName()
                            + "' is write-only.");
        }
        return resolved;
    }

    /** Shared placeholder every import of a confined source is redirected to (never fetched). */
    private static final String INERT_IMPORT_IRI =
            io.github.hakjuoh.protege_mcp.core.owl.OwlManagers.INERT_IMPORT_DOCUMENT;

    static OWLOntology loadConfinedOntology(Path root, String relativePath) {
        try {
            Path resolved = root.resolve(relativePath).normalize();
            if (!resolved.startsWith(root)) {
                throw new ToolArgException("Source path escapes project_root: '" + relativePath + "'.");
            }
            SecureProjectFileReader.Captured captured = SecureProjectFileReader.capture(
                    root, resolved, MAX_INPUT_ONTOLOGY_BYTES);
            OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
            // SILENT only suppresses failures: OWLAPI would still fetch every owl:imports IRI, bypassing
            // the project network policy. Redirect every import to an inert URN so only the captured
            // root bytes are ever read (same approach as the asynchronous diff root loader).
            mgr.getIRIMappers().add(ignored -> IRI.create(INERT_IMPORT_IRI));
            OWLOntologyLoaderConfiguration cfg = new OWLOntologyLoaderConfiguration()
                    .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                    .setFollowRedirects(false);
            return mgr.loadOntologyFromOntologyDocument(
                    new StreamDocumentSource(new ByteArrayInputStream(captured.bytes()),
                            IRI.create(resolved.toUri())), cfg);
        } catch (Exception e) {
            throw new ToolArgException("Failed to load ontology '" + relativePath + "': " + e.getMessage());
        }
    }

    private static OWLOntology findLoadedOntology(OWLModelManager mm, String ref) {
        for (OWLOntology ont : mm.getOntologies()) {
            var id = ont.getOntologyID();
            if (id.getOntologyIRI().isPresent() && id.getOntologyIRI().get().toString().equals(ref)) {
                return ont;
            }
            if (id.getVersionIRI().isPresent() && id.getVersionIRI().get().toString().equals(ref)) {
                return ont;
            }
        }
        return null;
    }

    public static OWLOntology isolatedCopy(OWLOntology source) {
        try {
            OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
            Map<OWLOntology, OWLOntology> origToCopy = new LinkedHashMap<>();
            for (OWLOntology ont : source.getImportsClosure()) {
                OWLOntologyID id = ont.getOntologyID();
                if (id.isAnonymous()) {
                    id = new OWLOntologyID(
                            IRI.create("urn:protege-mcp:anon-copy:" + origToCopy.size()), null);
                }
                if (mgr.contains(id)) {
                    origToCopy.put(ont, mgr.getOntology(id));
                    continue;
                }
                OWLOntology copy = mgr.createOntology(id);
                mgr.addAxioms(copy, ont.getAxioms());
                for (OWLAnnotation ann : ont.getAnnotations()) {
                    mgr.applyChange(new AddOntologyAnnotation(copy, ann));
                }
                origToCopy.put(ont, copy);
            }
            for (Map.Entry<OWLOntology, OWLOntology> entry : origToCopy.entrySet()) {
                OWLOntology orig = entry.getKey();
                OWLOntology copy = entry.getValue();
                for (OWLOntology directImp : orig.getDirectImports()) {
                    OWLOntology impCopy = origToCopy.get(directImp);
                    if (impCopy != null) {
                        IRI targetIri = impCopy.getOntologyID().getDefaultDocumentIRI().orNull();
                        if (targetIri != null) {
                            mgr.applyChange(new AddImport(copy,
                                    mgr.getOWLDataFactory().getOWLImportsDeclaration(targetIri)));
                        }
                    }
                }
            }
            return origToCopy.getOrDefault(source, origToCopy.values().iterator().next());
        } catch (Exception e) {
            throw new ToolArgException("Failed to snapshot ontology: " + e.getMessage());
        }
    }

    private static TrackingReasonerFactory trackedFactory(OWLReasonerFactory factory) {
        return factory == null ? null : new TrackingReasonerFactory(
                factory, () -> new IllegalStateException("Bridge reasoning cancelled"));
    }

    static <T> T runWithTimeout(int timeoutMs, String opName, java.util.concurrent.Callable<T> work,
            Runnable onTimeout) {
        FutureTask<T> task = new FutureTask<>(work);
        Thread worker = new Thread(task, "protege-mcp-" + opName);
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(Math.max(timeoutMs, 100), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            if (onTimeout != null) {
                onTimeout.run();
            }
            throw new ToolArgException(opName + " timed out after " + timeoutMs + " ms.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.cancel(true);
            if (onTimeout != null) {
                onTimeout.run();
            }
            throw new ToolArgException(opName + " interrupted.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ToolArgException tae) {
                throw tae;
            }
            throw new ToolArgException(opName + " failed: "
                    + (cause == null ? e.getMessage() : cause.getMessage()));
        }
    }
}
