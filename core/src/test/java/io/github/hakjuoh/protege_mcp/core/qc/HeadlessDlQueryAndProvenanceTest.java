package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class HeadlessDlQueryAndProvenanceTest {

    private static final String NS = "https://example.org/pizza#";

    @Test
    @SuppressWarnings("unchecked")
    void validationAssetLoaderPreservesProvenanceAndBackwardsCompatibility(@TempDir Path temp)
            throws Exception {
        Path rqDir = temp.resolve("cqs");
        Files.createDirectories(rqDir);
        Files.writeString(rqDir.resolve("dl-cq.rq"), """
                # id: CQ-DL-1
                # text: Which items are mozzarella pizzas?
                # query_lang: dl
                # expected: count >= 2
                # include_inferred: true
                # source_doc: docs/pizza-spec.md#sec-3
                # stakeholder: Culinary Team
                # related_entities: Pizza, MargheritaPizza, hasTopping

                Pizza and hasTopping some Mozzarella
                """);
        Files.writeString(rqDir.resolve("legacy-cq.rq"), """
                # id: CQ-LEGACY
                # expected: nonEmpty

                SELECT ?c WHERE { ?c a <http://www.w3.org/2002/07/owl#Class> }
                """);

        OWLOntology ont = pizzaOntology(false);
        List<CompetencyQuestionService.Question> loaded = ValidationAssetLoader.loadQuestions(
                ValidationAssetLoader.ROBOT, List.of(rqDir), ont);
        assertEquals(2, loaded.size());

        CompetencyQuestionService.Question dl = loaded.stream()
                .filter(q -> "CQ-DL-1".equals(q.id())).findFirst().orElseThrow();
        assertEquals("dl", dl.queryLang());
        assertTrue(dl.isDl());
        assertEquals("docs/pizza-spec.md#sec-3", dl.sourceDoc());
        assertEquals("Culinary Team", dl.stakeholder());
        assertEquals(List.of("Pizza", "MargheritaPizza", "hasTopping"), dl.relatedEntities());

        CompetencyQuestionService.Question legacy = loaded.stream()
                .filter(q -> "CQ-LEGACY".equals(q.id())).findFirst().orElseThrow();
        assertEquals("sparql", legacy.queryLang());
        assertFalse(legacy.isDl());
        assertNull(legacy.sourceDoc());
        assertNull(legacy.stakeholder());
        assertTrue(legacy.relatedEntities().isEmpty());

        // Unsupported query language still fails closed.
        Files.writeString(rqDir.resolve("bad-lang.rq"), """
                # id: BAD
                # query_lang: cypher

                MATCH (n) RETURN n
                """);
        assertThrows(ValidationAssetLoader.AssetException.class, () ->
                ValidationAssetLoader.loadQuestions(
                        ValidationAssetLoader.ROBOT, List.of(rqDir), ont));

        // Sidecar manifest JSON provenance round-trip too.
        Path manifest = temp.resolve("pizza-cqs.json");
        Files.writeString(manifest, """
                {
                  "version": 1,
                  "questions": [
                    {
                      "id": "CQ-MANIFEST-DL",
                      "text": "Are Carnivore and Herbivore disjoint?",
                      "query_lang": "dl",
                      "query": "Carnivore and Herbivore",
                      "include_inferred": true,
                      "expected": {"kind": "empty"},
                      "source_doc": "requirements/v2.pdf",
                      "stakeholder": "Domain Ontology WG",
                      "related_entities": ["https://example.org/pizza#Carnivore", "https://example.org/pizza#Herbivore"]
                    }
                  ]
                }
                """);
        List<CompetencyQuestionService.Question> fromManifest = ValidationAssetLoader.loadQuestions(
                ValidationAssetLoader.MANIFEST, List.of(manifest), ont);
        assertEquals(1, fromManifest.size());
        assertEquals("requirements/v2.pdf", fromManifest.get(0).sourceDoc());
        assertEquals("Domain Ontology WG", fromManifest.get(0).stakeholder());
        assertEquals(2, fromManifest.get(0).relatedEntities().size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void dlCompetencyQuestionsExecuteWithHermitAndFailClosedWithoutCompatibleReasoner()
            throws Exception {
        OWLOntology ont = pizzaOntology(false);
        QuerySnapshot bare = QuerySnapshot.capture(ont, Set.of(ont), Map.of());

        var dlCount = new CompetencyQuestionService.Question(
                "CQ-DL-1", "Mojito/Mozzarella pizzas",
                new CompetencyQuestionService.Expectation(
                        CompetencyQuestionService.ExpectationKind.COUNT, ">=", 2, List.of()),
                "robot-sparql-dir", "Pizza and hasTopping some Mozzarella", true,
                "dl", "spec.md", "Chef", List.of("Pizza", "Mozzarella"));

        var dlDisjoint = new CompetencyQuestionService.Question(
                "CQ-DL-DISJOINT", "No entity is both Carnivore and Herbivore",
                new CompetencyQuestionService.Expectation(
                        CompetencyQuestionService.ExpectationKind.EMPTY, null, null, List.of()),
                "sidecar-manifest", "Carnivore and Herbivore", true,
                "dl", null, null, List.of());

        var dlSyntaxErr = new CompetencyQuestionService.Question(
                "CQ-DL-BAD", "Broken Manchester expr",
                new CompetencyQuestionService.Expectation(
                        CompetencyQuestionService.ExpectationKind.NON_EMPTY, null, null, List.of()),
                "sidecar-manifest", "Pizza and ???", true,
                "dl", null, null, List.of());

        // Without any reasoner selected -> fail closed (error present, pass=false, errors > 0).
        Map<String, Object> noReasonerRun = CompetencyQuestionService.run(
                bare, List.of(dlCount), 100, 10_000, CompetencyQuestionService.FAIL_ON_ANY);
        assertEquals(1, noReasonerRun.get("failed"));
        assertEquals("fail", noReasonerRun.get("gate"));
        assertEquals(1, CompetencyQuestionService.countErrors(noReasonerRun.get("questions")));

        // With StructuralReasonerFactory (not a DL reasoner) -> fail closed explicitly.
        QuerySnapshot structuralSnap = bare.withDlReasonerFactory(
                new StructuralReasonerFactory(), "Structural Reasoner");
        assertFalse(structuralSnap.dlAvailable());
        Map<String, Object> structuralRun = CompetencyQuestionService.run(
                structuralSnap, List.of(dlCount), 100, 10_000, CompetencyQuestionService.FAIL_ON_ANY);
        assertEquals(1, structuralRun.get("failed"));
        assertEquals(1, CompetencyQuestionService.countErrors(structuralRun.get("questions")));

        // With HermiT -> passes BOTH TBox+ABox existential DL query AND disjoint EMPTY check.
        QuerySnapshot hermitSnap = bare.withDlReasonerFactory(new ReasonerFactory(), "HermiT");
        assertTrue(hermitSnap.dlAvailable());
        Map<String, Object> hermitRun = CompetencyQuestionService.run(
                hermitSnap, List.of(dlCount, dlDisjoint), 100, 10_000,
                CompetencyQuestionService.FAIL_ON_ANY);
        assertEquals(2, hermitRun.get("passed"));
        assertEquals(0, hermitRun.get("failed"));
        assertEquals("pass", hermitRun.get("gate"));

        List<Map<String, Object>> rows = (List<Map<String, Object>>) hermitRun.get("questions");
        assertEquals("dl", rows.get(0).get("query_lang"));
        assertEquals("spec.md", rows.get(0).get("source_doc"));
        assertEquals("Chef", rows.get(0).get("stakeholder"));
        assertEquals(List.of("Pizza", "Mozzarella"), rows.get(0).get("related_entities"));
        assertFalse(rows.get(1).containsKey("source_doc"));

        // Broken DL expression fails its individual question cleanly without crashing the suite.
        Map<String, Object> badRun = CompetencyQuestionService.run(
                hermitSnap, List.of(dlSyntaxErr), 100, 10_000,
                CompetencyQuestionService.FAIL_ON_ANY);
        assertEquals(1, badRun.get("failed"));
        assertEquals(1, CompetencyQuestionService.countErrors(badRun.get("questions")));

        // Inconsistent ontology refuses DL execution soundly.
        OWLOntology inconsistent = pizzaOntology(true);
        QuerySnapshot brokenOnt = QuerySnapshot.capture(inconsistent, Set.of(inconsistent), Map.of())
                .withDlReasonerFactory(new ReasonerFactory(), "HermiT");
        Map<String, Object> inconsRun = CompetencyQuestionService.run(
                brokenOnt, List.of(dlCount), 100, 10_000,
                CompetencyQuestionService.FAIL_ON_ANY);
        assertEquals(1, inconsRun.get("failed"));
        assertEquals(1, CompetencyQuestionService.countErrors(inconsRun.get("questions")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void headlessProjectQcExecutesDlCompetencyQuestionsEndToEnd(@TempDir Path temp)
            throws Exception {
        String prevHome = System.getProperty("user.home");
        System.setProperty("user.home", temp.resolve("home").toString());
        try {
            Path project = temp.resolve("project");
            Files.createDirectories(project.resolve("cqs"));
            Files.writeString(project.resolve("ontology.ttl"), """
                    @prefix : <https://example.org/pizza#> .
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .

                    <https://example.org/pizza> a owl:Ontology .
                    :Pizza a owl:Class .
                    :Topping a owl:Class .
                    :Mozzarella a owl:Class ; rdfs:subClassOf :Topping .
                    :hasTopping a owl:ObjectProperty .
                    :MargheritaPizza a owl:Class ;
                      rdfs:subClassOf :Pizza ,
                        [ a owl:Restriction ; owl:onProperty :hasTopping ; owl:someValuesFrom :Mozzarella ] .
                    :pie1 a :MargheritaPizza .
                    """);
            Files.writeString(project.resolve("cqs/dl-check.rq"), """
                    # id: CQ-DL-HEADLESS
                    # text: Finds MargheritaPizza + pie1 via Manchester DL expression
                    # query_lang: dl
                    # expected: count >= 2
                    # source_doc: ADR-0010
                    # stakeholder: QA Lead
                    # related_entities: Pizza, Mozzarella

                    Pizza and hasTopping some Mozzarella
                    """);
            Files.writeString(project.resolve("ro-crate-metadata.json"), """
                    {"@context":"https://w3id.org/ro/crate/1.1/context","@graph":[
                      {"@id":"ro-crate-metadata.json","@type":"CreativeWork","about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.1"}},
                      {"@id":"./","@type":"Dataset","name":"DL CQ test","description":"DL CQ project fixture.","datePublished":"2026-12-01","license":{"@id":"https://www.apache.org/licenses/LICENSE-2.0"},"identifier":"dl-cq-test","conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/project-v1/"},"mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                      {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/project-v1/","@type":"CreativeWork","name":"Ontology project profile"},
                      {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle","about":{"@id":"https://example.org/pizza"}},
                      {"@id":"https://example.org/pizza","@type":"Dataset","conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                    ]}
                    """);
            Path policy = project.resolve("project.yaml");
            Files.writeString(policy, """
                    plugin_version: '>=0.9.0'
                    project_id: dl-cq-test
                    root_ontology: https://example.org/pizza
                    project_root: .
                    interoperability:
                      profile: https://hakjuoh.github.io/protege-mcp/profiles/project-v1/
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
                    validation:
                      required_stages: [cqs]
                      competency_questions:
                        convention: robot-sparql-dir
                        path: cqs
                    """);

            HeadlessToolService hermitService = new HeadlessToolService(
                    policy, new ReasonerFactory(), Clock.systemUTC());
            Map<String, Object> ok = hermitService.execute("run_project_qc", Map.of(),
                    HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL, 65536, 1048576);
            assertEquals("pass", ok.get("gate"), ok::toString);

            // Running headless QC with StructuralReasonerFactory must fail closed on query_lang="dl".
            HeadlessToolService structuralService = new HeadlessToolService(
                    policy, new StructuralReasonerFactory(), Clock.systemUTC());
            Map<String, Object> refused = structuralService.execute("run_project_qc", Map.of(),
                    HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL, 65536, 1048576);
            assertEquals("error", refused.get("gate"), refused::toString);
        } finally {
            if (prevHome == null) {
                System.clearProperty("user.home");
            } else {
                System.setProperty("user.home", prevHome);
            }
        }
    }

    @Test
    void dlCompetencyQuestionsBindPolicyPrefixesAndOntologyPrefixes(@TempDir Path temp)
            throws Exception {
        String prevHome = System.getProperty("user.home");
        System.setProperty("user.home", temp.resolve("home").toString());
        try {
            Path project = temp.resolve("policy-prefix-project");
            Files.createDirectories(project.resolve("cqs"));
            // Notice the ontology uses a distinct prefix `ex:` locally while project.yaml defines `pz:`
            // and `ont:` prefixes used inside the DL Manchester expression.
            Files.writeString(project.resolve("ontology.ttl"), """
                    @prefix ex: <https://example.org/pizza#> .
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                    <https://example.org/pizza> a owl:Ontology .
                    ex:Pizza a owl:Class .
                    ex:Topping a owl:Class .
                    ex:Mozzarella a owl:Class ; rdfs:subClassOf ex:Topping .
                    ex:hasTopping a owl:ObjectProperty .
                    ex:MargheritaPizza a owl:Class ;
                      rdfs:subClassOf ex:Pizza ,
                        [ a owl:Restriction ; owl:onProperty ex:hasTopping ; owl:someValuesFrom ex:Mozzarella ] .
                    """);
            Files.writeString(project.resolve("cqs/pz-dl.rq"), """
                    # id: CQ-DL-PREFIX
                    # query_lang: dl
                    # expected: count >= 1
                    # include_inferred: true

                    pz:Pizza and pz:hasTopping some pz:Mozzarella
                    """);
            Files.writeString(project.resolve("ro-crate-metadata.json"), """
                    {"@context":"https://w3id.org/ro/crate/1.1/context","@graph":[
                      {"@id":"ro-crate-metadata.json","@type":"CreativeWork","about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.1"}},
                      {"@id":"./","@type":"Dataset","name":"Pizza DL prefix","description":"DL prefix test.","datePublished":"2026-12-08","license":{"@id":"https://www.apache.org/licenses/LICENSE-2.0"},"identifier":"pizza-dl-prefix","conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/project-v1/"},"mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                      {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/project-v1/","@type":"CreativeWork","name":"Ontology project profile"},
                      {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle","about":{"@id":"https://example.org/pizza"}},
                      {"@id":"https://example.org/pizza","@type":"Dataset","conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                    ]}
                    """);
            Path policy = project.resolve("project.yaml");
            Files.writeString(policy, """
                    plugin_version: '>=0.9.0'
                    project_id: pizza-dl-prefix
                    root_ontology: https://example.org/pizza
                    project_root: .
                    prefixes:
                      pz: https://example.org/pizza#
                    interoperability:
                      profile: https://hakjuoh.github.io/protege-mcp/profiles/project-v1/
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
                    validation:
                      required_stages: [cqs]
                      competency_questions:
                        convention: robot-sparql-dir
                        path: cqs
                    """);

            HeadlessToolService service = new HeadlessToolService(
                    policy, new ReasonerFactory(), Clock.systemUTC());
            Map<String, Object> result = service.execute("run_project_qc", Map.of(),
                    HeadlessToolService.DEFAULT_CAPABILITIES, ToolProfile.FULL, 65536, 1048576);
            assertEquals("pass", result.get("gate"), result::toString);
        } finally {
            if (prevHome == null) {
                System.clearProperty("user.home");
            } else {
                System.setProperty("user.home", prevHome);
            }
        }
    }

    private static OWLOntology pizzaOntology(boolean makeInconsistent) throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/pizza"));

        OWLClass pizza = df.getOWLClass(IRI.create(NS + "Pizza"));
        OWLClass topping = df.getOWLClass(IRI.create(NS + "Topping"));
        OWLClass mozz = df.getOWLClass(IRI.create(NS + "Mozzarella"));
        OWLClass margherita = df.getOWLClass(IRI.create(NS + "MargheritaPizza"));
        OWLClass carnivore = df.getOWLClass(IRI.create(NS + "Carnivore"));
        OWLClass herbivore = df.getOWLClass(IRI.create(NS + "Herbivore"));
        OWLObjectProperty hasTopping = df.getOWLObjectProperty(IRI.create(NS + "hasTopping"));
        OWLNamedIndividual pie1 = df.getOWLNamedIndividual(IRI.create(NS + "pie1"));

        for (OWLClass c : new OWLClass[] { pizza, topping, mozz, margherita, carnivore, herbivore }) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasTopping));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(pie1));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(mozz, topping));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(margherita, pizza));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(margherita,
                df.getOWLObjectSomeValuesFrom(hasTopping, mozz)));
        mgr.addAxiom(ont, df.getOWLClassAssertionAxiom(margherita, pie1));
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(carnivore, herbivore));
        if (makeInconsistent) {
            OWLNamedIndividual bad = df.getOWLNamedIndividual(IRI.create(NS + "bad"));
            mgr.addAxiom(ont, df.getOWLClassAssertionAxiom(carnivore, bad));
            mgr.addAxiom(ont, df.getOWLClassAssertionAxiom(herbivore, bad));
        }
        return ont;
    }
}
