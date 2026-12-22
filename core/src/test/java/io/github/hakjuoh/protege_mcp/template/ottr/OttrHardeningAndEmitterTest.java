package io.github.hakjuoh.protege_mcp.template.ottr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.codec.EmitOptions;
import io.github.hakjuoh.protege_mcp.template.codec.OntologyVocabularyContext;
import io.github.hakjuoh.protege_mcp.template.codec.OttrFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateContext;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateEmission;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;

class OttrHardeningAndEmitterTest {

    @Test
    void parsesAnnotationsBaseAndBareSignatures() {
        String lib = """
                @base <http://example.org/base/> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix meta: <http://example.org/meta#> .

                :NamedTerm[ owl:Class ?c, ? xsd:string ?lbl ] .
                :NamedTerm[ owl:Class ?c, ? xsd:string ?lbl ]
                    @@meta:Author("tester"),
                    @@meta:Version("1") :: {
                    o-rdf:Type(?c, owl:Class),
                    ax:SubClassOf(?c, :RootClass),
                    ottr:Triple(?c, rdfs:label, ?lbl)
                } .
                """;
        String inst = """
                @base <http://example.org/base/> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                :NamedTerm(:Widget, "Widget") .
                :NamedTerm(:Gadget, ottr:none) .
                """;

        OttrFormatCodec codec = new OttrFormatCodec();
        TemplateSourceInput input = TemplateSourceInput.fromInlineText("inst.stottr", inst,
                List.of(TemplateLibrarySource.fromInline("lib.stottr", lib)));
        TemplateCompiler.Result result = codec.compile(input, TemplateContext.of(Map.of()), 1000);

        assertTrue(result.success(), "Expected success: " + result.diagnostics());
        assertEquals(2, result.rowCount());
        assertEquals(2, result.axiomTypeCounts().get("subclass_of"));
        assertEquals(1, result.axiomTypeCounts().get("annotation_assertion"));
        assertTrue(result.generatedEntities().contains("http://example.org/base/Widget"));
        assertTrue(result.generatedEntities().contains("http://example.org/base/Gadget"));
    }

    @Test
    void rejectsMismatchedBareSignature() {
        String src = """
                @prefix ex: <http://example.org/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                ex:T[ owl:Class ?a, owl:Class ?b ] .
                ex:T[ owl:Class ?a ] :: { ax:SubClassOf(?a, owl:Thing) } .
                ex:T(ex:A) .
                """;
        OttrFormatCodec codec = new OttrFormatCodec();
        TemplateCompiler.Result result = codec.compile(
                TemplateSourceInput.fromInlineText("bad.stottr", src, List.of()),
                TemplateContext.of(Map.of()), 1000);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream().anyMatch(d -> "signature_mismatch".equals(d.code())));
    }

    @Test
    void usesActiveOntologyVocabularyContextWithoutRedundantDeclarations() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/ont"));
        OWLDataFactory df = mgr.getOWLDataFactory();
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLObjectProperty(IRI.create("http://example.org/hasInput"))));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create("http://example.org/Material"))));

        // Note: template does NOT re-declare ex:hasInput or ex:Material — only uses them in raw restriction triples!
        String stottr = """
                @prefix ex: <http://example.org/> .
                @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .

                ex:ProcessTpl[ owl:Class ?p, owl:Class ?mat ] :: {
                    o-rdf:Type(?p, owl:Class),
                    ottr:Triple(_:r, rdf:type, owl:Restriction),
                    ottr:Triple(_:r, owl:onProperty, ex:hasInput),
                    ottr:Triple(_:r, owl:someValuesFrom, ?mat),
                    ottr:Triple(?p, rdfs:subClassOf, _:r)
                } .
                ex:ProcessTpl(ex:Milling, ex:Material) .
                """;

        OttrFormatCodec codec = new OttrFormatCodec();
        TemplateContext ctx = TemplateContext.of(Map.of("ex", "http://example.org/"), ont);
        TemplateCompiler.Result result = codec.compile(
                TemplateSourceInput.fromInlineText("proc.stottr", stottr, List.of()), ctx, 1000);

        assertTrue(result.success(), "Expected success with vocabulary context: " + result.diagnostics());
        assertEquals(1, result.axiomTypeCounts().get("subclass_of"));
        // Only ex:Milling should be emitted as a declaration, NOT the pre-declared ex:hasInput or ex:Material!
        assertEquals(Set.of("http://example.org/Milling"), result.generatedEntities());
    }

    @Test
    void supportsExpandedOwl2AxiomsInRdfToOwl() {
        String stottr = """
                @prefix ex: <http://example.org/> .
                @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix o-owl-dec: <http://tpl.ottr.xyz/owl/declaration/0.1/> .

                o-owl-dec:Class(ex:A, "Class A", none, none, none) .
                o-rdf:Type(ex:B, owl:Class) .
                o-rdf:Type(ex:C, owl:Class) .
                o-rdf:Type(ex:p, owl:ObjectProperty) .
                o-rdf:Type(ex:q, owl:ObjectProperty) .
                o-rdf:Type(ex:r, owl:ObjectProperty) .
                ottr:Triple(ex:A, owl:disjointUnionOf, (ex:B, ex:C)) .
                ax:SubObjectPropertyOfChain(ex:r, (ex:p, ex:q)) .
                ax:HasKey(ex:A, (ex:p)) .
                """;

        OttrFormatCodec codec = new OttrFormatCodec();
        TemplateCompiler.Result result = codec.compile(
                TemplateSourceInput.fromInlineText("owl2.stottr", stottr, List.of()),
                TemplateContext.of(Map.of()), 1000);

        assertTrue(result.success(), "Expected success: " + result.diagnostics());
        assertEquals(1, result.axiomTypeCounts().get("disjoint_union"));
        assertEquals(1, result.axiomTypeCounts().get("sub_property_chain_of"));
        assertEquals(1, result.axiomTypeCounts().get("has_key"));
        assertEquals(1, result.axiomTypeCounts().get("annotation_assertion"));
    }

    @Test
    void emitsStrictLutraStOttrAndRoundTripsWithExternalLibraryAndTabularSheet() {
        PatternBundle bundle = PatternBundle.fromMap(Map.of(
                "id", "ManufacturingProcess",
                "prefixes", Map.of("ex", "http://example.org/", "skos", "http://www.w3.org/2004/02/skos/core#"),
                "parameters", List.of(
                        Map.of("name", "proc", "type", "owl:Class", "required", true, "non_blank", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true),
                        Map.of("name", "input", "type", "owl:Class", "required", true),
                        Map.of("name", "def", "type", "xsd:string", "required", false)),
                "entities", List.of(Map.of(
                        "role", "process",
                        "type", "class",
                        "iri", "{{proc}}",
                        "label", "{{label}}",
                        "annotations", List.of(Map.of("property", "skos:definition", "value", "{{def}}")))),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super", "ex:Process"),
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super",
                                "ex:hasInput some {{input}}")),
                "instances", List.of(
                        Map.of("proc", "ex:Milling", "label", "Milling", "input", "ex:Steel",
                                "def", "Machining process."),
                        Map.of("proc", "ex:Welding", "label", "Welding", "input", "ex:Aluminum"))));

        OttrFormatCodec codec = new OttrFormatCodec();
        OntologyVocabularyContext vocab = OntologyVocabularyContext.of(
                Map.of(
                        "http://example.org/hasInput", Set.of("object_property"),
                        "http://example.org/Process", Set.of("class"),
                        "http://example.org/Steel", Set.of("class"),
                        "http://example.org/Aluminum", Set.of("class")),
                "http://example.org/");
        TemplateContext ctx = new TemplateContext(Map.of("ex", "http://example.org/"), vocab, null);

        // 1. Standard library + split stOTTR instances
        TemplateEmission emitted = codec.emit(bundle, ctx, EmitOptions.defaults());
        assertTrue(emitted.success(), "Expected emit success: " + emitted.diagnostics());
        assertTrue(emitted.templateText().contains("ax:SubClassOf"));
        assertTrue(emitted.templateText().contains("rstr:ObjectSomeValuesFrom"));
        assertNotNull(emitted.instancesText());
        assertTrue(emitted.instancesText().contains("ex:Milling"));
        assertTrue(emitted.instancesText().contains("none"));

        TemplateCompiler.Result roundTrip = codec.compile(
                TemplateSourceInput.fromInlineText("instances.stottr", emitted.instancesText(),
                        List.of(TemplateLibrarySource.fromInline("lib.stottr", emitted.templateText()))),
                ctx, 1000);
        assertTrue(roundTrip.success(), "Expected round-trip compile success: " + roundTrip.diagnostics());
        assertEquals(2, roundTrip.rowCount());
        assertEquals(4, roundTrip.axiomTypeCounts().get("subclass_of"));
        assertEquals(3, roundTrip.axiomTypeCounts().get("annotation_assertion")); // 2 labels + 1 definition

        // 2. Self-contained single-file mode (no standard library prefixes required)
        TemplateEmission selfContained = codec.emit(bundle, ctx,
                new EmitOptions(EmitOptions.OTTR_SELF_CONTAINED, false, EmitOptions.INSTANCES_STOTTR, "tsv", "yaml"));
        assertTrue(selfContained.success());
        assertFalse(selfContained.templateText().contains("rstr:"));
        TemplateCompiler.Result selfRt = codec.compile(
                TemplateSourceInput.fromInlineText("all.stottr", selfContained.templateText(), List.of()),
                ctx, 1000);
        assertTrue(selfRt.success(), "Self-contained round-trip failed: " + selfRt.diagnostics());
        assertEquals(roundTrip.axiomTypeCounts().get("subclass_of"), selfRt.axiomTypeCounts().get("subclass_of"));
        assertEquals(roundTrip.axiomTypeCounts().get("annotation_assertion"),
                selfRt.axiomTypeCounts().get("annotation_assertion"));

        // 3. Tabular OTTR instance sheet paired with external .stottr library
        TemplateEmission tabular = codec.emit(bundle, ctx,
                new EmitOptions(EmitOptions.OTTR_STANDARD_LIBRARY, true, EmitOptions.INSTANCES_TABULAR, "tsv", "yaml"));
        assertTrue(tabular.success());
        assertNotNull(tabular.instancesText());
        TemplateCompiler.Result tabRt = codec.compile(
                TemplateSourceInput.fromBytes("rows.tsv", tabular.instancesText().getBytes(StandardCharsets.UTF_8),
                        List.of(TemplateLibrarySource.fromInline("lib.stottr", tabular.templateText()))),
                ctx, 1000);
        assertTrue(tabRt.success(), "Tabular round-trip failed: " + tabRt.diagnostics());
        assertEquals(roundTrip.operations(), tabRt.operations());
    }

    @Test
    void preservesLanguageTagsAndPrunesUnusedOrDuplicatePrefixes() throws Exception {
        PatternBundle bundle = PatternBundle.fromMap(Map.of(
                "id", "mllo:MetricPattern",
                "prefixes", Map.of(
                        "mllo", "https://example.org/mllo/",
                        "iof-av", "https://example.org/av/",
                        "iof-constr", "https://example.org/constr/",
                        "unused-pfx", "https://example.org/unused/"),
                "parameters", List.of(
                        Map.of("name", "id", "type", "owl:Class", "required", true, "non_blank", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true),
                        Map.of("name", "def", "type", "xsd:string", "required", true)),
                "entities", List.of(Map.of(
                        "role", "metric",
                        "type", "class",
                        "iri", "{{id}}",
                        "annotations", List.of(
                                Map.of("property", "rdfs:label", "value", "{{label}}", "lang", "en-US"),
                                Map.of("property", "iof-av:def", "value", "{{def}}", "lang", "en-us")))),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@metric}}", "super", "iof-constr:Metric")),
                "instances", List.of(
                        Map.of("id", "iof-constr:Accuracy", "label", "accuracy", "def", "fraction correct"))));

        OttrFormatCodec codec = new OttrFormatCodec();
        Map<String, String> noisyPrefixes = Map.of(
                "xml", "http://www.w3.org/XML/1998/namespace",
                "foaf", "http://xmlns.com/foaf/0.1/",
                "dc", "http://purl.org/dc/elements/1.1/",
                "mllo", "https://example.org/mllo/");
        OntologyVocabularyContext vocab = OntologyVocabularyContext.of(
                Map.of("https://example.org/constr/Metric", Set.of("class")),
                "https://example.org/mllo/");
        TemplateContext ctx = new TemplateContext(noisyPrefixes, vocab, null);

        TemplateEmission emitted = codec.emit(bundle, ctx, EmitOptions.defaults());
        assertTrue(emitted.success(), () -> "emit failed: " + emitted.diagnostics());
        // Language-tagged parameters upgraded to rdfs:Literal and instances carry @en-us
        assertTrue(emitted.templateText().contains("rdfs:Literal ?label"), emitted.templateText());
        assertTrue(emitted.templateText().contains("rdfs:Literal ?def"), emitted.templateText());
        assertTrue(emitted.instancesText().contains("\"accuracy\"@en-us"), emitted.instancesText());
        assertTrue(emitted.instancesText().contains("\"fraction correct\"@en-us"), emitted.instancesText());
        // Unused / duplicate prefixes omitted
        assertFalse(emitted.templateText().contains("@prefix xml:"), emitted.templateText());
        assertFalse(emitted.templateText().contains("@prefix foaf:"), emitted.templateText());
        assertFalse(emitted.templateText().contains("@prefix dc:"), emitted.templateText());
        assertFalse(emitted.templateText().contains("@prefix unused-pfx:"), emitted.templateText());
        assertFalse(emitted.templateText().contains("@prefix tpl:"), emitted.templateText());

        // Round-trip compile preserves @en-us language tags on annotation assertions
        TemplateCompiler.Result compiled = codec.compile(
                TemplateSourceInput.fromInlineText("inst.stottr", emitted.instancesText(),
                        List.of(TemplateLibrarySource.fromInline("def.stottr", emitted.templateText()))),
                ctx, 1000);
        assertTrue(compiled.success(), () -> "round-trip failed: " + compiled.diagnostics());
        long enUsCount = compiled.operations().stream()
                .filter(op -> "annotation_assertion".equals(op.get("axiom_type"))
                        && "en-us".equals(op.get("lang")))
                .count();
        assertEquals(2, enUsCount, () -> "ops=" + compiled.operations());
    }

    @Test
    void instantiatesDefinitionOnlyStOttrTemplateDirectlyViaBindingsAndHandlesZeroInstances() {
        String stottrDef = """
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
                @prefix o-rdfs: <http://tpl.ottr.xyz/rdfs/0.2/> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix rstr: <http://tpl.ottr.xyz/owl/restriction/0.1/> .
                @prefix ex: <https://example.org/ont/> .

                ex:encoded_algorithm[
                    ! owl:Class ?cls,
                    rdfs:Literal ?label,
                    rdfs:Literal ?definition,
                    owl:Class ?algorithm,
                    ? rdfs:Literal ?note
                ] :: {
                    o-rdf:Type(?cls, owl:Class),
                    o-rdfs:Label(?cls, ?label),
                    ottr:Triple(?cls, ex:definition, ?definition),
                    ottr:Triple(?cls, ex:note, ?note),
                    ax:SubClassOf(?cls, ex:EncodedAlgorithm),
                    rstr:ObjectSomeValuesFrom(_:r1, ex:prescribedBy, ?algorithm),
                    rstr:ObjectIntersectionOf(_:i2, (ex:EncodedAlgorithm, _:r1)),
                    ax:EquivalentClass(?cls, _:i2)
                } .
                """;
        OttrFormatCodec codec = new OttrFormatCodec();
        OntologyVocabularyContext vocab = OntologyVocabularyContext.of(
                Map.of(
                        "https://example.org/ont/EncodedAlgorithm", Set.of("class"),
                        "https://example.org/ont/prescribedBy", Set.of("object_property"),
                        "https://example.org/ont/definition", Set.of("annotation_property"),
                        "https://example.org/ont/note", Set.of("annotation_property")),
                "https://example.org/ont/");
        TemplateContext ctx = new TemplateContext(Map.of("ex", "https://example.org/ont/"), vocab, null);

        // 1. Definition-only stOTTR without bindings must NOT crash TurtleOntologyParser on empty output
        TemplateCompiler.Result noBindings = codec.compile(
                TemplateSourceInput.fromInlineText("def.stottr", stottrDef, List.of()), ctx, 1000);
        assertTrue(noBindings.success(), () -> "Expected clean 0-op result: " + noBindings.diagnostics());
        assertEquals(0, noBindings.operations().size());

        // 2. Definition-only stOTTR WITH bindings (mixing quoted @en-us literal and plain unquoted string)
        TemplateSourceInput withBindings = new TemplateSourceInput(
                "def.stottr",
                stottrDef.getBytes(StandardCharsets.UTF_8),
                null, null, List.of(),
                Map.of(
                        "cls", "ex:EncodedGradientBoosting",
                        "label", "\"encoded gradient boosting\"@en-us",
                        "definition", "encoded implementation of gradient boosting",
                        "algorithm", "ex:GradientBoosting"),
                null);
        TemplateCompiler.Result compiled = codec.compile(withBindings, ctx, 1000);
        assertTrue(compiled.success(), () -> "Bindings compile failed: " + compiled.diagnostics());
        assertEquals(1, compiled.rowCount());
        assertEquals(1, compiled.axiomTypeCounts().get("subclass_of"));
        assertEquals(1, compiled.axiomTypeCounts().get("equivalent_classes"));
        assertEquals(2, compiled.axiomTypeCounts().get("annotation_assertion"));
        assertTrue(compiled.operations().stream().anyMatch(op ->
                "annotation_assertion".equals(op.get("axiom_type"))
                        && "encoded gradient boosting".equals(op.get("value"))
                        && "en-us".equals(op.get("lang"))));
        assertTrue(compiled.operations().stream().anyMatch(op ->
                "annotation_assertion".equals(op.get("axiom_type"))
                        && "encoded implementation of gradient boosting".equals(op.get("value"))));
    }
}
