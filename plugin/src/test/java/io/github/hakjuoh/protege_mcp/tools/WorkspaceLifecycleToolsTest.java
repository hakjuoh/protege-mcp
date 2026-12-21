package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.history.HistoryManager;
import org.protege.editor.owl.model.history.HistoryManagerImpl;
import org.protege.editor.owl.model.inference.OWLReasonerManager;
import org.protege.editor.owl.model.inference.ReasonerStatus;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class WorkspaceLifecycleToolsTest {

    private static final String ONT_A = "https://example.org/lifecycle-a";
    private static final String ONT_B = "https://example.org/lifecycle-b";
    private static final String ONT_IMP = "https://example.org/lifecycle-imp";

    private record WorkspaceFixture(
            OWLOntologyManager manager,
            OWLModelManager mm,
            ToolContext ctx,
            Set<OWLOntologyID> dirtyIds,
            AtomicReference<OWLOntology> activeRef,
            HistoryManager history,
            AtomicInteger loadEvents,
            AtomicInteger activeEvents) {

        void markDirty(OWLOntology ontology) {
            dirtyIds.add(ontology.getOntologyID());
        }
    }

    private WorkspaceFixture createWorkspace(OWLOntology... initial) {
        OWLOntologyManager mgr = initial[0].getOWLOntologyManager();
        OWLModelManager base = FakeModelManager.withNoReasonerSelected(initial[0]);
        Set<OWLOntologyID> dirtyIds = new LinkedHashSet<>();
        AtomicReference<OWLOntology> activeRef = new AtomicReference<>(initial[0]);
        HistoryManager history = new HistoryManagerImpl(mgr);
        AtomicInteger loadEvents = new AtomicInteger();
        AtomicInteger activeEvents = new AtomicInteger();

        OWLReasonerManager reasonerManager = (OWLReasonerManager) Proxy.newProxyInstance(
                WorkspaceLifecycleToolsTest.class.getClassLoader(),
                new Class<?>[] {OWLReasonerManager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getReasonerStatus" -> ReasonerStatus.REASONER_NOT_INITIALIZED;
                    case "getCurrentReasonerFactory", "getCurrentReasonerFactoryId" -> null;
                    case "getCurrentReasonerName" -> "None";
                    case "getInstalledReasonerFactories" -> Set.of();
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        OWLModelManager mm = (OWLModelManager) Proxy.newProxyInstance(
                WorkspaceLifecycleToolsTest.class.getClassLoader(),
                new Class<?>[] {OWLModelManager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getActiveOntology" -> activeRef.get();
                    case "getActiveOntologies" -> mgr.getImportsClosure(activeRef.get());
                    case "getOntologies" -> mgr.getOntologies();
                    case "getOWLOntologyManager" -> mgr;
                    case "getOWLDataFactory" -> mgr.getOWLDataFactory();
                    case "getHistoryManager" -> history;
                    case "getOWLReasonerManager" -> reasonerManager;
                    case "getDirtyOntologies" -> {
                        Set<OWLOntology> out = new LinkedHashSet<>();
                        for (OWLOntology ont : mgr.getOntologies()) {
                            if (dirtyIds.contains(ont.getOntologyID())) {
                                out.add(ont);
                            }
                        }
                        yield out;
                    }
                    case "isDirty" -> dirtyIds.contains(((OWLOntology) args[0]).getOntologyID());
                    case "setActiveOntology" -> {
                        activeRef.set((OWLOntology) args[0]);
                        yield null;
                    }
                    case "removeOntology" -> {
                        OWLOntology target = (OWLOntology) args[0];
                        // Enforce real Protégé OWLModelManagerImpl invariants.
                        if (target.equals(activeRef.get())) {
                            yield false;
                        }
                        if (mgr.contains(target.getOntologyID()) && mgr.getOntologies().size() == 1) {
                            yield false;
                        }
                        dirtyIds.remove(target.getOntologyID());
                        mgr.removeOntology(target);
                        yield true;
                    }
                    case "fireEvent" -> {
                        String ev = String.valueOf(args[0]);
                        if ("ONTOLOGY_LOADED".equals(ev)) {
                            loadEvents.incrementAndGet();
                        } else if ("ACTIVE_ONTOLOGY_CHANGED".equals(ev)) {
                            activeEvents.incrementAndGet();
                        }
                        yield null;
                    }
                    case "applyChange" -> {
                        OWLOntologyChange ch = (OWLOntologyChange) args[0];
                        List<OWLOntologyChange> list = List.of(ch);
                        mgr.applyChanges(list);
                        history.logChanges(list);
                        dirtyIds.add(ch.getOntology().getOntologyID());
                        yield true;
                    }
                    case "applyChanges" -> {
                        @SuppressWarnings("unchecked")
                        List<OWLOntologyChange> list = (List<OWLOntologyChange>) args[0];
                        mgr.applyChanges(list);
                        history.logChanges(list);
                        for (OWLOntologyChange ch : list) {
                            dirtyIds.add(ch.getOntology().getOntologyID());
                        }
                        yield true;
                    }
                    default -> method.invoke(base, args);
                });

        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        return new WorkspaceFixture(mgr, mm, ctx, dirtyIds, activeRef, history, loadEvents, activeEvents);
    }

    @Test
    @SuppressWarnings("unchecked")
    void reloadReplacesSoleActiveOntologyAndGuardsDirtyEdits(@TempDir Path temp) throws Exception {
        Path file = temp.resolve("a.ttl");
        Files.writeString(file, """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <%s> a owl:Ontology .
                <%s#Initial> a owl:Class .
                """.formatted(ONT_A, ONT_A));

        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology initial = mgr.loadOntologyFromOntologyDocument(file.toFile());
        WorkspaceFixture fx = createWorkspace(initial);

        // External edit on disk adds UpdatedClass
        Files.writeString(file, """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <%s> a owl:Ontology .
                <%s#Initial> a owl:Class .
                <%s#Updated> a owl:Class .
                """.formatted(ONT_A, ONT_A, ONT_A));

        // 1. reload=false keeps existing loaded ontology cleanly
        CallToolResult noReload = call(fx.ctx(), "load_ontology", Map.of("source", file.toString()));
        assertFalse(Boolean.TRUE.equals(noReload.isError()));
        assertEquals(false, structured(noReload).get("reloaded"));
        assertFalse(fx.mm().getActiveOntology().containsClassInSignature(IRI.create(ONT_A + "#Updated")));

        // 2. Clean reload=true replaces sole active ontology via placeholder swap
        long revBefore = fx.ctx().revisions().version();
        CallToolResult cleanReload = call(fx.ctx(), "load_ontology", Map.of(
                "source", file.toString(),
                "reload", true));
        assertFalse(Boolean.TRUE.equals(cleanReload.isError()), () -> "unexpected error: " + cleanReload);
        Map<String, Object> body = structured(cleanReload);
        assertEquals(true, body.get("reloaded"));
        assertEquals(false, body.get("forced"));
        assertEquals(false, body.get("dirty_discarded"));
        assertEquals(1, ((Number) body.get("workspace_ontologies")).intValue());
        assertTrue(fx.mm().getActiveOntology().containsClassInSignature(IRI.create(ONT_A + "#Updated")));
        assertTrue(fx.ctx().revisions().version() > revBefore, "reload must advance revision");
        assertFalse(fx.history().canUndo(), "load/reload must not push onto undo stack");

        // 3. Edit active ontology so it becomes dirty -> reload=true without force must refuse cleanly
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLClass dirtyClass = df.getOWLClass(IRI.create(ONT_A + "#UnsavedLocal"));
        fx.mm().applyChange(new AddAxiom(fx.mm().getActiveOntology(), df.getOWLDeclarationAxiom(dirtyClass)));
        assertTrue(fx.history().canUndo());

        Files.writeString(file, """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <%s> a owl:Ontology .
                <%s#ThirdVersion> a owl:Class .
                """.formatted(ONT_A, ONT_A));

        CallToolResult dirtyRefused = call(fx.ctx(), "load_ontology", Map.of(
                "source", file.toString(),
                "reload", true));
        assertTrue(Boolean.TRUE.equals(dirtyRefused.isError()));
        Map<String, Object> err = structured(dirtyRefused);
        assertEquals("dirty_ontology", err.get("code"));
        assertTrue(fx.mm().getActiveOntology().containsClassInSignature(dirtyClass.getIRI()),
                "refused reload must preserve in-memory dirty class");
        assertFalse(fx.mm().getActiveOntology().containsClassInSignature(IRI.create(ONT_A + "#ThirdVersion")));

        // 4. Failed parse on reload leaves dirty workspace untouched even with force=true
        Path missing = temp.resolve("does-not-exist.ttl");
        CallToolResult brokenReload = call(fx.ctx(), "load_ontology", Map.of(
                "source", missing.toString(),
                "reload", true,
                "force", true));
        assertTrue(Boolean.TRUE.equals(brokenReload.isError()));
        assertTrue(fx.mm().getActiveOntology().containsClassInSignature(dirtyClass.getIRI()));

        // 5. reload=true with force=true discards dirty edits cleanly and reloads ThirdVersion
        assertTrue(fx.history().canUndo(), "the dirty edit is on the undo stack before the reload");
        CallToolResult forcedReload = call(fx.ctx(), "load_ontology", Map.of(
                "source", file.toString(),
                "reload", true,
                "force", true));
        assertFalse(Boolean.TRUE.equals(forcedReload.isError()));
        Map<String, Object> forcedBody = structured(forcedReload);
        assertEquals(true, forcedBody.get("reloaded"));
        assertEquals(true, forcedBody.get("forced"));
        assertEquals(true, forcedBody.get("dirty_discarded"));
        assertFalse(fx.mm().getActiveOntology().containsClassInSignature(dirtyClass.getIRI()));
        assertTrue(fx.mm().getActiveOntology().containsClassInSignature(IRI.create(ONT_A + "#ThirdVersion")));
        assertTrue(fx.mm().getDirtyOntologies().isEmpty(), "reloaded ontology should no longer be dirty");
        assertFalse(fx.history().canUndo(),
                "reload must drop undo entries that point at the removed ontology object");
        assertFalse(fx.history().canRedo());
    }

    @Test
    @SuppressWarnings("unchecked")
    void closeOntologyEnforcesDirtySoleOntologyAndDeterministicFallback() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology imp = mgr.createOntology(IRI.create(ONT_IMP));
        OWLOntology b = mgr.createOntology(IRI.create(ONT_B));
        mgr.applyChange(new AddImport(b, df.getOWLImportsDeclaration(IRI.create(ONT_IMP))));
        OWLOntology a = mgr.createOntology(IRI.create(ONT_A));

        WorkspaceFixture fx = createWorkspace(a);
        // Active is A; remaining are B (root) and IMP (imported by B).
        fx.markDirty(a);

        // 1. Unknown ontology IRI fails closed with not_found
        CallToolResult notFound = call(fx.ctx(), "close_ontology", Map.of("ontology_iri", "https://example.org/missing"));
        assertTrue(Boolean.TRUE.equals(notFound.isError()));
        assertEquals("not_found", structured(notFound).get("code"));

        // 2. Dirty ontology refuses with dirty_ontology unless force=true
        CallToolResult dirtyClose = call(fx.ctx(), "close_ontology", Map.of());
        assertTrue(Boolean.TRUE.equals(dirtyClose.isError()));
        assertEquals("dirty_ontology", structured(dirtyClose).get("code"));
        assertEquals(3, mgr.getOntologies().size());

        // 3. Force close active A selects non-imported root B over imported IMP
        fx.history().logChanges(List.of(new org.semanticweb.owlapi.model.AddAxiom(a,
                df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(ONT_A + "#Logged"))))));
        assertTrue(fx.history().canUndo());
        CallToolResult forcedCloseA = call(fx.ctx(), "close_ontology", Map.of("force", true));
        assertFalse(Boolean.TRUE.equals(forcedCloseA.isError()), () -> "unexpected error: " + forcedCloseA);
        Map<String, Object> closedABody = structured(forcedCloseA);
        assertEquals(true, closedABody.get("closed"));
        assertEquals(ONT_A, closedABody.get("closed_ontology_iri"));
        assertEquals(ONT_B, closedABody.get("active_ontology_iri"),
                "fallback should prefer non-imported root over imported ontology");
        assertEquals(2, ((Number) closedABody.get("remaining_count")).intValue());
        assertEquals(true, closedABody.get("was_active"));
        assertEquals(true, closedABody.get("forced"));
        assertEquals(true, closedABody.get("dirty_discarded"));
        assertFalse(fx.history().canUndo(),
                "close must drop undo entries that point at the removed ontology object");

        // 4. Closing imported IMP refuses by default and succeeds with force_imported=true
        CallToolResult refusedImp = call(fx.ctx(), "close_ontology", Map.of("ontology_iri", ONT_IMP));
        assertTrue(Boolean.TRUE.equals(refusedImp.isError()));
        assertEquals("ontology_imported", structured(refusedImp).get("code"));

        CallToolResult closeImp = call(fx.ctx(), "close_ontology",
                Map.of("ontology_iri", ONT_IMP, "force_imported", true));
        assertFalse(Boolean.TRUE.equals(closeImp.isError()));
        Map<String, Object> closeImpBody = structured(closeImp);
        assertEquals(ONT_IMP, closeImpBody.get("closed_ontology_iri"));
        assertEquals(ONT_B, closeImpBody.get("active_ontology_iri"));
        assertEquals(false, closeImpBody.get("was_active"));
        assertEquals(1, ((Number) closeImpBody.get("remaining_count")).intValue());

        // 5. Sole open ontology (clean) refuses with last_ontology_open
        CallToolResult lastOpen = call(fx.ctx(), "close_ontology", Map.of("force", true));
        assertTrue(Boolean.TRUE.equals(lastOpen.isError()));
        assertEquals("last_ontology_open", structured(lastOpen).get("code"));
        assertEquals(1, mgr.getOntologies().size());

        // 6. Sole open ontology (dirty, force=false) checks dirty_ontology FIRST
        fx.markDirty(b);
        CallToolResult lastDirty = call(fx.ctx(), "close_ontology", Map.of());
        assertTrue(Boolean.TRUE.equals(lastDirty.isError()));
        assertEquals("dirty_ontology", structured(lastDirty).get("code"));
    }

    private static CallToolResult call(ToolContext ctx, String name, Map<String, Object> args) {
        ToolRegistry registry = new ToolRegistry(ctx.audit());
        OntologyDocumentTools.register(registry, ctx);
        for (SyncToolSpecification spec : registry.build()) {
            if (name.equals(spec.tool().name())) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(name, args));
            }
        }
        throw new AssertionError("Missing tool " + name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult res) {
        assertNotNull(res.structuredContent());
        return (Map<String, Object>) res.structuredContent();
    }
}
