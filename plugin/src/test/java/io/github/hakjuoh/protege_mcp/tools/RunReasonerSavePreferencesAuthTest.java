package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;

/** save_preferences rewrites persisted Protégé preferences, so a read-only principal must be refused. */
class RunReasonerSavePreferencesAuthTest {

    @Test
    void aReadOnlyPrincipalCannotPersistReasonerPreferences() throws Exception {
        OWLOntology ontology = OWLManager.createOWLOntologyManager()
                .createOntology(IRI.create("http://example.org/prefs"));
        OWLModelManager mm = FakeModelManager.withNoReasonerSelected(ontology);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        ToolRegistry registry = new ToolRegistry();
        ReasonerTools.register(registry, ctx);
        SyncToolSpecification spec = registry.build().stream()
                .filter(s -> s.tool().name().equals("run_reasoner")).findFirst().orElseThrow();
        AuthenticatedPrincipal readOnly = new AuthenticatedPrincipal(1, "test", "read-only-client",
                "Read only", Set.of("ontology:read"), null);

        CallToolResult result = spec.callHandler().apply(ToolTestExchange.principal(readOnly),
                new CallToolRequest("run_reasoner", Map.of(
                        "inference_types", List.of("class_hierarchy"), "save_preferences", true)));

        assertEquals(Boolean.TRUE, result.isError(), "refused: " + result.structuredContent());
        assertTrue(String.valueOf(result.structuredContent()).contains("ontology:admin"),
                String.valueOf(result.structuredContent()));
    }
}
