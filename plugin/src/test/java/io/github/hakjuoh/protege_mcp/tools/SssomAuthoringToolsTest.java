package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.prefs.Preferences;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class SssomAuthoringToolsTest {

    private static final String ONTOLOGY = "https://example.org/ontology";
    private Preferences preferences;
    private boolean savedReadOnly;
    private boolean savedConfirm;

    @BeforeEach
    void pinPrefs() {
        preferences = McpConfig.prefs();
        savedReadOnly = preferences.getBoolean(McpConfig.KEY_READ_ONLY, false);
        savedConfirm = preferences.getBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
        preferences.putBoolean(McpConfig.KEY_READ_ONLY, false);
        preferences.putBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
    }

    @AfterEach
    void restorePrefs() {
        preferences.putBoolean(McpConfig.KEY_READ_ONLY, savedReadOnly);
        preferences.putBoolean(McpConfig.KEY_CONFIRM_WRITES, savedConfirm);
    }

    @Test
    void liveAdapterSupportsUpdateMappingMetadataAndOntologyExtraction(@TempDir Path temporary)
            throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project"));
        String policy = ProjectPolicyFixtures.minimalPolicy("mapping-live", ONTOLOGY)
                .replace("plugin_version: '>=0.9.0'", "plugin_version: '>=0.9.0'")
                + "prefixes:\n  skos: http://www.w3.org/2004/02/skos/core#\n"
                + "  CHEBI: http://purl.obolibrary.org/obo/CHEBI_\n"
                + "mappings:\n"
                + "  path: .protege-mcp/mappings.sssom.tsv\n"
                + "validation:\n  required_stages: [structural]\n";
        ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"), policy);
        Files.writeString(project.resolve("ontology.ttl"), "# fixture\n");

        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = man.getOWLDataFactory();
        OWLOntology ont = man.createOntology(IRI.create(ONTOLOGY));
        IRI a = IRI.create(ONTOLOGY + "#A");
        IRI b = IRI.create(ONTOLOGY + "#B");
        man.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(a)));
        man.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(b)));
        man.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getOWLAnnotationProperty(IRI.create("http://www.geneontology.org/formats/oboInOwl#hasDbXref")),
                a, df.getOWLLiteral("CHEBI:100")));
        man.setOntologyDocumentIRI(ont, IRI.create(project.resolve("ontology.ttl").toUri()));

        OntologyAccess access = HeadlessAccess.over(FakeModelManager.over(ont));
        McpServerController controller = new McpServerController(access);
        ToolContext ctx = new ToolContext(access, controller);

        Map<String, Object> empty = structured(call(ctx, "list_mappings", Map.of()));
        String rev0 = String.valueOf(empty.get("mapping_revision"));

        Map<String, Object> added = structured(call(ctx, "add_mapping", Map.of(
                "expected_mapping_revision", rev0,
                "mapping", Map.of(
                        "subject_id", ONTOLOGY + "#A",
                        "predicate_id", "skos:closeMatch",
                        "object_id", ONTOLOGY + "#B",
                        "mapping_justification", "semapv:ManualMappingCuration"),
                "mapping_set_id", "https://example.org/mappings",
                "license", "https://creativecommons.org/licenses/by/4.0/",
                "confirm", true)));
        String rev1 = String.valueOf(added.get("mapping_revision"));

        Map<String, Object> listed = structured(call(ctx, "list_mappings", Map.of()));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) listed.get("items");
        String id1 = String.valueOf(items.get(0).get("mapping_id"));

        Map<String, Object> updated = structured(call(ctx, "update_mapping", Map.of(
                "expected_mapping_revision", rev1,
                "mapping_id", id1,
                "patch", Map.of("predicate_id", "skos:exactMatch", "confidence", "0.9"),
                "confirm", true)));
        assertEquals(true, updated.get("committed"));
        String rev2 = String.valueOf(updated.get("mapping_revision"));

        Map<String, Object> metaUpdated = structured(call(ctx, "update_mapping_set_metadata", Map.of(
                "expected_mapping_revision", rev2,
                "metadata", Map.of("mapping_set_title", "Live Test Set"),
                "prefix_map", Map.of("ex", ONTOLOGY + "#", "iof-constr", "https://spec.industrialontologies.org/ontology/construct/"),
                "confirm", true)));
        assertEquals(true, metaUpdated.get("committed"));
        @SuppressWarnings("unchecked")
        Map<String, Object> meta = (Map<String, Object>) metaUpdated.get("metadata");
        assertEquals("Live Test Set", meta.get("mapping_set_title"));

        CallToolResult badPrefix = call(ctx, "update_mapping_set_metadata", Map.of(
                "expected_mapping_revision", String.valueOf(metaUpdated.get("mapping_revision")),
                "prefix_map", Map.of("\"iof-constr\"", "https://spec.industrialontologies.org/ontology/construct/"),
                "confirm", true));
        assertTrue(Boolean.TRUE.equals(badPrefix.isError()));
        Map<String, Object> badPrefixBody = structured(badPrefix);
        assertEquals("invalid_prefix_declaration", badPrefixBody.get("code"));
        assertEquals(true, ((Map<?, ?>) badPrefixBody.get("details")).get("effects_prevented"));

        Map<String, Object> triage0 = structured(call(ctx, "preview_mapping_triage", Map.of()));
        String candRev0 = String.valueOf(triage0.get("candidate_revision"));
        CallToolResult extractedRes = call(ctx, "extract_mappings_from_ontology", Map.of(
                "expected_candidate_revision", candRev0,
                "mode", "replace",
                "confirm", true));
        assertFalse(Boolean.TRUE.equals(extractedRes.isError()),
                () -> "extract failed: " + extractedRes.structuredContent());
        Map<String, Object> extracted = structured(extractedRes);
        assertEquals(true, extracted.get("committed"));
        assertEquals(1, extracted.get("extracted_count"));

        // Read-only mode fails closed
        preferences.putBoolean(McpConfig.KEY_READ_ONLY, true);
        CallToolResult denied = call(ctx, "update_mapping", Map.of(
                "expected_mapping_revision", String.valueOf(metaUpdated.get("mapping_revision")),
                "mapping_id", id1,
                "patch", Map.of("comment", "blocked"),
                "confirm", true));
        assertTrue(Boolean.TRUE.equals(denied.isError()));
        assertEquals("read_only", structured(denied).get("code"));
        assertFalse(Files.exists(project.resolve(".protege-mcp/mappings.sssom.tsv.tmp")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void liveTriageReasonerCheckFailsClosedWithoutSelectedReasoner(@TempDir Path temporary)
            throws Exception {
        Path project = Files.createDirectories(temporary.resolve("project-no-reasoner"));
        String policy = ProjectPolicyFixtures.minimalPolicy("mapping-reasoner", ONTOLOGY)
                + "prefixes:\n  skos: http://www.w3.org/2004/02/skos/core#\n"
                + "mappings:\n  path: .protege-mcp/mappings.sssom.tsv\n"
                + "validation:\n  required_stages: [structural]\n";
        ProjectPolicyFixtures.writePolicy(project.resolve(".protege-mcp/project.yaml"), policy);
        Files.writeString(project.resolve("ontology.ttl"), "# fixture\n");

        OWLOntologyManager man = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = man.getOWLDataFactory();
        OWLOntology ont = man.createOntology(IRI.create(ONTOLOGY));
        IRI a = IRI.create(ONTOLOGY + "#A");
        IRI b = IRI.create(ONTOLOGY + "#B");
        man.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(a)));
        man.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLClass(b)));
        man.setOntologyDocumentIRI(ont, IRI.create(project.resolve("ontology.ttl").toUri()));

        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ont));
        McpServerController controller = new McpServerController(access);
        ToolContext ctx = new ToolContext(access, controller);

        Map<String, Object> empty = structured(call(ctx, "preview_mapping_triage", Map.of()));
        String candRev = String.valueOf(empty.get("candidate_revision"));
        CallToolResult staged = call(ctx, "stage_mapping_candidates", Map.of(
                "expected_candidate_revision", candRev,
                "mode", "replace",
                "mapping_set_id", "https://example.org/mappings",
                "license", "https://creativecommons.org/licenses/by/4.0/",
                "records", List.of(Map.of(
                        "subject_id", ONTOLOGY + "#A",
                        "predicate_id", "skos:exactMatch",
                        "object_id", ONTOLOGY + "#B",
                        "mapping_justification", "semapv:ManualMappingCuration")),
                "confirm", true));
        assertFalse(Boolean.TRUE.equals(staged.isError()), () -> String.valueOf(staged.structuredContent()));

        Map<String, Object> preview = structured(call(ctx, "preview_mapping_triage", Map.of(
                "semantic_check", "reasoner")));
        List<Map<String, Object>> findings = (List<Map<String, Object>>) preview.get("semantic_findings");
        assertTrue(findings != null && findings.stream().anyMatch(
                f -> "reasoner_check_error".equals(f.get("kind"))
                        && String.valueOf(f.get("message")).contains("No reasoner is selected")),
                () -> "expected clean fail-closed reasoner_check_error: " + findings);
    }

    private static CallToolResult call(ToolContext context, String name,
            Map<String, Object> arguments) {
        ToolRegistry registry = new ToolRegistry();
        MappingTools.register(registry, context);
        for (SyncToolSpecification spec : registry.build()) {
            if (name.equals(spec.tool().name())) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(name, arguments));
            }
        }
        throw new AssertionError("No mapping tool named " + name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult result) {
        return (Map<String, Object>) result.structuredContent();
    }
}
