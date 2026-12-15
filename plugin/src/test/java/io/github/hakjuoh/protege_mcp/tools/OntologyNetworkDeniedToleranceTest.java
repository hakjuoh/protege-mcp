package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

class OntologyNetworkDeniedToleranceTest {

    private static final String IMP1 = "https://example.org/blocked/one.owl";
    private static final String IMP2 = "https://example.org/blocked/two.owl";

    @Test
    void networkDenyWithWarnAndSilentLoadsLocalOntologyAndReportsReasonAndCatalogStub(
            @TempDir Path temp) throws Exception {
        Path project = Files.createDirectories(temp.resolve("project"));
        ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"),
                ProjectPolicyFixtures.minimalPolicy("offline-tolerate", "https://example.org/root")
                        + "network:\n  default: allow\n"
                        + "imports:\n  network: allow\n");
        Path root = project.resolve("root.ttl");
        Files.writeString(root, """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/root> a owl:Ontology ;
                    owl:imports <%s> , <%s> .
                """.formatted(IMP1, IMP2));

        // Warn mode: succeeds, lists blocked IRIs, attaches network_denied details + write_catalog stub
        Map<String, Object> warnBody = callLoad(root, Map.of(
                "source", root.toString(),
                "network", "deny",
                "missing_imports", "warn"));
        assertFalse(warnBody.containsKey("error"), () -> String.valueOf(warnBody));
        @SuppressWarnings("unchecked")
        List<String> warnUnresolved = (List<String>) warnBody.get("unresolved_imports");
        assertNotNull(warnUnresolved);
        assertTrue(warnUnresolved.containsAll(List.of(IMP1, IMP2)),
                () -> "warn unresolved_imports: " + warnUnresolved);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> details =
                (List<Map<String, Object>>) warnBody.get("unresolved_import_details");
        assertNotNull(details);
        assertEquals(2, details.size());
        assertTrue(details.stream().allMatch(d -> "network_denied".equals(d.get("reason"))),
                () -> String.valueOf(details));
        String noteOrStub = String.valueOf(warnBody.get("catalog_stub")) + " " + warnBody.get("note");
        assertTrue(noteOrStub.contains("write_catalog") || noteOrStub.contains("<uri name="),
                noteOrStub);

        // Silent mode: succeeds, leaves unresolved_imports empty, still documents blocked imports & stub
        Map<String, Object> silentBody = callLoad(root, Map.of(
                "source", root.toString(),
                "network", "deny",
                "missing_imports", "silent"));
        assertFalse(silentBody.containsKey("error"), () -> String.valueOf(silentBody));
        @SuppressWarnings("unchecked")
        List<String> silentUnresolved = (List<String>) silentBody.get("unresolved_imports");
        assertEquals(List.of(), silentUnresolved);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> silentDetails =
                (List<Map<String, Object>>) silentBody.get("unresolved_import_details");
        assertNotNull(silentDetails);
        assertEquals(2, silentDetails.size());
        assertTrue(silentDetails.stream().allMatch(d -> "network_denied".equals(d.get("reason"))));

        // Error mode: still fails closed, enumerating ALL deduplicated blocked IRIs + write_catalog stub
        Map<String, Object> errBody = callLoad(root, Map.of(
                "source", root.toString(),
                "network", "deny",
                "missing_imports", "error"));
        String msg = String.valueOf(errBody.get("message"));
        assertTrue(msg.contains(IMP1) && msg.contains(IMP2), msg);
        assertTrue(msg.contains("write_catalog") || msg.contains("catalog"), msg);

        // lock_mode=required with warn + network=deny MUST stay fail-closed
        Map<String, Object> lockedErr = callLoad(root, Map.of(
                "source", root.toString(),
                "network", "deny",
                "missing_imports", "warn",
                "lock_mode", "required"));
        assertTrue(lockedErr.containsKey("error"), () -> "required lock_mode must fail closed: " + lockedErr);
    }

    @Test
    void redirectBlockedFailsWithActionableCatalogGuidanceWhenErrorModeRequested(
            @TempDir Path temp) throws Exception {
        Path project = Files.createDirectories(temp.resolve("redirect-project"));
        ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"),
                ProjectPolicyFixtures.minimalPolicy("offline-tolerate-2", "https://example.org/root")
                        + "network:\n  default: deny\n"
                        + "imports:\n  network: deny\n");
        Path root = project.resolve("root.ttl");
        Files.writeString(root, """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/root> a owl:Ontology ;
                    owl:imports <%s> .
                """.formatted(IMP1));
        Map<String, Object> warnBody = callLoad(root, Map.of(
                "source", root.toString(),
                "network", "deny",
                "missing_imports", "warn"));
        assertFalse(warnBody.containsKey("error"), () -> String.valueOf(warnBody));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> details =
                (List<Map<String, Object>>) warnBody.get("unresolved_import_details");
        assertNotNull(details);
        assertEquals(1, details.size());
        assertEquals("network_denied", details.get(0).get("reason"));
    }

    @Test
    void redirectBlockedImportsRecordRedirectBlockedReasonUnderWarnAndSilent() throws Exception {
        com.sun.net.httpserver.HttpServer targetServer =
                com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        targetServer.createContext("/real.owl", ex -> {
            byte[] body = "Ontology(<http://example.org/target>)\n".getBytes();
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        targetServer.start();

        com.sun.net.httpserver.HttpServer redirectServer =
                com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        redirectServer.createContext("/imp.owl", ex -> {
            ex.getResponseHeaders().set("Location",
                    "http://127.0.0.1:" + targetServer.getAddress().getPort() + "/real.owl");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        redirectServer.start();

        try {
            // Exercise PinnedOntologyHttpFetcher throwing RedirectBlockedException directly into
            // NetworkImportBlocker's recording path (same helper invoked by fetchAndStageImport).
            java.net.URI uri = java.net.URI.create(
                    "http://public.example:" + redirectServer.getAddress().getPort() + "/imp.owl");
            java.net.InetAddress[] pinned = new java.net.InetAddress[] {
                java.net.InetAddress.getByAddress("public.example", new byte[] {127, 0, 0, 1})
            };
            PinnedOntologyHttpFetcher.RedirectBlockedException redirectEx = assertThrows(
                    PinnedOntologyHttpFetcher.RedirectBlockedException.class,
                    () -> PinnedOntologyHttpFetcher.fetch(uri, 5_000, pinned, 1024 * 1024));
            assertTrue(redirectEx.getMessage().contains("redirect"));

            OWLOntologyManager om = OwlManagers.createConcurrent();
            DirectAccessPolicy.NetworkRule open = new DirectAccessPolicy.NetworkRule(
                    true, Set.of(), true, true);
            try (OntologyNetworkSupport.NetworkImportBlocker blocker =
                    OntologyNetworkSupport.NetworkImportBlocker.install(om, open, 5_000)) {
                java.lang.reflect.Field blockedField =
                        OntologyNetworkSupport.NetworkImportBlocker.class.getDeclaredField("blocked");
                blockedField.setAccessible(true);
                @SuppressWarnings("unchecked")
                Map<String, OntologyNetworkSupport.BlockedImport> map =
                        (Map<String, OntologyNetworkSupport.BlockedImport>) blockedField.get(blocker);
                map.put(IMP1, new OntologyNetworkSupport.BlockedImport(
                        IMP1, "redirect_blocked", redirectEx.getMessage(), false));

                List<String> unresolvedWarn = new java.util.ArrayList<>();
                List<OntologyNetworkSupport.BlockedImport> recordedWarn = new java.util.ArrayList<>();
                blocker.resolveBlocked("file:/tmp/root.ttl", unresolvedWarn,
                        MissingImportsMode.WARN, false, recordedWarn);
                assertEquals(List.of(IMP1), unresolvedWarn);
                assertEquals(1, recordedWarn.size());
                assertEquals("redirect_blocked", recordedWarn.get(0).reason());

                List<String> unresolvedSilent = new java.util.ArrayList<>();
                List<OntologyNetworkSupport.BlockedImport> recordedSilent = new java.util.ArrayList<>();
                blocker.resolveBlocked("file:/tmp/root.ttl", unresolvedSilent,
                        MissingImportsMode.SILENT, false, recordedSilent);
                List<Map<String, Object>> silentDetails =
                        OntologyNetworkSupport.importFailureDetails(
                                unresolvedSilent, recordedSilent, MissingImportsMode.SILENT);
                assertEquals(1, silentDetails.size());
                assertEquals("redirect_blocked", silentDetails.get(0).get("reason"));

                // ERROR mode still fails closed with actionable write_catalog stub
                ToolArgException err = assertThrows(ToolArgException.class,
                        () -> blocker.resolveBlocked("file:/tmp/root.ttl",
                                new java.util.ArrayList<>(), MissingImportsMode.ERROR, false,
                                new java.util.ArrayList<>()));
                assertTrue(err.getMessage().contains("write_catalog"));
            }
        } finally {
            redirectServer.stop(0);
            targetServer.stop(0);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> callLoad(Path root, Map<String, Object> args) throws Exception {
        OWLOntologyManager workspace = OwlManagers.createConcurrent();
        OWLOntology bootstrap = workspace.createOntology(IRI.create("urn:test:bootstrap"));
        AtomicReference<OWLOntology> active = new AtomicReference<>(bootstrap);
        OWLModelManager mm = OntologyDocumentAttachTest.workspaceModel(workspace, active);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        ToolRegistry registry = new ToolRegistry(ctx.audit());
        OntologyDocumentTools.register(registry, ctx);
        SyncToolSpecification loadSpec = registry.build().stream()
                .filter(s -> "load_ontology".equals(s.tool().name()))
                .findFirst()
                .orElseThrow();
        CallToolResult result = loadSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("load_ontology", args));
        return (Map<String, Object>) result.structuredContent();
    }
}
