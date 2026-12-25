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
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.contracts.OntologyFingerprints;
import io.github.hakjuoh.protege_mcp.core.crate.SessionQcCache;
import io.github.hakjuoh.protege_mcp.core.workspace.WorkspaceFingerprints;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Opt-in refusal, unloaded-policy refusal, description separation, and session QC lifecycle. */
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
        assertEquals("not_run", out.get("qc_status"));
        assertEquals(true, out.get("qc_decision_required"));
        assertEquals(true, out.get("review_required"));
        assertEquals(List.of("run", "skip"), out.get("available_qc_modes"));
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")));
    }

    @Test
    void autoModePausesWriteWhenNoSessionQcExists(@TempDir Path temp) throws Exception {
        Path policy = writePolicy(temp, true);
        CallToolResult result = call(ctx(temp), Map.of("policy_path", policy.toString(),
                "write", true));
        Map<String, Object> out = structured(result);
        assertEquals(false, out.get("wrote"), () -> out.toString());
        assertEquals(true, out.get("qc_decision_required"));
        assertEquals("none", out.get("qc_source"));
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")));
    }

    @Test
    void autoModeReusesFreshSessionQcWithoutRerunning(@TempDir Path temp) throws Exception {
        Path policyPath = writePolicy(temp, true);
        ToolContext ctx = ctx(temp);
        OWLOntology active = ctx.access().compute(mm -> mm.getActiveOntology());
        ProjectPolicy loaded = ProjectPolicyLoader.loadForCrateBootstrap(
                policyPath, temp.resolve("ontology.ttl"), null, null, true);
        String semanticFp = OntologyFingerprints.compute(active).semanticFingerprint();
        String closureFp = WorkspaceFingerprints.closure(active.getImportsClosure());
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("profile", "pass", 0)),
                1, 0, 0, semanticFp, null, loaded.digest(), "HermiT", true);
        ctx.sessionQcCache().put(loaded.projectRoot(), ONTOLOGY_IRI,
                new SessionQcCache.CachedQcRecord(qc, semanticFp, closureFp, loaded.digest(),
                        Instant.now()));

        CallToolResult result = call(ctx, Map.of("policy_path", policyPath.toString(),
                "write", true));
        Map<String, Object> out = structured(result);
        assertEquals(true, out.get("wrote"), () -> out.toString());
        assertEquals("verified", out.get("qc_status"));
        assertEquals("session_cache", out.get("qc_source"));
        assertEquals(false, out.get("qc_decision_required"));
        String json = Files.readString(temp.resolve("ro-crate-metadata.json"));
        assertTrue(json.contains("\"pmcp:qcStatus\" : \"verified\""), json);
        assertTrue(json.contains("\"@id\" : \"#qc-action\""), json);
        assertTrue(json.contains("\"@type\" : \"AssessAction\""), json);
    }

    @Test
    void autoModeDetectsStaleSessionQcAfterOntologyChange(@TempDir Path temp) throws Exception {
        Path policyPath = writePolicy(temp, true);
        ToolContext ctx = ctx(temp);
        OWLOntology active = ctx.access().compute(mm -> mm.getActiveOntology());
        ProjectPolicy loaded = ProjectPolicyLoader.loadForCrateBootstrap(
                policyPath, temp.resolve("ontology.ttl"), null, null, true);
        String oldSemanticFp = OntologyFingerprints.compute(active).semanticFingerprint();
        String oldClosureFp = WorkspaceFingerprints.closure(active.getImportsClosure());
        OntologySnapshot.QcEvidence qc = new OntologySnapshot.QcEvidence("pass",
                List.of(new OntologySnapshot.QcEvidence.StageEvidence("profile", "pass", 0)),
                1, 0, 0, oldSemanticFp, null, loaded.digest(), "HermiT", true);
        ctx.sessionQcCache().put(loaded.projectRoot(), ONTOLOGY_IRI,
                new SessionQcCache.CachedQcRecord(qc, oldSemanticFp, oldClosureFp,
                        loaded.digest(), Instant.now()));

        // Mutate the ontology so the cached QC record becomes stale.
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        active.getOWLOntologyManager().addAxiom(active, df.getOWLDeclarationAxiom(
                df.getOWLClass(IRI.create(ONTOLOGY_IRI + "#AddedClass"))));

        CallToolResult result = call(ctx, Map.of("policy_path", policyPath.toString(),
                "write", true));
        Map<String, Object> out = structured(result);
        assertEquals(false, out.get("wrote"), () -> out.toString());
        assertEquals(true, out.get("qc_decision_required"));
        assertEquals("stale_session_cache", out.get("qc_source"));
        @SuppressWarnings("unchecked")
        Map<String, Object> cacheState = (Map<String, Object>) out.get("qc_cache_state");
        assertEquals("stale", cacheState.get("status"));
        assertTrue(String.valueOf(cacheState.get("stale_reasons"))
                .contains("semantic_fingerprint_changed"), () -> cacheState.toString());
    }

    @Test
    void writeStoresRootArtifactDigestWithSkipMode(@TempDir Path temp) throws Exception {
        Path policy = writePolicy(temp, true);
        CallToolResult result = call(ctx(temp), Map.of("policy_path", policy.toString(),
                "qc_mode", "skip", "write", true));
        Map<String, Object> out = structured(result);
        assertEquals(true, out.get("wrote"), () -> out.toString());
        assertEquals("not_run", out.get("qc_status"));
        assertEquals("skipped", out.get("qc_source"));
        String json = Files.readString(temp.resolve("ro-crate-metadata.json"));
        assertTrue(json.contains("\"contentSize\""), json);
        assertTrue(json.contains("\"wfrun:sha256\""), json);
        assertTrue(json.contains("\"pmcp:qcStatus\" : \"not_run\""), json);
    }

    @Test
    void writePersistsUnderProjectRootWithSkipMode(@TempDir Path temp) throws Exception {
        Path policy = writePolicy(temp, true);
        ToolContext ctx = ctx(temp);
        CallToolResult result = call(ctx, Map.of("policy_path", policy.toString(),
                "qc_mode", "skip", "write", true));
        Map<String, Object> out = structured(result);
        assertEquals(true, out.get("wrote"), () -> out.toString());
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-metadata.json")));
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-preview.html")));
    }

    @Test
    void descriptionAuthoringDoesNotModifyOntologyOrPolicyAndPreservesOnRefresh(@TempDir Path temp)
            throws Exception {
        Path policy = writePolicy(temp, true);
        byte[] ontologyBefore = Files.readAllBytes(temp.resolve("ontology.ttl"));
        byte[] policyBefore = Files.readAllBytes(policy);
        ToolContext ctx = ctx(temp);

        String authored = "Curated RO-Crate description for the example project.";
        CallToolResult first = call(ctx, Map.of("policy_path", policy.toString(),
                "description", authored, "qc_mode", "skip", "write", true));
        Map<String, Object> firstOut = structured(first);
        assertEquals(true, firstOut.get("wrote"), () -> firstOut.toString());
        assertTrue(Files.readString(temp.resolve("ro-crate-metadata.json")).contains(authored));
        // Role separation: neither ontology.ttl nor project.yaml may be touched.
        assertEquals(new String(ontologyBefore), Files.readString(temp.resolve("ontology.ttl")));
        assertEquals(new String(policyBefore), Files.readString(policy));

        // Refreshing without re-passing description must preserve the authored RO-Crate description
        // and report drift=clean.
        CallToolResult second = call(ctx, Map.of("policy_path", policy.toString(),
                "qc_mode", "skip", "write", false));
        Map<String, Object> secondOut = structured(second);
        @SuppressWarnings("unchecked")
        Map<String, Object> drift = (Map<String, Object>) secondOut.get("drift");
        assertEquals("clean", drift.get("status"), () -> drift.toString());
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
