package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedPromptScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceScanner;
import io.github.hakjuoh.protege_mcp.core.guides.GuideResources;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.github.hakjuoh.protege_mcp.core.prompts.PromptDefinitions;

/** Verifies MCP prompt and guide-resource exposure over the headless stdio server. */
class HeadlessPromptsAndResourcesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void headlessStdioAdvertisesAndServesPromptsAndGuideResources(@TempDir Path temp) throws Exception {
        PipedInputStream serverInput = new PipedInputStream(128 * 1024);
        PipedOutputStream clientOutput = new PipedOutputStream(serverInput);
        PipedInputStream clientInput = new PipedInputStream(128 * 1024);
        PipedOutputStream serverOutput = new PipedOutputStream(clientInput);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger exit = new AtomicInteger(-1);
        HeadlessToolService service = new HeadlessToolService(temp.resolve("missing.yaml"),
                new org.semanticweb.HermiT.ReasonerFactory(), Clock.systemUTC());
        Thread server = new Thread(() -> {
            try {
                exit.set(HeadlessStdioServer.serve(serverInput, serverOutput, service,
                        HeadlessToolService.DEFAULT_CAPABILITIES));
            } catch (Throwable error) {
                failure.set(error);
            } finally {
                try {
                    serverOutput.close();
                } catch (Exception ignored) {
                }
            }
        });
        server.start();

        try (PrintWriter requests = new PrintWriter(
                new OutputStreamWriter(clientOutput, StandardCharsets.UTF_8), true);
                BufferedReader responses = new BufferedReader(
                        new InputStreamReader(clientInput, StandardCharsets.UTF_8))) {
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{"
                    + "\"protocolVersion\":\"2024-11-05\",\"capabilities\":{},"
                    + "\"clientInfo\":{\"name\":\"prompts-resources-test\",\"version\":\"1.0\"}}}");
            JsonNode init = JSON.readTree(responses.readLine());
            assertTrue(init.has("result"), init::toString);
            assertTrue(init.path("result").path("capabilities").has("prompts"),
                    "headless stdio must advertise prompts capability: " + init);
            assertTrue(init.path("result").path("capabilities").has("resources"),
                    "headless stdio must advertise resources capability: " + init);
            String initInstructions = init.path("result").path("instructions").asText();
            assertTrue(initInstructions.contains("Treat the Active Ontology Model as the Single Source of Truth"),
                    "headless initialize instructions must include shared core operating principles");
            assertTrue(initInstructions.contains("protege-mcp://guides/exploration"),
                    "headless initialize instructions must list exploration guide URI");
            assertTrue(initInstructions.contains("protege-mcp://guides/alignment-release"),
                    "headless initialize instructions must list alignment-release guide URI");
            requests.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

            // 1) prompts/list returns headless-applicable subset and excludes live-only commit prompts
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"prompts/list\"}");
            JsonNode promptList = JSON.readTree(responses.readLine());
            Set<String> promptNames = new LinkedHashSet<>();
            for (JsonNode p : promptList.path("result").path("prompts")) {
                promptNames.add(p.path("name").asText());
            }
            assertEquals(PromptDefinitions.HEADLESS_APPLICABLE, promptNames);
            assertTrue(promptNames.contains("author_sparql_query"));
            assertTrue(promptNames.contains("author_competency_question"));
            assertTrue(promptNames.contains("triage_mappings"));
            assertFalse(promptNames.contains("add_subclass_safely"),
                    "live-only commit prompt must not be listed headlessly");
            assertFalse(promptNames.contains("refactor_entity_safely"),
                    "live-only refactor prompt must not be listed headlessly");

            // 2) prompts/get expands author_sparql_query identically to shared PromptDefinitions
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"prompts/get\","
                    + "\"params\":{\"name\":\"author_sparql_query\","
                    + "\"arguments\":{\"question\":\"Which classes have no label?\"}}}");
            JsonNode expanded = JSON.readTree(responses.readLine());
            String actualText = expanded.path("result").path("messages").get(0)
                    .path("content").path("text").asText();
            var spec = PromptDefinitions.specs().stream()
                    .filter(s -> "author_sparql_query".equals(s.name()))
                    .findFirst().orElseThrow();
            String expectedText = AnnotatedPromptScanner.invoke(
                    new PromptDefinitions(), spec,
                    Map.of("question", "Which classes have no label?"));
            assertEquals(expectedText, actualText);

            // 3) resources/list returns all four protege-mcp://guides/* resources
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/list\"}");
            JsonNode resourceList = JSON.readTree(responses.readLine());
            Set<String> uris = new LinkedHashSet<>();
            for (JsonNode r : resourceList.path("result").path("resources")) {
                uris.add(r.path("uri").asText());
            }
            assertEquals(Set.of(
                    "protege-mcp://guides/exploration",
                    "protege-mcp://guides/authoring",
                    "protege-mcp://guides/verification",
                    "protege-mcp://guides/alignment-release"), uris);

            // 4) resources/read returns the exact markdown content for protege-mcp://guides/exploration
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"resources/read\","
                    + "\"params\":{\"uri\":\"protege-mcp://guides/exploration\"}}");
            JsonNode guideRead = JSON.readTree(responses.readLine());
            JsonNode content = guideRead.path("result").path("contents").get(0);
            assertEquals("protege-mcp://guides/exploration", content.path("uri").asText());
            assertEquals(GuideResources.MIME_TYPE, content.path("mimeType").asText());
            var guideSpec = GuideResources.specs().stream()
                    .filter(g -> "protege-mcp://guides/exploration".equals(g.uri()))
                    .findFirst().orElseThrow();
            String expectedGuide = AnnotatedResourceScanner.invoke(new GuideResources(), guideSpec);
            assertEquals(expectedGuide, content.path("text").asText());
        }

        server.join(10_000L);
        assertFalse(server.isAlive());
        assertNull(failure.get());
        assertEquals(0, exit.get());
    }
}
