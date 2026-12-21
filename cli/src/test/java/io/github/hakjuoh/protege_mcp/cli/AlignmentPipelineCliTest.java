package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.GateStatus;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.github.hakjuoh.protege_mcp.core.qc.ConflictSuiteService;
import io.github.hakjuoh.protege_mcp.core.qc.EntailmentCacheKeyProvider;
import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.core.qc.HeadlessProjectQcService;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageExecution;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageVerdict;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/**
 * End-to-end offline verification of the alignment_pipeline fixture across CLI and headless
 * services: template compile -> get_entity_context -> SSSOM triage -> dual QC + AES-256-GCM
 * cache + obfuscated reports + conflict suites -> grounding signal export.
 */
class AlignmentPipelineCliTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> CANARIES = List.of(
            "LOT-SECRET-9991", "PrivateSiteX", "0.04219");

    @Test
    void fullOfflineAlignmentPipelineLoop(@TempDir Path dir) throws Exception {
        Path fixtureSrc = Path.of("..", "evaluation", "fixtures", "alignment_pipeline").toAbsolutePath().normalize();
        if (!Files.isDirectory(fixtureSrc)) {
            fixtureSrc = Path.of("evaluation", "fixtures", "alignment_pipeline").toAbsolutePath().normalize();
        }
        Path project = dir.resolve("alignment_pipeline");
        copyTree(fixtureSrc, project);

        String baseTtl = Files.readString(project.resolve("ontology.ttl"));
        String recordsValid = Files.readString(project.resolve("data/records-valid.ttl"));
        Files.writeString(project.resolve("ontology.ttl"), baseTtl + "\n" + recordsValid);

        Path policyPath = project.resolve(".protege-mcp/project.yaml");
        String basePolicyYaml = Files.readString(policyPath);
        String cachedPolicyYaml = basePolicyYaml
                + "  entailment_cache:\n"
                + "    enabled: true\n"
                + "    path: .protege-mcp/cache/entailments\n"
                + "    key_env: TEST_KEY\n";
        Files.writeString(policyPath, cachedPolicyYaml);
        ProjectPolicy initialPolicy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        assertTrue(initialPolicy.valid(), () -> "Policy invalid: " + initialPolicy.issues());

        // 1. CLI template compile
        String compileOut = runCli(0, "template", "compile",
                "--source", project.resolve("templates/entries.tsv").toString(),
                "--project", policyPath.toString(),
                "--dry-run");
        JsonNode compileJson = JSON.readTree(compileOut);
        assertTrue(compileJson.path("operations").size() >= 1
                || compileJson.path("operations").asInt() >= 1, () -> compileOut);

        // 2. Headless get_entity_context (siblings + depth=2) + SSSOM triage
        HeadlessToolService headless = new HeadlessToolService(
                policyPath, new ReasonerFactory(), Clock.systemUTC());
        Map<String, Object> ctx = headless.execute("get_entity_context", Map.of(
                "entity", "https://example.org/eval/pipeline#SecondaryComponent",
                "include_imports", true,
                "include_siblings", true,
                "depth", 2,
                "max_nodes", 64,
                "max_edges", 128),
                HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL, 1_048_576, 1_048_576);
        assertEquals(1, ctx.get("count"));

        Map<String, Object> previewBefore = headless.execute("preview_mapping_triage", Map.of(),
                HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL, 1_048_576, 1_048_576);
        Map<String, Object> staged = headless.execute("stage_mapping_candidates", Map.of(
                "expected_candidate_revision", previewBefore.get("candidate_revision"),
                "mode", "replace",
                "source", "matcher_candidates.tsv",
                "confirm", true),
                HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL, 1_048_576, 1_048_576);
        Map<String, Object> committed = headless.execute("commit_mapping_triage", Map.of(
                "expected_mapping_revision", previewBefore.get("mapping_revision"),
                "expected_candidate_revision", staged.get("candidate_revision"),
                "accept_mapping_ids", List.of("ex:cand-secondary", "ex:cand-item"),
                "reject_mapping_ids", List.of("ex:cand-deprecated"),
                "confirm", true),
                HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL, 1_048_576, 1_048_576);
        String sssomRevision = String.valueOf(committed.get("mapping_revision"));

        // 3. Dual QC (asserted + entailed) with AES-256-GCM cache (cold vs warm) + obfuscated outputs
        ProjectPolicy cachedPolicy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        assertTrue(cachedPolicy.valid(), () -> "Policy invalid: " + cachedPolicy.issues());
        String keyB64 = Base64.getEncoder().encodeToString(new byte[32]);
        EntailmentCacheKeyProvider keyProvider = cfg -> Base64.getDecoder().decode(keyB64);
        HeadlessProjectQcService.Options qcOpts = new HeadlessProjectQcService.Options(
                GraphMode.BOTH, true, keyProvider);
        FilesystemProjectWorkspace ws = new FilesystemProjectWorkspace(policyPath);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        HeadlessProjectQcService.Result cold = HeadlessProjectQcService.run(
                ws, new ReasonerFactory(), 50, today, qcOpts);
        HeadlessProjectQcService.Result warm = HeadlessProjectQcService.run(
                ws, new ReasonerFactory(), 50, today, qcOpts);
        assertNotEquals(GateStatus.FAIL, cold.report().gate());
        assertEquals(cold.report().gate(), warm.report().gate());
        assertEquals(Boolean.FALSE, cold.output().get("cache_hit"));
        assertEquals(Boolean.TRUE, warm.output().get("cache_hit"));

        // Verify CQ-PIPE-01 dual delta (+1 inferred ApprovedEntry)
        Map<String, Object> cqDetails = cold.report().stages().stream()
                .filter(s -> "cqs".equals(s.execution().stage()))
                .findFirst()
                .orElseThrow()
                .execution()
                .details();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> questions = (List<Map<String, Object>>) cqDetails.get("questions");
        Map<String, Object> cq1 = questions.stream()
                .filter(q -> "CQ-PIPE-01".equals(q.get("id"))).findFirst().orElseThrow();
        assertEquals(0, ((Number) cq1.get("asserted_count")).intValue());
        assertEquals(1, ((Number) cq1.get("entailed_count")).intValue());
        assertEquals(1, ((Number) cq1.get("inferred_delta")).intValue());

        Files.writeString(policyPath, basePolicyYaml);
        for (String fmt : List.of("json", "junit", "sarif")) {
            String rendered = runCli(0, "validate",
                    "--project", policyPath.toString(),
                    "--graph-mode", "both",
                    "--obfuscate",
                    "--format", fmt);
            for (String canary : CANARIES) {
                assertFalse(rendered.contains(canary),
                        "Obfuscated " + fmt + " leaked canary " + canary);
            }
            if ("json".equals(fmt)) {
                assertTrue(rendered.contains("CQ-PIPE-01"), fmt + " lost CQ-PIPE-01 ID");
            }
        }

        // Positive control for --obfuscate across JSON, JUnit, and SARIF: point SHACL at a malformed
        // private canary path so unobfuscated reports demonstrably contain the canary in all three
        // formats, and verify --obfuscate strips it from all three.
        Path secretDir = project.resolve("private-secret-dir");
        Files.createDirectories(secretDir);
        Files.writeString(secretDir.resolve("lot9991.ttl"), "<<< broken shacl >>>");
        Files.writeString(policyPath, basePolicyYaml.replace(
                "shacl/entry-shapes.ttl", "private-secret-dir/lot9991.ttl"));
        for (String fmt : List.of("json", "junit", "sarif")) {
            String unobfuscated = runCli(3, "validate",
                    "--project", policyPath.toString(),
                    "--graph-mode", "both",
                    "--format", fmt);
            assertTrue(unobfuscated.contains("private-secret-dir") && unobfuscated.contains("lot9991.ttl"),
                    "Positive control failed: unobfuscated " + fmt + " did not contain canary path");
            String obfuscated = runCli(3, "validate",
                    "--project", policyPath.toString(),
                    "--graph-mode", "both",
                    "--obfuscate",
                    "--format", fmt);
            assertFalse(obfuscated.contains("private-secret-dir"),
                    "Obfuscated " + fmt + " leaked private-secret-dir");
            assertFalse(obfuscated.contains("lot9991.ttl"),
                    "Obfuscated " + fmt + " leaked lot9991.ttl");
        }
        Files.writeString(policyPath, basePolicyYaml);

        // Verify negative conflict suite rejects clean data (anti-silent-pass)
        Files.writeString(policyPath, basePolicyYaml.replace(
                "data/conflict-disjoint.ttl", "data/records-valid.ttl"));
        ProjectPolicy badConflictPolicy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        assertTrue(badConflictPolicy.valid(), () -> "Policy invalid: " + badConflictPolicy.issues());
        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLOntology baseOnt = man.loadOntologyFromOntologyDocument(project.resolve("ontology.ttl").toFile());
        QcStageExecution cleanOutcome = ConflictSuiteService.evaluate(
                badConflictPolicy, baseOnt.getImportsClosure(), new ReasonerFactory(),
                Map.of("conflict_suites", List.of(project.resolve("data/records-valid.ttl"),
                        project.resolve("data/conflict-shacl.ttl"),
                        project.resolve("data/conflict-provisional.ttl")),
                        "shacl", List.of(project.resolve("shacl/entry-shapes.ttl"))),
                30_000L, 50);
        assertEquals(QcStageVerdict.FAIL, cleanOutcome.verdict(), () -> String.valueOf(cleanOutcome));
        Files.writeString(policyPath, basePolicyYaml);

        // 4. CLI export-grounding-signals (deterministic + redacted + revision-bound)
        String signals1 = runCli(0, "export-grounding-signals",
                "--project", policyPath.toString(), "--format", "jsonl");
        String signals2 = runCli(0, "export-grounding-signals",
                "--project", policyPath.toString(), "--format", "jsonl");
        assertEquals(signals1, signals2);
        assertTrue(signals1.contains(sssomRevision));
        assertTrue(signals1.contains("mapping_triage_accepted"));
        assertTrue(signals1.contains("mapping_triage_rejected"));
        for (String canary : CANARIES) {
            assertFalse(signals1.contains(canary), "Signals leaked canary " + canary);
        }
    }

    private static String runCli(int expectedExit, String... argv) {
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        int code = Main.run(argv, new ByteArrayInputStream(new byte[0]),
                new PrintStream(outBytes, true, StandardCharsets.UTF_8),
                new PrintStream(errBytes, true, StandardCharsets.UTF_8));
        String stdout = outBytes.toString(StandardCharsets.UTF_8);
        String stderr = errBytes.toString(StandardCharsets.UTF_8);
        assertEquals(expectedExit, code,
                () -> "CLI failed for " + String.join(" ", argv) + "\nstdout:\n" + stdout + "\nstderr:\n" + stderr);
        return stdout;
    }

    private static void copyTree(Path src, Path dst) throws Exception {
        try (Stream<Path> walk = Files.walk(src)) {
            for (Path p : walk.toList()) {
                Path rel = src.relativize(p);
                Path target = dst.resolve(rel);
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target);
                }
            }
        }
    }
}
