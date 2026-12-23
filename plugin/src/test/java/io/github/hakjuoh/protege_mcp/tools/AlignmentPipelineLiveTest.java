package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.prefs.Preferences;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class AlignmentPipelineLiveTest {

    private Preferences prefs;
    private boolean savedReadOnly;
    private boolean savedConfirm;

    @BeforeEach
    void pinPrefs() {
        prefs = McpConfig.prefs();
        savedReadOnly = prefs.getBoolean(McpConfig.KEY_READ_ONLY, false);
        savedConfirm = prefs.getBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, false);
        prefs.putBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
    }

    @AfterEach
    void restorePrefs() {
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, savedReadOnly);
        prefs.putBoolean(McpConfig.KEY_CONFIRM_WRITES, savedConfirm);
    }

    @Test
    void livePluginExecutesFullAlignmentPipelineLoopWithoutMutatingActiveOntology(@TempDir Path dir)
            throws Exception {
        Path fixtureSrc = Path.of("..", "evaluation", "fixtures", "alignment_pipeline").toAbsolutePath().normalize();
        if (!Files.isDirectory(fixtureSrc)) {
            fixtureSrc = Path.of("evaluation", "fixtures", "alignment_pipeline").toAbsolutePath().normalize();
        }
        Path project = dir.resolve("alignment_pipeline");
        copyTree(fixtureSrc, project);

        String baseTtl = Files.readString(project.resolve("ontology.ttl"));
        String recordsValid = Files.readString(project.resolve("data/records-valid.ttl"));
        Files.writeString(project.resolve("ontology.ttl"), baseTtl + "\n" + recordsValid);

        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLOntology ont = man.loadOntologyFromOntologyDocument(project.resolve("ontology.ttl").toFile());
        int initialAxiomCount = ont.getAxiomCount();

        org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo hermit =
                (org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo)
                        java.lang.reflect.Proxy.newProxyInstance(
                                AlignmentPipelineLiveTest.class.getClassLoader(),
                                new Class<?>[] {org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo.class},
                                (p, m, a) -> switch (m.getName()) {
                                    case "getReasonerName" -> "HermiT 1.4.3.456";
                                    case "getReasonerId" -> "org.semanticweb.HermiT";
                                    case "getReasonerFactory" -> new ReasonerFactory();
                                    case "toString" -> "HermiT";
                                    case "hashCode" -> System.identityHashCode(p);
                                    case "equals" -> p == a[0];
                                    default -> null;
                                });
        var reasonerMgr = (org.protege.editor.owl.model.inference.OWLReasonerManager)
                java.lang.reflect.Proxy.newProxyInstance(
                        AlignmentPipelineLiveTest.class.getClassLoader(),
                        new Class<?>[] {org.protege.editor.owl.model.inference.OWLReasonerManager.class},
                        (p, m, a) -> switch (m.getName()) {
                            case "getReasonerStatus" ->
                                    org.protege.editor.owl.model.inference.ReasonerStatus.REASONER_NOT_INITIALIZED;
                            case "getCurrentReasonerFactory" -> hermit;
                            case "getCurrentReasonerFactoryId" -> "org.semanticweb.HermiT";
                            case "getCurrentReasonerName" -> "HermiT 1.4.3.456";
                            case "getInstalledReasonerFactories" -> java.util.Set.of(hermit);
                            case "toString" -> "HermitReasonerManager";
                            case "hashCode" -> System.identityHashCode(p);
                            case "equals" -> p == a[0];
                            default -> throw new UnsupportedOperationException(m.getName());
                        });
        org.protege.editor.owl.model.OWLModelManager baseMm = FakeModelManager.over(ont);
        org.protege.editor.owl.model.OWLModelManager mm = (org.protege.editor.owl.model.OWLModelManager)
                java.lang.reflect.Proxy.newProxyInstance(
                        AlignmentPipelineLiveTest.class.getClassLoader(),
                        new Class<?>[] {org.protege.editor.owl.model.OWLModelManager.class},
                        (p, m, a) -> {
                            if ("getOWLReasonerManager".equals(m.getName())) {
                                return reasonerMgr;
                            }
                            try {
                                return m.invoke(baseMm, a);
                            } catch (java.lang.reflect.InvocationTargetException e) {
                                throw e.getCause();
                            }
                        });
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        var resolved = RevisionTools.resolvePolicy(ctx, null).policy();
        assertTrue(resolved.valid(), () -> "Live policy invalid: " + resolved.issues());
        Map<String, SyncToolSpecification> tools = ToolCatalog.buildAll(ctx).stream()
                .collect(Collectors.toMap(s -> s.tool().name(), s -> s));

        // 1. get_entity_context depth=2 + siblings
        CallToolResult ctxRes = tools.get("get_entity_context").callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("get_entity_context", Map.of(
                        "entity", "https://example.org/eval/pipeline#SecondaryComponent",
                        "include_siblings", true,
                        "depth", 2)));
        assertFalse(Boolean.TRUE.equals(ctxRes.isError()), () -> String.valueOf(ctxRes.content()));

        // 2. SSSOM triage + create_term
        CallToolResult preRes = tools.get("preview_mapping_triage").callHandler()
                .apply(ToolTestExchange.localAdmin(), new CallToolRequest("preview_mapping_triage", Map.of()));
        assertFalse(Boolean.TRUE.equals(preRes.isError()), () -> String.valueOf(preRes.content()));
        @SuppressWarnings("unchecked")
        Map<String, Object> pre = (Map<String, Object>) preRes.structuredContent();
        CallToolResult stagedRes = tools.get("stage_mapping_candidates").callHandler()
                .apply(ToolTestExchange.localAdmin(), new CallToolRequest("stage_mapping_candidates", Map.of(
                        "expected_candidate_revision", pre.get("candidate_revision"),
                        "mode", "replace",
                        "source", "matcher_candidates.tsv",
                        "confirm", true)));
        assertFalse(Boolean.TRUE.equals(stagedRes.isError()), () -> String.valueOf(stagedRes.content()));
        @SuppressWarnings("unchecked")
        Map<String, Object> staged = (Map<String, Object>) stagedRes.structuredContent();
        CallToolResult committedRes = tools.get("commit_mapping_triage").callHandler()
                .apply(ToolTestExchange.localAdmin(), new CallToolRequest("commit_mapping_triage", Map.of(
                        "expected_mapping_revision", pre.get("mapping_revision"),
                        "expected_candidate_revision", staged.get("candidate_revision"),
                        "accept_mapping_ids", List.of("ex:cand-secondary"),
                        "reject_mapping_ids", List.of("ex:cand-deprecated"),
                        "confirm", true)));
        assertFalse(Boolean.TRUE.equals(committedRes.isError()), () -> String.valueOf(committedRes.content()));

        CallToolResult mintedRes = tools.get("create_terms").callHandler()
                .apply(ToolTestExchange.localAdmin(), new CallToolRequest("create_terms", Map.of(
                        "terms", List.of(Map.of(
                                "iri", "https://example.org/eval/pipeline#ModularComponent",
                                "label", "Modular Component",
                                "parents", List.of("https://example.org/eval/pipeline#SecondaryComponent"))))));
        assertFalse(Boolean.TRUE.equals(mintedRes.isError()), () -> String.valueOf(mintedRes.content()));
        int afterMintAxioms = ont.getAxiomCount();
        assertTrue(afterMintAxioms > initialAxiomCount);

        // 3. run_project_qc with graph_mode=both and obfuscate=true
        CallToolResult qcRes = tools.get("run_project_qc").callHandler()
                .apply(ToolTestExchange.localAdmin(), new CallToolRequest("run_project_qc", Map.of(
                        "graph_mode", "both",
                        "obfuscate", true)));
        assertFalse(Boolean.TRUE.equals(qcRes.isError()), () -> String.valueOf(qcRes.content()));
        String qcText = String.valueOf(qcRes.structuredContent());
        assertFalse(qcText.contains("LOT-SECRET-9991"));
        assertFalse(qcText.contains("PrivateSiteX"));
        assertFalse(qcText.contains("0.04219"));
        // Conflict suites must not mutate the live ontology
        assertEquals(afterMintAxioms, ont.getAxiomCount());

        // 4. export_grounding_signals
        CallToolResult sigRes = tools.get("export_grounding_signals").callHandler()
                .apply(ToolTestExchange.localAdmin(), new CallToolRequest("export_grounding_signals", Map.of(
                        "dry_run", true)));
        assertFalse(Boolean.TRUE.equals(sigRes.isError()), () -> String.valueOf(sigRes.content()));
        @SuppressWarnings("unchecked")
        Map<String, Object> sigJson = (Map<String, Object>) sigRes.structuredContent();
        assertTrue(((Number) sigJson.get("record_count")).intValue() >= 3);
        String jsonl = (String) sigJson.get("jsonl");
        assertTrue(jsonl.contains("term_minted"));
        assertTrue(jsonl.contains("mapping_triage_accepted"));
        assertTrue(jsonl.contains("mapping_triage_rejected"));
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
