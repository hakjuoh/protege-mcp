package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/**
 * set_prefix/remove_prefix mutate the document format directly (no OWLOntologyChange), so they must mark the
 * ontology modified like Protégé's prefix editor; otherwise save-all, the close/reload guards and the exit prompt
 * treat the edit as clean and silently drop it.
 */
class PrefixEditMarksDirtyTest {

    private static CallToolResult call(ToolContext ctx, String tool, Map<String, Object> args) {
        ToolRegistry registry = new ToolRegistry();
        OntologyMetadataTools.register(registry, ctx);
        for (SyncToolSpecification spec : registry.build()) {
            if (spec.tool().name().equals(tool)) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(), new CallToolRequest(tool, args));
            }
        }
        throw new AssertionError("no tool named " + tool);
    }

    @Test
    void setAndRemovePrefixMarkTheOntologyDirty() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create("http://example.org/prefix"));
        manager.setOntologyFormat(ontology, new TurtleDocumentFormat());
        OWLModelManager mm = FakeModelManager.over(ontology);
        ToolContext ctx = new ToolContext(HeadlessAccess.over(mm),
                new McpServerController(new OntologyAccess(null)));
        assertTrue(mm.getDirtyOntologies().isEmpty(), "clean before the edit");

        CallToolResult set = call(ctx, "set_prefix", Map.of("prefix", "ex", "namespace", "http://example.org/ns#"));
        assertFalse(Boolean.TRUE.equals(set.isError()), String.valueOf(set.structuredContent()));
        assertEquals(1, mm.getDirtyOntologies().size(), "set_prefix marks the ontology modified");

        // A fresh manager so remove_prefix's own marking is what is observed.
        OWLModelManager mm2 = FakeModelManager.over(ontology);
        ToolContext ctx2 = new ToolContext(HeadlessAccess.over(mm2),
                new McpServerController(new OntologyAccess(null)));
        CallToolResult removed = call(ctx2, "remove_prefix", Map.of("prefix", "ex"));
        assertFalse(Boolean.TRUE.equals(removed.isError()), String.valueOf(removed.structuredContent()));
        assertEquals(1, mm2.getDirtyOntologies().size(), "remove_prefix marks the ontology modified");
    }
}
