package io.github.hakjuoh.protege_mcp.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectPolicyPipelineFieldsTest {

    private static String policyHeader() {
        return """
                plugin_version: '>=0.9.0'
                project_id: test-pipeline
                root_ontology: http://example.org/ont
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
                """;
    }

    private static String minimalRoCrate() {
        return """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    {"@id": "ro-crate-metadata.json", "@type": "CreativeWork", "about": {"@id": "./"}, "conformsTo": {"@id": "https://w3id.org/ro/crate/1.1"}},
                    {"@id": "./", "@type": "Dataset", "name": "Test Pipeline", "description": "Test", "datePublished": "2026-12-09", "license": "https://www.apache.org/licenses/LICENSE-2.0", "identifier": "test-pipeline", "conformsTo": [{"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"}], "mainEntity": {"@id": "ontology.ttl"}, "hasPart": [{"@id": "ontology.ttl"}]},
                    {"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9", "@type": "CreativeWork", "name": "Profile"},
                    {"@id": "ontology.ttl", "@type": "File", "encodingFormat": "text/turtle", "about": {"@id": "http://example.org/ont"}},
                    {"@id": "http://example.org/ont", "@type": "Dataset", "conformsTo": {"@id": "https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """;
    }

    @Test
    void acceptsValidConflictSuitesAndCqs(@TempDir Path dir) throws Exception {
        Path policyDir = Files.createDirectories(dir.resolve(".protege-mcp"));
        Files.createDirectories(dir.resolve("data"));
        Files.createDirectories(dir.resolve("shacl"));
        Files.createDirectories(dir.resolve("cqs"));
        Files.writeString(dir.resolve("ontology.ttl"), "@prefix : <http://example.org/ont#> .\n");
        Files.writeString(dir.resolve("data/conflict-disjoint.ttl"),
                "@prefix : <http://example.org/ont#> .\n");
        Files.writeString(dir.resolve("shacl/shapes.ttl"),
                "@prefix sh: <http://www.w3.org/ns/shacl#> .\n");
        Files.writeString(dir.resolve("cqs/cq1.rq"), "SELECT ?x WHERE { ?x a ?y }\n");
        Files.writeString(dir.resolve("ro-crate-metadata.json"), minimalRoCrate());

        Path policyFile = policyDir.resolve("project.yaml");
        Files.writeString(policyFile, policyHeader() + """
                validation:
                  required_stages: [interoperability, structural, cqs, conflict_suites]
                  competency_questions:
                    convention: robot-sparql-dir
                    path: cqs
                    tier: provisional
                    graph_mode: both
                  conflict_suites:
                    suites:
                      - id: disjoint-conflict
                        description: Disjoint class violation must fail HermiT
                        path: data/conflict-disjoint.ttl
                        tier: release
                        expected_failure: inconsistent
                        shacl_paths: [shacl/shapes.ttl]
                        private_data: true
                """);

        ProjectPolicy loaded = ProjectPolicyLoader.load(policyFile, dir.resolve("ontology.ttl"),
                null, List.of(), true);
        assertTrue(loaded.valid(), () -> "Expected valid policy, got issues: " + loaded.issues());
        assertTrue(loaded.assets().containsKey("conflict_suites"));
        assertTrue(loaded.assets().containsKey("conflict_shacl"));

        @SuppressWarnings("unchecked")
        Map<String, Object> validation = (Map<String, Object>) loaded.effective().get("validation");
        @SuppressWarnings("unchecked")
        Map<String, Object> cqs = (Map<String, Object>) validation.get("competency_questions");
        assertEquals("provisional", cqs.get("tier"));
        assertEquals("both", cqs.get("graph_mode"));
    }

    @Test
    void rejectsPathTraversalAndDuplicateConflictSuiteIds(@TempDir Path dir) throws Exception {
        Path policyDir = Files.createDirectories(dir.resolve(".protege-mcp"));
        Files.createDirectories(dir.resolve("data"));
        Files.writeString(dir.resolve("ontology.ttl"), "");
        Files.writeString(dir.resolve("data/a.ttl"), "");
        Files.writeString(dir.resolve("ro-crate-metadata.json"), minimalRoCrate());
        Path policyFile = policyDir.resolve("project.yaml");
        Files.writeString(policyFile, policyHeader() + """
                validation:
                  conflict_suites:
                    suites:
                      - id: dup
                        path: ../outside.ttl
                        expected_failure: inconsistent
                      - id: dup
                        path: data/a.ttl
                        expected_failure: inconsistent
                """);

        ProjectPolicy loaded = ProjectPolicyLoader.load(policyFile, dir.resolve("ontology.ttl"),
                null, List.of(), true);
        assertFalse(loaded.valid());
    }

    @Test
    void rejectsSymlinkEscapeInConflictSuite(@TempDir Path dir) throws Exception {
        Path project = Files.createDirectories(dir.resolve("proj"));
        Path policyDir = Files.createDirectories(project.resolve(".protege-mcp"));
        Files.createDirectories(project.resolve("data"));
        Files.writeString(project.resolve("ontology.ttl"), "");
        Files.writeString(project.resolve("ro-crate-metadata.json"), minimalRoCrate());
        Path outside = Files.writeString(dir.resolve("outside.ttl"), "secret");
        Path link = project.resolve("data/escape.ttl");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (UnsupportedOperationException | SecurityException e) {
            Assumptions.assumeTrue(false, "symlinks unsupported: " + e.getMessage());
            return;
        }

        Path policyFile = policyDir.resolve("project.yaml");
        Files.writeString(policyFile, policyHeader() + """
                validation:
                  conflict_suites:
                    suites:
                      - id: escape-suite
                        path: data/escape.ttl
                        expected_failure: inconsistent
                """);

        ProjectPolicy loaded = ProjectPolicyLoader.load(policyFile, project.resolve("ontology.ttl"),
                null, List.of(), true);
        assertFalse(loaded.valid());
    }
}
