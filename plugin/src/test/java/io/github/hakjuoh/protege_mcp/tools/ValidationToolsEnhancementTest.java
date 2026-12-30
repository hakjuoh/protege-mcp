package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class ValidationToolsEnhancementTest {

    private static final String ONT = "https://example.org/val-enh";
    private static final String IMP = "https://example.org/val-imp";

    @Test
    @SuppressWarnings("unchecked")
    void checkProfileReportsBoundedProfileViolationsAndScopeOwnership() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLOntology imported = manager.createOntology(IRI.create(IMP));
        OWLClass impA = df.getOWLClass(IRI.create(IMP + "#ImpA"));
        OWLClass impB = df.getOWLClass(IRI.create(IMP + "#ImpB"));
        manager.addAxiom(imported, df.getOWLDeclarationAxiom(impA));
        manager.addAxiom(imported, df.getOWLDeclarationAxiom(impB));
        manager.addAxiom(imported, df.getOWLDisjointClassesAxiom(impA, impB));
        // ObjectUnionOf violates OWL 2 EL inside the imported ontology
        OWLClass impUnion = df.getOWLClass(IRI.create(IMP + "#ImpUnion"));
        manager.addAxiom(imported, df.getOWLDeclarationAxiom(impUnion));
        manager.addAxiom(imported, df.getOWLSubClassOfAxiom(
                impUnion, df.getOWLObjectUnionOf(impA, impB)));

        OWLOntology active = manager.createOntology(IRI.create(ONT));
        manager.applyChange(new AddImport(active, df.getOWLImportsDeclaration(IRI.create(IMP))));
        OWLClass localA = df.getOWLClass(IRI.create(ONT + "#LocalA"));
        OWLClass localB = df.getOWLClass(IRI.create(ONT + "#LocalB"));
        var skosDef = df.getOWLAnnotationProperty(IRI.create(ValidationTools.SKOS_DEFINITION));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(localA));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(localB));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), localA.getIRI(), df.getOWLLiteral("Local A")));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                skosDef, localA.getIRI(), df.getOWLLiteral("Definition A")));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), localB.getIRI(), df.getOWLLiteral("Local B")));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                skosDef, localB.getIRI(), df.getOWLLiteral("Definition B")));
        // Owned EL violation: ObjectUnionOf in active
        OWLClass localUnion = df.getOWLClass(IRI.create(ONT + "#LocalUnion"));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(localUnion));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), localUnion.getIRI(), df.getOWLLiteral("Local Union")));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                skosDef, localUnion.getIRI(), df.getOWLLiteral("Union definition")));
        manager.addAxiom(active, df.getOWLSubClassOfAxiom(
                localUnion, df.getOWLObjectUnionOf(localA, localB)));

        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(active));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));

        CallToolResult activeOnly = call(ctx, Map.of(
                "check_profile", true,
                "owl_profile", "EL",
                "limit", 1));
        assertFalse(Boolean.TRUE.equals(activeOnly.isError()));
        Map<String, Object> body = structured(activeOnly);
        Map<String, Object> profile = (Map<String, Object>) body.get("profile");
        assertNotNull(profile);
        assertEquals("EL", profile.get("profile"));
        assertEquals(false, profile.get("in_profile"));
        assertEquals(false, profile.get("owned_in_profile"));
        assertTrue(((Number) profile.get("violations")).intValue() >= 1);
        assertTrue(((Number) profile.get("imported_violations")).intValue() >= 1);
        assertTrue(((List<?>) profile.get("examples")).size() <= 1);
        assertFalse(body.containsKey("batch_remediation_hint"),
                "below threshold findings must not emit batch_remediation_hint");

        Map<String, Object> nextStep = (Map<String, Object>) body.get("recommended_next_step");
        assertNotNull(nextStep);
        assertEquals("run_project_qc", nextStep.get("tool"));
        assertEquals(false, nextStep.get("policy_present"));

        CallToolResult closureScope = call(ctx, Map.of(
                "include_imports", true,
                "check_profile", true,
                "owl_profile", "EL"));
        Map<String, Object> closureProfile =
                (Map<String, Object>) structured(closureScope).get("profile");
        assertEquals(0, ((Number) closureProfile.get("imported_violations")).intValue(),
                "include_imports=true treats closure axioms as owned");
        assertTrue(((Number) closureProfile.get("violations")).intValue()
                > ((Number) profile.get("violations")).intValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void policyProfileDefaultAndRecommendedNextStepAndBatchHintWork(@TempDir Path temp)
            throws Exception {
        String prevHome = System.getProperty("user.home");
        Path fakeHome = Files.createDirectories(temp.toRealPath().resolve("home"));
        System.setProperty("user.home", fakeHome.toString());
        try {
            Path project = Files.createDirectories(temp.toRealPath().resolve("project"));
            ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"),
                    ProjectPolicyFixtures.minimalPolicy("val-enh", ONT)
                            + "validation:\n  required_stages: [structural]\n"
                            + "reasoning:\n  owl_profile: EL\n");
            Path ontFile = project.resolve("ont.ttl");
            Files.writeString(ontFile, "<" + ONT + "> a <http://www.w3.org/2002/07/owl#Ontology> .\n");

            OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
            OWLDataFactory df = manager.getOWLDataFactory();
            OWLOntology ont = manager.createOntology(IRI.create(ONT));
            manager.setOntologyDocumentIRI(ont, IRI.create(ontFile.toUri()));
            for (int i = 1; i <= 4; i++) {
                OWLClass cls = df.getOWLClass(IRI.create(ONT + "#NoLabel" + i));
                manager.addAxiom(ont, df.getOWLDeclarationAxiom(cls));
            }
            OWLClass a = df.getOWLClass(IRI.create(ONT + "#NoLabel1"));
            OWLClass b = df.getOWLClass(IRI.create(ONT + "#NoLabel2"));
            OWLClass c = df.getOWLClass(IRI.create(ONT + "#NoLabel3"));
            manager.addAxiom(ont, df.getOWLSubClassOfAxiom(c, df.getOWLObjectUnionOf(a, b)));

            OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ont));
            ToolContext ctx = new ToolContext(access, new McpServerController(access));

            CallToolResult res = call(ctx, Map.of("check_profile", true));
            assertFalse(Boolean.TRUE.equals(res.isError()));
            Map<String, Object> body = structured(res);
            Map<String, Object> profile = (Map<String, Object>) body.get("profile");
            assertEquals("EL", profile.get("profile"),
                    "owl_profile should default to active project policy reasoning.owl_profile");
            assertEquals(false, profile.get("owned_in_profile"));

            Map<String, Object> nextStep = (Map<String, Object>) body.get("recommended_next_step");
            assertEquals("run_project_qc", nextStep.get("tool"));
            assertEquals(true, nextStep.get("policy_present"));

            Map<String, Object> hint = (Map<String, Object>) body.get("batch_remediation_hint");
            assertNotNull(hint, "4 missing_label findings should trigger batch_remediation_hint");
            assertEquals(List.of(20, 50), hint.get("batch_size_range"));
            assertEquals(25, hint.get("recommended_batch_size"));
            Map<String, Object> grouped = (Map<String, Object>) hint.get("grouped_counts");
            assertEquals(4, ((Number) grouped.get("missing_label")).intValue());

            CallToolResult invalid = call(ctx, Map.of(
                    "check_profile", true,
                    "owl_profile", "none"));
            assertTrue(Boolean.TRUE.equals(invalid.isError()),
                    "validate_ontology rejects invalid or disabling owl_profile values");
        } finally {
            if (prevHome == null) {
                System.clearProperty("user.home");
            } else {
                System.setProperty("user.home", prevHome);
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void auditModelingQualityDetectsUnformalizedDefinitionsAndRejectsUnknownCheckIds() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLOntology active = manager.createOntology(IRI.create(ONT));
        var skosDef = df.getOWLAnnotationProperty(IRI.create(ValidationTools.SKOS_DEFINITION));

        OWLClass widget = df.getOWLClass(IRI.create(ONT + "#Widget"));
        OWLClass sensor = df.getOWLClass(IRI.create(ONT + "#SensorModule"));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(skosDef));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(widget));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(sensor));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), widget.getIRI(), df.getOWLLiteral("widget", "en")));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), sensor.getIRI(), df.getOWLLiteral("sensor module", "en")));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                skosDef, widget.getIRI(),
                df.getOWLLiteral("A device that contains a sensor module for telemetry.", "en")));

        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(active));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));

        CallToolResult allRes = callTool(ctx, "validate_ontology", Map.of("include_quality_smells", true));
        assertFalse(Boolean.TRUE.equals(allRes.isError()));
        Map<String, Object> allBody = structured(allRes);
        assertEquals("active", allBody.get("scope"));
        List<Map<String, Object>> checks = (List<Map<String, Object>>) allBody.get("checks");
        assertNotNull(checks);
        assertTrue(checks.stream().anyMatch(c -> "unformalized_definition_mention".equals(c.get("id"))),
                "unformalized_definition_mention must be detected with include_quality_smells=true");

        CallToolResult allProfilesRes = callTool(ctx, "validate_ontology",
                Map.of("check_profile", true, "owl_profile", "all"));
        assertFalse(Boolean.TRUE.equals(allProfilesRes.isError()));
        Map<String, Object> profBody = structured(allProfilesRes);
        Map<String, Object> profiles = (Map<String, Object>) profBody.get("profiles");
        assertNotNull(profiles);
        assertEquals(java.util.Set.of("EL", "QL", "RL", "DL"), profiles.keySet());
        List<String> conforming = (List<String>) profBody.get("conforming_profiles");
        assertTrue(conforming.contains("EL") && conforming.contains("DL"),
                () -> "expected EL and DL in " + conforming);

        CallToolResult filtered = callTool(ctx, "validate_ontology",
                Map.of("checks", List.of("unformalized_definition_mention")));
        assertFalse(Boolean.TRUE.equals(filtered.isError()));
        Map<String, Object> filteredBody = structured(filtered);
        List<Map<String, Object>> filteredChecks = (List<Map<String, Object>>) filteredBody.get("checks");
        assertEquals(1, filteredChecks.size());
        assertEquals("unformalized_definition_mention", filteredChecks.get(0).get("id"));

        CallToolResult invalid = callTool(ctx, "validate_ontology",
                Map.of("checks", List.of("nonexistent_smell_id")));
        assertTrue(Boolean.TRUE.equals(invalid.isError()),
                "unknown smell check ids must be rejected with an actionable error");
    }

    private static CallToolResult call(ToolContext ctx, Map<String, Object> args) {
        return callTool(ctx, "validate_ontology", args);
    }

    private static CallToolResult callTool(ToolContext ctx, String toolName, Map<String, Object> args) {
        ToolRegistry registry = new ToolRegistry(ctx.audit());
        ValidationTools.register(registry, ctx);
        for (SyncToolSpecification spec : registry.build()) {
            if (toolName.equals(spec.tool().name())) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(toolName, args));
            }
        }
        throw new AssertionError("Missing " + toolName);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult res) {
        return (Map<String, Object>) res.structuredContent();
    }
}
