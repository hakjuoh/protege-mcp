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
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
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

        var validateSpec = specs.stream()
                .filter(s -> "validate_ontology".equals(s.tool().name()))
                .findFirst().orElseThrow();

        // validate_ontology(include_quality_smells=true) skips disabled checks and applies overrides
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

        // Even explicit checks=['redundant_subclass_axiom'] honors validation.structural.disabled
        CallToolResult explicitRes = validateSpec.callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("validate_ontology",
                        Map.of("checks", List.of("redundant_subclass_axiom"))));
        assertFalse(Boolean.TRUE.equals(explicitRes.isError()));
        Map<String, Object> explicitBody = (Map<String, Object>) explicitRes.structuredContent();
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
