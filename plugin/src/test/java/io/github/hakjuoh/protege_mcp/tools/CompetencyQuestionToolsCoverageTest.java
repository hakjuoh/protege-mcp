package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Coverage for the competency-question tool wrapper {@link CompetencyQuestionTools} — the arg-parsing,
 * store selection, aggregation, and result-shaping glue that {@code CqStoreTest}/{@code CqRunnerTest}
 * (the engine + stores) do not exercise.
 *
 * <p>Structural half: {@link CompetencyQuestionTools#register} contributes the four tools with the
 * documented names/schemas. Behavioural half: the private {@code listCq}/{@code runCq}/{@code removeCq}
 * plus the pure helpers {@code build}/{@code nextId}/{@code describeTarget} are driven directly (a
 * headless {@link HeadlessAccess} lets the {@code ctx.access().compute(...)} handlers run inline). The
 * consent-gated write success paths of {@code add}/{@code remove} are intentionally left to the live
 * legs — {@code checkWriteAllowed} reads Protégé preferences — so only the pre-consent branches
 * (nothing-found, multiple-store disambiguation) are asserted here.
 */
class CompetencyQuestionToolsCoverageTest {

    private static final String NS = "http://example.org/cqtool#";

    private OWLOntologyManager m;
    private OWLOntology o;

    /** A model manager whose active ontology is saved to {@code dir/cq.owl} (so file conventions resolve). */
    private OWLModelManager saved(File dir) throws OWLOntologyCreationException {
        m = OWLManager.createOWLOntologyManager();
        o = m.createOntology(IRI.create("http://example.org/cqtool"));
        m.setOntologyDocumentIRI(o, IRI.create(new File(dir, "cq.owl").toURI()));
        return FakeModelManager.over(o);
    }

    private static CompetencyQuestion cq(String id, String query, Expectation exp) {
        CompetencyQuestion q = new CompetencyQuestion();
        q.id = id;
        q.query = query;
        q.expected = exp;
        q.includeInferred = false;   // keep runs off the (absent) reasoner path — deterministic
        return q;
    }

    // ------------------------------------------------------------------ reflection helpers

    @SuppressWarnings("unchecked")
    private static Map<String, Object> listCq(OWLModelManager mm) throws Exception {
        Method m = CompetencyQuestionTools.class.getDeclaredMethod("listCq", OWLModelManager.class, Map.class);
        m.setAccessible(true);
        return (Map<String, Object>) ((CallToolResult) m.invoke(null, mm, Map.of())).structuredContent();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> runCq(ToolContext ctx, Map<String, Object> args) throws Exception {
        Method m = CompetencyQuestionTools.class.getDeclaredMethod("runCq", ToolContext.class, Map.class);
        m.setAccessible(true);
        return (Map<String, Object>) ((CallToolResult) m.invoke(null, ctx, args)).structuredContent();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> removeCq(ToolContext ctx, Map<String, Object> args) throws Exception {
        Method lazyRules = CompetencyQuestionTools.class.getDeclaredMethod("lazyRules",
                ToolContext.class, io.modelcontextprotocol.server.McpSyncServerExchange.class);
        lazyRules.setAccessible(true);
        Object rules = lazyRules.invoke(null, ctx, null);
        Method m = CompetencyQuestionTools.class.getDeclaredMethod("removeCq",
                ToolContext.class, io.modelcontextprotocol.server.McpSyncServerExchange.class,
                Map.class, java.util.function.Supplier.class);
        m.setAccessible(true);
        return (Map<String, Object>) ((CallToolResult) m.invoke(null, ctx, null, args, rules)).structuredContent();
    }

    private static CompetencyQuestion build(Map<String, Object> a, String query, CqStore store,
            CqContext c) throws Exception {
        Method m = CompetencyQuestionTools.class.getDeclaredMethod("build", Map.class, String.class,
                CqStore.class, CqContext.class);
        m.setAccessible(true);
        return (CompetencyQuestion) m.invoke(null, a, query, store, c);
    }

    private static String nextId(CqStore store, CqContext c) throws Exception {
        Method m = CompetencyQuestionTools.class.getDeclaredMethod("nextId", CqStore.class, CqContext.class);
        m.setAccessible(true);
        return (String) m.invoke(null, store, c);
    }

    private static String describeTarget(CqStore store, CqContext c) throws Exception {
        Method m = CompetencyQuestionTools.class.getDeclaredMethod("describeTarget", CqStore.class,
                CqContext.class);
        m.setAccessible(true);
        return (String) m.invoke(null, store, c);
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> a = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            a.put((String) kv[i], kv[i + 1]);
        }
        return a;
    }

    // ------------------------------------------------------------------ structural (register)

    @Test
    void registersTheFourCompetencyQuestionTools() {
        ToolRegistry registry = new ToolRegistry();
        CompetencyQuestionTools.register(registry, new ToolContext(null, null));
        List<SyncToolSpecification> specs = registry.build();
        Set<String> names = specs.stream().map(s -> s.tool().name()).collect(Collectors.toSet());
        assertEquals(Set.of("add_competency_question", "list_competency_questions",
                "remove_competency_question", "run_competency_questions"), names);
        for (SyncToolSpecification s : specs) {
            assertFalse(s.tool().description() == null || s.tool().description().isBlank(),
                    s.tool().name() + " has a description");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void addSchemaRequiresQueryAndOffersConventionAndExpected() {
        ToolRegistry registry = new ToolRegistry();
        CompetencyQuestionTools.register(registry, new ToolContext(null, null));
        Map<String, Object> add = registry.build().stream()
                .filter(s -> s.tool().name().equals("add_competency_question"))
                .findFirst().orElseThrow().tool().inputSchema();
        assertTrue(add.get("required") == null || ((List<?>) add.get("required")).isEmpty(),
                "query is optional in 0.8.5 so draft/Scoping CQs can be authored");
        Map<String, Object> props = (Map<String, Object>) add.get("properties");
        assertTrue(props.keySet().containsAll(
                List.of("id", "query", "text", "expected", "convention", "include_inferred", "tags",
                        "status", "tier", "graph_mode", "suite", "domain")),
                "the documented add fields are present: " + props.keySet());
    }

    @Test
    @SuppressWarnings("unchecked")
    void removeSchemaRequiresIdAndRunSchemaOffersFilters() {
        ToolRegistry registry = new ToolRegistry();
        CompetencyQuestionTools.register(registry, new ToolContext(null, null));
        List<SyncToolSpecification> specs = registry.build();
        Map<String, Object> remove = specs.stream()
                .filter(s -> s.tool().name().equals("remove_competency_question"))
                .findFirst().orElseThrow().tool().inputSchema();
        assertEquals(List.of("id"), remove.get("required"));

        Map<String, Object> run = specs.stream()
                .filter(s -> s.tool().name().equals("run_competency_questions"))
                .findFirst().orElseThrow().tool().inputSchema();
        Map<String, Object> runProps = (Map<String, Object>) run.get("properties");
        assertTrue(runProps.keySet().containsAll(
                List.of("ids", "convention", "limit", "timeout_ms", "fail_on")),
                "run offers the documented filters/knobs: " + runProps.keySet());
    }

    // ------------------------------------------------------------------ listCq aggregation

    @Test
    void listEmptyWhenNoStoreDetected(@TempDir File dir) throws Exception {
        Map<String, Object> r = listCq(saved(dir));
        assertEquals(0, r.get("count"));
        assertTrue(((List<?>) r.get("conventions_found")).isEmpty());
        assertTrue(((List<?>) r.get("competency_questions")).isEmpty());
        assertTrue(((List<?>) r.get("skipped")).isEmpty());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> listCq(OWLModelManager mm, Map<String, Object> args) throws Exception {
        Method m = CompetencyQuestionTools.class.getDeclaredMethod("listCq", OWLModelManager.class, Map.class);
        m.setAccessible(true);
        return (Map<String, Object>) ((CallToolResult) m.invoke(null, mm, args)).structuredContent();
    }

    @Test
    void listFiltersRequireAllTagsAndHonourStatus(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        CompetencyQuestion one = cq("CQ-1", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty());
        one.tags = List.of("smoke");
        CompetencyQuestion two = cq("CQ-2", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty());
        two.tags = List.of("smoke", "release");
        two.status = "draft";
        two.text = "Which things are typed?";
        new RobotSparqlDirStore().upsert(c, one);
        new RobotSparqlDirStore().upsert(c, two);

        Map<String, Object> dbg = listCq(mm, args("tags", List.of("smoke")));
        assertEquals(2, dbg.get("count"), String.valueOf(dbg));
        // Both tags must be present: only CQ-2 carries smoke AND release (was ANY-match -> 2).
        assertEquals(1, listCq(mm, args("tags", List.of("smoke", "release"))).get("count"));
        // status filter is honoured (was ignored, returning every CQ).
        assertEquals(1, listCq(mm, args("status", "draft")).get("count"));
        assertEquals(1, listCq(mm, args("status", "active")).get("count"));
    }

    @Test
    void listOneRobotDirStore(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        new RobotSparqlDirStore().upsert(c, cq("CQ-1", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        Map<String, Object> r = listCq(mm);
        assertEquals(1, r.get("count"));
        assertEquals(List.of(Cq.CONV_ROBOT), r.get("conventions_found"));
    }

    @Test
    void listSpansMultipleConventions(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        new RobotSparqlDirStore().upsert(c, cq("CQ-1", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        new SidecarManifestStore().upsert(c, cq("CQ-2", "SELECT ?s WHERE { ?s a ?t }", Expectation.empty()));
        Map<String, Object> r = listCq(mm);
        assertEquals(2, r.get("count"));
        assertTrue(((List<?>) r.get("conventions_found")).containsAll(
                List.of(Cq.CONV_ROBOT, Cq.CONV_MANIFEST)));
    }

    @Test
    void listIsolatesAMalformedEntry(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        new RobotSparqlDirStore().upsert(c, cq("Good", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        Files.write(new File(new File(dir, "cqs"), "bad.rq").toPath(),
                "# id: bad\n\n".getBytes(StandardCharsets.UTF_8));   // header, no query body
        Map<String, Object> r = listCq(mm);
        assertEquals(1, r.get("count"), "the well-formed CQ still lists");
        assertEquals(1, ((List<?>) r.get("skipped")).size(), "the malformed .rq is skipped, not fatal");
    }

    // ------------------------------------------------------------------ runCq (headless e2e)

    @Test
    void runWithNoQuestionsIsAGuidedPass(@TempDir File dir) throws Exception {
        ToolContext ctx = new ToolContext(HeadlessAccess.over(saved(dir)), null);
        Map<String, Object> r = runCq(ctx, args());
        assertEquals(0, r.get("total"));
        assertEquals("pass", r.get("gate"));
        assertTrue(String.valueOf(r.get("note")).contains("No competency questions matched"));
    }

    @Test
    void runPinnedToAnUnresolvedIdFailsTheGateInsteadOfPassingEmpty(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        new RobotSparqlDirStore().upsert(c, cq("CQ-1", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        ToolContext ctx = new ToolContext(HeadlessAccess.over(mm), null);

        Map<String, Object> strict = runCq(ctx, args("ids", List.of("CQ-2"), "fail_on", "any"));
        assertEquals(0, strict.get("total"));
        assertEquals("fail", strict.get("gate"));
        assertEquals(List.of("CQ-2"), strict.get("missing_ids"));

        // Without fail_on=any the gate stays informational, but the missing ids are still reported.
        Map<String, Object> lenient = runCq(ctx, args("ids", List.of("CQ-2")));
        assertEquals("pass", lenient.get("gate"));
        assertEquals(List.of("CQ-2"), lenient.get("missing_ids"));

        // A partly resolved list reports only the unresolved id.
        Map<String, Object> partial = runCq(ctx, args("ids", List.of("CQ-1", "CQ-9"), "fail_on", "any"));
        assertEquals(List.of("CQ-9"), partial.get("missing_ids"));
        assertEquals("fail", partial.get("gate"));
    }

    @Test
    void runReportsAPassingRequirement(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        addSubclass();   // Dog ⊑ Animal
        CqContext c = CqContext.of(mm);
        new RobotSparqlDirStore().upsert(c, cq("subclass", "SELECT ?s WHERE { ?s "
                + "<http://www.w3.org/2000/01/rdf-schema#subClassOf> <" + NS + "Animal> }",
                Expectation.nonEmpty()));
        Map<String, Object> r = runCq(new ToolContext(HeadlessAccess.over(mm), null), args());
        assertEquals(1, r.get("total"));
        assertEquals(1, r.get("passed"));
        assertEquals("pass", r.get("gate"));
    }

    @Test
    void runGatesFailOnAnyWhenARequirementBreaks(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        addSubclass();   // Dog ⊑ Animal exists, so an EMPTY expectation fails
        CqContext c = CqContext.of(mm);
        new RobotSparqlDirStore().upsert(c, cq("must-be-empty", "SELECT ?s WHERE { ?s "
                + "<http://www.w3.org/2000/01/rdf-schema#subClassOf> <" + NS + "Animal> }",
                Expectation.empty()));
        Map<String, Object> r = runCq(new ToolContext(HeadlessAccess.over(mm), null),
                args("fail_on", "any"));
        assertEquals(1, r.get("failed"));
        assertEquals("fail", r.get("gate"));
    }

    @Test
    void runFiltersByIds(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        new RobotSparqlDirStore().upsert(c, cq("keep", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        new RobotSparqlDirStore().upsert(c, cq("drop", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        Map<String, Object> r = runCq(new ToolContext(HeadlessAccess.over(mm), null),
                args("ids", List.of("keep")));
        assertEquals(1, r.get("total"), "only the id-matched CQ runs");
    }

    // ------------------------------------------------------------------ removeCq (pre-consent branches)

    @Test
    void removeMissingIdIsAGuidedError(@TempDir File dir) throws Exception {
        ToolContext ctx = new ToolContext(HeadlessAccess.over(saved(dir)), null);
        Map<String, Object> r = removeCq(ctx, args("id", "nope"));
        assertTrue(r.containsKey("error"));
        assertTrue(String.valueOf(r.get("error")).contains("No competency question"));
    }

    @Test
    void removeAmbiguousIdAcrossStoresRequiresConvention(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        new RobotSparqlDirStore().upsert(c, cq("dupe", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        new SidecarManifestStore().upsert(c, cq("dupe", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        Map<String, Object> r = removeCq(new ToolContext(HeadlessAccess.over(mm), null), args("id", "dupe"));
        assertTrue(r.containsKey("error"));
        assertTrue(String.valueOf(r.get("error")).contains("several conventions"),
                "the same id in two stores forces an explicit convention");
    }

    // ------------------------------------------------------------------ build / nextId / describeTarget

    @Test
    void buildFillsDefaultsAndMintsAnId(@TempDir File dir) throws Exception {
        CqContext c = CqContext.of(saved(dir));
        RobotSparqlDirStore store = new RobotSparqlDirStore();
        CompetencyQuestion cq = build(args("text", "Which animals?"), "SELECT ?s WHERE { ?s a ?t }",
                store, c);
        assertEquals("SELECT ?s WHERE { ?s a ?t }", cq.query);
        assertEquals("Which animals?", cq.text);
        assertEquals("sparql", cq.queryLang, "query_lang defaults to sparql");
        assertTrue(cq.includeInferred, "include_inferred defaults to true");
        assertEquals(Expectation.Kind.NON_EMPTY, cq.expected.kind, "expected defaults to nonEmpty");
        assertEquals(Cq.CONV_ROBOT, cq.convention, "the resolving store tags the convention");
        assertEquals("CQ-1", cq.id, "an id is minted when omitted");
    }

    @Test
    void nextIdWalksTheHighestNumericSuffix(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        RobotSparqlDirStore store = new RobotSparqlDirStore();
        assertEquals("CQ-1", nextId(store, c), "empty store starts at CQ-1");
        store.upsert(c, cq("CQ-3", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        store.upsert(c, cq("CQ-note", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));  // non-numeric
        assertEquals("CQ-4", nextId(store, c), "the highest numeric suffix wins; non-numeric ignored");
    }

    @Test
    void nextIdNeverReusesTheIdOfAnEntryThatFailedToLoad(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        RobotSparqlDirStore store = new RobotSparqlDirStore();
        store.upsert(c, cq("CQ-1", "SELECT ?s WHERE { ?s a ?t }", Expectation.nonEmpty()));
        // A retained CQ-2 that load() skips (unsupported status) but whose id an upsert would still match.
        File cqs = new File(dir, "cqs");
        java.nio.file.Files.writeString(new File(cqs, "CQ-2.rq").toPath(),
                "# id: CQ-2\n# status: unknown_status\nSELECT ?s WHERE { ?s a ?t }\n");
        assertTrue(store.load(c).ok.stream().noneMatch(q -> "CQ-2".equals(q.id)),
                "precondition: the invalid-status entry is skipped at load");

        assertEquals("CQ-3", nextId(store, c),
                "a skipped entry's id must still be reserved, or the next add overwrites its file");
    }

    @Test
    @SuppressWarnings("unchecked")
    void retiredCompetencyQuestionLoadsListsAndIsExcludedFromRuns(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        CqContext c = CqContext.of(mm);
        RobotSparqlDirStore store = new RobotSparqlDirStore();
        CompetencyQuestion retired = build(Map.of(
                "id", "CQ-9",
                "text", "Old requirement",
                "status", "retired"),
                "SELECT ?s WHERE { ?s a <http://example.org/NeverExists> }", store, c);
        CompetencyQuestion.validate(retired);
        store.upsert(c, retired);

        ToolContext ctx = new ToolContext(HeadlessAccess.over(mm), null);
        Map<String, Object> listed = listCq(mm, args("status", "retired"));
        assertEquals(1, listed.get("count"));
        assertTrue(((List<?>) listed.get("skipped")).isEmpty());

        Map<String, Object> run = runCq(ctx, args("fail_on", "any"));
        assertEquals(0, run.get("total"));
        assertEquals("pass", run.get("gate"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void suiteTargetedAddWritesToPolicySuitePathAndLiveListAndRunHonorPolicy(@TempDir java.nio.file.Path root)
            throws Exception {
        java.nio.file.Path srcDir = root.resolve("src");
        java.nio.file.Files.createDirectories(srcDir);
        java.nio.file.Path expectedSuiteDir = root.resolve("qc/cqs-core");
        java.nio.file.Files.createDirectories(expectedSuiteDir);
        java.nio.file.Path policyDir = root.resolve(".protege-mcp");
        java.nio.file.Files.createDirectories(policyDir);
        io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.writePolicy(
                policyDir.resolve("project.yaml"),
                io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.minimalPolicy(
                        "suite-test", "http://example.org/o")
                        + "validation:\n"
                        + "  required_stages: [cqs]\n"
                        + "  competency_questions:\n"
                        + "    suites:\n"
                        + "      - id: core\n"
                        + "        convention: robot-sparql-dir\n"
                        + "        path: qc/cqs-core\n"
                        + "        tier: provisional\n");
        OWLModelManager mm = saved(srcDir.toFile());
        var loadedPolicy = io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(
                null, srcDir.resolve("ontology.owl"));
        assertTrue(loadedPolicy.loaded() && loadedPolicy.valid(),
                () -> "policy issues: " + loadedPolicy.issues());
        io.github.hakjuoh.protege_mcp.server.OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access,
                new io.github.hakjuoh.protege_mcp.server.McpServerController(access));
        List<io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification> specs =
                ToolCatalog.buildAll(ctx);
        var addSpec = specs.stream().filter(s -> "add_competency_question".equals(s.tool().name()))
                .findFirst().orElseThrow();

        var addedRes = addSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new io.modelcontextprotocol.spec.McpSchema.CallToolRequest("add_competency_question", Map.of(
                        "suite", "core",
                        "text", "Does anything exist?",
                        "query", "SELECT ?s WHERE { ?s a <http://example.org/Missing> }")));
        assertFalse(Boolean.TRUE.equals(addedRes.isError()),
                () -> String.valueOf(addedRes.structuredContent()));
        Map<String, Object> addedBody = (Map<String, Object>) addedRes.structuredContent();
        assertTrue(String.valueOf(addedBody.get("target")).endsWith("qc/cqs-core"),
                () -> "target should name suite path: " + addedBody.get("target"));
        try (var stream = java.nio.file.Files.list(expectedSuiteDir)) {
            assertEquals(1L, stream.count(), "CQ file should be written into the policy suite directory");
        }
        assertFalse(java.nio.file.Files.exists(srcDir.resolve("cqs")),
                "default sidecar cqs/ next to ontology must not be created");

        Map<String, Object> listed = listCq(mm, args());
        assertEquals(1, listed.get("count"));

        Map<String, Object> run = runCq(ctx, args("fail_on", "any"));
        assertEquals(1, run.get("total"));
        assertEquals(1, run.get("provisional_failed"));
        assertEquals("pass", run.get("gate"),
                "provisional default tier from policy must not fail the release gate");
    }

    @Test
    @SuppressWarnings("unchecked")
    void addCompetencyQuestionEmbedsUsedMissingPrefixesForStandalonePortability(@TempDir File dir)
            throws Exception {
        OWLModelManager mm = saved(dir);
        // Register custom prefixes on the active ontology's document format.
        org.semanticweb.owlapi.formats.PrefixDocumentFormat fmt =
                new org.semanticweb.owlapi.formats.TurtleDocumentFormat();
        fmt.setPrefix("ex:", NS);
        fmt.setPrefix("unused:", "http://example.org/unused#");
        m.setOntologyFormat(o, fmt);
        addSubclass();

        io.github.hakjuoh.protege_mcp.server.OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access,
                new io.github.hakjuoh.protege_mcp.server.McpServerController(access));
        var addSpec = ToolCatalog.buildAll(ctx).stream()
                .filter(s -> "add_competency_question".equals(s.tool().name()))
                .findFirst().orElseThrow();

        var res = addSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new io.modelcontextprotocol.spec.McpSchema.CallToolRequest("add_competency_question", Map.of(
                        "id", "CQ-1",
                        "text", "Does Dog subclass Animal?",
                        "query", "# unused:Ignored\nSELECT ?s WHERE { ?s rdfs:subClassOf ex:Animal }",
                        "expected", "nonEmpty",
                        "include_inferred", false)));
        assertFalse(Boolean.TRUE.equals(res.isError()), () -> String.valueOf(res.structuredContent()));

        String rqText = java.nio.file.Files.readString(new File(dir, "cqs/CQ-1.rq").toPath());
        assertTrue(rqText.contains("PREFIX ex: <" + NS + ">"),
                "embeds used custom prefix ex:\n" + rqText);
        assertTrue(rqText.contains("PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>"),
                "embeds used standard prefix rdfs:\n" + rqText);
        assertFalse(rqText.contains("PREFIX unused:"),
                "does not emit prefixes that only appear in comments:\n" + rqText);
        assertFalse(rqText.contains("PREFIX owl:"),
                "does not emit unused standard prefixes:\n" + rqText);

        // Standalone Jena parse (no injected prefixes, matching ROBOT verify/query) must succeed.
        CompetencyQuestion reloaded = RobotSparqlDirStore.readCq(new File(dir, "cqs/CQ-1.rq"));
        org.apache.jena.query.Query parsedStandalone = org.apache.jena.query.QueryFactory.create(reloaded.query);
        assertEquals(NS, parsedStandalone.getPrefixMapping().getNsPrefixURI("ex"));

        // Rebinding ex: on the live ontology later must not alter what the stored CQ queries.
        fmt.setPrefix("ex:", "http://example.org/other#");
        Map<String, Object> run = runCq(ctx, args("ids", List.of("CQ-1")));
        assertEquals(1, run.get("passed"),
                "stored CQ remains bound to the authoring-time namespace after set_prefix rebinding: " + run);
    }

    @Test
    void describeTargetNamesEachConvention(@TempDir File dir) throws Exception {
        CqContext c = CqContext.of(saved(dir));
        assertTrue(describeTarget(new RobotSparqlDirStore(), c).contains("cqs"),
                "robot-sparql-dir points at the cqs/ folder");
        assertTrue(describeTarget(new SidecarManifestStore(), c).contains("cqs.json"),
                "sidecar-manifest points at the <basename>-cqs.json file");
        assertEquals("the active ontology (annotations)",
                describeTarget(new OntologyAnnotationsStore(), c));
    }

    // ------------------------------------------------------------------ fixtures

    /** Add Dog ⊑ Animal to the already-{@code saved} ontology {@code o}. */
    private void addSubclass() {
        OWLDataFactory df = m.getOWLDataFactory();
        OWLClass animal = df.getOWLClass(IRI.create(NS + "Animal"));
        OWLClass dog = df.getOWLClass(IRI.create(NS + "Dog"));
        m.addAxiom(o, df.getOWLDeclarationAxiom(animal));
        m.addAxiom(o, df.getOWLDeclarationAxiom(dog));
        m.addAxiom(o, df.getOWLSubClassOfAxiom(dog, animal));
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildPreservesProvenanceAndDlRunFailsClosedWithoutCompatibleReasoner(@TempDir File dir)
            throws Exception {
        OWLModelManager noReasonerMm = saved(dir);
        addSubclass();
        CqContext c = CqContext.of(noReasonerMm);
        RobotSparqlDirStore store = new RobotSparqlDirStore();

        CompetencyQuestion cq = build(Map.of(
                "text", "All subtypes of Animal",
                "query_lang", "dl",
                "source_doc", "requirements.md#r1",
                "stakeholder", "Zoology Panel",
                "related_entities", List.of("Animal", "Dog")),
                "Animal", store, c);
        assertEquals("dl", cq.queryLang);
        assertEquals("requirements.md#r1", cq.sourceDoc);
        assertEquals("Zoology Panel", cq.stakeholder);
        assertEquals(List.of("Animal", "Dog"), cq.relatedEntities);
        store.upsert(c, cq);

        // No reasoner selected -> fail_on=any fails closed with explicit error.
        OWLModelManager noneSelected = FakeModelManager.withNoReasonerSelected(o);
        Map<String, Object> runNoReasoner = runCq(
                new ToolContext(HeadlessAccess.over(noneSelected), null),
                args("fail_on", "any"));
        assertEquals(1, runNoReasoner.get("failed"));
        assertEquals("fail", runNoReasoner.get("gate"));
        List<Map<String, Object>> failedRows =
                (List<Map<String, Object>>) runNoReasoner.get("questions");
        assertTrue(failedRows.get(0).get("error") != null);
        assertEquals("dl", failedRows.get(0).get("query_lang"));
        assertEquals("requirements.md#r1", failedRows.get(0).get("source_doc"));

        // With HermiT active reasoner -> passes!
        org.semanticweb.owlapi.reasoner.OWLReasoner hermit =
                new org.semanticweb.HermiT.ReasonerFactory().createReasoner(o);
        try {
            OWLModelManager withHermit = withHermitReasoner(o, hermit);
            Map<String, Object> runHermit = runCq(
                    new ToolContext(HeadlessAccess.over(withHermit), null),
                    args("fail_on", "any"));
            assertEquals(1, runHermit.get("passed"));
            assertEquals(0, runHermit.get("failed"));
            assertEquals("pass", runHermit.get("gate"));
        } finally {
            hermit.dispose();
        }
    }

    private static OWLModelManager withHermitReasoner(OWLOntology ont,
            org.semanticweb.owlapi.reasoner.OWLReasoner reasoner) {
        org.protege.editor.owl.model.inference.OWLReasonerManager rm =
                (org.protege.editor.owl.model.inference.OWLReasonerManager)
                        java.lang.reflect.Proxy.newProxyInstance(
                                CompetencyQuestionToolsCoverageTest.class.getClassLoader(),
                                new Class<?>[] {
                                        org.protege.editor.owl.model.inference.OWLReasonerManager.class
                                },
                                (proxy, method, args) -> switch (method.getName()) {
                                    case "getReasonerStatus" ->
                                            org.protege.editor.owl.model.inference.ReasonerStatus.INITIALIZED;
                                    case "getCurrentReasonerName" -> "HermiT";
                                    case "getCurrentReasonerFactoryId" ->
                                            "org.semanticweb.HermiT.ReasonerFactory";
                                    default -> null;
                                });
        OWLModelManager base = FakeModelManager.over(ont);
        return (OWLModelManager) java.lang.reflect.Proxy.newProxyInstance(
                CompetencyQuestionToolsCoverageTest.class.getClassLoader(),
                new Class<?>[] { OWLModelManager.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getOWLReasonerManager" -> rm;
                    case "getReasoner" -> reasoner;
                    default -> method.invoke(base, args);
                });
    }

    @Test
    void coverageCheckDoesNotTreatANonexistentIriAsResolved(@TempDir File dir) throws Exception {
        OWLModelManager mm = saved(dir);
        OWLClass real = m.getOWLDataFactory().getOWLClass(IRI.create(NS + "Real"));
        m.addAxiom(o, m.getOWLDataFactory().getOWLDeclarationAxiom(real));
        Method exists = CompetencyQuestionTools.class.getDeclaredMethod("entityExists",
                OWLModelManager.class, String.class);
        exists.setAccessible(true);

        assertTrue((Boolean) exists.invoke(null, mm, NS + "Real"));
        assertFalse((Boolean) exists.invoke(null, mm, NS + "DoesNotExist"));
        assertFalse((Boolean) exists.invoke(null, mm, "http://ex.org/o#Gone"));
        assertFalse((Boolean) exists.invoke(null, mm, " "));
        // and checking must not have minted anything
        assertFalse(o.containsClassInSignature(IRI.create(NS + "DoesNotExist")));
    }

    @Test
    void entailedOrBothGraphModeNeedsTheInferredGraphEvenWithoutIncludeInferred() {
        CompetencyQuestion q = cq("CQ-1", "ASK { ?s ?p ?o }", null);
        q.includeInferred = false;
        q.graphMode = "auto";
        assertFalse(q.needsInferences());
        q.graphMode = null;
        assertFalse(q.needsInferences());
        q.graphMode = "entailed";
        assertTrue(q.needsInferences());
        q.graphMode = "BOTH";
        assertTrue(q.needsInferences());
        q.graphMode = "asserted";
        assertFalse(q.needsInferences());
        q.includeInferred = true;
        assertTrue(q.needsInferences());
    }
}
