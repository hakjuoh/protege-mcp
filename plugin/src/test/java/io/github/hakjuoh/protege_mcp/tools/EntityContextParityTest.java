package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class EntityContextParityTest {

    @Test
    void livePluginAndHeadlessStdioProduceIdenticalExpandedEntityContext(@TempDir Path dir)
            throws Exception {
        Files.createDirectories(dir.resolve(".protege-mcp"));
        Files.writeString(dir.resolve("ontology.ttl"), """
                @prefix : <https://example.org/ont#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                <https://example.org/ont> a owl:Ontology ;
                  owl:versionIRI <https://example.org/ont/1.0.0> .
                :Material a owl:Class ; rdfs:label "Material"@en .
                :Excipient a owl:Class ; rdfs:subClassOf :Material ; rdfs:label "Excipient"@en .
                :ActiveIngredient a owl:Class ; rdfs:subClassOf :Material ; rdfs:label "Active Ingredient"@en .
                :Lactose a owl:Class ; rdfs:subClassOf :Excipient ; rdfs:label "Lactose"@en .
                """);
        Path policyPath = dir.resolve(".protege-mcp/project.yaml");
        ProjectPolicyFixtures.writePolicy(policyPath,
                ProjectPolicyFixtures.minimalPolicy("parity-ctx", "https://example.org/ont")
                        + "validation:\n  required_stages: [structural]\n  fail_on: error\n");

        Map<String, Object> args = Map.of(
                "entity", "https://example.org/ont#Excipient",
                "include_imports", true,
                "limit", 50,
                "include_siblings", true,
                "depth", 2,
                "max_nodes", 32,
                "max_edges", 64);

        // 1. Live plugin
        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLOntology ont = man.loadOntologyFromOntologyDocument(dir.resolve("ontology.ttl").toFile());
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.over(ont));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        ToolRegistry registry = new ToolRegistry();
        ContextTools.register(registry, ctx);
        SyncToolSpecification spec = registry.build().stream()
                .filter(s -> "get_entity_context".equals(s.tool().name())).findFirst().orElseThrow();
        CallToolResult liveResult = spec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("get_entity_context", args));
        assertFalse(Boolean.TRUE.equals(liveResult.isError()));
        @SuppressWarnings("unchecked")
        Map<String, Object> liveJson = (Map<String, Object>) liveResult.structuredContent();

        // 2. Headless service
        HeadlessToolService headless = new HeadlessToolService(
                policyPath, new ReasonerFactory(), Clock.systemUTC());
        Map<String, Object> headlessJson = headless.execute(
                "get_entity_context", args, HeadlessToolService.DEFAULT_CAPABILITIES,
                ToolProfile.FULL, 1_048_576, 1_048_576);

        assertEquals(liveJson.get("count"), headlessJson.get("count"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> liveEntities = (List<Map<String, Object>>) liveJson.get("entities");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> headlessEntities = (List<Map<String, Object>>) headlessJson.get("entities");
        assertEquals(liveEntities.get(0).get("siblings"), headlessEntities.get(0).get("siblings"));
        assertEquals(liveEntities.get(0).get("neighborhood"), headlessEntities.get(0).get("neighborhood"));
    }
}
