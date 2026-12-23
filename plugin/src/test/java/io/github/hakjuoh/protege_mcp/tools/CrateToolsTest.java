package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;

/** Opt-in refusal, unloaded-policy refusal, and preview/write paths (catches S1/S3). */
class CrateToolsTest {

    private static final String ONTOLOGY_IRI = "https://example.org/crate-project";

    @Test
    void previewIsValidAndWritesNothing(@TempDir Path temp) throws Exception {
        Path policy = writePolicy(temp, true);
        ToolContext ctx = ctx(temp);
        CallToolResult result = call(ctx, Map.of("policy_path", policy.toString()));
        Map<String, Object> out = structured(result);
        assertEquals(true, out.get("valid"), () -> out.toString());
        assertEquals(false, out.get("wrote"));
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")));
    }

    @Test
    void writeStoresRootArtifactDigest(@TempDir Path temp) throws Exception {
        Path policy = writePolicy(temp, true);
        CallToolResult result = call(ctx(temp), Map.of("policy_path", policy.toString(),
                "write", true));
        Map<String, Object> out = structured(result);
        assertEquals(true, out.get("wrote"), () -> out.toString());
        String json = Files.readString(temp.resolve("ro-crate-metadata.json"));
        // The EDT-captured snapshot path still resolves the root artifact digest from
        // disk, so the stored File entity carries contentSize + wfrun#sha256.
        assertTrue(json.contains("\"contentSize\""), json);
        assertTrue(json.contains("https://w3id.org/ro/terms/workflow-run#sha256"), json);
    }

    @Test
    void writePersistsUnderProjectRoot(@TempDir Path temp) throws Exception {
        Path policy = writePolicy(temp, true);
        ToolContext ctx = ctx(temp);
        CallToolResult result = call(ctx, Map.of("policy_path", policy.toString(), "write", true));
        Map<String, Object> out = structured(result);
        assertEquals(true, out.get("wrote"), () -> out.toString());
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-metadata.json")));
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-preview.html")));
    }

    @Test
    void unoptedInPolicyIsRefused(@TempDir Path temp) throws Exception {
        Path policy = writePolicy(temp, false);
        CallToolResult result = call(ctx(temp), Map.of("policy_path", policy.toString()));
        assertTrue(result.isError(), () -> result.toString());
        assertTrue(String.valueOf(result).contains("not opted in"), () -> result.toString());
    }

    @Test
    void unloadedPolicyIsRefused(@TempDir Path temp) throws Exception {
        // No policy file anywhere above the document: discovery finds nothing.
        ToolContext ctx = ctx(temp);
        CallToolResult result = call(ctx, Map.of());
        assertTrue(result.isError(), () -> result.toString());
        assertTrue(String.valueOf(result).contains("loaded project policy"), () -> result.toString());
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
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/project-v1/\n"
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
        manager.setOntologyFormat(active, new TurtleDocumentFormat());
        manager.setOntologyDocumentIRI(active, IRI.create(temp.resolve("ontology.ttl").toUri()));
        OWLDataFactory df = manager.getOWLDataFactory();
        manager.addAxiom(active, df.getOWLDeclarationAxiom(
                df.getOWLClass(IRI.create(ONTOLOGY_IRI + "#Thing"))));
        return new ToolContext(HeadlessAccess.over(FakeModelManager.over(active)), null);
    }

    private static CallToolResult call(ToolContext ctx, Map<String, Object> args) {
        ToolRegistry registry = new ToolRegistry();
        CrateTools.register(registry, ctx);
        for (SyncToolSpecification spec : registry.build()) {
            if (spec.tool().name().equals("generate_project_crate")) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest("generate_project_crate", args));
            }
        }
        throw new AssertionError("no tool named generate_project_crate");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult result) {
        Object content = result.structuredContent();
        assertTrue(content instanceof Map, () -> result.toString());
        return (Map<String, Object>) content;
    }
}
