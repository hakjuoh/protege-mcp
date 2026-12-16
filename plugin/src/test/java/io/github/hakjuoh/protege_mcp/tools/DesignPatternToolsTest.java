package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class DesignPatternToolsTest {

    private static final String NS = "https://example.org/dp#";

    @Test
    @SuppressWarnings("unchecked")
    void instantiateDesignPatternPreviewsCommitsAndExtractsCleanly() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/dp"));

        OWLClass quality = df.getOWLClass(IRI.create(NS + "Quality"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(quality));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), quality.getIRI(), df.getOWLLiteral("Quality")));

        OWLModelManager mm = FolAbductionAndBridgeToolsTest.withHermit(ont);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        List<SyncToolSpecification> specs = ToolCatalog.buildAll(ctx);

        int initialAxioms = ont.getAxiomCount();
        SyncToolSpecification dpSpec = tool(specs, "instantiate_design_pattern");
        CallToolResult previewRes = dpSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("instantiate_design_pattern", Map.of(
                        "action", "preview",
                        "bindings", Map.of("name", "Density"),
                        "pattern", Map.of(
                                "id", "quality-sub-pattern",
                                "parameters", List.of(Map.of("name", "name", "required", true)),
                                "entities", List.of(
                                        Map.of("role", "parent", "type", "class",
                                                "label", "Quality", "reuse_if_exists", true),
                                        Map.of("role", "child", "type", "class",
                                                "local_name", "{{name}}Quality", "label", "{{name}} Quality")),
                                "axioms", List.of(Map.of(
                                        "axiom_type", "subclass_of",
                                        "sub", "{{@child}}",
                                        "super", "{{@parent}}"))))));
        assertFalse(Boolean.TRUE.equals(previewRes.isError()),
                () -> String.valueOf(previewRes.structuredContent()));
        Map<String, Object> previewBody = (Map<String, Object>) previewRes.structuredContent();
        assertEquals("preview", previewBody.get("action"));
        assertEquals(true, previewBody.get("committable"));
        String csId = String.valueOf(previewBody.get("change_set_id"));
        assertNotNull(csId);

        SyncToolSpecification commitSpec = tool(specs, "commit_change_set");
        CallToolResult commitRes = commitSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("commit_change_set", Map.of(
                        "change_set_id", csId,
                        "expected_revision", previewBody.get("base_revision"))));
        assertFalse(Boolean.TRUE.equals(commitRes.isError()),
                () -> String.valueOf(commitRes.structuredContent()));
        assertTrue(ont.getAxiomCount() > initialAxioms);

        SyncToolSpecification extractSpec = tool(specs, "instantiate_design_pattern");
        CallToolResult extractRes = extractSpec.callHandler().apply(ToolTestExchange.localAdmin(),
                new CallToolRequest("instantiate_design_pattern", Map.of(
                        "action", "extract",
                        "seed_entities", List.of(NS + "DensityQuality", NS + "Quality"))));
        assertFalse(Boolean.TRUE.equals(extractRes.isError()),
                () -> String.valueOf(extractRes.structuredContent()));
        Map<String, Object> extractBody = (Map<String, Object>) extractRes.structuredContent();
        assertEquals("extract", extractBody.get("action"));
        assertNotNull(extractBody.get("extracted_pattern"));
    }

    private static SyncToolSpecification tool(List<SyncToolSpecification> specs, String name) {
        return specs.stream()
                .filter(s -> s.tool().name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing tool: " + name));
    }
}
