package io.github.hakjuoh.protege_mcp.core.crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.apache.jena.rdf.model.Model;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateDocument;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/**
 * End-to-end verification of the general-purpose RO-Crate engine, OWL semantic bridge,
 * nested directory datasets, detached/remote entities, offline SHACL profile validation,
 * ZIP/BagIt-ZIP packaging, and real-world corpus interoperability.
 */
class GeneralRoCrateLifecycleTest {

    private static final String ONT_NS = "https://example.org/lab#";
    private static final String ONT_IRI = "https://example.org/lab";

    @Test
    void standaloneWorkflowRunCrateWithoutProjectYamlSupportsIterativeCrudAndBagIt(@TempDir Path temp)
            throws Exception {
        Files.createDirectories(temp.resolve("workflows"));
        Files.writeString(temp.resolve("workflows/main.cwl"), "cwlVersion: v1.2\nclass: Workflow\n");
        Files.createDirectories(temp.resolve("outputs"));
        Files.writeString(temp.resolve("outputs/result.tsv"), "id\tvalue\n1\t42\n");

        // 1. Create Workflow Run RO-Crate without any project.yaml or ontology.
        RoCrateManager.Request createReq = new RoCrateManager.Request(
                temp, "replace", RoCrateVersion.V1_2, "./", List.of("Dataset"), "2026-12-28",
                List.of("https://w3id.org/ro/terms/workflow-run/context"), List.of(),
                List.of(
                        new RoCrateManager.ProfileSpec(
                                "https://w3id.org/workflowhub/workflow-ro-crate/1.0",
                                "Workflow RO-Crate", "1.0", null, List.of()),
                        new RoCrateManager.ProfileSpec(
                                "https://w3id.org/ro/wfrun/workflow/0.5",
                                "Workflow Run Crate", "0.5", null, List.of())),
                true, true, "workflows/main.cwl",
                Map.of("name", "CWL Analysis Run",
                        "description", "Reproducible CWL workflow execution.",
                        "license", "https://spdx.org/licenses/MIT.html"),
                List.of(
                        Map.of("@id", "#cwl", "@type", "ComputerLanguage", "name", "Common Workflow Language"),
                        Map.of("@id", "#run-1", "@type", "CreateAction",
                                "name", "Run main.cwl",
                                "instrument", Map.of("@id", "workflows/main.cwl"),
                                "result", Map.of("@id", "outputs/result.tsv"))),
                true, List.of(), true,
                List.of(
                        new RoCrateManager.AttachPathSpec(
                                "workflows/main.cwl",
                                List.of("File", "SoftwareSourceCode", "ComputationalWorkflow"),
                                "Main CWL Workflow", "Primary workflow entry point", "text/yaml",
                                null, null, null,
                                Map.of("programmingLanguage", Map.of("@id", "#cwl")),
                                false, true, null),
                        new RoCrateManager.AttachPathSpec(
                                "outputs", List.of("Dataset"), "Outputs",
                                "Generated analysis outputs", null, null, null, null,
                                Map.of(), true, true, null),
                        new RoCrateManager.AttachPathSpec(
                                "https://workflowhub.eu/workflows/471?version=1",
                                List.of("Dataset"), "Upstream WorkflowHub Record", null,
                                null, null, null, null, Map.of(), false, true, null)),
                null, false, "none", null, false,
                ProjectCrateGenerator.DescriptionOverrides.none(),
                CrateMetadataMapping.PolicyFallback.none(),
                List.of(), null,
                true, true, "dist/run.bagit.zip", "bagit-zip");

        RoCrateManager.Outcome created = RoCrateManager.execute(createReq, null, null, null, false);
        assertTrue(created.validation().valid(), () -> created.validation().errors().toString());
        assertTrue(created.wrote());
        assertNotNull(created.archive());
        assertEquals("bagit-zip", created.archive().format());
        assertTrue(created.archive().entries().contains("data/workflows/main.cwl"));
        assertTrue(created.archive().entries().contains("data/outputs/result.tsv"));
        assertTrue(created.archive().entries().contains("data/ro-crate-metadata.json"));
        assertTrue(created.archive().entries().contains("data/ro-crate-preview.html"));
        assertTrue(created.previewHtml().contains("CWL Analysis Run"));
        assertTrue(created.previewHtml().contains("Run main.cwl"));

        // 2. Inspect directly from the written BagIt-ZIP archive!
        Map<String, Object> bagInspect = RoCrateInspector.inspect(
                temp.resolve("dist/run.bagit.zip"), RoCrateInspector.InspectOptions.summary(), null);
        assertEquals(true, bagInspect.get("found"));
        assertEquals("bagit_zip", bagInspect.get("source_type"));
        assertEquals(List.of("workflows/main.cwl"), bagInspect.get("main_entities"));

        // 3. Iteratively update the existing crate (mode=upsert): add a sign-off AssessAction
        //    and remove a temporary entity.
        RoCrateManager.Request updateReq = new RoCrateManager.Request(
                temp, "upsert", null, null, List.of(), null,
                List.of(), List.of(), List.of(), false, false, null,
                Map.of("mentions", List.of(Map.of("@id", "#run-1"), Map.of("@id", "#signoff-1"))),
                List.of(Map.of("@id", "#signoff-1", "@type", "AssessAction",
                        "name", "Output disclosure review",
                        "actionStatus", "http://schema.org/CompletedActionStatus")),
                true, List.of(), true, List.of(),
                null, false, "none", null, false,
                ProjectCrateGenerator.DescriptionOverrides.none(),
                CrateMetadataMapping.PolicyFallback.none(),
                List.of(), null, true, true, null, null);
        RoCrateManager.Outcome updated = RoCrateManager.execute(updateReq, null, null, null, false);
        assertTrue(updated.wrote());
        assertTrue(updated.document().hasEntity("#signoff-1"));
        assertTrue(updated.document().hasEntity("workflows/main.cwl"));
        assertEquals(List.of("workflows/main.cwl"), updated.document().mainEntities());
    }

    @Test
    void owlBridgeBindsVocabularyProjectsAboxAndSparqlAndValidatesTermsAndShacl(@TempDir Path temp)
            throws Exception {
        OWLOntology ontology = sampleLabOntology(temp.resolve("lab.ttl"));
        Files.createDirectories(temp.resolve("assays/gc-ms"));
        Files.writeString(temp.resolve("assays/gc-ms/peaks.csv"), "mz,intensity\n100,500\n");

        // Create an ISA/Lab RO-Crate combining:
        // - OWL vocabulary binding (prefixes + local terms)
        // - Ontology packaging overlay (without project.yaml!)
        // - OWL ABox projection by class IRI
        // - Nested directory Dataset attachment
        RoCrateManager.Request req = new RoCrateManager.Request(
                temp, "replace", RoCrateVersion.V1_2, "./", List.of("Dataset"), "2026-12-28",
                List.of(Map.of("LabProcess", "https://bioschemas.org/LabProcess")), List.of(),
                List.of(new RoCrateManager.ProfileSpec(
                        "https://w3id.org/arc/ro-crate/isa/0.1", "ISA RO-Crate Profile", "0.1",
                        null, List.of())),
                false, false, null,
                Map.of("name", "Lab Sample Study",
                        "description", "ISA-style study backed by OWL lab ontology.",
                        "license", "https://creativecommons.org/licenses/by/4.0/",
                        "additionalType", "Investigation"),
                List.of(Map.of("@id", "#proc-1", "@type", "LabProcess", "name", "GC-MS run")),
                true, List.of(), true,
                List.of(new RoCrateManager.AttachPathSpec(
                        "assays", List.of("Dataset"), "Assays", null, null, null, null, null,
                        Map.of(), true, true, null)),
                new RoCrateOntologyBridge.VocabularyBindingOptions(List.of(), false, true, 50),
                true, "project", "lab.ttl", false,
                ProjectCrateGenerator.DescriptionOverrides.none(),
                CrateMetadataMapping.PolicyFallback.none(),
                List.of(),
                new RoCrateOntologyBridge.AboxProjectionOptions(
                        List.of(), ONT_NS + "Sample", null, false, "mentions", 50),
                true, true, null, null);

        RoCrateManager.Outcome out = RoCrateManager.execute(req, ontology, null, null, false);
        assertTrue(out.validation().valid(), () -> out.validation().errors().toString());
        assertTrue(out.boundPrefixes().containsKey("lab"), () -> out.boundPrefixes().toString());
        assertEquals(1, out.projectedEntityCount());
        assertEquals(List.of(ONT_NS + "sample-01"), out.projectedEntityIds());
        assertNotNull(out.snapshotHash());
        assertEquals("not_run", out.qcStatus());
        assertTrue(out.document().hasEntity("assays/gc-ms/peaks.csv"));

        // Also test SPARQL CONSTRUCT projection into @graph
        RoCrateOntologyBridge.AboxProjectionResult sparqlRes = RoCrateOntologyBridge.projectAbox(
                out.document(), ontology,
                new RoCrateOntologyBridge.AboxProjectionOptions(
                        List.of(), null,
                        "PREFIX lab: <" + ONT_NS + "> "
                                + "PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#> "
                                + "CONSTRUCT { ?s a lab:Protocol ; rdfs:label ?l } "
                                + "WHERE { ?s a lab:Protocol ; rdfs:label ?l }",
                        false, "mentions", 50));
        assertEquals(1, sparqlRes.projectedEntityCount());
        assertTrue(out.document().hasEntity(ONT_NS + "protocol-gcms"));

        // Offline SHACL profile validation (passing case)
        String shacl = """
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix schema: <http://schema.org/> .
                @prefix dct: <http://purl.org/dc/terms/> .
                @prefix lab: <https://example.org/lab#> .

                <#SampleShape> a sh:NodeShape ;
                  sh:targetClass lab:Sample ;
                  sh:property [
                    sh:path schema:name ;
                    sh:minCount 1 ;
                  ] .
                """;
        Map<String, Object> validReport = RoCrateInspector.validate(
                temp,
                new RoCrateInspector.ValidateOptions(
                        RoCrateVersion.V1_2, true, shacl, null, true, true, false, 50),
                ontology, null);
        assertEquals(true, validReport.get("valid"), () -> validReport.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> shaclOut = (Map<String, Object>) validReport.get("shacl_validation");
        assertEquals(true, shaclOut.get("ran"));
        assertEquals(true, shaclOut.get("conforms"));

        // Add an undeclared ontology term and verify validate_crate catches it!
        out.document().upsertEntity(Map.of(
                "@id", "#bad-entity",
                "@type", "lab:NonExistentClass",
                "lab:nonExistentProp", "oops"), false);
        Files.writeString(temp.resolve("ro-crate-metadata.json"), out.document().toJson());

        Map<String, Object> invalidReport = RoCrateInspector.validate(
                temp,
                new RoCrateInspector.ValidateOptions(
                        RoCrateVersion.V1_2, true, null, null, true, true, false, 50),
                ontology, null);
        assertEquals(false, invalidReport.get("valid"));
        @SuppressWarnings("unchecked")
        Map<String, Object> ontVal = (Map<String, Object>) invalidReport.get("ontology_validation");
        assertEquals(false, ontVal.get("valid"));
        assertTrue(String.valueOf(ontVal.get("undeclared_terms")).contains("NonExistentClass"));
    }

    @Test
    void detachedArcpRootWithMultiTypedDatasetIsSupported(@TempDir Path temp) throws Exception {
        RoCrateManager.Request req = new RoCrateManager.Request(
                temp, "replace", RoCrateVersion.V1_2,
                "arcp://name,language-corpus-01",
                List.of("Dataset", "RepositoryCollection"),
                "2026-12-28",
                List.of("https://w3id.org/ldac/context"), List.of(),
                List.of(new RoCrateManager.ProfileSpec(
                        "https://w3id.org/ldac/profile#Collection",
                        "LDaCA Collection Profile", "1.0", null, List.of())),
                false, false, null,
                Map.of("name", "Endangered Language Corpus",
                        "description", "OCFL + RO-Crate archival collection.",
                        "license", "https://creativecommons.org/licenses/by/4.0/"),
                List.of(), true, List.of(), true, List.of(),
                null, false, "none", null, false,
                ProjectCrateGenerator.DescriptionOverrides.none(),
                CrateMetadataMapping.PolicyFallback.none(),
                List.of(), null, true, true, null, null);

        RoCrateManager.Outcome out = RoCrateManager.execute(req, null, null, null, false);
        assertTrue(out.validation().valid(), () -> out.validation().errors().toString());
        assertEquals("arcp://name,language-corpus-01", out.document().rootId());
        assertTrue(out.document().isDetached());
        assertEquals(List.of("Dataset", "RepositoryCollection"),
                RoCrateDocument.typesOf(out.document().root()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void generalCrateEdgeCasesAndSchemaErgonomicsHold(@TempDir Path tempDir) throws Exception {
        Path root = tempDir.resolve("edge-cases");
        Path zarrDir = root.resolve("img.ome.zarr");
        Files.createDirectories(zarrDir);
        Files.writeString(zarrDir.resolve(".zattrs"), "{\"multiscales\": []}\n");
        OWLOntology ont = sampleLabOntology(root.resolve("lab.ttl"));

        // Single call combining vocabulary binding, ABox projection, multi-@type upsert_entities,
        // and recursive attach_paths: caller multi-@type must survive, .zattrs must be JSON,
        // and external context URLs must precede inline prefix/term maps.
        RoCrateManager.Request req = new RoCrateManager.Request(
                root, "replace", RoCrateVersion.V1_2, "./", List.of("Dataset"), "2026-04-20",
                List.of(Map.of("bio", "https://bioschemas.org/"), "https://w3id.org/ro/terms/test"),
                List.of(), List.of(), false, false, null,
                Map.of("name", "Edge-Case Crate", "description", "Tests multi-type and SHACL.",
                        "license", "https://creativecommons.org/licenses/by/4.0/",
                        "author", RoCrateDocument.ref("https://orcid.org/0000-0002-1825-0097"),
                        "publisher", RoCrateDocument.ref("https://ror.org/02bfwt286")),
                List.of(
                        Map.of("@id", ONT_NS + "sample-01",
                                "@type", List.of("bio:Sample", "lab:Sample"),
                                "lab:treatmentDays", 7),
                        Map.of("@id", "https://orcid.org/0000-0002-1825-0097",
                                "@type", "Person", "name", "Dr. Researcher"),
                        Map.of("@id", "https://ror.org/02bfwt286",
                                "@type", "Organization", "name", "Research Institute")),
                true, List.of(), true,
                List.of(new RoCrateManager.AttachPathSpec(
                        "img.ome.zarr", List.of("Dataset"), "OME-Zarr", null,
                        null, null, null, null, Map.of(), true, true, null)),
                new RoCrateOntologyBridge.VocabularyBindingOptions(List.of(), false, false, 100),
                false, "none", null, false,
                ProjectCrateGenerator.DescriptionOverrides.none(),
                CrateMetadataMapping.PolicyFallback.none(),
                List.of(),
                new RoCrateOntologyBridge.AboxProjectionOptions(
                        List.of(ONT_NS + "sample-01"), null, null, false, "mentions", 50),
                true, true, "dist/edge.bagit.zip", "bagit-zip");

        RoCrateManager.Outcome out = RoCrateManager.execute(req, ont, null, null, false);
        assertTrue(out.validation().valid(), () -> out.validation().errors().toString());

        // B3: multi-@type preserved alongside projected OWL sampleCode property
        Map<String, Object> sample = out.document().entity(ONT_NS + "sample-01");
        assertEquals(List.of("bio:Sample", "lab:Sample"), RoCrateDocument.typesOf(sample));
        assertEquals("CAM-01", sample.get("lab:sampleCode"));

        // U5: .zattrs detected as application/json
        assertEquals("application/json",
                out.document().entity("img.ome.zarr/.zattrs").get("encodingFormat"));

        // U6: external context URLs appear before inline maps
        List<Object> ctx = out.document().contextEntries();
        assertTrue(ctx.get(0) instanceof String);
        assertTrue(ctx.get(1) instanceof String);
        assertTrue(ctx.get(ctx.size() - 1) instanceof Map<?, ?>);

        // B1 & U6: non-ontology crate inspected with an unrelated active ontology must NOT report
        // spurious drift, and root summary must expose author/publisher.
        Map<String, Object> insp = RoCrateInspector.inspect(
                root, RoCrateInspector.InspectOptions.summary(), ont);
        assertFalse(insp.containsKey("drift"),
                "Non-ontology RO-Crate must not emit spurious ontology drift");
        Map<String, Object> rootSummary = (Map<String, Object>) insp.get("root");
        assertEquals("https://orcid.org/0000-0002-1825-0097", rootSummary.get("author"));
        assertEquals("https://ror.org/02bfwt286", rootSummary.get("publisher"));

        // B4: JSON integer expands to xsd:integer (conforms to sh:datatype xsd:integer)
        String intShape = """
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
                @prefix lab: <https://example.org/lab#> .
                [] a sh:NodeShape ;
                   sh:targetClass lab:Sample ;
                   sh:property [
                     sh:path lab:treatmentDays ;
                     sh:datatype xsd:integer ;
                     sh:minCount 1
                   ] .
                """;
        Map<String, Object> intVal = RoCrateInspector.validate(
                root, new RoCrateInspector.ValidateOptions(
                        null, true, intShape, null, false, false, false, 50), ont, null);
        assertTrue(Boolean.TRUE.equals(intVal.get("valid")));
        assertEquals(0, ((Map<?, ?>) intVal.get("shacl_validation")).get("violation_count"));

        // B2: Failing SHACL shape accurately populates violation_count > 0
        String failingShape = """
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix lab: <https://example.org/lab#> .
                [] a sh:NodeShape ;
                   sh:targetClass lab:Sample ;
                   sh:property [
                     sh:path lab:missingRequiredProp ;
                     sh:minCount 1
                   ] .
                """;
        Map<String, Object> failVal = RoCrateInspector.validate(
                root, new RoCrateInspector.ValidateOptions(
                        null, true, failingShape, null, false, false, false, 50), ont, null);
        assertFalse(Boolean.TRUE.equals(failVal.get("valid")));
        Map<String, Object> failShacl = (Map<String, Object>) failVal.get("shacl_validation");
        assertEquals(false, failShacl.get("conforms"));
        assertEquals(1, failShacl.get("violation_count"));

        // U6: BagIt-ZIP validation verifies RFC 8493 manifests
        Map<String, Object> bagVal = RoCrateInspector.validate(
                root.resolve("dist/edge.bagit.zip"),
                new RoCrateInspector.ValidateOptions(null, true, null, null, false, false, false, 50),
                null, null);
        assertTrue(Boolean.TRUE.equals(bagVal.get("valid")));
        assertEquals(true, ((Map<?, ?>) bagVal.get("file_integrity")).get("bagit_verified"));

        // U1: manage_crate input schema stays compact (< 15 KB, down from ~65 KB)
        String manageInputJson = io.github.hakjuoh.protege_mcp.contracts.ContractJson.mapper()
                .writeValueAsString(io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner
                        .scanOne(io.github.hakjuoh.protege_mcp.contracts.api.CrateToolApi.class,
                                io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool.MANAGE_CRATE)
                        .inputSchema());
        assertTrue(manageInputJson.length() < 15_000,
                "manage_crate input schema should stay compact (<15KB), was " + manageInputJson.length());
    }

    @Test
    void realWorldOpenSourceCorpusParsesExpandsValidatesAndRendersCleanly() throws Exception {
        Path corpusRoot = Path.of("misc", "ro-crate-corpus");
        if (!Files.isDirectory(corpusRoot)) {
            return; // Optional local research corpus (gitignored)
        }
        int tested = 0;
        var inspectValidator = io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator.compile(
                io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner
                        .scanOne(io.github.hakjuoh.protege_mcp.contracts.api.CrateToolApi.class,
                                io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool.INSPECT_CRATE)
                        .outputSchema());
        var validateValidator = io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator.compile(
                io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner
                        .scanOne(io.github.hakjuoh.protege_mcp.contracts.api.CrateToolApi.class,
                                io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool.VALIDATE_CRATE)
                        .outputSchema());
        try (var walk = Files.walk(corpusRoot)) {
            List<Path> manifests = walk
                    .filter(p -> p.getFileName().toString().endsWith(".ro-crate-metadata.json"))
                    .sorted()
                    .toList();
            for (Path manifest : manifests) {
                RoCrateDocument doc = RoCrateDocument.parse(manifest);
                assertTrue(doc.entityCount() >= 2, () -> "Too few entities in " + manifest);
                Model model = RoCrateRdfConverter.toModel(doc);
                assertFalse(model.isEmpty(), () -> "Empty RDF expansion for " + manifest);
                RoCrateValidator.Report report = RoCrateValidator.validate(
                        doc, RoCrateValidator.Options.baseOnly());
                assertNotNull(report);
                Map<String, Object> insp = RoCrateInspector.inspect(
                        manifest, RoCrateInspector.InspectOptions.summary(), null);
                assertEquals(List.of(), inspectValidator.violations(insp),
                        () -> "inspect_crate output schema violation for " + manifest);
                Map<String, Object> val = RoCrateInspector.validate(
                        manifest, new RoCrateInspector.ValidateOptions(
                                null, false, null, null, false, false, false, 50), null, null);
                assertEquals(List.of(), validateValidator.violations(val),
                        () -> "validate_crate output schema violation for " + manifest);
                String html = RoCratePreview.renderDocument(doc);
                assertTrue(html.contains("<!DOCTYPE html>"), () -> "Bad preview for " + manifest);
                tested++;
            }
        }
        assertTrue(tested >= 50, "Expected at least 50 real-world RO-Crate manifests, got " + tested);
    }

    private static OWLOntology sampleLabOntology(Path targetFile) throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ont = manager.createOntology(new OWLOntologyID(
                IRI.create(ONT_IRI), IRI.create(ONT_IRI + "/1.0.0")));
        TurtleDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("lab:", ONT_NS);
        manager.setOntologyFormat(ont, fmt);
        OWLDataFactory df = manager.getOWLDataFactory();

        OWLClass sampleCls = df.getOWLClass(IRI.create(ONT_NS + "Sample"));
        OWLClass protocolCls = df.getOWLClass(IRI.create(ONT_NS + "Protocol"));
        OWLObjectProperty usesProtocol = df.getOWLObjectProperty(IRI.create(ONT_NS + "usesProtocol"));
        OWLDataProperty sampleCode = df.getOWLDataProperty(IRI.create(ONT_NS + "sampleCode"));
        OWLNamedIndividual sample01 = df.getOWLNamedIndividual(IRI.create(ONT_NS + "sample-01"));
        OWLNamedIndividual protGcms = df.getOWLNamedIndividual(IRI.create(ONT_NS + "protocol-gcms"));

        manager.addAxiom(ont, df.getOWLDeclarationAxiom(sampleCls));
        manager.addAxiom(ont, df.getOWLDeclarationAxiom(protocolCls));
        manager.addAxiom(ont, df.getOWLDeclarationAxiom(usesProtocol));
        manager.addAxiom(ont, df.getOWLDeclarationAxiom(sampleCode));
        manager.addAxiom(ont, df.getOWLClassAssertionAxiom(sampleCls, sample01));
        manager.addAxiom(ont, df.getOWLClassAssertionAxiom(protocolCls, protGcms));
        manager.addAxiom(ont, df.getOWLObjectPropertyAssertionAxiom(usesProtocol, sample01, protGcms));
        manager.addAxiom(ont, df.getOWLDataPropertyAssertionAxiom(sampleCode, sample01, "CAM-01"));
        manager.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), sample01.getIRI(), df.getOWLLiteral("Talinum leaf sample 01")));
        manager.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), protGcms.getIRI(), df.getOWLLiteral("GC-MS metabolite protocol")));

        manager.saveOntology(ont, fmt, IRI.create(targetFile.toUri()));
        return ont;
    }
}
