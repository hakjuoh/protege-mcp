package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddAxiom;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolService;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.template.OttrTemplateParser;
import io.github.hakjuoh.protege_mcp.template.RobotTemplateParser;
import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateDocument;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class TemplateConformanceTest {

    private static final String ONTOLOGY = "http://example.org/conformance";
    private static final String EX = "http://example.org/";
    private static final String SKOS_DEF = "http://www.w3.org/2004/02/skos/core#definition";
    private static final String SKOS_ALT = "http://www.w3.org/2004/02/skos/core#altLabel";

    @Test
    void robotTermsFixtureCompilesToExactExpectedOwlAxioms(@TempDir Path project) throws Exception {
        Path fixture = copyFixture("robot_terms.tsv", project);
        byte[] bytes = Files.readAllBytes(fixture);
        TemplateDocument doc = RobotTemplateParser.parse(bytes, fixture.toString());
        TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, Map.of());
        assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

        Set<OWLAxiom> actual = applyOperations(compiled.operations());
        OWLDataFactory df = OWLManager.getOWLDataFactory();
        OWLClass t1 = df.getOWLClass(IRI.create(EX + "T1"));
        OWLClass t2 = df.getOWLClass(IRI.create(EX + "T2"));
        var defProp = df.getOWLAnnotationProperty(IRI.create(SKOS_DEF));
        var altProp = df.getOWLAnnotationProperty(IRI.create(SKOS_ALT));
        Set<OWLAxiom> expected = Set.of(
                df.getOWLDeclarationAxiom(t1),
                df.getOWLDeclarationAxiom(t2),
                df.getOWLDeclarationAxiom(defProp),
                df.getOWLDeclarationAxiom(altProp),
                df.getOWLSubClassOfAxiom(t1, df.getOWLThing()),
                df.getOWLSubClassOfAxiom(t2, t1),
                df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), t1.getIRI(), df.getOWLLiteral("Term One", "")),
                df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), t2.getIRI(), df.getOWLLiteral("Term Two", "")),
                df.getOWLAnnotationAssertionAxiom(defProp, t1.getIRI(), df.getOWLLiteral("First term definition", "")),
                df.getOWLAnnotationAssertionAxiom(defProp, t2.getIRI(), df.getOWLLiteral("Second term definition", "")),
                df.getOWLAnnotationAssertionAxiom(altProp, t1.getIRI(), df.getOWLLiteral("T 1", "")),
                df.getOWLAnnotationAssertionAxiom(altProp, t1.getIRI(), df.getOWLLiteral("Term 1", "")),
                df.getOWLAnnotationAssertionAxiom(altProp, t2.getIRI(), df.getOWLLiteral("T 2", ""))
        );
        assertEquals(expected, actual);
        assertCrossSurfaceDeterminism(project, "robot_terms.tsv", compiled);
    }

    @Test
    void robotPropertiesFixtureCompilesToExactExpectedOwlAxioms(@TempDir Path project) throws Exception {
        Path fixture = copyFixture("robot_properties.csv", project);
        byte[] bytes = Files.readAllBytes(fixture);
        TemplateDocument doc = RobotTemplateParser.parse(bytes, fixture.toString());
        TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, Map.of());
        assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

        Set<OWLAxiom> actual = applyOperations(compiled.operations());
        OWLDataFactory df = OWLManager.getOWLDataFactory();
        OWLObjectProperty p1 = df.getOWLObjectProperty(IRI.create(EX + "prop1"));
        OWLObjectProperty p2 = df.getOWLObjectProperty(IRI.create(EX + "prop2"));
        var defProp = df.getOWLAnnotationProperty(IRI.create(SKOS_DEF));
        Set<OWLAxiom> expected = Set.of(
                df.getOWLDeclarationAxiom(p1),
                df.getOWLDeclarationAxiom(p2),
                df.getOWLDeclarationAxiom(defProp),
                df.getOWLSubObjectPropertyOfAxiom(p1, df.getOWLTopObjectProperty()),
                df.getOWLSubObjectPropertyOfAxiom(p2, p1),
                df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), p1.getIRI(), df.getOWLLiteral("Property One", "")),
                df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), p2.getIRI(), df.getOWLLiteral("Property Two", "")),
                df.getOWLAnnotationAssertionAxiom(defProp, p1.getIRI(), df.getOWLLiteral("First property", "")),
                df.getOWLAnnotationAssertionAxiom(defProp, p2.getIRI(), df.getOWLLiteral("Second property", ""))
        );
        assertEquals(expected, actual);
        assertCrossSurfaceDeterminism(project, "robot_properties.csv", compiled);
    }

    @Test
    void ottrTermsFixtureCompilesToExactExpectedOwlAxioms(@TempDir Path project) throws Exception {
        Path fixture = copyFixture("ottr_terms.stottr", project);
        byte[] bytes = Files.readAllBytes(fixture);
        TemplateDocument doc = OttrTemplateParser.parse(bytes, fixture.toString());
        TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, Map.of());
        assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

        Set<OWLAxiom> actual = applyOperations(compiled.operations());
        OWLDataFactory df = OWLManager.getOWLDataFactory();
        OWLClass t1 = df.getOWLClass(IRI.create(EX + "T1"));
        OWLClass t2 = df.getOWLClass(IRI.create(EX + "T2"));
        Set<OWLAxiom> expected = Set.of(
                df.getOWLDeclarationAxiom(t1),
                df.getOWLDeclarationAxiom(t2),
                df.getOWLSubClassOfAxiom(t1, df.getOWLThing()),
                df.getOWLSubClassOfAxiom(t2, t1),
                df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), t1.getIRI(), df.getOWLLiteral("Term One", "")),
                df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), t2.getIRI(), df.getOWLLiteral("Term Two", ""))
        );
        assertEquals(expected, actual);
        assertCrossSurfaceDeterminism(project, "ottr_terms.stottr", compiled);
    }

    private static Path copyFixture(String name, Path project) throws Exception {
        Path source = Path.of("..", "conformance", "fixtures", "templates", name);
        if (!Files.exists(source)) {
            source = Path.of("conformance", "fixtures", "templates", name);
        }
        Path dest = project.resolve(name);
        Files.copy(source, dest);
        return dest;
    }

    private static Set<OWLAxiom> applyOperations(List<Map<String, Object>> operations) throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLModelManager mm = FakeModelManager.withNoReasonerSelected(ontology);
        ChangePlanner.Plan plan = ChangePlanner.plan(mm, operations, false);
        assertTrue(plan.committable(), () -> String.valueOf(plan.errors()));
        for (var change : plan.changes()) {
            manager.applyChange(new AddAxiom(ontology, change.axiom()));
        }
        return new LinkedHashSet<>(ontology.getAxioms());
    }

    private static void assertCrossSurfaceDeterminism(Path project, String fileName,
            TemplateCompiler.Result direct) throws Exception {
        Path policyPath = project.resolve(".protege-mcp/project.yaml");
        Files.writeString(project.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n<" + ONTOLOGY + "> a owl:Ontology .\n");
        ProjectPolicyFixtures.writePolicy(policyPath,
                ProjectPolicyFixtures.minimalPolicy("conf", ONTOLOGY)
                        + "validation:\n  required_stages: [structural]\n  fail_on: error\n");

        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ontology));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        ToolRegistry registry = new ToolRegistry();
        TemplateTools.register(registry, ctx);

        CallToolResult liveInspectRes = registry.build().stream()
                .filter(s -> "inspect_ontology_template".equals(s.tool().name()))
                .findFirst().orElseThrow()
                .callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest("inspect_ontology_template", Map.of("source", fileName)));
        assertTrue(!Boolean.TRUE.equals(liveInspectRes.isError()),
                () -> String.valueOf(liveInspectRes.structuredContent()));
        @SuppressWarnings("unchecked")
        Map<String, Object> liveInspect = (Map<String, Object>) liveInspectRes.structuredContent();

        CallToolResult livePreviewRes = registry.build().stream()
                .filter(s -> "preview_ontology_template".equals(s.tool().name()))
                .findFirst().orElseThrow()
                .callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest("preview_ontology_template", Map.of("source", fileName)));
        assertTrue(!Boolean.TRUE.equals(livePreviewRes.isError()),
                () -> String.valueOf(livePreviewRes.structuredContent()));
        @SuppressWarnings("unchecked")
        Map<String, Object> livePreview = (Map<String, Object>) livePreviewRes.structuredContent();

        HeadlessToolService headless = new HeadlessToolService(
                policyPath, new StructuralReasonerFactory(), Clock.systemUTC());
        Map<String, Object> headlessInspect = headless.execute("inspect_ontology_template",
                Map.of("source", fileName), HeadlessToolService.DEFAULT_CAPABILITIES, 1_000_000, 1_000_000);
        Map<String, Object> headlessPreview = headless.execute("preview_ontology_template",
                Map.of("source", fileName), HeadlessToolService.DEFAULT_CAPABILITIES, 1_000_000, 1_000_000);

        String expectedCodecId = direct.profile().id().startsWith("robot") ? "robot" : "ottr";
        assertEquals(direct.templateDigest(), liveInspect.get("template_digest"));
        assertEquals(direct.templateDigest(), headlessInspect.get("template_digest"));
        assertEquals(expectedCodecId, liveInspect.get("format"));
        assertEquals(expectedCodecId, headlessInspect.get("format"));
        assertEquals(liveInspect.get("axiom_count"), headlessInspect.get("axiom_count"));
        assertEquals(liveInspect.get("axiom_type_counts"), headlessInspect.get("axiom_type_counts"));
        assertEquals(direct.templateDigest(), livePreview.get("template_digest"));
        assertEquals(direct.templateDigest(), headlessPreview.get("template_digest"));
        assertEquals(expectedCodecId, livePreview.get("format"));
        assertEquals(expectedCodecId, headlessPreview.get("format"));
        assertEquals(direct.operations().size(), ((List<?>) livePreview.get("operations")).size());
        assertEquals(direct.operations().size(), ((List<?>) headlessPreview.get("operations")).size());
        assertEquals(Boolean.TRUE, livePreview.get("committable"));
        assertEquals(Boolean.TRUE, headlessPreview.get("committable"));
    }
}
