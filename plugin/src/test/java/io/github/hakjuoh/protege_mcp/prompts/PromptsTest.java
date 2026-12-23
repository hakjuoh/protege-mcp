package io.github.hakjuoh.protege_mcp.prompts;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.Content;
import io.modelcontextprotocol.spec.McpSchema.GetPromptRequest;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.PromptArgument;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.Role;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

/**
 * Method-level tests for {@link Prompts}, the provider that registers every built-in prompt.
 *
 * <p>{@code Prompts} is a pure template/data builder with no OWLAPI, Protégé runtime, Swing, or I/O
 * dependencies, so every test here is deterministic and headless. The provider is exercised the way
 * {@link PromptCatalog#buildAll} drives it — registered into a fresh {@link PromptRegistry}; the
 * private {@code str} helper is exercised via reflection to hit its enumerated edge cases directly,
 * and also transitively through the rendered prompt handlers.
 */
class PromptsTest {

    /** Build the provider's specs the way the catalog does: register into a fresh registry. */
    private static List<SyncPromptSpecification> all() {
        PromptRegistry registry = new PromptRegistry();
        Prompts.register(registry);
        return registry.build();
    }

    // ------------------------------------------------------------------ helpers (reflection)

    /** Invoke the private {@code Prompts.str(Map, String, String)} helper. */
    private static String invokeStr(Map<String, Object> args, String key, String fallback) {
        try {
            Method m = Prompts.class.getDeclaredMethod("str", Map.class, String.class, String.class);
            m.setAccessible(true);
            return (String) m.invoke(null, args, key, fallback);
        } catch (InvocationTargetException e) {
            throw sneaky(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    /** Rethrow a checked/unchecked cause preserving its runtime type for assertThrows. */
    private static RuntimeException sneaky(Throwable cause) {
        if (cause instanceof RuntimeException) {
            return (RuntimeException) cause;
        }
        if (cause instanceof Error) {
            throw (Error) cause;
        }
        return new RuntimeException(cause);
    }

    /** Find the spec whose prompt name equals {@code name}, or fail. */
    private static SyncPromptSpecification specNamed(String name) {
        for (SyncPromptSpecification s : all()) {
            if (name.equals(s.prompt().name())) {
                return s;
            }
        }
        throw new AssertionError("no prompt named " + name);
    }

    /** Render a spec's handler with the given argument map; exchange is unused so pass null. */
    private static GetPromptResult render(SyncPromptSpecification spec, Map<String, Object> args) {
        BiFunction<McpSyncServerExchange, GetPromptRequest, GetPromptResult> h = spec.promptHandler();
        GetPromptRequest req = new GetPromptRequest(spec.prompt().name(), args);
        return h.apply(null, req);
    }

    /** Extract the single message's text from a result. */
    private static String textOf(GetPromptResult result) {
        assertEquals(1, result.messages().size(), "expected exactly one message");
        PromptMessage msg = result.messages().get(0);
        Content c = msg.content();
        assertInstanceOf(TextContent.class, c, "message content should be TextContent");
        return ((TextContent) c).text();
    }

    private static final List<String> EXPECTED_NAMES = List.of(
            "audit_ontology",
            "explain_class",
            "add_subclass_safely",
            "find_and_fix_unsatisfiable",
            "author_sparql_query",
            "model_domain",
            "author_competency_question",
            "author_swrl_rule",
            "refactor_entity_safely",
            "bootstrap_ontology",
            "release_readiness_check",
            "author_definition_qc",
            "audit_axioms_aba",
            "triage_mappings",
            "extract_ontology_patterns");

    // ------------------------------------------------------------------ register(): structure

    @Test
    void registerContributesExpectedPromptCount() {
        assertEquals(EXPECTED_NAMES.size(), all().size(), "expected 15 built-in prompts");
    }

    @Test
    void registerContributesExpectedNamesInOrder() {
        List<String> actual = new ArrayList<>();
        for (SyncPromptSpecification s : all()) {
            actual.add(s.prompt().name());
        }
        assertEquals(EXPECTED_NAMES, actual, "prompt names/order");
    }

    @Test
    void everyPromptHasNonEmptyName() {
        for (SyncPromptSpecification s : all()) {
            String n = s.prompt().name();
            assertNotNull(n, "name null");
            assertFalse(n.isBlank(), "name blank: " + n);
        }
    }

    @Test
    void everyPromptHasNonEmptyDescription() {
        for (SyncPromptSpecification s : all()) {
            String d = s.prompt().description();
            assertNotNull(d, "description null for " + s.prompt().name());
            assertFalse(d.isBlank(), "description blank for " + s.prompt().name());
        }
    }

    @Test
    void everyPromptHasAHandler() {
        for (SyncPromptSpecification s : all()) {
            assertNotNull(s.promptHandler(), "handler null for " + s.prompt().name());
        }
    }

    @Test
    void registerIsIdempotentAcrossFreshRegistries() {
        List<SyncPromptSpecification> a = all();
        List<SyncPromptSpecification> b = all();
        org.junit.jupiter.api.Assertions.assertNotSame(a, b, "each registration should build a fresh list");
        List<String> namesA = new ArrayList<>();
        List<String> namesB = new ArrayList<>();
        a.forEach(s -> namesA.add(s.prompt().name()));
        b.forEach(s -> namesB.add(s.prompt().name()));
        assertEquals(namesA, namesB, "same names across registrations");
    }

    // ------------------------------------------------------------------ register(): argument shapes

    @Test
    void auditOntologyHasZeroArguments() {
        assertEquals(0, specNamed("audit_ontology").prompt().arguments().size());
    }

    @Test
    void findAndFixUnsatisfiableHasZeroArguments() {
        assertEquals(0, specNamed("find_and_fix_unsatisfiable").prompt().arguments().size());
    }

    @Test
    void explainClassHasSingleRequiredClassArgument() {
        List<PromptArgument> a = specNamed("explain_class").prompt().arguments();
        assertEquals(1, a.size(), "arg count");
        assertEquals("class", a.get(0).name(), "arg name");
        assertEquals(Boolean.TRUE, a.get(0).required(), "arg required");
        assertNotNull(a.get(0).description(), "arg description");
    }

    @Test
    void addSubclassSafelyHasTwoRequiredArguments() {
        List<PromptArgument> a = specNamed("add_subclass_safely").prompt().arguments();
        assertEquals(2, a.size(), "arg count");
        assertEquals("child", a.get(0).name(), "first arg name");
        assertEquals("parent", a.get(1).name(), "second arg name");
        assertAll(
                () -> assertEquals(Boolean.TRUE, a.get(0).required(), "child required"),
                () -> assertEquals(Boolean.TRUE, a.get(1).required(), "parent required"));
    }

    @Test
    void authorSparqlQueryHasSingleRequiredQuestionArgument() {
        List<PromptArgument> a = specNamed("author_sparql_query").prompt().arguments();
        assertEquals(1, a.size(), "arg count");
        assertEquals("question", a.get(0).name(), "arg name");
        assertEquals(Boolean.TRUE, a.get(0).required(), "arg required");
    }

    @Test
    void modelDomainHasSingleRequiredDescriptionArgument() {
        List<PromptArgument> a = specNamed("model_domain").prompt().arguments();
        assertEquals(1, a.size(), "arg count");
        assertEquals("description", a.get(0).name(), "arg name");
        assertEquals(Boolean.TRUE, a.get(0).required(), "arg required");
    }

    @Test
    void everyDeclaredArgumentIsFlaggedAndDescribed() {
        for (SyncPromptSpecification s : all()) {
            for (PromptArgument a : s.prompt().arguments()) {
                assertNotNull(a.required(),
                        "arg " + a.name() + " of " + s.prompt().name() + " should declare required");
                assertNotNull(a.description(),
                        "arg " + a.name() + " of " + s.prompt().name() + " should have a description");
                assertFalse(a.description().isBlank(),
                        "arg " + a.name() + " of " + s.prompt().name() + " description blank");
            }
        }
    }

    @Test
    void authorCompetencyQuestionHasRequiredQuestionAndOptionalExpected() {
        List<PromptArgument> a = specNamed("author_competency_question").prompt().arguments();
        assertEquals(2, a.size(), "arg count");
        assertEquals("question", a.get(0).name(), "first arg name");
        assertEquals(Boolean.TRUE, a.get(0).required(), "question required");
        assertEquals("expected", a.get(1).name(), "second arg name");
        assertEquals(Boolean.FALSE, a.get(1).required(), "expected optional");
    }

    @Test
    void authorSwrlRuleHasSingleRequiredRuleArgument() {
        List<PromptArgument> a = specNamed("author_swrl_rule").prompt().arguments();
        assertEquals(1, a.size(), "arg count");
        assertEquals("rule", a.get(0).name(), "arg name");
        assertEquals(Boolean.TRUE, a.get(0).required(), "arg required");
    }

    @Test
    void refactorEntitySafelyHasTwoRequiredArguments() {
        List<PromptArgument> a = specNamed("refactor_entity_safely").prompt().arguments();
        assertEquals(2, a.size(), "arg count");
        assertEquals("entity", a.get(0).name(), "first arg name");
        assertEquals("goal", a.get(1).name(), "second arg name");
        assertAll(
                () -> assertEquals(Boolean.TRUE, a.get(0).required(), "entity required"),
                () -> assertEquals(Boolean.TRUE, a.get(1).required(), "goal required"));
    }

    @Test
    void bootstrapOntologyHasRequiredIriAndOptionalPath() {
        List<PromptArgument> a = specNamed("bootstrap_ontology").prompt().arguments();
        assertEquals(2, a.size(), "arg count");
        assertEquals("ontology_iri", a.get(0).name(), "first arg name");
        assertEquals(Boolean.TRUE, a.get(0).required(), "ontology_iri required");
        assertEquals("path", a.get(1).name(), "second arg name");
        assertEquals(Boolean.FALSE, a.get(1).required(), "path optional");
    }

    @Test
    void releaseReadinessCheckHasTwoOptionalArguments() {
        List<PromptArgument> a = specNamed("release_readiness_check").prompt().arguments();
        assertEquals(2, a.size(), "arg count");
        assertEquals("profile", a.get(0).name(), "first arg name");
        assertEquals("namespace", a.get(1).name(), "second arg name");
        assertAll(
                () -> assertEquals(Boolean.FALSE, a.get(0).required(), "profile optional"),
                () -> assertEquals(Boolean.FALSE, a.get(1).required(), "namespace optional"));
    }

    // ------------------------------------------------------------------ register(): handler rendering

    @Test
    void everyHandlerReturnsUserRoleTextResultForNullArgs() {
        for (SyncPromptSpecification s : all()) {
            GetPromptRequest req = new GetPromptRequest(s.prompt().name(), null);
            GetPromptResult r = s.promptHandler().apply(null, req);
            assertNotNull(r, "result null for " + s.prompt().name());
            assertEquals(s.prompt().description(), r.description(),
                    "result description should echo the prompt description for " + s.prompt().name());
            assertEquals(1, r.messages().size(), "one message for " + s.prompt().name());
            assertEquals(Role.USER, r.messages().get(0).role(), "USER role for " + s.prompt().name());
            String text = textOf(r);
            assertFalse(text.isBlank(), "rendered text blank for " + s.prompt().name());
        }
    }

    @Test
    void everyHandlerRendersWithEmptyArgsMap() {
        for (SyncPromptSpecification s : all()) {
            GetPromptResult r = render(s, new HashMap<>());
            assertFalse(textOf(r).isBlank(), "empty-args render blank for " + s.prompt().name());
        }
    }

    @Test
    void auditOntologyRenderContainsGuidedSteps() {
        String text = textOf(render(specNamed("audit_ontology"), Collections.emptyMap()));
        assertAll(
                () -> assertTrue(text.contains("get_ontology_context"), "mentions get_ontology_context"),
                () -> assertTrue(text.contains("validate_ontology"), "mentions validate_ontology"),
                () -> assertTrue(text.contains("validate_governance"), "mentions validate_governance"),
                () -> assertTrue(text.contains("run_reasoner"), "mentions run_reasoner"),
                () -> assertTrue(text.contains("explain_inconsistency"), "branches to explain_inconsistency"),
                () -> assertTrue(text.contains("preview_change_set"), "mentions preview_change_set"),
                () -> assertTrue(text.contains("commit_change_set"), "names the commit path"),
                () -> assertTrue(text.contains("DO NOT"), "warns not to modify without approval"));
    }

    /**
     * Pins the change-set guidance in every prompt rewritten for transactional editing. The
     * legacy {@code preview_changes} wording is already pinned above and by the 0.5.0 goldens, but
     * without these assertions the preferred preview → commit path could be reworded or dropped
     * from a prompt without failing any test — exactly how the recipes regressed to legacy-first
     * would look.
     */
    @Test
    void rewrittenPromptsPinTheChangeSetWorkflow() {
        String audit = textOf(render(specNamed("audit_ontology"), Collections.emptyMap()));
        String subclass = textOf(render(specNamed("add_subclass_safely"), Collections.emptyMap()));
        String domain = textOf(render(specNamed("model_domain"), Collections.emptyMap()));
        String refactor = textOf(render(specNamed("refactor_entity_safely"), Collections.emptyMap()));
        String release = textOf(render(specNamed("release_readiness_check"), Collections.emptyMap()));
        assertAll(
                // audit_ontology: fixes go through preview_change_set → commit_change_set with the
                // complete envelope; the legacy pair is explicitly the compatibility fallback.
                () -> assertTrue(audit.contains("preview_change_set"), "audit previews change sets"),
                () -> assertTrue(audit.contains("commit_change_set"), "audit commits change sets"),
                () -> assertTrue(audit.contains("as expected_revision, its complete base_revision"),
                        "audit names the commit argument AND requires the complete envelope — the "
                                + "preview field and the commit argument differ"),
                () -> assertTrue(audit.contains("revision_conflict"),
                        "audit reports conflicts instead of auto-merging"),
                () -> assertTrue(audit.contains("baseline")
                                && audit.contains("confirm_preexisting_inconsistency"),
                        "audit explains baseline attribution and inconsistency confirmation"),
                // add_subclass_safely: one-operation preview, approval, exact-envelope commit.
                () -> assertTrue(subclass.contains("preview_change_set"),
                        "add_subclass previews the single operation"),
                () -> assertTrue(subclass.contains("commit_change_set"),
                        "add_subclass commits the reviewed preview"),
                () -> assertTrue(subclass.contains("as expected_revision, the complete base_revision"),
                        "add_subclass names the commit argument for the complete envelope"),
                () -> assertTrue(subclass.contains("change-set tools are unavailable"),
                        "add_subclass names the only condition for the legacy path"),
                () -> assertTrue(subclass.contains("intentionally omits the reasoner stage"),
                        "add_subclass does not loop when policy deliberately excludes reasoning"),
                () -> assertTrue(subclass.contains("selecting a reasoner alone will not add it"),
                        "add_subclass explains why a policy-omitted stage needs a policy decision"),
                // model_domain: batches route through preview=true plus preview_change_set.
                () -> assertTrue(domain.contains("preview=true"),
                        "model_domain routes batches through previews"),
                () -> assertTrue(domain.contains("preview_change_set"),
                        "model_domain previews the remaining axioms"),
                () -> assertTrue(domain.contains("commit_change_set"),
                        "model_domain commits each reviewed preview"),
                () -> assertTrue(domain.contains("base_revision as expected_revision"),
                        "model_domain names the commit argument for the envelope"),
                () -> assertTrue(domain.indexOf("create_terms") < domain.indexOf("commit_change_set")
                                && domain.indexOf("commit_change_set") < domain.indexOf("create_properties"),
                        "model_domain commits classes before previewing dependent properties"),
                // refactor_entity_safely: prefers the change-set workflow end to end.
                () -> assertTrue(refactor.contains("preview_change_set"),
                        "refactor prefers the change-set workflow"),
                () -> assertTrue(refactor.contains("commit_change_set"),
                        "refactor commits with the change-set tools"),
                () -> assertTrue(refactor.contains("complete base_revision as expected_revision"),
                        "refactor names the commit argument for the complete envelope"),
                // release_readiness_check: policy-first gating via run_project_qc.
                () -> assertTrue(release.contains("get_project_policy"),
                        "release check resolves the project policy first"),
                () -> assertTrue(release.contains("run_project_qc"),
                        "release check prefers the strict project gate"));
    }

    @Test
    void findAndFixUnsatisfiableRenderMentionsExplanations() {
        String text = textOf(render(specNamed("find_and_fix_unsatisfiable"), Collections.emptyMap()));
        assertAll(
                () -> assertTrue(text.contains("get_unsatisfiable_classes"), "mentions unsatisfiable"),
                () -> assertTrue(text.contains("get_explanations"), "mentions explanations"),
                () -> assertTrue(text.contains("owl:Nothing"), "mentions owl:Nothing"),
                () -> assertTrue(text.contains("explain_inconsistency"), "covers the inconsistent branch"),
                () -> assertTrue(text.contains("preview_change_set"), "stages via preview_change_set"),
                () -> assertTrue(text.contains("commit_change_set"), "commits via commit_change_set"),
                () -> assertTrue(text.contains("apply_changes"), "mentions apply_changes fallback"),
                () -> assertTrue(text.contains("verify=\"report\""), "uses verify=report on fallback"),
                () -> assertTrue(text.indexOf("re-synchronize with run_reasoner") > text.indexOf("verify=\"report\"")
                        && text.indexOf("re-synchronize with run_reasoner") < text.lastIndexOf("get_unsatisfiable_classes"),
                        "re-classifies before confirming, so a stale answer cannot trigger undo_change"));
    }

    @Test
    void explainClassInterpolatesClassValue() {
        Map<String, Object> args = new HashMap<>();
        args.put("class", "http://ex.org/Foo");
        String text = textOf(render(specNamed("explain_class"), args));
        assertTrue(text.contains("\"http://ex.org/Foo\""),
                "the class value should be interpolated (quoted) into the template");
        assertTrue(text.contains("get_entity_context"), "mentions get_entity_context");
    }

    @Test
    void explainClassUsesFallbackWhenClassMissing() {
        String text = textOf(render(specNamed("explain_class"), Collections.emptyMap()));
        assertTrue(text.contains("\"the class\""),
                "missing class arg should fall back to the literal \"the class\"");
    }

    @Test
    void addSubclassSafelyInterpolatesChildAndParent() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("child", "Puppy");
        args.put("parent", "Dog");
        String text = textOf(render(specNamed("add_subclass_safely"), args));
        assertAll(
                () -> assertTrue(text.contains("\"Puppy\""), "interpolates child"),
                () -> assertTrue(text.contains("\"Dog\""), "interpolates parent"),
                () -> assertTrue(text.contains("subclass_of"), "mentions the subclass axiom type"),
                () -> assertTrue(text.contains("apply_changes"), "applies via apply_changes"),
                () -> assertTrue(text.contains("verify=\"rollback\""), "uses verify=rollback"),
                () -> assertTrue(text.contains("set_reasoner"), "recovers by selecting a reasoner"),
                () -> assertTrue(text.contains("UNVERIFIED"), "labels the reasonerless fallback honestly"),
                () -> assertTrue(text.contains("commit it as UNVERIFIED"),
                        "keeps the reviewed change set when policy omits reasoning"));
    }

    @Test
    void addSubclassSafelyUsesFallbacksWhenArgsMissing() {
        String text = textOf(render(specNamed("add_subclass_safely"), Collections.emptyMap()));
        assertAll(
                () -> assertTrue(text.contains("\"the child class\""), "child fallback"),
                () -> assertTrue(text.contains("\"the parent class\""), "parent fallback"));
    }

    @Test
    void authorSparqlQueryInterpolatesQuestion() {
        Map<String, Object> args = new HashMap<>();
        args.put("question", "How many enzymes are there?");
        String text = textOf(render(specNamed("author_sparql_query"), args));
        assertAll(
                () -> assertTrue(text.contains("How many enzymes are there?"), "interpolates question"),
                () -> assertTrue(text.contains("sparql_schema"), "mentions sparql_schema"),
                () -> assertTrue(text.contains("sparql_validate"), "mentions sparql_validate"),
                () -> assertTrue(text.contains("sparql_query"), "mentions sparql_query"));
    }

    @Test
    void authorSparqlQueryUsesFallbackWhenQuestionMissing() {
        String text = textOf(render(specNamed("author_sparql_query"), Collections.emptyMap()));
        assertTrue(text.contains("the question"),
                "missing question arg should fall back to \"the question\"");
    }

    @Test
    void modelDomainInterpolatesDescription() {
        Map<String, Object> args = new HashMap<>();
        args.put("description", "a coffee shop menu");
        String text = textOf(render(specNamed("model_domain"), args));
        assertAll(
                () -> assertTrue(text.contains("a coffee shop menu"), "interpolates description"),
                () -> assertTrue(text.contains("get_ontology_context"), "mentions get_ontology_context"),
                () -> assertTrue(text.contains("create_terms"), "routes classes through create_terms"),
                () -> assertTrue(text.contains("create_properties"), "routes properties through create_properties"),
                () -> assertTrue(text.contains("preview_change_set"), "mentions preview_change_set"),
                () -> assertTrue(text.contains("run_project_qc"), "gates with run_project_qc"));
    }

    @Test
    void modelDomainUsesFallbackWhenDescriptionMissing() {
        String text = textOf(render(specNamed("model_domain"), Collections.emptyMap()));
        assertTrue(text.contains("the described domain"),
                "missing description should fall back to \"the described domain\"");
    }

    @Test
    void authorSparqlQueryRenderMentionsDryRun() {
        String text = textOf(render(specNamed("author_sparql_query"), Collections.emptyMap()));
        assertTrue(text.contains("dry_run=true"),
                "sparql_validate's dry_run sample execution should be suggested");
    }

    @Test
    void authorCompetencyQuestionRenderContainsCqWorkflow() {
        Map<String, Object> args = new HashMap<>();
        args.put("question", "Every batch has a lot number");
        String text = textOf(render(specNamed("author_competency_question"), args));
        assertAll(
                () -> assertTrue(text.contains("Every batch has a lot number"), "interpolates question"),
                () -> assertTrue(text.contains("list_competency_questions"), "checks the existing store"),
                () -> assertTrue(text.contains("sparql_schema"), "discovers vocabulary"),
                () -> assertTrue(text.contains("sparql_validate"), "validates the draft"),
                () -> assertTrue(text.contains("add_competency_question"), "stores the CQ"),
                () -> assertTrue(text.contains("PREFIX"), "mentions standalone PREFIX declarations"),
                () -> assertTrue(text.contains("include_inferred=false"),
                        "warns that include_inferred defaults to true"),
                () -> assertTrue(text.contains("run_competency_questions"), "runs the new CQ"));
    }

    @Test
    void authorCompetencyQuestionRendersGivenExpectedCondition() {
        Map<String, Object> args = new HashMap<>();
        args.put("question", "q");
        args.put("expected", "count >= 3");
        String text = textOf(render(specNamed("author_competency_question"), args));
        assertTrue(text.contains("count >= 3"), "interpolates the given expected condition");
    }

    @Test
    void authorCompetencyQuestionExplainsConditionsWhenExpectedMissing() {
        Map<String, Object> args = new HashMap<>();
        args.put("question", "q");
        String text = textOf(render(specNamed("author_competency_question"), args));
        assertTrue(text.contains("nonEmpty | empty | 'count OP N'"),
                "missing expected arg should enumerate the pass-condition choices");
    }

    @Test
    void authorSwrlRuleRenderContainsCompatibilityChecks() {
        Map<String, Object> args = new HashMap<>();
        args.put("rule", "adjacent rooms share a wall");
        String text = textOf(render(specNamed("author_swrl_rule"), args));
        assertAll(
                () -> assertTrue(text.contains("adjacent rooms share a wall"), "interpolates rule"),
                () -> assertTrue(text.contains("list_rules"), "checks existing rules"),
                () -> assertTrue(text.contains("add_rule"), "adds via add_rule"),
                () -> assertTrue(text.contains("strict=true"), "passes strict=true to reject typo'd IRIs"),
                () -> assertFalse(text.contains("so a typo cannot mint a new entity"),
                        "does not falsely claim full IRIs prevent minting"),
                () -> assertTrue(text.contains("list_reasoners"), "checks reasoner compatibility"),
                () -> assertTrue(text.contains("ELK"), "warns ELK ignores rules"),
                () -> assertTrue(text.contains("swrlb:"), "warns about builtin atoms"),
                () -> assertTrue(text.contains("set_reasoner"), "offers a reasoner switch"),
                () -> assertTrue(text.contains("include_inferred=true"), "verifies an inference fires"));
    }

    @Test
    void refactorEntitySafelyRenderCoversTheFourOperations() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("entity", "ObsoleteThing");
        args.put("goal", "deprecate it");
        String text = textOf(render(specNamed("refactor_entity_safely"), args));
        assertAll(
                () -> assertTrue(text.contains("\"ObsoleteThing\""), "interpolates entity"),
                () -> assertTrue(text.contains("deprecate it"), "interpolates goal"),
                () -> assertTrue(text.contains("rename_entities"), "covers rename"),
                () -> assertTrue(text.contains("deprecate_entity"), "covers deprecate"),
                () -> assertTrue(text.contains("delete_entity"), "covers delete"),
                () -> assertTrue(text.contains("move_class"), "covers move"),
                () -> assertTrue(text.contains("preview=true"), "uses the dry-run previews"),
                () -> assertTrue(text.contains("collisions"), "flags rename collisions"),
                () -> assertTrue(text.contains("peek=true"), "mentions the undo peek"));
    }

    @Test
    void bootstrapOntologyRenderInterpolatesIriAndPath() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("ontology_iri", "http://ex.org/onto");
        args.put("path", "/tmp/onto.rdf");
        String text = textOf(render(specNamed("bootstrap_ontology"), args));
        assertAll(
                () -> assertTrue(text.contains("http://ex.org/onto"), "interpolates ontology_iri"),
                () -> assertTrue(text.contains("path=\"/tmp/onto.rdf\""), "interpolates path"),
                () -> assertTrue(text.contains("create_ontology"), "creates the module"),
                () -> assertTrue(text.contains("set_prefix"), "sets prefixes"),
                () -> assertTrue(text.contains("add_ontology_annotation"), "adds metadata"),
                () -> assertTrue(text.contains("add_import"), "adds imports"),
                () -> assertTrue(text.contains("'resolved' flag"), "checks import resolution"),
                () -> assertTrue(text.contains("write_catalog"), "writes the catalog"));
    }

    @Test
    void bootstrapOntologySuggestsPathWhenPathMissing() {
        Map<String, Object> args = new HashMap<>();
        args.put("ontology_iri", "http://ex.org/onto");
        String text = textOf(render(specNamed("bootstrap_ontology"), args));
        assertTrue(text.contains("pass 'path' too"),
                "missing path should still steer toward binding a file");
    }

    @Test
    void releaseReadinessCheckRenderContainsTheGateSequence() {
        String text = textOf(render(specNamed("release_readiness_check"), Collections.emptyMap()));
        assertAll(
                () -> assertTrue(text.contains("list_ontologies"), "checks dirty ontologies"),
                () -> assertTrue(text.contains("run_reasoner"), "classifies first"),
                () -> assertTrue(text.contains("run_project_qc"), "runs the QC gate"),
                () -> assertTrue(text.contains("run_release_gate"), "runs the release gate"),
                () -> assertTrue(text.contains("owl_profile=\"DL\""), "defaults the profile to DL"),
                () -> assertTrue(text.contains("validate_governance"), "checks governance policy"),
                () -> assertTrue(text.contains("semantic_diff"), "diffs against the saved document"),
                () -> assertTrue(text.contains("save_ontology"), "saves only after approval"),
                () -> assertTrue(text.contains("prepare_release"), "prepares formal release bundle"),
                () -> assertTrue(text.contains("write_catalog"), "writes the catalog"),
                () -> assertTrue(text.contains("DO NOT save"), "gates saving on approval"));
    }

    @Test
    void releaseReadinessCheckInterpolatesProfileAndNamespace() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("profile", "EL");
        args.put("namespace", "http://ex.org/terms/");
        String text = textOf(render(specNamed("release_readiness_check"), args));
        assertAll(
                () -> assertTrue(text.contains("owl_profile=\"EL\""), "interpolates profile"),
                () -> assertTrue(text.contains("required_namespaces=[\"http://ex.org/terms/\"]"),
                        "interpolates namespace"));
    }

    @Test
    void handlerTrimsSurroundingWhitespaceOfInterpolatedValue() {
        Map<String, Object> args = new HashMap<>();
        args.put("class", "   Trimmed   ");
        String text = textOf(render(specNamed("explain_class"), args));
        assertTrue(text.contains("\"Trimmed\""), "value should be trimmed at the ends");
        assertFalse(text.contains("\"   Trimmed"), "leading whitespace should not survive");
    }

    @Test
    void handlerUsesFallbackWhenValueIsWhitespaceOnly() {
        Map<String, Object> args = new HashMap<>();
        args.put("class", "     ");
        String text = textOf(render(specNamed("explain_class"), args));
        assertTrue(text.contains("\"the class\""),
                "whitespace-only value collapses to empty and should use the fallback");
    }

    @Test
    void handlerAcceptsNonStringArgValueViaToString() {
        Map<String, Object> args = new HashMap<>();
        args.put("class", Integer.valueOf(42));
        String text = textOf(render(specNamed("explain_class"), args));
        assertTrue(text.contains("\"42\""), "non-String value should be stringified");
    }

    // ------------------------------------------------------------------ private str() edge cases

    @Test
    void strReturnsFallbackWhenArgsNull() {
        assertEquals("fb", invokeStr(null, "k", "fb"));
    }

    @Test
    void strReturnsFallbackWhenKeyAbsent() {
        assertEquals("fb", invokeStr(new HashMap<>(), "missing", "fb"));
    }

    @Test
    void strReturnsFallbackWhenValueNull() {
        Map<String, Object> args = new HashMap<>();
        args.put("k", null);
        assertEquals("fb", invokeStr(args, "k", "fb"));
    }

    @Test
    void strReturnsFallbackWhenValueBlankAfterTrim() {
        Map<String, Object> args = new HashMap<>();
        args.put("k", "   \t  ");
        assertEquals("fb", invokeStr(args, "k", "fb"));
    }

    @Test
    void strTrimsSurroundingWhitespaceButKeepsInterior() {
        Map<String, Object> args = new HashMap<>();
        args.put("k", "  a b  c  ");
        assertEquals("a b  c", invokeStr(args, "k", "fb"),
                "only leading/trailing whitespace is trimmed; interior preserved");
    }

    @Test
    void strStringifiesNonStringValues() {
        Map<String, Object> args = new HashMap<>();
        args.put("i", Integer.valueOf(7));
        args.put("b", Boolean.TRUE);
        assertAll(
                () -> assertEquals("7", invokeStr(args, "i", "fb")),
                () -> assertEquals("true", invokeStr(args, "b", "fb")));
    }

    @Test
    void strReturnsNullWhenFallbackNullAndValueMissing() {
        assertNull(invokeStr(new HashMap<>(), "k", null),
                "a null fallback is passed through when the value is absent");
    }

    @Test
    void strReturnsEmptyFallbackWhenValueMissing() {
        assertEquals("", invokeStr(new HashMap<>(), "k", ""),
                "an empty fallback is returned verbatim");
    }

    @Test
    void strReturnsPresentValueOverFallback() {
        Map<String, Object> args = new HashMap<>();
        args.put("k", "real");
        assertEquals("real", invokeStr(args, "k", "fb"));
    }

    // ------------------------------------------------------------------ handler independence

    @Test
    void distinctPromptsHaveDistinctHandlerInstances() {
        List<SyncPromptSpecification> specs = all();
        BiFunction<?, ?, ?> h0 = specs.get(0).promptHandler();
        BiFunction<?, ?, ?> h1 = specs.get(1).promptHandler();
        org.junit.jupiter.api.Assertions.assertNotSame(h0, h1,
                "each prompt should carry its own handler");
    }

    @Test
    void sameHandlerRenderedTwiceIsStableForSameArgs() {
        SyncPromptSpecification spec = specNamed("model_domain");
        Map<String, Object> args = new HashMap<>();
        args.put("description", "widgets");
        String a = textOf(render(spec, args));
        String b = textOf(render(spec, args));
        assertEquals(a, b, "rendering is a pure function of its arguments");
    }

    @Test
    void authorDefinitionQcSupportsFallbackAndExplicitArguments() {
        SyncPromptSpecification spec = specNamed("author_definition_qc");
        assertEquals(4, spec.prompt().arguments().size());
        String def = textOf(render(spec, Map.of()));
        assertTrue(def.contains("get_entity_context"));
        assertTrue(def.contains("validate_governance"));
        assertTrue(def.contains("default preflight gates"), "uses default preflight gates rather than reasoner only");
        assertTrue(def.contains("inspect only the LIVE ontology"), "notes explanations run on the live ontology");
        assertTrue(def.contains("After committing, run post-commit verification"),
                "runs live-ontology QC after committing the definition");
        assertTrue(def.contains("get_explanations"));
        assertTrue(def.contains("validate_fol_alignment"), "mentions FOL alignment check when FOL is authored");
        assertTrue(def.contains("verify=\"rollback\""), "apply_changes is gated, not the verify=none default");

        String tailored = textOf(render(spec, Map.of(
                "entity", "Mammal",
                "genus", "Vertebrate",
                "differentiae", "has hair and mammary glands",
                "namespace", "http://example.org/bio#")));
        assertTrue(tailored.contains("\"Mammal\""));
        assertTrue(tailored.contains("\"Vertebrate\""));
        assertTrue(tailored.contains("has hair and mammary glands"));
        assertTrue(tailored.contains("http://example.org/bio#"));
    }

    @Test
    void auditAxiomsAbaGuidesAssumptionChallengesAndExpertChoices() {
        SyncPromptSpecification spec = specNamed("audit_axioms_aba");
        assertEquals(2, spec.prompt().arguments().size());
        String def = textOf(render(spec, Map.of()));
        assertTrue(def.contains("Axiom-by-Axiom"));
        assertTrue(def.contains("sparql_schema"));
        assertTrue(def.contains("disjoint_classes"));
        assertTrue(def.contains("sub_object_property_of"));
        assertTrue(def.contains("gates=[\"reasoner\"]"));
        assertTrue(def.contains("inspect only the LIVE ontology"), "notes explanations run on the live ontology");
        assertTrue(def.contains("get_explanations"));
        assertTrue(def.contains("ask_user_choice"));
        assertTrue(def.contains("execute_dl_query"));
        assertTrue(def.contains("DO NOT modify anything until I approve"), "commit needs user approval");
        assertTrue(def.indexOf("until I approve") < def.indexOf("commit_change_set"),
                "approval is required before the commit step");
        assertTrue(def.contains("expected_revision"));

        String tailored = textOf(render(spec, Map.of(
                "focus", "Pizza",
                "scope", "imports_closure")));
        assertTrue(tailored.contains("\"Pizza\""));
        assertTrue(tailored.contains("scope=imports_closure"));
    }

    @Test
    void triageMappingsGuidesIsolationConflictChoiceAndDualCasCommit() {
        SyncPromptSpecification spec = specNamed("triage_mappings");
        assertEquals(2, spec.prompt().arguments().size());
        String def = textOf(render(spec, Map.of()));
        assertTrue(def.contains("preview_mapping_triage"));
        assertTrue(def.contains("stage_mapping_candidates"));
        assertTrue(def.contains("ask_user_choice"));
        assertTrue(def.contains("commit_mapping_triage"));
        assertTrue(def.contains("validate_mappings"));

        String tailored = textOf(render(spec, Map.of(
                "source", "external/matcher.tsv",
                "mode", "merge")));
        assertTrue(tailored.contains("source=\"external/matcher.tsv\""));
        assertTrue(tailored.contains("mode=\"merge\""));
    }

    @Test
    void promptEdgeCasesCoverBlankEntityHeaderDiffDirectDeleteDryRunAndExternalClients() {
        String defNoEntity = textOf(render(specNamed("author_definition_qc"), Map.of()));
        assertFalse(defNoEntity.contains("entity=\"the target class or property\""),
                "blank entity must not be embedded as a literal tool argument");
        assertTrue(defNoEntity.contains("ask me which class or property to define"));

        String release = textOf(render(specNamed("release_readiness_check"), Map.of()));
        assertTrue(release.contains("axiom-level and inferred changes"));
        assertTrue(release.contains("ontology-level annotations"));

        String refactor = textOf(render(specNamed("refactor_entity_safely"),
                Map.of("entity", "ex:Alice", "goal", "delete")));
        assertTrue(refactor.contains("returns no change_set_id"));

        String sparql = textOf(render(specNamed("author_sparql_query"),
                Map.of("question", "Which individuals are animals?")));
        assertTrue(sparql.contains("asserted triples only"));
        assertTrue(sparql.contains("ignores reasoner inferences"));

        String aba = textOf(render(specNamed("audit_axioms_aba"), Map.of()));
        assertTrue(aba.contains("external MCP clients"));
        assertTrue(aba.contains("default_option"));

        String triage = textOf(render(specNamed("triage_mappings"), Map.of()));
        assertTrue(triage.contains("external MCP clients"));
        assertTrue(triage.contains("never be auto-selected"));

        String extractNoFormat = textOf(render(specNamed("extract_ontology_patterns"), Map.of()));
        assertTrue(extractNoFormat.contains("ask_user_choice"));
        assertTrue(extractNoFormat.contains("external MCP clients"));
        assertTrue(extractNoFormat.contains("templates/<format>/"));
        assertFalse(extractNoFormat.contains("format=\"ottr\""));

        String extractRobot = textOf(render(specNamed("extract_ontology_patterns"), Map.of("format", "robot")));
        assertTrue(extractRobot.contains("format=\"robot\""));
        assertTrue(extractRobot.contains("templates/<format>/"));
        assertFalse(extractRobot.contains("ask_user_choice"));
    }
}
