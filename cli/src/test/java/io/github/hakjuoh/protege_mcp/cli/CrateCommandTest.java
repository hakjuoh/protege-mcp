package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/** CLI {@code crate generate} including first-run bootstrap (catches B3). */
class CrateCommandTest {

    private static final String ROOT_IRI = "https://example.org/cli-crate";
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path temp;

    @Test
    void firstRunGenerateWritesWithoutPreexistingManifest() throws Exception {
        Path policy = fixture(true);
        // No ro-crate-metadata.json exists yet: bootstrap must tolerate that.
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")));

        Invocation invocation = run("crate", "generate", "--project", policy.toString(),
                "--ontology", temp.resolve("root.ttl").toString(),
                "--created-at", "2026-12-23", "--write", "--no-network", "--no-external");

        assertEquals(0, invocation.exit(),
                () -> "stdout: " + invocation.out() + " stderr: " + invocation.err());
        Map<String, Object> result = json(invocation.out());
        assertEquals(true, result.get("valid"));
        assertEquals(true, result.get("wrote"));
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-metadata.json")));
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-preview.html")));
    }

    @Test
    void previewWritesNothing() throws Exception {
        Path policy = fixture(true);
        Invocation invocation = run("crate", "generate", "--project", policy.toString(),
                "--ontology", temp.resolve("root.ttl").toString());
        assertEquals(0, invocation.exit(), invocation::err);
        Map<String, Object> result = json(invocation.out());
        assertEquals(true, result.get("valid"));
        assertEquals(false, result.get("wrote"));
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")));
    }

    @Test
    void unoptedInPolicyIsRefused() throws Exception {
        Path policy = fixture(false);
        Invocation invocation = run("crate", "generate", "--project", policy.toString(),
                "--ontology", temp.resolve("root.ttl").toString());
        assertEquals(2, invocation.exit(), invocation::err);
        assertEquals(false, json(invocation.out()).get("opt_in"));
    }

    private Path fixture(boolean optedIn) throws IOException {
        Files.writeString(temp.resolve("root.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\n"
                        + "<" + ROOT_IRI + "> a owl:Ontology ; owl:versionIRI <"
                        + ROOT_IRI + "/1.0.0> .\n"
                        + "<" + ROOT_IRI + "#Term> a owl:Class ; rdfs:label \"Term\"@en .\n");
        Path policy = temp.resolve("project.yaml");
        Files.writeString(policy, "plugin_version: '>=0.9.0'\n"
                + "project_id: cli-crate-test\n"
                + "root_ontology: " + ROOT_IRI + "\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  ro_crate: " + optedIn + "\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: root.ttl\n"
                + "  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.1}\n"
                + "  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}\n"
                + "validation:\n"
                + "  required_stages: [interoperability, profile]\n"
                + "  fail_on: error\n");
        return policy;
    }

    private Invocation run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = Main.run(args, new PrintStream(out), new PrintStream(err));
        return new Invocation(exit, out.toString(StandardCharsets.UTF_8),
                err.toString(StandardCharsets.UTF_8));
    }

    private static Map<String, Object> json(String value) throws IOException {
        return JSON.readValue(value, new TypeReference<LinkedHashMap<String, Object>>() { });
    }

    private record Invocation(int exit, String out, String err) {
    }
}
