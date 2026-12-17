package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.RDFXMLDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

/** A newly created ontology bound to a .ttl path must save as Turtle, not OWLAPI's default RDF/XML. */
class CreateOntologyFormatTest {

    @Test
    void recognisedExtensionSetsTheMatchingFormatAndSavesIt(@TempDir File dir) throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        File ttl = new File(dir, "core.ttl");
        OWLOntology o = om.createOntology(IRI.create("http://example.org/core"));
        om.setOntologyDocumentIRI(o, IRI.create(ttl.toURI()));
        assertTrue(om.getOntologyFormat(o) instanceof RDFXMLDocumentFormat);

        OntologyDocumentTools.applyFormatForPath(om, o, ttl.getPath());

        assertTrue(om.getOntologyFormat(o) instanceof TurtleDocumentFormat);
        om.saveOntology(o);
        String text = Files.readString(ttl.toPath());
        assertTrue(!text.startsWith("<?xml"), text);
        assertTrue(text.contains("@prefix"), text);
    }

    @Test
    void unknownOrMissingExtensionLeavesTheDefault(@TempDir File dir) throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLOntology o = om.createOntology(IRI.create("http://example.org/other"));
        OntologyDocumentTools.applyFormatForPath(om, o, null);
        OntologyDocumentTools.applyFormatForPath(om, o, new File(dir, "noext").getPath());
        OntologyDocumentTools.applyFormatForPath(om, o, new File(dir, "x.weird").getPath());
        assertEquals(RDFXMLDocumentFormat.class, om.getOntologyFormat(o).getClass());
    }
}
