package io.github.hakjuoh.protege_mcp.template.verify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.owl.ModelingPatternExtractor;
import io.github.hakjuoh.protege_mcp.template.TemplateCompiler;
import io.github.hakjuoh.protege_mcp.template.TemplateToolService;
import io.github.hakjuoh.protege_mcp.template.codec.EmitOptions;
import io.github.hakjuoh.protege_mcp.template.codec.OttrFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.PatternIrFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.RobotFormatCodec;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateContext;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateEmission;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateLibrarySource;
import io.github.hakjuoh.protege_mcp.template.codec.TemplateSourceInput;
import io.github.hakjuoh.protege_mcp.template.ir.PatternBundle;

class TemplateMatcherAndVerifierTest {

    private static OWLOntology createSampleOntology() throws Exception {
        String ex = "http://example.org/";
        String skos = "http://www.w3.org/2004/02/skos/core#";
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology ont = mgr.createOntology(IRI.create(ex + "mllo-like"));
        OWLDataFactory df = mgr.getOWLDataFactory();

        OWLClass proc = df.getOWLClass(IRI.create(ex + "Process"));
        OWLClass mat = df.getOWLClass(IRI.create(ex + "Material"));
        OWLClass steel = df.getOWLClass(IRI.create(ex + "Steel"));
        OWLClass aluminum = df.getOWLClass(IRI.create(ex + "Aluminum"));
        OWLClass milling = df.getOWLClass(IRI.create(ex + "Milling"));
        OWLClass welding = df.getOWLClass(IRI.create(ex + "Welding"));
        OWLObjectProperty hasInput = df.getOWLObjectProperty(IRI.create(ex + "hasInput"));
        OWLAnnotationProperty skosDef = df.getOWLAnnotationProperty(IRI.create(skos + "definition"));

        for (OWLClass c : List.of(proc, mat, steel, aluminum, milling, welding)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasInput));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(skosDef));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(steel, mat));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(aluminum, mat));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(milling, proc));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(milling, df.getOWLObjectSomeValuesFrom(hasInput, steel)));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), milling.getIRI(), df.getOWLLiteral("Milling")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(skosDef, milling.getIRI(), df.getOWLLiteral("Cutting metal.")));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(welding, proc));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(welding, df.getOWLObjectSomeValuesFrom(hasInput, aluminum)));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), welding.getIRI(), df.getOWLLiteral("Welding")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(skosDef, welding.getIRI(), df.getOWLLiteral("Joining metal.")));
        return ont;
    }

    @Test
    @SuppressWarnings("unchecked")
    void modelingPatternExtractorSurfacesVariableFillersAndCompositeProfiles() throws Exception {
        OWLOntology ont = createSampleOntology();
        Map<String, Object> extracted = ModelingPatternExtractor.extract(ont, false);

        List<Map<String, Object>> varFillers = (List<Map<String, Object>>) extracted.get("variable_filler_patterns");
        assertEquals(1, varFillers.size());
        assertEquals("http://example.org/Process", varFillers.get(0).get("parent_iri"));
        assertEquals("http://example.org/hasInput", varFillers.get(0).get("property_iri"));
        assertEquals(2, varFillers.get(0).get("distinct_filler_count"));
        assertEquals(List.of("http://example.org/Material"), varFillers.get(0).get("filler_common_parents"));

        List<Map<String, Object>> composites = (List<Map<String, Object>>) extracted.get("composite_class_profiles");
        assertTrue(composites.stream().anyMatch(c ->
                "http://example.org/Process".equals(c.get("parent_iri"))
                        && Integer.valueOf(2).equals(c.get("support_count"))
                        && ((List<?>) c.get("annotation_properties")).contains("http://www.w3.org/2004/02/skos/core#definition")));
    }

    @Test
    void extractsExactInstancesEmitsOttrAndRobotAndVerifies100PercentRoundTripFidelity() throws Exception {
        OWLOntology ont = createSampleOntology();
        Map<String, String> prefixes = Map.of(
                "ex", "http://example.org/",
                "skos", "http://www.w3.org/2004/02/skos/core#");
        PatternBundle schema = PatternBundle.fromMap(Map.of(
                "id", "ProcessPattern",
                "prefixes", prefixes,
                "parameters", List.of(
                        Map.of("name", "proc", "type", "owl:Class", "required", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true),
                        Map.of("name", "input", "type", "owl:Class", "required", true),
                        Map.of("name", "def", "type", "xsd:string", "required", true)),
                "entities", List.of(Map.of(
                        "role", "process",
                        "type", "class",
                        "iri", "{{proc}}",
                        "label", "{{label}}",
                        "annotations", List.of(Map.of("property", "skos:definition", "value", "{{def}}")))),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super", "ex:Process"),
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super",
                                "ex:hasInput some {{input}}"))));

        TemplateOntologyMatcher.ExtractionResult matched = TemplateOntologyMatcher.extractInstances(
                ont, schema, prefixes, null, "ex:Process", false);
        assertEquals(2, matched.instances().size());
        assertEquals(2, matched.matchedEntities().size());
        assertTrue(matched.partialMatches().isEmpty());

        PatternBundle populated = schema.withInstances(matched.instances());
        TemplateContext ctx = TemplateContext.of(prefixes, ont);

        // Verify OTTR round-trip fidelity = 1.0 (zero missing, zero extra!)
        OttrFormatCodec ottr = new OttrFormatCodec();
        TemplateEmission ottrEmitted = ottr.emit(populated, ctx, EmitOptions.defaults());
        assertTrue(ottrEmitted.success(), () -> ottrEmitted.diagnostics().toString());
        TemplateCompiler.Result ottrCompiled = ottr.compile(
                TemplateSourceInput.fromInlineText("inst.stottr", ottrEmitted.instancesText(),
                        List.of(TemplateLibrarySource.fromInline("lib.stottr", ottrEmitted.templateText()))),
                ctx, 1000);
        assertTrue(ottrCompiled.success(), () -> ottrCompiled.diagnostics().toString());

        TemplateRoundTripVerifier.VerificationReport ottrReport =
                TemplateRoundTripVerifier.verify(ont, ottrCompiled.operations());
        assertEquals(2, ottrReport.verifiedEntities());
        assertEquals(8, ottrReport.matchedAxioms());
        assertTrue(ottrReport.missingInTemplate().isEmpty(), () -> "Missing: " + ottrReport.missingInTemplate());
        assertTrue(ottrReport.extraInTemplate().isEmpty(), () -> "Extra: " + ottrReport.extraInTemplate());
        assertEquals(1.0, ottrReport.fidelityRatio());
        assertFalse(ottrReport.reviewRequired());

        // Verify ROBOT round-trip fidelity = 1.0 as well!
        RobotFormatCodec robot = new RobotFormatCodec();
        TemplateEmission robotEmitted = robot.emit(populated, ctx, EmitOptions.defaults());
        assertTrue(robotEmitted.success(), () -> robotEmitted.diagnostics().toString());
        TemplateCompiler.Result robotCompiled = robot.compile(
                TemplateSourceInput.fromInlineText("out.tsv", robotEmitted.templateText(), List.of()),
                ctx, 1000);
        assertTrue(robotCompiled.success(), () -> robotCompiled.diagnostics().toString());

        TemplateRoundTripVerifier.VerificationReport robotReport =
                TemplateRoundTripVerifier.verify(ont, robotCompiled.operations());
        assertEquals(8, robotReport.matchedAxioms());
        assertEquals(1.0, robotReport.fidelityRatio());
        assertFalse(robotReport.reviewRequired());

        // Verify Pattern IR round-trip fidelity = 1.0 as well (including slot labels, annotations,
        // and prefix expansion in super/classes when entities already exist in the active ontology)!
        PatternIrFormatCodec patternIr = new PatternIrFormatCodec();
        TemplateEmission irEmitted = patternIr.emit(populated, ctx, EmitOptions.defaults());
        assertTrue(irEmitted.success(), () -> irEmitted.diagnostics().toString());
        TemplateCompiler.Result irCompiled = patternIr.compile(
                TemplateSourceInput.fromInlineText("out.yaml", irEmitted.templateText(), List.of()),
                ctx, 1000);
        assertTrue(irCompiled.success(), () -> irCompiled.diagnostics().toString());

        TemplateRoundTripVerifier.VerificationReport irReport =
                TemplateRoundTripVerifier.verify(ont, irCompiled.operations());
        assertEquals(2, irReport.verifiedEntities());
        assertEquals(8, irReport.matchedAxioms());
        assertTrue(irReport.missingInTemplate().isEmpty(), () -> "Missing: " + irReport.missingInTemplate());
        assertTrue(irReport.extraInTemplate().isEmpty(), () -> "Extra: " + irReport.extraInTemplate());
        assertTrue(irReport.buildErrors().isEmpty(), () -> "Build errors: " + irReport.buildErrors());
        assertEquals(1.0, irReport.fidelityRatio());
        assertFalse(irReport.reviewRequired());
    }

    @Test
    void verifierPenalizesFidelityWhenAxiomBuildFails() throws Exception {
        OWLOntology ont = createSampleOntology();
        List<Map<String, Object>> badOps = List.of(
                Map.of("op", "add", "axiom_type", "subclass_of",
                        "sub", "http://example.org/Milling",
                        "super", "undeclared_prefix:Process"));
        TemplateRoundTripVerifier.VerificationReport report =
                TemplateRoundTripVerifier.verify(ont, badOps);
        assertEquals(1, report.buildErrors().size());
        assertEquals(0, report.matchedAxioms());
        assertEquals(0.0, report.fidelityRatio());
        assertTrue(report.reviewRequired());
    }

    @Test
    void patternIrRoundTripsNestedExpressionsWithPropertyVarsAndRejectsMissingAxiomType() throws Exception {
        String ex = "http://example.org/";
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology ont = mgr.createOntology(IRI.create(ex + "nested-ir"));
        OWLDataFactory df = mgr.getOWLDataFactory();

        OWLClass algRoot = df.getOWLClass(IRI.create(ex + "TrainingAlgorithm"));
        OWLClass encAlg = df.getOWLClass(IRI.create(ex + "EncodedAlgorithm"));
        OWLClass trainProc = df.getOWLClass(IRI.create(ex + "TrainingProcess"));
        OWLClass clusterAlg = df.getOWLClass(IRI.create(ex + "ClusteringAlgorithm"));
        OWLClass clusterModel = df.getOWLClass(IRI.create(ex + "ClusteringModel"));
        OWLObjectProperty prescribes = df.getOWLObjectProperty(IRI.create(ex + "prescribes"));
        OWLObjectProperty executedIn = df.getOWLObjectProperty(IRI.create(ex + "isExecutedIn"));
        OWLObjectProperty hasOutput = df.getOWLObjectProperty(IRI.create(ex + "hasOutput"));

        for (OWLClass c : List.of(algRoot, encAlg, trainProc, clusterAlg, clusterModel)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        for (OWLObjectProperty p : List.of(prescribes, executedIn, hasOutput)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(p));
        }
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(clusterAlg, algRoot));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(clusterAlg,
                df.getOWLObjectAllValuesFrom(prescribes,
                        df.getOWLObjectIntersectionOf(encAlg,
                                df.getOWLObjectSomeValuesFrom(executedIn,
                                        df.getOWLObjectIntersectionOf(trainProc,
                                                df.getOWLObjectSomeValuesFrom(hasOutput, clusterModel)))))));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), clusterAlg.getIRI(), df.getOWLLiteral("clustering algorithm", "en-us")));

        Map<String, String> prefixes = Map.of("ex", ex);
        PatternBundle schema = PatternBundle.fromMap(Map.of(
                "id", "ml_training_algorithm",
                "prefixes", prefixes,
                "parameters", List.of(
                        Map.of("name", "id", "type", "owl:Class", "required", true),
                        Map.of("name", "label", "type", "xsd:string", "required", false),
                        Map.of("name", "rel", "type", "owl:ObjectProperty", "required", true),
                        Map.of("name", "model", "type", "owl:Class", "required", true)),
                "entities", List.of(Map.of(
                        "role", "entity", "type", "class",
                        "iri", "{{id}}", "label", "{{label}}", "label_lang", "en-us")),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@entity}}", "super", "ex:TrainingAlgorithm"),
                        Map.of("axiom_type", "subclass_of", "sub", "{{@entity}}",
                                "super", "ex:prescribes only (ex:EncodedAlgorithm and (ex:isExecutedIn some (ex:TrainingProcess and ({{rel}} some {{model}}))))"))));

        TemplateToolService.ExportResult exported = TemplateToolService.export(
                TemplateSourceInput.fromBundle("<inline>", schema, Map.of(), null),
                null, "pattern_ir", TemplateContext.of(prefixes, ont), EmitOptions.defaults(),
                List.of(), "ex:TrainingAlgorithm", false, true, true,
                null, null, null, null, null, false);
        assertTrue(exported.exported());
        @SuppressWarnings("unchecked")
        Map<String, Object> verification = (Map<String, Object>) exported.response().get("verification");
        assertEquals(1, verification.get("verified_entities"), () -> String.valueOf(verification));
        assertEquals(3, verification.get("matched_axioms"), () -> String.valueOf(verification));
        assertEquals(0, verification.get("missing_in_template_count"), () -> String.valueOf(verification));
        assertEquals(0, verification.get("extra_in_template_count"), () -> String.valueOf(verification));
        assertEquals(1.0, ((Number) verification.get("fidelity_ratio")).doubleValue(), 0.0001);
        assertEquals(Boolean.TRUE, verification.get("single_entity_verified"));
        assertEquals(Boolean.TRUE, verification.get("review_required"));
        assertEquals(Boolean.TRUE, exported.response().get("review_required"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> singleDiags = (List<Map<String, Object>>) exported.response().get("diagnostics");
        assertTrue(singleDiags.stream().anyMatch(d -> "single_entity_pattern".equals(d.get("code"))
                && "warning".equals(d.get("severity"))), () -> String.valueOf(singleDiags));

        // Malformed axiom missing 'axiom_type' (e.g. using 'type' instead) must fail cleanly.
        PatternBundle badSchema = PatternBundle.fromMap(Map.of(
                "id", "bad_pattern",
                "prefixes", prefixes,
                "parameters", List.of(Map.of("name", "id", "type", "owl:Class", "required", true)),
                "entities", List.of(Map.of("role", "entity", "type", "class", "iri", "{{id}}")),
                "axioms", List.of(Map.of("type", "sub_class_of", "sub", "{{@entity}}", "super", "ex:TrainingAlgorithm"))));
        TemplateToolService.ExportResult badExport = TemplateToolService.export(
                TemplateSourceInput.fromBundle("<inline>", badSchema, Map.of(), null),
                null, "pattern_ir", TemplateContext.of(prefixes, ont), EmitOptions.defaults(),
                List.of(), "ex:TrainingAlgorithm", false, true, true,
                null, null, null, null, null, false);
        assertFalse(badExport.exported());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> badDiags = (List<Map<String, Object>>) badExport.response().get("diagnostics");
        assertTrue(badDiags.stream().anyMatch(d -> "missing_axiom_type".equals(d.get("code"))),
                () -> String.valueOf(badDiags));
    }

    @Test
    void verifierReportsMissingAndExtraAxiomsWhenTemplateDrifts() throws Exception {
        OWLOntology ont = createSampleOntology();
        Map<String, String> prefixes = Map.of("ex", "http://example.org/");
        // Omit skos:definition and add an extra rdfs:comment -> verifier must report both!
        String robotTsv = """
                # prefix ex: <http://example.org/>
                ID\tLabel\tParent\tInput\tComment
                ID\tLABEL\tSC %\tSC ex:hasInput some %\tA rdfs:comment
                ex:Milling\tMilling\tex:Process\tex:Steel\tExtra note
                """;
        RobotFormatCodec robot = new RobotFormatCodec();
        TemplateCompiler.Result compiled = robot.compile(
                TemplateSourceInput.fromInlineText("drift.tsv", robotTsv, List.of()),
                TemplateContext.of(prefixes, ont), 1000);
        assertTrue(compiled.success());

        TemplateRoundTripVerifier.VerificationReport report =
                TemplateRoundTripVerifier.verify(ont, compiled.operations());
        assertEquals(1, report.verifiedEntities());
        assertEquals(3, report.matchedAxioms());
        assertEquals(1, report.missingInTemplate().size());
        assertEquals(1, report.extraInTemplate().size());
        assertTrue(report.reviewRequired());
        assertEquals(0.6, report.fidelityRatio());
    }

    @Test
    void extractsEquivalentClassesAndDeepNestedMultiParamExpressions() throws Exception {
        String ex = "http://example.org/";
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology ont = mgr.createOntology(IRI.create(ex + "nested-patterns"));
        OWLDataFactory df = mgr.getOWLDataFactory();

        OWLClass encodedAlg = df.getOWLClass(IRI.create(ex + "EncodedAlgorithm"));
        OWLClass algA = df.getOWLClass(IRI.create(ex + "AlgorithmA"));
        OWLClass algB = df.getOWLClass(IRI.create(ex + "AlgorithmB"));
        OWLClass encA = df.getOWLClass(IRI.create(ex + "EncodedAlgorithmA"));
        OWLClass encB = df.getOWLClass(IRI.create(ex + "EncodedAlgorithmB"));
        OWLClass trainAlg = df.getOWLClass(IRI.create(ex + "TrainingAlgorithm"));
        OWLClass trainProc = df.getOWLClass(IRI.create(ex + "TrainingProcess"));
        OWLClass trainA = df.getOWLClass(IRI.create(ex + "TrainAlgA"));
        OWLClass trainB = df.getOWLClass(IRI.create(ex + "TrainAlgB"));
        OWLClass modelA = df.getOWLClass(IRI.create(ex + "ModelA"));
        OWLClass modelB = df.getOWLClass(IRI.create(ex + "ModelB"));
        OWLObjectProperty prescribedBy = df.getOWLObjectProperty(IRI.create(ex + "prescribedBy"));
        OWLObjectProperty prescribes = df.getOWLObjectProperty(IRI.create(ex + "prescribes"));
        OWLObjectProperty executedIn = df.getOWLObjectProperty(IRI.create(ex + "isExecutedIn"));
        OWLObjectProperty hasOutput = df.getOWLObjectProperty(IRI.create(ex + "hasOutput"));
        OWLObjectProperty hasPart = df.getOWLObjectProperty(IRI.create(ex + "hasParticipant"));

        for (OWLClass c : List.of(encodedAlg, algA, algB, encA, encB, trainAlg, trainProc, trainA, trainB, modelA, modelB)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        for (OWLObjectProperty p : List.of(prescribedBy, prescribes, executedIn, hasOutput, hasPart)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(p));
        }

        // Pattern 1: EquivalentTo EncodedAlgorithm and (prescribedBy some ?alg)
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(encA, encodedAlg));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(encA,
                df.getOWLObjectIntersectionOf(encodedAlg, df.getOWLObjectSomeValuesFrom(prescribedBy, algA))));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), encA.getIRI(), df.getOWLLiteral("Encoded A", "en-us")));

        // encB omits explicit SubClassOf and only asserts EquivalentTo intersection — should still be discovered!
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(encB,
                df.getOWLObjectIntersectionOf(df.getOWLObjectSomeValuesFrom(prescribedBy, algB), encodedAlg)));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), encB.getIRI(), df.getOWLLiteral("Encoded B", "en-us")));

        // Pattern 2: 4-level nested SubClassOf with BOTH property and class placeholders
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(trainA, trainAlg));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(trainA,
                df.getOWLObjectAllValuesFrom(prescribes,
                        df.getOWLObjectIntersectionOf(encodedAlg,
                                df.getOWLObjectSomeValuesFrom(executedIn,
                                        df.getOWLObjectIntersectionOf(trainProc,
                                                df.getOWLObjectSomeValuesFrom(hasOutput, modelA)))))));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(trainB, trainAlg));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(trainB,
                df.getOWLObjectAllValuesFrom(prescribes,
                        df.getOWLObjectIntersectionOf(encodedAlg,
                                df.getOWLObjectSomeValuesFrom(executedIn,
                                        df.getOWLObjectIntersectionOf(
                                                df.getOWLObjectSomeValuesFrom(hasPart, modelB), trainProc))))));

        Map<String, String> prefixes = Map.of("ex", ex);

        // Verify EquivalentClasses extraction
        PatternBundle eqSchema = PatternBundle.fromMap(Map.of(
                "id", "encoded_algorithm",
                "prefixes", prefixes,
                "parameters", List.of(
                        Map.of("name", "cls", "type", "owl:Class", "required", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true),
                        Map.of("name", "algorithm", "type", "owl:Class", "required", true)),
                "entities", List.of(Map.of(
                        "role", "entity", "type", "class",
                        "iri", "{{cls}}", "label", "{{label}}", "label_lang", "en-us")),
                "axioms", List.of(
                        Map.of("axiom_type", "equivalent_classes",
                                "classes", List.of("{{@entity}}",
                                        "ex:EncodedAlgorithm and (ex:prescribedBy some {{algorithm}})")))));

        TemplateOntologyMatcher.ExtractionResult eqMatched = TemplateOntologyMatcher.extractInstances(
                ont, eqSchema, prefixes, null, "ex:EncodedAlgorithm", false);
        assertEquals(2, eqMatched.instances().size(), () -> "Summary: " + eqMatched.summaryMap());
        assertTrue(eqMatched.instances().stream().anyMatch(r ->
                (ex + "EncodedAlgorithmA").equals(r.get("cls"))
                        && (ex + "AlgorithmA").equals(r.get("algorithm"))));
        assertTrue(eqMatched.instances().stream().anyMatch(r ->
                (ex + "EncodedAlgorithmB").equals(r.get("cls"))
                        && (ex + "AlgorithmB").equals(r.get("algorithm"))));

        // Verify 4-level nested expression with property + class placeholders
        PatternBundle nestedSchema = PatternBundle.fromMap(Map.of(
                "id", "ml_training_algorithm",
                "prefixes", prefixes,
                "parameters", List.of(
                        Map.of("name", "cls", "type", "owl:Class", "required", true),
                        Map.of("name", "model_relation", "type", "owl:ObjectProperty", "required", true),
                        Map.of("name", "model", "type", "owl:Class", "required", true)),
                "entities", List.of(Map.of("role", "entity", "type", "class", "iri", "{{cls}}")),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@entity}}", "super", "ex:TrainingAlgorithm"),
                        Map.of("axiom_type", "subclass_of", "sub", "{{@entity}}",
                                "super", "ex:prescribes only (ex:EncodedAlgorithm and (ex:isExecutedIn some (ex:TrainingProcess and ({{model_relation}} some {{model}}))))"))));

        TemplateOntologyMatcher.ExtractionResult nestedMatched = TemplateOntologyMatcher.extractInstances(
                ont, nestedSchema, prefixes, null, "ex:TrainingAlgorithm", false);
        assertEquals(2, nestedMatched.instances().size(), () -> "Summary: " + nestedMatched.summaryMap());
        assertTrue(nestedMatched.instances().stream().anyMatch(r ->
                (ex + "TrainAlgA").equals(r.get("cls"))
                        && (ex + "hasOutput").equals(r.get("model_relation"))
                        && (ex + "ModelA").equals(r.get("model"))));
        assertTrue(nestedMatched.instances().stream().anyMatch(r ->
                (ex + "TrainAlgB").equals(r.get("cls"))
                        && (ex + "hasParticipant").equals(r.get("model_relation"))
                        && (ex + "ModelB").equals(r.get("model"))));
    }

    @Test
    void batchExportPrevalidatesAllDestinationsAtomicallySupportsOverwriteAndReportsPartialCounts(
            @TempDir Path projectRoot) throws Exception {
        OWLOntology ont = createSampleOntology();
        Map<String, String> prefixes = Map.of(
                "ex", "http://example.org/",
                "skos", "http://www.w3.org/2004/02/skos/core#");
        PatternBundle schema = PatternBundle.fromMap(Map.of(
                "id", "ProcessPattern",
                "prefixes", prefixes,
                "parameters", List.of(
                        Map.of("name", "proc", "type", "owl:Class", "required", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true),
                        Map.of("name", "input", "type", "owl:Class", "required", true),
                        Map.of("name", "def", "type", "xsd:string", "required", true)),
                "entities", List.of(Map.of(
                        "role", "process", "type", "class",
                        "iri", "{{proc}}", "label", "{{label}}",
                        "annotations", List.of(Map.of("property", "skos:definition", "value", "{{def}}")))),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super", "ex:Process"),
                        Map.of("axiom_type", "subclass_of", "sub", "{{@process}}", "super", "ex:hasInput some {{input}}"))));

        TemplateContext ctx = TemplateContext.of(prefixes, ont);
        TemplateSourceInput src = TemplateSourceInput.fromBundle("<inline>", schema, Map.of(), null);

        // Pre-create ONLY the 3rd target file to verify that 1st and 2nd targets are NOT written on conflict!
        Path templatesDir = projectRoot.resolve("templates");
        Files.createDirectories(templatesDir);
        Path ottrPath = templatesDir.resolve("proc.stottr");
        Path ottrInstPath = templatesDir.resolve("proc.instances.stottr");
        Path robotPath = templatesDir.resolve("proc.robot.tsv");
        Path yamlPath = templatesDir.resolve("proc.pattern.yaml");
        Files.writeString(yamlPath, "existing-yaml");

        List<TemplateToolService.ExportTarget> targets = List.of(
                new TemplateToolService.ExportTarget("ottr", EmitOptions.defaults(),
                        "templates/proc.stottr", ottrPath, "templates/proc.instances.stottr", ottrInstPath),
                new TemplateToolService.ExportTarget("robot", EmitOptions.defaults(),
                        "templates/proc.robot.tsv", robotPath, null, null),
                new TemplateToolService.ExportTarget("pattern_ir", EmitOptions.defaults(),
                        "templates/proc.pattern.yaml", yamlPath, null, null));

        TemplateToolService.ArtifactExistsException ex = assertThrows(
                TemplateToolService.ArtifactExistsException.class,
                () -> TemplateToolService.exportBatch(
                        src, null, targets, ctx, List.of(), "ex:Process", false, true, true, projectRoot, false));
        assertEquals(Boolean.TRUE, ex.details().get("effects_prevented"));
        assertEquals(List.of("templates/proc.pattern.yaml"), ex.details().get("existing_paths"));
        // Atomic pre-validation guarantee: earlier targets in the batch MUST NOT have been written!
        assertFalse(Files.exists(ottrPath));
        assertFalse(Files.exists(ottrInstPath));
        assertFalse(Files.exists(robotPath));
        assertEquals("existing-yaml", Files.readString(yamlPath));

        // Now pass overwrite=true -> all 4 files written and existing yaml replaced!
        TemplateToolService.ExportResult overwritten = TemplateToolService.exportBatch(
                src, null, targets, ctx, List.of(), "ex:Process", false, true, true, projectRoot, true);
        assertTrue(overwritten.exported());
        assertEquals(3, overwritten.response().get("exported_count"));
        assertEquals(0, overwritten.response().get("failed_count"));
        assertTrue(Files.exists(ottrPath));
        assertTrue(Files.exists(ottrInstPath));
        assertTrue(Files.exists(robotPath));
        assertTrue(Files.readString(yamlPath).contains("ProcessPattern"));

        // Partial capability batch: 2-placeholder class expression succeeds in OTTR & Pattern IR,
        // fails closed in ROBOT -> top-level exported=true, exported_count=2, failed_count=1, review_required=true.
        PatternBundle multiParam = PatternBundle.fromMap(Map.of(
                "id", "TwoVarPattern",
                "prefixes", prefixes,
                "parameters", List.of(
                        Map.of("name", "cls", "type", "owl:Class", "required", true),
                        Map.of("name", "rel", "type", "owl:ObjectProperty", "required", true),
                        Map.of("name", "filler", "type", "owl:Class", "required", true)),
                "entities", List.of(Map.of("role", "entity", "type", "class", "iri", "{{cls}}")),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@entity}}",
                                "super", "{{rel}} some {{filler}}")),
                "instances", List.of(Map.of(
                        "cls", "ex:Milling", "rel", "ex:hasInput", "filler", "ex:Steel"))));
        List<TemplateToolService.ExportTarget> partialTargets = List.of(
                new TemplateToolService.ExportTarget("ottr", EmitOptions.defaults(),
                        "templates/twovar.stottr", templatesDir.resolve("twovar.stottr"),
                        "templates/twovar.instances.stottr", templatesDir.resolve("twovar.instances.stottr")),
                new TemplateToolService.ExportTarget("robot", EmitOptions.defaults(),
                        "templates/twovar.robot.tsv", templatesDir.resolve("twovar.robot.tsv"), null, null),
                new TemplateToolService.ExportTarget("pattern_ir", EmitOptions.defaults(),
                        "templates/twovar.pattern.yaml", templatesDir.resolve("twovar.pattern.yaml"), null, null));
        TemplateToolService.ExportResult partial = TemplateToolService.exportBatch(
                TemplateSourceInput.fromBundle("<inline>", multiParam, Map.of(), null), null, partialTargets, ctx,
                List.of(), null, false, false, true, projectRoot, true);
        assertTrue(partial.exported());
        assertEquals(2, partial.response().get("exported_count"));
        assertEquals(1, partial.response().get("failed_count"));
        assertEquals(Boolean.TRUE, partial.response().get("review_required"));
        assertTrue(Files.exists(templatesDir.resolve("twovar.stottr")));
        assertTrue(Files.exists(templatesDir.resolve("twovar.pattern.yaml")));
        assertFalse(Files.exists(templatesDir.resolve("twovar.robot.tsv")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void exportFlagsSingleEntityExtractionWithUnverifiedSiblingsAndZeroMatchesWithoutFlaggingSchemaOnly()
            throws Exception {
        String ex = "http://example.org/";
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology ont = mgr.createOntology(IRI.create(ex + "pipelines"));
        OWLDataFactory df = mgr.getOWLDataFactory();

        OWLClass pipeline = df.getOWLClass(IRI.create(ex + "Pipeline"));
        OWLClass cleanPipe = df.getOWLClass(IRI.create(ex + "CleaningPipeline"));
        OWLClass featPipe = df.getOWLClass(IRI.create(ex + "FeaturePipeline"));
        OWLClass prepPipe = df.getOWLClass(IRI.create(ex + "PrepPipeline"));
        OWLClass op = df.getOWLClass(IRI.create(ex + "CleaningOp"));
        OWLClass input = df.getOWLClass(IRI.create(ex + "RawData"));
        OWLObjectProperty hasPart = df.getOWLObjectProperty(IRI.create(ex + "hasPart"));
        OWLObjectProperty hasInput = df.getOWLObjectProperty(IRI.create(ex + "hasInput"));

        for (OWLClass c : List.of(pipeline, cleanPipe, featPipe, prepPipe, op, input)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasPart));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasInput));

        // Only CleaningPipeline matches the narrow intersection pattern; two siblings share Pipeline.
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(cleanPipe, pipeline));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(cleanPipe,
                df.getOWLObjectIntersectionOf(pipeline,
                        df.getOWLObjectSomeValuesFrom(hasPart, op),
                        df.getOWLObjectSomeValuesFrom(hasInput, input))));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(featPipe, pipeline));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(prepPipe,
                df.getOWLObjectIntersectionOf(pipeline, df.getOWLObjectSomeValuesFrom(hasInput, input))));

        Map<String, String> prefixes = Map.of("ex", ex);
        PatternBundle narrow = PatternBundle.fromMap(Map.of(
                "id", "ex:NarrowPipelinePattern",
                "prefixes", prefixes,
                "parameters", List.of(
                        Map.of("name", "cls", "type", "owl:Class", "required", true),
                        Map.of("name", "op", "type", "owl:Class", "required", true),
                        Map.of("name", "in", "type", "owl:Class", "required", true)),
                "entities", List.of(Map.of("role", "entity", "type", "class", "iri", "{{cls}}")),
                "axioms", List.of(
                        Map.of("axiom_type", "subclass_of", "sub", "{{@entity}}", "super", "ex:Pipeline"),
                        Map.of("axiom_type", "equivalent_classes", "classes", List.of(
                                "{{@entity}}",
                                "ex:Pipeline and (ex:hasPart some {{op}}) and (ex:hasInput some {{in}})")))));

        TemplateContext ctx = TemplateContext.of(prefixes, ont);

        // 1. Even when cherry-picking only the 1 matching entity explicitly, verifier surfaces both siblings!
        TemplateToolService.ExportResult cherryPicked = TemplateToolService.export(
                TemplateSourceInput.fromBundle("<inline>", narrow, Map.of(), null),
                null, "ottr", ctx, EmitOptions.defaults(),
                List.of("ex:CleaningPipeline"), null, false, true, true,
                null, null, null, null, null, false);
        assertTrue(cherryPicked.exported());
        assertEquals(Boolean.TRUE, cherryPicked.response().get("review_required"));
        Map<String, Object> extCherry = (Map<String, Object>) cherryPicked.response().get("extraction_summary");
        assertEquals(1, extCherry.get("candidate_entities"));
        assertEquals(1, extCherry.get("matched_entities"));
        assertEquals(1.0, ((Number) extCherry.get("coverage_ratio")).doubleValue(), 0.0001);
        Map<String, Object> verCherry = (Map<String, Object>) cherryPicked.response().get("verification");
        assertEquals(1, verCherry.get("verified_entities"));
        assertEquals(1.0, ((Number) verCherry.get("fidelity_ratio")).doubleValue(), 0.0001);
        assertEquals(Boolean.TRUE, verCherry.get("single_entity_verified"));
        assertEquals(2, verCherry.get("unverified_sibling_count"));
        assertEquals(List.of(ex + "FeaturePipeline", ex + "PrepPipeline"), verCherry.get("unverified_siblings"));
        assertEquals(Boolean.TRUE, verCherry.get("review_required"));
        List<Map<String, Object>> diagsCherry = (List<Map<String, Object>>) cherryPicked.response().get("diagnostics");
        assertTrue(diagsCherry.stream().anyMatch(d -> "single_entity_pattern".equals(d.get("code"))
                && "warning".equals(d.get("severity"))), () -> String.valueOf(diagsCherry));

        // 2. Extracting from root_class reports candidate_entities=3 and coverage_ratio=0.3333.
        TemplateToolService.ExportResult byRoot = TemplateToolService.export(
                TemplateSourceInput.fromBundle("<inline>", narrow, Map.of(), null),
                null, "ottr", ctx, EmitOptions.defaults(),
                List.of(), "ex:Pipeline", false, true, true,
                null, null, null, null, null, false);
        Map<String, Object> extRoot = (Map<String, Object>) byRoot.response().get("extraction_summary");
        assertEquals(3, extRoot.get("candidate_entities"));
        assertEquals(1, extRoot.get("matched_entities"));
        assertEquals(0.3333, ((Number) extRoot.get("coverage_ratio")).doubleValue(), 0.0001);

        // 3. Extraction matching 0 entities flags no_matched_entities and review_required=true.
        TemplateToolService.ExportResult zeroMatch = TemplateToolService.export(
                TemplateSourceInput.fromBundle("<inline>", narrow, Map.of(), null),
                null, "ottr", ctx, EmitOptions.defaults(),
                List.of("ex:FeaturePipeline"), null, false, true, null,
                null, null, null, null, null, false);
        assertTrue(zeroMatch.exported());
        assertEquals(Boolean.TRUE, zeroMatch.response().get("review_required"));
        Map<String, Object> extZero = (Map<String, Object>) zeroMatch.response().get("extraction_summary");
        assertEquals(0, extZero.get("matched_entities"));
        assertEquals(0.0, ((Number) extZero.get("coverage_ratio")).doubleValue(), 0.0001);
        List<Map<String, Object>> diagsZero = (List<Map<String, Object>>) zeroMatch.response().get("diagnostics");
        assertTrue(diagsZero.stream().anyMatch(d -> "no_matched_entities".equals(d.get("code"))
                && "warning".equals(d.get("severity"))), () -> String.valueOf(diagsZero));

        // 4. Schema-only export (no extraction, no instances, no verification) stays review_required=false.
        TemplateToolService.ExportResult schemaOnly = TemplateToolService.export(
                TemplateSourceInput.fromBundle("<inline>", narrow, Map.of(), null),
                null, "ottr", ctx, EmitOptions.defaults(),
                List.of(), null, false, false, null,
                null, null, null, null, null, false);
        assertTrue(schemaOnly.exported());
        assertEquals(Boolean.FALSE, schemaOnly.response().get("review_required"));
        assertTrue(((List<?>) schemaOnly.response().get("diagnostics")).isEmpty());
    }
}
