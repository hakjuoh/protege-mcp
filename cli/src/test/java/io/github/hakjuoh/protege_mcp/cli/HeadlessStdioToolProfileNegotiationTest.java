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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfileNegotiator;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;

/**
 * Verifies per-session {@code tool-profile} negotiation on headless {@code stdio} sessions
 * (ADR 0011 Decision #6).
 */
class HeadlessStdioToolProfileNegotiationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void stdioInitializeMetaNarrowsListedToolsCapabilitiesAndCallsUnderFullCeiling(@TempDir Path temp)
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
                        HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL));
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
                    + "\"_meta\":{\"tool_profile\":\"qc-only\"},"
                    + "\"clientInfo\":{\"name\":\"negotiation-test\",\"version\":\"1.0\"}}}");
            JsonNode init = JSON.readTree(responses.readLine());
            assertTrue(init.has("result"), init::toString);
            requests.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

            requests.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
            JsonNode listed = JSON.readTree(responses.readLine());
            Set<String> advertised = new LinkedHashSet<>();
            for (JsonNode tool : listed.path("result").path("tools")) {
                advertised.add(tool.path("name").asText());
            }
            assertTrue(advertised.contains("run_project_qc"));
            assertTrue(advertised.contains("semantic_diff"));
            assertFalse(advertised.contains("add_mapping"));
            assertFalse(advertised.contains("prepare_release"));

            requests.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"get_headless_capabilities\",\"arguments\":{}}}");
            JsonNode caps = JSON.readTree(responses.readLine()).path("result").path("structuredContent");
            assertEquals("qc-only", caps.path("tool_profile").asText());

            requests.println("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"add_mapping\",\"arguments\":{}}}");
            JsonNode denied = JSON.readTree(responses.readLine());
            assertEquals(-32602, denied.path("error").path("code").asInt(), denied::toString);
            assertEquals("tool_profile_denied",
                    denied.path("error").path("data").path("error").asText());
        }

        server.join(10_000L);
        assertFalse(server.isAlive());
        assertNull(failure.get());
        assertEquals(0, exit.get());
    }

    @Test
    void stdioInitializeRejectsConflictsInvalidValuesAndWideningFailClosed(@TempDir Path temp)
            throws Exception {
        Path policy = writeValidMinimalPolicy(temp);

        // Authoring server ceiling rejects qc-only request
        JsonNode exceeds = sendSingleInitialize(policy, ToolProfile.AUTHORING,
                "{\"protocolVersion\":\"2024-11-05\","
                        + "\"capabilities\":{\"experimental\":{\"protege-mcp/tool-profile\":\"qc-only\"}},"
                        + "\"clientInfo\":{\"name\":\"t\",\"version\":\"1.0\"}}");
        assertEquals(-32602, exceeds.path("error").path("code").asInt(), exceeds::toString);
        assertEquals(ToolProfileNegotiator.ERROR_TOOL_PROFILE_EXCEEDS_CEILING,
                exceeds.path("error").path("data").path("error").asText());

        // Conflicting _meta vs experimental rejects
        JsonNode conflict = sendSingleInitialize(policy, ToolProfile.FULL,
                "{\"protocolVersion\":\"2024-11-05\","
                        + "\"capabilities\":{\"experimental\":{\"protege-mcp/tool-profile\":\"read-only\"}},"
                        + "\"_meta\":{\"tool_profile\":\"qc-only\"},"
                        + "\"clientInfo\":{\"name\":\"t\",\"version\":\"1.0\"}}");
        assertEquals(-32602, conflict.path("error").path("code").asInt(), conflict::toString);
        assertEquals(ToolProfileNegotiator.ERROR_CONFLICTING_TOOL_PROFILES,
                conflict.path("error").path("data").path("error").asText());
    }

    private static JsonNode sendSingleInitialize(Path policy, ToolProfile ceiling, String paramsJson)
            throws Exception {
        PipedInputStream serverInput = new PipedInputStream(64 * 1024);
        PipedOutputStream clientOutput = new PipedOutputStream(serverInput);
        PipedInputStream clientInput = new PipedInputStream(64 * 1024);
        PipedOutputStream serverOutput = new PipedOutputStream(clientInput);
        HeadlessToolService service = new HeadlessToolService(policy,
                new org.semanticweb.HermiT.ReasonerFactory(), Clock.systemUTC());
        Thread server = new Thread(() -> {
            try {
                HeadlessStdioServer.serve(serverInput, serverOutput, service,
                        HeadlessToolService.DEFAULT_CAPABILITIES, ceiling);
            } catch (Throwable ignored) {
            } finally {
                try {
                    serverOutput.close();
                } catch (Exception ignored) {
                }
            }
        });
        server.start();
        final JsonNode response;
        try (PrintWriter requests = new PrintWriter(
                new OutputStreamWriter(clientOutput, StandardCharsets.UTF_8), true);
                BufferedReader responses = new BufferedReader(
                        new InputStreamReader(clientInput, StandardCharsets.UTF_8))) {
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":"
                    + paramsJson + "}");
            response = JSON.readTree(responses.readLine());
        }
        server.join(10_000L);
        return response;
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
                      "name": "CLI profile negotiation test", "description": "Test",
                      "datePublished": "2026-07-19",
                      "license": "https://www.apache.org/licenses/LICENSE-2.0",
                      "identifier": "cli-neg",
                      "conformsTo": [{ "@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9" }],
                      "mainEntity": { "@id": "ont.ttl" },
                      "hasPart": { "@id": "ont.ttl" } },
                    { "@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                      "@type": "CreativeWork", "name": "Project profile" },
                    { "@id": "ont.ttl", "@type": "File", "encodingFormat": "text/turtle",
                      "about": { "@id": "https://example.org/ont" } },
                    { "@id": "https://example.org/ont", "@type": "Dataset",
                      "conformsTo": { "@id": "https://www.TR/owl2-overview/" } }
                  ]
                }
                """);
        Path policy = dir.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-neg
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

    @Test
    void stdioRespectsProfileScopeInGrantedCapabilitiesWhenInitializeOmitsProfile(@TempDir Path temp)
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
        Set<String> scopedCapabilities = new LinkedHashSet<>(HeadlessToolService.DEFAULT_CAPABILITIES);
        scopedCapabilities.add("profile:qc-only");
        Thread server = new Thread(() -> {
            try {
                exit.set(HeadlessStdioServer.serve(serverInput, serverOutput, service,
                        scopedCapabilities, ToolProfile.FULL));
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
                    + "\"clientInfo\":{\"name\":\"scope-test\",\"version\":\"1.0\"}}}");
            JsonNode init = JSON.readTree(responses.readLine());
            assertTrue(init.has("result"), init::toString);
            requests.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

            requests.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
            JsonNode listed = JSON.readTree(responses.readLine());
            Set<String> advertised = new LinkedHashSet<>();
            for (JsonNode tool : listed.path("result").path("tools")) {
                advertised.add(tool.path("name").asText());
            }
            assertTrue(advertised.contains("run_project_qc"));
            assertFalse(advertised.contains("add_mapping"));

            requests.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"get_headless_capabilities\",\"arguments\":{}}}");
            JsonNode caps = JSON.readTree(responses.readLine()).path("result").path("structuredContent");
            assertEquals("qc-only", caps.path("tool_profile").asText());

            requests.println("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"add_mapping\",\"arguments\":{}}}");
            JsonNode denied = JSON.readTree(responses.readLine());
            assertEquals(-32602, denied.path("error").path("code").asInt(), denied::toString);
            assertEquals("tool_profile_denied",
                    denied.path("error").path("data").path("error").asText());
        }

        server.join(10_000L);
        assertFalse(server.isAlive());
        assertNull(failure.get());
        assertEquals(0, exit.get());
    }

    @Test
    void stdioFailsClosedBeforeInitializeAndAfterRejectedInitialize(@TempDir Path temp)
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
                        HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL));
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
            // 1) tools/call before initialize fails closed
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"get_headless_capabilities\",\"arguments\":{}}}");
            JsonNode preInitCall = JSON.readTree(responses.readLine());
            assertEquals(-32602, preInitCall.path("error").path("code").asInt(), preInitCall::toString);
            assertEquals("session_not_initialized",
                    preInitCall.path("error").path("data").path("error").asText());

            // 2) tools/list before initialize fails closed
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
            JsonNode preInitList = JSON.readTree(responses.readLine());
            assertEquals(-32602, preInitList.path("error").path("code").asInt(), preInitList::toString);
            assertEquals("session_not_initialized",
                    preInitList.path("error").path("data").path("error").asText());

            // 3) Rejected initialize (conflicting profiles) leaves session uninitialized
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"initialize\",\"params\":{"
                    + "\"protocolVersion\":\"2024-11-05\","
                    + "\"capabilities\":{\"experimental\":{\"protege-mcp/tool-profile\":\"read-only\"}},"
                    + "\"_meta\":{\"tool_profile\":\"qc-only\"},"
                    + "\"clientInfo\":{\"name\":\"t\",\"version\":\"1.0\"}}}");
            JsonNode rejectedInit = JSON.readTree(responses.readLine());
            assertEquals(-32602, rejectedInit.path("error").path("code").asInt(), rejectedInit::toString);

            // 4) tools/call after rejected initialize still fails closed
            requests.println("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"get_headless_capabilities\",\"arguments\":{}}}");
            JsonNode postRejectedCall = JSON.readTree(responses.readLine());
            assertEquals(-32602, postRejectedCall.path("error").path("code").asInt(),
                    postRejectedCall::toString);
            assertEquals("session_not_initialized",
                    postRejectedCall.path("error").path("data").path("error").asText());
        }

        server.join(10_000L);
        assertFalse(server.isAlive());
        assertNull(failure.get());
        assertEquals(0, exit.get());
    }
}
