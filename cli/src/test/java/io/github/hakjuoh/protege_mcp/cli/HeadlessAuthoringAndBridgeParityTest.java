package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolCatalog;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * End-to-end headless parity tests for suite/coverage authoring ({@code analyze_cq_coverage},
 * {@code scaffold_abox_fixture}, {@code add_test_suite}, {@code add_conflict_suite}) and
 * FOL/abduction/bridge tools ({@code validate_fol_alignment}, {@code diagnose_missing_inference},
 * {@code simulate_framework_merge}, {@code preview_bridge_module}, {@code compile_bridge_module}).
 */
class HeadlessAuthoringAndBridgeParityTest {

    private static final List<String> PARITY_TOOLS = List.of(
            "analyze_cq_coverage",
            "scaffold_abox_fixture",
            "add_test_suite",
            "add_conflict_suite",
            "validate_fol_alignment",
            "diagnose_missing_inference",
            "simulate_framework_merge",
            "preview_bridge_module",
            "compile_bridge_module");

    @Test
    void allNineToolsAreRegisteredAndFilteredByCapabilitiesAndProfiles(@TempDir Path dir)
            throws Exception {
        Path policy = writeProject(dir);
        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.systemUTC());

        // Full profile includes all 9 and none appear in unavailableLiveToolNames()
        Set<String> supported = HeadlessToolCatalog.supportedNames();
        List<String> unavailable = HeadlessToolCatalog.unavailableLiveToolNames();
        for (String name : PARITY_TOOLS) {
            assertTrue(supported.contains(name), "expected headless support for " + name);
            assertFalse(unavailable.contains(name), "must not be listed unavailable: " + name);
        }

        // read-only profile includes read tools and excludes writers
        var readOnlySpecs = HeadlessToolRegistry.build(
                service, HeadlessToolService.DEFAULT_CAPABILITIES,
                ToolProfile.READ_ONLY, 1_048_576, 8_388_608);
        Set<String> readOnlyNames = readOnlySpecs.stream()
                .map(s -> s.tool().name()).collect(java.util.stream.Collectors.toSet());
        assertTrue(readOnlyNames.contains("analyze_cq_coverage"));
        assertTrue(readOnlyNames.contains("validate_fol_alignment"));
        assertTrue(readOnlyNames.contains("diagnose_missing_inference"));
        assertTrue(readOnlyNames.contains("simulate_framework_merge"));
        assertTrue(readOnlyNames.contains("preview_bridge_module"));
        assertFalse(readOnlyNames.contains("scaffold_abox_fixture"));
        assertFalse(readOnlyNames.contains("add_test_suite"));
        assertFalse(readOnlyNames.contains("add_conflict_suite"));
        assertFalse(readOnlyNames.contains("compile_bridge_module"));

        // Capability check denies writers without filesystem:project:write
        Set<String> readCaps = Set.of(
                Capability.ONTOLOGY_READ.value(),
                Capability.ONTOLOGY_CURATE.value(),
                Capability.ONTOLOGY_ADMIN.value(),
                Capability.FILESYSTEM_PROJECT_READ.value());
        var readCapSpecs = HeadlessToolRegistry.build(
                service, readCaps, ToolProfile.FULL, 1_048_576, 8_388_608);
        for (String writer : List.of("scaffold_abox_fixture", "add_test_suite",
                "add_conflict_suite", "compile_bridge_module")) {
            CallToolResult denied = call(readCapSpecs, writer, Map.of());
            assertTrue(Boolean.TRUE.equals(denied.isError()), writer + " must be denied without project:write");
            assertEquals("authorization_denied", body(denied).get("code"));
        }
    }

    @Test
    void suiteAuthoringAndCoverageToolsExecuteHeadlesslyWithConfirmationGates(@TempDir Path dir)
            throws Exception {
        Path policy = writeProject(dir);
        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.systemUTC());
        var specs = HeadlessToolRegistry.build(
                service, HeadlessToolService.DEFAULT_CAPABILITIES,
                ToolProfile.FULL, 1_048_576, 8_388_608);

        // 1. analyze_cq_coverage
        CallToolResult covRes = call(specs, "analyze_cq_coverage", Map.of());
        assertFalse(Boolean.TRUE.equals(covRes.isError()), () -> String.valueOf(covRes.structuredContent()));
        Map<?, ?> cov = body(covRes);
        assertNotNull(cov.get("summary"));
        assertNotNull(cov.get("entity_matrix"));

        // 2. scaffold_abox_fixture rejects dry_run=false without confirm
        CallToolResult noConfirmScaffold = call(specs, "scaffold_abox_fixture", Map.of(
                "dry_run", false,
                "output", "fixtures/pos.ttl",
                "individuals", List.of(Map.of(
                        "id", "https://example.org/ont#a1",
                        "types", List.of("https://example.org/ont#Alpha")))));
        assertTrue(Boolean.TRUE.equals(noConfirmScaffold.isError()));
        assertEquals("confirmation_required", body(noConfirmScaffold).get("code"));

        // 3. scaffold_abox_fixture writes positive fixture with dry_run=false, confirm=true
        CallToolResult scaffoldOk = call(specs, "scaffold_abox_fixture", Map.of(
                "dry_run", false,
                "confirm", true,
                "output", "fixtures/pos.ttl",
                "individuals", List.of(Map.of(
                        "id", "https://example.org/ont#a1",
                        "types", List.of("https://example.org/ont#Alpha")))));
        assertFalse(Boolean.TRUE.equals(scaffoldOk.isError()),
                () -> String.valueOf(scaffoldOk.structuredContent()));
        assertEquals(true, body(scaffoldOk).get("written"));
        assertTrue(Files.isRegularFile(dir.resolve("fixtures/pos.ttl")));

        // 4. add_test_suite registers the positive fixture in project.yaml
        CallToolResult addSuiteOk = call(specs, "add_test_suite", Map.of(
                "id", "positive-alpha",
                "data_paths", List.of("fixtures/pos.ttl"),
                "dry_run", false,
                "confirm", true));
        assertFalse(Boolean.TRUE.equals(addSuiteOk.isError()),
                () -> String.valueOf(addSuiteOk.structuredContent()));
        assertEquals(true, body(addSuiteOk).get("written"));
        assertEquals(true, body(addSuiteOk).get("verification_passed"));
        assertTrue(Files.readString(policy).contains("positive-alpha"));

        // 5. Write a conflicting ABox fixture (member of disjoint Alpha & Beta) and register conflict suite
        Path conflictFile = dir.resolve("fixtures/conflict.ttl");
        Files.writeString(conflictFile, """
                @prefix : <https://example.org/ont#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/ont/conflict> a owl:Ontology .
                :bad a :Alpha, :Beta .
                """);
        CallToolResult addConflictOk = call(specs, "add_conflict_suite", Map.of(
                "id", "disjoint-conflict",
                "path", "fixtures/conflict.ttl",
                "expected_failure", "inconsistent",
                "dry_run", false,
                "confirm", true));
        assertFalse(Boolean.TRUE.equals(addConflictOk.isError()),
                () -> String.valueOf(addConflictOk.structuredContent()));
        assertEquals(true, body(addConflictOk).get("written"));
        assertEquals(true, body(addConflictOk).get("verification_passed"));
        assertTrue(Files.readString(policy).contains("disjoint-conflict"));
    }

    @Test
    void folAbductionAndBridgeToolsExecuteHeadlesslyWithConfirmationGates(@TempDir Path dir)
            throws Exception {
        Path policy = writeProject(dir);
        Path other = dir.resolve("other.ttl");
        Files.writeString(other, """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                <https://example.org/other> a owl:Ontology .
                <https://example.org/other#ExtAlpha> a owl:Class ; rdfs:label "ExtAlpha" .
                """);

        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.systemUTC());
        var specs = HeadlessToolRegistry.build(
                service, HeadlessToolService.DEFAULT_CAPABILITIES,
                ToolProfile.FULL, 1_048_576, 8_388_608);

        // 1. validate_fol_alignment
        CallToolResult folRes = call(specs, "validate_fol_alignment", Map.of(
                "entity", "https://example.org/ont#Alpha",
                "fol_text", "forall x (Alpha(x) -> Thing(x))"));
        assertFalse(Boolean.TRUE.equals(folRes.isError()),
                () -> String.valueOf(folRes.structuredContent()));
        assertEquals("single", body(folRes).get("mode"));

        // 2. diagnose_missing_inference
        CallToolResult abductRes = call(specs, "diagnose_missing_inference", Map.of(
                "axiom_type", "subclass_of",
                "sub", "https://example.org/ont#Alpha",
                "super", "https://example.org/ont#Gamma"));
        assertFalse(Boolean.TRUE.equals(abductRes.isError()),
                () -> String.valueOf(abductRes.structuredContent()));
        assertEquals(false, body(abductRes).get("entailed"));

        // 3. simulate_framework_merge
        CallToolResult mergeRes = call(specs, "simulate_framework_merge", Map.of(
                "sources", List.of("other.ttl"),
                "with_reasoner", true));
        assertFalse(Boolean.TRUE.equals(mergeRes.isError()),
                () -> String.valueOf(mergeRes.structuredContent()));
        assertEquals(true, ((Map<?, ?>) body(mergeRes).get("reasoning")).get("merged_consistent"));

        // 4. preview_bridge_module
        List<Map<String, Object>> mappings = List.of(Map.of(
                "subject_id", "https://example.org/ont#Alpha",
                "predicate_id", "skos:exactMatch",
                "object_id", "https://example.org/other#ExtAlpha"));
        CallToolResult previewBridge = call(specs, "preview_bridge_module", Map.of(
                "bridge_ontology_iri", "https://example.org/bridge",
                "context_ontologies", List.of("other.ttl"),
                "mappings", mappings));
        assertFalse(Boolean.TRUE.equals(previewBridge.isError()),
                () -> String.valueOf(previewBridge.structuredContent()));
        assertEquals(true, ((Map<?, ?>) body(previewBridge).get("validation")).get("consistent"));

        // 5. compile_bridge_module rejects without confirm=true
        CallToolResult noConfirmBridge = call(specs, "compile_bridge_module", Map.of(
                "bridge_ontology_iri", "https://example.org/bridge",
                "context_ontologies", List.of("other.ttl"),
                "mappings", mappings,
                "output", "bridges/alpha-bridge.ttl"));
        assertTrue(Boolean.TRUE.equals(noConfirmBridge.isError()));
        assertEquals("confirmation_required", body(noConfirmBridge).get("code"));

        // 6. compile_bridge_module writes verified bridge file with confirm=true
        CallToolResult compiledBridge = call(specs, "compile_bridge_module", Map.of(
                "bridge_ontology_iri", "https://example.org/bridge",
                "context_ontologies", List.of("other.ttl"),
                "mappings", mappings,
                "output", "bridges/alpha-bridge.ttl",
                "confirm", true));
        assertFalse(Boolean.TRUE.equals(compiledBridge.isError()),
                () -> String.valueOf(compiledBridge.structuredContent()));
        assertEquals("bridges/alpha-bridge.ttl", body(compiledBridge).get("output_path"));
        assertTrue(Files.isRegularFile(dir.resolve("bridges/alpha-bridge.ttl")));
    }

    private static CallToolResult call(List<SyncToolSpecification> specs, String tool,
            Map<String, Object> args) {
        return specs.stream()
                .filter(s -> s.tool().name().equals(tool))
                .findFirst().orElseThrow(() -> new AssertionError("Missing tool " + tool))
                .callHandler().apply(null, new CallToolRequest(tool, args));
    }

    private static Map<?, ?> body(CallToolResult result) {
        return (Map<?, ?>) result.structuredContent();
    }

    private static Path writeProject(Path dir) throws Exception {
        Files.createDirectories(dir.resolve(".protege-mcp"));
        Files.writeString(dir.resolve("ontology.ttl"), """
                @prefix : <https://example.org/ont#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                <https://example.org/ont> a owl:Ontology ;
                  owl:versionIRI <https://example.org/ont/1.0.0> .
                :Alpha a owl:Class ; rdfs:label "Alpha" ; owl:disjointWith :Beta .
                :Beta a owl:Class ; rdfs:label "Beta" .
                :Gamma a owl:Class ; rdfs:label "Gamma" .
                """);
        Files.writeString(dir.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    {"@id": "ro-crate-metadata.json", "@type": "CreativeWork", "about": {"@id": "./"}, "conformsTo": {"@id": "https://w3id.org/ro/crate/1.1"}},
                    {"@id": "./", "@type": "Dataset", "name": "Parity", "description": "Parity", "datePublished": "2026-12-09", "license": "https://creativecommons.org/licenses/by/4.0/", "identifier": "parity", "conformsTo": [{"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"}], "mainEntity": {"@id": "ontology.ttl"}, "hasPart": [{"@id": "ontology.ttl"}]},
                    {"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9", "@type": "CreativeWork", "name": "Profile"},
                    {"@id": "ontology.ttl", "@type": "File", "encodingFormat": "text/turtle", "about": {"@id": "https://example.org/ont"}},
                    {"@id": "https://example.org/ont", "@type": "Dataset", "conformsTo": {"@id": "https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """);
        Path policy = dir.resolve(".protege-mcp/project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: parity
                root_ontology: https://example.org/ont
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata:
                    format: ro-crate-1.1
                    path: ro-crate-metadata.json
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                prefixes:
                  ex: https://example.org/ont#
                validation:
                  required_stages: [interoperability, structural]
                """);
        return policy;
    }
}
