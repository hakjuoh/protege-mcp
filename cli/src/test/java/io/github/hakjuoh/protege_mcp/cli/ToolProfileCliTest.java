package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;

class ToolProfileCliTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void cliRejectsUnknownToolProfileFailClosed(@TempDir Path temp) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = Main.run(
                new String[] {
                        "serve", "--transport", "stdio",
                        "--project", temp.resolve("project.yaml").toString(),
                        "--tool-profile", "bogus"
                },
                new ByteArrayInputStream(new byte[0]),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertNotEquals(0, exit);
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("Unknown tool profile"));
    }

    @Test
    void headlessRegistryFiltersByAuthoringProfile(@TempDir Path temp) {
        HeadlessToolService service = new HeadlessToolService(temp.resolve("missing.yaml"),
                new org.semanticweb.HermiT.ReasonerFactory(), Clock.systemUTC());
        List<SyncToolSpecification> authoring = HeadlessToolRegistry.build(
                service, HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.AUTHORING,
                HeadlessStdioServer.MAX_INBOUND_MESSAGE_BYTES,
                HeadlessStdioServer.MAX_OUTBOUND_MESSAGE_BYTES);
        Set<String> names = authoring.stream().map(s -> s.tool().name())
                .collect(java.util.stream.Collectors.toSet());
        assertTrue(names.contains("export_ontology_template"));
        assertTrue(names.contains("inspect_ontology_template"));
        assertTrue(names.contains("preview_ontology_template"));
        assertFalse(names.contains("compile_ontology_template"));
        assertTrue(names.contains("add_mapping"));
        assertTrue(names.contains("run_project_qc"));
        assertFalse(names.contains("prepare_release"));
        assertFalse(names.contains("validate_project_policy"));
        assertFalse(names.contains("write_import_lock"));
    }

    @Test
    void stdioServeFiltersListedToolsCapabilitiesAndRejectsExcludedCalls(@TempDir Path temp)
            throws Exception {
        Path policy = writeValidMinimalPolicy(temp);
        PipedInputStream serverInput = new PipedInputStream(64 * 1024);
        PipedOutputStream clientOutput = new PipedOutputStream(serverInput);
        PipedInputStream clientInput = new PipedInputStream(64 * 1024);
        PipedOutputStream serverOutput = new PipedOutputStream(clientInput);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger exit = new AtomicInteger(-1);
        HeadlessToolService service = new HeadlessToolService(policy,
                new org.semanticweb.HermiT.ReasonerFactory(), Clock.systemUTC());
        Thread server = new Thread(() -> {
            try {
                exit.set(HeadlessStdioServer.serve(serverInput, serverOutput, service,
                        HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.QC_ONLY));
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
                    + "\"clientInfo\":{\"name\":\"profile-test\",\"version\":\"1.0\"}}}");
            JsonNode init = JSON.readTree(responses.readLine());
            assertTrue(init.has("result"), () -> init.toString());
            requests.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

            requests.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
            JsonNode listed = JSON.readTree(responses.readLine());
            Set<String> advertised = new LinkedHashSet<>();
            for (JsonNode tool : listed.path("result").path("tools")) {
                advertised.add(tool.path("name").asText());
            }
            assertTrue(advertised.contains("get_headless_capabilities"));
            assertTrue(advertised.contains("run_project_qc"));
            assertFalse(advertised.contains("add_mapping"));
            assertFalse(advertised.contains("prepare_release"));
            assertFalse(advertised.contains("preview_ontology_template"));

            requests.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"get_headless_capabilities\",\"arguments\":{}}}");
            JsonNode caps = JSON.readTree(responses.readLine()).path("result").path("structuredContent");
            assertEquals("qc-only", caps.path("tool_profile").asText());
            Set<String> supportedInCaps = new LinkedHashSet<>();
            for (JsonNode item : caps.path("supported_tools")) {
                supportedInCaps.add(item.path("name").asText());
            }
            assertEquals(advertised, supportedInCaps);

            // Calling an excluded tool must fail closed.
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"add_mapping\",\"arguments\":{}}}");
            JsonNode deniedCall = JSON.readTree(responses.readLine());
            assertTrue(deniedCall.has("error") || deniedCall.path("result").path("isError").asBoolean(),
                    () -> "excluded tool call must fail: " + deniedCall);
        }

        server.join(10_000L);
        assertFalse(server.isAlive());
        assertEquals(null, failure.get());
        assertEquals(0, exit.get());
    }

    @Test
    void cliRejectsUnknownOutputSchemaFailClosed(@TempDir Path temp) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int badOutput = Main.run(
                new String[] {
                        "serve", "--transport", "stdio",
                        "--project", temp.resolve("project.yaml").toString(),
                        "--output-schema", "bogus"
                },
                new ByteArrayInputStream(new byte[0]),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertNotEquals(0, badOutput);
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("Unknown output schema profile"));
    }

    @Test
    void stdioServeFullFlatWithOutputSchemaOffAndUnknownToolSuggestions(@TempDir Path temp)
            throws Exception {
        Path policy = writeValidMinimalPolicy(temp);
        PipedInputStream serverInput = new PipedInputStream(64 * 1024);
        PipedOutputStream clientOutput = new PipedOutputStream(serverInput);
        PipedInputStream clientInput = new PipedInputStream(64 * 1024);
        PipedOutputStream serverOutput = new PipedOutputStream(clientInput);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger exit = new AtomicInteger(-1);
        HeadlessToolService service = new HeadlessToolService(policy,
                new org.semanticweb.HermiT.ReasonerFactory(), Clock.systemUTC());
        Thread server = new Thread(() -> {
            try {
                exit.set(HeadlessStdioServer.serve(serverInput, serverOutput, service,
                        HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL,
                        OutputSchemaProfile.OFF));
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
                    + "\"clientInfo\":{\"name\":\"flat-off-test\",\"version\":\"1.0\"}}}");
            JsonNode init = JSON.readTree(responses.readLine());
            assertFalse(init.path("result").path("capabilities").path("tools")
                    .path("listChanged").asBoolean());
            requests.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

            requests.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
            JsonNode listed = JSON.readTree(responses.readLine());
            Set<String> advertised = new LinkedHashSet<>();
            for (JsonNode tool : listed.path("result").path("tools")) {
                advertised.add(tool.path("name").asText());
                assertTrue(tool.path("outputSchema").isMissingNode(),
                        () -> "outputSchema should be omitted under OutputSchemaProfile.OFF: "
                                + tool.path("name").asText());
            }
            assertEquals(63, advertised.size());
            assertTrue(advertised.contains("commit_change_set"));
            assertTrue(advertised.contains("undo_change"));
            assertTrue(advertised.contains("save_ontology"));
            assertTrue(advertised.contains("inspect_crate"));
            assertTrue(advertised.contains("manage_crate"));
            assertTrue(advertised.contains("validate_crate"));
            assertTrue(advertised.contains("get_headless_capabilities"));
            assertTrue(advertised.contains("run_release_gate"));
            assertFalse(advertised.contains("discover_tools"));

            // Unknown tool returns -32602 with ranked suggestions.
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"release_gates\",\"arguments\":{}}}");
            JsonNode unknownErr = JSON.readTree(responses.readLine());
            assertEquals(-32602, unknownErr.path("error").path("code").asInt());
            assertEquals("unknown_tool", unknownErr.path("error").path("data").path("error").asText());
            assertTrue(unknownErr.path("error").path("data").path("suggestions").toString()
                    .contains("run_release_gate"));
        }

        server.join(10_000L);
        assertFalse(server.isAlive());
        assertEquals(null, failure.get());
        assertEquals(0, exit.get());
    }

    private static Path writeValidMinimalPolicy(Path dir) throws Exception {
        Path ont = dir.resolve("ont.ttl");
        Files.writeString(ont, "<https://example.org/ont> a <http://www.w3.org/2002/07/owl#Ontology> .\n");
        Files.writeString(dir.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    { "@id": "ro-crate-metadata.json", "@type": "CreativeWork",
                      "about": { "@id": "./" },
                      "conformsTo": { "@id": "https://w3id.org/ro/crate/1.1" } },
                    { "@id": "./", "@type": "Dataset",
                      "name": "CLI profile test", "description": "Test",
                      "datePublished": "2026-07-19",
                      "license": "https://www.apache.org/licenses/LICENSE-2.0",
                      "identifier": "cli-profile",
                      "conformsTo": [{ "@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9" }],
                      "mainEntity": { "@id": "ont.ttl" },
                      "hasPart": { "@id": "ont.ttl" } },
                    { "@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                      "@type": "CreativeWork", "name": "Project profile" },
                    { "@id": "ont.ttl", "@type": "File", "encodingFormat": "text/turtle",
                      "about": { "@id": "https://example.org/ont" } },
                    { "@id": "https://example.org/ont", "@type": "Dataset",
                      "conformsTo": { "@id": "https://www.w3.org/TR/owl2-overview/" } }
                  ]
                }
                """);
        Path policy = dir.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-profile
                root_ontology: https://example.org/ont
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  additional_profiles: []
                  root_artifact: ont.ttl
                  metadata:
                    path: ro-crate-metadata.json
                    format: ro-crate-1.1
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                validation:
                  required_stages: [structural]
                """);
        return policy;
    }
}
