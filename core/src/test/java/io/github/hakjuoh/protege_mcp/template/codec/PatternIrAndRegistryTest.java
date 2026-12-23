package io.github.hakjuoh.protege_mcp.template.codec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;

class PatternIrAndRegistryTest {

    @Test
    void registryResolvesBuiltInFormatsAliasesAndAutoDetection() {
        TemplateFormatRegistry registry = TemplateFormatRegistry.defaults();
        assertEquals(List.of("ottr", "robot"), List.copyOf(registry.registeredFormatIds()));

        assertEquals("ottr", registry.require("ottr-1.0").id());
        assertEquals("ottr", registry.require("stottr").id());
        assertEquals("robot", registry.require("robot-1.9").id());

        assertThrows(IllegalArgumentException.class, () -> registry.require("pattern_ir"));
        assertThrows(IllegalArgumentException.class, () -> registry.require("unknown-format"));
        assertThrows(IllegalArgumentException.class, () -> registry.require("auto"));

        TemplateSourceInput stottr = TemplateSourceInput.fromInlineText("terms.stottr",
                "@prefix ex: <http://example.org/> .", List.of());
        assertEquals("ottr", registry.resolve("auto", stottr).id());

        TemplateSourceInput tsv = TemplateSourceInput.fromInlineText("rows.tsv",
                "ID\tLabel\nID\tLABEL\nex:A\tA\n", List.of());
        assertEquals("robot", registry.resolve("auto", tsv).id());
    }

    @Test
    void patternBundleRoundTripsMapAndComputesCanonicalDigest() {
        PatternBundle bundle = PatternBundle.fromMap(Map.of(
                "id", "process-pattern",
                "description", "A process with input and label",
                "prefixes", Map.of("ex", "http://example.org/"),
                "parameters", List.of(
                        Map.of("name", "proc", "type", "owl:Class", "required", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true),
                        Map.of("name", "input", "type", "owl:Class", "required", false)),
                "entities", List.of(Map.of(
                        "role", "process",
                        "type", "class",
                        "iri", "{{proc}}",
                        "label", "{{label}}",
                        "label_lang", "en")),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super", "ex:Process"),
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super",
                                "ex:hasInput some {{input}}")),
                "instances", List.of(
                        Map.of("proc", "ex:Milling", "label", "Milling", "input", "ex:MetalBlock"),
                        Map.of("proc", "ex:Inspection", "label", "Inspection"))));

        PatternBundle roundTripped = PatternBundle.fromMap(bundle.toMap());
        assertEquals(bundle.id(), roundTripped.id());
        assertEquals(2, roundTripped.instances().size());
        assertEquals(bundle.toMap(), roundTripped.toMap());
        assertEquals(bundle.canonicalDigest(), roundTripped.canonicalDigest());
    }

    @Test
    void entityReuseAnalyzerDetectsReusedMintedAndSimilarEntities() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/ont"));
        OWLDataFactory df = mgr.getOWLDataFactory();
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create("http://example.org/HeatTreatment"))));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(),
                IRI.create("http://example.org/HeatTreatment"),
                df.getOWLLiteral("Heat Treatment")));

        List<Map<String, Object>> ops = List.of(
                Map.of("op", "add", "axiom_type", "declaration", "entity_type", "class",
                        "entity", "http://example.org/HeatTreatment"),
                Map.of("op", "add", "axiom_type", "declaration", "entity_type", "class",
                        "entity", "http://example.org/HeatTreatmentProcess"),
                Map.of("op", "add", "axiom_type", "annotation_assertion",
                        "subject", "http://example.org/HeatTreatmentProcess",
                        "property", "rdfs:label", "value", "Heat Treatment Process"));

        EntityReuseAnalyzer.Report report = EntityReuseAnalyzer.analyze(ont, ops);
        assertEquals(1, report.reusedEntities().size());
        assertEquals(1, report.mintedEntities().size());
        assertFalse(report.existingSimilarEntities().isEmpty());
        assertTrue(report.reviewRequired());
    }
}
