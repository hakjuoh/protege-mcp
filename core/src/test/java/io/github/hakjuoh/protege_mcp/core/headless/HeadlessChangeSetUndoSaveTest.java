package io.github.hakjuoh.protege_mcp.core.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;

class HeadlessChangeSetUndoSaveTest {

    private static final int MAX_IN = 1_048_576;
    private static final int MAX_OUT = 8_388_608;

    @TempDir
    Path temp;

    @Test
    void fullChangeSetCommitUndoRedoAndVerifiedSaveLifecycle() throws Exception {
        Path project = Files.createDirectories(temp.resolve("lifecycle"));
        Path policy = writeProject(project, "lifecycle");
        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.fixed(Instant.parse("2026-08-01T00:00:00Z"), ZoneOffset.UTC));

        Map<String, Object> surface = service.execute(
                HeadlessToolCatalog.SURFACE_TOOL, Map.of(),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, surface.get("undo"));

        Map<String, Object> preview = service.execute(
                "preview_change_set",
                Map.of("operations", List.of(
                        Map.of("op", "add", "axiom_type", "declaration",
                                "entity", "https://example.org/root#Widget", "entity_type", "class"),
                        Map.of("op", "add", "axiom_type", "subclass_of",
                                "sub", "https://example.org/root#Widget",
                                "super", "http://www.w3.org/2002/07/owl#Thing"),
                        Map.of("op", "add", "axiom_type", "annotation_assertion",
                                "subject", "https://example.org/root#Widget",
                                "property", "http://www.w3.org/2000/01/rdf-schema#label",
                                "value", "Widget"))),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, preview.get("committable"));
        String csId = String.valueOf(preview.get("change_set_id"));

        Map<String, Object> committed = service.execute(
                "commit_change_set",
                Map.of("change_set_id", csId, "expected_revision", preview.get("base_revision")),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, committed.get("committed"));
        assertEquals(3, ((Number) committed.get("applied_changes")).intValue());
        assertEquals(1, ((Number) committed.get("undo_depth")).intValue());
        assertEquals(Boolean.TRUE, committed.get("can_undo"));
        assertEquals(Boolean.FALSE, committed.get("can_redo"));
        assertEquals(Boolean.TRUE, committed.get("dirty"));

        // Double commit fails closed.
        HeadlessExecutionException doubleCommit = assertThrows(HeadlessExecutionException.class, () ->
                service.execute("commit_change_set",
                        Map.of("change_set_id", csId, "expected_revision", committed.get("new_revision")),
                        HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT));
        assertEquals("change_set_already_committed", doubleCommit.code());

        // Peek undo does not mutate.
        Map<String, Object> peek = service.execute(
                "undo_change", Map.of("peek", true),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, peek.get("peek"));
        assertEquals(Boolean.TRUE, peek.get("can_undo"));
        assertEquals(1, ((Number) peek.get("undo_depth")).intValue());

        // Undo reverts all 3 axioms atomically.
        Map<String, Object> undone = service.execute(
                "undo_change", Map.of(),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, undone.get("undone"));
        assertEquals(-3L, ((Number) undone.get("net_axiom_change")).longValue());
        assertEquals(0, ((Number) undone.get("undo_depth")).intValue());
        assertEquals(Boolean.FALSE, undone.get("can_undo"));
        assertEquals(Boolean.TRUE, undone.get("can_redo"));

        // Redo restores all 3 axioms atomically.
        Map<String, Object> redone = service.execute(
                "redo_change", Map.of(),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, redone.get("redone"));
        assertEquals(3L, ((Number) redone.get("net_axiom_change")).longValue());
        assertEquals(1, ((Number) redone.get("undo_depth")).intValue());

        // Verified atomic save with backup persists changes and clears dirty flag.
        Map<String, Object> saved = service.execute(
                "save_ontology",
                Map.of("verify_round_trip", true, "atomic", true, "backup", true),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, saved.get("saved"));
        assertEquals(Boolean.TRUE, saved.get("verified_round_trip"));
        assertEquals(Boolean.FALSE, saved.get("dirty"));
        assertTrue(Files.exists(project.resolve("ontology.ttl.bak")));
        String diskText = Files.readString(project.resolve("ontology.ttl"));
        assertTrue(diskText.contains("Widget"), diskText);

        // Save outside project root is rejected fail-closed.
        HeadlessExecutionException escape = assertThrows(HeadlessExecutionException.class, () ->
                service.execute("save_ontology", Map.of("path", "../escape.ttl"),
                        HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT));
        assertEquals("path_outside_project", escape.code());
    }

    @Test
    void templatePreviewCommitUndoAndSourceDriftDetection() throws Exception {
        Path project = Files.createDirectories(temp.resolve("template-lifecycle"));
        Path policy = writeProject(project, "template-lifecycle");
        Path template = project.resolve("terms.tsv");
        Files.writeString(template, """
                # prefix ex: <https://example.org/root#>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent
                ID\tA rdfs:label\tSC %
                ex:Sensor\tSensor\towl:Thing
                ex:Actuator\tActuator\towl:Thing
                """, StandardCharsets.UTF_8);

        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.systemUTC());

        Map<String, Object> preview1 = service.execute(
                "preview_ontology_template",
                Map.of("source", "terms.tsv"),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, preview1.get("committable"));
        String cs1 = String.valueOf(preview1.get("change_set_id"));

        // Mutating the template file on disk causes commit and rebase to fail closed.
        Files.writeString(template, """
                # prefix ex: <https://example.org/root#>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent
                ID\tA rdfs:label\tSC %
                ex:Sensor\tModified Sensor\towl:Thing
                """, StandardCharsets.UTF_8);
        HeadlessExecutionException driftCommit = assertThrows(HeadlessExecutionException.class, () ->
                service.execute("commit_change_set",
                        Map.of("change_set_id", cs1, "expected_revision", preview1.get("base_revision")),
                        HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT));
        assertEquals("template_source_conflict", driftCommit.code());

        HeadlessExecutionException driftRebase = assertThrows(HeadlessExecutionException.class, () ->
                service.execute("rebase_change_set",
                        Map.of("change_set_id", cs1),
                        HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT));
        assertEquals("template_source_conflict", driftRebase.code());

        // Fresh preview on updated file commits atomically and reverts in one undo step.
        Map<String, Object> preview2 = service.execute(
                "preview_ontology_template",
                Map.of("source", "terms.tsv"),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, preview2.get("committable"));
        Map<String, Object> committed = service.execute(
                "commit_change_set",
                Map.of("change_set_id", preview2.get("change_set_id"),
                        "expected_revision", preview2.get("base_revision")),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, committed.get("committed"));
        assertTrue(((Number) committed.get("applied_changes")).intValue() >= 2);

        Map<String, Object> undone = service.execute(
                "undo_change", Map.of(),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, undone.get("undone"));
        assertTrue(((Number) undone.get("net_axiom_change")).longValue() < 0);
    }

    @Test
    void revisionConflictRebaseAndDiscardFlow() throws Exception {
        Path project = Files.createDirectories(temp.resolve("rebase-flow"));
        Path policy = writeProject(project, "rebase-flow");
        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.systemUTC());

        Map<String, Object> previewA = service.execute(
                "preview_change_set",
                Map.of("operations", List.of(
                        Map.of("op", "add", "axiom_type", "declaration",
                                "entity", "https://example.org/root#Alpha", "entity_type", "class"),
                        Map.of("op", "add", "axiom_type", "annotation_assertion",
                                "subject", "https://example.org/root#Alpha",
                                "property", "http://www.w3.org/2000/01/rdf-schema#label",
                                "value", "Alpha"))),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        Map<String, Object> previewB = service.execute(
                "preview_change_set",
                Map.of("operations", List.of(
                        Map.of("op", "add", "axiom_type", "declaration",
                                "entity", "https://example.org/root#Beta", "entity_type", "class"),
                        Map.of("op", "add", "axiom_type", "annotation_assertion",
                                "subject", "https://example.org/root#Beta",
                                "property", "http://www.w3.org/2000/01/rdf-schema#label",
                                "value", "Beta"))),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);

        // Commit A advances session revision.
        service.execute("commit_change_set",
                Map.of("change_set_id", previewA.get("change_set_id"),
                        "expected_revision", previewA.get("base_revision")),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);

        // Committing B at stale revision fails with revision_conflict.
        HeadlessExecutionException conflict = assertThrows(HeadlessExecutionException.class, () ->
                service.execute("commit_change_set",
                        Map.of("change_set_id", previewB.get("change_set_id"),
                                "expected_revision", previewB.get("base_revision")),
                        HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT));
        assertEquals("revision_conflict", conflict.code());

        // Rebase B creates a fresh preview at the new revision and succeeds.
        Map<String, Object> rebased = service.execute(
                "rebase_change_set",
                Map.of("change_set_id", previewB.get("change_set_id")),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, rebased.get("rebased"));
        assertEquals(Boolean.TRUE, rebased.get("resolution_verified"));
        assertEquals(Boolean.TRUE, rebased.get("committable"));
        assertNotEquals(previewB.get("change_set_id"), rebased.get("change_set_id"));

        Map<String, Object> committedB = service.execute(
                "commit_change_set",
                Map.of("change_set_id", rebased.get("change_set_id"),
                        "expected_revision", rebased.get("base_revision")),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, committedB.get("committed"));

        // Discard original stale preview B.
        Map<String, Object> discarded = service.execute(
                "discard_change_set",
                Map.of("change_set_id", previewB.get("change_set_id")),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, discarded.get("discarded"));
    }

    @Test
    void loadOntologyWithMissingImportsWarnSucceedsOnPartialCheckout(@TempDir Path tempDir) throws Exception {
        Path policy = tempDir.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: partial-imports
                root_ontology: https://example.org/partial
                workspace:
                  files: [partial.ttl]
                  ontologies:
                    - iri: https://example.org/partial
                      documents: [partial.ttl]
                reasoning:
                  reasoner: HermiT
                  owl_profile: DL
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("partial.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ex: <https://example.org/partial#> .
                <https://example.org/partial> a owl:Ontology ;
                  owl:imports <https://example.org/missing-remote.owl> .
                ex:Sensor a owl:Class ;
                  rdfs:label "Sensor" .
                """, StandardCharsets.UTF_8);

        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.systemUTC());
        Map<String, Object> loaded = service.execute(
                "load_ontology",
                Map.of("source", "partial.ttl", "missing_imports", "warn"),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals("https://example.org/partial", loaded.get("active_ontology"));
        assertTrue(((Number) loaded.get("loaded_axioms")).intValue() >= 2);
        assertEquals(List.of("https://example.org/missing-remote.owl"),
                loaded.get("unresolved_imports"));
    }

    @Test
    void invalidPolicySurfacesConcreteIssuesInErrorMessage(@TempDir Path tempDir) throws Exception {
        Path policy = tempDir.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: broken
                root_ontology: https://example.org/broken
                interoperability:
                  profile: https://example.org/wrong-profile
                  root_artifact: missing.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.1}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                """, StandardCharsets.UTF_8);

        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.systemUTC());
        HeadlessExecutionException ex = assertThrows(HeadlessExecutionException.class,
                () -> service.execute("summarize_ontology", Map.of(),
                        HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT));
        assertEquals("policy_invalid", ex.code());
        assertTrue(ex.getMessage().contains("schema_invalid"),
                "Expected concrete issue code in error message, got: " + ex.getMessage());
    }

    @Test
    void headlessSupportsInversePropertyNestedAnnotationsAndExtendedSaveFormats(@TempDir Path tempDir)
            throws Exception {
        Path policy = writeProject(tempDir, "extended-save-test");
        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.systemUTC());

        // 1. Stage + commit inverse(P) and multi-level nested axiom annotations
        Map<String, Object> preview = service.execute("preview_change_set", Map.of(
                "operations", List.of(
                        Map.of("op", "add", "axiom_type", "declaration",
                                "entity", "https://example.org/root#hasPart", "entity_type", "object_property"),
                        Map.of("op", "add", "axiom_type", "declaration",
                                "entity", "https://example.org/root#partOf", "entity_type", "object_property"),
                        Map.of("op", "add", "axiom_type", "sub_object_property_of",
                                "property", "inverse https://example.org/root#hasPart",
                                "super_property", "https://example.org/root#partOf",
                                "annotations", List.of(Map.of(
                                        "property", "rdfs:comment",
                                        "value", "L1 note",
                                        "annotations", List.of(Map.of(
                                                "property", "rdfs:comment",
                                                "value", "L2 provenance"))))))),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, preview.get("committable"), () -> preview.toString());
        service.execute("commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision")),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);

        // 2. Round-trip verified save in JSON-LD and N-Triples
        Map<String, Object> jsonld = service.execute("save_ontology", Map.of(
                "path", "out.jsonld",
                "verify_round_trip", true),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, jsonld.get("saved"));
        assertEquals(Boolean.TRUE, jsonld.get("verified_round_trip"));
        assertTrue(Files.readString(tempDir.resolve("out.jsonld")).contains("hasPart"));

        Map<String, Object> nt = service.execute("save_ontology", Map.of(
                "path", "out.nt",
                "verify_round_trip", true),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, nt.get("saved"));
        assertEquals(Boolean.TRUE, nt.get("verified_round_trip"));
        assertTrue(Files.readString(tempDir.resolve("out.nt")).contains("hasPart"));

        // 3. Write-only LaTeX, DL syntax, KRSS2 export with lossy_format_warning
        for (String[] pair : new String[][] {
                {"out.tex", "latex"}, {"out.dl", "dl_syntax"}, {"out.krss2", "krss2"}}) {
            Map<String, Object> exported = service.execute("save_ontology", Map.of(
                    "path", pair[0],
                    "format", pair[1]),
                    HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT);
            assertEquals(Boolean.TRUE, exported.get("saved"), pair[1]);
            assertNotNull(exported.get("lossy_format_warning"), pair[1]);
            assertTrue(Files.size(tempDir.resolve(pair[0])) > 0, pair[1]);
        }

        // 4. Write-only format refuses verify_round_trip=true and on_lossy=fail
        assertThrows(HeadlessExecutionException.class, () -> service.execute("save_ontology", Map.of(
                "path", "out-verified.tex",
                "format", "latex",
                "verify_round_trip", true),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT));
        assertThrows(HeadlessExecutionException.class, () -> service.execute("save_ontology", Map.of(
                "path", "out-strict.tex",
                "format", "latex",
                "on_lossy", "fail"),
                HeadlessToolService.DEFAULT_CAPABILITIES, MAX_IN, MAX_OUT));
    }

    private static Path writeProject(Path root, String projectId) throws Exception {
        Path policy = root.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: %s
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                reasoning:
                  reasoner: HermiT
                  owl_profile: DL
                validation:
                  required_stages: [reasoner, profile, governance, structural]
                  fail_on: error
                """.formatted(projectId), StandardCharsets.UTF_8);
        Files.writeString(root.resolve("ontology.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ex: <https://example.org/root#> .
                <https://example.org/root> a owl:Ontology .
                ex:Root a owl:Class ;
                  rdfs:label "Root" .
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.3/context",
                  "@graph": [
                    {"@id":"ro-crate-metadata.json","@type":"CreativeWork",
                     "about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.3"}},
                    {"@id":"./","@type":"Dataset","name":"Headless ChangeSet test project",
                     "description":"Test project.","datePublished":"2026-07-15",
                     "license":"https://www.apache.org/licenses/LICENSE-2.0","identifier":"%s",
                     "conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"},
                     "mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                    {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                     "@type":["CreativeWork","Profile"],"name":"Protégé MCP project profile"},
                    {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle",
                     "about":{"@id":"https://example.org/root"}},
                    {"@id":"https://example.org/root","@type":"Dataset",
                     "conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """.formatted(projectId), StandardCharsets.UTF_8);
        return policy;
    }
}
