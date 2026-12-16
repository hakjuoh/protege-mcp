package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.diff.SemanticDiffService;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService;

/**
 * The asynchronous semantic_diff diffs a SNAPSHOT of the active ontology (left) against a parsed document
 * (right). The snapshot must keep the active ontology's owl:imports, or every ontology that declares an
 * import looks "changed" against a byte-identical copy and a dropped import goes unnoticed.
 */
class AsyncSemanticDiffImportsTest {

    private static final String ACTIVE = "https://example.org/active";
    private static final String BASE = "https://example.org/base";

    private static OWLOntology activeWithImport() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology active = manager.createOntology(IRI.create(ACTIVE));
        manager.applyChange(new AddImport(active,
                manager.getOWLDataFactory().getOWLImportsDeclaration(IRI.create(BASE))));
        return active;
    }

    private static Map<String, Object> diffAgainst(OWLOntology active, String rightTurtle, Path dir)
            throws Exception {
        OWLOntology left = RdfQueryService.buildSnapshotOntology(
                OwlManagers.create(), active.getOntologyID(), java.util.Set.of(active));
        Path right = dir.resolve("right.ttl");
        Files.writeString(right, rightTurtle);
        OWLOntology rightOntology = DiffTools.loadRootDocument(
                Files.readAllBytes(right), right, new ArrayList<String>());
        return SemanticDiffService.diff(left, rightOntology, false, 20, List.of());
    }

    @Test
    void anIdenticalCopyThatDeclaresTheSameImportIsIdentical(@TempDir Path temp) throws Exception {
        Map<String, Object> diff = diffAgainst(activeWithImport(), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <%s> a owl:Ontology ; owl:imports <%s> .
                """.formatted(ACTIVE, BASE), temp);

        assertEquals(Boolean.TRUE, diff.get("identical"), diff::toString);
        assertEquals(false, "potentially_breaking".equals(diff.get("compatibility")), diff::toString);
    }

    @Test
    void aCopyThatDroppedTheImportIsNotIdentical(@TempDir Path temp) throws Exception {
        Map<String, Object> diff = diffAgainst(activeWithImport(), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <%s> a owl:Ontology .
                """.formatted(ACTIVE), temp);

        assertEquals(Boolean.FALSE, diff.get("identical"), diff::toString);
    }
}
