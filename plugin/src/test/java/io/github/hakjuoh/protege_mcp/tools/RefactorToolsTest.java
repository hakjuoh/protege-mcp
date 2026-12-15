package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * End-to-end tests for all 6 Protégé Refactor-parity tools (2 extended + 4 new) routed through
 * {@link ToolCatalog} / {@link ToolRegistry} so both input schemas and strict typed output schemas
 * are validated on every call.
 */
class RefactorToolsTest {

    private static final String NS = "http://example.org/ref#";

    private record Harness(
            OWLOntologyManager om,
            OWLDataFactory df,
            OWLOntology active,
            OWLOntology imported,
            McpServerController controller,
            Map<String, SyncToolSpecification> tools) {
    }

    private static Harness createHarness() throws Exception {
        OWLOntologyManager om = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = om.getOWLDataFactory();
        OWLOntology imported = om.createOntology(IRI.create("http://example.org/base"));
        OWLOntology active = om.createOntology(IRI.create("http://example.org/app"));
        om.applyChange(new AddImport(active, df.getOWLImportsDeclaration(
                IRI.create("http://example.org/base"))));
        OWLModelManager baseMm = FakeModelManager.withNoReasonerSelected(active);
        OWLModelManager mm = (OWLModelManager) Proxy.newProxyInstance(
                OWLModelManager.class.getClassLoader(),
                new Class<?>[] {OWLModelManager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "createNewOntology" -> om.createOntology((OWLOntologyID) args[0]);
                    case "setActiveOntology" -> null;
                    default -> method.invoke(baseMm, args);
                });
        OntologyAccess access = HeadlessAccess.over(mm);
        McpServerController controller = new McpServerController(access);
        ToolContext ctx = new ToolContext(access, controller);
        Map<String, SyncToolSpecification> tools = ToolCatalog.buildAll(ctx).stream()
                .collect(Collectors.toMap(s -> s.tool().name(), Function.identity()));
        return new Harness(om, df, active, imported, controller, tools);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> callOk(
            Harness h, String toolName, Map<String, Object> args) {
        SyncToolSpecification spec = h.tools().get(toolName);
        assertNotNull(spec, "Missing tool " + toolName);
        CallToolResult res = spec.callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest(toolName, args));
        assertFalse(Boolean.TRUE.equals(res.isError()),
                () -> toolName + " failed: " + res.structuredContent());
        return (Map<String, Object>) res.structuredContent();
    }

    @Test
    void multiModuleRenameEntityAndBatchRenameRoundTripViaChangeSet() throws Exception {
        Harness h = createHarness();
        OWLClass oldCls = h.df().getOWLClass(IRI.create(NS + "OldTerm"));
        OWLClass parent = h.df().getOWLClass(IRI.create(NS + "Parent"));
        IRI skosDef = IRI.create("http://www.w3.org/2004/02/skos/core#definition");
        var skosDefProp = h.df().getOWLAnnotationProperty(skosDef);
        h.om().addAxiom(h.imported(), h.df().getOWLDeclarationAxiom(skosDefProp));
        h.om().addAxiom(h.imported(), h.df().getOWLDeclarationAxiom(oldCls));
        h.om().addAxiom(h.imported(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), oldCls.getIRI(), h.df().getOWLLiteral("Old Term")));
        h.om().addAxiom(h.imported(), h.df().getOWLAnnotationAssertionAxiom(
                skosDefProp, oldCls.getIRI(), h.df().getOWLLiteral("An old test term.")));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(skosDefProp));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(parent));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                h.df().getRDFSLabel(), parent.getIRI(), h.df().getOWLLiteral("Parent")));
        h.om().addAxiom(h.active(), h.df().getOWLAnnotationAssertionAxiom(
                skosDefProp, parent.getIRI(), h.df().getOWLLiteral("A parent test term.")));
        h.om().addAxiom(h.active(), h.df().getOWLSubClassOfAxiom(parent, oldCls));

        // 1. rename_entity with scope=imports_closure, preview=true -> commit_change_set
        Map<String, Object> preview = callOk(h, "rename_entity", Map.of(
                "entity", oldCls.getIRI().toString(),
                "new_iri", NS + "NewTerm",
                "scope", "imports_closure",
                "preview", true));
        assertEquals(true, preview.get("preview"));
        assertEquals("imports_closure", preview.get("scope"));
        assertNotNull(preview.get("change_set_id"));
        assertEquals(true, preview.get("committable"),
                () -> "reasons: " + preview.get("committable_reasons")
                        + " preflight: " + preview.get("preflight"));

        Map<String, Object> commit = callOk(h, "commit_change_set", Map.of(
                "change_set_id", preview.get("change_set_id"),
                "expected_revision", preview.get("base_revision")));
        assertEquals(true, commit.get("committed"));
        assertTrue(h.imported().containsClassInSignature(IRI.create(NS + "NewTerm")));
        assertTrue(h.active().containsClassInSignature(IRI.create(NS + "NewTerm")));
        assertFalse(h.imported().containsClassInSignature(oldCls.getIRI()));

        // 2. rename_entities (iris_to_labels) with preview=true -> commit_change_set
        Map<String, Object> iriPreview = callOk(h, "rename_entities", Map.of(
                "mode", "iris_to_labels",
                "scope", "imports_closure",
                "id_prefix", "http://example.org/id/",
                "id_prefix_token", "EX_",
                "id_digits", 4,
                "namespace_filter", NS,
                "gates", List.of("profile"),
                "preview", true));
        assertEquals(true, iriPreview.get("preview"));
        assertEquals("iris_to_labels", iriPreview.get("mode"));
        assertEquals(2, ((Number) iriPreview.get("renamed_entities")).intValue());
        assertEquals(true, iriPreview.get("committable"),
                () -> "reasons: " + iriPreview.get("committable_reasons"));

        Map<String, Object> iriCommit = callOk(h, "commit_change_set", Map.of(
                "change_set_id", iriPreview.get("change_set_id"),
                "expected_revision", iriPreview.get("base_revision")));
        assertEquals(true, iriCommit.get("committed"));
        assertTrue(h.active().containsClassInSignature(IRI.create("http://example.org/id/EX_0001")));
    }

    @Test
    void setOntologyIdCascadesAndHonorsReadOnly() throws Exception {
        Harness h = createHarness();
        OWLClass widget = h.df().getOWLClass(IRI.create("http://example.org/app#Widget"));
        h.om().addAxiom(h.active(), h.df().getOWLDeclarationAxiom(widget));
        h.om().applyChange(new AddImport(
                h.imported(), h.df().getOWLImportsDeclaration(IRI.create("http://example.org/app"))));

        boolean prevReadOnly = McpConfig.prefs().getBoolean(McpConfig.KEY_READ_ONLY, false);
        try {
            McpConfig.prefs().putBoolean(McpConfig.KEY_READ_ONLY, true);
            Map<String, Object> preview = callOk(h, "set_ontology_id", Map.of(
                    "ontology_iri", "http://example.org/app_v2",
                    "update_entity_iris", true,
                    "update_imports", true,
                    "preview", true));
            assertEquals(true, preview.get("preview"));
            assertEquals(1, ((Number) preview.get("entity_renames")).intValue());
            assertEquals(1, ((Number) preview.get("updated_imports")).intValue());

            McpConfig.prefs().putBoolean(McpConfig.KEY_READ_ONLY, false);
            Map<String, Object> applied = callOk(h, "set_ontology_id", Map.of(
                    "ontology_iri", "http://example.org/app_v2",
                    "update_entity_iris", true,
                    "update_imports", true));
            assertEquals("http://example.org/app_v2", applied.get("ontology_iri"));
            assertTrue(h.active().containsClassInSignature(IRI.create("http://example.org/app_v2#Widget")));
        } finally {
            McpConfig.prefs().putBoolean(McpConfig.KEY_READ_ONLY, prevReadOnly);
        }
    }

    @Test
    void refactorAxiomsTransferAxiomsAndMergeOntologiesValidateTypedOutputs() throws Exception {
        Harness h = createHarness();
        OWLClass a = h.df().getOWLClass(IRI.create(NS + "A"));
        OWLClass b = h.df().getOWLClass(IRI.create(NS + "B"));
        OWLClass c = h.df().getOWLClass(IRI.create(NS + "C"));
        OWLObjectProperty p = h.df().getOWLObjectProperty(IRI.create(NS + "p"));
        h.om().addAxiom(h.active(), h.df().getOWLSubClassOfAxiom(
                a, h.df().getOWLObjectIntersectionOf(b, c)));
        h.om().addAxiom(h.active(), h.df().getOWLSubClassOfAxiom(
                b, h.df().getOWLObjectMinCardinality(1, p, c)));

        Map<String, Object> splitPreview = callOk(h, "refactor_axioms", Map.of(
                "operation", "split_subclass_axioms",
                "preview", true));
        assertEquals(true, splitPreview.get("preview"));
        assertEquals(1, ((Number) splitPreview.get("axioms_removed")).intValue());
        assertEquals(2, ((Number) splitPreview.get("axioms_added")).intValue());

        Map<String, Object> splitApplied = callOk(h, "refactor_axioms", Map.of(
                "operation", "split_subclass_axioms"));
        assertEquals(false, splitApplied.get("preview"));
        assertEquals(2, ((Number) splitApplied.get("axioms_added")).intValue());

        Map<String, Object> min1Applied = callOk(h, "refactor_axioms", Map.of(
                "operation", "convert_min1_to_some"));
        assertEquals(1, ((Number) min1Applied.get("axioms_added")).intValue());

        // transfer_axioms copy to new ontology
        Map<String, Object> transferPreview = callOk(h, "transfer_axioms", Map.of(
                "action", "copy",
                "target_ontology", "http://example.org/base",
                "axiom_types", List.of("SubClassOf"),
                "referenced_entities", List.of(a.getIRI().toString()),
                "preview", true));
        assertEquals(true, transferPreview.get("preview"));
        assertEquals(2, ((Number) transferPreview.get("matched_axioms")).intValue());
        assertNotNull(transferPreview.get("change_set_id"));

        Map<String, Object> transferNew = callOk(h, "transfer_axioms", Map.of(
                "action", "copy",
                "new_ontology_iri", "http://example.org/extracted",
                "keep_active", true,
                "axiom_types", List.of("SubClassOf"),
                "referenced_entities", List.of(a.getIRI().toString())));
        assertEquals(true, transferNew.get("created_new_ontology"));
        assertEquals(2, ((Number) transferNew.get("axioms_added")).intValue());

        // merge_ontologies
        Map<String, Object> mergePreview = callOk(h, "merge_ontologies", Map.of(
                "source_ontologies", List.of("http://example.org/base"),
                "target_ontology", "http://example.org/app",
                "preview", true));
        assertEquals(true, mergePreview.get("preview"));
        assertEquals(1, ((Number) mergePreview.get("imports_removed")).intValue());

        Map<String, Object> mergeApplied = callOk(h, "merge_ontologies", Map.of(
                "source_ontologies", List.of("http://example.org/base"),
                "target_ontology", "http://example.org/app"));
        assertEquals(true, mergeApplied.get("merged"));
        assertEquals(1, ((Number) mergeApplied.get("imports_removed")).intValue());
    }
}
