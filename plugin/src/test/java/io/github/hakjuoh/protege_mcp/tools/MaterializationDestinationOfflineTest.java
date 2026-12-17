package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/** An existing materialization destination that imports a remote IRI must be parsed without fetching it. */
class MaterializationDestinationOfflineTest {

    @Test
    @Timeout(30)
    void loadingAnExistingDestinationNeverDereferencesItsImports(@TempDir Path temp) throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            AtomicBoolean contacted = new AtomicBoolean();
            Thread accept = new Thread(() -> {
                try (var socket = listener.accept()) {
                    contacted.set(true);
                } catch (Exception closed) {
                    // listener closed at the end of the test
                }
            });
            accept.setDaemon(true);
            accept.start();
            int port = listener.getLocalPort();
            Path destination = temp.resolve("inferred.ofn");
            Files.writeString(destination, "Prefix(:=<http://example.org/inferred#>)\n"
                    + "Ontology(<http://example.org/inferred>\n"
                    + "Import(<http://127.0.0.1:" + port + "/core.owl>)\n"
                    + "Declaration(Class(:A)))\n");

            OWLOntologyManager manager = OwlManagers.create();
            OWLOntology loaded = MaterializationTools.loadExistingDestination(manager, destination);

            assertEquals(1, loaded.getClassesInSignature().size(), "the root document still parses");
            Thread.sleep(300);
            assertFalse(contacted.get(), "the import host was never contacted");
        }
    }
}
