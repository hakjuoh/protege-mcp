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
import org.semanticweb.owlapi.apibinding.OWLManager;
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

class GroundingSignalToolsTest {

    @Test
    void createTermTriageAndExportSignalsEndToEnd(@TempDir Path dir) throws Exception {
        Path realDir = dir.toRealPath();
        Files.createDirectories(realDir.resolve(".protege-mcp"));
        Path ontPath = realDir.resolve("ontology.ttl");
        String baseIri = "https://example.org/ont";
        Files.writeString(ontPath, """
                @prefix : <https://example.org/ont#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                <https://example.org/ont> a owl:Ontology ;
                  owl:versionIRI <https://example.org/ont/1.0.0> .
                :Material a owl:Class ; rdfs:label "Material"@en .
                """);
        Path policyPath = realDir.resolve(".protege-mcp/project.yaml");
        ProjectPolicyFixtures.writePolicy(policyPath,
                ProjectPolicyFixtures.minimalPolicy("signals-test", baseIri)
                        .replace("plugin_version: '>=0.9.0'", "plugin_version: '>=0.9.0'")
                        + "prefixes:\n"
                        + "  skos: http://www.w3.org/2004/02/skos/core#\n"
                        + "mappings:\n"
                        + "  path: .protege-mcp/mappings.sssom.tsv\n"
                        + "  allowed_predicates: [skos:exactMatch, skos:closeMatch]\n"
                        + "  allowed_sources: []\n"
                        + "  allowed_licenses: [https://creativecommons.org/licenses/by/4.0/]\n"
                        + "  require_license: true\n"
                        + "  required_findings: []\n"
                        + "  directional_cycle_policy:\n"
                        + "    skos:broadMatch: error\n"
                        + "    skos:narrowMatch: error\n"
                        + "  many_to_one_rules: []\n"
                        + "validation:\n"
                        + "  required_stages: [structural]\n"
                        + "  fail_on: error\n");

        Path candidatesTsv = realDir.resolve("external-candidates.tsv");
        Files.writeString(candidatesTsv, """
                #curie_map:
                #  ex: https://example.org/ont#
                #  ext: https://external.example.org/
                #  skos: http://www.w3.org/2004/02/skos/core#
                #  semapv: https://w3id.org/semapv/vocab/
                #mapping_set_id: https://example.org/candidates
                #license: https://creativecommons.org/licenses/by/4.0/
                mapping_id\tsubject_id\tpredicate_id\tobject_id\tmapping_justification\tconfidence
                ex:cand-acc\tex:Material\tskos:exactMatch\text:Mat1\tsemapv:LexicalMatching\t0.95
                ex:cand-rej\tex:Material\tskos:closeMatch\text:Mat2\tsemapv:LexicalMatching\t0.40
                """);

        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLOntology ont = man.loadOntologyFromOntologyDocument(ontPath.toFile());
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ont));
        McpServerController controller = new McpServerController(access);
        ToolContext ctx = new ToolContext(access, controller);
        ToolRegistry registry = new ToolRegistry();
        CurationTools.register(registry, ctx);
        MappingTools.register(registry, ctx);
        GroundingSignalTools.register(registry, ctx);
        Map<String, SyncToolSpecification> tools = registry.build().stream()
                .collect(java.util.stream.Collectors.toMap(s -> s.tool().name(), s -> s));

        // 1. Mint a new term via create_term
        CallToolResult minted = tools.get("create_term").callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("create_term", Map.of(
                        "iri", "https://example.org/ont#Excipient",
                        "label", "Excipient",
                        "parents", List.of("https://example.org/ont#Material"))));
        assertFalse(Boolean.TRUE.equals(minted.isError()), () -> String.valueOf(minted.content()));
        @SuppressWarnings("unchecked")
        Map<String, Object> mintedJson = (Map<String, Object>) minted.structuredContent();
        String changeSetDigest = (String) mintedJson.get("change_set_digest");
        assertTrue(changeSetDigest != null && changeSetDigest.startsWith("sha256:"));

        // 2. Preview initial revisions, stage & commit mapping triage (1 accept, 1 reject)
        CallToolResult prePreview = tools.get("preview_mapping_triage").callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("preview_mapping_triage", Map.of()));
        assertFalse(Boolean.TRUE.equals(prePreview.isError()), () -> String.valueOf(prePreview.content()));
        @SuppressWarnings("unchecked")
        Map<String, Object> preJson = (Map<String, Object>) prePreview.structuredContent();

        CallToolResult staged = tools.get("stage_mapping_candidates").callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("stage_mapping_candidates", Map.of(
                        "expected_candidate_revision", preJson.get("candidate_revision"),
                        "mode", "replace",
                        "source", "external-candidates.tsv",
                        "confirm", true)));
        assertFalse(Boolean.TRUE.equals(staged.isError()), () -> String.valueOf(staged.content()));
        @SuppressWarnings("unchecked")
        Map<String, Object> stagedJson = (Map<String, Object>) staged.structuredContent();

        CallToolResult committed = tools.get("commit_mapping_triage").callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("commit_mapping_triage", Map.of(
                        "expected_mapping_revision", preJson.get("mapping_revision"),
                        "expected_candidate_revision", stagedJson.get("candidate_revision"),
                        "accept_mapping_ids", List.of("ex:cand-acc"),
                        "reject_mapping_ids", List.of("ex:cand-rej"),
                        "confirm", true)));
        assertFalse(Boolean.TRUE.equals(committed.isError()), () -> String.valueOf(committed.content()));
        @SuppressWarnings("unchecked")
        Map<String, Object> committedJson = (Map<String, Object>) committed.structuredContent();
        String sssomRev = (String) committedJson.get("mapping_revision");

        // 3. Export dry-run + confirmed export
        CallToolResult dryRun = tools.get("export_grounding_signals").callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("export_grounding_signals", Map.of("dry_run", true)));
        assertFalse(Boolean.TRUE.equals(dryRun.isError()), () -> String.valueOf(dryRun.content()));
        @SuppressWarnings("unchecked")
        Map<String, Object> dryJson = (Map<String, Object>) dryRun.structuredContent();
        assertEquals(false, dryJson.get("written"));
        assertEquals(3, ((Number) dryJson.get("record_count")).intValue());
        String jsonl = (String) dryJson.get("jsonl");
        assertTrue(jsonl.contains(changeSetDigest));
        assertTrue(jsonl.contains(sssomRev));
        assertTrue(jsonl.contains("mapping_triage_accepted"));
        assertTrue(jsonl.contains("mapping_triage_rejected"));
        assertTrue(jsonl.contains("term_minted"));

        // Unconfirmed write fails closed
        CallToolResult unconfirmed = tools.get("export_grounding_signals").callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("export_grounding_signals", Map.of(
                        "dry_run", false,
                        "output", "signals-export.jsonl")));
        assertTrue(Boolean.TRUE.equals(unconfirmed.isError()));

        // Confirmed write succeeds and matches dry-run digest
        CallToolResult written = tools.get("export_grounding_signals").callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("export_grounding_signals", Map.of(
                        "dry_run", false,
                        "confirm", true,
                        "output", "signals-export.jsonl")));
        assertFalse(Boolean.TRUE.equals(written.isError()), () -> String.valueOf(written.content()));
        @SuppressWarnings("unchecked")
        Map<String, Object> writtenJson = (Map<String, Object>) written.structuredContent();
        assertEquals(true, writtenJson.get("written"));
        assertEquals(dryJson.get("export_digest"), writtenJson.get("export_digest"));
        assertEquals(jsonl, Files.readString(realDir.resolve("signals-export.jsonl")));
    }
}
