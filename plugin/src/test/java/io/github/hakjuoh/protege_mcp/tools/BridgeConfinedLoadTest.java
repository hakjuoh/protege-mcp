package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.model.OWLOntology;

/** Confined bridge sources must read only the captured root bytes: owl:imports are never fetched. */
class BridgeConfinedLoadTest {

    @Test
    void owlImportsOfAProjectFileAreNotResolved(@TempDir Path temp) throws Exception {
        Path root = temp.toRealPath();
        Path imported = root.resolve("imported.ttl");
        Files.writeString(imported, """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://example.org/imported> a owl:Ontology .
                <http://example.org/imported#Hidden> a owl:Class .
                """);
        Files.writeString(root.resolve("root.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://example.org/root> a owl:Ontology ;
                    owl:imports <%s> .
                <http://example.org/root#Visible> a owl:Class .
                """.formatted(imported.toUri()));

        OWLOntology loaded = BridgeTools.loadConfinedOntology(root, "root.ttl");

        assertEquals(1, loaded.getImportsClosure().size(),
                "the import must not be fetched (it could just as well be an http URL)");
        assertTrue(loaded.getImportsDeclarations().stream()
                .anyMatch(d -> d.getIRI().toString().equals(imported.toUri().toString())),
                "the declaration itself is preserved");
    }
}
