package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.vocab.OWLRDFVocabulary;

import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class EntityResolutionStrictAmbiguityTest {

    private static final String MOD = "http://example.org/mod#";
    private static final String IMP = "http://example.org/imp#";

    private record Fixture(OWLOntologyManager manager, OWLOntology active, OWLModelManager mm,
            ToolContext ctx) {
    }

    private Fixture ambiguousLabelFixture() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLOntology imported = manager.createOntology(IRI.create("http://example.org/imp"));
        OWLClass impCell = df.getOWLClass(IRI.create(IMP + "Cell_Deprecated"));
        manager.addAxiom(imported, df.getOWLDeclarationAxiom(impCell));
        manager.addAxiom(imported, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), impCell.getIRI(), df.getOWLLiteral("Cell")));
        manager.addAxiom(imported, df.getOWLAnnotationAssertionAxiom(
                df.getOWLAnnotationProperty(OWLRDFVocabulary.OWL_DEPRECATED.getIRI()),
                impCell.getIRI(), df.getOWLLiteral(true)));

        OWLOntology active = manager.createOntology(IRI.create("http://example.org/mod"));
        manager.applyChange(new AddImport(active,
                df.getOWLImportsDeclaration(IRI.create("http://example.org/imp"))));
        OWLClass modCell = df.getOWLClass(IRI.create(MOD + "Cell_Active"));
        OWLClass target = df.getOWLClass(IRI.create(MOD + "Entity"));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(modCell));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(target));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), modCell.getIRI(), df.getOWLLiteral("Cell")));
        TurtleDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("mod:", MOD);
        fmt.setPrefix("imp:", IMP);
        manager.setOntologyFormat(active, fmt);

        OWLModelManager mm = FakeModelManager.over(active);
        OntologyAccess access = HeadlessAccess.over(mm);
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        return new Fixture(manager, active, mm, ctx);
    }

    @Test
    void strictApplyAndPreviewRejectAmbiguousDisplayLabelWithBoundedCandidates() throws Exception {
        Fixture f = ambiguousLabelFixture();
        int before = f.active().getAxiomCount();

        Map<String, Object> op = new LinkedHashMap<>();
        op.put("op", "add");
        op.put("axiom_type", "subclass_of");
        op.put("sub", "Cell");
        op.put("super", "Entity");

        // ChangePlanner / preview_change_set
        ToolArgException planEx = assertThrows(ToolArgException.class,
                () -> ChangePlanner.plan(f.mm(), List.of(op), true));
        assertAmbiguousCandidateDetails(planEx.code(), planEx.details(), 2);

        // apply_changes tool with strict=true
        CallToolResult applyRes = call(f.ctx(), "apply_changes", Map.of(
                "operations", List.of(op),
                "strict", true));
        assertEquals(Boolean.TRUE, applyRes.isError());
        Map<String, Object> applyBody = structured(applyRes);
        assertEquals("ambiguous_entity", applyBody.get("code"), () -> String.valueOf(applyBody));
        @SuppressWarnings("unchecked")
        Map<String, Object> details = (Map<String, Object>) applyBody.get("details");
        assertAmbiguousCandidateDetails((String) applyBody.get("code"), details, 2);

        // add_subclass_of tool with strict=true
        CallToolResult subRes = call(f.ctx(), "add_subclass_of", Map.of(
                "child", "Cell",
                "parent", "Entity",
                "strict", true));
        assertEquals(Boolean.TRUE, subRes.isError());
        assertEquals("ambiguous_entity", structured(subRes).get("code"));

        // preview_changes tool with strict=true
        CallToolResult prevRes = call(f.ctx(), "preview_changes", Map.of(
                "operations", List.of(op),
                "strict", true));
        assertEquals(Boolean.TRUE, prevRes.isError());
        assertEquals("ambiguous_entity", structured(prevRes).get("code"));

        // create_term referencing ambiguous parent with strict=true
        CallToolResult termRes = call(f.ctx(), "create_term", Map.of(
                "iri", MOD + "TCell",
                "label", "T Cell",
                "parents", List.of("Cell"),
                "strict", true));
        assertEquals(Boolean.TRUE, termRes.isError());
        assertEquals("ambiguous_entity", structured(termRes).get("code"));

        // create_terms batch referencing ambiguous parent with strict=true
        CallToolResult termsRes = call(f.ctx(), "create_terms", Map.of(
                "terms", List.of(Map.of(
                        "iri", MOD + "BCell",
                        "label", "B Cell",
                        "parents", List.of("Cell"))),
                "strict", true));
        assertEquals(Boolean.TRUE, termsRes.isError());
        assertEquals("ambiguous_entity", structured(termsRes).get("code"));

        // create_property referencing ambiguous domain with strict=true
        CallToolResult propRes = call(f.ctx(), "create_property", Map.of(
                "iri", MOD + "hasPart",
                "label", "has part",
                "domain", "Cell",
                "strict", true));
        assertEquals(Boolean.TRUE, propRes.isError());
        assertEquals("ambiguous_entity", structured(propRes).get("code"));

        assertEquals(before, f.active().getAxiomCount(), "nothing applied on strict ambiguity");
    }

    @Test
    void strictAmbiguousManchesterExpressionRaisesAmbiguousEntityNotParseError() throws Exception {
        Fixture f = ambiguousLabelFixture();
        Map<String, Object> op = new LinkedHashMap<>();
        op.put("op", "add");
        op.put("axiom_type", "subclass_of");
        op.put("sub", "Entity");
        op.put("super", "Cell and Entity");

        ToolArgException ex = assertThrows(ToolArgException.class,
                () -> ChangePlanner.plan(f.mm(), List.of(op), true));
        assertEquals("ambiguous_entity", ex.code());
        assertNotNull(ex.details().get("candidates"));
    }

    @Test
    void strictCandidateListIsBoundedAtTwentyFiveAndExplicitCurieOrIriSucceeds() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLOntology active = manager.createOntology(IRI.create("http://example.org/many"));
        OWLClass parent = df.getOWLClass(IRI.create(MOD + "Root"));
        manager.addAxiom(active, df.getOWLDeclarationAxiom(parent));
        for (int i = 0; i < 30; i++) {
            OWLClass node = df.getOWLClass(IRI.create(MOD + String.format("Node_%02d", i)));
            manager.addAxiom(active, df.getOWLDeclarationAxiom(node));
            manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(
                    df.getRDFSLabel(), node.getIRI(), df.getOWLLiteral("Node")));
        }
        TurtleDocumentFormat fmt = new TurtleDocumentFormat();
        fmt.setPrefix("mod:", MOD);
        manager.setOntologyFormat(active, fmt);

        OWLModelManager mm = FakeModelManager.over(active);
        Map<String, Object> ambiguousOp = new LinkedHashMap<>();
        ambiguousOp.put("op", "add");
        ambiguousOp.put("axiom_type", "subclass_of");
        ambiguousOp.put("sub", "Node");
        ambiguousOp.put("super", "Root");
        ToolArgException ex = assertThrows(ToolArgException.class,
                () -> ChangePlanner.plan(mm, List.of(ambiguousOp), true));
        assertEquals("ambiguous_entity", ex.code());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) ex.details().get("candidates");
        assertNotNull(candidates);
        assertEquals(25, candidates.size());
        assertEquals(30, ex.details().get("total_candidates"));
        assertEquals(true, ex.details().get("candidates_truncated"));

        // Disambiguating via CURIE or full IRI succeeds cleanly in strict mode.
        OWLClass chosen = EntityResolver.resolveClass(mm, "mod:Node_00");
        assertEquals(MOD + "Node_00", chosen.getIRI().toString());
    }

    @SuppressWarnings("unchecked")
    private static void assertAmbiguousCandidateDetails(String code, Map<String, Object> details,
            int expectedTotal) {
        assertEquals("ambiguous_entity", code);
        assertNotNull(details);
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) details.get("candidates");
        assertNotNull(candidates);
        assertEquals(expectedTotal, candidates.size());
        boolean sawDeprecated = false;
        boolean sawActiveOnt = false;
        for (Map<String, Object> candidate : candidates) {
            assertNotNull(candidate.get("iri"));
            assertNotNull(candidate.get("label"));
            assertNotNull(candidate.get("ontology_iri"));
            assertInstanceOf(Boolean.class, candidate.get("deprecated"));
            if (Boolean.TRUE.equals(candidate.get("deprecated"))) {
                sawDeprecated = true;
            }
            if ("http://example.org/mod".equals(candidate.get("ontology_iri"))) {
                sawActiveOnt = true;
            }
        }
        assertTrue(sawDeprecated, "deprecated candidate must be flagged");
        assertTrue(sawActiveOnt, "active ontology IRI must be attributed");
        assertFalse(Boolean.TRUE.equals(details.get("candidates_truncated")));
    }

    private static CallToolResult call(ToolContext ctx, String name, Map<String, Object> args) {
        ToolRegistry registry = new ToolRegistry(ctx.audit());
        WriteTools.register(registry, ctx);
        PreviewTools.register(registry, ctx);
        CurationTools.register(registry, ctx);
        ChangeSetTools.register(registry, ctx);
        for (SyncToolSpecification spec : registry.build()) {
            if (name.equals(spec.tool().name())) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(name, args));
            }
        }
        throw new AssertionError("Missing tool " + name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult res) {
        return (Map<String, Object>) res.structuredContent();
    }
}
