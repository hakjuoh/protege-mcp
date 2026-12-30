package io.github.hakjuoh.protege_mcp.sssom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;

import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.api.SssomToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessExecutionException;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

class SssomAlignmentTriageServiceTest {

    private static final String NS = "https://example.org/";

    @TempDir
    Path temporary;

    @Test
    void stagingPreservesInvalidCandidatesAndPreviewIsPermutationInvariant() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("perm")).toRealPath();
        Path canonicalPath = project.resolve(".protege-mcp/mappings.sssom.tsv");
        Path candidatesPath = project.resolve(
                SssomAlignmentTriageService.deriveSiblingPath(Path.of(".protege-mcp/mappings.sssom.tsv")));
        assertEquals(project.resolve(".protege-mcp/mapping-candidates.sssom.tsv"), candidatesPath);

        SssomMappingStore canonicalStore = new SssomMappingStore(project, canonicalPath);
        SssomMappingStore candidateStore = new SssomMappingStore(project, candidatesPath);
        SssomValidationPolicy policy = strictPolicy();
        SssomEntityIndex entities = new SssomEntityIndex(
                Set.of(NS + "A", NS + "B1", NS + "B2", NS + "C", NS + "D", NS + "E",
                        NS + "Dep", NS + "Fresh", NS + "X", NS + "Y", NS + "W1", NS + "W2", NS + "Z"),
                Set.of(NS + "Dep"));

        List<Map<String, String>> rows = List.of(
                // Group 1: confidence beats everything
                row("ex:id-low", NS + "A", "owl:equivalentClass", NS + "B2", "0.70"),
                row("ex:id-high", NS + "A", "skos:closeMatch", NS + "B1", "0.95"),
                // Group 2 (tie confidence=0.80): specificity rank 4 (exactMatch) > 3 (closeMatch)
                row("ex:id-close", NS + "C", "skos:closeMatch", NS + "E", "0.80"),
                row("ex:id-exact", NS + "C", "skos:exactMatch", NS + "D", "0.80"),
                // Group 3 (tie confidence & specificity): deprecation score 2 (no Dep) > 1 (Dep)
                row("ex:id-dep", NS + "Dep", "skos:exactMatch", NS + "X", "0.85"),
                row("ex:id-fresh", NS + "Fresh", "skos:exactMatch", NS + "X", "0.85"),
                // Group 4 (tie conf, spec, dep=2, different objects lexicographically on same subject)
                row("ex:id-lex-2", NS + "Y", "skos:exactMatch", NS + "W2", "0.60"),
                row("ex:id-lex-1", NS + "Y", "skos:exactMatch", NS + "W1", "0.60"),
                // Invalid: self-mapping & negated row preserved in staging without failing stage
                row("ex:id-self", NS + "X", "skos:exactMatch", NS + "X", "0.99"),
                negatedRow("ex:id-neg", NS + "C", "skos:exactMatch", NS + "Z", "0.99"));

        // Stage original order -> preview
        Files.createDirectories(candidatesPath.getParent());
        String emptyCandRev = candidateStore.read(policy, entities).mappingRevision();
        Map<String, Object> metadata = Map.of("mapping_set_id", NS + "set",
                "license", "https://creativecommons.org/licenses/by/4.0/");
        Map<String, Object> staged = SssomAlignmentTriageService.stage(candidateStore, emptyCandRev,
                null, rows, metadata, Map.of("ex", NS),
                SssomMappingStore.ImportMode.REPLACE, policy, entities,
                SssomMappingStore.MutationGuard.none());
        assertSchema("stage_mapping_candidates", staged);
        assertEquals(true, staged.get("committed"));
        assertFalse(Files.exists(canonicalPath));

        Map<String, Object> preview1 = SssomAlignmentTriageService.preview(
                canonicalStore, candidateStore, policy, entities, 50, 20);
        assertSchema("preview_mapping_triage", preview1);

        // Shuffle rows and restage cleanly -> identical recommendation and conflict sets
        List<Map<String, String>> shuffled = new ArrayList<>(rows);
        Collections.reverse(shuffled);
        String revAfterFirst = (String) staged.get("candidate_revision");
        Map<String, Object> restaged = SssomAlignmentTriageService.stage(candidateStore,
                revAfterFirst, null, shuffled, metadata, Map.of("ex", NS),
                SssomMappingStore.ImportMode.REPLACE, policy, entities,
                SssomMappingStore.MutationGuard.none());
        assertSchema("stage_mapping_candidates", restaged);

        Map<String, Object> preview2 = SssomAlignmentTriageService.preview(
                canonicalStore, candidateStore, policy, entities, 50, 20);
        assertEquals(preview1.get("recommended_accept"), preview2.get("recommended_accept"));
        assertEquals(preview1.get("conflict_groups"), preview2.get("conflict_groups"));
        assertEquals(preview1.get("deferred"), preview2.get("deferred"));
        assertEquals(preview1.get("blocked_invalid"), preview2.get("blocked_invalid"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> recommended = (List<Map<String, Object>>) preview1.get("recommended_accept");
        List<String> recommendedIds = recommended.stream()
                .map(item -> String.valueOf(item.get("mapping_id"))).toList();
        // Every candidate here belongs to a conflict group, so none is recommended outright: a group's
        // top-ranked candidate is only the DEFAULT of the curator's choice and is surfaced inside the group.
        assertEquals(List.of(), recommendedIds);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) preview1.get("conflict_groups");
        assertEquals(4, groups.size());
        assertEquals(Set.of("ex:id-high", "ex:id-fresh", "ex:id-exact", "ex:id-lex-1"),
                groups.stream().map(g -> String.valueOf(g.get("winner_mapping_id")))
                        .collect(java.util.stream.Collectors.toSet()),
                "the contested winners are still reachable, as each group's default");
        Map<String, Object> prompt = (Map<String, Object>) groups.get(0).get("ask_user_choice_prompt");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> options = (List<Map<String, Object>>) prompt.get("options");
        assertTrue(options.size() >= 3 && options.size() <= 10);
        assertEquals("ex:id-high", prompt.get("default_option"));
        assertEquals("defer", options.get(options.size() - 1).get("id"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> blocked = (List<Map<String, Object>>) preview1.get("blocked_invalid");
        Set<String> blockedIds = blocked.stream()
                .map(item -> String.valueOf(item.get("mapping_id")))
                .collect(java.util.stream.Collectors.toSet());
        assertEquals(Set.of("ex:id-self", "ex:id-neg"), blockedIds);
    }

    @Test
    void commitEnforcesDualCasAndAtomicallyPromotesAndCleanlyRetainsDeferred() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("commit")).toRealPath();
        Path canonicalPath = project.resolve(".protege-mcp/mappings.sssom.tsv");
        Path candidatesPath = project.resolve(".protege-mcp/mapping-candidates.sssom.tsv");
        Files.createDirectories(canonicalPath.getParent());

        SssomMappingStore canonicalStore = new SssomMappingStore(project, canonicalPath);
        SssomMappingStore candidateStore = new SssomMappingStore(project, candidatesPath);
        SssomValidationPolicy policy = strictPolicy();
        SssomEntityIndex entities = new SssomEntityIndex(
                Set.of(NS + "A", NS + "B", NS + "C", NS + "D", NS + "E"), Set.of());

        String canonicalRev = canonicalStore.read(policy, entities).mappingRevision();
        String candRev = candidateStore.read(policy, entities).mappingRevision();
        Map<String, Object> metadata = Map.of("mapping_set_id", NS + "set",
                "license", "https://creativecommons.org/licenses/by/4.0/");
        Map<String, Object> staged = SssomAlignmentTriageService.stage(candidateStore, candRev,
                null,
                List.of(
                        row("ex:c1", NS + "A", "skos:exactMatch", NS + "B", "0.95"),
                        row("ex:c2", NS + "A", "skos:exactMatch", NS + "C", "0.80"),
                        row("ex:c3", NS + "D", "skos:closeMatch", NS + "E", "0.90")),
                metadata, Map.of("ex", NS),
                SssomMappingStore.ImportMode.REPLACE, policy, entities,
                SssomMappingStore.MutationGuard.none());
        String stagedRev = (String) staged.get("candidate_revision");

        // Stale mapping revision or candidate revision rejected cleanly without mutation
        SssomStoreException staleCand = assertThrows(SssomStoreException.class,
                () -> SssomAlignmentTriageService.commit(canonicalStore, candidateStore,
                        canonicalRev, candRev, List.of("ex:c1"), List.of(),
                        Map.of(), Map.of(), policy, entities, SssomMappingStore.MutationGuard.none()));
        assertEquals("candidate_revision_conflict", staleCand.code());
        assertTrue(staleCand.effectsPrevented());

        SssomStoreException staleCanonical = assertThrows(SssomStoreException.class,
                () -> SssomAlignmentTriageService.commit(canonicalStore, candidateStore,
                        "sha256:" + "0".repeat(64), stagedRev, List.of("ex:c1"), List.of(),
                        Map.of(), Map.of(), policy, entities, SssomMappingStore.MutationGuard.none()));
        assertEquals("mapping_revision_conflict", staleCanonical.code());
        assertTrue(staleCanonical.effectsPrevented());

        // Attempting to promote two conflicting exactMatch rows fails validation BEFORE writes
        SssomStoreException invalidPromote = assertThrows(SssomStoreException.class,
                () -> SssomAlignmentTriageService.commit(canonicalStore, candidateStore,
                        canonicalRev, stagedRev, List.of("ex:c1", "ex:c2"), List.of(),
                        Map.of(), Map.of(), policy, entities, SssomMappingStore.MutationGuard.none()));
        assertEquals("mapping_validation_failed", invalidPromote.code());
        assertFalse(Files.exists(canonicalPath));

        // Promote c1, reject c2, leave c3 staged
        Map<String, Object> committed = SssomAlignmentTriageService.commit(canonicalStore,
                candidateStore, canonicalRev, stagedRev,
                List.of("ex:c1"), List.of("ex:c2"), Map.of(), Map.of(), policy, entities,
                SssomMappingStore.MutationGuard.none());
        assertSchema("commit_mapping_triage", committed);
        assertEquals(true, committed.get("committed"));
        assertEquals(1, committed.get("promoted_count"));
        assertEquals(1, committed.get("rejected_count"));
        assertEquals(1, committed.get("remaining_candidate_count"));
        assertEquals(1, committed.get("canonical_record_count"));
        assertNotEquals(canonicalRev, committed.get("mapping_revision"));
        assertNotEquals(stagedRev, committed.get("candidate_revision"));
        assertEquals(1, canonicalStore.read(policy, entities).recordCount());
        assertEquals(1, candidateStore.read(policy, entities).recordCount());
        assertEquals("ex:c3", candidateStore.read(policy, entities)
                .validation().document().records().get(0).mappingId());
    }

    @Test
    void directionalCycleConflictsAppearInConflictGroupsAndPolicyCandidatePathWorks() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("policy-path")).toRealPath();
        writeMinimalProjectAssets(project);
        Path policyFile = project.resolve(".protege-mcp/project.yaml");
        Files.createDirectories(policyFile.getParent());
        Files.writeString(policyFile, "plugin_version: '>=0.9.0'\n"
                + "project_id: triage-test\n"
                + "root_ontology: https://example.org/root\n"
                + "project_root: .\n"
                + "prefixes:\n"
                + "  ex: https://example.org/\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: root.ttl\n"
                + "  metadata:\n"
                + "    path: ro-crate-metadata.json\n"
                + "    format: ro-crate-1.1\n"
                + "  canonicalization:\n"
                + "    algorithm: RDFC-1.0\n"
                + "    hash: SHA-256\n"
                + "    scope: root-ontology\n"
                + "    timeout_ms: 120000\n"
                + "mappings:\n"
                + "  path: .protege-mcp/mappings.sssom.tsv\n"
                + "  candidates_path: .protege-mcp/external-hits.sssom.tsv\n"
                + "validation:\n"
                + "  required_stages: [structural]\n");
        ProjectPolicy loaded = ProjectPolicyLoader.load(policyFile, project.resolve("root.ttl"));
        assertTrue(loaded.valid(), () -> String.valueOf(loaded.issues()));
        assertEquals(".protege-mcp/external-hits.sssom.tsv",
                SssomAlignmentTriageService.configuredCandidateRelativePath(
                        loaded, Path.of(".protege-mcp/mappings.sssom.tsv")));

        Path canonicalPath = project.resolve(".protege-mcp/mappings.sssom.tsv");
        Path candidatesPath = project.resolve(".protege-mcp/external-hits.sssom.tsv");
        SssomMappingStore canonicalStore = new SssomMappingStore(project, canonicalPath);
        SssomMappingStore candidateStore = new SssomMappingStore(project, candidatesPath);
        SssomValidationPolicy policy = strictPolicy();
        SssomEntityIndex entities = new SssomEntityIndex(Set.of(NS + "A", NS + "B"), Set.of());

        String emptyCandRev = candidateStore.read(policy, entities).mappingRevision();
        SssomAlignmentTriageService.stage(candidateStore, emptyCandRev, null,
                List.of(
                        row("ex:edge1", NS + "A", "skos:broadMatch", NS + "B", "0.90"),
                        row("ex:edge2", NS + "B", "skos:broadMatch", NS + "A", "0.70")),
                Map.of("mapping_set_id", NS + "set",
                        "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", NS),
                SssomMappingStore.ImportMode.REPLACE, policy, entities,
                SssomMappingStore.MutationGuard.none());

        Map<String, Object> preview = SssomAlignmentTriageService.preview(
                canonicalStore, candidateStore, policy, entities, 50, 20);
        assertEquals(0, preview.get("recommended_accept_count"),
                "the cycle's winner is contested, so it is not recommended outright");
        assertEquals(1, preview.get("conflict_group_count"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> deferred = (List<Map<String, Object>>) preview.get("deferred");
        assertEquals("competing_directional_cycle", deferred.get(0).get("reason"));
    }

    @Test
    void headlessToolServiceExecutesTriageAndRejectsPolicyOverride() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("headless")).toRealPath();
        writeMinimalProjectAssets(project);
        Path policyFile = project.resolve(".protege-mcp/project.yaml");
        Files.createDirectories(policyFile.getParent());
        Files.writeString(policyFile, "plugin_version: '>=0.9.0'\n"
                + "project_id: triage-test\n"
                + "root_ontology: https://example.org/root\n"
                + "project_root: .\n"
                + "prefixes:\n"
                + "  ex: https://example.org/\n"
                + "  skos: http://www.w3.org/2004/02/skos/core#\n"
                + "  semapv: https://w3id.org/semapv/vocab/\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: root.ttl\n"
                + "  metadata:\n"
                + "    path: ro-crate-metadata.json\n"
                + "    format: ro-crate-1.1\n"
                + "  canonicalization:\n"
                + "    algorithm: RDFC-1.0\n"
                + "    hash: SHA-256\n"
                + "    scope: root-ontology\n"
                + "    timeout_ms: 120000\n"
                + "mappings:\n"
                + "  path: .protege-mcp/mappings.sssom.tsv\n"
                + "validation:\n"
                + "  required_stages: [structural]\n");

        Path matcherTsv = project.resolve("matcher.tsv");
        Files.writeString(matcherTsv,
                "#mapping_set_id: https://example.org/matcher\n"
                        + "#license: https://creativecommons.org/licenses/by/4.0/\n"
                        + "#curie_map:\n"
                        + "#  ex: https://example.org/\n"
                        + "#  skos: http://www.w3.org/2004/02/skos/core#\n"
                        + "#  semapv: https://w3id.org/semapv/vocab/\n"
                        + "mapping_id\tsubject_id\tpredicate_id\tobject_id\tmapping_justification\tconfidence\n"
                        + "ex:m1\tex:A\tskos:exactMatch\tex:B\tsemapv:LexicalMatching\t0.92\n");

        String oldHome = System.getProperty("user.home");
        System.setProperty("user.home", temporary.resolve("home").toString());
        try {
            HeadlessToolService service = new HeadlessToolService(
                    policyFile, new StructuralReasonerFactory(), Clock.systemUTC());
            Map<String, Object> initial = service.execute("preview_mapping_triage", Map.of(),
                    HeadlessToolService.DEFAULT_CAPABILITIES, 65_536, 262_144);
            assertEquals(false, initial.get("candidates_exists"));
            assertTrue(String.valueOf(initial.get("candidates_path"))
                    .endsWith(".protege-mcp/mapping-candidates.sssom.tsv"));
            String candRev = (String) initial.get("candidate_revision");
            String mapRev = (String) initial.get("mapping_revision");

            HeadlessExecutionException overridden = assertThrows(HeadlessExecutionException.class,
                    () -> service.execute("stage_mapping_candidates", Map.of(
                            "candidates_path", ".protege-mcp/override.tsv",
                            "expected_candidate_revision", candRev,
                            "source", "matcher.tsv",
                            "mode", "replace",
                            "confirm", true),
                            HeadlessToolService.DEFAULT_CAPABILITIES, 65_536, 262_144));
            assertEquals("invalid_request", overridden.code());
            assertTrue(overridden.getMessage().contains("cannot be overridden"));

            Map<String, Object> staged = service.execute("stage_mapping_candidates", Map.of(
                    "expected_candidate_revision", candRev,
                    "source", "matcher.tsv",
                    "mode", "replace",
                    "confirm", true),
                    HeadlessToolService.DEFAULT_CAPABILITIES, 65_536, 262_144);
            assertEquals(true, staged.get("committed"));
            String nextCandRev = (String) staged.get("candidate_revision");

            Map<String, Object> preview = service.execute("preview_mapping_triage", Map.of(),
                    HeadlessToolService.DEFAULT_CAPABILITIES, 65_536, 262_144);
            assertEquals(1, preview.get("recommended_accept_count"));

            // Ensure release bundle does not leak or include staged candidate file
            Map<String, Object> release = service.execute("prepare_release", Map.of(
                    "dry_run", true,
                    "created_at", "2026-12-08T00:00:00Z"),
                    HeadlessToolService.DEFAULT_CAPABILITIES, 65_536, 262_144);
            assertFalse(String.valueOf(release).contains("mapping-candidates.sssom.tsv"));

            Map<String, Object> committed = service.execute("commit_mapping_triage", Map.of(
                    "expected_mapping_revision", mapRev,
                    "expected_candidate_revision", nextCandRev,
                    "accept_mapping_ids", List.of("ex:m1"),
                    "confirm", true),
                    HeadlessToolService.DEFAULT_CAPABILITIES, 65_536, 262_144);
            assertEquals(1, committed.get("promoted_count"));
            assertEquals(0, committed.get("remaining_candidate_count"));
            assertEquals(1, committed.get("canonical_record_count"));
        } finally {
            if (oldHome == null) System.clearProperty("user.home");
            else System.setProperty("user.home", oldHome);
        }
    }

    private static void writeMinimalProjectAssets(Path dir) throws Exception {
        Files.writeString(dir.resolve("root.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .\n"
                        + "@prefix ex: <https://example.org/> .\n"
                        + "<https://example.org/root> a owl:Ontology .\n"
                        + "ex:A a owl:Class ; rdfs:label \"A\"@en .\n"
                        + "ex:B a owl:Class ; rdfs:label \"B\"@en .\n");
        Files.writeString(dir.resolve("ro-crate-metadata.json"),
                "{\"@context\":\"https://w3id.org/ro/crate/1.1/context\",\"@graph\":["
                        + "{\"@id\":\"ro-crate-metadata.json\",\"@type\":\"CreativeWork\","
                        + "\"about\":{\"@id\":\"./\"},"
                        + "\"conformsTo\":{\"@id\":\"https://w3id.org/ro/crate/1.1\"}},"
                        + "{\"@id\":\"./\",\"@type\":\"Dataset\","
                        + "\"name\":\"Triage test\",\"description\":\"Triage test\","
                        + "\"datePublished\":\"2026-07-19\",\"license\":\"https://opensource.org/licenses/MIT\","
                        + "\"identifier\":\"triage-test\","
                        + "\"conformsTo\":[{\"@id\":\"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\"}],"
                        + "\"mainEntity\":{\"@id\":\"root.ttl\"},\"hasPart\":{\"@id\":\"root.ttl\"}},"
                        + "{\"@id\":\"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\","
                        + "\"@type\":\"CreativeWork\",\"name\":\"Project profile\"},"
                        + "{\"@id\":\"root.ttl\",\"@type\":\"File\",\"encodingFormat\":\"text/turtle\","
                        + "\"about\":{\"@id\":\"https://example.org/root\"}},"
                        + "{\"@id\":\"https://example.org/root\",\"@type\":\"Dataset\","
                        + "\"conformsTo\":{\"@id\":\"https://www.w3.org/TR/owl2-overview/\"}}]}");
    }

    private static SssomValidationPolicy strictPolicy() {
        return new SssomValidationPolicy(
                Set.of(), Set.of(), Set.of(), false,
                Set.of("missing_source", "missing_target"),
                Map.of("skos:broadMatch", "error", "skos:narrowMatch", "error"),
                List.of(), Map.of("ex", NS), false);
    }

    private static Map<String, String> row(String id, String subject, String predicate,
            String object, String confidence) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("mapping_id", id);
        map.put("subject_id", subject);
        map.put("predicate_id", predicate);
        map.put("object_id", object);
        map.put("mapping_justification", "semapv:LexicalMatching");
        map.put("confidence", confidence);
        return map;
    }

    private static Map<String, String> negatedRow(String id, String subject, String predicate,
            String object, String confidence) {
        Map<String, String> map = row(id, subject, predicate, object, confidence);
        map.put("predicate_modifier", "Not");
        return map;
    }

    private static void assertSchema(String tool, Map<String, Object> payload) {
        var spec = AnnotatedToolScanner.scanOne(
                SssomToolApi.class, BuiltInTool.fromWireName(tool).orElseThrow(),
                SchemaViews.DynamicPolicy.class);
        ToolSchemaValidator.validateInput(spec.inputSchema(), tool + " input");
        ToolSchemaValidator.validateTypedOutput(spec.outputSchema(), tool + " output");
        List<String> errors = ToolSchemaValidator.compile(spec.outputSchema())
                .violations(payload);
        assertTrue(errors.isEmpty(), () -> tool + " schema errors: " + errors);
    }

    @Test
    void rejectOnlyCommitDoesNotCreateOrValidateAbsentCanonicalStore(@TempDir Path temporary)
            throws Exception {
        Path project = temporary.resolve("project");
        Files.createDirectories(project.resolve(".protege-mcp"));
        Path canonicalPath = project.resolve(".protege-mcp/mappings.sssom.tsv");
        Path candidatePath = project.resolve(".protege-mcp/mapping-candidates.sssom.tsv");
        SssomMappingStore canonicalStore = new SssomMappingStore(project, canonicalPath);
        SssomMappingStore candidateStore = new SssomMappingStore(project, candidatePath);
        SssomValidationPolicy policy = new SssomValidationPolicy(
                Set.of("skos:exactMatch"), Set.of(), Set.of("https://creativecommons.org/licenses/by/4.0/"),
                true, Set.of(), Map.of(), List.of(), Map.of("ex", NS, "skos", "http://www.w3.org/2004/02/skos/core#"),
                false);
        SssomEntityIndex entities = new SssomEntityIndex(
                Set.of(NS + "A", NS + "B", NS + "C", NS + "D"), Set.of(), true);

        Map<String, Object> initial = SssomAlignmentTriageService.preview(
                canonicalStore, candidateStore, policy, entities, 50, 20);
        String mapRev = (String) initial.get("mapping_revision");
        String candRev = (String) initial.get("candidate_revision");

        // Stage candidate rows without mapping_set_id/license (invalid for canonical promotion,
        // valid to isolate and reject).
        Map<String, Object> staged = SssomAlignmentTriageService.stage(
                candidateStore,
                candRev,
                null,
                List.of(
                        row("ex:m1", NS + "A", "skos:exactMatch", NS + "B", "0.90"),
                        row("ex:m2", NS + "C", "skos:exactMatch", NS + "D", "0.80")),
                Map.of("mapping_set_id", NS + "set", "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", NS, "skos", "http://www.w3.org/2004/02/skos/core#",
                        "owl", "http://www.w3.org/2002/07/owl#"),
                SssomMappingStore.ImportMode.REPLACE,
                policy,
                entities,
                SssomMappingStore.MutationGuard.none());
        String nextCandRev = (String) staged.get("candidate_revision");

        Map<String, Object> rejected = SssomAlignmentTriageService.commit(
                canonicalStore,
                candidateStore,
                mapRev,
                nextCandRev,
                List.of(),
                List.of("ex:m1"),
                Map.of(),
                Map.of(),
                policy,
                entities,
                SssomMappingStore.MutationGuard.none());

        assertSchema("commit_mapping_triage", rejected);
        assertEquals(true, rejected.get("committed"));
        assertEquals(0, rejected.get("promoted_count"));
        assertEquals(1, rejected.get("rejected_count"));
        assertEquals(1, rejected.get("remaining_candidate_count"));
        assertEquals(0, rejected.get("canonical_record_count"));
        assertEquals(mapRev, rejected.get("mapping_revision"));
        assertEquals(mapRev, rejected.get("previous_mapping_revision"));
        assertFalse(Files.exists(canonicalPath),
                "Reject-only triage commit must not materialize an empty canonical file");
    }

    @Test
    @SuppressWarnings("unchecked")
    void previewCursorFiltersAndReasonerConflictWorkEndToEnd(@TempDir Path tempRoot)
            throws Exception {
        Path root = tempRoot.toRealPath();
        Path canonicalPath = root.resolve("mappings.sssom.tsv");
        Path candidatePath = root.resolve("mapping-candidates.sssom.tsv");
        SssomMappingStore canonicalStore = new SssomMappingStore(root, canonicalPath);
        SssomMappingStore candidateStore = new SssomMappingStore(root, candidatePath);
        SssomValidationPolicy policy = SssomValidationPolicy.structural();
        SssomEntityIndex entities = SssomEntityIndex.unavailable();

        String candRev = candidateStore.read(policy, entities).mappingRevision();
        String mapRev = canonicalStore.read(policy, entities).mappingRevision();

        Map<String, Object> staged = SssomAlignmentTriageService.stage(
                candidateStore,
                candRev,
                null,
                List.of(
                        row("ex:m1", NS + "A", "owl:equivalentClass", NS + "B", "0.95"),
                        row("ex:m2", NS + "C", "skos:exactMatch", NS + "D", "0.85"),
                        row("ex:m3", NS + "E", "skos:closeMatch", NS + "F", "0.55")),
                Map.of("mapping_set_id", NS + "set", "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", NS, "skos", "http://www.w3.org/2004/02/skos/core#",
                        "owl", "http://www.w3.org/2002/07/owl#"),
                SssomMappingStore.ImportMode.REPLACE,
                policy,
                entities,
                SssomMappingStore.MutationGuard.none());
        assertSchema("stage_mapping_candidates", staged);

        // Page 1 with limit=1 and minConfidence=0.80 -> returns 1 of 2 filtered items + revision-bound next_cursor
        Map<String, Object> page1 = SssomAlignmentTriageService.preview(
                canonicalStore, candidateStore, policy, entities, 1, 10,
                new SssomAlignmentTriageService.PreviewOptions(
                        null, 0.80, null, null, null, null, false, false, "structural"),
                null);
        assertSchema("preview_mapping_triage", page1);
        assertEquals(2, page1.get("filtered_candidates"));
        assertEquals(true, page1.get("has_more"));
        String cursor = String.valueOf(page1.get("next_cursor"));
        assertTrue(cursor.startsWith("rev:") && cursor.endsWith(":1"), () -> "cursor=" + cursor);
        assertEquals(1, ((List<?>) page1.get("recommended_accept")).size());

        // Stale revision-bound cursor fails closed
        assertThrows(IllegalArgumentException.class, () -> SssomAlignmentTriageService.preview(
                canonicalStore, candidateStore, policy, entities, 1, 10,
                new SssomAlignmentTriageService.PreviewOptions(
                        "rev:0000000000000000:1", 0.80, null, null, null, null, false, false, "structural"),
                null));

        // Page 2 via revision-bound cursor
        Map<String, Object> page2 = SssomAlignmentTriageService.preview(
                canonicalStore, candidateStore, policy, entities, 1, 10,
                new SssomAlignmentTriageService.PreviewOptions(
                        cursor, 0.80, null, null, null, null, false, false, "structural"),
                null);
        assertSchema("preview_mapping_triage", page2);
        assertEquals(false, page2.get("has_more"));
        assertEquals(1, ((List<?>) page2.get("recommended_accept")).size());

        // Structural disjointness check (default-ON) detects disjoint classes A and B
        var mgr = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        var df = mgr.getOWLDataFactory();
        var ont = mgr.createOntology(org.semanticweb.owlapi.model.IRI.create(NS + "ont"));
        var clsA = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create(NS + "A"));
        var clsB = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create(NS + "B"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(clsA));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(clsB));
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(clsA, clsB));
        Map<String, Object> semPreview = SssomAlignmentTriageService.preview(
                canonicalStore, candidateStore, policy, entities, 10, 10,
                new SssomAlignmentTriageService.PreviewOptions(
                        null, null, null, null, null, null, false, true, "structural"),
                ont);
        assertSchema("preview_mapping_triage", semPreview);
        List<Map<String, Object>> semFindings = (List<Map<String, Object>>) semPreview.get("semantic_findings");
        assertTrue(semFindings != null);
        assertFalse(semFindings.isEmpty());

        // Invalid reject_reasons code fails closed before mutation
        String nextCandRev = (String) staged.get("candidate_revision");
        assertThrows(IllegalArgumentException.class, () -> SssomAlignmentTriageService.commit(
                canonicalStore, candidateStore, mapRev, nextCandRev,
                List.of("ex:m2"), List.of("ex:m3"), Map.of("ex:m3", "not_a_valid_code"),
                Map.of("mapping_set_id", NS + "set", "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", NS, "skos", "http://www.w3.org/2004/02/skos/core#"),
                policy, entities, SssomMappingStore.MutationGuard.none()));

        // Commit with valid reject_reasons
        Map<String, Object> committed = SssomAlignmentTriageService.commit(
                canonicalStore, candidateStore, mapRev, nextCandRev,
                List.of("ex:m2"), List.of("ex:m3"), Map.of("ex:m3", "too_broad"),
                Map.of("mapping_set_id", NS + "set", "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", NS, "skos", "http://www.w3.org/2004/02/skos/core#"),
                policy, entities, SssomMappingStore.MutationGuard.none());
        assertSchema("commit_mapping_triage", committed);
        assertEquals(1, committed.get("promoted_count"));
        assertEquals(1, committed.get("rejected_count"));
    }

    @Test
    void cursorPaginationWithLimitGreaterThanMaxConflictsNeverDropsOrDuplicatesConflictGroups()
            throws Exception {
        Path project = Files.createDirectories(temporary.resolve("cursor-cg")).toRealPath();
        Path canonicalPath = project.resolve(".protege-mcp/mappings.sssom.tsv");
        Path candidatesPath = project.resolve(".protege-mcp/mapping-candidates.sssom.tsv");
        Files.createDirectories(canonicalPath.getParent());

        SssomMappingStore canonicalStore = new SssomMappingStore(project, canonicalPath);
        SssomMappingStore candidateStore = new SssomMappingStore(project, candidatesPath);
        SssomValidationPolicy policy = strictPolicy();
        Set<String> iriPool = new java.util.LinkedHashSet<>();
        List<Map<String, String>> rows = new ArrayList<>();
        // 4 conflict groups (subjects C1..C4 each with 2 competing exactMatch targets -> 4 recommended + 4 conflict groups)
        for (int i = 1; i <= 4; i++) {
            String s = NS + "C" + i;
            String o1 = NS + "T" + i + "a";
            String o2 = NS + "T" + i + "b";
            iriPool.add(s);
            iriPool.add(o1);
            iriPool.add(o2);
            rows.add(row("ex:cg-" + i + "-win", s, "skos:exactMatch", o1, "0.95"));
            rows.add(row("ex:cg-" + i + "-lose", s, "skos:exactMatch", o2, "0.80"));
        }
        // 2 additional clean non-conflicting rows (2 recommended outright, 4 conflict groups)
        for (int i = 1; i <= 2; i++) {
            String s = NS + "U" + i;
            String o = NS + "V" + i;
            iriPool.add(s);
            iriPool.add(o);
            rows.add(row("ex:clean-" + i, s, "skos:exactMatch", o, "0.90"));
        }
        SssomEntityIndex entities = new SssomEntityIndex(iriPool, Set.of());
        String emptyCandRev = candidateStore.read(policy, entities).mappingRevision();
        SssomAlignmentTriageService.stage(candidateStore, emptyCandRev, null, rows,
                Map.of("mapping_set_id", NS + "set", "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", NS), SssomMappingStore.ImportMode.REPLACE, policy, entities,
                SssomMappingStore.MutationGuard.none());

        List<String> seenRecIds = new ArrayList<>();
        List<String> seenCgIds = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            Map<String, Object> page = SssomAlignmentTriageService.preview(
                    canonicalStore, candidateStore, policy, entities, 5, 2,
                    new SssomAlignmentTriageService.PreviewOptions(
                            cursor, null, null, null, null, null, false, false, "structural"),
                    null);
            assertSchema("preview_mapping_triage", page);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> recs = (List<Map<String, Object>>) page.get("recommended_accept");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> cgs = (List<Map<String, Object>>) page.get("conflict_groups");
            recs.forEach(r -> seenRecIds.add(String.valueOf(r.get("mapping_id"))));
            cgs.forEach(g -> seenCgIds.add(String.valueOf(g.get("group_id"))));
            cursor = (String) page.get("next_cursor");
            pages++;
            assertTrue(pages <= 5, "pagination loop safety");
        } while (cursor != null);

        // 4 contested winners are shown only inside their groups; just the 2 clean rows are recommended.
        assertEquals(2, seenRecIds.size());
        assertEquals(2, Set.copyOf(seenRecIds).size());
        assertTrue(seenRecIds.stream().allMatch(id -> id.startsWith("ex:clean-")), seenRecIds::toString);
        assertEquals(4, seenCgIds.size());
        assertEquals(4, Set.copyOf(seenCgIds).size());
    }

    private Map<String, Object> reasonerPreview(String name, List<Map<String, String>> rows,
            org.semanticweb.owlapi.model.OWLOntology ontology, boolean onlyConflicts) throws Exception {
        Path project = Files.createDirectories(temporary.resolve(name)).toRealPath();
        Files.createDirectories(project.resolve(".protege-mcp"));
        SssomMappingStore canonicalStore = new SssomMappingStore(project,
                project.resolve(".protege-mcp/mappings.sssom.tsv"));
        SssomMappingStore candidateStore = new SssomMappingStore(project,
                project.resolve(".protege-mcp/mapping-candidates.sssom.tsv"));
        SssomValidationPolicy policy = strictPolicy();
        SssomEntityIndex entities = new SssomEntityIndex(
                Set.of(NS + "A", NS + "B", NS + "Z"), Set.of());
        String emptyRev = candidateStore.read(policy, entities).mappingRevision();
        SssomAlignmentTriageService.stage(candidateStore, emptyRev, null, rows,
                Map.of("mapping_set_id", NS + "set", "license", "https://creativecommons.org/licenses/by/4.0/"),
                Map.of("ex", NS), SssomMappingStore.ImportMode.REPLACE, policy, entities,
                SssomMappingStore.MutationGuard.none());
        return SssomAlignmentTriageService.preview(canonicalStore, candidateStore, policy, entities, 50, 20,
                new SssomAlignmentTriageService.PreviewOptions(
                        null, null, null, null, null, null, onlyConflicts, false, "reasoner"),
                ontology);
    }

    @Test
    @SuppressWarnings("unchecked")
    void reasonerCheckCoversConflictGroupMembersEvenWithOnlyConflicts() throws Exception {
        var manager = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        var df = manager.getOWLDataFactory();
        var ontology = manager.createOntology(org.semanticweb.owlapi.model.IRI.create(NS + "active"));
        var a = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create(NS + "A"));
        var b = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create(NS + "B"));
        var z = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create(NS + "Z"));
        for (var c : List.of(a, b, z)) {
            manager.addAxiom(ontology, df.getOWLDeclarationAxiom(c));
        }
        manager.addAxiom(ontology, df.getOWLDisjointClassesAxiom(a, b));

        // Two subjects compete for ONE object (a conflict group). Merging them makes A and B equivalent to Z,
        // hence to each other, which their disjointness turns into unsatisfiability.
        Map<String, Object> preview = reasonerPreview("reasoner-conflicts", List.of(
                row("ex:win", NS + "A", "owl:equivalentClass", NS + "Z", "0.90"),
                row("ex:lose", NS + "B", "owl:equivalentClass", NS + "Z", "0.80")), ontology, true);

        List<Map<String, Object>> findings = (List<Map<String, Object>>) preview.get("semantic_findings");
        assertTrue(findings.stream().anyMatch(f -> "unsatisfiable_class_on_merge".equals(f.get("kind"))),
                "an unsatisfiable runner-up must not read as reasoner-clean: " + findings);
        assertSchema("preview_mapping_triage", preview);
    }

    @Test
    void reasonerCheckReportsHowManyCandidatesItDidNotTest() throws Exception {
        var manager = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        var ontology = manager.createOntology(org.semanticweb.owlapi.model.IRI.create(NS + "active"));
        List<MappingRecord> candidates = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Map<String, String> cells = new java.util.LinkedHashMap<>();
            cells.put("mapping_id", "ex:m" + i);
            cells.put("subject_id", NS + "S" + i);
            cells.put("predicate_id", "owl:equivalentClass");
            cells.put("object_id", NS + "O" + i);
            candidates.add(new MappingRecord(cells));
        }

        List<Map<String, Object>> findings = SssomReasonerConflictChecker.check(
                ontology, candidates, Map.of(), 2, 200);

        Map<String, Object> truncated = findings.stream()
                .filter(f -> "reasoner_check_truncated".equals(f.get("kind"))).findFirst().orElseThrow(
                        () -> new AssertionError("a partial check must say so: " + findings));
        assertEquals(2, truncated.get("tested_count"));
        assertTrue(String.valueOf(truncated.get("message")).contains("2 of 5"), String.valueOf(truncated));
        assertEquals("warning", truncated.get("severity"));
    }

    @Test
    void onlyOverlapPredicatesAreCheckedAgainstDisjointness() {
        Map<String, String> prefixes = Map.of("skos", "http://www.w3.org/2004/02/skos/core#");
        for (String overlap : List.of("skos:exactMatch", "skos:closeMatch", "skos:broadMatch",
                "skos:narrowMatch", "owl:equivalentClass", "rdfs:subClassOf")) {
            assertTrue(SssomAlignmentTriageService.impliesOverlap(overlap, prefixes), overlap);
        }
        for (String related : List.of("skos:relatedMatch", "oboInOwl:hasDbXref", "rdfs:seeAlso")) {
            assertFalse(SssomAlignmentTriageService.impliesOverlap(related, prefixes), related);
        }
        assertTrue(SssomAlignmentTriageService.impliesOverlap(
                "http://www.w3.org/2004/02/skos/core#exactMatch", prefixes));
    }

    @Test
    void aFinishedLongerSectionIsNotRestartedByTheCompactCursor() {
        // 30 recommended all shown (finished), 25 conflict groups with 20 shown (more): the compact form
        // "20" would restart recommended_accept at 20 and repeat rows 20-29.
        String cursor = SssomAlignmentTriageService.encodeNextCursor("tok",
                30, false, 20, true, 0, false, 0, false);
        SssomAlignmentTriageService.CursorOffsets parsed =
                SssomAlignmentTriageService.parseCursor(cursor, "tok");
        assertEquals(30, Math.min(parsed.recommended(), 30), cursor);
        assertEquals(20, parsed.conflicts(), cursor);

        // When every finished section ends at or before the shared offset the compact form is kept.
        assertEquals("rev:tok:1", SssomAlignmentTriageService.encodeNextCursor("tok",
                1, true, 0, false, 0, false, 0, false));
    }

    private static MappingRecord classMapping(String id, String subject, String object) {
        return classMapping(id, subject, "owl:equivalentClass", object);
    }

    private static MappingRecord classMapping(String id, String subject, String predicate, String object) {
        Map<String, String> cells = new java.util.LinkedHashMap<>();
        cells.put("mapping_id", id);
        cells.put("subject_id", subject);
        cells.put("predicate_id", predicate);
        cells.put("object_id", object);
        return new MappingRecord(cells);
    }

    @Test
    void reasonerCheckDoesNotBlameCandidatesForProblemsThatAlreadyExisted() throws Exception {
        var manager = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        var df = manager.getOWLDataFactory();
        var iri = (java.util.function.Function<String, org.semanticweb.owlapi.model.IRI>)
                n -> org.semanticweb.owlapi.model.IRI.create(NS + n);

        // Baseline already inconsistent: one baseline warning, never an error against the candidates.
        var inconsistent = manager.createOntology(iri.apply("inconsistent"));
        var x = df.getOWLClass(iri.apply("X"));
        var ind = df.getOWLNamedIndividual(iri.apply("i"));
        manager.addAxiom(inconsistent, df.getOWLClassAssertionAxiom(df.getOWLNothing(), ind));
        manager.addAxiom(inconsistent, df.getOWLDeclarationAxiom(x));
        List<Map<String, Object>> findings = SssomReasonerConflictChecker.check(inconsistent,
                List.of(classMapping("ex:m1", NS + "X", NS + "Y")), Map.of(), 200);
        assertEquals(List.of("baseline_inconsistent_ontology"),
                findings.stream().map(f -> f.get("kind")).toList(), String.valueOf(findings));
        assertEquals("warning", findings.get(0).get("severity"));

        // A class that is already unsatisfiable (U) is not blamed on a candidate that merely subclasses it under A (A stays satisfiable).
        var unsat = manager.createOntology(iri.apply("unsat"));
        var u = df.getOWLClass(iri.apply("U"));
        var a = df.getOWLClass(iri.apply("A"));
        var b = df.getOWLClass(iri.apply("B"));
        for (var c : List.of(u, a, b)) {
            manager.addAxiom(unsat, df.getOWLDeclarationAxiom(c));
        }
        manager.addAxiom(unsat, df.getOWLSubClassOfAxiom(u, df.getOWLNothing()));
        List<Map<String, Object>> clean = SssomReasonerConflictChecker.check(unsat,
                List.of(classMapping("ex:m2", NS + "U", "rdfs:subClassOf", NS + "A")), Map.of(), 200);
        assertTrue(clean.stream().noneMatch(f -> "unsatisfiable_class_on_merge".equals(f.get("kind"))),
                String.valueOf(clean));
    }

    @Test
    void commitRefusesAcceptingMultipleMembersOfSameConflictGroupInOneCall() throws Exception {
        Path project = Files.createDirectories(temporary.resolve("conflict-group-guard")).toRealPath();
        Path canonicalPath = project.resolve(".protege-mcp/mappings.sssom.tsv");
        Path candidatesPath = project.resolve(".protege-mcp/mapping-candidates.sssom.tsv");
        Files.createDirectories(canonicalPath.getParent());

        SssomMappingStore canonicalStore = new SssomMappingStore(project, canonicalPath);
        SssomMappingStore candidateStore = new SssomMappingStore(project, candidatesPath);
        SssomValidationPolicy policy = strictPolicy();
        SssomEntityIndex entities = new SssomEntityIndex(
                Set.of(NS + "A", NS + "B", NS + "C", NS + "D", NS + "X", NS + "Y"), Set.of());

        String canonicalRev = canonicalStore.read(policy, entities).mappingRevision();
        String candRev = candidateStore.read(policy, entities).mappingRevision();
        Map<String, Object> metadata = Map.of("mapping_set_id", NS + "set",
                "license", "https://creativecommons.org/licenses/by/4.0/");
        Map<String, Object> staged = SssomAlignmentTriageService.stage(candidateStore, candRev,
                null,
                List.of(
                        row("ex:close-1", NS + "A", "skos:closeMatch", NS + "X", "0.90"),
                        row("ex:close-2", NS + "B", "skos:closeMatch", NS + "X", "0.80"),
                        row("ex:exact-1", NS + "C", "skos:exactMatch", NS + "Y", "0.95"),
                        row("ex:exact-2", NS + "D", "skos:exactMatch", NS + "Y", "0.85")),
                metadata, Map.of("ex", NS),
                SssomMappingStore.ImportMode.REPLACE, policy, entities,
                SssomMappingStore.MutationGuard.none());
        String stagedRev = String.valueOf(staged.get("candidate_revision"));

        // Neither contested pair is in recommended_accept; both pairs form conflict groups.
        Map<String, Object> preview = SssomAlignmentTriageService.preview(
                canonicalStore, candidateStore, policy, entities, 50, 20);
        assertEquals(0, preview.get("recommended_accept_count"));
        assertEquals(2, preview.get("conflict_group_count"));

        // Accepting both competing skos:closeMatch members in one call is refused before writes.
        SssomStoreException closeConflict = assertThrows(SssomStoreException.class,
                () -> SssomAlignmentTriageService.commit(canonicalStore, candidateStore,
                        canonicalRev, stagedRev, List.of("ex:close-1", "ex:close-2"), List.of(),
                        Map.of(), Map.of(), policy, entities, SssomMappingStore.MutationGuard.none()));
        assertEquals("triage_conflict_group_violation", closeConflict.code());
        assertTrue(closeConflict.effectsPrevented());
        assertFalse(closeConflict.outcomeUnknown());
        assertEquals(2, closeConflict.findings().size());
        assertTrue(closeConflict.getMessage().contains("separate calls"));
        assertFalse(Files.exists(canonicalPath));

        // Accepting both competing skos:exactMatch object-collision members in one call is also refused.
        SssomStoreException exactObjConflict = assertThrows(SssomStoreException.class,
                () -> SssomAlignmentTriageService.commit(canonicalStore, candidateStore,
                        canonicalRev, stagedRev, List.of("ex:exact-1", "ex:exact-2"), List.of(),
                        Map.of(), Map.of(), policy, entities, SssomMappingStore.MutationGuard.none()));
        assertEquals("triage_conflict_group_violation", exactObjConflict.code());
        assertTrue(exactObjConflict.effectsPrevented());
        assertFalse(Files.exists(canonicalPath));

        // Accepting one winner per group succeeds, and an intentional non-exact overlap can still
        // be promoted in a separate follow-up commit.
        Map<String, Object> first = SssomAlignmentTriageService.commit(canonicalStore, candidateStore,
                canonicalRev, stagedRev, List.of("ex:close-1", "ex:exact-1"), List.of(),
                Map.of(), Map.of(), policy, entities, SssomMappingStore.MutationGuard.none());
        assertEquals(Boolean.TRUE, first.get("committed"));
        assertEquals(2, first.get("canonical_record_count"));

        Map<String, Object> second = SssomAlignmentTriageService.commit(canonicalStore, candidateStore,
                String.valueOf(first.get("mapping_revision")),
                String.valueOf(first.get("candidate_revision")),
                List.of("ex:close-2"), List.of(),
                Map.of(), Map.of(), policy, entities, SssomMappingStore.MutationGuard.none());
        assertEquals(Boolean.TRUE, second.get("committed"));
        assertEquals(3, second.get("canonical_record_count"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void reasonerCheckCoversSkosPropertyIndividualMappingsIsolatesCulpritsAndUsesInjectedFactory()
            throws Exception {
        var manager = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        var df = manager.getOWLDataFactory();
        var ontology = manager.createOntology(org.semanticweb.owlapi.model.IRI.create(NS + "rich"));
        var a = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create(NS + "A"));
        var b = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create(NS + "B"));
        var c = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create(NS + "C"));
        var holder = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create(NS + "Holder"));
        var p1 = df.getOWLObjectProperty(org.semanticweb.owlapi.model.IRI.create(NS + "p1"));
        var p2 = df.getOWLObjectProperty(org.semanticweb.owlapi.model.IRI.create(NS + "p2"));
        var dp = df.getOWLDataProperty(org.semanticweb.owlapi.model.IRI.create(NS + "dp"));
        var i1 = df.getOWLNamedIndividual(org.semanticweb.owlapi.model.IRI.create(NS + "i1"));
        var i2 = df.getOWLNamedIndividual(org.semanticweb.owlapi.model.IRI.create(NS + "i2"));
        for (var e : List.of(a, b, c, holder, p1, p2, dp, i1, i2)) {
            manager.addAxiom(ontology, df.getOWLDeclarationAxiom(e));
        }
        manager.addAxiom(ontology, df.getOWLDisjointClassesAxiom(a, b));
        manager.addAxiom(ontology, df.getOWLDifferentIndividualsAxiom(i1, i2));
        manager.addAxiom(ontology, df.getOWLDisjointObjectPropertiesAxiom(p1, p2));
        manager.addAxiom(ontology, df.getOWLSubClassOfAxiom(holder,
                df.getOWLObjectSomeValuesFrom(p1, a)));

        // 1. SKOS exactMatch projects to EquivalentClasses with projected_owl_axiom & review_required=true
        List<Map<String, Object>> skosFindings = SssomReasonerConflictChecker.check(
                ontology,
                List.of(classMapping("ex:skos-1", NS + "A", "skos:exactMatch", NS + "B")),
                Map.of(), 200);
        assertEquals(1, skosFindings.size(), skosFindings::toString);
        assertEquals("unsatisfiable_class_on_merge", skosFindings.get(0).get("kind"));
        assertEquals("EquivalentClasses", skosFindings.get(0).get("projected_owl_axiom"));
        assertEquals(true, skosFindings.get(0).get("review_required"));

        // 2. owl:sameAs inconsistency is isolated to the specific offending mapping among benign ones
        List<Map<String, Object>> sameAsFindings = SssomReasonerConflictChecker.check(
                ontology,
                List.of(
                        classMapping("ex:benign-1", NS + "C", "rdfs:subClassOf", NS + "A"),
                        classMapping("ex:bad-same", NS + "i1", "owl:sameAs", NS + "i2"),
                        classMapping("ex:benign-2", NS + "C", "skos:broadMatch", NS + "A")),
                Map.of(), 200);
        assertEquals(1, sameAsFindings.size(), sameAsFindings::toString);
        assertEquals("inconsistent_ontology_on_merge", sameAsFindings.get(0).get("kind"));
        assertEquals("ex:bad-same", sameAsFindings.get(0).get("mapping_id"));

        // 3. Object-vs-data property mismatch is flagged cleanly
        List<Map<String, Object>> kindMismatch = SssomReasonerConflictChecker.check(
                ontology,
                List.of(classMapping("ex:prop-bad", NS + "p1", "owl:equivalentProperty", NS + "dp")),
                Map.of(), 200);
        assertEquals(1, kindMismatch.size(), kindMismatch::toString);
        assertEquals("property_kind_mismatch", kindMismatch.get(0).get("kind"));

        // 4. Property equivalence between disjoint object properties makes Holder indirectly unsatisfiable
        List<Map<String, Object>> propUnsat = SssomReasonerConflictChecker.check(
                ontology,
                List.of(classMapping("ex:prop-clash", NS + "p1", "owl:equivalentProperty", NS + "p2")),
                Map.of(), 200);
        assertEquals(1, propUnsat.size(), propUnsat::toString);
        assertEquals("unsatisfiable_class_on_merge", propUnsat.get(0).get("kind"));
        assertEquals("ex:prop-clash", propUnsat.get(0).get("mapping_id"));
        assertTrue(((List<String>) propUnsat.get(0).get("unsatisfiable_classes"))
                .contains(NS + "Holder"), propUnsat::toString);

        // 5. Injected OWLReasonerFactory is invoked instead of reflective HermiT lookup
        java.util.concurrent.atomic.AtomicInteger factoryCalls = new java.util.concurrent.atomic.AtomicInteger();
        var hermit = new org.semanticweb.HermiT.ReasonerFactory();
        org.semanticweb.owlapi.reasoner.OWLReasonerFactory trackingFactory =
                new org.semanticweb.owlapi.reasoner.OWLReasonerFactory() {
                    @Override public String getReasonerName() { return hermit.getReasonerName(); }
                    @Override public org.semanticweb.owlapi.reasoner.OWLReasoner createNonBufferingReasoner(
                            org.semanticweb.owlapi.model.OWLOntology o) {
                        factoryCalls.incrementAndGet();
                        return hermit.createNonBufferingReasoner(o);
                    }
                    @Override public org.semanticweb.owlapi.reasoner.OWLReasoner createReasoner(
                            org.semanticweb.owlapi.model.OWLOntology o) {
                        factoryCalls.incrementAndGet();
                        return hermit.createReasoner(o);
                    }
                    @Override public org.semanticweb.owlapi.reasoner.OWLReasoner createNonBufferingReasoner(
                            org.semanticweb.owlapi.model.OWLOntology o,
                            org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration cfg) {
                        factoryCalls.incrementAndGet();
                        return hermit.createNonBufferingReasoner(o, cfg);
                    }
                    @Override public org.semanticweb.owlapi.reasoner.OWLReasoner createReasoner(
                            org.semanticweb.owlapi.model.OWLOntology o,
                            org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration cfg) {
                        factoryCalls.incrementAndGet();
                        return hermit.createReasoner(o, cfg);
                    }
                };
        List<Map<String, Object>> injectedFindings = SssomReasonerConflictChecker.check(
                ontology,
                List.of(classMapping("ex:skos-2", NS + "A", "skos:exactMatch", NS + "B")),
                Map.of(), 200, 200, trackingFactory);
        assertTrue(factoryCalls.get() >= 2, "expected injected factory to run baseline + merged");
        assertEquals("unsatisfiable_class_on_merge", injectedFindings.get(0).get("kind"));

        // 6. Preview output with SKOS projected findings conforms strictly to SssomToolSchemas
        Map<String, Object> preview = reasonerPreview("reasoner-skos-schema", List.of(
                row("ex:skos-clean", NS + "A", "skos:exactMatch", NS + "B", "0.95")), ontology, false);
        assertSchema("preview_mapping_triage", preview);

        // 7. Timeout budget produces a structured reasoner_check_timeout warning instead of hanging
        org.semanticweb.owlapi.reasoner.OWLReasonerFactory slowFactory =
                new org.semanticweb.owlapi.reasoner.OWLReasonerFactory() {
                    @Override public String getReasonerName() { return "Slow"; }
                    @Override public org.semanticweb.owlapi.reasoner.OWLReasoner createNonBufferingReasoner(
                            org.semanticweb.owlapi.model.OWLOntology o) {
                        throw new org.semanticweb.owlapi.reasoner.TimeOutException();
                    }
                    @Override public org.semanticweb.owlapi.reasoner.OWLReasoner createReasoner(
                            org.semanticweb.owlapi.model.OWLOntology o) {
                        throw new org.semanticweb.owlapi.reasoner.TimeOutException();
                    }
                    @Override public org.semanticweb.owlapi.reasoner.OWLReasoner createNonBufferingReasoner(
                            org.semanticweb.owlapi.model.OWLOntology o,
                            org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration cfg) {
                        throw new org.semanticweb.owlapi.reasoner.TimeOutException();
                    }
                    @Override public org.semanticweb.owlapi.reasoner.OWLReasoner createReasoner(
                            org.semanticweb.owlapi.model.OWLOntology o,
                            org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration cfg) {
                        throw new org.semanticweb.owlapi.reasoner.TimeOutException();
                    }
                };
        List<Map<String, Object>> timeoutFindings = SssomReasonerConflictChecker.check(
                ontology,
                List.of(classMapping("ex:slow", NS + "A", "skos:exactMatch", NS + "B")),
                Map.of(), 200, 200, slowFactory, 100L);
        assertEquals(1, timeoutFindings.size(), timeoutFindings::toString);
        assertEquals("reasoner_check_timeout", timeoutFindings.get(0).get("kind"));
        assertEquals("warning", timeoutFindings.get(0).get("severity"));

        // 8. Preview with semantic_check="reasoner" and null activeOntology fails closed (never silent [])
        Map<String, Object> missingOntPreview = reasonerPreview("reasoner-missing-ont", List.of(
                row("ex:null-ont", NS + "A", "skos:exactMatch", NS + "B", "0.95")), null, false);
        List<Map<String, Object>> missingFindings =
                (List<Map<String, Object>>) missingOntPreview.get("semantic_findings");
        assertTrue(missingFindings != null && missingFindings.stream().anyMatch(
                f -> "reasoner_check_error".equals(f.get("kind"))),
                () -> "missing ontology must fail closed: " + missingFindings);
        assertSchema("preview_mapping_triage", missingOntPreview);
    }
}
