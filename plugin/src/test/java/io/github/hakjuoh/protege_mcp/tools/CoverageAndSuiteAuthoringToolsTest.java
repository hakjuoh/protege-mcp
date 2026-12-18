package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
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

class CoverageAndSuiteAuthoringToolsTest {

    private static final String NS = "https://example.org/cov-tools#";

    @TempDir
    Path tempDir;

    @Test
    @SuppressWarnings("unchecked")
    void analyzeCqCoverageAndScaffoldAboxFixturePassSchemaValidation() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/cov-tools"));

        OWLClass widget = df.getOWLClass(IRI.create(NS + "Widget"));
        OWLClass gadget = df.getOWLClass(IRI.create(NS + "Gadget"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(widget));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(gadget));
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(widget, gadget));

        Path ontFile = tempDir.resolve("ontology.owl");
        mgr.saveOntology(ont, IRI.create(ontFile.toUri()));

        OWLModelManager mm = FakeModelManager.withNoReasonerSelected(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        List<SyncToolSpecification> specs = ToolCatalog.buildAll(ctx);

        SyncToolSpecification covSpec = tool(specs, "analyze_cq_coverage");
        CallToolResult covRes = covSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("analyze_cq_coverage", Map.of()));
        assertFalse(Boolean.TRUE.equals(covRes.isError()), () -> String.valueOf(covRes.structuredContent()));
        Map<String, Object> covBody = (Map<String, Object>) covRes.structuredContent();
        assertEquals(true, covBody.get("review_required"));
        Map<String, Object> summary = (Map<String, Object>) covBody.get("summary");
        assertEquals(2, summary.get("total_classes"));

        SyncToolSpecification scaffoldSpec = tool(specs, "scaffold_abox_fixture");
        CallToolResult scaffoldRes = scaffoldSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("scaffold_abox_fixture", Map.of(
                        "imports_active", false,
                        "dry_run", true,
                        "individuals", List.of(Map.of(
                                "id", "w1",
                                "types", List.of("Widget"),
                                "label", "Widget One")))));
        assertFalse(Boolean.TRUE.equals(scaffoldRes.isError()), () -> String.valueOf(scaffoldRes.structuredContent()));
        Map<String, Object> scBody = (Map<String, Object>) scaffoldRes.structuredContent();
        assertEquals(1, scBody.get("individual_count"));
        assertEquals(false, scBody.get("written"));
        assertTrue(String.valueOf(scBody.get("serialized_preview")).contains("Widget"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void addTestSuiteAndAddConflictSuiteValidateAndPatchProjectPolicy() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/suite-tools"));

        OWLClass widget = df.getOWLClass(IRI.create(NS + "Widget"));
        OWLClass gadget = df.getOWLClass(IRI.create(NS + "Gadget"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(widget));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(gadget));
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(widget, gadget));

        Path projectRoot = tempDir.toRealPath();
        Path ontFile = projectRoot.resolve("ontology.owl");
        mgr.saveOntology(ont, IRI.create(ontFile.toUri()));

        Path fixturesDir = projectRoot.resolve("fixtures");
        Files.createDirectories(fixturesDir);
        Path posFile = fixturesDir.resolve("pos.ttl");
        Files.writeString(posFile, "@prefix ex: <" + NS + "> .\nex:w1 a ex:Widget .\n");
        Path negFile = fixturesDir.resolve("neg.ttl");
        Files.writeString(negFile, "@prefix ex: <" + NS + "> .\nex:bad a ex:Widget , ex:Gadget .\n");

        Path policyDir = projectRoot.resolve(".protege-mcp");
        Files.createDirectories(policyDir);
        Path policyFile = policyDir.resolve("project.yaml");
        String policyYaml = "plugin_version: '>=0.9.0'\n"
                + "project_id: suite-tools-test\n"
                + "root_ontology: https://example.org/suite-tools\n"
                + "reasoning:\n"
                + "  reasoner: HermiT\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.owl", "ro-crate-1.1")
                + "# Preserve this comment\n";
        ProjectPolicyFixtures.writePolicy(policyFile, policyYaml);

        OWLModelManager mm = FolAbductionAndBridgeToolsTest.withHermit(ont);
        mm.getOWLOntologyManager().setOntologyDocumentIRI(ont, IRI.create(ontFile.toUri()));
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access), summary -> true);
        List<SyncToolSpecification> specs = ToolCatalog.buildAll(ctx);

        SyncToolSpecification addTestSpec = tool(specs, "add_test_suite");
        CallToolResult testRes = addTestSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("add_test_suite", Map.of(
                        "id", "positive-widget",
                        "data_paths", List.of("fixtures/pos.ttl"),
                        "policy_path", policyFile.toString(),
                        "dry_run", false,
                        "confirm", true)));
        assertFalse(Boolean.TRUE.equals(testRes.isError()), () -> String.valueOf(testRes.structuredContent()));
        Map<String, Object> testBody = (Map<String, Object>) testRes.structuredContent();
        assertEquals(true, testBody.get("written"));
        assertEquals(true, testBody.get("verification_passed"));

        SyncToolSpecification addConflictSpec = tool(specs, "add_conflict_suite");
        CallToolResult conflictRes = addConflictSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("add_conflict_suite", Map.of(
                        "id", "negative-disjoint",
                        "path", "fixtures/neg.ttl",
                        "expected_failure", "inconsistent",
                        "policy_path", policyFile.toString(),
                        "dry_run", false,
                        "confirm", true)));
        assertFalse(Boolean.TRUE.equals(conflictRes.isError()),
                () -> String.valueOf(conflictRes.structuredContent()));
        Map<String, Object> conflictBody = (Map<String, Object>) conflictRes.structuredContent();
        assertEquals(true, conflictBody.get("written"));
        assertEquals(true, conflictBody.get("verification_passed"));

        String updatedYaml = Files.readString(policyFile);
        assertTrue(updatedYaml.contains("# Preserve this comment"));
        assertTrue(updatedYaml.contains("positive-widget"));
        assertTrue(updatedYaml.contains("negative-disjoint"));
    }

    @Test
    void concurrentSuiteRegistrationsKeepEverySuite() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/suite-tools"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create(NS + "Widget"))));
        Path projectRoot = tempDir.toRealPath();
        Path ontFile = projectRoot.resolve("ontology.owl");
        mgr.saveOntology(ont, IRI.create(ontFile.toUri()));
        Path fixturesDir = projectRoot.resolve("fixtures");
        Files.createDirectories(fixturesDir);
        Files.writeString(fixturesDir.resolve("pos.ttl"),
                "@prefix ex: <" + NS + "> .\nex:w1 a ex:Widget .\n");
        Path policyDir = projectRoot.resolve(".protege-mcp");
        Files.createDirectories(policyDir);
        Path policyFile = policyDir.resolve("project.yaml");
        ProjectPolicyFixtures.writePolicy(policyFile, "plugin_version: '>=0.9.0'\n"
                + "project_id: suite-concurrency-test\n"
                + "root_ontology: https://example.org/suite-tools\n"
                + "reasoning:\n"
                + "  reasoner: HermiT\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.owl", "ro-crate-1.1"));
        OWLModelManager mm = FolAbductionAndBridgeToolsTest.withHermit(ont);
        mm.getOWLOntologyManager().setOntologyDocumentIRI(ont, IRI.create(ontFile.toUri()));
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access), summary -> true);
        SyncToolSpecification add = tool(ToolCatalog.buildAll(ctx), "add_test_suite");

        int n = 4;
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(n);
        List<java.util.concurrent.Future<CallToolResult>> results = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            String id = "suite-" + i;
            results.add(pool.submit(() -> {
                start.await();
                CallToolResult last = null;
                for (int attempt = 0; attempt < 50; attempt++) {
                    last = add.callHandler().apply(ToolTestExchange.localAdmin(),
                            new CallToolRequest("add_test_suite", Map.of(
                                    "id", id,
                                    "data_paths", List.of("fixtures/pos.ttl"),
                                    "policy_path", policyFile.toString(),
                                    "verify", false,
                                    "dry_run", false,
                                    "confirm", true)));
                    // Reading the policy while a sibling call is mid-write is refused explicitly with
                    // nothing changed (effects_prevented); retry that, never a silent drop.
                    if (!String.valueOf(last.structuredContent()).contains("policy_changed_during_validation")) {
                        break;
                    }
                    Thread.sleep(20);
                }
                return last;
            }));
        }
        start.countDown();
        for (var f : results) {
            CallToolResult r = f.get(120, java.util.concurrent.TimeUnit.SECONDS);
            assertFalse(Boolean.TRUE.equals(r.isError()), () -> String.valueOf(r.structuredContent()));
        }
        pool.shutdownNow();

        String yaml = Files.readString(policyFile);
        for (int i = 0; i < n; i++) {
            assertTrue(yaml.contains("suite-" + i), "suite-" + i + " was dropped:\n" + yaml);
        }
    }

    private static SyncToolSpecification tool(List<SyncToolSpecification> specs, String name) {
        return specs.stream()
                .filter(s -> s.tool().name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing tool: " + name));
    }
}
