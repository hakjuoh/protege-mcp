package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceFingerprints;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Live tool tests for inspect_crate, manage_crate, and validate_crate. */
class CrateToolsTest {

    private static final String ONTOLOGY_IRI = "https://example.org/crate-project";

    @Test
    void manageCrateWorksStandaloneWithoutProjectYamlAndSupportsInspectAndValidate(@TempDir Path temp)
            throws Exception {
        Files.writeString(temp.resolve("workflow.cwl"), "cwlVersion: v1.2\nclass: Workflow\n");
        ToolContext ctx = ctx(temp);

        // Preview first (writes nothing)
        Map<String, Object> manageArgs = Map.of(
                "crate_path", temp.toString(),
                "ro_crate_version", "1.2",
                "main_entity", "workflow.cwl",
                "root_properties", Map.of(
                        "name", "Standalone Workflow Crate",
                        "description", "Created without project.yaml.",
                        "license", "https://spdx.org/licenses/MIT.html"),
                "profiles", List.of(Map.of(
                        "id", "https://w3id.org/workflowhub/workflow-ro-crate/1.0",
                        "name", "Workflow RO-Crate",
                        "version", "1.0")),
                "attach_paths", List.of(Map.of(
                        "path", "workflow.cwl",
                        "types", List.of("File", "ComputationalWorkflow"),
                        "encoding_format", "text/yaml")),
                "bind_ontology_vocabulary", true,
                "project_abox", Map.of("class_iri", ONTOLOGY_IRI + "#Sample"),
                "write", false);
        Map<String, Object> preview = structured(call(ctx, BuiltInTool.MANAGE_CRATE.wireName(), manageArgs));
        assertEquals(true, preview.get("valid"), () -> preview.toString());
        assertEquals(false, preview.get("wrote"));
        assertEquals(1, preview.get("projected_entity_count"));
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")));

        // Persist + archive as BagIt-ZIP
        Map<String, Object> writeArgs = new java.util.LinkedHashMap<>(manageArgs);
        writeArgs.put("write", true);
        writeArgs.put("archive_path", "dist/workflow.bagit.zip");
        writeArgs.put("archive_format", "bagit-zip");
        Map<String, Object> written = structured(call(ctx, BuiltInTool.MANAGE_CRATE.wireName(), writeArgs));
        assertEquals(true, written.get("wrote"), () -> written.toString());
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-metadata.json")));
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-preview.html")));
        assertTrue(Files.isRegularFile(temp.resolve("dist/workflow.bagit.zip")));

        // Inspect directory and BagIt archive
        Map<String, Object> inspected = structured(call(ctx, BuiltInTool.INSPECT_CRATE.wireName(),
                Map.of("crate_path", temp.toString(), "include_graph", true)));
        assertEquals(true, inspected.get("found"));
        assertEquals("directory", inspected.get("source_type"));
        assertEquals(List.of("workflow.cwl"), inspected.get("main_entities"));

        Map<String, Object> zipInspected = structured(call(ctx, BuiltInTool.INSPECT_CRATE.wireName(),
                Map.of("crate_path", temp.resolve("dist/workflow.bagit.zip").toString())));
        assertEquals(true, zipInspected.get("found"));
        assertEquals("bagit_zip", zipInspected.get("source_type"));

        // Validate with ontology term check + offline SHACL
        String shacl = """
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix schema: <http://schema.org/> .
                <#RootShape> a sh:NodeShape ;
                  sh:targetClass schema:Dataset ;
                  sh:property [ sh:path schema:name ; sh:minCount 1 ] .
                """;
        Map<String, Object> validated = structured(call(ctx, BuiltInTool.VALIDATE_CRATE.wireName(),
                Map.of("crate_path", temp.toString(),
                        "check_ontology_terms", true,
                        "shacl_shapes", shacl)));
        assertEquals(true, validated.get("valid"), () -> validated.toString());
    }

    @Test
    void ontologyOverlayReusesFreshSessionQcAndDetectsStaleQc(@TempDir Path temp) throws Exception {
        Path policyPath = writePolicy(temp, true);
        ToolContext ctx = ctx(temp);
        OWLOntology active = ctx.access().compute(mm -> mm.getActiveOntology());
        ProjectPolicy loaded = ProjectPolicyLoader.loadForCrateBootstrap(
                policyPath, temp.resolve("ontology.ttl"), null, null, true);

        // No QC yet -> auto pauses write
        Map<String, Object> paused = structured(call(ctx, BuiltInTool.MANAGE_CRATE.wireName(),
                Map.of("policy_path", policyPath.toString(),
                        "ontology_overlay", Map.of("qc_mode", "auto"),
                        "write", true)));
        assertEquals(false, paused.get("wrote"), () -> paused.toString());
        assertEquals(true, paused.get("qc_decision_required"));
        assertEquals("none", paused.get("qc_source"));

        // Populate fresh session QC -> auto reuses and writes
        String semanticFp = OntologyFingerprints.compute(active).semanticFingerprint();
        String closureFp = WorkspaceFingerprints.closure(active.getImportsClosure());
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("profile", "pass", 0)),
                1, 0, 0, semanticFp, null, loaded.digest(), "HermiT", true);
        ctx.sessionQcCache().put(loaded.projectRoot(), ONTOLOGY_IRI,
                new SessionQcCache.CachedQcRecord(qc, semanticFp, closureFp, loaded.digest(),
                        Instant.now()));

        Map<String, Object> verified = structured(call(ctx, BuiltInTool.MANAGE_CRATE.wireName(),
                Map.of("policy_path", policyPath.toString(),
                        "ontology_overlay", Map.of("qc_mode", "auto"),
                        "write", true)));
        assertEquals(true, verified.get("wrote"), () -> verified.toString());
        assertEquals("verified", verified.get("qc_status"));
        assertEquals("session_cache", verified.get("qc_source"));
        String json = Files.readString(temp.resolve("ro-crate-metadata.json"));
        assertTrue(json.contains("\"pmcp:qcStatus\" : \"verified\""), json);
        assertTrue(json.contains("\"@id\" : \"#qc-action\""), json);

        // Mutate ontology -> cached QC becomes stale and pauses write
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        active.getOWLOntologyManager().addAxiom(active, df.getOWLDeclarationAxiom(
                df.getOWLClass(IRI.create(ONTOLOGY_IRI + "#AddedClass"))));
        Map<String, Object> stale = structured(call(ctx, BuiltInTool.MANAGE_CRATE.wireName(),
                Map.of("policy_path", policyPath.toString(),
                        "ontology_overlay", Map.of("qc_mode", "auto"),
                        "write", true)));
        assertEquals(false, stale.get("wrote"));
        assertEquals(true, stale.get("qc_decision_required"));
        assertEquals("stale_session_cache", stale.get("qc_source"));
    }

    @Test
    void overlayDescriptionAuthoringDoesNotModifyOntologyOrPolicy(@TempDir Path temp) throws Exception {
        Path policy = writePolicy(temp, true);
        byte[] ontologyBefore = Files.readAllBytes(temp.resolve("ontology.ttl"));
        byte[] policyBefore = Files.readAllBytes(policy);
        ToolContext ctx = ctx(temp);

        String authored = "Curated RO-Crate description for the example project.";
        Map<String, Object> out = structured(call(ctx, BuiltInTool.MANAGE_CRATE.wireName(),
                Map.of("policy_path", policy.toString(),
                        "ontology_overlay", Map.of(
                                "qc_mode", "skip",
                                "description", authored),
                        "write", true)));
        assertEquals(true, out.get("wrote"), () -> out.toString());
        assertTrue(Files.readString(temp.resolve("ro-crate-metadata.json")).contains(authored));
        assertEquals(new String(ontologyBefore), Files.readString(temp.resolve("ontology.ttl")));
        assertEquals(new String(policyBefore), Files.readString(policy));
    }

    private Path writePolicy(Path temp, boolean optedIn) throws Exception {
        Files.writeString(temp.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<" + ONTOLOGY_IRI + "> a owl:Ontology ; owl:versionIRI <"
                        + ONTOLOGY_IRI + "/1.0.0> .\n");
        Path policy = temp.resolve("project.yaml");
        Files.writeString(policy, "plugin_version: '>=0.9.0'\n"
                + "project_id: crate-tools-test\n"
                + "root_ontology: " + ONTOLOGY_IRI + "\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  ro_crate: " + optedIn + "\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: ontology.ttl\n"
                + "  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.1}\n"
                + "  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}\n"
                + "validation:\n"
                + "  required_stages: [interoperability, profile]\n"
                + "  fail_on: error\n");
        return policy;
    }

    private ToolContext ctx(Path temp) throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology active = manager.createOntology(new OWLOntologyID(
                IRI.create(ONTOLOGY_IRI), IRI.create(ONTOLOGY_IRI + "/1.0.0")));
        TurtleDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("ex:", ONTOLOGY_IRI + "#");
        manager.setOntologyFormat(active, fmt);
        manager.setOntologyDocumentIRI(active, IRI.create(temp.resolve("ontology.ttl").toUri()));
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLClass sample = df.getOWLClass(IRI.create(ONTOLOGY_IRI + "#Sample"));
        OWLNamedIndividual s1 = df.getOWLNamedIndividual(IRI.create(ONTOLOGY_IRI + "#s1"));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(sample));
        manager.addAxiom(active, df.getOWLClassAssertionAxiom(sample, s1));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), s1.getIRI(), df.getOWLLiteral("Sample 1")));
        return new ToolContext(HeadlessAccess.over(FakeModelManager.over(active)), null);
    }

    private static CallToolResult call(ToolContext ctx, String toolName, Map<String, Object> args) {
        ToolRegistry registry = new ToolRegistry();
        CrateTools.register(registry, ctx);
        for (SyncToolSpecification spec : registry.build()) {
            if (spec.tool().name().equals(toolName)) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(toolName, args));
            }
        }
        throw new AssertionError("no tool named " + toolName);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult result) {
        assertFalse(Boolean.TRUE.equals(result.isError()), () -> "Tool error: " + result);
        Object content = result.structuredContent();
        assertTrue(content instanceof Map, () -> result.toString());
        return (Map<String, Object>) content;
    }
}
