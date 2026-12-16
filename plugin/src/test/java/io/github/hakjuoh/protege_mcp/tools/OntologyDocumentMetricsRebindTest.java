package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;

import java.awt.Component;
import java.awt.Container;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JPanel;
import javax.swing.JTable;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.ui.workspace.WorkspaceTab;
import org.protege.editor.owl.OWLEditorKit;
import org.protege.editor.owl.model.OWLModelManager;
import org.protege.editor.owl.model.OWLWorkspace;
import org.protege.editor.owl.ui.metrics.MetricsPanel;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/**
 * Regressions for hidden {@link MetricsPanel} views stranded on a removed ontology during
 * {@code load_ontology(reload=true)} and {@code close_ontology}.
 */
class OntologyDocumentMetricsRebindTest {

    private static final String PRIMARY_IRI = "https://example.org/metrics-rebind/primary";
    private static final String SECONDARY_IRI = "https://example.org/metrics-rebind/secondary";

    @Test
    void reloadSoleOntologyRebindsHiddenMetricsPanelBeforeRemovalAndPlaceholderCleanup(
            @TempDir Path dir) throws Exception {
        Path file = writeOntology(dir.resolve("primary.rdf"), PRIMARY_IRI, "Alpha");
        OWLOntologyManager manager = OwlManagers.createConcurrent();
        OWLOntology initial = manager.loadOntologyFromOntologyDocument(file.toFile());
        AtomicReference<OWLOntology> active = new AtomicReference<>(initial);

        Fixture fixture = buildFixture(manager, active);
        fixture.metricsPanel.updateView(initial);

        // Update the file on disk and reload while Active ontology tab is hidden (!isShowing).
        writeOntology(file, PRIMARY_IRI, "Alpha", "Beta");
        DirectAccessPolicy.Rules rules = permissiveRules();
        OntologyDocumentLoader.doLoad(
                fixture.ctx,
                null,
                file.toString(),
                5_000,
                false,
                MissingImportsMode.WARN,
                rules.importNetworkRule(),
                null,
                rules,
                true,
                true);

        OWLOntology reloaded = active.get();
        assertNotSame(initial, reloaded);
        assertThrows(IllegalStateException.class, initial::getOWLOntologyManager,
                "the replaced ontology must have been detached from its manager");

        // Simulating the user later clicking the Active ontology tab and Swing painting the table.
        assertDoesNotThrow(() -> fixture.metricsPanel.updateView(reloaded));
        assertAllMetricsTablesEvaluateCleanly(fixture.metricsPanel);
    }

    @Test
    void reloadInactiveOntologyRebindsHiddenMetricsPanelStillHoldingIt(@TempDir Path dir)
            throws Exception {
        Path primaryFile = writeOntology(dir.resolve("primary.rdf"), PRIMARY_IRI, "Alpha");
        Path secondaryFile = writeOntology(dir.resolve("secondary.rdf"), SECONDARY_IRI, "Other");
        OWLOntologyManager manager = OwlManagers.createConcurrent();
        OWLOntology primary = manager.loadOntologyFromOntologyDocument(primaryFile.toFile());
        OWLOntology secondary = manager.loadOntologyFromOntologyDocument(secondaryFile.toFile());
        AtomicReference<OWLOntology> active = new AtomicReference<>(primary);

        Fixture fixture = buildFixture(manager, active);
        fixture.metricsPanel.updateView(primary);

        // Switch active ontology while Active ontology tab is hidden: MetricsPanel still holds primary.
        active.set(secondary);

        writeOntology(primaryFile, PRIMARY_IRI, "Alpha", "Beta");
        DirectAccessPolicy.Rules rules = permissiveRules();
        OntologyDocumentLoader.doLoad(
                fixture.ctx,
                null,
                primaryFile.toString(),
                5_000,
                true,
                MissingImportsMode.WARN,
                rules.importNetworkRule(),
                null,
                rules,
                true,
                true);

        assertEquals(secondary, active.get());
        assertThrows(IllegalStateException.class, primary::getOWLOntologyManager);

        assertDoesNotThrow(() -> fixture.metricsPanel.updateView(active.get()));
        assertAllMetricsTablesEvaluateCleanly(fixture.metricsPanel);
    }

    @Test
    void closeOntologyRebindsHiddenMetricsPanelBeforeRemoval(@TempDir Path dir) throws Exception {
        Path primaryFile = writeOntology(dir.resolve("primary.rdf"), PRIMARY_IRI, "Alpha");
        Path secondaryFile = writeOntology(dir.resolve("secondary.rdf"), SECONDARY_IRI, "Other");
        OWLOntologyManager manager = OwlManagers.createConcurrent();
        OWLOntology primary = manager.loadOntologyFromOntologyDocument(primaryFile.toFile());
        OWLOntology secondary = manager.loadOntologyFromOntologyDocument(secondaryFile.toFile());
        AtomicReference<OWLOntology> active = new AtomicReference<>(primary);

        Fixture fixture = buildFixture(manager, active);
        fixture.metricsPanel.updateView(primary);

        OntologyDocumentLoader.doClose(fixture.ctx, null, PRIMARY_IRI, true);

        assertEquals(secondary, active.get());
        assertThrows(IllegalStateException.class, primary::getOWLOntologyManager);

        assertDoesNotThrow(() -> fixture.metricsPanel.updateView(secondary));
        assertAllMetricsTablesEvaluateCleanly(fixture.metricsPanel);
    }

    private record Fixture(ToolContext ctx, MetricsPanel metricsPanel) {}

    private static Fixture buildFixture(
            OWLOntologyManager manager, AtomicReference<OWLOntology> active) throws Exception {
        OWLModelManager mm = modelManagerProxy(manager, active);
        OntologyAccess access = HeadlessAccess.over(mm);
        OWLEditorKit kit = access.getEditorKit();

        MetricsPanel metricsPanel = new MetricsPanel(kit);
        JPanel hiddenTabHost = new JPanel();
        hiddenTabHost.add(metricsPanel);

        OWLWorkspace workspace = allocateWorkspace(hiddenTabHost);
        setFinalField(kit, OWLEditorKit.class, "workspace", workspace);

        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        return new Fixture(ctx, metricsPanel);
    }

    private static OWLWorkspace allocateWorkspace(Component child) throws Exception {
        // Allocate a StubWorkspace via Unsafe so OWLWorkspace's constructor (which triggers
        // ProtegeApplication static init and throws HeadlessException on headless Linux CI)
        // never runs, while still exposing the real MetricsPanel via getComponents().
        StubWorkspace workspace = (StubWorkspace) allocateInstance(StubWorkspace.class);
        workspace.hostedChild = child;
        return workspace;
    }

    private static final class StubWorkspace extends OWLWorkspace {
        private Component hostedChild;

        @Override
        public Component[] getComponents() {
            return hostedChild == null ? new Component[0] : new Component[] {hostedChild};
        }

        @Override
        public Set<WorkspaceTab> getWorkspaceTabs() {
            return Set.of();
        }
    }

    private static Object allocateInstance(Class<?> type) throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field unsafeField = unsafeClass.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        return unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type);
    }

    private static void setFinalField(Object target, Class<?> owner, String name, Object value)
            throws Exception {
        Field field = owner.getDeclaredField(name);
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field unsafeField = unsafeClass.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        long offset = (long) unsafeClass.getMethod("objectFieldOffset", Field.class)
                .invoke(unsafe, field);
        unsafeClass.getMethod("putObject", Object.class, long.class, Object.class)
                .invoke(unsafe, target, offset, value);
    }

    private static void assertAllMetricsTablesEvaluateCleanly(MetricsPanel panel) {
        List<JTable> tables = new ArrayList<>();
        collectTables(panel, tables);
        assertTrue(!tables.isEmpty(), "MetricsPanel should contain at least one metrics JTable");
        for (JTable table : tables) {
            assertTrue(table.getRowCount() > 0, "metrics table should have rows");
            for (int r = 0; r < table.getRowCount(); r++) {
                final int row = r;
                assertDoesNotThrow(() -> table.getValueAt(row, 1));
            }
        }
    }

    private static void collectTables(Component component, List<JTable> out) {
        if (component instanceof JTable table) {
            out.add(table);
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectTables(child, out);
            }
        }
    }

    private static DirectAccessPolicy.Rules permissiveRules() {
        return new DirectAccessPolicy.Rules(
                ProjectPolicyLoader.load(null, null, null, List.of()),
                AuthenticatedPrincipal.staticAdmin(),
                true);
    }

    private static Path writeOntology(Path path, String iri, String... classes) throws IOException {
        StringBuilder body = new StringBuilder();
        body.append("""
                <?xml version="1.0"?>
                <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
                         xmlns:owl="http://www.w3.org/2002/07/owl#">
                  <owl:Ontology rdf:about="%s"/>
                """.formatted(iri));
        for (String cls : classes) {
            body.append("  <owl:Class rdf:about=\"").append(iri).append('#').append(cls)
                    .append("\"/>\n");
        }
        body.append("</rdf:RDF>\n");
        Files.writeString(path, body.toString());
        return path;
    }

    private static OWLModelManager modelManagerProxy(
            OWLOntologyManager manager, AtomicReference<OWLOntology> active) {
        org.protege.editor.owl.model.history.HistoryManager history =
                new org.protege.editor.owl.model.history.HistoryManagerImpl(manager);
        InvocationHandler handler = (proxy, method, args) -> switch (method.getName()) {
            case "getHistoryManager" -> history;
            case "getOWLOntologyManager" -> manager;
            case "getOWLDataFactory" -> manager.getOWLDataFactory();
            case "getActiveOntology" -> active.get();
            case "getActiveOntologies" -> active.get() == null
                    ? Set.of()
                    : active.get().getImportsClosure();
            case "getOntologies" -> manager.getOntologies();
            case "getDirtyOntologies" -> Set.of();
            case "setActiveOntology" -> {
                active.set((OWLOntology) args[0]);
                yield null;
            }
            case "removeOntology" -> {
                OWLOntology target = (OWLOntology) args[0];
                if (!manager.contains(target)) {
                    yield false;
                }
                manager.removeOntology(target);
                yield true;
            }
            case "fireEvent", "addListener", "removeListener",
                    "addOntologyChangeListener", "removeOntologyChangeListener" -> null;
            case "toString" -> "MetricsRebindModelManager";
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            default -> throw new UnsupportedOperationException(method.getName());
        };
        return (OWLModelManager) Proxy.newProxyInstance(
                OntologyDocumentMetricsRebindTest.class.getClassLoader(),
                new Class<?>[] {OWLModelManager.class},
                handler);
    }
}
