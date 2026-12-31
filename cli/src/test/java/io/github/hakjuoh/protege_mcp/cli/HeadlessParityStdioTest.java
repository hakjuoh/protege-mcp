package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.semanticweb.HermiT.ReasonerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class HeadlessParityStdioTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void stdioServerListsAllThirtySixToolsAndExecutesParityCalls(@TempDir Path temp)
            throws Exception {
        String prevHome = System.getProperty("user.home");
        System.setProperty("user.home", temp.resolve("home").toString());
        try {
            Path project = temp.resolve("project");
            Files.createDirectories(project);
            Files.writeString(project.resolve("ontology.ttl"), """
                    @prefix : <https://example.org/stdio#> .
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                    <https://example.org/stdio> a owl:Ontology .
                    :LivingThing a owl:Class ; rdfs:label "Living Thing" .
                    :Animal a owl:Class ; rdfs:subClassOf :LivingThing ; rdfs:label "Animal" .
                    :Dog a owl:Class ; rdfs:subClassOf :Animal ; rdfs:label "Dog" .
                    :fido a :Dog .
                    """);
            Files.writeString(project.resolve("ro-crate-metadata.json"), """
                    {"@context":"https://w3id.org/ro/crate/1.1/context","@graph":[
                      {"@id":"ro-crate-metadata.json","@type":"CreativeWork","about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.1"}},
                      {"@id":"./","@type":"Dataset","name":"Stdio parity","description":"Stdio parity fixture.","datePublished":"2026-12-01","license":{"@id":"https://www.apache.org/licenses/LICENSE-2.0"},"identifier":"stdio-parity","conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"},"mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                      {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9","@type":"CreativeWork","name":"Ontology project profile"},
                      {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle","about":{"@id":"https://example.org/stdio"}},
                      {"@id":"https://example.org/stdio","@type":"Dataset","conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                    ]}
                    """);
            Path policy = project.resolve("project.yaml");
            Files.writeString(policy, """
                    plugin_version: '>=0.9.0'
                    project_id: stdio-parity
                    root_ontology: https://example.org/stdio
                    project_root: .
                    interoperability:
                      profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                      additional_profiles: []
                      root_artifact: ontology.ttl
                      metadata:
                        path: ro-crate-metadata.json
                        format: ro-crate-1.1
                      canonicalization:
                        algorithm: RDFC-1.0
                        hash: SHA-256
                        scope: root-ontology
                        timeout_ms: 120000
                    reasoning:
                      owl_profile: DL
                    validation:
                      required_stages: [structural]
                    """);

            PipedInputStream serverInput = new PipedInputStream(64 * 1024);
            PipedOutputStream clientOutput = new PipedOutputStream(serverInput);
            PipedInputStream clientInput = new PipedInputStream(64 * 1024);
            PipedOutputStream serverOutput = new PipedOutputStream(clientInput);
            AtomicReference<Throwable> failure = new AtomicReference<>();
            AtomicInteger exit = new AtomicInteger(-1);
            HeadlessToolService service = new HeadlessToolService(
                    policy, new ReasonerFactory(), Clock.systemUTC());
            Thread server = new Thread(() -> {
                try {
                    exit.set(HeadlessStdioServer.serve(serverInput, serverOutput, service,
                            HeadlessToolService.DEFAULT_CAPABILITIES));
                } catch (Throwable t) {
                    failure.set(t);
                }
            }, "headless-parity-stdio-test");
            server.start();

            PrintWriter req = new PrintWriter(
                    new OutputStreamWriter(clientOutput, StandardCharsets.UTF_8), true);
            BufferedReader resp = new BufferedReader(
                    new InputStreamReader(clientInput, StandardCharsets.UTF_8));

            req.println("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                    + "\"params\":{\"protocolVersion\":\"2025-11-25\",\"capabilities\":{},"
                    + "\"clientInfo\":{\"name\":\"parity-test\",\"version\":\"1\"}}}");
            assertEquals(1, JSON.readTree(resp.readLine()).path("id").asInt());
            req.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

            req.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}");
            JsonNode listed = JSON.readTree(resp.readLine());
            assertEquals(68, listed.path("result").path("tools").size());
            Set<String> names = new LinkedHashSet<>();
            listed.path("result").path("tools").forEach(n -> names.add(n.path("name").asText()));
            assertTrue(names.contains("commit_change_set"));
            assertTrue(names.contains("discard_change_set"));
            assertTrue(names.contains("rebase_change_set"));
            assertTrue(names.contains("undo_change"));
            assertTrue(names.contains("redo_change"));
            assertTrue(names.contains("save_ontology"));
            assertTrue(names.contains("extract_module"));
            assertTrue(names.contains("transfer_axioms"));
            assertTrue(names.contains("rename_entities"));
            assertTrue(names.contains("inspect_crate"));
            assertTrue(names.contains("manage_crate"));
            assertTrue(names.contains("validate_crate"));
            assertFalse(names.contains("generate_project_crate"));
            assertTrue(names.contains("add_competency_question"));
            assertTrue(names.contains("list_competency_questions"));
            assertTrue(names.contains("remove_competency_question"));
            assertTrue(names.contains("export_ontology_template"));
            assertTrue(names.contains("inspect_ontology_template"));
            assertTrue(names.contains("preview_ontology_template"));
            assertFalse(names.contains("compile_ontology_template"));
            assertTrue(names.contains("summarize_ontology"));
            assertTrue(names.contains("run_reasoner"));
            assertTrue(names.contains("sparql_query"));
            assertTrue(names.contains("validate_ontology"));
            assertTrue(names.contains("semantic_diff"));
            assertTrue(names.contains("stage_mapping_candidates"));
            assertTrue(names.contains("preview_mapping_triage"));
            assertTrue(names.contains("commit_mapping_triage"));
            assertTrue(names.contains("preview_change_set"));
            assertTrue(names.contains("load_ontology"));
            assertFalse(names.contains("create_class"));

            req.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"run_reasoner\",\"arguments\":{}}}");
            JsonNode reasoned = JSON.readTree(resp.readLine());
            assertFalse(reasoned.path("result").path("isError").asBoolean());
            assertEquals("INITIALIZED",
                    reasoned.path("result").path("structuredContent").path("status").asText());

            req.println("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"sparql_query\",\"arguments\":{"
                    + "\"query\":\"PREFIX ex: <https://example.org/stdio#> "
                    + "ASK { ex:fido a ex:LivingThing }\","
                    + "\"include_inferred\":true}}}");
            JsonNode sparql = JSON.readTree(resp.readLine());
            assertFalse(sparql.path("result").path("isError").asBoolean());
            assertEquals(true,
                    sparql.path("result").path("structuredContent").path("boolean").asBoolean());

            req.println("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"validate_ontology\",\"arguments\":{"
                    + "\"check_profile\":true}}}");
            JsonNode val = JSON.readTree(resp.readLine());
            assertFalse(val.path("result").path("isError").asBoolean());
            assertTrue(val.path("result").path("structuredContent").has("profile"));
            assertTrue(val.path("result").path("structuredContent").has("recommended_next_step"));

            req.println("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"semantic_diff\",\"arguments\":{"
                    + "\"right_document\":\"ontology.ttl\",\"mode\":\"both\"}}}");
            JsonNode diff = JSON.readTree(resp.readLine());
            assertFalse(diff.path("result").path("isError").asBoolean(), diff::toString);
            assertEquals("both",
                    diff.path("result").path("structuredContent").path("mode").asText());
            assertTrue(diff.path("result").path("structuredContent").path("identical").asBoolean());
            assertTrue(diff.path("result").path("structuredContent").has("inferred"));

            req.println("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"load_ontology\",\"arguments\":{"
                    + "\"source\":\"https://example.org/remote.owl\"}}}");
            JsonNode remote = JSON.readTree(resp.readLine());
            assertTrue(remote.path("result").path("isError").asBoolean());
            assertEquals("network_denied",
                    remote.path("result").path("structuredContent").path("code").asText());

            // Competency-question lifecycle over stdio: add -> list -> add -> colliding ids -> run -> remove.
            req.println("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"add_competency_question\",\"arguments\":{"
                    + "\"text\":\"Which dogs?\","
                    + "\"query\":\"SELECT ?x WHERE { ?x a <https://example.org/stdio#Dog> }\","
                    + "\"expected\":\"non_empty\"}}}");
            JsonNode cq1 = JSON.readTree(resp.readLine());
            assertFalse(cq1.path("result").path("isError").asBoolean(), cq1::toString);
            assertEquals("CQ-1", cq1.path("result").path("structuredContent").path("id").asText());
            assertTrue(cq1.path("result").path("structuredContent").path("created").asBoolean());

            req.println("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"list_competency_questions\",\"arguments\":{}}}");
            JsonNode list1 = JSON.readTree(resp.readLine());
            assertFalse(list1.path("result").path("isError").asBoolean(), list1::toString);
            assertEquals(1, list1.path("result").path("structuredContent").path("count").asInt());
            assertEquals(0, list1.path("result").path("structuredContent").path("skipped").size());

            req.println("{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"add_competency_question\",\"arguments\":{"
                    + "\"text\":\"Second\","
                    + "\"query\":\"SELECT ?x WHERE { ?x a <https://example.org/stdio#Animal> }\"}}}");
            JsonNode cq2 = JSON.readTree(resp.readLine());
            assertFalse(cq2.path("result").path("isError").asBoolean(), cq2::toString);
            assertEquals("CQ-2", cq2.path("result").path("structuredContent").path("id").asText());
            assertTrue(cq2.path("result").path("structuredContent").path("created").asBoolean());
            assertTrue(Files.readString(project.resolve("sparql/CQ-1.rq")).contains("Which dogs?"));

            req.println("{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"add_competency_question\",\"arguments\":{"
                    + "\"id\":\"CQ:1\",\"text\":\"Colon\",\"query\":\"SELECT ?x WHERE { ?x a <https://example.org/stdio#Dog> }\"}}}");
            JsonNode cqColon = JSON.readTree(resp.readLine());
            assertFalse(cqColon.path("result").path("isError").asBoolean(), cqColon::toString);
            req.println("{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"add_competency_question\",\"arguments\":{"
                    + "\"id\":\"CQ_1\",\"text\":\"Underscore\",\"query\":\"SELECT ?x WHERE { ?x a <https://example.org/stdio#Animal> }\"}}}");
            JsonNode cqUnder = JSON.readTree(resp.readLine());
            assertFalse(cqUnder.path("result").path("isError").asBoolean(), cqUnder::toString);
            assertFalse(cqColon.path("result").path("structuredContent").path("path").asText()
                    .equals(cqUnder.path("result").path("structuredContent").path("path").asText()));

            req.println("{\"jsonrpc\":\"2.0\",\"id\":13,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"list_competency_questions\",\"arguments\":{}}}");
            JsonNode list2 = JSON.readTree(resp.readLine());
            assertEquals(4, list2.path("result").path("structuredContent").path("count").asInt());

            req.println("{\"jsonrpc\":\"2.0\",\"id\":14,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"remove_competency_question\",\"arguments\":{\"id\":\"CQ-1\"}}}");
            JsonNode rem1 = JSON.readTree(resp.readLine());
            assertFalse(rem1.path("result").path("isError").asBoolean(), rem1::toString);
            assertTrue(rem1.path("result").path("structuredContent").path("removed").asBoolean());
            assertEquals("robot-sparql-dir",
                    rem1.path("result").path("structuredContent").path("convention").asText());
            assertFalse(Files.exists(project.resolve("sparql/CQ-1.rq")));

            req.println("{\"jsonrpc\":\"2.0\",\"id\":15,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"list_competency_questions\",\"arguments\":{}}}");
            JsonNode list3 = JSON.readTree(resp.readLine());
            assertEquals(3, list3.path("result").path("structuredContent").path("count").asInt());

            clientOutput.close();
            server.join(5_000L);
            if (failure.get() != null) {
                throw new AssertionError(failure.get());
            }
            assertEquals(0, exit.get());
        } finally {
            if (prevHome == null) {
                System.clearProperty("user.home");
            } else {
                System.setProperty("user.home", prevHome);
            }
        }
    }
}
