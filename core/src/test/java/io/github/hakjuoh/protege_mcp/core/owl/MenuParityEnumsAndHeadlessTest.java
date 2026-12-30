package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.FunctionalSyntaxDocumentFormat;
import org.semanticweb.owlapi.formats.ManchesterSyntaxDocumentFormat;
import org.semanticweb.owlapi.formats.OBODocumentFormat;
import org.semanticweb.owlapi.formats.OWLXMLDocumentFormat;
import org.semanticweb.owlapi.formats.RDFXMLDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.InferenceType;

import io.github.hakjuoh.protege_mcp.core.headless.HeadlessExecutionException;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class MenuParityEnumsAndHeadlessTest {

    @Test
    void serializationFormatEnumParsesWireNamesAliasesAndExtensions() {
        assertEquals(OntologySerializationFormat.TURTLE,
                OntologySerializationFormat.parse("ttl"));
        assertEquals(OntologySerializationFormat.RDF_XML,
                OntologySerializationFormat.parse("rdfxml"));
        assertEquals(OntologySerializationFormat.OWL_XML,
                OntologySerializationFormat.parse("owx"));
        assertEquals(OntologySerializationFormat.MANCHESTER,
                OntologySerializationFormat.parse("omn"));
        assertEquals(OntologySerializationFormat.FUNCTIONAL,
                OntologySerializationFormat.parse("fss"));
        assertEquals(OntologySerializationFormat.OBO,
                OntologySerializationFormat.parse("obo"));
        assertEquals(OntologySerializationFormat.JSON_LD,
                OntologySerializationFormat.parse("jsonld"));
        assertEquals(OntologySerializationFormat.N_TRIPLES,
                OntologySerializationFormat.parse("nt"));
        assertEquals(OntologySerializationFormat.LATEX,
                OntologySerializationFormat.parse("tex"));
        assertEquals(OntologySerializationFormat.DL_SYNTAX,
                OntologySerializationFormat.parse("dl"));
        assertEquals(OntologySerializationFormat.KRSS2,
                OntologySerializationFormat.parse("krss2"));

        assertTrue(OntologySerializationFormat.TURTLE.createFormat() instanceof TurtleDocumentFormat);
        assertTrue(OntologySerializationFormat.RDF_XML.createFormat() instanceof RDFXMLDocumentFormat);
        assertTrue(OntologySerializationFormat.OWL_XML.createFormat() instanceof OWLXMLDocumentFormat);
        assertTrue(OntologySerializationFormat.MANCHESTER.createFormat() instanceof ManchesterSyntaxDocumentFormat);
        assertTrue(OntologySerializationFormat.FUNCTIONAL.createFormat() instanceof FunctionalSyntaxDocumentFormat);
        assertTrue(OntologySerializationFormat.OBO.createFormat() instanceof OBODocumentFormat);

        assertEquals(OntologySerializationFormat.TURTLE,
                OntologySerializationFormat.fromPathExtension("/tmp/test.ttl"));
        assertEquals(OntologySerializationFormat.JSON_LD,
                OntologySerializationFormat.fromPathExtension("/tmp/test.jsonld"));
        assertEquals(OntologySerializationFormat.N_TRIPLES,
                OntologySerializationFormat.fromPathExtension("/tmp/test.nt"));
        assertEquals(OntologySerializationFormat.LATEX,
                OntologySerializationFormat.fromPathExtension("/tmp/test.tex"));
        assertEquals(OntologySerializationFormat.DL_SYNTAX,
                OntologySerializationFormat.fromPathExtension("/tmp/test.dl"));
        assertEquals(OntologySerializationFormat.KRSS2,
                OntologySerializationFormat.fromPathExtension("/tmp/test.krss2"));
        assertNull(OntologySerializationFormat.fromPathExtension("/tmp/noext"));
        assertThrows(IllegalArgumentException.class,
                () -> OntologySerializationFormat.fromPathExtension("/tmp/bad.parquet"));
        assertThrows(IllegalArgumentException.class,
                () -> OntologySerializationFormat.parse("parquet"));
        assertEquals("my.ontology",
                OntologySerializationFormat.stripKnownExtension("my.ontology.ttl"));
        assertEquals("my.ontology",
                OntologySerializationFormat.stripKnownExtension("my.ontology.jsonld"));
    }

    @Test
    void precomputedInferenceTypeAndWorkspaceScopeValidateStrictly() {
        EnumSet<InferenceType> parsed = PrecomputedInferenceType.parseSet(
                List.of("class_hierarchy", "disjoint_classes"));
        assertEquals(EnumSet.of(InferenceType.CLASS_HIERARCHY, InferenceType.DISJOINT_CLASSES),
                parsed);
        assertEquals(List.of("class_hierarchy", "disjoint_classes"),
                PrecomputedInferenceType.toWireNames(parsed));

        assertThrows(IllegalArgumentException.class,
                () -> PrecomputedInferenceType.parseSet(List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> PrecomputedInferenceType.parse("unknown_type"));

        assertEquals(WorkspaceScope.ACTIVE,
                WorkspaceScope.parse(null, WorkspaceScope.ACTIVE));
        assertEquals(WorkspaceScope.LOADED,
                WorkspaceScope.parse("loaded", WorkspaceScope.ACTIVE));
        assertThrows(IllegalArgumentException.class,
                () -> WorkspaceScope.parse("workspace", WorkspaceScope.ACTIVE));
    }

    @Test
    @SuppressWarnings("unchecked")
    void headlessReasonerStopSelectiveInferencesZeroArgReloadAndLoadedUsage(@TempDir Path temp)
            throws Exception {
        Path home = temp.resolve("home");
        String prevHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Path root = temp.resolve("project");
            Files.createDirectories(root);
            Path ontFile = root.resolve("ontology.ttl");
            Path impFile = root.resolve("imported.ttl");
            Files.writeString(impFile, """
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                    @prefix : <https://example.org/imp#> .
                    <https://example.org/imp> a owl:Ontology .
                    :Animal a owl:Class .
                    """);
            Files.writeString(ontFile, """
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                    @prefix : <https://example.org/ontology#> .
                    <https://example.org/ontology> a owl:Ontology ;
                      owl:imports <https://example.org/imp> .
                    :Dog a owl:Class ;
                      rdfs:subClassOf <https://example.org/imp#Animal> .
                    """);
            Files.writeString(root.resolve("catalog-v001.xml"), """
                    <?xml version="1.0" encoding="UTF-8" standalone="no"?>
                    <catalog prefer="public" xmlns="urn:oasis:names:tc:entity:xmlns:xml:catalog">
                      <uri name="https://example.org/imp" uri="imported.ttl"/>
                    </catalog>
                    """);
            Files.writeString(root.resolve("ro-crate-metadata.json"), """
                    {"@context":"https://w3id.org/ro/crate/1.1/context","@graph":[
                      {"@id":"ro-crate-metadata.json","@type":"CreativeWork","about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.1"}},
                      {"@id":"./","@type":"Dataset","name":"Headless menu parity","description":"Test","datePublished":"2026-12-01","license":{"@id":"https://www.apache.org/licenses/LICENSE-2.0"},"identifier":"menu-parity","conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"},"mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                      {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9","@type":"CreativeWork","name":"Ontology project profile"},
                      {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle","about":{"@id":"https://example.org/ontology"}},
                      {"@id":"https://example.org/ontology","@type":"Dataset","conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                    ]}
                    """);
            Files.writeString(root.resolve("project.yaml"), """
                    plugin_version: '>=0.9.0'
                    project_id: menu-parity
                    root_ontology: https://example.org/ontology
                    project_root: .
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

            HeadlessToolService service = new HeadlessToolService(
                    root.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());

            Map<String, Object> reasoned = exec(service, "run_reasoner", Map.of(
                    "inference_types", List.of("class_hierarchy"),
                    "save_preferences", true));
            assertEquals(true, reasoned.get("started"));
            assertEquals(true, reasoned.get("preferences_saved"));
            assertEquals(List.of("class_hierarchy"), reasoned.get("inference_types"));

            Map<String, Object> stopped = exec(service, "run_reasoner", Map.of(
                    "action", "stop"));
            assertEquals(true, stopped.get("stopped"));
            assertEquals("REASONER_NOT_INITIALIZED", stopped.get("status"));

            HeadlessExecutionException afterStop = assertThrows(HeadlessExecutionException.class,
                    () -> exec(service, "sparql_query", Map.of(
                            "query", "SELECT ?s WHERE { ?s a <http://www.w3.org/2002/07/owl#Class> }",
                            "include_inferred", true)));
            assertEquals("reasoner_not_classified", afterStop.code());

            Map<String, Object> usage = exec(service, "get_axioms_for_entity", Map.of(
                    "entity", "https://example.org/imp#Animal",
                    "scope", "loaded",
                    "include_ontology_source", true));
            assertEquals("loaded", usage.get("scope"));
            Map<String, Object> byOnt = (Map<String, Object>) usage.get("by_ontology");
            assertTrue(byOnt.containsKey("https://example.org/ontology"));
            assertTrue(byOnt.containsKey("https://example.org/imp"));
            List<Map<String, Object>> items =
                    (List<Map<String, Object>>) ((Map<String, Object>) usage.get("axioms")).get("items");
            assertTrue(items.stream().allMatch(row -> row.containsKey("ontology")));

            Files.writeString(ontFile, Files.readString(ontFile) + "\n:Cat a owl:Class .\n");
            Map<String, Object> reloaded = exec(service, "load_ontology", Map.of(
                    "reload", true));
            assertEquals(true, reloaded.get("reloaded"));
            Map<String, Object> cat = exec(service, "get_entity", Map.of("entity", "Cat"));
            assertEquals(1, cat.get("count"));

            Files.writeString(ontFile, Files.readString(ontFile) + """
                    :B a owl:Class .
                    [ a owl:Class ; owl:intersectionOf ( :Dog :Cat ) ] rdfs:subClassOf :B .
                    """);
            exec(service, "load_ontology", Map.of("reload", true));
            Map<String, Object> defaultSummary = exec(service, "summarize_ontology", Map.of());
            assertEquals(1, defaultSummary.get("general_class_axioms_count"));
            assertFalse(defaultSummary.containsKey("general_class_axioms"));

            Map<String, Object> gciSummary = exec(service, "summarize_ontology", Map.of(
                    "include_general_class_axioms", true));
            assertEquals(1, gciSummary.get("general_class_axioms_count"));
            List<Map<String, Object>> gcis =
                    (List<Map<String, Object>>) gciSummary.get("general_class_axioms");
            assertEquals(1, gcis.size());
            assertEquals("SubClassOf", gcis.get(0).get("axiom_type"));
            assertEquals("https://example.org/ontology", gcis.get(0).get("ontology"));

            Map<String, Object> cappedSummary = exec(service, "summarize_ontology", Map.of(
                    "include_general_class_axioms", true,
                    "limit", 0));
            assertEquals(List.of(), cappedSummary.get("general_class_axioms"));
            assertEquals(1, cappedSummary.get("general_class_axioms_truncated"));
        } finally {
            if (prevHome == null) {
                System.clearProperty("user.home");
            } else {
                System.setProperty("user.home", prevHome);
            }
        }
    }

    private static Map<String, Object> exec(
            HeadlessToolService service, String tool, Map<String, Object> args)
            throws Exception {
        return service.execute(
                tool, args, HeadlessToolService.DEFAULT_CAPABILITIES,
                4096, 65536);
    }

    @Test
    void slice4RefactorOperationsRequireEntitiesWhenAppropriate() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLOntology ont = om.createOntology(IRI.create("https://example.org/slice4"));
        var df = om.getOWLDataFactory();
        for (var op : List.of(
                OntologyRefactorService.AxiomRefactorOperation.CONVERT_TO_PRIMITIVE,
                OntologyRefactorService.AxiomRefactorOperation.CONVERT_TO_DEFINED,
                OntologyRefactorService.AxiomRefactorOperation.ADD_COVERING_AXIOM)) {
            assertThrows(IllegalArgumentException.class, () ->
                    OntologyRefactorService.planAxiomRefactoring(
                            op, df, ont, Set.of(ont), Set.of(ont), Set.of()));
        }
    }
}
