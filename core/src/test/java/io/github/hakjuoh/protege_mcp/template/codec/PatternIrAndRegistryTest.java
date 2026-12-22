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

import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundleSerializer;

class PatternIrAndRegistryTest {

    @Test
    void registryResolvesBuiltInFormatsAliasesAndAutoDetection() {
        TemplateFormatRegistry registry = TemplateFormatRegistry.defaults();
        assertTrue(registry.registeredFormatIds().containsAll(List.of("ottr", "robot", "pattern_ir")));

        assertEquals("ottr", registry.require("ottr-1.0").id());
        assertEquals("ottr", registry.require("stottr").id());
        assertEquals("robot", registry.require("robot-1.9").id());
        assertEquals("pattern_ir", registry.require("odp").id());
        assertEquals("pattern_ir", registry.require("yaml").id());

        assertThrows(IllegalArgumentException.class, () -> registry.require("unknown-format"));
        assertThrows(IllegalArgumentException.class, () -> registry.require("auto"));

        TemplateSourceInput stottr = TemplateSourceInput.fromInlineText("terms.stottr",
                "@prefix ex: <http://example.org/> .", List.of());
        assertEquals("ottr", registry.resolve("auto", stottr).id());

        TemplateSourceInput yaml = TemplateSourceInput.fromInlineText("p.yaml",
                "id: test\nentities: []\n", List.of());
        assertEquals("pattern_ir", registry.resolve("auto", yaml).id());

        TemplateSourceInput tabWithLib = TemplateSourceInput.fromInlineText("rows.tsv",
                "ex:MyTpl\n?x\nex:A\n",
                List.of(TemplateLibrarySource.fromInline("lib.stottr", "@prefix ex: <http://example.org/> .")));
        assertEquals("ottr", registry.resolve("auto", tabWithLib).id());
    }

    @Test
    void patternBundleRoundTripsYamlAndJsonAndRejectsAliases() throws Exception {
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

        String yaml = PatternBundleSerializer.toYaml(bundle);
        PatternBundle fromYaml = PatternBundleSerializer.parseBytes(
                yaml.getBytes(StandardCharsets.UTF_8), "test.yaml");
        assertEquals(bundle.id(), fromYaml.id());
        assertEquals(2, fromYaml.instances().size());
        assertEquals(bundle.toMap(), fromYaml.toMap());

        String json = PatternBundleSerializer.toJson(bundle);
        PatternBundle fromJson = PatternBundleSerializer.parseBytes(
                json.getBytes(StandardCharsets.UTF_8), "test.json");
        assertEquals(bundle.toMap(), fromJson.toMap());

        byte[] yamlWithAlias = "a: &anchor { id: x }\nb: *anchor\n".getBytes(StandardCharsets.UTF_8);
        assertThrows(Exception.class, () -> PatternBundleSerializer.parseBytes(yamlWithAlias, "alias.yaml"));
    }

    @Test
    void patternIrCodecCompilesMultipleInstancesAndSkipsOptionalAxioms() {
        PatternBundle bundle = PatternBundle.fromMap(Map.of(
                "id", "proc-tpl",
                "prefixes", Map.of("ex", "http://example.org/"),
                "parameters", List.of(
                        Map.of("name", "proc", "type", "owl:Class", "required", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true),
                        Map.of("name", "input", "type", "owl:Class", "required", false)),
                "entities", List.of(Map.of(
                        "role", "process",
                        "type", "class",
                        "iri", "{{proc}}",
                        "label", "{{label}}")),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super", "ex:Process"),
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super",
                                "ex:hasInput some {{input}}")),
                "instances", List.of(
                        Map.of("proc", "ex:Milling", "label", "Milling", "input", "ex:MetalBlock"),
                        Map.of("proc", "ex:Inspection", "label", "Inspection"))));

        PatternIrFormatCodec codec = new PatternIrFormatCodec();
        TemplateSourceInput input = TemplateSourceInput.fromBundle("inline", bundle, Map.of(), null);
        TemplateCompiler.Result compiled = codec.compile(input, TemplateContext.of(Map.of()), 1000);

        assertTrue(compiled.success(), "Expected success: " + compiled.diagnostics());
        assertEquals(2, compiled.rowCount());
        assertEquals(2, compiled.generatedEntityCount());
        // Milling: 2 subclass_of + 1 label; Inspection: 1 subclass_of (optional input skipped) + 1 label = 5 axioms
        assertEquals(5, compiled.generatedAxiomCount());
        assertEquals(3, compiled.axiomTypeCounts().get("subclass_of"));
        assertEquals(2, compiled.axiomTypeCounts().get("annotation_assertion"));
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
