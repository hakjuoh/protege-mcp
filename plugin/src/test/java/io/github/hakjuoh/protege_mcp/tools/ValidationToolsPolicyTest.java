package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class ValidationToolsPolicyTest {

    private static final String ONT_IRI = "https://example.org/policy-qc";
    private static final String NS = ONT_IRI + "#";

    @Test
    @SuppressWarnings("unchecked")
    void auditModelingQualityAndValidateOntologyHonorProjectPolicyStructuralDisabledAndOverrides(
            @TempDir Path tempDir) throws Exception {
        Path policyDir = Files.createDirectories(tempDir.resolve(".protege-mcp"));
        Path ontologyFile = tempDir.resolve("ont.owl");
        Files.writeString(tempDir.resolve("ro-crate-metadata.json"), "{\"@context\":\"https://w3id.org/ro/crate/1.1/context\",\"@graph\":[]}\n");
        Files.writeString(policyDir.resolve("project.yaml"), """
                plugin_version: ">=0.9.0"
                project_id: policy-qc-test
                root_ontology: "%s"
                workspace:
                  files:
                    - ont.owl
                  ontologies:
                    - iri: "%s"
                      documents:
                        - ont.owl
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/project-v1/
                  root_artifact: ont.owl
                  metadata:
                    format: ro-crate-1.1
                    path: ro-crate-metadata.json
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                validation:
                  structural:
                    disabled:
                      - id: redundant_subclass_axiom
                        reason: "Intentional asserted hierarchy convention for Protege browsing"
                      - missing_label
                    severity_overrides:
                      asymmetric_inverse_property: error
                      missing_definition: error
                """.formatted(ONT_IRI, ONT_IRI));

        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create(ONT_IRI));
        OWLClass parent = df.getOWLClass(IRI.create(NS + "Parent"));
        OWLClass child = df.getOWLClass(IRI.create(NS + "Child"));
        OWLObjectProperty hasPart = df.getOWLObjectProperty(IRI.create(NS + "hasPart"));
        OWLObjectProperty isPartOf = df.getOWLObjectProperty(IRI.create(NS + "isPartOf"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(parent));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(child));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasPart));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(isPartOf));
        // Redundant subclass axiom alongside equivalent class
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(child, parent));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(
                child,
                df.getOWLObjectIntersectionOf(parent, df.getOWLObjectSomeValuesFrom(hasPart, parent))));
        // Asymmetric inverse property pair
        mgr.addAxiom(ont, df.getOWLInverseObjectPropertiesAxiom(hasPart, isPartOf));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(hasPart, parent));
        mgr.addAxiom(ont, df.getOWLObjectPropertyRangeAxiom(hasPart, child));
        mgr.saveOntology(ont, IRI.create(ontologyFile.toUri()));
        mgr.setOntologyDocumentIRI(ont, IRI.create(ontologyFile.toUri()));

        OWLModelManager mm = FakeModelManager.withNoReasonerSelected(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        var specs = ToolCatalog.buildAll(ctx);

        var auditSpec = specs.stream()
                .filter(s -> "audit_modeling_quality".equals(s.tool().name()))
                .findFirst().orElseThrow();
        var validateSpec = specs.stream()
                .filter(s -> "validate_ontology".equals(s.tool().name()))
                .findFirst().orElseThrow();

        // 1. audit_modeling_quality skips redundant_subclass_axiom and applies severity_overrides
        CallToolResult auditRes = auditSpec.callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("audit_modeling_quality", Map.of()));
        assertFalse(Boolean.TRUE.equals(auditRes.isError()));
        Map<String, Object> auditBody = (Map<String, Object>) auditRes.structuredContent();
        Map<String, Map<String, Object>> auditById = indexById((List<Map<String, Object>>) auditBody.get("checks"));
        assertFalse(auditById.containsKey("redundant_subclass_axiom"),
                "audit_modeling_quality must skip checks in validation.structural.disabled");
        assertNotNull(auditById.get("asymmetric_inverse_property"));
        assertEquals("error", auditById.get("asymmetric_inverse_property").get("severity"),
                "audit_modeling_quality must apply validation.structural.severity_overrides");
        List<Map<String, Object>> auditEffects =
                (List<Map<String, Object>>) auditBody.get("policy_effects");
        assertNotNull(auditEffects, "audit_modeling_quality must emit policy_effects");
        assertTrue(auditEffects.stream().anyMatch(e ->
                "validation.structural.disabled".equals(e.get("rule"))
                        && "skipped".equals(e.get("effect"))
                        && ((List<?>) e.get("items")).contains("redundant_subclass_axiom")
                        && "Intentional asserted hierarchy convention for Protege browsing"
                                .equals(e.get("reason"))));
        assertTrue(auditEffects.stream().anyMatch(e ->
                "validation.structural.severity_overrides".equals(e.get("rule"))
                        && "severity_overridden".equals(e.get("effect"))
                        && ((List<?>) e.get("items")).contains("asymmetric_inverse_property=error")));

        // 2. validate_ontology(include_quality_smells=true) also skips disabled checks and applies overrides
        CallToolResult valRes = validateSpec.callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("validate_ontology", Map.of("include_quality_smells", true)));
        assertFalse(Boolean.TRUE.equals(valRes.isError()));
        Map<String, Object> valBody = (Map<String, Object>) valRes.structuredContent();
        Map<String, Map<String, Object>> valById = indexById((List<Map<String, Object>>) valBody.get("checks"));
        assertFalse(valById.containsKey("missing_label"),
                "validate_ontology must skip structural checks in validation.structural.disabled");
        assertFalse(valById.containsKey("redundant_subclass_axiom"),
                "validate_ontology must skip smells in validation.structural.disabled");
        assertEquals("error", valById.get("missing_definition").get("severity"));
        assertEquals("error", valById.get("asymmetric_inverse_property").get("severity"));
        List<Map<String, Object>> valEffects =
                (List<Map<String, Object>>) valBody.get("policy_effects");
        assertNotNull(valEffects, "validate_ontology must emit policy_effects");
        assertTrue(valEffects.stream().anyMatch(e ->
                "validation.structural.disabled".equals(e.get("rule"))
                        && "skipped".equals(e.get("effect"))
                        && ((List<?>) e.get("items")).contains("redundant_subclass_axiom")
                        && "Intentional asserted hierarchy convention for Protege browsing"
                                .equals(e.get("reason"))));
        assertTrue(valEffects.stream().anyMatch(e ->
                "validation.structural.disabled".equals(e.get("rule"))
                        && "skipped".equals(e.get("effect"))
                        && ((List<?>) e.get("items")).contains("missing_label")
                        && e.get("reason") instanceof String s && !s.isBlank()));

        // 3. Even explicit checks=['redundant_subclass_axiom'] honors validation.structural.disabled
        CallToolResult explicitRes = auditSpec.callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("audit_modeling_quality",
                        Map.of("checks", List.of("redundant_subclass_axiom"))));
        assertFalse(Boolean.TRUE.equals(explicitRes.isError()));
        Map<String, Object> explicitBody = (Map<String, Object>) explicitRes.structuredContent();
        assertEquals(0, explicitBody.get("checks_run"));
        Map<String, Map<String, Object>> explicitById = indexById((List<Map<String, Object>>) explicitBody.get("checks"));
        assertFalse(explicitById.containsKey("redundant_subclass_axiom"));
    }

    private static Map<String, Map<String, Object>> indexById(List<Map<String, Object>> checks) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> c : checks) {
            byId.put(String.valueOf(c.get("id")), c);
        }
        return byId;
    }
}
