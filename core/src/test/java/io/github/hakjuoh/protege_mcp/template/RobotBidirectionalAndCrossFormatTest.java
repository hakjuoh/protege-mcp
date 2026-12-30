package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.template.codec.EmitOptions;
import io.github.hakjuoh.protege_mcp.template.codec.OntologyVocabularyContext;
import io.github.hakjuoh.protege_mcp.template.codec.OttrFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.RobotFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateContext;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateEmission;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;

class RobotBidirectionalAndCrossFormatTest {

    @Test
    void compilesNewRobotDirectivesIpSiDiAndAp() {
        String tsv = """
                # prefix ex: <http://example.org/>
                ID\tType\tInverse\tSame\tDiff\tPairs
                ID\tTYPE\tIP %\tSI %\tDI %\tAP SPLIT=|
                ex:hasPart\tobject_property\tex:partOf\t\t\tex:note 'Primary relation'@en|ex:rank '1'^^xsd:integer|ex:see ex:Spec
                ex:IndA\tindividual\t\tex:IndB\tex:IndC\t
                """;
        RobotFormatCodec codec = new RobotFormatCodec();
        TemplateCompiler.Result result = codec.compile(
                TemplateSourceInput.fromInlineText("extended.tsv", tsv, List.of()),
                TemplateContext.of(Map.of()), 1000);

        assertTrue(result.success(), "Expected success: " + result.diagnostics());
        assertEquals(1, result.axiomTypeCounts().get("inverse_object_properties"));
        assertEquals(1, result.axiomTypeCounts().get("same_individual"));
        assertEquals(1, result.axiomTypeCounts().get("different_individuals"));
        assertEquals(3, result.axiomTypeCounts().get("annotation_assertion"));
    }

    @Test
    void emitsRobotTsvAndCsvAndRoundTripsExactly() {
        PatternBundle bundle = PatternBundle.fromMap(Map.of(
                "id", "ProcessTemplate",
                "prefixes", Map.of("ex", "http://example.org/", "skos", "http://www.w3.org/2004/02/skos/core#"),
                "parameters", List.of(
                        Map.of("name", "proc", "type", "owl:Class", "required", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true),
                        Map.of("name", "input", "type", "owl:Class", "required", false, "multi_valued", true),
                        Map.of("name", "def", "type", "xsd:string", "required", false)),
                "entities", List.of(Map.of(
                        "role", "process",
                        "type", "class",
                        "iri", "{{proc}}",
                        "label", "{{label}}",
                        "label_lang", "en",
                        "annotations", List.of(Map.of("property", "skos:definition", "value", "{{def}}")))),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super", "ex:Process"),
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super",
                                "ex:hasInput some {{input}}")),
                "instances", List.of(
                        Map.of("proc", "ex:Milling", "label", "Milling",
                                "input", List.of("ex:Steel", "ex:Coolant"),
                                "def", "Removes material, with cutting tool."),
                        Map.of("proc", "ex:Inspection", "label", "Inspection"))));

        RobotFormatCodec robot = new RobotFormatCodec();
        TemplateContext ctx = TemplateContext.of(Map.of(
                "ex", "http://example.org/",
                "skos", "http://www.w3.org/2004/02/skos/core#"));

        TemplateEmission tsv = robot.emit(bundle, ctx, EmitOptions.defaults());
        assertTrue(tsv.success(), "TSV emit failed: " + tsv.diagnostics());
        assertFalse(tsv.templateText().startsWith("#"),
                "Upstream ROBOT templates must start directly with Row 1 headers (no '#' comment lines).");
        assertTrue(tsv.templateText().contains("SC ex:hasInput some % SPLIT=|"));
        assertTrue(tsv.templateText().contains("AL rdfs:label@en"));
        assertFalse(tsv.templateText().contains("LABEL@en"));

        TemplateCompiler.Result tsvCompiled = robot.compile(
                TemplateSourceInput.fromBytes("out.tsv", tsv.templateText().getBytes(StandardCharsets.UTF_8)),
                ctx, 1000);
        assertTrue(tsvCompiled.success(), "TSV compile failed: " + tsvCompiled.diagnostics());
        assertEquals(4, tsvCompiled.axiomTypeCounts().get("subclass_of")); // 2 Process + 2 hasInput some
        assertEquals(3, tsvCompiled.axiomTypeCounts().get("annotation_assertion")); // 2 labels + 1 def

        TemplateEmission csv = robot.emit(bundle, ctx,
                new EmitOptions("standard_library", true, EmitOptions.DELIM_CSV));
        assertTrue(csv.success());
        TemplateCompiler.Result csvCompiled = robot.compile(
                TemplateSourceInput.fromBytes("out.csv", csv.templateText().getBytes(StandardCharsets.UTF_8)),
                ctx, 1000);
        assertTrue(csvCompiled.success(), "CSV compile failed: " + csvCompiled.diagnostics());
        assertEquals(tsvCompiled.operations(), csvCompiled.operations());
    }

    @Test
    void robotEmitterFailsClosedOnMultiEntityPattern() {
        PatternBundle multi = PatternBundle.fromMap(Map.of(
                "id", "TwoClassMotif",
                "parameters", List.of(Map.of("name", "a"), Map.of("name", "b")),
                "entities", List.of(
                        Map.of("role", "first", "type", "class", "iri", "{{a}}"),
                        Map.of("role", "second", "type", "class", "iri", "{{b}}")),
                "axioms", List.of()));

        RobotFormatCodec robot = new RobotFormatCodec();
        TemplateEmission res = robot.emit(multi, TemplateContext.of(Map.of()), EmitOptions.defaults());
        assertFalse(res.success());
        assertTrue(res.unsupportedFeatures().contains("multi_entity_pattern"));
    }

    @Test
    void crossFormatConversionRobotToOttrAndBackPreservesAxioms() {
        String robotTsv = """
                # prefix ex: <http://example.org/>
                ID\tLabel\tParent\tInput
                ID\tLABEL\tSC %\tSC ex:hasInput some %
                ex:Milling\tMilling\tex:Process\tex:Steel
                ex:Welding\tWelding\tex:Process\tex:Aluminum
                """;
        OntologyVocabularyContext vocab = OntologyVocabularyContext.of(
                Map.of(
                        "http://example.org/hasInput", Set.of("object_property"),
                        "http://example.org/Process", Set.of("class"),
                        "http://example.org/Steel", Set.of("class"),
                        "http://example.org/Aluminum", Set.of("class")),
                "http://example.org/");
        TemplateContext ctx = new TemplateContext(Map.of("ex", "http://example.org/"), vocab, null);

        RobotFormatCodec robot = new RobotFormatCodec();
        OttrFormatCodec ottr = new OttrFormatCodec();

        TemplateSourceInput robotInput = TemplateSourceInput.fromInlineText("proc.tsv", robotTsv, List.of());
        TemplateCompiler.Result robotCompiled = robot.compile(robotInput, ctx, 1000);
        assertTrue(robotCompiled.success());

        List<TemplateDiagnostic> diags = new ArrayList<>();
        Optional<PatternBundle> ir = robot.toPatternBundle(robotInput, ctx, diags);
        assertTrue(ir.isPresent(), "ROBOT -> IR failed: " + diags);

        TemplateEmission ottrEmitted = ottr.emit(ir.get(), ctx, EmitOptions.defaults());
        assertTrue(ottrEmitted.success(), "IR -> OTTR failed: " + ottrEmitted.diagnostics());

        TemplateCompiler.Result ottrCompiled = ottr.compile(
                TemplateSourceInput.fromInlineText("inst.stottr", ottrEmitted.instancesText(),
                        List.of(TemplateLibrarySource.fromInline("def.stottr", ottrEmitted.templateText()))),
                ctx, 1000);
        assertTrue(ottrCompiled.success(), "OTTR compile failed: " + ottrCompiled.diagnostics());
        assertEquals(robotCompiled.axiomTypeCounts().get("subclass_of"),
                ottrCompiled.axiomTypeCounts().get("subclass_of"));
        assertEquals(robotCompiled.axiomTypeCounts().get("annotation_assertion"),
                ottrCompiled.axiomTypeCounts().get("annotation_assertion"));
        assertTrue(ottrCompiled.generatedEntities().containsAll(robotCompiled.generatedEntities()));
    }

    @Test
    void emitsUpstreamRobotCanonicalEntityTypesAndSelfContainedPatternIrPrefixes() {
        PatternBundle propPattern = PatternBundle.fromMap(Map.of(
                "id", "ObjectPropertyPattern",
                "parameters", List.of(
                        Map.of("name", "prop", "type", "owl:ObjectProperty", "required", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true),
                        Map.of("name", "sup", "type", "owl:ObjectProperty", "required", true)),
                "entities", List.of(Map.of(
                        "role", "entity", "type", "object_property",
                        "iri", "{{prop}}", "label", "{{label}}", "label_lang", "en-us")),
                "axioms", List.of(Map.of(
                        "axiom_type", "sub_object_property_of",
                        "property", "{{@entity}}", "super_property", "{{sup}}")),
                "instances", List.of(Map.of(
                        "prop", "ex:hasPart", "label", "has part", "sup", "ex:partRelation"))));

        TemplateContext ctx = TemplateContext.of(Map.of(
                "ex", "http://example.org/",
                "unused", "http://unused.example.org/"));

        // 1. ROBOT emits canonical "object property" + "AL rdfs:label@en-us" with no '#' comment rows
        RobotFormatCodec robot = new RobotFormatCodec();
        TemplateEmission emittedRobot = robot.emit(propPattern, ctx, EmitOptions.defaults());
        assertTrue(emittedRobot.success(), () -> emittedRobot.diagnostics().toString());
        assertFalse(emittedRobot.templateText().startsWith("#"));
        assertTrue(emittedRobot.templateText().contains("\tobject property\t"));
        assertTrue(emittedRobot.templateText().contains("AL rdfs:label@en-us"));

        TemplateCompiler.Result compiledRobot = robot.compile(
                TemplateSourceInput.fromInlineText("prop.tsv", emittedRobot.templateText(), List.of()),
                ctx, 1000);
        assertTrue(compiledRobot.success(), () -> compiledRobot.diagnostics().toString());
        assertEquals(1, compiledRobot.axiomTypeCounts().get("sub_object_property_of"));

        // Round-trip ROBOT -> Pattern IR preserves label + label_lang
        List<TemplateDiagnostic> diags = new ArrayList<>();
        Optional<PatternBundle> fromRobot = robot.toPatternBundle(
                TemplateSourceInput.fromInlineText("prop.tsv", emittedRobot.templateText(), List.of()),
                ctx, diags);
        assertTrue(fromRobot.isPresent(), () -> diags.toString());
        assertEquals("en-us", fromRobot.get().entities().get(0).labelLang());
    }

    @Test
    void stOttrWithORdfTypeConvertsLosslesslyToPatternIrAndRobot() {
        String stottr = """
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix o-rdfs: <http://tpl.ottr.xyz/rdfs/0.2/> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ex: <https://example.org/demo#> .

                ex:Artifact [ owl:Class ?c, rdfs:Literal ?lbl, owl:Class ?parent ] :: {
                  o-rdf:Type(?c, owl:Class),
                  o-rdfs:Label(?c, ?lbl),
                  ax:SubClassOf(?c, ?parent)
                } .

                ex:Artifact(ex:Cell, "Cell", ex:Device) .
                """;
        TemplateContext ctx = TemplateContext.of(Map.of("ex", "https://example.org/demo#"));
        OttrFormatCodec ottr = new OttrFormatCodec();
        RobotFormatCodec robot = new RobotFormatCodec();
        List<TemplateDiagnostic> diags = new ArrayList<>();
        Optional<PatternBundle> bundle = ottr.toPatternBundle(
                TemplateSourceInput.fromInlineText("artifact.stottr", stottr, List.of()), ctx, diags);
        assertTrue(bundle.isPresent(), () -> diags.toString());
        assertEquals(1, bundle.get().entities().size());
        assertEquals("class", bundle.get().entities().get(0).entityType());

        TemplateEmission emitted = robot.emit(bundle.get(), ctx, EmitOptions.defaults());
        assertTrue(emitted.success(), () -> emitted.diagnostics().toString());
        assertTrue(emitted.templateText().contains("ex:Cell"));
    }
}
