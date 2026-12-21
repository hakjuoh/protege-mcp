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

    @Test
    @SuppressWarnings("unchecked")
    void targetOntologyClosureIsUsedForMintDetectionInPreviewApplyAndPlan() throws OWLOntologyCreationException {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology active = m.createOntology(IRI.create("http://example.org/a"));
        OWLOntology sibling = m.createOntology(IRI.create("http://example.org/b"));
        OWLClass onlyInA = df.getOWLClass(IRI.create("http://example.org/a#OnlyA"));
        OWLClass x = df.getOWLClass(IRI.create("http://example.org/b#X"));
        OWLClass y = df.getOWLClass(IRI.create("http://example.org/b#Y"));
        m.addAxiom(active, df.getOWLDeclarationAxiom(onlyInA));
        m.addAxiom(sibling, df.getOWLDeclarationAxiom(x));
        m.addAxiom(sibling, df.getOWLDeclarationAxiom(y));
        var mm = FakeModelManager.over(active);

        java.util.List<java.util.Map<String, Object>> ownOps = java.util.List.of(java.util.Map.of(
                "op", "add", "axiom_type", "subclass_of",
                "sub", x.getIRI().toString(), "super", y.getIRI().toString()));
        // Preview with strict=true against sibling B succeeds with zero new_entities
        java.util.Map<String, Object> prev = (java.util.Map<String, Object>)
                PreviewTools.preview(mm, ownOps, true, "http://example.org/b").structuredContent();
        java.util.Map<String, Object> prevSummary = (java.util.Map<String, Object>) prev.get("summary");
        assertTrue(((Number) prevSummary.get("errors")).intValue() == 0, prev.toString());
        assertTrue(((Number) ((java.util.Map<String, Object>) prevSummary.get("new_entities"))
                .get("count")).intValue() == 0, prev.toString());

        // Plan with strict=true against sibling B succeeds cleanly
        ChangePlanner.Plan plan = ChangePlanner.plan(mm, ownOps, true, "http://example.org/b");
        assertTrue(plan.errors().isEmpty(), plan.errors().toString());
        assertTrue(plan.changes().size() == 1, plan.changes().toString());

        // Strict targeting sibling B with an entity only known in active A refuses as minted
        java.util.List<java.util.Map<String, Object>> foreignOps = java.util.List.of(java.util.Map.of(
                "op", "add", "axiom_type", "subclass_of",
                "sub", x.getIRI().toString(), "super", onlyInA.getIRI().toString()));
        java.util.Map<String, Object> foreignPrev = (java.util.Map<String, Object>)
                PreviewTools.preview(mm, foreignOps, true, "http://example.org/b").structuredContent();
        java.util.Map<String, Object> foreignSummary = (java.util.Map<String, Object>) foreignPrev.get("summary");
        assertTrue(((Number) foreignSummary.get("errors")).intValue() == 1, foreignPrev.toString());

        // Apply with strict=true against sibling B succeeds and reports zero new_entities
        java.util.Map<String, Object> applied = BatchWriteService.applyBatchData(
                mm, ownOps, true, "http://example.org/b");
        java.util.Map<String, Object> applySummary = (java.util.Map<String, Object>) applied.get("summary");
        assertTrue(((Number) applySummary.get("added")).intValue() == 1, applied.toString());
        assertTrue(((Number) applySummary.get("errors")).intValue() == 0, applied.toString());
        assertTrue(((Number) ((java.util.Map<String, Object>) applySummary.get("new_entities"))
                .get("count")).intValue() == 0, applied.toString());
        assertTrue(sibling.containsAxiom(df.getOWLSubClassOfAxiom(x, y)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void removeReportsAnnotatedVariantsWhenUnannotatedAxiomIsAbsent() throws OWLOntologyCreationException {
        OWLOntologyManager m = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = m.getOWLDataFactory();
        OWLOntology o = m.createOntology(IRI.create("http://example.org/annotated"));
        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        OWLClass b = df.getOWLClass(IRI.create(NS + "B"));
        var ann = df.getOWLAnnotation(df.getRDFSComment(), df.getOWLLiteral("from source X"));
        m.addAxiom(o, df.getOWLSubClassOfAxiom(a, b, Set.of(ann)));
        var mm = FakeModelManager.over(o);

        java.util.List<java.util.Map<String, Object>> ops = java.util.List.of(subOp("remove", "A", "B"));
        java.util.Map<String, Object> applied = BatchWriteService.applyBatchData(mm, ops, false, null);
        java.util.List<java.util.Map<String, Object>> rows =
                (java.util.List<java.util.Map<String, Object>>) applied.get("operations");
        assertTrue(String.valueOf(rows.get(0).get("note")).contains("axiom annotations"), rows.toString());
        assertTrue(((java.util.List<?>) rows.get(0).get("annotated_variants")).size() == 1, rows.toString());

        java.util.Map<String, Object> prev = (java.util.Map<String, Object>)
                PreviewTools.preview(mm, ops, false, null).structuredContent();
        java.util.List<java.util.Map<String, Object>> prevRows =
                (java.util.List<java.util.Map<String, Object>>) prev.get("operations");
        assertTrue(String.valueOf(prevRows.get(0).get("effect")).contains("annotated variant"),
                prevRows.toString());
        assertTrue(((java.util.List<?>) prevRows.get(0).get("annotated_variants")).size() == 1,
                prevRows.toString());
    }
}
