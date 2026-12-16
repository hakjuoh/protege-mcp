package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/** Fixture/overlay loads read only the fixture file: its owl:imports are never dereferenced. */
class FixtureImportsOfflineTest {

    @Test
    void overlayLoadDoesNotDereferenceFixtureImports(@TempDir Path temp) throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            listener.setSoTimeout(2_000);
            AtomicBoolean contacted = new AtomicBoolean();
            Thread accept = new Thread(() -> {
                try (Socket ignored = listener.accept()) {
                    contacted.set(true);
                } catch (java.io.IOException noConnection) {
                    // expected: nothing connected within the window
                }
            });
            accept.setDaemon(true);
            accept.start();

            Path fixture = temp.resolve("fixture.ttl");
            Files.writeString(fixture, """
                    @prefix owl: <http://www.w3.org/2002/07/owl#> .
                    @prefix ex: <http://example.org/> .
                    <http://example.org/fixture> a owl:Ontology ;
                        owl:imports <http://127.0.0.1:%d/onto> .
                    ex:a a ex:C .
                    """.formatted(listener.getLocalPort()));

            OWLOntology merged = SuiteExecutionSupport.loadOverlayOntology(Set.of(), List.of(fixture));

            accept.join(3_000);
            assertFalse(contacted.get(), "the fixture's owl:imports must not be fetched");
            assertEquals(1, merged.getAxiomCount(), "the fixture's own axioms are still loaded");
        }
    }

    @Test
    void importlessManagerStillLoadsTheRootDocument(@TempDir Path temp) throws Exception {
        Path doc = temp.resolve("root.ttl");
        Files.writeString(doc, """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <http://example.org/root> a owl:Ontology ; owl:imports <http://example.org/other> .
                <http://example.org/root#A> a owl:Class .
                """);
        OWLOntology loaded = OwlManagers.createWithoutImportResolution()
                .loadOntologyFromOntologyDocument(doc.toFile());
        assertTrue(loaded.containsClassInSignature(
                org.semanticweb.owlapi.model.IRI.create("http://example.org/root#A")));
    }
}
