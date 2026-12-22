package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.prefs.Preferences;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.sssom.MintCandidateStore;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** End-to-end coverage for the live Protégé mapping adapter and its write gates. */
class MappingToolsTest {

    private static final String ONTOLOGY = "https://example.org/ontology";

    private Preferences preferences;
    private boolean savedReadOnly;
    private boolean savedConfirm;
    private boolean savedCompatibility;

    @BeforeEach
    void pinWritablePreferences() {
        preferences = McpConfig.prefs();
        savedReadOnly = preferences.getBoolean(McpConfig.KEY_READ_ONLY, false);
        savedConfirm = preferences.getBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
        savedCompatibility = preferences.getBoolean(
                McpConfig.KEY_ALLOW_UNRESTRICTED_NO_POLICY_PATHS, true);
        preferences.putBoolean(McpConfig.KEY_READ_ONLY, false);
        preferences.putBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
        preferences.putBoolean(McpConfig.KEY_ALLOW_UNRESTRICTED_NO_POLICY_PATHS, true);
    }

    @AfterEach
    void restorePreferences() {
        preferences.putBoolean(McpConfig.KEY_READ_ONLY, savedReadOnly);
        preferences.putBoolean(McpConfig.KEY_CONFIRM_WRITES, savedConfirm);
        preferences.putBoolean(McpConfig.KEY_ALLOW_UNRESTRICTED_NO_POLICY_PATHS,
                savedCompatibility);
    }

    @Test
    void noPolicyRelativePathIsRootedBesideTheActiveDocument(@TempDir Path temporary)
            throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        Files.writeString(project.resolve("ontology.ttl"), "# active document fixture\n");
        ToolContext context = context(project);

        CallToolResult result = call(context, "list_mappings", Map.of("path", "mappings.tsv"));

        assertFalse(Boolean.TRUE.equals(result.isError()),
                () -> String.valueOf(result.structuredContent()));
        assertEquals(project.toRealPath().resolve("mappings.tsv").toString(),
                Path.of(String.valueOf(structured(result).get("path"))).toAbsolutePath()
                        .normalize().toString());
    }

    @Test
    void liveAdapterListsAddsAndFailsClosedOnMissingConfirmationOrPathOverride(
            @TempDir Path temporary) throws Exception {
        Path project = temporary.resolve("project");
        writePolicy(project);
        ToolContext context = context(project);

        Map<String, Object> empty = structured(call(context, "list_mappings", Map.of()));
        assertEquals(false, empty.get("exists"));
        String emptyRevision = (String) empty.get("mapping_revision");

        Map<String, Object> mapping = new LinkedHashMap<>();
        mapping.put("subject_id", ONTOLOGY + "#A");
        mapping.put("predicate_id", "skos:exactMatch");
        mapping.put("object_id", ONTOLOGY + "#B");
        mapping.put("mapping_justification", "semapv:ManualMappingCuration");
        Map<String, Object> add = new LinkedHashMap<>();
        add.put("expected_mapping_revision", emptyRevision);
        add.put("mapping", mapping);
        add.put("mapping_set_id", "https://example.org/mappings");
        add.put("license", "https://creativecommons.org/licenses/by/4.0/");

        CallToolResult unconfirmed = call(context, "add_mapping", add);
        assertEquals(Boolean.TRUE, unconfirmed.isError());
        assertEquals("invalid_request", structured(unconfirmed).get("code"));
        assertEquals(true, details(unconfirmed).get("effects_prevented"));
        assertFalse(Files.exists(project.resolve(".protege-mcp/mappings.sssom.tsv")));

        add.put("confirm", true);
        CallToolResult addedResult = call(context, "add_mapping", add);
        assertFalse(Boolean.TRUE.equals(addedResult.isError()),
                () -> String.valueOf(addedResult.structuredContent()));
        Map<String, Object> added = structured(addedResult);
        assertEquals(true, added.get("committed"));
        assertEquals(true, added.get("valid"), added::toString);
        String addedRevision = (String) added.get("mapping_revision");

        Map<String, Object> override = new LinkedHashMap<>(add);
        override.put("path", "other.tsv");
        override.put("expected_mapping_revision", addedRevision);
        CallToolResult refused = call(context, "add_mapping", override);
        assertEquals(Boolean.TRUE, refused.isError());
        assertEquals("invalid_request", structured(refused).get("code"));
        assertEquals(true, details(refused).get("effects_prevented"));
        assertTrue(String.valueOf(structured(refused).get("message"))
                .contains("cannot be overridden"));

        Map<String, Object> listed = structured(call(context, "list_mappings", Map.of()));
        assertEquals(addedRevision, listed.get("mapping_revision"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) listed.get("items");
        assertEquals(1, items.size());
        assertTrue(String.valueOf(items.get(0).get("mapping_id")).startsWith("sha256:"));

        Map<String, Object> validated = structured(call(context, "validate_mappings", Map.of()));
        assertEquals(true, validated.get("valid"));
        assertEquals(0, ((Number) validated.get("error_count")).intValue());

        Files.createDirectories(project.resolve("exports"));
        Map<String, Object> exported = structured(call(context, "export_sssom", Map.of(
                "expected_mapping_revision", addedRevision,
                "destination", "exports/mappings.tsv", "confirm", true)));
        assertEquals(addedRevision, exported.get("mapping_revision"));
        assertEquals(true, exported.get("lossless"));
        assertTrue(Files.isRegularFile(project.resolve("exports/mappings.tsv")));

        String mappingId = String.valueOf(items.get(0).get("mapping_id"));
        Map<String, Object> removed = structured(call(context, "remove_mapping", Map.of(
                "expected_mapping_revision", addedRevision, "mapping_id", mappingId,
                "confirm", true)));
        assertEquals(0, ((Number) removed.get("record_count")).intValue());
        String removedRevision = String.valueOf(removed.get("mapping_revision"));

        Map<String, Object> imported = structured(call(context, "import_sssom", Map.of(
                "expected_mapping_revision", removedRevision,
                "source", "exports/mappings.tsv", "mode", "replace", "confirm", true)));
        assertEquals(1, ((Number) imported.get("record_count")).intValue());
        assertEquals("replace", imported.get("mode"));
        assertEquals(1, ((Number) imported.get("source_records")).intValue());

        // Stage candidate hits into isolated sidecar -> preview -> commit_mapping_triage
        Map<String, Object> initialTriage = structured(call(context, "preview_mapping_triage", Map.of()));
        assertEquals(false, initialTriage.get("candidates_exists"));
        String candRev = String.valueOf(initialTriage.get("candidate_revision"));
        String currentMapRev = String.valueOf(imported.get("mapping_revision"));

        CallToolResult unconfirmedStage = call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "records", List.of(Map.of(
                        "mapping_id", "https://example.org/m-new",
                        "subject_id", ONTOLOGY + "#A",
                        "predicate_id", "skos:exactMatch",
                        "object_id", ONTOLOGY + "#C",
                        "mapping_justification", "semapv:LexicalMatching",
                        "confidence", "0.95")),
                "mode", "replace"));
        assertEquals(Boolean.TRUE, unconfirmedStage.isError());
        assertEquals("invalid_request", structured(unconfirmedStage).get("code"));

        Map<String, Object> staged = structured(call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "records", List.of(
                        Map.of(
                                "mapping_id", "https://example.org/m-conflict",
                                "subject_id", ONTOLOGY + "#A",
                                "predicate_id", "skos:exactMatch",
                                "object_id", ONTOLOGY + "#C",
                                "mapping_justification", "semapv:LexicalMatching",
                                "confidence", "0.95"),
                        Map.of(
                                "mapping_id", "https://example.org/m-promote",
                                "subject_id", ONTOLOGY + "#D",
                                "predicate_id", "skos:exactMatch",
                                "object_id", ONTOLOGY + "#E",
                                "mapping_justification", "semapv:LexicalMatching",
                                "confidence", "0.85")),
                "mapping_set_id", "https://example.org/candidates",
                "license", "https://creativecommons.org/licenses/by/4.0/",
                "mode", "replace",
                "confirm", true)));
        assertEquals(true, staged.get("committed"));
        String nextCandRev = String.valueOf(staged.get("candidate_revision"));
        assertTrue(Files.isRegularFile(project.resolve(".protege-mcp/mapping-candidates.sssom.tsv")));

        Map<String, Object> previewed = structured(call(context, "preview_mapping_triage", Map.of()));
        assertEquals(1, ((Number) previewed.get("recommended_accept_count")).intValue());
        assertEquals(1, ((Number) previewed.get("blocked_invalid_count")).intValue());

        Map<String, Object> promoted = structured(call(context, "commit_mapping_triage", Map.of(
                "expected_mapping_revision", currentMapRev,
                "expected_candidate_revision", nextCandRev,
                "accept_mapping_ids", List.of("https://example.org/m-promote"),
                "reject_mapping_ids", List.of("https://example.org/m-conflict"),
                "confirm", true)));
        assertEquals(true, promoted.get("committed"));
        assertEquals(1, ((Number) promoted.get("promoted_count")).intValue());
        assertEquals(1, ((Number) promoted.get("rejected_count")).intValue());
        assertEquals(0, ((Number) promoted.get("remaining_candidate_count")).intValue());
        assertEquals(2, ((Number) promoted.get("canonical_record_count")).intValue());
    }

    @Test
    void mintAndMapCommitSucceedsAndDoesNotTripItsOwnOntologyGuard(@TempDir Path temporary)
            throws Exception {
        Path project = temporary.resolve("project");
        writePolicy(project);
        ToolContext context = context(project);

        Map<String, Object> initial = structured(call(context, "preview_mapping_triage", Map.of()));
        String mapRev = String.valueOf(initial.get("mapping_revision"));
        String candRev = String.valueOf(initial.get("candidate_revision"));

        Map<String, Object> staged = structured(call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "records", List.of(Map.of(
                        "mapping_id", "https://example.org/m1",
                        "subject_id", ONTOLOGY + "#A",
                        "predicate_id", "skos:exactMatch",
                        "object_id", ONTOLOGY + "#B",
                        "mapping_justification", "semapv:LexicalMatching",
                        "confidence", "0.75")),
                "mint_candidates", List.of(Map.of(
                        "mint_id", "m9",
                        "label", "Nine",
                        "proposed_iri", ONTOLOGY + "#Nine",
                        "subject_id", ONTOLOGY + "#B")),
                "mapping_set_id", "https://example.org/candidates",
                "license", "https://creativecommons.org/licenses/by/4.0/",
                "mode", "replace",
                "confirm", true)));
        String nextCandRev = String.valueOf(staged.get("candidate_revision"));

        // The saga adds the new class to the ontology BEFORE it mutates the stores: its own edit must not be
        // mistaken for an external change by the closure-fingerprint guard.
        Map<String, Object> committed = structured(call(context, "commit_mapping_triage", Map.of(
                "expected_mapping_revision", mapRev,
                "expected_candidate_revision", nextCandRev,
                "accept_mapping_ids", List.of("https://example.org/m1"),
                "accept_mint_ids", List.of("m9"),
                "mapping_set_id", "https://example.org/mappings",
                "license", "https://creativecommons.org/licenses/by/4.0/",
                "confirm", true)));

        assertEquals(true, committed.get("committed"), committed::toString);
        assertTrue(Files.readString(project.resolve(".protege-mcp/mappings.sssom.tsv"))
                .contains(ONTOLOGY + "#Nine"), "the mint-and-map row reached the canonical store");
    }

    @Test
    void promotingARowWhoseCuriePrefixIsBoundDifferentlyInTheCanonicalStoreIsRefused(
            @TempDir Path temporary) throws Exception {
        Path project = temporary.resolve("project");
        writePolicy(project);
        ToolContext context = context(project);

        Map<String, Object> initial = structured(call(context, "list_mappings", Map.of()));
        Map<String, Object> added = structured(call(context, "add_mapping", Map.of(
                "expected_mapping_revision", String.valueOf(initial.get("mapping_revision")),
                "mapping", Map.of(
                        "subject_id", "ex:X",
                        "predicate_id", "skos:exactMatch",
                        "object_id", ONTOLOGY + "#B",
                        "mapping_justification", "semapv:ManualMappingCuration"),
                "prefix_map", Map.of("ex", "https://other.example/b#"),
                "mapping_set_id", "https://example.org/mappings",
                "license", "https://creativecommons.org/licenses/by/4.0/",
                "confirm", true)));
        String mapRev = String.valueOf(added.get("mapping_revision"));
        String candRev = String.valueOf(structured(call(context, "preview_mapping_triage", Map.of()))
                .get("candidate_revision"));

        Map<String, Object> staged = structured(call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "records", List.of(Map.of(
                        "mapping_id", "https://example.org/mY",
                        "subject_id", "ex:Y",
                        "predicate_id", "skos:exactMatch",
                        "object_id", ONTOLOGY + "#A",
                        "mapping_justification", "semapv:LexicalMatching",
                        "confidence", "0.9")),
                "prefix_map", Map.of("ex", "https://matcher.example/a#"),
                "mapping_set_id", "https://example.org/candidates",
                "license", "https://creativecommons.org/licenses/by/4.0/",
                "mode", "replace",
                "confirm", true)));

        CallToolResult committed = call(context, "commit_mapping_triage", Map.of(
                "expected_mapping_revision", mapRev,
                "expected_candidate_revision", String.valueOf(staged.get("candidate_revision")),
                "accept_mapping_ids", List.of("https://example.org/mY"),
                "confirm", true));

        assertEquals(Boolean.TRUE, committed.isError(), () -> String.valueOf(committed));
        assertEquals("mapping_prefix_conflict", structured(committed).get("code"));
    }

    @Test
    void triageRejectOnlyLeavesAbsentCanonicalStoreUntouched(@TempDir Path temporary)
            throws Exception {
        Path project = temporary.resolve("project");
        writePolicy(project);
        ToolContext context = context(project);

        Map<String, Object> initial = structured(call(context, "preview_mapping_triage", Map.of()));
        assertEquals(false, initial.get("mapping_exists"));
        String mapRev = String.valueOf(initial.get("mapping_revision"));
        String candRev = String.valueOf(initial.get("candidate_revision"));

        Map<String, Object> staged = structured(call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "records", List.of(Map.of(
                        "mapping_id", "https://example.org/m-reject-only",
                        "subject_id", ONTOLOGY + "#A",
                        "predicate_id", "skos:exactMatch",
                        "object_id", ONTOLOGY + "#B",
                        "mapping_justification", "semapv:LexicalMatching",
                        "confidence", "0.75")),
                "mapping_set_id", "https://example.org/candidates",
                "license", "https://creativecommons.org/licenses/by/4.0/",
                "mode", "replace",
                "confirm", true)));
        String nextCandRev = String.valueOf(staged.get("candidate_revision"));

        Map<String, Object> committed = structured(call(context, "commit_mapping_triage", Map.of(
                "expected_mapping_revision", mapRev,
                "expected_candidate_revision", nextCandRev,
                "accept_mapping_ids", List.of(),
                "reject_mapping_ids", List.of("https://example.org/m-reject-only"),
                "confirm", true)));
        assertEquals(true, committed.get("committed"));
        assertEquals(0, ((Number) committed.get("promoted_count")).intValue());
        assertEquals(1, ((Number) committed.get("rejected_count")).intValue());
        assertEquals(0, ((Number) committed.get("remaining_candidate_count")).intValue());
        assertEquals(0, ((Number) committed.get("canonical_record_count")).intValue());
        assertEquals(mapRev, committed.get("mapping_revision"));
        assertFalse(Files.exists(project.resolve(".protege-mcp/mappings.sssom.tsv")));
    }

    @Test
    void readOnlyAndHumanDeclineAreTypedAsPrevented(@TempDir Path temporary) throws Exception {
        Path project = temporary.resolve("project");
        writePolicy(project);
        ToolContext writable = context(project);
        String revision = String.valueOf(structured(
                call(writable, "list_mappings", Map.of())).get("mapping_revision"));
        Map<String, Object> add = addArguments(revision);

        preferences.putBoolean(McpConfig.KEY_READ_ONLY, true);
        CallToolResult readOnly = call(writable, "add_mapping", add);
        assertEquals(Boolean.TRUE, readOnly.isError());
        assertEquals("read_only", structured(readOnly).get("code"));
        assertEquals(true, details(readOnly).get("effects_prevented"));

        preferences.putBoolean(McpConfig.KEY_READ_ONLY, false);
        preferences.putBoolean(McpConfig.KEY_CONFIRM_WRITES, true);
        ToolContext declinedContext = context(project, summary -> false);
        CallToolResult declined = call(declinedContext, "add_mapping", add);
        assertEquals(Boolean.TRUE, declined.isError());
        assertEquals("write_declined", structured(declined).get("code"));
        assertEquals(true, details(declined).get("effects_prevented"));

        ToolContext preferenceDrift = context(project, summary -> {
            preferences.putBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
            return true;
        });
        CallToolResult drifted = call(preferenceDrift, "add_mapping", add);
        assertEquals(Boolean.TRUE, drifted.isError());
        assertEquals("confirmation_state_changed", structured(drifted).get("code"));
        assertEquals(true, details(drifted).get("effects_prevented"));
        assertFalse(Files.exists(project.resolve(".protege-mcp/mappings.sssom.tsv")));
    }

    @Test
    void ontologyClosureDriftBeforeStoreCommitIsPrevented(@TempDir Path temporary)
            throws Exception {
        Path project = temporary.resolve("project");
        writePolicy(project);
        String revision = String.valueOf(structured(call(context(project),
                "list_mappings", Map.of())).get("mapping_revision"));
        AtomicInteger dispatches = new AtomicInteger();
        ToolContext drifting = contextWithClosureDrift(project, dispatches);

        CallToolResult result = call(drifting, "add_mapping", addArguments(revision));

        assertEquals(Boolean.TRUE, result.isError());
        assertEquals("mutation_guard_failed", structured(result).get("code"));
        assertEquals(true, details(result).get("effects_prevented"));
        assertTrue(dispatches.get() >= 5, "the guard must recapture the live closure");
        assertFalse(Files.exists(project.resolve(".protege-mcp/mappings.sssom.tsv")));
    }

    @Test
    void invalidMutationInputIsReportedAsPrevented(@TempDir Path temporary) throws Exception {
        Path project = temporary.resolve("project");
        writePolicy(project);
        ToolContext context = context(project);
        Map<String, Object> add = addArguments("not-a-revision");

        CallToolResult result = call(context, "add_mapping", add);

        assertEquals(Boolean.TRUE, result.isError());
        assertEquals("invalid_request", structured(result).get("code"));
        assertEquals(true, details(result).get("effects_prevented"));
        assertFalse(Files.exists(project.resolve(".protege-mcp/mappings.sssom.tsv")));
    }

    private static ToolContext context(Path project) throws Exception {
        return context(project, null);
    }

    private static ToolContext context(Path project, WriteConfirmer confirmer) throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLDataFactory data = manager.getOWLDataFactory();
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(
                data.getOWLClass(IRI.create(ONTOLOGY + "#A"))));
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(
                data.getOWLClass(IRI.create(ONTOLOGY + "#B"))));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.over(ontology));
        McpServerController controller = new McpServerController(access);
        return new ToolContext(access, controller, confirmer);
    }

    private static ToolContext contextWithClosureDrift(Path project, AtomicInteger dispatches)
            throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLDataFactory data = manager.getOWLDataFactory();
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(
                data.getOWLClass(IRI.create(ONTOLOGY + "#A"))));
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(
                data.getOWLClass(IRI.create(ONTOLOGY + "#B"))));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        AtomicBoolean changed = new AtomicBoolean();
        OntologyAccess access = HeadlessAccess.overHookedDispatches(FakeModelManager.over(ontology),
                () -> {
                    if (changed.compareAndSet(false, true)) {
                        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(
                                data.getOWLClass(IRI.create(ONTOLOGY + "#late"))));
                    }
                }, 4, dispatches);
        return new ToolContext(access, new McpServerController(access));
    }

    private static Map<String, Object> addArguments(String revision) {
        Map<String, Object> mapping = new LinkedHashMap<>();
        mapping.put("subject_id", ONTOLOGY + "#A");
        mapping.put("predicate_id", "skos:exactMatch");
        mapping.put("object_id", ONTOLOGY + "#B");
        mapping.put("mapping_justification", "semapv:ManualMappingCuration");
        Map<String, Object> add = new LinkedHashMap<>();
        add.put("expected_mapping_revision", revision);
        add.put("mapping", mapping);
        add.put("mapping_set_id", "https://example.org/mappings");
        add.put("license", "https://creativecommons.org/licenses/by/4.0/");
        add.put("confirm", true);
        return add;
    }

    private static void writePolicy(Path project) throws Exception {
        String policy = ProjectPolicyFixtures.minimalPolicy("mapping-live", ONTOLOGY)
                .replace("plugin_version: '>=0.9.0'", "plugin_version: '>=0.9.0'")
                + "prefixes:\n  skos: http://www.w3.org/2004/02/skos/core#\n"
                + "mappings:\n"
                + "  path: .protege-mcp/mappings.sssom.tsv\n"
                + "  allowed_predicates: [skos:exactMatch]\n"
                + "  allowed_sources: []\n"
                + "  allowed_licenses: [https://creativecommons.org/licenses/by/4.0/]\n"
                + "  require_license: true\n"
                + "  required_findings: []\n"
                + "  directional_cycle_policy:\n"
                + "    skos:broadMatch: error\n"
                + "    skos:narrowMatch: error\n"
                + "  many_to_one_rules: []\n"
                + "validation:\n  required_stages: [structural]\n";
        ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"), policy);
    }

    private static CallToolResult call(ToolContext context, String name,
            Map<String, Object> arguments) {
        ToolRegistry registry = new ToolRegistry();
        MappingTools.register(registry, context);
        for (SyncToolSpecification specification : registry.build()) {
            if (name.equals(specification.tool().name())) {
                return specification.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(name, arguments));
            }
        }
        throw new AssertionError("No mapping tool named " + name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult result) {
        return (Map<String, Object>) result.structuredContent();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> details(CallToolResult result) {
        return (Map<String, Object>) structured(result).get("details");
    }

    @Test
    void mintOnlyCommitWithStaleRevisionsRefusesBeforeMutatingOntology(@TempDir Path project)
            throws Exception {
        writePolicy(project);
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory data = manager.getOWLDataFactory();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(data.getOWLClass(IRI.create(ONTOLOGY + "#A"))));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.over(ontology));
        ToolContext context = new ToolContext(access, new McpServerController(access));

        Map<String, Object> preview = structured(call(context, "preview_mapping_triage", Map.of()));
        String candRev = (String) preview.get("candidate_revision");
        CallToolResult staged = call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "mode", "replace",
                "confirm", true,
                "mint_candidates", List.of(Map.of(
                        "mint_id", "m1",
                        "label", "ShouldNotMint",
                        "proposed_iri", ONTOLOGY + "#ShouldNotMint"))));
        assertFalse(Boolean.TRUE.equals(staged.isError()), () -> String.valueOf(staged.structuredContent()));

        String bogus = "sha256:" + "0".repeat(64);
        CallToolResult refused = call(context, "commit_mapping_triage", Map.of(
                "expected_mapping_revision", bogus,
                "expected_candidate_revision", bogus,
                "accept_mint_ids", List.of("m1"),
                "confirm", true));
        assertTrue(Boolean.TRUE.equals(refused.isError()));
        assertEquals("mapping_revision_conflict", structured(refused).get("code"));
        assertFalse(ontology.containsClassInSignature(IRI.create(ONTOLOGY + "#ShouldNotMint")),
                "stale revision must never mutate the active ontology");
    }

    @Test
    void commitMappingTriageConfirmationDisclosesMintedClassesAndActiveOntology(@TempDir Path project)
            throws Exception {
        writePolicy(project);
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory data = manager.getOWLDataFactory();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(data.getOWLClass(IRI.create(ONTOLOGY + "#A"))));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.over(ontology));
        java.util.List<String> prompts = new java.util.ArrayList<>();
        WriteConfirmer confirmer = summary -> {
            prompts.add(summary);
            return false; // decline so we inspect the exact confirmation message
        };
        McpServerController controller = new McpServerController(access, confirmer);
        ToolContext context = new ToolContext(access, controller, confirmer);
        var prefs = io.github.hakjuoh.protege_mcp.config.McpConfig.prefs();
        boolean prevConfirm = prefs.getBoolean(
                io.github.hakjuoh.protege_mcp.config.McpConfig.KEY_CONFIRM_WRITES, false);
        try {
            prefs.putBoolean(io.github.hakjuoh.protege_mcp.config.McpConfig.KEY_CONFIRM_WRITES, false);
            Map<String, Object> preview = structured(call(context, "preview_mapping_triage", Map.of()));
            String mapRev = (String) preview.get("mapping_revision");
            String candRev = (String) preview.get("candidate_revision");
            CallToolResult staged = call(context, "stage_mapping_candidates", Map.of(
                    "expected_candidate_revision", candRev,
                    "mode", "replace",
                    "confirm", true,
                    "mint_candidates", List.of(Map.of(
                            "mint_id", "m1",
                            "label", "Foo",
                            "proposed_iri", ONTOLOGY + "#Foo"))));
            String nextCandRev = (String) structured(staged).get("candidate_revision");

            prefs.putBoolean(io.github.hakjuoh.protege_mcp.config.McpConfig.KEY_CONFIRM_WRITES, true);
            CallToolResult declined = call(context, "commit_mapping_triage", Map.of(
                    "expected_mapping_revision", mapRev,
                    "expected_candidate_revision", nextCandRev,
                    "accept_mint_ids", List.of("m1"),
                    "confirm", true));
            assertTrue(Boolean.TRUE.equals(declined.isError()));
            assertEquals(1, prompts.size());
            String prompt = prompts.get(0);
            assertTrue(prompt.contains("mappings.sssom.tsv"), prompt);
            assertTrue(prompt.contains("mint 1 class"), prompt);
            assertTrue(prompt.contains(ONTOLOGY + "#Foo"), prompt);
            assertTrue(prompt.contains(ONTOLOGY), prompt);
            assertFalse(ontology.containsClassInSignature(IRI.create(ONTOLOGY + "#Foo")));
        } finally {
            prefs.putBoolean(io.github.hakjuoh.protege_mcp.config.McpConfig.KEY_CONFIRM_WRITES, prevConfirm);
        }
    }

    @Test
    void mintWithPreexistingIriIsRefusedWithoutDeletingExistingAxiomsOrMintCandidates(
            @TempDir Path project) throws Exception {
        writePolicy(project);
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory data = manager.getOWLDataFactory();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        var clsA = data.getOWLClass(IRI.create(ONTOLOGY + "#A"));
        var clsB = data.getOWLClass(IRI.create(ONTOLOGY + "#B"));
        OWLAxiom declA = data.getOWLDeclarationAxiom(clsA);
        OWLAxiom labelA = data.getOWLAnnotationAssertionAxiom(
                data.getRDFSLabel(), clsA.getIRI(), data.getOWLLiteral("Alpha", "en"));
        OWLAxiom declB = data.getOWLDeclarationAxiom(clsB);
        manager.addAxiom(ontology, declA);
        manager.addAxiom(ontology, labelA);
        manager.addAxiom(ontology, declB);
        assertEquals(3, ontology.getAxiomCount());

        OntologyAccess access = HeadlessAccess.over(FakeModelManager.over(ontology));
        ToolContext context = new ToolContext(access, new McpServerController(access));

        Map<String, Object> preview = structured(call(context, "preview_mapping_triage", Map.of()));
        String mapRev = String.valueOf(preview.get("mapping_revision"));
        String candRev = String.valueOf(preview.get("candidate_revision"));

        Map<String, Object> staged = structured(call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "mode", "replace",
                "confirm", true,
                "mint_candidates", List.of(Map.of(
                        "mint_id", "m1",
                        "label", "Alpha",
                        "proposed_iri", ONTOLOGY + "#A",
                        "subject_id", ONTOLOGY + "#B")))));
        String nextCandRev = String.valueOf(staged.get("candidate_revision"));

        CallToolResult refused = call(context, "commit_mapping_triage", Map.of(
                "expected_mapping_revision", mapRev,
                "expected_candidate_revision", nextCandRev,
                "accept_mint_ids", List.of("m1"),
                "confirm", true));

        assertEquals(Boolean.TRUE, refused.isError(), () -> String.valueOf(refused));
        assertEquals("mint_entity_exists", structured(refused).get("code"));
        assertEquals(true, details(refused).get("effects_prevented"));
        assertEquals(3, ontology.getAxiomCount());
        assertTrue(ontology.containsAxiom(declA));
        assertTrue(ontology.containsAxiom(labelA));
        assertTrue(ontology.containsAxiom(declB));
        assertEquals(1, MintCandidateStore.read(project).size());
        assertEquals("m1", MintCandidateStore.read(project).get(0).mintId());
    }

    @Test
    void mintValidationFailureRollsBackOnlyNewAxiomsAndPreservesPreexistingAndMintCandidates(
            @TempDir Path project) throws Exception {
        writePolicy(project);
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory data = manager.getOWLDataFactory();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        var clsA = data.getOWLClass(IRI.create(ONTOLOGY + "#A"));
        var clsB = data.getOWLClass(IRI.create(ONTOLOGY + "#B"));
        IRI freshIri = IRI.create(ONTOLOGY + "#Fresh");
        OWLAxiom declA = data.getOWLDeclarationAxiom(clsA);
        OWLAxiom declB = data.getOWLDeclarationAxiom(clsB);
        // Undeclared IRI with a pre-existing rdfs:label annotation must remain intact after rollback.
        OWLAxiom preexistingLabel = data.getOWLAnnotationAssertionAxiom(
                data.getRDFSLabel(), freshIri, data.getOWLLiteral("Fresh", "en"));
        manager.addAxiom(ontology, declA);
        manager.addAxiom(ontology, declB);
        manager.addAxiom(ontology, preexistingLabel);
        assertEquals(3, ontology.getAxiomCount());

        OntologyAccess access = HeadlessAccess.over(FakeModelManager.over(ontology));
        ToolContext context = new ToolContext(access, new McpServerController(access));

        Map<String, Object> preview = structured(call(context, "preview_mapping_triage", Map.of()));
        String mapRev = String.valueOf(preview.get("mapping_revision"));
        String candRev = String.valueOf(preview.get("candidate_revision"));

        Map<String, Object> staged = structured(call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "mode", "replace",
                "confirm", true,
                "mint_candidates", List.of(Map.of(
                        "mint_id", "m1",
                        "label", "Fresh",
                        "definition", "A brand new term.",
                        "proposed_iri", freshIri.toString(),
                        "subject_id", ONTOLOGY + "#B")))));
        String nextCandRev = String.valueOf(staged.get("candidate_revision"));

        // Missing license / mapping_set_id fails canonical validation under require_license=true.
        CallToolResult failed = call(context, "commit_mapping_triage", Map.of(
                "expected_mapping_revision", mapRev,
                "expected_candidate_revision", nextCandRev,
                "accept_mint_ids", List.of("m1"),
                "confirm", true));

        assertEquals(Boolean.TRUE, failed.isError(), () -> String.valueOf(failed));
        assertEquals("mapping_validation_failed", structured(failed).get("code"));
        assertEquals(true, details(failed).get("effects_prevented"));
        assertEquals(3, ontology.getAxiomCount());
        assertFalse(ontology.containsClassInSignature(freshIri));
        assertTrue(ontology.containsAxiom(preexistingLabel),
                "pre-existing annotation axiom on the proposed IRI must survive rollback");
        assertTrue(ontology.containsAxiom(declA));
        assertTrue(ontology.containsAxiom(declB));
        assertEquals(1, MintCandidateStore.read(project).size());
        assertEquals("m1", MintCandidateStore.read(project).get(0).mintId());
        assertFalse(Files.exists(project.resolve(".protege-mcp/mappings.sssom.tsv")));
        assertFalse(Files.exists(project.resolve(".protege-mcp/mapping-candidates.sssom.tsv")));
    }

    @Test
    void mintRollbackFailureSurfacesOutcomeUnknownInsteadOfEffectsPrevented(@TempDir Path project)
            throws Exception {
        writePolicy(project);
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory data = manager.getOWLDataFactory();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(data.getOWLClass(IRI.create(ONTOLOGY + "#B"))));

        OWLModelManager base = FakeModelManager.over(ontology);
        AtomicInteger applyCalls = new AtomicInteger();
        OWLModelManager failingRollback = (OWLModelManager) Proxy.newProxyInstance(
                FakeModelManager.class.getClassLoader(),
                new Class<?>[] {OWLModelManager.class},
                (proxy, method, args) -> {
                    if ("applyChanges".equals(method.getName()) && applyCalls.incrementAndGet() == 2) {
                        throw new RuntimeException("simulated rollback failure");
                    }
                    try {
                        return method.invoke(base, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        OntologyAccess access = HeadlessAccess.over(failingRollback);
        ToolContext context = new ToolContext(access, new McpServerController(access));

        Map<String, Object> preview = structured(call(context, "preview_mapping_triage", Map.of()));
        String mapRev = String.valueOf(preview.get("mapping_revision"));
        String candRev = String.valueOf(preview.get("candidate_revision"));

        Map<String, Object> staged = structured(call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "mode", "replace",
                "confirm", true,
                "mint_candidates", List.of(Map.of(
                        "mint_id", "m1",
                        "label", "RollbackFail",
                        "proposed_iri", ONTOLOGY + "#RollbackFail",
                        "subject_id", ONTOLOGY + "#B")))));
        String nextCandRev = String.valueOf(staged.get("candidate_revision"));

        CallToolResult failed = call(context, "commit_mapping_triage", Map.of(
                "expected_mapping_revision", mapRev,
                "expected_candidate_revision", nextCandRev,
                "accept_mint_ids", List.of("m1"),
                "confirm", true));

        assertEquals(Boolean.TRUE, failed.isError(), () -> String.valueOf(failed));
        assertEquals("mint_rollback_failed", structured(failed).get("code"));
        assertEquals(true, details(failed).get("outcome_unknown"));
        assertEquals(true, details(failed).get("mutation_outcome_unknown"));
        assertEquals(true, details(failed).get("retry_requires_state_check"));
        assertFalse(Boolean.TRUE.equals(details(failed).get("effects_prevented")));
        assertEquals("mapping_validation_failed", details(failed).get("cause_code"));
        assertEquals(1, MintCandidateStore.read(project).size());
    }

    @Test
    void mintDuplicateProposedIriInSameBatchIsRefusedBeforeMutation(@TempDir Path project)
            throws Exception {
        writePolicy(project);
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory data = manager.getOWLDataFactory();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(data.getOWLClass(IRI.create(ONTOLOGY + "#A"))));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.over(ontology));
        ToolContext context = new ToolContext(access, new McpServerController(access));

        Map<String, Object> preview = structured(call(context, "preview_mapping_triage", Map.of()));
        String mapRev = String.valueOf(preview.get("mapping_revision"));
        String candRev = String.valueOf(preview.get("candidate_revision"));

        Map<String, Object> staged = structured(call(context, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "mode", "replace",
                "confirm", true,
                "mint_candidates", List.of(
                        Map.of("mint_id", "m1", "label", "DupOne", "proposed_iri", ONTOLOGY + "#Dup"),
                        Map.of("mint_id", "m2", "label", "DupTwo", "proposed_iri", ONTOLOGY + "#Dup")))));
        String nextCandRev = String.valueOf(staged.get("candidate_revision"));

        CallToolResult refused = call(context, "commit_mapping_triage", Map.of(
                "expected_mapping_revision", mapRev,
                "expected_candidate_revision", nextCandRev,
                "accept_mint_ids", List.of("m1", "m2"),
                "confirm", true));

        assertEquals(Boolean.TRUE, refused.isError(), () -> String.valueOf(refused));
        assertEquals("mint_duplicate_iri", structured(refused).get("code"));
        assertEquals(true, details(refused).get("effects_prevented"));
        assertFalse(ontology.containsClassInSignature(IRI.create(ONTOLOGY + "#Dup")));
        assertEquals(2, MintCandidateStore.read(project).size());
    }
}
