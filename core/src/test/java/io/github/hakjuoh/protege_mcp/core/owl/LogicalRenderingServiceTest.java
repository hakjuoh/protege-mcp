package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class LogicalRenderingServiceTest {

    @Test
    void rendersSubClassOfWithExistentialRestrictionToManchesterSemiFormalAndFol() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/iof#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/iof"));

        OWLClass machining = df.getOWLClass(IRI.create(ns + "MachiningProcess"));
        OWLClass process = df.getOWLClass(IRI.create(ns + "PlannedProcess"));
        OWLClass tool = df.getOWLClass(IRI.create(ns + "CuttingTool"));
        OWLObjectProperty uses = df.getOWLObjectProperty(IRI.create(ns + "uses"));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(machining,
                df.getOWLObjectIntersectionOf(process, df.getOWLObjectSomeValuesFrom(uses, tool))));

        List<Map<String, Object>> rendered = LogicalRenderingService.renderForEntity(
                machining, ont.getImportsClosure(), ont.getImportsClosure(), 10);
        assertEquals(1, rendered.size());
        Map<String, Object> entry = rendered.get(0);
        assertNotNull(entry.get("manchester"));
        String semiFormal = String.valueOf(entry.get("semi_formal"));
        String fol = String.valueOf(entry.get("fol"));
        assertTrue(semiFormal.contains("Every MachiningProcess is"), semiFormal);
        assertTrue(semiFormal.contains("uses some CuttingTool"), semiFormal);
        assertTrue(fol.startsWith("∀x (MachiningProcess(x) →"), fol);
        assertTrue(fol.contains("∃y (uses(x, y) ∧ CuttingTool(y))"), fol);
        assertEquals(List.of(), entry.get("unsupported_constructs"));
    }
}
