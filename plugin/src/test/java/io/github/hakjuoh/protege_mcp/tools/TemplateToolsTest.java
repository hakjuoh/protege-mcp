package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class TemplateToolsTest {

    private static final String ONTOLOGY = "https://example.org/ontology";

    @Test
    void inspectTemplateRobotTsv(@TempDir Path temporary) throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        writePolicy(project);
        Path tsv = project.resolve("terms.tsv");
        Files.writeString(tsv, """
                # prefix ex: <http://example.org/>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent
                ID\tA rdfs:label\tSC %
                ex:T1\tTerm One\towl:Thing
                ex:T2\tTerm Two\tex:T1
                """);

        ToolContext context = context(project);
        CallToolResult result = call(context, "inspect_ontology_template", Map.of("source", "terms.tsv"));

        assertFalse(Boolean.TRUE.equals(result.isError()), () -> String.valueOf(result.structuredContent()));
        Map<String, Object> body = structured(result);
        assertEquals(true, body.get("valid"));
        assertEquals(2, body.get("row_count"));
        assertEquals("robot", body.get("format"));
        assertNotNull(body.get("capabilities"));
    }

    @Test
    void exportTemplateFromPatternWithInstanceExtractionAndVerification(@TempDir Path temporary)
            throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        writePolicy(project);

        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLClass root = df.getOWLClass(IRI.create("http://example.org/Device"));
        OWLClass sensor = df.getOWLClass(IRI.create("http://example.org/Sensor"));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(root));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(sensor));
        manager.addAxiom(ontology, df.getOWLSubClassOfAxiom(sensor, root));
        manager.addAxiom(ontology, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), sensor.getIRI(), df.getOWLLiteral("Sensor", "")));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ontology));
        ToolContext context = new ToolContext(access, new McpServerController(access));

        Map<String, Object> pattern = Map.of(
                "id", "ex:DevicePattern",
                "prefixes", Map.of("ex", "http://example.org/"),
                "parameters", List.of(
                        Map.of("name", "cls", "type", "owl:Class"),
                        Map.of("name", "label", "type", "xsd:string")),
                "entities", List.of(Map.of("role", "device", "iri", "{{cls}}", "type", "class",
                        "label", "{{label}}")),
                "axioms", List.of(Map.of("axiom_type", "subclass_of", "sub", "{{cls}}", "super", "ex:Device")));

        CallToolResult result = call(context, "export_ontology_template", Map.of(
                "format", "ottr",
                "pattern", pattern,
                "extract_instances_from", Map.of("root_class", "http://example.org/Device"),
                "verify_against_ontology", true,
                "output", "device.stottr"));

        assertFalse(Boolean.TRUE.equals(result.isError()), () -> String.valueOf(result.structuredContent()));
        Map<String, Object> body = structured(result);
        assertEquals(true, body.get("exported"));
        assertEquals("ottr", body.get("format"));
        assertTrue(Files.exists(project.resolve("device.stottr")));
        assertTrue(String.valueOf(body.get("template_text")).contains("ex:DevicePattern"));
        @SuppressWarnings("unchecked")
        Map<String, Object> extraction = (Map<String, Object>) body.get("extraction_summary");
        assertNotNull(extraction);
        assertEquals(1, extraction.get("extracted_instances"));
        assertEquals(1, extraction.get("candidate_entities"));
        assertEquals(1.0, ((Number) extraction.get("coverage_ratio")).doubleValue(), 0.001);
        @SuppressWarnings("unchecked")
        Map<String, Object> verification = (Map<String, Object>) body.get("verification");
        assertNotNull(verification);
        assertEquals(1.0, ((Number) verification.get("fidelity_ratio")).doubleValue(), 0.001,
                () -> String.valueOf(verification));
        assertEquals(true, verification.get("single_entity_verified"));
        assertEquals(true, verification.get("review_required"));
        assertEquals(true, body.get("review_required"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> diags = (List<Map<String, Object>>) body.get("diagnostics");
        assertTrue(diags.stream().anyMatch(d -> "single_entity_pattern".equals(d.get("code"))),
                () -> String.valueOf(diags));
    }

    @Test
    void batchExportCreatesMissingSubdirectoriesAndVerifiesLanguageTaggedOttrAndRobot(
            @TempDir Path temporary) throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        writePolicy(project);

        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLClass root = df.getOWLClass(IRI.create("http://example.org/Metric"));
        OWLClass acc = df.getOWLClass(IRI.create("http://example.org/Accuracy"));
        OWLClass prec = df.getOWLClass(IRI.create("http://example.org/Precision"));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(root));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(acc));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(prec));
        manager.addAxiom(ontology, df.getOWLSubClassOfAxiom(acc, root));
        manager.addAxiom(ontology, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), acc.getIRI(), df.getOWLLiteral("accuracy", "en-us")));
        manager.addAxiom(ontology, df.getOWLSubClassOfAxiom(prec, root));
        manager.addAxiom(ontology, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), prec.getIRI(), df.getOWLLiteral("precision", "en-us")));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ontology));
        ToolContext context = new ToolContext(access, new McpServerController(access));

        Map<String, Object> pattern = Map.of(
                "id", "ex:MetricPattern",
                "prefixes", Map.of("ex", "http://example.org/"),
                "parameters", List.of(
                        Map.of("name", "id", "type", "owl:Class", "required", true, "non_blank", true),
                        Map.of("name", "label", "type", "xsd:string", "required", true)),
                "entities", List.of(Map.of(
                        "role", "metric", "iri", "{{id}}", "type", "class",
                        "annotations", List.of(Map.of("property", "rdfs:label", "value", "{{label}}",
                                "lang", "en-us")))),
                "axioms", List.of(Map.of("axiom_type", "subclass_of", "sub", "{{@metric}}",
                        "super", "ex:Metric")));

        // Note: templates/nested/ does NOT exist yet — batch export must create it cleanly!
        CallToolResult result = call(context, "export_ontology_template", Map.of(
                "pattern", pattern,
                "extract_instances_from", Map.of("root_class", "http://example.org/Metric"),
                "verify_against_ontology", true,
                "targets", List.of(
                        Map.of("format", "pattern_ir", "output", "templates/nested/metric.pattern.yaml"),
                        Map.of("format", "ottr",
                                "output", "templates/nested/metric.stottr",
                                "instances_output", "templates/nested/metric.instances.stottr"),
                        Map.of("format", "robot", "output", "templates/nested/metric.tsv"))));

        assertFalse(Boolean.TRUE.equals(result.isError()), () -> String.valueOf(result.structuredContent()));
        Map<String, Object> body = structured(result);
        assertEquals(true, body.get("exported"), () -> String.valueOf(body));
        assertEquals("multi", body.get("format"));
        assertTrue(Files.exists(project.resolve("templates/nested/metric.pattern.yaml")));
        assertTrue(Files.exists(project.resolve("templates/nested/metric.stottr")));
        assertTrue(Files.exists(project.resolve("templates/nested/metric.instances.stottr")));
        assertTrue(Files.exists(project.resolve("templates/nested/metric.tsv")));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> results = (List<Map<String, Object>>) body.get("results");
        assertEquals(3, results.size());
        for (Map<String, Object> r : results) {
            assertEquals(true, r.get("exported"), () -> "target failed: " + r);
            @SuppressWarnings("unchecked")
            Map<String, Object> ver = (Map<String, Object>) r.get("verification");
            assertNotNull(ver, () -> "missing verification for " + r.get("format"));
            assertEquals(2, ver.get("verified_entities"), () -> "verified_entities for " + r.get("format") + ": " + ver);
            assertEquals(4, ver.get("matched_axioms"), () -> "matched_axioms for " + r.get("format") + ": " + ver);
            assertEquals(0, ver.get("missing_in_template_count"), () -> "missing for " + r.get("format") + ": " + ver);
            assertEquals(0, ver.get("extra_in_template_count"), () -> "extra for " + r.get("format") + ": " + ver);
            assertEquals(null, ver.get("build_errors"), () -> "build_errors for " + r.get("format") + ": " + ver);
            assertEquals(1.0, ((Number) ver.get("fidelity_ratio")).doubleValue(), 0.001,
                    () -> "fidelity < 1.0 for " + r.get("format") + ": " + ver);
            assertEquals(false, ver.get("single_entity_verified"),
                    () -> "single_entity_verified for " + r.get("format") + ": " + ver);
            assertEquals(false, ver.get("review_required"), () -> "review_required for " + r.get("format") + ": " + ver);
        }
    }

    @Test
    void inlineContentWorksWithoutProjectPolicyAcrossInspectExportAndPreview() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLDataFactory df = manager.getOWLDataFactory();
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(
                df.getOWLClass(IRI.create("http://example.org/Root"))));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ontology));
        ToolContext context = new ToolContext(access, new McpServerController(access));

        String inlineRobot = """
                # prefix ex: <http://example.org/>
                ID\tLabel\tParent
                ID\tLABEL\tSC %
                ex:Root\tRoot Term\towl:Thing
                ex:Leaf\tLeaf Term\tex:Root
                """;

        Map<String, Object> inspected = structured(call(context, "inspect_ontology_template",
                Map.of("content", inlineRobot)));
        assertEquals(true, inspected.get("valid"));
        assertEquals("robot", inspected.get("format"));

        Map<String, Object> converted = structured(call(context, "export_ontology_template",
                Map.of("content", inlineRobot, "format", "ottr",
                        "options", Map.of("split_instances", false))));
        assertEquals(true, converted.get("exported"));
        assertEquals("ottr", converted.get("format"));
        assertTrue(String.valueOf(converted.get("template_text")).contains("Leaf Term"));

        Map<String, Object> preview = structured(call(context, "preview_ontology_template",
                Map.of("content", inlineRobot)));
        assertNotNull(preview.get("change_set_id"));
        assertEquals(Boolean.TRUE, preview.get("committable"), () -> String.valueOf(preview));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> reused = (List<Map<String, Object>>) preview.get("reused_entities");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> minted = (List<Map<String, Object>>) preview.get("minted_entities");
        assertTrue(reused.stream().anyMatch(m -> "http://example.org/Root".equals(m.get("iri"))),
                () -> "reused=" + reused);
        assertTrue(minted.stream().anyMatch(m -> "http://example.org/Leaf".equals(m.get("iri"))),
                () -> "minted=" + minted);
    }

    @Test
    void previewAndCommitTemplateChangeSetWithPatternBindingsAndExternalLibrary(@TempDir Path temporary)
            throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        writePolicy(project);
        Path lib = project.resolve("lib.stottr");
        Files.writeString(lib, """
                @prefix ex: <http://example.org/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
                @prefix o-rdfs: <http://tpl.ottr.xyz/rdfs/0.2/> .
                ex:NamedSub [ owl:Class ?c, rdfs:Literal ?label, owl:Class ?parent ] :: {
                  o-rdf:Type(?c, owl:Class),
                  o-rdfs:Label(?c, ?label),
                  ax:SubClassOf(?c, ?parent)
                } .
                """);
        Path inst = project.resolve("inst.stottr");
        Files.writeString(inst, """
                @prefix ex: <http://example.org/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                ex:NamedSub(ex:T1, "Term One", owl:Thing) .
                """);

        ToolContext context = context(project);
        CallToolResult previewResult = call(context, "preview_ontology_template", Map.of(
                "source", "inst.stottr",
                "libraries", List.of("lib.stottr")));
        assertFalse(Boolean.TRUE.equals(previewResult.isError()),
                () -> String.valueOf(previewResult.structuredContent()));
        Map<String, Object> previewBody = structured(previewResult);
        String changeSetId = (String) previewBody.get("change_set_id");
        assertNotNull(changeSetId);
        assertEquals(1, ((List<?>) previewBody.get("library_digests")).size());

        // Editing the library after preview must fail closed at commit time.
        Files.writeString(lib, Files.readString(lib) + "# edited\n");
        Map<String, Object> driftedCommit = structured(call(context, "commit_change_set", Map.of(
                "change_set_id", changeSetId,
                "expected_revision", previewBody.get("base_revision"))));
        assertEquals(false, driftedCommit.get("committed"));
        assertEquals("template_source_conflict", driftedCommit.get("error_code"));

        // Re-preview and commit cleanly.
        Map<String, Object> freshPreview = structured(call(context, "preview_ontology_template", Map.of(
                "source", "inst.stottr",
                "libraries", List.of("lib.stottr"))));
        Map<String, Object> commitBody = structured(call(context, "commit_change_set", Map.of(
                "change_set_id", freshPreview.get("change_set_id"),
                "expected_revision", freshPreview.get("base_revision"))));
        assertEquals(true, commitBody.get("committed"), () -> String.valueOf(commitBody));

        // Direct Pattern IR + bindings preview also commits cleanly.
        Map<String, Object> patternPreview = structured(call(context, "preview_ontology_template", Map.of(
                "pattern", Map.of(
                        "id", "ex:QuickClass",
                        "prefixes", Map.of("ex", "http://example.org/"),
                        "parameters", List.of(Map.of("name", "id", "type", "owl:Class")),
                        "entities", List.of(Map.of("role", "term", "iri", "{{id}}", "type", "class")),
                        "axioms", List.of(Map.of("axiom_type", "subclass_of",
                                "sub", "{{id}}", "super", "owl:Thing"))),
                "bindings", Map.of("id", "ex:FromPattern"))));
        assertEquals("pattern_ir", patternPreview.get("format"));
        assertEquals(Boolean.TRUE, patternPreview.get("committable"), () -> String.valueOf(patternPreview));
    }

    @Test
    void commitRefusesTemplateEditedAfterPreview(@TempDir Path temporary) throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        writePolicy(project);
        Path tsv = project.resolve("terms.tsv");
        Files.writeString(tsv, """
                # prefix ex: <http://example.org/>
                ID\tLabel
                ID\tLABEL
                ex:T1\tTerm One
                """);

        ToolContext context = context(project);
        Map<String, Object> preview = structured(call(context, "preview_ontology_template",
                Map.of("source", "terms.tsv")));
        Files.writeString(tsv, Files.readString(tsv) + "ex:T2\tTerm Two\n");

        Map<String, Object> commit = structured(call(context, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision"))));
        assertEquals(false, commit.get("committed"));
        assertEquals("template_source_conflict", commit.get("error_code"));
    }

    @Test
    void nonUtf8TemplateFailsClosedAcrossInspectAndPreview(@TempDir Path project) throws Exception {
        writePolicy(project);
        Path tsv = project.resolve("latin1.tsv");
        byte[] latin1 = "ID\tLabel\nID\tA rdfs:label\nex:Cafe\tCaf\u00e9\n"
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        Files.write(tsv, latin1);
        ToolContext ctx = context(project);

        Map<String, Object> inspected = structured(call(ctx, "inspect_ontology_template",
                Map.of("source", "latin1.tsv")));
        assertEquals(false, inspected.get("valid"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> diags = (List<Map<String, Object>>) inspected.get("diagnostics");
        assertTrue(diags.stream().anyMatch(d -> "invalid_encoding".equals(d.get("code"))));

        CallToolResult previewResult = call(ctx, "preview_ontology_template",
                Map.of("source", "latin1.tsv"));
        assertTrue(Boolean.TRUE.equals(previewResult.isError()));
        assertTrue(String.valueOf(previewResult.content()).contains("template_compilation_failed")
                || String.valueOf(previewResult.structuredContent()).contains("template_compilation_failed"));
    }

    @Test
    void bomPrefixedTemplatePreviewsAndCommitsWithoutSourceConflict(@TempDir Path project) throws Exception {
        writePolicy(project);
        Path tsv = project.resolve("bom.tsv");
        String content = "\uFEFF# prefix ex: <http://example.org/>\nID\tLabel\nID\tLABEL\nex:BomTerm\tBOM Term\n";
        Files.writeString(tsv, content);
        ToolContext ctx = context(project);

        Map<String, Object> preview = structured(call(ctx, "preview_ontology_template",
                Map.of("source", "bom.tsv")));
        Map<String, Object> commit = structured(call(ctx, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision"))));
        assertEquals(true, commit.get("committed"), () -> String.valueOf(commit));
    }

    @Test
    void previewRejectsOversizedSourceAndExportPreservesExistingOutputWithoutClobber(@TempDir Path project)
            throws Exception {
        writePolicy(project);
        ToolContext ctx = context(project);
        Files.writeString(project.resolve("ok.tsv"), "ID\tLabel\nID\tLABEL\nex:T1\tTerm\n");

        Path huge = project.resolve("huge.tsv");
        try (var out = Files.newOutputStream(huge)) {
            out.write("ID\tLabel\nID\tLABEL\nex:T1\t".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            byte[] pad = new byte[1024 * 1024];
            java.util.Arrays.fill(pad, (byte) 'a');
            for (int i = 0; i < 9; i++) {
                out.write(pad);
            }
        }
        CallToolResult oversized = call(ctx, "preview_ontology_template", Map.of(
                "source", "huge.tsv"));
        assertTrue(Boolean.TRUE.equals(oversized.isError()));
        assertTrue(String.valueOf(oversized.content()).contains("template_io_error")
                || String.valueOf(oversized.structuredContent()).contains("template_io_error"));

        Path out = project.resolve("out.stottr");
        Files.writeString(out, "keep-existing");
        CallToolResult existsRes = call(ctx, "export_ontology_template", Map.of(
                "source", "ok.tsv",
                "format", "ottr",
                "output", "out.stottr"));
        assertTrue(Boolean.TRUE.equals(existsRes.isError()));
        String serialized = String.valueOf(existsRes.structuredContent());
        assertTrue(serialized.contains("output_exists"), serialized);
        assertEquals("keep-existing", Files.readString(out));

        CallToolResult missingRes = call(ctx, "export_ontology_template", Map.of(
                "source", "missing.tsv",
                "format", "ottr",
                "output", "out2.stottr"));
        assertEquals(Boolean.TRUE, missingRes.isError());
        assertEquals("file_not_found", structured(missingRes).get("code"));
    }

    @Test
    void inspectReportsDiagnosticsTruncatedFlag(@TempDir Path project) throws Exception {
        writePolicy(project);
        ToolContext ctx = context(project);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 1_050; i++) {
            sb.append("# prefix bad").append(i).append(" not-an-iri\n");
        }
        sb.append("ID\tLabel\nID\tLABEL\nex:T1\tTerm\n");
        Files.writeString(project.resolve("many-diags.tsv"), sb.toString());

        Map<String, Object> inspected = structured(call(ctx, "inspect_ontology_template",
                Map.of("source", "many-diags.tsv")));
        assertEquals(Boolean.TRUE, inspected.get("diagnostics_truncated"));
        assertEquals(TemplateLimits.MAX_DIAGNOSTICS, ((List<?>) inspected.get("diagnostics")).size());
    }

    @Test
    void previewIncludesCompilerVersionSupportsRebaseAndSingleUndoAndBlocksFailingPreflight(
            @TempDir Path project) throws Exception {
        writePolicy(project);
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLDataFactory data = manager.getOWLDataFactory();
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(
                data.getOWLClass(IRI.create(ONTOLOGY + "#Root"))));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ontology));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));

        Files.writeString(project.resolve("terms.tsv"),
                "ID\tLabel\tParent\nID\tLABEL\tSC %\nex:Leaf\tLeaf Term\tex:Root\n");

        Map<String, Object> preview = structured(call(ctx, "preview_ontology_template", Map.of(
                "source", "terms.tsv")));
        assertEquals(io.github.hakjuoh.protege_mcp.template.TemplateCompiler.COMPILER_VERSION,
                preview.get("compiler_version"));
        assertEquals(Boolean.TRUE, preview.get("committable"));

        // Advance ontology revision with an unrelated axiom -> rebase should succeed while template is unchanged
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(
                data.getOWLClass(IRI.create(ONTOLOGY + "#Other"))));
        Map<String, Object> rebased = structured(call(ctx, "rebase_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"))));
        assertEquals(preview.get("change_set_id"), rebased.get("rebased_from"), () -> String.valueOf(rebased));

        Map<String, Object> commit = structured(call(ctx, "commit_change_set", Map.of(
                "change_set_id", rebased.get("change_set_id"),
                "expected_revision", rebased.get("base_revision"))));
        assertEquals(Boolean.TRUE, commit.get("committed"), () -> String.valueOf(commit));

        // Verify strict=true referencing an undeclared parent marks committable=false
        Files.writeString(project.resolve("undeclared.tsv"),
                "ID\tParent\nID\tSC %\nex:Orphan\tex:DoesNotExist\n");
        Map<String, Object> blocked = structured(call(ctx, "preview_ontology_template", Map.of(
                "source", "undeclared.tsv",
                "strict", true)));
        assertEquals(Boolean.FALSE, blocked.get("committable"));

        // Verify source drift before rebase refuses with template_source_conflict
        Map<String, Object> driftPreview = structured(call(ctx, "preview_ontology_template", Map.of(
                "source", "terms.tsv")));
        Files.writeString(project.resolve("terms.tsv"),
                "ID\tLabel\tParent\nID\tLABEL\tSC %\nex:Leaf2\tLeaf Two\tex:Root\n");
        Map<String, Object> driftedRebase = structured(call(ctx, "rebase_change_set", Map.of(
                "change_set_id", driftPreview.get("change_set_id"))));
        assertEquals(Boolean.FALSE, driftedRebase.get("rebased"));
        assertEquals("template_source_conflict", driftedRebase.get("error_code"));
    }

    @Test
    void rebaseRecompilesTemplateAcrossPrefixChangeAndRejectsInvalidPolicy(@TempDir Path project) throws Exception {
        writePolicy(project);
        Files.writeString(project.resolve("terms.tsv"),
                "ID\tLabel\nID\tLABEL\nex:Leaf\tLeaf\n");
        ToolContext ctx = context(project);

        // Relative policy_path must be canonicalized so preview -> commit works cleanly.
        Map<String, Object> relPreview = structured(call(ctx, "preview_ontology_template", Map.of(
                "source", "terms.tsv",
                "policy_path", ".protege-mcp/project.yaml")));
        assertEquals(Boolean.TRUE, relPreview.get("committable"), () -> String.valueOf(relPreview));

        // Update prefix in project.yaml -> rebase must recompile operations with the new IRI.
        String updatedPolicy = ProjectPolicyFixtures.minimalPolicy("template-live", ONTOLOGY)
                + "prefixes:\n  ex: http://example.org/v2/\n"
                + "validation:\n"
                + "  required_stages: [structural]\n"
                + "  fail_on: error\n";
        ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"), updatedPolicy);

        Map<String, Object> rebased = structured(call(ctx, "rebase_change_set", Map.of(
                "change_set_id", relPreview.get("change_set_id"))));
        assertEquals(Boolean.FALSE, rebased.get("rebased"), () -> String.valueOf(rebased));
        assertEquals("rebase_conflict", rebased.get("error_code"), () -> String.valueOf(rebased));
        assertTrue(String.valueOf(rebased.get("conflicts")).contains("http://example.org/v2/Leaf"),
                () -> String.valueOf(rebased));

        // Corrupt project.yaml -> rebase must fail closed instead of falling back to ontology directory.
        Files.writeString(project.resolve(".protege-mcp/project.yaml"), "plugin_version: 999\n");
        Map<String, Object> noPolicyRebase = structured(call(ctx, "rebase_change_set", Map.of(
                "change_set_id", relPreview.get("change_set_id"))));
        assertEquals(Boolean.FALSE, noPolicyRebase.get("rebased"));
        assertEquals("template_source_conflict", noPolicyRebase.get("error_code"));
    }

    @Test
    void previewAndCommitStOttrDefinitionWithBindingsAndSameBatchDeclaredClassInEquivalentClasses(
            @TempDir Path project) throws Exception {
        writePolicy(project);
        Path templatesDir = project.resolve("templates");
        Files.createDirectories(templatesDir);
        Files.writeString(templatesDir.resolve("encoded_algorithm.stottr"), """
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
                @prefix o-rdfs: <http://tpl.ottr.xyz/rdfs/0.2/> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix rstr: <http://tpl.ottr.xyz/owl/restriction/0.1/> .
                @prefix ex: <http://example.org/> .

                ex:encoded_algorithm[
                    ! owl:Class ?cls,
                    rdfs:Literal ?label,
                    rdfs:Literal ?definition,
                    owl:Class ?algorithm
                ] :: {
                    o-rdf:Type(?cls, owl:Class),
                    o-rdfs:Label(?cls, ?label),
                    ottr:Triple(?cls, ex:naturalLanguageDefinition, ?definition),
                    ax:SubClassOf(?cls, ex:EncodedAlgorithm),
                    rstr:ObjectSomeValuesFrom(_:r1, ex:prescribedBy, ?algorithm),
                    rstr:ObjectIntersectionOf(_:i2, (ex:EncodedAlgorithm, _:r1)),
                    ax:EquivalentClass(?cls, _:i2)
                } .
                """);

        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLDataFactory df = manager.getOWLDataFactory();
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(
                df.getOWLClass(IRI.create("http://example.org/EncodedAlgorithm"))));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(
                df.getOWLObjectProperty(IRI.create("http://example.org/prescribedBy"))));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(
                df.getOWLAnnotationProperty(IRI.create("http://example.org/naturalLanguageDefinition"))));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ontology));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));

        // 1. Previewing definition-only stOTTR WITH bindings (ex:GradientBoostingAlgorithm is NOT yet declared!)
        Map<String, Object> preview = structured(call(ctx, "preview_ontology_template", Map.of(
                "source", "templates/encoded_algorithm.stottr",
                "bindings", Map.of(
                        "cls", "ex:EncodedGradientBoostingAlgorithm",
                        "label", "\"encoded gradient boosting algorithm\"@en-us",
                        "definition", "\"encoded algorithm that is the implementation of a gradient boosting algorithm\"@en-us",
                        "algorithm", "ex:GradientBoostingAlgorithm"))));
        assertEquals(Boolean.TRUE, preview.get("committable"), () -> String.valueOf(preview));
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) preview.get("summary");
        assertEquals(0, summary.get("errors"), () -> String.valueOf(preview));
        assertTrue(String.valueOf(preview.get("minted_entities")).contains("GradientBoostingAlgorithm"));

        // 2. Commit succeeds and asserts the EquivalentClasses axiom into the ontology
        Map<String, Object> commit = structured(call(ctx, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision"))));
        assertEquals(Boolean.TRUE, commit.get("committed"), () -> String.valueOf(commit));
        assertEquals(1, ontology.getAxioms(org.semanticweb.owlapi.model.AxiomType.EQUIVALENT_CLASSES).size());
    }

    @Test
    void previewWithGovernanceRequiredAnnotationsAndStructuralPolicyEffectsPassesResultContract(
            @TempDir Path project) throws Exception {
        String policy = ProjectPolicyFixtures.minimalPolicy("template-gov-live", ONTOLOGY)
                + "prefixes:\n"
                + "  ex: http://example.org/\n"
                + "  rdfs: http://www.w3.org/2000/01/rdf-schema#\n"
                + "annotations:\n"
                + "  labels:\n"
                + "    properties: [rdfs:label]\n"
                + "    required_languages: [en-US]\n"
                + "  definitions:\n"
                + "    properties: [ex:naturalLanguageDefinition]\n"
                + "    required: true\n"
                + "    required_languages: [en-US]\n"
                + "validation:\n"
                + "  required_stages: [governance, structural]\n"
                + "  fail_on: error\n"
                + "  structural:\n"
                + "    disabled:\n"
                + "      - redundant_subclass_axiom\n";
        ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"), policy);

        Path templatesDir = project.resolve("templates");
        Files.createDirectories(templatesDir);
        Files.writeString(templatesDir.resolve("encoded_algorithm.stottr"), """
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
                @prefix o-rdfs: <http://tpl.ottr.xyz/rdfs/0.2/> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix rstr: <http://tpl.ottr.xyz/owl/restriction/0.1/> .
                @prefix ex: <http://example.org/> .

                ex:encoded_algorithm[
                    ! owl:Class ?cls,
                    rdfs:Literal ?label,
                    rdfs:Literal ?definition,
                    owl:Class ?algorithm
                ] :: {
                    o-rdf:Type(?cls, owl:Class),
                    o-rdfs:Label(?cls, ?label),
                    ottr:Triple(?cls, ex:naturalLanguageDefinition, ?definition),
                    ax:SubClassOf(?cls, ex:EncodedAlgorithm),
                    rstr:ObjectSomeValuesFrom(_:r1, ex:prescribedBy, ?algorithm),
                    rstr:ObjectIntersectionOf(_:i2, (ex:EncodedAlgorithm, _:r1)),
                    ax:EquivalentClass(?cls, _:i2)
                } .
                """);

        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLDataFactory df = manager.getOWLDataFactory();
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(
                df.getOWLClass(IRI.create("http://example.org/EncodedAlgorithm"))));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(
                df.getOWLObjectProperty(IRI.create("http://example.org/prescribedBy"))));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(
                df.getOWLAnnotationProperty(IRI.create("http://example.org/naturalLanguageDefinition"))));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ontology));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));

        CallToolResult raw = call(ctx, "preview_ontology_template", Map.of(
                "source", "templates/encoded_algorithm.stottr",
                "bindings", Map.of(
                        "cls", "ex:EncodedGradientBoostingAlgorithm",
                        "label", "\"encoded gradient boosting algorithm\"@en-US",
                        "definition", "\"encoded algorithm that is the implementation of a gradient boosting algorithm\"@en-US",
                        "algorithm", "ex:GradientBoostingAlgorithm")));
        assertFalse(Boolean.TRUE.equals(raw.isError()),
                () -> "must not hit result_contract_violation: " + raw.structuredContent());
        Map<String, Object> preview = structured(raw);
        assertEquals(Boolean.TRUE, preview.get("committable"), () -> String.valueOf(preview));
        @SuppressWarnings("unchecked")
        Map<String, Object> preflight = (Map<String, Object>) preview.get("preflight");
        assertNotNull(preflight);
        assertTrue(String.valueOf(preflight).contains("annotation.definition.required"),
                () -> "governance annotation.definition.required should be present: " + preflight);
        assertTrue(String.valueOf(preflight).contains("policy_effects"),
                () -> "policy_effects should be present: " + preflight);
    }

    @Test
    @SuppressWarnings("unchecked")
    void inspectExposesOttrAndPatternIrParameterSignaturesWithoutFakeTabularColumns(@TempDir Path project)
            throws Exception {
        writePolicy(project);
        Path templatesDir = project.resolve("templates");
        Files.createDirectories(templatesDir);
        Files.writeString(templatesDir.resolve("encoded_algorithm.stottr"), """
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix ex: <http://example.org/> .

                ex:encoded_algorithm[
                    ! owl:Class ?cls,
                    rdfs:Literal ?label,
                    ? rdfs:Literal ?note = "default note"@en,
                    owl:Class ?algorithm
                ] :: {
                    o-rdf:Type(?cls, owl:Class),
                    ax:SubClassOf(?cls, ex:EncodedAlgorithm)
                } .
                """);
        Files.writeString(templatesDir.resolve("encoded_algorithm.pattern.yaml"), """
                id: encoded_algorithm
                description: Encoded algorithm pattern
                prefixes:
                  ex: http://example.org/
                parameters:
                  - name: cls
                    type: owl:Class
                    required: true
                    non_blank: true
                  - name: algorithm
                    type: owl:Class
                    required: true
                entities:
                  - role: entity
                    type: class
                    iri: "{{cls}}"
                axioms:
                  - axiom_type: subclass_of
                    sub: "{{@entity}}"
                    super: ex:EncodedAlgorithm
                """);
        Files.writeString(templatesDir.resolve("encoded_algorithm.tsv"),
                "ID\tLabel\nID\tLABEL\nex:T1\tTerm\n");

        ToolContext ctx = context(project);

        // 1. stOTTR: columns is empty (not tabular), templates exposes full signature + params
        Map<String, Object> ottrInspected = structured(call(ctx, "inspect_ontology_template", Map.of(
                "source", "templates/encoded_algorithm.stottr")));
        assertEquals(Boolean.TRUE, ottrInspected.get("valid"), () -> String.valueOf(ottrInspected));
        assertEquals(0, ottrInspected.get("column_count"));
        assertEquals(List.of(), ottrInspected.get("columns"));
        List<Map<String, Object>> ottrTemplates = (List<Map<String, Object>>) ottrInspected.get("templates");
        assertEquals(1, ottrTemplates.size(), () -> String.valueOf(ottrInspected));
        Map<String, Object> sig = ottrTemplates.get(0);
        assertEquals("ex:encoded_algorithm", sig.get("name"));
        assertEquals("http://example.org/encoded_algorithm", sig.get("iri"));
        assertEquals("template", sig.get("kind"));
        assertEquals(4, sig.get("parameter_count"));
        assertEquals(0, sig.get("instance_count"));
        List<Map<String, Object>> params = (List<Map<String, Object>>) sig.get("parameters");
        assertEquals("cls", params.get(0).get("name"));
        assertEquals("owl:Class", params.get(0).get("type"));
        assertEquals(Boolean.TRUE, params.get(0).get("required"));
        assertEquals(Boolean.TRUE, params.get(0).get("non_blank"));
        assertEquals("note", params.get(2).get("name"));
        assertEquals(Boolean.TRUE, params.get(2).get("optional"));
        assertEquals(Boolean.FALSE, params.get(2).get("required"));
        assertEquals("\"default note\"@en", params.get(2).get("default"));

        // 2. Pattern IR: columns is empty, templates exposes pattern signature + params
        Map<String, Object> irInspected = structured(call(ctx, "inspect_ontology_template", Map.of(
                "source", "templates/encoded_algorithm.pattern.yaml")));
        assertEquals(Boolean.TRUE, irInspected.get("valid"), () -> String.valueOf(irInspected));
        assertEquals(0, irInspected.get("column_count"));
        List<Map<String, Object>> irTemplates = (List<Map<String, Object>>) irInspected.get("templates");
        assertEquals(1, irTemplates.size(), () -> String.valueOf(irInspected));
        assertEquals("encoded_algorithm", irTemplates.get(0).get("name"));
        assertEquals("pattern", irTemplates.get(0).get("kind"));
        assertEquals(2, irTemplates.get(0).get("parameter_count"));

        // 3. ROBOT TSV: columns is populated, templates is empty
        Map<String, Object> robotInspected = structured(call(ctx, "inspect_ontology_template", Map.of(
                "source", "templates/encoded_algorithm.tsv")));
        assertEquals(Boolean.TRUE, robotInspected.get("valid"));
        assertEquals(2, robotInspected.get("column_count"));
        assertEquals(List.of(), robotInspected.get("templates"));
    }

    private static ToolContext context(Path project) throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ONTOLOGY));
        OWLDataFactory data = manager.getOWLDataFactory();
        manager.addAxiom(ontology, data.getOWLDeclarationAxiom(
                data.getOWLClass(IRI.create(ONTOLOGY + "#Root"))));
        manager.setOntologyDocumentIRI(ontology, IRI.create(project.resolve("ontology.ttl").toUri()));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ontology));
        return new ToolContext(access, new McpServerController(access));
    }

    private static void writePolicy(Path project) throws Exception {
        String policy = ProjectPolicyFixtures.minimalPolicy("template-live", ONTOLOGY)
                + "prefixes:\n  ex: http://example.org/\n"
                + "validation:\n"
                + "  required_stages: [structural]\n"
                + "  fail_on: error\n";
        ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"), policy);
    }

    private static CallToolResult call(ToolContext context, String name,
            Map<String, Object> arguments) {
        ToolRegistry registry = new ToolRegistry();
        TemplateTools.register(registry, context);
        ChangeSetTools.register(registry, context);
        for (SyncToolSpecification specification : registry.build()) {
            if (name.equals(specification.tool().name())) {
                return specification.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(name, arguments));
            }
        }
        throw new AssertionError("No tool named " + name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult result) {
        return (Map<String, Object>) result.structuredContent();
    }
}
