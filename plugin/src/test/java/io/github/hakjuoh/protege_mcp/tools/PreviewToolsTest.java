package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;

/** {@link PreviewTools#newEntities} — which entities an add would introduce vs. those already known. */
class PreviewToolsTest {

    private static final String NS = "http://example.org/test#";

    @Test
    void introducesOnlyTrulyNewEntities() throws OWLOntologyCreationException {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/test"));
        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        OWLClass fresh = df.getOWLClass(IRI.create(NS + "Fresh"));
        m.addAxiom(o, df.getOWLDeclarationAxiom(a));
        m.addAxiom(o, df.getOWLDeclarationAxiom(b));
        Set<OWLOntology> closure = o.getImportsClosure();

        // A ⊑ Fresh: Fresh is new, A is already known.
        OWLSubClassOfAxiom add = df.getOWLSubClassOfAxiom(a, fresh);
        Set<OWLEntity> introduced = PreviewTools.newEntities(closure, add);
        assertTrue(introduced.contains(fresh), "Fresh is new");
        assertFalse(introduced.contains(a), "A already exists");

        // A ⊑ B: nothing new.
        assertTrue(PreviewTools.newEntities(closure, df.getOWLSubClassOfAxiom(a, b)).isEmpty(),
                "both operands already exist");
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, Object> previewOps(OWLOntology o,
            java.util.List<java.util.Map<String, Object>> ops, boolean strict) {
        io.modelcontextprotocol.spec.McpSchema.CallToolResult r =
                PreviewTools.preview(FakeModelManager.over(o), ops, strict, null);
        return (java.util.Map<String, Object>) r.structuredContent();
    }

    private static java.util.Map<String, Object> subOp(String op, String sub, String sup) {
        return java.util.Map.of("op", op, "axiom_type", "subclass_of",
                "sub", NS + sub, "super", NS + sup);
    }

    @Test
    @SuppressWarnings("unchecked")
    void previewSimulatesTheBatchInOrderLikeApplyChanges() throws OWLOntologyCreationException {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/sim"));
        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        m.addAxiom(o, df.getOWLSubClassOfAxiom(a, b));

        // [remove Y, add Y] with Y present: apply removes then re-adds it, so both rows take effect.
        java.util.Map<String, Object> summary = (java.util.Map<String, Object>) previewOps(o,
                java.util.List.of(subOp("remove", "A", "B"), subOp("add", "A", "B")), false).get("summary");
        assertTrue(((Number) summary.get("removes")).intValue() == 1
                && ((Number) summary.get("adds")).intValue() == 1
                && ((Number) summary.get("no_ops")).intValue() == 0, "remove-then-add: " + summary);

        // [add X, add X] with X absent: one real add, one no-op (apply reports added=1, no_ops=1).
        summary = (java.util.Map<String, Object>) previewOps(o,
                java.util.List.of(subOp("add", "B", "A"), subOp("add", "B", "A")), false).get("summary");
        assertTrue(((Number) summary.get("adds")).intValue() == 1
                && ((Number) summary.get("no_ops")).intValue() == 1, "add-add: " + summary);

        // [add X, remove X]: the remove cancels the planned add.
        summary = (java.util.Map<String, Object>) previewOps(o,
                java.util.List.of(subOp("add", "B", "A"), subOp("remove", "B", "A")), false).get("summary");
        assertTrue(((Number) summary.get("adds")).intValue() == 1
                && ((Number) summary.get("removes")).intValue() == 1, "add-remove: " + summary);
    }

    @Test
    @SuppressWarnings("unchecked")
    void previewStrictRefusesAnAddThatWouldMintLikeApplyChanges() throws OWLOntologyCreationException {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/strict"));
        java.util.Map<String, Object> out = previewOps(o,
                java.util.List.of(subOp("add", "Nope1", "Nope2")), true);
        java.util.List<java.util.Map<String, Object>> rows =
                (java.util.List<java.util.Map<String, Object>>) out.get("operations");
        assertTrue(String.valueOf(rows.get(0).get("error")).contains("strict: would mint"), rows.toString());
    }
}
