package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.common.base.Optional;
import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/** Two loaded versions of one ontology share an ontology IRI; a reference to it must not silently pick one. */
class LoadedOntologyAmbiguityTest {

    @Test
    void sharedOntologyIriIsAmbiguousButAVersionIriIsExact() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        IRI ontologyIri = IRI.create("http://example.org/ont");
        OWLOntology v1 = manager.createOntology(new OWLOntologyID(
                Optional.of(ontologyIri), Optional.of(IRI.create("http://example.org/ont/1.0"))));
        OWLOntology v2 = manager.createOntology(new OWLOntologyID(
                Optional.of(ontologyIri), Optional.of(IRI.create("http://example.org/ont/2.0"))));
        OWLModelManager mm = FakeModelManager.over(v2);

        assertSame(v1, OntologyDocumentTools.findLoadedOntology(mm, "http://example.org/ont/1.0"));
        assertSame(v2, OntologyDocumentTools.findLoadedOntology(mm, "http://example.org/ont/2.0"));
        ToolArgException ambiguous = assertThrows(ToolArgException.class,
                () -> OntologyDocumentTools.findLoadedOntology(mm, "http://example.org/ont"));
        assertEquals("ambiguous_ontology", ambiguous.code());
    }

    @Test
    void anonymousOntologyIsAddressableByDocumentIri() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology anon1 = manager.createOntology();
        OWLOntology anon2 = manager.createOntology();
        OWLModelManager mm = FakeModelManager.over(anon1);

        String doc1 = manager.getOntologyDocumentIRI(anon1).toString();
        String doc2 = manager.getOntologyDocumentIRI(anon2).toString();
        assertSame(anon1, OntologyDocumentTools.findLoadedOntology(mm, doc1));
        assertSame(anon2, OntologyDocumentTools.findLoadedOntology(mm, doc2));
    }

    @Test
    @SuppressWarnings("unchecked")
    void diffReportsResolvedRightOntologyIdInsteadOfRawReference() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        IRI ontologyIri = IRI.create("http://example.org/ont");
        OWLOntology v1 = manager.createOntology(new OWLOntologyID(
                Optional.of(ontologyIri), Optional.of(IRI.create("http://example.org/ont/1.0"))));
        OWLOntology v2 = manager.createOntology(new OWLOntologyID(
                Optional.of(ontologyIri), Optional.of(IRI.create("http://example.org/ont/2.0"))));
        OWLModelManager mm = FakeModelManager.over(v2);

        var result = DiffTools.diff(mm, null, "http://example.org/ont/1.0",
                null, "http://example.org/ont/1.0", false, false, 50, null);
        java.util.Map<String, Object> body = (java.util.Map<String, Object>) result.structuredContent();
        assertEquals("http://example.org/ont version http://example.org/ont/2.0", body.get("left"));
        assertEquals("http://example.org/ont version http://example.org/ont/1.0", body.get("right"));
    }

    @Test
    void designPatternCompilesAgainstTheNamedTargetNotTheActiveOntology() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology active = manager.createOntology(IRI.create("http://example.org/active"));
        OWLOntology target = manager.createOntology(IRI.create("http://example.org/target"));
        OWLModelManager mm = FakeModelManager.over(active);

        assertSame(active, DesignPatternTools.compileOntology(mm, null));
        assertSame(active, DesignPatternTools.compileOntology(mm, " "));
        assertSame(target, DesignPatternTools.compileOntology(mm, "http://example.org/target"));
        assertThrows(ToolArgException.class,
                () -> DesignPatternTools.compileOntology(mm, "http://example.org/missing"));
    }
}
