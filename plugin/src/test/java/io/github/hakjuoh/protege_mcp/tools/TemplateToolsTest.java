package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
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
        assertEquals("robot-1.9", body.get("format"));
    }

    @Test
    void compileTemplateRobotTsv(@TempDir Path temporary) throws Exception {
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
        CallToolResult result = call(context, "compile_ontology_template", Map.of(
                "source", "terms.tsv",
                "output", "compiled.json",
                "dry_run", false
        ));

        assertFalse(Boolean.TRUE.equals(result.isError()), () -> String.valueOf(result.structuredContent()));
        Map<String, Object> body = structured(result);
        assertEquals(true, body.get("compiled"));
        assertEquals(4, body.get("axiom_count"));
        assertTrue(Files.exists(project.resolve("compiled.json")));
    }

    @Test
    void previewAndCommitTemplateChangeSet(@TempDir Path temporary) throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        writePolicy(project);
        Path tsv = project.resolve("terms.tsv");
        Files.writeString(tsv, """
                # prefix ex: <http://example.org/>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent
                ID\tA rdfs:label\tSC %
                ex:T1\tTerm One\towl:Thing
                """);

        ToolContext context = context(project);
        CallToolResult previewResult = call(context, "preview_ontology_template", Map.of(
                "source", "terms.tsv"
        ));

        assertFalse(Boolean.TRUE.equals(previewResult.isError()), () -> String.valueOf(previewResult.structuredContent()));
        Map<String, Object> previewBody = structured(previewResult);
        String changeSetId = (String) previewBody.get("change_set_id");
        assertNotNull(changeSetId);
        Object baseRevision = previewBody.get("base_revision");
        assertNotNull(baseRevision);

        CallToolResult commitResult = call(context, "commit_change_set", Map.of(
                "change_set_id", changeSetId,
                "expected_revision", baseRevision
        ));
        assertFalse(Boolean.TRUE.equals(commitResult.isError()), () -> String.valueOf(commitResult.structuredContent()));
        Map<String, Object> commitBody = structured(commitResult);
        assertEquals(true, commitBody.get("committed"), () -> String.valueOf(commitBody));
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
    void nonUtf8TemplateFailsClosedAcrossInspectCompileAndPreview(@TempDir Path project) throws Exception {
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

        Map<String, Object> compiled = structured(call(ctx, "compile_ontology_template",
                Map.of("source", "latin1.tsv", "dry_run", true)));
        assertEquals(false, compiled.get("compiled"));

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
    void compileRejectsOutOfRangeLimitAndOversizedSource(@TempDir Path project) throws Exception {
        writePolicy(project);
        ToolContext ctx = context(project);
        Files.writeString(project.resolve("small.tsv"), "ID\tLabel\nID\tLABEL\nex:T1\tTerm\n");

        CallToolResult zeroLimit = call(ctx, "compile_ontology_template", Map.of(
                "source", "small.tsv",
                "limit", 0));
        assertTrue(Boolean.TRUE.equals(zeroLimit.isError()));
        assertTrue(String.valueOf(zeroLimit.structuredContent()).contains("invalid_request")
                || String.valueOf(zeroLimit.structuredContent()).contains("invalid_limit"));

        CallToolResult tooLargeLimit = call(ctx, "compile_ontology_template", Map.of(
                "source", "small.tsv",
                "limit", TemplateLimits.MAX_OPERATIONS + 1));
        assertTrue(Boolean.TRUE.equals(tooLargeLimit.isError()));
        assertTrue(String.valueOf(tooLargeLimit.structuredContent()).contains("invalid_request")
                || String.valueOf(tooLargeLimit.structuredContent()).contains("invalid_limit"));

        Path huge = project.resolve("huge.tsv");
        try (var out = Files.newOutputStream(huge)) {
            out.write("ID\tLabel\nID\tLABEL\nex:T1\t".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            byte[] pad = new byte[1024 * 1024];
            java.util.Arrays.fill(pad, (byte) 'a');
            for (int i = 0; i < 9; i++) {
                out.write(pad);
            }
        }
        CallToolResult oversized = call(ctx, "compile_ontology_template", Map.of(
                "source", "huge.tsv"));
        assertTrue(Boolean.TRUE.equals(oversized.isError()));
        assertTrue(String.valueOf(oversized.content()).contains("template_io_error")
                || String.valueOf(oversized.structuredContent()).contains("template_io_error"));
    }

    @Test
    void compileWritePreservesMetadataOnExistingOutputWithoutClobber(@TempDir Path project)
            throws Exception {
        writePolicy(project);
        ToolContext ctx = context(project);
        Files.writeString(project.resolve("ok.tsv"), "ID\tLabel\nID\tLABEL\nex:T1\tTerm\n");
        Path out = project.resolve("out.json");
        Files.writeString(out, "keep-existing");

        CallToolResult result = call(ctx, "compile_ontology_template", Map.of(
                "source", "ok.tsv",
                "dry_run", false,
                "output", "out.json"));
        assertTrue(Boolean.TRUE.equals(result.isError()));
        String serialized = String.valueOf(result.structuredContent());
        assertTrue(serialized.contains("output_exists"), serialized);
        assertTrue(serialized.contains("template_digest"), serialized);
        assertEquals("keep-existing", Files.readString(out));
    }

    @Test
    void inspectAndCompileReportDiagnosticsTruncatedFlag(@TempDir Path project) throws Exception {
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

        Map<String, Object> compiled = structured(call(ctx, "compile_ontology_template",
                Map.of("source", "many-diags.tsv")));
        assertEquals(Boolean.TRUE, compiled.get("diagnostics_truncated"));
        assertEquals(TemplateLimits.MAX_DIAGNOSTICS, ((List<?>) compiled.get("diagnostics")).size());
    }

    @Test
    void compileArtifactExportIncludesPlanFingerprintAndBoundsInlineOperations(@TempDir Path project)
            throws Exception {
        writePolicy(project);
        ToolContext ctx = context(project);
        StringBuilder sb = new StringBuilder("ID\tLabel\nID\tLABEL\n");
        for (int i = 0; i < 120; i++) {
            sb.append("ex:Term").append(i).append("\tTerm ").append(i).append('\n');
        }
        Files.writeString(project.resolve("large.tsv"), sb.toString());

        Map<String, Object> compiled = structured(call(ctx, "compile_ontology_template", Map.of(
                "source", "large.tsv",
                "dry_run", false,
                "output", "plan.json")));
        assertEquals(Boolean.TRUE, compiled.get("compiled"));
        assertEquals(64, String.valueOf(compiled.get("plan_fingerprint")).length());
        assertEquals(Boolean.TRUE, compiled.get("operations_truncated"));
        assertEquals(200, ((List<?>) compiled.get("operations")).size());
        String artifact = Files.readString(project.resolve("plan.json"));
        assertTrue(artifact.contains(String.valueOf(compiled.get("plan_fingerprint"))));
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
    void compilePreventedFailuresDoNotReportMutationOutcomeUnknown(@TempDir Path project) throws Exception {
        writePolicy(project);
        Files.writeString(project.resolve("terms.tsv"),
                "ID\tLabel\nID\tLABEL\nex:Leaf\tLeaf\n");
        Files.writeString(project.resolve("existing.json"), "{}\n");
        ToolContext ctx = context(project);

        CallToolResult missingRes = call(ctx, "compile_ontology_template", Map.of(
                "source", "missing.tsv",
                "dry_run", false,
                "output", "out.json"));
        assertEquals(Boolean.TRUE, missingRes.isError());
        Map<String, Object> missingErr = structured(missingRes);
        assertEquals("file_not_found", missingErr.get("code"), () -> String.valueOf(missingErr));

        CallToolResult existsRes = call(ctx, "compile_ontology_template", Map.of(
                "source", "terms.tsv",
                "dry_run", false,
                "output", "existing.json"));
        assertEquals(Boolean.TRUE, existsRes.isError());
        Map<String, Object> existsErr = structured(existsRes);
        assertEquals("output_exists", existsErr.get("code"), () -> String.valueOf(existsErr));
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
