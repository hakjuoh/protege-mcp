package io.github.hakjuoh.protege_mcp.core.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.semanticweb.HermiT.ReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class HeadlessParityToolsTest {

    @Test
    @SuppressWarnings("unchecked")
    void allSixteenParityToolsExecuteEndToEndWithoutMutatingDisk(@TempDir Path temp)
            throws Exception {
        withHome(temp.resolve("home"), () -> {
            Path project = createSampleProject(temp.resolve("project"));
            Path policyPath = project.resolve("project.yaml");
            String ontologyBefore = Files.readString(project.resolve("ontology.ttl"));

            HeadlessToolService service = new HeadlessToolService(
                    policyPath, new ReasonerFactory(), Clock.systemUTC());

            Map<String, Object> summary = exec(service, "summarize_ontology",
                    Map.of("include_imports", false));
            assertNotNull(summary.get("relational_density"));
            assertNotNull(summary.get("documentation_coverage"));
            assertNotNull(summary.get("hierarchy_balance"));

            Map<String, Object> ctx = exec(service, "get_ontology_context", Map.of("limit", 25));
            assertEquals("https://example.org/ontology",
                    ((Map<String, Object>) ctx.get("active_ontology")).get("ontology_iri"));
            assertTrue(String.valueOf(ctx.get("write_protection")).contains("read-only"));
            assertNotNull(ctx.get("prefixes"));
            assertNotNull(ctx.get("root_classes"));

            Map<String, Object> search = exec(service, "search_entities",
                    Map.of("query", "Dog", "type", "class"));
            assertEquals(1, search.get("count"));

            Map<String, Object> entity = exec(service, "get_entity", Map.of("entity", "Dog"));
            assertEquals(1, entity.get("count"));
            List<Map<String, Object>> entityMatches = (List<Map<String, Object>>) entity.get("matches");
            assertEquals("https://example.org/ontology#Dog", entityMatches.get(0).get("iri"));

            Map<String, Object> ectx = exec(service, "get_entity_context", Map.of("entity", "Dog"));
            List<Map<String, Object>> entities = (List<Map<String, Object>>) ectx.get("entities");
            assertTrue(String.valueOf(entities.get(0).get("super_classes")).contains("Mammal"));

            Map<String, Object> axioms = exec(service, "get_axioms_for_entity",
                    Map.of("entity", "Dog"));
            assertTrue(((Number) ((Map<String, Object>) axioms.get("axioms")).get("count"))
                    .intValue() >= 2);

            Map<String, Object> schema = exec(service, "sparql_schema", Map.of("limit", 20));
            assertNotNull(schema.get("prefix_lines"));

            Map<String, Object> validateQ = exec(service, "sparql_validate", Map.of(
                    "query", "SELECT ?c WHERE { ?c a <http://www.w3.org/2002/07/owl#Class> }",
                    "dry_run", true));
            assertEquals(true, validateQ.get("executable"));

            HeadlessExecutionException beforeReason = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "sparql_query", Map.of(
                            "query", "SELECT ?s WHERE { ?s <http://www.w3.org/2000/01/rdf-schema#subClassOf> ?o }",
                            "include_inferred", true)));
            assertEquals("reasoner_not_classified", beforeReason.code());

            Map<String, Object> reasoned = exec(service, "run_reasoner", Map.of());
            assertEquals(false, reasoned.get("inconsistent"));
            assertEquals(1, reasoned.get("unsatisfiable_count"));

            Map<String, Object> unsat = exec(service, "get_unsatisfiable_classes", Map.of());
            assertEquals(false, unsat.get("coherent"));
            assertTrue(((List<?>) unsat.get("items")).toString().contains("Impossible"));

            Map<String, Object> inferredSparql = exec(service, "sparql_query", Map.of(
                    "query", "PREFIX ex: <https://example.org/ontology#> ASK { ex:fido a ex:Animal }",
                    "include_inferred", false));
            assertEquals("ASK", inferredSparql.get("query_type"));
            assertEquals(false, inferredSparql.get("boolean"));
            Map<String, Object> inferredSelect = exec(service, "sparql_query", Map.of(
                    "query", "PREFIX ex: <https://example.org/ontology#> ASK { ex:fido a ex:Animal }",
                    "include_inferred", true));
            assertEquals(true, inferredSelect.get("boolean"));

            Map<String, Object> expl = exec(service, "get_explanations", Map.of(
                    "axiom_type", "subclass_of",
                    "sub", "Dog",
                    "super", "Animal",
                    "max", 2));
            assertEquals(true, expl.get("entailed"));
            assertFalse(((List<?>) expl.get("justifications")).isEmpty());

            Map<String, Object> validated = exec(service, "validate_ontology", Map.of(
                    "check_profile", true,
                    "owl_profile", "DL",
                    "with_reasoner", true));
            assertNotNull(validated.get("profile"));
            assertNotNull(validated.get("recommended_next_step"));
            assertNotNull(validated.get("reasoner"));

            final Map<String, Object> previewOk;
            try {
                previewOk = exec(service, "preview_change_set", Map.of(
                        "strict", true,
                        "operations", List.of(Map.of(
                                "op", "add",
                                "axiom_type", "subclass_of",
                                "sub", "https://example.org/ontology#Puppy",
                                "super", "https://example.org/ontology#Dog")),
                        "gates", List.of("structural", "governance")));
            } catch (HeadlessExecutionException unexpected) {
                throw new AssertionError("preview_change_set failed: code=" + unexpected.code()
                        + " details=" + unexpected.details() + " causeDetails="
                        + (unexpected.getCause() instanceof HeadlessExecutionException ce
                                ? ce.details() : null),
                        unexpected);
            }
            assertEquals(false, previewOk.get("live_mutated"));
            assertNotNull(previewOk.get("impact"));

            // Strict ambiguity triggers ambiguous_entity cleanly, NOT mutation_outcome_unknown
            HeadlessExecutionException ambig = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "preview_change_set", Map.of(
                            "strict", true,
                            "operations", List.of(Map.of(
                                    "op", "add",
                                    "axiom_type", "subclass_of",
                                    "sub", "Ambiguous",
                                    "super", "Animal")))));
            assertEquals("ambiguous_entity", ambig.code());
            assertEquals(true, ambig.details().get("effects_prevented"));

            assertEquals(ontologyBefore, Files.readString(project.resolve("ontology.ttl")));
            return null;
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadOntologyEnforcesNoNetworkConfinementMissingImportsAndLock(@TempDir Path temp)
            throws Exception {
        withHome(temp.resolve("home"), () -> {
            Path project = createSampleProject(temp.resolve("project"));
            Path outside = temp.resolve("outside.ttl");
            Files.writeString(outside, "<https://example.org/outside> a <http://www.w3.org/2002/07/owl#Ontology> .");

            Files.writeString(project.resolve("module.ttl"), """
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    <https://example.org/mod> a owl:Ontology ;
                      owl:imports <https://remote.example.org/blocked.owl> .
                    <https://example.org/mod#Term> a owl:Class .
                    """);

            HeadlessToolService service = new HeadlessToolService(
                    project.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());

            HeadlessExecutionException remoteErr = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "load_ontology", Map.of("source", "https://example.org/r.owl")));
            assertEquals("network_denied", remoteErr.code());

            HeadlessExecutionException allowErr = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "load_ontology", Map.of("source", "ontology.ttl", "network", "allow")));
            assertEquals("network_denied", allowErr.code());

            HeadlessExecutionException outsideErr = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "load_ontology", Map.of("source", outside.toString())));
            assertEquals("path_outside_project", outsideErr.code());

            HeadlessExecutionException strictMissing = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "load_ontology", Map.of(
                            "source", "module.ttl", "missing_imports", "error")));
            assertEquals("missing_imports", strictMissing.code());
            assertEquals(true, strictMissing.details().get("effects_prevented"));

            Map<String, Object> warnLoaded = exec(service, "load_ontology", Map.of(
                    "source", "module.ttl", "missing_imports", "warn"));
            assertTrue(((List<?>) warnLoaded.get("unresolved_imports"))
                    .contains("https://remote.example.org/blocked.owl"));
            assertNotNull(warnLoaded.get("catalog_stub"));

            // Reload same document with updated axiom on disk
            Files.writeString(project.resolve("module.ttl"), """
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    <https://example.org/mod> a owl:Ontology ;
                      owl:imports <https://remote.example.org/blocked.owl> .
                    <https://example.org/mod#Term> a owl:Class .
                    <https://example.org/mod#Term2> a owl:Class .
                    """);
            Map<String, Object> reloaded = exec(service, "load_ontology", Map.of(
                    "source", "module.ttl", "missing_imports", "silent", "reload", true));
            assertEquals(true, reloaded.get("reloaded"));
            assertTrue(((List<?>) reloaded.get("unresolved_imports")).isEmpty());
            return null;
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadOntologyNeverFollowsFileOrJarImportsOutsideTheProject(@TempDir Path temp) throws Exception {
        withHome(temp.resolve("home"), () -> {
            Path project = createSampleProject(temp.resolve("project"));
            Path outside = temp.resolve("outside-secret.ttl");
            Files.writeString(outside, """
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                    <https://example.org/secret> a owl:Ontology .
                    <https://example.org/secret#TopSecretClass> a owl:Class ; rdfs:label "outside-file secret" .
                    """);
            // A loopback listener: a jar:http: import would make the JVM itself issue a request to it.
            try (java.net.ServerSocket listener = new java.net.ServerSocket(0, 5,
                    java.net.InetAddress.getLoopbackAddress())) {
                listener.setSoTimeout(2_000);
                java.util.concurrent.atomic.AtomicBoolean contacted =
                        new java.util.concurrent.atomic.AtomicBoolean();
                Thread accept = new Thread(() -> {
                    try (java.net.Socket ignored = listener.accept()) {
                        contacted.set(true);
                    } catch (java.io.IOException noConnection) {
                        // expected: nothing connected within the window
                    }
                });
                accept.setDaemon(true);
                accept.start();

                Files.writeString(project.resolve("leak.ttl"), """
                        @prefix owl: <http://www.w3.org/2002/07/owl#> .
                        <https://example.org/leak> a owl:Ontology ;
                            owl:imports <%s> , <jar:http://127.0.0.1:%d/probe.jar!/a.ttl> .
                        <https://example.org/leak#Own> a owl:Class .
                        """.formatted(outside.toUri(), listener.getLocalPort()));

                HeadlessToolService service = new HeadlessToolService(
                        project.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());
                // Run the load on its own thread with a deadline: against a vulnerable loader the jar:http:
                // dereference blocks on the listener, and a hung test is a worse signal than a failed one.
                java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
                final Map<String, Object> loaded;
                final Map<String, Object> found;
                try {
                    var future = pool.submit(() -> {
                        Map<String, Object> l = exec(service, "load_ontology", Map.of(
                                "source", "leak.ttl", "missing_imports", "warn"));
                        return List.of(l, exec(service, "search_entities", Map.of("query", "secret")));
                    });
                    List<Map<String, Object>> both;
                    try {
                        both = future.get(20, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (java.util.concurrent.TimeoutException blocked) {
                        throw new AssertionError("the load blocked dereferencing a jar:http: import "
                                + "(contacted=" + contacted.get() + ")");
                    }
                    loaded = both.get(0);
                    found = both.get(1);
                } finally {
                    pool.shutdownNow();
                }

                accept.join(3_000);
                assertFalse(contacted.get(), "a jar:http: import must not open an outbound connection");
                assertFalse(String.valueOf(found).contains("TopSecretClass"),
                        "a file: import outside the project must not leak its content: " + found);
                List<?> unresolved = (List<?>) loaded.get("unresolved_imports");
                assertTrue(unresolved.contains(outside.toUri().toString()), String.valueOf(unresolved));
            }
            return null;
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void headlessCqToolsOperateOnTheGovernedCqPathFromThePolicy(@TempDir Path temp) throws Exception {
        withHome(temp.resolve("home"), () -> {
            Path project = createSampleProject(temp.resolve("project"));
            Files.writeString(project.resolve("project.yaml"), Files.readString(project.resolve("project.yaml"))
                    + "  competency_questions:\n"
                    + "    convention: robot-sparql-dir\n"
                    + "    path: cqs\n");
            Files.createDirectories(project.resolve("cqs"));
            Files.writeString(project.resolve("cqs/CQ-1.rq"), "# id: CQ-1\n# text: Existing dogs CQ\n"
                    + "SELECT ?x WHERE { ?x a <https://example.org/ontology#Dog> }\n");

            HeadlessToolService service = new HeadlessToolService(
                    project.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());

            // The governed folder is what gets listed (it used to read a non-existent `paths` list -> empty)...
            Map<String, Object> listed = exec(service, "list_competency_questions", Map.of());
            assertEquals(1, ((Number) listed.get("count")).intValue(), String.valueOf(listed));
            assertTrue(((List<?>) listed.get("conventions_found")).contains("robot-sparql-dir"));

            // ...and a new CQ is written THERE with a fresh id (it used to land in sparql/ and reuse CQ-1).
            Map<String, Object> added = exec(service, "add_competency_question", Map.of(
                    "text", "New CQ", "query", "SELECT ?x WHERE { ?x a <https://example.org/ontology#Animal> }"));
            assertEquals("CQ-2", added.get("id"), String.valueOf(added));
            assertTrue(String.valueOf(added.get("path")).replace('\\', '/').startsWith("cqs/"),
                    "written inside the governed folder: " + added);
            assertTrue(Files.isRegularFile(project.resolve("cqs/CQ-2.rq")));
            assertFalse(Files.exists(project.resolve("sparql")),
                    "nothing may be written to the ungoverned default sparql/ folder");
            return null;
        });
    }

    @Test
    void runCompetencyQuestionsWorksWhenThePolicyDeclaresNoCqBlock(@TempDir Path temp) throws Exception {
        withHome(temp.resolve("home"), () -> {
            Path project = createSampleProject(temp.resolve("project"));
            HeadlessToolService service = new HeadlessToolService(
                    project.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());
            // add_competency_question writes to the default sparql/ folder without touching the policy;
            // running afterwards used to fail with an opaque internal_error (AssetException).
            exec(service, "add_competency_question", Map.of("text", "Dogs",
                    "query", "SELECT ?x WHERE { ?x a <https://example.org/ontology#Dog> }"));
            for (Map<String, Object> args : List.<Map<String, Object>>of(
                    Map.of(), Map.of("convention", "robot-sparql-dir"))) {
                Map<String, Object> result = exec(service, "run_competency_questions", args);
                assertEquals(1, ((Number) result.get("total")).intValue(), String.valueOf(result));
            }
            return null;
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void headlessRobotSparqlCqAvoidsFilenameCollisionsProtectsSkippedFilesAndUpdatesInPlace(
            @TempDir Path temp) throws Exception {
        withHome(temp.resolve("home"), () -> {
            Path project = createSampleProject(temp.resolve("project"));
            Path sparqlDir = project.resolve("sparql");
            Files.createDirectories(sparqlDir);
            // Pre-existing malformed CQ-1.rq (skipped on load) must not be clobbered by auto-minting.
            String malformed = "# id: CQ-1\n# expected: not_a_valid_expectation\nSELECT ?x WHERE { ?x a ?y }\n";
            Files.writeString(sparqlDir.resolve("CQ-1.rq"), malformed);
            // Pre-existing custom-named file owning CQ-10 must be updated in place.
            Files.writeString(sparqlDir.resolve("custom-dogs.rq"),
                    "# id: CQ-10\n# text: Original dogs\nSELECT ?x WHERE { ?x a <https://example.org/ontology#Dog> }\n");

            HeadlessToolService service = new HeadlessToolService(
                    project.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());

            // Auto-mint skips CQ-1 (reserved by malformed CQ-1.rq) and mints CQ-2.
            Map<String, Object> minted = exec(service, "add_competency_question", Map.of(
                    "text", "Animals",
                    "query", "SELECT ?x WHERE { ?x a <https://example.org/ontology#Animal> }"));
            assertEquals("CQ-2", minted.get("id"), String.valueOf(minted));
            assertEquals(true, minted.get("created"));
            assertEquals(malformed, Files.readString(sparqlDir.resolve("CQ-1.rq")));

            // Explicit update of CQ-10 reuses sparql/custom-dogs.rq in place and reports created=false.
            Map<String, Object> updated = exec(service, "add_competency_question", Map.of(
                    "id", "CQ-10",
                    "text", "Updated dogs",
                    "query", "SELECT ?x WHERE { ?x a <https://example.org/ontology#Dog> }"));
            assertEquals("CQ-10", updated.get("id"));
            assertEquals(false, updated.get("created"));
            assertEquals("sparql/custom-dogs.rq", updated.get("path"));
            assertFalse(Files.exists(sparqlDir.resolve("CQ-10.rq")));

            // Distinct IDs that sanitize to the same filename stem ('CQ:1' vs 'CQ_1') must NOT overwrite each other.
            Map<String, Object> colon = exec(service, "add_competency_question", Map.of(
                    "id", "CQ:1",
                    "text", "Colon CQ",
                    "query", "SELECT ?x WHERE { ?x a <https://example.org/ontology#Dog> }"));
            Map<String, Object> under = exec(service, "add_competency_question", Map.of(
                    "id", "CQ_1",
                    "text", "Underscore CQ",
                    "query", "SELECT ?x WHERE { ?x a <https://example.org/ontology#Animal> }"));
            assertEquals(true, colon.get("created"));
            assertEquals(true, under.get("created"));
            assertFalse(colon.get("path").equals(under.get("path")),
                    "colliding sanitized stems must allocate distinct files: " + colon + " vs " + under);

            Map<String, Object> listed = exec(service, "list_competency_questions", Map.of());
            List<String> ids = ((List<Map<String, Object>>) listed.get("competency_questions"))
                    .stream().map(m -> String.valueOf(m.get("id"))).toList();
            assertTrue(ids.containsAll(List.of("CQ-2", "CQ-10", "CQ:1", "CQ_1")), String.valueOf(ids));

            // Updating CQ:1 updates its file in place (created=false) and leaves CQ_1 untouched.
            Map<String, Object> colonUpdated = exec(service, "add_competency_question", Map.of(
                    "id", "CQ:1",
                    "text", "Colon CQ v2",
                    "query", "SELECT ?x WHERE { ?x a <https://example.org/ontology#Dog> }"));
            assertEquals(false, colonUpdated.get("created"));
            assertEquals(colon.get("path"), colonUpdated.get("path"));

            // Removing CQ:1 removes only CQ:1 while CQ_1 remains.
            Map<String, Object> removed = exec(service, "remove_competency_question", Map.of("id", "CQ:1"));
            assertEquals(true, removed.get("removed"));
            assertEquals("robot-sparql-dir", removed.get("convention"));
            Map<String, Object> afterRemove = exec(service, "list_competency_questions", Map.of());
            List<String> remainingIds = ((List<Map<String, Object>>) afterRemove.get("competency_questions"))
                    .stream().map(m -> String.valueOf(m.get("id"))).toList();
            assertFalse(remainingIds.contains("CQ:1"));
            assertTrue(remainingIds.contains("CQ_1"));
            return null;
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void toolProfilesFilterParityExecutionAndCapabilitiesSurface(@TempDir Path temp)
            throws Exception {
        withHome(temp.resolve("home"), () -> {
            Path project = createSampleProject(temp.resolve("project"));
            HeadlessToolService service = new HeadlessToolService(
                    project.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());

            Map<String, Object> cap = service.execute(HeadlessToolCatalog.SURFACE_TOOL, Map.of(),
                    HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.READ_ONLY, 4096, 65536);
            List<Map<String, Object>> supported = (List<Map<String, Object>>) cap.get("supported_tools");
            List<String> names = supported.stream().map(m -> String.valueOf(m.get("name"))).toList();
            assertTrue(names.contains("summarize_ontology"));
            assertFalse(names.contains("preview_change_set"));
            assertFalse(names.contains("load_ontology"));

            HeadlessExecutionException denied = assertThrows(HeadlessExecutionException.class,
                    () -> service.execute("preview_change_set", Map.of("operations", List.of()),
                            HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.READ_ONLY,
                            4096, 65536));
            assertEquals("unknown_tool", denied.code());

            // 13. Offline remote-import edge cases: missing_imports=error returns catalog_stub,
            // missing_imports=silent still reports network_denied details, and gates=[cqs] fails closed.
            Files.writeString(project.resolve("remote-import.ttl"), """
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    <https://example.org/remote-import> a owl:Ontology ;
                      owl:imports <https://example.org/blocked-upper.owl> .
                    """);
            HeadlessExecutionException missingErr = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "load_ontology", Map.of(
                            "source", "remote-import.ttl",
                            "missing_imports", "error")));
            assertEquals("missing_imports", missingErr.code());
            assertTrue(missingErr.details().containsKey("catalog_stub"));
            @SuppressWarnings("unchecked")
            Map<String, Object> stub = (Map<String, Object>) missingErr.details().get("catalog_stub");
            assertEquals(List.of("https://example.org/blocked-upper.owl"),
                    stub.get("blocked_import_iris"));

            Map<String, Object> silentBlocked = exec(service, "load_ontology", Map.of(
                    "source", "remote-import.ttl",
                    "missing_imports", "silent",
                    "keep_active", true));
            assertEquals(List.of(), silentBlocked.get("unresolved_imports"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> silentDetails =
                    (List<Map<String, Object>>) silentBlocked.get("unresolved_import_details");
            assertEquals(1, silentDetails.size());
            assertEquals("network_denied", silentDetails.get(0).get("reason"));

            HeadlessExecutionException cqsGateErr = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "preview_change_set", Map.of(
                            "operations", List.of(Map.of(
                                    "op", "add",
                                    "axiom_type", "subclass_of",
                                    "sub", "Puppy",
                                    "super", "Dog")),
                            "gates", List.of("cqs"))));
            assertEquals("invalid_request", cqsGateErr.code());

            // 14. semantic_diff parity in inferred/both/asserted + qc-only access + offline fail-closed
            Files.writeString(project.resolve("right.ttl"), """
                    @prefix : <https://example.org/ontology#> .
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                    @prefix skos: <http://www.w3.org/2004/02/skos/core#> .
                    @prefix obo: <http://purl.obolibrary.org/obo/> .

                    <https://example.org/ontology> a owl:Ontology .
                    obo:IAO_0000115 a owl:AnnotationProperty ;
                      rdfs:label "definition" .
                    :Animal a owl:Class ;
                      rdfs:label "Animal" ;
                      obo:IAO_0000115 "Living organism." .
                    :Mammal a owl:Class ;
                      rdfs:subClassOf :Animal ;
                      rdfs:label "Mammal" .
                    :Dog a owl:Class ;
                      rdfs:subClassOf :Mammal ;
                      rdfs:label "Dog" ;
                      skos:prefLabel "Dog" .
                    :Puppy a owl:Class ;
                      rdfs:subClassOf :Dog .
                    :fido a :Puppy .
                    :Impossible a owl:Class ;
                      owl:equivalentClass [ a owl:Class ;
                        owl:intersectionOf ( :Animal [ a owl:Class ; owl:complementOf :Animal ] ) ] .
                    :AmbiguousOne a owl:Class ; rdfs:label "Ambiguous" .
                    :AmbiguousTwo a owl:Class ; rdfs:label "Ambiguous" .
                    """);
            Map<String, Object> semDiff = service.execute("semantic_diff", Map.of(
                    "right_document", "right.ttl",
                    "mode", "both",
                    "policy_path", "project.yaml"),
                    HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.QC_ONLY,
                    65_536, 1_048_576);
            assertEquals("both", semDiff.get("mode"));
            assertNotNull(semDiff.get("inferred"));
            assertNotNull(semDiff.get("stage_deltas"));
            assertNotNull(semDiff.get("module_ownership"));
            HeadlessExecutionException diffNetErr = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "semantic_diff", Map.of(
                            "right_document", "right.ttl",
                            "network", "allow")));
            assertEquals("network_denied", diffNetErr.code());
            HeadlessExecutionException diffPolicyAsserted = assertThrows(
                    HeadlessExecutionException.class,
                    () -> exec(service, "semantic_diff", Map.of(
                            "right_document", "right.ttl",
                            "mode", "asserted",
                            "policy_path", "project.yaml")));
            assertEquals("invalid_request", diffPolicyAsserted.code());
            return null;
        });
    }

    private static Map<String, Object> exec(HeadlessToolService service, String tool,
            Map<String, Object> args) throws Exception {
        return service.execute(tool, args, HeadlessToolService.DEFAULT_CAPABILITIES,
                ToolProfile.FULL, 65_536, 1_048_576);
    }

    private static Path createSampleProject(Path root) throws Exception {
        Files.createDirectories(root);
        Files.writeString(root.resolve("ontology.ttl"), """
                @prefix : <https://example.org/ontology#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix skos: <http://www.w3.org/2004/02/skos/core#> .
                @prefix obo: <http://purl.obolibrary.org/obo/> .

                <https://example.org/ontology> a owl:Ontology .
                obo:IAO_0000115 a owl:AnnotationProperty ;
                  rdfs:label "definition" .
                :Animal a owl:Class ;
                  rdfs:label "Animal" ;
                  obo:IAO_0000115 "Living organism." .
                :Mammal a owl:Class ;
                  rdfs:subClassOf :Animal ;
                  rdfs:label "Mammal" .
                :Dog a owl:Class ;
                  rdfs:subClassOf :Mammal ;
                  rdfs:label "Dog" ;
                  skos:prefLabel "Dog" .
                :fido a :Dog .
                :Puppy a owl:Class .
                :Impossible a owl:Class ;
                  owl:equivalentClass [ a owl:Class ;
                    owl:intersectionOf ( :Animal [ a owl:Class ; owl:complementOf :Animal ] ) ] .
                :AmbiguousOne a owl:Class ; rdfs:label "Ambiguous" .
                :AmbiguousTwo a owl:Class ; rdfs:label "Ambiguous" .
                """);
        Files.writeString(root.resolve("ro-crate-metadata.json"), """
                {"@context":"https://w3id.org/ro/crate/1.1/context","@graph":[
                  {"@id":"ro-crate-metadata.json","@type":"CreativeWork","about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.1"}},
                  {"@id":"./","@type":"Dataset","name":"Headless parity test","description":"Parity fixture.","datePublished":"2026-12-01","license":{"@id":"https://www.apache.org/licenses/LICENSE-2.0"},"identifier":"parity-test","conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"},"mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                  {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9","@type":"CreativeWork","name":"Ontology project profile"},
                  {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle","about":{"@id":"https://example.org/ontology"}},
                  {"@id":"https://example.org/ontology","@type":"Dataset","conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                ]}
                """);
        Files.writeString(root.resolve("project.yaml"), """
                plugin_version: '>=0.9.0'
                project_id: parity-test
                root_ontology: https://example.org/ontology
                project_root: .
                prefixes:
                  ex: https://example.org/ontology#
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
                  required_stages: [structural, governance]
                """);
        return root;
    }

    @Test
    @SuppressWarnings("unchecked")
    void actionableErrorsForInvalidPolicyUnmappedImportAndUnsupportedDatatype(@TempDir Path temp)
            throws Exception {
        withHome(temp.resolve("home"), () -> {
            // 1. Invalid policy surfaces concrete policy errors instead of opaque path failure
            Path badPolicyDir = createSampleProject(temp.resolve("bad-policy"));
            Files.writeString(badPolicyDir.resolve("project.yaml"), """
                    plugin_version: '>=0.9.0'
                    project_id: bad-policy
                    root_ontology: https://example.org/ontology
                    interoperability:
                      profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                      root_artifact: ontology.ttl
                      metadata: {path: ro-crate-metadata.json, format: ro-crate-1.1}
                      canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                    validation:
                      required_stages: [reasoner]
                    """);
            HeadlessToolService badPolicySvc = new HeadlessToolService(
                    badPolicyDir.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());
            HeadlessExecutionException policyEx = assertThrows(HeadlessExecutionException.class,
                    () -> exec(badPolicySvc, "get_ontology_context", Map.of()));
            assertEquals("policy_invalid", policyEx.code());
            assertTrue(policyEx.getMessage().contains("reasoner"), policyEx::getMessage);
            assertTrue(policyEx.details().get("policy_errors") instanceof List<?> errors
                    && !errors.isEmpty(), () -> String.valueOf(policyEx.details()));

            // 2. Unmapped offline import surfaces workspace_capture_failed with import IRI and hint
            Path unmappedDir = createSampleProject(temp.resolve("unmapped-import"));
            Files.writeString(unmappedDir.resolve("ontology.ttl"), """
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    <https://example.org/ontology> a owl:Ontology ;
                      owl:imports <https://example.org/missing-dependency> .
                    """);
            HeadlessToolService unmappedSvc = new HeadlessToolService(
                    unmappedDir.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());
            HeadlessExecutionException captureEx = assertThrows(HeadlessExecutionException.class,
                    () -> exec(unmappedSvc, "get_ontology_context", Map.of()));
            assertEquals("workspace_capture_failed", captureEx.code());
            assertTrue(captureEx.getMessage().contains("https://example.org/missing-dependency"),
                    captureEx::getMessage);
            assertTrue(String.valueOf(captureEx.details().get("hint")).contains("catalog-v001.xml"),
                    () -> String.valueOf(captureEx.details()));

            // 3. Datatype outside OWL 2 datatype map (e.g. rdf:JSON) surfaces unsupported_datatype
            Path jsonDtDir = createSampleProject(temp.resolve("json-datatype"));
            Files.writeString(jsonDtDir.resolve("ontology.ttl"), """
                    @prefix : <https://example.org/ontology#> .
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
                    @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                    <https://example.org/ontology> a owl:Ontology .
                    rdf:JSON a rdfs:Datatype .
                    :Payload a owl:Class ;
                      rdfs:subClassOf [ a owl:Restriction ;
                        owl:onProperty :hasJson ;
                        owl:someValuesFrom rdf:JSON ] .
                    :hasJson a owl:DatatypeProperty ;
                      rdfs:domain :Payload ;
                      rdfs:range rdf:JSON .
                    :samplePayload a :Payload ;
                      :hasJson "{\\"k\\":1}"^^rdf:JSON .
                    """);
            HeadlessToolService jsonSvc = new HeadlessToolService(
                    jsonDtDir.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());
            HeadlessExecutionException dtEx = assertThrows(HeadlessExecutionException.class,
                    () -> exec(jsonSvc, "run_reasoner", Map.of()));
            assertEquals("unsupported_datatype", dtEx.code());
            assertTrue(dtEx.getMessage().contains("rdf-syntax-ns#JSON"), dtEx::getMessage);
            assertEquals("unsupported_datatype", dtEx.details().get("error_kind"));
            assertTrue(String.valueOf(dtEx.details().get("unsupported_datatype"))
                    .contains("rdf-syntax-ns#JSON"));

            // Asserted SPARQL still works even when reasoner rejects the datatype
            Map<String, Object> sparql = exec(jsonSvc, "sparql_query", Map.of(
                    "query", "PREFIX : <https://example.org/ontology#> ASK { :Payload a <http://www.w3.org/2002/07/owl#Class> }",
                    "include_inferred", false));
            assertEquals(true, sparql.get("boolean"));
            return null;
        });
    }

    private static <T> T withHome(Path home, ThrowingSupplier<T> body) throws Exception {
        String previous = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            return body.get();
        } finally {
            if (previous == null) {
                System.clearProperty("user.home");
            } else {
                System.setProperty("user.home", previous);
            }
        }
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }
}
