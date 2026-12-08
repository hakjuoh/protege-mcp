package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class WorkspaceAuditConcurrencyTest {

    private static final String ONT = "https://example.org/audit-concurrency";

    @Test
    void parallelSparqlReadsNeverFailWithAuditFailedBeforeExecution(@TempDir Path temp)
            throws Exception {
        String previousHome = System.getProperty("user.home");
        Path fakeHome = Files.createDirectories(temp.toRealPath().resolve("home"));
        System.setProperty("user.home", fakeHome.toString());
        try {
            Path realProject = Files.createDirectories(temp.toRealPath().resolve("project"));
            ProjectPolicyFixtures.writePolicy(realProject.resolve(".protege-mcp/project.yaml"),
                    ProjectPolicyFixtures.minimalPolicy("audit-concurrency", ONT)
                            + "validation:\n  required_stages: [structural]\n");
            Path ontologyFile = realProject.resolve("ontology.ttl");
            Files.writeString(ontologyFile,
                    "<" + ONT + "> a <http://www.w3.org/2002/07/owl#Ontology> .\n");

            Path aliasParent = temp.resolve("alias");
            Files.createSymbolicLink(aliasParent, realProject);

            OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
            OWLDataFactory df = manager.getOWLDataFactory();
            OWLOntology ont = manager.createOntology(IRI.create(ONT));
            manager.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(ONT + "#Item"))));
            manager.setOntologyDocumentIRI(ont, IRI.create(ontologyFile.toUri()));

            OWLOntologyManager aliasMgr = OWLManager.createOWLOntologyManager();
            OWLOntology aliasOnt = aliasMgr.createOntology(IRI.create(ONT));
            aliasMgr.setOntologyDocumentIRI(aliasOnt,
                    IRI.create(aliasParent.resolve("ontology.ttl").toUri()));

            OntologyAccess realAccess = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ont));
            ToolContext realCtx = new ToolContext(realAccess, new McpServerController(realAccess));
            OntologyAccess aliasAccess = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(aliasOnt));
            ToolContext aliasCtx = new ToolContext(aliasAccess, new McpServerController(aliasAccess));

            SyncToolSpecification realSparql = sparqlTool(realCtx);
            SyncToolSpecification aliasSparql = sparqlTool(aliasCtx);

            int threads = 16;
            int perThread = 20;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<List<CallToolResult>>> futures = new ArrayList<>();
            try {
                for (int t = 0; t < threads; t++) {
                    SyncToolSpecification spec = (t % 2 == 0) ? realSparql : aliasSparql;
                    futures.add(pool.submit(() -> {
                        List<CallToolResult> out = new ArrayList<>();
                        ready.countDown();
                        start.await();
                        for (int i = 0; i < perThread; i++) {
                            out.add(spec.callHandler().apply(ToolTestExchange.localAdmin(),
                                    new CallToolRequest("sparql_query", Map.of(
                                            "query", "SELECT ?c WHERE { ?c a <http://www.w3.org/2002/07/owl#Class> }",
                                            "include_inferred", false))));
                        }
                        return out;
                    }));
                }
                ready.await();
                start.countDown();
                for (Future<List<CallToolResult>> f : futures) {
                    for (CallToolResult res : f.get()) {
                        assertFalse(Boolean.TRUE.equals(res.isError()),
                                () -> "concurrent read hit audit error: " + res.structuredContent());
                    }
                }
            } finally {
                pool.shutdownNow();
            }

            WorkspaceAudit.ExportResult exported = realCtx.audit().export(null);
            // begin (ATTEMPTED) + complete (SUCCEEDED) = 2 events per call; both real and alias
            // paths share the same canonical project root so every event lands in the merged stream.
            assertEquals(threads * perThread * 2, exported.eventCount(),
                    "every parallel query attempt + completion must be audited cleanly");
        } finally {
            System.setProperty("user.home", previousHome);
        }
    }

    @Test
    void genuineSymlinkAuditDirectoryStillFailsClosed(@TempDir Path temp) throws Exception {
        String previousHome = System.getProperty("user.home");
        Path fakeHome = Files.createDirectories(temp.resolve("home"));
        Files.createDirectories(fakeHome.resolve(".protege-mcp"));
        Path decoy = Files.createDirectories(temp.resolve("decoy"));
        Files.createSymbolicLink(fakeHome.resolve(".protege-mcp/audit"), decoy);
        System.setProperty("user.home", fakeHome.toString());
        try {
            Path project = Files.createDirectories(temp.resolve("symlink-fail"));
            ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"),
                    ProjectPolicyFixtures.minimalPolicy("symlink-fail", ONT)
                            + "validation:\n  required_stages: [structural]\n");
            Path ontFile = project.resolve("ontology.ttl");
            Files.writeString(ontFile,
                    "<" + ONT + "> a <http://www.w3.org/2002/07/owl#Ontology> .\n");

            OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
            OWLOntology ont = manager.createOntology(IRI.create(ONT));
            manager.setOntologyDocumentIRI(ont, IRI.create(ontFile.toUri()));
            OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ont));
            ToolContext ctx = new ToolContext(access, new McpServerController(access));
            SyncToolSpecification sparql = sparqlTool(ctx);

            CallToolResult res = sparql.callHandler().apply(ToolTestExchange.localAdmin(),
                    new CallToolRequest("sparql_query", Map.of(
                            "query", "SELECT ?s WHERE { ?s ?p ?o }",
                            "include_inferred", false)));
            assertEquals(Boolean.TRUE, res.isError());
            @SuppressWarnings("unchecked")
            Map<String, Object> body = (Map<String, Object>) res.structuredContent();
            assertNotNull(body);
            assertEquals("audit_failed_before_execution", body.get("code"));
            assertEquals(true, body.get("retryable"));
            assertThrows(RuntimeException.class, () -> ctx.audit().export(null));
        } finally {
            System.setProperty("user.home", previousHome);
        }
    }

    private static SyncToolSpecification sparqlTool(ToolContext ctx) {
        ToolRegistry registry = new ToolRegistry(ctx.audit());
        SparqlTools.register(registry, ctx);
        return registry.build().stream()
                .filter(s -> "sparql_query".equals(s.tool().name()))
                .findFirst()
                .orElseThrow();
    }
}
