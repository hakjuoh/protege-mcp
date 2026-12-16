package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.github.hakjuoh.protege_mcp.prompts.PromptCatalog;
import io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog;
import io.github.hakjuoh.protege_mcp.server.McpServerManager;
import io.github.hakjuoh.protege_mcp.tools.ToolCatalog;
import io.github.hakjuoh.protege_mcp.tools.ToolContext;
import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.GetPromptRequest;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.PromptArgument;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

/**
 * Historical public-contract snapshots and backward-compatibility checks for the 0.5.0 surface.
 *
 * <p>The MCP SDK does not expose result schemas for these tools, so the snapshot joins the runtime
 * registration (name, description and input schema) with the documented top-level result fields in
 * {@code docs/tools}. Prompt snapshots also render every template with deterministic sentinel arguments.
 * That makes the baseline reviewable without invoking Protégé or any tool handler.
 *
 * <p>To create a new historical baseline after intentionally changing a public contract, run:
 *
 * <pre>
 * mvn -pl plugin -am -Dtest=PublicContractSnapshotTest \
 *     -Dsurefire.failIfNoSpecifiedTests=false \
 *     -Dprotege.contract.snapshot.update=0.5.1 test
 * </pre>
 *
 * The generated files are still reviewed and committed like source. Normal test runs never write files.
 * The published baseline can never be regenerated; any other already-existing snapshot pair is only
 * rewritten when {@code -Dprotege.contract.snapshot.overwrite=true} is passed as well, so an unreleased
 * draft can iterate but a committed golden is never clobbered by a copy-pasted command.
 */
class PublicContractSnapshotTest {

    private static final String BASELINE = "0.5.0";
    private static final String V072_BASELINE = "0.7.2";
    private static final String V080_BASELINE = "0.8.0";
    private static final String V081_BASELINE = "0.8.1";
    private static final String V082_BASELINE = "0.8.2";
    private static final String V083_BASELINE = "0.8.3";
    private static final String V084_BASELINE = "0.8.4";
    private static final String V085_BASELINE = "0.8.5";
    private static final String V086_BASELINE = "0.8.6";
    private static final String V090_BASELINE = "0.9.0";
    private static final String UPDATE_PROPERTY = "protege.contract.snapshot.update";
    private static final String OVERWRITE_PROPERTY = "protege.contract.snapshot.overwrite";
    private static final Pattern RELEASE = Pattern.compile("[0-9]+\\.[0-9]+\\.[0-9]+");
    private static final Pattern TOOL_HEADING = Pattern.compile("^## `([^`]+)`$");
    private static final Pattern CODE_SPAN = Pattern.compile("`([a-z][a-z0-9_]*)`");
    private static final Path CONTRACT_DIR = Path.of("plugin", "src", "test", "resources", "contracts");
    private static final Path TOOL_DOCS_DIR = Path.of("docs", "tools");
    private static final Path PROMPT_DOC = Path.of("docs", "prompts.md");
    /** Explicit review point for a future release that intentionally changes tool guidance. */
    private static final Set<String> INTENTIONAL_TOOL_DESCRIPTION_CHANGES_SINCE_V050 = Set.of(
            "add_axiom", "add_subclass_of", "apply_changes", "create_properties", "create_terms",
            "remove_axiom",
            // list_reasoners now guarantees one row per factory even when display names collide,
            // preserving the ids needed to disambiguate selection.
            "list_reasoners", "load_ontology", "run_qc_suite", "save_ontology",
            // set_reasoner now documents the shared unique-or-fail reference resolution (a
            // version-less name must match exactly ONE installed reasoner); same accepted inputs.
            "set_reasoner",
            // search_entities keeps the same arguments while documenting additive synonym,
            // explanation, collision, and review-only result fields.
            "search_entities",
            // add_competency_question and list_competency_questions retain existing behavior while
            // documenting additive query_lang='dl', scoping/filtering, and coverage arguments.
            "add_competency_question", "list_competency_questions",
            // 0.9.0 Refactor parity extensions: rename_entity adds optional 'scope'; set_ontology_id
            // adds optional 'update_entity_iris', 'update_imports', 'scope', and 'preview';
            // Slice 2 adds 'scope' to delete_entity, 'ontology' to preview_changes, and
            // 'migrate_references'/'scope' to deprecate_entity.
            // Slice 3 adds File/Tools/Reasoner parity to run_reasoner, get_axioms_for_entity,
            // load_ontology, save_ontology, and list_reasoners.
            "rename_entity", "set_ontology_id", "delete_entity", "preview_changes", "deprecate_entity",
            "run_reasoner", "get_axioms_for_entity", "summarize_ontology");
    /** Reviewed additive 0.8 guidance; the immutable 0.7.2 snapshot itself is never rewritten. */
    private static final Set<String> INTENTIONAL_TOOL_DESCRIPTION_CHANGES_SINCE_V072 = Set.of(
            "add_axiom", "add_competency_question", "add_subclass_of", "apply_changes",
            "commit_change_set", "create_properties", "create_terms", "get_project_policy",
            "inspect_imports", "list_competency_questions", "preview_change_set", "remove_axiom",
            "rename_entity", "set_ontology_id", "delete_entity", "preview_changes", "deprecate_entity",
            "run_reasoner", "get_axioms_for_entity", "load_ontology", "save_ontology", "list_reasoners",
            "summarize_ontology", "validate_project_policy", "run_project_qc",
            // The template now creates the matching interoperability metadata and validates the
            // saved active ontology immediately instead of advertising an intentionally invalid file.
            "write_project_policy_template");
    /**
     * MCP 2025-11-25 standard ToolAnnotations are intentionally published for every tool in 0.8.1.
     * Titles and icons remain independently frozen below so this allowance cannot hide other changes.
     */
    private static final Set<String> INTENTIONAL_TOOL_ANNOTATION_CHANGES_SINCE_V050 =
            Set.copyOf(ToolCapabilityCatalog.names());
    /**
     * Explicit review point for {@code tool.argument} description text that changed guidance without
     * changing the argument's shape, type, or accepted values ({@code run_qc_suite.stages} now names
     * the governance stage the runtime always accepted).
     */
    private static final Set<String> INTENTIONAL_ARGUMENT_DESCRIPTION_CHANGES_SINCE_V050 = Set.of(
            "apply_changes.timeout_ms", "apply_changes.verify", "run_qc_suite.stages",
            // The verified-apply timeout_ms is now exact-bounded (1-3600000, rejected not coerced);
            // the wire schema shape is unchanged, only the documented meaning was tightened.
            "create_terms.timeout_ms", "create_properties.timeout_ms",
            // The reasoner reference now documents the unique-or-fail resolution rule (a full
            // display name pins an exact version); still a plain string, same accepted values.
            "set_reasoner.reasoner",
            // Both starter labels now describe their actual behavior: they use the saved active
            // ontology and only pin a reasoner when the installed selection is unambiguous.
            "write_project_policy_template.profile",
            // query and query_lang retain 'sparql' defaults while documenting query_lang='dl'.
            "add_competency_question.query", "add_competency_question.query_lang",
            // search_entities.query and get_entity_context.entity now document mutual exclusion with batch mode.
            "search_entities.query", "get_entity_context.entity",
            // load_ontology.source documents optional omission when reload=true.
            "load_ontology.source");
    /** Explicit review point for a future release that intentionally rewrites workflow guidance. */
    private static final Set<String> INTENTIONAL_PROMPT_TEXT_CHANGES_SINCE_V050 = Set.of(
            "audit_ontology", "add_subclass_safely", "model_domain", "refactor_entity_safely",
            "release_readiness_check", "author_competency_question", "author_definition_qc",
            "audit_axioms_aba", "find_and_fix_unsatisfiable", "triage_mappings");
    /** Reviewed required-argument relaxations where a single-item required field became optional alongside a batch/draft alternative. */
    private static final Map<String, Set<String>> INTENTIONAL_REQUIRED_RELAXATIONS_SINCE_V050 = Map.of(
            "search_entities", Set.of("query"),
            "get_entity_context", Set.of("entity"),
            "add_competency_question", Set.of("query"),
            "load_ontology", Set.of("source"));
    /** Reviewed schema widenings where an argument now accepts additional structured object forms alongside legacy strings. */
    private static final Set<String> INTENTIONAL_ARGUMENT_WIDENINGS_SINCE_V050 = Set.of(
            "add_competency_question.expected",
            "write_project_policy_template.profile",
            "apply_changes.operations",
            "preview_changes.operations",
            "preview_change_set.operations");
    /** Explicit review point for prompt titles, metadata, or icons. */
    private static final Set<String> INTENTIONAL_PROMPT_METADATA_CHANGES_SINCE_V050 = Set.of();

    @SuppressWarnings("deprecation")
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private static Map<String, Object> currentTools;
    private static Map<String, Object> currentPrompts;
    private static Map<String, Object> baselineTools;
    private static Map<String, Object> baselinePrompts;
    private static Map<String, Object> v072Tools;
    private static Map<String, Object> v072Prompts;
    private static Map<String, Object> v080Tools;
    private static Map<String, Object> v080Prompts;
    private static Map<String, Object> v081Tools;
    private static Map<String, Object> v081Prompts;
    private static Map<String, Object> v082Tools;
    private static Map<String, Object> v082Prompts;
    private static Map<String, Object> v083Tools;
    private static Map<String, Object> v083Prompts;
    private static Map<String, Object> v084Tools;
    private static Map<String, Object> v084Prompts;
    private static Map<String, Object> v085Tools;
    private static Map<String, Object> v085Prompts;
    private static Map<String, Object> v086Tools;
    private static Map<String, Object> v086Prompts;
    private static Map<String, Object> v090Tools;
    private static Map<String, Object> v090Prompts;

    @BeforeAll
    static void captureAndOptionallyWrite() throws IOException {
        currentTools = captureTools(McpServerManager.SERVER_VERSION, false);
        currentPrompts = capturePrompts(McpServerManager.SERVER_VERSION);

        String update = System.getProperty(UPDATE_PROPERTY);
        if (update != null && !update.isBlank()) {
            validateUpdateVersion(update);
            Files.createDirectories(CONTRACT_DIR);
            Files.writeString(toolSnapshot(update), canonical(captureTools(update,
                    V072_BASELINE.equals(update))), StandardCharsets.UTF_8);
            Files.writeString(promptSnapshot(update), canonical(capturePrompts(update)), StandardCharsets.UTF_8);
        }

        baselineTools = read(toolSnapshot(BASELINE));
        baselinePrompts = read(promptSnapshot(BASELINE));
        v072Tools = read(toolSnapshot(V072_BASELINE));
        v072Prompts = read(promptSnapshot(V072_BASELINE));
        v080Tools = read(toolSnapshot(V080_BASELINE));
        v080Prompts = read(promptSnapshot(V080_BASELINE));
        v081Tools = read(toolSnapshot(V081_BASELINE));
        v081Prompts = read(promptSnapshot(V081_BASELINE));
        if (Files.exists(toolSnapshot(V082_BASELINE))) {
            v082Tools = read(toolSnapshot(V082_BASELINE));
            v082Prompts = read(promptSnapshot(V082_BASELINE));
        }
        if (Files.exists(toolSnapshot(V083_BASELINE))) {
            v083Tools = read(toolSnapshot(V083_BASELINE));
            v083Prompts = read(promptSnapshot(V083_BASELINE));
        }
        if (Files.exists(toolSnapshot(V084_BASELINE))) {
            v084Tools = read(toolSnapshot(V084_BASELINE));
            v084Prompts = read(promptSnapshot(V084_BASELINE));
        }
        if (Files.exists(toolSnapshot(V085_BASELINE))) {
            v085Tools = read(toolSnapshot(V085_BASELINE));
            v085Prompts = read(promptSnapshot(V085_BASELINE));
        }
        if (Files.exists(toolSnapshot(V086_BASELINE))) {
            v086Tools = read(toolSnapshot(V086_BASELINE));
            v086Prompts = read(promptSnapshot(V086_BASELINE));
        }
        if (Files.exists(toolSnapshot(V090_BASELINE))) {
            v090Tools = read(toolSnapshot(V090_BASELINE));
            v090Prompts = read(promptSnapshot(V090_BASELINE));
        }
    }

    @Test
    void publishedBaselineCannotBeOverwrittenByTheUpdateSwitch() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> validateUpdateVersion(BASELINE));
        assertTrue(error.getMessage().contains("immutable"));
    }

    @Test
    void existingDraftSnapshotsRequireAnExplicitOverwriteFlagAndTheBaselineStaysImmutable(
            @TempDir Path contractDir) throws IOException {
        Files.writeString(toolSnapshot(contractDir, "9.9.9"), "{}\n", StandardCharsets.UTF_8);
        // The suite itself may run with -Dprotege.contract.snapshot.overwrite=true (that is the
        // documented draft-regeneration flow), so pin the property for both assertions and put the
        // caller's value back afterwards.
        String callerFlag = System.getProperty(OVERWRITE_PROPERTY);
        try {
            System.clearProperty(OVERWRITE_PROPERTY);
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> validateUpdateVersion("9.9.9", contractDir));
            assertTrue(error.getMessage().contains(OVERWRITE_PROPERTY));

            System.setProperty(OVERWRITE_PROPERTY, "true");
            validateUpdateVersion("9.9.9", contractDir);
            IllegalArgumentException baseline = assertThrows(IllegalArgumentException.class,
                    () -> validateUpdateVersion(BASELINE, contractDir));
            assertTrue(baseline.getMessage().contains("immutable"),
                    "the overwrite flag must never unlock the published baseline");
            Files.writeString(toolSnapshot(contractDir, V072_BASELINE), "{}\n");
            IllegalArgumentException v072 = assertThrows(IllegalArgumentException.class,
                    () -> validateUpdateVersion(V072_BASELINE, contractDir));
            assertTrue(v072.getMessage().contains("immutable"),
                    "the overwrite flag must never unlock the 0.7.2 baseline");
        } finally {
            if (callerFlag == null) {
                System.clearProperty(OVERWRITE_PROPERTY);
            } else {
                System.setProperty(OVERWRITE_PROPERTY, callerFlag);
            }
        }
    }

    @Test
    void v050GoldensAreCanonicalAndHaveThePublishedCardinality() throws IOException {
        assertEquals(66, entries(baselineTools, "tools").size(), "0.5.0 published 66 tools");
        assertEquals(11, entries(baselinePrompts, "prompts").size(), "0.5.0 published 11 prompts");
        assertEquals(canonical(baselineTools), Files.readString(toolSnapshot(BASELINE)),
                "tool golden must use the canonical formatter");
        assertEquals(canonical(baselinePrompts), Files.readString(promptSnapshot(BASELINE)),
                "prompt golden must use the canonical formatter");
        assertUnique(entries(baselineTools, "tools"));
        assertUnique(entries(baselinePrompts, "prompts"));
    }

    @Test
    void allRuntimeToolsRetainTheV050InputContractAndDocumentedResults() {
        Map<String, Map<String, Object>> current = byName(entries(currentTools, "tools"));
        for (Map<String, Object> oldTool : entries(baselineTools, "tools")) {
            String name = string(oldTool, "name");
            Map<String, Object> now = current.get(name);
            assertNotNull(now, () -> "0.5.0 tool was removed: " + name);
            assertInputSchemaBackwardCompatible(name,
                    node(oldTool.get("input_schema")), node(now.get("input_schema")));
            if (!INTENTIONAL_TOOL_DESCRIPTION_CHANGES_SINCE_V050.contains(name)) {
                assertEquals(oldTool.get("description"), now.get("description"),
                        () -> name + " changed its public tool description without review");
            }
            for (String field : List.of("title", "icons")) {
                assertEquals(node(oldTool.get(field)), node(now.get(field)),
                        () -> name + " changed public tool field " + field + " without review");
            }
            if (!INTENTIONAL_TOOL_ANNOTATION_CHANGES_SINCE_V050.contains(name)) {
                assertEquals(node(oldTool.get("annotations")), node(now.get("annotations")),
                        () -> name + " changed public tool annotations without review");
            }

            Set<String> oldFields = strings(oldTool.get("documented_result_fields"));
            Set<String> nowFields = strings(now.get("documented_result_fields"));
            assertTrue(nowFields.containsAll(oldFields), () -> name
                    + " documentation dropped result fields: " + difference(oldFields, nowFields));
        }
    }

    @Test
    void v072GoldensFreezeTheCompletePre08Surface() throws IOException {
        assertEquals(85, entries(v072Tools, "tools").size(), "0.7.2 published 85 tools");
        assertEquals(11, entries(v072Prompts, "prompts").size(), "0.7.2 published 11 prompts");
        assertEquals(Legacy072ToolContracts.liveToolNames(),
                byName(entries(v072Tools, "tools")).keySet(),
                "the legacy exception allowlist must be derived from the immutable 0.7.2 golden");
        assertEquals(canonical(v072Tools), Files.readString(toolSnapshot(V072_BASELINE)));
        assertEquals(canonical(v072Prompts), Files.readString(promptSnapshot(V072_BASELINE)));
        assertUnique(entries(v072Tools, "tools"));
        assertUnique(entries(v072Prompts, "prompts"));
    }

    @Test
    void v080GoldensFreezeTheCompleteReleaseCandidateSurface() throws IOException {
        assertEquals(104, entries(v080Tools, "tools").size(),
                "0.8.0 published 104 tools");
        assertEquals(11, entries(v080Prompts, "prompts").size(),
                "0.8.0 retains 11 prompts");
        assertEquals(canonical(v080Tools), Files.readString(toolSnapshot(V080_BASELINE)));
        assertEquals(canonical(v080Prompts), Files.readString(promptSnapshot(V080_BASELINE)));
        assertUnique(entries(v080Tools, "tools"));
        assertUnique(entries(v080Prompts, "prompts"));
    }

    @Test
    void v081GoldensFreezeThePreviousReleaseSurface() throws IOException {
        assertEquals(105, entries(v081Tools, "tools").size(),
                "0.8.1 release candidate exposes 105 tools");
        assertEquals(11, entries(v081Prompts, "prompts").size(),
                "0.8.1 retains 11 prompts");
        assertEquals(canonical(v081Tools), Files.readString(toolSnapshot(V081_BASELINE)));
        assertEquals(canonical(v081Prompts), Files.readString(promptSnapshot(V081_BASELINE)));
        assertUnique(entries(v081Tools, "tools"));
        assertUnique(entries(v081Prompts, "prompts"));
    }

    @Test
    void v082GoldensFreezeThePreviousReleaseSurface() throws IOException {
        assertNotNull(v082Tools, "0.8.2 tools golden snapshot must exist");
        assertNotNull(v082Prompts, "0.8.2 prompts golden snapshot must exist");
        assertEquals(109, entries(v082Tools, "tools").size(),
                "0.8.2 published 109 tools");
        assertEquals(11, entries(v082Prompts, "prompts").size(),
                "0.8.2 retains 11 prompts");
        assertEquals(canonical(v082Tools), Files.readString(toolSnapshot(V082_BASELINE)));
        assertEquals(canonical(v082Prompts), Files.readString(promptSnapshot(V082_BASELINE)));
        assertUnique(entries(v082Tools, "tools"));
        assertUnique(entries(v082Prompts, "prompts"));
    }

    @Test
    void v083GoldensFreezeThePreviousReleaseSurface() throws IOException {
        assertNotNull(v083Tools, "0.8.3 tools golden snapshot must exist");
        assertNotNull(v083Prompts, "0.8.3 prompts golden snapshot must exist");
        assertEquals(110, entries(v083Tools, "tools").size(),
                "0.8.3 published 110 tools");
        assertEquals(13, entries(v083Prompts, "prompts").size(),
                "0.8.3 exposes 13 prompts");
        assertEquals(canonical(v083Tools), Files.readString(toolSnapshot(V083_BASELINE)));
        assertEquals(canonical(v083Prompts), Files.readString(promptSnapshot(V083_BASELINE)));
        assertUnique(entries(v083Tools, "tools"));
        assertUnique(entries(v083Prompts, "prompts"));
    }

    @Test
    void v084GoldensAreCanonicalAndHaveThePublishedCardinality() throws IOException {
        assertNotNull(v084Tools, "0.8.4 tools golden snapshot must exist");
        assertNotNull(v084Prompts, "0.8.4 prompts golden snapshot must exist");
        assertEquals(117, entries(v084Tools, "tools").size(),
                "0.8.4 exposes 117 tools");
        assertEquals(14, entries(v084Prompts, "prompts").size(),
                "0.8.4 exposes 14 prompts");
        assertEquals(canonical(v084Tools), Files.readString(toolSnapshot(V084_BASELINE)));
        assertEquals(canonical(v084Prompts), Files.readString(promptSnapshot(V084_BASELINE)));
        assertUnique(entries(v084Tools, "tools"));
        assertUnique(entries(v084Prompts, "prompts"));
    }

    @Test
    void v085GoldensAreCanonicalAndHaveThePublishedCardinality() throws IOException {
        assertNotNull(v085Tools, "0.8.5 tools golden snapshot must exist");
        assertNotNull(v085Prompts, "0.8.5 prompts golden snapshot must exist");
        assertEquals(117, entries(v085Tools, "tools").size(),
                "0.8.5 exposes 117 tools");
        assertEquals(14, entries(v085Prompts, "prompts").size(),
                "0.8.5 exposes 14 prompts");
        assertEquals(canonical(v085Tools), Files.readString(toolSnapshot(V085_BASELINE)));
        assertEquals(canonical(v085Prompts), Files.readString(promptSnapshot(V085_BASELINE)));
        assertUnique(entries(v085Tools, "tools"));
        assertUnique(entries(v085Prompts, "prompts"));
    }

    @Test
    void v086GoldensAreCanonicalAndHaveThePublishedCardinality() throws IOException {
        assertNotNull(v086Tools, "0.8.6 tools golden snapshot must exist");
        assertNotNull(v086Prompts, "0.8.6 prompts golden snapshot must exist");
        assertEquals(117, entries(v086Tools, "tools").size(),
                "0.8.6 exposes 117 tools");
        assertEquals(14, entries(v086Prompts, "prompts").size(),
                "0.8.6 exposes 14 prompts");
        assertEquals(canonical(v086Tools), Files.readString(toolSnapshot(V086_BASELINE)));
        assertEquals(canonical(v086Prompts), Files.readString(promptSnapshot(V086_BASELINE)));
        assertUnique(entries(v086Tools, "tools"));
        assertUnique(entries(v086Prompts, "prompts"));
    }

    @Test
    void v090GoldensFreezeTheCurrentReleaseCandidateSurface() throws IOException {
        assertNotNull(v090Tools, "0.9.0 tools golden snapshot must exist");
        assertNotNull(v090Prompts, "0.9.0 prompts golden snapshot must exist");
        assertEquals(129, entries(v090Tools, "tools").size(),
                "0.9.0 release candidate exposes 129 tools");
        assertEquals(14, entries(v090Prompts, "prompts").size(),
                "0.9.0 exposes 14 prompts");
        assertEquals(node(v090Tools.get("tools")), node(currentTools.get("tools")),
                "the live tool contract drifted from the 0.9.0 golden");
        assertEquals(node(v090Prompts.get("prompts")), node(currentPrompts.get("prompts")),
                "the live prompt contract drifted from the 0.9.0 golden");
        assertEquals(canonical(v090Tools), Files.readString(toolSnapshot(V090_BASELINE)));
        assertEquals(canonical(v090Prompts), Files.readString(promptSnapshot(V090_BASELINE)));
        assertUnique(entries(v090Tools, "tools"));
        assertUnique(entries(v090Prompts, "prompts"));
    }

    @Test
    void runtimeRetainsEveryV072ContractAndAddsTypedOutputAndErrors() {
        Map<String, Map<String, Object>> current = byName(entries(currentTools, "tools"));
        for (Map<String, Object> oldTool : entries(v072Tools, "tools")) {
            String name = string(oldTool, "name");
            Map<String, Object> now = current.get(name);
            assertNotNull(now, () -> "0.7.2 tool was removed: " + name);
            assertV072ToolCompatible(oldTool, now);
        }

        Map<String, Map<String, Object>> currentPromptRows =
                byName(entries(currentPrompts, "prompts"));
        for (Map<String, Object> oldPrompt : entries(v072Prompts, "prompts")) {
            String name = string(oldPrompt, "name");
            Map<String, Object> now = currentPromptRows.get(name);
            assertNotNull(now, () -> "0.7.2 prompt was removed: " + name);
            for (String field : List.of("title", "description", "arguments", "meta", "icons",
                    "rendered_description", "rendered_messages")) {
                if (INTENTIONAL_PROMPT_TEXT_CHANGES_SINCE_V050.contains(name)
                        && Set.of("description", "rendered_description", "rendered_messages").contains(field)) {
                    continue;
                }
                assertEquals(node(oldPrompt.get(field)), node(now.get(field)),
                        () -> name + " changed its 0.7.2 prompt field " + field);
            }
        }
    }

    @Test
    void versionEightDescriptionAllowancesArePinnedToTheirNewGuidance() {
        Map<String, Map<String, Object>> current = byName(entries(currentTools, "tools"));
        String policy = string(current.get("get_project_policy"), "description");
        assertTrue(policy.contains("policy schema v1, v2, or v3"), policy);
        String projectQc = string(current.get("run_project_qc"), "description");
        assertTrue(projectQc.contains("v2 provider evidence"), projectQc);
        assertTrue(projectQc.contains("provider_evidence_unavailable"), projectQc);
        String addCq = string(current.get("add_competency_question"), "description");
        assertTrue(addCq.contains("Manchester DL"), addCq);
        assertTrue(addCq.contains("source_doc"), addCq);
    }

    @Test
    void v072CompatibilityCheckDetectsAContractMutation() {
        Map<String, Object> oldTool = entries(v072Tools, "tools").get(0);
        Map<String, Object> mutated = new LinkedHashMap<>(
                byName(entries(currentTools, "tools")).get(string(oldTool, "name")));
        mutated.put("description", "silently changed");
        assertThrows(AssertionError.class, () -> assertV072ToolCompatible(oldTool, mutated));
    }

    @Test
    void v072CompatibilityCheckDetectsNestedSchemaMetaAndRegistrationMutants() {
        Map<String, Map<String, Object>> old = byName(entries(v072Tools, "tools"));
        Map<String, Map<String, Object>> current = byName(entries(currentTools, "tools"));

        Map<String, Object> nested = mutable(current.get("search_entities"));
        @SuppressWarnings("unchecked")
        Map<String, Object> input = (Map<String, Object>) nested.get("input_schema");
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) input.get("properties");
        properties.remove("query");
        assertThrows(AssertionError.class,
                () -> assertV072ToolCompatible(old.get("search_entities"), nested));

        Map<String, Object> errorMutant = mutable(current.get("list_ontologies"));
        @SuppressWarnings("unchecked")
        Map<String, Object> meta = (Map<String, Object>) errorMutant.get("meta");
        @SuppressWarnings("unchecked")
        Map<String, Object> errorSchema = (Map<String, Object>) meta.get(
                ToolContractSchemas.ERROR_SCHEMA_META_KEY);
        @SuppressWarnings("unchecked")
        Map<String, Object> errorProperties = (Map<String, Object>) errorSchema.get("properties");
        errorProperties.remove("code");
        assertThrows(AssertionError.class,
                () -> assertV072ToolCompatible(old.get("list_ontologies"), errorMutant));

        current.remove("list_ontologies");
        assertThrows(AssertionError.class,
                () -> assertNotNull(current.get("list_ontologies")));
    }

    @Test
    void allRuntimePromptsRetainTheV050ArgumentContract() {
        Map<String, Map<String, Object>> current = byName(entries(currentPrompts, "prompts"));
        for (Map<String, Object> oldPrompt : entries(baselinePrompts, "prompts")) {
            String name = string(oldPrompt, "name");
            Map<String, Object> now = current.get(name);
            assertNotNull(now, () -> "0.5.0 prompt was removed: " + name);

            Map<String, Map<String, Object>> nowArgs = byName(objects(now.get("arguments")));
            for (Map<String, Object> oldArg : objects(oldPrompt.get("arguments"))) {
                String argName = string(oldArg, "name");
                Map<String, Object> nowArg = nowArgs.get(argName);
                assertNotNull(nowArg, () -> name + " removed argument " + argName);
                assertEquals(oldArg.get("required"), nowArg.get("required"),
                        () -> name + " changed requiredness of " + argName);
                assertEquals(oldArg.get("description"), nowArg.get("description"),
                        () -> name + " silently changed the meaning of " + argName);
            }
            for (Map<String, Object> nowArg : objects(now.get("arguments"))) {
                if (!byName(objects(oldPrompt.get("arguments"))).containsKey(string(nowArg, "name"))) {
                    assertFalse(Boolean.TRUE.equals(nowArg.get("required")),
                            () -> name + " added a new required argument: " + string(nowArg, "name"));
                }
            }
            if (!INTENTIONAL_PROMPT_TEXT_CHANGES_SINCE_V050.contains(name)) {
                assertEquals(oldPrompt.get("description"), now.get("description"),
                        () -> name + " changed its public prompt description without review");
                assertEquals(oldPrompt.get("rendered_description"), now.get("rendered_description"),
                        () -> name + " changed its rendered description without review");
                assertEquals(oldPrompt.get("rendered_messages"), now.get("rendered_messages"),
                        () -> name + " changed its workflow instructions without review");
            }
            if (!INTENTIONAL_PROMPT_METADATA_CHANGES_SINCE_V050.contains(name)) {
                for (String field : List.of("title", "meta", "icons")) {
                    assertEquals(node(oldPrompt.get(field)), node(now.get(field)),
                            () -> name + " changed public prompt field " + field + " without review");
                }
            }
        }
    }

    @Test
    void everyCurrentToolHasAUniqueDocumentationSectionWithResultFields() {
        List<Map<String, Object>> tools = entries(currentTools, "tools");
        assertUnique(tools);
        for (Map<String, Object> tool : tools) {
            assertFalse(strings(tool.get("documented_result_fields")).isEmpty(),
                    () -> string(tool, "name") + " has no machine-captured **Returns** contract");
        }
    }

    @Test
    void everyCurrentPromptHasExactlyOneDocumentationSection() throws IOException {
        Set<String> runtime = entries(currentPrompts, "prompts").stream()
                .map(prompt -> string(prompt, "name"))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> documented = documentedPromptNames();
        assertEquals(runtime, documented, () -> "prompt documentation mismatch; missing="
                + difference(runtime, documented) + ", extra=" + difference(documented, runtime));
    }

    private static Map<String, Object> captureTools(String productVersion,
            boolean preTypedContract) throws IOException {
        List<SyncToolSpecification> specs = ToolCatalog.buildAll(new ToolContext(null, null));
        Set<String> names = specs.stream().map(s -> s.tool().name())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, List<String>> resultFields = documentedResultFields(names);

        List<Map<String, Object>> tools = new ArrayList<>();
        for (SyncToolSpecification spec : specs) {
            var tool = spec.tool();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", tool.name());
            row.put("title", tool.title());
            row.put("description", tool.description());
            row.put("input_schema", tool.inputSchema());
            row.put("output_schema", preTypedContract ? null : tool.outputSchema());
            row.put("annotations", tool.annotations());
            row.put("meta", preTypedContract ? null : tool.meta());
            row.put("icons", tool.icons());
            row.put("required_capabilities",
                    ToolCapabilityCatalog.required(tool.name()).stream().sorted().toList());
            row.put("documented_result_fields", resultFields.get(tool.name()));
            tools.add(row);
        }
        return root(productVersion, "tools", tools);
    }

    private static Map<String, Object> capturePrompts(String productVersion) {
        List<Map<String, Object>> prompts = new ArrayList<>();
        for (SyncPromptSpecification spec : PromptCatalog.buildAll()) {
            var prompt = spec.prompt();
            List<Map<String, Object>> arguments = new ArrayList<>();
            Map<String, Object> sampleArguments = new LinkedHashMap<>();
            if (prompt.arguments() != null) {
                for (PromptArgument argument : prompt.arguments()) {
                    Map<String, Object> arg = new LinkedHashMap<>();
                    arg.put("name", argument.name());
                    arg.put("title", argument.title());
                    arg.put("description", argument.description());
                    arg.put("required", argument.required());
                    arguments.add(arg);
                    sampleArguments.put(argument.name(), "<" + argument.name() + ">");
                }
            }
            GetPromptResult rendered = spec.promptHandler().apply(null,
                    new GetPromptRequest(prompt.name(), sampleArguments));
            List<Map<String, Object>> messages = new ArrayList<>();
            for (PromptMessage message : rendered.messages()) {
                assertTrue(message.content() instanceof TextContent,
                        () -> prompt.name() + " snapshot only supports text prompt messages");
                TextContent content = (TextContent) message.content();
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("role", message.role().name().toLowerCase());
                item.put("type", content.type());
                item.put("text", content.text());
                messages.add(item);
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", prompt.name());
            row.put("title", prompt.title());
            row.put("description", prompt.description());
            row.put("arguments", arguments);
            row.put("meta", prompt.meta());
            row.put("icons", prompt.icons());
            row.put("sample_arguments", sampleArguments);
            row.put("rendered_description", rendered.description());
            row.put("rendered_messages", messages);
            prompts.add(row);
        }
        return root(productVersion, "prompts", prompts);
    }

    private static Map<String, Object> root(String productVersion, String key, Object value) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("snapshot_version", 1);
        root.put("product_version", productVersion);
        root.put(key, value);
        return root;
    }

    /** Extract each tool's documented result-field names from its unique Markdown section. */
    private static Map<String, List<String>> documentedResultFields(Set<String> toolNames)
            throws IOException {
        assertTrue(Files.isDirectory(TOOL_DOCS_DIR),
                () -> "tool documentation directory not found: " + TOOL_DOCS_DIR.toAbsolutePath());
        Map<String, LinkedHashSet<String>> found = new LinkedHashMap<>();
        Set<String> duplicateSections = new LinkedHashSet<>();
        try (Stream<Path> files = Files.list(TOOL_DOCS_DIR)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".md"))
                    .sorted(Comparator.comparing(Path::toString)).collect(Collectors.toList())) {
                String current = null;
                boolean returns = false;
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    Matcher heading = TOOL_HEADING.matcher(line);
                    if (heading.matches()) {
                        current = toolNames.contains(heading.group(1)) ? heading.group(1) : null;
                        returns = false;
                        if (current != null && found.putIfAbsent(current, new LinkedHashSet<>()) != null) {
                            duplicateSections.add(current);
                        }
                        continue;
                    }
                    if (current == null) {
                        continue;
                    }
                    if (line.startsWith("**Returns**")) {
                        returns = true;
                        collectCodeSpans(line.substring("**Returns**".length()), found.get(current));
                        continue;
                    }
                    if (returns && (line.startsWith("## ") || line.startsWith("**Example**"))) {
                        returns = false;
                    }
                    if (returns && line.startsWith("- ")) {
                        int colon = line.indexOf(':');
                        collectCodeSpans(colon >= 0 ? line.substring(0, colon) : line, found.get(current));
                    }
                }
            }
        }
        assertTrue(duplicateSections.isEmpty(), () -> "duplicate tool documentation: " + duplicateSections);
        assertEquals(toolNames, found.keySet(), () -> "tool documentation mismatch; missing="
                + difference(toolNames, found.keySet()) + ", extra=" + difference(found.keySet(), toolNames));

        Map<String, List<String>> result = new LinkedHashMap<>();
        for (String name : toolNames) {
            result.put(name, new ArrayList<>(found.get(name)));
        }
        return result;
    }

    private static void collectCodeSpans(String text, Set<String> target) {
        Matcher matcher = CODE_SPAN.matcher(text);
        while (matcher.find()) {
            target.add(matcher.group(1));
        }
    }

    private static Set<String> documentedPromptNames() throws IOException {
        assertTrue(Files.isRegularFile(PROMPT_DOC),
                () -> "prompt documentation not found: " + PROMPT_DOC.toAbsolutePath());
        Set<String> names = new LinkedHashSet<>();
        for (String line : Files.readAllLines(PROMPT_DOC, StandardCharsets.UTF_8)) {
            Matcher heading = TOOL_HEADING.matcher(line);
            if (heading.matches()) {
                assertTrue(names.add(heading.group(1)),
                        () -> "duplicate prompt documentation: " + heading.group(1));
            }
        }
        return names;
    }

    private static void validateUpdateVersion(String update) {
        validateUpdateVersion(update, CONTRACT_DIR);
    }

    private static void validateUpdateVersion(String update, Path contractDir) {
        if (!RELEASE.matcher(update).matches()) {
            throw new IllegalArgumentException(UPDATE_PROPERTY + " must be a major.minor.patch version");
        }
        if (Set.of(BASELINE, V072_BASELINE, V080_BASELINE).contains(update)) {
            throw new IllegalArgumentException("Published baseline " + update + " is immutable");
        }
        if ((Files.exists(toolSnapshot(contractDir, update)) || Files.exists(promptSnapshot(contractDir, update)))
                && !Boolean.getBoolean(OVERWRITE_PROPERTY)) {
            throw new IllegalArgumentException("Snapshots for " + update + " already exist; pass -D"
                    + OVERWRITE_PROPERTY + "=true only to regenerate an unpublished draft");
        }
    }

    private static void assertInputSchemaBackwardCompatible(String tool, JsonNode oldSchema,
            JsonNode currentSchema) {
        assertNotNull(currentSchema, () -> tool + " lost its input schema");
        assertEquals(oldSchema.path("type"), currentSchema.path("type"), () -> tool + " changed schema type");
        if (INTENTIONAL_REQUIRED_RELAXATIONS_SINCE_V050.containsKey(tool)) {
            Set<String> allowedRelaxations = INTENTIONAL_REQUIRED_RELAXATIONS_SINCE_V050.get(tool);
            Set<String> oldReq = new LinkedHashSet<>();
            oldSchema.path("required").forEach(n -> oldReq.add(n.asText()));
            Set<String> curReq = new LinkedHashSet<>();
            currentSchema.path("required").forEach(n -> curReq.add(n.asText()));
            assertTrue(oldReq.containsAll(curReq), () -> tool + " added new required arguments: " + difference(curReq, oldReq));
            Set<String> relaxed = difference(oldReq, curReq);
            assertTrue(allowedRelaxations.containsAll(relaxed),
                    () -> tool + " relaxed unreviewed required arguments: " + difference(relaxed, allowedRelaxations));
        } else {
            assertEquals(oldSchema.path("required"), currentSchema.path("required"),
                    () -> tool + " changed its required arguments");
        }
        assertEquals(oldSchema.path("additionalProperties"), currentSchema.path("additionalProperties"),
                () -> tool + " changed unknown-argument handling");

        JsonNode oldProperties = oldSchema.path("properties");
        JsonNode currentProperties = currentSchema.path("properties");
        Iterator<String> fields = oldProperties.fieldNames();
        while (fields.hasNext()) {
            String field = fields.next();
            assertTrue(currentProperties.has(field), () -> tool + " removed argument " + field);
            JsonNode oldArgument = oldProperties.get(field);
            JsonNode currentArgument = currentProperties.get(field);
            if (INTENTIONAL_ARGUMENT_WIDENINGS_SINCE_V050.contains(tool + "." + field)) {
                assertTrue(currentArgument.has("description"),
                        () -> tool + " widened argument " + field + " without a description");
            } else if (INTENTIONAL_ARGUMENT_DESCRIPTION_CHANGES_SINCE_V050.contains(tool + "." + field)) {
                assertEquals(withoutDescription(oldArgument), withoutDescription(currentArgument),
                        () -> tool + " changed argument " + field + " beyond its reviewed description");
            } else {
                assertEquals(oldArgument, currentArgument,
                        () -> tool + " changed the schema/meaning of argument " + field);
            }
        }

        Set<String> ignored = Set.of("properties", "required");
        Set<String> oldRootFields = new LinkedHashSet<>();
        oldSchema.fieldNames().forEachRemaining(oldRootFields::add);
        Set<String> currentRootFields = new LinkedHashSet<>();
        currentSchema.fieldNames().forEachRemaining(currentRootFields::add);
        oldRootFields.remove("properties");
        currentRootFields.remove("properties");
        if (INTENTIONAL_REQUIRED_RELAXATIONS_SINCE_V050.containsKey(tool)) {
            oldRootFields.remove("required");
            currentRootFields.remove("required");
        }
        assertEquals(oldRootFields, currentRootFields,
                () -> tool + " added or removed a root schema constraint");

        Iterator<String> rootFields = oldSchema.fieldNames();
        while (rootFields.hasNext()) {
            String field = rootFields.next();
            if (!ignored.contains(field)) {
                assertEquals(oldSchema.get(field), currentSchema.get(field),
                        () -> tool + " changed input-schema field " + field);
            }
        }
    }

    private static void assertV072ToolCompatible(Map<String, Object> oldTool,
            Map<String, Object> now) {
        String name = string(oldTool, "name");
        assertInputSchemaBackwardCompatible(name,
                node(oldTool.get("input_schema")), node(now.get("input_schema")));
        for (String field : List.of("title", "description", "annotations", "icons",
                "required_capabilities")) {
            if ("description".equals(field)
                    && INTENTIONAL_TOOL_DESCRIPTION_CHANGES_SINCE_V072.contains(name)) continue;
            if ("annotations".equals(field)
                    && INTENTIONAL_TOOL_ANNOTATION_CHANGES_SINCE_V050.contains(name)) continue;
            assertEquals(node(oldTool.get(field)), node(now.get(field)),
                    () -> name + " changed its 0.7.2 field " + field);
        }
        Set<String> oldFields = strings(oldTool.get("documented_result_fields"));
        Set<String> currentFields = strings(now.get("documented_result_fields"));
        assertTrue(currentFields.containsAll(oldFields), () -> name
                + " dropped 0.7.2 documented result fields: "
                + difference(oldFields, currentFields));
        assertEquals(node(ToolContractSchemas.wireOutputSchema(
                        ToolContractSchemas.legacySuccessSchema())),
                node(now.get("output_schema")),
                () -> name + " changed the frozen 0.7.2 result boundary");
        JsonNode oldMeta = node(oldTool.get("meta"));
        JsonNode currentMeta = node(now.get("meta"));
        if (oldMeta.isObject()) {
            oldMeta.properties().forEach(entry -> assertEquals(entry.getValue(),
                    currentMeta.path(entry.getKey()),
                    () -> name + " changed 0.7.2 metadata " + entry.getKey()));
        } else {
            assertTrue(oldMeta.isNull(), () -> name + " has an unsupported old meta shape");
        }
        assertEquals(node(ToolContractSchemas.errorSchema()),
                currentMeta.path(ToolContractSchemas.ERROR_SCHEMA_META_KEY),
                () -> name + " has no common typed error schema");
        assertEquals(node(ToolContractSchemas.legacySuccessSchema()),
                currentMeta.path(ToolContractSchemas.SUCCESS_SCHEMA_META_KEY),
                () -> name + " has no frozen legacy success schema");
    }

    private static JsonNode withoutDescription(JsonNode argument) {
        if (argument instanceof ObjectNode) {
            ObjectNode copy = ((ObjectNode) argument).deepCopy();
            copy.remove("description");
            return copy;
        }
        return argument;
    }

    private static Map<String, Object> mutable(Map<String, Object> value) {
        return JSON.convertValue(value, new TypeReference<>() { });
    }

    private static Path toolSnapshot(String version) {
        return toolSnapshot(CONTRACT_DIR, version);
    }

    private static Path toolSnapshot(Path contractDir, String version) {
        return contractDir.resolve("v" + version + "-tools.json");
    }

    private static Path promptSnapshot(String version) {
        return promptSnapshot(CONTRACT_DIR, version);
    }

    private static Path promptSnapshot(Path contractDir, String version) {
        return contractDir.resolve("v" + version + "-prompts.json");
    }

    private static Map<String, Object> read(Path path) throws IOException {
        assertTrue(Files.isRegularFile(path), () -> "missing contract golden: " + path);
        return JSON.readValue(Files.readString(path), new TypeReference<>() { });
    }

    private static String canonical(Object value) throws IOException {
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter();
        printer.indentObjectsWith(new DefaultIndenter("  ", "\n"));
        return JSON.writer(printer).writeValueAsString(value) + "\n";
    }

    private static JsonNode node(Object value) {
        // Round-trip through text instead of valueToTree: both the parsed-golden and live-SDK
        // sides must yield identical numeric node types (IntNode and LongNode are never equal).
        try {
            return JSON.readTree(JSON.writeValueAsString(value));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entries(Map<String, Object> root, String key) {
        Object value = root.get(key);
        assertTrue(value instanceof List, () -> key + " snapshot entry must be an array");
        return (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objects(Object value) {
        return value == null ? Collections.emptyList() : (List<Map<String, Object>>) value;
    }

    private static Map<String, Map<String, Object>> byName(List<Map<String, Object>> entries) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (Map<String, Object> entry : entries) {
            result.put(string(entry, "name"), entry);
        }
        return result;
    }

    private static void assertUnique(List<Map<String, Object>> entries) {
        Set<String> names = new LinkedHashSet<>();
        for (Map<String, Object> entry : entries) {
            assertTrue(names.add(string(entry, "name")),
                    () -> "duplicate public contract name: " + string(entry, "name"));
        }
    }

    private static String string(Map<String, Object> map, String key) {
        return String.valueOf(map.get(key));
    }

    @SuppressWarnings("unchecked")
    private static Set<String> strings(Object value) {
        return value == null ? Collections.emptySet() : new LinkedHashSet<>((List<String>) value);
    }

    private static <T> Set<T> difference(Set<T> left, Set<T> right) {
        Set<T> result = new LinkedHashSet<>(left);
        result.removeAll(right);
        return result;
    }
}
