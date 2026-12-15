package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.ActionEvent;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.prefs.Preferences;
import org.protege.editor.owl.OWLEditorKit;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.event.EventType;
import org.protege.editor.owl.model.event.OWLModelManagerChangeEvent;
import org.protege.editor.owl.model.event.OWLModelManagerListener;
import org.protege.editor.owl.model.history.HistoryManager;
import org.protege.editor.owl.model.history.HistoryManagerImpl;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo;
import org.protege.editor.owl.model.inference.ReasonerPreferences;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.protege.editor.owl.ui.inference.StopReasonerAction;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.OWLReasoner;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Direct parity verification suite for Protégé 5.6.6 File, Tools, and Reasoner menu behaviors
 * against the extended live MCP tools invoked end-to-end through {@link ToolCatalog}.
 */
class ProtegeMenuParityTest {

    private static final String NS = "https://example.org/menu-parity#";

    private Preferences preferences;
    private String savedToken;
    private boolean savedReadOnly;
    private boolean savedConfirm;

    @BeforeEach
    void enableWrites() {
        preferences = McpConfig.prefs();
        savedToken = preferences.getString(McpConfig.KEY_TOKEN, "");
        savedReadOnly = preferences.getBoolean(McpConfig.KEY_READ_ONLY, false);
        savedConfirm = preferences.getBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
        preferences.putBoolean(McpConfig.KEY_READ_ONLY, false);
        preferences.putBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
    }

    @AfterEach
    void restorePreferences() {
        preferences.putString(McpConfig.KEY_TOKEN, savedToken);
        preferences.putBoolean(McpConfig.KEY_READ_ONLY, savedReadOnly);
        preferences.putBoolean(McpConfig.KEY_CONFIRM_WRITES, savedConfirm);
    }

    private record Harness(
            OWLOntologyManager om,
            OWLDataFactory df,
            OWLOntology active,
            OWLModelManager mm,
            ToolContext ctx,
            Map<String, SyncToolSpecification> tools) {

        @SuppressWarnings("unchecked")
        Map<String, Object> callOk(String name, Map<String, Object> args) {
            CallToolResult res = callRaw(name, args);
            assertFalse(Boolean.TRUE.equals(res.isError()),
                    () -> name + " returned error: " + res.structuredContent());
            return (Map<String, Object>) res.structuredContent();
        }

        CallToolResult callRaw(String name, Map<String, Object> args) {
            SyncToolSpecification spec = tools.get(name);
            assertNotNull(spec, "Missing tool " + name);
            return spec.callHandler().apply(
                    ToolTestExchange.localAdmin(),
                    new CallToolRequest(name, args));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void reasonerStopConfigureAndListStatusMatchProtege566() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology active = om.createOntology(IRI.create("https://example.org/reasoner-parity"));
        OWLClass animal = df.getOWLClass(IRI.create(NS + "Animal"));
        OWLClass dog = df.getOWLClass(IRI.create(NS + "Dog"));
        om.addAxiom(active, df.getOWLSubClassOfAxiom(dog, animal));

        AtomicInteger kills = new AtomicInteger();
        AtomicInteger classificationKills = new AtomicInteger();
        AtomicBoolean inProgress = new AtomicBoolean(false);
        AtomicReference<ReasonerStatus> statusRef = new AtomicReference<>(ReasonerStatus.INITIALIZED);
        AtomicReference<Set<InferenceType>> lastClassifiedTypes = new AtomicReference<>();
        List<EventType> firedEvents = new ArrayList<>();
        List<OWLModelManagerListener> listeners = new ArrayList<>();
        ReasonerPreferences reasonerPrefs = new ReasonerPreferences();
        ProtegeOWLReasonerInfo info = (ProtegeOWLReasonerInfo) Proxy.newProxyInstance(
                ProtegeOWLReasonerInfo.class.getClassLoader(),
                new Class<?>[] {ProtegeOWLReasonerInfo.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getReasonerId" -> "org.semanticweb.HermiT";
                    case "getReasonerName" -> "HermiT";
                    case "getReasonerFactory" -> new ReasonerFactory();
                    case "getRecommendedBuffering" ->
                            org.semanticweb.owlapi.reasoner.BufferingMode.BUFFERING;
                    case "initialise", "dispose" -> null;
                    default -> null;
                });

        OWLReasonerManager rm = (OWLReasonerManager) Proxy.newProxyInstance(
                OWLReasonerManager.class.getClassLoader(),
                new Class<?>[] {OWLReasonerManager.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getCurrentReasonerFactoryId" -> "org.semanticweb.HermiT";
                    case "getCurrentReasonerFactory" -> info;
                    case "getCurrentReasonerName" -> "HermiT";
                    case "getInstalledReasonerFactories" -> Set.of(info);
                    case "getReasonerStatus" -> statusRef.get();
                    case "isClassified" -> statusRef.get() == ReasonerStatus.INITIALIZED;
                    case "isClassificationInProgress" -> inProgress.get();
                    case "getReasonerPreferences" -> reasonerPrefs;
                    case "killCurrentClassification" -> {
                        classificationKills.incrementAndGet();
                        inProgress.set(false);
                        yield null;
                    }
                    case "killCurrentReasoner" -> {
                        kills.incrementAndGet();
                        statusRef.set(ReasonerStatus.REASONER_NOT_INITIALIZED);
                        yield null;
                    }
                    case "classifyAsynchronously" -> {
                        @SuppressWarnings("unchecked")
                        Set<InferenceType> types = (Set<InferenceType>) a[0];
                        lastClassifiedTypes.set(EnumSet.copyOf(types));
                        statusRef.set(ReasonerStatus.INITIALIZED);
                        for (OWLModelManagerListener l : List.copyOf(listeners)) {
                            l.handleChange(new OWLModelManagerChangeEvent(
                                    null, EventType.ONTOLOGY_CLASSIFIED));
                        }
                        yield true;
                    }
                    default -> null;
                });

        OWLModelManager mm = (OWLModelManager) Proxy.newProxyInstance(
                OWLModelManager.class.getClassLoader(),
                new Class<?>[] {OWLModelManager.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getActiveOntology" -> active;
                    case "getOntologies" -> om.getOntologies();
                    case "getDirtyOntologies" -> Set.of();
                    case "getOWLDataFactory" -> df;
                    case "getOWLOntologyManager" -> om;
                    case "getOWLReasonerManager" -> rm;
                    case "addListener" -> {
                        listeners.add((OWLModelManagerListener) a[0]);
                        yield null;
                    }
                    case "removeListener" -> {
                        listeners.remove((OWLModelManagerListener) a[0]);
                        yield null;
                    }
                    case "fireEvent" -> {
                        firedEvents.add((EventType) a[0]);
                        yield null;
                    }
                    case "getReasoner" -> {
                        OWLReasoner r = new ReasonerFactory().createReasoner(active);
                        r.precomputeInferences(InferenceType.CLASS_HIERARCHY);
                        yield r;
                    }
                    default -> null;
                });

        // Baseline: verify real Protege 5.6.6 StopReasonerAction calls killCurrentReasoner + fires REASONER_CHANGED
        StopReasonerAction stopAction = new StopReasonerAction() {
            @Override
            public OWLModelManager getOWLModelManager() {
                return mm;
            }
        };
        stopAction.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "stop"));
        assertEquals(1, kills.get());
        assertEquals(List.of(EventType.REASONER_CHANGED), firedEvents);

        // Reset state and verify MCP tools match
        kills.set(0);
        firedEvents.clear();
        statusRef.set(ReasonerStatus.INITIALIZED);
        inProgress.set(true);

        Harness h = harness(om, df, active, mm);
        Map<String, Object> listed = h.callOk("list_reasoners", Map.of());
        assertEquals("INITIALIZED", listed.get("status"));
        assertEquals(true, listed.get("classified"));
        assertEquals(true, listed.get("in_progress"));
        assertNotNull(listed.get("precomputed_inferences"));

        Map<String, Object> stopped = h.callOk("run_reasoner", Map.of("action", "stop"));
        assertEquals(true, stopped.get("stopped"));
        assertEquals("REASONER_NOT_INITIALIZED", stopped.get("status"));
        assertEquals(1, classificationKills.get());
        assertEquals(1, kills.get());
        assertEquals(List.of(EventType.REASONER_CHANGED), firedEvents);

        Map<String, Object> configured = h.callOk("run_reasoner", Map.of(
                "action", "start",
                "inference_types", List.of("class_hierarchy", "disjoint_classes"),
                "save_preferences", true));
        assertEquals(true, configured.get("started"));
        assertEquals(true, configured.get("preferences_saved"));
        assertEquals(List.of("class_hierarchy", "disjoint_classes"),
                configured.get("inference_types"));
        assertEquals(EnumSet.of(InferenceType.CLASS_HIERARCHY, InferenceType.DISJOINT_CLASSES),
                lastClassifiedTypes.get());
        assertTrue(reasonerPrefs.getRequired().contains(InferenceType.CLASS_HIERARCHY));
        assertTrue(reasonerPrefs.getDisallowed().contains(InferenceType.SAME_INDIVIDUAL));
    }

    @Test
    @SuppressWarnings("unchecked")
    void saveAsExplicitFormatAndGatherOntologiesWithCatalogAndReload(@TempDir Path temp)
            throws Exception {
        Path impFile = temp.resolve("source").resolve("shared.owl");
        Path actFile = temp.resolve("source").resolve("app.owl");
        Files.createDirectories(impFile.getParent());

        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology imported = om.createOntology(IRI.create("https://example.org/imp"));
        om.addAxiom(imported, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(NS + "Base"))));
        om.setOntologyDocumentIRI(imported, IRI.create(impFile.toFile()));
        om.saveOntology(imported, new TurtleDocumentFormat(), IRI.create(impFile.toFile()));

        OWLOntology active = om.createOntology(IRI.create("https://example.org/app"));
        om.applyChange(new org.semanticweb.owlapi.model.AddImport(
                active, df.getOWLImportsDeclaration(IRI.create("https://example.org/imp"))));
        om.addAxiom(active, df.getOWLSubClassOfAxiom(
                df.getOWLClass(IRI.create(NS + "Sub")),
                df.getOWLClass(IRI.create(NS + "Base"))));
        om.setOntologyDocumentIRI(active, IRI.create(actFile.toFile()));
        om.saveOntology(active, new TurtleDocumentFormat(), IRI.create(actFile.toFile()));

        Harness h = harness(om, df, active);

        // 1. Explicit format override on save_ontology (.owl extension written as Turtle + verified round-trip)
        Path explicitOut = temp.resolve("explicit-out.owl");
        Map<String, Object> saved = h.callOk("save_ontology", Map.of(
                "path", explicitOut.toString(),
                "format", "turtle",
                "verify_round_trip", true));
        assertEquals(true, saved.get("saved"));
        assertEquals(true, saved.get("verified"));
        assertEquals("TurtleDocumentFormat", saved.get("format"));
        String content = Files.readString(explicitOut);
        assertTrue(content.contains("@prefix") || content.contains("PREFIX"), content);

        // 2. Gather ontologies into a clean directory with catalog-v001.xml + <nextCatalog> preservation
        Path gatherDir = temp.resolve("gathered");
        Files.createDirectories(gatherDir);
        Files.writeString(gatherDir.resolve("catalog-v001.xml"), """
                <?xml version="1.0" encoding="UTF-8" standalone="no"?>
                <catalog prefer="public" xmlns="urn:oasis:names:tc:entity:xmlns:xml:catalog">
                  <nextCatalog catalog="../extra-catalog.xml"/>
                </catalog>
                """);
        IRI liveActiveDocBefore = om.getOntologyDocumentIRI(active);
        Map<String, Object> gathered = h.callOk("save_ontology", Map.of(
                "gather_dir", gatherDir.toString(),
                "scope", "imports_closure",
                "format", "turtle",
                "write_catalog", true));
        assertEquals(true, gathered.get("gathered"));
        assertEquals(2, gathered.get("ontology_count"));
        assertEquals(liveActiveDocBefore, om.getOntologyDocumentIRI(active),
                "gather_dir must not rebind live workspace document IRIs");
        Path catalogPath = gatherDir.resolve("catalog-v001.xml");
        assertTrue(Files.isRegularFile(catalogPath));
        String catalogXml = Files.readString(catalogPath);
        assertTrue(catalogXml.contains("<nextCatalog"), catalogXml);
        assertTrue(catalogXml.contains("extra-catalog.xml"), catalogXml);
        assertTrue(catalogXml.contains("https://example.org/imp"), catalogXml);

        // 3. Zero-arg reload from disk
        Path reloadedTarget = temp.resolve("reloadable.ttl");
        h.callOk("save_ontology", Map.of("path", reloadedTarget.toString(), "format", "turtle"));
        Files.writeString(reloadedTarget, Files.readString(reloadedTarget)
                + "\n<https://example.org/menu-parity#DiskAdded> a <http://www.w3.org/2002/07/owl#Class> .\n");
        Map<String, Object> reloaded = h.callOk("load_ontology", Map.of("reload", true));
        assertEquals(true, reloaded.get("reloaded"));
        assertTrue(h.mm().getActiveOntology().containsClassInSignature(
                IRI.create(NS + "DiskAdded")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void liveProjectFileMaterializationUsageAndCreateTermsDisjointSiblings(@TempDir Path temp)
            throws Exception {
        // 1. Live project_file materialization (lifting 500 cap for project_file while keeping it for new_ontology)
        Path sourceDoc = temp.resolve("ontology.ttl");
        OWLOntology source = matSourceOntology(sourceDoc);
        writeMatPolicy(temp);
        HistoryManager history = new HistoryManagerImpl(source.getOWLOntologyManager());
        source.getOWLOntologyManager().addOntologyChangeListener(history::logChanges);
        OWLModelManager matMm = MaterializationToolsTest.wire(source, history, new AtomicInteger());
        OntologyAccess matAccess = HeadlessAccess.overSwingEdt(matMm);
        ToolContext matCtx = new ToolContext(matAccess, new McpServerController(matAccess));
        try {
            Map<String, SyncToolSpecification> matTools = ToolCatalog.buildAll(matCtx).stream()
                    .collect(Collectors.toMap(s -> s.tool().name(), Function.identity()));

            // Source file aliasing must be rejected
            CallToolResult aliased = matTools.get("materialize_inferences").callHandler().apply(
                    ToolTestExchange.localAdmin(),
                    new CallToolRequest("materialize_inferences", Map.of(
                            "categories", List.of("subclass_axioms"),
                            "destination", Map.of("kind", "project_file",
                                    "identifier", sourceDoc.toString()),
                            "provenance", Map.of("generator", "test", "purpose", "alias guard"),
                            "limits", Map.of("max_axioms_per_category", 1000,
                                    "max_axioms_total", 1000, "max_bytes", 1_048_576,
                                    "timeout_ms", 30_000))));
            assertTrue(Boolean.TRUE.equals(aliased.isError()));
            assertEquals("materialization_destination_conflict",
                    ((Map<?, ?>) aliased.structuredContent()).get("code"));

            // >500 limit succeeds for project_file and commits atomically off-EDT
            Path outFile = temp.resolve("inferred-export.ofn");
            CallToolResult previewRes = matTools.get("materialize_inferences").callHandler().apply(
                    ToolTestExchange.localAdmin(),
                    new CallToolRequest("materialize_inferences", Map.of(
                            "categories", List.of("subclass_axioms"),
                            "destination", Map.of("kind", "project_file",
                                    "identifier", outFile.toString()),
                            "provenance", Map.of("generator", "test", "purpose", "live export"),
                            "limits", Map.of("max_axioms_per_category", 1000,
                                    "max_axioms_total", 1000, "max_bytes", 1_048_576,
                                    "timeout_ms", 30_000))));
            assertFalse(Boolean.TRUE.equals(previewRes.isError()),
                    () -> String.valueOf(previewRes.structuredContent()));
            Map<String, Object> preview = (Map<String, Object>) previewRes.structuredContent();
            Map<String, Object> artifact = (Map<String, Object>) preview.get("artifact");

            CallToolResult commitRes = matTools.get("commit_materialization").callHandler().apply(
                    ToolTestExchange.localAdmin(),
                    new CallToolRequest("commit_materialization", Map.of(
                            "artifact_id", artifact.get("artifact_id"),
                            "artifact_fingerprint", artifact.get("artifact_fingerprint"),
                            "confirm", true)));
            assertFalse(Boolean.TRUE.equals(commitRes.isError()),
                    () -> String.valueOf(commitRes.structuredContent()));
            Map<String, Object> committed = (Map<String, Object>) commitRes.structuredContent();
            assertEquals(true, committed.get("committed"));
            assertTrue(Files.isRegularFile(outFile));

            OWLOntology parsedExport = OWLManager.createOWLOntologyManager()
                    .loadOntologyFromOntologyDocument(outFile.toFile());
            assertTrue(parsedExport.getAxiomCount() >= 1);

            // Re-committing onto an existing different project_file without overwrite=true must refuse
            Path differentTarget = temp.resolve("existing-other.ofn");
            Files.writeString(differentTarget, """
                    Ontology(<https://example.org/other-target>
                      Declaration(Class(<https://example.org/other-target#Existing>))
                    )
                    """);
            CallToolResult previewExisting = matTools.get("materialize_inferences").callHandler().apply(
                    ToolTestExchange.localAdmin(),
                    new CallToolRequest("materialize_inferences", Map.of(
                            "categories", List.of("subclass_axioms"),
                            "destination", Map.of("kind", "project_file",
                                    "identifier", differentTarget.toString()),
                            "provenance", Map.of("generator", "test", "purpose", "overwrite guard"),
                            "limits", Map.of("max_axioms_per_category", 1000,
                                    "max_axioms_total", 1000, "max_bytes", 1_048_576,
                                    "timeout_ms", 30_000))));
            assertFalse(Boolean.TRUE.equals(previewExisting.isError()),
                    () -> String.valueOf(previewExisting.structuredContent()));
            Map<String, Object> existingArtifact =
                    (Map<String, Object>) ((Map<String, Object>) previewExisting.structuredContent())
                            .get("artifact");
            CallToolResult refusedOverwrite = matTools.get("commit_materialization").callHandler().apply(
                    ToolTestExchange.localAdmin(),
                    new CallToolRequest("commit_materialization", Map.of(
                            "artifact_id", existingArtifact.get("artifact_id"),
                            "artifact_fingerprint", existingArtifact.get("artifact_fingerprint"),
                            "confirm", true)));
            assertTrue(Boolean.TRUE.equals(refusedOverwrite.isError()));
            assertEquals("materialization_target_exists",
                    ((Map<?, ?>) refusedOverwrite.structuredContent()).get("code"));

            // new_ontology still enforces the 500-axiom live stall budget
            CallToolResult overLiveCap = matTools.get("materialize_inferences").callHandler().apply(
                    ToolTestExchange.localAdmin(),
                    new CallToolRequest("materialize_inferences", Map.of(
                            "categories", List.of("subclass_axioms"),
                            "destination", Map.of("kind", "new_ontology",
                                    "identifier", "https://example.org/over-cap"),
                            "provenance", Map.of("generator", "test", "purpose", "live cap"),
                            "limits", Map.of("max_axioms_per_category", 501,
                                    "max_axioms_total", 501, "max_bytes", 1_048_576,
                                    "timeout_ms", 30_000))));
            assertTrue(Boolean.TRUE.equals(overLiveCap.isError()));
            assertEquals("materialization_live_limit_exceeded",
                    ((Map<?, ?>) overLiveCap.structuredContent()).get("code"));
        } finally {
            matCtx.dispose();
        }

        // 2. Loaded-scope Usage + create_terms(make_siblings_disjoint=true)
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology active = om.createOntology(IRI.create("https://example.org/usage-active"));
        OWLOntology siblingOnt = om.createOntology(IRI.create("https://example.org/usage-other"));
        OWLClass shared = df.getOWLClass(IRI.create(NS + "SharedRoot"));
        om.addAxiom(active, df.getOWLDeclarationAxiom(shared));
        om.addAxiom(siblingOnt, df.getOWLSubClassOfAxiom(
                df.getOWLClass(IRI.create(NS + "ExternalChild")), shared));

        Harness h = harness(om, df, active);
        Map<String, Object> usage = h.callOk("get_axioms_for_entity", Map.of(
                "entity", shared.getIRI().toString(),
                "scope", "loaded",
                "include_ontology_source", true));
        assertEquals("loaded", usage.get("scope"));
        Map<String, Object> byOnt = (Map<String, Object>) usage.get("by_ontology");
        assertTrue(byOnt.containsKey("https://example.org/usage-active"));
        assertTrue(byOnt.containsKey("https://example.org/usage-other"));
        List<Map<String, Object>> items =
                (List<Map<String, Object>>) ((Map<String, Object>) usage.get("axioms")).get("items");
        assertTrue(items.stream().allMatch(row -> row.containsKey("ontology")));

        Map<String, Object> created = h.callOk("create_terms", Map.of(
                "namespace", NS,
                "make_siblings_disjoint", true,
                "terms", List.of(
                        Map.of("name", "SiblingA", "parents", List.of(shared.getIRI().toString())),
                        Map.of("name", "SiblingB", "parents", List.of(shared.getIRI().toString())))));
        assertEquals(1, created.get("disjoint_groups_added"));
        Set<OWLDisjointClassesAxiom> disjoints = active.getAxioms(org.semanticweb.owlapi.model.AxiomType.DISJOINT_CLASSES);
        assertEquals(1, disjoints.size());
        assertEquals(Set.of(
                df.getOWLClass(IRI.create(NS + "SiblingA")),
                df.getOWLClass(IRI.create(NS + "SiblingB"))),
                disjoints.iterator().next().getClassesInSignature());
    }

    private static OWLOntology matSourceOntology(Path document) throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLOntology ontology = manager.createOntology(IRI.create("https://example.org/mat-source"));
        OWLClass animal = df.getOWLClass(IRI.create("https://example.org/mat-source#Animal"));
        OWLClass mammal = df.getOWLClass(IRI.create("https://example.org/mat-source#Mammal"));
        OWLClass dog = df.getOWLClass(IRI.create("https://example.org/mat-source#Dog"));
        manager.addAxiom(ontology, df.getOWLSubClassOfAxiom(mammal, animal));
        manager.addAxiom(ontology, df.getOWLSubClassOfAxiom(dog, mammal));
        manager.setOntologyDocumentIRI(ontology, IRI.create(document.toFile()));
        manager.saveOntology(ontology, new TurtleDocumentFormat(), IRI.create(document.toFile()));
        return ontology;
    }

    private static Path writeMatPolicy(Path root) throws Exception {
        Path policy = root.resolve(".protege-mcp").resolve("project.yaml");
        String yaml = ProjectPolicyFixtures.minimalPolicy(
                        "mat-menu-parity", "https://example.org/mat-source")
                .replace("version: 1", "version: 2")
                + "validation:\n"
                + "  required_stages: [structural]\n"
                + "materialization:\n"
                + "  allowed_reasoners: []\n"
                + "  allowed_categories: [subclass_axioms]\n"
                + "  allowed_destinations: [new_ontology, project_file]\n"
                + "  allow_source_write: false\n"
                + "  max_axioms_per_category: 1000\n"
                + "  max_axioms_total: 1000\n"
                + "  max_bytes: 1048576\n"
                + "  timeout_ms: 30000\n";
        ProjectPolicyFixtures.writePolicy(policy, yaml);
        return policy;
    }

    private Harness harness(OWLOntologyManager om, OWLDataFactory df, OWLOntology active) {
        OWLModelManager baseMm = FakeModelManager.withNoReasonerSelected(active);
        HistoryManager history = new HistoryManagerImpl(om);
        AtomicReference<OWLOntology> activeRef = new AtomicReference<>(active);
        OWLModelManager mm = (OWLModelManager) Proxy.newProxyInstance(
                OWLModelManager.class.getClassLoader(),
                new Class<?>[] {OWLModelManager.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getActiveOntology" -> activeRef.get();
                    case "getActiveOntologies" -> om.getImportsClosure(activeRef.get());
                    case "getOntologies" -> om.getOntologies();
                    case "getOWLOntologyManager" -> om;
                    case "getOWLDataFactory" -> df;
                    case "setActiveOntology" -> {
                        activeRef.set((OWLOntology) a[0]);
                        yield null;
                    }
                    case "createNewOntology" -> om.createOntology((OWLOntologyID) a[0]);
                    case "getDirtyOntologies" -> Set.of();
                    case "isDirty" -> false;
                    case "getHistoryManager" -> history;
                    case "getOntologyCatalogManager" -> null;
                    case "save" -> {
                        om.saveOntology((OWLOntology) a[0]);
                        yield null;
                    }
                    case "removeOntology" -> {
                        om.removeOntology((OWLOntology) a[0]);
                        yield true;
                    }
                    case "addListener", "removeListener", "fireEvent", "setClean" -> null;
                    default -> {
                        try {
                            yield m.invoke(baseMm, a);
                        } catch (java.lang.reflect.InvocationTargetException ite) {
                            throw ite.getCause();
                        }
                    }
                });
        return harness(om, df, active, mm);
    }

    private Harness harness(OWLOntologyManager om, OWLDataFactory df, OWLOntology active,
            OWLModelManager mm) {
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        Map<String, SyncToolSpecification> tools = ToolCatalog.buildAll(ctx).stream()
                .collect(Collectors.toMap(s -> s.tool().name(), Function.identity()));
        return new Harness(om, df, active, mm, ctx, tools);
    }
}
