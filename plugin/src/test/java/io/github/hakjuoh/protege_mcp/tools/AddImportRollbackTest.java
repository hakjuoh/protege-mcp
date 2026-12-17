package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/** add_import applies the declaration first; a document that then fails to load must not leave it dangling. */
class AddImportRollbackTest {

    @Test
    void aFailedDocumentLoadRollsTheImportDeclarationBack(@TempDir Path temp) throws Exception {
        Path broken = temp.resolve("broken.owl");
        Files.writeString(broken, "this is not an ontology document");
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create("http://example.org/host"));
        OWLModelManager mm = (OWLModelManager) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {OWLModelManager.class},
                new MutatingDelegate(ontology));
        ToolContext ctx = new ToolContext(HeadlessAccess.over(mm),
                new McpServerController(new OntologyAccess(null)));

        ToolRegistry registry = new ToolRegistry();
        OntologyMetadataTools.register(registry, ctx);
        SyncToolSpecification spec = registry.build().stream()
                .filter(s -> s.tool().name().equals("add_import")).findFirst().orElseThrow();
        CallToolResult result;
        try {
            result = spec.callHandler().apply(ToolTestExchange.localAdmin(), new CallToolRequest("add_import",
                    Map.of("iri", "http://example.org/lib", "document", broken.toString())));
        } catch (RuntimeException failure) {
            result = null;
        }
        assertTrue(result == null || Boolean.TRUE.equals(result.isError()), "the unparseable document is an error");
        assertEquals(0, ontology.getImportsDeclarations().size(),
                "and no dangling owl:imports remains: " + ontology.getImportsDeclarations());
    }

    /** Delegates to {@link FakeModelManager} but applies changes to the real manager and answers import lookups. */
    private static final class MutatingDelegate implements java.lang.reflect.InvocationHandler {
        private final OWLOntology ontology;
        private final OWLModelManager delegate;

        MutatingDelegate(OWLOntology ontology) {
            this.ontology = ontology;
            this.delegate = FakeModelManager.over(ontology);
        }

        @Override
        public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(delegate, args);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }
}
