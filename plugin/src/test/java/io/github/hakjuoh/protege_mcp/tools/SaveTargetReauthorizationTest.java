package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/**
 * An implicit save authorizes its targets before the confirmation dialog but writes in a later model-thread
 * hop; the write hop must refuse a live target that was never authorized (active ontology switched, or a
 * different ontology became dirty meanwhile).
 */
class SaveTargetReauthorizationTest {

    @Test
    void refusesALiveTargetOutsideTheAuthorizedSet(@TempDir File temp) throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology active = manager.createOntology(IRI.create("http://example.org/a"));
        File inside = new File(temp, "app.ttl");
        manager.setOntologyDocumentIRI(active, IRI.create(inside));
        OWLModelManager mm = FakeModelManager.over(active);

        assertDoesNotThrow(() -> OntologySaveService.requireAuthorizedTargets(
                mm, false, List.of(inside.getAbsolutePath())), "the authorized target is allowed");
        assertDoesNotThrow(() -> OntologySaveService.requireAuthorizedTargets(mm, false, null),
                "an explicit-path save has no implicit target to re-check");

        ToolArgException refused = assertThrows(ToolArgException.class,
                () -> OntologySaveService.requireAuthorizedTargets(
                        mm, false, List.of(new File(temp, "other.ttl").getAbsolutePath())));
        assertTrue(refused.getMessage().contains("changed after it was authorized"), refused.getMessage());
    }
}
